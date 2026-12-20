package forge.ai;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.WrappedAbility;
import forge.game.zone.ZoneType;

/**
 * The stop for an optional trigger loop LoopTracker cannot follow (PlayerControllerAi.confirmTrigger): one whose record
 * never compares a round, because every round resets the stack's count of it (a player who can lose loses life in each)
 * or comes from a new object with a new loop key. Asked here as such a loop is, again and again with nothing the stack
 * has counted: the AI accepts LoopTracker.MAX_PROGRESS_ROUNDS times in a turn, by upstream's count of the card's
 * accepted triggers (RunawayLoop.noteTrigger), then declines, and the next turn's count starts again. Upstream's own
 * limit of forty is not the fork's: RunawayLoopTest's two tests that are not run say why.
 */
public class OptionalTriggerBackstopTest extends AITest {

    private static SpellAbility optional(final Trigger trigger, final Player ai) {
        final SpellAbility sa = trigger.ensureAbility();
        sa.setActivatingPlayer(ai);
        sa.setOptionalTrigger(true); // what the trigger handler does for an OptionalDecider
        return sa;
    }

    @Test(timeOut = 120_000)
    public void aLoopTheTrackerCannotFollowStopsAtTheBudgetAndStartsAgainNextTurn() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai, 1);
        final Card scalelord = addCardToZone("Enduring Scalelord", ai, ZoneType.Battlefield);
        final Trigger trigger = scalelord.getTriggers().get(0);
        final SpellAbility sa = optional(trigger, ai);
        final PlayerControllerAi controller = (PlayerControllerAi) ai.getController();
        AssertJUnit.assertTrue("the budget is past upstream's forty", LoopTracker.MAX_PROGRESS_ROUNDS > RunawayLoop.LIMIT);
        for (int i = 0; i < LoopTracker.MAX_PROGRESS_ROUNDS; i++) {
            AssertJUnit.assertTrue("accept " + (i + 1), controller.confirmTrigger(new WrappedAbility(trigger, sa, ai)));
        }
        AssertJUnit.assertFalse("the budget is spent", controller.confirmTrigger(new WrappedAbility(trigger, sa, ai)));
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai, 2); // the next turn
        AssertJUnit.assertTrue("a new turn, a new count", controller.confirmTrigger(new WrappedAbility(trigger, sa, ai)));
    }

    /** Two copies of the card count together, as upstream counts them: the budget is the card's, not each copy's. */
    @Test(timeOut = 120_000)
    public void twoCopiesOfTheCardShareTheBudget() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai, 1);
        final Trigger[] triggers = new Trigger[2];
        final SpellAbility[] abilities = new SpellAbility[2];
        for (int i = 0; i < 2; i++) {
            triggers[i] = addCardToZone("Enduring Scalelord", ai, ZoneType.Battlefield).getTriggers().get(0);
            abilities[i] = optional(triggers[i], ai);
        }
        final PlayerControllerAi controller = (PlayerControllerAi) ai.getController();
        int yes = 0;
        for (int i = 0; i < LoopTracker.MAX_PROGRESS_ROUNDS + 10; i++) {
            final int who = i % 2; // each one's counter is the other one's trigger
            if (controller.confirmTrigger(new WrappedAbility(triggers[who], abilities[who], ai))) {
                yes++;
            }
        }
        AssertJUnit.assertEquals("the two together stop at the budget", LoopTracker.MAX_PROGRESS_ROUNDS, yes);
        AssertJUnit.assertFalse("the first copy is declined", controller.confirmTrigger(new WrappedAbility(triggers[0], abilities[0], ai)));
        AssertJUnit.assertFalse("and so is the second", controller.confirmTrigger(new WrappedAbility(triggers[1], abilities[1], ai)));
    }
}
