package com.avery.atrain.listener;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.train.TrainTaskRegistry;
import com.avery.atrain.util.SpeedBlockInteract;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerKickEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public class PlayerQuitListener implements Listener {

    private final AtrainPlugin plugin;

    public PlayerQuitListener(AtrainPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        cleanupPlayer(event.getPlayer());
    }

    @EventHandler
    public void onKick(PlayerKickEvent event) {
        cleanupPlayer(event.getPlayer());
    }

    private void cleanupPlayer(Player player) {
        plugin.getChatInputManager().clear(player);
        plugin.getBindPlatformManager().clear(player);
        plugin.getCartSpawnManager().clearCooldown(player);
        if (plugin.getMidRideReturnManager() != null) {
            plugin.getMidRideReturnManager().clearPlayer(player.getUniqueId());
        }
        SpeedBlockInteract.clear(player.getUniqueId());
        if (plugin.getActiveNavigationManager() != null) {
            plugin.getActiveNavigationManager().removeSession(player.getUniqueId());
        }
        if (player.getVehicle() instanceof RideableMinecart cart) {
            if (plugin.getCinematicTransitManager() != null) {
                plugin.getCinematicTransitManager().cancelCart(cart.getUniqueId());
            }
            TrainTaskRegistry.cancel(cart);
        }
        if (plugin.getRouteRecordingManager() != null
                && plugin.getRouteRecordingManager().isRecording(player)) {
            plugin.getRouteRecordingManager().stop(player);
        }
    }
}
