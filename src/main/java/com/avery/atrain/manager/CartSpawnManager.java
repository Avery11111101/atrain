package com.avery.atrain.manager;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.cinematic.CinematicTransitTask;
import com.avery.atrain.economy.FareResult;
import com.avery.atrain.model.Line;
import com.avery.atrain.model.Stop;
import com.avery.atrain.model.TravelDirection;
import com.avery.atrain.util.RailPathSampler;
import com.avery.atrain.util.RailUtil;
import com.avery.atrain.util.StationUtil;
import com.avery.atrain.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.RideableMinecart;

import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 在站點生成原版可乘坐礦車，移動交由原版動力軌物理處理 */
public class CartSpawnManager {

    /** 紀錄由編組尾端連掛生車時的站點與方向提示，避免 off-gold 位置上車無法對應月台 */
    public record SpawnAttachHint(String stopId, TravelDirection direction, Location platformLoc) {}

    private static final double CART_OCCUPY_RADIUS = 0.7;
    private static final int CONSIST_RAIL_SEARCH_STEPS = 8;

    private final AtrainPlugin plugin;
    private final Map<UUID, Long> lastSpawnTick = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> despawnTaskIds = new ConcurrentHashMap<>();
    private final Map<UUID, SpawnAttachHint> pendingAttachHints = new ConcurrentHashMap<>();

    private final Set<UUID> pendingMounts = ConcurrentHashMap.newKeySet();
    private final Map<UUID, UUID> preAuthorizedRiderByCart = new ConcurrentHashMap<>();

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

        // 若啟用多節編組，優先檢查同站同向待發車編組並於尾端連掛位置生成
        if (cfg.isTrainConsistEnabled()) {
            TravelDirection dir = resolveSpawnDirection(stop, rail.getLocation());
            Location attachSpawnLoc = findConsistAttachLocation(player, rail, stop, dir);
            if (attachSpawnLoc != null) {
                RideableMinecart spawned = performSpawnAt(player, attachSpawnLoc, stop);
                if (spawned != null) {
                    pendingAttachHints.put(spawned.getUniqueId(),
                            new SpawnAttachHint(stop.getId(), dir, rail.getLocation()));
                }
                lastSpawnTick.put(player.getUniqueId(), now);
                return true;
            }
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

    public SpawnAttachHint peekAttachHint(UUID cartId) {
        return cartId == null ? null : pendingAttachHints.get(cartId);
    }

    public SpawnAttachHint consumeAttachHint(UUID cartId) {
        return cartId == null ? null : pendingAttachHints.remove(cartId);
    }

    private TravelDirection resolveSpawnDirection(Stop stop, Location railLoc) {
        if (plugin.getCinematicTransitManager() != null) {
            return plugin.getCinematicTransitManager().resolveTravelDirection(stop, railLoc);
        }
        return stop.isOnReturnPlatformOnly(railLoc) ? TravelDirection.REVERSE : TravelDirection.FORWARD;
    }

    /** 計算待發車編組尾端的安全連掛生車座標；無可連掛編組或超過 maxCars 時回傳 null */
    private Location findConsistAttachLocation(Player player, Block clickedRail, Stop stop, TravelDirection dir) {
        var cfg = plugin.getConfigManager();
        double carSpacing = cfg.getTrainConsistCarSpacing();
        int maxCars = cfg.getTrainConsistMaxCars();

        if (cfg.isCinematicTransitEnabled() && plugin.getCinematicTransitManager() != null) {
            CinematicTransitTask task = plugin.getCinematicTransitManager().findAttachableTask(stop, dir);
            if (task != null) {
                Location pathLoc = findCinematicAttachLocation(task, carSpacing);
                if (pathLoc != null) {
                    return pathLoc;
                }
                return findAttachLocationAlongRail(task.getCars(), clickedRail, player, carSpacing);
            }
        }

        if (cfg.isTrainControlEnabled() && plugin.getTrainController() != null) {
            List<RideableMinecart> group = plugin.getTrainController().findDwellingGroupAt(stop, dir, maxCars);
            if (!group.isEmpty()) {
                return findAttachLocationAlongRail(group, clickedRail, player, carSpacing);
            }
        }

        return null;
    }

    private Location findCinematicAttachLocation(CinematicTransitTask task, double carSpacing) {
        Stop current = task.getCurrentStop();
        Line taskLine = task.getLine();
        if (current == null || taskLine == null) return null;

        String nextStopId = taskLine.getNextStopId(current.getId(), task.getDirection());
        Stop nextStop = nextStopId != null ? plugin.getStopManager().getStop(nextStopId) : null;
        if (nextStop == null) return null;

        List<Location> path = RailPathSampler.betweenStops(
                current, nextStop, plugin.getRouteManager(), task.getDirection());
        if (path == null || path.size() < 2) return null;

        Location candidate = RailPathSampler.sampleAtDistance(path, -task.getCarCount() * carSpacing);
        if (!isSafeAttachLocation(candidate)) return null;
        return candidate.clone().add(0, 0.0625, 0);
    }

    /** 從尾車位置沿鐵軌反方向，或從點擊鐵軌往後依序尋找距離尾車 >= carSpacing 的可用鐵軌位置 */
    private Location findAttachLocationAlongRail(List<RideableMinecart> group, Block clickedRail,
                                                 Player player, double carSpacing) {
        if (group == null || group.isEmpty()) return null;
        RideableMinecart tailCart = group.get(group.size() - 1);
        if (tailCart == null || !tailCart.isValid() || tailCart.isDead()) return null;

        Location tailLoc = tailCart.getLocation();
        World world = tailLoc.getWorld();
        if (world == null) return null;

        double minDistSq = carSpacing * carSpacing;
        Vector backDir = resolveBackwardDirection(group, tailCart, tailLoc, clickedRail, player);

        // 先嘗試在尾車沿來車方向正好退 carSpacing 的位置（若位於安全鐵軌上可維持精確間距與物理連掛）
        Block tailRail = RailUtil.findRailBlock(tailLoc);
        if (backDir != null && tailRail != null) {
            Location exact = tailLoc.clone().add(backDir.clone().multiply(carSpacing));
            Block exactRail = RailUtil.findRailBlock(exact);
            if (exactRail != null) {
                exact.setY(exactRail.getY() + RailUtil.cartHeightOnRail(exactRail));
                if (exact.distanceSquared(tailLoc) >= minDistSq - 1e-4 && isSafeAttachLocation(exact)) {
                    return exact.clone().add(0, 0.0625, 0);
                }
            }
        }

        // 沿尾車所在鐵軌反方向逐格搜尋
        if (tailRail != null) {
            List<Vector> dirs = collectSearchDirections(tailRail, backDir, group.size() >= 2);
            Location found = walkAndFindAttachRail(tailRail, dirs, tailLoc, minDistSq);
            if (found != null) return found;
        }

        // 備援：從點擊鐵軌往後依序搜尋
        if (clickedRail != null && world.equals(clickedRail.getWorld())) {
            Location clickedPos = RailUtil.cartPositionOnRail(clickedRail);
            if (clickedPos != null && clickedPos.distanceSquared(tailLoc) >= minDistSq
                    && !isRailOccupiedByCart(clickedRail)) {
                return clickedPos.clone().add(0, 0.0625, 0);
            }
            List<Vector> dirs = collectSearchDirections(clickedRail, backDir, false);
            return walkAndFindAttachRail(clickedRail, dirs, tailLoc, minDistSq);
        }

        return null;
    }

    private Vector resolveBackwardDirection(List<RideableMinecart> group, RideableMinecart tailCart,
                                            Location tailLoc, Block clickedRail, Player player) {
        if (group.size() >= 2) {
            RideableMinecart prevCart = group.get(group.size() - 2);
            if (prevCart != null && prevCart.isValid() && prevCart.getWorld().equals(tailLoc.getWorld())) {
                Vector diff = tailLoc.toVector().subtract(prevCart.getLocation().toVector());
                diff.setY(0);
                if (diff.lengthSquared() > 0.0001) {
                    return diff.normalize();
                }
            }
        }
        if (clickedRail != null && clickedRail.getWorld().equals(tailLoc.getWorld())) {
            Vector toClicked = clickedRail.getLocation().add(0.5, 0, 0.5).toVector().subtract(tailLoc.toVector());
            toClicked.setY(0);
            if (toClicked.lengthSquared() > 0.01) {
                return toClicked.normalize();
            }
        }
        Player ref = player;
        for (Entity e : tailCart.getPassengers()) {
            if (e instanceof Player p) {
                ref = p;
                break;
            }
        }
        if (ref != null) {
            Vector facing = ref.getLocation().getDirection().clone();
            facing.setY(0);
            if (facing.lengthSquared() > 0.0001) {
                return facing.normalize().multiply(-1);
            }
        }
        return null;
    }

    private List<Vector> collectSearchDirections(Block startRail, Vector preferredDir, boolean strictPreferred) {
        List<Vector> dirs = new ArrayList<>();
        if (preferredDir != null && preferredDir.lengthSquared() > 0.0001) {
            Vector picked = RailUtil.pickForwardDirection(startRail.getLocation(), preferredDir);
            if (picked != null) dirs.add(picked);
        }
        if (!strictPreferred || dirs.isEmpty()) {
            for (Vector d : RailUtil.getRailDirections(startRail.getLocation())) {
                boolean dup = false;
                for (Vector existing : dirs) {
                    if (existing.distanceSquared(d) < 0.01) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) dirs.add(d);
            }
        }
        return dirs;
    }

    private Location walkAndFindAttachRail(Block startRail, List<Vector> dirs, Location tailLoc, double minDistSq) {
        for (Vector dir : dirs) {
            List<Block> path = RailUtil.walkRailPath(startRail, dir, CONSIST_RAIL_SEARCH_STEPS);
            for (Block candidateRail : path) {
                Location pos = RailUtil.cartPositionOnRail(candidateRail);
                if (pos == null || !pos.getWorld().equals(tailLoc.getWorld())) continue;
                if (pos.distanceSquared(tailLoc) < minDistSq) continue;
                if (!isRailOccupiedByCart(candidateRail) && hasSafeSpace(pos)) {
                    return pos.clone().add(0, 0.0625, 0);
                }
            }
        }
        return null;
    }

    private boolean isSafeAttachLocation(Location loc) {
        if (loc == null || loc.getWorld() == null) return false;
        World world = loc.getWorld();
        if (!world.isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) return false;
        if (isLocationOccupiedByCart(loc, CART_OCCUPY_RADIUS)) return false;
        return hasSafeSpace(loc);
    }

    private boolean hasSafeSpace(Location loc) {
        if (loc == null || loc.getWorld() == null) return false;
        Block body = loc.getBlock();
        if (body.getType().isSolid() && !RailUtil.isRailMaterial(body.getType())) return false;
        Block above = body.getRelative(BlockFace.UP);
        if (above.getType().isSolid() && !RailUtil.isRailMaterial(above.getType())) return false;
        return RailUtil.findNearestRailBlock(loc, 1) != null
                || body.getRelative(BlockFace.DOWN).getType().isSolid();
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
        return isLocationOccupiedByCart(centerLoc, CART_OCCUPY_RADIUS);
    }

    private boolean isLocationOccupiedByCart(Location centerLoc, double radius) {
        if (centerLoc == null || centerLoc.getWorld() == null) return false;
        for (var entity : centerLoc.getWorld().getNearbyEntities(centerLoc, radius, radius, radius)) {
            if (entity instanceof Minecart m && m.isValid() && !m.isDead()) {
                return true;
            }
        }
        return false;
    }

    private void performSpawn(Player player, Block rail, Stop stop) {
        Location spawnLoc = rail.getLocation().add(0.5, RailUtil.cartHeightOnRail(rail) + 0.0625, 0.5);
        performSpawnAt(player, spawnLoc, stop);
    }

    /** 於指定座標生成受管礦車並套用標準生命週期管理 */
    public RideableMinecart performSpawnAt(Player player, Location spawnLoc) {
        Stop stop = spawnLoc != null ? plugin.getStopManager().getStopAtRail(spawnLoc) : null;
        return performSpawnAt(player, spawnLoc, stop);
    }

    /** 於指定座標生成受管礦車並套用標準生命週期管理 */
    public RideableMinecart performSpawnAt(Player player, Location spawnLoc, Stop stop) {
        if (spawnLoc == null || spawnLoc.getWorld() == null) return null;
        World world = spawnLoc.getWorld();
        var cfg = plugin.getConfigManager();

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
        return cart;
    }

    private void mountNextTick(Player player, RideableMinecart cart) {
        pendingMounts.add(cart.getUniqueId());
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            pendingMounts.remove(cart.getUniqueId());
            if (!cart.isValid() || cart.isDead()) {
                cleanupCartTracking(cart.getUniqueId(), cart);
                return;
            }
            if (player.isInsideVehicle()) return;
            cart.addPassenger(player);
            cancelDespawn(cart.getUniqueId());
        });
    }

    /** 玩家下車後立即移除礦車（若已無其他乘客） */
    public void despawnWhenEmpty(RideableMinecart cart) {
        if (cart == null) return;
        cancelDespawn(cart.getUniqueId());
        if (cart.isDead()) {
            cleanupCartTracking(cart.getUniqueId(), cart);
            return;
        }
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!cart.isValid() || cart.isDead()) {
                cleanupCartTracking(cart.getUniqueId(), cart);
                return;
            }
            if (!cart.getPassengers().isEmpty()) return;
            cleanupCartTracking(cart.getUniqueId(), cart);
            cart.remove();
        });
    }

    /** 無乘客時延遲刪除礦車（預設 1 秒） */
    public void scheduleEmptyDespawn(Minecart cart) {
        if (cart == null) return;
        cancelDespawn(cart.getUniqueId());
        RideableMinecart rideable = cart instanceof RideableMinecart rc ? rc : null;
        if (cart.isDead()) {
            cleanupCartTracking(cart.getUniqueId(), rideable);
            return;
        }
        int delay = plugin.getConfigManager().getDespawnDelay();
        int taskId = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            despawnTaskIds.remove(cart.getUniqueId());
            if (!cart.isValid() || cart.isDead()) {
                cleanupCartTracking(cart.getUniqueId(), rideable);
                return;
            }
            if (!cart.getPassengers().isEmpty()) return;
            if (!isManagedStationCart(cart)) return;
            cleanupCartTracking(cart.getUniqueId(), rideable);
            cart.remove();
        }, delay).getTaskId();
        despawnTaskIds.put(cart.getUniqueId(), taskId);
    }

    public void cleanupCartTracking(UUID cartId, RideableMinecart cart) {
        if (cartId != null) {
            preAuthorizedRiderByCart.remove(cartId);
            pendingAttachHints.remove(cartId);
        }
        if (cart != null) {
            plugin.activeManagedCarts.remove(cart);
        }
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
