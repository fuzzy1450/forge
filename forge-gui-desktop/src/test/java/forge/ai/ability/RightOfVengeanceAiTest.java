package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;

import com.google.common.collect.Lists;

import forge.ai.AiAbilityDecision;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.AITest;
import forge.ai.ComputerUtilCard;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.combat.Combat;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Right of Vengeance (dead-card batch 5, row 50): "Until end of turn, whenever a creature deals combat damage to you,
 * destroy that creature and create a 2/1 red Klingon Warrior creature token with haste." Its SP$ Effect carries no
 * AILogic, so EffectAi.checkApiLogic drew the randomReturn roll and refused it at the no-AILogic fallthrough at every
 * consult (CantPlayAi). The fix routes the card by name, after that roll, to SpecialCardAi.RightOfVengeance, which
 * casts it in an opponent's declare-blockers step on an empty stack when a destroyable opposing attacker worth a
 * vanilla 2/2 (or 250 in all) will connect with us, real mana covers {3}{W} (G1), the combat does not kill us anyway,
 * no death drain of theirs would finish us (HellishRebuke's margin, Kokusho's own trigger included), and no creature
 * we own, stolen by them, would connect. The refusals before lifeInSeriousDanger draw nothing beyond the stock roll.
 * Red before the fix: the two casts, the white-mana CantAfford and the decision-level pick; every other method is a
 * guard, green before and after.
 */
public class RightOfVengeanceAiTest extends AITest {

    private static final String CARD = "Right of Vengeance";
    private static final int LONG = 240_000;

    private Game game;
    private Player ai;
    private Player opp;

    @Test
    public void castsOnAnUnblockedSerraAngel() {
        // red before the fix: the no-AILogic fallthrough answered CantPlayAi
        board("Plains", 20);
        unblocked(ready("Serra Angel", opp));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlaySa(CARD));
    }

    @Test
    public void refusesForALoneLlanowarElves() {
        board("Plains", 20);
        unblocked(ready("Llanowar Elves", opp));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlaySa(CARD));
    }

    @Test
    public void refusesAnIndestructibleAttacker() {
        board("Plains", 20);
        unblocked(ready("Darksteel Colossus", opp));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlaySa(CARD));
    }

    @Test
    public void refusesWhenTheCombatKillsUs() {
        board("Plains", 3);
        unblocked(ready("Serra Angel", opp));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlaySa(CARD));
    }

    @Test
    public void refusesOnOurOwnTurnAndInMainPhases() {
        board("Plains", 20);
        ready("Serra Angel", opp);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlaySa(CARD));
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opp);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlaySa(CARD));
    }

    @Test
    public void refusesWithoutWhiteMana() throws ReflectiveOperationException {
        // red before the fix (no SpecialCardAi.RightOfVengeance): four Mountains make four, none of it white, and G1's
        // {W} shard refuses. The rule answers CantAfford; canPlaySa folds every refusal of canPlayWithSubs into
        // CantPlayAi (AiController.canPlaySa, `if (!canPlay) return AiPlayDecision.CantPlayAi;`), so the CantAfford is
        // read from the rule itself
        board("Mountain", 20);
        unblocked(ready("Serra Angel", opp));
        AssertJUnit.assertFalse(SpecialCardAi.CommanderCastCeiling.affordable(ai, spell(CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlaySa(CARD));
        assertConsiderDrawsNothing(AiPlayDecision.CantAfford);
    }

    @Test
    public void refusesWhenKokushoWouldDrainUs() {
        // 8 - 5 = 3 left after the damage, and Kokusho's dies trigger drains 5: 3 <= 1 * 1 + 5 * 1
        board("Plains", 8);
        unblocked(ready("Kokusho, the Evening Star", opp));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlaySa(CARD));
    }

    @Test
    public void refusesWhenOurStolenCreatureConnects() {
        board("Plains", 20);
        final Card bears = ready("Grizzly Bears", ai);
        bears.setController(opp, game.getNextTimestamp());
        AssertJUnit.assertSame(opp, bears.getController());
        AssertJUnit.assertSame(ai, bears.getOwner());
        final Combat combat = new Combat(opp);
        combat.addAttacker(bears, ai);
        combat.addAttacker(ready("Serra Angel", opp), ai);
        inBlockers(combat);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlaySa(CARD));
    }

    @Test
    public void castsOnATramplerThroughAChumpBlock() {
        // red before the fix (CantPlayAi): the 6/6 trampler blocked by a 1/1 still deals 5 to us
        board("Plains", 20);
        final Card dreadmaw = ready("Colossal Dreadmaw", opp);
        final Card elves = ready("Llanowar Elves", ai);
        final Combat combat = new Combat(opp);
        combat.addAttacker(dreadmaw, ai);
        combat.addBlocker(dreadmaw, elves);
        combat.setBlocked(dreadmaw, true);
        inBlockers(combat);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlaySa(CARD));
    }

    @Test
    public void refusesALonePersistAttacker() {
        // Kitchen Finks comes straight back: killed 1, best 0. Its body alone would pass the 2/2 floor
        board("Plains", 20);
        final Card finks = ready("Kitchen Finks", opp);
        AssertJUnit.assertTrue("the Finks' body is below the floor: the case proves nothing",
                ComputerUtilCard.evaluateCreature(finks) >= SpecialCardAi.HellishRebuke.MIN_SINGLE_VALUE);
        unblocked(finks);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlaySa(CARD));

        // an undying Serra Angel with no +1/+1 counter: the same
        board("Plains", 20);
        final Card angel = ready("Serra Angel", opp);
        angel.addChangedCardKeywords(Lists.newArrayList("Undying"), null, false, game.getNextTimestamp(), null);
        AssertJUnit.assertTrue(angel.hasKeyword(Keyword.UNDYING));
        unblocked(angel);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlaySa(CARD));
    }

    @Test
    public void drawsTheStockRollAndNothingMore() {
        // a guard, green before the fix and after: on each refusal board the card's consult draws what False Cure's
        // (an SP$ Effect with no AILogic: the stock roll, then CantPlayAi) draws on the same board
        board("Plains", 20);
        addCardToZone("False Cure", ai, ZoneType.Hand);
        ready("Serra Angel", opp);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals(drawsOf("False Cure"), drawsOf(CARD));
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opp);
        AssertJUnit.assertEquals(drawsOf("False Cure"), drawsOf(CARD));

        board("Plains", 20);
        addCardToZone("False Cure", ai, ZoneType.Hand);
        unblocked(ready("Llanowar Elves", opp));
        AssertJUnit.assertEquals(drawsOf("False Cure"), drawsOf(CARD));
    }

    @Test
    public void theRuleItselfDrawsNothingWhereItRefuses() throws ReflectiveOperationException {
        // red before the fix: there is no SpecialCardAi.RightOfVengeance
        board("Plains", 20);
        ready("Serra Angel", opp);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        assertConsiderDrawsNothing(AiPlayDecision.CantPlayAi);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opp);
        assertConsiderDrawsNothing(AiPlayDecision.CantPlayAi);

        board("Plains", 20);
        unblocked(ready("Llanowar Elves", opp));
        assertConsiderDrawsNothing(AiPlayDecision.CantPlayAi);
    }

    @Test
    public void hellishRebukeAndFalseCureKeepTheirAnswers() {
        // a guard, green before the fix and after: the neighbours on the Serra Angel board
        board("Plains", 20);
        addCard("Swamp", ai);
        addCardToZone("Hellish Rebuke", ai, ZoneType.Hand);
        addCardToZone("False Cure", ai, ZoneType.Hand);
        unblocked(ready("Serra Angel", opp));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlaySa("Hellish Rebuke"));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlaySa("False Cure"));
    }

    @Test(timeOut = LONG)
    public void picksItInTheDeclareBlockersStep() {
        // red before the fix: the card was never approved, so the AI passed
        game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 10;
        ai = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
        fillLibrary(ai, 20);
        fillLibrary(opp, 20);
        addCards("Plains", 4, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        final Card angel = ready("Serra Angel", opp);
        final Combat combat = new Combat(opp);
        combat.addAttacker(angel, ai);
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_BLOCKERS, opp);
        game.getPhaseHandler().setCombat(combat);
        game.getAction().checkStateEffects(true);
        final List<SpellAbility> chosen = ((PlayerControllerAi) ai.getController()).chooseSpellAbilityToPlay();
        final String play = chosen == null || chosen.isEmpty() ? null : chosen.get(0).getHostCard().getName();
        AssertJUnit.assertEquals(CARD, play);
    }

    // ai: player 1 on the Default profile at `life`, four untapped `land`s and the card in hand; opp: player 0
    private void board(final String land, final int life) {
        game = initAndCreateGame();
        ai = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        ai.setLife(life, null);
        addCards(land, 4, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
    }

    private Card ready(final String name, final Player owner) {
        final Card c = addCardToZone(name, owner, ZoneType.Battlefield);
        c.setSickness(false);
        return c;
    }

    // the opponent's attacker on us, unblocked, in their declare-blockers step
    private void unblocked(final Card attacker) {
        final Combat combat = new Combat(opp);
        combat.addAttacker(attacker, ai);
        inBlockers(combat);
    }

    // the combat is set after the phase (devModeSet ends it)
    private void inBlockers(final Combat combat) {
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_BLOCKERS, opp);
        game.getPhaseHandler().setCombat(combat);
    }

    private SpellAbility spell(final String name) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (name.equals(c.getName())) {
                SpellAbility sa = c.getFirstSpellAbility();
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no " + name + " in hand");
        return null;
    }

    private AiPlayDecision canPlaySa(final String name) {
        return brains().canPlaySa(spell(name));
    }

    private long drawsOf(final String name) {
        final SpellAbility sa = spell(name);
        final long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains().canPlaySa(sa));
        return MyRandom.callCount() - before;
    }

    private void assertConsiderDrawsNothing(final AiPlayDecision expected) throws ReflectiveOperationException {
        final Class<?> rule = Class.forName("forge.ai.SpecialCardAi$RightOfVengeance");
        final Method consider = rule.getMethod("consider", Player.class, SpellAbility.class);
        final SpellAbility sa = spell(CARD);
        final long before = MyRandom.callCount();
        final AiAbilityDecision decision = (AiAbilityDecision) consider.invoke(null, ai, sa);
        AssertJUnit.assertEquals("the rule drew", before, MyRandom.callCount());
        AssertJUnit.assertEquals(expected, decision.decision());
    }

    private AiController brains() {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }
}
