package dev.minenorns.brain;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Local, limited fallback. Relevance comes from the host's own authored lines. */
public final class DialogueChoice {
    private DialogueChoice() {}
    private static final Set<String> COMMON = Set.of("the", "and", "for", "have", "you", "your", "are",
            "what", "this", "that", "with", "out", "here", "can", "there", "how", "any", "about",
            "please", "from", "just", "will", "would", "could", "not", "but", "get", "who");
    private static final Set<String> GREETINGS = Set.of("welcome", "hello", "hi", "hey", "morning", "afternoon",
            "evening", "howdy", "stranger", "friend");

    /** Names are in distance order. A shared surname or title on its own is ambiguous. */
    public static int address(String speech, List<String> names) {
        String message = normalized(speech);
        int partial = -1;
        boolean ambiguous = false;
        for (int i = 0; i < names.size(); i++) {
            String name = normalized(names.get(i));
            if (message.contains(name)) return i;
            for (String word : name.strip().split(" ")) {
                if (word.length() >= 4 && message.contains(" " + word + " ")) {
                    if (partial >= 0 && partial != i) ambiguous = true;
                    partial = i;
                }
            }
        }
        return ambiguous ? -1 : partial;
    }

    private static String normalized(String text) {
        return " " + text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}_]+", " ").strip() + " ";
    }

    /** Returns a zero-based index, or -1 when there is nothing to say. */
    public static int pick(String speech, List<String> lines, int lastLine) {
        if (speech.isBlank() || lines.isEmpty()) return -1;
        var heard = words(speech);
        boolean greeting = heard.stream().anyMatch(GREETINGS::contains);
        int best = -1, score = Integer.MIN_VALUE;
        for (int i = 0; i < lines.size(); i++) {
            var words = words(lines.get(i));
            boolean welcoming = words.stream().anyMatch(GREETINGS::contains);
            int value = welcoming ? greeting ? 6 : 2 : 0;
            words.retainAll(heard);
            value += 10 * words.size();
            if (i == lastLine) value -= 4;
            if (value > score) {
                score = value;
                best = i;
            }
        }
        return best;
    }

    private static Set<String> words(String text) {
        Set<String> words = new HashSet<>(Arrays.asList(text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")));
        words.removeIf(word -> word.length() < 2 || COMMON.contains(word));
        return words;
    }
}
