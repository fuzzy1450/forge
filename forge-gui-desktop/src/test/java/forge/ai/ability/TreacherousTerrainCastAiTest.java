package forge.ai.ability;

import java.lang.reflect.Method;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.ComputerUtilCard;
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
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Treacherous Terrain (dead-card batch 5, row 2). The script's AI:RemoveDeck:All hint made the spell a Flat MC-only play
 * (AiController.isFlatMcOnlyPlay), and discovery refused it (FlatMonteCarloPicker.playKind walks the sub chain only, and
 * the DealDamage lives in RepeatSubAbility, so the kind is OTHER): 914 holds, no owner cast. The hint is gone, and
 * SpecialCardAi.TreacherousTerrain judges the cast from RepeatEachAi.canPlay: a lethal total on some opponent casts it
 * (asked before the punisher veto), an opposing DamageDone or DamageDoneOnce trigger on a damaged opponent vetoes it, and
 * otherwise at least MIN_FACE (6) face damage, summed over opponents up to each one's life, under G1. An effect cast
 * (doTriggerNoCost, RepeatEachAi.checkApiLogic) takes any positive total, as the stock checkApiLogic took it. Both
 * decisions draw no random number. Guards, green before the fix and after: Ezuri's Predation (RepeatEach, no AILogic)
 * keeps the stock answers, and the landcycling stays the stock isWorseThanDraw count.
 */
public class TreacherousTerrainCastAiTest extends AITest {

    private static final String CARD = "Treacherous Terrain";
    private static final int LONG_TIMEOUT_MS = 180_000;

    @Test
    public void isNoLongerFlatMcOnly() throws ReflectiveOperationException {
        // red before the fix: the hint made it a play for the rollouts only, which discovery never offered
        Player ai = setup(CARD, 8, 20);
        Game game = ai.getGame();
        game.AI_FLAT_MONTE_CARLO = true;
        brains(ai).setUseSimulation(null);
        try {
            AssertJUnit.assertTrue("Flat MC is off for the test seat", brains(ai).flatMonteCarloActive());
            AssertJUnit.assertFalse(brains(ai).isFlatMcOnlyPlay(spell(ai, CARD)));
            AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
        } finally {
            game.AI_FLAT_MONTE_CARLO = false;
        }
    }

    @Test
    public void castsForEightFaceDamage() {
        Player ai = setup(CARD, 8, 20);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void declinesWhenTheDamageIsSmall() {
        // red before the fix: the stock RepeatEachAi.canPlay answered WillPlay for three damage
        Player ai = setup(CARD, 3, 20);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void theFaceFloorIsSix() {
        // the face floor on its boundary (MIN_FACE 6): five face damage at 20 life declines, six casts
        Player five = setup(CARD, 5, 20);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(five).canPlaySa(spell(five, CARD)));
        Player six = setup(CARD, 6, 20);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(six).canPlaySa(spell(six, CARD)));
    }

    @Test
    public void castsWhenLethal() {
        // four damage to an opponent at three life, below the face floor
        Player ai = setup(CARD, 4, 3);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void declinesWithAPunisher() {
        // red before the fix: Darien, King of Kjeldor turns the eight damage into eight Soldiers for them
        Player ai = setup(CARD, 8, 20);
        addCard("Darien, King of Kjeldor", opponent(ai));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void lethalDespiteAPunisher() {
        // the lethal answer comes before the veto: the opponent loses before Darien's trigger resolves
        Player ai = setup(CARD, 4, 3);
        addCard("Darien, King of Kjeldor", opponent(ai));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void freeCastTakesSmallDamage() {
        // an effect cast reaches RepeatEachAi.checkApiLogic: three damage for no card and no mana is taken, as the
        // stock checkApiLogic took it, while the paid cast from hand on the same board declines
        Player ai = setup(CARD, 3, 20);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(sa).doTriggerNoCostWithSubs(ai, sa, false).willingToPlay());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void freeCastKeepsThePunisherVeto() {
        Player ai = setup(CARD, 3, 20);
        addCard("Darien, King of Kjeldor", opponent(ai));
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertFalse(SpellApiToAi.Converter.get(sa).doTriggerNoCostWithSubs(ai, sa, false).willingToPlay());
    }

    @Test
    public void decisionDrawsNothing() {
        // added after the red run (the class it calls is the fix): consider draws no random number, cast or decline
        Player ai = setup(CARD, 8, 20);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay,
                SpecialCardAi.TreacherousTerrain.consider(ai, spell(ai, CARD)).decision());
        AssertJUnit.assertEquals("consider drew", before, MyRandom.callCount());

        Player small = setup(CARD, 3, 20);
        before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi,
                SpecialCardAi.TreacherousTerrain.consider(small, spell(small, CARD)).decision());
        AssertJUnit.assertEquals("the decline drew", before, MyRandom.callCount());
    }

    @Test
    public void freeCastDrawsNothing() {
        // added after the red run: considerFree draws no random number
        Player ai = setup(CARD, 3, 20);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay,
                SpecialCardAi.TreacherousTerrain.considerFree(ai, spell(ai, CARD)).decision());
        AssertJUnit.assertEquals("considerFree drew", before, MyRandom.callCount());
    }

    @Test
    public void refusesAnUnpayableWindow() {
        // added after the red run: seven lands do not pay {6}{R}{G}; G1 answers CantAfford, which canPlaySa reports
        // as CantPlayAi (AiController.canPlaySa: canPlayWithSubs' willingToPlay only)
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCards("Mountain", 4, ai);
        addCards("Forest", 3, ai);
        addCards("Plains", 8, opponent(ai));
        addCardToZone(CARD, ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford,
                SpecialCardAi.TreacherousTerrain.consider(ai, spell(ai, CARD)).decision());
        AssertJUnit.assertEquals("the G1 refusal drew", before, MyRandom.callCount());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void ezurisPredationKeepsTheStockAnswers() {
        // a guard, green before the fix and after: another RepeatEach sorcery with no AILogic reaches the stock lines
        Player ai = setup("Ezuri's Predation", 3, 20);
        addCard("Grizzly Bears", opponent(ai));
        SpellAbility sa = spell(ai, "Ezuri's Predation");
        AssertJUnit.assertEquals(ApiType.RepeatEach, sa.getApi());
        AssertJUnit.assertNull(sa.getParam("AILogic"));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay,
                SpellApiToAi.Converter.get(sa).canPlayWithSubs(ai, sa).decision());
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(sa).doTriggerNoCostWithSubs(ai, sa, false).willingToPlay());
    }

    @Test
    public void landcyclingFollowsTheLandCount() {
        // a guard, green before the fix and after: CMC 8 cycles at 5 or fewer mana lands in play plus lands in hand
        // (ComputerUtil.isWorseThanDraw, the one place the stock cycling decision turns) and keeps the card from 6
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        addCards("Mountain", 3, ai);
        Card terrain = addCardToZone(CARD, ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertTrue(ComputerUtil.isWorseThanDraw(ai, terrain));
        addCards("Mountain", 3, ai);
        AssertJUnit.assertFalse(ComputerUtil.isWorseThanDraw(ai, terrain));
    }

    @Test
    public void theScriptCarriesNoRemoveDeckHint() {
        // red before the fix: the pin of the dropped line, so an upstream rewrite that brings the hint back fails here
        Game game = initAndCreateGame();
        Card terrain = createCard(CARD, game.getPlayers().get(1));
        AssertJUnit.assertFalse(ComputerUtilCard.isCardRemAIDeck(terrain));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(terrain.getFirstSpellAbility()) instanceof RepeatEachAi);
    }

    @Test(timeOut = LONG_TIMEOUT_MS)
    public void castsAndWinsFromMain1() {
        // red before the fix: the real Flat MC seat plays its first main phase and finishes the opponent at eight life
        final Game game = newGame();
        final Player ai = game.getPlayers().get(1);
        final Player opp = game.getPlayers().get(0);
        libraryOf(ai, 20, "Mountain", "Forest");
        libraryOf(opp, 20, "Plains");
        addCards("Mountain", 5, ai);
        addCards("Forest", 4, ai);
        addCards("Plains", 8, opp);
        opp.setLife(8, null);
        addCardToZone(CARD, ai, ZoneType.Hand);

        playFirstMain(game, ai);

        AssertJUnit.assertEquals(gameStateToString(game), 1, countCardsWithName(game, CARD, ZoneType.Graveyard));
        AssertJUnit.assertTrue(gameStateToString(game), game.isGameOver());
        AssertJUnit.assertTrue("the opponent did not lose", opp.hasLost());
        AssertJUnit.assertFalse(ai.hasLost());
    }

    // ai: player 1 on the Default profile in its own Main 1 with 5 Mountains and 4 Forests untapped and `card` in hand;
    // the opponent, player 0, with `oppLands` Plains at `oppLife`
    private Player setup(String card, int oppLands, int oppLife) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCards("Mountain", 5, ai);
        addCards("Forest", 4, ai);
        addCards("Plains", oppLands, opp);
        opp.setLife(oppLife, null);
        addCardToZone(card, ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    // FlatMonteCarloStandardScenarioTest's newGame, libraryOf and playFirstMain
    private Game newGame() {
        final Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        game.getPlayers().get(1).setTeam(0);
        game.getPlayers().get(0).setTeam(1);
        return game;
    }

    private void libraryOf(final Player p, final int count, final String... names) {
        for (int i = 0; i < count; i++) {
            addCardToZone(names[i % names.length], p, ZoneType.Library);
        }
    }

    private void playFirstMain(final Game game, final Player ai) {
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        for (int i = 0; i < 600 && !game.isGameOver() && !game.getPhaseHandler().is(PhaseType.END_OF_TURN)
                && game.getPhaseHandler().getPlayerTurn() == ai; i++) {
            game.getPhaseHandler().mainLoopStep();
        }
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

    private static AiPlayDecision canPlayAndPayFor(Player ai, String name) throws ReflectiveOperationException {
        SpellAbility sa = spell(ai, name);
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
