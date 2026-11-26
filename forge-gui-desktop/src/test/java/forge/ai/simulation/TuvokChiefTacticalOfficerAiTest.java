package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertSame;
import static org.testng.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.testng.annotations.Test;

import forge.ai.AiPlayDecision;
import forge.ai.SpecialCardAi;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import forge.util.SimScope;

/**
 * Tuvok, Chief Tactical Officer (dead-card batch 5, row 26). A flash 2/3 marked AI:RemoveDeck:All, held 311 times
 * and never cast: with no readmit row a full Flat MC seat never approves it (AiController.isFlatMcOnlyPlay) and
 * discovery files it as a creature (no broad discovery), and behind that its enters trigger, a DB$ ChangeCombatants
 * with TargetMin$ 0, failed checkETBEffects' dry run (ChangeCombatantsAi.doTriggerNoCost answered CantPlayAi for the
 * non-mandatory ask), so canPlaySa said BadEtbEffects in every phase. The fix: a readmit row (our own regular hand
 * cast, {2}{U} of honest mana, in the end step of the player right before our turn, never our own, or in an
 * opponent's declare-attackers step that a pod can turn away from us) and a name-gated ChangeCombatantsAi branch
 * that answers the trigger. Two players here, the seat a full Flat MC one with the Default profile and the deadline
 * off, as served games seat it. Red before the fix: the end-step readmit, the walk's approval, the dry run and the
 * game loop's cast. Guards, green before and after: our own main phase, two Islands, the extra turn, a commander and
 * a Play-effect cast, and the readmit's draws.
 */
public class TuvokChiefTacticalOfficerAiTest extends FlatMcTestBase {
    private static final String TUVOK = "Tuvok, Chief Tactical Officer";

    /** The seat under test as the sim runner seats a default word (FlatMcReadmitTest's fullSeat). */
    private void fullSeat() {
        setUpGame();
        profile("Default");
        brain().setFlatMonteCarloOverride(true);
        brain().setFlatMcSeat(FlatMcSeat.parse("default"));
        noDeadline();
        put("Island", 10, ai, ZoneType.Library);
        put("Island", 10, opp, ZoneType.Library);
    }

    /** The spell that casts {@code c}, its activator its controller. */
    private static SpellAbility castOf(final Card c) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isSpell()) {
                sa.setActivatingPlayer(c.getController());
                return sa;
            }
        }
        throw new AssertionError(c + " has no spell");
    }

    /** The row's answer now, asked on a thread of its own (FlatMcReadmitTest's rowReadmits). */
    private boolean rowReadmits(final SpellAbility sa) {
        return Scoped.under(new SimScope(1L), () -> SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
    }

    /** The walk of AiController (chooseSpellAbilitiesToPlayFromList) over {@code plays}, discovery on. */
    @SuppressWarnings("unchecked")
    private List<SpellAbility> walk(final List<SpellAbility> plays, final List<SpellAbility> extras) {
        return (List<SpellAbility>) Reflect.call(brain(), "chooseSpellAbilitiesToPlayFromList", new ArrayList<>(plays),
                true, 4, extras);
    }

    /** Tuvok in our hand and three Islands of ours, at the opponent's end step, right before our turn. */
    private SpellAbility endStepBoard() {
        fullSeat();
        final SpellAbility cast = castOf(put(TUVOK, ai, ZoneType.Hand));
        put("Island", 3, ai, ZoneType.Battlefield);
        at(PhaseType.END_OF_TURN, opp);
        game.getAction().checkStateEffects(true);
        assertTrue(brain().flatMonteCarloActive(), "a full seat plays Flat MC");
        assertSame(game.getPhaseHandler().getNextTurn(), ai, "the board is the end step before our turn");
        return cast;
    }

    /**
     * Window A: the opponent's end step before our turn, {2}{U} open. The row readmits the cast, so it is not a play
     * for the rollouts alone, the walk approves it, the enters trigger's dry run passes and canPlaySa says WillPlay.
     * Red before the fix: no row (readmit false, isFlatMcOnlyPlay true, the walk approves nothing) and BadEtbEffects.
     */
    @Test(timeOut = 300_000)
    public void readmitsAndApprovesTheCastInTheEndStepBeforeOurTurn() {
        final SpellAbility cast = endStepBoard();
        assertTrue(rowReadmits(cast), "window A is open: our own hand cast, {2}{U}, the end step before our turn");
        assertFalse(brain().isFlatMcOnlyPlay(cast), "its own row readmits it now");

        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(cast), extras);
        assertTrue(approved.contains(cast), "the walk approves the readmitted cast; approved " + approved
                + ", discovered " + extras);

        assertTrue(brain().checkETBEffects(cast.getHostCard(), cast, null),
                "the enters trigger's dry run refused the cast (BadEtbEffects)");
        assertEquals(brain().canPlaySa(cast), AiPlayDecision.WillPlay);
    }

    /**
     * The decision itself: the same board stepped through the game loop under a scope, as a served game runs, until
     * our turn begins. The seat casts Tuvok in the opponent's end step (Mode.END_STEP compares the cast with passing),
     * and the 2/3 is on our battlefield when our turn begins. Red before the fix: it stays in hand (on our own turn
     * the discovery refuses a flash permanent, and the heuristics never approve it).
     */
    @Test(timeOut = 300_000)
    public void castsItThroughTheGameLoop() {
        endStepBoard();
        game.getPhaseHandler().onStackResolved();
        Scoped.under(new SimScope(11L), () -> {
            for (int i = 0; i < 60 && !game.isGameOver() && countCardsWithName(game, TUVOK) == 0
                    && !game.getPhaseHandler().isPlayerTurn(ai); i++) {
                game.getPhaseHandler().mainLoopStep();
            }
            return null;
        });
        assertEquals(countCardsWithName(game, TUVOK), 1, "the seat casts Tuvok before our turn:\n"
                + gameStateToString(game));
        assertSame(findCardWithName(game, TUVOK).getController(), ai);
    }

    /**
     * Guards (green before and after): our own first main phase is no window, whatever mana we have (the readmit
     * refuses it, so the card stays a play for the rollouts alone, which discovery refuses on our own turn), and the
     * opponent's end step with only two Islands is not paid for.
     */
    @Test(timeOut = 120_000)
    public void keepsItInHandInOurOwnMainPhaseAndWithTwoIslands() {
        fullSeat();
        final SpellAbility cast = castOf(put(TUVOK, ai, ZoneType.Hand));
        final List<Card> islands = put("Island", 3, ai, ZoneType.Battlefield);
        at(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        assertFalse(rowReadmits(cast), "our own main phase is no window");
        assertTrue(brain().isFlatMcOnlyPlay(cast), "outside its windows: a play for the rollouts alone");

        ai.getZone(ZoneType.Battlefield).remove(islands.get(0));
        at(PhaseType.END_OF_TURN, opp);
        game.getAction().checkStateEffects(true);
        assertSame(game.getPhaseHandler().getNextTurn(), ai);
        assertFalse(rowReadmits(cast), "two Islands do not pay {2}{U}");
        assertTrue(brain().isFlatMcOnlyPlay(cast));
    }

    /** The readmit draws nothing, in its window or out of it (zones, phases, honest mana only). */
    @Test(timeOut = 120_000)
    public void readmitDrawsNothing() {
        final SpellAbility cast = endStepBoard();
        long before = MyRandom.callCount();
        SpecialCardAi.RemoveDeckFilter.readmit(ai, cast);
        assertEquals(MyRandom.callCount(), before, "the readmit drew in its window");

        at(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        before = MyRandom.callCount();
        SpecialCardAi.RemoveDeckFilter.readmit(ai, cast);
        assertEquals(MyRandom.callCount(), before, "the readmit drew out of its window");
    }

    /**
     * Section 10, item 2: with an extra turn of ours queued, our own end step has getNextTurn() == us, yet it is our
     * own turn: no window (the approval path has no own-turn refusal of its own). Green before the fix (no row at
     * all); red against a fix without endStepWindow's !isPlayerTurn(ai).
     */
    @Test(timeOut = 120_000)
    public void refusesOurOwnEndStepBeforeAnExtraTurn() {
        fullSeat();
        final SpellAbility cast = castOf(put(TUVOK, ai, ZoneType.Hand));
        put("Island", 3, ai, ZoneType.Battlefield);
        at(PhaseType.END_OF_TURN, ai);
        game.getPhaseHandler().addExtraTurn(ai);
        game.getAction().checkStateEffects(true);
        assertSame(game.getPhaseHandler().getNextTurn(), ai, "the board is our own end step before our extra turn");
        assertTrue(game.getPhaseHandler().isPlayerTurn(ai));
        assertFalse(rowReadmits(cast), "our own end step is no window, extra turn or not");
        assertTrue(brain().isFlatMcOnlyPlay(cast));
    }

    /**
     * Section 10, item 3b (green before and after): the key's zone and source halves. Tuvok as our commander in the
     * command zone, and a cast of it by a Play effect, are not our own regular hand cast, in window A's very step.
     */
    @Test(timeOut = 120_000)
    public void staysFlatMcOnlyOutsideOurHand() {
        fullSeat();
        final Card commander = put(TUVOK, ai, ZoneType.Command);
        ai.addCommander(commander);
        final SpellAbility fromCommand = castOf(commander);
        final SpellAbility fromHand = castOf(put(TUVOK, ai, ZoneType.Hand));
        put("Island", 3, ai, ZoneType.Battlefield);
        at(PhaseType.END_OF_TURN, opp);
        game.getAction().checkStateEffects(true);
        assertSame(game.getPhaseHandler().getNextTurn(), ai);
        assertFalse(rowReadmits(fromCommand), "a command-zone cast is not a hand cast");
        assertTrue(brain().isFlatMcOnlyPlay(fromCommand));

        final SpellAbility played = fromHand.copy(ai);
        played.setCastFromPlayEffect(true);
        assertFalse(rowReadmits(played), "a Play-effect cast is not our own regular cast");
    }
}
