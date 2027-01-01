package dev.minenorns.agent;

import dev.minenorns.brain.Brain;
import dev.minenorns.jev.JevClient.Tool;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** Per-character provisions. Counts describe meals, never inventory stacks or loot. */
public final class Appetite {
    public enum Food {
        BREAD("bread", "面包", 50), APPLE("apple", "苹果", 40), CARROT("carrot", "胡萝卜", 30);

        private final String label, chinese;
        private final int nutrition;
        private final Tool tool;

        Food(String label, String chinese, int nutrition) {
            this.label = label;
            this.chinese = chinese;
            this.nutrition = nutrition;
            this.tool = new Tool("eat_" + label, "Eat " + label + " from my provisions. Relieves "
                    + nutrition + " hunger.");
        }

        public static Food forTool(String key) {
            for (var food : values()) if (food.tool.name().equals(key)) return food;
            return null;
        }
    }

    public record Snapshot(int hunger, long day, long sampled, long nextMeal, Food last, Map<Food, Integer> stock) {}

    private static final int HUNGRY = 45;
    private static final int SAMPLE = 200;
    private static final int DAILY = 2;
    private static final int CAPACITY = 4;
    private final EnumMap<Food, Integer> stock = new EnumMap<>(Food.class);
    private final Runnable dirty;
    private int hunger;
    private long day = Long.MIN_VALUE, sampled = Long.MIN_VALUE, now, nextMeal;
    private Food last;

    public Appetite(Snapshot saved, Runnable dirty) {
        this.dirty = dirty;
        if (saved == null) {
            hunger = ThreadLocalRandom.current().nextInt(25, HUNGRY);
        } else {
            hunger = Math.clamp(saved.hunger(), 0, 100);
            day = saved.day();
            sampled = now = saved.sampled();
            nextMeal = saved.nextMeal();
            last = saved.last();
        }
        for (Food food : Food.values()) {
            Integer count = saved == null || saved.stock() == null ? null : saved.stock().get(food);
            stock.put(food, count == null ? DAILY : Math.clamp(count, 0, CAPACITY));
        }
    }

    public Snapshot snapshot() {
        return new Snapshot(hunger, day, sampled, nextMeal, last, Map.copyOf(stock));
    }

    public int hunger() { return hunger; }

    public void tick(long now, boolean exertion) {
        tick(now, now, exertion);
    }

    /** Sleeping advances the daylight clock. Only time spent simulating consumes energy. */
    public void tick(long now, long daylight, boolean exertion) {
        this.now = now;
        long today = Math.floorDiv(daylight, Brain.DAY_TICKS);
        if (today > day) {
            day = today;
            stock.replaceAll((food, count) -> Math.max(DAILY, count));
            dirty.run();
        }
        if (sampled == Long.MIN_VALUE || now < sampled) sampled = now;
        if (now - sampled < SAMPLE) return;
        sampled = now;
        if (hunger < 100) {
            hunger = Math.min(100, hunger + (exertion ? 2 : 1));
            dirty.run();
        }
    }

    public boolean offer(Food food) {
        if (food == null || stock.get(food) >= CAPACITY) return false;
        stock.put(food, stock.get(food) + 1);
        dirty.run();
        return true;
    }

    public List<Tool> options() {
        if (hunger < HUNGRY || now < nextMeal) return List.of();
        return stock.keySet().stream().filter(food -> stock.get(food) > 0).map(food -> food.tool).toList();
    }

    /** Offline preference uses authored tastes, appetite and variety. */
    public String prefer(String goal, String backstory) {
        if (hunger < HUNGRY || now < nextMeal) return "";
        String tastes = (goal + " " + backstory).toLowerCase(Locale.ROOT);
        String choice = "";
        int best = Integer.MIN_VALUE;
        for (Food food : Food.values()) {
            if (stock.get(food) == 0) continue;
            int score = -Math.abs(hunger - 15 - food.nutrition);
            if (tastes.contains(food.label) || tastes.contains(food.chinese)) score += 24;
            if (last == food) score -= 12;
            if (stock.get(food) > DAILY) score += 10;
            if (score > best) {
                best = score;
                choice = food.tool.name();
            }
        }
        return choice;
    }

    /** Recheck every condition on the simulation thread when a decision returns. */
    public boolean eat(String key, long now) {
        Food food = Food.forTool(key);
        if (food == null || hunger < HUNGRY || now < nextMeal || stock.get(food) == 0) return false;
        stock.put(food, stock.get(food) - 1);
        hunger = Math.max(0, hunger - food.nutrition);
        nextMeal = now + 400;
        last = food;
        dirty.run();
        return true;
    }

    public String describe() {
        String need = hunger >= 75 ? "very hungry" : hunger >= HUNGRY ? "hungry" : "satisfied";
        return need + " (" + hunger + "/100 hunger)" + (last == null ? "" : ", last ate " + last.label)
                + (stock.values().stream().allMatch(count -> count == 0) ? ", out of provisions" : "");
    }
}
