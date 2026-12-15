package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertNull;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;

import org.testng.annotations.BeforeMethod;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import forge.game.Game;
import forge.game.GameObject;
import forge.game.ability.AbilityUtils;
import forge.game.ability.effects.CharmEffect;
import forge.game.ability.effects.CopyPermanentEffect;
import forge.game.card.Card;
import forge.game.card.CardCopyService;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.WrappedAbility;
import forge.game.zone.ZoneType;
import forge.util.SimScope;

/**
 * The check of what resolves in a rollout (FlatMcGame.checkResolution, MTG_DeckMaker's
 * docs/superpowers/specs/2026-12-13-rollout-guards-design.md, part 3). Right before GameSimulator resolves the top of a
 * copy's stack in an open rollout, all of it must be of a copy: a target, a source card or an activating player of the
 * real game ends the game as an Error that names the ability and what it found, and so does a check that fails.
 *
 * <p>Most tests put the seat's ping, a Prodigal Sorcerer's, on the stack of a rollout's copy, aimed at the copy's
 * opponent, and swap one part of it for the real game's. A ping at the real opponent leaves its life alone at first:
 * the damage waits on that player until its own game next deals damage (Player.processDamage, which the tests ask for
 * it). FlatMcRolloutCheckTest has the check around a rollout, which reads the real game before and after it.
 */
public class FlatMcRolloutTargetCheckTest extends FlatMcTestBase {
    /** GameSimulator's three ways to resolve a copy's stack, for {@link #resolve}. */
    private static final List<String> RESOLVERS = List.of("resolveStack", "resolveOwnTop", "resolveTop");

    private Card pinger, bears, shock;

    @BeforeMethod
    public void aPinger() {
        setUpGame();
        noDeadline();
        at(PhaseType.MAIN2, ai);
        pinger = put("Prodigal Sorcerer", ai, ZoneType.Battlefield);
        bears = put("Grizzly Bears", opp, ZoneType.Battlefield);
        shock = put("Shock", opp, ZoneType.Hand);
    }

    /** Each part of an ability that can be of the real game, as the check tells it, with what puts it into the ping on
     *  a copy's stack; each before each resolver. {@link #told} puts the names in for the braces. */
    @DataProvider(name = "parts")
    public Object[][] parts() {
        final Object[][] parts = {
                {"targets the player {opp}", (Consumer<SpellAbility>) ping -> aim(ping, opp)},
                {"targets the card {bears}", (Consumer<SpellAbility>) ping -> aim(ping, bears)},
                {"targets the ability of {shock}",
                        (Consumer<SpellAbility>) ping -> aim(ping, shock.getFirstSpellAbility())},
                {"has the source card {pinger}", (Consumer<SpellAbility>) ping -> ping.setHostCard(pinger)},
                {"has the activating player {ai}", (Consumer<SpellAbility>) ping -> ping.setActivatingPlayer(ai)},
                // one that is the real game's altogether is told by what it is, not by what it is aimed at
                {"has the source card {pinger}", (Consumer<SpellAbility>) ping -> {
                    ping.setHostCard(pinger);
                    ping.setActivatingPlayer(ai);
                    aim(ping, opp);
                }},
        };
        return RESOLVERS.stream().flatMap(by -> Stream.of(parts).map(part -> new Object[] {by, part[0], part[1]}))
                .toArray(Object[][]::new);
    }

    @Test(dataProvider = "parts")
    public void aPartOfTheRealGameEndsTheRollout(final String by, final String told,
                                                 final Consumer<SpellAbility> swap) {
        assertEnds(pinger, told(told), copy -> {
            swap.accept(ping(copy));
            resolve(by, copy);
        });
        assertEquals(opp.processDamage(), 0, "no damage waits on the real opponent");
    }

    /**
     * Each item that a resolver's loop resolves is checked, not its first alone: here the copy's own ping lies above
     * one at the real opponent, and has resolved when that one ends the rollout. So is each target of a list: here the
     * real Bears, behind the copy's opponent.
     */
    @Test
    public void everyItemAndEveryTargetIsChecked() {
        for (final String by : List.of("resolveStack", "resolveOwnTop")) {
            final AtomicReference<Player> them = new AtomicReference<>();
            assertEnds(pinger, told("targets the player {opp}"), copy -> {
                them.set(copy.getPlayer(opp.getId()));
                aim(ping(copy), opp);
                ping(copy);
                resolve(by, copy);
            });
            assertEquals(them.get().getLife(), 19, by + " resolved the copy's own ping");
        }
        assertEnds(pinger, told("targets the card {bears}"), copy -> {
            ping(copy).getTargets().add(bears);
            resolve("resolveStack", copy);
        });
    }

    /** What a sub-ability has is the ability's: the second target of Arc Trail, whose first is the copy's own, and a
     *  sub-ability's own activating player. */
    @Test
    public void aPartOfASubAbilityEndsTheRollout() {
        final Card trail = put("Arc Trail", ai, ZoneType.Hand);
        assertEnds(trail, told("targets the card {bears}"), copy -> {
            aim(arcTrail(copy, trail).getSubAbility(), bears);
            resolve("resolveStack", copy);
        });
        assertEnds(trail, told("has the activating player {ai}"), copy -> {
            arcTrail(copy, trail).getSubAbility().setActivatingPlayer(ai);
            resolve("resolveStack", copy);
        });
    }

    /** What is on the stack for a trigger is a wrapper, which passes on the targets of the ability in it. */
    @Test
    public void aTriggeredAbilitysTargetEndsTheRollout() {
        final Card kavu = put("Flametongue Kavu", ai, ZoneType.Battlefield);
        assertEnds(kavu, told("targets the card {bears}"), copy -> {
            final WrappedAbility burn = triggered(copy, kavu);
            burn.getTargets().add(bears);
            copy.getStack().add(burn);
            resolve("resolveStack", copy);
        });
    }

    /**
     * A modal ability's chosen modes are chained to it as sub-abilities, each with the source card it was defined on.
     * So a copied ability that still names the modes chosen in the real game chains the real permanent's: here "You
     * draw a card and you lose 1 life", which has no target to tell it by.
     */
    @Test
    public void aModeOfTheRealPermanentEndsTheRollout() {
        final Card glissa = put("Glissa Sunslayer", ai, ZoneType.Battlefield);
        final AbilitySub draw = glissa.getTriggers().getFirst().ensureAbility().getAdditionalAbilityList("Choices")
                .get(0);
        assertEnds(glissa, "has the source card " + named(glissa), copy -> {
            final WrappedAbility charm = triggered(copy, glissa);
            CharmEffect.chainAbilities(charm, new ArrayList<>(List.of(draw)));
            copy.getStack().add(charm);
            resolve("resolveStack", copy);
        });
    }

    /**
     * Only the real game counts. The copy's own opponent passes, and so does the outer copy's where a rollout has
     * copied its own copy, as it does to score a combat to come: both pings resolve. A card of no game passes too, for
     * its game cannot be told, and so does an empty stack. The real opponent ends the rollout from the inner copy as
     * from the outer.
     */
    @Test
    public void whatIsNotOfTheRealGamePasses() {
        final Card ofNoGame = createCard("Grizzly Bears", null);
        assertNull(thrownInARollout(copy -> {
            final Player them = copy.getPlayer(opp.getId());
            ping(copy);
            resolve("resolveStack", copy);
            assertEquals(them.getLife(), 19, "the copy's own ping");
            final Game inner = new GameCopier(copy).makeCopy();
            final SpellAbility ping = ping(inner);
            aim(ping, ofNoGame);
            FlatMcGame.checkResolution(inner);
            aim(ping, them);
            resolve("resolveStack", inner);
            assertEquals(them.processDamage(), 1, "the inner copy's ping at the outer copy's opponent");
            FlatMcGame.checkResolution(inner); // its stack is empty now
        }));
        assertEnds(pinger, told("targets the player {opp}"), copy -> {
            final Game inner = new GameCopier(copy).makeCopy();
            aim(ping(inner), opp);
            resolve("resolveStack", inner);
        });
    }

    /**
     * Nothing is checked where no rollout is open, as in the solvers that resolve copies of their own, nor with no
     * scope bound, as in the GUI: there the ping resolves on the real opponent. In a rollout the same ability ends the
     * game.
     */
    @Test
    public void withNoRolloutOpenNothingIsChecked() {
        final Consumer<Game> pingTheRealOpponent = copy -> {
            aim(ping(copy), opp);
            resolve("resolveStack", copy);
        };
        assertNull(Scoped.thrownBy(new SimScope(52L), () -> {
            pingTheRealOpponent.accept(new GameCopier(game).makeCopy());
            return null;
        }));
        assertEquals(opp.processDamage(), 1, "with no rollout open");
        FlatMcGame.bracket(ai, 0, () -> {
            pingTheRealOpponent.accept(new GameCopier(game).makeCopy());
            return 1L;
        });
        assertEquals(opp.processDamage(), 1, "with no scope bound");
        assertEnds(pinger, told("targets the player {opp}"), pingTheRealOpponent);
        assertEquals(opp.processDamage(), 0, "in a rollout");
    }

    /**
     * What resolves without the stack, as an effect's own inner abilities do, is not checked: what it wrote is left to
     * the check around the rollout, which tells damage at the real opponent though its life is still what it was.
     */
    @Test
    public void damageDealtWithoutTheStackIsToldAfterTheRollout() {
        final Throwable thrown = thrownInARollout(copy -> {
            final SpellAbility ping = abilityOf(copy.findById(pinger.getId()));
            ping.setActivatingPlayer(copy.getPlayer(ai.getId()));
            ping.getTargets().add(opp);
            AbilityUtils.resolve(ping);
        });
        assertTrue(thrown instanceof RolloutWroteRealGame, String.valueOf(thrown));
        assertEquals(thrown.getMessage(),
                "a rollout wrote the real game: " + opp + "'s times damaged this turn 0 -> 1");
        assertEquals(opp.processDamage(), 1, "the damage waits on the real opponent");
    }

    /** The check only reads, whether it passes the ability or ends the rollout: no id or timestamp of either game is
     *  taken, and no random number is drawn. */
    @Test
    public void theCheckOnlyReads() {
        final SimScope scope = new SimScope(53L);
        Scoped.under(scope, () -> FlatMcGame.bracket(ai, 0, () -> {
            final Game copy = new GameCopier(game).makeCopy();
            final SpellAbility ping = ping(copy);
            final List<Long> before = idsAndTimestamps(scope, copy);
            FlatMcGame.checkResolution(copy);
            aim(ping, opp);
            expectThrows(RolloutWroteRealGame.class, () -> FlatMcGame.checkResolution(copy));
            assertEquals(idsAndTimestamps(scope, copy), before);
            assertEquals(scope.random().nextLong(), new Random(53L).nextLong(), "the scope's first draw");
            return 1L;
        }));
    }

    /** A check that throws ends the game as the Error too: the picker would answer its exception with the heuristics'
     *  choice, and the game would play on unchecked. Here the ability has no list of targets. */
    @Test
    public void aCheckThatThrowsEndsTheRollout() {
        final Throwable thrown = thrownInARollout(copy -> {
            ping(copy).setTargets(null);
            resolve("resolveStack", copy);
        });
        assertTrue(thrown instanceof RolloutWroteRealGame, String.valueOf(thrown));
        final Throwable cause = thrown.getCause();
        assertEquals(cause.getClass(), NullPointerException.class);
        final String at = Stream.of(cause.getStackTrace()).filter(f -> "FlatMcGame.java".equals(f.getFileName()))
                .findFirst().map(f -> " at " + f).orElse("");
        assertEquals(thrown.getMessage(), "the real-game check failed: " + cause + at);
    }

    /** A face-down card has no name: the ability's is told as the real-game check tells a permanent, by its paper
     *  card's name and its own id. */
    @Test
    public void aFaceDownCardIsToldByItsPaperCardAndItsId() {
        final Throwable thrown = thrownInARollout(copy -> {
            final SpellAbility ping = ping(copy);
            aim(ping, opp);
            ping.getHostCard().turnFaceDownNoUpdate();
            resolve("resolveStack", copy);
        });
        assertTrue(thrown instanceof RolloutWroteRealGame, String.valueOf(thrown));
        assertEquals(thrown.getMessage(), "a rollout aimed at the real game: face-down " + named(pinger) + ", " + ai
                + "'s, targets the player " + opp + " of the real game");
    }

    /**
     * The activation of a token copy of Tree of Perdition on a rollout's stack, aimed at the real opponent, as in
     * MTG_DeckMaker's game 4175585 (upstream issue 13349): there the copied ability had kept the target the heuristics
     * gave it in the real game, and the copy's opponent, which LifeExchangeVariantAi added, has the same id, so the
     * list kept the real one. The test puts the activation there, whatever the AI would do: the check names the card,
     * and the real opponent's life is not exchanged.
     */
    @Test
    public void theCheckNamesATokenCopyOfTreeOfPerdition() {
        final Card tree = tokenCopyOf(createCard("Tree of Perdition", ai));
        game.getAction().checkStateEffects(true);

        final Throwable thrown = thrownInARollout(copy -> {
            final SpellAbility exchange = abilityOf(copy.findById(tree.getId()));
            exchange.setActivatingPlayer(copy.getPlayer(ai.getId()));
            aim(exchange, opp);
            copy.getStack().add(exchange);
            resolve("resolveStack", copy);
        });

        assertTrue(thrown instanceof RolloutWroteRealGame, String.valueOf(thrown));
        assertEquals(thrown.getMessage(), "a rollout aimed at the real game: " + named(tree) + ", " + ai
                + "'s, targets the player " + opp + " of the real game");
        assertEquals(opp.getLife(), 20);
    }

    // --------------------------------------------------------------------------------------------------- helpers

    /** The seat's ping on {@code copy}'s stack, aimed at {@code copy}'s opponent. */
    private SpellAbility ping(final Game copy) {
        final SpellAbility ping = abilityOf(copy.findById(pinger.getId()));
        ping.setActivatingPlayer(copy.getPlayer(ai.getId()));
        ping.getTargets().add(copy.getPlayer(opp.getId()));
        copy.getStack().add(ping);
        return copy.getStack().peekAbility();
    }

    /** The seat's Arc Trail on {@code copy}'s stack, aimed at {@code copy}'s opponent and at {@code copy}'s Bears. */
    private SpellAbility arcTrail(final Game copy, final Card trail) {
        final SpellAbility cast = copy.findById(trail.getId()).getFirstSpellAbility();
        cast.setActivatingPlayer(copy.getPlayer(ai.getId()));
        cast.getTargets().add(copy.getPlayer(opp.getId()));
        cast.getSubAbility().getTargets().add(copy.findById(bears.getId()));
        copy.getStack().add(cast);
        return copy.getStack().peekAbility();
    }

    private static SpellAbility abilityOf(final Card c) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isActivatedAbility()) {
                return sa;
            }
        }
        throw new AssertionError(c + " has no activated ability");
    }

    /** The first trigger of {@code copy}'s {@code source}, the seat's, as TriggerHandler makes it for the stack. */
    private WrappedAbility triggered(final Game copy, final Card source) {
        final Card host = copy.findById(source.getId());
        final Trigger trigger = host.getTriggers().getFirst();
        return new WrappedAbility(trigger, trigger.ensureAbility().copy(host, copy.getPlayer(ai.getId()), false), null);
    }

    private static void aim(final SpellAbility sa, final GameObject at) {
        sa.resetTargets();
        sa.getTargets().add(at);
    }

    /** Resolves the top of {@code copy}'s stack by the one of {@link #RESOLVERS} named. */
    private void resolve(final String by, final Game copy) {
        final Player us = copy.getPlayer(ai.getId());
        final Player them = copy.getPlayer(opp.getId());
        switch (by) {
            case "resolveStack" -> GameSimulator.resolveStack(copy, them);
            case "resolveOwnTop" -> GameSimulator.resolveOwnTop(copy, us, them);
            case "resolveTop" -> new GameSimulator.TopResolver(copy, them).resolveTop();
            default -> throw new AssertionError(by);
        }
    }

    /** The last id of each kind, and both games' card ids and timestamps as they stand. */
    private List<Long> idsAndTimestamps(final SimScope scope, final Game copy) {
        final List<Long> out = new ArrayList<>();
        for (final SimScope.Counter c : SimScope.Counter.values()) {
            out.add((long) scope.peek(c));
        }
        for (final Game g : List.of(game, copy)) {
            out.add((long) g.getCardIdCounter());
            out.add(g.getTimestamp());
        }
        return out;
    }

    /** What {@code body} throws on a copy of the game in an open rollout of the seat's; null when it returns. */
    private Throwable thrownInARollout(final Consumer<Game> body) {
        return Scoped.thrownBy(new SimScope(51L), () -> FlatMcGame.bracket(ai, 0, () -> {
            body.accept(new GameCopier(game).makeCopy());
            return 1L;
        }));
    }

    /** {@code body}, on a copy of the game in an open rollout, ends the game as the Error that tells {@code told} of
     *  the ability of {@code source}, the seat's. */
    private void assertEnds(final Card source, final String told, final Consumer<Game> body) {
        final Throwable thrown = thrownInARollout(body);
        assertTrue(thrown instanceof RolloutWroteRealGame, String.valueOf(thrown));
        assertEquals(thrown.getMessage(), "a rollout aimed at the real game: " + named(source) + ", " + ai + "'s, "
                + told + " of the real game");
    }

    /** {@code text} with the players' names and the cards', each by name and id, for the words in braces. */
    private String told(final String text) {
        return text.replace("{ai}", ai.getName()).replace("{opp}", opp.getName()).replace("{pinger}", named(pinger))
                .replace("{bears}", named(bears)).replace("{shock}", named(shock));
    }

    private static String named(final Card c) {
        return c.getName() + " (" + c.getId() + ")";
    }

    /** A token copy of {@code original}, as Cackling Counterpart makes one, that can pay {T}. */
    private Card tokenCopyOf(final Card original) {
        final SpellAbility counterpart = createCard("Cackling Counterpart", ai).getFirstSpellAbility();
        final Card prototype = CopyPermanentEffect.getProtoType(counterpart, original, ai);
        final Card token = game.getAction().moveToPlay(new CardCopyService(prototype).copyCard(true), null, null);
        token.setSickness(false);
        return token;
    }
}
