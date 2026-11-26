package forge.ai;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.simulation.StackLoops;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Upstream's Naru Meha loop with Ghostly Flicker (StackLoops.naruCopy, ff18189b7c1; merge 2026-11-26, ruling MR-14,
 * audit-plans-2 F2): the copies that flicker Naru Meha stop after NARU_ROUNDS (60) a turn. Upstream kept the count in
 * an SVar on her card, which every round's flicker makes again from its script, so it never counted past one: with a
 * land that comes back tapped (no mana a round) the chain ran until the game was given up. The count is kept per game,
 * per turn and per player, in RunawayLoop's pattern.
 */
public class NaruRoundsTest extends AITest {
    private static final String NARU = "Naru Meha, Master Wizard";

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
                if (trace.length() < 20000) {
                    trace.append(steps).append(": ").append(last).append('\n');
                }
            }
        }
        trace.append("after ").append(steps).append(" steps\n");
    }

    /** The round count survives the flicker that remakes Naru Meha's card: the 61st copy ends the chain. */
    @Test(timeOut = 120000)
    public void theRoundCountSurvivesTheFlickerOfNaruMeha() {
        setUp("Walking Ballista");
        addCards("Island", 3, ai);
        Card naru = addCardToZone(NARU, ai, ZoneType.Battlefield);
        final SpellAbility copy = addCardToZone("Ghostly Flicker", ai, ZoneType.Hand).getFirstSpellAbility();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        for (int round = 0; round < 60; round++) {
            AssertJUnit.assertTrue("round " + round + ": the copy is aimed", StackLoops.naruCopy(ai, copy));
            AssertJUnit.assertTrue("round " + round + ": the copy flickers Naru Meha again",
                    copy.getTargets().getTargetCards().contains(naru));
            naru = game.getAction().exile(naru, null, null);
            naru = game.getAction().moveToPlay(naru, null, null);
            AssertJUnit.assertTrue(naru.isInZone(ZoneType.Battlefield));
        }
        AssertJUnit.assertTrue(StackLoops.naruCopy(ai, copy));
        AssertJUnit.assertFalse("past sixty rounds the copy flickers two lands and not Naru Meha: "
                + copy.getTargets().getTargetCards(), copy.getTargets().getTargetCards().contains(naru));
        AssertJUnit.assertEquals(2, copy.getTargets().getTargetCards().size());
    }

    /** The loop's land comes back tapped, so a round makes no mana: the chain still ends and so does the turn. */
    @Test(timeOut = 600000)
    public void aLandThatEntersTappedDoesNotLoopForEver() {
        setUp("Ghostly Flicker", NARU, "Walking Ballista");
        addCards("Dimir Guildgate", 1, ai);
        addCards("Island", 8, ai);
        opp.setLife(4, null);
        runTurn();
        AssertJUnit.assertTrue("the Guildgate comes back tapped: no mana a round, and the chain ends at its count\n"
                + trace, game.isGameOver() || game.getPhaseHandler().is(PhaseType.END_OF_TURN)
                        || game.getPhaseHandler().getPlayerTurn() != ai);
    }
}
