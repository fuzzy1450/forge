package forge.ai.ability;

import java.lang.reflect.Method;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Goblin Bombardment (dead-card batch 5, row 1). "Sacrifice a creature: Goblin Bombardment deals 1 damage to any
 * target." ({1}{R} enchantment, AI:RemoveDeck:All.) Under Flat MC a hinted card with no RemoveDeckFilter.readmit row
 * is a rollouts-only play (AiController.isFlatMcOnlyPlay), and the cast, an enchantment of kind OTHER, is never
 * discovered either, so the owner never cast it. The fix is SpecialCardAi.GoblinBombardment: a readmit row for the
 * owner's own hand cast in our Main 2 with honest mana for {1}{R} and a creature to feed it, and for its own ping while
 * a creature is in play; a DamageDealAi route to its consider (Blood Rites' tiers with no mana gate: a creature leaving
 * anyway, a lethal chain on one opponent with no life floor such as Worship, a token for a real kill); and a payment
 * hook in ComputerUtil.chooseSacrificeType that pays with the creature consider priced and steps aside for a loop
 * plan's SacMarks mark (SacMeWas). Everything here goes through the stock entries (isFlatMcOnlyPlay, the readmit
 * switch, canPlayAndPayFor, chooseSacrificeType), so the class compiles and runs on the code before the fix. Guards,
 * green before the fix and after: the Main-1 and no-fodder waits, the plan mark, Blood Rites' and Viscera Seer's own
 * answers on the same boards.
 */
public class GoblinBombardmentAiTest extends AITest {

    private static final String CARD = "Goblin Bombardment";
    private static final String GOBLIN = "r_1_1_goblin";

    @Test
    public void castIsReadmittedInMainTwo() throws ReflectiveOperationException {
        // red before the fix: no readmit row, so the cast is a rollouts-only play and never approved
        Player ai = setup();
        addCards("Mountain", 2, ai);
        addCard("Grizzly Bears", ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(ai.getGame(), ai);
        SpellAbility cast = spell(ai, CARD);
        AssertJUnit.assertFalse("the cast is still a rollouts-only play", brains(ai).isFlatMcOnlyPlay(cast));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, cast));
    }

    @Test
    public void castWaitsInMainOne() {
        // a guard: outside our own Main 2 the list stays the hint's
        Player ai = setup();
        addCards("Mountain", 2, ai);
        addCard("Grizzly Bears", ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        SpellAbility cast = spell(ai, CARD);
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        AssertJUnit.assertTrue(brains(ai).isFlatMcOnlyPlay(cast));
    }

    @Test
    public void castWaitsWithoutFodder() {
        // a guard: no creature on the battlefield, in hand or in the command zone, nothing to feed it
        Player ai = setup();
        addCards("Mountain", 2, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(ai.getGame(), ai);
        SpellAbility cast = spell(ai, CARD);
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        AssertJUnit.assertTrue(brains(ai).isFlatMcOnlyPlay(cast));
    }

    @Test
    public void pingsALeaverAtTheFace() throws ReflectiveOperationException {
        // red before the fix: the ping has no readmit row (isFlatMcOnlyPlay true). The Bears the opponent's Murder
        // targets is leaving anyway: it pings the opponent's face (no lethal, no planeswalker, no creature to kill)
        Player ai = setup();
        Player opp = ai.getGame().getPlayers().get(0);
        Card bombardment = addCard(CARD, ai);
        Card bears = addCard("Grizzly Bears", ai);
        addCard("Savannah Lions", ai);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        castOntoStack(opp, "Murder", bears);
        SpellAbility ping = ping(ai, bombardment);
        AssertJUnit.assertFalse("the ping is still a rollouts-only play", brains(ai).isFlatMcOnlyPlay(ping));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, ping));
        AssertJUnit.assertEquals(1, ping.getTargets().size());
        AssertJUnit.assertSame(opp, ping.getTargets().getFirstTargetedPlayer());
        // a guard (the stock threatened-card preference pays the Bears too): the leaver is the creature paid, not the
        // worse Savannah Lions
        CardCollection paid = ComputerUtil.chooseSacrificeType(ai, "Creature", ping, null, false, 1, null);
        AssertJUnit.assertNotNull(paid);
        AssertJUnit.assertEquals(1, paid.size());
        AssertJUnit.assertSame(bears, paid.get(0));
    }

    @Test
    public void pingsTheWholeChainWhenLethal() throws ReflectiveOperationException {
        // three free pings over three Goblin tokens kill an opponent at 3, in our Main 1
        Player ai = setup();
        Player opp = ai.getGame().getPlayers().get(0);
        opp.setLife(3, null);
        Card bombardment = addCard(CARD, ai);
        addTokens(GOBLIN, 3, ai);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        SpellAbility ping = ping(ai, bombardment);
        AssertJUnit.assertFalse(brains(ai).isFlatMcOnlyPlay(ping));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, ping));
        AssertJUnit.assertSame(opp, ping.getTargets().getFirstTargetedPlayer());
    }

    @Test
    public void keepsANontokenForChipDamage() throws ReflectiveOperationException {
        // a guard: one Grizzly Bears, the opponent at 20, our Main 2, no opposing x/1: no leaver, no lethal chain, no
        // token for a kill. The decline draws nothing
        Player ai = setup();
        Card bombardment = addCard(CARD, ai);
        addCard("Grizzly Bears", ai);
        moveToMain2(ai.getGame(), ai);
        SpellAbility ping = ping(ai, bombardment);
        long before = MyRandom.callCount();
        AiPlayDecision decision = canPlayAndPayFor(ai, ping);
        AssertJUnit.assertTrue("the ping answered " + decision,
                decision == AiPlayDecision.CantAfford || decision == AiPlayDecision.CantPlayAi);
        AssertJUnit.assertEquals("the decline drew", before, MyRandom.callCount());
    }

    @Test
    public void leavesAPlanMarkToTheStockPick() {
        // a guard: a loop plan's mark (SacMarks.mark: SacMe 6, SacMeWas the old value) on the better token is the one
        // paid; the hook's own pick (the worst token) would be the 1/1
        Player ai = setup();
        Card bombardment = addCard(CARD, ai);
        Card plain = addToken(GOBLIN, ai);
        Card marked = addToken(GOBLIN, ai);
        marked.setCounters(CounterEnumType.P1P1, 1);
        marked.setSVar("SacMeWas", "-");
        marked.setSVar("SacMe", "6");
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        ai.getGame().getAction().checkStateEffects(true);
        AssertJUnit.assertEquals(2, marked.getNetPower());
        AssertJUnit.assertEquals(1, plain.getNetPower());
        SpellAbility ping = ping(ai, bombardment);
        CardCollection paid = ComputerUtil.chooseSacrificeType(ai, "Creature", ping, null, false, 1, null);
        AssertJUnit.assertNotNull(paid);
        AssertJUnit.assertEquals(1, paid.size());
        AssertJUnit.assertSame(marked, paid.get(0));
    }

    @Test
    public void noChainIntoAWorship() throws ReflectiveOperationException {
        // Worship keeps the opponent at 1 while they control a creature; the damage predictor does not read a
        // LifeReduced replacement, so a free chain would read lethal on every pass and eat the whole board
        Player ai = setup();
        Player opp = ai.getGame().getPlayers().get(0);
        opp.setLife(1, null);
        addCard("Worship", opp);
        addCard("Grizzly Bears", opp);
        Card bombardment = addCard(CARD, ai);
        addTokens(GOBLIN, 2, ai);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        SpellAbility ping = ping(ai, bombardment);
        AssertJUnit.assertFalse(brains(ai).isFlatMcOnlyPlay(ping));
        AiPlayDecision decision = canPlayAndPayFor(ai, ping);
        AssertJUnit.assertTrue("a ping into Worship: " + decision, decision != AiPlayDecision.WillPlay);
    }

    @Test
    public void chainStillLethalWithoutAFloor() throws ReflectiveOperationException {
        // the same board with no Worship: the chain is lethal
        Player ai = setup();
        Player opp = ai.getGame().getPlayers().get(0);
        opp.setLife(1, null);
        addCard("Grizzly Bears", opp);
        Card bombardment = addCard(CARD, ai);
        addTokens(GOBLIN, 2, ai);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        SpellAbility ping = ping(ai, bombardment);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, ping));
        AssertJUnit.assertSame(opp, ping.getTargets().getFirstTargetedPlayer());
    }

    @Test
    public void bloodRitesKeepsItsDecision() throws ReflectiveOperationException {
        // a guard: the leaver board with Blood Rites and {1}{R} instead. Its own path answers as before the fix:
        // WillPlay at the opponent's face, paid with the Bears the Murder targets
        Player ai = setup();
        Player opp = ai.getGame().getPlayers().get(0);
        addCards("Mountain", 2, ai);
        Card rites = addCard("Blood Rites", ai);
        Card bears = addCard("Grizzly Bears", ai);
        addCard("Savannah Lions", ai);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        castOntoStack(opp, "Murder", bears);
        SpellAbility ping = ping(ai, rites);
        AssertJUnit.assertTrue(SpecialCardAi.RemoveDeckFilter.readmit(ai, ping));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, ping));
        AssertJUnit.assertSame(opp, ping.getTargets().getFirstTargetedPlayer());
        CardCollection paid = ComputerUtil.chooseSacrificeType(ai, "Creature", ping, null, false, 1, null);
        AssertJUnit.assertNotNull(paid);
        AssertJUnit.assertSame(bears, paid.get(0));
    }

    @Test
    public void visceraSeerKeepsItsReadmit() {
        // a guard: the Seer's own readmit, with the Murder on the stack (a leaver) and without it
        Player ai = setup();
        Player opp = ai.getGame().getPlayers().get(0);
        Card seer = addCard("Viscera Seer", ai);
        Card bears = addCard("Grizzly Bears", ai);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        SpellAbility scry = ping(ai, seer);
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, scry));
        castOntoStack(opp, "Murder", bears);
        AssertJUnit.assertTrue(SpecialCardAi.RemoveDeckFilter.readmit(ai, scry));
    }

    // ai: player 1 on the Default profile, Flat MC on
    private Player setup() {
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        AssertJUnit.assertTrue("Flat MC is off for the seat", brains(ai).flatMonteCarloActive());
        return ai;
    }

    // `name`'s spell on the stack, cast by `caster` at `target` (unpaid: only the stack's contents matter here)
    private void castOntoStack(Player caster, String name, Card target) {
        Game game = caster.getGame();
        Card card = createCard(name, caster);
        card.setGameTimestamp(game.getNextTimestamp());
        game.getStackZone().add(card);
        SpellAbility spell = card.getFirstSpellAbility();
        spell.setActivatingPlayer(caster);
        spell.getTargets().add(target);
        game.getStack().add(spell);
        AssertJUnit.assertEquals(caster, game.getStack().peekAbility().getActivatingPlayer());
    }

    private static SpellAbility spell(Player ai, String name) {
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

    // the host's one non-mana activated ability, stamped with its controller
    private static SpellAbility ping(Player ai, Card host) {
        SpellAbility found = null;
        for (SpellAbility sa : host.getSpellAbilities()) {
            if (sa.isActivatedAbility() && !sa.isManaAbility()) {
                AssertJUnit.assertNull("more than one activated ability on " + host, found);
                found = sa;
            }
        }
        AssertJUnit.assertNotNull("no activated ability on " + host, found);
        found.setActivatingPlayer(ai);
        if (CARD.equals(host.getName())) {
            AssertJUnit.assertEquals(ApiType.DealDamage, found.getApi());
        }
        return found;
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    private static AiPlayDecision canPlayAndPayFor(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        // the entry the playable list uses (private): canPlayFromHost for a spell, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
