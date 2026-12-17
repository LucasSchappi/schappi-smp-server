package idiocy;

import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.util.BoundingBox;

import java.util.EnumSet;
import java.util.Set;

/** What is around a player for one tick of movement (old box + new box). */
final class Env {
    /** Blocks that push, pull, slow or bounce you in ways the simple physics below doesn't model. */
    private static final Set<Material> SPECIAL = EnumSet.noneOf(Material.class);
    static {
        for (String n : new String[]{"COBWEB", "POWDER_SNOW", "SWEET_BERRY_BUSH", "SCAFFOLDING", "HONEY_BLOCK",
                "SLIME_BLOCK", "BUBBLE_COLUMN", "MOVING_PISTON", "PISTON_HEAD", "PISTON", "STICKY_PISTON",
                "END_GATEWAY", "END_PORTAL", "NETHER_PORTAL", "SOUL_SAND", "SOUL_SOIL"}) {
            Material m = Material.matchMaterial(n);
            if (m != null) SPECIAL.add(m);
        }
    }

    // how far around the player's box a block still counts as "touching"
    static final double SIDE = 0.2, BELOW = 0.25, ABOVE = 0.2;

    boolean near;         // some solid block is right next to / under / over the player
    boolean touchLiquid;  // actually in water / lava
    boolean climb;        // ladder, vines, ...
    boolean special;      // cobweb, slime, pistons, bubble columns, ...
    boolean bounce;       // slime or bed
    boolean ground;       // standing on something solid right now
    boolean unloaded;     // part of the area isn't loaded on the server
    double slipMin = 0.6, slipMax = 0.6;
    String below = "air";

    static Env scan(World w, double x0, double y0, double z0, double x1, double y1, double z1, double hw, double ht) {
        Env e = new Env();
        BoundingBox swept = new BoundingBox(
                Math.min(x0, x1) - hw - SIDE, Math.min(y0, y1) - BELOW, Math.min(z0, z1) - hw - SIDE,
                Math.max(x0, x1) + hw + SIDE, Math.max(y0, y1) + ht + ABOVE, Math.max(z0, z1) + hw + SIDE);
        BoundingBox feet = new BoundingBox(x1 - hw, y1 - 0.03, z1 - hw, x1 + hw, y1 + 0.01, z1 + hw);
        BoundingBox body0 = new BoundingBox(x0 - hw, y0, z0 - hw, x0 + hw, y0 + ht, z0 + hw).expand(0.05);
        BoundingBox body1 = new BoundingBox(x1 - hw, y1, z1 - hw, x1 + hw, y1 + ht, z1 + hw).expand(0.05);

        double gMin = 2, gMax = 0;
        int bx0 = floor(swept.getMinX()), bx1 = floor(swept.getMaxX());
        int by0 = floor(swept.getMinY()) - 1, by1 = floor(swept.getMaxY()); // -1: fences/walls stick up 0.5
        int bz0 = floor(swept.getMinZ()), bz1 = floor(swept.getMaxZ());
        for (int bx = bx0; bx <= bx1; bx++) {
            for (int bz = bz0; bz <= bz1; bz++) {
                if (!w.isChunkLoaded(bx >> 4, bz >> 4)) {
                    e.unloaded = true;
                    continue;
                }
                for (int by = by0; by <= by1; by++) {
                    if (by < w.getMinHeight() || by >= w.getMaxHeight()) continue;
                    Block b = w.getBlockAt(bx, by, bz);
                    Material t = b.getType();
                    if (t.isAir()) continue;
                    BoundingBox cube = new BoundingBox(bx, by, bz, bx + 1, by + 1, bz + 1);

                    // fluids: only count if the player is really inside the water surface
                    double fh = fluidHeight(w, b, t);
                    if (fh > 0) {
                        BoundingBox fb = new BoundingBox(bx, by, bz, bx + 1, by + fh, bz + 1);
                        if (fb.overlaps(body0) || fb.overlaps(body1)) e.touchLiquid = true;
                    }
                    if (t == Material.WATER || t == Material.LAVA) continue;

                    if (cube.overlaps(swept)) {
                        if (Tag.CLIMBABLE.isTagged(t)) e.climb = true;
                        if (SPECIAL.contains(t) || Tag.BEDS.isTagged(t)) {
                            e.special = true;
                            if (t == Material.SLIME_BLOCK || Tag.BEDS.isTagged(t)) e.bounce = true;
                        }
                    }
                    for (BoundingBox bb : b.getCollisionShape().getBoundingBoxes()) {
                        bb.shift(bx, by, bz);
                        if (bb.overlaps(swept)) e.near = true;
                        if (bb.overlaps(feet)) {
                            e.ground = true;
                            double s = slip(t);
                            gMin = Math.min(gMin, s);
                            gMax = Math.max(gMax, s);
                            e.below = t.getKey().getKey();
                        }
                    }
                }
            }
        }
        if (e.ground) {
            e.slipMin = gMin;
            e.slipMax = gMax;
        } else {
            Block under = w.getBlockAt(floor(x1), floor(y1 - 0.2), floor(z1));
            e.below = under.getType().getKey().getKey();
        }
        return e;
    }

    /** Height of the fluid surface inside this block, 0 if it holds no fluid. */
    private static double fluidHeight(World w, Block b, Material t) {
        BlockData data;
        if (t == Material.WATER || t == Material.LAVA) {
            data = b.getBlockData();
            Material above = w.getBlockAt(b.getX(), b.getY() + 1, b.getZ()).getType();
            if (above == t) return 1.0;
            int level = data instanceof Levelled l ? l.getLevel() : 0;
            return level == 0 || level >= 8 ? 8 / 9.0 : (8 - level) / 9.0;
        }
        if (t == Material.BUBBLE_COLUMN || t == Material.KELP || t == Material.KELP_PLANT
                || t == Material.SEAGRASS || t == Material.TALL_SEAGRASS) return 1.0;
        data = b.getBlockData();
        if (data instanceof Waterlogged wl && wl.isWaterlogged()) return 8 / 9.0;
        return 0;
    }

    static double slip(Material t) {
        return switch (t) {
            case ICE, PACKED_ICE, FROSTED_ICE -> 0.98;
            case BLUE_ICE -> 0.989;
            case SLIME_BLOCK -> 0.8;
            default -> 0.6;
        };
    }

    static int floor(double v) {
        return (int) Math.floor(v);
    }
}
