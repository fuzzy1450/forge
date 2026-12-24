package forge.ai.ability;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Script hints (AIPreference SacCost) for five cards whose own effect sacrifices a permanent. SacrificeAi.sacrificeTgtAI
 * asks, before the cast, whether we have something we give up willingly: the hint's first type that matches anything, a
 * permanent marked SacMe, or a creature evaluating 135 or less. With none of them the card is never cast.
 * <ul>
 * <li>Roiling Regrowth, Entish Restoration, Planar Engineering and Cycle of Renewal named only a tapped basic land, so
 * they waited for a turn in which one was tapped already. An untapped basic is now the second choice.</li>
 * <li>Korvold, Fae-Cursed King had no hint: without a small creature or a marked token the AI kept its commander in the
 * command zone. Any token or a basic land is now enough.</li>
 * </ul>
 * The hint only opens the cast. What is given up is chosen when the effect resolves, by the marks and without the hint
 * (ComputerUtil.choosePermanentsToSacrifice): a marked token, and among lands a tapped basic first.
 * The AI is player 1 on the Default profile, in its own second main phase: a creature waits for it.
 */
public class SacrificeHintCastAiTest extends AITest {

    @DataProvider
    public Object[][] landRamp() {
        return new Object[][] {
            {"Roiling Regrowth", 4}, {"Entish Restoration", 4}, {"Planar Engineering", 5}, {"Cycle of Renewal", 4}
        };
    }

    @Test(dataProvider = "landRamp")
    public void castsLandRampWithEveryLandUntapped(final String name, final int lands) {
        // red before the hint: CantPlayAi
        final Player ai = setup();
        addCards("Forest", lands, ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(inHand(name, ai)));
    }

    @Test(dataProvider = "landRamp")
    public void givesUpABasicThatPaidForIt(final String name, final int lands) {
        final Player ai = setup();
        final List<Card> board = new ArrayList<>(addCards("Forest", lands, ai));
        board.add(addCard("Karplusan Forest", ai));
        final SpellAbility cast = inHand(name, ai);
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, cast, null));
        final List<Card> paid = board.stream().filter(Card::isTapped).toList();
        playUntilStackClear(ai.getGame());
        final List<Card> gone = board.stream().filter(c -> !c.isInPlay()).toList();
        AssertJUnit.assertEquals(name.equals("Planar Engineering") ? 2 : 1, gone.size());
        AssertJUnit.assertTrue(gone.stream().allMatch(c -> c.isBasicLand() && paid.contains(c)));
    }

    @Test(dataProvider = "landRamp")
    public void waitsForABasicLand(final String name, final int lands) {
        // a guard: with nonbasic lands only it is not cast
        final Player ai = setup();
        addCards("Karplusan Forest", lands, ai);
        AssertJUnit.assertFalse(brains(ai).canPlaySa(inHand(name, ai)).willingToPlay());
    }

    @Test
    public void castsKorvoldWithOnlyLands() {
        // red before the hint: BadEtbEffects
        final Player ai = setup();
        korvoldLands(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(inHand("Korvold, Fae-Cursed King", ai)));
    }

    @Test
    public void korvoldGivesUpALand() {
        final Player ai = setup();
        final List<Card> lands = korvoldLands(ai);
        castKorvold(ai);
        AssertJUnit.assertEquals(1, lands.stream().filter(c -> !c.isInPlay()).count());
    }

    @Test
    public void korvoldGivesUpAMarkedTokenBeforeALand() {
        final Player ai = setup();
        final List<Card> lands = korvoldLands(ai);
        final Card token = addToken("c_a_treasure_sac", ai);
        castKorvold(ai);
        AssertJUnit.assertFalse(token.isInPlay());
        AssertJUnit.assertTrue(lands.stream().allMatch(Card::isInPlay));
    }

    private Player setup() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < 6; i++) {
            addCardToZone("Forest", ai, ZoneType.Library);
        }
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        return ai;
    }

    private List<Card> korvoldLands(final Player ai) {
        final List<Card> lands = new ArrayList<>(addCards("Swamp", 2, ai));
        lands.addAll(addCards("Mountain", 2, ai));
        lands.addAll(addCards("Forest", 2, ai));
        return lands;
    }

    private void castKorvold(final Player ai) {
        final Game game = ai.getGame();
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, inHand("Korvold, Fae-Cursed King", ai), null));
        playUntilStackClear(game);
        while (!game.isGameOver() && game.getStack().addAllTriggeredAbilitiesToStack()) {
            playUntilStackClear(game);
        }
        AssertJUnit.assertEquals(1, countCardsWithName(game, "Korvold, Fae-Cursed King"));
    }

    private SpellAbility inHand(final String name, final Player ai) {
        final SpellAbility cast = addCardToZone(name, ai, ZoneType.Hand).getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        ai.getGame().getAction().checkStateEffects(true);
        return cast;
    }

    private static AiController brains(final Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }
}
