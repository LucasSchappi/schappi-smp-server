package idiocy;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerAnimationType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Join/quit bookkeeping plus the combat and block checks. */
final class Listeners implements Listener {
    private final IdiocyAC ac;

    Listeners(IdiocyAC ac) {
        this.ac = ac;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        ac.track(e.getPlayer(), false);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        ac.forget(e.getPlayer());
    }

    // ------------------------------------------------------------ combat

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onAttack(PrePlayerAttackEntityEvent e) {
        Player p = e.getPlayer();
        PlayerData d = ac.data(p);
        if (d == null || ac.isExempt(d, p)) return;
        if (holdingSpear(p)) lunge(d, p);
        if (!(e.getAttacked() instanceof LivingEntity target) || !e.willAttack()) return;
        if (p.getGameMode() == GameMode.SPECTATOR) return;

        int now = Bukkit.getCurrentTick();
        int pt = Movement.pingTicks(p);
        // everywhere the target could have looked like it was on the attacker's screen
        List<BoundingBox> boxes = ac.history.since(target, now - pt - 6);
        // and everywhere the attacker's eyes could have been
        double eyeH = p.getEyeHeight();
        Location loc = p.getLocation();
        List<Vector> eyes = new ArrayList<>();
        eyes.add(new Vector(loc.getX(), loc.getY() + eyeH, loc.getZ()));
        BoundingBox before = ac.history.at(p, now - 1);
        if (before != null) eyes.add(new Vector(before.getCenterX(), before.getMinY() + eyeH, before.getCenterZ()));

        boolean cancel = false;
        String who = target instanceof Player tp ? tp.getName() : target.getType().getKey().getKey().replace('_', ' ');

        if (Check.REACH.enabled) {
            double range = Movement.attr(p, Attribute.ENTITY_INTERACTION_RANGE, 3.0);
            double best = Double.MAX_VALUE;
            for (Vector eye : eyes) for (BoundingBox b : boxes) best = Math.min(best, distance(eye, b));
            if (best > range + Check.REACH.num("leniency", 0.3)) {
                ac.flag(d, p, Check.REACH, String.format(Locale.ROOT, "hit a %s from %.2f blocks away (max %.1f)", who, best, range));
                cancel |= Check.REACH.mitigate;
            }
        }
        if (Check.HITBOX.enabled) {
            Vector look = loc.getDirection();
            double best = 180;
            for (Vector eye : eyes) for (BoundingBox b : boxes) best = Math.min(best, angleOff(eye, look, b));
            double max = Check.HITBOX.num("max-angle", 60);
            if (best > max) {
                ac.flag(d, p, Check.HITBOX, String.format(Locale.ROOT, "hit a %s while looking %.0f° away from it", who, best));
                cancel |= Check.HITBOX.mitigate;
            }
        }
        if (Check.WALLHIT.enabled && !canSee(p.getWorld(), eyes, boxes)) {
            ac.flag(d, p, Check.WALLHIT, "hit a " + who + " through a wall");
            cancel |= Check.WALLHIT.mitigate;
        }
        if (cancel) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSwing(PlayerAnimationEvent e) {
        if (e.getAnimationType() != PlayerAnimationType.ARM_SWING) return;
        PlayerData d = ac.data(e.getPlayer());
        if (d == null) return;
        d.swings++;
        if (holdingSpear(e.getPlayer())) lunge(d, e.getPlayer());
    }

    // ------------------------------------------------------------ blocks

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteract(PlayerInteractEvent e) {
        PlayerData d = ac.data(e.getPlayer());
        if (d == null) return;
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getInteractionPoint() != null) {
            d.clickPoint = e.getInteractionPoint();
            d.clickFace = e.getBlockFace();
            d.clickBlock = e.getClickedBlock();
            d.clickTick = Bukkit.getCurrentTick();
        }
        if (holdingSpear(e.getPlayer())) lunge(d, e.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        PlayerData d = ac.data(p);
        if (d == null || ac.isExempt(d, p)) return;
        boolean cancel = false;

        int placed = PlayerData.rate(d.places, Bukkit.getCurrentTick());
        int maxPlace = (int) Check.FASTPLACE.num("max-per-second", 20);
        if (Check.FASTPLACE.enabled && placed > maxPlace) {
            ac.flag(d, p, Check.FASTPLACE, "placed more than " + maxPlace + " blocks in one second");
            cancel |= Check.FASTPLACE.mitigate;
        }

        if (Check.SCAFFOLD.enabled) {
            Block against = e.getBlockAgainst();
            if (against.getType().isAir()) {
                ac.flag(d, p, Check.SCAFFOLD, "placed a block against thin air");
                cancel |= Check.SCAFFOLD.mitigate;
            } else if (d.clickTick == Bukkit.getCurrentTick() && d.clickPoint != null && against.equals(d.clickBlock)) {
                Location eye = p.getEyeLocation();
                Vector hit = d.clickPoint.toVector();
                double tol = 0.35;
                boolean wrongSide = switch (d.clickFace) {
                    case UP -> eye.getY() < hit.getY() - tol;
                    case DOWN -> eye.getY() > hit.getY() + tol;
                    case EAST -> eye.getX() < hit.getX() - tol;
                    case WEST -> eye.getX() > hit.getX() + tol;
                    case SOUTH -> eye.getZ() < hit.getZ() - tol;
                    case NORTH -> eye.getZ() > hit.getZ() + tol;
                    default -> false;
                };
                Vector toHit = hit.clone().subtract(eye.toVector());
                double angle = Math.toDegrees(eye.getDirection().angle(toHit));
                double max = Check.SCAFFOLD.num("max-angle", 75);
                if (wrongSide) {
                    ac.flag(d, p, Check.SCAFFOLD, "clicked the " + d.clickFace.name().toLowerCase(Locale.ROOT) + " side of a block it can't see");
                    cancel |= Check.SCAFFOLD.mitigate;
                } else if (toHit.length() > 1.0 && angle > max) {
                    ac.flag(d, p, Check.SCAFFOLD, String.format(Locale.ROOT, "placed a block %.0f° away from where it's looking", angle));
                    cancel |= Check.SCAFFOLD.mitigate;
                }
            }
        }
        if (cancel) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        PlayerData d = ac.data(p);
        if (d == null || ac.isExempt(d, p) || !Check.NUKER.enabled) return;
        int broken = PlayerData.rate(d.breaks, Bukkit.getCurrentTick());
        int max = (int) Check.NUKER.num("max-per-second", 25);
        boolean bad = false;
        if (broken > max) {
            ac.flag(d, p, Check.NUKER, "broke more than " + max + " blocks in one second");
            bad = true;
        } else {
            Location eye = p.getEyeLocation();
            Vector to = e.getBlock().getLocation().add(0.5, 0.5, 0.5).toVector().subtract(eye.toVector());
            double dist = to.length();
            if (dist > 1.5) {
                double angle = Math.toDegrees(eye.getDirection().angle(to)) - Math.toDegrees(Math.atan(0.87 / dist));
                if (angle > Check.NUKER.num("max-angle", 60)) {
                    ac.flag(d, p, Check.NUKER, String.format(Locale.ROOT, "broke a block %.0f° away from where it's looking", angle));
                    bad = true;
                }
            }
        }
        if (bad && Check.NUKER.mitigate) e.setCancelled(true);
    }

    // ------------------------------------------------------------ helpers

    /** Spear lunges throw you forward: give movement checks a moment. */
    private void lunge(PlayerData d, Player p) {
        d.velocityUntil = Math.max(d.velocityUntil, d.clientTick + 20 + 2 * Movement.pingTicks(p));
    }

    private static boolean holdingSpear(Player p) {
        ItemStack item = p.getInventory().getItemInMainHand();
        return item.getType().name().endsWith("_SPEAR");
    }

    static double distance(Vector v, BoundingBox b) {
        double dx = Math.max(Math.max(b.getMinX() - v.getX(), 0), v.getX() - b.getMaxX());
        double dy = Math.max(Math.max(b.getMinY() - v.getY(), 0), v.getY() - b.getMaxY());
        double dz = Math.max(Math.max(b.getMinZ() - v.getZ(), 0), v.getZ() - b.getMaxZ());
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /** How many degrees the crosshair is off the closest edge of the box (0 = on it). */
    static double angleOff(Vector eye, Vector look, BoundingBox b) {
        if (b.contains(eye)) return 0;
        Vector to = b.getCenter().subtract(eye);
        double dist = to.length();
        if (dist < 0.3) return 0;
        double radius = Math.sqrt(sq(b.getWidthX() / 2) + sq(b.getHeight() / 2) + sq(b.getWidthZ() / 2));
        double size = radius >= dist ? 90 : Math.toDegrees(Math.atan(radius / dist));
        return Math.max(0, Math.toDegrees(look.angle(to)) - size);
    }

    /** True if any eye position has a clear line to any part of any recent target box. */
    private static boolean canSee(World w, List<Vector> eyes, List<BoundingBox> boxes) {
        List<BoundingBox> pick = new ArrayList<>();
        pick.add(boxes.get(boxes.size() - 1));
        if (boxes.size() > 2) pick.add(boxes.get(boxes.size() / 2));
        if (boxes.size() > 1) pick.add(boxes.get(0));
        for (Vector eye : eyes) {
            for (BoundingBox b : pick) {
                if (b.contains(eye)) return true;
                for (Vector point : samples(b)) {
                    Vector dir = point.clone().subtract(eye);
                    double len = dir.length();
                    if (len < 0.05) return true;
                    RayTraceResult r = w.rayTraceBlocks(eye.toLocation(w), dir.normalize(), len, FluidCollisionMode.NEVER, true);
                    if (r == null) return true;
                }
            }
        }
        return false;
    }

    private static List<Vector> samples(BoundingBox b) {
        double s = 0.05;
        double x0 = b.getMinX() + s, x1 = b.getMaxX() - s, z0 = b.getMinZ() + s, z1 = b.getMaxZ() - s;
        double y0 = b.getMinY() + s, ym = b.getCenterY(), y1 = b.getMaxY() - s;
        double cx = b.getCenterX(), cz = b.getCenterZ();
        return List.of(new Vector(cx, ym, cz), new Vector(cx, y1, cz), new Vector(cx, y0, cz),
                new Vector(x0, ym, z0), new Vector(x1, ym, z0), new Vector(x0, ym, z1), new Vector(x1, ym, z1),
                new Vector(x0, y1, z0), new Vector(x1, y1, z1));
    }

    private static double sq(double v) {
        return v * v;
    }
}
