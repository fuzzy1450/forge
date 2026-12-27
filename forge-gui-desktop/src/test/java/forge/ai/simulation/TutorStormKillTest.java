package forge.ai.simulation;

import static org.testng.AssertJUnit.assertEquals;
import static org.testng.AssertJUnit.assertFalse;
import static org.testng.AssertJUnit.assertNull;
import static org.testng.AssertJUnit.assertSame;
import static org.testng.AssertJUnit.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import org.testng.annotations.Test;

import com.google.common.collect.Lists;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.game.Game;
import forge.game.GameRules;
import forge.game.GameStage;
import forge.game.GameType;
import forge.game.Match;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;

/**
 * A deck is a tutor storm ({@link ComboPlan.Kind#TUTOR_STORM}) only when one of its storm cards can kill in the format
 * it is played in. The AI holds the fast mana of such a deck until the storm count makes the finisher lethal, and the
 * only kill it knows is the life every copy takes: none for Brain Freeze and Empty the Warrens, 1 for Grapeshot, which
 * is enough against 20 life but not against the 40 of a Commander game. Held for a kill that cannot come, the fast mana
 * would stay in the hand all game.
 */
public class TutorStormKillTest extends AITest {
    private static final String TENDRILS = "Tendrils of Agony";
    private static final String GRAPESHOT = "Grapeshot";
    private static final String BRAIN_FREEZE = "Brain Freeze";
    private static final String EMPTY_THE_WARRENS = "Empty the Warrens";
    private static final String COUNTERSPELL = "Counterspell";

    /** Three tutors, ten cheap mana cards, and a win that needs no storm: Thassa's Oracle with Demonic Consultation. */
    private static final List<String> SPELLS = List.of("Demonic Tutor", "Diabolic Tutor", "Grim Tutor", "Sol Ring",
            "Mana Vault", "Mana Crypt", "Arcane Signet", "Fellwar Stone", "Mind Stone", "Lotus Petal", "Dark Ritual",
            "Chrome Mox", "Mox Diamond", "Sensei's Divining Top", "Thassa's Oracle", "Demonic Consultation");

    private Game game;
    private Player ai;

    private static AiController aiOf(final Player p) {
        return ((PlayerControllerAi) p.getController()).getAi();
    }

    private static boolean isTutorStorm(final Player p) {
        return ComboPlan.scan(p).has(ComboPlan.Kind.TUTOR_STORM);
    }

    /** The spells above, these cards, and forty lands. */
    private static Deck deckWith(final String... more) {
        final Deck deck = new Deck("ours");
        final List<String> spells = new ArrayList<>(SPELLS);
        Collections.addAll(spells, more);
        for (final String name : spells) {
            deck.getMain().add(name, 1);
        }
        deck.getMain().add("Island", 20);
        deck.getMain().add("Swamp", 20);
        return deck;
    }

    /** The AI's own second main phase of a Commander game, with the deck in its library. */
    private void commanderGame(final String... more) {
        gameWithCommanders(GameType.Commander, more);
    }

    /** The same in this variant, with its starting life. */
    private void gameWithCommanders(final GameType variant, final String... more) {
        final Deck ours = deckWith(more);
        ours.getOrCreate(DeckSection.Commander).add("Kinnan, Bonder Prodigy", 1);
        final Deck theirs = new Deck("theirs");
        theirs.getOrCreate(DeckSection.Commander).add("Azami, Lady of Scrolls", 1);
        final List<RegisteredPlayer> players = Lists.newArrayList(
                registered(theirs, variant).setPlayer(new LobbyPlayerAi("p2", null)),
                registered(ours, variant).setPlayer(new LobbyPlayerAi("p1", null)));
        final GameRules rules = new GameRules(variant);
        rules.addAppliedVariant(variant);
        game = new Game(players, rules, new Match(rules, players, "Test"));
        for (final Player p : game.getPlayers()) {
            p.initVariantsZones(p.getRegisteredPlayer());
        }
        game.setAge(GameStage.Play);
        setUp(ours);
    }

    private static RegisteredPlayer registered(final Deck deck, final GameType variant) {
        return RegisteredPlayer.forVariants(2, EnumSet.of(variant), deck, null, false, null, null);
    }

    /** The same in a game of 20 life. */
    private void twentyLifeGame(final String... more) {
        game = initAndCreateGame();
        setUp(deckWith(more));
    }

    private void setUp(final Deck deck) {
        for (final Player p : game.getPlayers()) {
            ((LobbyPlayerAi) p.getLobbyPlayer()).setAiProfile("Default");
        }
        ai = game.getPlayers().get(1);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai, 3);
        game.getPhaseHandler().onStackResolved();
        game.AI_TIMEOUT = Integer.MAX_VALUE;
        game.AI_CAN_USE_TIMEOUT = false;
        deck.getMain().toFlatList().forEach(card -> addCardToZone(card.getName(), ai, ZoneType.Library));
        fillLibrary(game.getPlayers().get(0), 40);
    }

    private Card inLibrary(final String name) {
        for (final Card c : ai.getCardsIn(ZoneType.Library)) {
            if (c.getName().equals(name)) {
                return c;
            }
        }
        throw new AssertionError(name + " is not in the library");
    }

    private Card move(final String name, final ZoneType to) {
        final Card c = inLibrary(name);
        ai.getZone(ZoneType.Library).remove(c);
        ai.getZone(to).add(c);
        return c;
    }

    /** A Commander game with Dark Ritual and Lotus Petal in the AI's hand and two lands in play. */
    private void fastManaInHand(final String slot) {
        commanderGame(slot);
        move("Sensei's Divining Top", ZoneType.Hand);
        move("Dark Ritual", ZoneType.Hand);
        move("Lotus Petal", ZoneType.Hand);
        move("Swamp", ZoneType.Battlefield).setSickness(false);
        move("Island", ZoneType.Battlefield).setSickness(false);
    }

    /** The card the AI plays now, null when it passes. */
    private String decide() {
        MyRandom.setRandom(new Random(7));
        final List<SpellAbility> choice = aiOf(ai).chooseSpellAbilityToPlay();
        return choice == null || choice.isEmpty() ? null : choice.get(0).getHostCard().getName();
    }

    // ------------------------------------------------------------------------------------ which decks are one

    @Test
    public void brainFreezeIsNoKillInCommander() {
        commanderGame(BRAIN_FREEZE);
        assertFalse(ComboPlan.scan(ai).summary(), isTutorStorm(ai));
    }

    @Test
    public void grapeshotIsNoKillInCommander() {
        commanderGame(GRAPESHOT);
        assertFalse(ComboPlan.scan(ai).summary(), isTutorStorm(ai));
    }

    @Test
    public void tendrilsKillsInCommander() {
        commanderGame(TENDRILS);
        assertTrue(ComboPlan.scan(ai).summary(), isTutorStorm(ai));
    }

    @Test
    public void grapeshotKillsAtTwentyLife() {
        twentyLifeGame(GRAPESHOT);
        assertTrue(ComboPlan.scan(ai).summary(), isTutorStorm(ai));
    }

    @Test
    public void brainFreezeIsNoKillAtTwentyLife() {
        twentyLifeGame(BRAIN_FREEZE);
        assertFalse(ComboPlan.scan(ai).summary(), isTutorStorm(ai));
    }

    @Test
    public void emptyTheWarrensIsNoKillAtTwentyLife() {
        twentyLifeGame(EMPTY_THE_WARRENS);
        assertFalse(ComboPlan.scan(ai).summary(), isTutorStorm(ai));
    }

    /** One storm card that kills makes the deck a tutor storm; the others are finishers beside it, as they always were. */
    @Test
    public void theOtherStormCardsArePayoffsBesideAKill() {
        commanderGame(TENDRILS, BRAIN_FREEZE);
        for (final ComboPlan.Combo combo : ComboPlan.scan(ai).getCombos()) {
            if (combo.kind == ComboPlan.Kind.TUTOR_STORM) {
                assertEquals(Set.of(TENDRILS, BRAIN_FREEZE), combo.payoffs);
                return;
            }
        }
        throw new AssertionError("no tutor storm: " + ComboPlan.scan(ai).summary());
    }

    /**
     * A simulation copy reads the deck as its game does: the life a kill has to take comes from the rules, which both
     * games share.
     */
    @Test
    public void aCopyOfACommanderGameReadsTheDeckAsTheGameDoes() {
        commanderGame(GRAPESHOT);
        final Player copy = new GameSimulator(game, ai).getSimulatedAiPlayer();
        assertEquals("the starting life in the game", 40, ai.getStartingLife());
        assertEquals("the starting life in its copy", 40, copy.getStartingLife());
        assertSame(game.getRules(), copy.getGame().getRules());

        copy.setStartingLife(20); // where Grapeshot is a kill: the scan asks the rules, not the player
        assertFalse(ComboPlan.scan(copy).summary(), isTutorStorm(copy));
    }

    /**
     * The plan of a deck list is kept from game to game. The same list with a commander is a tutor storm at the 20 life
     * of Duel Commander and none at the 40 of a Commander game, so each format needs a plan of its own.
     */
    @Test
    public void aPlanReadInOneFormatIsNotThePlanOfAnother() {
        gameWithCommanders(GameType.DuelCommander, GRAPESHOT);
        assertEquals(20, ai.getStartingLife());
        assertTrue(DeckPlan.forSetting("auto", ai).combos.has(ComboPlan.Kind.TUTOR_STORM));

        gameWithCommanders(GameType.Commander, GRAPESHOT);
        assertEquals(40, ai.getStartingLife());
        assertFalse(DeckPlan.forSetting("auto", ai).combos.has(ComboPlan.Kind.TUTOR_STORM));
    }

    // ------------------------------------------------------------------------------------ what follows from it

    /** In the game of a rollout the AI holds the fast mana of a tutor storm, and of no other deck. */
    @Test(timeOut = 120_000)
    public void aRolloutPlaysTheFastManaOfADeckWithoutAKill() {
        fastManaInHand(COUNTERSPELL);
        game.markAsSimulationCopy();
        assertEquals("the same deck without a storm card", "Lotus Petal", decide());

        fastManaInHand(BRAIN_FREEZE);
        game.markAsSimulationCopy();
        assertEquals("Lotus Petal", decide());
    }

    /** The AI holds it where Monte Carlo is switched on for it, too. */
    @Test(timeOut = 300_000)
    public void monteCarloPlaysTheFastManaOfADeckWithoutAKill() {
        fastManaInHand(COUNTERSPELL);
        aiOf(ai).setFlatMonteCarloOverride(true);
        assertEquals("the same deck without a storm card", "Lotus Petal", decide());

        fastManaInHand(BRAIN_FREEZE);
        aiOf(ai).setFlatMonteCarloOverride(true);
        assertTrue(aiOf(ai).flatMonteCarloActive());
        assertEquals("Lotus Petal", decide());
    }

    /**
     * With Thassa's Oracle in hand a tutor finds the card that the combo is missing; for a deck that prepares a storm
     * kill fast mana comes first.
     */
    @Test
    public void aTutorFindsFastManaFirstOnlyForAKill() {
        final List<ZoneType> library = List.of(ZoneType.Library);
        commanderGame(TENDRILS);
        move("Thassa's Oracle", ZoneType.Hand);
        CardCollection found = vaultAndConsultation();
        assertSame(found.get(0), aiOf(ai).deckPlan(ai).combos.choose(ai, ZoneType.Hand, library, found));

        commanderGame(BRAIN_FREEZE);
        move("Thassa's Oracle", ZoneType.Hand);
        found = vaultAndConsultation();
        assertNull(aiOf(ai).deckPlan(ai).combos.choose(ai, ZoneType.Hand, library, found));
        assertSame(found.get(1), aiOf(ai).deckPlan(ai).tutorPick(ai, found));
    }

    private CardCollection vaultAndConsultation() {
        return new CardCollection(List.of(inLibrary("Mana Vault"), inLibrary("Demonic Consultation")));
    }

    /**
     * Before a game the AI names the cards of its deck that it cannot play well, but not the pieces of its combos:
     * Infernal Tutor is one with a storm kill to find, and in a Commander game Grapeshot is none.
     */
    @Test
    public void theAiComplainsAboutInfernalTutorUnlessItFindsAKill() {
        assertFalse(complainsAboutInfernalTutor(TENDRILS));
        assertTrue(complainsAboutInfernalTutor(GRAPESHOT));
    }

    private boolean complainsAboutInfernalTutor(final String finisher) {
        commanderGame(finisher);
        final PlayerControllerAi controller = (PlayerControllerAi) ai.getController();
        controller.getAi().setFlatMonteCarloOverride(true);
        return controller.complainCardsCantPlayWell(deckWith(finisher, "Infernal Tutor")).values().stream()
                .anyMatch(cards -> cards.stream().anyMatch(card -> card.getName().equals("Infernal Tutor")));
    }
}
