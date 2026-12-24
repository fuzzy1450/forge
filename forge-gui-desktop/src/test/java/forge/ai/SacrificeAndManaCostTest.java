package forge.ai;

import static org.testng.AssertJUnit.assertEquals;
import static org.testng.AssertJUnit.assertFalse;
import static org.testng.AssertJUnit.assertTrue;

import java.util.List;
import java.util.Random;
import java.util.Set;

import org.testng.annotations.Test;

import forge.ai.AiCardMemory.MemorySet;
import forge.ai.simulation.ActivationGuard;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;

/**
 * A cost can ask for both mana and a sacrifice (Deadly Dispute). The mana is paid first, so what is used up for it (a
 * Treasure, the creature given to Phyrexian Altar) is gone when the sacrifice is paid, which needs another permanent.
 */
public class SacrificeAndManaCostTest extends AITest {
    private static final String DISPUTE = "Deadly Dispute";
    private static final String TREASURE = "c_a_treasure_sac";
    private static final String CLUE = "c_a_clue_draw";
    private static final String FOOD = "c_a_food_sac";
    private static final String SPAWN = "c_0_1_eldrazi_spawn_sac";
    // the AI picks at random among equally marked permanents
    private static final int SEEDS = 12;

    private Game game;
    private Player ai;

    private void start(final long seed) {
        // small seeds of Random start out alike
        MyRandom.setRandom(new Random(seed * 0x9E3779B97F4A7C15L));
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        // without a profile every token counts as expendable
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (final Player p : game.getPlayers()) {
            fillLibrary(p, 10);
        }
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
    }

    private SpellAbility inHand(final String name) {
        final SpellAbility sa = addCardToZone(name, ai, ZoneType.Hand).getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        return sa;
    }

    private SpellAbility ability(final Card c) {
        final SpellAbility sa = c.getNonManaAbilities().stream().filter(SpellAbility::isActivatedAbility).findFirst().orElseThrow();
        sa.setActivatingPlayer(ai);
        return sa;
    }

    private Card creature(final String name) {
        final Card c = addCard(name, ai);
        c.setSickness(false);
        return c;
    }

    private List<Card> fodder(final int amount) {
        final List<Card> bears = addCards("Runeclaw Bear", amount, ai);
        bears.forEach(c -> c.setSVar("SacMe", "1"));
        return bears;
    }

    private boolean canPay(final SpellAbility sa) {
        return ComputerUtilCost.canPayCost(sa, ai, false);
    }

    private AiPlayDecision judge(final SpellAbility sa) {
        return ((PlayerControllerAi) ai.getController()).getAi().canPlaySa(sa);
    }

    private boolean cast(final SpellAbility sa) {
        return ComputerUtil.handlePlayingSpellAbility(ai, sa, null);
    }

    private static int left(final List<Card> cards) {
        return (int) cards.stream().filter(Card::isInPlay).count();
    }

    @Test
    public void oneTreasureDoesNotPayForBoth() {
        start(0);
        addCard("Swamp", ai);
        final Card treasure = addToken(TREASURE, ai);
        final SpellAbility sa = inHand(DISPUTE);

        assertFalse("the Treasure is either the second mana or the sacrifice", canPay(sa));

        assertFalse("nor when it is tried all the same", cast(sa));
        assertTrue(treasure.isInPlay());
        assertEquals(1, countCardsWithName(game, DISPUTE, ZoneType.Hand));
    }

    @Test
    public void withTwoTreasuresOnePaysManaAndTheOtherIsSacrificed() {
        for (int seed = 0; seed < SEEDS; seed++) {
            start(seed);
            addCard("Swamp", ai);
            final List<Card> treasures = addTokens(TREASURE, 2, ai);
            final SpellAbility sa = inHand(DISPUTE);

            assertTrue(canPay(sa));
            assertEquals(AiPlayDecision.WillPlay, judge(sa));
            assertTrue(cast(sa));
            assertEquals("both are used up, seed " + seed, 0, left(treasures));
        }
    }

    @Test
    public void withEnoughLandsTheTreasureIsSacrificed() {
        start(0);
        final List<Card> swamps = addCards("Swamp", 2, ai);
        final Card treasure = addToken(TREASURE, ai);
        final SpellAbility sa = inHand(DISPUTE);

        assertTrue(canPay(sa));
        assertEquals(AiPlayDecision.WillPlay, judge(sa));
        assertTrue(cast(sa));
        assertFalse(treasure.isInPlay());
        assertTrue(swamps.stream().allMatch(Card::isTapped));
    }

    @Test
    public void aClueIsSacrificedWhenTheTreasureIsNeededForMana() {
        for (int seed = 0; seed < SEEDS; seed++) {
            start(seed);
            addCard("Swamp", ai);
            final List<Card> tokens = List.of(addToken(TREASURE, ai), addToken(CLUE, ai));
            final SpellAbility sa = inHand(DISPUTE);

            assertTrue(canPay(sa));
            assertEquals(AiPlayDecision.WillPlay, judge(sa));
            assertTrue(cast(sa));
            assertEquals("both are used up, seed " + seed, 0, left(tokens));
        }
    }

    @Test
    public void aGoodCreatureIsNotGivenUpInPlaceOfTheTreasure() {
        start(0);
        addCard("Swamp", ai);
        addToken(TREASURE, ai);
        creature("Serra Angel");
        final SpellAbility sa = inHand(DISPUTE);

        assertTrue("the rules allow it", canPay(sa));
        assertFalse("but the Angel is worth more than two cards", judge(sa) == AiPlayDecision.WillPlay);
    }

    @Test
    public void aCreatureCanBeTappedForManaAndThenSacrificed() {
        start(0);
        addCards("Forest", 3, ai);
        final Card elves = creature("Llanowar Elves");
        final SpellAbility sa = inHand("Natural Order");

        assertTrue(canPay(sa));
        assertTrue(cast(sa));
        assertFalse(elves.isInPlay());
    }

    @Test
    public void anAltarDoesNotUseUpTheOnlyCreature() {
        start(0);
        addCard("Phyrexian Altar", ai);
        fodder(1);

        assertFalse(canPay(inHand("Village Rites")));
    }

    @Test
    public void anAltarLeavesTheCreatureThatIsSacrificed() {
        for (int seed = 0; seed < SEEDS; seed++) {
            start(seed);
            addCard("Phyrexian Altar", ai);
            final List<Card> bears = fodder(2);
            final SpellAbility sa = inHand("Village Rites");

            assertTrue(canPay(sa));
            assertTrue(cast(sa));
            assertEquals("one for the mana and one for the spell, seed " + seed, 0, left(bears));
        }
    }

    @Test
    public void anAltarCanBeUsedTwiceForOneSpell() {
        for (int seed = 0; seed < SEEDS; seed++) {
            start(seed);
            addCard("Phyrexian Altar", ai);
            final List<Card> bears = fodder(3);
            final SpellAbility sa = inHand("Altar's Reap");

            assertTrue(canPay(sa));
            assertTrue("seed " + seed, cast(sa));
            assertEquals("two for the mana and one for the spell, seed " + seed, 0, left(bears));
        }
    }

    // the AI spends a Treasure before it goes through a filter, but here the Treasure is what it can sacrifice

    @Test
    public void aFilterLandPaysForTheSacrificedTreasure() {
        start(0);
        final List<Card> lands = List.of(addCard("Swamp", ai), addCard("Darkwater Catacombs", ai));
        final Card treasure = addToken(TREASURE, ai);
        final SpellAbility sa = inHand(DISPUTE);

        assertTrue(canPay(sa));
        assertEquals(AiPlayDecision.WillPlay, judge(sa));
        assertTrue(cast(sa));
        assertFalse(treasure.isInPlay());
        assertTrue(lands.stream().allMatch(Card::isTapped));
    }

    @Test
    public void aSignetPaysForTheSacrificedSpawn() {
        start(0);
        final List<Card> sources = List.of(addCard("Swamp", ai), addCard("Dimir Signet", ai));
        final Card spawn = addToken(SPAWN, ai);
        final SpellAbility sa = inHand("Altar's Reap");

        assertTrue(canPay(sa));
        assertEquals(AiPlayDecision.WillPlay, judge(sa));
        assertTrue(cast(sa));
        assertFalse(spawn.isInPlay());
        assertTrue(sources.stream().allMatch(Card::isTapped));
    }

    @Test
    public void landsThatHurtPayForTheSacrificedTreasure() {
        start(0);
        addCard("Manabarbs", game.getPlayers().get(0));
        final List<Card> swamps = addCards("Swamp", 2, ai);
        final Card treasure = addToken(TREASURE, ai);
        final SpellAbility sa = inHand(DISPUTE);

        assertTrue(canPay(sa));
        assertTrue(cast(sa));
        assertFalse(treasure.isInPlay());
        assertTrue(swamps.stream().allMatch(Card::isTapped));
    }

    @Test
    public void xLeavesATreasureForTheMana() {
        start(0);
        final List<Card> treasures = addTokens(TREASURE, 3, ai);
        addCard("Runeclaw Bear", game.getPlayers().get(0));
        final SpellAbility sa = ability(creature("Grim Hireling"));

        assertEquals("the third one pays the black mana", 2, ComputerUtilCost.setMaxXValue(sa, ai, false));
        assertEquals(AiPlayDecision.WillPlay, judge(sa));
        assertTrue(cast(sa));
        assertEquals(0, left(treasures));
    }

    @Test
    public void xIsEveryTreasureWhenALandPays() {
        start(0);
        final Card swamp = addCard("Swamp", ai);
        final List<Card> treasures = addTokens(TREASURE, 3, ai);
        addCard("Hill Giant", game.getPlayers().get(0));
        final SpellAbility sa = ability(creature("Grim Hireling"));

        assertEquals(3, ComputerUtilCost.setMaxXValue(sa, ai, false));
        assertEquals(AiPlayDecision.WillPlay, judge(sa));
        assertTrue(cast(sa));
        assertEquals(0, left(treasures));
        assertTrue(swamp.isTapped());
    }

    @Test
    public void theGuardSeesTheCreatureThatIsReallySacrificed() {
        start(0);
        addCard("Swamp", ai);
        addToken(SPAWN, ai);
        creature("Serra Angel");
        final SpellAbility sa = ability(addCard("Vampiric Rites", ai));

        assertTrue(canPay(sa));
        assertEquals("the Spawn is needed for mana, so it is the Angel", "poor-sacrifice", ActivationGuard.problem(ai, sa));
        assertFalse(judge(sa) == AiPlayDecision.WillPlay);
    }

    @Test
    public void aCostPaidDuringAResolutionKeepsTheTreasureForTheMana() {
        for (int seed = 0; seed < SEEDS; seed++) {
            start(seed);
            final List<Card> tokens = List.of(addToken(TREASURE, ai), addToken(CLUE, ai));
            final SpellAbility sa = creature("Sokenzan Smelter").getTriggers().getFirst().ensureAbility();
            sa.setActivatingPlayer(ai);

            assertTrue("seed " + seed, ComputerUtil.playNoStack(ai, sa, game, true));
            assertEquals("both are used up, seed " + seed, 0, left(tokens));
            assertEquals(1, countCardsWithName(game, "Construct Token"));
        }
    }

    @Test
    public void aClueIsNotGivenUpForItsOwnMana() {
        start(0);
        final Card ironworks = addCard("Krark-Clan Ironworks", ai);
        final Card clue = addToken(CLUE, ai);
        final SpellAbility sa = ability(clue);

        assertFalse(canPay(sa));

        final Card food = addToken(FOOD, ai);
        assertTrue(canPay(sa));
        assertTrue(cast(sa));
        assertFalse(food.isInPlay());
        assertFalse(clue.isInPlay());
        assertTrue(ironworks.isInPlay());
    }

    @Test
    public void xIsNoMoreTreasuresThanTheKillTakes() {
        start(0);
        addCard("Swamp", ai);
        final List<Card> treasures = addTokens(TREASURE, 5, ai);
        final Card bear = addCard("Runeclaw Bear", game.getPlayers().get(0));
        final SpellAbility sa = ability(creature("Grim Hireling"));

        assertEquals(AiPlayDecision.WillPlay, judge(sa));
        assertEquals(2, (int) sa.getXManaCostPaid());
        assertTrue(cast(sa));
        assertEquals(3, left(treasures));
        playUntilStackClear(game);
        game.getAction().checkStateEffects(true);
        assertFalse(bear.isInPlay());
    }

    @Test
    public void damageAlreadyDoneLowersX() {
        start(0);
        addCard("Swamp", ai);
        final List<Card> treasures = addTokens(TREASURE, 5, ai);
        final Card giant = addCard("Hill Giant", game.getPlayers().get(0));
        giant.setDamage(2);
        final SpellAbility sa = ability(creature("Grim Hireling"));

        assertEquals(AiPlayDecision.WillPlay, judge(sa));
        assertTrue(cast(sa));
        assertEquals(4, left(treasures));
        playUntilStackClear(game);
        game.getAction().checkStateEffects(true);
        assertFalse(giant.isInPlay());
    }

    @Test
    public void xIsTheToughnessWhereAnyDamageDestroys() {
        start(0);
        addCard("Swamp", ai);
        final List<Card> treasures = addTokens(TREASURE, 5, ai);
        final Card bear = addCard("Runeclaw Bear", game.getPlayers().get(0));
        bear.setSVar("DestroyWhenDamaged", "True"); // as under Mortal Wound; -1/-1 is no damage
        final SpellAbility sa = ability(creature("Grim Hireling"));

        assertEquals(AiPlayDecision.WillPlay, judge(sa));
        assertTrue(cast(sa));
        assertEquals(3, left(treasures));
        playUntilStackClear(game);
        game.getAction().checkStateEffects(true);
        assertFalse(bear.isInPlay());
    }

    @Test
    public void xIsTheToughnessWhereLethalDamageCountsPower() {
        start(0);
        addCard("Swamp", ai);
        final List<Card> treasures = addTokens(TREASURE, 5, ai);
        final Player opponent = game.getPlayers().get(0);
        final Card turtle = addCard("Horned Turtle", opponent);
        // 12/8, more than five Treasures can kill
        addCard("Zilortha, Strength Incarnate", opponent).addCounterInternal(CounterEnumType.P1P1, 5, opponent, false, null, null);
        game.getAction().checkStaticAbilities();
        final SpellAbility sa = ability(creature("Grim Hireling"));

        assertEquals(AiPlayDecision.WillPlay, judge(sa));
        assertEquals(turtle, sa.getTargetCard());
        assertTrue(cast(sa));
        assertEquals("1/4 without damage: its power is not enough", 1, left(treasures));
        playUntilStackClear(game);
        game.getAction().checkStateEffects(true);
        assertFalse(turtle.isInPlay());
    }

    // other decisions read what the last test payment would tap and use up

    @Test
    public void aTestPaymentRemembersOnlyWhatTheManaUsesUp() {
        start(0);
        addCard("Swamp", ai);
        final Card treasure = addToken(TREASURE, ai);
        final SpellAbility sa = ability(addToken(CLUE, ai));

        assertTrue(ComputerUtilMana.canPayManaCost(sa, ai, 0, false));
        assertEquals("not the Clue itself", Set.of(treasure), AiCardMemory.getMemorySet(ai, MemorySet.PAYS_SAC_COST));
    }

    @Test
    public void choosingASacrificeLeavesThatMemoryAlone() {
        for (int seed = 0; seed < SEEDS; seed++) {
            start(seed);
            addCard("Swamp", ai);
            final List<Card> tokens = List.of(addToken(TREASURE, ai), addToken(CLUE, ai));
            final Card tapped = creature("Llanowar Elves");
            final Card sacrificed = creature("Runeclaw Bear");
            AiCardMemory.rememberCard(ai, tapped, MemorySet.PAYS_TAP_COST);
            AiCardMemory.rememberCard(ai, sacrificed, MemorySet.PAYS_SAC_COST);

            assertEquals(1, ComputerUtil.chooseSacrificeType(ai, "Artifact", inHand(DISPUTE), null, false, 1, null).size());
            assertEquals("seed " + seed, Set.of(tapped), AiCardMemory.getMemorySet(ai, MemorySet.PAYS_TAP_COST));
            assertEquals("seed " + seed, Set.of(sacrificed), AiCardMemory.getMemorySet(ai, MemorySet.PAYS_SAC_COST));
            assertEquals(2, left(tokens));
        }
    }

    @Test
    public void aTaxIsManaToo() {
        for (int seed = 0; seed < SEEDS; seed++) {
            start(seed);
            addCard("Suppression Field", game.getPlayers().get(0));
            addCard("Swamp", ai);
            final List<Card> tokens = List.of(addToken(TREASURE, ai), addToken(CLUE, ai));
            final SpellAbility sa = ability(creature("Krark-Clan Grunt"));

            assertTrue(canPay(sa));
            assertTrue("seed " + seed, cast(sa));
            assertEquals("the Treasure for the tax and the Clue for the Grunt, seed " + seed, 0, left(tokens));
        }
    }
}
