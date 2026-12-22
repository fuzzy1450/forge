package forge.ai;

import forge.game.Game;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.trigger.WrappedAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Don't Blink (dead-card batch 6, row 14). "Until end of turn, if one or more creatures would enter from exile or after
 * being cast from exile, their owners shuffle them into their libraries instead." ({1}{U} instant, Cycling {2}.) Batch
 * 2's SpecialCardAi.DontBlink.consider answered only an opponent's creature spell cast from exile (hasWorthyExileCast):
 * a blink was never read, so an opponent's Momentary Blink, a Restoration Angel trigger or a Flickerwisp return at the
 * end step met CantPlayAi. Evan's ruling of 2026-12-21 ("it also cares about blinking a creature") adds the returns from
 * exile the stack holds (DontBlink.Returns): an opponent's item that returns an opposing creature worth MIN_VALUE or
 * more under an opponent's control is answered; a card of ours in any of them, a pending delayed return of ours, our
 * own exile cast or a return the scan cannot name vetoes. Part 2: while the cast answers the stack, the cycle the
 * heuristics refused is not discovered for the rollouts (AiController.isLegalDiscovery, DontBlinkCycling.heldForCast),
 * where the census's one window (deal d92b51622682a) was cycled. Everything here goes through stock entries (canPlaySa,
 * DontBlink.consider, isLegalDiscovery, DontBlinkCycling.cycles), so the class compiles and runs on the code before the
 * fix. Red before the fix: the three blinks and the waiting cycle. Guards, green before and after: our stolen creature,
 * our creature waiting in a delayed return, Living Death below the blink, a cheap creature, our own turn, the exile-cast
 * window of batch 2, the decline's draws, the cycle outside the window, batch 4's end-step cycle (part 48A) and a return
 * whose card left exile. Guards too, but for their positive controls, red before the fix: the two vetoes beside a blink
 * worth answering (our stolen creature's blink, our own creature spell cast from exile). The seat plays the Default
 * profile under Flat MC, as the stored games do.
 */
public class DontBlinkReturnsAiTest extends AITest {

    private static final String CARD = "Don't Blink";
    private static final String ANGEL = "Serra Angel";

    @Test
    public void answersTheirMomentaryBlinkOfTheirAngel() {
        // red before the fix: hasWorthyExileCast read only creature spells cast from exile (CantPlayAi)
        Player ai = setup();
        Player opp = opponent(ai);
        Card angel = addCard(ANGEL, opp);
        castOntoStack(opp, "Momentary Blink", angel);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(cast(ai)));
    }

    @Test
    public void answersTheirRestorationAngelTrigger() {
        // red before the fix. The trigger's target is a non-Angel, as its ValidTgts$ Creature.nonAngel+YouCtrl asks:
        // their Air Elemental, returned under their own control (GainControl$ True)
        Player ai = setup();
        Player opp = opponent(ai);
        Card elemental = addCard("Air Elemental", opp);
        Card restoration = addCard("Restoration Angel", opp);
        Trigger trigger = entersTrigger(restoration);
        SpellAbility blink = trigger.ensureAbility();
        AssertJUnit.assertEquals(ApiType.ChangeZone, blink.getApi());
        blink.setActivatingPlayer(opp);
        blink.getTargets().add(elemental);
        ai.getGame().getStack().add(new WrappedAbility(trigger, blink, opp));
        AssertJUnit.assertEquals(1, ai.getGame().getStack().size());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(cast(ai)));
    }

    @Test
    public void answersTheirDelayedReturnAtTheEndStep() {
        // red before the fix. The real exile and the real delayed trigger: their Flickerwisp's enters ability resolved
        // at their Serra Angel, then their end step with the registered return wrapped onto the stack
        Player ai = setup();
        Player opp = opponent(ai);
        Card angel = addCard(ANGEL, opp);
        Trigger delayed = flickerwispExiles(opp, angel);
        theirEndStep(ai);
        returnOntoStack(opp, delayed);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(cast(ai)));
    }

    @Test
    public void declinesTheirBlinkOfOurStolenCreature() {
        // a guard: our Serra Angel under their control returns under its owner's, ours, and would be shuffled
        Player ai = setup();
        Player opp = opponent(ai);
        Game game = ai.getGame();
        Card ours = createCard(ANGEL, ai);
        ours.setGameTimestamp(game.getNextTimestamp());
        ours.setController(opp, game.getNextTimestamp());
        opp.getZone(ZoneType.Battlefield).add(ours);
        AssertJUnit.assertSame(opp, ours.getController());
        AssertJUnit.assertSame(ai, ours.getOwner());
        castOntoStack(opp, "Momentary Blink", ours);
        declines(ai);
    }

    @Test
    public void declinesWhileOurCreatureWaitsToReturn() {
        // a guard: test 1's board, and our Serra Angel exiled by their resolved Flickerwisp ability, waiting in a delayed
        // return of ours that the effect would shuffle
        Player ai = setup();
        Player opp = opponent(ai);
        Card ours = addCard(ANGEL, ai);
        flickerwispExiles(opp, ours);
        Card theirs = addCard(ANGEL, opp);
        castOntoStack(opp, "Momentary Blink", theirs);
        declines(ai);
    }

    @Test
    public void declinesTheirLivingDeath() {
        // a guard: test 1's board with their Living Death below the blink, whose return of a Remembered set filled at
        // resolution the scan cannot name
        Player ai = setup();
        Player opp = opponent(ai);
        Card angel = addCard(ANGEL, opp);
        castOntoStack(opp, "Living Death", null);
        castOntoStack(opp, "Momentary Blink", angel);
        AssertJUnit.assertEquals(2, ai.getGame().getStack().size());
        declines(ai);
    }

    @Test
    public void declinesTheirBlinkOfACheapCreature() {
        // a guard: their Memnite evaluates under MIN_VALUE
        Player ai = setup();
        Player opp = opponent(ai);
        Card memnite = addCard("Memnite", opp);
        AssertJUnit.assertTrue(ComputerUtilCard.evaluateCreature(memnite) < SpecialCardAi.DontBlink.MIN_VALUE);
        castOntoStack(opp, "Momentary Blink", memnite);
        declines(ai);
    }

    @Test
    public void staysOffOurTurn() {
        // a guard: test 1's board in our own Main 1
        Player ai = setup();
        Player opp = opponent(ai);
        Card angel = addCard(ANGEL, opp);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        ai.getGame().getAction().checkStateEffects(true);
        castOntoStack(opp, "Momentary Blink", angel);
        declines(ai);
    }

    @Test
    public void keepsTheExileCastWindow() {
        // a guard, green before the fix and after: batch 2's window, their creature spell cast from exile
        Player ai = setup();
        creatureSpellOnStack(opponent(ai), ZoneType.Exile);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(cast(ai)));
    }

    @Test
    public void aDeclineDrawsNothing() {
        // a pin: on test 7's board the decline draws no random number
        Player ai = setup();
        Player opp = opponent(ai);
        Card memnite = addCard("Memnite", opp);
        castOntoStack(opp, "Momentary Blink", memnite);
        SpellAbility cast = cast(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, SpecialCardAi.DontBlink.consider(ai, cast).decision());
        AssertJUnit.assertEquals("the decline drew", before, MyRandom.callCount());
    }

    @Test
    public void theCycleWaitsWhileTheCastAnswers() {
        // red before the fix: the cycle the heuristics refused was discovered for the rollouts beside the approved cast
        // (deal d92b51622682a T27, where the rollouts took it)
        Player ai = setup();
        creatureSpellOnStack(opponent(ai), ZoneType.Exile);
        SpellAbility cast = cast(ai);
        AssertJUnit.assertSame("the cast is not stamped as the engine's list stamps it", ai, cast.getActivatingPlayer());
        AssertJUnit.assertEquals("the cast's window did not open", AiPlayDecision.WillPlay,
                SpecialCardAi.DontBlink.consider(ai, cast).decision());
        AssertJUnit.assertFalse("the cycle was discovered while the cast answers the stack",
                brains(ai).isLegalDiscovery(cycle(ai), AiPlayDecision.CostNotAcceptable));
    }

    @Test
    public void theCycleIsStillDiscoveredOutsideTheWindow() {
        // a guard, green before the fix and after: their Serra Angel cast from hand; the cast does not answer it, and the
        // cycle is discovered as before
        Player ai = setup();
        creatureSpellOnStack(opponent(ai), ZoneType.Hand);
        SpellAbility cast = cast(ai);
        AssertJUnit.assertSame(ai, cast.getActivatingPlayer());
        AssertJUnit.assertEquals("the cast's window opened", AiPlayDecision.CantPlayAi,
                SpecialCardAi.DontBlink.consider(ai, cast).decision());
        AssertJUnit.assertTrue("the cycle is no longer discovered",
                brains(ai).isLegalDiscovery(cycle(ai), AiPlayDecision.CostNotAcceptable));
    }

    @Test
    public void theEndStepCycleStands() {
        // a guard, green before the fix and after: batch 4's cycle at the end step of the opponent right before our turn,
        // on an empty stack (part 48A)
        Player ai = setup();
        theirEndStep(ai);
        AssertJUnit.assertTrue(ai.getGame().getStack().isEmpty());
        SpellAbility cycle = cycle(ai);
        AssertJUnit.assertTrue(SpecialCardAi.DontBlinkCycling.cycles(ai, cycle, cycle.getHostCard()));
    }

    @Test
    public void aReturnWhoseCardLeftExileDeclines() {
        // a guard: test 3's construction with their exiled Serra Angel moved to their graveyard before the end step; the
        // return would find nothing
        Player ai = setup();
        Player opp = opponent(ai);
        Game game = ai.getGame();
        Card angel = addCard(ANGEL, opp);
        Trigger delayed = flickerwispExiles(opp, angel);
        Card exiled = null;
        for (Card c : opp.getCardsIn(ZoneType.Exile)) {
            if (ANGEL.equals(c.getName())) {
                exiled = c;
            }
        }
        AssertJUnit.assertNotNull("no Serra Angel in their exile", exiled);
        game.getAction().moveToGraveyard(exiled, null);
        AssertJUnit.assertEquals(1, countCardsWithName(game, ANGEL, ZoneType.Graveyard));
        AssertJUnit.assertEquals(0, countCardsWithName(game, ANGEL, ZoneType.Exile));
        theirEndStep(ai);
        returnOntoStack(opp, delayed);
        declines(ai);
    }

    @Test
    public void declinesTheirBlinkOfOursBesideTheirWorthyBlink() {
        // a guard of the owner's veto (Returns.note): test 4's blink of our stolen Serra Angel, and above it their
        // blink of a Serra Angel of their own. The second is worth answering, so nothing but the veto refuses; on test
        // 4's board no return is worthy, and the cast is refused without the veto too
        Player ai = setup();
        Player opp = opponent(ai);
        Game game = ai.getGame();
        Card ours = createCard(ANGEL, ai);
        ours.setGameTimestamp(game.getNextTimestamp());
        ours.setController(opp, game.getNextTimestamp());
        opp.getZone(ZoneType.Battlefield).add(ours);
        AssertJUnit.assertSame(opp, ours.getController());
        AssertJUnit.assertSame(ai, ours.getOwner());
        castOntoStack(opp, "Momentary Blink", ours);
        Card theirs = addCard(ANGEL, opp);
        castOntoStack(opp, "Momentary Blink", theirs);
        AssertJUnit.assertEquals(2, game.getStack().size());
        declines(ai);

        // the positive control, red before the fix: a second Serra Angel of theirs in our Angel's place, and the cast
        // answers the same two blinks
        Player twin = setup();
        Player twinOpp = opponent(twin);
        castOntoStack(twinOpp, "Momentary Blink", addCard(ANGEL, twinOpp));
        castOntoStack(twinOpp, "Momentary Blink", addCard(ANGEL, twinOpp));
        AssertJUnit.assertEquals(2, twin.getGame().getStack().size());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(twin).canPlaySa(cast(twin)));
    }

    @Test
    public void declinesWhileOurExileCastCreatureIsOnTheStack() {
        // a guard of the scan's own veto (Returns.scan): test 1's board with our Serra Angel, cast from exile, on the
        // stack below the blink; the effect would shuffle it too. hasWorthyExileCast holds the same veto, but consider
        // asks it only when no return is worthy
        Player ai = setup();
        Player opp = opponent(ai);
        Card theirs = addCard(ANGEL, opp);
        creatureSpellOnStack(ai, ZoneType.Exile);
        castOntoStack(opp, "Momentary Blink", theirs);
        AssertJUnit.assertEquals(2, ai.getGame().getStack().size());
        declines(ai);

        // the positive control, red before the fix: our Serra Angel cast from hand is out of the effect's reach, and
        // the cast answers the blink above it
        Player twin = setup();
        Player twinOpp = opponent(twin);
        Card twinTheirs = addCard(ANGEL, twinOpp);
        creatureSpellOnStack(twin, ZoneType.Hand);
        castOntoStack(twinOpp, "Momentary Blink", twinTheirs);
        AssertJUnit.assertEquals(2, twin.getGame().getStack().size());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(twin).canPlaySa(cast(twin)));
    }

    // ai: player 1 on the Default profile with Flat MC on, two untapped Islands and Don't Blink in hand, ten cards in
    // each library, in the opponent's (player 0's) Main 1
    private Player setup() {
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        AssertJUnit.assertTrue("Flat MC is off for the seat", brains(ai).flatMonteCarloActive());
        addCards("Island", 2, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        fillLibrary(ai, 10);
        fillLibrary(opponent(ai), 10);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opponent(ai));
        game.getAction().checkStateEffects(true);
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    // the end step of the opponent whose turn comes right before ours
    private static void theirEndStep(Player ai) {
        Game game = ai.getGame();
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opponent(ai));
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertEquals(ai, game.getPhaseHandler().getNextTurn());
    }

    // `name`'s spell on the stack, cast by `caster` at `target` when there is one (unpaid: only the stack's contents
    // matter here)
    private SpellAbility castOntoStack(Player caster, String name, Card target) {
        Game game = caster.getGame();
        Card card = createCard(name, caster);
        card.setGameTimestamp(game.getNextTimestamp());
        game.getStackZone().add(card);
        SpellAbility spell = card.getFirstSpellAbility();
        spell.setActivatingPlayer(caster);
        if (target != null) {
            spell.getTargets().add(target);
        }
        game.getStack().add(spell);
        AssertJUnit.assertEquals(caster, game.getStack().peekAbility().getActivatingPlayer());
        return spell;
    }

    // `caster`'s Serra Angel spell on the stack, cast from `from`: castSA and castFrom set as a cast sets them
    private void creatureSpellOnStack(Player caster, ZoneType from) {
        SpellAbility spell = castOntoStack(caster, ANGEL, null);
        AssertJUnit.assertEquals(ApiType.PermanentCreature, spell.getApi());
        Card host = spell.getHostCard();
        host.setCastSA(spell);
        host.setCastFrom(caster.getZone(from));
    }

    // their Flickerwisp's enters ability aimed at `target` and resolved: the real exile and the real delayed return,
    // which is returned
    private Trigger flickerwispExiles(Player opp, Card target) {
        Game game = opp.getGame();
        Card wisp = addCard("Flickerwisp", opp);
        SpellAbility exile = entersTrigger(wisp).ensureAbility();
        exile.setActivatingPlayer(opp);
        exile.getTargets().add(target);
        AbilityUtils.resolve(exile);
        AssertJUnit.assertEquals(target.getName() + " not exiled:\n" + gameStateToString(game), 1,
                countCardsWithName(game, target.getName(), ZoneType.Exile));
        AssertJUnit.assertEquals("delayed triggers", 1, game.getTriggerHandler().getDelayedTriggersView().size());
        Trigger delayed = game.getTriggerHandler().getDelayedTriggersView().get(0);
        AssertJUnit.assertNotNull("the delayed return has no ability", delayed.getOverridingAbility());
        AssertJUnit.assertEquals(1, delayed.getTriggerRemembered().size());
        return delayed;
    }

    // the delayed return's ability wrapped onto the stack, as the trigger handler wraps it at the end step
    private static void returnOntoStack(Player opp, Trigger delayed) {
        Game game = opp.getGame();
        SpellAbility ret = delayed.getOverridingAbility();
        AssertJUnit.assertEquals(ApiType.ChangeZone, ret.getApi());
        ret.setActivatingPlayer(opp);
        game.getStack().add(new WrappedAbility(delayed, ret, opp));
        AssertJUnit.assertEquals(1, game.getStack().size());
    }

    // the card's one enters trigger
    private static Trigger entersTrigger(Card card) {
        Trigger found = null;
        for (Trigger t : card.getTriggers()) {
            if (t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Destination"))) {
                AssertJUnit.assertNull("more than one enters trigger on " + card, found);
                found = t;
            }
        }
        AssertJUnit.assertNotNull("no enters trigger on " + card, found);
        return found;
    }

    // the cast, from the card's possible abilities, which stamp the AI as the engine's list does
    // (Card.getAllPossibleAbilities)
    private static SpellAbility cast(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                for (SpellAbility sa : c.getAllPossibleAbilities(ai, true)) {
                    if (sa.isSpell() && sa.getApi() == ApiType.Effect) {
                        return sa;
                    }
                }
            }
        }
        AssertJUnit.fail("no cast of " + CARD + " in hand");
        return null;
    }

    // the card's cycling ability, its activator the AI
    private static SpellAbility cycle(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                for (SpellAbility sa : c.getAllSpellAbilities()) {
                    if (sa.isCycling()) {
                        sa.setActivatingPlayer(ai);
                        return sa;
                    }
                }
            }
        }
        AssertJUnit.fail("no cycling of " + CARD + " in hand");
        return null;
    }

    // a guard's answer: consider and canPlaySa both refuse
    private static void declines(Player ai) {
        SpellAbility cast = cast(ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, SpecialCardAi.DontBlink.consider(ai, cast).decision());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(cast));
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }
}
