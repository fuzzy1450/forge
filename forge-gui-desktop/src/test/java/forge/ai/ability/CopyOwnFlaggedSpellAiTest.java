package forge.ai.ability;

import static org.testng.AssertJUnit.assertEquals;
import static org.testng.AssertJUnit.assertFalse;
import static org.testng.AssertJUnit.assertNotNull;
import static org.testng.AssertJUnit.assertTrue;

import org.testng.annotations.Test;

import forge.ai.AITest;
import forge.ai.AiAbilityDecision;
import forge.ai.SpellAbilityAi;
import forge.ai.SpellApiToAi;
import forge.ai.simulation.DelayedLoss;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;

/**
 * Upstream's copy-own-spell rule in CopySpellAbilityAi.doTriggerNoCost (ff18189b7c1: Naru Meha and the like copy the
 * AI's own instant or sorcery on top of the stack) does not copy a spell the fork's self-kill rule flags (merge
 * 2026-11-26, ruling MR-12): a copy of the AI's own Pact of Negation is a second pay-or-lose debt, and a copy is made,
 * not cast, so no DelayedLoss site sees it. The mandatory trigger then takes no target, as it did before the merge.
 */
public class CopyOwnFlaggedSpellAiTest extends AITest {
    private Game game;
    private Player ai;
    private Player opp;

    private void setUp() {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opp);
    }

    /** {@code name} cast by {@code p}: on the stack, nothing paid or resolved. */
    private SpellAbility onStack(final String name, final Player p) {
        final Card card = createCard(name, p);
        card.setGameTimestamp(game.getNextTimestamp());
        game.getStackZone().add(card);
        final SpellAbility sa = card.getFirstSpellAbility();
        sa.setActivatingPlayer(p);
        return sa;
    }

    /** Naru Meha's enters trigger, as the trigger handler hands it to the AI: no target chosen yet. */
    private SpellAbility naruTrigger() {
        final Card naru = addCard("Naru Meha, Master Wizard", ai);
        for (final Trigger tr : naru.getTriggers()) {
            if (tr.getMode() == TriggerType.ChangesZone) {
                final SpellAbility sa = tr.ensureAbility().copy(ai);
                sa.setTrigger(tr);
                sa.setActivatingPlayer(ai);
                sa.resetTargets();
                return sa;
            }
        }
        throw new AssertionError("no enters trigger on Naru Meha");
    }

    private AiAbilityDecision decide(final SpellAbility trigger) {
        final SpellAbilityAi logic = SpellApiToAi.Converter.get(ApiType.CopySpellAbility);
        return logic.doTriggerNoCostWithSubs(ai, trigger, true);
    }

    @Test
    public void theAIsOwnPactOnTopIsNotCopied() {
        setUp();
        final SpellAbility bolt = onStack("Lightning Bolt", opp);
        bolt.getTargets().add(ai);
        game.getStack().add(bolt);
        final SpellAbility pact = onStack("Pact of Negation", ai);
        pact.getTargets().add(bolt);
        game.getStack().add(pact);
        assertEquals(DelayedLoss.Kind.PACT, DelayedLoss.kind(game.getStack().peekAbility()));

        final SpellAbility trigger = naruTrigger();
        final AiAbilityDecision d = decide(trigger);
        assertTrue("a mandatory trigger is still answered", d.willingToPlay());
        assertFalse("the Pact is not the copy's target: a second Pact is a second upkeep debt",
                trigger.getTargets().contains(game.getStack().peekAbility()));
        assertTrue("no target: the trigger is dropped as before the merge", trigger.getTargets().isEmpty());
    }

    @Test
    public void theAIsOwnBoltOnTopIsStillCopied() {
        setUp();
        final SpellAbility bolt = onStack("Lightning Bolt", ai);
        bolt.getTargets().add(opp);
        game.getStack().add(bolt);
        final SpellAbility top = game.getStack().peekAbility();
        assertNotNull(top);

        final SpellAbility trigger = naruTrigger();
        assertTrue(decide(trigger).willingToPlay());
        assertTrue("upstream's rule copies an unflagged spell of the AI's own", trigger.getTargets().contains(top));
    }
}
