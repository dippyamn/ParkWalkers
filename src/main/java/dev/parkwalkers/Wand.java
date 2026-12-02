package dev.parkwalkers;

import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/** The authoring stick: right-click = add node (auto-linked), sneak + right-click = add unlinked, left-click = remove nearest. */
final class Wand {
    private Wand() {}

    private static NamespacedKey key() { return new NamespacedKey(ParkWalkers.get(), "wand"); }

    static ItemStack create() {
        ItemStack it = new ItemStack(Material.STICK);
        ItemMeta m = it.getItemMeta();
        m.displayName(Component.text("Park Walkers Wand", NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false));
        m.lore(List.of(
                Component.text("Right-click: add a node, auto-linked to nearby nodes", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("Sneak + right-click: add a node with no links", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("Left-click: remove the node nearest the click", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
        m.getPersistentDataContainer().set(key(), PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        return it;
    }

    private static NamespacedKey popKey() { return new NamespacedKey(ParkWalkers.get(), "popwand"); }

    /** Blaze rod: right-click = more popular, left-click = less popular (sneak = bigger steps). */
    static ItemStack createPopularity() {
        ItemStack it = new ItemStack(Material.BLAZE_ROD);
        ItemMeta m = it.getItemMeta();
        m.displayName(Component.text("Park Walkers Popularity Rod", NamedTextColor.GOLD).decoration(TextDecoration.ITALIC, false));
        m.lore(List.of(
                Component.text("Right-click a node: more popular (+0.5)", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("Left-click a node: less popular (-0.5)", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("Sneak: steps of 2 instead of 0.5", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false)));
        m.getPersistentDataContainer().set(popKey(), PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        return it;
    }

    static boolean isPopularity(ItemStack it) {
        if (it == null || it.getType() != Material.BLAZE_ROD || !it.hasItemMeta()) return false;
        return it.getItemMeta().getPersistentDataContainer().has(popKey(), PersistentDataType.BYTE);
    }

    static boolean is(ItemStack it) {
        if (it == null || it.getType() != Material.STICK || !it.hasItemMeta()) return false;
        return it.getItemMeta().getPersistentDataContainer().has(key(), PersistentDataType.BYTE);
    }
}
