package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.testng.annotations.Test;

import forge.ai.ComputerUtil;
import forge.ai.SpecialCardAi;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.SimScope;

/**
 * Engineered Explosives (dead-card batch 5, row 29) under a full Flat MC seat, the decision of record. The script keeps
 * AI:RemoveDeck:All, so with no readmit row the walk (AiController.chooseSpellAbilitiesToPlayFromList) never approved
 * its cast or its activation (isFlatMcOnlyPlay), and discovery refuses an X spell from hand. The row's G3 case
 * (SpecialCardAi.EngineeredExplosives.readmit) readmits the owner's hand cast and the controller's activation; the walk
 * then judges them by the row's rule. Every case is red before the fix (no readmit case), the seat in its own Main 2
 * (PermanentAi's Main-2 wait refuses the cast in Main 1 before the rule runs). Private copies of FlatMcReadmitTest's
 * fullSeat, castOf, rowReadmits and walk helpers.
 */
public class EngineeredExplosivesWalkTest extends FlatMcTestBase {
    private static final String CARD = "Engineered Explosives";
    private static final String SOLDIER = "w_1_1_soldier";

    /** The seat under test as the sim runner seats a default word: Flat MC switched on for it, and its full seat. */
    private void fullSeat() {
        setUpGame();
        profile("Default");
        brain().setFlatMonteCarloOverride(true);
        brain().setFlatMcSeat(FlatMcSeat.parse("default"));
        noDeadline();
        put("Island", 10, ai, ZoneType.Library);
        put("Island", 10, opp, ZoneType.Library);
    }

    /** The seat's own second main phase, the board's statics applied. */
    private void ownMainTwo() {
        at(PhaseType.MAIN2, ai);
        game.getAction().checkStateEffects(true);
        assertTrue(brain().flatMonteCarloActive(), "a full seat plays Flat MC");
    }

    private static SpellAbility castOf(final Card c) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isSpell()) {
                sa.setActivatingPlayer(c.getController());
                return sa;
            }
        }
        throw new AssertionError(c + " has no spell");
    }

    private static SpellAbility activationOf(final Card c) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.DestroyAll) {
                sa.setActivatingPlayer(c.getController());
                return sa;
            }
        }
        throw new AssertionError(c + " has no DestroyAll activation");
    }

    private boolean rowReadmits(final SpellAbility sa) {
        return Scoped.under(new SimScope(1L), () -> SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
    }

    @SuppressWarnings("unchecked")
    private List<SpellAbility> walk(final List<SpellAbility> plays, final List<SpellAbility> extras) {
        return (List<SpellAbility>) Reflect.call(brain(), "chooseSpellAbilitiesToPlayFromList", new ArrayList<>(plays),
                true, 4, extras);
    }

    private Card ours(final String name) {
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (name.equals(c.getName())) {
                return c;
            }
        }
        return null;
    }

    @Test(timeOut = 120_000)
    public void theWalkApprovesTheCastAgainstOpposingTokens() {
        fullSeat();
        final SpellAbility cast = castOf(put(CARD, ai, ZoneType.Hand));
        put("Island", 3, ai, ZoneType.Battlefield);
        for (int i = 0; i < 4; i++) {
            addToken(SOLDIER, opp);
        }
        ownMainTwo();
        assertTrue(rowReadmits(cast), "the row readmits our own hand cast");
        assertFalse(brain().isFlatMcOnlyPlay(cast), "its own row readmits it now");
        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(cast), extras);
        assertTrue(approved.contains(cast), "the walk approves the cast; approved " + approved + ", discovered "
                + extras);
        assertEquals(cast.getXManaCostPaid(), Integer.valueOf(0));
    }

    @Test(timeOut = 120_000)
    public void theWalkApprovesTheCastAgainstOpposingOneDrops() {
        fullSeat();
        final SpellAbility cast = castOf(put(CARD, ai, ZoneType.Hand));
        put("Island", 4, ai, ZoneType.Battlefield);
        for (final String name : List.of("Sol Ring", "Llanowar Elves", "Birds of Paradise", "Elvish Mystic")) {
            put(name, opp, ZoneType.Battlefield);
        }
        ownMainTwo();
        assertTrue(rowReadmits(cast), "the row readmits our own hand cast");
        assertFalse(brain().isFlatMcOnlyPlay(cast), "its own row readmits it now");
        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(cast), extras);
        assertTrue(approved.contains(cast), "the walk approves the cast; approved " + approved + ", discovered "
                + extras);
        assertEquals(cast.getXManaCostPaid(), Integer.valueOf(1));
    }

    @Test(timeOut = 120_000)
    public void theWalkApprovesTheActivationAgainstOpposingTokens() {
        fullSeat();
        final SpellAbility act = activationOf(put(CARD, ai, ZoneType.Battlefield));
        put("Island", 2, ai, ZoneType.Battlefield);
        for (int i = 0; i < 4; i++) {
            addToken(SOLDIER, opp);
        }
        ownMainTwo();
        assertTrue(rowReadmits(act), "the row readmits our own activation");
        assertFalse(brain().isFlatMcOnlyPlay(act), "its own row readmits it now");
        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(act), extras);
        assertTrue(approved.contains(act), "the walk approves the activation; approved " + approved
                + ", discovered " + extras);
    }

    @Test(timeOut = 120_000)
    public void theRuleHoldsTheActivationOnANeutralBoard() {
        fullSeat();
        final SpellAbility act = activationOf(put(CARD, ai, ZoneType.Battlefield));
        put("Island", 2, ai, ZoneType.Battlefield);
        put("Grizzly Bears", opp, ZoneType.Battlefield);
        ownMainTwo();
        assertTrue(rowReadmits(act), "the row readmits our own activation: the decline is the rule's");
        assertFalse(brain().isFlatMcOnlyPlay(act), "its own row readmits it now");
        final List<SpellAbility> extras = new ArrayList<>();
        final List<SpellAbility> approved = walk(List.of(act), extras);
        assertFalse(approved.contains(act), "the walk approved a wipe of nothing: " + approved);
    }

    /** End to end: the walk approves the X = 0 cast, it resolves with no counter, the walk approves the activation,
     *  and the opponent's tokens die with the EE. */
    @Test(timeOut = 300_000)
    public void castsThenActivatesInOneMainTwo() {
        fullSeat();
        final SpellAbility cast = castOf(put(CARD, ai, ZoneType.Hand));
        put("Island", 3, ai, ZoneType.Battlefield);
        for (int i = 0; i < 4; i++) {
            addToken(SOLDIER, opp);
        }
        ownMainTwo();
        final List<SpellAbility> approved = walk(List.of(cast), new ArrayList<>());
        assertTrue(approved.contains(cast), "the walk approves the cast; approved " + approved);
        assertEquals(cast.getXManaCostPaid(), Integer.valueOf(0));
        assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, cast, null), "the cast was not played");
        GameSimulator.resolveStack(game, opp);
        final Card ee = ours(CARD);
        assertNotNull(ee, "EE did not enter:\n" + gameStateToString(game));
        assertEquals(ee.getCounters(CounterEnumType.CHARGE), 0);

        final SpellAbility act = activationOf(ee);
        final List<SpellAbility> again = walk(List.of(act), new ArrayList<>());
        assertTrue(again.contains(act), "the walk approves the activation; approved " + again);
        assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, act, null), "the activation was not played");
        GameSimulator.resolveStack(game, opp);
        assertEquals(opp.getCardsIn(ZoneType.Battlefield).stream().filter(Card::isToken).count(), 0L,
                "a token survived:\n" + gameStateToString(game));
        assertEquals(countCardsWithName(game, CARD, ZoneType.Graveyard), 1, "EE is not in our graveyard:\n"
                + gameStateToString(game));
    }
}
