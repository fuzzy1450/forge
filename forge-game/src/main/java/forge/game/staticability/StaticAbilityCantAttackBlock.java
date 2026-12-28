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
package forge.game.staticability;

import java.util.List;
import java.util.Set;

import org.apache.commons.lang3.tuple.MutablePair;
import org.apache.commons.lang3.tuple.Pair;

import forge.game.Game;
import forge.game.GameEntity;
import forge.game.ability.AbilityUtils;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.cost.Cost;
import forge.game.keyword.Keyword;
import forge.game.player.Player;
import forge.game.zone.ZoneType;

/**
 * The Class StaticAbility_CantBeCast.
 */
public class StaticAbilityCantAttackBlock {

    /**
     * @return the keyword text preventing attacker from attacking, or null if it doesn't have one
     */
    public static String getCantAttackKeyword(final Card attacker) {
        if (attacker.hasKeyword("CARDNAME can't attack.")) {
            return "CARDNAME can't attack.";
        }
        if (attacker.hasKeyword("CARDNAME can't attack or block.")) {
            return "CARDNAME can't attack or block.";
        }
        return null;
    }

    /**
     * The keyword, Detained and CantAttack static ability checks in one answer, as this class answered before
     * upstream split it (#12053) into {@link #getCantAttackKeyword}, {@link Card#isDetained} and
     * {@link #findCantAttackAbility}; kept for the fork's callers (the mode flag tests).
     */
    public static boolean cantAttack(final Card attacker, final GameEntity defender) {
        if (getCantAttackKeyword(attacker) != null) {
            return true;
        }

        if (attacker.isDetained()) {
            return true;
        }

        return findCantAttackAbility(attacker, defender) != null;
    }

    /**
     * @return the first CantAttack static ability preventing attacker from attacking defender, or null
     */
    public static StaticAbility findCantAttackAbility(final Card attacker, final GameEntity defender) {
        final Game game = attacker.getGame();
        if (!game.mayHaveStaticAbilityMode(StaticAbilityMode.CantAttack)) {
            // no static ability of this game has the mode, so the scan would find none
            if (StaticAbilityModeProbe.listener != null) {
                StaticAbilityModeProbe.skipped(game, StaticAbilityMode.CantAttack,
                        () -> findCantAttackAbilityScan(attacker, defender) == null);
            }
            return null;
        }
        return findCantAttackAbilityScan(attacker, defender);
    }

    private static StaticAbility findCantAttackAbilityScan(final Card attacker, final GameEntity defender) {
        for (final Card ca : attacker.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (final StaticAbility stAb : ca.getStaticAbilities()) {
                if (!stAb.checkConditions(StaticAbilityMode.CantAttack)) {
                    continue;
                }

                if (applyCantAttackAbility(stAb, attacker, defender)) {
                    return stAb;
                }
            }
        }
        return null;
    }

    /**
     * TODO Write javadoc for this method.
     *
     * @param stAb a StaticAbility
     * @param card the card
     * @return a Cost
     */
    public static boolean applyCantAttackAbility(final StaticAbility stAb, final Card card, final GameEntity target) {
        final Card hostCard = stAb.getHostCard();
        final Game game = hostCard.getGame();

        if (!stAb.matchesValidParam("ValidCard", card)) {
            return false;
        }
        if (stAb.getIgnoreEffectCards().contains(card)) {
            return false;
        }

        if (!stAb.matchesValidParam("Target", target)) {
            return false;
        }

        // check for "can attack as if didn't have defender" static
        if (stAb.isKeyword(Keyword.DEFENDER) && canAttackDefender(card, target)) {
            return false;
        }

        final Player defender;
        if (target instanceof Player) {
            defender = (Player) target;
        } else {
            Card c = (Card) target;
            if (c.isBattle()) {
                defender = c.getProtectingPlayer();
            } else {
                defender = c.getController();
            }
        }

        if (stAb.hasParam("DefenderNotNearestToYouInChosenDirection")) {
            if (hostCard.getChosenDirection() == null) {
                return false;
            }
            if (target instanceof Card && ((Card) target).isBattle()) {
                return false;
            }
            Player next = card.getController();
            while (!next.isOpponentOf(card.getController())) {
                next = game.getNextPlayerAfter(next, hostCard.getChosenDirection());
            }
            if (defender.equals(next)) {
                return false;
            }
        }
        if (stAb.hasParam("UnlessDefender")) {
            final String type = stAb.getParam("UnlessDefender");
            if (defender.hasProperty(type, hostCard.getController(), hostCard, stAb)) {
                return false;
            }
        }

        return true;
    }

    public static boolean canAttackDefender(final Card card, final GameEntity target) {
        for (final Card ca : card.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (final StaticAbility stAb : ca.getStaticAbilities()) {
                if (!stAb.checkConditions(StaticAbilityMode.CanAttackDefender)) {
                    continue;
                }

                if (applyCanAttackDefenderAbility(stAb, card, target)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean applyCanAttackDefenderAbility(final StaticAbility stAb, final Card card, final GameEntity target) {
        if (!stAb.matchesValidParam("ValidCard", card)) {
            return false;
        }

        if (!stAb.matchesValidParam("ValidAttacked", target)) {
            return false;
        }

        return true;
    }

    public static boolean cantBlock(final Card blocker) {
        if (blocker.isDetained()) {
            return true;
        }

        final Game game = blocker.getGame();
        if (!game.mayHaveStaticAbilityMode(StaticAbilityMode.CantBlock)) {
            // no static ability of this game, the blocker's included, has the mode, so the scan would find none
            if (StaticAbilityModeProbe.listener != null) {
                StaticAbilityModeProbe.skipped(game, Set.of(StaticAbilityMode.CantBlock), List.of(blocker),
                        () -> !cantBlockScan(blocker));
            }
            return false;
        }
        return cantBlockScan(blocker);
    }

    private static boolean cantBlockScan(final Card blocker) {
        final CardCollectionView cards = blocker.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES);
        if (StaticAbilityModeProbe.listener != null) {
            final CardCollection list = new CardCollection(blocker);
            list.addAllUnique(cards);
            return StaticAbilityModeProbe.listener.visits(list, () -> cantBlockVisits(blocker, cards), found -> !found);
        }
        return cantBlockVisits(blocker, cards);
    }

    // the blocker first in case of LKI, then each of the cards not equal to it: the order of a CardCollection of the
    // blocker to which the cards were added, without building one
    private static boolean cantBlockVisits(final Card blocker, final CardCollectionView cards) {
        if (cantBlockAny(blocker, blocker)) {
            return true;
        }
        for (final Card ca : cards) {
            if (ca != null && !ca.equals(blocker) && cantBlockAny(ca, blocker)) {
                return true;
            }
        }
        return false;
    }

    private static boolean cantBlockAny(final Card ca, final Card blocker) {
        StaticAbilityModeProbe.visited(ca);
        for (final StaticAbility stAb : ca.getStaticAbilities()) {
            if (!stAb.checkConditions(StaticAbilityMode.CantBlock)) {
                continue;
            }
            if (applyCantBlockAbility(stAb, blocker)) {
                return true;
            }
        }
        return false;
    }

    public static boolean applyCantBlockAbility(final StaticAbility stAb, final Card blocker) {
        if (!stAb.matchesValidParam("ValidCard", blocker)) {
            return false;
        }
        if (stAb.getIgnoreEffectCards().contains(blocker)) {
            return false;
        }
        return true;
    }

    public static boolean canBlockTapped(final Card card)  {
        final Game game = card.getGame();
        for (final Card ca : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (final StaticAbility stAb : ca.getStaticAbilities()) {
                if (!stAb.checkConditions(StaticAbilityMode.BlockTapped)) {
                    continue;
                }

                if (applyBlockTapped(stAb, card)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean applyBlockTapped(final StaticAbility stAb, final Card card) {
        if (!stAb.matchesValidParam("ValidCard", card)) {
            return false;
        }
        return true;
    }

    public static boolean cantBlockBy(final Card attacker, final Card blocker) {
        if (attacker.isDiving()) {
            return true;
        }
        final Game game = attacker.getGame();
        if (!game.mayHaveStaticAbilityMode(StaticAbilityMode.CantBlockBy)
                && (blocker == null || blocker.getGame() == game)) {
            // no static ability of this game, the attacker's and the blocker's included, has the mode, so the scan
            // would find none
            if (StaticAbilityModeProbe.listener != null) {
                StaticAbilityModeProbe.skipped(game, Set.of(StaticAbilityMode.CantBlockBy),
                        blocker == null ? List.of(attacker) : List.of(attacker, blocker),
                        () -> !cantBlockByScan(attacker, blocker));
            }
            return false;
        }
        return cantBlockByScan(attacker, blocker);
    }

    private static boolean cantBlockByScan(final Card attacker, final Card blocker) {
        final CardCollectionView cards = attacker.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES);
        if (StaticAbilityModeProbe.listener != null) {
            final CardCollection list = new CardCollection(attacker);
            if (blocker != null) {
                list.add(blocker);
            }
            list.addAllUnique(cards);
            return StaticAbilityModeProbe.listener.visits(list, () -> cantBlockByVisits(attacker, blocker, cards),
                    found -> !found);
        }
        return cantBlockByVisits(attacker, blocker, cards);
    }

    // attacker and blocker first in case of LKI (the blocker unless it equals the attacker), then each of the cards
    // equal to neither: the order of a CardCollection of the attacker to which the blocker and then the cards were
    // added, without building one
    private static boolean cantBlockByVisits(final Card attacker, final Card blocker, final CardCollectionView cards) {
        if (cantBlockByAny(attacker, attacker, blocker)) {
            return true;
        }
        final boolean blockerVisited = blocker != null && !blocker.equals(attacker);
        if (blockerVisited && cantBlockByAny(blocker, attacker, blocker)) {
            return true;
        }
        for (final Card ca : cards) {
            if (ca != null && !ca.equals(attacker) && !(blockerVisited && ca.equals(blocker))
                    && cantBlockByAny(ca, attacker, blocker)) {
                return true;
            }
        }
        return false;
    }

    private static boolean cantBlockByAny(final Card ca, final Card attacker, final Card blocker) {
        StaticAbilityModeProbe.visited(ca);
        for (final StaticAbility stAb : ca.getStaticAbilities()) {
            if (!stAb.checkConditions(StaticAbilityMode.CantBlockBy)) {
                continue;
            }
            if (applyCantBlockByAbility(stAb, attacker, blocker)) {
                return true;
            }
        }
        return false;
    }

    /**
     * returns true if attacker can't be blocked by blocker
     *
     * @param stAb
     * @param attacker
     * @param blocker
     * @return boolean
     */
    public static boolean applyCantBlockByAbility(final StaticAbility stAb, final Card attacker, final Card blocker) {
        final Card host = stAb.getHostCard();
        if (!stAb.matchesValidParam("ValidAttacker", attacker)) {
            return false;
        }
        if (stAb.hasParam("ValidBlocker")) {
            boolean stillblock = true;
            for (final String v : stAb.getParam("ValidBlocker").split(",")) {
                if (blocker != null && blocker.isValid(v, host.getController(), host, stAb)) {
                    stillblock = false;
                    // Dragon Hunter check
                    if (v.contains("withoutReach") && canBlockIfReach(attacker, blocker)) {
                        stillblock = true;
                    }
                    // Heartwood Dryad / Wall of Diffusion / Aetherflame Wall / Aether Web check
                    if (v.contains("withoutShadow") && canBlockIfShadow(attacker, blocker)) {
                        stillblock = true;
                    }
                    if (!stillblock) {
                        break;
                    }
                }
            }
            if (stillblock) {
                return false;
            }
        }
        // relative valid relative to each other
        if (!stAb.matchesValidParam("ValidAttackerRelative", attacker, blocker)) {
            return false;
        }
        if (!stAb.matchesValidParam("ValidBlockerRelative", blocker, attacker)) {
            return false;
        }
        if (blocker == null || !stAb.matchesValidParam("ValidDefender", blocker.getController())) {
            return false;
        }
        if (stAb.isKeyword(Keyword.LANDWALK)) {
            if (StaticAbilityIgnoreLandwalk.ignoreLandWalk(attacker, blocker, stAb.getKeyword())) {
                return false;
            }
        }
        return true;
    }

    public static boolean canBlockIfReach(final Card attacker, final Card blocker) {
        final Game game = attacker.getGame();
        if (!game.mayHaveStaticAbilityMode(StaticAbilityMode.CanBlockIfReach)) {
            // no static ability of this game has the mode, so the scan would find none
            if (StaticAbilityModeProbe.listener != null) {
                StaticAbilityModeProbe.skipped(game, StaticAbilityMode.CanBlockIfReach,
                        () -> !canBlockIfReachScan(attacker, blocker));
            }
            return false;
        }
        return canBlockIfReachScan(attacker, blocker);
    }

    private static boolean canBlockIfReachScan(final Card attacker, final Card blocker) {
        for (final Card ca : attacker.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (final StaticAbility stAb : ca.getStaticAbilities()) {
                if (!stAb.checkConditions(StaticAbilityMode.CanBlockIfReach)) {
                    continue;
                }
                if (applyCanBlockIfReachAbility(stAb, attacker, blocker)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean applyCanBlockIfReachAbility(final StaticAbility stAb, final Card attacker, final Card blocker) {
        if (!stAb.matchesValidParam("ValidAttacker", attacker)) {
            return false;
        }
        if (!stAb.matchesValidParam("ValidBlocker", blocker)) {
            return false;
        }
        return true;
    }

    public static boolean canBlockIfShadow(final Card attacker, final Card blocker) {
        final Game game = attacker.getGame();
        if (!game.mayHaveStaticAbilityMode(StaticAbilityMode.CanBlockIfShadow)) {
            // no static ability of this game has the mode, so the scan would find none
            if (StaticAbilityModeProbe.listener != null) {
                StaticAbilityModeProbe.skipped(game, StaticAbilityMode.CanBlockIfShadow,
                        () -> !canBlockIfShadowScan(attacker, blocker));
            }
            return false;
        }
        return canBlockIfShadowScan(attacker, blocker);
    }

    private static boolean canBlockIfShadowScan(final Card attacker, final Card blocker) {
        for (final Card ca : attacker.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (final StaticAbility stAb : ca.getStaticAbilities()) {
                if (!stAb.checkConditions(StaticAbilityMode.CanBlockIfShadow)) {
                    continue;
                }
                if (applyCanBlockIfShadowAbility(stAb, attacker, blocker)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean applyCanBlockIfShadowAbility(final StaticAbility stAb, final Card attacker, final Card blocker) {
        if (!stAb.matchesValidParam("ValidAttacker", attacker)) {
            return false;
        }
        if (!stAb.matchesValidParam("ValidBlocker", blocker)) {
            return false;
        }
        return true;
    }

    /**
     * TODO Write javadoc for this method.
     *
     * @param stAb     a StaticAbility
     * @param attacker the card
     * @return a Cost
     */
    public static Cost getAttackCost(final StaticAbility stAb, final Card attacker, final GameEntity target) {
        final Card hostCard = stAb.getHostCard();

        if (!stAb.matchesValidParam("ValidCard", attacker)) {
            return null;
        }

        if (!stAb.matchesValidParam("Target", target)) {
            return null;
        }
        String costString = stAb.getParam("Cost");
        if (stAb.hasSVar(costString)) {
            boolean remember = stAb.hasParam("RememberingAttacker");
            if (remember) {
                hostCard.addRemembered(attacker);
            }
            // keep X shards
            boolean addX = costString.startsWith("X");
            costString = Integer.toString(AbilityUtils.calculateAmount(hostCard, stAb.getSVar(costString), stAb));
            if (addX) {
                costString += " X";
            }
            if (remember) {
                hostCard.removeRemembered(attacker);
            }
        }

        Cost cost = new Cost(costString, true);

        if (stAb.hasParam("Trigger")) {
            cost.getCostParts().get(0).setTrigger(stAb.getPayingTrigSA());
        }

        return cost;
    }

    /**
     * TODO Write javadoc for this method.
     *
     * @param stAb    a StaticAbility
     * @param blocker the card
     * @return a Cost
     */
    public static Cost getBlockCost(final StaticAbility stAb, final Card blocker, final GameEntity attacker) {
        final Card hostCard = stAb.getHostCard();

        if (!stAb.matchesValidParam("ValidCard", blocker)) {
            return null;
        }

        if (!stAb.matchesValidParam("Attacker", attacker)) {
            return null;
        }
        String costString = stAb.getParam("Cost");
        if (stAb.hasSVar(costString)) {
            boolean addX = costString.startsWith("X");
            costString = Integer.toString(AbilityUtils.calculateAmount(hostCard, stAb.getSVar(costString), stAb));
            if (addX) {
                costString += " X";
            }
        }

        return new Cost(costString, true);
    }

    public static boolean canAttackHaste(final Card attacker, final GameEntity defender) {
        final Game game = attacker.getGame();
        if (!attacker.isSick()) {
            return true;
        }
        for (final Card ca : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (final StaticAbility stAb : ca.getStaticAbilities()) {
                if (!stAb.checkConditions(StaticAbilityMode.CanAttackIfHaste)) {
                    continue;
                }
                if (applyCanAttackHasteAbility(stAb, attacker, defender)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean applyCanAttackHasteAbility(final StaticAbility stAb, final Card card,
            final GameEntity target) {
        if (!stAb.matchesValidParam("ValidCard", card)) {
            return false;
        }

        if (!stAb.matchesValidParam("ValidTarget", target)) {
            return false;
        }
        return true;
    }

    public static Pair<Integer, Integer> getMinMaxBlocker(final Card attacker, final Player defender) {
        MutablePair<Integer, Integer> result = MutablePair.of(1, Integer.MAX_VALUE);

        if (attacker.hasKeyword(Keyword.MENACE)) {
            result.setLeft(2);
        }

        final Game game = attacker.getGame();
        if (!game.mayHaveStaticAbilityMode(StaticAbilityMode.MinMaxBlocker)) {
            // no static ability of this game has the mode, so the scan would change nothing
            if (StaticAbilityModeProbe.listener != null) {
                final int left = result.getLeft();
                StaticAbilityModeProbe.skipped(game, StaticAbilityMode.MinMaxBlocker, () -> {
                    final MutablePair<Integer, Integer> scanned = MutablePair.of(left, Integer.MAX_VALUE);
                    minMaxBlockerScan(attacker, defender, scanned);
                    return scanned.getLeft() == left && scanned.getRight() == Integer.MAX_VALUE;
                });
            }
            return result;
        }
        minMaxBlockerScan(attacker, defender, result);
        return result;
    }

    private static void minMaxBlockerScan(final Card attacker, final Player defender,
            final MutablePair<Integer, Integer> result) {
        final Game game = attacker.getGame();
        for (final Card ca : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (final StaticAbility stAb : ca.getStaticAbilities()) {
                if (!stAb.checkConditions(StaticAbilityMode.MinMaxBlocker)) {
                    continue;
                }
                applyMinMaxBlockerAbility(stAb, attacker, defender, result);
            }
        }
    }

    public static void applyMinMaxBlockerAbility(final StaticAbility stAb, final Card attacker, final Player defender,
            MutablePair<Integer, Integer> result) {
        if (!stAb.matchesValidParam("ValidCard", attacker)) {
            return;
        }

        if (stAb.hasParam("Min")) {
            if ("All".equals(stAb.getParam("Min"))) {
                if (defender != null) {
                    result.setLeft(defender.getCreaturesInPlay().size());
                }
            } else {
                result.setLeft(AbilityUtils.calculateAmount(stAb.getHostCard(), stAb.getParam("Min"), stAb));
            }
        }

        if (stAb.hasParam("Max")) {
            result.setRight(AbilityUtils.calculateAmount(stAb.getHostCard(), stAb.getParam("Max"), stAb));
        }
    }

    public static boolean attackVigilance(final Card card)  {
        final Game game = card.getGame();
        for (final Card ca : game.getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES)) {
            for (final StaticAbility stAb : ca.getStaticAbilities()) {
                if (!stAb.checkConditions(StaticAbilityMode.AttackVigilance)) {
                    continue;
                }

                if (applyAttackVigilanceAbility(stAb, card)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean applyAttackVigilanceAbility(final StaticAbility stAb, final Card card) {
        if (!stAb.matchesValidParam("ValidCard", card)) {
            return false;
        }
        return true;
    }
}
