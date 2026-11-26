package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;

import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.AITest;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.simulation.GameSimulator;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Synthetic Destiny (dead-card batch 5, row 11; nearly dead: held 533 times on 2.0.15+71ae1d774df, cast twice).
 * SpecialCardAi.SyntheticDestiny.consider, the batch-1 rule ChangeZoneAllAi routes the card to by name, declined every
 * cast on an empty stack (CantPlayAi), so the AI cast it only in response to an opponent's sweep. The fix opens the
 * proactive trade in our own Main 2 on Mass Polymorph's floor (SpecialCardAi.MassPolymorph.consider: the owner only,
 * Main 2, two or more creatures, real mana, no land, face-down card, commander or holder of exiled cards among them,
 * a library creature card for each and five cards to spare, and the library's creatures worth clearly more than the
 * board), after one floor of its own: no Aura of ours on a creature it would exile. Rule level, on the Default
 * profile: the board is three 1/1 Spirit tokens, six Islands and a library of ten Serra Angels and ten Islands. The
 * sweep window of the batch-1 rule and Mass Polymorph's own answers are guards, green before the fix and after; the
 * resolution pin checks the engine fact the floor's count relies on: exiled tokens count toward "that many".
 */
public class SyntheticDestinyProactiveAiTest extends AITest {

    private static final String CARD = "Synthetic Destiny";
    private static final String SPIRIT = "w_1_1_spirit_flying";

    @Test
    public void castsInOurMainTwoTradingTokensForLibraryCreatures() throws ReflectiveOperationException {
        // red before the fix: the empty-stack decline answered CantPlayAi
        Player ai = setup(CARD, "Serra Angel");
        addTokens(SPIRIT, 3, ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, consider(ai));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theProactiveBranchDrawsNothing() {
        Player ai = setup(CARD, "Serra Angel");
        addTokens(SPIRIT, 3, ai);
        SpellAbility sa = spell(ai, CARD);
        long before = MyRandom.callCount();
        SpecialCardAi.SyntheticDestiny.consider(ai, sa);
        AssertJUnit.assertEquals("the proactive branch drew", before, MyRandom.callCount());
    }

    @Test
    public void mainOneDeclines() throws ReflectiveOperationException {
        // green before the fix and after: the trade waits for Main 2 (TimingRestrictions after the fix)
        Player ai = setup(CARD, "Serra Angel");
        addTokens(SPIRIT, 3, ai);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertTrue(consider(ai) != AiPlayDecision.WillPlay);
        AssertJUnit.assertTrue(canPlayAndPayFor(ai, CARD) != AiPlayDecision.WillPlay);
    }

    @Test
    public void ourCommanderOnTheBoardDeclines() {
        // our own spell would send the commander to the command zone
        Player ai = setup(CARD, "Serra Angel");
        addTokens(SPIRIT, 2, ai);
        addCard("Grizzly Bears", ai).setCommander(true);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, consider(ai));
    }

    @Test
    public void anAuraOfOursDeclines() {
        // the Rancor would be lost for nothing the floor counts
        Player ai = setup(CARD, "Serra Angel");
        List<Card> spirits = addTokens(SPIRIT, 3, ai);
        addCard("Rancor", ai).attachToEntity(spirits.get(0), null);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, consider(ai));
    }

    @Test
    public void aWeakLibraryDeclines() {
        // three Savannah Lions are not worth clearly more than three Spirit tokens (the floor's margin)
        Player ai = setup(CARD, "Savannah Lions");
        addTokens(SPIRIT, 3, ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, consider(ai));
    }

    @Test
    public void theSweepWindowIsUnchanged() throws ReflectiveOperationException {
        // a guard, green before the fix and after: the batch-1 rule's window, an opponent's Wrath of God on the stack
        // on the opponent's turn
        Player ai = setup(CARD, "Serra Angel");
        Game game = ai.getGame();
        Player opp = game.getPlayers().get(0);
        addCard("Grizzly Bears", ai);
        addCard("Grizzly Bears", ai);
        Card wrath = addCardToZone("Wrath of God", opp, ZoneType.Hand);
        SpellAbility sweep = wrath.getFirstSpellAbility();
        sweep.setActivatingPlayer(opp);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, opp);
        game.getStack().add(sweep);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, consider(ai));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void massPolymorphIsUnchanged() throws ReflectiveOperationException {
        // a guard, green before the fix and after: the floor the branch calls answers Mass Polymorph as it did
        Player ai = setup("Mass Polymorph", "Serra Angel");
        addTokens(SPIRIT, 3, ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay,
                SpecialCardAi.MassPolymorph.consider(ai, spell(ai, "Mass Polymorph")).decision());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, "Mass Polymorph"));
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals(AiPlayDecision.TimingRestrictions,
                SpecialCardAi.MassPolymorph.consider(ai, spell(ai, "Mass Polymorph")).decision());
    }

    @Test
    public void exiledTokensCountTowardTheReturn() {
        // the engine fact the floor relies on: two Spirit tokens and a Grizzly Bears exiled bring back three creature
        // cards at the end step (MassX is Remembered$Amount, read through the delayed trigger's RememberObjects)
        Player ai = setup(CARD, "Serra Angel");
        Game game = ai.getGame();
        Player opp = game.getPlayers().get(0);
        addTokens(SPIRIT, 2, ai);
        addCard("Grizzly Bears", ai);
        AssertJUnit.assertTrue("the cast was not played",
                ComputerUtil.handlePlayingSpellAbility(ai, spell(ai, CARD), null));
        GameSimulator.resolveStack(game, opp);
        AssertJUnit.assertEquals("our creatures were not exiled", 0, ai.getCreaturesInPlay().size());
        AssertJUnit.assertTrue(game.getPhaseHandler().devAdvanceToPhase(PhaseType.END_OF_TURN,
                () -> GameSimulator.resolveStack(game, opp)));
        GameSimulator.resolveStack(game, opp);
        AssertJUnit.assertEquals("creature cards entered from the library", 3,
                countCardsWithName(game, "Serra Angel"));
        AssertJUnit.assertEquals(3, ai.getCreaturesInPlay().size());
        AssertJUnit.assertEquals(7, countCardsWithName(game, "Serra Angel", ZoneType.Library));
    }

    // ai: player 1 on the Default profile in its own Main 2, six untapped Islands, `card` in hand, and a library of
    // ten `libraryCreature` and ten Islands
    private Player setup(String card, String libraryCreature) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < 6; i++) {
            addCard("Island", ai);
        }
        for (int i = 0; i < 10; i++) {
            addCardToZone(libraryCreature, ai, ZoneType.Library);
            addCardToZone("Island", ai, ZoneType.Library);
        }
        addCardToZone(card, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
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

    private static AiPlayDecision consider(Player ai) {
        return SpecialCardAi.SyntheticDestiny.consider(ai, spell(ai, CARD)).decision();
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
