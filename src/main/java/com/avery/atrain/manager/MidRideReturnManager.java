package com.avery.atrain.manager;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.model.Stop;
import com.avery.atrain.model.TravelDirection;
import com.avery.atrain.util.TextUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 管理玩家搭乘列車中途下車後，於聊天室點擊返回「上一站（上次停靠的站點）」的互動流程。
 */
public class MidRideReturnManager {

    private static final long RETURN_EXPIRE_MS = 60_000L;

    public record LastStopRecord(String stopId, TravelDirection direction) {}

    public record PendingReturn(String stopId, String stopName, TravelDirection direction, long expiresAtMs) {}

    private final AtrainPlugin plugin;
    private final Map<UUID, LastStopRecord> lastStops = new ConcurrentHashMap<>();
    private final Map<UUID, PendingReturn> pendingReturns = new ConcurrentHashMap<>();

    public MidRideReturnManager(AtrainPlugin plugin) {
        this.plugin = plugin;
    }

    /** 記錄玩家最新一次停靠或發車的站點（非起站，隨途經站點持續更新） */
    public void recordLastStop(UUID playerId, Stop stop, TravelDirection direction) {
        if (playerId == null || stop == null || stop.getId() == null) return;
        TravelDirection dir = direction != null ? direction : TravelDirection.FORWARD;
        lastStops.put(playerId, new LastStopRecord(stop.getId(), dir));
    }

    /** 取得玩家目前記錄的上一停靠站點 */
    public LastStopRecord getLastStopRecord(UUID playerId) {
        return playerId == null ? null : lastStops.get(playerId);
    }

    /** 清除待處理的返回邀請（例如重新上車時） */
    public void clearPending(UUID playerId) {
        if (playerId != null) {
            pendingReturns.remove(playerId);
        }
    }

    /** 玩家離線時清除所有暫存紀錄 */
    public void clearPlayer(UUID playerId) {
        if (playerId == null) return;
        lastStops.remove(playerId);
        pendingReturns.remove(playerId);
    }

    /**
     * 若玩家在非車站區域中途下車，且存在上次停靠的站點，發送聊天室點擊詢問訊息。
     *
     * @return 是否已發送詢問訊息
     */
    public boolean offerReturnIfMidRide(Player player, Stop explicitLastStop,
                                        TravelDirection explicitDirection, Location cartLoc) {
        if (player == null || !player.isOnline() || player.isDead()) return false;

        StopManager stopManager = plugin.getStopManager();
        if (stopManager != null) {
            if (stopManager.getStopAtRail(player.getLocation()) != null) {
                return false;
            }
            if (cartLoc != null && stopManager.getStopAtRail(cartLoc) != null) {
                return false;
            }
        }

        Stop targetStop = explicitLastStop;
        TravelDirection direction = explicitDirection != null ? explicitDirection : TravelDirection.FORWARD;
        if (targetStop == null) {
            LastStopRecord record = lastStops.get(player.getUniqueId());
            if (record != null && stopManager != null) {
                targetStop = stopManager.getStop(record.stopId());
                direction = record.direction();
            }
        }
        if (targetStop == null) return false;

        boolean isAdmin = player.hasPermission("atrain.admin");
        if (!targetStop.canAccess(player.getUniqueId(), isAdmin)) {
            return false;
        }
        if (resolveSafeReturnLocation(targetStop, direction) == null) {
            return false;
        }

        String displayName = targetStop.getDisplayName() != null && !targetStop.getDisplayName().isBlank()
                ? targetStop.getDisplayName()
                : targetStop.getId();
        pendingReturns.put(player.getUniqueId(), new PendingReturn(
                targetStop.getId(),
                displayName,
                direction,
                System.currentTimeMillis() + RETURN_EXPIRE_MS));

        sendPrompt(player, displayName);
        return true;
    }

    private void sendPrompt(Player player, String stopName) {
        String plainName = TextUtil.escapePlain(stopName);
        Component msg = Component.text("[aTrain] ", NamedTextColor.GOLD)
                .append(Component.text("你已中途下車，是否回到上一站「", NamedTextColor.YELLOW))
                .append(Component.text(plainName, NamedTextColor.AQUA))
                .append(Component.text("」？ ", NamedTextColor.YELLOW))
                .append(Component.text("[點此回到上一站]", NamedTextColor.GREEN, TextDecoration.BOLD)
                        .clickEvent(ClickEvent.runCommand("/train returnlast"))
                        .hoverEvent(HoverEvent.showText(
                                Component.text("點擊傳送回上一站：" + plainName, NamedTextColor.GREEN))))
                .append(Component.text(" "))
                .append(Component.text("[留在原地]", NamedTextColor.GRAY)
                        .clickEvent(ClickEvent.runCommand("/train returnlast cancel"))
                        .hoverEvent(HoverEvent.showText(
                                Component.text("取消返回並留在目前位置", NamedTextColor.GRAY))));
        player.sendMessage(msg);
    }

    /** 處理玩家點擊聊天室按鈕執行的 /train returnlast [cancel] */
    public void handleReturnCommand(Player player, boolean cancel) {
        if (player == null || player.isDead()) return;
        UUID playerId = player.getUniqueId();
        if (cancel) {
            PendingReturn removed = pendingReturns.remove(playerId);
            if (removed != null) {
                TextUtil.send(player, "<gray>已取消返回上一站，祝旅途愉快！");
            } else {
                TextUtil.send(player, "<gray>目前沒有待處理的返回上一站邀請。");
            }
            return;
        }

        if (player.isInsideVehicle()) {
            TextUtil.send(player, "<red>請先下車再使用返回上一站功能。");
            return;
        }

        PendingReturn pending = pendingReturns.get(playerId);
        if (pending == null || System.currentTimeMillis() > pending.expiresAtMs()) {
            pendingReturns.remove(playerId);
            TextUtil.send(player, "<red>返回上一站的邀請已過期或不存在。");
            return;
        }

        Stop stop = plugin.getStopManager() != null
                ? plugin.getStopManager().getStop(pending.stopId())
                : null;
        if (stop == null) {
            pendingReturns.remove(playerId);
            TextUtil.send(player, "<red>目標站點已不存在。");
            return;
        }

        boolean isAdmin = player.hasPermission("atrain.admin");
        if (!stop.canAccess(playerId, isAdmin)) {
            pendingReturns.remove(playerId);
            TextUtil.send(player, "<red>你沒有權限返回該私人站點。");
            return;
        }

        Location safeLoc = resolveSafeReturnLocation(stop, pending.direction());
        if (safeLoc == null || safeLoc.getWorld() == null) {
            TextUtil.send(player, "<red>無法取得該站點的安全傳送位置。");
            return;
        }

        pendingReturns.remove(playerId);
        Location cur = player.getLocation();
        safeLoc.setYaw(cur.getYaw());
        safeLoc.setPitch(cur.getPitch());
        player.teleport(safeLoc);
        TextUtil.send(player, "<green>已將你傳送回上一站：<aqua>" + TextUtil.escapePlain(pending.stopName()));
    }

    /** 計算站點月台上的安全站立座標 */
    public static Location resolveSafeReturnLocation(Stop stop, TravelDirection direction) {
        if (stop == null) return null;
        Location base = stop.getRailLocation(direction);
        if (base == null) {
            base = stop.getPrimaryRailLocation();
        }
        if (base == null || base.getWorld() == null) return null;

        Location candidate = base.clone();
        candidate.setY(Math.floor(base.getY()) + 0.35);
        if (candidate.getWorld().isChunkLoaded(candidate.getBlockX() >> 4, candidate.getBlockZ() >> 4)) {
            Block head = candidate.getBlock().getRelative(0, 1, 0);
            if (!head.isPassable()) {
                candidate.setY(Math.floor(base.getY()) + 1.0);
            }
        }
        return candidate;
    }

    public PendingReturn getPendingReturn(UUID playerId) {
        return playerId == null ? null : pendingReturns.get(playerId);
    }
}
