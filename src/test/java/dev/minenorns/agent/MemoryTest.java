package dev.minenorns.agent;

import com.google.gson.Gson;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.UUID;

import static dev.minenorns.agent.Memory.Event.*;
import static org.junit.jupiter.api.Assertions.*;

final class MemoryTest {
    private static final Gson JSON = new Gson();
    private static final UUID A = UUID.randomUUID(), B = UUID.randomUUID();

    private static Memory restored(Memory memory) {
        return new Memory(JSON.fromJson(JSON.toJson(memory.snapshot()), Memory.Snapshot.class));
    }

    @Test
    void dawnRetainsRecordsAndProcessesEachInteractionOnceAcrossReloads() {
        Memory memory = new Memory();
        memory.observe(A, "Alice", CHAT, "I'll bring the flour.", 4, 100);
        memory.observe(B, "Bob", HURT, "", 4, 150);
        Memory saved = restored(memory);
        saved.dawn(5);
        assertTrue(saved.bond(A).familiarity() > 0);
        assertTrue(saved.bond(A).trust() > 0);
        assertTrue(saved.bond(A).affection() > 0);
        assertTrue(saved.bond(B).resentment() > 0);
        assertTrue(saved.bond(B).trust() < 0);
        assertTrue(saved.feeling(A) > 0);
        assertTrue(saved.feeling(B) < 0);
        assertTrue(saved.recall(A, "flour", 1).getFirst().contains("promised"));
        Memory again = restored(saved);
        again.dawn(5);
        assertEquals(saved.snapshot(), again.snapshot());
        saved.dawn(6);
        saved.dawn(7);
        again.dawn(7);
        assertEquals(saved.snapshot(), again.snapshot());
    }

    @Test
    void resetBeforeDawnRetainsOnlyUnexplainedEmotionsAndTheyFade() {
        Memory memory = new Memory();
        memory.observe(A, "Alice", CHAT, "I promise to look after your horse.", 3, 1);
        memory.observe(B, "Bob", HURT, "", 3, 2);
        memory.observe(null, null, VISIT, "The stables", 3, 3);
        memory.reset(3);
        Memory saved = restored(memory);
        assertEquals(new Memory.Bond(0, 0, 0, 0), saved.bond(A));
        assertTrue(saved.snapshot().contacts().isEmpty());
        assertTrue(saved.snapshot().episodes().isEmpty());
        assertFalse(JSON.toJson(saved.snapshot()).contains("Alice"));
        assertFalse(JSON.toJson(saved.snapshot()).contains("horse"));
        assertTrue(saved.reverie(A).contains("warmth"));
        assertTrue(saved.reverie(B).contains("unease"));
        assertEquals("", saved.reverie(null));
        saved.reset(3);
        assertEquals(memory.snapshot(), saved.snapshot());
        saved.dawn(200);
        assertTrue(saved.snapshot().reveries().isEmpty());
    }

    @Test
    void recallUsesPersonAndTopicBeforeSalienceAndDistinguishesSpeaker() {
        Memory memory = new Memory();
        memory.observe(A, "Alex", CHAT, "I promise to return the saddle.", 0, 1);
        memory.observe(A, "Alex", CHAT, "我答应送你一匹白马", 0, 2);
        memory.observe(A, "Alex", CHAT, "The well is behind the school.", 0, 3);
        memory.observe(A, "Alex", SPOKE, "I promise to find the trail.", 0, 4);
        memory.observe(B, "Alex", CHAT, "The secret well is dry.", 0, 5);
        memory.observe(null, null, VISIT, "Market Square", 0, 6);
        assertTrue(memory.recall(A, "Where is the well?", 1).getFirst().contains("school"));
        assertTrue(memory.recall(A, "白马在哪里", 1).getFirst().contains("promised"));
        assertTrue(memory.recall(A, "saddle", 1).getFirst().contains("promised"));
        assertTrue(memory.recall(A, "trail", 1).getFirst().startsWith("You told"));
        assertFalse(memory.snapshot().episodes().get(3).promise());
        assertFalse(memory.recall(A, "secret", 50).toString().contains("secret"));
        assertEquals(1, memory.recall(B, "", 50).size());
        assertEquals(List.of("You visited Market Square."), memory.recall(null, "well", 50));
        assertTrue(memory.recall(A, "market", 1).getFirst().contains("Market"));
        assertTrue(memory.recall(A, null, -1).isEmpty());
    }

    @Test
    void currentUtteranceCannotBecomeItsOwnHistoricalEvidence() {
        Memory memory = new Memory();
        memory.observe(A, "A", CHAT, "New apples in stock.", 0, 15);
        memory.observe(A, "A", CHAT, "I promise to bring pears.", 0, 16);
        memory.observe(A, "A", SPOKE, "Thank you.", 0, 16);
        memory.observe(A, "A", CHAT, "We are closed now.", 0, 17);
        var earlier = restored(memory).recall(A, "pears", 3, 16);
        assertEquals(1, earlier.size());
        assertTrue(earlier.getFirst().contains("apples"));
        assertTrue(memory.recall(A, "pears", 3, 15).isEmpty());
    }

    @Test
    void visitsAndPlayerPromisesIdentifyAuthoredPlacesWithoutInventingCommitments() {
        Memory memory = new Memory();
        memory.observe(null, null, VISIT, "Market Square", 0, 1);
        memory.observe(A, "Alex", CHAT, "I'll meet you by the Windmill.", 0, 2);
        memory.observe(A, "Alex", SPOKE, "I promise to visit the bakery.", 0, 3);
        memory.observe(A, "Alex", CHAT, "Is the bakery open?", 0, 4);
        memory.observe(B, "Alex", CHAT, "我保证明天在杂货铺等你", 0, 5);
        Memory saved = restored(memory);
        saved.dawn(1);
        assertTrue(saved.remembers("market SQUARE"));
        assertFalse(saved.remembers("market"));
        assertFalse(saved.remembers("Windmill"));
        assertTrue(saved.promisedAt(A, "WINDMILL"));
        assertFalse(saved.promisedAt(A, "Mill"));
        assertFalse(saved.promisedAt(A, "Wind"));
        assertFalse(saved.promisedAt(A, "bakery"));
        assertFalse(saved.promisedAt(A, "杂货铺"));
        assertFalse(saved.promisedAt(B, ""));
        assertTrue(saved.promisedAt(B, "杂货铺"));
        saved.reset(1);
        assertFalse(saved.remembers("Market Square"));
        assertFalse(saved.promisedAt(A, "Windmill"));
    }

    @Test
    void repeatedClicksCannotFarmTrustAndSmallTalkDoesNotDisplaceAPromise() {
        Memory memory = new Memory();
        memory.observe(A, "A", TOUCH, "", 0, 1);
        Memory.Bond initial = memory.bond(A);
        for (int i = 2; i <= 200; i++) memory.observe(A, "A", TOUCH, "", 0, i);
        assertEquals(initial, memory.bond(A));
        assertEquals(1, memory.snapshot().episodes().size());
        memory.observe(A, "A", CHAT, "I will return with bread.", 0, 201);
        for (int i = 0; i < 100; i++) memory.observe(B, "B", CHAT, "Small talk " + i, 0, 202 + i);
        assertTrue(memory.recall(A, "bread", 1).getFirst().contains("bread"));
        memory.observe(A, "A", HURT, "", 0, 302);
        assertTrue(memory.bond(A).trust() < 0);
    }

    @Test
    void missingOrInvalidEntriesCannotBecomeAnonymousChatOrInjectAdditionalLines() {
        Memory memory = new Memory(JSON.fromJson("""
                {"episodes":[null,{},{"event":"CHAT","detail":"secret"},{"event":"INVALID"}],
                 "contacts":[null,{}],"reveries":[null,{}]}
                """, Memory.Snapshot.class));
        assertTrue(memory.snapshot().episodes().isEmpty());
        assertTrue(memory.snapshot().contacts().isEmpty());
        assertTrue(memory.snapshot().reveries().isEmpty());
        assertTrue(new Memory(null).recall(null, "", 1).isEmpty());
        memory.observe(A, "A\nB", CHAT, "hi\r\nthere\u2028\u2029\u202e", 1, 2);
        memory.observe(A, "A", CHAT, "a".repeat(111) + "🌵", 1, 3);
        assertEquals("hi  there", memory.snapshot().episodes().getFirst().detail());
        assertEquals(111, memory.snapshot().episodes().getLast().detail().length());
        assertTrue(memory.recall(A, "", 2).stream().noneMatch(s -> s.contains("\n")));
        assertEquals(new Memory.Bond(100, -100, 0, 100), new Memory.Bond(999, -999, -1, 101));
    }

    @Test
    void fullSnapshotIsImmutableAndFitsModifiedUtfEvenWithGsonEscapes() throws IOException {
        Memory memory = new Memory();
        for (int i = 0; i < 100; i++) {
            memory.observe(new UUID(0, i), "<".repeat(40), CHAT, ">".repeat(200), 0, i);
        }
        memory.dawn(1);
        Memory.Snapshot snapshot = memory.snapshot();
        assertEquals(16, snapshot.episodes().size());
        assertEquals(24, snapshot.contacts().size());
        assertEquals(24, snapshot.reveries().size());
        assertThrows(UnsupportedOperationException.class, snapshot.contacts()::clear);
        assertEquals(snapshot, restored(memory).snapshot());
        memory.reset(1);
        assertEquals(16, snapshot.episodes().size());
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        new DataOutputStream(bytes).writeUTF(JSON.toJson(snapshot));
        assertTrue(bytes.size() < 28_000, () -> bytes.size() + " bytes");
    }
}
