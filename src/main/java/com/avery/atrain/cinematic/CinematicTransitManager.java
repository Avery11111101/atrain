package com.avery.atrain.cinematic;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.manager.CartSpawnManager;
import com.avery.atrain.model.Line;
import com.avery.atrain.model.Stop;
import com.avery.atrain.model.TravelDirection;
import com.avery.atrain.util.TextUtil;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 管理所有進行中的站點導引列車（支援多節編組） */
public final class CinematicTransitManager {

    private final AtrainPlugin plugin;
    private final Set<CinematicTransitTask> activeTasks = ConcurrentHashMap.newKeySet();
    private final Map<UUID, CinematicTransitTask> cartToTask = new ConcurrentHashMap<>();
    private final Map<String, Long> stationLastDepartureTick = new ConcurrentHashMap<>();
    private BukkitTask ticker;

    public CinematicTransitManager(AtrainPlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        stop();
        ticker = plugin.getServer().getScheduler().runTaskTimer(plugin, this::tickAll, 1L, 1L);
    }

    public void stop() {
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
    }

    public void clearAll() {
        for (CinematicTransitTask task : activeTasks) {
            task.cancel();
        }
        activeTasks.clear();
        cartToTask.clear();
        stationLastDepartureTick.clear();
    }

    public CinematicTransitTask getTaskByCart(UUID cartId) {
        return cartId == null ? null : cartToTask.get(cartId);
    }

    public boolean isManaged(UUID cartId) {
        return cartId != null && cartToTask.containsKey(cartId);
    }

    public boolean isManaged(RideableMinecart cart) {
        return cart != null && isManaged(cart.getUniqueId());
    }

    /** 尋找同站同方向、正處於停靠等待且尚未滿編的列車編組 */
    public CinematicTransitTask findAttachableTask(Stop stop, TravelDirection direction) {
        if (stop == null || !plugin.getConfigManager().isTrainConsistEnabled()) {
            return null;
        }
        TravelDirection dir = direction != null ? direction : TravelDirection.FORWARD;
        int maxCars = plugin.getConfigManager().getTrainConsistMaxCars();
        for (CinematicTransitTask task : activeTasks) {
            if (task.isCancelled() || !task.canAttach(maxCars)) continue;
            Stop taskStop = task.getCurrentStop();
            if (taskStop == null || !stop.getId().equals(taskStop.getId())) continue;
            if (task.getDirection() != dir) continue;
            if (!task.hasAnyPassenger()) continue;
            return task;
        }
        return null;
    }

    /** 玩家上車：若在已註冊站點且有所屬路線，啟動或連掛至導引編組；否則回傳 false */
    public boolean onBoard(RideableMinecart cart, Player player) {
        if (cart == null || player == null) return false;
        CartSpawnManager spawnManager = plugin.getCartSpawnManager();
        if (spawnManager != null) {
            spawnManager.clearPendingConsist(cart.getUniqueId());
        }
        CinematicTransitTask existingTask = cartToTask.get(cart.getUniqueId());
        if (existingTask != null) {
            if (!existingTask.isCancelled()) {
                if (existingTask.getPhase() == CinematicTransitTask.Phase.DWELLING) {
                    existingTask.markPassengerPaidAtCurrentStop(player.getUniqueId());
                }
                return true;
            }
            cartToTask.remove(cart.getUniqueId(), existingTask);
        }
        if (plugin.getRouteRecordingManager() != null
                && plugin.getRouteRecordingManager().isRecordingCart(cart.getUniqueId())) {
            return false;
        }

        CartSpawnManager.SpawnAttachHint hint = spawnManager != null
                ? spawnManager.peekAttachHint(cart.getUniqueId())
                : null;
        Stop stop = plugin.getStopManager().getStopAtRail(cart.getLocation());
        if (stop == null && hint != null) {
            stop = plugin.getStopManager().getStop(hint.stopId());
        }
        if (stop == null) {
            return false;
        }

        Location platformLoc = (hint != null && hint.platformLoc() != null)
                ? hint.platformLoc()
                : cart.getLocation();
        Line line = resolveLineForStop(stop, platformLoc);
        if (line == null) {
            TextUtil.send(player, plugin.getLanguageManager().get(player, "cinematic.no_line"));
            return false;
        }

        if (spawnManager != null) {
            spawnManager.consumeAttachHint(cart.getUniqueId());
        }

        TravelDirection direction = (hint != null && hint.direction() != null)
                ? hint.direction()
                : resolveTravelDirection(stop, platformLoc, line);
        if (line.getNextStopId(stop.getId(), direction) == null) {
            TextUtil.send(player, plugin.getLanguageManager().get(player, "ride.terminus"));
            plugin.getServer().getScheduler().runTask(plugin, () -> cart.removePassenger(player));
            return true;
        }

        if (plugin.getConfigManager().isTrainConsistEnabled()) {
            CinematicTransitTask existing = findAttachableTask(stop, direction);
            if (existing != null) {
                int minCoupleDwell = plugin.getConfigManager().getTrainConsistMinCoupleDwellTicks();
                if (existing.attachCar(cart, player, minCoupleDwell)) {
                    cartToTask.put(cart.getUniqueId(), existing);
                    return true;
                }
            }
        }

        CinematicTransitTask task = new CinematicTransitTask(plugin, cart, player, stop, line, direction);
        activeTasks.add(task);
        cartToTask.put(cart.getUniqueId(), task);
        int dwellTicks = calculateDwellTicks(stop, line.getId(), direction);
        task.beginDwell(dwellTicks);
        return true;
    }

    /** 判斷在指定站點與月台位置上車是否會被導引模式視為終點站移出礦車 */
    public boolean isTerminus(Stop stop, Location at) {
        if (stop == null) return false;
        Line line = resolveLineForStop(stop, at);
        if (line == null) return false;
        TravelDirection direction = resolveTravelDirection(stop, at, line);
        return line.getNextStopId(stop.getId(), direction) == null;
    }

    private Line resolveLineForStop(Stop stop, Location at) {
        Line line = plugin.getStopManager().resolveDisplayLine(stop, at);
        if (line == null && !stop.getLineIds().isEmpty()) {
            line = plugin.getLineManager().getLine(stop.getLineIds().get(0));
        }
        return line;
    }

    /** 乘客下車處理：若編組內仍有其他乘客則保留該節空車同步運行；整列無人則取消並回收全部車廂 */
    public void onPassengerExit(RideableMinecart cart) {
        if (cart == null) return;
        CinematicTransitTask task = cartToTask.get(cart.getUniqueId());
        if (task == null) return;
        if (task.hasAnyPassenger()) {
            return;
        }
        cancelTask(task);
        despawnTaskCars(task);
    }

    /** 計算發車所需停留 Ticks，確保同一站點/路線發車間隔至少 1 秒 (20 ticks) */
    public int calculateDwellTicks(Stop stop, String lineId, TravelDirection direction) {
        if (stop == null) return 80;
        long now = plugin.getServer().getCurrentTick();
        int baseDwell = stop.getDwellTimeTicks();
        long minDeparture = now + baseDwell;
        String key = stop.getId() + ":" + (lineId != null ? lineId : "default") + ":" + direction;
        long lastDep = stationLastDepartureTick.getOrDefault(key, 0L);
        long actualDeparture = Math.max(minDeparture, lastDep + 20L);
        stationLastDepartureTick.put(key, actualDeparture);
        return (int) Math.max(0, actualDeparture - now);
    }

    private void tickAll() {
        List<CinematicTransitTask> snapshot = new ArrayList<>(activeTasks);
        for (CinematicTransitTask task : snapshot) {
            if (task.isCancelled()) {
                removeTaskMappings(task);
                continue;
            }
            if (!task.hasAnyPassenger()) {
                cancelTask(task);
                despawnTaskCars(task);
                continue;
            }
            task.tick();
            if (task.isCancelled()) {
                removeTaskMappings(task);
                if (!task.hasAnyPassenger()) {
                    despawnTaskCars(task);
                }
            }
        }
    }

    public void cancelCart(UUID cartId) {
        if (cartId == null) return;
        CinematicTransitTask task = cartToTask.remove(cartId);
        if (task == null) return;

        task.removeCar(cartId);
        if (task.isCancelled() || task.getCarCount() == 0 || !task.hasAnyPassenger()) {
            cancelTask(task);
            despawnTaskCars(task);
        } else if (plugin.getCartSpawnManager() != null
                && plugin.getServer().getEntity(cartId) instanceof RideableMinecart rc
                && rc.isValid() && !rc.isDead()) {
            plugin.getCartSpawnManager().despawnWhenEmpty(rc);
        }
    }

    public void cancelTask(CinematicTransitTask task) {
        if (task == null) return;
        removeTaskMappings(task);
        task.cancel();
    }

    private void removeTaskMappings(CinematicTransitTask task) {
        activeTasks.remove(task);
        for (RideableMinecart c : task.getCars()) {
            if (c != null) {
                cartToTask.remove(c.getUniqueId(), task);
            }
        }
    }

    private void despawnTaskCars(CinematicTransitTask task) {
        if (plugin.getCartSpawnManager() == null) return;
        for (RideableMinecart c : task.getCars()) {
            plugin.getCartSpawnManager().despawnWhenEmpty(c);
        }
    }

    /** 依站點與月台位置推算行進方向（去程 / 回程） */
    public TravelDirection resolveTravelDirection(Stop stop, Location at) {
        if (stop == null || at == null) return TravelDirection.FORWARD;
        Line line = plugin.getStopManager().resolveDisplayLine(stop, at);
        if (line == null && !stop.getLineIds().isEmpty() && plugin.getLineManager() != null) {
            line = plugin.getLineManager().getLine(stop.getLineIds().get(0));
        }
        if (line == null) {
            return stop.isOnReturnPlatformOnly(at) ? TravelDirection.REVERSE : TravelDirection.FORWARD;
        }
        return resolveTravelDirection(stop, at, line);
    }

    /** 回程月台：同線反向；獨立回程路線則用該線去程軌跡 */
    public TravelDirection resolveTravelDirection(Stop stop, Location at, Line line) {
        if (stop == null || at == null || line == null) return TravelDirection.FORWARD;
        boolean onReturn = stop.isOnReturnPlatform(at);
        boolean onForward = stop.isOnForwardPlatform(at);
        if (!onReturn || onForward) return TravelDirection.FORWARD;
        String returnLineId = stop.getReturnLineId();
        if (returnLineId != null) {
            Line returnLine = plugin.getLineManager().getLine(returnLineId);
            if (returnLine != null && returnLine.getId().equals(line.getId())) {
                return TravelDirection.REVERSE;
            }
            return TravelDirection.FORWARD;
        }
        return TravelDirection.REVERSE;
    }
}
