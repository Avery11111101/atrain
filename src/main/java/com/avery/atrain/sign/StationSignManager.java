package com.avery.atrain.sign;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.manager.StopManager;
import com.avery.atrain.model.Line;
import com.avery.atrain.model.Stop;
import com.avery.atrain.model.TravelDirection;
import com.avery.atrain.util.TextUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Sign;
import org.bukkit.block.sign.Side;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 車站告示牌管理器：負責讀寫 {@code plugins/atrain/signs.yml}、綁定/解除綁定與雙向看板渲染。
 */
public class StationSignManager {

    private static final String FILE_NAME = "signs.yml";
    private static final String ROOT_KEY = "signs";

    private final AtrainPlugin plugin;
    private final Map<String, StationSign> signs = new LinkedHashMap<>();

    /**
     * 解析後的看板顯示資訊（路線與上/下一站名稱）。
     */
    public record ResolvedDisplay(Line line, String prevName, String nextName) {}

    public StationSignManager(AtrainPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * 從 {@code plugins/atrain/signs.yml} 載入已綁定的車站看板資料。
     */
    public void load() {
        signs.clear();
        File file = new File(plugin.getDataFolder(), FILE_NAME);
        if (!file.exists()) {
            return;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = yaml.getConfigurationSection(ROOT_KEY);
        if (sec == null) {
            return;
        }
        for (String id : sec.getKeys(false)) {
            ConfigurationSection entry = sec.getConfigurationSection(id);
            if (entry == null) {
                continue;
            }
            String world = entry.getString("world");
            String stopId = entry.getString("stop_id");
            if (world == null || world.isBlank() || stopId == null || stopId.isBlank()) {
                continue;
            }
            int x = entry.getInt("x");
            int y = entry.getInt("y");
            int z = entry.getInt("z");
            SignDirectionMode mode = SignDirectionMode.fromString(entry.getString("direction_mode"));
            StationSign sign = new StationSign(world, x, y, z, stopId, mode);
            signs.put(sign.getLocationKey(), sign);
        }
    }

    /**
     * 將目前所有已綁定的車站看板資料儲存至 {@code plugins/atrain/signs.yml}。
     */
    public void save() {
        if (!plugin.getDataFolder().exists()) {
            plugin.getDataFolder().mkdirs();
        }
        File file = new File(plugin.getDataFolder(), FILE_NAME);
        YamlConfiguration yaml = new YamlConfiguration();
        int idx = 0;
        for (StationSign sign : signs.values()) {
            String path = ROOT_KEY + ".s" + (idx++);
            yaml.set(path + ".world", sign.getWorld());
            yaml.set(path + ".x", sign.getX());
            yaml.set(path + ".y", sign.getY());
            yaml.set(path + ".z", sign.getZ());
            yaml.set(path + ".stop_id", sign.getStopId());
            yaml.set(path + ".direction_mode", sign.getDirectionMode().name());
        }
        try {
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().severe("無法儲存 " + FILE_NAME + ": " + e.getMessage());
        }
    }

    /**
     * 綁定指定座標的告示牌至站點與方向模式，成功後立即寫檔。
     */
    public boolean bindSign(Location loc, String stopId, SignDirectionMode mode) {
        String key = StationSign.locationKey(loc);
        if (key == null || stopId == null || stopId.isBlank()) {
            return false;
        }
        if (plugin.getStopManager().getStop(stopId) == null) {
            return false;
        }
        StationSign sign = new StationSign(
                loc.getWorld().getName(),
                loc.getBlockX(),
                loc.getBlockY(),
                loc.getBlockZ(),
                stopId,
                mode != null ? mode : SignDirectionMode.AUTO
        );
        signs.put(key, sign);
        save();
        return true;
    }

    /**
     * 解除指定座標的告示牌綁定，成功移除時立即寫檔。
     */
    public boolean unbindSign(Location loc) {
        String key = StationSign.locationKey(loc);
        if (key == null) {
            return false;
        }
        StationSign removed = signs.remove(key);
        if (removed == null) {
            return false;
        }
        save();
        return true;
    }

    /**
     * 查詢指定座標上的車站看板，若未綁定則回傳 {@code null}。
     */
    public StationSign getSignAt(Location loc) {
        String key = StationSign.locationKey(loc);
        return key != null ? signs.get(key) : null;
    }

    /**
     * 取得綁定至指定站點的所有車站看板清單。
     */
    public List<StationSign> getSignsForStop(String stopId) {
        if (stopId == null) {
            return List.of();
        }
        List<StationSign> result = new ArrayList<>();
        for (StationSign sign : signs.values()) {
            if (stopId.equals(sign.getStopId())) {
                result.add(sign);
            }
        }
        return result;
    }

    /**
     * 重新渲染指定站點的所有已綁定看板。
     */
    public void refreshSignsForStop(String stopId) {
        if (stopId == null) {
            return;
        }
        for (StationSign stationSign : getSignsForStop(stopId)) {
            renderSign(stationSign);
        }
    }

    /**
     * 重新渲染所有已綁定的車站看板。
     */
    public void refreshAllSigns() {
        for (StationSign stationSign : signs.values()) {
            renderSign(stationSign);
        }
    }

    /**
     * 依站點與方向模式推算應顯示的路線與上/下一站名稱。
     */
    public ResolvedDisplay resolveDisplay(Stop stop, SignDirectionMode mode, Location signLoc) {
        if (stop == null) {
            return new ResolvedDisplay(null, null, null);
        }
        StopManager stopMgr = plugin.getStopManager();
        SignDirectionMode effectiveMode = mode != null ? mode : SignDirectionMode.AUTO;

        if (effectiveMode == SignDirectionMode.AUTO) {
            return new ResolvedDisplay(
                    stopMgr.resolveDisplayLine(stop, signLoc),
                    stopMgr.resolveDisplayPrev(stop, signLoc),
                    stopMgr.resolveDisplayNext(stop, signLoc)
            );
        }

        if (effectiveMode == SignDirectionMode.FORWARD) {
            Location forwardAt = stop.getRailLocation(TravelDirection.FORWARD);
            return new ResolvedDisplay(
                    stopMgr.resolveDisplayLine(stop, forwardAt),
                    stopMgr.resolveDisplayPrev(stop, forwardAt),
                    stopMgr.resolveDisplayNext(stop, forwardAt)
            );
        }

        // RETURN 模式：優先透過回程鐵軌/回程金磚位置委派 StopManager 判定
        Location returnAt = resolveReturnAnchor(stop);
        if (returnAt != null && stop.isOnReturnPlatformOnly(returnAt)) {
            return new ResolvedDisplay(
                    stopMgr.resolveDisplayLine(stop, returnAt),
                    stopMgr.resolveDisplayPrev(stop, returnAt),
                    stopMgr.resolveDisplayNext(stop, returnAt)
            );
        }

        // 若站點尚未劃分獨立回程金磚（單月台雙向共用），改依路線設定反向推算
        return resolveReturnByLine(stop);
    }

    private void renderSign(StationSign stationSign) {
        Location loc = stationSign.toLocation();
        if (loc == null || loc.getWorld() == null) {
            return;
        }
        World world = loc.getWorld();
        int chunkX = stationSign.getX() >> 4;
        int chunkZ = stationSign.getZ() >> 4;
        if (!world.isChunkLoaded(chunkX, chunkZ)) {
            return;
        }

        Block block = world.getBlockAt(stationSign.getX(), stationSign.getY(), stationSign.getZ());
        if (!(block.getState() instanceof Sign sign)) {
            return;
        }

        Stop stop = plugin.getStopManager().getStop(stationSign.getStopId());
        if (stop == null) {
            return;
        }

        ResolvedDisplay display = resolveDisplay(stop, stationSign.getDirectionMode(), loc);
        Component line0 = display.line() != null
                ? TextUtil.component(display.line().getFormattedColor() + TextUtil.escapePlain(display.line().getDisplayName()))
                : TextUtil.component("§7[未指定路線]");
        String prevText = normalizeStopName(display.prevName());
        String nextText = normalizeStopName(display.nextName());

        var side = sign.getSide(Side.FRONT);
        side.line(0, line0);
        side.line(1, TextUtil.component("§7▲ 上站: §f" + TextUtil.escapePlain(prevText)));
        side.line(2, TextUtil.component("§e★ 本站: §a" + TextUtil.escapePlain(stop.getDisplayName())));
        side.line(3, TextUtil.component("§7▼ 下站: §f" + TextUtil.escapePlain(nextText)));
        sign.setWaxed(true);
        sign.update(true, false);
    }

    private Location resolveReturnAnchor(Stop stop) {
        Location railLoc = stop.getRailLocation(TravelDirection.REVERSE);
        if (railLoc != null && stop.isOnReturnPlatformOnly(railLoc)) {
            return railLoc;
        }
        World world = Bukkit.getWorld(stop.getWorld());
        if (world == null) {
            return railLoc;
        }
        for (String key : stop.getReturnGoldBlocks()) {
            int[] coords = Stop.parseKey(key);
            if (coords == null) {
                continue;
            }
            Location above = new Location(world, coords[0] + 0.5, coords[1] + 1.0, coords[2] + 0.5);
            if (stop.isOnReturnPlatformOnly(above)) {
                return above;
            }
        }
        return railLoc;
    }

    private ResolvedDisplay resolveReturnByLine(Stop stop) {
        StopManager stopMgr = plugin.getStopManager();
        Line forwardLine = stopMgr.resolveDisplayLine(stop, null);
        String returnLineId = stop.getReturnLineId();
        if (returnLineId != null) {
            Line returnLine = plugin.getLineManager().getLine(returnLineId);
            if (returnLine != null && returnLine.getStopIds().contains(stop.getId())) {
                boolean sameLine = forwardLine == null || forwardLine.getId().equals(returnLine.getId());
                String prev = sameLine
                        ? stopMgr.getNextStopName(returnLine, stop.getId())
                        : stopMgr.getPrevStopName(returnLine, stop.getId());
                String next = sameLine
                        ? stopMgr.getPrevStopName(returnLine, stop.getId())
                        : stopMgr.getNextStopName(returnLine, stop.getId());
                return new ResolvedDisplay(returnLine, prev, next);
            }
        }
        if (forwardLine != null) {
            return new ResolvedDisplay(
                    forwardLine,
                    stopMgr.getNextStopName(forwardLine, stop.getId()),
                    stopMgr.getPrevStopName(forwardLine, stop.getId())
            );
        }
        String manualPrev = cleanManualInfo(stop.getInfoNext());
        String manualNext = cleanManualInfo(stop.getInfoPrev());
        return new ResolvedDisplay(null, manualPrev, manualNext);
    }

    private static String cleanManualInfo(String value) {
        if (value == null || value.isBlank() || "-".equals(value)) {
            return null;
        }
        return value;
    }

    private static String normalizeStopName(String name) {
        if (name == null || name.isBlank() || "-".equals(name)) {
            return "終點";
        }
        return name;
    }

    /**
     * 尋找指定位置 {@code maxDistance} 格範圍內最近的已註冊站點（供自動帶入站點使用）。
     */
    public Stop findNearestStop(Location loc, double maxDistance) {
        if (loc == null || loc.getWorld() == null || plugin.getStopManager() == null) {
            return null;
        }
        String worldName = loc.getWorld().getName();
        double maxDistSq = maxDistance * maxDistance;
        Stop best = null;
        double bestDistSq = Double.MAX_VALUE;

        for (Stop stop : plugin.getStopManager().getAllStops()) {
            if (stop == null || !worldName.equals(stop.getWorld())) {
                continue;
            }
            double dSq = distanceSquaredToStop(loc, stop);
            if (dSq <= maxDistSq && dSq < bestDistSq) {
                bestDistSq = dSq;
                best = stop;
            }
        }
        return best;
    }

    private static double distanceSquaredToStop(Location loc, Stop stop) {
        double best = Double.MAX_VALUE;
        Location primary = stop.getPrimaryRailLocation();
        if (primary != null && loc.getWorld().equals(primary.getWorld())) {
            best = Math.min(best, primary.distanceSquared(loc));
        }
        Location reverseRail = stop.getRailLocation(TravelDirection.REVERSE);
        if (reverseRail != null && loc.getWorld().equals(reverseRail.getWorld())) {
            best = Math.min(best, reverseRail.distanceSquared(loc));
        }
        for (Location goldLoc : stop.getGoldLocations(loc.getWorld())) {
            best = Math.min(best, goldLoc.distanceSquared(loc));
        }
        for (String key : stop.getReturnGoldBlocks()) {
            int[] coords = Stop.parseKey(key);
            if (coords == null) continue;
            Location returnGoldLoc = new Location(loc.getWorld(), coords[0] + 0.5, coords[1] + 0.5, coords[2] + 0.5);
            best = Math.min(best, returnGoldLoc.distanceSquared(loc));
        }
        return best;
    }
}
