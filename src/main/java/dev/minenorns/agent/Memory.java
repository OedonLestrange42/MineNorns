package dev.minenorns.agent;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static dev.minenorns.agent.Context.inline;
import static dev.minenorns.agent.Grounding.terms;

/** One host's private, durable memory. Only the simulation thread mutates it. */
public final class Memory {
    // Leave room for the rest of the roster row even with multibyte or JSON-escaped text.
    private static final int MAX_EPISODES = 16;
    private static final int MAX_PEOPLE = 24;
    private static final Pattern COMMITMENT = Pattern.compile(
            "(?i)\\bi(?:['’]ll| (?:promise|swear|pledge|will))\\b|我(?:保证|答应|发誓|一定会|会)");

    public enum Event { CHAT, TOUCH, HURT, SPOKE, VISIT, GIFT }

    private static final Pattern INTRODUCTION = Pattern.compile(
            "(?i)(?:^|[\\s，。！？,!?])(?:我叫|叫我|我的名字是|my name is |call me )([\\p{L}·'-]{1,24})(?:[。！,.!，\\s]|$)");

    public record Bond(int familiarity, int trust, int affection, int resentment) {
        private static final Bond STRANGER = new Bond(0, 0, 0, 0);

        public Bond {
            familiarity = Math.clamp(familiarity, 0, 100);
            trust = Math.clamp(trust, -100, 100);
            affection = Math.clamp(affection, 0, 100);
            resentment = Math.clamp(resentment, 0, 100);
        }
    }

    public record Contact(UUID person, Bond bond, long tick, int affect) {
        public Contact { affect = Math.clamp(affect, -100, 100); }
    }

    /** A reverie never stores a name, a description or a source event. */
    public record Impression(UUID person, int strength) {
        public Impression { strength = Math.clamp(strength, -100, 100); }
    }

    public record Episode(UUID person, String name, Event event, String detail, long day, long tick) {
        public Episode {
            name = event == Event.VISIT ? "" : inline(name, 24);
            detail = event == Event.HURT || event == Event.TOUCH ? "" : inline(detail, 112);
        }

        private boolean valid() {
            return event != null && (person == null) == (event == Event.VISIT)
                    && (event == Event.HURT || event == Event.TOUCH || !detail.isEmpty());
        }

        public boolean promise() {
            return event == Event.CHAT && COMMITMENT.matcher(detail).find()
                    && !detail.endsWith("?") && !detail.endsWith("？") && !Grounding.recallQuestion(detail);
        }

        public String introduction() {
            if (event != Event.CHAT || detail.matches(".*我叫(?:什么|啥|谁).*")) return "";
            var match = INTRODUCTION.matcher(detail);
            return match.find() ? match.group(1) : "";
        }

        private int salience() {
            return switch (event) {
                case CHAT -> promise() ? 14 : !introduction().isEmpty() ? 11 : 4;
                case GIFT -> 8;
                case HURT -> 12;
                case VISIT -> 5;
                case SPOKE -> 2;
                case TOUCH -> 1;
            };
        }

        private String describe() {
            String who = name.isEmpty() ? "The visitor" : name;
            return switch (event) {
                case CHAT -> who + (promise() ? " promised " : " said ") + "“" + detail + "”";
                case HURT -> who + " hurt you.";
                case GIFT -> who + " gave you " + detail + ".";
                case TOUCH -> who + " came to talk.";
                case SPOKE -> "You told " + who + " “" + detail + "”";
                case VISIT -> "You visited " + detail + ".";
            };
        }
    }

    public record Snapshot(long day, List<Episode> episodes, List<Contact> contacts, List<Impression> reveries) {
        public Snapshot {
            episodes = episodes == null ? List.of() : episodes.stream()
                    .filter(e -> e != null && e.valid()).limit(MAX_EPISODES).toList();
            contacts = contacts == null ? List.of() : contacts.stream()
                    .filter(c -> c != null && c.person != null && c.bond != null).limit(MAX_PEOPLE).toList();
            reveries = reveries == null ? List.of() : reveries.stream()
                    .filter(r -> r != null && r.person != null && r.strength != 0).limit(MAX_PEOPLE).toList();
        }
    }

    private final List<Episode> episodes = new ArrayList<>();
    private final LinkedHashMap<UUID, Contact> contacts = new LinkedHashMap<>();
    private final LinkedHashMap<UUID, Impression> reveries = new LinkedHashMap<>();
    private long day = Long.MIN_VALUE;

    public Memory() {}

    public Memory(Snapshot saved) {
        if (saved == null) return;
        day = saved.day;
        episodes.addAll(saved.episodes);
        for (Contact c : saved.contacts) contacts.put(c.person, c);
        for (Impression r : saved.reveries) reveries.put(r.person, r);
    }

    public Snapshot snapshot() {
        return new Snapshot(day, episodes, List.copyOf(contacts.values()), List.copyOf(reveries.values()));
    }

    public Bond bond(UUID person) {
        Contact c = contacts.get(person);
        return c == null ? Bond.STRANGER : c.bond;
    }

    public int feeling(UUID person) {
        Impression r = reveries.get(person);
        return r == null ? 0 : r.strength;
    }

    public String reverie(UUID person) {
        int strength = feeling(person);
        if (strength == 0) return "";
        return strength < 0 ? "An unexplained unease around this person."
                : "An unexplained warmth around this person.";
    }

    public void observe(UUID person, String name, Event event, String detail, long day, long tick) {
        Episode next = new Episode(event == Event.VISIT ? null : person, name, event, detail, day, tick);
        if (!next.valid()) return;
        dawn(day);
        for (int i = episodes.size() - 1; i >= 0; i--) {
            Episode old = episodes.get(i);
            if (old.event != event || !Objects.equals(old.person, next.person)
                    || !old.detail.equalsIgnoreCase(next.detail)) continue;
            if (tick >= old.tick && tick - old.tick < (event == Event.HURT ? 20 : 100)) return;
            episodes.remove(i);
            break;
        }
        if (event != Event.SPOKE && event != Event.VISIT) meet(person, event, tick);
        episodes.add(next);
        if (episodes.size() > MAX_EPISODES) {
            // Older episodes lose ties. A crowd of passing visitors should not erase a promise.
            int weakest = 0;
            // Keep the last exchange retrievable even in a notebook of older salient events.
            for (int i = 1; i < episodes.size() - 2; i++) {
                if (importance(episodes.get(i)) < importance(episodes.get(weakest))) weakest = i;
            }
            episodes.remove(weakest);
        }
    }

    private void meet(UUID person, Event event, long tick) {
        Contact previous = contacts.get(person);
        // Count a conversation once, even if a player clicks repeatedly or sends many messages.
        if (event != Event.HURT && previous != null && tick >= previous.tick && tick - previous.tick < 200) return;
        Bond b = bond(person);
        boolean hurt = event == Event.HURT;
        Bond updated = hurt
                ? new Bond(b.familiarity + 8, b.trust - 40, b.affection - 35, b.resentment + 40)
                : new Bond(b.familiarity + 6, b.trust + 2, b.affection + 4, b.resentment - 1);
        int affect = (previous == null ? 0 : previous.affect) + (hurt ? -60 : 5);
        contacts.putLast(person, new Contact(person, updated, tick, affect));
        if (contacts.size() > MAX_PEOPLE) consolidate(contacts.pollFirstEntry().getValue());
    }

    private void consolidate(Contact c) {
        if (c.affect == 0) return;
        Impression r = new Impression(c.person, feeling(c.person) + c.affect);
        if (r.strength == 0) reveries.remove(c.person);
        else reveries.putLast(c.person, r);
        if (reveries.size() > MAX_PEOPLE) reveries.pollFirstEntry();
    }

    /** Idempotent across saves, skipped days and hosts that were unloaded overnight. */
    public void dawn(long day) {
        long previous = this.day;
        this.day = day;
        if (previous == Long.MIN_VALUE || day <= previous) return;
        int nights = Math.clamp(day - previous, 1, 100);
        contacts.replaceAll((person, c) -> {
            consolidate(c);
            Bond b = c.bond;
            Bond faded = new Bond(b.familiarity, b.trust, b.affection - nights, b.resentment - nights);
            return new Contact(person, faded, c.tick, 0);
        });
        reveries.replaceAll((person, r) -> new Impression(person,
                Integer.signum(r.strength) * Math.max(0, Math.abs(r.strength) - nights)));
        reveries.values().removeIf(r -> r.strength == 0);
    }

    /** Narrative reset erases every explicit association, including player names and quotations. */
    public void reset(long day) {
        dawn(day);
        contacts.values().forEach(this::consolidate);
        contacts.clear();
        episodes.clear();
    }

    private int importance(Episode e) {
        return e.salience() - Math.clamp(day - e.day, 0, 20);
    }

    public boolean remembers(String place) {
        if (place == null || place.isBlank()) return false;
        String label = place.strip();
        return episodes.stream().anyMatch(e -> e.event == Event.VISIT && label.equalsIgnoreCase(e.detail));
    }

    /** Match only an authored label in this player's words. "Mill" must not match "windmill". */
    public boolean promisedAt(UUID person, String place) {
        if (person == null || place == null || place.isBlank()) return false;
        String label = place.strip().toLowerCase(Locale.ROOT);
        for (Episode e : episodes) {
            if (!person.equals(e.person) || !e.promise()) continue;
            String text = e.detail.toLowerCase(Locale.ROOT);
            for (int i = text.indexOf(label); i >= 0; i = text.indexOf(label, i + 1)) {
                int end = i + label.length();
                if ((i == 0 || !wordPart(text.charAt(i - 1)))
                        && (end == text.length() || !wordPart(text.charAt(end)))) return true;
            }
        }
        return false;
    }

    private static boolean wordPart(char c) {
        return c >= 'a' && c <= 'z' || c >= '0' && c <= '9';
    }

    /** Retrieve only the current interlocutor's history and relevant personal visits. */
    public List<String> recall(UUID person, String query, int limit) {
        return recall(person, query, limit, Long.MAX_VALUE);
    }

    /** Keep the current utterance out of its own history, including multiple messages in one tick. */
    public List<String> recall(UUID person, String query, int limit, long beforeTick) {
        return relevant(person, query, limit, beforeTick).stream().map(Episode::describe).toList();
    }

    /** Surface the visitor's own statements, not older questions with similar question words. */
    List<String> statements(UUID person, String query, long before) {
        if (person == null) return List.of();
        var terms = terms(query);
        return episodes.reversed().stream().filter(e -> person.equals(e.person) && e.tick < before
                        && e.event == Event.CHAT && !e.detail.matches(".*[?？]$"))
                .sorted(Comparator.<Episode>comparingInt(e -> {
                    var words = Grounding.terms(e.detail);
                    words.retainAll(terms);
                    return words.size() * 40 + importance(e);
                }).reversed())
                .map(Episode::detail).limit(2).toList();
    }

    /** Place labels only. Keep the owner of the visit explicit when two NPCs are speaking. */
    List<String> visits(String query, int limit) {
        return relevant(null, query, limit, Long.MAX_VALUE).stream()
                .filter(e -> e.event == Event.VISIT).map(Episode::detail).toList();
    }

    private List<Episode> relevant(UUID person, String query, int limit, long beforeTick) {
        if (limit <= 0 || episodes.isEmpty()) return List.of();
        record Match(Episode episode, int score) {}
        Set<String> focus = terms(inline(query, 300));
        List<Match> matches = new ArrayList<>();
        for (Episode e : episodes.reversed()) {
            if (e.tick >= beforeTick || e.person != null && !e.person.equals(person)) continue;
            int hits = 0;
            if (!focus.isEmpty()) {
                Set<String> words = terms(e.detail);
                words.retainAll(focus);
                hits = words.size();
            }
            if (e.event == Event.VISIT && person != null && hits == 0) continue;
            matches.add(new Match(e, importance(e) + 40 * hits));
        }
        return matches.stream().sorted(Comparator.comparingInt(Match::score).reversed())
                .limit(limit).map(Match::episode).toList();
    }

}
