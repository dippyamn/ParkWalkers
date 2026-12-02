package dev.parkwalkers;

import dev.parkwalkers.Graph.Node;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import org.bukkit.Bukkit;
import org.bukkit.World;

/**
 * Terrain-aware routes for graph edges. A link between two nodes is no longer a straight line: when a player
 * is near (chunks loaded) the edge is run through a bounded A* over walkable block columns, smoothed, and cached.
 * Unviewed groups keep using straight-line math; if no route is found (blocked, unloaded) the edge stays straight.
 */
final class Pathing {
    private Pathing() {}

    /** A polyline with cumulative distances. */
    static final class Route {
        final double[] x, y, z, cum;
        final double total;

        Route(List<double[]> pts) {
            int n = pts.size();
            x = new double[n]; y = new double[n]; z = new double[n]; cum = new double[n];
            for (int i = 0; i < n; i++) {
                double[] p = pts.get(i);
                x[i] = p[0]; y[i] = p[1]; z[i] = p[2];
                if (i > 0) {
                    double dx = x[i] - x[i - 1], dy = y[i] - y[i - 1], dz = z[i] - z[i - 1];
                    cum[i] = cum[i - 1] + Math.sqrt(dx * dx + dy * dy + dz * dz);
                }
            }
            total = Math.max(0.01, cum[n - 1]);
        }

        Route reversed() {
            List<double[]> pts = new ArrayList<>();
            for (int i = x.length - 1; i >= 0; i--) pts.add(new double[] {x[i], y[i], z[i]});
            return new Route(pts);
        }

        private int seg(double s) {
            int lo = 0, hi = cum.length - 2;
            while (lo < hi) {
                int mid = (lo + hi + 1) >>> 1;
                if (cum[mid] <= s) lo = mid; else hi = mid - 1;
            }
            return lo;
        }

        /** Position at distance s along the route -> out[0..2]. */
        void at(double s, double[] out) {
            s = Math.max(0, Math.min(total, s));
            int i = seg(s);
            double len = cum[i + 1] - cum[i];
            double t = len < 1e-9 ? 0 : (s - cum[i]) / len;
            out[0] = x[i] + (x[i + 1] - x[i]) * t;
            out[1] = y[i] + (y[i + 1] - y[i]) * t;
            out[2] = z[i] + (z[i + 1] - z[i]) * t;
        }

        /** Facing (degrees) of the segment at distance s, or NaN for a degenerate segment. */
        float heading(double s) {
            int i = seg(Math.max(0, Math.min(total, s)));
            double dx = x[i + 1] - x[i], dz = z[i + 1] - z[i];
            if (dx * dx + dz * dz < 1e-6) return Float.NaN;
            return (float) Math.toDegrees(Math.atan2(-dx, dz));
        }
    }

    private record Entry(Route route, int retryAt) {}

    private static final Map<String, Entry> cache = new HashMap<>();
    private static int budget;

    static void newTick() { budget = Manager.config.pathBudgetPerTick; }

    static void clearCache() { cache.clear(); }

    private static String key(Node a, Node b) {
        return a.name + "@" + a.x + "," + a.y + "," + a.z + ">" + b.name + "@" + b.x + "," + b.y + "," + b.z;
    }

    /**
     * @param compute allow running A* now (a player is near, so chunks are loaded). Returns null if there is
     *                no cached route and none could be computed right now: use the straight line.
     */
    static Route get(World w, Node a, Node b, boolean compute) {
        if (!Manager.config.pathfinding) return null;
        boolean swap = a.name.compareTo(b.name) > 0;
        Node ca = swap ? b : a, cb = swap ? a : b;
        String k = key(ca, cb);
        Entry e = cache.get(k);
        int now = Bukkit.getCurrentTick();
        if (e != null) {
            if (e.route() == null && now < e.retryAt()) return null;
            if (e.route() != null) return swap ? e.route().reversed() : e.route();
        }
        if (!compute || budget <= 0) return null;
        budget--;
        Route r = find(w, ca, cb);
        if (cache.size() > 4000) cache.clear();
        cache.put(k, new Entry(r, now + (int) (Manager.config.pathRetrySeconds * 20)));
        return r == null ? null : (swap ? r.reversed() : r);
    }

    // ---------- A* over walkable block columns ----------

    private static final class Cell {
        final int x, z;
        double y, g, f;
        Cell parent;
        boolean closed;
        Cell(int x, int z) { this.x = x; this.z = z; }
    }

    private static long id(int x, int z) { return ((long) x << 32) ^ (z & 0xffffffffL); }

    private static final int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

    private static Route find(World w, Node a, Node b) {
        Config cfg = Manager.config;
        double straight = Math.sqrt((a.x - b.x) * (a.x - b.x) + (a.z - b.z) * (a.z - b.z));
        if (straight > cfg.pathMaxDistance) return null;
        int sx = M.floor(a.x), sz = M.floor(a.z), gx = M.floor(b.x), gz = M.floor(b.z);
        int pad = 20;
        int minX = Math.min(sx, gx) - pad, maxX = Math.max(sx, gx) + pad;
        int minZ = Math.min(sz, gz) - pad, maxZ = Math.max(sz, gz) + pad;

        double sy = Terrain.ground(w, sx + 0.5, sz + 0.5, a.y);
        if (Double.isNaN(sy)) return null;

        Map<Long, Cell> cells = new HashMap<>();
        PriorityQueue<Cell> open = new PriorityQueue<>((p, q) -> Double.compare(p.f, q.f));
        Cell start = new Cell(sx, sz);
        start.y = sy;
        start.f = Math.hypot(gx - sx, gz - sz);
        cells.put(id(sx, sz), start);
        open.add(start);

        int expansions = 0;
        Cell goal = null;
        while (!open.isEmpty()) {
            Cell c = open.poll();
            if (c.closed) continue;
            c.closed = true;
            if (Math.abs(c.x - gx) <= 1 && Math.abs(c.z - gz) <= 1 && Math.abs(c.y - b.y) <= 1.6) { goal = c; break; }
            if (++expansions > cfg.pathMaxExpansions) return null;
            for (int[] d : DIRS) {
                int nx = c.x + d[0], nz = c.z + d[1];
                if (nx < minX || nx > maxX || nz < minZ || nz > maxZ) continue;
                Cell n = cells.get(id(nx, nz));
                if (n != null && n.closed) continue;
                double ny = Terrain.ground(w, nx + 0.5, nz + 0.5, c.y);
                if (Double.isNaN(ny)) continue;
                boolean diag = d[0] != 0 && d[1] != 0;
                if (diag && (Double.isNaN(Terrain.ground(w, c.x + d[0] + 0.5, c.z + 0.5, c.y))
                        || Double.isNaN(Terrain.ground(w, c.x + 0.5, c.z + d[1] + 0.5, c.y)))) continue;
                double g = c.g + (diag ? 1.4142 : 1.0) + 0.3 * Math.abs(ny - c.y);
                if (n == null) {
                    n = new Cell(nx, nz);
                    cells.put(id(nx, nz), n);
                } else if (g >= n.g) {
                    continue;
                }
                n.y = ny; n.g = g; n.parent = c;
                n.f = g + Math.hypot(gx - nx, gz - nz);
                open.add(n);
            }
        }
        if (goal == null) return null;

        List<double[]> raw = new ArrayList<>();
        for (Cell c = goal; c != null; c = c.parent) raw.add(new double[] {c.x + 0.5, c.y, c.z + 0.5});
        Collections.reverse(raw);
        raw.set(0, new double[] {a.x, a.y, a.z});
        raw.add(new double[] {b.x, b.y, b.z});
        return new Route(smooth(w, raw));
    }

    /** String-pulling: skip waypoints while the straight line between the kept points stays walkable. */
    private static List<double[]> smooth(World w, List<double[]> pts) {
        List<double[]> out = new ArrayList<>();
        int n = pts.size() - 1, i = 0;
        out.add(pts.get(0));
        while (i < n) {
            int j = Math.min(n, i + 12);
            while (j > i + 1 && !lineClear(w, pts.get(i), pts.get(j))) j--;
            out.add(pts.get(j));
            i = j;
        }
        return out;
    }

    private static boolean lineClear(World w, double[] p, double[] q) {
        double dx = q[0] - p[0], dz = q[2] - p[2];
        double len = Math.sqrt(dx * dx + dz * dz);
        if (len < 0.5) return true;
        int steps = (int) Math.ceil(len / 0.4);
        double nx = -dz / len * 0.35, nz = dx / len * 0.35; // sideways probe: keeps people off wall corners
        double cy = p[1];
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            double px = p[0] + dx * t, pz = p[2] + dz * t;
            double g = Terrain.ground(w, px, pz, cy);
            if (Double.isNaN(g)) return false;
            if (Double.isNaN(Terrain.ground(w, px + nx, pz + nz, g))) return false;
            if (Double.isNaN(Terrain.ground(w, px - nx, pz - nz, g))) return false;
            cy = g;
        }
        return Math.abs(cy - q[1]) <= 1.1;
    }
}
