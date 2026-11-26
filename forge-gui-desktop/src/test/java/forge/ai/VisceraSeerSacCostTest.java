package forge.ai;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.simulation.ActivationGuard;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * The fork's Viscera Seer sacrifice-cost hook (ComputerUtil.getCardPreference's SacCost section, dead-card batch 3 row
 * 3, 68f5ee26ab1) pays with the creature SpecialCardAi.VisceraSeer.chooseSacrifice priced, one that is leaving anyway.
 * When that chooser has no answer (null), the hook falls through to the stock SacMe choice below it instead of ending
 * the choice there (merge 2026-11-26, ruling MR-34): upstream's SacrificeLoopPlan activates the Seer through LoopRunner
 * with Melira's SacMe 3 on Murderous Redcap, and the hook's null sent the payment to getWorstAI, which sacrificed the
 * Seer itself.
 */
public class VisceraSeerSacCostTest extends AITest {

    private static SpellAbility seerAbility(final Card seer, final Player ai) {
        for (final SpellAbility sa : seer.getSpellAbilities()) {
            if (sa.isActivatedAbility() && SpecialCardAi.VisceraSeer.LOGIC.equals(sa.getParam("AILogic"))) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        throw new IllegalStateException("Viscera Seer has no sacrifice ability");
    }

    private static Card paid(final Player ai, final SpellAbility sa) {
        final CardCollection paid = ComputerUtil.chooseSacrificeType(ai, "Creature", sa, null, false, 1, null);
        AssertJUnit.assertNotNull("the cost is paid", paid);
        AssertJUnit.assertEquals(1, paid.size());
        return paid.getFirst();
    }

    @Test(timeOut = 120_000)
    public void theLeaverTheForkGatePricedIsStillTheOnePaid() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        final Card seer = addCardToZone("Viscera Seer", ai, ZoneType.Battlefield);
        final Card blitzed = addCardToZone("Grizzly Bears", ai, ZoneType.Battlefield);
        blitzed.setSVar("EndOfTurnLeavePlay", "Blitz");
        final Card marked = addCardToZone("Hill Giant", ai, ZoneType.Battlefield);
        marked.setSVar("SacMe", "6");
        final SpellAbility sa = seerAbility(seer, ai);

        AssertJUnit.assertTrue("the fork's own gate approves: the blitzed Bears leave at the end step",
                SpecialCardAi.VisceraSeer.readmit(ai, sa));
        AssertJUnit.assertSame("the hook answers with the leaver, ahead of the SacMe 6 Giant", blitzed,
                ComputerUtil.getCardPreference(ai, seer, "SacCost", new CardCollection(ai.getCreaturesInPlay()), sa));
        AssertJUnit.assertSame("the payment sacrifices the leaver the gate priced", blitzed, paid(ai, sa));
    }

    @Test(timeOut = 120_000)
    public void aNullAnswerFallsThroughToTheSacMeChoice() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        final Card seer = addCardToZone("Viscera Seer", ai, ZoneType.Battlefield);
        final Card marked = addCardToZone("Grizzly Bears", ai, ZoneType.Battlefield);
        marked.setSVar("SacMe", "3");
        final SpellAbility sa = seerAbility(seer, ai);

        AssertJUnit.assertNull("Main 1 on an empty stack: nothing is leaving anyway, the hook's chooser has no answer",
                SpecialCardAi.VisceraSeer.chooseSacrifice(ai, sa, ai.getCreaturesInPlay()));
        AssertJUnit.assertSame("the stock SacMe choice answers instead", marked,
                ComputerUtil.getCardPreference(ai, seer, "SacCost", new CardCollection(ai.getCreaturesInPlay()), sa));
        final Card victim = paid(ai, sa);
        AssertJUnit.assertSame("the payment takes the SacMe creature", marked, victim);
        AssertJUnit.assertNotSame("not the Seer itself (getWorstAI's pick)", seer, victim);
    }

    /**
     * The fall-through's second reach: upstream's ActivationGuard.poorSacrifice asks chooseSacrificeType for the
     * creature the cost would take, and AiController.isLegalDiscovery asks the guard for an unreadmitted Seer under
     * Flat MC (a RemoveDeck card stays on the list there). Before MR-34 the null sent that probe to getWorstAI's Seer,
     * the Scry benefits its host alone, and the guard answered poor-sacrifice; now the SacMe body answers, which
     * poorSacrifice counts as fodder, and the guard passes the Seer although that body is not leaving.
     */
    @Test(timeOut = 120_000)
    public void theDiscoveryGuardPassesTheSeerOverASacMeBodyThatIsNotLeaving() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        fillLibrary(ai, 5);
        final Card seer = addCardToZone("Viscera Seer", ai, ZoneType.Battlefield);
        final Card marked = addCardToZone("Grizzly Bears", ai, ZoneType.Battlefield);
        marked.setSVar("SacMe", "3");
        addCardToZone("Hill Giant", ai, ZoneType.Battlefield);
        final SpellAbility sa = seerAbility(seer, ai);

        AssertJUnit.assertNull("Main 1 on an empty stack: the hook's chooser has no answer",
                SpecialCardAi.VisceraSeer.chooseSacrifice(ai, sa, ai.getCreaturesInPlay()));
        AssertJUnit.assertEquals("the guard passes the Seer (it answered poor-sacrifice before MR-34)", null,
                ActivationGuard.problem(ai, sa));
        AssertJUnit.assertSame("the probe's payment takes the SacMe body", marked, paid(ai, sa));
    }

    /**
     * With no SacMe body and nothing threatened, the stock chain finds nothing and the payment is getWorstAI's, as
     * before MR-34. The guard refuses as before, by onlyValuableSacrifice, which asks no payment.
     */
    @Test(timeOut = 120_000)
    public void withNoSacMeBodyThePaymentIsStillGetWorstAIs() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        fillLibrary(ai, 5);
        final Card seer = addCardToZone("Viscera Seer", ai, ZoneType.Battlefield);
        addCardToZone("Grizzly Bears", ai, ZoneType.Battlefield);
        addCardToZone("Hill Giant", ai, ZoneType.Battlefield);
        final SpellAbility sa = seerAbility(seer, ai);

        AssertJUnit.assertNull("the stock chain has no answer either",
                ComputerUtil.getCardPreference(ai, seer, "SacCost", new CardCollection(ai.getCreaturesInPlay()), sa));
        final Card worst = ComputerUtilCard.getWorstAI(new CardCollection(ai.getCreaturesInPlay()));
        AssertJUnit.assertSame("getWorstAI's pick is the 1/1 Seer", seer, worst);
        AssertJUnit.assertSame("the payment is getWorstAI's", worst, paid(ai, sa));
        AssertJUnit.assertEquals("no fodder: every creature it could take is worth more than a scry",
                "valuable-sacrifice", ActivationGuard.problem(ai, sa));
    }
}
