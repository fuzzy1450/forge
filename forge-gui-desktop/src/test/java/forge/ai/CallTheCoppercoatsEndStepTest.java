package forge.ai;

import java.lang.reflect.Method;
import java.util.List;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import com.google.common.collect.Iterables;
import com.google.common.collect.Lists;

import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardLists;
import forge.game.combat.Combat;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Call the Coppercoats (dead-card batch 5, row 23). Batch 4's row (G3 readmit, TokenAi's two routes,
 * SpecialCardAi.CallTheCoppercoats.consider) approves the cast at an opponent's end step before our turn, but under
 * Flat MC that window is chooseReactively's END_STEP mode, whose rollouts compared the approved cast with passing and
 * never chose it (0 owner casts in 326 holds on 2.0.15+71ae1d774df). The fix makes the admitted cast a sure play in
 * AiController.getSpellAbilityToPlay's empty-stack Flat MC block (SpecialCardAi.CallTheCoppercoats.sureEndStepCast),
 * unless an opposing permanent has a trigger that can fire when a creature enters under our control. The members the
 * fix adds are reached by reflection, so the class compiles and runs before the fix. Guards: the row's floor of three,
 * our own turn, another instant at the same end step, an opposing enter punisher, a live mana reservation.
 */
public class CallTheCoppercoatsEndStepTest extends AITest {
    private static final int LONG = 240_000;
    private static final String CARD = "Call the Coppercoats";

    private Game game;
    private Player ai;
    private Player opp;

    private void setUp() {
        game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        ai = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
        fillLibrary(ai, 20);
        fillLibrary(opp, 20);
    }

    /** The AI's chosen plays at that phase of the turn of {@code turnOf}; the combat is set after the phase. */
    private List<SpellAbility> choose(final PhaseType phase, final Player turnOf, final Combat combat) {
        game.getPhaseHandler().devModeSet(phase, turnOf);
        if (combat != null) {
            game.getPhaseHandler().setCombat(combat);
        }
        game.getAction().checkStateEffects(true);
        return ((PlayerControllerAi) ai.getController()).chooseSpellAbilityToPlay();
    }

    /** The name of the AI's decision at that phase of the turn of {@code turnOf}, or null for a pass. */
    private String nextPlay(final PhaseType phase, final Player turnOf, final Combat combat) {
        final List<SpellAbility> chosen = choose(phase, turnOf, combat);
        return chosen == null || chosen.isEmpty() ? null : chosen.get(0).getHostCard().getName();
    }

    private Card ready(final String name, final Player owner) {
        final Card c = addCardToZone(name, owner, ZoneType.Battlefield);
        c.setSickness(false);
        return c;
    }

    /** The AI's hand abilities, as the controller lists them. */
    private List<SpellAbility> handList() {
        return ComputerUtilAbility.getSpellAbilities(ai.getCardsIn(ZoneType.Hand), ai);
    }

    /** SpecialCardAi.CallTheCoppercoats.sureEndStepCast, the member the fix adds. */
    private SpellAbility sureEndStepCast(final List<SpellAbility> saList) throws ReflectiveOperationException {
        final Method m = SpecialCardAi.CallTheCoppercoats.class.getMethod("sureEndStepCast", Player.class, List.class);
        return (SpellAbility) m.invoke(null, ai, saList);
    }

    /** {@code plains} Plains and the card for the AI, {@code bears} Grizzly Bears for the opponent. */
    private List<Card> board(final int plains, final int bears) {
        final List<Card> lands = addCards("Plains", plains, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        for (int i = 0; i < bears; i++) {
            ready("Grizzly Bears", opp);
        }
        return lands;
    }

    @Test(timeOut = LONG)
    public void castsAtTheOpponentsEndStepBeforeOurTurn() {
        // red before the fix: the END_STEP rollouts pass
        setUp();
        board(3, 3);
        final List<SpellAbility> chosen = choose(PhaseType.END_OF_TURN, opp, null);
        final String play = chosen == null || chosen.isEmpty() ? null : chosen.get(0).getHostCard().getName();
        AssertJUnit.assertEquals("three 1/1s for {2}{W} at the last moment the mana is ours", CARD, play);
        final SpellAbility sa = chosen.get(0);
        AssertJUnit.assertEquals("one target, the opponent",
                Lists.newArrayList(opp), Lists.newArrayList(sa.getTargets().getTargetPlayers()));
    }

    @Test(timeOut = LONG)
    public void waitsBelowTheFloor() {
        setUp();
        board(3, 2);
        final String play = nextPlay(PhaseType.END_OF_TURN, opp, null);
        AssertJUnit.assertNull("two bodies are below the row's floor of three (the AI chose " + play + ")", play);
    }

    @Test(timeOut = LONG)
    public void noSurePlayOnOurOwnTurn() throws ReflectiveOperationException {
        setUp();
        board(3, 3);
        final String play = nextPlay(PhaseType.MAIN2, ai, null);
        AssertJUnit.assertFalse("the row admits nothing in our own Main 2", CARD.equals(play));
        AssertJUnit.assertNull(sureEndStepCast(handList()));
    }

    @Test(timeOut = LONG)
    public void anotherInstantStillGoesToTheRollouts() throws ReflectiveOperationException {
        setUp();
        addCards("Island", 3, ai);
        addCardToZone("Think Twice", ai, ZoneType.Hand);
        for (int i = 0; i < 3; i++) {
            ready("Grizzly Bears", opp);
        }
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opp);
        AssertJUnit.assertNull("only the row's own hand cast is a sure play", sureEndStepCast(handList()));
        final String play = nextPlay(PhaseType.END_OF_TURN, opp, null);
        AssertJUnit.assertFalse(CARD.equals(play));
    }

    @Test(timeOut = LONG)
    public void anEnterPunisherLeavesItToTheRollouts() throws ReflectiveOperationException {
        setUp();
        ai.setLife(3, null);
        addCards("Plains", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        ready("Suture Priest", opp);
        ready("Grizzly Bears", opp);
        ready("Grizzly Bears", opp);
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opp);
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertNull("Suture Priest's 'a creature an opponent controls enters' is left to the rollouts",
                sureEndStepCast(handList()));
        // since the guard fix 693f6c764b5 the END_STEP rollouts really decide here, and the cast would be lethal for us
        AssertJUnit.assertFalse("three tokens into Suture Priest at 3 life", CARD.equals(nextPlay(PhaseType.END_OF_TURN, opp, null)));
    }

    @Test(timeOut = LONG)
    public void theDefendCastIsTheRolloutsCall() {
        // since the guard fix 693f6c764b5 the stock path's aimed cast is open in the opponent's declare-attackers step:
        // whatever the rollouts choose, it is a pass or Call the Coppercoats aimed at the one opponent, nothing else
        setUp();
        board(3, 3);
        final Card attacker = Iterables.get(opp.getCardsIn(ZoneType.Battlefield), 0);
        final Combat combat = new Combat(opp);
        combat.addAttacker(attacker, ai);
        final List<SpellAbility> chosen = choose(PhaseType.COMBAT_DECLARE_ATTACKERS, opp, combat);
        final SpellAbility play = chosen == null || chosen.isEmpty() ? null : chosen.get(0);
        if (play != null) {
            AssertJUnit.assertEquals("no other card is played", CARD, play.getHostCard().getName());
            AssertJUnit.assertEquals("one target, the opponent",
                    Lists.newArrayList(opp), Lists.newArrayList(play.getTargets().getTargetPlayers()));
            AssertJUnit.assertEquals(1, play.getTargets().size());
        }
    }

    @Test(timeOut = LONG)
    public void theEndStepRolloutsCanCastWhenTheSurePlayDeclines() throws ReflectiveOperationException {
        // aLiveReservationWaits' board: the sure play declines for a reservation, no danger; the stock path may still
        // cast, so the answer is a pass or the card aimed at the one opponent
        setUp();
        final List<Card> lands = board(3, 3);
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opp);
        game.getAction().checkStateEffects(true);
        AiCardMemory.rememberCard(ai, lands.get(0), AiCardMemory.MemorySet.HELD_MANA_SOURCES_FOR_NEXT_SPELL);
        AssertJUnit.assertNull("a mana source the AI holds for its next spell", sureEndStepCast(handList()));
        final List<SpellAbility> chosen = ((PlayerControllerAi) ai.getController()).chooseSpellAbilityToPlay();
        final SpellAbility play = chosen == null || chosen.isEmpty() ? null : chosen.get(0);
        if (play != null) {
            AssertJUnit.assertEquals("no other card is played", CARD, play.getHostCard().getName());
            AssertJUnit.assertEquals("one target, the opponent",
                    Lists.newArrayList(opp), Lists.newArrayList(play.getTargets().getTargetPlayers()));
        }
    }

    @Test(timeOut = LONG)
    public void theOpponentsOwnEnterTriggerDoesNotStopIt() {
        // red before the fix, as castsAtTheOpponentsEndStepBeforeOurTurn: pins the YouCtrl exception
        setUp();
        board(3, 3);
        ready("Impact Tremors", opp);
        final String play = nextPlay(PhaseType.END_OF_TURN, opp, null);
        AssertJUnit.assertEquals("Impact Tremors fires only for its controller's creatures", CARD, play);
    }

    @Test(timeOut = LONG)
    public void resolvesThreeTokensOnThreeLands() {
        // red before the fix: nothing is chosen
        setUp();
        final List<Card> lands = board(5, 3);
        final List<SpellAbility> chosenList = choose(PhaseType.END_OF_TURN, opp, null);
        AssertJUnit.assertFalse("the AI passed", chosenList == null || chosenList.isEmpty());
        final SpellAbility chosen = chosenList.get(0);
        AssertJUnit.assertEquals(CARD, chosen.getHostCard().getName());
        AssertJUnit.assertEquals(1, chosen.getTargets().size());
        AssertJUnit.assertSame(opp, Iterables.getOnlyElement(chosen.getTargets().getTargetPlayers()));
        AssertJUnit.assertTrue("the cast was not made", ComputerUtil.handlePlayingSpellAbility(ai, chosen, null));
        game.getStack().resolveStack();
        final CardCollection tokens = CardLists.filter(ai.getCardsIn(ZoneType.Battlefield), Card::isToken);
        AssertJUnit.assertEquals("three creature tokens", 3, CardLists.count(tokens, Card::isCreature));
        AssertJUnit.assertEquals("three Human Soldiers", 3,
                CardLists.getType(CardLists.getType(tokens, "Human"), "Soldier").size());
        int tapped = 0;
        for (final Card land : lands) {
            if (land.isTapped()) {
                tapped++;
            }
        }
        AssertJUnit.assertEquals("{2}{W} and no Strive surcharge", 3, tapped);
    }

    @Test(timeOut = LONG)
    public void aLiveReservationWaits() throws ReflectiveOperationException {
        setUp();
        final List<Card> lands = board(3, 3);
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opp);
        game.getAction().checkStateEffects(true);
        AiCardMemory.rememberCard(ai, lands.get(0), AiCardMemory.MemorySet.HELD_MANA_SOURCES_FOR_NEXT_SPELL);
        AssertJUnit.assertNull("a mana source the AI holds for its next spell", sureEndStepCast(handList()));
    }
}
