package dev.minenorns.agent;

import dev.minenorns.model.Point;
import java.util.List;
import java.util.Locale;

/** A short-lived view of the loaded world. Locations stay on the game side. */
public record Surroundings(boolean sheltered, boolean danger, int animals, List<Place> places) {
    public static final Surroundings EMPTY = new Surroundings(false, false, 0, List.of());

    public enum Site {
        HEARTH("the furnace", "check on cooking", "bread cook baker kitchen 烘焙 面包 厨房"),
        CROPS("ripe crops", "inspect the harvest", "food crops farmer garden harvest 农民 庄稼 收获"),
        STUDY("the books", "study or share stories", "librarian read books stories study 阅读 图书 故事"),
        SHOP("the barrel", "check supplies", "merchant shop trade market supplies 商人 集市 交易"),
        WORKSHOP("the workshop", "inspect the tools", "smith craft build work tools 铁匠 工作 手艺"),
        STABLE("the hay bales", "check on livestock", "rancher horse animals farmer stable 马匹 牧场 马厩"),
        SQUARE("the village bell", "meet neighbours", "friends talk village meet 邻居 村民 朋友"),
        SHELTER("a covered spot", "get out of the rain", "shelter dry rain 避雨 休息"),
        FLOWERS("the flowers", "study the petals", "flowers petals garden paint sketch 花朵 花瓣 花园 野花 写生"),
        TREES("the tree bark", "trace the grain by eye", "trees woods bark draw sketch 树皮 树木 森林 写生"),
        WATER("the water", "watch the surface", "water river reflection paint sketch 水面 河流 倒影 写生"),
        FIELD("growing crops", "check the young plants", "farm crops garden harvest farmer 田地 庄稼 幼苗 农民"),
        HORSE("a horse", "watch the horse", "horse animal ranch stable rancher 马匹 骏马 马儿 牧场"),
        OUTLOOK("the open sky", "look across the landscape", "sky landscape paint sketch horizon 天空 风景 画画 写生 远方");

        public final String label, use;
        private final String interests;
        Site(String label, String use, String interests) {
            this.label = label;
            this.use = use;
            this.interests = interests;
        }
        public boolean matches(String desire) {
            var words = Grounding.terms(interests);
            words.retainAll(Grounding.terms(desire));
            return !words.isEmpty();
        }
    }

    public record Place(Site site, Point source, Point point, int distance) {
        public String key() {
            String key = "explore_" + site.name().toLowerCase(Locale.ROOT);
            if (site != Site.OUTLOOK) return key;
            // Distinct choices without exposing coordinates to the language model.
            if (source.x() != point.x()) return key + (source.x() > point.x() ? "_east" : "_west");
            return key + (source.z() > point.z() ? "_south" : "_north");
        }
        public String label() { return site.label; }
        public String describe() { return label() + " (" + distance + " blocks, " + site.use + ")"; }
    }

    public Surroundings {
        places = List.copyOf(places);
    }

    public String summary() {
        if (this == EMPTY) return "";
        StringBuilder result = new StringBuilder(sheltered ? "Under cover" : "In the open");
        if (danger) result.append(", hostile creature in sight");
        if (animals > 0) result.append(", animals nearby");
        var unique = java.util.EnumSet.noneOf(Site.class);
        int prefix = result.length();
        for (var place : places) if (unique.add(place.site())) result.append(". ").append(place.describe());
        if (result.length() > 260) {
            result.setLength(prefix);
            for (var site : unique) result.append(", ").append(site.label);
        }
        return Context.inline(result.toString(), 260);
    }
}
