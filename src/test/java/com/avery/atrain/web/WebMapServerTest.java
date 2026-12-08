package com.avery.atrain.web;

import com.avery.atrain.model.Line;
import com.avery.atrain.model.Stop;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class WebMapServerTest {

    @Test
    @DisplayName("WebMapServer 應對端點進行精確路徑比對並拒絕非預期子路徑與方法")
    void testExactPathMatchingAndMethodHandling() throws Exception {
        WebMapServer server = new WebMapServer(null);
        server.start("127.0.0.1", 0, "Test Map");
        assertTrue(server.isRunning());
        int port = server.getPort();
        assertTrue(port > 0);

        try (HttpClient client = HttpClient.newHttpClient()) {
            String base = "http://127.0.0.1:" + port;

            HttpResponse<String> indexRes = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, indexRes.statusCode());

            HttpResponse<String> svgRes = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/map.svg")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, svgRes.statusCode());

            HttpResponse<String> stationsRes = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/stations")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, stationsRes.statusCode());

            HttpResponse<String> verRes = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/version")).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, verRes.statusCode());

            // 精確路徑比對：子路徑應回傳 404
            assertEquals(404, client.send(
                    HttpRequest.newBuilder(URI.create(base + "/map.svg/extra")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()).statusCode());
            assertEquals(404, client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/stations/extra")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()).statusCode());
            assertEquals(404, client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/version/extra")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()).statusCode());

            // 非 GET 方法應回傳 405
            assertEquals(405, client.send(
                    HttpRequest.newBuilder(URI.create(base + "/map.svg"))
                            .POST(HttpRequest.BodyPublishers.ofString("ignored"))
                            .build(),
                    HttpResponse.BodyHandlers.ofString()).statusCode());
        } finally {
            server.stop();
        }
    }

    @Test
    @DisplayName("WebMapServer 預設應隱藏私人車站座標與擁有者，僅於顯式啟用時顯示")
    void testPrivateStationsFilteredUnlessEnabled() throws Exception {
        Stop publicStop = new Stop("pub_stop", "公開總站", "world");
        publicStop.addGoldBlock(10, 64, 20);
        publicStop.setOwnerName("PublicOwner");
        publicStop.setPublicAccess(true);

        Stop privateStop = new Stop("priv_stop", "私人密室站", "world");
        privateStop.addGoldBlock(999, 70, -888);
        privateStop.setOwnerName("SecretOwner");
        privateStop.setPublicAccess(false);

        Line line = new Line("line_1", "主線");
        line.setStopIds(List.of("pub_stop", "priv_stop"));

        WebMapServer server = new WebMapServer(null);
        server.start("127.0.0.1", 0, "Privacy Test Map");
        assertTrue(server.isRunning());
        int port = server.getPort();

        try (HttpClient client = HttpClient.newHttpClient()) {
            String base = "http://127.0.0.1:" + port;

            // 預設不顯示私人車站
            server.preloadSnapshotForTest(List.of(publicStop, privateStop), List.of(line), null, false);
            String stationsHidden = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/stations")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()).body();
            assertTrue(stationsHidden.contains("pub_stop"));
            assertFalse(stationsHidden.contains("priv_stop"));
            assertFalse(stationsHidden.contains("SecretOwner"));
            assertFalse(stationsHidden.contains("999"));

            String svgHidden = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/map.svg")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()).body();
            assertTrue(svgHidden.contains("pub_stop"));
            assertFalse(svgHidden.contains("priv_stop"));
            assertFalse(svgHidden.contains("SecretOwner"));

            // 顯式啟用時才顯示私人車站
            server.preloadSnapshotForTest(List.of(publicStop, privateStop), List.of(line), null, true);
            String stationsShown = client.send(
                    HttpRequest.newBuilder(URI.create(base + "/api/stations")).GET().build(),
                    HttpResponse.BodyHandlers.ofString()).body();
            assertTrue(stationsShown.contains("pub_stop"));
            assertTrue(stationsShown.contains("priv_stop"));
            assertTrue(stationsShown.contains("SecretOwner"));
        } finally {
            server.stop();
        }
    }
}
