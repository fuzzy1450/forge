package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Random;

import forge.ai.AIOption;
import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilCost;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Cloud of Faeries (dead-card batch 5, row 17). AiController.checkETBEffectsPreparedCard dry-runs its enters trigger,
 * a DB$ Untap with UntapUpTo$ and no Defined$, which UntapAi.doTriggerNoCost reads as Defined Self: the spell's own
 * untapped copy, so MissingNeededCards, and canPlaySa vetoed every cast (BadEtbEffects at saSideEffects). The script's
 * AILogic$ Always lets the dry run through (SpellAbilityAi.doTriggerNoCostWithSubs); the G1 floor of
 * SpecialCardAi.CloudOfFaeries then answers in AiController.canPlayAndPayForFace after canPlaySa and before canPayCost:
 * no cast in a window real mana cannot pay (CantAfford), drawing nothing beyond canPlaySa's own draws, as A's veto drew
 * nothing after canPlaySa. The floor binds only where A vetoed: a full_sim seat and an ETB-disabling static (Torpor
 * Orb), where A said yes and went on to canPayCost, skip it. The seat plays the Default profile, as the stored games
 * do. Guards, green before the fix and after: the Main-1 wait (PermanentAi's hold answers inside canPlaySa, as for
 * Storm Crow), the resolution's choice (our tapped lands only), Peregrine Drake's veto (the same untap shape, no
 * AILogic), the Torpor Orb and full_sim windows.
 */
public class CloudOfFaeriesCastAiTest extends AITest {

    private static final String CARD = "Cloud of Faeries";

    @Test
    public void castsInOurMainTwoWithTwoIslands() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects here
        Player ai = setup(CARD, "Island", 2);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theEtbDryRunApprovesAndDrawsNothing() {
        Player ai = setup(CARD, "Island", 2);
        SpellAbility cast = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the untap",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // one Island makes one: G1 refuses {1}{U}, and the refusal adds nothing to canPlaySa's draws
        Player ai = setup(CARD, "Island", 1);
        AssertJUnit.assertFalse(SpecialCardAi.CloudOfFaeries.castAffordable(ai, spell(ai, CARD)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void mainOneKeepsTheStockWaitAsForAnOrdinaryCreature() throws ReflectiveOperationException {
        // a guard, green before the fix and after. PermanentAi's Main-2 hold answers inside canPlaySa
        // (castPermanentInMain1 finds no reason on this board), and a 1U 1/2 flyer with no enters trigger gets the
        // same answer on the same board
        Player ai = setup(CARD, "Island", 2);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, CARD));

        Player control = setup("Storm Crow", "Island", 2);
        control.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, control);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(control).canPlaySa(spell(control, "Storm Crow")));
    }

    @Test
    public void theAiChoosesTheCastInOurMainTwo() {
        // red before the fix: the veto kept the cast out of the playable list. The cast, not the cycling
        Player ai = setup(CARD, "Island", 2);
        Card cloud = spell(ai, CARD).getHostCard();
        AssertJUnit.assertEquals(1, ai.getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertTrue(ai.getGame().getPlayers().get(0).getCreaturesInPlay().isEmpty());
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("the AI chose nothing", plays);
        AssertJUnit.assertTrue("the AI did not choose the cast: " + plays,
                plays.stream().anyMatch(p -> p.getHostCard() == cloud && p.isSpell()));
    }

    @Test
    public void anEtbDisablingStaticSkipsTheFloor() throws ReflectiveOperationException {
        // Torpor Orb turns the trigger off: checkETBEffectsPreparedCard answered true in A, which went on to canPayCost;
        // the floor must not answer first, so the decline draws canPayCost's draws as A's did
        Player ai = setup(CARD, "Island", 1);
        addCard("Torpor Orb", ai);
        SpellAbility cast = spell(ai, CARD);
        AssertJUnit.assertTrue(SpecialCardAi.CloudOfFaeries.triggerDisabled(cast.getHostCard()));
        assertCanPayCostDecides(ai);
    }

    @Test
    public void aFullSimulationSeatSkipsTheFloor() throws ReflectiveOperationException {
        // saSideEffects answered WillPlay before the dry run on a full_sim seat, in A too, and A went on to canPayCost
        Player ai = setup(CARD, "Island", 1);
        brains(ai).setUseSimulation(AIOption.USE_FULL_SIMULATION);
        assertCanPayCostDecides(ai);
    }

    @Test
    public void theTriggerUntapsOnlyOurTappedLands() {
        // a guard, green before the fix and after: the resolution's choice (UntapEffect.untapChoose hands every tapped
        // land to chooseCardsForEffect, min 0, max 2, optional) takes our two Islands and never an opponent's Forest
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);
        CardCollection tapped = new CardCollection();
        for (int i = 0; i < 2; i++) {
            Card forest = addCard("Forest", opponent);
            forest.setTapped(true);
            tapped.add(forest);
        }
        CardCollection islands = new CardCollection();
        for (int i = 0; i < 2; i++) {
            Card island = addCard("Island", ai);
            island.setTapped(true);
            islands.add(island);
            tapped.add(island);
        }
        SpellAbility etb = etb(addCard(CARD, ai));
        etb.setActivatingPlayer(ai);
        CardCollectionView chosen = ((PlayerControllerAi) ai.getController())
                .chooseCardsForEffect(tapped, etb, "", 0, 2, true, null);
        AssertJUnit.assertEquals(2, chosen.size());
        AssertJUnit.assertTrue("the untap missed an Island: " + chosen, chosen.containsAll(islands));
        for (Card c : chosen) {
            AssertJUnit.assertEquals("the untap took an opponent's land: " + c, ai, c.getController());
        }
    }

    @Test
    public void peregrineDrakeKeepsTheEtbVeto() {
        // a guard, green before the fix and after. The same untap shape (UntapUpTo$, no Defined$, no AILogic):
        // unchanged
        Player ai = setup("Peregrine Drake", "Island", 5);
        SpellAbility etb = etb(createCard("Peregrine Drake", ai));
        AssertJUnit.assertEquals(ApiType.Untap, etb.getApi());
        AssertJUnit.assertNull(etb.getParam("AILogic"));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai, "Peregrine Drake")));
    }

    @Test
    public void theScriptsTriggerLineCarriesAiLogicAlways() {
        // the line SpellAbilityAi.doTriggerNoCostWithSubs reads (AILogic Always): an upstream rewrite of the script that
        // drops the hint fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertEquals(ApiType.Untap, etb.getApi());
        AssertJUnit.assertEquals("Always", etb.getParam("AILogic"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(etb) instanceof UntapAi);
    }

    // a window A did not veto: canPayCost refuses it, after canPlaySa's draws and canPayCost's own, as in A
    private void assertCanPayCostDecides(Player ai) throws ReflectiveOperationException {
        long evaluation = canPlaySaDraws(ai);
        SpellAbility cast = spell(ai, CARD);
        long payBefore = MyRandom.callCount();
        AssertJUnit.assertFalse(ComputerUtilCost.canPayCost(cast, ai, false));
        long payment = MyRandom.callCount() - payBefore;
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the decline did not run canPayCost's path", evaluation + payment,
                MyRandom.callCount() - before);
    }

    // ai: player 1 on the Default profile in its own Main 2, `lands` untapped basics of `land`, and `card` in hand
    private Player setup(String card, String land, int lands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < lands; i++) {
            addCard(land, ai);
        }
        addCardToZone(card, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    private static SpellAbility spell(Player ai, String name) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (name.equals(c.getName())) {
                SpellAbility sa = c.getFirstSpellAbility();
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no " + name + " in hand");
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
        SpellAbility sa = spell(ai, CARD);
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

    private static AiPlayDecision canPlayAndPayFor(Player ai, String name) throws ReflectiveOperationException {
        SpellAbility sa = spell(ai, name);
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
