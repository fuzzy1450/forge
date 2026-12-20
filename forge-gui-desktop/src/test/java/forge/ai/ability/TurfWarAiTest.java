package forge.ai.ability;

import java.util.HashSet;
import java.util.Set;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.AbilityKey;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Turf War (dead-card batch 6, row 9). "When Turf War enters, for each player, put a contested counter on target land
 * that player controls." Upstream's 4f6cfb96c27 (one target per player for Nils, Discipline Enforcer) filters the
 * candidate list by sa.canTarget after each pick in CountersPutAi; doTriggerNoCost's boon loop only ever lists the AI's
 * own lands, so after its first pick the list is empty, the not mandatory enters dry run of
 * AiController.checkETBEffectsPreparedCard answers CantPlayAi with one target of two, and canPlaySa vetoes every cast
 * (BadEtbEffects). The fix is the script's AILogic$ WorstOwnBestOpp and CountersPutAi.targetWorstOwnBestOpp: one target
 * per player, our least valuable land (ComputerUtilCard.getWorstLand) and each opponent's best
 * (ComputerUtilCard.getBestLandAI). Board: the AI (player 1, Default profile, its own Main 2) has a tapped Mountain, five
 * untapped Mountains and Cinder Glade last; the opponent three Plains and Command Tower. Nils's one-target-per-player
 * loop is a guard, green before the fix and after.
 */
public class TurfWarAiTest extends AITest {

    private static final String CARD = "Turf War";

    @Test
    public void theEtbDryRunApproves() {
        // red before the fix: the dry run answered CantPlayAi with one target of two
        Board b = board();
        SpellAbility cast = spell(b.ai, CARD);
        AssertJUnit.assertTrue("the enters dry run refused the contested counters",
                brains(b.ai).checkETBEffects(cast.getHostCard(), cast, null));
    }

    @Test
    public void castsInOurMainTwo() {
        // red before the fix: canPlaySa answered BadEtbEffects
        Board b = board();
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(b.ai).canPlaySa(spell(b.ai, CARD)));
    }

    @Test
    public void dryRunTargetsOurWorstAndTheirBest() {
        // red before the fix: not willing (CantPlayAi with one target)
        Board b = board();
        SpellAbility etb = preparedEtb(b.ai, spell(b.ai, CARD).getHostCard());
        AssertJUnit.assertTrue("the not mandatory dry run declined",
                SpellApiToAi.Converter.get(etb).doTriggerNoCostWithSubs(b.ai, etb, false).willingToPlay());
        Set<Card> expected = new HashSet<>();
        expected.add(b.tappedMountain);
        expected.add(b.commandTower);
        AssertJUnit.assertEquals(expected, new HashSet<>(etb.getTargets().getTargetCards()));
    }

    @Test
    public void mandatoryResolutionTargetsOurWorstLand() {
        // red before the fix: the stock mandatory loop picked our last land, Cinder Glade (getMostExpensivePermanentAI's
        // >=), and a random land of the opponent
        Board b = board();
        SpellAbility etb = preparedEtb(b.ai, spell(b.ai, CARD).getHostCard());
        AssertJUnit.assertTrue("the mandatory trigger declined",
                SpellApiToAi.Converter.get(etb).doTriggerNoCostWithSubs(b.ai, etb, true).willingToPlay());
        Card ours = null;
        Card theirs = null;
        for (Card c : etb.getTargets().getTargetCards()) {
            if (c.getController().equals(b.ai)) {
                AssertJUnit.assertNull("two targets of ours", ours);
                ours = c;
            } else if (c.getController().equals(b.opponent)) {
                AssertJUnit.assertNull("two targets of the opponent", theirs);
                theirs = c;
            }
        }
        AssertJUnit.assertSame("our contested land", b.tappedMountain, ours);
        AssertJUnit.assertSame("the opponent's contested land", b.commandTower, theirs);
    }

    @Test
    public void theBranchNeedsTheHint() {
        // the hint gate: the board of theEtbDryRunApproves with the enters trigger's AILogic removed takes the stock loop,
        // which lists only our own lands and stops after one target of two (CantPlayAi), as before the fix
        Board b = board();
        SpellAbility etb = preparedEtb(b.ai, spell(b.ai, CARD).getHostCard());
        etb.removeParam("AILogic");
        AssertJUnit.assertNull(etb.getParam("AILogic"));
        AssertJUnit.assertTrue(etb.getTargetRestrictions().isForEachPlayer());
        AssertJUnit.assertFalse("the unhinted dry run approved; targets " + etb.getTargets().getTargetCards(),
                SpellApiToAi.Converter.get(etb).doTriggerNoCostWithSubs(b.ai, etb, false).willingToPlay());
        AssertJUnit.assertTrue("more than one target: " + etb.getTargets().getTargetCards(),
                etb.getTargets().size() <= 1);
    }

    @Test
    public void nilsKeepsOneTargetPerPlayer() {
        // a guard, green before the fix and after: PR 13133's loop for Nils, Discipline Enforcer (TargetMin$ 0, no
        // AILogic) is untouched, one target, ours
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        Card nils = addCard("Nils, Discipline Enforcer", ai);
        addCard("Grizzly Bears", ai);
        addCard("Grizzly Bears", opponent);
        SpellAbility sa = null;
        for (Trigger t : nils.getTriggers()) {
            if (t.getMode() == TriggerType.Phase) {
                sa = t.ensureAbility().copy(ai);
                sa.setTrigger(t);
            }
        }
        AssertJUnit.assertNotNull("no end-step trigger on Nils", sa);
        AssertJUnit.assertEquals(ApiType.PutCounter, sa.getApi());
        AssertJUnit.assertNull(sa.getParam("AILogic"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(sa).doTriggerNoCostWithSubs(ai, sa, false).willingToPlay());
        AssertJUnit.assertEquals(1, sa.getTargets().size());
        AssertJUnit.assertEquals(ai, sa.getTargets().getFirstTargetedCard().getController());
    }

    @Test
    public void theScriptCarriesTheHint() {
        // the line CountersPutAi.doTriggerNoCost reads: an upstream rewrite of the script that drops the hint fails here
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, ai));
        AssertJUnit.assertEquals(ApiType.PutCounter, etb.getApi());
        AssertJUnit.assertEquals("WorstOwnBestOpp", etb.getParam("AILogic"));
        AssertJUnit.assertEquals("CONTESTED", etb.getParam("CounterType"));
        AssertJUnit.assertTrue(etb.getTargetRestrictions().isForEachPlayer());
    }

    private static final class Board {
        Player ai;
        Player opponent;
        Card tappedMountain;
        Card commandTower;
    }

    // ai: player 1 on the Default profile in its own Main 2: a tapped Mountain, five untapped Mountains, then Cinder
    // Glade (untapped) last; the opponent (player 0): three Plains, then Command Tower; Turf War in the AI's hand
    private Board board() {
        Game game = initAndCreateGame();
        Board b = new Board();
        b.ai = game.getPlayers().get(1);
        b.opponent = game.getPlayers().get(0);
        ((LobbyPlayerAi) b.ai.getLobbyPlayer()).setAiProfile("Default");
        b.tappedMountain = addCard("Mountain", b.ai);
        b.tappedMountain.setTapped(true);
        addCards("Mountain", 5, b.ai);
        addCard("Cinder Glade", b.ai).setTapped(false);
        addCards("Plains", 3, b.opponent);
        b.commandTower = addCard("Command Tower", b.opponent);
        addCardToZone(CARD, b.ai, ZoneType.Hand);
        moveToMain2(game, b.ai);
        return b;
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

    // the enters trigger's ability prepared as checkETBEffectsPreparedCard prepares it: a copy for the activator, its
    // trigger and its triggering card set
    private static SpellAbility preparedEtb(Player ai, Card card) {
        SpellAbility etb = etb(card).copy(ai);
        etb.setTrigger(enters(card));
        etb.setTriggeringObject(AbilityKey.Card, card);
        return etb;
    }

    // the card's one enters trigger
    private static Trigger enters(Card card) {
        Trigger found = null;
        for (Trigger t : card.getTriggers()) {
            if (t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Destination"))) {
                AssertJUnit.assertNull("more than one enters trigger on " + card, found);
                found = t;
            }
        }
        AssertJUnit.assertNotNull("no enters trigger on " + card, found);
        return found;
    }

    private static SpellAbility etb(Card card) {
        return enters(card).ensureAbility();
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }
}
