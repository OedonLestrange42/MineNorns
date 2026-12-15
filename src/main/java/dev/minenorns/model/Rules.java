package dev.minenorns.model;

import java.util.Set;
import java.util.regex.Pattern;

/** Shared preflight. The server separately checks permissions, world bounds and safe placement. */
public final class Rules {
    private static final Set<String> PRESETS = Set.of(
            "steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny", "zuri");
    private static final Pattern PLAYER = Pattern.compile("@[a-zA-Z0-9_]{1,16}");
    private static final Pattern TEXTURE =
            Pattern.compile("[a-z0-9_-][a-z0-9_.-]*:textures/[a-z0-9_./-]+\\.png");
    private static final String INVALID = "minenorns.msg.invalid";

    private Rules() {}

    public static String validate(Norn norn) {
        if (norn == null || norn.id() == null || !text(norn.name(), 40) || !text(norn.gender(), 24)
                || norn.home() == null || norn.tolerance() < 2 || norn.tolerance() > 128
                || norn.route().size() > 32 || norn.dialogue().size() > 16
                || norn.dialogue().stream().anyMatch(line -> !text(line, 200))
                || (!norn.backstory().isEmpty() && !text(norn.backstory(), 200))) return INVALID;
        String skin = norn.skin();
        if (!text(skin, 128) || !(PRESETS.contains(skin) || PLAYER.matcher(skin).matches()
                || (TEXTURE.matcher(skin).matches() && !skin.contains("..")
                && !skin.contains("//") && !skin.contains("/./")))) return "minenorns.msg.skin";
        int last = -1;
        for (Stop stop : norn.route()) {
            if (stop.point() == null || stop.tick() <= last || stop.tick() >= 24_000) return "minenorns.msg.route";
            last = stop.tick();
        }
        Excursion event = norn.event();
        if (event == null || event.destination() == null || event.tick() < 0 || event.tick() >= 24_000
                || event.radius() < 0 || event.radius() > 128 || event.stay() < 0 || event.stay() > 24_000)
            return INVALID;
        return Scripts.validate(norn.tree());
    }

    static boolean text(String value, int limit) {
        return value != null && !value.isBlank() && value.length() <= limit
                && value.codePoints().noneMatch(c -> Character.isISOControl(c) || c == 0xA7
                        || c == 0x2028 || c == 0x2029 || Character.getType(c) == Character.SURROGATE);
    }
}
