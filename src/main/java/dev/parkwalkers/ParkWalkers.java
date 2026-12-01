package dev.parkwalkers;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

public final class ParkWalkers extends JavaPlugin {
    private static ParkWalkers instance;

    static ParkWalkers get() { return instance; }

    static void error(String msg, Throwable t) {
        if (instance != null) instance.getLogger().log(Level.SEVERE, msg, t);
        else t.printStackTrace();
    }

    static void warn(String msg) {
        if (instance != null) instance.getLogger().warning(msg);
    }

    @Override
    public void onEnable() {
        instance = this;
        Manager.start(getDataFolder().toPath());
        Bukkit.getPluginManager().registerEvents(new Events(), this);
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            Manager.tick();
            Viz.tick();
        }, 1L, 1L);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register(ParkCommands.build(), "Park Walkers: authoring, debug and crowd control"));
    }

    @Override
    public void onDisable() {
        Manager.stop(); // despawns every NPC entity
        instance = null;
    }
}
