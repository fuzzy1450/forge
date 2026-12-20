package forge.gamemodes.quest;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertNull;

import java.util.HashMap;

import forge.card.CardMockTestCase;
import forge.gamemodes.quest.data.QuestAssets;
import forge.item.PreconDeck;
import org.mockito.Mockito;
import org.testng.annotations.Test;

public class QuestShopPreconTest extends CardMockTestCase {

    // Not run in the fork: res/quest/precons keeps the fourteen Commander precons under their old names (the
    // simulator's harness, its determinism battery and its build smokes read them there by name), so the shop finds
    // "Arcane Wizardry" itself before it looks for the renamed deck. To be run again if the simulator moves to
    // upstream's quest/commanderprecons folder.
    @Test(enabled = false)
    public void oldSaveNameFindsCommanderPrecon() {
        // older saves store the name without the " [SET] [YEAR]" suffix
        assertEquals(QuestController.getShopPrecon("Arcane Wizardry").getName(), "Arcane Wizardry [C17] [2017]");
        assertEquals(QuestController.getShopPrecon("Arcane Wizardry [C17] [2017]").getName(),
                "Arcane Wizardry [C17] [2017]");
    }

    @Test
    public void commanderPreconWithoutShopSectionIsNotSold() {
        assertNull(QuestController.getShopPrecon("Abzan Armor [TDC] [2025]"));
        assertNull(QuestController.getShopPrecon("Abzan Armor"));
    }

    @Test
    public void editingABoughtPreconLeavesTheShopDeckAlone() {
        final QuestController quest = Mockito.mock(QuestController.class);
        Mockito.when(quest.getAssets()).thenReturn(new QuestAssets());
        Mockito.when(quest.getMyDecks()).thenReturn(new QuestDeckMap(new HashMap<>()));
        final PreconDeck precon = QuestController.getShopPrecon("Arcane Wizardry [C17] [2017]");
        final int shopCards = precon.getDeck().getMain().countAll();

        new QuestUtilCards(quest).buyPreconDeck(precon, 0).getMain().clear();

        assertEquals(precon.getDeck().getMain().countAll(), shopCards);
    }
}
