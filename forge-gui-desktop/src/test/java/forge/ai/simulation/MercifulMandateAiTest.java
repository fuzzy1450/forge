package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.testng.annotations.Test;

import forge.ai.AiAbilityDecision;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.SpecialCardAi;
import forge.ai.ability.EndTurnAi;
import forge.ai.ability.UntapAllAi;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.combat.Combat;
import forge.game.phase.PhaseType;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import forge.util.SimScope;

/**
 * Merciful Mandate (dead-card batch 5, row 14). "Untap all creatures you control. If it's a combat phase, you may end
 * the combat phase." {1}{W} instant, AI:RemoveDeck:All. No RemoveDeckFilter row readmitted it, so under Flat MC the
 * walk kept the heuristics off it (isFlatMcOnlyPlay) and discovery never offered it (playKind OTHER); with Flat MC off
 * the candidate filter dropped it; and behind both, UntapAllAi's stock sub path wants a tapped creature of ours and
 * EndTurnAi.chkDrawback answers CantPlayAi for every host but Mandate of Peace. SpecialCardAi.MercifulMandate casts it
 * as a fog: in an opponent's declare-blockers step, the stack empty, something attacking us, no extra combat queued,
 * no fog in place, {1}{W} from honest mana, and the attack worth stopping (lethal, 5 or more, more than a quarter of
 * our life, or any damage below a third of the starting life; not when our blocks already win a trade outside serious
 * danger). Its optional EndCombatPhase sub is confirmed at resolution only while that still holds. Every board is the
 * seat's own Default profile with the AI deadline off, as FlatMcReadmitTest seats it. The members the fix adds are
 * reached by name (mandate(...)), so the class compiles and runs red on the code before the fix.
 */
public class MercifulMandateAiTest extends FlatMcTestBase {
    private static final String CARD = "Merciful Mandate";

    /** The seat under test as the sim runner seats a default word: Flat MC switched on for it, and its full seat
     *  (FlatMcReadmitTest.fullSeat). */
    private void fullSeat() {
        setUpGame();
        profile("Default");
        brain().setFlatMonteCarloOverride(true);
        brain().setFlatMcSeat(FlatMcSeat.parse("default"));
        noDeadline();
        put("Island", 10, ai, ZoneType.Library);
        put("Island", 10, opp, ZoneType.Library);
    }

    /** The spell that casts {@code c}, its activator its controller (FlatMcReadmitTest.castOf). */
    private static SpellAbility castOf(final Card c) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isSpell()) {
                sa.setActivatingPlayer(c.getController());
                return sa;
            }
        }
        throw new AssertionError(c + " has no spell");
    }

    /** What the ability's own row answers now, asked on a thread of its own (FlatMcReadmitTest.rowReadmits). */
    private boolean rowReadmits(final SpellAbility sa) {
        return Scoped.under(new SimScope(1L), () -> SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
    }

    /** The walk of AiController (chooseSpellAbilitiesToPlayFromList) over {@code plays} (FlatMcReadmitTest.walk). */
    @SuppressWarnings("unchecked")
    private List<SpellAbility> walk(final List<SpellAbility> plays, final List<SpellAbility> extras) {
        return (List<SpellAbility>) Reflect.call(brain(), "chooseSpellAbilitiesToPlayFromList", new ArrayList<>(plays),
                true, 4, extras);
    }

    /** A static method of SpecialCardAi.MercifulMandate, by name: before the fix the class is missing and the case
     *  fails here, saying so. */
    private static Object mandate(final String method, final Object... args) {
        final Class<?> c;
        try {
            c = Class.forName("forge.ai.SpecialCardAi$MercifulMandate");
        } catch (final ClassNotFoundException e) {
            throw new AssertionError("SpecialCardAi.MercifulMandate is missing", e);
        }
        return Reflect.callStatic(c, method, args);
    }

    private AiPlayDecision consider(final SpellAbility cast) {
        return ((AiAbilityDecision) mandate("consider", ai, cast)).decision();
    }

    /** The cast's EndCombatPhase sub, its activator ours. */
    private AbilitySub subOf(final SpellAbility cast) {
        final AbilitySub sub = cast.getSubAbility();
        assertNotNull(sub, "the spell has no sub");
        assertEquals(sub.getApi(), ApiType.EndCombatPhase);
        sub.setActivatingPlayer(ai);
        return sub;
    }

    /**
     * Our life at {@code life}, two Plains and Merciful Mandate in hand, and the opponent attacking us with
     * {@code giants} Hill Giants (3/3), no blockers, in the opponent's declare-blockers step. Returns the cast.
     */
    private SpellAbility attackedBy(final int life, final int giants) {
        return attackedBy(life, "Hill Giant", giants);
    }

    private SpellAbility attackedBy(final int life, final String attacker, final int count) {
        return attackedBy(life, attacker, count, 2);
    }

    /** The same board on {@code plains} Plains, our only mana. */
    private SpellAbility attackedBy(final int life, final String attacker, final int count, final int plains) {
        fullSeat();
        ai.setLife(life, null);
        put("Plains", plains, ai, ZoneType.Battlefield);
        final SpellAbility cast = castOf(put(CARD, ai, ZoneType.Hand));
        final List<Card> attackers = put(attacker, count, opp, ZoneType.Battlefield);
        at(PhaseType.COMBAT_DECLARE_BLOCKERS, opp);
        for (final Card a : attackers) {
            game.getCombat().addAttacker(a, ai);
        }
        game.getAction().checkStateEffects(true);
        return cast;
    }

    /**
     * Design 10.6 item 3's board: our life at {@code life}, two Plains and Merciful Mandate in hand; the opponent
     * attacks us with a Craw Wurm (6/4) unblocked and two Grizzly Bears, each blocked by a Hill Giant of ours.
     */
    private SpellAbility blocksWinBoard(final int life) {
        fullSeat();
        ai.setLife(life, null);
        put("Plains", 2, ai, ZoneType.Battlefield);
        final SpellAbility cast = castOf(put(CARD, ai, ZoneType.Hand));
        final Card wurm = put("Craw Wurm", opp, ZoneType.Battlefield);
        final List<Card> bears = put("Grizzly Bears", 2, opp, ZoneType.Battlefield);
        final List<Card> giants = put("Hill Giant", 2, ai, ZoneType.Battlefield);
        at(PhaseType.COMBAT_DECLARE_BLOCKERS, opp);
        final Combat combat = game.getCombat();
        combat.addAttacker(wurm, ai);
        for (int i = 0; i < 2; i++) {
            combat.addAttacker(bears.get(i), ai);
            combat.addBlocker(bears.get(i), giants.get(i));
        }
        game.getAction().checkStateEffects(true);
        return cast;
    }

    /**
     * Red before the fix, green after. Nine damage incoming at 20 life: the row readmits the cast, the walk is no
     * longer kept off it, it approves it, and canPlaySa says WillPlay. Before: not readmitted (no row), and canPlaySa
     * CantPlayAi (UntapAllAi's stock sub path with no tapped creature of ours).
     */
    @Test(timeOut = 120_000)
    public void readmitsAndApprovesTheFogWhenTheAttackIsSerious() {
        final SpellAbility cast = attackedBy(20, 3);
        assertTrue(rowReadmits(cast), "the window is open: the opponent's declare blockers, 9 incoming, {1}{W} open");
        assertFalse(brain().isFlatMcOnlyPlay(cast), "its own row readmits it now");
        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(cast), extras);
        assertTrue(approved.contains(cast), "the walk approves the fog; approved " + approved + ", discovered "
                + extras);
        assertEquals(brain().canPlaySa(cast), AiPlayDecision.WillPlay);
    }

    /**
     * The cast resolves as designed: combat ends, no damage is dealt, the spell is exiled with the stack, and the
     * Optional sub's confirmation (EndTurnAi.confirmAction) answers yes in the window. That half is green before the fix
     * too (SpellAbilityAi.confirmAction's default answers true). The red half: on our own turn, our attackers on the
     * opponent, confirmAction answers no (before the fix: the default's true).
     */
    @Test(timeOut = 120_000)
    public void resolvingEndsCombatAndNoDamageIsDealt() {
        final SpellAbility cast = attackedBy(20, 3);
        assertTrue(new EndTurnAi().confirmAction(ai, subOf(cast), null, "", null),
                "in the window the sub ends the combat");
        assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, cast, null), "the cast is played");
        game.getStack().resolveStack();
        assertTrue(game.getCombat() == null || game.getPhaseHandler().is(PhaseType.MAIN2),
                "combat ended:\n" + gameStateToString(game));
        assertEquals(ai.getLife(), 20, "no combat damage was dealt");
        assertEquals(countCardsWithName(game, CARD, ZoneType.Exile), 1, "the spell was exiled with the stack:\n"
                + gameStateToString(game));

        // our own turn, our attackers on the opponent: the sub declines (red before the fix)
        final SpellAbility ours = castOf(put(CARD, ai, ZoneType.Hand));
        final List<Card> giants = put("Hill Giant", 3, ai, ZoneType.Battlefield);
        at(PhaseType.COMBAT_DECLARE_BLOCKERS, ai);
        assertNotNull(game.getCombat());
        for (final Card g : giants) {
            game.getCombat().addAttacker(g, opp);
        }
        assertFalse(new EndTurnAi().confirmAction(ai, subOf(ours), null, "", null),
                "on our own turn the sub must not end our own attack");
    }

    /** A single 1/1 at 20 life: the window is open, but the attack is not worth the card. */
    @Test(timeOut = 120_000)
    public void holdsAgainstAOnePowerPoke() {
        final SpellAbility cast = attackedBy(20, "Raging Goblin", 1);
        assertTrue(rowReadmits(cast), "the window is open");
        assertEquals(brain().canPlaySa(cast), AiPlayDecision.CantPlayAi, "one damage is not worth a fog");
        final List<SpellAbility> extras = new ArrayList<>();
        assertTrue(walk(List.of(cast), extras).isEmpty(), "the walk approves nothing");
    }

    /**
     * G2's total, on its boundary: the serious attack of readmitsAndApprovesTheFogWhenTheAttackIsSerious (nine
     * damage at 20 life) with one Plains, our only mana. {W} pays the white shard but not the {1}{W} total, so the row
     * does not readmit the cast and the judgment answers CantAfford.
     */
    @Test(timeOut = 120_000)
    public void refusesWithOnlyOnePlainsInTheWindow() {
        final SpellAbility cast = attackedBy(20, "Hill Giant", 3, 1);
        assertFalse(rowReadmits(cast), "one Plains does not pay {1}{W}");
        assertEquals(consider(cast), AiPlayDecision.CantAfford);
    }

    /** A guard, green before the fix and after: outside the window the row does not readmit it. */
    @Test(timeOut = 120_000)
    public void holdsOnItsOwnTurnAndWithASpellOnTheStack() {
        // our own turn, our attack
        fullSeat();
        put("Plains", 2, ai, ZoneType.Battlefield);
        final SpellAbility cast = castOf(put(CARD, ai, ZoneType.Hand));
        final List<Card> giants = put("Hill Giant", 3, ai, ZoneType.Battlefield);
        at(PhaseType.COMBAT_DECLARE_BLOCKERS, ai);
        for (final Card g : giants) {
            game.getCombat().addAttacker(g, opp);
        }
        game.getAction().checkStateEffects(true);
        assertFalse(rowReadmits(cast), "our own turn is outside the window");
        assertTrue(brain().isFlatMcOnlyPlay(cast));

        // the opponent's serious attack with an instant of theirs on the stack
        final SpellAbility attacked = attackedBy(20, 3);
        final Card opt = createCard("Opt", opp);
        opt.setGameTimestamp(game.getNextTimestamp());
        game.getStackZone().add(opt);
        final SpellAbility optSa = opt.getFirstSpellAbility();
        optSa.setActivatingPlayer(opp);
        game.getStack().add(optSa);
        assertFalse(game.getStack().isEmpty());
        assertFalse(rowReadmits(attacked), "a spell on the stack would be exiled with ours: outside the window");
        assertTrue(brain().isFlatMcOnlyPlay(attacked));
    }

    /** RNG parity: the row's answer draws nothing, outside the window and in it. */
    @Test(timeOut = 120_000)
    public void drawsNothingOutsideTheWindow() {
        fullSeat();
        put("Plains", 2, ai, ZoneType.Battlefield);
        final SpellAbility cast = castOf(put(CARD, ai, ZoneType.Hand));
        at(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        final long before = MyRandom.callCount();
        assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, cast), "our own main phase is outside the window");
        assertEquals(MyRandom.callCount(), before, "the row drew outside its window");

        final SpellAbility inWindow = attackedBy(20, 3);
        final long inside = MyRandom.callCount();
        assertTrue(SpecialCardAi.RemoveDeckFilter.readmit(ai, inWindow));
        assertEquals(consider(inWindow), AiPlayDecision.WillPlay);
        assertEquals(MyRandom.callCount(), inside, "the row or its judgment drew in its window");
    }

    /**
     * Red before the fix (no row: nothing is played), green after. Lethal: three Hill Giants unblocked at 8 life. The
     * real priority choice casts the fog, with Flat MC on (the RESPOND mode's rollouts) and with Flat MC off (the
     * heuristics).
     */
    @Test(timeOut = 300_000)
    public void castsAtTheRealPriorityAgainstALethalAttack() {
        attackedBy(8, 3);
        assertTrue(brain().flatMonteCarloActive(), "a full seat plays Flat MC");
        final List<SpellAbility> withMc = Scoped.under(new SimScope(21L), () -> brain().chooseSpellAbilityToPlay());
        assertCastsTheMandate(withMc, "Flat MC on");

        attackedBy(8, 3);
        brain().setFlatMonteCarloOverride(false);
        assertFalse(brain().flatMonteCarloActive());
        final List<SpellAbility> heuristic = Scoped.under(new SimScope(22L), () -> brain().chooseSpellAbilityToPlay());
        assertCastsTheMandate(heuristic, "Flat MC off");
    }

    private void assertCastsTheMandate(final List<SpellAbility> chosen, final String how) {
        assertNotNull(chosen, how + ": the seat passed against a lethal attack:\n" + gameStateToString(game));
        assertFalse(chosen.isEmpty(), how + ": the seat passed against a lethal attack");
        assertNotNull(chosen.get(0).getHostCard());
        assertEquals(chosen.get(0).getHostCard().getName(), CARD, how + ": the seat chose " + chosen);
    }

    /**
     * An extra combat queued after this one: the cast is held and the sub declines (endCombatPhaseByEffect would
     * advance into a combat with no Combat object, PhaseHandler:306). Red before the fix for its confirm half (the
     * default's true); nothing throws.
     */
    @Test(timeOut = 120_000)
    public void extraCombatQueuedHoldsAndDeclines() {
        final SpellAbility cast = attackedBy(20, 3);
        game.getPhaseHandler().addExtraPhase(PhaseType.COMBAT_END, PhaseType.PHASE_GROUPS.get(2), PhaseType.MAIN2);
        assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, cast), "hold the card for the last combat");
        final AbilitySub sub = subOf(cast);
        assertEquals(new EndTurnAi().chkDrawback(ai, sub).decision(), AiPlayDecision.CantPlayAi);
        assertFalse(new EndTurnAi().confirmAction(ai, sub, null, "", null), "the optional sub declines");
        assertEquals(consider(cast), AiPlayDecision.AnotherTime);
    }

    /**
     * A guard pin (green before the fix and after: the card is not cast before it either). At 40 life the opponent
     * attacks with a Craw Wurm unblocked and two Grizzly Bears our Hill Giants block and kill: six damage, a quarter of
     * our life or less, not serious, and the fog would throw the two kills away. With the fix and no blocks guard the
     * 5-damage rung would say WillPlay here.
     */
    @Test(timeOut = 120_000)
    public void holdsWhenTheBlocksAlreadyWin() {
        final SpellAbility cast = blocksWinBoard(40);
        assertEquals(brain().canPlaySa(cast), AiPlayDecision.CantPlayAi, "the blocks already win two trades");
        final List<SpellAbility> extras = new ArrayList<>();
        assertTrue(walk(List.of(cast), extras).isEmpty(), "the walk approves nothing");
        assertEquals(consider(cast), AiPlayDecision.CantPlayAi);
    }

    /** Red before the fix, green after: the same board at 6 life is lethal, and serious danger answers first. */
    @Test(timeOut = 120_000)
    public void castsWhenTheSameBoardIsLethal() {
        final SpellAbility cast = blocksWinBoard(6);
        assertEquals(brain().canPlaySa(cast), AiPlayDecision.WillPlay, "six unblocked at 6 life is lethal");
        assertEquals(consider(cast), AiPlayDecision.WillPlay);
    }

    /** A neighbour, green before and after: Mandate of Peace's EndTurnAi branch answers as it did. */
    @Test(timeOut = 120_000)
    public void mandateOfPeaceKeepsItsBranch() {
        attackedBy(20, 3);
        final SpellAbility mop = castOf(put("Mandate of Peace", ai, ZoneType.Hand));
        final AbilitySub mopSub = mop.getSubAbility();
        assertNotNull(mopSub);
        assertEquals(mopSub.getApi(), ApiType.EndCombatPhase);
        mopSub.setActivatingPlayer(ai);
        assertEquals(new EndTurnAi().chkDrawback(ai, mopSub).decision(), AiPlayDecision.WillPlay);
    }

    /**
     * A neighbour, green before and after: an unhinted UntapAll instant with a SubAbility (Benefactor's Draught) keeps
     * UntapAllAi's stock answer (its own checkApiLogic): WillPlay with a tapped creature of ours, CantPlayAi with none.
     */
    @Test(timeOut = 120_000)
    public void anotherUntapAllCardKeepsTheStockAnswer() {
        fullSeat();
        put("Forest", 2, ai, ZoneType.Battlefield);
        final Card bears = put("Grizzly Bears", ai, ZoneType.Battlefield);
        final SpellAbility draught = castOf(put("Benefactor's Draught", ai, ZoneType.Hand));
        at(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        bears.setTapped(true);
        assertEquals(untapAllApiLogic(draught), AiPlayDecision.WillPlay, "a tapped creature of ours");
        bears.setTapped(false);
        assertEquals(untapAllApiLogic(draught), AiPlayDecision.CantPlayAi, "no tapped creature of ours");
    }

    /**
     * UntapAllAi's own answer. Upstream's c57f3aab6bf moved it from a canPlay override to checkApiLogic; Reflect walks
     * up the class tree, so asking for "canPlay" would now reach SpellAbilityAi.canPlay's whole pipeline instead.
     */
    private AiPlayDecision untapAllApiLogic(final SpellAbility sa) {
        return ((AiAbilityDecision) Reflect.call(new UntapAllAi(), "checkApiLogic", ai, sa)).decision();
    }
}
