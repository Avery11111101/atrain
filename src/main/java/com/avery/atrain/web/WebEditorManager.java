package com.avery.atrain.web;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.model.FareMode;
import com.avery.atrain.model.Line;
import com.avery.atrain.model.SignboardSettings;
import com.avery.atrain.model.Stop;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 網頁編輯器安全工作階段管理器（仿 LuckPerms `/lp editor` 驗證機制）。
 * 網頁端的任何修改不會直接寫入伺服器，而是產生一個有時效性的一次性短碼 Token；
 * 必須由擁有 `atrain.admin` 權限的管理員在遊戲內或伺服器終端機執行 `/tr apply <token>` 才會原子套用。
 */
public class WebEditorManager {

    public static final long DEFAULT_TTL_MILLIS = 15 * 60 * 1000L;
    private static final int MAX_PENDING_SESSIONS = 64;
    private static final String TOKEN_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private final AtrainPlugin plugin;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, PendingSession> pendingSessions = new ConcurrentHashMap<>();
    private final long ttlMillis;

    public record PendingSession(
            String token,
            Map<String, Object> payload,
            long createdAtMillis,
            long expiresAtMillis
    ) {}

    public record ApplyResult(
            boolean success,
            String message,
            int stopsUpdated,
            int linesUpdated,
            int settingsUpdated
    ) {}

    public WebEditorManager(AtrainPlugin plugin) {
        this(plugin, DEFAULT_TTL_MILLIS);
    }

    public WebEditorManager(AtrainPlugin plugin, long ttlMillis) {
        this.plugin = plugin;
        this.ttlMillis = Math.max(5_000L, ttlMillis);
    }

    /**
     * 建立一個一次性待套用工作階段，並回傳權杖與套用指令資訊。
     */
    public PendingSession createSession(Map<String, Object> payload) {
        if (payload == null) {
            throw new IllegalArgumentException("編輯內容不可為空");
        }
        purgeExpired();
        if (pendingSessions.size() >= MAX_PENDING_SESSIONS) {
            String oldestKey = null;
            long oldestTime = Long.MAX_VALUE;
            for (Map.Entry<String, PendingSession> entry : pendingSessions.entrySet()) {
                if (entry.getValue().createdAtMillis() < oldestTime) {
                    oldestTime = entry.getValue().createdAtMillis();
                    oldestKey = entry.getKey();
                }
            }
            if (oldestKey != null) {
                pendingSessions.remove(oldestKey);
            }
        }
        long now = System.currentTimeMillis();
        String token;
        do {
            token = generateToken();
        } while (pendingSessions.containsKey(token));
        PendingSession session = new PendingSession(token, payload, now, now + ttlMillis);
        pendingSessions.put(token, session);
        return session;
    }

    public PendingSession peekSession(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) return null;
        String key = rawToken.trim().toUpperCase(Locale.ROOT);
        PendingSession session = pendingSessions.get(key);
        if (session == null) return null;
        if (System.currentTimeMillis() > session.expiresAtMillis()) {
            pendingSessions.remove(key, session);
            return null;
        }
        return session;
    }

    /**
     * 驗證並一次性消費 Token，將變更套用至插件資料模型並持久化。
     */
    public ApplyResult applySession(String rawToken) {
        if (rawToken == null || rawToken.isBlank()) {
            return new ApplyResult(false, "請提供有效的套用代碼。", 0, 0, 0);
        }
        String key = rawToken.trim().toUpperCase(Locale.ROOT);
        PendingSession session = pendingSessions.remove(key);
        if (session == null) {
            return new ApplyResult(false, "找不到該編輯代碼或已被使用。", 0, 0, 0);
        }
        if (System.currentTimeMillis() > session.expiresAtMillis()) {
            return new ApplyResult(false, "該編輯代碼已過期，請在網頁重新產生。", 0, 0, 0);
        }
        if (plugin == null) {
            return new ApplyResult(false, "插件實例不可用。", 0, 0, 0);
        }

        int stopsUpdated = applyStops(asMap(session.payload().get("stops")));
        int linesUpdated = applyLines(asMap(session.payload().get("lines")));
        int settingsUpdated = applySettings(asMap(session.payload().get("settings")));

        if (plugin.getDataStore() != null) {
            plugin.getDataStore().save();
        }
        if (plugin.getStationSignManager() != null) {
            plugin.getStationSignManager().refreshAllSigns();
        }
        if (plugin.getWebMapServer() != null) {
            plugin.getWebMapServer().invalidateCache();
        }

        return new ApplyResult(
                true,
                String.format(Locale.ROOT, "已套用網頁變更：更新 %d 個站點、%d 條路線、%d 項全域設定。",
                        stopsUpdated, linesUpdated, settingsUpdated),
                stopsUpdated,
                linesUpdated,
                settingsUpdated
        );
    }

    @SuppressWarnings("unchecked")
    private int applyStops(Map<String, Object> stopsPatch) {
        if (stopsPatch == null || stopsPatch.isEmpty() || plugin.getStopManager() == null) {
            return 0;
        }
        int updated = 0;
        for (Map.Entry<String, Object> entry : stopsPatch.entrySet()) {
            String stopId = entry.getKey();
            Map<String, Object> patch = asMap(entry.getValue());
            if (patch == null) continue;
            Stop stop = plugin.getStopManager().getStop(stopId);
            if (stop == null) continue;

            if (patch.containsKey("displayName")) {
                String val = asString(patch.get("displayName"));
                if (val != null && !val.isBlank()) stop.setDisplayName(val.trim());
            }
            if (patch.containsKey("englishName")) {
                String val = asString(patch.get("englishName"));
                stop.setEnglishName(val != null ? val.trim() : "");
            }
            if (patch.containsKey("dwellSeconds")) {
                Double sec = asDouble(patch.get("dwellSeconds"));
                if (sec != null && sec >= 0) {
                    stop.setDwellTimeTicks((int) Math.round(sec * 20.0));
                }
            }
            if (patch.containsKey("infoPrev")) {
                String val = asString(patch.get("infoPrev"));
                stop.setInfoPrev(val != null && !val.isBlank() ? val.trim() : "-");
            }
            if (patch.containsKey("infoNext")) {
                String val = asString(patch.get("infoNext"));
                stop.setInfoNext(val != null && !val.isBlank() ? val.trim() : "-");
            }
            if (patch.containsKey("displayLineId")) {
                String val = asString(patch.get("displayLineId"));
                stop.setDisplayLineId(val != null && !val.isBlank() ? val.trim() : null);
            }
            if (patch.containsKey("returnLineId")) {
                String val = asString(patch.get("returnLineId"));
                stop.setReturnLineId(val != null && !val.isBlank() ? val.trim() : null);
            }
            if (patch.containsKey("keyDirection")) {
                String val = asString(patch.get("keyDirection"));
                stop.setKeyDirection(val != null && !val.isBlank() ? val.trim() : "-");
            }
            if (patch.containsKey("adminInfo")) {
                String val = asString(patch.get("adminInfo"));
                stop.setAdminInfo(val != null ? val.trim() : "");
            }
            if (patch.containsKey("keyStations") && patch.get("keyStations") instanceof List<?> list) {
                List<String> ks = new ArrayList<>();
                for (Object item : list) {
                    String s = asString(item);
                    if (s != null && !s.isBlank() && !s.equals(stop.getId())) {
                        ks.add(s.trim());
                    }
                }
                stop.setKeyStations(ks);
            }
            if (patch.containsKey("travelSeconds")) {
                Map<String, Object> tsMap = asMap(patch.get("travelSeconds"));
                if (tsMap != null) {
                    Map<String, Integer> updatedMap = new LinkedHashMap<>(stop.getLineTravelSeconds());
                    for (Map.Entry<String, Object> te : tsMap.entrySet()) {
                        Double sec = asDouble(te.getValue());
                        if (sec != null && sec > 0) {
                            updatedMap.put(te.getKey(), (int) Math.round(sec));
                        } else if (sec != null && sec <= 0) {
                            updatedMap.remove(te.getKey());
                        }
                    }
                    stop.setLineTravelSeconds(updatedMap);
                }
            }
            if (patch.containsKey("publicAccess")) {
                Boolean pub = asBoolean(patch.get("publicAccess"));
                if (pub != null) stop.setPublicAccess(pub);
            }
            if (patch.containsKey("allowedPlayers") && patch.get("allowedPlayers") instanceof List<?> list) {
                Set<UUID> resolved = new LinkedHashSet<>();
                for (Object item : list) {
                    UUID uuid = resolvePlayerUuid(asString(item));
                    if (uuid != null) resolved.add(uuid);
                }
                stop.getAllowedPlayers().clear();
                stop.getAllowedPlayers().addAll(resolved);
            }
            if (patch.containsKey("fareMode")) {
                FareMode mode = FareMode.fromString(asString(patch.get("fareMode")));
                if (mode != null) stop.setFareMode(mode);
            }
            if (patch.containsKey("flatFare")) {
                Double v = asDouble(patch.get("flatFare"));
                if (v != null && Double.isFinite(v) && v >= 0 && v <= Stop.MAX_FARE) {
                    stop.setFlatFare(v);
                }
            }
            if (patch.containsKey("farePerBlock")) {
                Double v = asDouble(patch.get("farePerBlock"));
                if (v != null && Double.isFinite(v) && v >= 0 && v <= Stop.MAX_FARE) {
                    stop.setFarePerBlock(v);
                }
            }
            if (patch.containsKey("signboard")) {
                Map<String, Object> sbMap = asMap(patch.get("signboard"));
                if (sbMap != null) {
                    applySignboardPatch(stop.getSignboardSettings(), sbMap);
                }
            }
            updated++;
        }
        return updated;
    }

    private void applySignboardPatch(SignboardSettings target, Map<String, Object> sbMap) {
        if (sbMap.containsKey("default")) {
            applyProfilePatch(target.getDefaultProfile(), asMap(sbMap.get("default")));
        }
        if (sbMap.containsKey("forward")) {
            applyProfilePatch(target.getForwardProfile(), asMap(sbMap.get("forward")));
        }
        if (sbMap.containsKey("return")) {
            applyProfilePatch(target.getReturnProfile(), asMap(sbMap.get("return")));
        }
    }

    public static void applyProfilePatch(SignboardSettings.SignboardProfile profile, Map<String, Object> map) {
        if (profile == null || map == null) return;
        if (map.containsKey("arrowDirection")) profile.setArrowDirection(asString(map.get("arrowDirection")));
        if (map.containsKey("platformLabel")) profile.setPlatformLabel(asString(map.get("platformLabel")));
        if (map.containsKey("stationName")) profile.setStationName(asString(map.get("stationName")));
        if (map.containsKey("subtitle")) profile.setSubtitle(asString(map.get("subtitle")));
        if (map.containsKey("leftStopText")) profile.setLeftStopText(asString(map.get("leftStopText")));
        if (map.containsKey("rightStopText")) profile.setRightStopText(asString(map.get("rightStopText")));
        if (map.containsKey("bgColor")) profile.setBgColor(asString(map.get("bgColor")));
        if (map.containsKey("borderColor")) profile.setBorderColor(asString(map.get("borderColor")));
        if (map.containsKey("platformBgColor")) profile.setPlatformBgColor(asString(map.get("platformBgColor")));
        if (map.containsKey("platformTextColor")) profile.setPlatformTextColor(asString(map.get("platformTextColor")));
        if (map.containsKey("titleTextColor")) profile.setTitleTextColor(asString(map.get("titleTextColor")));
        if (map.containsKey("subtitleTextColor")) profile.setSubtitleTextColor(asString(map.get("subtitleTextColor")));
        if (map.containsKey("barColor")) profile.setBarColor(asString(map.get("barColor")));
        if (map.containsKey("barTextColor")) profile.setBarTextColor(asString(map.get("barTextColor")));
        if (map.containsKey("showCenterBlock")) {
            Object raw = map.get("showCenterBlock");
            if (raw == null || "auto".equalsIgnoreCase(String.valueOf(raw))) {
                profile.setShowCenterBlock(null);
            } else {
                profile.setShowCenterBlock(asBoolean(raw));
            }
        }
        if (map.containsKey("centerBlockColor")) profile.setCenterBlockColor(asString(map.get("centerBlockColor")));
    }

    private int applyLines(Map<String, Object> linesPatch) {
        if (linesPatch == null || linesPatch.isEmpty() || plugin.getLineManager() == null) {
            return 0;
        }
        int updated = 0;
        for (Map.Entry<String, Object> entry : linesPatch.entrySet()) {
            String lineId = entry.getKey();
            Map<String, Object> patch = asMap(entry.getValue());
            if (patch == null) continue;
            Line line = plugin.getLineManager().getLine(lineId);
            if (line == null) continue;

            if (patch.containsKey("displayName")) {
                String val = asString(patch.get("displayName"));
                if (val != null && !val.isBlank()) line.setDisplayName(val.trim());
            }
            if (patch.containsKey("color")) {
                String val = asString(patch.get("color"));
                if (val != null && !val.isBlank()) line.setColor(val.trim());
            }
            if (patch.containsKey("maxSpeed")) {
                Double spd = asDouble(patch.get("maxSpeed"));
                if (spd != null && Double.isFinite(spd) && spd > 0.0 && spd <= 5.0) {
                    line.setMaxSpeed(spd);
                }
            }
            if (patch.containsKey("circular")) {
                Boolean circ = asBoolean(patch.get("circular"));
                if (circ != null) line.setCircular(circ);
            }
            if (patch.containsKey("stopIds") && patch.get("stopIds") instanceof List<?> list) {
                List<String> newIds = new ArrayList<>();
                for (Object item : list) {
                    String sid = asString(item);
                    if (sid != null && !sid.isBlank()) {
                        String trimmed = sid.trim();
                        if (!newIds.contains(trimmed)) {
                            newIds.add(trimmed);
                        }
                    }
                }
                syncLineStops(line, newIds);
            }
            if (patch.containsKey("batchFare")) {
                Map<String, Object> fareMap = asMap(patch.get("batchFare"));
                if (fareMap != null) {
                    FareMode mode = FareMode.fromString(asString(fareMap.get("mode")));
                    Double amt = asDouble(fareMap.get("amount"));
                    if (mode != null) {
                        double safeAmt = (amt != null && Double.isFinite(amt) && amt >= 0 && amt <= Stop.MAX_FARE) ? amt : 0.0;
                        plugin.getLineManager().applyFareToLine(line.getId(), mode, safeAmt);
                    }
                }
            }
            updated++;
        }
        return updated;
    }

    private void syncLineStops(Line line, List<String> newIds) {
        if (plugin.getStopManager() == null) {
            line.setStopIds(newIds);
            return;
        }
        Set<String> oldSet = new LinkedHashSet<>(line.getStopIds());
        Set<String> newSet = new LinkedHashSet<>(newIds);
        for (String removed : oldSet) {
            if (!newSet.contains(removed)) {
                Stop s = plugin.getStopManager().getStop(removed);
                if (s != null) {
                    s.getLineIds().remove(line.getId());
                    if (line.getId().equals(s.getDisplayLineId())) s.setDisplayLineId(null);
                    if (line.getId().equals(s.getReturnLineId())) s.setReturnLineId(null);
                }
            }
        }
        for (String added : newSet) {
            Stop s = plugin.getStopManager().getStop(added);
            if (s != null && !s.getLineIds().contains(line.getId())) {
                s.getLineIds().add(line.getId());
            }
        }
        line.updateStopsAndPreserveSegments(newIds);
    }

    private int applySettings(Map<String, Object> settingsPatch) {
        if (settingsPatch == null || settingsPatch.isEmpty() || plugin.getConfigManager() == null) {
            return 0;
        }
        int updated = 0;
        if (settingsPatch.containsKey("cinematicCountdown")) {
            Boolean v = asBoolean(settingsPatch.get("cinematicCountdown"));
            if (v != null) {
                plugin.getConfigManager().setCinematicCountdownEnabled(v);
                updated++;
            }
        }
        if (settingsPatch.containsKey("hangRailEnabled")) {
            Boolean v = asBoolean(settingsPatch.get("hangRailEnabled"));
            if (v != null) {
                plugin.getConfigManager().setHangRailEnabled(v);
                updated++;
            }
        }
        return updated;
    }

    private UUID resolvePlayerUuid(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.trim();
        try {
            return UUID.fromString(trimmed);
        } catch (IllegalArgumentException ignored) {}
        if (Bukkit.getServer() != null) {
            Player online = Bukkit.getPlayerExact(trimmed);
            if (online != null) return online.getUniqueId();
            OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(trimmed);
            if (cached != null) return cached.getUniqueId();
        }
        return null;
    }

    private String generateToken() {
        StringBuilder sb = new StringBuilder(8);
        for (int i = 0; i < 8; i++) {
            sb.append(TOKEN_ALPHABET.charAt(random.nextInt(TOKEN_ALPHABET.length())));
        }
        return sb.toString();
    }

    private void purgeExpired() {
        long now = System.currentTimeMillis();
        pendingSessions.entrySet().removeIf(e -> now > e.getValue().expiresAtMillis());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        return o instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
    }

    private static String asString(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    private static Double asDouble(Object o) {
        if (o instanceof Number n) return n.doubleValue();
        if (o instanceof String s && !s.isBlank()) {
            try { return Double.parseDouble(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    private static Boolean asBoolean(Object o) {
        if (o instanceof Boolean b) return b;
        if (o instanceof String s) {
            if ("true".equalsIgnoreCase(s.trim())) return Boolean.TRUE;
            if ("false".equalsIgnoreCase(s.trim())) return Boolean.FALSE;
        }
        return null;
    }
}
