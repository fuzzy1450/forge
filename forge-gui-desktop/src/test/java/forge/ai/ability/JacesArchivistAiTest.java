package forge.ai.ability;

import java.lang.reflect.Method;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Jace's Archivist (dead-card batch 5, row 19). The script keeps AI:RemoveDeck:All, so the RemoveDeck filter took the
 * creature spell and the wheel ("{U}, {T}: Each player discards their hand, then draws cards equal to the greatest
 * number of cards a player discarded this way") off every list, and under Flat MC the walk never approved either: 386
 * holds, no cast. SpecialCardAi.JacesArchivist readmits two abilities through the G3 dispatcher
 * (RemoveDeckFilter.readmit), Magus of the Wheel's shape: the cast in our own Main 2 with no mana held and {1}{U}{U}
 * within G2, and the wheel at the end step of the opponent whose turn is right before ours, only for a real refill
 * (we draw at least three more than we throw away, every opponent's kept hand at least two bigger than ours), with
 * ten cards left in our library, every draw reaching us and no punisher at the table. DiscardAi.checkApiLogic asks
 * the same floor of the wheel (stock's "Defined$ Player" branch has none), so canPlaySa refuses it outside the
 * window. These are the decision-level cases; the walk and the full seat are JacesArchivistFlatMcTest's.
 * canPlayAndPayFor answers WillPlay on the two approving boards before the fix as well (stock PermanentCreatureAi,
 * stock DiscardAi): there the red is the readmit assertion's. The resolution steps prove only the engine.
 */
public class JacesArchivistAiTest extends AITest {

    private static final String CARD = "Jace's Archivist";

    @Test
    public void castsInMainTwo() throws ReflectiveOperationException {
        Game game = initAndCreateGame();
        Player ai = seat(game);
        for (int i = 0; i < 3; i++) {
            addCard("Island", ai);
        }
        Card archivist = addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        SpellAbility cast = castOf(archivist, ai);
        // red before the fix: the dispatcher has no case for the card
        AssertJUnit.assertTrue("our own Main 2, {1}{U}{U} in Islands, nothing held",
                SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        // green before the fix as well: stock PermanentCreatureAi casts a 2/2 in Main 2
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, cast));
    }

    @Test
    public void wheelsAtTheEndStepBeforeOurTurn() throws ReflectiveOperationException {
        Game game = initAndCreateGame();
        Player ai = seat(game);
        Player opp = game.getPlayers().get(0);
        Card archivist = wheelBoard(ai, opp, 1, 6, 30);
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opp);
        game.getAction().checkStateEffects(true);
        SpellAbility wheel = wheelOf(archivist, ai);
        // red before the fix: the dispatcher has no case for the card
        AssertJUnit.assertTrue("the opponent's end step before our turn, our 1 card against its 6",
                SpecialCardAi.RemoveDeckFilter.readmit(ai, wheel));
        // green before the fix as well: stock DiscardAi has no floor for "Defined$ Player"
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, wheel));

        // the engine resolves it as the design reads it: we discard 1 and draw 6, the Archivist tapped
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, wheel, null));
        game.getStack().resolveStack();
        AssertJUnit.assertTrue(game.getStack().isEmpty());
        AssertJUnit.assertTrue("the Archivist pays {T}", archivist.isTapped());
        AssertJUnit.assertEquals(6, ai.getCardsIn(ZoneType.Hand).size());
    }

    @Test
    public void noWheelOnOurOwnTurnOrAgainstASmallHand() {
        // red before the fix, at canPlaySa: stock DiscardAi answered WillPlay on all three boards
        Game game = initAndCreateGame();
        Player ai = seat(game);
        Player opp = game.getPlayers().get(0);
        Card archivist = wheelBoard(ai, opp, 1, 6, 30);
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, ai);
        game.getAction().checkStateEffects(true);
        refused(ai, wheelOf(archivist, ai), "our own end step");

        game = initAndCreateGame();
        ai = seat(game);
        opp = game.getPlayers().get(0);
        archivist = wheelBoard(ai, opp, 1, 2, 30);
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opp);
        game.getAction().checkStateEffects(true);
        refused(ai, wheelOf(archivist, ai), "the opponent's 2 cards against our 1: a refill of 1");

        game = initAndCreateGame();
        ai = seat(game);
        opp = game.getPlayers().get(0);
        archivist = wheelBoard(ai, opp, 1, 6, 12);
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opp);
        game.getAction().checkStateEffects(true);
        refused(ai, wheelOf(archivist, ai), "a library of 12 against a draw of 6");
    }

    @Test
    public void noWheelBesideANotionThief() {
        // red before the fix, at canPlaySa: stock DiscardAi answered WillPlay. The opponent's Notion Thief takes
        // every one of our draws (KnollspineDragon.drawOrDiscardIsPunished, called unchanged)
        Game game = initAndCreateGame();
        Player ai = seat(game);
        Player opp = game.getPlayers().get(0);
        Card archivist = wheelBoard(ai, opp, 1, 6, 30);
        addCard("Notion Thief", opp);
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opp);
        game.getAction().checkStateEffects(true);
        refused(ai, wheelOf(archivist, ai), "the opponent's Notion Thief");
    }

    @Test
    public void magusOfTheWheelAnswersAsBefore() {
        // a guard, green before the fix and after: the precedent's readmit and floor on the same board
        Game game = initAndCreateGame();
        Player ai = seat(game);
        Player opp = game.getPlayers().get(0);
        Card magus = addCard("Magus of the Wheel", ai);
        magus.setSickness(false);
        addCard("Mountain", ai);
        addCard("Mountain", ai);
        hands(ai, opp, 1, 6, 30);
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opp);
        game.getAction().checkStateEffects(true);
        SpellAbility wheel = wheelOf(magus, ai);
        AssertJUnit.assertTrue(SpecialCardAi.MagusOfTheWheel.isOwnWheel(ai, wheel));
        AssertJUnit.assertTrue(SpecialCardAi.MagusOfTheWheel.worthWheel(ai, wheel));
        AssertJUnit.assertTrue(SpecialCardAi.RemoveDeckFilter.readmit(ai, wheel));
    }

    // ai: player 1 on the Default profile, as the stored games play it
    private static Player seat(Game game) {
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        return ai;
    }

    // our Archivist on the battlefield, able to tap, one Island to pay {U}; the hands and libraries of hands()
    private Card wheelBoard(Player ai, Player opp, int ours, int theirs, int ourLibrary) {
        Card archivist = addCard(CARD, ai);
        archivist.setSickness(false);
        addCard("Island", ai);
        hands(ai, opp, ours, theirs, ourLibrary);
        return archivist;
    }

    // Islands in both hands, our library of ourLibrary Islands and the opponent's of 30
    private void hands(Player ai, Player opp, int ours, int theirs, int ourLibrary) {
        for (int i = 0; i < ours; i++) {
            addCardToZone("Island", ai, ZoneType.Hand);
        }
        for (int i = 0; i < theirs; i++) {
            addCardToZone("Island", opp, ZoneType.Hand);
        }
        for (int i = 0; i < ourLibrary; i++) {
            addCardToZone("Island", ai, ZoneType.Library);
        }
        for (int i = 0; i < 30; i++) {
            addCardToZone("Island", opp, ZoneType.Library);
        }
    }

    private static void refused(Player ai, SpellAbility wheel, String why) {
        AssertJUnit.assertFalse("readmitted: " + why, SpecialCardAi.RemoveDeckFilter.readmit(ai, wheel));
        AssertJUnit.assertEquals("canPlaySa: " + why, AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(wheel));
    }

    private static SpellAbility castOf(Card c, Player ai) {
        for (SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isSpell()) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail(c + " has no spell");
        return null;
    }

    // the card's activated Discard ability (the wheel), its activator set
    private static SpellAbility wheelOf(Card c, Player ai) {
        for (SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.Discard) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail(c + " has no wheel");
        return null;
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    private static AiPlayDecision canPlayAndPayFor(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        // the regular entry the playable list uses (private): canPlayFromHost or canPlay, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
