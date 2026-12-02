package dev.parkwalkers;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.entity.Player;

final class Manager {
    private Manager() {}

    static Config config = new Config();
    static Graph graph = new Graph();
    static final List<Group> groups = new ArrayList<>();
    /** UUIDs of every NPC entity currently in a world (so events can recognise and protect them). */
    static final Set<UUID> npcIds = new HashSet<>();
    private static final Map<UUID, Integer> visible = new HashMap<>();
    private static Path dir;
    private static int ticks;

    static Path configFile() { return dir.resolve("config.json"); }
    static Path graphFile() { return dir.resolve("graph.json"); }

    static void start(Path dataDir) {
        dir = dataDir;
        try {
            Files.createDirectories(dir);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        reload();
    }

    /** Plugin disabling: remove every NPC entity so nothing is left behind in the worlds. */
    static void stop() {
        History.clear();
        Viz.reset();
        for (Group g : groups) g.hideAll();
        groups.clear();
        visible.clear();
        npcIds.clear();
    }

    static void reload() {
        History.clear();
        Pathing.clearCache(); // re-read terrain (blocks may have changed)
        for (Group g : groups) g.hideAll();
        groups.clear();
        config = Config.load(configFile());
        graph = Graph.load(graphFile());
        sync();
    }

    static void saveAll() {
        config.save(configFile());
        graph.save(graphFile());
    }

    /** Re-validate groups against the graph and top up / trim each population rule. */
    static void sync() {
        Iterator<Group> it = groups.iterator();
        while (it.hasNext()) {
            Group g = it.next();
            if (!config.population.contains(g.rule) || !g.validate()) {
                g.hideAll();
                it.remove();
            }
        }
        for (Config.Rule r : config.population) {
            int have = 0;
            for (Group g : groups) if (g.rule == r) have++;
            for (; have < r.groups; have++) {
                Group g = Group.create(r);
                if (g == null) break;
                groups.add(g);
            }
            for (int i = groups.size() - 1; i >= 0 && have > r.groups; i--) {
                Group g = groups.get(i);
                if (g.rule == r) { g.hideAll(); groups.remove(i); have--; }
            }
        }
    }

    /** Per-player noise tracking (position delta -> sprinting/jumping/fast = "loud"). */
    static final class PlayerState {
        double lx, ly, lz;
        boolean has;
        /** Seconds of "loud" remaining. */
        double loud;
    }

    private static final Map<UUID, PlayerState> pstate = new HashMap<>();

    static PlayerState state(Player p) {
        return pstate.computeIfAbsent(p.getUniqueId(), k -> new PlayerState());
    }

    static boolean spectator(Player p) {
        return p.getGameMode() == GameMode.SPECTATOR;
    }

    @SuppressWarnings("deprecation")
    private static void updatePlayers(double dt) {
        for (Player p : Bukkit.getOnlinePlayers()) {
            PlayerState ps = state(p);
            boolean loud = p.isSprinting() || p.isGliding();
            if (ps.has) {
                double dx = p.getX() - ps.lx, dz = p.getZ() - ps.lz, dy = p.getY() - ps.ly;
                double hs = Math.sqrt(dx * dx + dz * dz) / dt;
                if (hs > 7.0 && hs < 40.0) loud = true;          // fast, but ignore teleports
                if (dy > 0.12 && dy < 3.0 && !p.isOnGround()) loud = true; // jumping / flying up
            }
            ps.lx = p.getX(); ps.ly = p.getY(); ps.lz = p.getZ(); ps.has = true;
            if (loud) ps.loud = config.loudHoldSeconds;
            else ps.loud = Math.max(0, ps.loud - dt);
        }
    }

    private static final Grid GRID = new Grid();
    private static final List<Group> viewed = new ArrayList<>();

    static void tick() {
        if (groups.isEmpty()) return;
        ticks++;
        Pathing.newTick();
        for (Group g : groups) g.tick();
        if (ticks % Math.max(1, config.visibilityIntervalTicks) == 0) updateVisibility();

        int interval = Math.max(1, config.moveIntervalTicks);
        if (ticks % interval == 0) {
            // Fine simulation: only groups somebody can currently see.
            viewed.clear();
            GRID.clear();
            for (Group g : groups) {
                if (g.viewers.isEmpty()) continue;
                viewed.add(g);
                for (Npc n : g.members) GRID.add(n);
            }
            double dt = interval / 20.0;
            updatePlayers(dt);
            for (Group g : viewed) g.simulate(dt, GRID);
            for (Group g : viewed) g.sendMoves();
        }
    }

    private static void updateVisibility() {
        double vd = config.viewDistance, hd = vd + config.hysteresis;
        double vd2 = vd * vd, hd2 = hd * hd;
        for (Player p : Bukkit.getOnlinePlayers()) {
            String dim = dimId(p.getWorld());
            for (Group g : groups) {
                boolean in = g.viewers.contains(p);
                if (!g.dim.equals(dim)) {
                    if (in) g.hide(p);
                    continue;
                }
                double dx = g.x - p.getX(), dy = g.y - p.getY(), dz = g.z - p.getZ();
                double d2 = dx * dx + dy * dy + dz * dz;
                if (in) {
                    if (d2 > hd2) g.hide(p);
                } else if (d2 < vd2
                        && visible.getOrDefault(p.getUniqueId(), 0) + g.members.size() <= config.maxVisibleNpcsPerPlayer) {
                    g.show(p);
                }
            }
        }
    }

    static void adjust(Player p, int delta) {
        visible.merge(p.getUniqueId(), delta, Integer::sum);
    }

    /**
     * Forget a player (disconnect / respawn / world change). With {@code hide} the player is still online, so
     * the NPC entities are explicitly hidden from them; entities with no viewers left are removed.
     */
    static void forget(Player p, boolean hide) {
        if (p == null) return;
        for (Group g : groups) {
            if (!g.viewers.contains(p)) continue;
            if (hide) g.hide(p); else g.drop(p);
        }
        visible.remove(p.getUniqueId());
        if (!hide) pstate.remove(p.getUniqueId());
    }

    static String dimId(World w) {
        return w.getKey().toString();
    }

    static int totalNpcs() {
        int n = 0;
        for (Group g : groups) n += g.members.size();
        return n;
    }
}
