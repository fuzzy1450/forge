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
 * Time Stop (dead-card batch 5, row 53) under full Flat MC, on FlatMcReadmitTest's idiom. The script's
 * AI:RemoveDeck:All made the cast a Flat MC-only play (AiController.isFlatMcOnlyPlay, asked in the walk after
 * canPlayAndPayFor), and discovery refused its OTHER kind, so the walk never approved it on any board. Its readmit row
 * (SpecialCardAi.TimeStop.readmit) opens on an opponent's turn with nothing of ours on the stack and either a stack or
 * the opponent's declare-blockers step: the walk then judges it as it did with Flat MC off, and with the EndTurnAi route
 * approves it against the opponent's Wrath of God on our board. On our own turn the row stays shut.
 */
public class TimeStopFlatMcTest extends FlatMcTestBase {
    private static final String CARD = "Time Stop";

    /** The seat under test as the sim runner seats a default word: Flat MC switched on for it, and its full seat. */
    private void fullSeat() {
        setUpGame();
        profile("Default");
        brain().setFlatMonteCarloOverride(true);
        brain().setFlatMcSeat(FlatMcSeat.parse("default"));
        noDeadline();
        put("Island", 10, ai, ZoneType.Library);
        put("Island", 10, opp, ZoneType.Library);
    }

    /** Time Stop in our hand, six Islands, Serra Angel and Grizzly Bears on our battlefield. */
    private SpellAbility board() {
        final SpellAbility cast = castOf(put(CARD, ai, ZoneType.Hand));
        put("Island", 6, ai, ZoneType.Battlefield);
        put("Serra Angel", ai, ZoneType.Battlefield);
        put("Grizzly Bears", ai, ZoneType.Battlefield);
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

    /** The opponent's Wrath of God waits on the stack (unpaid: only the stack matters here). */
    private void theirWrath() {
        final Card wrath = put("Wrath of God", opp, ZoneType.Hand);
        final SpellAbility sa = castOf(wrath);
        sa.setActivatingPlayer(opp);
        final Card onStack = game.getAction().moveToStack(wrath, sa);
        sa.setHostCard(onStack);
        game.getStack().add(sa);
    }

    /**
     * Red before the fix: no readmit row, so isFlatMcOnlyPlay kept the cast out of the approvals, and EndTurnAi refused
     * it. With the row and the route, the walk returns the Time Stop cast among the approved plays.
     */
    @Test(timeOut = 120_000)
    public void aFullSeatsWalkApprovesTimeStopAgainstTheirWrath() {
        fullSeat();
        final SpellAbility cast = board();
        at(PhaseType.MAIN1, opp);
        game.getAction().checkStateEffects(true);
        theirWrath();
        assertTrue(brain().flatMonteCarloActive(), "a full seat plays Flat MC");
        assertTrue(rowReadmits(cast), "the opponent's turn, their Wrath on the stack, nothing of ours on it");

        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(cast), extras);
        assertTrue(approved.contains(cast), "the walk approves the readmitted cast; approved " + approved
                + ", discovered " + extras);
    }

    /** A guard: the same hand in our own Main 1 with an empty stack: the row stays shut and nothing is approved. */
    @Test(timeOut = 120_000)
    public void aFullSeatsWalkKeepsTimeStopOffOurOwnTurn() {
        fullSeat();
        final SpellAbility cast = board();
        at(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        assertFalse(rowReadmits(cast), "our own turn: the row stays shut");

        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(cast), extras);
        assertFalse(approved.contains(cast), "not approved on our own turn: " + approved);
    }
}
