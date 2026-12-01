package dev.parkwalkers;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

final class Events implements Listener {
    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Manager.forget(e.getPlayer(), false);
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Manager.forget(e.getPlayer(), true);
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent e) {
        Manager.forget(e.getPlayer(), true);
    }

    // NPCs are real entities now, so keep players from trading with / hitting / pushing them around.
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent e) { // also covers PlayerInteractAtEntityEvent
        if (Manager.npcIds.contains(e.getRightClicked().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (Manager.npcIds.contains(e.getEntity().getUniqueId())) e.setCancelled(true);
    }
}
