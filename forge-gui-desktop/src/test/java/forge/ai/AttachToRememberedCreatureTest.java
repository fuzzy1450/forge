package forge.ai;

import static org.testng.AssertJUnit.assertEquals;
import static org.testng.AssertJUnit.assertNotNull;
import static org.testng.AssertJUnit.assertTrue;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import com.google.common.collect.Iterables;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * These Auras return a creature and attach to it with Defined$ Remembered, which also brings the players that creature
 * remembers itself. Sower of Discord remembers one as it enters: the AI took the player for a card and the game ended.
 */
public class AttachToRememberedCreatureTest extends AITest {
    @DataProvider
    public Object[][] returns() {
        return new Object[][] {{"Animate Dead", "Sower of Discord"}, {"Dance of the Dead", "Sower of Discord"},
                {"Necromancy", "Sower of Discord"}, {"Animate Dead", "1996 World Champion"}, {"Animate Dead", "Grave Titan"}};
    }

    @Test(dataProvider = "returns", timeOut = 120000)
    public void auraGoesOnTheCreatureItReturned(final String auraName, final String creatureName) {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        addCards("Swamp", 3, ai);
        final Card inGraveyard = addCardToZone(creatureName, game.getPlayers().get(0), ZoneType.Graveyard);
        final SpellAbility sa = addCardToZone(auraName, ai, ZoneType.Hand).getFirstSpellAbility();
        game.getAction().checkStateEffects(true);

        sa.setActivatingPlayer(ai);
        if (sa.usesTargeting()) {
            sa.getTargets().add(inGraveyard);
        }
        assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        for (int i = 0; i < 6 && findCardWithName(game, creatureName) == null; i++) {
            game.getPhaseHandler().mainLoopStep(); // the spell, then the ability that returns the creature
        }

        final Card creature = findCardWithName(game, creatureName);
        assertNotNull(creature);
        assertEquals(ai, creature.getController());
        assertEquals(auraName, Iterables.getOnlyElement(creature.getAttachedCards()).getName());
    }
}
