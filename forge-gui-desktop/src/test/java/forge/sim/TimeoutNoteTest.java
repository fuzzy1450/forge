package forge.sim;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.testng.Assert;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import com.google.common.eventbus.Subscribe;

import forge.ai.simulation.FlatMcGame;
import forge.game.Game;
import forge.game.event.GameEventTurnPhase;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.sim.GameRunner.GameResult;
import forge.sim.GameRunner.GameSpec;
import forge.sim.GameRunner.Stats;
import forge.sim.TimeoutNote.Look;
import forge.util.SimScope;

/**
 * What a game that reached its limit leaves behind (MTG_DeckMaker's
 * docs/superpowers/specs/2026-12-13-rollout-guards-design.md, part 5): the note its Timeout's record carries, made from
 * the looks at its threads before the limit and from what its own thread published. The games here are parked, at a
 * phase or before they start, until the limit, an interrupt or a look.
 */
public class TimeoutNoteTest {
    private static final Pattern PAIR = Pattern.compile(" (\\w+)=(\"[^\"]*\"|\\S+)");

    @BeforeClass
    public void boot() {
        GameRunner.boot();
    }

    @AfterClass
    public void relaxStrict() {
        SimScope.setStrict(false);
    }

    // ------------------------------------------------------------------ games

    /** A runner of one slot that plays with {@code also} as a further observer, keeps when it looked and how often it
     *  made a note, and takes {@code slowMs} more for a look than it has to, a figure for each look and the last one
     *  for all after it. Its {@link #stalled} and {@link #awaitLooks} park a game's thread. */
    private static class Watched extends GameRunner {
        final long[] slowMs;
        Consumer<Game> also = g -> { };
        GameResult result;
        final List<Long> lookedAt = new ArrayList<>();
        /** How many looks have been taken. */
        volatile int looks;
        /** Whether play() is over, however it ended: no parked thread outlives it. */
        volatile boolean over;
        /** Whether a look or the note came after the cancel. */
        boolean late;
        /** Whether a look ended with its thread interrupted: the interrupt came during the look. */
        boolean interruptedInALook;
        SimScope scope;
        int notes;

        Watched(long... slowMs) {
            super(1);
            this.slowMs = slowMs;
        }

        @Override
        public GameResult play(GameSpec spec, Consumer<Game> observer) throws InterruptedException {
            over = false;
            try {
                result = super.play(spec, g -> {
                    observer.accept(g);
                    also.accept(g);
                });
                return result;
            } finally {
                over = true;
            }
        }

        @Override
        Look look(Thread game, SimScope scope, FlatMcGame.Progress search) {
            this.scope = scope;
            lookedAt.add(System.nanoTime());
            late |= scope.isCancelled();
            Look seen = super.look(game, scope, search);
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(slowMs[Math.min(looks, slowMs.length - 1)]));
            interruptedInALook |= Thread.currentThread().isInterrupted();
            looks++;
            return seen;
        }

        @Override
        String timeoutNote(Stats.Progress game, FlatMcGame.Progress search, List<Look> looks) {
            notes++;
            late |= scope.isCancelled();
            return super.timeoutNote(game, search, looks);
        }

        /** Holds a thread of the game until its cancel: the method the note has to name. */
        void stalled() {
            awaitLooks(Integer.MAX_VALUE);
        }

        /** Holds a thread of the game until {@code n} looks have been taken, or its cancel. An interrupt is an Error,
         *  for a look must not be one: an evaluation reads it as its deadline. */
        void awaitLooks(int n) {
            while (looks < n) {
                SimScope.checkCancelled();
                if (over || Thread.currentThread().isInterrupted()) {
                    throw new AssertionError(over ? "play() ended without a cancel" : "a look interrupted the thread");
                }
                LockSupport.parkNanos(1_000_000L);
            }
        }
    }

    /** Has the game's thread run {@code then} as {@code phase} of turn 1 begins. Public for the event bus. */
    public static final class AtPhase {
        final PhaseType phase;
        final Runnable then;

        AtPhase(Game g, PhaseType phase, Runnable then) {
            this.phase = phase;
            this.then = then;
            g.subscribeToEvents(this);
        }

        @Subscribe
        public void onPhase(GameEventTurnPhase ev) {
            if (ev.phase() == phase) {                                // the first turn's: the game never gets beyond it
                then.run();
            }
        }
    }

    /** Runs {@code body} as AiController has plays judged: on a thread adopted from the game's scope, while this one
     *  waits for it. */
    private static void evaluated(Runnable body) {
        FutureTask<Void> evaluation = new FutureTask<>(body, null);
        Thread t = new Thread(SimScope.adopting(evaluation), "Game AI Eval");
        t.setDaemon(true);
        t.start();
        try {
            evaluation.get();
        } catch (ExecutionException e) {
            throw (Error) e.getCause();                               // the abandoned game's, as in AiController
        } catch (InterruptedException e) {
            throw new AssertionError("interrupted while waiting for the evaluation", e);
        }
    }

    /** A note's pairs, in their order. The whole of it has to read as one line of printable ASCII pairs, at most 600
     *  characters long, the last a name in double quotes. */
    private static Map<String, String> pairs(String note) {
        Assert.assertTrue(note != null && note.length() <= 600
                && note.matches("timeout( \\w+=[!#-~]+)*( last=\"[ !#-~]*\")?"), note);
        Map<String, String> out = new LinkedHashMap<>();
        Matcher m = PAIR.matcher(note);
        while (m.find()) {
            out.put(m.group(1), m.group(2));
        }
        return out;
    }

    /** A Timeout as every game at its limit leaves it, whatever its note: the digest the word and its one line without
     *  the note, no tallies, the runner not poisoned, the game's thread gone and the slot back. */
    private static void assertTimeout(Watched runner, GameResult r) throws Exception {
        Assert.assertTrue(r.timedOut(), r.toString());
        Assert.assertEquals(r.endReason(), "Timeout", r.toString());
        Assert.assertEquals(r.digest(), "TIMEOUT");
        Integer first = r.firstSeat() == null ? -1 : r.firstSeat();
        Assert.assertEquals(r.digestLines(), List.of("outcome\t-1\tTimeout\t" + r.turns() + "\t" + first + "\t"));
        Assert.assertNull(r.flatMc(), r.toString());
        assertFreeAgain(runner);
    }

    /** The runner is not poisoned, no game's thread is left, and its one slot takes another game. */
    private static void assertFreeAgain(Watched runner) throws Exception {
        Assert.assertFalse(runner.isPoisoned(), "the game's thread unwound inside its grace");
        GameRunnerTest.awaitNoGameThread();
        runner.also = g -> {
            throw new IllegalStateException("the slot is back");
        };
        Assert.assertTrue(runner.play(GameRunnerTest.spec(7_000_000L, 300)).error().contains("the slot is back"));
    }

    /**
     * A game parked in turn 1's first main phase until its limit, its thread waiting for an evaluation that waits for
     * another, as one in a rollout does. The note names the turn, whose it is, the phase and the method of the
     * evaluation that waits for no other, and the job's record carries it as its error.
     *
     * <p>Its looks are five, two seconds apart, all before the cancel and over the last eight seconds before its limit,
     * which at twelve are not the game's first eight. The first takes 0.9 s here and the second 2.1 s, which must not
     * move the limit: were each wait counted from the look before it, the last look would come three seconds late. The
     * second outlasts the moment of the third, which then comes at once, where Thread.join(0) would wait for ever. The
     * others take no time, so the wait for the last runs to the limit: the game is owed the whole of it.
     */
    @Test(timeOut = 180_000)
    public void aParkedGameIsToldByItsNote() throws Exception {
        Watched runner = new Watched(900, 2_100, 0);
        AtomicReference<GameRunnerTest.ProgressCheck> check = new AtomicReference<>();
        runner.also = g -> {
            check.set(new GameRunnerTest.ProgressCheck(g));
            new AtPhase(g, PhaseType.MAIN1, () -> evaluated(() -> evaluated(runner::stalled)));
        };
        List<Map<String, Object>> out = new ArrayList<>();
        long start = System.nanoTime();
        new JobRunner(runner).run(JobRunnerTest.job(1, 7_000_003L, 12, 2), out::add);
        GameResult r = runner.result;
        Map<String, String> note = pairs(r.error());
        Assert.assertEquals(new ArrayList<>(note.keySet()).subList(0, 10), List.of("turn", "seat", "phase", "turn_s",
                "permanents", "decisions", "rollouts", "rollout_s", "in_rollout", "at"), r.error());
        Assert.assertEquals(note.get("turn"), "1");
        Assert.assertEquals(note.get("seat"), String.valueOf(r.firstSeat()));
        Assert.assertEquals(note.get("phase"), "MAIN1");
        Assert.assertTrue(Integer.parseInt(note.get("turn_s")) <= 14, r.error());
        List<Integer> permanents = check.get().permanents;
        Assert.assertEquals(note.get("permanents"), permanents.get(0) + "," + permanents.get(1));
        Assert.assertEquals(note.get("in_rollout"), "0/5");
        Assert.assertTrue(note.get("at").contains("$Watched.stalled<-SimScope.lambda$"), r.error());

        Map<String, Object> rec = out.get(0);
        Assert.assertEquals(new ArrayList<>(rec.keySet()), JobRunnerTest.defaultJobKeys());
        Assert.assertEquals(rec.get("error"), r.error());
        Assert.assertEquals(rec.get("end_reason"), "Timeout");

        Assert.assertEquals(runner.lookedAt.size(), 5);
        Assert.assertFalse(runner.late, "everything was read before the cancel");
        long first = TimeUnit.NANOSECONDS.toMillis(runner.lookedAt.get(0) - start);
        Assert.assertTrue(first >= 3_900, "the first look is no more than eight s before the limit: " + first);
        long span = TimeUnit.NANOSECONDS.toMillis(runner.lookedAt.get(4) - runner.lookedAt.get(0));
        Assert.assertTrue(span > 7_000 && span < 9_800, "from the first look to the last, four times two s: " + span);
        Assert.assertTrue(r.ms() >= 12_000 && r.ms() < 15_000, "the limit is where it was: " + r.ms());
        assertTimeout(runner, r);
    }

    /**
     * The note counts the looks at which a rollout was open: here one that opens after the second look, on the game's
     * own thread, with no evaluation running, so the note names that thread's method. The open rollout's time is in
     * rollout_s.
     */
    @Test(timeOut = 180_000)
    public void theNoteCountsTheLooksThatSawARollout() throws Exception {
        Watched runner = new Watched(0);
        AtomicReference<Integer> before = new AtomicReference<>();
        runner.also = g -> new AtPhase(g, PhaseType.UPKEEP, () -> {
            runner.awaitLooks(2);
            before.set(runner.looks);
            FlatMcGame.bracket(g.getPhaseHandler().getPlayerTurn(), 0, () -> {
                runner.stalled();
                return 1L;
            });
        });
        GameResult r = runner.play(GameRunnerTest.spec(7_000_003L, 10));
        Map<String, String> note = pairs(r.error());
        int open = 5 - before.get();
        Assert.assertTrue(open > 0 && open <= 3, "the rollout opened after " + before.get() + " looks");
        Assert.assertEquals(note.get("in_rollout"), open + "/5", r.error());
        Assert.assertEquals(note.get("decisions"), "0", r.error());
        Assert.assertEquals(note.get("rollouts"), "1", r.error());
        int seconds = Integer.parseInt(note.get("rollout_s"));
        Assert.assertTrue(seconds >= 2 * (open - 1) && seconds <= 10, r.error());
        Assert.assertTrue(note.get("at").contains("$Watched.stalled<-TimeoutNoteTest.lambda$"), r.error());
        assertTimeout(runner, r);
    }

    /**
     * Where the game stands is read at its limit, not at a look: here the game waits at turn 1's upkeep until the
     * first look has been taken, eight seconds before its limit, then goes on to its first main phase and waits there
     * until its limit. The note tells that phase, with the turn and the last play as the game's thread saw them there.
     */
    @Test(timeOut = 180_000)
    public void theNoteTellsWhereTheGameStoodAtItsLimit() throws Exception {
        Watched runner = new Watched(0);
        AtomicReference<GameRunnerTest.ProgressCheck> check = new AtomicReference<>();
        AtomicReference<Stats.Play> last = new AtomicReference<>();
        runner.also = g -> {
            check.set(new GameRunnerTest.ProgressCheck(g));
            new AtPhase(g, PhaseType.UPKEEP, () -> runner.awaitLooks(1));
            new AtPhase(g, PhaseType.MAIN1, () -> {
                last.set(check.get().last);
                runner.stalled();
            });
        };
        GameResult r = runner.play(GameRunnerTest.spec(7_000_003L, 10));
        Map<String, String> note = pairs(r.error());
        Assert.assertEquals(note.get("turn"), "1", r.error());
        Assert.assertEquals(note.get("seat"), String.valueOf(r.firstSeat()), r.error());
        Assert.assertEquals(note.get("phase"), "MAIN1", r.error());
        Assert.assertEquals(note.get("last_kind"), last.get() == null ? null : last.get().kind(), r.error());
        Assert.assertTrue(check.get().wrong.isEmpty(), check.get().wrong.toString());
        assertTimeout(runner, r);
    }

    @DataProvider(name = "failures")
    public Object[][] failures() {
        return new Object[][] {{"a look before the limit", 10}, {"the look at the limit", 1}, {"the note", 1}};
    }

    /** A look or a note that throws costs the note alone: the Timeout is recorded as it always was, at its limit and
     *  with a null error, and the runner's log says why in one line, for once a look has failed no note is tried. */
    @Test(timeOut = 180_000, dataProvider = "failures")
    public void aFailureLeavesTheNoteOutAndTheRecordAsItWas(String what, int limit) throws Exception {
        Watched runner = new Watched(0) {
            @Override
            Look look(Thread game, SimScope scope, FlatMcGame.Progress search) {
                Look seen = super.look(game, scope, search);
                if (what.contains("look") && this.looks == 1) {
                    throw new IllegalStateException("thrown by " + what);
                }
                return seen;
            }

            @Override
            String timeoutNote(Stats.Progress game, FlatMcGame.Progress search, List<Look> seen) {
                if (what.equals("the note")) {
                    throw new IllegalStateException("thrown by " + what);
                }
                return super.timeoutNote(game, search, seen);
            }
        };
        runner.also = g -> runner.stalled();
        List<Map<String, Object>> out = new ArrayList<>();
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        PrintStream savedErr = System.err;
        System.setErr(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            new JobRunner(runner).run(JobRunnerTest.job(1, 7_000_003L, limit, 2), out::add);
        } finally {
            System.setErr(savedErr);
        }
        String log = captured.toString(StandardCharsets.UTF_8);
        Assert.assertNull(runner.result.error(), runner.result.toString());
        Map<String, Object> rec = out.get(0);
        Assert.assertEquals(new ArrayList<>(rec.keySet()), JobRunnerTest.defaultJobKeys());
        Assert.assertNull(rec.get("error"));
        Assert.assertEquals(rec.get("end_reason"), "Timeout");
        Assert.assertTrue(limit == 10 || runner.looks == 1, "one look under a ten second limit: " + runner.looks);
        Assert.assertTrue(runner.result.ms() >= limit * 1_000L - 100, "the limit is waited out: " + runner.result.ms());
        Assert.assertTrue(log.contains("GameRunner: no timeout note for the game with seed 7000003: "
                + "java.lang.IllegalStateException: thrown by " + what), log);
        Assert.assertEquals(log.lines().filter(line -> line.startsWith("GameRunner: no timeout note")).count(), 1L,
                "the log says why once: " + log);
        assertTimeout(runner, runner.result);
    }

    /** A game that ends while it is being looked at is decided as ever: its digest is that of the same game under a
     *  limit it is nowhere near, and it has no note. In both, a player concedes as turn 1's upkeep begins, in this one
     *  once a look has been taken. */
    @Test(timeOut = 180_000)
    public void aGameThatEndsDuringTheLooksIsDecidedAsEver() throws Exception {
        Watched runner = new Watched(0);
        runner.also = g -> new AtPhase(g, PhaseType.UPKEEP, () -> {
            runner.awaitLooks(1);
            other(g).concede();
        });
        GameResult r = runner.play(GameRunnerTest.spec(7_000_003L, 10));
        Watched unhurried = new Watched(0);
        unhurried.also = g -> new AtPhase(g, PhaseType.UPKEEP, () -> other(g).concede());
        GameResult asEver = unhurried.play(GameRunnerTest.spec(7_000_003L, 300));
        Assert.assertEquals(unhurried.looks, 0, "the other game ended long before its limit");
        Assert.assertTrue(runner.looks >= 1 && runner.looks < 5, "looks: " + runner.looks);
        Assert.assertEquals(runner.notes, 0);
        Assert.assertFalse(r.timedOut(), r.toString());
        Assert.assertEquals(r.endReason(), "AllOpponentsLost", r.toString());
        Assert.assertNull(r.error(), r.toString());
        Assert.assertEquals(r.digestLines(), asEver.digestLines());
        Assert.assertEquals(r.digest(), asEver.digest());
    }

    private static Player other(Game g) {
        for (Player p : g.getRegisteredPlayers()) {
            if (p != g.getPhaseHandler().getPlayerTurn()) {
                return p;
            }
        }
        throw new AssertionError("no other player");
    }

    @DataProvider(name = "interrupts")
    public Object[][] interrupts() {
        return new Object[][] {{"between two looks", 0L}, {"during a look", 1_500L}};
    }

    /** An interrupt of the waiting thread ends the looks and goes the way it goes before them: the game is cancelled at
     *  once, play() throws, no note is made and the slot is back. One that comes during a look, which then ends at
     *  once, is kept for the wait after it. The look tells whether the interrupt came during it, so that one that came
     *  late fails the case instead of passing it. */
    @Test(timeOut = 180_000, dataProvider = "interrupts")
    public void anInterruptEndsTheLooksAndCancelsTheGame(String when, long lookMs) throws Exception {
        CountDownLatch looking = new CountDownLatch(1);
        Watched runner = new Watched(lookMs) {
            @Override
            Look look(Thread game, SimScope scope, FlatMcGame.Progress search) {
                looking.countDown();
                return super.look(game, scope, search);
            }
        };
        runner.also = g -> runner.stalled();
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread caller = new Thread(() -> {
            try {
                runner.play(GameRunnerTest.spec(7_000_003L, 10));
            } catch (Throwable t) {
                thrown.set(t);
            }
        }, "play-caller");
        long start = System.nanoTime();
        caller.start();
        Assert.assertTrue(looking.await(60, TimeUnit.SECONDS), "a look began");
        if (lookMs == 0) {
            while (runner.looks < 1 && caller.isAlive()) {
                Thread.sleep(5);
            }
            Thread.sleep(200);                                        // between two looks, two seconds apart
        }
        caller.interrupt();
        caller.join(60_000);
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        Assert.assertFalse(caller.isAlive(), "an interrupted play() returns");
        Assert.assertTrue(thrown.get() instanceof InterruptedException, when + ": " + thrown.get());
        Assert.assertEquals(runner.interruptedInALook, lookMs > 0, when + ": a look saw the interrupt");
        Assert.assertTrue(ms < 9_000, "at once, not at the limit: " + ms + " ms");
        Assert.assertTrue(runner.looks < 5, "looks: " + runner.looks);
        Assert.assertEquals(runner.notes, 0);
        assertFreeAgain(runner);
    }

    // ------------------------------------------------------------------ the looks, on threads with no game

    /** A thread running {@code body}, once it waits or has ended. */
    private static Thread started(Runnable body) throws InterruptedException {
        Thread t = new Thread(body, "timeout-note-test");
        t.setDaemon(true);
        t.start();
        while (t.getState() != Thread.State.WAITING && t.getState() != Thread.State.TERMINATED) {
            Thread.sleep(1);
        }
        return t;
    }

    private static void working(CountDownLatch until) {
        try {
            until.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void waitingForAFuture() {
        try {
            new FutureTask<>(() -> null).get();                       // nobody runs it
        } catch (InterruptedException | ExecutionException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void waitingForAThread(Thread t) {
        try {
            t.join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void deeper(int frames, CountDownLatch until) {
        if (frames > 0) {
            deeper(frames - 1, until);
        } else {
            working(until);
        }
    }

    /**
     * A look names the thread at work: the adopted one that waits for no other, also when it waits for something else,
     * or the game's own where there is none. The methods are Forge's alone, innermost first, as many whole ones as 200
     * characters hold.
     */
    @Test(timeOut = 60_000)
    public void aLookNamesTheThreadAtWork() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        List<Thread> threads = new ArrayList<>();
        try {
            Thread game = started(() -> deeper(0, done));
            Thread future = started(TimeoutNoteTest::waitingForAFuture);
            Thread join = started(() -> waitingForAThread(future));
            Thread work = started(() -> working(done));
            Thread ended = started(() -> { });
            Thread deep = started(() -> deeper(50, done));
            threads.addAll(List.of(game, future, join, work, deep));
            String gameAt = "TimeoutNoteTest.working<-TimeoutNoteTest.deeper<-TimeoutNoteTest.lambda";
            String workAt = "TimeoutNoteTest.working<-TimeoutNoteTest.lambda";
            for (List<Thread> adopted : List.of(List.of(future, join, work), List.of(work, join, future),
                    List.of(ended, work))) {
                Assert.assertTrue(TimeoutNote.look(game, adopted, null).at().startsWith(workAt),
                        TimeoutNote.look(game, adopted, null).at());
            }
            for (List<Thread> adopted : List.of(List.<Thread>of(), List.of(future), List.of(join, ended))) {
                Assert.assertTrue(TimeoutNote.look(game, adopted, null).at().startsWith(gameAt),
                        TimeoutNote.look(game, adopted, null).at());
            }
            String at = TimeoutNote.look(game, List.of(deep), null).at();
            Assert.assertTrue(at.length() <= 200 && at.length() > 170, at.length() + ": " + at);
            Assert.assertTrue(at.matches("TimeoutNoteTest\\.working(<-TimeoutNoteTest\\.deeper)+"), at);
            Assert.assertNull(TimeoutNote.look(ended, List.of(), null).at(), "a thread that is in no Forge method");
        } finally {
            done.countDown();
            for (Thread t : threads) {
                t.interrupt();
                t.join(10_000);
            }
        }
        Assert.assertFalse(TimeoutNote.look(Thread.currentThread(), List.of(), new FlatMcGame.Progress(1, 2, 3, null))
                .inRollout());
        Assert.assertTrue(TimeoutNote.look(Thread.currentThread(), List.of(), new FlatMcGame.Progress(1, 2, 3, 4L))
                .inRollout());
    }

    /** Five looks from a limit of ten seconds on, and one under it: the last one, at the limit, is not among these. */
    @Test
    public void aShortLimitIsLookedAtOnce() {
        Assert.assertEquals(TimeoutNote.looksBefore(1), 0);
        Assert.assertEquals(TimeoutNote.looksBefore(9), 0);
        Assert.assertEquals(TimeoutNote.looksBefore(10), 4);
        Assert.assertEquals(TimeoutNote.looksBefore(300), 4);
    }

    // ------------------------------------------------------------------ the text

    private static final long NOW = -5_000_000_000_000L;              // nanoTime's origin is anywhere, its sign too
    private static final String AT =
            "GameAction.checkStateEffects<-GameSimulator.resolveStack<-FlatMonteCarloPicker.playOut";

    private static long ago(long seconds) {
        return NOW - TimeUnit.SECONDS.toNanos(seconds) - 999_999_999L;
    }

    private static String text(Stats.Turn turn, PhaseType phase, Stats.Play last, FlatMcGame.Progress search,
                               Look... looks) {
        return TimeoutNote.text(new Stats.Progress(turn, phase, last), search, Arrays.asList(looks), NOW);
    }

    /** The design's own example, word for word: the rollouts that have ended took 41 s, and the open one began 200 s
     *  ago. */
    @Test
    public void theNoteReadsAsItsDesignHasIt() {
        Look look = new Look(true, AT);
        FlatMcGame.Progress search = new FlatMcGame.Progress(412, 9310, TimeUnit.SECONDS.toNanos(41), ago(200));
        Assert.assertEquals(text(new Stats.Turn(27, 1, ago(212), List.of(38, 23)), PhaseType.COMBAT_DECLARE_BLOCKERS,
                new Stats.Play("spell", 0, "Scapeshift"), search, look, look, look, look, look),
                "timeout turn=27 seat=1 phase=COMBAT_DECLARE_BLOCKERS turn_s=212 permanents=38,23 decisions=412"
                        + " rollouts=9310 rollout_s=241 in_rollout=5/5 at=" + AT
                        + " last_kind=spell last_seat=0 last=\"Scapeshift\"");
    }

    /** What is not known is left out: everything before turn 1, the phase as a turn begins, the search where no seat
     *  searches, the methods of a thread that is in none of Forge's, a face-down card's name. The methods are the last
     *  look's; a rollout is counted at every look that saw one. */
    @Test
    public void whatIsNotKnownIsLeftOut() {
        Assert.assertEquals(text(null, null, null, null, new Look(false, null)), "timeout");
        Assert.assertEquals(text(new Stats.Turn(3, 2, ago(0), List.of(1, 2, 3, 4)), null,
                new Stats.Play("spell", null, ""), null, new Look(false, "Match.startGame")),
                "timeout turn=3 seat=2 turn_s=0 permanents=1,2,3,4 at=Match.startGame last_kind=spell");
        Assert.assertEquals(text(null, null, null, new FlatMcGame.Progress(2, 11, 3_999_999_999L, null),
                new Look(true, "A.a"), new Look(false, "B.b"), new Look(true, "C.c"), new Look(false, "D.d")),
                "timeout decisions=2 rollouts=11 rollout_s=3 in_rollout=2/4 at=D.d");
        Assert.assertEquals(text(null, null, null, new FlatMcGame.Progress(0, 1, 0, ago(1)), new Look(true, "A.a"),
                new Look(true, null)), "timeout decisions=0 rollouts=1 rollout_s=1 in_rollout=2/2");
    }

    /** A name is written so that the note stays one line of ASCII and its quotes hold, and it is the part that is cut
     *  when the whole would pass 600 characters: the methods stay, and so does the closing quote. */
    @Test
    public void aNameIsWrittenToFit() {
        Assert.assertEquals(last("Henzie \"Toolbox\" Torre"), "\"Henzie 'Toolbox' Torre\"");
        Assert.assertEquals(last("Juz\u00e1m\n\t\u0000 \ud83c\udf32 \u2014"), "\"Juz?m??? ? ?\"");
        String at = "Abcdefghi.j<-".repeat(16).substring(0, 200);
        String note = text(new Stats.Turn(27, 1, ago(212), List.of(38, 23, 4, 11)),
                PhaseType.COMBAT_FIRST_STRIKE_DAMAGE, new Stats.Play("trigger", 3, "n".repeat(1_000)),
                new FlatMcGame.Progress(412, 9310, 1, ago(200)), new Look(true, at));
        Assert.assertEquals(note.length(), 600, note);
        Assert.assertEquals(pairs(note).get("at"), at);
        Assert.assertTrue(pairs(note).get("last").matches("\"n+\""), note);
    }

    private static String last(String card) {
        return pairs(text(null, null, new Stats.Play("land", 1, card), null, new Look(false, null))).get("last");
    }
}
