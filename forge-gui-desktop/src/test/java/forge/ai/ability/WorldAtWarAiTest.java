package forge.ai.ability;

import java.lang.reflect.Field;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * World at War (dead-card batch 5, row 48). Its spell is a root AddPhase, and AddPhaseAi.canPlay refused every AddPhase
 * spell (CantPlayAi), so canPlaySa never approved the paid hand cast and Flat MC never offered it: held 166 times, cast
 * 0. The name-gated branch (SpecialCardAi.WorldAtWar.consider) approves it in our own first Main 2 with an empty stack
 * when the creatures that attacked this turn, the ones the delayed trigger untaps (Creature.attackedThisTurn, the
 * script's own filter), are two or more or hit for 4 or more. Red before the fix: castsAfterTwoAttackers and
 * chosenMainTwoPlayIsWorldAtWar. Guards, green before and after: nothing attacked, Main 1, the extra Main 2, Full
 * Throttle (the other root AddPhase sorcery) and the rebound cast from exile (doTriggerNoCost, untouched, no draw).
 * theUntapTriggerKeyResolves pins the script's untap-trigger key against the engine's name for it.
 */
public class WorldAtWarAiTest extends AITest {

    private static final String CARD = "World at War";
    private static final int LONG_TIMEOUT_MS = 120_000;

    @Test
    public void castsAfterTwoAttackers() {
        // red before the fix: AddPhaseAi.canPlay answered CantPlayAi for every AddPhase spell
        Player ai = setup(CARD, 5, true);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void refusesWithNothingThatAttacked() {
        // a guard: two untapped bears that did not attack, nothing for the extra combat to untap
        Player ai = setup(CARD, 5, false);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void refusesInMainOne() {
        // a guard: the same attacked board read in Main 1, where the attackers are not known yet
        Player ai = setup(CARD, 5, true);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void refusesInTheExtraMainTwo() throws ReflectiveOperationException {
        // a guard: a third main phase (the extra Main 2 a resolved World at War adds) is past the first post-combat
        // main, so AddPhaseEffect would add nothing (BeforeFirstPostCombatMainEnd)
        Player ai = setup(CARD, 5, true);
        PhaseHandler ph = ai.getGame().getPhaseHandler();
        Field mains = PhaseHandler.class.getDeclaredField("nMainsThisTurn");
        mains.setAccessible(true);
        mains.setInt(ph, 3);
        AssertJUnit.assertFalse(ph.beforeFirstPostCombatMainEnd());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void fullThrottleKeepsTheRefusal() {
        // a guard: the other root AddPhase sorcery keeps AddPhaseAi's unconditional refusal on the same board
        Player ai = setup("Full Throttle", 6, true);
        SpellAbility sa = spell(ai, "Full Throttle");
        AssertJUnit.assertEquals(ApiType.AddPhase, sa.getApi());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(sa));
    }

    @Test
    public void theUntapTriggerKeyResolves() {
        // a merge pin: AddPhaseEffect builds the delayed trigger's ability from the SVar the
        // ExtraPhaseDelayedTriggerExecute param names; a merge that takes only one side of the key fails here by name
        Game game = initAndCreateGame();
        Card card = createCard(CARD, game.getPlayers().get(1));
        SpellAbility sa = card.getFirstSpellAbility();
        AssertJUnit.assertEquals(ApiType.AddPhase, sa.getApi());
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(sa) instanceof AddPhaseAi);
        String execute = sa.getParam("ExtraPhaseDelayedTriggerExecute");
        AssertJUnit.assertEquals("TrigUntapAll", execute);
        AssertJUnit.assertTrue("no SVar " + execute + " on " + CARD, card.hasSVar(execute));
        AssertJUnit.assertTrue(card.hasSVar(sa.getParam("ExtraPhaseDelayedTrigger")));
    }

    @Test
    public void theReboundCastStaysApproved() {
        // a guard: the free cast from exile at our upkeep goes through doTriggerNoCost and the default checkApiLogic
        // (first activation of the turn: WillPlay before any draw), which the fix does not touch
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        Card exiled = addCardToZone(CARD, ai, ZoneType.Exile);
        game.getPhaseHandler().devModeSet(PhaseType.UPKEEP, ai);
        SpellAbility sa = exiled.getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay,
                SpellApiToAi.Converter.get(sa).doTriggerNoCostWithSubs(ai, sa, false).decision());
        AssertJUnit.assertEquals("the rebound approval drew", before, MyRandom.callCount());
    }

    @Test(timeOut = LONG_TIMEOUT_MS)
    public void chosenMainTwoPlayIsWorldAtWar() {
        // red before the fix: refused and not discoverable, nothing was chosen. Flat MC on as in the simulator's games
        // (GameRunner leaves AI_FLAT_MONTE_CARLO_MAX and _LITE false)
        Player ai = setup(CARD, 5, true);
        Game game = ai.getGame();
        game.AI_FLAT_MONTE_CARLO = true;
        Player opponent = game.getPlayers().get(0);
        for (int i = 0; i < 10; i++) {
            addCardToZone("Mountain", ai, ZoneType.Library);
            addCardToZone("Plains", opponent, ZoneType.Library);
        }
        AssertJUnit.assertTrue("Flat MC must be on for this test", brains(ai).flatMonteCarloActive());
        List<SpellAbility> chosen = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("nothing chosen", chosen);
        AssertJUnit.assertFalse("nothing chosen", chosen.isEmpty());
        AssertJUnit.assertEquals(CARD, chosen.get(0).getHostCard().getName());
    }

    // ai: player 1 on the Default profile in its own Main 2, `mountains` untapped Mountains, two Grizzly Bears (tapped
    // and marked as having attacked the opponent this turn when `attacked`, untapped and idle otherwise), `card` in hand
    private Player setup(String card, int mountains, boolean attacked) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < mountains; i++) {
            addCard("Mountain", ai);
        }
        for (int i = 0; i < 2; i++) {
            Card bear = addCard("Grizzly Bears", ai);
            bear.setSickness(false);
            if (attacked) {
                bear.getDamageHistory().setCreatureAttackedThisCombat(opponent, 1);
                bear.tap(true, null, null);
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

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }
}
