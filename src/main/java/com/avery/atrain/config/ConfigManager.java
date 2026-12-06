package com.avery.atrain.config;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.hangrail.HangRailType;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.List;

public class ConfigManager {
    private final AtrainPlugin plugin;
    private FileConfiguration config;
    private List<HangRailType> hangRailTypes = new ArrayList<>();

    public ConfigManager(AtrainPlugin plugin) {
        this.plugin = plugin;
    }

    public void load() {
        plugin.saveDefaultConfig();
        plugin.reloadConfig();
        config = plugin.getConfig();
        loadHangRailTypes();
    }

    private void loadHangRailTypes() {
        hangRailTypes = new ArrayList<>();
        List<?> raw = config.getList("hang_rail.types");
        if (raw == null || raw.isEmpty()) {
            hangRailTypes.add(HangRailType.ironBarsDefault());
            return;
        }
        for (Object item : raw) {
            if (item instanceof ConfigurationSection sec) {
                parseHangType(sec);
            } else if (item instanceof java.util.Map<?, ?> map) {
                String block = String.valueOf(map.get("block"));
                int offset = map.containsKey("offset") ? ((Number) map.get("offset")).intValue() : -2;
                Material mat = parseMaterial(block);
                if (mat != null) hangRailTypes.add(new HangRailType(mat, offset));
            }
        }
        if (hangRailTypes.isEmpty()) {
            hangRailTypes.add(HangRailType.ironBarsDefault());
        }
    }

    private void parseHangType(ConfigurationSection sec) {
        Material mat = parseMaterial(sec.getString("block", "IRON_BARS"));
        int offset = sec.getInt("offset", -2);
        if (mat != null) hangRailTypes.add(new HangRailType(mat, offset));
    }

    private Material parseMaterial(String name) {
        if (name == null) return null;
        String normalized = name.toUpperCase()
                .replace("IRON_FENCE", "IRON_BARS");
        if (normalized.contains(":")) {
            normalized = normalized.split(":")[0];
        }
        Material mat = Material.matchMaterial(normalized);
        return mat;
    }

    public boolean isAutoStopEnabled() { return config.getBoolean("settings.auto_stop", true); }
    public boolean isStationDisplayEnabled() { return config.getBoolean("settings.station_display", true); }
    public int getStationDisplayIntervalTicks() {
        return Math.max(10, config.getInt("settings.station_display_interval_ticks", 20));
    }
    public boolean isCartSpawnEnabled() { return config.getBoolean("settings.cart_spawn", true); }
    public boolean isCartSpawnAutoMount() { return config.getBoolean("settings.cart_spawn_auto_mount", true); }
    public double getCartSpawnRadius() { return config.getDouble("settings.cart_spawn_radius", 2.5); }
    public int getCartSpawnCooldownTicks() { return config.getInt("settings.cart_spawn_cooldown", 40); }
    public double getCartSpeed() { return config.getDouble("settings.cart_speed", 0.6); }
    public double getCurveSpeed() { return config.getDouble("settings.curve_speed", 0.4); }
    public double getCurveSpeedRatio() { return config.getDouble("settings.curve_speed_ratio", 0.7); }
    public double getBoostSpeed() { return config.getDouble("settings.boost_speed", 1.0); }
    public boolean isPoweredBoost() { return config.getBoolean("settings.powered_boost", true); }
    public double getSpeedBlockDefault() { return config.getDouble("speed_block.default_speed", 0.6); }
    public int getSpeedBlockDefaultRamp() { return Math.max(0, config.getInt("speed_block.default_ramp", 4)); }
    public double getSpeedBlockAcceleration() { return config.getDouble("speed_block.acceleration", 0.06); }
    public int getCurveLookahead() { return Math.max(1, config.getInt("settings.curve_lookahead", 5)); }
    public boolean isTrainControlEnabled() { return config.getBoolean("settings.train_control", true); }
    public boolean isCinematicTransitEnabled() { return config.getBoolean("settings.cinematic_transit", true); }
    public int getDefaultSegmentSeconds() { return Math.max(5, config.getInt("settings.default_segment_seconds", 30)); }
    public boolean isCinematicSoundEnabled() { return config.getBoolean("settings.cinematic_sound", true); }
    public float getCinematicSoundVolume() {
        double v = config.getDouble("settings.cinematic_sound_volume", 0.06);
        if (!Double.isFinite(v)) return 0.06f;
        return (float) Math.max(0.0, Math.min(1.0, v));
    }
    public int getCinematicSoundIntervalTicks() {
        return Math.max(10, config.getInt("settings.cinematic_sound_interval_ticks", 30));
    }
    public boolean isCinematicCountdownEnabled() { return config.getBoolean("settings.cinematic_countdown", true); }
    public void setCinematicCountdownEnabled(boolean enabled) {
        config.set("settings.cinematic_countdown", enabled);
        plugin.saveConfig();
    }
    public int getTrainMaxCars() { return Math.max(1, config.getInt("settings.train_max_cars", 4)); }
    public double getTrainCoupleDistance() { return config.getDouble("settings.train_couple_distance", 2.0); }

    public boolean isTrainConsistEnabled() { return config.getBoolean("train-consist.enabled", true); }
    public int getTrainConsistMaxCars() { return Math.max(1, config.getInt("train-consist.max-cars", 4)); }
    public double getTrainConsistCarSpacing() { return Math.max(1.2, config.getDouble("train-consist.car-spacing", 1.6)); }
    public int getTrainConsistMinCoupleDwellTicks() { return Math.max(0, config.getInt("train-consist.min-couple-dwell-ticks", 40)); }
    public int getSpawnDelay() { return config.getInt("settings.cart_spawn_delay", 40); }
    public int getDepartureDelay() { return config.getInt("settings.cart_departure_delay", 80); }
    public int getDefaultDwellTime() { return config.getInt("settings.default_dwell_time", 80); }
    public int getDespawnDelay() { return config.getInt("settings.cart_despawn_delay", 20); }

    public boolean isPathGuidance() { return config.getBoolean("movement.path_guidance", false); }
    public boolean isVanillaMovement() { return !isPathGuidance(); }
    public double getGuidanceStrength() { return config.getDouble("movement.guidance_strength", 0.65); }
    public int getGuidanceInterval() { return config.getInt("movement.guidance_interval_ticks", 2); }
    public boolean isStallRecovery() { return config.getBoolean("movement.stall_recovery", false); }
    public int getStallRecoveryTicks() { return config.getInt("movement.stall_recovery_ticks", 10); }
    public double getMinCruiseSpeed() { return config.getDouble("movement.min_cruise_speed", 0.06); }
    public boolean isObstructionCheck() { return config.getBoolean("movement.obstruction_check", true); }
    public double getObstructionDistance() { return config.getDouble("movement.obstruction_distance", 1.2); }

    public boolean isTitleEnabled() { return config.getBoolean("display.title_enabled", true); }
    public boolean isActionbarEnabled() { return config.getBoolean("display.actionbar_enabled", true); }
    public boolean isScoreboardEnabled() { return config.getBoolean("display.scoreboard_enabled", true); }

    public double getSampleDistance() { return config.getDouble("route_recording.sample_distance", 2.0); }
    public int getRecordingDwellTicks() { return Math.max(0, config.getInt("route_recording.dwell_ticks", 80)); }
    public String getDefaultLanguage() { return config.getString("default_language", "zh_TW"); }

    public boolean isHangRailEnabled() { return config.getBoolean("hang_rail.enabled", false); }
    public List<HangRailType> getHangRailTypes() { return hangRailTypes; }

    public boolean isAutoCheckUpdate() { return config.getBoolean("update.auto_check", true); }
    public boolean isAutoDownloadUpdate() { return config.getBoolean("update.auto_download", false); }

    public void setHangRailEnabled(boolean enabled) {
        config.set("hang_rail.enabled", enabled);
        plugin.saveConfig();
    }

    public boolean isWebMapEnabled() { return config.getBoolean("web-map.enabled", true); }
    public String getWebMapHost() { return config.getString("web-map.host", "127.0.0.1"); }
    public int getWebMapPort() { return config.getInt("web-map.port", 8765); }
    public String getWebMapTitle() { return config.getString("web-map.title", "Atrain 鐵路路線圖"); }
    public boolean isWebMapIncludePrivateStations() {
        return config.getBoolean("web-map.include-private-stations", false);
    }

    public boolean isEconomyEnabled() { return config.getBoolean("economy.enabled", true); }
    public boolean isEconomyPayStationOwner() { return config.getBoolean("economy.pay-station-owner", true); }
}

