package dev.minenorns.model;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

public final class RulesTest {
    private static final Point HOME = new Point(-4, -2028, 5);
    private static final Stop DAWN = new Stop(0, HOME);
    private static final Stop NIGHT = new Stop(23999, HOME);

    @Test
    void validatesSkinScheduleAndText() {
        expect("", "alex", List.of(DAWN, NIGHT), List.of("欢迎", "Good morning!"));
        expect("", "story:textures/entity/slim/iris.png", List.of(), List.of());
        expect("", "@Player_30", List.of(), Collections.nCopies(16, "字".repeat(200)));
        for (String skin : List.of("unknown", "https://example.org/x.png", "pack:textures/../x.png",
                "pack:textures/./x.png", "pack:textures//test.png", "@", "pack:file.png"))
            expect("skin", skin, List.of(), List.of());
        expect("route", "alex", List.of(NIGHT, DAWN), List.of());
        expect("route", "alex", List.of(DAWN, DAWN), List.of());
        expect("route", "alex", List.of(new Stop(24000, HOME)), List.of());
        expect("invalid", "alex", List.of(), List.of("x".repeat(201)));
        expect("invalid", "alex", List.of(), List.of("line\nbreak"));
        expect("invalid", "alex", List.of(), Collections.nCopies(17, "Hello"));

    }

    private static void expect(String error, String skin, List<Stop> route, List<String> dialogue) {
        var norn = new Norn(UUID.randomUUID(), "Iris", skin, "Female", HOME, true, 2,
                route, dialogue, true, new Excursion(true, 23999, 128, true, HOME, 24000));
        String result = Rules.validate(norn);
        String expected = error.isEmpty() ? "" : "minenorns.msg." + error;
        if (!expected.equals(result)) throw new AssertionError("Expected " + expected + ", got " + result);
    }
}
