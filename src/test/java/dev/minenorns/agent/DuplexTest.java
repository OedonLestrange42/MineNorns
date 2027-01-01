package dev.minenorns.agent;

import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class DuplexTest {
    private final Duplex voice = new Duplex();
    private final UUID listener = UUID.randomUUID();

    @Test
    void aFollowupCanInterruptBothThinkingAndSpeaking() {
        var thinking = new CompletableFuture<Duplex.Line>();
        voice.receive(listener, 1, 0, "What is your name?", false, false);
        assertNull(voice.advance(2, t -> fail()));
        assertNull(voice.advance(3, t -> thinking));
        assertFalse(voice.speaking());
        voice.receive(listener, 2, 4, "I meant your shop.", false, false);
        assertTrue(thinking.isCancelled());
        assertFalse(thinking.complete(new Duplex.Line("Stale.", -1)));
        var frame = voice.advance(7, t -> {
            assertTrue(t.interrupted().contains("your name"));
            return CompletableFuture.completedFuture(new Duplex.Line("Some say the hidden cellar is haunted.", -1));
        });
        assertEquals("Some", frame.caption());
        assertNull(frame.complete());
        assertTrue(voice.speaking());
        voice.receive(listener, 3, 8, "Actually, how much?", false, false);
        assertFalse(voice.speaking());
        assertTrue(voice.turn().interrupted().contains("Some"));
        assertFalse(voice.turn().interrupted().contains("haunted"));
        var calls = new AtomicInteger();
        int commits = 0;
        for (int tick = 8; tick < 100; tick++) {
            var f = voice.advance(tick, t -> {
                calls.incrementAndGet();
                return CompletableFuture.completedFuture(new Duplex.Line("Two emeralds.", 1));
            });
            if (f != null && f.complete() != null) {
                commits++;
                assertEquals("Two emeralds.", f.complete().text());
            }
        }
        assertEquals(1, calls.get());
        assertEquals(1, commits);
        assertFalse(voice.active());
    }

    @Test
    void differentListenerGetsNoPrivatePrefixAndRapidBurstsCoalesce() {
        voice.receive(listener, 5, 0, "A secret", false, false);
        voice.receive(UUID.randomUUID(), 6, 1, "Hello", false, false);
        assertTrue(voice.turn().interrupted().isEmpty());
        assertNull(voice.advance(3, t -> fail()));
        voice.cancel();
        assertFalse(voice.active());
        assertNull(voice.advance(40, t -> fail()));
    }

    @Test
    void multilingualCaptionsAreBoundedAndOnlyCompletedOnce() {
        String full = "鲜面包刚出炉🥖，来一块吗？".repeat(8);
        voice.receive(listener, 1, 0, "面包", false, false);
        Duplex.Line committed = null;
        int updates = 0;
        for (int tick = 0; tick < 250; tick++) {
            var frame = voice.advance(tick, t -> CompletableFuture.completedFuture(new Duplex.Line(full, -1)));
            if (frame == null) continue;
            if (frame.complete() != null) {
                assertNull(committed);
                committed = frame.complete();
            } else {
                updates++;
                assertTrue(frame.caption().codePointCount(0, frame.caption().length()) <= 36);
                assertFalse(frame.caption().codePoints().anyMatch(c -> Character.getType(c) == Character.SURROGATE));
            }
        }
        assertTrue(updates > 5);
        assertNotNull(committed);
        assertEquals(full, committed.text());
    }

    @Test
    void scriptedReplyHasFirstRefusal() {
        voice.receive(listener, 1, 1, "Hello", false, true);
        assertNull(voice.advance(65, t -> fail()));
        voice.cancel();
        assertNull(voice.advance(100, t -> fail()));
    }
}
