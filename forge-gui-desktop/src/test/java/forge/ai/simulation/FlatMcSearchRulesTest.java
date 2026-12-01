package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotSame;
import static org.testng.Assert.assertTrue;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import forge.ai.AiController;
import forge.ai.AiProfileUtil;
import forge.ai.AiProps;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.simulation.FlatMonteCarloPicker.Config;
import forge.ai.simulation.FlatMonteCarloPicker.Mode;
import forge.ai.simulation.FlatMonteCarloPicker.Result;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.SimScope;

/**
 * The three search rules a profile sets per seat (MTG_DeckMaker speedup round 2026-11-30, MS1): the prune floor
 * (FLAT_MC_PRUNE_MIN_SAMPLES, upstream's 3, the live engine's 2), the win confirm count (FLAT_MC_WIN_CONFIRM_SAMPLES,
 * upstream's 3, the live engine's 1) and the win stop in any round (FLAT_MC_WIN_STOP_ANY_ROUND, upstream's false, the
 * live engine's true). Every decision compares three lines, three bears at the second main phase, and reads each line's
 * samples, the confirm samples of a win included, from {@link FlatMonteCarloPicker#samplesForTest}: a sample is a
 * function of the line and the round (a confirm sample's round is the rounds' count plus its number, 7 and 8 here), so
 * how many rollouts a decision makes is known exactly. No bonus, six rounds at most (four plus two extra), pruning on.
 *
 * <p>The counts with the defaults are those of the search as upstream wrote it (ME's FlatMonteCarloPicker, read line by
 * line): lines that never fall 25 behind race all six rounds, 18 rollouts; lines 100 and 90 behind the leader are
 * dropped after round 2, when they first have three paired samples, 9 rollouts; a round-0 win confirmed twice ends the
 * search after 2 + 2 rollouts; a win first seen in round 1 ends nothing.
 */
public class FlatMcSearchRulesTest extends FlatMcTestBase {
    private static final long W = FlatMonteCarloPicker.WIN_VALUE;
    /** Lines 100 and 90 behind line 1 in every round: dropped as soon as the floor allows. */
    private static final long[] BEHIND = { 1000, 1100, 1010 };
    /** Lines never 25 apart: never dropped. */
    private static final long[] CLOSE = { 1000, 1010, 1020 };
    /** Line 1 wins in every round, its confirm samples included. */
    private static final FlatMonteCarloPicker.SampleSource WINS_FROM_ROUND_0 = (line, round) ->
            line == 1 ? W : 1000L + 10 * line;
    /** Line 1 wins in round 0 only; its confirm samples and later rounds do not. */
    private static final FlatMonteCarloPicker.SampleSource LUCKY_IN_ROUND_0 = (line, round) ->
            line == 1 && round == 0 ? W : 1000L + 10 * line;
    /** Line 1 wins from round 1 on (its confirm samples too), not in round 0. */
    private static final FlatMonteCarloPicker.SampleSource WINS_FROM_ROUND_1 = (line, round) ->
            line == 1 && round >= 1 ? W : 1000L + 10 * line;
    /** Line 0 is 100 behind line 1 in every round; line 2 is level with line 1 in round 0 and 200 behind it after. */
    private static final FlatMonteCarloPicker.SampleSource ONE_NOW_ONE_LATER = (line, round) ->
            line == 1 ? 1100L : line == 0 ? 1000L : round == 0 ? 1100L : 900L;
    /** Line 1 wins in each of the six rounds (0 to 5) and in none of its confirm samples (rounds 7 and 8). */
    private static final FlatMonteCarloPicker.SampleSource WINS_EVERY_ROUND_NEVER_CONFIRMED = (line, round) ->
            line == 1 && round <= 5 ? W : 1000L + 10 * line;

    private static final String PRUNE2 = "MsTestPrune2";
    private static final String LIVE = "MsTestLiveSearch";
    private static final String BAD = "MsTestUnreadable";
    private static final String LOW = "MsTestBelowFloor";
    private static final String PRUNE_Z = "MsdTestPruneZ";
    /** Upstream's search settings: the Default profile as it read before the release (floor 3, option D off). */
    private static final String UPSTREAM = "MsTestUpstream";

    private List<SpellAbility> plays;

    @BeforeMethod
    public void threeBears() {
        setUpGame();
        put("Grizzly Bears", ai, ZoneType.Hand);
        put("Runeclaw Bear", ai, ZoneType.Hand);
        put("Balduvian Bears", ai, ZoneType.Hand);
        put("Forest", 4, ai, ZoneType.Battlefield);
        noDeadline();
        at(PhaseType.MAIN2, ai);
        setTurn(5); // devModeSet set the turn counter to 1
        game.getAction().checkStateEffects(true);
        plays = playsToCompare(ai);
        assertEquals(plays.size(), 3, "three plays to compare: " + plays);
    }

    @AfterMethod(alwaysRun = true)
    public void noSamplesNoTestProfiles() throws Exception {
        FlatMonteCarloPicker.samplesForTest = null;
        final Map<String, Map<AiProps, String>> loaded = loadedProfiles();
        for (final String name : List.of(PRUNE2, LIVE, BAD, LOW, PRUNE_Z, UPSTREAM)) {
            loaded.remove(name);
        }
    }

    // ------------------------------------------------------------------------------------------- helpers

    @SuppressWarnings("unchecked")
    private static Map<String, Map<AiProps, String>> loadedProfiles() throws ReflectiveOperationException {
        final Field f = AiProfileUtil.class.getDeclaredField("loadedProfiles");
        f.setAccessible(true);
        return (Map<String, Map<AiProps, String>>) f.get(null);
    }

    /** A profile named {@code name}: upstream's search settings, then {@code lines} ("KEY=value"), as a file of
     *  Default.ai's text with {@link #UPSTREAM_SETTINGS} and the lines appended reads (the last value of a key wins).
     *  The release's Default.ai lists FLAT_MC_PRUNE_MIN_SAMPLES=2 and option D's four keys on
     *  (FlatMcReleaseSearchSettingsTest); these tests measure their rules against upstream's floor of 3 with every
     *  option D rule off, as Default.ai read before the release. */
    private static void addProfile(final String name, final String... lines) throws ReflectiveOperationException {
        final Map<String, Map<AiProps, String>> loaded = loadedProfiles();
        final Map<AiProps, String> props = new EnumMap<>(AiProps.class);
        props.putAll(loaded.get("Default"));
        for (final String line : plusUpstream(lines)) {
            final String[] kv = line.split("=");
            props.put(AiProps.valueOf(kv[0]), kv[1]);
        }
        loaded.put(name, props);
    }

    /** Upstream's values (AiProps' code defaults) of the search keys the release's shipped profiles move: the
     *  pruning floor, which they move to 2, and option D's four keys, which they turn on. */
    private static final String[] UPSTREAM_SETTINGS = { "FLAT_MC_PRUNE_MIN_SAMPLES=3",
        "FLAT_MC_MERGE_EQUAL_LINES=false", "FLAT_MC_CLAMP_STOP=false", "FLAT_MC_EARLY_STOP_LEAD=0",
        "FLAT_MC_EARLY_STOP_FROM_TURN=0" };

    private static String[] plusUpstream(final String... lines) {
        final String[] all = new String[UPSTREAM_SETTINGS.length + lines.length];
        System.arraycopy(UPSTREAM_SETTINGS, 0, all, 0, UPSTREAM_SETTINGS.length);
        System.arraycopy(lines, 0, all, UPSTREAM_SETTINGS.length, lines.length);
        return all;
    }

    private static AiController brainOf(final Player p) {
        return ((PlayerControllerAi) p.getController()).getAi();
    }

    private static void seatProfile(final Player p, final String name) {
        ((LobbyPlayerAi) p.getLobbyPlayer()).setAiProfile(name);
    }

    /** The seat's own profile with no hold, no variants, no discovery and no bonus, four rounds plus two. */
    private Config cfg() {
        return trimmed(Config.fromProfile(brain(), ai));
    }

    private static Config trimmed(final Config cfg) {
        cfg.considerHolding = false;
        cfg.targetVariants = 0;
        cfg.discovery = false;
        cfg.heuristicBonus = 0;
        cfg.rolloutsPerCandidate = 4;
        cfg.extraRounds = 2;
        cfg.pruning = true;
        cfg.budgetNanos = TimeUnit.SECONDS.toNanos(60); // the machine's clock decides nothing here
        return cfg;
    }

    private Config floor(final int floor) {
        final Config cfg = cfg();
        cfg.pruneMinSamples = floor;
        return cfg;
    }

    private Config confirm(final int samples) {
        final Config cfg = cfg();
        cfg.winConfirmSamples = samples;
        return cfg;
    }

    private Config anyRound() {
        final Config cfg = cfg();
        cfg.winStopAnyRound = true;
        return cfg;
    }

    private Config liveSearch() {
        final Config cfg = cfg();
        cfg.pruneMinSamples = 2;
        cfg.winConfirmSamples = 1;
        cfg.winStopAnyRound = true;
        return cfg;
    }

    /** One decision whose line {@code c} samples {@code values[c]} in every round. */
    private Result decide(final Config cfg, final long... values) {
        return decideBy(cfg, (line, round) -> values[line]);
    }

    /** One decision whose samples come from {@code source}. */
    private Result decideBy(final Config cfg, final FlatMonteCarloPicker.SampleSource source) {
        FlatMonteCarloPicker.samplesForTest = source;
        try {
            return FlatMonteCarloPicker.choose(ai, plays, List.of(), cfg, null, Mode.MAIN);
        } finally {
            FlatMonteCarloPicker.samplesForTest = null;
        }
    }

    /** The seat's tally record after {@code body}, run under a bound scope of its own. */
    private Map<String, Object> recordAfter(final long seed, final Runnable body) {
        return Scoped.under(new SimScope(seed), () -> {
            body.run();
            return FlatMcGame.current().tally(ai.getId()).toRecord();
        });
    }

    private static List<String> keysPlus(final String... extra) {
        final List<String> keys = new ArrayList<>(FlatMcGame.TALLY_KEYS);
        keys.addAll(List.of(extra));
        return keys;
    }

    // ------------------------------------------------------------------------------------------- the defaults

    /** A seat with no profile reads upstream's rules, which are the code defaults (the shipped profiles list the
     *  release's floor of 2: FlatMcReleaseSearchSettingsTest). */
    @Test
    public void theDefaultsAreUpstreams() {
        assertEquals(AiProps.FLAT_MC_PRUNE_MIN_SAMPLES.getDefault(), "3");
        assertEquals(AiProps.FLAT_MC_WIN_CONFIRM_SAMPLES.getDefault(), "3");
        assertEquals(AiProps.FLAT_MC_WIN_STOP_ANY_ROUND.getDefault(), "false");
        final Config cfg = Config.fromProfile(brain(), ai);
        assertEquals(cfg.pruneMinSamples, 3);
        assertEquals(cfg.winConfirmSamples, FlatMonteCarloPicker.WIN_CONFIRM_SAMPLES);
        assertFalse(cfg.winStopAnyRound);
        final Config fresh = new Config();
        assertEquals(fresh.pruneMinSamples, 3);
        assertEquals(fresh.winConfirmSamples, 3);
        assertFalse(fresh.winStopAnyRound);
    }

    /** With the defaults each scripted decision makes exactly the rollouts upstream's search makes (class comment). */
    @Test
    public void theDefaultsRunUpstreamsRollouts() {
        assertEquals(decide(cfg(), CLOSE).rollouts, 18);
        assertEquals(decide(cfg(), BEHIND).rollouts, 9);
        final Result won = decideBy(cfg(), WINS_FROM_ROUND_0);
        assertEquals(won.rollouts, 2 + 2, String.valueOf(won));
        assertEquals(won.reason, "wins");
        // one confirm sample fails: the line races on like any other, all six rounds, plus that one confirm rollout
        assertEquals(decideBy(cfg(), LUCKY_IN_ROUND_0).rollouts, 18 + 1);
        // a win first seen in round 1 ends nothing: the two lines behind it are dropped after round 2
        final Result late = decideBy(cfg(), WINS_FROM_ROUND_1);
        assertEquals(late.rollouts, 9, String.valueOf(late));
        assertFalse("wins".equals(late.reason), String.valueOf(late));
    }

    /** Under a bound scope, a seat on the defaults writes exactly {@link FlatMcGame#TALLY_KEYS}, whatever it met. */
    @Test
    public void aSeatOnTheDefaultsWritesNoNewKey() {
        final Map<String, Object> rec = recordAfter(31L, () -> {
            decide(cfg(), BEHIND);
            decideBy(cfg(), WINS_FROM_ROUND_0);
            decideBy(cfg(), LUCKY_IN_ROUND_0);
            decideBy(cfg(), WINS_FROM_ROUND_1);
        });
        assertEquals(new ArrayList<>(rec.keySet()), FlatMcGame.TALLY_KEYS);
    }

    // ------------------------------------------------------------------------------------------- the prune floor

    /** Floor 2 drops the two lines behind after round 1 (6 rollouts), where floor 3 waits for round 2 (9). */
    @Test
    public void floorTwoDropsAfterTwoPairedSamples() {
        assertEquals(decide(floor(2), BEHIND).rollouts, 6);
        assertEquals(decide(floor(3), BEHIND).rollouts, 9);
        assertEquals(decide(floor(2), CLOSE).rollouts, 18, "nothing 25 behind: nothing dropped");
        assertEquals(decide(floor(4), BEHIND).rollouts, 12, "a higher floor waits longer");
    }

    /** Floor 2 counts each line it drops on two paired samples; floor 3 counts none. */
    @Test
    public void floorTwoCountsPrunesAtTwo() {
        final Map<String, Object> two = recordAfter(32L, () -> decide(floor(2), BEHIND));
        assertEquals(new ArrayList<>(two.keySet()), keysPlus("prunes_at_two"));
        assertEquals(two.get("prunes_at_two"), 2L);
        final Map<String, Object> three = recordAfter(33L, () -> decide(floor(3), BEHIND));
        assertEquals(new ArrayList<>(three.keySet()), FlatMcGame.TALLY_KEYS);
    }

    /**
     * The prunes_at_two count takes only the lines dropped on fewer than three paired samples, and starts again at
     * every prune. At floor 2, line 0 (100 behind in every round) is dropped after round 1 on two pairs, and line 2
     * (level in round 0, 200 behind after it) only after round 2, on three: 3 + 3 + 2 rollouts, one prune at two,
     * though the decision drops lines in two rounds. Floor 3 drops both after round 2 (9 rollouts) and counts none.
     */
    @Test
    public void floorTwoCountsOnlyTheLinesDroppedOnTwoPairs() {
        assertEquals(decideBy(floor(2), ONE_NOW_ONE_LATER).rollouts, 8);
        assertEquals(decideBy(floor(3), ONE_NOW_ONE_LATER).rollouts, 9);
        final Map<String, Object> two = recordAfter(37L, () -> decideBy(floor(2), ONE_NOW_ONE_LATER));
        assertEquals(new ArrayList<>(two.keySet()), keysPlus("prunes_at_two"));
        assertEquals(two.get("prunes_at_two"), 1L, "line 2 was dropped on three pairs: not a prune at two");
        final Map<String, Object> three = recordAfter(38L, () -> decideBy(floor(3), ONE_NOW_ONE_LATER));
        assertEquals(new ArrayList<>(three.keySet()), FlatMcGame.TALLY_KEYS);
    }

    /** The floor alone: the win rules stay upstream's. */
    @Test
    public void floorTwoAloneKeepsUpstreamsWinRules() {
        assertEquals(decideBy(floor(2), WINS_FROM_ROUND_0).rollouts, 4, "a round-0 win still needs three samples");
        final Result late = decideBy(floor(2), WINS_FROM_ROUND_1);
        assertFalse("wins".equals(late.reason), "a later win still ends nothing: " + late);
        assertEquals(late.rollouts, 9, "floor 2 cannot drop them after round 1: the win makes the spread wide");
    }

    // ------------------------------------------------------------------------------------------- the confirm count

    /** Confirm 1 ends the search on a first-round win's one sample, and counts a quick win stop. */
    @Test
    public void confirmOneEndsOnTheFirstWin() {
        final Result one = decideBy(confirm(1), WINS_FROM_ROUND_0);
        assertEquals(one.rollouts, 2, String.valueOf(one));
        assertEquals(one.reason, "wins");
        assertEquals(decideBy(confirm(2), WINS_FROM_ROUND_0).rollouts, 3);
        assertEquals(decideBy(confirm(3), WINS_FROM_ROUND_0).rollouts, 4);
        // the lucky line: with one sample needed, its one win is enough
        assertEquals(decideBy(confirm(1), LUCKY_IN_ROUND_0).rollouts, 2);
        final Map<String, Object> rec = recordAfter(34L, () -> decideBy(confirm(1), WINS_FROM_ROUND_0));
        assertEquals(new ArrayList<>(rec.keySet()), keysPlus("quick_win_stops"));
        assertEquals(rec.get("quick_win_stops"), 1L);
    }

    /** Confirm 1 alone: the floor and the round-0 rule stay upstream's. */
    @Test
    public void confirmOneAloneKeepsTheFloorAndRoundZero() {
        assertEquals(decide(confirm(1), BEHIND).rollouts, 9);
        final Result late = decideBy(confirm(1), WINS_FROM_ROUND_1);
        assertFalse("wins".equals(late.reason), "a win first seen in round 1 ends nothing: " + late);
        assertEquals(late.rollouts, 9);
    }

    // ------------------------------------------------------------------------------------------- any round

    /**
     * With the stop in any round, a win first seen in round 1 ends the search: round 0 (3), round 1's lines 0 and 1
     * (2), then its two confirm samples (2): 7 rollouts, one late win stop and no quick one. Without it the search goes
     * on (9 rollouts, no win stop).
     */
    @Test
    public void anyRoundEndsOnALaterWin() {
        final Result any = decideBy(anyRound(), WINS_FROM_ROUND_1);
        assertEquals(any.rollouts, 7, String.valueOf(any));
        assertEquals(any.reason, "wins");
        final Result upstream = decideBy(cfg(), WINS_FROM_ROUND_1);
        assertEquals(upstream.rollouts, 9);
        assertFalse("wins".equals(upstream.reason));
        final Map<String, Object> rec = recordAfter(35L, () -> decideBy(anyRound(), WINS_FROM_ROUND_1));
        assertEquals(new ArrayList<>(rec.keySet()), keysPlus("late_win_stops"));
        assertEquals(rec.get("late_win_stops"), 1L);
    }

    /** The stop in any round alone: the floor and the confirm count stay upstream's. */
    @Test
    public void anyRoundAloneKeepsTheFloorAndTheConfirmCount() {
        assertEquals(decide(anyRound(), BEHIND).rollouts, 9);
        assertEquals(decideBy(anyRound(), WINS_FROM_ROUND_0).rollouts, 4, "a round-0 win still needs three samples");
        assertEquals(decideBy(anyRound(), LUCKY_IN_ROUND_0).rollouts, 18 + 1);
    }

    /** A round-0 win under the stop in any round ends the search as upstream's does: no late win stop, no new key. */
    @Test
    public void anyRoundWritesNoLateStopForARoundZeroWin() {
        final Map<String, Object> rec = recordAfter(39L, () -> decideBy(anyRound(), WINS_FROM_ROUND_0));
        assertEquals(new ArrayList<>(rec.keySet()), FlatMcGame.TALLY_KEYS);
    }

    /**
     * A mix no planned profile sets, documented as unsupported (MS1 review, finding MS-3): the stop in any round with
     * a confirm count above 1. A line whose round-0 win failed its confirm sample, and which wins again in a later
     * round, runs its confirm again, on the same confirm seed (round 7 here), so the second run can only fail the same
     * way: one more rollout at every such win, here rounds 1 and 2, 10 + 2 = 12. With the defaults the confirm runs
     * once (10 rollouts). The pin is deliberate: a change that skips the repeat (the confirm of a line already seen to
     * be lucky) must change this test too. The prune floor (Prune2) and the live engine's search (LiveSearch, confirm
     * 1: no confirm sample at all) never meet the repeat.
     */
    @Test
    public void anyRoundWithAConfirmCountRepeatsAFailedConfirm() {
        final List<String> asked = new ArrayList<>();
        final Result any = decideBy(anyRound(), (line, round) -> {
            asked.add(line + "@" + round);
            return WINS_EVERY_ROUND_NEVER_CONFIRMED.sample(line, round);
        });
        assertEquals(any.rollouts, 12, String.valueOf(any));
        assertEquals(asked.stream().filter("1@7"::equals).count(), 3L, String.valueOf(asked));
        assertFalse(asked.contains("1@8"), String.valueOf(asked));
        final List<String> upstream = new ArrayList<>();
        final Result once = decideBy(cfg(), (line, round) -> {
            upstream.add(line + "@" + round);
            return WINS_EVERY_ROUND_NEVER_CONFIRMED.sample(line, round);
        });
        assertEquals(once.rollouts, 10, String.valueOf(once));
        assertEquals(upstream.stream().filter("1@7"::equals).count(), 1L, String.valueOf(upstream));
    }

    // ------------------------------------------------------------------------------------------- all three

    /** The live engine's search (all three): a later win ends it on its one sample, counted as quick and as late. */
    @Test
    public void theLiveSearchStopsOnTheFirstWinOfAnyRound() {
        final Result live = decideBy(liveSearch(), WINS_FROM_ROUND_1);
        assertEquals(live.rollouts, 5, String.valueOf(live));
        assertEquals(live.reason, "wins");
        assertEquals(decide(liveSearch(), BEHIND).rollouts, 6);
        final Map<String, Object> rec = recordAfter(36L, () -> {
            decideBy(liveSearch(), WINS_FROM_ROUND_1);
            decide(liveSearch(), BEHIND);
        });
        assertEquals(new ArrayList<>(rec.keySet()), keysPlus("prunes_at_two", "quick_win_stops", "late_win_stops"));
        assertEquals(rec.get("prunes_at_two"), 2L);
        assertEquals(rec.get("quick_win_stops"), 1L);
        assertEquals(rec.get("late_win_stops"), 1L);
    }

    /** Nothing is kept across decisions: a default decision after a live-search one is upstream's again. */
    @Test
    public void nothingIsKeptAcrossDecisions() {
        assertEquals(decide(liveSearch(), BEHIND).rollouts, 6);
        assertEquals(decide(cfg(), BEHIND).rollouts, 9);
        assertEquals(decideBy(liveSearch(), WINS_FROM_ROUND_1).rollouts, 5);
        assertEquals(decideBy(cfg(), WINS_FROM_ROUND_1).rollouts, 9);
    }

    // ------------------------------------------------------------------------------------------- the profiles

    /**
     * Two seats of one game on different profiles each read their own: the AI seat on a Prune2 profile, the other on
     * upstream's settings, then the other way round; and a seat's decision follows its own seat's profile.
     */
    @Test
    public void eachSeatReadsItsOwnProfile() throws Exception {
        addProfile(PRUNE2, "FLAT_MC_PRUNE_MIN_SAMPLES=2");
        addProfile(LIVE, "FLAT_MC_PRUNE_MIN_SAMPLES=2", "FLAT_MC_WIN_CONFIRM_SAMPLES=1",
                "FLAT_MC_WIN_STOP_ANY_ROUND=true");
        addProfile(UPSTREAM);
        assertNotSame(brainOf(ai), brainOf(opp));
        seatProfile(ai, PRUNE2);
        seatProfile(opp, UPSTREAM);
        Config mine = Config.fromProfile(brainOf(ai), ai);
        Config theirs = Config.fromProfile(brainOf(opp), opp);
        assertEquals(mine.pruneMinSamples, 2);
        assertEquals(mine.winConfirmSamples, 3);
        assertFalse(mine.winStopAnyRound);
        assertEquals(theirs.pruneMinSamples, 3);
        assertEquals(decide(trimmed(mine), BEHIND).rollouts, 6);
        assertEquals(decide(trimmed(theirs), BEHIND).rollouts, 9);
        seatProfile(ai, UPSTREAM);
        seatProfile(opp, LIVE);
        mine = Config.fromProfile(brainOf(ai), ai);
        theirs = Config.fromProfile(brainOf(opp), opp);
        assertEquals(mine.pruneMinSamples, 3, "read again at the next decision: nothing kept");
        assertEquals(mine.winConfirmSamples, 3);
        assertFalse(mine.winStopAnyRound);
        assertEquals(theirs.pruneMinSamples, 2);
        assertEquals(theirs.winConfirmSamples, 1);
        assertTrue(theirs.winStopAnyRound);
        seatProfile(ai, LIVE);
        assertEquals(decideBy(trimmed(Config.fromProfile(brainOf(ai), ai)), WINS_FROM_ROUND_1).rollouts, 5);
    }

    /** A value below the floor reads as the floor; one that is not a number reads as the default. */
    @Test
    public void floorsAndUnreadableValues() throws Exception {
        addProfile(LOW, "FLAT_MC_PRUNE_MIN_SAMPLES=0", "FLAT_MC_WIN_CONFIRM_SAMPLES=0");
        addProfile(BAD, "FLAT_MC_PRUNE_MIN_SAMPLES=two", "FLAT_MC_WIN_CONFIRM_SAMPLES=x",
                "FLAT_MC_WIN_STOP_ANY_ROUND=maybe");
        profile(LOW);
        final Config low = Config.fromProfile(brain(), ai);
        assertEquals(low.pruneMinSamples, 2);
        assertEquals(low.winConfirmSamples, 1);
        profile(BAD);
        final Config bad = Config.fromProfile(brain(), ai);
        assertEquals(bad.pruneMinSamples, 3);
        assertEquals(bad.winConfirmSamples, 3);
        assertFalse(bad.winStopAnyRound);
        // a configuration set below the floors in code is read at the floors by the search itself
        assertEquals(decide(floor(1), BEHIND).rollouts, 6);
        assertEquals(decide(floor(0), BEHIND).rollouts, 6);
        assertEquals(decideBy(confirm(0), WINS_FROM_ROUND_0).rollouts, 2);
        assertEquals(decideBy(confirm(-5), WINS_FROM_ROUND_0).rollouts, 2);
    }

    // ------------------------------------------------------------------------------------------- equal at two (Z)

    /** Line 0 is 100 behind line 1 in every round (two equal differences); line 2 is 90 then 120 behind (unequal). */
    private static final FlatMonteCarloPicker.SampleSource ONE_EQUAL_ONE_NOT = (line, round) ->
            line == 1 ? 1100L : line == 0 ? 1000L : round == 0 ? 1010L : 980L;

    /** The floor given, with FLAT_MC_PRUNE_EQUAL_AT_TWO on. */
    private Config equalAtTwo(final int floor) {
        final Config cfg = floor(floor);
        cfg.pruneEqualAtTwo = true;
        return cfg;
    }

    /** The samples one decision asks for, in order, as "line@round". */
    private List<String> asked(final Config cfg, final FlatMonteCarloPicker.SampleSource source) {
        final List<String> asked = new ArrayList<>();
        decideBy(cfg, (line, round) -> {
            asked.add(line + "@" + round);
            return source.sample(line, round);
        });
        return asked;
    }

    /** The Z setting is off by default, in the shipped Default.ai and in a fresh Config. */
    @Test
    public void equalAtTwoIsOffByDefault() {
        assertEquals(AiProps.FLAT_MC_PRUNE_EQUAL_AT_TWO.getDefault(), "false");
        assertFalse(Config.fromProfile(brain(), ai).pruneEqualAtTwo);
        assertFalse(new Config().pruneEqualAtTwo);
    }

    /**
     * With the setting on and the floor at 3, lines whose two paired differences are equal (100 and 90 behind in every
     * round) are dropped after round 1, on two pairs: 6 rollouts where the floor alone makes 9, each counted in
     * prunes_at_two; the leader is chosen, as without the setting.
     */
    @Test
    public void equalDifferencesAreDroppedAtTwo() {
        final Result z = decide(equalAtTwo(3), BEHIND);
        assertEquals(z.rollouts, 6, String.valueOf(z));
        final Result three = decide(floor(3), BEHIND);
        assertEquals(three.rollouts, 9);
        assertEquals(z.choice, three.choice);
        assertEquals(decide(equalAtTwo(3), CLOSE).rollouts, 18, "nothing 25 behind: nothing dropped");
        final Map<String, Object> rec = recordAfter(51L, () -> decide(equalAtTwo(3), BEHIND));
        assertEquals(new ArrayList<>(rec.keySet()), keysPlus("prunes_at_two"));
        assertEquals(rec.get("prunes_at_two"), 2L);
    }

    /**
     * Unequal differences wait for the floor: line 0 (100 and 100) is dropped after round 1, line 2 (90 and 120) only
     * after round 2, on three pairs: 3 + 3 + 2 = 8 rollouts and one prune at two; the floor alone drops both after round
     * 2 (9) and counts none. The same for MS1's ONE_NOW_ONE_LATER (0 then 200 behind): 8, one prune at two.
     */
    @Test
    public void unequalDifferencesWaitForTheFloor() {
        assertEquals(asked(equalAtTwo(3), ONE_EQUAL_ONE_NOT),
                List.of("0@0", "1@0", "2@0", "0@1", "1@1", "2@1", "1@2", "2@2"));
        assertEquals(decideBy(floor(3), ONE_EQUAL_ONE_NOT).rollouts, 9);
        final Map<String, Object> rec = recordAfter(52L, () -> decideBy(equalAtTwo(3), ONE_EQUAL_ONE_NOT));
        assertEquals(rec.get("prunes_at_two"), 1L, "line 2 was dropped on three pairs");
        assertEquals(decideBy(equalAtTwo(3), ONE_NOW_ONE_LATER).rollouts, 8);
        final Map<String, Object> later = recordAfter(53L, () -> decideBy(equalAtTwo(3), ONE_NOW_ONE_LATER));
        assertEquals(later.get("prunes_at_two"), 1L);
    }

    /**
     * The leader is never dropped, and a line whose equal differences are not more than the minimum lead (25) stays:
     * on arrays with two samples a line, line 1 leads; line 0 (100 behind twice) is dropped, line 2 (20 behind twice)
     * stays. With line 0's bonus of 150 it leads instead and is kept; lines 1 (50) and 2 (70) are dropped. Without the
     * setting nothing is dropped below the floor.
     */
    @Test
    public void theLeaderIsNeverDroppedByIt() {
        final long[][] vals = { { 1000, 1000 }, { 1100, 1100 }, { 1080, 1080 } };
        final int[] count = { 2, 2, 2 };
        boolean[] pruned = new boolean[3];
        final int[] atTwo = new int[1];
        assertEquals(FlatMonteCarloPicker.pruneBehind(vals, count, new boolean[3], pruned, 3, 0, 3, atTwo, true), 1);
        assertEquals(pruned, new boolean[] { true, false, false });
        assertEquals(atTwo[0], 1);
        pruned = new boolean[3];
        assertEquals(FlatMonteCarloPicker.pruneBehind(vals, count, new boolean[3], pruned, 3, 150, 3, null, true), 2);
        assertEquals(pruned, new boolean[] { false, true, true });
        pruned = new boolean[3];
        assertEquals(FlatMonteCarloPicker.pruneBehind(vals, count, new boolean[3], pruned, 3, 0, 3, null, false), 0);
        assertEquals(pruned, new boolean[3]);
        // a line ahead of the leader in one sample and far behind in the other: unequal, it waits
        final long[][] mixed = { { 1000, 1000 }, { 1100, 1100 }, { 1150, 800 } };
        pruned = new boolean[3];
        assertEquals(FlatMonteCarloPicker.pruneBehind(mixed, count, new boolean[3], pruned, 3, 0, 3, null, true), 1);
        assertEquals(pruned, new boolean[] { true, false, false });
    }

    /** At a floor of 2 the setting changes nothing: the same samples asked, the same counts, the same prunes at two. */
    @Test
    public void atFloorTwoItIsTheFloorAlone() {
        for (final FlatMonteCarloPicker.SampleSource s : List.of(ONE_EQUAL_ONE_NOT, ONE_NOW_ONE_LATER,
                WINS_FROM_ROUND_1, LUCKY_IN_ROUND_0, (FlatMonteCarloPicker.SampleSource) (line, round) -> BEHIND[line])) {
            assertEquals(asked(equalAtTwo(2), s), asked(floor(2), s));
        }
        final Map<String, Object> z = recordAfter(54L, () -> decide(equalAtTwo(2), BEHIND));
        final Map<String, Object> two = recordAfter(55L, () -> decide(floor(2), BEHIND));
        assertEquals(new ArrayList<>(z.keySet()), new ArrayList<>(two.keySet()));
        assertEquals(z.get("prunes_at_two"), two.get("prunes_at_two"));
        assertEquals(z.get("rollouts"), two.get("rollouts"));
    }

    /** The setting on one seat's profile does not reach the other seat, either way round. */
    @Test
    public void equalAtTwoOnOneSeatOnly() throws Exception {
        addProfile(PRUNE_Z, "FLAT_MC_PRUNE_EQUAL_AT_TWO=true");
        addProfile(UPSTREAM);
        seatProfile(ai, PRUNE_Z);
        seatProfile(opp, UPSTREAM);
        Config mine = Config.fromProfile(brainOf(ai), ai);
        Config theirs = Config.fromProfile(brainOf(opp), opp);
        assertTrue(mine.pruneEqualAtTwo);
        assertEquals(mine.pruneMinSamples, 3);
        assertFalse(theirs.pruneEqualAtTwo);
        assertEquals(decide(trimmed(mine), BEHIND).rollouts, 6);
        assertEquals(decide(trimmed(theirs), BEHIND).rollouts, 9);
        seatProfile(ai, UPSTREAM);
        seatProfile(opp, PRUNE_Z);
        mine = Config.fromProfile(brainOf(ai), ai);
        theirs = Config.fromProfile(brainOf(opp), opp);
        assertFalse(mine.pruneEqualAtTwo, "read again at the next decision: nothing kept");
        assertTrue(theirs.pruneEqualAtTwo);
        assertEquals(decide(trimmed(mine), BEHIND).rollouts, 9);
        assertEquals(decide(trimmed(theirs), BEHIND).rollouts, 6);
    }
}
