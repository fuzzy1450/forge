package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiAbilityDecision;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.ComputerUtilCard;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.simulation.LegalityGuard;
import forge.game.Game;
import forge.game.GameObject;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardLists;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Scriv, the Obligator (dead-card batch 5, row 27). Its enters and attack triggers create a Contract, a white Aura token
 * attached to target creature an opponent controls. TokenAi.doTriggerNoCost's targeted branch targets only players
 * (Contract carries no AttachAILogic, so isTargetedAuraToken is false), so the cast gate's non-mandatory dry run
 * (AiController.checkETBEffectsPreparedCard) answered TargetingFailed and saSideEffects BadEtbEffects; with no opposing
 * creature LegalityGuard.etbWithoutTarget vetoed first; and at resolution the trigger found no player to target and
 * was dropped. SpecialCardAi.ScrivTheObligator answers from doTriggerNoCost after the stock spawnToken (a pick among
 * the opposing creatures: no ward, none that grows per Aura, an attacker, one not already bound, then the best),
 * etbWithoutTarget skips the card by name, and an RNG-free ceiling (G1 plus W and B on separate mana) refuses an
 * unpayable window in canPlayAndPayForFace before canPayCost, drawing nothing beyond canPlaySa's own. The seat plays
 * the Default profile, as the stored games do. Guards, green before the fix and after: the forced trigger with no
 * target dropped before the handler (SpellAbilityAi.doTrigger), The Rani's own chooser, and two neighbour Aura-token
 * scripts answering canPlaySa the value recorded on the unfixed build.
 */
public class ScrivTheObligatorCastAiTest extends AITest {

    private static final String CARD = "Scriv, the Obligator";
    private static final String CONTRACT = "Contract";

    @Test
    public void castsWithAnOpposingCreature() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects here (checkETBEffects' dry run, TargetingFailed)
        Player ai = setup("Plains", "Swamp", "Plains", "Swamp");
        addCard("Serra Angel", opponent(ai));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void castsOnAnEmptyOpposingBoard() throws ReflectiveOperationException {
        // red before the fix: LegalityGuard.etbWithoutTarget vetoed (BadEtbEffects at saSideEffects; the picker's
        // filter "etb-no-target"). With nothing to bind the 2/3 flying deathtouch body is the value
        Player ai = setup("Plains", "Swamp", "Plains", "Swamp");
        AssertJUnit.assertEquals("LegalityGuard.problem", null, LegalityGuard.problem(ai, spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theEtbDryRunApprovesAndDrawsNothing() {
        Player ai = setup("Plains", "Swamp", "Plains", "Swamp");
        addCard("Serra Angel", opponent(ai));
        SpellAbility cast = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the Contract",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void chooserBindsTheirBestAttacker() {
        // the attacker filter: Wall of Stone (defender) is the best creature by itself, Savannah Lions the one that
        // can attack us
        Player ai = setup("Plains", "Swamp", "Plains", "Swamp");
        Player opp = opponent(ai);
        Card wall = opposing("Wall of Stone", opp);
        Card lions = opposing("Savannah Lions", opp);
        SpellAbility trig = etb(addCard(CARD, ai));
        trig.setActivatingPlayer(ai);
        AssertJUnit.assertSame("precondition", wall, ComputerUtilCard.getBestCreatureAI(legal(ai, trig)));
        AssertJUnit.assertEquals(Arrays.asList(lions), chosen(ai, trig, false));
    }

    @Test
    public void chooserSkipsAWardedCreature() {
        // the ward filter: Kitesail Larcenist (ward {1}) is the best creature by itself
        Player ai = setup("Plains", "Swamp", "Plains", "Swamp");
        Player opp = opponent(ai);
        Card larcenist = opposing("Kitesail Larcenist", opp);
        Card lions = opposing("Savannah Lions", opp);
        SpellAbility trig = etb(addCard(CARD, ai));
        trig.setActivatingPlayer(ai);
        AssertJUnit.assertSame("precondition", larcenist, ComputerUtilCard.getBestCreatureAI(legal(ai, trig)));
        AssertJUnit.assertEquals(Arrays.asList(lions), chosen(ai, trig, false));
    }

    @Test
    public void chooserSkipsACreatureThatGrowsPerAura() {
        // the per-Aura growth filter: Evershrike (+1/+1 for each Aura attached to it) is the best creature by itself
        Player ai = setup("Plains", "Swamp", "Plains", "Swamp");
        Player opp = opponent(ai);
        Card evershrike = opposing("Evershrike", opp);
        Card lions = opposing("Savannah Lions", opp);
        SpellAbility trig = etb(addCard(CARD, ai));
        trig.setActivatingPlayer(ai);
        AssertJUnit.assertSame("precondition", evershrike, ComputerUtilCard.getBestCreatureAI(legal(ai, trig)));
        AssertJUnit.assertEquals(Arrays.asList(lions), chosen(ai, trig, false));
    }

    @Test
    public void chooserFallsBackWhenOnlyAGrowerIsLegal() {
        Player ai = setup("Plains", "Swamp", "Plains", "Swamp");
        Card dancer = opposing("Kor Spiritdancer", opponent(ai));
        SpellAbility trig = etb(addCard(CARD, ai));
        trig.setActivatingPlayer(ai);
        AssertJUnit.assertEquals(Arrays.asList(dancer), chosen(ai, trig, false));
    }

    @Test
    public void forcedTriggerWithNoTargetIsDropped() {
        // (a) the handler called directly: a forced trigger with no legal target cannot be put on the stack
        Player ai = setup("Plains", "Swamp", "Plains", "Swamp");
        SpellAbility trig = etb(addCard(CARD, ai));
        trig.setActivatingPlayer(ai);
        AiAbilityDecision decision = SpecialCardAi.ScrivTheObligator.chooseTarget(ai, trig, true);
        AssertJUnit.assertEquals(AiPlayDecision.TargetingFailed, decision.decision());
        AssertJUnit.assertTrue(trig.getTargets().isEmpty());
        // (b) a guard, green before the fix and after: the stock path drops it before the handler is reached
        // (SpellAbilityAi.doTrigger: mandatory and not fully targetable answers false)
        SpellAbility trig2 = etb(addCard(CARD, ai));
        trig2.setActivatingPlayer(ai);
        AssertJUnit.assertFalse(brains(ai).doTrigger(trig2, true));
    }

    @Test
    public void castsScrivAsTheTurnsChoice() {
        // red before the fix: Scriv was never a candidate
        Player ai = setup("Plains", "Swamp", "Plains", "Swamp");
        addCard("Serra Angel", opponent(ai));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("nothing chosen", plays);
        AssertJUnit.assertFalse("nothing chosen", plays.isEmpty());
        AssertJUnit.assertTrue("the AI chose " + plays.get(0), plays.get(0).isSpell());
        AssertJUnit.assertEquals(CARD, plays.get(0).getHostCard().getName());
    }

    @Test
    public void enteringBindsAContractToTheirCreature() {
        // red before the fix: the enters trigger answered TargetingFailed at resolution and was dropped
        Player ai = setup("Plains", "Swamp", "Plains", "Swamp");
        Card serra = addCard("Serra Angel", opponent(ai));
        castScrivAndResolve(ai);
        List<Card> contracts = contracts(ai.getGame());
        AssertJUnit.assertEquals("Contracts on the battlefield: " + contracts, 1, contracts.size());
        AssertJUnit.assertSame(ai, contracts.get(0).getController());
        AssertJUnit.assertSame(ai.getGame().getCardState(serra), contracts.get(0).getAttachedTo());
        AssertJUnit.assertTrue(ai.getGame().getCardState(serra).isEnchantedBy(CONTRACT));
    }

    @Test
    public void attackTriggerBindsASecondCreature() {
        // the unbound filter: Serra Angel already carries a Contract
        Player ai = setup("Plains", "Swamp", "Plains", "Swamp");
        Player opp = opponent(ai);
        Card serra = addCard("Serra Angel", opp);
        Card scriv = castScrivAndResolve(ai);
        AssertJUnit.assertTrue("the enters trigger bound no Contract",
                ai.getGame().getCardState(serra).isEnchantedBy(CONTRACT));
        Card lions = opposing("Savannah Lions", opp);
        SpellAbility attack = attackTrigger(scriv);
        attack.setActivatingPlayer(ai);
        AssertJUnit.assertEquals(Arrays.asList(lions), chosen(ai, attack, true));
    }

    @Test
    public void attackTriggerRebindsTheOnlyCreature() {
        Player ai = setup("Plains", "Swamp", "Plains", "Swamp");
        Card serra = addCard("Serra Angel", opponent(ai));
        Card scriv = castScrivAndResolve(ai);
        Card serraNow = ai.getGame().getCardState(serra);
        AssertJUnit.assertTrue("the enters trigger bound no Contract", serraNow.isEnchantedBy(CONTRACT));
        SpellAbility attack = attackTrigger(scriv);
        attack.setActivatingPlayer(ai);
        AssertJUnit.assertEquals(Arrays.asList(serraNow), chosen(ai, attack, true));
    }

    @Test
    public void refusesWithoutBlack() throws ReflectiveOperationException {
        // four Plains pay the total but no {B}: the ceiling refuses, drawing nothing beyond canPlaySa's own
        Player ai = setup("Plains", "Plains", "Plains", "Plains");
        addCard("Serra Angel", opponent(ai));
        AssertJUnit.assertFalse(SpecialCardAi.ScrivTheObligator.castAffordable(ai, spell(ai, CARD)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the ceiling drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // three lands cannot pay {2}{W}{B}
        Player ai = setup("Plains", "Swamp", "Plains");
        addCard("Serra Angel", opponent(ai));
        AssertJUnit.assertFalse(SpecialCardAi.ScrivTheObligator.castAffordable(ai, spell(ai, CARD)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the ceiling drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void theRaniKeepsItsOwnChooser() {
        // a guard, green before the fix and after: The Rani on our battlefield with one creature of ours marks it
        Player ai = setup("Plains", "Swamp", "Plains", "Swamp");
        Card bears = addCard("Grizzly Bears", ai);
        bears.setSickness(false);
        SpellAbility trig = etb(addCard("The Rani", ai));
        trig.setActivatingPlayer(ai);
        AiAbilityDecision decision = SpecialCardAi.TheRani.chooseTarget(ai, trig, false);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, decision.decision());
        AssertJUnit.assertEquals(Arrays.asList(bears), new ArrayList<GameObject>(trig.getTargets()));
    }

    @Test
    public void neighbourAuraTokenScriptsAnswerAsTheUnfixedBuild() {
        // a guard, green before the fix and after: a non-Role Aura-token script (Preston Garvey, Minuteman's
        // Settlement) and the closest Role shape (Diminisher Witch: an enters Aura token on target creature an
        // opponent controls), each on Scriv's board, answer canPlaySa the value recorded on the unfixed build
        Player ai = setupWith("Preston Garvey, Minuteman","Plains", "Forest", "Mountain", "Plains", "Forest");
        addCard("Serra Angel", opponent(ai));
        AssertJUnit.assertEquals(PRESTON_UNFIXED, brains(ai).canPlaySa(spell(ai, "Preston Garvey, Minuteman")));

        Player other = setupWith("Diminisher Witch","Island", "Island", "Island", "Island");
        addCard("Serra Angel", opponent(other));
        AssertJUnit.assertEquals(WITCH_UNFIXED, brains(other).canPlaySa(spell(other, "Diminisher Witch")));
    }

    // the unfixed build's canPlaySa answers on neighbourAuraTokenScriptsAnswerAsTheUnfixedBuild's boards (log
    // c2-r27-red-2)
    private static final AiPlayDecision PRESTON_UNFIXED = AiPlayDecision.WillPlay;
    private static final AiPlayDecision WITCH_UNFIXED = AiPlayDecision.WillPlay;

    // ai: player 1 on the Default profile in its own Main 2, the given untapped basics, Scriv in hand
    private Player setup(String... lands) {
        return setupWith(CARD, lands);
    }

    // the same with `card` in hand
    private Player setupWith(String card, String... lands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (String land : lands) {
            addCard(land, ai);
        }
        addCardToZone(card, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    // an opposing creature that has been under its controller's control since its last turn
    private Card opposing(String name, Player opp) {
        Card c = addCard(name, opp);
        c.setSickness(false);
        return c;
    }

    private static CardCollection legal(Player ai, SpellAbility trig) {
        return CardLists.getTargetableCards(ai.getGame().getCardsIn(ZoneType.Battlefield), trig);
    }

    // the chooser's targets on the trigger's ability, activated by ai
    private static List<GameObject> chosen(Player ai, SpellAbility trig, boolean mandatory) {
        AiAbilityDecision decision = SpecialCardAi.ScrivTheObligator.chooseTarget(ai, trig, mandatory);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, decision.decision());
        return new ArrayList<>(trig.getTargets());
    }

    // casts Scriv from hand, resolves it and its enters trigger; Scriv on the battlefield
    private Card castScrivAndResolve(Player ai) {
        Game game = ai.getGame();
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, spell(ai, CARD), null));
        playUntilStackClear(game);
        while (!game.isGameOver() && game.getStack().addAllTriggeredAbilitiesToStack()) {
            playUntilStackClear(game);
        }
        game.getAction().checkStateEffects(true);
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (CARD.equals(c.getName())) {
                return c;
            }
        }
        AssertJUnit.fail("Scriv is not on the battlefield");
        return null;
    }

    private static List<Card> contracts(Game game) {
        List<Card> found = new ArrayList<>();
        for (Card c : game.getCardsIn(ZoneType.Battlefield)) {
            if (c.isToken() && CONTRACT.equals(c.getName())) {
                found.add(c);
            }
        }
        return found;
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

    // the ability of Scriv's attack trigger (scriv_the_obligator.txt, the Mode$ Attacks line)
    private static SpellAbility attackTrigger(Card card) {
        SpellAbility found = null;
        for (Trigger t : card.getTriggers()) {
            if (t.getMode() == TriggerType.Attacks) {
                AssertJUnit.assertNull("more than one attack trigger on " + card, found);
                found = t.ensureAbility();
            }
        }
        AssertJUnit.assertNotNull("no attack trigger on " + card, found);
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
