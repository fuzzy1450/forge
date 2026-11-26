package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Random;

import forge.ai.AITest;
import forge.ai.AiAbilityDecision;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Nuclear Fallout (dead-card batch 5, row 34): {X}{B}{B}, "Each creature gets twice -X/-X until end of turn. Each
 * player gets X rad counters." A root PumpAll of -Y/-Y (Y = twice X) with no IsCurse and no AILogic: PumpAllAi read
 * the unchosen X as 0, judged a 0/0 pump of our own creatures and answered CantPlayAi, and Flat MC discovery refuses
 * any spell with X in its cost, so the card was never cast. SpecialCardAi.NuclearFallout, routed by name from
 * PumpAllAi.checkApiLogic after Toxic Deluge's branch, chooses X: the smallest X whose sweep wins the board by
 * WaveOfReckoning's margin, never our commander, never an X the rad counters (those on us plus X) and the surviving
 * opposing attackers could kill us with or that could deck us, in Main 2 while a creature of ours could attack, with
 * X left null on every decline. Common setup: the AI is player 1 on the Default profile at 20 life, five Swamps,
 * Nuclear Fallout in hand and twenty cards in its library; "board T1" is three Grizzly Bears and a Serra Angel on the
 * opponent's side and no creature on ours. The guards (green before the fix and after) are declinesWhenOurBoardDiesToo
 * and the two neighbour answers (Toxic Deluge, Languish), recorded on the code before the fix.
 */
public class NuclearFalloutCastAiTest extends AITest {

    private static final String CARD = "Nuclear Fallout";

    @Test
    public void choosesTheSmallestWinningX() {
        // red before the fix: CantPlayAi. X=1 kills the Bears, X=2 the Angel too (the larger net), X=3 adds nothing
        Player ai = setup(CARD, 5, 20, PhaseType.MAIN1);
        boardT1(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(sa));
        AssertJUnit.assertEquals(Integer.valueOf(2), sa.getRootAbility().getXManaCostPaid());
    }

    @Test
    public void declinesWhenOurBoardDiesToo() {
        // a guard, green before the fix and after: every X kills our two Bears and our token with their two Bears
        Player ai = setup(CARD, 5, 20, PhaseType.MAIN2);
        boardB(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(sa));
        AssertJUnit.assertNull(sa.getRootAbility().getXManaCostPaid());
    }

    @Test
    public void reservesLifeAgainstSurvivors() {
        // life 7: X=1 leaves the Angel (7 - 1 - 4 < 5), X=2 leaves 5, X=3 leaves 4
        Player ai = setup(CARD, 5, 20, PhaseType.MAIN2);
        ai.setLife(7, null);
        boardT1(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(sa));
        AssertJUnit.assertEquals(Integer.valueOf(2), sa.getRootAbility().getXManaCostPaid());

        Player low = setup(CARD, 5, 20, PhaseType.MAIN2);
        low.setLife(6, null);
        boardT1(low);
        SpellAbility lowSa = spell(low, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(low).canPlaySa(lowSa));
        AssertJUnit.assertNull(lowSa.getRootAbility().getXManaCostPaid());
    }

    @Test
    public void radAlreadyOnUsCapsX() {
        // life 10 with 3 rad: X=2 leaves 10 - 5 = 5; with 4 rad no X leaves 5
        Player ai = setup(CARD, 5, 20, PhaseType.MAIN2);
        ai.setLife(10, null);
        ai.setCounters(CounterEnumType.RAD, 3, ai, false);
        boardT1(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(sa));
        AssertJUnit.assertEquals(Integer.valueOf(2), sa.getRootAbility().getXManaCostPaid());

        Player more = setup(CARD, 5, 20, PhaseType.MAIN2);
        more.setLife(10, null);
        more.setCounters(CounterEnumType.RAD, 4, more, false);
        boardT1(more);
        SpellAbility moreSa = spell(more, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(more).canPlaySa(moreSa));
        AssertJUnit.assertNull(moreSa.getRootAbility().getXManaCostPaid());
    }

    @Test
    public void libraryFloorCapsX() {
        // a library of 8: 2x <= 8 - 5 allows X=1 only; a library of 6 allows none
        Player ai = setup(CARD, 5, 8, PhaseType.MAIN2);
        boardT1(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(sa));
        AssertJUnit.assertEquals(Integer.valueOf(1), sa.getRootAbility().getXManaCostPaid());

        Player thin = setup(CARD, 5, 6, PhaseType.MAIN2);
        boardT1(thin);
        SpellAbility thinSa = spell(thin, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(thin).canPlaySa(thinSa));
        AssertJUnit.assertNull(thinSa.getRootAbility().getXManaCostPaid());
    }

    @Test
    public void mainOneWaitsForOurAttackers() {
        // our untapped, unsick Bears could attack first: the handler's answer in Main 1 is WaitForMain2 with X null
        // (canPlaySa turns every unwilling handler answer into CantPlayAi), and in Main 2 the cast goes with X=2
        Player ai = setup(CARD, 5, 20, PhaseType.MAIN1);
        boardT1(ai);
        addCard("Grizzly Bears", ai).setSickness(false);
        SpellAbility sa = spell(ai, CARD);
        AiAbilityDecision decision = SpellApiToAi.Converter.get(sa).canPlayWithSubs(ai, sa);
        AssertJUnit.assertEquals(AiPlayDecision.WaitForMain2, decision.decision());
        AssertJUnit.assertNull(sa.getRootAbility().getXManaCostPaid());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(sa));
        AssertJUnit.assertNull(sa.getRootAbility().getXManaCostPaid());

        moveToMain2(ai.getGame(), ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(sa));
        AssertJUnit.assertEquals(Integer.valueOf(2), sa.getRootAbility().getXManaCostPaid());
    }

    @Test
    public void neverAnXThatKillsOurCommander() {
        // board T1 beside our Llanowar Elves (1/1) as our commander: it dies at every X >= 1, while the sweep's net,
        // its worth-a-card read and the card counts still pass, so no X is chosen
        Player ai = setup(CARD, 5, 20, PhaseType.MAIN2);
        boardT1(ai);
        Card elves = addCard("Llanowar Elves", ai);
        elves.setCommander(true);
        ai.getGame().getAction().checkStateEffects(true);
        AssertJUnit.assertTrue(elves.isCommander());
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(sa));
        AssertJUnit.assertNull("a decline left an X", sa.getRootAbility().getXManaCostPaid());
    }

    @Test
    public void declineLeavesNoX() throws ReflectiveOperationException {
        // consider called directly (canPlaySa's preamble draws would pollute the count): a decline clears a stale X
        // and draws nothing
        Player ai = setup(CARD, 5, 20, PhaseType.MAIN2);
        boardB(ai);
        SpellAbility sa = spell(ai, CARD);
        sa.getRootAbility().setXManaCostPaid(3);
        long before = MyRandom.callCount();
        AiAbilityDecision decision = consider(ai, sa);
        AssertJUnit.assertEquals("the decline drew", before, MyRandom.callCount());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, decision.decision());
        AssertJUnit.assertNull(sa.getRootAbility().getXManaCostPaid());
    }

    @Test
    public void approvedXReachesResolution() {
        // the approved X is the one paid and resolved: every opposing creature dies to -4/-4, two rad counters each
        Player ai = setup(CARD, 5, 20, PhaseType.MAIN2);
        Player opponent = boardT1(ai);
        Game game = ai.getGame();
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(sa));
        AssertJUnit.assertEquals(Integer.valueOf(2), sa.getRootAbility().getXManaCostPaid());
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        playUntilStackClear(game);
        game.getAction().checkStateEffects(true); // the state-based deaths of the 0-toughness creatures
        final String state = gameStateToString(game);
        AssertJUnit.assertTrue("the stack did not clear:\n" + state, game.getStack().isEmpty());
        AssertJUnit.assertEquals("rad on us:\n" + state, 2, ai.getCounters(CounterEnumType.RAD));
        AssertJUnit.assertEquals("rad on them:\n" + state, 2, opponent.getCounters(CounterEnumType.RAD));
        AssertJUnit.assertEquals(state, 3, countIn(opponent, "Grizzly Bears", ZoneType.Graveyard));
        AssertJUnit.assertEquals(state, 1, countIn(opponent, "Serra Angel", ZoneType.Graveyard));
        AssertJUnit.assertEquals(state, 1, countIn(ai, CARD, ZoneType.Graveyard));
    }

    @Test
    public void theAiChoosesFallout() {
        Player ai = setup(CARD, 5, 20, PhaseType.MAIN2);
        boardT1(ai);
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("the AI chose nothing", plays);
        SpellAbility fallout = null;
        for (SpellAbility p : plays) {
            if (p.getHostCard() != null && CARD.equals(p.getHostCard().getName())) {
                fallout = p;
            }
        }
        AssertJUnit.assertNotNull("the AI did not choose " + CARD + ": " + plays, fallout);
        AssertJUnit.assertEquals(Integer.valueOf(2), fallout.getRootAbility().getXManaCostPaid());
    }

    @Test
    public void toxicDelugeKeepsItsAnswer() {
        // a guard: the answer recorded on the code before the fix, Toxic Deluge with three Swamps on board T1
        Player ai = setup("Toxic Deluge", 3, 20, PhaseType.MAIN2);
        boardT1(ai);
        SpellAbility sa = spell(ai, "Toxic Deluge");
        AiPlayDecision decision = brains(ai).canPlaySa(sa);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, decision);
        AssertJUnit.assertEquals(Integer.valueOf(4), sa.getRootAbility().getXManaCostPaid());
    }

    @Test
    public void languishKeepsTheStockCursePath() {
        // a guard: the answer recorded on the code before the fix, Languish (IsCurse) with five Swamps on board T1
        Player ai = setup("Languish", 5, 20, PhaseType.MAIN2);
        boardT1(ai);
        SpellAbility sa = spell(ai, "Languish");
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(sa));
        AssertJUnit.assertNull(sa.getRootAbility().getXManaCostPaid());
    }

    @Test
    public void theScriptsShapeHolds() {
        // the shape SpecialCardAi.NuclearFallout binds to: a script rewrite fails here by name, not silently
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility root = createCard(CARD, p).getFirstSpellAbility();
        AssertJUnit.assertEquals(ApiType.PumpAll, root.getApi());
        AssertJUnit.assertEquals("Creature", root.getParam("ValidCards"));
        AssertJUnit.assertEquals("-Y", root.getParam("NumAtt"));
        AssertJUnit.assertEquals("-Y", root.getParam("NumDef"));
        AssertJUnit.assertEquals("SVar$X/Twice", root.getSVar("Y"));
        AssertJUnit.assertEquals("Count$xPaid", root.getSVar("X"));
        AssertJUnit.assertFalse(root.isCurse());
        AbilitySub sub = root.getSubAbility();
        AssertJUnit.assertNotNull(sub);
        AssertJUnit.assertEquals(ApiType.Radiation, sub.getApi());
        AssertJUnit.assertEquals("X", sub.getParam("Num"));
        AssertJUnit.assertEquals("Player", sub.getParam("Defined"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(root) instanceof PumpAllAi);
    }

    // ai: player 1 on the Default profile at 20 life, `swamps` untapped Swamps, `library` cards in its library, `card`
    // in hand, in its own `phase`
    private Player setup(String card, int swamps, int library, PhaseType phase) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        ai.setLife(20, null);
        for (int i = 0; i < swamps; i++) {
            addCard("Swamp", ai);
        }
        fillLibrary(ai, library);
        addCardToZone(card, ai, ZoneType.Hand);
        if (phase == PhaseType.MAIN2) {
            moveToMain2(game, ai);
        } else {
            game.getPhaseHandler().devModeSet(phase, ai);
            game.getAction().checkStateEffects(true);
        }
        return ai;
    }

    // board T1: three Grizzly Bears and a Serra Angel on the opponent's side
    private Player boardT1(Player ai) {
        Player opponent = ai.getGame().getPlayers().get(0);
        addCards("Grizzly Bears", 3, opponent);
        addCard("Serra Angel", opponent);
        ai.getGame().getAction().checkStateEffects(true);
        return opponent;
    }

    // test (b)'s board: our two Grizzly Bears and a 1/1 Soldier token against their two Grizzly Bears
    private void boardB(Player ai) {
        Player opponent = ai.getGame().getPlayers().get(0);
        addCards("Grizzly Bears", 2, ai);
        addToken("w_1_1_soldier", ai);
        addCards("Grizzly Bears", 2, opponent);
        ai.getGame().getAction().checkStateEffects(true);
    }

    private static int countIn(Player p, String name, ZoneType zone) {
        int n = 0;
        for (Card c : p.getCardsIn(zone)) {
            if (name.equals(c.getName())) {
                n++;
            }
        }
        return n;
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

    // SpecialCardAi.NuclearFallout.consider, looked up by name so the class compiles before the fix (red: no class)
    private static AiAbilityDecision consider(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        Class<?> rule = Class.forName("forge.ai.SpecialCardAi$NuclearFallout");
        Method m = rule.getMethod("consider", Player.class, SpellAbility.class);
        return (AiAbilityDecision) m.invoke(null, ai, sa);
    }
}
