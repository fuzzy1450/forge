package forge.ai;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

import org.testng.AssertJUnit;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import forge.ai.simulation.FlatMcTestBase;
import forge.game.card.Card;
import forge.game.card.CardCopyService;
import forge.game.combat.Combat;
import forge.game.phase.PhaseType;
import forge.game.trigger.Trigger;
import forge.game.zone.ZoneType;
import forge.util.collect.FCollection;
import forge.util.collect.FCollectionView;

/**
 * Item B2 of the exact round: the walk in place visits the very triggers the old FCollection held, in its order, on
 * boards built here, after the board changes, with an LKI copy's shared trigger ids and with duplicates in the first
 * list (which FCollection.addAll's fast path keeps).
 */
public class BattlefieldTriggersTest extends FlatMcTestBase {

    @BeforeMethod
    public void setUp() {
        setUpGame();
    }

    /** The old code, verbatim: what the six bonus helpers built before B2. */
    private static FCollection<Trigger> oldCollection(final List<FCollectionView<Trigger>> lists) {
        final FCollection<Trigger> theTriggers = new FCollection<>();
        for (final FCollectionView<Trigger> l : lists) {
            theTriggers.addAll(l);
        }
        return theTriggers;
    }

    private static BattlefieldTriggers filled(final boolean inPlace, final boolean shadow,
            final List<FCollectionView<Trigger>> lists) {
        final BattlefieldTriggers bt = new BattlefieldTriggers(inPlace, shadow);
        for (final FCollectionView<Trigger> l : lists) {
            bt.addAll(l);
        }
        return bt;
    }

    private static List<Trigger> drain(final Iterable<Trigger> it) {
        final List<Trigger> out = new ArrayList<>();
        for (final Trigger t : it) {
            out.add(t);
        }
        return out;
    }

    /** The same objects in the same order: identity, not equals (equals is the id). */
    private static void assertSameOrder(final List<Trigger> want, final List<Trigger> got) {
        AssertJUnit.assertEquals("length", want.size(), got.size());
        for (int i = 0; i < want.size(); i++) {
            AssertJUnit.assertSame("element " + i, want.get(i), got.get(i));
        }
    }

    /** The lists a helper hands over: battlefield, command, then the combatant's own (when there is one). */
    private List<FCollectionView<Trigger>> helperLists(final Card own) {
        final List<FCollectionView<Trigger>> lists = new ArrayList<>();
        for (final Card c : game.getCardsIn(ZoneType.Battlefield)) {
            lists.add(c.getTriggers());
        }
        for (final Card c : game.getCardsIn(ZoneType.Command)) {
            lists.add(c.getTriggers());
        }
        if (own != null) {
            lists.add(own.getTriggers());
        }
        return lists;
    }

    private void assertAllModesAgree(final List<FCollectionView<Trigger>> lists) {
        final List<Trigger> want = drain(oldCollection(lists));
        assertSameOrder(want, drain(filled(true, false, lists)));
        assertSameOrder(want, drain(filled(false, false, lists)));
        // the shadow instance checks itself at iterator(); a mismatch would throw ExactShadow.Mismatch
        assertSameOrder(want, drain(filled(true, true, lists)));
        // the walk is re-iterable: a second walk gives the same sequence
        final BattlefieldTriggers twice = filled(true, false, lists);
        drain(twice);
        assertSameOrder(want, drain(twice));
    }

    @Test
    public void emptyBoardWalksNothing() {
        assertAllModesAgree(helperLists(null));
        AssertJUnit.assertFalse(new BattlefieldTriggers(true, false).iterator().hasNext());
    }

    @Test
    public void boardWithTriggersMatchesTheOldCollection() {
        final Card mothrider = put("Araba Mothrider", ai, ZoneType.Battlefield);
        put("Araba Mothrider", opp, ZoneType.Battlefield);
        put("Grizzly Bears", 3, opp, ZoneType.Battlefield);
        final Card bears = put("Grizzly Bears", opp, ZoneType.Battlefield);
        AssertJUnit.assertFalse("the board has triggers", drain(oldCollection(helperLists(null))).isEmpty());
        assertAllModesAgree(helperLists(null));
        // the combatant's own list is a second copy of a battlefield card's: its triggers are dropped by id
        assertAllModesAgree(helperLists(mothrider));
        assertAllModesAgree(helperLists(bears));
    }

    @Test
    public void boardChangesBetweenTwoCalls() {
        final Card mothrider = put("Araba Mothrider", ai, ZoneType.Battlefield);
        final Card bears = put("Grizzly Bears", opp, ZoneType.Battlefield);
        // the bears attack the AI and the Mothrider blocks them, as CountersPutAiTest sets a combat up: every trigger
        // of the helper is asked through combatTriggerWillTrigger, which answers false while the game has no combat
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_BLOCKERS, opp);
        final Combat combat = new Combat(opp);
        combat.addAttacker(bears, ai);
        combat.addBlocker(bears, mothrider);
        game.getPhaseHandler().setCombat(combat);
        AssertJUnit.assertSame("the game's combat", combat, game.getCombat());
        assertAllModesAgree(helperLists(bears));
        final int before = ComputerUtilCombat.predictPowerBonusOfBlocker(bears, mothrider, true);
        AssertJUnit.assertEquals("Bushido 1 on the blocker", 1, before);

        put("Araba Mothrider", ai, ZoneType.Battlefield);
        put("Brothers Yamazaki", opp, ZoneType.Battlefield);
        assertAllModesAgree(helperLists(bears));
        assertAllModesAgree(helperLists(mothrider));
        AssertJUnit.assertEquals(before, ComputerUtilCombat.predictPowerBonusOfBlocker(bears, mothrider, true));

        game.getAction().moveToGraveyard(mothrider, null);
        assertAllModesAgree(helperLists(mothrider));
        assertAllModesAgree(helperLists(null));
    }

    @Test
    public void lkiCopySharesIdsAndTheFirstListWins() {
        final Card mothrider = put("Araba Mothrider", ai, ZoneType.Battlefield);
        put("Grizzly Bears", opp, ZoneType.Battlefield);
        final Card lki = CardCopyService.getLKICopy(mothrider);
        final List<FCollectionView<Trigger>> lists = helperLists(lki);
        final FCollectionView<Trigger> own = lists.get(lists.size() - 1);
        AssertJUnit.assertFalse("the LKI copy has triggers", own.isEmpty());
        final List<Trigger> walked = drain(filled(true, false, lists));
        for (final Trigger t : own) {
            // an LKI trigger keeps its id (Trigger.copy with lki): the battlefield card's object is the one walked
            boolean idSeen = false;
            for (final Trigger w : walked) {
                AssertJUnit.assertNotSame("the LKI copy's object is dropped", t, w);
                idSeen |= w.getId() == t.getId();
            }
            AssertJUnit.assertTrue("its id is walked once, from the real card", idSeen);
        }
        assertAllModesAgree(lists);
    }

    @Test
    public void duplicatesInTheFirstListAreKeptAsTheFastPathKeepsThem() {
        final Card mothrider = put("Araba Mothrider", ai, ZoneType.Battlefield);
        final FCollectionView<Trigger> real = mothrider.getTriggers();
        AssertJUnit.assertFalse(real.isEmpty());
        final Trigger t = real.iterator().next();
        final Trigger twin = t.copy(mothrider, true); // same id, another object
        AssertJUnit.assertEquals(t.getId(), twin.getId());
        AssertJUnit.assertNotSame(t, twin);

        final FCollection<Trigger> first = new FCollection<>();
        first.addAllUnique(Arrays.asList(t, twin)); // no duplicate test: both are held
        final FCollection<Trigger> second = new FCollection<>();
        second.addAllUnique(Arrays.asList(twin, t));

        // first list verbatim: both kept; the second list adds nothing
        final List<FCollectionView<Trigger>> lists = Arrays.asList(first, second);
        final List<Trigger> want = drain(oldCollection(lists));
        AssertJUnit.assertEquals(2, want.size());
        assertAllModesAgree(lists);

        // an empty list first does not end the fast path; a non-empty one does
        final List<FCollectionView<Trigger>> afterEmpty = Arrays.asList(new FCollection<Trigger>(), first, second);
        assertAllModesAgree(afterEmpty);
        final FCollection<Trigger> other = new FCollection<>();
        other.add(put("Brothers Yamazaki", opp, ZoneType.Battlefield).getTriggers().iterator().next());
        final List<FCollectionView<Trigger>> notFirst = Arrays.asList(other, first, second);
        final List<Trigger> wantNotFirst = drain(oldCollection(notFirst));
        AssertJUnit.assertEquals("the in-list twin is dropped once the list is not first", 2, wantNotFirst.size());
        assertAllModesAgree(notFirst);
    }

    @Test
    public void manyTriggersStayInOrder() {
        // past FCollection's hash threshold (8) and the walk's first table size
        put("Araba Mothrider", 12, ai, ZoneType.Battlefield);
        put("Brothers Yamazaki", 6, opp, ZoneType.Battlefield);
        assertAllModesAgree(helperLists(null));
        final Iterator<Trigger> it = filled(true, false, helperLists(null)).iterator();
        int n = 0;
        while (it.hasNext()) {
            it.next();
            n++;
        }
        AssertJUnit.assertEquals(oldCollection(helperLists(null)).size(), n);
    }
}
