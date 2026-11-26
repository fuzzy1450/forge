package forge.ai;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import com.google.common.eventbus.Subscribe;

import forge.game.Game;
import forge.game.event.GameEventSpellAbilityCast;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * Upstream's FlickerLoopPlan (ff18189b7c1), Ghostly Flicker with Peregrine Drake and Archaeomancer (merge 2026-11-26,
 * ruling MR-13, audit-plans-1 F1): the loop is gone round only when the lands that come back pay for more than the
 * flicker, counted as the lands the AI has that make mana and not the untapper's printed number, and no Flicker is cast
 * once the AI has cast the plan's limit of spells this turn. A spell is not what RunawayLoop counts, so before the
 * ruling three Islands under a Drake went three in, three out, for ever: the turn never left the first main phase.
 */
public class FlickerLoopBoundTest extends AITest {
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
    private int runTurn() {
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
                    + game.getStack().size() + " pool " + ai.getManaPool().totalMana() + " spells "
                    + ai.getSpellsCastThisTurn();
            if (!now.equals(last)) {
                last = now;
                if (trace.length() < 20000) {
                    trace.append(steps).append(": ").append(last).append('\n');
                }
            }
        }
        trace.append("after ").append(steps).append(" steps\n");
        return steps;
    }

    @Test(timeOut = 600000)
    public void threeIslandsUnderAPeregrineDrakeDoNotFlickerForEver() {
        setUp("Fireball", "Ghostly Flicker");
        addCards("Island", 3, ai);
        addCardToZone("Peregrine Drake", ai, ZoneType.Battlefield);
        addCardToZone("Archaeomancer", ai, ZoneType.Battlefield);
        opp.setLife(8, null);
        runTurn();
        AssertJUnit.assertTrue("three lands that make mana pay three for a Flicker that costs three: nothing over a round, "
                + "so the turn goes on to its end step\n" + trace,
                game.isGameOver() || game.getPhaseHandler().is(PhaseType.END_OF_TURN)
                        || game.getPhaseHandler().getPlayerTurn() != ai);
        AssertJUnit.assertTrue("no more than the plan's limit of spells: " + ai.getSpellsCastThisTurn(),
                ai.getSpellsCastThisTurn() <= 80);
    }

    /** The Ghostly Flickers the AI put on the stack this turn. */
    public static final class FlickersCast {
        int count;

        @Subscribe
        public void onCast(final GameEventSpellAbilityCast e) {
            if (e.sa() != null && e.sa().getHostCard() != null && "Ghostly Flicker".equals(e.sa().getHostCard().getName())) {
                count++;
            }
        }
    }

    /**
     * MR-13's count bound reached (merge review, rulings lens F1, mutation M05): five Islands under the Drake net two a
     * round, so the net test lets the loop go, and Fireball's goal at a thousand life is some five hundred rounds away:
     * only the cap ends it. The plan casts no Flicker once the AI has cast its limit of 80 spells this turn, so the
     * turn goes on to its end step with exactly 80 Flickers cast; with the cap gone the loop runs to the step cap.
     */
    @Test(timeOut = 600000)
    public void fiveIslandsUnderAPeregrineDrakeStopAtTheSpellLimit() {
        setUp("Fireball", "Ghostly Flicker");
        addCards("Island", 5, ai);
        addCardToZone("Peregrine Drake", ai, ZoneType.Battlefield);
        addCardToZone("Archaeomancer", ai, ZoneType.Battlefield);
        opp.setLife(1000, null);
        final FlickersCast flickers = new FlickersCast();
        game.subscribeToEvents(flickers);
        runTurn();
        AssertJUnit.assertTrue("a thousand life is out of reach of 80 rounds: the cap ends the loop and the turn goes on "
                + "to its end step\n" + trace,
                game.isGameOver() || game.getPhaseHandler().is(PhaseType.END_OF_TURN)
                        || game.getPhaseHandler().getPlayerTurn() != ai);
        AssertJUnit.assertTrue("at most the plan's limit of 80 spells this turn: " + ai.getSpellsCastThisTurn() + "\n"
                + trace, ai.getSpellsCastThisTurn() <= 80);
        AssertJUnit.assertEquals("the loop went round to the cap: one Flicker a spell, 80 in all\n" + trace, 80,
                flickers.count);
    }
}
