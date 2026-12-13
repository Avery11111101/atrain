package com.avery.atrain.listener;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.cinematic.CinematicTransitManager;
import com.avery.atrain.cinematic.CinematicTransitTask;
import com.avery.atrain.manager.CartSpawnManager;
import com.avery.atrain.model.Stop;
import com.avery.atrain.train.TrainTaskRegistry;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.vehicle.VehicleExitEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 玩家下車後移除礦車；上車時觸發導引／列車控速 */
public class EmptyCartListener implements Listener {

    private static final long ORPHANED_EMPTY_CAR_TICKS = 100L;

    private final AtrainPlugin plugin;
    private final Map<UUID, PermissionAttachment> grimExemptions = new HashMap<>();
    /** 非導引多節編組出現部分下車時，追蹤曾同組的車廂 UUID 集合（含已拉開距離者） */
    private final Map<UUID, Set<UUID>> virtualConsists = new ConcurrentHashMap<>();
    /** 記錄某節曾屬編組之車廂因乘客下車變空的伺服器 tick */
    private final Map<UUID, Long> emptyExitedAt = new ConcurrentHashMap<>();
    private BukkitTask cleanupTask;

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
        emptyExitedAt.remove(rideable.getUniqueId());

        boolean isRecordingCart = plugin.getRouteRecordingManager() != null
                && plugin.getRouteRecordingManager().isRecordingCart(rideable.getUniqueId());
        Stop currentRailStop = plugin.getStopManager().getStopAtRail(rideable.getLocation());
        String currentStopId = currentRailStop != null ? currentRailStop.getId() : null;
        if (!isRecordingCart
                && !spawnManager.consumePreAuthorizedRider(rideable.getUniqueId(), player.getUniqueId(), currentStopId)) {
            Stop stop = currentRailStop;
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
            if (stop == null && plugin.getCinematicTransitManager() != null) {
                CinematicTransitTask task = plugin.getCinematicTransitManager().getTaskByCart(rideable.getUniqueId());
                if (task != null && !task.isCancelled()
                        && task.getPhase() == CinematicTransitTask.Phase.DWELLING) {
                    stop = task.getCurrentStop();
                    if (stop != null) {
                        Location taskLoc = stop.getRailLocation(task.getDirection());
                        if (taskLoc != null) {
                            platformLoc = taskLoc;
                        }
                    }
                }
            }
            if (stop == null) {
                if (plugin.getTrainController() != null) {
                    stop = plugin.getTrainController().getDwellingStop(rideable.getUniqueId());
                }
                if (stop == null && plugin.getStationAutoStopListener() != null) {
                    stop = plugin.getStationAutoStopListener().getDwellingStop(rideable.getUniqueId());
                }
                if (stop != null) {
                    Location primaryLoc = stop.getPrimaryRailLocation();
                    if (primaryLoc != null) {
                        platformLoc = primaryLoc;
                    }
                }
            }
            if (stop != null && !spawnManager.verifyAndChargeBoarding(player, stop, platformLoc)) {
                event.setCancelled(true);
                return;
            }
        }

        spawnManager.cancelDespawn(rideable.getUniqueId());
        var returnMgr = plugin.getMidRideReturnManager();
        if (returnMgr != null) {
            returnMgr.clearPending(player.getUniqueId());
            Stop enterStop = plugin.getStopManager().getStopAtRail(rideable.getLocation());
            if (enterStop != null) {
                var enterDir = enterStop.isOnReturnPlatformOnly(rideable.getLocation())
                        ? com.avery.atrain.model.TravelDirection.REVERSE
                        : com.avery.atrain.model.TravelDirection.FORWARD;
                returnMgr.recordLastStop(player.getUniqueId(), enterStop, enterDir);
            }
        }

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
        spawnManager.clearPendingConsist(rideable.getUniqueId());
        if (plugin.getConfigManager().isCinematicTransitEnabled()
                && plugin.getCinematicTransitManager() != null
                && plugin.getCinematicTransitManager().onBoard(rideable, player)) {
            return;
        }
        if (plugin.getStationAutoStopListener() != null) {
            plugin.getStationAutoStopListener().markPassengerPaid(rideable.getUniqueId(), player.getUniqueId());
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
        revokeGrimExemption(player);

        if (plugin.getRouteRecordingManager() != null
                && plugin.getRouteRecordingManager().isRecordingCart(cart.getUniqueId())) {
            return;
        }

        CinematicTransitManager cinematic = plugin.getCinematicTransitManager();
        if (cinematic != null && cinematic.isManaged(cart)) {
            CinematicTransitTask activeTask = cinematic.getTaskByCart(cart.getUniqueId());
            Stop lastStop = (activeTask != null && activeTask.getPhase() == CinematicTransitTask.Phase.MOVING)
                    ? activeTask.getCurrentStop()
                    : null;
            com.avery.atrain.model.TravelDirection lastDir = activeTask != null
                    ? activeTask.getDirection()
                    : com.avery.atrain.model.TravelDirection.FORWARD;
            Location exitCartLoc = cart.getLocation();
            player.stopSound(org.bukkit.Sound.ENTITY_MINECART_RIDING, org.bukkit.SoundCategory.NEUTRAL);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (cinematic.isManaged(cart)) {
                    cinematic.onPassengerExit(cart);
                } else {
                    TrainTaskRegistry.cancel(cart);
                    plugin.getCartSpawnManager().despawnWhenEmpty(cart);
                }
                var returnMgr = plugin.getMidRideReturnManager();
                if (returnMgr != null && lastStop != null) {
                    returnMgr.offerReturnIfMidRide(player, lastStop, lastDir, exitCartLoc);
                }
            });
            return;
        }

        UUID cartId = cart.getUniqueId();
        Location exitCartLoc = cart.getLocation();
        var trainTask = TrainTaskRegistry.get(cart);
        Stop nonCinematicLastStop = (trainTask != null && trainTask.getSession() != null)
                ? plugin.getStopManager().getStop(trainTask.getSession().getCurrentStopId())
                : null;
        Bukkit.getScheduler().runTask(plugin, () -> {
            handleNonCinematicExit(cart, cartId);
            var returnMgr = plugin.getMidRideReturnManager();
            if (returnMgr != null) {
                var rec = returnMgr.getLastStopRecord(player.getUniqueId());
                var dir = rec != null ? rec.direction() : com.avery.atrain.model.TravelDirection.FORWARD;
                returnMgr.offerReturnIfMidRide(player, nonCinematicLastStop, dir, exitCartLoc);
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDestroy(VehicleDestroyEvent event) {
        if (!(event.getVehicle() instanceof RideableMinecart cart)) return;
        if (event.isCancelled() && !plugin.isManagedCart(cart)) return;
        for (org.bukkit.entity.Entity passenger : cart.getPassengers()) {
            if (passenger instanceof Player player) {
                revokeGrimExemption(player);
            }
        }
        UUID cartId = cart.getUniqueId();
        emptyExitedAt.remove(cartId);
        Set<UUID> group = virtualConsists.remove(cartId);
        if (group != null) {
            group.remove(cartId);
            if (!group.isEmpty()) {
                Set<UUID> snapshot = new LinkedHashSet<>(group);
                Bukkit.getScheduler().runTask(plugin, () -> reapVirtualGroupIfEmpty(snapshot));
            }
        }
    }

    private void handleNonCinematicExit(RideableMinecart cart, UUID cartId) {
        Set<UUID> groupIds = collectAssociatedCartIds(cartId);
        if (groupIds.size() <= 1) {
            emptyExitedAt.remove(cartId);
            removeFromVirtualConsist(cartId);
            TrainTaskRegistry.cancel(cart);
            plugin.getCartSpawnManager().despawnWhenEmpty(cart);
            return;
        }

        if (!isAnyCartOccupied(groupIds, cart)) {
            despawnVirtualGroup(groupIds, cart, cartId);
            return;
        }

        Set<UUID> shared = ConcurrentHashMap.newKeySet();
        shared.addAll(groupIds);
        for (UUID id : groupIds) {
            virtualConsists.put(id, shared);
        }
        if (cart.isValid() && !cart.isDead() && !hasPlayerPassenger(cart)) {
            emptyExitedAt.put(cartId, (long) plugin.getServer().getCurrentTick());
        }
        ensureCleanupTaskRunning();
    }

    private Set<UUID> collectAssociatedCartIds(UUID seedId) {
        Set<UUID> ids = new LinkedHashSet<>();
        ids.add(seedId);

        if (plugin.getConfigManager().isTrainControlEnabled() && plugin.getTrainController() != null) {
            for (RideableMinecart c : plugin.getTrainController().getGroupCarts(seedId)) {
                if (c != null) ids.add(c.getUniqueId());
            }
        }
        if (plugin.getStationAutoStopListener() != null) {
            for (RideableMinecart c : plugin.getStationAutoStopListener().getGroupCarts(seedId)) {
                if (c != null) ids.add(c.getUniqueId());
            }
        }

        List<UUID> snapshot = new ArrayList<>(ids);
        for (UUID id : snapshot) {
            Set<UUID> existing = virtualConsists.get(id);
            if (existing != null) {
                ids.addAll(existing);
            }
        }
        return ids;
    }

    private boolean isAnyCartOccupied(Set<UUID> groupIds, RideableMinecart knownCart) {
        UUID knownId = knownCart != null ? knownCart.getUniqueId() : null;
        for (UUID id : groupIds) {
            RideableMinecart r = id.equals(knownId) ? knownCart : findCart(id);
            if (r != null && r.isValid() && !r.isDead() && hasPlayerPassenger(r)) {
                return true;
            }
        }
        return false;
    }

    private boolean hasPlayerPassenger(RideableMinecart cart) {
        for (Entity e : cart.getPassengers()) {
            if (e instanceof Player p && p.isOnline()) {
                return true;
            }
        }
        return false;
    }

    private void despawnVirtualGroup(Set<UUID> groupIds, RideableMinecart knownCart, UUID knownId) {
        for (UUID id : groupIds) {
            emptyExitedAt.remove(id);
            removeFromVirtualConsist(id);
            RideableMinecart r = id.equals(knownId) ? knownCart : findCart(id);
            if (r != null) {
                TrainTaskRegistry.cancel(r);
                plugin.getCartSpawnManager().despawnWhenEmpty(r);
            }
        }
    }

    private void removeFromVirtualConsist(UUID cartId) {
        Set<UUID> group = virtualConsists.remove(cartId);
        if (group != null) {
            group.remove(cartId);
            if (group.size() <= 1) {
                for (UUID remaining : new ArrayList<>(group)) {
                    virtualConsists.remove(remaining, group);
                }
                group.clear();
            }
        }
    }

    private void reapVirtualGroupIfEmpty(Set<UUID> groupIds) {
        if (groupIds.isEmpty()) return;
        if (!isAnyCartOccupied(groupIds, null)) {
            despawnVirtualGroup(groupIds, null, null);
        }
    }

    private void ensureCleanupTaskRunning() {
        if (cleanupTask != null && !cleanupTask.isCancelled()) return;
        cleanupTask = Bukkit.getScheduler().runTaskTimer(plugin, this::cleanupOrphanedCarts, 20L, 20L);
    }

    private void cleanupOrphanedCarts() {
        if (virtualConsists.isEmpty() && emptyExitedAt.isEmpty()) {
            if (cleanupTask != null) {
                cleanupTask.cancel();
                cleanupTask = null;
            }
            return;
        }

        Set<Set<UUID>> uniqueGroups = Collections.newSetFromMap(new IdentityHashMap<>());
        uniqueGroups.addAll(virtualConsists.values());
        for (Set<UUID> group : uniqueGroups) {
            reapVirtualGroupIfEmpty(new LinkedHashSet<>(group));
        }

        long now = plugin.getServer().getCurrentTick();
        for (Map.Entry<UUID, Long> entry : new ArrayList<>(emptyExitedAt.entrySet())) {
            UUID id = entry.getKey();
            long exitedTick = entry.getValue();
            if (now - exitedTick < ORPHANED_EMPTY_CAR_TICKS) continue;

            RideableMinecart r = findCart(id);
            if (r == null || !r.isValid() || r.isDead() || hasPlayerPassenger(r)) {
                emptyExitedAt.remove(id, exitedTick);
                continue;
            }
            if (!isPhysicallyCoupledToOccupied(id)) {
                emptyExitedAt.remove(id, exitedTick);
                removeFromVirtualConsist(id);
                TrainTaskRegistry.cancel(r);
                plugin.getCartSpawnManager().despawnWhenEmpty(r);
            }
        }

        if (virtualConsists.isEmpty() && emptyExitedAt.isEmpty() && cleanupTask != null) {
            cleanupTask.cancel();
            cleanupTask = null;
        }
    }

    private boolean isPhysicallyCoupledToOccupied(UUID cartId) {
        if (plugin.getConfigManager().isTrainControlEnabled() && plugin.getTrainController() != null) {
            if (plugin.getTrainController().isGroupOccupied(cartId)) {
                return true;
            }
        }
        if (plugin.getStationAutoStopListener() != null) {
            if (plugin.getStationAutoStopListener().isGroupOccupied(cartId)) {
                return true;
            }
        }
        return false;
    }

    private RideableMinecart findCart(UUID cartId) {
        Entity entity = Bukkit.getEntity(cartId);
        return entity instanceof RideableMinecart r ? r : null;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        revokeGrimExemption(event.getPlayer());
    }

    private void revokeGrimExemption(Player player) {
        if (player == null) return;
        PermissionAttachment attachment = grimExemptions.remove(player.getUniqueId());
        if (attachment != null) {
            try {
                player.removeAttachment(attachment);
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
        if (cleanupTask != null) {
            cleanupTask.cancel();
            cleanupTask = null;
        }
        virtualConsists.clear();
        emptyExitedAt.clear();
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
