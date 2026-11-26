package forge.ai.ability;

import java.lang.reflect.Method;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.simulation.ActivationGuard;
import forge.game.Game;
import forge.game.ability.AbilityFactory;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Extinction Event (dead-card batch 5, row 33). "Choose odd or even. Exile each creature with mana value of the chosen
 * quality." The script has no AILogic, so ChooseEvenOddAi.checkApiLogic answered MissingLogic and canPlaySa CantPlayAi
 * on every cast, and the stock chooser (AiController.chooseEvenOdd) flipped a coin at resolution. The row routes both
 * to SpecialCardAi.ExtinctionEvent: consider casts when one parity exiles clearly more opposing creature value than
 * ours (net above MARGIN), at least one real card of theirs and never a card down, with vetoes for our commander, an
 * own jailer or self leaves-the-battlefield trigger, and an opposing leaves-the-battlefield payoff; chooseOdd resolves
 * the parity the rule judged, drawing nothing. The seat plays the Default profile with Flat MC on, as the stored games
 * do. Red before the fix (the class present, neither route): castsAndChoosesOdd and
 * approvedForTheCandidateListOnTheOddBoard. The rest are guards of the floors, the vetoes and the reach.
 */
public class ExtinctionEventCastAiTest extends AITest {

    private static final String CARD = "Extinction Event";

    @Test
    public void castsAndChoosesOdd() {
        // red before the fix: canPlaySa answered CantPlayAi (MissingLogic), and the chooser drew a coin
        Player ai = oddBoard();
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(sa));
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the chooser did not take odd", brains(ai).chooseEvenOdd(sa));
        AssertJUnit.assertEquals("the chooser drew", before, MyRandom.callCount());
    }

    @Test
    public void approvedForTheCandidateListOnTheOddBoard() throws ReflectiveOperationException {
        // the opinion the candidate collector reads (AiController.canPlayAndPayFor); red before: CantPlayAi
        Player ai = oddBoard();
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, spell(ai, CARD)));
    }

    @Test
    public void spellProblemStaysNullOnTheOddBoard() {
        // a pin: the legality guard passes the cast at its useful ChooseEvenOdd root, before it judges the sub whose
        // ChangeType matches nothing until a parity is chosen
        Player ai = oddBoard();
        AssertJUnit.assertNull(ActivationGuard.spellProblem(ai, spell(ai, CARD)));
    }

    @Test
    public void declinesWhenEitherParityHitsUsHarder() {
        // each parity trades one card for one card and ours is worth more
        Player ai = setup();
        Player opp = opponent(ai);
        addCard("Centaur Courser", ai);
        addCard("Watchwolf", ai);
        addCard("Prodigal Sorcerer", opp);
        addCard("Elvish Visionary", opp);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(sa));
        int odd = SpecialCardAi.ExtinctionEvent.net(ai, sa, true, new int[3]);
        int even = SpecialCardAi.ExtinctionEvent.net(ai, sa, false, new int[3]);
        AssertJUnit.assertTrue("odd nets " + odd, odd <= SpecialCardAi.ExtinctionEvent.MARGIN);
        AssertJUnit.assertTrue("even nets " + even, even <= SpecialCardAi.ExtinctionEvent.MARGIN);
    }

    @Test
    public void neverExilesOurCommander() {
        // our commander MV 5 and their only creature MV 5: odd is vetoed, even hits nothing of theirs
        Player ai = setup();
        Player opp = opponent(ai);
        Card commander = addCard("Serra Angel", ai);
        commander.setCommander(true);
        addCard("Air Elemental", opp);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(Integer.MIN_VALUE, SpecialCardAi.ExtinctionEvent.net(ai, sa, true, new int[3]));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(sa));
    }

    @Test
    public void vetoesASweepOfOurJailer() {
        // our Banisher Priest (MV 3) holds their Serra Angel: exiling the Priest gives the Angel back
        Player ai = setup();
        Player opp = opponent(ai);
        Card priest = addCard("Banisher Priest", ai);
        Card angel = addCardToZone("Serra Angel", opp, ZoneType.Exile);
        priest.addUntilLeavesBattlefield(angel);
        addCard("Gray Ogre", opp);
        addCard("Air Elemental", opp);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(Integer.MIN_VALUE, SpecialCardAi.ExtinctionEvent.net(ai, sa, true, new int[3]));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(sa));

        // a fresh game: Fiend Hunter (MV 3, nothing held) carries a self leaves-the-battlefield trigger
        Player ai2 = setup();
        Player opp2 = opponent(ai2);
        addCard("Fiend Hunter", ai2);
        addCard("Gray Ogre", opp2);
        addCard("Air Elemental", opp2);
        settle(ai2);
        SpellAbility sa2 = spell(ai2, CARD);
        AssertJUnit.assertEquals(Integer.MIN_VALUE, SpecialCardAi.ExtinctionEvent.net(ai2, sa2, true, new int[3]));
    }

    @Test
    public void vetoesAHeldCardOnATriggerFreeCreature() {
        // section 10 item 2a alone: our Centaur Courser (MV 3) has no trigger, so only the card it holds can veto odd
        Player ai = setup();
        Player opp = opponent(ai);
        Card courser = addCard("Centaur Courser", ai);
        addCard("Gray Ogre", opp);
        addCard("Air Elemental", opp);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertTrue("odd vetoed with nothing held",
                SpecialCardAi.ExtinctionEvent.net(ai, sa, true, new int[3]) != Integer.MIN_VALUE);
        courser.addUntilLeavesBattlefield(addCardToZone("Serra Angel", opp, ZoneType.Exile));
        AssertJUnit.assertEquals(Integer.MIN_VALUE, SpecialCardAi.ExtinctionEvent.net(ai, sa, true, new int[3]));
    }

    @Test
    public void castsAndChoosesEvenOnTheMirrorBoard() {
        // the resolution choice where even is right: ours Gray Ogre (MV 3), theirs Watchwolf and Grizzly Bears (MV 2)
        Player ai = setup();
        Player opp = opponent(ai);
        addCard("Gray Ogre", ai);
        addCard("Watchwolf", opp);
        addCard("Grizzly Bears", opp);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(sa));
        long before = MyRandom.callCount();
        AssertJUnit.assertFalse("the chooser did not take even", brains(ai).chooseEvenOdd(sa));
        AssertJUnit.assertEquals("the chooser drew", before, MyRandom.callCount());
    }

    @Test
    public void declinesWithoutMana() {
        // G1: three Swamps do not cover {3}{B}
        Player ai = setup(3);
        Player opp = opponent(ai);
        addCard("Grizzly Bears", ai);
        addCard("Serra Angel", opp);
        addCard("Gray Ogre", opp);
        settle(ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford,
                SpecialCardAi.ExtinctionEvent.consider(ai, spell(ai, CARD)).decision());
    }

    @Test
    public void declinesWhenNoCardOfTheirsIsWorthACard() {
        // the worth-a-card floor alone: two Elite Vanguards (MV 1, power 2) net past MARGIN, but neither is worth a card
        Player ai = setup();
        Player opp = opponent(ai);
        addCard("Elite Vanguard", opp);
        addCard("Elite Vanguard", opp);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        int[] cards = new int[3];
        int odd = SpecialCardAi.ExtinctionEvent.net(ai, sa, true, cards);
        AssertJUnit.assertTrue("odd nets " + odd, odd > SpecialCardAi.ExtinctionEvent.MARGIN);
        AssertJUnit.assertEquals(4, cards[1]);
        AssertJUnit.assertEquals(0, cards[2]);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(sa));
    }

    @Test
    public void vetoesAnOpposingLeavesPayoff() {
        // their Dour Port-Mage draws when one or more other creatures they control leave without dying
        Player ai = setup();
        Player opp = opponent(ai);
        addCard("Gray Ogre", opp);
        addCard("Air Elemental", opp);
        addCard("Dour Port-Mage", opp);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(Integer.MIN_VALUE, SpecialCardAi.ExtinctionEvent.net(ai, sa, true, new int[3]));
        // even exiles the Port-Mage alone, below MARGIN
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(sa));
    }

    @Test
    public void decisionDrawsNothing() {
        Player ai = oddBoard();
        SpellAbility sa = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, SpecialCardAi.ExtinctionEvent.consider(ai, sa).decision());
        AssertJUnit.assertEquals("consider drew", before, MyRandom.callCount());
    }

    @Test
    public void mutinousMassacreStillMissesItsLogic() {
        // a neighbour guard, green before and after: the other ChooseEvenOdd sweep without an AILogic
        Player ai = oddBoard();
        addCardToZone("Mutinous Massacre", ai, ZoneType.Hand);
        SpellAbility sa = spell(ai, "Mutinous Massacre");
        AssertJUnit.assertEquals(ApiType.ChooseEvenOdd, sa.getApi());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(sa));
    }

    @Test
    public void lavabrinkVenturerKeepsItsChooser() {
        // a neighbour guard, green before and after: CMCOppControlsByPower over their Serra Angel (odd, power 4) and
        // Gray Ogre (odd, power 2) takes odd, drawing nothing
        Player ai = oddBoard();
        Card venturer = addCardToZone("Lavabrink Venturer", ai, ZoneType.Hand);
        SpellAbility sa = AbilityFactory.getAbility(venturer, "ChooseEvenOdd");
        sa.setActivatingPlayer(ai);
        AssertJUnit.assertEquals(ApiType.ChooseEvenOdd, sa.getApi());
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue(brains(ai).chooseEvenOdd(sa));
        AssertJUnit.assertEquals("the chooser drew", before, MyRandom.callCount());
    }

    // the design's board: ours Grizzly Bears (MV 2), theirs Serra Angel (MV 5) and Gray Ogre (MV 3)
    private Player oddBoard() {
        Player ai = setup();
        Player opp = opponent(ai);
        addCard("Grizzly Bears", ai);
        addCard("Serra Angel", opp);
        addCard("Gray Ogre", opp);
        settle(ai);
        return ai;
    }

    // ai: player 1 on the Default profile, Flat MC on for the game and the seat, no AI deadline, in its own Main 1 with
    // four untapped Swamps and the card in hand; ten Swamps in each library
    private Player setup() {
        return setup(4);
    }

    private Player setup(int swamps) {
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = Integer.MAX_VALUE;
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        brains(ai).setUseSimulation(null);
        for (int i = 0; i < swamps; i++) {
            addCard("Swamp", ai);
        }
        for (int i = 0; i < 10; i++) {
            addCardToZone("Swamp", ai, ZoneType.Library);
            addCardToZone("Swamp", opp, ZoneType.Library);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        settle(ai);
        AssertJUnit.assertTrue("the seat does not play Flat MC", brains(ai).flatMonteCarloActive());
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    private static void settle(Player ai) {
        Game game = ai.getGame();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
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
