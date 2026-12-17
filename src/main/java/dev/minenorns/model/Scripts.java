package dev.minenorns.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Common vocabulary and structural rules for both the visual editor and the server. */
public final class Scripts {
    public static final int MAX_NODES = 48;
    public static final int MAX_DEPTH = 5;
    public static final int DEFAULT_LISTEN_RADIUS = 12;
    public static final List<String> KINDS = List.of("selector", "priority", "sequence", "choose",
            "nearby", "rain", "sense", "heard", "player_item", "cooldown", "after", "before",
            "walk", "home", "wait", "listen", "wander", "say", "reply", "hold", "drop", "emote", "mount", "dismount", "routine");
    private static final Set<String> EMOTES = Set.of("swing", "face", "crouch", "stand", "approach");

    public record ListenSpec(List<Integer> lines, int radius) {}

    private Scripts() {}

    public static boolean branch(String kind) {
        return "selector".equals(kind) || "priority".equals(kind) || "sequence".equals(kind) || "choose".equals(kind);
    }

    public static boolean hasText(String kind) {
        return "selector".equals(kind) || "priority".equals(kind) || "sequence".equals(kind) || "choose".equals(kind)
                || "sense".equals(kind) || "heard".equals(kind) || "player_item".equals(kind)
                || "cooldown".equals(kind) || "listen".equals(kind)
                || "hold".equals(kind) || "drop".equals(kind) || "emote".equals(kind);
    }

    public static int min(String kind) {
        return switch (kind) {
            case "nearby", "wait", "wander", "say", "sense", "heard", "player_item", "mount", "cooldown" -> 1;
            case "listen" -> 20;
            default -> 0;
        };
    }

    public static int max(String kind) {
        return switch (kind) {
            case "nearby" -> 128;
            case "after", "before" -> 23_999;
            case "wait", "wander", "emote", "cooldown" -> 24_000;
            case "say" -> 16;
            case "choose" -> 100;
            case "sense" -> 99;
            case "heard", "listen" -> 6_000;
            case "player_item", "mount" -> 32;
            default -> 0;
        };
    }

    public static ScriptNode create(String kind, int depth, Point here) {
        int value = switch (kind) {
            case "nearby", "player_item" -> 8;
            case "after", "before" -> 12_000;
            case "wait", "wander" -> 200;
            case "listen" -> 400;
            case "cooldown" -> 1_200;
            case "say" -> 1;
            case "choose" -> 25;
            case "sense" -> 60;
            case "heard" -> 600;
            case "mount" -> 6;
            default -> 0;
        };
        return new ScriptNode(kind, depth, value, "walk".equals(kind) ? here : null, "");
    }

    /**
     * Parses a listen spec of the form "[line1,line2,...][@radius]".
     * Returns null when malformed.
     */
    public static ListenSpec parseListen(String text) {
        if (text == null || text.isBlank()) return new ListenSpec(List.of(), DEFAULT_LISTEN_RADIUS);
        String trimmed = text.strip();
        int at = trimmed.indexOf('@');
        if (at >= 0 && trimmed.indexOf('@', at + 1) >= 0) return null;
        String linesPart = (at >= 0 ? trimmed.substring(0, at) : trimmed).strip();
        int radius = DEFAULT_LISTEN_RADIUS;
        if (at >= 0) {
            String radiusPart = trimmed.substring(at + 1).strip();
            if (radiusPart.isEmpty()) return null;
            try {
                radius = Integer.parseInt(radiusPart);
            } catch (NumberFormatException ex) {
                return null;
            }
            if (radius < 1 || radius > 128) return null;
        }
        if (linesPart.isEmpty()) return new ListenSpec(List.of(), radius);
        String[] parts = linesPart.split(",", -1);
        List<Integer> lines = new ArrayList<>(parts.length);
        for (String part : parts) {
            String token = part.strip();
            if (token.isEmpty()) return null;
            int line;
            try {
                line = Integer.parseInt(token);
            } catch (NumberFormatException ex) {
                return null;
            }
            if (line < 1 || line > 16) return null;
            lines.add(line);
        }
        return new ListenSpec(List.copyOf(lines), radius);
    }

    /**
     * Parses an optional walk-away reset radius for cooldown nodes.
     * Blank means 0 (timed only); returns -1 when invalid.
     */
    public static int parseCooldownRadius(String text) {
        if (text == null || text.isBlank()) return 0;
        try {
            int radius = Integer.parseInt(text.strip());
            return radius >= 1 && radius <= 128 ? radius : -1;
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    public static List<ScriptNode> example(Point here) {
        return List.of(create("selector", 0, here), create("sequence", 1, here),
                create("nearby", 2, here), create("say", 2, here), create("wait", 2, here),
                create("routine", 1, here));
    }

    /** Exclusive end of a contiguous subtree. No pointers or edges can reference other NPCs. */
    public static int end(List<ScriptNode> tree, int index) {
        int depth = tree.get(index).depth();
        int cursor = index + 1;
        while (cursor < tree.size() && tree.get(cursor).depth() > depth) cursor++;
        return cursor;
    }

    public static String validate(List<ScriptNode> tree) {
        final String invalid = "minenorns.msg.tree";
        if (tree.size() > MAX_NODES) return invalid;
        for (int i = 0; i < tree.size(); i++) {
            ScriptNode node = tree.get(i);
            String kind = node.kind();
            int depth = node.depth();
            String text = node.text();
            boolean textRequired = "sense".equals(kind) || "player_item".equals(kind)
                    || "hold".equals(kind) || "drop".equals(kind) || "emote".equals(kind);
            if (kind == null || !KINDS.contains(kind) || depth < 0 || depth > MAX_DEPTH
                    || node.value() < min(kind) || node.value() > max(kind)
                    || kind.equals("walk") != (node.point() != null)
                    || (!hasText(kind) && !text.isEmpty())
                    || (hasText(kind) && !text.isEmpty() && !Rules.text(text, 120))
                    || (textRequired && !Rules.text(text, 120))
                    || ("emote".equals(kind) && !EMOTES.contains(text.toLowerCase(Locale.ROOT)))
                    || ("listen".equals(kind) && parseListen(text) == null)
                    || ("cooldown".equals(kind) && parseCooldownRadius(text) < 0)) return invalid;
            if (i == 0) {
                if (depth != 0 || !branch(kind)) return invalid;
            } else {
                ScriptNode previous = tree.get(i - 1);
                if (depth == 0 || depth > previous.depth() + 1
                        || depth > previous.depth() && !branch(previous.kind())) return invalid;
            }
            if (branch(kind) && (i + 1 == tree.size() || tree.get(i + 1).depth() <= depth))
                return "minenorns.msg.emptyBranch";
        }
        return "";
    }
}
