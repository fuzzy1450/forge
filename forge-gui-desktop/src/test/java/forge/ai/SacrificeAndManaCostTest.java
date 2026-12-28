package forge.ai;

import static org.testng.AssertJUnit.assertEquals;
import static org.testng.AssertJUnit.assertFalse;
import static org.testng.AssertJUnit.assertTrue;

import java.util.List;
import java.util.Random;
import java.util.Set;

import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import forge.ai.AiCardMemory.MemorySet;
import forge.ai.simulation.ActivationGuard;
import forge.ai.simulation.SpellAbilityChoicesIterator;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardCollection;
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
    public void whatACostChoseIsForgottenOnceItIsPaid() {
        start(0);
        final Card druid = creature("Devoted Druid");
        druid.setTapped(true);

        assertTrue("its -1/-1 counter untaps it, and it stays", cast(ability(druid)));
        assertTrue(AiCardMemory.getMemorySet(ai, MemorySet.PAYS_SAC_COST).isEmpty());
    }

    @Test
    public void aTestPaymentIsNoChoiceForTheSimulation() {
        start(0);
        addCard("Swamp", ai);
        addToken(TREASURE, ai);
        addTokens(CLUE, 2, ai);
        final SpellAbility sa = inHand(DISPUTE);
        ((PlayerControllerAi) ai.getController()).getAi().getSimulationPicker().setInterceptor(new SpellAbilityChoicesIterator(null) {
            @Override
            public Card chooseCard(final CardCollection choices) {
                throw new AssertionError("asked to choose among " + choices);
            }
        });

        assertTrue(canPay(sa));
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

    // whatever else a cost does with a permanent is paid after the mana as well

    @DataProvider
    public Object[][] otherCosts() {
        return new Object[][] {
            // the card and where it is, its lands, and what could be used up instead of the last one
            {"Necrotic Fumes", ZoneType.Hand, "Swamp", 3, SPAWN}, // exile a creature
            {"Urban Retreat", ZoneType.Hand, "Swamp", 2, SPAWN}, // return a tapped creature
            {"Volrath's Gardens", ZoneType.Battlefield, "Swamp", 2, SPAWN}, // tap a creature
            {"Braided Net", ZoneType.Battlefield, "Island", 2, TREASURE}, // craft with an artifact
            {"Grafted Identity", ZoneType.Hand, "Island", 4, SPAWN}, // sacrifice a creature, which a static ability adds
        };
    }

    @Test(dataProvider = "otherCosts")
    public void aTokenIsNotUsedUpForManaAndForTheRestOfTheCost(final String name, final ZoneType zone, final String land, final int lands, final String script) {
        final boolean returned = name.equals("Urban Retreat");
        for (final int[] board : new int[][] {{lands - 1, 1}, {lands, 1}, {lands - 1, 2}}) {
            start(0);
            final List<Card> sources = addCards(land, board[0], ai);
            final List<Card> tokens = addTokens(script, board[1], ai);
            tokens.forEach(c -> c.setTapped(returned));
            final Card angel = addCard("Serra Angel", game.getPlayers().get(0));
            final SpellAbility sa = addCardToZone(name, ai, zone).getNonManaAbilities().getLast();
            sa.setActivatingPlayer(ai);
            if (sa.usesTargeting()) {
                sa.getTargets().add(angel);
            }

            final String what = board[0] + " lands and " + board[1] + " tokens";
            final boolean enough = board[0] + board[1] > lands;
            assertEquals(what, enough, canPay(sa));
            assertEquals(what, enough, cast(sa));
            assertEquals(what, enough, sources.stream().allMatch(Card::isTapped));
            // the one that is tapped for the cost stays
            assertEquals(what, enough ? 0 : 1, tokens.stream().filter(c -> c.isInPlay() && (returned || !c.isTapped())).count());
        }
    }

    @Test
    public void anAltarLeavesTheCreatureThatIsExiled() {
        for (int seed = 0; seed < SEEDS; seed++) {
            for (final int amount : new int[] {1, 2}) {
                start(seed);
                addCards("Swamp", 2, ai);
                addCard("Phyrexian Altar", ai);
                final List<Card> bears = fodder(amount);
                final Card angel = addCard("Serra Angel", game.getPlayers().get(0));
                final SpellAbility sa = inHand("Necrotic Fumes");
                sa.getTargets().add(angel);

                final String what = amount + " creatures, seed " + seed;
                assertEquals(what, amount == 2, canPay(sa));
                assertEquals(what, amount == 2, cast(sa));
                assertEquals(what, amount == 2 ? 0 : 1, left(bears));
            }
        }
    }

    @Test
    public void aSacrificeAddedByAStaticAbilityLeavesTheManaItsToken() {
        start(0);
        addCards("Island", 3, ai);
        final Card spawn = addToken(SPAWN, ai);
        final Card bear = creature("Runeclaw Bear");
        final Card angel = addCard("Serra Angel", game.getPlayers().get(0));
        final SpellAbility sa = inHand("Grafted Identity");
        sa.getTargets().add(angel);

        assertTrue(canPay(sa));
        assertTrue(cast(sa));
        assertFalse("the fourth mana", spawn.isInPlay());
        assertFalse("the creature to sacrifice", bear.isInPlay());
    }

    @Test
    public void aSignetIsNotPaidWithWhatTheCostSacrifices() {
        start(0);
        addCard("Island", ai);
        addCard("Rakdos Signet", ai);
        addCard("Cryptolith Rite", ai);
        final Card scion = addToken("c_1_1_eldrazi_scion_sac", ai);
        scion.setSickness(false);
        final Card angel = addCard("Serra Angel", game.getPlayers().get(0));
        final SpellAbility sa = inHand("Grafted Identity");
        sa.getTargets().add(angel);

        assertFalse("three mana, or four and nothing to sacrifice", canPay(sa));
        assertFalse("nor when it is tried all the same", cast(sa));
        assertTrue(scion.isInPlay());
    }

    @Test
    public void aCreatureTappedForManaIsNotTappedForTheRestOfTheCost() {
        for (final boolean bear : new boolean[] { false, true }) {
            start(0);
            addCard("Swamp", ai);
            final Card elves = creature("Llanowar Elves");
            final Card other = bear ? creature("Runeclaw Bear") : null;
            final SpellAbility sa = ability(addCard("Volrath's Gardens", ai));

            assertEquals("the Elves are either the second mana or the creature to tap", bear, canPay(sa));

            // what the last test payment taps is remembered, and this one is for another play
            assertTrue(canPay(inHand("Memnite")));
            assertEquals(bear, cast(sa));
            assertEquals(bear, elves.isTapped());
            assertTrue(other == null || other.isTapped());
        }
    }

    @Test
    public void aTokenUsedUpForManaIsNotTappedForTheRestOfTheCost() {
        start(0);
        addCard("Swamp", ai);
        final Card spawn = addToken(SPAWN, ai);
        final Card bear = creature("Runeclaw Bear");
        final SpellAbility sa = ability(addCard("Volrath's Gardens", ai));

        assertTrue(canPay(sa));
        assertTrue(cast(sa));
        assertFalse("the second mana", spawn.isInPlay());
        assertTrue("the creature to tap", bear.isTapped());
    }

    @Test
    public void aSignetPaysForTheTappedSpawn() {
        start(0);
        addCard("Swamp", ai);
        final Card signet = addCard("Dimir Signet", ai);
        final Card spawn = addToken(SPAWN, ai);
        final SpellAbility sa = ability(addCard("Volrath's Gardens", ai));

        assertTrue(canPay(sa));
        assertTrue(cast(sa));
        assertTrue(signet.isTapped());
        assertTrue("there is no other creature to tap", spawn.isInPlay() && spawn.isTapped());
    }

    @Test
    public void aModeThatTapsACreatureNeedsOneThatPaysNoMana() {
        for (final String more : new String[] {"nothing", "Plains", "Runeclaw Bear"}) {
            start(0);
            addCards("Plains", 2, ai);
            final Card elves = creature("Llanowar Elves");
            final Card other = more.equals("nothing") ? null : creature(more);
            final Player opponent = game.getPlayers().get(0);
            final List<Card> targets = List.of(addCard("Serra Angel", opponent), addCard("Glorious Anthem", opponent));
            final SpellAbility sa = inHand("Collective Effort");

            assertEquals(AiPlayDecision.WillPlay, judge(sa));
            // what the last test payment taps is remembered, and this one is for another play
            assertTrue(canPay(inHand("Memnite")));
            assertTrue(more, cast(sa));
            assertTrue(more, elves.isTapped() && (other == null || other.isTapped()));
            playUntilStackClear(game);
            assertEquals(more, other == null ? 1 : 0, left(targets));
        }
    }

    @Test
    public void theManaForATaxIsNotTappedForTheCost() {
        start(0);
        final Card elves = creature("Llanowar Elves");
        final Card bear = creature("Runeclaw Bear");
        final Card mariner = addCard("Unsettled Mariner", game.getPlayers().get(0));
        final SpellAbility sa = ability(addCard("Glare of Subdual", ai));
        sa.getTargets().add(mariner);

        assertTrue(canPay(sa));
        assertTrue(cast(sa));
        assertTrue("the Bear has no other use", bear.isTapped());
        assertFalse(elves.isTapped());
        playUntilStackClear(game);
        assertTrue("the Elves paid for the Mariner's trigger", elves.isTapped());
        assertTrue(mariner.isTapped());
    }

    @Test
    public void aTestPaymentThatSparesTheSacrificeIsEnough() {
        start(0);
        addCard("Fetid Heath", ai);
        final Card petal = addCard("Lotus Petal", ai);
        final Card scion = addToken("c_1_1_eldrazi_scion_sac", ai);
        creature("Runeclaw Bear");
        creature("Darksteel Colossus");
        final SpellAbility sa = ability(creature("Phyrexian Vault"));

        assertTrue(canPay(sa));
        assertTrue(cast(sa));
        assertFalse(petal.isInPlay());
        assertFalse(scion.isInPlay());
    }

    @Test
    public void aSourceUsedAfterTheFirstLeavesTheSacrificeToo() {
        start(0);
        final List<Card> lands = List.of(addCard("Island", ai), addCard("Swamp", ai), addCard("Phyrexian Tower", ai));
        final Card thopter = creature("Ornithopter");
        thopter.setSVar("SacMe", "1");
        final SpellAbility sa = inHand("Tinker");

        assertTrue(canPay(sa));
        assertTrue("the Tower makes a mana without a sacrifice as well", cast(sa));
        assertTrue(lands.stream().allMatch(Card::isTapped));
        assertFalse(thopter.isInPlay());
    }

    @Test
    public void twoAltarsAndTheCostTakeACreatureEach() {
        for (int seed = 0; seed < SEEDS; seed++) {
            start(seed);
            addCard("Phyrexian Tower", ai);
            addCard("Phyrexian Altar", ai);
            final List<Card> travelers = addCards("Doomed Traveler", 3, ai);
            final SpellAbility sa = ability(addCard("Miren, the Moaning Well", ai));

            assertTrue(canPay(sa));
            assertTrue("seed " + seed, cast(sa));
            assertEquals("seed " + seed, 0, left(travelers));
        }
    }
}
