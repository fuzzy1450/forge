package forge.game.combat;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.AITest;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardCopyService;
import forge.game.player.Player;

/**
 * T2A of the exact round (speedup plan 2026-11-29): {@link Combat#saveLKI} skips its second scan of the live band map
 * when the first scan already found the attacker's band there. The new path and the old one
 * ({@link Combat#saveLKIScanned}) must give the same answer for every kind of card: an attacker in the live map (the
 * skipped case), a blocker, a card not in combat, an attacker removed from combat whose band now comes from lkiCache
 * (the case that still scans), and an attacker in a band past FCollection's lazy hash threshold. The board changes
 * between rounds of calls.
 *
 * <p>The combat is never set on the game, so {@link CardCopyService#getLKICopy} makes plain copies and calls no
 * saveLKI of its own.
 */
public class CombatSaveLkiExactTest extends AITest {

    private Game game;
    private Player ai;
    private Player opp;

    private Card creature(final Player owner) {
        final Card c = addCard("Grizzly Bears", owner);
        c.setSickness(false);
        return c;
    }

    /** Both paths on one LKI copy of {@code c}: the new path first, then the old one, then the new one again. */
    private void agree(final Combat combat, final Card c, final String what) {
        final Card lki = CardCopyService.getLKICopy(c);
        final CombatLki fresh = combat.saveLKI(lki);
        final CombatLki old = combat.saveLKIScanned(lki);
        final CombatLki again = combat.saveLKI(lki);
        same(what + " (new, old)", fresh, old);
        same(what + " (old, new again)", old, again);
    }

    private static void same(final String what, final CombatLki a, final CombatLki b) {
        if (a == null || b == null) {
            AssertJUnit.assertTrue(what + ": one is null, the other not", a == null && b == null);
            return;
        }
        AssertJUnit.assertEquals(what + ": isAttacker", a.isAttacker, b.isAttacker);
        final Iterator<AttackingBand> x = a.relatedBands.iterator();
        final Iterator<AttackingBand> y = b.relatedBands.iterator();
        while (x.hasNext() && y.hasNext()) {
            AssertJUnit.assertSame(what + ": related band", x.next(), y.next());
        }
        AssertJUnit.assertFalse(what + ": related bands differ in length", x.hasNext() || y.hasNext());
    }

    @Test
    public void newPathMatchesOldPath() {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);

        final Card attacker = creature(ai);
        final Card second = creature(ai);
        final Card blocker = creature(opp);
        final Card idle = creature(opp);

        final Combat combat = new Combat(ai);
        combat.addAttacker(attacker, opp);
        combat.addAttacker(second, opp);
        combat.addBlocker(attacker, blocker);

        // round 1: an attacker in the live map (the skipped scan), a blocker, a card not in combat
        agree(combat, attacker, "attacker");
        agree(combat, second, "second attacker");
        agree(combat, blocker, "blocker");
        agree(combat, idle, "card not in combat");
        AssertJUnit.assertNotNull("an attacker in the live map is saved", combat.saveLKI(CardCopyService.getLKICopy(attacker)));

        // round 2, the board changed: the attacker leaves combat, so its band now comes from lkiCache (still scanned)
        combat.removeFromCombat(attacker);
        agree(combat, attacker, "attacker removed from combat");
        AssertJUnit.assertNull("a band read from lkiCache alone is not saved",
                combat.saveLKI(CardCopyService.getLKICopy(attacker)));
        agree(combat, second, "second attacker after the change");
        agree(combat, blocker, "blocker after the change");

        // round 3: the idle creature now attacks, and a band grows past FCollection's lazy hash threshold (64)
        combat.addAttacker(idle, opp);
        agree(combat, idle, "new attacker");
        final List<Card> band = new ArrayList<>();
        for (int i = 0; i < 70; i++) {
            band.add(creature(ai));
        }
        combat.addAttacker(band.get(0), opp);
        final AttackingBand big = combat.getBandOfAttacker(band.get(0));
        for (int i = 1; i < band.size(); i++) {
            combat.addAttacker(band.get(i), opp, big);
        }
        AssertJUnit.assertEquals(70, big.getAttackers().size());
        agree(combat, band.get(0), "first of a big band");
        agree(combat, band.get(69), "last of a big band");
        agree(combat, second, "second attacker beside a big band");
    }
}
