package forge.ai;

import java.util.List;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.combat.Combat;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;

/**
 * Whirlpool Whelm (dead-card batch 5, row 39; precon:Political Puppets). The script's AI:RemoveDeck:All made the
 * instant a Flat MC-only play with no readmit row (AiController.isFlatMcOnlyPlay), and ClashAi.selectTarget's stock
 * pick (Springjack Knight's) aims at our own best creature, so it was never approved nor discovered. The fix readmits
 * the owner's own paid hand cast in two windows (SpecialCardAi.WhirlpoolWhelm), always aimed at an opposing creature:
 * an attacker of ours in an opponent's declare-attackers step (DEFEND), and in an opponent's end step before our turn a
 * creature that loses something for good by the bounce (END); ClashAi.checkApiLogic writes that target first and falls
 * through to the stock body outside the windows. Red before the fix: bouncesTheAttackerAfterTheAttack,
 * defendReadmitsAndAimsAtTheWurm, removesATokenAtTheirEndStep. The other cases are guards, green before and after.
 */
public class WhirlpoolWhelmCastTest extends AITest {
    private static final int LONG = 240_000;
    private static final String CARD = "Whirlpool Whelm";

    private Game game;
    private Player ai;
    private Player opp;

    private void setUp() {
        game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        ai = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
        fillLibrary(ai, 20);
        fillLibrary(opp, 20);
        addCards("Island", 2, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
    }

    /** Sets the phase of the turn of {@code turnOf}; the combat is set after the phase (devModeSet ends it). */
    private void at(final PhaseType phase, final Player turnOf, final Combat combat) {
        game.getPhaseHandler().devModeSet(phase, turnOf);
        if (combat != null) {
            game.getPhaseHandler().setCombat(combat);
        }
        game.getAction().checkStateEffects(true);
    }

    /** The AI's decision at that phase of the turn of {@code turnOf}, or null when it passes. */
    private SpellAbility nextPlaySa(final PhaseType phase, final Player turnOf, final Combat combat) {
        at(phase, turnOf, combat);
        final List<SpellAbility> chosen = ((PlayerControllerAi) ai.getController()).chooseSpellAbilityToPlay();
        return chosen == null || chosen.isEmpty() ? null : chosen.get(0);
    }

    private String nextPlay(final PhaseType phase, final Player turnOf, final Combat combat) {
        final SpellAbility sa = nextPlaySa(phase, turnOf, combat);
        return sa == null ? null : sa.getHostCard().getName();
    }

    private Card ready(final String name, final Player owner) {
        final Card c = addCardToZone(name, owner, ZoneType.Battlefield);
        c.setSickness(false);
        return c;
    }

    private SpellAbility whelm() {
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                final SpellAbility sa = c.getFirstSpellAbility();
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no " + CARD + " in hand");
        return null;
    }

    /** The opponent attacks us with {@code attacker}. */
    private Combat attack(final Card attacker) {
        final Combat combat = new Combat(opp);
        combat.addAttacker(attacker, ai);
        return combat;
    }

    // ------------------------------------------------------------------------------------------ DEFEND

    @Test(timeOut = LONG)
    public void bouncesTheAttackerAfterTheAttack() {
        // red before the fix: never approved (isFlatMcOnlyPlay), so the AI passes
        setUp();
        final Card bears = ready("Grizzly Bears", ai);
        final Card wurm = ready("Craw Wurm", opp);
        final SpellAbility play = nextPlaySa(PhaseType.COMBAT_DECLARE_ATTACKERS, opp, attack(wurm));
        AssertJUnit.assertNotNull("the AI passed with the Craw Wurm attacking", play);
        AssertJUnit.assertEquals(CARD, play.getHostCard().getName());
        AssertJUnit.assertSame("aimed at " + play.getTargets(), wurm, play.getTargets().getFirstTargetedCard());
        AssertJUnit.assertNotSame(bears, play.getTargets().getFirstTargetedCard());
    }

    @Test(timeOut = LONG)
    public void defendReadmitsAndAimsAtTheWurm() {
        // red before the fix: no readmit row, and the stock pick writes our own Grizzly Bears
        setUp();
        ready("Grizzly Bears", ai);
        final Card wurm = ready("Craw Wurm", opp);
        at(PhaseType.COMBAT_DECLARE_ATTACKERS, opp, attack(wurm));
        final SpellAbility sa = whelm();
        AssertJUnit.assertTrue("not readmitted", SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
        final long before = MyRandom.callCount();
        AssertJUnit.assertSame(wurm, SpecialCardAi.WhirlpoolWhelm.bestTarget(ai, sa));
        AssertJUnit.assertTrue(SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
        AssertJUnit.assertEquals("the rule drew", before, MyRandom.callCount());
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(sa).canPlayWithSubs(ai, sa).willingToPlay());
        AssertJUnit.assertSame("the written target", wurm, sa.getTargets().getFirstTargetedCard());
    }

    @Test(timeOut = LONG)
    public void defendRefusesACheapVanillaAttacker() {
        // the DEFEND window's mana-value floor: Isamaru, a {W} vanilla 2/2, clears the value floor but loses nothing to
        // the bounce and costs one mana to cast again, so the window admits no target and the row no cast
        setUp();
        ready("Grizzly Bears", ai);
        final Card isamaru = ready("Isamaru, Hound of Konda", opp);
        at(PhaseType.COMBAT_DECLARE_ATTACKERS, opp, attack(isamaru));
        AssertJUnit.assertTrue("Isamaru is under the value floor",
                ComputerUtilCard.evaluateCreature(isamaru) >= SpecialCardAi.WhirlpoolWhelm.ATTACKER_FLOOR);
        AssertJUnit.assertEquals(1, isamaru.getCMC());
        AssertJUnit.assertFalse(BounceValue.losesSomething(ai, isamaru));
        AssertJUnit.assertNull(SpecialCardAi.WhirlpoolWhelm.bestTarget(ai, whelm()));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, whelm()));
    }

    // ------------------------------------------------------------------------------------------ END

    @Test(timeOut = LONG)
    public void removesATokenAtTheirEndStep() {
        // red before the fix: the AI passes
        setUp();
        final Card zombie = addToken("b_2_2_zombie", opp);
        final SpellAbility play = nextPlaySa(PhaseType.END_OF_TURN, opp, null);
        AssertJUnit.assertNotNull("the AI passed with their Zombie token on the battlefield", play);
        AssertJUnit.assertEquals(CARD, play.getHostCard().getName());
        AssertJUnit.assertSame("aimed at " + play.getTargets(), zombie, play.getTargets().getFirstTargetedCard());
    }

    @Test(timeOut = LONG)
    public void holdsForAPlainCreatureAtTheEndStep() {
        setUp();
        ready("Grizzly Bears", opp);
        at(PhaseType.END_OF_TURN, opp, null);
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, whelm()));
    }

    @Test(timeOut = LONG)
    public void neverOnOurOwnTurn() {
        setUp();
        addToken("b_2_2_zombie", opp);
        at(PhaseType.END_OF_TURN, ai, null);
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, whelm()));
        AssertJUnit.assertNull(SpecialCardAi.WhirlpoolWhelm.bestTarget(ai, whelm()));
    }

    @Test(timeOut = LONG)
    public void neverAtOurOwnCreature() {
        setUp();
        ready("Grizzly Bears", ai);
        addToken("b_2_2_zombie", ai);
        at(PhaseType.END_OF_TURN, opp, null);
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, whelm()));
        final String play = nextPlay(PhaseType.END_OF_TURN, opp, null);
        AssertJUnit.assertNull("the AI chose " + play, play);
    }

    @Test(timeOut = LONG)
    public void ourPacifismAtTheirEndStep() {
        setUp();
        final Card wurm = ready("Craw Wurm", opp);
        addCard("Pacifism", ai).attachToEntity(wurm, null);
        final String play = nextPlay(PhaseType.END_OF_TURN, opp, null);
        AssertJUnit.assertNull("the AI chose " + play, play);
        AssertJUnit.assertNull(SpecialCardAi.WhirlpoolWhelm.bestTarget(ai, whelm()));
    }

    @Test(timeOut = LONG)
    public void ourPacifismBesideTheirAuraAtTheirEndStep() {
        setUp();
        final Card wurm = ready("Craw Wurm", opp);
        addCard("Pacifism", ai).attachToEntity(wurm, null);
        addCard("Rancor", opp).attachToEntity(wurm, null);
        at(PhaseType.END_OF_TURN, opp, null);
        AssertJUnit.assertTrue("their Rancor makes the bounce lose something", BounceValue.losesSomething(ai, wurm));
        AssertJUnit.assertNull(SpecialCardAi.WhirlpoolWhelm.bestTarget(ai, whelm()));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, whelm()));
    }

    @Test(timeOut = LONG)
    public void etbCreatureWithCounterAtTheirEndStep() {
        setUp();
        final Card mulldrifter = ready("Mulldrifter", opp);
        mulldrifter.addCounterInternal(CounterEnumType.P1P1, 1, opp, false, null, null);
        at(PhaseType.END_OF_TURN, opp, null);
        AssertJUnit.assertTrue(BounceValue.losesSomething(ai, mulldrifter));
        AssertJUnit.assertTrue(BounceValue.entersWithValue(mulldrifter));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, whelm()));
    }

    // ------------------------------------------------------------------------------------------ neighbours

    @Test(timeOut = LONG)
    public void springjackKnightUnchanged() {
        // Springjack Knight's clash is an attack trigger (doTriggerNoCost), never checkApiLogic: still our best creature
        setUp();
        final Card knight = ready("Springjack Knight", ai);
        final Card ourWurm = ready("Craw Wurm", ai);
        ready("Grizzly Bears", opp);
        SpellAbility clash = null;
        for (final Trigger t : knight.getTriggers()) {
            if (t.getMode() == TriggerType.Attacks) {
                clash = t.ensureAbility();
            }
        }
        AssertJUnit.assertNotNull("no attack trigger on the Knight", clash);
        clash.setActivatingPlayer(ai);
        at(PhaseType.COMBAT_DECLARE_ATTACKERS, ai, null);
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(clash).doTrigger(ai, clash, false));
        AssertJUnit.assertSame(ourWurm, clash.getTargets().getFirstTargetedCard());
    }

    @Test
    public void scriptKeepsTheRemoveDeckHint() {
        // the pin of whirlpool_whelm.txt's AI:RemoveDeck:All: the readmit row is the card's only way in, and an
        // upstream drop of the hint would hand the hand cast to the route and the stock heuristics unpinned
        final Game g = initAndCreateGame();
        final Card c = createCard(CARD, g.getPlayers().get(1));
        AssertJUnit.assertTrue(ComputerUtilCard.isCardRemAIDeck(c));
    }
}
