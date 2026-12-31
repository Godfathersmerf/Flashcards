package com.matt.babyfeeding;

import static org.junit.Assert.*;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.Test;

public class CommandsTest {
    private static final ZoneId LA = ZoneId.of("America/Los_Angeles");
    private static final long NOW = at(20, 15, 0);

    private static long at(int day, int hour, int min) { return ZonedDateTime.of(2026, 12, day, hour, min, 0, 0, LA).toInstant().toEpochMilli(); }

    private static String parse(String... guesses) { return show(Commands.parse(Arrays.asList(guesses), false, "oz", NOW, LA)); }

    private static String show(List<Commands.Command> l) { return l.stream().map(Object::toString).collect(Collectors.joining(",")); }

    @Test
    public void understands() {
        String[][] rows = {
            {"fed 4 ounces", "fed 4 oz"},
            {"Fed four and a half ounces.", "fed 4.5 oz"},
            {"fed for ounces", "fed 4 oz"},
            {"he ate three ounces", "fed 3 oz"},
            {"baby ate ate ounces", "fed 8 oz"},
            {"4 oz", "fed 4 oz"},
            {"log a feed of 120 ml", "fed 120 ml"},
            {"one hundred and twenty milliliters", "fed 120 ml"},
            {"fed 4½ oz", "fed 4.5 oz"},
            {"drank 2 1/2 ounces", "fed 2.5 oz"},
            {"fed him 5", "fed 5 oz"},
            {"fed", "fed"},
            {"fed 40 ounces", "fed"},
            {"bottle", "fed"},
            {"made a bottle", "made"},
            {"I made a 4 ounce bottle", "made"},
            {"made a bottle and fed 4 ounces", "made,fed 4 oz"},
            {"asleep", "slept"},
            {"the baby fell asleep", "slept"},
            {"he went down for a nap", "slept"},
            {"woke up", "woke"},
            {"awake", "woke"},
            {"she woke up from her nap", "woke"},
            {"woke up and ate 3 ounces", "woke,fed 3 oz"},
            {"fed 4 ounces and fell asleep", "fed 4 oz,slept"},
            {"when was the last feed", "ask"},
            {"is the baby asleep", "ask"},
            {"undo", "undo"},
            {"undo that feed", "undo"},
            {"didn't eat", ""},
            {"did not fall asleep", ""},
            {"cancel", ""},
            {"slept for 2 hours", ""},
            {"ate 4 ounces of peas", ""},
            {"ate some puree", ""},
            {"fed 4 ounces yesterday", ""},
            {"hello", ""},
            {"play some music", ""},
        };
        StringBuilder wrong = new StringBuilder();
        for (String[] r : rows) if (!parse(r[0]).equals(r[1])) wrong.append(r[0]).append(" -> ").append(parse(r[0])).append(", not ").append(r[1]).append("\n");
        assertEquals("", wrong.toString());
    }

    @Test
    public void times() {
        Object[][] rows = {
            {"fed 4 ounces 20 minutes ago", at(20, 14, 40)}, {"asleep half an hour ago", at(20, 14, 30)}, {"woke up an hour ago", at(20, 14, 0)},
            {"fed 4 ounces an hour and a half ago", at(20, 13, 30)}, {"fed 4 ounces two and a half hours ago", at(20, 12, 30)}, {"asleep 1 hour and 20 minutes ago", at(20, 13, 40)},
            {"fed 4 ounces at 2:15", at(20, 14, 15)}, {"fed 4 ounces at 9", at(20, 9, 0)}, {"fell asleep at 11:30 p.m.", at(19, 23, 30)}, {"ate 3 ounces at 4 PM", at(19, 16, 0)},
            {"woke at 12:05 am", at(20, 0, 5)}, {"fed at 12 ounces", NOW}, {"fed 4 ounces", NOW}, {"fed 5 at 2", at(20, 14, 0)},
        };
        for (Object[] r : rows) {
            List<Commands.Command> l = Commands.parse((String) r[0], false, "oz", NOW, LA);
            assertEquals((String) r[0], 1, l.size());
            assertEquals((String) r[0], r[1], l.get(0).at);
        }
        assertEquals("fed 5 oz", parse("fed 5 at 2"));
        assertEquals("fed 12 oz", parse("fed at 12 ounces"));
        assertEquals("too long ago", "", parse("asleep 30 hours ago"));
    }

    @Test
    public void takesTheFirstGuessThatIsComplete() {
        assertEquals("fed 4 oz", parse("red four houses", "fed", "fed 4 ounces", "fed 5 ounces"));
        assertEquals("fed", parse("red", "fed"));
        assertEquals("fed 4 oz", show(Commands.parse(Arrays.asList("4"), true, "oz", NOW, LA)));
        assertEquals("fed 90 ml", show(Commands.parse(Arrays.asList("ninety"), true, "ml", NOW, LA)));
    }

    @Test
    public void answersHowMuch() {
        List<Commands.Command> first = Commands.parse(Arrays.asList("woke up and ate at 2:15"), false, "oz", NOW, LA);
        assertEquals("woke,fed", show(first));
        List<Commands.Command> all = Voice.fill(first, Commands.parse(Arrays.asList("four"), true, "oz", NOW, LA));
        assertEquals("woke,fed 4 oz", show(all));
        assertEquals(at(20, 14, 15), all.get(1).at);
        assertEquals("undo", show(Voice.fill(first, Commands.parse(Arrays.asList("undo"), true, "oz", NOW, LA))));
        assertEquals(Collections.emptyList(), Commands.parse(Arrays.asList("cancel"), true, "oz", NOW, LA));
    }
}
