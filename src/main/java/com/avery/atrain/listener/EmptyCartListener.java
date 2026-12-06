package com.avery.atrain.listener;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.cinematic.CinematicTransitManager;
import com.avery.atrain.manager.CartSpawnManager;
import com.avery.atrain.model.Stop;
import com.avery.atrain.train.TrainTaskRegistry;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.vehicle.VehicleExitEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.PermissionAttachment;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 玩家下車後移除礦車；上車時觸發導引／列車控速 */
public class EmptyCartListener implements Listener {

    private final AtrainPlugin plugin;
    private final Map<UUID, PermissionAttachment> grimExemptions = new HashMap<>();

    public EmptyCartListener(AtrainPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(ignoreCancelled = true)
    public void onEnter(VehicleEnterEvent event) {
        if (!(event.getVehicle() instanceof RideableMinecart rideable)) return;
        if (!plugin.isManagedCart(rideable)) return;

        CartSpawnManager spawnManager = plugin.getCartSpawnManager();
        if (!(event.getEntered() instanceof Player player)) {
            spawnManager.cancelDespawn(rideable.getUniqueId());
            return;
        }

        boolean isRecordingCart = plugin.getRouteRecordingManager() != null
                && plugin.getRouteRecordingManager().isRecordingCart(rideable.getUniqueId());
        if (!isRecordingCart
                && !spawnManager.consumePreAuthorizedRider(rideable.getUniqueId(), player.getUniqueId())) {
            Stop stop = plugin.getStopManager().getStopAtRail(rideable.getLocation());
            Location platformLoc = rideable.getLocation();
            if (stop == null) {
                CartSpawnManager.SpawnAttachHint hint = spawnManager.peekAttachHint(rideable.getUniqueId());
                if (hint != null) {
                    stop = plugin.getStopManager().getStop(hint.stopId());
                    if (hint.platformLoc() != null) {
                        platformLoc = hint.platformLoc();
                    }
                }
            }
            if (stop != null && !spawnManager.verifyAndChargeBoarding(player, stop, platformLoc)) {
                event.setCancelled(true);
                return;
            }
        }

        spawnManager.cancelDespawn(rideable.getUniqueId());

        // 避免重複賦予 Grim Anticheat 豁免權限（但不可提前 return 中斷發車流程）
        if (!grimExemptions.containsKey(player.getUniqueId())) {
            PermissionAttachment attachment = player.addAttachment(plugin);
            attachment.setPermission("grim.disabled", true);
            grimExemptions.put(player.getUniqueId(), attachment);
            player.recalculatePermissions();
            updateGrimPermissions(player);
        }

        if (isRecordingCart) {
            return;
        }
        if (plugin.getConfigManager().isCinematicTransitEnabled()
                && plugin.getCinematicTransitManager() != null
                && plugin.getCinematicTransitManager().onBoard(rideable, player)) {
            return;
        }
        if (plugin.getConfigManager().isTrainControlEnabled()
                && plugin.getTrainController() != null) {
            plugin.getTrainController().onBoard(rideable, player);
        }
    }

    @EventHandler
    public void onExit(VehicleExitEvent event) {
        if (!(event.getVehicle() instanceof RideableMinecart cart)) return;
        if (!plugin.isManagedCart(cart)) return;
        if (!(event.getExited() instanceof Player player)) return;

        // 移除 Grim Anticheat 豁免權限
        PermissionAttachment attachment = grimExemptions.remove(player.getUniqueId());
        if (attachment != null) {
            try {
                player.removeAttachment(attachment);
                player.recalculatePermissions();
                updateGrimPermissions(player);
            } catch (IllegalArgumentException ignored) {}
        }

        if (plugin.getRouteRecordingManager() != null
                && plugin.getRouteRecordingManager().isRecordingCart(cart.getUniqueId())) {
            return;
        }

        CinematicTransitManager cinematic = plugin.getCinematicTransitManager();
        if (cinematic != null && cinematic.isManaged(cart)) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (cinematic.isManaged(cart)) {
                    cinematic.onPassengerExit(cart);
                } else {
                    TrainTaskRegistry.cancel(cart);
                    plugin.getCartSpawnManager().despawnWhenEmpty(cart);
                }
            });
            return;
        }

        UUID cartId = cart.getUniqueId();
        Bukkit.getScheduler().runTask(plugin, () -> handleNonCinematicExit(cart, cartId));
    }

    private void handleNonCinematicExit(RideableMinecart cart, UUID cartId) {
        if (plugin.getConfigManager().isTrainControlEnabled() && plugin.getTrainController() != null) {
            var tc = plugin.getTrainController();
            List<RideableMinecart> group = tc.getGroupCarts(cartId);
            if (group.size() > 1) {
                if (!tc.isGroupOccupied(cartId)) {
                    despawnGroup(group);
                }
                return;
            }
        }

        if (plugin.getStationAutoStopListener() != null) {
            var autoStop = plugin.getStationAutoStopListener();
            List<RideableMinecart> group = autoStop.getGroupCarts(cartId);
            if (group.size() > 1) {
                if (!autoStop.isGroupOccupied(cartId)) {
                    despawnGroup(group);
                }
                return;
            }
        }

        TrainTaskRegistry.cancel(cart);
        plugin.getCartSpawnManager().despawnWhenEmpty(cart);
    }

    private void despawnGroup(List<RideableMinecart> group) {
        for (RideableMinecart c : group) {
            if (c == null) continue;
            TrainTaskRegistry.cancel(c);
            plugin.getCartSpawnManager().despawnWhenEmpty(c);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        PermissionAttachment attachment = grimExemptions.remove(player.getUniqueId());
        if (attachment != null) {
            try {
                player.removeAttachment(attachment);
                // 玩家退出遊戲時不一定需要 recalculate，但安全起見
                player.recalculatePermissions();
                updateGrimPermissions(player);
            } catch (IllegalArgumentException ignored) {}
        }
    }

    public void clearAll() {
        for (Map.Entry<UUID, PermissionAttachment> entry : grimExemptions.entrySet()) {
            Player player = org.bukkit.Bukkit.getPlayer(entry.getKey());
            if (player != null && player.isOnline()) {
                try {
                    player.removeAttachment(entry.getValue());
                    player.recalculatePermissions();
                    updateGrimPermissions(player);
                } catch (IllegalArgumentException ignored) {}
            }
        }
        grimExemptions.clear();
    }

    private void updateGrimPermissions(Player player) {
        if (!org.bukkit.Bukkit.getPluginManager().isPluginEnabled("GrimAC")) return;
        try {
            ac.grim.grimac.api.GrimUser grimUser = ac.grim.grimac.api.GrimAPIProvider.get().getGrimUser(player.getUniqueId());
            if (grimUser != null) {
                grimUser.updatePermissions();
            }
        } catch (Throwable t) {
            // Ignore
        }
    }
}
