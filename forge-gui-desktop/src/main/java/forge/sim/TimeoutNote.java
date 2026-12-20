package forge.sim;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import forge.ai.simulation.FlatMcGame;
import forge.sim.GameRunner.Stats;

/**
 * The note on a game that reached its limit, its record's {@code error} (MTG_DeckMaker's
 * docs/superpowers/specs/2026-12-13-rollout-guards-design.md, part 5): one line of ASCII {@code name=value} pairs, at
 * most {@value #MAX} characters, what is not known left out.
 *
 * <pre>
 * timeout turn=27 seat=1 phase=COMBAT_DECLARE_BLOCKERS turn_s=212 permanents=38,23 decisions=412 rollouts=9310
 * rollout_s=241 in_rollout=5/5 at=GameAction.checkStateEffects&lt;-GameSimulator.resolveStack last_kind=spell
 * last_seat=0 last="Scapeshift"
 * </pre>
 *
 * The turn, whose it is, its phase, the seconds it has taken and each seat's permanents when it began; the search's
 * decisions and rollouts in the game, the seconds in rollouts, the open one's included, and at how many of the looks
 * one was open; the innermost Forge methods of the thread at work at the last look; and the last thing put on the stack
 * or land played. It tells the machine's time on purpose: nothing may compare it.
 *
 * <p>{@link GameRunner#play} makes it on the thread that waits for the game, before the cancel, when the game may still
 * finish. So this reads what the game's thread has published and the stacks of its threads, never the game.
 */
final class TimeoutNote {
    static final int MAX = 600;
    /** The most characters of the methods in a note. */
    static final int MAX_AT = 200;
    /** How often a game is looked at, and the seconds between two looks, the last of them at its limit. */
    static final int LOOKS = 5;
    static final int LOOK_EVERY_S = 2;

    /** What one look saw: whether a rollout was open, and the innermost Forge methods of the thread at work, null when
     *  it was in none. */
    record Look(boolean inRollout, String at) { }

    private TimeoutNote() { }

    /** How many looks come before a limit: none when it is too short for all of them. */
    static int looksBefore(int timeoutSeconds) {
        return timeoutSeconds < LOOKS * LOOK_EVERY_S ? 0 : LOOKS - 1;
    }

    /**
     * Looks at a game's threads: its own and those {@code adopted} from its scope. The AI judges its plays on a thread
     * of its own while the one that asked waits for it, in a rollout too, so the thread at work is the adopted one that
     * waits for no other, or the game's own where there is none.
     */
    static Look look(Thread game, List<Thread> adopted, FlatMcGame.Progress search) {
        final String at = adopted.stream().map(Thread::getStackTrace).filter(frames -> !waitsForAnother(frames))
                .map(TimeoutNote::methods).filter(Objects::nonNull).findFirst()
                .orElseGet(() -> methods(game.getStackTrace()));
        return new Look(search != null && search.openSince() != null, at);
    }

    /** Whether a thread's innermost Forge method waits for another thread, as AiController does for its evaluation. */
    private static boolean waitsForAnother(StackTraceElement[] frames) {
        for (final StackTraceElement f : frames) {
            if (isForge(f)) {
                return false;
            }
            if (f.getClassName().equals(FutureTask.class.getName()) && f.getMethodName().equals("get")
                    || f.getClassName().equals(Thread.class.getName()) && f.getMethodName().equals("join")) {
                return true;
            }
        }
        return false;
    }

    /** The Forge methods of a thread, innermost first, as many whole ones as {@value #MAX_AT} characters hold. */
    private static String methods(StackTraceElement[] frames) {
        final StringBuilder sb = new StringBuilder();
        for (final StackTraceElement f : frames) {
            if (isForge(f)) {
                final String method = (sb.length() == 0 ? "" : "<-")
                        + f.getClassName().substring(f.getClassName().lastIndexOf('.') + 1) + '.' + f.getMethodName();
                if (sb.length() + method.length() > MAX_AT) {
                    break;
                }
                sb.append(method);
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static boolean isForge(StackTraceElement f) {
        return f.getClassName().startsWith("forge.");
    }

    /** The note: where {@code game} and its {@code search}, null where no seat searches, stood at {@code now}
     *  ({@link System#nanoTime()}), and what the {@code looks} saw, the last one the one at the limit. */
    static String text(Stats.Progress game, FlatMcGame.Progress search, List<Look> looks, long now) {
        final StringBuilder sb = new StringBuilder("timeout");
        final Stats.Turn turn = game.turn();
        if (turn != null) {
            add(sb, "turn", turn.number());
            add(sb, "seat", turn.seat());
        }
        add(sb, "phase", game.phase());
        if (turn != null) {
            add(sb, "turn_s", TimeUnit.NANOSECONDS.toSeconds(now - turn.began()));
            add(sb, "permanents", turn.permanents().stream().map(String::valueOf).collect(Collectors.joining(",")));
        }
        if (search != null) {
            final long open = search.openSince() == null ? 0 : now - search.openSince();
            add(sb, "decisions", search.decisions());
            add(sb, "rollouts", search.rollouts());
            add(sb, "rollout_s", TimeUnit.NANOSECONDS.toSeconds(search.rolloutNanos() + open));
            add(sb, "in_rollout", looks.stream().filter(Look::inRollout).count() + "/" + looks.size());
        }
        add(sb, "at", looks.get(looks.size() - 1).at());
        if (game.last() != null) {
            add(sb, "last_kind", game.last().kind());
            add(sb, "last_seat", game.last().seat());
            final String name = game.last().card().replace('"', '\'').replaceAll("[^ -~]", "?");
            if (!name.isEmpty()) {
                final int room = MAX - sb.length() - " last=\"\"".length();
                add(sb, "last", '"' + name.substring(0, Math.min(name.length(), room)) + '"');
            }
        }
        return sb.toString();
    }

    private static void add(StringBuilder sb, String name, Object value) {
        if (value != null) {
            sb.append(' ').append(name).append('=').append(value);
        }
    }
}
