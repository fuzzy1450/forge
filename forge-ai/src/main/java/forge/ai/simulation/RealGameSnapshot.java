package forge.ai.simulation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import forge.game.Game;
import forge.game.player.Player;
import forge.game.player.PlayerCollection;
import forge.game.zone.PlayerZone;

/**
 * What a rollout must leave as it found it in the real game it copies (MTG_DeckMaker's tools/combo-ai/flat-mc/SPEC.md,
 * section 4.6, and docs/superpowers/specs/2026-12-13-rollout-guards-design.md): the timestamp, the next card id, each
 * registered player's zone sizes over {@link Player#ALL_ZONES} and floating mana, the stack's size, the stack zone's
 * size, the phase and the turn. {@link FlatMcGame#bracket} takes one before every rollout and checks the real game
 * against it on every return, so a rollout that wrote one of these ends the game as an Error saying what it changed,
 * instead of the game playing on from a state the search changed.
 *
 * <p>It reads getters only: a few hundred calls, against the copy of the whole game that every rollout makes. Text is
 * put together for an Error alone.
 */
public final class RealGameSnapshot {
    /** The most changes a message lists: it counts the rest. */
    private static final int LISTED = 5;

    /** The fields that hold the zones' sizes, in {@link Player#ALL_ZONES}' order: named once, not at every reading. */
    private static final List<String> ZONES = Player.ALL_ZONES.stream().map(z -> z.name() + " zone")
            .collect(Collectors.toList());

    /**
     * A field of a registered player, or of the game itself when {@code of} is null. The player is told by the object:
     * its own equals goes by id, which a copy of the game keeps. The record's hash, by id and name, agrees with that.
     */
    private record Field(Player of, String name) {
        @Override
        public boolean equals(final Object o) {
            return o instanceof Field f && f.of == of && f.name.equals(name);
        }

        @Override
        public String toString() {
            return of == null ? name : of + "'s " + name;
        }
    }

    /** Each field's value, in the order a message lists the changes. */
    private final Map<Field, Object> values = new LinkedHashMap<>();

    private RealGameSnapshot(final Game real) {
        read(null, "timestamp", real.getTimestamp());
        read(null, "next card id", real.getCardIdCounter());
        final PlayerCollection players = real.getRegisteredPlayers();
        read(null, "registered players", players.size());
        for (int i = 0; i < players.size(); i++) {
            final Player p = players.get(i);
            for (int z = 0; z < ZONES.size(); z++) {
                final PlayerZone zone = p.getZone(Player.ALL_ZONES.get(z));
                read(p, ZONES.get(z), zone == null ? 0 : zone.size());
            }
            read(p, "floating mana", p.getManaPool().totalMana());
        }
        read(null, "stack", real.getStack().size());
        read(null, "stack zone", real.getStackZone().size());
        read(null, "phase", real.getPhaseHandler().getPhase());
        read(null, "turn", real.getPhaseHandler().getTurn());
    }

    /** {@code real}'s fields as they stand. A reading that fails throws {@link RolloutWroteRealGame}. */
    public static RealGameSnapshot of(final Game real) {
        return checked(() -> new RealGameSnapshot(real));
    }

    /**
     * Reads {@code real}'s fields again and throws {@link RolloutWroteRealGame} when one has changed, or when the check
     * fails: {@code a rollout wrote the real game: <field> <before> -> <after>}, up to {@value #LISTED} changes in the
     * fields' order joined by "; ", then how many more there are.
     */
    public void requireSame(final Game real) {
        final List<String> changes = checked(() -> changesTo(new RealGameSnapshot(real)));
        if (changes.isEmpty()) {
            return;
        }
        final int listed = Math.min(changes.size(), LISTED);
        throw new RolloutWroteRealGame("a rollout wrote the real game: " + String.join("; ", changes.subList(0, listed))
                + (changes.size() == listed ? "" : "; and " + (changes.size() - listed) + " more"));
    }

    /** Every field of this reading with another value in {@code now}. A player that only one of the two readings holds
     *  is told by the number of registered players: its fields have nothing to be compared with. */
    private List<String> changesTo(final RealGameSnapshot now) {
        final List<String> changes = new ArrayList<>();
        values.forEach((field, before) -> {
            final Object after = now.values.get(field);
            if (now.values.containsKey(field) && !Objects.equals(before, after)) {
                changes.add(field + " " + before + " -> " + after);
            }
        });
        return changes;
    }

    /** What {@code step} answers. A RuntimeException of it becomes the Error: the picker answers one with the
     *  heuristics' choice, and the game would play on unchecked. */
    private static <T> T checked(final Supplier<T> step) {
        try {
            return step.get();
        } catch (final RuntimeException e) {
            throw new RolloutWroteRealGame("the real-game check failed: " + e, e);
        }
    }

    private void read(final Player of, final String name, final Object value) {
        values.put(new Field(of, name), value);
    }
}
