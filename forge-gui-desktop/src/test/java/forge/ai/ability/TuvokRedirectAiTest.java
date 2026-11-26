package forge.ai.ability;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.ai.simulation.FlatMcSeat;
import forge.ai.simulation.Reflect;
import forge.ai.simulation.Scoped;
import forge.deck.Deck;
import forge.game.Game;
import forge.game.GameEntity;
import forge.game.GameRules;
import forge.game.GameStage;
import forge.game.GameType;
import forge.game.Match;
import forge.game.ability.ApiType;
import forge.game.ability.effects.ChangeCombatantsEffect;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.combat.Combat;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.SimScope;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Tuvok, Chief Tactical Officer (dead-card batch 5, row 26), the enters trigger and window B. In a pod the opponent
 * at index 0 attacks the AI (index 1) and the third player (index 2) sits at 10 life. The trigger's DB$
 * ChangeCombatants (TargetMin$ 0, TargetMax$ 2, Optional$ True) is mandatory (no OptionalDecider), but the stock
 * ChangeCombatantsAi.doTriggerNoCost chose no target for it, and refused the non-mandatory dry run of checkETBEffects.
 * The name-gated branch aims it at the two attackers coming at us that would deal us most, and the name-gated
 * chooseNewDefender turns on the weakest other opponent. Red before the fix: the trigger's targets, the dry run,
 * the new defender and the pod decision. Misleading Signpost, the neighbour with the same trigger shape, keeps its
 * answers.
 */
public class TuvokRedirectAiTest extends AITest {
    private static final String TUVOK = "Tuvok, Chief Tactical Officer";

    private Game game;
    private Player opp;
    private Player ai;
    private Player third;

    private void pod() {
        game = initAndCreateThreePlayerGame();
        opp = game.getPlayers().get(0);
        ai = game.getPlayers().get(1);
        third = game.getPlayers().get(2);
        AssertJUnit.assertTrue(ai.isOpponentOf(opp) && ai.isOpponentOf(third) && opp.isOpponentOf(third));
        third.setLife(10, null);
        game.AI_TIMEOUT = Integer.MAX_VALUE;
        game.AI_CAN_USE_TIMEOUT = false;
    }

    /** The opponent's declare-attackers step, with a combat of the opponent's in which each of {@code attackers}
     *  attacks the AI (devModeSet creates no combat). */
    private Combat attackOnUs(final List<Card> attackers) {
        final PhaseHandler ph = game.getPhaseHandler();
        ph.devModeSet(PhaseType.COMBAT_DECLARE_ATTACKERS, opp);
        final Combat combat = new Combat(opp);
        Reflect.set(ph, "combat", combat);
        for (final Card a : attackers) {
            combat.addAttacker(a, ai);
        }
        AssertJUnit.assertSame(combat, game.getCombat());
        return combat;
    }

    /** The enters trigger's ability, copied for Tuvok's controller as the trigger handler does. */
    private static SpellAbility etb(final Card host, final Player controller) {
        for (final Trigger t : host.getTriggers()) {
            if (t.getMode() == TriggerType.ChangesZone) {
                final SpellAbility sa = t.ensureAbility().copy(controller);
                sa.setTrigger(t);
                return sa;
            }
        }
        AssertJUnit.fail("no enters trigger on " + host);
        return null;
    }

    private static SpellAbility castOf(final Card c) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isSpell()) {
                sa.setActivatingPlayer(c.getController());
                return sa;
            }
        }
        throw new AssertionError(c + " has no spell");
    }

    private static AiController brains(final Player p) {
        return ((PlayerControllerAi) p.getController()).getAi();
    }

    /** The defender ChangeCombatantsAi chooses for {@code attacker} at the trigger's resolution, over the combat's
     *  defenders, as SpellAbilityEffect.addToCombat asks it. */
    private GameEntity newDefender(final SpellAbility trigger, final Combat combat, final Card attacker) {
        final Map<String, Object> params = new HashMap<>();
        params.put("Attacker", attacker);
        return SpellApiToAi.Converter.get(ApiType.ChangeCombatants).chooseSingleEntity(ai, trigger,
                new ArrayList<GameEntity>(combat.getDefenders()), false, null, params);
    }

    /** The rule's window B, asked by reflection; with no rule class (before the fix) no window is open. */
    private Object attackWindow() {
        final Class<?> rule;
        try {
            rule = SpecialCardAi.class.getClassLoader().loadClass("forge.ai.SpecialCardAi$TuvokChiefTacticalOfficer");
        } catch (final ClassNotFoundException e) {
            return Boolean.FALSE;
        }
        return Reflect.callStatic(rule, "attackWindow", ai);
    }

    /**
     * The real, mandatory trigger: the targets are the two Hill Giants (the biggest attackers at us), never the Bears;
     * at resolution both Giants attack the third player, the weakest other opponent, and the Bears still attack us.
     * Red before the fix: the stock mandatory answer is WillPlay with no target, so nothing is reselected.
     */
    @Test
    public void theTriggerTurnsTheTwoBiggestAttackersOnTheWeakestOtherOpponent() {
        pod();
        final Card tuvok = addCard(TUVOK, ai);
        final Card giant1 = addCard("Hill Giant", opp);
        final Card giant2 = addCard("Hill Giant", opp);
        final Card bears = addCard("Grizzly Bears", opp);
        final Combat combat = attackOnUs(List.of(bears, giant1, giant2));
        final SpellAbility trigger = etb(tuvok, ai);

        AssertJUnit.assertTrue("the AI refused its own mandatory trigger", brains(ai).doTrigger(trigger, true));
        final CardCollectionView targets = trigger.getTargets().getTargetCards();
        AssertJUnit.assertEquals("targets " + targets, 2, targets.size());
        AssertJUnit.assertTrue("targets " + targets, targets.contains(giant1) && targets.contains(giant2));

        new ChangeCombatantsEffect().resolve(trigger);
        AssertJUnit.assertEquals(third, combat.getDefenderByAttacker(giant1));
        AssertJUnit.assertEquals(third, combat.getDefenderByAttacker(giant2));
        AssertJUnit.assertEquals(ai, combat.getDefenderByAttacker(bears));
    }

    /**
     * The cast's dry run of the enters trigger (checkETBEffects) passes in any phase: here in our own second main
     * phase, where the trigger cannot fire. Red before the fix: BadEtbEffects (CantPlayAi for the non-mandatory ask).
     */
    @Test
    public void theDryRunApprovesInAnyPhase() {
        pod();
        final SpellAbility cast = castOf(addCardToZone(TUVOK, ai, ZoneType.Hand));
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        AssertJUnit.assertTrue("the dry run refused the cast",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
    }

    /**
     * The new defender is not a target of the trigger: no player is a valid target of its ValidTgts$
     * Creature.attacking, so the stock isTargetableBy filter refuses every player, yet the name-gated choice puts the
     * Giant on the third player. Red before the fix: null (the stock filter).
     */
    @Test
    public void theNewDefenderIsChosenThoughNoPlayerIsATargetOfTheTrigger() {
        pod();
        final Card tuvok = addCard(TUVOK, ai);
        final Card giant = addCard("Hill Giant", opp);
        final Combat combat = attackOnUs(List.of(giant));
        final SpellAbility trigger = etb(tuvok, ai);
        trigger.getTargets().add(giant);

        AssertJUnit.assertFalse("no player is a target of the trigger", trigger.canTarget(third));
        AssertJUnit.assertSame(third, newDefender(trigger, combat, giant));
    }

    /**
     * Only an attack coming at us is moved: a Giant attacking the third player is left where it is (null), a Giant
     * attacking us goes to the third player. And with only the Giant at the third player attacking, window B is
     * closed. Red before the fix for the attacker at us only (stock null).
     */
    @Test
    public void aRedirectNeverMovesAnAttackNotComingAtUs() {
        pod();
        final Card tuvok = addCard(TUVOK, ai);
        final Card atThird = addCard("Hill Giant", opp);
        final Card atUs = addCard("Hill Giant", opp);
        final Combat combat = attackOnUs(List.of(atUs));
        combat.addAttacker(atThird, third);
        AssertJUnit.assertEquals(third, combat.getDefenderByAttacker(atThird));
        final SpellAbility trigger = etb(tuvok, ai);
        trigger.getTargets().add(atUs);
        trigger.getTargets().add(atThird);

        AssertJUnit.assertNull("an attack on another player is not ours to move", newDefender(trigger, combat, atThird));
        AssertJUnit.assertSame(third, newDefender(trigger, combat, atUs));

        pod();
        castOf(addCardToZone(TUVOK, ai, ZoneType.Hand));
        addCards("Island", 3, ai);
        final Card only = addCard("Hill Giant", opp);
        final Combat second = attackOnUs(List.of());
        second.addAttacker(only, third);
        AssertJUnit.assertTrue(game.getStack().isEmpty());
        AssertJUnit.assertEquals("nothing attacks us: no window", Boolean.FALSE, attackWindow());
    }

    /**
     * Two players (the replay's every deal): no other opponent can take the attack, so window B stays closed and the
     * real mandatory trigger resolves on no target. Green before and after.
     */
    @Test
    public void noOtherOpponentNoWindowInTwoPlayers() {
        game = initAndCreateGame();
        opp = game.getPlayers().get(0);
        ai = game.getPlayers().get(1);
        third = null;
        game.AI_TIMEOUT = Integer.MAX_VALUE;
        game.AI_CAN_USE_TIMEOUT = false;
        final SpellAbility cast = castOf(addCardToZone(TUVOK, ai, ZoneType.Hand));
        addCards("Island", 3, ai);
        final Card giant1 = addCard("Hill Giant", opp);
        final Card giant2 = addCard("Hill Giant", opp);
        attackOnUs(List.of(giant1, giant2));
        AssertJUnit.assertTrue(game.getStack().isEmpty());

        AssertJUnit.assertEquals("no other opponent: no window", Boolean.FALSE, attackWindow());
        final boolean readmits = Scoped.under(new SimScope(1L), () -> SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        AssertJUnit.assertFalse("no other opponent: no readmit", readmits);

        final Card tuvok = addCard(TUVOK, ai);
        final SpellAbility trigger = etb(tuvok, ai);
        AssertJUnit.assertTrue("the AI refused its own mandatory trigger", brains(ai).doTrigger(trigger, true));
        AssertJUnit.assertTrue("no target in two players", trigger.getTargets().getTargetCards().isEmpty());
    }

    /**
     * Neighbour (green before and after): Misleading Signpost's trigger, the same DB$ ChangeCombatants shape with an
     * OptionalDecider, still meets the stock non-mandatory answer, CantPlayAi, and the stock defender choice (null:
     * its isTargetableBy filter, unchanged for every other host), and its own rule still casts it in the end step
     * before our turn and nowhere else.
     */
    @Test
    public void misleadingSignpostKeepsItsAnswers() {
        pod();
        final Card signpost = addCard("Misleading Signpost", ai);
        final Card giant = addCard("Hill Giant", opp);
        final Combat combat = attackOnUs(List.of(giant));
        final SpellAbility trigger = etb(signpost, ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, SpellApiToAi.Converter.get(ApiType.ChangeCombatants)
                .doTriggerNoCostWithSubs(ai, trigger, false).decision());
        trigger.getTargets().add(giant);
        AssertJUnit.assertNull("the stock defender choice, as before", newDefender(trigger, combat, giant));

        final SpellAbility cast = castOf(addCardToZone("Misleading Signpost", ai, ZoneType.Hand));
        addCards("Island", 3, ai);
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opp);
        AssertJUnit.assertSame(ai, game.getPhaseHandler().getNextTurn());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, SpecialCardAi.MisleadingSignpost.consider(ai, cast).decision());
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        AssertJUnit.assertEquals(AiPlayDecision.AnotherTime,
                SpecialCardAi.MisleadingSignpost.consider(ai, cast).decision());
    }

    /**
     * Four players: the opponent at index 0 attacks us (index 1), p2 (index 2) at 15 and p3 (index 3) at 10. The
     * combat's defenders are [ai, p2, p3], so the weaker player comes later: the Giant goes to p3; with p2 at 8 it
     * goes to p2. Red before the fix: null (the stock filter).
     */
    @Test
    public void theWeakestOfTwoOtherOpponentsTakesTheAttack() {
        initAndCreateGame();
        final List<RegisteredPlayer> players = new ArrayList<>();
        players.add(new RegisteredPlayer(new Deck()).setPlayer(new LobbyPlayerAi("opponent", null)));
        players.add(new RegisteredPlayer(new Deck()).setPlayer(new LobbyPlayerAi("ai", null)));
        players.add(new RegisteredPlayer(new Deck()).setPlayer(new LobbyPlayerAi("p2", null)));
        players.add(new RegisteredPlayer(new Deck()).setPlayer(new LobbyPlayerAi("p3", null)));
        final GameRules rules = new GameRules(GameType.Constructed);
        final Match match = new Match(rules, players, "Test");
        game = new Game(players, rules, match);
        game.setAge(GameStage.Play);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, game.getPlayers().get(1));
        game.getPhaseHandler().onStackResolved();
        game.AI_TIMEOUT = Integer.MAX_VALUE;
        game.AI_CAN_USE_TIMEOUT = false;
        opp = game.getPlayers().get(0);
        ai = game.getPlayers().get(1);
        final Player p2 = game.getPlayers().get(2);
        final Player p3 = game.getPlayers().get(3);
        third = p3;
        p2.setLife(15, null);
        p3.setLife(10, null);

        final Card tuvok = addCard(TUVOK, ai);
        final Card giant = addCard("Hill Giant", opp);
        final Combat combat = attackOnUs(List.of(giant));
        final SpellAbility trigger = etb(tuvok, ai);
        trigger.getTargets().add(giant);
        AssertJUnit.assertEquals(List.of(ai, p2, p3), new ArrayList<GameEntity>(combat.getDefenders()));

        AssertJUnit.assertSame(p3, newDefender(trigger, combat, giant));
        p2.setLife(8, null);
        AssertJUnit.assertSame(p2, newDefender(trigger, combat, giant));
        // a tie goes to the first of the combat's defenders
        p2.setLife(10, null);
        AssertJUnit.assertSame("a tie at 10 life", p2, newDefender(trigger, combat, giant));
    }

    /**
     * Window B through the decision (section 10, item 3c): the opponent's two Hill Giants attack us, the third player
     * at 10, Tuvok in our hand and three Islands, our priority in the opponent's declare-attackers step with an empty
     * stack. The seat is a full Flat MC one (Default profile, deadline off); Mode.RESPOND compares the cast with
     * passing. Stepped through the game loop until the declare-blockers step: Tuvok is on our battlefield and both
     * Giants attack the third player. Red before the fix: no readmit, and the cast never happens.
     */
    @Test(timeOut = 600_000)
    public void castsTuvokIntoAnAttackAndTurnsTheGiants() throws ClassNotFoundException {
        pod();
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        brains(ai).setFlatMonteCarloOverride(true);
        brains(ai).setFlatMcSeat(FlatMcSeat.parse("default"));
        for (final Player p : game.getPlayers()) {
            for (int i = 0; i < 10; i++) {
                addCardToZone("Island", p, ZoneType.Library);
            }
        }
        final SpellAbility cast = castOf(addCardToZone(TUVOK, ai, ZoneType.Hand));
        addCards("Island", 3, ai);
        final Card giant1 = addCard("Hill Giant", opp);
        final Card giant2 = addCard("Hill Giant", opp);
        final Combat combat = attackOnUs(List.of(giant1, giant2));
        final PhaseHandler ph = game.getPhaseHandler();
        ph.setPriority(ai);
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertTrue("a full seat plays Flat MC", brains(ai).flatMonteCarloActive());
        AssertJUnit.assertTrue(game.getStack().isEmpty());

        final boolean readmits = Scoped.under(new SimScope(1L), () -> SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        AssertJUnit.assertTrue("window B is open: attackers at us, another opponent to take them", readmits);
        final Class<?> rule = SpecialCardAi.class.getClassLoader().loadClass(
                "forge.ai.SpecialCardAi$TuvokChiefTacticalOfficer");
        AssertJUnit.assertEquals(Boolean.TRUE, Reflect.callStatic(rule, "attackWindow", ai));

        ph.onStackResolved();
        Scoped.under(new SimScope(11L), () -> {
            for (int i = 0; i < 80 && !game.isGameOver() && !ph.is(PhaseType.COMBAT_DECLARE_BLOCKERS)
                    && ph.is(PhaseType.COMBAT_DECLARE_ATTACKERS); i++) {
                ph.mainLoopStep();
            }
            return null;
        });
        AssertJUnit.assertEquals("the seat casts Tuvok into the attack:\n" + game, 1, countCardsWithName(game, TUVOK));
        AssertJUnit.assertSame(ai, findCardWithName(game, TUVOK).getController());
        AssertJUnit.assertSame(combat, game.getCombat());
        AssertJUnit.assertEquals(third, combat.getDefenderByAttacker(giant1));
        AssertJUnit.assertEquals(third, combat.getDefenderByAttacker(giant2));
    }
}
