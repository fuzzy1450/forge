package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.testng.annotations.Test;

import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.SimScope;

/**
 * Jace's Archivist (dead-card batch 5, row 19) under full Flat MC: the walk and the seat. The card keeps
 * AI:RemoveDeck:All, so without a readmit row the walk never approves its cast or its wheel (isFlatMcOnlyPlay), the
 * cast is offered to no discovery (PlayKind.CREATURE, narrow discovery) and the wheel, once the Archivist is in play,
 * is discovered for the rollouts on any board (isMeaningfulActivation's Discard kind, no sacrifice for ActivationGuard
 * to refuse). With the row the walk approves the cast in our own Main 2 and the wheel at the end step of the opponent
 * whose turn is right before ours, and AiController.isLegalDiscovery refuses the wheel by name everywhere else, so the
 * rollouts never wheel into a bigger hand. Every board is the seat's own Default profile with the AI deadline off,
 * libraries of 30 Islands each.
 */
public class JacesArchivistFlatMcTest extends FlatMcTestBase {
    private static final String CARD = "Jace's Archivist";

    /** The seat under test as the sim runner seats a default word (FlatMcReadmitTest's fullSeat), libraries of 30. */
    private void fullSeat() {
        setUpGame();
        profile("Default");
        brain().setFlatMonteCarloOverride(true);
        brain().setFlatMcSeat(FlatMcSeat.parse("default"));
        noDeadline();
        put("Island", 10, ai, ZoneType.Library); // DrawAi's slowtrip guard reads a library of 5 or more
        put("Island", 10, opp, ZoneType.Library);
        put("Island", 20, ai, ZoneType.Library);
        put("Island", 20, opp, ZoneType.Library);
    }

    /** The walk of AiController (chooseSpellAbilitiesToPlayFromList) over {@code plays}, as the main-phase search
     *  calls it with discovery on (FlatMcReadmitTest's walk): the approved plays, the discovered ones in extras. */
    @SuppressWarnings("unchecked")
    private List<SpellAbility> walk(final List<SpellAbility> plays, final List<SpellAbility> extras) {
        return (List<SpellAbility>) Reflect.call(brain(), "chooseSpellAbilitiesToPlayFromList", new ArrayList<>(plays),
                true, 4, extras);
    }

    private void settle(final PhaseType phase, final boolean ourTurn) {
        at(phase, ourTurn ? ai : opp);
        game.getAction().checkStateEffects(true);
        assertTrue(brain().flatMonteCarloActive(), "a full seat plays Flat MC");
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

    private static SpellAbility wheelOf(final Card c) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.Discard) {
                sa.setActivatingPlayer(c.getController());
                return sa;
            }
        }
        throw new AssertionError(c + " has no wheel");
    }

    /** Our Archivist in play, able to tap, one Island; our hand of {@code ours} Islands, the opponent's of
     *  {@code theirs}. */
    private Card wheelBoard(final int ours, final int theirs) {
        final Card archivist = put(CARD, ai, ZoneType.Battlefield);
        archivist.setSickness(false);
        put("Island", ai, ZoneType.Battlefield);
        put("Island", ours, ai, ZoneType.Hand);
        put("Island", theirs, opp, ZoneType.Hand);
        return archivist;
    }

    private static boolean holds(final List<SpellAbility> list, final Card host) {
        for (final SpellAbility sa : list) {
            if (sa.getHostCard() == host) {
                return true;
            }
        }
        return false;
    }

    /** Red before the fix: the walk kept the heuristics off the hinted cast (isFlatMcOnlyPlay), and a creature spell is
     *  no narrow discovery either, so it was in neither list. */
    @Test(timeOut = 120_000)
    public void walkApprovesTheCastInOurMainTwo() {
        fullSeat();
        final Card archivist = put(CARD, ai, ZoneType.Hand);
        put("Island", 3, ai, ZoneType.Battlefield);
        settle(PhaseType.MAIN2, true);
        final SpellAbility cast = castOf(archivist);

        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(cast), extras);
        assertTrue(holds(approved, archivist), "the walk approves the readmitted cast; approved " + approved
                + ", discovered " + extras);
        assertFalse(holds(extras, archivist), "an approved line is not a discovered one as well: " + extras);
    }

    /** Red before the fix: the wheel was a play for the rollouts alone, discovered, never approved. */
    @Test(timeOut = 120_000)
    public void walkApprovesTheWheelAtTheEndStepBeforeOurTurn() {
        fullSeat();
        final Card archivist = wheelBoard(1, 6);
        settle(PhaseType.END_OF_TURN, false);
        final SpellAbility wheel = wheelOf(archivist);

        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(wheel), extras);
        assertTrue(holds(approved, archivist), "the walk approves the readmitted wheel; approved " + approved
                + ", discovered " + extras);
        assertFalse(holds(extras, archivist), "an approved line is not a discovered one as well: " + extras);
    }

    /** The seat's decision in the window, the stack resolved. Green before the fix as well (log c1-r19-red-2): there the
     *  rollouts picked the discovered wheel on this board. After the fix the wheel is never discovered
     *  (isLegalDiscovery refuses it by name), so this pins that the approved line still reaches the seat and is played
     *  in its window: a refusal that also shut the window would fail here. */
    @Test(timeOut = 300_000)
    public void aFullSeatWheelsAtTheEndStepBeforeOurTurn() {
        fullSeat();
        final Card archivist = wheelBoard(1, 6);
        settle(PhaseType.END_OF_TURN, false);

        game.getPhaseHandler().onStackResolved();
        Scoped.under(new SimScope(11L), () -> {
            for (int i = 0; i < 60 && !game.isGameOver() && game.getPhaseHandler().is(PhaseType.END_OF_TURN, opp)
                    && (archivist.isUntapped() || !game.getStack().isEmpty()); i++) {
                game.getPhaseHandler().mainLoopStep();
            }
            return null;
        });
        assertTrue(archivist.isTapped(), "the seat wheels at the opponent's end step:\n" + gameStateToString(game));
        assertEquals(ai.getCardsIn(ZoneType.Hand).size(), 6, "we discard 1 and draw 6:\n" + gameStateToString(game));
    }

    /** Red before the fix (the wheel discovered for the rollouts) and red on the fix without the isLegalDiscovery
     *  refusal; green with it. Our own Main 1, our hand of 6 against the opponent's 1: a wheel here hands the
     *  opponent five cards. */
    @Test(timeOut = 120_000)
    public void theWheelIsNeitherApprovedNorDiscoveredOnOurOwnMainOne() {
        fullSeat();
        final Card archivist = wheelBoard(6, 1);
        settle(PhaseType.MAIN1, true);
        final SpellAbility wheel = wheelOf(archivist);

        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(wheel), extras);
        assertFalse(holds(approved, archivist), "the heuristics never approve it here: " + approved);
        assertFalse(holds(extras, archivist), "the rollouts are never offered it here: " + extras);
    }

    /** A guard, green before the fix and after: the cast in our own Main 1 is neither approved (outside the readmit's
     *  window) nor discovered (PlayKind.CREATURE, narrow discovery). It pins the cast window. */
    @Test(timeOut = 120_000)
    public void theSpellInMainOneIsNeitherApprovedNorDiscovered() {
        fullSeat();
        final Card archivist = put(CARD, ai, ZoneType.Hand);
        put("Island", 3, ai, ZoneType.Battlefield);
        settle(PhaseType.MAIN1, true);
        final SpellAbility cast = castOf(archivist);

        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(cast), extras);
        assertFalse(holds(approved, archivist), "approved in Main 1: " + approved);
        assertFalse(holds(extras, archivist), "discovered in Main 1: " + extras);
    }
}
