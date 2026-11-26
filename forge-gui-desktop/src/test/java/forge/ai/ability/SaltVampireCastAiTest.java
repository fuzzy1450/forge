package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Random;

import forge.ai.AIOption;
import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.game.Game;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Salt Vampire (dead-card batch 5, row 30). AiController.checkETBEffectsPreparedCard dry-runs its enters trigger, a
 * DB$ ChangeZone from the target opponent's hand to exile (ValidTgts$ Opponent, Chooser$ You), which
 * ChangeZoneAi.hiddenTriggerAI could not target: a non-curse hidden-origin trigger targets the AI itself, and an
 * opponent only when mandatory, so the dry run answered TargetingFailed and canPlaySa vetoed every cast (BadEtbEffects
 * at saSideEffects). The script's IsCurse$ True sends the dry run and the stack-time targeting to the preferred
 * opponent; an empty hand there still refuses (MissingNeededCards), a lands-only hand is approved and exiles nothing.
 * At resolution the AI is both player and decider (PlayerControllerAi.chooseSingleCardForZoneChange), so the stock
 * pick was getWorstAI after a shuffle: the script's AILogic$ ThoughtKnotSeer takes the hand owner's key card, else
 * the most expensive nonland card, before the shuffle and drawing nothing. A name-gated G1 block in
 * AiController.canPlayAndPayForFace refuses an unpayable window before canPayCost, drawing nothing beyond canPlaySa's
 * own, only where A vetoed (a seat on neither simulation, the trigger not disabled). The seat plays the Default
 * profile, as the stored games do. Guards, green before the fix and after: the empty-hand veto, Elite Spellbinder's
 * veto (the same shape with no IsCurse), and the full_sim and Torpor Orb seats answering what a vanilla {1}{B} 2/2
 * answers on the same board.
 */
public class SaltVampireCastAiTest extends AITest {

    private static final String CARD = "Salt Vampire";

    @Test
    public void castsWhenTheOpponentHoldsANonlandCard() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects here
        Player ai = setup(2);
        addCardToZone("Lightning Bolt", opponent(ai), ZoneType.Hand);
        addCardToZone("Mountain", opponent(ai), ZoneType.Hand);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
        SpellAbility cast = spell(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the exile",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void declinesWhenTheOpponentsHandIsEmpty() {
        // a guard, green before the fix and after: hiddenTriggerAI's empty-hand MissingNeededCards keeps the veto
        Player ai = setup(2);
        AssertJUnit.assertTrue(opponent(ai).getCardsIn(ZoneType.Hand).isEmpty());
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai)));
    }

    @Test
    public void choosesSaltVampireInMainTwo() {
        // red before the fix: the Vampire was never a candidate
        Player ai = setup(2);
        addCardToZone("Lightning Bolt", opponent(ai), ZoneType.Hand);
        Card host = spell(ai).getHostCard();
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertTrue("the AI chose " + plays,
                plays != null && !plays.isEmpty() && plays.get(0).getHostCard() == host);
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // one Swamp: G1 refuses {1}{B}, and the refusal adds nothing to canPlaySa's draws
        Player ai = setup(1);
        addCardToZone("Lightning Bolt", opponent(ai), ZoneType.Hand);
        AssertJUnit.assertFalse(SpecialCardAi.CommanderCastCeiling.affordable(ai, spell(ai)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void aLandsOnlyHandIsApprovedAndExilesNothing() {
        // red before the fix (canPlaySa's BadEtbEffects). hiddenTriggerAI reads the opponent's hand unfiltered, so a
        // lands-only hand is approved; the trigger then finds no nonland card, exiles nothing, and nobody draws
        Player ai = setup(2);
        Player opp = opponent(ai);
        addCardToZone("Mountain", opp, ZoneType.Hand);
        addCardToZone("Forest", opp, ZoneType.Hand);
        for (int i = 0; i < 3; i++) {
            addCardToZone("Grizzly Bears", opp, ZoneType.Library);
        }
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));

        SpellAbility etb = etb(addCard(CARD, ai));
        etb.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(brains(ai).doTrigger(etb, true));
        AssertJUnit.assertSame(opp, etb.getTargets().getFirstTargetedPlayer());
        AssertJUnit.assertEquals(1, etb.getTargets().size());
        AbilityUtils.resolve(etb);
        AssertJUnit.assertEquals(2, opp.getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertTrue(opp.getCardsIn(ZoneType.Exile).isEmpty());
        AssertJUnit.assertEquals(3, opp.getCardsIn(ZoneType.Library).size());
    }

    @Test
    public void theResolutionExilesTheirMostExpensiveCard() {
        // red before the fix: with player == decider (as PlayerControllerAi.chooseSingleCardForZoneChange calls it) the
        // stock pick shuffled and took getWorstAI, the Lightning Bolt. AILogic$ ThoughtKnotSeer answers before the
        // shuffle: no key card of theirs, so the highest mana value, drawing nothing
        Player ai = setup(2);
        Player opp = opponent(ai);
        Card bolt = addCardToZone("Lightning Bolt", opp, ZoneType.Hand);
        Card wrath = addCardToZone("Wrath of God", opp, ZoneType.Hand);
        SpellAbility etb = etb(createCard(CARD, ai));
        etb.setActivatingPlayer(ai);
        etb.getTargets().add(opp);
        CardCollection fetchList = new CardCollection();
        fetchList.add(bolt);
        fetchList.add(wrath);
        long before = MyRandom.callCount();
        Card pick = brains(ai).chooseCardToHiddenOriginChangeZone(ZoneType.Exile, List.of(ZoneType.Hand), etb,
                fetchList, ai, ai);
        AssertJUnit.assertSame(wrath, pick);
        AssertJUnit.assertEquals("the resolution pick drew", before, MyRandom.callCount());
    }

    @Test
    public void eliteSpellbinderKeepsTheEtbVeto() {
        // a guard, green before the fix and after: the same enters shape (target opponent's hand to exile, Chooser$
        // You) with no IsCurse, on the same kind of board: unchanged
        Player ai = setup("Elite Spellbinder", "Plains", 3);
        addCardToZone("Lightning Bolt", opponent(ai), ZoneType.Hand);
        SpellAbility etb = etb(createCard("Elite Spellbinder", ai));
        AssertJUnit.assertEquals(ApiType.ChangeZone, etb.getApi());
        AssertJUnit.assertNull(etb.getParam("IsCurse"));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai, "Elite Spellbinder")));
    }

    @Test
    public void aFullSimulationSeatSkipsTheFloor() throws ReflectiveOperationException {
        // a guard: saSideEffects answered before the dry run on a full_sim seat, in A too, and A went on to canPayCost:
        // on one Swamp the seat answers what the vanilla Walking Corpse gets on the same seat and board
        Player ai = setup(1);
        addCardToZone("Lightning Bolt", opponent(ai), ZoneType.Hand);
        brains(ai).setUseSimulation(AIOption.USE_FULL_SIMULATION);
        AiPlayDecision vampire = canPlayAndPayFor(ai, CARD);

        Player control = setup("Walking Corpse", "Swamp", 1);
        addCardToZone("Lightning Bolt", opponent(control), ZoneType.Hand);
        brains(control).setUseSimulation(AIOption.USE_FULL_SIMULATION);
        AssertJUnit.assertEquals(canPlayAndPayFor(control, "Walking Corpse"), vampire);
    }

    @Test
    public void anEtbDisablingStaticSkipsTheFloor() throws ReflectiveOperationException {
        // a guard: Torpor Orb turns the trigger off, checkETBEffectsPreparedCard answered true in A, which went on to
        // canPayCost: on one Swamp the seat answers what the vanilla Walking Corpse gets on the same board
        Player ai = setup(1);
        addCardToZone("Lightning Bolt", opponent(ai), ZoneType.Hand);
        addCard("Torpor Orb", ai);
        AssertJUnit.assertTrue(SpecialCardAi.CyberdriveAwakener.triggerDisabled(spell(ai).getHostCard()));
        AiPlayDecision vampire = canPlayAndPayFor(ai, CARD);

        Player control = setup("Walking Corpse", "Swamp", 1);
        addCardToZone("Lightning Bolt", opponent(control), ZoneType.Hand);
        addCard("Torpor Orb", control);
        AssertJUnit.assertEquals(canPlayAndPayFor(control, "Walking Corpse"), vampire);
    }

    @Test
    public void theScriptsTriggerLineCarriesTheHints() {
        // red before the fix. The line hiddenTriggerAI reads (IsCurse) and the resolution chooser reads (AILogic
        // ThoughtKnotSeer): an upstream rewrite of the script that drops either hint fails here, by name, instead of
        // turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertEquals(ApiType.ChangeZone, etb.getApi());
        AssertJUnit.assertEquals("True", etb.getParam("IsCurse"));
        AssertJUnit.assertTrue("ThoughtKnotSeer".equals(etb.getParam("AILogic")));
    }

    // ai: player 1 on the Default profile in its own Main 2, `swamps` untapped Swamps, the Vampire in hand
    private Player setup(int swamps) {
        return setup(CARD, "Swamp", swamps);
    }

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

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    private static SpellAbility spell(Player ai) {
        return spell(ai, CARD);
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

    // canPlaySa's draws for the card's cast, with the host's castSA set first as canPlayAndPayFor sets it before its
    // canPlaySa (a bare canPlaySa leaves checkETBEffects to set and clear it), so the baseline is the same evaluation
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

    private static AiPlayDecision canPlayAndPayFor(Player ai, String name) throws ReflectiveOperationException {
        SpellAbility sa = spell(ai, name);
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
