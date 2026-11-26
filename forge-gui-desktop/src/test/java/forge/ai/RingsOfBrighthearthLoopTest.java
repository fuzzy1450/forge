package forge.ai;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * Rings of Brighthearth's {2} copy of the AI's own untap (merge 2026-11-26, ruling MR-10): the fork's hook
 * (SpecialCardAi.RingsOfBrighthearth, dead-card batch 4 row 73) decides first and never copies an Untap; when it
 * refuses, upstream's StackLoops.copyIsTheLoop is asked for the triggering ability and may approve the copy that is
 * Basalt Monolith's loop (tap for three, untap for three, the copy untaps it, tap again with the untap on the stack:
 * one mana over a round).
 *
 * <p>Upstream's own FlatMonteCarloLoopRunnerTest.aWholeTurnWithBasaltMonolithAndRingsOfBrighthearthPaysForAFireball
 * passes without the loop: its six lands and one Monolith tap make the nine mana of an X of eight. Here three
 * Mountains and one tap make six, so the Fireball is lethal only if the loop goes round.
 */
public class RingsOfBrighthearthLoopTest extends AITest {
    private Game game;
    private Player ai;
    private Player opp;

    /** The phase, the opponent's life and the stack whenever one of them changed. */
    private final StringBuilder trace = new StringBuilder();

    private void setUp(final String... hand) {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
        for (int i = 0; i < 20; i++) {
            addCardToZone("Forest", ai, ZoneType.Library);
            addCardToZone("Plains", opp, ZoneType.Library);
        }
        for (final String name : hand) {
            addCardToZone(name, ai, ZoneType.Hand);
        }
    }

    /** The AI's turn from its first main phase to its end step, as FlatMonteCarloLoopRunnerTest plays one. */
    private void runTurn() {
        trace.setLength(0);
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        String last = "";
        int steps = 0;
        for (; steps < 2000 && !game.isGameOver() && !game.getPhaseHandler().is(PhaseType.END_OF_TURN)
                && game.getPhaseHandler().getPlayerTurn() == ai; steps++) {
            game.getPhaseHandler().mainLoopStep();
            final String now = game.getPhaseHandler().getPhase() + " opp " + opp.getLife() + " stack "
                    + game.getStack().size() + " pool " + ai.getManaPool().totalMana();
            if (!now.equals(last)) {
                last = now;
                trace.append(steps).append(": ").append(last).append('\n');
            }
        }
        trace.append("after ").append(steps).append(" steps\n");
    }

    @Test(timeOut = 120000)
    public void theRingsCopyTheMonolithsUntapWhenTheLoopPaysForTheFireball() {
        setUp("Fireball");
        addCards("Mountain", 3, ai);
        final Card monolith = addCardToZone("Basalt Monolith", ai, ZoneType.Battlefield);
        monolith.setSickness(false);
        addCardToZone("Rings of Brighthearth", ai, ZoneType.Battlefield).setSickness(false);
        opp.setLife(8, null);
        runTurn();
        AssertJUnit.assertTrue("three Mountains and one tap are six mana; the copied untap makes one more a round, "
                + "up to the nine of a lethal Fireball\n" + trace + gameStateToString(game),
                game.isGameOver() || opp.getLife() <= 0);
    }
}
