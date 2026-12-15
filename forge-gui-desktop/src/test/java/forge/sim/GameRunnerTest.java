package forge.sim;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import com.google.common.eventbus.Subscribe;

import forge.ai.AiController;
import forge.ai.PlayerControllerAi;
import forge.ai.simulation.FlatMcGame;
import forge.ai.simulation.FlatMcSeat;
import forge.game.Game;
import forge.game.GameStage;
import forge.game.event.GameEventLandPlayed;
import forge.game.event.GameEventSpellAbilityCast;
import forge.game.event.GameEventTurnBegan;
import forge.game.event.GameEventTurnPhase;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.sim.GameRunner.GameResult;
import forge.sim.GameRunner.GameSpec;
import forge.sim.GameRunner.SeatSpec;
import forge.util.AITimeoutTracker;
import forge.util.GameAbandoned;
import forge.util.SimScope;
import forge.util.UnscopedAccessError;

public class GameRunnerTest {
    static final Set<String> DECIDED = Set.of("AllOpponentsLost", "WinsGameSpellEffect", "Draw");

    @BeforeClass
    public void boot() {
        GameRunner.boot();
    }

    @AfterClass
    public void relaxStrict() {
        SimScope.setStrict(false);
    }

    /**
     * The boot's pins hold whatever the machine's Forge profile says: upstream's set picker (15118f582a3) builds the
     * card database's print exclusion from UI_EXCLUDED_SETS, so a profile with sets excluded would resolve a set-less
     * deck line to another print in a harness game (merge 2026-11-26, ruling MR-17). The suite's own profile is empty
     * (target/test-home), so the pins are asked of a profile that says otherwise.
     */
    @Test
    public void theBootPinsThePreferencesAProfileMayHoldOtherwise() {
        final forge.localinstance.properties.ForgePreferences profile = new forge.localinstance.properties.ForgePreferences();
        profile.setPref(forge.localinstance.properties.ForgePreferences.FPref.UI_EXCLUDED_SETS, "UB");
        profile.setPref(forge.localinstance.properties.ForgePreferences.FPref.LOAD_CARD_SCRIPTS_LAZILY, true);
        profile.setPref(forge.localinstance.properties.ForgePreferences.FPref.UI_LANGUAGE, "de-DE");
        GameRunner.pinPreferences(profile);
        Assert.assertEquals(profile.getPref(forge.localinstance.properties.ForgePreferences.FPref.UI_EXCLUDED_SETS), "",
                "no set excluded");
        Assert.assertFalse(profile.getPrefBoolean(forge.localinstance.properties.ForgePreferences.FPref.LOAD_CARD_SCRIPTS_LAZILY));
        Assert.assertEquals(profile.getPref(forge.localinstance.properties.ForgePreferences.FPref.UI_LANGUAGE), "en-US");
        Assert.assertFalse(forge.model.FModel.getMagicDb().getCommonCards().hasPrintExclusion(),
                "the booted card database excludes no print");
    }

    /**
     * MR-17's boot pinned (merge review, rulings lens F7): the boot's callback to FModel.initialize calls
     * pinPreferences. The row above calls pinPreferences itself, and its database check holds on the suite's empty
     * profile with or without the boot's call; FModel boots once a JVM, often before this class runs, so the callback
     * cannot be watched at run time. A source check, then: GameRunner's own source, comments stripped, must hand
     * FModel.initialize a callback whose first statement passes its argument to pinPreferences.
     */
    @Test
    public void theBootCallbackCallsPinPreferences() throws java.io.IOException {
        final String text = code("GameRunner.java");
        final int boot = text.indexOf("public static synchronized void boot()");
        Assert.assertTrue(boot >= 0, "GameRunner.boot() is in its source");
        final int end = text.indexOf("booted = true;", boot);
        Assert.assertTrue(end > boot, "boot() sets booted");
        final String body = text.substring(boot, end);
        Assert.assertTrue(java.util.regex.Pattern.compile(
                        "FModel\\.initialize\\(\\s*null\\s*,\\s*(\\w+)\\s*->\\s*\\{\\s*pinPreferences\\(\\s*\\1\\s*\\)\\s*;")
                        .matcher(body).find(),
                "the boot's FModel.initialize callback calls pinPreferences on the preferences it is handed:\n" + body);
    }

    /** A source of this package, its comments stripped. */
    private static String code(String file) throws java.io.IOException {
        return code(Paths.get("src", "main", "java", "forge", "sim", file));
    }

    /** A source file, its comments stripped. */
    private static String code(Path file) throws java.io.IOException {
        return new String(java.nio.file.Files.readAllBytes(file), StandardCharsets.UTF_8)
                .replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "");
    }

    /** {@code text} from {@code from} to the first {@code to} after it. */
    private static String part(String text, String from, String to) {
        final int start = text.indexOf(from);
        final int end = text.indexOf(to, start);
        Assert.assertTrue(start >= 0 && end > start, "the source has" + from);
        return text.substring(start, end);
    }

    /**
     * Until it has cancelled a game, the thread that waits for it touches nothing the game's thread owns: a lookup in
     * the scope's maps or in a tally can resize them under a game that may still finish, and no run would show it for
     * certain. A source check too, then: of play() from the game's start to its cancel, of what it calls there for a
     * timeout's note, and of TimeoutNote. Of the game's search state it asks for the progress alone, through
     * searchProgress(), and FlatMcGame hands out the value the game's thread published, not one it puts together from
     * the fields that thread is writing.
     */
    @Test
    public void theWaitingThreadTouchesNothingTheGamesThreadOwns() throws java.io.IOException {
        final String runner = code("GameRunner.java");
        final StringBuilder waiting = new StringBuilder(code("TimeoutNote.java"));
        for (final String[] part : new String[][] {{" t.start();", " scope.cancel();"}, {" look(Thread ", "\n    }"},
                {" timeoutNote(Stats", "\n    }"}, {" searchProgress() {", "\n        }"}}) {
            waiting.append(part(runner, part[0], part[1]));
        }
        final List<String> owned = waiting.toString().lines()
                .filter(line -> line.matches(".*(\\b(peek|scratch|tally|Game)\\b|\\.(game|flatMc)\\b).*")).toList();
        Assert.assertTrue(owned.isEmpty(), "the waiting thread reads what the game's thread owns: " + owned);
        final String search = part(runner, " searchProgress() {", "\n        }");
        final java.util.regex.Matcher call = java.util.regex.Pattern.compile("\\.(\\w+)\\(").matcher(search);
        final List<String> calls = new ArrayList<>();
        while (call.find()) {
            calls.add(call.group(1));
        }
        Assert.assertEquals(calls, List.of("progress"), search);
        final String state = code(Paths.get("..", "forge-ai", "src", "main", "java", "forge", "ai", "simulation",
                "FlatMcGame.java"));
        Assert.assertEquals(part(state, " Progress progress() {", "\n    }").replaceAll("\\s+", " ").trim(),
                "Progress progress() { return progress;");
    }

    static GameSpec spec(long seed, int timeoutSeconds) {
        List<Path> precons = Precons.commander();
        Assert.assertTrue(precons.size() >= 2, "Forge ships Commander precons; found " + precons);
        return new GameSpec(seed, timeoutSeconds, List.of(
                new SeatSpec(precons.get(0), "Default", "default"),
                new SeatSpec(precons.get(1), "Default", "default")));
    }

    /** A four-seat pod of the first four Commander precons. */
    static GameSpec pod(long seed, int timeoutSeconds) {
        List<Path> precons = Precons.commander();
        return new GameSpec(seed, timeoutSeconds, List.of(
                new SeatSpec(precons.get(0), "Default", "default"),
                new SeatSpec(precons.get(1), "Default", "default"),
                new SeatSpec(precons.get(2), "Default", "default"),
                new SeatSpec(precons.get(3), "Default", "default")));
    }

    /** Blocks until a game thread exists: the caller that started it is then inside play()'s wait for the game. */
    static void awaitGameThread() throws InterruptedException {
        long deadline = System.nanoTime() + 60_000_000_000L;
        while (System.nanoTime() < deadline) {
            for (Thread t : Thread.getAllStackTraces().keySet()) {
                if (t.getName().startsWith("Game-sim-")) {
                    return;
                }
            }
            Thread.sleep(10);
        }
        Assert.fail("no game thread started within 60 s");
    }

    @Test(timeOut = 600_000)
    public void sameSeedSameDigest() throws Exception {
        GameRunner runner = new GameRunner(1);
        GameResult a = runner.play(spec(7_000_000L, 300));
        GameResult b = runner.play(spec(7_000_000L, 300));
        Assert.assertTrue(DECIDED.contains(a.endReason()), a.toString());
        Assert.assertNull(a.error(), a.toString());
        Assert.assertEquals(a.digest().length(), 64);
        Assert.assertTrue(a.digestLines().size() > 10, "the digest covers the game log and the zones");
        Assert.assertEquals(b.digest(), a.digest(), "the same seed replays byte-identically in one JVM");
        Assert.assertEquals(b.digestLines(), a.digestLines());
        Assert.assertEquals(a.violations(), 0L, "strict mode refused nothing while the game played: " + a);
        Assert.assertEquals(b.violations(), 0L, "strict mode refused nothing while the game played: " + b);
        Assert.assertFalse(runner.isPoisoned());
        Assert.assertEquals(runner.exitCodeAfterDrain(), 0);
    }

    /** MTG_DeckMaker's self-kill fix (RULINGS-R3 C): the scope a game plays under carries the game's seed, which the
     *  fix's trace names each line's game by. Read by the observer, on the game thread under that scope; the first-turn
     *  stop then ends the game. */
    @Test(timeOut = 300_000)
    public void aGamesScopeCarriesItsSeed() throws Exception {
        GameRunner runner = new GameRunner(1);
        AtomicLong seen = new AtomicLong(-1L);
        runner.play(spec(7_000_123L, 300), game -> seen.set(SimScope.current().seed()), game -> { });
        Assert.assertEquals(seen.get(), 7_000_123L, "the game's scope carries the spec's seed");
    }

    /** The count play() reports is the process-wide count's delta over the game, so a refusal anywhere while the game
     *  plays is in it: here a deliberate one on this thread, unbound under strict mode. */
    @Test(timeOut = 600_000)
    public void aStrictRefusalDuringAPlayIsInItsViolations() throws Exception {
        GameRunner runner = new GameRunner(1);
        AtomicReference<GameResult> result = new AtomicReference<>();
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread caller = new Thread(() -> {
            try {
                result.set(runner.play(spec(7_000_000L, 300)));
            } catch (Throwable t) {
                thrown.set(t);
            }
        }, "play-caller");
        caller.start();
        awaitGameThread();                                    // the game is under way: its count started before its thread
        try {
            SimScope.requireUnboundAllowed("GameRunnerTest.deliberate");
            Assert.fail("strict mode is on and this thread has no scope: the access must be refused");
        } catch (UnscopedAccessError expected) {
            // refused, and counted before it was thrown
        }
        caller.join(300_000);
        Assert.assertFalse(caller.isAlive(), "the play returned");
        Assert.assertNull(thrown.get(), String.valueOf(thrown.get()));
        Assert.assertTrue(result.get().violations() >= 1, "the refusal while the game played is in its count, which is "
                + result.get().violations() + " (" + result.get().endReason() + " after " + result.get().ms() + " ms)");
    }

    @Test(timeOut = 120_000)
    public void timeoutIsCooperativeAndLeavesNoThread() throws Exception {
        GameRunner runner = new GameRunner(1);
        GameResult r = runner.play(pod(7_000_001L, 1));       // a four-seat pod runs well over ten seconds, so the one-second timeout always fires
        Assert.assertTrue(r.timedOut(), r.toString());
        Assert.assertEquals(r.endReason(), "Timeout");
        Assert.assertNull(r.winnerSeat());
        Assert.assertEquals(r.digest(), "TIMEOUT");
        Assert.assertTrue(r.error() != null && r.error().startsWith("timeout"), "its note: " + r);
        Assert.assertFalse(runner.isPoisoned(), "the game thread unwound inside the grace period");
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            Assert.assertFalse(t.getName().startsWith("Game-sim-"), "game thread still alive: " + t.getName());
        }
    }

    /**
     * The shape of the stall that poisoned pods-p58-s2. The game thread waits on an evaluation thread adopted from its
     * scope, as AiController's does, and the evaluation loops through AITimeoutTracker.check() under the runner's AI
     * deadline (2^31-1 s away), drawing no random number and asking for no id. The cancel at the game's limit must end
     * it at its next check(): the game reads as a Timeout soon after its limit, and the runner is not poisoned.
     */
    @Test(timeOut = 120_000)
    public void aStalledEvaluationEndsAtItsNextCheckAfterTheCancelAndPoisonsNothing() throws Exception {
        GameRunner runner = new GameRunner(1);
        AtomicBoolean giveUp = new AtomicBoolean(false);
        AtomicReference<Thread> evalThread = new AtomicReference<>();
        AtomicReference<Throwable> evaluationEnded = new AtomicReference<>();
        GameResult r;
        try {
            r = runner.play(spec(7_000_003L, 10), g -> {
                FutureTask<Void> evaluation = new FutureTask<>(() -> {
                    Object limit = AITimeoutTracker.arm(System.nanoTime() + TimeUnit.SECONDS.toNanos(Integer.MAX_VALUE), true);
                    try {
                        while (!giveUp.get()) {
                            AITimeoutTracker.check();
                            LockSupport.parkNanos(1_000_000L);      // a stall, not a busy core: 1 ms between checks
                        }
                        return null;
                    } finally {
                        AITimeoutTracker.disarm(limit);
                    }
                });
                Thread eval = new Thread(SimScope.adopting(evaluation), "Game AI Eval");
                eval.setDaemon(true);
                evalThread.set(eval);
                eval.start();
                try {
                    evaluation.get();
                } catch (ExecutionException e) {
                    evaluationEnded.set(e.getCause());
                    if (e.getCause() instanceof Error err) {
                        throw err;                                    // as AiController rethrows its evaluation's Error
                    }
                    throw new IllegalStateException(e);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            });
        } finally {
            giveUp.set(true);                                         // a failed run must not leave the loop spinning
        }
        Assert.assertTrue(r.timedOut(), r.toString());
        Assert.assertEquals(r.endReason(), "Timeout", r.toString());
        Assert.assertTrue(evaluationEnded.get() instanceof GameAbandoned,
                "the evaluation was abandoned at a check(): " + evaluationEnded.get());
        Assert.assertFalse(runner.isPoisoned(), "the game thread unwound inside the grace period");
        Assert.assertTrue(r.ms() < 10_000 + 5_000, "the game ended within 5 s of its 10 s limit: " + r.ms() + " ms");
        evalThread.get().join(10_000);
        Assert.assertFalse(evalThread.get().isAlive(), "the evaluation thread ended");
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            Assert.assertFalse(t.getName().startsWith("Game-sim-"), "game thread still alive: " + t.getName());
        }
    }

    /**
     * A stall the cancel cannot reach outlives the grace and poisons the runner. Here the game thread waits on an
     * evaluation thread adopted from its scope, and that thread waits on a latch, which draws nothing and calls no
     * check(). The runner's report on stderr names both threads with their states and stacks, so a poisoned log says
     * where the game stalled. Its last line holds their innermost frames, for a reader that keeps only stderr's tail.
     * Takes the 10 s limit plus the 15 s grace.
     */
    @Test(timeOut = 180_000)
    public void aGameThatOutlivesItsGraceIsPoisonedAndItsStuckThreadsAreReported() throws Exception {
        GameRunner runner = new GameRunner(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Thread> evalThread = new AtomicReference<>();
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        PrintStream savedErr = System.err;
        GameResult r;
        System.setErr(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            r = runner.play(spec(7_000_004L, 10), g -> {
                Thread eval = new Thread(SimScope.adopting(() -> awaitQuietly(release)), "Game AI Eval");
                eval.setDaemon(true);
                evalThread.set(eval);
                eval.start();
                try {
                    eval.join();                                      // as the game thread waits on its evaluation
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        } finally {
            System.setErr(savedErr);
            release.countDown();                                      // the stall ends; the released game unwinds at its next draw
        }
        String report = captured.toString(StandardCharsets.UTF_8);
        Assert.assertTrue(r.timedOut(), r.toString());
        Assert.assertTrue(runner.isPoisoned(), "the game thread outlived its grace");
        Assert.assertEquals(runner.exitCodeAfterDrain(), 5);
        Assert.assertTrue(report.contains("GameRunner: the game with seed 7000004 outlived its 15000 ms grace"), report);
        Assert.assertTrue(report.contains("\"Game-sim-0\" WAITING\n"), "the game thread, by name and state: " + report);
        Assert.assertTrue(report.contains("\"Game AI Eval\" WAITING\n"),
                "the evaluation thread adopted from its scope: " + report);
        Assert.assertTrue(report.contains("\tat forge.sim.GameRunnerTest.awaitQuietly("),
                "with the frames it stalled in: " + report);
        Assert.assertTrue(report.contains("GameRunner: stall of seed 7000004: \"Game-sim-0\" WAITING at "),
                "and a last line of innermost frames: " + report);
        Assert.assertTrue(r.error().contains(" at=GameRunnerTest.awaitQuietly<-"), "its note names it too: " + r);
        evalThread.get().join(30_000);
        Assert.assertFalse(evalThread.get().isAlive(), "released, the evaluation thread ended");
        awaitNoGameThread();
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Waits up to 60 s for every game thread to end, then fails naming one that did not. */
    static void awaitNoGameThread() throws InterruptedException {
        long deadline = System.nanoTime() + 60_000_000_000L;
        while (true) {
            String alive = null;
            for (Thread t : Thread.getAllStackTraces().keySet()) {
                if (t.getName().startsWith("Game-sim-")) {
                    alive = t.getName();
                }
            }
            if (alive == null) {
                return;
            }
            if (System.nanoTime() > deadline) {
                Assert.fail("game thread still alive: " + alive);
            }
            Thread.sleep(10);
        }
    }

    @Test(timeOut = 120_000)
    public void interruptedCallerCancelsTheGameAndKeepsTheSlot() throws Exception {
        GameRunner runner = new GameRunner(1);
        GameSpec toBeInterrupted = spec(7_000_002L, 300);
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread caller = new Thread(() -> {
            try {
                runner.play(toBeInterrupted);
            } catch (Throwable t) {
                thrown.set(t);
            }
        }, "play-caller");
        caller.start();
        awaitGameThread();                                    // the caller is now inside play()'s wait for the game
        Thread.sleep(500);
        caller.interrupt();
        caller.join(60_000);
        Assert.assertFalse(caller.isAlive(), "an interrupted play() returns");
        Assert.assertTrue(thrown.get() instanceof InterruptedException, "play() reports the interrupt: " + thrown.get());
        Assert.assertFalse(runner.isPoisoned(), "the game thread unwound inside the grace period");
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            Assert.assertFalse(t.getName().startsWith("Game-sim-"), "game thread still alive: " + t.getName());
        }
        GameResult r = runner.play(spec(7_000_000L, 300));     // the one slot came back
        Assert.assertTrue(DECIDED.contains(r.endReason()), r.toString());
        Assert.assertNull(r.error(), r.toString());
    }

    @Test
    public void haltHandlerIsReassertedByBoot() {
        Thread.UncaughtExceptionHandler savedDefault = Thread.getDefaultUncaughtExceptionHandler();
        Thread.UncaughtExceptionHandler savedThread = Thread.currentThread().getUncaughtExceptionHandler();
        try {
            GameRunner.installHaltOnUncaught();
            Assert.assertSame(Thread.getDefaultUncaughtExceptionHandler(), GameRunner.HALT_ON_UNCAUGHT);
            Thread.setDefaultUncaughtExceptionHandler((t, e) -> { });    // what Forge's boot does to a handler installed before it
            GameRunner.boot();
            Assert.assertSame(Thread.getDefaultUncaughtExceptionHandler(), GameRunner.HALT_ON_UNCAUGHT,
                    "boot re-asserts the halt handler");
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(savedDefault);       // no other test class in this JVM runs under a halting handler
            Thread.currentThread().setUncaughtExceptionHandler(savedThread);
            GameRunner.haltInstalled = false;
        }
    }

    @Test(timeOut = 120_000)
    public void refusesABadSpecBeforeTakingASlot() throws Exception {
        GameRunner runner = new GameRunner(1);
        Assert.assertThrows(IllegalArgumentException.class,
                () -> runner.play(new GameSpec(1L, 0, spec(1L, 300).seats())));
        Assert.assertThrows(IllegalArgumentException.class,
                () -> runner.play(new GameSpec(1L, 300, List.of(spec(1L, 300).seats().get(0)))));
        Assert.assertThrows(IllegalArgumentException.class, () -> new GameRunner(0));
        Assert.assertThrows(IllegalArgumentException.class,
                () -> runner.play(new GameSpec(1L, 300, List.of(
                        new SeatSpec(Paths.get("no-such-deck.dck"), "Default", "default"),
                        spec(1L, 300).seats().get(1)))));
        Assert.assertThrows(NullPointerException.class, () -> runner.play(spec(1L, 300), null));
        GameResult r = runner.play(spec(7_000_000L, 300));        // the refusals left the one slot free
        Assert.assertTrue(DECIDED.contains(r.endReason()), r.toString());
        Assert.assertNull(r.error(), r.toString());
    }

    @Test(timeOut = 300_000)
    public void anObserverSeesTheGameBeforeItStartsOnTheGameThreadUnderItsScope() throws Exception {
        GameRunner runner = new GameRunner(1);
        GameSpec spec = spec(7_000_000L, 300);
        AtomicReference<String> thread = new AtomicReference<>();
        AtomicBoolean underScope = new AtomicBoolean(false);
        AtomicBoolean overBeforeStart = new AtomicBoolean(true);
        AtomicBoolean sawStart = new AtomicBoolean(false);
        Object startWatcher = new Object() {
            @com.google.common.eventbus.Subscribe
            public void onStarted(forge.game.event.GameEventGameStarted ev) {
                sawStart.set(true);
            }
        };
        GameResult observed = runner.play(spec, g -> {
            thread.set(Thread.currentThread().getName());
            underScope.set(SimScope.current() != null);
            overBeforeStart.set(g.isGameOver());
            g.subscribeToEvents(startWatcher);
        });
        Assert.assertTrue(thread.get().startsWith("Game-sim-"), thread.get());
        Assert.assertTrue(underScope.get(), "the observer runs under the game's scope");
        Assert.assertFalse(overBeforeStart.get(), "the observer runs before the game starts");
        Assert.assertTrue(sawStart.get(), "a subscriber attached by the observer sees GameEventGameStarted");
        Assert.assertTrue(DECIDED.contains(observed.endReason()), observed.toString());
        Assert.assertNull(observed.error(), observed.toString());
        GameResult plain = runner.play(spec);
        Assert.assertEquals(observed.digest(), plain.digest(), "an observer that only listens changes no digest");
    }

    /** Holds the turn, the phase and the last play that a {@link GameRunner.Stats} publishes against the game itself,
     *  all three at each event it follows. It subscribes after that Stats, so the bus calls it second. Public for the
     *  bus, which only logs what a handler throws: so a difference is kept, for the test to read. */
    public static final class ProgressCheck {
        final Game game;
        final GameRunner.Stats stats = new GameRunner.Stats();
        final Set<String> kinds = new TreeSet<>();
        final List<String> wrong = new ArrayList<>();
        List<Integer> permanents;
        GameRunner.Stats.Play last;

        ProgressCheck(Game game) {
            this.game = game;
            stats.game = game;
            game.subscribeToEvents(stats);
            game.subscribeToEvents(this);
        }

        private void same(String what, Object published, Object real) {
            if (!Objects.equals(published, real)) {
                wrong.add(what + " " + published + ", not " + real + ", in turn " + game.getPhaseHandler().getTurn());
            }
        }

        private void where(PhaseType phase) {
            same("last play", stats.progress.last(), last);
            GameRunner.Stats.Turn turn = stats.progress.turn();
            if (turn == null) {
                same("turn", null, game.getPhaseHandler().getTurn());
                return;
            }
            same("turn", turn.number(), game.getPhaseHandler().getTurn());
            same("seat", turn.seat(), seatOf(game.getPhaseHandler().getPlayerTurn()));
            same("permanents", turn.permanents(), permanents);
            same("phase", stats.progress.phase(), phase);
        }

        private void played(String kind, int seat, String card) {
            kinds.add(kind);
            last = new GameRunner.Stats.Play(kind, seat, card);
            where(game.getPhaseHandler().getPhase());
        }

        @Subscribe
        public void onTurn(GameEventTurnBegan ev) {
            Integer[] bySeat = new Integer[game.getRegisteredPlayers().size()];
            for (Player p : game.getRegisteredPlayers()) {
                bySeat[seatOf(p)] = p.getCardsIn(ZoneType.Battlefield, false).size();
            }
            permanents = List.of(bySeat);
            where(null);                                              // the last turn's phase is over
        }

        @Subscribe
        public void onPhase(GameEventTurnPhase ev) {
            where(game.getPhaseHandler().getPhase());
        }

        @Subscribe
        public void onCast(GameEventSpellAbilityCast ev) {
            SpellAbility top = game.getStack().peekAbility();
            played(top.isSpell() ? "spell" : top.isTrigger() ? "trigger" : "ability", seatOf(top.getActivatingPlayer()),
                    top.getHostCard().getName());
        }

        @Subscribe
        public void onLand(GameEventLandPlayed ev) {
            played("land", GameRunner.seatOf(ev.player().getName()), ev.land().getOracleName());
        }

        static int seatOf(Player p) {
            return GameRunner.seatOf(p.getName());
        }
    }

    /**
     * Where the game stands is published at every event that moves it, for the thread that waits for the game and must
     * not read it: the turn, whose it is and each seat's permanents when it began, the phase, and the last spell,
     * ability or trigger put on the stack or land played, by whom. Held against the game itself over a whole duel, in
     * which all four kinds come up. All of it at each event, since a timeout's note reads it long after the events that
     * wrote its parts: a play has to keep the turn and the phase, and a new phase or turn the last play.
     */
    @Test(timeOut = 300_000)
    public void theStatsPublishWhereTheGameStands() throws Exception {
        AtomicReference<ProgressCheck> check = new AtomicReference<>();
        long before = System.nanoTime();
        GameResult r = new GameRunner(1).play(spec(7_000_000L, 300), g -> check.set(new ProgressCheck(g)));
        Assert.assertTrue(DECIDED.contains(r.endReason()), r.toString());
        Assert.assertTrue(check.get().wrong.isEmpty(), check.get().wrong.toString());
        Assert.assertEquals(check.get().kinds, Set.of("ability", "land", "spell", "trigger"));
        GameRunner.Stats.Turn last = check.get().stats.progress.turn();
        Assert.assertEquals(last.number(), r.turns());
        Assert.assertTrue(last.began() - before > 0 && System.nanoTime() - last.began() > 0, last.toString());
    }

    @Test(timeOut = 300_000)
    public void aThrowingObserverEndsItsGameAsAnErrorAndNothingMore() throws Exception {
        GameRunner runner = new GameRunner(1);
        GameResult r = runner.play(spec(7_000_000L, 300), g -> {
            throw new IllegalStateException("boom");
        });
        Assert.assertEquals(r.endReason(), "Error", r.toString());
        Assert.assertTrue(r.error() != null && r.error().contains("boom"), r.toString());
        Assert.assertFalse(runner.isPoisoned(), "a throwing observer does not poison the runner");
        GameResult next = runner.play(spec(7_000_000L, 300));     // the same runner: its one slot came back
        Assert.assertTrue(DECIDED.contains(next.endReason()), next.toString());
        Assert.assertNull(next.error(), next.toString());
    }

    /**
     * Upstream's Flat Monte Carlo search (#12308) stays off on the game: only the GUI's HostedMatch and the SimulateMatch
     * CLI switch the game-wide flags on, and the runner pins them off. Each default seat switches the search on for
     * itself instead (MTG_DeckMaker's tools/combo-ai/flat-mc/SHIP.md, design 2; aDefaultDuelPlaysFullFlatMc), and under
     * the game's scope its budgets count rollouts on the game's counted clock, so a seed still follows its own stream,
     * never the machine's speed. The observer throws once it has looked, so no game is played.
     */
    @Test(timeOut = 300_000)
    public void flatMonteCarloIsOffOnTheGameAndOnForEveryDefaultSeat() throws Exception {
        GameRunner runner = new GameRunner(1);
        AtomicReference<String> seen = new AtomicReference<>();
        GameResult r = runner.play(spec(7_000_000L, 300), g -> {
            StringBuilder sb = new StringBuilder();
            sb.append(g.getAIFlatMonteCarlo()).append(',').append(g.getAIFlatMonteCarloMax()).append(',')
                    .append(g.getAIFlatMonteCarloLite());
            for (Player p : g.getPlayers()) {
                sb.append(',').append(((PlayerControllerAi) p.getController()).getAi().flatMonteCarloActive());
            }
            seen.set(sb.toString());
            throw new IllegalStateException("looked");
        });
        Assert.assertEquals(seen.get(), "false,false,false,true,true", r.toString());
        Assert.assertEquals(r.endReason(), "Error", r.toString());
    }

    /** One seat as {@link #seatsOf} reads it: its controller's own Flat MC switch, its Flat MC seat and whether
     *  flatMonteCarloActive() answers true. */
    static String seatLine(Boolean override, FlatMcSeat seat, boolean active) {
        return override + "," + seat + "," + active;
    }

    /** What {@link #seatsOf} reads for a default seat: its switch on, the full seat with the shipped caps, and Flat MC
     *  active (MTG_DeckMaker's tools/combo-ai/flat-mc/SHIP.md, design 2). */
    static final String FULL_SEAT = seatLine(true, new FlatMcSeat(4000, 500, false, true), true);

    /** The first {@code nSeats} seats of {@code g} in seat order, each as {@link #seatLine} writes it, joined by "|". */
    static String seatsOf(Game g, int nSeats) {
        List<String> seats = new ArrayList<>();
        for (int i = 0; i < nSeats; i++) {
            for (Player p : g.getRegisteredPlayers()) {
                if (("Seat" + i).equals(p.getName())) {
                    AiController ai = ((PlayerControllerAi) p.getController()).getAi();
                    seats.add(seatLine(ai.getFlatMonteCarloOverride(), ai.getFlatMcSeat(), ai.flatMonteCarloActive()));
                }
            }
        }
        return String.join("|", seats);
    }

    /** {@code spec} with each seat's AI word replaced by {@code ais}' in seat order, its deck and profile kept. */
    static GameSpec withAis(GameSpec spec, String... ais) {
        Assert.assertEquals(ais.length, spec.seats().size(), "one word a seat");
        List<SeatSpec> seats = new ArrayList<>();
        for (int i = 0; i < ais.length; i++) {
            SeatSpec s = spec.seats().get(i);
            seats.add(new SeatSpec(s.deckFile(), s.profile(), ais[i]));
        }
        return new GameSpec(spec.seed(), spec.timeoutSeconds(), List.copyOf(seats));
    }

    /** A one-game job at {@code seed} over the first {@code nSeats} Commander precons with a 600 s limit, read by JobFile
     *  as a job file's lines are, {@code extra} lines last. A seat with no ai line plays the default word, as a seat with
     *  a blank one does. */
    static JobFile defaultJob(long seed, int nSeats, String... extra) {
        List<String> lines = new ArrayList<>(List.of("games=1", "seed=" + seed, "timeout_s=600"));
        List<Path> precons = Precons.commander();
        for (int i = 0; i < nSeats; i++) {
            lines.add("seat." + i + ".deck_file=" + precons.get(i));
            lines.add("seat." + i + ".deck_hash=hash" + i);
        }
        lines.addAll(List.of(extra));
        return JobFile.parse(lines);
    }

    /** A one-slot runner that hands each game to {@code look} on the game thread once its seats are set, after the
     *  caller's own observer and before the game starts; with {@code stop} it then ends the game there, before anything
     *  is played, which reads as an Error. */
    static GameRunner looking(Consumer<Game> look, boolean stop) {
        return new GameRunner(1) {
            @Override
            public GameResult play(GameSpec spec, Consumer<Game> observer) throws InterruptedException {
                return super.play(spec, g -> {
                    observer.accept(g);
                    look.accept(g);
                    if (stop) {
                        throw new IllegalStateException("looked");
                    }
                });
            }
        };
    }

    /** The flat_mc tallies of a job's record. */
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> tallies(Map<String, Object> rec) {
        return (List<Map<String, Object>>) rec.get("flat_mc");
    }

    /**
     * Both default seats of a duel play full Flat MC (MTG_DeckMaker's tools/combo-ai/flat-mc/SHIP.md, design 2): each
     * controller's own switch is on and carries the full seat with the shipped caps, so flatMonteCarloActive() answers
     * true. Seat 0's job lines name no ai and seat 1's a blank one, both read by JobFile as default. The record of the
     * finished game ends with its digest and one flat_mc tally per seat in seat order, and both seats searched.
     */
    @Test(timeOut = 900_000)
    public void aDefaultDuelPlaysFullFlatMc() throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        List<Map<String, Object>> out = new ArrayList<>();
        new JobRunner(looking(g -> seen.set(seatsOf(g, 2)), false))
                .run(defaultJob(7_000_000L, 2, "seat.1.ai="), out::add);
        Assert.assertEquals(seen.get(), FULL_SEAT + "|" + FULL_SEAT);
        Map<String, Object> rec = out.get(0);
        Assert.assertTrue(DECIDED.contains(rec.get("end_reason")), rec.get("end_reason") + ": " + rec.get("error"));
        List<String> keys = new ArrayList<>(GameRecordsTest.RECORD_KEYS);
        keys.add("digest");
        keys.add("flat_mc");
        Assert.assertEquals(new ArrayList<>(rec.keySet()), keys);
        Assert.assertTrue(((String) rec.get("digest")).matches("[0-9a-f]{64}"), String.valueOf(rec.get("digest")));
        List<Map<String, Object>> tallies = tallies(rec);
        Assert.assertEquals(tallies.size(), 2, tallies.toString());
        // The shipped Default.ai lists the release's search floor, FLAT_MC_PRUNE_MIN_SAMPLES=2, so a default seat
        // drops lines on two samples and its tally ends with prunes_at_two after the default rules' keys. (The
        // javadoc of FlatMcGame.Tally.toRecord, which says a seat on the default rules writes exactly TALLY_KEYS,
        // was written before the shipped profiles carried the floor.) The shipped profiles also turn option D on
        // (2026-12-01), whose merge of equal first samples adds merged_lines after prunes_at_two: in this seeded game
        // (7_000_000) each seat merges 2 lines, and neither makes a clamp stop or a lead stop.
        List<String> tallyKeys = new ArrayList<>(FlatMcGame.TALLY_KEYS);
        tallyKeys.add("prunes_at_two");
        tallyKeys.add("merged_lines");
        for (int i = 0; i < 2; i++) {
            Map<String, Object> t = tallies.get(i);
            Assert.assertEquals(new ArrayList<>(t.keySet()), tallyKeys, "seat " + i + ": " + t);
            Assert.assertTrue((Long) t.get("prunes_at_two") > 0L, "seat " + i + " pruned at two: " + t);
            Assert.assertEquals(t.get("seat"), i, t.toString());
            Assert.assertTrue((Long) t.get("rollouts") > 0L, "seat " + i + " searched: " + t);
        }
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> seats = (List<Map<String, Object>>) rec.get("seats");
        for (int i = 0; i < 2; i++) {
            Assert.assertEquals(seats.get(i).get("ai"), "default", "seat " + i + "'s record names the word it played");
        }
    }

    /**
     * A pod's four default seats are four full seats, each with its own switch, the shipped caps and Flat MC active, and
     * each registered in its game's state, so the job's record carries a flat_mc list of four tallies in seat order.
     * Seat 0's job lines name default, seat 1's a blank word and seats 2 and 3 none. The runner ends the game once it has
     * looked, before anything is played, so the record reads Error and its tallies count nothing: what a played pod
     * costs is the census's to say (the ship plan's Review Focus 4).
     */
    @Test(timeOut = 300_000)
    public void aDefaultPodRegistersFourSeats() throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        List<Map<String, Object>> out = new ArrayList<>();
        new JobRunner(looking(g -> seen.set(seatsOf(g, 4)), true))
                .run(defaultJob(7_000_001L, 4, "seat.0.ai=default", "seat.1.ai="), out::add);
        Assert.assertEquals(seen.get(), String.join("|", Collections.nCopies(4, FULL_SEAT)));
        Map<String, Object> rec = out.get(0);
        Assert.assertEquals(rec.get("end_reason"), "Error", String.valueOf(rec.get("error")));
        Assert.assertTrue(String.valueOf(rec.get("error")).contains("looked"), String.valueOf(rec.get("error")));
        Assert.assertTrue(((String) rec.get("digest")).matches("[0-9a-f]{64}"), String.valueOf(rec.get("digest")));
        List<Map<String, Object>> tallies = tallies(rec);
        Assert.assertEquals(tallies.size(), 4, String.valueOf(tallies));
        for (int i = 0; i < 4; i++) {
            Assert.assertEquals(tallies.get(i).get("seat"), i, tallies.toString());
            Assert.assertEquals(tallies.get(i).get("rollouts"), 0L, tallies.toString());
        }
    }

    /**
     * A flat_mc test word keeps its search-only seat beside a default one: its switch on and its seat set with the
     * word's caps, not full, so flatMonteCarloActive() answers false; flat_mc_zero and flat_mc:R:S alike. The observer
     * throws once it has looked, so no game is played.
     */
    @Test(timeOut = 300_000)
    public void aFlatMcSeatStaysSearchOnly() throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        GameResult r = new GameRunner(1).play(withAis(pod(7_000_000L, 300), "flat_mc", "flat_mc_zero", "flat_mc:40:8",
                "default"), g -> {
                    seen.set(seatsOf(g, 4));
                    throw new IllegalStateException("looked");
                });
        Assert.assertEquals(seen.get(), String.join("|",
                seatLine(true, new FlatMcSeat(4000, 500, false, false), false),
                seatLine(true, new FlatMcSeat(4000, 500, true, false), false),
                seatLine(true, new FlatMcSeat(40, 8, false, false), false),
                FULL_SEAT), r.toString());
        Assert.assertEquals(r.endReason(), "Error", r.toString());
    }

    /**
     * hybrid_sim and full_sim seats do their own lookahead, and the default seats' switch does not reach them: no
     * switch of their own, no Flat MC seat, and flatMonteCarloActive() false (the ship plan's Review Focus 5). The
     * observer throws once it has looked, so no game is played.
     */
    @Test(timeOut = 300_000)
    public void aHybridSeatIsUntouched() throws Exception {
        AtomicReference<String> seen = new AtomicReference<>();
        GameResult r = new GameRunner(1).play(withAis(pod(7_000_000L, 300), "hybrid_sim", "full_sim", "default",
                "default"), g -> {
                    seen.set(seatsOf(g, 4));
                    throw new IllegalStateException("looked");
                });
        Assert.assertEquals(seen.get(), String.join("|", seatLine(null, null, false), seatLine(null, null, false),
                FULL_SEAT, FULL_SEAT), r.toString());
        Assert.assertEquals(r.endReason(), "Error", r.toString());
    }

    /**
     * One seed's default duel played twice on one runner writes equal records but for ms, the wall clock's: the full
     * seats' budgets count rollouts on the game's counted clock, so their search repeats, and with it the digest, the
     * tallies and their hashes, and every count.
     */
    @Test(timeOut = 1_800_000)
    public void aDefaultGameRepeats() throws Exception {
        GameRunner runner = new GameRunner(1);
        JobFile job = defaultJob(7_000_005L, 2);
        List<Map<String, Object>> first = new ArrayList<>();
        List<Map<String, Object>> second = new ArrayList<>();
        new JobRunner(runner).run(job, first::add);
        new JobRunner(runner).run(job, second::add);
        Map<String, Object> a = new LinkedHashMap<>(first.get(0));
        Map<String, Object> b = new LinkedHashMap<>(second.get(0));
        Assert.assertTrue(DECIDED.contains(a.get("end_reason")), a.get("end_reason") + ": " + a.get("error"));
        Assert.assertTrue(((String) a.get("digest")).matches("[0-9a-f]{64}"), String.valueOf(a.get("digest")));
        Assert.assertEquals(tallies(a).size(), 2, String.valueOf(tallies(a)));
        Assert.assertTrue((Long) tallies(a).get(0).get("rollouts") + (Long) tallies(a).get(1).get("rollouts") > 0L,
                "the seats searched, so the repeat covers their rollouts: " + tallies(a));
        a.remove("ms");
        b.remove("ms");
        Assert.assertEquals(b, a);
    }

    /**
     * The stop the plan verb stands on (F5 guard spec 3.1): the hook runs once, on the game thread under the game's scope,
     * with the mulligans done and turn 1 begun, before any priority, and the game ends there. It reads as Error, the
     * verdict of a game that did not finish, and the runner is none the worse: no thread is left, the slot came back, and
     * the next game of the same runner plays what a fresh runner plays.
     */
    @Test(timeOut = 300_000)
    public void theFirstTurnHookStopsTheGameAndLeavesNoThread() throws Exception {
        GameRunner runner = new GameRunner(1);
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<String> thread = new AtomicReference<>();
        AtomicBoolean underScope = new AtomicBoolean(false);
        AtomicReference<String> where = new AtomicReference<>();
        AtomicInteger inHands = new AtomicInteger();
        GameResult stopped = runner.play(spec(7_000_000L, 300), g -> { }, g -> {
            calls.incrementAndGet();
            thread.set(Thread.currentThread().getName());
            underScope.set(SimScope.current() != null);
            where.set(g.getAge() + " turn " + g.getPhaseHandler().getTurn() + " " + g.getPhaseHandler().getPhase()
                    + " stack " + g.getStack().size());
            for (forge.game.player.Player p : g.getRegisteredPlayers()) {
                inHands.addAndGet(p.getCardsIn(ZoneType.Hand).size());
            }
        });
        Assert.assertEquals(calls.get(), 1, "the hook ran once");
        Assert.assertTrue(thread.get().startsWith("Game-sim-"), thread.get());
        Assert.assertTrue(underScope.get(), "the hook runs under the game's scope");
        Assert.assertEquals(where.get(), GameStage.Play + " turn 1 " + PhaseType.UNTAP + " stack 0",
                "the mulligans are done, turn 1 has begun and nobody has had priority");
        Assert.assertTrue(inHands.get() > 0, "the hands were dealt: " + inHands.get());
        Assert.assertEquals(stopped.endReason(), "Error", stopped.toString());
        Assert.assertEquals(stopped.error(), "game ended without finishing", stopped.toString());
        Assert.assertFalse(stopped.timedOut(), stopped.toString());
        Assert.assertEquals(stopped.turns(), 1, "the game stopped on the turn it began: " + stopped);
        Assert.assertEquals(stopped.violations(), 0L, stopped.toString());
        Assert.assertFalse(runner.isPoisoned());
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            Assert.assertFalse(t.getName().startsWith("Game-sim-"), "game thread still alive: " + t.getName());
        }
        GameSpec another = spec(7_000_001L, 300);
        GameResult next = runner.play(another);                    // the same runner: its one slot came back
        GameResult fresh = new GameRunner(1).play(another);
        Assert.assertTrue(DECIDED.contains(next.endReason()), next.toString());
        Assert.assertEquals(next.digest(), fresh.digest(), "the stopped game left nothing the next game reads");
        Assert.assertEquals(next.digestLines(), fresh.digestLines());
    }

    /** With no hook a game keeps its path: play(spec) is play(spec, observer, null), and a null hook is what
     *  Match.startGame(game) passes on. */
    @Test(timeOut = 300_000)
    public void aGamesPathIsUnchanged() throws Exception {
        GameRunner runner = new GameRunner(1);
        GameSpec spec = spec(7_000_000L, 300);
        GameResult plain = runner.play(spec);
        GameResult noHook = runner.play(spec, g -> { }, null);
        Assert.assertTrue(DECIDED.contains(plain.endReason()), plain.toString());
        Assert.assertNull(plain.error(), plain.toString());
        Assert.assertTrue(plain.turns() > 1, "a whole game, not one stopped at its first turn: " + plain);
        Assert.assertEquals(noHook.digest(), plain.digest());
        Assert.assertEquals(noHook.digestLines(), plain.digestLines());
    }
}
