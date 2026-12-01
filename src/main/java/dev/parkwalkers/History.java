package dev.parkwalkers;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Undo/redo for authoring. Each edit stores a snapshot of the state BEFORE it (graph + population
 * rules). One shared stack for all admins, since they are all editing the same park.
 * In memory only: cleared on /parkwalk reload and server stop.
 */
final class History {
    private History() {}

    private static final int CAP = 100;

    /** @param label the edit this snapshot sits in front of; @param anchor the admin's chain anchor then */
    record Snap(String label, String graph, String pop, String anchor) {}

    private static final Deque<Snap> undo = new ArrayDeque<>();
    private static final Deque<Snap> redo = new ArrayDeque<>();

    static Snap capture(String label, String anchor) {
        return new Snap(label, Manager.graph.toJson(), Config.popToJson(Manager.config.population), anchor);
    }

    /** Call with the snapshot taken BEFORE a successful edit. */
    static void push(Snap before) {
        undo.addFirst(before);
        while (undo.size() > CAP) undo.removeLast();
        redo.clear();
    }

    /** @return the snapshot that was restored (its label names the undone edit), or null if nothing to undo */
    static Snap undo(String currentAnchor) {
        Snap s = undo.pollFirst();
        if (s == null) return null;
        redo.addFirst(capture(s.label(), currentAnchor));
        apply(s);
        return s;
    }

    static Snap redo(String currentAnchor) {
        Snap s = redo.pollFirst();
        if (s == null) return null;
        undo.addFirst(capture(s.label(), currentAnchor));
        apply(s);
        return s;
    }

    private static void apply(Snap s) {
        Manager.graph.restore(s.graph());
        if (!s.pop().equals(Config.popToJson(Manager.config.population))) {
            Manager.config.population = Config.popFromJson(s.pop());
        }
        Manager.saveAll();
        Manager.sync();
    }

    /** Newest first. */
    static List<String> undoLabels(int max) {
        List<String> out = new ArrayList<>();
        for (Snap s : undo) { if (out.size() >= max) break; out.add(s.label()); }
        return out;
    }

    static int undoSize() { return undo.size(); }
    static int redoSize() { return redo.size(); }

    static void clear() {
        undo.clear();
        redo.clear();
    }
}
