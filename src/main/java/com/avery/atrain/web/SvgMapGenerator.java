package com.avery.atrain.web;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.model.FareMode;
import com.avery.atrain.model.Line;
import com.avery.atrain.model.RoutePoint;
import com.avery.atrain.model.Stop;
import com.avery.atrain.model.TravelDirection;
import com.avery.atrain.util.ColorUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 線上 SVG 鐵路路網圖生成器。
 * 採用現代深色地鐵圖風格（#0f172a），支援座標縮放、路線軌跡抽樣、同向多線偏移與站點徽章標記。
 */
public class SvgMapGenerator {

    /** 路線軌跡查詢介面（解除對 Bukkit / RouteManager 的直接耦合，便於單元測試） */
    @FunctionalInterface
    public interface RouteLookup {
        List<RoutePoint> getRoute(String fromStopId, String toStopId);
    }

    /** 已解析世界座標的車站快照節點 */
    public record StationNode(Stop stop, String world, double x, double y, double z) {}

    private static final int CANVAS_WIDTH = 1200;
    private static final int CANVAS_HEIGHT = 800;
    private static final double MAP_LEFT = 60.0;
    private static final double MAP_TOP = 64.0;
    private static final double MAP_RIGHT = 885.0;
    private static final double MAP_BOTTOM = 735.0;
    private static final double MAP_WIDTH = MAP_RIGHT - MAP_LEFT;
    private static final double MAP_HEIGHT = MAP_BOTTOM - MAP_TOP;

    private static final double LEGEND_X = 910.0;
    private static final double LEGEND_Y = 30.0;
    private static final double LEGEND_WIDTH = 265.0;
    private static final double LEGEND_HEIGHT = 740.0;

    private static final double PARALLEL_OFFSET_PX = 5.5;
    private static final double MIN_SAMPLE_DIST_PX_SQ = 16.0;
    private static final String DEFAULT_TITLE = "ATrain 鐵路路網圖";
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private static final Pattern LEGACY_HEX_PATTERN = Pattern.compile("[§&]x(?:[§&][0-9a-fA-F]){6}", Pattern.CASE_INSENSITIVE);
    private static final Pattern HASH_HEX_PATTERN = Pattern.compile("[§&]#[0-9a-fA-F]{6}", Pattern.CASE_INSENSITIVE);
    private static final Pattern LEGACY_CODE_PATTERN = Pattern.compile("[§&][0-9a-fA-Fk-oK-OrRxX]");

    private final AtrainPlugin plugin;

    public SvgMapGenerator() {
        this.plugin = null;
    }

    public SvgMapGenerator(AtrainPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * 從插件目前的站點、路線與軌跡資料生成 SVG 字串。
     */
    public String generateSvg() {
        if (plugin == null) {
            return generateSvg(Collections.emptyList(), Collections.emptyList(), null, DEFAULT_TITLE);
        }
        Collection<Stop> stops = plugin.getStopManager() != null
                ? plugin.getStopManager().getAllStops()
                : Collections.emptyList();
        Collection<Line> lines = plugin.getLineManager() != null
                ? plugin.getLineManager().getAllLines()
                : Collections.emptyList();
        RouteLookup lookup = plugin.getRouteManager() != null
                ? plugin.getRouteManager()::getRoute
                : null;
        return generateSvg(stops, lines, lookup, DEFAULT_TITLE);
    }

    /**
     * 無 Bukkit 依賴的核心生成方法（方便單元測試與離線渲染）。
     */
    public String generateSvg(Collection<Stop> stops, Collection<Line> lines, RouteLookup routeLookup) {
        return generateSvg(stops, lines, routeLookup, DEFAULT_TITLE);
    }

    /**
     * 無 Bukkit 依賴的核心生成方法（可自訂標題）。
     */
    public String generateSvg(Collection<Stop> stops, Collection<Line> lines, RouteLookup routeLookup, String title) {
        List<StationNode> nodes = new ArrayList<>();
        if (stops != null) {
            for (Stop stop : stops) {
                StationNode node = resolveStationNode(stop);
                if (node != null) {
                    nodes.add(node);
                }
            }
        }
        return generateSvgFromNodes(nodes, lines, routeLookup, title);
    }

    /**
     * 由已解析座標的車站節點快照生成 SVG（供 WebMapServer 在非主執行緒安全渲染）。
     */
    public String generateSvgFromNodes(
            List<StationNode> nodes,
            Collection<Line> lines,
            RouteLookup routeLookup,
            String title
    ) {
        String safeTitle = (title == null || title.isBlank()) ? DEFAULT_TITLE : title.trim();
        String generatedAt = LocalDateTime.now().format(TIME_FORMAT);

        List<StationNode> validNodes = nodes != null ? nodes : Collections.emptyList();
        List<Line> validLines = lines != null ? new ArrayList<>(lines) : Collections.emptyList();

        if (validNodes.isEmpty()) {
            return buildEmptySvg(safeTitle, generatedAt);
        }

        Map<String, StationNode> nodeById = new LinkedHashMap<>();
        for (StationNode node : validNodes) {
            if (node.stop() != null && node.stop().getId() != null) {
                nodeById.put(node.stop().getId(), node);
            }
        }
        if (nodeById.isEmpty()) {
            return buildEmptySvg(safeTitle, generatedAt);
        }

        Bounds bounds = computeBounds(validNodes, validLines, nodeById, routeLookup);
        ViewportTransform transform = ViewportTransform.fit(bounds);

        Map<String, List<Line>> stationLinesMap = buildStationLinesMap(validNodes, validLines);
        List<SegmentRenderData> segments = buildSegmentRenderList(validLines, nodeById, routeLookup, transform);

        StringBuilder svg = new StringBuilder(16384);
        appendSvgHeader(svg, safeTitle);
        appendDefsAndBackground(svg);
        appendGridAndScaleBar(svg, transform);
        appendRoutesLayer(svg, segments);
        appendStationsLayer(svg, validNodes, stationLinesMap, segments, transform);
        appendLegendPanel(svg, safeTitle, validLines, nodeById.size(), generatedAt);
        svg.append("</svg>\n");
        return svg.toString();
    }

    private static StationNode resolveStationNode(Stop stop) {
        if (stop == null || stop.getId() == null) return null;
        if (Bukkit.getServer() != null) {
            try {
                Location loc = stop.getPrimaryRailLocation();
                if (loc != null && loc.getWorld() != null) {
                    return new StationNode(stop, loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ());
                }
            } catch (Throwable ignored) {
                // 若世界未載入或測試環境無 Bukkit，回退至金磚座標解析
            }
        }
        String fallbackWorld = (stop.getWorld() != null && !stop.getWorld().isBlank()) ? stop.getWorld() : "world";
        StationNode node = fromGoldKeys(stop, fallbackWorld, stop.getGoldBlocks());
        if (node != null) return node;
        return fromGoldKeys(stop, fallbackWorld, stop.getReturnGoldBlocks());
    }

    private static StationNode fromGoldKeys(Stop stop, String world, List<String> keys) {
        if (keys == null || keys.isEmpty()) return null;
        for (String key : keys) {
            int[] p = Stop.parseKey(key);
            if (p != null) {
                return new StationNode(stop, world, p[0] + 0.5, p[1] + 1.0, p[2] + 0.5);
            }
        }
        return null;
    }

    private static Bounds computeBounds(
            List<StationNode> nodes,
            List<Line> lines,
            Map<String, StationNode> nodeById,
            RouteLookup routeLookup
    ) {
        double minX = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;

        for (StationNode node : nodes) {
            minX = Math.min(minX, node.x());
            maxX = Math.max(maxX, node.x());
            minZ = Math.min(minZ, node.z());
            maxZ = Math.max(maxZ, node.z());
        }

        if (routeLookup != null) {
            for (Line line : lines) {
                if (line == null) continue;
                int segCount = line.getSegmentCount();
                for (int i = 0; i < segCount; i++) {
                    String fromId = line.getSegmentFromStopId(i, TravelDirection.FORWARD);
                    String toId = line.getSegmentToStopId(i, TravelDirection.FORWARD);
                    if (fromId == null || toId == null) continue;
                    StationNode fromNode = nodeById.get(fromId);
                    StationNode toNode = nodeById.get(toId);
                    if (fromNode == null || toNode == null) continue;

                    List<RoutePoint> pts = routeLookup.getRoute(fromId, toId);
                    if (pts == null) continue;
                    for (RoutePoint pt : pts) {
                        if (pt == null) continue;
                        if (pt.getWorld() != null && fromNode.world() != null && !pt.getWorld().equals(fromNode.world())) {
                            continue;
                        }
                        minX = Math.min(minX, pt.getX());
                        maxX = Math.max(maxX, pt.getX());
                        minZ = Math.min(minZ, pt.getZ());
                        maxZ = Math.max(maxZ, pt.getZ());
                    }
                }
            }
        }

        double spanX = maxX - minX;
        double spanZ = maxZ - minZ;
        double minSpan = 80.0;
        if (spanX < minSpan) {
            double midX = (minX + maxX) * 0.5;
            minX = midX - minSpan * 0.5;
            maxX = midX + minSpan * 0.5;
        }
        if (spanZ < minSpan) {
            double midZ = (minZ + maxZ) * 0.5;
            minZ = midZ - minSpan * 0.5;
            maxZ = midZ + minSpan * 0.5;
        }
        double padX = (maxX - minX) * 0.06;
        double padZ = (maxZ - minZ) * 0.06;
        return new Bounds(minX - padX, maxX + padX, minZ - padZ, maxZ + padZ);
    }

    private static Map<String, List<Line>> buildStationLinesMap(List<StationNode> nodes, List<Line> lines) {
        Map<String, List<Line>> map = new HashMap<>();
        for (StationNode node : nodes) {
            map.put(node.stop().getId(), new ArrayList<>());
        }
        for (Line line : lines) {
            if (line == null || line.getStopIds() == null) continue;
            Set<String> seen = new LinkedHashSet<>(line.getStopIds());
            for (String stopId : seen) {
                List<Line> list = map.get(stopId);
                if (list != null) {
                    list.add(line);
                }
            }
        }
        return map;
    }

    private static List<SegmentRenderData> buildSegmentRenderList(
            List<Line> lines,
            Map<String, StationNode> nodeById,
            RouteLookup routeLookup,
            ViewportTransform transform
    ) {
        List<RawSegment> rawSegments = new ArrayList<>();
        Map<String, Integer> corridorTotals = new HashMap<>();

        for (Line line : lines) {
            if (line == null) continue;
            int segCount = line.getSegmentCount();
            for (int i = 0; i < segCount; i++) {
                String fromId = line.getSegmentFromStopId(i, TravelDirection.FORWARD);
                String toId = line.getSegmentToStopId(i, TravelDirection.FORWARD);
                if (fromId == null || toId == null) continue;
                StationNode fromNode = nodeById.get(fromId);
                StationNode toNode = nodeById.get(toId);
                if (fromNode == null || toNode == null) continue;

                String corridorKey = canonicalCorridorKey(fromId, toId);
                int indexInCorridor = corridorTotals.getOrDefault(corridorKey, 0);
                corridorTotals.put(corridorKey, indexInCorridor + 1);
                rawSegments.add(new RawSegment(line, fromNode, toNode, corridorKey, indexInCorridor));
            }
        }

        List<SegmentRenderData> result = new ArrayList<>(rawSegments.size());
        for (RawSegment seg : rawSegments) {
            int total = corridorTotals.getOrDefault(seg.corridorKey(), 1);
            double directionSign = seg.from().stop().getId().compareTo(seg.to().stop().getId()) <= 0 ? 1.0 : -1.0;
            double offsetPx = total > 1
                    ? (seg.indexInCorridor() - (total - 1) * 0.5) * PARALLEL_OFFSET_PX * directionSign
                    : 0.0;

            List<Point2D> screenPoints = sampleSegmentScreenPoints(seg.from(), seg.to(), routeLookup, transform);
            List<Point2D> offsetPoints = applyPerpendicularOffset(screenPoints, offsetPx);
            String colorHex = toHexColor(seg.line().getColor());
            result.add(new SegmentRenderData(seg.line(), colorHex, offsetPoints));
        }
        return result;
    }

    private static String canonicalCorridorKey(String a, String b) {
        return a.compareTo(b) <= 0 ? a + "\0" + b : b + "\0" + a;
    }

    private static List<Point2D> sampleSegmentScreenPoints(
            StationNode fromNode,
            StationNode toNode,
            RouteLookup routeLookup,
            ViewportTransform transform
    ) {
        List<Point2D> raw = new ArrayList<>();
        raw.add(new Point2D(transform.toScreenX(fromNode.x()), transform.toScreenY(fromNode.z())));

        List<RoutePoint> routePoints = routeLookup != null
                ? routeLookup.getRoute(fromNode.stop().getId(), toNode.stop().getId())
                : null;
        if (routePoints != null && !routePoints.isEmpty()) {
            for (RoutePoint pt : routePoints) {
                if (pt == null) continue;
                if (pt.getWorld() != null && fromNode.world() != null && !pt.getWorld().equals(fromNode.world())) {
                    continue;
                }
                raw.add(new Point2D(transform.toScreenX(pt.getX()), transform.toScreenY(pt.getZ())));
            }
        }

        Point2D endPt = new Point2D(transform.toScreenX(toNode.x()), transform.toScreenY(toNode.z()));
        raw.add(endPt);

        if (raw.size() <= 2) {
            return raw;
        }

        List<Point2D> sampled = new ArrayList<>();
        Point2D lastKept = raw.get(0);
        sampled.add(lastKept);
        for (int i = 1; i < raw.size() - 1; i++) {
            Point2D curr = raw.get(i);
            double dx = curr.x() - lastKept.x();
            double dy = curr.y() - lastKept.y();
            if (dx * dx + dy * dy >= MIN_SAMPLE_DIST_PX_SQ) {
                sampled.add(curr);
                lastKept = curr;
            }
        }
        Point2D last = raw.get(raw.size() - 1);
        double endDx = last.x() - lastKept.x();
        double endDy = last.y() - lastKept.y();
        if (sampled.size() == 1 || endDx * endDx + endDy * endDy >= 1.0) {
            sampled.add(last);
        } else {
            sampled.set(sampled.size() - 1, last);
        }
        return sampled;
    }

    private static List<Point2D> applyPerpendicularOffset(List<Point2D> points, double offsetPx) {
        if (Math.abs(offsetPx) < 0.01 || points.size() < 2) {
            return points;
        }
        List<Point2D> out = new ArrayList<>(points.size());
        for (int i = 0; i < points.size(); i++) {
            Point2D prev = points.get(Math.max(0, i - 1));
            Point2D next = points.get(Math.min(points.size() - 1, i + 1));
            double dx = next.x() - prev.x();
            double dy = next.y() - prev.y();
            double len = Math.hypot(dx, dy);
            if (len < 1e-6) {
                out.add(points.get(i));
            } else {
                double nx = -dy / len;
                double ny = dx / len;
                out.add(new Point2D(points.get(i).x() + nx * offsetPx, points.get(i).y() + ny * offsetPx));
            }
        }
        return out;
    }

    private String buildEmptySvg(String title, String generatedAt) {
        StringBuilder svg = new StringBuilder(2048);
        appendSvgHeader(svg, title);
        appendDefsAndBackground(svg);
        svg.append("  <g id=\"empty-state\">\n")
           .append("    <rect x=\"60\" y=\"64\" width=\"825\" height=\"671\" rx=\"14\" fill=\"#1e293b\" fill-opacity=\"0.45\" stroke=\"#334155\" stroke-dasharray=\"6 6\"/>\n")
           .append("    <text x=\"472.5\" y=\"385\" text-anchor=\"middle\" fill=\"#e2e8f0\" font-size=\"22\" font-weight=\"600\">目前尚無可顯示的車站座標資料</text>\n")
           .append("    <text x=\"472.5\" y=\"418\" text-anchor=\"middle\" fill=\"#94a3b8\" font-size=\"14\">請先建立車站月台並綁定金磚位置後重新整理地圖</text>\n")
           .append("  </g>\n");
        appendLegendPanel(svg, title, Collections.emptyList(), 0, generatedAt);
        svg.append("</svg>\n");
        return svg.toString();
    }

    private static void appendSvgHeader(StringBuilder svg, String title) {
        svg.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
           .append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 ")
           .append(CANVAS_WIDTH).append(' ').append(CANVAS_HEIGHT)
           .append("\" width=\"").append(CANVAS_WIDTH)
           .append("\" height=\"").append(CANVAS_HEIGHT)
           .append("\" font-family=\"'Segoe UI', 'Noto Sans TC', 'PingFang TC', 'Microsoft JhengHei', sans-serif\">\n")
           .append("  <title>").append(escapeXml(title)).append("</title>\n");
    }

    private static void appendDefsAndBackground(StringBuilder svg) {
        svg.append("  <defs>\n")
           .append("    <clipPath id=\"map-clip\">\n")
           .append("      <rect x=\"").append(fmt(MAP_LEFT - 20)).append("\" y=\"").append(fmt(MAP_TOP - 20))
           .append("\" width=\"").append(fmt(MAP_WIDTH + 40)).append("\" height=\"").append(fmt(MAP_HEIGHT + 40)).append("\" rx=\"12\"/>\n")
           .append("    </clipPath>\n")
           .append("  </defs>\n")
           .append("  <rect width=\"").append(CANVAS_WIDTH).append("\" height=\"").append(CANVAS_HEIGHT).append("\" fill=\"#0f172a\"/>\n")
           .append("  <rect x=\"24\" y=\"30\" width=\"866\" height=\"740\" rx=\"14\" fill=\"#111c33\" stroke=\"#1e293b\" stroke-width=\"1.5\"/>\n");
    }

    private static void appendGridAndScaleBar(StringBuilder svg, ViewportTransform transform) {
        double worldStep = chooseNiceGridStep(100.0 / transform.scale());
        double minWorldX = transform.toWorldX(MAP_LEFT - 15);
        double maxWorldX = transform.toWorldX(MAP_RIGHT + 15);
        double minWorldZ = transform.toWorldZ(MAP_TOP - 15);
        double maxWorldZ = transform.toWorldZ(MAP_BOTTOM + 15);

        svg.append("  <g id=\"coord-grid\" clip-path=\"url(#map-clip)\">\n");
        double startX = Math.floor(minWorldX / worldStep) * worldStep;
        for (double wx = startX; wx <= maxWorldX; wx += worldStep) {
            double sx = transform.toScreenX(wx);
            svg.append("    <line x1=\"").append(fmt(sx)).append("\" y1=\"").append(fmt(MAP_TOP - 18))
               .append("\" x2=\"").append(fmt(sx)).append("\" y2=\"").append(fmt(MAP_BOTTOM + 18))
               .append("\" stroke=\"#1e293b\" stroke-width=\"1\"/>\n")
               .append("    <text x=\"").append(fmt(sx + 3)).append("\" y=\"").append(fmt(MAP_TOP - 5))
               .append("\" fill=\"#475569\" font-size=\"10\">X ").append(Math.round(wx)).append("</text>\n");
        }
        double startZ = Math.floor(minWorldZ / worldStep) * worldStep;
        for (double wz = startZ; wz <= maxWorldZ; wz += worldStep) {
            double sy = transform.toScreenY(wz);
            svg.append("    <line x1=\"").append(fmt(MAP_LEFT - 18)).append("\" y1=\"").append(fmt(sy))
               .append("\" x2=\"").append(fmt(MAP_RIGHT + 18)).append("\" y2=\"").append(fmt(sy))
               .append("\" stroke=\"#1e293b\" stroke-width=\"1\"/>\n")
               .append("    <text x=\"").append(fmt(MAP_LEFT - 14)).append("\" y=\"").append(fmt(sy - 3))
               .append("\" fill=\"#475569\" font-size=\"10\">Z ").append(Math.round(wz)).append("</text>\n");
        }
        svg.append("  </g>\n");

        // 比例尺（地圖左下角）
        double scaleWorldBlocks = chooseNiceGridStep(90.0 / transform.scale());
        double barPx = Math.max(36.0, Math.min(180.0, scaleWorldBlocks * transform.scale()));
        double barX = 44.0;
        double barY = 748.0;
        svg.append("  <g id=\"scale-bar\">\n")
           .append("    <rect x=\"").append(fmt(barX - 8)).append("\" y=\"").append(fmt(barY - 20))
           .append("\" width=\"").append(fmt(barPx + 24)).append("\" height=\"28\" rx=\"6\" fill=\"#0f172a\" fill-opacity=\"0.8\" stroke=\"#334155\" stroke-width=\"1\"/>\n")
           .append("    <path d=\"M").append(fmt(barX)).append(' ').append(fmt(barY - 5))
           .append(" V").append(fmt(barY))
           .append(" H").append(fmt(barX + barPx))
           .append(" V").append(fmt(barY - 5))
           .append("\" fill=\"none\" stroke=\"#94a3b8\" stroke-width=\"2\" stroke-linecap=\"round\"/>\n")
           .append("    <text x=\"").append(fmt(barX + barPx * 0.5)).append("\" y=\"").append(fmt(barY - 8))
           .append("\" text-anchor=\"middle\" fill=\"#cbd5e1\" font-size=\"10\">").append(Math.round(scaleWorldBlocks)).append(" blocks</text>\n")
           .append("  </g>\n");
    }

    private static void appendRoutesLayer(StringBuilder svg, List<SegmentRenderData> segments) {
        svg.append("  <g id=\"routes-layer\" clip-path=\"url(#map-clip)\">\n");
        for (SegmentRenderData seg : segments) {
            if (seg.points().size() < 2) continue;
            String d = buildSvgPathData(seg.points());
            String color = seg.colorHex();
            // 柔和外發光底線
            svg.append("    <path class=\"route-glow\" data-line-id=\"").append(escapeXml(seg.line().getId()))
               .append("\" d=\"").append(d).append("\" fill=\"none\" stroke=\"").append(color)
               .append("\" stroke-opacity=\"0.22\" stroke-width=\"9\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/>\n");
            // 主路線
            svg.append("    <path class=\"route-segment\" data-line-id=\"").append(escapeXml(seg.line().getId()))
               .append("\" data-line-name=\"").append(escapeXml(stripColorCodes(seg.line().getDisplayName())))
               .append("\" d=\"").append(d).append("\" fill=\"none\" stroke=\"").append(color)
               .append("\" stroke-width=\"4\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/>\n");
        }
        svg.append("  </g>\n");
    }

    private static String buildSvgPathData(List<Point2D> points) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < points.size(); i++) {
            Point2D pt = points.get(i);
            sb.append(i == 0 ? 'M' : " L").append(fmt(pt.x())).append(' ').append(fmt(pt.y()));
        }
        return sb.toString();
    }

    private static void appendStationsLayer(
            StringBuilder svg,
            List<StationNode> nodes,
            Map<String, List<Line>> stationLinesMap,
            List<SegmentRenderData> segments,
            ViewportTransform transform
    ) {
        // 先計算所有車站螢幕座標，用於標籤避讓碰撞檢測
        List<Point2D> stationCoords = new ArrayList<>(nodes.size());
        for (StationNode node : nodes) {
            stationCoords.add(new Point2D(transform.toScreenX(node.x()), transform.toScreenY(node.z())));
        }
        List<LabelBox> placedLabels = new ArrayList<>(nodes.size());

        svg.append("  <g id=\"stations-layer\">\n");
        for (int idx = 0; idx < nodes.size(); idx++) {
            StationNode node = nodes.get(idx);
            Stop stop = node.stop();
            double sx = stationCoords.get(idx).x();
            double sy = stationCoords.get(idx).y();

            List<Line> stopLines = stationLinesMap.getOrDefault(stop.getId(), Collections.emptyList());
            boolean isTransfer = stopLines.size() > 1;
            boolean isPrivate = !stop.isPublicAccess();
            boolean isPaid = stop.getFareMode() != null && stop.getFareMode() != FareMode.FREE;

            String cleanName = stripColorCodes(stop.getDisplayName() != null ? stop.getDisplayName() : stop.getId());
            String coordsStr = String.format(Locale.ROOT, "%.0f, %.0f, %.0f", node.x(), node.y(), node.z());
            String ownerStr = stripColorCodes(stop.getOwnerName());
            String fareStr = formatFare(stop);
            String linesStr = joinLineNames(stopLines);
            String lineIdsStr = joinLineIds(stopLines);
            String primaryColor = stopLines.isEmpty() ? "#38bdf8" : toHexColor(stopLines.get(0).getColor());
            String ariaLabel = cleanName + (linesStr.isEmpty() ? "" : "，所屬路線：" + linesStr) + "，票價：" + fareStr;

            svg.append("    <g class=\"station\" tabindex=\"0\" role=\"button\" aria-label=\"").append(escapeXml(ariaLabel))
               .append("\" style=\"cursor:pointer\" data-id=\"").append(escapeXml(stop.getId()))
               .append("\" data-name=\"").append(escapeXml(cleanName))
               .append("\" data-world=\"").append(escapeXml(node.world()))
               .append("\" data-coords=\"").append(escapeXml(coordsStr))
               .append("\" data-owner=\"").append(escapeXml(ownerStr))
               .append("\" data-public=\"").append(stop.isPublicAccess())
               .append("\" data-fare=\"").append(escapeXml(fareStr))
               .append("\" data-lines=\"").append(escapeXml(linesStr))
               .append("\" data-line-ids=\"").append(escapeXml(lineIdsStr))
               .append("\" data-transfer=\"").append(isTransfer)
               .append("\" data-x=\"").append(fmt(sx))
               .append("\" data-y=\"").append(fmt(sy))
               .append("\">\n");

            if (isTransfer) {
                svg.append("      <circle class=\"station-ring\" cx=\"").append(fmt(sx)).append("\" cy=\"").append(fmt(sy))
                   .append("\" r=\"9\" fill=\"#0f172a\" stroke=\"#ffffff\" stroke-width=\"2.5\"/>\n")
                   .append("      <circle cx=\"").append(fmt(sx)).append("\" cy=\"").append(fmt(sy))
                   .append("\" r=\"4.2\" fill=\"#ffffff\"/>\n");
            } else {
                svg.append("      <circle class=\"station-ring\" cx=\"").append(fmt(sx)).append("\" cy=\"").append(fmt(sy))
                   .append("\" r=\"5.5\" fill=\"#f8fafc\" stroke=\"").append(primaryColor).append("\" stroke-width=\"2.5\"/>\n");
            }

            if (isPrivate) {
                double bx = sx + (isTransfer ? 9.0 : 7.0);
                double by = sy - (isTransfer ? 8.0 : 6.0);
                svg.append("      <circle cx=\"").append(fmt(bx)).append("\" cy=\"").append(fmt(by))
                   .append("\" r=\"5\" fill=\"#f59e0b\" stroke=\"#0f172a\" stroke-width=\"1.5\"/>\n")
                   .append("      <text x=\"").append(fmt(bx)).append("\" y=\"").append(fmt(by + 2.5))
                   .append("\" text-anchor=\"middle\" fill=\"#0f172a\" font-size=\"7\" font-weight=\"700\">P</text>\n");
            }

            if (isPaid) {
                double bx = sx + (isTransfer ? 9.0 : 7.0);
                double by = sy + (isTransfer ? 8.0 : 6.0);
                svg.append("      <circle cx=\"").append(fmt(bx)).append("\" cy=\"").append(fmt(by))
                   .append("\" r=\"5\" fill=\"#10b981\" stroke=\"#0f172a\" stroke-width=\"1.5\"/>\n")
                   .append("      <text x=\"").append(fmt(bx)).append("\" y=\"").append(fmt(by + 2.5))
                   .append("\" text-anchor=\"middle\" fill=\"#0f172a\" font-size=\"7\" font-weight=\"700\">$</text>\n");
            }

            LabelPlacement placement = chooseBestLabelPlacement(
                    sx, sy, isTransfer, cleanName, idx, stationCoords, placedLabels, segments
            );
            placedLabels.add(placement.box());

            if (placement.needsLeader()) {
                double cx = (placement.box().x1() + placement.box().x2()) * 0.5;
                double cy = (placement.box().y1() + placement.box().y2()) * 0.5;
                svg.append("      <line class=\"station-leader\" x1=\"").append(fmt(sx)).append("\" y1=\"").append(fmt(sy))
                   .append("\" x2=\"").append(fmt(cx)).append("\" y2=\"").append(fmt(cy))
                   .append("\" stroke=\"#64748b\" stroke-width=\"1\" stroke-dasharray=\"2 2\" opacity=\"0.75\"/>\n");
            }

            svg.append("      <rect class=\"station-label-bg\" x=\"").append(fmt(placement.box().x1()))
               .append("\" y=\"").append(fmt(placement.box().y1()))
               .append("\" width=\"").append(fmt(placement.box().width()))
               .append("\" height=\"").append(fmt(placement.box().height()))
               .append("\" rx=\"3.5\" fill=\"#0f172a\" fill-opacity=\"0.75\"/>\n")
               .append("      <text class=\"station-label\" x=\"").append(fmt(placement.textX())).append("\" y=\"").append(fmt(placement.textY()))
               .append("\" text-anchor=\"").append(placement.anchor()).append("\" fill=\"#f1f5f9\" font-size=\"12\" font-weight=\"600\"")
               .append(" style=\"paint-order: stroke; stroke: #0f172a; stroke-width: 4px; stroke-linejoin: round;\">")
               .append(escapeXml(cleanName))
               .append("</text>\n")
               .append("    </g>\n");
        }
        svg.append("  </g>\n");
    }

    private static LabelPlacement chooseBestLabelPlacement(
            double sx,
            double sy,
            boolean isTransfer,
            String cleanName,
            int selfIndex,
            List<Point2D> stationCoords,
            List<LabelBox> placedLabels,
            List<SegmentRenderData> segments
    ) {
        double textW = estimateLabelWidth(cleanName);
        double boxH = 16.0;
        double padX = 4.0;
        double baseR = isTransfer ? 14.0 : 11.0;

        // 候選方位：(dxOffset, dyBaseline, textAnchor, basePenalty, needsLeader)
        double[][] candidates = new double[][]{
                {0, -(baseR + 5), 0, 0.0, 0},
                {0, baseR + 13, 0, 2.0, 0},
                {baseR + 4, -6, 1, 5.0, 0},
                {baseR + 4, 12, 1, 6.0, 0},
                {-(baseR + 4), -6, -1, 7.0, 0},
                {-(baseR + 4), 12, -1, 8.0, 0},
                {baseR + 5, 4, 1, 10.0, 0},
                {-(baseR + 5), 4, -1, 11.0, 0},
                // 外圈備選位置（密集車站時自動推開並加導引線）
                {0, -(baseR + 25), 0, 24.0, 1},
                {0, baseR + 33, 0, 25.0, 1},
                {baseR + 20, -20, 1, 28.0, 1},
                {baseR + 20, 26, 1, 29.0, 1},
                {-(baseR + 20), -20, -1, 30.0, 1},
                {-(baseR + 20), 26, -1, 31.0, 1}
        };

        LabelPlacement best = null;
        double bestScore = Double.POSITIVE_INFINITY;

        for (double[] c : candidates) {
            double tx = sx + c[0];
            double ty = sy + c[1];
            int anchorCode = (int) c[2];
            String anchor = anchorCode == 0 ? "middle" : (anchorCode > 0 ? "start" : "end");

            double bx1;
            if (anchorCode == 0) {
                bx1 = tx - textW * 0.5 - padX;
            } else if (anchorCode > 0) {
                bx1 = tx - padX;
            } else {
                bx1 = tx - textW - padX;
            }
            double bx2 = bx1 + textW + padX * 2.0;
            double by1 = ty - 12.5;
            double by2 = by1 + boxH;
            LabelBox box = new LabelBox(bx1, by1, bx2, by2);

            double score = c[3];

            // 1. 檢查是否超出地圖繪製區
            if (bx1 < MAP_LEFT - 12) score += (MAP_LEFT - 12 - bx1) * 60.0;
            if (bx2 > MAP_RIGHT + 12) score += (bx2 - (MAP_RIGHT + 12)) * 60.0;
            if (by1 < MAP_TOP - 14) score += (MAP_TOP - 14 - by1) * 60.0;
            if (by2 > MAP_BOTTOM + 14) score += (by2 - (MAP_BOTTOM + 14)) * 60.0;

            // 2. 檢查與已放置標籤矩形的重疊面積
            for (LabelBox other : placedLabels) {
                double area = box.overlapArea(other);
                if (area > 0) {
                    score += 500.0 + area * 12.0;
                }
            }

            // 3. 檢查與其他車站圓圈的碰撞
            for (int j = 0; j < stationCoords.size(); j++) {
                if (j == selfIndex) continue;
                Point2D sc = stationCoords.get(j);
                LabelBox nodeBox = new LabelBox(sc.x() - 12.0, sc.y() - 12.0, sc.x() + 12.0, sc.y() + 12.0);
                double area = box.overlapArea(nodeBox);
                if (area > 0) {
                    score += 200.0 + area * 8.0;
                }
            }

            // 4. 檢查與路線線段碰撞
            if (segments != null) {
                for (SegmentRenderData seg : segments) {
                    List<Point2D> pts = seg.points();
                    for (int k = 0; k < pts.size() - 1; k++) {
                        if (segmentIntersectsBox(pts.get(k), pts.get(k + 1), box)) {
                            score += 90.0;
                            break;
                        }
                    }
                }
            }

            if (score < bestScore) {
                bestScore = score;
                best = new LabelPlacement(tx, ty, anchor, box, c[4] > 0.5);
            }
        }

        if (best != null) {
            return best;
        }
        double fallbackY = sy < MAP_TOP + 22.0 ? sy + 21.0 : sy - 14.0;
        LabelBox fbBox = new LabelBox(sx - textW * 0.5 - padX, fallbackY - 12.5, sx + textW * 0.5 + padX, fallbackY + 3.5);
        return new LabelPlacement(sx, fallbackY, "middle", fbBox, false);
    }

    private static double estimateLabelWidth(String text) {
        if (text == null || text.isEmpty()) return 20.0;
        double w = 0.0;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            w += (ch > 0x7F) ? 12.2 : 6.8;
        }
        return Math.max(20.0, w);
    }

    private static boolean segmentIntersectsBox(Point2D a, Point2D b, LabelBox box) {
        double minX = Math.min(a.x(), b.x());
        double maxX = Math.max(a.x(), b.x());
        double minY = Math.min(a.y(), b.y());
        double maxY = Math.max(a.y(), b.y());
        if (maxX < box.x1() || minX > box.x2() || maxY < box.y1() || minY > box.y2()) {
            return false;
        }
        // 取線段上的幾個採樣點檢查是否落入矩形內
        for (int s = 0; s <= 4; s++) {
            double t = s * 0.25;
            double px = a.x() + (b.x() - a.x()) * t;
            double py = a.y() + (b.y() - a.y()) * t;
            if (px >= box.x1() && px <= box.x2() && py >= box.y1() && py <= box.y2()) {
                return true;
            }
        }
        return false;
    }

    private static String joinLineIds(List<Line> stopLines) {
        if (stopLines == null || stopLines.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < stopLines.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(stopLines.get(i).getId());
        }
        return sb.toString();
    }

    private static void appendLegendPanel(
            StringBuilder svg,
            String title,
            List<Line> lines,
            int stationCount,
            String generatedAt
    ) {
        double innerX = LEGEND_X + 18.0;
        svg.append("  <g id=\"legend-panel\">\n")
           .append("    <rect x=\"").append(fmt(LEGEND_X)).append("\" y=\"").append(fmt(LEGEND_Y))
           .append("\" width=\"").append(fmt(LEGEND_WIDTH)).append("\" height=\"").append(fmt(LEGEND_HEIGHT))
           .append("\" rx=\"14\" fill=\"#1e293b\" stroke=\"#334155\" stroke-width=\"1.5\"/>\n")
           .append("    <text x=\"").append(fmt(innerX)).append("\" y=\"64\" fill=\"#f8fafc\" font-size=\"18\" font-weight=\"700\">")
           .append(escapeXml(title)).append("</text>\n")
           .append("    <text x=\"").append(fmt(innerX)).append("\" y=\"86\" fill=\"#94a3b8\" font-size=\"12\">")
           .append("路線 ").append(lines.size()).append(" 條 ・ 車站 ").append(stationCount).append(" 座</text>\n")
           .append("    <line x1=\"").append(fmt(innerX)).append("\" y1=\"100\" x2=\"").append(fmt(LEGEND_X + LEGEND_WIDTH - 18))
           .append("\" y2=\"100\" stroke=\"#334155\" stroke-width=\"1\"/>\n")
           .append("    <text x=\"").append(fmt(innerX)).append("\" y=\"122\" fill=\"#cbd5e1\" font-size=\"12\" font-weight=\"600\">路線圖例</text>\n");

        double itemY = 144.0;
        double maxListBottom = 590.0;
        int renderedCount = 0;
        for (Line line : lines) {
            if (line == null) continue;
            if (itemY > maxListBottom) {
                int remaining = lines.size() - renderedCount;
                svg.append("    <text x=\"").append(fmt(innerX)).append("\" y=\"").append(fmt(itemY))
                   .append("\" fill=\"#64748b\" font-size=\"11\">… 另有 ").append(remaining).append(" 條路線</text>\n");
                break;
            }
            String colorHex = toHexColor(line.getColor());
            String lineName = stripColorCodes(line.getDisplayName() != null ? line.getDisplayName() : line.getId());
            int stopCount = line.getStopIds() != null ? line.getStopIds().size() : 0;
            String suffix = stopCount + " 站" + (line.isCircular() ? " (環狀)" : "");

            svg.append("    <rect x=\"").append(fmt(innerX)).append("\" y=\"").append(fmt(itemY - 8))
               .append("\" width=\"20\" height=\"6\" rx=\"3\" fill=\"").append(colorHex).append("\"/>\n")
               .append("    <text x=\"").append(fmt(innerX + 28)).append("\" y=\"").append(fmt(itemY - 1))
               .append("\" fill=\"#e2e8f0\" font-size=\"12\" font-weight=\"500\">").append(escapeXml(truncate(lineName, 16))).append("</text>\n")
               .append("    <text x=\"").append(fmt(LEGEND_X + LEGEND_WIDTH - 18)).append("\" y=\"").append(fmt(itemY - 1))
               .append("\" text-anchor=\"end\" fill=\"#94a3b8\" font-size=\"11\">").append(escapeXml(suffix)).append("</text>\n");
            itemY += 26.0;
            renderedCount++;
        }

        if (lines.isEmpty()) {
            svg.append("    <text x=\"").append(fmt(innerX)).append("\" y=\"148\" fill=\"#64748b\" font-size=\"12\">尚未設定任何路線</text>\n");
        }

        // 圖示說明與生成時間
        svg.append("    <line x1=\"").append(fmt(innerX)).append("\" y1=\"612\" x2=\"").append(fmt(LEGEND_X + LEGEND_WIDTH - 18))
           .append("\" y2=\"612\" stroke=\"#334155\" stroke-width=\"1\"/>\n")
           .append("    <text x=\"").append(fmt(innerX)).append("\" y=\"634\" fill=\"#cbd5e1\" font-size=\"12\" font-weight=\"600\">圖示說明</text>\n")
           .append("    <circle cx=\"").append(fmt(innerX + 8)).append("\" cy=\"655\" r=\"7\" fill=\"#0f172a\" stroke=\"#ffffff\" stroke-width=\"2\"/>\n")
           .append("    <circle cx=\"").append(fmt(innerX + 8)).append("\" cy=\"655\" r=\"3\" fill=\"#ffffff\"/>\n")
           .append("    <text x=\"").append(fmt(innerX + 24)).append("\" y=\"659\" fill=\"#cbd5e1\" font-size=\"11\">轉乘站（多條路線交會）</text>\n")
           .append("    <circle cx=\"").append(fmt(innerX + 8)).append("\" cy=\"679\" r=\"4.5\" fill=\"#f8fafc\" stroke=\"#38bdf8\" stroke-width=\"2\"/>\n")
           .append("    <text x=\"").append(fmt(innerX + 24)).append("\" y=\"683\" fill=\"#cbd5e1\" font-size=\"11\">一般車站</text>\n")
           .append("    <circle cx=\"").append(fmt(innerX + 8)).append("\" cy=\"703\" r=\"5\" fill=\"#f59e0b\"/>\n")
           .append("    <text x=\"").append(fmt(innerX + 8)).append("\" y=\"705.5\" text-anchor=\"middle\" fill=\"#0f172a\" font-size=\"7\" font-weight=\"700\">P</text>\n")
           .append("    <text x=\"").append(fmt(innerX + 24)).append("\" y=\"707\" fill=\"#cbd5e1\" font-size=\"11\">私人車站</text>\n")
           .append("    <circle cx=\"").append(fmt(innerX + 108)).append("\" cy=\"703\" r=\"5\" fill=\"#10b981\"/>\n")
           .append("    <text x=\"").append(fmt(innerX + 108)).append("\" y=\"705.5\" text-anchor=\"middle\" fill=\"#0f172a\" font-size=\"7\" font-weight=\"700\">$</text>\n")
           .append("    <text x=\"").append(fmt(innerX + 124)).append("\" y=\"707\" fill=\"#cbd5e1\" font-size=\"11\">收費車站</text>\n")
           .append("    <text x=\"").append(fmt(innerX)).append("\" y=\"746\" fill=\"#64748b\" font-size=\"10\">更新時間：")
           .append(escapeXml(generatedAt)).append("</text>\n")
           .append("  </g>\n");
    }

    static String toHexColor(String rawColor) {
        int[] rgba = ColorUtil.parseRgba(rawColor);
        return String.format(Locale.ROOT, "#%02x%02x%02x", rgba[0], rgba[1], rgba[2]);
    }

    static String stripColorCodes(String input) {
        if (input == null) return "";
        String cleaned = LEGACY_HEX_PATTERN.matcher(input).replaceAll("");
        cleaned = HASH_HEX_PATTERN.matcher(cleaned).replaceAll("");
        cleaned = LEGACY_CODE_PATTERN.matcher(cleaned).replaceAll("");
        return cleaned.trim();
    }

    static String formatFare(Stop stop) {
        if (stop == null || stop.getFareMode() == null) return "免費";
        return switch (stop.getFareMode()) {
            case FREE -> "免費";
            case FLAT -> String.format(Locale.ROOT, "固定票價 $%.2f", stop.getFlatFare());
            case PER_BLOCK -> String.format(Locale.ROOT, "按距離計費 $%.2f/格", stop.getFarePerBlock());
        };
    }

    private static String joinLineNames(List<Line> stopLines) {
        if (stopLines == null || stopLines.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < stopLines.size(); i++) {
            Line line = stopLines.get(i);
            if (i > 0) sb.append(", ");
            String name = line.getDisplayName() != null ? line.getDisplayName() : line.getId();
            sb.append(stripColorCodes(name));
        }
        return sb.toString();
    }

    static String escapeXml(String text) {
        if (text == null || text.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(text.length() + 8);
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            switch (ch) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> {
                    // 過濾不合法的 XML 控制字元
                    if (ch >= 0x20 || ch == '\t' || ch == '\n' || ch == '\r') {
                        sb.append(ch);
                    }
                }
            }
        }
        return sb.toString();
    }

    private static String truncate(String text, int maxChars) {
        if (text == null || text.length() <= maxChars) return text != null ? text : "";
        return text.substring(0, Math.max(1, maxChars - 1)) + "…";
    }

    private static double chooseNiceGridStep(double approxWorldUnits) {
        if (approxWorldUnits <= 0 || !Double.isFinite(approxWorldUnits)) return 50.0;
        double exp = Math.pow(10.0, Math.floor(Math.log10(approxWorldUnits)));
        double frac = approxWorldUnits / exp;
        double nice;
        if (frac < 1.5) nice = 1.0;
        else if (frac < 3.5) nice = 2.0;
        else if (frac < 7.5) nice = 5.0;
        else nice = 10.0;
        return nice * exp;
    }

    private static String fmt(double val) {
        return String.format(Locale.ROOT, "%.2f", val);
    }

    private record Bounds(double minX, double maxX, double minZ, double maxZ) {}

    private record Point2D(double x, double y) {}

    private record LabelBox(double x1, double y1, double x2, double y2) {
        double width() { return x2 - x1; }
        double height() { return y2 - y1; }
        double overlapArea(LabelBox other) {
            double ox = Math.max(0.0, Math.min(x2, other.x2) - Math.max(x1, other.x1));
            double oy = Math.max(0.0, Math.min(y2, other.y2) - Math.max(y1, other.y1));
            return ox * oy;
        }
    }

    private record LabelPlacement(double textX, double textY, String anchor, LabelBox box, boolean needsLeader) {}

    private record RawSegment(Line line, StationNode from, StationNode to, String corridorKey, int indexInCorridor) {}

    private record SegmentRenderData(Line line, String colorHex, List<Point2D> points) {}

    private record ViewportTransform(double minX, double minZ, double scale, double offsetX, double offsetY) {
        static ViewportTransform fit(Bounds b) {
            double spanX = Math.max(1e-6, b.maxX() - b.minX());
            double spanZ = Math.max(1e-6, b.maxZ() - b.minZ());
            double scale = Math.min(MAP_WIDTH / spanX, MAP_HEIGHT / spanZ);
            double drawnW = spanX * scale;
            double drawnH = spanZ * scale;
            double offsetX = MAP_LEFT + (MAP_WIDTH - drawnW) * 0.5;
            double offsetY = MAP_TOP + (MAP_HEIGHT - drawnH) * 0.5;
            return new ViewportTransform(b.minX(), b.minZ(), scale, offsetX, offsetY);
        }

        double toScreenX(double worldX) {
            return offsetX + (worldX - minX) * scale;
        }

        double toScreenY(double worldZ) {
            return offsetY + (worldZ - minZ) * scale;
        }

        double toWorldX(double screenX) {
            return minX + (screenX - offsetX) / scale;
        }

        double toWorldZ(double screenY) {
            return minZ + (screenY - offsetY) / scale;
        }
    }
}
