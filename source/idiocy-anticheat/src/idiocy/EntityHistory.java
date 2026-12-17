package idiocy;

import org.bukkit.entity.Entity;
import org.bukkit.util.BoundingBox;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Where entities near players were over the last two seconds. A player with
 * 100ms ping sees everyone where they were a few ticks ago, so reach and aim
 * checks test against every recent spot, not just the current one.
 */
final class EntityHistory {
    private static final int KEEP = 40;
    private final Map<Integer, ArrayDeque<double[]>> map = new HashMap<>();

    void record(Entity e, int tick) {
        ArrayDeque<double[]> q = map.computeIfAbsent(e.getEntityId(), k -> new ArrayDeque<>());
        if (!q.isEmpty() && q.peekLast()[0] == tick) return;
        BoundingBox b = e.getBoundingBox();
        q.addLast(new double[]{tick, b.getMinX(), b.getMinY(), b.getMinZ(), b.getMaxX(), b.getMaxY(), b.getMaxZ()});
        while (q.size() > KEEP) q.pollFirst();
    }

    /** Boxes from fromTick up to now, newest last. Always includes the entity's current box. */
    List<BoundingBox> since(Entity e, int fromTick) {
        List<BoundingBox> out = new ArrayList<>();
        ArrayDeque<double[]> q = map.get(e.getEntityId());
        if (q != null) {
            for (double[] r : q) {
                if (r[0] >= fromTick) out.add(new BoundingBox(r[1], r[2], r[3], r[4], r[5], r[6]));
            }
        }
        out.add(e.getBoundingBox());
        return out;
    }

    /** The entity's box `ticksAgo` ticks back, or null. */
    BoundingBox at(Entity e, int tick) {
        ArrayDeque<double[]> q = map.get(e.getEntityId());
        if (q == null) return null;
        for (double[] r : q) if (r[0] == tick) return new BoundingBox(r[1], r[2], r[3], r[4], r[5], r[6]);
        return null;
    }

    void cleanup(int tick) {
        map.values().removeIf(q -> q.isEmpty() || q.peekLast()[0] < tick - KEEP);
    }
}
