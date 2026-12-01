package forge.ai.simulation;

import java.util.ArrayList;
import java.util.List;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.ComputerUtilCost;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * The refused-play loop fix (MTG_DeckMaker's speedup round of 2026-11-29, D1): ParadoxOutcome.sureCast is Paradoxical
 * Outcome's sure cast and no other card's. Before it, any hand spell returning a permanent "you control" to the hand
 * matched (Peerless Recycling, whose targets are in the graveyard, Rescue, whose one target is on the battlefield),
 * was cast with every returnable permanent as its target, was refused on the way to the stack, and was offered again
 * at every priority until PhaseHandler's 999 plays ran out and the AI passed its main phase. The board is
 * FlatMonteCarloVintageScenarioTest's Paradoxical Outcome board: five cheap artifacts, a library of 20.
 */
public class ParadoxOutcomeGateTest extends AITest {

    private Game game;
    private Player ai;

    private void setUp() {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        for (int i = 0; i < 20; i++) {
            addCardToZone("Island", ai, ZoneType.Library);
        }
        addCards("Mountain", 3, ai);
        addCards("Island", 2, ai);
        addCards("Forest", 2, ai);
        for (final String name : new String[] { "Sol Ring", "Mox Pearl", "Mox Jet", "Mox Ruby", "Mox Emerald" }) {
            addCard(name, ai);
        }
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
    }

    private static List<SpellAbility> abilitiesOf(final Card... cards) {
        final List<SpellAbility> list = new ArrayList<>();
        for (final Card c : cards) {
            list.addAll(c.getSpellAbilities());
        }
        return list;
    }

    private Card inHand(final String name) {
        return addCardToZone(name, ai, ZoneType.Hand);
    }

    /**
     * What sureCast before the gate (fork commit af7df3488ea) tested of a candidate, on this board: the spell's shape,
     * then canPlay and canPayCost with every returnable permanent as its target. True means the unfixed code returned
     * it, so a null from the fixed code is the gate's doing and not the board's. The targets are cleared again.
     */
    private boolean oldCodeReturned(final Card host) {
        final SpellAbility sa = host.getFirstSpellAbility();
        if (!sa.isSpell() || !host.isInZone(ZoneType.Hand) || sa.getApi() != ApiType.ChangeZone
                || !"Hand".equals(sa.getParamOrDefault("Destination", "")) || !sa.usesTargeting()
                || !sa.getParamOrDefault("ValidTgts", "").contains("YouCtrl")) {
            return false;
        }
        final List<Card> returned = ParadoxOutcome.targets(ai);
        if (returned.size() < ParadoxOutcome.MIN_TARGETS
                || ai.getCardsIn(ZoneType.Library).size() < returned.size() + ParadoxOutcome.LIBRARY_MARGIN) {
            return false;
        }
        sa.setActivatingPlayer(ai);
        sa.resetTargets();
        for (final Card c : returned) {
            sa.getTargets().add(c);
        }
        try {
            return sa.canPlay() && ComputerUtilCost.canPayCost(sa, ai, false);
        } finally {
            sa.resetTargets();
        }
    }

    @Test
    public void aGraveyardReturnSpellGetsNoSureCast() {
        setUp();
        final Card recycling = inHand("Peerless Recycling");
        AssertJUnit.assertTrue("precondition: the unfixed sureCast returned Peerless Recycling on this board: "
                + gameStateToString(game), oldCodeReturned(recycling));
        AssertJUnit.assertNull("Peerless Recycling is not Paradoxical Outcome\n" + gameStateToString(game),
                ParadoxOutcome.sureCast(ai, abilitiesOf(recycling)));
        AssertJUnit.assertTrue("no target is left on the spell it passed over",
                recycling.getFirstSpellAbility().getTargets().isEmpty());
    }

    @Test
    public void aBattlefieldReturnSpellOfAnotherNameGetsNoSureCast() {
        setUp();
        final Card rescue = inHand("Rescue");
        AssertJUnit.assertTrue("precondition: the unfixed sureCast returned Rescue on this board: "
                + gameStateToString(game), oldCodeReturned(rescue));
        AssertJUnit.assertNull("Rescue returns one permanent: it is not the sure cast",
                ParadoxOutcome.sureCast(ai, abilitiesOf(rescue)));
    }

    /**
     * A spell of the same shape and another name, with room for every returned permanent (review finding MD-2 of the
     * release candidate): Peerless Recycling and Rescue are refused by their target limit as well, so the name alone
     * is pinned here. Scapegoat returns any number of target creatures you control; on a board whose returnable
     * permanents are six Ornithopters its limit is six, it can be cast (a Plains and an Ornithopter to sacrifice), and
     * only the name keeps it from being the sure cast.
     */
    @Test
    public void aSpellOfAnotherNameWithRoomForEveryTargetGetsNoSureCast() {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        for (int i = 0; i < 20; i++) {
            addCardToZone("Island", ai, ZoneType.Library);
        }
        addCards("Plains", 2, ai);
        addCards("Ornithopter", 6, ai);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        final Card scapegoat = inHand("Scapegoat");
        AssertJUnit.assertTrue("precondition: the unfixed sureCast returned Scapegoat on this board: "
                + gameStateToString(game), oldCodeReturned(scapegoat));
        final SpellAbility sa = scapegoat.getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        final List<Card> returned = ParadoxOutcome.targets(ai);
        AssertJUnit.assertEquals("six Ornithopters are returned", 6, returned.size());
        AssertJUnit.assertTrue("precondition: Scapegoat has room for every target (" + sa.getMaxTargets() + ")",
                returned.size() <= sa.getMaxTargets());
        AssertJUnit.assertNull("Scapegoat is not Paradoxical Outcome\n" + gameStateToString(game),
                ParadoxOutcome.sureCast(ai, abilitiesOf(scapegoat)));
        AssertJUnit.assertTrue("no target is left on the spell it passed over", sa.getTargets().isEmpty());
    }

    @Test
    public void theGateNamesTheCardItRefuses() {
        setUp();
        final Card recycling = inHand("Peerless Recycling");
        final SpellAbility sa = recycling.getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        AssertJUnit.assertEquals(RefusedPlayCensus.Sure.NAME, ParadoxOutcome.refusal(ai, recycling, sa));
        AssertJUnit.assertEquals("Paradoxical Outcome", ParadoxOutcome.CARD);
    }

    @Test
    public void theCardItselfStillGetsItsSureCast() {
        setUp();
        final Card outcome = inHand(ParadoxOutcome.CARD);
        final SpellAbility sa = ParadoxOutcome.sureCast(ai, abilitiesOf(outcome));
        AssertJUnit.assertNotNull("five artifacts are five cards for one spell\n" + gameStateToString(game), sa);
        AssertJUnit.assertSame(outcome, sa.getHostCard());
        AssertJUnit.assertEquals("every artifact is a target", 5, sa.getTargets().getTargetCards().size());
    }

    @Test
    public void anotherReturnSpellBeforeTheCardDoesNotHideIt() {
        setUp();
        final Card rescue = inHand("Rescue");
        final Card outcome = inHand(ParadoxOutcome.CARD);
        final SpellAbility sa = ParadoxOutcome.sureCast(ai, abilitiesOf(rescue, outcome));
        AssertJUnit.assertNotNull(gameStateToString(game), sa);
        AssertJUnit.assertSame("the scan goes on past the refused spell", outcome, sa.getHostCard());
        AssertJUnit.assertTrue(rescue.getFirstSpellAbility().getTargets().isEmpty());
    }

    @Test
    public void aCastThatFailedThisTurnIsNotOfferedAgain() {
        setUp();
        final Card outcome = inHand(ParadoxOutcome.CARD);
        final SpellAbility first = ParadoxOutcome.sureCast(ai, abilitiesOf(outcome));
        AssertJUnit.assertNotNull(gameStateToString(game), first);
        final AiController brains = ((PlayerControllerAi) ai.getController()).getAi();
        brains.noteFailedCast(AiController.castKey(first)); // what PlayerControllerAi.playWithRollback notes
        AssertJUnit.assertTrue(brains.hasFailedToCast(first));
        AssertJUnit.assertNull("a cast the stack refused this turn is not the sure cast again",
                ParadoxOutcome.sureCast(ai, abilitiesOf(outcome)));
        AssertJUnit.assertTrue("no target is left on the refused cast", first.getTargets().isEmpty());
        // the memory is the turn's (review finding MD-3 of the release candidate): offered again at the next turn
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai, game.getPhaseHandler().getTurn() + 2);
        AssertJUnit.assertNotNull("a cast that failed on an earlier turn is not the sure cast at the next\n"
                + gameStateToString(game), ParadoxOutcome.sureCast(ai, abilitiesOf(outcome)));
        AssertJUnit.assertFalse("a cast that failed on an earlier turn is still remembered",
                brains.hasFailedToCast(first));
    }

    @Test
    public void theCensusIsOffInTests() {
        AssertJUnit.assertFalse("-D" + RefusedPlayCensus.PROPERTY + " is not set under Maven", RefusedPlayCensus.ON);
    }
}
