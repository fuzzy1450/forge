package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertNull;
import static org.testng.Assert.assertSame;
import static org.testng.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.testng.annotations.Test;

import forge.ai.AiAbilityDecision;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.SpecialCardAi;
import forge.ai.ability.SetStateAi;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import forge.util.SimScope;

/**
 * Willbender (dead-card batch 5, row 5): {1}{U} 1/2, morph {1}{U}, "When Willbender is turned face up, change the
 * target of target spell or ability with a single target." Its script keeps AI:RemoveDeck:All, and before the row no
 * readmit case named it: the walk never approved its face-down cast or its flip (isFlatMcOnlyPlay), the flip was
 * refused by SetStateAi's compareCards (a face-down 2/2 against a face-up 1/2), the trigger was dropped
 * (ChangeTargetsAi's mandatory line with no target) and nothing moved the target at resolution. The row readmits the
 * face-down cast (our Main 2 from our hand, spare mana only) and the flip (only into an opponent's single-target
 * removal of something of ours worth saving, the face-down Willbender itself included, with a legal redirect onto the
 * opponent's side), routes the flip's SetStateAi check to the same window, exempts the readmitted flip from Flat MC's
 * waits-for-combat veto, targets the stack top with the trigger and moves it through Deflecting Swat's chooser
 * (SwatFamily). Every board is the seat's own Default profile with the AI deadline off.
 */
public class WillbenderReadmitTest extends FlatMcTestBase {
    private static final String CARD = "Willbender";

    /** The seat under test as the sim runner seats a default word: Flat MC switched on for it, and its full seat. */
    private void fullSeat() {
        setUpGame();
        profile("Default");
        brain().setFlatMonteCarloOverride(true);
        brain().setFlatMcSeat(FlatMcSeat.parse("default"));
        noDeadline();
        put("Island", 10, ai, ZoneType.Library);
        put("Island", 10, opp, ZoneType.Library);
    }

    /** A face-down Willbender of ours on the battlefield, not summoning sick. */
    private Card faceDown(final String name) {
        final Card c = put(name, ai, ZoneType.Battlefield);
        c.turnFaceDown();
        c.setSickness(false);
        return c;
    }

    /** The turn-face-up special action of a face-down permanent of ours, its activator set. */
    private SpellAbility flipOf(final Card c) {
        for (final SpellAbility sa : c.getAllPossibleAbilities(ai, true)) {
            if (sa.isTurnFaceUp()) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        throw new AssertionError("no turn-face-up ability on " + c);
    }

    /** The face-down cast ({3}) of a morph card in our hand, its activator set. */
    private SpellAbility faceDownCastOf(final Card c) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isCastFaceDown()) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        throw new AssertionError(c + " has no face-down cast");
    }

    /** The printed (face-up) cast of a card in our hand, its activator set. */
    private SpellAbility faceUpCastOf(final Card c) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isSpell() && !sa.isCastFaceDown()) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        throw new AssertionError(c + " has no face-up cast");
    }

    /** The ability of the card's TurnFaceUp trigger, its activator ours. */
    private SpellAbility triggerOf(final Card c) {
        for (final Trigger t : c.getState(forge.card.CardStateName.Original).getTriggers()) {
            if (t.getMode() == TriggerType.TurnFaceUp) {
                final SpellAbility sa = t.ensureAbility();
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        throw new AssertionError("no TurnFaceUp trigger on " + c);
    }

    /** What the ability's own row answers now (RemoveDeckFilter.readmit), asked on a thread of its own. */
    private boolean rowReadmits(final SpellAbility sa) {
        return Scoped.under(new SimScope(1L), () -> SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
    }

    /** The row's refusal and the number of MyRandom draws it made, counted on the thread that asked. */
    private long drawsOfARefusal(final SpellAbility sa) {
        return Scoped.under(new SimScope(1L), () -> {
            final long before = MyRandom.callCount();
            assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, sa), "the row readmits " + sa);
            return MyRandom.callCount() - before;
        });
    }

    /** The walk of AiController (chooseSpellAbilitiesToPlayFromList) over {@code plays}, as the main-phase search
     *  calls it with discovery on (FlatMcReadmitTest.walk). */
    @SuppressWarnings("unchecked")
    private List<SpellAbility> walk(final List<SpellAbility> plays, final List<SpellAbility> extras) {
        return (List<SpellAbility>) Reflect.call(brain(), "chooseSpellAbilitiesToPlayFromList", new ArrayList<>(plays),
                true, 4, extras);
    }

    /** AiController.canPlayAndPayFor (private), the regular entry the playable list uses. */
    private AiPlayDecision canPlayAndPayFor(final SpellAbility sa) {
        return (AiPlayDecision) Reflect.call(brain(), "canPlayAndPayFor", sa);
    }

    /** {@code caster}'s {@code name} put on the stack, aimed at {@code target} when not null. */
    private SpellAbility cast(final Player caster, final String name, final Object target) {
        final Card card = put(name, caster, ZoneType.Hand);
        final SpellAbility sa = card.getFirstSpellAbility();
        sa.setActivatingPlayer(caster);
        final Card onStack = game.getAction().moveToStack(card, sa);
        sa.setHostCard(onStack);
        if (target instanceof Card c) {
            sa.getTargets().add(c);
        } else if (target instanceof Player p) {
            sa.getTargets().add(p);
        }
        game.getStack().add(sa);
        return sa;
    }

    /** The opponent's main phase, priority ours, the board's statics applied. */
    private void opponentsMainWithPriority() {
        at(PhaseType.MAIN1, opp);
        game.getPhaseHandler().setPriority(ai);
        game.getAction().checkStateEffects(true);
    }

    /** Plays the flip, puts its trigger on the stack and resolves the stack, state-based checks between. */
    private void flipAndResolve(final SpellAbility flip) {
        assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, flip, null), "the flip was not played");
        game.getAction().checkStateEffects(true);
        game.getTriggerHandler().runWaitingTriggers();
        game.getStack().addAllTriggeredAbilitiesToStack();
    }

    private void resolveAll() {
        for (int i = 0; i < 10 && !game.isGameOver() && !game.getStack().isEmpty(); i++) {
            game.getStack().resolveStack();
            game.getAction().checkStateEffects(true);
            game.getStack().addAllTriggeredAbilitiesToStack();
        }
    }

    /**
     * The face-down cast in our Main 2 from our hand, three Islands untapped and nothing else in hand: the row
     * readmits it and the walk approves it. Red before the row: no readmit case, so isFlatMcOnlyPlay holds and the
     * walk only offers it to the rollouts. The printed {1}{U} cast stays filtered.
     */
    @Test(timeOut = 300_000)
    public void aFaceDownCastInMainTwoIsApproved() {
        fullSeat();
        final Card w = put(CARD, ai, ZoneType.Hand);
        put("Island", 3, ai, ZoneType.Battlefield);
        at(PhaseType.MAIN2, ai);
        game.getAction().checkStateEffects(true);
        assertTrue(brain().flatMonteCarloActive(), "a full seat plays Flat MC");
        final SpellAbility down = faceDownCastOf(w);
        assertTrue(down.isCastFaceDown());
        assertTrue(rowReadmits(down), "the face-down cast in our Main 2 for spare mana is readmitted");
        assertFalse(rowReadmits(faceUpCastOf(w)), "the face-up 1/2 cast stays filtered");

        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(down), extras);
        assertTrue(approved.contains(down), "the walk approves the readmitted face-down cast; approved " + approved
                + ", discovered " + extras);
    }

    /**
     * The opponent's Lightning Bolt at our Centaur Courser on the stack, in their main phase with priority ours: a
     * face-down Willbender, two Islands, their Hill Giant. The row readmits the flip, canPlayAndPayFor approves it
     * (red before: CantPlayAi, compareCards' refusal), and once the flip and its trigger resolve the Bolt aims at the
     * Hill Giant: the Giant dies and the Courser lives.
     */
    @Test(timeOut = 300_000)
    public void theFlipRedirectsAnOpponentsKillSpell() {
        fullSeat();
        final Card w = faceDown(CARD);
        put("Island", 2, ai, ZoneType.Battlefield);
        final Card courser = put("Centaur Courser", ai, ZoneType.Battlefield);
        final Card giant = put("Hill Giant", opp, ZoneType.Battlefield);
        final SpellAbility bolt = cast(opp, "Lightning Bolt", courser);
        opponentsMainWithPriority();
        final SpellAbility flip = flipOf(w);
        assertEquals(canPlayAndPayFor(flip), AiPlayDecision.WillPlay, "the flip is approved");
        assertTrue(rowReadmits(flip), "the flip answers the Bolt at our Courser");

        flipAndResolve(flip);
        assertFalse(game.getCardState(w).isFaceDown(), "Willbender is face up");
        final SpellAbility trigger = game.getStack().peekAbility();
        assertNotNull(trigger);
        assertSame(trigger.getHostCard(), game.getCardState(w), "the trigger is on top: " + game.getStack());
        assertSame(trigger.getTargets().getFirstTargetedSpell(), bolt, "the trigger targets the Bolt");
        game.getStack().resolveStack();
        game.getAction().checkStateEffects(true);
        assertSame(game.getStack().peekAbility(), bolt);
        assertSame(bolt.getTargets().getFirstTargetedCard(), giant, "the Bolt now aims at the Hill Giant");
        resolveAll();
        assertTrue(game.getCardState(giant).isInZone(ZoneType.Graveyard), "the Hill Giant died:\n"
                + gameStateToString(game));
        assertTrue(game.getCardState(courser).isInZone(ZoneType.Battlefield), "the Courser lives");
    }

    /**
     * Section 10, item 2: the opponent's Bolt at the face-down Willbender itself (a 2/2 under the 160 floor, but the
     * card the flip saves). The flip is readmitted, and after the flip and the trigger resolve the Hill Giant is in
     * the graveyard and Willbender is on the battlefield face up, a 1/2.
     */
    @Test(timeOut = 300_000)
    public void theFlipSavesTheFaceDownWillbenderItself() {
        fullSeat();
        final Card w = faceDown(CARD);
        put("Island", 2, ai, ZoneType.Battlefield);
        final Card giant = put("Hill Giant", opp, ZoneType.Battlefield);
        cast(opp, "Lightning Bolt", w);
        opponentsMainWithPriority();
        final SpellAbility flip = flipOf(w);
        assertTrue(rowReadmits(flip), "the flip saves the morph itself");

        flipAndResolve(flip);
        resolveAll();
        assertTrue(game.getCardState(giant).isInZone(ZoneType.Graveyard), "the Hill Giant died:\n"
                + gameStateToString(game));
        final Card now = game.getCardState(w);
        assertTrue(now.isInZone(ZoneType.Battlefield), "Willbender lives");
        assertFalse(now.isFaceDown());
        assertEquals(now.getNetPower(), 1);
        assertEquals(now.getNetToughness(), 2);
    }

    /**
     * Follow-up 5B (review finding I1): the opponent's Bolt at our face-down Bane of the Living. Face down it is a 2/2
     * under the 160 floor, but its real card (a 4/3) is worth saving, as BaneOfTheLiving.ownValue values it: the flip
     * is readmitted and approved. Red before: the face-down view alone, no flip.
     */
    @Test(timeOut = 300_000)
    public void theFlipSavesOurFaceDownBane() {
        fullSeat();
        final Card w = faceDown(CARD);
        put("Island", 2, ai, ZoneType.Battlefield);
        final Card bane = faceDown("Bane of the Living");
        put("Hill Giant", opp, ZoneType.Battlefield);
        cast(opp, "Lightning Bolt", bane);
        opponentsMainWithPriority();
        assertTrue(forge.ai.ComputerUtilCard.evaluateCreature(bane) < SpecialCardAi.DeflectingSwat.MIN_CREATURE_VALUE,
                "the face-down 2/2 alone is under the floor");
        final SpellAbility flip = flipOf(w);
        assertTrue(rowReadmits(flip), "the flip saves our face-down Bane");
        assertEquals(canPlayAndPayFor(flip), AiPlayDecision.WillPlay, "the flip is approved");
    }

    /**
     * Follow-up 5B: the same board with our face-down Daru Mender (a 1/1 for {W} that regenerates a creature when turned
     * face up, its real card under the floor) in the Bane's place: no flip, before the change and after.
     */
    @Test(timeOut = 300_000)
    public void aFaceDownVanillaIsStillNotWorthAFlip() {
        fullSeat();
        final Card w = faceDown(CARD);
        put("Island", 2, ai, ZoneType.Battlefield);
        final Card mender = faceDown("Daru Mender");
        put("Hill Giant", opp, ZoneType.Battlefield);
        cast(opp, "Lightning Bolt", mender);
        opponentsMainWithPriority();
        final int real = forge.ai.ComputerUtilCard.evaluateCreature(Card.fromPaperCard(mender.getPaperCard(), ai));
        assertTrue(real < SpecialCardAi.DeflectingSwat.MIN_CREATURE_VALUE, "Daru Mender's real card is worth " + real);
        final SpellAbility flip = flipOf(w);
        assertFalse(rowReadmits(flip), "a flip for a face-down Daru Mender");
        assertFalse(canPlayAndPayFor(flip) == AiPlayDecision.WillPlay, "the flip for a face-down Daru Mender is approved");
    }

    /**
     * Follow-up 5B: worthSaving is reached only for something we control (isOurs), so an opponent's face-down creature
     * reaches it only once we control it: their face-down Bane of the Living under our control keeps the face-down view
     * (hidden information) and is not worth a flip.
     */
    @Test(timeOut = 300_000)
    public void anOpponentsFaceDownCreatureIsNotValuedByItsCard() {
        fullSeat();
        final Card w = faceDown(CARD);
        put("Island", 2, ai, ZoneType.Battlefield);
        final Card bane = put("Bane of the Living", opp, ZoneType.Battlefield);
        bane.turnFaceDown();
        bane.setSickness(false);
        bane.addTempController(ai, game.getNextTimestamp());
        put("Hill Giant", opp, ZoneType.Battlefield);
        cast(opp, "Lightning Bolt", bane);
        opponentsMainWithPriority();
        assertEquals(bane.getController(), ai, "we control their face-down Bane");
        assertEquals(bane.getOwner(), opp);
        assertFalse(rowReadmits(flipOf(w)), "a flip valued their face-down card by its real card");
    }

    /** No flip into an empty stack, nor into our own Bolt; neither refusal draws a random number. */
    @Test(timeOut = 120_000)
    public void noFlipIntoAnEmptyStackOrOurOwnSpell() {
        fullSeat();
        final Card w = faceDown(CARD);
        put("Island", 2, ai, ZoneType.Battlefield);
        final Card courser = put("Centaur Courser", ai, ZoneType.Battlefield);
        put("Hill Giant", opp, ZoneType.Battlefield);
        opponentsMainWithPriority();
        final SpellAbility flip = flipOf(w);
        assertEquals(drawsOfARefusal(flip), 0L, "the empty-stack refusal drew");

        cast(ai, "Lightning Bolt", courser);
        game.getAction().checkStateEffects(true);
        assertEquals(drawsOfARefusal(flip), 0L, "the own-spell refusal drew");
    }

    /**
     * theFlipRedirectsAnOpponentsKillSpell's board with the morph cost {1}{U} out of reach: two Mountains (no blue) and
     * one Island alone (the total). The row does not readmit the flip, canPlayAndPayFor does not approve it, and that
     * refusal draws nothing (canPayCost's isManaSourceReserved roll is never reached).
     */
    @Test(timeOut = 120_000)
    public void noFlipWithoutBlueForTheMorphCost() {
        for (final String[] lands : new String[][] {{"Mountain", "Mountain"}, {"Island"}}) {
            final String board = String.join(", ", lands);
            fullSeat();
            final Card w = faceDown(CARD);
            for (final String land : lands) {
                put(land, ai, ZoneType.Battlefield);
            }
            final Card courser = put("Centaur Courser", ai, ZoneType.Battlefield);
            put("Hill Giant", opp, ZoneType.Battlefield);
            cast(opp, "Lightning Bolt", courser);
            opponentsMainWithPriority();
            final SpellAbility flip = flipOf(w);
            assertFalse(rowReadmits(flip), board + ": the flip is readmitted with no {1}{U} to pay");
            final Object[] answer = Scoped.under(new SimScope(1L), () -> {
                final long before = MyRandom.callCount();
                final AiPlayDecision d = canPlayAndPayFor(flip);
                return new Object[] {d, MyRandom.callCount() - before};
            });
            assertFalse(answer[0] == AiPlayDecision.WillPlay, board + ": the unpayable flip is approved");
            assertEquals(answer[1], 0L, board + ": the refusal drew");
        }
    }

    /**
     * The waits-for-combat exemption names Willbender alone: in our own Main 1 a face-down, untapped, non-sick Kheru
     * Spellsnatcher whose flip its own row readmits (the opponent's Lightning Bolt at our Centaur Courser on top, six
     * Islands for {4}{U}{U}) is still vetoed as waiting for combat when getSpellAbilityToPlay filters its candidates.
     */
    @Test(timeOut = 300_000)
    public void aReadmittedKheruFlipStillWaitsForCombat() {
        fullSeat();
        final Card kheru = faceDown("Kheru Spellsnatcher");
        put("Island", 6, ai, ZoneType.Battlefield);
        final Card courser = put("Centaur Courser", ai, ZoneType.Battlefield);
        put("Hill Giant", opp, ZoneType.Battlefield);
        cast(opp, "Lightning Bolt", courser);
        at(PhaseType.MAIN1, ai);
        game.getPhaseHandler().setPriority(ai);
        game.getAction().checkStateEffects(true);
        assertTrue(brain().flatMonteCarloActive(), "a full seat plays Flat MC");
        final SpellAbility flip = flipOf(kheru);
        assertTrue(rowReadmits(flip), "Kheru's flip into the Bolt is readmitted");
        assertTrue(SpecialActions.waitsForCombat(ai, flip), "the board is the veto's: untapped, not sick, our Main 1");
        assertFalse(SpecialCardAi.Willbender.isOwnFlip(ai, flip), "Kheru's flip is not Willbender's");

        VetoLog.reset();
        VetoLog.setEnabled(true);
        try {
            Scoped.under(new SimScope(11L), () -> Reflect.call(brain(), "getSpellAbilityToPlay", (SpellAbility) null));
            assertTrue(VetoLog.summary().contains("waits-for-combat"),
                    "the readmitted Kheru flip was not held for combat:\n" + VetoLog.summary());
        } finally {
            VetoLog.setEnabled(false);
            VetoLog.reset();
        }
    }

    /** The Bolt at our 1/1 Soldier token, under the 160 floor and not the Willbender: no flip, and no draw. */
    @Test(timeOut = 120_000)
    public void noFlipAtAVanillaTarget() {
        fullSeat();
        final Card w = faceDown(CARD);
        put("Island", 2, ai, ZoneType.Battlefield);
        final Card token = addToken("w_1_1_soldier", ai);
        put("Hill Giant", opp, ZoneType.Battlefield);
        cast(opp, "Lightning Bolt", token);
        opponentsMainWithPriority();
        assertEquals(drawsOfARefusal(flipOf(w)), 0L, "the vanilla-target refusal drew");
    }

    /**
     * Section 10, item 4: Willbender already face up (a 1/2) with the opponent's Bolt at it on the stack. The trigger's
     * ask (SwatFamily.consider, ChangeTargetsAi's route) answers WillPlay with the Bolt as its target: no 160 floor and
     * no threat prediction on the post-flip board. Red before the row: no case, so consider answered null.
     */
    @Test(timeOut = 120_000)
    public void theTriggerTargetsTheTopAfterTheFlip() {
        fullSeat();
        final Card w = put(CARD, ai, ZoneType.Battlefield);
        put("Hill Giant", opp, ZoneType.Battlefield);
        final SpellAbility bolt = cast(opp, "Lightning Bolt", w);
        opponentsMainWithPriority();
        final SpellAbility trigger = triggerOf(w);
        final AiAbilityDecision d = SpecialCardAi.SwatFamily.consider(ai, trigger);
        assertNotNull(d, "the trigger has no case");
        assertEquals(d.decision(), AiPlayDecision.WillPlay);
        assertSame(trigger.getTargets().getFirstTargetedSpell(), bolt, "the trigger targets the Bolt");
        assertTrue(SpecialCardAi.SwatFamily.retargets(w), "the resolution moves the Bolt through Swat's chooser");
    }

    /** A forced flip with an empty stack: the mandatory trigger finds no target and is dropped, as before. */
    @Test(timeOut = 120_000)
    public void anEmptyStackFlipsTriggerIsDropped() {
        fullSeat();
        final Card w = put(CARD, ai, ZoneType.Battlefield);
        opponentsMainWithPriority();
        final SpellAbility trigger = triggerOf(w);
        assertFalse(brain().doTrigger(trigger, true), "the trigger was played with nothing to target");
        assertTrue(trigger.getTargets().isEmpty(), "the trigger has a target: " + trigger.getTargets());
    }

    /**
     * Section 10, item 3: our Main 2, Willbender and Counterspell in hand. With three Islands the {3} face-down cast
     * would leave Counterspell unpaid for the opponent's turn: refused, drawing nothing. With five Islands both fit:
     * readmitted.
     */
    @Test(timeOut = 120_000)
    public void mainTwoFaceDownCastWaitsForAPayableInstant() {
        fullSeat();
        final Card w = put(CARD, ai, ZoneType.Hand);
        put("Counterspell", ai, ZoneType.Hand);
        put("Island", 3, ai, ZoneType.Battlefield);
        at(PhaseType.MAIN2, ai);
        game.getAction().checkStateEffects(true);
        final SpellAbility down = faceDownCastOf(w);
        assertEquals(drawsOfARefusal(down), 0L, "the instant guard drew");

        put("Island", 2, ai, ZoneType.Battlefield);
        game.getAction().checkStateEffects(true);
        assertTrue(rowReadmits(down), "five Islands pay the 2/2 and the Counterspell");
    }

    /**
     * The opponent's turn answer, decided by the heuristics (Flat MC off on the seat): on the board of
     * theFlipRedirectsAnOpponentsKillSpell, getSpellAbilityToPlay (as AiController's priority loop calls it) returns
     * the flip, and after the flip and its trigger resolve the Bolt kills the Hill Giant.
     */
    @Test(timeOut = 300_000)
    public void theOpponentsTurnAnswerIsTheFlip() {
        fullSeat();
        brain().setFlatMonteCarloOverride(false);
        final Card w = faceDown(CARD);
        put("Island", 2, ai, ZoneType.Battlefield);
        final Card courser = put("Centaur Courser", ai, ZoneType.Battlefield);
        final Card giant = put("Hill Giant", opp, ZoneType.Battlefield);
        cast(opp, "Lightning Bolt", courser);
        opponentsMainWithPriority();
        assertFalse(brain().flatMonteCarloActive());

        final SpellAbility chosen = Scoped.under(new SimScope(11L),
                () -> (SpellAbility) Reflect.call(brain(), "getSpellAbilityToPlay", (SpellAbility) null));
        assertNotNull(chosen, "the AI passed with the Bolt at its Courser");
        assertTrue(chosen.isTurnFaceUp(), "the AI's answer is not the flip: " + chosen);
        assertSame(chosen.getHostCard(), w);

        flipAndResolve(chosen);
        resolveAll();
        assertTrue(game.getCardState(giant).isInZone(ZoneType.Graveyard), "the Hill Giant died:\n"
                + gameStateToString(game));
        assertTrue(game.getCardState(courser).isInZone(ZoneType.Battlefield), "the Courser lives");
    }

    /**
     * Section 10, item 6: our own Main 1, an untapped non-sick face-down Willbender (it could still attack), two
     * Islands, the opponent's Bolt at our Courser on the stack, Flat MC on. The candidate filter no longer drops the
     * readmitted flip as waiting for combat, and the walk approves it. Red before: the waits-for-combat veto, and a
     * walk that only discovers the flip.
     */
    @Test(timeOut = 300_000)
    public void ourMainOneFlipIsNotHeldForCombat() {
        fullSeat();
        final Card w = faceDown(CARD);
        put("Island", 2, ai, ZoneType.Battlefield);
        final Card courser = put("Centaur Courser", ai, ZoneType.Battlefield);
        put("Hill Giant", opp, ZoneType.Battlefield);
        cast(opp, "Lightning Bolt", courser);
        at(PhaseType.MAIN1, ai);
        game.getPhaseHandler().setPriority(ai);
        game.getAction().checkStateEffects(true);
        assertTrue(brain().flatMonteCarloActive(), "a full seat plays Flat MC");
        final SpellAbility flip = flipOf(w);
        assertTrue(SpecialActions.waitsForCombat(ai, flip), "the board is the veto's: untapped, not sick, our Main 1");

        VetoLog.reset();
        VetoLog.setEnabled(true);
        try {
            Scoped.under(new SimScope(11L), () -> Reflect.call(brain(), "getSpellAbilityToPlay", (SpellAbility) null));
            assertFalse(VetoLog.summary().contains("waits-for-combat"),
                    "the readmitted flip was held for combat:\n" + VetoLog.summary());
        } finally {
            VetoLog.setEnabled(false);
            VetoLog.reset();
        }

        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(flip), extras);
        assertTrue(approved.contains(flip), "the walk approves the readmitted flip; approved " + approved
                + ", discovered " + extras);
    }

    /**
     * The morph neighbours keep their own rows' answers on their own boards: Kheru Spellsnatcher's face-down cast in our
     * Main 2 is readmitted and its flip into an empty stack is not; Shaper Parasite's flip on the opponent's turn is
     * readmitted while +2/-2 kills their Grizzly Bears, and on our own Main 1 it is not. Kheru's flip in our Main 1 is
     * still vetoed as waiting for combat (the exemption names Willbender alone). Green before the row and after.
     */
    @Test(timeOut = 120_000)
    public void kheruAndOtherMorphsUnchanged() {
        fullSeat();
        final Card kheruInHand = put("Kheru Spellsnatcher", ai, ZoneType.Hand);
        put("Island", 6, ai, ZoneType.Battlefield);
        at(PhaseType.MAIN2, ai);
        game.getAction().checkStateEffects(true);
        assertTrue(rowReadmits(faceDownCastOf(kheruInHand)), "Kheru's face-down cast in our Main 2");

        final Card kheru = faceDown("Kheru Spellsnatcher");
        final Card parasite = faceDown("Shaper Parasite");
        put("Grizzly Bears", opp, ZoneType.Battlefield);
        opponentsMainWithPriority();
        assertFalse(rowReadmits(flipOf(kheru)), "Kheru's flip with nothing to counter");
        assertTrue(rowReadmits(flipOf(parasite)), "Shaper Parasite's flip into a kill on their turn");

        at(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        assertFalse(rowReadmits(flipOf(parasite)), "Shaper Parasite waits for our Main 2");
        final SpellAbility kheruUp = flipOf(kheru);
        assertTrue(SpecialActions.waitsForCombat(ai, kheruUp), "Kheru's flip still waits for combat");
    }

    /** Bolt Bend's SwatFamily answers on its own boards, green before the row and after. */
    @Test(timeOut = 120_000)
    public void boltBendSwatFamilyUnchanged() {
        fullSeat();
        final Card bend = put("Bolt Bend", ai, ZoneType.Hand);
        put("Mountain", 4, ai, ZoneType.Battlefield);
        final Card courser = put("Centaur Courser", ai, ZoneType.Battlefield);
        put("Hill Giant", opp, ZoneType.Battlefield);
        opponentsMainWithPriority();
        final SpellAbility cast = bend.getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        final AiAbilityDecision empty = SpecialCardAi.SwatFamily.consider(ai, cast);
        assertNotNull(empty);
        assertEquals(empty.decision(), AiPlayDecision.TargetingFailed, "nothing on the stack to bend");

        final SpellAbility bolt = cast(opp, "Lightning Bolt", courser);
        game.getAction().checkStateEffects(true);
        final AiAbilityDecision answer = SpecialCardAi.SwatFamily.consider(ai, cast);
        assertNotNull(answer);
        assertEquals(answer.decision(), AiPlayDecision.WillPlay, "Bolt Bend answers the Bolt at our Courser");
        assertSame(cast.getTargets().getFirstTargetedSpell(), bolt);
        assertTrue(SpecialCardAi.SwatFamily.retargets(bend));
        assertFalse(SpecialCardAi.SwatFamily.retargets(courser), "a card no case names");
    }

    /**
     * A manifested Grizzly Bears' flip keeps SetStateAi's stock answer: compareCards prefers the face-up 2/2 to the
     * face-down 2/2, so checkPhaseRestrictions answers true, as at HEAD.
     */
    @Test(timeOut = 120_000)
    public void aManifestedBearsFlipKeepsTheStockAnswer() {
        fullSeat();
        final Card bears = put("Grizzly Bears", ai, ZoneType.Battlefield);
        bears.turnFaceDown(true);
        bears.setManifested(bears.getFirstSpellAbility());
        bears.setSickness(false);
        put("Forest", 2, ai, ZoneType.Battlefield);
        opponentsMainWithPriority();
        // the ability Card.getAllPossibleAbilities lists for a manifested creature card
        final SpellAbility up = bears.getState(forge.card.CardStateName.Original).getManifestUp();
        assertNotNull(up, "no manifest-up ability on the Bears");
        assertTrue(up.isManifestUp() && up.isTurnFaceUp());
        up.setActivatingPlayer(ai);
        assertNull(SpecialCardAi.SwatFamily.consider(ai, up), "not a family member");
        final Object stock = Reflect.call(new SetStateAi(), "checkPhaseRestrictions", ai, up, game.getPhaseHandler());
        assertEquals(stock, Boolean.TRUE, "compareCards' answer for the Bears");
    }
}
