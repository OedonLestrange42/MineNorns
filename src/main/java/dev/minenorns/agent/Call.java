package dev.minenorns.agent;

import dev.minenorns.model.Point;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Direct, low-risk requests in player chat. Never parse model output as an instruction. */
public record Call(boolean group, Action action) {
    public enum Action { TALK, GATHER, WAIT, RELEASE, NEGATIVE }

    private static final Pattern GROUP = Pattern.compile(
            "^(?:hey |hi |hello |okay |ok |listen )?(?:you guys|guys|everyone|everybody|all of you|folks|"
            + "friends|you all|y'all|all|team|people|gang|lads|伙伴们|各位|大家伙|大家|你们|所有人|大伙)"
            + "(?= |$|\\p{IsHan}) *");
    private static final Pattern NEGATION = Pattern.compile(
            "\\b(?:not|never|dont|don't|shouldn't|can't|won't|no)\\b|不要|别|不用|不许|不必");
    private static final Pattern MOVE_WORD = Pattern.compile(
            "\\b(?:gather|gether|come|approach|move|follow|walk|wait|stop|stay)\\b|集合|过来|跟随|走|停|靠近");

    public static Call parse(String text, String name) {
        String words = normalize(text);
        var prefix = GROUP.matcher(words);
        boolean group = prefix.find();
        if (group) words = words.substring(prefix.end());
        else if (name != null && !name.isBlank()) {
            String n = normalize(name);
            String names = Pattern.quote(n);
            for (String part : n.split(" ")) if (part.length() >= 4) names += "|" + Pattern.quote(part);
            words = words.replaceFirst("^(?:hey |hi |hello )?(?:" + names + ")(?: |$|(?=\\p{IsHan}))", "")
                    .replaceFirst(" (?:" + names + ")$", "");
        }
        if (NEGATION.matcher(words).find() && MOVE_WORD.matcher(words).find())
            return new Call(group, Action.NEGATIVE);
        words = words.replaceFirst("^(?:(?:please|can you|could you|would you|will you|let's|now) )+", "")
                .replaceFirst(" (?:please|now|right now|for a moment)$", "").replaceFirst("^请 *", "");
        if (words.matches("(?:gather|gether)(?: (?:around|round|up|here|together|over here|by me|near me))?(?: (?:me|here))?"
                + "|集合|集合到我这里|围过来|靠拢"))
            return new Call(group || name == null, Action.GATHER);
        if (words.matches("(?:come|walk|move|head)(?: over)? (?:here|to me|closer|near me|this way|around me)"
                + "|come over|come|approach me|over here|join me|过来|过来一下|到我身边来|来我这里|来我这儿|到我这来|靠近我"))
            return new Call(group, Action.GATHER);
        if (words.matches("wait(?: here| there)?|stay(?: here| there| put)?|hold (?:still|position)|stop (?:moving|walking|wandering)"
                + "|站住|等我|等一下|在这等|别动|停下") || group && words.equals("stop"))
            return new Call(group, Action.WAIT);
        if (words.matches("dismissed|carry on|as you were|go back to work|you can go|resume|解散|继续|散了吧"))
            return new Call(group, Action.RELEASE);
        return new Call(group, Action.TALK);
    }

    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replace('’', '\'')
                .replaceAll("[^\\p{L}\\p{N}_']+", " ").strip();
    }

    /** Positions around the caller, closest approach first. The server checks ground and path. */
    public static List<Point> spots(Point caller, Point from) {
        var points = new ArrayList<Point>();
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            if (x == 0 && z == 0 || x * x + z * z > 5) continue;
            for (int y : new int[]{0, 1, -1})
                points.add(new Point(caller.x() + x, caller.y() + y, caller.z() + z));
        }
        points.sort(Comparator.comparingDouble(p -> from.distance(p) + 1.5 * Math.abs(p.y() - caller.y())));
        return points;
    }
}
