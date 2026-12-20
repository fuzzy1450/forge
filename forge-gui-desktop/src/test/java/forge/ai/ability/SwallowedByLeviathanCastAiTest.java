package forge.ai.ability;

import com.google.common.collect.Iterables;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Swallowed by Leviathan (dead-card batch 6, row 28). "Choose target spell. Surveil 2, then counter the chosen spell
 * unless its controller pays {1} for each card in your graveyard." ({2}{U} Instant.) The root is the Surveil, so the
 * counterspell paths (root Counter only) never offered it, and SurveilAi.checkPhaseRestrictions held it for the end
 * step before our turn, where an opposing spell is rarely on the stack: CantPlayAi at every other priority. The fix
 * (SpecialCardAi.SwallowedByLeviathan and two name gates in SurveilAi, one in CounterAi.chkDrawback) lets the owner's
 * paid cast through the Surveil window and aims the Counter rider at the opposing counterable spell worth at least a
 * three-mana spell whose controller cannot pay the tax by its mana estimate. The board: the opponent (player 0) has
 * put a spell on the stack in their Main 1; the AI (player 1, Default profile) has three untapped Islands, the card in
 * hand and ten cards in library. Guards, green before the fix and after: a caster who can pay, a cheap spell, an
 * empty graveyard, an empty stack at their end step, and Consider's window.
 */
public class SwallowedByLeviathanCastAiTest extends AITest {

    private static final String CARD = "Swallowed by Leviathan";

    @Test
    public void countersWhenTheTaxBeatsTheirMana() {
        // red before the fix: SurveilAi.checkPhaseRestrictions (not the opponent's end step) -> CantPlayAi
        Player ai = setup(5, 0, "Hill Giant");
        SpellAbility giantSpell = topOfStack(ai);
        SpellAbility spell = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell));
        AssertJUnit.assertTrue("the rider is not aimed at the Hill Giant",
                Iterables.contains(spell.getSubAbility().getTargets().getTargetSpells(), giantSpell));
    }

    @Test
    public void declinesWhenTheyCanPay() {
        // guard: six untapped Mountains pay the tax of five
        Player ai = setup(5, 6, "Hill Giant");
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void declinesWhenTheyCanPayExactly() {
        // guard on the tax boundary: five untapped Mountains pay the tax of five exactly
        Player ai = setup(5, 5, "Hill Giant");
        SpellAbility spell = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi,
                SpecialCardAi.SwallowedByLeviathan.aimRider(ai, spell.getSubAbility()).decision());
        AssertJUnit.assertTrue("the rider holds a target", spell.getSubAbility().getTargets().isEmpty());
    }

    @Test
    public void neverCountersOurOwnSpell() {
        // guard on the caster check: our own Hill Giant alone on the stack is never the rider's target
        Player ai = setup(5, 0, null);
        SpellAbility ours = addCardToZone("Hill Giant", ai, ZoneType.Hand).getFirstSpellAbility();
        ours.setActivatingPlayer(ai);
        ai.getGame().getStack().add(ours);
        SpellAbility spell = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi,
                SpecialCardAi.SwallowedByLeviathan.aimRider(ai, spell.getSubAbility()).decision());
        AssertJUnit.assertTrue("the rider holds a target", spell.getSubAbility().getTargets().isEmpty());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell));
    }

    @Test
    public void refusesAnUnpayableCast() {
        // guard on G1: the first test's board with one of our three Islands tapped, two cannot pay {2}{U}
        Player ai = setup(5, 0, "Hill Giant");
        ai.getCardsIn(ZoneType.Battlefield, "Island").getFirst().setTapped(true);
        SpellAbility spell = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford,
                SpecialCardAi.SwallowedByLeviathan.aimRider(ai, spell.getSubAbility()).decision());
        AssertJUnit.assertEquals("aimRider drew", before, MyRandom.callCount());
        AssertJUnit.assertTrue("the rider holds a target", spell.getSubAbility().getTargets().isEmpty());
    }

    @Test
    public void declinesACheapSpell() {
        // guard: Shock at us is worth 60 + 40 + 60 = 160 by PlayRelevance.stackValue, under the 180 of a three-mana spell
        Player ai = setup(5, 0, null);
        Player opp = opponent(ai);
        SpellAbility shock = addCardToZone("Shock", opp, ZoneType.Hand).getFirstSpellAbility();
        shock.setActivatingPlayer(opp);
        shock.getTargets().add(ai);
        ai.getGame().getStack().add(shock);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void declinesWithAnEmptyGraveyard() {
        // guard: no card in our graveyard, no tax
        Player ai = setup(0, 0, "Hill Giant");
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void declinesWithNothingOnTheStackAtTheirEndStep() {
        // guard: the stock window, nothing to counter
        Player ai = setup(5, 0, null);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opponent(ai));
        AssertJUnit.assertTrue(ai.getGame().getStack().isEmpty());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void aimRiderDrawsNothing() {
        Player ai = setup(5, 0, "Hill Giant");
        SpellAbility spell = spell(ai, CARD);
        long before = MyRandom.callCount();
        SpecialCardAi.SwallowedByLeviathan.aimRider(ai, spell.getSubAbility());
        AssertJUnit.assertEquals("aimRider drew", before, MyRandom.callCount());
    }

    @Test
    public void considerKeepsItsWindow() {
        // neighbour: another instant Surveil on the board of the first test keeps the end-step window
        Player ai = setup(5, 0, "Hill Giant");
        addCardToZone("Consider", ai, ZoneType.Hand);
        AssertJUnit.assertFalse(AiPlayDecision.WillPlay == brains(ai).canPlaySa(spell(ai, "Consider")));
    }

    @Test
    public void theScriptKeepsItsShape() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Card card = createCard(CARD, ai);
        SpellAbility sa = card.getFirstSpellAbility();
        AssertJUnit.assertEquals(ApiType.Surveil, sa.getApi());
        SpellAbility sub = sa.getSubAbility();
        AssertJUnit.assertNotNull(sub);
        AssertJUnit.assertEquals(ApiType.Counter, sub.getApi());
        AssertJUnit.assertTrue(sub.usesTargeting());
        AssertJUnit.assertEquals("X", sub.getParam("UnlessCost"));
        AssertJUnit.assertEquals("Count$ValidGraveyard Card.YouOwn", card.getSVar("X"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(sa) instanceof SurveilAi);
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(sub) instanceof CounterAi);
    }

    // ai: player 1 on the Default profile, three Islands, the card in hand, `graveyard` Islands in its graveyard and
    // ten cards in library; the opponent (player 0): `untappedOppLands` Mountains and four tapped ones, its Main 1,
    // and `opposing` (when not null) cast from its hand onto the stack
    private Player setup(int graveyard, int untappedOppLands, String opposing) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = opponent(ai);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opp);
        for (int i = 0; i < 3; i++) {
            addCard("Island", ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        for (int i = 0; i < graveyard; i++) {
            addCardToZone("Island", ai, ZoneType.Graveyard);
        }
        fillLibrary(ai, 10);
        for (int i = 0; i < untappedOppLands; i++) {
            addCard("Mountain", opp);
        }
        for (int i = 0; i < 4; i++) {
            addCard("Mountain", opp).setTapped(true);
        }
        game.getAction().checkStateEffects(true);
        if (opposing != null) {
            SpellAbility s = addCardToZone(opposing, opp, ZoneType.Hand).getFirstSpellAbility();
            s.setActivatingPlayer(opp);
            game.getStack().add(s);
        }
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    private static SpellAbility topOfStack(Player ai) {
        return ai.getGame().getStack().peekAbility();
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

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }
}
