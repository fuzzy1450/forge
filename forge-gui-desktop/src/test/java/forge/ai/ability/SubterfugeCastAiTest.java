package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import forge.ai.AIOption;
import forge.ai.AITest;
import forge.ai.AiAbilityDecision;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilAbility;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.GameObject;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.keyword.Keyword;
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
 * Subterfuge (dead-card batch 6, row 12). AiController.checkETBEffectsPreparedCard dry-runs its enters trigger, a
 * targeted DB$ Animate (Keywords$ Flying, Triggers$ DealsDamage; no Types$, no Power$/Toughness$, no AITgts) that
 * AnimateAi.animateTgtAI had no branch for (CantPlayAi), so canPlaySa vetoed every hand cast (BadEtbEffects at
 * saSideEffects; the creature rescue there needs a trigger that is not fully targetable); and the trigger on the stack
 * fell to AnimateAi's mandatory fallback, our own getWorstAI creature, often a summoning-sick one. The script's
 * AILogic$ Subterfuge sends both asks to SpecialCardAi.Subterfuge.chooseEtbTarget: our best attacker (our turn before
 * attackers, untapped, not sick, combat damage above 0 and below our library), else our worst creature, else on the
 * stack only an opposing one; an evoked cast is refused only with no attacker and no sacrifice-copy payoff (Ashling,
 * the Limitless). G1's ceiling (castAffordable) refuses an unpayable window in canPlayAndPayForFace before canPayCost,
 * drawing nothing beyond canPlaySa's own. The seat plays the Default profile, as the stored games do. Guards, green
 * before the fix and after: the Main 2 grant to our own creature, the evoke refusal with no payoff, a full_sim seat,
 * and Glamer Gifter (a targeted creature Animate enters trigger with no AILogic) answering canPlaySa what the unfixed
 * build answers.
 */
public class SubterfugeCastAiTest extends AITest {

    private static final String CARD = "Subterfuge";

    @Test
    public void castsInMainOneWithAnAttacker() throws ReflectiveOperationException {
        // red before the fix: BadEtbEffects (animateTgtAI's CantPlayAi; the Bears make the trigger fully targetable)
        Player ai = setup(5, PhaseType.MAIN1);
        attacker("Grizzly Bears", ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, spell(ai)));
    }

    @Test
    public void castsOnAnEmptyBoardInMainTwo() {
        // red before the fix: BadEtbEffects
        Player ai = setup(5, PhaseType.MAIN2);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));
    }

    @Test
    public void theEtbDryRunApprovesAndDrawsNothing() {
        // red before the fix: the dry run refused
        Player ai = setup(5, PhaseType.MAIN1);
        attacker("Grizzly Bears", ai);
        SpellAbility cast = spell(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the animation",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void chooserTakesOurBiggestAttacker() {
        Player ai = setup(5, PhaseType.MAIN1);
        attacker("Grizzly Bears", ai);
        Card giant = attacker("Hill Giant", ai);
        addCard("Serra Angel", opponent(ai));
        AssertJUnit.assertEquals(Arrays.asList(giant), chosen(ai));
    }

    @Test
    public void chooserSkipsSickAndTapped() {
        Player ai = setup(5, PhaseType.MAIN1);
        addCard("Hill Giant", ai); // summoning sick
        Card wurm = attacker("Craw Wurm", ai);
        wurm.setTapped(true);
        Card bears = attacker("Grizzly Bears", ai);
        AssertJUnit.assertEquals(Arrays.asList(bears), chosen(ai));
    }

    @Test
    public void chooserKeepsTheDrawBelowTheLibrary() {
        // a library of three: the Giant's 3 damage would draw it empty, and the granted draw is mandatory
        Player ai = setup(CARD, 5, 3, PhaseType.MAIN1);
        attacker("Hill Giant", ai);
        Card bears = attacker("Grizzly Bears", ai);
        AssertJUnit.assertEquals(Arrays.asList(bears), chosen(ai));
    }

    @Test
    public void stackTimeTriggerTargetsTheAttacker() {
        // red before the fix: the mandatory ask fell to AnimateAi's fallback, whose getWorstAI took the sick Bears
        Player ai = setup(5, PhaseType.MAIN1);
        Card giant = attacker("Hill Giant", ai);
        addCard("Grizzly Bears", ai); // summoning sick
        SpellAbility etb = etb(addCard(CARD, ai));
        etb.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(brains(ai).doTrigger(etb, true));
        AssertJUnit.assertEquals(Arrays.asList(giant), new ArrayList<GameObject>(etb.getTargets()));
        AbilityUtils.resolve(etb);
        AssertJUnit.assertTrue(giant.hasKeyword(Keyword.FLYING));
    }

    @Test
    public void mainTwoGrantStaysOurs() {
        // a guard, green before the fix and after: in our Main 2 the grant goes to our own creature, never theirs
        Player ai = setup(5, PhaseType.MAIN2);
        Card bears = attacker("Grizzly Bears", ai);
        addCard("Serra Angel", opponent(ai));
        SpellAbility etb = etb(addCard(CARD, ai));
        etb.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(brains(ai).doTrigger(etb, true));
        AssertJUnit.assertEquals(Arrays.asList(bears), new ArrayList<GameObject>(etb.getTargets()));
    }

    @Test
    public void evokedCastWithAshlingIsApproved() throws ReflectiveOperationException {
        // red before the fix: BadEtbEffects. Ashling is sick, so no attacker of ours: her copy trigger is the payoff
        Player ai = setup(4, PhaseType.MAIN1);
        addCard("Ashling, the Limitless", ai);
        ai.getGame().getAction().checkStateEffects(true);
        SpellAbility evoke = evokeSpell(ai);
        AssertJUnit.assertNotNull("Ashling granted no evoke to the Subterfuge in hand", evoke);
        // castSA null: checkETBEffects sets it on canPlaySa's LKI copy
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(evoke));
        // castSA set by canPlayAndPayFor, copied into the LKI copy
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, evoke));
    }

    @Test
    public void evokedCastWithoutAPayoffIsRefused() {
        // a synthetic guard, green before the fix and after: no real board reaches it (the deck's only evoke granter,
        // Ashling, carries the copy trigger); an evoke with no attacker and no copy payoff would throw the card away
        Player ai = setup(4, PhaseType.MAIN1);
        Game game = ai.getGame();
        Card ashling = addCard("Ashling, the Limitless", ai);
        game.getAction().checkStateEffects(true);
        SpellAbility evoke = evokeSpell(ai);
        AssertJUnit.assertNotNull("Ashling granted no evoke to the Subterfuge in hand", evoke);
        game.getAction().moveToGraveyard(ashling, null);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        game.getAction().checkStateEffects(true);
        Card host = evoke.getHostCard();
        host.setCastSA(evoke);
        try {
            AssertJUnit.assertFalse("the evoke without a payoff was approved",
                    brains(ai).checkETBEffects(host, evoke, null));
        } finally {
            host.setCastSA(null);
        }
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // red before the fix (BadEtbEffects). Four Islands: G1 refuses {4}{U}, and the refusal adds nothing to
        // canPlaySa's draws
        Player ai = setup(4, PhaseType.MAIN2);
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, spell(ai)));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
        AssertJUnit.assertFalse(SpecialCardAi.Subterfuge.castAffordable(ai, spell(ai)));
    }

    @Test
    public void aFullSimulationSeatSkipsTheBlock() throws ReflectiveOperationException {
        // a guard: saSideEffects answered WillPlay before the dry run on a full_sim seat, in A too, and A went on to
        // canPayCost: on four Islands the seat answers what stock answers (canPayCost's CantAfford), not the block's
        Player ai = setup(4, PhaseType.MAIN2);
        brains(ai).setUseSimulation(AIOption.USE_FULL_SIMULATION);
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, spell(ai)));
    }

    @Test
    public void theScriptsTriggerLineCarriesTheLogic() {
        // red before the fix. The line AnimateAi.doTriggerNoCost reads (AILogic Subterfuge): an upstream rewrite of the
        // script that drops the hint fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertEquals(ApiType.Animate, etb.getApi());
        AssertJUnit.assertEquals("Subterfuge", etb.getParam("AILogic"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(etb) instanceof AnimateAi);
    }

    @Test
    public void glamerGifterAnswersAsTheUnfixedBuild() {
        // a guard, green before the fix and after: a targeted creature Animate enters trigger with no AILogic, on the
        // same board as Kitesail Larcenist's guard, answers canPlaySa the value recorded on the unfixed build
        Player ai = setup("Glamer Gifter", 3, 10, PhaseType.MAIN2);
        addCard("Serra Angel", opponent(ai));
        SpellAbility etb = etb(createCard("Glamer Gifter", ai));
        AssertJUnit.assertEquals(ApiType.Animate, etb.getApi());
        AssertJUnit.assertNull(etb.getParam("AILogic"));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai, "Glamer Gifter")));
    }

    @Test
    public void aiChoosesTheCastInMainOneWithAnAttacker() {
        // red before the fix: canPlaySa answered BadEtbEffects, so the cast was never a candidate
        Player ai = setup(5, PhaseType.MAIN1);
        attacker("Grizzly Bears", ai);
        Card host = spell(ai).getHostCard();
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertTrue("the AI chose " + plays,
                plays != null && !plays.isEmpty() && plays.get(0).getHostCard() == host);
    }

    @Test
    public void aiChoosesTheCastInMainTwoOnAnEmptyBoard() {
        // red before the fix
        Player ai = setup(5, PhaseType.MAIN2);
        Card host = spell(ai).getHostCard();
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertTrue("the AI chose " + plays,
                plays != null && !plays.isEmpty() && plays.get(0).getHostCard() == host);
    }

    // ai: player 1 on the Default profile in `phase` of its own turn, `islands` untapped Islands, the Subterfuge in
    // hand, ten Islands in its library
    private Player setup(int islands, PhaseType phase) {
        return setup(CARD, islands, 10, phase);
    }

    private Player setup(String card, int islands, int library, PhaseType phase) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < islands; i++) {
            addCard("Island", ai);
        }
        for (int i = 0; i < library; i++) {
            addCardToZone("Island", ai, ZoneType.Library);
        }
        addCardToZone(card, ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(phase, ai);
        game.getAction().checkStateEffects(true);
        return ai;
    }

    // a creature of ours on the battlefield that is not summoning sick
    private Card attacker(String name, Player ai) {
        Card c = addCard(name, ai);
        c.setSickness(false);
        return c;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    // the chooser's targets on the etb ability of a Subterfuge of ours on the battlefield (summoning sick), activated
    // by ai, at stack time
    private List<GameObject> chosen(Player ai) {
        SpellAbility etb = etb(addCard(CARD, ai));
        etb.setActivatingPlayer(ai);
        AiAbilityDecision decision = SpecialCardAi.Subterfuge.chooseEtbTarget(ai, etb, true);
        AssertJUnit.assertNotNull("the chooser answered nothing", decision);
        AssertJUnit.assertTrue(decision.willingToPlay());
        return new ArrayList<>(etb.getTargets());
    }

    // the evoke cast Ashling grants the Subterfuge in hand, or null
    private static SpellAbility evokeSpell(Player ai) {
        Card host = null;
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                host = c;
            }
        }
        AssertJUnit.assertNotNull("no " + CARD + " in hand", host);
        for (SpellAbility sa : ComputerUtilAbility.getSpellAbilities(new CardCollection(host), ai)) {
            if (sa.isSpell() && sa.isEvoke()) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        return null;
    }

    private static SpellAbility spell(Player ai) {
        return spell(ai, CARD);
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

    private static AiPlayDecision canPlayAndPayFor(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
