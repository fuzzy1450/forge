package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertTrue;

import java.util.List;
import java.util.Random;

import org.testng.annotations.Test;

import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;

/**
 * Synthetic Destiny's return in a Flat MC rollout (dead-card batch 5, row 11). The spell exiles our creatures at once
 * and brings back as many library creature cards at the beginning of the next end step, through a delayed trigger.
 * Every rollout scored its line at the second main phase, before that end step, so a line that cast the spell read
 * as "our board exiled, nothing back" and holding the mana won. FlatMonteCarloPicker.playDestinyReturn plays such a
 * copy on to the end step and resolves the return before the line is scored, and only when the copy holds a pending
 * return of the rollout's own player (destinyReturnPending: a Phase trigger for the end step, hosted by the card and
 * spawned by a spell that player cast). The helpers are reached by name (Reflect), so that every method of this class
 * runs on the code before the fix too. The board: our own Main 2, six Islands, three 1/1 Spirit tokens, a library of
 * ten Serra Angels and ten Islands, Synthetic Destiny in hand, the opponent's board empty.
 */
public class SyntheticDestinyRolloutReturnTest extends FlatMcTestBase {
    private static final String CARD = "Synthetic Destiny";
    private static final String SPIRIT = "w_1_1_spirit_flying";
    private static final String SPIRIT_NAME = "Spirit Token";
    private static final int LONG = 240_000;

    /** The copy is played on to the end step and the return resolved: three Serra Angels of ours, nothing pending. */
    @Test
    public void theReturnIsPlayedBeforeScoring() {
        board("Serra Angel", 6, false);
        noDeadline();
        final RealGameSnapshot snapshot = RealGameSnapshot.of(game);
        final GameSimulator sim = GameSimulator.forRollout(game, ai, false);
        assertTrue(sim.applySpellAbility(spell(ai, CARD)), "the copy casts Synthetic Destiny");
        final Game copy = sim.getSimulatedGameState();
        final Player copyAi = sim.getSimulatedAiPlayer();
        assertTrue(pending(copy, copyAi), "the return is pending in the copy");
        assertEquals(copyAi.getCreaturesInPlay().size(), 0, "our creatures are exiled in the copy");

        Reflect.callStatic(FlatMonteCarloPicker.class, "playDestinyReturn", copy, copyAi);

        assertEquals(copy.getPhaseHandler().getPhase(), PhaseType.END_OF_TURN, "the copy is in the end step");
        assertEquals(countCardsWithName(copy, "Serra Angel"), 3, "three Serra Angels came back");
        assertEquals(copyAi.getCreaturesInPlay().size(), 3, "and they are ours");
        assertTrue(copy.getStack().isEmpty(), "the copy's stack is empty");
        assertFalse(pending(copy, copyAi), "nothing is pending any more");
        snapshot.requireSame(game);
        assertEquals(countCardsWithName(game, SPIRIT_NAME), 3, "the real game's Spirits are where they were");
    }

    /** Without a Synthetic Destiny cast the helper does nothing: the copy stays in Main 2 with its board. */
    @Test
    public void noPendingReturnLeavesTheCopyAlone() {
        board("Serra Angel", 6, false);
        noDeadline();
        final GameSimulator sim = GameSimulator.forRollout(game, ai, false);
        final Game copy = sim.getSimulatedGameState();
        final Player copyAi = sim.getSimulatedAiPlayer();
        final int battlefield = copy.getCardsIn(ZoneType.Battlefield).size();
        assertFalse(pending(copy, copyAi));

        Reflect.callStatic(FlatMonteCarloPicker.class, "playDestinyReturn", copy, copyAi);

        assertEquals(copy.getPhaseHandler().getPhase(), PhaseType.MAIN2, "the copy is still in Main 2");
        assertEquals(copy.getCardsIn(ZoneType.Battlefield).size(), battlefield, "its battlefield is unchanged");
        assertEquals(countCardsWithName(copy, SPIRIT_NAME), 3);
    }

    /** The opponent's Synthetic Destiny is the opponent's return: not ours to play out. */
    @Test
    public void anOpponentsReturnIsNotOurs() {
        board("Serra Angel", 6, false);
        noDeadline();
        put("Island", 6, opp, ZoneType.Battlefield);
        put("Grizzly Bears", 2, opp, ZoneType.Battlefield);
        put("Serra Angel", 10, opp, ZoneType.Library);
        put("Island", 10, opp, ZoneType.Library);
        final Card theirs = put(CARD, opp, ZoneType.Hand);
        final SpellAbility cast = theirs.getFirstSpellAbility();
        cast.setActivatingPlayer(opp);
        final GameSimulator sim = GameSimulator.forRollout(game, opp, false);
        assertTrue(sim.applySpellAbility(cast), "the opponent's copy casts Synthetic Destiny");
        final Game copy = sim.getSimulatedGameState();
        final Player copyOpp = sim.getSimulatedAiPlayer();
        final Player copyAi = copy.getPlayer(ai.getId());
        assertNotNull(copyAi);
        assertEquals(copyOpp.getCreaturesInPlay().size(), 0, "the opponent's creatures are exiled in the copy");
        assertTrue(pending(copy, copyOpp), "the opponent's return is pending");
        assertFalse(pending(copy, copyAi), "and it is not ours");
    }

    /**
     * The row's acceptance test: the AI's own Main-2 decision, Flat MC on, casts Synthetic Destiny, trading three
     * Spirit tokens for three library creatures. Before the fix the rule declined on the empty stack; with the rule
     * alone, every rollout of the cast scored the exiled board before the return and holding won.
     */
    @Test(timeOut = LONG)
    public void theMainTwoDecisionCastsSyntheticDestiny() {
        board("Serra Angel", 6, false);
        assertEquals(decide(), CARD);
    }

    /**
     * A neighbour: when the floor fails (a library of Savannah Lions), the Grizzly Bears in hand is still cast in Main 2.
     * Six Islands and two Forests, so that both cards can be paid for.
     */
    @Test(timeOut = LONG)
    public void aCheapCreatureIsStillCastWhenTheFloorFails() {
        board("Savannah Lions", 6, true);
        put("Grizzly Bears", ai, ZoneType.Hand);
        assertEquals(decide(), "Grizzly Bears");
    }

    // the board: the seat on the Default profile, `islands` Islands (and two Forests when `forests`), three Spirit
    // tokens, ten `libraryCreature` and ten Islands in the library, Synthetic Destiny in hand, our own Main 2
    private void board(final String libraryCreature, final int islands, final boolean forests) {
        setUpGame();
        profile("Default");
        put("Island", islands, ai, ZoneType.Battlefield);
        if (forests) {
            put("Forest", 2, ai, ZoneType.Battlefield);
        }
        addTokens(SPIRIT, 3, ai);
        for (int i = 0; i < 10; i++) {
            put(libraryCreature, ai, ZoneType.Library);
            put("Island", ai, ZoneType.Library);
        }
        fillLibrary(opp, 20);
        put(CARD, ai, ZoneType.Hand);
        at(PhaseType.MAIN2, ai);
        game.getAction().checkStateEffects(true);
    }

    // the AI's own choice, as FlatMonteCarloDefenseTest asks for it: Flat MC on, a ten-second AI timeout, a fixed seed
    private String decide() {
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        final Random saved = MyRandom.getRandom();
        MyRandom.setRandom(new Random(11L));
        try {
            final List<SpellAbility> chosen = ((PlayerControllerAi) ai.getController()).chooseSpellAbilityToPlay();
            return chosen == null || chosen.isEmpty() ? null : chosen.get(0).getHostCard().getName();
        } finally {
            MyRandom.setRandom(saved);
        }
    }

    private static boolean pending(final Game g, final Player p) {
        return (Boolean) Reflect.callStatic(FlatMonteCarloPicker.class, "destinyReturnPending", g, p);
    }

    private static SpellAbility spell(final Player p, final String name) {
        for (final Card c : p.getCardsIn(ZoneType.Hand)) {
            if (name.equals(c.getName())) {
                final SpellAbility sa = c.getFirstSpellAbility();
                sa.setActivatingPlayer(p);
                return sa;
            }
        }
        throw new AssertionError("no " + name + " in hand");
    }
}
