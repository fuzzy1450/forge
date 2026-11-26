package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;

import forge.ai.AIOption;
import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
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
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Threefold Thunderhulk (dead-card batch 5, row 24). AiController.checkETBEffectsPreparedCard dry-runs its enters
 * trigger, a root DB$ Token whose TokenAmount$ X is Count$CardPower: on the hand card's 0/0 LKI copy X is 0 (the three
 * etbCounter counters are not placed yet), so TokenAi.doTriggerNoCost answered CantPlayAi for the non-mandatory ask and
 * canPlaySa vetoed every cast (BadEtbEffects at saSideEffects). The script's AILogic$ Always lets the dry run through
 * (SpellAbilityAi.doTriggerNoCostWithSubs); at resolution the trigger is mandatory and reads the creature's power 3 on
 * the battlefield. The floor of SpecialCardAi.ThreefoldThunderhulk then answers in AiController.canPlayAndPayForFace
 * after canPlaySa and before canPayCost: none in a window real mana cannot pay (G1, CantAfford), drawing nothing
 * beyond canPlaySa's own draws, as A's veto drew nothing after canPlaySa. The block binds only where A vetoed: a
 * full_sim seat and an ETB-disabling static (Torpor Orb), where A said yes and went on to canPayCost, skip it and
 * reach canPayCost's draws as A did. The seat plays the Default profile, as the stored games do: its
 * RESERVE_MANA_FOR_MAIN2_CHANCE of 100 is what makes canPayCost's test payment draw
 * (ComputerUtilMana.isManaSourceReserved). Guards, green before the fix and after: the Main-1 wait, Izoni,
 * Thousand-Eyed's veto (an enters token X of 0 with no AILogic), the two skip windows and the resolution.
 */
public class ThreefoldThunderhulkCastAiTest extends AITest {

    private static final String CARD = "Threefold Thunderhulk";

    @Test
    public void castsInOurMainTwoWithSevenLands() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects here
        Player ai = setup(CARD, "Wastes", 7);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theEtbDryRunApprovesAndDrawsNothing() {
        // red before the fix: TokenAi read X = 0 on the 0/0 hand LKI and refused the non-mandatory ask
        Player ai = setup(CARD, "Wastes", 7);
        SpellAbility cast = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the tokens",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // six Wastes make six: G1 refuses {7}, and the refusal adds nothing to canPlaySa's draws
        Player ai = setup(CARD, "Wastes", 6);
        AssertJUnit.assertFalse(SpecialCardAi.ThreefoldThunderhulk.castAffordable(ai, spell(ai, CARD)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void anEtbDisablingStaticReachesCanPayCostAsBefore() throws ReflectiveOperationException {
        // Torpor Orb turns the trigger off: checkETBEffectsPreparedCard answered true in A, which went on to
        // canPayCost and its draws; the block must not answer there. Also the proof that the seat's canPayCost draws,
        // so the previous test discriminates
        Player ai = setup(CARD, "Wastes", 6);
        addCard("Torpor Orb", ai);
        AssertJUnit.assertTrue(SpecialCardAi.ThreefoldThunderhulk.triggerDisabled(spell(ai, CARD).getHostCard()));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        long drawn = MyRandom.callCount() - before;
        AssertJUnit.assertTrue("canPayCost drew nothing beyond canPlaySa (" + drawn + " vs " + evaluation + ")",
                drawn > evaluation);
    }

    @Test
    public void aFullSimulationSeatReachesCanPayCostAsBefore() throws ReflectiveOperationException {
        // saSideEffects answered WillPlay before the dry run on a full_sim seat, in A too, and A went on to
        // canPayCost: the block must not answer there
        Player ai = setup(CARD, "Wastes", 6);
        brains(ai).setUseSimulation(AIOption.USE_FULL_SIMULATION);
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        long drawn = MyRandom.callCount() - before;
        AssertJUnit.assertTrue("canPayCost drew nothing beyond canPlaySa (" + drawn + " vs " + evaluation + ")",
                drawn > evaluation);
    }

    @Test
    public void choosesTheCastInOurMainTwoWithSevenLands() {
        // red before the fix: nothing was chosen
        Player ai = setup(CARD, "Wastes", 7);
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("nothing chosen", plays);
        AssertJUnit.assertFalse("nothing chosen", plays.isEmpty());
        AssertJUnit.assertEquals(CARD, plays.get(0).getHostCard().getName());
    }

    @Test
    public void mainOneKeepsTheStockWait() throws ReflectiveOperationException {
        // a guard, green before the fix and after. PermanentAi's Main-2 hold answers inside canPlaySa, before
        // saSideEffects (castPermanentInMain1 finds no reason on this board)
        Player ai = setup(CARD, "Wastes", 7);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theScriptsTokenSVarCarriesAiLogicAlways() {
        // the line SpellAbilityAi.doTriggerNoCostWithSubs reads (AILogic Always): an upstream rewrite of the script
        // that drops the hint fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertEquals(ApiType.Token, etb.getApi());
        AssertJUnit.assertEquals("Always", etb.getParam("AILogic"));
        AssertJUnit.assertEquals("X", etb.getParam("TokenAmount"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(etb) instanceof TokenAi);
    }

    @Test
    public void izoniThousandEyedKeepsTheEtbVeto() {
        // a guard, green before the fix and after. An enters token trigger whose X (creature cards in our
        // graveyard) reads 0 on an empty graveyard, no AILogic: unchanged
        String izoni = "Izoni, Thousand-Eyed";
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < 3; i++) {
            addCard("Swamp", ai);
            addCard("Forest", ai);
        }
        addCardToZone(izoni, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        AssertJUnit.assertTrue(ai.getCardsIn(ZoneType.Graveyard).isEmpty());
        SpellAbility etb = etb(createCard(izoni, ai));
        AssertJUnit.assertEquals(ApiType.Token, etb.getApi());
        AssertJUnit.assertNull(etb.getParam("AILogic"));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai, izoni)));
    }

    @Test
    public void resolvesWithThreeCountersAndThreeGnomes() {
        // a guard, green before the fix and after: the trigger is mandatory at resolution and X reads the
        // creature's power on the battlefield, its three counters placed
        Player ai = setup(CARD, "Wastes", 7);
        Game game = ai.getGame();
        SpellAbility cast = spell(ai, CARD);
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, cast, null));
        playUntilStackClear(game);
        while (!game.isGameOver() && game.getStack().addAllTriggeredAbilitiesToStack()) {
            playUntilStackClear(game);
        }
        Card hulk = null;
        int gnomes = 0;
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (CARD.equals(c.getName())) {
                hulk = c;
            } else if (c.isToken() && c.getType().hasCreatureType("Gnome")) {
                gnomes++;
            }
        }
        AssertJUnit.assertNotNull("the Thunderhulk is not on the battlefield", hulk);
        AssertJUnit.assertEquals(3, hulk.getCounters(CounterEnumType.P1P1));
        AssertJUnit.assertEquals(3, gnomes);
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
