package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertTrue;

import java.util.List;

import org.testng.annotations.Test;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardLists;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/** A copy of the game knows what life each player started at: 40 in Commander, where a new player starts at 20. */
public class GameCopierStartingLifeTest extends SimulationTest {
    private Game game;
    private Player opponent;
    private Player ai;

    private void setUp(final int startingLife, final int life) {
        game = initAndCreateGame();
        opponent = game.getPlayers().get(0);
        ai = game.getPlayers().get(1);
        ai.setStartingLife(startingLife);
        ai.setLife(life, null);
        ai.setLifeLostThisTurn(0);
        ai.setLifeGainedThisTurn(0);
    }

    @Test
    public void eachPlayersStartingLifeAndLifeAreCopied() {
        setUp(40, 33);
        opponent.setStartingLife(25);
        final GameCopier copier = new GameCopier(game);
        copier.makeCopy();
        final Player copyAi = copier.find(ai);
        final Player copyOpponent = copier.find(opponent);
        assertEquals(copyAi.getStartingLife(), 40);
        assertEquals(copyAi.getLife(), 33);
        assertEquals(copyOpponent.getStartingLife(), 25);
        assertEquals(copyOpponent.getLife(), 25);
        assertEquals(copyAi.getLifeLostThisTurn(), 0, "copying costs no life");
        assertEquals(copyAi.getLifeGainedThisTurn(), 0, "and gains none");
        assertEquals(copyAi.getLifeGainedTimesThisTurn(), 0);
        assertEquals(ai.getLife(), 33, "the game is as it was");
        assertEquals(ai.getStartingLife(), 40);
    }

    /** Activate only if you have at least 7 life more than your starting life total. */
    @Test
    public void whatReadsTheStartingLifeReadsTheGamesInTheCopy() {
        setUp(40, 33);
        final Card speaker = addCard("Speaker of the Heavens", ai);
        speaker.setSickness(false);
        moveToMain2(game, ai);
        assertFalse(angel(speaker, ai).canPlay(), "33 life of 40");
        final GameCopier copier = new GameCopier(game);
        copier.makeCopy();
        assertFalse(angel(copier.find(speaker), copier.find(ai)).canPlay(), "in the copy as well");

        ai.setLife(47, null);
        assertTrue(angel(speaker, ai).canPlay(), "47 life of 40");
        final GameCopier later = new GameCopier(game);
        later.makeCopy();
        assertTrue(angel(later.find(speaker), later.find(ai)).canPlay(), "in the copy as well");
    }

    /** "Whenever you gain life for the first time each turn": copying a life total above 20 is not a gain. */
    @Test
    public void theFirstLifeGainOfTheTurnIsTheFirstInTheCopy() {
        setUp(40, 33);
        addCard("Attended Healer", ai);
        moveToMain2(game, ai);
        final GameCopier copier = new GameCopier(game);
        final Game copy = copier.makeCopy();
        final Player copyAi = copier.find(ai);
        copyAi.gainLife(1, null, null);
        GameSimulator.resolveStack(copy, copyAi.getWeakestOpponent());
        assertEquals(cats(copyAi), 1, "a cat in the copy");
        ai.gainLife(1, null, null);
        GameSimulator.resolveStack(game, opponent);
        assertEquals(cats(ai), 1, "as in the game");
    }

    /** Nor is a gain the turn's first one in the copy when the game has had some. */
    @Test
    public void theTurnsLifeGainsAreCounted() {
        setUp(40, 33);
        addCard("Attended Healer", ai);
        moveToMain2(game, ai);
        for (int i = 0; i < 2; i++) {
            ai.gainLife(1, null, null);
            GameSimulator.resolveStack(game, opponent);
        }
        assertEquals(cats(ai), 1, "the first gain alone brings a cat");
        final GameCopier copier = new GameCopier(game);
        final Game copy = copier.makeCopy();
        final Player copyAi = copier.find(ai);
        assertEquals(copyAi.getLifeGainedTimesThisTurn(), 2);
        copyAi.gainLife(1, null, null);
        GameSimulator.resolveStack(copy, copyAi.getWeakestOpponent());
        assertEquals(cats(copyAi), 1, "the third brings none in the copy");
    }

    /** 45 life of 40, gained on an earlier turn: the copier's own steps to that life total are no gain of this turn. */
    @Test
    public void aLifeTotalAboveTheStartingLifeIsNoGainInTheCopy() {
        setUp(40, 45);
        ai.onCleanupPhase();
        assertGains(0, 0, 0, 0);
    }

    /** 33 life of 40 after a gain of 3: the copier takes the life down to that total, and the gain is still one. */
    @Test
    public void aGainBelowTheStartingLifeIsOneInTheCopy() {
        setUp(40, 30);
        ai.onCleanupPhase();
        ai.gainLife(3, null, null);
        assertGains(3, 1, 3, 2);
    }

    /** What a player gained, how often, what the team gained, and what Regna, the Redeemer makes of that at the end step. */
    private void assertGains(final int life, final int times, final int team, final int warriors) {
        addCard("Regna, the Redeemer", ai);
        moveToMain2(game, ai);
        final GameCopier copier = new GameCopier(game);
        copier.makeCopy();
        final Player copyAi = copier.find(ai);
        assertEquals(copyAi.getLife(), ai.getLife());
        for (final Player p : List.of(ai, copyAi)) {
            final String where = p == ai ? " in the game" : " in the copy";
            assertEquals(p.getLifeGainedThisTurn(), life, "gained" + where);
            assertEquals(p.getLifeGainedTimesThisTurn(), times, "times" + where);
            assertEquals(p.getLifeGainedByTeamThisTurn(), team, "the team" + where);
            final Runnable resolveStack = () -> GameSimulator.resolveStack(p.getGame(), p.getWeakestOpponent());
            p.getGame().getPhaseHandler().devAdvanceToPhase(PhaseType.END_OF_TURN, resolveStack);
            resolveStack.run();
            assertEquals(tokens(p, "Warrior"), warriors, "Warriors" + where);
        }
    }

    /** The team's gain is counted for each of its players, for one who is copied before the player who gained it as well. */
    @Test
    public void aTeamMatesLifeTotalAboveTheStartingLifeIsNoGainInTheCopy() {
        game = initAndCreateGame(false, 3);
        ai = game.getPlayers().get(1);
        final Player mate = game.getPlayers().get(2);
        game.getPlayers().get(0).setTeam(0);
        ai.setTeam(1);
        mate.setTeam(1);
        mate.setLife(45, null);
        assertEquals(ai.getLifeGainedByTeamThisTurn(), 25, "a gain in the game counts for both");
        ai.onCleanupPhase();
        mate.onCleanupPhase();
        ai.gainLife(3, null, null);

        final GameCopier copier = new GameCopier(game);
        copier.makeCopy();
        for (final Player p : List.of(ai, mate)) {
            assertEquals(p.getLifeGainedByTeamThisTurn(), 3);
            assertEquals(copier.find(p).getLifeGainedByTeamThisTurn(), 3, p + " in the copy");
        }
    }

    private static int cats(final Player p) {
        return tokens(p, "Cat");
    }

    private static int tokens(final Player p, final String type) {
        return CardLists.count(p.getCardsIn(ZoneType.Battlefield), c -> c.isToken() && c.getType().hasSubtype(type));
    }

    private static SpellAbility angel(final Card speaker, final Player p) {
        for (final SpellAbility sa : speaker.getSpellAbilities()) {
            if (sa.isActivatedAbility()) {
                sa.setActivatingPlayer(p);
                return sa;
            }
        }
        throw new AssertionError("no ability on " + speaker);
    }
}
