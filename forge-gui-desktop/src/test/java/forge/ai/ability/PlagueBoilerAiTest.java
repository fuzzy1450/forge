package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilAbility;
import forge.ai.ComputerUtilCard;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.PlayerController.BinaryChoiceType;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Plague Boiler (dead-card batch 5, row 47; precon:Power Hungry (C13), held 169 times, never cast). Its AI:RemoveDeck:All
 * hint made every cast and activation a Flat-MC-only play (AiController.isFlatMcOnlyPlay, no readmit row): never
 * approved, never discovered. The hint is dropped and SpecialCardAi.PlagueBoiler owns the card: the cast only while the
 * wipe would win the board now and real mana pays (AiController.canPlayAndPayForFace, both refusals before canPayCost,
 * drawing nothing); the activation (CountersPutOrRemoveAi.checkApiLogic) ADDs at two counters in our Main 2 while the wipe
 * favours us and REMOVEs at two while it clearly hurts us, at the opponent's end step or over the Boiler's own upkeep
 * trigger (AiController's mustRespond hook); the add-or-remove choice (chooseBinary) adds while the wipe favours us.
 * Boards: "behind" = the opponent two Serra Angels and a Shivan Dragon, we one Grizzly Bears; "hurts" = the same cards
 * with the sides swapped; "neutral" = one Grizzly Bears each. Each test asserts its board's wipeFavoursUs/wipeHurtsUs
 * answer first, so a CreatureEvaluator change fails by name. The last method is a guard, green before the fix and after:
 * Clockspinning and Jhoira's Timebug keep the stock answers.
 */
public class PlagueBoilerAiTest extends AITest {

    private static final String CARD = "Plague Boiler";

    @Test
    public void castsWhenBehindOnBoard() throws ReflectiveOperationException {
        // red before the fix on its two pins: the script's hint, and the Flat-MC-only play it made
        Player ai = setup();
        behind(ai);
        flatMc(ai);
        SpellAbility cast = spell(ai);
        assertBehind(ai, cast.getHostCard());
        AssertJUnit.assertFalse("the script still carries AI:RemoveDeck:All",
                ComputerUtilCard.isCardRemAIDeck(cast.getHostCard()));
        AssertJUnit.assertFalse("the cast is a Flat-MC-only play", brains(ai).isFlatMcOnlyPlay(cast));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai));
    }

    @Test
    public void theTurnsApprovedListHoldsTheCast() throws ReflectiveOperationException {
        // red before the fix: the chooser's isFlatMcOnlyPlay continue
        Player ai = setup();
        behind(ai);
        flatMc(ai);
        assertBehind(ai, spell(ai).getHostCard());
        List<SpellAbility> approved = approvedList(ai);
        boolean found = false;
        for (SpellAbility sa : approved) {
            if (sa.isSpell() && CARD.equals(sa.getHostCard().getName())) {
                found = true;
            }
        }
        AssertJUnit.assertTrue("the approved list " + approved + " holds no Boiler cast", found);
    }

    @Test
    public void refusesWhenAheadDrawingNothingBeyondCanPlaySa() throws ReflectiveOperationException {
        Player ai = setup();
        hurts(ai);
        assertHurts(ai, spell(ai).getHostCard());
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai));
        AssertJUnit.assertEquals("the value refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void refusesWhenNeutral() throws ReflectiveOperationException {
        Player ai = setup();
        neutral(ai);
        assertNeutral(ai, spell(ai).getHostCard());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai));
    }

    @Test
    public void refusesUnpayableDrawingNothingBeyondCanPlaySa() throws ReflectiveOperationException {
        // Swamp and Forest make two: G1 refuses {3}, and the refusal adds nothing to canPlaySa's draws (canPayCost's
        // isManaSourceReserved rolls before the fix)
        Player ai = setup("Swamp", "Forest");
        behind(ai);
        assertBehind(ai, spell(ai).getHostCard());
        AssertJUnit.assertFalse(SpecialCardAi.PlagueBoiler.castAffordable(ai, spell(ai)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void castAndActivationReadTheSameBoard() {
        // the Boiler is left out of the losses in hand and on the battlefield alike: it is sacrificed as the cost
        Player ai = setup();
        behind(ai);
        Card inHand = spell(ai).getHostCard();
        int[] atCast = SpecialCardAi.PlagueBoiler.losses(ai, inHand);
        AssertJUnit.assertTrue(SpecialCardAi.PlagueBoiler.wipeFavoursUs(ai, inHand));
        Card inPlay = boilerInPlay(ai, 2);
        int[] atActivation = SpecialCardAi.PlagueBoiler.losses(ai, inPlay);
        AssertJUnit.assertEquals("opponent's loss", atCast[0], atActivation[0]);
        AssertJUnit.assertEquals("our loss", atCast[1], atActivation[1]);
        AssertJUnit.assertTrue(SpecialCardAi.PlagueBoiler.wipeFavoursUs(ai, inPlay));
    }

    @Test
    public void completesTheWipeInMainTwoAtTwoCounters() {
        // red before the fix on its Main-1 half: the stock checkApiLogic's WillPlay
        Player ai = setup();
        behind(ai);
        Card boiler = boilerInPlay(ai, 2);
        assertBehind(ai, boiler);
        SpellAbility act = activation(boiler, ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay,
                SpecialCardAi.PlagueBoiler.considerActivation(ai, act).decision());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, handler(act).checkApiLogic(ai, act).decision());
        AssertJUnit.assertTrue("the choice did not add", chooseAdd(act, boiler));
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals("an ADD in Main 1", AiPlayDecision.CantPlayAi,
                handler(act).checkApiLogic(ai, act).decision());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi,
                SpecialCardAi.PlagueBoiler.considerActivation(ai, act).decision());
    }

    @Test
    public void removesAtTheOpponentsEndStepWhenTheWipeHurtsUs() {
        // red before the fix: the stock choice adds a counter that is not negative
        Player ai = setup();
        hurts(ai);
        Card boiler = boilerInPlay(ai, 2);
        assertHurts(ai, boiler);
        opponentsEndStep(ai);
        SpellAbility act = activation(boiler, ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay,
                SpecialCardAi.PlagueBoiler.considerActivation(ai, act).decision());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, handler(act).checkApiLogic(ai, act).decision());
        AssertJUnit.assertFalse("the choice added", chooseAdd(act, boiler));
    }

    @Test
    public void leavesANeutralBoardToTheUpkeep() {
        // red before the fix: the stock checkApiLogic's WillPlay in every window
        Player ai = setup();
        neutral(ai);
        Card boiler = boilerInPlay(ai, 2);
        assertNeutral(ai, boiler);
        SpellAbility act = activation(boiler, ai);
        opponentsEndStep(ai);
        AssertJUnit.assertEquals("end step", AiPlayDecision.CantPlayAi, handler(act).checkApiLogic(ai, act).decision());
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        AssertJUnit.assertEquals("Main 2", AiPlayDecision.CantPlayAi, handler(act).checkApiLogic(ai, act).decision());
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals("Main 1", AiPlayDecision.CantPlayAi, handler(act).checkApiLogic(ai, act).decision());
    }

    @Test
    public void respondsToItsOwnUpkeepTriggerWhenTheWipeHurtsUs() throws ReflectiveOperationException {
        // red before the fix: with no mustRespond the AI passes over its own stack item (getSpellAbilityToPlay's
        // topOwnedByAI && !mustRespond test, no copy SA in hand)
        Player ai = setup();
        hurts(ai);
        Card boiler = boilerInPlay(ai, 2);
        assertHurts(ai, boiler);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.UPKEEP, ai);
        SpellAbility trig = upkeepTriggerOnStack(boiler, ai);
        AssertJUnit.assertSame(trig, ai.getGame().getStack().peekAbility());
        AssertJUnit.assertTrue(SpecialCardAi.PlagueBoiler.respondsToOwn(ai, trig));
        SpellAbility act = activation(boiler, ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay,
                SpecialCardAi.PlagueBoiler.considerActivation(ai, act).decision());
        brains(ai).setFlatMonteCarloOverride(false);
        SpellAbility chosen = chooseToPlay(ai);
        AssertJUnit.assertNotNull("the AI passed over its own Boiler trigger", chosen);
        AssertJUnit.assertSame(boiler, chosen.getHostCard());
        AssertJUnit.assertEquals(ApiType.AddOrRemoveCounter, chosen.getApi());

        // the "behind" board: the third counter is wanted, so no response
        Player ai2 = setup();
        behind(ai2);
        Card boiler2 = boilerInPlay(ai2, 2);
        assertBehind(ai2, boiler2);
        ai2.getGame().getPhaseHandler().devModeSet(PhaseType.UPKEEP, ai2);
        AssertJUnit.assertFalse(SpecialCardAi.PlagueBoiler.respondsToOwn(ai2, upkeepTriggerOnStack(boiler2, ai2)));

        // another card's upkeep trigger on top, the Boiler out on the "hurts" board: no response
        Player ai3 = setup();
        hurts(ai3);
        boilerInPlay(ai3, 2);
        Card arena = addCard("Phyrexian Arena", ai3);
        ai3.getGame().getPhaseHandler().devModeSet(PhaseType.UPKEEP, ai3);
        AssertJUnit.assertFalse(SpecialCardAi.PlagueBoiler.respondsToOwn(ai3, upkeepTriggerOnStack(arena, ai3)));
    }

    @Test
    public void idleAtOneCounter() {
        Player ai = setup();
        behind(ai);
        Card boiler = boilerInPlay(ai, 1);
        assertBehind(ai, boiler);
        SpellAbility act = activation(boiler, ai);
        AssertJUnit.assertEquals("Main 2", AiPlayDecision.CantPlayAi,
                SpecialCardAi.PlagueBoiler.considerActivation(ai, act).decision());

        Player ai2 = setup();
        hurts(ai2);
        Card boiler2 = boilerInPlay(ai2, 1);
        assertHurts(ai2, boiler2);
        opponentsEndStep(ai2);
        SpellAbility act2 = activation(boiler2, ai2);
        AssertJUnit.assertEquals("end step", AiPlayDecision.CantPlayAi,
                SpecialCardAi.PlagueBoiler.considerActivation(ai2, act2).decision());
    }

    @Test
    public void noRemoveInOurOwnEndStep() {
        // the REMOVE window is the end step before our turn: in our own end step on the "hurts" board, an empty stack,
        // the activation waits
        Player ai = setup();
        hurts(ai);
        Card boiler = boilerInPlay(ai, 2);
        assertHurts(ai, boiler);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, ai);
        AssertJUnit.assertTrue(ai.getGame().getStack().isEmpty());
        AssertJUnit.assertFalse(ai.getGame().getPhaseHandler().isPlayerNextTurn(ai));
        SpellAbility act = activation(boiler, ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi,
                SpecialCardAi.PlagueBoiler.considerActivation(ai, act).decision());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, handler(act).checkApiLogic(ai, act).decision());
    }

    @Test
    public void opposingBoilerKeepsTheStockChoiceOnABehindBoard() {
        // the add-or-remove choice is the rule's only for a Boiler we control: an opponent's Boiler (one counter) from
        // our Clockspinning on the "behind" board, where the wipe would favour us, keeps the stock answer (PLAGUE is not
        // a negative counter: no add)
        Player ai = setup();
        behind(ai);
        Player opponent = ai.getGame().getPlayers().get(0);
        Card theirBoiler = addCard(CARD, opponent);
        theirBoiler.setCounters(CounterEnumType.PLAGUE, 1);
        AssertJUnit.assertTrue("the behind board does not favour the wipe",
                SpecialCardAi.PlagueBoiler.wipeFavoursUs(ai, theirBoiler));
        addCardToZone("Clockspinning", ai, ZoneType.Hand);
        SpellAbility clock = null;
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if ("Clockspinning".equals(c.getName())) {
                clock = c.getFirstSpellAbility();
            }
        }
        AssertJUnit.assertNotNull(clock);
        clock.setActivatingPlayer(ai);
        AssertJUnit.assertFalse("the rule chose for an opposing Boiler", chooseAdd(clock, theirBoiler));
    }

    @Test
    public void unaffordableActivationDrawsNothing() {
        // Swamp and Mountain: no G for {1}{B}{G}
        Player ai = setup("Swamp", "Mountain");
        hurts(ai);
        Card boiler = boilerInPlay(ai, 2);
        assertHurts(ai, boiler);
        opponentsEndStep(ai);
        SpellAbility act = activation(boiler, ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford,
                SpecialCardAi.PlagueBoiler.considerActivation(ai, act).decision());
        AssertJUnit.assertEquals("the decision drew", before, MyRandom.callCount());
    }

    @Test
    public void aNeighbourKeepsTheStockAnswers() {
        // a guard, green before the fix and after: Clockspinning (targeted, doTgt) and Jhoira's Timebug keep the stock
        // checkApiLogic, and the stock chooseBinary on an opponent's Boiler from our Clockspinning answers false (PLAGUE is
        // not a negative counter)
        Player ai = setup();
        Player opponent = ai.getGame().getPlayers().get(0);
        Card theirBoiler = addCard(CARD, opponent);
        theirBoiler.setCounters(CounterEnumType.PLAGUE, 1);
        addCardToZone("Clockspinning", ai, ZoneType.Hand);
        SpellAbility clock = null;
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if ("Clockspinning".equals(c.getName())) {
                clock = c.getFirstSpellAbility();
            }
        }
        clock.setActivatingPlayer(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, handler(clock).checkApiLogic(ai, clock).decision());
        AssertJUnit.assertSame(theirBoiler, clock.getTargets().getFirstTargetedCard());
        AssertJUnit.assertFalse("the stock answer on an opposing Boiler", chooseAdd(clock, theirBoiler));

        Card timebug = addCard("Jhoira's Timebug", ai);
        SpellAbility tb = activation(timebug, ai);
        AssertJUnit.assertEquals(AiPlayDecision.TargetingFailed, handler(tb).checkApiLogic(ai, tb).decision());
        Card bears = addCard("Grizzly Bears", ai);
        bears.setCounters(CounterEnumType.TIME, 1);
        tb.resetTargets();
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, handler(tb).checkApiLogic(ai, tb).decision());
        AssertJUnit.assertSame(bears, tb.getTargets().getFirstTargetedCard());
    }

    // ---- boards

    private void behind(Player ai) {
        Player opponent = ai.getGame().getPlayers().get(0);
        addCard("Serra Angel", opponent);
        addCard("Serra Angel", opponent);
        addCard("Shivan Dragon", opponent);
        addCard("Grizzly Bears", ai);
    }

    private void hurts(Player ai) {
        Player opponent = ai.getGame().getPlayers().get(0);
        addCard("Serra Angel", ai);
        addCard("Serra Angel", ai);
        addCard("Shivan Dragon", ai);
        addCard("Grizzly Bears", opponent);
    }

    private void neutral(Player ai) {
        addCard("Grizzly Bears", ai.getGame().getPlayers().get(0));
        addCard("Grizzly Bears", ai);
    }

    private static void assertBehind(Player ai, Card boiler) {
        AssertJUnit.assertTrue("the behind board does not favour the wipe",
                SpecialCardAi.PlagueBoiler.wipeFavoursUs(ai, boiler));
        AssertJUnit.assertFalse(SpecialCardAi.PlagueBoiler.wipeHurtsUs(ai, boiler));
    }

    private static void assertHurts(Player ai, Card boiler) {
        AssertJUnit.assertTrue("the hurts board does not hurt", SpecialCardAi.PlagueBoiler.wipeHurtsUs(ai, boiler));
        AssertJUnit.assertFalse(SpecialCardAi.PlagueBoiler.wipeFavoursUs(ai, boiler));
    }

    private static void assertNeutral(Player ai, Card boiler) {
        AssertJUnit.assertFalse("the neutral board favours", SpecialCardAi.PlagueBoiler.wipeFavoursUs(ai, boiler));
        AssertJUnit.assertFalse("the neutral board hurts", SpecialCardAi.PlagueBoiler.wipeHurtsUs(ai, boiler));
    }

    // ai: player 1 on the Default profile in its own Main 2, the lands untapped (Swamp, Forest, Mountain unless
    // named), the Boiler in hand
    private Player setup(String... lands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        String[] basics = lands.length == 0 ? new String[] {"Swamp", "Forest", "Mountain"} : lands;
        for (String land : basics) {
            addCard(land, ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    private static void flatMc(Player ai) {
        brains(ai).setFlatMonteCarloOverride(true);
        AssertJUnit.assertTrue(brains(ai).flatMonteCarloActive());
    }

    private Card boilerInPlay(Player ai, int counters) {
        Card boiler = addCard(CARD, ai);
        boiler.setCounters(CounterEnumType.PLAGUE, counters);
        return boiler;
    }

    private static void opponentsEndStep(Player ai) {
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, ai.getGame().getPlayers().get(0));
        AssertJUnit.assertTrue(ai.getGame().getPhaseHandler().isPlayerNextTurn(ai));
    }

    private static SpellAbility activation(Card host, Player ai) {
        for (SpellAbility sa : host.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.AddOrRemoveCounter) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no AddOrRemoveCounter ability on " + host);
        return null;
    }

    // `host`'s upkeep Phase trigger's ability on top of the stack (a test-side write: ensureAbility and the activator),
    // as GiftsUngivenCastCeilingAiTest puts an item there
    private static SpellAbility upkeepTriggerOnStack(Card host, Player ai) {
        for (Trigger t : host.getTriggers()) {
            if (t.getMode() == TriggerType.Phase) {
                SpellAbility sa = t.ensureAbility();
                sa.setActivatingPlayer(ai);
                ai.getGame().getStack().add(sa);
                return ai.getGame().getStack().peekAbility();
            }
        }
        AssertJUnit.fail("no Phase trigger on " + host);
        return null;
    }

    private static CountersPutOrRemoveAi handler(SpellAbility sa) {
        return (CountersPutOrRemoveAi) SpellApiToAi.Converter.get(sa);
    }

    // chooseBinary(AddOrRemove) with params Target = `target`, CounterType = PLAGUE, as CountersPutOrRemoveEffect asks it
    private static boolean chooseAdd(SpellAbility sa, Card target) {
        Map<String, Object> params = new HashMap<>();
        params.put("Target", target);
        params.put("CounterType", CounterEnumType.PLAGUE);
        return handler(sa).chooseBinary(BinaryChoiceType.AddOrRemove, sa, params);
    }

    private static SpellAbility spell(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                SpellAbility sa = c.getFirstSpellAbility();
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no " + CARD + " in hand");
        return null;
    }

    // canPlaySa's draws for the cast, with the host's castSA set first as canPlayAndPayFor sets it before its
    // canPlaySa, so the baseline is the same evaluation
    private static long canPlaySaDraws(Player ai) {
        SpellAbility sa = spell(ai);
        Card host = sa.getHostCard();
        host.setCastSA(sa);
        try {
            long before = MyRandom.callCount();
            AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(sa));
            return MyRandom.callCount() - before;
        } finally {
            host.setCastSA(null);
        }
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
    private static AiPlayDecision canPlayAndPayFor(Player ai) throws ReflectiveOperationException {
        SpellAbility sa = spell(ai);
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }

    // AiController's walk (chooseSpellAbilitiesToPlayFromList, private) over the hand's abilities, skipCounter true,
    // maxResults 10
    @SuppressWarnings("unchecked")
    private static List<SpellAbility> approvedList(Player ai) throws ReflectiveOperationException {
        Method m = AiController.class.getDeclaredMethod("chooseSpellAbilitiesToPlayFromList", List.class,
                boolean.class, int.class);
        m.setAccessible(true);
        List<SpellAbility> all = ComputerUtilAbility.getSpellAbilities(ai.getCardsIn(ZoneType.Hand), ai);
        return (List<SpellAbility>) m.invoke(brains(ai), all, true, 10);
    }

    // AiController's pick for this priority (getSpellAbilityToPlay, private), no early step
    private static SpellAbility chooseToPlay(Player ai) throws ReflectiveOperationException {
        Method m = AiController.class.getDeclaredMethod("getSpellAbilityToPlay", SpellAbility.class);
        m.setAccessible(true);
        return (SpellAbility) m.invoke(brains(ai), (Object) null);
    }
}
