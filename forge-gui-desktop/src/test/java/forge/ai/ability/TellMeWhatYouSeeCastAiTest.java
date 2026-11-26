package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.List;

import com.google.common.collect.Lists;

import forge.ai.AIOption;
import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Tell Me What You See (dead-card batch 5, row 4). AiController.checkETBEffectsPreparedCard dry-runs its enters
 * trigger, a root DB$ GenericChoice aimed at an opponent with no AILogic, which ChooseGenericAi.checkApiLogic refuses
 * (CantPlayAi), so canPlaySa vetoed every cast (BadEtbEffects at saSideEffects). The script's AILogic$ Always lets the
 * dry run through; at resolution the opponent's chooser still answers the first choice, DBDraw, as it did with no
 * logic. Two RNG-free floors then answer in AiController.canPlayAndPayForFace after canPlaySa and before canPayCost:
 * no cast with an empty library (the opponent always lets us draw, and we would lose; CantPlayAi), none in a window
 * real mana cannot pay (G1, CantAfford). A decline must add no MyRandom draw to canPlaySa's own, as A's veto drew
 * nothing after canPlaySa. The block binds only where A vetoed: a full_sim seat, where A said yes and went on to
 * canPayCost, skips it. The seat plays the Default profile, as the stored games do. Terrapact Intimidator, the same
 * enters shape with no AILogic, keeps the veto. Guards, green before the fix and after: the Main-1 wait, the
 * opponent's DBDraw answer, the full_sim seat and Terrapact Intimidator's veto.
 */
public class TellMeWhatYouSeeCastAiTest extends AITest {

    private static final String CARD = "Tell Me What You See";
    private static final String DRAW_CHOICE = "CARDNAME's controller draws a card.";

    @Test
    public void castsInOurMainTwoWithTwoSwamps() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects here
        Player ai = setup(CARD, "Swamp", 2, true);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theEtbDryRunApprovesAndDrawsNothing() {
        // red before the fix: the dry run refused the GenericChoice (ChooseGenericAi.checkApiLogic's CantPlayAi)
        Player ai = setup(CARD, "Swamp", 2, true);
        SpellAbility cast = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the trigger",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void theOpponentLetsUsDraw() {
        // a guard, green before the fix and after: the targeted opponent's chooser answers DBDraw (spells.get(0)),
        // as the logic == null fallthrough answered
        Player ai = setup(CARD, "Swamp", 2, true);
        Player opponent = ai.getGame().getPlayers().get(0);
        SpellAbility etb = etb(createCard(CARD, ai));
        List<SpellAbility> choices = Lists.newArrayList(etb.getAdditionalAbilityList("Choices"));
        AssertJUnit.assertEquals(2, choices.size());
        SpellAbility chosen = SpellApiToAi.Converter.get(etb).chooseSingleSpellAbility(opponent, etb, choices,
                new HashMap<>());
        AssertJUnit.assertEquals(DRAW_CHOICE, chosen.getDescription());
    }

    @Test
    public void mainOneKeepsTheStockWait() throws ReflectiveOperationException {
        // a guard, green before the fix and after: PermanentAi's Main-2 hold answers inside canPlaySa
        Player ai = setup(CARD, "Swamp", 2, true);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void terrapactIntimidatorKeepsTheEtbVeto() {
        // a guard, green before the fix and after: the same enters shape (a GenericChoice aimed at an opponent, no
        // AILogic), unchanged
        Player ai = setup("Terrapact Intimidator", "Mountain", 2, true);
        SpellAbility etb = etb(createCard("Terrapact Intimidator", ai));
        AssertJUnit.assertEquals(ApiType.GenericChoice, etb.getApi());
        AssertJUnit.assertNull(etb.getParam("AILogic"));
        SpellAbility cast = spell(ai, "Terrapact Intimidator");
        AssertJUnit.assertFalse(brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
    }

    @Test
    public void theScriptsTriggerLineCarriesAiLogicAlways() {
        // the line ChooseGenericAi and SpellAbilityAi.doTriggerNoCostWithSubs read (AILogic Always): an upstream
        // rewrite of the script that drops the hint fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertEquals(ApiType.GenericChoice, etb.getApi());
        AssertJUnit.assertEquals("Always", etb.getParam("AILogic"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(etb) instanceof ChooseGenericAi);
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // one Swamp: G1 refuses {1}{B}, and the refusal adds nothing to canPlaySa's draws
        Player ai = setup(CARD, "Swamp", 1, true);
        AssertJUnit.assertFalse(SpecialCardAi.CommanderCastCeiling.affordable(ai, spell(ai, CARD)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void refusesWithAnEmptyLibrary() throws ReflectiveOperationException {
        // the opponent always lets us draw: with no library the cast loses the game. The floor reads only
        Player ai = setup(CARD, "Swamp", 2, false);
        AssertJUnit.assertTrue(ai.getCardsIn(ZoneType.Library).isEmpty());
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the library floor drew beyond canPlaySa", evaluation,
                MyRandom.callCount() - before);
    }

    @Test
    public void aFullSimulationSeatSkipsTheFloors() throws ReflectiveOperationException {
        // saSideEffects answered WillPlay before the dry run on a full_sim seat, in A too, and A went on to canPayCost:
        // the block must not refuse there, empty library or not
        Player ai = setup(CARD, "Swamp", 2, false);
        brains(ai).setUseSimulation(AIOption.USE_FULL_SIMULATION);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    // ai: player 1 on the Default profile in its own Main 2, `lands` untapped basics of `land`, five Swamps in its
    // library when `library`, and `card` in hand
    private Player setup(String card, String land, int lands, boolean library) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < lands; i++) {
            addCard(land, ai);
        }
        if (library) {
            for (int i = 0; i < 5; i++) {
                addCardToZone("Swamp", ai, ZoneType.Library);
            }
        }
        addCardToZone(card, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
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
        SpellAbility sa = spell(ai, CARD);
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
