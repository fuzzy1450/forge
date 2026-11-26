package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Random;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.simulation.LegalityGuard;
import forge.card.CardStateName;
import forge.game.Game;
import forge.game.GameActionUtil;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardLists;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.AlternativeCost;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Green Slime (dead-card batch 5, row 44). A Flash 2/2 whose enters trigger counters target activated or triggered
 * ability from an artifact or enchantment source and destroys that permanent. LegalityGuard.etbWithoutTarget vetoed
 * every cast (BadEtbEffects at saSideEffects): its candidate list (TargetRestrictions.getAllCandidates) holds players
 * and cards only, and the trigger's TargetType$ Activated,Triggered refuses every card, so it never saw the ability
 * on the stack it aims at. The fix (SpecialCardAi.GreenSlime and three name gates: etbWithoutTarget,
 * CounterAi.doTriggerNoCost, PermanentCreatureAi.checkPhaseRestrictions) opens one window: an opponent's activated
 * or triggered ability on the stack whose artifact or enchantment source is still on the battlefield, the same
 * object, under an opponent's control and destructible, so the counter also destroys it; the trigger takes the most
 * valuable such source. The board: the opponent (player 0) has activated Icy Manipulator at our Grizzly Bears in
 * their Main 1; the AI (player 1, Default profile) has three untapped Forests and Green Slime in hand. Guards, green
 * before the fix and after: an empty stack, our own ability, a sacrificed source, a flickered source, our own spell on
 * top, and Voidmage Husher's veto.
 */
public class GreenSlimeCastAiTest extends AITest {

    private static final String CARD = "Green Slime";

    @Test
    public void castsInResponseToAnOpposingArtifactAbility() throws ReflectiveOperationException {
        // red before the fix: BadEtbEffects at etbWithoutTarget
        Player ai = setup(3);
        icyAtOurBears(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, spell(ai)));
    }

    @Test
    public void theEtbCounterPathOffersIt() {
        // checkETBEffects (the dry run) passed before the fix too; etbWithoutTarget answered true before (red)
        Player ai = setup(3);
        icyAtOurBears(ai);
        SpellAbility cast = spell(ai);
        AssertJUnit.assertTrue("the dry run refused the counter",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, ApiType.Counter));
        AssertJUnit.assertFalse("etbWithoutTarget vetoed the cast", LegalityGuard.etbWithoutTarget(ai, cast.getHostCard()));
    }

    @Test
    public void theTriggerAimsAtTheArtifactAbility() {
        // red before the fix: the stock chooser keeps the highest PlayRelevance.stackValue, the gone Clue's {2} (140)
        // over Icy's {1} (100), and the counter destroys nothing
        Player ai = setup(3);
        Game game = ai.getGame();
        Player opp = opponent(ai);
        SpellAbility icyActivation = icyAtOurBears(ai);
        sacrificedClueActivation(opp);
        AssertJUnit.assertEquals(2, game.getStack().size());

        game.getAction().moveToPlay(spell(ai).getHostCard(), null, null);
        game.getAction().checkStateEffects(true);
        game.getStack().addAllTriggeredAbilitiesToStack();
        AssertJUnit.assertEquals("the enters trigger is on the stack", 3, game.getStack().size());
        SpellAbility trigger = game.getStack().peekAbility();
        AssertJUnit.assertEquals(ApiType.Counter, trigger.getApi());
        AssertJUnit.assertSame("the trigger aims elsewhere", icyActivation, trigger.getTargets().getFirstTargetedSpell());

        game.getStack().resolveStack();
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertEquals("Icy Manipulator is still in play", 0, countCardsWithName(game, "Icy Manipulator"));
        AssertJUnit.assertEquals("Icy Manipulator is not in the opponent's graveyard", 1,
                CardLists.filter(opp.getCardsIn(ZoneType.Graveyard), c -> "Icy Manipulator".equals(c.getName())).size());
    }

    @Test
    public void theTurnDecisionCastsIt() {
        // red before the fix: the priority pass offered no Green Slime cast
        Player ai = setup(3);
        icyAtOurBears(ai);
        Card slime = spell(ai).getHostCard();
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("no play in response to the Icy activation", plays);
        AssertJUnit.assertFalse("no play in response to the Icy activation", plays.isEmpty());
        AssertJUnit.assertSame(slime, plays.get(0).getHostCard());
        AssertJUnit.assertTrue(plays.get(0).isSpell());
    }

    @Test
    public void ourOwnSpellOnTopNoCast() {
        // a guard: with our own instant on top of the Icy activation the AI lets its own spell resolve first
        Player ai = setup(3);
        Game game = ai.getGame();
        icyAtOurBears(ai);
        Card bears = findCardWithName(game, "Grizzly Bears");
        SpellAbility growth = addCardToZone("Giant Growth", ai, ZoneType.Hand).getFirstSpellAbility();
        growth.setActivatingPlayer(ai);
        growth.getTargets().add(bears);
        game.getStack().add(growth);
        Card slime = spell(ai).getHostCard();
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertTrue("Green Slime was cast above our own spell: " + plays,
                plays == null || plays.stream().noneMatch(p -> p.getHostCard() == slime));
    }

    @Test
    public void castsForetoldFromExile() throws ReflectiveOperationException {
        // red before the fix: BadEtbEffects. A Slime foretold on an earlier turn (face down in exile, as the foretell
        // action leaves it), one Forest for its {G}, the Icy activation on the stack
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = opponent(ai);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCard("Forest", ai);
        addCard("Grizzly Bears", ai);
        addCard("Icy Manipulator", opp);
        Card slime = addCardToZone(CARD, ai, ZoneType.Exile);
        slime.setForetold(true);
        slime.turnFaceDown(true);
        slime.addMayLookFaceDownExile(ai);
        slime.setTurnInZone(0);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opp);
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertFalse(slime.enteredThisTurn());
        icyAtOurBears(ai);

        SpellAbility foretold = foretoldCast(ai, slime);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, foretold));

        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("no play in response to the Icy activation", plays);
        AssertJUnit.assertFalse("no play in response to the Icy activation", plays.isEmpty());
        AssertJUnit.assertSame(slime, plays.get(0).getHostCard());
        AssertJUnit.assertEquals(AlternativeCost.Foretold, plays.get(0).getAlternativeCost());
    }

    @Test
    public void emptyStackNoCast() throws ReflectiveOperationException {
        // a guard: the opponent's end step before our turn, nothing on the stack; the vanilla flash body is not cast
        Player ai = setup(3);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opponent(ai));
        AssertJUnit.assertSame(ai, ai.getGame().getPhaseHandler().getNextTurn());
        AssertJUnit.assertTrue(ai.getGame().getStack().isEmpty());
        assertNoCast(canPlayAndPayFor(ai, spell(ai)));
    }

    @Test
    public void ourOwnAbilityNoCast() throws ReflectiveOperationException {
        // a guard: our own Icy activation at the opponent's creature is nothing to counter
        Player ai = setup(3);
        Player opp = opponent(ai);
        Card ourIcy = addCard("Icy Manipulator", ai);
        Card theirBears = addCard("Grizzly Bears", opp);
        activate(ai, ourIcy, theirBears);
        assertNoCast(canPlayAndPayFor(ai, spell(ai)));
    }

    @Test
    public void aSacrificedSourceNoCast() throws ReflectiveOperationException {
        // a guard: the opponent's Clue activation ({2}, Sacrifice: draw), the Clue gone: nothing would be destroyed
        Player ai = setup(3);
        sacrificedClueActivation(opponent(ai));
        assertNoCast(canPlayAndPayFor(ai, spell(ai)));
    }

    @Test
    public void aFlickeredSourceNoCast() throws ReflectiveOperationException {
        // a guard: Icy Manipulator left and came back after its activation (same id, new timestamp): the counter would
        // destroy the old object, which is gone
        Player ai = setup(3);
        Game game = ai.getGame();
        Card icy = findCardWithName(game, "Icy Manipulator");
        icyAtOurBears(ai);
        Card exiled = game.getAction().exile(icy, null, null);
        Card back = game.getAction().moveToPlay(exiled, null, null);
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertEquals(icy.getId(), back.getId());
        AssertJUnit.assertTrue(back.isInPlay());
        AssertJUnit.assertFalse(back.equalsWithGameTimestamp(icy));

        SpellAbility etb = etb(spell(ai).getHostCard());
        etb.setActivatingPlayer(ai);
        AssertJUnit.assertNull(SpecialCardAi.GreenSlime.bestTarget(ai, etb));
        assertNoCast(canPlayAndPayFor(ai, spell(ai)));
    }

    @Test
    public void drawsNothing() {
        Player ai = setup(3);
        icyAtOurBears(ai);
        SpellAbility cast = spell(ai);
        SpellAbility etb = etb(cast.getHostCard());
        etb.setActivatingPlayer(ai);
        long before = MyRandom.callCount();
        SpecialCardAi.GreenSlime.considerCastTiming(ai, cast);
        SpecialCardAi.GreenSlime.bestTarget(ai, etb);
        AssertJUnit.assertEquals("the rule drew", before, MyRandom.callCount());
    }

    @Test
    public void voidmageHusherKeepsTheVeto() throws ReflectiveOperationException {
        // a neighbour guard, green before the fix and after: an enters trigger of the same shape (counter target
        // activated ability), another name, on the same board
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < 4; i++) {
            addCard("Island", ai);
        }
        addCard("Grizzly Bears", ai);
        addCard("Icy Manipulator", opponent(ai));
        Card husher = addCardToZone("Voidmage Husher", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opponent(ai));
        game.getAction().checkStateEffects(true);
        icyAtOurBears(ai);
        SpellAbility cast = husher.getFirstSpellAbility();
        cast.setActivatingPlayer(ai);
        AssertJUnit.assertEquals(ApiType.Counter, etb(husher).getApi());
        AssertJUnit.assertTrue(LegalityGuard.etbWithoutTarget(ai, husher));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, canPlayAndPayFor(ai, cast));
    }

    // ai: player 1 on the Default profile, `forests` untapped Forests, Grizzly Bears and Green Slime in hand; the
    // opponent (player 0) controls Icy Manipulator and it is their Main 1
    private Player setup(int forests) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < forests; i++) {
            addCard("Forest", ai);
        }
        addCard("Grizzly Bears", ai);
        addCard("Icy Manipulator", opponent(ai));
        addCardToZone(CARD, ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opponent(ai));
        game.getAction().checkStateEffects(true);
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    // the opponent's Icy Manipulator activation at our Grizzly Bears, on top of the stack
    private SpellAbility icyAtOurBears(Player ai) {
        Game game = ai.getGame();
        Card icy = null;
        Card bears = null;
        for (Card c : game.getCardsIn(ZoneType.Battlefield)) {
            if ("Icy Manipulator".equals(c.getName()) && c.getController() == opponent(ai)) {
                icy = c;
            }
            if ("Grizzly Bears".equals(c.getName()) && c.getController() == ai) {
                bears = c;
            }
        }
        AssertJUnit.assertNotNull(icy);
        AssertJUnit.assertNotNull(bears);
        return activate(opponent(ai), icy, bears);
    }

    // the opponent's Clue activation, the Clue then sacrificed (gone from the battlefield), on top of the stack
    private SpellAbility sacrificedClueActivation(Player opp) {
        Game game = opp.getGame();
        Card clue = addToken("c_a_clue_draw", opp);
        SpellAbility draw = activate(opp, clue, null);
        game.getAction().moveToGraveyard(clue, null);
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertFalse(opp.getZone(ZoneType.Battlefield).contains(clue));
        return draw;
    }

    // `source`'s first non-mana activated ability, activated by `activator` at `target` (none when null), on top of
    // the stack, no cost paid; answers the stack's item
    private static SpellAbility activate(Player activator, Card source, Card target) {
        SpellAbility ability = null;
        for (SpellAbility sa : source.getSpellAbilities()) {
            if (sa.isActivatedAbility() && !sa.isManaAbility()) {
                ability = sa;
                break;
            }
        }
        AssertJUnit.assertNotNull("no activated ability on " + source, ability);
        ability.setActivatingPlayer(activator);
        if (target != null) {
            ability.getTargets().add(target);
        }
        activator.getGame().getStack().add(ability);
        // the stack holds its own copy of an activated ability: that object is what a counter targets
        return activator.getGame().getStack().peekAbility();
    }

    // the Foretold alternative of the face-down Slime's cast
    private static SpellAbility foretoldCast(Player ai, Card slime) {
        SpellAbility original = slime.getState(CardStateName.Original).getFirstSpellAbility();
        for (SpellAbility sa : GameActionUtil.getAlternativeCosts(original, ai, false)) {
            if (sa.getAlternativeCost() == AlternativeCost.Foretold) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no Foretold cast of the exiled Slime");
        return null;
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

    private static void assertNoCast(AiPlayDecision decision) {
        AssertJUnit.assertTrue("the cast was approved", decision != AiPlayDecision.WillPlay);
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
