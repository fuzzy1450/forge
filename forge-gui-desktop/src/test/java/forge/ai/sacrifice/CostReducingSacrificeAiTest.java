package forge.ai.sacrifice;

import static org.testng.AssertJUnit.assertFalse;
import static org.testng.AssertJUnit.assertNotNull;
import static org.testng.AssertJUnit.assertTrue;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import forge.ai.AITest;
import forge.ai.ComputerUtil;
import forge.ai.ComputerUtilCost;
import forge.ai.LobbyPlayerAi;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Emerge takes the mana value of the sacrificed permanent off the cost. A token has none, so its fodder mark (SacMe)
 * must not make it the choice.
 */
public class CostReducingSacrificeAiTest extends AITest {
    @DataProvider(name = "markedTokens")
    public Object[][] markedTokens() {
        return new Object[][] {{"c_a_food_sac"}, {"c_a_pizza_sac"}, {"c_a_treasure_sac"}, {"c_a_clue_draw"}, {"c_a_mutagen_sac"}};
    }

    @Test(dataProvider = "markedTokens")
    public void emergesWithTheArtifactThatLowersTheCost(final String token) {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (final Player p : game.getPlayers()) {
            fillLibrary(p, 10);
        }
        // emerge from artifact {5}{B}{B}: five lands pay for it only with Millstone's two mana off
        for (int i = 0; i < 5; i++) {
            addCard("Swamp", ai);
        }
        final Card marked = addToken(token, ai);
        final Card millstone = addCard("Millstone", ai);
        final Card crab = addCardToZone("Crabomination", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);

        final SpellAbility emerge = crab.getAllPossibleAbilities(ai, true).stream()
                .filter(SpellAbility::isEmerge).findFirst().orElse(null);
        assertNotNull("no emerge cast offered", emerge);
        assertTrue(token + ": the emerge cost cannot be paid", ComputerUtilCost.canPayCost(emerge, ai, false));
        assertTrue(token + ": not cast", ComputerUtil.handlePlayingSpellAbility(ai, emerge, null));
        assertFalse("Millstone was not given up", millstone.isInPlay());
        assertTrue(token + " was given up", marked.isInPlay());
    }
}
