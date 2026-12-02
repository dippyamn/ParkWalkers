package dev.parkwalkers;

import java.lang.reflect.Method;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;

/**
 * Spawns the real entity behind one person. It is created HIDDEN from everybody (setVisibleByDefault(false)),
 * then Group shows it to exactly the players who are in range. All appearance tweaks live here.
 * Mannequin skins use reflection so the plugin still compiles and runs on Paper versions without Mannequin.
 */
final class Appearance {
    private Appearance() {}

    private static boolean skinWarned;

    @SuppressWarnings("unchecked")
    static Entity spawn(World w, Location loc, EntityType type, String skin, String name, boolean showName) {
        Class<? extends Entity> cls = type.getEntityClass();
        if (cls == null) return null;
        Consumer<Entity> init = e -> {
            e.setVisibleByDefault(false);
            e.setPersistent(false);
            e.setSilent(true);
            e.setGravity(false);
            e.setInvulnerable(true);
            if (e instanceof LivingEntity le) {
                le.setAI(false);
                le.setCollidable(false);
                le.setCanPickupItems(false);
            }
            applySkin(e, skin);
            applyName(e, name, showName);
        };
        try {
            return w.spawn(loc, (Class<Entity>) cls, init);
        } catch (Throwable t) {
            ParkWalkers.error("Could not spawn a " + type + " NPC", t);
            return null;
        }
    }

    /** Name tag = the NPC's display name, or nothing. Safe to call on a live entity (used by /parkwalk names). */
    static void applyName(Entity e, String name, boolean show) {
        boolean on = show && name != null && !name.isBlank();
        e.customName(on ? Component.text(name) : null);
        e.setCustomNameVisible(on);
    }

    /** Mannequin#setProfile(ResolvableProfile) via reflection: ResolvableProfile.resolvableProfile().name(skin).build() */
    private static void applySkin(Entity e, String skin) {
        if (skin == null || skin.isBlank()) return;
        try {
            Class<?> mannequin = Class.forName("org.bukkit.entity.Mannequin");
            if (!mannequin.isInstance(e)) return;
            Class<?> rp = Class.forName("io.papermc.paper.datacomponent.item.ResolvableProfile");
            Class<?> builderCls = Class.forName("io.papermc.paper.datacomponent.item.ResolvableProfile$Builder");
            Object builder = rp.getMethod("resolvableProfile").invoke(null);
            builderCls.getMethod("name", String.class).invoke(builder, skin);
            Object profile = builderCls.getMethod("build").invoke(builder);
            Method set = mannequin.getMethod("setProfile", rp);
            set.invoke(e, profile);
        } catch (Throwable t) {
            if (!skinWarned) {
                skinWarned = true;
                ParkWalkers.warn("Could not apply mannequin skins on this server version (" + t + "). People will use the default skin.");
            }
        }
    }
}
