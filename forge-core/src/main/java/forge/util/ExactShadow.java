package forge.util;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * The shadow harness of the exact speed-up round (MTG_DeckMaker, speedup plan 2026-11-29, Task 2.0). Every memo of
 * the round sits behind one shape:
 *
 * <pre>
 * if (ExactShadow.off(ITEM)) { the old code, untouched }
 * else { the memo path; if (ExactShadow.ON) { ExactShadow.hit(ITEM); ExactShadow.same(ITEM, memo, oldCode()); } }
 * </pre>
 *
 * <p>Properties, read once at class initialisation: {@code -Dforge.exact.shadow=true} turns the shadow on ({@link #ON});
 * {@code -Dforge.exact.off=B1,L2} switches the named items back to the old code, shadow or not (an unknown name fails
 * the class's initialisation, so a mistyped switch cannot pass for a run with the item off). {@code
 * -Dforge.exact.shadow.out=FILE} is read at each {@link #finish}: the file a game's line is appended to (stderr when
 * unset). With no property set a site costs one static final test: {@link #off} reads a static final boolean first,
 * and {@link #ON} is one.
 *
 * <p>Counts are per game: a plain field on the game's {@link SimScope}, made by the runner at scope entry ({@link
 * #attach}) when {@link #ON}. A hit or a check on a thread with no scope bound, or on a scope with no tally, counts
 * into one process-wide fallback (unit tests). Nothing here draws a random number, takes an id, reads the scope's
 * random stream or calls its checkpoint: the scope is read through {@link SimScope#current()} alone. A game's AI
 * evaluation threads adopt its scope, so a tally can be touched from more than one thread; its counters are atomic,
 * which costs nothing with the shadow off (no tally is ever made).
 *
 * <p>A mismatch is recorded on the tally first and then thrown as {@link Mismatch}, an Error, so that a {@code catch
 * (Exception)} in Forge cannot turn it into a decision; the game's line still carries it if something swallows it.
 */
public final class ExactShadow {
    private ExactShadow() { }

    /** The round's items, in the plan's order. */
    public static final int B1 = 0, B2 = 1, L1 = 2, L2 = 3, T1 = 4, T9 = 5, T2A = 6;
    /** The number of items. */
    public static final int ITEMS = 7;
    private static final String[] NAMES = {"B1", "B2", "L1", "L2", "T1", "T9", "T2A"};

    /** The longest text of a value a mismatch keeps. */
    public static final int TEXT_CHARS = 240;
    /** How many mismatches a game's line lists (all are counted). */
    public static final int MISMATCH_KEEP = 20;

    /** The shadow: every memo site checks its memo against the old code at every use. */
    public static final boolean ON = Boolean.getBoolean("forge.exact.shadow");
    private static final int OFF_MASK = parseOff(System.getProperty("forge.exact.off"));
    private static final boolean ANY_OFF = OFF_MASK != 0;

    /** A memo that differs from the old code's value. */
    public static final class Mismatch extends Error {
        private static final long serialVersionUID = 1L;
        private final int item;

        Mismatch(int item, String message) {
            super(message);
            this.item = item;
        }

        /** The item whose memo differed. */
        public int item() {
            return item;
        }
    }

    /** One game's counts (or the process's fallback). */
    static final class Tally {
        final AtomicLongArray hits = new AtomicLongArray(ITEMS);
        final AtomicLong mismatches = new AtomicLong();
        /** JSON objects, at most MISMATCH_KEEP; guarded by itself. */
        final List<String> kept = new ArrayList<>();
    }

    private static final Tally FALLBACK = new Tally();

    // ------------------------------------------------------------------ the sites' calls

    /** True when {@code item} runs the old code ({@code -Dforge.exact.off}). */
    public static boolean off(int item) {
        return ANY_OFF && (OFF_MASK & (1 << item)) != 0;
    }

    /** Counts one use of {@code item}'s memo. */
    public static void hit(int item) {
        tally().hits.incrementAndGet(item);
    }

    /** {@code memo} must equal {@code fresh} ({@link Objects#equals}). */
    public static void same(int item, Object memo, Object fresh) {
        if (!Objects.equals(memo, fresh)) {
            mismatch(item, "equals", text(memo), text(fresh));
        }
    }

    /** {@code memo} must equal {@code fresh}. */
    public static void same(int item, long memo, long fresh) {
        if (memo != fresh) {
            mismatch(item, "long", Long.toString(memo), Long.toString(fresh));
        }
    }

    /** {@code memo} must equal {@code fresh}. */
    public static void same(int item, boolean memo, boolean fresh) {
        if (memo != fresh) {
            mismatch(item, "boolean", Boolean.toString(memo), Boolean.toString(fresh));
        }
    }

    /** {@code memo} must be the very object {@code fresh} is. */
    public static void sameIdentity(int item, Object memo, Object fresh) {
        if (memo != fresh) {
            mismatch(item, "identity", text(memo), text(fresh));
        }
    }

    /** The same objects (by reference) in the same order, and as many. Two nulls agree. */
    public static void sameOrder(int item, Iterable<?> memo, Iterable<?> fresh) {
        if (memo == null || fresh == null) {
            if (memo != fresh) {
                mismatch(item, "order", text(memo), text(fresh));
            }
            return;
        }
        Iterator<?> a = memo.iterator();
        Iterator<?> b = fresh.iterator();
        int i = 0;
        while (a.hasNext() && b.hasNext()) {
            if (a.next() != b.next()) {
                mismatch(item, "order at " + i, text(memo), text(fresh));
            }
            i++;
        }
        if (a.hasNext() || b.hasNext()) {
            mismatch(item, "length at " + i, text(memo), text(fresh));
        }
    }

    // ------------------------------------------------------------------ the runner's calls

    /** Gives {@code scope} a fresh tally of its own. The runner calls it right after binding a game's scope, when
     *  {@link #ON}. Never throws. */
    public static void attach(SimScope scope) {
        if (scope != null) {
            scope.exactShadow = new Tally();
        }
    }

    /**
     * Appends the bound scope's game line, {@code {"seed":..,"seat0":..,"hits":{"B1":n,..},"mismatch_count":n,
     * "mismatches":[{"item":..,"kind":..,"memo":..,"fresh":..},..]}}, to {@code -Dforge.exact.shadow.out} (stderr
     * when unset), under the class lock. Does nothing when no scope is bound or the scope has no tally. Never throws:
     * the runner calls it from its finally.
     */
    public static void finish(long seed, String seat0) {
        try {
            SimScope s = SimScope.current();
            Tally t = s == null ? null : s.exactShadow;
            if (t == null) {
                return;
            }
            StringBuilder sb = new StringBuilder(256);
            sb.append("{\"seed\":").append(seed).append(",\"seat0\":");
            json(sb, seat0);
            sb.append(",\"hits\":{");
            for (int i = 0; i < ITEMS; i++) {
                if (i > 0) {
                    sb.append(',');
                }
                sb.append('"').append(NAMES[i]).append("\":").append(t.hits.get(i));
            }
            sb.append("},\"mismatch_count\":").append(t.mismatches.get()).append(",\"mismatches\":[");
            synchronized (t.kept) {
                for (int i = 0; i < t.kept.size(); i++) {
                    if (i > 0) {
                        sb.append(',');
                    }
                    sb.append(t.kept.get(i));
                }
            }
            sb.append("]}\n");
            byte[] line = sb.toString().getBytes(StandardCharsets.UTF_8);
            String out = System.getProperty("forge.exact.shadow.out");
            synchronized (ExactShadow.class) {
                if (out == null || out.isBlank()) {
                    System.err.print("exact-shadow: " + sb);
                } else {
                    Files.write(Paths.get(out), line, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                            StandardOpenOption.APPEND);
                }
            }
        } catch (Throwable failed) {
            try {
                System.err.println("exact-shadow: finish failed for seed " + seed + ": " + failed);
            } catch (Throwable ignored) {
                // nothing more to do: finish never throws
            }
        }
    }

    // ------------------------------------------------------------------ reads (tests, reports)

    /** {@code item}'s hits so far on the bound scope's tally, or the fallback's. */
    public static long hits(int item) {
        return tally().hits.get(item);
    }

    /** The mismatches so far on the bound scope's tally, or the fallback's. */
    public static long mismatches() {
        return tally().mismatches.get();
    }

    /** The item's name ("B1" .. "T2A"). */
    public static String name(int item) {
        return NAMES[item];
    }

    /** The bit mask of a comma-separated list of item names (case and spaces ignored, empty entries skipped); 0 for
     *  null or blank. An unknown name throws IllegalArgumentException. */
    public static int parseOff(String csv) {
        if (csv == null || csv.isBlank()) {
            return 0;
        }
        int mask = 0;
        for (String part : csv.split(",")) {
            String p = part.trim().toUpperCase(Locale.ROOT);
            if (p.isEmpty()) {
                continue;
            }
            int found = -1;
            for (int i = 0; i < ITEMS; i++) {
                if (NAMES[i].equals(p)) {
                    found = i;
                }
            }
            if (found < 0) {
                throw new IllegalArgumentException("forge.exact.off: unknown item '" + part.trim() + "'");
            }
            mask |= 1 << found;
        }
        return mask;
    }

    // ------------------------------------------------------------------ internals

    private static Tally tally() {
        SimScope s = SimScope.current();
        if (s != null) {
            Tally t = s.exactShadow;
            if (t != null) {
                return t;
            }
        }
        return FALLBACK;
    }

    private static void mismatch(int item, String kind, String memo, String fresh) {
        Tally t = tally();
        t.mismatches.incrementAndGet();
        StringBuilder sb = new StringBuilder(128);
        sb.append("{\"item\":\"").append(NAMES[item]).append("\",\"kind\":");
        json(sb, kind);
        sb.append(",\"memo\":");
        json(sb, memo);
        sb.append(",\"fresh\":");
        json(sb, fresh);
        sb.append('}');
        synchronized (t.kept) {
            if (t.kept.size() < MISMATCH_KEEP) {
                t.kept.add(sb.toString());
            }
        }
        throw new Mismatch(item, "ExactShadow: item " + NAMES[item] + " (" + kind + ") memo=" + memo + " fresh=" + fresh);
    }

    /** A value's text, cut to TEXT_CHARS. Only a mismatch reads it. */
    private static String text(Object o) {
        String s;
        try {
            s = String.valueOf(o);
        } catch (Throwable t) {
            s = "<toString threw " + t.getClass().getName() + ">";
        }
        return s.length() > TEXT_CHARS ? s.substring(0, TEXT_CHARS) : s;
    }

    private static void json(StringBuilder sb, String s) {
        if (s == null) {
            sb.append("null");
            return;
        }
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
    }
}
