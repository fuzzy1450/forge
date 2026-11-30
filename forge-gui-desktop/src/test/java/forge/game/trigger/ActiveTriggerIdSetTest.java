package forge.game.trigger;

import java.util.ArrayList;
import java.util.List;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.AITest;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * T9 of the exact round (2026-11-29): {@link TriggerHandler#resetActiveListByIdSet} answers each trigger's
 * duplicate-id test from the ids the rebuild has added, where {@link TriggerHandler#resetActiveListByScan} (the code
 * before T9) scans the list. Both must leave the same triggers, the very objects, in the same order, on any board:
 * with triggers in play, in hand (inactive by zone), two triggers sharing one id, and after the board changes.
 */
public class ActiveTriggerIdSetTest extends AITest {

    private static final String ETB = "Mode$ ChangesZone | Origin$ Any | Destination$ Battlefield | ValidCard$ Creature"
            + " | TriggerZones$ Battlefield | TriggerDescription$ test";

    private static List<Trigger> byScan(final TriggerHandler handler) {
        handler.resetActiveListByScan(null);
        return new ArrayList<>(handler.getActiveTriggersView());
    }

    private static List<Trigger> byIdSet(final TriggerHandler handler) {
        handler.resetActiveListByIdSet(null);
        return new ArrayList<>(handler.getActiveTriggersView());
    }

    private static void assertSameObjectsInOrder(final String why, final List<Trigger> scan, final List<Trigger> set) {
        AssertJUnit.assertEquals(why + ": as many", scan.size(), set.size());
        for (int i = 0; i < scan.size(); i++) {
            AssertJUnit.assertSame(why + ": element " + i, scan.get(i), set.get(i));
        }
    }

    @Test
    public void bothRebuildsLeaveTheSameListAsTheBoardChanges() {
        final Game game = initAndCreateGame();
        final Player p0 = game.getPlayers().get(0);
        final Player p1 = game.getPlayers().get(1);
        final TriggerHandler handler = game.getTriggerHandler();

        addCard("Soul Warden", p0);
        addCard("Soul Warden", p1);
        addCardToZone("Soul Warden", p1, ZoneType.Hand);
        game.getAction().checkStateEffects(true);

        final List<Trigger> first = byScan(handler);
        AssertJUnit.assertFalse("the board has active triggers", first.isEmpty());
        assertSameObjectsInOrder("first board", first, byIdSet(handler));
        assertSameObjectsInOrder("a second rebuild of the same board", byScan(handler), byIdSet(handler));

        // the board changes: one more trigger in play, then one leaves play
        final Card more = addCard("Soul Warden", p0);
        final List<Trigger> grown = byScan(handler);
        AssertJUnit.assertTrue("the new card's trigger is active", grown.size() > first.size());
        assertSameObjectsInOrder("after a card enters", grown, byIdSet(handler));

        game.getAction().moveToGraveyard(more, null);
        assertSameObjectsInOrder("after a card leaves", byScan(handler), byIdSet(handler));
    }

    @Test
    public void aSecondTriggerWithAnActiveIdIsLeftOutByBoth() {
        final Game game = initAndCreateGame();
        final Player p = game.getPlayers().get(1);
        final TriggerHandler handler = game.getTriggerHandler();

        final Card host = addCard("Island", p);
        final Card other = addCard("Island", p);
        final Trigger t = TriggerHandler.parseTrigger(ETB, host, true);
        host.addTrigger(t);
        // the same trigger, so the same id, seen again through a second card
        other.addTrigger(t);
        // a look-back copy keeps the id of the trigger it copies
        final Trigger lki = t.copy(other, true);
        AssertJUnit.assertEquals("an lki copy keeps the id", t.getId(), lki.getId());
        other.addTrigger(lki);

        final List<Trigger> scan = byScan(handler);
        int withId = 0;
        for (final Trigger a : scan) {
            if (a.getId() == t.getId()) {
                withId++;
            }
        }
        AssertJUnit.assertEquals("one trigger per id", 1, withId);
        assertSameObjectsInOrder("shared ids", scan, byIdSet(handler));

        // the public entry point gives the same list too, whichever path the properties select
        handler.resetActiveTriggers(false, null);
        assertSameObjectsInOrder("resetActiveTriggers", scan, new ArrayList<>(handler.getActiveTriggersView()));
    }
}
