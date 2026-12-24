package forge.ai.ability;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

/**
 * Script hints (AIPreference SacCost) for five cards whose own effect sacrifices a permanent. SacrificeAi.sacrificeTgtAI
 * asks, before the cast, whether we have something we give up willingly: the hint's first type that matches anything, a
 * permanent marked SacMe, or a creature evaluating 135 or less. With none of them the card is never cast.
 * <ul>
 * <li>Roiling Regrowth, Entish Restoration, Planar Engineering and Cycle of Renewal named only a tapped basic land, so
 * they waited for a turn in which one was tapped already. An untapped basic is now the second choice.</li>
 * <li>Korvold, Fae-Cursed King had no hint: without a small creature or a marked token the AI kept its commander in the
 * command zone. It now gives up a token, else a basic land, a tapped one first.</li>
 * </ul>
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
    public void givesUpATappedBasicFirst(final String name, final int lands) {
        // a guard: the first choice is what it was
        final Player ai = setup();
        addCards("Forest", lands, ai);
        final Card tapped = addCard("Forest", ai);
        tapped.setTapped(true);
        AssertJUnit.assertSame(tapped, preferred(ai, inHand(name, ai)));
    }

    @Test(dataProvider = "landRamp")
    public void keepsNonbasicLands(final String name, final int lands) {
        // a guard: no basic land, nothing given up, no cast
        final Player ai = setup();
        addCards("Karplusan Forest", lands, ai);
        final SpellAbility cast = inHand(name, ai);
        AssertJUnit.assertNull(preferred(ai, cast));
        AssertJUnit.assertFalse(brains(ai).canPlaySa(cast).willingToPlay());
    }

    @Test
    public void castsKorvoldWithOnlyLands() {
        // red before the hint: BadEtbEffects
        final Player ai = setup();
        korvoldLands(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(inHand("Korvold, Fae-Cursed King", ai)));
    }

    @Test
    public void korvoldGivesUpATokenBeforeALand() {
        final Player ai = setup();
        korvoldLands(ai);
        final Card tapped = addCard("Forest", ai);
        tapped.setTapped(true);
        final SpellAbility cast = inHand("Korvold, Fae-Cursed King", ai);
        AssertJUnit.assertSame(tapped, preferred(ai, cast));
        final Card token = addToken("c_a_treasure_sac", ai);
        AssertJUnit.assertSame(token, preferred(ai, cast));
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

    private void korvoldLands(final Player ai) {
        addCards("Swamp", 2, ai);
        addCards("Mountain", 2, ai);
        addCards("Forest", 2, ai);
    }

    private SpellAbility inHand(final String name, final Player ai) {
        final SpellAbility cast = addCardToZone(name, ai, ZoneType.Hand).getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        ai.getGame().getAction().checkStateEffects(true);
        return cast;
    }

    private static Card preferred(final Player ai, final SpellAbility cast) {
        return ComputerUtil.getCardPreference(ai, cast.getHostCard(), "SacCost",
                new CardCollection(ai.getCardsIn(ZoneType.Battlefield)), cast);
    }

    private static AiController brains(final Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }
}
