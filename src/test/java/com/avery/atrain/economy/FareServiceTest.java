package com.avery.atrain.economy;

import com.avery.atrain.model.FareMode;
import com.avery.atrain.model.Stop;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link FareService} 獨立單元測試（無須啟動 Bukkit Server）。
 */
public class FareServiceTest {

    private static final class StubEconomyHook implements EconomyHook {
        private boolean available = true;
        private final Map<UUID, Double> balances = new HashMap<>();

        void setAvailable(boolean available) {
            this.available = available;
        }

        void setBalance(UUID uuid, double amount) {
            balances.put(uuid, amount);
        }

        double balanceOf(UUID uuid) {
            return balances.getOrDefault(uuid, 0.0);
        }

        @Override
        public boolean isAvailable() {
            return available;
        }

        @Override
        public double getBalance(OfflinePlayer player) {
            return player == null ? 0.0 : balanceOf(player.getUniqueId());
        }

        @Override
        public boolean has(OfflinePlayer player, double amount) {
            return available && player != null && getBalance(player) >= amount;
        }

        @Override
        public boolean withdraw(OfflinePlayer player, double amount) {
            if (!has(player, amount)) {
                return false;
            }
            balances.put(player.getUniqueId(), getBalance(player) - amount);
            return true;
        }

        @Override
        public boolean deposit(OfflinePlayer player, double amount) {
            if (!available || player == null || amount < 0.0) {
                return false;
            }
            balances.put(player.getUniqueId(), getBalance(player) + amount);
            return true;
        }

        @Override
        public String format(double amount) {
            return String.format(Locale.ROOT, "$%.2f", amount);
        }
    }

    private static Player stubPlayer(UUID uuid, String name, boolean isAdmin) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> uuid;
                    case "getName" -> name;
                    case "hasPermission" -> isAdmin;
                    case "equals" -> args != null && args.length == 1 && proxy == args[0];
                    case "hashCode" -> uuid.hashCode();
                    case "toString" -> "StubPlayer(" + name + ")";
                    default -> throw new UnsupportedOperationException("Unstubbed Player method: " + method.getName());
                }
        );
    }

    private static OfflinePlayer stubOfflinePlayer(UUID uuid, String name) {
        return (OfflinePlayer) Proxy.newProxyInstance(
                OfflinePlayer.class.getClassLoader(),
                new Class<?>[]{OfflinePlayer.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> uuid;
                    case "getName" -> name;
                    case "equals" -> args != null && args.length == 1 && proxy == args[0];
                    case "hashCode" -> uuid.hashCode();
                    case "toString" -> "StubOfflinePlayer(" + name + ")";
                    default -> throw new UnsupportedOperationException("Unstubbed OfflinePlayer method: " + method.getName());
                }
        );
    }

    private static Stop createStop(String id, String world) {
        return new Stop(id, id, world);
    }

    @Test
    @DisplayName("FREE 模式應免費乘車且不扣款")
    void testFreeFareMode() {
        StubEconomyHook economy = new StubEconomyHook();
        UUID passengerId = UUID.randomUUID();
        economy.setBalance(passengerId, 100.0);

        Stop origin = createStop("s1", "world");
        origin.setFareMode(FareMode.FREE);
        Stop dest = createStop("s2", "world");

        FareService service = new FareService((from, to) -> null, economy);
        FareResult result = service.tryChargeBoarding(stubPlayer(passengerId, "Rider", false), origin, dest);

        assertTrue(result.allowed());
        assertFalse(result.charged());
        assertEquals(0.0, result.amount(), 1e-6);
        assertEquals(FareResult.REASON_OK, result.reasonCode());
        assertEquals(100.0, economy.balanceOf(passengerId), 1e-6);
        assertEquals("免費", service.formatFareSummary(origin, dest));
    }

    @Test
    @DisplayName("FLAT 模式應固定扣款並將收益存入擁有者帳戶")
    void testFlatFareModeAndOwnerDeposit() {
        StubEconomyHook economy = new StubEconomyHook();
        UUID ownerId = UUID.randomUUID();
        UUID passengerId = UUID.randomUUID();
        economy.setBalance(ownerId, 10.0);
        economy.setBalance(passengerId, 50.0);

        Stop origin = createStop("s1", "world");
        origin.setOwnerUuid(ownerId);
        origin.setFareMode(FareMode.FLAT);
        origin.setFlatFare(15.5);
        Stop dest = createStop("s2", "world");

        Map<UUID, OfflinePlayer> offlinePlayers = Map.of(ownerId, stubOfflinePlayer(ownerId, "Owner"));
        FareService service = new FareService(
                (from, to) -> null,
                stop -> null,
                offlinePlayers::get,
                economy
        );

        FareResult result = service.tryChargeBoarding(stubPlayer(passengerId, "Rider", false), origin, dest);

        assertTrue(result.allowed());
        assertTrue(result.charged());
        assertEquals(15.5, result.amount(), 1e-6);
        assertEquals("$15.50", result.formattedAmount());
        assertEquals(FareResult.REASON_OK, result.reasonCode());
        assertEquals(34.5, economy.balanceOf(passengerId), 1e-6);
        assertEquals(25.5, economy.balanceOf(ownerId), 1e-6);
        assertEquals("$15.50", service.formatFareSummary(origin, dest));
    }

    @Test
    @DisplayName("PER_BLOCK 模式應優先依軌跡 3D 歐氏距離計費，無軌跡時改用站點直線距離")
    void testPerBlockFareDistanceAndRounding() {
        StubEconomyHook economy = new StubEconomyHook();
        UUID passengerId = UUID.randomUUID();
        economy.setBalance(passengerId, 200.0);

        Stop origin = createStop("a", "world");
        origin.setFareMode(FareMode.PER_BLOCK);
        origin.setFarePerBlock(0.35);
        Stop dest = createStop("b", "world");

        // 路徑兩段：3-4-0 (長度 5.0) + 0-3-4 (長度 5.0) = 10.0 格 -> 10.0 * 0.35 = 3.50
        List<Location> route = List.of(
                new Location(null, 0, 64, 0),
                new Location(null, 3, 68, 0),
                new Location(null, 3, 71, 4)
        );
        FareService routeService = new FareService((from, to) -> route, economy);
        assertEquals(10.0, routeService.calculateBlockDistance(origin, dest), 1e-6);
        assertEquals(3.50, routeService.calculateFare(origin, dest), 1e-6);
        assertEquals("$3.50", routeService.formatFareSummary(origin, dest));
        assertEquals("$0.35/格", routeService.formatFareSummary(origin, null));

        FareResult result = routeService.tryChargeBoarding(stubPlayer(passengerId, "Rider", false), origin, dest);
        assertTrue(result.allowed());
        assertTrue(result.charged());
        assertEquals(3.50, result.amount(), 1e-6);
        assertEquals(196.50, economy.balanceOf(passengerId), 1e-6);

        // 無軌跡但同世界，回退至兩站鐵軌位置 3D 歐氏距離（3, 4, 12 -> 13.0 格）
        FareService fallbackService = new FareService(
                (from, to) -> null,
                stop -> "a".equals(stop.getId())
                        ? new Location(null, 0, 60, 0)
                        : new Location(null, 3, 64, 12),
                uuid -> null,
                economy
        );
        assertEquals(13.0, fallbackService.calculateBlockDistance(origin, dest), 1e-6);
        assertEquals(4.55, fallbackService.calculateFare(origin, dest), 1e-6);

        // 跨世界且無軌跡 -> 距離與票價為 0.0
        Stop otherWorldDest = createStop("c", "world_nether");
        assertEquals(0.0, fallbackService.calculateBlockDistance(origin, otherWorldDest), 1e-6);
        assertEquals(0.0, fallbackService.calculateFare(origin, otherWorldDest), 1e-6);
    }

    @Test
    @DisplayName("車站擁有者乘車應免費通行")
    void testOwnerBoardsFree() {
        StubEconomyHook economy = new StubEconomyHook();
        UUID ownerId = UUID.randomUUID();
        economy.setBalance(ownerId, 100.0);

        Stop origin = createStop("priv", "world");
        origin.setOwnerUuid(ownerId);
        origin.setPublicAccess(false);
        origin.setFareMode(FareMode.FLAT);
        origin.setFlatFare(50.0);
        Stop dest = createStop("dest", "world");

        FareService service = new FareService((from, to) -> null, economy);
        FareResult result = service.tryChargeBoarding(stubPlayer(ownerId, "Owner", false), origin, dest);

        assertTrue(result.allowed());
        assertFalse(result.charged());
        assertEquals(0.0, result.amount(), 1e-6);
        assertEquals(FareResult.REASON_OK, result.reasonCode());
        assertEquals(100.0, economy.balanceOf(ownerId), 1e-6);
    }

    @Test
    @DisplayName("私人車站僅限擁有者、白名單與管理員存取")
    void testPrivateStationAccessControl() {
        StubEconomyHook economy = new StubEconomyHook();
        UUID ownerId = UUID.randomUUID();
        UUID allowedId = UUID.randomUUID();
        UUID strangerId = UUID.randomUUID();
        UUID adminId = UUID.randomUUID();

        economy.setBalance(allowedId, 30.0);
        economy.setBalance(strangerId, 100.0);
        economy.setBalance(adminId, 30.0);

        Stop origin = createStop("priv", "world");
        origin.setOwnerUuid(ownerId);
        origin.setPublicAccess(false);
        origin.addAllowedPlayer(allowedId);
        origin.setFareMode(FareMode.FLAT);
        origin.setFlatFare(10.0);
        Stop dest = createStop("dest", "world");

        FareService service = new FareService((from, to) -> null, economy);

        Player stranger = stubPlayer(strangerId, "Stranger", false);
        assertFalse(service.canBoard(stranger, origin));
        FareResult deniedResult = service.tryChargeBoarding(stranger, origin, dest);
        assertFalse(deniedResult.allowed());
        assertFalse(deniedResult.charged());
        assertEquals(FareResult.REASON_PRIVATE_DENIED, deniedResult.reasonCode());
        assertEquals(100.0, economy.balanceOf(strangerId), 1e-6);

        Player whitelisted = stubPlayer(allowedId, "Friend", false);
        assertTrue(service.canBoard(whitelisted, origin));
        FareResult allowedResult = service.tryChargeBoarding(whitelisted, origin, dest);
        assertTrue(allowedResult.allowed());
        assertTrue(allowedResult.charged());
        assertEquals(20.0, economy.balanceOf(allowedId), 1e-6);

        Player admin = stubPlayer(adminId, "Admin", true);
        assertTrue(service.canBoard(admin, origin));
        FareResult adminResult = service.tryChargeBoarding(admin, origin, dest);
        assertTrue(adminResult.allowed());
        assertTrue(adminResult.charged());
    }

    @Test
    @DisplayName("餘額不足時應拒絕上車且不扣款")
    void testInsufficientFunds() {
        StubEconomyHook economy = new StubEconomyHook();
        UUID passengerId = UUID.randomUUID();
        economy.setBalance(passengerId, 4.99);

        Stop origin = createStop("s1", "world");
        origin.setFareMode(FareMode.FLAT);
        origin.setFlatFare(5.0);
        Stop dest = createStop("s2", "world");

        FareService service = new FareService((from, to) -> null, economy);
        FareResult result = service.tryChargeBoarding(stubPlayer(passengerId, "PoorRider", false), origin, dest);

        assertFalse(result.allowed());
        assertFalse(result.charged());
        assertEquals(5.0, result.amount(), 1e-6);
        assertEquals("$5.00", result.formattedAmount());
        assertEquals(FareResult.REASON_INSUFFICIENT_FUNDS, result.reasonCode());
        assertEquals(4.99, economy.balanceOf(passengerId), 1e-6);
    }

    @Test
    @DisplayName("無經濟系統時應優雅降級免費通行並回傳 NO_ECONOMY")
    void testNoEconomyGracefulFallback() {
        StubEconomyHook economy = new StubEconomyHook();
        economy.setAvailable(false);
        UUID passengerId = UUID.randomUUID();

        Stop origin = createStop("s1", "world");
        origin.setFareMode(FareMode.FLAT);
        origin.setFlatFare(20.0);
        Stop dest = createStop("s2", "world");

        FareService service = new FareService((from, to) -> null, economy);
        FareResult result = service.tryChargeBoarding(stubPlayer(passengerId, "Rider", false), origin, dest);

        assertTrue(result.allowed());
        assertFalse(result.charged());
        assertEquals(0.0, result.amount(), 1e-6);
        assertEquals(FareResult.REASON_NO_ECONOMY, result.reasonCode());
    }

    @Test
    @DisplayName("Stop 票價設定應阻擋非有限數、負數與超過上限之金額")
    void testStopFareBoundsAndFiniteGuard() {
        Stop stop = createStop("bounds", "world");
        stop.setFlatFare(Double.NaN);
        assertEquals(0.0, stop.getFlatFare(), 1e-6);
        stop.setFlatFare(Double.POSITIVE_INFINITY);
        assertEquals(0.0, stop.getFlatFare(), 1e-6);
        stop.setFlatFare(-50.0);
        assertEquals(0.0, stop.getFlatFare(), 1e-6);
        stop.setFlatFare(Stop.MAX_FARE + 12345.0);
        assertEquals(Stop.MAX_FARE, stop.getFlatFare(), 1e-6);

        stop.setFarePerBlock(Double.NEGATIVE_INFINITY);
        assertEquals(0.0, stop.getFarePerBlock(), 1e-6);
        stop.setFarePerBlock(Double.NaN);
        assertEquals(0.0, stop.getFarePerBlock(), 1e-6);
        stop.setFarePerBlock(Stop.MAX_FARE * 2.0);
        assertEquals(Stop.MAX_FARE, stop.getFarePerBlock(), 1e-6);
    }
}
