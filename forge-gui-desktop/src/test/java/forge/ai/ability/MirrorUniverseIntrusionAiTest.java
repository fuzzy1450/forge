package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;

import com.google.common.collect.Lists;

import forge.ai.AITest;
import forge.ai.AiAbilityDecision;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilAbility;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.GameActionUtil;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.player.Player;
import forge.game.spellability.OptionalCost;
import forge.game.spellability.OptionalCostValue;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Mirror Universe Intrusion (dead-card batch 5, row 20). Both variants carry both halves of the script; the kicker only
 * moves the target counts (plain: one opposing creature, no player; kicked: no creature, one opponent). The inherited
 * SpellAbilityAi.chkDrawback refused the "for each creature target opponent controls" sub in both (CantPlayAi, the
 * sub uses targeting and the opponent is a candidate), so canPlaySa vetoed every cast. The fix: CopyPermanentAi's
 * chkDrawback answers the sub through SpecialCardAi.MirrorUniverseIntrusion.considerPlayerCopy (plain: no target;
 * kicked: Clone Legion's player pick), its doTriggerNoCost picks and screens the plain copy (Clone Legion's base-P/T
 * value, legend rule and harmful self-ETB screens, a floor of a vanilla nontoken 3/3), and its chooseOptionalCosts drops
 * a kick Clone Legion's floors would refuse, so the plain cast is the one variant offered. Every decision draws no
 * random number. The guards (Here Comes a New Hero!'s sub, Echocasting Symposium's sub, Rite of Replication's kicker)
 * are green before the fix and after.
 */
public class MirrorUniverseIntrusionAiTest extends AITest {

    private static final String CARD = "Mirror Universe Intrusion";

    @Test
    public void castsThePlainCopyOfTheirBestCreature() {
        // red before the fix: the sub's inherited chkDrawback answered CantPlayAi
        Player ai = setup(3);
        Card angel = addCard("Serra Angel", opponent(ai));
        addCard("Grizzly Bears", opponent(ai));
        SpellAbility sa = spell(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, withSubs(ai, sa).decision());
        AssertJUnit.assertSame(angel, sa.getTargets().getFirstTargetedCard());
        AssertJUnit.assertTrue("the plain sub took a target", sa.getSubAbility().getTargets().isEmpty());
    }

    @Test
    public void refusesTheCopyOfAOneOne() {
        Player ai = setup(3);
        addCard("Llanowar Elves", opponent(ai));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, withSubs(ai, spell(ai)).decision());
    }

    @Test
    public void kicksIntoAWideBoard() throws ReflectiveOperationException {
        // red before the fix: the kicked ability was offered and its sub refused (CantPlayAi)
        Player ai = setup(9);
        Player opp = opponent(ai);
        addCard("Serra Angel", opp);
        addCard("Air Elemental", opp);
        addCard("Hill Giant", opp);
        SpellAbility kicked = offered(ai);
        AssertJUnit.assertTrue("the kick was dropped", kicked.isKicked());
        AssertJUnit.assertEquals(0, kicked.getMaxTargets());
        AssertJUnit.assertEquals(1, kicked.getSubAbility().getMaxTargets());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, withSubs(ai, kicked).decision());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, kicked));
        AssertJUnit.assertTrue("the kicked root took a target", kicked.getTargets().isEmpty());
        AssertJUnit.assertSame(opp, kicked.getSubAbility().getTargets().getFirstTargetedPlayer());
    }

    @Test
    public void theSubReadsTheRootsKickerForItsTargetCount() {
        // the pin of section 5.3: the plain variant's sub allows no target, the kicked one's one
        Player ai = setup(3);
        addCard("Serra Angel", opponent(ai));
        SpellAbility plain = offered(ai);
        AssertJUnit.assertFalse(plain.isKicked());
        AssertJUnit.assertEquals(1, plain.getMaxTargets());
        AssertJUnit.assertEquals(0, plain.getSubAbility().getMaxTargets());
    }

    @Test
    public void offersThePlainCastWithNineLandsAndOneCreature() throws ReflectiveOperationException {
        // red before the fix: the kicker was chosen whenever payable, and only the kicked ability was offered
        Player ai = setup(9);
        Card angel = addCard("Serra Angel", opponent(ai));
        SpellAbility sa = offered(ai);
        AssertJUnit.assertFalse("the kick was kept on a one-creature board", sa.isKicked());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, withSubs(ai, sa).decision());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertSame(angel, sa.getTargets().getFirstTargetedCard());
    }

    @Test
    public void neverCopiesPhage() throws ReflectiveOperationException {
        Player ai = setup(3);
        addCard("Phage the Untouchable", opponent(ai));
        Card giant = addCard("Hill Giant", opponent(ai));
        assertCopies(ai, giant);

        Player alone = setup(3);
        addCard("Phage the Untouchable", opponent(alone));
        assertRefuses(alone);
    }

    @Test
    public void copiesTheRealBodyNotThePumpedOne() throws ReflectiveOperationException {
        Player ai = setup(3);
        addCard("Llanowar Elves", opponent(ai)).setCounters(CounterEnumType.P1P1, 4);
        Card giant = addCard("Hill Giant", opponent(ai));
        assertCopies(ai, giant);

        Player alone = setup(3);
        addCard("Llanowar Elves", opponent(alone)).setCounters(CounterEnumType.P1P1, 4);
        assertRefuses(alone);
    }

    @Test
    public void skipsTheirLegendWhenWeHoldOurs() throws ReflectiveOperationException {
        Player ai = setup(3);
        addCard("Mr. Spock, Science Officer", ai);
        addCard("Mr. Spock, Science Officer", opponent(ai));
        Card giant = addCard("Hill Giant", opponent(ai));
        assertCopies(ai, giant);

        Player alone = setup(3);
        addCard("Mr. Spock, Science Officer", alone);
        addCard("Mr. Spock, Science Officer", opponent(alone));
        assertRefuses(alone);
    }

    @Test
    public void refusesTheCopyOfABear() throws ReflectiveOperationException {
        // pins MIN_COPY_VALUE = 190: Grizzly Bears scores 161, Trained Armodon (a vanilla 3/3 at mana value 3) 191
        AssertJUnit.assertEquals(190, handler().getField("MIN_COPY_VALUE").getInt(null));
        Player ai = setup(3);
        addCard("Grizzly Bears", opponent(ai));
        assertRefuses(ai);

        Player armodon = setup(3);
        Card body = addCard("Trained Armodon", opponent(armodon));
        assertCopies(armodon, body);
    }

    @Test
    public void keepsTheKickIntoAWideBoard() throws ReflectiveOperationException {
        Player ai = setup(9);
        Player opp = opponent(ai);
        addCard("Serra Angel", opp);
        addCard("Air Elemental", opp);
        addCard("Hill Giant", opp);
        long before = MyRandom.callCount();
        Method kickPays = handler().getMethod("kickPays", Player.class, SpellAbility.class);
        AssertJUnit.assertTrue((Boolean) kickPays.invoke(null, ai, spell(ai)));
        AssertJUnit.assertEquals("kickPays drew", before, MyRandom.callCount());
        SpellAbility sa = offered(ai);
        AssertJUnit.assertTrue(sa.isKicked());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertSame(opp, sa.getSubAbility().getTargets().getFirstTargetedPlayer());
    }

    @Test
    public void riteOfReplicationKeepsItsKicker() {
        // a name-gate guard, green before the fix and after: the only other kicker spell with an SP$ CopyPermanent root
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCards("Island", 9, ai);
        addCard("Serra Angel", game.getPlayers().get(0));
        Card rite = addCardToZone("Rite of Replication", ai, ZoneType.Hand);
        moveToMain2(game, ai);
        SpellAbility sa = rite.getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        List<OptionalCostValue> values = GameActionUtil.getOptionalCostValues(sa);
        List<OptionalCostValue> chosen = ai.getController().chooseOptionalCosts(sa, values);
        AssertJUnit.assertTrue("Rite of Replication lost its kicker",
                chosen.stream().anyMatch(c -> c.getType() == OptionalCost.Kicker1));
    }

    @Test
    public void hereComesANewHeroKeepsItsOwnBranch() {
        // a guard, green before the fix and after: the sub answers what considerCopy answers on the same board
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        addCards("Island", 6, ai);
        fillLibrary(ai, 20);
        addCard("Serra Angel", game.getPlayers().get(0));
        Card hero = addCardToZone("Here Comes a New Hero!", ai, ZoneType.Hand);
        moveToMain2(game, ai);
        SpellAbility root = hero.getFirstSpellAbility();
        root.setActivatingPlayer(ai);
        root.setXManaCostPaid(5);
        SpellAbility sub = root.getSubAbility();
        AiAbilityDecision direct = SpecialCardAi.HereComesANewHero.considerCopy(ai, sub);
        AiAbilityDecision viaHandler = SpellApiToAi.Converter.get(sub).chkDrawback(ai, sub);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, direct.decision());
        AssertJUnit.assertEquals(direct.decision(), viaHandler.decision());
    }

    @Test
    public void anotherTargetedCopySubKeepsTheInheritedRefusal() {
        // a guard, green before the fix and after: Echocasting Symposium's targeted copy sub (under a TargetOnly root)
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        addCards("Island", 6, ai);
        addCard("Serra Angel", ai);
        Card symposium = addCardToZone("Echocasting Symposium", ai, ZoneType.Hand);
        moveToMain2(game, ai);
        SpellAbility root = symposium.getFirstSpellAbility();
        root.setActivatingPlayer(ai);
        SpellAbility sub = root.getSubAbility();
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(sub) instanceof CopyPermanentAi);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi,
                SpellApiToAi.Converter.get(sub).chkDrawback(ai, sub).decision());
    }

    private void assertCopies(Player ai, Card expected) throws ReflectiveOperationException {
        SpellAbility sa = offered(ai);
        AssertJUnit.assertFalse(sa.isKicked());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, withSubs(ai, sa).decision());
        AssertJUnit.assertSame(expected, sa.getTargets().getFirstTargetedCard());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertSame(expected, sa.getTargets().getFirstTargetedCard());
    }

    private void assertRefuses(Player ai) throws ReflectiveOperationException {
        SpellAbility sa = offered(ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, withSubs(ai, sa).decision());
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertEquals("the refusal drew", before, MyRandom.callCount());
    }

    // ai: player 1 on the Default profile in its own Main 2, `lands` untapped basics (Swamps first, four at most, the
    // rest Islands), and the card in hand
    private Player setup(int lands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        int swamps = Math.min(4, Math.max(1, lands / 2));
        addCards("Swamp", swamps, ai);
        addCards("Island", lands - swamps, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    private static Card host(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                return c;
            }
        }
        AssertJUnit.fail("no " + CARD + " in hand");
        return null;
    }

    private static SpellAbility spell(Player ai) {
        SpellAbility sa = host(ai).getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        return sa;
    }

    // the one ability AiController's walk judges for the card in hand (the kicker chosen through the AI controller)
    private static SpellAbility offered(Player ai) {
        List<SpellAbility> list = ComputerUtilAbility.getOriginalAndAltCostAbilities(
                Lists.newArrayList(host(ai).getSpellAbilities()), ai);
        AssertJUnit.assertEquals("abilities offered: " + list, 1, list.size());
        return list.get(0);
    }

    // canPlayWithSubs, the call canPlaySa makes, asserted to draw no random number
    private static AiAbilityDecision withSubs(Player ai, SpellAbility sa) {
        long before = MyRandom.callCount();
        AiAbilityDecision decision = SpellApiToAi.Converter.get(sa).canPlayWithSubs(ai, sa);
        AssertJUnit.assertEquals("the decision drew", before, MyRandom.callCount());
        return decision;
    }

    // SpecialCardAi.MirrorUniverseIntrusion, read by reflection so this class compiles on the base before the fix
    private static Class<?> handler() throws ClassNotFoundException {
        return Class.forName(SpecialCardAi.class.getName() + "$MirrorUniverseIntrusion");
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    private static AiPlayDecision canPlayAndPayFor(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
