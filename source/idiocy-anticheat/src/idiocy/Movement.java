package idiocy;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Boat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.entity.Shulker;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BoundingBox;

import java.util.Locale;

/**
 * Replays each client tick against vanilla physics.
 *
 * Fly:    in open air, every tick must follow gravity: next dy = (dy - gravity) * 0.98.
 *         Hovering, flying up or walking on water all break that.
 * Speed:  horizontal movement can only be last tick's movement times friction,
 *         plus that tick's acceleration (plus the sprint-jump boost).
 * NoFall: the client says "I'm on the ground" while there is nothing under it.
 */
final class Movement {
    private static final double DRAG = (double) 0.98f;

    private final IdiocyAC ac;

    Movement(IdiocyAC ac) {
        this.ac = ac;
    }

    void drain(PlayerData d, Player p) {
        Object e;
        int guard = 0;
        while (guard++ < 4000 && (e = d.inbox.poll()) != null) {
            try {
                handle(d, p, e);
            } catch (Throwable t) {
                ac.error("movement", t);
            }
        }
        int now = Bukkit.getCurrentTick();
        if (!d.worldLoaded && now > d.loadedDeadline) d.worldLoaded = true;
        if (d.frozen && now - d.lastSetbackTick > 100) { // setback never got answered: start fresh
            d.frozen = false;
            d.resync = true;
        }
    }

    private void handle(PlayerData d, Player p, Object e) {
        if (e == Ev.TICK) {
            tick(d, p);
        } else if (e instanceof Ev.Move m) {
            if (d.awaitingTeleports > 0 || d.frozen) return; // the server ignores these too
            d.pendingMove = m;
            if (!d.usesTickEnd) tick(d, p); // older clients: one move packet = one tick
        } else if (e instanceof Ev.TeleportOut) {
            d.awaitingTeleports++;
        } else if (e instanceof Ev.Accept a) {
            if (d.awaitingTeleports > 0) d.awaitingTeleports--;
            if (d.awaitingTeleports == 0) {
                d.frozen = false;
                d.x = a.x();
                d.y = a.y();
                d.z = a.z();
                d.hasPos = true;
                d.resync = true;
                d.pendingMove = null;
            }
        } else if (e instanceof Ev.Velocity v) {
            double len = Math.sqrt(v.x() * v.x() + v.y() * v.y() + v.z() * v.z());
            int window = pingTicks(p) * 2 + 8 + (int) Math.min(40, len * 10);
            d.velocityUntil = Math.max(d.velocityUntil, d.clientTick + window);
        } else if (e instanceof Ev.ChunkSent c) {
            d.chunks.put(PlayerData.chunkKey(c.x(), c.z()), d.clientTick);
        } else if (e instanceof Ev.ChunkForget c) {
            long k = PlayerData.chunkKey(c.x(), c.z());
            if (inInitialArea(d, c.x(), c.z())) d.chunks.put(k, PlayerData.FORGOTTEN);
            else d.chunks.remove(k);
        } else if (e == Ev.RESPAWN) {
            d.chunks.clear();
            setInitialArea(d, p);
            d.entityId = p.getEntityId();
            d.worldLoaded = false;
            d.loadedDeadline = Bukkit.getCurrentTick() + 100;
            d.resync = true;
            d.fallTop = Double.NaN;
            d.spoofedFall = false;
        } else if (e == Ev.LOADED) {
            d.worldLoaded = true;
            d.exemptUntil = Math.max(d.exemptUntil, d.clientTick + 10);
        } else if (e instanceof Ev.Bad b) {
            ac.flag(d, p, Check.BADPACKETS, b.what());
        } else if (e instanceof Ev.TimerFlag t) {
            ac.flag(d, p, Check.TIMER, String.format(Locale.ROOT, "game running fast (%.0fms ahead)", t.msAhead()));
            if (Check.TIMER.mitigate && Check.TIMER.enabled) setback(d, p, false);
        }
    }

    private void tick(PlayerData d, Player p) {
        d.clientTick++;
        Ev.Move m = d.pendingMove;
        d.pendingMove = null;
        if (d.awaitingTeleports > 0 || d.frozen) return;

        boolean claim = m != null ? m.onGround() : d.lastClaimGround;
        if (m != null) d.lastClaimGround = m.onGround();
        double nx = d.x, ny = d.y, nz = d.z;
        if (m != null && m.hasPos()) {
            nx = m.x();
            ny = m.y();
            nz = m.z();
        }
        int t = d.clientTick;
        if (!d.hasPos || d.resync) {
            d.hasPos = true;
            d.resync = false;
            d.x = nx;
            d.y = ny;
            d.z = nz;
            reset(d);
            d.exemptUntil = Math.max(d.exemptUntil, t + 3);
            d.hasSafe = false; // they were teleported: never drag them back to before it
            return;
        }

        double dx = nx - d.x, dy = ny - d.y, dz = nz - d.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        int pt = pingTicks(p);

        // things the server knows about that change how you move
        if (p.isGliding()) d.glideUntil = t + pt + 10;
        if (p.isRiptiding()) d.riptideUntil = t + pt + 20;
        if (p.getAllowFlight() || p.isFlying()) d.flyingUntil = t + pt + 20;
        if (p.isInsideVehicle()) d.vehicleUntil = t + pt + 10;
        if (p.hasPotionEffect(PotionEffectType.LEVITATION) || p.hasPotionEffect(PotionEffectType.SLOW_FALLING)) {
            d.effectUntil = t + pt + 10;
        }

        GameMode gm = p.getGameMode();
        boolean hardExempt = gm == GameMode.CREATIVE || gm == GameMode.SPECTATOR || p.isDead() || p.isSleeping()
                || !d.worldLoaded || ac.isExempt(d, p)
                || !chunkReady(d, p, d.x, d.z, pt) || !chunkReady(d, p, nx, nz, pt);
        if (hardExempt || t < d.flyingUntil || t < d.vehicleUntil || t < d.exemptUntil) {
            if (d.debug != null && (h > 0 || dy != 0)) {
                ac.debug(d, String.format(Locale.ROOT, "t%d skipped: gm=%s loaded=%s chunks=%s/%s fly=%d vehicle=%d exempt=%d", t, gm,
                        d.worldLoaded, chunkReady(d, p, d.x, d.z, pt), chunkReady(d, p, nx, nz, pt), d.flyingUntil - t, d.vehicleUntil - t, d.exemptUntil - t));
            }
            move(d, nx, ny, nz, dy, h, null, 2, false);
            d.fallTop = Double.NaN;
            d.spoofedFall = false;
            return;
        }

        boolean windows = t < d.velocityUntil || t < d.glideUntil || t < d.riptideUntil;
        if (h > 6 || Math.abs(dy) > 8) {
            if (!windows) {
                ac.flag(d, p, Check.SPEED, String.format(Locale.ROOT, "moved %.1f blocks in one tick", Math.max(h, Math.abs(dy))));
                if (Check.SPEED.mitigate && Check.SPEED.enabled) setback(d, p, false);
            }
            move(d, nx, ny, nz, dy, h, null, 2, false);
            return;
        }

        World w = p.getWorld();
        double hw = p.getWidth() / 2, ht = p.getHeight();
        Env env = Env.scan(w, d.x, d.y, d.z, nx, ny, nz, hw, ht);
        if (env.unloaded) {
            move(d, nx, ny, nz, dy, h, env, 2, false);
            return;
        }

        // boats, shulkers, minecarts and happy ghasts can be stood on; other mobs can push you
        boolean pushers = false;
        if (!env.near || (claim && !env.ground) || h > 0.2) {
            BoundingBox around = new BoundingBox(nx - hw, ny, nz - hw, nx + hw, ny + ht, nz + hw).expand(1.5);
            for (Entity o : w.getNearbyEntities(around)) {
                if (o == p) continue;
                if (o instanceof Boat || o instanceof Minecart || o instanceof Shulker || o.getType() == EntityType.HAPPY_GHAST) {
                    d.platformUntil = t + pt + 5;
                }
                if (o instanceof LivingEntity) pushers = true;
            }
        }
        if (env.touchLiquid) d.liquidUntil = t + 10;
        if (env.bounce) d.bounceUntil = t + 20;
        if (p.isClimbing()) env.climb = true;
        boolean onPlatform = t < d.platformUntil;

        boolean flyExempt = windows || t < d.effectUntil || p.isGliding() || p.isRiptiding();
        boolean inAir = !env.near && !env.touchLiquid && !env.climb && !env.special && !onPlatform;
        boolean flagged = false;
        String dbg = null;

        // ---------------- FLY ----------------
        double gravity = attr(p, Attribute.GRAVITY, 0.08);
        int state;
        if (flyExempt) {
            state = 2;
        } else if (inAir) {
            state = 1;
            if (d.lastState == 1 || (d.lastState == 2 && d.lastInAir)) {
                double expected = (d.lastDy - gravity) * DRAG;
                if (Math.abs(expected) < 0.003) expected = 0;
                double diff = dy - expected;
                dbg = String.format(Locale.ROOT, "air dy=%.4f want=%.4f", dy, expected);
                if (diff > 0.005) {
                    d.flyBuf += 1;
                    if (d.flyBuf > 2) {
                        d.flyBuf = 1;
                        String what = dy >= -0.0001 && dy <= 0.0001 ? "hovering" : dy > 0 ? "going up in mid-air" : "falling too slowly";
                        if (isWater(env.below)) what = "walking on water";
                        ac.flag(d, p, Check.FLY, String.format(Locale.ROOT, "%s (dy %.3f, should be %.3f)", what, dy, expected));
                        flagged = true;
                        if (Check.FLY.mitigate && Check.FLY.enabled) setback(d, p, true);
                    }
                } else {
                    d.flyBuf = Math.max(0, d.flyBuf - 0.05);
                }
            } else if (d.lastState == 0 && t >= d.bounceUntil && t >= d.liquidUntil) {
                double maxJump = jumpPower(d, p, pt);
                dbg = String.format(Locale.ROOT, "launch dy=%.4f max=%.4f", dy, maxJump);
                if (dy > maxJump + 0.01) {
                    ac.flag(d, p, Check.FLY, String.format(Locale.ROOT, "jumped too high (dy %.3f, max %.3f)", dy, maxJump));
                    flagged = true;
                    if (Check.FLY.mitigate && Check.FLY.enabled) setback(d, p, true);
                }
            }
        } else {
            state = 0;
            d.flyBuf = Math.max(0, d.flyBuf - 0.05);
        }

        // ---------------- SPEED ----------------
        if (!flagged && !windows && !onPlatform && !env.special && t >= d.liquidUntil && !p.isGliding()) {
            double speed = attr(p, Attribute.MOVEMENT_SPEED, 0.1);
            if (!p.isSprinting()) speed *= 1.3; // the sprint packet may still be on its way
            if (speed >= d.maxSpeed || t > d.maxSpeedUntil) {
                d.maxSpeed = speed;
                d.maxSpeedUntil = t + pt + 20;
            }
            speed = d.maxSpeed;
            double carry = d.groundLast2 ? d.slipMaxLast2 * 0.91 : 0.91;
            double accel = d.groundLast ? speed * (0.21600002 / Math.pow(d.slipMinLast, 3)) : 0.026;
            double jump = d.groundLast && dy > 0 ? 0.2 : 0;
            double bound = d.lastH * carry + accel + jump + 0.003 + (pushers ? 0.08 : 0);
            dbg = (dbg == null ? "" : dbg + " | ") + String.format(Locale.ROOT, "h=%.4f max=%.4f", h, bound);
            if (h > bound) {
                d.speedBuf += 1;
                if (d.speedBuf > 2.5) {
                    d.speedBuf = 1;
                    ac.flag(d, p, Check.SPEED, String.format(Locale.ROOT, "%.2f blocks/tick, max %.2f (%.0f%% too fast)", h, bound, (h / bound - 1) * 100));
                    flagged = true;
                    if (Check.SPEED.mitigate && Check.SPEED.enabled) setback(d, p, false);
                }
            } else {
                d.speedBuf = Math.max(0, d.speedBuf - 0.25);
            }
        }

        // ---------------- NOFALL ----------------
        boolean supported = env.ground || env.touchLiquid || env.climb || env.special || onPlatform;
        if (claim && !supported && !flyExempt) {
            d.groundBuf += 1;
            if (d.groundBuf >= 3) {
                d.groundBuf = 0;
                d.spoofedFall = true;
                ac.flag(d, p, Check.NOFALL, String.format(Locale.ROOT, "says it's on the ground %.2f blocks up (over %s)", distanceToGround(w, nx, ny, nz), env.below));
                flagged = true;
            }
        } else if (!claim) {
            d.groundBuf = Math.max(0, d.groundBuf - 0.5);
        }
        if (supported || flyExempt) {
            if (env.ground && d.spoofedFall && !Double.isNaN(d.fallTop) && !env.touchLiquid && !env.special
                    && Check.NOFALL.mitigate && Check.NOFALL.enabled) {
                double fell = d.fallTop - ny;
                double dmg = Math.ceil(fell - attr(p, Attribute.SAFE_FALL_DISTANCE, 3.0));
                if (dmg > 0) {
                    p.damage(dmg, DamageSource.builder(DamageType.FALL).build());
                    ac.debug(d, String.format(Locale.ROOT, "nofall: applied %.0f fall damage for %.1f blocks", dmg, fell));
                }
            }
            d.fallTop = Double.NaN;
            d.spoofedFall = false;
        } else {
            d.fallTop = Double.isNaN(d.fallTop) ? Math.max(d.y, ny) : Math.max(d.fallTop, ny);
        }

        if (d.debug != null && (h > 0 || dy != 0)) {
            ac.debug(d, String.format(Locale.ROOT, "t%d %s | ground=%s claim=%s near=%s liquid=%s special=%s platform=%s windows=%s state=%d",
                    t, dbg == null ? "-" : dbg, env.ground, claim, env.near, env.touchLiquid, env.special, onPlatform, windows, state));
        }
        move(d, nx, ny, nz, dy, h, env, state, inAir);
        if (!flagged && env.ground) saveSafe(d, p);
    }

    private void move(PlayerData d, double nx, double ny, double nz, double dy, double h, Env env, int state, boolean inAir) {
        d.x = nx;
        d.y = ny;
        d.z = nz;
        d.lastDy = dy;
        d.lastH = h;
        d.groundLast2 = d.groundLast;
        d.slipMaxLast2 = d.slipMaxLast;
        if (env != null) {
            d.groundLast = env.ground;
            d.slipMinLast = env.slipMin;
            d.slipMaxLast = env.slipMax;
        } else {
            // unknown: assume the most slippery case so nothing gets flagged by accident
            d.groundLast = false;
            d.slipMinLast = 0.6;
            d.slipMaxLast = 0.989;
        }
        d.lastState = state;
        d.lastInAir = inAir;
    }

    private void reset(PlayerData d) {
        d.lastDy = 0;
        d.lastH = 2; // unknown momentum: be generous for the next tick
        d.lastState = 2;
        d.lastInAir = false;
        d.groundLast = d.groundLast2 = false;
        d.flyBuf = d.speedBuf = d.groundBuf = 0;
        d.fallTop = Double.NaN;
        d.spoofedFall = false;
    }

    private void saveSafe(PlayerData d, Player p) {
        d.hasSafe = true;
        d.safeWorld = p.getWorld().getName();
        d.sx = d.x;
        d.sy = d.y;
        d.sz = d.z;
    }

    /** Teleport the player back. toGround = their last spot on solid ground, else where this tick started. */
    void setback(PlayerData d, Player p, boolean toGround) {
        int now = Bukkit.getCurrentTick();
        if (now - d.lastSetbackTick < 5 || d.frozen) return;
        Location cur = p.getLocation();
        World w = cur.getWorld();
        Location to = new Location(w, d.x, d.y, d.z, cur.getYaw(), cur.getPitch());
        if (toGround) {
            if (d.hasSafe && w.getName().equals(d.safeWorld)) {
                to = new Location(w, d.sx, d.sy, d.sz, cur.getYaw(), cur.getPitch());
            } else {
                // never stood on anything since the last teleport: drop them onto whatever is below
                int bx = Env.floor(d.x), bz = Env.floor(d.z);
                for (int by = Env.floor(d.y); by > w.getMinHeight(); by--) {
                    org.bukkit.block.Block b = w.getBlockAt(bx, by, bz);
                    if (!b.isPassable() || b.isLiquid()) {
                        double top = b.isLiquid() ? by + 1 : b.getBoundingBox().getMaxY();
                        to = new Location(w, d.x, top, d.z, cur.getYaw(), cur.getPitch());
                        break;
                    }
                }
            }
        }
        d.lastSetbackTick = now;
        if (p.teleport(to, PlayerTeleportEvent.TeleportCause.PLUGIN)) {
            d.frozen = true;      // ignore what the client sends until it accepts the teleport
            d.pendingMove = null;
            d.x = to.getX();
            d.y = to.getY();
            d.z = to.getZ();
        }
    }

    private double jumpPower(PlayerData d, Player p, int pt) {
        double jump = attr(p, Attribute.JUMP_STRENGTH, 0.42);
        PotionEffect boost = p.getPotionEffect(PotionEffectType.JUMP_BOOST);
        if (boost != null) jump += 0.1 * (boost.getAmplifier() + 1);
        if (jump >= d.maxJump || d.clientTick > d.maxJumpUntil) {
            d.maxJump = jump;
            d.maxJumpUntil = d.clientTick + pt + 20;
        }
        return d.maxJump;
    }

    // ---------------- chunks the client actually has ----------------

    void setInitialArea(PlayerData d, Player p) {
        Location l = p.getLocation();
        d.initWorld = l.getWorld().getName();
        d.initCx = l.getBlockX() >> 4;
        d.initCz = l.getBlockZ() >> 4;
        d.initR = Math.max(p.getViewDistance(), Bukkit.getViewDistance()) + 1;
    }

    private boolean inInitialArea(PlayerData d, int cx, int cz) {
        return d.initR >= 0 && Math.abs(cx - d.initCx) <= d.initR && Math.abs(cz - d.initCz) <= d.initR;
    }

    private boolean chunkReady(PlayerData d, Player p, double x, double z, int pt) {
        int cx = Env.floor(x) >> 4, cz = Env.floor(z) >> 4;
        Integer sent = d.chunks.get(PlayerData.chunkKey(cx, cz));
        if (sent == null) return inInitialArea(d, cx, cz) && p.getWorld().getName().equals(d.initWorld);
        if (sent == PlayerData.FORGOTTEN) return false;
        return d.clientTick - sent > pt + 3;
    }

    // ---------------- helpers ----------------

    static int pingTicks(Player p) {
        return Math.min(40, Math.max(0, p.getPing()) / 50 + 1);
    }

    static double attr(Player p, Attribute a, double fallback) {
        AttributeInstance i = p.getAttribute(a);
        return i == null ? fallback : i.getValue();
    }

    private static boolean isWater(String below) {
        return below.equals("water") || below.equals("lava");
    }

    private static double distanceToGround(World w, double x, double y, double z) {
        for (int i = 0; i < 64; i++) {
            org.bukkit.block.Block b = w.getBlockAt(Env.floor(x), Env.floor(y) - i - 1, Env.floor(z));
            if (!b.isPassable()) return y - (b.getY() + 1);
        }
        return 64;
    }
}
