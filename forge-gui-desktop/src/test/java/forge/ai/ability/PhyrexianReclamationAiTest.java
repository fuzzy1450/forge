package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilCard;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Phyrexian Reclamation (dead-card batch 5, row 35). The script's AI:RemoveDeck:All made every play of the card a
 * Flat-MC-only play (AiController.isFlatMcOnlyPlay, no RemoveDeckFilter readmit row), and an enchantment spell is not
 * discoverable by the default seats, so the card was never cast; with Flat MC off the hint's filter removed it. The
 * hint is dropped, and its activation keeps 12 life (AILifeThreshold$ 12, read by ComputerUtilCost.checkLifeCost and
 * AiController.checkAiSpecificRestrictions) where the stock threshold kept 4. ChangeZoneAi's full-hand wait for a
 * Graveyard-to-Hand return reads our own turn only; on the opponent's turn a name-gated block in
 * AiController.canPlayAndPayForFace waits while the hand plus the returned card would reach the maximum. Life 40
 * unless stated. The target pins (two and four Swamps), the own-turn full-hand wait and the opponent's-Main-1 wait are
 * guards, green before the fix and after.
 */
public class PhyrexianReclamationAiTest extends AITest {

    private static final String CARD = "Phyrexian Reclamation";

    @Test
    public void scriptHasNoRemoveDeckHintAndAThresholdOfTwelve() {
        // the B5-3 pin of both script edits: an upstream rewrite that puts the hint back or drops the threshold fails
        // here, by name
        Game game = initAndCreateGame();
        Card card = createCard(CARD, game.getPlayers().get(1));
        AssertJUnit.assertFalse("the script carries AI:RemoveDeck", ComputerUtilCard.isCardRemAIDeck(card));
        SpellAbility found = null;
        for (SpellAbility sa : card.getSpellAbilities()) {
            if (sa.isActivatedAbility() && !sa.isSpell()) {
                AssertJUnit.assertNull("more than one activated ability", found);
                found = sa;
            }
        }
        AssertJUnit.assertNotNull("no activated ability", found);
        AssertJUnit.assertEquals("12", found.getParam("AILifeThreshold"));
    }

    @Test
    public void castIsNoLongerARolloutOnlyPlay() throws ReflectiveOperationException {
        // red before the fix: the hint made both the cast and the activation Flat-MC-only plays
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        brains(ai).setUseSimulation(null);
        ai.setLife(40, null);
        addCard("Swamp", ai);
        Card inHand = addCardToZone(CARD, ai, ZoneType.Hand);
        Card wave = addCardToZone("Parallax Wave", ai, ZoneType.Hand);
        moveToMain2(game, ai);
        if (!brains(ai).flatMonteCarloActive()) {
            return; // the profile of the test run has it off: nothing to show
        }
        SpellAbility cast = inHand.getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        AssertJUnit.assertFalse("the cast is a play for the rollouts only", brains(ai).isFlatMcOnlyPlay(cast));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, cast));

        SpellAbility waveSpell = wave.getFirstSpellAbility();
        waveSpell.setActivatingPlayer(ai);
        AssertJUnit.assertTrue("the hinted neighbour left the filter", brains(ai).isFlatMcOnlyPlay(waveSpell));

        Card onField = addCard(CARD, ai);
        AssertJUnit.assertFalse("the activation is a play for the rollouts only",
                brains(ai).isFlatMcOnlyPlay(activation(ai, onField)));
    }

    @Test
    public void heuristicChooserCastsItInMainTwo() {
        // red before the fix: with Flat MC off the hint's filter removes the card before the chooser sees it
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = false;
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        ai.setLife(40, null);
        addCard("Swamp", ai);
        Card card = addCardToZone(CARD, ai, ZoneType.Hand);
        fillLibrary(ai, 10);
        fillLibrary(game.getPlayers().get(0), 10);
        moveToMain2(game, ai);
        AssertJUnit.assertFalse("Flat MC is on", brains(ai).flatMonteCarloActive());
        List<SpellAbility> chosen = ai.getController().chooseSpellAbilityToPlay();
        AssertJUnit.assertTrue("the chooser did not pick the cast: " + chosen, chosen != null
                && chosen.stream().anyMatch(sa -> sa.isSpell() && sa.getHostCard() == card));
    }

    @Test
    public void returnsANearTermCreatureWithTwoSwamps() throws ReflectiveOperationException {
        // a guard, green before the fix: chooseCreature's near-term rule (mana estimate 2 + 1) leaves out the 5-drop
        Player ai = activationSetup(PhaseType.MAIN2, true, 2, 1);
        SpellAbility sa = activation(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertEquals("Grizzly Bears", sa.getTargetCard().getName());
    }

    @Test
    public void returnsSerraAngelWithFourSwamps() throws ReflectiveOperationException {
        // a guard, green before the fix: a near-term reach of 5 takes the best creature, the Serra Angel
        Player ai = activationSetup(PhaseType.MAIN2, true, 4, 1);
        SpellAbility sa = activation(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertEquals("Serra Angel", sa.getTargetCard().getName());
    }

    @Test
    public void keepsTwelveLife() throws ReflectiveOperationException {
        // red before the fix at 13 and 12: the stock threshold of 4 answered WillPlay
        Player ai = activationSetup(PhaseType.MAIN2, true, 2, 1);
        ai.setLife(13, null);
        AssertJUnit.assertEquals("13 - 2 leaves less than 12", AiPlayDecision.CantPlayAi,
                canPlayAndPayFor(ai, activation(ai)));

        ai = activationSetup(PhaseType.MAIN2, true, 2, 1);
        ai.setLife(12, null);
        AssertJUnit.assertEquals("life 12 is not above the threshold", AiPlayDecision.CantPlayAi,
                canPlayAndPayFor(ai, activation(ai)));

        ai = activationSetup(PhaseType.MAIN2, true, 2, 1);
        ai.setLife(14, null);
        AssertJUnit.assertEquals("14 - 2 keeps 12", AiPlayDecision.WillPlay, canPlayAndPayFor(ai, activation(ai)));
    }

    @Test
    public void waitsAtFullHandOnOurTurn() throws ReflectiveOperationException {
        // a guard, green before the fix: the stock own-turn full-hand wait (ChangeZoneAi.checkPhaseRestrictions)
        Player ai = activationSetup(PhaseType.MAIN2, true, 2, 7);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, activation(ai)));
    }

    @Test
    public void waitsAtNearFullHandOnTheirTurn() throws ReflectiveOperationException {
        // red before the fix at hand 6: nothing read the hand size on the opponent's turn (WillPlay)
        Player ai = activationSetup(PhaseType.END_OF_TURN, false, 2, 6);
        SpellAbility sa = activation(ai);
        AssertJUnit.assertEquals(AiPlayDecision.AnotherTime, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertNull("the wait left a target chosen", sa.getTargetCard());

        ai = activationSetup(PhaseType.END_OF_TURN, false, 2, 5);
        AssertJUnit.assertEquals("hand 5 plus the return stays under 7", AiPlayDecision.WillPlay,
                canPlayAndPayFor(ai, activation(ai)));

        ai = activationSetup(PhaseType.END_OF_TURN, false, 2, 6);
        ai.setUnlimitedHandSize(true);
        AssertJUnit.assertEquals("no maximum hand size", AiPlayDecision.WillPlay,
                canPlayAndPayFor(ai, activation(ai)));
    }

    @Test
    public void waitsInTheirMainOneWithCards() throws ReflectiveOperationException {
        // a guard, green before the fix: the stock wait before Main 2 with more than one card in hand
        Player ai = activationSetup(PhaseType.MAIN1, false, 2, 2);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, activation(ai)));
    }

    // the windows of part 35C's trace: our own Main 1 and Main 2, our own declare-blockers step after the opponent has
    // blocked (deal d9ecb41e69f6e), the opponent's end step
    // (built on use: PhaseType must not be loaded while TestNG instantiates the class)
    private static Object[][] windows() {
        return new Object[][] {{PhaseType.MAIN1, true}, {PhaseType.MAIN2, true},
            {PhaseType.COMBAT_DECLARE_BLOCKERS, true}, {PhaseType.END_OF_TURN, false}};
    }

    @Test
    public void noActivationBelowTheFloorOnAnyPath() throws ReflectiveOperationException {
        // follow-up 35C, red before: under Flat MC the activation canPlaySa refuses (CantPlayAi) was discovered
        // (isLegalDiscovery's refusal switch omits CantPlayAi) and the rollouts chose it at 12 and 13 life
        for (Object[] w : windows()) {
            for (int life : new int[] {12, 13}) {
                Player ai = flatMcSetup((PhaseType) w[0], (Boolean) w[1], life);
                String board = w[0] + (((Boolean) w[1]) ? " of our turn" : " of theirs") + ", life " + life;
                AssertJUnit.assertTrue(board + ": Flat MC is off", brains(ai).flatMonteCarloActive());
                SpellAbility sa = activation(ai);
                AiPlayDecision opinion = canPlayAndPayFor(ai, sa);
                AssertJUnit.assertEquals(board, AiPlayDecision.CantPlayAi, opinion);
                sa.resetTargets();
                AssertJUnit.assertFalse(board + ": discovered", isLegalDiscovery(ai, sa, opinion));
                sa.resetTargets();
                List<SpellAbility> chosen = ai.getController().chooseSpellAbilityToPlay();
                AssertJUnit.assertTrue(board + ": the AI activated it: " + chosen, chosen == null
                        || chosen.stream().noneMatch(p -> p.getHostCard() != null && CARD.equals(p.getHostCard().getName())));
                AssertJUnit.assertEquals(board, life, ai.getLife());
            }
        }
    }

    @Test
    public void activatesAtFourteen() {
        // follow-up 35C, unchanged: at 14 the payment keeps 12, canPlaySa approves, and the AI activates it in each window
        for (Object[] w : windows()) {
            Player ai = flatMcSetup((PhaseType) w[0], (Boolean) w[1], 14);
            SpellAbility sa = activation(ai);
            List<SpellAbility> chosen = ai.getController().chooseSpellAbilityToPlay();
            AssertJUnit.assertTrue(w[0] + ": the AI did not activate it at 14: " + chosen, chosen != null
                    && chosen.stream().anyMatch(p -> p.getHostCard() == sa.getHostCard() && p.isActivatedAbility()));
        }
    }

    private static boolean isLegalDiscovery(Player ai, SpellAbility sa, AiPlayDecision opinion)
            throws ReflectiveOperationException {
        Method m = AiController.class.getDeclaredMethod("isLegalDiscovery", SpellAbility.class, AiPlayDecision.class);
        m.setAccessible(true);
        return (Boolean) m.invoke(brains(ai), sa, opinion);
    }

    // activationSetup with two Swamps and one card in hand, Flat MC on (the full default seat) at `life`; in our own
    // declare-blockers step our Hill Giant attacks and their Grizzly Bears blocks it
    private Player flatMcSetup(PhaseType phase, boolean ourTurn, int life) {
        Player ai = activationSetup(phase, ourTurn, 2, 1);
        Game game = ai.getGame();
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        brains(ai).setFlatMonteCarloOverride(true);
        brains(ai).setFlatMcSeat(forge.ai.simulation.FlatMcSeat.parse("default"));
        ai.setLife(life, null);
        if (phase == PhaseType.COMBAT_DECLARE_BLOCKERS) {
            Player opponent = game.getPlayers().get(0);
            Card giant = addCard("Hill Giant", ai);
            giant.setSickness(false);
            Card bears = addCard("Grizzly Bears", opponent);
            forge.game.combat.Combat combat = new forge.game.combat.Combat(ai);
            combat.addAttacker(giant, opponent);
            combat.addBlocker(giant, bears);
            combat.setBlocked(giant, true);
            game.getPhaseHandler().setCombat(combat);
        }
        game.getAction().checkStateEffects(true);
        return ai;
    }

    // ai: player 1 on the Default profile at life 40, the card on its battlefield with `swamps` untapped Swamps, Grizzly
    // Bears and Serra Angel in its graveyard, `hand` Runeclaw Bears in hand, at `phase` of its own turn when `ourTurn`,
    // else of the opponent's
    private Player activationSetup(PhaseType phase, boolean ourTurn, int swamps, int hand) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        ai.setLife(40, null);
        addCard(CARD, ai);
        for (int i = 0; i < swamps; i++) {
            addCard("Swamp", ai);
        }
        addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        addCardToZone("Serra Angel", ai, ZoneType.Graveyard);
        for (int i = 0; i < hand; i++) {
            addCardToZone("Runeclaw Bear", ai, ZoneType.Hand);
        }
        fillLibrary(ai, 10);
        fillLibrary(opponent, 10);
        game.getPhaseHandler().devModeSet(phase, ourTurn ? ai : opponent);
        game.getAction().checkStateEffects(true);
        return ai;
    }

    private static SpellAbility activation(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (CARD.equals(c.getName())) {
                return activation(ai, c);
            }
        }
        AssertJUnit.fail("no " + CARD + " on the battlefield");
        return null;
    }

    private static SpellAbility activation(Player ai, Card card) {
        for (SpellAbility sa : card.getSpellAbilities()) {
            if (sa.isActivatedAbility() && !sa.isSpell()) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no activated ability on " + card);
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
}
