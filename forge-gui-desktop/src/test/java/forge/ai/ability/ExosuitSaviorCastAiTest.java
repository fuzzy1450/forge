package forge.ai.ability;

import java.lang.reflect.Method;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Exosuit Savior (dead-card batch 5, row 43). "When this creature enters, return up to one other target permanent you
 * control to its owner's hand." The cast-time dry run (AiController.checkETBEffectsPreparedCard, doTrigger(exSA,
 * false)) reached ChangeZoneAi.knownOriginTriggerAI, whose isPreferredTarget keeps only opponents' cards from a list of
 * our own permanents and refused: BadEtbEffects on every board. The name-gated rule SpecialCardAi.ExosuitSavior, routed
 * from ChangeZoneAi.doTriggerNoCost, approves the dry run with no target (up to one) and, on the stack (mandatory),
 * returns a permanent only when it saves it from a threat or replays an enters trigger with the mana still available to
 * cast it again now: never a land, a token, the commander, a modified permanent, an exiler, an own-bounce card or a mana
 * source. Stickytongue Sentinel, byte-identical in its trigger, keeps the stock veto (a guard, green before and after).
 */
public class ExosuitSaviorCastAiTest extends AITest {

    private static final String CARD = "Exosuit Savior";

    @Test
    public void castsOnAnEmptyBoard() {
        // red before the fix: canPlaySa answered BadEtbEffects (the dry run kept only opponents' cards)
        Player ai = setup(CARD, "Plains", 3);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void castsWithOnlyOurLandsAndAToken() {
        // the dry run never needs a target: up to one, none is legal
        Player ai = setup(CARD, "Plains", 3);
        addToken("w_1_1_soldier", ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void aiChoosesTheSaviorInMainTwo() throws ReflectiveOperationException {
        // the decision-level entry the playable list uses; red before the fix: BadEtbEffects
        Player ai = setup(CARD, "Plains", 3);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theTriggerReturnsAnEnterTriggerPermanentWeCanRecast() {
        // three of six Plains paid for the Savior; the other three re-cast Wall of Omens ({1}{W}) for its draw.
        // Red before the fix: the stock mandatory trigger targets nothing
        Player ai = setup(CARD, "Plains", 6);
        tapLands(ai, 3);
        Card wall = addCard("Wall of Omens", ai);
        SpellAbility trigger = stackedTrigger(ai);
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertEquals(1, trigger.getTargets().size());
        AssertJUnit.assertSame(wall, trigger.getTargets().getFirstTargetedCard());
    }

    @Test
    public void theTriggerReturnsNothingWithoutTheManaToRecast() {
        // every Plains paid for the Savior: Wall of Omens could not be cast again this turn
        Player ai = setup(CARD, "Plains", 3);
        tapLands(ai, 3);
        addCard("Wall of Omens", ai);
        SpellAbility trigger = stackedTrigger(ai);
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertEquals(0, trigger.getTargets().size());
    }

    @Test
    public void theTriggerReturnsNothingOneManaShortOfTheRecast() {
        // the recast boundary: three of four Plains paid for the Savior, and the one left is a mana short of Wall of
        // Omens ({1}{W})
        Player ai = setup(CARD, "Plains", 4);
        tapLands(ai, 3);
        addCard("Wall of Omens", ai);
        SpellAbility trigger = stackedTrigger(ai);
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertEquals(0, trigger.getTargets().size());
    }

    @Test
    public void neverReturnsALandATokenOrTheCommander() {
        // the commander is a Wall of Omens the mana would re-cast: the commander exclusion alone keeps it
        Player ai = setup(CARD, "Plains", 6);
        tapLands(ai, 3);
        addToken("w_1_1_soldier", ai);
        addCard("Wall of Omens", ai).setCommander(true);
        SpellAbility trigger = stackedTrigger(ai);
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertEquals(0, trigger.getTargets().size());

        // the control: the same board with the Wall not our commander returns the Wall
        Player ai2 = setup(CARD, "Plains", 6);
        tapLands(ai2, 3);
        addToken("w_1_1_soldier", ai2);
        Card wall = addCard("Wall of Omens", ai2);
        SpellAbility trigger2 = stackedTrigger(ai2);
        brains(ai2).doTrigger(trigger2, true);
        AssertJUnit.assertSame(wall, trigger2.getTargets().getFirstTargetedCard());
    }

    @Test
    public void neverReturnsAnExilerOrAnOwnBounceCard() {
        // Journey to Nowhere holding an opposing Grizzly Bears (the Bears would come back), Oblivion Ring, and two
        // own-bounce cards (Mischievous Pup, Stockpiling Celebrant: a re-cast would only bounce again)
        Player ai = setup(CARD, "Plains", 6);
        tapLands(ai, 3);
        Player opponent = ai.getGame().getPlayers().get(0);
        Card bears = addCardToZone("Grizzly Bears", opponent, ZoneType.Exile);
        Card journey = addCard("Journey to Nowhere", ai);
        journey.addExiledCard(bears);
        bears.setExiledWith(journey);
        addCard("Oblivion Ring", ai);
        addCard("Mischievous Pup", ai);
        addCard("Stockpiling Celebrant", ai);
        SpellAbility trigger = stackedTrigger(ai);
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertEquals(0, trigger.getTargets().size());

        // the control: a Wall of Omens beside them is the one returned
        Card wall = addCard("Wall of Omens", ai);
        SpellAbility trigger2 = stackedTrigger(ai);
        brains(ai).doTrigger(trigger2, true);
        AssertJUnit.assertSame(wall, trigger2.getTargets().getFirstTargetedCard());
    }

    @Test
    public void neverReturnsAModifiedCreature() {
        // our Skullclamp on Wall of Omens (the Equipment would stay behind), then a +1/+1 counter: no target; the same
        // board with the Skullclamp unattached returns the Wall
        Player ai = setup(CARD, "Plains", 6);
        tapLands(ai, 3);
        Card wall = addCard("Wall of Omens", ai);
        Card clamp = addCard("Skullclamp", ai);
        clamp.attachToEntity(wall, null);
        SpellAbility trigger = stackedTrigger(ai);
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertEquals(0, trigger.getTargets().size());

        Player ai2 = setup(CARD, "Plains", 6);
        tapLands(ai2, 3);
        addCard("Wall of Omens", ai2).setCounters(CounterEnumType.P1P1, 1);
        SpellAbility trigger2 = stackedTrigger(ai2);
        brains(ai2).doTrigger(trigger2, true);
        AssertJUnit.assertEquals(0, trigger2.getTargets().size());

        Player ai3 = setup(CARD, "Plains", 6);
        tapLands(ai3, 3);
        Card wall3 = addCard("Wall of Omens", ai3);
        addCard("Skullclamp", ai3);
        SpellAbility trigger3 = stackedTrigger(ai3);
        brains(ai3).doTrigger(trigger3, true);
        AssertJUnit.assertSame(wall3, trigger3.getTargets().getFirstTargetedCard());
    }

    @Test
    public void neverReturnsAManaSource() {
        // Llanowar Visionary (an enters draw, MV 3, {T}: Add {G}), summoning sick: its mana is not ours to count again
        // once it is in hand. No target; with Wall of Omens beside it, the Wall
        Player ai = setup(CARD, "Plains", 6);
        tapLands(ai, 3);
        addCard("Llanowar Visionary", ai).setSickness(true);
        SpellAbility trigger = stackedTrigger(ai);
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertEquals(0, trigger.getTargets().size());

        Player ai2 = setup(CARD, "Plains", 6);
        tapLands(ai2, 3);
        addCard("Llanowar Visionary", ai2).setSickness(true);
        Card wall = addCard("Wall of Omens", ai2);
        SpellAbility trigger2 = stackedTrigger(ai2);
        brains(ai2).doTrigger(trigger2, true);
        AssertJUnit.assertSame(wall, trigger2.getTargets().getFirstTargetedCard());
    }

    @Test
    public void theRuleDrawsNothing() {
        // the route's two asks, the cast-time dry run (not mandatory) and the stacked trigger (mandatory), make no
        // MyRandom draw. Red before the fix: the dry run refused (and the trigger targeted nothing)
        Player ai = setup(CARD, "Plains", 6);
        tapLands(ai, 3);
        Card wall = addCard("Wall of Omens", ai);
        SpellAbility dryRun = stackedTrigger(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused", brains(ai).doTrigger(dryRun, false));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
        AssertJUnit.assertEquals("the dry run chose a target", 0, dryRun.getTargets().size());

        SpellAbility trigger = stackedTrigger(ai);
        before = MyRandom.callCount();
        brains(ai).doTrigger(trigger, true);
        AssertJUnit.assertEquals("the stacked trigger drew", before, MyRandom.callCount());
        AssertJUnit.assertSame(wall, trigger.getTargets().getFirstTargetedCard());
    }

    @Test
    public void stickytongueSentinelKeepsTheEtbVeto() {
        // a guard, green before the fix and after: the byte-identical trigger on another name keeps the stock path
        Player ai = setup("Stickytongue Sentinel", "Forest", 3);
        SpellAbility etb = etb(createCard("Stickytongue Sentinel", ai));
        AssertJUnit.assertEquals(ApiType.ChangeZone, etb.getApi());
        AssertJUnit.assertNull(etb.getParam("AILogic"));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects,
                brains(ai).canPlaySa(spell(ai, "Stickytongue Sentinel")));
    }

    // ai: player 1 on the Default profile in its own Main 2, `lands` untapped basics of `land`, and `card` in hand
    private Player setup(String card, String land, int lands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < lands; i++) {
            addCard(land, ai);
        }
        addCardToZone(card, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    // tap `n` of our lands: the ones that paid for the Savior
    private static void tapLands(Player ai, int n) {
        int tapped = 0;
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (tapped < n && c.isLand() && !c.isTapped()) {
                c.setTapped(true);
                tapped++;
            }
        }
        AssertJUnit.assertEquals(n, tapped);
    }

    // a Savior on our battlefield and its enters trigger's ability, as it is asked when the trigger is stacked
    private SpellAbility stackedTrigger(Player ai) {
        Card savior = addCard(CARD, ai);
        SpellAbility sa = etb(savior);
        sa.setActivatingPlayer(ai);
        sa.resetTargets();
        return sa;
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

    private static AiPlayDecision canPlayAndPayFor(Player ai, String name) throws ReflectiveOperationException {
        SpellAbility sa = spell(ai, name);
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
