package forge.ai;

import java.util.Arrays;
import java.util.Iterator;
import java.util.NoSuchElementException;

import forge.game.trigger.Trigger;
import forge.util.ExactShadow;
import forge.util.collect.FCollection;
import forge.util.collect.FCollectionView;

/**
 * The triggers one bonus helper of {@link ComputerUtilCombat} walks: every battlefield (and command) card's
 * {@code getTriggers()}, then the combatant's own, in that order, each trigger id once.
 *
 * <p>Item B2 of the exact round (speedup plan 2026-11-29). The helpers used to copy every list into a hashed
 * {@link FCollection} before walking it. This class keeps the lists the helper hands it, at the moments the helper
 * hands them over (so every {@code getCardsIn} and {@code getTriggers} call happens where it happened before), and
 * walks them in place, dropping a trigger whose id it has already visited, as {@link FCollection#addAll} drops an
 * element equal to one it holds ({@code Trigger.equals} compares ids). The first list that reaches an empty
 * collection is taken whole, as {@code FCollection.addAllInternal}'s fast path takes it.</p>
 *
 * <p>{@code -Dforge.exact.off=B2} makes it an {@link FCollection} filled and walked exactly as before. Under
 * {@code -Dforge.exact.shadow=true} it fills that collection too, from the same lists, and the first walk checks its
 * order against it (the same objects, the same order, as many).</p>
 *
 * <p>A local of one helper call: nothing is stored on a card, a game, a trigger or a static. It takes no id, draws no
 * number and reads nothing of the game but the lists' elements and their ids.</p>
 */
final class BattlefieldTriggers implements Iterable<Trigger> {

    /** The old code's collection: filled when B2 is off (and walked), or under the shadow (and compared). */
    private final FCollection<Trigger> old;
    /** Whether the walk in place is the answer. */
    private final boolean inPlace;

    private FCollectionView<Trigger>[] lists;
    private int count;
    private int total;

    /** The collection a bonus helper fills, by the exact-round switches. */
    static BattlefieldTriggers create() {
        if (ExactShadow.off(ExactShadow.B2)) {
            return new BattlefieldTriggers(false, false);
        }
        return new BattlefieldTriggers(true, ExactShadow.ON);
    }

    /** {@code inPlace} false: the old FCollection alone. {@code shadow}: the old one beside the walk, checked. */
    @SuppressWarnings("unchecked")
    BattlefieldTriggers(final boolean inPlace, final boolean shadow) {
        this.inPlace = inPlace;
        this.old = !inPlace || shadow ? new FCollection<>() : null;
        this.lists = inPlace ? new FCollectionView[8] : null;
    }

    /** Where the helpers wrote {@code theTriggers.addAll(card.getTriggers())}. */
    void addAll(final FCollectionView<Trigger> c) {
        if (old != null) {
            old.addAll(c);
        }
        if (!inPlace || c == null || c.isEmpty()) {
            // an empty list adds nothing to the FCollection either (addAllInternal returns before it looks)
            return;
        }
        if (count == lists.length) {
            lists = Arrays.copyOf(lists, count * 2);
        }
        lists[count++] = c;
        total += c.size();
    }

    @Override
    public Iterator<Trigger> iterator() {
        if (!inPlace) {
            return old.iterator();
        }
        if (old != null) {
            ExactShadow.hit(ExactShadow.B2);
            final Iterable<Trigger> walked = this::walk;
            ExactShadow.sameOrder(ExactShadow.B2, walked, old);
        }
        return walk();
    }

    /** The walk in place, without the shadow's check. */
    Iterator<Trigger> walk() {
        return new Walk();
    }

    /** Ids seen so far: open addressing over ints, 0 marking a free slot (id 0 has a flag of its own). */
    private final class Walk implements Iterator<Trigger> {
        private final int[] table;
        private final int mask;
        private boolean seenZero;
        private int visited;
        private int li;
        private Iterator<Trigger> cur;
        private boolean verbatim;
        private Trigger next;

        Walk() {
            int size = 8;
            while (size < total * 2) {
                size <<= 1;
            }
            table = total == 0 ? null : new int[size];
            mask = size - 1;
        }

        @Override
        public boolean hasNext() {
            if (next == null) {
                advance();
            }
            return next != null;
        }

        @Override
        public Trigger next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            final Trigger t = next;
            next = null;
            return t;
        }

        private void advance() {
            while (true) {
                while (cur == null || !cur.hasNext()) {
                    if (li >= count) {
                        return;
                    }
                    final FCollectionView<Trigger> src = lists[li++];
                    // FCollection.addAllInternal copies an FCollection source with no duplicate test when the
                    // collection is still empty and has no hash table: here, when nothing has been visited yet
                    verbatim = visited == 0 && src instanceof FCollection<?>;
                    cur = src.iterator();
                }
                final Trigger t = cur.next();
                if (t == null) {
                    continue;
                }
                final int id = t.getId();
                if (!mark(id) && !verbatim) {
                    continue;
                }
                visited++;
                next = t;
                return;
            }
        }

        /** Records {@code id}; false when it was already recorded. */
        private boolean mark(final int id) {
            if (id == 0) {
                if (seenZero) {
                    return false;
                }
                seenZero = true;
                return true;
            }
            int i = (id * 0x9E3779B9) & mask;
            while (true) {
                final int at = table[i];
                if (at == 0) {
                    table[i] = id;
                    return true;
                }
                if (at == id) {
                    return false;
                }
                i = (i + 1) & mask;
            }
        }
    }
}
