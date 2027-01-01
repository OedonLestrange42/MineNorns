package dev.minenorns.agent;

import dev.minenorns.agent.Surroundings.Site;
import dev.minenorns.model.Destination;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Match one current intention against the activities the resident has heard about.
 * An activity is a reason to look for a place. It is never proof of a visible subject. */
record DestinationMatch(Destination place, String activity, Interest interest, boolean named, String desire) {
    enum Interest {
        SKETCH("写生|画画|绘画|绘制|画一|画幅|作画|画下|画出|画风景|风景画|画作|速写|素描|画景",
                "paint(?:ing)?|draw(?:ing)?|sketch(?:ing)?|watercolou?r|landscape art",
                Site.OUTLOOK, Site.FLOWERS, Site.TREES, Site.WATER),
        READ("读书|看书|阅览|阅读|翻书|翻阅|读一|看一本|借书|读小说|藏书",
                "read(?:ing)?|books?|library|literature", Site.STUDY),
        FARM("照料田|农田|耕地|田地|庄稼|农作物|农活|农耕|种田|种地|耕种|耕作|收割|收获|播种|农场|麦田|菜园|种菜",
                "farm(?:ing|land)?|crops?|harvest(?:ing)?|sow(?:ing)?|tend (?:my |the )?fields?|gardening",
                Site.CROPS, Site.FIELD),
        FISH("钓鱼|垂钓|捕鱼|钓一|钓几|钓点|钓上|钓些",
                "fish(?:ing)?|angling", Site.WATER),
        HORSES("马匹|马儿|骑马|喂马|马厩|牧马", "horses?|stables?|horseback riding", Site.HORSE, Site.STABLE),
        CRAFT("手艺|锻造|工坊|制作工具|打铁", "craft(?:ing)?|smithing|forge", Site.WORKSHOP),
        OTHER("", "");

        private final Pattern words;
        private final List<Site> subjects;

        Interest(String zh, String en, Site... sites) {
            words = Pattern.compile(zh + "|\\b(?:" + en + ")\\b");
            subjects = List.of(sites);
        }

        boolean accepts(Site site) { return subjects.contains(site); }
    }

    private static final Pattern CLAUSE = Pattern.compile("[，,。.;；!?！？]|但是|不过|而是|\\b(?:but|instead)\\b");
    private static final Pattern NEGATIVE = Pattern.compile(
            "不想|不去|不要|不打算|不愿|别去|放弃|避免|没兴趣|不再|拒绝|不喜欢|不需要|"
                    + "\\b(?:not|no|never|avoid|stop|skip|without|hate|don't|don’t|can't|can’t|won't|won’t)\\b");
    private static final Pattern TRAVEL = Pattern.compile(
            "(?:去|到|拜访|前往|参观|造访|回|\\b(?:visit|to|towards?|reach)\\s*)$");

    private static boolean contains(String text, String phrase, boolean requireTravel) {
        if (phrase.isBlank()) return false;
        for (int i = text.indexOf(phrase); i >= 0; i = text.indexOf(phrase, i + 1)) {
            int end = i + phrase.length();
            if (i > 0 && latin(text.charAt(i - 1)) && latin(phrase.charAt(0))
                    || end < text.length() && latin(text.charAt(end)) && latin(phrase.charAt(phrase.length() - 1))) continue;
            if (!requireTravel || TRAVEL.matcher(text.substring(0, i).stripTrailing()).find()) return true;
        }
        return false;
    }

    private static boolean latin(char c) { return c >= 'a' && c <= 'z' || c >= '0' && c <= '9'; }

    static DestinationMatch match(String desire, Destination place) {
        for (String clause : CLAUSE.split(desire.toLowerCase(Locale.ROOT))) {
            if (clause.isBlank() || NEGATIVE.matcher(clause).find()) continue;
            boolean named = contains(clause, place.name().toLowerCase(Locale.ROOT), true);
            for (var tag : place.activities()) {
                String activity = tag.toLowerCase(Locale.ROOT);
                for (var topic : Interest.values()) {
                    if (topic != Interest.OTHER && topic.words.matcher(activity).find() && topic.words.matcher(clause).find())
                        return new DestinationMatch(place, tag, topic, named, desire);
                }
                if (contains(clause, activity, false)) return new DestinationMatch(place, tag, Interest.OTHER, named, desire);
            }
            if (named) return new DestinationMatch(place, "", Interest.OTHER, true, desire);
        }
        return null;
    }
}
