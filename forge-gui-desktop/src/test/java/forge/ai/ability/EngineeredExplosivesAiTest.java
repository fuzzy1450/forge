package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.ComputerUtilCard;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.simulation.GameSimulator;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Engineered Explosives (dead-card batch 5, row 29). {X} artifact with Sunburst and "{2}, Sacrifice: destroy each
 * nonland permanent with mana value equal to the number of charge counters on it"; the script keeps AI:RemoveDeck:All.
 * Stock, Card.hasConverge is true for Sunburst, so PermanentAi's converge loop chose X as the most colours the payment
 * can spend whatever they would destroy (X = 1 in a deck with a coloured source), and DestroyAllAi's doMassRemovalLogic
 * judged the activation. SpecialCardAi.EngineeredExplosives chooses X from the board instead (the mana value whose
 * opposing nonland permanents outweigh ours by the cast floors, with the cast and its {2} both payable now, n >= 1 only
 * when the test payment spends n colours and no counter replacement is out) and judges the activation on the real
 * charge counters. The seat is player 1 on the Default profile in its own Main 2, as the stored games play it.
 * Red before the fix (the class present, none of its three hooks): castsForXZeroAgainstOpposingTokens,
 * refusesAnXOneThatOnlyColourlessWouldPay, holdsWhenItsOwnBoardLosesAsMuch, holdsWithoutTheActivationMana,
 * holdsXOneUnderDoublingSeason, aDeclineAfterAWillPlayClearsX and activatesWhenTheVictimsAreWorthIt. The walk-level
 * cases are in
 * forge.ai.simulation.EngineeredExplosivesWalkTest. The rest are value checks and guards, green before and after.
 */
public class EngineeredExplosivesAiTest extends AITest {

    private static final String CARD = "Engineered Explosives";
    private static final String SOLDIER = "w_1_1_soldier";
    private static final String[] ONE_DROPS = {"Sol Ring", "Llanowar Elves", "Birds of Paradise", "Elvish Mystic"};

    @Test
    public void castsForXZeroAgainstOpposingTokens() throws ReflectiveOperationException {
        // red before: the stock converge loop answers WillPlay with X = 1 (one blue spent), the mana value the tokens
        // do not have
        Player ai = setup("Island", 3);
        Player opp = opponent(ai);
        addTokens(SOLDIER, 4, opp);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertEquals(Integer.valueOf(0), sa.getXManaCostPaid());

        Game game = ai.getGame();
        AssertJUnit.assertTrue("the cast was not played", ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        GameSimulator.resolveStack(game, opp);
        Card ee = battlefieldCard(ai, CARD);
        AssertJUnit.assertNotNull("EE did not enter:\n" + gameStateToString(game), ee);
        AssertJUnit.assertEquals(0, ee.getCounters(CounterEnumType.CHARGE));
    }

    @Test
    public void castsForXOneAgainstOpposingOneDrops() throws ReflectiveOperationException {
        // a value check (green before too: the stock loop also says X = 1 here); the decision-level red case is the
        // walk's, EngineeredExplosivesWalkTest.theWalkApprovesTheCastAgainstOpposingOneDrops
        Player ai = oneDropsBoard("Island", 4);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertEquals(Integer.valueOf(1), sa.getXManaCostPaid());

        Game game = ai.getGame();
        AssertJUnit.assertTrue("the cast was not played", ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        GameSimulator.resolveStack(game, opponent(ai));
        Card ee = battlefieldCard(ai, CARD);
        AssertJUnit.assertNotNull("EE did not enter:\n" + gameStateToString(game), ee);
        AssertJUnit.assertEquals(1, ee.getCounters(CounterEnumType.CHARGE));
    }

    @Test
    public void refusesAnXOneThatOnlyColourlessWouldPay() throws ReflectiveOperationException {
        // red before: the stock loop answers WillPlay. A Sol Ring and two Wastes make no colour: X = 1 is no candidate,
        // X = 0 has no victims, and the decline itself draws nothing
        Player ai = setup("Wastes", 2);
        addCard("Sol Ring", ai);
        Player opp = opponent(ai);
        for (String name : ONE_DROPS) {
            addCard(name, opp);
        }
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi,
                SpecialCardAi.EngineeredExplosives.considerCast(ai, sa).decision());
        AssertJUnit.assertEquals("the decline drew", before, MyRandom.callCount());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertNull(sa.getXManaCostPaid());
    }

    @Test
    public void holdsWhenItsOwnBoardLosesAsMuch() throws ReflectiveOperationException {
        // red before: the stock loop answers WillPlay with X = 1. Our own one-drops mirror theirs: no net gain
        Player ai = oneDropsBoard("Island", 4);
        for (String name : ONE_DROPS) {
            addCard(name, ai);
        }
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertNull(sa.getXManaCostPaid());
    }

    @Test
    public void holdsWithoutTheActivationMana() throws ReflectiveOperationException {
        // red before: the stock loop answers WillPlay with X = 1. One Island pays the cast but not X = 0 and the {2}
        Player ai = setup("Island", 1);
        addTokens(SOLDIER, 4, opponent(ai));
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertNull(sa.getXManaCostPaid());
    }

    @Test
    public void holdsXOneUnderDoublingSeason() throws ReflectiveOperationException {
        // red before: the stock loop answers WillPlay with X = 1, and the EE would enter with two counters. Our
        // Doubling Season doubles Sunburst's counters: X = 1 is no candidate, and nothing of theirs has mana value 0
        Player ai = oneDropsBoard("Island", 4);
        addCard("Doubling Season", ai);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertNull(sa.getXManaCostPaid());
    }

    @Test
    public void aDeclineAfterAWillPlayClearsX() throws ReflectiveOperationException {
        // red before: the stock loop says WillPlay again with X left at 1. The one-drops leave, and the second consult
        // declines with X cleared
        Player ai = oneDropsBoard("Island", 4);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertEquals(Integer.valueOf(1), sa.getXManaCostPaid());
        Player opp = opponent(ai);
        for (Card c : new ArrayList<>(opp.getCardsIn(ZoneType.Battlefield))) {
            if (!c.isLand()) {
                opp.getZone(ZoneType.Battlefield).remove(c);
            }
        }
        settle(ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertNull(sa.getXManaCostPaid());
    }

    @Test
    public void activatesWhenTheVictimsAreWorthIt() throws ReflectiveOperationException {
        // red before: stock DestroyAllAi.doMassRemovalLogic answered CantPlayAi on this board (the verification expected
        // it to be green before; the red run says otherwise). The decision-level case is the walk's,
        // EngineeredExplosivesWalkTest.theWalkApprovesTheActivationAgainstOpposingTokens
        Player ai = eeOnTheBattlefield(0);
        addTokens(SOLDIER, 4, opponent(ai));
        settle(ai);
        SpellAbility act = activation(battlefieldCard(ai, CARD));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay,
                SpecialCardAi.EngineeredExplosives.considerActivation(ai, act).decision());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, act));
    }

    @Test
    public void holdsTheActivationOnANeutralBoard() throws ReflectiveOperationException {
        // a value check (green before too: doMassRemovalLogic finds no opposing mana-value-0 permanent); the red case
        // is the walk's, EngineeredExplosivesWalkTest.theRuleHoldsTheActivationOnANeutralBoard
        Player ai = eeOnTheBattlefield(0);
        addCard("Grizzly Bears", opponent(ai));
        settle(ai);
        SpellAbility act = activation(battlefieldCard(ai, CARD));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi,
                SpecialCardAi.EngineeredExplosives.considerActivation(ai, act).decision());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, act));
    }

    @Test
    public void activationReadsTheDoubledCount() throws ReflectiveOperationException {
        // a guard: an EE that entered with two counters (Doubling Season's) destroys mana value 2, not 1; the
        // opponent's one-drops are no victims
        Player ai = eeOnTheBattlefield(2);
        Player opp = opponent(ai);
        for (String name : ONE_DROPS) {
            addCard(name, opp);
        }
        settle(ai);
        SpellAbility act = activation(battlefieldCard(ai, CARD));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi,
                SpecialCardAi.EngineeredExplosives.considerActivation(ai, act).decision());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, act));
    }

    @Test
    public void aSecondCopyDoesntImpactGame() throws ReflectiveOperationException {
        // a neighbour pin, green before and after: canPlaySa's NonStackingEffect check still answers a second EE while
        // ours is out
        Player ai = setup("Island", 3);
        addCard(CARD, ai);
        addTokens(SOLDIER, 4, opponent(ai));
        settle(ai);
        AssertJUnit.assertEquals(AiPlayDecision.DoesntImpactGame, canPlayAndPayFor(ai, spell(ai, CARD)));
    }

    @Test
    public void anotherConvergeXCardKeepsTheConvergeLoop() throws ReflectiveOperationException {
        // a neighbour, green before and after: Skyrider Elf ({X}{G}{U}, converge) still gets its X from PermanentAi's
        // converge loop, the most colours: four basics of four colours make X = 2 (Plains and Swamp spent on X)
        Player ai = setup("Forest", 1);
        addCard("Island", ai);
        addCard("Plains", ai);
        addCard("Swamp", ai);
        addCardToZone("Skyrider Elf", ai, ZoneType.Hand);
        settle(ai);
        SpellAbility sa = spell(ai, "Skyrider Elf");
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertEquals(Integer.valueOf(2), sa.getXManaCostPaid());
    }

    @Test
    public void eyeOfDoomKeepsItsActivationAnswer() throws ReflectiveOperationException {
        // a neighbour, green before and after: Eye of Doom's activation is still judged by its own considerActivation
        Player ai = setup("Island", 2);
        Card eye = addCard("Eye of Doom", ai);
        Card angel = addCard("Serra Angel", opponent(ai));
        angel.setCounters(CounterEnumType.DOOM, 1);
        settle(ai);
        SpellAbility act = null;
        for (SpellAbility sa : eye.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.DestroyAll) {
                sa.setActivatingPlayer(ai);
                act = sa;
            }
        }
        AssertJUnit.assertNotNull(act);
        AssertJUnit.assertFalse(SpecialCardAi.EngineeredExplosives.isActivation(ai, act));
        AssertJUnit.assertEquals(SpecialCardAi.EyeOfDoom.considerActivation(ai, act).decision(),
                canPlayAndPayFor(ai, act));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, act));
    }

    @Test
    public void theScriptKeepsWhatTheRuleReads() {
        // a pin: the rule reads ValidCards against the charge counters Sunburst gives, and the hint stays (B3-1); an
        // upstream rewrite of either fails here by name
        Game game = initAndCreateGame();
        Card ee = createCard(CARD, game.getPlayers().get(1));
        AssertJUnit.assertTrue(ee.hasConverge());
        AssertJUnit.assertTrue(ComputerUtilCard.isCardRemAIDeck(ee));
        AssertJUnit.assertEquals("Count$xPaid", ee.getSVar("X"));
        AssertJUnit.assertEquals("Count$CardCounters.CHARGE", ee.getSVar("Y"));
        SpellAbility act = activation(ee);
        AssertJUnit.assertEquals("Permanent.nonLand+cmcEQY", act.getParam("ValidCards"));
    }

    // ai: player 1 on the Default profile in its own Main 2, `lands` untapped basics of `land`, EE in hand
    private Player setup(String land, int lands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < lands; i++) {
            addCard(land, ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        settle(ai);
        return ai;
    }

    // setup's seat, and the opponent's four one-drops (Sol Ring and three mana dorks, mana value 1 each)
    private Player oneDropsBoard(String land, int lands) {
        Player ai = setup(land, lands);
        Player opp = opponent(ai);
        for (String name : ONE_DROPS) {
            addCard(name, opp);
        }
        settle(ai);
        return ai;
    }

    // player 1 on the Default profile in its own Main 2, two untapped Islands and an EE on the battlefield with
    // `charge` counters
    private Player eeOnTheBattlefield(int charge) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCard("Island", ai);
        addCard("Island", ai);
        Card ee = addCard(CARD, ai);
        if (charge > 0) {
            ee.setCounters(CounterEnumType.CHARGE, charge);
        }
        settle(ai);
        return ai;
    }

    private static void settle(Player ai) {
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        ai.getGame().getAction().checkStateEffects(true);
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    private static Card battlefieldCard(Player p, String name) {
        for (Card c : p.getCardsIn(ZoneType.Battlefield)) {
            if (name.equals(c.getName())) {
                return c;
            }
        }
        return null;
    }

    private static SpellAbility activation(Card ee) {
        for (SpellAbility sa : ee.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.DestroyAll) {
                sa.setActivatingPlayer(ee.getController());
                return sa;
            }
        }
        AssertJUnit.fail("no activation on " + ee);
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
