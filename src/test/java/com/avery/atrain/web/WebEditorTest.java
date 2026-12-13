package com.avery.atrain.web;

import com.avery.atrain.model.FareMode;
import com.avery.atrain.model.Line;
import com.avery.atrain.model.SignboardSettings;
import com.avery.atrain.model.Stop;
import com.avery.atrain.sign.SignDirectionMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

public class WebEditorTest {

    @Test
    @DisplayName("SignboardSettings 應支援 auto 繼承與去/回程覆寫及看板全元件生成")
    void testSignboardSettingsAndAllElements() throws Exception {
        Stop s1 = new Stop("s1", "起點站", "world");
        Stop s2 = new Stop("s2", "中央站", "world");
        Stop s3 = new Stop("s3", "終點站", "world");
        s2.setEnglishName("Central");

        SignboardSettings settings = new SignboardSettings();
        settings.getDefaultProfile().setPlatformLabel("A1 月台");
        settings.getDefaultProfile().setCenterBlockColor("#FF00AA");
        settings.getForwardProfile().setArrowDirection("right");
        settings.getForwardProfile().setBgColor("#112233");
        settings.getReturnProfile().setArrowDirection("both");
        settings.getReturnProfile().setShowCenterBlock(false);
        s2.setSignboardSettings(settings);

        Line line = new Line("l1", "測試線");
        line.setColor("#00AAFF");
        line.setStopIds(List.of("s1", "s2", "s3"));

        Map<String, Stop> stopMap = Map.of("s1", s1, "s2", s2, "s3", s3);
        StationSignboardGenerator gen = new StationSignboardGenerator();

        // 去程：繼承 default 的月台名與方塊色，套用 forward 的 right 箭頭與背景色
        var fwdData = gen.resolveDataOffline(s2, line, stopMap, SignDirectionMode.FORWARD, null, null);
        assertEquals("A1 月台", fwdData.platformLabel());
        assertEquals("right", fwdData.style().arrowDirection());
        assertEquals("#112233", fwdData.style().bgColor());
        assertEquals("#FF00AA", fwdData.style().centerBlockColor());
        assertTrue(fwdData.style().showCenterBlock());
        // 向右箭頭時左側預設為上一站、右側為下一站
        assertEquals("起點站", fwdData.nextStopName());
        assertEquals("終點站", fwdData.prevStopName());

        String fwdSvg = gen.generateSvg(fwdData);
        assertTrue(fwdSvg.contains("12,324 890,324 982,362 890,400 12,400"));
        assertTrue(fwdSvg.contains("#112233"));
        assertTrue(fwdSvg.contains("#FF00AA"));

        // 回程：雙向箭頭且隱藏中央方塊
        var retData = gen.resolveDataOffline(s2, line, stopMap, SignDirectionMode.RETURN, null, null);
        assertEquals("both", retData.style().arrowDirection());
        assertFalse(retData.style().showCenterBlock());
        String retSvg = gen.generateSvg(retData);
        assertTrue(retSvg.contains("18,362 110,324 890,324 982,362 890,400 110,400"));
        assertFalse(retSvg.contains("#FF00AA"));

        // PNG 輸出應正常產生
        byte[] png = gen.generatePng(fwdData, null);
        assertTrue(png.length > 100);
    }

    @Test
    @DisplayName("SimpleJsonParser 與 WebEditorManager 應正確解析 JSON 並驗證一次性與過期 Token")
    void testJsonParserAndEditorSessionTokenLifecycle() throws Exception {
        String json = """
                {
                  "stops": {
                    "s1": {
                      "displayName": "新站名",
                      "publicAccess": false,
                      "fareMode": "FLAT",
                      "flatFare": 25.5,
                      "signboard": {
                        "default": { "arrowDirection": "none", "showCenterBlock": false }
                      }
                    }
                  },
                  "lines": {
                    "l1": { "maxSpeed": 0.85, "circular": true }
                  },
                  "settings": { "cinematicCountdown": false }
                }
                """;
        Map<String, Object> parsed = SimpleJsonParser.parseObject(json);
        assertNotNull(parsed.get("stops"));
        assertNotNull(parsed.get("lines"));

        WebEditorManager mgr = new WebEditorManager(null, 5000L);
        var session = mgr.createSession(parsed);
        assertNotNull(session.token());
        assertEquals(8, session.token().length());
        assertNotNull(mgr.peekSession(session.token()));

        // 無 plugin 時 applySession 應回傳失敗，但會消耗 token（第二次再呼叫會提示找不到）
        var r1 = mgr.applySession(session.token());
        assertFalse(r1.success());
        assertNull(mgr.peekSession(session.token()));
        var r2 = mgr.applySession(session.token());
        assertFalse(r2.success());
        assertTrue(r2.message().contains("找不到"));
    }

    @Test
    @DisplayName("WebMapServer 應提供編輯面板資源、狀態 API、即時看板預覽與 Session 建立端點")
    void testWebEditorHttpEndpoints() throws Exception {
        Stop s1 = new Stop("alpha", "阿爾法站", "world");
        s1.addGoldBlock(0, 64, 0);
        Stop s2 = new Stop("beta", "貝塔站", "world");
        s2.addGoldBlock(50, 64, 0);
        Line line = new Line("main", "主幹線");
        line.setMaxSpeed(0.75);
        line.setStopIds(List.of("alpha", "beta"));

        WebMapServer server = new WebMapServer(null);
        server.start("127.0.0.1", 0, "Editor Test");
        server.preloadSnapshotForTest(List.of(s1, s2), List.of(line), null, true);
        int port = server.getPort();

        try (HttpClient client = HttpClient.newHttpClient()) {
            String base = "http://127.0.0.1:" + port;

            // 靜態資源
            HttpResponse<String> cssRes = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/assets/app.css")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, cssRes.statusCode());
            assertTrue(cssRes.body().contains(".split-layout"));

            HttpResponse<String> jsRes = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/assets/app.js")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, jsRes.statusCode());
            assertTrue(jsRes.body().contains("/api/editor/session"));

            // 編輯器狀態 JSON
            HttpResponse<String> stateRes = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/editor/state")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, stateRes.statusCode());
            assertTrue(stateRes.body().contains("\"maxSpeed\":0.75"));
            assertTrue(stateRes.body().contains("\"cinematicTransit\":true"));
            assertTrue(stateRes.body().contains("\"segmentDistances\":[50.0]"));
            assertTrue(stateRes.body().contains("阿爾法站"));

            // 即時看板預覽 POST
            String previewReq = """
                    {"stopId":"alpha","dir":"forward","profile":{"arrowDirection":"right","platformLabel":"特快月台"}}
                    """;
            HttpResponse<String> previewRes = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/sign/preview.svg"))
                            .POST(HttpRequest.BodyPublishers.ofString(previewReq))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, previewRes.statusCode());
            assertTrue(previewRes.body().contains("特快月台"));
            assertTrue(previewRes.body().contains("12,324 890,324 982,362 890,400 12,400"));

            // 建立套用指令 Session
            String sessionReq = """
                    {"lines":{"main":{"maxSpeed":1.2}}}
                    """;
            HttpResponse<String> sessionRes = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/editor/session"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(sessionReq))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, sessionRes.statusCode());
            assertTrue(sessionRes.body().contains("/tr apply "));
        } finally {
            server.stop();
        }
    }

    @Test
    @DisplayName("網頁編輯器修改站點名稱或票價並套用後，應完整保留既有的 adminInfo")
    @SuppressWarnings("unchecked")
    void testWebEditorPreservesExistingAdminInfo() throws Exception {
        Stop s1 = new Stop("alpha", "阿爾法站", "world");
        s1.addGoldBlock(0, 64, 0);
        s1.setFareMode(FareMode.FLAT);
        s1.setFlatFare(10.0);
        s1.setAdminInfo("北側月台維修中，僅管理員可見");

        WebMapServer server = new WebMapServer(null);
        server.start("127.0.0.1", 0, "AdminInfo Preserve Test");
        server.preloadSnapshotForTest(List.of(s1), List.of(), null, true);
        int port = server.getPort();

        try (HttpClient client = HttpClient.newHttpClient()) {
            String base = "http://127.0.0.1:" + port;

            // 1. /api/editor/state 不應輸出假的 adminInfo 欄位
            HttpResponse<String> stateRes = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/editor/state")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, stateRes.statusCode());
            assertFalse(stateRes.body().contains("\"adminInfo\""));

            // 2. 模擬前端修改站點名稱與票價並送出 /api/editor/session
            String sessionReq = """
                    {
                      "stops": {
                        "alpha": {
                          "displayName": "新阿爾法站",
                          "fareMode": "FLAT",
                          "flatFare": 35.0
                        }
                      }
                    }
                    """;
            HttpResponse<String> sessionRes = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/editor/session"))
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(sessionReq))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, sessionRes.statusCode());

            Map<String, Object> sessionJson = SimpleJsonParser.parseObject(sessionRes.body());
            String token = String.valueOf(sessionJson.get("token"));
            WebEditorManager mgr = server.getEditorManager();
            var pending = mgr.peekSession(token);
            assertNotNull(pending);

            Map<String, Object> stopsPatch = (Map<String, Object>) pending.payload().get("stops");
            int updated = mgr.applyStops(stopsPatch, id -> "alpha".equals(id) ? s1 : null);
            assertEquals(1, updated);
            assertEquals("新阿爾法站", s1.getDisplayName());
            assertEquals(35.0, s1.getFlatFare());
            assertEquals("北側月台維修中，僅管理員可見", s1.getAdminInfo());

            // 3. 即使外部請求直接帶入空字串 adminInfo，也不應覆寫原有值
            mgr.applyStopPatch(s1, Map.of("displayName", "二改站名", "adminInfo", ""));
            assertEquals("二改站名", s1.getDisplayName());
            assertEquals("北側月台維修中，僅管理員可見", s1.getAdminInfo());
        } finally {
            server.stop();
        }
    }
}
