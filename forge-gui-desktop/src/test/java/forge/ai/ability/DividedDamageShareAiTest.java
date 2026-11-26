package forge.ai.ability;

import static org.testng.AssertJUnit.assertEquals;
import static org.testng.AssertJUnit.assertTrue;

import java.util.List;

import org.testng.annotations.Test;

import com.google.common.collect.Lists;

import forge.ai.AITest;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.ability.AbilityFactory;
import forge.game.ability.AbilityUtils;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Damage "divided as you choose" among targets that may be creatures and players (Inferno Titan): every target the AI
 * chooses has a share of the damage. The AI counts a creature that is sacrificed when it becomes a target
 * (SVar:Targeting:Dies, Departed Deckhand) as one the damage kills, whatever the damage, and made it a target also
 * when the damage left was less than its toughness; it then gave it no share at all, and the ability ended the game on
 * resolution with a NullPointerException (DamageDealEffect.resolve: getDividedValue of that target is null). Two live
 * games ended so: Inferno Titan's three damage against Captain Lannery Storm (two of it) and Departed Deckhand.
 * Such a target now takes the damage that is left.
 */
public class DividedDamageShareAiTest extends AITest {
    private Game game;
    private Player p;
    private Player opp;

    private void board() {
        game = initAndCreateGame();
        p = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
    }

    /** Inferno Titan enters p's battlefield from the hand, and its trigger is put on the stack with the AI's targets. */
    private SpellAbility titanEnters() {
        game.getAction().moveToPlay(addCardToZone("Inferno Titan", p, ZoneType.Hand), null, null);
        game.getAction().checkStateEffects(true);
        game.getStack().addAllTriggeredAbilitiesToStack();
        assertEquals("the Titan's trigger is on the stack", 1, game.getStack().size());
        return game.getStack().peekAbility();
    }

    private static List<Card> targetCards(final SpellAbility sa) {
        return Lists.newArrayList(sa.getTargets().getTargetCards());
    }

    // The live games' board (3809416 and 3812523 on engine 2.0.15+71ae1d774df): two of the three damage kill Captain
    // Lannery Storm, and with one left the AI still targets Departed Deckhand, a 2/2 with SVar:Targeting:Dies.
    @Test
    public void infernoTitansTriggerResolvesWithAShareForTheDeckhand() {
        board();
        final Card storm = addCard("Captain Lannery Storm", opp);
        final Card deckhand = addCard("Departed Deckhand", opp);

        final SpellAbility trigger = titanEnters();
        assertEquals("the targets of the live games", List.of(storm, deckhand), targetCards(trigger));

        game.getStack().resolveStack();
        game.getAction().checkStateEffects(true);

        assertTrue("two damage kill the 2/2 Storm", opp.getZone(ZoneType.Graveyard).contains(storm));
        assertTrue("an ability's target is not sacrificed: the Deckhand stays", opp.getZone(ZoneType.Battlefield).contains(deckhand));
        assertEquals("the damage that was left", 1, deckhand.getDamage());
        assertEquals("none of it reached the player", 20, opp.getLife());
    }

    // The branch alone: one damage to divide, and the only creature the AI will aim at is the Deckhand, which that one
    // damage cannot kill.
    @Test
    public void aTargetTheDamageLeftCannotKillTakesWhatIsLeft() {
        board();
        final Card deckhand = addCard("Departed Deckhand", opp);
        final SpellAbility one = AbilityFactory.getAbility(
                "DB$ DealDamage | ValidTgts$ Any | NumDmg$ 1 | TargetMin$ 1 | TargetMax$ 3 | DividedAsYouChoose$ 1",
                addCard("Grizzly Bears", p));
        one.setActivatingPlayer(p);

        ((PlayerControllerAi) p.getController()).getAi().doTrigger(one, true);

        assertEquals(List.of(deckhand), targetCards(one));
        assertEquals("its share is the one damage there is", Integer.valueOf(1), one.getDividedValue(deckhand));

        AbilityUtils.resolve(one);
        assertEquals(1, deckhand.getDamage());
    }

    // The last resort of a trigger that must have a target: no creature the damage kills and a player who cannot be
    // targeted (Leyline of Sanctity). The AI then takes an opposing permanent as it comes, and that target has a share
    // as well: all the damage.
    @Test
    public void theLastResortTargetOfATriggerTakesAllTheDamage() {
        board();
        addCard("Leyline of Sanctity", opp);
        final Card wurm = addCard("Craw Wurm", opp);

        final SpellAbility trigger = titanEnters();
        assertEquals(List.of(wurm), targetCards(trigger));
        assertEquals("the Wurm alone is targeted", 1, trigger.getTargets().size());
        assertEquals(Integer.valueOf(3), trigger.getDividedValue(wurm));

        game.getStack().resolveStack();
        game.getAction().checkStateEffects(true);

        assertEquals("three damage on the 6/4", 3, wurm.getDamage());
        assertEquals(20, opp.getLife());
    }

    // The last resort for an ability that needs two targets: each of the two has a share, the first all the damage
    // and the second none (a share of 0 deals nothing; no share at all ended the game).
    @Test
    public void everyLastResortTargetHasAShare() {
        board();
        addCard("Leyline of Sanctity", opp);
        final Card first = addCard("Craw Wurm", opp);
        final Card second = addCard("Craw Wurm", opp);
        game.getAction().checkStateEffects(true);
        final SpellAbility three = AbilityFactory.getAbility(
                "DB$ DealDamage | ValidTgts$ Any | NumDmg$ 3 | TargetMin$ 2 | TargetMax$ 3 | DividedAsYouChoose$ 3",
                addCard("Grizzly Bears", p));
        three.setActivatingPlayer(p);

        ((PlayerControllerAi) p.getController()).getAi().doTrigger(three, true);

        assertEquals(List.of(first, second), targetCards(three));
        assertEquals(Integer.valueOf(3), three.getDividedValue(first));
        assertEquals(Integer.valueOf(0), three.getDividedValue(second));

        AbilityUtils.resolve(three);
        assertEquals(3, first.getDamage());
        assertEquals(0, second.getDamage());
    }

    // A guard, green before the change too: a target the damage does kill takes exactly what kills it, and what is left
    // goes on. Three damage, two creatures of toughness 2 with nothing special: one dies, the other is not touched (one
    // damage would not kill it), and the last damage goes to the player.
    @Test
    public void aTargetTheDamageKillsTakesOnlyWhatKillsIt() {
        board();
        final Card storm = addCard("Captain Lannery Storm", opp);
        final Card bears = addCard("Grizzly Bears", opp);

        final SpellAbility trigger = titanEnters();
        assertEquals("one creature and the player", 1, targetCards(trigger).size());
        final Card killed = targetCards(trigger).get(0);
        final Card spared = killed == storm ? bears : storm;
        assertEquals(Integer.valueOf(2), trigger.getDividedValue(killed));
        assertEquals(Integer.valueOf(1), trigger.getDividedValue(opp));

        game.getStack().resolveStack();
        game.getAction().checkStateEffects(true);

        assertTrue(opp.getZone(ZoneType.Graveyard).contains(killed));
        assertTrue(opp.getZone(ZoneType.Battlefield).contains(spared));
        assertEquals(0, spared.getDamage());
        assertEquals("the Titan's own controller takes none", 20, p.getLife());
        assertEquals(19, opp.getLife());
    }
}
