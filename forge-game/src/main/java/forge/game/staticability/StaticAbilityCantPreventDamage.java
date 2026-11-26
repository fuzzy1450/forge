package forge.game.staticability;

import java.util.List;
import java.util.Set;

import forge.game.Game;
import forge.game.GameEntity;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.zone.ZoneType;

public class StaticAbilityCantPreventDamage {

    // target is null when the caller only knows the source (AI forecasts)
    public static boolean cantPreventDamage(final Card source, final GameEntity target, final boolean isCombat) {
        final Game game = source.getGame();
        if (!game.mayHaveStaticAbilityMode(StaticAbilityMode.CantPreventDamage)) {
            // no static ability of this game, the source's included, has the mode, so the scan would find none
            if (StaticAbilityModeProbe.listener != null) {
                StaticAbilityModeProbe.skipped(game, Set.of(StaticAbilityMode.CantPreventDamage), List.of(source),
                        () -> !scan(source, target, isCombat));
            }
            return false;
        }
        return scan(source, target, isCombat);
    }

    private static boolean scan(final Card source, final GameEntity target, final boolean isCombat) {
        final CardCollectionView cards = source.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES);
        if (StaticAbilityModeProbe.listener != null) {
            final CardCollection list = new CardCollection(cards);
            list.add(source);
            return StaticAbilityModeProbe.listener.visits(list, () -> visits(source, target, isCombat, cards), found -> !found);
        }
        return visits(source, target, isCombat, cards);
    }

    // the cards, then the source (an LKI copy, say) unless it equals one of them: the order of a CardCollection of the
    // cards to which the source was added, without building one
    private static boolean visits(final Card source, final GameEntity target, final boolean isCombat, final CardCollectionView cards) {
        boolean sourceVisited = false;
        for (final Card ca : cards) {
            if (ca.equals(source)) {
                sourceVisited = true;
            }
            if (any(ca, source, target, isCombat)) {
                return true;
            }
        }
        return !sourceVisited && any(source, source, target, isCombat);
    }

    private static boolean any(final Card ca, final Card source, final GameEntity target, final boolean isCombat) {
        StaticAbilityModeProbe.visited(ca);
        for (final StaticAbility stAb : ca.getStaticAbilities()) {
            if (!stAb.checkConditions(StaticAbilityMode.CantPreventDamage)) {
                continue;
            }
            if (applyCantPreventDamage(stAb, source, target, isCombat)) {
                return true;
            }
        }
        return false;
    }

    public static boolean applyCantPreventDamage(final StaticAbility stAb, final Card source, final GameEntity target, final boolean isCombat) {
        if (stAb.hasParam("IsCombat")) {
            if (stAb.getParam("IsCombat").equals("True") != isCombat) {
                return false;
            }
        }

        if (!stAb.matchesValidParam("ValidSource", source)) {
            return false;
        }
        if (stAb.hasParam("Affected")) {
            if (target == null || !stAb.matchesValidParam("Affected", target)) {
                return false;
            }
        }
        return true;
    }

}
