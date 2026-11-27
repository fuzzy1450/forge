package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.simulation.Reflect;
import forge.ai.simulation.Scoped;
import forge.card.CardStateName;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import forge.util.SimScope;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Bane of the Living (dead-card batch 5, row 28): {2}{B}{B} 4/3 Insect, "Morph {X}{B}{B}. When Bane of the Living is
 * turned face up, all creatures get -X/-X until end of turn." Its script keeps AI:RemoveDeck:All and no readmit row named
 * it, so under Flat MC the walk (AiController.chooseSpellAbilitiesToPlayFromList) never approved its face-down cast or
 * its flip (isFlatMcOnlyPlay), and FlatMonteCarloPicker.isDiscoverable refused both (a creature spell, an X cost); and a
 * stock flip was approved with no X chosen (SetStateAi.checkApiLogic answers WillPlay for TurnFaceUp before its
 * setMaxXValue line), so it would have paid {B}{B} for -0/-0. The row readmits the face-down cast (our Main 2 from our
 * hand, spare mana) and the X-paying morph flip (the end step of the player whose next turn is ours, an empty stack, an X
 * that Black Sun's Zenith's floors admit for -X/-X until end of turn), and routes the flip's SetStateAi checks to
 * SpecialCardAi.BaneOfTheLiving.considerFlip, which writes the chosen X on the flip. Red before the row:
 * faceDownCastInMainTwo, flipsAtXTwoIntoThreeOpposingTwoTwos, endStepDecisionIsTheFlipAtXTwo,
 * undamagedBaneFlipsIntoTwoDrakes, secretPlansBaneWithCounterSurvivesAtXThree, ownManifestedBearsDoesNotBlock and
 * baneDyingWithTwoOpposingCardsAdmitted. The rest are guards of the window, the floors and the neighbours. The seat plays
 * the Default profile with Flat MC on, as the stored games do.
 *
 * Creature values (ComputerUtilCard.evaluateCreature on this tree): Grizzly Bears 161, Wind Drake 186, Hill Giant 196,
 * Phantom Monster 226, a face-down 2/2 151; Bane's own value is BANE_VALUE (210) above that. The twins are chosen so
 * the kills' net lies in [200, 410): two Wind Drakes 372, two Hill Giants 392, two Phantom Monsters 452 less Bane 242.
 */
public class BaneOfTheLivingAiTest extends AITest {

    private static final String CARD = "Bane of the Living";
    private static final String BEARS = "Grizzly Bears";

    @Test
    public void faceDownCastInMainTwo() {
        // red before the row: no readmit case, so the walk only offers the cast to the rollouts
        Game game = setup();
        Player ai = ai(game);
        Card bane = addCardToZone(CARD, ai, ZoneType.Hand);
        swamps(ai, 3);
        at(game, PhaseType.MAIN2, ai);
        SpellAbility down = faceDownCastOf(bane, ai);
        AssertJUnit.assertTrue("the face-down cast in our Main 2 for spare mana is not readmitted", readmits(ai, down));
        AssertJUnit.assertFalse("the face-up 4/3 cast is readmitted", readmits(ai, faceUpCastOf(bane, ai)));

        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(down), extras);
        AssertJUnit.assertTrue("the walk does not approve the face-down cast; approved " + approved + ", discovered "
                + extras, approved.contains(down));
    }

    @Test
    public void faceDownCastRefusedWithTwoSwamps() {
        // the face-down cast's mana floor: two Swamps do not pay {3}, so the cast stays a play for the rollouts and the
        // refusal draws nothing
        Game game = setup();
        Player ai = ai(game);
        Card bane = addCardToZone(CARD, ai, ZoneType.Hand);
        swamps(ai, 2);
        at(game, PhaseType.MAIN2, ai);
        SpellAbility down = faceDownCastOf(bane, ai);
        long draws = Scoped.under(new SimScope(1L), () -> {
            long before = MyRandom.callCount();
            AssertJUnit.assertFalse("the face-down cast is readmitted on two Swamps",
                    SpecialCardAi.RemoveDeckFilter.readmit(ai, down));
            return MyRandom.callCount() - before;
        });
        AssertJUnit.assertEquals("the refusal drew", 0L, draws);
        AssertJUnit.assertTrue("the face-down cast is no Flat MC-only play", brains(ai).isFlatMcOnlyPlay(down));
    }

    @Test
    public void faceDownCastWaitsInMainOne() {
        // the face-down cast at full price waits for our Main 2: four Swamps in our Main 1, refused by the row and the
        // walk; the same board in our Main 2 is readmitted
        Game game = setup();
        Player ai = ai(game);
        Card bane = addCardToZone(CARD, ai, ZoneType.Hand);
        swamps(ai, 4);
        at(game, PhaseType.MAIN1, ai);
        SpellAbility down = faceDownCastOf(bane, ai);
        AssertJUnit.assertFalse("the face-down cast is readmitted in our Main 1", readmits(ai, down));
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(down), extras);
        AssertJUnit.assertFalse("the walk approves the face-down cast in our Main 1", approved.contains(down));

        at(game, PhaseType.MAIN2, ai);
        AssertJUnit.assertTrue("the face-down cast in our Main 2 is not readmitted", readmits(ai, down));
    }

    @Test
    public void flipsAtXTwoIntoThreeOpposingTwoTwos() {
        // red before the row: canPlayAndPayFor approved the flip with no X chosen (-0/-0)
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        Card bane = faceDown(ai, CARD);
        List<Card> swamps = swamps(ai, 4);
        Card baloth = addCard("Rumbling Baloth", ai);
        List<Card> bears = addCards(BEARS, 3, opp);
        opponentsEndStep(game, ai, opp);
        SpellAbility flip = morphUpOf(bane, ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, flip));
        AssertJUnit.assertEquals("X after the first ask", Integer.valueOf(2), flip.getXManaCostPaid());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, flip));
        AssertJUnit.assertEquals("X after the second ask in a row", Integer.valueOf(2), flip.getXManaCostPaid());

        flipAndResolve(game, ai, flip);
        for (Card b : bears) {
            AssertJUnit.assertTrue("a Bear lives:\n" + gameStateToString(game),
                    game.getCardState(b).isInZone(ZoneType.Graveyard));
        }
        AssertJUnit.assertTrue("our Baloth died", game.getCardState(baloth).isInZone(ZoneType.Battlefield));
        Card now = game.getCardState(bane);
        AssertJUnit.assertTrue("Bane died", now.isInZone(ZoneType.Battlefield));
        AssertJUnit.assertFalse("Bane is still face down", now.isFaceDown());
        for (Card s : swamps) {
            AssertJUnit.assertTrue("a Swamp is untapped: X B B was not paid at X = 2", game.getCardState(s).isTapped());
        }
    }

    @Test
    public void endStepDecisionIsTheFlipAtXTwo() {
        // red before the row: the walk at this priority never approves the flip (isFlatMcOnlyPlay)
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        Card bane = faceDown(ai, CARD);
        swamps(ai, 4);
        addCard("Rumbling Baloth", ai);
        addCards(BEARS, 3, opp);
        opponentsEndStep(game, ai, opp);
        AssertJUnit.assertEquals("the priority is not decided in END_STEP mode", "END_STEP",
                String.valueOf(Reflect.call(brains(ai), "reactiveMonteCarloMode", false)));
        SpellAbility flip = morphUpOf(bane, ai);
        for (int ask = 1; ask <= 2; ask++) {
            List<SpellAbility> extras = new ArrayList<>();
            List<SpellAbility> approved = walk(ai, List.of(flip), extras);
            AssertJUnit.assertTrue("ask " + ask + ": the flip is not among the approved candidates; approved " + approved
                    + ", discovered " + extras, approved.contains(flip));
            AssertJUnit.assertEquals("ask " + ask + ": X", Integer.valueOf(2), flip.getXManaCostPaid());
        }
    }

    @Test
    public void noFlipOnOurTurnOrIntoAnEmptyBoard() {
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        Card bane = faceDown(ai, CARD);
        swamps(ai, 4);
        opponentsEndStep(game, ai, opp);
        refused(ai, morphUpOf(bane, ai), "an empty opposing board");

        addCards(BEARS, 3, opp);
        at(game, PhaseType.END_OF_TURN, ai);
        game.getPhaseHandler().setPriority(ai);
        refused(ai, morphUpOf(bane, ai), "our own end step");
        at(game, PhaseType.MAIN2, ai);
        refused(ai, morphUpOf(bane, ai), "our own Main 2");
    }

    @Test
    public void noFlipThatKillsMoreOfOurs() {
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        Card bane = faceDown(ai, CARD);
        swamps(ai, 4);
        addCards(BEARS, 3, ai);
        addCard(BEARS, opp);
        opponentsEndStep(game, ai, opp);
        refused(ai, morphUpOf(bane, ai), "three Bears of ours for one of theirs");
    }

    @Test
    public void persistAndUndyingCountAsReturning() {
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        Card bane = faceDown(ai, CARD);
        swamps(ai, 4);
        addCard("Safehold Elite", opp);
        opponentsEndStep(game, ai, opp);
        refused(ai, morphUpOf(bane, ai), "a persist 2/2 comes back");
    }

    @Test
    public void manifestedBaneManifestUpRefused() {
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        Card bane = addCard(CARD, ai);
        bane.turnFaceDown(true);
        bane.setManifested(bane.getFirstSpellAbility());
        bane.setSickness(false);
        swamps(ai, 4);
        addCard("Rumbling Baloth", ai);
        addCards(BEARS, 3, opp);
        opponentsEndStep(game, ai, opp);
        SpellAbility up = bane.getState(CardStateName.Original).getManifestUp();
        AssertJUnit.assertNotNull("no manifest-up ability on the manifested Bane", up);
        AssertJUnit.assertTrue(up.isManifestUp() && !up.isMorphUp());
        up.setActivatingPlayer(ai);
        AssertJUnit.assertFalse("the ManifestUp flip is readmitted", readmits(ai, up));
        Object stock = Reflect.call(new SetStateAi(), "checkPhaseRestrictions", ai, up, game.getPhaseHandler());
        AssertJUnit.assertEquals("compareCards' answer for the ManifestUp flip (a 2/2 to a 4/3)", Boolean.TRUE, stock);
        AssertJUnit.assertNull("the ManifestUp flip has an X", up.getXManaCostPaid());
        Reflect.call(new SetStateAi(), "checkApiLogic", ai, up);
        AssertJUnit.assertNull("the ManifestUp flip has an X after checkApiLogic", up.getXManaCostPaid());
    }

    @Test
    public void damagedBaneCountsAsDyingAtXTwo() {
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        Card bane = faceDown(ai, CARD);
        bane.setDamage(1);
        swamps(ai, 4);
        addCards("Wind Drake", 2, opp);
        opponentsEndStep(game, ai, opp);
        refused(ai, morphUpOf(bane, ai), "two Drakes (372) less a damaged Bane (210) under the margin");
    }

    @Test
    public void undamagedBaneFlipsIntoTwoDrakes() {
        // red before the row: X is never chosen
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        Card bane = faceDown(ai, CARD);
        swamps(ai, 4);
        addCards("Wind Drake", 2, opp);
        opponentsEndStep(game, ai, opp);
        approvedAt(ai, morphUpOf(bane, ai), 2);
    }

    @Test
    public void secretPlansBaneDiesAtXThree() {
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        addCard("Secret Plans", ai);
        Card bane = faceDown(ai, CARD);
        swamps(ai, 5);
        addCards("Hill Giant", 2, opp);
        opponentsEndStep(game, ai, opp);
        AssertJUnit.assertEquals("face down under Secret Plans Bane is a 2/3", 3, bane.getNetToughness());
        refused(ai, morphUpOf(bane, ai), "two Giants (392) less Bane (210), which dies at X = 3");
    }

    @Test
    public void secretPlansBaneWithCounterSurvivesAtXThree() {
        // red before the row: X is never chosen
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        addCard("Secret Plans", ai);
        Card bane = faceDown(ai, CARD);
        bane.setCounters(CounterEnumType.P1P1, 1);
        swamps(ai, 5);
        addCards("Hill Giant", 2, opp);
        opponentsEndStep(game, ai, opp);
        approvedAt(ai, morphUpOf(bane, ai), 3);
    }

    @Test
    public void ownFaceDownColossusCountsAtItsValue() {
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        faceDown(ai, "Krosan Colossus");
        Card bane = faceDown(ai, CARD);
        swamps(ai, 4);
        addCards(BEARS, 3, opp);
        opponentsEndStep(game, ai, opp);
        refused(ai, morphUpOf(bane, ai), "our face-down 9/9 dies at X = 2");
    }

    @Test
    public void ownManifestedBearsDoesNotBlock() {
        // red before the row: X is never chosen
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        Card manifested = addCard(BEARS, ai);
        manifested.turnFaceDown(true);
        manifested.setManifested(manifested.getFirstSpellAbility());
        manifested.setSickness(false);
        Card bane = faceDown(ai, CARD);
        swamps(ai, 4);
        addCards(BEARS, 3, opp);
        opponentsEndStep(game, ai, opp);
        approvedAt(ai, morphUpOf(bane, ai), 2);
    }

    @Test
    public void baneDyingWithTwoOpposingCardsAdmitted() {
        // red before the row: X is never chosen
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        Card bane = faceDown(ai, CARD);
        swamps(ai, 6);
        addCards("Phantom Monster", 2, opp);
        opponentsEndStep(game, ai, opp);
        approvedAt(ai, morphUpOf(bane, ai), 3);
    }

    @Test
    public void otherMorphsUnchanged() {
        // the neighbours keep their own rows' answers on their own boards, before the row and after
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        Card kheruInHand = addCardToZone("Kheru Spellsnatcher", ai, ZoneType.Hand);
        for (int i = 0; i < 6; i++) {
            addCard("Island", ai);
        }
        at(game, PhaseType.MAIN2, ai);
        AssertJUnit.assertTrue("Kheru's face-down cast in our Main 2", readmits(ai, faceDownCastOf(kheruInHand, ai)));

        Card kheru = faceDown(ai, "Kheru Spellsnatcher");
        Card parasite = faceDown(ai, "Shaper Parasite");
        addCard(BEARS, opp);
        at(game, PhaseType.MAIN1, opp);
        game.getPhaseHandler().setPriority(ai);
        AssertJUnit.assertFalse("Kheru's flip with nothing to counter", readmits(ai, turnFaceUpOf(kheru, ai)));
        AssertJUnit.assertTrue("Shaper Parasite's flip into a kill on their turn",
                readmits(ai, turnFaceUpOf(parasite, ai)));

        Card bears = addCard(BEARS, ai);
        bears.turnFaceDown(true);
        bears.setManifested(bears.getFirstSpellAbility());
        bears.setSickness(false);
        SpellAbility up = bears.getState(CardStateName.Original).getManifestUp();
        AssertJUnit.assertNotNull("no manifest-up ability on the Bears", up);
        up.setActivatingPlayer(ai);
        Object stock = Reflect.call(new SetStateAi(), "checkPhaseRestrictions", ai, up, game.getPhaseHandler());
        AssertJUnit.assertEquals("compareCards' answer for the manifested Bears", Boolean.TRUE, stock);
    }

    // ---------------------------------------------------------- follow-up 28C: the flip priced with filter mana

    @Test
    public void flipsThroughDarkwaterCatacombsOnTheFirstLogBoard() {
        // red before 28C: HonestMana skips the Catacombs' {1},{T}: Add {U}{B}, so the cap read X = 0 and the AI passed
        // (d120372194d5b, turn 21)
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        Card bane = faceDown(ai, CARD);
        List<Card> ourCreatures = List.of(addCard("Rayami, First of the Fallen", ai),
                addCard("Kadena, Slinking Sorcerer", ai));
        List<Card> lands = List.of(addCard("Llanowar Wastes", ai), addCard("Darkwater Catacombs", ai),
                addCard("Forest", ai));
        List<Card> theirs = profiteerAndKlingons(opp);
        ai.setLife(26, null);
        opp.setLife(5, null);
        opponentsEndStep(game, ai, opp);
        flipChosenAtXOneAndCarriedOut(game, ai, bane, theirs, ourCreatures, lands);
    }

    @Test
    public void flipsThroughASignet() {
        // red before 28C: two Swamps are two mana; the Signet makes a third through one of them
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        Card bane = faceDown(ai, CARD);
        List<Card> sources = new ArrayList<>(swamps(ai, 2));
        sources.add(addCard("Dimir Signet", ai));
        List<Card> theirs = profiteerAndKlingons(opp);
        opponentsEndStep(game, ai, opp);
        flipChosenAtXOneAndCarriedOut(game, ai, bane, theirs, List.of(), sources);
    }

    @Test
    public void noFlipWhenTheFiltersInputIsMissing() {
        // {U}{B} through the Catacombs with the one Swamp spent on its {1} cannot pay {1}{B}{B}; alone it makes nothing
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        Card bane = faceDown(ai, CARD);
        addCard("Darkwater Catacombs", ai);
        Card swamp = addCard("Swamp", ai);
        profiteerAndKlingons(opp);
        opponentsEndStep(game, ai, opp);
        refused(ai, morphUpOf(bane, ai), "the Catacombs and one Swamp");

        ai.getZone(ZoneType.Battlefield).remove(swamp);
        opponentsEndStep(game, ai, opp);
        refused(ai, morphUpOf(bane, ai), "the Catacombs alone");
    }

    @Test
    public void aFilterWithAHybridCostIsNotCounted() {
        // Sunken Ruins' {U/B},{T}: Add two is a hybrid-cost filter on a source whose {T}: Add {C} is counted already:
        // counting the filter on top would read 3 mana with one Swamp; the payment makes 2, so no flip
        Game game = setup();
        Player ai = ai(game);
        Player opp = opp(game);
        Card bane = faceDown(ai, CARD);
        addCard("Sunken Ruins", ai);
        addCard("Swamp", ai);
        profiteerAndKlingons(opp);
        opponentsEndStep(game, ai, opp);
        refused(ai, morphUpOf(bane, ai), "Sunken Ruins and one Swamp");
    }

    @Test
    public void theFaceDownCastStillCountsNoFilter() {
        // faceDownCastRefusedWithTwoSwamps with a Dimir Signet added: the cast's floor reads HonestMana alone, so the
        // refusal stands and draws nothing
        Game game = setup();
        Player ai = ai(game);
        Card bane = addCardToZone(CARD, ai, ZoneType.Hand);
        swamps(ai, 2);
        addCard("Dimir Signet", ai);
        at(game, PhaseType.MAIN2, ai);
        SpellAbility down = faceDownCastOf(bane, ai);
        long draws = Scoped.under(new SimScope(1L), () -> {
            long before = MyRandom.callCount();
            AssertJUnit.assertFalse("the face-down cast is readmitted on two Swamps and a Signet",
                    SpecialCardAi.RemoveDeckFilter.readmit(ai, down));
            return MyRandom.callCount() - before;
        });
        AssertJUnit.assertEquals("the refusal drew", 0L, draws);
        AssertJUnit.assertTrue("the face-down cast is no Flat MC-only play", brains(ai).isFlatMcOnlyPlay(down));
    }

    // their Savvy Profiteer 2/1 and two Klingon Warrior tokens 2/1, as on the first log board
    private List<Card> profiteerAndKlingons(Player opp) {
        List<Card> theirs = new ArrayList<>();
        theirs.add(addCard("Savvy Profiteer", opp));
        theirs.addAll(addTokens("r_2_1_klingon_warrior_haste", 2, opp));
        for (Card c : theirs) {
            c.setSickness(false);
        }
        return theirs;
    }

    // the AI's whole choice at this priority is the flip at X = 1; played for real it turns Bane face up, the three
    // opposing 2/1s leave the battlefield, nothing of ours dies and every mana source given is tapped
    private void flipChosenAtXOneAndCarriedOut(Game game, Player ai, Card bane, List<Card> theirs, List<Card> ours,
            List<Card> sources) {
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("the AI passes:\n" + gameStateToString(game), plays);
        AssertJUnit.assertEquals("the AI's choice " + plays, 1, plays.size());
        SpellAbility flip = plays.get(0);
        AssertJUnit.assertTrue("the AI's choice is not Bane's morph flip: " + flip,
                flip.isMorphUp() && bane.equals(flip.getHostCard()));
        AssertJUnit.assertEquals("X of the chosen flip", Integer.valueOf(1), flip.getXManaCostPaid());

        flipAndResolve(game, ai, flip);
        Card now = game.getCardState(bane);
        AssertJUnit.assertTrue("Bane died", now.isInZone(ZoneType.Battlefield));
        AssertJUnit.assertFalse("Bane is still face down", now.isFaceDown());
        for (Card c : theirs) {
            AssertJUnit.assertFalse("an opposing creature lives:\n" + gameStateToString(game),
                    game.getCardState(c).isInZone(ZoneType.Battlefield));
        }
        for (Card c : ours) {
            AssertJUnit.assertTrue("a creature of ours died: " + c, game.getCardState(c).isInZone(ZoneType.Battlefield));
        }
        for (Card s : sources) {
            AssertJUnit.assertTrue("a mana source is untapped: " + s, game.getCardState(s).isTapped());
        }
    }

    // ---------------------------------------------------------------------------------------------------- helpers

    // two players, ai = player 1 on the Default profile with Flat MC on for the game and the seat and no AI deadline;
    // ten Swamps in each library
    private Game setup() {
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = Integer.MAX_VALUE;
        game.AI_CAN_USE_TIMEOUT = false;
        Player ai = ai(game);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        brains(ai).setUseSimulation(null);
        for (int i = 0; i < 10; i++) {
            addCardToZone("Swamp", ai, ZoneType.Library);
            addCardToZone("Swamp", opp(game), ZoneType.Library);
        }
        at(game, PhaseType.MAIN1, ai);
        AssertJUnit.assertTrue("the seat does not play Flat MC", brains(ai).flatMonteCarloActive());
        return game;
    }

    private static Player ai(Game game) {
        return game.getPlayers().get(1);
    }

    private static Player opp(Game game) {
        return game.getPlayers().get(0);
    }

    private static void at(Game game, PhaseType phase, Player turnOf) {
        game.getPhaseHandler().devModeSet(phase, turnOf);
        game.getAction().checkStateEffects(true);
    }

    // the opponent's end step, priority ours, an empty stack
    private static void opponentsEndStep(Game game, Player ai, Player opp) {
        at(game, PhaseType.END_OF_TURN, opp);
        game.getPhaseHandler().setPriority(ai);
        game.getAction().checkStateEffects(true);
    }

    private List<Card> swamps(Player p, int n) {
        return addCards("Swamp", n, p);
    }

    // a face-down permanent of ours on the battlefield, not summoning sick
    private Card faceDown(Player ai, String name) {
        Card c = addCard(name, ai);
        c.turnFaceDown();
        c.setSickness(false);
        return c;
    }

    // the X-paying morph flip (MorphUp) of a face-down permanent of ours, its activator set
    private static SpellAbility morphUpOf(Card c, Player ai) {
        for (SpellAbility sa : c.getAllPossibleAbilities(ai, true)) {
            if (sa.isMorphUp()) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        throw new AssertionError("no morph-up ability on " + c);
    }

    private static SpellAbility turnFaceUpOf(Card c, Player ai) {
        for (SpellAbility sa : c.getAllPossibleAbilities(ai, true)) {
            if (sa.isTurnFaceUp()) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        throw new AssertionError("no turn-face-up ability on " + c);
    }

    private static SpellAbility faceDownCastOf(Card c, Player ai) {
        for (SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isCastFaceDown()) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        throw new AssertionError(c + " has no face-down cast");
    }

    private static SpellAbility faceUpCastOf(Card c, Player ai) {
        for (SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isSpell() && !sa.isCastFaceDown()) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        throw new AssertionError(c + " has no face-up cast");
    }

    // a flip the row turns down: not readmitted (drawing nothing), not approved by the walk, and no X written by
    // canPlayAndPayFor
    private static void refused(Player ai, SpellAbility flip, String why) {
        long draws = Scoped.under(new SimScope(1L), () -> {
            long before = MyRandom.callCount();
            AssertJUnit.assertFalse(why + ": the flip is readmitted", SpecialCardAi.RemoveDeckFilter.readmit(ai, flip));
            return MyRandom.callCount() - before;
        });
        AssertJUnit.assertEquals(why + ": the refusal drew", 0L, draws);
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(flip), extras);
        AssertJUnit.assertFalse(why + ": the walk approves the flip", approved.contains(flip));
        AiPlayDecision d = canPlayAndPayFor(ai, flip);
        AssertJUnit.assertNull(why + ": X written (" + d + ")", flip.getXManaCostPaid());
    }

    // a flip the row takes at X = x: readmitted, approved by canPlayAndPayFor twice in a row with X = x, and by the walk
    private static void approvedAt(Player ai, SpellAbility flip, int x) {
        AssertJUnit.assertTrue("the flip is not readmitted", readmits(ai, flip));
        AssertJUnit.assertNull("readmit wrote an X", flip.getXManaCostPaid());
        for (int ask = 1; ask <= 2; ask++) {
            AssertJUnit.assertEquals("ask " + ask, AiPlayDecision.WillPlay, canPlayAndPayFor(ai, flip));
            AssertJUnit.assertEquals("ask " + ask + ": X", Integer.valueOf(x), flip.getXManaCostPaid());
        }
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(flip), extras);
        AssertJUnit.assertTrue("the walk does not approve the flip; approved " + approved + ", discovered " + extras,
                approved.contains(flip));
        AssertJUnit.assertEquals("X after the walk", Integer.valueOf(x), flip.getXManaCostPaid());
    }

    // plays the flip, puts its trigger on the stack and resolves the stack, state-based checks between
    private void flipAndResolve(Game game, Player ai, SpellAbility flip) {
        AssertJUnit.assertTrue("the flip was not played", ComputerUtil.handlePlayingSpellAbility(ai, flip, null));
        game.getAction().checkStateEffects(true);
        game.getTriggerHandler().runWaitingTriggers();
        game.getStack().addAllTriggeredAbilitiesToStack();
        for (int i = 0; i < 10 && !game.isGameOver() && !game.getStack().isEmpty(); i++) {
            game.getStack().resolveStack();
            game.getAction().checkStateEffects(true);
            game.getStack().addAllTriggeredAbilitiesToStack();
        }
    }

    // what the row answers now, asked as FlatMcReadmitTest.rowReadmits asks it: on a thread of its own, under a scope
    private static boolean readmits(Player ai, SpellAbility sa) {
        return Scoped.under(new SimScope(1L), () -> SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    // the regular entry the playable list uses (private)
    private static AiPlayDecision canPlayAndPayFor(Player ai, SpellAbility sa) {
        try {
            Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
            m.setAccessible(true);
            return (AiPlayDecision) m.invoke(brains(ai), sa);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    // the walk (AiController.chooseSpellAbilitiesToPlayFromList, private) over `plays`, as the search calls it with
    // discovery on: the plays the heuristics approve, the discovered ones added to `extras`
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
