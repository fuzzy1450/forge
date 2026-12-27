package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertSame;
import static org.testng.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.testng.annotations.Test;

import forge.ai.ComputerUtil;
import forge.ai.ComputerUtilMana;
import forge.ai.RunawayLoop;
import forge.card.CardStateName;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.ActivationTable;
import forge.game.card.Card;
import forge.game.card.CardFactory;
import forge.game.card.CardLists;
import forge.game.card.CardPredicates;
import forge.game.card.CounterEnumType;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * A copy of the game knows how often each ability was used this turn and this game, and how often it resolved this turn:
 * what works only so often is as used up in the copy as it is in the game.
 */
public class GameCopierActivationsTest extends SimulationTest {
    private Game game;
    private Player ai;

    private void setUp() {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
    }

    /** Activate only once each turn. */
    @Test
    public void anAbilityUsedThisTurnIsUsedUpInTheCopy() {
        setUp();
        addCards("Forest", 4, ai);
        final Card used = addCard("Basking Rootwalla", ai);
        final Card fresh = addCard("Basking Rootwalla", ai);
        moveToMain2(game, ai);
        play(ai, ability(used, ai));
        assertFalse(ability(used, ai).canPlay(), "the game refuses a second use");

        final GameCopier copier = copy(game);
        final Player copyAi = copier.find(ai);
        final SpellAbility copied = ability(copier.find(used), copyAi);
        assertFalse(copied.canPlay(), "so does the copy");
        assertEquals(copied.getActivationsThisTurn(), 1);
        assertEquals(copied.getActivationsThisGame(), 1);
        assertTrue(ability(copier.find(fresh), copyAi).canPlay(), "the ability nobody used is free in the copy");
    }

    /** The same for a mana ability, which never uses the stack. */
    @Test
    public void aManaAbilityUsedThisTurnIsUsedUpInTheCopy() {
        setUp();
        final Card vivi = addCard("Vivi Ornitier", ai);
        vivi.setCounters(CounterEnumType.P1P1, 3);
        final Card divination = addCardToZone("Divination", ai, ZoneType.Hand);
        final Card charm = addCardToZone("Izzet Charm", ai, ZoneType.Hand);
        moveToMain2(game, ai);
        final GameCopier before = copy(game);
        assertTrue(canPay(before.find(charm), before.find(ai)), "Vivi's mana pays for the Charm in a copy made before");
        final SpellAbility spell = spellOf(divination, ai);
        final ManaCostBeingPaid cost = new ManaCostBeingPaid(spell.getPayCosts().getTotalMana());
        assertTrue(ComputerUtilMana.payManaCost(cost, spell, ai, false) && cost.isPaid(), "it pays for Divination");
        assertFalse(canPay(charm, ai), "and for nothing else this turn");

        final GameCopier after = copy(game);
        assertFalse(canPay(after.find(charm), after.find(ai)), "nor in a copy made after");
    }

    /** This ability triggers only once each turn. */
    @Test
    public void aTriggerThatWorkedThisTurnIsUsedUpInTheCopy() {
        setUp();
        addCard("Sarah Jane Smith", ai);
        final Card first = addCardToZone("Ornithopter", ai, ZoneType.Hand);
        final Card second = addCardToZone("Ornithopter", ai, ZoneType.Hand);
        moveToMain2(game, ai);
        play(ai, spellOf(first, ai));
        assertEquals(clues(ai), 1, "the first artifact of the turn brings a clue");

        final GameCopier copier = copy(game);
        final Player copyAi = copier.find(ai);
        play(copyAi, spellOf(copier.find(second), copyAi));
        assertEquals(clues(copyAi), 1, "the second one brings none in the copy");
        play(ai, spellOf(second, ai));
        assertEquals(clues(ai), 1, "as it brings none in the game");
    }

    /** A trigger another permanent grants: the copy makes it anew when it applies its static abilities. */
    @Test
    public void aGrantedTriggerThatWorkedThisTurnIsUsedUpInTheCopy() {
        setUp();
        addCards("Forest", 2, ai);
        addCard("Cursed Wombat", ai);
        final Card giant = addCard("Hill Giant", ai);
        final Card first = addCardToZone("Battlegrowth", ai, ZoneType.Hand);
        final Card second = addCardToZone("Battlegrowth", ai, ZoneType.Hand);
        moveToMain2(game, ai);
        play(ai, spellAt(first, ai, giant));
        assertEquals(giant.getCounters(CounterEnumType.P1P1), 2, "the spell's counter and one more");

        final GameCopier copier = copy(game);
        final Player copyAi = copier.find(ai);
        final Card copied = copier.find(giant);
        play(copyAi, spellAt(copier.find(second), copyAi, copied));
        assertEquals(copied.getCounters(CounterEnumType.P1P1), 3, "the second spell's counter alone in the copy");
        play(ai, spellAt(second, ai, giant));
        assertEquals(giant.getCounters(CounterEnumType.P1P1), 3, "as in the game");
    }

    /** Two abilities that read alike, each with a count of its own: the copy counts the use for the one that was used. */
    @Test
    public void ofTwoAbilitiesWithOneTextTheUsedOneIsUsedUpInTheCopy() {
        setUp();
        addCards("Forest", 2, ai);
        final Card ooze = addCard("Necrotic Ooze", ai);
        addCardToZone("Basking Rootwalla", ai, ZoneType.Graveyard);
        addCardToZone("Basking Rootwalla", ai, ZoneType.Graveyard);
        moveToMain2(game, ai);
        assertEquals(abilities(ooze, ai).size(), 2, "the Ooze has the ability of each Rootwalla");
        play(ai, abilities(ooze, ai).get(1));
        assertTrue(abilities(ooze, ai).get(0).canPlay());
        assertFalse(abilities(ooze, ai).get(1).canPlay());

        final GameCopier copier = copy(game);
        final List<SpellAbility> copied = abilities(copier.find(ooze), copier.find(ai));
        assertEquals(copied.size(), 2);
        assertTrue(copied.get(0).canPlay(), "the first is free in the copy as it is in the game");
        assertFalse(copied.get(1).canPlay(), "the second is used up");
    }

    /**
     * Goddric has an ability of his own while two permanents entered this turn, and the copy does not know what entered:
     * the use of the ability it lacks is not taken for a use of the next one.
     */
    @Test
    public void theUseOfAnAbilityTheCopyLacksIsNotCountedForTheNextOne() {
        setUp();
        addCards("Forest", 3, ai);
        addCards("Mountain", 3, ai);
        final Card goddric = addCard("Goddric, Cloaked Reveler", ai);
        final Card touch = addCardToZone("Touch of Vitae", ai, ZoneType.Hand);
        moveToMain2(game, ai);
        enter(addCardToZone("Ornithopter", ai, ZoneType.Hand));
        enter(addCardToZone("Ornithopter", ai, ZoneType.Hand));
        play(ai, spellAt(touch, ai, goddric));
        assertEquals(abilities(goddric, ai).get(0).getApi(), ApiType.PumpAll, "his own comes first");
        play(ai, abilities(goddric, ai).get(0));
        assertTrue(ability(goddric, ai, ApiType.Untap).canPlay(), "the one Touch of Vitae gave him is free");

        final GameCopier copier = copy(game);
        final SpellAbility copied = ability(copier.find(goddric), copier.find(ai), ApiType.Untap);
        assertEquals(copied.getActivationsThisTurn(), 0);
        assertTrue(copied.canPlay(), "in the copy too");
    }

    /** Activate only once: a use on an earlier turn, which the turn's own count no longer has. */
    @Test
    public void anAbilityUsedOnceAGameIsUsedUpInTheCopy() {
        setUp();
        addCards("Forest", 8, ai);
        final Card librarian = addCard("Mild-Mannered Librarian", ai);
        final Card expert = addCard("Afterburner Expert", ai);
        fillLibrary(ai, 2);
        moveToMain2(game, ai);
        play(ai, ability(librarian, ai));
        play(ai, ability(expert, ai));
        librarian.resetActivationsPerTurn();
        expert.resetActivationsPerTurn();

        final GameCopier copier = copy(game);
        final Player copyAi = copier.find(ai);
        for (final Card c : List.of(librarian, expert)) {
            assertFalse(ability(c, ai).canPlay(), c + " in the game");
            final SpellAbility copied = ability(copier.find(c), copyAi);
            assertFalse(copied.canPlay(), c + " in the copy");
            assertEquals(copied.getActivationsThisGame(), 1);
            assertEquals(copied.getActivationsThisTurn(), 0, "nobody used it this turn");
        }
    }

    /** Activate only once, on an ability a spell gave: no static ability is behind it. */
    @Test
    public void anAbilityGivenByASpellIsUsedUpInTheCopy() {
        setUp();
        addCards("Forest", 3, ai);
        final Card giant = addCard("Hill Giant", ai);
        final Card touch = addCardToZone("Touch of Vitae", ai, ZoneType.Hand);
        moveToMain2(game, ai);
        play(ai, spellAt(touch, ai, giant));
        assertTrue(ability(giant, ai).canPlay(), "the Giant can untap itself once");
        play(ai, ability(giant, ai));

        final GameCopier copier = copy(game);
        assertFalse(ability(giant, ai).canPlay(), "in the game");
        final SpellAbility copied = ability(copier.find(giant), copier.find(ai));
        assertFalse(copied.canPlay(), "in the copy");
        assertEquals(copied.getActivationsThisGame(), 1);
    }

    /** "If it's the second time this ability has resolved this turn": counted, though nothing limits it. */
    @Test
    public void whatResolvedThisTurnIsCountedInTheCopy() {
        setUp();
        addCard("Omnath, Locus of Creation", ai);
        final Card first = addCardToZone("Forest", ai, ZoneType.Hand);
        final Card second = addCardToZone("Forest", ai, ZoneType.Hand);
        moveToMain2(game, ai);
        enter(first);
        assertEquals(ai.getLife(), 24, "the first land gains 4 life");

        final GameCopier copier = copy(game);
        final Player copyAi = copier.find(ai);
        enter(copier.find(second));
        assertEquals(copyAi.getLife(), 24, "the second gains none in the copy");
        assertEquals(copyAi.getManaPool().totalMana(), 4, "it makes four mana");
    }

    /** The third time an ability resolves this turn: a count above one. */
    @Test
    public void aCountAboveOneIsCopiedWhole() {
        setUp();
        addCards("Mountain", 6, ai);
        final Card ashling = addCard("Ashling the Pilgrim", ai);
        moveToMain2(game, ai);
        play(ai, ability(ashling, ai));
        play(ai, ability(ashling, ai));
        assertEquals(ashling.getCounters(CounterEnumType.P1P1), 2);

        final GameCopier copier = copy(game);
        final Player copyAi = copier.find(ai);
        play(copyAi, ability(copier.find(ashling), copyAi));
        assertEquals(copyAi.getWeakestOpponent().getLife(), 17, "the third time deals 3 damage in the copy");
        play(ai, ability(ashling, ai));
        assertEquals(ai.getWeakestOpponent().getLife(), 17, "as in the game");
    }

    /** Do this only once each turn: the limit is on what resolved, for the player who had it resolve. */
    @Test
    public void whatMayResolveOnceATurnIsUsedUpInTheCopy() {
        secondGreenSpellGainsNoLife(1);
    }

    @Test
    public void whatMayResolveOnceATurnForTheOpponentIsUsedUpInTheCopy() {
        secondGreenSpellGainsNoLife(0);
    }

    private void secondGreenSpellGainsNoLife(final int seat) {
        setUp();
        final Player p = game.getPlayers().get(seat);
        addCards("Forest", 2, p);
        addCard("Ancient Cornucopia", p);
        final Card bear = addCard("Runeclaw Bear", p);
        final Card first = addCardToZone("Battlegrowth", p, ZoneType.Hand);
        final Card second = addCardToZone("Battlegrowth", p, ZoneType.Hand);
        moveToMain2(game, ai);
        play(p, spellAt(first, p, bear));
        assertEquals(p.getLife(), 21, "the first green spell gains 1 life");

        final GameCopier copier = copy(game);
        final Player copied = copier.find(p);
        play(copied, spellAt(copier.find(second), copied, copier.find(bear)));
        assertEquals(copied.getLife(), 21, "the second gains none in the copy");
        play(p, spellAt(second, p, bear));
        assertEquals(p.getLife(), 21, "as in the game");
    }

    /** The same for a player who takes the permanent over in that turn: the limit counts for each player alone. */
    @Test
    public void whatMayResolveOnceATurnIsFreeForItsNextController() {
        setUp();
        final Player opponent = ai.getWeakestOpponent();
        addCard("Forest", ai);
        addCards("Forest", 2, opponent);
        final Card cornucopia = addCard("Ancient Cornucopia", ai);
        final Card bear = addCard("Runeclaw Bear", ai);
        final Card ours = addCardToZone("Battlegrowth", ai, ZoneType.Hand);
        final Card first = addCardToZone("Battlegrowth", opponent, ZoneType.Hand);
        final Card second = addCardToZone("Battlegrowth", opponent, ZoneType.Hand);
        moveToMain2(game, ai);
        play(ai, spellAt(ours, ai, bear));
        assertEquals(ai.getLife(), 21, "our green spell gains 1 life");
        cornucopia.addTempController(opponent, game.getNextTimestamp());
        game.getAction().controllerChangeZoneCorrection(cornucopia);

        final GameCopier copier = copy(game);
        final Player copied = copier.find(opponent);
        final Card artifact = copier.find(cornucopia);
        final SpellAbility gain = artifact.getTriggers().get(0).getOverridingAbility();
        assertEquals(List.copyOf(artifact.getAbilityResolvedThisTurnActivators(gain)), List.of(copier.find(ai)), "our use");
        play(copied, spellAt(copier.find(first), copied, copier.find(bear)));
        assertEquals(copied.getLife(), 21, "their first gains 1 life in the copy");
        play(copied, spellAt(copier.find(second), copied, copier.find(bear)));
        assertEquals(copied.getLife(), 21, "their second none");
        play(opponent, spellAt(first, opponent, bear));
        assertEquals(opponent.getLife(), 21, "as in the game");
        play(opponent, spellAt(second, opponent, bear));
        assertEquals(opponent.getLife(), 21);
    }

    /** A planeswalker that may be used twice each turn, after one use and after two. */
    @Test
    public void aPlaneswalkersUsesThisTurnCarryOver() {
        setUp();
        final Card sorin = addCard("Sorin, Solemn Visitor", ai);
        sorin.addCounterInternal(CounterEnumType.LOYALTY, 5, ai, false, null, null);
        addCard("Oath of Teferi", ai);
        moveToMain2(game, ai);
        final SpellAbility minusTwo = findSAWithPrefix(sorin, "-2: Create a 2/2 black Vampire");
        final SpellAbility plusOne = findSAWithPrefix(sorin, "+1: Until your next turn");
        play(ai, minusTwo);
        assertUses(copy(game), sorin, 1, true, false);
        play(ai, plusOne);
        assertUses(copy(game), sorin, 2, false, true);
        assertEquals(minusTwo.getActivationsThisTurn(), 1);
        assertEquals(findSAWithPrefix(copy(game).find(sorin), "-2: Create").getActivationsThisTurn(), 1);
        assertEquals(findSAWithPrefix(copy(game).find(sorin), "-2: Create").getActivationsThisGame(), 1);
    }

    private void assertUses(final GameCopier copier, final Card walker, final int uses, final boolean again, final boolean limitUsed) {
        final Card copied = copier.find(walker);
        final Player copyAi = copier.find(ai);
        for (final Card c : List.of(walker, copied)) {
            assertEquals(c.getPlaneswalkerAbilityActivated(), uses);
            assertEquals(c.planeswalkerActivationLimitUsed(), limitUsed, "the second use of the Oath");
            final SpellAbility sa = findSAWithPrefix(c, "+1: Until your next turn");
            sa.setActivatingPlayer(c == walker ? ai : copyAi);
            assertEquals(sa.canPlay(), again, "used " + uses + " time(s), once more");
        }
    }

    /** A planeswalker that is the back of a creature card. */
    @Test
    public void aFlippedPlaneswalkersUseThisTurnCarriesOver() {
        setUp();
        final Card jace = addCard("Jace, Vryn's Prodigy", ai);
        jace.setState(CardStateName.Backside, true);
        jace.addCounterInternal(CounterEnumType.LOYALTY, 5, ai, false, null, null);
        moveToMain2(game, ai);
        play(ai, findSAWithPrefix(jace, "+1: Up to one target creature"));

        final Card copied = copy(game).find(jace);
        assertEquals(copied.getName(), "Jace, Telepath Unbound");
        assertEquals(copied.getPlaneswalkerAbilityActivated(), 1);
        for (final Card c : List.of(jace, copied)) {
            final SpellAbility sa = findSAWithPrefix(c, "+1: Up to one target creature");
            sa.setActivatingPlayer(c.getController());
            assertFalse(sa.canPlay(), "a second use, " + (c == jace ? "in the game" : "in the copy"));
            assertEquals(sa.getActivationsThisTurn(), 1);
            assertEquals(sa.getActivationsThisGame(), 1);
        }
    }

    /** A planeswalker that turns over as it is used: Cut Short destroys one "that was activated this turn". */
    @Test
    public void aPlaneswalkerThatTurnedOverWasActivatedInTheCopy() {
        setUp();
        final Player opponent = ai.getWeakestOpponent();
        final Card arlinn = addCard("Arlinn Kord", ai);
        arlinn.addCounterInternal(CounterEnumType.LOYALTY, 3, ai, false, null, null);
        final Card cutShort = addCardToZone("Cut Short", opponent, ZoneType.Hand);
        moveToMain2(game, ai);
        play(ai, findSAWithPrefix(arlinn, "0: Create a 2/2 green Wolf"));
        assertEquals(arlinn.getName(), "Arlinn, Embraced by the Moon");

        final GameCopier copier = copy(game);
        assertTrue(spellOf(cutShort, opponent).canTarget(arlinn), "a target in the game");
        assertTrue(spellOf(copier.find(cutShort), copier.find(opponent)).canTarget(copier.find(arlinn)), "and in the copy");
    }

    /** Each face of a card has a limit of its own, and the one that is not up keeps its use. */
    @Test
    public void aUseOfTheOtherFaceIsKeptInTheCopy() {
        setUp();
        addCards("Forest", 2, ai);
        final Card captive = addCard("Wolfbitten Captive", ai);
        moveToMain2(game, ai);
        play(ai, ability(captive, ai));
        captive.setState(CardStateName.Backside, true);

        for (final Card c : List.of(captive, copy(game).find(captive))) {
            final String where = c == captive ? " in the game" : " in the copy";
            assertEquals(c.getName(), "Krallenhorde Killer");
            assertTrue(ability(c, c.getController()).canPlay(), "nobody used the back's ability" + where);
            c.setState(CardStateName.Original, true);
            assertFalse(ability(c, c.getController()).canPlay(), "the front's is used up" + where);
        }
    }

    /** A trigger that turns its own card over: its use is one of the face that is not up. */
    @Test
    public void aTriggerOfTheOtherFaceIsUsedUpInTheCopy() {
        setUp();
        addCards("Mountain", 4, ai);
        final Card ratchet = addCard("Ratchet, Field Medic", ai);
        final Card first = addCard("Ornithopter", ai);
        final Card second = addCard("Ornithopter", ai);
        final Card shatter = addCardToZone("Shatter", ai, ZoneType.Hand);
        final Card another = addCardToZone("Shatter", ai, ZoneType.Hand);
        moveToMain2(game, ai);
        ratchet.changeCardState("Transform", null, null);
        play(ai, spellAt(shatter, ai, first));
        assertEquals(ratchet.getName(), "Ratchet, Field Medic", "the first artifact to go turns Ratchet back");

        final GameCopier copier = copy(game);
        for (final Card c : List.of(ratchet, copier.find(ratchet))) {
            c.changeCardState("Transform", null, null);
            assertEquals(c.getName(), "Ratchet, Rescue Racer");
        }
        play(ai, spellAt(another, ai, second));
        assertEquals(ratchet.getName(), "Ratchet, Rescue Racer", "the second does not, in the game");
        play(copier.find(ai), spellAt(copier.find(another), copier.find(ai), copier.find(second)));
        assertEquals(copier.find(ratchet).getName(), "Ratchet, Rescue Racer", "nor in the copy");
    }

    /** A Clone has the abilities of the creature it copies, and uses of its own. */
    @Test
    public void aClonesUseIsItsOwnInTheCopy() {
        setUp();
        addCards("Forest", 2, ai);
        final Card rootwalla = addCard("Basking Rootwalla", ai);
        final Card clone = addCard("Clone", ai);
        clone.addCloneState(CardFactory.getCloneStates(rootwalla, clone, clone.getFirstSpellAbility()), game.getNextTimestamp());
        moveToMain2(game, ai);
        play(ai, ability(clone, ai));

        final GameCopier copier = copy(game);
        final Player copyAi = copier.find(ai);
        assertFalse(ability(copier.find(clone), copyAi).canPlay(), "the Clone's ability");
        assertTrue(ability(copier.find(rootwalla), copyAi).canPlay(), "the Rootwalla's");
    }

    /** A token copy of a creature: the copier builds it from the token, not from a card. */
    @Test
    public void aTokensAbilityUsedThisTurnIsUsedUpInTheCopy() {
        setUp();
        addCards("Island", 3, ai);
        addCards("Forest", 2, ai);
        final Card rootwalla = addCard("Basking Rootwalla", ai);
        final Card quasiduplicate = addCardToZone("Quasiduplicate", ai, ZoneType.Hand);
        moveToMain2(game, ai);
        play(ai, spellAt(quasiduplicate, ai, rootwalla));
        final Card token = CardLists.filter(ai.getCardsIn(ZoneType.Battlefield), CardPredicates.TOKEN).get(0);
        play(ai, ability(token, ai));

        final GameCopier copier = copy(game);
        final Player copyAi = copier.find(ai);
        assertFalse(ability(copier.find(token), copyAi).canPlay(), "the token's ability");
        assertTrue(ability(copier.find(rootwalla), copyAi).canPlay(), "the card's");
    }

    @Test
    public void theCountSurvivesACopyOfACopy() {
        setUp();
        addCards("Forest", 2, ai);
        final Card rootwalla = addCard("Basking Rootwalla", ai);
        moveToMain2(game, ai);
        play(ai, ability(rootwalla, ai));

        final GameCopier first = copy(game);
        final GameCopier second = copy(first.getCopiedGame());
        final SpellAbility copied = ability(second.find(first.find(rootwalla)), second.find(first.find(ai)));
        assertFalse(copied.canPlay());
        assertEquals(copied.getActivationsThisTurn(), 1);
    }

    /** The uses of a turn end with the turn, those of the game do not. */
    @Test
    public void theNextTurnFreesTheAbilityInTheCopy() {
        setUp();
        addCards("Forest", 2, ai);
        final Card rootwalla = addCard("Basking Rootwalla", ai);
        fillLibrary(ai, 2);
        fillLibrary(ai.getWeakestOpponent(), 2);
        moveToMain2(game, ai);
        play(ai, ability(rootwalla, ai));

        final GameCopier copier = copy(game);
        final Game copyGame = copier.getCopiedGame();
        final Player copyAi = copier.find(ai);
        final SpellAbility copied = ability(copier.find(rootwalla), copyAi);
        assertFalse(copied.canPlay(), "this turn");
        assertTrue(copyGame.getPhaseHandler().devAdvanceThroughTurnEnd(PhaseType.MAIN1,
                () -> GameSimulator.resolveStack(copyGame, copyAi.getWeakestOpponent())));
        assertTrue(copied.canPlay(), "the next turn");
        assertEquals(copied.getActivationsThisTurn(), 0);
        assertEquals(copied.getActivationsThisGame(), 1);
    }

    /** The copy counts in tables of its own, of its own abilities and players. */
    @Test
    public void theCopyCountsForItself() {
        setUp();
        addCards("Forest", 2, ai);
        final Card rootwalla = addCard("Basking Rootwalla", ai);
        moveToMain2(game, ai);
        play(ai, ability(rootwalla, ai));

        final GameCopier copier = copy(game);
        final Game copyGame = copier.getCopiedGame();
        final Player copyAi = copier.find(ai);
        final Card copied = copier.find(rootwalla);
        for (final ActivationTable table : List.of(copied.getAbilityActivatedThisTurn(), copied.getAbilityActivatedThisGame(),
                copied.getAbilityResolvedThisTurn())) {
            assertEquals(table.size(), 1);
            table.rowKeySet().forEach(sa -> assertSame(sa.getHostCard().getGame(), copyGame, sa + ", an ability of the copy"));
            table.values().forEach(used -> used.forEach(p -> assertSame(p, copyAi, "a player of the copy")));
        }
        copied.addAbilityActivated(ability(copied, copyAi));
        assertEquals(ability(copied, copyAi).getActivationsThisTurn(), 2);
        assertEquals(ability(rootwalla, ai).getActivationsThisTurn(), 1, "a use in the copy is none in the game");
        assertEquals(ability(rootwalla, ai).getActivationsThisGame(), 1);
    }

    /**
     * From the tenth use of the turn on the AI refuses an ability at random, more often with each use. That brake is for
     * the game: a copy, which has the game's uses, ends its loops after five uses of its own.
     */
    @Test
    public void theAiRefusesNoAbilityInTheCopyForItsUsesInTheGame() {
        setUp();
        final Card dragon = addCard("Shivan Dragon", ai);
        moveToMain2(game, ai);
        final SpellAbility used = ability(dragon, ai);
        for (int i = 0; i < 20; i++) {
            dragon.addAbilityActivated(used);
        }

        final GameCopier copier = copy(game);
        final Player copyAi = copier.find(ai);
        final SpellAbility copied = ability(copier.find(dragon), copyAi);
        assertEquals(copied.getActivationsThisTurn(), 20);
        assertTrue(refusals(used) > 0, "some of 200 in the game");
        assertEquals(refusals(copied), 0, "none of 200 in the copy");
        for (int i = 0; i < 5; i++) {
            RunawayLoop.note(copyAi, copied);
        }
        assertEquals(refusals(copied), 200, "all of them after five uses there");
    }

    private static int refusals(final SpellAbility sa) {
        int refused = 0;
        for (int i = 0; i < 200; i++) {
            if (ComputerUtil.preventRunAwayActivations(sa)) {
                refused++;
            }
        }
        return refused;
    }

    private static GameCopier copy(final Game original) {
        final GameCopier copier = new GameCopier(original);
        copier.makeCopy();
        return copier;
    }

    private static int clues(final Player p) {
        return CardLists.count(p.getCardsIn(ZoneType.Battlefield), c -> c.getType().hasSubtype("Clue"));
    }

    /** The card's activated abilities, in its order, for a player to use. */
    private static List<SpellAbility> abilities(final Card c, final Player p) {
        final List<SpellAbility> result = new ArrayList<>();
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isActivatedAbility()) {
                sa.setActivatingPlayer(p);
                result.add(sa);
            }
        }
        return result;
    }

    private static SpellAbility ability(final Card c, final Player p) {
        return abilities(c, p).get(0);
    }

    private static SpellAbility ability(final Card c, final Player p, final ApiType api) {
        return abilities(c, p).stream().filter(sa -> sa.getApi() == api).findFirst().orElseThrow();
    }

    private static SpellAbility spellOf(final Card c, final Player p) {
        final SpellAbility sa = c.getFirstSpellAbility();
        sa.setActivatingPlayer(p);
        return sa;
    }

    private static SpellAbility spellAt(final Card c, final Player p, final Card target) {
        final SpellAbility sa = spellOf(c, p);
        sa.resetTargets();
        sa.getTargets().add(target);
        return sa;
    }

    private static boolean canPay(final Card c, final Player p) {
        return ComputerUtilMana.canPayManaCost(spellOf(c, p), p, 0, false);
    }

    /** The player pays for the spell or ability, as the AI does, and it resolves with all it triggers. */
    private static void play(final Player p, final SpellAbility sa) {
        sa.setActivatingPlayer(p);
        assertTrue(ComputerUtil.handlePlayingSpellAbility(p, sa, null), sa + " is paid for");
        GameSimulator.resolveStack(p.getGame(), p.getWeakestOpponent());
    }

    /** The card enters, and what that triggers resolves. */
    private static void enter(final Card c) {
        final Player p = c.getOwner();
        p.getGame().getAction().moveToPlay(c, null, null);
        GameSimulator.resolveStack(p.getGame(), p.getWeakestOpponent());
    }
}
