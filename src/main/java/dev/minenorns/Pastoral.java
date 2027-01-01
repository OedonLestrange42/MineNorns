package dev.minenorns;

import dev.minenorns.model.Point;

import java.util.Arrays;
import java.util.Random;

/** Original field studies on a 128-pixel square. All inks are vanilla packed
 * map colours (material id * 4 + shade). No textures, fonts or client APIs. */
final class Pastoral {
    enum Subject {
        LANDSCAPE("landscape", "远山的风"), FLOWERS("flowers", "花影"),
        TREES("trees", "树下"), WATER("water", "水光");

        final String key, title;
        Subject(String key, String title) { this.key = key; this.title = title; }
    }

    private static final int PAPER = 58, BUTTER = 10, INK = 188, BARK = 174, OCHRE = 240;
    private static final int EDGE = 128;

    private record Inks(int sky, int air, int haze, int cloud, int light, int peaks, int hills,
                        int pines, int field, int straw, int moss, int leaves, int shade, int lake) {}
    private static final Inks DAY = new Inks(69, 70, 38, 57, PAPER, 157, 93, 244, 6, 9, 109, 5, 111, 94);
    private static final Inks GOLD = new Inks(157, 81, 242, 62, BUTTER, 158, 152, 176, 162, 10, 165, 120, 196, 157);
    private static final Inks RAIN = new Inks(71, 68, 37, 36, 38, 157, 92, 224, 244, 245, 247, 109, 95, 93);
    private static final Inks NIGHT = new Inks(191, 103, 68, 189, 38, 71, 156, 95, 92, 93, 159, 71, 191, 71);

    private final byte[] pixels = new byte[EDGE * EDGE];
    private final Random rng;
    private final Inks ink;
    private final int sun, cottage;

    private Pastoral(Point source, long clock, boolean rain) {
        int hour = Math.floorMod(clock, 24000);
        ink = hour >= 13800 && hour < 22700 ? NIGHT : rain ? RAIN :
                hour < 900 || hour >= 10800 ? GOLD : DAY;
        long day = Math.floorDiv(clock, 24000);
        rng = new Random(day * 982451653L ^ source.x() * 15485863L ^ source.z() * 32452843L ^ source.y());
        sun = between(27, 51);
        cottage = between(69, 90);
    }

    static byte[] paint(Subject subject, Point source, long clock, boolean rain) {
        var study = new Pastoral(source, clock, rain);
        study.compose(subject, rain);
        return study.pixels;
    }

    private int between(int a, int b) { return a + rng.nextInt(b - a + 1); }
    private void dab(int x, int y, int color) {
        if (x >= 0 && x < EDGE && y >= 0 && y < EDGE) pixels[y * EDGE + x] = (byte) color;
    }
    private void band(int left, int right, int y, int color) {
        if (y >= 0 && y < EDGE && right >= 0 && left < EDGE && left <= right)
            Arrays.fill(pixels, y * EDGE + Math.max(0, left), y * EDGE + Math.min(EDGE, right + 1), (byte) color);
    }
    private void line(int ax, int ay, int bx, int by, int color) {
        int n = Math.max(1, Math.max(Math.abs(bx - ax), Math.abs(by - ay)));
        for (int i = 0; i <= n; i++) dab(ax + (bx - ax) * i / n, ay + (by - ay) * i / n, color);
    }
    private void wash(int x, int y, int rx, int ry, int color) {
        for (int i = -ry; i <= ry; i++) {
            int width = (int) Math.round(rx * Math.sqrt(1 - (double) i * i / (ry * ry)));
            band(x - width, x + width, y + i, color);
        }
    }

    private void compose(Subject subject, boolean rain) {
        sky(rain);
        for (int i = 0; i < 12; i++) {
            int x = i * 12 + between(-4, 4), y = between(36, 51);
            for (int j = 0; j < 26; j++) {
                int width = j + between(0, 2), fold = x - j / 3 + between(-1, 1);
                band(x - width, x + width, y + j, ink.peaks);
                band(x - width, fold, y + j, j < 7 ? ink.haze : ink.hills);
            }
        }
        double phase = rng.nextDouble() * 6;
        for (int x = 0; x < EDGE; x++) {
            int ridge = 55 + (int) (6 * Math.sin(x * .062 + phase)) + between(-2, 1);
            line(x, ridge, x, 72, ink.hills);
            line(x, 65 + between(-5, 1), x, 78, ink.pines);
            int meadow = 71 + (int) (4 * Math.sin(x * .055 + .8));
            line(x, meadow, x, 127, ink.field);
            line(x, meadow, x, meadow + 1, ink.straw);
        }
        for (int x = 2; x < EDGE; x += between(4, 10)) {
            int h = between(4, 14);
            for (int j = 0; j < h; j++) band(x - j / 5, x + j / 5, 69 - h + j, ink.pines);
        }
        for (int i = 0; i < 170; i++) {
            int x = between(0, 127);
            band(x, x + between(0, 5), between(75, 105), rng.nextBoolean() ? ink.straw : ink.leaves);
        }
        house(cottage, 73);
        if (subject == Subject.WATER) lake();
        else {
            for (int y = 74; y <= 123; y++) {
                double t = (y - 74) / 49.;
                int x = cottage - 5 - (int) (t * 26 + Math.sin(t * 9) * (4 + t * 12));
                int w = 1 + (int) (14 * t * t);
                band(x - w, x + w + 2, y, ink.moss);
                band(x - w, x + w, y, ink.straw);
                if (y % 4 == 0) band(x, x + w / 2, y, ink == DAY ? OCHRE : ink.leaves);
            }
            fence();
        }
        if (subject == Subject.TREES) {
            oak(10, 98, 59);
            oak(107, 108, 77);
        } else {
            oak(113, subject == Subject.WATER ? 77 : 86, between(30, 42));
            if (subject != Subject.WATER) oak(15, 82, between(17, 26));
        }
        verge(subject);
        if (rain) for (int i = 0; i < 95; i++) {
            int x = between(0, 128), y = between(0, 127);
            line(x, y, x - 1, y + 2, ink.light);
        }
        // Change the direction of the light and the route through the scene together.
        if (rng.nextBoolean()) for (int row = 0; row < EDGE; row++) {
            for (int i = row * EDGE, j = i + EDGE - 1; i < j; i++, j--) {
                byte tmp = pixels[i];
                pixels[i] = pixels[j];
                pixels[j] = tmp;
            }
        }
        // Small handwritten initial.
        line(117, 117, 115, 124, BUTTER);
        line(115, 117, 120, 116, BUTTER);
        line(120, 116, 123, 119, BUTTER);
        line(123, 119, 121, 122, BUTTER);
        line(121, 122, 114, 124, BUTTER);
    }

    private void sky(boolean rain) {
        for (int y = 0; y < 80; y++) {
            int color = y < 16 ? ink.sky : y < 33 ? ink.air : ink.haze;
            band(0, 127, y, color);
            if (y >= 16 && y < 19 || y >= 33 && y < 36)
                for (int x = y % 2; x < EDGE; x += 3) dab(x, y, y < 19 ? ink.sky : ink.air);
        }
        if (ink == NIGHT) for (int i = 0; i < 62; i++) dab(between(0, 127), between(0, 36), PAPER);
        if (!rain) {
            int y = ink == GOLD ? 33 : between(15, 25);
            wash(sun, y, 10, 10, ink.light);
            wash(sun, y, 8, 8, PAPER);
            if (ink == NIGHT) wash(sun + 4, y - 2, 8, 8, ink.air);
        }
        for (int i = 0; i < 9; i++) {
            int x = between(0, 127), y = between(7, 39);
            if (!rain && Math.abs(x - sun) < 14) continue;
            for (int j = 0; j < 6; j++) {
                int cx = x + between(-11, 11), r = between(2, 6);
                wash(cx, y - r / 2, r + 2, r, ink.light);
                wash(cx + 2, y + 1, r + 3, Math.max(1, r / 2), ink.cloud);
            }
            band(x - 17, x + 23, y + 2, ink.cloud);
        }
        if (!rain && ink != NIGHT) for (int i = 0; i < 4; i++) {
            int x = sun + 17 + i * 8, y = 30 - i * 3 + between(-2, 2);
            line(x - 2, y - 1, x, y, INK);
            line(x, y, x + 3, y - 2, INK);
        }
    }

    private void house(int x, int y) {
        int wall = ink == NIGHT ? ink.hills : ink.light;
        for (int i = 0; i < 8; i++) {
            band(x - 8, x + 7, y - i, ink == NIGHT ? INK : OCHRE);
            band(x - 8, x - 2, y - i, wall);
        }
        line(x + 4, y - 14, x + 4, y - 7, BARK);
        for (int i = 0; i <= 5; i++) {
            band(x - 5 - i, x + 5 + i, y - 12 + i, ink == NIGHT ? INK : 202);
            band(x - 5 - i, x - 5 + i, y - 12 + i, wall);
            dab(x - 5 - i, y - 12 + i, BARK);
            dab(x - 5 + i, y - 12 + i, BARK);
        }
        line(x - 5, y - 4, x - 5, y, BARK);
        for (int dx : new int[]{1, 5}) {
            line(x + dx, y - 5, x + dx, y - 3, BARK);
            line(x + dx + 1, y - 5, x + dx + 1, y - 4, BUTTER);
        }
        band(x - 9, x + 11, y + 1, ink.moss);
    }

    private void lake() {
        for (int y = 77; y < 121; y++) {
            for (int x = 0; x < EDGE; x += 3) {
                int sample = Math.clamp(x + between(-3, 3), 0, 127);
                int reflection = pixels[(153 - y) * EDGE + sample];
                band(x, x + 2, y, between(0, 5) < 2 ? reflection : ink.lake);
            }
            int glitter = sun + between(-8, 8);
            band(glitter, glitter + between(1, 8), y, ink.light);
            for (int i = 0; i < 6; i++) {
                int x = between(0, 127);
                band(x, x + between(1, 7), y, rng.nextBoolean() ? ink.air : ink.lake);
            }
        }
    }

    private void fence() {
        for (int h : new int[]{0, 5}) {
            line(0, 97 + h, 47, 87 + h, OCHRE);
            line(0, 98 + h, 47, 88 + h, BARK);
        }
        for (int x = 3; x < 49; x += 14) {
            int y = 94 - x / 5;
            line(x, y, x, y + 13, OCHRE);
            line(x + 1, y, x + 1, y + 13, BARK);
        }
    }

    private void oak(int x, int y, int h) {
        int radius = h / 3;
        wash(x, y, radius, 2, ink.moss);
        int width = Math.max(1, h / 16);
        for (int dx = -width; dx <= width; dx++) {
            int color = dx < -h / 32 ? OCHRE : BARK;
            line(x + dx * 2, y, x + dx, y - h / 7, color);
            line(x + dx, y - h / 7, x + dx - width, y - h, color);
            line(x + dx - width / 2, y - h / 2, x + dx / 2 + radius, y - h + 4, color);
            line(x + dx - width / 2, y - h / 2, x + dx / 2 - radius, y - h + 3, color);
            if (dx < 0) line(x + dx, y - width, x + dx - width / 2, y - h / 3, BARK);
        }
        for (int i = 0; i < 32; i++) {
            int dx = between(-radius, radius), cy = y - h + Math.abs(dx) / 3 + between(-h / 8, h / 8);
            int r = between(Math.max(2, h / 11), h / 5);
            wash(x + dx, cy + 2, r + 1, r, ink.shade);
            wash(x + dx - 1, cy, r, r, ink.moss);
            wash(x + dx - r / 2, cy - r / 2, r, Math.max(1, r / 2), ink.leaves);
            for (int j = 0; j < 3; j++) dab(x + dx - between(0, r), cy - r, ink.straw);
        }
        // Broken clusters of sun and shadow over the crown.
        for (int i = 0; i < h * 3; i++) {
            int px = x + between(-h / 2, h / 2), py = y - h + between(-radius, radius);
            if (px < 1 || px >= EDGE - 1 || py < 0 || py >= EDGE) continue;
            int leaf = Byte.toUnsignedInt(pixels[py * EDGE + px]);
            if (leaf == ink.leaves || leaf == ink.moss)
                band(px - 1, px + between(0, 1), py, leaf == ink.moss ? ink.leaves : ink.straw);
        }
    }

    private int bank(int x, boolean lake) {
        return (lake ? 114 : 104) + (int) (7 * Math.sin(x * .043));
    }

    private void verge(Subject subject) {
        boolean lake = subject == Subject.WATER;
        for (int x = 0; x < EDGE; x++) {
            int y = bank(x, lake) + between(-2, 2);
            line(x, y, x, 127, ink.shade);
            line(x, y, x, y + between(2, 8), ink.moss);
        }
        for (int i = 0; i < 240; i++) {
            int x = between(0, 127), y = between(bank(x, lake) + 2, 132);
            line(x, y, x + between(-3, 3), y - between(2, 9), rng.nextBoolean() ? ink.moss : ink.leaves);
        }
        int[] petals = ink == NIGHT ? new int[]{37, 157, 69} : new int[]{BUTTER, PAPER, 81, 210, 62};
        boolean wildflowers = subject == Subject.FLOWERS;
        for (int i = 0; i < (wildflowers ? 48 : 24); i++) {
            int x = between(0, 127), y = between(wildflowers ? 80 : bank(x, lake) - 5, 122);
            int color = petals[between(0, petals.length - 1)];
            if (y > 114 && x > 111) continue;
            int r = wildflowers ? between(2, 4) : 1;
            line(x, y, x + 3, Math.max(bank(x, lake) + 4, y + r * 5), ink.moss);
            if (r > 1) {
                wash(x - 1, y + r * 3, r, 1, ink.leaves);
                wash(x, y + 1, r, r - 1, ink == NIGHT ? INK : 168);
            }
            wash(x, y, r, Math.max(1, r - 2), color);
            wash(x, y - 1, Math.max(1, r - 2), r, color);
            dab(x, y, r == 1 ? ink.light : 162);
        }
    }
}
