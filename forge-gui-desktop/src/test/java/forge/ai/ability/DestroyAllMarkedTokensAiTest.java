package forge.ai.ability;

import forge.ai.AITest;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

/**
 * Treasure, Food, Pizza and Mutagen tokens are marked as sacrifice fodder (SacMe), and a board wipe counts nothing that
 * is marked: the AI would have destroyed its own hoard for two rocks, and left the opponent's alone. A marked token still
 * counts; a marked card or creature, which wants to go, does not.
 */
public class DestroyAllMarkedTokensAiTest extends AITest {
    @DataProvider
    public Object[][] tokens() {
        return new Object[][] {{"c_a_treasure_sac"}, {"c_a_food_sac"}, {"c_a_pizza_sac"}, {"c_a_clue_draw"}, {"c_a_mutagen_sac"}};
    }

    @Test(dataProvider = "tokens")
    public void keepsItsOwnHoard(final String token) {
        // red with the marks alone: six tokens counted for nothing against two Mind Stones
        final Player ai = setup();
        addTokens(token, 6, ai);
        addCards("Mind Stone", 2, opponent(ai));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, decide(ai));
    }

    @Test(dataProvider = "tokens")
    public void wipesTheOpponentsHoard(final String token) {
        // red with the marks alone: nothing to destroy
        final Player ai = setup();
        addTokens(token, 6, opponent(ai));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, decide(ai));
    }

    @Test
    public void aMarkedCardStillCountsForNothing() {
        // a guard: Ichor Wellspring draws a card when it dies
        final Player ai = setup();
        addCards("Ichor Wellspring", 3, ai);
        addCards("Mind Stone", 2, opponent(ai));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, decide(ai));
    }

    private Player setup() {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCards("Mountain", 4, ai);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        return ai;
    }

    private static Player opponent(final Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    private AiPlayDecision decide(final Player ai) {
        final SpellAbility cast = addCardToZone("Shatterstorm", ai, ZoneType.Hand).getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        ai.getGame().getAction().checkStateEffects(true);
        return ((PlayerControllerAi) ai.getController()).getAi().canPlaySa(cast);
    }
}
