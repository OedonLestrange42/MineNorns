package dev.minenorns.jev;

import com.sun.net.httpserver.HttpServer;
import dev.minenorns.brain.Brain;
import dev.minenorns.brain.Oracle;
import dev.minenorns.model.Point;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

final class MindTest {
    @Test
    void memoryCapAndDawnWipe() {
        Mind mind = new Mind();
        mind.sync(0);
        for (int i = 1; i <= 10; i++) {
            mind.remember(i, "event " + i);
        }
        assertEquals(8, mind.memories().size());
        assertEquals("event 3", mind.memories().getFirst());
        assertEquals("event 10", mind.memories().getLast());

        UUID player = UUID.randomUUID();
        mind.hear(player, "Steve", "Hello", 10);
        assertNotNull(mind.heard(100));
        mind.setImpulse(new Mind.ImpulseSpec(Brain.Impulse.Kind.PAUSE, player, new Point(0, 64, 0), 200));
        assertNotNull(mind.impulse());

        // Dawn of day 1 wipes memory, heard message, and impulse.
        mind.sync(1);
        assertTrue(mind.memories().isEmpty());
        assertNull(mind.heard(100));
        assertNull(mind.impulse());
    }

    @Test
    void pendingReturnsNullAndCacheReusesWithin100Ticks() throws IOException, InterruptedException {
        AtomicInteger requests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/decide", ex -> {
            requests.incrementAndGet();
            byte[] out = """
                    {"probabilities":[0.2,0.8],"best":1,"cached":false,"ms":5.0}
                    """.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "application/json");
            ex.sendResponseHeaders(200, out.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(out);
            }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort();
            JevClient client = new JevClient(new JevConfig(true, url, 2000, 4, 12));
            Mind mind = new Mind();
            mind.sync(0);
            List<String> opts = List.of("A", "B");

            // First call submits async and returns null.
            assertNull(mind.ask("choose:0", "Pick?", opts, 10, () -> "state", client));

            // Poll briefly until future completes.
            double[] res = null;
            for (int i = 0; i < 40 && res == null; i++) {
                Thread.sleep(25);
                res = mind.ask("choose:0", "Pick?", opts, 15, () -> "state", client);
            }
            assertNotNull(res);
            assertNotSame(Oracle.UNAVAILABLE, res);
            assertArrayEquals(new double[] {0.2, 0.8}, res, 1e-6);
            assertEquals(1, requests.get());

            // Within 100 ticks: cache hit without new HTTP request.
            double[] cached = mind.ask("choose:0", "Pick?", opts, 115, () -> "state", client);
            assertArrayEquals(new double[] {0.2, 0.8}, cached, 1e-6);
            assertEquals(1, requests.get());

            // Hearing new player speech immediately clears cached decisions.
            mind.hear(UUID.randomUUID(), "Teddy", "Rye whiskey.", 116);
            assertNull(mind.ask("choose:0", "Pick?", opts, 117, () -> "state", client));

            // Dawn wipe clears cache too.
            mind.sync(1);
            assertNull(mind.ask("choose:0", "Pick?", opts, 120, () -> "state", client));
        } finally {
            server.stop(0);
        }
    }
}
