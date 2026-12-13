package com.avery.atrain.listener;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.cinematic.CinematicTransitTask;
import com.avery.atrain.hangrail.HangRailHandler;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import com.avery.atrain.train.TrainMovementTask;
import com.avery.atrain.train.TrainTaskRegistry;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.vehicle.VehicleEntityCollisionEvent;

import java.util.List;
import java.util.UUID;

public class VehicleListener implements Listener {

    private final AtrainPlugin plugin;
    private final HangRailHandler hangRailHandler;

    public VehicleListener(AtrainPlugin plugin) {
        this.plugin = plugin;
        this.hangRailHandler = new HangRailHandler(plugin);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVehicleEntityCollision(VehicleEntityCollisionEvent event) {
        if (!(event.getVehicle() instanceof RideableMinecart cart)) return;
        if (!plugin.isManagedCart(cart)) return;
        var cinematicMgr = plugin.getCinematicTransitManager();
        if (cinematicMgr != null && cinematicMgr.getTaskByCart(cart.getUniqueId()) != null) {
            event.setCancelled(true);
            return;
        }
        if (isSameTrainGroup(cart, event.getEntity())) {
            event.setCancelled(true);
        }
    }

    /** 判斷碰撞對象是否屬於同一受管列車編組的車廂或乘客 */
    public boolean isSameTrainGroup(RideableMinecart cart, Entity hit) {
        if (cart == null || hit == null) return false;
        UUID cartId = cart.getUniqueId();

        var cinematicMgr = plugin.getCinematicTransitManager();
        if (cinematicMgr != null) {
            CinematicTransitTask task = cinematicMgr.getTaskByCart(cartId);
            if (task != null) {
                if (hit instanceof RideableMinecart otherCart) {
                    return task.containsCart(otherCart.getUniqueId());
                }
                if (hit instanceof Player player) {
                    if (player.getVehicle() instanceof RideableMinecart vc && task.containsCart(vc.getUniqueId())) {
                        return true;
                    }
                    for (RideableMinecart c : task.getCars()) {
                        if (c != null && c.getPassengers().contains(player)) {
                            return true;
                        }
                    }
                }
                return false;
            }
        }

        List<RideableMinecart> group = List.of();
        if (plugin.getTrainController() != null
                && plugin.getConfigManager() != null
                && plugin.getConfigManager().isTrainControlEnabled()) {
            group = plugin.getTrainController().getGroupCarts(cartId);
        } else if (plugin.getStationAutoStopListener() != null) {
            group = plugin.getStationAutoStopListener().getGroupCarts(cartId);
        }
        if (group.isEmpty()) return false;

        if (hit instanceof RideableMinecart otherCart) {
            return containsCartId(group, otherCart.getUniqueId());
        }
        if (hit instanceof Player player) {
            if (player.getVehicle() instanceof RideableMinecart vc && containsCartId(group, vc.getUniqueId())) {
                return true;
            }
            for (RideableMinecart c : group) {
                if (c != null && c.getPassengers().contains(player)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean containsCartId(List<RideableMinecart> group, UUID cartId) {
        if (cartId == null) return false;
        for (RideableMinecart c : group) {
            if (c != null && cartId.equals(c.getUniqueId())) {
                return true;
            }
        }
        return false;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDestroy(VehicleDestroyEvent event) {
        if (!(event.getVehicle() instanceof Minecart cart)) return;
        if (!plugin.isManagedCart(cart)) return;
        // 攔截受管礦車破壞掉落物，防止玩家反覆生車並破壞來刷取礦車物品
        event.setCancelled(true);
        TrainMovementTask task = TrainTaskRegistry.get(cart);
        if (task != null) task.cancel();
        if (plugin.getCinematicTransitManager() != null) {
            plugin.getCinematicTransitManager().cancelCart(cart.getUniqueId());
        }
        if (plugin.getCartSpawnManager() != null) {
            plugin.getCartSpawnManager().cleanupCartTracking(cart.getUniqueId());
        }
        if (cart instanceof org.bukkit.entity.minecart.RideableMinecart rc) {
            plugin.activeManagedCarts.remove(rc);
        }
        cart.eject();
        cart.remove();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntitySpawn(org.bukkit.event.entity.EntitySpawnEvent event) {
        if (event.getEntity() instanceof org.bukkit.entity.minecart.RideableMinecart cart) {
            if (plugin.isManagedCart(cart)) {
                plugin.activeManagedCarts.add(cart);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDeath(org.bukkit.event.entity.EntityDeathEvent event) {
        if (event.getEntity() instanceof org.bukkit.entity.minecart.RideableMinecart cart) {
            plugin.activeManagedCarts.remove(cart);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChunkLoad(org.bukkit.event.world.ChunkLoadEvent event) {
        for (org.bukkit.entity.Entity entity : event.getChunk().getEntities()) {
            if (entity instanceof org.bukkit.entity.minecart.RideableMinecart cart && plugin.isManagedCart(cart)) {
                plugin.activeManagedCarts.add(cart);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChunkUnload(org.bukkit.event.world.ChunkUnloadEvent event) {
        for (org.bukkit.entity.Entity entity : event.getChunk().getEntities()) {
            if (entity instanceof org.bukkit.entity.minecart.RideableMinecart cart) {
                plugin.activeManagedCarts.remove(cart);
            }
        }
    }

    // 懸浮軌道改由 HangRailTask 每 tick 主動吊住（見 HangRailTask），
    // 不再依賴 VehicleMoveEvent（事件僅在移動時觸發，靜止/掉落中的礦車會抓不到）。

    public HangRailHandler getHangRailHandler() {
        return hangRailHandler;
    }
}
