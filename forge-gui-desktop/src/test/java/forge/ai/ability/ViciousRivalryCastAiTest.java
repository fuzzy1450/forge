package forge.ai.ability;

import java.lang.reflect.Method;

import forge.ai.AITest;
import forge.ai.AiAbilityDecision;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.AiProfileUtil;
import forge.ai.AiProps;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.cost.CostPart;
import forge.game.cost.CostPayLife;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Vicious Rivalry (dead-card batch 6, row 21). "As an additional cost to cast this spell, pay X life. Destroy all
 * artifacts and creatures with mana value X or less." The stock DestroyAllAi.doMassRemovalLogic sized the life X with
 * setMaxXValue (the whole life total), judged a sweep of every artifact and creature, and every approval then met
 * willPayCosts' checkLifeCost (life - X < 4): never cast in 16,812 holds. DestroyAllAi.checkApiLogic now routes the card
 * by name to SpecialCardAi.ViciousRivalry, which picks X among the mana values of the opposing artifacts and creatures
 * that would die (Toxic Deluge's rule with a destroy), RNG-free, X null on every decline; AiController.canPlayAndPayFor
 * drops a stale X before canPlayFromHost checks the life cost against it. The seat plays the Default profile, as the
 * stored games do. Three methods are red before the fix (castsAtTheSmallestKillingX, wipesTokensForNoLife,
 * aStaleXDoesNotBlockTheCast); the others are guards on the decision and a pin of the script's shape.
 */
public class ViciousRivalryCastAiTest extends AITest {

    private static final String CARD = "Vicious Rivalry";

    @Test
    public void castsAtTheSmallestKillingX() {
        // red before the fix: the stock path refused the board, or approved it at X = 20 and met checkLifeCost
        Player ai = setup(20);
        Player opponent = opponent(ai);
        addCards("Grizzly Bears", 3, opponent);
        addCard("Craw Wurm", ai);
        SpellAbility cast = spell(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(cast));
        AssertJUnit.assertEquals(Integer.valueOf(2), cast.getXManaCostPaid());
    }

    @Test
    public void wipesTokensForNoLife() {
        // red before the fix: five 2/1 tokens of mana value 0 die for X = 0, our Craw Wurm survives
        Player ai = setup(20);
        Player opponent = opponent(ai);
        addTokens("r_2_1_klingon_warrior_haste", 5, opponent);
        addCard("Craw Wurm", ai);
        SpellAbility cast = spell(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(cast));
        AssertJUnit.assertEquals(Integer.valueOf(0), cast.getXManaCostPaid());
    }

    @Test
    public void declinesWhenOurSideLosesMore() {
        // a guard on the decision: one Grizzly Bears of theirs against three Watchwolf of ours at X = 2
        Player ai = setup(20);
        Player opponent = opponent(ai);
        addCard("Grizzly Bears", opponent);
        addCards("Watchwolf", 3, ai);
        SpellAbility cast = spell(ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(cast));
        AssertJUnit.assertNull("a decline left an X behind", cast.getXManaCostPaid());
    }

    @Test
    public void declinesBelowTheLifeFloor() {
        // a guard on the decision: at life 7, X = 4 for two Hill Giants leaves 3, under the floor of 4
        Player ai = setup(7);
        Player opponent = opponent(ai);
        addCards("Hill Giant", 2, opponent);
        SpellAbility cast = spell(ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(cast));
        AssertJUnit.assertNull("a decline left an X behind", cast.getXManaCostPaid());
    }

    @Test
    public void declinesWhenSurvivingAttackersBreachTheFloor() {
        // a guard on floor (e): X = 2 kills three Grizzly Bears, but Darksteel Colossus (indestructible, no candidate X)
        // survives with 11 power: at life 12, 12 - 2 - 11 = -1 is under the floor of 4; at life 20, 20 - 2 - 11 = 7 clears it
        Player ai = setup(12);
        Player opponent = opponent(ai);
        addCards("Grizzly Bears", 3, opponent);
        addCard("Darksteel Colossus", opponent);
        AssertJUnit.assertTrue("the floor is not 4",
                AiProfileUtil.getIntProperty(ai, AiProps.AI_IN_DANGER_MAX_THRESHOLD) <= 4);
        SpellAbility cast = spell(ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(cast));
        AssertJUnit.assertNull("a decline left an X behind", cast.getXManaCostPaid());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, SpecialCardAi.ViciousRivalry.consider(ai, cast).decision());
        AssertJUnit.assertNull("a decline left an X behind", cast.getXManaCostPaid());
        ai.setLife(20, null);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, SpecialCardAi.ViciousRivalry.consider(ai, cast).decision());
        AssertJUnit.assertEquals(Integer.valueOf(2), cast.getXManaCostPaid());
    }

    @Test
    public void declinesWhenTheKillsCarryShieldCounters() {
        // a guard on destroyed(): test 1's board with a shield counter on each Grizzly Bears, so nothing of theirs dies
        Player ai = setup(20);
        Player opponent = opponent(ai);
        for (Card bears : addCards("Grizzly Bears", 3, opponent)) {
            bears.setCounters(CounterEnumType.SHIELD, 1);
        }
        addCard("Craw Wurm", ai);
        SpellAbility cast = spell(ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(cast));
        AssertJUnit.assertNull("a decline left an X behind", cast.getXManaCostPaid());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, SpecialCardAi.ViciousRivalry.consider(ai, cast).decision());
        AssertJUnit.assertNull("a decline left an X behind", cast.getXManaCostPaid());
    }

    @Test
    public void declinesOnANonEmptyStack() {
        // a Play effect's cast happens with its trigger still on the stack: the rule declines there, X null
        Player ai = setup(20);
        Player opponent = opponent(ai);
        addCards("Grizzly Bears", 3, opponent);
        addCard("Craw Wurm", ai);
        SpellAbility theirs = addCardToZone("Grizzly Bears", opponent, ZoneType.Hand).getFirstSpellAbility();
        theirs.setActivatingPlayer(opponent);
        ai.getGame().getStack().add(theirs);
        AssertJUnit.assertFalse(ai.getGame().getStack().isEmpty());
        SpellAbility cast = spell(ai);
        AiAbilityDecision decision = SpecialCardAi.ViciousRivalry.consider(ai, cast);
        AssertJUnit.assertEquals(AiPlayDecision.StackNotEmpty, decision.decision());
        AssertJUnit.assertNull("a decline left an X behind", cast.getXManaCostPaid());
    }

    @Test
    public void considerDrawsNothing() {
        // the approval of test 1's board draws no random number
        Player ai = setup(20);
        Player opponent = opponent(ai);
        addCards("Grizzly Bears", 3, opponent);
        addCard("Craw Wurm", ai);
        SpellAbility cast = spell(ai);
        long before = MyRandom.callCount();
        AiAbilityDecision decision = SpecialCardAi.ViciousRivalry.consider(ai, cast);
        AssertJUnit.assertEquals("consider drew", before, MyRandom.callCount());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, decision.decision());
    }

    @Test
    public void aStaleXDoesNotBlockTheCast() throws ReflectiveOperationException {
        // red before the fix: an X of 25 left by an earlier evaluation made canPlayFromHost refuse the life cost
        Player ai = setup(20);
        Player opponent = opponent(ai);
        addCards("Grizzly Bears", 3, opponent);
        addCard("Craw Wurm", ai);
        SpellAbility cast = spell(ai);
        cast.setXManaCostPaid(25);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, cast));
    }

    @Test
    public void theScriptKeepsItsShape() {
        // the lines the rule reads: an upstream rewrite of the script fails here, by name
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        Card card = createCard(CARD, p);
        SpellAbility sa = card.getFirstSpellAbility();
        AssertJUnit.assertEquals(ApiType.DestroyAll, sa.getApi());
        AssertJUnit.assertEquals("Artifact.cmcLEX,Creature.cmcLEX", sa.getParam("ValidCards"));
        CostPayLife payLife = null;
        for (CostPart part : sa.getPayCosts().getCostParts()) {
            if (part instanceof CostPayLife) {
                payLife = (CostPayLife) part;
            }
        }
        AssertJUnit.assertNotNull("no PayLife cost", payLife);
        AssertJUnit.assertEquals("X", payLife.getAmount());
        AssertJUnit.assertEquals("Count$xPaid", card.getSVar("X"));
    }

    // ai: player 1 on the Default profile in its own Main 2 at `life`, two Swamps and two Forests untapped, Vicious
    // Rivalry in hand
    private Player setup(int life) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCards("Swamp", 2, ai);
        addCards("Forest", 2, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        ai.setLife(life, null);
        moveToMain2(game, ai);
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    private static SpellAbility spell(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                SpellAbility sa = c.getFirstSpellAbility();
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no " + CARD + " in hand");
        return null;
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
