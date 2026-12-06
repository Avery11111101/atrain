package com.avery.atrain.cinematic;

import com.avery.atrain.util.RailPathSampler;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;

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
}
