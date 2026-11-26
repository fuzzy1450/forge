package forge.ai.simulation;

import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.testng.annotations.Test;

import forge.ai.SpecialCardAi;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.SimScope;

/**
 * God-Eternal Bontu (dead-card batch 5, row 16) under full Flat MC, on FlatMcReadmitTest's idiom. The script's
 * AI:RemoveDeck:All made the cast a Flat MC-only play (AiController.isFlatMcOnlyPlay, asked in the walk after
 * canPlayAndPayFor), and discovery offers a creature spell only under broad discovery, which is off, so the walk never
 * approved it on any board. Its readmit row (SpecialCardAi.GodEternalBontu.readmit) opens in our own Main 2 with the
 * printed {3}{B}{B} within G2 and no mana held: the walk then judges it as it did with Flat MC off, and approves it. In
 * our own Main 1 the row stays shut.
 */
public class GodEternalBontuFlatMcTest extends FlatMcTestBase {
    private static final String CARD = "God-Eternal Bontu";

    /** The seat under test as the sim runner seats a default word: Flat MC switched on for it, and its full seat. */
    private void fullSeat() {
        setUpGame();
        profile("Default");
        brain().setFlatMonteCarloOverride(true);
        brain().setFlatMcSeat(FlatMcSeat.parse("default"));
        noDeadline();
        put("Swamp", 20, ai, ZoneType.Library);
        put("Island", 20, opp, ZoneType.Library);
    }

    /** Bontu in our hand, five Swamps on our battlefield. */
    private SpellAbility board() {
        final SpellAbility cast = castOf(put(CARD, ai, ZoneType.Hand));
        put("Swamp", 5, ai, ZoneType.Battlefield);
        return cast;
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

    private boolean rowReadmits(final SpellAbility sa) {
        return Scoped.under(new SimScope(1L), () -> SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
    }

    @SuppressWarnings("unchecked")
    private List<SpellAbility> walk(final List<SpellAbility> plays, final List<SpellAbility> extras) {
        return (List<SpellAbility>) Reflect.call(brain(), "chooseSpellAbilitiesToPlayFromList", new ArrayList<>(plays),
                true, 4, extras);
    }

    /**
     * Red before the fix: no readmit row, so isFlatMcOnlyPlay kept the cast out of the approvals. With the row, the walk
     * returns the Bontu cast among the approved plays.
     */
    @Test(timeOut = 120_000)
    public void aFullSeatsWalkApprovesBontuInMainTwo() {
        fullSeat();
        final SpellAbility cast = board();
        at(PhaseType.MAIN2, ai);
        game.getAction().checkStateEffects(true);
        assertTrue(brain().flatMonteCarloActive(), "a full seat plays Flat MC");

        // the walk first, so a red run shows the walk's own drop, then the row that explains it
        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(cast), extras);
        assertTrue(approved.contains(cast), "the walk approves the readmitted cast; approved " + approved
                + ", discovered " + extras);
        assertTrue(rowReadmits(cast), "our own Main 2, five Swamps, nothing held");
    }

    /** A guard: the same hand in our own Main 1: the row stays shut and nothing is approved. */
    @Test(timeOut = 120_000)
    public void aFullSeatsWalkKeepsBontuOutOfMainOne() {
        fullSeat();
        final SpellAbility cast = board();
        at(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        assertFalse(rowReadmits(cast), "our own Main 1: the row stays shut");

        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(cast), extras);
        assertFalse(approved.contains(cast), "not approved in Main 1: " + approved);
    }
}
