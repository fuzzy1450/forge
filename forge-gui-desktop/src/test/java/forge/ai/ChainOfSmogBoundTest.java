package forge.ai;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import com.google.common.eventbus.Subscribe;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.event.GameEventSpellAbilityCast;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * The stock Chain of Smog copy between two AI seats (merge 2026-11-26, ruling MR-33). The copy is Optional$ True and
 * CopySpellAbilityAi.confirmAction took every one, and the stock retarget aims the copy at an opponent, so two AIs with
 * empty hands copied a spell that discards nothing at each other with no end. MR-15's per-game, per-turn, per-player
 * count of the Chain's copies (cap 60) bound only Witherbloom Apprentice's line; it now binds every Chain the AI copies.
 * CopyChainBoundTest holds the Witherbloom rows. The AI holds a lone Chain as a finisher (it is not cast with nothing
 * to win), so the test casts it at the opponent and the two AIs decide every copy.
 */
public class ChainOfSmogBoundTest extends AITest {
    private Game game;
    private Player ai;
    private Player opp;
    private Card chainCard;

    /** The phase, both hands and the stack whenever one of them changed. */
    private final StringBuilder trace = new StringBuilder();

    /**
     * The Chains of Smog each player put on the stack this turn, the cast and every copy (MagicStack.add fires the
     * event for a copy too): the copies a player made are its count less its casts.
     */
    public static final class ChainsOnTheStack {
        private final Player ai;
        int byAi;
        int byOpp;

        ChainsOnTheStack(final Player ai) {
            this.ai = ai;
        }

        @Subscribe
        public void onCast(final GameEventSpellAbilityCast e) {
            if (e.sa() == null || e.sa().getHostCard() == null || e.si() == null || e.si().getActivatingPlayer() == null
                    || !"Chain of Smog".equals(e.sa().getHostCard().getName())) {
                return;
            }
            if (e.si().getActivatingPlayer().getId() == ai.getId()) {
                byAi++;
            } else {
                byOpp++;
            }
        }
    }

    private ChainsOnTheStack chains;

    private void setUp() {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
        for (int i = 0; i < 20; i++) {
            addCardToZone("Forest", ai, ZoneType.Library);
            addCardToZone("Plains", opp, ZoneType.Library);
        }
        chainCard = addCardToZone("Chain of Smog", ai, ZoneType.Hand);
        addCards("Swamp", 2, ai);
    }

    /**
     * The AI's turn from its first main phase to its end step, as CopyChainBoundTest plays one, with the AI's Chain of
     * Smog cast at the opponent first (its two Swamps pay for it): the copies are the two AIs' own decisions.
     */
    private void runTurn() {
        runTurn(true);
    }

    /** {@link #runTurn()}, the Chain cast by the test only when {@code castIt}; else the AI casts it itself or not. */
    private void runTurn(final boolean castIt) {
        trace.setLength(0);
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        chains = new ChainsOnTheStack(ai);
        game.subscribeToEvents(chains);
        if (castIt) {
            final SpellAbility chain = chainCard.getFirstSpellAbility();
            chain.setActivatingPlayer(ai);
            chain.resetTargets();
            chain.getTargets().add(opp);
            AssertJUnit.assertTrue("the Chain is cast at the opponent", ComputerUtil.playStack(chain, ai, game));
        }
        String last = "";
        int steps = 0;
        for (; steps < 2000 && !game.isGameOver() && !game.getPhaseHandler().is(PhaseType.END_OF_TURN)
                && game.getPhaseHandler().getPlayerTurn() == ai; steps++) {
            game.getPhaseHandler().mainLoopStep();
            final String now = game.getPhaseHandler().getPhase() + " ai hand " + ai.getCardsIn(ZoneType.Hand).size()
                    + " opp hand " + opp.getCardsIn(ZoneType.Hand).size() + " stack " + game.getStack().size();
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

    private int inGraveyard(final Player p, final String name) {
        int n = 0;
        for (final Card c : p.getCardsIn(ZoneType.Graveyard)) {
            if (name.equals(c.getName())) {
                n++;
            }
        }
        return n;
    }

    @Test(timeOut = 600000)
    public void theChainOfSmogBetweenTwoEmptyHandsEnds() {
        setUp();
        runTurn();
        AssertJUnit.assertEquals("the Chain resolved\n" + trace, 1, inGraveyard(ai, "Chain of Smog"));
        AssertJUnit.assertTrue("with both hands empty every copy discards nothing: the chain ends at its count and the "
                + "turn goes on\n" + trace, turnEnded());
        AssertJUnit.assertTrue("nothing is left on the stack\n" + trace, game.getStack().isEmpty());
        // The count is per player: each AI copies the Chain back at the other 60 times, the opponent first (the cast
        // targets it), then declines its 61st copy (MR-15's cap, MR-33's reach). A cap of 59 or 61, or one count
        // shared by the two players, fails here.
        AssertJUnit.assertEquals("the opponent made exactly 60 copies\n" + trace, 60, chains.byOpp);
        AssertJUnit.assertEquals("the AI cast the Chain and made exactly 60 copies\n" + trace, 1 + 60, chains.byAi);
    }

    /**
     * Witherbloom Apprentice's own line (MR-15) on MR-33's code, the opponent at a thousand life: the AI casts the Chain
     * at itself and copies it at itself exactly 60 times, and the Apprentice drains once for the cast and once for each
     * copy. On the line the copy is counted by StackLoops.chainCopy alone; a count at the confirm as well would stop the
     * line at 30 copies, and an off-by-one at 59 or 61.
     */
    @Test(timeOut = 600000)
    public void witherbloomsLineStillCopiesExactlySixtyTimes() {
        setUp();
        addCardToZone("Witherbloom Apprentice", ai, ZoneType.Battlefield).setSickness(false);
        opp.setLife(1000, null);
        final int aiLife = ai.getLife();
        runTurn(false);
        AssertJUnit.assertTrue("the chain stops at its count and the turn goes on\n" + trace, turnEnded());
        AssertJUnit.assertEquals("the AI cast the Chain and copied it exactly 60 times\n" + trace, 1 + 60, chains.byAi);
        AssertJUnit.assertEquals("the opponent copied nothing\n" + trace, 0, chains.byOpp);
        AssertJUnit.assertEquals("the Apprentice gained the AI one life for the cast and for each of the 60 copies\n"
                + trace, aiLife + 1 + 60, ai.getLife());
        final int drained = 1000 - opp.getLife();
        AssertJUnit.assertTrue("the opponent lost the cast's and the 60 copies' drains, and at most the Apprentice's "
                + "two of combat: " + drained + "\n" + trace, drained == 1 + 60 || drained == 1 + 60 + 2);
    }

    @Test(timeOut = 600000)
    public void aChainOfUsefulCopiesIsNotCutShort() {
        setUp();
        for (int i = 0; i < 6; i++) {
            addCardToZone("Grizzly Bears", opp, ZoneType.Hand);
        }
        runTurn();
        AssertJUnit.assertEquals("the Chain resolved\n" + trace, 1, inGraveyard(ai, "Chain of Smog"));
        AssertJUnit.assertTrue("the chain ends and the turn goes on\n" + trace, turnEnded());
        AssertJUnit.assertEquals("the copies went on while the opponent had cards to discard: all six are gone\n"
                + trace, 0, opp.getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertEquals("all six were discarded\n" + trace, 6, inGraveyard(opp, "Grizzly Bears"));
    }
}
