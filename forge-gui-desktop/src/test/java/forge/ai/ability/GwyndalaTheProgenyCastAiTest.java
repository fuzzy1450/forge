package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Random;

import com.google.common.collect.Lists;

import forge.ai.AIOption;
import forge.ai.AITest;
import forge.ai.AiAbilityDecision;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilAbility;
import forge.ai.ComputerUtilCost;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellAbilityAi;
import forge.ai.SpellApiToAi;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.game.Game;
import forge.game.GameRules;
import forge.game.GameStage;
import forge.game.GameType;
import forge.game.Match;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Gwyndala, the Progeny (dead-card batch 6, row 33: the commander of a mono-blue Equipment deck, never cast in 368
 * games). AiController.checkETBEffectsPreparedCard dry-runs its enters trigger: TokenAi approves the Neuroflux
 * Heirloom token, and its sub, DB$ Attach | Object$ Remembered | Defined$ Self, fell through every
 * AttachAi.chkDrawback branch (the Living Weapon one needs Defined$ Remembered) to CantPlayAi, so saSideEffects vetoed
 * every cast (BadEtbEffects), from the hand and from the command zone alike. AttachAi.chkDrawback's new general
 * branch approves the shape (Gwyndala and U.S.Agent, John Walker hold it); the G1 floor of
 * SpecialCardAi.EquipmentTokenOnEntry then answers in AiController.canPlayAndPayForFace after canPlaySa and before
 * canPayCost: no cast in a window real mana cannot pay, the commander tax included (CantAfford), drawing nothing
 * beyond canPlaySa's own draws. The floor binds only where A vetoed: a full_sim seat and an ETB-disabling static
 * (Torpor Orb) skip it. Guards, green before the fix and after: those two windows, Outfitted Jouster's attach (a
 * MakeCard parent, no Defined$) keeps its refusal, and the script's shape is pinned.
 */
public class GwyndalaTheProgenyCastAiTest extends AITest {

    private static final String CARD = "Gwyndala, the Progeny";
    private static final String US_AGENT = "U.S.Agent, John Walker";

    @Test
    public void theAttachSubApprovesTheTokenItsParentMade() {
        // red before the fix: the sub fell through to CantPlayAi
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, ai));
        etb.setActivatingPlayer(ai);
        SpellAbility attach = etb.getSubAbility();
        AssertJUnit.assertNotNull(attach);
        AssertJUnit.assertSame(ApiType.Token, attach.getParent().getApi());
        SpellAbilityAi api = SpellApiToAi.Converter.get(attach);
        AssertJUnit.assertTrue(api instanceof AttachAi);
        long before = MyRandom.callCount();
        AiAbilityDecision decision = api.chkDrawback(ai, attach);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, decision.decision());
        AssertJUnit.assertEquals("the attach drew", before, MyRandom.callCount());
    }

    @Test
    public void castsInOurMainTwoWithTwoIslands() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects here
        Player ai = setup(CARD, "Island", 2);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, spell(ai, CARD)));
    }

    @Test
    public void castsFromTheCommandZone() throws ReflectiveOperationException {
        // red before the fix: BadEtbEffects. Two Islands pay {1}{U}; one does not (CantAfford)
        Player ai = commanderSeat(2);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, commanderSpell(ai)));

        Player poor = commanderSeat(1);
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(poor, commanderSpell(poor)));
    }

    @Test
    public void commanderTaxIsPriced() throws ReflectiveOperationException {
        // red before the fix: BadEtbEffects. Cast once already: {2}{1}{U}, two Islands do not pay it, four do
        Player ai = commanderSeat(2);
        SpellAbility spell = commanderSpell(ai);
        ai.incCommanderCast(spell.getHostCard());
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, commanderSpell(ai)));
        AssertJUnit.assertFalse(SpecialCardAi.EquipmentTokenOnEntry.castAffordable(ai, commanderSpell(ai)));

        Player rich = commanderSeat(4);
        rich.incCommanderCast(commanderSpell(rich).getHostCard());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(rich, commanderSpell(rich)));
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // red before the fix: BadEtbEffects. One Island makes one: G1 refuses {1}{U}, and the refusal adds nothing to
        // canPlaySa's draws
        Player ai = setup(CARD, "Island", 1);
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, spell(ai, CARD)));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
        AssertJUnit.assertFalse(SpecialCardAi.EquipmentTokenOnEntry.castAffordable(ai, spell(ai, CARD)));
    }

    @Test
    public void anEtbDisablingStaticSkipsTheFloor() throws ReflectiveOperationException {
        // a guard: Torpor Orb turns the trigger off, checkETBEffectsPreparedCard answered true in A, which went on to
        // canPayCost; the floor must not answer first
        Player ai = setup(CARD, "Island", 1);
        addCard("Torpor Orb", ai);
        AssertJUnit.assertTrue(SpecialCardAi.CyberdriveAwakener.triggerDisabled(spell(ai, CARD).getHostCard()));
        assertCanPayCostDecides(ai);
    }

    @Test
    public void aFullSimulationSeatSkipsTheFloor() throws ReflectiveOperationException {
        // a guard: saSideEffects answered WillPlay before the dry run on a full_sim seat, in A too, and A went on to
        // canPayCost
        Player ai = setup(CARD, "Island", 1);
        brains(ai).setUseSimulation(AIOption.USE_FULL_SIMULATION);
        assertCanPayCostDecides(ai);
    }

    @Test
    public void usAgentCastsToo() {
        // red before the fix: the same script shape, the same BadEtbEffects
        Player ai = setup(US_AGENT, "Plains", 4);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, US_AGENT)));
    }

    @Test
    public void outfittedJousterKeepsItsRefusal() {
        // a guard, green before the fix and after: an attach of Remembered under a MakeCard parent, no Defined$
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard("Outfitted Jouster", ai));
        etb.setActivatingPlayer(ai);
        SpellAbility attach = etb.getSubAbility();
        AssertJUnit.assertEquals(ApiType.Attach, attach.getApi());
        AssertJUnit.assertEquals(ApiType.MakeCard, attach.getParent().getApi());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi,
                SpellApiToAi.Converter.get(attach).chkDrawback(ai, attach).decision());
    }

    @Test
    public void theScriptShapeIsPinned() {
        // the shape AttachAi.chkDrawback's branch reads: an upstream rewrite of the script that leaves it fails here, by
        // name, instead of silently re-vetoing the cast
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertEquals(ApiType.Token, etb.getApi());
        AssertJUnit.assertTrue(etb.hasParam("RememberTokens"));
        SpellAbility attach = etb.getSubAbility();
        AssertJUnit.assertEquals(ApiType.Attach, attach.getApi());
        AssertJUnit.assertEquals("Remembered", attach.getParam("Object"));
        AssertJUnit.assertEquals("Self", attach.getParam("Defined"));
        AssertJUnit.assertFalse(attach.usesTargeting());
    }

    @Test
    public void theAiChoosesTheCastInOurMainTwo() {
        // red before the fix: the veto kept the cast out of the playable list
        Player ai = setup(CARD, "Island", 2);
        Card gwyndala = spell(ai, CARD).getHostCard();
        AssertJUnit.assertTrue(ai.getGame().getPlayers().get(0).getCardsIn(ZoneType.Battlefield).isEmpty());
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("the AI chose nothing", plays);
        AssertJUnit.assertTrue("the AI did not choose the cast: " + plays,
                plays.stream().anyMatch(p -> p.getHostCard() == gwyndala && p.isSpell()));
    }

    // a window A did not veto: canPayCost refuses it, after canPlaySa's draws and canPayCost's own, as in A
    private void assertCanPayCostDecides(Player ai) throws ReflectiveOperationException {
        long evaluation = canPlaySaDraws(ai);
        SpellAbility cast = spell(ai, CARD);
        long payBefore = MyRandom.callCount();
        AssertJUnit.assertFalse(ComputerUtilCost.canPayCost(cast, ai, false));
        long payment = MyRandom.callCount() - payBefore;
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, spell(ai, CARD)));
        AssertJUnit.assertEquals("the decline did not run canPayCost's path", evaluation + payment,
                MyRandom.callCount() - before);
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

    // a Commander game with Gwyndala as both seats' commander (FlatMonteCarloCommanderTest.commanderGame): player 1 on
    // the Default profile in its own Main 2 with `islands` untapped Islands
    private Player commanderSeat(int islands) {
        Game game = commanderGame(CARD);
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < islands; i++) {
            addCard("Island", ai);
        }
        moveToMain2(game, ai);
        return ai;
    }

    private Game commanderGame(final String commander) {
        final Deck deck = new Deck();
        deck.getOrCreate(DeckSection.Commander).add(commander, 1);
        final List<RegisteredPlayer> players = Lists.newArrayList(
                RegisteredPlayer.forCommander(deck).setPlayer(new LobbyPlayerAi("p2", null)),
                RegisteredPlayer.forCommander(deck).setPlayer(new LobbyPlayerAi("p1", null)));
        final GameRules rules = new GameRules(GameType.Commander);
        final Game game = new Game(players, rules, new Match(rules, players, "Test"));
        for (final Player p : game.getPlayers()) {
            p.initVariantsZones(p.getRegisteredPlayer());
        }
        game.setAge(GameStage.Play);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, game.getPlayers().get(1));
        game.getPhaseHandler().onStackResolved();
        return game;
    }

    // the cast of our commander from our command zone
    private static SpellAbility commanderSpell(Player ai) {
        for (SpellAbility sa : ComputerUtilAbility.getSpellAbilities(ai.getCardsIn(ZoneType.Command), ai)) {
            if (sa.isSpell() && sa.getHostCard() != null && CARD.equals(sa.getHostCard().getName())) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no cast of " + CARD + " from the command zone");
        return null;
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

    private static AiPlayDecision canPlayAndPayFor(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
