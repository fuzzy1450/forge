package forge.ai.ability;

import forge.ai.AITest;
import forge.ai.ComputerUtil;
import forge.ai.SpellApiToAi;
import forge.ai.simulation.ActivationGuard;
import forge.card.CardStateName;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;

public class DigAiTest extends AITest {
    private static final String JUNK = "c_a_junk_sac_exileplay";
    private Player ai;

    /** The AI's first main phase with an empty hand, this many Treasures and a library of one card only. */
    private SpellAbility startWith(final String source, final int treasures, final String library) {
        final Game game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        for (int i = 0; i < 20; i++) {
            addCardToZone(library, ai, ZoneType.Library);
        }
        for (final Card treasure : addTokens("c_a_treasure_sac", treasures, ai)) {
            treasure.setSVar("SacMe", "1"); // the AI gives them up for a cost
        }
        final Card card = JUNK.equals(source) ? addToken(source, ai) : addCard(source, ai);
        if (card.hasState(CardStateName.Backside)) {
            card.setState(CardStateName.Backside, true);
        }
        if (card.isPlaneswalker()) {
            card.setCounters(CounterEnumType.LOYALTY, 8);
        }
        game.getAction().checkStateEffects(true);
        for (final SpellAbility sa : card.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.Dig) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        throw new AssertionError("no such ability on " + source);
    }

    /** What the AI's own logic says, which the search must not overrule. */
    private boolean wants(final SpellAbility sa) {
        final boolean wants = SpellApiToAi.Converter.get(sa).canPlayWithSubs(ai, sa).willingToPlay();
        assertEquals(ActivationGuard.problem(ai, sa) == null, wants);
        return wants;
    }

    @DataProvider
    public Object[][] exiledCards() {
        return new Object[][] {
                // one Treasure to exile a card and six to cast it
                {"Professional Face-Breaker", 6, "Craw Wurm", 0},
                {"Professional Face-Breaker", 13, "Craw Wurm", 1},
                {"Professional Face-Breaker", 14, "Craw Wurm", 2},
                // two Treasures and {R}
                {"Scion of Opulence", 17, "Craw Wurm", 1},
                // one land drop
                {"Heroes for Hire", 10, "Forest", 1},
                // a land on the back
                {"Heroes for Hire", 2, "Shatterskull Smashing", 1},
                {"Heroes for Hire", 6, "Shatterskull Smashing", 2},
                // a Junk token makes no mana
                {JUNK, 1, "Raging Goblin", 1},
        };
    }

    @Test(dataProvider = "exiledCards")
    public void exilesOnlyWhatItCanStillPlay(final String source, final int treasures, final String library, final int expected) {
        final SpellAbility sa = startWith(source, treasures, library);
        int exiled = 0;
        while (exiled < treasures && wants(sa)) {
            assertTrue(ComputerUtil.playNoStack(ai, sa, ai.getGame(), false));
            exiled++;
        }
        assertEquals(exiled, expected);
    }

    @DataProvider
    public Object[][] heldCards() {
        return new Object[][] {
                // castable now, but not with one Treasure less
                {"Craw Wurm", null, 6, "Forest", false},
                {"Craw Wurm", null, 7, "Forest", true},
                {"Craw Wurm", null, 7, "Raging Goblin", false},
                // only the dearest that can be cast counts
                {"Craw Wurm", "Hill Giant", 5, "Raging Goblin", false},
                {"Craw Wurm", "Emeria's Call", 7, "Raging Goblin", false},
                // held for the opponent's turn
                {"Fact or Fiction", null, 5, "Raging Goblin", true},
                {"Ambush Viper", null, 3, "Raging Goblin", true},
        };
    }

    @Test(dataProvider = "heldCards")
    public void leavesTheManaForTheDearestSpellInHand(final String held, final String other, final int treasures,
            final String library, final boolean expected) {
        final SpellAbility sa = startWith("Professional Face-Breaker", treasures, library);
        addCardToZone(held, ai, ZoneType.Hand);
        if (other != null) {
            addCardToZone(other, ai, ZoneType.Hand);
        }
        assertEquals(wants(sa), expected);
    }

    @DataProvider
    public Object[][] commanderCasts() {
        return new Object[][] {
                {0, 7, false},
                {0, 8, true},
                // two more for the tax
                {1, 7, true},
                {1, 9, false},
        };
    }

    @Test(dataProvider = "commanderCasts")
    public void leavesTheManaForTheCommanderItCanCast(final int casts, final int treasures, final boolean expected) {
        final SpellAbility sa = startWith("Professional Face-Breaker", treasures, "Raging Goblin");
        addCardToZone("Runeclaw Bear", ai, ZoneType.Hand); // only the dearest counts
        final Card commander = addCardToZone("Craw Wurm", ai, ZoneType.Command);
        for (int i = 0; i < casts; i++) {
            ai.incCommanderCast(commander);
        }
        assertEquals(wants(sa), expected);
    }

    @Test
    public void aCheapCardInExileComesAfterADearerOneInHand() {
        final SpellAbility sa = startWith("Professional Face-Breaker", 7, "Raging Goblin");
        assertTrue(ComputerUtil.playNoStack(ai, sa, ai.getGame(), false));
        assertTrue(wants(sa));
        addCardToZone("Craw Wurm", ai, ZoneType.Hand);
        assertFalse(wants(sa));
    }

    @DataProvider
    public Object[][] permissions() {
        return new Object[][] {
                {"Nightveil Specter", "Runeclaw Bear", 3, false},
                // a better price, but no way to cast it from exile
                {"Dracogenesis", "Shivan Dragon", 7, true},
        };
    }

    @Test(dataProvider = "permissions")
    public void leavesTheManaForTheOpponentsCardItMayCast(final String source, final String exiled, final int treasures,
            final boolean expected) {
        final SpellAbility sa = startWith("Professional Face-Breaker", treasures, "Raging Goblin");
        final Card exiler = addCard(source, ai);
        final Card card = addCardToZone(exiled, ai.getSingleOpponent(), ZoneType.Exile);
        card.setExiledWith(exiler);
        exiler.addExiledCard(card);
        ai.getGame().getAction().checkStateEffects(true);
        assertEquals(wants(sa), expected);
    }

    @Test
    public void aLandInHandTakesTheLandDrop() {
        final SpellAbility sa = startWith("Heroes for Hire", 1, "Forest");
        assertTrue(wants(sa));
        addCardToZone("Mountain", ai, ZoneType.Hand);
        assertFalse(wants(sa));
    }

    @Test
    public void waitsForTheNextLandDrop() {
        final SpellAbility sa = startWith("Heroes for Hire", 3, "Forest");
        ai.addLandPlayedThisTurn();
        assertFalse(wants(sa));
        addCard("Fastbond", ai);
        ai.getGame().getAction().checkStateEffects(true);
        assertTrue(wants(sa));
    }

    @DataProvider
    public Object[][] otherTimes() {
        return new Object[][] {
                {false, PhaseType.MAIN1, "Runeclaw Bear", false},
                {false, PhaseType.MAIN1, "Forest", false},
                {false, PhaseType.MAIN1, "Lightning Bolt", true},
                {false, PhaseType.MAIN1, "Ambush Viper", true},
                {true, PhaseType.END_OF_TURN, "Runeclaw Bear", false},
        };
    }

    @Test(dataProvider = "otherTimes")
    public void waitsForATimeToPlayTheCard(final boolean ownTurn, final PhaseType phase, final String library,
            final boolean expected) {
        final SpellAbility sa = startWith("Professional Face-Breaker", 5, library);
        ai.getGame().getPhaseHandler().devModeSet(phase, ownTurn ? ai : ai.getSingleOpponent());
        assertEquals(wants(sa), expected);
    }

    @DataProvider
    public Object[][] unplayableCards() {
        return new Object[][] {
                {"Professional Face-Breaker", 40},
                {"Jaya, Fiery Negotiator", 100}, // exiles two
        };
    }

    @Test(dataProvider = "unplayableCards")
    public void exilesForAThirdOfACardToPlayOnAverage(final String source, final int unplayable) {
        final SpellAbility sa = startWith(source, 5, "Runeclaw Bear");
        for (int i = 0; i < unplayable; i++) {
            addCardToZone("Craw Wurm", ai, ZoneType.Library);
        }
        assertTrue(wants(sa));
        addCardToZone("Craw Wurm", ai, ZoneType.Library);
        assertFalse(wants(sa));
    }

    @DataProvider
    public Object[][] sacrificePayoffs() {
        return new Object[][] {
                {"Professional Face-Breaker", "Mayhem Devil"},
                {"Professional Face-Breaker", "Marionette Master"},
                {JUNK, "Mayhem Devil"},
        };
    }

    @Test(dataProvider = "sacrificePayoffs")
    public void stillSacrificesForAPayoffInPlay(final String source, final String payoff) {
        final SpellAbility sa = startWith(source, 3, "Craw Wurm");
        assertFalse(wants(sa));
        addCard(payoff, ai);
        assertTrue(wants(sa));
    }

    @Test
    public void stillSacrificesWhatItWantsToLose() {
        final SpellAbility sa = startWith("Professional Face-Breaker", 1, "Craw Wurm");
        assertFalse(wants(sa));
        ai.getTokensInPlay().getFirst().setSVar("SacMe", "6");
        assertTrue(wants(sa));
    }

    @Test
    public void aCardThatStaysPlayableNextTurnIsNotJudgedByThisTurnsMana() {
        assertTrue(wants(startWith("Snowslope Hunter", 1, "Craw Wurm")));
    }

    @Test
    public void aFreeSpellNeedsNoMana() {
        assertTrue(wants(startWith("Ral, Monsoon Mage", 0, "Divination")));
    }

    @Test
    public void spareManaIsNothingToHoldOnTo() {
        final SpellAbility sa = startWith("Zuko, Exiled Prince", 0, "Craw Wurm");
        addCards("Mountain", 3, ai);
        assertTrue(wants(sa));
    }
}
