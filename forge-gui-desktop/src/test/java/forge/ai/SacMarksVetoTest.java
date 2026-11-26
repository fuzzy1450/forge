package forge.ai;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.simulation.SacMarks;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Upstream's loop plans mark the creature a step's cost should sacrifice (SacMarks.mark: SacMe 6) and LoopRunner
 * gives the marks back when its own approval refuses the step (ff18189b7c1). The fork's final veto refuses a play
 * after LoopRunner has returned it (AiController.vetoDelayedLoss, the self-kill rule): there the marks are given back
 * too (merge 2026-11-26, ruling MR-19, audit-simulation-core F2, audit-plans-2 F7), so a refused step's mark does not
 * steer the next sacrifice choice. The refused play is DelayedLossVetoApiTest's: Pact of Negation in the opponent's
 * turn with three Islands, an upkeep the AI cannot pay.
 */
public class SacMarksVetoTest extends AITest {

    private static AiController brainOf(final Player p) {
        return ((PlayerControllerAi) p.getController()).getAi();
    }

    private SpellAbility fromHand(final Player ai, final String name) {
        final SpellAbility sa = addCardToZone(name, ai, ZoneType.Hand).getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        return sa;
    }

    @Test(timeOut = 120_000)
    public void aPlayTheVetoRefusesGivesTheMarksBack() {
        final Game game = initAndCreateGame();
        game.AI_TIMEOUT = Integer.MAX_VALUE;
        game.AI_CAN_USE_TIMEOUT = false;
        final Player ai = game.getPlayers().get(1);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, game.getPlayers().get(0));
        addCards("Island", 3, ai);
        final Card bears = addCardToZone("Grizzly Bears", ai, ZoneType.Battlefield);
        final Card elves = addCardToZone("Llanowar Elves", ai, ZoneType.Battlefield);
        elves.setSVar("SacMe", "2");
        SacMarks.mark(bears);
        SacMarks.mark(elves);
        AssertJUnit.assertEquals("6", bears.getSVar("SacMe"));

        AssertJUnit.assertNull("an uncovered Pact of Negation is vetoed: a pass",
                brainOf(ai).vetoDelayedLoss(fromHand(ai, "Pact of Negation")));
        AssertJUnit.assertFalse("the Bears had no SacMe of their own: the mark is gone", bears.hasSVar("SacMe"));
        AssertJUnit.assertEquals("the Elves' own SacMe is back", "2", elves.getSVar("SacMe"));
    }

    @Test(timeOut = 120_000)
    public void aPlayTheVetoLetsThroughKeepsTheMarks() {
        final Game game = initAndCreateGame();
        game.AI_TIMEOUT = Integer.MAX_VALUE;
        game.AI_CAN_USE_TIMEOUT = false;
        final Player ai = game.getPlayers().get(1);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, game.getPlayers().get(0));
        addCards("Island", 3, ai);
        final Card bears = addCardToZone("Grizzly Bears", ai, ZoneType.Battlefield);
        SacMarks.mark(bears);
        final SpellAbility bolt = fromHand(ai, "Lightning Bolt");
        AssertJUnit.assertSame("a play nothing flags is the play itself", bolt, brainOf(ai).vetoDelayedLoss(bolt));
        AssertJUnit.assertEquals("its cost may still need the mark", "6", bears.getSVar("SacMe"));
    }
}
