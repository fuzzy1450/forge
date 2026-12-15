package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertSame;
import static org.testng.Assert.assertTrue;

import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import forge.ai.ComputerUtil;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * A Mount keeps the creatures that saddled it this turn, and a Vehicle those that crewed it. In a copy of the game the
 * copied permanent has lists of its own, of the copy's cards: saddling or crewing it there leaves the original alone.
 */
public class GameCopierCrewSaddleTest extends FlatMcTestBase {
    @BeforeMethod
    public void firstMainPhase() {
        setUpGame();
        at(PhaseType.MAIN1, ai);
    }

    @Test
    public void saddlingInACopyLeavesTheRealMountsListAlone() {
        final Card mount = ready("Bridled Bighorn");
        ready("Hill Giant");
        ready("Grizzly Bears");
        play(ai, abilityOf(mount, Keyword.SADDLE));
        assertEquals(mount.getSaddledByThisTurn().size(), 1, "the creatures that saddled it in the game");
        final Card saddler = mount.getSaddledByThisTurn().get(0);

        final Game copy = new GameCopier(game).makeCopy();
        final Card copied = copy.findById(mount.getId());
        play(copy.getPlayer(ai.getId()), abilityOf(copied, Keyword.SADDLE));

        assertEquals(mount.getSaddledByThisTurn().size(), 1, "the real Mount's list: " + mount.getSaddledByThisTurn());
        assertSame(mount.getSaddledByThisTurn().get(0), saddler);
        assertCardsOf(copy, copied.getSaddledByThisTurn(), 2);
    }

    /** setCrewedByThisTurn makes the copy a list of its own whatever it is handed, so the real Vehicle's list stays as
     *  it was; the cards in the copy's list are what must be the copy's. */
    @Test
    public void crewingInACopyListsOnlyTheCopysCreatures() {
        final Card copter = ready("Smuggler's Copter");
        ready("Hill Giant");
        ready("Grizzly Bears");
        play(ai, abilityOf(copter, Keyword.CREW));
        assertEquals(copter.getCrewedByThisTurn().size(), 1, "the creatures that crewed it in the game");
        final Card crew = copter.getCrewedByThisTurn().get(0);

        final Game copy = new GameCopier(game).makeCopy();
        final Card copied = copy.findById(copter.getId());
        play(copy.getPlayer(ai.getId()), abilityOf(copied, Keyword.CREW));

        assertEquals(copter.getCrewedByThisTurn().size(), 1, "the real Vehicle's list: "
                + copter.getCrewedByThisTurn());
        assertSame(copter.getCrewedByThisTurn().get(0), crew);
        assertCardsOf(copy, copied.getCrewedByThisTurn(), 2);
    }

    /** A token that crewed the Vehicle and has left the game since has no copy: the copy's list leaves it out. */
    @Test
    public void aCreatureThatCrewedAndLeftTheGameIsLeftOutOfTheCopy() {
        final Card copter = ready("Smuggler's Copter");
        final Card soldier = addToken("w_1_1_soldier", ai);
        play(ai, abilityOf(copter, Keyword.CREW));
        soldier.getZone().remove(soldier);

        final Game copy = new GameCopier(game).makeCopy();

        assertCardsOf(copy, copy.findById(copter.getId()).getCrewedByThisTurn(), 0);
        assertEquals(copter.getCrewedByThisTurn().size(), 1, "the creatures that crewed it in the game");
    }

    private Card ready(final String name) {
        final Card c = put(name, ai, ZoneType.Battlefield);
        c.setSickness(false);
        return c;
    }

    private static SpellAbility abilityOf(final Card c, final Keyword keyword) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isKeyword(keyword)) {
                return sa;
            }
        }
        throw new AssertionError(c + " has no " + keyword + " ability");
    }

    /** The player activates the ability as the AI does, its cost paid, and it resolves. */
    private static void play(final Player p, final SpellAbility sa) {
        sa.setActivatingPlayer(p);
        assertTrue(ComputerUtil.handlePlayingSpellAbility(p, sa, null), sa + " is paid for");
        p.getGame().getStack().resolveStack();
    }

    /** The copy's list holds {@code n} cards, each of the copy. */
    private static void assertCardsOf(final Game copy, final CardCollectionView cards, final int n) {
        assertEquals(cards.size(), n, "the copy's list: " + cards);
        for (final Card c : cards) {
            assertSame(c.getGame(), copy, c + " in the copy's list");
        }
    }
}
