package forge.ai.simulation;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.AITest;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * Ruling MR-38 (merge review, selfkill F1): upstream's Yawgmoth loop (SacrificeLoopPlan.yawgmothAndUndying) draws a card
 * every round, so it offers no step once the AI's library is at VaultLoop.LIBRARY_FLOOR cards or fewer, the floor
 * ArtifactLoopPlan.top keeps. The board is the review's: Yawgmoth, Thran Physician, Young Wolf, Strangleroot Geist and a
 * Blood Artist against an opponent the drain cannot finish before the library runs out. A whole turn, in
 * FlatMonteCarloLoopRunnerTest's style; that class's own Yawgmoth row (a full library, the opponent at 10) is the guard
 * that the loop still runs.
 */
public class YawgmothLoopLibraryFloorTest extends AITest {
    private static final int LIBRARY = 10;

    private Game game;
    private Player ai;
    private Player opp;
    private final StringBuilder trace = new StringBuilder();
    /** The opponent's life when the first main phase ends: the loop's drain, before the AI's own attack. */
    private int oppLifeAfterMain1;

    private void runTurn() {
        trace.setLength(0);
        oppLifeAfterMain1 = -1;
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        String last = "";
        int steps = 0;
        for (; steps < 2000 && !game.isGameOver() && !game.getPhaseHandler().is(PhaseType.END_OF_TURN)
                && game.getPhaseHandler().getPlayerTurn() == ai; steps++) {
            game.getPhaseHandler().mainLoopStep();
            if (oppLifeAfterMain1 < 0 && !game.getPhaseHandler().is(PhaseType.MAIN1)) {
                oppLifeAfterMain1 = opp.getLife();
            }
            final String now = game.getPhaseHandler().getPhase() + " opp " + opp.getLife() + " ai " + ai.getLife()
                    + " library " + ai.getCardsIn(ZoneType.Library).size() + " stack " + game.getStack().size();
            if (!now.equals(last)) {
                last = now;
                trace.append(steps).append(": ").append(now).append('\n');
            }
        }
        trace.append("after ").append(steps).append(" steps\n");
    }

    @Test(timeOut = 120000)
    public void theYawgmothLoopStopsAtTheLibraryFloor() {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
        for (int i = 0; i < LIBRARY; i++) {
            addCardToZone("Forest", ai, ZoneType.Library);
        }
        for (int i = 0; i < 20; i++) {
            addCardToZone("Plains", opp, ZoneType.Library);
        }
        for (final String name : new String[] {"Yawgmoth, Thran Physician", "Young Wolf", "Strangleroot Geist", "Blood Artist"}) {
            final Card c = addCardToZone(name, ai, ZoneType.Battlefield);
            c.setSickness(false);
        }
        opp.setLife(40, null); // forty drains: more rounds than the library has cards
        runTurn();
        final String state = trace + gameStateToString(game);
        AssertJUnit.assertFalse("the AI did not deck itself\n" + state, ai.hasLost());
        AssertJUnit.assertTrue("the loop went round (the opponent was drained)\n" + state, opp.getLife() < 40);
        AssertJUnit.assertEquals("the loop stops with the floor's cards left in the library\n" + state,
                VaultLoop.LIBRARY_FLOOR, ai.getCardsIn(ZoneType.Library).size());
        AssertJUnit.assertEquals("a drain for every card drawn down to the floor, in the first main phase\n" + state,
                40 - (LIBRARY - VaultLoop.LIBRARY_FLOOR), oppLifeAfterMain1);
        AssertJUnit.assertEquals("both undying creatures are still in play\n" + state, 2,
                ai.getCardsIn(ZoneType.Battlefield).stream()
                        .filter(c -> c.getName().equals("Young Wolf") || c.getName().equals("Strangleroot Geist")).count());
    }
}
