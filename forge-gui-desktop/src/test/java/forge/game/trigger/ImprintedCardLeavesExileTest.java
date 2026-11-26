package forge.game.trigger;

import static org.testng.AssertJUnit.assertEquals;
import static org.testng.AssertJUnit.assertFalse;
import static org.testng.AssertJUnit.assertTrue;

import org.testng.annotations.Test;

import forge.ai.AITest;
import forge.ai.ComputerUtil;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.card.CardCopyService;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * A card that remembers the card it exiled (Imprint: Strata Scythe, Chrome Mox, Extraplanar Lens and others) forgets it
 * when that card leaves exile, by a static trigger with ValidCard$ Card.IsImprinted+ExiledWithSourceLKI. The property
 * looked the card up in the zone it is in now, but when the card goes from exile onto the battlefield the trigger is
 * handed the battlefield's copy of what entered, a copy that is in no zone, and the game ended with a
 * NullPointerException (CardProperty.cardHasProperty: card.getZone() is null). A live game ended so, and the same deal
 * on the engine before it: Oblivion Sower's cast trigger put onto its controller's battlefield the Plains that the
 * opponent's Strata Scythe had exiled. A trigger for a card that leaves exile is now handed the card as it last was
 * there, also on its way to the battlefield, and the property reads such a copy as it is.
 */
public class ImprintedCardLeavesExileTest extends AITest {
    private Game game;
    private Player p;
    private Player opp;
    private Card scythe;
    private Card bears;

    private void board() {
        game = initAndCreateGame();
        p = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
    }

    /**
     * opp's Strata Scythe enters from the hand and its Imprint trigger exiles the one land of opp's library, a Plains.
     * The Scythe is then attached to opp's Grizzly Bears, with two Plains on opp's battlefield: a 4/4.
     * @return the exiled Plains
     */
    private Card scytheWithItsPlains() {
        addCardToZone("Plains", opp, ZoneType.Library);
        scythe = game.getAction().moveToPlay(addCardToZone("Strata Scythe", opp, ZoneType.Hand), null, null);
        game.getAction().checkStateEffects(true);
        game.getStack().addAllTriggeredAbilitiesToStack();
        game.getStack().resolveStack();
        final CardCollectionView exiled = opp.getCardsIn(ZoneType.Exile);
        assertEquals("the Scythe exiled the Plains", 1, exiled.size());
        final Card plains = exiled.getFirst();
        assertTrue("and remembers it", scythe.hasImprintedCard(plains));

        bears = addCard("Grizzly Bears", opp);
        addCards("Plains", 2, opp);
        scythe.attachToEntity(bears, null);
        game.getAction().checkStateEffects(true);
        assertEquals("+1/+1 for each of the two Plains on the battlefield", 4, bears.getNetPower());
        return plains;
    }

    /**
     * p casts Oblivion Sower with six Wastes. Its cast trigger is put on the stack, aimed at opp, and resolved off the
     * stack: opp exiles the top four cards of its library (four Runeclaw Bears), then p puts opp's exiled lands onto
     * its own battlefield.
     */
    private void oblivionSowersTrigger() {
        fillLibrary(opp, 4);
        addCards("Wastes", 6, p);
        final SpellAbility sower = addCardToZone("Oblivion Sower", p, ZoneType.Hand).getFirstSpellAbility();
        sower.setActivatingPlayer(p);
        assertTrue("the Sower is cast", ComputerUtil.handlePlayingSpellAbility(p, sower, null));
        game.getStack().addAllTriggeredAbilitiesToStack();
        assertEquals("the spell and its cast trigger", 2, game.getStack().size());
        game.getStack().resolveStack();
        game.getStack().addAllTriggeredAbilitiesToStack();
        game.getAction().checkStateEffects(true);
    }

    private int plainsOn(final Player player) {
        int n = 0;
        for (final Card c : player.getCardsIn(ZoneType.Battlefield)) {
            if (c.getName().equals("Plains")) {
                n++;
            }
        }
        return n;
    }

    // The live game (3791967 on engine 2.0.15+71ae1d774df): the trigger's resolution ended the game.
    @Test
    public void theScytheForgetsItsLandWhenOblivionSowerPutsItOntoTheBattlefield() {
        board();
        scytheWithItsPlains();

        oblivionSowersTrigger();

        assertEquals("the Sower's controller took the exiled Plains", 1, plainsOn(p));
        assertEquals("and the four cards the trigger exiled stay there", 4, opp.getCardsIn(ZoneType.Exile).size());
        assertFalse("the Scythe has no exiled card any more", scythe.hasImprintedCard());
        assertEquals("so it gives nothing, with three Plains on the battlefield", 2, bears.getNetPower());
    }

    // The property itself, asked of a copy of the card as it last was in exile (such a copy is in no zone, and the
    // question ended the game): yes for the card that exiled it, no for another one.
    @Test
    public void aCopyOfTheExiledCardAnswersForTheCardThatExiledItAndForNoOther() {
        board();
        final Card plains = scytheWithItsPlains();
        final Card anotherScythe = addCard("Strata Scythe", opp);
        final Card asItWasInExile = CardCopyService.getLKICopy(plains);

        assertTrue(asItWasInExile.isValid("Card.ExiledWithSourceLKI", opp, scythe, null));
        assertFalse(asItWasInExile.isValid("Card.ExiledWithSourceLKI", opp, anotherScythe, null));
    }

    /** A guard, green before the change too: the way out of exile that already worked. */
    @Test
    public void theScytheForgetsItsLandWhenThatGoesFromExileToTheGraveyard() {
        board();
        final Card plains = scytheWithItsPlains();

        game.getAction().moveToGraveyard(plains, null, null);
        game.getStack().addAllTriggeredAbilitiesToStack();
        game.getAction().checkStateEffects(true);

        assertEquals(1, opp.getCardsIn(ZoneType.Graveyard).size());
        assertFalse("the Scythe has no exiled card any more", scythe.hasImprintedCard());
        assertEquals(2, bears.getNetPower());
    }

    // A guard, green before the change too: a trigger for a permanent that ENTERS from exile still triggers. Faldorn's
    // "a land you control enters from exile" makes its Wolf for a land that enters under a new controller. (It does
    // not tell which copy of the land the trigger is handed: the effect gives the land its new controller before it
    // moves, so the card as it last was in exile and the permanent as it enters both name that player.)
    @Test
    public void aLandThatEntersFromExileIsSeenUnderItsNewController() {
        board();
        addCard("Faldorn, Dread Wolf Herald", p);
        addCardToZone("Plains", opp, ZoneType.Exile);

        oblivionSowersTrigger();
        assertEquals("the Sower's controller took the exiled Plains", 1, plainsOn(p));
        assertEquals("the Sower spell and Faldorn's trigger", 2, game.getStack().size());
        game.getStack().resolveStack();

        assertEquals("Faldorn's Wolf", 1, countCardsWithName(game, "Wolf Token"));
    }
}
