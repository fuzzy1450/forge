package forge.ai.simulation;

import static org.testng.Assert.assertEquals;

import java.util.List;

import org.testng.annotations.Test;

/**
 * The release's search settings as a seat reads them (MTG_DeckMaker speedup round): the pruning floor is 2, the
 * operator's decision of 2026-11-30 after a paired strength test of 1,150 deals passed, and option D is on (the merge
 * of equal first samples, the clamp stop, and the lead stop of 100 from turn 16), the operator's decision of 2026-12-01
 * that it goes in if its paired strength test passes, which it did at 2,300 deals. They are set in every shipped
 * profile, not in the code (AiProps keeps upstream's 3, false, false, 0 and 0). A seat on any shipped profile builds a
 * search configuration ({@link FlatMonteCarloPicker.Config#fromProfile}) with those values and every other search rule
 * at upstream's value. The profile files themselves are checked by forge.ai.FlatMonteCarloProfilesTest.
 */
public class FlatMcReleaseSearchSettingsTest extends FlatMcTestBase {
    private static final List<String> SHIPPED = List.of("Default", "Hard", "Hardest", "Cautious", "Experimental",
            "Reckless");

    @Test
    public void everyShippedProfileSearchesWithTheReleasesSettings() {
        setUpGame();
        for (final String profile : SHIPPED) {
            profile(profile);
            final FlatMonteCarloPicker.Config cfg = FlatMonteCarloPicker.Config.fromProfile(brain(), ai);
            assertEquals(cfg.pruneMinSamples, 2, profile + ": the release's pruning floor");
            assertEquals(cfg.winConfirmSamples, 3, profile + ": upstream's win confirm count");
            assertEquals(cfg.winStopAnyRound, false, profile + ": upstream's win stop in round 0 only");
            assertEquals(cfg.mergeEqualLines, true, profile + ": option D's merge of equal first samples");
            assertEquals(cfg.clampStop, true, profile + ": option D's clamp stop");
            assertEquals(cfg.earlyStopLead, 100, profile + ": option D's lead stop");
            assertEquals(cfg.earlyStopFromTurn, 16, profile + ": option D's lead stop's first turn");
            assertEquals(cfg.pruneEqualAtTwo, false, profile + ": upstream's Z rule off");
        }
    }
}
