package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.ComputerUtilCard;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.simulation.GameSimulator;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Nightmare Unmaking (dead-card batch 5, row 18). "Choose one: exile each creature with power greater than the number of
 * cards in your hand; or each creature with power less than that number." The script's AI:RemoveDeck:All kept it off
 * the heuristics, and under Flat MC the walk (AiController.chooseSpellAbilitiesToPlayFromList) never approved it
 * (isFlatMcOnlyPlay: hinted, no readmit row) nor discovered it (a Charm of ChangeZoneAll is PlayKind.OTHER). The row's
 * G3 readmit case (SpecialCardAi.NightmareUnmaking.readmit) admits the owner's paid hand cast in our own main phase on
 * an empty stack when one mode exiles at least NET_FLOOR more creature value of the opponents' than of ours and ours is
 * at most half of theirs, counting the hand the spell resolves with (without the card itself) and our commander twice;
 * CharmAi's name-gated branch then stores that planned mode, never a random one, and the resolution reuses it. The seat
 * plays the Default profile with Flat MC on, as the stored games do. Red before the fix (the class present, neither the
 * readmit case nor the CharmAi branch): exilesTheirBigCreaturesWithASmallHand, approvedByTheWalk and
 * resolvesThePlannedMode. The rest are guards of the floors, the window and the reach.
 */
public class NightmareUnmakingCastAiTest extends AITest {

    private static final String CARD = "Nightmare Unmaking";
    // the script's two ChangeType params and the plan's floor (SpecialCardAi.NightmareUnmaking's package-private
    // GT, LT and NET_FLOOR, which this package cannot see)
    private static final String GT = "Creature.powerGTX";
    private static final String LT = "Creature.powerLTX";
    private static final int NET_FLOOR = 250;

    @Test
    public void exilesTheirBigCreaturesWithASmallHand() throws ReflectiveOperationException {
        // h = 1 at resolution (the Swamp): the greater mode exiles their Craw Wurm and Serra Angel, spares our Elves
        Player ai = bigBoard();
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertTrue("the row's readmit refused", SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
        AssertJUnit.assertFalse("still a play for the rollouts alone", brains(ai).isFlatMcOnlyPlay(sa));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        List<AbilitySub> chosen = sa.getChosenList();
        AssertJUnit.assertNotNull("no mode stored", chosen);
        AssertJUnit.assertEquals(1, chosen.size());
        AssertJUnit.assertEquals(GT, chosen.get(0).getParam("ChangeType"));
    }

    @Test
    public void approvedByTheWalk() {
        // the decision of record: the walk approves the cast (not only a discovered line), as FlatMcReadmitTest's walk
        Player ai = bigBoard();
        SpellAbility sa = spell(ai, CARD);
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(sa), extras);
        AssertJUnit.assertTrue("the walk did not approve the cast; approved " + approved + ", discovered " + extras,
                approved.contains(sa));
        AssertJUnit.assertFalse("an approved line is not a discovered one as well: " + extras, extras.contains(sa));
    }

    @Test
    public void resolvesThePlannedMode() throws ReflectiveOperationException {
        // the stored chosen list is the resolved mode (PlayerControllerAi reuses sa.getChosenList())
        Player ai = bigBoard();
        Game game = ai.getGame();
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertTrue("the cast was not played", ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        GameSimulator.resolveStack(game, game.getPlayers().get(0));
        AssertJUnit.assertEquals("Craw Wurm not exiled:\n" + gameStateToString(game), 1,
                countCardsWithName(game, "Craw Wurm", ZoneType.Exile));
        AssertJUnit.assertEquals("Serra Angel not exiled:\n" + gameStateToString(game), 1,
                countCardsWithName(game, "Serra Angel", ZoneType.Exile));
        AssertJUnit.assertEquals("our Elves left the battlefield:\n" + gameStateToString(game), 1,
                countCardsWithName(game, "Llanowar Elves"));
    }

    @Test
    public void declinesWhenItHitsUsAsHard() throws ReflectiveOperationException {
        // a guard: our board mirrors theirs (Craw Wurm and Serra Angel each side), so the greater mode exiles as much of
        // ours as of theirs and neither floor passes
        Player ai = setup(1);
        Player opp = ai.getGame().getPlayers().get(0);
        addCard("Craw Wurm", ai);
        addCard("Serra Angel", ai);
        addCard("Craw Wurm", opp);
        addCard("Serra Angel", opp);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.NightmareUnmaking.plan(ai, sa.getHostCard()));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertTrue("a mode was stored: " + sa.getChosenList(),
                sa.getChosenList() == null || sa.getChosenList().isEmpty());
    }

    @Test
    public void countsTheHandWithoutItself() {
        // ours two Hill Giants (3/3), theirs Craw Wurm (6/4) and Serra Angel (4/4 flying, vigilance). With two other
        // cards in hand (h = 2) the greater mode takes all four and fails a floor; with three (h = 3) it spares the Giants
        Player ai = setup(2);
        Player opp = ai.getGame().getPlayers().get(0);
        Card giant1 = addCard("Hill Giant", ai);
        Card giant2 = addCard("Hill Giant", ai);
        Card wurm = addCard("Craw Wurm", opp);
        Card angel = addCard("Serra Angel", opp);
        settle(ai);
        int ours = ComputerUtilCard.evaluateCreature(giant1) + ComputerUtilCard.evaluateCreature(giant2);
        int theirs = ComputerUtilCard.evaluateCreature(wurm) + ComputerUtilCard.evaluateCreature(angel);
        // the preconditions: at h = 2 the trade fails a floor, at h = 3 (ours spared) it clears both
        AssertJUnit.assertFalse("h = 2 clears both floors: ours " + ours + ", theirs " + theirs,
                clearsFloors(theirs, ours));
        AssertJUnit.assertTrue("h = 3 does not clear both floors: theirs " + theirs, clearsFloors(theirs, 0));

        Card host = spell(ai, CARD).getHostCard();
        AssertJUnit.assertEquals(2, SpecialCardAi.NightmareUnmaking.handAtResolution(ai, host));
        AssertJUnit.assertNull(SpecialCardAi.NightmareUnmaking.plan(ai, host));

        addCardToZone("Swamp", ai, ZoneType.Hand);
        AssertJUnit.assertEquals(3, SpecialCardAi.NightmareUnmaking.handAtResolution(ai, host));
        AssertJUnit.assertEquals(GT, SpecialCardAi.NightmareUnmaking.plan(ai, host));
    }

    @Test
    public void refusesAnUnpayableWindowAndDrawsNothing() {
        // G1 in readmit: the board of exilesTheirBigCreaturesWithASmallHand on four Swamps, a mana short of {3}{B}{B}.
        // The plan alone would approve; the row refuses, draws nothing, and the walk approves nothing
        Player ai = bigBoard(4, 0);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertFalse(SpecialCardAi.CommanderCastCeiling.affordable(ai, sa));
        AssertJUnit.assertEquals(GT, SpecialCardAi.NightmareUnmaking.plan(ai, sa.getHostCard()));
        long before = MyRandom.callCount();
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
        AssertJUnit.assertEquals("the refusal drew", before, MyRandom.callCount());
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(sa), extras);
        AssertJUnit.assertFalse("the walk approved an unpayable cast: " + approved, approved.contains(sa));

        // four Islands and one Swamp: the total pays, the {B}{B} shards do not
        Player blue = bigBoard(1, 4);
        SpellAbility bsa = spell(blue, CARD);
        AssertJUnit.assertFalse(SpecialCardAi.CommanderCastCeiling.affordable(blue, bsa));
        AssertJUnit.assertEquals(GT, SpecialCardAi.NightmareUnmaking.plan(blue, bsa.getHostCard()));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(blue, bsa));
    }

    @Test
    public void declinesWhenOursIsMoreThanHalfOfTheirs() {
        // the greater mode's half rule alone: h = 1; ours Craw Wurm and Serra Angel, theirs the same two and two Hill
        // Giants. The net clears NET_FLOOR, but ours is more than half of theirs
        Player ai = setup(1);
        Player opp = ai.getGame().getPlayers().get(0);
        List<Card> mine = List.of(addCard("Craw Wurm", ai), addCard("Serra Angel", ai));
        List<Card> them = List.of(addCard("Craw Wurm", opp), addCard("Serra Angel", opp), addCard("Hill Giant", opp),
                addCard("Hill Giant", opp));
        settle(ai);
        int ours = 0;
        for (Card c : mine) {
            ours += ComputerUtilCard.evaluateCreature(c);
        }
        int theirs = 0;
        for (Card c : them) {
            theirs += ComputerUtilCard.evaluateCreature(c);
        }
        AssertJUnit.assertTrue("the net is under the floor: ours " + ours + ", theirs " + theirs,
                theirs - ours >= NET_FLOOR);
        AssertJUnit.assertTrue("ours is at most half of theirs: ours " + ours + ", theirs " + theirs,
                2 * ours > theirs);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(1, SpecialCardAi.NightmareUnmaking.handAtResolution(ai, sa.getHostCard()));
        AssertJUnit.assertNull(SpecialCardAi.NightmareUnmaking.plan(ai, sa.getHostCard()));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
    }

    @Test
    public void notOnTheOpponentsTurn() {
        Player ai = bigBoard();
        Player opp = ai.getGame().getPlayers().get(0);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, opp);
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, spell(ai, CARD)));
    }

    @Test
    public void ourCommanderCountsDouble() {
        // h = 1; ours a 4/4 commander, theirs two vanilla 5/5s: the unweighted greater-mode trade clears both floors, the
        // commander's double weight fails it
        Player ai = setup(1);
        Player opp = ai.getGame().getPlayers().get(0);
        Card commander = addCard("Rumbling Baloth", ai);
        commander.setCommander(true);
        Card a = addCard("Colossapede", opp);
        Card b = addCard("Colossapede", opp);
        settle(ai);
        int ours = ComputerUtilCard.evaluateCreature(commander);
        int theirs = ComputerUtilCard.evaluateCreature(a) + ComputerUtilCard.evaluateCreature(b);
        AssertJUnit.assertTrue("the unweighted trade fails a floor: ours " + ours + ", theirs " + theirs,
                clearsFloors(theirs, ours));
        AssertJUnit.assertFalse("the weighted trade clears both floors: ours " + ours + ", theirs " + theirs,
                clearsFloors(theirs, 2 * ours));
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.NightmareUnmaking.plan(ai, sa.getHostCard()));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
    }

    @Test
    public void routesTheFreeCopyButNotOtherCasts() {
        // a free alternative-cost copy of the owner's hand cast (copyWithNoManaCost, approved through its original's
        // readmit) takes the card's chooser but is not readmit's key; Izzet Charm and a copied spell keep the stock path
        Player ai = bigBoard();
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertTrue(SpecialCardAi.NightmareUnmaking.isOwnHandCast(ai, sa));
        AssertJUnit.assertTrue(SpecialCardAi.NightmareUnmaking.routes(ai, sa));

        SpellAbility free = sa.copyWithNoManaCost();
        AssertJUnit.assertFalse(SpecialCardAi.NightmareUnmaking.isOwnHandCast(ai, free));
        AssertJUnit.assertTrue(SpecialCardAi.NightmareUnmaking.routes(ai, free));

        SpellAbility copied = sa.copy(ai);
        copied.setCopied(true);
        AssertJUnit.assertFalse(SpecialCardAi.NightmareUnmaking.routes(ai, copied));

        addCardToZone("Izzet Charm", ai, ZoneType.Hand);
        SpellAbility izzet = spell(ai, "Izzet Charm");
        AssertJUnit.assertEquals(ApiType.Charm, izzet.getApi());
        AssertJUnit.assertFalse(SpecialCardAi.NightmareUnmaking.routes(ai, izzet));
    }

    @Test
    public void theScriptsModesCarryTheChangeTypesThePlanNames() {
        // the chooser finds the planned mode by its ChangeType, and the hand count is the script's X: an upstream
        // rewrite of either fails here by name instead of turning the row into a silent decline
        Player ai = setup(1);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(ApiType.Charm, sa.getApi());
        AssertJUnit.assertEquals("Exile1,Exile2", sa.getParam("Choices"));
        Card host = sa.getHostCard();
        AssertJUnit.assertTrue(host.getSVar("Exile1").contains("ChangeType$ " + GT + " "));
        AssertJUnit.assertTrue(host.getSVar("Exile2").contains("ChangeType$ " + LT + " "));
        AssertJUnit.assertEquals("Count$ValidHand Card.YouOwn", host.getSVar("X"));
        AssertJUnit.assertTrue("the hint is gone", ComputerUtilCard.isCardRemAIDeck(host));
    }

    // the trade's two floors as the plan reads them
    private static boolean clearsFloors(int theirs, int ours) {
        return theirs - ours >= NET_FLOOR && 2 * ours <= theirs;
    }

    // the design's first board: our Main 1, 5 Swamps, hand the card and one Swamp; ours Llanowar Elves, theirs Craw
    // Wurm and Serra Angel
    private Player bigBoard() {
        return bigBoard(5, 0);
    }

    // the same board on `swamps` Swamps and `islands` Islands
    private Player bigBoard(int swamps, int islands) {
        Player ai = setup(1, swamps, islands);
        Player opp = ai.getGame().getPlayers().get(0);
        addCard("Llanowar Elves", ai);
        addCard("Craw Wurm", opp);
        addCard("Serra Angel", opp);
        settle(ai);
        return ai;
    }

    // ai: player 1 on the Default profile, Flat MC on for the game and the seat, no AI deadline, in its own Main 1 with
    // five untapped Swamps, the card in hand and `others` Swamps beside it; ten Swamps in each library
    private Player setup(int others) {
        return setup(others, 5, 0);
    }

    // the same seat on `swamps` untapped Swamps and `islands` untapped Islands instead of five Swamps
    private Player setup(int others, int swamps, int islands) {
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = Integer.MAX_VALUE;
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        brains(ai).setUseSimulation(null);
        for (int i = 0; i < swamps; i++) {
            addCard("Swamp", ai);
        }
        for (int i = 0; i < islands; i++) {
            addCard("Island", ai);
        }
        for (int i = 0; i < 10; i++) {
            addCardToZone("Swamp", ai, ZoneType.Library);
            addCardToZone("Swamp", opp, ZoneType.Library);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        for (int i = 0; i < others; i++) {
            addCardToZone("Swamp", ai, ZoneType.Hand);
        }
        settle(ai);
        AssertJUnit.assertTrue("the seat does not play Flat MC", brains(ai).flatMonteCarloActive());
        return ai;
    }

    private static void settle(Player ai) {
        Game game = ai.getGame();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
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

    // the walk (AiController.chooseSpellAbilitiesToPlayFromList, private) over `plays`, as the main-phase search calls it
    // with discovery on: the plays the heuristics approve, the discovered ones added to `extras`
    @SuppressWarnings("unchecked")
    private static List<SpellAbility> walk(Player ai, List<SpellAbility> plays, List<SpellAbility> extras) {
        try {
            Method m = AiController.class.getDeclaredMethod("chooseSpellAbilitiesToPlayFromList", List.class,
                    boolean.class, int.class, List.class);
            m.setAccessible(true);
            return (List<SpellAbility>) m.invoke(brains(ai), new ArrayList<>(plays), true, 4, extras);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
