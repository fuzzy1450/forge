package forge.ai;

import static org.testng.Assert.expectThrows;
import static org.testng.AssertJUnit.assertEquals;
import static org.testng.AssertJUnit.assertFalse;
import static org.testng.AssertJUnit.assertSame;
import static org.testng.AssertJUnit.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.testng.annotations.Test;

import forge.game.Game;
import forge.game.ability.AbilityKey;
import forge.game.card.Card;
import forge.game.card.CardCopyService;
import forge.game.player.Player;
import forge.game.trigger.TriggerChangesZone;
import forge.game.zone.ZoneType;

/**
 * T1 of the exact speed-up round (speedup plan 2026-11-29): TriggerChangesZone.performTest found the entering card's
 * state by sorting this turn's entered cards by game timestamp and taking the last index equal to the moved card. The
 * one pass (latestEnteredOnePass) must hand back the very same object, on a real board and after it changes, with
 * the tie rule (equal timestamps: the later position) and the two throws of the sorting code (List.of(): the sort's
 * UnsupportedOperationException; not found: get(-1)'s IndexOutOfBoundsException, same message).
 */
public class TriggerChangesZoneEtbLookupTest extends AITest {

    private static List<Card> entered(final Player p) {
        return p.getZone(ZoneType.Battlefield).getCardsAddedThisTurn(null);
    }

    /** Both look-ups on two copies of the zone's list, for every card in it and for the battlefield's cards. */
    private static void assertSameAnswers(final Player p) {
        final List<Card> probes = new ArrayList<>(entered(p));
        probes.addAll(p.getCardsIn(ZoneType.Battlefield));
        assertFalse(probes.isEmpty());
        for (final Card moved : probes) {
            final Card onePass = TriggerChangesZone.latestEnteredOnePass(entered(p), moved);
            final Card sorted = TriggerChangesZone.latestEnteredSorted(entered(p), moved);
            assertSame("look-up of " + moved, sorted, onePass);
        }
    }

    private Card enter(final Game game, final String name, final Player p) {
        final Card inHand = addCardToZone(name, p, ZoneType.Hand);
        return game.getAction().moveTo(ZoneType.Battlefield, inHand, null, AbilityKey.newMap());
    }

    @Test
    public void sameCardOnARealBoardAndAfterItChanges() {
        final Game game = initAndCreateGame();
        final Player p = game.getPlayers().get(1);
        enter(game, "Grizzly Bears", p);
        enter(game, "Forest", p);
        assertSameAnswers(p);

        // the board changes between two calls: more entries, one card leaving and coming back
        final Card bears = enter(game, "Grizzly Bears", p);
        enter(game, "Llanowar Elves", p);
        assertSameAnswers(p);
        final Card again = game.getAction().moveTo(ZoneType.Hand, bears, null, AbilityKey.newMap());
        enter(game, "Island", p);
        game.getAction().moveTo(ZoneType.Battlefield, again, null, AbilityKey.newMap());
        assertSameAnswers(p);
    }

    @Test
    public void tiesGoToTheLaterPositionAndTheLargestTimestampWins() {
        final Game game = initAndCreateGame();
        final Player p = game.getPlayers().get(1);
        final Card card = enter(game, "Grizzly Bears", p);
        final Card other = enter(game, "Forest", p);
        final Card first = CardCopyService.getLKICopy(card);
        final Card second = CardCopyService.getLKICopy(card);
        assertTrue(first.equals(second));
        assertTrue(first != second);

        // two LKIs of one card at equal timestamps (as under two origin keys): the later position
        first.setGameTimestamp(5L);
        second.setGameTimestamp(5L);
        other.setGameTimestamp(7L);
        List<Card> list = new ArrayList<>(List.of(first, other, second));
        assertSame(second, TriggerChangesZone.latestEnteredOnePass(new ArrayList<>(list), card));
        assertSame(TriggerChangesZone.latestEnteredSorted(new ArrayList<>(list), card),
                TriggerChangesZone.latestEnteredOnePass(new ArrayList<>(list), card));

        // the larger timestamp wins whatever its position
        second.setGameTimestamp(9L);
        list = new ArrayList<>(List.of(second, other, first));
        assertSame(second, TriggerChangesZone.latestEnteredOnePass(new ArrayList<>(list), card));
        assertSame(TriggerChangesZone.latestEnteredSorted(new ArrayList<>(list), card),
                TriggerChangesZone.latestEnteredOnePass(new ArrayList<>(list), card));
        first.setGameTimestamp(9L);
        assertSame(first, TriggerChangesZone.latestEnteredOnePass(new ArrayList<>(list), card));
        assertSame(TriggerChangesZone.latestEnteredSorted(new ArrayList<>(list), card),
                TriggerChangesZone.latestEnteredOnePass(new ArrayList<>(list), card));
    }

    @Test
    public void throwsAsTheSortingCodeDoes() {
        final Game game = initAndCreateGame();
        final Player p = game.getPlayers().get(1);
        final Card card = createCard("Grizzly Bears", p);

        // nothing entered: List.of(), whose sort throws
        final List<Card> none = entered(p);
        assertTrue(none.isEmpty());
        expectThrows(UnsupportedOperationException.class, () -> TriggerChangesZone.latestEnteredSorted(entered(p), card));
        expectThrows(UnsupportedOperationException.class, () -> TriggerChangesZone.latestEnteredOnePass(entered(p), card));

        // something entered, not the card asked for: get(-1)
        enter(game, "Forest", p);
        enter(game, "Island", p);
        final IndexOutOfBoundsException sorted = expectThrows(IndexOutOfBoundsException.class,
                () -> TriggerChangesZone.latestEnteredSorted(entered(p), card));
        final IndexOutOfBoundsException onePass = expectThrows(IndexOutOfBoundsException.class,
                () -> TriggerChangesZone.latestEnteredOnePass(entered(p), card));
        assertEquals(sorted.getMessage(), onePass.getMessage());
        assertEquals(sorted.getClass(), onePass.getClass());
    }
}
