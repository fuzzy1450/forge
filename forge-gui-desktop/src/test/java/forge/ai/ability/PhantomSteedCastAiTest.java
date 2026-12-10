package forge.ai.ability;

import java.util.List;
import java.util.Random;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.simulation.FlatMonteCarloPicker;
import forge.ai.simulation.LegalityGuard;
import forge.game.Game;
import forge.game.ability.AbilityKey;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.model.FModel;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Phantom Steed (dead-card batch 5, row 45). "When it enters, exile another target creature you control until it
 * leaves the battlefield. Whenever it attacks, create a tapped and attacking token copy of the exiled card, sacrificed
 * at end of combat." Two gates refused every cast with BadEtbEffects: LegalityGuard.etbWithoutTarget read the
 * own-creature exile as hostile removal with no enemy candidate, and behind it the cast-time dry run
 * (checkETBEffects -> ChangeZoneAi.knownOriginTriggerAI) kept only opponents' cards. On the stack the stock path would
 * exile our best creature (isUnpreferredTarget's removal pick). The name-gated rule SpecialCardAi.PhantomSteed, routed
 * from ChangeZoneAi.doTriggerNoCost and skipped by etbWithoutTarget, exiles a creature an opposing stack item threatens
 * or the least valuable nontoken, non-commander engine of ours (an enabled, harmless enters trigger, no mana ability,
 * nothing it would give back on leaving), and declines the cast with none. A second Phantom Steed among the
 * candidates is never judged by asking its own trigger (that would ask this rule again without end). The decision
 * tests show the stock Flash window: cast on the opponent's turn (their Main 1 by the heuristics, their end step by
 * the search), offered to the search on our own turn, deferred in their upkeep. Mardu Siegebreaker (upstream's AILogic$
 * ExileToCopy since 517475bb4b3, where the fork had AILogic$ Always) and Banisher Priest keep their own answers
 * (guards).
 */
public class PhantomSteedCastAiTest extends AITest {

    private static final String CARD = "Phantom Steed";

    @Test
    public void castsWithAnEnterTriggerCreatureOfOurs() {
        // red before the fix: BadEtbEffects (LegalityGuard.etbWithoutTarget, every candidate ours)
        Player ai = setup();
        addCard("Elvish Visionary", ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));
    }

    @Test
    public void theTriggerExilesTheEngineNotTheBiggerBody() {
        // red before the fix: the stock mandatory pick is the best removal target, Craw Wurm
        Player ai = setup();
        Card visionary = addCard("Elvish Visionary", ai);
        addCard("Craw Wurm", ai);
        SpellAbility trigger = exileOf(steedInPlay(ai), ai);
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertSame(visionary, trigger.getTargets().getFirstTargetedCard());
    }

    @Test
    public void refusesWithOnlyAVanillaCreature() {
        // green before and after: the guard's refusal before, the rule's after
        Player ai = setup();
        addCard("Grizzly Bears", ai);
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai)));
    }

    @Test
    public void refusesWithOnlyAManaCreatureOrAToken() {
        Player ai = setup();
        addCard("Llanowar Elves", ai);
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai)));

        Player ai2 = setup();
        addToken("w_1_1_soldier", ai2);
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai2).canPlaySa(spell(ai2)));
    }

    @Test
    public void neverExilesOurCommander() {
        // our commander is no engine: an Elvish Visionary of ours as our commander, the only creature, leaves no
        // candidate (the cast is refused), and beside a Grizzly Bears the forced exile takes the Bears
        Player ai = setup();
        addCard("Elvish Visionary", ai).setCommander(true);
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai)));

        Player ai2 = setup();
        Card commander = addCard("Elvish Visionary", ai2);
        commander.setCommander(true);
        Card bears = addCard("Grizzly Bears", ai2);
        SpellAbility trigger = exileOf(steedInPlay(ai2), ai2);
        brains(ai2).doTrigger(trigger, true);
        AssertJUnit.assertSame(bears, trigger.getTargets().getFirstTargetedCard());
        AssertJUnit.assertFalse("our commander was exiled", trigger.getTargets().contains(commander));
    }

    @Test
    public void aForcedExileTakesTheLeastValuableNontoken() {
        // no engine: the forced pick is the least valuable nontoken, never the stock best removal target
        Player ai = setup();
        Card bears = addCard("Grizzly Bears", ai);
        addCard("Craw Wurm", ai);
        SpellAbility trigger = exileOf(steedInPlay(ai), ai);
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertSame(bears, trigger.getTargets().getFirstTargetedCard());
    }

    @Test
    public void theRuleDrawsNothing() {
        // one Steed, the Elvish Visionary board (an untargeted enters trigger: no nested doTrigger): the dry run and
        // the stacked trigger make no MyRandom draw. Red before the fix: the dry run refused
        Player ai = setup();
        Card visionary = addCard("Elvish Visionary", ai);
        Card steed = steedInPlay(ai);
        SpellAbility dryRun = exileOf(steed, ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused", brains(ai).doTrigger(dryRun, false));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());

        SpellAbility trigger = exileOf(steed, ai);
        before = MyRandom.callCount();
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertEquals("the stacked trigger drew", before, MyRandom.callCount());
        AssertJUnit.assertSame(visionary, trigger.getTargets().getFirstTargetedCard());
    }

    @Test
    public void castsInTheOpponentsFirstMainPhase() {
        // the heuristics path (no search off our turn): the stock Flash window approves the cast.
        // Red before the fix: chooseSpellAbilityToPlay returns null (canPlaySa BadEtbEffects)
        Player ai = decisionGame(PhaseType.MAIN1, false);
        Card inHand = steedInHand(ai);
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("the AI chose nothing", plays);
        AssertJUnit.assertTrue("the AI did not choose the Steed: " + plays,
                plays.stream().anyMatch(p -> p.getHostCard() == inHand));

        SpellAbility trigger = exileOf(steedInPlay(ai), ai);
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertSame(strixOf(ai), trigger.getTargets().getFirstTargetedCard());
    }

    @Test
    public void castsAtTheOpponentsEndStepThroughTheSearch() {
        // the search decides at their end step and keeps the Steed over HOLD. Red before the fix: plays and result null
        Player ai = decisionGame(PhaseType.END_OF_TURN, false);
        if (!brains(ai).flatMonteCarloActive()) {
            return; // the profile of the test run has it off: nothing to show
        }
        Card inHand = steedInHand(ai);
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("the AI chose nothing", plays);
        AssertJUnit.assertTrue("the AI did not choose the Steed: " + plays,
                plays.stream().anyMatch(p -> p.getHostCard() == inHand));
        FlatMonteCarloPicker.Result r = brains(ai).getLastFlatMonteCarloResult();
        AssertJUnit.assertNotNull("the search did not run", r);
        AssertJUnit.assertFalse("the search held", r.hold);
        AssertJUnit.assertTrue("the search did not decide by rollouts", r.decidedByRollouts);
    }

    @Test
    public void ourOwnTurnOffersItToTheSearch() {
        // on our own turn the search weighs the Flash creature against HOLD; the assertion pins only that the Steed
        // reached the search, not the evaluator's verdict. Red before the fix: no result (nothing approved)
        Player ai = decisionGame(PhaseType.MAIN1, true);
        if (!brains(ai).flatMonteCarloActive()) {
            return; // the profile of the test run has it off: nothing to show
        }
        Card inHand = steedInHand(ai);
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        FlatMonteCarloPicker.Result r = brains(ai).getLastFlatMonteCarloResult();
        AssertJUnit.assertNotNull("the Steed never reached the search", r);
        AssertJUnit.assertTrue("the Steed was not in the race: " + r.candidatesEvaluated, r.candidatesEvaluated >= 2);
        AssertJUnit.assertTrue("neither a hold nor the Steed: " + plays + " hold=" + r.hold,
                (plays == null && r.hold) || (plays != null && plays.stream().anyMatch(p -> p.getHostCard() == inHand)));
    }

    @Test
    public void waitsInTheOpponentsUpkeep() {
        // a guard, green before and after: the upkeep deferral of a spell (shouldDeferEarlySpell)
        Player ai = decisionGame(PhaseType.UPKEEP, false);
        MyRandom.setRandom(new Random(0));
        AssertJUnit.assertNull(brains(ai).chooseSpellAbilityToPlay());
    }

    @Test
    public void castsToSaveAThreatenedCreature() {
        // the threatened tier: their Murder on the Bears, our only creature, priority ours. Red before the fix (and
        // with the threatened branch deleted): (1) BadEtbEffects, (2) null, (3) false. (4) is a guard of the aim
        Player ai = setup();
        Game game = ai.getGame();
        Player opp = opponent(ai);
        Card bears = addCard("Grizzly Bears", ai);
        Card murder = Card.fromPaperCard(FModel.getMagicDb().getCommonCards().getCard("Murder"), opp);
        murder.setGameTimestamp(game.getNextTimestamp());
        game.getStackZone().add(murder);
        SpellAbility kill = murder.getFirstSpellAbility();
        kill.setActivatingPlayer(opp);
        kill.getTargets().add(bears);
        game.getStack().add(kill);
        game.getPhaseHandler().setPriority(ai);

        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));
        Card inHand = steedInHand(ai);
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("the AI did not respond", plays);
        AssertJUnit.assertTrue("the AI did not respond with the Steed: " + plays,
                plays.stream().anyMatch(p -> p.getHostCard() == inHand));

        Card steed = steedInPlay(ai);
        SpellAbility dryRun = exileOf(steed, ai);
        AssertJUnit.assertTrue("the dry run refused", brains(ai).doTrigger(dryRun, false));
        AssertJUnit.assertSame(bears, dryRun.getTargets().getFirstTargetedCard());
        SpellAbility trigger = exileOf(steed, ai);
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertSame(bears, trigger.getTargets().getFirstTargetedCard());
    }

    @Test
    public void aSecondSteedNeverRecurses() {
        // (1) Steed A in play beside Baleful Strix, a Steed in hand: the cast is approved
        Player ai = setup();
        steedInPlay(ai);
        addCard("Baleful Strix", ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));

        // (2) Steeds A and B in play beside Baleful Strix: B's exile takes Strix at the dry run and on the stack
        Player ai2 = setup();
        steedInPlay(ai2);
        Card steedB = steedInPlay(ai2);
        Card strix = addCard("Baleful Strix", ai2);
        SpellAbility dryRun = exileOf(steedB, ai2);
        AssertJUnit.assertTrue("the dry run refused", brains(ai2).doTrigger(dryRun, false));
        AssertJUnit.assertSame(strix, dryRun.getTargets().getFirstTargetedCard());
        SpellAbility trigger = exileOf(steedB, ai2);
        brains(ai2).doTrigger(trigger, true);
        AssertJUnit.assertSame(strix, trigger.getTargets().getFirstTargetedCard());

        // (3) Steed A as an Image copy (dies when targeted) and Steed B only: the dry run declines, the forced
        // trigger takes A, the last resort
        Player ai3 = setup();
        Card steedA = steedInPlay(ai3);
        steedA.setSVar("Targeting", "Dies");
        Card steedB3 = steedInPlay(ai3);
        SpellAbility dryRun3 = exileOf(steedB3, ai3);
        AssertJUnit.assertFalse("the dry run approved", brains(ai3).doTrigger(dryRun3, false));
        SpellAbility trigger3 = exileOf(steedB3, ai3);
        brains(ai3).doTrigger(trigger3, true);
        AssertJUnit.assertSame(steedA, trigger3.getTargets().getFirstTargetedCard());
    }

    @Test
    public void refusesWithSunblastAngelAsTheOnlyEngine() {
        // its repeat destroys every tapped creature, the attacking token and the Steed among them
        Player ai = setup();
        addCard("Sunblast Angel", ai);
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai)));
    }

    @Test
    public void refusesWithPlaguecrafterOrGearhulkAsTheOnlyEngine() {
        Player ai = setup();
        addCard("Plaguecrafter", ai);
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai)));

        Player ai2 = setup();
        addCard("Cataclysmic Gearhulk", ai2);
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai2).canPlaySa(spell(ai2)));
    }

    @Test
    public void skipsATheftHolderAndAnImage() {
        // Hostage Taker holding an opposing creature beside Baleful Strix: the forced exile takes Strix
        Player ai = setup();
        Card taker = addCard("Hostage Taker", ai);
        taker.addUntilLeavesBattlefield(opposingCreatureInExile(ai));
        Card strix = addCard("Baleful Strix", ai);
        SpellAbility trigger = exileOf(steedInPlay(ai), ai);
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertSame(strix, trigger.getTargets().getFirstTargetedCard());

        // the marked Hostage Taker alone
        Player ai2 = setup();
        addCard("Hostage Taker", ai2).addUntilLeavesBattlefield(opposingCreatureInExile(ai2));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai2).canPlaySa(spell(ai2)));

        // Nihiloor holding a stolen creature, alone
        Player ai3 = setup();
        addCard("Nihiloor", ai3).addGainControlTarget(addCard("Grizzly Bears", opponent(ai3)));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai3).canPlaySa(spell(ai3)));

        // a Baleful Strix that dies when targeted (a Phantasmal Image copying it), alone
        Player ai4 = setup();
        addCard("Baleful Strix", ai4).setSVar("Targeting", "Dies");
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai4).canPlaySa(spell(ai4)));
    }

    @Test
    public void aHostageTakerHoldingNothingIsAnEngine() {
        // the exclusion is the held card, not the name
        Player ai = setup();
        Card taker = addCard("Hostage Taker", ai);
        addCard("Grizzly Bears", opponent(ai));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));
        SpellAbility trigger = exileOf(steedInPlay(ai), ai);
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertSame(taker, trigger.getTargets().getFirstTargetedCard());
    }

    @Test
    public void refusesShriekmawWithNoOpposingTarget() {
        // its repeat must then destroy one of ours; with an opposing nonblack creature it is an engine
        Player ai = setup();
        addCard("Shriekmaw", ai);
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai)));

        Player ai2 = setup();
        Card shriekmaw = addCard("Shriekmaw", ai2);
        addCard("Grizzly Bears", opponent(ai2));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai2).canPlaySa(spell(ai2)));
        SpellAbility trigger = exileOf(steedInPlay(ai2), ai2);
        brains(ai2).doTrigger(trigger, true);
        AssertJUnit.assertSame(shriekmaw, trigger.getTargets().getFirstTargetedCard());
    }

    @Test
    public void prefersAnUnmodifiedEngine() {
        // two engines: Baleful Strix bare and Elvish Visionary with a +1/+1 counter (the less valuable of the two, so
        // the worst-creature pick alone would take it); Craw Wurm, no engine, is the stock best removal target (red
        // before the fix). The plain tier takes Strix
        Player ai = setup();
        Card strix = addCard("Baleful Strix", ai);
        addCard("Elvish Visionary", ai).setCounters(CounterEnumType.P1P1, 1);
        addCard("Craw Wurm", ai);
        SpellAbility trigger = exileOf(steedInPlay(ai), ai);
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertSame(strix, trigger.getTargets().getFirstTargetedCard());
    }

    @Test
    public void aForcedExileSkipsTheHarmfulAndTheTheft() {
        Player ai = setup();
        addCard("Sunblast Angel", ai);
        addCard("Hostage Taker", ai).addUntilLeavesBattlefield(opposingCreatureInExile(ai));
        Card bears = addCard("Grizzly Bears", ai);
        SpellAbility trigger = exileOf(steedInPlay(ai), ai);
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertSame(bears, trigger.getTargets().getFirstTargetedCard());

        // with the Angel and the marked Taker only: the Taker (tier 2) before the harmful last resort
        Player ai2 = setup();
        addCard("Sunblast Angel", ai2);
        Card taker = addCard("Hostage Taker", ai2);
        taker.addUntilLeavesBattlefield(opposingCreatureInExile(ai2));
        SpellAbility trigger2 = exileOf(steedInPlay(ai2), ai2);
        brains(ai2).doTrigger(trigger2, true);
        AssertJUnit.assertSame(taker, trigger2.getTargets().getFirstTargetedCard());
    }

    @Test
    public void banisherPriestKeepsTheGuard() {
        // a guard, green before and after: an opposing-only exile with no opposing creature stays refused
        Player ai = setup();
        Card priest = addCardToZone("Banisher Priest", ai, ZoneType.Hand);
        AssertJUnit.assertTrue(LegalityGuard.etbWithoutTarget(ai, priest));
    }

    @Test
    public void marduSiegebreakerKeepsItsAlwaysRoute() {
        // a guard: Phantom Steed's rule leaves Mardu Siegebreaker alone. Its own-creature exile carries upstream's
        // AILogic$ ExileToCopy (517475bb4b3; the fork's AILogic$ Always, which named this test, gave way to it), and
        // ChangeZoneAi.doExileToCopyLogic approves it untargeted when no other creature of ours is on the battlefield
        Player ai = setup();
        Card siege = addCard("Mardu Siegebreaker", ai);
        SpellAbility etb = etb(siege);
        AssertJUnit.assertEquals(ApiType.ChangeZone, etb.getApi());
        AssertJUnit.assertEquals("ExileToCopy", etb.getParam("AILogic"));
        etb.setActivatingPlayer(ai);
        etb.resetTargets();
        AssertJUnit.assertTrue(brains(ai).doTrigger(etb, false));
        AssertJUnit.assertEquals(0, etb.getTargets().size());
    }

    // ai: player 1 on the Default profile in its own Main 2, four untapped Islands, and Phantom Steed in hand
    private Player setup() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < 4; i++) {
            addCard("Island", ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    // the decision boards: Flat MC on, player 1 on Default, four Islands, Baleful Strix ours, ten-card libraries,
    // Phantom Steed the only card in hand, in the given phase of our turn or the opponent's
    private Player decisionGame(PhaseType phase, boolean ourTurn) {
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        brains(ai).setUseSimulation(null);
        for (int i = 0; i < 4; i++) {
            addCard("Island", ai);
        }
        addCard("Baleful Strix", ai);
        fillLibrary(ai, 10);
        fillLibrary(opp, 10);
        addCardToZone(CARD, ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(phase, ourTurn ? ai : opp);
        game.getAction().checkStateEffects(true);
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    // an opposing creature a Hostage Taker of ours holds in exile
    private Card opposingCreatureInExile(Player ai) {
        return addCardToZone("Grizzly Bears", opponent(ai), ZoneType.Exile);
    }

    // one Phantom Steed on our battlefield
    private Card steedInPlay(Player ai) {
        return addCard(CARD, ai);
    }

    // the Steed's enters trigger's ability, as it is asked when the trigger is stacked
    private static SpellAbility exileOf(Card steed, Player ai) {
        SpellAbility sa = etb(steed);
        sa.setActivatingPlayer(ai);
        sa.setTriggeringObject(AbilityKey.Card, steed);
        sa.resetTargets();
        return sa;
    }

    private static Card strixOf(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if ("Baleful Strix".equals(c.getName())) {
                return c;
            }
        }
        AssertJUnit.fail("no Baleful Strix in play");
        return null;
    }

    private static Card steedInHand(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                return c;
            }
        }
        AssertJUnit.fail("no " + CARD + " in hand");
        return null;
    }

    private static SpellAbility spell(Player ai) {
        SpellAbility sa = steedInHand(ai).getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        return sa;
    }

    // the ability of the card's one enters trigger
    private static SpellAbility etb(Card card) {
        SpellAbility found = null;
        for (Trigger t : card.getTriggers()) {
            if (t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Destination"))) {
                AssertJUnit.assertNull("more than one enters trigger on " + card, found);
                found = t.ensureAbility();
            }
        }
        AssertJUnit.assertNotNull("no enters trigger on " + card, found);
        return found;
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }
}
