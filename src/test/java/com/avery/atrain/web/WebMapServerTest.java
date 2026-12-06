package com.avery.atrain.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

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
}
