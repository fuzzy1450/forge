package forge.ai.ability;

import forge.ai.AITest;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import java.util.List;

/**
 * A Mutagen token ("{1}, {T}, Sacrifice this token: Put a +1/+1 counter on target creature. Activate only as a sorcery.")
 * can do nothing else. The AI does not give up a permanent for its own counters (ComputerUtilCost.checkSacrificeCost), so
 * it refused every one of them, and most were still in play when the game was over. Now it uses them up in its second main
 * phase, with the mana that is left after its spells.
 * The AI is player 1 on the Default profile.
 */
public class MutagenTokenAiTest extends AITest {
    private static final String MUTAGEN = "c_a_mutagen_sac";

    @Test
    public void manaLeftOverUsesTheTokenOnTheBestCreature() {
        // red before the rule: CantPlayAi
        final Player ai = setup(PhaseType.MAIN2);
        addCard("Forest", ai);
        addCard("Grizzly Bears", ai);
        final Card best = addCard("Hill Giant", ai);
        final SpellAbility mutate = counters(addToken(MUTAGEN, ai), ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, decision(mutate));
        AssertJUnit.assertEquals(best, mutate.getTargetCard());
    }

    @Test
    public void aTurnCastsTheSpellAndThenUsesATokenWithTheRest() {
        // red before the rule: both tokens are still there
        final Player ai = setup(PhaseType.MAIN1);
        final Game game = ai.getGame();
        addCards("Forest", 3, ai);
        addCard("Hill Giant", ai);
        addCardToZone("Grizzly Bears", ai, ZoneType.Hand);
        final List<Card> tokens = addTokens(MUTAGEN, 2, ai);
        playTurn(game);
        AssertJUnit.assertEquals(1, countCardsWithName(game, "Grizzly Bears"));
        AssertJUnit.assertEquals(1, tokens.stream().filter(Card::isInPlay).count());
        AssertJUnit.assertEquals(1, ai.getCreaturesInPlay().stream().mapToInt(c -> c.getCounters(CounterEnumType.P1P1)).sum());
    }

    @Test
    public void aTurnThatNeedsItsManaForTwoSpellsKeepsTheToken() {
        // a guard: the spells come first, although each of these two alone would leave mana for the token
        final Player ai = setup(PhaseType.MAIN1);
        final Game game = ai.getGame();
        addCards("Forest", 5, ai);
        addCard("Hill Giant", ai);
        addCardToZone("Grizzly Bears", ai, ZoneType.Hand);
        addCardToZone("Centaur Courser", ai, ZoneType.Hand);
        final Card token = addToken(MUTAGEN, ai);
        playTurn(game);
        AssertJUnit.assertEquals(1, countCardsWithName(game, "Grizzly Bears"));
        AssertJUnit.assertEquals(1, countCardsWithName(game, "Centaur Courser"));
        AssertJUnit.assertTrue(token.isInPlay());
    }

    @Test
    public void aSpellThatSortsLastComesFirstToo() {
        // red without AIActivateLast on the token: a card with AI:RemoveDeck:All sorts behind the abilities
        final Player ai = setup(PhaseType.MAIN2);
        final Game game = ai.getGame();
        addCards("Forest", 2, ai);
        addCard("Grizzly Bears", ai);
        addCardToZone("Sylvan Library", ai, ZoneType.Hand);
        final Card token = addToken(MUTAGEN, ai);
        playTurn(game);
        AssertJUnit.assertEquals(1, countCardsWithName(game, "Sylvan Library"));
        AssertJUnit.assertTrue(token.isInPlay());
    }

    @Test
    public void aTurnUsesFourTokensBesideAnInstant() {
        // one land is enough for the instant and four pay for the tokens; the search compares that with holding the mana
        final Player ai = setup(PhaseType.MAIN2);
        final Game game = ai.getGame();
        addCards("Forest", 6, ai);
        addCard("Hill Giant", ai);
        addCardToZone("Giant Growth", ai, ZoneType.Hand);
        final List<Card> tokens = addTokens(MUTAGEN, 4, ai);
        playTurn(game);
        AssertJUnit.assertEquals(0, tokens.stream().filter(Card::isInPlay).count());
    }

    @Test
    public void aTurnKeepsTheOnlyLandForAnInstant() {
        // a guard: the search does not bring back a use that the rule refused
        final Player ai = setup(PhaseType.MAIN2);
        final Game game = ai.getGame();
        addCard("Forest", ai);
        addCard("Hill Giant", ai);
        addCardToZone("Giant Growth", ai, ZoneType.Hand);
        final Card token = addToken(MUTAGEN, ai);
        playTurn(game);
        AssertJUnit.assertTrue(token.isInPlay());
    }

    @Test
    public void waitsForTheSecondMainPhase() {
        // a guard: what the turn still needs is known only then
        final Player ai = setup(PhaseType.MAIN1);
        addCard("Forest", ai);
        addCard("Grizzly Bears", ai);
        AssertJUnit.assertFalse(decision(counters(addToken(MUTAGEN, ai), ai)).willingToPlay());
    }

    @DataProvider
    public Object[][] cardsInHand() {
        return new Object[][] {
            // an instant or a flash creature is for the opponent's turn
            {"Giant Growth", 1, false}, {"Giant Growth", 2, true}, {"Briarpack Alpha", 4, false}, {"Briarpack Alpha", 5, true},
            // one that three lands cannot pay for keeps nothing
            {"Briarpack Alpha", 3, true},
            // a sorcery that is still in hand now is not cast this turn: its mana would be lost
            {"Overrun", 5, true}
        };
    }

    @Test(dataProvider = "cardsInHand")
    public void onlyAnInstantInHandKeepsItsMana(final String name, final int lands, final boolean leftOver) {
        final Player ai = setup(PhaseType.MAIN2);
        addCards("Forest", lands, ai);
        addCard("Forest", ai).setTapped(true);
        addCard("Grizzly Bears", ai);
        addCardToZone(name, ai, ZoneType.Hand);
        AssertJUnit.assertEquals(leftOver, decision(counters(addToken(MUTAGEN, ai), ai)).willingToPlay());
    }

    @DataProvider
    public Object[][] sourcesNotToCountOn() {
        // it came this turn; it needs five lands; it would be used up; its mana is for its controller's own turn
        return new Object[][] { {"Llanowar Elves"}, {"Temple of the False God"}, {"Lotus Petal"}, {"Vivi Ornitier"} };
    }

    @Test(dataProvider = "sourcesNotToCountOn")
    public void anInstantKeepsTheOnlyLandToCountOn(final String name) {
        final Player ai = setup(PhaseType.MAIN2);
        addCard("Forest", ai);
        addCard(name, ai);
        addCard("Grizzly Bears", ai);
        addCardToZone("Giant Growth", ai, ZoneType.Hand);
        AssertJUnit.assertFalse(decision(counters(addToken(MUTAGEN, ai), ai)).willingToPlay());
    }

    @DataProvider
    public Object[][] besideSuppressionField() {
        return new Object[][] { {"Giant Growth", true}, {"Naturalize", false} };
    }

    @Test(dataProvider = "besideSuppressionField")
    public void everyLandThatPaysIsMissingForAnInstant(final String name, final boolean leftOver) {
        // the ability costs {3}: three of the four lands
        final Player ai = setup(PhaseType.MAIN2);
        addCard("Suppression Field", ai.getSingleOpponent());
        addCards("Forest", 4, ai);
        addCard("Grizzly Bears", ai);
        addCardToZone(name, ai, ZoneType.Hand);
        AssertJUnit.assertEquals(leftOver, decision(counters(addToken(MUTAGEN, ai), ai)).willingToPlay());
    }

    @Test
    public void aLandPaysForItAndNotATreasure() {
        final Player ai = setup(PhaseType.MAIN2);
        addCard("Grizzly Bears", ai);
        final Card forest = addCard("Forest", ai);
        forest.setTapped(true);
        final SpellAbility mutate = counters(addToken(MUTAGEN, ai), ai);
        AssertJUnit.assertFalse("no mana", decision(mutate).willingToPlay());
        final Card treasure = addToken("c_a_treasure_sac", ai);
        AssertJUnit.assertFalse("a Treasure keeps for a better use", decision(mutate).willingToPlay());
        forest.setTapped(false);
        AssertJUnit.assertTrue(decision(mutate).willingToPlay());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, mutate, null));
        AssertJUnit.assertTrue(forest.isTapped());
        AssertJUnit.assertTrue(treasure.isInPlay());
    }

    @DataProvider
    public Object[][] sourcesThatCannotPayNow() {
        // it came this turn; nothing else is there to pay for it; it needs five lands; its mana is for creature spells
        return new Object[][] { {"Llanowar Elves"}, {"Simic Signet"}, {"Temple of the False God"}, {"Ancient Ziggurat"} };
    }

    @Test(dataProvider = "sourcesThatCannotPayNow")
    public void aTreasureDoesNotPayBesideASourceThatCannot(final String name) {
        final Player ai = setup(PhaseType.MAIN2);
        addCard("Grizzly Bears", ai);
        addToken("c_a_treasure_sac", ai);
        addCard(name, ai);
        AssertJUnit.assertFalse(decision(counters(addToken(MUTAGEN, ai), ai)).willingToPlay());
    }

    @Test
    public void anInstantKeepsALandAndASolRing() {
        // three mana from two permanents
        final Player ai = setup(PhaseType.MAIN2);
        addCard("Mountain", ai);
        addCard("Sol Ring", ai);
        addCard("Grizzly Bears", ai);
        addCardToZone("Chaos Warp", ai, ZoneType.Hand);
        AssertJUnit.assertFalse(decision(counters(addToken(MUTAGEN, ai), ai)).willingToPlay());
    }

    @Test
    public void bothManaOfASolRingAreUsed() {
        final Player ai = setup(PhaseType.MAIN2);
        final Game game = ai.getGame();
        addCard("Sol Ring", ai);
        addCard("Grizzly Bears", ai);
        final List<Card> tokens = addTokens(MUTAGEN, 2, ai);
        playTurn(game);
        AssertJUnit.assertEquals(0, tokens.stream().filter(Card::isInPlay).count());
    }

    @Test
    public void needsNoManaWithMutagenMan() {
        // red before the rule: he takes the {1} off the ability, and the instant keeps its land
        final Player ai = setup(PhaseType.MAIN2);
        addCard("Mutagen Man, Living Ooze", ai);
        addCard("Forest", ai);
        addCardToZone("Giant Growth", ai, ZoneType.Hand);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, decision(counters(addToken(MUTAGEN, ai), ai)));
    }

    @Test
    public void waitsForACreatureThatCanUseTheCounter() {
        final Player ai = setup(PhaseType.MAIN2);
        addCard("Forest", ai);
        final SpellAbility mutate = counters(addToken(MUTAGEN, ai), ai);
        AssertJUnit.assertFalse("no creature", decision(mutate).willingToPlay());
        final Card asleep = addCard("Hill Giant", ai);
        asleep.setTapped(true);
        addCard("Claustrophobia", ai.getSingleOpponent()).attachToEntity(asleep, null, true);
        AssertJUnit.assertFalse("a creature that stays tapped", decision(mutate).willingToPlay());
        final Card awake = addCard("Grizzly Bears", ai);
        AssertJUnit.assertTrue(decision(mutate).willingToPlay());
        AssertJUnit.assertEquals(awake, mutate.getTargetCard());
    }

    @Test
    public void notForACreatureThatLeavesAtTheEndOfTheTurn() {
        final Player ai = setup(PhaseType.MAIN2);
        addCard("Forest", ai);
        addCard("Grizzly Bears", ai);
        final SpellAbility mutate = counters(addToken(MUTAGEN, ai), ai);
        AssertJUnit.assertTrue(decision(mutate).willingToPlay());
        addCard("Ball Lightning", ai);
        AssertJUnit.assertFalse(decision(mutate).willingToPlay() && mutate.getTargetCard().getName().equals("Ball Lightning"));
    }

    @DataProvider
    public Object[][] worthMoreThanTheirCounters() {
        return new Object[][] { {"Captivating Cave"}, {"Room of Refuge"}, {"Implement of Ferocity"}, {"Ecologist's Terrarium"} };
    }

    @Test(dataProvider = "worthMoreThanTheirCounters")
    public void otherPermanentsAreNotGivenUp(final String name) {
        // a guard: the same cost on a land or a card that did something else
        final Player ai = setup(PhaseType.MAIN2);
        addCards("Forest", 8, ai);
        addCard("Grizzly Bears", ai);
        AssertJUnit.assertFalse(decision(counters(addCard(name, ai), ai)).willingToPlay());
    }

    private Player setup(final PhaseType phase) {
        final Game game = initAndCreateGame();
        for (final Player p : game.getPlayers()) {
            ((LobbyPlayerAi) p.getLobbyPlayer()).setAiProfile("Default");
            fillLibrary(p, 10);
        }
        final Player ai = game.getPlayers().get(1);
        game.getPhaseHandler().devModeSet(phase, ai);
        return ai;
    }

    /** The rest of the turn as a real game plays it, Monte Carlo search included. */
    private void playTurn(final Game game) {
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        game.getAction().checkStateEffects(true);
        playUntilNextTurn(game);
    }

    private static SpellAbility counters(final Card source, final Player ai) {
        for (final SpellAbility ability : source.getSpellAbilities()) {
            if (ability.isActivatedAbility() && ability.getApi() == ApiType.PutCounter) {
                ability.setActivatingPlayer(ai);
                return ability;
            }
        }
        throw new AssertionError("no counter ability on " + source);
    }

    private static AiPlayDecision decision(final SpellAbility sa) {
        final Player ai = sa.getActivatingPlayer();
        ai.getGame().getAction().checkStateEffects(true);
        return ((PlayerControllerAi) ai.getController()).getAi().canPlaySa(sa);
    }
}
