package idiocy;

import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import net.minecraft.network.protocol.BundlePacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;

import java.util.Locale;

/**
 * Sits in a player's network pipeline and copies what matters into their
 * queue. It never changes or blocks a packet, and never touches the world
 * (that is not safe off the main thread). The timer check lives here because
 * it needs the real arrival time of each packet.
 */
final class PacketTap extends ChannelDuplexHandler {
    static final String NAME = "idiocy_anticheat";

    private final IdiocyAC ac;
    private final PlayerData d;

    PacketTap(IdiocyAC ac, PlayerData d) {
        this.ac = ac;
        this.d = d;
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        try {
            inbound(msg);
        } catch (Throwable t) {
            ac.netError(t);
        }
        super.channelRead(ctx, msg);
    }

    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        try {
            outbound(msg);
        } catch (Throwable t) {
            ac.netError(t);
        }
        super.write(ctx, msg, promise);
    }

    private void inbound(Object msg) {
        if (msg instanceof ServerboundMovePlayerPacket m) {
            if (m.hasRotation()) {
                float pitch = m.getXRot(0f);
                if (Math.abs(pitch) > 90.001f) {
                    d.inbox.add(new Ev.Bad(String.format(Locale.ROOT, "impossible head angle (pitch %.1f)", pitch)));
                }
            }
            d.inbox.add(new Ev.Move(m.hasPosition(), m.getX(0), m.getY(0), m.getZ(0), m.isOnGround()));
        } else if (msg instanceof ServerboundClientTickEndPacket) {
            d.usesTickEnd = true;
            d.inbox.add(Ev.TICK);
            timer();
        } else if (msg instanceof ServerboundAcceptTeleportationPacket a) {
            d.inbox.add(new Ev.Accept(a.id(), a.x(), a.y(), a.z()));
        } else if (msg instanceof ServerboundPlayerLoadedPacket) {
            d.inbox.add(Ev.LOADED);
        }
    }

    private void outbound(Object msg) {
        if (msg instanceof BundlePacket<?> bundle) {
            for (Object p : bundle.subPackets()) outbound(p);
            return;
        }
        if (msg instanceof ClientboundPlayerPositionPacket p) {
            d.inbox.add(new Ev.TeleportOut(p.id()));
        } else if (msg instanceof ClientboundSetEntityMotionPacket v) {
            if (v.id() == d.entityId) {
                Vec3 m = v.movement();
                d.inbox.add(new Ev.Velocity(m.x, m.y, m.z));
            }
        } else if (msg instanceof ClientboundLevelChunkWithLightPacket c) {
            d.inbox.add(new Ev.ChunkSent(c.x(), c.z()));
        } else if (msg instanceof ClientboundForgetLevelChunkPacket f) {
            ChunkPos cp = f.pos();
            d.inbox.add(new Ev.ChunkForget(cp.getMinBlockX() >> 4, cp.getMinBlockZ() >> 4));
        } else if (msg instanceof ClientboundRespawnPacket) {
            d.inbox.add(Ev.RESPAWN);
            d.timerGraceUntil = System.nanoTime() + 3_000_000_000L;
        }
    }

    /**
     * A client ticks 20 times a second. Each tick-end packet adds one tick's
     * worth of time to the balance and real time takes it away again, so a
     * normal client hovers around zero. Lag can only push the balance down
     * (and only so far), so a balance that climbs means the game is running
     * fast.
     */
    private void timer() {
        long now = System.nanoTime();
        if (d.timerLast < 0 || now < d.timerGraceUntil) {
            d.timerLast = now;
            d.timerBalance = 0;
            return;
        }
        d.timerBalance += ac.tickNanos - (now - d.timerLast);
        d.timerLast = now;
        long floor = -ac.timerMaxLagNanos;
        if (d.timerBalance < floor) d.timerBalance = floor;
        if (d.timerBalance > ac.timerAheadNanos) {
            d.inbox.add(new Ev.TimerFlag(d.timerBalance / 1e6));
            d.timerBalance = 0;
        }
    }
}
