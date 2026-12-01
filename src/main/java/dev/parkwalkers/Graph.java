package dev.parkwalkers;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Hand-authored walkway graph. Persisted to config/parkwalkers/graph.json. */
public final class Graph {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static final class Node {
        public String name;
        public String dim;
        public double x, y, z;
        /** Seconds a group lingers here. 0 = walk straight through. */
        public double dwellMin, dwellMax;
        /** Relative likelihood of being picked as the next destination. */
        public double weight = 1.0;
        /** Half-width of the walkable area here (blocks). Paths are corridors, stops are areas to explore. */
        public double radius = 2.0;
        public List<String> links = new ArrayList<>();
        transient List<Node> neighbors = new ArrayList<>();
        transient boolean removed;

        double dist(Node o) {
            double dx = o.x - x, dy = o.y - y, dz = o.z - z;
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
    }

    private final Map<String, Node> nodes = new LinkedHashMap<>();

    public Node get(String name) { return nodes.get(name); }
    public Collection<Node> all() { return nodes.values(); }

    public List<Node> nodesIn(String dim) {
        List<Node> out = new ArrayList<>();
        for (Node n : nodes.values()) if (n.dim.equals(dim)) out.add(n);
        return out;
    }

    public String freshName() {
        int i = nodes.size() + 1;
        while (nodes.containsKey("n" + i)) i++;
        return "n" + i;
    }

    public Node add(String name, String dim, double x, double y, double z) {
        if (nodes.containsKey(name)) return null;
        Node n = new Node();
        n.name = name; n.dim = dim; n.x = x; n.y = y; n.z = z;
        nodes.put(name, n);
        return n;
    }

    public boolean remove(String name) {
        Node n = nodes.remove(name);
        if (n == null) return false;
        n.removed = true;
        for (Node o : nodes.values()) o.links.remove(name);
        relink();
        return true;
    }

    public boolean link(String a, String b) {
        Node na = nodes.get(a), nb = nodes.get(b);
        if (na == null || nb == null || na == nb || !na.dim.equals(nb.dim)) return false;
        if (!na.links.contains(b)) na.links.add(b);
        if (!nb.links.contains(a)) nb.links.add(a);
        relink();
        return true;
    }

    public boolean unlink(String a, String b) {
        Node na = nodes.get(a), nb = nodes.get(b);
        if (na == null || nb == null) return false;
        na.links.remove(b);
        nb.links.remove(a);
        relink();
        return true;
    }

    // ---------- authoring helpers ----------

    /** Closest node to a point in a dimension, or null. */
    public Node nearest(String dim, double x, double y, double z) {
        Node best = null;
        double bd = Double.MAX_VALUE;
        for (Node n : nodes.values()) {
            if (!n.dim.equals(dim)) continue;
            double dx = n.x - x, dy = n.y - y, dz = n.z - z;
            double d = dx * dx + dy * dy + dz * dz;
            if (d < bd) { bd = d; best = n; }
        }
        return best;
    }

    /** @return null on success, else an error message. Keeps node order and fixes up every link. */
    public String rename(String from, String to) {
        Node n = nodes.get(from);
        if (n == null) return "No such node.";
        if (from.equals(to)) return "That is already its name.";
        if (nodes.containsKey(to)) return "Node '" + to + "' already exists.";
        Map<String, Node> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Node> e : nodes.entrySet()) {
            if (e.getKey().equals(from)) { n.name = to; copy.put(to, n); }
            else copy.put(e.getKey(), e.getValue());
        }
        nodes.clear();
        nodes.putAll(copy);
        for (Node o : nodes.values()) o.links.replaceAll(l -> l.equals(from) ? to : l);
        relink();
        return null;
    }

    public boolean move(String name, String dim, double x, double y, double z) {
        Node n = nodes.get(name);
        if (n == null) return false;
        n.dim = dim; n.x = x; n.y = y; n.z = z;
        return true;
    }

    /** Replace the link a-b with a-new-b. @return null on success, else an error message. */
    public String insert(String a, String b, String name, String dim, double x, double y, double z) {
        Node na = nodes.get(a), nb = nodes.get(b);
        if (na == null || nb == null) return "No such node.";
        if (!na.links.contains(b)) return "'" + a + "' and '" + b + "' are not linked.";
        if (!na.dim.equals(dim)) return "Nodes are in " + na.dim + "; stand in that dimension.";
        Node n = add(name, dim, x, y, z);
        if (n == null) return "Node '" + name + "' already exists.";
        n.radius = (na.radius + nb.radius) / 2.0;
        unlink(a, b);
        link(a, name);
        link(name, b);
        return null;
    }

    // ---------- snapshots (undo/redo) ----------

    public String toJson() {
        return GSON.toJson(nodes.values().toArray(new Node[0]));
    }

    /**
     * Restore a snapshot IN PLACE: nodes that still exist keep their Node object, so groups walking
     * the graph are not thrown off. Nodes that vanished are flagged removed.
     */
    public void restore(String json) {
        Node[] arr = GSON.fromJson(json, Node[].class);
        Map<String, Node> old = new LinkedHashMap<>(nodes);
        nodes.clear();
        if (arr != null) {
            for (Node s : arr) {
                Node n = old.remove(s.name);
                if (n == null) {
                    n = s;
                } else {
                    n.dim = s.dim; n.x = s.x; n.y = s.y; n.z = s.z;
                    n.dwellMin = s.dwellMin; n.dwellMax = s.dwellMax;
                    n.weight = s.weight; n.radius = s.radius;
                    n.links = s.links == null ? new ArrayList<>() : s.links;
                }
                n.removed = false;
                nodes.put(n.name, n);
            }
        }
        for (Node gone : old.values()) gone.removed = true;
        relink();
    }

    private void relink() {
        for (Node n : nodes.values()) n.neighbors.clear();
        for (Node n : nodes.values()) {
            for (String name : n.links) {
                Node o = nodes.get(name);
                if (o != null && o != n && o.dim.equals(n.dim)) n.neighbors.add(o);
            }
        }
    }

    public static Graph load(Path file) {
        Graph g = new Graph();
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file)) {
                Node[] arr = GSON.fromJson(r, Node[].class);
                if (arr != null) for (Node n : arr) g.nodes.put(n.name, n);
            } catch (Exception e) {
                ParkWalkers.error("Failed to read graph.json", e);
            }
        }
        g.relink();
        return g;
    }

    public void save(Path file) {
        try (Writer w = Files.newBufferedWriter(file)) {
            GSON.toJson(nodes.values().toArray(new Node[0]), w);
        } catch (Exception e) {
            ParkWalkers.error("Failed to write graph.json", e);
        }
    }
}
