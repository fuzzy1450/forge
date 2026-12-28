package forge.ai;

import static org.testng.AssertJUnit.assertEquals;
import static org.testng.AssertJUnit.assertFalse;
import static org.testng.AssertJUnit.assertNull;
import static org.testng.AssertJUnit.assertTrue;

import java.util.List;

import org.testng.annotations.Test;

import forge.ai.AiCardMemory.MemorySet;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CounterEnumType;
import forge.game.keyword.Keyword;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Station ("Tap another untapped creature you control: put charge counters equal to its power on this Spacecraft"):
 * the AI never taps a creature of power 0 or less for it, and when no other creature is left to tap the cost cannot
 * be paid. ComputerUtil.chooseTapType counted its candidates first and dropped the powerless ones afterwards, so with
 * only powerless candidates it read the first of an empty list and the game ended with an IndexOutOfBoundsException
 * ("Index 0 out of bounds for length 0"). Three live games ended so. In each the AI's one creature with power was a
 * mana source that the test payment of another card in hand had just set aside (AiCardMemory's PAYS_TAP_COST, which
 * the payment of a cost leaves out), and a 0/1 token was the only candidate left: Murf beside Xenobotanist under
 * U.S.S. Excelsior, a Plant token beside Fanatic of Rhonas under U.S.S. Voyager. Today the play that is made has a test
 * payment of its own first, so another card's sets nothing aside for it.
 */
public class StationCostAiTest extends AITest {
    private Game game;
    private Player ai;
    private Card ship;
    private Card dork;
    private Card slug;
    private SpellAbility station;

    /** U.S.S. Excelsior with no counters, Xenobotanist (1/3, taps for mana) and Murf (0/1), all untapped, in the AI's first main phase. */
    private void board() {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        ship = addCard("U.S.S. Excelsior, Cutting Edge", ai);
        dork = addCard("Xenobotanist", ai);
        dork.setSickness(false);
        slug = addToken("murf", ai);
        game.getAction().checkStateEffects(true);
        station = null;
        for (final SpellAbility sa : ship.getSpellAbilities()) {
            if (sa.isKeyword(Keyword.STATION)) {
                station = sa;
            }
        }
        assertTrue("the Spacecraft has its Station ability", station != null);
        station.setActivatingPlayer(ai);
        assertEquals("Murf has no power", 0, slug.getNetPower());
        assertEquals(1, dork.getNetPower());
    }

    private static CardCollection only(final Card c) {
        final CardCollection one = new CardCollection();
        one.add(c);
        return one;
    }

    // --- the chooser itself ---

    @Test
    public void withOnlyAPowerlessCreatureLeftThereIsNothingToTap() {
        board();

        assertNull(ComputerUtil.chooseTapType(ai, "Creature.Other", ship, false, 1, only(dork), station));
    }

    /** A guard, green before the change too. */
    @Test
    public void theCreatureWithPowerIsChosenAndNeverThePowerlessOne() {
        board();

        final CardCollection chosen = ComputerUtil.chooseTapType(ai, "Creature.Other", ship, false, 1, new CardCollection(), station);

        assertEquals(1, chosen.size());
        assertEquals(dork, chosen.get(0));
    }

    /** A guard, green before the change too: with one creature set aside, another one with power is still chosen. */
    @Test
    public void withTheManaCreatureSetAsideAnotherCreatureWithPowerIsChosen() {
        board();
        final Card bears = addCard("Grizzly Bears", ai);

        final CardCollection chosen = ComputerUtil.chooseTapType(ai, "Creature.Other", ship, false, 1, only(dork), station);

        assertEquals(1, chosen.size());
        assertEquals(bears, chosen.get(0));
    }

    @Test
    public void theCostCheckSaysNoWhenTheOnlyCreatureWithPowerIsSetAside() {
        board();

        assertFalse(ComputerUtilCost.checkTapTypeCost(ai, station.getPayCosts(), ship, station, List.of(dork)));
    }

    // --- the payment, as the live games made it ---

    // The live chain (ComputerUtil.handlePlayingSpellAbility, CostPayment.payComputerCosts, AiCostDecision.visit,
    // chooseTapType): only a creature without power is left to tap.
    @Test
    public void thePaymentIsRefusedWhenTheOnlyCreatureWithPowerIsTapped() {
        board();
        dork.setTapped(true);

        final boolean played = ComputerUtil.handlePlayingSpellAbility(ai, station, null);

        assertFalse("nothing to tap but Murf: the Station ability is not activated", played);
        assertEquals(0, ship.getCounters(CounterEnumType.CHARGE));
        assertFalse(slug.isTapped());
        assertTrue("nothing went on the stack", game.getStack().isEmpty());
        assertFalse("and the stack is not left frozen", game.getStack().isFrozen());
    }

    // The test payment of another card in hand has set the mana creature aside, as the loop that gathers the AI's
    // candidate plays leaves it, and then the Station ability is the play that is made.
    @Test
    public void whatAnotherCardsTestPaymentSetAsideCanBeTapped() {
        board();
        addCard("Forest", ai);
        addCard("Plains", ai);
        final SpellAbility armodon = addCardToZone("Trained Armodon", ai, ZoneType.Hand).getFirstSpellAbility();
        armodon.setActivatingPlayer(ai);
        assertTrue("{1}{G}{G} from the Forest, the Plains and Xenobotanist", ComputerUtilCost.canPayCost(armodon, ai, false));
        assertTrue("that test payment set Xenobotanist aside", AiCardMemory.isRememberedCard(ai, dork, MemorySet.PAYS_TAP_COST));

        assertTrue("Trained Armodon is not the play that is made", ComputerUtil.handlePlayingSpellAbility(ai, station, null));
        game.getStack().resolveStack();

        assertTrue(dork.isTapped());
        assertFalse(slug.isTapped());
        assertEquals(1, ship.getCounters(CounterEnumType.CHARGE));
    }

    /** A guard, green before the change too: with nothing set aside, Station taps Xenobotanist for one counter. */
    @Test
    public void stationTapsTheCreatureWithPowerForThatManyCounters() {
        board();

        assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, station, null));
        game.getStack().resolveStack();

        assertTrue(dork.isTapped());
        assertFalse(slug.isTapped());
        assertEquals("Xenobotanist's power", 1, ship.getCounters(CounterEnumType.CHARGE));
    }
}
