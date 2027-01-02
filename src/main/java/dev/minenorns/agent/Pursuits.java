package dev.minenorns.agent;

import dev.minenorns.agent.Agent.Scene;
import dev.minenorns.agent.Surroundings.Place;
import dev.minenorns.agent.Surroundings.Site;
import dev.minenorns.model.NetworkView;
import dev.minenorns.model.Norn;
import dev.minenorns.model.Point;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/**
 * Intrinsic bids for the graph's EXPLORE channel. A project is only committed
 * after winning. The notebook records attended subjects, never imagined events.
 * Timers use simulation ticks, so a clock jump cannot finish a piece of work.
 */
public final class Pursuits {
    public enum Kind { SKETCH, CROPS, BOOKS, HORSE, SCOUT, CRAFT }
    public record Note(Place place, long tick, long day, boolean rain, boolean surveyingWater) {}
    public record Snapshot(Place current, int effort, List<Note> notes, long socialUntil, List<Note> study,
                           Site interruptedAtBedtime, Deeds.Snapshot deeds, boolean surveyingWater) {}
    record Bid(Place place, double drive, double novelty) {}

    private static final int CAPACITY = 16;
    private final List<Note> notes = new ArrayList<>();
    // A slower project survives unrelated errands and nights. One study compares
    // three distinct subjects or changes of light, selected by the agent itself.
    private final List<Note> study = new ArrayList<>();
    private final Runnable dirty;
    private final Deeds deeds;
    private final String interests;
    private Place current, failed;
    private Site interruptedAtBedtime;
    private int effort;
    private boolean observing, surveyingWater;
    private long retryAfter, socialUntil;
    private Bid bid;

    Pursuits(Norn npc, Snapshot saved, Runnable dirty) {
        this.dirty = dirty;
        deeds = new Deeds(saved == null ? null : saved.deeds(), dirty);
        interests = npc.life().goal() + " " + npc.backstory();
        if (saved == null) return;
        if (valid(saved.current()) && Agent.inside(npc, 0, saved.current().point())) {
            current = saved.current();
            effort = Math.clamp(saved.effort(), 0, duration(current) - 1);
            surveyingWater = saved.surveyingWater() && current.site() == Site.WATER;
        }
        if (saved.notes() != null) saved.notes().stream()
                .filter(n -> n != null && valid(n.place())).limit(CAPACITY).forEach(notes::add);
        if (saved.study() != null) saved.study().stream()
                .filter(n -> n != null && valid(n.place())).limit(3).forEach(study::add);
        socialUntil = saved.socialUntil();
        interruptedAtBedtime = saved.interruptedAtBedtime();
    }

    private static boolean valid(Place p) {
        return p != null && p.site() != null && p.source() != null && p.point() != null
                && p.distance() >= 0 && p.distance() <= 32 && p.source().distance(p.point()) <= 2;
    }

    Deeds deeds() { return deeds; }
    Snapshot snapshot() {
        return new Snapshot(current, effort, List.copyOf(notes), socialUntil, List.copyOf(study), interruptedAtBedtime,
                deeds.snapshot(), active() && surveyingWater);
    }
    void bedtime() {
        interruptedAtBedtime = active() ? current.site() : null;
        dirty.run();
    }
    String interrupted(boolean zh) {
        if (interruptedAtBedtime == null) return "";
        return (zh ? "上次睡前没做完的事是" : "Unfinished when I went to sleep: ")
                + describe(interruptedAtBedtime, zh);
    }
    void reset() {
        deeds.forget();
        notes.clear();
        study.clear();
        current = failed = null;
        interruptedAtBedtime = null;
        bid = null;
        effort = 0;
        observing = surveyingWater = false;
        socialUntil = retryAfter = 0;
        dirty.run();
    }
    boolean active() { return current != null; }
    boolean observing() { return observing; }
    void pause() { observing = false; }
    /** Retire the active task without erasing the notebook, supplies or completed deeds. */
    void leaveProject() {
        current = null;
        bid = null;
        effort = 0;
        observing = surveyingWater = false;
    }
    void contact(long now) { socialUntil = now + 1200; dirty.run(); }
    double solitude(long now) {
        return Math.min(1, Math.clamp((socialUntil - now) / 1200., 0, 1) + (active() ? .4 : 0));
    }
    double drive() { return bid == null ? 0 : bid.drive(); }
    double novelty() { return bid == null ? 0 : bid.novelty(); }
    double focus() { return active() ? .5 + .5 * effort / duration(current) : 0; }

    static Kind kind(Site site) {
        return switch (site) {
            case FLOWERS, TREES, WATER -> Kind.SKETCH;
            case CROPS, FIELD -> Kind.CROPS;
            case STUDY -> Kind.BOOKS;
            case HORSE, STABLE -> Kind.HORSE;
            case SHOP, WORKSHOP, HEARTH -> Kind.CRAFT;
            default -> Kind.SCOUT;
        };
    }

    private static int duration(Place p) {
        return switch (kind(p.site())) {
            case BOOKS, SKETCH -> 360;
            case CROPS, CRAFT -> 250;
            case HORSE -> 220;
            case SCOUT -> 170;
        };
    }

    private double since(Site site, long now, boolean sameInterest) {
        for (Note n : notes.reversed()) {
            Site previous = n.place().site();
            if (sameInterest ? kind(previous) == kind(site) : previous == site)
                return Math.clamp((now - n.tick()) / (sameInterest ? 1500. : 2400.), 0, 1);
        }
        return 1;
    }

    private enum Theme {
        LANDSCAPE("compare the same landscape from different angles or in different light",
                "想从不同角度、不同光线里找出最值得画的一景"),
        RANCH("compare signs of how the ranch is doing before deciding what needs attention",
                "想从马匹、草料和庄稼的变化里看出牧场哪里需要照应"),
        VILLAGE("notice the little details of daily life that give the village its character",
                "想找出村里最能表现日常生活的几个细节");
        final String en, zh;
        Theme(String en, String zh) { this.en = en; this.zh = zh; }
    }

    private static Theme theme(Place p) {
        return switch (p.site()) {
            case FLOWERS, TREES, OUTLOOK, WATER -> Theme.LANDSCAPE;
            case FIELD, CROPS, STABLE, HORSE -> Theme.RANCH;
            default -> Theme.VILLAGE;
        };
    }

    private boolean contributes(Place p, Scene s) {
        if (study.isEmpty()) return true;
        if (theme(study.getFirst().place()) != theme(p)) return false;
        return study.stream().noneMatch(n -> n.place().site() == p.site()
                && n.place().point().distance(p.point()) < 4 && n.rain() == s.rain()
                && n.day() == Math.floorDiv(s.clock(), 24000));
    }

    String motive(boolean zh) {
        if (study.isEmpty() && !active()) return "";
        Theme t = theme(study.isEmpty() ? current : study.getFirst().place());
        boolean done = study.size() == 3;
        String subjects = String.join(zh ? "、" : ", ", study.stream().map(n -> subject(n.place(), zh)).toList());
        return (zh ? t.zh + (done ? "，已经凑齐三次观察" : "，还想多比较") : t.en + (done ? " (complete)" : " (ongoing)"))
                + (subjects.isBlank() ? "" : " — " + subjects);
    }

    /** Interest satiates after a real observation and rebuilds while pursuing other things. */
    Place propose(Scene s, Agent a, Predicate<Place> available) {
        bid = null;
        if (active()) {
            // Remember the way back even if a wall now obscures the subject.
            // The body still validates every movement and rechecks on arrival.
            bid = new Bid(current, .92, since(current.site(), s.now(), false));
            return current;
        }
        double best = 0;
        for (Place p : a.surroundings().places()) {
            Site site = p.site();
            if (s.now() < retryAfter && failed != null && failed.source().equals(p.source())) continue;
            if (site == Site.SHELTER && (!s.rain() || a.surroundings().sheltered())) continue;
            double novelty = since(site, s.now(), false);
            double urge = since(site, s.now(), true);
            boolean shelter = site == Site.SHELTER;
            if (!shelter && novelty < (site == Site.OUTLOOK ? .08 : .22)) continue;
            double interest = site.matches(interests) ? .24 : 0;
            interest += deeds.incentive(site, s);
            if (!study.isEmpty() && study.size() < 3 && contributes(p, s)) interest += .20;
            double context = switch (kind(site)) {
                case SKETCH, BOOKS -> a.traits().curiosity() / 500.;
                case CROPS -> a.appetite().hunger() / 400.;
                case HORSE -> Math.min(.22, a.surroundings().animals() * .05);
                case SCOUT -> shelter ? .62 : -.09;
                case CRAFT -> .04;
            };
            double drive = Math.clamp(.23 + .57 * urge + interest + context - s.here().distance(p.point()) / 60., .05, 1);
            // New vantage points beat the one just used. Returning in different weather adds information.
            double score = drive + .28 * novelty + .4 * interest;
            if (!notes.isEmpty()) {
                Note last = notes.getLast();
                if (last.place().point().distance(p.point()) < 2) score -= .16;
                if (last.rain() != s.rain() && kind(site) == Kind.SKETCH) score += .15;
            }
            if (score > best && available.test(p)) {
                best = score;
                bid = new Bid(p, drive, novelty);
            }
        }
        return bid == null ? null : bid.place();
    }

    void begin(Place p) {
        if (!p.equals(current)) {
            current = p;
            surveyingWater = false;
            effort = 0;
            dirty.run();
        }
    }

    /** Only an actual, newly inspected subject can turn a trip into a project. */
    void arrive(DestinationMatch trip, Point here, Surroundings view, Predicate<Place> available) {
        if (active() || view.danger()) return;
        view.places().stream().filter(p -> trip.interest().accepts(p.site())
                        && p.source().distance(trip.place().point()) <= 6 && available.test(p))
                .min(Comparator.comparingDouble(p -> here.distance(p.point())))
                .ifPresent(p -> {
                    begin(p);
                    surveyingWater = trip.interest() == DestinationMatch.Interest.FISH;
                });
    }

    boolean surveyingWater() { return active() && surveyingWater; }

    void blocked(long now) {
        if (!active()) return;
        failed = current;
        retryAfter = now + 600;
        current = null;
        effort = 0;
        observing = false;
        dirty.run();
    }

    /** Called once per five-tick body observation, only while facing a validated subject. */
    boolean attend(Scene s) {
        observing = true;
        effort += 5;
        dirty.run();
        if (effort < duration(current)) return false;
        if (notes.size() == CAPACITY) notes.removeFirst();
        Note note = new Note(current, s.now(), Math.floorDiv(s.clock(), 24000), s.rain(), surveyingWater());
        notes.add(note);
        if (!study.isEmpty() && (study.size() == 3 || s.now() - study.getLast().tick() > 6000)) study.clear();
        if (contributes(current, s)) study.add(note);
        current = null;
        effort = 0;
        observing = false;
        return true;
    }

    NetworkView.Project view() {
        if (!active() && notes.isEmpty()) return null;
        Place p = active() ? current : notes.getLast().place();
        boolean survey = active() ? surveyingWater() : notes.getLast().surveyingWater();
        return new NetworkView.Project((survey ? Kind.SCOUT : kind(p.site())).name(),
                !active() ? "COMPLETE" : observing ? "OBSERVE" : "TRAVEL", p.site().name(),
                active() ? effort * 100 / duration(p) : 100);
    }

    private String currentActivity(boolean zh) {
        if (surveyingWater()) return zh ? "观察水面，找个合适的钓点" : "observe the water for a fishing spot";
        return describe(current.site(), zh);
    }
    String purpose() { return active() ? currentActivity(false) : ""; }
    String intention(boolean zh) {
        if (!active()) return "";
        return (zh ? effort == 0 ? "打算" : "还没做完，想继续" : effort == 0 ? "Plan to " : "Not finished, resume ")
                + currentActivity(zh);
    }
    String recent(boolean zh, long day) {
        return String.join(zh ? "；" : ". ", notes.reversed().stream().limit(3).map(n ->
                (zh ? n.day() == day ? "今天" : "前些时候" : n.day() == day ? "Today: " : "Earlier: ")
                        + (n.rain() ? (zh ? "下雨时" : "in rain, ") : "")
                        + (zh ? "观察过" : "I observed ") + subject(n.place(), zh)).toList());
    }

    private static String subject(Place p, boolean zh) {
        if (!zh) return p.label();
        return switch (p.site()) {
            case FLOWERS -> "花瓣的轮廓";
            case TREES -> "树皮的纹路";
            case WATER -> "水面的倒影";
            case CROPS -> "成熟的庄稼";
            case FIELD -> "地里的幼苗";
            case HORSE -> "马匹";
            case STABLE -> "草垛";
            case STUDY -> "书架";
            case SHOP -> "物资桶";
            case HEARTH -> "炉子";
            case WORKSHOP -> "工作台";
            case SQUARE -> "村钟";
            case SHELTER -> "避雨处";
            case OUTLOOK -> "远处的风景";
        };
    }

    static String describe(Site site, boolean zh) {
        if (!zh) return switch (site) {
            case FLOWERS -> "study petal shapes for a sketch";
            case TREES -> "trace the grain of the bark for a sketch";
            case WATER -> "study reflections for a sketch";
            case OUTLOOK -> "find a viewpoint for a landscape";
            case STABLE -> "check the hay for the horses";
            case STUDY -> "look over the books for something to read";
            case SQUARE -> "survey the area around the bell";
            default -> site.use;
        };
        return switch (site) {
            case FLOWERS -> "看清花瓣的轮廓，好画进速写里";
            case TREES -> "琢磨树皮的纹路该怎么画";
            case WATER -> "看水面的倒影，为画画找灵感";
            case CROPS -> "查看已经成熟的庄稼";
            case FIELD -> "看看地里的幼苗长得怎么样";
            case HORSE -> "看看马的精神怎么样";
            case STABLE -> "检查草垛旁的干草够不够用";
            case STUDY -> "在书架前挑本想读的书";
            case SHOP -> "查看放物资的木桶";
            case HEARTH -> "看看炉子那边的情况";
            case WORKSHOP -> "去工作台看看工具";
            case SQUARE -> "看看村钟附近的路";
            case SHELTER -> "找个有遮挡的地方避雨";
            case OUTLOOK -> "找个视野开阔的地方给风景画取景";
        };
    }
}
