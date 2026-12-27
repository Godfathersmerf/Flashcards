package com.matt.babyfeeding;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The same rules as index.html, for the widget and the reminder. Lists are newest first, without undone entries. */
final class Rules {
    static final long MIN = 60_000, HOUR = 60 * MIN, FRESH = HOUR, STALE = 3 * HOUR;
    private static final double OZ = 29.5735;

    enum Food { FRESH, EXPIRED, NONE }

    private static final Pattern AMOUNT = Pattern.compile("^(\\d+(?:[.,]\\d+)?)\\s*(oz|ounces?|ml|cc)\\b", Pattern.CASE_INSENSITIVE);

    private Rules() {}

    static Entry last(List<Entry> log, String... kinds) {
        for (Entry e : log) for (String k : kinds) if (e.kind.equals(k)) return e;
        return null;
    }

    static Food food(Entry made, long now) {
        if (made == null || now - made.at >= STALE) return Food.NONE;
        return now - made.at < FRESH ? Food.FRESH : Food.EXPIRED;
    }

    static boolean asleep(List<Entry> log) {
        Entry e = last(log, "slept", "woke");
        return e != null && e.kind.equals("slept");
    }

    static LocalDate day(long at, ZoneId zone) {
        return Instant.ofEpochMilli(at).atZone(zone).toLocalDate();
    }

    static long midnight(LocalDate day, ZoneId zone) {
        return day.atStartOfDay(zone).toInstant().toEpochMilli();
    }

    static String clock(long at, ZoneId zone) {
        return DateTimeFormatter.ofPattern("h:mm a", Locale.US).format(Instant.ofEpochMilli(at).atZone(zone));
    }

    static String label(Entry e) {
        switch (e.kind) {
            case "made": return "Food made";
            case "fed": return "Ate " + e.amount;
            case "slept": return "Fell asleep";
            default: return "Woke up";
        }
    }

    /** "3 feeds today · 9 oz". The total shows only when every amount uses the same unit. */
    static String today(List<Entry> log, long now, ZoneId zone) {
        int feeds = 0;
        BigDecimal sum = BigDecimal.ZERO;
        String unit = null;
        boolean same = true;
        LocalDate today = day(now, zone);
        for (Entry e : log) {
            if (!e.kind.equals("fed") || !day(e.at, zone).equals(today)) continue;
            feeds++;
            if (e.food != null) continue; // solid food is no milk
            Matcher m = AMOUNT.matcher(e.amount);
            if (!m.find()) { same = false; continue; }
            String u = m.group(2).toLowerCase(Locale.ROOT).startsWith("o") ? "oz" : "ml";
            if (unit == null) unit = u;
            same &= unit.equals(u);
            sum = sum.add(new BigDecimal(m.group(1).replace(',', '.')));
        }
        String s = feeds + (feeds == 1 ? " feed today" : " feeds today");
        return feeds > 0 && same ? s + " · " + plain(sum) + " " + unit : s;
    }

    private static String plain(BigDecimal n) {
        n = n.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros();
        return n.toPlainString();
    }

    /** "Fed at 9:20 AM · 3 oz", with the weekday if it was not today. */
    static String fedLine(Entry fed, long now, ZoneId zone) {
        return fed == null ? "No feeds logged yet" : fedAt(fed, now, zone) + " · " + fed.amount;
    }

    static String fedAt(Entry fed, long now, ZoneId zone) { return "Fed at " + weekday(fed.at, now, zone) + clock(fed.at, zone); }

    /** One day's totals. As in the app's Trends, a sleep counts once it has ended and is split at midnight. */
    static final class Day {
        final LocalDate date;
        int feeds;
        double ml;
        long slept;
        Day(LocalDate date) { this.date = date; }

        /** "7 feeds · 21.5 oz · 12.6 h sleep" */
        String line(String unit) {
            String s = feeds + (feeds == 1 ? " feed" : " feeds");
            if (ml > 0) s += " · " + amount(ml, unit) + " " + unit;
            return !hours(slept).equals("0") ? s + " · " + hours(slept) + " h sleep" : s;
        }
    }

    static String amount(double ml, String unit) { return round(unit.equals("oz") ? ml / OZ : ml, unit.equals("oz") ? 1 : 0); }

    static String hours(double ms) { return round(ms / HOUR, 1); }

    static String round(double n, int places) {
        return BigDecimal.valueOf(n).setScale(places, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    /** Every day with something logged, newest first. */
    static List<Day> days(List<Entry> log, long now, ZoneId zone) {
        TreeMap<LocalDate, Day> out = new TreeMap<>(Collections.reverseOrder());
        for (Entry e : log) {
            Day d = out.computeIfAbsent(day(e.at, zone), Day::new);
            if (!e.kind.equals("fed")) continue;
            d.feeds++;
            Matcher m = AMOUNT.matcher(e.amount);
            if (m.find()) d.ml += Double.parseDouble(m.group(1).replace(',', '.')) * (m.group(2).toLowerCase(Locale.ROOT).startsWith("o") ? OZ : 1);
        }
        List<long[]> sleeps = sleeps(log, now);
        if (asleep(log) && !sleeps.isEmpty()) sleeps.remove(sleeps.size() - 1);
        for (long[] s : sleeps) {
            for (long from = s[0]; from < s[1]; ) {
                LocalDate date = day(from, zone);
                long to = Math.min(s[1], midnight(date.plusDays(1), zone));
                out.computeIfAbsent(date, Day::new).slept += to - from;
                from = to;
            }
        }
        return new ArrayList<>(out.values());
    }

    static String dayName(LocalDate date, long now, ZoneId zone) {
        LocalDate today = day(now, zone);
        return date.equals(today) ? "Today" : date.equals(today.minusDays(1)) ? "Yesterday" : DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US).format(date);
    }

    /** "after 3 h 10 min": since the feed before, or how long the baby was asleep or awake. "" when it says nothing useful. */
    static String gap(List<Entry> log, int i) {
        Entry e = log.get(i);
        if (e.kind.equals("made")) return "";
        boolean fed = e.kind.equals("fed");
        for (int n = i + 1; n < log.size(); n++) {
            Entry b = log.get(n);
            if (b.kind.equals("made") || b.kind.equals("fed") != fed) continue;
            long min = Math.round((e.at - b.at) / (double) MIN);
            if (min >= 24 * 60 || (!fed && b.kind.equals(e.kind))) return "";
            String t = min < 1 ? "less than a minute" : min < 60 ? min + " min" : min / 60 + " h" + (min % 60 == 0 ? "" : " " + min % 60 + " min");
            return "after " + t + (e.kind.equals("slept") ? " awake" : "");
        }
        return "";
    }

    private static String weekday(long at, long now, ZoneId zone) {
        return day(at, zone).equals(day(now, zone)) ? "" : DateTimeFormatter.ofPattern("EEE ", Locale.US).format(Instant.ofEpochMilli(at).atZone(zone));
    }

    static String sleepLine(List<Entry> log, long now, ZoneId zone) {
        Entry e = last(log, "slept", "woke");
        if (e == null) return "No sleep logged yet";
        return (asleep(log) ? "Asleep since " : "Awake since ") + weekday(e.at, now, zone) + clock(e.at, zone);
    }

    /** A suggested time for the last sleep or wake. */
    static final class Choice {
        final String label;
        final long at;
        Choice(String label, long at) { this.label = label; this.at = at; }
    }

    /** The time the last "slept" or "woke" may not go before: the one logged ahead of it. */
    static long sleepFloor(List<Entry> log) {
        boolean first = true;
        for (Entry e : log) {
            if (!e.kind.equals("slept") && !e.kind.equals("woke")) continue;
            if (!first) return e.at;
            first = false;
        }
        return 0;
    }

    /**
     * Up to three times to correct the last sleep or wake to. Just after it was logged they count back from now,
     * later on they move the logged time. Mirrors sleepChoices() in index.html, which offers more of them.
     */
    static List<Choice> sleepChoices(List<Entry> log, long now) {
        List<Choice> out = new ArrayList<>();
        Entry e = last(log, "slept", "woke");
        if (e == null) return out;
        boolean fresh = now - e.at < 10 * MIN;
        for (int m : fresh ? new int[] {-5, -15, -30} : new int[] {-15, -5, 5}) {
            long at = (fresh ? now : e.at) + m * MIN;
            if (at > sleepFloor(log) && at <= now) out.add(new Choice(Math.abs(m) + " min\n" + (fresh ? "ago" : m < 0 ? "earlier" : "later"), at));
        }
        return out;
    }

    /** Sleeps as {from, to}, oldest first. One that is still going ends at now. */
    static List<long[]> sleeps(List<Entry> log, long now) {
        List<long[]> out = new ArrayList<>();
        long from = -1;
        for (int i = log.size() - 1; i >= 0; i--) {
            Entry e = log.get(i);
            if (e.kind.equals("slept") && from < 0) from = e.at;
            else if (e.kind.equals("woke") && from >= 0) { out.add(new long[] {from, e.at}); from = -1; }
        }
        if (from >= 0 && now > from) out.add(new long[] {from, now});
        return out;
    }

    /** Three one-tap amounts: the ones used most in the last 30 feeds, topped up with common ones. */
    static List<String> quickAmounts(List<Entry> log, String unit) {
        Map<BigDecimal, Integer> uses = new LinkedHashMap<>();
        int seen = 0;
        for (Entry e : log) {
            if (!e.kind.equals("fed") || seen++ >= 30) continue;
            Matcher m = AMOUNT.matcher(e.amount);
            if (!m.find() || m.group(2).toLowerCase(Locale.ROOT).startsWith("o") != unit.equals("oz")) continue;
            uses.merge(new BigDecimal(m.group(1).replace(',', '.')).stripTrailingZeros(), 1, Integer::sum);
        }
        List<BigDecimal> top = new ArrayList<>(uses.keySet());
        top.sort((a, b) -> uses.get(b) - uses.get(a)); // stable, so ties keep the most recent first
        if (top.size() > 3) top = new ArrayList<>(top.subList(0, 3));
        for (String s : unit.equals("oz") ? new String[] {"3", "4", "2"} : new String[] {"90", "120", "60"}) {
            BigDecimal n = new BigDecimal(s).stripTrailingZeros();
            if (top.size() < 3 && !top.contains(n)) top.add(n);
        }
        top.sort(null);
        List<String> out = new ArrayList<>();
        for (BigDecimal n : top) out.add(n.toPlainString() + " " + unit);
        return out;
    }
}
