package dev.minenorns.model;

/** A purpose for part of the day. A required ritual must have a place to visit. */
public record Ritual(String purpose, When when, Point place, boolean required) {
    public static final int MAX_PURPOSE = 80;

    public enum When {
        ANYTIME, MORNING, AFTERNOON, EVENING, NIGHT;

        /** Minecraft's day starts at dawn, with six in-game hours in each period. */
        public boolean includes(long clock) {
            int tick = Math.floorMod(clock, 24_000);
            return switch (this) {
                case ANYTIME -> true;
                case MORNING -> tick < 6_000;
                case AFTERNOON -> tick >= 6_000 && tick < 12_000;
                case EVENING -> tick >= 12_000 && tick < 18_000;
                case NIGHT -> tick >= 18_000;
            };
        }
    }
}
