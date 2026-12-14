package forge.sim;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.google.common.eventbus.Subscribe;

import forge.GuiDesktop;
import forge.ai.AIOption;
import forge.ai.AiController;
import forge.ai.AiProfileUtil;
import forge.ai.PlayerControllerAi;
import forge.ai.combo.ComboTable;
import forge.ai.simulation.FlatMcGame;
import forge.ai.simulation.FlatMcSeat;
import forge.ai.simulation.RefusedPlayCensus;
import forge.card.CardEdition;
import forge.deck.Deck;
import forge.deck.io.DeckSerializer;
import forge.game.Game;
import forge.game.GameEndReason;
import forge.game.GameLogEntry;
import forge.game.GameLogEntryType;
import forge.game.GameOutcome;
import forge.game.GameRules;
import forge.game.GameType;
import forge.game.Match;
import forge.game.card.Card;
import forge.game.card.CardView;
import forge.game.event.GameEventGameStarted;
import forge.game.event.GameEventLandPlayed;
import forge.game.event.GameEventSpellAbilityCast;
import forge.game.event.GameEventTurnBegan;
import forge.game.event.GameEventTurnPhase;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.PlayerView;
import forge.game.player.RegisteredPlayer;
import forge.game.zone.ZoneType;
import forge.gui.GuiBase;
import forge.localinstance.properties.ForgeConstants;
import forge.localinstance.properties.ForgePreferences;
import forge.localinstance.properties.ForgePreferences.FPref;
import forge.model.FModel;
import forge.player.GamePlayerUtil;
import forge.token.TokenDb;
import forge.util.GameAbandoned;
import forge.util.Localizer;
import forge.util.MyRandom;
import forge.util.SimScope;

/**
 * Plays Commander games in THIS JVM, several at once, each on its own thread under its own
 * {@link SimScope}. {@link #boot()} once, then {@link #play} as often as wanted; at most
 * {@code slots} games run at a time. Design: MTG_DeckMaker's
 * docs/superpowers/specs/2026-10-05-sim-scope-design.md, sections 5 and 6. Not final only so that
 * DeterminismBatteryTest can poison a runner on a chosen play.
 */
public class GameRunner {

    public record SeatSpec(Path deckFile, String profile, String ai) { }

    public record GameSpec(long seed, int timeoutSeconds, List<SeatSpec> seats) { }

    /** {@code error}: what ended an Error; for a Timeout its note ({@link TimeoutNote}), null when that could not be
     *  made; null for any other game. The note tells the machine's time, so it is not in the digest lines.
     *  <p>{@code violations}: the unbound accesses strict mode refused anywhere in this process while the game played
     *  ({@link SimScope#VIOLATIONS}), 0 normally. A refusal happens on a thread bound to no game, so a game that played
     *  beside another can carry that one's count too. Never part of the digest.
     *  <p>{@code flatMc}: for a finished game in which some seat's word names a Flat MC seat (the default word's full
     *  seat or a flat_mc test word's: MTG_DeckMaker's tools/combo-ai/flat-mc/SHIP.md, design 2), one
     *  {@link FlatMcGame.Tally#toRecord()} per searching seat in seat order, a seat that never rolled out included (its
     *  SPEC.md, section 4.7); null for any other game, and for a Timeout or an unfinished game, which keeps its literal
     *  digest because nothing live is read. A finished game in which a rollout ran also ends its digest lines with the
     *  game's search lines (section 4.6), so its digest covers them. */
    public record GameResult(long seed, Integer winnerSeat, String endReason, int turns, Integer firstSeat,
                             boolean timedOut, String error, long ms, String digest, List<String> digestLines,
                             long violations, List<Map<String, Object>> flatMc) {
        /** A result with no flat_mc tallies. */
        public GameResult(long seed, Integer winnerSeat, String endReason, int turns, Integer firstSeat,
                          boolean timedOut, String error, long ms, String digest, List<String> digestLines,
                          long violations) {
            this(seed, winnerSeat, endReason, turns, firstSeat, timedOut, error, ms, digest, digestLines, violations,
                    null);
        }
    }

    /** Thrown by {@link #play} once a game thread has outlived its cancellation. */
    public static final class PoisonedException extends IllegalStateException {
        private static final long serialVersionUID = 1L;

        PoisonedException() {
            super("this JVM is poisoned: a game thread outlived its cancellation; drain and exit " + EXIT_POISONED);
        }
    }

    public static final int EXIT_POISONED = 5;
    public static final int EXIT_UNCAUGHT = 4;
    public static final long GRACE_MS = 15_000L;
    static final List<ZoneType> DIGEST_ZONES = List.of(ZoneType.Library, ZoneType.Hand, ZoneType.Battlefield,
            ZoneType.Graveyard, ZoneType.Exile, ZoneType.Command);

    // Encoded at class load: halt() can run after an OutOfMemoryError, and a line built at that moment can be the
    // allocation that fails again (as sim/java/mtgsim/Harness.java).
    private static final FileOutputStream RAW_ERR = new FileOutputStream(FileDescriptor.err);
    private static final byte[] UNCAUGHT_LINE =
            ("GameRunner: uncaught throwable; halting with exit " + EXIT_UNCAUGHT + "\n").getBytes(StandardCharsets.UTF_8);
    private static final byte[] OOM_LINE =
            ("GameRunner: java.lang.OutOfMemoryError; halting with exit " + EXIT_UNCAUGHT + "\n").getBytes(StandardCharsets.UTF_8);

    /** What {@link #installHaltOnUncaught} installs: report the throwable and halt with {@link #EXIT_UNCAUGHT}. */
    public static final Thread.UncaughtExceptionHandler HALT_ON_UNCAUGHT = GameRunner::halt;

    /** True once {@link #installHaltOnUncaught} has run, so that {@link #boot} re-asserts the handler. Package-private for the test. */
    static volatile boolean haltInstalled;

    private static volatile boolean booted = false;

    private final int slotCount;
    private final BlockingQueue<Integer> freeSlots;
    private volatile boolean poisoned = false;

    public GameRunner(int slots) {
        if (slots < 1) {
            throw new IllegalArgumentException("slots must be >= 1, got " + slots);
        }
        this.slotCount = slots;
        this.freeSlots = new ArrayBlockingQueue<>(slots);
        for (int i = 0; i < slots; i++) {
            freeSlots.add(i);
        }
    }

    public int slots() {
        return slotCount;
    }

    public boolean isPoisoned() {
        return poisoned;
    }

    /** Test seam (DeterminismBatteryTest): marks this runner poisoned, as a game thread that outlived its grace
     *  period would, so that {@link #play} refuses every game from now on. Never called outside the tests. */
    void poisonForTest() {
        poisoned = true;
    }

    /** The process exit code once every game in flight has finished: 5 if poisoned, else 0. */
    public int exitCodeAfterDrain() {
        return poisoned ? EXIT_POISONED : 0;
    }

    // ------------------------------------------------------------------ boot

    /** Today's harness boot: the GUI interface Forge's model needs, the card database, every edition's tokens and a
     *  check that the Default AI profile exists, once per JVM. On every call it re-arms strict mode and, if
     *  {@link #installHaltOnUncaught} was asked for, the halt handler. */
    public static synchronized void boot() {
        if (!booted) {
            System.setProperty("java.util.Arrays.useLegacyMergeSort", "true");
            System.setProperty("sun.java2d.d3d", "false");
            // As the frozen harness's boot sets it (harness-in-engine spec, decision 1: the display requirement
            // stays). GuiDesktop's screen probe no longer needs it: since upstream #11761 the probe runs on first
            // use, not at class load, and answers a scale of 1.0 when there is no display or the probe throws.
            System.setProperty("java.awt.headless", "false");
            GuiBase.setInterface(new GuiDesktop());
            FModel.initialize(null, preferences -> {
                pinPreferences(preferences);
                return null;
            });
            preloadTokens(FModel.getMagicDb().getAllTokens(), FModel.getMagicDb().getEditions());
            if (!AiProfileUtil.getProfilesDisplayList().contains("Default")) {
                throw new IllegalStateException("AI profile 'Default' is missing from " + ForgeConstants.AI_PROFILE_DIR
                        + ": this Forge tree cannot run the simulation");
            }
            // The combo table rides forge-ai's jar: a tree without it would play the stock AI under the same engine
            // id. Read once here, before any game thread exists; stderr, because serve mode's stdout carries records.
            final int combos = ComboTable.shipped().size();
            if (combos == 0) {
                throw new IllegalStateException("the combo table " + ComboTable.RESOURCE + " is empty");
            }
            System.err.println("Read combos: " + combos + " rows");
            booted = true;
        }
        SimScope.setStrict(true);   // on every call: a test class may have relaxed it after itself
        if (haltInstalled) {
            // Forge's boot may install its own default handler (a modal Bug Report dialog nobody answers):
            // the runner's wins whenever it was asked for.
            Thread.setDefaultUncaughtExceptionHandler(HALT_ON_UNCAUGHT);
        }
    }

    /** The preferences every harness JVM boots with, whatever the machine's own Forge profile holds: set in memory
     *  inside FModel's boot callback, before the card database is built, and never saved to the profile. */
    static void pinPreferences(ForgePreferences preferences) {
        preferences.setPref(FPref.LOAD_CARD_SCRIPTS_LAZILY, false);
        preferences.setPref(FPref.UI_LANGUAGE, "en-US");
        // upstream's set picker (15118f582a3): no print is excluded, so a set-less deck line resolves to the same print
        // on every machine (merge 2026-11-26, MR-17)
        preferences.setPref(FPref.UI_EXCLUDED_SETS, "");
    }

    /** Loads every token an edition lists, once, at boot: TokenDb otherwise fills its multimap from whichever thread
     *  asks first, and several game threads ask at once. TokenDb.preloadTokens() (the GUI token viewer's) would do it
     *  but aborts on the first entry naming a token that has no script (FRC lists the card Gingerbrute among its
     *  tokens), so each listed token is asked for instead, which loads every art of it: TokenDb rejects such an entry
     *  before it writes anything, and a game that asks for it fails as it always did. Returns the entries skipped. */
    static int preloadTokens(TokenDb tokens, Iterable<CardEdition> editions) {
        int skipped = 0;
        for (CardEdition edition : editions) {
            for (String token : edition.getTokens().keySet()) {
                try {
                    tokens.getToken(token, edition.getCode());
                } catch (RuntimeException noScript) {
                    skipped++;
                }
            }
        }
        return skipped;
    }

    /** Today's HALT_ON_UNCAUGHT for a process that only plays games: anything a game thread did
     *  not catch (an OutOfMemoryError above all) is reported and the JVM halts with 4, because a
     *  shared heap's state is unknowable after one. The battery tool installs this, before or after
     *  {@link #boot}: boot re-asserts it. */
    public static void installHaltOnUncaught() {
        try {
            // Forge's forge.error.ExceptionHandler installs itself as the JVM's default handler from its static
            // initializer. Loading it first uses that up, so nothing later can install Forge's handler over ours.
            Class.forName("forge.error.ExceptionHandler", true, GameRunner.class.getClassLoader());
        } catch (ClassNotFoundException | LinkageError absent) {
            // no Forge handler to pre-empt
        }
        Thread.setDefaultUncaughtExceptionHandler(HALT_ON_UNCAUGHT);
        Thread.currentThread().setUncaughtExceptionHandler(HALT_ON_UNCAUGHT);
        haltInstalled = true;
    }

    /** Reports a throwable that reached no catch and halts with {@link #EXIT_UNCAUGHT}. The first write is a line
     *  encoded at class load, so it still goes out when the heap is gone; the thread and the stack trace come after
     *  it, as best effort. Runtime.halt rather than System.exit, so no shutdown hook can hold the JVM open. */
    static void halt(Thread t, Throwable e) {
        try {
            RAW_ERR.write(e instanceof OutOfMemoryError ? OOM_LINE : UNCAUGHT_LINE);
            System.err.println("in thread \"" + t.getName() + "\":");
            e.printStackTrace(System.err);
            System.err.flush();
        } catch (Throwable reportFailed) {
            // the fixed line is the part that has to get out
        } finally {
            Runtime.getRuntime().halt(EXIT_UNCAUGHT);
        }
    }

    // ------------------------------------------------------------------ play

    /** Plays one game and returns its result. {@code observer} runs on the game thread, under the game's scope, after
     *  the game is created and before it starts -- where a stats subscriber attaches. It must only listen: it runs
     *  under that scope, so a draw or an id request it made would become part of the seeded game and its digest. It is
     *  never called when {@code createGame()} fails or a timeout's cancellation ends the game during setup, so a
     *  subscriber may never have attached. A throwable from it ends the game as an Error like any other. An interrupt
     *  of the calling thread while it waits is a cancellation request: the game is cancelled as on a timeout, its slot
     *  is returned, and InterruptedException is thrown with the interrupt status left set. */
    public GameResult play(GameSpec spec, Consumer<Game> observer) throws InterruptedException {
        return play(spec, observer, null);
    }

    /** {@link #play(GameSpec, Consumer)} with a stop: when {@code atFirstTurn} is not null it runs once, on the game
     *  thread under the game's scope, just before turn 1's first priority, the mulligans and the opening-hand actions
     *  done, and the game ends there. Such a game did not finish, so its result says Error; a caller that
     *  got what it came for ignores that. It is thrown away, so the hook may read what a live game must not: its scans
     *  take ids no later decision meets. Null is the game's own path: {@code Match.startGame(g)} passes null on. The
     *  plan verb's read (MTG_DeckMaker's tools/combo-ai/f5-guard/SPEC.md, section 3.1). */
    public GameResult play(GameSpec spec, Consumer<Game> observer, Consumer<Game> atFirstTurn) throws InterruptedException {
        if (!booted) {
            throw new IllegalStateException("GameRunner.boot() first");
        }
        if (poisoned) {
            throw new PoisonedException();
        }
        Objects.requireNonNull(observer, "observer");
        List<RegisteredPlayer> players = validate(spec);            // refuses a bad spec, deck, profile or AI before a slot is taken
        int slot = freeSlots.take();
        try {
            if (poisoned) {                                          // another game can poison the runner while this one waits for a slot
                throw new PoisonedException();
            }
            SimScope scope = new SimScope(spec.seed());
            Body body = new Body(spec, players, scope, observer, atFirstTurn);
            Thread t = new Thread(body, "Game-sim-" + slot);       // the "Game" prefix: ThreadUtil.isGameThread()
            t.setDaemon(true);
            long violationsAtStart = SimScope.VIOLATIONS.get();
            long t0 = System.currentTimeMillis();
            t.start();
            // read once: the looks on the way to the limit do not move it
            long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(spec.timeoutSeconds());
            List<TimeoutNote.Look> looks = new ArrayList<>();
            boolean interrupted = false;
            try {
                for (int left = TimeoutNote.looksBefore(spec.timeoutSeconds()); left >= 0; left--) {
                    long next = limit - TimeUnit.SECONDS.toNanos(left * TimeoutNote.LOOK_EVERY_S);
                    // when next is past this returns at once, where Thread.join(0) would wait for ever
                    TimeUnit.NANOSECONDS.timedJoin(t, next - System.nanoTime());
                    if (left > 0 && t.isAlive()) {
                        looks.add(noteStep(spec, () -> look(t, scope, body.searchProgress())));
                    }
                }
            } catch (InterruptedException ie) {
                interrupted = true;                                  // a cancellation request: cancel the game below, then report it
            }
            boolean timedOut = t.isAlive();
            String note = null;
            if (timedOut) {
                if (!interrupted) {                                  // before the cancel, which unwinds the game
                    looks.add(noteStep(spec, () -> look(t, scope, body.searchProgress())));
                    note = looks.contains(null) ? null
                            : noteStep(spec, () -> timeoutNote(body.stats.progress, body.searchProgress(), looks));
                }
                scope.cancel();                                      // every draw, id request, AI check() and trigger run now throws GameAbandoned
                Game g = body.game;
                if (g != null) {
                    try {
                        g.setGameOver(GameEndReason.Draw);           // the phase loop exits at its next check
                    } catch (RuntimeException ignored) {
                        // the engine is still moving under us: the grace join and the poison check below must run regardless
                    }
                }
                joinUninterruptibly(t, GRACE_MS);
                if (t.isAlive()) {
                    poisoned = true;
                    System.err.print(stallReport(spec.seed(), t, scope.adoptedThreads()));   // name the stall in the log
                    System.err.flush();
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
                throw new InterruptedException("interrupted while waiting for the game with seed " + spec.seed());
            }
            return body.result(timedOut, note, System.currentTimeMillis() - t0,
                    SimScope.VIOLATIONS.get() - violationsAtStart);
        } finally {
            freeSlots.add(slot);                                     // capacity is guaranteed; unlike put, add cannot throw on a pending interrupt
        }
    }

    /** Plays one game and returns its result: {@link #play(GameSpec, Consumer)} with no observer. */
    public GameResult play(GameSpec spec) throws InterruptedException {
        return play(spec, g -> { });
    }

    /** What {@code step} of a game's timeout note answers, or null when it throws, which costs the game its note and
     *  nothing else: out of {@link #play}, the exception would give the slot back under a game nobody has cancelled. */
    private static <T> T noteStep(GameSpec spec, Supplier<T> step) {
        try {
            return step.get();
        } catch (RuntimeException e) {
            System.err.println("GameRunner: no timeout note for the game with seed " + spec.seed() + ": " + e);
            return null;
        }
    }

    /** One look at a game near its limit: an instance method only for a test to slow it or make it throw. */
    TimeoutNote.Look look(Thread game, SimScope scope, FlatMcGame.Progress search) {
        return TimeoutNote.look(game, scope.adoptedThreads(), search);
    }

    /** The note on a game at its limit: an instance method only for a test to make it throw. */
    String timeoutNote(Stats.Progress game, FlatMcGame.Progress search, List<TimeoutNote.Look> looks) {
        return TimeoutNote.text(game, search, looks, System.nanoTime());
    }

    /** Joins for at most {@code ms} whatever the caller's interrupt status: an interrupt is remembered, not acted on,
     *  and the caller's interrupt flag is set again before returning. */
    private static void joinUninterruptibly(Thread t, long ms) {
        boolean interrupted = false;
        try {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ms);
            while (t.isAlive()) {
                long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
                if (remaining <= 0) {
                    return;
                }
                try {
                    t.join(remaining);
                } catch (InterruptedException ie) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Frames a stall report prints per thread: enough for an AI evaluation's whole chain (the evaluation thread that
     *  poisoned pods-p58-s2 was 43 frames deep). */
    static final int STALL_FRAMES = 80;
    /** Frames per thread on the report's last line: the stall's innermost calls, for a reader that keeps only the
     *  tail of stderr, as MTG_DeckMaker's serve session does for every driver and client (its last 40 lines). */
    static final int STALL_SUMMARY_FRAMES = 3;

    /**
     * What play() prints when the game with {@code seed} outlived its grace. The report names the game thread
     * {@code game} and {@code adopted}, the threads running tasks adopted from the game's scope (its AI evaluations).
     * Each gets its name and state and up to {@link #STALL_FRAMES} frames, as a thread dump prints them. A last line
     * repeats each thread's innermost {@link #STALL_SUMMARY_FRAMES} frames. Built as one string, so one print cannot
     * interleave with another slot's lines. It reads stacks only, never the game, whose state may still be moving.
     */
    static String stallReport(long seed, Thread game, List<Thread> adopted) {
        List<Thread> threads = new ArrayList<>();
        threads.add(game);
        threads.addAll(adopted);
        StringBuilder sb = new StringBuilder("GameRunner: the game with seed ").append(seed).append(" outlived its ")
                .append(GRACE_MS).append(" ms grace after its cancel; this runner is poisoned. Its threads:\n");
        StringBuilder summary = new StringBuilder("GameRunner: stall of seed ").append(seed).append(':');
        for (Thread th : threads) {
            Thread.State state = th.getState();
            StackTraceElement[] frames = th.getStackTrace();
            sb.append('"').append(th.getName()).append("\" ").append(state).append('\n');
            int shown = Math.min(frames.length, STALL_FRAMES);
            for (int i = 0; i < shown; i++) {
                sb.append("\tat ").append(frames[i]).append('\n');
            }
            if (frames.length > shown) {
                sb.append("\t... ").append(frames.length - shown).append(" more\n");
            }
            summary.append(" \"").append(th.getName()).append("\" ").append(state);
            for (int i = 0; i < Math.min(frames.length, STALL_SUMMARY_FRAMES); i++) {
                summary.append(i == 0 ? " at " : " <- ").append(frames[i]);
            }
            summary.append(';');
        }
        return sb.append(summary).append('\n').toString();
    }

    /** The AI options a seat's AI word asks for. A word {@link FlatMcSeat#parse} accepts asks for none: its seat is
     *  switched on in the game by {@link #applyFlatMcSeats}. A malformed flat_mc word and any other word are refused,
     *  the refusal naming every word ({@link FlatMcSeat#AI_MODES}). */
    static Set<AIOption> aiOptions(String ai) {
        switch (ai) {
            case "default":    return null;
            case "hybrid_sim": return EnumSet.of(AIOption.USE_HYBRID_SIMULATION);
            case "full_sim":   return EnumSet.of(AIOption.USE_FULL_SIMULATION);
            default:
                if (FlatMcSeat.parse(ai) != null) {                  // which refuses a malformed flat_mc word itself
                    return null;
                }
                throw new IllegalArgumentException("unknown ai mode " + ai + " " + FlatMcSeat.AI_MODES);
        }
    }

    /** Switches Flat Monte Carlo on for each seat whose AI word {@link FlatMcSeat#parse} accepts: every default seat,
     *  a full seat (MTG_DeckMaker's tools/combo-ai/flat-mc/SHIP.md, design 2), and every flat_mc test word's seat (its
     *  SPEC.md, section 4.1). That is the override on the controller of the registered player {@code "Seat" + i}, as
     *  upstream's benchmark sets it, and the seat itself, which carries the caps and, for a test word, is the
     *  search-only mark. Every other seat (hybrid_sim, full_sim) and the game-wide flags stay as they are. It runs on
     *  the game thread once the game exists, because {@link #aiOptions} judges the words on the caller's thread before
     *  there is a controller. Each such seat is also registered in the game's state ({@link FlatMcGame#registerSeat}),
     *  the zero-rollout and no-budget seats too, so its tally carries the seat and the game's search lines list it
     *  (sections 4.6 and 4.7). Returns the registered players' ids in seat order, by which the game's result reads
     *  their tallies; empty when no seat's word names a Flat MC seat. */
    static List<Integer> applyFlatMcSeats(Game g, List<SeatSpec> seats) {
        List<Integer> searching = new ArrayList<>();
        for (int i = 0; i < seats.size(); i++) {
            String word = seats.get(i).ai();
            FlatMcSeat seat = FlatMcSeat.parse(word);
            if (seat == null) {
                continue;
            }
            String name = "Seat" + i;
            Player player = null;
            for (Player p : g.getRegisteredPlayers()) {
                if (name.equals(p.getName())) {
                    player = p;
                    break;
                }
            }
            if (player == null) {                                   // never a Flat MC word played without its seat
                throw new IllegalStateException("no registered player " + name + " for the ai word " + word);
            }
            AiController ai = ((PlayerControllerAi) player.getController()).getAi();
            ai.setFlatMonteCarloOverride(true);
            ai.setFlatMcSeat(seat);
            FlatMcGame.current().registerSeat(i, player.getId());   // the tally the controller keys by player id
            searching.add(player.getId());
        }
        return List.copyOf(searching);
    }

    /** The wall-clock line of a game in which some seat's word names a Flat MC seat, every default game among them
     *  (MTG_DeckMaker's tools/combo-ai/flat-mc/SPEC.md, section 4.7; SHIP.md, design 2), for its stderr; null for any
     *  other game. It names the seed and each searching seat with its profile, which is what tells a batch's games apart
     *  (both games of a deal share a seed), then the game's slowest rollout in whole milliseconds and its rollouts over
     *  5 s: the two figures read from the machine's clock, which reach nothing else. Both are 0 when {@code st} is null,
     *  for a game that ended before anything made its state. */
    static String flatMcWallLine(GameSpec spec, FlatMcGame st) {
        List<String> search = new ArrayList<>();
        for (int i = 0; i < spec.seats().size(); i++) {
            SeatSpec s = spec.seats().get(i);
            if (FlatMcSeat.parse(s.ai()) != null) {
                search.add(i + ":" + s.profile());
            }
        }
        if (search.isEmpty()) {
            return null;
        }
        long slowestMs = st == null ? 0 : TimeUnit.NANOSECONDS.toMillis(st.slowestRolloutNanos());
        int over5s = st == null ? 0 : st.rolloutsOver5s();
        return "flat_mc wall seed=" + spec.seed() + " search=" + String.join(",", search) + " slowest_rollout_ms="
                + slowestMs + " rollouts_over_5s=" + over5s;
    }

    /** The checks {@link #play} makes on a spec before it takes a slot, returning the game's players: at least two seats,
     *  a timeout of at least one second, and every seat's deck, AI profile and AI mode loaded by
     *  {@link #registerPlayers}. Serve makes the same checks on a job before it accepts it. Static, so it reads and
     *  changes no runner's state; an IllegalArgumentException names what is wrong. Before boot it refuses every spec
     *  as play does: registerPlayers would fail on Forge's unloaded profiles with a bare NullPointerException. */
    static List<RegisteredPlayer> validate(GameSpec spec) {
        if (!booted) {
            throw new IllegalStateException("GameRunner.boot() first");
        }
        if (spec.seats().size() < 2) {
            throw new IllegalArgumentException("a game needs at least two seats");
        }
        if (spec.timeoutSeconds() < 1) {
            throw new IllegalArgumentException("timeoutSeconds must be >= 1, got " + spec.timeoutSeconds());
        }
        return registerPlayers(spec);
    }

    /** This game's own players, built from its deck files: nothing is shared across games. */
    static List<RegisteredPlayer> registerPlayers(GameSpec spec) {
        List<String> profiles = AiProfileUtil.getProfilesDisplayList();
        List<RegisteredPlayer> players = new ArrayList<>();
        for (int i = 0; i < spec.seats().size(); i++) {
            SeatSpec s = spec.seats().get(i);
            File f = s.deckFile().toFile();
            Deck d = f.exists() ? DeckSerializer.fromFile(f) : null;
            if (d == null || d.getMain().isEmpty()) {
                throw new IllegalArgumentException("could not load deck " + s.deckFile());
            }
            if (!profiles.contains(s.profile())) {
                throw new IllegalArgumentException("unknown AI profile " + s.profile() + " (available: "
                        + String.join(", ", profiles) + ")");
            }
            RegisteredPlayer rp = RegisteredPlayer.forCommander(d);
            rp.setPlayer(GamePlayerUtil.createAiPlayer("Seat" + i, 0, 0, aiOptions(s.ai()), s.profile()));
            players.add(rp);
        }
        return players;
    }

    static int seatOf(String playerName) {
        return playerName != null && playerName.startsWith("Seat") ? Integer.parseInt(playerName.substring(4)) : -1;
    }

    // ------------------------------------------------------------------ one game

    /** First seat, turn count and where the game stands, from the game's own events, delivered on the game's own
     *  thread (the event bus is synchronous), which publishes them here for the thread that waits for the game and must
     *  not read it. Public because Guava's EventBus needs to see the methods. */
    public static final class Stats {
        /** A turn: its number, whose it is, when it began ({@link System#nanoTime()}) and each seat's permanents
         *  then. */
        record Turn(int number, Integer seat, long began, List<Integer> permanents) { }

        /** What was put on the stack, a {@code spell}, an {@code ability} or a {@code trigger}, or a {@code land}
         *  played: by which seat, and the name of its card, empty for a face-down one. */
        record Play(String kind, Integer seat, String card) { }

        /** Where a game stands: its turn, its phase and its last play. A part is null until there is one, the phase
         *  from a turn's beginning until its first. */
        record Progress(Turn turn, PhaseType phase, Play last) { }

        volatile Integer firstSeat;
        volatile int turn;
        /** Replaced whole, so that a reader on another thread sees one moment of the game. */
        volatile Progress progress = new Progress(null, null, null);
        /** The game the events are of, for the handlers alone: only the game's thread runs them. */
        Game game;

        @Subscribe
        public void onStarted(GameEventGameStarted ev) {
            PlayerView first = ev.firstTurn();
            firstSeat = first == null ? null : seatOf(first.getName());
        }

        @Subscribe
        public void onTurn(GameEventTurnBegan ev) {
            turn = ev.turnNumber();
            List<Integer> permanents = new ArrayList<>();                // in seat order, as the players registered
            for (Player p : game.getRegisteredPlayers()) {
                permanents.add(p.getZone(ZoneType.Battlefield).size());
            }
            Turn began = new Turn(turn, seat(ev.turnOwner()), System.nanoTime(), List.copyOf(permanents));
            progress = new Progress(began, null, progress.last());
        }

        @Subscribe
        public void onPhase(GameEventTurnPhase ev) {
            progress = new Progress(progress.turn(), ev.phase(), progress.last());
        }

        @Subscribe
        public void onCast(GameEventSpellAbilityCast ev) {
            String kind = ev.sa().isSpell() ? "spell" : ev.si().isTrigger() ? "trigger" : "ability";
            played(kind, ev.si().getActivatingPlayer(), ev.sa().getHostCard());
        }

        @Subscribe
        public void onLand(GameEventLandPlayed ev) {
            played("land", ev.player(), ev.land());
        }

        private void played(String kind, PlayerView by, CardView card) {
            String name = card == null ? "" : card.getOracleName();      // getName would give a flavor name
            progress = new Progress(progress.turn(), progress.phase(), new Play(kind, seat(by), name));
        }

        private static Integer seat(PlayerView p) {
            return p == null ? null : seatOf(p.getName());
        }
    }

    private static final class Body implements Runnable {
        final GameSpec spec;
        final List<RegisteredPlayer> players;
        final SimScope scope;
        final Consumer<Game> observer;
        final Consumer<Game> atFirstTurn;
        final Stats stats = new Stats();
        volatile Game game;
        /** The game's search state, for the thread that waits for the game to ask for its progress: to look it up in
         *  the scope is the game's thread's alone. Null until the game is made, and where no seat searches. */
        volatile FlatMcGame flatMc;
        volatile String error;
        volatile boolean finished;
        /** The searching seats' player ids in seat order, as {@link #applyFlatMcSeats} registered them. */
        volatile List<Integer> searching = List.of();

        Body(GameSpec spec, List<RegisteredPlayer> players, SimScope scope, Consumer<Game> observer,
             Consumer<Game> atFirstTurn) {
            this.spec = spec;
            this.players = players;
            this.scope = scope;
            this.observer = observer;
            this.atFirstTurn = atFirstTurn;
        }

        @Override
        public void run() {
            SimScope.enter(scope);
            try {
                try {
                    MyRandom.setRandom(new Random(spec.seed()));          // as the harness: the first draw is identical
                    GameRules rules = new GameRules(GameType.Commander);
                    rules.setSimTimeout(spec.timeoutSeconds());
                    Match match = new Match(rules, players, "mtgsim");
                    Game g = match.createGame();
                    // No per-decision AI time budget, as the harness: an abandoned evaluation has already
                    // drawn from the seeded stream, so the game would follow the clock instead of its seed.
                    g.AI_TIMEOUT = Integer.MAX_VALUE;
                    g.AI_CAN_USE_TIMEOUT = false;
                    // The game-wide Flat Monte Carlo flags stay off: off already (Game's default; only the GUI's
                    // HostedMatch and the SimulateMatch CLI switch them on), and pinned here so no later default can
                    // turn them on. The search is switched on seat by seat instead, below: every default seat plays
                    // full Flat MC (MTG_DeckMaker's tools/combo-ai/flat-mc/SHIP.md, design 2), and under this scope its
                    // budgets (FLAT_MC_DECISION_BUDGET_MS, FLAT_MC_TURN_BUDGET_MS) count rollouts on the game's counted
                    // clock (FlatMcGame), not the wall clock, so the game still follows its seed.
                    g.AI_FLAT_MONTE_CARLO = false;
                    g.AI_FLAT_MONTE_CARLO_MAX = false;
                    g.AI_FLAT_MONTE_CARLO_LITE = false;
                    searching = applyFlatMcSeats(g, spec.seats());    // per seat: each word naming a Flat MC seat
                    flatMc = FlatMcGame.peek(scope);
                    stats.game = g;
                    g.subscribeToEvents(stats);
                    game = g;
                    observer.accept(g);                               // the records' subscriber attaches here (harness-in-engine spec 3.2)
                    match.startGame(g, atFirstTurn == null ? null : () -> {
                        atFirstTurn.accept(g);
                        throw new GameAbandoned();                    // the first-turn stop: no catch stands between here and below
                    });
                } catch (GameAbandoned abandoned) {
                    return;                                           // cancelled from outside, the verdict already Timeout; or the first-turn stop
                } catch (OutOfMemoryError oom) {
                    throw oom;                                        // not a game result: the uncaught handler halts
                } catch (Throwable t) {
                    Throwable root = t;
                    for (int hops = 0; hops < 16 && root.getCause() != null && root.getCause() != root; hops++) {
                        root = root.getCause();
                    }
                    String msg = t.getClass().getName() + ": " + t.getMessage();
                    if (root != t) {
                        msg += " | cause: " + root.getClass().getName() + ": " + root.getMessage();
                    }
                    error = msg.length() > 600 ? msg.substring(0, 600) : msg;
                }
                Game g = game;
                if (g != null && !g.isGameOver()) {
                    g.setGameOver(GameEndReason.Draw);                // stops the engine after an error
                }
                finished = true;
            } finally {
                try {
                    // Here, so a Timeout or an Error prints it too; stderr, as serve mode's stdout carries records.
                    String wall = flatMcWallLine(spec, FlatMcGame.peek(scope));
                    if (wall != null) {
                        System.err.println(wall);
                    }
                    if (RefusedPlayCensus.ON) {
                        // the refused-play census's line (-Dforge.d1.census.out); it catches its own failures
                        RefusedPlayCensus.finish(scope, spec.seed(), spec.seats().size(),
                                spec.seats().isEmpty() ? "" : String.valueOf(spec.seats().get(0).deckFile()), finished,
                                error != null);
                    }
                } finally {
                    SimScope.exit();
                }
            }
        }

        /** How far the game's search has come, null where no seat searches: any thread may ask. */
        FlatMcGame.Progress searchProgress() {
            FlatMcGame st = flatMc;
            return st == null ? null : st.progress();
        }

        GameResult result(boolean timedOut, String note, long ms, long violations) {
            Game g = game;
            if (timedOut || !finished || g == null) {
                // Live state may still be moving (a thread past its grace) or may never have existed:
                // read nothing live, as the harness does after a timeout.
                String reason = timedOut ? "Timeout" : "Error";
                String err = timedOut ? null : (error != null ? error : "game ended without finishing");
                List<String> lines = List.of(outcomeLine(null, reason, stats.turn, stats.firstSeat, err));
                return new GameResult(spec.seed(), null, reason, stats.turn, stats.firstSeat, timedOut,
                        timedOut ? note : err, ms, timedOut ? "TIMEOUT" : "ERROR", lines, violations);
            }
            GameOutcome out = g.getOutcome();
            Integer winner = null;
            String reason;
            String err = error;
            if (err != null) {
                reason = "Error";
            } else if (out == null) {
                reason = "Error";
                err = "game ended without an outcome";
            } else if (out.isDraw()) {
                reason = "Draw";
            } else {
                int w = players.indexOf(out.getWinningPlayer());
                if (w < 0) {
                    reason = "Error";
                    err = "winner is not one of the seats";
                } else {
                    winner = w;
                    reason = out.getWinCondition() == GameEndReason.WinsGameSpellEffect ? "WinsGameSpellEffect" : "AllOpponentsLost";
                }
            }
            int turns = out != null ? out.getLastTurnNumber() : stats.turn;
            List<String> lines = digestLines(g, players.size(), winner, reason, turns, stats.firstSeat, err);
            FlatMcGame st = FlatMcGame.peek(scope);                   // the game's thread is done with the scope
            if (st != null && st.anyRollout()) {
                lines.addAll(st.searchLines());                       // spec 4.6: one line per searching seat
            }
            return new GameResult(spec.seed(), winner, reason, turns, stats.firstSeat, false, err, ms, sha256(lines), lines,
                    violations, tallies(st));
        }

        /** One {@link FlatMcGame.Tally#toRecord()} per searching seat in seat order, from the game's state; null for a
         *  game in which no seat's word names a Flat MC seat. */
        private List<Map<String, Object>> tallies(FlatMcGame st) {
            if (searching.isEmpty()) {
                return null;
            }
            List<Map<String, Object>> records = new ArrayList<>();
            for (int playerId : searching) {
                records.add(st.tally(playerId).toRecord());
            }
            return records;
        }
    }

    // ------------------------------------------------------------------ digest (spec 7.3)

    static String outcomeLine(Integer winner, String reason, int turns, Integer firstSeat, String error) {
        return "outcome\t" + (winner == null ? -1 : winner) + "\t" + reason + "\t" + turns + "\t"
                + (firstSeat == null ? -1 : firstSeat) + "\t" + (error == null ? "" : error);
    }

    static List<String> digestLines(Game g, int nSeats, Integer winner, String reason, int turns, Integer firstSeat,
                                    String error) {
        List<String> lines = new ArrayList<>();
        lines.add(outcomeLine(winner, reason, turns, firstSeat, error));
        for (GameLogEntry e : g.getGameLog().getAllEntries()) {
            if (isElapsedTime(e)) {
                continue;
            }
            lines.add("log\t" + e.type().name() + "\t" + e.message());
        }
        Player[] bySeat = new Player[nSeats];
        for (Player p : g.getRegisteredPlayers()) {
            int seat = seatOf(p.getName());
            if (seat >= 0 && seat < nSeats) {
                bySeat[seat] = p;
            }
        }
        for (int seat = 0; seat < nSeats; seat++) {
            Player p = bySeat[seat];
            for (ZoneType zt : DIGEST_ZONES) {
                StringBuilder sb = new StringBuilder("zone\t").append(seat).append('\t').append(zt.name()).append('\t');
                if (p != null) {
                    boolean first = true;
                    for (Card c : p.getCardsIn(zt, false)) {          // false: phased-out permanents are in the zone too (spec 7.3)
                        if (!first) {
                            sb.append('|');
                        }
                        sb.append(c.getName());
                        first = false;
                    }
                }
                lines.add(sb.toString());
            }
        }
        return lines;
    }

    /** GameLogFormatter writes the match's wall-clock duration into the log at game end; spec 7.3 excludes elapsed time. */
    static boolean isElapsedTime(GameLogEntry e) {
        return e.type() == GameLogEntryType.GAME_OUTCOME
                && e.message().startsWith(Localizer.getInstance().getMessage("lblMatchDuration"));
    }

    static String sha256(List<String> lines) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (String line : lines) {
                md.update(line.getBytes(StandardCharsets.UTF_8));
                md.update((byte) '\n');
            }
            StringBuilder hex = new StringBuilder();
            for (byte b : md.digest()) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
