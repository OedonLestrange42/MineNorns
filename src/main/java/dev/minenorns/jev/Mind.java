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

/** Volatile working memory. Never serialized into a save or sent to the dashboard. */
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

    private record Moment(UUID person, long tick, String text) {}
    public record Exchange(UUID person, long tick, String heard, String said) {}
    private final Deque<Exchange> dialogue = new ArrayDeque<>();

    /** Pair only a delivered answer with its actual turn. Interrupted captions never enter this window. */
    public void answered(UUID person, long now, String heard, String said) {
        if (dialogue.size() >= 12) dialogue.removeFirst();
        dialogue.addLast(new Exchange(person, now, heard, said));
    }

    public List<Exchange> conversation(UUID visitor, long now) {
        return dialogue.reversed().stream()
                .filter(t -> t.person().equals(visitor) && now >= t.tick() && now - t.tick() <= 3600)
                .limit(3).toList().reversed();
    }
    private final Deque<Moment> memory = new ArrayDeque<>(MAX_MEMORIES);
    private final Map<String, Cached> cache = new HashMap<>();
    private final Map<String, CompletableFuture<double[]>> pending = new HashMap<>();
    private long currentDay = Long.MIN_VALUE;
    private Heard heard;
    private UUID interlocutor;
    private long lastTurn;
    private ImpulseSpec impulse;
    private long speechAfter;
    private int lastLine = -1;
    private long generation;

    public void sync(long day) {
        if (currentDay != day) {
            if (currentDay != Long.MIN_VALUE) impulse = null;
            currentDay = day;
            reset();
        }
    }

    public void reset() {
        memory.clear();
        dialogue.clear();
        heard = null;
        interlocutor = null;
        if (!frozen()) impulse = null;
        speechAfter = 0;
        lastLine = -1;
        invalidate();
    }

    public void invalidate() {
        generation++;
        cache.clear();
        pending.clear();
    }

    public long generation() { return generation; }

    public void contact(UUID visitor, long now) {
        interlocutor = visitor;
        lastTurn = now;
    }

    public long recentTurn(UUID visitor, long now) {
        return visitor.equals(interlocutor) && now >= lastTurn && now - lastTurn <= 400
                ? lastTurn : Long.MIN_VALUE;
    }

    public List<String> replies(UUID visitor, long now) {
        if (visitor == null) return List.of();
        String prefix = "You said “";
        return memory.reversed().stream()
                .filter(m -> visitor.equals(m.person()) && now >= m.tick() && now - m.tick() <= 2400)
                .map(Moment::text).filter(t -> t.startsWith(prefix)).limit(2)
                .map(t -> t.substring(prefix.length(), t.endsWith("”") ? t.length() - 1 : t.length())).toList();
    }

    public void remember(long now, String text) {
        remember(null, now, text);
    }

    public void remember(UUID person, long now, String text) {
        if (text == null || text.isBlank()) return;
        int cut = MAX_MEMORY_CHARS - 3;
        String entry = text.length() <= MAX_MEMORY_CHARS ? text
                : text.substring(0, Character.isHighSurrogate(text.charAt(cut - 1)) ? cut - 1 : cut) + "...";
        while (memory.size() >= MAX_MEMORIES) memory.removeFirst();
        memory.addLast(new Moment(person, now, entry));
    }

    public List<String> memories() {
        return memory.stream().map(Moment::text).toList();
    }

    public List<String> recent(UUID person, long now) {
        return memory.reversed().stream().filter(m -> now >= m.tick() && now - m.tick() <= HEARD_TTL_TICKS
                && (m.person() == null || m.person().equals(person))).map(Moment::text).limit(3).toList();
    }

    public void hear(UUID speakerUuid, String speakerName, String text, long now) {
        hear(speakerUuid, speakerName, text, now, true);
    }

    public void hear(UUID speakerUuid, String speakerName, String text, long now, boolean addressed) {
        heard = new Heard(speakerUuid, speakerName, text, now, addressed);
        if (addressed) invalidate();
        else {
            cache.clear();
            pending.clear();
        }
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

    public ImpulseSpec impulse() { return impulse; }
    /** A pause without an interlocutor is an operator freeze, even if a late Jev response arrives. */
    public void freeze(long until) {
        invalidate();
        impulse = new ImpulseSpec(Brain.Impulse.Kind.PAUSE, null, null, until);
    }
    public boolean frozen() {
        return impulse != null && impulse.kind() == Brain.Impulse.Kind.PAUSE && impulse.player() == null;
    }
    public void setImpulse(ImpulseSpec spec) { if (!frozen()) impulse = spec; }
    public void clearImpulse() { impulse = null; }
    public void expire(long now) {
        if (impulse != null && now >= impulse.until()) clearImpulse();
    }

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
            pending.values().removeIf(CompletableFuture::isCompletedExceptionally);
            if (pending.size() >= MAX_PENDING) {
                pending.values().removeIf(CompletableFuture::isDone);
                if (pending.size() >= MAX_PENDING) return null;
            }
            pending.put(id, client.decide(state.get(), question, options));
            return null;
        }
        if (!fut.isDone()) return null;
        pending.remove(id);
        try {
            double[] result = fut.join();
            if (cache.size() >= 64) cache.clear();
            cache.put(id, new Cached(result, now));
            return result;
        } catch (RuntimeException ex) {
            return Oracle.UNAVAILABLE;
        }
    }
}
