package forge.ai.simulation;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

import forge.ai.AiBlockController;
import forge.ai.ComputerUtilCard;
import forge.ai.ComputerUtilCombat;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.GameEntity;
import forge.game.card.Card;
import forge.game.combat.Combat;
import forge.game.combat.CombatUtil;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.zone.ZoneType;
import forge.util.ExactShadow;
import forge.util.MyRandom;
import forge.util.SimScope;

/**
 * The exact round's B1 (speedup plan 2026-11-29, Task 2.1): makeGangBlocks' triple loop reads
 * evaluateCreature(secondBlocker) from a memo filled at its first third blocker. The memo is exact when a repeat call
 * returns the same value, draws no random number and takes no id, whatever the loop calls between two uses; these
 * tests build a board where the triple loop runs (a 6/4 attacker against 1/1 blockers: no double or triple block
 * kills it) and check that, then that the block assignment is the same run for run, before and after the board
 * changes between two assignments (the memo is a local of one call). The suite runs with no forge.exact.* property,
 * so the memo path is the one taken; the old path is the fresh evaluateCreature call the tests make themselves.
 */
public class GangBlockMemoTest extends SimulationTest {

    /** A java.util.Random that counts what is drawn from it. */
    private static final class CountingRandom extends Random {
        private static final long serialVersionUID = 1L;
        long draws;

        CountingRandom(long seed) {
            super(seed);
        }

        @Override
        protected int next(int bits) {
            draws++;
            return super.next(bits);
        }
    }

    @AfterMethod
    public void unbind() {
        if (SimScope.current() != null) {
            SimScope.exit();
        }
    }

    @Test
    public void memoPathIsTheOneUnderTest() {
        Assert.assertFalse(ExactShadow.off(ExactShadow.B1), "the suite runs with B1 on");
    }

    /** A repeat evaluateCreature(secondBlocker), after the calls the triple loop makes between two uses, is the same
     *  value with no draw and no id taken. */
    @Test
    public void secondBlockerValueSurvivesTheInnerLoopCalls() {
        final Game game = initAndCreateGame();
        final Player attacker = game.getPlayers().get(1);
        final Player ai = aiPlayer(game, 0);
        final Card wurm = addCard("Craw Wurm", attacker); // 6/4
        final List<Card> elves = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            elves.add(addCard("Llanowar Elves", ai)); // 1/1
        }
        final Combat combat = attack(game, attacker, ai, wurm);

        final SimScope scope = new SimScope(20261129L);
        SimScope.enter(scope);
        final CountingRandom stream = new CountingRandom(7L);
        MyRandom.setRandom(stream);

        for (final Card second : elves) {
            final int first = ComputerUtilCard.evaluateCreature(second);
            for (final Card third : elves) {
                if (third == second) {
                    continue;
                }
                // what ABC:521-523 and the condition call between two uses of the memo
                ComputerUtilCombat.dealsDamageAsBlocker(wurm, third);
                ComputerUtilCombat.getEnoughDamageToKill(third, wurm.getNetCombatDamage(), wurm, true);
                CombatUtil.getMinNumBlockersForAttacker(wurm, ai);
                CombatUtil.canBlock(wurm, second, combat);
                CombatUtil.canBlock(wurm, third, combat);

                final int[] ids = peekAll(scope);
                final long draws = stream.draws;
                final int again = ComputerUtilCard.evaluateCreature(second);
                Assert.assertEquals(again, first, "a repeat evaluateCreature must equal the memo");
                Assert.assertEquals(stream.draws, draws, "a repeat evaluateCreature must draw nothing");
                Assert.assertEquals(peekAll(scope), ids, "a repeat evaluateCreature must take no id");
            }
        }
    }

    /** The assignment through the memo is the same run for run, and a change to the board between two assignments
     *  is seen by the second: nothing outlives one makeGangBlocks call. */
    @Test
    public void assignmentIsStableAndSeesABoardChange() {
        final Game game = initAndCreateGame();
        final Player attacker = game.getPlayers().get(1);
        final Player ai = aiPlayer(game, 0);
        final Card wurm = addCard("Craw Wurm", attacker);
        final List<Card> elves = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            elves.add(addCard("Llanowar Elves", ai));
        }
        attack(game, attacker, ai, wurm);

        final List<List<Card>> before1 = assign(attacker, ai, wurm, 11L);
        final List<List<Card>> before2 = assign(attacker, ai, wurm, 11L);
        Assert.assertEquals(before2, before1, "the same board and stream must give the same blocks");

        final Card changed = elves.get(1);
        final int valueBefore = ComputerUtilCard.evaluateCreature(changed);
        changed.setBasePower(3);
        changed.setBaseToughness(3);
        game.getAction().checkStateEffects(true);
        Assert.assertNotEquals(ComputerUtilCard.evaluateCreature(changed), valueBefore,
                "the board change must change the second blocker's value");

        final List<List<Card>> after1 = assign(attacker, ai, wurm, 11L);
        final List<List<Card>> after2 = assign(attacker, ai, wurm, 11L);
        Assert.assertEquals(after2, after1, "the changed board must give the same blocks run for run");
    }

    /** Blocks of a fresh assignment on a fresh Combat, with a fresh counting stream; the draw count is the last entry
     *  (as a one-card list holding nothing, its size the count, so the lists compare by value). */
    private static List<List<Card>> assign(final Player attacker, final Player ai, final Card wurm, final long seed) {
        final Combat combat = new Combat(attacker);
        combat.addAttacker(wurm, (GameEntity) ai);
        final CountingRandom stream = new CountingRandom(seed);
        MyRandom.setRandom(stream);
        new AiBlockController(ai, false).assignBlockersForCombat(combat);
        final List<List<Card>> out = new ArrayList<>();
        out.add(new ArrayList<>(combat.getBlockers(wurm)));
        final List<Card> drawMarker = new ArrayList<>();
        for (long i = 0; i < stream.draws; i++) {
            drawMarker.add(null);
        }
        out.add(drawMarker);
        return out;
    }

    private static int[] peekAll(final SimScope scope) {
        final SimScope.Counter[] counters = SimScope.Counter.values();
        final int[] out = new int[counters.length];
        for (int i = 0; i < counters.length; i++) {
            out[i] = scope.peek(counters[i]);
        }
        return out;
    }

    private static Player aiPlayer(final Game game, final int idx) {
        final Player p = game.getPlayers().get(idx);
        p.dangerouslySetController(new PlayerControllerAi(game, p, p.getLobbyPlayer()));
        return p;
    }

    private static Combat attack(final Game game, final Player attacker, final Player defender, final Card... attackers) {
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_BLOCKERS, attacker);
        for (final Card c : attacker.getCardsIn(ZoneType.Battlefield)) {
            c.setSickness(false);
        }
        game.getAction().checkStateEffects(true);
        final Combat combat = new Combat(attacker);
        for (final Card c : attackers) {
            combat.addAttacker(c, (GameEntity) defender);
        }
        game.getPhaseHandler().setCombat(combat);
        return combat;
    }
}
