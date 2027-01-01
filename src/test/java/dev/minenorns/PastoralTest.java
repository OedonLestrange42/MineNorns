package dev.minenorns;

import dev.minenorns.Pastoral.Subject;
import dev.minenorns.model.Point;
import net.minecraft.world.level.material.MapColor;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

class PastoralTest {
    private static final Point BANK = new Point(42, 62, -8);

    @Test void everyInkDecodesOnVanillaMapsAndNoPixelIsLeftBlank() {
        for (Subject subject : Subject.values()) {
            for (int hour : new int[]{0, 6200, 11800, 15200, 23000}) {
                for (boolean rain : new boolean[]{true, false}) {
                    byte[] drawing = Pastoral.paint(subject, BANK, hour, rain);
                    assertEquals(128 * 128, drawing.length);
                    var palette = new HashSet<Integer>();
                    for (byte color : drawing) palette.add(MapColor.getColorFromPackedId(color));
                    assertFalse(palette.contains(0));
                    assertTrue(palette.size() >= 10);
                }
            }
        }
    }

    @Test void sceneIsRepeatableAndRespondsToSubjectLightWeatherDayAndPlace() {
        byte[] field = Pastoral.paint(Subject.LANDSCAPE, BANK, 6000, false);
        assertArrayEquals(field, Pastoral.paint(Subject.LANDSCAPE, BANK, 6000, false));
        for (Subject subject : Subject.values()) {
            if (subject != Subject.LANDSCAPE) assertFalse(Arrays.equals(field, Pastoral.paint(subject, BANK, 6000, false)));
        }
        assertFalse(Arrays.equals(field, Pastoral.paint(Subject.LANDSCAPE, BANK, 12000, false)));
        assertFalse(Arrays.equals(field, Pastoral.paint(Subject.LANDSCAPE, BANK, 6000, true)));
        assertFalse(Arrays.equals(field, Pastoral.paint(Subject.LANDSCAPE, BANK, 30000, false)));
        assertFalse(Arrays.equals(field, Pastoral.paint(Subject.LANDSCAPE, new Point(43, 62, -8), 6000, false)));
    }
}
