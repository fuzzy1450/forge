package forge.ai.simulation;

import static org.testng.Assert.assertEquals;

import java.util.List;

import org.testng.annotations.Test;

/**
 * The release's search settings as a seat reads them (MTG_DeckMaker speedup round, 2026-11-30): the pruning floor is 2,
 * the operator's decision after a paired strength test of 1,150 deals passed, and it is set in every shipped profile,
 * not in the code (AiProps keeps upstream's 3). Option D is not in this release. A seat on any shipped profile builds a
 * search configuration ({@link FlatMonteCarloPicker.Config#fromProfile}) with a floor of 2 and every other search
 * rule at upstream's value. The profile files themselves are checked by forge.ai.FlatMonteCarloProfilesTest.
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
            assertEquals(cfg.mergeEqualLines, false, profile + ": option D is not in this release");
            assertEquals(cfg.clampStop, false, profile + ": option D is not in this release");
            assertEquals(cfg.earlyStopLead, 0, profile + ": option D is not in this release");
            assertEquals(cfg.earlyStopFromTurn, 0, profile + ": option D is not in this release");
            assertEquals(cfg.pruneEqualAtTwo, false, profile + ": upstream's Z rule off");
        }
    }
}
