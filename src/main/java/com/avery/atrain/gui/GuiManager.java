package com.avery.atrain.gui;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.model.FareMode;
import com.avery.atrain.model.Line;
import com.avery.atrain.model.Stop;
import com.avery.atrain.model.TravelDirection;
import com.avery.atrain.util.TextUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class GuiManager {

    private final AtrainPlugin plugin;

    public GuiManager(AtrainPlugin plugin) {
        this.plugin = plugin;
    }

    private String msg(Player p, String key) {
        return TextUtil.colorize(plugin.getLanguageManager().get(p, key));
    }

    private String msg(Player p, String key, Map<String, String> ph) {
        return TextUtil.colorize(plugin.getLanguageManager().get(p, key, ph));
    }

    private Map<String, String> safePh(Map<String, String> ph) {
        Map<String, String> out = new java.util.HashMap<>();
        ph.forEach((k, v) -> out.put(k, TextUtil.escapePlain(v)));
        return out;
    }

    private void fillBorder(Inventory inv) {
        var filler = new ItemBuilder(Material.GRAY_STAINED_GLASS_PANE).name(" ").build();
        for (int i = 0; i < inv.getSize(); i++) {
            if (inv.getItem(i) == null) inv.setItem(i, filler);
        }
    }

    private void addBack(Inventory inv, Player p) {
        inv.setItem(GuiSlots.back(inv), new ItemBuilder(Material.ARROW)
                .name(msg(p, "gui.back")).build());
    }

    private void addClose(Inventory inv, Player p) {
        inv.setItem(inv.getSize() - 1, new ItemBuilder(Material.BARRIER)
                .name(msg(p, "gui.close")).build());
    }

    public void openMain(Player player) {
        GuiHolder holder = new GuiHolder(GuiHolder.Type.MAIN);
        Inventory inv = Bukkit.createInventory(holder, 45, TextUtil.component(msg(player, "gui.main.title")));
        holder.setInventory(inv);

        inv.setItem(10, new ItemBuilder(Material.BOOK)
                .name(msg(player, "gui.main.tutorial"))
                .lore(plugin.getLanguageManager().getList(player, "gui.main.tutorial_lore"))
                .build());

        inv.setItem(13, new ItemBuilder(Material.GOLD_BLOCK)
                .name(msg(player, "gui.main.stops"))
                .lore(plugin.getLanguageManager().getList(player, "gui.main.stops_lore"))
                .build());

        inv.setItem(16, new ItemBuilder(Material.MINECART)
                .name(msg(player, "gui.main.lines"))
                .lore(plugin.getLanguageManager().getList(player, "gui.main.lines_lore"))
                .build());

        inv.setItem(20, new ItemBuilder(Material.COMPASS)
                .name(msg(player, "gui.main.guide"))
                .lore(plugin.getLanguageManager().getList(player, "gui.main.guide_lore"))
                .build());

        inv.setItem(22, new ItemBuilder(Material.WRITABLE_BOOK)
                .name(msg(player, "gui.main.record"))
                .lore(plugin.getLanguageManager().getList(player, "gui.main.record_lore"))
                .build());

        boolean admin = player.hasPermission("atrain.admin");
        boolean countdownOn = plugin.getConfigManager().isCinematicCountdownEnabled();
        inv.setItem(28, new ItemBuilder(Material.CLOCK)
                .name(msg(player, admin
                        ? (countdownOn ? "gui.main.countdown_on" : "gui.main.countdown_off")
                        : "gui.main.countdown_locked"))
                .lore(msg(player, admin ? "gui.main.countdown_lore" : "gui.main.admin_only"))
                .build());

        inv.setItem(30, new ItemBuilder(Material.NAME_TAG)
                .name(msg(player, "gui.main.language"))
                .lore(msg(player, "gui.main.language_lore", Map.of(
                        "lang", plugin.getLanguageManager().getPlayerLanguage(player))))
                .build());

        inv.setItem(32, new ItemBuilder(Material.REDSTONE)
                .name(msg(player, player.hasPermission("atrain.admin")
                        ? "gui.main.reload" : "gui.main.reload_locked"))
                .lore(msg(player, player.hasPermission("atrain.admin")
                        ? "gui.main.reload_lore" : "gui.main.admin_only"))
                .build());

        boolean hangOn = plugin.getConfigManager().isHangRailEnabled();
        inv.setItem(34, new ItemBuilder(Material.IRON_BARS)
                .name(msg(player, admin
                        ? (hangOn ? "gui.main.hangrail_on" : "gui.main.hangrail_off")
                        : "gui.main.hangrail_locked"))
                .lore(msg(player, admin ? "gui.main.hangrail_lore" : "gui.main.admin_only"))
                .build());

        fillBorder(inv);
        addClose(inv, player);
        player.openInventory(inv);
    }

    /** 主選單「軌道錄製」：選擇要錄製的路線 */
    public void openRecordSelect(Player player, int page) {
        GuiHolder holder = new GuiHolder(GuiHolder.Type.RECORD_SELECT);
        holder.set("page", String.valueOf(page));
        Inventory inv = Bukkit.createInventory(holder, 54, TextUtil.component(msg(player, "gui.record_select.title")));
        holder.setInventory(inv);

        List<Line> lines = new ArrayList<>(plugin.getLineManager().getAllLines());
        int perPage = 28, start = page * perPage;
        int slot = 10;
        String recordingLineId = plugin.getRouteRecordingManager() != null
                ? plugin.getRouteRecordingManager().getRecordingLineId(player) : null;

        for (int i = start; i < Math.min(start + perPage, lines.size()); i++) {
            Line line = lines.get(i);
            if (slot % 9 == 8) slot += 2;
            boolean recording = line.getId().equals(recordingLineId);
            int segFwd = plugin.getRouteManager().getRecordedSegmentCount(line, TravelDirection.FORWARD);
            int segRev = plugin.getRouteManager().getRecordedSegmentCount(line, TravelDirection.REVERSE);
            List<String> lore = new ArrayList<>();
            lore.add(msg(player, "gui.line_list.stops_count", Map.of("count", String.valueOf(line.getStopIds().size()))));
            lore.add(msg(player, "gui.record_segment.line_progress_dir",
                    Map.of("forward", String.valueOf(segFwd),
                            "reverse", String.valueOf(segRev),
                            "total", String.valueOf(line.getSegmentCount()))));
            lore.add("");
            lore.add(msg(player, recording ? "gui.record_select.stop" : "gui.record_select.start"));
            inv.setItem(slot, new ItemBuilder(recording ? Material.REDSTONE_BLOCK : Material.MAP)
                    .name("§d" + line.getDisplayName() + " §7(" + line.getId() + ")")
                    .lore(lore)
                    .build());
            holder.set("line_" + slot, line.getId());
            slot++;
        }

        if (lines.isEmpty()) {
            inv.setItem(22, new ItemBuilder(Material.BARRIER)
                    .name(msg(player, "gui.record_select.no_lines"))
                    .lore(plugin.getLanguageManager().getList(player, "gui.record_select.no_lines_lore"))
                    .build());
        }

        if (page > 0) inv.setItem(GuiSlots.PREV_PAGE, new ItemBuilder(Material.ARROW).name("§e◀").build());
        if (start + perPage < lines.size()) inv.setItem(GuiSlots.NEXT_PAGE, new ItemBuilder(Material.ARROW).name("§e▶").build());

        fillBorder(inv);
        addBack(inv, player);
        player.openInventory(inv);
    }

    public void openRecordSegmentSelect(Player player, String lineId) {
        openRecordSegmentSelect(player, lineId, TravelDirection.FORWARD);
    }

    public void openRecordSegmentSelect(Player player, String lineId, TravelDirection direction) {
        openRecordSegmentSelect(player, lineId, direction, 0);
    }

    /** 選擇要錄製的路段（站點→站點），去程／回程獨立 */
    public void openRecordSegmentSelect(Player player, String lineId, TravelDirection direction, int segPage) {
        Line line = plugin.getLineManager().getLine(lineId);
        if (line == null) return;

        TravelDirection dir = direction != null ? direction : TravelDirection.FORWARD;

        GuiHolder holder = new GuiHolder(GuiHolder.Type.RECORD_SEGMENT);
        holder.set("line_id", lineId);
        holder.set("direction", dir.name());
        holder.set("seg_page", String.valueOf(Math.max(0, segPage)));
        Inventory inv = Bukkit.createInventory(holder, 54,
                TextUtil.component(msg(player, "gui.record_segment.title", safePh(Map.of("name", line.getDisplayName())))));
        holder.setInventory(inv);

        var rm = plugin.getRouteRecordingManager();
        boolean recordingLine = rm != null && rm.isRecording(player) && lineId.equals(rm.getRecordingLineId(player));
        TravelDirection activeDir = recordingLine ? rm.getRecordingDirection(player) : dir;
        int activeSeg = recordingLine ? rm.getRecordingSegmentIndex(player) : -1;
        int page = Math.max(0, segPage);
        int segStart = page * 12;

        inv.setItem(2, new ItemBuilder(dir == TravelDirection.FORWARD ? Material.LIME_DYE : Material.GRAY_DYE)
                .name(msg(player, "gui.record_segment.tab_forward"))
                .lore(List.of(msg(player, "gui.record_segment.tab_forward_lore",
                        Map.of("count", String.valueOf(plugin.getRouteManager().getRecordedSegmentCount(line, TravelDirection.FORWARD))))))
                .build());
        inv.setItem(6, new ItemBuilder(dir == TravelDirection.REVERSE ? Material.LIME_DYE : Material.GRAY_DYE)
                .name(msg(player, "gui.record_segment.tab_reverse"))
                .lore(List.of(msg(player, "gui.record_segment.tab_reverse_lore",
                        Map.of("count", String.valueOf(plugin.getRouteManager().getRecordedSegmentCount(line, TravelDirection.REVERSE))))))
                .build());

        int segCount = line.getSegmentCount();
        int[] slots = {19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32};

        for (int i = 0; i < slots.length; i++) {
            int segIndex = segStart + i;
            if (segIndex >= segCount) break;
            String fromId = line.getSegmentFromStopId(segIndex, dir);
            String toId = line.getSegmentToStopId(segIndex, dir);
            Stop from = fromId != null ? plugin.getStopManager().getStop(fromId) : null;
            Stop to = toId != null ? plugin.getStopManager().getStop(toId) : null;
            String fromName = from != null ? from.getDisplayName() : (fromId != null ? fromId : "?");
            String toName = to != null ? to.getDisplayName() : (toId != null ? toId : "?");

            boolean recorded = plugin.getRouteManager().hasSegment(line, segIndex, dir);
            boolean active = recordingLine && activeDir == dir && segIndex == activeSeg;
            Material icon = active ? Material.REDSTONE_BLOCK
                    : (recorded ? Material.LIME_CARPET : Material.GRAY_CARPET);

            List<String> lore = new ArrayList<>();
            lore.add(msg(player, "gui.record_segment.leg", Map.of(
                    "from", fromName, "to", toName,
                    "index", String.valueOf(segIndex + 1), "total", String.valueOf(segCount))));
            if (recorded) {
                int pts = 0;
                String fId = line.getSegmentFromStopId(segIndex, dir);
                String tId = line.getSegmentToStopId(segIndex, dir);
                if (fId != null && tId != null) {
                    var ptsList = plugin.getRouteManager().getRoute(fId, tId);
                    if (ptsList != null) pts = ptsList.size();
                }
                lore.add(msg(player, "gui.record_segment.recorded", Map.of("count", String.valueOf(pts))));
            }
            if (active) {
                lore.add(msg(player, "gui.record_segment.recording_now"));
            } else if (!recordingLine) {
                lore.add(msg(player, "gui.record_segment.click_start"));
                if (recorded) {
                    lore.add("§c[中鍵/Shift+左鍵] 刪除此段錄製");
                }
            }
            lore.add("");

            inv.setItem(slots[i], new ItemBuilder(icon)
                    .name(msg(player, "gui.record_segment.leg_name", Map.of("index", String.valueOf(segIndex + 1))))
                    .lore(lore)
                    .build());
            holder.set("seg_" + slots[i], String.valueOf(segIndex));
        }

        if (page > 0) inv.setItem(GuiSlots.PREV_PAGE, new ItemBuilder(Material.ARROW).name("§e◀").build());
        if (segStart + 12 < segCount) inv.setItem(GuiSlots.NEXT_PAGE, new ItemBuilder(Material.ARROW).name("§e▶").build());

        if (segCount == 0) {
            inv.setItem(22, new ItemBuilder(Material.BARRIER)
                    .name(msg(player, "route.need_two_stops"))
                    .build());
        }

        if (recordingLine) {
            var session = rm.getSession(player);
            int pts = session != null ? session.getCurrentPointCount() : 0;
            String dirKey = activeDir == TravelDirection.REVERSE
                    ? "route.direction_reverse" : "route.direction_forward";
            inv.setItem(4, new ItemBuilder(Material.WRITABLE_BOOK)
                    .name(msg(player, "gui.record_segment.status"))
                    .lore(List.of(
                            msg(player, "gui.record_segment.status_lore", Map.of(
                                    "index", String.valueOf(activeSeg + 1),
                                    "points", String.valueOf(pts))),
                            msg(player, "gui.record_segment.recording_dir",
                                    Map.of("dir", msg(player, dirKey))),
                            msg(player, "gui.record_segment.await_hint")))
                    .build());
            inv.setItem(38, new ItemBuilder(Material.LIME_WOOL)
                    .name(msg(player, "gui.record_segment.stop_btn"))
                    .lore(plugin.getLanguageManager().getList(player, "gui.record_segment.stop_lore"))
                    .build());
            inv.setItem(42, new ItemBuilder(Material.RED_WOOL)
                    .name(msg(player, "gui.record_segment.cancel_btn"))
                    .lore(plugin.getLanguageManager().getList(player, "gui.record_segment.cancel_lore"))
                    .build());
        }

        fillBorder(inv);
        addBack(inv, player);
        player.openInventory(inv);
    }

    public void openTutorial(Player player) {
        GuiHolder holder = new GuiHolder(GuiHolder.Type.TUTORIAL);
        Inventory inv = Bukkit.createInventory(holder, 45, TextUtil.component(msg(player, "gui.tutorial.title")));
        holder.setInventory(inv);

        String[] cats = {"quickstart", "stop", "ride", "autostop", "speedblock", "hangrail"};
        Material[] icons = {Material.LIME_DYE, Material.GOLD_BLOCK, Material.COMPASS,
                Material.MINECART, Material.DIAMOND_BLOCK, Material.IRON_BARS};
        int[] slots = {10, 12, 14, 21, 23, 31};

        for (int i = 0; i < cats.length; i++) {
            inv.setItem(slots[i], new ItemBuilder(icons[i])
                    .name(msg(player, "tutorial." + cats[i] + ".title"))
                    .lore(plugin.getLanguageManager().getList(player, "tutorial." + cats[i] + ".summary"))
                    .build());
            holder.set("cat_" + slots[i], cats[i]);
        }

        fillBorder(inv);
        addBack(inv, player);
        player.openInventory(inv);
    }

    public void openTutorialCategory(Player player, String category) {
        GuiHolder holder = new GuiHolder(GuiHolder.Type.TUTORIAL_CATEGORY);
        holder.set("category", category);
        Inventory inv = Bukkit.createInventory(holder, 54,
                TextUtil.component(msg(player, "tutorial." + category + ".title")));
        holder.setInventory(inv);

        List<String> steps = plugin.getLanguageManager().getList(player, "tutorial." + category + ".steps");
        int slot = 10;
        int stepNum = 1;
        for (String step : steps) {
            if (slot > 43) break;
            if (slot % 9 == 8) slot += 2;
            inv.setItem(slot++, new ItemBuilder(Material.PAPER)
                    .name("§e" + stepNum++ + ". §f" + step.split("\n")[0])
                    .lore(step.split("\n"))
                    .build());
        }

        fillBorder(inv);
        addBack(inv, player);
        player.openInventory(inv);
    }

    public void openStopList(Player player, int page) {
        GuiHolder holder = new GuiHolder(GuiHolder.Type.STOP_LIST);
        holder.set("page", String.valueOf(page));
        Inventory inv = Bukkit.createInventory(holder, 54, TextUtil.component(msg(player, "gui.stop_list.title")));
        holder.setInventory(inv);

        List<Stop> stops = new ArrayList<>(plugin.getStopManager().getAllStops());
        int perPage = 28, start = page * perPage;
        int slot = 10;

        for (int i = start; i < Math.min(start + perPage, stops.size()); i++) {
            Stop stop = stops.get(i);
            if (slot % 9 == 8) slot += 2;
            inv.setItem(slot++, new ItemBuilder(Material.GOLD_BLOCK)
                    .name("§a" + stop.getDisplayName() + " §7(" + stop.getId() + ")")
                    .lore(buildStopListLore(player, stop))
                    .build());
            holder.set("stop_" + (slot - 1), stop.getId());
        }

        inv.setItem(GuiSlots.CREATE, new ItemBuilder(Material.GOLD_BLOCK)
                .name(msg(player, "gui.stop_list.hint"))
                .lore(plugin.getLanguageManager().getList(player, "gui.stop_list.create_lore"))
                .build());

        if (stops.isEmpty()) {
            inv.setItem(22, new ItemBuilder(Material.BARRIER)
                    .name(msg(player, "gui.stop_list.empty"))
                    .lore(plugin.getLanguageManager().getList(player, "gui.stop_list.empty_lore"))
                    .build());
        }

        if (page > 0) inv.setItem(GuiSlots.PREV_PAGE, new ItemBuilder(Material.ARROW).name("§e◀").build());
        if (start + perPage < stops.size()) inv.setItem(GuiSlots.NEXT_PAGE, new ItemBuilder(Material.ARROW).name("§e▶").build());

        fillBorder(inv);
        addBack(inv, player);
        player.openInventory(inv);
    }

    public void openStationEdit(Player player, String stopId) {
        Stop stop = plugin.getStopManager().getStop(stopId);
        if (stop == null) return;
        if (!plugin.getStopManager().canManageStop(player, stop)) {
            TextUtil.send(player, plugin.getLanguageManager().get(player, "error.no_permission"));
            return;
        }

        GuiHolder holder = new GuiHolder(GuiHolder.Type.STATION_EDIT);
        holder.set("stop_id", stopId);
        Inventory inv = Bukkit.createInventory(holder, 54,
                TextUtil.component(msg(player, "gui.station_edit.title", safePh(Map.of("name", stop.getDisplayName())))));
        holder.setInventory(inv);

        int dwellSec = stop.getDwellTimeTicks() / 20;
        var stopMgr = plugin.getStopManager();
        Line displayLine = stopMgr.resolveDisplayLine(stop, player.getLocation());
        if (displayLine != null) {
            holder.set("display_line", displayLine.getId());
        }
        String prev = stopMgr.resolveDisplayPrev(stop, player.getLocation());
        String next = stopMgr.resolveDisplayNext(stop, player.getLocation());
        boolean hasPrev = stopMgr.hasDisplayPrev(stop, player.getLocation());
        boolean hasNext = stopMgr.hasDisplayNext(stop, player.getLocation());
        String lineName = displayLine != null ? displayLine.getDisplayName() : "-";

        inv.setItem(4, new ItemBuilder(Material.NAME_TAG)
                .name(msg(player, "gui.station_edit.rename"))
                .lore(msg(player, "gui.station_edit.rename_lore", safePh(Map.of("name", stop.getDisplayName()))))
                .build());
        if (hasPrev) {
            inv.setItem(10, new ItemBuilder(Material.ARROW)
                    .name(msg(player, "gui.station_edit.info_prev"))
                    .lore(buildPrevNextLore(player, prev, displayLine != null, lineName))
                    .build());
        }
        inv.setItem(12, new ItemBuilder(Material.OAK_SIGN)
                .name(msg(player, "gui.station_edit.info_current"))
                .lore(msg(player, "gui.station_edit.info_current_lore", safePh(Map.of("name", stop.getDisplayName()))))
                .build());
        String engDisplay = stop.getEnglishName().isBlank() ? "-" : stop.getEnglishName();
        inv.setItem(GuiSlots.STATION_ENGLISH_NAME, new ItemBuilder(Material.BOOK)
                .name(msg(player, "gui.station_edit.english_name"))
                .lore(plugin.getLanguageManager().getList(player, "gui.station_edit.english_name_lore",
                        safePh(Map.of("name", engDisplay))))
                .build());
        if (hasNext) {
            inv.setItem(14, new ItemBuilder(Material.ARROW)
                    .name(msg(player, "gui.station_edit.info_next"))
                    .lore(buildPrevNextLore(player, next, displayLine != null, lineName))
                    .build());
        }
        inv.setItem(15, new ItemBuilder(Material.RAIL)
                .name(msg(player, "gui.station_edit.manage_lines"))
                .lore(plugin.getLanguageManager().getList(player, "gui.station_edit.manage_lines_lore"))
                .build());
        List<String> keyNames = new ArrayList<>();
        for (String kid : stop.getKeyStations()) {
            Stop ks = stopMgr.getStop(kid);
            keyNames.add(ks != null ? ks.getDisplayName() : kid);
        }
        String ksLore = keyNames.isEmpty() ? "-" : String.join(", ", keyNames);
        inv.setItem(16, new ItemBuilder(Material.NETHER_STAR)
                .name(msg(player, "gui.station_edit.key_station"))
                .lore(msg(player, "gui.station_edit.key_station_lore", safePh(Map.of("name", ksLore))))
                .build());
        inv.setItem(18, new ItemBuilder(Material.COMPASS)
                .name(msg(player, "gui.station_edit.key_direction"))
                .lore(msg(player, "gui.station_edit.key_direction_lore", safePh(Map.of("name", stop.getKeyDirection()))))
                .build());

        boolean showDwell = plugin.getConfigManager().isAutoStopEnabled()
                && player.hasPermission("atrain.admin");
        if (showDwell) {
            inv.setItem(20, new ItemBuilder(Material.REDSTONE)
                    .name(msg(player, "gui.station_edit.dwell_down"))
                    .build());
            inv.setItem(22, new ItemBuilder(Material.CLOCK)
                    .name(msg(player, "gui.station_edit.dwell", Map.of("sec", String.valueOf(dwellSec))))
                    .lore(msg(player, "gui.station_edit.dwell_lore"))
                    .build());
            inv.setItem(24, new ItemBuilder(Material.GLOWSTONE_DUST)
                    .name(msg(player, "gui.station_edit.dwell_up"))
                    .build());
        }
        if (plugin.getConfigManager().isCinematicTransitEnabled() && displayLine != null && hasNext) {
            int travelSec = stop.getTravelSecondsToNext(displayLine.getId(),
                    plugin.getConfigManager().getDefaultSegmentSeconds());
            inv.setItem(30, new ItemBuilder(Material.REDSTONE_BLOCK)
                    .name(msg(player, "gui.station_edit.travel_down"))
                    .build());
            inv.setItem(31, new ItemBuilder(Material.MINECART)
                    .name(msg(player, "gui.station_edit.travel", Map.of(
                            "sec", String.valueOf(travelSec),
                            "next", next)))
                    .lore(plugin.getLanguageManager().getList(player, "gui.station_edit.travel_lore"))
                    .build());
            inv.setItem(32, new ItemBuilder(Material.GLOWSTONE)
                    .name(msg(player, "gui.station_edit.travel_up"))
                    .build());
        }
        inv.setItem(29, new ItemBuilder(Material.GOLD_BLOCK)
                .name(msg(player, "gui.station_edit.gold_count",
                        Map.of("count", String.valueOf(stop.getGoldBlocks().size()))))
                .lore(msg(player, "gui.station_edit.gold_hint"))
                .build());
        int returnGoldCount = stop.getReturnGoldBlocks().size();
        inv.setItem(28, new ItemBuilder(Material.IRON_BLOCK)
                .name(msg(player, "gui.station_edit.bind_return"))
                .lore(buildBindReturnLore(player, returnGoldCount))
                .build());

        Line returnLine = stop.getReturnLineId() != null
                ? plugin.getLineManager().getLine(stop.getReturnLineId()) : null;
        String returnLineName = returnLine != null ? returnLine.getDisplayName() : "-";
        inv.setItem(34, new ItemBuilder(Material.POWERED_RAIL)
                .name(msg(player, "gui.station_edit.return_line"))
                .lore(msg(player, "gui.station_edit.return_line_lore",
                        safePh(Map.of("line", returnLineName))))
                .build());

        boolean onReturn = stop.isOnReturnPlatformOnly(player.getLocation());
        org.bukkit.Location otherLoc = onReturn ? stop.getPrimaryRailLocation() : stop.getRailLocation(com.avery.atrain.model.TravelDirection.REVERSE);
        if (otherLoc != null) {
            inv.setItem(33, new ItemBuilder(Material.ENDER_PEARL)
                    .name("§d傳送至另一側月台")
                    .lore(List.of("§7點擊傳送至" + (onReturn ? "去程" : "回程") + "月台。"))
                    .build());
            holder.set("tp_target", onReturn ? "forward" : "return");
        }

        if (player.hasPermission("atrain.admin")) {
            inv.setItem(38, new ItemBuilder(Material.WRITABLE_BOOK)
                    .name(msg(player, "gui.station_edit.admin_info"))
                    .lore(msg(player, "gui.station_edit.admin_info_lore",
                            safePh(Map.of("info", stop.getAdminInfo().isBlank() ? "-" : stop.getAdminInfo()))))
                    .build());
            inv.setItem(40, new ItemBuilder(Material.TNT)
                    .name(msg(player, "gui.station_edit.delete"))
                    .lore(msg(player, "gui.station_edit.delete_lore"))
                    .build());
        }

        inv.setItem(GuiSlots.STATION_SIGN_HINT, new ItemBuilder(Material.OAK_HANGING_SIGN)
                .name(msg(player, "gui.station_edit.sign_hint"))
                .lore(plugin.getLanguageManager().getList(player, "gui.station_edit.sign_hint_lore",
                        safePh(Map.of("id", stop.getId()))))
                .build());

        String ownerDisplay = (stop.getOwnerUuid() != null && !stop.getOwnerName().isBlank())
                ? stop.getOwnerName()
                : plugin.getLanguageManager().get(player, "station.owner_system");
        inv.setItem(GuiSlots.STATION_PUBLIC_TOGGLE,
                new ItemBuilder(stop.isPublicAccess() ? Material.LIME_DYE : Material.RED_DYE)
                        .name(msg(player, stop.isPublicAccess()
                                ? "gui.station_edit.public_on" : "gui.station_edit.public_off"))
                        .lore(plugin.getLanguageManager().getList(player, "gui.station_edit.public_lore",
                                safePh(Map.of(
                                        "id", stop.getId(),
                                        "owner", ownerDisplay,
                                        "whitelist", String.valueOf(stop.getAllowedPlayers().size())))))
                        .build());

        FareMode fareMode = stop.getFareMode();
        String modeLabel = fareModeLabel(player, fareMode);
        String amountStr = formatAmount(fareMode == FareMode.PER_BLOCK ? stop.getFarePerBlock() : stop.getFlatFare());
        inv.setItem(GuiSlots.STATION_FARE_MODE, new ItemBuilder(Material.GOLD_INGOT)
                .name(msg(player, "gui.station_edit.fare_mode", Map.of("mode", modeLabel)))
                .lore(plugin.getLanguageManager().getList(player, "gui.station_edit.fare_mode_lore",
                        safePh(Map.of("id", stop.getId(), "mode", modeLabel, "fare", formatFareDisplay(player, stop)))))
                .build());

        inv.setItem(GuiSlots.STATION_FARE_AMOUNT, new ItemBuilder(Material.EMERALD)
                .name(msg(player, "gui.station_edit.fare_amount", Map.of("amount", amountStr)))
                .lore(plugin.getLanguageManager().getList(player, "gui.station_edit.fare_amount_lore",
                        safePh(Map.of("id", stop.getId(), "mode", modeLabel, "amount", amountStr))))
                .build());

        fillBorder(inv);
        addBack(inv, player);
        player.openInventory(inv);
    }

    private String fareModeLabel(Player player, FareMode mode) {
        String key = switch (mode != null ? mode : FareMode.FREE) {
            case FREE -> "station.fare_free";
            case FLAT -> "station.fare_flat";
            case PER_BLOCK -> "station.fare_per_block";
        };
        return plugin.getLanguageManager().get(player, key);
    }

    private String formatFareDisplay(Player player, Stop stop) {
        FareMode mode = stop.getFareMode();
        return switch (mode != null ? mode : FareMode.FREE) {
            case FREE -> msg(player, "station.fare_free");
            case FLAT -> formatAmount(stop.getFlatFare());
            case PER_BLOCK -> formatAmount(stop.getFarePerBlock()) + "/block";
        };
    }

    private static String formatAmount(double amount) {
        if (!Double.isFinite(amount) || amount <= 0.0) return "0";
        return amount == Math.rint(amount)
                ? String.valueOf((long) amount)
                : String.format(Locale.ROOT, "%.2f", amount);
    }

    private List<String> buildStopListLore(Player player, Stop stop) {
        List<String> lore = new ArrayList<>();
        lore.add(msg(player, "gui.stop_list.world", Map.of("world", stop.getWorld())));
        if (plugin.getConfigManager().isAutoStopEnabled()) {
            lore.add(msg(player, "gui.stop_list.dwell", Map.of("sec", String.valueOf(stop.getDwellTimeTicks() / 20))));
        }
        if (stop.hasKeyInfo()) {
            List<String> ksNames = plugin.getStopManager().getKeyStationDisplayNames(stop);
            lore.add(msg(player, "gui.stop_list.key_info", Map.of(
                    "station", ksNames.isEmpty() ? "-" : String.join(", ", ksNames),
                    "direction", stop.getKeyDirection())));
        }
        int lineCount = stop.getLineIds().size();
        if (lineCount > 0) {
            lore.add(msg(player, "gui.stop_list.lines", Map.of("count", String.valueOf(lineCount))));
        }
        lore.add("");
        lore.addAll(plugin.getLanguageManager().getList(player, "gui.stop_list.click_lore"));
        return lore;
    }

    public void openLanguage(Player player) {
        GuiHolder holder = new GuiHolder(GuiHolder.Type.LANGUAGE);
        Inventory inv = Bukkit.createInventory(holder, 27, TextUtil.component(msg(player, "gui.language.title")));
        holder.setInventory(inv);

        int slot = 10;
        int max = inv.getSize() - 10;
        for (String code : plugin.getLanguageManager().getAvailableLanguages()) {
            if (slot >= max) break;
            inv.setItem(slot++, new ItemBuilder(Material.PAPER)
                    .name("§f" + code)
                    .lore(code.equals(plugin.getLanguageManager().getPlayerLanguage(player))
                            ? msg(player, "gui.language.current") : msg(player, "gui.language.click"))
                    .build());
            holder.set("lang_" + (slot - 1), code);
        }

        fillBorder(inv);
        addBack(inv, player);
        player.openInventory(inv);
    }

    public void openConfirm(Player player, String action, String targetId, String message, String returnType, String returnId) {
        GuiHolder holder = new GuiHolder(GuiHolder.Type.CONFIRM);
        holder.set("action", action);
        holder.set("target_id", targetId);
        holder.set("return_type", returnType);
        holder.set("return_id", returnId);
        Inventory inv = Bukkit.createInventory(holder, 27, TextUtil.component(msg(player, "gui.confirm.title")));
        holder.setInventory(inv);

        inv.setItem(11, new ItemBuilder(Material.LIME_WOOL)
                .name(msg(player, "gui.confirm.yes"))
                .lore(message)
                .build());
        inv.setItem(15, new ItemBuilder(Material.RED_WOOL)
                .name(msg(player, "gui.confirm.no"))
                .build());

        fillBorder(inv);
        player.openInventory(inv);
    }

    public void openLineList(Player player, int page) {
        openLineList(player, page, null, null);
    }

    public void openLineList(Player player, int page, String returnStopId) {
        openLineList(player, page, returnStopId, null);
    }

    public void openLineList(Player player, int page, String returnStopId, String pickReturnLineForStop) {
        GuiHolder holder = new GuiHolder(GuiHolder.Type.LINE_LIST);
        holder.set("page", String.valueOf(page));
        if (returnStopId != null) holder.set("return_stop_id", returnStopId);
        if (pickReturnLineForStop != null) holder.set("pick_return_line", pickReturnLineForStop);
        Inventory inv = Bukkit.createInventory(holder, 54, TextUtil.component(msg(player, "gui.line_list.title")));
        holder.setInventory(inv);

        List<Line> lines = new ArrayList<>(plugin.getLineManager().getAllLines());
        int perPage = 28, start = page * perPage;
        int slot = 10;

        for (int i = start; i < Math.min(start + perPage, lines.size()); i++) {
            Line line = lines.get(i);
            if (slot % 9 == 8) slot += 2;
            inv.setItem(slot, new ItemBuilder(Material.MINECART)
                    .name("§b" + line.getDisplayName() + " §7(" + line.getId() + ")")
                    .lore(List.of(
                            msg(player, "gui.line_list.stops_count", Map.of("count", String.valueOf(line.getStopIds().size()))),
                            line.isCircular() ? msg(player, "gui.line_list.circular") : msg(player, "gui.line_list.oneway"),
                            "",
                            msg(player, "gui.click_to_manage")))
                    .build());
            holder.set("line_" + slot, line.getId());
            slot++;
        }

        inv.setItem(GuiSlots.CREATE, new ItemBuilder(Material.LIME_DYE)
                .name(msg(player, "gui.line_list.create"))
                .lore(plugin.getLanguageManager().getList(player, "gui.line_list.create_lore"))
                .build());

        if (lines.isEmpty()) {
            inv.setItem(22, new ItemBuilder(Material.BARRIER)
                    .name(msg(player, "gui.line_list.empty"))
                    .lore(plugin.getLanguageManager().getList(player, "gui.line_list.empty_lore"))
                    .build());
        }

        if (page > 0) inv.setItem(GuiSlots.PREV_PAGE, new ItemBuilder(Material.ARROW).name("§e◀").build());
        if (start + perPage < lines.size()) inv.setItem(GuiSlots.NEXT_PAGE, new ItemBuilder(Material.ARROW).name("§e▶").build());

        fillBorder(inv);
        addBack(inv, player);
        player.openInventory(inv);
    }

    public void openLineDetail(Player player, String lineId, int stopPage) {
        openLineDetail(player, lineId, stopPage, null);
    }

    public void openLineDetail(Player player, String lineId, int stopPage, String returnStopId) {
        Line line = plugin.getLineManager().getLine(lineId);
        if (line == null) return;

        GuiHolder holder = new GuiHolder(GuiHolder.Type.LINE_DETAIL);
        holder.set("line_id", lineId);
        holder.set("stop_page", String.valueOf(stopPage));
        if (returnStopId != null) holder.set("return_stop_id", returnStopId);
        Inventory inv = Bukkit.createInventory(holder, 54,
                TextUtil.component(msg(player, "gui.line_detail.title", safePh(Map.of("name", line.getDisplayName())))));
        holder.setInventory(inv);

        inv.setItem(2, new ItemBuilder(Material.FIREWORK_STAR)
                .name(msg(player, "gui.line_detail.color"))
                .lore(plugin.getLanguageManager().getList(player, "gui.line_detail.color_lore", Map.of(
                        "color", line.getFormattedColor() + (line.getColor() != null ? line.getColor() : "§a"))))
                .build());

        inv.setItem(4, new ItemBuilder(Material.NAME_TAG)
                .name(msg(player, "gui.line_detail.rename"))
                .lore(msg(player, "gui.line_detail.rename_lore", safePh(Map.of("name", line.getDisplayName()))))
                .build());

        inv.setItem(6, new ItemBuilder(line.isCircular() ? Material.LIME_DYE : Material.GRAY_DYE)
                .name(msg(player, line.isCircular() ? "gui.line_detail.circular_on" : "gui.line_detail.circular_off"))
                .lore(msg(player, "gui.line_detail.circular_lore"))
                .build());

        inv.setItem(8, new ItemBuilder(Material.TNT)
                .name(msg(player, "gui.line_detail.delete"))
                .lore(plugin.getLanguageManager().getList(player, "gui.line_detail.delete_lore"))
                .build());

        List<String> stopIds = line.getStopIds();
        int perPage = 7, start = stopPage * perPage;
        int[] stopSlots = {19, 20, 21, 22, 23, 24, 25};

        if (stopIds.isEmpty()) {
            inv.setItem(22, new ItemBuilder(Material.BARRIER)
                    .name(msg(player, "gui.line_detail.no_stops"))
                    .build());
        } else {
            for (int i = 0; i < perPage && start + i < stopIds.size(); i++) {
                String stopId = stopIds.get(start + i);
                Stop stop = plugin.getStopManager().getStop(stopId);
                String name = stop != null ? stop.getDisplayName() : stopId;
                int index = start + i + 1;
                inv.setItem(stopSlots[i], new ItemBuilder(Material.GOLD_BLOCK)
                        .name("§e#" + index + " §a" + name)
                        .lore(plugin.getLanguageManager().getList(player, "gui.line_detail.stop_lore"))
                        .build());
                holder.set("stop_" + stopSlots[i], stopId);
            }
        }

        inv.setItem(GuiSlots.CREATE, new ItemBuilder(Material.LIME_DYE)
                .name(msg(player, "gui.line_detail.add_stop"))
                .lore(plugin.getLanguageManager().getList(player, "gui.line_detail.add_stop_lore"))
                .build());

        if (stopPage > 0) inv.setItem(GuiSlots.PREV_PAGE, new ItemBuilder(Material.ARROW).name("§e◀").build());
        if (start + perPage < stopIds.size()) inv.setItem(GuiSlots.NEXT_PAGE, new ItemBuilder(Material.ARROW).name("§e▶").build());

        boolean recordingThis = plugin.getRouteRecordingManager() != null
                && lineId.equals(plugin.getRouteRecordingManager().getRecordingLineId(player));
        boolean awaitingCart = recordingThis && plugin.getRouteRecordingManager().isAwaitingCart(player);
        int segIdx = recordingThis ? plugin.getRouteRecordingManager().getRecordingSegmentIndex(player) : -1;
        int pointCount = 0;
        if (recordingThis) {
            var session = plugin.getRouteRecordingManager().getSession(player);
            pointCount = session != null ? session.getCurrentPointCount() : 0;
        } else {
            pointCount = plugin.getRouteManager().getRecordedSegmentCount(line, TravelDirection.FORWARD)
                    + plugin.getRouteManager().getRecordedSegmentCount(line, TravelDirection.REVERSE);
        }
        final int displayPointCount = pointCount;
        inv.setItem(38, new ItemBuilder(Material.GOLD_INGOT)
                .name(msg(player, "gui.line_detail.fare"))
                .lore(plugin.getLanguageManager().getList(player, "gui.line_detail.fare_lore"))
                .build());

        inv.setItem(40, new ItemBuilder(recordingThis ? Material.REDSTONE_BLOCK : Material.MAP)
                .name(msg(player, recordingThis ? "gui.line_detail.manage_record" : "gui.line_detail.record"))
                .lore(recordingThis
                        ? List.of(
                            msg(player, awaitingCart ? "gui.line_detail.recording_await_cart"
                                    : "gui.record_segment.status_lore", Map.of(
                                    "index", String.valueOf(segIdx + 1),
                                    "points", String.valueOf(displayPointCount))),
                            msg(player, "gui.line_detail.record_control_hint"))
                        : plugin.getLanguageManager().getList(player, "gui.line_detail.record_lore"))
                .build());

        inv.setItem(50, new ItemBuilder(Material.HOPPER)
                .name(msg(player, "gui.line_detail.reorder"))
                .lore(plugin.getLanguageManager().getList(player, "gui.line_detail.reorder_lore"))
                .build());

        fillBorder(inv);
        addBack(inv, player);
        player.openInventory(inv);
    }

    public void openLineAddStop(Player player, String lineId, int page) {
        Line line = plugin.getLineManager().getLine(lineId);
        if (line == null) return;

        GuiHolder holder = new GuiHolder(GuiHolder.Type.LINE_ADD_STOP);
        holder.set("line_id", lineId);
        holder.set("page", String.valueOf(page));
        Inventory inv = Bukkit.createInventory(holder, 54,
                TextUtil.component(msg(player, "gui.add_stop.title", safePh(Map.of("line", line.getDisplayName())))));
        holder.setInventory(inv);

        List<Stop> stops = new ArrayList<>(plugin.getStopManager().getAllStops());
        int perPage = 28, start = page * perPage;
        int slot = 10;

        for (int i = start; i < Math.min(start + perPage, stops.size()); i++) {
            Stop stop = stops.get(i);
            if (slot % 9 == 8) slot += 2;
            boolean inLine = line.getStopIds().contains(stop.getId());
            inv.setItem(slot, new ItemBuilder(inLine ? Material.BARRIER : Material.GOLD_BLOCK)
                    .name((inLine ? "§7" : "§a") + stop.getDisplayName())
                    .lore(inLine
                            ? List.of(msg(player, "gui.add_stop.in_line"))
                            : List.of(msg(player, "gui.add_stop.click")))
                    .build());
            if (!inLine) holder.set("stop_" + slot, stop.getId());
            slot++;
        }

        if (stops.isEmpty()) {
            inv.setItem(22, new ItemBuilder(Material.BARRIER)
                    .name(msg(player, "gui.add_stop.empty"))
                    .lore(plugin.getLanguageManager().getList(player, "gui.add_stop.empty_lore"))
                    .build());
        }

        if (page > 0) inv.setItem(GuiSlots.PREV_PAGE, new ItemBuilder(Material.ARROW).name("§e◀").build());
        if (start + perPage < stops.size()) inv.setItem(GuiSlots.NEXT_PAGE, new ItemBuilder(Material.ARROW).name("§e▶").build());

        fillBorder(inv);
        addBack(inv, player);
        player.openInventory(inv);
    }

    private List<String> buildBindReturnLore(Player player, int returnGoldCount) {
        List<String> lore = new ArrayList<>(plugin.getLanguageManager().getList(player, "gui.station_edit.bind_return_lore"));
        lore.add(msg(player, "gui.station_edit.bind_return_count", Map.of("count", String.valueOf(returnGoldCount))));
        return lore;
    }

    private List<String> buildPrevNextLore(Player player, String value, boolean fromLine, String lineName) {
        List<String> lore = new ArrayList<>();
        lore.add(msg(player, "gui.station_edit.info_value", safePh(Map.of("name", value))));
        if (fromLine) {
            lore.add(msg(player, "gui.station_edit.from_line", safePh(Map.of("line", lineName))));
        } else {
            lore.add(msg(player, "gui.station_edit.no_line_hint"));
        }
        lore.add("");
        lore.add(msg(player, "gui.station_edit.manage_lines_hint"));
        return lore;
    }

    public void openLineReorder(Player player, String lineId, int page) {
        Line line = plugin.getLineManager().getLine(lineId);
        if (line == null) return;

        GuiHolder holder = new GuiHolder(GuiHolder.Type.LINE_REORDER);
        holder.set("line_id", lineId);
        holder.set("page", String.valueOf(page));
        Inventory inv = Bukkit.createInventory(holder, 54, TextUtil.component(msg(player, "gui.line_reorder.title", safePh(Map.of("name", line.getDisplayName())))));
        holder.setInventory(inv);

        List<String> stopIds = line.getStopIds();
        int perPage = 28, start = page * perPage;
        int slot = 10;

        for (int i = start; i < Math.min(start + perPage, stopIds.size()); i++) {
            String stopId = stopIds.get(i);
            Stop stop = plugin.getStopManager().getStop(stopId);
            String name = stop != null ? stop.getDisplayName() : stopId;
            if (slot % 9 == 8) slot += 2;
            inv.setItem(slot, new ItemBuilder(Material.GOLD_BLOCK)
                    .name("§e#" + (i + 1) + " §a" + name)
                    .lore(plugin.getLanguageManager().getList(player, "gui.line_reorder.stop_lore"))
                    .build());
            holder.set("stop_" + slot, stopId);
            slot++;
        }

        if (stopIds.isEmpty()) {
            inv.setItem(22, new ItemBuilder(Material.BARRIER)
                    .name(msg(player, "gui.line_detail.no_stops"))
                    .build());
        }

        if (page > 0) inv.setItem(GuiSlots.PREV_PAGE, new ItemBuilder(Material.ARROW).name("§e◀").build());
        if (start + perPage < stopIds.size()) inv.setItem(GuiSlots.NEXT_PAGE, new ItemBuilder(Material.ARROW).name("§e▶").build());

        fillBorder(inv);
        addBack(inv, player);
        player.openInventory(inv);
    }

    public void openKeyStationSelect(Player player, String stopId, int page) {
        Stop targetStop = plugin.getStopManager().getStop(stopId);
        if (targetStop == null) return;

        GuiHolder holder = new GuiHolder(GuiHolder.Type.KEY_STATION_SELECT);
        holder.set("stop_id", stopId);
        holder.set("page", String.valueOf(page));
        Inventory inv = Bukkit.createInventory(holder, 54, TextUtil.component(msg(player, "gui.key_station_select.title", safePh(Map.of("name", targetStop.getDisplayName())))));
        holder.setInventory(inv);

        List<Stop> stops = new ArrayList<>(plugin.getStopManager().getAllStops());
        stops.removeIf(s -> s.getId().equals(stopId)); // 不顯示自己
        int perPage = 28, start = page * perPage;
        int slot = 10;

        for (int i = start; i < Math.min(start + perPage, stops.size()); i++) {
            Stop s = stops.get(i);
            if (slot % 9 == 8) slot += 2;
            boolean isKey = targetStop.hasKeyStation(s.getId());
            inv.setItem(slot, new ItemBuilder(isKey ? Material.NETHER_STAR : Material.GOLD_BLOCK)
                    .name((isKey ? "§e" : "§a") + s.getDisplayName())
                    .lore(isKey
                            ? List.of(msg(player, "gui.key_station_select.selected"))
                            : List.of(msg(player, "gui.key_station_select.click_select")))
                    .build());
            holder.set("stop_" + slot, s.getId());
            slot++;
        }

        if (stops.isEmpty()) {
            inv.setItem(22, new ItemBuilder(Material.BARRIER)
                    .name(msg(player, "gui.add_stop.empty"))
                    .build());
        }

        if (page > 0) inv.setItem(GuiSlots.PREV_PAGE, new ItemBuilder(Material.ARROW).name("§e◀").build());
        if (start + perPage < stops.size()) inv.setItem(GuiSlots.NEXT_PAGE, new ItemBuilder(Material.ARROW).name("§e▶").build());

        fillBorder(inv);
        addBack(inv, player);
        player.openInventory(inv);
    }

    public void openRecordModeSelect(Player player, String lineId, int segmentIndex, TravelDirection direction) {
        Line line = plugin.getLineManager().getLine(lineId);
        if (line == null) return;

        GuiHolder holder = new GuiHolder(GuiHolder.Type.RECORD_MODE_SELECT);
        holder.set("line_id", lineId);
        holder.set("segment_index", String.valueOf(segmentIndex));
        holder.set("direction", direction.name());
        Inventory inv = Bukkit.createInventory(holder, 27, TextUtil.component(msg(player, "gui.record_mode_select.title")));
        holder.setInventory(inv);

        inv.setItem(11, new ItemBuilder(Material.MINECART)
                .name(msg(player, "gui.record_mode_select.manual"))
                .lore(plugin.getLanguageManager().getList(player, "gui.record_mode_select.manual_lore"))
                .build());

        inv.setItem(15, new ItemBuilder(Material.RAIL)
                .name(msg(player, "gui.record_mode_select.auto"))
                .lore(plugin.getLanguageManager().getList(player, "gui.record_mode_select.auto_lore"))
                .build());

        fillBorder(inv);
        addBack(inv, player);
        player.openInventory(inv);
    }

    /** 調速方塊編輯（軌下鑽石塊） */
    public void openSpeedBlockEdit(Player player, String blockKey) {
        var sbMgr = plugin.getSpeedBlockManager();
        com.avery.atrain.model.SpeedBlock sb = sbMgr.getByKey(blockKey);
        if (sb == null) {
            TextUtil.send(player, plugin.getLanguageManager().get(player, "speed_block.not_found"));
            return;
        }

        GuiHolder holder = new GuiHolder(GuiHolder.Type.SPEED_BLOCK_EDIT);
        holder.set("block_key", blockKey);
        String title = msg(player, "gui.speed_block.title");
        Inventory inv = Bukkit.createInventory(holder, 45, TextUtil.component(title));
        holder.setInventory(inv);

        String speedStr = String.format("%.2f", sb.getSpeed());
        inv.setItem(4, new ItemBuilder(Material.DIAMOND_BLOCK)
                .name(msg(player, "gui.speed_block.current", Map.of("speed", speedStr)))
                .lore(plugin.getLanguageManager().getList(player, "gui.speed_block.hint"))
                .build());

        inv.setItem(11, new ItemBuilder(Material.RED_DYE)
                .name(msg(player, "gui.speed_block.slower"))
                .lore(msg(player, "gui.speed_block.slower_lore"))
                .build());
        inv.setItem(13, new ItemBuilder(Material.MINECART)
                .name(msg(player, "gui.speed_block.speed_value", Map.of("speed", speedStr)))
                .lore(msg(player, "gui.speed_block.speed_value_lore"))
                .build());
        inv.setItem(15, new ItemBuilder(Material.LIME_DYE)
                .name(msg(player, "gui.speed_block.faster"))
                .lore(msg(player, "gui.speed_block.faster_lore"))
                .build());

        inv.setItem(20, new ItemBuilder(Material.COAL)
                .name(msg(player, "gui.speed_block.preset_slow"))
                .build());
        inv.setItem(22, new ItemBuilder(Material.IRON_INGOT)
                .name(msg(player, "gui.speed_block.preset_cruise"))
                .build());
        inv.setItem(24, new ItemBuilder(Material.GOLD_INGOT)
                .name(msg(player, "gui.speed_block.preset_fast"))
                .build());

        inv.setItem(29, new ItemBuilder(Material.CLOCK)
                .name(msg(player, "gui.speed_block.ramp", Map.of("blocks", String.valueOf(sb.getRamp()))))
                .lore(msg(player, "gui.speed_block.ramp_lore"))
                .build());
        inv.setItem(30, new ItemBuilder(Material.REDSTONE)
                .name(msg(player, "gui.speed_block.ramp_down"))
                .build());
        inv.setItem(32, new ItemBuilder(Material.GLOWSTONE_DUST)
                .name(msg(player, "gui.speed_block.ramp_up"))
                .build());

        fillBorder(inv);
        addClose(inv, player);
        player.openInventory(inv);
    }

    // ==========================================
    // 站點導覽與路線指南 GUI (Station Guide GUIs)
    // ==========================================

    public void openGuideMain(Player player) {
        GuiHolder holder = new GuiHolder(GuiHolder.Type.GUIDE_MAIN);
        Inventory inv = Bukkit.createInventory(holder, 45, TextUtil.component(msg(player, "gui.guide.title")));
        holder.setInventory(inv);

        Stop nearest = null;
        double minDistance = Double.MAX_VALUE;
        Location pLoc = player.getLocation();
        boolean isAdmin = player.hasPermission("atrain.admin");
        for (Stop stop : plugin.getStopManager().getAllStops()) {
            if (!stop.getWorld().equals(pLoc.getWorld().getName())) continue;
            if (!stop.canAccess(player.getUniqueId(), isAdmin)) continue;
            Location sLoc = stop.getPrimaryRailLocation();
            if (sLoc != null) {
                double dist = pLoc.distance(sLoc);
                if (dist < minDistance) {
                    minDistance = dist;
                    nearest = stop;
                }
            }
        }

        ItemBuilder nearestItem = new ItemBuilder(Material.COMPASS)
                .name(msg(player, "gui.guide.nearest"));
        List<String> nearestLore = new ArrayList<>();
        if (nearest != null) {
            List<Line> lines = plugin.getLineManager().getLinesAtStop(nearest.getId());
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < lines.size(); i++) {
                sb.append(lines.get(i).getFormattedName());
                if (i < lines.size() - 1) sb.append("§7, ");
            }
            Location sLoc = nearest.getPrimaryRailLocation();
            String coordsStr = sLoc != null ? String.format("%d, %d, %d", sLoc.getBlockX(), sLoc.getBlockY(), sLoc.getBlockZ()) : "未知";

            nearestLore.add(msg(player, "gui.guide.nearest_name", Map.of("name", nearest.getDisplayName())));
            nearestLore.add(msg(player, "gui.guide.nearest_dist", Map.of("dist", String.format("%.1f", minDistance))));
            nearestLore.add("§e站點座標: §f" + coordsStr);
            nearestLore.add(msg(player, "gui.guide.nearest_lines", Map.of("lines", sb.toString().isEmpty() ? "§7無" : sb.toString())));
            nearestLore.add("");
            if (minDistance <= 15.0) {
                nearestLore.add("§a▶ 您已在車站附近，點擊設為乘車起點");
            } else {
                nearestLore.add("§e▶ 點擊取得該站座標指引 (需前往附近方可設為起點)");
            }
            holder.set("nearest_stop_id", nearest.getId());
            holder.set("nearest_dist", String.valueOf(minDistance));
            holder.set("nearest_coords", coordsStr);
        } else {
            nearestLore.add(msg(player, "gui.guide.no_nearest"));
        }
        nearestItem.lore(nearestLore);
        inv.setItem(10, nearestItem.build());

        inv.setItem(12, new ItemBuilder(Material.MAP)
                .name(msg(player, "gui.guide.lines_overview"))
                .lore(plugin.getLanguageManager().getList(player, "gui.guide.lines_overview_lore"))
                .build());

        inv.setItem(14, new ItemBuilder(Material.HOPPER)
                .name(msg(player, "gui.guide.transfers_overview"))
                .lore(plugin.getLanguageManager().getList(player, "gui.guide.transfers_overview_lore"))
                .build());

        inv.setItem(16, new ItemBuilder(Material.BEACON)
                .name(msg(player, "gui.guide.planner"))
                .lore(plugin.getLanguageManager().getList(player, "gui.guide.planner_lore"))
                .build());

        if (player.hasPermission("atrain.admin")) {
            inv.setItem(20, new ItemBuilder(Material.REDSTONE_TORCH)
                    .name(msg(player, "gui.guide.admin_panel"))
                    .lore(msg(player, "gui.guide.admin_panel_lore"))
                    .build());
        }

        fillBorder(inv);
        addClose(inv, player);
        player.openInventory(inv);
    }

    public void openGuideLineList(Player player, int page) {
        GuiHolder holder = new GuiHolder(GuiHolder.Type.GUIDE_LINE_LIST);
        holder.set("page", String.valueOf(page));
        Inventory inv = Bukkit.createInventory(holder, 54, TextUtil.component(msg(player, "gui.guide_line_list.title")));
        holder.setInventory(inv);

        List<Line> lines = new ArrayList<>(plugin.getLineManager().getAllLines());
        int perPage = 28, start = page * perPage;
        int slot = 10;

        for (int i = start; i < Math.min(start + perPage, lines.size()); i++) {
            Line line = lines.get(i);
            if (slot % 9 == 8) slot += 2;
            List<String> lore = new ArrayList<>();
            lore.add(msg(player, "gui.line_list.stops_count", Map.of("count", String.valueOf(line.getStopIds().size()))));
            lore.add(line.isCircular() ? "§e[環狀線]" : "§b[雙向線]");
            lore.add("");
            lore.add("§e▶ 點擊查看路線詳細站點與轉乘");

            inv.setItem(slot, new ItemBuilder(Material.MINECART)
                    .name(line.getFormattedName() + " §7(" + line.getId() + ")")
                    .lore(lore)
                    .build());
            holder.set("line_" + slot, line.getId());
            slot++;
        }

        if (page > 0) inv.setItem(GuiSlots.PREV_PAGE, new ItemBuilder(Material.ARROW).name(msg(player, "gui.prev_page")).build());
        if ((page + 1) * perPage < lines.size()) inv.setItem(GuiSlots.NEXT_PAGE, new ItemBuilder(Material.ARROW).name(msg(player, "gui.next_page")).build());

        fillBorder(inv);
        addBack(inv, player);
        addClose(inv, player);
        player.openInventory(inv);
    }

    public void openGuideLineDetail(Player player, String lineId) {
        Line line = plugin.getLineManager().getLine(lineId);
        if (line == null) {
            openGuideLineList(player, 0);
            return;
        }

        GuiHolder holder = new GuiHolder(GuiHolder.Type.GUIDE_LINE_DETAIL);
        holder.set("line_id", lineId);
        Inventory inv = Bukkit.createInventory(holder, 54, TextUtil.component("§b路線詳情: " + line.getFormattedName()));
        holder.setInventory(inv);

        boolean isAdmin = player.hasPermission("atrain.admin");
        List<String> stopIds = line.getStopIds();
        int slot = 10;
        for (int i = 0; i < Math.min(28, stopIds.size()); i++) {
            if (slot % 9 == 8) slot += 2;
            String stopId = stopIds.get(i);
            Stop stop = plugin.getStopManager().getStop(stopId);
            if (stop != null && !stop.canAccess(player.getUniqueId(), isAdmin)) {
                List<String> maskedLore = new ArrayList<>();
                maskedLore.add("§7順序: §f第 " + (i + 1) + " 站");
                maskedLore.add("§c此為私人車站，您沒有存取權限");
                inv.setItem(slot, new ItemBuilder(Material.BARRIER)
                        .name("§8[私人車站]")
                        .lore(maskedLore)
                        .build());
                slot++;
                continue;
            }
            String stopName = stop != null ? stop.getDisplayName() : stopId;

            List<Line> linesAtStop = plugin.getLineManager().getLinesAtStop(stopId);
            List<String> lore = new ArrayList<>();
            lore.add("§7順序: §f第 " + (i + 1) + " 站");

            if (linesAtStop.size() > 1) {
                StringBuilder sb = new StringBuilder("§e可轉乘: ");
                for (Line l : linesAtStop) {
                    if (!l.getId().equals(lineId)) sb.append(l.getFormattedName()).append(" ");
                }
                lore.add(sb.toString());
            }

            lore.add("");
            lore.add("§a左鍵 ➔ 設為導航起點");
            lore.add("§c右鍵 ➔ 設為導航終點");

            inv.setItem(slot, new ItemBuilder(linesAtStop.size() > 1 ? Material.GOLD_BLOCK : Material.MINECART)
                    .name("§f" + stopName)
                    .lore(lore)
                    .build());
            holder.set("stop_" + slot, stopId);
            slot++;
        }

        fillBorder(inv);
        addBack(inv, player);
        addClose(inv, player);
        player.openInventory(inv);
    }

    public void openGuideTransferList(Player player, int page) {
        GuiHolder holder = new GuiHolder(GuiHolder.Type.GUIDE_TRANSFER_LIST);
        holder.set("page", String.valueOf(page));
        Inventory inv = Bukkit.createInventory(holder, 54, TextUtil.component(msg(player, "gui.guide_transfers.title")));
        holder.setInventory(inv);

        boolean isAdmin = player.hasPermission("atrain.admin");
        List<Stop> transferStops = new ArrayList<>();
        for (Stop stop : plugin.getStopManager().getAllStops()) {
            if (!stop.canAccess(player.getUniqueId(), isAdmin)) continue;
            if (plugin.getLineManager().getLinesAtStop(stop.getId()).size() >= 2 || !stop.getKeyStations().isEmpty()) {
                transferStops.add(stop);
            }
        }

        int perPage = 28, start = page * perPage;
        int slot = 10;

        for (int i = start; i < Math.min(start + perPage, transferStops.size()); i++) {
            Stop stop = transferStops.get(i);
            if (slot % 9 == 8) slot += 2;

            List<Line> lines = plugin.getLineManager().getLinesAtStop(stop.getId());
            List<String> lore = new ArrayList<>();
            lore.add("§e交會路線 (" + lines.size() + " 條):");
            for (Line l : lines) {
                lore.add("  §7• " + l.getFormattedName());
            }
            if (!stop.getKeyStations().isEmpty()) {
                lore.add("§6重點轉乘標記: §f" + stop.getKeyStations().size() + " 個");
            }
            lore.add("");
            lore.add("§a左鍵 ➔ 設為導航起點");
            lore.add("§c右鍵 ➔ 設為導航終點");

            inv.setItem(slot, new ItemBuilder(Material.HOPPER)
                    .name("§f" + stop.getDisplayName() + " §7(轉乘站)")
                    .lore(lore)
                    .build());
            holder.set("stop_" + slot, stop.getId());
            slot++;
        }

        if (page > 0) inv.setItem(GuiSlots.PREV_PAGE, new ItemBuilder(Material.ARROW).name(msg(player, "gui.prev_page")).build());
        if ((page + 1) * perPage < transferStops.size()) inv.setItem(GuiSlots.NEXT_PAGE, new ItemBuilder(Material.ARROW).name(msg(player, "gui.next_page")).build());

        fillBorder(inv);
        addBack(inv, player);
        addClose(inv, player);
        player.openInventory(inv);
    }

    public void openGuidePlanner(Player player) {
        openGuidePlanner(player, null, null);
    }

    public void openGuidePlanner(Player player, String originStopId, String destStopId) {
        GuiHolder holder = new GuiHolder(GuiHolder.Type.GUIDE_PLANNER);
        if (originStopId != null) holder.set("origin_stop_id", originStopId);
        if (destStopId != null) holder.set("dest_stop_id", destStopId);

        Inventory inv = Bukkit.createInventory(holder, 45, TextUtil.component(msg(player, "gui.guide_planner.title")));
        holder.setInventory(inv);

        Stop origin = originStopId != null ? plugin.getStopManager().getStop(originStopId) : null;
        Stop dest = destStopId != null ? plugin.getStopManager().getStop(destStopId) : null;

        inv.setItem(11, new ItemBuilder(Material.EMERALD)
                .name("§a§l起點站: §f" + (origin != null ? origin.getDisplayName() : "未選擇 (點擊設定)"))
                .lore("§7點擊開啟站點選單選擇起點")
                .build());

        inv.setItem(15, new ItemBuilder(Material.REDSTONE_BLOCK)
                .name("§c§l終點站: §f" + (dest != null ? dest.getDisplayName() : "未選擇 (點擊設定)"))
                .lore("§7點擊開啟站點選單選擇終點")
                .build());

        boolean canCalculate = origin != null && dest != null && !origin.getId().equals(dest.getId());
        inv.setItem(22, new ItemBuilder(canCalculate ? Material.COMPASS : Material.BARRIER)
                .name(canCalculate ? "§b§l搜尋最優搭乘路線 §e[點擊規劃]" : "§7請先設定起點與終點")
                .lore(canCalculate ? List.of("§7點擊計算轉乘與搭乘路線") : List.of("§c起點與終點不可相同"))
                .build());

        if (plugin.getActiveNavigationManager().hasActiveNavigation(player)) {
            inv.setItem(31, new ItemBuilder(Material.BARRIER)
                    .name("§c§l❌ 取消當前進行中的導航")
                    .lore("§7點擊終止目前的即時導航狀態")
                    .build());
        }

        fillBorder(inv);
        addBack(inv, player);
        addClose(inv, player);
        player.openInventory(inv);
    }

    public void openGuideSelectStop(Player player, boolean isOrigin, int page) {
        openGuideSelectStop(player, isOrigin, null, null, page);
    }

    public void openGuideSelectStop(Player player, boolean isOrigin, String originStopId, String destStopId, int page) {
        GuiHolder holder = new GuiHolder(GuiHolder.Type.GUIDE_SELECT_STOP);
        holder.set("is_origin", String.valueOf(isOrigin));
        holder.set("page", String.valueOf(page));
        if (originStopId != null) holder.set("origin_stop_id", originStopId);
        if (destStopId != null) holder.set("dest_stop_id", destStopId);
        String title = isOrigin ? "§a請選擇【起點站】" : "§c請選擇【終點站】";
        Inventory inv = Bukkit.createInventory(holder, 54, TextUtil.component(title));
        holder.setInventory(inv);

        boolean isAdmin = player.hasPermission("atrain.admin");
        List<Stop> stops = new ArrayList<>();
        for (Stop stop : plugin.getStopManager().getAllStops()) {
            if (stop.canAccess(player.getUniqueId(), isAdmin)) {
                stops.add(stop);
            }
        }
        Location pLoc = player.getLocation();

        int perPage = 28, start = page * perPage;
        int slot = 10;

        for (int i = start; i < Math.min(start + perPage, stops.size()); i++) {
            Stop stop = stops.get(i);
            if (slot % 9 == 8) slot += 2;

            List<String> lore = new ArrayList<>();
            List<Line> lines = plugin.getLineManager().getLinesAtStop(stop.getId());
            StringBuilder sb = new StringBuilder("§e途經路線: ");
            for (int k = 0; k < lines.size(); k++) {
                sb.append(lines.get(k).getFormattedName());
                if (k < lines.size() - 1) sb.append("§7, ");
            }
            lore.add(sb.toString().isEmpty() ? "§7無路線" : sb.toString());

            if (stop.getWorld().equals(pLoc.getWorld().getName())) {
                Location sLoc = stop.getPrimaryRailLocation();
                if (sLoc != null) {
                    lore.add("§7距離您: §a" + String.format("%.1f", pLoc.distance(sLoc)) + " 公尺");
                }
            }

            lore.add("");
            lore.add("§e▶ 點擊選取此站");

            inv.setItem(slot, new ItemBuilder(isOrigin ? Material.EMERALD_BLOCK : Material.REDSTONE_BLOCK)
                    .name("§f" + stop.getDisplayName())
                    .lore(lore)
                    .build());
            holder.set("stop_" + slot, stop.getId());
            slot++;
        }

        if (page > 0) inv.setItem(GuiSlots.PREV_PAGE, new ItemBuilder(Material.ARROW).name(msg(player, "gui.prev_page")).build());
        if ((page + 1) * perPage < stops.size()) inv.setItem(GuiSlots.NEXT_PAGE, new ItemBuilder(Material.ARROW).name(msg(player, "gui.next_page")).build());

        fillBorder(inv);
        addBack(inv, player);
        addClose(inv, player);
        player.openInventory(inv);
    }

    public void openGuidePlannerResult(Player player, com.avery.atrain.service.RoutePlannerService.RoutePlan plan) {
        GuiHolder holder = new GuiHolder(GuiHolder.Type.GUIDE_PLANNER_RESULT);
        holder.set("origin_stop_id", plan.originStopId());
        holder.set("dest_stop_id", plan.destStopId());

        Inventory inv = Bukkit.createInventory(holder, 54, TextUtil.component("§b搭乘指引規劃結果"));
        holder.setInventory(inv);

        if (!plan.found()) {
            inv.setItem(22, new ItemBuilder(Material.BARRIER)
                    .name("§c無法找到可連通的搭乘路線")
                    .lore("§7請檢查起點與終點站是否由路線連接")
                    .build());
        } else {
            inv.setItem(4, new ItemBuilder(Material.BEACON)
                    .name("§a§l路線搜尋完成：§f" + plan.originStopName() + " §7➔ §f" + plan.destStopName())
                    .lore(List.of(
                            "§e總行經站數: §f" + plan.totalStops() + " 站",
                            "§e轉乘次數: §f" + plan.totalTransfers() + " 次"
                    ))
                    .build());

            int slot = 19;
            List<com.avery.atrain.service.RoutePlannerService.RouteStep> steps = plan.steps();
            for (int i = 0; i < steps.size(); i++) {
                var step = steps.get(i);
                List<String> lore = new ArrayList<>();
                lore.add("§7搭乘線路: " + step.lineColor() + step.lineDisplayName());
                lore.add("§7上車站點: §f" + step.fromStopName());
                lore.add("§7下車站點: §f" + step.toStopName() + (step.isTransferNext() ? " §e[需換線轉乘]" : " §a[抵達目的地]"));
                if (!step.intermediateStopNames().isEmpty()) {
                    lore.add("§7途經站點: §f" + String.join(" ➔ ", step.intermediateStopNames()));
                }

                inv.setItem(slot, new ItemBuilder(step.isTransferNext() ? Material.HOPPER : Material.MINECART)
                        .name("§e第 " + (i + 1) + " 段行程: " + step.lineColor() + step.lineDisplayName())
                        .lore(lore)
                        .build());
                slot += 2;
                if (slot > 25) break;
            }

            inv.setItem(38, new ItemBuilder(Material.EMERALD_BLOCK)
                    .name("§a§l🚀 開始即時導航")
                    .lore("§7開啟導航追蹤，轉乘時系統將自動為您下車！")
                    .build());

            inv.setItem(40, new ItemBuilder(Material.PAPER)
                    .name("§b§l📢 分享至聊天室")
                    .lore("§7將此搭乘指引廣播給全伺服器玩家觀看")
                    .build());

            inv.setItem(42, new ItemBuilder(Material.BARRIER)
                    .name("§c§l❌ 取消 / 返回")
                    .lore("§7返回路線規劃選單")
                    .build());
        }

        fillBorder(inv);
        addBack(inv, player);
        addClose(inv, player);
        player.openInventory(inv);
    }
}
