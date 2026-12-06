package com.avery.atrain.manager;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.economy.FareResult;
import com.avery.atrain.model.Stop;
import com.avery.atrain.util.RailUtil;
import com.avery.atrain.util.StationUtil;
import com.avery.atrain.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.RideableMinecart;

import org.bukkit.util.Vector;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 在站點生成原版可乘坐礦車，移動交由原版動力軌物理處理 */
public class CartSpawnManager {

    private final AtrainPlugin plugin;
    private final Map<UUID, Long> lastSpawnTick = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> despawnTaskIds = new ConcurrentHashMap<>();

    private final Set<UUID> pendingMounts = ConcurrentHashMap.newKeySet();
    private final Map<UUID, UUID> preAuthorizedRiderByCart = new ConcurrentHashMap<>();

    private record SpawnRequest(Player player, Block clickedRail) {}
    private final Map<String, java.util.Queue<SpawnRequest>> spawnQueues = new ConcurrentHashMap<>();
    private final Map<String, Long> lastOccupiedTick = new ConcurrentHashMap<>(); // 紀錄最後一次被佔用的 Tick

    public CartSpawnManager(AtrainPlugin plugin) {
        this.plugin = plugin;
    }

    public boolean trySpawn(Player player, Block clicked) {
        if (plugin.getRouteRecordingManager() != null
                && plugin.getRouteRecordingManager().isRecording(player)) {
            return plugin.getRouteRecordingManager().spawnRecordingCart(player, clicked);
        }

        var lang = plugin.getLanguageManager();
        var cfg = plugin.getConfigManager();

        if (!cfg.isCartSpawnEnabled()) {
            TextUtil.send(player, lang.get(player, "cart.spawn_disabled"));
            return false;
        }
        if (!player.hasPermission("atrain.cart.spawn")) {
            TextUtil.send(player, lang.get(player, "error.no_permission"));
            return false;
        }

        Block rail = StationUtil.resolveRailBlock(clicked);
        if (rail == null) {
            TextUtil.send(player, lang.get(player, "cart.no_rail"));
            return false;
        }

        Stop stop = plugin.getStopManager().getStopAtRail(rail.getLocation());
        if (stop == null) {
            TextUtil.send(player, lang.get(player, "cart.need_station"));
            return false;
        }

        var fareService = plugin.getFareService();
        if (fareService != null && !fareService.canBoard(player, stop)) {
            TextUtil.send(player, "<red>此為私人車站，您沒有搭乘權限。");
            return false;
        }

        long now = plugin.getServer().getCurrentTick();
        long last = lastSpawnTick.getOrDefault(player.getUniqueId(), 0L);
        if (now - last < cfg.getCartSpawnCooldownTicks()) {
            TextUtil.send(player, lang.get(player, "cart.cooldown"));
            return false;
        }

        World world = rail.getWorld();
        if (world == null) {
            TextUtil.send(player, lang.get(player, "error.world_not_loaded"));
            return false;
        }

        if (!verifyAndChargeBoarding(player, stop, clicked.getLocation())) {
            return false;
        }

        // 搜尋可用、未被佔用之鐵軌格，防止礦車重疊
        Block spawnRail = findAvailableRailBlock(rail, stop);

        performSpawn(player, spawnRail, stop);
        lastSpawnTick.put(player.getUniqueId(), now);
        return true;
    }

    /**
     * 執行車站搭乘權限與票價扣款驗證，並發送扣款／站主收款通知。
     */
    public boolean verifyAndChargeBoarding(Player player, Stop stop, Location at) {
        if (player == null || stop == null) {
            return false;
        }
        var fareService = plugin.getFareService();
        if (fareService == null) {
            return true;
        }
        if (!fareService.canBoard(player, stop)) {
            TextUtil.send(player, "<red>此為私人車站，您沒有搭乘權限。");
            return false;
        }
        Stop nextStop = resolveNextStopForBoarding(stop, at);
        // 平滑導引模式下，終點站上車後會被立即移出礦車，避免 FLAT 票價預先誤扣
        if (nextStop == null
                && plugin.getConfigManager() != null
                && plugin.getConfigManager().isCinematicTransitEnabled()
                && plugin.getCinematicTransitManager() != null
                && plugin.getCinematicTransitManager().isTerminus(stop, at)) {
            return true;
        }
        FareResult fareResult = fareService.tryChargeBoarding(player, stop, nextStop);
        if (!fareResult.allowed()) {
            if (FareResult.REASON_PRIVATE_DENIED.equals(fareResult.reasonCode())) {
                TextUtil.send(player, "<red>此為私人車站，您沒有搭乘權限。");
            } else {
                TextUtil.send(player, "<red>餘額不足！本次搭乘需支付 <gold>"
                        + TextUtil.escapePlain(fareResult.formattedAmount()) + "<red>。");
            }
            return false;
        }
        if (fareResult.charged()) {
            TextUtil.send(player, "<green>已支付車資 <gold>"
                    + TextUtil.escapePlain(fareResult.formattedAmount()) + "<green>。");
            if (plugin.getConfigManager().isEconomyPayStationOwner()
                    && stop.getOwnerUuid() != null
                    && !stop.isOwnedBy(player.getUniqueId())) {
                Player owner = Bukkit.getPlayer(stop.getOwnerUuid());
                if (owner != null && owner.isOnline()) {
                    TextUtil.send(owner, "<green>玩家 <white>" + TextUtil.escapePlain(player.getName())
                            + " <green>搭乘了您的車站 <gold>" + TextUtil.escapePlain(stop.getDisplayName())
                            + "<green>，您獲得車資 <gold>" + TextUtil.escapePlain(fareResult.formattedAmount()) + "<green>。");
                }
            }
        }
        return true;
    }

    /**
     * 消費一次由生車流程核發的預先驗票資格（僅限同一玩家與同一礦車）。
     */
    public boolean consumePreAuthorizedRider(UUID cartId, UUID playerId) {
        if (cartId == null || playerId == null) {
            return false;
        }
        return preAuthorizedRiderByCart.remove(cartId, playerId);
    }

    private Stop resolveNextStopForBoarding(Stop origin, Location at) {
        StopManager stopMgr = plugin.getStopManager();
        Stop next = stopMgr.resolveNextStop(origin, at);
        if (next != null) {
            return next;
        }
        String nextName = stopMgr.resolveDisplayNext(origin, at);
        if (nextName == null || nextName.isBlank()) {
            return null;
        }
        Stop byId = stopMgr.getStop(nextName);
        if (byId != null) {
            return byId;
        }
        for (Stop candidate : stopMgr.getAllStops()) {
            if (nextName.equals(candidate.getDisplayName())) {
                return candidate;
            }
        }
        return null;
    }

    /** 搜尋未被礦車佔用的鐵軌格，避免重疊 */
    public Block findAvailableRailBlock(Block clickedRail, Stop stop) {
        if (!isRailOccupiedByCart(clickedRail)) {
            return clickedRail;
        }

        World world = clickedRail.getWorld();
        if (stop != null) {
            Set<Location> goldLocs = stop.getGoldLocations(world);
            for (Location gLoc : goldLocs) {
                Block r = RailUtil.findRailBlock(gLoc.clone().add(0, 1, 0));
                if (r == null) {
                    r = RailUtil.findRailBlock(gLoc);
                }
                if (r != null && !isRailOccupiedByCart(r)) {
                    return r;
                }
            }
        }

        List<Vector> dirs = RailUtil.getRailDirections(clickedRail.getLocation());
        if (!dirs.isEmpty()) {
            for (Vector dir : dirs) {
                List<Block> path = RailUtil.walkRailPath(clickedRail, dir, 5);
                for (Block p : path) {
                    if (!isRailOccupiedByCart(p)) {
                        return p;
                    }
                }
                List<Block> pathRev = RailUtil.walkRailPath(clickedRail, dir.clone().multiply(-1), 5);
                for (Block p : pathRev) {
                    if (!isRailOccupiedByCart(p)) {
                        return p;
                    }
                }
            }
        }

        return clickedRail;
    }

    private boolean isRailOccupiedByCart(Block rail) {
        if (rail == null || rail.getWorld() == null) return false;
        Location centerLoc = RailUtil.cartPositionOnRail(rail);
        if (centerLoc == null) centerLoc = rail.getLocation().add(0.5, 0.5, 0.5);
        for (var entity : rail.getWorld().getNearbyEntities(centerLoc, 0.7, 0.7, 0.7)) {
            if (entity instanceof Minecart m && m.isValid() && !m.isDead()) {
                return true;
            }
        }
        return false;
    }

    private void performSpawn(Player player, Block rail, Stop stop) {
        World world = rail.getWorld();
        var cfg = plugin.getConfigManager();
        Location spawnLoc = rail.getLocation().add(0.5, RailUtil.cartHeightOnRail(rail) + 0.0625, 0.5);

        RideableMinecart cart = world.spawn(spawnLoc, RideableMinecart.class, entity -> {
            entity.setMaxSpeed((float) cfg.getCartSpeed());
            plugin.markAsManagedCart(entity);
        });
        preAuthorizedRiderByCart.put(cart.getUniqueId(), player.getUniqueId());

        scheduleEmptyDespawn(cart);
        if (stop != null) {
            TextUtil.send(player, plugin.getLanguageManager().get(player, "cart.spawned", Map.of(
                    "stop", TextUtil.escapePlain(stop.getDisplayName()))));
        }

        if (!RailUtil.isPoweredRail(spawnLoc)) {
            TextUtil.send(player, plugin.getLanguageManager().get(player, "cart.need_power"));
        }

        if (cfg.isCartSpawnAutoMount()) {
            mountNextTick(player, cart);
        }
    }

    private void mountNextTick(Player player, RideableMinecart cart) {
        pendingMounts.add(cart.getUniqueId());
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            pendingMounts.remove(cart.getUniqueId());
            if (!cart.isValid() || cart.isDead()) {
                preAuthorizedRiderByCart.remove(cart.getUniqueId());
                return;
            }
            if (player.isInsideVehicle()) return;
            cart.addPassenger(player);
            cancelDespawn(cart.getUniqueId());
        });
    }

    /** 玩家下車後立即移除礦車（若已無其他乘客） */
    public void despawnWhenEmpty(RideableMinecart cart) {
        if (cart == null || cart.isDead()) return;
        cancelDespawn(cart.getUniqueId());
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!cart.isValid() || cart.isDead()) {
                preAuthorizedRiderByCart.remove(cart.getUniqueId());
                return;
            }
            if (!cart.getPassengers().isEmpty()) return;
            preAuthorizedRiderByCart.remove(cart.getUniqueId());
            cart.remove();
        });
    }

    /** 無乘客時延遲刪除礦車（預設 1 秒） */
    public void scheduleEmptyDespawn(Minecart cart) {
        if (cart == null || cart.isDead()) return;
        cancelDespawn(cart.getUniqueId());
        int delay = plugin.getConfigManager().getDespawnDelay();
        int taskId = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            despawnTaskIds.remove(cart.getUniqueId());
            if (!cart.isValid() || cart.isDead()) {
                preAuthorizedRiderByCart.remove(cart.getUniqueId());
                return;
            }
            if (!cart.getPassengers().isEmpty()) return;
            if (!isManagedStationCart(cart)) return;
            preAuthorizedRiderByCart.remove(cart.getUniqueId());
            cart.remove();
        }, delay).getTaskId();
        despawnTaskIds.put(cart.getUniqueId(), taskId);
    }

    public void cancelDespawn(UUID cartId) {
        if (cartId == null) return;
        Integer taskId = despawnTaskIds.remove(cartId);
        if (taskId != null) Bukkit.getScheduler().cancelTask(taskId);
    }

    public boolean isManagedStationCart(Minecart cart) {
        if (cart == null) return false;
        return plugin.getStopManager().getStopAtRail(cart.getLocation()) != null;
    }

    public void clearCooldown(Player player) {
        if (player != null) lastSpawnTick.remove(player.getUniqueId());
    }
}
