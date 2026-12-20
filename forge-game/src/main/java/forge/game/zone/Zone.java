/*
 * Forge: Play Magic: the Gathering.
 * Copyright (C) 2011  Forge Team
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package forge.game.zone;

import java.util.*;
import java.util.function.Predicate;

import com.google.common.collect.ListMultimap;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import com.google.common.collect.MultimapBuilder;

import forge.card.CardStateName;
import forge.game.Game;
import forge.game.GameType;
import forge.game.card.*;
import forge.game.event.EventValueChangeType;
import forge.game.event.GameEventZone;
import forge.game.player.Player;
import forge.game.player.PlayerView;
import forge.util.MyRandom;
import forge.util.Visitor;

/**
 * <p>
 * DefaultPlayerZone class.
 * </p>
 *
 * @author Forge
 * @version $Id: PlayerZone.java 17582 2012-10-19 22:39:09Z Max mtg $
 */
public class Zone implements java.io.Serializable, Iterable<Card> {
    private static final long serialVersionUID = -5687652485777639176L;

    private final CardCollection cardList = new CardCollection();
    protected final ZoneType zoneType;
    protected final Game game;

    protected final transient ListMultimap<ZoneType, Card> cardsAddedThisTurn = MultimapBuilder.enumKeys(ZoneType.class).arrayListValues().build();
    protected final transient ListMultimap<ZoneType, Card> cardsAddedLastTurn = MultimapBuilder.enumKeys(ZoneType.class).arrayListValues().build();
    protected final transient Map<Card, ZoneType> enteredFromThisTurn = Maps.newHashMap();

    // the replacement walk's summary of this zone (summarizeWalk), or null, and the list version and counter epoch
    // the zone had at the last summarized walk that found none valid
    private transient WalkSummary walkSummary;
    private transient long lastWalkVersion = Long.MIN_VALUE;
    private transient long lastWalkCounterEpoch;

    // might support different order via preference later
    private static final Comparator<Card> COMPARATOR = Comparator.comparingInt((Card c) -> c.getCMC())
            .thenComparing(c -> c.getColor().getOrderWeight())
            .thenComparing(Comparator.comparing(Card::getName))
            .thenComparing(Card::hasPerpetual);

    protected void sort() {
        cardList.sort(COMPARATOR);
    }

    public Zone(final ZoneType zone0, Game game0) {
        zoneType = zone0;
        game = game0;
    }

    protected void onChanged() {
    }

    public Player getPlayer() { // generic zones like stack have no player associated
        return null;
    }

    public ZoneView getView() {
        return new ZoneView(PlayerView.get(getPlayer()), zoneType);
    }

    public final void reorder(final Card c, final int index) {
        cardList.remove(c);
        cardList.add(index, c);
    }

    public final void add(final Card c) {
        add(c, null);
    }
    public final void add(final Card c, final Integer index) {
        add(c, index, null);
    }
    public void add(final Card c, Integer index, final Card latestState) {
        add(c, index, latestState, false);
    }
    public void add(final Card c, Integer index, final Card latestState, final boolean rollback) {
        if (index != null && cardList.isEmpty() && index > 0) {
            // something went wrong, most likely the method fired when the game was in an unexpected state
            // (e.g. conceding during the mana payment prompt)
            System.out.println("Warning: tried to add a card to zone with a specific non-zero index, but the zone was empty! Canceling Zone#add to avoid a crash.");
            return;
        }

        // Prioritize commanders, the planar die, and planes in the command zone.
        if (index == null && zoneType == ZoneType.Command) {
            if (c.isCommander()) {
                index = 0;
                if (game.getRules().hasAppliedVariant(GameType.Oathbreaker) && c.getRules().canBeSignatureSpell()
                        && !cardList.isEmpty() && cardList.get(0).isCommander()) {
                    index = 1; //signature spell should return to being second card in command zone if oathbreaker is there too
                }
            } else if ("Planar Dice".equals(c.getName()) || c.isPlane()) {
                index = 0;
                for (final Card card : cardList) {
                    if (!card.isCommander() && !"Planar Dice".equals(card.getName())
                            && !(c.isPlane() && card.isPlane())) {
                        break;
                    }
                    index++;
                }
            }
        }

        if (!rollback) {
            // Immutable cards are usually emblems and effects
            if (!c.isImmutable()) {
                final Zone oldZone = game.getZoneOf(c);
                final ZoneType zt = oldZone == null ? ZoneType.Stack : oldZone.getZoneType();

                // don't go in there if its a control change
                if (zt != zoneType) {
                    c.setTurnInController(getPlayer());
                    c.setTurnInZone(game.getPhaseHandler().getTurn());
                    if (latestState != null) {
                        cardsAddedThisTurn.put(zt, latestState);
                        enteredFromThisTurn.put(latestState, zt);
                    }
                }
            }

            if (zoneType != ZoneType.Battlefield) {
                c.setTapped(false);
            }

            if (zoneType == ZoneType.Graveyard && c.isPermanent() && !c.isToken()) {
                c.getOwner().descend();
            }
        }

        c.setZone(this);
        noteCardOfAnotherGame(c);

        if ((zoneType == ZoneType.Battlefield || !c.isToken() || c.getCurrentStateName() == CardStateName.PreparedSpell) || (zoneType == ZoneType.Stack && c.getCopiedPermanent() != null)) {
            if (index == null) {
                cardList.add(c);
            } else {
                cardList.add(index, c);
            }
        }
        onChanged();

        game.fireEvent(new GameEventZone(zoneType, getPlayer(), EventValueChangeType.Added, c));
   }

    // a card of another game (or of none) in this game's zone: its static abilities note their modes elsewhere, so this
    // game can no longer tell which modes its zones hold (see Game#mayHaveStaticAbilityMode)
    private void noteCardOfAnotherGame(final Card c) {
        if (game != null && c.getGame() != game) {
            game.saturateStaticAbilityModes(zoneType); // the zone type, for the probe
        }
    }

    public final boolean contains(final Card c) {
        return cardList.contains(c);
    }

    public final boolean contains(final Predicate<Card> condition) {
        return cardList.anyMatch(condition);
    }

    public void remove(final Card c) {
        if (cardList.remove(c)) {
            onChanged();
            game.fireEvent(new GameEventZone(zoneType, getPlayer(), EventValueChangeType.Removed, c));
        }
    }

    public final void setCards(final Iterable<Card> cards) {
        cardList.clear();
        for (Card c : cards) {
            c.setZone(this);
            noteCardOfAnotherGame(c);
            cardList.add(c);
        }
        onChanged();
        game.fireEvent(new GameEventZone(zoneType, getPlayer(), EventValueChangeType.ComplexUpdate, null));
    }

    public final void removeAllCards(boolean forcedWithoutEvents) {
        if (forcedWithoutEvents) {
            cardList.clear();
        } else {
            for (Card c : cardList) {
                remove(c);
            }
        }
    }

    public final boolean is(final ZoneType zone) {
        return zone == zoneType;
    }

    public final boolean is(final ZoneType zone, final Player player) {
        return zoneType == zone && player == getPlayer();
    }

    public final ZoneType getZoneType() {
        return zoneType;
    }

    public final int size() {
        return cardList.size();
    }

    public final Card get(final int index) {
        return cardList.get(index);
    }

    public final CardCollectionView getCards() {
        return getCards(true);
    }

    public CardCollectionView getCards(final boolean filter) {
        return cardList; // Non-Battlefield PlayerZones don't care about the filter
    }

    public final boolean isEmpty() {
        return cardList.isEmpty();
    }

    public final List<Card> getCardsAddedThisTurn(final ZoneType origin) {
        return getCardsAdded(cardsAddedThisTurn, origin);
    }

    public final List<Card> getCardsAddedLastTurn(final ZoneType origin) {
        return getCardsAdded(cardsAddedLastTurn, origin);
    }

    public final boolean isCardAddedThisTurn(final Card card, final ZoneType origin) {
        if (cardsAddedThisTurn.containsEntry(origin, card)) {
            return origin.equals(enteredFromThisTurn.get(card));
        }
        return false;
    }

    private static List<Card> getCardsAdded(final ListMultimap<ZoneType, Card> cardsAdded, final ZoneType origin) {
        if (origin != null) {
            return Lists.newArrayList(cardsAdded.get(origin));
        }

        if (cardsAdded.isEmpty()) {
            return List.of();
        }

        // all cards if key == null
        return Lists.newArrayList(cardsAdded.values());
    }

    public final void resetCardsAddedThisTurn() {
        cardsAddedLastTurn.clear();
        cardsAddedLastTurn.putAll(cardsAddedThisTurn);
        cardsAddedThisTurn.clear();
        enteredFromThisTurn.clear();
    }

    @Override
    public Iterator<Card> iterator() {
        return cardList.iterator();
    }

    public void shuffle() {
        Collections.shuffle(cardList, MyRandom.getRandom());
        onChanged();
    }

    @Override
    public String toString() {
        return zoneType.toString();
    }

    public Zone getLKICopy(Map<Integer, Card> cachedMap) {
        Zone result = new Zone(zoneType, game);

        // a snapshot of the whole zone: ReplacementEffect.copy leaves out what an effect's last run left on its ability
        if (game != null) {
            game.beginZoneSnapshot();
        }
        try {
            result.setCards(CardCopyService.getLKICopyList(getCards(), cachedMap));
        } finally {
            if (game != null) {
                game.endZoneSnapshot();
            }
        }

        return result;
    }

    public void saveLKI(Card c, Card old) {
        final Zone oldZone = game.getZoneOf(old);
        final ZoneType zt = oldZone == null ? ZoneType.Stack : oldZone.getZoneType();
        if (zt == zoneType) {
            return;
        }
        Card lki = CardCopyService.getLKICopy(c);
        cardsAddedThisTurn.put(zt, lki);
        enteredFromThisTurn.put(lki, zt);
    }

    /**
     * What the replacement walk may pass in this zone's list: the positions of the cards it must still visit, in
     * order, each with the events (Card#knownReplacementEvents) it is known to have a replacement effect for, -1 for
     * a card nothing is known of. Every other card was knownToHaveNoReplacementEffects. It holds while the list's
     * version and the game's counter epoch are those it was made at and the zone keeps it: every card it passes or
     * knows events of is marked with this zone (Card#getWalkSummaryZone), and a write to what those answers read
     * drops it first (Card#walkInputsChanged). The list's version only grows. The epoch, the zone's summary, the
     * marks and the cards' answers can go back together, when the GUI's undo (GameMemento) restores every field to
     * a capture: a summary it brings back then holds only for a list untouched since that capture (a restored list
     * moves its version on), whose cards' answers are what they were when the summary held.
     */
    static final class WalkSummary {
        final int version;
        final long counterEpoch;
        final int[] index;
        final long[] events;

        WalkSummary(final int version, final long counterEpoch, final int[] index, final long[] events) {
            this.version = version;
            this.counterEpoch = counterEpoch;
            this.index = index;
            this.events = events;
        }
    }

    /**
     * Drops this zone's replacement walk summary (Card#walkInputsChanged). The next walk only notes the zone, so that
     * the card that changed is read by it before a summary is made again.
     */
    public final void dropWalkSummary() {
        if (walkSummary != null) {
            walkSummary = null;
            lastWalkVersion = Long.MIN_VALUE;
            if (WalkSummaryProbe.verify) {
                WalkSummaryProbe.noteDropped(this);
            }
        }
    }

    /** Whether this very card object (not only an equal one, as an LKI copy is) is in this zone's list. */
    final boolean holdsObject(final Card c) {
        return cardList.contains(c) && cardList.get(c) == c;
    }

    /** This zone's replacement walk summary if it still holds, else null. */
    final WalkSummary validWalkSummary() {
        final WalkSummary s = walkSummary;
        if (s == null || s.version != cardList.version() || s.counterEpoch != game.getWalkCounterEpoch()) {
            return null;
        }
        return s;
    }

    public final boolean hasValidWalkSummary() {
        return validWalkSummary() != null;
    }

    /**
     * Makes this zone's replacement walk summary from what its cards are known to have, reading them only: no card's
     * replacement effects are read, so nothing is made, no id is taken and nothing is drawn. A card is passed or has
     * its events kept only when it is a card of this zone's game (so that a counter put on it through another card
     * moves the epoch this summary was made at) and no other zone's summary that still holds marks it (a card in two
     * lists stays a card to visit in the second); each such card is marked with this zone.
     */
    final WalkSummary summarizeWalk() {
        final CardCollection list = cardList;
        final int n = list.size();
        final int[] index = new int[n];
        final long[] events = new long[n];
        int k = 0;
        for (int i = 0; i < n; i++) {
            final Card c = list.get(i);
            final Zone mark = c.getWalkSummaryZone();
            long known = -1L;
            if (c.getGame() == game && (mark == null || mark == this || !mark.hasValidWalkSummary())) {
                known = c.knownReplacementEvents();
            }
            if (known != 0L) {
                index[k] = i;
                events[k] = known;
                k++;
            }
            if (known != -1L) {
                c.setWalkSummaryZone(this);
            } else if (mark == this) {
                c.setWalkSummaryZone(null);
            }
        }
        final WalkSummary s = new WalkSummary(list.version(), game.getWalkCounterEpoch(),
                Arrays.copyOf(index, k), Arrays.copyOf(events, k));
        walkSummary = s;
        if (WalkSummaryProbe.verify) {
            WalkSummaryProbe.noteBuild(this);
        }
        return s;
    }

    /**
     * Visitor.visitAll over this zone's list for Game#forEachCardInGameSummarized: the same visits in the same order,
     * except that while this zone's summary holds and {@code summaryUsable} does (null: always), the cards the visitor
     * would return true for at once having done nothing (see there) are passed. The summary is looked up again before
     * every jump, so that a visit that changes the list, a card or the counters, or makes a new summary, is followed
     * from the next position exactly as the plain loop would follow it. A summary is made, at the start of a walk, for
     * a zone that has none that holds and has not changed since the last such walk.
     */
    public final boolean visitSummarized(final Visitor<Card> visitor, final long events,
            final java.util.function.BooleanSupplier summaryUsable) {
        final CardCollection list = cardList;
        final boolean probe = WalkSummaryProbe.verify;
        if (validWalkSummary() == null) {
            if (walkSummary != null) {
                // a summary that no longer holds never holds again (unless an undo restores the whole game)
                if (probe) {
                    WalkSummaryProbe.noteInvalid(this, walkSummary, list.version());
                }
                walkSummary = null;
            } else if (probe) {
                WalkSummaryProbe.noteNone(this);
            }
            final long version = list.version();
            final long epoch = game.getWalkCounterEpoch();
            if (version == lastWalkVersion && epoch == lastWalkCounterEpoch) {
                summarizeWalk();
            } else {
                lastWalkVersion = version;
                lastWalkCounterEpoch = epoch;
            }
        } else if (probe) {
            WalkSummaryProbe.noteValid(this);
        }
        if (probe) {
            return WalkSummaryProbe.visitLockStep(this, list, visitor, events, summaryUsable);
        }
        WalkSummary seen = null;
        int e = 0;
        int i = 0;
        while (i < list.size()) {
            final WalkSummary s = validWalkSummary();
            if (s != null && (summaryUsable == null || summaryUsable.getAsBoolean())) {
                final int[] index = s.index;
                if (s != seen) {
                    // a summary made since (by a walk a visit made): its entries are positions in today's list, and
                    // the scan below passes those before i
                    seen = s;
                    e = 0;
                }
                while (e < index.length && (index[e] < i || (s.events[e] & events) == 0)) {
                    e++;
                }
                if (e == index.length) {
                    return true;
                }
                i = index[e];
            }
            if (!visitor.visit(list.get(i))) {
                return false;
            }
            i++;
        }
        return true;
    }

    /** The first k with index[k] >= i (index ascending), or index.length. */
    static int firstAtOrAfter(final int[] index, final int i) {
        int lo = 0;
        int hi = index.length;
        while (lo < hi) {
            final int mid = (lo + hi) >>> 1;
            if (index[mid] < i) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    public void updateLKI(Card c) {
        final ZoneType zt = enteredFromThisTurn.get(c);
        if (zt == null) {
            return;
        }
        final List<Card> added = cardsAddedThisTurn.get(zt);
        final int idx = added.lastIndexOf(c);
        if (idx >= 0) {
            added.set(idx, CardCopyService.getLKICopy(c));
        }
    }
}
