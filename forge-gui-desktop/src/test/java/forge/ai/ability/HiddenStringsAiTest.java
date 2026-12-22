package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.ComputerUtilAbility;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.simulation.GameCopier;
import forge.game.Game;
import forge.game.ability.AbilityUtils;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.PlayerController;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbilityAttackRestrict;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Hidden Strings (dead-card batch 6, row 7, second round; Temur Pittsburgh July 2026 Champion 840a1b68). "You may tap
 * or untap target permanent, then you may tap or untap another target permanent." {1}{U} sorcery, Cipher,
 * AI:RemoveDeck:All. Under Flat MC the hint made the cast a play for the rollouts alone (AiController.isFlatMcOnlyPlay,
 * no RemoveDeckFilter.readmit row), discovery never offers it (playKind OTHER), and the stock TapOrUntapAi aims both
 * targets at opposing permanents (TapAiBase.tapPrefTargeting): their possible blockers in any Main 1 with attackers,
 * their most expensive permanent in Main 2, and with no opposing permanent left for the sub it refuses (CantPlayAi).
 * The fix is SpecialCardAi.HiddenStrings: a readmit row for the owner's hand cast in our own main phase on an empty
 * stack with real mana for {1}{U}, in two windows. TAP, our Main 1 of a duel: the one or two possible blockers whose
 * chump blocks are all that stand between our attack and a kill (we can win, they can lose, no Fog of theirs, no Ward).
 * UNTAP, either main phase: our two tapped mana sources that make the most, when their mana buys two or more extra
 * activations of a card sink of ours (Thrasios), with a library floor, a free hand slot and blue left. A sort bonus
 * puts the card first in its window; a TapOrUntapAi name gate sets both targets and a chkDrawback override keeps the
 * sub's. Red before the fix, against a shell (isOwnHandCast real; readmit false, sortBonus 0, consider CantPlayAi,
 * takeJudged false; no readmit case, no sort line, TapOrUntapAi unchanged): the first ten tests, the canPlayAndPayFor
 * assertion of the five tap guards (refusesATapTheAttackDoesNotNeed to refusesATapThroughWard), and the positive
 * controls of refusesATapThroughTheLoneBlockersWard, readsTheSinksReducedCost, refusesALibraryAtTheMargin,
 * refusesAFullHand (readmitsWithOneFreeHandSlot), sortsLastOutsideItsWindow and aStaleMarkIsDropped, which assert the
 * fix's own answer. The rest are green before and after. The stock answers are printed in the messages of the red
 * cases.
 * Part 7F (an attack that may not be declared): red before it are refusesATapUnderAnAttackCap,
 * refusesATapUnderTheirOwnAttackCap, refusesATapThatStartsAnAttackCap, refusesACreatureThatMayNotAttackAlone,
 * refusesBesideACreatureThatMayOnlyAttackAlone and refusesATapBeforeASkippedCombat.
 */
public class HiddenStringsAiTest extends AITest {

    private static final String CARD = "Hidden Strings";
    private static final String BEARS = "Grizzly Bears";
    private static final String ISLAND = "Island";
    private static final String CRADLE = "Gaea's Cradle";
    private static final String VAULT = "Mana Vault";
    private static final String THRASIOS = "Thrasios, Triton Hero";
    private static final String DIVINATION = "Divination";
    private static final List<String> TWO_ISLANDS = List.of(ISLAND, ISLAND);
    private static final List<String> CRADLE_AND_VAULT = List.of(CRADLE, VAULT);
    private static final List<String> SINK_AND_FOUR_BEARS = List.of(THRASIOS, BEARS, BEARS, BEARS, BEARS);
    private static final List<String> REDUCED_SINK = List.of(THRASIOS, "Training Grounds", "Biomancer's Familiar");

    // ---- red before the fix, green after ----

    @Test
    public void tapsBothBlockersForTheKill() throws ReflectiveOperationException {
        // Board T: our two Bears (4) against their two untapped Bears at 4 life; their two chump blocks stop it all, and
        // with both tapped the attack kills. Red on the readmit line: the stock path taps the same two here
        Player ai = setup();
        List<Card> theirs = tapBoard(ai, 2, 2, 2, 4);
        atMainOne(ai);
        SpellAbility sa = spell(ai, CARD);
        boolean readmitted = readmit(ai, sa);
        AiPlayDecision decision = canPlayAndPayFor(ai, sa);
        String answer = decision + ", targets " + targets(sa);
        AssertJUnit.assertTrue("not readmitted; canPlayAndPayFor " + answer, readmitted);
        AssertJUnit.assertEquals(answer, AiPlayDecision.WillPlay, decision);
        assertTargetsAre(sa, theirs);
    }

    @Test
    public void untapsCradleAndVault() throws ReflectiveOperationException {
        // Board U: Gaea's Cradle (5) and Mana Vault (3) tapped, two Islands up, Thrasios at {4}: 2 mana now, 8 after the
        // cast, two more activations. Red: the stock root takes Mana Vault (SVar:UntapMe) and the sub finds no opposing
        // permanent, so the stock answer is CantPlayAi
        Player ai = setup();
        boardU(ai);
        atMainOne(ai);
        Card cradle = tapped(ai, CRADLE);
        Card vault = tapped(ai, VAULT);
        SpellAbility sa = spell(ai, CARD);
        AiPlayDecision decision = canPlayAndPayFor(ai, sa);
        AssertJUnit.assertEquals("targets " + targets(sa), AiPlayDecision.WillPlay, decision);
        AssertJUnit.assertSame("first target", cradle, sa.getTargets().getFirstTargetedCard());
        AssertJUnit.assertSame("second target", vault, sa.getSubAbility().getTargets().getFirstTargetedCard());
    }

    @Test
    public void readmittedUnderFlatMc() {
        // boards T and U. Red: no readmit row, so the cast stays a play for the rollouts alone
        for (String board : List.of("T", "U")) {
            Player ai = board(board);
            SpellAbility sa = spell(ai, CARD);
            AssertJUnit.assertTrue("board " + board + ": not readmitted", readmit(ai, sa));
            AssertJUnit.assertFalse("board " + board + ": still a play for the rollouts alone",
                    brains(ai).isFlatMcOnlyPlay(sa));
        }
    }

    @Test(timeOut = 120000)
    public void walkApprovesTheCast() throws ReflectiveOperationException {
        // boards T and U. Red: the walk sent the hinted play to discovery only (isFlatMcOnlyPlay), and discovery refuses
        // a TapOrUntap play (playKind OTHER), so it was never in the approved list
        for (String board : List.of("T", "U")) {
            Player ai = board(board);
            Game game = ai.getGame();
            game.AI_TIMEOUT = Integer.MAX_VALUE;
            game.AI_CAN_USE_TIMEOUT = false;
            SpellAbility cast = spell(ai, CARD);
            List<SpellAbility> extras = new ArrayList<>();
            List<SpellAbility> approved = walk(ai, List.of(cast), extras);
            AssertJUnit.assertTrue("board " + board + ": the walk does not approve the cast; approved " + approved
                    + ", discovered " + extras, approved.contains(cast));
            AssertJUnit.assertFalse("board " + board + ": an approved line is a discovered one as well: " + extras,
                    extras.contains(cast));
        }
    }

    @Test
    public void sortsFirstInItsWindow() {
        // Board U with Divination in hand: in the window the card sorts at 2 - 10 + 40 = 32, ahead of Divination's 3.
        // Red: the hint's -10 alone leaves it at -8, last. The same board without Thrasios is no window: last again
        Player ai = setup();
        boardU(ai);
        addCardToZone(DIVINATION, ai, ZoneType.Hand);
        atMainOne(ai);
        SpellAbility hs = spell(ai, CARD);
        SpellAbility div = spell(ai, DIVINATION);
        boolean readmitted = readmit(ai, hs);
        List<SpellAbility> order = sorted(div, hs);
        AssertJUnit.assertSame("readmit " + readmitted + ", sorted " + order, hs, order.get(0));

        Player bare = setup();
        untapBoard(bare, TWO_ISLANDS, CRADLE_AND_VAULT, List.of(BEARS, BEARS, BEARS, BEARS), 20);
        addCardToZone(DIVINATION, bare, ZoneType.Hand);
        atMainOne(bare);
        SpellAbility bareCast = spell(bare, CARD);
        AssertJUnit.assertFalse("readmitted with no card sink", readmit(bare, bareCast));
        List<SpellAbility> bareOrder = sorted(bareCast, spell(bare, DIVINATION));
        AssertJUnit.assertSame("sorted " + bareOrder, bareCast, bareOrder.get(1));
    }

    @Test
    public void refusesATapThatDoesNotKill() throws ReflectiveOperationException {
        // Board T at 5 life: 4 damage does not kill even with both blockers tapped. Red: the stock path taps blockers in
        // any Main 1 with attackers
        Player ai = setup();
        tapBoard(ai, 2, 2, 2, 5);
        atMainOne(ai);
        assertRefused("a tap that does not kill", ai);
    }

    @Test
    public void refusesTheTapInMainTwo() throws ReflectiveOperationException {
        // Board T in our Main 2, after combat. Red: there the stock path taps their most expensive permanent
        Player ai = setup();
        tapBoard(ai, 2, 2, 2, 4);
        moveToMain2(ai.getGame(), ai);
        assertRefused("a tap in Main 2", ai);
    }

    @Test
    public void tapsTheLoneBlockerAndUntapsOurVault() throws ReflectiveOperationException {
        // Board T1: their one Bear chumps one of ours (2 of 4 through at 4 life); tapped, the attack kills, and the
        // second target is our best tapped mana source, Mana Vault. Red: no readmit row, and the stock root takes Mana
        // Vault (SVar:UntapMe makes it an untap engine) and the sub their Bear
        Player ai = setup();
        List<Card> theirs = tapBoard(ai, 2, 2, 1, 4);
        Card vault = addCard(VAULT, ai);
        vault.setTapped(true);
        atMainOne(ai);
        SpellAbility sa = spell(ai, CARD);
        boolean readmitted = readmit(ai, sa);
        AiPlayDecision decision = canPlayAndPayFor(ai, sa);
        String answer = decision + ", targets " + targets(sa);
        AssertJUnit.assertTrue("not readmitted; canPlayAndPayFor " + answer, readmitted);
        AssertJUnit.assertEquals(answer, AiPlayDecision.WillPlay, decision);
        AssertJUnit.assertSame("first target: " + answer, theirs.get(0), sa.getTargets().getFirstTargetedCard());
        AssertJUnit.assertSame("second target: " + answer, vault,
                sa.getSubAbility().getTargets().getFirstTargetedCard());
    }

    @Test
    public void untapsInMainTwo() throws ReflectiveOperationException {
        // Board U in our Main 2 (d0e08edb29ddf T20's window). Red: no readmit row, and the stock sub finds no target
        Player ai = setup();
        boardU(ai);
        moveToMain2(ai.getGame(), ai);
        Card cradle = tapped(ai, CRADLE);
        Card vault = tapped(ai, VAULT);
        SpellAbility sa = spell(ai, CARD);
        boolean readmitted = readmit(ai, sa);
        AiPlayDecision decision = canPlayAndPayFor(ai, sa);
        String answer = decision + ", targets " + targets(sa);
        AssertJUnit.assertTrue("not readmitted; canPlayAndPayFor " + answer, readmitted);
        AssertJUnit.assertEquals(answer, AiPlayDecision.WillPlay, decision);
        AssertJUnit.assertSame("first target", cradle, sa.getTargets().getFirstTargetedCard());
        AssertJUnit.assertSame("second target", vault, sa.getSubAbility().getTargets().getFirstTargetedCard());
    }

    @Test(timeOut = 120000)
    public void resolvesAsJudged() throws ReflectiveOperationException {
        // the cast, played and resolved. Board T, a guard (the stock cast taps the same two): their two Bears end tapped
        // and ours untapped
        Player ai = setup();
        List<Card> theirs = tapBoard(ai, 2, 2, 2, 4);
        atMainOne(ai);
        SpellAbility sa = spell(ai, CARD);
        Card host = sa.getHostCard();
        readmit(ai, sa);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertTrue("the cast was not played", ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        playUntilStackClear(ai.getGame());
        for (Card c : theirs) {
            AssertJUnit.assertTrue(c + " of theirs is untapped", c.isTapped());
        }
        for (Card c : ai.getCreaturesInPlay()) {
            AssertJUnit.assertFalse(c + " of ours is tapped", c.isTapped());
        }
        assertEncodedOrInGraveyard(ai, host);

        // red: Board U with an untapped Grizzly Bears of theirs; the stock cast untaps Mana Vault and taps their Bear,
        // the fixed one untaps Gaea's Cradle and Mana Vault and leaves their Bear alone
        Player u = setup();
        boardU(u);
        Card bear = addCard(BEARS, opponent(u));
        atMainOne(u);
        Card cradle = tapped(u, CRADLE);
        Card vault = tapped(u, VAULT);
        SpellAbility su = spell(u, CARD);
        Card hostU = su.getHostCard();
        readmit(u, su);
        AiPlayDecision decision = canPlayAndPayFor(u, su);
        String answer = decision + ", targets " + targets(su);
        AssertJUnit.assertEquals(answer, AiPlayDecision.WillPlay, decision);
        AssertJUnit.assertTrue("the cast was not played", ComputerUtil.handlePlayingSpellAbility(u, su, null));
        playUntilStackClear(u.getGame());
        AssertJUnit.assertFalse("Gaea's Cradle is still tapped; cast " + answer, cradle.isTapped());
        AssertJUnit.assertFalse("Mana Vault is still tapped; cast " + answer, vault.isTapped());
        AssertJUnit.assertFalse("their Bear was tapped; cast " + answer, bear.isTapped());
        assertEncodedOrInGraveyard(u, hostU);
    }

    // ---- guards: the canPlayAndPayFor assertion of the five tap guards is red before the fix ----

    @Test
    public void refusesATapTheAttackDoesNotNeed() throws ReflectiveOperationException {
        // our three Bears (6) against their one Bear at 4 life: its chump block stops 2, the other 4 kill, so no card is
        // needed. Their untapped Forest gives the stock sub a second target, so the stock path casts here
        Player ai = setup();
        tapBoard(ai, 2, 3, 1, 4);
        addCard("Forest", opponent(ai));
        atMainOne(ai);
        assertRefused("a tap the attack does not need", ai);
    }

    @Test
    public void refusesThreeBlockers() throws ReflectiveOperationException {
        // three Bears a side at 6 life: three blockers are more than the card's two targets
        Player ai = setup();
        tapBoard(ai, 2, 3, 3, 6);
        atMainOne(ai);
        assertRefused("three blockers", ai);
    }

    @Test
    public void refusesTheTapWhenWeCannotWin() throws ReflectiveOperationException {
        // Board T with a summoning-sick Abyssal Persecutor of ours: we cannot win the game
        Player ai = setup();
        tapBoard(ai, 2, 2, 2, 4);
        addCard("Abyssal Persecutor", ai);
        atMainOne(ai);
        AssertJUnit.assertTrue("setup: we can win", ai.cantWin());
        assertRefused("a kill we cannot win by", ai);
    }

    @Test
    public void refusesATapIntoAFog() throws ReflectiveOperationException {
        // Kami of False Hope (Sacrifice: Fog) in their second Bear's place: a Fog on their battlefield
        Player ai = setup();
        tapBoard(ai, 2, 2, 1, 4);
        addCard("Kami of False Hope", opponent(ai));
        atMainOne(ai);
        assertRefused("a tap into Kami of False Hope", ai);

        // Board T with Moment's Peace (Fog, Flashback {2}{G}) in their graveyard: a Fog they can cast from another zone
        Player graveyard = setup();
        tapBoard(graveyard, 2, 2, 2, 4);
        addCardToZone("Moment's Peace", opponent(graveyard), ZoneType.Graveyard);
        atMainOne(graveyard);
        assertRefused("a tap into a flashback Moment's Peace", graveyard);
    }

    @Test
    public void refusesATapThroughWard() throws ReflectiveOperationException {
        // Hamlet Vanguard (1/1, Ward 2) in their second Bear's place, and four Islands, so that the stock cast can pay the
        // ward tax its canPayCost adds (with two Islands the stock answer is an unpayable cast instead)
        Player ai = setup();
        tapBoard(ai, 4, 2, 1, 4);
        addCard("Hamlet Vanguard", opponent(ai));
        atMainOne(ai);
        assertRefused("a tap through Ward", ai);
    }

    // ---- part 7F: red before that commit, green after ----

    @Test
    public void refusesATapUnderAnAttackCap() throws ReflectiveOperationException {
        // our two Bears (4) at 4 life; their one Bear's chump block stops 2, and their tapped Silent Arbiter (no blocker,
        // no card we tap) lets one creature attack each combat
        Player ai = setup();
        tapBoard(ai, 2, 2, 1, 4);
        addCard("Silent Arbiter", opponent(ai)).setTapped(true);
        atMainOne(ai);
        assertRefused("a tap under Silent Arbiter", ai);
    }

    @Test
    public void refusesATapUnderTheirOwnAttackCap() throws ReflectiveOperationException {
        // three Bears (6) at 6 life against two blockers; Crawlspace lets two creatures attack them
        Player ai = setup();
        tapBoard(ai, 2, 3, 2, 6);
        addCard("Crawlspace", opponent(ai));
        atMainOne(ai);
        assertRefused("a tap under Crawlspace", ai);
    }

    @Test
    public void refusesATapThatStartsAnAttackCap() throws ReflectiveOperationException {
        // our two Bears (4) at 4 life; their one blocker is Mirri, Weatherlight Duelist (3/2): while she is tapped, one
        // creature may attack them each combat
        Player ai = setup();
        tapBoard(ai, 2, 2, 0, 4);
        Card mirri = addCard("Mirri, Weatherlight Duelist", opponent(ai));
        atMainOne(ai);
        AssertJUnit.assertNull("setup: a cap before the tap",
                StaticAbilityAttackRestrict.attackRestrictNum(opponent(ai)));
        mirri.setTapped(true);
        AssertJUnit.assertEquals("setup: the cap of a tapped Mirri", Integer.valueOf(1),
                StaticAbilityAttackRestrict.attackRestrictNum(opponent(ai)));
        mirri.setTapped(false);
        assertRefused("a tap of Mirri", ai);
    }

    @Test
    public void refusesACreatureThatMayNotAttackAlone() throws ReflectiveOperationException {
        // our only creature is Mogg Flunkies (3/3, can't attack alone) at 3 life
        Player ai = setup();
        tapBoard(ai, 2, 0, 1, 3);
        addCard("Mogg Flunkies", ai).setSickness(false);
        atMainOne(ai);
        assertRefused("Mogg Flunkies alone", ai);
    }

    @Test
    public void refusesBesideACreatureThatMayOnlyAttackAlone() throws ReflectiveOperationException {
        // a Bear (2) and Master of Cruelties (1, can only attack alone) at 2 life; their Bear's chump block stops 2
        Player ai = setup();
        tapBoard(ai, 2, 1, 1, 2);
        addCard("Master of Cruelties", ai).setSickness(false);
        atMainOne(ai);
        assertRefused("a Bear beside Master of Cruelties", ai);
    }

    @Test
    public void refusesATapBeforeASkippedCombat() throws ReflectiveOperationException {
        // Board T after their Moment of Silence resolved on us in our Main 1: we skip our next combat phase this turn
        Player ai = setup();
        tapBoard(ai, 2, 2, 2, 4);
        Card silence = addCardToZone("Moment of Silence", opponent(ai), ZoneType.Hand);
        atMainOne(ai);
        SpellAbility skip = silence.getFirstSpellAbility();
        skip.setActivatingPlayer(opponent(ai));
        skip.getTargets().add(ai);
        AbilityUtils.resolve(skip);
        AssertJUnit.assertTrue("setup: our combat is not skipped",
                ai.getGame().getReplacementHandler().wouldPhaseBeSkipped(ai, PhaseType.COMBAT_BEGIN));
        assertRefused("a tap before a skipped combat", ai);
    }

    // ---- guards, green before and after (but for the positive controls named in the class comment) ----

    @Test
    public void refusesATapThroughTheLoneBlockersWard() throws ReflectiveOperationException {
        // Hamlet Vanguard (1/1, Ward 2) alone: its chump block stops 2 of our 4 at 4 life, so the tap is needed, and
        // the Vanguard is the first target (refusesATapThroughWard's is the second)
        Player ai = setup();
        tapBoard(ai, 4, 2, 0, 4);
        addCard("Hamlet Vanguard", opponent(ai));
        atMainOne(ai);
        assertRefused("a tap through the lone blocker's Ward", ai);

        // the positive control (red against the shell): Grizzly Bears in the Vanguard's place, the second target an
        // untapped permanent of ours (we have no tapped source to untap)
        Player bears = setup();
        tapBoard(bears, 4, 2, 1, 4);
        atMainOne(bears);
        AssertJUnit.assertTrue("not readmitted with a lone blocker without Ward", readmit(bears, spell(bears, CARD)));
    }

    @Test
    public void tapsForALoneAttackerUnderAnAttackCap() throws ReflectiveOperationException {
        // our Craw Wurm (6) at 6 life against their untapped Silent Arbiter (1/5): one attacker is all we have and all
        // the cap allows
        Player ai = setup();
        tapBoard(ai, 2, 0, 0, 6);
        addCard("Craw Wurm", ai).setSickness(false);
        Card arbiter = addCard("Silent Arbiter", opponent(ai));
        atMainOne(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertSame("targets " + targets(sa), arbiter, sa.getTargets().getFirstTargetedCard());
    }

    @Test
    public void tapsForTwoAttackersUnderACapOfTwo() throws ReflectiveOperationException {
        // our two Bears (4) at 4 life against their Bear and Veteran Armorer (2/2, a static ability that is no attack cap)
        // under their Crawlspace: two attackers, and two may attack
        Player ai = setup();
        List<Card> theirs = tapBoard(ai, 2, 2, 1, 4);
        Card armorer = addCard("Veteran Armorer", opponent(ai));
        addCard("Crawlspace", opponent(ai));
        atMainOne(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        assertTargetsAre(sa, List.of(theirs.get(0), armorer));
    }

    @Test
    public void tapsBesideACreatureThatMayNotAttackAlone() throws ReflectiveOperationException {
        // a Bear (2) and Mogg Flunkies (3) at 5 life against two Bears: the Bear attacks with the Flunkies
        Player ai = setup();
        List<Card> theirs = tapBoard(ai, 2, 1, 2, 5);
        addCard("Mogg Flunkies", ai).setSickness(false);
        atMainOne(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        assertTargetsAre(sa, theirs);
    }

    @Test
    public void tapsDespiteAPlaneswalkersOwnCap() throws ReflectiveOperationException {
        // Board T with their The Eternal Wanderer: one creature may attack her each combat, any number may attack them
        Player ai = setup();
        List<Card> theirs = tapBoard(ai, 2, 2, 2, 4);
        Card wanderer = addCard("The Eternal Wanderer", opponent(ai));
        wanderer.setCounters(CounterEnumType.LOYALTY, 5);
        atMainOne(ai);
        AssertJUnit.assertTrue("setup: The Eternal Wanderer left play", wanderer.isInPlay());
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        assertTargetsAre(sa, theirs);
    }

    @Test
    public void refusesOneExtraActivation() {
        // Board U with a tapped Island in Gaea's Cradle's place: Mana Vault 3 + Island 1 back for 2 is 4 mana after the
        // cast against 2 now, one extra activation at {4}
        Player ai = setup();
        untapBoard(ai, TWO_ISLANDS, List.of(ISLAND, VAULT), SINK_AND_FOUR_BEARS, 20);
        atMainOne(ai);
        assertNotReadmitted("one extra activation", ai);
    }

    @Test
    public void readsTheSinksReducedCost() {
        // Mana Vault (3) and Sol Ring (2) tapped, two Islands up, Thrasios at {4}: 5 back for 2 makes 5 after against 2
        // now, one extra activation
        Player ai = setup();
        untapBoard(ai, TWO_ISLANDS, List.of(VAULT, "Sol Ring"), List.of(THRASIOS), 20);
        atMainOne(ai);
        assertNotReadmitted("one extra activation at {4}", ai);

        // the positive control (red against the shell): with Training Grounds and Biomancer's Familiar Thrasios costs
        // {1}, so the same mana buys three extra activations
        Player reduced = setup();
        untapBoard(reduced, TWO_ISLANDS, List.of(VAULT, "Sol Ring"), REDUCED_SINK, 20);
        atMainOne(reduced);
        AssertJUnit.assertTrue("not readmitted with Thrasios at {1}", readmit(reduced, spell(reduced, CARD)));
    }

    @Test
    public void refusesWithoutACardSink() {
        // board 18: Board U with a fifth Grizzly Bears in Thrasios's place
        assertNotReadmitted("no card sink", board("18"));
    }

    @Test
    public void refusesASinkThatDrawsForEveryone() {
        // Board U with Faerie Mastermind ({3}{U}: each player draws) in Thrasios's place
        Player ai = setup();
        untapBoard(ai, TWO_ISLANDS, CRADLE_AND_VAULT, List.of("Faerie Mastermind", BEARS, BEARS, BEARS, BEARS), 20);
        atMainOne(ai);
        assertNotReadmitted("a draw for each player", ai);
    }

    @Test
    public void refusesAShortLibrary() {
        // Board U with four cards in the library: 4 is not above the 2 activations the mana buys plus DrawAi's 3
        Player ai = setup();
        untapBoard(ai, TWO_ISLANDS, CRADLE_AND_VAULT, SINK_AND_FOUR_BEARS, 4);
        atMainOne(ai);
        assertNotReadmitted("a short library", ai);
    }

    @Test
    public void refusesALibraryAtTheMargin() {
        // Board U with five cards in the library: exactly the 2 activations the mana buys plus DrawAi's 3
        Player ai = setup();
        untapBoard(ai, TWO_ISLANDS, CRADLE_AND_VAULT, SINK_AND_FOUR_BEARS, 5);
        atMainOne(ai);
        assertNotReadmitted("a library at the margin", ai);

        // the positive control (red against the shell): one card more
        Player above = setup();
        untapBoard(above, TWO_ISLANDS, CRADLE_AND_VAULT, SINK_AND_FOUR_BEARS, 6);
        atMainOne(above);
        AssertJUnit.assertTrue("not readmitted with a library above the margin", readmit(above, spell(above, CARD)));
    }

    @Test
    public void refusesAFullHand() {
        // Board U with seven more cards in hand: after the cast the hand is at its maximum, seven
        Player ai = setup();
        boardU(ai);
        for (int i = 0; i < 7; i++) {
            addCardToZone(ISLAND, ai, ZoneType.Hand);
        }
        atMainOne(ai);
        assertNotReadmitted("a full hand", ai);
    }

    @Test
    public void readmitsWithOneFreeHandSlot() {
        // refusesAFullHand's positive control (red against the shell): Board U with six more cards in hand, seven with
        // the spell; the cast frees one slot of the seven (deal d0e08edb29ddf casts with seven cards in hand)
        Player ai = setup();
        boardU(ai);
        for (int i = 0; i < 6; i++) {
            addCardToZone(ISLAND, ai, ZoneType.Hand);
        }
        atMainOne(ai);
        AssertJUnit.assertEquals("setup: the hand with the spell is not at its maximum", ai.getMaxHandSize(),
                ai.getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertTrue("not readmitted with a free hand slot", readmit(ai, spell(ai, CARD)));
    }

    @Test
    public void refusesWhenNoBlueIsLeft() {
        // Board U with an Island and a Forest untapped: the cast takes our only blue, and neither source gives blue back
        Player ai = setup();
        untapBoard(ai, List.of(ISLAND, "Forest"), CRADLE_AND_VAULT, SINK_AND_FOUR_BEARS, 20);
        atMainOne(ai);
        assertNotReadmitted("no blue left", ai);
    }

    @Test
    public void refusesRestrictedMana() {
        // Mana Vault and Pillar of the Paruns (multicoloured spells only) tapped, Thrasios at {1}: the Vault's 3 back for
        // 2 is one extra activation; counted, the Pillar's 1 would make it two
        Player ai = setup();
        untapBoard(ai, TWO_ISLANDS, List.of(VAULT, "Pillar of the Paruns"), REDUCED_SINK, 20);
        atMainOne(ai);
        assertNotReadmitted("restricted mana counted", ai);
    }

    @Test
    public void refusesUnpayable() throws ReflectiveOperationException {
        // boards T and U with one Island: {1}{U} is not paid
        Player tap = setup();
        tapBoard(tap, 1, 2, 2, 4);
        atMainOne(tap);
        assertRefused("Board T with one Island", tap);

        Player untap = setup();
        untapBoard(untap, List.of(ISLAND), CRADLE_AND_VAULT, SINK_AND_FOUR_BEARS, 20);
        atMainOne(untap);
        assertRefused("Board U with one Island", untap);
    }

    @Test
    public void refusesInTheOpponentsTurn() throws ReflectiveOperationException {
        // Board U in the opponent's Main 1
        Player ai = setup();
        boardU(ai);
        atOpponentsMainOne(ai);
        assertRefused("the opponent's Main 1", ai);
    }

    @Test
    public void sortsLastOutsideItsWindow() {
        // Board U with Divination: readmit sets the memo and the card sorts first (the positive control, red against the
        // shell); with Gaea's Cradle and Mana Vault untapped readmit refuses, drops the memo, and the card sorts after
        // Divination again. Then, the memo held, in the opponent's Main 1 the bonus is 0. Kills a readmit without
        // WINDOW.remove() and a sortBonus without its window test
        Player ai = setup();
        boardU(ai);
        addCardToZone(DIVINATION, ai, ZoneType.Hand);
        atMainOne(ai);
        SpellAbility hs = spell(ai, CARD);
        SpellAbility div = spell(ai, DIVINATION);
        AssertJUnit.assertTrue("not readmitted", readmit(ai, hs));
        List<SpellAbility> inWindow = sorted(div, hs);
        AssertJUnit.assertSame("in its window, sorted " + inWindow, hs, inWindow.get(0));
        tapped(ai, CRADLE).setTapped(false);
        tapped(ai, VAULT).setTapped(false);
        AssertJUnit.assertFalse("readmitted with nothing to untap", readmit(ai, hs));
        List<SpellAbility> outOfWindow = sorted(hs, div);
        AssertJUnit.assertSame("out of its window, sorted " + outOfWindow, div, outOfWindow.get(0));

        Player held = setup();
        boardU(held);
        atMainOne(held);
        SpellAbility cast = spell(held, CARD);
        AssertJUnit.assertTrue("not readmitted", readmit(held, cast));
        atOpponentsMainOne(held);
        AssertJUnit.assertEquals("the bonus in the opponent's Main 1", 0,
                SpecialCardAi.HiddenStrings.sortBonus(held, cast));
    }

    @Test
    public void aStaleMarkIsDropped() {
        // Board U: consider approves (the positive control, red against the shell) and no chkDrawback follows, as when
        // willPayCosts refuses after checkApiLogic in SpellAbilityAi.canPlayWithoutRestrict; with Gaea's Cradle untapped
        // (7 now, 8 after: one extra activation) the next consider refuses and the sub's mark is gone. After one approval
        // the mark is taken once. Kills a consider without its first JUDGED.remove()
        Player ai = setup();
        boardU(ai);
        atMainOne(ai);
        Card cradle = tapped(ai, CRADLE);
        SpellAbility sa = spell(ai, CARD);
        SpellAbility sub = sa.getSubAbility();
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, SpecialCardAi.HiddenStrings.consider(ai, sa).decision());
        cradle.setTapped(false);
        AiPlayDecision refused = SpecialCardAi.HiddenStrings.consider(ai, sa).decision();
        AssertJUnit.assertTrue("consider approved with the Cradle untapped", refused != AiPlayDecision.WillPlay);
        AssertJUnit.assertFalse("a stale mark was taken", SpecialCardAi.HiddenStrings.takeJudged(sub));
        cradle.setTapped(true);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, SpecialCardAi.HiddenStrings.consider(ai, sa).decision());
        AssertJUnit.assertTrue("the mark of the last consider was not taken", SpecialCardAi.HiddenStrings.takeJudged(sub));
        AssertJUnit.assertFalse("the mark was taken twice", SpecialCardAi.HiddenStrings.takeJudged(sub));
    }

    @Test
    public void resolutionDefaults() {
        // TapOrUntapEffect's default taps an opponent's permanent (true) and untaps our own (false); the AI keeps it
        Player ai = board("U");
        PlayerControllerAi controller = (PlayerControllerAi) ai.getController();
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertTrue(controller.chooseBinary(sa, "", PlayerController.BinaryChoiceType.TapOrUntap, true));
        AssertJUnit.assertFalse(controller.chooseBinary(sa, "", PlayerController.BinaryChoiceType.TapOrUntap, false));
    }

    @Test
    public void otherCastsKeepTheStockPath() {
        // with no consider run the sub carries no mark, and Twiddle's cast does not enter the name gate
        Player ai = setup();
        boardU(ai);
        addCardToZone("Twiddle", ai, ZoneType.Hand);
        atMainOne(ai);
        AssertJUnit.assertFalse(SpecialCardAi.HiddenStrings.takeJudged(spell(ai, CARD).getSubAbility()));
        AssertJUnit.assertFalse(SpecialCardAi.HiddenStrings.isOwnHandCast(ai, spell(ai, "Twiddle")));
    }

    @Test
    public void aWindowDrawsNothing() {
        // boards T, U and 18: RemoveDeckFilter.readmit reads only
        for (String board : List.of("T", "U", "18")) {
            Player ai = board(board);
            SpellAbility sa = spell(ai, CARD);
            long before = MyRandom.callCount();
            boolean readmitted = readmit(ai, sa);
            AssertJUnit.assertEquals("board " + board + " (readmit " + readmitted + ") drew", before,
                    MyRandom.callCount());
        }
    }

    @Test
    public void aCopiedGameAnswersAsTheRealOne() {
        // boards T, U and 18, copied as the rollouts copy a game: readmit on the copy's cast answers as on the real one
        for (String board : List.of("T", "U", "18")) {
            Player ai = board(board);
            boolean real = readmit(ai, spell(ai, CARD));
            Game copy = new GameCopier(ai.getGame()).makeCopy();
            Player copyAi = copy.getPlayers().get(1);
            AssertJUnit.assertEquals("board " + board, real, readmit(copyAi, spell(copyAi, CARD)));
        }
    }

    // ---- boards ----

    // ai: player 1 on the Default profile with Flat MC on (asserted, never skipped)
    private Player setup() {
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        brains(ai).setUseSimulation(null);
        AssertJUnit.assertTrue("Flat MC is off for the seat", brains(ai).flatMonteCarloActive());
        return ai;
    }

    // Board T, Board U or board 18 (Board U with a fifth Grizzly Bears in Thrasios's place), in our Main 1
    private Player board(String which) {
        Player ai = setup();
        if ("T".equals(which)) {
            tapBoard(ai, 2, 2, 2, 4);
        } else if ("U".equals(which)) {
            boardU(ai);
        } else {
            untapBoard(ai, TWO_ISLANDS, CRADLE_AND_VAULT, List.of(BEARS, BEARS, BEARS, BEARS, BEARS), 20);
        }
        atMainOne(ai);
        return ai;
    }

    // Board T's shape: `islands` untapped Islands and `ours` Grizzly Bears of ours that can attack; the opponent at
    // `life` with `theirs` untapped Grizzly Bears; the card in hand; twenty cards in our library. Answers their Bears
    private List<Card> tapBoard(Player ai, int islands, int ours, int theirs, int life) {
        Player opp = opponent(ai);
        addCards(ISLAND, islands, ai);
        for (int i = 0; i < ours; i++) {
            addCard(BEARS, ai).setSickness(false);
        }
        List<Card> blockers = addCards(BEARS, theirs, opp);
        opp.setLife(life, null);
        addCardToZone(CARD, ai, ZoneType.Hand);
        library(ai, 20);
        return blockers;
    }

    // Board U: two untapped Islands; Gaea's Cradle and Mana Vault tapped; Thrasios, Triton Hero and four Grizzly Bears
    // (summoning sick; the Cradle makes 5); the card alone in hand; a library of 10 Islands and 10 Grizzly Bears
    private void boardU(Player ai) {
        untapBoard(ai, TWO_ISLANDS, CRADLE_AND_VAULT, SINK_AND_FOUR_BEARS, 20);
    }

    // Board U's shape: `untapped` and `others` onto our battlefield untapped (creatures summoning sick), `tapped` onto it
    // tapped, the card in hand, `library` cards in our library (Islands and Grizzly Bears by turns: readmit reads only
    // the library's size)
    private void untapBoard(Player ai, List<String> untapped, List<String> tapped, List<String> others, int library) {
        for (String name : untapped) {
            addCard(name, ai);
        }
        for (String name : tapped) {
            addCard(name, ai).setTapped(true);
        }
        for (String name : others) {
            addCard(name, ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        library(ai, library);
    }

    private void library(Player p, int n) {
        for (int i = 0; i < n; i++) {
            addCardToZone(i % 2 == 0 ? ISLAND : BEARS, p, ZoneType.Library);
        }
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    private static void atMainOne(Player ai) {
        Game game = ai.getGame();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertTrue("setup: the stack is not empty", game.getStack().isEmpty());
    }

    private static void atOpponentsMainOne(Player ai) {
        Game game = ai.getGame();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opponent(ai));
        game.getAction().checkStateEffects(true);
    }

    // ---- assertions and readers ----

    // a refusal: canPlayAndPayFor is not WillPlay and RemoveDeckFilter.readmit is false (readmit first, as the engine
    // asks it before the walk judges the cast)
    private static void assertRefused(String what, Player ai) throws ReflectiveOperationException {
        SpellAbility sa = spell(ai, CARD);
        boolean readmitted = readmit(ai, sa);
        AiPlayDecision decision = canPlayAndPayFor(ai, sa);
        AssertJUnit.assertTrue(what + ": " + decision + ", targets " + targets(sa),
                decision != AiPlayDecision.WillPlay);
        AssertJUnit.assertFalse(what + ": readmitted", readmitted);
    }

    private static void assertNotReadmitted(String what, Player ai) {
        AssertJUnit.assertFalse(what + ": readmitted", readmit(ai, spell(ai, CARD)));
    }

    // the root's and the sub's targets are the two cards of `two`, one each
    private static void assertTargetsAre(SpellAbility sa, List<Card> two) {
        Card first = sa.getTargets().getFirstTargetedCard();
        Card second = sa.getSubAbility().getTargets().getFirstTargetedCard();
        AssertJUnit.assertTrue("targets " + targets(sa) + ", expected " + two,
                two.contains(first) && two.contains(second) && first != second);
    }

    // after the resolution the card is encoded on a creature of ours (cipher) or in our graveyard
    private static void assertEncodedOrInGraveyard(Player ai, Card host) {
        Card now = ai.getGame().getCardState(host);
        Card on = now.getEncodingCard();
        boolean encoded = now.isInZone(ZoneType.Exile) && on != null && on.isCreature() && ai.equals(on.getController());
        boolean graveyard = now.isInZone(ZoneType.Graveyard) && ai.equals(now.getOwner());
        AssertJUnit.assertTrue(CARD + " is neither encoded on a creature of ours nor in our graveyard: " + now.getZone(),
                encoded || graveyard);
    }

    private static Card tapped(Player ai, String name) {
        Card c = ai.getCardsIn(ZoneType.Battlefield, name).getFirst();
        AssertJUnit.assertTrue("setup: " + name + " is not tapped", c.isTapped());
        return c;
    }

    private static String targets(SpellAbility sa) {
        return sa.getTargets().getTargetCards() + " then " + sa.getSubAbility().getTargets().getTargetCards();
    }

    private static boolean readmit(Player ai, SpellAbility sa) {
        return SpecialCardAi.RemoveDeckFilter.readmit(ai, sa);
    }

    private static List<SpellAbility> sorted(SpellAbility... plays) {
        List<SpellAbility> list = new ArrayList<>(List.of(plays));
        ComputerUtilAbility.sortSpellAbilities(list);
        return list;
    }

    private static SpellAbility spell(Player ai, String name) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (name.equals(c.getName())) {
                SpellAbility sa = c.getFirstSpellAbility();
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no " + name + " in hand");
        return null;
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    private static AiPlayDecision canPlayAndPayFor(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }

    // AiController's walk (chooseSpellAbilitiesToPlayFromList, private) over `plays` as the main-phase search calls it
    // with discovery on: the plays the heuristics approve, the discovered ones added to `extras`
    @SuppressWarnings("unchecked")
    private static List<SpellAbility> walk(Player ai, List<SpellAbility> plays, List<SpellAbility> extras)
            throws ReflectiveOperationException {
        Method m = AiController.class.getDeclaredMethod("chooseSpellAbilitiesToPlayFromList", List.class,
                boolean.class, int.class, List.class);
        m.setAccessible(true);
        return (List<SpellAbility>) m.invoke(brains(ai), new ArrayList<>(plays), true, 4, extras);
    }
}
