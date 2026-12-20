package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Abundant Harvest (dead-card batch 6, row 8; dino-test d0ab7cb7, Gishath, Sun's Avatar). "Choose land or nonland.
 * Reveal cards from the top of your library until you reveal a card of the chosen kind. Put that card into your hand
 * and the rest on the bottom of your library in a random order." {G} sorcery, AI:RemoveDeck:All. Under Flat MC the
 * hint made it a play for the rollouts alone (no readmit row), discovery never offered it (its DigUntil modes are
 * choices, not subs), ChooseGenericAi.checkApiLogic refused it behind the hint (no AILogic, CantPlayAi), and the
 * choice at resolution was DigLand, always. The fix: a RemoveDeckFilter readmit case and two name gates in
 * ChooseGenericAi (SpecialCardAi.AbundantHarvest), the choice through batch 5's Abundance.chooseKind. Red before the
 * fix: castsWithAForest, readmittedUnderFlatMc, walkApprovesTheCast, choosesNonlandWithSevenLands and
 * missingKindGivesWay. Guards, green before and after: choosesLandWhenLandLight, refusesUnpayable,
 * refusesWithOneCardLibrary, refusesWithThreeCardLibrary and highwayRobberyKeepsItsStockPath.
 */
public class AbundantHarvestAiTest extends AITest {

    private static final String CARD = "Abundant Harvest";
    private static final String[] LIBRARY = {"Forest", "Grizzly Bears", "Forest", "Runeclaw Bear"};

    @Test
    public void castsWithAForest() throws ReflectiveOperationException {
        // red before the fix: ChooseGenericAi.checkApiLogic's no-AILogic fallthrough answered CantPlayAi
        Player ai = setup(1, LIBRARY);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai));
    }

    @Test
    public void readmittedUnderFlatMc() {
        // red before the fix: hinted with no readmit row, so a play for the rollouts alone
        Player ai = setup(1, LIBRARY);
        SpellAbility cast = spell(ai);
        AssertJUnit.assertFalse("Abundant Harvest is still only a play for the rollouts",
                brains(ai).isFlatMcOnlyPlay(cast));
        AssertJUnit.assertTrue(SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
    }

    @Test
    public void walkApprovesTheCast() throws ReflectiveOperationException {
        // red before the fix: the walk sent the hinted play to discovery only, which refused it (playKind OTHER, the
        // DigUntil modes are no sub-ability chain), so it was in neither list
        Player ai = setup(1, LIBRARY);
        Game game = ai.getGame();
        game.AI_TIMEOUT = Integer.MAX_VALUE;
        game.AI_CAN_USE_TIMEOUT = false;
        SpellAbility cast = spell(ai);
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(cast), extras);
        AssertJUnit.assertTrue("the walk does not approve the cast; approved " + approved + ", discovered " + extras,
                approved.contains(cast));
        AssertJUnit.assertFalse("an approved line is not a discovered one as well: " + extras, extras.contains(cast));
    }

    @Test
    public void choosesNonlandWithSevenLands() {
        // red before the fix: the logic == null fallthrough answered spells.get(0), DigLand
        Player ai = setup(7, LIBRARY);
        AssertJUnit.assertEquals("Card.nonLand", choose(ai).getParam("Valid"));
    }

    @Test
    public void choosesLandWhenLandLight() {
        // guard, green before and after: two Forests in play, none in hand, so a land (the stock answer too)
        Player ai = setup(2, LIBRARY);
        AssertJUnit.assertEquals("Card.Land", choose(ai).getParam("Valid"));
    }

    @Test
    public void missingKindGivesWay() {
        // red before the fix: land-light, but the library holds no land, so the choice is nonland; the stock DigLand
        // would reveal the whole library and put nothing in hand
        Player ai = setup(2, "Grizzly Bears", "Runeclaw Bear", "Giant Growth", "Llanowar Elves");
        AssertJUnit.assertEquals("Card.nonLand", choose(ai).getParam("Valid"));
    }

    @Test
    public void refusesUnpayable() throws ReflectiveOperationException {
        // guard: no Forest, no {G}
        Player ai = setup(0, LIBRARY);
        AssertJUnit.assertFalse(AiPlayDecision.WillPlay == canPlayAndPayFor(ai));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, spell(ai)));
    }

    @Test
    public void refusesWithOneCardLibrary() throws ReflectiveOperationException {
        // guard: the card it takes would leave the next draw step an empty library
        Player ai = setup(1, "Forest");
        AssertJUnit.assertFalse(AiPlayDecision.WillPlay == canPlayAndPayFor(ai));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, spell(ai)));
    }

    @Test
    public void refusesWithThreeCardLibrary() throws ReflectiveOperationException {
        // guard, the margin's edge: three cards is not more than LIBRARY_MARGIN (four, castsWithAForest, is)
        Player ai = setup(1, "Forest", "Grizzly Bears", "Forest");
        AssertJUnit.assertFalse(AiPlayDecision.WillPlay == canPlayAndPayFor(ai));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, spell(ai)));
    }

    @Test
    public void highwayRobberyKeepsItsStockPath() {
        // guard: another GenericChoice sorcery with no AILogic enters neither gate
        Player ai = setup(2, LIBRARY);
        addCard("Mountain", ai);
        Card robbery = addCardToZone("Highway Robbery", ai, ZoneType.Hand);
        SpellAbility sa = robbery.getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        AssertJUnit.assertEquals(ApiType.GenericChoice, sa.getApi());
        AssertJUnit.assertFalse(SpecialCardAi.AbundantHarvest.isOwnHandCast(ai, sa));
        AssertJUnit.assertFalse(SpecialCardAi.AbundantHarvest.isChoice(sa));
    }

    // ai: player 1 on the Default profile with Flat MC on, in its own Main 2, `forests` untapped Forests, Abundant
    // Harvest in hand, `library` from the top down
    private Player setup(int forests, String... library) {
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        brains(ai).setUseSimulation(null);
        AssertJUnit.assertTrue("Flat MC is off for the seat", brains(ai).flatMonteCarloActive());
        for (int i = 0; i < forests; i++) {
            addCard("Forest", ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        for (String name : library) {
            addCardToZone(name, ai, ZoneType.Library);
        }
        moveToMain2(game, ai);
        return ai;
    }

    private static SpellAbility spell(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                SpellAbility sa = c.getFirstSpellAbility();
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no " + CARD + " in hand");
        return null;
    }

    // the choice at resolution: ChooseGenericAi.chooseSingleSpellAbility over the spell's two DigUntil modes
    private static SpellAbility choose(Player ai) {
        SpellAbility sa = spell(ai);
        AssertJUnit.assertEquals(ApiType.GenericChoice, sa.getApi());
        List<SpellAbility> spells = new ArrayList<>(sa.getAdditionalAbilityList("Choices"));
        AssertJUnit.assertEquals(2, spells.size());
        ChooseGenericAi generic = (ChooseGenericAi) SpellApiToAi.Converter.get(sa);
        return generic.chooseSingleSpellAbility(ai, sa, spells, new HashMap<>());
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    private static AiPlayDecision canPlayAndPayFor(Player ai) throws ReflectiveOperationException {
        SpellAbility sa = spell(ai);
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }

    // AiController's walk (chooseSpellAbilitiesToPlayFromList, private) over `plays` as the main-phase search calls it
    // with discovery on: the plays the heuristics approve, the discovered ones added to `extras`
    @SuppressWarnings("unchecked")
    private static List<SpellAbility> walk(Player ai, List<SpellAbility> plays, List<SpellAbility> extras)
            throws ReflectiveOperationException {
        Method m = AiController.class.getDeclaredMethod("chooseSpellAbilitiesToPlayFromList", List.class,
                boolean.class, int.class, List.class);
        m.setAccessible(true);
        return (List<SpellAbility>) m.invoke(brains(ai), new ArrayList<>(plays), true, 4, extras);
    }
}
