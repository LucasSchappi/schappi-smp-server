package idiocy;

import io.netty.channel.Channel;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Everything Idiocy remembers about one player. */
final class PlayerData {
    static final int FORGOTTEN = Integer.MIN_VALUE;

    final UUID uuid;
    final String name;
    final boolean bedrock;
    volatile Player player;
    volatile int entityId;
    volatile Channel channel;
    volatile boolean tapped;

    // ---- filled by the network thread, drained by the main thread
    final ConcurrentLinkedQueue<Object> inbox = new ConcurrentLinkedQueue<>();

    // ---- network thread only (timer check)
    long timerLast = -1;
    long timerBalance;
    volatile long timerGraceUntil;
    volatile boolean usesTickEnd;

    // ---- main thread only from here down
    int clientTick;
    boolean hasPos;
    boolean resync = true;
    boolean frozen; // waiting for the client to accept one of our setbacks
    double x, y, z;
    Ev.Move pendingMove;
    boolean lastClaimGround;
    int awaitingTeleports;
    boolean worldLoaded;
    int loadedDeadline;

    // physics memory from the previous ticks
    double lastDy, lastH;
    boolean groundLast, groundLast2;
    double slipMinLast = 0.6, slipMaxLast = 0.6, slipMaxLast2 = 0.6;
    int lastState = 2; // 0 = touching blocks, 1 = open air, 2 = exempt/unknown
    boolean lastInAir;
    double flyBuf, speedBuf, groundBuf;

    // grace windows, in client ticks
    int exemptUntil, velocityUntil, glideUntil, riptideUntil, effectUntil, flyingUntil,
        vehicleUntil, liquidUntil, bounceUntil, platformUntil;
    double maxSpeed;
    int maxSpeedUntil;
    double maxJump;
    int maxJumpUntil;

    // setbacks
    boolean hasSafe;
    String safeWorld;
    double sx, sy, sz;
    int lastSetbackTick = -1000;

    // NoFall: the fall they dodged gets applied when they land for real
    double fallTop = Double.NaN;
    boolean spoofedFall;

    // which chunks the client has (value = client tick it was sent, or FORGOTTEN)
    final HashMap<Long, Integer> chunks = new HashMap<>();
    String initWorld;
    int initCx, initCz, initR = -1;

    // per-second counters (places/breaks are a sliding window of server ticks)
    int swings;
    final java.util.ArrayDeque<Integer> places = new java.util.ArrayDeque<>();
    final java.util.ArrayDeque<Integer> breaks = new java.util.ArrayDeque<>();
    int cpsStrikes;

    // the last right-click on a block (BlockPlaceEvent doesn't say where you clicked)
    Location clickPoint;
    BlockFace clickFace;
    Block clickBlock;
    int clickTick = -1;

    // violations
    final double[] vl = new double[Check.values().length];
    final int[] lastAlert = new int[Check.values().length];
    final int[] hiddenFlags = new int[Check.values().length];
    boolean manualExempt;
    boolean punished;
    CommandSender debug;

    PlayerData(Player p, boolean bedrock) {
        this.uuid = p.getUniqueId();
        this.name = p.getName();
        this.bedrock = bedrock;
        this.player = p;
        this.entityId = p.getEntityId();
        java.util.Arrays.fill(lastAlert, -1000);
    }

    /** Adds an event now and returns how many happened in the last second. */
    static int rate(java.util.ArrayDeque<Integer> q, int now) {
        q.addLast(now);
        while (!q.isEmpty() && q.peekFirst() <= now - 20) q.pollFirst();
        return q.size();
    }

    static long chunkKey(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xffffffffL);
    }
}
