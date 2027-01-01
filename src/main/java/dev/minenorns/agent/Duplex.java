package dev.minenorns.agent;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/**
 * Independent of movement and the script cursor. Input may preempt any phase of
 * output, including the part already being shown. Only finished lines are committed.
 * Called on the simulation thread. Futures contain values, never world references.
 */
public final class Duplex {
    public record Turn(UUID listener, long generation, long received, String words, String interrupted,
                       boolean touch, boolean scripted) {}
    public record Line(String text, int index, String tool) {
        public Line(String text, int index) { this(text, index, "talk"); }
    }
    public record Frame(String caption, Line complete) {}

    private Turn turn;
    private CompletableFuture<Line> pending;
    private Line playing;
    private long next;
    private int offset;

    public Turn turn() { return turn; }
    public boolean active() { return turn != null; }
    public boolean speaking() { return playing != null; }

    public void greet(UUID visitor, long generation, long now, String words) {
        if (active()) return;
        turn = new Turn(visitor, generation, now, "", "", false, false);
        playing = new Line(words, -1);
        next = now;
    }

    public void receive(UUID listener, long generation, long now, String words, boolean touch, boolean scripted) {
        String prefix = "";
        if (turn != null && listener.equals(turn.listener())) {
            if (playing != null && offset > 0) {
                prefix = "You were interrupted after saying “" + Context.inline(playing.text().substring(0, offset), 96) + "”";
            } else {
                prefix = "Visitor's preceding words: “" + Context.inline(turn.words(), 96) + "”";
            }
        }
        cancel();
        turn = new Turn(listener, generation, now, words, prefix, touch, scripted);
        // Briefly coalesce rapid corrections. A scripted encounter has first refusal.
        next = now + (scripted ? 65 : 3);
    }

    public void cancel() {
        if (pending != null) pending.cancel(false);
        turn = null;
        pending = null;
        playing = null;
        offset = 0;
    }

    /** A null frame means no network or animation update this tick. */
    public Frame advance(long tick, Function<Turn, CompletableFuture<Line>> respond) {
        if (turn == null || tick < next) return null;
        if (playing == null) {
            if (pending == null) pending = respond.apply(turn);
            if (!pending.isDone()) return null;
            try {
                playing = pending.join();
            } catch (RuntimeException unavailable) {
                playing = null;
            }
            pending = null;
            if (playing == null || playing.text().isBlank()) {
                cancel();
                return null;
            }
        }
        String text = playing.text();
        if (offset == text.length()) {
            var complete = playing;
            cancel();
            return new Frame("", complete);
        }
        // Keep words together and use code points for scripts without spaces.
        int left = offset;
        while (offset < text.length()) {
            int c = text.codePointAt(offset);
            offset += Character.charCount(c);
            if (offset - left >= 12 || offset - left >= 4 && Character.isWhitespace(c)
                    || offset - left >= 3 && Character.isIdeographic(c) || ",;，；。!?！？".indexOf(c) >= 0) break;
        }
        boolean pause = offset == text.length() || ",;，；。!?！？".indexOf(text.charAt(offset - 1)) >= 0;
        next = tick + (pause ? 5 : 3);
        // Keep the active caption short enough for the action bar, even on a small screen.
        int count = text.codePointCount(0, offset);
        int start = count > 35 ? text.offsetByCodePoints(0, count - 35) : 0;
        if (start > 0 && !Character.isIdeographic(text.codePointAt(start))
                && !Character.isWhitespace(text.codePointBefore(start))) {
            int space = text.indexOf(' ', start);
            if (space >= start && space < start + 12 && space < offset - 1) start = space + 1;
        }
        String caption = (start > 0 ? "…" : "") + text.substring(start, offset).stripTrailing();
        return new Frame(caption, null);
    }
}
