package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiAbilityDecision;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilCard;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Goblin Welder (dead-card batch 5, row 40; precon:Built from Scratch). The script's AI:RemoveDeck:All made the cast a
 * Flat MC-only play with no readmit row (AiController.isFlatMcOnlyPlay), never approved and, a creature spell, never
 * discovered: held 192 times, never cast. Behind it TargetOnlyAi had no logic for the swap: checkPhaseRestrictions
 * refused it in every main phase on an empty stack, and generic aimed it at our own best artifact. The fix readmits the
 * owner's own hand cast in our own Main 2 when a swap is already waiting (SpecialCardAi.GoblinWelder.castFloor) and
 * the card's own ability, which TargetOnlyAi.canPlay hands to GoblinWelder.consider: our lowest-worth artifact for an
 * artifact card of our graveyard worth MIN_GAIN more, or in response to a targeted removal of one of our artifacts that
 * artifact for our best graveyard artifact card; chkDrawback keeps the graveyard target consider aimed. Red before the
 * fix: castIsReadmittedWithASwapWaiting, swapsTheTokenForTheBigArtifact, savesTheArtifactUnderRemoval,
 * welderAbilityApprovedByTheChooser, welderCastApprovedByTheChooserInMain2, and with them castFloorSetsNoTargets (no
 * readmit row) and refusesIntoAnArtifactWipe (the stock path swaps into the wipe). The other cases are guards, green
 * before and after (the ones that ask GoblinWelder directly read the class, which the red run carries without its
 * callers).
 */
public class GoblinWelderAiTest extends AITest {

    private static final String CARD = "Goblin Welder";
    private static final String TREASURE = "c_a_treasure_sac";
    private static final String WURM_TOKEN = "c_3_3_a_phyrexian_wurm_deathtouch";

    private Game game;
    private Player ai;
    private Player opp;

    // ai: player 1 on the Default profile, Flat MC on for the game, in its own `phase`; `inHand` puts the Welder in
    // hand with a Mountain, otherwise on the battlefield, untapped and not summoning sick
    private Card setUp(final PhaseType phase, final boolean inHand) {
        bareGame();
        final Card welder;
        if (inHand) {
            addCard("Mountain", ai);
            welder = addCardToZone(CARD, ai, ZoneType.Hand);
        } else {
            welder = addCard(CARD, ai);
            welder.setSickness(false);
        }
        at(phase, ai);
        return welder;
    }

    private void bareGame() {
        game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        ai = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        fillLibrary(ai, 20);
        fillLibrary(opp, 20);
    }

    private void at(final PhaseType phase, final Player turnOf) {
        game.getPhaseHandler().devModeSet(phase, turnOf);
        game.getAction().checkStateEffects(true);
    }

    private Card yard(final String name) {
        return addCardToZone(name, ai, ZoneType.Graveyard);
    }

    // ------------------------------------------------------------------------------------------ the cast

    @Test
    public void castIsReadmittedWithASwapWaiting() throws ReflectiveOperationException {
        // red before the fix: no readmit row, so the cast is a Flat MC-only play the heuristics never approve
        final Card welder = setUp(PhaseType.MAIN2, true);
        addToken(TREASURE, ai);
        yard("Wurmcoil Engine");
        AssertJUnit.assertTrue("a full Default seat plays Flat MC", brains(ai).flatMonteCarloActive());
        final SpellAbility cast = cast(welder);
        AssertJUnit.assertFalse("still a Flat MC-only play", brains(ai).isFlatMcOnlyPlay(cast));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(cast));
    }

    @Test
    public void castWaitsWithoutASwap() {
        // a guard: nothing in the graveyard, so no swap is waiting
        final Card welder = setUp(PhaseType.MAIN2, true);
        addToken(TREASURE, ai);
        final SpellAbility cast = cast(welder);
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        AssertJUnit.assertTrue(brains(ai).isFlatMcOnlyPlay(cast));
    }

    @Test
    public void castWaitsInMainOne() {
        // a guard: the swap is there, but the cast waits for our Main 2
        final Card welder = setUp(PhaseType.MAIN1, true);
        addToken(TREASURE, ai);
        yard("Wurmcoil Engine");
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, cast(welder)));
    }

    @Test
    public void castFloorSetsNoTargets() {
        // section 10 item 5: the readmit is asked from canPlay paths (the filter and the walk), so the cast floor
        // judges the swap on plain card lists and never aims the in-hand ability or its sub
        final Card welder = setUp(PhaseType.MAIN2, true);
        addToken(TREASURE, ai);
        yard("Wurmcoil Engine");
        final long before = MyRandom.callCount();
        AssertJUnit.assertTrue(SpecialCardAi.RemoveDeckFilter.readmit(ai, cast(welder)));
        AssertJUnit.assertEquals("the readmit drew", before, MyRandom.callCount());
        final SpellAbility ability = ability(welder);
        AssertJUnit.assertTrue("the ability was aimed: " + ability.getTargets(), ability.getTargets().isEmpty());
        AssertJUnit.assertTrue("the sub was aimed: " + ability.getSubAbility().getTargets(),
                ability.getSubAbility().getTargets().isEmpty());
    }

    @Test
    public void welderCastApprovedByTheChooserInMain2() throws ReflectiveOperationException {
        // red before the fix: the walk keeps the heuristics off the hinted cast (isFlatMcOnlyPlay)
        final Card welder = setUp(PhaseType.MAIN2, true);
        addToken(TREASURE, ai);
        yard("Wurmcoil Engine");
        final SpellAbility cast = cast(welder);
        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(cast), extras);
        AssertJUnit.assertTrue("the walk did not approve the cast; approved " + approved + ", discovered " + extras,
                approved.contains(cast));
    }

    // ------------------------------------------------------------------------------------------ the swap

    @Test
    public void swapsTheTokenForTheBigArtifact() throws ReflectiveOperationException {
        // red before the fix: TargetOnlyAi.checkPhaseRestrictions refuses an empty-stack main phase
        // (canPlayAndPayFor answers CantPlayAi)
        final Card welder = setUp(PhaseType.MAIN1, false);
        final Card treasure = addToken(TREASURE, ai);
        final Card solRing = addCard("Sol Ring", ai);
        final Card wurmcoil = yard("Wurmcoil Engine");
        final SpellAbility sa = ability(welder);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(sa));
        AssertJUnit.assertSame("the root target", treasure, sa.getTargets().getFirstTargetedCard());
        AssertJUnit.assertNotSame(solRing, sa.getTargets().getFirstTargetedCard());
        AssertJUnit.assertSame("the graveyard target", wurmcoil,
                sa.getSubAbility().getTargets().getFirstTargetedCard());
    }

    @Test
    public void welderAbilityApprovedByTheChooser() throws ReflectiveOperationException {
        // red before the fix: the walk keeps the heuristics off the hinted ability (isFlatMcOnlyPlay)
        final Card welder = setUp(PhaseType.MAIN1, false);
        addToken(TREASURE, ai);
        addCard("Sol Ring", ai);
        yard("Wurmcoil Engine");
        final SpellAbility sa = ability(welder);
        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(sa), extras);
        AssertJUnit.assertTrue("the walk did not approve the swap; approved " + approved + ", discovered " + extras,
                approved.contains(sa));
    }

    @Test
    public void savesTheArtifactUnderRemoval() throws ReflectiveOperationException {
        // red before the fix: stock generic aims at our best artifact, the Fellwar Stone, not the Sol Ring the Shatter
        // takes anyway
        final Card welder = setUp(PhaseType.MAIN1, false);
        final Card solRing = addCard("Sol Ring", ai);
        addCard("Fellwar Stone", ai);
        final Card mindStone = yard("Mind Stone");
        at(PhaseType.MAIN1, opp);
        cast(opp, "Shatter", solRing);
        final SpellAbility sa = ability(welder);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(sa));
        AssertJUnit.assertSame("the root target", solRing, sa.getTargets().getFirstTargetedCard());
        AssertJUnit.assertSame("the graveyard target", mindStone,
                sa.getSubAbility().getTargets().getFirstTargetedCard());
    }

    @Test
    public void neverGivesUpOurCommander() throws ReflectiveOperationException {
        // our commander is never the fodder (the swap would bin it): an Ornithopter commander (worth 0) beside a Mind
        // Stone (2 + 1), a Wurmcoil Engine (6) in the graveyard, our Main 2 with an empty stack. The swap gives the Mind
        // Stone, never the cheaper commander
        Card welder = setUp(PhaseType.MAIN2, false);
        final Card commander = addCard("Ornithopter", ai);
        commander.setCommander(true);
        final Card mindStone = addCard("Mind Stone", ai);
        final Card wurmcoil = yard("Wurmcoil Engine");
        at(PhaseType.MAIN2, ai);
        SpellAbility sa = ability(welder);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(sa));
        AssertJUnit.assertSame("the root target", mindStone, sa.getTargets().getFirstTargetedCard());
        AssertJUnit.assertFalse("the commander was given up", sa.getTargets().contains(commander));
        AssertJUnit.assertSame("the graveyard target", wurmcoil,
                sa.getSubAbility().getTargets().getFirstTargetedCard());

        // the commander Ornithopter as our only artifact: nothing to give
        welder = setUp(PhaseType.MAIN2, false);
        addCard("Ornithopter", ai).setCommander(true);
        yard("Wurmcoil Engine");
        at(PhaseType.MAIN2, ai);
        refusedWithoutTargetsOrDraws(welder, AiPlayDecision.TargetingFailed);
    }

    @Test
    public void refusesASwapThatGainsLittle() throws ReflectiveOperationException {
        // a guard: Mind Stone (2 + 1) in play, Sol Ring (1 + 2) in the graveyard: no gain
        final Card welder = setUp(PhaseType.MAIN1, false);
        addCard("Mind Stone", ai);
        yard("Sol Ring");
        refusedWithoutTargetsOrDraws(welder, AiPlayDecision.TargetingFailed);
    }

    @Test
    public void keepsSolRingOverSolemn() throws ReflectiveOperationException {
        // a guard (section 10 item 2): Sol Ring 1 + 2 = 3 and Mind Stone 2 + 1 = 3, Solemn Simulacrum 4 < 3 + 2
        final Card welder = setUp(PhaseType.MAIN1, false);
        addCard("Sol Ring", ai);
        addCard("Mind Stone", ai);
        yard("Solemn Simulacrum");
        refusedWithoutTargetsOrDraws(welder, AiPlayDecision.TargetingFailed);
    }

    @Test
    public void keepsTheWurmTokenOverAMindStone() throws ReflectiveOperationException {
        // a guard: a 3/3 Wurm token is worth (3 + 3 + 1) / 2 = 3, a Mind Stone 3
        final Card welder = setUp(PhaseType.MAIN1, false);
        addToken(WURM_TOKEN, ai);
        yard("Mind Stone");
        refusedWithoutTargetsOrDraws(welder, AiPlayDecision.TargetingFailed);
    }

    @Test
    public void refusesIntoAnArtifactWipe() throws ReflectiveOperationException {
        // section 10 item 3: the opponent's Shatterstorm, a DestroyAll of every artifact, waits on the stack; the
        // returned Wurmcoil would die to it too. Red before the fix: the stock path plays the swap into the wipe
        final Card welder = setUp(PhaseType.MAIN1, false);
        addCard("Mind Stone", ai);
        yard("Wurmcoil Engine");
        at(PhaseType.MAIN1, opp);
        cast(opp, "Shatterstorm", null);
        AssertJUnit.assertTrue(SpecialCardAi.GoblinWelder.massOnStack(game));
        refusedWithoutTargetsOrDraws(welder, AiPlayDecision.AnotherTime);
    }

    @Test
    public void refusesALegendWeControl() throws ReflectiveOperationException {
        // a guard (section 10 item 4): the second Akroma's Memorial would die to the legend rule at once
        final Card welder = setUp(PhaseType.MAIN1, false);
        addToken(TREASURE, ai);
        addCard("Akroma's Memorial", ai);
        yard("Akroma's Memorial");
        refusedWithoutTargetsOrDraws(welder, AiPlayDecision.TargetingFailed);
    }

    @Test
    public void keepsTheGraveyardTargetConsiderAimed() throws ReflectiveOperationException {
        // section 5c: chkDrawback keeps the graveyard target consider aimed. Two candidates the rankings disagree on: the
        // stock re-aim (generic, getBestAI over a mixed list = the most expensive) would take the second Akroma's
        // Memorial (7), which the legend rule kills at once; bestReturn skips it (section 10 item 4) and takes the
        // Wurmcoil Engine (6). Red with the keep removed
        final Card welder = setUp(PhaseType.MAIN1, false);
        final Card treasure = addToken(TREASURE, ai);
        addCard("Akroma's Memorial", ai);
        yard("Akroma's Memorial");
        final Card wurmcoil = yard("Wurmcoil Engine");
        final SpellAbility sa = ability(welder);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(sa));
        AssertJUnit.assertSame("the root target", treasure, sa.getTargets().getFirstTargetedCard());
        AssertJUnit.assertSame("the graveyard target", wurmcoil,
                sa.getSubAbility().getTargets().getFirstTargetedCard());
        AssertJUnit.assertEquals("one graveyard target", 1, sa.getSubAbility().getTargets().size());
    }

    @Test
    public void swapsOnlyInItsWindows() {
        // a guard: our beginning of combat with an empty stack waits; the end step of the opponent before our turn
        // swaps
        final Card welder = setUp(PhaseType.COMBAT_BEGIN, false);
        addToken(TREASURE, ai);
        yard("Wurmcoil Engine");
        final SpellAbility sa = ability(welder);
        AssertJUnit.assertEquals(AiPlayDecision.AnotherTime, SpecialCardAi.GoblinWelder.consider(ai, sa).decision());
        AssertJUnit.assertTrue(sa.getTargets().isEmpty());
        at(PhaseType.END_OF_TURN, opp);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, SpecialCardAi.GoblinWelder.consider(ai, sa).decision());
    }

    // ------------------------------------------------------------------------------------------ neighbours

    @Test
    public void aTargetOnlyWithoutLogicAnswersAsBefore() {
        // a guard: Hisoka's Guard's TargetOnly (no AILogic, generic) answers the same with a Welder and a swap on
        // the board as with a vanilla 1/1 in its place, and neither its ability nor Mogg Assassin's TargetOnly sub is
        // the Welder's. Both boards run the fixed code, so the comparison shows "as before" only indirectly: what carries
        // the guarantee is the gate, every changed line keyed on isOwnAbility, asserted false for both abilities here
        setUp(PhaseType.MAIN1, false);
        addToken(TREASURE, ai);
        yard("Wurmcoil Engine");
        final SpellAbility withWelder = guardAbility();
        final AiAbilityDecision withWelderDecision = SpellApiToAi.Converter.get(withWelder).canPlayWithSubs(ai,
                withWelder);

        bareGame();
        addCard("Mons's Goblin Raiders", ai).setSickness(false);
        at(PhaseType.MAIN1, ai);
        final SpellAbility withoutWelder = guardAbility();
        final AiAbilityDecision withoutWelderDecision = SpellApiToAi.Converter.get(withoutWelder).canPlayWithSubs(ai,
                withoutWelder);
        AssertJUnit.assertEquals(withoutWelderDecision.decision(), withWelderDecision.decision());
        AssertJUnit.assertEquals(targetName(withoutWelder), targetName(withWelder));

        final Card assassin = addCard("Mogg Assassin", ai);
        for (final SpellAbility sa : assassin.getSpellAbilities()) {
            sa.setActivatingPlayer(ai);
            AssertJUnit.assertFalse(SpecialCardAi.GoblinWelder.isOwnAbility(ai, sa));
            if (sa.getSubAbility() != null) {
                AssertJUnit.assertFalse(SpecialCardAi.GoblinWelder.isOwnAbility(ai, sa.getSubAbility()));
            }
        }
    }

    @Test
    public void theScriptKeepsItsShapeAndItsHint() {
        // the shape GoblinWelder.isOwnAbility keys on (a TargetOnly root with a graveyard TargetOnly sub) and the
        // hint the readmit row answers for: an upstream rewrite of the script fails here by name
        final Game g = initAndCreateGame();
        final Card c = createCard(CARD, g.getPlayers().get(1));
        AssertJUnit.assertTrue(ComputerUtilCard.isCardRemAIDeck(c));
        final SpellAbility sa = ability(c);
        AssertJUnit.assertEquals(ApiType.TargetOnly, sa.getApi());
        AssertJUnit.assertEquals(ApiType.TargetOnly, sa.getSubAbility().getApi());
        AssertJUnit.assertEquals("Graveyard", sa.getSubAbility().getParam("TgtZone"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(sa) instanceof TargetOnlyAi);
    }

    // ------------------------------------------------------------------------------------------ helpers

    // the Welder's ability is not played: canPlayAndPayFor answers something else, no target stays on it or its
    // sub, consider's own answer is `why`, and neither drew a random number
    private void refusedWithoutTargetsOrDraws(final Card welder, final AiPlayDecision why)
            throws ReflectiveOperationException {
        final SpellAbility sa = ability(welder);
        final long before = MyRandom.callCount();
        final AiPlayDecision decision = canPlayAndPayFor(sa);
        AssertJUnit.assertNotSame("the swap was played", AiPlayDecision.WillPlay, decision);
        AssertJUnit.assertTrue("a root target stayed: " + sa.getTargets(), sa.getTargets().isEmpty());
        AssertJUnit.assertTrue("a graveyard target stayed: " + sa.getSubAbility().getTargets(),
                sa.getSubAbility().getTargets().isEmpty());
        AssertJUnit.assertEquals("the refusal drew", before, MyRandom.callCount());
        AssertJUnit.assertEquals(why, SpecialCardAi.GoblinWelder.consider(ai, sa).decision());
        AssertJUnit.assertTrue("consider left a root target: " + sa.getTargets(), sa.getTargets().isEmpty());
        AssertJUnit.assertEquals("consider drew", before, MyRandom.callCount());
    }

    // Hisoka's Guard on the battlefield beside a Grizzly Bears, its ability stamped with its controller
    private SpellAbility guardAbility() {
        addCard("Island", ai);
        addCard("Island", ai);
        final Card guard = addCard("Hisoka's Guard", ai);
        guard.setSickness(false);
        addCard("Grizzly Bears", ai);
        SpellAbility found = null;
        for (final SpellAbility sa : guard.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.TargetOnly) {
                found = sa;
            }
        }
        AssertJUnit.assertNotNull("no TargetOnly on Hisoka's Guard", found);
        found.setActivatingPlayer(ai);
        AssertJUnit.assertFalse(SpecialCardAi.GoblinWelder.isOwnAbility(ai, found));
        return found;
    }

    private static String targetName(final SpellAbility sa) {
        final Card c = sa.getTargets().getFirstTargetedCard();
        return c == null ? null : c.getName();
    }

    // the opponent's `name` on the stack, aimed at `target` when not null
    private void cast(final Player caster, final String name, final Card target) {
        final Card card = addCardToZone(name, caster, ZoneType.Hand);
        final SpellAbility sa = card.getFirstSpellAbility();
        sa.setActivatingPlayer(caster);
        final Card onStack = game.getAction().moveToStack(card, sa);
        sa.setHostCard(onStack);
        if (target != null) {
            sa.getTargets().add(target);
        }
        game.getStack().add(sa);
    }

    private SpellAbility cast(final Card welder) {
        final SpellAbility sa = welder.getFirstSpellAbility();
        AssertJUnit.assertTrue(sa.isSpell());
        sa.setActivatingPlayer(ai);
        return sa;
    }

    // the Welder's activated TargetOnly ability, its activator its controller
    private static SpellAbility ability(final Card welder) {
        for (final SpellAbility sa : welder.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.TargetOnly) {
                sa.setActivatingPlayer(welder.getController());
                return sa;
            }
        }
        AssertJUnit.fail("no TargetOnly ability on " + welder);
        return null;
    }

    private static AiController brains(final Player p) {
        return ((PlayerControllerAi) p.getController()).getAi();
    }

    private AiPlayDecision canPlayAndPayFor(final SpellAbility sa) throws ReflectiveOperationException {
        // the regular entry the playable list uses (private): canPlayFromHost or canPlay, then canPlayAndPayForFace
        final Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }

    // the walk of AiController (chooseSpellAbilitiesToPlayFromList) over `plays`, as the main-phase search calls it
    // with discovery on (FlatMcReadmitTest.walk): the plays the heuristics approve, the discovered ones in `extras`
    @SuppressWarnings("unchecked")
    private List<SpellAbility> walk(final List<SpellAbility> plays, final List<SpellAbility> extras)
            throws ReflectiveOperationException {
        final Method m = AiController.class.getDeclaredMethod("chooseSpellAbilitiesToPlayFromList", List.class,
                boolean.class, int.class, List.class);
        m.setAccessible(true);
        return (List<SpellAbility>) m.invoke(brains(ai), new ArrayList<>(plays), true, 4, extras);
    }
}
