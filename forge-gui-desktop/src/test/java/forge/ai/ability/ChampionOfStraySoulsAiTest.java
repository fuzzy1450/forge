package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.simulation.GameSimulator;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Champion of Stray Souls (dead-card batch 5, row 36). "{3}{B}{B}, {T}, Sacrifice X other creatures: Return X target
 * creature cards from your graveyard to the battlefield." ({4}{B}{B} 4/4, AI:RemoveDeck:All.) Under Flat MC a hinted card
 * with no RemoveDeckFilter.readmit row is a rollouts-only play (AiController.isFlatMcOnlyPlay), and neither the 4/4 (a
 * creature, no broad discovery) nor the activation (an X cost) is ever discovered, so the owner never cast it. Behind the
 * filter the stock activation sizes X by setMaxXValue, refuses fewer than three targets (AIMinTgts$ 3) and pays through
 * getCardPreference's AIPreference block (SacCost$Creature.token,Creature.cmcLE3), which takes a commander of mana value
 * 3. The fix is SpecialCardAi.ChampionOfStraySouls: a readmit row for the owner's hand cast in our Main 2 and for the
 * activation at the end step of the opponent right before our turn while a plan exists (fodder worth less than what it
 * brings back), a ChangeZoneAi route that sets X and the X targets from that plan, a willPayCosts override that judges
 * the cost by the plan, and a payment hook in ComputerUtil.chooseSacrificeType that pays with the planned fodder.
 * Everything here goes through the stock entries (isFlatMcOnlyPlay, the readmit switch, canPlayAndPayFor,
 * handlePlayingSpellAbility, chooseSacrificeType), so the class compiles and runs on the code before the fix. The
 * refusals under Grafdigger's Cage, for a worse return and on our own turn are green before the fix on their walk line
 * (the filter kept the play rollouts-only) and red on their decision line: the stock evaluation the walk runs behind the
 * filter approved each of those boards. Guards, green before the fix and after: the Diabolic Intent and Chatterfang
 * neighbours, pinned at HEAD's answers.
 */
public class ChampionOfStraySoulsAiTest extends AITest {

    private static final String CARD = "Champion of Stray Souls";
    private static final String ZOMBIE = "b_2_2_zombie";

    @Test
    public void castsInMainTwo() throws ReflectiveOperationException {
        // red before the fix: no readmit row, so the cast is a rollouts-only play and the walk never approves it
        Player ai = setup();
        addCards("Swamp", 6, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(ai.getGame(), ai);
        SpellAbility cast = spell(ai, CARD);
        AssertJUnit.assertFalse("the cast is still a rollouts-only play", brains(ai).isFlatMcOnlyPlay(cast));
        AssertJUnit.assertTrue(SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, cast));
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(cast), extras);
        AssertJUnit.assertTrue("the walk did not approve the cast; approved " + approved + ", discovered " + extras,
                approved.contains(cast));
    }

    @Test
    public void tradesTwoTokensForTwoBetterCreaturesAtTheOpponentsEndStep() throws ReflectiveOperationException {
        // red before the fix: the filter (no readmit row), and stock refused fewer than three targets (AIMinTgts$ 3)
        Player ai = setup();
        Game game = ai.getGame();
        Player opp = game.getPlayers().get(0);
        Card champion = championWithSwamps(ai);
        List<Card> tokens = addTokens(ZOMBIE, 2, ai);
        Card angel = addCardToZone("Serra Angel", ai, ZoneType.Graveyard);
        Card wurm = addCardToZone("Craw Wurm", ai, ZoneType.Graveyard);
        addCardToZone("Llanowar Elves", ai, ZoneType.Graveyard);
        atOpponentsEndStep(ai);
        SpellAbility act = reanimate(ai, champion);
        AssertJUnit.assertFalse("the activation is still a rollouts-only play", brains(ai).isFlatMcOnlyPlay(act));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, act));
        AssertJUnit.assertEquals(Integer.valueOf(2), act.getXManaCostPaid());
        AssertJUnit.assertEquals(Set.of(angel, wurm), new HashSet<>(act.getTargets().getTargetCards()));
        AssertJUnit.assertTrue("the activation was not played", ComputerUtil.handlePlayingSpellAbility(ai, act, null));
        GameSimulator.resolveStack(game, opp);
        AssertJUnit.assertEquals("Craw Wurm not returned:\n" + gameStateToString(game), 1,
                countCardsWithName(game, "Craw Wurm"));
        AssertJUnit.assertEquals("Serra Angel not returned:\n" + gameStateToString(game), 1,
                countCardsWithName(game, "Serra Angel"));
        for (Card t : tokens) {
            AssertJUnit.assertFalse("a token stayed:\n" + gameStateToString(game), t.isInPlay());
        }
        AssertJUnit.assertEquals("Llanowar Elves left the graveyard:\n" + gameStateToString(game), 1,
                countCardsWithName(game, "Llanowar Elves", ZoneType.Graveyard));
    }

    @Test
    public void paysWithThePlannedFodderNotTheCommander() {
        // red before the fix: the payment asked getCardPreference, whose AIPreference block (token, then cmcLE3) takes
        // the token and Anje Falkenrath, our commander. The plan's X and targets are set by hand, so the payment alone
        // is under test
        Player ai = setup();
        Game game = ai.getGame();
        Card champion = championWithSwamps(ai);
        Card anje = addCard("Anje Falkenrath", ai);
        anje.setCommander(true);
        Card token = addToken(ZOMBIE, ai);
        addCard("Fomori Nomad", ai);
        Card akroma = addCardToZone("Akroma, Angel of Wrath", ai, ZoneType.Graveyard);
        Card sphinx = addCardToZone("Sphinx of the Steel Wind", ai, ZoneType.Graveyard);
        atOpponentsEndStep(ai);
        SpellAbility act = reanimate(ai, champion);
        act.setXManaCostPaid(2);
        act.getTargets().add(akroma);
        act.getTargets().add(sphinx);
        AssertJUnit.assertTrue("the activation was not played", ComputerUtil.handlePlayingSpellAbility(ai, act, null));
        AssertJUnit.assertTrue("our commander was sacrificed:\n" + gameStateToString(game), anje.isInPlay());
        AssertJUnit.assertFalse("the token stayed:\n" + gameStateToString(game), token.isInPlay());
        AssertJUnit.assertEquals("Fomori Nomad not sacrificed:\n" + gameStateToString(game), 0,
                countCardsWithName(game, "Fomori Nomad"));
        AssertJUnit.assertEquals(1, countCardsWithName(game, "Fomori Nomad", ZoneType.Graveyard));
    }

    @Test
    public void noCloudthresherReturnOverOurOwnFlier() throws ReflectiveOperationException {
        // red before the fix (no WillPlay at all). Cloudthresher's enters trigger would kill our Wind Drake, the opponent
        // has no flier: checkETBEffects refuses it (DamageAllAi), so the one target is Craw Wurm, paid with the token
        Player ai = setup();
        Card champion = championWithSwamps(ai);
        addCard("Wind Drake", ai);
        addToken(ZOMBIE, ai);
        Card thresher = addCardToZone("Cloudthresher", ai, ZoneType.Graveyard);
        Card wurm = addCardToZone("Craw Wurm", ai, ZoneType.Graveyard);
        atOpponentsEndStep(ai);
        SpellAbility act = reanimate(ai, champion);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, act));
        AssertJUnit.assertEquals(Integer.valueOf(1), act.getXManaCostPaid());
        AssertJUnit.assertEquals(List.of(wurm), new ArrayList<>(act.getTargets().getTargetCards()));
        AssertJUnit.assertFalse(act.getTargets().getTargetCards().contains(thresher));
    }

    @Test
    public void refusedUnderGrafdiggersCage() throws ReflectiveOperationException {
        // a guard: test b's board and an opposing Grafdigger's Cage, which prevents every return after the fodder is paid
        Player ai = setup();
        Player opp = ai.getGame().getPlayers().get(0);
        Card champion = championWithSwamps(ai);
        addTokens(ZOMBIE, 2, ai);
        addCardToZone("Serra Angel", ai, ZoneType.Graveyard);
        addCardToZone("Craw Wurm", ai, ZoneType.Graveyard);
        addCardToZone("Llanowar Elves", ai, ZoneType.Graveyard);
        addCard("Grafdigger's Cage", opp);
        atOpponentsEndStep(ai);
        SpellAbility act = reanimate(ai, champion);
        AssertJUnit.assertTrue(brains(ai).isFlatMcOnlyPlay(act));
        notApprovedByTheWalk(ai, act);
        AiPlayDecision decision = canPlayAndPayFor(ai, act);
        AssertJUnit.assertTrue("an activation under the Cage: " + decision, decision != AiPlayDecision.WillPlay);
    }

    @Test
    public void neverTargetsACreatureThatLeavesAtEndOfTurn() throws ReflectiveOperationException {
        // red before the fix: Ball Lightning (EndOfTurnLeavePlay) is never a target. Two tokens, so stock (X = 2 by
        // setMaxXValue) returns both cards, the Ball Lightning that is gone at the next end step included
        Player ai = setup();
        Card champion = championWithSwamps(ai);
        addTokens(ZOMBIE, 2, ai);
        Card ball = addCardToZone("Ball Lightning", ai, ZoneType.Graveyard);
        Card wurm = addCardToZone("Craw Wurm", ai, ZoneType.Graveyard);
        atOpponentsEndStep(ai);
        SpellAbility act = reanimate(ai, champion);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, act));
        AssertJUnit.assertEquals(List.of(wurm), new ArrayList<>(act.getTargets().getTargetCards()));
        AssertJUnit.assertEquals(Integer.valueOf(1), act.getXManaCostPaid());
        AssertJUnit.assertFalse(act.getTargets().getTargetCards().contains(ball));
    }

    @Test
    public void noTradeOfAGoodCreatureForAWorseOne() throws ReflectiveOperationException {
        // a guard: our only other creature is a nontoken 4/4, the graveyard holds a 2/2
        Player ai = setup();
        Card champion = championWithSwamps(ai);
        addCard("Fomori Nomad", ai);
        addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        atOpponentsEndStep(ai);
        SpellAbility act = reanimate(ai, champion);
        AssertJUnit.assertTrue(brains(ai).isFlatMcOnlyPlay(act));
        notApprovedByTheWalk(ai, act);
        AiPlayDecision decision = canPlayAndPayFor(ai, act);
        AssertJUnit.assertTrue("a 4/4 given for a 2/2: " + decision, decision != AiPlayDecision.WillPlay);
    }

    @Test
    public void noActivationOnOurOwnTurn() throws ReflectiveOperationException {
        // a guard: test b's board in our Main 1 and in our Main 2
        for (PhaseType phase : List.of(PhaseType.MAIN1, PhaseType.MAIN2)) {
            Player ai = setup();
            Card champion = championWithSwamps(ai);
            addTokens(ZOMBIE, 2, ai);
            addCardToZone("Serra Angel", ai, ZoneType.Graveyard);
            addCardToZone("Craw Wurm", ai, ZoneType.Graveyard);
            addCardToZone("Llanowar Elves", ai, ZoneType.Graveyard);
            ai.getGame().getPhaseHandler().devModeSet(phase, ai);
            ai.getGame().getAction().checkStateEffects(true);
            SpellAbility act = reanimate(ai, champion);
            AssertJUnit.assertTrue("rollouts-only in " + phase, brains(ai).isFlatMcOnlyPlay(act));
            notApprovedByTheWalk(ai, act);
            AiPlayDecision decision = canPlayAndPayFor(ai, act);
            AssertJUnit.assertTrue("an activation in our " + phase + ": " + decision,
                    decision != AiPlayDecision.WillPlay);
        }
    }

    @Test
    public void diabolicIntentKeepsItsDecision() throws ReflectiveOperationException {
        // a neighbour, as at HEAD: Diabolic Intent (Sac<1/Creature>, a ChangeZone from the library) in our Main 2
        Player ai = setup();
        addCards("Swamp", 2, ai);
        Card bears = addCard("Grizzly Bears", ai);
        addCardToZone("Diabolic Intent", ai, ZoneType.Hand);
        fillLibrary(ai, 5);
        moveToMain2(ai.getGame(), ai);
        SpellAbility intent = spell(ai, "Diabolic Intent");
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, intent));
        CardCollection paid = ComputerUtil.chooseSacrificeType(ai, "Creature", intent, null, false, 1, null);
        AssertJUnit.assertNotNull(paid);
        AssertJUnit.assertEquals(List.of(bears), new ArrayList<>(paid));
    }

    @Test
    public void chatterfangKeepsItsDecision() throws ReflectiveOperationException {
        // a neighbour, as at HEAD: Chatterfang's {B}, Sac<X/Squirrel> pump at an opposing Grizzly Bears
        Player ai = setup();
        Player opp = ai.getGame().getPlayers().get(0);
        addCard("Swamp", ai);
        Card chatterfang = addCard("Chatterfang, Squirrel General", ai);
        chatterfang.setSickness(false);
        List<Card> squirrels = addTokens("g_1_1_squirrel", 2, ai);
        addCard("Grizzly Bears", opp);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        ai.getGame().getAction().checkStateEffects(true);
        SpellAbility pump = null;
        for (SpellAbility sa : chatterfang.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.Pump) {
                pump = sa;
            }
        }
        AssertJUnit.assertNotNull(pump);
        pump.setActivatingPlayer(ai);
        AiPlayDecision decision = canPlayAndPayFor(ai, pump);
        AssertJUnit.assertEquals("Chatterfang's pump: " + decision + " X " + pump.getXManaCostPaid(),
                AiPlayDecision.CantPlayAi, decision);
        CardCollection paid = ComputerUtil.chooseSacrificeType(ai, "Squirrel", pump, null, false, 2, null);
        AssertJUnit.assertNotNull(paid);
        AssertJUnit.assertEquals(new HashSet<>(squirrels), new HashSet<>(paid));
    }

    // ai: player 1 on the Default profile, Flat MC on
    private Player setup() {
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        AssertJUnit.assertTrue("Flat MC is off for the seat", brains(ai).flatMonteCarloActive());
        return ai;
    }

    // our untapped, unsick Champion and five Swamps for {3}{B}{B}
    private Card championWithSwamps(Player ai) {
        addCards("Swamp", 5, ai);
        Card champion = addCard(CARD, ai);
        champion.setSickness(false);
        return champion;
    }

    // the end step of the opponent whose turn comes right before ours, empty stack
    private void atOpponentsEndStep(Player ai) {
        Game game = ai.getGame();
        Player opp = game.getPlayers().get(0);
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opp);
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertEquals(ai, game.getPhaseHandler().getNextTurn());
        AssertJUnit.assertTrue(game.getStack().isEmpty());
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

    // the Champion's graveyard -> battlefield activation, stamped with its controller
    private static SpellAbility reanimate(Player ai, Card champion) {
        for (SpellAbility sa : champion.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.ChangeZone
                    && "Battlefield".equals(sa.getParam("Destination"))) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no reanimation on " + champion);
        return null;
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    private static AiPlayDecision canPlayAndPayFor(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        // the entry the playable list uses (private): canPlayFromHost for a spell, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }

    // the walk keeps the play off the approved list (it judges it all the same, then the filter keeps it rollouts-only)
    private static void notApprovedByTheWalk(Player ai, SpellAbility act) throws ReflectiveOperationException {
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(act), extras);
        AssertJUnit.assertFalse("the walk approved it: " + approved, approved.contains(act));
        act.resetTargets();
        act.setXManaCostPaid(null);
    }

    // the walk of AiController (chooseSpellAbilitiesToPlayFromList) over plays, as FlatMcReadmitTest's walk
    @SuppressWarnings("unchecked")
    private static List<SpellAbility> walk(Player ai, List<SpellAbility> plays, List<SpellAbility> extras)
            throws ReflectiveOperationException {
        Method m = AiController.class.getDeclaredMethod("chooseSpellAbilitiesToPlayFromList", List.class,
                boolean.class, int.class, List.class);
        m.setAccessible(true);
        return (List<SpellAbility>) m.invoke(brains(ai), new ArrayList<>(plays), true, 4, extras);
    }
}
