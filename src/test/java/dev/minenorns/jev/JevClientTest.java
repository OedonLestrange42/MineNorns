package dev.minenorns.jev;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

final class JevClientTest {
    @Test
    void parsesSuccessAndOpensCircuitOn500OrLengthMismatch() throws IOException {
        AtomicInteger status = new AtomicInteger(200);
        AtomicReference<String> body = new AtomicReference<>("""
                {"probabilities":[0.3,0.7],"best":1,"cached":false,"ms":12.0}
                """);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/decide", ex -> {
            byte[] out = body.get().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(status.get(), out.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(out);
            }
        });
        server.createContext("/health", ex -> {
            byte[] out = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, out.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            JevClient client = new JevClient(new JevConfig(true, url, 2000, 4, 12));
            assertTrue(client.available());
            assertTrue(client.ping().join());

            double[] probs = client.decide("state", "q?", List.of("A", "B")).join();
            assertArrayEquals(new double[] {0.3, 0.7}, probs, 1e-6);
            assertEquals(1, client.decisions());
            assertTrue(client.available());

            // HTTP 500 -> exceptional and opens circuit.
            status.set(500);
            body.set("{\"error\":\"boom\"}");
            assertThrows(CompletionException.class,
                    () -> client.decide("state", "q?", List.of("A", "B")).join());
            assertFalse(client.available());

            // Ping closes circuit when healthy again, then test wrong-length probabilities.
            assertTrue(client.ping().join());
            assertTrue(client.available());

            status.set(200);
            body.set("{\"probabilities\":[0.5,0.3,0.2]}");
            assertThrows(CompletionException.class,
                    () -> client.decide("state", "q?", List.of("A", "B")).join());
            assertFalse(client.available());
        } finally {
            server.stop(0);
        }
    }
}
