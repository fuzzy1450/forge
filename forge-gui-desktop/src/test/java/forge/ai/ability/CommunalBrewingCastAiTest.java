package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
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
 * Communal Brewing (dead-card batch 6, row 2). AiController.checkETBEffectsPreparedCard dry-runs its enters trigger, a
 * DB$ Draw with ValidTgts$ Opponent and TargetMin$ 0, which DrawAi.targetAI declines unless the draw mills the opponent
 * out (chooseSymmetricDrawOpponent wants a draw of ours as large), so canPlaySa vetoed every cast (BadEtbEffects at
 * saSideEffects). The script's AILogic$ Always lets the dry run through (SpellAbilityAi.doTriggerNoCostWithSubs); the
 * floors of SpecialCardAi.CommunalBrewing then answer in AiController.canPlayAndPayForFace after canPlaySa and before
 * canPayCost: no cast while an opponent controls a draw payoff (CantPlayAi), none with no creature to come for the
 * counters (CantPlayAi), none in a window real mana cannot pay (G1, CantAfford), each drawing nothing beyond
 * canPlaySa's own draws, as A's veto drew nothing after canPlaySa. The floors bind only where A vetoed: a full_sim seat,
 * where A said yes and went on to canPayCost, skips them. The opponent's library holds five cards, so the stock mill
 * branch (an opponent at their last card) does not approve. The seat plays the Default profile, as the stored games
 * do. Guards, green before the fix and after: the Main-1 wait with no creature to follow (PermanentAi's hold answers
 * inside canPlaySa), the full_sim window, the mill window, the resolution's target (the opponent).
 */
public class CommunalBrewingCastAiTest extends AITest {

    private static final String CARD = "Communal Brewing";

    @Test
    public void castsInOurMainTwoWithThreeForests() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects here
        Player ai = setup(CARD, "Forest", 3, "Grizzly Bears", 5);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theEtbDryRunApprovesAndDrawsNothing() {
        // red before the fix: the dry run answered TargetingFailed
        Player ai = setup(CARD, "Forest", 3, "Grizzly Bears", 5);
        SpellAbility cast = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the draw",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void castsInMainOneBeforeACreature() {
        // red before the fix: BadEtbEffects. paysOffForSpellInHand opens Main 1: Brewing (3) and the Bears (2) fit in 5
        Player ai = setup(CARD, "Forest", 5, "Grizzly Bears", 5, "Grizzly Bears");
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void mainOneWaitsWithNoCreatureToFollow() throws ReflectiveOperationException {
        // a guard, green before the fix and after: PermanentAi's Main-2 hold answers inside canPlaySa, before the dry run
        Player ai = setup(CARD, "Forest", 3, "Grizzly Bears", 5);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // red before the fix: BadEtbEffects. Two Forests make two: G1 refuses {2}{G}, and the refusal adds nothing to
        // canPlaySa's draws
        Player ai = setup(CARD, "Forest", 2, "Grizzly Bears", 5);
        long evaluation = canPlaySaDraws(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
        AssertJUnit.assertFalse(SpecialCardAi.CommunalBrewing.castAffordable(ai, spell(ai, CARD)));
    }

    @Test
    public void refusesWhileAnOpponentIsPaidForDrawing() throws ReflectiveOperationException {
        // red before the fix: BadEtbEffects. Psychosis Crawler (T:Mode$ Drawn) would be fed by the card we hand over
        Player ai = setup(CARD, "Forest", 3, "Grizzly Bears", 5);
        addCard("Psychosis Crawler", opponentOf(ai));
        long evaluation = canPlaySaDraws(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the draw-payoff refusal drew beyond canPlaySa", evaluation,
                MyRandom.callCount() - before);
        AssertJUnit.assertTrue(SpecialCardAi.CommunalBrewing.opponentPaidForDrawing(ai));
    }

    @Test
    public void aFullSimulationSeatSkipsTheFloors() throws ReflectiveOperationException {
        // a guard: saSideEffects answered WillPlay before the dry run on a full_sim seat, in A too, and A went on to
        // canPayCost
        Player ai = setup(CARD, "Forest", 2, "Grizzly Bears", 5);
        brains(ai).setUseSimulation(AIOption.USE_FULL_SIMULATION);
        assertCanPayCostDecides(ai);
    }

    @Test
    public void theMillWindowStaysApproved() throws ReflectiveOperationException {
        // a guard, green before the fix and after: the opponent at their last library card, the stock mill branch
        // (DrawAi.targetAI) targets them and the dry run approves; our library of Grizzly Bears passes the creature floor
        Player ai = setup(CARD, "Forest", 3, "Grizzly Bears", 1);
        AssertJUnit.assertEquals(1, opponentOf(ai).getCardsIn(ZoneType.Library).size());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theTriggerTargetsTheOpponentAtResolution() {
        // a guard, green before the fix and after: the real trigger is mandatory, and targetAI's mandatory branch
        // targets the opponent
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);
        SpellAbility etb = etb(addCard(CARD, ai));
        etb.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(brains(ai).doTrigger(etb, true));
        List<Player> targets = new ArrayList<>();
        for (Player p : etb.getTargets().getTargetPlayers()) {
            targets.add(p);
        }
        AssertJUnit.assertEquals(1, targets.size());
        AssertJUnit.assertEquals(opponent, targets.get(0));
    }

    @Test
    public void theScriptsTriggerLineCarriesAiLogicAlways() {
        // the line SpellAbilityAi.doTriggerNoCostWithSubs reads (AILogic Always): an upstream rewrite of the script that
        // drops the hint fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertEquals(ApiType.Draw, etb.getApi());
        AssertJUnit.assertEquals("Always", etb.getParam("AILogic"));
        AssertJUnit.assertEquals("0", etb.getParam("TargetMin"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(etb) instanceof DrawAi);
    }

    @Test
    public void theAiChoosesTheCastInOurMainTwo() {
        // red before the fix: the veto kept the cast out of the playable list
        Player ai = setup(CARD, "Forest", 3, "Grizzly Bears", 5);
        Card brewing = spell(ai, CARD).getHostCard();
        AssertJUnit.assertEquals(1, ai.getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertFalse("Flat MC is on for the seat", brains(ai).flatMonteCarloActive());
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("the AI chose nothing", plays);
        AssertJUnit.assertTrue("the AI did not choose the cast: " + plays,
                plays.stream().anyMatch(p -> p.getHostCard() == brewing && p.isSpell()));
    }

    @Test
    public void refusesWithNoCreatureToCome() throws ReflectiveOperationException {
        // red before the fix: BadEtbEffects is not CantPlayAi. No creature in hand, five Islands in our library
        Player ai = setup(CARD, "Forest", 3, "Island", 5);
        long evaluation = canPlaySaDraws(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the creature-floor refusal drew beyond canPlaySa", evaluation,
                MyRandom.callCount() - before);
        AssertJUnit.assertFalse(SpecialCardAi.CommunalBrewing.creaturesToCome(ai));
    }

    @Test
    public void aCreatureInHandIsEnoughToCome() throws ReflectiveOperationException {
        // red before the fix: BadEtbEffects. Five Islands in our library, but the Bears in hand take the counters
        Player ai = setup(CARD, "Forest", 3, "Island", 5, "Grizzly Bears");
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertTrue(SpecialCardAi.CommunalBrewing.creaturesToCome(ai));
    }

    // a window A did not veto: canPayCost refuses it, after canPlaySa's draws and canPayCost's own, as in A
    private void assertCanPayCostDecides(Player ai) throws ReflectiveOperationException {
        long evaluation = canPlaySaDraws(ai, CARD);
        SpellAbility cast = spell(ai, CARD);
        long payBefore = MyRandom.callCount();
        AssertJUnit.assertFalse(ComputerUtilCost.canPayCost(cast, ai, false));
        long payment = MyRandom.callCount() - payBefore;
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the decline did not run canPayCost's path", evaluation + payment,
                MyRandom.callCount() - before);
    }

    // ai: player 1 on the Default profile in its own Main 2, `lands` untapped basics of `land`, `card` and then
    // `alsoInHand` in hand, five copies of `ourLibrary` in our library and `opponentLibrary` Islands in the opponent's
    // (player 0's) library (five keeps the stock mill branch, DrawAi.targetAI, from approving)
    private Player setup(String card, String land, int lands, String ourLibrary, int opponentLibrary,
            String... alsoInHand) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < lands; i++) {
            addCard(land, ai);
        }
        addCardToZone(card, ai, ZoneType.Hand);
        for (String other : alsoInHand) {
            addCardToZone(other, ai, ZoneType.Hand);
        }
        for (int i = 0; i < 5; i++) {
            addCardToZone(ourLibrary, ai, ZoneType.Library);
        }
        for (int i = 0; i < opponentLibrary; i++) {
            addCardToZone("Island", opponent, ZoneType.Library);
        }
        moveToMain2(game, ai);
        return ai;
    }

    private static Player opponentOf(Player ai) {
        return ai.getGame().getPlayers().get(0);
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
    private static long canPlaySaDraws(Player ai, String name) {
        SpellAbility sa = spell(ai, name);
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
