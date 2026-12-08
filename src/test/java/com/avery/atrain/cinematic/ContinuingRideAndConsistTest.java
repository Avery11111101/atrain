package com.avery.atrain.cinematic;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.config.ConfigManager;
import com.avery.atrain.economy.EconomyHook;
import com.avery.atrain.economy.FareService;
import com.avery.atrain.i18n.LanguageManager;
import com.avery.atrain.listener.VehicleListener;
import com.avery.atrain.manager.CartSpawnManager;
import com.avery.atrain.manager.LineManager;
import com.avery.atrain.manager.RouteManager;
import com.avery.atrain.manager.StopManager;
import com.avery.atrain.model.FareMode;
import com.avery.atrain.model.Line;
import com.avery.atrain.model.Stop;
import com.avery.atrain.model.TravelDirection;
import io.papermc.paper.entity.TeleportFlag;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.minecart.RideableMinecart;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 針對 PR #2 Review 回饋的單元測試：
 * 1. 中途停靠站續乘收費（含防重複扣款、餘額不足踢下單一乘客、全車無人取消不發車、終點站免扣款）
 * 2. 同編組防碰撞、保留朝向與禁止逆向倒車、音效 pitch 平滑過渡
 */
public class ContinuingRideAndConsistTest {

    private static final class StubEconomy implements EconomyHook {
        private final Map<UUID, Double> balances = new HashMap<>();

        void setBalance(UUID id, double amount) {
            balances.put(id, amount);
        }

        double balanceOf(UUID id) {
            return balances.getOrDefault(id, 0.0);
        }

        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public double getBalance(OfflinePlayer player) {
            return player == null ? 0.0 : balanceOf(player.getUniqueId());
        }

        @Override
        public boolean has(OfflinePlayer player, double amount) {
            return player != null && getBalance(player) >= amount;
        }

        @Override
        public boolean withdraw(OfflinePlayer player, double amount) {
            if (!has(player, amount)) return false;
            balances.put(player.getUniqueId(), getBalance(player) - amount);
            return true;
        }

        @Override
        public boolean deposit(OfflinePlayer player, double amount) {
            if (player == null || amount < 0) return false;
            balances.put(player.getUniqueId(), getBalance(player) + amount);
            return true;
        }

        @Override
        public String format(double amount) {
            return String.format(Locale.ROOT, "$%.2f", amount);
        }
    }

    private static final class CartState {
        final UUID id = UUID.randomUUID();
        Location loc;
        Vector velocity = new Vector(0, 0, 0);
        double maxSpeed = 0.4;
        boolean gravity = true;
        boolean slowWhenEmpty = true;
        boolean silent = false;
        final Vector derailedMod = new Vector(0.5, 0.5, 0.5);
        final Vector flyingMod = new Vector(0.95, 0.95, 0.95);
        final List<Entity> passengers = new ArrayList<>();
        Location lastTeleportLoc;
        Object[] lastTeleportFlags;
    }

    private static RideableMinecart stubCart(CartState state) {
        return (RideableMinecart) Proxy.newProxyInstance(
                RideableMinecart.class.getClassLoader(),
                new Class<?>[]{RideableMinecart.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> state.id;
                    case "isValid" -> true;
                    case "isDead" -> false;
                    case "getLocation" -> state.loc.clone();
                    case "getWorld" -> state.loc.getWorld();
                    case "getPassengers" -> new ArrayList<>(state.passengers);
                    case "removePassenger" -> {
                        if (args != null && args.length == 1 && args[0] instanceof Entity e) {
                            yield state.passengers.remove(e);
                        }
                        yield false;
                    }
                    case "addPassenger" -> {
                        if (args != null && args.length == 1 && args[0] instanceof Entity e && !state.passengers.contains(e)) {
                            state.passengers.add(e);
                            yield true;
                        }
                        yield false;
                    }
                    case "teleport" -> {
                        if (args != null && args.length >= 1 && args[0] instanceof Location l) {
                            state.lastTeleportLoc = l.clone();
                            state.loc = l.clone();
                        }
                        if (args != null && args.length >= 2 && args[1] instanceof Object[] flags) {
                            state.lastTeleportFlags = flags;
                        } else if (args != null && args.length >= 2 && args[1] != null) {
                            state.lastTeleportFlags = new Object[]{args[1]};
                        } else {
                            state.lastTeleportFlags = null;
                        }
                        yield true;
                    }
                    case "setVelocity" -> {
                        if (args != null && args.length == 1 && args[0] instanceof Vector v) {
                            state.velocity = v.clone();
                        }
                        yield null;
                    }
                    case "getVelocity" -> state.velocity.clone();
                    case "setMaxSpeed" -> {
                        if (args != null && args.length == 1 && args[0] instanceof Double d) state.maxSpeed = d;
                        yield null;
                    }
                    case "getMaxSpeed" -> state.maxSpeed;
                    case "hasGravity" -> state.gravity;
                    case "setGravity" -> {
                        if (args != null && args.length == 1 && args[0] instanceof Boolean b) state.gravity = b;
                        yield null;
                    }
                    case "isSlowWhenEmpty" -> state.slowWhenEmpty;
                    case "setSlowWhenEmpty" -> {
                        if (args != null && args.length == 1 && args[0] instanceof Boolean b) state.slowWhenEmpty = b;
                        yield null;
                    }
                    case "isSilent" -> state.silent;
                    case "setSilent" -> {
                        if (args != null && args.length == 1 && args[0] instanceof Boolean b) state.silent = b;
                        yield null;
                    }
                    case "getDerailedVelocityMod" -> state.derailedMod.clone();
                    case "setDerailedVelocityMod", "setFlyingVelocityMod" -> null;
                    case "getFlyingVelocityMod" -> state.flyingMod.clone();
                    case "equals" -> args != null && args.length == 1 && proxy == args[0];
                    case "hashCode" -> state.id.hashCode();
                    case "toString" -> "StubCart(" + state.id + ")";
                    default -> null;
                }
        );
    }

    private static Player stubPlayer(UUID uuid, String name, RideableMinecart vehicle) {
        return stubPlayer(uuid, name, vehicle, null);
    }

    private static Player stubPlayer(UUID uuid, String name, RideableMinecart vehicle, List<String> messages) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> uuid;
                    case "getName" -> name;
                    case "isOnline" -> true;
                    case "hasPermission" -> false;
                    case "getVehicle" -> vehicle;
                    case "isInsideVehicle" -> vehicle != null;
                    case "sendMessage" -> {
                        if (messages != null && args != null && args.length > 0) {
                            if (args[0] instanceof Component c) {
                                messages.add(PlainTextComponentSerializer.plainText().serialize(c));
                            } else if (args[0] != null) {
                                messages.add(String.valueOf(args[0]));
                            }
                        }
                        yield null;
                    }
                    case "sendActionBar", "playSound", "stopSound" -> null;
                    case "equals" -> args != null && args.length == 1 && proxy == args[0];
                    case "hashCode" -> uuid.hashCode();
                    case "toString" -> "StubPlayer(" + name + ")";
                    default -> null;
                }
        );
    }

    private static World stubWorld(String name) {
        final org.bukkit.block.Block[] blockRef = new org.bukkit.block.Block[1];
        blockRef[0] = (org.bukkit.block.Block) Proxy.newProxyInstance(
                org.bukkit.block.Block.class.getClassLoader(),
                new Class<?>[]{org.bukkit.block.Block.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getType" -> org.bukkit.Material.AIR;
                    case "getRelative" -> blockRef[0];
                    default -> null;
                }
        );
        org.bukkit.block.Block dummyBlock = blockRef[0];
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> name;
                    case "getPlayers" -> List.of();
                    case "isChunkLoaded" -> true;
                    case "getBlockAt" -> dummyBlock;
                    case "equals" -> args != null && args.length == 1 && proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "StubWorld(" + name + ")";
                    default -> null;
                }
        );
    }

    private static Server stubServer() {
        BukkitTask dummyTask = (BukkitTask) Proxy.newProxyInstance(
                BukkitTask.class.getClassLoader(),
                new Class<?>[]{BukkitTask.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getTaskId" -> 1;
                    case "isCancelled" -> false;
                    default -> null;
                }
        );
        BukkitScheduler scheduler = (BukkitScheduler) Proxy.newProxyInstance(
                BukkitScheduler.class.getClassLoader(),
                new Class<?>[]{BukkitScheduler.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "runTask", "runTaskLater", "runTaskTimer" -> dummyTask;
                    default -> null;
                }
        );
        return (Server) Proxy.newProxyInstance(
                Server.class.getClassLoader(),
                new Class<?>[]{Server.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getCurrentTick" -> 100;
                    case "getScheduler" -> scheduler;
                    default -> null;
                }
        );
    }

    private record TestEnv(
            AtrainPlugin plugin,
            StubEconomy economy,
            Stop stopA,
            Stop stopB,
            Stop stopC,
            Line line,
            World world
    ) {}

    private static TestEnv createEnv() throws Exception {
        Field f = Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        Unsafe unsafe = (Unsafe) f.get(null);

        AtrainPlugin plugin = (AtrainPlugin) unsafe.allocateInstance(AtrainPlugin.class);
        Server server = stubServer();
        setFieldIfPresent(plugin, org.bukkit.plugin.java.JavaPlugin.class, "server", server);

        World world = stubWorld("world");
        Stop stopA = new Stop("A", "A站", "world") {
            @Override
            public Location getRailLocation(TravelDirection direction) {
                return new Location(world, 0, 64, 0);
            }
        };
        Stop stopB = new Stop("B", "B站", "world") {
            @Override
            public Location getRailLocation(TravelDirection direction) {
                return new Location(world, 20, 64, 0);
            }
        };
        stopB.setFareMode(FareMode.FLAT);
        stopB.setFlatFare(15.0);
        Stop stopC = new Stop("C", "C站", "world") {
            @Override
            public Location getRailLocation(TravelDirection direction) {
                return new Location(world, 40, 64, 0);
            }
        };

        Line line = new Line("L1", "一號線");
        line.setStopIds(List.of("A", "B", "C"));
        stopA.setLineIds(List.of("L1"));
        stopB.setLineIds(List.of("L1"));
        stopC.setLineIds(List.of("L1"));

        ConfigManager cfg = new ConfigManager(plugin) {
            @Override public int getDefaultSegmentSeconds() { return 5; }
            @Override public boolean isTrainConsistEnabled() { return true; }
            @Override public int getTrainConsistMaxCars() { return 4; }
            @Override public double getTrainConsistCarSpacing() { return 1.4; }
            @Override public boolean isCinematicTransitEnabled() { return true; }
            @Override public boolean isCinematicSoundEnabled() { return false; }
            @Override public boolean isCinematicCountdownEnabled() { return false; }
            @Override public boolean isEconomyPayStationOwner() { return false; }
        };

        LanguageManager lang = new LanguageManager(plugin) {
            @Override
            public String get(Player player, String key, Map<String, String> placeholders) {
                return key;
            }
        };

        StopManager stopMgr = new StopManager(plugin) {
            private final Map<String, Stop> map = Map.of("A", stopA, "B", stopB, "C", stopC);
            @Override
            public Stop getStop(String id) {
                return id != null ? map.get(id) : null;
            }
        };

        LineManager lineMgr = new LineManager(plugin) {
            @Override
            public Line getLine(String id) {
                return "L1".equals(id) ? line : null;
            }
        };

        RouteManager routeMgr = (RouteManager) unsafe.allocateInstance(RouteManager.class);
        setField(routeMgr, RouteManager.class, "routes", new HashMap<>());
        StubEconomy economy = new StubEconomy();
        FareService fareService = new FareService((from, to) -> null, economy);
        CartSpawnManager spawnMgr = new CartSpawnManager(plugin);
        CinematicTransitManager cinematicMgr = new CinematicTransitManager(plugin);

        setField(plugin, AtrainPlugin.class, "configManager", cfg);
        setField(plugin, AtrainPlugin.class, "languageManager", lang);
        setField(plugin, AtrainPlugin.class, "stopManager", stopMgr);
        setField(plugin, AtrainPlugin.class, "lineManager", lineMgr);
        setField(plugin, AtrainPlugin.class, "routeManager", routeMgr);
        setField(plugin, AtrainPlugin.class, "fareService", fareService);
        setField(plugin, AtrainPlugin.class, "cartSpawnManager", spawnMgr);
        setField(plugin, AtrainPlugin.class, "cinematicTransitManager", cinematicMgr);

        return new TestEnv(plugin, economy, stopA, stopB, stopC, line, world);
    }

    private static void setField(Object target, Class<?> clazz, String name, Object value) throws Exception {
        Field f = clazz.getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static void setFieldIfPresent(Object target, Class<?> clazz, String name, Object value) {
        try {
            setField(target, clazz, name, value);
        } catch (Exception ignored) {}
    }

    @SuppressWarnings("unchecked")
    private static <T> T getField(Object target, Class<?> clazz, String name) throws Exception {
        Field f = clazz.getDeclaredField(name);
        f.setAccessible(true);
        return (T) f.get(target);
    }

    @Test
    @DisplayName("中途停靠站續乘應再次扣款，且停靠期間剛驗票上車者不得重複扣款")
    void testContinuingRideChargeAndNoDoubleCharge() throws Exception {
        TestEnv env = createEnv();

        CartState cart1State = new CartState();
        cart1State.loc = new Location(env.world, 0, 64, 0);
        RideableMinecart cart1 = stubCart(cart1State);

        CartState cart2State = new CartState();
        cart2State.loc = new Location(env.world, 18.6, 64, 0);
        RideableMinecart cart2 = stubCart(cart2State);

        UUID p1Id = UUID.randomUUID();
        UUID p2Id = UUID.randomUUID();
        env.economy.setBalance(p1Id, 50.0);
        env.economy.setBalance(p2Id, 50.0);
        Player p1 = stubPlayer(p1Id, "P1", cart1);
        Player p2 = stubPlayer(p2Id, "P2", cart2);
        cart1State.passengers.add(p1);

        CinematicTransitTask task = new CinematicTransitTask(
                env.plugin, cart1, p1, env.stopA, env.line, TravelDirection.FORWARD);
        // 模擬抵達 B 站：清空 A 站已付費名單
        task.beginMove();
        task.arrive();
        assertTrue(task.getPaidPassengersAtCurrentStop().isEmpty());

        // 模擬 P2 在 B 站 DWELLING 期間連掛/坐上空車並已通過進站驗票
        cart2State.passengers.add(p2);
        task.attachCar(cart2, p2, 20);
        assertTrue(task.getPaidPassengersAtCurrentStop().contains(p2Id));

        // 從 B 站發車前往 C 站：P1 應被續乘扣款 15 元，P2 已有當站驗票記錄不應重複扣款
        task.beginMove();
        assertEquals(CinematicTransitTask.Phase.MOVING, task.getPhase());
        assertEquals(35.0, env.economy.balanceOf(p1Id), 1e-6);
        assertEquals(50.0, env.economy.balanceOf(p2Id), 1e-6);
        assertTrue(cart1State.passengers.contains(p1));
        assertTrue(cart2State.passengers.contains(p2));
    }

    @Test
    @DisplayName("續乘餘額不足僅踢下該單一乘客，不影響其他已付費乘客")
    void testInsufficientFundsEjectsOnlyUnpaidPassenger() throws Exception {
        TestEnv env = createEnv();

        CartState cart1State = new CartState();
        cart1State.loc = new Location(env.world, 0, 64, 0);
        RideableMinecart cart1 = stubCart(cart1State);

        CartState cart2State = new CartState();
        cart2State.loc = new Location(env.world, -1.4, 64, 0);
        RideableMinecart cart2 = stubCart(cart2State);

        UUID richId = UUID.randomUUID();
        UUID poorId = UUID.randomUUID();
        env.economy.setBalance(richId, 50.0);
        env.economy.setBalance(poorId, 5.0);
        Player rich = stubPlayer(richId, "Rich", cart1);
        Player poor = stubPlayer(poorId, "Poor", cart2);
        cart1State.passengers.add(rich);
        cart2State.passengers.add(poor);

        CinematicTransitTask task = new CinematicTransitTask(
                env.plugin, cart1, rich, env.stopA, env.line, TravelDirection.FORWARD);
        task.attachCar(cart2, poor, 20);

        // 抵達 B 站後皆須於 B->C 續乘驗票
        task.beginMove();
        task.arrive();
        task.beginMove();

        assertEquals(CinematicTransitTask.Phase.MOVING, task.getPhase());
        assertFalse(task.isCancelled());
        assertTrue(cart1State.passengers.contains(rich));
        assertFalse(cart2State.passengers.contains(poor));
        assertEquals(35.0, env.economy.balanceOf(richId), 1e-6);
        assertEquals(5.0, env.economy.balanceOf(poorId), 1e-6);
    }

    @Test
    @DisplayName("全車續乘驗票失敗時應取消任務、不發車且不扣款")
    void testAllPassengersFailContinuingRideCancelsTask() throws Exception {
        TestEnv env = createEnv();

        CartState cartState = new CartState();
        cartState.loc = new Location(env.world, 0, 64, 0);
        RideableMinecart cart = stubCart(cartState);

        UUID poorId = UUID.randomUUID();
        env.economy.setBalance(poorId, 5.0);
        Player poor = stubPlayer(poorId, "Poor", cart);
        cartState.passengers.add(poor);

        CinematicTransitTask task = new CinematicTransitTask(
                env.plugin, cart, poor, env.stopA, env.line, TravelDirection.FORWARD);
        task.beginMove();
        task.arrive();

        task.beginMove();
        assertTrue(task.isCancelled());
        assertFalse(cartState.passengers.contains(poor));
        assertEquals(5.0, env.economy.balanceOf(poorId), 1e-6);
    }

    @Test
    @DisplayName("終點站（無下一站）發車檢查應免扣款並正常結束")
    void testTerminusDoesNotCharge() throws Exception {
        TestEnv env = createEnv();

        CartState cartState = new CartState();
        cartState.loc = new Location(env.world, 20, 64, 0);
        RideableMinecart cart = stubCart(cartState);

        UUID pId = UUID.randomUUID();
        env.economy.setBalance(pId, 50.0);
        Player p = stubPlayer(pId, "P", cart);
        cartState.passengers.add(p);

        // 即使終點站 C 本身有設定票價，終點站發車檢查仍應免扣款
        env.stopC.setFareMode(FareMode.FLAT);
        env.stopC.setFlatFare(15.0);

        // B -> C，抵達 C（終點站）後 targetStopId 為 null
        CinematicTransitTask task = new CinematicTransitTask(
                env.plugin, cart, p, env.stopB, env.line, TravelDirection.FORWARD);
        task.beginMove(); // B 站剛上車已於 paidPassengersAtCurrentStop，不重複扣款
        task.arrive();    // 到達 C，清空 paidPassengersAtCurrentStop，且 targetStopId = null
        task.beginMove(); // 終點站不應扣款

        assertTrue(task.isCancelled());
        assertEquals(50.0, env.economy.balanceOf(pId), 1e-6);
    }

    @Test
    @DisplayName("VehicleListener.isSameTrainGroup 應識別同編組車廂與乘客並放行非同組實體")
    void testSameTrainGroupCollisionDetection() throws Exception {
        TestEnv env = createEnv();
        CinematicTransitManager mgr = env.plugin.getCinematicTransitManager();

        CartState c1State = new CartState();
        c1State.loc = new Location(env.world, 0, 64, 0);
        RideableMinecart c1 = stubCart(c1State);

        CartState c2State = new CartState();
        c2State.loc = new Location(env.world, -1.4, 64, 0);
        RideableMinecart c2 = stubCart(c2State);

        CartState outsiderCartState = new CartState();
        outsiderCartState.loc = new Location(env.world, 5, 64, 0);
        RideableMinecart outsiderCart = stubCart(outsiderCartState);

        Player p1 = stubPlayer(UUID.randomUUID(), "P1", c1);
        Player p2 = stubPlayer(UUID.randomUUID(), "P2", c2);
        Player outsider = stubPlayer(UUID.randomUUID(), "Outsider", outsiderCart);
        c1State.passengers.add(p1);
        c2State.passengers.add(p2);

        CinematicTransitTask task = new CinematicTransitTask(
                env.plugin, c1, p1, env.stopA, env.line, TravelDirection.FORWARD);
        task.attachCar(c2, p2, 20);

        Map<UUID, CinematicTransitTask> cartToTask = getField(mgr, CinematicTransitManager.class, "cartToTask");
        cartToTask.put(c1.getUniqueId(), task);
        cartToTask.put(c2.getUniqueId(), task);

        VehicleListener listener = new VehicleListener(env.plugin);
        assertTrue(listener.isSameTrainGroup(c1, c2));
        assertTrue(listener.isSameTrainGroup(c1, p2));
        assertFalse(listener.isSameTrainGroup(c1, outsiderCart));
        assertFalse(listener.isSameTrainGroup(c1, outsider));
    }

    @Test
    @DisplayName("CinematicTransitTask.tick 每 tick 應以 RETAIN_PASSENGERS 精準導引、保留朝向且平軌無 Y 軸抖動")
    @SuppressWarnings({"deprecation", "removal"})
    void testTickPreservesYawPitchAndPreventsReverseVelocity() throws Exception {
        TestEnv env = createEnv();

        CartState cartState = new CartState();
        cartState.loc = new Location(env.world, 0, 64.0625, 0, 135.0f, -10.0f);
        RideableMinecart cart = stubCart(cartState);
        Player p = stubPlayer(UUID.randomUUID(), "P", cart);
        cartState.passengers.add(p);

        CinematicTransitTask task = new CinematicTransitTask(
                env.plugin, cart, p, env.stopA, env.line, TravelDirection.FORWARD);
        task.beginMove();

        // 1. 第一 tick 即應透過 RETAIN_PASSENGERS 傳送精準對齊路徑，保留原車朝向且無 Y 軸下壓抖動
        task.tick();
        assertNotNull(cartState.lastTeleportLoc, "每 tick 應精準導引傳送至目標軌道位置");
        assertEquals(135.0f, cartState.lastTeleportLoc.getYaw(), 1e-4f);
        assertEquals(-10.0f, cartState.lastTeleportLoc.getPitch(), 1e-4f);
        assertNotNull(cartState.lastTeleportFlags);
        assertEquals(TeleportFlag.EntityState.RETAIN_PASSENGERS, cartState.lastTeleportFlags[0]);
        assertEquals(0.0, cartState.velocity.lengthSquared(), 1e-6, "導引期間應歸零原版物理速度避免前後回彈");
        assertEquals(0.0, cartState.maxSpeed, 1e-6, "導引期間應鎖定原版物理 maxSpeed 為 0");

        // 2. 模擬進站前彎道微偏（< 1.2 格），仍應精準傳送修正，不會因低於門檻而卡在彎道
        cartState.lastTeleportLoc = null;
        cartState.lastTeleportFlags = null;
        cartState.loc = new Location(env.world, cartState.loc.getX() - 0.35, 64.0625, 0.35, 135.0f, -10.0f);
        task.tick();
        assertNotNull(cartState.lastTeleportLoc, "進站前微小偏差亦應即時傳送修正，避免卡在彎道");
        assertEquals(TeleportFlag.EntityState.RETAIN_PASSENGERS, cartState.lastTeleportFlags[0]);

        // 3. 到站停靠時應保留乘客傳送至月台
        cartState.lastTeleportLoc = null;
        cartState.lastTeleportFlags = null;
        task.arrive();
        assertNotNull(cartState.lastTeleportLoc, "到站時應強制傳送對齊月台");
        assertNotNull(cartState.lastTeleportFlags);
        assertEquals(TeleportFlag.EntityState.RETAIN_PASSENGERS, cartState.lastTeleportFlags[0]);
    }

    @Test
    @DisplayName("導引行駛應靜音原版礦車並在結束時恢復原狀")
    void testMovingSoundSilencesCartAndRestoresOnCancel() throws Exception {
        TestEnv env = createEnv();
        CartState cartState = new CartState();
        cartState.loc = new Location(env.world, 0.5, 64.0625, 0.5, 90.0f, 0.0f);
        RideableMinecart cart = stubCart(cartState);
        Player p = stubPlayer(UUID.randomUUID(), "Rider", cart);
        cartState.passengers.add(p);

        CinematicTransitTask task = new CinematicTransitTask(
                env.plugin, cart, p, env.stopA, env.line, TravelDirection.FORWARD);
        task.beginMove();
        assertTrue(cartState.silent, "導引移動期間應靜音原版礦車以免音效衝突");

        task.cancel();
        assertFalse(cartState.silent, "導引取消後應恢復礦車原本靜音狀態");
    }

    @Test
    @DisplayName("停靠駐留期間若車廂遭碰撞位移應自動鎖回停靠點")
    void testDwellingPinsCartPositionWhenNudged() throws Exception {
        TestEnv env = createEnv();
        CartState cartState = new CartState();
        Location stopLoc = new Location(env.world, 10.5, 64.0625, 0.5, 0.0f, 0.0f);
        cartState.loc = stopLoc.clone();
        RideableMinecart cart = stubCart(cartState);
        Player p = stubPlayer(UUID.randomUUID(), "Rider", cart);
        cartState.passengers.add(p);

        CinematicTransitTask task = new CinematicTransitTask(
                env.plugin, cart, p, env.stopA, env.line, TravelDirection.FORWARD);
        task.beginDwell(80);

        // 模擬停靠期間尾車/頭車因撞到方塊被往後彈開
        cartState.lastTeleportLoc = null;
        cartState.loc = new Location(env.world, 9.8, 64.0625, 0.5, 0.0f, 0.0f);
        task.tick();

        assertNotNull(cartState.lastTeleportLoc, "停靠期間位移超過門檻應自動拉回駐留座標");
        assertEquals(stopLoc.getX(), cartState.lastTeleportLoc.getX(), 1e-6);
    }

    @Test
    @DisplayName("續乘驗票應對付費乘客與站主本人發送對應提示訊息")
    void testContinuingRideSendsChargeAndOwnerFreeNotices() throws Exception {
        TestEnv env = createEnv();
        UUID ownerId = UUID.randomUUID();
        UUID riderId = UUID.randomUUID();
        env.stopB.setOwnerUuid(ownerId);
        env.economy.setBalance(riderId, 50.0);

        List<String> riderMessages = new ArrayList<>();
        List<String> ownerMessages = new ArrayList<>();
        Player rider = stubPlayer(riderId, "Rider", null, riderMessages);
        Player owner = stubPlayer(ownerId, "Owner", null, ownerMessages);

        assertTrue(env.plugin.getCartSpawnManager().verifyAndChargeContinuingRide(rider, env.stopB, env.stopC));
        assertTrue(riderMessages.stream().anyMatch(m -> m.contains("續乘經過") && m.contains("B站") && m.contains("15.00")),
                "一般乘客續乘應收到扣款提示：" + riderMessages);

        assertTrue(env.plugin.getCartSpawnManager().verifyAndChargeContinuingRide(owner, env.stopB, env.stopC));
        assertTrue(ownerMessages.stream().anyMatch(m -> m.contains("續乘經過您的車站") && m.contains("B站") && m.contains("免收車資")),
                "站主本人續乘應收到免收車資提示：" + ownerMessages);
    }
}
