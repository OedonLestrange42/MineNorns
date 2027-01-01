package dev.minenorns;

import dev.minenorns.model.Landmark;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;

import java.util.Comparator;
import java.util.Locale;
import java.util.regex.Pattern;

/** Short factual questions about named places work offline too. No coordinates
 * from the editor or truth inferred from a visitor's words enter the model. */
final class PlaceTalk {
    private static final Pattern QUESTION = Pattern.compile(
            "听过|听说|认识|知道|了解|记得|怎么去|怎么走|在哪|哪边|位置|指路|路线|问路|多远|方向|"
            + "谁告诉|谁说|问谁|怎么得知|打听|哪里|哪儿|哪个地方|什么地方|带路|去过|来过|能去|能做|可以做|有什么|"
            + "\\b(?:directions?|way to|how (?:do|can|far)|where|know|heard|visited|who told|remember|been to|what can)\\b");
    private static final Pattern SOURCE = Pattern.compile(
            "谁告诉|谁说|问谁|怎么知道|怎么得知|打听|谁指|who told|how (?:do you know|did you learn)");
    private static final Pattern HERE = Pattern.compile("那里|那儿|那边|那个地方|怎么去|怎么走|多远|怎么知道|谁告诉|怎么得知|谁指|\\b(?:there|that place|who told)\\b");
    private static final String[] ZH = {"东", "东南", "南", "西南", "西", "西北", "北", "东北"};
    private static final String[] EN = {"east", "southeast", "south", "southwest", "west", "northwest", "north", "northeast"};

    private PlaceTalk() {}

    static String reply(WorldAtlas atlas, Norn npc, Point here, String words, String previous) {
        String q = words.toLowerCase(Locale.ROOT);
        if (!QUESTION.matcher(q).find()) return null;
        boolean zh = q.codePoints().anyMatch(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.HAN);
        var view = atlas.editor(npc.id());
        Landmark pin = find(view.places(), q);
        if (pin == null && HERE.matcher(q).find()) pin = find(view.places(), previous.toLowerCase(Locale.ROOT));
        if (pin == null && q.matches(".*(?:哪里|哪儿|哪个地方|什么地方|where).*")) {
            // Use activities even when only the name of a suitable place is known.
            pin = view.places().stream()
                    .filter(p -> p.activities().stream().anyMatch(tag -> q.contains(tag.toLowerCase(Locale.ROOT))))
                    .min(Comparator.comparingDouble(p -> p.known() ? p.point().distance(here) : Double.POSITIVE_INFINITY))
                    .orElse(null);
        }
        if (pin == null) {
            for (var s : npc.route()) if (!s.place().isBlank() && q.contains(s.place().toLowerCase(Locale.ROOT)))
                return directions(s.place(), here, s.point(), zh);
            if (q.matches(".*(?:你[的]?家(?!人)|your home).*"))
                return directions(zh ? "我家" : "My home", here, npc.home(), zh);
            return null;
        }
        String name = pin.name();
        if (!pin.activities().isEmpty() && q.matches(".*(?:能做|可以做|有什么|what can).*"))
            return zh ? "听说在" + name + "可以" + String.join("、", pin.activities()) + "。"
                    : "I've heard you can go to " + name + " for " + String.join(", ", pin.activities()) + ".";
        if (!pin.known()) return zh ? "我听说过" + name + "，还不知道怎么走，得找人打听一下。"
                : "I've heard of " + name + ", but I'd have to ask someone how to get there.";
        if (SOURCE.matcher(q).find()) {
            return switch (atlas.source(npc.id(), pin.id())) {
                case VILLAGER -> zh ? "我向村民问过路，知道怎么去" + name + "了。"
                        : "A villager told me the way to " + name + ".";
                case RESIDENT -> zh ? "我找这里的居民打听过怎么去" + name + "。"
                        : "A local told me the way to " + name + ".";
                case DISCOVERY -> zh ? "我是自己走到" + name + "才认得路的。" : "I found " + name + " on my own.";
                case EDITOR -> zh ? "我记得去" + name + "的路。" : "I remember the way to " + name + ".";
            };
        }
        if (q.matches(".*(?:去过|来过|visited|been to).*")) {
            boolean seen = atlas.visited(npc.id(), pin.id());
            if (!seen) return zh ? "我知道怎么去" + name + "，但不记得自己去过。"
                    : "I know the way to " + name + " but can't say for sure I've been there.";
            return zh ? "我去过" + name + "。" : "I've been to " + name + ".";
        }
        if (pin.link() == Landmark.Link.HOME && (q.contains("知道") || q.contains("听说") || q.contains("know")))
            return zh ? name + "就是我家呀。" : name + " is my home.";
        return directions(name, here, pin.point(), zh);
    }

    private static Landmark find(java.util.List<Landmark> pins, String words) {
        String compact = words.replace(" ", "");
        return pins.stream().filter(p -> compact.contains(p.name().toLowerCase(Locale.ROOT).replace(" ", "")))
                .max(Comparator.comparingInt(p -> p.name().length())).orElse(null);
    }

    private static String directions(String name, Point from, Point to, boolean zh) {
        int x = to.x() - from.x(), z = to.z() - from.z(), y = to.y() - from.y();
        long blocks = Math.round(Math.hypot(x, z));
        if (blocks <= 2 && Math.abs(y) <= 2)
            return zh ? name + "就在这儿。" : name + " is right here.";
        String up = y > 2 ? (zh ? "，还要往上走" : ", uphill") :
                y < -2 ? (zh ? "，还要往下走" : ", downhill") : "";
        int side = Math.floorMod((int)Math.round(Math.atan2(z, x) * 4 / Math.PI), 8);
        if (blocks <= 2) return zh ? name + "就在这附近" + up + "。" : name + " is nearby" + up + ".";
        return zh ? name + "在这儿的" + ZH[side] + "边，大概" + blocks + "格" + up + "。"
                : name + " is about " + blocks + " blocks " + EN[side] + " of here" + up + ".";
    }
}
