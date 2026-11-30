package forge.ai;

import java.util.HashMap;
import java.util.Map;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.card.ColorSet;
import forge.card.MagicColor;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerHandler;
import forge.game.zone.ZoneType;

/**
 * PlayerControllerAi.chooseColor tests its cheap host test (is the mana source the AI's big mana source, a Gilded
 * Lotus?) before upstream's FlickerLoopPlan.flickerColor scan (merge plan 2026-11-29 H5, skeptic UPS-5): the colour
 * chosen is the same with and without a Lotus-like host on the board, the Lotus itself still makes the flicker's
 * colour, and the battlefield scan is not made at all when the mana comes from another source.
 */
public class ChooseColorHostFirstTest extends AITest {
    private Game game;
    private Player ai;

    private void setUp() {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        for (int i = 0; i < 10; i++) {
            addCardToZone("Plains", ai, ZoneType.Library);
            addCardToZone("Plains", game.getPlayers().get(0), ZoneType.Library);
        }
        addCardToZone("Counterspell", ai, ZoneType.Hand);
        addCardToZone("Lightning Bolt", ai, ZoneType.Hand);
    }

    private SpellAbility manaOf(final Card c) {
        for (final SpellAbility sa : c.getManaAbilities()) {
            if (sa.getApi() == ApiType.Mana) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        throw new AssertionError("no mana ability on " + c);
    }

    private byte choose(final Card source) {
        return ((PlayerControllerAi) ai.getController()).chooseColor("", manaOf(source), ColorSet.fromMask(31));
    }

    /** A Deadeye Navigator paired with a Deceiver Exarch: the loop that untaps the Lotus for {1}{U} a round. */
    private void navigatorAndExarch() {
        final Card nav = addCardToZone("Deadeye Navigator", ai, ZoneType.Battlefield);
        final Card exarch = addCardToZone("Deceiver Exarch", ai, ZoneType.Battlefield);
        nav.setPairedWith(exarch);
        exarch.setPairedWith(nav);
        game.getAction().checkStateEffects(true);
    }

    @Test(timeOut = 120000)
    public void anotherSourcesColourIsTheSameWithAndWithoutTheLotusLoop() {
        setUp();
        final Card lantern = addCardToZone("Chromatic Lantern", ai, ZoneType.Battlefield);
        final byte alone = choose(lantern);
        addCardToZone("Gilded Lotus", ai, ZoneType.Battlefield);
        navigatorAndExarch();
        AssertJUnit.assertEquals("the Lantern is not the Lotus: the flicker's colour is not its business", alone, choose(lantern));
    }

    @Test(timeOut = 120000)
    public void theLotusStillMakesTheFlickersColour() {
        setUp();
        final Card lotus = addCardToZone("Gilded Lotus", ai, ZoneType.Battlefield);
        navigatorAndExarch();
        AssertJUnit.assertEquals("{1}{U} of the Navigator: blue", MagicColor.BLUE, choose(lotus));
    }

    @Test(timeOut = 120000)
    public void theFlickerScanIsNotMadeForAnotherSource() {
        setUp();
        final Card lantern = addCardToZone("Chromatic Lantern", ai, ZoneType.Battlefield);
        addCardToZone("Gilded Lotus", ai, ZoneType.Battlefield);
        final Card bear = addCardToZone("Grizzly Bears", ai, ZoneType.Battlefield);
        // an enters trigger whose ability is built only when first asked for (parsed with no SVar holder): the scan's
        // untapsAPermanent asks for it, so its ability is there afterwards exactly when the scan was made
        final Map<String, String> params = new HashMap<>();
        params.put("Mode", "ChangesZone");
        params.put("Destination", "Battlefield");
        params.put("ValidCard", "Card.Self");
        params.put("Execute", "TrigUntap");
        final Trigger t = TriggerHandler.parseTrigger(params, bear, false, null);
        t.setSVar("TrigUntap", "DB$ Untap | ValidTgts$ Artifact");
        bear.addTrigger(t);
        AssertJUnit.assertNull("not built yet", t.getOverridingAbility());
        choose(lantern);
        AssertJUnit.assertNull("the Lantern failed the host test: flickerColor was not computed", t.getOverridingAbility());
        choose(bear.getController().getCardsIn(ZoneType.Battlefield).stream()
                .filter(c -> c.getName().equals("Gilded Lotus")).findFirst().get());
        AssertJUnit.assertNotNull("the Lotus passed it: the scan was made and built the ability", t.getOverridingAbility());
    }
}
