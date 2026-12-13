package com.avery.atrain.sign;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.command.TrainCommand;
import com.avery.atrain.model.FareMode;
import com.avery.atrain.model.Line;
import com.avery.atrain.model.Stop;
import com.avery.atrain.util.TextUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Sign;
import org.bukkit.block.data.type.WallSign;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 車站告示牌事件監聽器：處理看板建立綁定、破壞保護與右鍵查詢站點雙向資訊。
 */
public class StationSignListener implements Listener {

    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private final AtrainPlugin plugin;
    private final StationSignManager signManager;

    public StationSignListener(AtrainPlugin plugin, StationSignManager signManager) {
        this.plugin = plugin;
        this.signManager = signManager;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSignChange(SignChangeEvent event) {
        StationSign existing = signManager.getSignAt(event.getBlock().getLocation());
        if (existing != null) {
            Player player = event.getPlayer();
            Stop existingStop = plugin.getStopManager().getStop(existing.getStopId());
            if (!canEditSign(player, existingStop)) {
                event.setCancelled(true);
                TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
                return;
            }
        }

        String header = plainLine(event.line(0));
        if (!"[atrain]".equalsIgnoreCase(header) && !"[車站]".equalsIgnoreCase(header)) {
            return;
        }

        Player player = event.getPlayer();
        String stopId = plainLine(event.line(1));
        Stop stop;
        if (stopId.isEmpty() || ("auto".equalsIgnoreCase(stopId) && plugin.getStopManager().getStop(stopId) == null)) {
            stop = signManager.findNearestStop(event.getBlock().getLocation(), 32.0);
            if (stop == null) {
                stop = signManager.findNearestStop(player.getLocation(), 32.0);
            }
            if (stop == null) {
                event.setCancelled(true);
                TextUtil.send(player, "<red>附近 32 格內找不到任何車站，請站在車站旁或於第二行輸入站點 ID。");
                return;
            }
        } else {
            stop = plugin.getStopManager().getStop(stopId);
            if (stop == null) {
                event.setCancelled(true);
                TextUtil.send(player, plugin.getLanguageManager().get(player, "stop.not_found", Map.of("id", stopId)));
                return;
            }
        }

        if (!canEditSign(player, stop)) {
            event.setCancelled(true);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
            return;
        }

        if (!hasAdminSignEditPermission(player)
                && !TrainCommand.isWithinStationSignRange(event.getBlock().getLocation(), stop, 32.0)) {
            event.setCancelled(true);
            TextUtil.send(player, "<red>無權限：告示牌必須位於站點 32 格範圍內。");
            return;
        }

        SignDirectionMode mode = SignDirectionMode.fromString(plainLine(event.line(2)));
        if (!signManager.bindSign(event.getBlock().getLocation(), stop.getId(), mode)) {
            return;
        }

        String resolvedStopId = stop.getId();
        Bukkit.getScheduler().runTask(plugin, () -> signManager.refreshSignsForStop(resolvedStopId));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        Player player = event.getPlayer();

        // 1. 直接破壞受管車站告示牌本身
        StationSign stationSign = signManager.getSignAt(block.getLocation());
        if (stationSign != null) {
            Stop stop = plugin.getStopManager().getStop(stationSign.getStopId());
            if (stop != null && !canEditSign(player, stop)) {
                event.setCancelled(true);
                TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
                return;
            }
            signManager.unbindSign(block.getLocation());
            return;
        }

        // 2. 破壞支撐受管告示牌的方塊（上方立式告示牌或四面壁掛告示牌）
        List<Block> attachedSigns = findAttachedManagedSigns(block);
        for (Block signBlock : attachedSigns) {
            StationSign attached = signManager.getSignAt(signBlock.getLocation());
            if (attached == null) continue;
            Stop stop = plugin.getStopManager().getStop(attached.getStopId());
            if (stop != null && !canEditSign(player, stop)) {
                event.setCancelled(true);
                TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
                return;
            }
        }
        for (Block signBlock : attachedSigns) {
            signManager.unbindSign(signBlock.getLocation());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockDestroy(com.destroystokyo.paper.event.block.BlockDestroyEvent event) {
        Block block = event.getBlock();
        if (signManager.getSignAt(block.getLocation()) != null) {
            signManager.unbindSign(block.getLocation());
        }
    }

    private List<Block> findAttachedManagedSigns(Block supportBlock) {
        List<Block> result = new ArrayList<>();
        Block above = supportBlock.getRelative(BlockFace.UP);
        if (above.getBlockData() instanceof Sign && signManager.getSignAt(above.getLocation()) != null) {
            result.add(above);
        }
        for (BlockFace face : new BlockFace[]{BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
            Block adj = supportBlock.getRelative(face);
            if (adj.getBlockData() instanceof WallSign wallSign
                    && wallSign.getFacing() == face
                    && signManager.getSignAt(adj.getLocation()) != null) {
                result.add(adj);
            }
        }
        return result;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSignInteract(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null) {
            return;
        }
        StationSign stationSign = signManager.getSignAt(block.getLocation());
        if (stationSign == null) {
            return;
        }

        Player player = event.getPlayer();
        if (player.isSneaking()) {
            return;
        }

        event.setCancelled(true);
        Stop stop = plugin.getStopManager().getStop(stationSign.getStopId());
        if (stop == null) {
            TextUtil.send(player, plugin.getLanguageManager().get(player, "stop.not_found",
                    Map.of("id", stationSign.getStopId())));
            return;
        }

        sendStationDetails(player, stop, block.getLocation());
    }

    private void sendStationDetails(Player player, Stop stop, org.bukkit.Location signLoc) {
        StationSignManager.ResolvedDisplay forward = signManager.resolveDisplay(stop, SignDirectionMode.FORWARD, signLoc);
        StationSignManager.ResolvedDisplay reverse = signManager.resolveDisplay(stop, SignDirectionMode.RETURN, signLoc);

        String linesDisplay = formatStopLines(stop);
        String ownerDisplay = (stop.getOwnerUuid() != null && !stop.getOwnerName().isBlank())
                ? stop.getOwnerName()
                : "系統 / 無";
        String accessDisplay = stop.isPublicAccess() ? "§a公開" : "§c私人";
        String fareDisplay = formatFare(stop);

        TextUtil.send(player, "§b§l===== 車站資訊: §f" + TextUtil.escapePlain(stop.getDisplayName()) + " §7(" + TextUtil.escapePlain(stop.getId()) + ") §b§l=====");
        TextUtil.send(player, "§7所屬路線: §f" + linesDisplay);
        TextUtil.send(player, "§e去程 §7| ▲ 上站: §f" + TextUtil.escapePlain(displayOrTerminal(forward.prevName()))
                + " §8| §7▼ 下站: §f" + TextUtil.escapePlain(displayOrTerminal(forward.nextName())));
        TextUtil.send(player, "§d回程 §7| ▲ 上站: §f" + TextUtil.escapePlain(displayOrTerminal(reverse.prevName()))
                + " §8| §7▼ 下站: §f" + TextUtil.escapePlain(displayOrTerminal(reverse.nextName())));
        TextUtil.send(player, "§7擁有者: §f" + TextUtil.escapePlain(ownerDisplay) + " §8| §7權限: " + accessDisplay);
        TextUtil.send(player, "§7票價: §f" + fareDisplay);
    }

    private String formatStopLines(Stop stop) {
        List<String> names = new ArrayList<>();
        for (String lineId : stop.getLineIds()) {
            Line line = plugin.getLineManager().getLine(lineId);
            if (line != null) {
                names.add(line.getFormattedColor() + TextUtil.escapePlain(line.getDisplayName()));
            }
        }
        if (names.isEmpty()) {
            return "§7[未指定路線]";
        }
        return String.join("§7, ", names);
    }

    private String formatFare(Stop stop) {
        FareMode mode = stop.getFareMode();
        return switch (mode) {
            case FREE -> "免費";
            case FLAT -> "固定票價 (" + formatAmount(stop.getFlatFare()) + ")";
            case PER_BLOCK -> "按距離計費 (" + formatAmount(stop.getFarePerBlock()) + "/格)";
        };
    }

    private static String formatAmount(double amount) {
        return amount == Math.rint(amount)
                ? String.valueOf((long) amount)
                : String.format(java.util.Locale.ROOT, "%.2f", amount);
    }

    private static String displayOrTerminal(String name) {
        return (name == null || name.isBlank() || "-".equals(name)) ? "終點" : name;
    }

    private static boolean canEditSign(Player player, Stop stop) {
        if (hasAdminSignEditPermission(player)) {
            return true;
        }
        return stop != null
                && stop.isOwnedBy(player.getUniqueId())
                && player.hasPermission("atrain.station.own");
    }

    private static boolean hasAdminSignEditPermission(Player player) {
        return player.hasPermission("atrain.admin")
                || player.hasPermission("atrain.sign.edit")
                || player.hasPermission("atrain.station.edit");
    }

    private static String plainLine(Component component) {
        if (component == null) {
            return "";
        }
        return PLAIN.serialize(component).trim();
    }
}
