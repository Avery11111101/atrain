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
import org.bukkit.OfflinePlayer;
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
import java.util.UUID;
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
    private static final int MAX_POST_BODY_BYTES = 1_048_576;

    private final AtrainPlugin plugin;
    private final SvgMapGenerator svgGenerator;
    private final StationSignboardGenerator signboardGenerator;
    private final WebEditorManager fallbackEditorManager;
    private final AtomicLong version = new AtomicLong(1L);
    private final Object lifecycleLock = new Object();
    private final Object cacheLock = new Object();
    private final Semaphore requestSemaphore = new Semaphore(MAX_CONCURRENT_REQUESTS);
    private final Semaphore postSemaphore = new Semaphore(4);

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
        this.fallbackEditorManager = new WebEditorManager(plugin);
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

                httpServer.createContext("/", ex -> dispatch(ex, this::handleIndex, false));
                httpServer.createContext("/assets/", ex -> dispatch(ex, this::handleAssets, false));
                httpServer.createContext("/map.svg", ex -> dispatch(ex, this::handleMapSvg, false));
                httpServer.createContext("/sign/", ex -> dispatch(ex, this::handleSignEndpoint, false));
                httpServer.createContext("/api/stations", ex -> dispatch(ex, this::handleApiStations, false));
                httpServer.createContext("/api/version", ex -> dispatch(ex, this::handleApiVersion, false));
                httpServer.createContext("/api/editor/state", ex -> dispatch(ex, this::handleApiEditorState, false));
                httpServer.createContext("/api/editor/session", ex -> dispatch(ex, this::handleApiEditorSession, true));
                httpServer.createContext("/api/sign/preview.svg", ex -> dispatch(ex, this::handleApiSignPreview, true));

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

    private void dispatch(HttpExchange exchange, ExchangeHandler handler, boolean keepRequestBody) throws IOException {
        boolean acquired = false;
        Semaphore targetSemaphore = keepRequestBody ? postSemaphore : requestSemaphore;
        try {
            if (!keepRequestBody) {
                drainAndCloseRequestBody(exchange);
            }
            try {
                acquired = targetSemaphore.tryAcquire(2, TimeUnit.SECONDS);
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
                targetSemaphore.release();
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
            for (Line l : lines) {
                if (preferredId.equals(l.getId())) {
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

    private void handleAssets(HttpExchange exchange) throws IOException {
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "text/plain; charset=utf-8", "405 Method Not Allowed");
            return;
        }
        String path = requestPath(exchange);
        String contentType;
        String resourcePath;
        if ("/assets/app.css".equals(path)) {
            contentType = "text/css; charset=utf-8";
            resourcePath = "/web/app.css";
        } else if ("/assets/app.js".equals(path)) {
            contentType = "application/javascript; charset=utf-8";
            resourcePath = "/web/app.js";
        } else if ("/assets/map-viewer.js".equals(path)) {
            contentType = "application/javascript; charset=utf-8";
            resourcePath = "/web/map-viewer.js";
        } else {
            sendText(exchange, 404, "text/plain; charset=utf-8", "404 Not Found");
            return;
        }
        String body = readClasspathText(resourcePath);
        if (body == null) {
            sendText(exchange, 404, "text/plain; charset=utf-8", "404 Resource Not Found");
            return;
        }
        sendText(exchange, 200, contentType, body);
    }

    private void handleApiEditorState(HttpExchange exchange) throws IOException {
        if (!"/api/editor/state".equals(requestPath(exchange))) {
            sendText(exchange, 404, "text/plain; charset=utf-8", "404 Not Found");
            return;
        }
        if (!"GET".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "text/plain; charset=utf-8", "405 Method Not Allowed");
            return;
        }
        MapSnapshot snapshot = obtainCurrentSnapshot();
        String json = EditorJsonSerializer.serializeState(snapshot, mapTitle, plugin);
        sendText(exchange, 200, "application/json; charset=utf-8", json);
    }

    private void handleApiEditorSession(HttpExchange exchange) throws IOException {
        if (!"/api/editor/session".equals(requestPath(exchange))) {
            sendText(exchange, 404, "text/plain; charset=utf-8", "404 Not Found");
            return;
        }
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "text/plain; charset=utf-8", "405 Method Not Allowed");
            return;
        }
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null || !contentType.toLowerCase(Locale.ROOT).contains("application/json")) {
            sendText(exchange, 415, "application/json; charset=utf-8", "{\"error\":\"Content-Type 必須為 application/json\"}");
            return;
        }
        String body = readRequestBody(exchange);
        if (body == null) {
            sendText(exchange, 413, "application/json; charset=utf-8", "{\"error\":\"請求內容過大\"}");
            return;
        }
        try {
            Map<String, Object> payload = SimpleJsonParser.parseObject(body);
            WebEditorManager mgr = getEditorManager();
            WebEditorManager.PendingSession session = mgr.createSession(payload);
            long expiresSec = Math.max(1L, (session.expiresAtMillis() - session.createdAtMillis()) / 1000L);
            String command = "/tr apply " + session.token();
            String resp = "{\"token\":" + jsonStr(session.token())
                    + ",\"command\":" + jsonStr(command)
                    + ",\"expiresInSeconds\":" + expiresSec + "}";
            sendText(exchange, 200, "application/json; charset=utf-8", resp);
        } catch (IllegalStateException e) {
            sendText(exchange, 429, "application/json; charset=utf-8", "{\"error\":" + jsonStr(e.getMessage()) + "}");
        } catch (IllegalArgumentException e) {
            sendText(exchange, 400, "application/json; charset=utf-8", "{\"error\":" + jsonStr(e.getMessage()) + "}");
        }
    }

    @SuppressWarnings("unchecked")
    private void handleApiSignPreview(HttpExchange exchange) throws IOException {
        if (!"/api/sign/preview.svg".equals(requestPath(exchange))) {
            sendText(exchange, 404, "text/plain; charset=utf-8", "404 Not Found");
            return;
        }
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            sendText(exchange, 405, "text/plain; charset=utf-8", "405 Method Not Allowed");
            return;
        }
        String body = readRequestBody(exchange);
        if (body == null) {
            sendText(exchange, 413, "text/plain; charset=utf-8", "413 Payload Too Large");
            return;
        }
        try {
            Map<String, Object> req = SimpleJsonParser.parseObject(body);
            String stopId = req.get("stopId") != null ? String.valueOf(req.get("stopId")) : null;
            if (stopId == null || stopId.isBlank()) {
                sendText(exchange, 400, "text/plain; charset=utf-8", "Missing stopId");
                return;
            }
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

            // 允許預覽未存檔的站名 / 英文名 / 相鄰站名 / 路線覆寫
            Stop previewStop = copyStop(stop);
            if (req.get("displayName") instanceof String dn && !dn.isBlank()) {
                previewStop.setDisplayName(dn);
            }
            if (req.get("englishName") instanceof String en) {
                previewStop.setEnglishName(en);
            }
            if (req.get("infoPrev") instanceof String ip) {
                previewStop.setInfoPrev(ip);
            }
            if (req.get("infoNext") instanceof String in) {
                previewStop.setInfoNext(in);
            }
            if (req.get("displayLineId") instanceof String dl) {
                previewStop.setDisplayLineId(dl.isBlank() ? null : dl);
            }
            if (req.get("returnLineId") instanceof String rl) {
                previewStop.setReturnLineId(rl.isBlank() ? null : rl);
            }

            String rawDir = req.get("dir") != null ? String.valueOf(req.get("dir")) : "forward";
            com.avery.atrain.sign.SignDirectionMode mode = com.avery.atrain.sign.SignDirectionMode.fromString(rawDir);
            if (mode == com.avery.atrain.sign.SignDirectionMode.AUTO) {
                mode = com.avery.atrain.sign.SignDirectionMode.FORWARD;
            }
            String explicitLineId = req.get("lineId") instanceof String lid ? lid : null;
            Line targetLine = resolveSignboardLine(previewStop, snapshot.lines(), mode, explicitLineId);
            if (req.get("lineColor") instanceof String lc && !lc.isBlank()) {
                if (targetLine != null) {
                    targetLine = copyLine(targetLine);
                } else {
                    targetLine = new Line("preview", "預覽路線");
                }
                targetLine.setColor(lc);
            }

            com.avery.atrain.model.SignboardSettings.SignboardProfile previewProfile = null;
            if (req.get("profile") instanceof Map<?, ?> rawProfile) {
                previewProfile = new com.avery.atrain.model.SignboardSettings.SignboardProfile();
                WebEditorManager.applyProfilePatch(previewProfile, (Map<String, Object>) rawProfile);
            }
            StationSignboardGenerator.SignboardData data = signboardGenerator.resolveDataOffline(
                    previewStop, targetLine, stopMap, mode, null, null, previewProfile);
            String svg = signboardGenerator.generateSvg(data);
            sendText(exchange, 200, "image/svg+xml; charset=utf-8", svg);
        } catch (IllegalArgumentException e) {
            sendText(exchange, 400, "text/plain; charset=utf-8", e.getMessage());
        }
    }

    private WebEditorManager getEditorManager() {
        if (plugin != null && plugin.getWebEditorManager() != null) {
            return plugin.getWebEditorManager();
        }
        return fallbackEditorManager;
    }

    private static String readRequestBody(HttpExchange exchange) throws IOException {
        try (InputStream is = exchange.getRequestBody()) {
            if (is == null) return "";
            byte[] buf = new byte[4096];
            int total = 0;
            java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
            int read;
            while ((read = is.read(buf)) != -1) {
                total += read;
                if (total > MAX_POST_BODY_BYTES) {
                    return null;
                }
                baos.write(buf, 0, read);
            }
            return baos.toString(StandardCharsets.UTF_8);
        }
    }

    private static String readClasspathText(String resourcePath) {
        try (InputStream is = WebMapServer.class.getResourceAsStream(resourcePath)) {
            if (is == null) return null;
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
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
        Map<UUID, String> playerNames = new HashMap<>();
        if (stops != null) {
            for (Stop src : stops) {
                if (src == null || src.getId() == null) continue;
                if (!includePrivateStations && !src.isPublicAccess()) continue;
                StationCoord coord = resolveCoord(src);
                if (coord == null) continue;
                Stop copy = copyStop(src);
                nodes.add(new StationNode(copy, coord.world(), coord.x(), coord.y(), coord.z()));
                visibleStopIds.add(copy.getId());
                if (Bukkit.getServer() != null) {
                    for (UUID uuid : copy.getAllowedPlayers()) {
                        if (uuid != null && !playerNames.containsKey(uuid)) {
                            OfflinePlayer op = Bukkit.getOfflinePlayer(uuid);
                            String name = op.getName();
                            if (name != null && !name.isBlank()) {
                                playerNames.put(uuid, name);
                            }
                        }
                    }
                }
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
        return new MapSnapshot(snapshotVersion, List.copyOf(nodes), List.copyOf(lines), Map.copyOf(routes), Map.copyOf(playerNames), false);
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
        copy.setDwellTimeTicks(src.getDwellTimeTicks());
        copy.setOwnerUuid(src.getOwnerUuid());
        copy.setOwnerName(src.getOwnerName());
        copy.setPublicAccess(src.isPublicAccess());
        for (java.util.UUID uuid : src.getAllowedPlayers()) {
            copy.addAllowedPlayer(uuid);
        }
        copy.setFareMode(src.getFareMode());
        copy.setFlatFare(src.getFlatFare());
        copy.setFarePerBlock(src.getFarePerBlock());
        copy.setLineIds(new ArrayList<>(src.getLineIds()));
        copy.setDisplayLineId(src.getDisplayLineId());
        copy.setReturnLineId(src.getReturnLineId());
        copy.setInfoPrev(src.getInfoPrev());
        copy.setInfoNext(src.getInfoNext());
        copy.setKeyDirection(src.getKeyDirection());
        copy.setKeyStations(new ArrayList<>(src.getKeyStations()));
        copy.setAdminInfo(src.getAdminInfo());
        copy.setLineTravelSeconds(new HashMap<>(src.getLineTravelSeconds()));
        copy.setGoldBlocks(src.getGoldBlocks());
        copy.setReturnGoldBlocks(src.getReturnGoldBlocks());
        if (src.getSignboardSettings() != null) {
            copy.setSignboardSettings(src.getSignboardSettings().copy());
        }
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
        String template = readClasspathText("/web/index.html");
        if (template == null) {
            template = "<!DOCTYPE html><html lang=\"zh-Hant\"><head><meta charset=\"UTF-8\"><title>__ATRAIN_TITLE__</title></head>"
                    + "<body><div>__ATRAIN_SVG__</div></body></html>";
        }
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
            Map<UUID, String> playerNames,
            boolean fallback
    ) {
        MapSnapshot(
                long version,
                List<StationNode> nodes,
                List<Line> lines,
                Map<String, List<RoutePoint>> routes,
                boolean fallback
        ) {
            this(version, nodes, lines, routes, Collections.emptyMap(), fallback);
        }

        static MapSnapshot empty(long version) {
            return new MapSnapshot(version, Collections.emptyList(), Collections.emptyList(), Collections.emptyMap(), Collections.emptyMap(), false);
        }

        static MapSnapshot fallbackEmpty(long version) {
            return new MapSnapshot(version, Collections.emptyList(), Collections.emptyList(), Collections.emptyMap(), Collections.emptyMap(), true);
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
