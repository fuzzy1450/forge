package forge.ai;

import java.lang.reflect.Method;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * The refused-play loop fix (MTG_DeckMaker's speedup round of 2026-11-29, D1, item H10): a play that could not be put on
 * the stack earlier this turn is not discovered for the rollouts again. Its opinion is CantPlayAi (canPlaySa's first
 * test), which isLegalDiscovery's refusal switch lets through, so the rollouts credited a play the stack refuses and
 * the search chose a planeswalker's ability again and again (494 times in one turn in the tail game k11). The first
 * assertion is the board's precondition: the ability is discovered before it fails.
 */
public class DiscoveryFailedCastTest extends AITest {

    private static AiController brains(final Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    private static boolean isLegalDiscovery(final Player ai, final SpellAbility sa, final AiPlayDecision opinion)
            throws ReflectiveOperationException {
        final Method m = AiController.class.getDeclaredMethod("isLegalDiscovery", SpellAbility.class,
                AiPlayDecision.class);
        m.setAccessible(true);
        return (Boolean) m.invoke(brains(ai), sa, opinion);
    }

    @Test
    public void aLoyaltyAbilityThatFailedThisTurnIsNotDiscoveredAgain() throws ReflectiveOperationException {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (final Player p : game.getPlayers()) {
            for (int i = 0; i < 20; i++) {
                addCardToZone("Island", p, ZoneType.Library);
            }
        }
        final Card jace = addCard("Jace Beleren", ai);
        jace.setCounters(CounterEnumType.LOYALTY, 3); // on the battlefield with loyalty, as a cast planeswalker is
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        SpellAbility plus = null;
        for (final SpellAbility sa : jace.getSpellAbilities()) {
            if (sa.isPwAbility() && sa.getApi() == ApiType.Draw && !sa.usesTargeting()) {
                plus = sa;
            }
        }
        AssertJUnit.assertNotNull("Jace Beleren's +2", plus);
        plus.setActivatingPlayer(ai);
        AssertJUnit.assertTrue("precondition: the +2 is discovered on this board\n" + gameStateToString(game),
                isLegalDiscovery(ai, plus, AiPlayDecision.CantPlayAi));

        brains(ai).noteFailedCast(AiController.castKey(plus)); // what PlayerControllerAi.playWithRollback notes
        AssertJUnit.assertFalse("a play the stack refused this turn is discovered again",
                isLegalDiscovery(ai, plus, AiPlayDecision.CantPlayAi));
    }
}
