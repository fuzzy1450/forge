package forge.ai;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.game.Game;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * Upstream's two copy chains in StackLoops (ff18189b7c1; merge 2026-11-26, ruling MR-15, audit-plans-2 F3 and
 * audit-ai-top F3): Witherbloom Apprentice with Chain of Smog aimed at the AI itself, and Dualcaster Mage with
 * Twinflame. Each stopped only when the board said the opponent was dead or the tokens were enough, so a static of the
 * opponent's that froze the board kept the chain going until the game was given up. Each chain now has a count per
 * game, per turn and per player (60 Chains, 40 Twinflames), and the Chain also needs an opponent who can lose life.
 * The audit's Twinflame board, Elesh Norn, Grand Cenobite, is no chain at all (the Mage is a 2/2 and dies too): the
 * board here is Virulent Plague, which kills the tokens alone.
 */
public class CopyChainBoundTest extends AITest {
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
            final String now = game.getPhaseHandler().getPhase() + " opp " + opp.getLife() + " ai " + ai.getLife()
                    + " stack " + game.getStack().size() + " creatures " + ai.getCreaturesInPlay().size();
            if (!now.equals(last)) {
                last = now;
                if (trace.length() < 20000) {
                    trace.append(steps).append(": ").append(last).append('\n');
                }
            }
        }
        trace.append("after ").append(steps).append(" steps\n");
    }

    private boolean turnEnded() {
        return game.isGameOver() || game.getPhaseHandler().is(PhaseType.END_OF_TURN)
                || game.getPhaseHandler().getPlayerTurn() != ai;
    }

    @Test(timeOut = 600000)
    public void theChainOfSmogStopsAgainstAPlatinumEmperion() {
        setUp("Chain of Smog");
        addCards("Swamp", 2, ai);
        addCardToZone("Witherbloom Apprentice", ai, ZoneType.Battlefield).setSickness(false);
        addCardToZone("Platinum Emperion", opp, ZoneType.Battlefield);
        opp.setLife(6, null);
        runTurn();
        AssertJUnit.assertTrue("the opponent's life cannot change, so the Chain drains nothing and is not copied for "
                + "ever\n" + trace, turnEnded());
    }

    @Test(timeOut = 600000)
    public void theChainOfSmogStopsAtSixtyCopiesATurn() {
        setUp("Chain of Smog");
        addCards("Swamp", 2, ai);
        addCardToZone("Witherbloom Apprentice", ai, ZoneType.Battlefield).setSickness(false);
        opp.setLife(1000, null);
        runTurn();
        AssertJUnit.assertTrue("a thousand life is more than the copies a turn: the chain stops at its count\n" + trace,
                turnEnded());
        AssertJUnit.assertTrue("the cast and sixty copies drained, and the Apprentice's attack hit for two, not a "
                + "thousand: " + opp.getLife(), opp.getLife() >= 1000 - 1 - 60 - 2);
    }

    @Test(timeOut = 600000)
    public void theTwinflameChainStopsAgainstAVirulentPlague() {
        setUp("Twinflame", "Dualcaster Mage");
        addCards("Mountain", 5, ai);
        addCardToZone("Virulent Plague", opp, ZoneType.Battlefield);
        opp.setLife(10, null);
        runTurn();
        AssertJUnit.assertTrue("every token the chain makes dies as it enters, the Mage does not: the board never says "
                + "enough\n" + trace, turnEnded());
    }
}
