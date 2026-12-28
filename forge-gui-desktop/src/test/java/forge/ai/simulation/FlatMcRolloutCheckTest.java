package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotEquals;
import static org.testng.Assert.assertSame;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.stream.Stream;

import org.apache.commons.lang3.tuple.Pair;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import forge.ai.simulation.FlatMcGame.Progress;
import forge.ai.simulation.FlatMcGame.Tally;
import forge.ai.simulation.FlatMonteCarloPicker.Config;
import forge.ai.simulation.FlatMonteCarloPicker.Result;
import forge.card.MagicColor;
import forge.game.GameStage;
import forge.game.card.Card;
import forge.game.card.CardCopyService;
import forge.game.card.CounterEnumType;
import forge.game.mana.Mana;
import forge.game.phase.PhaseType;
import forge.game.player.GameLossReason;
import forge.game.player.Player;
import forge.game.player.PlayerCollection;
import forge.game.player.PlayerOutcome;
import forge.game.spellability.SpellAbility;
import forge.game.zone.PlayerZone;
import forge.game.zone.ZoneType;
import forge.util.GameAbandoned;
import forge.util.SimScope;

/**
 * What runs around every rollout (MTG_DeckMaker's tools/combo-ai/flat-mc/SPEC.md, sections 4.5 to 4.7): the
 * real-game check, the search hash and the wall-clock figures. Under a bound scope {@link FlatMcGame#bracket}
 * snapshots the real game before each rollout and checks it on every return, a catch arm's null included, so a rollout
 * that writes the real game ends the game as an Error that lists what it changed, and so does a check that fails. The
 * picker folds each rollout, with a last draw from the rollout's own private stream, into its seat's hash, which the
 * game's search lines carry into its digest. The machine's clock times each rollout for the wall-clock diagnostic and
 * the published progress alone. The decisions compare {@link #twoBears()}'s two lines at {@link #twoLineConfig()}, as
 * FlatMcClockTest does, so "the 450 ms decision" makes eight rollouts.
 */
public class FlatMcRolloutCheckTest extends FlatMcTestBase {
    /** What every message of the check starts with. */
    private static final String WROTE = "a rollout wrote the real game: ";
    /** SHA-256 of no bytes: a seat's hash before any fold. */
    private static final String SHA256_OF_NOTHING = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    private List<SpellAbility> two;
    private Config cfg;
    /** {@link #board}'s cards. */
    private Card forest, island, mountain, shock, bolt, opt, ponder, bear, giant, theirs;

    @BeforeMethod
    public void twoLines() {
        setUpGame();
        two = twoBears();
        assertEquals(two.size(), 2, String.valueOf(two));
        cfg = twoLineConfig();
    }

    /**
     * Each field the check reads, written after a fresh snapshot, is the field its Error names first: here the counts
     * and the numbers, but for the stack's size ({@link #theMessageKeepsTheFieldsOrder}), the other zones' sizes
     * ({@link #everyZoneIsRead}) and the registered players' ({@link #aPermanentOrAPlayerMoreOrFewerIsOneChange}). A
     * card or a mana that a write needs is made before the snapshot, so that the write alone is checked.
     */
    @Test
    public void theCheckNamesTheFieldARolloutWrote() {
        final long t = game.getTimestamp();
        assertEquals(wrote(game::getNextTimestamp), WROTE + "timestamp " + t + " -> " + (t + 1));
        assertNames(wrote(game::nextCardId), "next card id");
        final Card bear = createCard("Grizzly Bears", ai);
        assertNames(wrote(() -> ai.getZone(ZoneType.Hand).add(bear)), ai + "'s Hand zone");
        final Mana green = new Mana(MagicColor.GREEN, ai.getCardsIn(ZoneType.Battlefield).getFirst(), null, ai);
        assertNames(wrote(() -> ai.getManaPool().addMana(green)), ai + "'s floating mana");
        final Card shock = createCard("Shock", ai);
        assertNames(wrote(() -> game.getStackZone().add(shock)), "stack zone");
        at(PhaseType.MAIN1, ai);
        assertEquals(wrote(() -> game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai)),
                WROTE + "phase MAIN1 -> MAIN2");
        assertNames(wrote(() -> setTurn(6)), "turn");
    }

    /**
     * The message lists the changes in the fields' order, whatever the order they were written in: the registered
     * players in theirs, the opponent first here. It lists five at most and counts the rest.
     */
    @Test
    public void theMessageListsUpToFiveChangesAndCountsTheRest() {
        final Card theirs = createCard("Grizzly Bears", opp);
        final Card ours = createCard("Grizzly Bears", ai);
        final Mana green = new Mana(MagicColor.GREEN, ai.getCardsIn(ZoneType.Battlefield).getFirst(), null, ai);
        final long t = game.getTimestamp();
        final int id = game.getCardIdCounter();
        assertEquals(wrote(() -> {
            setTurn(6);
            game.getNextTimestamp();
        }), WROTE + "timestamp " + t + " -> " + (t + 1) + "; turn 1 -> 6");
        assertEquals(wrote(() -> {
            setTurn(7);
            ai.getZone(ZoneType.Hand).add(ours);
            opp.getZone(ZoneType.Hand).add(theirs);
            game.nextCardId();
            game.getNextTimestamp();
        }), WROTE + "timestamp " + (t + 1) + " -> " + (t + 2) + "; next card id " + id + " -> " + (id + 1) + "; "
                + opp + "'s Hand zone 0 -> 1; " + ai + "'s Hand zone 2 -> 3; turn 6 -> 7", "five are all listed");
        assertEquals(wrote(() -> {
            game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
            ai.getManaPool().addMana(green);
            ai.getZone(ZoneType.Hand).remove(ours);
            opp.getZone(ZoneType.Hand).remove(theirs);
            game.nextCardId();
            game.getNextTimestamp();
        }), WROTE + "timestamp " + (t + 2) + " -> " + (t + 3) + "; next card id " + (id + 1) + " -> " + (id + 2) + "; "
                + opp + "'s Hand zone 1 -> 0; " + ai + "'s Hand zone 3 -> 2; " + ai + "'s floating mana 0 -> 1; and 2 more",
                "the phase and the turn are counted");
    }

    /**
     * The check compares a field with the same field, not a place in a list with the same place: a permanent or a
     * player more or fewer is one change, and the fields after it are compared as ever.
     */
    @Test
    public void aPermanentOrAPlayerMoreOrFewerIsOneChange() {
        final PlayerZone battlefield = ai.getZone(ZoneType.Battlefield);
        final Card first = battlefield.get(0);
        final Card last = battlefield.get(3);
        assertEquals(wrote(() -> {
            battlefield.remove(first);
            setTurn(6);
            last.setTapped(true);
        }), WROTE + ai + "'s Battlefield zone 4 -> 3; turn 1 -> 6; Forest (" + last.getId() + ") tapped false -> true");
        assertEquals(wrote(() -> {
            battlefield.add(first, 0);
            setTurn(7);
            last.setTapped(false);
        }), WROTE + ai + "'s Battlefield zone 3 -> 4; turn 6 -> 7; Forest (" + last.getId() + ") tapped true -> false");
        final Player third = new Player("p3", game, 2);
        assertEquals(wrote(() -> {
            game.getRegisteredPlayers().add(0, third);
            setTurn(8);
        }), WROTE + "registered players 2 -> 3; turn 7 -> 8");
        assertEquals(wrote(() -> {
            game.getRegisteredPlayers().remove(third);
            setTurn(9);
        }), WROTE + "registered players 3 -> 2; turn 8 -> 9");
    }

    /**
     * A check that throws ends the game as the Error too, on its reading after the rollout as on the one before it, and
     * then no rollout runs. Here the reading meets a player that is not there.
     */
    @Test
    public void aCheckThatThrowsEndsTheGame() {
        final PlayerCollection players = game.getRegisteredPlayers();
        final int seat = players.indexOf(opp);
        assertFailed(NullPointerException.class, () -> FlatMcGame.bracket(ai, 0, () -> {
            players.set(seat, null);
            return 1L;
        }));
        assertFailed(NullPointerException.class, () -> FlatMcGame.bracket(ai, 0, () -> {
            throw new AssertionError("a rollout ran with no reading before it");
        }));
    }

    /** So does a comparison that throws: both readings hold here, and the change cannot be named. */
    @Test
    public void aComparisonThatThrowsEndsTheGame() {
        final Card land = ai.getZone(ZoneType.Battlefield).get(0);
        assertFailed(NullPointerException.class, () -> FlatMcGame.bracket(ai, 0, () -> {
            land.setTapped(true);
            land.getCurrentState().setName(null);
            return 1L;
        }));
    }

    /**
     * Whatever it throws, and from however far below: here the game, asked for its spells cast, meets one that is none.
     * The stored text has no trace, so the message gives the check's own line, which tells what was being read.
     */
    @Test
    public void aFailedCheckTellsItsOwnLine() {
        @SuppressWarnings("unchecked")
        final List<Object> spellsCast = (List<Object>) (List<?>) game.getStack().getSpellsCastThisTurn();
        assertFailed(ClassCastException.class, () -> FlatMcGame.bracket(ai, 0, () -> {
            spellsCast.add("not a spell");
            return 1L;
        }));
    }

    /** The picker answers a RuntimeException with the heuristics' choice, and the game would play on unchecked: a check
     *  that throws one gets out of the decision as the Error. */
    @Test
    public void aDecisionWhoseCheckThrowsEndsTheGame() {
        final PlayerCollection players = game.getRegisteredPlayers();
        players.set(players.indexOf(opp), null);
        assertFailed(NullPointerException.class, () -> {
            final Result r = FlatMonteCarloPicker.choose(ai, two, cfg, null);
            throw new AssertionError("the decision came back: " + r);
        });
    }

    /**
     * The check's other fields, beside the counts and the numbers of {@link #theCheckNamesTheFieldARolloutWrote}, each
     * with a write to it alone and the one change the message tells: of the game, of a player, of a zone's order (its
     * first card that differs, counted from 1) and of a permanent, the opponent's too. {@link #told} puts the names in
     * for the braces.
     */
    @DataProvider(name = "writes")
    public Object[][] writes() {
        return new Object[][] {
                write("game over false -> true", () -> game.setAge(GameStage.GameOver)),
                write("active player {ai} -> {opp}", () -> game.getPhaseHandler().setPlayerTurn(opp)),
                write("monarch none -> {ai}", () -> game.setMonarch(ai)),
                write("initiative none -> {opp}", () -> game.setHasInitiative(opp)),
                write("day or night neither -> day", () -> game.setDayTime(false)),
                write("day or night neither -> night", () -> game.setDayTime(true)),

                write("{opp}'s life 20 -> 13", () -> opp.setStartingLife(13)),
                write("{ai}'s times damaged this turn 0 -> 1", () -> ai.receiveDamage(Pair.of(3, false))),
                write("{opp}'s counters [] -> [POISON x 2]", () -> opp.setCounters(CounterEnumType.POISON, 2)),
                write("{ai}'s counters [POISON] -> [POISON, ENERGY x 3]",
                        () -> ai.setCounters(CounterEnumType.ENERGY, 3)),
                write("{opp}'s outcome none -> LifeReachedZero", () -> opp.getStats().setOutcome(
                        PlayerOutcome.loss(GameLossReason.LifeReachedZero, null))),
                write("{opp}'s outcome none -> SpellEffect (Door to Nothingness)", () -> opp.getStats().setOutcome(
                        PlayerOutcome.loss(GameLossReason.SpellEffect, "Door to Nothingness"))),
                write("{opp}'s outcome none -> IntentionalDraw", () -> opp.intentionalDraw()),
                write("{ai}'s outcome none -> won", () -> ai.onGameOver()),
                write("{ai}'s outcome none -> won (Thassa's Oracle)", () -> ai.altWinBySpellEffect("Thassa's Oracle")),
                write("{ai}'s lands played this turn 0 -> 1", () -> ai.addLandPlayedThisTurn()),
                write("{ai}'s spells cast this turn 0 -> 1", () -> game.getStack().getSpellsCastThisTurn().add(two.get(0))),

                write("{ai}'s Library zone, card 1: {forest} -> {mountain}",
                        () -> reorder(ai.getZone(ZoneType.Library), mountain, 0)),
                write("{ai}'s Library zone, card 2: {island} -> {mountain}",
                        () -> reorder(ai.getZone(ZoneType.Library), mountain, 1)),
                write("{opp}'s Graveyard zone, card 1: {shock} -> {bolt}",
                        () -> reorder(opp.getZone(ZoneType.Graveyard), bolt, 0)),
                write("{ai}'s Battlefield zone, card 5: {bear} -> {giant}",
                        () -> reorder(ai.getZone(ZoneType.Battlefield), giant, 4)),
                write("stack zone, card 1: {opt} -> {ponder}", () -> reorder(game.getStackZone(), ponder, 0)),

                write("{bear} tapped false -> true", () -> bear.setTapped(true)),
                write("{bear} damage 0 -> 1", () -> bear.setDamage(1)),
                write("{bear} counters [P1P1] -> [P1P1 x 3]", () -> bear.setCounters(CounterEnumType.P1P1, 3)),
                write("{bear} controller {ai} -> {opp}", () -> bear.setController(opp, 0)),
                write("{bear} attached to none -> {giant}", () -> bear.setEntityAttachedTo(giant)),
                write("{bear} attached to none -> {opp}", () -> bear.setEntityAttachedTo(opp)),
                write("face-down {bear} face down false -> true", () -> bear.turnFaceDownNoUpdate()),
                write("{bear} phased out false -> true", () -> bear.setPhasedOut(ai)),
                write("{bear} saddled this turn by 1 -> 2", () -> bear.addSaddledByThisTurn(collection(bolt))),
                write("{bear} crewed this turn by 1 -> 2", () -> bear.addCrewedByThisTurn(collection(bolt))),
                write("{theirs} tapped false -> true", () -> theirs.setTapped(true)),
        };
    }

    @Test(dataProvider = "writes")
    public void aWriteToAnyFieldIsTold(final String told, final Runnable write) {
        board();
        assertEquals(wrote(write), WROTE + told(told));
    }

    /** The counts and the numbers come first, then the game's other fields, the players', the zones' orders and the
     *  permanents', whatever the order they were written in. */
    @Test
    public void theMessageKeepsTheFieldsOrder() {
        board();
        final long t = game.getTimestamp();
        assertEquals(wrote(() -> {
            bear.setTapped(true);
            reorder(ai.getZone(ZoneType.Library), mountain, 0);
            opp.setStartingLife(13);
            game.setMonarch(ai);
            game.getNextTimestamp();
        }), WROTE + told("timestamp " + t + " -> " + (t + 1) + "; monarch none -> {ai}; {opp}'s life 20 -> 13; "
                + "{ai}'s Library zone, card 1: {forest} -> {mountain}; {bear} tapped false -> true"));
        at(PhaseType.MAIN1, ai);
        final SpellAbility ping = abilityOf(put("Prodigal Sorcerer", ai, ZoneType.Battlefield));
        ping.getTargets().add(opp);
        final Card third = createCard("Shock", ai);
        assertEquals(wrote(() -> {
            game.setAge(GameStage.GameOver);
            game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
            setTurn(6);
            game.getStackZone().add(third);
            game.getStack().add(ping);
        }), WROTE + "stack 0 -> 1; stack zone 2 -> 3; phase MAIN1 -> MAIN2; turn 1 -> 6; game over false -> true",
                "an ability on the stack is told by the stack's size alone");
    }

    /**
     * A card or a player of a copy passes for the real one everywhere else, equal by the id a copy keeps: here it is
     * told, though both sides have the same name and id.
     */
    @Test
    public void anObjectOfACopyIsTold() {
        board();
        game.setMonarch(ai);
        bear.setEntityAttachedTo(giant);
        final GameCopier copier = new GameCopier(game);
        copier.makeCopy();
        final Player copyAi = copier.find(ai);
        final Card copyGiant = copier.find(giant);
        assertTrue(copyAi.equals(ai) && copyGiant.equals(giant), "equal to the real ones");

        assertEquals(wrote(() -> game.setMonarch(copyAi)), WROTE + told("monarch {ai} -> {ai} of another game"));
        assertEquals(wrote(() -> replace(ai.getZone(ZoneType.Library), forest, copyGiant)),
                WROTE + told("{ai}'s Library zone, card 1: {forest} -> {giant} of another game"));
        assertEquals(wrote(() -> bear.setController(copyAi, 0)),
                WROTE + told("{bear} controller {ai} -> {ai} of another game"));
        assertEquals(wrote(() -> bear.setEntityAttachedTo(copyGiant)),
                WROTE + told("{bear} attached to {giant} -> {giant} of another game"));
        assertEquals(wrote(() -> replace(ai.getZone(ZoneType.Battlefield), giant, copyGiant)),
                WROTE + told("{ai}'s Battlefield zone, card 6: {giant} -> {giant} of another game"));
        final PlayerCollection players = game.getRegisteredPlayers();
        assertEquals(wrote(() -> players.set(players.indexOf(ai), copyAi)),
                WROTE + told("registered player 2: {ai} -> {ai} of another game"));
    }

    /** A card that left its zone and came back is another object with the name and the id it had, as Forge makes one at
     *  every change of zone: the zone tells it, and the message does not take it for a copy's. */
    @Test
    public void aCardThatLeftAndCameBackIsTold() {
        board();
        final Card back = new CardCopyService(forest).copyCard(false);
        assertTrue(back != forest && back.equals(forest) && back.getGame() == game, "the same game's card of that id");
        assertEquals(wrote(() -> replace(ai.getZone(ZoneType.Library), forest, back)),
                WROTE + told("{ai}'s Library zone, card 1: {forest} -> another {forest}"));
    }

    /** A zone gives one entry, whatever happened in it: its size when that changed, else its first card that differs. A
     *  permanent that came for another is in one reading only, so its zone tells it alone. */
    @Test
    public void aZoneGivesOneEntry() {
        board();
        final PlayerZone library = ai.getZone(ZoneType.Library);
        assertEquals(wrote(() -> library.setCards(List.of(mountain, island, forest))),
                WROTE + told("{ai}'s Library zone, card 1: {forest} -> {mountain}"), "two cards changed places");
        assertEquals(wrote(() -> library.setCards(List.of(forest, mountain))),
                WROTE + told("{ai}'s Library zone 3 -> 2"), "fewer cards, in another order");
        bolt.setTapped(true);
        bolt.setDamage(2);
        assertEquals(wrote(() -> replace(ai.getZone(ZoneType.Battlefield), bear, bolt)),
                WROTE + told("{ai}'s Battlefield zone, card 5: {bear} -> {bolt}"));
    }

    /** The order of every zone of each player is read, and told as that player's and that zone's, and so is its size,
     *  which alone tells a card more or fewer. */
    @Test
    public void everyZoneIsRead() {
        for (final Player p : List.of(ai, opp)) {
            for (final ZoneType z : Player.ALL_ZONES) {
                final PlayerZone zone = p.getZone(z);
                final Card first = put("Shock", p, z);
                final Card second = put("Opt", p, z);
                final int at = zone.size() - 2;
                assertEquals(wrote(() -> reorder(zone, second, at)), WROTE + p + "'s " + z.name() + " zone, card "
                        + (at + 1) + ": " + told(first) + " -> " + told(second));
                assertEquals(wrote(() -> zone.remove(first)), WROTE + p + "'s " + z.name() + " zone " + (at + 2) + " -> "
                        + (at + 1));
            }
        }
    }

    /** A game that is only read passes: here a board with cards in a hand and on the battlefield. */
    @Test
    public void anUntouchedGamePassesTheCheck() {
        final RealGameSnapshot s = RealGameSnapshot.of(game);
        assertTrue(gameStateToString(game).contains("Grizzly Bears"));
        s.requireSame(game);
    }

    /** A rollout that writes the real game and then fails into a catch arm, which returns no value, is caught: the
     *  check runs on every return from the rollout, a catch arm's null included. */
    @Test
    public void aRolloutThatFailsAfterWritingTheRealGameIsCaught() {
        final Throwable thrown = Scoped.thrownBy(new SimScope(12L), () -> FlatMcGame.bracket(ai, 0, () -> {
            game.getNextTimestamp();
            return null;
        }));
        assertTrue(thrown instanceof RolloutWroteRealGame, String.valueOf(thrown));
        assertNames(thrown.getMessage(), "timestamp");
    }

    /** A throwable escaping the rollout skips the check and the timing: what ends the game is that throwable, not the
     *  check's Error, and the rollout, which took 5 ms, is not timed. */
    @Test
    public void anEscapingThrowableSkipsTheCheck() {
        final IllegalStateException escaping = new IllegalStateException("escapes the rollout");
        final SimScope scope = new SimScope(13L);
        final Throwable thrown = Scoped.thrownBy(scope, () -> FlatMcGame.bracket(ai, 0, () -> {
            game.getNextTimestamp();
            sleep(5);
            throw escaping;
        }));
        assertSame(thrown, escaping);
        assertEquals(FlatMcGame.peek(scope).slowestRolloutNanos(), 0L, "nor timed");
    }

    /** The 450 ms decision's eight rollouts each pass the check: the decision returns, the real game's zones read as
     *  they did before it, and the game has had a rollout. */
    @Test
    public void aSearchedDecisionLeavesTheRealGameAsItFoundIt() {
        final String before = gameStateToString(game);
        final SimScope scope = new SimScope(15L);
        final Result r = Scoped.under(scope, () -> FlatMonteCarloPicker.choose(ai, two, cfg, null));
        assertEquals(r.rollouts, 8, String.valueOf(r));
        assertEquals(gameStateToString(game), before);
        assertTrue(FlatMcGame.peek(scope).anyRollout());
    }

    /**
     * At one resolution per rollout every rollout ends in the cap's catch arm with no value. Each is still checked and
     * timed (the timing follows the check), and folded, so the game has one search line, its seat's.
     */
    @Test
    public void aCappedRolloutIsCheckedTimedAndFolded() {
        cfg.resolutionsPerRollout = 1;
        final int seat = game.getPlayers().indexOf(ai);
        final SimScope scope = new SimScope(16L);
        final Result r = Scoped.under(scope, () -> {
            FlatMcGame.current().registerSeat(seat, ai.getId());
            return FlatMonteCarloPicker.choose(ai, two, cfg, null);
        });
        assertEquals(r.reason, "heuristic-unsimulatable", String.valueOf(r));
        final FlatMcGame st = FlatMcGame.peek(scope);
        final Tally t = st.tally(ai.getId());
        assertTrue(t.rollouts >= 2, String.valueOf(t.toRecord()));
        assertEquals(t.resolutionCapStops, t.rollouts, "every rollout reached the cap");
        assertEquals(t.invalidLines, t.rollouts, "and every line is invalid");
        assertTrue(st.slowestRolloutNanos() > 0, "timed");
        assertTrue(st.anyRollout());
        final String hash = (String) t.toRecord().get("hash");
        assertNotEquals(hash, SHA256_OF_NOTHING, "folded");
        assertEquals(st.searchLines(), List.of("search\t" + seat + "\t" + t.rollouts + "\t" + t.playouts + "\t"
                + t.plays + "\t" + t.resolutions + "\t" + hash));
    }

    /**
     * A seat's hash folds what each rollout saw, the last draw of its own private stream included: two fresh games fed
     * the same five rollouts hash alike, and one whose third rollout's stream ended on another draw does not. A game
     * with no rollout has no search line, even for a registered seat, and its seat's hash is that of nothing.
     */
    @Test
    public void theHashSeesTheRolloutsOwnStream() {
        assertEquals(fiveFolds(102L), fiveFolds(102L), "the same five rollouts, the same hash");
        assertNotEquals(fiveFolds(7L), fiveFolds(102L), "one final draw apart, another hash");
        final int seat = game.getPlayers().indexOf(ai);
        final FlatMcGame none = Scoped.under(new SimScope(20L), () -> {
            final FlatMcGame st = FlatMcGame.current();
            st.registerSeat(seat, ai.getId());
            return st;
        });
        assertFalse(none.anyRollout());
        assertEquals(none.searchLines(), List.of());
        assertEquals(none.tally(ai.getId()).toRecord().get("hash"), SHA256_OF_NOTHING);
    }

    /** A scope's id counters and the game's card id counter are read without being stepped, and peek, which has no
     *  checkpoint, answers on a cancelled scope where nextId throws. */
    @Test
    public void countersAndCardIdsAreReadWithoutBeingStepped() {
        final SimScope s = new SimScope(9L);
        final int v = s.peek(SimScope.Counter.SPELL_ABILITY);
        assertEquals(s.peek(SimScope.Counter.SPELL_ABILITY), v, "a read steps nothing");
        s.nextId(SimScope.Counter.SPELL_ABILITY);
        assertEquals(s.peek(SimScope.Counter.SPELL_ABILITY), v + 1);
        assertEquals(s.peek(SimScope.Counter.COMBAT_VIEW), -2, "COMBAT_VIEW's next id, as a fresh scope starts it");
        s.cancel();
        assertEquals(s.peek(SimScope.Counter.SPELL_ABILITY), v + 1, "no checkpoint: a cancelled scope still answers");
        expectThrows(GameAbandoned.class, () -> s.nextId(SimScope.Counter.SPELL_ABILITY));
        final int id = game.getCardIdCounter();
        assertEquals(game.getCardIdCounter(), id);
        game.nextCardId();
        assertEquals(game.getCardIdCounter(), id + 1);
    }

    /**
     * The machine's clock times every rollout, and its two figures reach nothing else: the same decision on a fresh
     * scope of the same seed gives the same record, key for key and value for value, its hash included, while each
     * run's slowest rollout took some real time and none took 5 s.
     */
    @Test
    public void wallClockFiguresStayOutOfTheTally() {
        final SimScope first = new SimScope(17L);
        final SimScope second = new SimScope(17L);
        final Map<String, Object> a = searched(first);
        final Map<String, Object> b = searched(second);
        assertEquals(new ArrayList<>(a.keySet()), FlatMcGame.TALLY_KEYS);
        assertNotEquals(a.get("hash"), SHA256_OF_NOTHING, "the decision's rollouts are folded");
        assertEquals(b, a, "the same decision, the same record");
        for (final SimScope s : List.of(first, second)) {
            assertTrue(FlatMcGame.peek(s).slowestRolloutNanos() > 0);
            assertEquals(FlatMcGame.peek(s).rolloutsOver5s(), 0);
        }
    }

    /**
     * How far the search has come is published in one value, for the thread that waits for the game: a rollout from the
     * moment it opens, its time once it has ended, also when a throwable ends it, and a decision when it is noted,
     * whichever seat's they are.
     */
    @Test
    public void theSearchPublishesHowFarItHasCome() {
        final SimScope scope = new SimScope(18L);
        final List<Progress> seen = new ArrayList<>();
        final Result kept = Result.keepHeuristic(null, "zero-rollout");
        final long before = System.nanoTime();
        final Throwable thrown = Scoped.thrownBy(scope, () -> {
            final FlatMcGame st = FlatMcGame.current();
            seen.add(st.progress());
            FlatMcGame.bracket(ai, 0, () -> {
                seen.add(st.progress());
                sleep(5);
                return 1L;
            });
            seen.add(st.progress());
            st.noteDecision(ai.getId(), kept);
            st.noteDecision(opp.getId(), kept);
            seen.add(st.progress());
            return FlatMcGame.bracket(opp, 0, () -> {
                throw new IllegalStateException("escapes the rollout");
            });
        });
        assertTrue(thrown instanceof IllegalStateException, String.valueOf(thrown));
        assertEquals(seen.get(0), new Progress(0, 0, 0, null));
        final Long openSince = seen.get(1).openSince();
        assertEquals(seen.get(1), new Progress(0, 1, 0, openSince), "open, its time not yet counted");
        assertTrue(openSince != null && openSince - before >= 0 && System.nanoTime() - openSince > 0, seen.toString());
        final long nanos = seen.get(2).rolloutNanos();
        assertEquals(seen.get(2), new Progress(0, 1, nanos, null));
        assertTrue(nanos >= 5_000_000L, "its 5 ms are counted: " + nanos);
        assertEquals(seen.get(3), new Progress(2, 1, nanos, null));
        final Progress last = FlatMcGame.peek(scope).progress();
        assertEquals(last, new Progress(2, 2, last.rolloutNanos(), null), "the one a throwable ended is not open");
        assertTrue(last.rolloutNanos() > nanos, last.toString());
    }

    /**
     * What the writes above need, made before the snapshot: three cards in the seat's library, two in the opponent's
     * graveyard and two in the stack zone; a Grizzly Bears and a Hill Giant behind the seat's four Forests, the Bears
     * with a +1/+1 counter and saddled and crewed by the Giant this turn; a Grizzly Bears of the opponent's; a poison
     * counter on the seat.
     */
    private void board() {
        forest = put("Forest", ai, ZoneType.Library);
        island = put("Island", ai, ZoneType.Library);
        mountain = put("Mountain", ai, ZoneType.Library);
        shock = put("Shock", opp, ZoneType.Graveyard);
        bolt = put("Lightning Bolt", opp, ZoneType.Graveyard);
        opt = createCard("Opt", ai);
        ponder = createCard("Ponder", ai);
        game.getStackZone().add(opt);
        game.getStackZone().add(ponder);
        bear = put("Grizzly Bears", ai, ZoneType.Battlefield);
        giant = put("Hill Giant", ai, ZoneType.Battlefield);
        bear.setCounters(CounterEnumType.P1P1, 1);
        bear.addSaddledByThisTurn(collection(giant));
        bear.addCrewedByThisTurn(collection(giant));
        theirs = put("Grizzly Bears", opp, ZoneType.Battlefield);
        ai.setCounters(CounterEnumType.POISON, 1);
        two.get(0).setActivatingPlayer(ai);
    }

    /** {@code text} with the players' names and {@link #board}'s cards, each by name and id, for the words in braces. */
    private String told(final String text) {
        return text.replace("{ai}", ai.getName()).replace("{opp}", opp.getName())
                .replace("{forest}", told(forest)).replace("{island}", told(island)).replace("{mountain}", told(mountain))
                .replace("{shock}", told(shock)).replace("{bolt}", told(bolt)).replace("{opt}", told(opt))
                .replace("{ponder}", told(ponder)).replace("{bear}", told(bear)).replace("{giant}", told(giant))
                .replace("{theirs}", told(theirs));
    }

    private static String told(final Card c) {
        return c.getPaperCard().getName() + " (" + c.getId() + ")";
    }

    /** {@code c}'s activated ability, the seat's. */
    private SpellAbility abilityOf(final Card c) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isActivatedAbility()) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        throw new AssertionError(c + " has no activated ability");
    }

    private static Object[] write(final String told, final Runnable write) {
        return new Object[] {told, write};
    }

    /** {@code zone} with {@code to} in {@code from}'s place. */
    private static void replace(final PlayerZone zone, final Card from, final Card to) {
        final List<Card> cards = new ArrayList<>();
        for (final Card c : zone) {
            cards.add(c == from ? to : c);
        }
        zone.setCards(cards);
    }

    /** The check's message after {@code write} on a fresh snapshot of the game. */
    private String wrote(final Runnable write) {
        final RealGameSnapshot s = RealGameSnapshot.of(game);
        write.run();
        return expectThrows(RolloutWroteRealGame.class, () -> s.requireSame(game)).getMessage();
    }

    /**
     * The check in {@code body} fails with a {@code what}, and that ends the game as the Error: it says what the check
     * threw and at which line of its own, the innermost in the trace, and keeps it. Compiled code may throw without a
     * trace where it has thrown before, and then there is no line to say.
     */
    private static void assertFailed(final Class<? extends RuntimeException> what, final Callable<?> body) {
        final Throwable thrown = Scoped.thrownBy(new SimScope(14L), body);
        assertTrue(thrown instanceof RolloutWroteRealGame, String.valueOf(thrown));
        final Throwable cause = thrown.getCause();
        assertEquals(cause.getClass(), what);
        final String at = Stream.of(cause.getStackTrace()).filter(f -> "RealGameSnapshot.java".equals(f.getFileName()))
                .findFirst().map(f -> " at " + f).orElse("");
        assertEquals(thrown.getMessage(), "the real-game check failed: " + cause + at);
    }

    /** {@code message} names {@code field} as the first difference. */
    private static void assertNames(final String message, final String field) {
        assertTrue(message.startsWith(WROTE + field + " "), message);
    }

    /**
     * The seat's hash after five rollouts on a fresh scope, each bracketed and then folded as the picker folds them:
     * the third rollout's private stream ends on {@code thirdDraw}, the others' on draws of their own, and the fourth
     * has no value.
     */
    private String fiveFolds(final long thirdDraw) {
        return Scoped.under(new SimScope(19L), () -> {
            final FlatMcGame st = FlatMcGame.current();
            for (int i = 0; i < 5; i++) {
                final long draw = i == 2 ? thirdDraw : 100L + i;
                final Long value = i == 3 ? null : Long.valueOf(10L * i);
                FlatMcGame.bracket(ai, 0, () -> {
                    st.noteFinalDraw(draw);
                    return value;
                });
                st.fold(ai.getId(), i % 2, i / 2, value);
            }
            return (String) st.tally(ai.getId()).toRecord().get("hash");
        });
    }

    /** The seat's record after the 450 ms decision under {@code scope}, noted as the controller notes a decision. */
    private Map<String, Object> searched(final SimScope scope) {
        return Scoped.under(scope, () -> {
            final FlatMcGame st = FlatMcGame.current();
            st.noteDecision(ai.getId(), FlatMonteCarloPicker.choose(ai, two, cfg, null));
            return st.tally(ai.getId()).toRecord();
        });
    }

    private static void sleep(final long ms) {
        try {
            Thread.sleep(ms);
        } catch (final InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("interrupted", e);
        }
    }
}
