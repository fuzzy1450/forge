package forge.ai.ability;

import java.lang.reflect.Method;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilCard;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.ability.AbilityUtils;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Esix, Fractal Bloom (dead-card batch 5, row 22). The script's AI:RemoveDeck:All made every cast a Flat-MC-only play
 * (AiController.isFlatMcOnlyPlay, no RemoveDeckFilter readmit row), and a creature spell is not discoverable by the
 * default seats, so the card was never cast. The hint is dropped and the stock creature path judges the cast. Its
 * Optional CreateToken replacement was blind: AlwaysPlayAi answered the base WillPlay and the base chooser took the
 * battlefield's first creature. SpecialCardAi.EsixFractalBloom now judges it through two name-gated AlwaysPlayAi
 * overrides: the copy is the best creature by its copiable body (base power 2 or more, base toughness 1 or more), never
 * Esix, never our own legend, never a copy that arrives dead or whose own triggers hurt us
 * (CopyEnchantment.copySafe, ComputerUtilCard.filterOutFatalCopies), and the replacement is declined when that copy is
 * no better than a creature token it would replace. In every replacement test it is our turn and no token of ours has
 * entered this turn (the script's PlayerTurn$ True and CheckSVar$ X | SVarCompare$ EQ0), and the cards enter the
 * battlefield in the order written, because the stock chooser takes the first option in battlefield order. The
 * Mirrormind Crown method is a guard, green before the fix and after.
 */
public class EsixFractalBloomAiTest extends AITest {

    private static final String CARD = "Esix, Fractal Bloom";

    @Test
    public void castsInOurMainTwoWithSixLands() throws ReflectiveOperationException {
        // red before the fix: the hint made the cast a Flat-MC-only play, which the chooser never approves
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        brains(ai).setUseSimulation(null);
        for (int i = 0; i < 3; i++) {
            addCard("Forest", ai);
            addCard("Island", ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        AssertJUnit.assertTrue("Flat MC is off on this seat", brains(ai).flatMonteCarloActive());
        SpellAbility cast = spell(ai, CARD);
        AssertJUnit.assertFalse("the cast is a play for the rollouts only", brains(ai).isFlatMcOnlyPlay(cast));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, cast));
    }

    @Test
    public void theScriptCarriesNoRemoveDeckHint() {
        // the B5-3 pin of the dropped line: an upstream rewrite that puts AI:RemoveDeck:All back fails here, by name
        Game game = initAndCreateGame();
        AssertJUnit.assertFalse(ComputerUtilCard.isCardRemAIDeck(createCard(CARD, game.getPlayers().get(1))));
    }

    @Test
    public void declinesWhenTheCopyIsWorseThanTheToken() {
        // red before the fix: the stock answer is WillPlay and the first option is the Courser
        Player ai = setup();
        addCard("Centaur Courser", ai);
        resolve(ai, "Empyrial Storm");
        AssertJUnit.assertEquals("the Angel was not made", 1, tokens(ai, "Angel Token"));
        AssertJUnit.assertEquals("a Centaur Courser was copied", 0, tokens(ai, "Centaur Courser"));
    }

    @Test
    public void replacesAClueWithACopyOfTheBestCreature() {
        // red before the fix: the stock chooser takes the battlefield's first creature, not the Serra Angel
        Player ai = setup();
        Player opponent = ai.getGame().getPlayers().get(0);
        addCard("Grizzly Bears", ai);
        addCard("Serra Angel", ai);
        addCard("Llanowar Elves", opponent);
        resolve(ai, "Follow the Bodies");
        AssertJUnit.assertEquals("no Serra Angel copy", 1, tokens(ai, "Serra Angel"));
        AssertJUnit.assertEquals("a Clue was made", 0, tokens(ai, "Clue Token"));
        AssertJUnit.assertEquals(0, tokens(ai, "Grizzly Bears"));
        AssertJUnit.assertEquals(0, tokens(ai, "Llanowar Elves"));
    }

    @Test
    public void skipsOurOwnLegendForTheCopy() {
        // red before the fix: the first option is Syr Konrad, whose copy the legend rule bins
        Player ai = setup();
        addCard("Syr Konrad, the Grim", ai);
        addCard("Grizzly Bears", ai);
        resolve(ai, "Follow the Bodies");
        AssertJUnit.assertEquals("no Grizzly Bears copy", 1, tokens(ai, "Grizzly Bears"));
        AssertJUnit.assertEquals("Syr Konrad was copied", 0, tokens(ai, "Syr Konrad, the Grim"));
        AssertJUnit.assertEquals(1, ai.getCardsIn(ZoneType.Battlefield).stream()
                .filter(c -> "Syr Konrad, the Grim".equals(c.getName())).count());
    }

    @Test
    public void neverCopiesACounterGrownFractal() {
        // red before the fix: the first option is the Fractal, whose copy enters as a 0/0 and dies
        Player ai = setup();
        Card fractal = addToken("gu_0_0_fractal", ai);
        fractal.setCounters(CounterEnumType.P1P1, 4);
        addCard("Grizzly Bears", ai);
        ai.getGame().getAction().checkStateEffects(true);
        AssertJUnit.assertEquals(4, fractal.getNetToughness());
        resolve(ai, "Follow the Bodies");
        AssertJUnit.assertEquals("no Grizzly Bears copy", 1, tokens(ai, "Grizzly Bears"));
        // Follow the Bodies makes one token, so one Bears copy means no Fractal copy was made; a 0/0 token copy that
        // died would have left no card to read, a token ceasing to exist in the graveyard
        AssertJUnit.assertEquals("a Fractal was copied", 1, tokens(ai, "Fractal Token"));
        AssertJUnit.assertTrue(fractal.isInZone(ZoneType.Battlefield));
    }

    @Test
    public void neverCopiesAnOpposingPhage() {
        // red before the fix: the stock answer copies Phage the Untouchable, whose enters trigger makes us lose
        Player ai = setup();
        Player opponent = ai.getGame().getPlayers().get(0);
        addCard("Phage the Untouchable", opponent);
        resolve(ai, "Follow the Bodies");
        AssertJUnit.assertFalse("we lost the game", ai.hasLost());
        AssertJUnit.assertEquals("Phage was copied", 0, tokens(ai, "Phage the Untouchable"));
        AssertJUnit.assertEquals("the replacement was not declined", 1, tokens(ai, "Clue Token"));
    }

    @Test
    public void mirrormindCrownKeepsItsStockAnswers() {
        // a guard, green before the fix and after: Mirrormind Crown's ReplaceToken replacement still gets the base
        // WillPlay and the first option (its only one, the equipped creature). The Crown is on Llanowar Elves, whose
        // base power 1 the Esix logic refuses: were the name gate to leak, bestCopy would be null, the ask CantPlayAi,
        // and a Clue would be made in place of the Elves copy
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        Card elves = addCard("Llanowar Elves", ai);
        addCard("Mirrormind Crown", ai).attachToEntity(elves, null);
        game.getAction().checkStateEffects(true);
        resolve(ai, "Follow the Bodies");
        AssertJUnit.assertEquals("the Crown's copy was not made", 1, tokens(ai, "Llanowar Elves"));
        AssertJUnit.assertEquals("the Crown's replacement was declined", 0, tokens(ai, "Clue Token"));
    }

    // ai: player 1 on the Default profile with Flat MC on, in its own Main 1, Esix on its battlefield first
    private Player setup() {
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCard(CARD, ai);
        game.getAction().checkStateEffects(true);
        return ai;
    }

    // resolves the first spell ability of `name` for `ai`, then whatever it triggers, with the state-based checks
    // between, as the game does between two priority passes
    private void resolve(Player ai, String name) {
        Game game = ai.getGame();
        SpellAbility sa = addCardToZone(name, ai, ZoneType.Hand).getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        AbilityUtils.resolve(sa);
        game.getAction().checkStateEffects(true);
        for (int i = 0; i < 10 && !game.isGameOver(); i++) {
            game.getStack().addAllTriggeredAbilitiesToStack();
            if (game.getStack().isEmpty()) {
                return;
            }
            game.getStack().resolveStack();
            game.getAction().checkStateEffects(true);
        }
    }

    private static long tokens(Player p, String name) {
        return p.getCardsIn(ZoneType.Battlefield).stream().filter(c -> c.isToken() && name.equals(c.getName())).count();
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

    private static AiPlayDecision canPlayAndPayFor(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
