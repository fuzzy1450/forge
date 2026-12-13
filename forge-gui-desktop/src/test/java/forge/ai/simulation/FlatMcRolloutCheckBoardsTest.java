package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertNotEquals;
import static org.testng.Assert.assertSame;
import static org.testng.Assert.assertTrue;
import static org.testng.Assert.expectThrows;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;

import org.testng.annotations.BeforeMethod;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;

import forge.ai.ComputerUtil;
import forge.ai.simulation.FlatMcGame.Tally;
import forge.ai.simulation.FlatMonteCarloPicker.Result;
import forge.card.CardStateName;
import forge.game.ability.AbilityUtils;
import forge.game.ability.effects.CopyPermanentEffect;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCopyService;
import forge.game.card.CardFactory;
import forge.game.card.CounterEnumType;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.Zone;
import forge.game.zone.ZoneType;
import forge.util.SimScope;

/**
 * The real-game check (RealGameSnapshot, MTG_DeckMaker's docs/superpowers/specs/2026-12-13-rollout-guards-design.md)
 * on boards that hold what is odd: an object the copier builds in a way of its own, or one whose state a getter may
 * answer differently from one call to the next. A check that took either for a write would end a healthy game as an
 * Error, so every board is read twice in a row and searched, and a write to the odd object is told, so that a pass is
 * not a check that does not see it. FlatMcRolloutCheckTest has the fields themselves, on plain cards.
 */
public class FlatMcRolloutCheckBoardsTest extends FlatMcTestBase {
    /** How the check's message tells a write to the odd object of a board, and the write itself. */
    private record Write(String told, Runnable run) {
    }

    private List<SpellAbility> lines;

    /** The seat's turn with the AI deadline off: two creatures in hand to choose between, the lands for both, and a
     *  library on each side. */
    @BeforeMethod
    public void twoCreaturesInHand() {
        setUpGame();
        noDeadline();
        at(PhaseType.MAIN1, ai);
        put("Forest", 4, ai, ZoneType.Battlefield);
        fillLibrary(ai, 10);
        fillLibrary(opp, 10);
        lines = List.of(cast("Grizzly Bears"), cast("Runeclaw Bear"));
    }

    /** Each board's name and what puts it on the table, with the odd object made as the game makes it. */
    @DataProvider(name = "boards")
    public Object[][] boards() {
        return new Object[][] {
                {"a saddled Mount", (Supplier<Write>) this::saddledMount},
                {"a crewed Vehicle", (Supplier<Write>) this::crewedVehicle},
                {"a token copy with an ability", (Supplier<Write>) this::tokenCopy},
                {"a Clone with an ability", (Supplier<Write>) this::copyingClone},
                {"an Aura", (Supplier<Write>) this::aura},
                {"an Equipment", (Supplier<Write>) this::equipment},
                {"a phased-out creature and its Equipment", (Supplier<Write>) this::phasedOut},
                {"an Equipment phased out on a token that is gone", (Supplier<Write>) this::phasedOutOnNothing},
                {"a face-down creature", (Supplier<Write>) this::faceDown},
                {"a token copy of a face-down card", (Supplier<Write>) () -> nameless("Exalted Angel",
                        "nameless Exalted Angel")},
                {"a token copy of a face-down double-faced card", (Supplier<Write>) () -> nameless("Treasure Map",
                        "nameless card")},
                {"a creature under another's control", (Supplier<Write>) this::stolen},
                {"a planeswalker", (Supplier<Write>) this::planeswalker},
                {"a damaged creature", (Supplier<Write>) this::damaged},
                {"a player with poison and energy", (Supplier<Write>) this::poisonAndEnergy},
        };
    }

    @Test(dataProvider = "boards")
    public void aDecisionPassesTheCheckWith(final String what, final Supplier<Write> board) {
        board.get();
        assertPasses(what);
    }

    /** The boards above on one table, where the search has them all to play with, and no rollout wins at once. */
    @Test
    public void aDecisionPassesTheCheckWithAllOfThem() {
        allBoards();
        opp.setStartingLife(200);
        assertPasses("all of them");
    }

    /**
     * The check only reads. Some of the game's getters write: they make a card's face-down state or its abilities,
     * which take ids, keep the list of cards they answer with, or move a zone's list on. Here it reads the boards above
     * on one table, and a creature that has yet to make the abilities of the face it shows: none of that is written,
     * and no random number is drawn. A game's digest would show the ids and the draws alone.
     */
    @Test
    public void aReadingOnlyReads() {
        allBoards();
        final Card alora = ready("Alora, Rogue Companion");
        alora.setState(CardStateName.SpecializeW, false);
        final Object[] kept = (Object[]) Reflect.get(game, "zoneSnapshots");
        Arrays.fill(kept, null);
        final SimScope scope = new SimScope(41L);
        Scoped.under(scope, () -> {
            final List<String> before = idsListsAndStates(scope);
            RealGameSnapshot.of(game).requireSame(game);
            assertEquals(idsListsAndStates(scope), before);
            assertEquals(kept, new Object[kept.length], "the lists Game#getCardsIn keeps");
            assertEquals(scope.random().nextLong(), new Random(41L).nextLong(), "the scope's first draw");
            alora.getSpellAbilities();
            assertNotEquals(idsListsAndStates(scope), before, "a getter that writes is seen");
            return null;
        });
    }

    @Test(dataProvider = "boards")
    public void aWriteIsToldWith(final String what, final Supplier<Write> board) {
        final Write write = board.get();
        game.getAction().checkStateEffects(true);
        final RealGameSnapshot s = RealGameSnapshot.of(game);
        write.run().run();
        assertEquals(expectThrows(RolloutWroteRealGame.class, () -> s.requireSame(game)).getMessage(),
                "a rollout wrote the real game: " + write.told(), what);
    }

    /**
     * Two readings in a row are equal, and a decision between the two creatures passes: in the first main phase, whose
     * rollouts play the combat and the second main phase out, and in the second. Each of its eight rollouts plays its
     * line out and passes the bracket's check, and the game at the end is as the first reading found it. The heuristics
     * look at every play in the real game first, as they do before a search, and leave their targets on its abilities.
     */
    private void assertPasses(final String what) {
        for (final PhaseType phase : List.of(PhaseType.MAIN1, PhaseType.MAIN2)) {
            at(phase, ai);
            game.getAction().checkStateEffects(true);
            playsToCompare(ai);
            final RealGameSnapshot before = RealGameSnapshot.of(game);
            before.requireSame(game);
            final SimScope scope = new SimScope(41L);
            final Result r = Scoped.under(scope, () -> FlatMonteCarloPicker.choose(ai, lines, twoLineConfig(), null));
            assertEquals(r.rollouts, 8, what + " in " + phase + ": " + r);
            final Tally t = FlatMcGame.peek(scope).tally(ai.getId());
            assertEquals(t.invalidLines, 0L, what + " in " + phase + ": " + t.toRecord());
            before.requireSame(game);
        }
    }

    // ------------------------------------------------------------------------------------------------ the boards

    /** A Bridled Bighorn saddled by the seat this turn. The write goes to the Mount's own list, as that of a copy that
     *  shared it would. */
    private Write saddledMount() {
        final Card mount = ready("Bridled Bighorn");
        ready("Hill Giant");
        play(abilityOf(mount, Keyword.SADDLE));
        assertTrue(mount.isSaddled(), mount + " is saddled");
        final int by = mount.getSaddledByThisTurn().size();
        final Card another = createCard("Hill Giant", ai);
        return new Write(told(mount) + " saddled this turn by " + by + " -> " + (by + 1),
                () -> mount.getSaddledByThisTurn().add(another));
    }

    private Write crewedVehicle() {
        final Card copter = ready("Smuggler's Copter");
        ready("Grizzly Bears");
        play(abilityOf(copter, Keyword.CREW));
        assertTrue(copter.isCreature(), copter + " is crewed");
        final int by = copter.getCrewedByThisTurn().size();
        final Card another = createCard("Grizzly Bears", ai);
        return new Write(told(copter) + " crewed this turn by " + by + " -> " + (by + 1),
                () -> copter.addCrewedByThisTurn(collection(another)));
    }

    private Write tokenCopy() {
        final Card token = tokenCopyOf(createCard("Prodigal Sorcerer", ai));
        assertTrue(token.isToken() && token.getName().equals("Prodigal Sorcerer"), String.valueOf(token));
        return new Write(told(token) + " tapped false -> true", () -> token.setTapped(true));
    }

    /** A Clone that is a copy of the opponent's Prodigal Sorcerer, as CloneEffect makes it one. */
    private Write copyingClone() {
        final Card original = put("Prodigal Sorcerer", opp, ZoneType.Battlefield);
        final Card clone = ready("Clone");
        clone.addCloneState(CardFactory.getCloneStates(original, clone, clone.getFirstSpellAbility()),
                game.getNextTimestamp());
        assertEquals(clone.getName(), "Prodigal Sorcerer");
        return new Write(told(clone) + " tapped false -> true", () -> clone.setTapped(true));
    }

    private Write aura() {
        final Card giant = ready("Hill Giant");
        final Card rancor = attached("Rancor", giant);
        return new Write(told(rancor) + " attached to " + told(giant) + " -> none",
                () -> rancor.setEntityAttachedTo(null));
    }

    private Write equipment() {
        final Card giant = ready("Hill Giant");
        final Card sword = attached("Short Sword", giant);
        return new Write(told(sword) + " attached to " + told(giant) + " -> " + opp,
                () -> sword.setEntityAttachedTo(opp));
    }

    private Write phasedOut() {
        final Card giant = ready("Hill Giant");
        final Card sword = attached("Short Sword", giant);
        giant.phase(false);
        assertTrue(giant.isPhasedOut() && sword.isPhasedOut(), "phased out together");
        return new Write(told(giant) + " tapped false -> true", () -> giant.setTapped(true));
    }

    /** The token dies while its Equipment is phased out: the Equipment still names it, though it is in no zone. */
    private Write phasedOutOnNothing() {
        final Card token = addToken("w_1_1_soldier", ai);
        final Card sword = attached("Short Sword", token);
        sword.phase(false);
        game.getAction().moveToGraveyard(token, null);
        game.getAction().checkStateEffects(true);
        assertSame(sword.getEntityAttachedTo(), token);
        assertTrue(sword.isPhasedOut() && !ai.getZone(ZoneType.Battlefield).contains(token), "a token that is gone");
        return new Write(told(sword) + " attached to " + told(token) + " -> none",
                () -> sword.setEntityAttachedTo(null));
    }

    /** A face-down card has no name: it is told by the card's own. */
    private Write faceDown() {
        final Card angel = ready("Exalted Angel");
        angel.turnFaceDown(true);
        assertTrue(angel.isFaceDown() && angel.getName().isEmpty(), "face down, with no name");
        return new Write("face-down Exalted Angel (" + angel.getId() + ") tapped false -> true",
                () -> angel.setTapped(true));
    }

    /** A 2/2 that has no name, though it is not face down: it is told by its original's paper card, which the copy of a
     *  double-faced card does not have. */
    private Write nameless(final String original, final String told) {
        final Card faceDown = ready(original);
        faceDown.turnFaceDown(true);
        final Card token = tokenCopyOf(faceDown);
        assertTrue(!token.isFaceDown() && token.getName().isEmpty(), "a copy of the face " + original + " shows");
        return new Write(told + " (" + token.getId() + ") tapped false -> true", () -> token.setTapped(true));
    }

    /** The opponent's Hill Giant, taken by the seat's Act of Treason until the end of the turn. */
    private Write stolen() {
        final Card giant = put("Hill Giant", opp, ZoneType.Battlefield);
        final SpellAbility treason = createCard("Act of Treason", ai).getFirstSpellAbility();
        treason.setActivatingPlayer(ai);
        treason.getTargets().add(giant);
        AbilityUtils.resolve(treason);
        assertTrue(giant.getController() == ai && giant.getOwner() == opp
                && ai.getZone(ZoneType.Battlefield).contains(giant), giant + " is the seat's for now");
        return new Write(told(giant) + " controller " + ai + " -> " + opp, () -> giant.setController(opp, 0));
    }

    private Write planeswalker() {
        final Card chandra = put("Chandra, Torch of Defiance", ai, ZoneType.Battlefield);
        chandra.setCounters(CounterEnumType.LOYALTY, 4);
        return new Write(told(chandra) + " counters [LOYALTY x 4] -> [LOYALTY]",
                () -> chandra.setCounters(CounterEnumType.LOYALTY, 1));
    }

    private Write damaged() {
        final Card giant = ready("Hill Giant");
        giant.setDamage(2);
        return new Write(told(giant) + " damage 2 -> 0", () -> giant.setDamage(0));
    }

    /** Energy to pay with, a Whirler Virtuoso to pay it to, and poison. */
    private Write poisonAndEnergy() {
        ready("Whirler Virtuoso");
        ai.setCounters(CounterEnumType.POISON, 3);
        ai.setCounters(CounterEnumType.ENERGY, 4);
        return new Write(ai + "'s counters [POISON x 3, ENERGY x 4] -> [POISON x 3, ENERGY]",
                () -> ai.setCounters(CounterEnumType.ENERGY, 1));
    }

    // --------------------------------------------------------------------------------------------------- helpers

    private void allBoards() {
        for (final Object[] board : boards()) {
            ((Supplier<?>) board[1]).get();
        }
    }

    /** The last id of each kind, the version of each zone's list, and the states each card has made. */
    private List<String> idsListsAndStates(final SimScope scope) {
        final List<String> out = new ArrayList<>();
        for (final SimScope.Counter c : SimScope.Counter.values()) {
            out.add(c + " " + scope.peek(c));
        }
        final List<Zone> zones = new ArrayList<>(List.of(game.getStackZone()));
        for (final Player p : game.getRegisteredPlayers()) {
            Player.ALL_ZONES.forEach(z -> zones.add(p.getZone(z)));
        }
        for (final Zone zone : zones) {
            final CardCollection cards = (CardCollection) zone.getCards(false);
            out.add(zone + " version " + cards.version());
            for (final Card c : cards) {
                out.add(c.getId() + " " + c.getStates());
            }
        }
        return out;
    }

    /** {@code c} as the message names it. */
    private static String told(final Card c) {
        return c.getName() + " (" + c.getId() + ")";
    }

    /** A permanent of the seat's that can attack and pay {T}. */
    private Card ready(final String name) {
        final Card c = put(name, ai, ZoneType.Battlefield);
        c.setSickness(false);
        return c;
    }

    /** A token copy of {@code original}, as Cackling Counterpart makes one, that can attack and pay {T}. */
    private Card tokenCopyOf(final Card original) {
        final SpellAbility counterpart = createCard("Cackling Counterpart", ai).getFirstSpellAbility();
        final Card prototype = CopyPermanentEffect.getProtoType(counterpart, original, ai);
        final Card token = game.getAction().moveToPlay(new CardCopyService(prototype).copyCard(true), null, null);
        token.setSickness(false);
        return token;
    }

    /** The seat's {@code name}, attached to {@code host}. */
    private Card attached(final String name, final Card host) {
        final Card c = put(name, ai, ZoneType.Battlefield);
        c.attachToEntity(host, null);
        assertSame(c.getEntityAttachedTo(), host);
        return c;
    }

    private SpellAbility cast(final String name) {
        final SpellAbility sa = put(name, ai, ZoneType.Hand).getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        return sa;
    }

    private static SpellAbility abilityOf(final Card c, final Keyword keyword) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isKeyword(keyword)) {
                return sa;
            }
        }
        throw new AssertionError(c + " has no " + keyword + " ability");
    }

    /** The seat activates {@code sa} as the AI does, its cost paid, and it resolves. */
    private void play(final SpellAbility sa) {
        sa.setActivatingPlayer(ai);
        assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, sa, null), sa + " is paid for");
        game.getStack().resolveStack();
        game.getAction().checkStateEffects(true);
    }
}
