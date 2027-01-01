package dev.minenorns.agent;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/** Preserve exact quoted commitments and authored prices, where paraphrasing can change the facts. */
public final class Grounding {
    private static final Pattern PRICE = Pattern.compile(
            "(?i)\\b(how much|price|costs?|charge|pay)\\b|多少钱|价格|怎么卖|多少绿宝石");
    private static final Pattern CURRENCY = Pattern.compile(
            "(?i)\\b(emeralds?|coins?|dollars?|gold|silver|pence|cents?)\\b|绿宝石|金币|银币|元|[$¥]");
    private static final Pattern REMEMBER = Pattern.compile(
            "(?i)\\b(promise[sd]?|pledge[sd]?|swore|my word)\\b|答应|承诺|保证|约定");
    private static final Pattern ASK = Pattern.compile(
            "(?i)[?？]|\\b(what|when|where|did i|remember|recall|remind)\\b|记得|什么|哪|吗|谁");
    private static final Pattern HAN = Pattern.compile("\\p{IsHan}");
    private static final Set<String> FILLER = Set.of("you", "are", "the", "how", "much", "does", "what", "can",
            "for", "that", "from", "and", "have", "will", "your", "there", "with", "this", "here", "about");

    private Grounding() {}

    public static boolean recallQuestion(String text) {
        return ASK.matcher(text).find() && REMEMBER.matcher(text).find();
    }

    public static String recall(Memory memory, UUID person, String question, long now) {
        if (!recallQuestion(question)) return "";
        boolean chinese = HAN.matcher(question).find();
        for (var e : memory.snapshot().episodes().reversed()) {
            if (e.tick() >= now || !person.equals(e.person()) || !e.promise()) continue;
            return (chinese ? "你说过：“" : "You told me, “") + e.detail() + "”";
        }
        return chinese ? "我记不起你答应过什么了。" : "I can't remember a promise from you.";
    }

    /** Only a unique relevant authored fact should displace a conversational answer. */
    public static int price(String query, List<String> lines) {
        if (!PRICE.matcher(query).find()) return -1;
        int found = -1, best = 0;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (!CURRENCY.matcher(line).find()) continue;
            int score = overlap(query, line);
            if (score > best) {
                found = i;
                best = score;
            } else if (score == best) found = -1;
        }
        return found;
    }

    public static String relevant(String query, List<String> lines) {
        if (recallQuestion(query)) return "";
        String selected = "";
        int best = 0;
        for (String line : lines) {
            int score = overlap(query, line);
            if (score > best) {
                selected = line;
                best = score;
            }
        }
        return selected;
    }

    private static int overlap(String query, String line) {
        Set<String> terms = terms(query);
        terms.retainAll(terms(line));
        return terms.size();
    }

    static Set<String> terms(String text) {
        Set<String> words = new HashSet<>();
        for (String word : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (HAN.matcher(word).find()) {
                int[] chars = word.codePoints().toArray();
                for (int i = 1; i < chars.length; i++) words.add(new String(chars, i - 1, 2));
            } else if (word.length() >= 3 && !FILLER.contains(word)) {
                if (word.equals("loaves")) words.add("loaf");
                else words.add(word.length() > 4 && word.endsWith("s") ? word.substring(0, word.length() - 1) : word);
            }
        }
        return words;
    }
}
