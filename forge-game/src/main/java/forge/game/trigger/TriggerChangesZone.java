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
package forge.game.trigger;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import forge.util.IterableUtil;
import org.apache.commons.lang3.ArrayUtils;

import com.google.common.collect.Sets;

import forge.game.ability.AbilityKey;
import forge.game.ability.AbilityUtils;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.card.CardLists;
import forge.game.card.CardPredicates;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.ExactShadow;
import forge.util.Expressions;
import forge.util.Localizer;

/**
 * <p>
 * Trigger_ChangesZone class.
 * </p>
 *
 * @author Forge
 * @version $Id$
 */
public class TriggerChangesZone extends Trigger {

    /**
     * <p>
     * Constructor for Trigger_ChangesZone.
     * </p>
     *
     * @param params
     *            a {@link java.util.HashMap} object.
     * @param host
     *            a {@link forge.game.card.Card} object.
     * @param intrinsic
     *            the intrinsic
     */
    public TriggerChangesZone(final Map<String, String> params, final Card host, final boolean intrinsic) {
        super(params, host, intrinsic);
        correctZones();
    }

    /** {@inheritDoc}
     * @param runParams*/
    @Override
    public final boolean performTest(final Map<AbilityKey, Object> runParams) {
        if (hasParam("Origin")) {
            if (!getParam("Origin").equals("Any")) {
                if (getParam("Origin") == null) {
                    return false;
                }
                if (!ArrayUtils.contains(
                    getParam("Origin").split(","), runParams.get(AbilityKey.Origin)
                )) {
                    return false;
                }
            }
        }

        if (hasParam("Destination")) {
            if (!getParam("Destination").equals("Any")) {
                if (!ArrayUtils.contains(
                    getParam("Destination").split(","), runParams.get(AbilityKey.Destination)
                )) {
                    return false;
                }
            }
        }

        if (hasParam("ExcludedOrigins")) {
            if (ArrayUtils.contains(
                    getParam("ExcludedOrigins").split(","), runParams.get(AbilityKey.Origin)
            )) {
                return false;
            }
        }

        if (hasParam("ExcludedDestinations")) {
            if (ArrayUtils.contains(
                getParam("ExcludedDestinations").split(","), runParams.get(AbilityKey.Destination)
            )) {
                return false;
            }
        }

        if ("Battlefield".equals(getParam("Origin")) && getActiveZone() != null && getActiveZone().contains(ZoneType.Graveyard)) {
            // extra check for Boneyard Scourge
            CardCollectionView lastState = (CardCollectionView) runParams.get(AbilityKey.LastStateGraveyard);
            if (!lastState.contains(getHostCard())) {
                return false;
            }
        }

        Card moved = (Card) runParams.get(AbilityKey.Card);
        if (hasParam("ValidCard")) {
            // CR 603.10a leaves battlefield or GY look back in time
            if ("Battlefield".equals(getParam("Origin"))
                    || ("Graveyard".equals(getParam("Origin")) && !"Battlefield".equals(getParam("Destination")))) {
                moved = (Card) runParams.get(AbilityKey.CardLKI);
            } else if ("Exile".equals(getParam("Origin")) && !"Battlefield".equals(getParam("Destination"))
                    && "Battlefield".equals(runParams.get(AbilityKey.Destination))) {
                // a trigger for a card that leaves exile, not for a permanent that enters from there: the battlefield's
                // copy of what entered knows nothing of the exile, so the card is looked at as it last was there
                moved = (Card) runParams.get(AbilityKey.CardLKI);
            } else if ("Battlefield".equals(runParams.get(AbilityKey.Destination))) {
                List<Card> etbLKI = moved.getController().getZone(ZoneType.Battlefield).getCardsAddedThisTurn(null);
                if (ExactShadow.off(ExactShadow.T1)) {
                    etbLKI.sort(CardPredicates.compareByGameTimestamp());
                    moved = etbLKI.get(etbLKI.lastIndexOf(moved));
                } else {
                    final Card found = latestEnteredOnePass(etbLKI, moved);
                    if (ExactShadow.ON) {
                        ExactShadow.hit(ExactShadow.T1);
                        ExactShadow.sameIdentity(ExactShadow.T1, found, latestEnteredSorted(etbLKI, moved));
                    }
                    moved = found;
                }
            }

            if (!matchesValidParam("ValidCard", moved)) {
                return false;
            }
        }

        if (hasParam("CheckOnTriggeredCard")) {
            final String[] condition = getParam("CheckOnTriggeredCard").split(" ", 2);

            final String comparator = condition.length < 2 ? "GE1" : condition[1];
            final int referenceValue = AbilityUtils.calculateAmount(getHostCard(), comparator.substring(2), this);
            final int actualValue = AbilityUtils.calculateAmount(moved, condition[0], this);
            if (!Expressions.compare(actualValue, comparator.substring(0, 2), referenceValue)) {
                return false;
            }
        }

        if (!matchesValidParam("ValidCause", runParams.get(AbilityKey.Cause))) {
            return false;
        }

        if (hasParam("Fizzle")) {
            if (!runParams.containsKey(AbilityKey.Fizzle)) {
                return false;
            }
            Boolean val = (Boolean) runParams.get(AbilityKey.Fizzle);
            if ("True".equals(getParam("Fizzle")) != val) {
                return false;
            }
        }

        if (hasParam("NotThisAbility")) {
            if (runParams.containsKey(AbilityKey.Cause)) {
                SpellAbility cause = (SpellAbility) runParams.get(AbilityKey.Cause);
                if (cause != null && this.equals(cause.getRootAbility().getTrigger())) {
                    return false;
                }
            }
        }

        /* this trigger only activates for the nth spell you cast this turn */
        if (hasParam("ConditionYouCastThisTurn")) {
            final String compare = getParam("ConditionYouCastThisTurn");
            List<Card> thisTurnCast = getHostCard().getGame().getStack().getSpellCardsCastThisTurn();
            thisTurnCast = CardLists.filterControlledByAsList(thisTurnCast, getHostCard().getController());

            // checks which card this spell was the castSA
            SpellAbility castSA = getHostCard().getCastSA();
            int left = IterableUtil.indexOf(thisTurnCast, CardPredicates.castSA(Predicate.isEqual(castSA)));
            int right = Integer.parseInt(compare.substring(2));
            if (!Expressions.compare(left + 1, compare, right)) {
                return false;
            }
        }

        return true;
    }

    /**
     * The entering card's state as performTest looked it up before the exact round (speedup plan 2026-11-29, T1):
     * the list sorted by game timestamp (a stable sort), then the element at the last index equal to {@code moved}.
     * Sorts {@code etbLKI} in place. Throws as that code throws: UnsupportedOperationException for an immutable empty
     * list (List.of()), IndexOutOfBoundsException when no element equals {@code moved}.
     */
    public static Card latestEnteredSorted(final List<Card> etbLKI, final Card moved) {
        etbLKI.sort(CardPredicates.compareByGameTimestamp());
        return etbLKI.get(etbLKI.lastIndexOf(moved));
    }

    /**
     * The same element as {@link #latestEnteredSorted} in one pass, without sorting: of the elements {@code e} with
     * {@code moved.equals(e)}, the one with the largest game timestamp, ties to the later position in the list (what
     * the last index after a stable ascending sort is). When none is equal it returns
     * {@code latestEnteredSorted(etbLKI, moved)}, which throws exactly as the sorting code does on that list. Reads
     * only the list's elements, their ids and timestamps; takes no id, draws nothing, keeps nothing.
     */
    public static Card latestEnteredOnePass(final List<Card> etbLKI, final Card moved) {
        Card best = null;
        long bestTimestamp = 0L;
        for (final Card e : etbLKI) {
            if (moved.equals(e)) {
                final long t = e.getGameTimestamp();
                if (best == null || t >= bestTimestamp) {
                    best = e;
                    bestTimestamp = t;
                }
            }
        }
        if (best == null) {
            return latestEnteredSorted(etbLKI, moved);
        }
        return best;
    }

    /** {@inheritDoc} */
    @Override
    public final void setTriggeringObjects(final Map<AbilityKey, Object> objects, Map<AbilityKey, Object> runParams) {
        // TODO use better way to always copy both Card and CardLKI
        if ("Battlefield".equals(getParam("Origin"))) {
            objects.put(AbilityKey.Card, runParams.get(AbilityKey.CardLKI));
            objects.put(AbilityKey.NewCard, runParams.get(AbilityKey.Card));
        } else {
            AbilityKey.copyKeys(runParams, objects, AbilityKey.Card, AbilityKey.CardLKI);
        }
    }

    @Override
    public String getImportantStackObjects(SpellAbility sa) {
        StringBuilder sb = new StringBuilder();
        sb.append(Localizer.getInstance().getMessage("lblZoneChanger")).append(": ").append(sa.getTriggeringObject(AbilityKey.Card));
        return sb.toString();
    }

    protected void correctZones() {
        // only if host zones isn't set
        if (validHostZones != null) {
            return;
        }

        // in case the game is null (for GUI) the later check does fail
        if (getHostCard().getGame() == null) {
            return;
        }

        if (!hasParam("ValidCard")) {
            return;
        }

        if (hasParam("Origin")) {
            // leave battlefield
            boolean leavesBattlefield = ArrayUtils.contains(
                getParam("Origin").split(","), ZoneType.Battlefield.toString()
            );
            // Static triggers aren't triggered abilities rules-wise
            if (leavesBattlefield && !isStatic()) {
                setActiveZone(EnumSet.of(ZoneType.Battlefield));
            }
        }

        // enter Zone Effect only for Self
        if (getParam("ValidCard").contains("Self") && (!hasParam("Origin") || "Any".equals(getParam("Origin")))) {
            setActiveZone(Sets.newEnumSet(ZoneType.listValueOf(getParam("Destination")), ZoneType.class));
        }
    }

}
