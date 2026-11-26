package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiAbilityDecision;
import forge.ai.AiCardMemory;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.simulation.FlatMcSeat;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Immoral Bargain (dead-card batch 5, row 46; Witherbloom Pestilence). "As an additional cost to cast this spell,
 * sacrifice X creatures. Destroy X target nonland permanents." The script keeps AI:RemoveDeck:All, so a Flat MC seat's
 * walk never approved the cast (AiController.isFlatMcOnlyPlay: hinted, no readmit row), and discovery refuses it (an X
 * cost part, FlatMonteCarloPicker.isDiscoverable). The fix: a G3 readmit row in our own main phase when the plan of
 * SpecialCardAi.ImmoralBargain has X >= 1 (each sacrifice, a token or a cheap body and never the commander, paired
 * with an opposing nonland permanent worth clearly more), DestroyAi's route that writes the plan's X and targets, the
 * plan's fodder chosen at payment, and the name added to canPlayAndPayFor's X reset. The seat is player 1 on the
 * Default profile, a full Flat MC seat (the default word), in its own Main 1 with the AI deadline off.
 * Red before the fix: tradesTwoPestsForTheirTwoBestPermanents, theWalkApprovesTheBargain, stopsAtTheFirstBadPair and
 * neverTheCommander; stopsWhereTheMarginFails (added in the fix round) pins the margin alone. Guards: noFodderNoCast,
 * keepsTheBlockersItNeeds and waitsOnHeldMana (their decision held before the fix, red before only on their X clause),
 * readmitDrawsNothing and eliminateTheCompetitionUnchanged (its values recorded on the code before the fix).
 */
public class ImmoralBargainCastAiTest extends AITest {

    private static final String CARD = "Immoral Bargain";
    private static final String PEST = "bg_1_1_pest_lifegain";

    @Test
    public void tradesTwoPestsForTheirTwoBestPermanents() throws ReflectiveOperationException {
        // red before: hinted with no readmit row (isFlatMcOnlyPlay true), and the stock answer is the maximal X with
        // the stock targets, not this plan
        Player ai = tradeBoard(true);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertFalse("the Bargain is still only a play for the rollouts", brains(ai).isFlatMcOnlyPlay(sa));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertEquals(Integer.valueOf(2), sa.getXManaCostPaid());
        AssertJUnit.assertEquals(2, sa.getTargets().size());
        AssertJUnit.assertTrue(sa.getTargets().contains(theirs(ai, "Serra Angel")));
        AssertJUnit.assertTrue(sa.getTargets().contains(theirs(ai, "Phyrexian Arena")));
        CardCollection sacrificed = ComputerUtil.chooseSacrificeType(ai, "Creature", sa, null, false, 2, null);
        AssertJUnit.assertNotNull(sacrificed);
        AssertJUnit.assertEquals(2, sacrificed.size());
        for (Card c : sacrificed) {
            AssertJUnit.assertEquals("sacrificed " + c, "Pest Token", c.getName());
        }
        AssertJUnit.assertFalse(sacrificed.contains(ours(ai, "Craw Wurm")));
    }

    @Test
    public void theWalkApprovesTheBargain() throws ReflectiveOperationException {
        // red before: the walk sent the hinted play to discovery only (isFlatMcOnlyPlay), which refuses an X cost part
        Player ai = tradeBoard(true);
        SpellAbility cast = spell(ai, CARD);
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(cast), extras);
        AssertJUnit.assertTrue("the walk does not approve the cast; approved " + approved + ", discovered " + extras,
                approved.contains(cast));
    }

    @Test
    public void noFodderNoCast() throws ReflectiveOperationException {
        // guard: a Craw Wurm is no fodder, so there is no plan
        Player ai = setup();
        Player opp = opponent(ai);
        addCard("Craw Wurm", ai);
        addCard("Serra Angel", opp);
        addCard("Phyrexian Arena", opp);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertTrue(brains(ai).isFlatMcOnlyPlay(sa));
        AssertJUnit.assertFalse(AiPlayDecision.WillPlay == canPlayAndPayFor(ai, sa));
        AssertJUnit.assertNull("a decline left an X: " + sa.getXManaCostPaid(), sa.getXManaCostPaid());
        AssertJUnit.assertEquals(0, sa.getTargets().size());
    }

    @Test
    public void stopsAtTheFirstBadPair() throws ReflectiveOperationException {
        // red before: the Saproling is not worth a sacrifice, so X stops at 1 (Serra Angel for a Pest). Two Pests of
        // ours, so the bad pair is all that stops X: the second Pest against the Saproling fails both the floor and
        // the margin, and without that break X would be 2
        Player ai = setup();
        Player opp = opponent(ai);
        addTokens(PEST, 2, ai);
        addCard("Serra Angel", opp);
        addToken("g_1_1_saproling", opp);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertEquals(Integer.valueOf(1), sa.getXManaCostPaid());
        AssertJUnit.assertEquals(1, sa.getTargets().size());
        AssertJUnit.assertTrue(sa.getTargets().contains(theirs(ai, "Serra Angel")));
    }

    @Test
    public void stopsWhereTheMarginFails() throws ReflectiveOperationException {
        // the second pair passes the floor and fails only the margin: a Savannah Lions (fodder, under the ceiling)
        // against Phyrexian Arena (60 + 40 x 3 = 180, under the Lions' value + 60), so X stops at 1
        Player ai = setup();
        Player opp = opponent(ai);
        addToken(PEST, ai);
        addCard("Savannah Lions", ai);
        addCard("Serra Angel", opp);
        addCard("Phyrexian Arena", opp);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertEquals(Integer.valueOf(1), sa.getXManaCostPaid());
        AssertJUnit.assertEquals(1, sa.getTargets().size());
        AssertJUnit.assertTrue(sa.getTargets().contains(theirs(ai, "Serra Angel")));
    }

    @Test
    public void neverTheCommander() throws ReflectiveOperationException {
        // red before: our commander, a Savannah Lions (under the fodder ceiling), is never fodder: X = 1 and the Pest is
        // the sacrifice. Without the exclusion X would be 2, the commander paid for the second Serra Angel
        Player ai = setup();
        Player opp = opponent(ai);
        addToken(PEST, ai);
        Card commander = addCard("Savannah Lions", ai);
        commander.setCommander(true);
        addCards("Serra Angel", 2, opp);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertEquals(Integer.valueOf(1), sa.getXManaCostPaid());
        AssertJUnit.assertEquals(1, sa.getTargets().size());
        AssertJUnit.assertEquals("Serra Angel", sa.getTargets().getFirstTargetedCard().getName());
        CardCollection sacrificed = ComputerUtil.chooseSacrificeType(ai, "Creature", sa, null, false, 1, null);
        AssertJUnit.assertNotNull(sacrificed);
        AssertJUnit.assertEquals(1, sacrificed.size());
        AssertJUnit.assertEquals("Pest Token", sacrificed.get(0).getName());
        AssertJUnit.assertFalse("the commander was sacrificed", sacrificed.contains(commander));
    }

    @Test
    public void keepsTheBlockersItNeeds() throws ReflectiveOperationException {
        // guard (A4): at 5 life, the three Grizzly Bears the plan leaves would deal 6 unblocked, and the two Pests it
        // would sacrifice are our untapped blockers: no plan
        Player ai = setup();
        Player opp = opponent(ai);
        ai.setLife(5, null);
        addTokens(PEST, 2, ai);
        addCards("Grizzly Bears", 3, opp);
        addCard("Phyrexian Arena", opp);
        addCard("Rhystic Study", opp);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertTrue(brains(ai).isFlatMcOnlyPlay(sa));
        AssertJUnit.assertFalse(AiPlayDecision.WillPlay == canPlayAndPayFor(ai, sa));
        AssertJUnit.assertNull("a decline left an X: " + sa.getXManaCostPaid(), sa.getXManaCostPaid());
        AssertJUnit.assertEquals(0, sa.getTargets().size());
    }

    @Test
    public void waitsOnHeldMana() throws ReflectiveOperationException {
        // guard (A3): a live reservation for the next spell keeps the readmit and consider shut alike
        Player ai = tradeBoard(true);
        AiCardMemory.rememberCard(ai, ours(ai, "Swamp"), AiCardMemory.MemorySet.HELD_MANA_SOURCES_FOR_NEXT_SPELL);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertTrue(brains(ai).isFlatMcOnlyPlay(sa));
        AssertJUnit.assertFalse(AiPlayDecision.WillPlay == canPlayAndPayFor(ai, sa));
        AssertJUnit.assertNull("a decline left an X: " + sa.getXManaCostPaid(), sa.getXManaCostPaid());
        AssertJUnit.assertEquals(0, sa.getTargets().size());
    }

    @Test
    public void readmitDrawsNothing() {
        // guard (A2): an opposing regenerator and an opposing creature with a mana pump are read, never test-paid
        Player ai = tradeBoard(false);
        Player opp = opponent(ai);
        addCard("River Boa", opp);
        addCard("Shivan Dragon", opp);
        addCard("Forest", opp);
        addCard("Mountain", opp);
        addCardToZone(CARD, ai, ZoneType.Hand);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        long before = MyRandom.callCount();
        brains(ai).isFlatMcOnlyPlay(sa);
        AssertJUnit.assertEquals("the readmit drew", before, MyRandom.callCount());
    }

    @Test
    public void refusesAnUnpayableWindowAndDrawsNothing() {
        // the trade board's creatures on lands that cannot pay {1}{B}{G}: Swamp and Forest (two mana), and three
        // Swamps (no green). G1 shuts the readmit and consider before the plan, so the Bargain stays a play for the
        // rollouts, and the readmit's refusal draws nothing (canPayCost's isManaSourceReserved roll is never reached)
        for (String[] lands : new String[][] {{"Swamp", "Forest"}, {"Swamp", "Swamp", "Swamp"}}) {
            String board = String.join(", ", lands);
            Player ai = setup(true, lands);
            Player opp = opponent(ai);
            addTokens(PEST, 2, ai);
            addCard("Craw Wurm", ai);
            addCard("Serra Angel", opp);
            addCard("Phyrexian Arena", opp);
            settle(ai);
            SpellAbility sa = spell(ai, CARD);
            AssertJUnit.assertFalse(board + ": G1 calls the window payable",
                    SpecialCardAi.CommanderCastCeiling.affordable(ai, sa));
            long before = MyRandom.callCount();
            AssertJUnit.assertTrue(board + ": the unpayable Bargain was readmitted", brains(ai).isFlatMcOnlyPlay(sa));
            AssertJUnit.assertEquals(board + ": the readmit drew", before, MyRandom.callCount());
            AiAbilityDecision d = SpecialCardAi.ImmoralBargain.consider(ai, sa,
                    new AiAbilityDecision(0, AiPlayDecision.CantPlayAi));
            AssertJUnit.assertEquals(board, AiPlayDecision.CantPlayAi, d.decision());
            AssertJUnit.assertNull(board + ": a decline left an X: " + sa.getXManaCostPaid(), sa.getXManaCostPaid());
            AssertJUnit.assertEquals(board, 0, sa.getTargets().size());
        }
    }

    @Test
    public void eliminateTheCompetitionUnchanged() throws ReflectiveOperationException {
        // neighbour: the twin's stock answer on the trade board, its values recorded on the code before the fix
        Player ai = tradeBoard(false);
        addCard("Swamp", ai);
        addCard("Swamp", ai);
        addCardToZone("Eliminate the Competition", ai, ZoneType.Hand);
        settle(ai);
        SpellAbility sa = spell(ai, "Eliminate the Competition");
        AiPlayDecision decision = canPlayAndPayFor(ai, sa);
        Integer x = sa.getXManaCostPaid();
        String targets = String.valueOf(sa.getTargets().getTargetCards());
        List<String> sacrificed = new ArrayList<>();
        if (x != null) {
            for (Card c : ComputerUtil.chooseSacrificeType(ai, "Creature", sa, null, false, x, null)) {
                sacrificed.add(c.getName());
            }
        }
        // recorded before this row's fix, at b20ece567e9 (the stock DestroyAi declines with setMaxXValue's X kept, no target left)
        AssertJUnit.assertEquals("CantPlayAi | 2 | [] | [Pest Token, Pest Token]",
                decision + " | " + x + " | " + targets + " | " + sacrificed);
    }

    // ai: player 1 on the Default profile, a full Flat MC seat with the AI deadline off, in its own Main 1, Swamp,
    // Forest and Swamp untapped; both players at 20
    private Player setup() {
        return setup(true);
    }

    private Player setup(boolean bargain) {
        return setup(bargain, "Swamp", "Forest", "Swamp");
    }

    // setup's seat with `lands` untapped in place of Swamp, Forest and Swamp
    private Player setup(boolean bargain, String... lands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        AiController brain = brains(ai);
        brain.setUseSimulation(null);
        brain.setFlatMonteCarloOverride(true);
        brain.setFlatMcSeat(FlatMcSeat.parse("default"));
        game.AI_TIMEOUT = Integer.MAX_VALUE;
        game.AI_CAN_USE_TIMEOUT = false;
        fillLibrary(ai, 10);
        fillLibrary(opponent(ai), 10);
        for (String land : lands) {
            addCard(land, ai);
        }
        if (bargain) {
            addCardToZone(CARD, ai, ZoneType.Hand);
        }
        return ai;
    }

    // the trade board: ours two Pest tokens and a Craw Wurm, theirs Serra Angel and Phyrexian Arena; `settled` puts the
    // Bargain in hand and the seat in its Main 1 with the statics applied (a caller passing false fills the hand and
    // settles itself)
    private Player tradeBoard(boolean settled) {
        Player ai = setup(settled);
        Player opp = opponent(ai);
        addTokens(PEST, 2, ai);
        addCard("Craw Wurm", ai);
        addCard("Serra Angel", opp);
        addCard("Phyrexian Arena", opp);
        if (settled) {
            settle(ai);
        }
        return ai;
    }

    private void settle(Player ai) {
        Game game = ai.getGame();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertTrue("a full seat plays Flat MC", brains(ai).flatMonteCarloActive());
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    private static Card ours(Player ai, String name) {
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (name.equals(c.getName())) {
                return c;
            }
        }
        AssertJUnit.fail("no " + name + " of ours");
        return null;
    }

    private static Card theirs(Player ai, String name) {
        return ours(opponent(ai), name);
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
