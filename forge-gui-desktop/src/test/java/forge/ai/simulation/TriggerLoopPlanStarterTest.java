package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertTrue;

import java.util.List;

import org.testng.annotations.Test;

import forge.ai.ComputerUtilAbility;
import forge.ai.ComputerUtilCost;
import forge.ai.SpecialCardAi;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * MR-36 (review interplay F2, selfkill M1): TriggerLoopPlan.nivMizzet's starter, the cheapest untargeted instant or
 * sorcery in hand, is approved by the plan alone (AiController.loopApproved: canPlay, the cost, legal targeting), so it
 * skips a spell the fork's own-library floor refuses (SpecialCardAi.OwnLibraryFloor.breachesCast, dead-card batch 4 row
 * 77C) and a spell DelayedLoss flags (a Pact, mana value 0: the last veto refuses it at the price of the priority).
 */
public class TriggerLoopPlanStarterTest extends FlatMcTestBase {

    /** Niv-Mizzet, Parun with Curiosity on it, lands for the hand, {@code library} cards in the AI's library, the hand. */
    private void board(final int library, final String... hand) {
        setUpGame();
        noDeadline();
        put("Island", 3, ai, ZoneType.Battlefield);
        put("Mountain", 3, ai, ZoneType.Battlefield);
        final Card niv = put("Niv-Mizzet, Parun", ai, ZoneType.Battlefield);
        niv.setSickness(false);
        put("Curiosity", ai, ZoneType.Battlefield).attachToEntity(niv, null, true);
        put("Island", library, ai, ZoneType.Library);
        put("Island", 20, opp, ZoneType.Library);
        for (final String name : hand) {
            put(name, ai, ZoneType.Hand);
        }
        at(PhaseType.MAIN1, ai);
    }

    private List<SpellAbility> candidates() {
        return ComputerUtilAbility.getSpellAbilities(ai.getCardsIn(ZoneType.Hand), ai);
    }

    /** loopApproved's checks, without the failed-cast memo. */
    private boolean approve(final SpellAbility sa) {
        sa.setActivatingPlayer(ai);
        return sa.canPlay() && ComputerUtilCost.canPayCost(sa, ai, false) && game.getStack().hasLegalTargeting(sa);
    }

    private SpellAbility spellOf(final String name) {
        for (final SpellAbility sa : candidates()) {
            if (sa.isSpell() && sa.getHostCard().getName().equals(name)) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        throw new AssertionError("no spell of " + name + " in hand");
    }

    private String starter() {
        final SpellAbility sa = TriggerLoopPlan.next(ai, candidates(), this::approve);
        return sa == null ? null : sa.getHostCard().getName();
    }

    @Test(timeOut = 120000)
    public void theStarterIsNotADrawSpellTheLibraryFloorRefuses() {
        // five cards left: Brainstorm takes three and Niv-Mizzet's cast trigger one (cost 4 >= room 5 - MARGIN 3), and
        // its four pings do not reach the opponent's 20; Pyretic Ritual takes only Niv-Mizzet's one (1 < 2)
        board(5, "Brainstorm", "Pyretic Ritual");
        assertTrue(SpecialCardAi.OwnLibraryFloor.breachesCast(ai, spellOf("Brainstorm")),
                "setup: the floor refuses Brainstorm on five cards");
        assertFalse(SpecialCardAi.OwnLibraryFloor.breachesCast(ai, spellOf("Pyretic Ritual")),
                "setup: the floor lets Pyretic Ritual through");
        assertEquals(starter(), "Pyretic Ritual",
                "the cheapest starter the floor refuses is skipped; the next one starts the chain");
    }

    @Test(timeOut = 120000)
    public void anEmptyLibraryOffersNoStarter() {
        // Niv-Mizzet's mandatory cast draw meets an empty library: the floor's hard clause, a sure loss
        board(0, "Opt");
        assertTrue(SpecialCardAi.OwnLibraryFloor.breachesCast(ai, spellOf("Opt")), "setup: the floor refuses Opt");
        assertEquals(starter(), null, "no starter the floor refuses: the plan offers nothing");
    }

    @Test(timeOut = 120000)
    public void aPactIsNotTheStarter() {
        board(20, "Pact of the Titan", "Opt");
        assertEquals(DelayedLoss.kind(spellOf("Pact of the Titan")), DelayedLoss.Kind.PACT, "setup: a Pact");
        assertEquals(starter(), "Opt", "the Pact (mana value 0) is skipped; the cantrip starts the chain");
    }

    @Test(timeOut = 120000)
    public void anOrdinaryCantripStillStartsTheChain() {
        board(20, "Opt");
        assertFalse(SpecialCardAi.OwnLibraryFloor.breachesCast(ai, spellOf("Opt")), "setup: twenty cards are deep enough");
        final SpellAbility sa = TriggerLoopPlan.next(ai, candidates(), this::approve);
        assertNotNull(sa, "an ordinary library and an ordinary cantrip: the chain starts");
        assertEquals(sa.getHostCard().getName(), "Opt");
    }
}
