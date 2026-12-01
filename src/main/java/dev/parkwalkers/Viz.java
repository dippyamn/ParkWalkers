package dev.parkwalkers;

import dev.parkwalkers.Graph.Node;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Authoring visuals, drawn with particles to the admins who turned them on. Nothing here touches the world
 * or the NPCs; it only reads state. All Minecraft-version-sensitive calls are in {@link Pen#dot}.
 *
 *  /parkwalk show   blue flame = node, orange flame on top = stop, green ring = radius,
 *                   white dots = links, tall white column = your chain anchor
 *  /parkwalk debug  yellow column = a group's anchor (dots ahead = its heading),
 *                   blue sparks = each person's current goal (+ a short line to it when close),
 *                   red angry clouds above a head = stuck, red columns on the ground = stuck hot spots
 */
final class Viz {
    private Viz() {}

    // ---- palette: swap particles here ----
    private static final Particle NODE = Particle.SOUL_FIRE_FLAME;
    private static final Particle STOP = Particle.FLAME;
    private static final Particle SELECTED = Particle.END_ROD;
    private static final Particle RING = Particle.HAPPY_VILLAGER;
    private static final Particle LINK = Particle.END_ROD;
    private static final Particle ANCHOR = Particle.WAX_ON;
    private static final Particle HEADING = Particle.GLOW;
    private static final Particle GOAL = Particle.ELECTRIC_SPARK;
    private static final Particle STUCK = Particle.ANGRY_VILLAGER;

    /** A person counts as "stuck" in the overlay after this many seconds of not getting anywhere. */
    static final double STUCK_SECONDS = 1.0;

    static final Set<UUID> showing = new HashSet<>();
    static final Set<UUID> debugging = new HashSet<>();
    private static int ticks;

    // ---------- stuck hot spots (recorded always, drawn in debug mode) ----------

    static final class Spot {
        final String dim;
        final double x, y, z;
        int count = 1;
        String where;
        Spot(String dim, double x, double y, double z, String where) {
            this.dim = dim; this.x = x; this.y = y; this.z = z; this.where = where;
        }
    }

    static final List<Spot> spots = new ArrayList<>();
    private static final int MAX_SPOTS = 64;

    /** Called when someone has been stuck long enough that the mod had to intervene. */
    static void recordStuck(Group g, Npc n) {
        for (Spot s : spots) {
            double dx = s.x - n.x, dz = s.z - n.z;
            if (s.dim.equals(g.dim) && dx * dx + dz * dz < 1.5 * 1.5) { s.count++; return; }
        }
        String where = g.from.name + (g.to != null ? " -> " + g.to.name : "");
        if (spots.size() >= MAX_SPOTS) spots.remove(0);
        spots.add(new Spot(g.dim, n.x, n.y, n.z, where));
    }

    static void reset() {
        showing.clear();
        debugging.clear();
        spots.clear();
    }

    // ---------- tick ----------

    static void tick() {
        if (showing.isEmpty() && debugging.isEmpty()) return;
        Config cfg = Manager.config;
        if (++ticks % Math.max(1, cfg.vizIntervalTicks) != 0) return;
        for (Player p : Bukkit.getOnlinePlayers()) {
            boolean sh = showing.contains(p.getUniqueId()), db = debugging.contains(p.getUniqueId());
            if (!sh && !db) continue;
            String dim = Manager.dimId(p.getWorld());
            Pen pen = new Pen(p, cfg.vizMaxParticles, cfg.vizRange);
            StringBuilder bar = new StringBuilder();
            if (sh) {
                drawGraph(pen, dim, ParkCommands.anchorOf(p.getUniqueId()));
                bar.append(nodeInfo(p, dim));
            }
            if (db) {
                drawDebug(pen, dim);
                if (bar.length() > 0) bar.append("  |  ");
                bar.append(debugInfo(p, dim));
            }
            actionBar(p, bar.toString());
        }
    }

    private static void actionBar(Player p, String text) {
        p.sendActionBar(Component.text(text));
    }

    // ---------- /parkwalk show ----------

    private static void drawGraph(Pen pen, String dim, String anchorName) {
        List<Node> nodes = Manager.graph.nodesIn(dim);
        for (Node n : nodes) {
            if (!pen.near(n.x, n.z, n.radius + 2)) continue;
            boolean sel = n.name.equals(anchorName);
            for (int i = 0; i < 3; i++) pen.dot(NODE, n.x, n.y + 0.2 + i * 0.7, n.z);
            if (n.dwellMax > 0) { pen.dot(STOP, n.x, n.y + 2.3, n.z); pen.dot(STOP, n.x, n.y + 2.8, n.z); }
            if (sel) for (int i = 0; i < 4; i++) pen.dot(SELECTED, n.x, n.y + 3.3 + i * 0.6, n.z);
        }
        for (Node n : nodes) {
            if (!pen.near(n.x, n.z, n.radius + 2)) continue;
            pen.ring(RING, n.x, n.y + 0.15, n.z, n.radius);
        }
        for (Node n : nodes) {
            for (Node o : n.neighbors) {
                if (n.name.compareTo(o.name) >= 0) continue; // each link once
                if (pen.segDist2(n.x, n.z, o.x, o.z) > pen.range2) continue;
                double len = n.dist(o);
                int steps = (int) Math.ceil(len / 2.0);
                for (int i = 1; i < steps; i++) {
                    double t = i / (double) steps;
                    pen.dot(LINK, n.x + (o.x - n.x) * t, n.y + (o.y - n.y) * t + 0.3, n.z + (o.z - n.z) * t);
                }
            }
        }
    }

    private static String nodeInfo(Player p, String dim) {
        Node n = Manager.graph.nearest(dim, p.getX(), p.getY(), p.getZ());
        if (n == null) return "no nodes in this dimension";
        double d = Math.sqrt((n.x - p.getX()) * (n.x - p.getX()) + (n.y - p.getY()) * (n.y - p.getY())
                + (n.z - p.getZ()) * (n.z - p.getZ()));
        if (d > 8) return String.format(Locale.ROOT, "nearest node: %s (%.0f m)", n.name, d);
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "node %s  r=%.1f  w=%.1f  %d links", n.name, n.radius, n.weight, n.links.size()));
        if (n.dwellMax > 0) sb.append(String.format(Locale.ROOT, "  stop %.0f-%.0fs", n.dwellMin, n.dwellMax));
        if (n.neighbors.isEmpty()) sb.append("  (NOT LINKED)");
        return sb.toString();
    }

    // ---------- /parkwalk debug ----------

    private static void drawDebug(Pen pen, String dim) {
        for (Group g : Manager.groups) {
            if (!g.dim.equals(dim) || !pen.near(g.x, g.z, 12)) continue;
            for (int i = 0; i < 3; i++) pen.dot(ANCHOR, g.x, g.y + 0.2 + i * 0.7, g.z);
            double r = Math.toRadians(g.heading), fx = -Math.sin(r), fz = Math.cos(r);
            pen.dot(HEADING, g.x + fx * 1.2, g.y + 0.5, g.z + fz * 1.2);
            pen.dot(HEADING, g.x + fx * 2.2, g.y + 0.5, g.z + fz * 2.2);
            if (g.viewers.isEmpty()) continue; // only viewed groups have live per-person state
            for (Npc n : g.members) {
                if (!pen.near(n.x, n.z, 2)) continue;
                double gy = n.y + 0.2;
                pen.dot(GOAL, n.gx, gy, n.gz);
                if (pen.dist2(n.x, n.z) < 12 * 12) {
                    for (int i = 1; i <= 3; i++) {
                        double t = i / 4.0;
                        pen.dot(GOAL, n.x + (n.gx - n.x) * t, n.y + 1.0 + (gy - n.y - 1.0) * t, n.z + (n.gz - n.z) * t);
                    }
                }
                if (n.stuck > STUCK_SECONDS) pen.dot(STUCK, n.x, n.y + 2.3, n.z);
            }
        }
        for (Spot s : spots) {
            if (!s.dim.equals(dim) || !pen.near(s.x, s.z, 2)) continue;
            for (int i = 0; i < 3; i++) pen.dot(STUCK, s.x, s.y + 0.3 + i * 0.8, s.z);
        }
    }

    private static String debugInfo(Player p, String dim) {
        int groups = 0, viewed = 0, people = 0, stuck = 0;
        Npc nearest = null;
        double nd = 6.0 * 6.0;
        for (Group g : Manager.groups) {
            if (!g.dim.equals(dim)) continue;
            groups++;
            if (g.viewers.isEmpty()) continue;
            viewed++;
            for (Npc n : g.members) {
                people++;
                if (n.stuck > STUCK_SECONDS) stuck++;
                double dx = n.x - p.getX(), dy = n.y - p.getY(), dz = n.z - p.getZ();
                double d = dx * dx + dy * dy + dz * dz;
                if (d < nd) { nd = d; nearest = n; }
            }
        }
        String s = String.format(Locale.ROOT, "%d groups (%d viewed)  %d people  %d stuck  %d hot spots",
                groups, viewed, people, stuck, spots.size());
        if (nearest != null) {
            double gd = Math.hypot(nearest.gx - nearest.x, nearest.gz - nearest.z);
            double spd = Math.hypot(nearest.vx, nearest.vz);
            s += String.format(Locale.ROOT, "  |  nearest: %s %s, goal %.1f m, speed %.1f, stuck %.1fs",
                    nearest.role, nearest.mode, gd, spd, nearest.stuck);
        }
        return s;
    }

    // ---------- particle pen ----------

    /** Sends particles to ONE player, with a range cull and a per-redraw packet budget. */
    private static final class Pen {
        final Player p;
        final double px, pz, range2;
        int budget;

        Pen(Player p, int budget, double range) {
            this.p = p; this.budget = budget;
            this.px = p.getX(); this.pz = p.getZ();
            this.range2 = range * range;
        }

        double dist2(double x, double z) { return (x - px) * (x - px) + (z - pz) * (z - pz); }

        /** Is something at (x,z) with this extra reach inside draw range? */
        boolean near(double x, double z, double reach) {
            double r = Math.sqrt(range2) + reach;
            return dist2(x, z) <= r * r;
        }

        /** Squared horizontal distance from the player to a segment. */
        double segDist2(double ax, double az, double bx, double bz) {
            double dx = bx - ax, dz = bz - az, l2 = dx * dx + dz * dz;
            double t = l2 < 1e-9 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (pz - az) * dz) / l2));
            return dist2(ax + dx * t, az + dz * t);
        }

        void dot(Particle type, double x, double y, double z) {
            if (budget <= 0 || dist2(x, z) > range2) return;
            budget--;
            p.spawnParticle(type, x, y, z, 1, 0.0, 0.0, 0.0, 0.0); // only this player receives it
        }

        void ring(Particle type, double cx, double y, double cz, double radius) {
            int pts = (int) Math.max(8, Math.min(48, Math.ceil(2 * Math.PI * radius / 1.5)));
            for (int i = 0; i < pts; i++) {
                double a = 2 * Math.PI * i / pts;
                dot(type, cx + Math.cos(a) * radius, y, cz + Math.sin(a) * radius);
            }
        }
    }
}
