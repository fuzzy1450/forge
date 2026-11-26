package forge.ai.ability;

import java.util.List;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.GameEntityCounterTable;
import forge.game.ability.ApiType;
import forge.game.ability.SpellAbilityEffect;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Chronomantic Escape (dead-card batch 5, row 21). Its hand cast, "until your next turn, creatures can't attack you,
 * then exile this card with three time counters", is a root SP$ Effect with no AILogic and no RememberObjects, so
 * EffectAi.checkApiLogic drew its randomReturn roll and refused it at the no-AILogic fallthrough (CantPlayAi) at every
 * consult. The name-gated branch after that roll hands it to SpecialCardAi.ChronomanticEscape.consider: on our own turn,
 * empty stack, in Main 2 when the opposing creatures able to attack us next turn carry max(6, a third of our life) in
 * power, in Main 1 only when that power is lethal, never while an effect of this card already protects us, and always
 * for a Play-effect cast (the suspend's free recast). The evaluator draws nothing: every consult draws exactly the one
 * stock roll. The seat plays the Default profile, as the stored games do. Guards, green before the fix and after: the
 * Suspend action's own window, the AI's real choice in Main 2 (the card is played one way or the other, never passed),
 * Piracy's refusal and the draw parity. The free recast from suspend was red before the fix (see its method).
 */
public class ChronomanticEscapeAiTest extends AITest {

    private static final String CARD = "Chronomantic Escape";
    private static final int LONG = 240_000;

    @Test
    public void castsInMainTwoAgainstAWideBoard() {
        // red before the fix: the no-AILogic fallthrough answered CantPlayAi. 4 + 3 + 2 = 9 >= max(6, (20 + 2) / 3)
        Player ai = setup(PhaseType.MAIN2, 20, true);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(hardCast(ai)));
    }

    @Test
    public void refusesAgainstAnEmptyBoard() {
        Player ai = setup(PhaseType.MAIN2, 20, false);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(hardCast(ai)));
    }

    @Test
    public void refusesInMainOneUnlessLethal() {
        // 9 power at 20 life in Main 1: no; at 8 life (lethal): yes (red before the fix)
        Player ai = setup(PhaseType.MAIN1, 20, true);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(hardCast(ai)));
        Player lethal = setup(PhaseType.MAIN1, 8, true);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(lethal).canPlaySa(hardCast(lethal)));
    }

    @Test
    public void refusesWhileTheEffectIsUp() {
        // a real cast resolves: the effect sits in our command zone, the card in exile with three time counters, and a
        // second copy in hand is refused on the same wide board
        Player ai = setup(PhaseType.MAIN2, 20, true);
        Game game = ai.getGame();
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, hardCast(ai), null));
        playUntilStackClear(game);
        AssertJUnit.assertTrue("no effect of the card in the command zone", effectUp(ai));
        Card exiled = exiledCopy(ai);
        AssertJUnit.assertNotNull("the card is not in exile", exiled);
        AssertJUnit.assertEquals(3, exiled.getCounters(CounterEnumType.TIME));
        addCardToZone(CARD, ai, ZoneType.Hand);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(hardCast(ai)));

        // the guard itself, apart from the static's own effect on the attackers: an effect card of this card with no
        // static ability on a fresh wide board (red before the fix only in that the stock engine refused every board)
        Player bare = setup(PhaseType.MAIN2, 20, true);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(bare).canPlaySa(hardCast(bare)));
        Card host = hardCast(bare).getHostCard();
        Card eff = SpellAbilityEffect.createEffect(null, host, bare, host.getName() + "'s Effect", null,
                bare.getGame().getNextTimestamp());
        bare.getZone(ZoneType.Command).add(eff);
        AssertJUnit.assertTrue(effectUp(bare));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(bare).canPlaySa(hardCast(bare)));
    }

    @Test
    public void theSuspendActionIsApprovedInMainTwo() {
        // a guard documenting design section 3.2, green before the fix and after: canPlaySa's suspend wait in Main 1,
        // then WillPlay from Main 2 on with {2}{W}
        Player ai = setup(PhaseType.MAIN1, 20, true, 3);
        AssertJUnit.assertEquals(AiPlayDecision.WaitForMain2, brains(ai).canPlaySa(suspend(ai)));
        Player main2 = setup(PhaseType.MAIN2, 20, true, 3);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(main2).canPlaySa(suspend(main2)));
    }

    @Test
    public void piracyStillRefused() {
        // a neighbour guard, green before the fix and after: another root SP$ Effect with StaticAbilities, no AILogic,
        // no RememberObjects, on the same board, keeps the stock refusal and the one stock roll
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCards("Island", 2, ai);
        widenBoard(opp);
        addCardToZone("Piracy", ai, ZoneType.Hand);
        moveToMain2(game, ai);
        SpellAbility piracy = handSpell(ai, "Piracy");
        AssertJUnit.assertEquals(ApiType.Effect, piracy.getApi());
        AssertJUnit.assertNull(piracy.getParam("AILogic"));
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(piracy));
        AssertJUnit.assertEquals("Piracy's consult drew", 1, MyRandom.callCount() - before);
    }

    @Test
    public void drawsExactlyTheStockRoll() {
        // the stock engine drew the randomReturn roll at every consult and nothing more; so does the fix, whatever it
        // answers: wide board Main 2, empty board, wide board Main 1 at 20 and at 8 life, effect already up
        assertOneDraw("wide board, Main 2", setup(PhaseType.MAIN2, 20, true));
        assertOneDraw("empty board", setup(PhaseType.MAIN2, 20, false));
        assertOneDraw("wide board, Main 1, 20 life", setup(PhaseType.MAIN1, 20, true));
        assertOneDraw("wide board, Main 1, 8 life", setup(PhaseType.MAIN1, 8, true));
        Player up = setup(PhaseType.MAIN2, 20, true);
        Card host = hardCast(up).getHostCard();
        up.getZone(ZoneType.Command).add(SpellAbilityEffect.createEffect(null, host, up, host.getName() + "'s Effect",
                null, up.getGame().getNextTimestamp()));
        assertOneDraw("effect already up", up);
    }

    @Test(timeOut = LONG)
    public void choosesTheCardInMainTwoNotAPass() {
        // a guard: our Main 2, six Plains, the card the only one in hand, no instant held, so holding is no candidate on
        // our own turn; the AI plays the card, hard cast or suspend, never passes
        Player ai = flatMcSetup(20);
        SpellAbility chosen = choice(ai);
        AssertJUnit.assertNotNull("the AI passed with the card in hand", chosen);
        AssertJUnit.assertEquals(CARD, chosen.getHostCard().getName());
        AssertJUnit.assertTrue("neither the hard cast nor the suspend: " + chosen,
                isHardCast(chosen) || chosen.isKeyword(Keyword.SUSPEND));
    }

    @Test(timeOut = LONG)
    public void prefersTheHardCastWhenLifeIsInDanger() {
        // red before the fix (the hard cast was never approved): 9 power at 8 life is lethal; after the hard cast the
        // next combat is predicted empty, while the suspend line keeps the danger riskAdjustment prices
        Player ai = flatMcSetup(8);
        SpellAbility chosen = choice(ai);
        AssertJUnit.assertNotNull("the AI passed with the card in hand", chosen);
        AssertJUnit.assertTrue("not the hard cast: " + chosen, isHardCast(chosen));
    }

    @Test
    public void freeRecastFromSuspendCreatesTheShield() {
        // the last time counter comes off in our upkeep, the suspend's Play effect casts the card for free, its effect
        // goes to our command zone and the card back to exile with three time counters. Red before the fix, though
        // the design expected it green: the Play effect first asks PlayAi.chooseSingleCard, whose canPlayFromEffectAI
        // consult is mandatory only for a suspended DealDamage or Destroy spell (Rift Bolt), so this Effect spell was
        // judged as optional, EffectAi refused it, the card was not chosen and stayed exiled with no counter for good.
        // PlayerControllerAi's lastSuspendCast is never reached for a card not chosen. The fix's Play-effect WillPlay
        // lets it be chosen
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        fillLibrary(ai, 10);
        fillLibrary(opp, 10);
        Card escape = addCardToZone(CARD, ai, ZoneType.Exile);
        escape.addCounterInternal(CounterEnumType.TIME, 1, ai, false, new GameEntityCounterTable(), null);
        AssertJUnit.assertTrue("the card is not suspended", escape.hasSuspend());
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opp);
        for (int i = 0; i < 200 && !game.isGameOver(); i++) {
            game.getPhaseHandler().mainLoopStep();
            if (game.getPhaseHandler().isPlayerTurn(ai) && game.getPhaseHandler().is(PhaseType.MAIN1)
                    && game.getStack().isEmpty()) {
                break;
            }
        }
        AssertJUnit.assertTrue("not in our Main 1", game.getPhaseHandler().isPlayerTurn(ai)
                && game.getPhaseHandler().is(PhaseType.MAIN1));
        Card exiled = exiledCopy(ai);
        AssertJUnit.assertTrue("no effect of the card in the command zone; the card: "
                + (exiled == null ? "not in exile" : "in exile with " + exiled.getCounters(CounterEnumType.TIME)
                + " time counter(s)") + ", turn " + game.getPhaseHandler().getTurn(), effectUp(ai));
        AssertJUnit.assertNotNull("the card is not in exile", exiled);
        AssertJUnit.assertEquals(3, exiled.getCounters(CounterEnumType.TIME));
    }

    // ai: player 1 on the Default profile at `life`, in its own `phase`, six untapped Plains, the card in hand; the
    // opponent holds Serra Angel, Hill Giant and Grizzly Bears when `wide`
    private Player setup(PhaseType phase, int life, boolean wide) {
        return setup(phase, life, wide, 6);
    }

    private Player setup(PhaseType phase, int life, boolean wide, int plains) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        ai.setLife(life, null);
        addCards("Plains", plains, ai);
        if (wide) {
            widenBoard(opp);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(phase, ai);
        game.getAction().checkStateEffects(true);
        return ai;
    }

    // the wide board under Flat Monte Carlo, for the AI's own choice in Main 2
    private Player flatMcSetup(int life) {
        Player ai = setup(PhaseType.MAIN2, life, true);
        Game game = ai.getGame();
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        fillLibrary(ai, 20);
        fillLibrary(game.getPlayers().get(0), 20);
        AssertJUnit.assertTrue("Flat MC is off for this seat", brains(ai).flatMonteCarloActive());
        return ai;
    }

    private void widenBoard(Player opp) {
        addCard("Serra Angel", opp);
        addCard("Hill Giant", opp);
        addCard("Grizzly Bears", opp);
    }

    private static SpellAbility choice(Player ai) {
        List<SpellAbility> chosen = ((PlayerControllerAi) ai.getController()).chooseSpellAbilityToPlay();
        return chosen == null || chosen.isEmpty() ? null : chosen.get(0);
    }

    private static boolean isHardCast(SpellAbility sa) {
        return sa.isSpell() && sa.getApi() == ApiType.Effect && CARD.equals(sa.getHostCard().getName());
    }

    private static void assertOneDraw(String board, Player ai) {
        SpellAbility cast = hardCast(ai);
        long before = MyRandom.callCount();
        brains(ai).canPlaySa(cast);
        AssertJUnit.assertEquals("the consult on " + board + " drew", 1, MyRandom.callCount() - before);
    }

    private static boolean effectUp(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Command)) {
            if (c.getEffectSource() != null && CARD.equals(c.getEffectSource().getName())) {
                return true;
            }
        }
        return false;
    }

    private static Card exiledCopy(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Exile)) {
            if (CARD.equals(c.getName())) {
                return c;
            }
        }
        return null;
    }

    // the hard cast: the card's Effect spell
    private static SpellAbility hardCast(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                for (SpellAbility sa : c.getAllPossibleAbilities(ai, true)) {
                    if (sa.isSpell() && sa.getApi() == ApiType.Effect) {
                        sa.setActivatingPlayer(ai);
                        return sa;
                    }
                }
            }
        }
        AssertJUnit.fail("no hard cast of " + CARD + " in hand");
        return null;
    }

    // the Suspend special action of the card in hand
    private static SpellAbility suspend(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                for (SpellAbility sa : c.getAllPossibleAbilities(ai, true)) {
                    if (sa.isKeyword(Keyword.SUSPEND)) {
                        sa.setActivatingPlayer(ai);
                        return sa;
                    }
                }
            }
        }
        AssertJUnit.fail("no Suspend action of " + CARD + " in hand");
        return null;
    }

    private static SpellAbility handSpell(Player ai, String name) {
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
