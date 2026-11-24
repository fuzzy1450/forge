package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertNotSame;
import static org.testng.Assert.assertNull;
import static org.testng.Assert.assertSame;
import static org.testng.Assert.assertTrue;

import java.util.List;

import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import forge.ai.simulation.FlatMonteCarloPicker.Config;
import forge.ai.simulation.FlatMonteCarloPicker.Result;
import forge.game.Game;
import forge.game.ability.AbilityFactory;
import forge.game.ability.AbilityUtils;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.cost.CostSacrifice;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.SimScope;

/**
 * A trait's original host in a copy of the game (MTG_DeckMaker's game 3756867 on engine 2.0.15+adfe9b15403:
 * "RolloutWroteRealGame: a rollout wrote the real game: Seat1's Battlefield zone 12 -> 11").
 *
 * <p>An ability's original host is the card of the card state the ability was defined on
 * (CardTraitBase.getOriginalHost), and every copy of an ability keeps its source's card state (copyHelper). GameCopier
 * brings three kinds of object into a copy that way: a token, a card that is a copy of another (its clone states) and
 * an effect card in the command zone. In the copy their abilities, and the abilities their static abilities grant,
 * named cards of the game the copy was made from. A cost paid with the original host ("Sacrifice Rock", "Sacrifice
 * Deconstruction Hammer": Sac<1/OriginalHost/...>) is paid through the paying ability's own game with whatever card
 * it is handed (GameAction.sacrifice), so a rollout that played such an ability sacrificed the real game's permanent,
 * and the real-game check ended the game as an Error. The live game's ability was the one a Masterwork of Ingenuity,
 * in play as a copy of Deconstruction Hammer, gave an Assassin token; a Rock token of Toggo, Goblin Weaponsmith needs
 * no copy effect at all.
 *
 * <p>The original host of a trait whose card state belongs to a card of another game is now the card of that id in
 * the trait's own game (a copy keeps the ids), so a copy plays such an ability on its own cards, as the game it was
 * made from would play it on its own.
 */
public class RolloutOriginalHostTest extends FlatMcTestBase {
    private Card toggo;

    /** The seat's second main phase with the AI deadline off, as {@link #twoBears()} sets it. */
    @BeforeMethod
    public void secondMainPhase() {
        setUpGame();
        noDeadline();
        at(PhaseType.MAIN2, ai);
        toggo = null;
    }

    // ------------------------------------------------------------------------------------------ a token: Rock

    /**
     * The copy throws its own Rock: it pays "{1}, {T}, Sacrifice Rock" with the copy's Rock token, the copy's opponent
     * takes the 2 damage, and the game the copy was made from is as it was, by the real-game check and card by card.
     * It paid with the game's Rock: "a rollout wrote the real game: ...'s Battlefield zone 4 -> 3".
     */
    @Test
    public void aRolloutThrowsItsOwnRock() {
        final Card bears = ready(put("Grizzly Bears", ai, ZoneType.Battlefield));
        put("Mountain", ai, ZoneType.Battlefield);
        final Card rock = rockOn(bears);
        final SpellAbility throwRock = aimedAt(sacrificeAbilityOf(bears, ai), opp);
        assertEquals(opp.getLife(), 20);

        final RealGameSnapshot snapshot = RealGameSnapshot.of(game);
        final GameSimulator sim = GameSimulator.forRollout(game, ai, false);
        assertTrue(sim.applySpellAbility(throwRock), "the copy throws the Rock");

        snapshot.requireSame(game);
        assertTrue(ai.getZone(ZoneType.Battlefield).contains(rock), "the game's Rock is still on its battlefield");
        assertSame(rock.getEntityAttachedTo(), bears, "and on the Bears");
        assertTrue(ai.getSacrificedThisTurn().isEmpty(), "the game's player has sacrificed nothing");
        assertEquals(opp.getLife(), 20, "and its opponent has taken nothing");

        final Game copy = sim.getSimulatedGameState();
        assertEquals(countCardsWithName(copy, "Rock"), 0, "the copy's Rock is gone");
        assertEquals(countCardsWithName(copy, "Grizzly Bears"), 1, "its Bears are not");
        assertEquals(sim.getSimulatedAiPlayer().getSacrificedThisTurn().size(), 1, "the copy's player sacrificed it");
        assertEquals(copy.getPlayer(opp.getId()).getLife(), 18, "and the copy's opponent took the 2 damage");
    }

    /**
     * The live chain: a searched decision between the Rocks of two creatures, under a bound scope, rolls each out four
     * times, and every rollout passes the real-game check: the decision returns and the game reads as it did. The
     * first rollout ended the game with RolloutWroteRealGame.
     */
    @Test
    public void aDecisionBetweenTwoRocksPassesTheRealGameCheck() {
        final Card bears = ready(put("Grizzly Bears", ai, ZoneType.Battlefield));
        final Card bear = ready(put("Runeclaw Bear", ai, ZoneType.Battlefield));
        put("Mountain", 2, ai, ZoneType.Battlefield);
        rockOn(bears);
        rockOn(bear);
        final List<SpellAbility> lines = List.of(aimedAt(sacrificeAbilityOf(bears, ai), opp),
                aimedAt(sacrificeAbilityOf(bear, ai), opp));
        final Config cfg = twoLineConfig();
        final String before = gameStateToString(game);

        final Result r = Scoped.under(new SimScope(31L), () -> FlatMonteCarloPicker.choose(ai, lines, cfg, null));

        assertEquals(r.rollouts, 8, String.valueOf(r));
        assertEquals(gameStateToString(game), before, "the game reads as it did before the decision");
        assertEquals(countCardsWithName(game, "Rock"), 2, "both of its Rocks among it");
    }

    /**
     * A copy made from a copy, as a rollout's own lookahead makes one: the ability the Rock gives the Bears names the
     * Rock of the game it is in, two games on. It named the first game's Rock.
     */
    @Test
    public void aCopyOfACopyNamesItsOwnRock() {
        final Card bears = ready(put("Grizzly Bears", ai, ZoneType.Battlefield));
        final Card rock = rockOn(bears);
        final GameCopier first = new GameCopier(game);
        final Game one = first.makeCopy();
        final GameCopier second = new GameCopier(one);
        final Game two = second.makeCopy();
        final Card bearsInTwo = second.find(first.find(bears));
        final Card rockInTwo = second.find(first.find(rock));
        assertSame(bearsInTwo.getGame(), two);
        assertSame(rockInTwo.getGame(), two);

        assertSame(sacrificeAbilityOf(bearsInTwo, bearsInTwo.getController()).getOriginalHost(), rockInTwo);
    }

    /**
     * A trait whose card state belongs to a card the copy holds no card for names the card that holds the trait. The
     * Rock token's Equip ability keeps the card state of the object the token was copied from, which is in no zone of
     * the game: in a copy it names the copy's Rock. It named that object, a card of the game the copy was made from.
     */
    @Test
    public void aTraitOfACardTheCopyDoesNotHoldNamesTheCardThatHoldsIt() {
        final Card rock = rockOn(ready(put("Grizzly Bears", ai, ZoneType.Battlefield)));
        final GameCopier copier = new GameCopier(game);
        final Game copy = copier.makeCopy();
        final Card rockInTheCopy = copier.find(rock);
        assertSame(rockInTheCopy.getGame(), copy);
        assertNull(copy.findById(equipOf(rock).getOriginalHost().getId()), "the copy holds no card of that id");

        assertSame(equipOf(rockInTheCopy).getOriginalHost(), rockInTheCopy);
    }

    // ------------------------------------------------------------------------- a copy of a card: clone states

    /**
     * The live game's board: a Deconstruction Hammer on one creature and a Masterwork of Ingenuity, in play as a copy
     * of it, on another, whose "{3}, {T}, Sacrifice Deconstruction Hammer: Destroy target artifact or enchantment" the
     * copy plays. The copy pays with its own card, the one of the id the game itself would pay with (read off the
     * copy's graveyard), and destroys its own Sol Ring; the game's three permanents are where they were. It paid
     * with the game's Hammer.
     */
    @Test
    public void aRolloutPaysForACopiedEquipmentsAbilityWithItsOwnCard() {
        final Card bears = ready(put("Grizzly Bears", ai, ZoneType.Battlefield));
        final Card bear = ready(put("Runeclaw Bear", ai, ZoneType.Battlefield));
        put("Mountain", 3, ai, ZoneType.Battlefield);
        final Card ring = put("Sol Ring", opp, ZoneType.Battlefield);
        final Card hammer = equip(put("Deconstruction Hammer", ai, ZoneType.Battlefield), bears);
        final Card masterwork = put("Masterwork of Ingenuity", ai, ZoneType.Battlefield);
        final SpellAbility enterAsACopy = AbilityFactory.getAbility(masterwork, "DBCopy");
        enterAsACopy.setActivatingPlayer(ai);
        AbilityUtils.resolve(enterAsACopy);
        assertEquals(masterwork.getName(), "Deconstruction Hammer", "the Masterwork is a copy of the Hammer");
        equip(masterwork, bear);
        final SpellAbility smash = aimedAt(sacrificeAbilityOf(bear, ai), ring);
        final Card theGamePaysWith = smash.getOriginalHost();
        assertSame(theGamePaysWith.getGame(), game);
        assertTrue(theGamePaysWith.isInZone(ZoneType.Battlefield), theGamePaysWith + " in " + theGamePaysWith.getZone());

        final RealGameSnapshot snapshot = RealGameSnapshot.of(game);
        final GameSimulator sim = GameSimulator.forRollout(game, ai, false);
        assertTrue(sim.applySpellAbility(smash), "the copy pays and destroys");

        snapshot.requireSame(game);
        for (final Card c : List.of(hammer, masterwork, ring)) {
            assertTrue(c.getController().getZone(ZoneType.Battlefield).contains(c), "the game's " + c + " stays");
        }
        final Game copy = sim.getSimulatedGameState();
        final CardCollectionView sacrificed = sim.getSimulatedAiPlayer().getCardsIn(ZoneType.Graveyard);
        assertEquals(sacrificed.size(), 1, "the copy's player sacrificed one card: " + sacrificed);
        final Card paidWith = sacrificed.getFirst();
        assertSame(paidWith.getGame(), copy);
        assertEquals(paidWith.getId(), theGamePaysWith.getId(), "the card of the id the game would pay with");
        assertEquals(countCardsWithName(copy, "Deconstruction Hammer"), 1, "one of the copy's two is left");
        assertEquals(countCardsWithName(copy, "Sol Ring"), 0, "and the copy's Sol Ring is destroyed");
    }

    // ------------------------------------------------------------------------- an effect card: Mathas's bounty

    /**
     * Mathas, Fiend Seeker's bounty is an effect card in the command zone whose static ability gives the creature its
     * "When this creature dies" trigger, and what that trigger does ends by exiling its original host, the effect
     * card. In a copy the trigger names the copy's effect card. It named the game's.
     */
    @Test
    public void aTriggerAnEffectCardGrantsNamesTheCopysEffectCard() {
        final Card mathas = put("Mathas, Fiend Seeker", ai, ZoneType.Battlefield);
        final Card marked = put("Grizzly Bears", opp, ZoneType.Battlefield);
        final SpellAbility bounty = AbilityFactory.getAbility(mathas, "TrigPutCounter");
        bounty.setActivatingPlayer(ai);
        bounty.getTargets().add(marked);
        AbilityUtils.resolve(bounty);
        game.getAction().checkStateEffects(true);
        final Card effect = diesTriggerOf(marked).getOriginalHost();
        assertSame(effect.getGame(), game);
        assertTrue(effect.isInZone(ZoneType.Command), "the game's trigger names the effect card, in " + effect.getZone());

        final GameCopier copier = new GameCopier(game);
        final Game copy = copier.makeCopy();

        final Card named = diesTriggerOf(copier.find(marked)).getOriginalHost();
        assertSame(named.getGame(), copy, "the copy's trigger names a card of the copy");
        assertSame(named, copier.find(effect), "the copy of the game's effect card");
    }

    // ------------------------------------------------------------------------------- the game itself: unchanged

    /**
     * Within one game nothing is looked up: the answer is the card of the trait's card state, whatever that card is.
     * A Rock token's Equip ability keeps the card state of the object the token was copied from, a card of the same
     * game that is in no zone, and names it; the ability the Rock gives its creature names the Rock.
     */
    @Test
    public void inTheGameItselfTheAnswerIsTheCardOfTheCardState() {
        final Card bears = ready(put("Grizzly Bears", ai, ZoneType.Battlefield));
        final Card rock = rockOn(bears);
        final SpellAbility equip = equipOf(rock);
        final Card itsStatesCard = equip.getCardState().getCard();
        assertNotSame(itsStatesCard, rock, "the Equip ability's card state is not the token's own");
        assertSame(itsStatesCard.getGame(), game, "its card is a card of this game");
        assertNull(game.findById(itsStatesCard.getId()), "that is in no zone");

        assertSame(equip.getOriginalHost(), itsStatesCard);
        assertSame(sacrificeAbilityOf(bears, ai).getOriginalHost(), rock);
    }

    /**
     * A card of no game is never looked up, on either side: an ability of a game's card whose card state belongs to a
     * card of no game (a card made for display) names that card, and an ability of a card of no game whose card state
     * belongs to a game's card names that one.
     */
    @Test
    public void aCardOfNoGameIsNotLookedUp() {
        final Card elves = put("Llanowar Elves", ai, ZoneType.Battlefield);
        final Card display = createCard("Llanowar Elves", null);
        assertSame(elves.getGame(), game);
        assertNull(display.getGame(), "a card made for no player is a card of no game");

        final SpellAbility ofTheGame = elves.getFirstSpellAbility();
        ofTheGame.setCardState(display.getCurrentState());
        assertSame(ofTheGame.getOriginalHost(), display);

        final SpellAbility ofNoGame = display.getFirstSpellAbility();
        ofNoGame.setCardState(elves.getCurrentState());
        assertSame(ofNoGame.getOriginalHost(), elves);
    }

    /** A trait with no host card has no game to look a card up in: it names the card of its card state. */
    @Test
    public void aTraitWithNoHostCardNamesTheCardOfItsCardState() {
        final Card elves = put("Llanowar Elves", ai, ZoneType.Hand);
        final SpellAbility cast = elves.getFirstSpellAbility();
        assertSame(cast.getCardState().getCard(), elves);
        cast.setHostCard(null);

        assertSame(cast.getOriginalHost(), elves);
    }

    // ------------------------------------------------------------------------------------------------- helpers

    /** {@code creature} with no summoning sickness, so that it can pay {T}. */
    private static Card ready(final Card creature) {
        creature.setSickness(false);
        return creature;
    }

    /** {@code sa}, aimed at {@code target}. */
    private static SpellAbility aimedAt(final SpellAbility sa, final forge.game.GameObject target) {
        sa.getTargets().add(target);
        return sa;
    }

    /**
     * A Rock token on {@code creature}: made as the game makes one, by what Toggo, Goblin Weaponsmith's landfall
     * trigger does, and attached by the token's own Equip ability.
     */
    private Card rockOn(final Card creature) {
        if (toggo == null) {
            toggo = put("Toggo, Goblin Weaponsmith", ai, ZoneType.Battlefield);
        }
        final CardCollection before = new CardCollection(ai.getCardsIn(ZoneType.Battlefield));
        final SpellAbility makeARock = AbilityFactory.getAbility(toggo, "TrigToken");
        makeARock.setActivatingPlayer(ai);
        AbilityUtils.resolve(makeARock);
        Card rock = null;
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (!before.contains(c)) {
                assertNull(rock, "one new permanent, but also " + c);
                rock = c;
            }
        }
        assertNotNull(rock, "Toggo made a token");
        assertTrue(rock.isToken() && rock.getName().equals("Rock"), String.valueOf(rock));
        return equip(rock, creature);
    }

    /** {@code equipment}, attached to {@code creature} by its own Equip ability, with the state checked after. */
    private Card equip(final Card equipment, final Card creature) {
        final SpellAbility equip = equipOf(equipment);
        equip.setActivatingPlayer(ai);
        equip.getTargets().add(creature);
        AbilityUtils.resolve(equip);
        game.getAction().checkStateEffects(true);
        assertSame(equipment.getEntityAttachedTo(), creature, equipment + " is on " + creature);
        return equipment;
    }

    private static SpellAbility equipOf(final Card equipment) {
        for (final SpellAbility sa : equipment.getSpellAbilities()) {
            if (sa.isEquip()) {
                return sa;
            }
        }
        throw new AssertionError(equipment + " has no Equip ability");
    }

    /** The one activated ability of {@code creature} whose cost sacrifices something: what its Equipment gives it. */
    private static SpellAbility sacrificeAbilityOf(final Card creature, final Player activator) {
        SpellAbility found = null;
        for (final SpellAbility sa : creature.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getPayCosts() != null
                    && sa.getPayCosts().hasSpecificCostType(CostSacrifice.class)) {
                assertNull(found, creature + " has two abilities with a sacrifice cost");
                found = sa;
            }
        }
        assertNotNull(found, creature + " has no ability with a sacrifice cost");
        found.setActivatingPlayer(activator);
        return found;
    }

    /** The one trigger {@code creature} has that is not printed on it and watches a zone change. */
    private static Trigger diesTriggerOf(final Card creature) {
        Trigger found = null;
        for (final Trigger t : creature.getTriggers()) {
            if (!t.isIntrinsic() && t.getMode() == TriggerType.ChangesZone) {
                assertNull(found, creature + " has two such triggers");
                found = t;
            }
        }
        assertNotNull(found, creature + " has no granted zone-change trigger");
        return found;
    }
}
