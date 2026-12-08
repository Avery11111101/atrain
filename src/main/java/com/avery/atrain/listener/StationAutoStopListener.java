package com.avery.atrain.listener;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.model.Stop;
import com.avery.atrain.util.RailUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.vehicle.VehicleCreateEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** 礦車經過金磚站點時自動停車，與路線系統無關；支援同站多車集結連掛 */
public class StationAutoStopListener implements Listener {

    private final AtrainPlugin plugin;
    /** 依站點 ID 記錄目前停靠倒數中的待發車群組 */
    private final Map<String, List<StationDwellGroup>> activeGroupsByStop = new ConcurrentHashMap<>();
    /** 反查車廂目前所屬的停靠群組 */
    private final Map<UUID, StationDwellGroup> cartToGroup = new ConcurrentHashMap<>();
    /** 發車後須先離開該站才會再次觸發 */
    private final Map<UUID, String> mustLeaveStop = new ConcurrentHashMap<>();
    /** 本次進站是否已觸發（含生點在站內的情況） */
    private final Map<UUID, String> visitStop = new ConcurrentHashMap<>();
    private final Map<String, Long> stationLastDepartureTick = new ConcurrentHashMap<>();

    public StationAutoStopListener(AtrainPlugin plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCreate(VehicleCreateEvent event) {
        if (!(event.getVehicle() instanceof RideableMinecart cart)) return;
        if (!plugin.isManagedCart(cart)) return;
        if (plugin.getRouteRecordingManager() != null
                && plugin.getRouteRecordingManager().isRecordingCart(cart.getUniqueId())) return;
        if (plugin.getConfigManager().isTrainControlEnabled()) return;
        if (!plugin.getConfigManager().isAutoStopEnabled()) return;
        Stop on = plugin.getStopManager().getStopAtRail(cart.getLocation());
        if (on == null) return;
        UUID cartId = cart.getUniqueId();
        if (mustLeaveStop.containsKey(cartId) || visitStop.containsKey(cartId)) return;
        visitStop.put(cartId, on.getId());
        Bukkit.getScheduler().runTask(plugin, () -> beginDwell(cart, on, true));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDestroy(VehicleDestroyEvent event) {
        if (!(event.getVehicle() instanceof RideableMinecart)) return;
        UUID cartId = event.getVehicle().getUniqueId();
        releaseCartFromGroup(cartId, false);
        mustLeaveStop.remove(cartId);
        visitStop.remove(cartId);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(VehicleMoveEvent event) {
        if (!(event.getVehicle() instanceof RideableMinecart cart)) return;
        if (!plugin.isManagedCart(cart)) return;
        if (plugin.getRouteRecordingManager() != null
                && plugin.getRouteRecordingManager().isRecordingCart(cart.getUniqueId())) return;
        if (plugin.getConfigManager().isTrainControlEnabled()) return;
        if (!plugin.getConfigManager().isAutoStopEnabled()) return;

        Location to = cart.getLocation();
        UUID cartId = cart.getUniqueId();

        StationDwellGroup group = cartToGroup.get(cartId);
        if (group != null && group.active) {
            if (group.stop != null && !group.stop.containsRail(to)) {
                releaseCartFromGroup(cartId, true);
            } else {
                cart.setVelocity(new Vector(0, 0, 0));
                cart.setMaxSpeed(0);
            }
            return;
        }

        Stop on = plugin.getStopManager().getStopAtRail(to);
        if (on == null) {
            visitStop.remove(cartId);
            if (mustLeaveStop.remove(cartId) != null && plugin.getCartSpawnManager() != null) {
                plugin.getCartSpawnManager().consumeAttachHint(cartId);
            }
            return;
        }

        String leaveId = mustLeaveStop.get(cartId);
        if (leaveId != null && leaveId.equals(on.getId())) {
            return;
        }

        String visited = visitStop.get(cartId);
        if (on.getId().equals(visited)) {
            return;
        }

        visitStop.put(cartId, on.getId());
        beginDwell(cart, on, false);
    }

    /** 取得指定礦車所屬站內連掛群組中的所有有效礦車 */
    public List<RideableMinecart> getGroupCarts(UUID cartId) {
        if (cartId == null) return List.of();
        StationDwellGroup group = cartToGroup.get(cartId);
        if (group != null && group.active) {
            List<RideableMinecart> out = new ArrayList<>(group.cartIds.size());
            for (UUID id : new ArrayList<>(group.cartIds)) {
                Minecart m = findCart(id);
                if (m instanceof RideableMinecart r && r.isValid() && !r.isDead()) {
                    out.add(r);
                }
            }
            if (!out.isEmpty()) {
                return Collections.unmodifiableList(out);
            }
        }
        Minecart single = findCart(cartId);
        if (single instanceof RideableMinecart r && r.isValid() && !r.isDead()) {
            return List.of(r);
        }
        return List.of();
    }

    /** 檢查指定礦車所屬站內連掛群組內是否仍有任一玩家乘客 */
    public boolean isGroupOccupied(UUID cartId) {
        for (RideableMinecart c : getGroupCarts(cartId)) {
            if (!c.isValid() || c.isDead()) continue;
            for (Entity e : c.getPassengers()) {
                if (e instanceof Player) return true;
            }
        }
        return false;
    }

    /** 若指定礦車目前位於未發車的站內停靠群組中，回傳對應站點 */
    public Stop getDwellingStop(UUID cartId) {
        if (cartId == null) return null;
        StationDwellGroup group = cartToGroup.get(cartId);
        if (group != null && group.active) {
            return group.stop;
        }
        return null;
    }

    /** 標記在停靠期間通過站點驗票上車的玩家為當站已付費，避免發車重複扣款 */
    public void markPassengerPaid(UUID cartId, UUID playerId) {
        if (cartId == null || playerId == null) return;
        StationDwellGroup group = cartToGroup.get(cartId);
        if (group != null && group.active) {
            group.paidPassengers.add(playerId);
        }
    }

    private void beginDwell(Minecart cart, Stop stop, boolean fromCreate) {
        if (cart == null || !cart.isValid() || cart.isDead() || stop == null) return;
        UUID cartId = cart.getUniqueId();
        releaseCartFromGroup(cartId, false);

        float savedSpeed = (float) cart.getMaxSpeed();
        if (savedSpeed < 0.01f) {
            savedSpeed = (float) plugin.getConfigManager().getCartSpeed();
        }

        boolean consistEnabled = plugin.getConfigManager().isTrainConsistEnabled();
        int maxCars = consistEnabled ? plugin.getConfigManager().getTrainConsistMaxCars() : 1;
        long now = plugin.getServer().getCurrentTick();
        boolean returnPlatform = stop.isOnReturnPlatformOnly(cart.getLocation());
        Vector approach = resolveApproachVector(cart);

        StationDwellGroup existing = findJoinableGroup(stop.getId(), returnPlatform, approach, maxCars, now);
        if (existing != null) {
            if (!existing.cartIds.contains(cartId)) {
                existing.cartIds.add(cartId);
            }
            existing.savedMaxSpeeds.put(cartId, savedSpeed);
            cartToGroup.put(cartId, existing);
            if (fromCreate) {
                addExistingPlayersAsPaid(cart, existing);
            }

            if (existing.departDir.lengthSquared() < 0.0001 && approach.lengthSquared() >= 0.0001) {
                existing.departDir.copy(approach);
            }

            cart.setVelocity(new Vector(0, 0, 0));
            cart.setMaxSpeed(0);

            int minCoupleDwell = plugin.getConfigManager().getTrainConsistMinCoupleDwellTicks();
            long remaining = existing.departureTick - now;
            if (consistEnabled && minCoupleDwell > 0 && remaining < minCoupleDwell) {
                existing.departureTick = now + minCoupleDwell;
                stationLastDepartureTick.merge(stop.getId(), existing.departureTick, Math::max);
                if (existing.releaseTask != null) {
                    existing.releaseTask.cancel();
                }
                existing.releaseTask = Bukkit.getScheduler().runTaskLater(plugin,
                        () -> releaseGroup(existing, true), minCoupleDwell);
            }
            return;
        }

        int dwell = stop.getDwellTimeTicks();
        long minDep = now + dwell;
        long lastDep = stationLastDepartureTick.getOrDefault(stop.getId(), 0L);
        long actualDep = Math.max(minDep, lastDep + 20L);
        stationLastDepartureTick.put(stop.getId(), actualDep);
        long dwellTicks = Math.max(1L, actualDep - now);

        StationDwellGroup group = new StationDwellGroup(stop.getId(), stop, returnPlatform, approach, actualDep);
        group.cartIds.add(cartId);
        group.savedMaxSpeeds.put(cartId, savedSpeed);
        group.active = true;
        if (fromCreate) {
            addExistingPlayersAsPaid(cart, group);
        }

        cartToGroup.put(cartId, group);
        activeGroupsByStop.computeIfAbsent(stop.getId(), k -> new CopyOnWriteArrayList<>()).add(group);

        cart.setVelocity(new Vector(0, 0, 0));
        cart.setMaxSpeed(0);

        group.releaseTask = Bukkit.getScheduler().runTaskLater(plugin,
                () -> releaseGroup(group, true), dwellTicks);
    }

    private Vector resolveApproachVector(Minecart cart) {
        Vector approach = cart.getVelocity().clone();
        approach.setY(0);
        if (approach.lengthSquared() < 0.0001) {
            return new Vector();
        }
        return approach.normalize();
    }

    private StationDwellGroup findJoinableGroup(String stopId, boolean returnPlatform,
                                                Vector approachDir, int maxCars, long now) {
        List<StationDwellGroup> groups = activeGroupsByStop.get(stopId);
        if (groups == null || groups.isEmpty()) return null;

        Vector normApproach = null;
        if (approachDir != null) {
            Vector flat = approachDir.clone().setY(0);
            if (flat.lengthSquared() >= 0.0001) {
                normApproach = flat.normalize();
            }
        }

        for (StationDwellGroup group : groups) {
            if (!group.active) continue;
            pruneInvalidCarts(group);
            if (group.cartIds.isEmpty()) {
                releaseGroup(group, false);
                continue;
            }
            if (group.returnPlatform != returnPlatform) continue;
            if (normApproach != null && group.departDir.lengthSquared() >= 0.0001) {
                Vector gDir = group.departDir.clone().setY(0);
                if (gDir.lengthSquared() >= 0.0001 && gDir.normalize().dot(normApproach) <= 0.5) {
                    continue;
                }
            }
            if (group.departureTick > now && group.cartIds.size() < maxCars) {
                return group;
            }
        }
        return null;
    }

    private void pruneInvalidCarts(StationDwellGroup group) {
        var it = group.cartIds.iterator();
        while (it.hasNext()) {
            UUID id = it.next();
            Minecart m = findCart(id);
            if (m == null || !m.isValid() || m.isDead()) {
                it.remove();
                group.savedMaxSpeeds.remove(id);
                cartToGroup.remove(id, group);
            }
        }
    }

    private void releaseGroup(StationDwellGroup group, boolean restoreSpeed) {
        if (group == null || !group.active) return;
        group.active = false;
        if (group.releaseTask != null) {
            group.releaseTask.cancel();
            group.releaseTask = null;
        }
        removeGroupFromStopIndex(group);

        List<UUID> snapshot = new ArrayList<>(group.cartIds);
        boolean shouldDepart = restoreSpeed;
        if (shouldDepart && group.stop != null) {
            verifyContinuingPassengers(group, snapshot);
            if (!hasAnyOnlinePlayer(snapshot)) {
                shouldDepart = false;
                var spawnManager = plugin.getCartSpawnManager();
                if (spawnManager != null) {
                    for (UUID id : snapshot) {
                        if (findCart(id) instanceof RideableMinecart rc) {
                            spawnManager.despawnWhenEmpty(rc);
                        }
                    }
                }
            }
        }
        float fallbackSpeed = (float) plugin.getConfigManager().getCartSpeed();
        for (UUID id : snapshot) {
            cartToGroup.remove(id, group);
            if (shouldDepart) {
                float savedMax = group.savedMaxSpeeds.getOrDefault(id, fallbackSpeed);
                pushCartOnDeparture(id, group.stopId, savedMax, group.departDir);
            }
        }
        group.cartIds.clear();
        group.savedMaxSpeeds.clear();
        group.paidPassengers.clear();
    }

    private void addExistingPlayersAsPaid(Minecart cart, StationDwellGroup group) {
        if (cart == null || group == null) return;
        for (Entity e : cart.getPassengers()) {
            if (e instanceof Player p) {
                group.paidPassengers.add(p.getUniqueId());
            }
        }
    }

    private void verifyContinuingPassengers(StationDwellGroup group, List<UUID> cartIds) {
        var spawnManager = plugin.getCartSpawnManager();
        if (spawnManager == null || group.stop == null) return;
        Location refLoc = group.stop.getPrimaryRailLocation();
        for (UUID id : cartIds) {
            Minecart c = findCart(id);
            if (c != null && c.isValid() && !c.isDead()) {
                refLoc = c.getLocation();
                break;
            }
        }
        Stop nextStop = spawnManager.resolveNextStopForBoarding(group.stop, refLoc);
        for (UUID id : cartIds) {
            Minecart cart = findCart(id);
            if (cart == null || !cart.isValid() || cart.isDead()) continue;
            for (Entity e : new ArrayList<>(cart.getPassengers())) {
                if (!(e instanceof Player p) || !p.isOnline()) continue;
                if (group.paidPassengers.contains(p.getUniqueId())) continue;
                if (spawnManager.verifyAndChargeContinuingRide(p, group.stop, nextStop)) {
                    group.paidPassengers.add(p.getUniqueId());
                } else {
                    cart.removePassenger(p);
                }
            }
        }
    }

    private boolean hasAnyOnlinePlayer(List<UUID> cartIds) {
        for (UUID id : cartIds) {
            Minecart cart = findCart(id);
            if (cart == null || !cart.isValid() || cart.isDead()) continue;
            for (Entity e : cart.getPassengers()) {
                if (e instanceof Player p && p.isOnline()) return true;
            }
        }
        return false;
    }

    private void releaseCartFromGroup(UUID cartId, boolean restoreSpeed) {
        StationDwellGroup group = cartToGroup.remove(cartId);
        if (group == null) return;

        group.cartIds.remove(cartId);
        Float savedMax = group.savedMaxSpeeds.remove(cartId);
        if (restoreSpeed) {
            float speed = savedMax != null ? savedMax : (float) plugin.getConfigManager().getCartSpeed();
            pushCartOnDeparture(cartId, group.stopId, speed, group.departDir);
        }
        if (group.cartIds.isEmpty()) {
            group.active = false;
            if (group.releaseTask != null) {
                group.releaseTask.cancel();
                group.releaseTask = null;
            }
            removeGroupFromStopIndex(group);
        }
    }

    private void removeGroupFromStopIndex(StationDwellGroup group) {
        List<StationDwellGroup> list = activeGroupsByStop.get(group.stopId);
        if (list != null) {
            list.remove(group);
            if (list.isEmpty()) {
                activeGroupsByStop.remove(group.stopId, list);
            }
        }
    }

    private void pushCartOnDeparture(UUID cartId, String stopId, float savedMaxSpeed, Vector departDir) {
        if (plugin.getCartSpawnManager() != null) {
            plugin.getCartSpawnManager().consumeAttachHint(cartId);
        }
        Minecart cart = findCart(cartId);
        if (cart != null && cart.isValid() && !cart.isDead()) {
            cart.setMaxSpeed(savedMaxSpeed);
            Vector effectiveDir = departDir;
            if (effectiveDir == null || effectiveDir.lengthSquared() <= 0.0001) {
                List<Vector> dirs = RailUtil.getRailDirections(cart.getLocation());
                if (!dirs.isEmpty()) {
                    effectiveDir = dirs.get(0);
                }
            }
            if (effectiveDir != null && effectiveDir.lengthSquared() > 0.0001) {
                double push = Math.max(savedMaxSpeed, 0.12);
                Vector moveDir = RailUtil.pickForwardDirection(cart.getLocation(), effectiveDir);
                if (moveDir == null || moveDir.lengthSquared() < 0.0001) {
                    moveDir = effectiveDir;
                }
                cart.setVelocity(moveDir.clone().normalize().multiply(push));
            }
            mustLeaveStop.put(cartId, stopId);
        }
    }

    private Minecart findCart(UUID cartId) {
        var entity = Bukkit.getEntity(cartId);
        return entity instanceof Minecart m ? m : null;
    }

    public void clearAll() {
        for (StationDwellGroup group : new ArrayList<>(cartToGroup.values())) {
            releaseGroup(group, false);
        }
        cartToGroup.clear();
        activeGroupsByStop.clear();
        mustLeaveStop.clear();
        visitStop.clear();
    }

    private static final class StationDwellGroup {
        final String stopId;
        final Stop stop;
        final boolean returnPlatform;
        final List<UUID> cartIds = new ArrayList<>();
        final Map<UUID, Float> savedMaxSpeeds = new HashMap<>();
        final Set<UUID> paidPassengers = ConcurrentHashMap.newKeySet();
        final Vector departDir;
        long departureTick;
        BukkitTask releaseTask;
        boolean active;

        StationDwellGroup(String stopId, Stop stop, boolean returnPlatform, Vector departDir, long departureTick) {
            this.stopId = stopId;
            this.stop = stop;
            this.returnPlatform = returnPlatform;
            this.departDir = departDir != null ? departDir.clone() : new Vector();
            this.departureTick = departureTick;
        }
    }
}
