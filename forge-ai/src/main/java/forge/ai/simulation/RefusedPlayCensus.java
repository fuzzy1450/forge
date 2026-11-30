package forge.ai.simulation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;

import forge.game.player.Player;
import forge.util.SimScope;

/**
 * The census of the refused-play loop fix (MTG_DeckMaker's speedup round of 2026-11-29, item D1), so the operator can
 * be shown what the fix changed: with {@code -Dforge.d1.census.out=FILE}, one JSON line a game is appended to FILE at
 * the game's end (GameRunner's Body.run, in its finally).
 *
 * <p>Counted: the casts {@link ParadoxOutcome#sureCast} found castable ({@code offered}: what it returned before the
 * fix), how many it returns now, how many the name gate refused (with the refused cards' names, at most
 * {@link #MAX_NAMES}), how many the failed-cast test refused and how many the target-count test refused; and per sure
 * path of AiController.getSpellAbilityToPlay, how many picks its failed-cast test refused, and under "discovery" the
 * plays AiController.isLegalDiscovery refused for the same reason. Each count is split in two:
 * the real game's and the rollouts' copies' ({@link forge.game.Game#isSimulationCopy}).
 *
 * <p>Off (the property unset), every site tests {@link #ON} and nothing else runs: no state, no allocation. On, the
 * census reads names and the game's copy flag only: it draws no random number, takes no id and writes no game state.
 * State: one {@link C} per game, in the game's SimScope scratch under this class; a thread with no scope (the GUI's)
 * counts nothing. A RuntimeException of the census is caught and counted, never reaching the engine.
 *
 * <p>A line is written for every game GameRunner starts, the ones that do not end in a decision too: a stop at the
 * first turn, a cancel or a timeout write {@code "finished":false}, an Error game {@code "error":true}. A consumer that
 * wants decided games filters on {@code finished}. {@code orphans_jvm} is the serve JVM's running total of census
 * failures and scopeless counts since it started, over every game and slot, not the game's own count.
 */
public final class RefusedPlayCensus {
    public static final String PROPERTY = "forge.d1.census.out";
    /** The one test every site makes. */
    public static final boolean ON = System.getProperty(PROPERTY) != null;
    private static final String OUT = System.getProperty(PROPERTY);
    public static final int SCHEMA = 2; // 2: orphans renamed orphans_jvm
    /** At most this many refused card names a game; the rest are counted in names_dropped. */
    static final int MAX_NAMES = 20;
    /** Census failures, and counts made on a thread with no scope: one total for the JVM, not per game. */
    private static final AtomicLong ORPHANS = new AtomicLong();

    /** ParadoxOutcome.sureCast's outcomes for a castable candidate. */
    public enum Sure { RETURNED, NAME, FAILED, TARGETS }

    static final class C {
        /** offered, then one per {@link Sure}; [0] the real game, [1] the copies */
        final long[][] sure = new long[2][1 + Sure.values().length];
        final List<String> names = new ArrayList<>();
        long namesDropped;
        /** per sure path: picks refused by its failed-cast test, real and copies */
        final Map<String, long[]> site = new TreeMap<>();
    }

    private RefusedPlayCensus() {
    }

    private static C c() {
        final SimScope s = SimScope.current();
        if (s == null) {
            ORPHANS.incrementAndGet();
            return null;
        }
        return s.scratch(RefusedPlayCensus.class, C::new);
    }

    private static int copy(final Player ai) {
        return ai != null && ai.getGame() != null && ai.getGame().isSimulationCopy() ? 1 : 0;
    }

    /** sureCast found {@code name}'s cast castable, and this is what it did with it. */
    public static void sureCast(final Player ai, final Sure outcome, final String name) {
        try {
            final C c = c();
            if (c == null) {
                return;
            }
            synchronized (c) {
                final long[] row = c.sure[copy(ai)];
                row[0]++;
                row[1 + outcome.ordinal()]++;
                if (outcome == Sure.NAME) {
                    if (c.names.size() < MAX_NAMES) {
                        c.names.add(String.valueOf(name));
                    } else {
                        c.namesDropped++;
                    }
                }
            }
        } catch (final RuntimeException e) {
            ORPHANS.incrementAndGet();
        }
    }

    /** A sure path's pick was refused by the failed-cast test at its call site. */
    public static void site(final Player ai, final String path) {
        try {
            final C c = c();
            if (c == null) {
                return;
            }
            synchronized (c) {
                c.site.computeIfAbsent(path, k -> new long[2])[copy(ai)]++;
            }
        } catch (final RuntimeException e) {
            ORPHANS.incrementAndGet();
        }
    }

    /** The game on {@code scope} is over: its line. Runs on the game thread; never throws a RuntimeException. */
    public static void finish(final SimScope scope, final long seed, final int seats, final String seat0,
                              final boolean finished, final boolean error) {
        final String path = OUT;
        if (path == null || scope == null) {
            return;
        }
        try {
            final C c = scope.scratch(RefusedPlayCensus.class, () -> null);
            final StringBuilder sb = new StringBuilder(512);
            sb.append("{\"schema\":").append(SCHEMA).append(",\"seed\":").append(seed).append(",\"seats\":")
                    .append(seats).append(",\"seat0\":");
            str(sb, seat0 == null ? "" : seat0.replace("\\", "/"));
            sb.append(",\"finished\":").append(finished).append(",\"error\":").append(error);
            sb.append(",\"sure_fields\":[\"offered\"");
            for (final Sure s : Sure.values()) {
                sb.append(",\"").append(s.name().toLowerCase()).append('"');
            }
            sb.append(']');
            if (c == null) {
                sb.append(",\"sure\":null,\"names\":[],\"names_dropped\":0,\"site\":{}");
            } else {
                synchronized (c) {
                    sb.append(",\"sure\":{\"real\":");
                    row(sb, c.sure[0]);
                    sb.append(",\"copies\":");
                    row(sb, c.sure[1]);
                    sb.append("},\"names\":[");
                    for (int i = 0; i < c.names.size(); i++) {
                        sb.append(i == 0 ? "" : ",");
                        str(sb, c.names.get(i));
                    }
                    sb.append("],\"names_dropped\":").append(c.namesDropped).append(",\"site\":{");
                    boolean first = true;
                    for (final Map.Entry<String, long[]> e : c.site.entrySet()) {
                        sb.append(first ? "" : ",");
                        first = false;
                        str(sb, e.getKey());
                        sb.append(':');
                        row(sb, e.getValue());
                    }
                    sb.append('}');
                }
            }
            sb.append(",\"orphans_jvm\":").append(ORPHANS.get()).append("}\n");
            synchronized (RefusedPlayCensus.class) {
                try {
                    Files.writeString(Path.of(path), sb.toString(), StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                            StandardOpenOption.APPEND);
                } catch (final IOException e) {
                    System.err.println("d1 census: cannot write " + path + ": " + e);
                }
            }
        } catch (final RuntimeException e) {
            ORPHANS.incrementAndGet();
            System.err.println("d1 census: the line of seed " + seed + " failed: " + e);
        }
    }

    private static void row(final StringBuilder sb, final long[] row) {
        sb.append('[');
        for (int i = 0; i < row.length; i++) {
            sb.append(i == 0 ? "" : ",").append(row[i]);
        }
        sb.append(']');
    }

    private static void str(final StringBuilder sb, final String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            final char ch = s.charAt(i);
            if (ch == '"' || ch == '\\') {
                sb.append('\\').append(ch);
            } else if (ch < 0x20) {
                sb.append(' ');
            } else {
                sb.append(ch);
            }
        }
        sb.append('"');
    }
}
