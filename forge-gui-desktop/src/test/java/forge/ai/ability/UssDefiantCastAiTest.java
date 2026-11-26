package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Random;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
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
 * U.S.S. Defiant, Mirror Migrant (dead-card batch 5, row 38). AiController.checkETBEffectsPreparedCard dry-runs its
 * enters trigger, a targeted DB$ Phases (TargetMin 0, TargetMax 1, Defined Self and Targeted), and
 * PhasesAi.doTriggerNoCost answered the non-mandatory ask CantPlayAi through the phasesPrefTargeting stub, so canPlaySa
 * vetoed every cast (BadEtbEffects at saSideEffects). The fix judges two windows in PermanentNoncreatureAi.canPlay
 * (SpecialCardAi.UssDefiantMirrorMigrant.considerCast): an opponent's item on top of the stack that threatens a
 * creature of ours (the save), and the end step after which our own turn comes, empty stack (the free window);
 * elsewhere AnotherTime, and CantAfford when honest mana does not cover {2}. canPlaySa collapses every handler decline
 * into CantPlayAi (AiController.canPlaySa, `if (!canPlay)`), so the declines are asserted as CantPlayAi there and by
 * their reason on considerCast. The trigger, at the dry run and at stack time alike, takes the save target or none
 * (PhasesAi.doTriggerNoCost, a name-gated hook). The seat plays the Default profile, as the stored games do.
 * Guards, green before the fix and after: the free window's stack-time trigger takes no target (the stock mandatory
 * path took none either), our own Main 1 keeps PermanentAi's Main-2 wait even for a save, and Guardian of Faith's
 * trigger keeps its own AILogic Always path.
 */
public class UssDefiantCastAiTest extends AITest {

    private static final String CARD = "U.S.S. Defiant, Mirror Migrant";

    @Test
    public void castsInTheEndStepBeforeOurTurn() {
        // red before the fix: canPlaySa answered BadEtbEffects here
        Player ai = setup(2);
        opponentsEndStep(ai);
        SpellAbility cast = spell(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(cast));
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the trigger",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void waitsInOurMainTwo() {
        // red before the fix: BadEtbEffects; both answers are "no cast", the reason is the window's
        Player ai = setup(2);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai)));
        AssertJUnit.assertEquals(AiPlayDecision.AnotherTime,
                SpecialCardAi.UssDefiantMirrorMigrant.considerCast(ai, spell(ai)).decision());
    }

    @Test
    public void waitsInOurOwnEndStep() {
        // the free window's "our turn comes next": in our own end step the opponent's turn follows, so with an empty
        // stack and nothing threatened the ship waits
        Player ai = setup(2);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, ai);
        AssertJUnit.assertNotSame(ai, ai.getGame().getPhaseHandler().getNextTurn());
        AssertJUnit.assertTrue(ai.getGame().getStack().isEmpty());
        AssertJUnit.assertEquals(AiPlayDecision.AnotherTime,
                SpecialCardAi.UssDefiantMirrorMigrant.considerCast(ai, spell(ai)).decision());
        AssertJUnit.assertNotSame(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));
    }

    @Test
    public void savesOurCreatureFromMurder() {
        // red before the fix: BadEtbEffects. The opponent's Murder at our Serra Angel, on their turn
        Player ai = setup(2);
        Player opp = opponent(ai);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, opp);
        Card angel = addCard("Serra Angel", ai);
        murder(opp, angel);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay,
                SpecialCardAi.UssDefiantMirrorMigrant.considerCast(ai, spell(ai)).decision());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));

        SpellAbility trigger = etb(spell(ai).getHostCard());
        trigger.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(brains(ai).doTrigger(trigger, true));
        AssertJUnit.assertEquals(1, trigger.getTargets().size());
        AssertJUnit.assertSame(angel, trigger.getTargets().getFirstTargetedCard());
    }

    @Test
    public void ignoresOurOwnSpellOnTheStack() {
        // a guard on whose item counts: our own Murder at our own Serra Angel is no threat to answer
        Player ai = setup(2);
        Player opp = opponent(ai);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, opp);
        Card angel = addCard("Serra Angel", ai);
        murder(ai, angel);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai)));
        AssertJUnit.assertEquals(AiPlayDecision.AnotherTime,
                SpecialCardAi.UssDefiantMirrorMigrant.considerCast(ai, spell(ai)).decision());
    }

    @Test
    public void cannotPayDeclinesBeforeCanPayCost() throws ReflectiveOperationException {
        // one Island in the free window: G2 refuses {2}, drawing nothing, and the whole cast evaluation draws no more
        // than canPlaySa's own
        Player ai = setup(1);
        opponentsEndStep(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford,
                SpecialCardAi.UssDefiantMirrorMigrant.considerCast(ai, spell(ai)).decision());
        AssertJUnit.assertEquals("considerCast drew", before, MyRandom.callCount());
        long evaluation = canPlaySaDraws(ai, AiPlayDecision.CantPlayAi);
        before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai));
        AssertJUnit.assertEquals("the decline drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void guardianOfFaithKeepsItsPath() {
        // a neighbour pin, green before the fix and after: the same Phases enters-trigger shape with its own AILogic
        // Always passes the dry run, and the mandatory stock path leaves it zero targets
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCard("Serra Angel", ai);
        moveToMain2(game, ai);
        SpellAbility trigger = etb(addCardToZone("Guardian of Faith", ai, ZoneType.Hand));
        trigger.setActivatingPlayer(ai);
        AssertJUnit.assertEquals(ApiType.Phases, trigger.getApi());
        AssertJUnit.assertEquals("Always", trigger.getParam("AILogic"));
        AssertJUnit.assertTrue(brains(ai).doTrigger(trigger, false));
        trigger.resetTargets();
        AssertJUnit.assertTrue(brains(ai).doTrigger(trigger, true));
        AssertJUnit.assertEquals(0, trigger.getTargets().size());
    }

    @Test
    public void castsAtTheOpponentsEndStepAsTheRealChoice() {
        // red before the fix: no ship cast is ever chosen. The decision the priority pass makes, in the free window
        Player ai = setup(2);
        opponentsEndStep(ai);
        Card ship = spell(ai).getHostCard();
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("no play at the opponent's end step", plays);
        AssertJUnit.assertFalse("no play at the opponent's end step", plays.isEmpty());
        AssertJUnit.assertSame(ship, plays.get(0).getHostCard());
        AssertJUnit.assertTrue(plays.get(0).isSpell());

        // the same board in our own Main 2: no ship cast
        Player ours = setup(2);
        Card ourShip = spell(ours).getHostCard();
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> main2 = brains(ours).chooseSpellAbilityToPlay();
        AssertJUnit.assertTrue("the ship was cast in our Main 2: " + main2,
                main2 == null || main2.stream().noneMatch(p -> p.getHostCard() == ourShip));
    }

    @Test
    public void theFreeWindowTriggerTakesNoTarget() {
        // a guard: with an empty stack nothing of ours is threatened, so the trigger phases out the ship alone
        Player ai = setup(2);
        addCard("Serra Angel", ai);
        opponentsEndStep(ai);
        SpellAbility trigger = etb(spell(ai).getHostCard());
        trigger.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(brains(ai).doTrigger(trigger, true));
        AssertJUnit.assertEquals(0, trigger.getTargets().size());
    }

    @Test
    public void ourMainOneKeepsTheMainTwoWaitEvenForASave() {
        // a guard, the accepted residual: considerCast approves the save, then PermanentAi.checkPhaseRestrictions holds
        // the permanent for our Main 2
        Player ai = setup(2);
        Player opp = opponent(ai);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        Card angel = addCard("Serra Angel", ai);
        murder(opp, angel);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay,
                SpecialCardAi.UssDefiantMirrorMigrant.considerCast(ai, spell(ai)).decision());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai)));
    }

    // ai: player 1 on the Default profile in its own Main 2, `islands` untapped Islands and the ship in hand
    private Player setup(int islands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < islands; i++) {
            addCard("Island", ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    // the opponent's end step: our turn comes next, the stack is empty
    private static void opponentsEndStep(Player ai) {
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opponent(ai));
        AssertJUnit.assertSame(ai, ai.getGame().getPhaseHandler().getNextTurn());
        AssertJUnit.assertTrue(ai.getGame().getStack().isEmpty());
    }

    // `caster`'s Murder at `victim`, on top of the stack
    private void murder(Player caster, Card victim) {
        SpellAbility murder = addCardToZone("Murder", caster, ZoneType.Hand).getFirstSpellAbility();
        murder.setActivatingPlayer(caster);
        murder.getTargets().add(victim);
        caster.getGame().getStack().add(murder);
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

    // canPlaySa's draws for the ship's cast, with the host's castSA set first as canPlayAndPayFor sets it before its
    // canPlaySa, so the baseline is the same evaluation
    private static long canPlaySaDraws(Player ai, AiPlayDecision expected) {
        SpellAbility sa = spell(ai);
        Card host = sa.getHostCard();
        host.setCastSA(sa);
        try {
            long before = MyRandom.callCount();
            AssertJUnit.assertEquals(expected, brains(ai).canPlaySa(sa));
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
