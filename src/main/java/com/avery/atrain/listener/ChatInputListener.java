package com.avery.atrain.listener;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.manager.ChatInputManager;
import com.avery.atrain.model.FareMode;
import com.avery.atrain.model.Stop;
import com.avery.atrain.util.TextUtil;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;

import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

public class ChatInputListener implements Listener {

    private final AtrainPlugin plugin;
    private final UUID playerId;
    private final ChatInputManager.Session session;
    private final AtomicBoolean handled = new AtomicBoolean(false);

    public ChatInputListener(AtrainPlugin plugin, UUID playerId, ChatInputManager.Session session) {
        this.plugin = plugin;
        this.playerId = playerId;
        this.session = session;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onAsyncChatLowest(AsyncChatEvent event) {
        handleLowest(
                event.getPlayer(),
                () -> {
                    event.setCancelled(true);
                    event.viewers().clear();
                },
                () -> PlainTextComponentSerializer.plainText().serialize(event.message()).trim()
        );
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onAsyncChatHighest(AsyncChatEvent event) {
        if (!shouldIntercept(event.getPlayer())) return;
        event.setCancelled(true);
        event.viewers().clear();
    }

    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.LOWEST)
    public void onLegacyChatLowest(AsyncPlayerChatEvent event) {
        handleLowest(
                event.getPlayer(),
                () -> {
                    event.setCancelled(true);
                    event.getRecipients().clear();
                },
                () -> event.getMessage().trim()
        );
    }

    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onLegacyChatHighest(AsyncPlayerChatEvent event) {
        if (!shouldIntercept(event.getPlayer())) return;
        event.setCancelled(true);
        event.getRecipients().clear();
    }

    private boolean shouldIntercept(Player player) {
        return player.getUniqueId().equals(playerId)
                && !session.isClosed()
                && !session.isExpired();
    }

    private void handleLowest(Player player, Runnable cancelAndClear, Supplier<String> messageSupplier) {
        if (!player.getUniqueId().equals(playerId) || session.isClosed()) {
            return;
        }
        if (session.isExpired()) {
            if (handled.compareAndSet(false, true)) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    HandlerList.unregisterAll(this);
                    plugin.getChatInputManager().clearIfMatch(playerId, session);
                });
            }
            return;
        }

        cancelAndClear.run();

        if (!handled.compareAndSet(false, true)) {
            return;
        }
        String message = messageSupplier.get();
        // 必須延遲至主執行緒下一個 tick 再註銷監聽器，確保 HIGHEST 與雙事件都能完整攔截
        Bukkit.getScheduler().runTask(plugin, () -> {
            HandlerList.unregisterAll(this);
            plugin.getChatInputManager().onListenerExecuted(playerId, session, this, message);
        });
    }

    public void handleInput(Player player, ChatInputManager.Pending pending, String message) {
        if (!player.isOnline()) return;
        ChatInputManager.Pending current = plugin.getChatInputManager().getPending(player);
        if (current != pending) return;
        if (isCancel(message)) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "input.cancelled"));
            reopen(player, pending);
            return;
        }

        switch (pending.type()) {
            case STOP_NAME -> applyStopName(player, pending, message);
            case STOP_ENGLISH_NAME -> applyStopEnglishName(player, pending, message);
            case STOP_INFO_PREV -> applyInfoPrev(player, pending, message);
            case STOP_INFO_NEXT -> applyInfoNext(player, pending, message);
            case STOP_KEY_STATION -> applyKeyStation(player, pending, message);
            case STOP_KEY_DIRECTION -> applyKeyDirection(player, pending, message);
            case STOP_ADMIN_INFO -> applyAdminInfo(player, pending, message);
            case STOP_FARE_AMOUNT -> applyStopFareAmount(player, pending, message);
            case LINE_CREATE -> applyLineCreate(player, message);
            case LINE_RENAME -> applyLineRename(player, pending, message);
            case LINE_COLOR -> applyLineColor(player, pending, message);
            case LINE_FARE_AMOUNT -> applyLineFareAmount(player, pending, message);
            case SPEED_BLOCK_SPEED -> applySpeedBlockSpeed(player, pending, message);
        }
    }

    private void applySpeedBlockSpeed(Player player, ChatInputManager.Pending pending, String message) {
        if (!player.hasPermission("atrain.speed.edit")) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
            return;
        }
        String blockKey = pending.contextId();
        var sb = plugin.getSpeedBlockManager().getByKey(blockKey);
        if (sb == null) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "speed_block.not_found"));
            return;
        }
        double speed;
        try {
            speed = Double.parseDouble(message.trim());
        } catch (NumberFormatException e) {
            TextUtil.send(player, plugin.getLanguageManager().get(player, "speed_block.speed_invalid"));
            return;
        }
        if (speed < 0.05 || speed > 2.0) {
            TextUtil.send(player, plugin.getLanguageManager().get(player, "speed_block.speed_range"));
            return;
        }
        plugin.getSpeedBlockManager().updateSpeed(blockKey, speed);
        plugin.getChatInputManager().clear(player);
        TextUtil.send(player, plugin.getLanguageManager().get(player, "speed_block.speed_set",
                Map.of("speed", String.format("%.2f", speed))));
        plugin.getGuiManager().openSpeedBlockEdit(player, blockKey);
    }

    private void applyLineCreate(Player player, String message) {
        if (!player.hasPermission("atrain.station.edit") && !player.hasPermission("atrain.admin")) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
            return;
        }
        if (message.isBlank()) {
            TextUtil.send(player, plugin.getLanguageManager().get(player, "line.name_empty"));
            return;
        }
        var line = plugin.getLineManager().createLineAuto(message.trim());
        plugin.getChatInputManager().clear(player);
        TextUtil.send(player, plugin.getLanguageManager().get(player, "line.created", Map.of("id", line.getDisplayName())));
        plugin.getGuiManager().openLineDetail(player, line.getId(), 0);
    }

    private void applyLineRename(Player player, ChatInputManager.Pending pending, String message) {
        if (!player.hasPermission("atrain.station.edit") && !player.hasPermission("atrain.admin")) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
            return;
        }
        if (message.isBlank()) {
            TextUtil.send(player, plugin.getLanguageManager().get(player, "line.name_empty"));
            return;
        }
        String lineId = pending.contextId();
        var line = plugin.getLineManager().getLine(lineId);
        if (line == null) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "line.not_found", Map.of("id", lineId)));
            return;
        }
        plugin.getLineManager().renameLine(lineId, message.trim());
        plugin.getChatInputManager().clear(player);
        TextUtil.send(player, plugin.getLanguageManager().get(player, "line.renamed", Map.of("name", message.trim())));
        plugin.getGuiManager().openLineDetail(player, lineId, 0);
    }

    private void applyLineColor(Player player, ChatInputManager.Pending pending, String message) {
        if (!player.hasPermission("atrain.station.edit") && !player.hasPermission("atrain.admin")) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
            return;
        }
        String lineId = pending.contextId();
        var line = plugin.getLineManager().getLine(lineId);
        if (line == null) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "line.not_found", Map.of("id", lineId)));
            return;
        }
        String input = message.trim();
        if (input.isBlank() || !com.avery.atrain.util.ColorUtil.isValidColor(input)) {
            TextUtil.send(player, plugin.getLanguageManager().get(player, "line.color_invalid"));
            return;
        }
        String normalized = com.avery.atrain.util.ColorUtil.normalizeColor(input);
        line.setColor(normalized);
        plugin.getDataStore().save();
        if (plugin.getBlueMapManager() != null) {
            plugin.getBlueMapManager().updateMap();
        }
        plugin.getChatInputManager().clear(player);
        TextUtil.send(player, plugin.getLanguageManager().get(player, "line.color_set", Map.of("color", line.getFormattedColor() + normalized)));
        plugin.getGuiManager().openLineDetail(player, lineId, 0);
    }

    private void applyStopName(Player player, ChatInputManager.Pending pending, String message) {
        Stop stop = requireStop(player, pending);
        if (stop == null) return;
        if (!plugin.getStopManager().canManageStop(player, stop)) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
            return;
        }
        if (message.isBlank()) {
            TextUtil.send(player, plugin.getLanguageManager().get(player, "stop.name_empty"));
            return;
        }
        stop.setDisplayName(message.trim());
        if (plugin.getStationSignManager() != null) {
            plugin.getStationSignManager().refreshSignsForStop(stop.getId());
        }
        saveAndFinish(player, pending, "stop.name_set", Map.of("name", stop.getDisplayName()));
    }

    private void applyStopEnglishName(Player player, ChatInputManager.Pending pending, String message) {
        Stop stop = requireStop(player, pending);
        if (stop == null) return;
        if (!plugin.getStopManager().canManageStop(player, stop)) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
            return;
        }
        String trimmed = message.trim();
        if (trimmed.isEmpty() || "-".equals(trimmed) || "clear".equalsIgnoreCase(trimmed)) {
            stop.setEnglishName("");
            if (plugin.getStationSignManager() != null) {
                plugin.getStationSignManager().refreshSignsForStop(stop.getId());
            }
            saveAndFinish(player, pending, "stop.english_name_cleared", Map.of("stop", stop.getDisplayName()));
            return;
        }
        stop.setEnglishName(trimmed);
        if (plugin.getStationSignManager() != null) {
            plugin.getStationSignManager().refreshSignsForStop(stop.getId());
        }
        saveAndFinish(player, pending, "stop.english_name_set", Map.of("name", stop.getEnglishName()));
    }

    private void applyInfoPrev(Player player, ChatInputManager.Pending pending, String message) {
        Stop stop = requireStop(player, pending);
        if (stop == null) return;
        if (!plugin.getStopManager().canManageStop(player, stop)) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
            return;
        }
        stop.setInfoPrev(message.trim().isEmpty() ? "-" : message.trim());
        saveAndFinish(player, pending, "stop.info_prev_set", Map.of("name", stop.getInfoPrev()));
    }

    private void applyInfoNext(Player player, ChatInputManager.Pending pending, String message) {
        Stop stop = requireStop(player, pending);
        if (stop == null) return;
        if (!plugin.getStopManager().canManageStop(player, stop)) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
            return;
        }
        stop.setInfoNext(message.trim().isEmpty() ? "-" : message.trim());
        saveAndFinish(player, pending, "stop.info_next_set", Map.of("name", stop.getInfoNext()));
    }

    private void applyKeyStation(Player player, ChatInputManager.Pending pending, String message) {
        plugin.getChatInputManager().clear(player);
    }

    private void applyKeyDirection(Player player, ChatInputManager.Pending pending, String message) {
        Stop stop = requireStop(player, pending);
        if (stop == null) return;
        if (!plugin.getStopManager().canManageStop(player, stop)) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
            return;
        }
        stop.setKeyDirection(message.trim().isEmpty() ? "-" : message.trim());
        saveAndFinish(player, pending, "stop.key_direction_set", Map.of("name", stop.getKeyDirection()));
    }

    private void applyAdminInfo(Player player, ChatInputManager.Pending pending, String message) {
        if (!player.hasPermission("atrain.admin")) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
            return;
        }
        Stop stop = requireStop(player, pending);
        if (stop == null) return;
        stop.setAdminInfo(message.trim());
        saveAndFinish(player, pending, "stop.admin_info_set", Map.of("info", stop.getAdminInfo().isBlank() ? "-" : stop.getAdminInfo()));
    }

    private Double parseFareAmount(Player player, String raw) {
        double amount;
        try {
            amount = Double.parseDouble(raw.trim());
        } catch (NumberFormatException e) {
            TextUtil.send(player, plugin.getLanguageManager().get(player, "stop.fare_invalid"));
            return null;
        }
        if (!Double.isFinite(amount)) {
            TextUtil.send(player, plugin.getLanguageManager().get(player, "stop.fare_invalid"));
            return null;
        }
        if (amount < 0.0) {
            TextUtil.send(player, plugin.getLanguageManager().get(player, "stop.fare_negative"));
            return null;
        }
        if (amount > Stop.MAX_FARE) {
            TextUtil.send(player, "<red>票價金額不可超過 1,000,000,000。");
            return null;
        }
        return amount;
    }

    private void applyStopFareAmount(Player player, ChatInputManager.Pending pending, String message) {
        Stop stop = requireStop(player, pending);
        if (stop == null) return;
        if (!plugin.getStopManager().canManageStop(player, stop)) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
            return;
        }
        Double parsed = parseFareAmount(player, message);
        if (parsed == null) return;
        double amount = parsed;

        if (stop.getFareMode() == FareMode.PER_BLOCK) {
            stop.setFarePerBlock(amount);
        } else {
            if (stop.getFareMode() == FareMode.FREE) {
                stop.setFareMode(FareMode.FLAT);
            }
            stop.setFlatFare(amount);
        }
        String modeKey = switch (stop.getFareMode()) {
            case FREE -> "station.fare_free";
            case FLAT -> "station.fare_flat";
            case PER_BLOCK -> "station.fare_per_block";
        };
        String modeLabel = plugin.getLanguageManager().get(player, modeKey);
        String amountStr = amount == Math.rint(amount)
                ? String.valueOf((long) amount)
                : String.format(Locale.ROOT, "%.2f", amount);
        saveAndFinish(player, pending, "stop.fare_amount_set",
                Map.of("mode", modeLabel, "amount", amountStr));
    }

    private void applyLineFareAmount(Player player, ChatInputManager.Pending pending, String message) {
        if (!player.hasPermission("atrain.station.edit")) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
            return;
        }
        String ctx = pending.contextId();
        String[] parts = ctx != null ? ctx.split("\\|", 2) : new String[0];
        String lineId = parts.length > 0 ? parts[0] : "";
        FareMode mode = parts.length > 1 ? FareMode.fromString(parts[1]) : FareMode.FLAT;
        if (mode == null || mode == FareMode.FREE) mode = FareMode.FLAT;

        var line = plugin.getLineManager().getLine(lineId);
        if (line == null) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, plugin.getLanguageManager().get(player, "line.not_found", Map.of("id", lineId)));
            return;
        }
        Double parsed = parseFareAmount(player, message);
        if (parsed == null) return;
        double amount = parsed;

        int updated = plugin.getLineManager().applyFareToLine(lineId, mode, amount);
        plugin.getChatInputManager().clear(player);
        String modeKey = mode == FareMode.PER_BLOCK ? "station.fare_per_block" : "station.fare_flat";
        String modeLabel = plugin.getLanguageManager().get(player, modeKey);
        String amountStr = amount == Math.rint(amount)
                ? String.valueOf((long) amount)
                : String.format(Locale.ROOT, "%.2f", amount);
        TextUtil.send(player, plugin.getLanguageManager().get(player, "line.fare_updated", Map.of(
                "line", TextUtil.escapePlain(line.getDisplayName()),
                "mode", modeLabel,
                "amount", amountStr,
                "count", String.valueOf(Math.max(0, updated)))));
        plugin.getGuiManager().openLineDetail(player, lineId, 0);
    }

    private Stop requireStop(Player player, ChatInputManager.Pending pending) {
        var lang = plugin.getLanguageManager();
        Stop stop = plugin.getStopManager().getStop(pending.contextId());
        if (stop == null) {
            plugin.getChatInputManager().clear(player);
            TextUtil.send(player, lang.get(player, "stop.not_found", Map.of("id", pending.contextId())));
        }
        return stop;
    }

    private void saveAndFinish(Player player, ChatInputManager.Pending pending, String key, Map<String, String> ph) {
        plugin.getDataStore().save();
        plugin.getChatInputManager().clear(player);
        TextUtil.send(player, plugin.getLanguageManager().get(player, key, ph));
        plugin.getGuiManager().openStationEdit(player, pending.contextId());
    }

    private void reopen(Player player, ChatInputManager.Pending pending) {
        if (pending.contextId() == null) {
            if (pending.type() == ChatInputManager.Type.LINE_CREATE) {
                plugin.getGuiManager().openLineList(player, 0);
            }
            return;
        }
        if (pending.type() == ChatInputManager.Type.LINE_RENAME
                || pending.type() == ChatInputManager.Type.LINE_COLOR
                || pending.type() == ChatInputManager.Type.LINE_FARE_AMOUNT) {
            String lineId = pending.contextId().split("\\|", 2)[0];
            plugin.getGuiManager().openLineDetail(player, lineId, 0);
            return;
        }
        if (pending.type() == ChatInputManager.Type.SPEED_BLOCK_SPEED) {
            plugin.getGuiManager().openSpeedBlockEdit(player, pending.contextId());
            return;
        }
        if (plugin.getStopManager().getStop(pending.contextId()) != null) {
            plugin.getGuiManager().openStationEdit(player, pending.contextId());
        }
    }

    private boolean isCancel(String message) {
        String lower = message.toLowerCase(Locale.ROOT);
        return "cancel".equals(lower) || "取消".equals(message) || "キャンセル".equals(message);
    }
}
