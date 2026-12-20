package forge.ai.ability;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;

import forge.ai.AiAbilityDecision;
import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpellApiToAi;
import forge.ai.simulation.LegalityGuard;
import forge.game.Game;
import forge.game.ability.ApiType;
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
 * Shield Broker (dead-card batch 6, row 1). Its enters trigger puts a shield counter on target noncommander creature
 * we don't control and steals it while the counter stays. The cast was refused in AiController.saSideEffects: with a
 * legal target checkETBEffectsPreparedCard's dry run reached CountersPutAi.doTriggerNoCost, whose non-curse targeting
 * keeps only the AI's own creatures, found none (every legal target is YouDontCtrl) and refused (BadEtbEffects). The
 * fix: a name, counter-type and targeting hook at the top of CountersPutAi.doTriggerNoCost to
 * SpecialCardAi.ShieldBroker.chooseTarget (the best opposing creature, a warded one only when nothing else is legal),
 * and the RNG-free cast ceiling in AiController.canPlayAndPayForFace (G1 plus Anikthea's colour check), drawing nothing
 * beyond canPlaySa's own draws. The seat plays the Default profile, as the stored games do. Guards, green before the
 * fix and after: with no opposing creature LegalityGuard.etbWithoutTarget still vetoes the cast, and Hunter of
 * Eyeblights (the same enters shape with a +1/+1 counter) keeps its dry-run refusal. SpecialCardAi.ShieldBroker is
 * reached by reflection, so the class compiles on the unfixed code and every red case runs red there.
 */
public class ShieldBrokerCastAiTest extends AITest {

    private static final String CARD = "Shield Broker";
    private static final String HELPER = "forge.ai.SpecialCardAi$ShieldBroker";

    @Test
    public void castsWithAnOpposingCreature() throws ReflectiveOperationException {
        // red before the fix: the dry run's non-curse targeting kept only our own creatures, BadEtbEffects
        Player ai = setup(CARD, "Island", 5);
        addCard("Grizzly Bears", opponent(ai));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theEtbDryRunApprovesAndDrawsNothing() {
        // red before the fix: the dry run refused (CountersPutAi.doTriggerNoCost's CantPlayAi, no target chosen)
        Player ai = setup(CARD, "Island", 5);
        addCard("Grizzly Bears", opponent(ai));
        SpellAbility cast = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the steal",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void chooserTakesTheBestOpposingCreature() throws ReflectiveOperationException {
        // red before the fix: no SpecialCardAi.ShieldBroker
        Player ai = setup(CARD, "Island", 5);
        addCard("Grizzly Bears", opponent(ai));
        Card angel = addCard("Serra Angel", opponent(ai));
        SpellAbility etb = brokersEtb(ai);
        AiAbilityDecision decision = chooseTarget(ai, etb, true);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, decision.decision());
        AssertJUnit.assertEquals(1, etb.getTargets().size());
        AssertJUnit.assertSame(angel, etb.getTargets().getFirstTargetedCard());
    }

    @Test
    public void chooserSkipsAWardedCreature() throws ReflectiveOperationException {
        // red before the fix: no SpecialCardAi.ShieldBroker. Ward would counter the trigger: the Bears over the
        // bigger Kappa Cannoneer; with the Cannoneer alone, the Cannoneer
        Player ai = setup(CARD, "Island", 5);
        addCard("Kappa Cannoneer", opponent(ai));
        Card bears = addCard("Grizzly Bears", opponent(ai));
        SpellAbility etb = brokersEtb(ai);
        AssertJUnit.assertTrue(chooseTarget(ai, etb, true).willingToPlay());
        AssertJUnit.assertEquals(1, etb.getTargets().size());
        AssertJUnit.assertSame(bears, etb.getTargets().getFirstTargetedCard());

        Player alone = setup(CARD, "Island", 5);
        Card kappa = addCard("Kappa Cannoneer", opponent(alone));
        SpellAbility etb2 = brokersEtb(alone);
        AssertJUnit.assertTrue(chooseTarget(alone, etb2, true).willingToPlay());
        AssertJUnit.assertEquals(1, etb2.getTargets().size());
        AssertJUnit.assertSame(kappa, etb2.getTargets().getFirstTargetedCard());
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // red before the fix (BadEtbEffects): four Islands make four, G1 refuses {3}{U}{U}, and the refusal adds
        // nothing to canPlaySa's draws
        Player ai = setup(CARD, "Island", 4);
        addCard("Grizzly Bears", opponent(ai));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
        AssertJUnit.assertFalse(castAffordable(ai, spell(ai, CARD)));
    }

    @Test
    public void aiChoosesTheCastInMainTwo() {
        // red before the fix: BadEtbEffects kept Shield Broker out of the candidates
        Player ai = setup(CARD, "Island", 5);
        ai.addLandPlayedThisTurn();
        addCard("Grizzly Bears", opponent(ai));
        AssertJUnit.assertNotNull(chosenCast(ai, CARD));
    }

    @Test
    public void emptyBoardKeepsTheNoTargetVeto() {
        // a guard, green before the fix and after: with no opposing creature etbWithoutTarget still refuses
        Player ai = setup(CARD, "Island", 5);
        AssertJUnit.assertTrue(opponent(ai).getCreaturesInPlay().isEmpty());
        SpellAbility cast = spell(ai, CARD);
        AssertJUnit.assertTrue(LegalityGuard.etbWithoutTarget(ai, cast.getHostCard()));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(cast));
    }

    @Test
    public void hunterOfEyeblightsKeepsItsVeto() {
        // a guard, green before the fix and after: the same enters shape with a +1/+1 counter keeps the stock lines
        String hunter = "Hunter of Eyeblights";
        Player ai = setup(hunter, "Swamp", 5);
        addCard("Grizzly Bears", opponent(ai));
        SpellAbility cast = spell(ai, hunter);
        AssertJUnit.assertFalse("Hunter of Eyeblights' dry run approved",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
    }

    @Test
    public void theScriptsTriggerKeepsItsShape() {
        // the shape the hook reads (a targeted PutCounter of SHIELD counters): an upstream rewrite of the script that
        // changes it fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertEquals(ApiType.PutCounter, etb.getApi());
        AssertJUnit.assertEquals("SHIELD", etb.getParam("CounterType"));
        AssertJUnit.assertTrue(etb.usesTargeting());
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(etb) instanceof CountersPutAi);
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

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    // the AI's chosen play for this priority when it is the named card's cast, else null
    private static SpellAbility chosenCast(Player ai, String name) {
        List<SpellAbility> plays = ai.getController().chooseSpellAbilityToPlay();
        if (plays == null) {
            return null;
        }
        for (SpellAbility sa : plays) {
            if (sa.isSpell() && sa.getHostCard() != null && name.equals(sa.getHostCard().getName())) {
                return sa;
            }
        }
        return null;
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

    // the enters ability of a Shield Broker on our battlefield, its activating player set, as the stack-time call sees it
    private SpellAbility brokersEtb(Player ai) {
        SpellAbility etb = etb(addCard(CARD, ai));
        etb.setActivatingPlayer(ai);
        return etb;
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

    private static AiAbilityDecision chooseTarget(Player ai, SpellAbility sa, boolean mandatory)
            throws ReflectiveOperationException {
        return (AiAbilityDecision) helper("chooseTarget", new Class<?>[] {Player.class, SpellAbility.class,
                boolean.class}, ai, sa, mandatory);
    }

    private static boolean castAffordable(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        return (Boolean) helper("castAffordable", new Class<?>[] {Player.class, SpellAbility.class}, ai, sa);
    }

    // SpecialCardAi.ShieldBroker's public static methods, by reflection (see the class comment)
    private static Object helper(String name, Class<?>[] types, Object... args) throws ReflectiveOperationException {
        Method m = Class.forName(HELPER).getMethod(name, types);
        try {
            return m.invoke(null, args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException) {
                throw (RuntimeException) e.getCause();
            }
            throw e;
        }
    }
}
