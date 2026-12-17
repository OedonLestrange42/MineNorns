package dev.minenorns.jev;

import dev.minenorns.brain.Brain;
import dev.minenorns.brain.Oracle;
import dev.minenorns.model.Point;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/** Per-NPC short-term memory, cached Jev oracle queries, and player-reaction impulses. */
public final class Mind {
    private static final int MAX_MEMORIES = 8;
    private static final int MAX_MEMORY_CHARS = 140;
    private static final int HEARD_TTL_TICKS = 600;
    private static final int CACHE_TTL_TICKS = 100;
    private static final int MAX_PENDING = 4;

    public record Heard(UUID speakerId, String speakerName, String text, long tick, boolean addressed) {
        public Heard(UUID speakerId, String speakerName, String text, long tick) {
            this(speakerId, speakerName, text, tick, true);
        }
    }
    public record ImpulseSpec(Brain.Impulse.Kind kind, UUID player, Point fixedTarget, long until) {}
    private record Cached(double[] probabilities, long tick) {}

    private final Deque<String> memory = new ArrayDeque<>(MAX_MEMORIES);
    private final Map<String, Cached> cache = new HashMap<>();
    private final Map<String, CompletableFuture<double[]>> pending = new HashMap<>();
    private long currentDay = Long.MIN_VALUE;
    private Heard heard;
    private ImpulseSpec impulse;
    private long speechAfter;
    private int lastLine = -1;
    private boolean conversing;

    public void sync(long day) {
        if (currentDay != day) {
            currentDay = day;
            memory.clear();
            heard = null;
            impulse = null;
            speechAfter = 0;
            lastLine = -1;
            cache.clear();
            pending.clear();
        }
    }

    public void remember(long now, String text) {
        if (text == null || text.isBlank()) return;
        String entry = text.length() <= MAX_MEMORY_CHARS ? text : text.substring(0, MAX_MEMORY_CHARS - 3) + "...";
        while (memory.size() >= MAX_MEMORIES) memory.removeFirst();
        memory.addLast(entry);
    }

    public List<String> memories() {
        return List.copyOf(memory);
    }

    public void hear(UUID speakerUuid, String speakerName, String text, long now) {
        hear(speakerUuid, speakerName, text, now, true);
    }

    public void hear(UUID speakerUuid, String speakerName, String text, long now, boolean addressed) {
        heard = new Heard(speakerUuid, speakerName, text, now, addressed);
        cache.clear();
        pending.clear();
    }

    public Heard heard(long now) {
        return heard != null && now - heard.tick() <= HEARD_TTL_TICKS ? heard : null;
    }

    public long speechAfter() { return speechAfter; }
    public void speechAfter(long tick) { speechAfter = tick; }
    public int lastLine() { return lastLine; }
    public void spoke(int line, long now) {
        speechAfter = now + 40;
        lastLine = line;
    }

    public boolean conversing() { return conversing; }
    public void conversing(boolean value) { conversing = value; }

    public ImpulseSpec impulse() { return impulse; }
    /** A pause without an interlocutor is an operator freeze, even if a late Jev response arrives. */
    public void freeze(long until) {
        impulse = new ImpulseSpec(Brain.Impulse.Kind.PAUSE, null, null, until);
    }
    public boolean frozen() {
        return impulse != null && impulse.kind() == Brain.Impulse.Kind.PAUSE && impulse.player() == null;
    }
    public void setImpulse(ImpulseSpec spec) { if (!frozen()) impulse = spec; }
    public void clearImpulse() { impulse = null; }

    public double[] ask(String key, String question, List<String> options, long now,
                        Supplier<String> state, JevClient client) {
        String id = key + "\0" + question + "\0" + String.join("\0", options);
        Cached cached = cache.get(id);
        if (cached != null) {
            if (now - cached.tick() <= CACHE_TTL_TICKS) return cached.probabilities();
            cache.remove(id);
        }
        if (client == null || !client.available()) {
            pending.values().removeIf(CompletableFuture::isDone);
            return Oracle.UNAVAILABLE;
        }
        CompletableFuture<double[]> fut = pending.get(id);
        if (fut == null) {
            if (pending.size() >= MAX_PENDING) return null;
            pending.put(id, client.decide(state.get(), question, options));
            return null;
        }
        if (!fut.isDone()) return null;
        pending.remove(id);
        try {
            double[] result = fut.join();
            cache.put(id, new Cached(result, now));
            return result;
        } catch (RuntimeException ex) {
            return Oracle.UNAVAILABLE;
        }
    }
}
