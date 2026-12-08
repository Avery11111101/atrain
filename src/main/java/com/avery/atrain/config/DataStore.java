package com.avery.atrain.config;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.model.FareMode;
import com.avery.atrain.model.Line;
import com.avery.atrain.model.Stop;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.*;

public class DataStore {
    private final AtrainPlugin plugin;
    private final Map<String, Line> lines = new LinkedHashMap<>();
    private final Map<String, Stop> stops = new LinkedHashMap<>();

    public DataStore(AtrainPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        lines.clear();
        stops.clear();
        loadStops();
        loadLines();
    }

    private void loadLines() {
        File file = new File(plugin.getDataFolder(), "lines.yml");
        if (!file.exists()) plugin.saveResource("lines.yml", false);
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = yaml.getConfigurationSection("lines");
        if (sec == null) return;
        for (String id : sec.getKeys(false)) {
            ConfigurationSection ls = sec.getConfigurationSection(id);
            if (ls == null) continue;
            Line line = new Line(id, ls.getString("display_name", id));
            line.setColor(ls.getString("color", "§a"));
            line.setMaxSpeed(ls.getDouble("max_speed", 0.35));
            line.setCircular(ls.getBoolean("circular", false));
            line.setStopIds(new ArrayList<>(ls.getStringList("stops")));
            List<String> rawPoints = ls.getStringList("route_points");
            Map<Integer, List<com.avery.atrain.model.RoutePoint>> forwardSegs = loadSegmentSection(
                    ls.getConfigurationSection("route_segments_forward"));
            if (forwardSegs.isEmpty()) {
                forwardSegs = loadSegmentSection(ls.getConfigurationSection("route_segments"));
            }
            Map<Integer, List<com.avery.atrain.model.RoutePoint>> reverseSegs = loadSegmentSection(
                    ls.getConfigurationSection("route_segments_reverse"));

            boolean migrated = false;
            if (!forwardSegs.isEmpty()) {
                for (Map.Entry<Integer, List<com.avery.atrain.model.RoutePoint>> entry : forwardSegs.entrySet()) {
                    int i = entry.getKey();
                    String fromId = line.getSegmentFromStopId(i, com.avery.atrain.model.TravelDirection.FORWARD);
                    String toId = line.getSegmentToStopId(i, com.avery.atrain.model.TravelDirection.FORWARD);
                    if (fromId != null && toId != null) {
                        Stop from = stops.get(fromId);
                        Stop to = stops.get(toId);
                        if (from != null && to != null) {
                            plugin.getRouteManager().saveRoute(from, to, entry.getValue());
                            migrated = true;
                        }
                    }
                }
            }
            if (!reverseSegs.isEmpty()) {
                for (Map.Entry<Integer, List<com.avery.atrain.model.RoutePoint>> entry : reverseSegs.entrySet()) {
                    int i = entry.getKey();
                    String fromId = line.getSegmentFromStopId(i, com.avery.atrain.model.TravelDirection.REVERSE);
                    String toId = line.getSegmentToStopId(i, com.avery.atrain.model.TravelDirection.REVERSE);
                    if (fromId != null && toId != null) {
                        Stop from = stops.get(fromId);
                        Stop to = stops.get(toId);
                        if (from != null && to != null) {
                            plugin.getRouteManager().saveRoute(from, to, entry.getValue());
                            migrated = true;
                        }
                    }
                }
            }
            if (rawPoints != null && !rawPoints.isEmpty()) {
                migrated = true;
            }

            if (migrated) {
                ls.set("route_points", null);
                ls.set("route_segments", null);
                ls.set("route_segments_forward", null);
                ls.set("route_segments_reverse", null);
                try {
                    yaml.save(file);
                } catch (IOException ignored) {}
                plugin.getLogger().info("已將路線 " + id + " 的舊軌跡資料轉移到獨立檔案並清理完畢。");
            }
            lines.put(id, line);
        }
    }

    private void loadStops() {
        File file = new File(plugin.getDataFolder(), "stops.yml");
        if (!file.exists()) {
            YamlConfiguration empty = new YamlConfiguration();
            empty.createSection("stops");
            try { empty.save(file); } catch (IOException ignored) {}
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = yaml.getConfigurationSection("stops");
        if (sec == null) return;
        for (String id : sec.getKeys(false)) {
            ConfigurationSection ss = sec.getConfigurationSection(id);
            if (ss == null) continue;
            Stop stop = new Stop();
            stop.setId(id);
            stop.setDisplayName(ss.getString("display_name", id));
            stop.setEnglishName(ss.getString("english_name", ""));
            stop.setWorld(ss.getString("world", "world"));
            stop.setLineIds(new ArrayList<>(ss.getStringList("lines")));
            stop.setDisplayLineId(ss.getString("display_line", null));
            stop.setReturnLineId(ss.getString("return_line", null));
            stop.setReturnGoldBlocks(new ArrayList<>(ss.getStringList("return_gold")));
            stop.setDwellTimeTicks(ss.getInt("dwell_time", plugin.getConfigManager().getDefaultDwellTime()));
            stop.setInfoPrev(ss.getString("info_prev", "-"));
            stop.setInfoNext(ss.getString("info_next", "-"));
            if (ss.isList("key_stations")) {
                stop.setKeyStations(ss.getStringList("key_stations"));
            } else {
                String oldKey = ss.getString("key_station", "-");
                if (!"-".equals(oldKey) && !oldKey.isBlank()) {
                    stop.setKeyStations(List.of(oldKey));
                }
            }
            stop.setKeyDirection(ss.getString("key_direction", "-"));
            stop.setAdminInfo(ss.getString("admin_info", ""));
            stop.setGoldBlocks(ss.getStringList("gold_blocks"));
            stop.setDisplayBlocks(ss.getStringList("display_blocks"));
            String ownerUuidStr = ss.getString("owner_uuid");
            if (ownerUuidStr != null && !ownerUuidStr.isBlank()) {
                try {
                    stop.setOwnerUuid(UUID.fromString(ownerUuidStr.trim()));
                } catch (IllegalArgumentException ignored) {}
            }
            stop.setOwnerName(ss.getString("owner_name", ""));
            stop.setPublicAccess(ss.getBoolean("public_access", true));
            for (String uuidStr : ss.getStringList("allowed_players")) {
                if (uuidStr == null || uuidStr.isBlank()) continue;
                try {
                    stop.addAllowedPlayer(UUID.fromString(uuidStr.trim()));
                } catch (IllegalArgumentException ignored) {}
            }
            stop.setFareMode(FareMode.fromString(ss.getString("fare_mode", "FREE")));
            stop.setFlatFare(ss.getDouble("flat_fare", 0.0));
            stop.setFarePerBlock(ss.getDouble("fare_per_block", 0.0));
            ConfigurationSection travelSec = ss.getConfigurationSection("travel_seconds");
            if (travelSec != null) {
                Map<String, Integer> travel = new HashMap<>();
                for (String lid : travelSec.getKeys(false)) {
                    travel.put(lid, travelSec.getInt(lid, 0));
                }
                stop.setLineTravelSeconds(travel);
            }
            stops.put(id, stop);
        }
    }

    public void save() {
        saveLines();
        saveStops();
        if (plugin.getBlueMapManager() != null) {
            plugin.getBlueMapManager().updateMap();
        }
        if (plugin.getStationSignManager() != null) {
            plugin.getStationSignManager().refreshAllSigns();
        }
        if (plugin.getWebMapServer() != null) {
            plugin.getWebMapServer().invalidateCache();
        }
    }

    private void saveLines() {
        File file = new File(plugin.getDataFolder(), "lines.yml");
        YamlConfiguration yaml = new YamlConfiguration();
        for (Line line : lines.values()) {
            String path = "lines." + line.getId();
            yaml.set(path + ".display_name", line.getDisplayName());
            yaml.set(path + ".color", line.getColor());
            yaml.set(path + ".max_speed", line.getMaxSpeed());
            yaml.set(path + ".circular", line.isCircular());
            yaml.set(path + ".stops", line.getStopIds());

        }
        try { yaml.save(file); } catch (IOException e) {
            plugin.getLogger().severe("無法儲存 lines.yml: " + e.getMessage());
        }
    }

    private void saveStops() {
        File file = new File(plugin.getDataFolder(), "stops.yml");
        YamlConfiguration yaml = new YamlConfiguration();
        for (Stop stop : stops.values()) {
            String path = "stops." + stop.getId();
            yaml.set(path + ".display_name", stop.getDisplayName());
            yaml.set(path + ".english_name", stop.getEnglishName());
            yaml.set(path + ".world", stop.getWorld());
            yaml.set(path + ".lines", stop.getLineIds());
            yaml.set(path + ".display_line", stop.getDisplayLineId());
            yaml.set(path + ".return_line", stop.getReturnLineId());
            yaml.set(path + ".return_gold", stop.getReturnGoldBlocks());
            yaml.set(path + ".dwell_time", stop.getDwellTimeTicks());
            yaml.set(path + ".info_prev", stop.getInfoPrev());
            yaml.set(path + ".info_next", stop.getInfoNext());
            yaml.set(path + ".key_stations", new ArrayList<>(stop.getKeyStations()));
            yaml.set(path + ".key_direction", stop.getKeyDirection());
            yaml.set(path + ".admin_info", stop.getAdminInfo());
            yaml.set(path + ".gold_blocks", stop.getGoldBlocks());
            yaml.set(path + ".display_blocks", stop.getDisplayBlocks());
            if (stop.getOwnerUuid() != null) {
                yaml.set(path + ".owner_uuid", stop.getOwnerUuid().toString());
                yaml.set(path + ".owner_name", stop.getOwnerName());
            }
            yaml.set(path + ".public_access", stop.isPublicAccess());
            List<String> allowedList = new ArrayList<>(stop.getAllowedPlayers().size());
            for (UUID uuid : stop.getAllowedPlayers()) {
                allowedList.add(uuid.toString());
            }
            yaml.set(path + ".allowed_players", allowedList);
            yaml.set(path + ".fare_mode", stop.getFareMode().name());
            yaml.set(path + ".flat_fare", stop.getFlatFare());
            yaml.set(path + ".fare_per_block", stop.getFarePerBlock());
            if (!stop.getLineTravelSeconds().isEmpty()) {
                for (Map.Entry<String, Integer> e : stop.getLineTravelSeconds().entrySet()) {
                    yaml.set(path + ".travel_seconds." + e.getKey(), e.getValue());
                }
            }
        }
        try { yaml.save(file); } catch (IOException e) {
            plugin.getLogger().severe("無法儲存 stops.yml: " + e.getMessage());
        }
    }

    public Map<String, Line> getLines() { return lines; }
    public Map<String, Stop> getStops() { return stops; }

    private static Map<Integer, List<com.avery.atrain.model.RoutePoint>> loadSegmentSection(ConfigurationSection sec) {
        Map<Integer, List<com.avery.atrain.model.RoutePoint>> segments = new LinkedHashMap<>();
        if (sec == null) return segments;
        for (String key : sec.getKeys(false)) {
            try {
                int idx = Integer.parseInt(key);
                List<com.avery.atrain.model.RoutePoint> pts = new ArrayList<>();
                for (String s : sec.getStringList(key)) {
                    com.avery.atrain.model.RoutePoint rp = com.avery.atrain.model.RoutePoint.fromString(s);
                    if (rp != null) pts.add(rp);
                }
                if (!pts.isEmpty()) segments.put(idx, pts);
            } catch (NumberFormatException ignored) {}
        }
        return segments;
    }

    private static void writeSegmentSection(YamlConfiguration yaml, String basePath,
            Map<Integer, List<com.avery.atrain.model.RoutePoint>> segments) {
        for (Map.Entry<Integer, List<com.avery.atrain.model.RoutePoint>> e : segments.entrySet()) {
            List<String> segStrings = new ArrayList<>();
            for (com.avery.atrain.model.RoutePoint rp : e.getValue()) {
                segStrings.add(rp.toDataString());
            }
            yaml.set(basePath + "." + e.getKey(), segStrings);
        }
    }
}
