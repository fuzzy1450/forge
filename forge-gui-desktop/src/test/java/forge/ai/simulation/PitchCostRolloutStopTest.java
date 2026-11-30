package forge.ai.simulation;

import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.expectThrows;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.Map;

import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import forge.ai.AiAbilityDecision;
import forge.ai.ComputerUtilCost;
import forge.ai.SpellAbilityAi;
import forge.ai.SpellApiToAi;
import forge.ai.ability.DestroyAi;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.cost.Cost;
import forge.game.cost.CostExile;
import forge.game.cost.CostPart;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.AITimeoutTracker;

/**
 * ComputerUtilCost.aiWouldCastNow (upstream #13111, merged 2026-11-29) asks the own AI of a card a pitch cost would
 * exile whether it would cast that card now, and answers "castable" (the card stays protected) when that AI throws. The
 * search's own stops are not such an answer: the decision's deadline (AITimeoutTracker.Expired), a playout past its
 * limit (RolloutTooSlow) and a rollout past its resolution cap (FlatMcGame.ResolutionCapReached) go through, so the
 * decision or the rollout ends as it does everywhere else, on every machine alike. Any other exception keeps the stock
 * answer. The board is upstream's Soul Spike scenario (AiReportScenarioTest, #13106): one Swamp, Soul Spike, Fatal Push
 * and Sovereign's Bite in hand, the opponent's Noble Hierarch; Fatal Push is castable, so its Destroy AI is asked, and
 * for each case here that AI is replaced by one that throws from its checkApiLogic.
 */
public class PitchCostRolloutStopTest extends FlatMcTestBase {
    private Card spike;
    private SpellAbility pitch;

    @BeforeMethod
    public void soulSpikeWithFatalPushInHand() {
        setUpGame();
        at(PhaseType.MAIN1, ai);
        addCard("Swamp", ai);
        spike = put("Soul Spike", ai, ZoneType.Hand);
        put("Fatal Push", ai, ZoneType.Hand);
        put("Sovereign's Bite", ai, ZoneType.Hand);
        addCard("Noble Hierarch", opp);
        pitch = null;
        for (final SpellAbility sa : spike.getAllPossibleAbilities(ai, true)) {
            if (sa.isSpell() && exilesFromHand(sa.getPayCosts())) {
                pitch = sa;
                break;
            }
        }
        assertNotNull(pitch, "Soul Spike's alternative cost");
    }

    @Test
    public void anotherExceptionStillProtectsTheCard() {
        assertFalse(checkWith(() -> {
            throw new IllegalStateException("probe");
        }), "an AI that cannot answer: Fatal Push stays protected, as upstream wrote it");
    }

    @Test
    public void theDecisionsDeadlineGoesThrough() {
        expectThrows(AITimeoutTracker.Expired.class, () -> checkWith(() -> {
            final Object token = AITimeoutTracker.arm(System.nanoTime() - 1, false);
            try {
                AITimeoutTracker.check();
            } finally {
                AITimeoutTracker.disarm(token);
            }
        }));
    }

    @Test
    public void theResolutionCapGoesThrough() {
        expectThrows(FlatMcGame.ResolutionCapReached.class, () -> checkWith(() -> {
            throw new FlatMcGame.ResolutionCapReached();
        }));
    }

    @Test
    public void aRolloutTooSlowGoesThrough() throws ReflectiveOperationException {
        final Class<?> tooSlow = Class.forName("forge.ai.simulation.FlatMonteCarloPicker$RolloutTooSlow");
        final Constructor<?> make = tooSlow.getDeclaredConstructor();
        make.setAccessible(true);
        final RuntimeException e = (RuntimeException) make.newInstance();
        final RuntimeException thrown = expectThrows(RuntimeException.class, () -> checkWith(() -> {
            throw e;
        }));
        org.testng.Assert.assertSame(thrown, e);
    }

    private static boolean exilesFromHand(final Cost cost) {
        if (cost == null) {
            return false;
        }
        for (final CostPart part : cost.getCostParts()) {
            if (part instanceof CostExile && ((CostExile) part).zoneRestriction == 1
                    && ((CostExile) part).getFrom().contains(ZoneType.Hand)) {
                return true;
            }
        }
        return false;
    }

    /** The pitch-cost check with Fatal Push's Destroy AI replaced by one that runs {@code inside} from checkApiLogic. */
    @SuppressWarnings("unchecked")
    private boolean checkWith(final Runnable inside) {
        final Map<ApiType, SpellAbilityAi> instances;
        try {
            final Field f = SpellApiToAi.class.getDeclaredField("apiToInstance");
            f.setAccessible(true);
            instances = (Map<ApiType, SpellAbilityAi>) f.get(SpellApiToAi.Converter);
        } catch (final ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        final SpellAbilityAi before = instances.get(ApiType.Destroy);
        instances.put(ApiType.Destroy, new DestroyAi() {
            @Override
            protected AiAbilityDecision checkApiLogic(final Player p, final SpellAbility sa) {
                inside.run();
                throw new AssertionError("the replaced AI was asked and did not throw");
            }
        });
        try {
            return ComputerUtilCost.checkExileFromHandCost(ai, pitch.getPayCosts(), spike, pitch);
        } finally {
            if (before == null) {
                instances.remove(ApiType.Destroy);
            } else {
                instances.put(ApiType.Destroy, before);
            }
        }
    }
}
