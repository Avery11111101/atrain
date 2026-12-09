package com.avery.atrain.cinematic;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.model.Line;
import com.avery.atrain.model.Stop;
import com.avery.atrain.model.TravelDirection;
import com.avery.atrain.util.RailPathSampler;
import com.avery.atrain.util.TextUtil;
import io.papermc.paper.entity.TeleportFlag;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Minecart;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 站點間定時導引：不依賴鐵軌物理，沿取樣路徑平滑移動並精準停靠下一站金磚（支援多節編組同步控制）。
 */
public final class CinematicTransitTask {

    public enum Phase { DWELLING, MOVING }

    private static final class CarEntry {
        final RideableMinecart cart;
        Location lastPos;
        Location dwellPos;
        final boolean gravityWasEnabled;
        final boolean slowWhenEmptyWasEnabled;
        final boolean silentWasEnabled;
        final Vector derailedVelocityMod;
        final Vector flyingVelocityMod;

        CarEntry(RideableMinecart cart) {
            this.cart = cart;
            this.gravityWasEnabled = cart != null && cart.hasGravity();
            this.slowWhenEmptyWasEnabled = cart == null || cart.isSlowWhenEmpty();
            this.silentWasEnabled = cart != null && cart.isSilent();
            this.derailedVelocityMod = cart != null ? cart.getDerailedVelocityMod().clone() : new Vector(0.5, 0.5, 0.5);
            this.flyingVelocityMod = cart != null ? cart.getFlyingVelocityMod().clone() : new Vector(0.95, 0.95, 0.95);
        }
    }

    private final AtrainPlugin plugin;
    private final List<CarEntry> cars = new ArrayList<>();
    private final String lineId;
    private final TravelDirection direction;
    private Stop currentStop;
    private String targetStopId;
    private Phase phase = Phase.DWELLING;
    private List<Location> path = List.of();
    private List<Location> arrivalBasePath = List.of();
    private boolean arrivalPlatformNeedsRefine;
    private double totalLength;
    private double arrivalCenterDist;
    private double arrivalTargetHeadDist;
    private List<Location> prevPath = List.of();
    private double prevTotalLength;
    private int moveTicks;
    private int moveElapsed;
    private String targetStopName = "";
    private int lastCountdownSec = -1;
    private int lastDwellCountdownSec = -1;
    private int lastDwellCarCount = -1;
    private BukkitTask pendingDepartureTask;
    private long scheduledDepartureTick;
    private boolean cancelled = false;
    private final Set<UUID> paidPassengersAtCurrentStop = ConcurrentHashMap.newKeySet();

    public CinematicTransitTask(AtrainPlugin plugin, RideableMinecart cart, Player passenger,
                                Stop atStop, Line line, TravelDirection direction) {
        this.plugin = plugin;
        this.lineId = line.getId();
        this.direction = direction != null ? direction : TravelDirection.FORWARD;
        this.currentStop = atStop;
        this.targetStopId = line.getNextStopId(atStop.getId(), this.direction);
        if (cart != null) {
            this.cars.add(new CarEntry(cart));
        }
        if (passenger != null) {
            this.paidPassengersAtCurrentStop.add(passenger.getUniqueId());
        }
    }

    public void markPassengerPaidAtCurrentStop(UUID playerId) {
        if (playerId != null) {
            paidPassengersAtCurrentStop.add(playerId);
        }
    }

    public Set<UUID> getPaidPassengersAtCurrentStop() {
        return Collections.unmodifiableSet(paidPassengersAtCurrentStop);
    }

    public UUID getCartId() {
        RideableMinecart head = getHeadCart();
        return head != null ? head.getUniqueId() : null;
    }

    public List<RideableMinecart> getCars() {
        List<RideableMinecart> out = new ArrayList<>(cars.size());
        for (CarEntry entry : cars) {
            if (entry.cart != null) {
                out.add(entry.cart);
            }
        }
        return Collections.unmodifiableList(out);
    }

    public RideableMinecart getHeadCart() {
        return cars.isEmpty() ? null : cars.get(0).cart;
    }

    public int getCarCount() {
        return cars.size();
    }

    public boolean containsCart(UUID cartId) {
        if (cartId == null) return false;
        for (CarEntry entry : cars) {
            if (entry.cart != null && cartId.equals(entry.cart.getUniqueId())) {
                return true;
            }
        }
        return false;
    }

    public boolean hasAnyPassenger() {
        for (CarEntry entry : cars) {
            RideableMinecart c = entry.cart;
            if (c == null || !c.isValid() || c.isDead()) continue;
            for (Entity e : c.getPassengers()) {
                if (e instanceof Player p && p.isOnline()) {
                    return true;
                }
            }
        }
        return false;
    }

    /** @deprecated 請改用 {@link #hasAnyPassenger()} */
    @Deprecated
    public boolean isPassengerRiding() {
        return hasAnyPassenger();
    }

    public Phase getPhase() { return phase; }
    public Stop getCurrentStop() { return currentStop; }
    public TravelDirection getDirection() { return direction; }
    public Line getLine() {
        return plugin.getLineManager() != null ? plugin.getLineManager().getLine(lineId) : null;
    }
    public boolean isCancelled() { return cancelled; }

    public boolean canAttach(int maxCars) {
        return !cancelled && phase == Phase.DWELLING && cars.size() < maxCars;
    }

    /** 移除單節已毀或離線的車廂；僅在無剩餘車廂或全列無人時取消整列任務 */
    public boolean removeCar(UUID cartId) {
        if (cartId == null) return false;
        CarEntry removed = null;
        var it = cars.iterator();
        while (it.hasNext()) {
            CarEntry entry = it.next();
            if (entry.cart != null && cartId.equals(entry.cart.getUniqueId())) {
                removed = entry;
                it.remove();
                break;
            }
        }
        if (removed == null) return false;

        if (removed.cart != null && removed.cart.isValid()) {
            for (Entity e : removed.cart.getPassengers()) {
                if (e instanceof Player p) {
                    p.stopSound(Sound.ENTITY_MINECART_RIDING, SoundCategory.NEUTRAL);
                }
            }
        }
        restoreCartPhysics(removed);
        if (cars.isEmpty() || !hasAnyPassenger()) {
            cancel();
        }
        return true;
    }

    /** 將新車掛到尾端並凍結；若距離發車剩餘時間不足則延長發車排程 */
    public boolean attachCar(RideableMinecart cart, Player passenger, int minCoupleDwellTicks) {
        if (cancelled || cart == null || phase != Phase.DWELLING || containsCart(cart.getUniqueId())) {
            return false;
        }
        CarEntry entry = new CarEntry(cart);
        cars.add(entry);
        freezeCart(entry);
        entry.dwellPos = cart.getLocation();
        if (passenger != null) {
            paidPassengersAtCurrentStop.add(passenger.getUniqueId());
        }
        recenterDwellingCars();

        long now = plugin.getServer().getCurrentTick();
        long remaining = scheduledDepartureTick - now;
        int minDwell = Math.max(0, minCoupleDwellTicks);
        if (minDwell > 0 && remaining < minDwell) {
            scheduledDepartureTick = now + minDwell;
            scheduleDeparture(minDwell);
            remaining = minDwell;
        }

        int displaySec = Math.max(1, (int) Math.ceil(Math.max(1L, remaining) / 20.0));
        if (passenger != null && currentStop != null) {
            TextUtil.send(passenger, plugin.getLanguageManager().get(passenger, "cinematic.dwelling", Map.of(
                    "stop", currentStop.getDisplayName(),
                    "sec", String.valueOf(displaySec))));
        }
        lastDwellCountdownSec = displaySec;
        lastDwellCarCount = getCarCount();
        sendDwellActionBar(displaySec);
        return true;
    }

    /** 進站後開始停留倒數 */
    public void beginDwell() {
        int dwell = plugin.getCinematicTransitManager() != null
                ? plugin.getCinematicTransitManager().calculateDwellTicks(currentStop, lineId, direction)
                : (currentStop != null ? currentStop.getDwellTimeTicks() : 80);
        beginDwell(dwell);
    }

    public void beginDwell(int dwellTicks) {
        if (cancelled) return;
        phase = Phase.DWELLING;
        freezeAll();
        recenterDwellingCars();

        int effectiveDwell = Math.max(0, dwellTicks);
        long now = plugin.getServer().getCurrentTick();
        scheduledDepartureTick = now + effectiveDwell;
        lastDwellCountdownSec = -1;
        lastDwellCarCount = -1;

        int displaySec = Math.max(1, (int) Math.ceil(effectiveDwell / 20.0));
        if (currentStop != null) {
            notifyAllPassengers("cinematic.dwelling", Map.of(
                    "stop", currentStop.getDisplayName(),
                    "sec", String.valueOf(displaySec)));
            lastDwellCountdownSec = displaySec;
            lastDwellCarCount = getCarCount();
            sendDwellActionBar(displaySec);
        }
        scheduleDeparture(effectiveDwell);
    }

    private void scheduleDeparture(int ticks) {
        if (pendingDepartureTask != null) {
            pendingDepartureTask.cancel();
            pendingDepartureTask = null;
        }
        if (ticks <= 0) {
            pendingDepartureTask = plugin.getServer().getScheduler().runTask(plugin, () -> {
                pendingDepartureTask = null;
                beginMove();
            });
            return;
        }
        pendingDepartureTask = plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            pendingDepartureTask = null;
            beginMove();
        }, ticks);
    }

    void beginMove() {
        if (cancelled) return;
        if (!hasAnyPassenger()) {
            cancelAndDespawnCars();
            return;
        }
        if (targetStopId == null) {
            notifyAllPassengers("ride.terminus", Map.of());
            cancel();
            return;
        }
        Stop target = plugin.getStopManager().getStop(targetStopId);
        Line line = plugin.getLineManager().getLine(lineId);
        if (target == null || line == null || currentStop == null) {
            cancel();
            return;
        }

        if (path != null && path.size() >= 2) {
            prevPath = path;
            prevTotalLength = totalLength;
        }
        double carSpacing = plugin.getConfigManager().getTrainConsistCarSpacing();
        int maxCars = Math.max(1, plugin.getConfigManager().getTrainConsistMaxCars());
        double extraBuffer = Math.max(8.0, maxCars * carSpacing);

        path = RailPathSampler.betweenStops(currentStop, target, plugin.getRouteManager(), direction);
        if (path == null || path.size() < 2) {
            arrivalBasePath = List.of();
            arrivalPlatformNeedsRefine = false;
            Location fromLoc = currentStop.getRailLocation(direction);
            Location toLoc = target.getRailLocation(direction);
            if (fromLoc == null || toLoc == null) {
                if (plugin.getLogger() != null) {
                    plugin.getLogger().warning("CinematicTransitTask 無法發車：站點軌道座標無效 ("
                            + currentStop.getId() + " -> " + target.getId() + ")");
                }
                for (Player p : getOnlinePassengers()) {
                    TextUtil.send(p, "<red>無法發車：起點或終點站軌道座標無效，請聯繫管理員。");
                }
                cancel();
                return;
            }
            path = List.of(fromLoc, toLoc);
            totalLength = RailPathSampler.totalLength(path);
            arrivalCenterDist = totalLength;
        } else {
            RideableMinecart headCart = getHeadCart();
            if (headCart != null && headCart.isValid() && !headCart.isDead()) {
                path = RailPathSampler.alignPathStart(path, headCart.getLocation(), currentStop);
            }
            arrivalBasePath = path;
            Location endPoint = arrivalBasePath.get(arrivalBasePath.size() - 1);
            arrivalPlatformNeedsRefine = !RailPathSampler.isLocationChunkLoaded(endPoint);
            RailPathSampler.PlatformStopTarget stopTarget = RailPathSampler.buildArrivalPlatformPath(
                    arrivalBasePath, target, direction, extraBuffer);
            path = stopTarget.path();
            totalLength = stopTarget.totalLength();
            arrivalCenterDist = stopTarget.centerDistance();
        }
        arrivalTargetHeadDist = computeCenteredHeadDistance(
                arrivalCenterDist, getValidCarCount(), carSpacing, totalLength);

        verifyContinuingPassengers(target);
        if (!hasAnyPassenger()) {
            cancelAndDespawnCars();
            return;
        }
        recordPassengersLastStop(currentStop);

        int defaultSec = plugin.getConfigManager().getDefaultSegmentSeconds();
        int seconds = resolveSegmentTravelSeconds(currentStop, target, lineId, direction, defaultSec);
        moveTicks = Math.max(20, seconds * 20);
        moveElapsed = 0;
        targetStopName = target.getDisplayName();
        lastCountdownSec = -1;
        lastDwellCountdownSec = -1;
        lastDwellCarCount = -1;
        phase = Phase.MOVING;

        for (CarEntry entry : cars) {
            RideableMinecart c = entry.cart;
            if (c == null || !c.isValid() || c.isDead()) continue;
            entry.dwellPos = null;
            configureGuidedPhysics(c, 0);
            entry.lastPos = c.getLocation();
        }

        notifyAllPassengers("cinematic.departing", Map.of(
                "from", currentStop.getDisplayName(),
                "to", target.getDisplayName(),
                "sec", String.valueOf(seconds)));
    }

    /** 每 tick 推進（由 Manager 呼叫） */
    public void tick() {
        if (cancelled) return;
        if (!hasAnyPassenger()) {
            cancel();
            return;
        }
        if (phase == Phase.DWELLING) {
            pinDwellingCarts();
            updateDwellCountdown();
            return;
        }
        if (phase != Phase.MOVING) return;

        moveElapsed++;
        if (arrivalPlatformNeedsRefine
                && (moveElapsed == 1 || moveElapsed % 10 == 0 || moveElapsed >= moveTicks - 5)) {
            refineArrivalPlatformTargetIfReady();
        }
        double progress = Math.min(1.0, moveElapsed / (double) moveTicks);
        double headDist = arrivalTargetHeadDist * RailPathSampler.smoothTransit(progress);
        double carSpacing = plugin.getConfigManager().getTrainConsistCarSpacing();
        for (int i = 0; i < cars.size(); i++) {
            CarEntry entry = cars.get(i);
            RideableMinecart c = entry.cart;
            if (c == null || !c.isValid() || c.isDead()) continue;

            double carDist = headDist - i * carSpacing;
            Location target = sampleCarLocation(carDist);
            if (target != null) {
                Location curPos = c.getLocation();

                // 每 tick 僅以 RETAIN_PASSENGERS 精準導引至目標軌道座標，保留原車朝向避免乘客視角旋轉，
                // 並將原版物理速度歸零，避免伺服器原版礦車物理於 tick 內二次位移造成多人編組前後回彈
                Location tpLoc = target.clone();
                tpLoc.setYaw(curPos.getYaw());
                tpLoc.setPitch(curPos.getPitch());
                teleportRetainingPassengers(c, tpLoc);

                c.setMaxSpeed(0);
                c.setVelocity(new Vector(0, 0, 0));
                entry.lastPos = target;
            }
        }

        playMovingSound();
        updateArrivalCountdown();

        if (moveElapsed >= moveTicks) {
            arrive();
        }
    }

    private Location sampleCarLocation(double carDist) {
        if (carDist < 0.0 && prevPath != null && prevPath.size() >= 2) {
            double prevDist = prevTotalLength + carDist;
            if (prevDist >= 0.0) {
                return RailPathSampler.sampleAtDistance(prevPath, prevDist);
            }
        }
        return RailPathSampler.sampleAtDistance(path, carDist);
    }

    @SuppressWarnings({"deprecation", "removal"})
    private static void teleportRetainingPassengers(RideableMinecart cart, Location loc) {
        if (cart == null || loc == null) return;
        try {
            cart.teleport(loc, TeleportFlag.EntityState.RETAIN_PASSENGERS);
        } catch (LinkageError ignored) {
            cart.teleport(loc);
        }
    }

    private void playMovingSound() {
        if (!plugin.getConfigManager().isCinematicSoundEnabled()) return;
        int interval = plugin.getConfigManager().getCinematicSoundIntervalTicks();
        if ((moveElapsed - 1) % interval != 0) return;
        float volume = plugin.getConfigManager().getCinematicSoundVolume();
        if (volume <= 0f) return;
        for (Player p : getOnlinePassengers()) {
            if (p.isInsideVehicle()) {
                p.playSound(p, Sound.ENTITY_MINECART_RIDING, SoundCategory.NEUTRAL, volume, 1.0f);
            }
        }
    }

    private void stopMovingSound() {
        if (!plugin.getConfigManager().isCinematicSoundEnabled()) return;
        for (Player p : getOnlinePassengers()) {
            p.stopSound(Sound.ENTITY_MINECART_RIDING, SoundCategory.NEUTRAL);
        }
    }

    private void updateDwellCountdown() {
        if (!plugin.getConfigManager().isCinematicCountdownEnabled()) return;
        if (currentStop == null) return;
        long remainingTicks = Math.max(0L, scheduledDepartureTick - plugin.getServer().getCurrentTick());
        int remainingSec = Math.max(1, (int) Math.ceil(remainingTicks / 20.0));
        int carCount = getCarCount();
        if (remainingSec == lastDwellCountdownSec && carCount == lastDwellCarCount) return;
        lastDwellCountdownSec = remainingSec;
        lastDwellCarCount = carCount;
        sendDwellActionBar(remainingSec);
    }

    private void sendDwellActionBar(int remainingSec) {
        if (!plugin.getConfigManager().isCinematicCountdownEnabled()) return;
        if (currentStop == null) return;
        String suffix = getCarCount() > 1 ? " §8(§b" + getCarCount() + "節§8)" : "";
        String stopName = TextUtil.escapePlain(currentStop.getDisplayName());
        for (Player p : getOnlinePassengers()) {
            String msg = plugin.getLanguageManager().get(p, "cinematic.dwelling", Map.of(
                    "stop", stopName,
                    "sec", String.valueOf(remainingSec)));
            p.sendActionBar(TextUtil.component(msg + suffix));
        }
    }

    private void updateArrivalCountdown() {
        if (!plugin.getConfigManager().isCinematicCountdownEnabled()) return;
        int remainingTicks = Math.max(0, moveTicks - moveElapsed);
        int remainingSec = Math.max(1, (int) Math.ceil(remainingTicks / 20.0));
        if (remainingSec == lastCountdownSec && (moveElapsed - 1) % 20 != 0) return;
        lastCountdownSec = remainingSec;
        String stopName = TextUtil.escapePlain(targetStopName);
        for (Player p : getOnlinePassengers()) {
            String msg = plugin.getLanguageManager().get(p, "cinematic.countdown", Map.of(
                    "stop", stopName,
                    "sec", String.valueOf(remainingSec)));
            p.sendActionBar(TextUtil.component(msg));
        }
    }

    private void clearCountdown() {
        if (lastCountdownSec >= 0 || lastDwellCountdownSec >= 0) {
            for (Player p : getOnlinePassengers()) {
                p.sendActionBar(Component.empty());
            }
        }
        lastCountdownSec = -1;
        lastDwellCountdownSec = -1;
        lastDwellCarCount = -1;
    }

    void arrive() {
        stopMovingSound();
        clearCountdown();
        Stop target = plugin.getStopManager().getStop(targetStopId);
        if (target == null) {
            cancel();
            return;
        }
        if (arrivalPlatformNeedsRefine) {
            refineArrivalPlatformTargetIfReady();
        }
        Location fallbackEnd = null;
        double carSpacing = plugin.getConfigManager().getTrainConsistCarSpacing();
        List<CarEntry> validEntries = new ArrayList<>();
        for (CarEntry entry : cars) {
            RideableMinecart c = entry.cart;
            if (c != null && c.isValid() && !c.isDead()) {
                validEntries.add(entry);
            }
        }
        double headStopDist = computeCenteredHeadDistance(
                arrivalCenterDist, validEntries.size(), carSpacing, totalLength);
        for (int i = 0; i < validEntries.size(); i++) {
            CarEntry entry = validEntries.get(i);
            RideableMinecart c = entry.cart;
            Location stopLoc = sampleCarLocation(headStopDist - i * carSpacing);
            if (stopLoc == null) {
                if (fallbackEnd == null) {
                    fallbackEnd = target.getPlatformCenterRailLocation(direction);
                    if (fallbackEnd == null) fallbackEnd = target.getRailLocation(direction);
                }
                stopLoc = fallbackEnd;
            }
            if (stopLoc != null) {
                Location cur = c.getLocation();
                Location tpLoc = stopLoc.clone();
                tpLoc.setYaw(cur.getYaw());
                tpLoc.setPitch(cur.getPitch());
                teleportRetainingPassengers(c, tpLoc);
                entry.dwellPos = tpLoc;
            }
        }
        freezeAll();
        currentStop = target;
        paidPassengersAtCurrentStop.clear();
        recordPassengersLastStop(target);
        notifyAllPassengers("cinematic.arrived", Map.of("stop", target.getDisplayName()));

        if (plugin.getActiveNavigationManager() != null) {
            for (Player p : getOnlinePassengers()) {
                plugin.getActiveNavigationManager().onPlayerArriveAtStop(p, target);
            }
        }

        Line line = plugin.getLineManager().getLine(lineId);
        targetStopId = line != null ? line.getNextStopId(target.getId(), direction) : null;
        if (hasAnyPassenger()) {
            beginDwell();
        } else {
            cancelAndDespawnCars();
        }
    }

    private void recordPassengersLastStop(Stop stop) {
        if (stop == null) return;
        var returnMgr = plugin.getMidRideReturnManager();
        if (returnMgr == null) return;
        for (Player p : getOnlinePassengers()) {
            returnMgr.recordLastStop(p.getUniqueId(), stop, direction);
        }
    }

    private void verifyContinuingPassengers(Stop nextStop) {
        var spawnManager = plugin.getCartSpawnManager();
        if (spawnManager == null || currentStop == null) return;
        for (CarEntry entry : cars) {
            RideableMinecart c = entry.cart;
            if (c == null || !c.isValid() || c.isDead()) continue;
            for (Entity e : new ArrayList<>(c.getPassengers())) {
                if (!(e instanceof Player p) || !p.isOnline()) continue;
                if (paidPassengersAtCurrentStop.contains(p.getUniqueId())) continue;
                if (spawnManager.verifyAndChargeContinuingRide(p, currentStop, nextStop)) {
                    paidPassengersAtCurrentStop.add(p.getUniqueId());
                } else {
                    c.removePassenger(p);
                }
            }
        }
    }

    private void cancelAndDespawnCars() {
        List<RideableMinecart> snapshot = getCars();
        if (plugin.getCinematicTransitManager() != null) {
            plugin.getCinematicTransitManager().cancelTask(this);
        } else {
            cancel();
        }
        var spawnManager = plugin.getCartSpawnManager();
        if (spawnManager != null) {
            for (RideableMinecart c : snapshot) {
                spawnManager.despawnWhenEmpty(c);
            }
        }
    }

    private void pinDwellingCarts() {
        for (CarEntry entry : cars) {
            RideableMinecart c = entry.cart;
            if (c == null || !c.isValid() || c.isDead()) continue;
            c.setVelocity(new Vector(0, 0, 0));
            c.setMaxSpeed(0);
            if (entry.dwellPos != null && c.getWorld() != null
                    && c.getWorld().equals(entry.dwellPos.getWorld())
                    && c.getLocation().distanceSquared(entry.dwellPos) > 0.04) {
                Location tpLoc = entry.dwellPos.clone();
                tpLoc.setYaw(c.getLocation().getYaw());
                tpLoc.setPitch(c.getLocation().getPitch());
                teleportRetainingPassengers(c, tpLoc);
            }
        }
    }

    private void freezeAll() {
        for (CarEntry entry : cars) {
            freezeCart(entry);
            if (entry.cart != null && entry.cart.isValid() && !entry.cart.isDead() && entry.dwellPos == null) {
                entry.dwellPos = entry.cart.getLocation();
            }
        }
    }

    private void configureGuidedPhysics(RideableMinecart c, double maxSpeed) {
        c.setGravity(false);
        c.setSlowWhenEmpty(false);
        c.setSilent(true);
        c.setDerailedVelocityMod(new Vector(1, 1, 1));
        c.setFlyingVelocityMod(new Vector(1, 1, 1));
        c.setVelocity(new Vector(0, 0, 0));
        c.setMaxSpeed(maxSpeed);
    }

    private void freezeCart(CarEntry entry) {
        RideableMinecart c = entry.cart;
        entry.lastPos = null;
        if (c == null || !c.isValid() || c.isDead()) return;
        c.setGravity(false);
        c.setSlowWhenEmpty(false);
        c.setSilent(true);
        c.setVelocity(new Vector(0, 0, 0));
        c.setMaxSpeed(0);
    }

    private void restoreCartPhysics(CarEntry entry) {
        entry.lastPos = null;
        entry.dwellPos = null;
        RideableMinecart c = entry.cart;
        if (c != null && c.isValid() && !c.isDead()) {
            c.setGravity(entry.gravityWasEnabled);
            c.setSlowWhenEmpty(entry.slowWhenEmptyWasEnabled);
            c.setSilent(entry.silentWasEnabled);
            c.setDerailedVelocityMod(entry.derailedVelocityMod);
            c.setFlyingVelocityMod(entry.flyingVelocityMod);
            c.setMaxSpeed(0.4);
        }
    }

    public void cancel() {
        if (cancelled) return;
        cancelled = true;
        stopMovingSound();
        clearCountdown();
        if (pendingDepartureTask != null) {
            pendingDepartureTask.cancel();
            pendingDepartureTask = null;
        }
        for (CarEntry entry : cars) {
            restoreCartPhysics(entry);
        }
    }

    private List<Player> getOnlinePassengers() {
        List<Player> out = new ArrayList<>();
        for (CarEntry entry : cars) {
            RideableMinecart c = entry.cart;
            if (c == null || !c.isValid() || c.isDead()) continue;
            for (Entity e : c.getPassengers()) {
                if (e instanceof Player p && p.isOnline()) {
                    out.add(p);
                }
            }
        }
        return out;
    }

    private void notifyAllPassengers(String key, Map<String, String> ph) {
        for (Player p : getOnlinePassengers()) {
            TextUtil.send(p, plugin.getLanguageManager().get(p, key, ph));
        }
    }

    private int getValidCarCount() {
        int count = 0;
        for (CarEntry entry : cars) {
            RideableMinecart c = entry.cart;
            if (c != null && c.isValid() && !c.isDead()) {
                count++;
            }
        }
        return count;
    }

    /**
     * 停靠期間將整列（或單輛）礦車重新對齊，確保整列車隊的正中間位於目前站點金磚的正中間。
     */
    private void recenterDwellingCars() {
        if (currentStop == null) return;
        List<CarEntry> validEntries = new ArrayList<>();
        for (CarEntry entry : cars) {
            RideableMinecart c = entry.cart;
            if (c != null && c.isValid() && !c.isDead()) {
                validEntries.add(entry);
            }
        }
        if (validEntries.isEmpty()) return;

        double carSpacing = plugin.getConfigManager().getTrainConsistCarSpacing();
        if (path != null && path.size() >= 2 && arrivalCenterDist > 0.0) {
            double headDist = computeCenteredHeadDistance(
                    arrivalCenterDist, validEntries.size(), carSpacing, totalLength);
            applyDwellPositions(validEntries, path, headDist, carSpacing, true);
            return;
        }

        Stop nextStop = targetStopId != null ? plugin.getStopManager().getStop(targetStopId) : null;
        if (nextStop != null) {
            int maxCars = Math.max(1, plugin.getConfigManager().getTrainConsistMaxCars());
            double backBuffer = Math.max(8.0, maxCars * carSpacing);
            RailPathSampler.PlatformStopTarget spanTarget = RailPathSampler.buildPlatformSpanPath(
                    currentStop, nextStop, plugin.getRouteManager(), direction, backBuffer);
            List<Location> spanPath = spanTarget.path();
            double centerDist = spanTarget.centerDistance();
            if (spanPath != null && spanPath.size() >= 2 && !Double.isNaN(centerDist)) {
                double headDist = computeCenteredHeadDistance(
                        centerDist, validEntries.size(), carSpacing, spanTarget.totalLength());
                applyDwellPositions(validEntries, spanPath, headDist, carSpacing, false);
                return;
            }
        }

        if (validEntries.size() == 1 && org.bukkit.Bukkit.getServer() != null) {
            Location centerLoc = currentStop.getPlatformCenterRailLocation(direction);
            if (centerLoc != null) {
                CarEntry entry = validEntries.get(0);
                RideableMinecart c = entry.cart;
                Location tpLoc = centerLoc.clone();
                tpLoc.setYaw(c.getLocation().getYaw());
                tpLoc.setPitch(c.getLocation().getPitch());
                teleportRetainingPassengers(c, tpLoc);
                entry.dwellPos = tpLoc;
            }
        }
    }

    private void applyDwellPositions(List<CarEntry> validEntries, List<Location> refPath,
                                     double headDist, double carSpacing, boolean usePrevPath) {
        for (int i = 0; i < validEntries.size(); i++) {
            CarEntry entry = validEntries.get(i);
            RideableMinecart c = entry.cart;
            double carDist = headDist - i * carSpacing;
            Location targetLoc = usePrevPath
                    ? sampleCarLocation(carDist)
                    : RailPathSampler.sampleAtDistance(refPath, carDist);
            if (targetLoc == null) continue;
            Location tpLoc = targetLoc.clone();
            tpLoc.setYaw(c.getLocation().getYaw());
            tpLoc.setPitch(c.getLocation().getPitch());
            teleportRetainingPassengers(c, tpLoc);
            entry.dwellPos = tpLoc;
        }
    }

    /**
     * 計算整列居中停靠於金磚中心時，車頭（index 0）應停靠的路徑弧長距離。
     */
    static double computeCenteredHeadDistance(double centerDistance, int carCount,
                                              double carSpacing, double maxLength) {
        int count = Math.max(1, carCount);
        double halfSpan = ((count - 1) / 2.0) * Math.max(0.0, carSpacing);
        double raw = centerDistance + halfSpan;
        if (maxLength > 0.0) {
            return Math.min(maxLength, Math.max(0.0, raw));
        }
        return Math.max(0.0, raw);
    }

    /** 當發車時目的地月台區塊尚未載入，於行駛途中區塊載入後以真實軌道重新計算金磚正中間停靠點 */
    private void refineArrivalPlatformTargetIfReady() {
        if (!arrivalPlatformNeedsRefine || arrivalBasePath == null || arrivalBasePath.size() < 2) {
            return;
        }
        Location endPoint = arrivalBasePath.get(arrivalBasePath.size() - 1);
        if (!RailPathSampler.isLocationChunkLoaded(endPoint)) {
            return;
        }
        Stop target = targetStopId != null ? plugin.getStopManager().getStop(targetStopId) : null;
        if (target == null) {
            arrivalPlatformNeedsRefine = false;
            return;
        }
        arrivalPlatformNeedsRefine = false;
        double carSpacing = plugin.getConfigManager().getTrainConsistCarSpacing();
        int maxCars = Math.max(1, plugin.getConfigManager().getTrainConsistMaxCars());
        double extraBuffer = Math.max(8.0, maxCars * carSpacing);
        RailPathSampler.PlatformStopTarget stopTarget = RailPathSampler.buildArrivalPlatformPath(
                arrivalBasePath, target, direction, extraBuffer);
        path = stopTarget.path();
        totalLength = stopTarget.totalLength();
        arrivalCenterDist = stopTarget.centerDistance();
        arrivalTargetHeadDist = computeCenteredHeadDistance(
                arrivalCenterDist, getValidCarCount(), carSpacing, totalLength);
    }

    /**
     * 解析區間行駛秒數：
     * <ul>
     *   <li>去程（FORWARD）：區間設定儲存在起點站 {@code currentStop}。</li>
     *   <li>回程（REVERSE）：區間設定儲存在該區間去程起點站 {@code target}，避免誤讀 {@code currentStop} 往去程下一站的秒數。</li>
     * </ul>
     */
    static int resolveSegmentTravelSeconds(Stop currentStop, Stop target, String lineId,
                                           TravelDirection direction, int defaultSec) {
        Stop segmentOwner = (direction == TravelDirection.REVERSE) ? target : currentStop;
        int seconds = segmentOwner != null ? segmentOwner.getTravelSecondsToNext(lineId, -1) : -1;
        return seconds > 0 ? seconds : defaultSec;
    }
}
