package dev.minenorns.agent;

import dev.minenorns.brain.Brain;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static dev.minenorns.agent.AgentTest.*;
import static dev.minenorns.agent.Context.Task.*;
import static org.junit.jupiter.api.Assertions.*;

class ContextTest {
    private final Agent agent = new Agent(IRIS, null, () -> {});
    private final Agent.Scene scene = new Agent.Scene(7000, 120, HOME, false, VISITOR, true);
    private final Context.Facts facts = new Context.Facts("Town guard", "Rolling pin", "Bread");
    private final UUID steve = VISITOR.id();

    private String compose(Context.Task task) {
        return Context.compose(task, IRIS, agent, new Brain().state(), scene, facts, "What about the flour?");
    }

    @Test
    void taskBoundariesKeepUnrelatedFactsAndOtherConversationsOut() {
        agent.sync(0, 0);
        agent.observe(steve, "Steve", Memory.Event.CHAT, "I promise to bring flour.", 20);
        agent.observe(UUID.randomUUID(), "Alex", Memory.Event.CHAT, "My secret is gold.", 30);
        agent.mind().remember(UUID.randomUUID(), 32, "Private exchange");
        agent.observe(steve, "Steve", Memory.Event.CHAT, "What about the flour?", 118);
        agent.mind().hear(steve, "Steve", "What about the flour?", 118);
        assertEquals("Latest message from Steve: What about the flour?", compose(MATCH));
        String talk = compose(SPEAK);
        assertTrue(talk.contains("bring flour"));
        for (String excluded : List.of("What about", "Private exchange", "secret", "emeralds", "Town guard", "Rolling pin"))
            assertFalse(talk.contains(excluded), talk);
        assertTrue(compose(PLAN).contains("Addressed to you"));
        assertFalse(compose(PLAN).contains("Town guard"));
        assertTrue(compose(SENSE).contains("Rolling pin"));
        assertFalse(compose(SENSE).contains("promise"));
        assertTrue(compose(CHOOSE).contains("Town guard"));
        assertTrue(compose(REPLY).contains("What about the flour?"));
    }

    @Test
    void budgetsPreserveTheActiveMessageAndNeverCutASurrogatePair() {
        agent.sync(0, 0);
        for (int i = 1; i < 17; i++)
            agent.observe(steve, "Steve", Memory.Event.CHAT, "Event " + i + "界".repeat(300), i);
        agent.mind().hear(steve, "Steve", "最新" + "🥖".repeat(150), 100);
        for (var task : Context.Task.values()) {
            var value = compose(task);
            assertTrue(value.length() <= task.budget, value);
            // Speech transports the visitor message separately. Idle planning has no active speaker.
            assertEquals(task != SPEAK && task != ROLE && task != ACT, value.contains("最新"), value);
            assertTrue(value.codePoints().noneMatch(c -> Character.getType(c) == Character.SURROGATE));
        }
    }

    @Test
    void exactRecallIsPrivateAndResetLeavesOnlyAnImpression() {
        var memory = agent.memory();
        memory.observe(steve, "Steve", Memory.Event.CHAT, "I'll bring a red apple.", 0, 1);
        memory.observe(steve, "Steve", Memory.Event.CHAT, "What did I promise to bring?", 0, 2);
        assertTrue(Grounding.recall(memory, steve, "What did I promise?", 3).contains("red apple"));
        assertFalse(Grounding.recall(memory, UUID.randomUUID(), "What did I promise?", 3).contains("apple"));
        memory.reset(1);
        assertFalse(Grounding.recall(memory, steve, "What did I promise?", 4).contains("apple"));
        assertFalse(memory.reverie(steve).isBlank());
        memory.observe(steve, "Steve", Memory.Event.CHAT, "我答应给你带面粉。", 1, 5);
        assertTrue(Grounding.recall(memory, steve, "我答应给你带什么？", 6).contains("面粉"));
        assertEquals("", Grounding.recall(memory, steve, "Hello", 6));
    }

    @Test
    void matchingPricesUseExactWordingAndIgnoreUnrelatedOffers() {
        var lines = List.of("Rye bread costs two emeralds.", "Sweet rolls are four emeralds.", "苹果三枚金币。");
        assertEquals(0, Grounding.price("How much for rye?", lines));
        assertEquals(1, Grounding.price("Price for a sweet roll?", lines));
        assertEquals(2, Grounding.price("苹果多少钱？", lines));
        assertEquals(-1, Grounding.price("How much is a boat?", lines));
        assertEquals("", Grounding.relevant("What did I promise to bring?", lines));
    }
}
