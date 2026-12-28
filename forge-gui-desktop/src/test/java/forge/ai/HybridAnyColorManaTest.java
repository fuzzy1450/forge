package forge.ai;

import static org.testng.AssertJUnit.assertEquals;
import static org.testng.AssertJUnit.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import forge.card.MagicColor;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.mana.Mana;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/** A source of any color pays a hybrid symbol, whatever color most of the AI's cards have. */
public class HybridAnyColorManaTest extends AITest {
    private final List<Card> sources = new ArrayList<>();

    /** The spell in the AI's hand, three of the source and five of the other card on its battlefield. */
    private SpellAbility spellBeside(final String spell, final String source, final String other) {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        sources.clear();
        for (int i = 0; i < 3; i++) {
            sources.add(source.contains("_") ? addToken(source, ai) : addCard(source, ai));
            sources.get(i).setSickness(false);
        }
        addCards(other, 5, ai);
        final SpellAbility sa = addCardToZone(spell, ai, ZoneType.Hand).getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        return sa;
    }

    @DataProvider
    public Object[][] boards() {
        return new Object[][] {{"City of Brass"}, {"Mana Confluence"}, {"Birds of Paradise"}, {"c_a_treasure_sac"}};
    }

    @Test(dataProvider = "boards")
    public void aRedBoardPaysGreenWhiteHybrids(final String source) {
        final SpellAbility sa = spellBeside("Kitchen Finks", source, "Gray Ogre");
        assertTrue(ComputerUtilCost.canPayCost(sa, sa.getActivatingPlayer(), false));
        assertTrue(ComputerUtil.handlePlayingSpellAbility(sa.getActivatingPlayer(), sa, null));
    }

    @Test
    public void aBlueBoardPaysRedGreenHybrids() {
        final SpellAbility sa = spellBeside("Boggart Ram-Gang", "City of Brass", "Air Elemental");
        assertTrue(ComputerUtilCost.canPayCost(sa, sa.getActivatingPlayer(), false));
    }

    @Test
    public void theMostCommonColorComesFirstWhereItPays() {
        final SpellAbility sa = spellBeside("Kitchen Finks", "City of Brass", "Runeclaw Bear");
        assertTrue(ComputerUtil.handlePlayingSpellAbility(sa.getActivatingPlayer(), sa, null));
        for (final Card city : sources) {
            for (final Mana mana : city.getManaAbilities().getFirst().getManaPart().getLastManaProduced()) {
                assertEquals(MagicColor.GREEN, mana.getColor());
            }
            assertTrue(city.isTapped());
        }
    }
}
