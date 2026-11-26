package forge.ai.ability;

import java.util.HashMap;
import java.util.List;

import com.google.common.collect.Lists;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilCard;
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
import forge.game.ability.AbilityKey;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Tragic Arrogance (dead-card batch 5, row 3). The script's AI:RemoveDeck:All hint made the spell a Flat MC-only play
 * (AiController.isFlatMcOnlyPlay) that discovery never offered (FlatMonteCarloPicker.playKind reads RepeatEach then
 * SacrificeAll, kind OTHER), and kept it off the playable list with Flat MC off: 836 holds, one owner cast. Behind the
 * hint the stock RepeatEachAi.canPlay said WillPlay on any board, and ChooseCardAi.chooseSingleCard kept every player's
 * best permanent of each type (getBestAI), the opponents' included. The hint is gone; SpecialCardAi.TragicArrogance
 * judges the cast from RepeatEachAi.canPlay and RepeatEachAi.checkApiLogic (an effect cast) and answers the chooser
 * from ChooseCardAi.chooseSingleCard: a per-player keep plan by one value function, our commander and the best of each
 * type for us, the least of each type for an opponent, a card already kept for an earlier type reused for them and
 * never for us while another option exists. The judgment predicts the very keep the chooser makes. A guard, green
 * before the fix and after: Cataclysm, the same ChooseEach shape, keeps getBestAI.
 */
public class TragicArroganceCastAiTest extends AITest {

    private static final String CARD = "Tragic Arrogance";

    @Test
    public void castsWhenTheOpponentLosesTheBoard() {
        // red before the fix: canPlaySa said WillPlay (the stock RepeatEachAi.canPlay), but the hint made the spell a
        // play for the rollouts only
        Player ai = castBoard();
        brains(ai).setUseSimulation(null);
        brains(ai).setFlatMonteCarloOverride(true);
        AssertJUnit.assertTrue("Flat MC is off for the test seat", brains(ai).flatMonteCarloActive());
        AssertJUnit.assertFalse(brains(ai).isFlatMcOnlyPlay(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void declinesWhenWeLoseMore() {
        // red before the fix: the stock RepeatEachAi.canPlay answered WillPlay on any board
        Player ai = declineBoard();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void neverSacrificesOurCommander() {
        // red before the fix: getBestAI kept the Dreadmaw, and Krenko went home
        Game game = commanderGame("Krenko, Mob Boss", "Sram, Senior Edificer");
        Player ai = game.getPlayers().get(1);
        Card krenko = commanderToPlay(ai);
        Card dreadmaw = addCard("Colossal Dreadmaw", ai);
        castSetup(ai);
        AssertJUnit.assertTrue(krenko.isCommander());
        AssertJUnit.assertSame(krenko, choose(ai, krenko, dreadmaw));
    }

    @Test
    public void chooserKeepsTheOpponentsWorst() {
        // red before the fix: getBestAI kept the opponent's Serra Angel
        Player ai = base();
        Player opp = opponent(ai);
        Card angel = addCard("Serra Angel", opp);
        Card bears = addCard("Grizzly Bears", opp);
        AssertJUnit.assertSame(bears, choose(ai, angel, bears));
    }

    @Test
    public void chooserIgnoresArtifactCreatureBias() {
        // red before the fix: getBestAI kept the opponent's Wurmcoil Engine. The opponent's Sol Ring is the artifact
        // keep (the least value of the Artifact pool [Wurmcoil Engine, Sol Ring]), so the Creature pool's keep is the
        // Bears
        Player ai = base();
        Player opp = opponent(ai);
        Card wurmcoil = addCard("Wurmcoil Engine", opp);
        Card bears = addCard("Grizzly Bears", opp);
        addCard("Sol Ring", opp);
        AssertJUnit.assertSame(bears, choose(ai, wurmcoil, bears));
    }

    @Test
    public void keepsOurEnchantmentBesideAnEnchantmentCreatureCommander() {
        // red before the fix: getBestAI's most expensive permanent kept Go-Shintai for the Enchantment pool too, and
        // Helix Pinnacle died
        Game game = commanderGame("Go-Shintai of Life's Origin", "Sram, Senior Edificer");
        Player ai = game.getPlayers().get(1);
        Card shintai = commanderToPlay(ai);
        Card pinnacle = addCard("Helix Pinnacle", ai);
        Card bears = addCard("Grizzly Bears", ai);
        castSetup(ai);
        AssertJUnit.assertTrue(shintai.isCommander() && shintai.isEnchantment() && shintai.isCreature());
        AssertJUnit.assertSame(shintai, choose(ai, shintai, bears));
        AssertJUnit.assertSame(pinnacle, choose(ai, shintai, pinnacle));
        // added after the red run (the method it calls is the fix): the prediction keeps what the chooser keeps
        CardCollection dying = SpecialCardAi.TragicArrogance.predictDying(ai, spell(ai, CARD));
        AssertJUnit.assertFalse(dying.contains(pinnacle));
        AssertJUnit.assertFalse(dying.contains(shintai));
        AssertJUnit.assertTrue(dying.contains(bears));
    }

    @Test
    public void decisionDrawsNothing() {
        // added after the red run (the class it calls is the fix): consider and chooseKeep draw no random number, cast
        // or decline
        Player ai = castBoard();
        SpellAbility sa = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, SpecialCardAi.TragicArrogance.consider(ai, sa).decision());
        AssertJUnit.assertEquals("consider drew", before, MyRandom.callCount());

        Player decline = declineBoard();
        before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi,
                SpecialCardAi.TragicArrogance.consider(decline, spell(decline, CARD)).decision());
        AssertJUnit.assertEquals("the decline drew", before, MyRandom.callCount());

        SpellAbility sub = sa.getAdditionalAbility("RepeatSubAbility");
        CardCollection creatures = new CardCollection(opponent(ai).getCreaturesInPlay());
        before = MyRandom.callCount();
        AssertJUnit.assertNotNull(SpecialCardAi.TragicArrogance.chooseKeep(ai, sub, creatures));
        AssertJUnit.assertEquals("chooseKeep drew", before, MyRandom.callCount());
    }

    @Test
    public void refusesAnUnpayableWindowAndDrawsNothing() {
        // consider's step c: the cast board on lands that cannot pay {3}{W}{W}, four Plains (the total) and four
        // Mountains with one Plains (the white), refused by G1 as CantAfford before the prediction, drawing nothing
        for (int[] lands : new int[][] {{4, 0}, {1, 4}}) {
            String board = lands[0] + " Plains, " + lands[1] + " Mountains";
            Player ai = castBoard(lands[0], lands[1]);
            SpellAbility sa = spell(ai, CARD);
            AssertJUnit.assertFalse(board + ": G1 calls the window payable",
                    SpecialCardAi.CommanderCastCeiling.affordable(ai, sa));
            long before = MyRandom.callCount();
            AssertJUnit.assertEquals(board, AiPlayDecision.CantAfford,
                    SpecialCardAi.TragicArrogance.consider(ai, sa).decision());
            AssertJUnit.assertEquals(board + ": the refusal drew", before, MyRandom.callCount());
        }
    }

    @Test
    public void opposingCommanderPlusTokensIsDeclined() {
        // red before the fix: the stock WillPlay. Their Krenko goes home and comes back for two more: its dying is no
        // card for us, and three 1/1 tokens pass no floor
        Game game = commanderGame("Sram, Senior Edificer", "Krenko, Mob Boss");
        Player ai = game.getPlayers().get(1);
        Player opp = opponent(ai);
        Card krenko = commanderToPlay(opp);
        AssertJUnit.assertTrue(krenko.isCommander() && krenko.getCMC() >= 4);
        for (int i = 0; i < 3; i++) {
            addToken("w_1_1_soldier", opp);
        }
        addCard("Grizzly Bears", ai);
        castSetup(ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
        // added after the red run: the floors refuse it, not G1 (canPlaySa reports a CantAfford as CantPlayAi)
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi,
                SpecialCardAi.TragicArrogance.consider(ai, spell(ai, CARD)).decision());
    }

    @Test
    public void castsFromTheDecisionLoop() {
        // red before the fix: with Flat MC off the hint kept the spell off the playable list (AiController's
        // RemoveDeck filter); now the heuristics cast it on the cast board and hold it on the declining board
        Player ai = castBoard();
        brains(ai).setFlatMonteCarloOverride(false);
        AssertJUnit.assertTrue("not cast on the cast board", isTheSpell(choice(ai)));

        Player decline = declineBoard();
        brains(decline).setFlatMonteCarloOverride(false);
        AssertJUnit.assertFalse("cast on the declining board", isTheSpell(choice(decline)));
    }

    @Test
    public void effectCastIsJudged() {
        // red before the fix: an effect cast reaches checkApiLogic, whose base answered WillPlay
        Player ai = declineBoard();
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertFalse(SpellApiToAi.Converter.get(sa).doTriggerNoCostWithSubs(ai, sa, false).willingToPlay());

        // a kept bigger creature must never leave a "can't lose" permanent of ours to die while we are at 0 life
        Player angel = castBoard();
        addCard("Platinum Angel", angel);
        addCard("Colossal Dreadmaw", angel);
        angel.setLife(0, null);
        AssertJUnit.assertTrue(angel.cantLose());
        SpellAbility cast = spell(angel, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi,
                SpellApiToAi.Converter.get(cast).doTriggerNoCostWithSubs(angel, cast, false).decision());
    }

    @Test
    public void cataclysmKeepsGetBestAI() {
        // a guard, green before the fix and after: Cataclysm's ChooseCard (the same ChooseEach shape, no AILogic)
        // still keeps getBestAI's pick of our own creatures
        Player ai = base();
        Card angel = addCard("Serra Angel", ai);
        Card bears = addCard("Grizzly Bears", ai);
        addCardToZone("Cataclysm", ai, ZoneType.Hand);
        SpellAbility cataclysm = spell(ai, "Cataclysm");
        AssertJUnit.assertEquals(ApiType.ChooseCard, cataclysm.getApi());
        AssertJUnit.assertNull(cataclysm.getParam("AILogic"));
        CardCollection pool = new CardCollection(Lists.newArrayList(angel, bears));
        Card expected = ComputerUtilCard.getBestAI(pool);
        AssertJUnit.assertSame(angel, expected);
        AssertJUnit.assertSame(expected, SpellApiToAi.Converter.get(cataclysm).chooseSingleEntity(ai, cataclysm, pool,
                false, null, new HashMap<>()));
    }

    @Test
    public void theScriptCarriesNoRemoveDeckHint() {
        // red before the fix: the pin of the dropped line, so an upstream rewrite that brings the hint back fails here
        Game game = initAndCreateGame();
        Card card = createCard(CARD, game.getPlayers().get(1));
        AssertJUnit.assertFalse(ComputerUtilCard.isCardRemAIDeck(card));
        AssertJUnit.assertEquals(ApiType.RepeatEach, card.getFirstSpellAbility().getApi());
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(card.getFirstSpellAbility()) instanceof RepeatEachAi);
    }

    // the cast board: ai with one Grizzly Bears; the opponent loses Hill Giant, Serra Angel and Mind Stone, keeping its
    // Grizzly Bears, Sol Ring and Glorious Anthem
    private Player castBoard() {
        return castBoard(5, 0);
    }

    // the cast board on `plains` Plains and `mountains` Mountains in place of the five Plains
    private Player castBoard(int plains, int mountains) {
        Player ai = base(plains, mountains);
        Player opp = opponent(ai);
        addCard("Grizzly Bears", ai);
        addCard("Hill Giant", opp);
        addCard("Serra Angel", opp);
        addCard("Grizzly Bears", opp);
        addCard("Sol Ring", opp);
        addCard("Mind Stone", opp);
        addCard("Glorious Anthem", opp);
        return ai;
    }

    // the declining board: ai with three creatures and two enchantments, the opponent with one creature
    private Player declineBoard() {
        Player ai = base();
        Player opp = opponent(ai);
        addCard("Grizzly Bears", ai);
        addCard("Hill Giant", ai);
        addCard("Serra Angel", ai);
        addCard("Glorious Anthem", ai);
        addCard("Honor of the Pure", ai);
        addCard("Grizzly Bears", opp);
        return ai;
    }

    // ai: player 1 on the Default profile in its own Main 1 with 5 Plains and the card in hand
    private Player base() {
        return base(5, 0);
    }

    private Player base(int plains, int mountains) {
        Game game = initAndCreateGame();
        return castSetup(game.getPlayers().get(1), plains, mountains);
    }

    private Player castSetup(Player ai) {
        return castSetup(ai, 5, 0);
    }

    private Player castSetup(Player ai, int plains, int mountains) {
        Game game = ai.getGame();
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCards("Plains", plains, ai);
        if (mountains > 0) {
            addCards("Mountain", mountains, ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        return ai;
    }

    // FlatMonteCarloCommanderTest's commanderGame, one deck and commander a player: player 1 (ai) commands
    // `aiCommander`, player 0 `oppCommander`
    private Game commanderGame(final String aiCommander, final String oppCommander) {
        final Deck aiDeck = new Deck();
        aiDeck.getOrCreate(DeckSection.Commander).add(aiCommander, 1);
        final Deck oppDeck = new Deck();
        oppDeck.getOrCreate(DeckSection.Commander).add(oppCommander, 1);
        final List<RegisteredPlayer> players = Lists.newArrayList(
                RegisteredPlayer.forCommander(oppDeck).setPlayer(new LobbyPlayerAi("p2", null)),
                RegisteredPlayer.forCommander(aiDeck).setPlayer(new LobbyPlayerAi("p1", null)));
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

    private static Card commanderToPlay(final Player p) {
        final Card cmd = p.getCommanders().get(0);
        final Card onTable = p.getGame().getAction().moveToPlay(cmd, p, null, AbilityKey.newMap());
        AssertJUnit.assertNotNull(onTable);
        return onTable;
    }

    // the resolution's chooser call (ChooseCardEffect: chooseSingleEntityForEffect -> ChooseCardAi.chooseSingleCard)
    // for the YouChoose sub over `options`
    private static Card choose(Player ai, Card... options) {
        SpellAbility sub = spell(ai, CARD).getAdditionalAbility("RepeatSubAbility");
        AssertJUnit.assertEquals(ApiType.ChooseCard, sub.getApi());
        sub.setActivatingPlayer(ai);
        return SpellApiToAi.Converter.get(sub).chooseSingleEntity(ai, sub, new CardCollection(Lists.newArrayList(options)),
                false, null, new HashMap<>());
    }

    private static boolean isTheSpell(SpellAbility sa) {
        return sa != null && sa.isSpell() && sa.getHostCard() != null && CARD.equals(sa.getHostCard().getName());
    }

    private static SpellAbility choice(Player ai) {
        List<SpellAbility> chosen = brains(ai).chooseSpellAbilityToPlay();
        return chosen == null || chosen.isEmpty() ? null : chosen.get(0);
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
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

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }
}
