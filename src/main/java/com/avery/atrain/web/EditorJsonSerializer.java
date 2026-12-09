package com.avery.atrain.web;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.manager.RouteManager;
import com.avery.atrain.model.FareMode;
import com.avery.atrain.model.Line;
import com.avery.atrain.model.SignboardSettings;
import com.avery.atrain.model.Stop;
import com.avery.atrain.web.SvgMapGenerator.StationNode;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 將伺服器的站點、路線、看板設定與全域開關序列化為網頁編輯器所需的 JSON 狀態。
 */
public final class EditorJsonSerializer {

    private EditorJsonSerializer() {}

    public static String serializeState(
            WebMapServer.MapSnapshot snapshot,
            String title,
            AtrainPlugin plugin
    ) {
        StringBuilder sb = new StringBuilder(8192);
        sb.append("{\"version\":").append(snapshot.version())
                .append(",\"title\":").append(jsonStr(title))
                .append(",\"settings\":{");

        boolean cinematicTransit = plugin == null || plugin.getConfigManager() == null
                || plugin.getConfigManager().isCinematicTransitEnabled();
        boolean countdown = plugin != null && plugin.getConfigManager() != null
                && plugin.getConfigManager().isCinematicCountdownEnabled();
        boolean hangRail = plugin != null && plugin.getConfigManager() != null
                && plugin.getConfigManager().isHangRailEnabled();
        int defaultSegSec = (plugin != null && plugin.getConfigManager() != null)
                ? plugin.getConfigManager().getDefaultSegmentSeconds()
                : 30;
        sb.append("\"cinematicTransit\":").append(cinematicTransit)
                .append(",\"cinematicCountdown\":").append(countdown)
                .append(",\"hangRailEnabled\":").append(hangRail)
                .append(",\"defaultSegmentSeconds\":").append(defaultSegSec)
                .append("}");

        sb.append(",\"stops\":[");
        List<StationNode> nodes = snapshot.nodes();
        Map<String, StationNode> nodeById = new HashMap<>();
        for (int i = 0; i < nodes.size(); i++) {
            StationNode node = nodes.get(i);
            nodeById.put(node.stop().getId(), node);
            if (i > 0) sb.append(',');
            appendStopJson(sb, node);
        }
        sb.append("],\"lines\":[");
        List<Line> lines = snapshot.lines();
        RouteManager routeManager = plugin != null ? plugin.getRouteManager() : null;
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) sb.append(',');
            appendLineJson(sb, lines.get(i), nodeById, routeManager);
        }
        sb.append("]}");
        return sb.toString();
    }

    private static void appendStopJson(StringBuilder sb, StationNode node) {
        Stop s = node.stop();
        FareMode fareMode = s.getFareMode() != null ? s.getFareMode() : FareMode.FREE;
        sb.append("{\"id\":").append(jsonStr(s.getId()))
                .append(",\"displayName\":").append(jsonStr(s.getDisplayName()))
                .append(",\"englishName\":").append(jsonStr(s.getEnglishName()))
                .append(",\"world\":").append(jsonStr(node.world()))
                .append(",\"x\":").append(String.format(Locale.ROOT, "%.2f", node.x()))
                .append(",\"y\":").append(String.format(Locale.ROOT, "%.2f", node.y()))
                .append(",\"z\":").append(String.format(Locale.ROOT, "%.2f", node.z()))
                .append(",\"coords\":").append(jsonStr(String.format(Locale.ROOT, "%.0f, %.0f, %.0f", node.x(), node.y(), node.z())))
                .append(",\"dwellSeconds\":").append(String.format(Locale.ROOT, "%.1f", s.getDwellTimeTicks() / 20.0))
                .append(",\"infoPrev\":").append(jsonStr(s.getInfoPrev()))
                .append(",\"infoNext\":").append(jsonStr(s.getInfoNext()))
                .append(",\"displayLineId\":").append(jsonStr(s.getDisplayLineId()))
                .append(",\"returnLineId\":").append(jsonStr(s.getReturnLineId()))
                .append(",\"keyDirection\":").append(jsonStr(s.getKeyDirection()))
                .append(",\"adminInfo\":").append(jsonStr(s.getAdminInfo()))
                .append(",\"publicAccess\":").append(s.isPublicAccess())
                .append(",\"ownerName\":").append(jsonStr(s.getOwnerName()))
                .append(",\"fareMode\":").append(jsonStr(fareMode.name()))
                .append(",\"flatFare\":").append(s.getFlatFare())
                .append(",\"farePerBlock\":").append(s.getFarePerBlock())
                .append(",\"goldCount\":").append(s.getGoldBlocks().size())
                .append(",\"returnGoldCount\":").append(s.getReturnGoldBlocks().size());

        sb.append(",\"keyStations\":[");
        List<String> ks = new ArrayList<>(s.getKeyStations());
        for (int i = 0; i < ks.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(jsonStr(ks.get(i)));
        }
        sb.append("]");

        sb.append(",\"allowedPlayers\":[");
        List<UUID> allowed = new ArrayList<>(s.getAllowedPlayers());
        for (int i = 0; i < allowed.size(); i++) {
            if (i > 0) sb.append(',');
            UUID uuid = allowed.get(i);
            String label = resolvePlayerDisplay(uuid);
            sb.append(jsonStr(label));
        }
        sb.append("]");

        sb.append(",\"travelSeconds\":{");
        boolean firstTs = true;
        for (Map.Entry<String, Integer> e : s.getLineTravelSeconds().entrySet()) {
            if (!firstTs) sb.append(',');
            firstTs = false;
            sb.append(jsonStr(e.getKey())).append(':').append(e.getValue());
        }
        sb.append("}");

        sb.append(",\"lineIds\":[");
        List<String> lIds = s.getLineIds();
        for (int i = 0; i < lIds.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(jsonStr(lIds.get(i)));
        }
        sb.append("]");

        SignboardSettings sbSet = s.getSignboardSettings() != null ? s.getSignboardSettings() : new SignboardSettings();
        sb.append(",\"signboard\":{");
        sb.append("\"default\":");
        appendProfileJson(sb, sbSet.getDefaultProfile());
        sb.append(",\"forward\":");
        appendProfileJson(sb, sbSet.getForwardProfile());
        sb.append(",\"return\":");
        appendProfileJson(sb, sbSet.getReturnProfile());
        sb.append("}}");
    }

    private static void appendProfileJson(StringBuilder sb, SignboardSettings.SignboardProfile p) {
        if (p == null) p = new SignboardSettings.SignboardProfile();
        sb.append('{')
                .append("\"arrowDirection\":").append(jsonNullableStr(p.getArrowDirection()))
                .append(",\"platformLabel\":").append(jsonNullableStr(p.getPlatformLabel()))
                .append(",\"stationName\":").append(jsonNullableStr(p.getStationName()))
                .append(",\"subtitle\":").append(jsonNullableStr(p.getSubtitle()))
                .append(",\"leftStopText\":").append(jsonNullableStr(p.getLeftStopText()))
                .append(",\"rightStopText\":").append(jsonNullableStr(p.getRightStopText()))
                .append(",\"bgColor\":").append(jsonNullableStr(p.getBgColor()))
                .append(",\"borderColor\":").append(jsonNullableStr(p.getBorderColor()))
                .append(",\"platformBgColor\":").append(jsonNullableStr(p.getPlatformBgColor()))
                .append(",\"platformTextColor\":").append(jsonNullableStr(p.getPlatformTextColor()))
                .append(",\"titleTextColor\":").append(jsonNullableStr(p.getTitleTextColor()))
                .append(",\"subtitleTextColor\":").append(jsonNullableStr(p.getSubtitleTextColor()))
                .append(",\"barColor\":").append(jsonNullableStr(p.getBarColor()))
                .append(",\"barTextColor\":").append(jsonNullableStr(p.getBarTextColor()))
                .append(",\"showCenterBlock\":").append(p.getShowCenterBlock() == null ? "null" : p.getShowCenterBlock())
                .append(",\"centerBlockColor\":").append(jsonNullableStr(p.getCenterBlockColor()))
                .append('}');
    }

    private static void appendLineJson(
            StringBuilder sb,
            Line line,
            Map<String, StationNode> nodeById,
            RouteManager routeManager
    ) {
        sb.append("{\"id\":").append(jsonStr(line.getId()))
                .append(",\"displayName\":").append(jsonStr(line.getDisplayName()))
                .append(",\"color\":").append(jsonStr(line.getColor()))
                .append(",\"hexColor\":").append(jsonStr(SvgMapGenerator.toHexColor(line.getColor())))
                .append(",\"maxSpeed\":").append(line.getMaxSpeed())
                .append(",\"circular\":").append(line.isCircular())
                .append(",\"stopIds\":[");
        List<String> ids = line.getStopIds();
        if (ids != null) {
            for (int i = 0; i < ids.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(jsonStr(ids.get(i)));
            }
        }
        sb.append("],\"segmentDistances\":[");
        int segCount = line.getSegmentCount();
        for (int i = 0; i < segCount; i++) {
            if (i > 0) sb.append(',');
            String fromId = line.getSegmentFromStopId(i);
            String toId = line.getSegmentToStopId(i);
            double dist = computeSegmentDistance(fromId, toId, nodeById, routeManager);
            sb.append(String.format(Locale.ROOT, "%.1f", dist));
        }
        sb.append("]}");
    }

    /**
     * 計算區間距離（優先累加已錄製軌道點距離，否則取兩站座標 3D 直線距離）。
     */
    private static double computeSegmentDistance(
            String fromId,
            String toId,
            Map<String, StationNode> nodeById,
            RouteManager routeManager
    ) {
        if (fromId == null || toId == null) return 0.0;
        if (routeManager != null) {
            List<Location> pts = routeManager.getRouteLocations(fromId, toId);
            if (pts != null && pts.size() >= 2) {
                double sum = 0.0;
                for (int i = 1; i < pts.size(); i++) {
                    Location a = pts.get(i - 1);
                    Location b = pts.get(i);
                    if (a.getWorld() != null && a.getWorld().equals(b.getWorld())) {
                        sum += a.distance(b);
                    }
                }
                if (sum > 0.0) return sum;
            }
        }
        StationNode a = nodeById.get(fromId);
        StationNode b = nodeById.get(toId);
        if (a == null || b == null) return 0.0;
        if (a.world() != null && b.world() != null && !a.world().equals(b.world())) return 0.0;
        double dx = b.x() - a.x();
        double dy = b.y() - a.y();
        double dz = b.z() - a.z();
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static String resolvePlayerDisplay(UUID uuid) {
        if (uuid == null) return "";
        if (Bukkit.getServer() != null) {
            OfflinePlayer op = Bukkit.getOfflinePlayer(uuid);
            if (op.getName() != null && !op.getName().isBlank()) {
                return op.getName();
            }
        }
        return uuid.toString();
    }

    private static String jsonNullableStr(String val) {
        return val == null ? "null" : jsonStr(val);
    }

    public static String jsonStr(String value) {
        if (value == null) return "\"\"";
        StringBuilder sb = new StringBuilder(value.length() + 4);
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) ch));
                    } else {
                        sb.append(ch);
                    }
                }
            }
        }
        sb.append('"');
        return sb.toString();
    }
}
