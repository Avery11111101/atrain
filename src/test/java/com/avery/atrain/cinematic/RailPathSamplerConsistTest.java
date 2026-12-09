package com.avery.atrain.cinematic;

import com.avery.atrain.model.Stop;
import com.avery.atrain.model.TravelDirection;
import com.avery.atrain.util.RailPathSampler;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Rail;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class RailPathSamplerConsistTest {

    private static final double EPS = 1e-6;

    /** 建立輕量級 World 代理，避免無伺服器環境呼叫 Location#distance 或 isChunkLoaded 失敗 */
    private static World createStubWorld(String name) {
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> name;
                    case "isChunkLoaded" -> false;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "StubWorld(" + name + ")";
                    default -> throw new UnsupportedOperationException("Unstubbed World method: " + method.getName());
                });
    }

    @Test
    @DisplayName("測試 RailPathSampler.totalLength 計算直行與轉彎路徑總長")
    void testTotalLength() {
        World world = createStubWorld("consist_test");
        assertEquals(0.0, RailPathSampler.totalLength(null), EPS);
        assertEquals(0.0, RailPathSampler.totalLength(List.of()), EPS);
        assertEquals(0.0, RailPathSampler.totalLength(List.of(new Location(world, 0, 64, 0))), EPS);

        List<Location> lPath = List.of(
                new Location(world, 0, 64, 0),
                new Location(world, 6, 64, 0),
                new Location(world, 6, 64, 8)
        );
        assertEquals(14.0, RailPathSampler.totalLength(lPath), EPS);
    }

    @Test
    @DisplayName("測試正距離內插與超過總長時鉗制於終點")
    void testPositiveInterpolationAndClamp() {
        World world = createStubWorld("consist_test");
        List<Location> lPath = List.of(
                new Location(world, 0, 64, 0),
                new Location(world, 6, 64, 0),
                new Location(world, 6, 64, 8)
        );

        // 第一段中點 (d = 3.0)
        Location midFirst = RailPathSampler.sampleAtDistance(lPath, 3.0);
        assertNotNull(midFirst);
        assertEquals(3.0, midFirst.getX(), EPS);
        assertEquals(64.0, midFirst.getY(), EPS);
        assertEquals(0.0, midFirst.getZ(), EPS);
        assertEquals(1.0, midFirst.getDirection().getX(), EPS);
        assertEquals(0.0, midFirst.getDirection().getZ(), EPS);

        // 第二段中點 (d = 6.0 + 4.0 = 10.0)
        Location midSecond = RailPathSampler.sampleAtDistance(lPath, 10.0);
        assertNotNull(midSecond);
        assertEquals(6.0, midSecond.getX(), EPS);
        assertEquals(64.0, midSecond.getY(), EPS);
        assertEquals(4.0, midSecond.getZ(), EPS);
        assertEquals(0.0, midSecond.getDirection().getX(), EPS);
        assertEquals(1.0, midSecond.getDirection().getZ(), EPS);

        // 超過總長應鉗制於終點 (6, 64, 8)
        Location atEnd = RailPathSampler.sampleAtDistance(lPath, 14.0);
        Location beyondEnd = RailPathSampler.sampleAtDistance(lPath, 42.0);
        assertNotNull(atEnd);
        assertNotNull(beyondEnd);
        assertEquals(6.0, atEnd.getX(), EPS);
        assertEquals(8.0, atEnd.getZ(), EPS);
        assertEquals(6.0, beyondEnd.getX(), EPS);
        assertEquals(64.0, beyondEnd.getY(), EPS);
        assertEquals(8.0, beyondEnd.getZ(), EPS);
    }

    @Test
    @DisplayName("測試負距離外推 (-1.4, -2.8, -4.2) 保持精確 1.4 格間距且不重疊")
    void testNegativeExtrapolationConsistSpacing() {
        World world = createStubWorld("consist_test");
        List<Location> path = List.of(
                new Location(world, 10.5, 64.0, 20.5),
                new Location(world, 20.5, 64.0, 20.5),
                new Location(world, 20.5, 64.0, 30.5)
        );
        verifyTrailingConsistCars(path, 1.4, new Vector(1.0, 0.0, 0.0));
    }

    @Test
    @DisplayName("測試斜向起點切線之負距離外推保持 1.4 格間距並與起點切線方向相反")
    void testDiagonalNegativeExtrapolation() {
        World world = createStubWorld("consist_test");
        List<Location> diagonalPath = List.of(
                new Location(world, 0.0, 64.0, 0.0),
                new Location(world, 3.0, 64.0, 4.0),
                new Location(world, 8.0, 64.0, 4.0)
        );
        verifyTrailingConsistCars(diagonalPath, 1.4, new Vector(0.6, 0.0, 0.8));
    }

    private void verifyTrailingConsistCars(List<Location> path, double spacing, Vector expectedStartTangent) {
        Location[] cars = new Location[]{
                RailPathSampler.sampleAtDistance(path, 0.0),
                RailPathSampler.sampleAtDistance(path, -spacing),
                RailPathSampler.sampleAtDistance(path, -2.0 * spacing),
                RailPathSampler.sampleAtDistance(path, -3.0 * spacing)
        };

        for (Location car : cars) {
            assertNotNull(car);
        }

        // 相鄰車廂間距皆為 1.4 格，且頭車到第 k 節距離為 k * 1.4
        for (int i = 0; i < cars.length - 1; i++) {
            assertEquals(spacing, cars[i].distance(cars[i + 1]), EPS,
                    "相鄰車廂間距應等於 " + spacing);
        }
        for (int i = 1; i < cars.length; i++) {
            assertEquals(i * spacing, cars[0].distance(cars[i]), EPS,
                    "第 " + (i + 1) + " 節與頭車距離應為 " + (i * spacing));

            Vector offsetFromHead = cars[i].toVector().subtract(cars[0].toVector());
            assertEquals(-i * spacing, offsetFromHead.dot(expectedStartTangent), EPS,
                    "外推位移應精準沿起點切線反方向");
            Vector unitOffset = offsetFromHead.clone().normalize();
            assertEquals(-expectedStartTangent.getX(), unitOffset.getX(), EPS);
            assertEquals(0.0, unitOffset.getY(), EPS);
            assertEquals(-expectedStartTangent.getZ(), unitOffset.getZ(), EPS);
        }

        // 任兩節車廂座標不重疊
        for (int i = 0; i < cars.length; i++) {
            for (int j = i + 1; j < cars.length; j++) {
                assertTrue(cars[i].distance(cars[j]) >= spacing - EPS,
                        "第 " + (i + 1) + " 與第 " + (j + 1) + " 節車廂不得重疊");
            }
        }
    }

    @Test
    @DisplayName("測試進站前 90 度彎道可延伸至長月台最後一格金磚最前端")
    void testExtendToPlatformEndFollowsCurveToFrontmostGoldBlock() {
        Map<String, Material> types = new HashMap<>();
        Map<String, Rail.Shape> shapes = new HashMap<>();
        World[] worldRef = new World[1];

        class Helper {
            String key(int x, int y, int z) {
                return x + "," + y + "," + z;
            }

            void putRail(int x, int y, int z, Material mat, Rail.Shape shape) {
                String k = key(x, y, z);
                types.put(k, mat);
                shapes.put(k, shape);
            }

            Block blockAt(int x, int y, int z) {
                String k = key(x, y, z);
                Material mat = types.getOrDefault(k, Material.AIR);
                Rail.Shape shape = shapes.get(k);
                BlockData data = shape == null ? null : (BlockData) Proxy.newProxyInstance(
                        Rail.class.getClassLoader(),
                        new Class<?>[]{Rail.class},
                        (proxy, method, args) -> switch (method.getName()) {
                            case "getShape" -> shape;
                            case "getMaterial" -> mat;
                            default -> throw new UnsupportedOperationException("Unstubbed Rail method: " + method.getName());
                        });
                return (Block) Proxy.newProxyInstance(
                        Block.class.getClassLoader(),
                        new Class<?>[]{Block.class},
                        (proxy, method, args) -> switch (method.getName()) {
                            case "getX" -> x;
                            case "getY" -> y;
                            case "getZ" -> z;
                            case "getWorld" -> worldRef[0];
                            case "getType" -> mat;
                            case "getBlockData" -> data;
                            case "getRelative" -> {
                                if (args.length == 1 && args[0] instanceof BlockFace face) {
                                    yield blockAt(x + face.getModX(), y + face.getModY(), z + face.getModZ());
                                }
                                yield blockAt(x + ((Number) args[0]).intValue(), y + ((Number) args[1]).intValue(), z + ((Number) args[2]).intValue());
                            }
                            case "equals" -> {
                                if (!(args[0] instanceof Block other)) yield false;
                                yield other.getX() == x && other.getY() == y && other.getZ() == z;
                            }
                            case "hashCode" -> k.hashCode();
                            default -> throw new UnsupportedOperationException("Unstubbed Block method: " + method.getName());
                        });
            }
        }
        Helper h = new Helper();
        worldRef[0] = (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> "curve_platform";
                    case "isChunkLoaded" -> true;
                    case "getBlockAt" -> {
                        if (args.length == 3) {
                            yield h.blockAt(((Number) args[0]).intValue(), ((Number) args[1]).intValue(), ((Number) args[2]).intValue());
                        }
                        Location loc = (Location) args[0];
                        yield h.blockAt(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ());
                    }
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> throw new UnsupportedOperationException("Unstubbed World method: " + method.getName());
                });
        World world = worldRef[0];

        // 進站路徑從 +Z 往 -Z 行駛，於 (0, 64, 0) 進行 90 度彎道轉向 +X 進入 20 格金磚月台
        h.putRail(0, 64, 2, Material.POWERED_RAIL, Rail.Shape.NORTH_SOUTH);
        h.putRail(0, 64, 1, Material.POWERED_RAIL, Rail.Shape.NORTH_SOUTH);
        h.putRail(0, 64, 0, Material.RAIL, Rail.Shape.SOUTH_EAST);
        Stop stop = new Stop("test_stop", "Test Stop", "curve_platform");
        for (int x = 1; x <= 20; x++) {
            h.putRail(x, 64, 0, Material.POWERED_RAIL, Rail.Shape.EAST_WEST);
            stop.addGoldBlock(x, 63, 0);
        }

        List<Location> approachPath = List.of(
                new Location(world, 0.5, 64.0, 2.5),
                new Location(world, 0.5, 64.0, 1.5),
                new Location(world, 0.5, 64.0, 0.5)
        );
        List<Location> extended = RailPathSampler.extendToPlatformEnd(approachPath, stop);
        assertNotNull(extended);
        Location headEnd = extended.get(extended.size() - 1);
        assertTrue(headEnd.getX() >= 20.8, "頭車應延伸至最後一格金磚前緣 (>=20.8)，實際為 " + headEnd.getX());
        assertEquals(0.5, headEnd.getZ(), 0.05);
        assertTrue(stop.containsRail(headEnd), "頭車停靠終點必須仍在月台金磚範圍內");

        double total = RailPathSampler.totalLength(extended);
        Location trailingCar = RailPathSampler.sampleAtDistance(extended, total - 1.4);
        assertNotNull(trailingCar);
        assertTrue(stop.containsRail(trailingCar), "第二節車廂應接續停在月台金磚內");
    }

    @Test
    @DisplayName("測試單顆金磚月台：單輛與多輛列車停靠時整列正中間皆對齊金磚正中間")
    void testCenteredStopOnSingleGoldBlock() {
        TestRailWorld w = new TestRailWorld("single_gold_platform");
        for (int x = 0; x <= 20; x++) {
            w.putRail(x, 64, 0, Material.POWERED_RAIL, Rail.Shape.EAST_WEST);
        }
        Stop stop = new Stop("s1", "Single Gold", "single_gold_platform");
        stop.addGoldBlock(10, 63, 0);

        List<Location> approach = List.of(
                new Location(w.world, 0.5, 64.0, 0.5),
                new Location(w.world, 10.5, 64.0, 0.5)
        );
        RailPathSampler.PlatformStopTarget target = RailPathSampler.buildArrivalPlatformPath(
                approach, stop, TravelDirection.FORWARD, 8.0);

        Location centerLoc = RailPathSampler.sampleAtDistance(target.path(), target.centerDistance());
        assertNotNull(centerLoc);
        assertEquals(10.5, centerLoc.getX(), 0.05, "單顆金磚中心應位於 10.5");

        double spacing = 1.4;
        for (int carCount = 1; carCount <= 4; carCount++) {
            double headDist = CinematicTransitTask.computeCenteredHeadDistance(
                    target.centerDistance(), carCount, spacing, target.totalLength());
            Location head = RailPathSampler.sampleAtDistance(target.path(), headDist);
            Location tail = RailPathSampler.sampleAtDistance(target.path(), headDist - (carCount - 1) * spacing);
            assertNotNull(head);
            assertNotNull(tail);
            double midX = (head.getX() + tail.getX()) * 0.5;
            assertEquals(10.5, midX, 0.05,
                    carCount + " 輛編組的正中間應精準停在金磚中心 10.5");
        }
    }

    @Test
    @DisplayName("測試多顆金磚月台與獨立回程金磚：各自正中間停靠在對應方向金磚區段中心")
    void testCenteredStopOnMultiGoldAndSeparateReturnPlatform() {
        TestRailWorld w = new TestRailWorld("multi_gold_platform");
        for (int x = 0; x <= 25; x++) {
            w.putRail(x, 64, 0, Material.POWERED_RAIL, Rail.Shape.EAST_WEST);
            w.putRail(x, 64, 4, Material.POWERED_RAIL, Rail.Shape.EAST_WEST);
        }
        Stop stop = new Stop("s2", "Multi Gold", "multi_gold_platform");
        // 去程月台：5 顆金磚 x=10..14（中心 12.5）
        for (int x = 10; x <= 14; x++) {
            stop.addGoldBlock(x, 63, 0);
        }
        // 回程獨立月台：4 顆金磚 x=8..11（中心 10.0）
        for (int x = 8; x <= 11; x++) {
            stop.addGoldBlock(x, 63, 4);
            stop.addReturnGoldKey(x + ",63,4");
        }

        List<Location> forwardApproach = List.of(
                new Location(w.world, 0.5, 64.0, 0.5),
                new Location(w.world, 10.5, 64.0, 0.5)
        );
        RailPathSampler.PlatformStopTarget fwdTarget = RailPathSampler.buildArrivalPlatformPath(
                forwardApproach, stop, TravelDirection.FORWARD, 8.0);
        Location fwdCenter = RailPathSampler.sampleAtDistance(fwdTarget.path(), fwdTarget.centerDistance());
        assertNotNull(fwdCenter);
        assertEquals(12.5, fwdCenter.getX(), 0.05, "去程 5 顆金磚中心應在 12.5");

        double spacing = 1.4;
        double fwdHead3 = CinematicTransitTask.computeCenteredHeadDistance(
                fwdTarget.centerDistance(), 3, spacing, fwdTarget.totalLength());
        Location fwdMid3 = RailPathSampler.sampleAtDistance(fwdTarget.path(), fwdHead3 - spacing);
        assertNotNull(fwdMid3);
        assertEquals(12.5, fwdMid3.getX(), 0.05, "3 輛編組第 2 輛車應在去程金磚中心 12.5");

        // 回程由 +X 往 -X 進站
        List<Location> returnApproach = List.of(
                new Location(w.world, 20.5, 64.0, 4.5),
                new Location(w.world, 11.5, 64.0, 4.5)
        );
        RailPathSampler.PlatformStopTarget retTarget = RailPathSampler.buildArrivalPlatformPath(
                returnApproach, stop, TravelDirection.REVERSE, 8.0);
        Location retCenter = RailPathSampler.sampleAtDistance(retTarget.path(), retTarget.centerDistance());
        assertNotNull(retCenter);
        assertEquals(10.0, retCenter.getX(), 0.05, "回程 4 顆金磚中心應在 10.0");
        assertEquals(4.5, retCenter.getZ(), 0.05);
    }

    @Test
    @DisplayName("測試出發站第一顆金磚位於最前端時：仍能向後掃描全月台金磚並讓兩輛車居中停靠")
    void testPlatformSpanPathCentersWhenGoldKeyIsAtFrontEnd() {
        TestRailWorld w = new TestRailWorld("front_gold_platform");
        for (int x = 0; x <= 25; x++) {
            w.putRail(x, 64, 0, Material.POWERED_RAIL, Rail.Shape.EAST_WEST);
        }
        Stop stop = new Stop("s_front", "Front Key Stop", "front_gold_platform");
        // 故意先加入最前端金磚 x=14，再加入 x=13..10（模擬停靠點取到最前端金磚的狀況）
        for (int x = 14; x >= 10; x--) {
            stop.addGoldBlock(x, 63, 0);
        }

        // 模擬 betweenStops 從最前端金磚 x=14.5 出發往 +X 開往下一站
        List<Location> departOnly = List.of(
                new Location(w.world, 14.5, 64.0, 0.5),
                new Location(w.world, 25.5, 64.0, 0.5)
        );
        RailPathSampler.PlatformStopTarget spanTarget = RailPathSampler.buildPlatformSpanFromDepartPath(
                departOnly, stop, TravelDirection.FORWARD, 8.0);

        Location centerLoc = RailPathSampler.sampleAtDistance(spanTarget.path(), spanTarget.centerDistance());
        assertNotNull(centerLoc);
        assertEquals(12.5, centerLoc.getX(), 0.05, "應向後掃描完整 5 顆金磚 (10..14) 並居中於 12.5");

        double spacing = 1.4;
        double headDist = CinematicTransitTask.computeCenteredHeadDistance(
                spanTarget.centerDistance(), 2, spacing, spanTarget.totalLength());
        Location head = RailPathSampler.sampleAtDistance(spanTarget.path(), headDist);
        Location tail = RailPathSampler.sampleAtDistance(spanTarget.path(), headDist - spacing);
        assertNotNull(head);
        assertNotNull(tail);
        assertEquals(12.5, (head.getX() + tail.getX()) * 0.5, 0.05, "兩輛車正中間應位於 12.5");
        assertTrue(stop.containsRail(head), "車頭應留在金磚月台內，不應凸出至金磚外");
        assertTrue(stop.containsRail(tail), "車尾應留在金磚月台內");

        // 驗證發車時 alignPathStart 能從置中後的車頭位置 (13.2) 平順銜接回 departOnly 起點 (14.5)
        List<Location> aligned = RailPathSampler.alignPathStart(departOnly, head, stop);
        assertEquals(head.getX(), aligned.get(0).getX(), 0.05, "發車起點應銜接至實際車頭位置");
    }

    @Test
    @DisplayName("測試發車時目標站點區塊尚未載入：仍能依該方向金磚座標推算正中間停靠點，避免停在首顆進站金磚")
    void testArrivalCentersEvenWhenDestinationChunkUnloaded() {
        TestRailWorld w = new TestRailWorld("unloaded_dest_world");
        w.chunkLoaded = false;
        Stop stop = new Stop("s_unloaded", "Unloaded Dest", "unloaded_dest_world");
        // 模擬目標站有 7 顆金磚 x=100..106（正中間 103.5），列車從 x=200 (-X) 進站至首顆 x=106.5
        for (int x = 100; x <= 106; x++) {
            stop.addGoldBlock(x, 63, 0);
        }

        List<Location> approach = List.of(
                new Location(w.world, 200.5, 64.0, 0.5),
                new Location(w.world, 106.5, 64.0, 0.5)
        );
        RailPathSampler.PlatformStopTarget target = RailPathSampler.buildArrivalPlatformPath(
                approach, stop, TravelDirection.FORWARD, 8.0);

        Location center = RailPathSampler.sampleAtDistance(target.path(), target.centerDistance());
        assertNotNull(center);
        assertEquals(103.5, center.getX(), 0.35,
                "目標區塊未載入時仍應推算至整排金磚正中間 (~103.5)，而非停在首顆 106.5");

        double spacing = 1.4;
        double headDist = CinematicTransitTask.computeCenteredHeadDistance(
                target.centerDistance(), 2, spacing, target.totalLength());
        Location head = RailPathSampler.sampleAtDistance(target.path(), headDist);
        Location tail = RailPathSampler.sampleAtDistance(target.path(), headDist - spacing);
        assertNotNull(head);
        assertNotNull(tail);
        assertEquals(103.5, (head.getX() + tail.getX()) * 0.5, 0.35, "兩輛車正中間應位於金磚中心 ~103.5");
    }

    private static final class TestRailWorld {
        final Map<String, Material> types = new HashMap<>();
        final Map<String, Rail.Shape> shapes = new HashMap<>();
        final World world;
        boolean chunkLoaded = true;

        TestRailWorld(String name) {
            World[] ref = new World[1];
            ref[0] = (World) Proxy.newProxyInstance(
                    World.class.getClassLoader(),
                    new Class<?>[]{World.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getName" -> name;
                        case "isChunkLoaded" -> chunkLoaded;
                        case "getBlockAt" -> {
                            if (args.length == 3) {
                                yield blockAt(((Number) args[0]).intValue(), ((Number) args[1]).intValue(), ((Number) args[2]).intValue(), ref[0]);
                            }
                            Location loc = (Location) args[0];
                            yield blockAt(loc.getBlockX(), loc.getBlockY(), loc.getBlockZ(), ref[0]);
                        }
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> throw new UnsupportedOperationException("Unstubbed World method: " + method.getName());
                    });
            this.world = ref[0];
        }

        void putRail(int x, int y, int z, Material mat, Rail.Shape shape) {
            String k = x + "," + y + "," + z;
            types.put(k, mat);
            shapes.put(k, shape);
        }

        private Block blockAt(int x, int y, int z, World w) {
            String k = x + "," + y + "," + z;
            Material mat = types.getOrDefault(k, Material.AIR);
            Rail.Shape shape = shapes.get(k);
            BlockData data = shape == null ? null : (BlockData) Proxy.newProxyInstance(
                    Rail.class.getClassLoader(),
                    new Class<?>[]{Rail.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getShape" -> shape;
                        case "getMaterial" -> mat;
                        default -> throw new UnsupportedOperationException("Unstubbed Rail method: " + method.getName());
                    });
            return (Block) Proxy.newProxyInstance(
                    Block.class.getClassLoader(),
                    new Class<?>[]{Block.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "getX" -> x;
                        case "getY" -> y;
                        case "getZ" -> z;
                        case "getWorld" -> w;
                        case "getType" -> mat;
                        case "getBlockData" -> data;
                        case "getRelative" -> {
                            if (args.length == 1 && args[0] instanceof BlockFace face) {
                                yield blockAt(x + face.getModX(), y + face.getModY(), z + face.getModZ(), w);
                            }
                            yield blockAt(x + ((Number) args[0]).intValue(), y + ((Number) args[1]).intValue(), z + ((Number) args[2]).intValue(), w);
                        }
                        case "equals" -> {
                            if (!(args[0] instanceof Block other)) yield false;
                            yield other.getX() == x && other.getY() == y && other.getZ() == z;
                        }
                        case "hashCode" -> k.hashCode();
                        default -> throw new UnsupportedOperationException("Unstubbed Block method: " + method.getName());
                    });
        }
    }
}
