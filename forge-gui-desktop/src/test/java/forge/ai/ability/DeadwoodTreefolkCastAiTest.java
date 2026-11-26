package forge.ai.ability;

import java.lang.reflect.Method;

import forge.ai.AIOption;
import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.ai.simulation.LegalityGuard;
import forge.game.Game;
import forge.game.ability.AbilityKey;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Deadwood Treefolk (dead-card batch 5, row 41). Its enters trigger returns "another target creature card from your
 * graveyard" with TargetsWithDefinedController$ TriggeredCardController; LegalityGuard.etbWithoutTarget asked the
 * unbuilt trigger's candidates, which has no triggering card, so every graveyard card failed canTarget and
 * saSideEffects answered BadEtbEffects on every board. The fix skips that check for this card by name and leaves the
 * enters return to checkETBEffects' dry run, which sets the triggering card and judges the return exactly (a creature
 * card of ours in our graveyard, or no cast). A G1 floor in AiController.canPlayAndPayForFace refuses a window real
 * mana cannot pay before canPayCost's isManaSourceReserved draws, on a seat on neither simulation, where A's veto drew
 * nothing after canPlaySa. The seat plays the Default profile in its own Main 2, life 20, no opposing attackers (so the
 * stock life-in-danger exit of checkETBEffects never answers).
 */
public class DeadwoodTreefolkCastAiTest extends AITest {

    private static final String CARD = "Deadwood Treefolk";

    @Test
    public void castsWithACreatureCardInOurGraveyard() throws ReflectiveOperationException {
        // red before the fix: etbWithoutTarget answered true, canPlaySa BadEtbEffects
        Player ai = setup(6);
        addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        SpellAbility cast = spell(ai);
        AssertJUnit.assertFalse(LegalityGuard.etbWithoutTarget(ai, cast.getHostCard()));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(cast));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai));
    }

    @Test
    public void stillRefusesWithNoCreatureCardInOurGraveyard() {
        // an empty graveyard, then a land only: the enters dry run refuses (BadEtbEffects from checkETBEffects), not
        // the old blanket veto. The etbWithoutTarget assertion comes last: before the fix it alone fails (true)
        Player ai = setup(6);
        assertRefusedByTheDryRun(ai);

        Player withLand = setup(6);
        addCardToZone("Forest", withLand, ZoneType.Graveyard);
        assertRefusedByTheDryRun(withLand);
    }

    @Test
    public void anOpponentsGraveyardCreatureIsNoTarget() {
        // the target must be the triggering card's controller's: Grizzly Bears in the opponent's graveyard is none
        Player ai = setup(6);
        Player opponent = ai.getGame().getPlayers().get(0);
        addCardToZone("Grizzly Bears", opponent, ZoneType.Graveyard);
        assertRefusedByTheDryRun(ai);
    }

    @Test
    public void theEtbDryRunApprovesAndDrawsNothing() {
        // pins both dry runs checkETBEffectsPreparedCard now makes for this card: Vanishing's enters-with-counters
        // replacement (CountersPutAi, untargeted) and the enters return (ChangeZoneAi, known origin)
        Player ai = setup(6);
        addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        SpellAbility cast = spell(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the enters return",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // three Forests do not pay {5}{G}: G1 refuses, and the refusal adds nothing to canPlaySa's draws
        Player ai = setup(3);
        addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        AssertJUnit.assertFalse(SpecialCardAi.CommanderCastCeiling.affordable(ai, spell(ai)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void aFullSimulationSeatSkipsTheFloor() throws ReflectiveOperationException {
        // saSideEffects answered WillPlay before the veto on a full_sim seat, in A too, and A went on to canPayCost:
        // the floor must not answer there. canPayCost's test payment draws on this board (the Default profile's
        // RESERVE_MANA_FOR_MAIN2_CHANCE), so a CantAfford that drew beyond canPlaySa came from canPayCost
        Player ai = setup(3);
        addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        brains(ai).setUseSimulation(AIOption.USE_FULL_SIMULATION);
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai));
        AssertJUnit.assertTrue("CantAfford came without canPayCost's draws", MyRandom.callCount() - before > evaluation);
    }

    @Test
    public void theTriggerReturnsOurBestCreatureCard() {
        // resolution-time choice, unchanged by the fix: the mandatory enters trigger with its real triggering card takes
        // the best creature card of ours (Craw Wurm over Grizzly Bears)
        Player ai = setup(6);
        Card bears = addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        Card wurm = addCardToZone("Craw Wurm", ai, ZoneType.Graveyard);
        Card host = addCard(CARD, ai);
        SpellAbility etb = etb(host);
        etb.setActivatingPlayer(ai);
        etb.setTriggeringObject(AbilityKey.Card, host);
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(etb).doTrigger(ai, etb, true));
        AssertJUnit.assertSame(wurm, etb.getTargets().getFirstTargetedCard());
        AssertJUnit.assertNotSame(bears, etb.getTargets().getFirstTargetedCard());
    }

    // the refusal of b and c: canPlaySa BadEtbEffects because checkETBEffects' dry run finds no target, and the
    // blanket check no longer answers for this card
    private void assertRefusedByTheDryRun(Player ai) {
        SpellAbility cast = spell(ai);
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(cast));
        AssertJUnit.assertFalse("the enters dry run approved with no target",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertFalse("the blanket check still answers for the card",
                LegalityGuard.etbWithoutTarget(ai, cast.getHostCard()));
    }

    // ai: player 1 on the Default profile in its own Main 2, `lands` untapped Forests, and the card in hand
    private Player setup(int lands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < lands; i++) {
            addCard("Forest", ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    private static SpellAbility spell(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                SpellAbility sa = c.getFirstSpellAbility();
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no " + CARD + " in hand");
        return null;
    }

    // the ability of the card's one enters trigger
    private static SpellAbility etb(Card card) {
        SpellAbility found = null;
        for (Trigger t : card.getTriggers()) {
            if (t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Destination"))) {
                AssertJUnit.assertNull("more than one enters trigger on " + card, found);
                found = t.ensureAbility();
            }
        }
        AssertJUnit.assertNotNull("no enters trigger on " + card, found);
        return found;
    }

    // canPlaySa's draws for the card's cast, with the host's castSA set first as canPlayAndPayFor sets it before its
    // canPlaySa (a bare canPlaySa leaves checkETBEffects to set and clear it), so the baseline is the same evaluation
    private static long canPlaySaDraws(Player ai) {
        SpellAbility sa = spell(ai);
        Card host = sa.getHostCard();
        host.setCastSA(sa);
        try {
            long before = MyRandom.callCount();
            AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(sa));
            return MyRandom.callCount() - before;
        } finally {
            host.setCastSA(null);
        }
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    private static AiPlayDecision canPlayAndPayFor(Player ai) throws ReflectiveOperationException {
        SpellAbility sa = spell(ai);
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
