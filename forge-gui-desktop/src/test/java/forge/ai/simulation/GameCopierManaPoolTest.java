package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertNotSame;
import static org.testng.Assert.assertNull;
import static org.testng.Assert.assertSame;
import static org.testng.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import forge.card.mana.ManaAtom;
import forge.game.card.Card;
import forge.game.mana.Mana;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.AbilityManaPart;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Floating mana in a copied game (MTG_DeckMaker's tools/combo-ai/flat-mc/SHIP-PLAN.md, Task 7a: the Error of the census
 * on 2.0.15+23fd6633b91 in job-162 game 0, "Seat1's floating mana 5 -> 6"). The copy's pool holds the real pool's mana
 * from the moment the copy is made, and a Mana record names the player whose pool a refund gives it back to
 * (ManaRefundService groups the paying mana by Mana.getPlayer), so the copy's records name the copy's player. When they
 * named the real one, a cast the copy rolled back gave the real pool that mana: a Signet paid from the floating mana,
 * undone with the cast it paid for, refunded its {1} to the real pool.
 *
 * <p>A record whose mana ability carries a spend rider gets, in the copy, a new ability on the same card with the same
 * mana, restrictions and lifetime and no rider (MTG_DeckMaker game 3923879: Path of Ancestry's scry, spent in a
 * rollout, scried the real library: "a rollout wrote the real game: timestamp 1371 -> 1372"); every other record keeps
 * the ability it had.
 */
public class GameCopierManaPoolTest extends FlatMcTestBase {
    @BeforeMethod
    public void mainOne() {
        setUpGame();
        noDeadline();
        at(PhaseType.MAIN1, ai);
    }

    /**
     * The seat floats one {C} (from its tapped Sol Ring) beside an untapped Azorius Signet, with Thassa's Oracle in its
     * hand. In a copy the Oracle's {U}{U} is paid as far as it goes: the Signet's {1} from the floating {C}, then the
     * Signet's {U}; nothing makes the second {U}, so the cast is rolled back, the Signet undone and its {1} refunded.
     * That {C} goes back to the copy's pool, the real pool still holds its one mana, and nothing else the real-game
     * check reads has moved.
     */
    @Test
    public void aCastRolledBackInTheCopyRefundsTheCopysPool() {
        final Card ring = put("Sol Ring", ai, ZoneType.Battlefield);
        ring.setTapped(true);
        put("Azorius Signet", ai, ZoneType.Battlefield);
        final SpellAbility oracle = put("Thassa's Oracle", ai, ZoneType.Hand).getFirstSpellAbility();
        oracle.setActivatingPlayer(ai);
        ai.getManaPool().addMana(new Mana((byte) ManaAtom.COLORLESS, ring, null, ai));
        game.getAction().checkStateEffects(true);

        final RealGameSnapshot before = RealGameSnapshot.of(game);
        final GameSimulator sim = GameSimulator.forRollout(game, ai, false);
        final Player copy = sim.getSimulatedAiPlayer();
        assertEquals(copy.getManaPool().totalMana(), 1, "the copy's pool starts with the real pool's mana");
        assertFalse(sim.applySpellAbility(oracle), "nothing pays the Oracle's second {U}");
        assertEquals(ai.getManaPool().totalMana(), 1, "the real pool keeps its one mana");
        before.requireSame(game);
        assertEquals(copy.getManaPool().totalMana(), 1, "the copy's pool has its mana back");
        for (final Mana m : copy.getManaPool()) {
            assertSame(m.getPlayer(), copy, "a record in the copy's pool names the copy's player");
        }
    }

    // ------------------------------------------------------------------------------------------ spend riders

    /**
     * The {G} of a tapped Path of Ancestry floats in the seat's pool, its commander is Grizzly Bears, and the copy
     * casts Runeclaw Bear (a Bear) with it and a Forest. The real game is as it was: the real-game check holds, the
     * real library keeps its order and the real player has not scried; the copy's record has no rider, so nobody
     * scried. The copy's record held the real Path's mana ability, whose scry trigger was hosted by the real Path and
     * run for the real player, and scried the real library: RolloutWroteRealGame, "a rollout wrote the real game:
     * timestamp N -> N+1" (MTG_DeckMaker game 3923879).
     */
    @Test
    public void aRiderOnFloatingManaSpentInTheCopyLeavesTheRealGameAlone() {
        floatPathMana();
        put("Forest", ai, ZoneType.Battlefield);
        final SpellAbility bear = inHand("Runeclaw Bear");
        game.getAction().checkStateEffects(true);
        final List<Card> library = new ArrayList<>(ai.getCardsIn(ZoneType.Library));
        final Mana real = records(ai).get(0);

        final RealGameSnapshot before = RealGameSnapshot.of(game);
        final GameSimulator sim = GameSimulator.forRollout(game, ai, false);
        final Player copy = sim.getSimulatedAiPlayer();
        final List<Mana> copied = records(copy);
        assertTrue(sim.applySpellAbility(bear), "the copy casts the Bear with the floating {G} and the Forest");
        assertEquals(copy.getManaPool().totalMana(), 0, "the floating {G} paid for it");
        before.requireSame(game);
        assertEquals(new ArrayList<>(ai.getCardsIn(ZoneType.Library)), library, "the real library is in its order");
        assertEquals(ai.getScryThisTurn(), 0, "the real player has not scried");
        assertEquals(copy.getScryThisTurn(), 0, "the copy's mana had no rider to scry with");
        assertEquals(copied.size(), 1, "the copy floated the Path's {G}");
        assertRiderless(copied.get(0), real);
        assertTrue(records(ai).get(0).triggersWhenSpent(), "the real record keeps its rider");
    }

    /**
     * A Cavern of Souls whose chosen type is Bear floats the {G} of its second ability, spendable only on a creature
     * spell of that type, which can't be countered; the copy casts Runeclaw Bear with it and a Forest. The real game is
     * as it was: the real-game check holds and the real command zone has no new effect card; the copy's record has no
     * rider and keeps its restriction. The copy's record held the real Cavern's mana ability, whose can't-be-countered
     * rider made its effect card with the real game's card id and timestamp and put it in the real command zone:
     * RolloutWroteRealGame, "a rollout wrote the real game: timestamp N -> M". The checks on the copy's record come
     * after those on the real game, so a run without the fix stops at the real-game check, on that rider's write.
     */
    @Test
    public void aCantBeCounteredRiderSpentInTheCopyLeavesTheRealGameAlone() {
        final Card cavern = put("Cavern of Souls", ai, ZoneType.Battlefield);
        cavern.setChosenType("Bear");
        cavern.setTapped(true);
        SpellAbility cavernMana = null;
        for (final SpellAbility sa : cavern.getManaAbilities()) {
            if (sa.getManaPart().isCannotCounterPaidWith()) {
                cavernMana = sa;
            }
        }
        assertNotNull(cavernMana, "the Cavern's coloured mana ability");
        cavernMana.setActivatingPlayer(ai);
        ai.getManaPool().addMana(new Mana((byte) ManaAtom.GREEN, cavern, cavernMana.getManaPart(), ai));
        put("Forest", ai, ZoneType.Battlefield);
        final SpellAbility bear = inHand("Runeclaw Bear");
        game.getAction().checkStateEffects(true);
        final int command = ai.getCardsIn(ZoneType.Command).size();
        final Mana real = records(ai).get(0);

        final RealGameSnapshot before = RealGameSnapshot.of(game);
        final GameSimulator sim = GameSimulator.forRollout(game, ai, false);
        final Player copy = sim.getSimulatedAiPlayer();
        final List<Mana> copied = records(copy);
        assertTrue(sim.applySpellAbility(bear), "the copy casts the Bear with the floating {G} and the Forest");
        assertEquals(copy.getManaPool().totalMana(), 0, "the floating {G} paid for it");
        before.requireSame(game);
        assertEquals(ai.getCardsIn(ZoneType.Command).size(), command, "no effect card in the real command zone");
        assertEquals(copied.size(), 1, "the copy floated the Cavern's {G}");
        assertRiderless(copied.get(0), real);
        assertTrue(copied.get(0).isRestricted(), "spendable only on creature spells of the chosen type, as before");
        assertTrue(records(ai).get(0).getManaAbility().isCannotCounterPaidWith(), "the real record keeps its rider");
    }

    /**
     * The {G} of a Path of Ancestry floats while the Path is on the battlefield, then the Path is taken out of the
     * battlefield's card list, so the copy holds no card of its id: a rider record whose source the copy does not hold.
     * (Zone.remove leaves the card's own zone as it was, so this is not a card that left the game, only one no zone
     * list of the copy holds.) The copy makes no lookup for it: the record is copied without its rider and with no
     * throw, and when the copy spends it on Runeclaw Bear the real game is as it was. It was copied with the real
     * Path's mana ability, rider and all.
     */
    @Test
    public void aRiderRecordWhoseCardTheCopyDoesNotHoldIsCopiedWithoutItsRider() {
        final Card path = floatPathMana();
        ai.getZone(ZoneType.Battlefield).remove(path);
        put("Forest", ai, ZoneType.Battlefield);
        final SpellAbility bear = inHand("Runeclaw Bear");
        game.getAction().checkStateEffects(true);
        final List<Card> library = new ArrayList<>(ai.getCardsIn(ZoneType.Library));
        final Mana real = records(ai).get(0);

        final RealGameSnapshot before = RealGameSnapshot.of(game);
        final GameSimulator sim = GameSimulator.forRollout(game, ai, false);
        assertNull(sim.getSimulatedGameState().findById(path.getId()), "the copy holds no Path");
        final Player copy = sim.getSimulatedAiPlayer();
        final List<Mana> copied = records(copy);
        assertTrue(sim.applySpellAbility(bear), "the copy casts the Bear with the floating {G} and the Forest");
        assertEquals(copy.getManaPool().totalMana(), 0, "the floating {G} paid for it");
        before.requireSame(game);
        assertEquals(new ArrayList<>(ai.getCardsIn(ZoneType.Library)), library, "the real library is in its order");
        assertEquals(ai.getScryThisTurn(), 0, "the real player has not scried");
        assertEquals(copied.size(), 1, "the copy floats the {G} of a Path that is in no zone list");
        assertRiderless(copied.get(0), real);
    }

    /**
     * Mana with no rider is copied as before: a Forest's {G}, an Ancient Ziggurat's {R} (spendable only on creature
     * spells) and a Sol Ring's {C} with no mana ability keep their order, the very mana ability object they had (none
     * for the Sol Ring's) and a source card of the game they were copied from. The fix touches rider mana alone.
     */
    @Test
    public void floatingManaWithNoRiderKeepsItsManaAbility() {
        final Card forest = put("Forest", ai, ZoneType.Battlefield);
        forest.setTapped(true);
        final SpellAbility forestMana = forest.getManaAbilities().getFirst();
        forestMana.setActivatingPlayer(ai);
        final Card ziggurat = put("Ancient Ziggurat", ai, ZoneType.Battlefield);
        ziggurat.setTapped(true);
        final SpellAbility zigguratMana = ziggurat.getManaAbilities().getFirst();
        zigguratMana.setActivatingPlayer(ai);
        final Card ring = put("Sol Ring", ai, ZoneType.Battlefield);
        ring.setTapped(true);
        ai.getManaPool().addMana(new Mana((byte) ManaAtom.GREEN, forest, forestMana.getManaPart(), ai));
        ai.getManaPool().addMana(new Mana((byte) ManaAtom.RED, ziggurat, zigguratMana.getManaPart(), ai));
        ai.getManaPool().addMana(new Mana((byte) ManaAtom.COLORLESS, ring, null, ai));
        game.getAction().checkStateEffects(true);
        final List<Mana> real = records(ai);

        final GameSimulator sim = GameSimulator.forRollout(game, ai, false);
        final List<Mana> copied = records(sim.getSimulatedAiPlayer());
        assertEquals(copied.size(), real.size());
        for (int i = 0; i < real.size(); i++) {
            assertEquals(copied.get(i).getColor(), real.get(i).getColor(), "the pool's order, as before");
            assertSame(copied.get(i).getManaAbility(), real.get(i).getManaAbility(), "the same mana ability as before");
            assertEquals(copied.get(i).getSourceCard().getId(), real.get(i).getSourceCard().getId());
            assertSame(copied.get(i).getSourceCard().getGame(), game,
                    "a card of the game it was copied from, as before");
            assertEquals(copied.get(i).isRestricted(), real.get(i).isRestricted());
        }
        assertEquals(copied.stream().filter(Mana::isRestricted).count(), 1L, "the Ziggurat's mana is restricted");
    }

    /**
     * Two records whose mana abilities are built by hand, each with one of the two riders no other test spends: a
     * Guildmages' Forum's mana with its AddsCounters rider alone, and a Hall of the Bandit Lord's {C} with its
     * AddsKeywords rider alone, both as their scripts write them. The Forum's also holds every term the copy keeps at a
     * value other than its default: spendable only on creature spells, an extra restriction to spells (the one Piracy
     * sets), persistent and combat mana. No cast: the copy's records are read as the copy made them. Each is a new mana
     * ability on the same card, with the same mana and terms and no rider, and the real records keep their riders.
     * Without the fix the copy's records hold the very same abilities, riders and all.
     */
    @Test
    public void aCountersOrKeywordsRiderIsDroppedInTheCopyAndEveryKeptTermKept() {
        final Card forum = put("Guildmages' Forum", ai, ZoneType.Battlefield);
        forum.setTapped(true);
        final Map<String, String> counters = new HashMap<>();
        counters.put("Produced", "Any");
        counters.put("AddsCounters", "Card.Creature+MultiColor_P1P1_1");
        // No script writes these beside AddsCounters; they are here so a copy that dropped one differs from the
        // original, where two defaults would compare equal.
        counters.put("RestrictValid", "Spell.Creature");
        counters.put("PersistentMana", "True");
        counters.put("CombatMana", "True");
        final AbilityManaPart forumMana = new AbilityManaPart(forum, counters);
        forumMana.setExtraManaRestriction("Spell");
        final Card hall = put("Hall of the Bandit Lord", ai, ZoneType.Battlefield);
        hall.setTapped(true);
        final Map<String, String> keywords = new HashMap<>();
        keywords.put("Produced", "C");
        keywords.put("AddsKeywords", "Haste");
        keywords.put("AddsKeywordsValid", "Spell.Creature");
        final AbilityManaPart hallMana = new AbilityManaPart(hall, keywords);
        ai.getManaPool().addMana(new Mana((byte) ManaAtom.GREEN, forum, forumMana, ai));
        ai.getManaPool().addMana(new Mana((byte) ManaAtom.COLORLESS, hall, hallMana, ai));
        game.getAction().checkStateEffects(true);
        final List<Mana> real = records(ai);

        final GameSimulator sim = GameSimulator.forRollout(game, ai, false);
        final List<Mana> copied = records(sim.getSimulatedAiPlayer());
        assertEquals(copied.size(), 2, "the copy floats the Forum's and the Hall's mana");

        assertRiderless(recordOf(copied, forum), recordOf(real, forum));
        final AbilityManaPart forumCopy = recordOf(copied, forum).getManaAbility();
        assertFalse(forumCopy.addsCounters(null), "the copy's Forum mana adds no counters");
        assertEquals(forumCopy.getOrigProduced(), "Any", "the Forum's mana, as the original makes it");
        assertEquals(forumCopy.getManaRestrictions(), "Spell.Creature", "spendable only on creature spells, as before");
        assertEquals(forumCopy.getExtraManaRestriction(), "Spell", "and only on spells, as before");
        assertTrue(forumCopy.isPersistentMana(), "persistent mana, as before");
        assertTrue(forumCopy.isCombatMana(), "combat mana, as before");
        assertSame(recordOf(real, forum).getManaAbility(), forumMana, "the real record keeps its mana ability");
        assertTrue(forumMana.addsCounters(null), "the real record keeps its rider");

        assertRiderless(recordOf(copied, hall), recordOf(real, hall));
        final AbilityManaPart hallCopy = recordOf(copied, hall).getManaAbility();
        assertNull(hallCopy.getKeywords(), "the copy's Hall mana gives no keyword");
        assertNull(hallCopy.getAddsKeywordsType(), "nor names what it would give one to");
        assertEquals(hallCopy.getOrigProduced(), "C", "the Hall's {C}, as the original makes it");
        assertSame(recordOf(real, hall).getManaAbility(), hallMana, "the real record keeps its mana ability");
        assertEquals(hallMana.getKeywords(), "Haste", "the real record keeps its rider");
        assertEquals(hallMana.getAddsKeywordsType(), "Spell.Creature");
    }

    // ------------------------------------------------------------------------------------------------- helpers

    /** The records of a player's pool, in the pool's order. */
    private static List<Mana> records(final Player p) {
        final List<Mana> records = new ArrayList<>();
        for (final Mana m : p.getManaPool()) {
            records.add(m);
        }
        return records;
    }

    /**
     * The record a card made, found by the card's id: the pool keeps its records by colour, so its order does not say
     * which is which.
     */
    private static Mana recordOf(final List<Mana> records, final Card card) {
        for (final Mana m : records) {
            if (m.getSourceCard().getId() == card.getId()) {
                return m;
            }
        }
        throw new AssertionError("no record of " + card);
    }

    /**
     * Grizzly Bears as the seat's commander, three cards in its library, and the {G} of its tapped Path of Ancestry
     * floating, made by the Path's ability as the seat activated it. Without the fix the activator decides how the
     * run fails: the rider's trigger runs for it (TriggerHandler.runSingleTriggerInternal), and with none the cast
     * would end in a NullPointerException instead of the real-game check.
     */
    private Card floatPathMana() {
        ai.addCommander(put("Grizzly Bears", ai, ZoneType.Command));
        put("Mountain", ai, ZoneType.Library);
        put("Island", ai, ZoneType.Library);
        put("Plains", ai, ZoneType.Library);
        final Card path = put("Path of Ancestry", ai, ZoneType.Battlefield);
        path.setTapped(true);
        final SpellAbility pathMana = path.getManaAbilities().getFirst();
        pathMana.setActivatingPlayer(ai);
        ai.getManaPool().addMana(new Mana((byte) ManaAtom.GREEN, path, pathMana.getManaPart(), ai));
        return path;
    }

    /** The first spell ability of a card put in the seat's hand, activated by the seat. */
    private SpellAbility inHand(final String name) {
        final SpellAbility sa = put(name, ai, ZoneType.Hand).getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        return sa;
    }

    /** The copy's record of rider mana: the original's mana, card, restrictions and lifetime, and no rider. */
    private static void assertRiderless(final Mana copied, final Mana real) {
        final AbilityManaPart part = copied.getManaAbility();
        final AbilityManaPart orig = real.getManaAbility();
        assertEquals(copied.getColor(), real.getColor());
        assertEquals(copied.getSourceCard().getId(), real.getSourceCard().getId());
        assertNotNull(part, "a mana ability, so the mana keeps the terms an ability gives it");
        assertNotSame(part, orig, "not the original's mana ability");
        assertNull(part.getSourceSA(), "no spell ability of either game behind it");
        assertSame(part.getSourceCard(), orig.getSourceCard(), "on the card the original's is on");
        assertEquals(part.getOrigProduced(), orig.getOrigProduced());
        assertEquals(part.getManaRestrictions(), orig.getManaRestrictions());
        assertEquals(part.getExtraManaRestriction(), orig.getExtraManaRestriction());
        assertEquals(part.isPersistentMana(), orig.isPersistentMana());
        assertEquals(part.isCombatMana(), orig.isCombatMana());
        assertFalse(part.getTriggersWhenSpent() || part.addsCounters(null) || part.isCannotCounterPaidWith()
                || part.getKeywords() != null, "and no spend rider");
    }
}
