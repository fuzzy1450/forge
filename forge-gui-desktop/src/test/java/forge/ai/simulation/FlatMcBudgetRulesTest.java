package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotSame;
import static org.testng.Assert.assertSame;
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
import forge.ai.ComputerUtilCard;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.simulation.FlatMcGame.Tally;
import forge.ai.simulation.FlatMonteCarloPicker.Config;
import forge.ai.simulation.FlatMonteCarloPicker.Mode;
import forge.ai.simulation.FlatMonteCarloPicker.Result;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.SimScope;

/**
 * Option D's three search-budget rules (MTG_DeckMaker speedup round 2026-11-29, re-fitted on 2026-11-30 to upstream's
 * search loop as MS1 has it): merging a line whose first sample equals an earlier line's, the clamp stop and the early
 * stop on a lead, each after the first round (round 0), all off by default; the lead stop never fires for a leader whose
 * round-0 win failed its confirmation (a lucky win), and a round-0 win that confirms ends the search before any rule.
 * Every decision compares three lines, three bears at the second main phase, and reads each line's samples, a win's
 * confirm samples included (rounds 7 and 8), from {@link FlatMonteCarloPicker#samplesForTest}: a sample is a function
 * of the line and the round, so how many rollouts a decision makes is known exactly. No bonus but where a test sets
 * it, six rounds at most (four plus two extra), pruning on, the prune floor upstream's 3 but where a test sets it.
 *
 * <p>With the rules off the counts are MS1's (FlatMcSearchRulesTest): lines never 25 apart race all six rounds, 18
 * rollouts; lines 100 and 90 behind are dropped after round 2, 9 rollouts.
 */
public class FlatMcBudgetRulesTest extends FlatMcTestBase {
    private static final long W = FlatMonteCarloPicker.WIN_VALUE;
    private static final long[] CLOSE = { 1000, 1010, 1020 };
    private static final long[] BEHIND = { 1000, 1100, 1010 };
    /** Line 1 wins in every round, its confirm samples included. */
    private static final FlatMonteCarloPicker.SampleSource WINS_FROM_ROUND_0 = (line, round) ->
            line == 1 ? W : 1000L + 10 * line;
    /** Line 1 wins in round 0 only; its confirm sample (round 7) and later rounds do not: a lucky win. */
    private static final FlatMonteCarloPicker.SampleSource LUCKY_IN_ROUND_0 = (line, round) ->
            line == 1 && round == 0 ? W : 1000L + 10 * line;
    /** As LUCKY_IN_ROUND_0, but line 1's round-0 sample is 19000, no win: the same lead, no confirmation, no luck. */
    private static final FlatMonteCarloPicker.SampleSource LEADS_IN_ROUND_0 = (line, round) ->
            line == 1 && round == 0 ? 19000L : 1000L + 10 * line;

    private static final String SPEED_D = "MsdTestSpeedD";
    private static final String SPEED_C = "MsdTestSpeedC";
    private static final String OFF = "MsdTestAllOff";
    private static final String BAD = "MsdTestUnreadable";
    private static final String PRUNE_ZD = "MsdTestPruneZD";
    private static final String PRUNE_2D = "MsdTestPrune2D";
    /** Upstream's search settings: the Default profile as it read before the release (floor 3, option D off). */
    private static final String UPSTREAM = "MsdTestUpstream";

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
        for (final String name : List.of(SPEED_D, SPEED_C, OFF, BAD, PRUNE_ZD, PRUNE_2D, UPSTREAM)) {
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
     *  option D rule off but where a test writes it, as Default.ai read before the release. */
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

    private static final String[] SPEED_D_LINES = { "FLAT_MC_MERGE_EQUAL_LINES=true", "FLAT_MC_CLAMP_STOP=true",
        "FLAT_MC_EARLY_STOP_LEAD=100", "FLAT_MC_EARLY_STOP_FROM_TURN=16" };
    private static final String[] SPEED_C_LINES = { "FLAT_MC_MERGE_EQUAL_LINES=true", "FLAT_MC_CLAMP_STOP=true",
        "FLAT_MC_EARLY_STOP_LEAD=200", "FLAT_MC_EARLY_STOP_FROM_TURN=0" };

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

    private Config merge() {
        final Config cfg = cfg();
        cfg.mergeEqualLines = true;
        return cfg;
    }

    private Config clamp() {
        final Config cfg = cfg();
        cfg.clampStop = true;
        return cfg;
    }

    private Config lead(final int margin, final int fromTurn) {
        final Config cfg = cfg();
        cfg.earlyStopLead = margin;
        cfg.earlyStopFromTurn = fromTurn;
        return cfg;
    }

    /** Every rule on: merge, clamp, lead 100 from the start. */
    private Config allOn() {
        final Config cfg = lead(100, 0);
        cfg.mergeEqualLines = true;
        cfg.clampStop = true;
        return cfg;
    }

    private static Config floor(final Config cfg, final int floor) {
        cfg.pruneMinSamples = floor;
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

    /** The samples one decision asks for, in order, as "line@round". */
    private List<String> asked(final Config cfg, final FlatMonteCarloPicker.SampleSource source) {
        final List<String> asked = new ArrayList<>();
        decideBy(cfg, (line, round) -> {
            asked.add(line + "@" + round);
            return source.sample(line, round);
        });
        return asked;
    }

    private static FlatMonteCarloPicker.SampleSource constant(final long... values) {
        return (line, round) -> values[line];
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

    // ------------------------------------------------------------------------------------------- all off

    /** A seat with no profile reads every rule off, the code defaults; so does a fresh Config (the shipped profiles
     *  list the four keys on: FlatMcReleaseSearchSettingsTest). */
    @Test
    public void theDefaultsAreOff() {
        assertEquals(AiProps.FLAT_MC_MERGE_EQUAL_LINES.getDefault(), "false");
        assertEquals(AiProps.FLAT_MC_CLAMP_STOP.getDefault(), "false");
        assertEquals(AiProps.FLAT_MC_EARLY_STOP_LEAD.getDefault(), "0");
        assertEquals(AiProps.FLAT_MC_EARLY_STOP_FROM_TURN.getDefault(), "0");
        final Config cfg = Config.fromProfile(brain(), ai);
        assertFalse(cfg.mergeEqualLines);
        assertFalse(cfg.clampStop);
        assertEquals(cfg.earlyStopLead, 0);
        assertEquals(cfg.earlyStopFromTurn, 0);
        final Config fresh = new Config();
        assertFalse(fresh.mergeEqualLines);
        assertFalse(fresh.clampStop);
        assertEquals(fresh.earlyStopLead, 0);
        assertEquals(fresh.earlyStopFromTurn, 0);
    }

    /** The test profiles' lines read as written: SpeedD and SpeedC; an unreadable or negative number reads as 0. */
    @Test
    public void theProfilesReadAsWritten() throws Exception {
        addProfile(SPEED_D, SPEED_D_LINES);
        addProfile(SPEED_C, SPEED_C_LINES);
        addProfile(BAD, "FLAT_MC_MERGE_EQUAL_LINES=yes", "FLAT_MC_EARLY_STOP_LEAD=lots",
                "FLAT_MC_EARLY_STOP_FROM_TURN=-3");
        profile(SPEED_D);
        final Config d = Config.fromProfile(brain(), ai);
        assertTrue(d.mergeEqualLines);
        assertTrue(d.clampStop);
        assertEquals(d.earlyStopLead, 100);
        assertEquals(d.earlyStopFromTurn, 16);
        profile(SPEED_C);
        final Config c = Config.fromProfile(brain(), ai);
        assertTrue(c.mergeEqualLines);
        assertTrue(c.clampStop);
        assertEquals(c.earlyStopLead, 200);
        assertEquals(c.earlyStopFromTurn, 0);
        profile(BAD);
        final Config bad = Config.fromProfile(brain(), ai);
        assertFalse(bad.mergeEqualLines);
        assertFalse(bad.clampStop);
        assertEquals(bad.earlyStopLead, 0);
        assertEquals(bad.earlyStopFromTurn, 0);
    }

    /**
     * Off, the rollout counts are MS1's: 18 for lines never 25 apart, 9 for lines 100 and 90 behind (dropped after round
     * 2), 4 for a round-0 win confirmed twice, 18 + 1 for a lucky win; equal lines and a lead far above any margin
     * change nothing.
     */
    @Test
    public void offTheCountsAreMs1s() {
        assertEquals(decide(cfg(), CLOSE).rollouts, 18);
        assertEquals(decide(cfg(), BEHIND).rollouts, 9);
        assertEquals(decide(cfg(), 1000, 1010, 1010).rollouts, 18);
        assertEquals(decide(cfg(), 19900, 19850, 19800).rollouts, 9);
        assertEquals(decide(cfg(), 1000, 1300, 1150).rollouts, 9);
        assertEquals(decideBy(cfg(), WINS_FROM_ROUND_0).rollouts, 4);
        assertEquals(decideBy(cfg(), LUCKY_IN_ROUND_0).rollouts, 18 + 1);
    }

    /**
     * All keys off asks for exactly the samples MS1's search asks for, in its order: a seat on the code defaults and a
     * profile that writes the four keys at their off values (at upstream's floor, addProfile) ask the same samples, and
     * those are the rounds' as MS1 runs them.
     */
    @Test
    public void allOffAsksExactlyMs1sSamples() throws Exception {
        addProfile(OFF, "FLAT_MC_MERGE_EQUAL_LINES=false", "FLAT_MC_CLAMP_STOP=false", "FLAT_MC_EARLY_STOP_LEAD=0",
                "FLAT_MC_EARLY_STOP_FROM_TURN=0");
        final List<FlatMonteCarloPicker.SampleSource> sources = List.of(constant(CLOSE), constant(BEHIND),
                constant(1000, 1010, 1010), constant(19900, 19850, 19800), constant(1000, 1300, 1150),
                WINS_FROM_ROUND_0, LUCKY_IN_ROUND_0, LEADS_IN_ROUND_0);
        final List<List<String>> byDefault = new ArrayList<>();
        for (final FlatMonteCarloPicker.SampleSource s : sources) {
            byDefault.add(asked(cfg(), s));
        }
        profile(OFF);
        for (int i = 0; i < sources.size(); i++) {
            assertEquals(asked(cfg(), sources.get(i)), byDefault.get(i), "source " + i);
        }
        assertEquals(byDefault.get(1), List.of("0@0", "1@0", "2@0", "0@1", "1@1", "2@1", "0@2", "1@2", "2@2"));
        assertEquals(byDefault.get(5), List.of("0@0", "1@0", "1@7", "1@8"));
        final List<String> lucky = new ArrayList<>(List.of("0@0", "1@0", "1@7", "2@0"));
        for (int r = 1; r <= 5; r++) {
            lucky.addAll(List.of("0@" + r, "1@" + r, "2@" + r));
        }
        assertEquals(byDefault.get(6), lucky);
        final Map<String, Object> rec = recordAfter(40L, () -> {
            for (final FlatMonteCarloPicker.SampleSource s : sources) {
                decideBy(cfg(), s);
            }
        });
        assertEquals(new ArrayList<>(rec.keySet()), FlatMcGame.TALLY_KEYS, "the rules off write no new key");
    }

    // ------------------------------------------------------------------------------------------- merge

    /**
     * Lines 1 and 2 sample the same value: merged, line 2 runs round 0 alone, and lines 0 and 1 race the five later
     * rounds, 3 + 2 * 5 = 13 rollouts where the unmerged search makes 18. The earlier line stands for both and is chosen.
     */
    @Test
    public void mergedLinesCostOneLinesLaterRounds() {
        final Result off = decide(cfg(), 1000, 1010, 1010);
        final Result on = decide(merge(), 1000, 1010, 1010);
        assertEquals(off.rollouts, 18);
        assertEquals(on.rollouts, 13, String.valueOf(on));
        assertSame(on.choice, off.choice, "the earlier of the two equal lines, as the full search chooses");
        assertEquals(on.reason, "override", String.valueOf(on));
    }

    /**
     * Line 2 samples what line 1 does in round 0 and 200 more in every later round. Off, line 2 races on, is the leader
     * and is chosen (lines 0 and 1 dropped after round 2: 9 rollouts); on, it is merged after round 0 and never sampled
     * again, so the earlier line (1) is chosen instead, after 13 rollouts: a merged line is passed over by the best-mean
     * pick, as the replay prices it.
     */
    @Test
    public void aMergedLineIsPassedOverEvenWhenItWouldHaveLed() {
        final FlatMonteCarloPicker.SampleSource later = (line, round) -> line == 0 ? 1000L
                : line == 1 ? 1010L : round == 0 ? 1010L : 1210L;
        final Result off = decideBy(cfg(), later);
        final Result on = decideBy(merge(), later);
        assertNotSame(on.choice, off.choice, String.valueOf(on) + " / " + off);
        assertSame(off.choice, decide(cfg(), 1000, 900, 1210).choice, "off: line 2, the line that leads");
        assertSame(on.choice, decide(cfg(), 1000, 1010, 900).choice, "on: line 1, which stands for both");
        assertEquals(off.rollouts, 9, String.valueOf(off));
        assertEquals(on.rollouts, 13, String.valueOf(on));
    }

    /** Distinct first samples merge nothing. */
    @Test
    public void distinctLinesAreNotMerged() {
        assertEquals(decide(merge(), CLOSE).rollouts, 18);
        assertEquals(decide(merge(), BEHIND).rollouts, 9);
    }

    /**
     * The merge under both prune floors. Lines 1 and 2 at 1100, line 0 100 behind. Off: floor 3 drops line 0 after round
     * 2 and lines 1 and 2 race on to round 5, 9 + 3 * 2 = 15; floor 2 drops it after round 1, 6 + 4 * 2 = 14. On, line 2
     * is merged after round 0 and line 0 races line 1 alone until the floor drops it: floor 3 after round 2, 3 + 2 + 2 =
     * 7; floor 2 after round 1, 3 + 2 = 5, a prune at two. Line 1 is chosen every time.
     */
    @Test
    public void theMergeUnderBothFloors() {
        final long[] twoEqual = { 1000, 1100, 1100 };
        final Result off3 = decide(floor(cfg(), 3), twoEqual);
        assertEquals(off3.rollouts, 15, String.valueOf(off3));
        assertEquals(decide(floor(cfg(), 2), twoEqual).rollouts, 14);
        final Result on3 = decide(floor(merge(), 3), twoEqual);
        assertEquals(on3.rollouts, 7, String.valueOf(on3));
        final Result on2 = decide(floor(merge(), 2), twoEqual);
        assertEquals(on2.rollouts, 5, String.valueOf(on2));
        assertSame(on3.choice, off3.choice);
        assertSame(on2.choice, off3.choice);
        final Map<String, Object> two = recordAfter(41L, () -> decide(floor(merge(), 2), twoEqual));
        assertEquals(new ArrayList<>(two.keySet()), keysPlus("prunes_at_two", "merged_lines"));
        assertEquals(two.get("prunes_at_two"), 1L, "line 0, dropped on two pairs; the merged line is not a prune");
        assertEquals(two.get("merged_lines"), 1L);
        final Map<String, Object> three = recordAfter(42L, () -> decide(floor(merge(), 3), twoEqual));
        assertEquals(new ArrayList<>(three.keySet()), keysPlus("merged_lines"));
    }

    // ------------------------------------------------------------------------------------------- clamp stop

    /** Every first sample at or above 19800: the decision stops after round 0, 3 rollouts. */
    @Test
    public void allAtTheClampStopsAfterRoundZero() {
        assertEquals(decide(clamp(), 19900, 19850, 19800).rollouts, 3);
        assertEquals(decide(clamp(), -19900, -19850, -19800).rollouts, 3);
    }

    /** Both signs, or one line short of the clamp: the search goes on as it would. */
    @Test
    public void notAllAtTheClampGoesOn() {
        assertEquals(decide(clamp(), 19900, -19900, 19900).rollouts, decide(cfg(), 19900, -19900, 19900).rollouts);
        assertEquals(decide(clamp(), 19900, 19850, 19799).rollouts, decide(cfg(), 19900, 19850, 19799).rollouts);
    }

    // ------------------------------------------------------------------------------------------- early stop

    /**
     * A lead of 150 over the next line, margin 100: the decision stops after round 0 (3 rollouts) and the one-sample
     * rule decides (the gap is above twice the bonus, 0): line 1 is chosen, as the full search (9 rollouts) chooses.
     */
    @Test
    public void aLeadAboveTheMarginStopsAfterRoundZero() {
        final Result on = decide(lead(100, 0), 1000, 1300, 1150);
        final Result off = decide(cfg(), 1000, 1300, 1150);
        assertEquals(on.rollouts, 3, String.valueOf(on));
        assertEquals(off.rollouts, 9, "dropped after round 2 without the rule");
        assertSame(on.choice, off.choice);
    }

    /** The lead must be MORE than the margin: a lead of exactly 150 with margin 150 goes on. */
    @Test
    public void aLeadAtTheMarginGoesOn() {
        assertEquals(decide(lead(150, 0), 1000, 1300, 1150).rollouts, 9);
    }

    /** The game is at turn 5: from turn 6 the rule does nothing yet, from turn 5 it stops. */
    @Test
    public void beforeTheTurnGivenTheLeadRuleDoesNothing() {
        assertEquals(decide(lead(100, 6), 1000, 1300, 1150).rollouts, decide(cfg(), 1000, 1300, 1150).rollouts);
        assertEquals(decide(lead(100, 5), 1000, 1300, 1150).rollouts, 3);
    }

    /** Merged lines are out of the race when the lead is measured: two equal leaders, one merged, leave a lead. */
    @Test
    public void theLeadIsMeasuredAfterTheMerge() {
        // two equal leaders: no lead; line 0 is dropped after round 2 and lines 1 and 2 race on: 9 + 3 * 2
        assertEquals(decide(lead(100, 0), 1000, 1300, 1300).rollouts, 15);
        final Config both = lead(100, 0);
        both.mergeEqualLines = true;
        assertEquals(decide(both, 1000, 1300, 1300).rollouts, 3, "line 2 merged into line 1, which leads line 0 by 300");
    }

    /**
     * Line 0's bonus counts in the lead, as the final pick counts it: with a bonus of 80 (line 0 the approved play, so
     * its whole bonus) and a margin of 100, line 1 at 170 above line 0 leads it by 90 and the search goes on; at 190
     * above it leads by 110 and the decision stops after round 0. Without the bonus, 170 already stops it.
     */
    @Test
    public void theLeadCountsLineZerosBonus() {
        final Config bonusOff = cfg();
        bonusOff.heuristicBonus = 80;
        final Config bonusLead = lead(100, 0);
        bonusLead.heuristicBonus = 80;
        assertEquals(decide(bonusLead, 1000, 1170, 900).rollouts, decide(bonusOff, 1000, 1170, 900).rollouts,
                "a lead of 90 once the bonus is counted: the rule does nothing");
        final Result stopped = decide(bonusLead, 1000, 1190, 900);
        assertEquals(stopped.rollouts, 3, String.valueOf(stopped));
        assertSame(stopped.choice, decide(bonusOff, 1000, 1190, 900).choice, "the margin is above the bonus: same pick");
        assertEquals(decide(lead(100, 0), 1000, 1170, 900).rollouts, 3);
    }

    /**
     * The controller's reading of a lucky leader: line 1's round-0 win fails its confirmation, so its 20000 leads every
     * line by far more than the margin, yet the lead stop does not fire, and the search runs as with the rules off
     * (18 + 1 rollouts, no lead stop counted). The same lead from a sample that is no win (19000) stops it after round
     * 0. With every rule on the lucky line still runs the whole search: no merge, no clamp (1000 is far from it).
     */
    @Test
    public void aLuckyLeaderDoesNotFireTheLeadStop() {
        final Result lucky = decideBy(lead(100, 0), LUCKY_IN_ROUND_0);
        assertEquals(lucky.rollouts, 18 + 1, String.valueOf(lucky));
        assertEquals(lucky.rollouts, decideBy(cfg(), LUCKY_IN_ROUND_0).rollouts);
        assertSame(lucky.choice, decideBy(cfg(), LUCKY_IN_ROUND_0).choice);
        assertEquals(asked(allOn(), LUCKY_IN_ROUND_0), asked(cfg(), LUCKY_IN_ROUND_0));
        final Result notLucky = decideBy(lead(100, 0), LEADS_IN_ROUND_0);
        assertEquals(notLucky.rollouts, 3, String.valueOf(notLucky));
        final Map<String, Object> rec = recordAfter(43L, () -> {
            decideBy(lead(100, 0), LUCKY_IN_ROUND_0);
            decideBy(allOn(), LUCKY_IN_ROUND_0);
        });
        assertEquals(new ArrayList<>(rec.keySet()), FlatMcGame.TALLY_KEYS, "no rule fired");
    }

    /**
     * A round-0 win that confirms ends the search inside round 0, before any rule can run, with every rule on: 4
     * rollouts (lines 0 and 1, then line 1's two confirm samples), reason "wins", no rule counted; lines 0 and 2 equal,
     * which a merge would join, change nothing.
     */
    @Test
    public void aConfirmedRoundZeroWinEndsTheSearchBeforeAnyRule() {
        final Result won = decideBy(allOn(), WINS_FROM_ROUND_0);
        assertEquals(won.rollouts, 4, String.valueOf(won));
        assertEquals(won.reason, "wins");
        assertSame(won.choice, decideBy(cfg(), WINS_FROM_ROUND_0).choice);
        final FlatMonteCarloPicker.SampleSource equalOthers = (line, round) -> line == 1 ? W : 1000L;
        assertEquals(asked(allOn(), equalOthers), List.of("0@0", "1@0", "1@7", "1@8"));
        final Map<String, Object> rec = recordAfter(44L, () -> {
            decideBy(allOn(), WINS_FROM_ROUND_0);
            decideBy(allOn(), equalOthers);
        });
        assertEquals(new ArrayList<>(rec.keySet()), FlatMcGame.TALLY_KEYS);
    }

    // ------------------------------------------------------------------------------------------- together

    /**
     * Each rule alone and all together. Together they run in the replay's order, merge, clamp, lead: equal lines merge
     * and the search goes on (13); all at the clamp stops on the clamp, even where the lead would stop it too (19999
     * leads 19850 by 149), and is counted as a clamp stop only; a lead stops on the lead (3); lines never 25 apart are
     * left alone (18).
     */
    @Test
    public void eachRuleAloneAndAllTogether() {
        assertEquals(decide(merge(), 1000, 1010, 1010).rollouts, 13);
        assertEquals(decide(clamp(), 19800, 19999, 19850).rollouts, 3);
        assertEquals(decide(lead(100, 0), 19800, 19999, 19850).rollouts, 3);
        assertEquals(decide(lead(100, 0), 1000, 1300, 1150).rollouts, 3);
        assertEquals(decide(allOn(), 1000, 1010, 1010).rollouts, 13);
        assertEquals(decide(allOn(), 19800, 19999, 19850).rollouts, 3);
        assertEquals(decide(allOn(), 1000, 1300, 1150).rollouts, 3);
        assertEquals(decide(allOn(), CLOSE).rollouts, 18);
        final Map<String, Object> rec = recordAfter(45L, () -> decide(allOn(), 19800, 19999, 19850));
        assertEquals(new ArrayList<>(rec.keySet()), keysPlus("clamp_stops"), "the clamp comes first");
        // the merge and the lead in one decision: line 2 merged into line 1, which then leads line 0 by 300
        final Map<String, Object> both = recordAfter(46L, () -> decide(allOn(), 1000, 1300, 1300));
        assertEquals(new ArrayList<>(both.keySet()), keysPlus("merged_lines", "lead_stops"));
    }

    // ------------------------------------------------------------------------------------------- the tally

    /**
     * Under a bound scope each rule that fires is counted in the seat's tally, and its record carries the three counts
     * after {@link FlatMcGame#TALLY_KEYS} (and after MS1's, none here); a seat whose rules never fire writes exactly
     * those keys.
     */
    @Test
    public void theTallyCountsEachRule() {
        final Map<String, Object> off = recordAfter(21L, () -> decide(cfg(), 1000, 1010, 1010));
        assertEquals(new ArrayList<>(off.keySet()), FlatMcGame.TALLY_KEYS);
        final Tally t = Scoped.under(new SimScope(22L), () -> {
            decide(allOn(), 1000, 1010, 1010); // one merge, no stop
            decide(allOn(), 19900, 19850, 19800); // clamp stop
            decide(allOn(), 1000, 1300, 1150); // lead stop
            return FlatMcGame.current().tally(ai.getId());
        });
        assertEquals(t.mergedLines, 1L);
        assertEquals(t.clampStops, 1L);
        assertEquals(t.leadStops, 1L);
        assertEquals(new ArrayList<>(t.toRecord().keySet()), keysPlus("merged_lines", "clamp_stops", "lead_stops"));
    }

    // ------------------------------------------------------------------------------------------- the seats

    /**
     * Two seats of one game on different profiles each read their own rules: the AI seat on SpeedD, the other on
     * upstream's settings, then the other way round (SpeedC). The game is moved to turn 16, where SpeedD's lead stop
     * applies.
     */
    @Test
    public void eachSeatReadsItsOwnRules() throws Exception {
        addProfile(SPEED_D, SPEED_D_LINES);
        addProfile(SPEED_C, SPEED_C_LINES);
        addProfile(UPSTREAM);
        setTurn(16);
        assertNotSame(brainOf(ai), brainOf(opp));
        seatProfile(ai, SPEED_D);
        seatProfile(opp, UPSTREAM);
        Config mine = Config.fromProfile(brainOf(ai), ai);
        Config theirs = Config.fromProfile(brainOf(opp), opp);
        assertTrue(mine.mergeEqualLines);
        assertEquals(mine.earlyStopLead, 100);
        assertEquals(mine.earlyStopFromTurn, 16);
        assertFalse(theirs.mergeEqualLines);
        assertFalse(theirs.clampStop);
        assertEquals(theirs.earlyStopLead, 0);
        assertEquals(decide(trimmed(mine), 1000, 1300, 1150).rollouts, 3);
        assertEquals(decide(trimmed(theirs), 1000, 1300, 1150).rollouts, 9);
        seatProfile(ai, UPSTREAM);
        seatProfile(opp, SPEED_C);
        mine = Config.fromProfile(brainOf(ai), ai);
        theirs = Config.fromProfile(brainOf(opp), opp);
        assertFalse(mine.mergeEqualLines, "read again at the next decision: nothing kept");
        assertEquals(mine.earlyStopLead, 0);
        assertTrue(theirs.clampStop);
        assertEquals(theirs.earlyStopLead, 200);
        assertEquals(theirs.earlyStopFromTurn, 0);
        assertEquals(decide(trimmed(mine), 1000, 1300, 1150).rollouts, 9);
        assertEquals(decide(trimmed(theirs), 1000, 1300, 1150).rollouts, 9, "a lead of 150 is not more than 200");
        assertEquals(decide(trimmed(theirs), 1000, 1400, 1150).rollouts, 3, "a lead of 250 is");
        // SpeedD before its turn: at turn 15 its lead stop does nothing, the merge still acts
        setTurn(15);
        seatProfile(ai, SPEED_D);
        assertEquals(decide(trimmed(Config.fromProfile(brainOf(ai), ai)), 1000, 1300, 1150).rollouts, 9);
        assertEquals(decide(trimmed(Config.fromProfile(brainOf(ai), ai)), 1000, 1010, 1010).rollouts, 13);
    }

    // ------------------------------------------------------------------------------------------- the helpers

    @Test
    public void theHelpersOnArrays() {
        final long[][] vals = { { 5 }, { 7 }, { 5 }, { 7 }, { 9 } };
        final int[] count = { 1, 1, 1, 1, 1 };
        final boolean[] invalid = new boolean[5];
        final boolean[] pruned = new boolean[5];
        final boolean[] merged = new boolean[5];
        assertEquals(FlatMonteCarloPicker.mergeEqualLines(vals, count, invalid, pruned, merged, 5), 2);
        assertEquals(merged, new boolean[] { false, false, true, true, false });
        assertEquals(pruned, merged);
        final long[] sum = { 5, 7, 5, 7, 9 };
        // racing 0, 1, 4: means 5 + bonus, 7, 9
        assertFalse(FlatMonteCarloPicker.leadsBy(sum, count, invalid, pruned, null, 5, 0, 2), "9 - 7 = 2 is not more than 2");
        assertTrue(FlatMonteCarloPicker.leadsBy(sum, count, invalid, pruned, null, 5, 0, 1));
        assertFalse(FlatMonteCarloPicker.leadsBy(sum, count, invalid, pruned, null, 5, 4, 0), "line 0's bonus: 9 against 9");
        final boolean[] lucky = new boolean[5];
        lucky[4] = true;
        assertFalse(FlatMonteCarloPicker.leadsBy(sum, count, invalid, pruned, lucky, 5, 0, 1), "the leader is lucky");
        lucky[4] = false;
        lucky[1] = true;
        assertTrue(FlatMonteCarloPicker.leadsBy(sum, count, invalid, pruned, lucky, 5, 0, 1), "a lucky line behind");
        assertTrue(FlatMonteCarloPicker.allAtClamp(new long[][] { { 19800 }, { 20000 } }, new int[] { 1, 1 },
                new boolean[2], 2));
        assertTrue(FlatMonteCarloPicker.allAtClamp(new long[][] { { 19800 }, { 0 } }, new int[] { 1, 0 },
                new boolean[2], 2), "a line with no sample adds nothing");
        assertFalse(FlatMonteCarloPicker.allAtClamp(new long[][] { { 0 } }, new int[] { 0 }, new boolean[1], 1),
                "no sample at all: no stop");
        assertTrue(FlatMonteCarloPicker.allAtClamp(new long[][] { { 19800, 0 } }, new int[] { 2 }, new boolean[1], 1),
                "the first sample alone is read");
    }

    // ------------------------------------------------------------------------------------------- the fix round

    /** Lines within 50 of each other in round 0, and 330 apart from round 1 on (line 1 at 1350, line 2 at 1020). */
    private static final FlatMonteCarloPicker.SampleSource APART_FROM_ROUND_1 = (line, round) ->
            line == 0 ? 1000L : line == 2 ? 1020L : round == 0 ? 1050L : 1350L;

    /**
     * The rules act after round 0 only (review finding DR-1). With the lead rule at 100 from the start, round 0 leaves
     * no lead (1050 against 1020: 30), and the search asks exactly the samples the full search asks, every rule on or
     * the lead alone, with no rule counted. Rules run after every round would stop it after round 1, at 6 rollouts:
     * line 1's mean 1200 then leads line 2's 1020 by 180.
     */
    @Test
    public void theRulesActAfterRoundZeroOnly() {
        final List<String> full = asked(cfg(), APART_FROM_ROUND_1);
        assertTrue(full.size() >= 9, String.valueOf(full));
        assertEquals(asked(lead(100, 0), APART_FROM_ROUND_1), full);
        assertEquals(asked(allOn(), APART_FROM_ROUND_1), full);
        final Map<String, Object> rec = recordAfter(47L, () -> {
            decideBy(lead(100, 0), APART_FROM_ROUND_1);
            decideBy(allOn(), APART_FROM_ROUND_1);
        });
        assertEquals(new ArrayList<>(rec.keySet()), FlatMcGame.TALLY_KEYS, "no rule fired");
    }

    /**
     * A stop's pick goes through the override test, as a full search's does (review finding DR-2). Bonus 80, line 0 the
     * approved play, so its whole bonus. Every line at the clamp: 19800, 19900, 19850 stops after round 0, 3 rollouts;
     * line 1 has the best mean (19900 against 19880 with the bonus), but on one sample a line must lead line 0 by twice
     * the bonus (19960), so line 0 is kept. At 19800, 19999, 19850 (the review's values) line 1 clears that by 39 and
     * is chosen: those values alone could not tell the rule from its absence.
     */
    @Test
    public void aStopsPickGoesThroughTheOneSampleRule() {
        final SpellAbility line0 = decide(cfg(), 2000, 1000, 1000).choice;
        final SpellAbility line1 = decide(cfg(), 1000, 2000, 1000).choice;
        assertNotSame(line0, line1);
        final Config bonusClamp = clamp();
        bonusClamp.heuristicBonus = 80;
        final Result kept = decide(bonusClamp, 19800, 19900, 19850);
        assertEquals(kept.rollouts, 3, String.valueOf(kept));
        assertSame(kept.choice, line0, String.valueOf(kept));
        assertEquals(kept.reason, "kept-heuristic");
        final Result over = decide(bonusClamp, 19800, 19999, 19850);
        assertEquals(over.rollouts, 3, String.valueOf(over));
        assertSame(over.choice, line1, String.valueOf(over));
        assertEquals(over.reason, "override");
        final Map<String, Object> rec = recordAfter(48L, () -> decide(bonusClamp, 19800, 19900, 19850));
        assertEquals(new ArrayList<>(rec.keySet()), keysPlus("clamp_stops"));
    }

    /**
     * A stop's pick goes through the veto, as a full search's does (review finding DR-6): Terminate aimed at Doran, the
     * Siege Tower (its static ability makes it worth removing first), and its one target variant, aimed at Grizzly
     * Bears. The heuristics do not approve Terminate on this board, so the play comes from the playable fallback with
     * no target and is aimed at Doran by hand before each decision: the veto reads the aim the play has when the
     * decision starts (Candidate.aim), whoever set it. No bonus; the variant samples 19999 and Doran's line 19800, both
     * at the clamp: the clamp stops the decision after round 0 with 2 rollouts, the variant has the better mean and
     * passes the one-sample rule, and the veto keeps the aim at Doran. With the clamp off the full search ends the
     * same way.
     */
    @Test
    public void aStopsPickGoesThroughTheVeto() {
        setUpGame();
        put("Swamp", ai, ZoneType.Battlefield);
        put("Mountain", ai, ZoneType.Battlefield);
        put("Terminate", ai, ZoneType.Hand);
        final Card doran = put("Doran, the Siege Tower", opp, ZoneType.Battlefield);
        final Card bears = put("Grizzly Bears", opp, ZoneType.Battlefield);
        noDeadline();
        at(PhaseType.MAIN2, ai);
        setTurn(5);
        game.getAction().checkStateEffects(true);
        plays = playsToCompare(ai);
        assertEquals(plays.size(), 1, "Terminate alone: " + plays);
        assertTrue(ComputerUtilCard.removalEffectBonus(doran) > ComputerUtilCard.removalEffectBonus(bears),
                "precondition: Doran is the more dangerous target");
        final Config variant = clamp();
        variant.targetVariants = 1;
        final FlatMonteCarloPicker.SampleSource variantAhead = (line, round) -> line == 0 ? 19800L : 19999L;
        // a decision leaves the play aimed where its last rollout aimed it: aimed at Doran again before each one
        final Runnable aimAtDoran = () -> {
            plays.get(0).resetTargets();
            plays.get(0).getTargets().add(doran);
            assertSame(plays.get(0).getTargets().getFirstTargetedCard(), doran, "precondition: aimed at Doran");
        };
        aimAtDoran.run();
        assertEquals(asked(variant, variantAhead), List.of("0@0", "1@0"), "two lines, stopped after round 0");
        aimAtDoran.run();
        final Result stopped = decideBy(variant, variantAhead);
        assertEquals(stopped.rollouts, 2, String.valueOf(stopped));
        assertEquals(stopped.reason, "kept-heuristic", "the veto keeps the aim at Doran: " + stopped.target);
        assertSame(stopped.choice, plays.get(0));
        final Config full = cfg();
        full.targetVariants = 1;
        aimAtDoran.run();
        final Result fullSearch = decideBy(full, variantAhead);
        assertTrue(fullSearch.rollouts > 2, String.valueOf(fullSearch));
        assertEquals(fullSearch.reason, "kept-heuristic", "the full search: " + fullSearch.target);
    }

    /** Line 1 wins in round 0 and its confirm sample (round 7) is 1000; lines 0 and 2 sit at 19900 and 19850. */
    private static final FlatMonteCarloPicker.SampleSource LUCKY_AT_THE_CLAMP = (line, round) ->
            line == 0 ? 19900L : line == 2 ? 19850L : round == 0 ? W : 1000L;

    /**
     * The clamp reads each line's round-0 sample only, never a confirm sample (review finding DR-3, the ruled "r0"
     * reading): line 1's round-0 win is at the clamp and its failed confirm (1000) is not read, so the decision stops
     * after round 0 with 4 rollouts (three lines and one confirm), one clamp stop counted. The lucky line is not chosen
     * on its one sample: line 0 is kept. Without the clamp the search goes on.
     */
    @Test
    public void theClampReadsRoundZeroNotTheConfirm() {
        final SpellAbility line0 = decide(cfg(), 2000, 1000, 1000).choice;
        final SpellAbility line1 = decide(cfg(), 1000, 2000, 1000).choice;
        assertEquals(asked(clamp(), LUCKY_AT_THE_CLAMP), List.of("0@0", "1@0", "1@7", "2@0"));
        final Result r = decideBy(clamp(), LUCKY_AT_THE_CLAMP);
        assertEquals(r.rollouts, 4, String.valueOf(r));
        assertNotSame(r.choice, line1, String.valueOf(r));
        assertSame(r.choice, line0, String.valueOf(r));
        assertEquals(r.reason, "kept-heuristic");
        assertTrue(decideBy(cfg(), LUCKY_AT_THE_CLAMP).rollouts > 4, "off, the search goes on");
        final Map<String, Object> rec = recordAfter(49L, () -> decideBy(clamp(), LUCKY_AT_THE_CLAMP));
        assertEquals(new ArrayList<>(rec.keySet()), keysPlus("clamp_stops"));
        assertEquals(rec.get("clamp_stops"), 1L);
    }

    private static String[] plus(final String first, final String... rest) {
        final List<String> all = new ArrayList<>();
        all.add(first);
        all.addAll(List.of(rest));
        return all.toArray(new String[0]);
    }

    /**
     * D and Z on one seat (review finding DR-4), read from a profile of the tree profile PruneZD's lines: Z plus
     * SpeedD's four, at turn 16. Lines 1 and 2 at 1100, line 0 at 1000: line 2 is merged after round 0, line 1 leads
     * line 0 by exactly 100 (no lead stop), and Z drops line 0 after round 1 on its two equal differences: 3 + 2 = 5
     * rollouts, one merge and one prune at two counted. D alone makes 7 (line 0 waits for the floor of 3), Z alone 14
     * (lines 1 and 2 race on). At 1000, 1300, 1300 the lead stops the decision after round 0, before Z can act: 3.
     */
    @Test
    public void dAndZOnOneSeat() throws Exception {
        addProfile(PRUNE_ZD, plus("FLAT_MC_PRUNE_EQUAL_AT_TWO=true", SPEED_D_LINES));
        setTurn(16);
        profile(PRUNE_ZD);
        final Config zd = cfg();
        assertTrue(zd.pruneEqualAtTwo);
        assertTrue(zd.mergeEqualLines);
        assertTrue(zd.clampStop);
        assertEquals(zd.earlyStopLead, 100);
        assertEquals(zd.earlyStopFromTurn, 16);
        assertEquals(zd.pruneMinSamples, 3);
        final long[] twoEqual = { 1000, 1100, 1100 };
        final Result both = decide(zd, twoEqual);
        assertEquals(both.rollouts, 5, String.valueOf(both));
        final Config dAlone = cfg();
        dAlone.pruneEqualAtTwo = false;
        assertEquals(decide(dAlone, twoEqual).rollouts, 7);
        final Config zAlone = cfg();
        zAlone.mergeEqualLines = false;
        zAlone.clampStop = false;
        zAlone.earlyStopLead = 0;
        assertEquals(decide(zAlone, twoEqual).rollouts, 14);
        assertSame(both.choice, decide(dAlone, twoEqual).choice);
        final Map<String, Object> rec = recordAfter(56L, () -> decide(cfg(), twoEqual));
        assertEquals(new ArrayList<>(rec.keySet()), keysPlus("prunes_at_two", "merged_lines"));
        assertEquals(rec.get("prunes_at_two"), 1L);
        assertEquals(rec.get("merged_lines"), 1L);
        assertEquals(decide(cfg(), 1000, 1300, 1300).rollouts, 3);
        final Map<String, Object> lead = recordAfter(57L, () -> decide(cfg(), 1000, 1300, 1300));
        assertEquals(new ArrayList<>(lead.keySet()), keysPlus("merged_lines", "lead_stops"));
    }

    /**
     * D at the prune floor of 2, read from a profile of the tree profile Prune2D's lines (review finding DR-4): at turn
     * 16 the clamp stop (3) and the lead stop (3) end the decision after round 0 as at floor 3. On 1000, 1100, 1100 the
     * merge takes line 2 after round 0 and the floor of 2 drops line 0 after round 1: 3 + 2 = 5 rollouts, where at
     * floor 3 line 0 waits and the same values make 7 (dAndZOnOneSeat's dAlone). Lines never 25 apart race all six
     * rounds (18).
     */
    @Test
    public void dAtFloorTwo() throws Exception {
        addProfile(PRUNE_2D, plus("FLAT_MC_PRUNE_MIN_SAMPLES=2", SPEED_D_LINES));
        setTurn(16);
        profile(PRUNE_2D);
        final Config d2 = cfg();
        assertEquals(d2.pruneMinSamples, 2);
        assertTrue(d2.mergeEqualLines);
        assertFalse(d2.pruneEqualAtTwo);
        assertEquals(decide(d2, 1000, 1100, 1100).rollouts, 5);
        assertEquals(decide(d2, 19900, 19850, 19800).rollouts, 3);
        assertEquals(decide(d2, 1000, 1300, 1150).rollouts, 3);
        assertEquals(decide(d2, CLOSE).rollouts, 18);
    }
}
