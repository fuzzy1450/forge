package forge.ai;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.simulation.ActivationGuard;
import forge.ai.simulation.ComboGuard;
import forge.game.Game;
import forge.game.GameEntity;
import forge.game.card.Card;
import forge.game.card.CounterType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;

/**
 * The Flat MC guard and a play with optional targets (a minimum of 0: "up to two target", "for each opponent, up to
 * one target", "any number of target") that the heuristics have aimed at every candidate there is.
 *
 * <p>ActivationGuard.judge asked such a node TargetRestrictions.hasCandidates, which answers "is there one more to
 * choose" and skips every card and player the node already targets. A play aimed at its last legal candidate
 * therefore read "no-valid-targets", AiController.refineWithFlatMonteCarlo dropped it before the picker, and the turn
 * passed: on every Flat MC seat, for every approved instant, sorcery and activated ability of that shape (found on
 * Mass Mutiny, dead-card batch 5 row 42, 2026-11-26; in the live engine's games Mass Mutiny, Call the Coppercoats,
 * Afterlife from the Loam and Tempted by the Oriq were cast 0 times in 691 holds, Dismantling Wave 58 times in 609).
 * A node with a minimum of 1 never had it: getNumCandidates counts a chosen target as a candidate of itself.
 *
 * <p>Every board is a two-player game on the AI's own first main phase, the Default profile, Flat MC on. The methods
 * of the first two groups are red before the fix; the third group is green before and after.
 */
public class AimedOptionalTargetsGuardTest extends AITest {

    // ------------------------------------------------------------------ the guard, on plays the heuristics aimed

    /** "For each opponent, destroy up to one target artifact or enchantment that player controls": one Sol Ring. */
    @Test
    public void anUpToOnePerOpponentSpellAimedAtTheOnlyArtifactIsNotIdle() throws ReflectiveOperationException {
        final Player ai = board(g -> waveBoard(g, 1));
        final SpellAbility wave = approvedAndAimed(ai, "Dismantling Wave", "Sol Ring");
        notRefused("the idle read", ActivationGuard.spellProblem(ai, wave));
        notRefused("the combo guard", ComboGuard.problem(ai, wave, onlyTarget(wave), null));
    }

    /** With two artifacts opposite, the second is no candidate once the first is chosen (one for each player). */
    @Test
    public void anUpToOnePerOpponentSpellIsNotIdleBesideASecondArtifact() throws ReflectiveOperationException {
        final Player ai = board(g -> waveBoard(g, 2));
        final SpellAbility wave = spell(ai, "Dismantling Wave");
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, wave));
        AssertJUnit.assertEquals("one target", 1, wave.getTargets().size());
        notRefused("the guard's answer", ComboGuard.problem(ai, wave, onlyTarget(wave), null));
    }

    /** "Destroy up to two target artifacts and/or enchantments": one artifact in play, the opponent's. */
    @Test
    public void anUpToTwoSpellAimedAtTheOnlyArtifactIsNotIdle() throws ReflectiveOperationException {
        final Player ai = board(g -> {
            lands(g, "Forest", 4);
            addCardToZone("Force of Vigor", me(g), ZoneType.Hand);
            addCard("Sol Ring", them(g));
        });
        final SpellAbility vigor = approvedAndAimed(ai, "Force of Vigor", "Sol Ring");
        notRefused("the guard's answer", ComboGuard.problem(ai, vigor, onlyTarget(vigor), null));
    }

    /** "Gain control of any number of target creatures": one creature in play, the opponent's. */
    @Test
    public void anAnyNumberSpellAimedAtEveryCreatureIsNotIdle() throws ReflectiveOperationException {
        final Player ai = board(g -> harnessBoard(g, true, false));
        final SpellAbility harness = approvedAndAimed(ai, "Harness by Force", "Serra Angel");
        notRefused("the guard's answer", ComboGuard.problem(ai, harness, onlyTarget(harness), null));
    }

    /**
     * A player is a target like a card: "choose any number of target opponents", aimed at the only opponent (Call the
     * Coppercoats, never cast in the live engine's games; no other case of this class aims at a player).
     */
    @Test
    public void anAnyNumberOfOpponentsSpellAimedAtTheOnlyOpponentIsNotIdle() {
        final Player ai = board(g -> {
            lands(g, "Plains", 3);
            addCardToZone("Call the Coppercoats", me(g), ZoneType.Hand);
            for (int i = 0; i < 3; i++) {
                addCard("Grizzly Bears", them(g));
            }
        });
        final Player opponent = them(ai.getGame());
        final SpellAbility call = spell(ai, "Call the Coppercoats");
        call.resetTargets();
        AssertJUnit.assertTrue("the opponent is a legal target", call.canTarget(opponent));
        call.getTargets().add(opponent);
        notRefused("the idle read", ActivationGuard.spellProblem(ai, call));
        notRefused("the combo guard", ComboGuard.problem(ai, call, opponent, null));
    }

    /** "Return up to two target creature cards from your graveyard to your hand": exactly two there. */
    @Test
    public void anUpToTwoRecursionSpellAimedAtBothCardsIsNotIdle() throws ReflectiveOperationException {
        final Player ai = board(g -> returnBoard(g, 2));
        final SpellAbility back = spell(ai, "Dutiful Return");
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, back));
        AssertJUnit.assertEquals("both creature cards", 2, back.getTargets().size());
        notRefused("the guard's answer", ComboGuard.problem(ai, back, null, null));
    }

    /**
     * A play the heuristics turned down for a reason of their own (one creature card is not worth the spell) can keep
     * the aim they tried: the guard's answer no longer depends on whether the handler cleared it. Discovery asks the
     * guard about exactly these plays.
     */
    @Test
    public void aDeclinedPlayThatKeptItsAimIsNotIdle() throws ReflectiveOperationException {
        final Player ai = board(g -> returnBoard(g, 1));
        final SpellAbility back = spell(ai, "Dutiful Return");
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, back));
        AssertJUnit.assertEquals("the handler left its aim", 1, back.getTargets().size());
        notRefused("the guard's answer", ActivationGuard.spellProblem(ai, back));
    }

    /** An activated ability, "exile up to three target cards from a single graveyard", aimed at both cards there. */
    @Test
    public void anActivatedAbilityAimedAtEveryCandidateIsNotIdle() {
        final Player ai = board(g -> dealerBoard(g, 2));
        final SpellAbility exile = dealerAbility(ai);
        notRefused("unaimed, with two candidates", ActivationGuard.problem(ai, exile));
        AssertJUnit.assertEquals(2, aimAtGraveyard(ai, exile));
        notRefused("aimed at both", ActivationGuard.problem(ai, exile));
        notRefused("the guard's answer", ComboGuard.problem(ai, exile, null, null));
    }

    /** One of two aimed cards has left: the other still counts. */
    @Test
    public void oneLegalAimOfTwoIsEnough() {
        final Player ai = board(g -> dealerBoard(g, 2));
        final Player opponent = ai.getGame().getPlayers().get(0);
        final SpellAbility exile = dealerAbility(ai);
        AssertJUnit.assertEquals(2, aimAtGraveyard(ai, exile));
        final Card gone = opponent.getCardsIn(ZoneType.Graveyard).get(0);
        opponent.getZone(ZoneType.Graveyard).remove(gone);
        opponent.getZone(ZoneType.Exile).add(gone);
        // the card that stayed is aimed at already, so nothing is left to choose: it is still a target
        notRefused("the guard's answer", ActivationGuard.problem(ai, exile));
    }

    /**
     * A planeswalker's minus ability, "for each opponent, return up to one target nonland permanent that player
     * controls to its owner's hand", aimed at the opponent's only nonland permanent: the activated form of the
     * one-for-each-opponent shape. It is no loyalty gain, so that exemption is not what lets it through.
     */
    @Test
    public void aForEachOpponentAbilityAimedAtTheOnlyPermanentIsNotIdle() {
        final Player ai = board(this::vronosBoard);
        final SpellAbility bounce = vronosMinusTwo(ai);
        aimAt(bounce, "Serra Angel");
        notRefused("the idle read", ActivationGuard.problem(ai, bounce));
        notRefused("the combo guard", ComboGuard.problem(ai, bounce, onlyTarget(bounce), null));
    }

    /**
     * What the idle read lets through still meets the guards behind it. The same aimed -2 with The Immortal Sun in play
     * ("players can't activate planeswalkers' loyalty abilities"): the combo guard's legality check, which sits after
     * the idle read, refuses it. Before the fix the idle read answered first and nothing behind it was asked.
     */
    @Test
    public void aPlayTheIdleReadLetsThroughStillMeetsTheGuardsBehindIt() {
        final Player ai = board(this::vronosBoard);
        final SpellAbility bounce = vronosMinusTwo(ai);
        aimAt(bounce, "Serra Angel");
        addCard("The Immortal Sun", them(ai.getGame()));
        ai.getGame().getAction().checkStateEffects(true);
        notRefused("the idle read", ActivationGuard.problem(ai, bounce));
        AssertJUnit.assertEquals("cast-restricted", ComboGuard.problem(ai, bounce, onlyTarget(bounce), null));
    }

    // ------------------------------------------------------------------ the turn's decision

    @Test(timeOut = 240_000)
    public void theTurnCastsDismantlingWaveAtTheOnlyArtifact() {
        AssertJUnit.assertEquals("Dismantling Wave[Sol Ring]", decision(board(g -> waveBoard(g, 1))));
    }

    @Test(timeOut = 240_000)
    public void theTurnCastsHarnessByForceAtTheOnlyCreature() {
        AssertJUnit.assertEquals("Harness by Force[Serra Angel]", decision(board(g -> harnessBoard(g, true, false))));
    }

    @Test(timeOut = 240_000)
    public void theTurnCastsDutifulReturnForBothCreatureCards() {
        AssertJUnit.assertEquals("Dutiful Return[Serra Angel, Shivan Dragon]", decision(board(g -> returnBoard(g, 2))));
    }

    // ------------------------------------------------------------------ guards: green before the fix and after

    /** Nothing to target at all: idle, aimed or not. */
    @Test
    public void noCandidateAtAllStaysIdle() throws ReflectiveOperationException {
        Player ai = board(g -> waveBoard(g, 0));
        SpellAbility wave = spell(ai, "Dismantling Wave");
        AssertJUnit.assertEquals("no-valid-targets", ActivationGuard.spellProblem(ai, wave));
        AssertJUnit.assertFalse(canPlayAndPayFor(ai, wave).willingToPlay());
        AssertJUnit.assertEquals("no-valid-targets", ActivationGuard.spellProblem(ai, wave));

        // Dismantling Wave's Destroy is answered by a refinement of its own before the minimum is read; the next two
        // effects have none, so for them the answer is the minimum-0 read itself
        ai = board(g -> returnBoard(g, 0));
        final SpellAbility back = spell(ai, "Dutiful Return");
        AssertJUnit.assertEquals("Dutiful Return, an empty graveyard", "no-valid-targets", ActivationGuard.spellProblem(ai, back));
        AssertJUnit.assertEquals("Dutiful Return, an empty graveyard", "no-valid-targets", ComboGuard.problem(ai, back, null, null));

        ai = board(g -> harnessBoard(g, false, false));
        final SpellAbility harness = spell(ai, "Harness by Force");
        AssertJUnit.assertEquals("Harness by Force, no creature", "no-valid-targets", ActivationGuard.spellProblem(ai, harness));
        AssertJUnit.assertEquals("Harness by Force, no creature", "no-valid-targets", ComboGuard.problem(ai, harness, null, null));
    }

    /** An aim whose cards have left is no target: the play is idle, as it is with no aim. */
    @Test
    public void anAimThatHasLeftDoesNotCount() {
        final Player ai = board(g -> dealerBoard(g, 2));
        final Player opponent = ai.getGame().getPlayers().get(0);
        final SpellAbility exile = dealerAbility(ai);
        AssertJUnit.assertEquals(2, aimAtGraveyard(ai, exile));
        for (final Card c : new ArrayList<>(opponent.getCardsIn(ZoneType.Graveyard))) {
            opponent.getZone(ZoneType.Graveyard).remove(c);
            opponent.getZone(ZoneType.Exile).add(c);
        }
        AssertJUnit.assertEquals("the aim is still written on the ability", 2, exile.getTargets().size());
        AssertJUnit.assertEquals("no-valid-targets", ActivationGuard.problem(ai, exile));
    }

    /** An aim that stayed where it was but can no longer be targeted (it has hexproof since) is no target either. */
    @Test
    public void anAimThatBecameUntargetableDoesNotCount() throws ReflectiveOperationException {
        final Player ai = board(g -> harnessBoard(g, true, false));
        final SpellAbility harness = approvedAndAimed(ai, "Harness by Force", "Serra Angel");
        final Card angel = findCardWithName(ai.getGame(), "Serra Angel");
        angel.addChangedCardKeywords(List.of("Hexproof"), null, false, ai.getGame().getNextTimestamp(), null);
        AssertJUnit.assertFalse("hexproof: no target of an opponent's spell", harness.canTarget(angel));
        AssertJUnit.assertEquals("the aim is still written on the spell", "[Serra Angel]", names(harness));
        AssertJUnit.assertEquals("no-valid-targets", ActivationGuard.spellProblem(ai, harness));
    }

    /**
     * An aim that was exiled and came back, by the game's own moves: the permanent in play is another object, and the
     * one the ability still holds reads the zone it left for, so it is no target. (A move out of play makes a new
     * object and writes the destination on the old one; the move back into play keeps the new one. No held object
     * reads "in play" again once it has left.) For this one-for-each-opponent ability the creature that came back is
     * no candidate either while the old aim is written on the play, so the answer rests on the held object alone.
     */
    @Test
    public void anAimThatWasExiledAndCameBackDoesNotCount() {
        final Player ai = board(this::vronosBoard);
        final SpellAbility bounce = vronosMinusTwo(ai);
        aimAt(bounce, "Serra Angel");
        final Game game = ai.getGame();
        final Card angel = findCardWithName(game, "Serra Angel");
        final Card back = game.getAction().moveToPlay(game.getAction().exile(angel, null, null), null, null);
        AssertJUnit.assertNotSame("the permanent that came back is another object", angel, back);
        AssertJUnit.assertSame("the ability still holds the object it was aimed at", angel, onlyTarget(bounce));
        AssertJUnit.assertTrue("which reads the zone it left for", angel.isInZone(ZoneType.Exile));
        AssertJUnit.assertTrue("while the creature is in play again", back.isInZone(ZoneType.Battlefield));
        AssertJUnit.assertEquals("no-valid-targets", ActivationGuard.problem(ai, bounce));
    }

    /** A candidate left unaimed (a creature of our own beside the one we take): the answer it always had. */
    @Test
    public void aCandidateLeftUnaimedKeepsItsAnswer() throws ReflectiveOperationException {
        final Player ai = board(g -> harnessBoard(g, true, true));
        final SpellAbility harness = approvedAndAimed(ai, "Harness by Force", "Serra Angel");
        notRefused("the guard's answer", ComboGuard.problem(ai, harness, onlyTarget(harness), null));

        final Player three = board(g -> dealerBoard(g, 4));
        final SpellAbility exile = dealerAbility(three);
        AssertJUnit.assertEquals(3, aimAtGraveyard(three, exile));
        notRefused("the guard's answer", ActivationGuard.problem(three, exile));
    }

    /** A minimum of one target (Act of Treason) never went through the read. */
    @Test
    public void aMinimumOfOneKeepsItsAnswer() throws ReflectiveOperationException {
        final Player ai = board(g -> {
            lands(g, "Mountain", 3);
            addCardToZone("Act of Treason", me(g), ZoneType.Hand);
            addCard("Serra Angel", them(g));
        });
        final SpellAbility treason = approvedAndAimed(ai, "Act of Treason", "Serra Angel");
        notRefused("the guard's answer", ComboGuard.problem(ai, treason, onlyTarget(treason), null));
        AssertJUnit.assertEquals("Act of Treason[Serra Angel]", decision(board(g -> {
            lands(g, "Mountain", 3);
            addCardToZone("Act of Treason", me(g), ZoneType.Hand);
            addCard("Serra Angel", them(g));
        })));
    }

    /** The read draws no random number, aimed or not, idle or not. */
    @Test
    public void theReadDrawsNothing() throws ReflectiveOperationException {
        final Player ai = board(g -> waveBoard(g, 1));
        final SpellAbility wave = approvedAndAimed(ai, "Dismantling Wave", "Sol Ring");
        final Player other = board(g -> dealerBoard(g, 2));
        final SpellAbility exile = dealerAbility(other);
        aimAtGraveyard(other, exile);
        final long before = MyRandom.callCount();
        ActivationGuard.spellProblem(ai, wave);
        ActivationGuard.problem(other, exile);
        AssertJUnit.assertEquals(before, MyRandom.callCount());
    }

    // ------------------------------------------------------------------ boards and helpers

    private static Player me(final Game g) {
        return g.getPlayers().get(1);
    }

    private static Player them(final Game g) {
        return g.getPlayers().get(0);
    }

    private void lands(final Game g, final String land, final int n) {
        for (int i = 0; i < n; i++) {
            addCard(land, me(g));
        }
    }

    private void waveBoard(final Game g, final int artifacts) {
        lands(g, "Plains", 3);
        addCardToZone("Dismantling Wave", me(g), ZoneType.Hand);
        if (artifacts > 0) {
            addCard("Sol Ring", them(g));
        }
        if (artifacts > 1) {
            addCard("Arcane Signet", them(g));
        }
    }

    private void harnessBoard(final Game g, final boolean theirs, final boolean ours) {
        lands(g, "Mountain", 3);
        addCardToZone("Harness by Force", me(g), ZoneType.Hand);
        if (theirs) {
            addCard("Serra Angel", them(g));
        }
        if (ours) {
            addCard("Grizzly Bears", me(g));
        }
    }

    private void returnBoard(final Game g, final int creatureCards) {
        lands(g, "Swamp", 4);
        addCardToZone("Dutiful Return", me(g), ZoneType.Hand);
        final String[] names = { "Serra Angel", "Shivan Dragon", "Craw Wurm" };
        for (int i = 0; i < creatureCards; i++) {
            addCardToZone(names[i], me(g), ZoneType.Graveyard);
        }
    }

    private void dealerBoard(final Game g, final int cardsInTheirGraveyard) {
        lands(g, "Swamp", 3);
        addCard("Rag Dealer", me(g)).setSickness(false);
        for (int i = 0; i < cardsInTheirGraveyard; i++) {
            addCardToZone("Grizzly Bears", them(g), ZoneType.Graveyard);
        }
    }

    private static final String VRONOS = "Vronos, Masked Inquisitor";

    private void vronosBoard(final Game g) {
        final Card walker = addCard(VRONOS, me(g));
        walker.addCounterInternal(CounterType.getType("LOYALTY"), 5, me(g), false, null, null);
        addCard("Serra Angel", them(g));
    }

    /** Vronos's -2, unaimed: "for each opponent, return up to one target nonland permanent that player controls". */
    private SpellAbility vronosMinusTwo(final Player ai) {
        for (final SpellAbility sa : findCardWithName(ai.getGame(), VRONOS).getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.hasParam("Cost") && sa.getParam("Cost").startsWith("SubCounter<2/LOYALTY>")) {
                sa.setActivatingPlayer(ai);
                sa.resetTargets();
                return sa;
            }
        }
        throw new IllegalStateException("no -2 on " + VRONOS);
    }

    /** Adds the one card of that name in the game to the play's targets, a legal target as the game stands. */
    private void aimAt(final SpellAbility sa, final String name) {
        final Card target = findCardWithName(sa.getHostCard().getGame(), name);
        AssertJUnit.assertTrue(name + " is a legal target", sa.canTarget(target));
        sa.getTargets().add(target);
    }

    /** A two-player game on the AI's first main phase, Default profile, Flat MC on, libraries filled. */
    private Player board(final Consumer<Game> setup) {
        final Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        final Player ai = me(game);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        setup.accept(game);
        fillLibrary(ai, 20);
        fillLibrary(them(game), 20);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertTrue("Flat MC is off on this seat: the test proves nothing", brains(ai).flatMonteCarloActive());
        return ai;
    }

    private static AiController brains(final Player p) {
        return ((PlayerControllerAi) p.getController()).getAi();
    }

    private static SpellAbility spell(final Player ai, final String name) {
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (name.equals(c.getName())) {
                final SpellAbility sa = c.getFirstSpellAbility();
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        throw new IllegalStateException("no " + name + " in hand");
    }

    // the regular-cast entry the playable list uses (private): the heuristics' answer, with their aim left on the play
    private static AiPlayDecision canPlayAndPayFor(final Player ai, final SpellAbility sa) throws ReflectiveOperationException {
        final Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }

    /** The card's spell, approved by the heuristics and aimed by them at exactly the one named card. */
    private static SpellAbility approvedAndAimed(final Player ai, final String card, final String target)
            throws ReflectiveOperationException {
        final SpellAbility sa = spell(ai, card);
        AssertJUnit.assertEquals(card + ": the heuristics' answer", AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertEquals(card + ": the heuristics' aim", "[" + target + "]", names(sa));
        return sa;
    }

    private static GameEntity onlyTarget(final SpellAbility sa) {
        GameEntity only = null;
        for (final GameEntity e : sa.getTargets().getTargetEntities()) {
            AssertJUnit.assertNull("more than one target", only);
            only = e;
        }
        return only;
    }

    private static String names(final SpellAbility sa) {
        final List<String> out = new ArrayList<>();
        for (final Card c : sa.getTargets().getTargetCards()) {
            out.add(c.getName());
        }
        java.util.Collections.sort(out);
        return out.toString();
    }

    private SpellAbility dealerAbility(final Player ai) {
        final Card dealer = findCardWithName(ai.getGame(), "Rag Dealer");
        for (final SpellAbility sa : dealer.getSpellAbilities()) {
            if (sa.isActivatedAbility() && !sa.isManaAbility()) {
                sa.setActivatingPlayer(ai);
                sa.resetTargets();
                return sa;
            }
        }
        throw new IllegalStateException("no ability on " + dealer);
    }

    /** Aims the ability at up to three cards of the opponent's graveyard, as many as it may take. */
    private static int aimAtGraveyard(final Player ai, final SpellAbility exile) {
        int aimed = 0;
        for (final Card c : ai.getGame().getPlayers().get(0).getCardsIn(ZoneType.Graveyard)) {
            if (aimed < 3 && exile.canTarget(c)) {
                exile.getTargets().add(c);
                aimed++;
            }
        }
        return aimed;
    }

    /** The guard's answer is null (no problem); a refusal fails with its reason in the message. */
    private static void notRefused(final String what, final String problem) {
        AssertJUnit.assertEquals(what, null, problem);
    }

    /** The turn's choice as "Card[targets]", "pass" for none. */
    private static String decision(final Player ai) {
        final List<SpellAbility> chosen = ((PlayerControllerAi) ai.getController()).chooseSpellAbilityToPlay();
        if (chosen == null || chosen.isEmpty()) {
            return "pass";
        }
        final SpellAbility sa = chosen.get(0);
        return sa.getHostCard().getName() + (sa.usesTargeting() ? names(sa) : "");
    }
}
