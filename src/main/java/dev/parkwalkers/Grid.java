package dev.parkwalkers;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Throwaway spatial hash (2-block cells) of currently-visible people, for neighbour avoidance. */
final class Grid {
    private final Map<Long, List<Npc>> cells = new HashMap<>();

    void clear() {
        if (cells.size() > 4096) { cells.clear(); return; }
        for (List<Npc> l : cells.values()) l.clear();
    }

    private static long key(int cx, int cz) { return ((long) cx << 32) ^ (cz & 0xffffffffL); }

    void add(Npc n) {
        cells.computeIfAbsent(key(M.floor(n.x / 2.0), M.floor(n.z / 2.0)), k -> new ArrayList<>()).add(n);
    }

    List<Npc> get(int cx, int cz) { return cells.get(key(cx, cz)); }
}
