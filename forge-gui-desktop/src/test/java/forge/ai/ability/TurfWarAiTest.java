package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.ai.simulation.GameCopier;
import forge.game.Game;
import forge.game.ability.AbilityKey;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.combat.CombatUtil;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Turf War (dead-card batch 6, row 9, round 2). "When Turf War enters, for each player, put a contested counter on
 * target land that player controls. Whenever a creature deals combat damage to a player, if that player controls one or
 * more lands with contested counters on them, that creature's controller gains control of one of those lands of their
 * choice and untaps it." Two gates held it: in our Main 2 the not mandatory enters dry run of
 * AiController.checkETBEffectsPreparedCard reached CountersPutAi.doTriggerNoCost's boon loop, which lists only our own
 * lands, and upstream's one-target-per-player filter (4f6cfb96c27) emptied that list after the first pick, so canPlaySa
 * answered BadEtbEffects; in our Main 1 PermanentAi.checkPhaseRestrictions held the enchantment for Main 2 and canPlaySa
 * answered CantPlayAi. The fix (round 2, after Evan's ruling of 2026-12-21 that the card is a gamble whose caster may lose
 * its land as long as it gets it back) is the script's AILogic$ WorstOwnBestOpp with CountersPutAi.targetWorstOwnBestOpp
 * (our least valuable land and each opponent's land the stock picker prefers), a Main 1 lift in
 * PermanentNoncreatureAi.checkPhaseRestrictions and the same window for the dry run, SpecialCardAi.TurfWar.gambleOpen:
 * our own Main 1 on an empty stack, a creature of ours that can attack an
 * opponent now with no attack tax, and our creatures' power at least twice each opponent's (at least 2 against an empty
 * board), the lift only under real mana (G1). A name-gated floor in AiController.canPlayAndPayForFace refuses an
 * unpayable window that a stock Main 1 permission (a prowess creature of ours) let through, before canPayCost's draws.
 * The real trigger is mandatory and always takes the rule's targets. The open board: the AI (player 1, Default profile,
 * its own Main 1) has a tapped Mountain, five untapped Mountains, Cinder Glade last of its lands and two ready Grizzly
 * Bears; the opponent three Plains, Command Tower and one Grizzly Bears; our power 4 against 2. Guards, green before the
 * fix and after: nilsKeepsOneTargetPerPlayer (PR 13133's loop for Nils) and theBranchNeedsTheHint.
 */
public class TurfWarAiTest extends AITest {

    private static final String CARD = "Turf War";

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

    @Test
    public void theBranchNeedsTheHint() {
        // a guard, green before the fix and after: the open board with the enters trigger's AILogic removed takes the
        // stock loop, which lists only our own lands and stops after one target of two (CantPlayAi), as before the fix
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
    public void dryRunTargetsOurWorstAndTheirBest() {
        // red before the fix: the not mandatory dry run declined (CantPlayAi with one target of two). Command Tower is the
        // opponent's only nonbasic, so getBestLandAI names it without a draw
        Board b = board();
        SpellAbility etb = preparedEtb(b.ai, spell(b.ai, CARD).getHostCard());
        AssertJUnit.assertTrue("the not mandatory dry run declined",
                SpellApiToAi.Converter.get(etb).doTriggerNoCostWithSubs(b.ai, etb, false).willingToPlay());
        AssertJUnit.assertEquals(set(b.tappedMountain, b.commandTower), new HashSet<>(etb.getTargets().getTargetCards()));
    }

    @Test
    public void mandatoryResolutionTargetsOurWorstLand() {
        // red before the fix: the stock mandatory loop picked our last land, Cinder Glade (getMostExpensivePermanentAI's
        // >=), and a random land of the opponent. Our Bears are left sick, so this is a closed board: the real trigger
        // takes the rule's targets whatever the gate says
        Board b = board(2, false, "Grizzly Bears");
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
    public void theMandatoryTriggerTargetsByTheRuleWhenTheGateIsClosed() {
        // red before the fix (the stock mandatory loop took Cinder Glade), and red with a gate that is always open (the
        // not mandatory dry run approved): our Bears are left sick, the gate is closed
        Board b = board(2, false, "Grizzly Bears");
        SpellAbility etb = preparedEtb(b.ai, spell(b.ai, CARD).getHostCard());
        AssertJUnit.assertFalse("the not mandatory dry run approved with the gate closed",
                SpellApiToAi.Converter.get(etb).doTriggerNoCostWithSubs(b.ai, etb, false).willingToPlay());
        SpellAbility etb2 = preparedEtb(b.ai, spell(b.ai, CARD).getHostCard());
        AssertJUnit.assertTrue("the mandatory trigger declined",
                SpellApiToAi.Converter.get(etb2).doTriggerNoCostWithSubs(b.ai, etb2, true).willingToPlay());
        AssertJUnit.assertEquals(set(b.tappedMountain, b.commandTower), new HashSet<>(etb2.getTargets().getTargetCards()));
    }

    @Test
    public void castsInOurMainOneWhenTwiceAsStrong() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered CantPlayAi (PermanentAi's Main 2 wait)
        Board b = board();
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(b.ai).canPlaySa(spell(b.ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(b.ai, CARD));
        SpellAbility cast = spell(b.ai, CARD);
        AssertJUnit.assertTrue("the enters dry run refused the contested counters",
                brains(b.ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertTrue("the gate is closed", SpecialCardAi.TurfWar.gambleOpen(b.ai));
    }

    @Test
    public void opensAgainstAnEmptyOpposingBoard() {
        // red before the fix: CantPlayAi. One ready Grizzly Bears of ours and no opposing creature: 2 >= 2 x max(1, 0)
        Board b = board(1, true, null);
        AssertJUnit.assertTrue("setup: the opponent controls a creature", b.opponent.getCreaturesInPlay().isEmpty());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(b.ai).canPlaySa(spell(b.ai, CARD)));
    }

    @Test
    public void refusesInOurMainTwo() {
        // the open board in our Main 2: the stock answer, BadEtbEffects
        Board b = board();
        moveToMain2(b.game, b.ai);
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(b.ai).canPlaySa(spell(b.ai, CARD)));
        assertDryRunRefused(b);
        AssertJUnit.assertFalse("the gate opened in our Main 2", SpecialCardAi.TurfWar.gambleOpen(b.ai));
    }

    @Test
    public void refusesBelowTwiceTheirPower() {
        // the opponent's Hill Giant: our 4 power against 2 x 3
        Board b = board(2, true, "Hill Giant");
        AssertJUnit.assertEquals("setup: the opponent's power", 3, b.theirCreature.getNetPower());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(b.ai).canPlaySa(spell(b.ai, CARD)));
        assertDryRunRefused(b);
        AssertJUnit.assertFalse("the gate opened below twice their power", SpecialCardAi.TurfWar.gambleOpen(b.ai));
    }

    @Test
    public void refusesWithoutAReadyAttacker() {
        // both our Bears summoning-sick, then (another board) both tapped
        Board sick = board(2, false, "Grizzly Bears");
        for (Card c : sick.ourBears) {
            AssertJUnit.assertFalse("setup: a sick Bears can attack", CombatUtil.canAttack(c, sick.opponent));
        }
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(sick.ai).canPlaySa(spell(sick.ai, CARD)));
        AssertJUnit.assertFalse("the gate opened with our Bears sick", SpecialCardAi.TurfWar.gambleOpen(sick.ai));

        Board tapped = board();
        for (Card c : tapped.ourBears) {
            c.setTapped(true);
            AssertJUnit.assertFalse("setup: a tapped Bears can attack", CombatUtil.canAttack(c, tapped.opponent));
        }
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(tapped.ai).canPlaySa(spell(tapped.ai, CARD)));
        AssertJUnit.assertFalse("the gate opened with our Bears tapped", SpecialCardAi.TurfWar.gambleOpen(tapped.ai));
    }

    @Test
    public void refusesWithNoCreaturesOnEitherSide() {
        Board b = board(0, true, null);
        AssertJUnit.assertTrue("setup: we control a creature", b.ai.getCreaturesInPlay().isEmpty());
        AssertJUnit.assertTrue("setup: the opponent controls a creature", b.opponent.getCreaturesInPlay().isEmpty());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(b.ai).canPlaySa(spell(b.ai, CARD)));
        AssertJUnit.assertFalse("the gate opened with no creature", SpecialCardAi.TurfWar.gambleOpen(b.ai));
    }

    @Test
    public void refusesOutsideOurTurn() {
        // the open board in the opponent's Main 1
        Board b = board();
        b.game.getPhaseHandler().devModeSet(PhaseType.MAIN1, b.opponent);
        assertDryRunRefused(b);
        AssertJUnit.assertFalse("the gate opened in the opponent's turn", SpecialCardAi.TurfWar.gambleOpen(b.ai));
    }

    @Test
    public void refusesAnUnpayableMainOneDrawingNothing() throws ReflectiveOperationException {
        // red without G1: four of the five untapped Mountains tapped, one Mountain and Cinder Glade make two against
        // {4}{R}. The open gate's lift refuses at the phase test, so the evaluation draws exactly what a closed gate's does
        Board b = board();
        for (int i = 0; i < 4; i++) {
            b.untappedMountains.get(i).setTapped(true);
        }
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(b.ai).canPlaySa(spell(b.ai, CARD)));
        long open = canPlayAndPayForDraws(b.ai);
        AssertJUnit.assertTrue("setup: the gate is closed", SpecialCardAi.TurfWar.gambleOpen(b.ai));
        for (Card c : b.ourBears) {
            c.setSickness(true);
        }
        long closed = canPlayAndPayForDraws(b.ai);
        AssertJUnit.assertEquals("the unpayable open window drew otherwise than a closed one", closed, open);
    }

    @Test
    public void theFloorRefusesAnUnpayableStockMainOneWindow() throws ReflectiveOperationException {
        // red without G1: our Monastery Swiftspear (prowess) is castPermanentInMain1's own Main 1 permission, so the dry
        // run approves in an unpayable Main 1 and the floor must refuse before canPayCost's draws
        Board b = board();
        addCard("Monastery Swiftspear", b.ai);
        for (int i = 0; i < 4; i++) {
            b.untappedMountains.get(i).setTapped(true);
        }
        b.game.getAction().checkStateEffects(true);
        AssertJUnit.assertTrue("setup: no stock Main 1 permission",
                ComputerUtil.castPermanentInMain1(b.ai, spell(b.ai, CARD)));
        long evaluation = canPlaySaDraws(b.ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(b.ai, CARD));
        AssertJUnit.assertEquals("the refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void aCopiedGameAnswersAsTheRealOne() {
        Board b = board();
        AiPlayDecision real = brains(b.ai).canPlaySa(spell(b.ai, CARD));
        Game copy = new GameCopier(b.game).makeCopy();
        Player cAi = copy.getPlayer(b.ai.getId());
        AiPlayDecision copied = brains(cAi).canPlaySa(spell(cAi, CARD));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, copied);
        AssertJUnit.assertEquals("the copy answered otherwise than the real game", real, copied);
        AssertJUnit.assertTrue("the copy's gate is closed", SpecialCardAi.TurfWar.gambleOpen(cAi));

        Board u = board(2, false, "Grizzly Bears");
        AiPlayDecision realClosed = brains(u.ai).canPlaySa(spell(u.ai, CARD));
        Game copy2 = new GameCopier(u.game).makeCopy();
        Player cAi2 = copy2.getPlayer(u.ai.getId());
        AiPlayDecision copiedClosed = brains(cAi2).canPlaySa(spell(cAi2, CARD));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, copiedClosed);
        AssertJUnit.assertEquals("the sick-Bears copy answered otherwise than the real game", realClosed, copiedClosed);
        AssertJUnit.assertFalse("the sick-Bears copy's gate is open", SpecialCardAi.TurfWar.gambleOpen(cAi2));
    }

    @Test
    public void podOpensWhenTwiceAsStrongAsEachOpponent() {
        // our 4 power against player 0's 2 and player 2's none
        Pod p = pod(null);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(p.ai).canPlaySa(spell(p.ai, CARD)));
        SpellAbility etb = preparedEtb(p.ai, spell(p.ai, CARD).getHostCard());
        AssertJUnit.assertTrue("the not mandatory dry run declined in the pod",
                SpellApiToAi.Converter.get(etb).doTriggerNoCostWithSubs(p.ai, etb, false).willingToPlay());
        AssertJUnit.assertEquals(set(p.tappedMountain, p.commandTower, p.temple),
                new HashSet<>(etb.getTargets().getTargetCards()));
    }

    @Test
    public void podRefusesWhenOneOpponentIsTooStrong() {
        // player 2's Hill Giant: our 4 power against 2 x 3
        Pod p = pod("Hill Giant");
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(p.ai).canPlaySa(spell(p.ai, CARD)));
        AssertJUnit.assertFalse("the gate opened against a stronger opponent", SpecialCardAi.TurfWar.gambleOpen(p.ai));
    }

    @Test
    public void refusesWhenEveryAttackIsTaxed() {
        // the opponent's Ghostly Prison: our Bears can attack, but only by paying {2} each
        Board b = board();
        addCard("Ghostly Prison", b.opponent);
        b.game.getAction().checkStateEffects(true);
        Card bears = b.ourBears.get(0);
        AssertJUnit.assertTrue("setup: our Bears cannot attack", CombatUtil.canAttack(bears, b.opponent));
        AssertJUnit.assertNotNull("setup: our Bears attack for free", CombatUtil.getAttackCost(b.game, bears, b.opponent));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(b.ai).canPlaySa(spell(b.ai, CARD)));
        assertDryRunRefused(b);
        AssertJUnit.assertFalse("the gate opened with every attack taxed", SpecialCardAi.TurfWar.gambleOpen(b.ai));
    }

    // the cast-time enters dry run declines
    private static void assertDryRunRefused(Board b) {
        SpellAbility cast = spell(b.ai, CARD);
        AssertJUnit.assertFalse("the enters dry run approved with the gate closed",
                brains(b.ai).checkETBEffects(cast.getHostCard(), cast, null));
    }

    private static Set<Card> set(Card... cards) {
        Set<Card> s = new HashSet<>();
        for (Card c : cards) {
            s.add(c);
        }
        return s;
    }

    private static final class Board {
        Game game;
        Player ai;
        Player opponent;
        Card tappedMountain;
        List<Card> untappedMountains;
        Card commandTower;
        List<Card> ourBears;
        Card theirCreature;
    }

    // the open board: two ready Grizzly Bears of ours against the opponent's one Grizzly Bears
    private Board board() {
        return board(2, true, "Grizzly Bears");
    }

    // ai: player 1 on the Default profile in its own Main 1: a tapped Mountain, five untapped Mountains, then Cinder Glade
    // (untapped) last of its lands, then `bears` Grizzly Bears, ready to attack (setSickness(false)) when `ready`, else
    // left sick; the opponent (player 0): three Plains, then Command Tower, then `theirs` (null: no creature); Turf War
    // in the AI's hand
    private Board board(int bears, boolean ready, String theirs) {
        Game game = initAndCreateGame();
        Board b = new Board();
        b.game = game;
        b.ai = game.getPlayers().get(1);
        b.opponent = game.getPlayers().get(0);
        ((LobbyPlayerAi) b.ai.getLobbyPlayer()).setAiProfile("Default");
        b.tappedMountain = addCard("Mountain", b.ai);
        b.tappedMountain.setTapped(true);
        b.untappedMountains = addCards("Mountain", 5, b.ai);
        addCard("Cinder Glade", b.ai).setTapped(false);
        b.ourBears = addCards("Grizzly Bears", bears, b.ai);
        if (ready) {
            for (Card c : b.ourBears) {
                c.setSickness(false);
            }
        }
        addCards("Plains", 3, b.opponent);
        b.commandTower = addCard("Command Tower", b.opponent);
        if (theirs != null) {
            b.theirCreature = addCard(theirs, b.opponent);
        }
        addCardToZone(CARD, b.ai, ZoneType.Hand);
        mainOne(game, b.ai);
        return b;
    }

    private static final class Pod {
        Game game;
        Player ai;
        Player first;
        Player third;
        Card tappedMountain;
        Card commandTower;
        Card temple;
    }

    // three players: ai = player 1 (Default profile) with the open board's lands and two ready Grizzly Bears; player 0
    // three Plains, Command Tower and one Grizzly Bears; player 2 two Islands, Temple of Mystery and `thirdCreature`
    // (null: no creature); Turf War in the AI's hand, the AI's own Main 1
    private Pod pod(String thirdCreature) {
        Game game = initAndCreateThreePlayerGame();
        Pod p = new Pod();
        p.game = game;
        p.ai = game.getPlayers().get(1);
        p.first = game.getPlayers().get(0);
        p.third = game.getPlayers().get(2);
        ((LobbyPlayerAi) p.ai.getLobbyPlayer()).setAiProfile("Default");
        AssertJUnit.assertTrue("setup: player 0 is an opponent", p.ai.isOpponentOf(p.first));
        AssertJUnit.assertTrue("setup: player 2 is an opponent", p.ai.isOpponentOf(p.third));
        p.tappedMountain = addCard("Mountain", p.ai);
        p.tappedMountain.setTapped(true);
        addCards("Mountain", 5, p.ai);
        addCard("Cinder Glade", p.ai).setTapped(false);
        for (Card c : addCards("Grizzly Bears", 2, p.ai)) {
            c.setSickness(false);
        }
        addCards("Plains", 3, p.first);
        p.commandTower = addCard("Command Tower", p.first);
        addCard("Grizzly Bears", p.first);
        addCards("Island", 2, p.third);
        p.temple = addCard("Temple of Mystery", p.third);
        if (thirdCreature != null) {
            addCard(thirdCreature, p.third);
        }
        addCardToZone(CARD, p.ai, ZoneType.Hand);
        mainOne(game, p.ai);
        return p;
    }

    // AITest.moveToMain2's shape for our own Main 1
    private void mainOne(Game game, Player player) {
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, player);
        game.getAction().checkStateEffects(true);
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

    // canPlaySa's draws for the card's cast, with the host's castSA set first as canPlayAndPayFor sets it before its
    // canPlaySa (a bare canPlaySa leaves checkETBEffects to set and clear it), so the baseline is the same evaluation
    private static long canPlaySaDraws(Player ai) {
        SpellAbility sa = spell(ai, CARD);
        Card host = sa.getHostCard();
        host.setCastSA(sa);
        try {
            long before = MyRandom.callCount();
            AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(sa));
            return MyRandom.callCount() - before;
        } finally {
            host.setCastSA(null);
        }
    }

    // canPlayAndPayFor's draws for the card's cast
    private static long canPlayAndPayForDraws(Player ai) throws ReflectiveOperationException {
        long before = MyRandom.callCount();
        canPlayAndPayFor(ai, CARD);
        return MyRandom.callCount() - before;
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    private static AiPlayDecision canPlayAndPayFor(Player ai, String name) throws ReflectiveOperationException {
        SpellAbility sa = spell(ai, name);
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
