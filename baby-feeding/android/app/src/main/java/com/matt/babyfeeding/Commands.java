package com.matt.babyfeeding;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The spoken commands. They do what the widget's buttons do: made, fed, sleep, wake and undo, plus a short summary. */
final class Commands {
    private static final String NUM = "(\\d+(?:\\.\\d+)?)", UNIT = "(oz|ounces?|ml|mls|mils?|milliliters?|millilitres?|ccs?)";
    private static final List<String> SMALL = Arrays.asList("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten",
        "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen");
    private static final List<String> TENS = Arrays.asList("twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety");
    private static final Pattern
        AGO = Pattern.compile("\\b(?:about )?(?:" + NUM + " hours?)?(?: and)? ?(?:" + NUM + " (?:minutes?|mins?))? ago\\b"),
        AT = Pattern.compile("\\bat (\\d{1,2})(?::(\\d{2}))?(?: ?([ap])\\.? ?m\\b\\.?)?(?![\\d:]|\\.\\d| ?" + UNIT + "\\b)"),
        AMOUNT = Pattern.compile("\\b" + NUM + " ?" + UNIT + "\\b"),
        BARE = Pattern.compile("(?<![\\d.:])" + NUM + "(?![\\d.:])");

    /** What was understood: one or more things to log, or a question, or undo. */
    static final class Command {
        final String kind, amount; // kind: made, fed, slept, woke, undo, ask. A feed without an amount needs one more question.
        final long at;
        Command(String kind, String amount, long at) { this.kind = kind; this.amount = amount; this.at = at; }
        @Override public String toString() { return kind + (amount == null ? "" : " " + amount); }
    }

    static final class Reply {
        final String text;
        final boolean ok;
        final List<Entry> logged;
        Reply(String text, boolean ok, List<Entry> logged) { this.text = text; this.ok = ok; this.logged = logged; }
    }

    private Commands() {}

    private static boolean has(String s, String words) { return Pattern.compile("\\b(?:" + words + ")\\b").matcher(s).find(); }

    /** The first guess of the speech service that makes sense. Empty if none does. feeding: the answer to "How much?". */
    static List<Command> parse(List<String> guesses, boolean feeding, String unit, long now, ZoneId zone) {
        List<Command> partly = Collections.emptyList();
        for (String g : guesses) {
            List<Command> l = parse(g, feeding, unit, now, zone);
            if (l.isEmpty()) continue;
            boolean whole = true;
            for (Command x : l) if (x.kind.equals("fed") && x.amount == null) whole = false;
            if (whole) return l;
            if (partly.isEmpty()) partly = l;
        }
        return partly;
    }

    static List<Command> parse(String said, boolean feeding, String unit, long now, ZoneId zone) {
        List<Command> out = new ArrayList<>();
        String s = numbers(said);
        if (has(s, "when|how|what|whats|status|summary") || s.matches("(?:is|has|did) (?!not\\b).*")) { out.add(new Command("ask", null, now)); return out; }
        if (has(s, "undo")) { out.add(new Command("undo", null, now)); return out; }
        // "Didn't eat" or "cancel" must never log anything, and solid food is no milk.
        if (has(s, "no|not|didnt|hasnt|isnt|wasnt|wont|never|cancel|nothing|stop") || has(s, "puree|solids?|cereal|(?:" + UNIT + ") of (?!milk|formula|breast|it|the (?:milk|bottle|formula))\\w+")) return out;

        long at = now;
        Matcher m = AGO.matcher(s);
        if (m.find()) {
            if (m.group(1) == null && m.group(2) == null) return out;
            double min = (m.group(1) == null ? 0 : Double.parseDouble(m.group(1)) * 60) + (m.group(2) == null ? 0 : Double.parseDouble(m.group(2)));
            if (min > 24 * 60) return out;
            at = now - Math.round(min * Rules.MIN);
            s = m.replaceFirst(" ");
        } else if ((m = AT.matcher(s)).find()) {
            at = lastTime(Integer.parseInt(m.group(1)), m.group(2) == null ? 0 : Integer.parseInt(m.group(2)), m.group(3), now, zone);
            if (at < 0) return out;
            s = m.replaceFirst(" ");
        }
        if (has(s, "yesterday|tomorrow|tonight|last night|hours?|minutes?|mins?")) return out; // a time it can't place, or how long a nap was

        if (has(s, "woke|woken|awake|wake|wakes|waking|got up|is up")) out.add(new Command("woke", null, at));
        boolean made = has(s, "made|make|mixed|prepared|new bottle|fresh bottle"), verb = has(s, "fed|feed|feeding|ate|eat|eaten|drank|drink|drunk|finished|had|took");
        if (made) out.add(new Command("made", null, at));
        String amount = null;
        Matcher a = AMOUNT.matcher(s);
        if (a.find()) amount = amount(a.group(1), a.group(2).startsWith("o") ? "oz" : "ml");
        else if ((verb || feeding) && (a = BARE.matcher(s)).find()) amount = amount(a.group(1), unit);
        boolean bottle = !made && has(s, "bottle|milk|formula");
        if (verb || feeding || bottle || (amount != null && !made)) out.add(new Command("fed", amount, at));
        if (out.stream().noneMatch(x -> x.kind.equals("woke")) && has(s, "asleep|sleep|sleeping|slept|nap|napping")) out.add(new Command("slept", null, at));
        return out;
    }

    /** Null when it can't be right, so that the app asks again instead of logging 40 ounces. */
    private static String amount(String n, String unit) {
        BigDecimal x = new BigDecimal(n).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros();
        double d = x.doubleValue();
        return unit.equals("oz") ? (d > 0 && d <= 16 ? x.toPlainString() + " oz" : null) : d >= 5 && d <= 480 ? x.toPlainString() + " ml" : null;
    }

    /** The latest such time that has passed. Without AM or PM, the closer one. -1 if there is no such time. */
    private static long lastTime(int h, int min, String half, long now, ZoneId zone) {
        if (h > 23 || min > 59 || (half != null && (h < 1 || h > 12))) return -1;
        long best = -1;
        LocalDate today = Rules.day(now, zone);
        int[] hours = half != null ? new int[] {h % 12 + (half.equals("p") ? 12 : 0)} : h > 12 || h == 0 ? new int[] {h} : new int[] {h % 12, h % 12 + 12};
        for (int back = 0; back < 2; back++) for (int x : hours) {
            long t = today.minusDays(back).atTime(x, min).atZone(zone).toInstant().toEpochMilli();
            if (t <= now) best = Math.max(best, t);
        }
        return best;
    }

    /** Lower case, with number words as digits: "Fed four and a half ounces" is "fed 4.5 ounces". */
    static String numbers(String said) {
        String s = said.toLowerCase(Locale.ROOT).replaceAll("['’]", "").replace("½", " 1/2").replace("¼", " 1/4").replace("¾", " 3/4").replace('-', ' ')
            .replaceAll("[,!?;]", " ").replaceAll("\\.(?!\\d)", (" ")).replaceAll("\\s+", " ").trim();
        s = s.replaceAll("\\b([ap]) m\\b", "$1m");
        StringBuilder out = new StringBuilder();
        int n = -1;
        String[] words = s.split(" ");
        for (int i = 0; i < words.length; i++) {
            String w = words[i];
            int small = SMALL.indexOf(w), ten = TENS.indexOf(w);
            if (w.equals("hundred")) { n = Math.max(n, 1) * 100; continue; }
            if (ten >= 0) { if (n >= 0 && n % 100 != 0) { out.append(n).append(' '); n = 0; } n = Math.max(n, 0) + (ten + 2) * 10; continue; }
            if (small >= 0) { if (n >= 0 && (n % 10 != 0 || n == 0 || (small > 9 && n % 100 != 0))) { out.append(n).append(' '); n = 0; } n = Math.max(n, 0) + small; continue; }
            if (w.equals("and") && n >= 100 && i + 1 < words.length && (SMALL.contains(words[i + 1]) || TENS.contains(words[i + 1]))) continue;
            if (n >= 0) { out.append(n).append(' '); n = -1; }
            out.append(w).append(' ');
        }
        if (n >= 0) out.append(n);
        s = out.toString().trim();
        // Speech services write "for ounces" when they hear "four ounces".
        s = s.replaceAll("\\b(?:for|fore) (?=" + UNIT + "\\b)", "4 ").replaceAll("\\b(?:to|too) (?=" + UNIT + "\\b)", "2 ").replaceAll("\\bate (?=" + UNIT + "\\b)", "8 ");
        s = s.replaceAll("\\b(\\d+) point (\\d+)", "$1.$2").replaceAll("\\b(\\d+) (?:and (?:a |1 )?half|1/2)\\b", "$1.5").replaceAll("\\b(\\d+) (?:and (?:a |1 )?quarter|1/4)\\b", "$1.25").replaceAll("\\b(\\d+) (?:and 3 quarters|3/4)\\b", "$1.75");
        s = s.replaceAll("\\bhalf (?:an? )?hour\\b", "30 minutes").replaceAll("\\b(?:half|1/2) (?:an? )?(?=oz\\b|ounce)", "0.5 ").replaceAll("\\ba couple(?: of)? ", "2 ").replaceAll("\\ban? (?=hour|minute|ounce)", "1 ");
        return s.replaceAll("\\b(\\d+) hours? and (?:a |1 )?half\\b", "$1.5 hours").replaceAll("\\b1 (\\d+\\.5) (?=hour)", "$1 ");
    }

    /** Logs all of it, or nothing if one part doesn't fit the log. */
    static Reply run(Db db, List<Command> list, long now, ZoneId zone) {
        List<Entry> log = db.recent(now), none = Collections.emptyList();
        Command first = list.get(0);
        if (first.kind.equals("ask")) {
            Entry made = Rules.last(log, "made");
            Rules.Food food = Rules.food(made, now);
            return new Reply(Rules.fedLine(Rules.last(log, "fed"), now, zone) + ".\n" + Rules.today(log, now, zone) + ".\n" + Rules.sleepLine(log, now, zone) + "."
                + (food == Rules.Food.FRESH ? "\nThe food is good until " + Rules.clock(made.at + Rules.FRESH, zone) + "." : food == Rules.Food.EXPIRED ? "\nThe food has expired." : ""), true, none);
        }
        if (first.kind.equals("undo")) {
            Entry e = db.undoable();
            if (e == null) return new Reply("There is nothing to undo.", false, none);
            if (db.shared() && e.by != null && !e.by.equals(db.name())) return new Reply("The last entry is from " + e.by + ". Undo it in the app if it's wrong.", false, none);
            db.put(Collections.singletonList(e.undone()));
            return new Reply("Removed: " + Rules.label(e) + ", " + Rules.clock(e.at, zone) + ".", true, none);
        }
        for (Command x : list) if (x.kind.equals("slept") || x.kind.equals("woke")) {
            Entry e = Rules.last(log, "slept", "woke");
            if (e != null && e.kind.equals(x.kind)) return new Reply("Nothing logged. " + Rules.sleepLine(log, now, zone) + " already.", false, none);
            if (e != null && e.at >= x.at) return new Reply("Nothing logged. That is before the last sleep entry, at " + Rules.clock(e.at, zone) + ". Change it in the app.", false, none);
        }
        List<Entry> logged = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (Command x : list) {
            Entry e = db.log(x.kind, x.amount, x.at);
            logged.add(e);
            text.append(text.length() == 0 ? "" : "\n").append(Rules.label(e)).append(", ").append(Rules.clock(e.at, zone)).append('.');
        }
        return new Reply(text.toString(), true, logged);
    }

    /** As the phone should say it. */
    static String aloud(String text) {
        return text.replace(" oz", " ounces").replace(" ml", " milliliters").replaceAll("\\b1 ounces", "1 ounce").replace(" · ", ", ").replace("\n", " ");
    }
}
