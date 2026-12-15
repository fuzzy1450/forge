package forge.ai.simulation;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.google.common.collect.ImmutableMultiset;

import forge.game.Game;
import forge.game.GameEntity;
import forge.game.card.Card;
import forge.game.phase.PhaseHandler;
import forge.game.player.Player;
import forge.game.player.PlayerOutcome;
import forge.game.zone.PlayerZone;
import forge.game.zone.Zone;
import forge.game.zone.ZoneType;

/**
 * What a rollout must leave as it found it in the real game it copies (MTG_DeckMaker's tools/combo-ai/flat-mc/SPEC.md,
 * section 4.6, and docs/superpowers/specs/2026-12-13-rollout-guards-design.md):
 * <ul>
 * <li>the game's registered players, timestamp, next card id, stack size, phase, turn and active player, whether it is
 * over, its monarch, its initiative, and day or night;
 * <li>each registered player's floating mana, life, counters and outcome, how often it was damaged this turn, and its
 * lands played and spells cast this turn;
 * <li>the cards, in order, of each player's zones over {@link Player#ALL_ZONES} and of the stack zone;
 * <li>each permanent's state: tapped, damage, counters, controller, what it is attached to, face down, phased out, and
 * how many cards have saddled and crewed it this turn.
 * </ul>
 * {@link FlatMcGame#bracket} takes one before every rollout and checks the real game against it on every return, so a
 * rollout that wrote one of these ends the game as an Error saying what it changed, instead of the game playing on from
 * a state the search changed.
 *
 * <p>A reading must not write to the game, and some getters do: {@link Game#getCardsIn} keeps the list it made, a
 * zone's iterator and lookups write to its list, and a card makes its abilities and its face-down state when it is
 * first asked for them. So the zones are read by place, and no card is asked for those. A reading is some hundreds of
 * getters, against the copy of the whole game that every rollout makes; text is put together for an Error alone.
 */
public final class RealGameSnapshot {
    /** The most changes a message lists: it counts the rest. */
    private static final int LISTED = 5;

    /** The fields of a player's zones, in {@link Player#ALL_ZONES}' order: named once, not at every reading. */
    private static final List<String> ZONE_SIZES = zoneFields(" zone");
    private static final List<String> ZONE_CARDS = zoneFields(" zone, card");

    /**
     * A field of a player or of a permanent, or of the game itself when {@code of} is null. Two are one field only for
     * the same object: a card's and a player's own equals go by id, and a copy of the game keeps the ids. The record's
     * hash, by id and name, agrees with that.
     */
    private record Field(GameEntity of, String name) {
        @Override
        public boolean equals(final Object o) {
            return o instanceof Field f && f.of == of && f.name.equals(name);
        }

        @Override
        public String toString() {
            return of == null ? name : nameOf(of) + (of instanceof Player ? "'s " : " ") + name;
        }
    }

    private final Game real;
    /** Each field's value, in the order a message lists the changes: a copy where a getter hands out the live one. */
    private final Map<Field, Object> values = new LinkedHashMap<>();

    private RealGameSnapshot(final Game real) {
        this.real = real;
        final PhaseHandler ph = real.getPhaseHandler();
        final Player[] players = real.getRegisteredPlayers().toArray(new Player[0]);
        read(null, "timestamp", real.getTimestamp());
        read(null, "next card id", real.getCardIdCounter());
        read(null, "registered players", players.length);
        for (final Player p : players) {
            for (int z = 0; z < ZONE_SIZES.size(); z++) {
                final PlayerZone zone = p.getZone(Player.ALL_ZONES.get(z));
                read(p, ZONE_SIZES.get(z), zone == null ? 0 : zone.size());
            }
            read(p, "floating mana", p.getManaPool().totalMana());
        }
        read(null, "stack", real.getStack().size());
        read(null, "stack zone", real.getStackZone().size());
        read(null, "phase", ph.getPhase());
        read(null, "turn", ph.getTurn());

        read(null, "game over", real.isGameOver());
        read(null, "active player", ph.getPlayerTurn());
        read(null, "monarch", real.getMonarch());
        read(null, "initiative", real.getHasInitiative());
        read(null, "day or night", real.isDay() ? "day" : real.isNight() ? "night" : "neither");
        read(null, "registered player", players);
        for (final Player p : players) {
            read(p, "life", p.getLife());
            // damage comes off the life only when the player's own game next deals any, but is counted here at once
            read(p, "times damaged this turn", p.getDamageReceivedThisTurn().size());
            read(p, "counters", ImmutableMultiset.copyOf(p.getCounters()));
            read(p, "outcome", p.getOutcome());
            read(p, "lands played this turn", p.getLandsPlayedThisTurn());
            read(p, "spells cast this turn", p.getSpellsCastThisTurn());
        }
        for (final Player p : players) {
            for (int z = 0; z < ZONE_CARDS.size(); z++) {
                read(p, ZONE_CARDS.get(z), cardsOf(p.getZone(Player.ALL_ZONES.get(z))));
            }
        }
        read(null, "stack zone, card", cardsOf(real.getStackZone()));
        for (final Player p : players) {
            for (final Card c : cardsOf(p.getZone(ZoneType.Battlefield))) {
                readPermanent(c);
            }
        }
    }

    private void readPermanent(final Card c) {
        read(c, "tapped", c.isTapped());
        read(c, "damage", c.getDamage());
        read(c, "counters", ImmutableMultiset.copyOf(c.getCounters()));
        read(c, "controller", c.getController());
        read(c, "attached to", c.getEntityAttachedTo());
        read(c, "face down", c.isFaceDown());
        read(c, "phased out", c.isPhasedOut());
        read(c, "saddled this turn by", c.getSaddledByThisTurn() == null ? 0 : c.getSaddledByThisTurn().size());
        read(c, "crewed this turn by", c.getCrewedByThisTurn().size());
    }

    /** {@code real}'s fields as they stand. A reading that fails throws {@link RolloutWroteRealGame}. */
    public static RealGameSnapshot of(final Game real) {
        return checked(RealGameSnapshot.class, () -> new RealGameSnapshot(real));
    }

    /**
     * Reads {@code real}'s fields again and throws {@link RolloutWroteRealGame} when one has changed, or when the check
     * fails: {@code a rollout wrote the real game: <field> <before> -> <after>}, up to {@value #LISTED} changes in the
     * fields' order joined by "; ", then how many more there are.
     */
    public void requireSame(final Game real) {
        final List<String> changes = checked(RealGameSnapshot.class, () -> changesTo(new RealGameSnapshot(real)));
        if (changes.isEmpty()) {
            return;
        }
        final int listed = Math.min(changes.size(), LISTED);
        throw new RolloutWroteRealGame("a rollout wrote the real game: " + String.join("; ", changes.subList(0, listed))
                + (changes.size() == listed ? "" : "; and " + (changes.size() - listed) + " more"));
    }

    /**
     * Every field of this reading with another value in {@code now}. A permanent or a player that only one of the two
     * readings holds has nothing to be compared with: its zone tells it, or the registered players do. A list tells its
     * first place that differs, counted from 1, and nothing when its length changed, which its size has told.
     */
    private List<String> changesTo(final RealGameSnapshot now) {
        final List<String> changes = new ArrayList<>();
        values.forEach((field, before) -> {
            if (!now.values.containsKey(field)) {
                return;
            }
            final Object after = now.values.get(field);
            if (before instanceof GameEntity[] was) {
                final GameEntity[] is = (GameEntity[]) after;
                final int i = firstDifference(was, is);
                if (i >= 0) {
                    changes.add(field + " " + (i + 1) + ": " + change(was[i], is[i]));
                }
            } else if (!same(before, after)) {
                changes.add(field + " " + change(before, after));
            }
        });
        return changes;
    }

    /** The first place at which two lists of one length hold different objects; -1 when there is none, or when their
     *  lengths differ. */
    private static int firstDifference(final GameEntity[] before, final GameEntity[] after) {
        if (before.length == after.length) {
            for (int i = 0; i < before.length; i++) {
                if (before[i] != after[i]) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** A card or a player is the same only as the object it was (see {@link Field}); anything else by its value. */
    private static boolean same(final Object before, final Object after) {
        return before instanceof GameEntity ? before == after : Objects.equals(before, after);
    }

    /** {@code before -> after}. Two objects that read alike are two: a card that changes zones becomes a new one that
     *  keeps its name and id. */
    private String change(final Object before, final Object after) {
        final String was = text(before);
        final String is = text(after);
        return was + " -> " + (is.equals(was) ? "another " : "") + is;
    }

    /** {@code value} as a message tells it. A card or a player of a copy has the real one's name and id, so the game it
     *  is of is told too. */
    private String text(final Object value) {
        if (value instanceof GameEntity e) {
            return nameOf(e) + (e.getGame() == real ? "" : " of another game");
        }
        if (value instanceof PlayerOutcome o) {
            final String by = o.lossState == null ? o.altWinSourceName : o.loseConditionSpell;
            return (o.lossState == null ? "won" : o.lossState.name()) + (by == null ? "" : " (" + by + ")");
        }
        return value == null ? "none" : value.toString();
    }

    /** A player by its name, a card by its name and id: its own toString leaves the id out for a face-down card. That
     *  one has no name, nor has a token copy of it, which is face up: the paper card's is told, where there is one. */
    static String nameOf(final GameEntity e) {
        if (!(e instanceof Card c)) {
            return e.getName();
        }
        String name = c.getName();
        if (name.isEmpty()) {
            name = c.getPaperCard() == null ? "nameless card"
                    : (c.isFaceDown() ? "face-down " : "nameless ") + c.getPaperCard().getName();
        }
        return name + " (" + c.getId() + ")";
    }

    /** {@code zone}'s own list as it stands, phased-out permanents included. */
    private static Card[] cardsOf(final Zone zone) {
        final Card[] cards = new Card[zone == null ? 0 : zone.size()];
        for (int i = 0; i < cards.length; i++) {
            cards[i] = zone.get(i);
        }
        return cards;
    }

    private static List<String> zoneFields(final String what) {
        return Player.ALL_ZONES.stream().map(z -> z.name() + what).collect(Collectors.toList());
    }

    /** What {@code step} of the check that {@code check} makes answers. A RuntimeException of it becomes the Error: the
     *  picker answers one with the heuristics' choice, and the game would play on unchecked. Its message gives the
     *  innermost line of {@code check} in the trace, where there is one: the game's record keeps the message alone,
     *  which would not tell what was read. */
    static <T> T checked(final Class<?> check, final Supplier<T> step) {
        try {
            return step.get();
        } catch (final RuntimeException e) {
            final String at = Arrays.stream(e.getStackTrace())
                    .filter(f -> f.getClassName().equals(check.getName()))
                    .findFirst().map(f -> " at " + f).orElse("");
            throw new RolloutWroteRealGame("the real-game check failed: " + e + at, e);
        }
    }

    private void read(final GameEntity of, final String name, final Object value) {
        values.put(new Field(of, name), value);
    }
}
