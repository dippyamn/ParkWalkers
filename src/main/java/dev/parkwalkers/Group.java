package dev.parkwalkers;

import dev.parkwalkers.Graph.Node;
import dev.parkwalkers.Npc.Role;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;

/**
 * A family/friend group, in two levels of detail:
 *  - COARSE (always, ~free): one "anchor" point walks the hand-authored node graph. Pure math.
 *  - FINE (only while a player can see the group): every member steers individually toward a goal
 *    derived from the anchor, avoiding blocks, each other and real players.
 */
final class Group {
    private static final Random RNG = new Random();
    /** Steering probe angles (degrees); sign is flipped by each person's preferred avoid side. */
    private static final double[] OFFS = {0, 35, -35, 70, -70, 110, -110, 150, -150};

    final Config.Rule rule;
    final String dim;
    final List<Npc> members = new ArrayList<>();
    final Set<Player> viewers = new HashSet<>();

    Node from, to, prev;
    /** Terrain-aware polyline for the current edge (null = straight line). */
    Pathing.Route route;
    /** Planner groups pick a destination and follow the shortest route; the others pick a random next node at every junction. */
    boolean planner;
    private final List<Node> plan = new ArrayList<>();
    private Node dest;
    private static final double[] TMP = new double[3];
    double edgeLen = 1, progress, speed, dwell, speedFactor = 1;
    double x, y, z;
    float heading, targetHeading;

    private double age;
    private World world;

    private Group(Config.Rule rule) {
        this.rule = rule;
        this.dim = rule.dimension;
    }

    // ---------- creation ----------

    static Group create(Config.Rule rule) {
        List<Node> pool = Manager.graph.nodesIn(rule.dimension);
        if (pool.isEmpty()) return null;
        Group g = new Group(rule);
        g.planner = RNG.nextDouble() < Manager.config.destinationFraction;
        g.place(pool.get(RNG.nextInt(pool.size())));

        Config cfg = Manager.config;
        int size = rule.minSize + RNG.nextInt(Math.max(1, rule.maxSize - rule.minSize + 1));
        List<String> skins = pickFrom(cfg.skins, size);
        List<String> names = pickFrom(cfg.names, size);
        for (int i = 0; i < size; i++) {
            String skin = skins.get(i);
            Role role = Role.FOLLOWER;
            double mul = 0.9 + RNG.nextDouble() * 0.2;
            if (i > 0) { // member 0 is always a steady follower so each group has a core
                double roll = RNG.nextDouble();
                if (roll < cfg.slowFraction) {
                    role = Role.STRAGGLER;
                    mul = lerp(cfg.slowMultiplierMin, cfg.slowMultiplierMax);
                } else if (roll < cfg.slowFraction + cfg.fastFraction) {
                    mul = lerp(cfg.fastMultiplierMin, cfg.fastMultiplierMax);
                    if (RNG.nextDouble() < cfg.orbitFraction) role = Role.ORBITER;
                }
            }
            double along = role == Role.STRAGGLER ? 2.0 + RNG.nextDouble() * 2.5 : (RNG.nextDouble() * 2 - 1) * 1.5;
            double lane = (RNG.nextDouble() * 2 - 1) * 0.9;
            double orbitR = 2.5 + RNG.nextDouble() * 2.5;
            double orbitRate = (0.5 + RNG.nextDouble() * 0.7) * (RNG.nextBoolean() ? 1 : -1);
            Npc n = new Npc(randomType(), skin, role, mul, along, lane, orbitR, orbitRate);
            n.name = names.get(i);
            n.group = g;
            g.members.add(n);
        }
        return g;
    }

    /** One entry (or null if the list is empty) per member, random, without repeats inside a group while the list is big enough. */
    private static List<String> pickFrom(List<String> source, int size) {
        Config cfg = Manager.config;
        List<String> pool = new ArrayList<>(source);
        Collections.shuffle(pool, RNG);
        List<String> out = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            out.add(pool.isEmpty() ? null
                    : (cfg.uniqueSkinsPerGroup && i < pool.size()) ? pool.get(i) : pool.get(RNG.nextInt(pool.size())));
        }
        return out;
    }

    /** Re-roll everyone's skin and name after either list changed. Visible people are respawned by sendMoves(). */
    void reskin() {
        List<String> skins = pickFrom(Manager.config.skins, members.size());
        List<String> names = pickFrom(Manager.config.names, members.size());
        for (int i = 0; i < members.size(); i++) {
            Npc n = members.get(i);
            n.skin = skins.get(i);
            n.name = names.get(i);
            n.despawn(); // viewed groups: sendMoves() recreates and re-shows the entity with the new skin
        }
    }

    /** Update name tags on live entities without respawning. */
    void refreshNames() {
        for (Npc n : members) {
            if (n.entity != null && n.entity.isValid()) Appearance.applyName(n.entity, n.name, Manager.config.showNames);
        }
    }

    private static double lerp(double a, double b) { return a + RNG.nextDouble() * Math.max(0, b - a); }

    private static EntityType randomType() {
        List<String> types = Manager.config.entityTypes;
        String t = types.isEmpty() ? "minecraft:villager" : types.get(RNG.nextInt(types.size()));
        NamespacedKey key = NamespacedKey.fromString(t.toLowerCase());
        EntityType et = key == null ? null : Registry.ENTITY_TYPE.get(key);
        // unknown on this server version (e.g. mannequin before 1.21.9) or not spawnable -> villager
        if (et == null || et.getEntityClass() == null || !et.isSpawnable()) return EntityType.VILLAGER;
        return et;
    }

    /** Put the anchor on a random point of an edge starting at {@code node}. */
    private void place(Node node) {
        from = node;
        prev = null;
        plan.clear();
        dest = null;
        route = null;
        dwell = 0;
        speedFactor = 1;
        speed = Manager.config.minSpeed + RNG.nextDouble() * Math.max(0, Manager.config.maxSpeed - Manager.config.minSpeed);
        pickNext();
        progress = to == null ? 0 : RNG.nextDouble() * edgeLen;
        heading = targetHeading;
        placeOnEdge();
    }

    // ---------- graph validity (after edits) ----------

    /** @return false if the group can no longer exist (dimension has no nodes). */
    boolean validate() {
        boolean broken = from.removed || (to != null && (to.removed || !from.neighbors.contains(to)));
        if (broken) {
            hideAll();
            List<Node> pool = Manager.graph.nodesIn(dim);
            if (pool.isEmpty()) return false;
            place(pool.get(RNG.nextInt(pool.size())));
        } else if (to == null) {
            plan.clear();
            dest = null;
            pickNext();
        } else {
            // A node may have been moved (or links edited): keep the same relative position on the (new) edge.
            plan.clear();
            dest = null;
            loadEdge(progress / Math.max(0.01, edgeLen));
            placeOnEdge();
        }
        return true;
    }

    // ---------- coarse simulation (every tick, all groups) ----------

    void tick() {
        age++;
        if (viewers.isEmpty()) speedFactor = 1;
        if (to == null) return;
        if (route == null && !viewers.isEmpty() && world != null && ((int) age & 7) == 0) resolveRoute();
        if (dwell > 0) { dwell--; return; }

        progress += speed * speedFactor / 20.0;
        for (int guard = 0; guard < 8 && to != null && progress >= edgeLen; guard++) {
            double carry = progress - edgeLen;
            prev = from;
            from = to;
            boolean atDest = planner && from == dest;
            pickNext();
            if (from.dwellMax > 0 && (!planner || atDest)) {
                dwell = (from.dwellMin + RNG.nextDouble() * Math.max(0, from.dwellMax - from.dwellMin)) * 20.0;
                progress = 0;
                break;
            }
            progress = carry;
        }
        placeOnEdge();
        heading = approach(heading, targetHeading, 14f);
    }

    private void pickNext() {
        List<Node> nb = from.neighbors;
        if (nb.isEmpty()) { to = null; route = null; return; }
        Node choice = null;
        if (planner) {
            if (!plan.isEmpty() && !nb.contains(plan.get(0))) { plan.clear(); dest = null; }
            if (plan.isEmpty()) {
                List<Node> trip = Graph.randomTrip(from, RNG, Manager.config.minTripDistance);
                if (trip != null && !trip.isEmpty()) { plan.addAll(trip); dest = trip.get(trip.size() - 1); }
            }
            if (!plan.isEmpty()) choice = plan.remove(0);
        }
        if (choice == null) {
            if (nb.size() == 1) {
                choice = nb.get(0);
            } else {
                double total = 0;
                for (Node n : nb) if (n != prev) total += Math.max(0.0001, n.weight);
                double r = RNG.nextDouble() * total;
                for (Node n : nb) {
                    if (n == prev) continue;
                    r -= Math.max(0.0001, n.weight);
                    if (r <= 0) { choice = n; break; }
                }
                if (choice == null) choice = nb.get(RNG.nextInt(nb.size()));
            }
        }
        to = choice;
        loadEdge(-1);
    }

    /** Set up the edge from->to: terrain route if one is known (or can be computed now), else a straight line. */
    private void loadEdge(double keepFraction) {
        if (to == null) { route = null; return; }
        route = Pathing.get(world, from, to, !viewers.isEmpty() && world != null);
        edgeLen = route != null ? route.total : Math.max(0.01, from.dist(to));
        float h = route != null ? route.heading(0) : Float.NaN;
        if (Float.isNaN(h)) {
            double dx = to.x - from.x, dz = to.z - from.z;
            if (dx * dx + dz * dz > 1e-6) h = (float) Math.toDegrees(Math.atan2(-dx, dz));
        }
        if (!Float.isNaN(h)) targetHeading = h;
        if (keepFraction >= 0) progress = Math.min(1.0, keepFraction) * edgeLen;
    }

    /** A viewed group on a straight edge: try to get a terrain route now (keeps its relative position). */
    private void resolveRoute() {
        if (to == null || world == null) return;
        Pathing.Route r = Pathing.get(world, from, to, true);
        if (r == null) return;
        double frac = progress / Math.max(0.01, edgeLen);
        route = r;
        edgeLen = r.total;
        progress = frac * edgeLen;
        placeOnEdge();
    }

    private void placeOnEdge() {
        if (to == null) { x = from.x; y = from.y; z = from.z; return; }
        if (route != null) {
            route.at(progress, TMP);
            x = TMP[0]; y = TMP[1]; z = TMP[2];
            float h = route.heading(progress);
            if (!Float.isNaN(h)) targetHeading = h;
            return;
        }
        double t = Math.min(1.0, progress / edgeLen);
        x = from.x + (to.x - from.x) * t;
        y = from.y + (to.y - from.y) * t;
        z = from.z + (to.z - from.z) * t;
    }

    private static float approach(float cur, float target, float max) {
        float d = M.wrapDegrees(target - cur);
        if (Math.abs(d) <= max) return cur + d;
        return cur + Math.signum(d) * max;
    }

    /** Half-width of the walkable corridor at the anchor (blocks). */
    private double corridorWidth() {
        if (to == null || dwell > 0) return from.radius;
        double t = Math.min(1.0, progress / edgeLen);
        return from.radius + (to.radius - from.radius) * t;
    }

    // ---------- fine simulation (only while viewed) ----------

    private void initMembers(World lv) {
        speedFactor = 1;
        List<Npc> placed = new ArrayList<>();
        for (Npc n : members) {
            boolean ok = false;
            for (int t = 0; t < 10 && !ok; t++) {
                double a = RNG.nextDouble() * 2 * Math.PI;
                double rad = (placed.isEmpty() ? 0.2 : 0.6) + RNG.nextDouble() * 1.8;
                double px = x + Math.cos(a) * rad, pz = z + Math.sin(a) * rad;
                double gy = Manager.config.blockAvoidance ? Terrain.ground(lv, px, pz, y) : y;
                if (Double.isNaN(gy)) continue;
                boolean clear = true;
                for (Npc o : placed) {
                    double dx = o.x - px, dz = o.z - pz;
                    if (dx * dx + dz * dz < 0.5 * 0.5) { clear = false; break; }
                }
                if (!clear) continue;
                n.x = px; n.y = gy; n.z = pz;
                ok = true;
            }
            if (!ok) { n.x = x + (RNG.nextDouble() - 0.5) * 0.4; n.z = z + (RNG.nextDouble() - 0.5) * 0.4; n.y = y; }
            n.vx = n.vz = 0;
            n.yaw = heading;
            n.idleYaw = heading;
            n.hasWander = false;
            n.pause = RNG.nextDouble() * 2;
            n.stuck = 0;
            n.lookTimer = 0;
            n.watch = 0;
            n.watchCool = 0;
            placed.add(n);
        }
    }

    private boolean walkable(double gx, double gz) {
        return !Manager.config.blockAvoidance || !Double.isNaN(Terrain.ground(world, gx, gz, y));
    }

    void simulate(double dt, Grid grid) {
        if (world == null || viewers.isEmpty()) return;
        Config cfg = Manager.config;
        boolean dwelling = dwell > 0;
        double w = corridorWidth();
        double r = Math.toRadians(heading);
        double fx = -Math.sin(r), fz = Math.cos(r), px = Math.cos(r), pz = Math.sin(r);
        double far = Math.max(cfg.leashRadius * 3.0, 20.0);
        double maxD2 = 0;
        boolean anyLoud = false;
        for (Player p : viewers) {
            if (!Manager.spectator(p) && Manager.state(p).loud > 0) { anyLoud = true; break; }
        }

        for (Npc n : members) {
            double ax = x - n.x, az = z - n.z;
            double dA2 = ax * ax + az * az;
            if (dA2 > far * far && nearestViewer(n, cfg.unstickMinPlayerDistance) == null) { unstick(n); continue; }
            maxD2 = Math.max(maxD2, dA2);

            double gx, gz, vmax;
            if (n.watchCool > 0) n.watchCool -= dt;
            if (cfg.startleEnabled && anyLoud) triggerStartle(n);
            if (n.startle > 0) {
                // Spooked: freeze for a beat and face the disturbance, then back away from it.
                n.startle -= dt;
                n.hasWander = false;
                if (n.reaction > 0) {
                    n.mode = "startled (frozen)";
                    n.reaction -= dt;
                    n.idleYaw = (float) Math.toDegrees(Math.atan2(-(n.fx - n.x), n.fz - n.z));
                    n.lookTimer = 1.0;
                    gx = n.x; gz = n.z; vmax = 0;
                } else {
                    n.mode = "backing away";
                    double ox = n.x - n.fx, oz = n.z - n.fz;
                    double ol = Math.sqrt(ox * ox + oz * oz);
                    if (ol < 1e-6) { ox = 1; oz = 0; ol = 1; }
                    gx = n.x + ox / ol * 3.0;
                    gz = n.z + oz / ol * 3.0;
                    vmax = cfg.startleSpeed * (0.6 + 0.4 * n.skittish);
                }
            } else if (n.watch > 0) {
                // Unbothered but curious: stop and follow the player with their head for a moment.
                n.watch -= dt;
                if (n.watch <= 0) n.watchCool = cfg.watchCooldownSeconds;
                n.hasWander = false;
                n.mode = "watching you";
                Player wp = nearestViewer(n, Math.max(cfg.startleRadius * 2, 12.0));
                if (wp != null) { n.fx = wp.getX(); n.fz = wp.getZ(); }
                n.idleYaw = (float) Math.toDegrees(Math.atan2(-(n.fx - n.x), n.fz - n.z));
                n.lookTimer = 1.0;
                gx = n.x; gz = n.z; vmax = 0;
            } else if (dwelling) {
                // Explore the stop's area: amble to random spots, linger, repeat.
                if (n.pause > 0) {
                    n.pause -= dt;
                } else if (!n.hasWander) {
                    pickWander(n);
                }
                if (n.pause <= 0 && n.hasWander) {
                    n.mode = "wandering stop area";
                    gx = n.wx; gz = n.wz;
                    vmax = speed * n.speedMul * 0.55;
                    double dx = gx - n.x, dz = gz - n.z;
                    if (dx * dx + dz * dz < 0.16) { n.hasWander = false; n.pause = pauseFor(n); }
                } else {
                    n.mode = "lingering";
                    gx = n.x; gz = n.z; vmax = 0;
                }
            } else {
                n.hasWander = false;
                n.mode = switch (n.role) { case ORBITER -> "orbiting group"; case STRAGGLER -> "straggling"; default -> "following"; };
                switch (n.role) {
                    case ORBITER -> {
                        n.orbitAngle += n.orbitRate * dt;
                        double rr = Math.min(n.orbitR, Math.max(1.5, w + 1.0));
                        gx = x + Math.cos(n.orbitAngle) * rr;
                        gz = z + Math.sin(n.orbitAngle) * rr;
                    }
                    case STRAGGLER -> {
                        double along = -n.along + Math.sin(age * n.f1 + n.p1);
                        double lat = M.clamp(n.lane + 0.3 * Math.sin(age * n.f3 + n.p3), -1.0, 1.0) * w * 0.9;
                        gx = x + fx * along + px * lat;
                        gz = z + fz * along + pz * lat;
                    }
                    default -> {
                        double along = n.along + Math.sin(age * n.f1 + n.p1);
                        double lat = M.clamp(n.lane + 0.3 * Math.sin(age * n.f3 + n.p3), -1.0, 1.0) * w * 0.9;
                        gx = x + fx * along + px * lat;
                        gz = z + fz * along + pz * lat;
                    }
                }
                vmax = speed * n.speedMul;
                if (dA2 > cfg.leashRadius * cfg.leashRadius) vmax = Math.max(vmax, speed * 1.35); // hurry back
                if (!walkable(gx, gz)) { gx = x; gz = z; n.mode += " (goal in wall -> anchor)"; } // goal inside a wall -> aim at the anchor instead
            }
            n.gx = gx; n.gz = gz; n.vmax = vmax;
            steer(n, dt, gx, gz, vmax, grid);
        }

        // The anchor waits for stragglers.
        double lim = cfg.leashRadius * 1.3;
        double target = maxD2 > lim * lim ? 0.35 : 1.0;
        speedFactor += (target - speedFactor) * 0.25;
    }

    private void pickWander(Npc n) {
        double R = Math.max(0.5, from.radius);
        for (int t = 0; t < 6; t++) {
            double a = RNG.nextDouble() * 2 * Math.PI, d = R * Math.sqrt(RNG.nextDouble());
            double gx = from.x + Math.cos(a) * d, gz = from.z + Math.sin(a) * d;
            if (!Manager.config.blockAvoidance || !Double.isNaN(Terrain.ground(world, gx, gz, from.y))) {
                n.wx = gx; n.wz = gz; n.hasWander = true;
                return;
            }
        }
        n.wx = x; n.wz = z; n.hasWander = true;
    }

    /** A loud player close enough (scaled by this person's skittishness) spooks them. */
    private void triggerStartle(Npc n) {
        Config cfg = Manager.config;
        double rad = cfg.startleRadius * n.skittish;
        for (Player p : viewers) {
            if (Manager.spectator(p) || Manager.state(p).loud <= 0) continue;
            double dx = p.getX() - n.x, dz = p.getZ() - n.z;
            if (dx * dx + dz * dz > rad * rad || Math.abs(p.getY() - n.y) > 3.0) continue;
            if (n.watch > 0) { n.fx = p.getX(); n.fz = p.getZ(); return; } // already watching: just keep tracking
            if (n.startle <= 0 && n.watchCool <= 0 && cfg.watchChance > 0
                    && RNG.nextDouble() < Math.min(1.0, cfg.watchChance * (1.5 - n.skittish))) {
                n.watch = cfg.watchSeconds * (0.7 + RNG.nextDouble() * 0.6);
                n.fx = p.getX(); n.fz = p.getZ();
                return;
            }
            if (n.startle <= 0) n.reaction = 0.15 + RNG.nextDouble() * 0.35;
            n.startle = cfg.startleSeconds * (0.7 + RNG.nextDouble() * 0.6);
            n.fx = p.getX();
            n.fz = p.getZ();
            return;
        }
    }

    private Player nearestViewer(Npc n, double radius) {
        if (radius <= 0) return null;
        Player best = null;
        double bd = radius * radius;
        for (Player p : viewers) {
            if (Manager.spectator(p) || Math.abs(p.getY() - n.y) > 8.0) continue;
            double dx = p.getX() - n.x, dz = p.getZ() - n.z;
            double d2 = dx * dx + dz * dz;
            if (d2 < bd) { bd = d2; best = p; }
        }
        return best;
    }

    private static double pauseFor(Npc n) {
        return switch (n.role) {
            case ORBITER -> 0.2 + RNG.nextDouble() * 1.5;
            case STRAGGLER -> 3.0 + RNG.nextDouble() * 7.0;
            default -> 1.5 + RNG.nextDouble() * 5.0;
        };
    }

    private void unstick(Npc n) {
        double gy = Manager.config.blockAvoidance ? Terrain.ground(world, x, z, y) : y;
        n.x = x + (RNG.nextDouble() - 0.5) * 0.8;
        n.z = z + (RNG.nextDouble() - 0.5) * 0.8;
        n.y = Double.isNaN(gy) ? y : gy;
        n.vx = n.vz = 0;
        n.stuck = 0;
        n.hasWander = false;
    }

    private void steer(Npc n, double dt, double gx, double gz, double vmax, Grid grid) {
        Config cfg = Manager.config;
        double dx = gx - n.x, dz = gz - n.z;
        double dist = Math.sqrt(dx * dx + dz * dz);
        double want = (vmax <= 0 || dist < 0.2) ? 0 : Math.min(vmax, dist / 0.5);
        double dvx = 0, dvz = 0;
        if (dist > 1e-6) { dvx = dx / dist * want; dvz = dz / dist * want; }

        // --- personal space: other people ---
        double sepR = cfg.separationRadius;
        double sx = 0, sz = 0;
        if (sepR > 0) {
            int cx = M.floor(n.x / 2.0), cz = M.floor(n.z / 2.0);
            for (int ix = -1; ix <= 1; ix++) {
                for (int iz = -1; iz <= 1; iz++) {
                    List<Npc> cell = grid.get(cx + ix, cz + iz);
                    if (cell == null) continue;
                    for (Npc o : cell) {
                        if (o == n || Math.abs(o.y - n.y) > 1.5 || !o.group.dim.equals(dim)) continue;
                        double ox = n.x - o.x, oz = n.z - o.z;
                        double d2 = ox * ox + oz * oz;
                        if (d2 >= sepR * sepR) continue;
                        if (d2 < 1e-8) { ox = RNG.nextDouble() - 0.5; oz = RNG.nextDouble() - 0.5; d2 = ox * ox + oz * oz + 1e-6; }
                        double d = Math.sqrt(d2), wt = (sepR - d) / sepR;
                        sx += ox / d * wt;
                        sz += oz / d * wt;
                    }
                }
            }
        }
        // --- ...and real players ---
        for (Player p : viewers) {
            if (Manager.spectator(p)) continue;
            boolean loud = Manager.state(p).loud > 0;
            double pr = loud ? Math.max(cfg.playerLoudAvoidRadius, cfg.playerAvoidRadius) : cfg.playerAvoidRadius;
            if (pr <= 0) continue;
            double ox = n.x - p.getX(), oz = n.z - p.getZ();
            double d2 = ox * ox + oz * oz;
            if (d2 >= pr * pr || d2 < 1e-8 || Math.abs(p.getY() - n.y) > 2.5) continue;
            double d = Math.sqrt(d2), wt = (pr - d) / pr, k = loud ? 2.5 : 1.5;
            sx += ox / d * wt * k;
            sz += oz / d * wt * k;
        }
        dvx += sx * 2.0;
        dvz += sz * 2.0;

        double cap = Math.max(vmax, 0.9); // idle people may still shuffle out of the way
        double sp = Math.sqrt(dvx * dvx + dvz * dvz);
        if (sp > cap) { dvx *= cap / sp; dvz *= cap / sp; sp = cap; }

        // --- pick a heading that doesn't run into a wall / ledge / water ---
        double tvx = 0, tvz = 0;
        if (sp > 0.05) {
            if (!cfg.blockAvoidance) {
                tvx = dvx; tvz = dvz;
            } else {
                double ang = Math.atan2(dvz, dvx);
                double step = sp * dt;
                for (int k = 0; k < OFFS.length; k++) {
                    double off = Math.toRadians(OFFS[k]) * n.avoidSide;
                    double a = ang + off, ux = Math.cos(a), uz = Math.sin(a);
                    double y1 = Terrain.ground(world, n.x + ux * step, n.z + uz * step, n.y);
                    if (Double.isNaN(y1)) continue;
                    if (Double.isNaN(Terrain.ground(world, n.x + ux * (step + 0.35), n.z + uz * (step + 0.35), y1))) continue;
                    double scale = k == 0 ? 1.0 : Math.max(0.5, Math.cos(off));
                    tvx = ux * sp * scale;
                    tvz = uz * sp * scale;
                    if (k != 0) n.avoidSide = OFFS[k] * n.avoidSide > 0 ? 1 : -1;
                    break;
                }
            }
        }

        double alpha = 1.0 - Math.exp(-dt * 6.0);
        n.vx += (tvx - n.vx) * alpha;
        n.vz += (tvz - n.vz) * alpha;
        double spd = Math.sqrt(n.vx * n.vx + n.vz * n.vz);

        if (spd > 0.02) {
            double nx = n.x + n.vx * dt, nz = n.z + n.vz * dt;
            if (cfg.blockAvoidance) {
                double ny = Terrain.ground(world, nx, nz, n.y);
                if (Double.isNaN(ny)) { n.vx = n.vz = 0; spd = 0; }
                else { n.x = nx; n.z = nz; n.y = ny; }
            } else {
                n.x = nx; n.z = nz; n.y = y;
            }
        }

        // --- stuck detection (dead ends, U-shaped obstacles): after a while, rejoin the group ---
        if (want > 0.5 && spd < want * 0.15) n.stuck += dt;
        else n.stuck = Math.max(0, n.stuck - dt * 2);
        if (n.stuck > 4.0) {
            Viz.recordStuck(this, n);
            if (nearestViewer(n, cfg.unstickMinPlayerDistance) != null) {
                // A player can see this: never pop. Try the other way around and keep trying.
                n.stuck = 1.0;
                n.avoidSide = -n.avoidSide;
                n.hasWander = false;
                n.vx = n.vz = 0;
            } else {
                unstick(n);
                return;
            }
        }

        // --- facing ---
        if (spd > 0.3) {
            n.yaw = approach(n.yaw, (float) Math.toDegrees(Math.atan2(-n.vx, n.vz)), 50f);
            n.lookTimer = 0;
        } else {
            n.lookTimer -= dt;
            if (n.lookTimer <= 0) {
                Player near = (cfg.curiosityRadius > 0 && RNG.nextDouble() < cfg.curiosityChance)
                        ? nearestViewer(n, cfg.curiosityRadius) : null;
                if (near != null) {
                    n.idleYaw = (float) Math.toDegrees(Math.atan2(-(near.getX() - n.x), near.getZ() - n.z));
                } else if (members.size() > 1 && RNG.nextDouble() < 0.6) {
                    Npc o = members.get(RNG.nextInt(members.size()));
                    if (o != n) n.idleYaw = (float) Math.toDegrees(Math.atan2(-(o.x - n.x), o.z - n.z));
                } else {
                    n.idleYaw = RNG.nextFloat() * 360f - 180f;
                }
                n.lookTimer = 2.0 + RNG.nextDouble() * 6.0;
            }
            n.yaw = approach(n.yaw, n.idleYaw, n.startle > 0 || n.watch > 0 ? 45f : 20f);
        }
    }

    // ---------- entities / visibility ----------

    /** First viewer: lay the people out around the anchor and spawn their entities (hidden from everyone). */
    private void spawnAll(World w) {
        for (Npc n : members) n.spawn(w);
    }

    private void despawnAll() {
        for (Npc n : members) n.despawn();
    }

    void show(Player p) {
        World w = p.getWorld();
        if (viewers.isEmpty()) {
            world = w;
            if (route == null) resolveRoute();
            initMembers(w);
            spawnAll(w);
        }
        world = w;
        for (Npc n : members) {
            if (n.entity != null && n.entity.isValid()) p.showEntity(ParkWalkers.get(), n.entity);
        }
        viewers.add(p);
        Manager.adjust(p, members.size());
    }

    /** Hide from an online player; removes the entities when nobody is left watching. */
    void hide(Player p) {
        if (!viewers.remove(p)) return;
        if (p.isOnline()) {
            for (Npc n : members) if (n.entity != null) p.hideEntity(ParkWalkers.get(), n.entity);
        }
        Manager.adjust(p, -members.size());
        if (viewers.isEmpty()) despawnAll();
    }

    /** Player left (quit): no packets to send, just stop counting them. */
    void drop(Player p) {
        if (!viewers.remove(p)) return;
        Manager.adjust(p, -members.size());
        if (viewers.isEmpty()) despawnAll();
    }

    void hideAll() {
        for (Player p : new ArrayList<>(viewers)) hide(p);
        despawnAll();
    }

    /** Moves the entities of people who actually moved/turned. Idle people cost nothing. */
    void sendMoves() {
        if (viewers.isEmpty() || world == null) return;
        for (Npc n : members) {
            Entity e = n.entity;
            if (e == null || !e.isValid()) {
                // killed by another plugin / chunk unloaded: bring them back where they stand
                if (!world.isChunkLoaded(M.floor(n.x) >> 4, M.floor(n.z) >> 4)) continue;
                e = n.spawn(world);
                if (e == null) continue;
                for (Player p : viewers) p.showEntity(ParkWalkers.get(), e);
                continue;
            }
            if (!n.posChanged()) continue;
            e.teleport(new Location(world, n.x, n.y, n.z, n.yaw, 0f));
            e.setRotation(n.yaw, 0f); // also turns the head
            n.markSent();
        }
    }
}
