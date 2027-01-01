package dev.minenorns.model;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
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
            if (stop.point() == null || stop.tick() <= last || stop.tick() >= 24_000
                    || !stop.place().isEmpty() && !text(stop.place(), 24)) return "minenorns.msg.route";
            last = stop.tick();
        }
        Excursion event = norn.event();
        if (event == null || event.destination() == null || event.tick() < 0 || event.tick() >= 24_000
                || event.radius() < 0 || event.radius() > 128 || event.stay() < 0 || event.stay() > 24_000)
            return INVALID;
        Life life = norn.life();
        if (!life.goal().isEmpty() && !text(life.goal(), Life.MAX_GOAL)
                || !life.boundary().isEmpty() && !text(life.boundary(), Life.MAX_BOUNDARY)
                || life.rituals().size() > Life.MAX_RITUALS) return "minenorns.msg.life";
        for (Ritual ritual : life.rituals()) {
            if (!text(ritual.purpose(), Ritual.MAX_PURPOSE) || ritual.when() == null
                    || ritual.required() && ritual.place() == null) return "minenorns.msg.life";
        }
        return Scripts.validate(norn.tree());
    }

    /** A world pin may bind to exactly one authored location in this profile. */
    public static boolean validAtlas(Atlas atlas, Norn profile) {
        if (atlas == null || atlas.revision() < 0 || atlas.places().size() > Atlas.LIMIT) return false;
        var ids = new HashSet<UUID>();
        var names = new HashSet<String>();
        boolean home = false;
        for (var pin : atlas.places()) {
            if (pin.id() == null || !ids.add(pin.id()) || pin.point() == null || pin.link() == null
                    || !text(pin.name(), 24) || !pin.name().equals(pin.name().strip())
                    || !names.add(pin.name().toLowerCase(Locale.ROOT)) || pin.activities().size() > 4
                    || pin.activities().stream().anyMatch(a -> !text(a, 16) || !a.equals(a.strip()))
                    || pin.activities().stream().map(a -> a.toLowerCase(Locale.ROOT)).distinct().count() != pin.activities().size()
                    || pin.known() && profile == null || !pin.known() && pin.link() != Landmark.Link.NONE) return false;
            if (pin.link() == Landmark.Link.HOME) {
                if (home || !pin.point().equals(profile.home())) return false;
                home = true;
            }
            if (pin.link() == Landmark.Link.MEMORY && profile.route().stream().noneMatch(
                    r -> r.place().equals(pin.name()) && r.point().equals(pin.point()))) return false;
        }
        return true;
    }

    static boolean text(String value, int limit) {
        return value != null && !value.isBlank() && value.length() <= limit
                && value.codePoints().noneMatch(c -> Character.isISOControl(c) || c == 0xA7
                        || c == 0x2028 || c == 0x2029 || Character.getType(c) == Character.SURROGATE);
    }
}
