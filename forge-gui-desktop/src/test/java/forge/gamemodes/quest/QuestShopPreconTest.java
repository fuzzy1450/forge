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

    // The fork asks for Adaptive Enchantment where upstream asks for Arcane Wizardry: res/quest/precons keeps fourteen
    // Commander precons under their old names (the simulator's harness, its determinism battery and its build smokes
    // read them there by name), Arcane Wizardry among them, and the shop finds such a file itself before it looks for
    // the renamed deck. Adaptive Enchantment is not one of the fourteen.
    @Test
    public void oldSaveNameFindsCommanderPrecon() {
        // older saves store the name without the " [SET] [YEAR]" suffix
        assertEquals(QuestController.getShopPrecon("Adaptive Enchantment").getName(), "Adaptive Enchantment [C18] [2018]");
        assertEquals(QuestController.getShopPrecon("Adaptive Enchantment [C18] [2018]").getName(),
                "Adaptive Enchantment [C18] [2018]");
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
