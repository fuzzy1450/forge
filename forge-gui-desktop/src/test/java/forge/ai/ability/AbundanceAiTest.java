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
import forge.game.ability.AbilityFactory;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.player.Player;
import forge.game.replacement.ReplacementEffect;
import forge.game.replacement.ReplacementType;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Abundance (dead-card batch 5, row 8). Its AI:RemoveDeck:All kept every Flat MC seat's heuristics off the cast
 * (AiController.isFlatMcOnlyPlay: hinted, no readmit row), and discovery never offers a plain enchantment, so the
 * cast never reached the rollouts. On the battlefield it would have been a blank: its optional Draw replacement is a
 * GenericChoice with no AILogic, which ChooseGenericAi.checkApiLogic refused (CantPlayAi) on every draw, and whose
 * no-logic choice was DigLand, always. The fix drops the hint and name-gates both ChooseGenericAi answers
 * (SpecialCardAi.Abundance). The draws below go through the player's own draw (Player.drawCard), so the replacement
 * handler, PlayerControllerAi.confirmReplacementEffect, aiShouldRun, checkApiLogic and, at resolution,
 * chooseSingleSpellAbility are all on the path. Guards, green before the fix and after: the canPlayAndPayFor WillPlay
 * of the first test, the second-copy pin (NonStackingEffect) and Jinnie Fay's stock answers.
 */
public class AbundanceAiTest extends AITest {

    private static final String CARD = "Abundance";

    @Test
    public void castsInOurMainTwoWithFourForests() throws ReflectiveOperationException {
        // red before the fix: hinted, so a play for the rollouts alone (isFlatMcOnlyPlay true). The WillPlay is a
        // guard: PermanentNoncreatureAi's stock approval and canPayCost pass with the hint present too. This is also
        // the pin of the dropped script line: an upstream rewrite that restores AI:RemoveDeck:All turns it red
        Player ai = setup(4);
        Game game = ai.getGame();
        game.AI_FLAT_MONTE_CARLO = true;
        brains(ai).setUseSimulation(null);
        if (!brains(ai).flatMonteCarloActive()) {
            return; // the profile of the test run has it off: nothing to show
        }
        AssertJUnit.assertFalse("Abundance is still only a play for the rollouts", brains(ai).isFlatMcOnlyPlay(spell(ai)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai));
    }

    @Test
    public void takesTheReplacementAndDigsALandWhenLandLight() {
        // red before the fix: aiShouldRun answered false (checkApiLogic's CantPlayAi), and the draw took the top card
        Player ai = battlefield(2, 0);
        Card n1 = library(ai, "Grizzly Bears");
        Card n2 = library(ai, "Runeclaw Bear");
        Card n3 = library(ai, "Giant Growth");
        Card forest = library(ai, "Forest");
        Card marker = library(ai, "Llanowar Elves"); // below the Forest: the revealed cards go under it
        AssertJUnit.assertTrue("the replacement is declined", aiShouldRun(ai));

        ai.drawCard();
        CardCollectionView hand = ai.getCardsIn(ZoneType.Hand);
        AssertJUnit.assertEquals("hand " + hand, 1, hand.size());
        AssertJUnit.assertTrue("no Forest dug: hand " + hand, hand.contains(forest));
        CardCollectionView library = ai.getCardsIn(ZoneType.Library);
        AssertJUnit.assertEquals("library " + library, 4, library.size());
        AssertJUnit.assertSame("the card below the Forest is not on top: " + library, marker, library.get(0));
        List<Card> bottom = List.of(library.get(1), library.get(2), library.get(3));
        AssertJUnit.assertTrue("the revealed nonlands are not on the bottom: " + library,
                bottom.contains(n1) && bottom.contains(n2) && bottom.contains(n3));
    }

    @Test
    public void digsANonlandWhenLandsAreEnough() {
        // red before the fix: the replacement was declined and the draw took the top Forest
        Player ai = battlefield(7, 1);
        library(ai, "Forest");
        library(ai, "Forest");
        Card bears = library(ai, "Grizzly Bears");
        library(ai, "Runeclaw Bear");

        ai.drawCard();
        CardCollectionView hand = ai.getCardsIn(ZoneType.Hand);
        AssertJUnit.assertEquals("hand " + hand, 2, hand.size());
        AssertJUnit.assertTrue("not the first nonland: hand " + hand, hand.contains(bears));
    }

    @Test
    public void missingKindGivesWayToTheOther() {
        // land-light, but the library holds no land: the choice is nonland. Red before the fix: the stock choice was
        // spells.get(0), DigLand, which would reveal the whole library and put nothing in hand. The draw itself is
        // green on both sides (the unfixed AI declined the replacement and drew the same top card)
        Player ai = battlefield(2, 0);
        Card bears = library(ai, "Grizzly Bears");
        library(ai, "Runeclaw Bear");
        library(ai, "Giant Growth");
        SpellAbility choice = drawChoice(ai);
        List<SpellAbility> spells = new ArrayList<>(choice.getAdditionalAbilityList("Choices"));
        SpellAbility picked = generic(choice).chooseSingleSpellAbility(ai, choice, spells, new HashMap<>());
        AssertJUnit.assertEquals("Card.nonLand", picked.getParam("Valid"));

        ai.drawCard();
        AssertJUnit.assertTrue("not the first nonland: hand " + ai.getCardsIn(ZoneType.Hand),
                ai.getCardsIn(ZoneType.Hand).contains(bears));
    }

    @Test
    public void emptyLibraryReplacedDrawDoesNotLose() {
        // red before the fix: the replacement was declined, so the draw from an empty library lost the game at the
        // state-based check
        Player ai = battlefield(2, 0);
        AssertJUnit.assertTrue(ai.getCardsIn(ZoneType.Library).isEmpty());
        AssertJUnit.assertTrue("the replacement is declined", aiShouldRun(ai));

        ai.drawCard();
        ai.getGame().getAction().checkStateEffects(true);
        AssertJUnit.assertFalse("the player lost to its own empty library", ai.hasLost());
    }

    @Test
    public void decisionWalkApprovesAbundanceInMainTwo() throws ReflectiveOperationException {
        // red before the fix: the walk sent the hinted play to discovery only (isFlatMcOnlyPlay) and went on, so it
        // was never in the approved list (and a plain enchantment is no discovery either)
        Player ai = setup(4);
        Game game = ai.getGame();
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = Integer.MAX_VALUE;
        game.AI_CAN_USE_TIMEOUT = false;
        brains(ai).setUseSimulation(null);
        if (!brains(ai).flatMonteCarloActive()) {
            return; // the profile of the test run has it off: nothing to show
        }
        SpellAbility cast = spell(ai);
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(cast), extras);
        AssertJUnit.assertTrue("the walk does not approve the cast; approved " + approved + ", discovered " + extras,
                approved.contains(cast));
        AssertJUnit.assertFalse("an approved line is not a discovered one as well: " + extras, extras.contains(cast));
    }

    @Test
    public void secondCopyDoesntImpactGame() throws ReflectiveOperationException {
        // a pin, green before the fix and after: canPlaySa's NonStackingEffect check refuses a second copy
        Player ai = setup(4);
        addCard(CARD, ai);
        ai.getGame().AI_FLAT_MONTE_CARLO = true;
        brains(ai).setUseSimulation(null);
        AssertJUnit.assertEquals(AiPlayDecision.DoesntImpactGame, canPlayAndPayFor(ai));
    }

    @Test
    public void jinnieFayKeepsItsStockChoice() {
        // a guard, green before the fix and after: Jinnie Fay's optional replacement is a GenericChoice with no
        // AILogic too, and keeps the stock answers (checkApiLogic's CantPlayAi, so the replacement is declined, and
        // the first choice, Cat)
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        Card jinnie = addCard("Jinnie Fay, Jetmir's Second", ai);
        moveToMain2(game, ai);
        ReplacementEffect rep = replacement(jinnie, ReplacementType.CreateToken);
        SpellAbility choice = abilityOf(rep, ai);
        AssertJUnit.assertEquals(ApiType.GenericChoice, choice.getApi());
        AssertJUnit.assertTrue(choice.isReplacementAbility());
        AssertJUnit.assertFalse(SpecialCardAi.Abundance.isDrawChoice(choice));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, generic(choice).checkApiLogic(ai, choice).decision());
        AssertJUnit.assertFalse(brains(ai).aiShouldRun(rep, choice, jinnie, ai));
        List<SpellAbility> spells = new ArrayList<>(choice.getAdditionalAbilityList("Choices"));
        AssertJUnit.assertSame(spells.get(0), generic(choice).chooseSingleSpellAbility(ai, choice, spells,
                new HashMap<>()));
    }

    @Test
    public void isDrawChoiceNamesOnlyAbundancesReplacement() {
        // the gate: true for the replacement's own GenericChoice, false for a GenericChoice of Abundance's that is not
        // a replacement (a forged SA)
        Player ai = battlefield(2, 0);
        AssertJUnit.assertTrue(SpecialCardAi.Abundance.isDrawChoice(drawChoice(ai)));
        Card host = ai.getCardsIn(ZoneType.Battlefield, CARD).getFirst();
        SpellAbility forged = AbilityFactory.getAbility("DB$ GenericChoice | Choices$ DigLand,DigNonland | Defined$ You",
                host);
        forged.setActivatingPlayer(ai);
        AssertJUnit.assertEquals(ApiType.GenericChoice, forged.getApi());
        AssertJUnit.assertFalse(forged.isReplacementAbility());
        AssertJUnit.assertFalse(SpecialCardAi.Abundance.isDrawChoice(forged));
    }

    // ai: player 1 on the Default profile in its own Main 2, `forests` untapped Forests, Abundance in hand
    private Player setup(int forests) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < forests; i++) {
            addCard("Forest", ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    // ai: player 1 on the Default profile in its own Main 2, Abundance on the battlefield, `inPlay` Forests on the
    // battlefield and `inHand` in hand, an empty library
    private Player battlefield(int inPlay, int inHand) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCard(CARD, ai);
        for (int i = 0; i < inPlay; i++) {
            addCard("Forest", ai);
        }
        for (int i = 0; i < inHand; i++) {
            addCardToZone("Forest", ai, ZoneType.Hand);
        }
        moveToMain2(game, ai);
        return ai;
    }

    // a card put under the library's current cards (the first one put is the top)
    private Card library(Player ai, String name) {
        return addCardToZone(name, ai, ZoneType.Library);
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

    private static ReplacementEffect replacement(Card host, ReplacementType mode) {
        for (ReplacementEffect re : host.getReplacementEffects()) {
            if (re.getMode() == mode) {
                return re;
            }
        }
        AssertJUnit.fail("no " + mode + " replacement on " + host);
        return null;
    }

    // the replacement's ability as ReplacementHandler.executeReplacement hands it to the optional decider
    private static SpellAbility abilityOf(ReplacementEffect rep, Player ai) {
        SpellAbility sa = rep.ensureAbility();
        sa.setReplacementEffect(rep);
        sa.setActivatingPlayer(ai);
        return sa;
    }

    // the Draw replacement's GenericChoice of the Abundance on our battlefield
    private static SpellAbility drawChoice(Player ai) {
        Card host = ai.getCardsIn(ZoneType.Battlefield, CARD).getFirst();
        return abilityOf(replacement(host, ReplacementType.Draw), ai);
    }

    // what confirmReplacementEffect answers for the Draw replacement
    private static boolean aiShouldRun(Player ai) {
        Card host = ai.getCardsIn(ZoneType.Battlefield, CARD).getFirst();
        ReplacementEffect rep = replacement(host, ReplacementType.Draw);
        return brains(ai).aiShouldRun(rep, abilityOf(rep, ai), host, ai);
    }

    private static ChooseGenericAi generic(SpellAbility sa) {
        return (ChooseGenericAi) SpellApiToAi.Converter.get(sa);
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
