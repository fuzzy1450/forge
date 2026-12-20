package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiAbilityDecision;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Ravener (dead-card batch 6, row 16). "{X}{G}{U} Creature, Flash, Ravenous. When Ravener enters, target creature
 * attacks target opponent this turn if able." The enters trigger is a TargetOnly (the creature) with an Effect sub (the
 * opponent). AiController.checkETBEffectsPreparedCard dry-runs it non-mandatory: TargetOnlyAi.generic aimed it at our
 * own best creature and the Effect sub met SpellAbilityAi.chkDrawback's inherited default, which refuses every
 * targeted sub, so canPlaySa answered BadEtbEffects but in the creature rescue (no creature anywhere, our life in
 * danger). The fix: SpecialCardAi.Ravener, reached from TargetOnlyAi.doTriggerNoCost (an opponent's creature, else
 * Ravener itself, never another creature of ours; the cast's dry run approves) and from a new EffectAi.chkDrawback (an
 * opponent, one other than the creature's controller when there is one). Both hooks are keyed on the host's rules name
 * and draw nothing. The seat plays the Default profile, as the stored games do. Guards, green before the fix and after:
 * an X of 0 is still refused inside PermanentAi.checkApiLogic, and Dulcet Sirens (the same TargetOnly + Effect shape on
 * an activated ability) keeps the inherited drawback refusal.
 */
public class RavenerCastAiTest extends AITest {

    private static final String CARD = "Ravener";

    @Test
    public void castsInOurMainTwo() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects (the Effect sub's inherited chkDrawback)
        Player ai = setup(true, 3, 2);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theEtbDryRunApproves() {
        // red before the fix: the dry run refused the enters trigger
        Player ai = setup(true, 3, 2);
        SpellAbility cast = spell(ai, CARD);
        AssertJUnit.assertTrue("the dry run refused the enters trigger",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
    }

    @Test
    public void castsOnTheOpponentsTurn() {
        // red before the fix: BadEtbEffects on the opponent's turn too (the flash rule passes there)
        Player ai = setup(true, 3, 2);
        Game game = ai.getGame();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opponent(ai));
        AssertJUnit.assertTrue(game.getStack().isEmpty());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void aimsAtTheOpponentsCreature() {
        // red before the fix: generic aimed the non-hostile choice at our Craw Wurm and the sub was left without a target
        Player ai = setup(false, 3, 2);
        Card ravener = addCard(CARD, ai);
        ravener.setCounters(CounterEnumType.P1P1, 2);
        addCard("Craw Wurm", ai).setSickness(false);
        Card bears = addCard("Grizzly Bears", opponent(ai));
        SpellAbility t = triggerCopy(ai, ravener);
        AiAbilityDecision decision = SpellApiToAi.Converter.get(t).doTriggerNoCostWithSubs(ai, t, true);
        AssertJUnit.assertTrue("the trigger was refused: " + decision.decision(), decision.willingToPlay());
        AssertJUnit.assertSame(bears, t.getTargets().getFirstTargetedCard());
        AssertJUnit.assertSame(opponent(ai), t.getSubAbility().getTargets().getFirstTargetedPlayer());
    }

    @Test
    public void aimsAtItselfWithNoOpposingCreature() {
        // red before the fix: generic aimed the non-hostile choice at our Craw Wurm
        Player ai = setup(false, 3, 2);
        Card ravener = addCard(CARD, ai);
        ravener.setCounters(CounterEnumType.P1P1, 2);
        addCard("Craw Wurm", ai).setSickness(false);
        AssertJUnit.assertTrue(opponent(ai).getCreaturesInPlay().isEmpty());
        SpellAbility t = triggerCopy(ai, ravener);
        AiAbilityDecision decision = SpellApiToAi.Converter.get(t).doTriggerNoCostWithSubs(ai, t, true);
        AssertJUnit.assertTrue("the trigger was refused: " + decision.decision(), decision.willingToPlay());
        AssertJUnit.assertSame(ravener, t.getTargets().getFirstTargetedCard());
        AssertJUnit.assertSame(opponent(ai), t.getSubAbility().getTargets().getFirstTargetedPlayer());
    }

    @Test
    public void refusesXOfZero() {
        // a guard, green before the fix and after: one Forest and one Island leave X at 0, CantAffordX inside
        // PermanentAi.checkApiLogic, which canPlaySa answers as CantPlayAi
        Player ai = setup(true, 1, 1);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void dulcetSirensKeepsTheDefaultDrawback() {
        // a guard, green before the fix and after: the same TargetOnly + Effect shape on an activated ability of
        // another card takes the inherited chkDrawback, which refuses a targeted sub with a candidate (the opponent)
        Player ai = setup(true, 3, 2);
        Card sirens = addCard("Dulcet Sirens", ai);
        SpellAbility root = null;
        for (SpellAbility sa : sirens.getSpellAbilities()) {
            if (sa.getApi() == ApiType.TargetOnly) {
                root = sa;
            }
        }
        AssertJUnit.assertNotNull("no TargetOnly ability on Dulcet Sirens", root);
        root.setActivatingPlayer(ai);
        AbilitySub sub = root.getSubAbility();
        AssertJUnit.assertNotNull(sub);
        AssertJUnit.assertEquals(ApiType.Effect, sub.getApi());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, SpellApiToAi.Converter.get(sub).chkDrawback(ai, sub).decision());
        AssertJUnit.assertFalse(SpecialCardAi.Ravener.isEtbEffect(sub));
    }

    @Test
    public void theScriptsShapeIsPinned() {
        // the lines the fix reads: an upstream rewrite of the script fails here, by name, instead of turning the fix
        // off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etbTrigger(createCard(CARD, p)).ensureAbility();
        AssertJUnit.assertEquals(ApiType.TargetOnly, etb.getApi());
        AssertJUnit.assertNull(etb.getParam("AILogic"));
        AssertJUnit.assertEquals("Creature", etb.getParam("ValidTgts"));
        AbilitySub sub = etb.getSubAbility();
        AssertJUnit.assertNotNull(sub);
        AssertJUnit.assertEquals(ApiType.Effect, sub.getApi());
        AssertJUnit.assertEquals("Opponent", sub.getParam("ValidTgts"));
    }

    @Test
    public void theKeysReadTheScriptsShape() {
        // red before the fix (against the empty shell): the keys of SpecialCardAi.Ravener match the trigger and its sub
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etbTrigger(createCard(CARD, p)).ensureAbility();
        AssertJUnit.assertTrue(SpecialCardAi.Ravener.isEtbChoice(etb));
        AssertJUnit.assertTrue(SpecialCardAi.Ravener.isEtbEffect(etb.getSubAbility()));
    }

    @Test
    public void choosesTheCastInOurMainTwo() {
        // red before the fix: BadEtbEffects kept Ravener out of the candidates
        Player ai = setup(true, 3, 2);
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("nothing chosen", plays);
        AssertJUnit.assertFalse("nothing chosen", plays.isEmpty());
        AssertJUnit.assertEquals(CARD, plays.get(0).getHostCard().getName());
    }

    // ai: player 1 on the Default profile in its own Main 2, `forests` Forests and `islands` Islands untapped, Ravener
    // in hand, five Islands in its library; with `bears`, the opponent controls a Grizzly Bears
    private Player setup(boolean bears, int forests, int islands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < forests; i++) {
            addCard("Forest", ai);
        }
        for (int i = 0; i < islands; i++) {
            addCard("Island", ai);
        }
        for (int i = 0; i < 5; i++) {
            addCardToZone("Island", ai, ZoneType.Library);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        if (bears) {
            addCard("Grizzly Bears", opponent(ai));
        }
        moveToMain2(game, ai);
        return ai;
    }

    private static Player opponent(Player ai) {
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

    // the card's enters trigger whose ability is the TargetOnly (Ravenous adds an enters draw trigger beside it)
    private static Trigger etbTrigger(Card card) {
        Trigger found = null;
        for (Trigger t : card.getTriggers()) {
            if (t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Destination"))
                    && t.ensureAbility() != null && t.ensureAbility().getApi() == ApiType.TargetOnly) {
                AssertJUnit.assertNull("more than one TargetOnly enters trigger on " + card, found);
                found = t;
            }
        }
        AssertJUnit.assertNotNull("no TargetOnly enters trigger on " + card, found);
        return found;
    }

    // the trigger's ability as the stack-time call sees it: copied with the activator, its trigger set
    private static SpellAbility triggerCopy(Player ai, Card ravener) {
        Trigger trigger = etbTrigger(ravener);
        SpellAbility t = trigger.ensureAbility().copy(ai);
        t.setTrigger(trigger);
        return t;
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
