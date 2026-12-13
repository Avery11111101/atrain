package com.avery.atrain.command;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.i18n.LanguageManager;
import com.avery.atrain.model.FareMode;
import com.avery.atrain.model.Line;
import com.avery.atrain.model.Stop;
import com.avery.atrain.sign.SignDirectionMode;
import com.avery.atrain.sign.StationSign;
import com.avery.atrain.util.SpeedBlockInteract;
import com.avery.atrain.util.TextUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.block.SignChangeEvent;

import java.io.File;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class TrainCommand implements CommandExecutor, TabCompleter {

    private final AtrainPlugin plugin;

    public TrainCommand(AtrainPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        var lang = plugin.getLanguageManager();

        if (args.length == 0) {
            openGui(sender, lang);
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "gui" -> openGui(sender, lang);
            case "stops" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(TextUtil.colorize(lang.getRaw(lang.getDefaultLanguage(), "error.players_only")));
                    return true;
                }
                if (!p.hasPermission("atrain.gui")) {
                    TextUtil.send(p, lang.get(p, "error.no_permission"));
                    return true;
                }
                plugin.getGuiManager().openStopList(p, 0);
            }
            case "lines" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(TextUtil.colorize(lang.getRaw(lang.getDefaultLanguage(), "error.players_only")));
                    return true;
                }
                if (!p.hasPermission("atrain.gui")) {
                    TextUtil.send(p, lang.get(p, "error.no_permission"));
                    return true;
                }
                plugin.getGuiManager().openLineList(p, 0);
            }
            case "reload" -> {
                if (!sender.hasPermission("atrain.admin")) {
                    sendLang(sender, lang, "error.no_permission");
                    return true;
                }
                plugin.reloadAll();
            }
            case "speed" -> openSpeedBlock(sender, lang);
            case "web" -> handleWebCommand(sender, args, lang);
            case "editor" -> handleEditorCommand(sender, lang);
            case "apply" -> handleApplyCommand(sender, args, lang);
            case "sign" -> handleSignCommand(sender, args, lang);
            case "station" -> handleStationCommand(sender, args, lang);
            case "line" -> handleLineCommand(sender, args, lang);
            case "version" -> {
                if (!sender.hasPermission("atrain.admin")) {
                    sendLang(sender, lang, "error.no_permission");
                    return true;
                }
                plugin.getUpdateService().displayVersionInfo(sender);
            }
            case "update" -> handleUpdateCommand(sender, args);
            case "returnlast" -> {
                if (!(sender instanceof Player p)) {
                    sender.sendMessage(TextUtil.colorize(lang.getRaw(lang.getDefaultLanguage(), "error.players_only")));
                    return true;
                }
                if (plugin.getMidRideReturnManager() != null) {
                    boolean cancel = args.length >= 2 && "cancel".equalsIgnoreCase(args[1]);
                    plugin.getMidRideReturnManager().handleReturnCommand(p, cancel);
                }
            }
            case "help" -> sendHelp(sender);
            default -> sendLang(sender, lang, "command.unknown");
        }
        return true;
    }

    private void sendLang(CommandSender sender, LanguageManager lang, String key) {
        sendLang(sender, lang, key, Map.of());
    }

    private void sendLang(CommandSender sender, LanguageManager lang, String key, Map<String, String> ph) {
        if (sender instanceof Player p) {
            TextUtil.send(p, lang.get(p, key, ph));
        } else {
            String raw = lang.getRaw(lang.getDefaultLanguage(), key);
            sender.sendMessage(TextUtil.colorize(ph.isEmpty() ? raw : TextUtil.format(raw, ph)));
        }
    }

    private String langText(CommandSender sender, LanguageManager lang, String key) {
        return sender instanceof Player p
                ? lang.get(p, key)
                : lang.getRaw(lang.getDefaultLanguage(), key);
    }

    private void handleWebCommand(CommandSender sender, String[] args, LanguageManager lang) {
        var webServer = plugin.getWebMapServer();
        if (args.length >= 2) {
            if ("editor".equalsIgnoreCase(args[1])) {
                handleEditorCommand(sender, lang);
                return;
            }
            if (!"reload".equalsIgnoreCase(args[1])) {
                sendLang(sender, lang, "web.usage");
                return;
            }
            if (!sender.hasPermission("atrain.admin")) {
                sendLang(sender, lang, "error.no_permission");
                return;
            }
            if (webServer == null || !plugin.getConfigManager().isWebMapEnabled() || !webServer.isRunning()) {
                sendLang(sender, lang, "web.not_running");
                return;
            }
            webServer.invalidateCache();
            sendLang(sender, lang, "web.reloaded");
            return;
        }

        if (sender.isPermissionSet("atrain.user") && !sender.hasPermission("atrain.user")) {
            sendLang(sender, lang, "error.no_permission");
            return;
        }

        String host = resolveWebHost();
        int port = (webServer != null && webServer.isRunning())
                ? webServer.getPort()
                : plugin.getConfigManager().getWebMapPort();
        String baseUrl = "http://" + host + ":" + port;

        if (webServer != null && webServer.isRunning()) {
            sendLang(sender, lang, "web.status_running");
            sendLang(sender, lang, "web.url_index", Map.of("url", baseUrl + "/"));
            sendLang(sender, lang, "web.url_svg", Map.of("url", baseUrl + "/map.svg"));
        } else {
            sendLang(sender, lang, "web.status_stopped", Map.of("url", baseUrl + "/"));
        }
    }

    private void handleEditorCommand(CommandSender sender, LanguageManager lang) {
        if (!sender.hasPermission("atrain.admin")) {
            sendLang(sender, lang, "error.no_permission");
            return;
        }
        var webServer = plugin.getWebMapServer();
        String host = resolveWebHost();
        int port = (webServer != null && webServer.isRunning())
                ? webServer.getPort()
                : plugin.getConfigManager().getWebMapPort();
        String editorUrl = "http://" + host + ":" + port + "/?tab=editor";
        if (webServer == null || !webServer.isRunning()) {
            sendLang(sender, lang, "web.status_stopped", Map.of("url", editorUrl));
            return;
        }
        if (sender instanceof Player p) {
            Component comp = TextUtil.component("<gold>[ATrain] <white>網頁編輯面板：<aqua><click:open_url:'" + editorUrl + "'><underlined>" + editorUrl + "</underlined></click>")
                    .append(TextUtil.component("\n<gray>編輯完成後請複製網頁產生的 <yellow>/tr apply <代碼></yellow> 並在此貼上執行。"));
            p.sendMessage(comp);
        } else {
            sender.sendMessage("網頁編輯面板: " + editorUrl);
            sender.sendMessage("編輯完成後請在管理員聊天室或終端機貼上 /tr apply <代碼>");
        }
    }

    private void handleApplyCommand(CommandSender sender, String[] args, LanguageManager lang) {
        if (!sender.hasPermission("atrain.admin")) {
            sendLang(sender, lang, "error.no_permission");
            return;
        }
        if (args.length < 2 || args[1].isBlank()) {
            String usage = "<yellow>用法: /tr apply <網頁編輯代碼>";
            if (sender instanceof Player p) TextUtil.send(p, usage);
            else sender.sendMessage(TextUtil.colorize(usage));
            return;
        }
        var editorMgr = plugin.getWebEditorManager();
        if (editorMgr == null) {
            String err = "<red>網頁編輯器服務尚未初始化。";
            if (sender instanceof Player p) TextUtil.send(p, err);
            else sender.sendMessage(TextUtil.colorize(err));
            return;
        }
        var result = editorMgr.applySession(args[1]);
        String colorPrefix = result.success() ? "<green>✔ " : "<red>✖ ";
        if (sender instanceof Player p) {
            TextUtil.send(p, colorPrefix + result.message());
        } else {
            sender.sendMessage(TextUtil.colorize(colorPrefix + result.message()));
        }
    }

    private String resolveWebHost() {
        String cfgHost = plugin.getConfigManager().getWebMapHost();
        if (cfgHost == null || cfgHost.isBlank()
                || "0.0.0.0".equals(cfgHost.trim())
                || "::".equals(cfgHost.trim())) {
            String serverIp = Bukkit.getIp();
            return (serverIp != null && !serverIp.isBlank()) ? serverIp.trim() : "localhost";
        }
        return cfgHost.trim();
    }

    private void handleSignCommand(CommandSender sender, String[] args, LanguageManager lang) {
        if (args.length < 2) {
            sendLang(sender, lang, "sign.usage");
            return;
        }
        var signMgr = plugin.getStationSignManager();
        var stopMgr = plugin.getStopManager();
        String sub = args[1].toLowerCase(Locale.ROOT);

        switch (sub) {
            case "bind" -> {
                if (!(sender instanceof Player p)) {
                    sendLang(sender, lang, "error.players_only");
                    return;
                }
                Block target = p.getTargetBlockExact(5);
                if (target == null || !(target.getState() instanceof Sign)) {
                    sendLang(sender, lang, "sign.need_target");
                    return;
                }
                Stop stop;
                SignDirectionMode mode = SignDirectionMode.AUTO;
                if (args.length < 3 || "auto".equalsIgnoreCase(args[2]) && stopMgr.getStop(args[2]) == null) {
                    stop = signMgr.findNearestStop(target.getLocation(), 32.0);
                    if (stop == null) {
                        stop = signMgr.findNearestStop(p.getLocation(), 32.0);
                    }
                    if (stop == null) {
                        TextUtil.send(p, "<red>附近 32 格內找不到任何車站，請站在車站旁或指定站點 ID。");
                        return;
                    }
                    if (args.length >= 3) {
                        SignDirectionMode parsed = parseSignDirectionMode(args[2]);
                        if (parsed != null) mode = parsed;
                    }
                } else {
                    SignDirectionMode maybeMode = args.length == 3 ? parseSignDirectionMode(args[2]) : null;
                    if (maybeMode != null && stopMgr.getStop(args[2]) == null) {
                        stop = signMgr.findNearestStop(target.getLocation(), 32.0);
                        if (stop == null) {
                            stop = signMgr.findNearestStop(p.getLocation(), 32.0);
                        }
                        if (stop == null) {
                            TextUtil.send(p, "<red>附近 32 格內找不到任何車站，請站在車站旁或指定站點 ID。");
                            return;
                        }
                        mode = maybeMode;
                    } else {
                        stop = stopMgr.getStop(args[2]);
                        if (stop == null) {
                            sendLang(sender, lang, "stop.not_found", Map.of("id", args[2]));
                            return;
                        }
                    }
                }
                if (!stopMgr.canManageStop(p, stop) && !p.hasPermission("atrain.sign.edit")) {
                    sendLang(sender, lang, "error.no_permission");
                    return;
                }
                StationSign existing = signMgr.getSignAt(target.getLocation());
                if (existing != null) {
                    Stop existingStop = stopMgr.getStop(existing.getStopId());
                    if (!p.hasPermission("atrain.sign.edit")
                            && (existingStop == null || !stopMgr.canManageStop(p, existingStop))) {
                        sendLang(sender, lang, "error.no_permission");
                        return;
                    }
                }
                if (!p.hasPermission("atrain.sign.edit")
                        && !isWithinStationSignRange(target.getLocation(), stop, 32.0)) {
                    TextUtil.send(p, "<red>無權限：告示牌必須位於站點 32 格範圍內。");
                    return;
                }
                if (args.length >= 4) {
                    SignDirectionMode explicitMode = parseSignDirectionMode(args[3]);
                    if (explicitMode == null) {
                        sendLang(sender, lang, "sign.bind_usage");
                        return;
                    }
                    mode = explicitMode;
                }
                SignChangeEvent checkEvent = new SignChangeEvent(
                        target,
                        p,
                        new ArrayList<>(List.of(Component.empty(), Component.empty(), Component.empty(), Component.empty())),
                        Side.FRONT
                );
                Bukkit.getPluginManager().callEvent(checkEvent);
                if (checkEvent.isCancelled()) {
                    sendLang(sender, lang, "error.no_permission");
                    return;
                }
                if (signMgr.bindSign(target.getLocation(), stop.getId(), mode)) {
                    signMgr.refreshSignsForStop(stop.getId());
                    sendLang(sender, lang, "sign.bound", Map.of(
                            "stop", TextUtil.escapePlain(stop.getDisplayName()),
                            "mode", mode.name()));
                } else {
                    sendLang(sender, lang, "sign.bind_failed");
                }
            }
            case "unbind" -> {
                if (!(sender instanceof Player p)) {
                    sendLang(sender, lang, "error.players_only");
                    return;
                }
                Block target = p.getTargetBlockExact(5);
                if (target == null || !(target.getState() instanceof Sign)) {
                    sendLang(sender, lang, "sign.need_target");
                    return;
                }
                StationSign existing = signMgr.getSignAt(target.getLocation());
                if (existing == null) {
                    sendLang(sender, lang, "sign.not_bound");
                    return;
                }
                Stop stop = stopMgr.getStop(existing.getStopId());
                if (!p.hasPermission("atrain.sign.edit") && !stopMgr.canManageStop(p, stop)) {
                    sendLang(sender, lang, "error.no_permission");
                    return;
                }
                signMgr.unbindSign(target.getLocation());
                sendLang(sender, lang, "sign.unbound");
            }
            case "refresh" -> {
                if (args.length >= 3) {
                    Stop stop = stopMgr.getStop(args[2]);
                    if (stop == null) {
                        if (sender instanceof Player p
                                && !p.hasPermission("atrain.sign.edit")
                                && !p.hasPermission("atrain.admin")) {
                            sendLang(sender, lang, "error.no_permission");
                        } else {
                            sendLang(sender, lang, "stop.not_found", Map.of("id", args[2]));
                        }
                        return;
                    }
                    if (sender instanceof Player p
                            && !p.hasPermission("atrain.sign.edit")
                            && !stopMgr.canManageStop(p, stop)) {
                        sendLang(sender, lang, "error.no_permission");
                        return;
                    }
                    signMgr.refreshSignsForStop(stop.getId());
                    sendLang(sender, lang, "sign.refreshed_stop",
                            Map.of("stop", TextUtil.escapePlain(stop.getDisplayName())));
                } else {
                    if (sender instanceof Player p
                            && !p.hasPermission("atrain.sign.edit")
                            && !p.hasPermission("atrain.station.edit")
                            && !p.hasPermission("atrain.admin")) {
                        sendLang(sender, lang, "error.no_permission");
                        return;
                    }
                    signMgr.refreshAllSigns();
                    sendLang(sender, lang, "sign.refreshed_all");
                }
            }
            case "image", "svg" -> handleSignImageCommand(sender, args, lang, signMgr, stopMgr);
            default -> sendLang(sender, lang, "sign.usage");
        }
    }

    private void handleSignImageCommand(
            CommandSender sender,
            String[] args,
            LanguageManager lang,
            com.avery.atrain.sign.StationSignManager signMgr,
            com.avery.atrain.manager.StopManager stopMgr
    ) {
        Stop stop = null;
        SignDirectionMode mode = SignDirectionMode.AUTO;
        ImageExecuteMode executeMode = ImageExecuteMode.NONE;
        if (args.length >= 3) {
            ImageExecuteMode maybeExec = parseImageExecuteMode(args[2]);
            SignDirectionMode maybeMode = parseSignDirectionMode(args[2]);
            if (maybeExec != null && stopMgr.getStop(args[2]) == null) {
                executeMode = maybeExec;
            } else if (maybeMode != null && stopMgr.getStop(args[2]) == null) {
                mode = maybeMode;
            } else {
                stop = stopMgr.getStop(args[2]);
                if (stop == null) {
                    if (sender instanceof Player p
                            && !p.hasPermission("atrain.sign.edit")
                            && !p.hasPermission("atrain.admin")) {
                        sendLang(sender, lang, "error.no_permission");
                    } else {
                        sendLang(sender, lang, "stop.not_found", Map.of("id", args[2]));
                    }
                    return;
                }
            }
        }
        if (stop == null) {
            if (!(sender instanceof Player p)) {
                sender.sendMessage(TextUtil.component("§c請指定站點 ID：/train sign image <stopId> [auto|forward|return] [true|false]"));
                return;
            }
            stop = signMgr.findNearestStop(p.getLocation(), 32.0);
            if (stop == null) {
                TextUtil.send(p, "<red>附近 32 格內找不到任何車站，請指定站點 ID。");
                return;
            }
        }
        if (sender instanceof Player p
                && !p.hasPermission("atrain.sign.edit")
                && !stopMgr.canManageStop(p, stop)) {
            sendLang(sender, lang, "error.no_permission");
            return;
        }
        if (args.length >= 4) {
            ImageExecuteMode maybeExec = parseImageExecuteMode(args[3]);
            if (maybeExec != null) {
                executeMode = maybeExec;
            } else {
                SignDirectionMode explicitMode = parseSignDirectionMode(args[3]);
                if (explicitMode == null) {
                    sender.sendMessage(TextUtil.component("§c無效的參數，請使用 auto、forward、return 或 true / false。"));
                    return;
                }
                mode = explicitMode;
            }
        }
        if (args.length >= 5) {
            ImageExecuteMode maybeExec = parseImageExecuteMode(args[4]);
            if (maybeExec == null) {
                sender.sendMessage(TextUtil.component("§c無效的自動執行參數，請使用 true 或 false。"));
                return;
            }
            executeMode = maybeExec;
        }

        Location playerLoc = (sender instanceof Player p) ? p.getLocation() : null;
        SignDirectionMode effectiveMode = resolveImageDirectionMode(stop, mode, playerLoc);
        String dirParam = (effectiveMode == SignDirectionMode.RETURN) ? "return" : "forward";
        var generator = new com.avery.atrain.web.StationSignboardGenerator(plugin);
        var data = generator.resolveData(stop, effectiveMode, null, null);
        String svg = generator.generateSvg(data);

        File outDir = new File(plugin.getDataFolder(), "signs-svg");
        if (!outDir.exists()) {
            outDir.mkdirs();
        }
        String safeFileId = stop.getId().replaceAll("[^A-Za-z0-9_\\-]", "_");
        String mapName = safeFileId + "_" + dirParam;
        File outFile = new File(outDir, mapName + ".svg");
        try {
            Files.writeString(outFile.toPath(), svg, StandardCharsets.UTF_8);
        } catch (IOException e) {
            sender.sendMessage(TextUtil.component("§c寫入 SVG 檔案失敗：" + e.getMessage()));
            return;
        }

        String dirLabel = (effectiveMode == SignDirectionMode.RETURN) ? "回程" : "去程";
        sender.sendMessage(TextUtil.component("§a已生成車站看板 SVG（§f" + TextUtil.escapePlain(data.stationName())
                + "§a / " + dirLabel + "）：§7plugins/atrain/signs-svg/" + outFile.getName()));

        var webServer = plugin.getWebMapServer();
        if (webServer != null && webServer.isRunning()) {
            String host = resolveWebHost();
            int port = webServer.getPort();
            String encodedId = URLEncoder.encode(stop.getId(), StandardCharsets.UTF_8).replace("+", "%20");
            String svgUrl = "http://" + host + ":" + port + "/sign/" + encodedId + ".svg?dir=" + dirParam;
            String pngUrl = "http://" + host + ":" + port + "/sign/" + encodedId + ".png?dir=" + dirParam;
            String ifCmd = buildImageFrameCommand(safeFileId, dirParam, pngUrl);

            sender.sendMessage(TextUtil.component("§7SVG 預覽: §b" + svgUrl)
                    .clickEvent(ClickEvent.openUrl(svgUrl))
                    .hoverEvent(HoverEvent.showText(TextUtil.component("§e點擊開啟 SVG 看板預覽"))));
            sender.sendMessage(TextUtil.component("§7PNG (2×3): §b" + pngUrl)
                    .clickEvent(ClickEvent.openUrl(pngUrl))
                    .hoverEvent(HoverEvent.showText(TextUtil.component("§e點擊開啟 384×256 PNG 地圖繪"))));

            boolean hasImageFrame = com.avery.atrain.sign.ImageFrameHook.isEnabled();
            String prefix = hasImageFrame ? "§a[ImageFrame] 點此套用 2×3 地圖繪指令: §f" : "§e[可選 ImageFrame] 2×3 布置指令: §f";
            sender.sendMessage(TextUtil.component(prefix + ifCmd)
                    .clickEvent(ClickEvent.suggestCommand(ifCmd))
                    .hoverEvent(HoverEvent.showText(TextUtil.component("§e點擊填入指令到聊天框"))));

            if (executeMode != ImageExecuteMode.NONE) {
                executeImageFrameForPlayer(sender, stop, dirParam, mapName, ifCmd, executeMode);
            }
        } else {
            sender.sendMessage(TextUtil.component("§e提示：目前 Web 伺服器未啟動，僅輸出本機 SVG 檔案；啟用 web-map 後即可搭配 ImageFrame 透過 URL 載入 2×3 地圖繪。"));
        }
    }

    private void executeImageFrameForPlayer(
            CommandSender sender,
            Stop stop,
            String dirParam,
            String mapName,
            String ifCmd,
            ImageExecuteMode executeMode
    ) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage(TextUtil.component("§c僅玩家可自動執行 ImageFrame 地圖繪建立指令。"));
            return;
        }
        if (!com.avery.atrain.sign.ImageFrameHook.isEnabled()) {
            p.sendMessage(TextUtil.component("§c伺服器未啟用 ImageFrame 插件，無法自動執行地圖繪指令。"));
            return;
        }
        String createRawCmd = ifCmd.startsWith("/") ? ifCmd.substring(1) : ifCmd;
        if (executeMode == ImageExecuteMode.REPLACE) {
            String deleteCmd = buildImageFrameDeleteCommand(mapName);
            p.performCommand(deleteCmd.startsWith("/") ? deleteCmd.substring(1) : deleteCmd);
            p.sendMessage(TextUtil.component("§e正在刪除舊地圖畫並重新建立：§f" + mapName));
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (p.isOnline()) {
                    p.performCommand(createRawCmd);
                }
            }, 2L);
            return;
        }

        if (com.avery.atrain.sign.ImageFrameHook.hasMapForPlayer(p, mapName)) {
            String replaceCmd = buildImageFrameReplaceCommand(stop.getId(), dirParam);
            String deleteCmd = buildImageFrameDeleteCommand(mapName);
            p.sendMessage(TextUtil.component("§c您已經建立過同名的地圖畫了！（§f" + mapName + "§c）"));
            p.sendMessage(TextUtil.component("§e是否取代原本的地圖畫？ ")
                    .append(TextUtil.component("§a[✔ 取代原本的]")
                            .clickEvent(ClickEvent.runCommand(replaceCmd))
                            .hoverEvent(HoverEvent.showText(TextUtil.component("§e點擊自動執行刪除並重新建立 " + mapName))))
                    .append(TextUtil.component("  "))
                    .append(TextUtil.component("§c[" + deleteCmd + "]")
                            .clickEvent(ClickEvent.suggestCommand(deleteCmd))
                            .hoverEvent(HoverEvent.showText(TextUtil.component("§e點擊填入刪除指令到聊天框")))));
            return;
        }

        p.performCommand(createRawCmd);
        p.sendMessage(TextUtil.component("§a已以您的身份執行 ImageFrame 地圖繪指令：§f" + mapName));
    }

    public enum ImageExecuteMode {
        NONE,
        EXECUTE,
        REPLACE
    }

    public static ImageExecuteMode parseImageExecuteMode(String raw) {
        if (raw == null) return null;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "true", "yes", "y", "1", "exec", "run" -> ImageExecuteMode.EXECUTE;
            case "false", "no", "n", "0" -> ImageExecuteMode.NONE;
            case "replace", "overwrite", "取代" -> ImageExecuteMode.REPLACE;
            default -> null;
        };
    }

    public static String buildImageFrameDeleteCommand(String mapName) {
        return "/imageframe delete " + mapName;
    }

    public static String buildImageFrameReplaceCommand(String stopId, String dirParam) {
        return "/train sign image " + stopId + " " + dirParam + " replace";
    }

    /** 依請求模式與玩家目前位置自動判定生圖方向（未明確指定時優先依月台位置切換去/回程） */
    public static SignDirectionMode resolveImageDirectionMode(Stop stop, SignDirectionMode requestedMode, Location playerLoc) {
        if (requestedMode == SignDirectionMode.FORWARD || requestedMode == SignDirectionMode.RETURN) {
            return requestedMode;
        }
        if (stop != null && playerLoc != null && stop.isCloserToReturnPlatform(playerLoc)) {
            return SignDirectionMode.RETURN;
        }
        return SignDirectionMode.FORWARD;
    }

    /** 組合 ImageFrame 3×2 合併地圖繪建立指令 */
    public static String buildImageFrameCommand(String safeFileId, String dirParam, String pngUrl) {
        return "/imageframe create " + safeFileId + "_" + dirParam + " " + pngUrl + " 3 2 combined";
    }

    public static boolean isWithinStationSignRange(Location signLoc, Stop stop, double maxDistance) {
        if (signLoc == null || signLoc.getWorld() == null || stop == null) {
            return false;
        }
        String stopWorld = stop.getWorld();
        if (stopWorld == null || !stopWorld.equals(signLoc.getWorld().getName())) {
            return false;
        }
        double maxDistSq = maxDistance * maxDistance;
        Location primaryRail = stop.getPrimaryRailLocation();
        if (primaryRail != null && primaryRail.getWorld() != null
                && primaryRail.getWorld().equals(signLoc.getWorld())
                && primaryRail.distanceSquared(signLoc) <= maxDistSq) {
            return true;
        }
        for (Location goldLoc : stop.getGoldLocations(signLoc.getWorld())) {
            if (goldLoc.distanceSquared(signLoc) <= maxDistSq) {
                return true;
            }
        }
        return false;
    }

    private static SignDirectionMode parseSignDirectionMode(String raw) {
        if (raw == null) return null;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "auto" -> SignDirectionMode.AUTO;
            case "forward", "fwd", "f", "去程" -> SignDirectionMode.FORWARD;
            case "return", "reverse", "ret", "rev", "r", "回程" -> SignDirectionMode.RETURN;
            default -> null;
        };
    }

    private void handleStationCommand(CommandSender sender, String[] args, LanguageManager lang) {
        if (args.length < 2) {
            sendLang(sender, lang, "station.cmd_usage");
            return;
        }
        String sub = args[1].toLowerCase(Locale.ROOT);
        if (!List.of("public", "allow", "disallow", "fare", "english", "info").contains(sub)) {
            sendLang(sender, lang, "station.cmd_usage");
            return;
        }
        if (!canUseStationCommand(sender)) {
            sendLang(sender, lang, "error.no_permission");
            return;
        }
        if (args.length < 3) {
            sendLang(sender, lang, "station." + sub + "_usage");
            return;
        }

        Stop stop = plugin.getStopManager().getStop(args[2]);
        if (stop == null) {
            if (sender instanceof Player p
                    && !p.hasPermission("atrain.station.edit")
                    && !p.hasPermission("atrain.admin")) {
                sendLang(sender, lang, "error.no_permission");
            } else {
                sendLang(sender, lang, "stop.not_found", Map.of("id", args[2]));
            }
            return;
        }
        if (sender instanceof Player p && !plugin.getStopManager().canManageStop(p, stop)) {
            sendLang(sender, lang, "error.no_permission");
            return;
        }

        switch (sub) {
            case "public" -> {
                if (args.length < 4) {
                    sendLang(sender, lang, "station.public_usage");
                    return;
                }
                String rawBool = args[3].toLowerCase(Locale.ROOT);
                if (!"true".equals(rawBool) && !"false".equals(rawBool)) {
                    sendLang(sender, lang, "station.public_usage");
                    return;
                }
                boolean pub = Boolean.parseBoolean(rawBool);
                stop.setPublicAccess(pub);
                plugin.getDataStore().save();
                invalidateWebCache();
                sendLang(sender, lang, pub ? "stop.public_enabled" : "stop.public_disabled",
                        Map.of("stop", TextUtil.escapePlain(stop.getDisplayName())));
            }
            case "allow" -> {
                if (args.length < 4) {
                    sendLang(sender, lang, "station.allow_usage");
                    return;
                }
                ResolvedPlayer target = resolvePlayer(args[3], null);
                if (target == null) {
                    sendLang(sender, lang, "station.player_not_found", Map.of("player", TextUtil.escapePlain(args[3])));
                    return;
                }
                stop.addAllowedPlayer(target.uuid());
                plugin.getDataStore().save();
                sendLang(sender, lang, "station.allow_added",
                        Map.of("stop", TextUtil.escapePlain(stop.getDisplayName()), "player", TextUtil.escapePlain(target.name())));
            }
            case "disallow" -> {
                if (args.length < 4) {
                    sendLang(sender, lang, "station.disallow_usage");
                    return;
                }
                ResolvedPlayer target = resolvePlayer(args[3], stop);
                if (target == null || !stop.isAllowed(target.uuid())) {
                    sendLang(sender, lang, "station.allow_not_in_list",
                            Map.of("stop", TextUtil.escapePlain(stop.getDisplayName()), "player", TextUtil.escapePlain(args[3])));
                    return;
                }
                stop.removeAllowedPlayer(target.uuid());
                plugin.getDataStore().save();
                sendLang(sender, lang, "station.allow_removed",
                        Map.of("stop", TextUtil.escapePlain(stop.getDisplayName()), "player", TextUtil.escapePlain(target.name())));
            }
            case "fare" -> {
                if (args.length < 4) {
                    sendLang(sender, lang, "station.fare_usage");
                    return;
                }
                FareMode mode = parseFareMode(args[3]);
                if (mode == null) {
                    sendLang(sender, lang, "station.fare_usage");
                    return;
                }
                if (mode == FareMode.FLAT || mode == FareMode.PER_BLOCK) {
                    if (args.length < 5) {
                        sendLang(sender, lang, "station.fare_amount_required");
                        return;
                    }
                    Double parsed = parseFareAmount(sender, lang, args[4]);
                    if (parsed == null) return;
                    double amount = parsed;
                    stop.setFareMode(mode);
                    if (mode == FareMode.FLAT) {
                        stop.setFlatFare(amount);
                    } else {
                        stop.setFarePerBlock(amount);
                    }
                } else {
                    stop.setFareMode(FareMode.FREE);
                }
                plugin.getDataStore().save();
                invalidateWebCache();
                sendLang(sender, lang, "station.fare_updated", Map.of(
                        "stop", TextUtil.escapePlain(stop.getDisplayName()),
                        "fare", formatFareText(sender, lang, stop)));
            }
            case "english" -> {
                if (args.length < 4) {
                    sendLang(sender, lang, "station.english_usage");
                    return;
                }
                String value = String.join(" ", java.util.Arrays.copyOfRange(args, 3, args.length)).trim();
                if (value.isEmpty() || "-".equals(value) || "clear".equalsIgnoreCase(value)) {
                    stop.setEnglishName("");
                    plugin.getDataStore().save();
                    invalidateWebCache();
                    if (plugin.getStationSignManager() != null) {
                        plugin.getStationSignManager().refreshSignsForStop(stop.getId());
                    }
                    sendLang(sender, lang, "stop.english_name_cleared",
                            Map.of("stop", TextUtil.escapePlain(stop.getDisplayName())));
                } else {
                    stop.setEnglishName(value);
                    plugin.getDataStore().save();
                    invalidateWebCache();
                    if (plugin.getStationSignManager() != null) {
                        plugin.getStationSignManager().refreshSignsForStop(stop.getId());
                    }
                    sendLang(sender, lang, "stop.english_name_set",
                            Map.of("name", TextUtil.escapePlain(stop.getEnglishName())));
                }
            }
            case "info" -> sendStationInfo(sender, lang, stop);
        }
    }

    private void handleLineCommand(CommandSender sender, String[] args, LanguageManager lang) {
        if (!sender.hasPermission("atrain.station.edit") && !sender.hasPermission("atrain.admin")) {
            sendLang(sender, lang, "error.no_permission");
            return;
        }
        if (args.length < 2 || !"fare".equalsIgnoreCase(args[1])) {
            sendLang(sender, lang, "line.fare_usage");
            return;
        }
        if (args.length < 4) {
            sendLang(sender, lang, "line.fare_usage");
            return;
        }
        Line line = plugin.getLineManager().getLine(args[2]);
        if (line == null) {
            sendLang(sender, lang, "line.not_found", Map.of("id", TextUtil.escapePlain(args[2])));
            return;
        }
        FareMode mode = parseFareMode(args[3]);
        if (mode == null) {
            sendLang(sender, lang, "line.fare_usage");
            return;
        }
        double amount = 0.0;
        if (mode == FareMode.FLAT || mode == FareMode.PER_BLOCK) {
            if (args.length < 5) {
                sendLang(sender, lang, "station.fare_amount_required");
                return;
            }
            Double parsed = parseFareAmount(sender, lang, args[4]);
            if (parsed == null) return;
            amount = parsed;
        }
        int updated = plugin.getLineManager().applyFareToLine(line.getId(), mode, amount);
        String modeKey = switch (mode) {
            case FREE -> "station.fare_free";
            case FLAT -> "station.fare_flat";
            case PER_BLOCK -> "station.fare_per_block";
        };
        String modeLabel = sender instanceof Player p ? lang.get(p, modeKey) : lang.getRaw(lang.getDefaultLanguage(), modeKey);
        String amountStr = amount == Math.rint(amount)
                ? String.valueOf((long) amount)
                : String.format(Locale.ROOT, "%.2f", amount);
        sendLang(sender, lang, "line.fare_updated", Map.of(
                "line", TextUtil.escapePlain(line.getDisplayName()),
                "mode", modeLabel,
                "amount", amountStr,
                "count", String.valueOf(Math.max(0, updated))));
    }

    private Double parseFareAmount(CommandSender sender, LanguageManager lang, String raw) {
        double amount;
        try {
            amount = Double.parseDouble(raw);
        } catch (NumberFormatException e) {
            sendLang(sender, lang, "stop.fare_invalid");
            return null;
        }
        if (!Double.isFinite(amount)) {
            sendLang(sender, lang, "stop.fare_invalid");
            return null;
        }
        if (amount < 0.0) {
            sendLang(sender, lang, "stop.fare_negative");
            return null;
        }
        if (amount > Stop.MAX_FARE) {
            String msg = "<red>票價金額不可超過 1,000,000,000。";
            if (sender instanceof Player p) {
                TextUtil.send(p, msg);
            } else {
                sender.sendMessage(TextUtil.colorize(msg));
            }
            return null;
        }
        return amount;
    }

    private void sendStationInfo(CommandSender sender, LanguageManager lang, Stop stop) {
        String owner = (stop.getOwnerUuid() != null && !stop.getOwnerName().isBlank())
                ? TextUtil.escapePlain(stop.getOwnerName())
                : langText(sender, lang, "station.owner_system");
        String access = stop.isPublicAccess()
                ? langText(sender, lang, "station.access_public")
                : langText(sender, lang, "station.access_private");
        String fare = formatFareText(sender, lang, stop);
        String prev = plugin.getStopManager().resolveDisplayPrev(stop);
        String next = plugin.getStopManager().resolveDisplayNext(stop);

        sendLang(sender, lang, "station.info_header", Map.of(
                "name", TextUtil.escapePlain(stop.getDisplayName()),
                "id", TextUtil.escapePlain(stop.getId())));
        sendLang(sender, lang, "station.info_owner", Map.of("owner", owner));
        sendLang(sender, lang, "station.info_access", Map.of(
                "access", access,
                "count", String.valueOf(stop.getAllowedPlayers().size())));
        sendLang(sender, lang, "station.info_fare", Map.of("fare", fare));
        sendLang(sender, lang, "station.info_neighbors", Map.of(
                "prev", prev != null && !prev.isBlank() ? TextUtil.escapePlain(prev) : "-",
                "name", TextUtil.escapePlain(stop.getDisplayName()),
                "next", next != null && !next.isBlank() ? TextUtil.escapePlain(next) : "-"));
    }

    private String formatFareText(CommandSender sender, LanguageManager lang, Stop stop) {
        FareMode mode = stop.getFareMode();
        return switch (mode) {
            case FREE -> langText(sender, lang, "station.fare_free");
            case FLAT -> langText(sender, lang, "station.fare_flat") + " (" + formatAmount(stop.getFlatFare()) + ")";
            case PER_BLOCK -> langText(sender, lang, "station.fare_per_block") + " (" + formatAmount(stop.getFarePerBlock()) + "/block)";
        };
    }

    private static String formatAmount(double amount) {
        if (!Double.isFinite(amount) || amount <= 0.0) return "0";
        return amount == Math.rint(amount)
                ? String.valueOf((long) amount)
                : String.format(Locale.ROOT, "%.2f", amount);
    }

    private static FareMode parseFareMode(String raw) {
        if (raw == null) return null;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "free" -> FareMode.FREE;
            case "flat" -> FareMode.FLAT;
            case "per_block" -> FareMode.PER_BLOCK;
            default -> null;
        };
    }

    private record ResolvedPlayer(UUID uuid, String name) {}

    private ResolvedPlayer resolvePlayer(String name, Stop fallbackStop) {
        Player online = Bukkit.getPlayerExact(name);
        if (online != null) {
            return new ResolvedPlayer(online.getUniqueId(), online.getName());
        }
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(name);
        if (cached != null) {
            String resolvedName = cached.getName() != null ? cached.getName() : name;
            return new ResolvedPlayer(cached.getUniqueId(), resolvedName);
        }
        if (fallbackStop != null) {
            for (UUID uuid : fallbackStop.getAllowedPlayers()) {
                OfflinePlayer op = Bukkit.getOfflinePlayer(uuid);
                if (op.getName() != null && op.getName().equalsIgnoreCase(name)) {
                    return new ResolvedPlayer(uuid, op.getName());
                }
            }
        }
        return null;
    }

    private void invalidateWebCache() {
        if (plugin.getWebMapServer() != null) {
            plugin.getWebMapServer().invalidateCache();
        }
    }

    private void handleUpdateCommand(CommandSender sender, String[] args) {
        if (!sender.hasPermission("atrain.admin")) {
            sendLang(sender, plugin.getLanguageManager(), "error.no_permission");
            return;
        }

        if (args.length <= 1 || "check".equalsIgnoreCase(args[1])) {
            plugin.getUpdateService().checkUpdate(sender);
        } else if ("download".equalsIgnoreCase(args[1])) {
            String track = args.length > 2 ? args[2] : "auto";
            plugin.getUpdateService().downloadUpdate(sender, track);
        } else {
            sender.sendMessage(TextUtil.colorize("<yellow>用法: /train update [check|download] [release|beta|auto]"));
        }
    }

    private void openGui(CommandSender sender, LanguageManager lang) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage(TextUtil.colorize(lang.getRaw(lang.getDefaultLanguage(), "error.players_only")));
            return;
        }
        if (p.hasPermission("atrain.admin") || p.hasPermission("atrain.gui")) {
            plugin.getGuiManager().openMain(p);
        } else {
            // 所有玩家打 /tr 預設均可開啟站點導覽選單（除非被權限插件顯式設為 false）
            if (p.isPermissionSet("atrain.user") && !p.hasPermission("atrain.user")) {
                TextUtil.send(p, lang.get(p, "error.no_permission"));
                return;
            }
            plugin.getGuiManager().openGuideMain(p);
        }
    }

    /** 對準調速方塊開啟編輯 GUI（右鍵無反應時的後備方式） */
    private void openSpeedBlock(CommandSender sender, LanguageManager lang) {
        if (!(sender instanceof Player p)) {
            sender.sendMessage(TextUtil.colorize(lang.getRaw(lang.getDefaultLanguage(), "error.players_only")));
            return;
        }
        var target = SpeedBlockInteract.rayTarget(p, 6);
        if (target == null) {
            TextUtil.send(p, lang.get(p, "speed_block.look_at_block"));
            return;
        }
        if (!SpeedBlockInteract.tryOpenEditor(plugin, p, target)) {
            TextUtil.send(p, lang.get(p, "speed_block.not_target"));
        }
    }

    private void sendHelp(CommandSender sender) {
        var lang = plugin.getLanguageManager();
        String langCode = sender instanceof Player p
                ? lang.getPlayerLanguage(p)
                : lang.getDefaultLanguage();
        List<String> lines = Arrays.asList(
                lang.getRaw(langCode, "command.help_header"),
                lang.getRaw(langCode, "command.help_gui"),
                lang.getRaw(langCode, "command.help_stops"),
                lang.getRaw(langCode, "command.help_lines"),
                lang.getRaw(langCode, "command.help_speed"),
                lang.getRaw(langCode, "command.help_web"),
                lang.getRaw(langCode, "command.help_sign"),
                lang.getRaw(langCode, "command.help_station"),
                lang.getRaw(langCode, "command.help_version"),
                "<gold>/train update <white>- 檢查與下載最新插件版本 (Release/Beta)",
                lang.getRaw(langCode, "command.help_lang"),
                lang.getRaw(langCode, "command.help_reload")
        );
        for (String line : lines) {
            sender.sendMessage(TextUtil.colorize(line));
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> options = new ArrayList<>(List.of("gui", "help", "web"));
            if (sender.hasPermission("atrain.gui") || sender.hasPermission("atrain.admin")) {
                options.add("stops");
                options.add("lines");
            }
            if (sender.hasPermission("atrain.speed.edit") || sender.hasPermission("atrain.admin")) {
                options.add("speed");
            }
            if (canUseSignCommand(sender)) {
                options.add("sign");
            }
            if (canUseStationCommand(sender)) {
                options.add("station");
            }
            if (sender.hasPermission("atrain.station.edit") || sender.hasPermission("atrain.admin")) {
                options.add("line");
            }
            if (sender.hasPermission("atrain.admin")) {
                options.add("editor");
                options.add("apply");
                options.add("version");
                options.add("update");
                options.add("reload");
            }
            return filter(options, args[0]);
        }

        String root = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2) {
            return switch (root) {
                case "update" -> sender.hasPermission("atrain.admin")
                        ? filter(List.of("check", "download"), args[1]) : List.of();
                case "web" -> sender.hasPermission("atrain.admin")
                        ? filter(List.of("reload", "editor"), args[1]) : List.of();
                case "sign" -> canUseSignCommand(sender)
                        ? filter(List.of("bind", "unbind", "refresh", "image", "svg"), args[1]) : List.of();
                case "station" -> canUseStationCommand(sender)
                        ? filter(List.of("public", "allow", "disallow", "fare", "english", "info"), args[1]) : List.of();
                case "line" -> (sender.hasPermission("atrain.station.edit") || sender.hasPermission("atrain.admin"))
                        ? filter(List.of("fare"), args[1]) : List.of();
                default -> List.of();
            };
        }

        String sub = args[1].toLowerCase(Locale.ROOT);
        if (args.length == 3) {
            if ("update".equals(root) && "download".equals(sub) && sender.hasPermission("atrain.admin")) {
                return filter(List.of("release", "beta", "auto"), args[2]);
            }
            if ("sign".equals(root) && ("image".equals(sub) || "svg".equals(sub)) && canUseSignCommand(sender)) {
                List<String> suggestions = new ArrayList<>();
                suggestions.add("auto");
                suggestions.addAll(accessibleStopIds(sender, "sign"));
                return filter(suggestions, args[2]);
            }
            if ("sign".equals(root) && ("bind".equals(sub) || "refresh".equals(sub)) && canUseSignCommand(sender)) {
                return filter(accessibleStopIds(sender, "sign"), args[2]);
            }
            if ("station".equals(root) && List.of("public", "allow", "disallow", "fare", "english", "info").contains(sub)
                    && canUseStationCommand(sender)) {
                return filter(accessibleStopIds(sender, "station"), args[2]);
            }
            if ("line".equals(root) && "fare".equals(sub)
                    && (sender.hasPermission("atrain.station.edit") || sender.hasPermission("atrain.admin"))) {
                List<String> lineIds = new ArrayList<>();
                for (Line l : plugin.getLineManager().getAllLines()) {
                    lineIds.add(l.getId());
                }
                return filter(lineIds, args[2]);
            }
            return List.of();
        }

        if (args.length == 4) {
            if ("sign".equals(root) && "bind".equals(sub) && canUseSignCommand(sender)) {
                return filter(List.of("auto", "forward", "return"), args[3]);
            }
            if ("sign".equals(root) && ("image".equals(sub) || "svg".equals(sub)) && canUseSignCommand(sender)) {
                if (parseSignDirectionMode(args[2]) != null && plugin.getStopManager().getStop(args[2]) == null) {
                    return filter(List.of("true", "false"), args[3]);
                }
                return filter(List.of("auto", "forward", "return", "true", "false"), args[3]);
            }
            if ("station".equals(root) && canUseStationCommand(sender)) {
                return switch (sub) {
                    case "public" -> filter(List.of("true", "false"), args[3]);
                    case "allow" -> filter(onlinePlayerNames(), args[3]);
                    case "disallow" -> filter(allowedPlayerNames(sender, args[2]), args[3]);
                    case "fare" -> filter(List.of("free", "flat", "per_block"), args[3]);
                    case "english" -> filter(List.of("clear", "-"), args[3]);
                    default -> List.of();
                };
            }
            if ("line".equals(root) && "fare".equals(sub)
                    && (sender.hasPermission("atrain.station.edit") || sender.hasPermission("atrain.admin"))) {
                return filter(List.of("free", "flat", "per_block"), args[3]);
            }
            return List.of();
        }

        if (args.length == 5 && "sign".equals(root) && ("image".equals(sub) || "svg".equals(sub)) && canUseSignCommand(sender)) {
            return filter(List.of("true", "false"), args[4]);
        }
        if (args.length == 5 && (("station".equals(root) && "fare".equals(sub) && canUseStationCommand(sender))
                || ("line".equals(root) && "fare".equals(sub)
                && (sender.hasPermission("atrain.station.edit") || sender.hasPermission("atrain.admin"))))) {
            if ("flat".equalsIgnoreCase(args[3])) {
                return filter(List.of("10", "50", "100"), args[4]);
            }
            if ("per_block".equalsIgnoreCase(args[3])) {
                return filter(List.of("0.5", "1", "2"), args[4]);
            }
        }
        return List.of();
    }

    private boolean canUseSignCommand(CommandSender sender) {
        return sender.hasPermission("atrain.sign.edit")
                || sender.hasPermission("atrain.station.edit")
                || sender.hasPermission("atrain.station.own")
                || sender.hasPermission("atrain.admin");
    }

    private boolean canUseStationCommand(CommandSender sender) {
        return sender.hasPermission("atrain.station.edit")
                || sender.hasPermission("atrain.station.own")
                || sender.hasPermission("atrain.admin");
    }

    private List<String> accessibleStopIds(CommandSender sender, String mode) {
        List<String> ids = new ArrayList<>();
        boolean signAdmin = "sign".equals(mode) && sender.hasPermission("atrain.sign.edit");
        for (Stop stop : plugin.getStopManager().getAllStops()) {
            if (!(sender instanceof Player p) || signAdmin || plugin.getStopManager().canManageStop(p, stop)) {
                ids.add(stop.getId());
            }
        }
        return ids;
    }

    private List<String> onlinePlayerNames() {
        List<String> names = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            names.add(p.getName());
        }
        return names;
    }

    private List<String> allowedPlayerNames(CommandSender sender, String stopId) {
        Stop stop = plugin.getStopManager().getStop(stopId);
        if (stop == null) return List.of();
        if (sender instanceof Player p && !plugin.getStopManager().canManageStop(p, stop)) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        for (UUID uuid : stop.getAllowedPlayers()) {
            OfflinePlayer op = Bukkit.getOfflinePlayer(uuid);
            if (op.getName() != null && !op.getName().isBlank()) {
                names.add(op.getName());
            }
        }
        return names;
    }

    private List<String> filter(List<String> options, String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        return options.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(lower)).toList();
    }
}
