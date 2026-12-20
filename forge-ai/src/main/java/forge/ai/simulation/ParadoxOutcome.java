package forge.ai.simulation;

import java.util.ArrayList;
import java.util.List;

import forge.ai.ComputerUtilCost;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Paradoxical Outcome: return any number of your nonland, nontoken permanents to your hand and draw a card for each.
 * The Moxen and the other cheap artifacts come back for nothing, so the more of them are in play the more the spell
 * draws and the less it costs: it is cast when it draws enough cards, with everything that can safely be returned as
 * its targets (the rollouts only ever choose a few). Not what the loop needs on the battlefield: Time Vault, The One
 * Ring, planeswalkers and anything with counters stay.
 */
public final class ParadoxOutcome {
    static final String PARADOXICAL_OUTCOME = "Paradoxical Outcome";
    /**
     * The card this class was written for (the class comment above; fork commit af7df3488ea). The sure cast is this
     * card's alone: the shape test below (a ChangeZone to Hand targeting what "YouCtrl") also matches 62 cards that
     * return from the graveyard or exile, Peerless Recycling among them, and 8 more from the battlefield (Rescue, Narrow
     * Escape, Scapegoat...). Upstream (2e249914d01) now filters by this name first; the fork's gate (refusal) keeps
     * its census and its failed-cast refusal behind that filter.
     */
    public static final String CARD = PARADOXICAL_OUTCOME;
    /** Fewer returned permanents than this and the spell is not worth its mana and a card. */
    static final int MIN_TARGETS = 4;
    /** The library must outlast the draw by this many cards. */
    static final int LIBRARY_MARGIN = 6;

    private ParadoxOutcome() {
    }

    /** Whether returning this permanent loses nothing the deck wants to keep. */
    public static boolean returnable(final Card c) {
        return !c.isLand() && !c.isToken() && !c.isPlaneswalker() && !VaultLoop.isVault(c)
                && !"The One Ring".equals(c.getName()) && !c.hasCounters();
    }

    /** The permanents it returns, in the order they were put into play. */
    static List<Card> targets(final Player ai) {
        final List<Card> list = new ArrayList<>();
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (returnable(c)) {
                list.add(c);
            }
        }
        return list;
    }

    /**
     * The cast of Paradoxical Outcome with its targets set, or null when it is not the time. Only {@link #CARD} is
     * returned, and not when it failed to cast this turn or would have more targets than it allows ({@link #refusal}).
     */
    public static SpellAbility sureCast(final Player ai, final List<SpellAbility> candidates) {
        final Game game = ai.getGame();
        final PhaseHandler ph = game.getPhaseHandler();
        if (!ph.isPlayerTurn(ai) || !game.getStack().isEmpty() || !(ph.is(PhaseType.MAIN1) || ph.is(PhaseType.MAIN2))) {
            return null;
        }
        final List<Card> returned = targets(ai);
        if (returned.size() < MIN_TARGETS || ai.getCardsIn(ZoneType.Library).size() < returned.size() + LIBRARY_MARGIN) {
            return null;
        }
        for (final SpellAbility sa : candidates) {
            final Card host = sa == null ? null : sa.getHostCard();
            // by card, not by the shape of the script: Life from the Loam and Scapegoat are ChangeZone spells to the hand too
            if (host == null || !PARADOXICAL_OUTCOME.equals(host.getName())
                    || !sa.isSpell() || !host.isInZone(ZoneType.Hand) || sa.getApi() != ApiType.ChangeZone
                    || !"Hand".equals(sa.getParamOrDefault("Destination", "")) || !sa.usesTargeting()
                    || !"Battlefield".equals(sa.getParamOrDefault("Origin", ""))
                    || !sa.getParamOrDefault("ValidTgts", "").contains("YouCtrl")) {
                continue; // Life from the Loam is also a ChangeZone to the hand aimed at "YouCtrl" cards: its cards are in the graveyard
            }
            sa.setActivatingPlayer(ai);
            sa.resetTargets();
            final int max = sa.getTargetRestrictions().getMaxTargets(host, sa);
            for (final Card c : returned) {
                if (sa.getTargets().size() >= max) {
                    break;
                }
                if (sa.canTarget(c)) { // whatever the card is, only what it can really target
                    sa.getTargets().add(c);
                }
            }
            if (sa.getTargets().size() >= MIN_TARGETS && game.getStack().hasLegalTargeting(sa) && sa.canPlay()
                    && ComputerUtilCost.canPayCost(sa, ai, false)) {
                // the gate, after upstream's conditions (2e249914d01: the card's name in the candidate filter above, the
                // target count and their legality here), which now take every other card before it: its NAME refusal is
                // kept as a second guard and its census count of that refusal stays at zero
                final RefusedPlayCensus.Sure refused = refusal(ai, host, sa);
                if (RefusedPlayCensus.ON) {
                    RefusedPlayCensus.sureCast(ai, refused == null ? RefusedPlayCensus.Sure.RETURNED : refused,
                            host.getName());
                }
                if (refused == null) {
                    return sa;
                }
            }
            sa.resetTargets();
        }
        return null;
    }

    /**
     * Why a castable candidate is not the sure cast, null when it is: another card than {@link #CARD}; a cast that
     * could not be put on the stack earlier this turn (ComputerUtil.handlePlayingSpellAbility refuses it again, so
     * offering it is a loop); more targets than the spell allows.
     */
    static RefusedPlayCensus.Sure refusal(final Player ai, final Card host, final SpellAbility sa) {
        if (!CARD.equals(host.getName())) {
            return RefusedPlayCensus.Sure.NAME;
        }
        if (ai.getController() instanceof PlayerControllerAi pc && pc.getAi().hasFailedToCast(sa)) {
            return RefusedPlayCensus.Sure.FAILED;
        }
        if (sa.getTargets().size() > sa.getMaxTargets()) {
            return RefusedPlayCensus.Sure.TARGETS;
        }
        return null;
    }
}
