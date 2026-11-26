package forge.ai.ability;

import static org.testng.AssertJUnit.assertFalse;
import static org.testng.AssertJUnit.assertTrue;

import org.testng.annotations.Test;

import forge.ai.AITest;
import forge.ai.AiAbilityDecision;
import forge.ai.SpecialCardAi;
import forge.ai.SpellAbilityAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.AbilityKey;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;

/**
 * Rings of Brighthearth's {2} copy (merge 2026-11-26, ruling MR-10; pinned by MR-40, merge review rulings lens F4): the
 * fork's hook (SpecialCardAi.RingsOfBrighthearth, dead-card batch 4 row 73) decides first, upstream's
 * StackLoops.copyIsTheLoop fills only its refusal of an Untap, and the generic copy code of
 * CopySpellAbilityAi.doTriggerNoCost (copy the AI's own ability whenever the {2} costs no spell from hand) is never
 * reached for the Rings. Each row is a Draw or a Token copy the hook refuses and the generic branch would take: the same
 * triggering ability under Kurkesh, Onakke Ancient (the same Defined$ TriggeredSpellAbility copy, with no hook) is
 * approved, and under the Rings it is declined.
 */
public class RingsOfBrighthearthHookFirstTest extends AITest {
    private Game game;
    private Player ai;

    private void setUp() {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
    }

    /** The activated ability of {@code card} of the given api, as the AI activated it. */
    private SpellAbility activated(final Card card, final ApiType api) {
        for (final SpellAbility sa : card.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == api) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        throw new AssertionError("no " + api + " ability on " + card);
    }

    /** The copy trigger of {@code name} for {@code copied}, as the trigger handler hands it to the AI. */
    private SpellAbility copyTrigger(final String name, final SpellAbility copied) {
        final Card host = addCard(name, ai);
        for (final Trigger tr : host.getTriggers()) {
            if (tr.getMode() == TriggerType.AbilityCast) {
                final SpellAbility sa = tr.ensureAbility().copy(ai);
                sa.setTrigger(tr);
                sa.setActivatingPlayer(ai);
                sa.setTriggeringObject(AbilityKey.SpellAbility, copied);
                return sa;
            }
        }
        throw new AssertionError("no ability trigger on " + name);
    }

    private AiAbilityDecision decide(final SpellAbility trigger) {
        final SpellAbilityAi logic = SpellApiToAi.Converter.get(ApiType.CopySpellAbility);
        return logic.doTriggerNoCostWithSubs(ai, trigger, false);
    }

    private void assertTheHookDecides(final SpellAbility copied) {
        final SpellAbility rings = copyTrigger(SpecialCardAi.RingsOfBrighthearth.NAME, copied);
        assertFalse("the hook refuses this copy", SpecialCardAi.RingsOfBrighthearth.consider(ai, rings).willingToPlay());
        assertTrue("the generic copy branch takes it: Kurkesh's copy of the same ability is approved",
                decide(copyTrigger("Kurkesh, Onakke Ancient", copied)).willingToPlay());
        assertFalse("under the Rings the hook's refusal stands: the generic branch is not reached",
                decide(rings).willingToPlay());
    }

    /** Jayemdae Tome's draw with four cards left: the hook's library guard (R3) refuses the copy. */
    @Test
    public void aDrawCopyTheHookRefusesIsDeclined() {
        setUp();
        for (int i = 0; i < 4; i++) {
            addCardToZone("Island", ai, ZoneType.Library);
        }
        assertTheHookDecides(activated(addCard("Jayemdae Tome", ai), ApiType.Draw));
    }

    /** The Hive's Wasp with no mana left for the {2}: the hook refuses the copy (its honest mana count). */
    @Test
    public void aTokenCopyTheHookRefusesIsDeclined() {
        setUp();
        for (int i = 0; i < 20; i++) {
            addCardToZone("Island", ai, ZoneType.Library);
        }
        assertTheHookDecides(activated(addCard("The Hive", ai), ApiType.Token));
    }
}
