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
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Contagious Vorrac (dead-card batch 6, row 24). AiController.checkETBEffectsPreparedCard dry-runs its enters trigger,
 * a DB$ Dig (DigAi approves it) with a DB$ Proliferate sub that CountersProliferateAi.chkDrawback rates by checkApiLogic:
 * on a free sub the rating is the raw value (1 per countered permanent of ours, a handful at most), under
 * AiAbilityDecision's 30, so canPlaySa vetoed every cast (BadEtbEffects at saSideEffects) but on a lethal-poison board.
 * The script's AILogic$ Always on the Proliferate sub lets the dry run through (chkDrawback's Always branch); the G1
 * floor in AiController.canPlayAndPayForFace then refuses, after canPlaySa and before canPayCost, a window real mana
 * cannot pay (CantAfford), drawing nothing beyond canPlaySa's own draws, as A's veto drew nothing after canPlaySa. The
 * floor binds only where A vetoed: a full_sim seat skips it. The seat plays the Default profile, as the stored games
 * do. Guards, green before the fix and after: the lethal-poison window, the resolution (a land seen is taken and the
 * proliferate skipped; no land seen proliferates our side only), Grim Affliction's unhinted Proliferate sub, the
 * full_sim window.
 */
public class ContagiousVorracCastAiTest extends AITest {

    private static final String CARD = "Contagious Vorrac";

    @Test
    public void castsInOurMainTwoWithThreeForests() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects here (the proliferate's rating 0)
        Player ai = setup(3);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai));
    }

    @Test
    public void castsWithACounteredCreatureOfOurs() {
        // red before the fix: one countered creature rates the free proliferate 1, under 30: BadEtbEffects
        Player ai = setup(3);
        addCard("Grizzly Bears", ai).setCounters(CounterEnumType.P1P1, 1);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));
    }

    @Test
    public void theEtbDryRunApprovesAndDrawsNothing() {
        // red before the fix
        Player ai = setup(3);
        SpellAbility cast = spell(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the dig and proliferate",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void lethalPoisonStillApproves() {
        // a guard, green before the fix and after: an opponent at 9 poison makes checkApiLogic answer 100 WillPlay,
        // one of the windows the one stored cast can have come through
        Player ai = setup(3);
        opponent(ai).setCounters(CounterEnumType.POISON, 9);
        SpellAbility cast = spell(ai);
        AssertJUnit.assertTrue("the dry run refused with the opponent at 9 poison",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
    }

    @Test
    public void theTriggerTakesTheLandSeen() {
        // a guard, green before the fix and after: the Forest on top is the only land in the top four; DigAi takes it
        // into our hand, and the proliferate's condition (nothing remembered) skips the proliferate
        Player ai = setup(3);
        Card bears = addCard("Grizzly Bears", ai);
        bears.setCounters(CounterEnumType.P1P1, 1);
        Card forest = createCard("Forest", ai);
        forest.setGameTimestamp(ai.getGame().getNextTimestamp());
        ai.getZone(ZoneType.Library).add(forest, 0);
        SpellAbility etb = etb(addCard(CARD, ai));
        etb.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(brains(ai).doTrigger(etb, true));
        AbilityUtils.resolve(etb);
        AssertJUnit.assertTrue("the Forest seen is not in our hand", ai.getCardsIn(ZoneType.Hand).contains(forest));
        AssertJUnit.assertEquals("a land was taken, yet the proliferate ran", 1,
                bears.getCounters(CounterEnumType.P1P1));
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // red before the fix (BadEtbEffects). Two Forests: G1 refuses {2}{G}, and the refusal adds nothing to
        // canPlaySa's draws
        Player ai = setup(2);
        AssertJUnit.assertFalse(SpecialCardAi.CommanderCastCeiling.affordable(ai, spell(ai)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void aFullSimulationSeatSkipsTheBlock() throws ReflectiveOperationException {
        // a guard: saSideEffects answered WillPlay before the dry run on a full_sim seat, in A too, and A went on to
        // canPayCost, which refuses two Forests for {2}{G}
        Player ai = setup(2);
        brains(ai).setUseSimulation(AIOption.USE_FULL_SIMULATION);
        long evaluation = canPlaySaDraws(ai);
        SpellAbility cast = spell(ai);
        long payBefore = MyRandom.callCount();
        AssertJUnit.assertFalse(ComputerUtilCost.canPayCost(cast, ai, false));
        long payment = MyRandom.callCount() - payBefore;
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai));
        AssertJUnit.assertEquals("the decline did not run canPayCost's path", evaluation + payment,
                MyRandom.callCount() - before);
    }

    @Test
    public void theScriptsProliferateLineCarriesAlways() {
        // the pin, red before the fix: the line CountersProliferateAi.chkDrawback reads (AILogic Always). An upstream
        // rewrite of the script that drops the hint fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertNull("the root dig carries an AILogic", etb.getParam("AILogic"));
        SpellAbility sub = etb.getSubAbility();
        AssertJUnit.assertNotNull(sub);
        AssertJUnit.assertEquals(ApiType.Proliferate, sub.getApi());
        AssertJUnit.assertEquals("Always", sub.getParam("AILogic"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(sub) instanceof CountersProliferateAi);
    }

    @Test
    public void grimAfflictionKeepsItsRating() {
        // a neighbour guard, green before the fix and after: an unhinted free Proliferate sub on a board with one
        // countered creature of ours still rates 1, under 30
        Player ai = setup(3);
        addCard("Grizzly Bears", ai).setCounters(CounterEnumType.P1P1, 1);
        Card grim = addCardToZone("Grim Affliction", ai, ZoneType.Hand);
        SpellAbility sa = grim.getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        SpellAbility sub = sa.getSubAbility();
        AssertJUnit.assertNotNull(sub);
        AssertJUnit.assertEquals(ApiType.Proliferate, sub.getApi());
        AssertJUnit.assertNull(sub.getParam("AILogic"));
        AssertJUnit.assertFalse(SpellApiToAi.Converter.get(sub).chkDrawback(ai, sub).willingToPlay());
    }

    @Test
    public void noLandSeenProliferatesOnlyOurSide() {
        // a guard, green before the fix and after: no land in the top four, so the proliferate runs; the chooser adds
        // to our countered creature and not to the opponent's, and never to our poison
        Player ai = setup(3);
        Player opp = opponent(ai);
        Card ours = addCard("Grizzly Bears", ai);
        ours.setCounters(CounterEnumType.P1P1, 1);
        Card theirs = addCard("Grizzly Bears", opp);
        theirs.setCounters(CounterEnumType.P1P1, 1);
        SpellAbility etb = etb(addCard(CARD, ai));
        etb.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(brains(ai).doTrigger(etb, true));
        AbilityUtils.resolve(etb);
        AssertJUnit.assertEquals("our creature was not proliferated", 2, ours.getCounters(CounterEnumType.P1P1));
        AssertJUnit.assertEquals("the opponent's creature was proliferated", 1,
                theirs.getCounters(CounterEnumType.P1P1));
        AssertJUnit.assertEquals(0, ai.getPoisonCounters());
    }

    @Test
    public void aiChoosesTheCastInOurMainTwo() {
        // red before the fix: canPlaySa's BadEtbEffects kept the cast out of the playable list
        Player ai = setup(3);
        Card host = spell(ai).getHostCard();
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("the AI chose nothing", plays);
        AssertJUnit.assertFalse("the AI chose nothing", plays.isEmpty());
        AssertJUnit.assertSame("the AI did not choose the cast first: " + plays, host, plays.get(0).getHostCard());
    }

    // ai: player 1 on the Default profile in its own Main 2, `forests` untapped Forests, the Vorrac in hand and a
    // library of six Grizzly Bears (no land among them)
    private Player setup(int forests) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < forests; i++) {
            addCard("Forest", ai);
        }
        for (int i = 0; i < 6; i++) {
            addCardToZone("Grizzly Bears", ai, ZoneType.Library);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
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
