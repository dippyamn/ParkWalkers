package dev.parkwalkers;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.tree.LiteralCommandNode;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dev.parkwalkers.Graph.Node;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

final class ParkCommands {
    private ParkCommands() {}

    private static final UUID CONSOLE = new UUID(0, 0);
    /** Per-admin "last node added", so consecutive /parkwalk node add calls chain together. */
    private static final Map<UUID, String> anchors = new HashMap<>();

    private static final SuggestionProvider<CommandSourceStack> NODES = (ctx, b) -> {
        for (Node n : Manager.graph.all()) b.suggest(n.name);
        return b.buildFuture();
    };

    private static final SuggestionProvider<CommandSourceStack> SKINS = (ctx, b) -> {
        for (String s : Manager.config.skins) b.suggest(s);
        return b.buildFuture();
    };

    private static final SuggestionProvider<CommandSourceStack> NAMES = (ctx, b) -> {
        for (String s : Manager.config.names) b.suggest(s);
        return b.buildFuture();
    };

    static String anchorOf(UUID who) { return anchors.get(who); }

    static LiteralCommandNode<CommandSourceStack> build() {
        return Commands.literal("parkwalk")
                .requires(src -> src.getSender().hasPermission("parkwalkers.admin"))
                .then(Commands.literal("node")
                        .then(Commands.literal("add")
                                .executes(c -> addNode(c, null, true))
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(c -> addNode(c, StringArgumentType.getString(c, "name"), true))
                                        .then(Commands.literal("detached")
                                                .executes(c -> addNode(c, StringArgumentType.getString(c, "name"), false)))))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("name", StringArgumentType.word()).suggests(NODES)
                                        .executes(ParkCommands::removeNode)))
                        .then(Commands.literal("anchor")
                                .then(Commands.argument("name", StringArgumentType.word()).suggests(NODES)
                                        .executes(ParkCommands::anchor)))
                        .then(Commands.literal("stop")
                                .then(Commands.argument("name", StringArgumentType.word()).suggests(NODES)
                                        .then(Commands.argument("minSec", DoubleArgumentType.doubleArg(0))
                                                .then(Commands.argument("maxSec", DoubleArgumentType.doubleArg(0))
                                                        .executes(ParkCommands::stop)))))
                        .then(Commands.literal("weight")
                                .then(Commands.argument("name", StringArgumentType.word()).suggests(NODES)
                                        .then(Commands.argument("weight", DoubleArgumentType.doubleArg(0))
                                                .executes(ParkCommands::weight))))
                        .then(Commands.literal("radius")
                                .then(Commands.argument("name", StringArgumentType.word()).suggests(NODES)
                                        .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.5, 32))
                                                .executes(ParkCommands::radius))))
                        .then(Commands.literal("move")
                                .then(Commands.argument("name", StringArgumentType.word()).suggests(NODES)
                                        .executes(c -> move(c, true))
                                        .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                                                .then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                                        .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                                                .executes(c -> move(c, false)))))))
                        .then(Commands.literal("rename")
                                .then(Commands.argument("name", StringArgumentType.word()).suggests(NODES)
                                        .then(Commands.argument("newName", StringArgumentType.word())
                                                .executes(ParkCommands::rename))))
                        .then(Commands.literal("insert")
                                .then(Commands.argument("a", StringArgumentType.word()).suggests(NODES)
                                        .then(Commands.argument("b", StringArgumentType.word()).suggests(NODES)
                                                .executes(c -> insert(c, false, false))
                                                .then(Commands.argument("name", StringArgumentType.word())
                                                        .executes(c -> insert(c, false, true))))))
                        .then(Commands.literal("split")
                                .then(Commands.argument("a", StringArgumentType.word()).suggests(NODES)
                                        .then(Commands.argument("b", StringArgumentType.word()).suggests(NODES)
                                                .executes(c -> insert(c, true, false))
                                                .then(Commands.argument("name", StringArgumentType.word())
                                                        .executes(c -> insert(c, true, true))))))
                        .then(Commands.literal("info")
                                .then(Commands.argument("name", StringArgumentType.word()).suggests(NODES)
                                        .executes(ParkCommands::info)))
                        .then(Commands.literal("list").executes(ParkCommands::list)))
                .then(Commands.literal("link")
                        .then(Commands.literal("near")
                                .then(Commands.argument("name", StringArgumentType.word()).suggests(NODES)
                                        .executes(c -> linkNear(c, 6.0))
                                        .then(Commands.argument("radius", DoubleArgumentType.doubleArg(0.5, 64))
                                                .executes(c -> linkNear(c, DoubleArgumentType.getDouble(c, "radius"))))))
                        .then(Commands.literal("here").executes(ParkCommands::linkHere))
                        .then(Commands.argument("a", StringArgumentType.word()).suggests(NODES)
                                .then(Commands.argument("b", StringArgumentType.word()).suggests(NODES)
                                        .executes(c -> link(c, true)))))
                .then(Commands.literal("unlink")
                        .then(Commands.argument("a", StringArgumentType.word()).suggests(NODES)
                                .then(Commands.argument("b", StringArgumentType.word()).suggests(NODES)
                                        .executes(c -> link(c, false)))))
                .then(Commands.literal("spawn")
                        .then(Commands.argument("groups", IntegerArgumentType.integer(1, 10000))
                                .then(Commands.argument("minSize", IntegerArgumentType.integer(1, 16))
                                        .then(Commands.argument("maxSize", IntegerArgumentType.integer(1, 16))
                                                .executes(ParkCommands::spawn)))))
                .then(Commands.literal("clear").executes(ParkCommands::clear))
                .then(Commands.literal("wand")
                        .then(Commands.literal("popularity").executes(c -> {
                            if (!(c.getSource().getSender() instanceof Player p)) return fail(c, "Only players can hold the rod.");
                            p.getInventory().addItem(Wand.createPopularity());
                            return ok(c, "Given a Popularity Rod. Right-click near a node: more popular (+0.5). Left-click: less popular (-0.5). Sneak: steps of 2.");
                        }))
                        .executes(c -> {
                    if (!(c.getSource().getSender() instanceof Player p)) return fail(c, "Only players can hold the wand.");
                    p.getInventory().addItem(Wand.create());
                    return ok(c, "Given a Park Walkers Wand. Right-click: add a node auto-linked to nodes within "
                            + fmt(Manager.config.wandLinkRadius) + " blocks. Sneak + right-click: add without links. Left-click: remove the nearest node.");
                }))
                .then(Commands.literal("skin")
                        .then(Commands.literal("add")
                                .then(Commands.argument("usernames", StringArgumentType.greedyString())
                                        .executes(ParkCommands::skinAdd)))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("username", StringArgumentType.word()).suggests(SKINS)
                                        .executes(ParkCommands::skinRemove)))
                        .then(Commands.literal("list").executes(ParkCommands::skinList))
                        .then(Commands.literal("clear").executes(ParkCommands::skinClear)))
                .then(Commands.literal("name")
                        .then(Commands.literal("add")
                                .then(Commands.argument("names", StringArgumentType.greedyString())
                                        .executes(ParkCommands::nameAdd)))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("name", StringArgumentType.greedyString()).suggests(NAMES)
                                        .executes(ParkCommands::nameRemove)))
                        .then(Commands.literal("list").executes(ParkCommands::nameList))
                        .then(Commands.literal("clear").executes(ParkCommands::nameClear))
                        .then(Commands.literal("show").executes(c -> names(c, true)))
                        .then(Commands.literal("hide").executes(c -> names(c, false))))
                .then(Commands.literal("names")
                        .executes(c -> names(c, null))
                        .then(Commands.literal("on").executes(c -> names(c, true)))
                        .then(Commands.literal("off").executes(c -> names(c, false))))
                .then(Commands.literal("status").executes(ParkCommands::status))
                .then(Commands.literal("reload").executes(c -> {
                    Manager.reload();
                    return ok(c, "Reloaded config and graph. (Undo history cleared.)");
                }))
                // ---- authoring tools ----
                .then(Commands.literal("show")
                        .executes(c -> toggleShow(c, null))
                        .then(Commands.literal("on").executes(c -> toggleShow(c, true)))
                        .then(Commands.literal("off").executes(c -> toggleShow(c, false))))
                .then(Commands.literal("debug")
                        .executes(c -> toggleDebug(c, null))
                        .then(Commands.literal("on").executes(c -> toggleDebug(c, true)))
                        .then(Commands.literal("off").executes(c -> toggleDebug(c, false)))
                        .then(Commands.literal("stuck").executes(ParkCommands::debugStuck))
                        .then(Commands.literal("clear").executes(c -> {
                            int n = Viz.spots.size();
                            Viz.spots.clear();
                            return ok(c, "Cleared " + n + " stuck hot spots.");
                        })))
                .then(Commands.literal("undo")
                        .executes(c -> undo(c, 1, true))
                        .then(Commands.argument("steps", IntegerArgumentType.integer(1, 50))
                                .executes(c -> undo(c, IntegerArgumentType.getInteger(c, "steps"), true))))
                .then(Commands.literal("redo")
                        .executes(c -> undo(c, 1, false))
                        .then(Commands.argument("steps", IntegerArgumentType.integer(1, 50))
                                .executes(c -> undo(c, IntegerArgumentType.getInteger(c, "steps"), false))))
                .then(Commands.literal("history").executes(ParkCommands::history))
                .build();
    }

    // ---------- helpers ----------

    private static int ok(CommandContext<CommandSourceStack> c, String msg) {
        c.getSource().getSender().sendMessage(Component.text(msg));
        return Command.SINGLE_SUCCESS;
    }

    private static int fail(CommandContext<CommandSourceStack> c, String msg) {
        c.getSource().getSender().sendMessage(Component.text(msg, NamedTextColor.RED));
        return 0;
    }

    private static UUID who(CommandSourceStack s) {
        return s.getSender() instanceof Player p ? p.getUniqueId() : CONSOLE;
    }

    private record Result(String error, String message) {
        static Result ok(String m) { return new Result(null, m); }
        static Result err(String m) { return new Result(m, null); }
    }

    private interface Edit { Result run(); }

    /**
     * Runs one undoable edit: snapshot first, and only if the edit succeeds is the snapshot pushed
     * onto the undo stack and the result saved + synced to the live groups.
     */
    private static int edit(CommandContext<CommandSourceStack> c, String label, Edit e) {
        Result r = applyEdit(who(c.getSource()), label, e);
        if (r.error() != null) return fail(c, r.error());
        return ok(c, r.message());
    }

    private static Result applyEdit(UUID who, String label, Edit e) {
        History.Snap before = History.capture(label, anchors.get(who));
        Result r = e.run();
        if (r.error() != null) return r;
        History.push(before);
        Manager.saveAll();
        Manager.sync();
        return r;
    }

    // ---------- wand (see Wand / Events) ----------

    /** Add a node at {@code at}; with {@code link}, connect it to every node within wandLinkRadius. */
    static void wandAdd(Player p, Location at, boolean link) {
        Result r = applyEdit(p.getUniqueId(), "wand add", () -> {
            String dim = Manager.dimId(at.getWorld());
            String nm = Manager.graph.freshName();
            Node n = Manager.graph.add(nm, dim, snapXZ(at.getX()), snapY(at.getY()), snapXZ(at.getZ()));
            if (n == null) return Result.err("Could not add a node here.");
            int linked = 0;
            double rad = Manager.config.wandLinkRadius;
            if (link) {
                for (Node o : Manager.graph.nodesIn(dim)) {
                    if (o == n || n.dist(o) > rad) continue;
                    if (Manager.graph.link(nm, o.name)) linked++;
                }
            }
            anchors.put(p.getUniqueId(), nm);
            return Result.ok("Added '" + nm + "'" + (link ? ", linked to " + linked + " node(s) within " + fmt(rad) + " blocks" : " (no links)")
                    + (link && linked == 0 ? " - NOT LINKED yet" : ""));
        });
        p.sendActionBar(Component.text(r.error() != null ? r.error() : r.message(), r.error() != null ? NamedTextColor.RED : NamedTextColor.GREEN));
    }

    /** Popularity rod: change the weight of the node nearest {@code near} (within 3 blocks). */
    static void wandWeight(Player p, Location near, boolean down, boolean big) {
        Result r = applyEdit(p.getUniqueId(), "wand popularity", () -> {
            String dim = Manager.dimId(near.getWorld());
            Node n = Manager.graph.nearest(dim, near.getX(), near.getY(), near.getZ());
            if (n == null) return Result.err("No nodes here.");
            double dx = n.x - near.getX(), dy = n.y - near.getY(), dz = n.z - near.getZ();
            if (Math.sqrt(dx * dx + dy * dy + dz * dz) > 3.0) return Result.err("No node within 3 blocks of that spot.");
            double step = big ? 2.0 : 0.5;
            double w = Math.max(0, Math.round((n.weight + (down ? -step : step)) * 100.0) / 100.0);
            if (w == n.weight) return Result.err("'" + n.name + "' popularity is already " + fmt(w) + ".");
            n.weight = w;
            double total = 0;
            for (Node o : Manager.graph.nodesIn(dim)) total += o.weight;
            String share = total > 0 ? " (~" + Math.round(w / total * 100) + "% of destination picks)" : "";
            return Result.ok("'" + n.name + "' popularity " + fmt(w) + share + (w == 0 ? " - nobody will choose it as a destination" : ""));
        });
        p.sendActionBar(Component.text(r.error() != null ? r.error() : r.message(), r.error() != null ? NamedTextColor.RED : NamedTextColor.GOLD));
    }

    /** Remove the node nearest {@code near} if it is within 3 blocks. */
    static void wandRemove(Player p, Location near) {
        Result r = applyEdit(p.getUniqueId(), "wand remove", () -> {
            Node n = Manager.graph.nearest(Manager.dimId(near.getWorld()), near.getX(), near.getY(), near.getZ());
            if (n == null) return Result.err("No nodes here.");
            double dx = n.x - near.getX(), dy = n.y - near.getY(), dz = n.z - near.getZ();
            if (Math.sqrt(dx * dx + dy * dy + dz * dz) > 3.0) return Result.err("No node within 3 blocks of that spot.");
            String name = n.name;
            Manager.graph.remove(name);
            return Result.ok("Removed '" + name + "' (/parkwalk undo brings it back)");
        });
        p.sendActionBar(Component.text(r.error() != null ? r.error() : r.message(), r.error() != null ? NamedTextColor.RED : NamedTextColor.YELLOW));
    }

    private static World worldOf(CommandSourceStack s) { return s.getLocation().getWorld(); }

    private static double snapXZ(double v) { return Math.floor(v) + 0.5; }
    private static double snapY(double v) { return Math.round(v * 16.0) / 16.0; }

    private static String fmt(double v) { return String.format(Locale.ROOT, "%.1f", v); }

    // ---------- node commands (all undoable) ----------

    private static int addNode(CommandContext<CommandSourceStack> c, String name, boolean chain) {
        CommandSourceStack s = c.getSource();
        return edit(c, "node add " + (name == null ? "(auto)" : name), () -> {
            String dim = Manager.dimId(worldOf(s));
            Location p = s.getLocation();
            String nm = name == null ? Manager.graph.freshName() : name;
            Node n = Manager.graph.add(nm, dim, snapXZ(p.getX()), snapY(p.getY()), snapXZ(p.getZ()));
            if (n == null) return Result.err("Node '" + nm + "' already exists.");

            String msg = "Added node '" + nm + "'";
            String prev = anchors.get(who(s));
            if (chain && prev != null) {
                Node pn = Manager.graph.get(prev);
                if (pn != null && Manager.graph.link(prev, nm)) msg += " linked to '" + prev + "'";
            }
            double ar = Manager.config.autoLinkRadius;
            if (chain && ar > 0) {
                int extra = 0;
                for (Node o : Manager.graph.nodesIn(dim)) {
                    if (o == n || n.links.contains(o.name)) continue;
                    if (n.dist(o) <= ar && Manager.graph.link(nm, o.name)) extra++;
                }
                if (extra > 0) msg += " + " + extra + " nearby (auto-link " + fmt(ar) + ")";
            }
            anchors.put(who(s), nm);
            return Result.ok(msg + ".");
        });
    }

    private static int removeNode(CommandContext<CommandSourceStack> c) {
        String name = StringArgumentType.getString(c, "name");
        return edit(c, "node remove " + name, () -> {
            if (!Manager.graph.remove(name)) return Result.err("No such node.");
            return Result.ok("Removed '" + name + "'. (/parkwalk undo brings it back.)");
        });
    }

    private static int anchor(CommandContext<CommandSourceStack> c) {
        String name = StringArgumentType.getString(c, "name");
        if (Manager.graph.get(name) == null) return fail(c, "No such node.");
        anchors.put(who(c.getSource()), name);
        return ok(c, "Next 'node add' will link to '" + name + "'.");
    }

    private static int stop(CommandContext<CommandSourceStack> c) {
        String name = StringArgumentType.getString(c, "name");
        double a = DoubleArgumentType.getDouble(c, "minSec"), b = DoubleArgumentType.getDouble(c, "maxSec");
        return edit(c, "node stop " + name, () -> {
            Node n = Manager.graph.get(name);
            if (n == null) return Result.err("No such node.");
            n.dwellMin = Math.min(a, b);
            n.dwellMax = Math.max(a, b);
            return Result.ok("'" + n.name + "' is now a stop (" + n.dwellMin + "-" + n.dwellMax + "s). Use 0 0 to undo.");
        });
    }

    private static int weight(CommandContext<CommandSourceStack> c) {
        String name = StringArgumentType.getString(c, "name");
        double w = DoubleArgumentType.getDouble(c, "weight");
        return edit(c, "node weight " + name, () -> {
            Node n = Manager.graph.get(name);
            if (n == null) return Result.err("No such node.");
            n.weight = w;
            return Result.ok("'" + n.name + "' weight = " + n.weight);
        });
    }

    private static int radius(CommandContext<CommandSourceStack> c) {
        String name = StringArgumentType.getString(c, "name");
        double r = DoubleArgumentType.getDouble(c, "radius");
        return edit(c, "node radius " + name, () -> {
            Node n = Manager.graph.get(name);
            if (n == null) return Result.err("No such node.");
            n.radius = r;
            return Result.ok("'" + n.name + "' radius = " + n.radius + " (path width / area to explore)");
        });
    }

    /** move <name> = to where you stand; move <name> x y z = to exact coordinates (no ~ support). */
    private static int move(CommandContext<CommandSourceStack> c, boolean here) {
        CommandSourceStack s = c.getSource();
        String name = StringArgumentType.getString(c, "name");
        return edit(c, "node move " + name, () -> {
            Node n = Manager.graph.get(name);
            if (n == null) return Result.err("No such node.");
            String dim = Manager.dimId(worldOf(s));
            if (!dim.equals(n.dim) && !n.links.isEmpty()) {
                return Result.err("'" + name + "' is linked to nodes in " + n.dim + ". Stand in that dimension, or unlink it first.");
            }
            double x, y, z;
            if (here) {
                Location p = s.getLocation();
                x = snapXZ(p.getX()); y = snapY(p.getY()); z = snapXZ(p.getZ());
            } else {
                x = DoubleArgumentType.getDouble(c, "x");
                y = DoubleArgumentType.getDouble(c, "y");
                z = DoubleArgumentType.getDouble(c, "z");
            }
            Manager.graph.move(name, dim, x, y, z);
            return Result.ok("Moved '" + name + "' to " + fmt(x) + " " + fmt(y) + " " + fmt(z) + ".");
        });
    }

    private static int rename(CommandContext<CommandSourceStack> c) {
        String from = StringArgumentType.getString(c, "name"), to = StringArgumentType.getString(c, "newName");
        return edit(c, "node rename " + from + " " + to, () -> {
            String err = Manager.graph.rename(from, to);
            if (err != null) return Result.err(err);
            anchors.replaceAll((k, v) -> v.equals(from) ? to : v);
            return Result.ok("Renamed '" + from + "' to '" + to + "'.");
        });
    }

    /**
     * insert a b [name]: puts a new node where YOU stand and re-routes the link a-b through it.
     * split  a b [name]: same, but at the midpoint of a-b.
     */
    private static int insert(CommandContext<CommandSourceStack> c, boolean mid, boolean named) {
        CommandSourceStack s = c.getSource();
        String a = StringArgumentType.getString(c, "a"), b = StringArgumentType.getString(c, "b");
        String given = named ? StringArgumentType.getString(c, "name") : null;
        return edit(c, "node " + (mid ? "split " : "insert ") + a + " " + b, () -> {
            Node na = Manager.graph.get(a), nb = Manager.graph.get(b);
            if (na == null || nb == null) return Result.err("No such node.");
            String dim;
            double x, y, z;
            if (mid) {
                dim = na.dim;
                x = (na.x + nb.x) / 2.0; y = snapY((na.y + nb.y) / 2.0); z = (na.z + nb.z) / 2.0;
            } else {
                dim = Manager.dimId(worldOf(s));
                Location p = s.getLocation();
                x = snapXZ(p.getX()); y = snapY(p.getY()); z = snapXZ(p.getZ());
            }
            String nm = given != null ? given : Manager.graph.freshName();
            String err = Manager.graph.insert(a, b, nm, dim, x, y, z);
            if (err != null) return Result.err(err);
            return Result.ok("Inserted '" + nm + "' between '" + a + "' and '" + b + "'.");
        });
    }

    private static int link(CommandContext<CommandSourceStack> c, boolean add) {
        String a = StringArgumentType.getString(c, "a"), b = StringArgumentType.getString(c, "b");
        return edit(c, (add ? "link " : "unlink ") + a + " " + b, () -> {
            boolean done = add ? Manager.graph.link(a, b) : Manager.graph.unlink(a, b);
            if (!done) return Result.err(add ? "Both nodes must exist and be in the same dimension." : "No such node.");
            return Result.ok((add ? "Linked " : "Unlinked ") + a + " <-> " + b);
        });
    }

    /** link near <name> [radius]: connect a node to every unlinked node within radius blocks. */
    private static int linkNear(CommandContext<CommandSourceStack> c, double radius) {
        String name = StringArgumentType.getString(c, "name");
        return edit(c, "link near " + name, () -> {
            Node n = Manager.graph.get(name);
            if (n == null) return Result.err("No such node.");
            List<String> added = new ArrayList<>();
            for (Node o : Manager.graph.nodesIn(n.dim)) {
                if (o == n || n.links.contains(o.name) || n.dist(o) > radius) continue;
                if (Manager.graph.link(name, o.name)) added.add(o.name);
            }
            if (added.isEmpty()) return Result.err("No unlinked nodes within " + fmt(radius) + " blocks of '" + name + "'.");
            return Result.ok("Linked '" + name + "' to " + String.join(", ", added) + ".");
        });
    }

    /** link here: connect your chain anchor to the existing node nearest you, then continue chaining from that node. */
    private static int linkHere(CommandContext<CommandSourceStack> c) {
        CommandSourceStack s = c.getSource();
        String anchor = anchors.get(who(s));
        if (anchor == null || Manager.graph.get(anchor) == null) return fail(c, "No chain anchor yet. Use /parkwalk node add or node anchor <name> first.");
        return edit(c, "link here", () -> {
            Location p = s.getLocation();
            Node near = Manager.graph.nearest(Manager.dimId(worldOf(s)), p.getX(), p.getY(), p.getZ());
            if (near == null) return Result.err("No node in this dimension.");
            if (near.name.equals(anchor)) return Result.err("The nearest node is your anchor itself. Stand next to the node you want to connect to.");
            if (!Manager.graph.link(anchor, near.name)) return Result.err("Could not link.");
            anchors.put(who(s), near.name);
            return Result.ok("Linked '" + anchor + "' to nearest node '" + near.name + "' (" + fmt(Manager.graph.get(anchor).dist(near)) + " blocks). Chaining continues from '" + near.name + "'.");
        });
    }

    private static int info(CommandContext<CommandSourceStack> c) {
        Node n = Manager.graph.get(StringArgumentType.getString(c, "name"));
        if (n == null) return fail(c, "No such node.");
        StringBuilder sb = new StringBuilder("Node '" + n.name + "' in " + n.dim);
        sb.append("\n pos ").append(fmt(n.x)).append(' ').append(fmt(n.y)).append(' ').append(fmt(n.z));
        sb.append("\n radius ").append(n.radius).append(", weight ").append(n.weight);
        sb.append(n.dwellMax > 0 ? "\n stop " + n.dwellMin + "-" + n.dwellMax + "s" : "\n not a stop");
        if (n.links.isEmpty()) sb.append("\n links: none (nobody can ever reach or leave this node)");
        for (String l : n.links) {
            Node o = Manager.graph.get(l);
            sb.append("\n -> ").append(l);
            if (o != null) sb.append(" (").append(fmt(n.dist(o))).append(" blocks)");
            else sb.append(" (MISSING)");
        }
        return ok(c, sb.toString());
    }

    private static int list(CommandContext<CommandSourceStack> c) {
        StringBuilder sb = new StringBuilder("Nodes (" + Manager.graph.all().size() + "):");
        for (Node n : Manager.graph.all()) {
            sb.append("\n ").append(n.name).append(" [").append(n.links.size()).append(" links, r=").append(n.radius);
            if (n.dwellMax > 0) sb.append(", stop ").append(n.dwellMin).append('-').append(n.dwellMax).append('s');
            sb.append(']');
        }
        return ok(c, sb.toString());
    }

    // ---------- population ----------

    private static int spawn(CommandContext<CommandSourceStack> c) {
        CommandSourceStack s = c.getSource();
        int groups = IntegerArgumentType.getInteger(c, "groups");
        int a = IntegerArgumentType.getInteger(c, "minSize"), b = IntegerArgumentType.getInteger(c, "maxSize");
        return edit(c, "spawn " + groups, () -> {
            Config.Rule r = new Config.Rule();
            r.dimension = Manager.dimId(worldOf(s));
            r.groups = groups;
            r.minSize = Math.min(a, b);
            r.maxSize = Math.max(a, b);
            Manager.config.population.add(r);
            String warn = Manager.graph.nodesIn(r.dimension).isEmpty() ? " (no nodes in this dimension yet - they appear once you add some)" : "";
            return Result.ok("Population rule added: " + r.groups + " groups of " + r.minSize + "-" + r.maxSize + warn);
        });
    }

    private static int clear(CommandContext<CommandSourceStack> c) {
        CommandSourceStack s = c.getSource();
        return edit(c, "clear", () -> {
            String dim = Manager.dimId(worldOf(s));
            Manager.config.population.removeIf(r -> r.dimension.equals(dim));
            return Result.ok("Removed all populations in " + dim + ".");
        });
    }

    private static int status(CommandContext<CommandSourceStack> c) {
        int viewed = 0, stuck = 0;
        for (Group g : Manager.groups) {
            if (g.viewers.isEmpty()) continue;
            viewed += g.members.size();
            for (Npc n : g.members) if (n.stuck > Viz.STUCK_SECONDS) stuck++;
        }
        return ok(c, "Nodes: " + Manager.graph.all().size() + " | Groups: " + Manager.groups.size()
                + " | NPCs: " + Manager.totalNpcs() + " | NPCs currently visible to someone: " + viewed
                + " | stuck right now: " + stuck + " | stuck hot spots: " + Viz.spots.size());
    }

    // ---------- skins / names ----------

    private static void skinsChanged() {
        Manager.config.save(Manager.configFile());
        for (Group g : Manager.groups) g.reskin();
    }

    private static int skinAdd(CommandContext<CommandSourceStack> c) {
        List<String> added = new ArrayList<>(), bad = new ArrayList<>(), dup = new ArrayList<>();
        for (String u : StringArgumentType.getString(c, "usernames").trim().split("[\\s,]+")) {
            if (u.isEmpty()) continue;
            if (!u.matches("[A-Za-z0-9_]{1,16}")) { bad.add(u); continue; }
            boolean have = false;
            for (String s : Manager.config.skins) if (s.equalsIgnoreCase(u)) have = true;
            if (have) dup.add(u); else { Manager.config.skins.add(u); added.add(u); }
        }
        if (!added.isEmpty()) skinsChanged();
        String msg = (added.isEmpty() ? "Nothing added." : "Added " + String.join(", ", added) + ".")
                + (dup.isEmpty() ? "" : " Already in list: " + String.join(", ", dup) + ".")
                + (bad.isEmpty() ? "" : " Not valid Java usernames: " + String.join(", ", bad) + ".")
                + (added.isEmpty() ? "" : " (" + Manager.config.skins.size() + " skins now; people have been re-dressed.)");
        return bad.isEmpty() || !added.isEmpty() ? ok(c, msg) : fail(c, msg);
    }

    private static int skinRemove(CommandContext<CommandSourceStack> c) {
        String u = StringArgumentType.getString(c, "username");
        if (!Manager.config.skins.removeIf(s -> s.equalsIgnoreCase(u))) return fail(c, "'" + u + "' is not in the skin list.");
        skinsChanged();
        return ok(c, "Removed " + u + " (" + Manager.config.skins.size() + " skins left).");
    }

    private static int skinList(CommandContext<CommandSourceStack> c) {
        List<String> s = Manager.config.skins;
        return ok(c, s.isEmpty() ? "No skins set: everybody uses the default skin. Add some with /parkwalk skin add <username>."
                : "Skins (" + s.size() + "): " + String.join(", ", s) + " | name tags " + (Manager.config.showNames ? "shown" : "hidden"));
    }

    private static int skinClear(CommandContext<CommandSourceStack> c) {
        int n = Manager.config.skins.size();
        Manager.config.skins.clear();
        skinsChanged();
        return ok(c, "Cleared " + n + " skins; everybody uses the default skin.");
    }

    /** /parkwalk name add Alex Smith, Jo, Sam  -> commas separate names (spaces allowed inside a name). */
    private static int nameAdd(CommandContext<CommandSourceStack> c) {
        List<String> added = new ArrayList<>(), dup = new ArrayList<>(), bad = new ArrayList<>();
        for (String raw : StringArgumentType.getString(c, "names").split(",")) {
            String n = raw.trim();
            if (n.isEmpty()) continue;
            if (n.length() > 32) { bad.add(n); continue; }
            boolean have = false;
            for (String s : Manager.config.names) if (s.equalsIgnoreCase(n)) have = true;
            if (have) dup.add(n); else { Manager.config.names.add(n); added.add(n); }
        }
        if (!added.isEmpty()) skinsChanged();
        String msg = (added.isEmpty() ? "Nothing added." : "Added " + String.join(", ", added) + ".")
                + (dup.isEmpty() ? "" : " Already in list: " + String.join(", ", dup) + ".")
                + (bad.isEmpty() ? "" : " Too long (max 32): " + String.join(", ", bad) + ".")
                + (added.isEmpty() ? "" : " (" + Manager.config.names.size() + " names now.)")
                + (Manager.config.showNames ? "" : " Tags are hidden: /parkwalk name show");
        return added.isEmpty() && !bad.isEmpty() ? fail(c, msg) : ok(c, msg);
    }

    private static int nameRemove(CommandContext<CommandSourceStack> c) {
        String u = StringArgumentType.getString(c, "name").trim();
        if (!Manager.config.names.removeIf(s -> s.equalsIgnoreCase(u))) return fail(c, "'" + u + "' is not in the name list.");
        skinsChanged();
        return ok(c, "Removed " + u + " (" + Manager.config.names.size() + " names left).");
    }

    private static int nameList(CommandContext<CommandSourceStack> c) {
        List<String> s = Manager.config.names;
        return ok(c, s.isEmpty() ? "No names set. Add some with /parkwalk name add <name>[, <name>...]"
                : "Names (" + s.size() + "): " + String.join(", ", s) + " | tags " + (Manager.config.showNames ? "shown" : "hidden"));
    }

    private static int nameClear(CommandContext<CommandSourceStack> c) {
        int n = Manager.config.names.size();
        Manager.config.names.clear();
        skinsChanged();
        return ok(c, "Cleared " + n + " names.");
    }

    private static int names(CommandContext<CommandSourceStack> c, Boolean force) {
        boolean on = force != null ? force : !Manager.config.showNames;
        Manager.config.showNames = on;
        Manager.config.save(Manager.configFile());
        for (Group g : Manager.groups) g.refreshNames();
        return ok(c, "Name tags " + (on ? "ON: each person shows a random name from /parkwalk name list (nobody has one while that list is empty)." : "OFF."));
    }

    // ---------- show / debug ----------

    private static int toggleShow(CommandContext<CommandSourceStack> c, Boolean force) {
        if (!(c.getSource().getSender() instanceof Player p)) return fail(c, "Only players can use the graph view.");
        boolean on = force != null ? force : !Viz.showing.contains(p.getUniqueId());
        if (on) Viz.showing.add(p.getUniqueId()); else Viz.showing.remove(p.getUniqueId());
        return ok(c, on
                ? "Graph view ON (within " + fmt(Manager.config.vizRange) + " blocks): blue flame = node, orange flame = stop, "
                  + "green ring = radius, white dots = links, tall white column = your chain anchor. Action bar shows the nearest node."
                : "Graph view off.");
    }

    private static int toggleDebug(CommandContext<CommandSourceStack> c, Boolean force) {
        if (!(c.getSource().getSender() instanceof Player p)) return fail(c, "Only players can use the debug view.");
        boolean on = force != null ? force : !Viz.debugging.contains(p.getUniqueId());
        if (on) Viz.debugging.add(p.getUniqueId()); else Viz.debugging.remove(p.getUniqueId());
        return ok(c, on
                ? "Debug view ON: yellow column = group anchor (dots = heading), blue sparks = each person's goal, "
                  + "red cloud over a head = stuck, red ground columns = stuck hot spots. Action bar shows the nearest person. "
                  + "/parkwalk debug stuck lists hot spots."
                : "Debug view off.");
    }

    private static int debugStuck(CommandContext<CommandSourceStack> c) {
        if (Viz.spots.isEmpty()) return ok(c, "No stuck hot spots recorded. (People rejoin their group after ~4 s stuck; those spots show up here.)");
        List<Viz.Spot> sorted = new ArrayList<>(Viz.spots);
        sorted.sort((x, y) -> Integer.compare(y.count, x.count));
        StringBuilder sb = new StringBuilder("Stuck hot spots (worst first):");
        for (int i = 0; i < Math.min(10, sorted.size()); i++) {
            Viz.Spot sp = sorted.get(i);
            sb.append("\n ").append(sp.count).append("x at ").append(fmt(sp.x)).append(' ').append(fmt(sp.y)).append(' ').append(fmt(sp.z))
              .append(" on edge ").append(sp.where);
            Node near = Manager.graph.nearest(sp.dim, sp.x, sp.y, sp.z);
            if (near != null) {
                double d = Math.sqrt(Math.pow(near.x - sp.x, 2) + Math.pow(near.y - sp.y, 2) + Math.pow(near.z - sp.z, 2));
                sb.append(" (").append(fmt(d)).append(" from '").append(near.name).append("')");
            }
        }
        sb.append("\nFix: move a node, add one at the corner, or raise a radius. /parkwalk debug clear resets the list.");
        return ok(c, sb.toString());
    }

    // ---------- undo / redo ----------

    private static int undo(CommandContext<CommandSourceStack> c, int steps, boolean isUndo) {
        UUID me = who(c.getSource());
        List<String> done = new ArrayList<>();
        for (int i = 0; i < steps; i++) {
            History.Snap s = isUndo ? History.undo(anchors.get(me)) : History.redo(anchors.get(me));
            if (s == null) break;
            done.add(s.label());
            if (s.anchor() != null && Manager.graph.get(s.anchor()) != null) anchors.put(me, s.anchor());
        }
        if (done.isEmpty()) return fail(c, isUndo ? "Nothing to undo." : "Nothing to redo.");
        return ok(c, (isUndo ? "Undid: " : "Redid: ") + String.join(", ", done)
                + " (" + History.undoSize() + " undo / " + History.redoSize() + " redo left)");
    }

    private static int history(CommandContext<CommandSourceStack> c) {
        List<String> l = History.undoLabels(10);
        if (l.isEmpty()) return ok(c, "No edits to undo yet.");
        StringBuilder sb = new StringBuilder("Undo history (newest first, " + History.undoSize() + " total, " + History.redoSize() + " redoable):");
        for (int i = 0; i < l.size(); i++) sb.append("\n ").append(i + 1).append(". ").append(l.get(i));
        return ok(c, sb.toString());
    }
}
