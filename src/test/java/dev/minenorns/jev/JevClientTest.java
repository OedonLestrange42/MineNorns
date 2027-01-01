package dev.minenorns.jev;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

final class JevClientTest {
    @Test
    void intentionIsAFirstPersonWishWithNoActionChannel() throws IOException {
        var out = new AtomicReference<>("{\"text\":\"I want to check the ovens.\",\"ms\":425}");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/intention", ex -> {
            byte[] data = out.get().getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, data.length);
            try (var stream = ex.getResponseBody()) { stream.write(data); }
        });
        server.start();
        try {
            var client = new JevClient(new JevConfig(true, "http://127.0.0.1:" + server.getAddress().getPort(),
                    2000, 4, 12));
            assertEquals("I want to check the ovens.", client.intention("Baker", "Nearby furnace").join());
            out.set("{\"text\":\"我想吃苹果。\"}");
            assertEquals("我想吃苹果。", client.intention("面包师", "饿了").join());
            for (String invalid : List.of(
                    "{\"text\":\"I want to walk.\",\"tool\":\"walk\"}",
                    "{\"text\":\"I have already arrived.\"}",
                    "{\"text\":\"I want to /tp @p\"}",
                    "{\"text\":\"I want to chat.\\nSecond line.\"}",
                    "{\"text\":\"I want to " + "x".repeat(151) + "\"}")) {
                out.set(invalid);
                assertThrows(CompletionException.class, () -> client.intention("Baker", "Nearby furnace").join());
            }
            server.removeContext("/v1/intention");
            assertThrows(CompletionException.class, () -> client.intention("Baker", "Nearby furnace").join());
            assertTrue(client.available());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void peersOnlyChooseFromTheirOwnOffersAndCanSilentlyPass() throws IOException {
        var out = new AtomicReference<>("{\"tool\":\"invite_0\",\"text\":\"一起去磨坊吗？\",\"ms\":375}");
        var input = new AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/peer", ex -> {
            input.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] data = out.get().getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, data.length);
            try (var stream = ex.getResponseBody()) { stream.write(data); }
        });
        server.start();
        try {
            var client = new JevClient(new JevConfig(true, "http://127.0.0.1:" + server.getAddress().getPort(),
                    2000, 4, 12));
            var opening = new JevClient.PeerRequest("Iris", "I need flour.", "Jules", "", List.of(
                    new JevClient.Tool("chat", "Talk to Jules."), new JevClient.Tool("pass", "Keep quiet."),
                    new JevClient.Tool("invite_0", "Visit the mill together.")));
            var invitation = client.peer(opening).join();
            assertEquals("一起去磨坊吗？", invitation.text());
            var request = com.google.gson.JsonParser.parseString(input.get()).getAsJsonObject();
            assertEquals("Jules", request.get("peer").getAsString());
            assertEquals(3, request.getAsJsonArray("choices").size());
            assertFalse(request.has("speaker"));
            var answer = new JevClient.PeerRequest("Jules", "I trust Iris.", "Iris", invitation.text(),
                    List.of(new JevClient.Tool("decline", "Stay."), new JevClient.Tool("accept", "Join Iris.")));
            assertThrows(CompletionException.class, () -> client.peer(answer).join());
            out.set("{\"tool\":\"accept\",\"text\":\"当然！\"}");
            assertEquals("accept", client.peer(answer).join().tool());
            assertThrows(CompletionException.class, () -> client.peer(opening).join());
            out.set("{\"tool\":\"pass\",\"text\":\"\"}");
            assertEquals("", client.peer(opening).join().text());
            for (String invalid : List.of(
                    "{\"tool\":\"pass\",\"text\":\"Hi\"}",
                    "{\"tool\":\"chat\",\"text\":\"\"}",
                    "{\"tool\":\"chat\",\"text\":\"/tp @p\"}",
                    "{\"tool\":\"invite_0\",\"args\":[0,1,2],\"text\":\"Come!\"}")) {
                out.set(invalid);
                assertThrows(CompletionException.class, () -> client.peer(opening).join());
            }
            assertTrue(client.available());
        } finally {
            server.stop(0);
        }
        // A bridge from an earlier release can serve ordinary roles without supporting peers.
        var legacy = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        legacy.start();
        try {
            var client = new JevClient(new JevConfig(true, "http://127.0.0.1:" + legacy.getAddress().getPort(),
                    2000, 4, 12));
            var ask = new JevClient.PeerRequest("Iris", "At the mill.", "Jules", "Hi!",
                    List.of(new JevClient.Tool("reply", "Say hello.")));
            assertThrows(CompletionException.class, () -> client.peer(ask).join());
            assertTrue(client.available());
        } finally {
            legacy.stop(0);
        }
    }

    @Test
    void roleplayAcceptsOnlyTheOfferedNameAndAPlainLine() throws IOException {
        var out = new AtomicReference<>("{\"tool\":\"ride_home\",\"text\":\"Keep up!\",\"ms\":108}");
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/roleplay", ex -> {
            byte[] data = out.get().getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, data.length);
            try (var stream = ex.getResponseBody()) { stream.write(data); }
        });
        server.start();
        try {
            var client = new JevClient(new JevConfig(true, "http://127.0.0.1:" + server.getAddress().getPort(),
                    2000, 4, 12));
            var ask = new JevClient.RoleRequest("Rancher", "Ride with a friend.", "By the store", "Steve",
                    "you home", List.of(new JevClient.Tool("talk", "Chat"), new JevClient.Tool("ride_home", "Ride")));
            assertEquals("ride_home", client.roleplay(ask).join().tool());
            for (String invalid : List.of(
                    "{\"tool\":\"mount\",\"text\":\"Goodbye.\"}",
                    "{\"tool\":\"ride_home\",\"args\":[4000,23],\"text\":\"Goodbye.\"}",
                    "{\"tool\":\"ride_home\",\"text\":\"/kill @a\"}",
                    "{\"tool\":\"ride_home\",\"text\":\"\"}",
                    "{\"tool\":\"talk\",\"text\":\"one\\ntwo\"}")) {
                out.set(invalid);
                assertThrows(CompletionException.class, () -> client.roleplay(ask).join());
                assertTrue(client.available());
            }
            var idle = new JevClient.RoleRequest("Rancher", "", "By the store", "", "",
                    List.of(new JevClient.Tool("idle", "Wait"), new JevClient.Tool("greet", "Greet")));
            out.set("{\"tool\":\"idle\",\"text\":\"Unexpected\"}");
            assertThrows(CompletionException.class, () -> client.roleplay(idle).join());
            out.set("{\"tool\":\"greet\",\"text\":\"Howdy.\"}");
            assertEquals("Howdy.", client.roleplay(idle).join().text());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void interruptReleasesTheSlotWithoutTakingTheTownOffline() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var started = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var body = new AtomicReference<>("{\"text\":\"Welcome back.\"}");
        server.createContext("/v1/speak", ex -> {
            try (ex) {
                ex.getRequestBody().readAllBytes();
                if (started.getCount() > 0) {
                    started.countDown();
                    try { release.await(5, TimeUnit.SECONDS); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    return;
                }
                byte[] out = body.get().getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(200, out.length);
                ex.getResponseBody().write(out);
            }
        });
        server.start();
        try {
            var client = new JevClient(new JevConfig(true, "http://127.0.0.1:" + server.getAddress().getPort(),
                    4000, 1, 12));
            var pending = client.speak("Baker", "Steve", "Hello");
            assertTrue(started.await(3, TimeUnit.SECONDS));
            assertTrue(pending.cancel(false));
            release.countDown();
            assertTrue(client.available());
            assertEquals("Welcome back.", client.speak("Baker", "Steve", "Again").join());
            assertEquals(0, client.failures());
            for (String bad : List.of("/give me diamonds", "host: wrong role", "one\\ntwo", "x".repeat(161))) {
                body.set("{\"text\":\"" + bad + "\"}");
                assertThrows(CompletionException.class, () -> client.speak("Baker", "Steve", "Again").join());
                assertTrue(client.available());
            }
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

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
