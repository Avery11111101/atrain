package com.avery.atrain.economy;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.manager.RouteManager;
import com.avery.atrain.model.FareMode;
import com.avery.atrain.model.Stop;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * 乘車權限檢查、距離與票價計算、扣款分潤與摘要格式化服務。
 */
public class FareService {

    /** 依站點 ID 查詢軌跡點清單的提供者（便於測試注入） */
    @FunctionalInterface
    public interface RouteLocationProvider {
        List<Location> getRouteLocations(String fromStopId, String toStopId);
    }

    /** 取得站點主要鐵軌停靠點的提供者（便於測試注入） */
    @FunctionalInterface
    public interface RailLocationProvider {
        Location getPrimaryRailLocation(Stop stop);
    }

    /** 依 UUID 解析離線玩家的提供者（便於測試注入） */
    @FunctionalInterface
    public interface OfflinePlayerProvider {
        OfflinePlayer getOfflinePlayer(UUID uuid);
    }

    private static final String ADMIN_PERMISSION = "atrain.admin";
    private static final String FREE_TEXT = "免費";

    private final RouteLocationProvider routeLocationProvider;
    private final RailLocationProvider railLocationProvider;
    private final OfflinePlayerProvider offlinePlayerProvider;
    private final BooleanSupplier payStationOwnerProvider;
    private final EconomyHook economyHook;

    public FareService(AtrainPlugin plugin, EconomyHook economyHook) {
        this(
                createRouteProvider(plugin),
                defaultRailProvider(),
                defaultOfflinePlayerProvider(),
                createPayOwnerProvider(plugin),
                economyHook
        );
    }

    public FareService(RouteLocationProvider routeLocationProvider, EconomyHook economyHook) {
        this(
                routeLocationProvider,
                defaultRailProvider(),
                defaultOfflinePlayerProvider(),
                () -> true,
                economyHook
        );
    }

    public FareService(
            RouteLocationProvider routeLocationProvider,
            RailLocationProvider railLocationProvider,
            OfflinePlayerProvider offlinePlayerProvider,
            EconomyHook economyHook
    ) {
        this(routeLocationProvider, railLocationProvider, offlinePlayerProvider, () -> true, economyHook);
    }

    public FareService(
            RouteLocationProvider routeLocationProvider,
            RailLocationProvider railLocationProvider,
            OfflinePlayerProvider offlinePlayerProvider,
            BooleanSupplier payStationOwnerProvider,
            EconomyHook economyHook
    ) {
        this.routeLocationProvider = routeLocationProvider != null ? routeLocationProvider : (from, to) -> null;
        this.railLocationProvider = railLocationProvider != null ? railLocationProvider : defaultRailProvider();
        this.offlinePlayerProvider = offlinePlayerProvider != null
                ? offlinePlayerProvider
                : defaultOfflinePlayerProvider();
        this.payStationOwnerProvider = payStationOwnerProvider != null ? payStationOwnerProvider : () -> true;
        this.economyHook = economyHook;
    }

    private static BooleanSupplier createPayOwnerProvider(AtrainPlugin plugin) {
        if (plugin == null) {
            return () -> true;
        }
        return () -> plugin.getConfigManager() == null || plugin.getConfigManager().isEconomyPayStationOwner();
    }

    private static RouteLocationProvider createRouteProvider(AtrainPlugin plugin) {
        if (plugin == null) {
            return (from, to) -> null;
        }
        return (from, to) -> {
            RouteManager routeManager = plugin.getRouteManager();
            return routeManager != null ? routeManager.getRouteLocations(from, to) : null;
        };
    }

    private static RailLocationProvider defaultRailProvider() {
        return stop -> {
            if (stop == null || Bukkit.getServer() == null) {
                return null;
            }
            return stop.getPrimaryRailLocation();
        };
    }

    private static OfflinePlayerProvider defaultOfflinePlayerProvider() {
        return uuid -> {
            if (uuid == null || Bukkit.getServer() == null) {
                return null;
            }
            return Bukkit.getOfflinePlayer(uuid);
        };
    }

    /**
     * 檢查玩家是否具備搭乘指定站點的權限。
     */
    public boolean canBoard(Player player, Stop stop) {
        if (player == null || stop == null) {
            return false;
        }
        return stop.canAccess(player.getUniqueId(), player.hasPermission(ADMIN_PERMISSION));
    }

    /**
     * 計算起點站至終點站的方塊距離。
     * 優先累計已錄製軌跡的相鄰點 3D 歐氏距離；若無軌跡且兩站同世界，改用主要鐵軌位置直線距離。
     */
    public double calculateBlockDistance(Stop origin, Stop destination) {
        if (origin == null || destination == null || origin == destination) {
            return 0.0;
        }
        String originId = origin.getId();
        String destinationId = destination.getId();
        if (originId != null && originId.equals(destinationId)) {
            return 0.0;
        }

        if (originId != null && destinationId != null) {
            List<Location> routeLocations = routeLocationProvider.getRouteLocations(originId, destinationId);
            if (routeLocations != null && routeLocations.size() >= 2) {
                double total = sumPathDistance(routeLocations);
                if (total > 0.0) {
                    return total;
                }
            }
        }

        if (origin.getWorld() == null || !origin.getWorld().equals(destination.getWorld())) {
            return 0.0;
        }
        Location originRail = railLocationProvider.getPrimaryRailLocation(origin);
        Location destinationRail = railLocationProvider.getPrimaryRailLocation(destination);
        if (originRail == null || destinationRail == null || !isSameWorld(originRail, destinationRail)) {
            return 0.0;
        }
        return distance3D(originRail, destinationRail);
    }

    /**
     * 依起點站計費模式計算票價，確保結果不小於 0。
     */
    public double calculateFare(Stop origin, Stop destination) {
        if (origin == null) {
            return 0.0;
        }
        FareMode mode = origin.getFareMode();
        if (mode == null || mode == FareMode.FREE) {
            return 0.0;
        }
        return switch (mode) {
            case FREE -> 0.0;
            case FLAT -> sanitizeAmount(origin.getFlatFare());
            case PER_BLOCK -> {
                double rate = sanitizeAmount(origin.getFarePerBlock());
                if (rate <= 0.0) {
                    yield 0.0;
                }
                double distance = calculateBlockDistance(origin, destination);
                double raw = Math.round(distance * rate * 100.0) / 100.0;
                yield sanitizeAmount(raw);
            }
        };
    }

    /**
     * 執行乘車權限驗證與票價扣款（含車站擁有者免費與收益存入）。
     */
    public FareResult tryChargeBoarding(Player player, Stop origin, Stop destination) {
        if (player == null || origin == null || !canBoard(player, origin)) {
            return FareResult.denied(0.0, formatAmount(0.0), FareResult.REASON_PRIVATE_DENIED);
        }

        if (origin.isOwnedBy(player.getUniqueId())) {
            return FareResult.okFree(formatAmount(0.0));
        }

        double fare = calculateFare(origin, destination);
        if (fare <= 0.0) {
            return FareResult.okFree(formatAmount(0.0));
        }

        if (economyHook == null || !economyHook.isAvailable()) {
            return FareResult.okNoEconomy(formatAmount(0.0));
        }

        String formattedFare = formatAmount(fare);
        if (!economyHook.has(player, fare) || !economyHook.withdraw(player, fare)) {
            return FareResult.denied(fare, formattedFare, FareResult.REASON_INSUFFICIENT_FUNDS);
        }

        UUID ownerUuid = origin.getOwnerUuid();
        if (ownerUuid != null && payStationOwnerProvider.getAsBoolean()) {
            OfflinePlayer owner = offlinePlayerProvider.getOfflinePlayer(ownerUuid);
            if (owner != null) {
                economyHook.deposit(owner, fare);
            }
        }

        return FareResult.okCharged(fare, formattedFare);
    }

    /**
     * 產生供看板、GUI 與地圖顯示用的票價摘要文字。
     */
    public String formatFareSummary(Stop origin, Stop destination) {
        if (origin == null) {
            return FREE_TEXT;
        }
        FareMode mode = origin.getFareMode();
        if (mode == null || mode == FareMode.FREE) {
            return FREE_TEXT;
        }
        if (mode == FareMode.FLAT) {
            double flat = sanitizeAmount(origin.getFlatFare());
            return flat <= 0.0 ? FREE_TEXT : formatAmount(flat);
        }
        double rate = sanitizeAmount(origin.getFarePerBlock());
        if (rate <= 0.0) {
            return FREE_TEXT;
        }
        if (destination != null) {
            double distance = calculateBlockDistance(origin, destination);
            if (distance > 0.0) {
                double fare = calculateFare(origin, destination);
                return fare <= 0.0 ? FREE_TEXT : formatAmount(fare);
            }
        }
        return formatAmount(rate) + "/格";
    }

    private String formatAmount(double amount) {
        double safe = sanitizeAmount(amount);
        if (economyHook != null && economyHook.isAvailable()) {
            String formatted = economyHook.format(safe);
            if (formatted != null && !formatted.isBlank()) {
                return formatted;
            }
        }
        return String.format(Locale.ROOT, "%.2f", safe);
    }

    private static double sumPathDistance(List<Location> locations) {
        double total = 0.0;
        Location prev = null;
        for (Location curr : locations) {
            if (curr == null) {
                continue;
            }
            if (prev != null && isSameWorld(prev, curr)) {
                total += distance3D(prev, curr);
            }
            prev = curr;
        }
        return total;
    }

    private static boolean isSameWorld(Location a, Location b) {
        World wa = a.getWorld();
        World wb = b.getWorld();
        if (wa == null && wb == null) {
            return true;
        }
        if (wa == null || wb == null) {
            return false;
        }
        return Objects.equals(wa.getName(), wb.getName());
    }

    private static double distance3D(Location a, Location b) {
        double dx = b.getX() - a.getX();
        double dy = b.getY() - a.getY();
        double dz = b.getZ() - a.getZ();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double sanitizeAmount(double value) {
        if (!Double.isFinite(value) || value <= 0.0) {
            return 0.0;
        }
        return value;
    }
}
