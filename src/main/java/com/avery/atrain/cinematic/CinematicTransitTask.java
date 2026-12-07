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
        final boolean gravityWasEnabled;
        final boolean slowWhenEmptyWasEnabled;
        final Vector derailedVelocityMod;
        final Vector flyingVelocityMod;

        CarEntry(RideableMinecart cart) {
            this.cart = cart;
            this.gravityWasEnabled = cart != null && cart.hasGravity();
            this.slowWhenEmptyWasEnabled = cart == null || cart.isSlowWhenEmpty();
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
    private double totalLength;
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
        if (passenger != null) {
            paidPassengersAtCurrentStop.add(passenger.getUniqueId());
        }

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
        path = RailPathSampler.betweenStops(currentStop, target, plugin.getRouteManager(), direction);
        if (path == null || path.size() < 2) {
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
        } else {
            path = RailPathSampler.extendToPlatformEnd(path, target);
            RideableMinecart headCart = getHeadCart();
            if (headCart != null && headCart.isValid() && !headCart.isDead()) {
                path = RailPathSampler.alignPathStart(path, headCart.getLocation(), currentStop);
            }
        }
        totalLength = RailPathSampler.totalLength(path);

        verifyContinuingPassengers(target);
        if (!hasAnyPassenger()) {
            cancelAndDespawnCars();
            return;
        }
        recordPassengersLastStop(currentStop);

        int defaultSec = plugin.getConfigManager().getDefaultSegmentSeconds();
        int seconds = currentStop.getTravelSecondsToNext(lineId, -1);
        if (seconds <= 0 && direction == TravelDirection.REVERSE) {
            // 回程時若當前站未設定，對稱繼承目標站點（去程起點）的行駛秒數
            seconds = target.getTravelSecondsToNext(lineId, -1);
        }
        if (seconds <= 0) {
            seconds = defaultSec;
        }
        moveTicks = Math.max(20, seconds * 20);
        moveElapsed = 0;
        targetStopName = target.getDisplayName();
        lastCountdownSec = -1;
        lastDwellCountdownSec = -1;
        lastDwellCarCount = -1;
        phase = Phase.MOVING;

        double peakSpeed = moveTicks > 0 ? (1.35 * totalLength / moveTicks) : 1.0;
        double maxSpeed = Math.max(2.0, Math.max(line.getMaxSpeed() * 2.5, peakSpeed * 1.5));
        for (CarEntry entry : cars) {
            RideableMinecart c = entry.cart;
            if (c == null || !c.isValid() || c.isDead()) continue;
            configureGuidedPhysics(c, maxSpeed);
            Location initPos = c.getLocation();
            Location snappedInit = RailPathSampler.snapToRailHeight(initPos);
            if (snappedInit != null && Math.abs(snappedInit.getY() - initPos.getY()) > 1e-4) {
                entry.lastPos = snappedInit;
            } else if (!path.isEmpty() && path.get(0) != null
                    && Objects.equals(path.get(0).getWorld(), initPos.getWorld())
                    && Math.abs(path.get(0).getY() - initPos.getY()) <= 0.1) {
                Location aligned = initPos.clone();
                aligned.setY(path.get(0).getY());
                entry.lastPos = aligned;
            } else {
                entry.lastPos = initPos;
            }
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
            updateDwellCountdown();
            return;
        }
        if (phase != Phase.MOVING) return;

        moveElapsed++;
        double progress = Math.min(1.0, moveElapsed / (double) moveTicks);
        double headDist = totalLength * RailPathSampler.smoothTransit(progress);
        double carSpacing = plugin.getConfigManager().getTrainConsistCarSpacing();
        Location headPos = null;

        for (int i = 0; i < cars.size(); i++) {
            CarEntry entry = cars.get(i);
            RideableMinecart c = entry.cart;
            if (c == null || !c.isValid() || c.isDead()) continue;

            double carDist = headDist - i * carSpacing;
            Location target = sampleCarLocation(carDist);
            if (target != null) {
                if (i == 0) {
                    headPos = target;
                }
                Location curPos = c.getLocation();
                Vector expectedStep = (entry.lastPos != null && entry.lastPos.getWorld() != null
                        && entry.lastPos.getWorld().equals(target.getWorld()))
                        ? target.toVector().subtract(entry.lastPos.toVector())
                        : new Vector(0, 0, 0);

                if (shouldForceTeleport(curPos, target)) {
                    Location tpLoc = target.clone();
                    tpLoc.setYaw(curPos.getYaw());
                    tpLoc.setPitch(curPos.getPitch());
                    teleportRetainingPassengers(c, tpLoc);
                    c.setMaxSpeed(Math.max(2.0, expectedStep.length() * 1.5 + 0.5));
                    c.setVelocity(expectedStep);
                } else {
                    Vector vel = computeTrackingVelocity(curPos, target, expectedStep);
                    c.setMaxSpeed(Math.max(2.0, vel.length() * 1.5 + 0.5));
                    c.setVelocity(vel);
                }
                entry.lastPos = target;
            }
        }

        RideableMinecart head = getHeadCart();
        Location soundLoc = headPos != null ? headPos : (head != null ? head.getLocation() : null);
        playMovingSound(soundLoc, progress);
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

    static boolean shouldForceTeleport(Location curPos, Location target) {
        if (curPos == null || target == null) return false;
        if (curPos.getWorld() == null || target.getWorld() == null
                || !curPos.getWorld().equals(target.getWorld())) {
            return true;
        }
        double dx = target.getX() - curPos.getX();
        double dz = target.getZ() - curPos.getZ();
        double dy = target.getY() - curPos.getY();
        return (dx * dx + dz * dz) > 1.44 || Math.abs(dy) > 0.75;
    }

    static Vector computeTrackingVelocity(Location curPos, Location target, Vector expectedStep) {
        double expectedY = expectedStep != null ? expectedStep.getY() : 0.0;
        double expectedHoriz = expectedStep != null ? Math.hypot(expectedStep.getX(), expectedStep.getZ()) : 0.0;
        double dx = target.getX() - curPos.getX();
        double dz = target.getZ() - curPos.getZ();
        Vector vel = new Vector(dx, expectedY, dz);
        double velHoriz = Math.hypot(dx, dz);
        double maxHoriz = Math.max(0.8, expectedHoriz * 1.8);
        if (velHoriz > maxHoriz && velHoriz > 1e-6) {
            double scale = maxHoriz / velHoriz;
            vel.setX(dx * scale);
            vel.setZ(dz * scale);
        }
        return vel;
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

    private void playMovingSound(Location at, double progress) {
        if (!plugin.getConfigManager().isCinematicSoundEnabled()) return;
        int interval = plugin.getConfigManager().getCinematicSoundIntervalTicks();
        if ((moveElapsed - 1) % interval != 0) return;
        float volume = plugin.getConfigManager().getCinematicSoundVolume();
        if (volume <= 0f) return;
        float pitch = computeMovingSoundPitch(progress);
        List<Player> passengers = getOnlinePassengers();
        Set<UUID> passengerIds = new java.util.HashSet<>(passengers.size());
        for (Player p : passengers) {
            passengerIds.add(p.getUniqueId());
            p.playSound(p, Sound.ENTITY_MINECART_RIDING, SoundCategory.NEUTRAL, volume, pitch);
        }
        if (at != null && at.getWorld() != null) {
            float nearbyVol = volume * 0.7f;
            for (Player nearby : at.getWorld().getPlayers()) {
                if (passengerIds.contains(nearby.getUniqueId())) continue;
                if (nearby.getVehicle() instanceof Minecart) continue;
                if (nearby.getLocation().distanceSquared(at) <= 256.0) {
                    nearby.playSound(at, Sound.ENTITY_MINECART_RIDING, SoundCategory.NEUTRAL, nearbyVol, pitch);
                }
            }
        }
    }

    static float computeMovingSoundPitch(double progress) {
        double clamped = Math.max(0.0, Math.min(1.0, progress));
        if (clamped < 0.15) {
            return (float) (0.90 + (clamped / 0.15) * 0.15);
        }
        if (clamped > 0.85) {
            return (float) (1.05 - ((clamped - 0.85) / 0.15) * 0.15);
        }
        return 1.05f;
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
        Location end = target.getRailLocation(direction);
        Location pathEnd = RailPathSampler.sampleAtDistance(path, totalLength);
        double carSpacing = plugin.getConfigManager().getTrainConsistCarSpacing();
        for (int i = 0; i < cars.size(); i++) {
            CarEntry entry = cars.get(i);
            RideableMinecart c = entry.cart;
            if (c == null || !c.isValid() || c.isDead()) continue;
            Location stopLoc = (i == 0)
                    ? (pathEnd != null ? pathEnd : end)
                    : sampleCarLocation(totalLength - i * carSpacing);
            if (stopLoc == null) stopLoc = end;
            if (stopLoc != null) {
                Location cur = c.getLocation();
                Location tpLoc = stopLoc.clone();
                tpLoc.setYaw(cur.getYaw());
                tpLoc.setPitch(cur.getPitch());
                teleportRetainingPassengers(c, tpLoc);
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

    private void freezeAll() {
        for (CarEntry entry : cars) {
            freezeCart(entry);
        }
    }

    private void configureGuidedPhysics(RideableMinecart c, double maxSpeed) {
        c.setGravity(false);
        c.setSlowWhenEmpty(false);
        c.setDerailedVelocityMod(new Vector(1, 1, 1));
        c.setFlyingVelocityMod(new Vector(1, 1, 1));
        c.setMaxSpeed(maxSpeed);
    }

    private void freezeCart(CarEntry entry) {
        RideableMinecart c = entry.cart;
        entry.lastPos = null;
        if (c == null || !c.isValid() || c.isDead()) return;
        c.setGravity(false);
        c.setSlowWhenEmpty(false);
        c.setVelocity(new Vector(0, 0, 0));
        c.setMaxSpeed(0);
    }

    private void restoreCartPhysics(CarEntry entry) {
        entry.lastPos = null;
        RideableMinecart c = entry.cart;
        if (c != null && c.isValid() && !c.isDead()) {
            c.setGravity(entry.gravityWasEnabled);
            c.setSlowWhenEmpty(entry.slowWhenEmptyWasEnabled);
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
}
