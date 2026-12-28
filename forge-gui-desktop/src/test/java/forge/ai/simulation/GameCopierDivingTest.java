package forge.ai.simulation;

import static org.testng.AssertJUnit.assertFalse;
import static org.testng.AssertJUnit.assertTrue;

import org.testng.annotations.Test;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;

/** A creature that dives can't be blocked until it deals combat damage: a copy of the game has to know that it does. */
public class GameCopierDivingTest extends SimulationTest {
    @Test
    public void aDivingCreatureDivesInTheCopy() {
        final Game game = initAndCreateGame();
        final Player p = game.getPlayers().get(1);
        final Card diver = addCard("Grizzly Bears", p);
        final Card other = addCard("Grizzly Bears", p);
        diver.setDiving(true);

        final GameCopier copier = new GameCopier(game);
        copier.makeCopy();

        assertTrue(((Card) copier.find(diver)).isDiving());
        assertFalse(((Card) copier.find(other)).isDiving());
    }
}
