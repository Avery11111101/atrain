package com.avery.atrain.web;

import com.avery.atrain.AtrainPlugin;
import com.avery.atrain.model.FareMode;
import com.avery.atrain.model.Line;
import com.avery.atrain.model.RoutePoint;
import com.avery.atrain.model.Stop;
import com.avery.atrain.model.TravelDirection;
import com.avery.atrain.web.SvgMapGenerator.StationNode;
import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 內嵌輕量級 Web 路網圖伺服器（基於 JDK HttpServer 與虛擬執行緒）。
 * 提供互動式路網圖頁面、SVG 輸出及站點/版本查詢 API，並透過不可變快照與版本號快取確保併發安全。
 */
public class WebMapServer {

    private static final String DEFAULT_TITLE = "ATrain 鐵路路網圖";
    private static final int MAX_CONCURRENT_REQUESTS = 16;
    private static final int MAX_REQUEST_DRAIN_BYTES = 8192;

    private final AtrainPlugin plugin;
    private final SvgMapGenerator svgGenerator;
    private final StationSignboardGenerator signboardGenerator;
    private final AtomicLong version = new AtomicLong(1L);
    private final Object lifecycleLock = new Object();
    private final Object cacheLock = new Object();
    private final Semaphore requestSemaphore = new Semaphore(MAX_CONCURRENT_REQUESTS);

    private volatile HttpServer server;
    private volatile ExecutorService executor;
    private volatile boolean running;
    private volatile String boundHost = "";
    private volatile int boundPort = -1;
    private volatile String mapTitle = DEFAULT_TITLE;
    private volatile MapSnapshot cachedSnapshot;
    private volatile CachedBundle cachedBundle;

    public WebMapServer(AtrainPlugin plugin) {
        this.plugin = plugin;
        this.svgGenerator = new SvgMapGenerator(plugin);
        this.signboardGenerator = new StationSignboardGenerator(plugin);
    }

    /**
     * 啟動 Web 地圖伺服器；若埠號綁定失敗則記錄警告而不影響插件運行。
     */
    public void start(String host, int port, String title) {
        synchronized (lifecycleLock) {
            if (running) {
                stop();
            }
            if (port < 0 || port > 65535) {
                logWarning("Web 地圖伺服器啟動失敗：無效的埠號 " + port);
                return;
            }
            this.mapTitle = (title == null || title.isBlank()) ? DEFAULT_TITLE : title.trim();
            String bindHost = (host == null || host.isBlank()) ? "127.0.0.1" : host.trim();

            try {
                InetSocketAddress address = new InetSocketAddress(bindHost, port);
                HttpServer httpServer = HttpServer.create(address, 0);
                ExecutorService vExecutor = Executors.newVirtualThreadPerTaskExecutor();
                httpServer.setExecutor(vExecutor);

                httpServer.createContext("/", ex -> dispatch(ex, this::handleIndex));
                httpServer.createContext("/map.svg", ex -> dispatch(ex, this::handleMapSvg));
                httpServer.createContext("/sign/", ex -> dispatch(ex, this::handleSignEndpoint));
                httpServer.createContext("/api/stations", ex -> dispatch(ex, this::handleApiStations));
                httpServer.createContext("/api/version", ex -> dispatch(ex, this::handleApiVersion));

                httpServer.start();
                this.server = httpServer;
                this.executor = vExecutor;
                this.boundHost = bindHost;
                this.boundPort = httpServer.getAddress().getPort();
                this.running = true;
                this.cachedBundle = null;
                this.cachedSnapshot = null;

                // 若在主執行緒啟動，先預擷取一次安全快照
                if (plugin != null && Bukkit.getServer() != null && Bukkit.isPrimaryThread()) {
                    try {
                        MapSnapshot initial = captureSnapshot(version.get());
                        if (!initial.fallback()) {
                            this.cachedSnapshot = initial;
                        }
                    } catch (Throwable ignored) {}
                }
                if ("127.0.0.1".equals(bindHost) || "localhost".equalsIgnoreCase(bindHost)) {
                    logInfo("Web 路網圖伺服器已啟動於 http://" + bindHost + ":" + this.boundPort + "/ （僅限本機；若需從其他電腦或容器連線請將 config.yml 的 web-map.host 設為 0.0.0.0）");
                } else {
                    logInfo("Web 路網圖伺服器已啟動於 http://" + bindHost + ":" + this.boundPort + "/");
                }
            } catch (IOException | IllegalArgumentException e) {
                this.running = false;
                this.boundHost = "";
                this.boundPort = -1;
                this.server = null;
                this.executor = null;
                logWarning("Web 地圖伺服器無法綁定 " + bindHost + ":" + port + " (" + e.getMessage() + ")，已自動略過。");
            }
        }
    }

    /**
     * 停止 Web 地圖伺服器並釋放執行緒資源。
     */
    public void stop() {
        synchronized (lifecycleLock) {
            running = false;
            boundHost = "";
            boundPort = -1;
            if (server != null) {
                try {
                    server.stop(0);
                } catch (Throwable ignored) {}
                server = null;
            }
            if (executor != null) {
                try {
                    executor.shutdownNow();
                } catch (Throwable ignored) {}
                executor = null;
            }
        }
    }

    public boolean isRunning() {
        return running;
    }

    public int getPort() {
        return running ? boundPort : -1;
    }

    public boolean isRunningOn(String host, int port) {
        if (!running) return false;
        String targetHost = (host == null || host.isBlank()) ? "127.0.0.1" : host.trim();
        return targetHost.equalsIgnoreCase(boundHost) && port == boundPort;
    }

    public void updateTitleAndInvalidate(String title) {
        this.mapTitle = (title == null || title.isBlank()) ? DEFAULT_TITLE : title.trim();
        invalidateCache();
    }

    /**
     * 遞增版本號並清除 SVG / JSON 快取；若於主執行緒呼叫則同步更新安全快照。
     */
    public void invalidateCache() {
        long nextVersion = version.incrementAndGet();
        cachedBundle = null;
        cachedSnapshot = null;
        if (plugin != null && Bukkit.getServer() != null && Bukkit.isPrimaryThread() && plugin.isEnabled()) {
            try {
                MapSnapshot snapshot = captureSnapshot(nextVersion);
                if (version.get() == nextVersion && !snapshot.fallback()) {
                    cachedSnapshot = snapshot;
                }
            } catch (Throwable ignored) {}
        }
    }

    @FunctionalInterface
    private interface ExchangeHandler {
        void handle(HttpExchange exchange) throws IOException;
    }

    private void dispatch(HttpExchange exchange, ExchangeHandler handler) throws IOException {
        boolean acquired = false;
        try {
            drainAndCloseRequestBody(exchange);
            try {
                acquired = requestSemaphore.tryAcquire(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (!acquired) {
                sendText(exchange, 503, "text/plain; charset=utf-8", "503 Service Unavailable");
                return;
            }
            handler.handle(exchange);
        } catch (Throwable t) {
            logWarning("處理 Web 地圖請求時發生錯誤 (" + requestPath(exchange) + "): " + t.getMessage());
            try {
                if (exchange != null && exchange.getResponseCode() == -1) {
                    sendText(exchange, 500, "text/plain; charset=utf-8", "500 Internal Server Error");
                }
            } catch (Throwable ignored) {}
        } finally {
            if (acquired) {
                requestSemaphore.release();
            }
        }
    }

    private static void drainAndCloseRequestBody(HttpExchange exchange) {
        if (exchange == null) {
            return;
        }
        try (InputStream is = exchange.getRequestBody()) {
            if (is != null) {
                byte[] buf = new byte[1024];
                int total = 0;
                int read;
                while (total < MAX_REQUEST_DRAIN_BYTES && (read = is.read(buf)) != -1) {
                    total += read;
                }
            }
        } catch (IOException ignored) {}
    }

    private static String requestPath(HttpExchange exchange) {
        return exchange.getRequestURI() != null ? exchange.getRequestURI().getPath() : null;
    }

    private void handleIndex(HttpExchange exchange) throws IOException {
        String path = requestPath(exchange);
        if (!"/".equals(path) && !"/index.html".equals(path)) {
            sendText(exchange, 404, "text/plain; charset=utf-8", "404 Not Found");
            return;
        }
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "text/plain; charset=utf-8", "405 Method Not Allowed");
            return;
        }
        CachedBundle bundle = getOrBuildBundle();
        String html = buildIndexHtml(bundle, mapTitle);
        sendText(exchange, 200, "text/html; charset=utf-8", html);
    }

    private void handleMapSvg(HttpExchange exchange) throws IOException {
        if (!"/map.svg".equals(requestPath(exchange))) {
            sendText(exchange, 404, "text/plain; charset=utf-8", "404 Not Found");
            return;
        }
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "text/plain; charset=utf-8", "405 Method Not Allowed");
            return;
        }
        CachedBundle bundle = getOrBuildBundle();
        sendText(exchange, 200, "image/svg+xml; charset=utf-8", bundle.svg());
    }

    private void handleSignEndpoint(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "text/plain; charset=utf-8", "405 Method Not Allowed");
            return;
        }
        String path = requestPath(exchange);
        if (path == null || !path.startsWith("/sign/")) {
            sendText(exchange, 404, "text/plain; charset=utf-8", "404 Not Found");
            return;
        }
        String filePart = path.substring("/sign/".length());
        boolean isSvg = filePart.endsWith(".svg");
        boolean isPng = filePart.endsWith(".png");
        if ((!isSvg && !isPng) || filePart.length() <= 4) {
            sendText(exchange, 404, "text/plain; charset=utf-8", "404 Not Found");
            return;
        }
        String rawStopId = filePart.substring(0, filePart.length() - 4);
        String stopId = URLDecoder.decode(rawStopId, StandardCharsets.UTF_8);
        Map<String, String> query = parseQueryParams(exchange.getRequestURI() != null ? exchange.getRequestURI().getRawQuery() : null);

        MapSnapshot snapshot = obtainCurrentSnapshot();
        Map<String, Stop> stopMap = new HashMap<>();
        for (StationNode node : snapshot.nodes()) {
            stopMap.put(node.stop().getId(), node.stop());
        }
        Stop stop = stopMap.get(stopId);
        if (stop == null) {
            sendText(exchange, 404, "text/plain; charset=utf-8", "404 Station Not Found");
            return;
        }

        com.avery.atrain.sign.SignDirectionMode mode = com.avery.atrain.sign.SignDirectionMode.fromString(query.get("dir"));
        if (mode == com.avery.atrain.sign.SignDirectionMode.AUTO) {
            mode = com.avery.atrain.sign.SignDirectionMode.FORWARD;
        }
        Line targetLine = resolveSignboardLine(stop, snapshot.lines(), mode, query.get("line"));
        StationSignboardGenerator.SignboardData data = signboardGenerator.resolveDataOffline(
                stop,
                targetLine,
                stopMap,
                mode,
                query.get("platform"),
                query.get("subtitle")
        );

        if (isSvg) {
            String svg = signboardGenerator.generateSvg(data);
            sendText(exchange, 200, "image/svg+xml; charset=utf-8", svg);
        } else {
            byte[] png = signboardGenerator.generatePng(data);
            sendBytes(exchange, 200, "image/png", png);
        }
    }

    private MapSnapshot obtainCurrentSnapshot() {
        long currentVersion = version.get();
        MapSnapshot snapshot = cachedSnapshot;
        if (snapshot == null || snapshot.fallback() || snapshot.version() != currentVersion) {
            snapshot = obtainSnapshotSafely(currentVersion);
            if (!snapshot.fallback() && version.get() == snapshot.version()) {
                cachedSnapshot = snapshot;
            }
        }
        return snapshot;
    }

    private static Line resolveSignboardLine(
            Stop stop,
            List<Line> lines,
            com.avery.atrain.sign.SignDirectionMode mode,
            String explicitLineId
    ) {
        if (lines == null || lines.isEmpty()) {
            return null;
        }
        if (explicitLineId != null && !explicitLineId.isBlank()) {
            for (Line l : lines) {
                if (explicitLineId.equals(l.getId())) {
                    return l;
                }
            }
        }
        String preferredId = (mode == com.avery.atrain.sign.SignDirectionMode.RETURN && stop.getReturnLineId() != null)
                ? stop.getReturnLineId()
                : stop.getDisplayLineId();
        if (preferredId != null) {
            for (Line l : lines) {
                if (preferredId.equals(l.getId()) && l.getStopIds() != null && l.getStopIds().contains(stop.getId())) {
                    return l;
                }
            }
        }
        for (Line l : lines) {
            if (l.getStopIds() != null && l.getStopIds().contains(stop.getId())) {
                return l;
            }
        }
        return null;
    }

    private static Map<String, String> parseQueryParams(String rawQuery) {
        Map<String, String> params = new HashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return params;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String key = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                String val = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                params.put(key, val);
            }
        }
        return params;
    }

    private void handleApiStations(HttpExchange exchange) throws IOException {
        if (!"/api/stations".equals(requestPath(exchange))) {
            sendText(exchange, 404, "text/plain; charset=utf-8", "404 Not Found");
            return;
        }
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "text/plain; charset=utf-8", "405 Method Not Allowed");
            return;
        }
        CachedBundle bundle = getOrBuildBundle();
        sendText(exchange, 200, "application/json; charset=utf-8", bundle.stationsJson());
    }

    private void handleApiVersion(HttpExchange exchange) throws IOException {
        if (!"/api/version".equals(requestPath(exchange))) {
            sendText(exchange, 404, "text/plain; charset=utf-8", "404 Not Found");
            return;
        }
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "text/plain; charset=utf-8", "405 Method Not Allowed");
            return;
        }
        sendText(exchange, 200, "application/json; charset=utf-8", "{\"version\":" + version.get() + "}");
    }

    private static void sendText(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        sendBytes(exchange, status, contentType, body.getBytes(StandardCharsets.UTF_8));
    }

    private static void sendBytes(HttpExchange exchange, int status, String contentType, byte[] bytes) throws IOException {
        Headers headers = exchange.getResponseHeaders();
        headers.set("Content-Type", contentType);
        headers.set("Cache-Control", "no-cache, no-store, must-revalidate");
        headers.set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private CachedBundle getOrBuildBundle() {
        CachedBundle existing = cachedBundle;
        long currentVersion = version.get();
        if (existing != null && existing.version() == currentVersion) {
            return existing;
        }

        synchronized (cacheLock) {
            existing = cachedBundle;
            currentVersion = version.get();
            if (existing != null && existing.version() == currentVersion) {
                return existing;
            }

            MapSnapshot snapshot = cachedSnapshot;
            if (snapshot == null || snapshot.fallback() || snapshot.version() != currentVersion) {
                snapshot = obtainSnapshotSafely(currentVersion);
                if (!snapshot.fallback() && version.get() == snapshot.version()) {
                    cachedSnapshot = snapshot;
                }
            }

            String title = mapTitle;
            String svg = svgGenerator.generateSvgFromNodes(
                    snapshot.nodes(),
                    snapshot.lines(),
                    snapshot::getRoute,
                    title
            );
            String json = buildStationsJson(snapshot, title);
            CachedBundle built = new CachedBundle(snapshot.version(), svg, json);
            if (!snapshot.fallback() && version.get() == snapshot.version()) {
                cachedBundle = built;
            }
            return built;
        }
    }

    private MapSnapshot obtainSnapshotSafely(long targetVersion) {
        if (plugin == null) {
            return MapSnapshot.empty(targetVersion);
        }
        if (Bukkit.getServer() == null || Bukkit.isPrimaryThread()) {
            return captureSnapshot(targetVersion);
        }
        if (!plugin.isEnabled()) {
            return MapSnapshot.fallbackEmpty(targetVersion);
        }
        try {
            return Bukkit.getScheduler()
                    .callSyncMethod(plugin, () -> captureSnapshot(version.get()))
                    .get(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logWarning("擷取地圖快照時被中斷：" + e.getMessage());
            return MapSnapshot.fallbackEmpty(targetVersion);
        } catch (Exception e) {
            logWarning("擷取地圖快照時發生異常：" + e.getMessage());
            return MapSnapshot.fallbackEmpty(targetVersion);
        }
    }

    /**
     * 於安全執行緒中擷取不可變快照，避免 HTTP 執行緒直接存取 DataStore 或方塊資料。
     */
    private MapSnapshot captureSnapshot(long snapshotVersion) {
        if (plugin == null) {
            return MapSnapshot.empty(snapshotVersion);
        }
        boolean includePrivateStations = plugin.getConfigManager() != null
                && plugin.getConfigManager().isWebMapIncludePrivateStations();
        Collection<Stop> stops = plugin.getStopManager() != null
                ? plugin.getStopManager().getAllStops()
                : Collections.emptyList();
        Collection<Line> allLines = plugin.getLineManager() != null
                ? plugin.getLineManager().getAllLines()
                : Collections.emptyList();
        SvgMapGenerator.RouteLookup routeLookup = plugin.getRouteManager() != null
                ? plugin.getRouteManager()::getRoute
                : null;
        return buildSnapshot(stops, allLines, routeLookup, snapshotVersion, includePrivateStations);
    }

    static MapSnapshot buildSnapshot(
            Collection<Stop> stops,
            Collection<Line> allLines,
            SvgMapGenerator.RouteLookup routeLookup,
            long snapshotVersion,
            boolean includePrivateStations
    ) {
        List<StationNode> nodes = new ArrayList<>();
        Set<String> visibleStopIds = new LinkedHashSet<>();
        if (stops != null) {
            for (Stop src : stops) {
                if (src == null || src.getId() == null) continue;
                if (!includePrivateStations && !src.isPublicAccess()) continue;
                StationCoord coord = resolveCoord(src);
                if (coord == null) continue;
                Stop copy = copyStop(src);
                nodes.add(new StationNode(copy, coord.world(), coord.x(), coord.y(), coord.z()));
                visibleStopIds.add(copy.getId());
            }
        }

        List<Line> lines = new ArrayList<>();
        Map<String, List<RoutePoint>> routes = new HashMap<>();
        if (allLines != null) {
            for (Line srcLine : allLines) {
                if (srcLine == null || srcLine.getId() == null) continue;
                Line copyLine = copyLine(srcLine);
                lines.add(copyLine);

                if (routeLookup != null) {
                    int segCount = copyLine.getSegmentCount();
                    for (int i = 0; i < segCount; i++) {
                        String fromId = copyLine.getSegmentFromStopId(i, TravelDirection.FORWARD);
                        String toId = copyLine.getSegmentToStopId(i, TravelDirection.FORWARD);
                        if (fromId == null || toId == null) continue;
                        if (!visibleStopIds.contains(fromId) || !visibleStopIds.contains(toId)) continue;
                        String key = MapSnapshot.routeKey(fromId, toId);
                        if (!routes.containsKey(key)) {
                            List<RoutePoint> pts = routeLookup.getRoute(fromId, toId);
                            if (pts != null && !pts.isEmpty()) {
                                routes.put(key, List.copyOf(pts));
                            }
                        }
                    }
                }
            }
        }
        return new MapSnapshot(snapshotVersion, List.copyOf(nodes), List.copyOf(lines), Map.copyOf(routes), false);
    }

    void preloadSnapshotForTest(
            Collection<Stop> stops,
            Collection<Line> allLines,
            SvgMapGenerator.RouteLookup routeLookup,
            boolean includePrivateStations
    ) {
        long currentVersion = version.get();
        this.cachedSnapshot = buildSnapshot(stops, allLines, routeLookup, currentVersion, includePrivateStations);
        this.cachedBundle = null;
    }

    private static StationCoord resolveCoord(Stop stop) {
        if (stop == null) return null;
        String worldName = stop.getWorld();
        String fallbackWorld = (worldName != null && !worldName.isBlank()) ? worldName : "world";
        int[] firstGold = firstParsedGoldCoord(stop);
        if (Bukkit.getServer() != null) {
            try {
                World world = (worldName != null && !worldName.isBlank()) ? Bukkit.getWorld(worldName) : null;
                if (world != null && firstGold != null && !world.isChunkLoaded(firstGold[0] >> 4, firstGold[2] >> 4)) {
                    return new StationCoord(world.getName(), firstGold[0] + 0.5, firstGold[1] + 1.0, firstGold[2] + 0.5);
                }
                Location loc = stop.getPrimaryRailLocation();
                if (loc != null && loc.getWorld() != null) {
                    return new StationCoord(loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ());
                }
            } catch (Throwable ignored) {}
        }
        if (firstGold != null) {
            return new StationCoord(fallbackWorld, firstGold[0] + 0.5, firstGold[1] + 1.0, firstGold[2] + 0.5);
        }
        return null;
    }

    private static int[] firstParsedGoldCoord(Stop stop) {
        for (String key : stop.getGoldBlocks()) {
            int[] p = Stop.parseKey(key);
            if (p != null) return p;
        }
        for (String key : stop.getReturnGoldBlocks()) {
            int[] p = Stop.parseKey(key);
            if (p != null) return p;
        }
        return null;
    }

    private static Stop copyStop(Stop src) {
        Stop copy = new Stop(src.getId(), src.getDisplayName(), src.getWorld());
        copy.setEnglishName(src.getEnglishName());
        copy.setOwnerUuid(src.getOwnerUuid());
        copy.setOwnerName(src.getOwnerName());
        copy.setPublicAccess(src.isPublicAccess());
        copy.setFareMode(src.getFareMode());
        copy.setFlatFare(src.getFlatFare());
        copy.setFarePerBlock(src.getFarePerBlock());
        copy.setLineIds(new ArrayList<>(src.getLineIds()));
        copy.setDisplayLineId(src.getDisplayLineId());
        copy.setReturnLineId(src.getReturnLineId());
        copy.setInfoPrev(src.getInfoPrev());
        copy.setInfoNext(src.getInfoNext());
        copy.setGoldBlocks(src.getGoldBlocks());
        copy.setReturnGoldBlocks(src.getReturnGoldBlocks());
        return copy;
    }

    private static Line copyLine(Line src) {
        Line copy = new Line(src.getId(), src.getDisplayName());
        copy.setColor(src.getColor());
        copy.setMaxSpeed(src.getMaxSpeed());
        copy.setCircular(src.isCircular());
        copy.setStopIds(src.getStopIds() != null ? new ArrayList<>(src.getStopIds()) : new ArrayList<>());
        return copy;
    }

    private static String buildStationsJson(MapSnapshot snapshot, String title) {
        Map<String, List<Line>> stationLines = new HashMap<>();
        for (StationNode node : snapshot.nodes()) {
            stationLines.put(node.stop().getId(), new ArrayList<>());
        }
        for (Line line : snapshot.lines()) {
            if (line.getStopIds() == null) continue;
            Set<String> seen = new LinkedHashSet<>(line.getStopIds());
            for (String stopId : seen) {
                List<Line> list = stationLines.get(stopId);
                if (list != null) list.add(line);
            }
        }

        StringBuilder sb = new StringBuilder(4096);
        sb.append("{\"version\":").append(snapshot.version())
          .append(",\"title\":").append(jsonStr(title))
          .append(",\"stations\":[");

        List<StationNode> nodes = snapshot.nodes();
        for (int i = 0; i < nodes.size(); i++) {
            StationNode node = nodes.get(i);
            Stop stop = node.stop();
            if (i > 0) sb.append(',');
            String cleanName = SvgMapGenerator.stripColorCodes(stop.getDisplayName() != null ? stop.getDisplayName() : stop.getId());
            String coords = String.format(Locale.ROOT, "%.0f, %.0f, %.0f", node.x(), node.y(), node.z());
            FareMode mode = stop.getFareMode() != null ? stop.getFareMode() : FareMode.FREE;
            List<Line> sLines = stationLines.getOrDefault(stop.getId(), Collections.emptyList());

            sb.append("{\"id\":").append(jsonStr(stop.getId()))
              .append(",\"name\":").append(jsonStr(cleanName))
              .append(",\"world\":").append(jsonStr(node.world()))
              .append(",\"x\":").append(String.format(Locale.ROOT, "%.2f", node.x()))
              .append(",\"y\":").append(String.format(Locale.ROOT, "%.2f", node.y()))
              .append(",\"z\":").append(String.format(Locale.ROOT, "%.2f", node.z()))
              .append(",\"coords\":").append(jsonStr(coords))
              .append(",\"owner\":").append(jsonStr(SvgMapGenerator.stripColorCodes(stop.getOwnerName())))
              .append(",\"publicAccess\":").append(stop.isPublicAccess())
              .append(",\"fareMode\":").append(jsonStr(mode.name()))
              .append(",\"fare\":").append(jsonStr(SvgMapGenerator.formatFare(stop)))
              .append(",\"lines\":[");
            for (int j = 0; j < sLines.size(); j++) {
                Line l = sLines.get(j);
                if (j > 0) sb.append(',');
                sb.append("{\"id\":").append(jsonStr(l.getId()))
                  .append(",\"name\":").append(jsonStr(SvgMapGenerator.stripColorCodes(l.getDisplayName())))
                  .append(",\"color\":").append(jsonStr(SvgMapGenerator.toHexColor(l.getColor())))
                  .append('}');
            }
            sb.append("]}");
        }

        sb.append("],\"lines\":[");
        List<Line> lines = snapshot.lines();
        for (int i = 0; i < lines.size(); i++) {
            Line line = lines.get(i);
            if (i > 0) sb.append(',');
            sb.append("{\"id\":").append(jsonStr(line.getId()))
              .append(",\"name\":").append(jsonStr(SvgMapGenerator.stripColorCodes(line.getDisplayName())))
              .append(",\"color\":").append(jsonStr(SvgMapGenerator.toHexColor(line.getColor())))
              .append(",\"circular\":").append(line.isCircular())
              .append(",\"stopCount\":").append(line.getStopIds() != null ? line.getStopIds().size() : 0)
              .append('}');
        }
        sb.append("]}");
        return sb.toString();
    }

    private static String buildIndexHtml(CachedBundle bundle, String title) {
        String safeTitle = SvgMapGenerator.escapeXml(title);
        String inlineSvg = bundle.svg();
        if (inlineSvg.startsWith("<?xml")) {
            int endDecl = inlineSvg.indexOf("?>");
            if (endDecl >= 0) {
                inlineSvg = inlineSvg.substring(endDecl + 2).stripLeading();
            }
        }
        String template = """
                <!DOCTYPE html>
                <html lang="zh-Hant">
                <head>
                  <meta charset="UTF-8">
                  <meta name="viewport" content="width=device-width, initial-scale=1.0">
                  <title>__ATRAIN_TITLE__</title>
                  <style>
                    :root { color-scheme: dark; --bg: #0f172a; --panel: #1e293b; --border: #334155; --text: #f1f5f9; --muted: #94a3b8; --accent: #38bdf8; }
                    * { box-sizing: border-box; margin: 0; padding: 0; }
                    body { font-family: 'Segoe UI', 'Noto Sans TC', sans-serif; background: var(--bg); color: var(--text); height: 100vh; display: flex; flex-direction: column; overflow: hidden; }
                    header { display: flex; align-items: center; gap: 12px; padding: 10px 16px; background: var(--panel); border-bottom: 1px solid var(--border); flex-wrap: wrap; z-index: 10; }
                    .brand { font-size: 17px; font-weight: 700; letter-spacing: .3px; margin-right: 8px; }
                    .search-box { position: relative; flex: 1; max-width: 340px; min-width: 180px; }
                    .search-box input { width: 100%; padding: 7px 12px; border-radius: 8px; border: 1px solid var(--border); background: #0f172a; color: var(--text); font-size: 13px; outline: none; }
                    .search-box input:focus { border-color: var(--accent); }
                    .search-results { position: absolute; top: 100%; left: 0; right: 0; margin-top: 4px; background: var(--panel); border: 1px solid var(--border); border-radius: 8px; max-height: 240px; overflow-y: auto; display: none; box-shadow: 0 12px 24px rgba(0,0,0,.45); z-index: 30; }
                    .search-item { padding: 8px 12px; font-size: 13px; cursor: pointer; display: flex; justify-content: space-between; gap: 8px; }
                    .search-item:hover { background: #334155; }
                    .search-sub { color: var(--muted); font-size: 11px; }
                    .toolbar { display: flex; align-items: center; gap: 6px; margin-left: auto; }
                    button { background: #0f172a; color: var(--text); border: 1px solid var(--border); border-radius: 7px; padding: 6px 10px; font-size: 12px; cursor: pointer; }
                    button:hover { border-color: var(--accent); color: var(--accent); }
                    .ver-badge { font-size: 11px; color: var(--muted); padding: 4px 8px; border-radius: 6px; background: #0f172a; border: 1px solid var(--border); }
                    main { flex: 1; display: flex; position: relative; overflow: hidden; }
                    #viewport { flex: 1; position: relative; overflow: hidden; cursor: grab; user-select: none; touch-action: none; }
                    #viewport.dragging { cursor: grabbing; }
                    #map-stage { position: absolute; top: 0; left: 0; transform-origin: 0 0; will-change: transform; }
                    #map-stage svg { display: block; width: 1200px; height: 800px; }
                    .station.selected .station-ring { stroke: #38bdf8 !important; stroke-width: 4px !important; }
                    aside { width: 300px; background: var(--panel); border-left: 1px solid var(--border); padding: 16px; display: flex; flex-direction: column; gap: 14px; overflow-y: auto; }
                    aside.hidden { display: none; }
                    .aside-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 8px; }
                    .station-title { font-size: 18px; font-weight: 700; }
                    .station-id { font-size: 11px; color: var(--muted); font-family: monospace; margin-top: 2px; }
                    .field { display: flex; flex-direction: column; gap: 4px; padding-top: 10px; border-top: 1px solid var(--border); }
                    .label { font-size: 11px; color: var(--muted); text-transform: uppercase; }
                    .value { font-size: 13px; color: var(--text); word-break: break-word; }
                    .pills { display: flex; flex-wrap: wrap; gap: 6px; }
                    .pill { font-size: 11px; padding: 3px 8px; border-radius: 999px; background: #0f172a; border: 1px solid var(--border); }
                    .hint { position: absolute; bottom: 12px; left: 14px; font-size: 11px; color: var(--muted); background: rgba(15,23,42,.82); padding: 5px 10px; border-radius: 6px; border: 1px solid var(--border); pointer-events: none; }
                    @media (max-width: 768px) { aside { position: absolute; right: 0; top: 0; bottom: 0; z-index: 20; box-shadow: -8px 0 24px rgba(0,0,0,.5); } }
                  </style>
                </head>
                <body>
                  <header>
                    <div class="brand">__ATRAIN_TITLE__</div>
                    <div class="search-box">
                      <input id="search-input" type="search" placeholder="搜尋站點名稱、ID 或路線..." autocomplete="off">
                      <div id="search-results" class="search-results"></div>
                    </div>
                    <div class="toolbar">
                      <button id="zoom-in" type="button">＋ 放大</button>
                      <button id="zoom-out" type="button">－ 縮小</button>
                      <button id="zoom-reset" type="button">重設視角</button>
                      <button id="refresh-btn" type="button">重新整理</button>
                      <span id="ver-badge" class="ver-badge">v__ATRAIN_VERSION__</span>
                    </div>
                  </header>
                  <main>
                    <div id="viewport">
                      <div id="map-stage">__ATRAIN_SVG__</div>
                      <div class="hint">滾輪縮放・拖曳平移・點擊車站檢視詳情</div>
                    </div>
                    <aside id="detail-panel" class="hidden">
                      <div class="aside-head">
                        <div>
                          <div id="d-name" class="station-title"></div>
                          <div id="d-id" class="station-id"></div>
                        </div>
                        <button id="close-panel" type="button">✕</button>
                      </div>
                      <div class="field"><div class="label">所屬路線</div><div id="d-lines" class="pills"></div></div>
                      <div class="field"><div class="label">擁有者</div><div id="d-owner" class="value"></div></div>
                      <div class="field"><div class="label">存取權限</div><div id="d-public" class="value"></div></div>
                      <div class="field"><div class="label">票價設定</div><div id="d-fare" class="value"></div></div>
                      <div class="field"><div class="label">世界與座標</div><div id="d-coords" class="value"></div></div>
                    </aside>
                  </main>
                  <script>
                    (function () {
                      let currentVersion = __ATRAIN_VERSION__;
                      let scale = 1, tx = 0, ty = 0;
                      let dragging = false, moved = false, startX = 0, startY = 0;
                      let selectedId = null;

                      const viewport = document.getElementById('viewport');
                      const stage = document.getElementById('map-stage');
                      const panel = document.getElementById('detail-panel');
                      const searchInput = document.getElementById('search-input');
                      const searchResults = document.getElementById('search-results');
                      const verBadge = document.getElementById('ver-badge');

                      function applyTransform() {
                        stage.style.transform = `translate(${tx}px, ${ty}px) scale(${scale})`;
                      }

                      function fitView() {
                        const vw = viewport.clientWidth || 1200;
                        const vh = viewport.clientHeight || 800;
                        scale = Math.max(0.35, Math.min(vw / 1200, vh / 800) * 0.96);
                        tx = (vw - 1200 * scale) / 2;
                        ty = (vh - 800 * scale) / 2;
                        applyTransform();
                      }

                      function zoomAt(factor, cx, cy) {
                        const next = Math.max(0.25, Math.min(8, scale * factor));
                        const ratio = next / scale;
                        tx = cx - (cx - tx) * ratio;
                        ty = cy - (cy - ty) * ratio;
                        scale = next;
                        applyTransform();
                      }

                      viewport.addEventListener('wheel', (e) => {
                        e.preventDefault();
                        const rect = viewport.getBoundingClientRect();
                        zoomAt(e.deltaY < 0 ? 1.15 : 0.87, e.clientX - rect.left, e.clientY - rect.top);
                      }, { passive: false });

                      viewport.addEventListener('pointerdown', (e) => {
                        if (e.button !== 0) return;
                        dragging = true;
                        moved = false;
                        startX = e.clientX - tx;
                        startY = e.clientY - ty;
                        viewport.classList.add('dragging');
                      });
                      window.addEventListener('pointermove', (e) => {
                        if (!dragging) return;
                        const nx = e.clientX - startX;
                        const ny = e.clientY - startY;
                        if (Math.abs(nx - tx) > 3 || Math.abs(ny - ty) > 3) moved = true;
                        tx = nx; ty = ny;
                        applyTransform();
                      });
                      window.addEventListener('pointerup', () => {
                        dragging = false;
                        viewport.classList.remove('dragging');
                      });

                      function showStation(el) {
                        if (!el) return;
                        document.querySelectorAll('.station.selected').forEach(n => n.classList.remove('selected'));
                        el.classList.add('selected');
                        selectedId = el.dataset.id || null;
                        document.getElementById('d-name').textContent = el.dataset.name || selectedId || '';
                        document.getElementById('d-id').textContent = 'ID: ' + (selectedId || '');
                        const linesWrap = document.getElementById('d-lines');
                        linesWrap.innerHTML = '';
                        const rawLines = (el.dataset.lines || '').trim();
                        if (!rawLines) {
                          const span = document.createElement('span');
                          span.className = 'pill';
                          span.textContent = '尚未加入路線';
                          linesWrap.appendChild(span);
                        } else {
                          rawLines.split(',').map(s => s.trim()).filter(Boolean).forEach(name => {
                            const span = document.createElement('span');
                            span.className = 'pill';
                            span.textContent = name;
                            linesWrap.appendChild(span);
                          });
                        }
                        document.getElementById('d-owner').textContent = el.dataset.owner ? el.dataset.owner : '系統公有';
                        document.getElementById('d-public').textContent = el.dataset.public === 'false' ? '私人車站（僅限白名單）' : '公開車站（所有玩家可搭乘）';
                        document.getElementById('d-fare').textContent = el.dataset.fare || '免費';
                        document.getElementById('d-coords').textContent = `${el.dataset.world || 'world'} (${el.dataset.coords || '-'})`;
                        panel.classList.remove('hidden');
                      }

                      function focusStation(el) {
                        const ring = el.querySelector('.station-ring');
                        if (ring) {
                          const sx = parseFloat(ring.getAttribute('cx'));
                          const sy = parseFloat(ring.getAttribute('cy'));
                          scale = Math.max(scale, 1.8);
                          tx = viewport.clientWidth / 2 - sx * scale;
                          ty = viewport.clientHeight / 2 - sy * scale;
                          applyTransform();
                        }
                        showStation(el);
                      }

                      function bindStations() {
                        stage.querySelectorAll('.station').forEach(el => {
                          el.addEventListener('click', (e) => {
                            if (moved) return;
                            e.stopPropagation();
                            showStation(el);
                          });
                        });
                        if (selectedId) {
                          const active = Array.from(stage.querySelectorAll('.station')).find(n => n.dataset.id === selectedId);
                          if (active) showStation(active);
                        }
                      }

                      function renderSearch() {
                        const q = searchInput.value.trim().toLowerCase();
                        searchResults.innerHTML = '';
                        if (!q) { searchResults.style.display = 'none'; return; }
                        const matches = Array.from(stage.querySelectorAll('.station')).filter(el => {
                          const hay = `${el.dataset.name || ''} ${el.dataset.id || ''} ${el.dataset.lines || ''}`.toLowerCase();
                          return hay.includes(q);
                        }).slice(0, 12);
                        if (!matches.length) { searchResults.style.display = 'none'; return; }
                        matches.forEach(el => {
                          const item = document.createElement('div');
                          item.className = 'search-item';
                          const left = document.createElement('span');
                          left.textContent = el.dataset.name || el.dataset.id;
                          const right = document.createElement('span');
                          right.className = 'search-sub';
                          right.textContent = el.dataset.lines || el.dataset.world || '';
                          item.appendChild(left);
                          item.appendChild(right);
                          item.addEventListener('click', () => {
                            searchResults.style.display = 'none';
                            focusStation(el);
                          });
                          searchResults.appendChild(item);
                        });
                        searchResults.style.display = 'block';
                      }

                      searchInput.addEventListener('input', renderSearch);
                      searchInput.addEventListener('keydown', (e) => {
                        if (e.key === 'Enter') {
                          const first = searchResults.querySelector('.search-item');
                          if (first) first.click();
                        }
                      });
                      document.addEventListener('click', (e) => {
                        if (!e.target.closest('.search-box')) searchResults.style.display = 'none';
                      });

                      document.getElementById('zoom-in').addEventListener('click', () => zoomAt(1.25, viewport.clientWidth / 2, viewport.clientHeight / 2));
                      document.getElementById('zoom-out').addEventListener('click', () => zoomAt(0.8, viewport.clientWidth / 2, viewport.clientHeight / 2));
                      document.getElementById('zoom-reset').addEventListener('click', fitView);
                      document.getElementById('close-panel').addEventListener('click', () => panel.classList.add('hidden'));

                      async function reloadSvg(forceVersion) {
                        const res = await fetch('/map.svg', { cache: 'no-store' });
                        if (!res.ok) return;
                        stage.innerHTML = await res.text();
                        if (typeof forceVersion === 'number') {
                          currentVersion = forceVersion;
                          verBadge.textContent = 'v' + currentVersion;
                        }
                        bindStations();
                      }

                      document.getElementById('refresh-btn').addEventListener('click', async () => {
                        try {
                          const r = await fetch('/api/version', { cache: 'no-store' });
                          const d = r.ok ? await r.json() : null;
                          await reloadSvg(d && typeof d.version === 'number' ? d.version : currentVersion);
                        } catch (_) {}
                      });

                      setInterval(async () => {
                        try {
                          const res = await fetch('/api/version', { cache: 'no-store' });
                          if (!res.ok) return;
                          const data = await res.json();
                          if (typeof data.version === 'number' && data.version !== currentVersion) {
                            await reloadSvg(data.version);
                          }
                        } catch (_) {}
                      }, 10000);

                      fitView();
                      bindStations();
                    })();
                  </script>
                </body>
                </html>
                """;
        String verStr = String.valueOf(bundle.version());
        return template
                .replace("__ATRAIN_TITLE__", safeTitle)
                .replace("__ATRAIN_VERSION__", verStr)
                .replace("__ATRAIN_SVG__", inlineSvg);
    }

    private static String jsonStr(String value) {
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

    private void logInfo(String msg) {
        if (plugin != null && plugin.getLogger() != null) {
            plugin.getLogger().info(msg);
        }
    }

    private void logWarning(String msg) {
        if (plugin != null && plugin.getLogger() != null) {
            plugin.getLogger().warning(msg);
        }
    }

    private record StationCoord(String world, double x, double y, double z) {}

    private record CachedBundle(long version, String svg, String stationsJson) {}

    record MapSnapshot(
            long version,
            List<StationNode> nodes,
            List<Line> lines,
            Map<String, List<RoutePoint>> routes,
            boolean fallback
    ) {
        static MapSnapshot empty(long version) {
            return new MapSnapshot(version, Collections.emptyList(), Collections.emptyList(), Collections.emptyMap(), false);
        }

        static MapSnapshot fallbackEmpty(long version) {
            return new MapSnapshot(version, Collections.emptyList(), Collections.emptyList(), Collections.emptyMap(), true);
        }

        static String routeKey(String fromId, String toId) {
            return fromId + "\0" + toId;
        }

        List<RoutePoint> getRoute(String fromId, String toId) {
            if (fromId == null || toId == null) return null;
            return routes.get(routeKey(fromId, toId));
        }
    }
}
