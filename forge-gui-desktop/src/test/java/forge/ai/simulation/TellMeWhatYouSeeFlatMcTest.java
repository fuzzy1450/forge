package forge.ai.simulation;

import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.testng.annotations.Test;

import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Tell Me What You See (dead-card batch 5, row 4) under full Flat MC. A full seat's walk (AiController
 * chooseSpellAbilitiesToPlayFromList) asked canPlaySa, which vetoed the cast (BadEtbEffects: the enters dry run
 * refused the GenericChoice with no AILogic), and discovery refused it too (isLegalDiscovery's targeted-ETB test). With
 * the script's AILogic$ Always the walk approves the cast in our own Main 2. Approval is what the fix owes: the picker
 * still weighs an approved cast against passing by rollouts, so the game loop's choice is not asserted here.
 */
public class TellMeWhatYouSeeFlatMcTest extends FlatMcTestBase {
    private static final String CARD = "Tell Me What You See";

    /** The seat under test as the sim runner seats a default word (FlatMcReadmitTest.fullSeat's set-up). */
    private void fullSeat() {
        setUpGame();
        profile("Default");
        brain().setFlatMonteCarloOverride(true);
        brain().setFlatMcSeat(FlatMcSeat.parse("default"));
        noDeadline();
        put("Island", 10, ai, ZoneType.Library);
        put("Island", 10, opp, ZoneType.Library);
    }

    private static SpellAbility castOf(final Card c) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isSpell()) {
                sa.setActivatingPlayer(c.getController());
                return sa;
            }
        }
        throw new AssertionError(c + " has no spell");
    }

    @SuppressWarnings("unchecked")
    private List<SpellAbility> walk(final List<SpellAbility> plays, final List<SpellAbility> extras) {
        return (List<SpellAbility>) Reflect.call(brain(), "chooseSpellAbilitiesToPlayFromList", new ArrayList<>(plays),
                true, 4, extras);
    }

    @Test(timeOut = 300_000)
    public void aFullSeatsWalkApprovesTheCastInMainTwo() {
        // red before the fix: canPlaySa answered BadEtbEffects and discovery refused the targeted enters trigger
        fullSeat();
        put("Swamp", 2, ai, ZoneType.Battlefield);
        final SpellAbility cast = castOf(put(CARD, ai, ZoneType.Hand));
        at(PhaseType.MAIN2, ai);
        game.getAction().checkStateEffects(true);
        assertTrue(brain().flatMonteCarloActive(), "a full seat plays Flat MC");

        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(cast), extras);
        assertTrue(approved.contains(cast), "the walk approves the cast; approved " + approved
                + ", discovered " + extras);
        assertFalse(extras.contains(cast), "an approved line is not a discovered one as well: " + extras);
    }
}
