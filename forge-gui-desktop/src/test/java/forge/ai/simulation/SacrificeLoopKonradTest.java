package forge.ai.simulation;

import java.util.ArrayList;
import java.util.List;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.AITest;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Ruling MR-39 (merge review, selfkill F2): Syr Konrad, the Grim deals damage to each opponent and gives the AI no life
 * back, so in upstream's SacrificeLoopPlan he counts against the opponent but not as life gained, and the plan's
 * no-drain life check (the AI must hold more than half the opponent's life and one) runs whenever the life a round
 * gives back is below the one life a round of the Yawgmoth or the Warren Soultrader loop costs. With Konrad the only
 * payoff and the AI at 20 against an opponent at 40, the loops paid a life a round down to 1. A whole turn, in
 * FlatMonteCarloLoopRunnerTest's style; that class's Blood Artist rows (Yawgmoth, Soultrader) are the guard that a
 * payoff that gives life back still loops, and this class's own guard puts Konrad beside a Blood Artist at 5 life.
 */
public class SacrificeLoopKonradTest extends AITest {
    private Game game;
    private Player ai;
    private Player opp;
    private final StringBuilder trace = new StringBuilder();
    /** The AI's life when the first main phase ends: what the loop paid, before any combat. */
    private int aiLifeAfterMain1;
    /** The opponent's life when the first main phase ends: what the loop took, before any combat. */
    private int oppLifeAfterMain1;

    private void setUp(final int aiLife, final int oppLife, final String... battlefield) {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
        for (int i = 0; i < 60; i++) {
            addCardToZone("Forest", ai, ZoneType.Library);
            addCardToZone("Plains", opp, ZoneType.Library);
        }
        for (final String name : battlefield) {
            final Card c = addCardToZone(name, ai, ZoneType.Battlefield);
            c.setSickness(false);
        }
        ai.setLife(aiLife, null);
        opp.setLife(oppLife, null);
    }

    private void runTurn() {
        trace.setLength(0);
        aiLifeAfterMain1 = -1;
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        String last = "";
        int steps = 0;
        for (; steps < 2000 && !game.isGameOver() && !game.getPhaseHandler().is(PhaseType.END_OF_TURN)
                && game.getPhaseHandler().getPlayerTurn() == ai; steps++) {
            game.getPhaseHandler().mainLoopStep();
            if (aiLifeAfterMain1 < 0 && !game.getPhaseHandler().is(PhaseType.MAIN1)) {
                aiLifeAfterMain1 = ai.getLife();
                oppLifeAfterMain1 = opp.getLife();
            }
            final String now = game.getPhaseHandler().getPhase() + " opp " + opp.getLife() + " ai " + ai.getLife()
                    + " stack " + game.getStack().size();
            if (!now.equals(last)) {
                last = now;
                trace.append(steps).append(": ").append(now).append('\n');
            }
        }
        if (aiLifeAfterMain1 < 0) {
            aiLifeAfterMain1 = ai.getLife();
            oppLifeAfterMain1 = opp.getLife();
        }
        trace.append("after ").append(steps).append(" steps\n");
    }

    @Test(timeOut = 120000)
    public void theYawgmothLoopDoesNotPayTheAiDownWithKonradTheOnlyPayoff() {
        setUp(20, 40, "Yawgmoth, Thran Physician", "Young Wolf", "Strangleroot Geist", "Syr Konrad, the Grim");
        runTurn();
        final String state = trace + gameStateToString(game);
        AssertJUnit.assertFalse("the AI is alive\n" + state, ai.hasLost());
        AssertJUnit.assertTrue("Konrad gives no life back: the loop does not pay the AI's life away in the first main phase\n"
                + state, aiLifeAfterMain1 > 10);
    }

    @Test(timeOut = 120000)
    public void theSoultraderLoopDoesNotPayTheAiDownWithKonradTheOnlyPayoff() {
        setUp(20, 40, "Swamp", "Swamp", "Warren Soultrader", "Gravecrawler", "Syr Konrad, the Grim");
        runTurn();
        final String state = trace + gameStateToString(game);
        AssertJUnit.assertFalse("the AI is alive\n" + state, ai.hasLost());
        AssertJUnit.assertTrue("Konrad gives no life back: the loop does not pay the AI's life away in the first main phase\n"
                + state, aiLifeAfterMain1 > 10);
    }

    /**
     * The loop went round, paid for by Konrad alone: the opponent dead or brought to 10 or less in the first main phase
     * (two a round against the AI's one), and the AI at 2 or more.
     */
    private void assertKonradLooped(final String why) {
        final String state = trace + gameStateToString(game);
        AssertJUnit.assertFalse("the AI is alive\n" + state, ai.hasLost());
        AssertJUnit.assertTrue(why + ": the opponent goes down in the first main phase\n" + state,
                game.isGameOver() || oppLifeAfterMain1 <= 10);
        AssertJUnit.assertTrue(why + ": the AI keeps 2 or more\n" + state, aiLifeAfterMain1 >= 2);
    }

    /**
     * Review MR39-R1: Konrad's damage still counts against the opponent: a Konrad-only Yawgmoth line the AI can afford
     * goes round.
     */
    @Test(timeOut = 120000)
    public void theYawgmothLoopGoesRoundWithKonradTheOnlyPayoffWhenTheAiCanAffordIt() {
        setUp(30, 40, "Yawgmoth, Thran Physician", "Young Wolf", "Strangleroot Geist", "Syr Konrad, the Grim");
        runTurn();
        assertKonradLooped("30 against 40 outlasts at a life for every two");
    }

    /** Review MR39-R1: the same for the Warren Soultrader line. */
    @Test(timeOut = 120000)
    public void theSoultraderLoopGoesRoundWithKonradTheOnlyPayoffWhenTheAiCanAffordIt() {
        setUp(30, 40, "Swamp", "Swamp", "Warren Soultrader", "Gravecrawler", "Syr Konrad, the Grim");
        runTurn();
        assertKonradLooped("30 against 40 outlasts at a life for every two");
    }

    /** Review MR39-R1, the floor's lower side: 21 is not above (40 + 1) / 2 + 1 = 21, so the loop is declined. */
    @Test(timeOut = 120000)
    public void theYawgmothLoopWithKonradTheOnlyPayoffIsDeclinedAtTheFloor() {
        setUp(21, 40, "Yawgmoth, Thran Physician", "Young Wolf", "Strangleroot Geist", "Syr Konrad, the Grim");
        runTurn();
        final String state = trace + gameStateToString(game);
        AssertJUnit.assertFalse("the AI is alive\n" + state, ai.hasLost());
        AssertJUnit.assertTrue("21 against 40 is at the floor: the loop does not pay the AI's life away\n" + state,
                aiLifeAfterMain1 > 10);
    }

    /** Review MR39-R1, the floor's upper side: 22 is above 21, and stays a life above it every round (22 - k > 21 - k). */
    @Test(timeOut = 120000)
    public void theYawgmothLoopWithKonradTheOnlyPayoffGoesRoundJustAboveTheFloor() {
        setUp(22, 40, "Yawgmoth, Thran Physician", "Young Wolf", "Strangleroot Geist", "Syr Konrad, the Grim");
        runTurn();
        assertKonradLooped("22 against 40 is just above the floor");
    }

    /**
     * Review MR39-R2: the Soultrader's round is two steps and only the sacrifice spends life. From 22 against 40 the
     * sacrifice passes the life check (22 > 21) and leaves 21 against 39, which is at the floor (21 > 21 is false): a
     * check on the cast as well strands the Gravecrawler in the graveyard after the life is paid. On this board the
     * search casts the Gravecrawler itself, so the whole turn goes round either way; the plan-level test below pins the
     * step.
     */
    @Test(timeOut = 120000)
    public void theSoultraderLoopWithKonradTheOnlyPayoffDoesNotStallAtTheCastFromTheEvenBoundary() {
        setUp(22, 40, "Swamp", "Swamp", "Warren Soultrader", "Gravecrawler", "Syr Konrad, the Grim");
        runTurn();
        assertKonradLooped("22 against 40 is just above the floor, and the cast spends no life");
    }

    /**
     * Review MR39-R2, at the plan itself (on the whole turn above the search casts the stranded Gravecrawler on its own):
     * the Gravecrawler in the graveyard after its sacrifice, the AI at 21 and the opponent at 39, the step offered is
     * the cast, which spends no life.
     */
    @Test(timeOut = 120000)
    public void theSoultraderPlanCastsTheGravecrawlerAfterTheSacrificeThatReachedTheFloor() {
        setUp(21, 39, "Swamp", "Swamp", "Warren Soultrader", "Syr Konrad, the Grim");
        final Card crawler = addCardToZone("Gravecrawler", ai, ZoneType.Graveyard);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        final List<SpellAbility> candidates = new ArrayList<>(crawler.getSpellAbilities());
        final SpellAbility step =SacrificeLoopPlan.next(ai, candidates, sa -> true);
        AssertJUnit.assertNotNull("the cast from the graveyard spends no life: the plan offers it at 21 against 39", step);
        AssertJUnit.assertSame("the step is the Gravecrawler's cast", crawler, step.getHostCard());
        AssertJUnit.assertTrue("the step is the Gravecrawler's cast", step.isSpell());
    }

    /** Review MR39-R2's guard: the sacrifice, which spends the life, still takes the check: 21 against 40 is declined. */
    @Test(timeOut = 120000)
    public void theSoultraderPlanDeclinesTheSacrificeAtTheFloor() {
        setUp(21, 40, "Swamp", "Swamp", "Warren Soultrader", "Gravecrawler", "Syr Konrad, the Grim");
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        final Card trader = LoopRunner.inPlay(ai, "Warren Soultrader");
        final List<SpellAbility> candidates = new ArrayList<>(trader.getSpellAbilities());
        AssertJUnit.assertFalse("the board holds the Soultrader's Treasure ability", candidates.isEmpty());
        ai.setLife(22, null);
        AssertJUnit.assertNotNull("22 against 40 is above the floor: the sacrifice is offered",
                SacrificeLoopPlan.next(ai, candidates, sa -> true));
        ai.setLife(21, null);
        AssertJUnit.assertNull("the sacrifice pays a life: 21 against 40 is at the floor",
                SacrificeLoopPlan.next(ai, candidates, sa -> true));
    }

    /**
     * Second fix round: the other half of the Soultrader's check. A Blood Artist gives back the life the sacrifice costs,
     * so the no-drain life check is skipped: at 5 against 30, far under the floor, the sacrifice is still offered, as
     * konradBesideABloodArtistStillLoopsAtLowLife pins for Yawgmoth.
     */
    @Test(timeOut = 120000)
    public void theSoultraderPlanOffersTheSacrificeAtLowLifeBesideABloodArtist() {
        setUp(5, 30, "Swamp", "Swamp", "Warren Soultrader", "Gravecrawler", "Blood Artist", "Syr Konrad, the Grim");
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        final Card trader = LoopRunner.inPlay(ai, "Warren Soultrader");
        final List<SpellAbility> candidates = new ArrayList<>(trader.getSpellAbilities());
        AssertJUnit.assertFalse("the board holds the Soultrader's Treasure ability", candidates.isEmpty());
        final SpellAbility step = SacrificeLoopPlan.next(ai, candidates, sa -> true);
        AssertJUnit.assertNotNull("the Artist gives back the life the sacrifice costs: 5 against 30 is offered it", step);
        AssertJUnit.assertSame("the step is the Soultrader's Treasure ability", trader, step.getHostCard());
    }

    @Test(timeOut = 120000)
    public void konradBesideABloodArtistStillLoopsAtLowLife() {
        setUp(5, 30, "Yawgmoth, Thran Physician", "Young Wolf", "Strangleroot Geist", "Syr Konrad, the Grim",
                "Blood Artist");
        runTurn();
        final String state = trace + gameStateToString(game);
        AssertJUnit.assertFalse("the AI is alive\n" + state, ai.hasLost());
        AssertJUnit.assertTrue("the Artist gives back the life a round costs: the loop goes round and kills the opponent\n"
                + state, game.isGameOver() || opp.getLife() <= 0);
    }
}
