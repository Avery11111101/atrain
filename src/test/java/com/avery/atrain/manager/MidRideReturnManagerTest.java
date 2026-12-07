package com.avery.atrain.manager;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.model.Stop;
import com.avery.atrain.model.TravelDirection;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import sun.misc.Unsafe;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MidRideReturnManagerTest {

    private static final class PlayerState {
        final UUID id = UUID.randomUUID();
        Location loc;
        boolean insideVehicle = false;
        boolean admin = false;
        Location lastTeleportLoc;
        final List<String> sentMessages = new ArrayList<>();
    }

    private static AtrainPlugin allocatePlugin() throws Exception {
        Field f = Unsafe.class.getDeclaredField("theUnsafe");
        f.setAccessible(true);
        Unsafe unsafe = (Unsafe) f.get(null);
        return (AtrainPlugin) unsafe.allocateInstance(AtrainPlugin.class);
    }

    private static World stubWorld(String name) {
        return (World) Proxy.newProxyInstance(
                World.class.getClassLoader(),
                new Class<?>[]{World.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> name;
                    case "isChunkLoaded" -> false;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> null;
                });
    }

    private static Player stubPlayer(PlayerState state) {
        return (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> state.id;
                    case "getName" -> "Tester";
                    case "isOnline" -> true;
                    case "isDead" -> false;
                    case "getLocation" -> state.loc.clone();
                    case "isInsideVehicle" -> state.insideVehicle;
                    case "hasPermission" -> state.admin;
                    case "teleport" -> {
                        if (args != null && args.length > 0 && args[0] instanceof Location l) {
                            state.lastTeleportLoc = l.clone();
                        }
                        yield true;
                    }
                    case "sendMessage" -> {
                        if (args != null && args.length > 0) {
                            if (args[0] instanceof Component c) {
                                state.sentMessages.add(c.toString());
                            } else if (args[0] != null) {
                                state.sentMessages.add(args[0].toString());
                            }
                        }
                        yield null;
                    }
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> state.id.hashCode();
                    default -> null;
                });
    }

    private static Stop makeStop(String id, String name, World world, int x, int y, int z) {
        Stop s = new Stop(id, name, world.getName()) {
            @Override
            public Location getRailLocation(TravelDirection direction) {
                return new Location(world, x + 0.5, y + 1.0, z + 0.5);
            }
        };
        s.addGoldBlock(x, y, z);
        return s;
    }

    @Test
    @DisplayName("中途下車應詢問回到上次停靠的站點（非起站）並可點擊傳送且僅限一次")
    void testMidRideOfferAndReturnToLastStoppedStation() throws Exception {
        World world = stubWorld("world");
        Stop stopA = makeStop("A", "起站A", world, 0, 63, 0);
        Stop stopB = makeStop("B", "中繼站B", world, 100, 63, 0);

        StopManager stopManager = new StopManager(null) {
            @Override
            public Stop getStop(String id) {
                if ("A".equals(id)) return stopA;
                if ("B".equals(id)) return stopB;
                return null;
            }

            @Override
            public Stop getStopAtRail(Location loc) {
                if (loc != null && Math.abs(loc.getX() - 0) <= 1) return stopA;
                if (loc != null && Math.abs(loc.getX() - 100) <= 1) return stopB;
                return null;
            }
        };

        AtrainPlugin plugin = allocatePlugin();
        Field smField = AtrainPlugin.class.getDeclaredField("stopManager");
        smField.setAccessible(true);
        smField.set(plugin, stopManager);

        MidRideReturnManager mgr = new MidRideReturnManager(plugin);
        PlayerState ps = new PlayerState();
        ps.loc = new Location(world, 150, 64, 0, 90f, 10f);
        Player player = stubPlayer(ps);

        // 依序停靠 A -> B，最終上次停靠站應為 B
        mgr.recordLastStop(ps.id, stopA, TravelDirection.FORWARD);
        mgr.recordLastStop(ps.id, stopB, TravelDirection.FORWARD);

        boolean offered = mgr.offerReturnIfMidRide(player, null, null, ps.loc);
        assertTrue(offered, "在非車站區域中途下車應發送返回上一站詢問");
        assertNotNull(mgr.getPendingReturn(ps.id));
        assertEquals("B", mgr.getPendingReturn(ps.id).stopId());

        // 玩家點擊返回
        mgr.handleReturnCommand(player, false);
        assertNotNull(ps.lastTeleportLoc, "應成功傳送回中繼站B");
        assertEquals(100.5, ps.lastTeleportLoc.getX(), 1e-4);
        assertEquals(90f, ps.lastTeleportLoc.getYaw(), 1e-4f);
        assertNull(mgr.getPendingReturn(ps.id), "成功傳送後應立即消費該次邀請");

        // 重複點擊不可再次傳送
        ps.lastTeleportLoc = null;
        mgr.handleReturnCommand(player, false);
        assertNull(ps.lastTeleportLoc, "過期或已消費的邀請不可重複傳送");
    }

    @Test
    @DisplayName("在車站內正常下車不應發送中途下車返回詢問")
    void testExitAtStationDoesNotOfferReturn() throws Exception {
        World world = stubWorld("world");
        Stop stopB = makeStop("B", "中繼站B", world, 100, 63, 0);

        StopManager stopManager = new StopManager(null) {
            @Override
            public Stop getStop(String id) {
                return "B".equals(id) ? stopB : null;
            }

            @Override
            public Stop getStopAtRail(Location loc) {
                if (loc != null && Math.abs(loc.getX() - 100) <= 1) return stopB;
                return null;
            }
        };

        AtrainPlugin plugin = allocatePlugin();
        Field smField = AtrainPlugin.class.getDeclaredField("stopManager");
        smField.setAccessible(true);
        smField.set(plugin, stopManager);

        MidRideReturnManager mgr = new MidRideReturnManager(plugin);
        PlayerState ps = new PlayerState();
        ps.loc = new Location(world, 100, 64, 0);
        Player player = stubPlayer(ps);

        boolean offered = mgr.offerReturnIfMidRide(player, stopB, TravelDirection.FORWARD, ps.loc);
        assertFalse(offered, "在車站內下車不應詢問返回上一站");
        assertNull(mgr.getPendingReturn(ps.id));
    }
}
