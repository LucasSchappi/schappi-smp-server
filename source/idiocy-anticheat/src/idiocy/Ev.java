package idiocy;

/**
 * Things the network thread saw, queued in the exact order they crossed the
 * wire so the main thread can replay them against the client's own ticks.
 */
final class Ev {
    private Ev() {}

    /** The client finished one of its ticks (sent by 1.21.2+ clients every tick). */
    static final Object TICK = new Object();
    /** The client finished loading the world after a join, respawn or dimension change. */
    static final Object LOADED = new Object();
    /** The server sent a respawn / dimension change: the client throws away all chunks. */
    static final Object RESPAWN = new Object();

    record Move(boolean hasPos, double x, double y, double z, boolean onGround) {}
    record Accept(int id, double x, double y, double z) {}
    record TeleportOut(int id) {}
    record Velocity(double x, double y, double z) {}
    record ChunkSent(int x, int z) {}
    record ChunkForget(int x, int z) {}
    record Bad(String what) {}
    record TimerFlag(double msAhead) {}
}
