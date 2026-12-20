package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Random;

import com.google.common.collect.Lists;

import forge.ai.AIOption;
import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilAbility;
import forge.ai.ComputerUtilCost;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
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
 * Q, Stacking the Deck (dead-card batch 6, rows 29 and 34). AiController.checkETBEffectsPreparedCard dry-runs its
 * enters trigger, a root DB$ Shuffle (SVar:TrigShuffle), non-mandatory; ShuffleAi.doTriggerNoCost answers through
 * shuffleTargetAI, which approves only a Shuffle with a parent, so CantPlayAi, and canPlaySa vetoed every cast
 * (BadEtbEffects at saSideEffects), from hand (row 29) and from the command zone (row 34). The script's AILogic$ Always
 * lets the dry run go on to the subs (SpellAbilityAi.doTriggerNoCostWithSubs), which all approve; the floors of
 * SpecialCardAi.QStackingTheDeck then answer in AiController.canPlayAndPayForFace after canPlaySa and before
 * canPayCost: no cast while the library holds fewer than eight cards or fewer than two nonland cards (CantPlayAi), none
 * in a window real mana cannot pay, the commander tax included (G1, CantAfford), both drawing nothing beyond canPlaySa's
 * own draws, as A's veto drew nothing after canPlaySa. The floors bind only where A vetoed: a full_sim seat and an
 * ETB-disabling static (Torpor Orb), where A said yes and went on to canPayCost, skip them. The seat plays the Default
 * profile, as the stored games do. Guards, green before the fix and after: the Torpor Orb and full_sim windows, and
 * The Great Juggernaut's root Shuffle (no AILogic), which keeps the refusal.
 */
public class QStackingTheDeckCastAiTest extends AITest {

    private static final String CARD = "Q, Stacking the Deck";

    @Test
    public void castsInOurMainTwoWithFourMountains() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects here
        Player ai = setup(CARD, "Mountain", 4, 2, 6);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, spell(ai, CARD)));
    }

    @Test
    public void theEtbDryRunApprovesAndDrawsNothing() {
        // red before the fix: the dry run refused the root Shuffle
        Player ai = setup(CARD, "Mountain", 4, 2, 6);
        SpellAbility cast = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the shuffle",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // red before the fix (BadEtbEffects): three Mountains make three, G1 refuses {2}{R}{R}, and the refusal adds
        // nothing to canPlaySa's draws
        Player ai = setup(CARD, "Mountain", 3, 2, 6);
        long evaluation = canPlaySaDraws(ai, spell(ai, CARD));
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, spell(ai, CARD)));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
        AssertJUnit.assertFalse(SpecialCardAi.QStackingTheDeck.castAffordable(ai, spell(ai, CARD)));
    }

    @Test
    public void refusesWhenTheLibraryIsShortOrLandHeavy() throws ReflectiveOperationException {
        // red before the fix (BadEtbEffects): four Mountains pay, but the library floor refuses (a) one nonland card,
        // (b) seven cards, (c) an empty library; each refusal adds nothing to canPlaySa's draws
        int[][] libraries = { {1, 7}, {2, 5}, {0, 0} };
        for (int[] library : libraries) {
            Player ai = setup(CARD, "Mountain", 4, library[0], library[1]);
            String board = library[0] + " Grizzly Bears and " + library[1] + " Mountains in the library";
            long evaluation = canPlaySaDraws(ai, spell(ai, CARD));
            long before = MyRandom.callCount();
            AssertJUnit.assertEquals(board, AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, spell(ai, CARD)));
            AssertJUnit.assertEquals("the library floor drew beyond canPlaySa: " + board, evaluation,
                    MyRandom.callCount() - before);
            AssertJUnit.assertFalse(board, SpecialCardAi.QStackingTheDeck.libraryKeepsACard(ai));
        }
    }

    @Test
    public void anEtbDisablingStaticSkipsTheFloors() throws ReflectiveOperationException {
        // a guard, green before the fix and after. Torpor Orb turns the trigger off: checkETBEffectsPreparedCard
        // answered true in A, which went on to canPayCost; the floors must not answer first (not even the library
        // floor, which this one-card library fails), so the decline draws canPayCost's draws as A's did
        Player ai = setup(CARD, "Mountain", 3, 1, 0);
        addCard("Torpor Orb", ai);
        SpellAbility cast = spell(ai, CARD);
        AssertJUnit.assertTrue(SpecialCardAi.CyberdriveAwakener.triggerDisabled(cast.getHostCard()));
        assertCanPayCostDecides(ai);
    }

    @Test
    public void aFullSimulationSeatSkipsTheFloors() throws ReflectiveOperationException {
        // a guard: saSideEffects answered WillPlay before the dry run on a full_sim seat, in A too, and A went on to
        // canPayCost
        Player ai = setup(CARD, "Mountain", 3, 2, 6);
        brains(ai).setUseSimulation(AIOption.USE_FULL_SIMULATION);
        assertCanPayCostDecides(ai);
    }

    @Test
    public void castsFromTheCommandZone() throws ReflectiveOperationException {
        // row 34, red before the fix: the commander's cast met the same veto (BadEtbEffects)
        Player ai = commanderGame(4);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, commanderSpell(ai)));
    }

    @Test
    public void commanderCastUnaffordable() throws ReflectiveOperationException {
        // row 34, red before the fix (BadEtbEffects): three Mountains, no earlier cast: G1 refuses, adding nothing to
        // canPlaySa's draws
        Player ai = commanderGame(3);
        long evaluation = canPlaySaDraws(ai, commanderSpell(ai));
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, commanderSpell(ai)));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void commanderTaxIsPriced() throws ReflectiveOperationException {
        // row 34, red before the fix (BadEtbEffects): one earlier cast makes the tax {2}; four Mountains pay the
        // untaxed cost (castsFromTheCommandZone) and not the taxed one, six pay it
        Player ai = commanderGame(4);
        Card host = commanderSpell(ai).getHostCard();
        ai.incCommanderCast(host);
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, commanderSpell(ai)));
        AssertJUnit.assertFalse(SpecialCardAi.QStackingTheDeck.castAffordable(ai, commanderSpell(ai)));

        Player rich = commanderGame(6);
        rich.incCommanderCast(commanderSpell(rich).getHostCard());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(rich, commanderSpell(rich)));
    }

    @Test
    public void theAiChoosesTheCastInOurMainTwo() {
        // red before the fix: the veto kept the cast out of the playable list
        Player ai = setup(CARD, "Mountain", 4, 2, 6);
        Card q = spell(ai, CARD).getHostCard();
        AssertJUnit.assertEquals(1, ai.getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertTrue(ai.getGame().getPlayers().get(0).getCardsIn(ZoneType.Battlefield).isEmpty());
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("the AI chose nothing", plays);
        AssertJUnit.assertTrue("the AI did not choose the cast: " + plays,
                plays.stream().anyMatch(p -> p.getHostCard() == q && p.isSpell()));
    }

    @Test
    public void theScriptsTriggerLineCarriesAiLogicAlways() {
        // the line SpellAbilityAi.doTriggerNoCostWithSubs reads (AILogic Always): an upstream rewrite of the script that
        // drops the hint fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertEquals(ApiType.Shuffle, etb.getApi());
        AssertJUnit.assertEquals("Always", etb.getParam("AILogic"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(etb) instanceof ShuffleAi);
        SpellAbility dig = etb.getSubAbility();
        AssertJUnit.assertNotNull(dig);
        AssertJUnit.assertEquals(ApiType.DigUntil, dig.getApi());
        SpellAbility animate = dig.getSubAbility();
        AssertJUnit.assertNotNull(animate);
        AssertJUnit.assertEquals(ApiType.Animate, animate.getApi());
        SpellAbility cleanup = animate.getSubAbility();
        AssertJUnit.assertNotNull(cleanup);
        AssertJUnit.assertEquals(ApiType.Cleanup, cleanup.getApi());
    }

    @Test
    public void aShuffleRootWithoutTheHintKeepsTheRefusal() {
        // a guard, green before the fix and after: The Great Juggernaut's attack trigger, a root DB$ Shuffle with no
        // AILogic, is still refused when asked non-mandatory
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Card juggernaut = addCard("The Great Juggernaut", ai);
        SpellAbility sa = null;
        for (Trigger t : juggernaut.getTriggers()) {
            if (t.getMode() == TriggerType.Attacks) {
                sa = t.ensureAbility();
            }
        }
        AssertJUnit.assertNotNull("no attack trigger on The Great Juggernaut", sa);
        sa.setActivatingPlayer(ai);
        AssertJUnit.assertEquals(ApiType.Shuffle, sa.getApi());
        AssertJUnit.assertNull(sa.getParam("AILogic"));
        AssertJUnit.assertFalse(SpellApiToAi.Converter.get(sa).doTriggerNoCostWithSubs(ai, sa, false).willingToPlay());
    }

    // a window A did not veto: canPayCost refuses it, after canPlaySa's draws and canPayCost's own, as in A
    private void assertCanPayCostDecides(Player ai) throws ReflectiveOperationException {
        long evaluation = canPlaySaDraws(ai, spell(ai, CARD));
        SpellAbility cast = spell(ai, CARD);
        long payBefore = MyRandom.callCount();
        AssertJUnit.assertFalse(ComputerUtilCost.canPayCost(cast, ai, false));
        long payment = MyRandom.callCount() - payBefore;
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, spell(ai, CARD)));
        AssertJUnit.assertEquals("the decline did not run canPayCost's path", evaluation + payment,
                MyRandom.callCount() - before);
    }

    // ai: player 1 on the Default profile in its own Main 2, `lands` untapped basics of `land`, a library of
    // `nonlandInLibrary` Grizzly Bears and `landsInLibrary` Mountains, and `card` in hand
    private Player setup(String card, String land, int lands, int nonlandInLibrary, int landsInLibrary) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < lands; i++) {
            addCard(land, ai);
        }
        library(ai, nonlandInLibrary, landsInLibrary);
        addCardToZone(card, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    private void library(Player ai, int nonland, int lands) {
        for (int i = 0; i < nonland; i++) {
            addCardToZone("Grizzly Bears", ai, ZoneType.Library);
        }
        for (int i = 0; i < lands; i++) {
            addCardToZone("Mountain", ai, ZoneType.Library);
        }
    }

    // a Commander game with Q as both seats' commander (FlatMonteCarloCommanderTest.commanderGame's build); ai is
    // player 1 on the Default profile in its own Main 2, with `mountains` untapped Mountains and the default library
    // (two Grizzly Bears, six Mountains)
    private Player commanderGame(int mountains) {
        final Deck deck = new Deck();
        deck.getOrCreate(DeckSection.Commander).add(CARD, 1);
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
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < mountains; i++) {
            addCard("Mountain", ai);
        }
        library(ai, 2, 6);
        moveToMain2(game, ai);
        return ai;
    }

    // the cast of our commander from the command zone, with its activating player set
    private static SpellAbility commanderSpell(Player ai) {
        for (SpellAbility sa : ComputerUtilAbility.getSpellAbilities(ai.getCardsIn(ZoneType.Command), ai)) {
            if (sa.isSpell() && sa.getHostCard() != null && CARD.equals(sa.getHostCard().getName())) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no cast of " + CARD + " in the command zone");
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

    // canPlaySa's draws for the cast, with the host's castSA set first as canPlayAndPayFor sets it before its
    // canPlaySa (a bare canPlaySa leaves checkETBEffects to set and clear it), so the baseline is the same evaluation
    private static long canPlaySaDraws(Player ai, SpellAbility sa) {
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
