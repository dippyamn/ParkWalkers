package dev.parkwalkers;

import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.util.RayTraceResult;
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

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onWand(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        boolean pop = Wand.isPopularity(e.getItem());
        if (!pop && !Wand.is(e.getItem())) return;
        Action a = e.getAction();
        if (a == Action.PHYSICAL) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (!p.hasPermission("parkwalkers.admin")) return;
        boolean left = a == Action.LEFT_CLICK_AIR || a == Action.LEFT_CLICK_BLOCK;

        Location at = null;
        Block b = e.getClickedBlock();
        BlockFace face = e.getBlockFace();
        if (b != null) {
            Block rel = b.getRelative(face);
            double py = rel.getY();
            if (face == BlockFace.UP && e.getInteractionPoint() != null) py = e.getInteractionPoint().getY();
            at = new Location(p.getWorld(), b.getX() + 0.5 + face.getModX(), py, b.getZ() + 0.5 + face.getModZ());
            if (face == BlockFace.UP) at.setX(b.getX() + 0.5);
        } else {
            RayTraceResult hit = p.rayTraceBlocks(40);
            if (hit != null && hit.getHitBlock() != null && hit.getHitBlockFace() != null) {
                Block hb = hit.getHitBlock();
                Block rel = hb.getRelative(hit.getHitBlockFace());
                at = new Location(p.getWorld(), rel.getX() + 0.5, rel.getY(), rel.getZ() + 0.5);
            } else if (!left) {
                at = p.getLocation();
            }
        }
        if (at == null) return;
        if (pop) ParkCommands.wandWeight(p, at, left, p.isSneaking());
        else if (left) ParkCommands.wandRemove(p, at);
        else ParkCommands.wandAdd(p, at, !p.isSneaking());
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
