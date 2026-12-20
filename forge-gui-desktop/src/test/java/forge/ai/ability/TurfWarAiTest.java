package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.ai.simulation.GameCopier;
import forge.game.Game;
import forge.game.GameEntityCounterTable;
import forge.game.ability.AbilityKey;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardDamageTable;
import forge.game.card.CounterEnumType;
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
 * Turf War (dead-card batch 6, row 9). "When Turf War enters, for each player, put a contested counter on target land
 * that player controls." Upstream's 4f6cfb96c27 (one target per player for Nils, Discipline Enforcer) filters the
 * candidate list by sa.canTarget after each pick in CountersPutAi; doTriggerNoCost's boon loop only ever lists the AI's
 * own lands, so after its first pick the list is empty, the not mandatory enters dry run of
 * AiController.checkETBEffectsPreparedCard answers CantPlayAi with one target of two, and canPlaySa vetoes every cast
 * (BadEtbEffects). The fix is the script's AILogic$ WorstOwnBestOpp and CountersPutAi.targetWorstOwnBestOpp: one target
 * per player, our least valuable land (ComputerUtilCard.getWorstLand) and each opponent's best
 * (ComputerUtilCard.getBestLandAI), offered at cast time only in our own turn after our creature dealt combat damage to
 * an opponent (CountersPutAi.ourCreatureConnectedThisTurn); the real trigger is mandatory and always takes the rule's
 * targets. A name-gated floor in AiController.canPlayAndPayForFace refuses an unpayable open window before canPayCost's
 * draws. Board: the AI (player 1, Default profile, its own Main 2) has a tapped Mountain, five untapped Mountains and
 * Cinder Glade last; the opponent three Plains and Command Tower. Nils's one-target-per-player loop is a guard, green
 * before the fix and after.
 */
public class TurfWarAiTest extends AITest {

    private static final String CARD = "Turf War";

    @Test
    public void theEtbDryRunApprovesAfterOurCreatureConnected() {
        // red before the fix: the dry run answered CantPlayAi with one target of two
        Board b = board();
        connect(b);
        SpellAbility cast = spell(b.ai, CARD);
        AssertJUnit.assertTrue("the enters dry run refused the contested counters",
                brains(b.ai).checkETBEffects(cast.getHostCard(), cast, null));
    }

    @Test
    public void castsInOurMainTwoAfterOurCreatureConnected() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects
        Board b = board();
        connect(b);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(b.ai).canPlaySa(spell(b.ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(b.ai, CARD));
    }

    @Test
    public void dryRunTargetsOurWorstAndTheirBest() {
        // red before the fix: not willing (CantPlayAi with one target)
        Board b = board();
        connect(b);
        SpellAbility etb = preparedEtb(b.ai, spell(b.ai, CARD).getHostCard());
        AssertJUnit.assertTrue("the not mandatory dry run declined",
                SpellApiToAi.Converter.get(etb).doTriggerNoCostWithSubs(b.ai, etb, false).willingToPlay());
        AssertJUnit.assertEquals(set(b.tappedMountain, b.commandTower), new HashSet<>(etb.getTargets().getTargetCards()));
    }

    @Test
    public void mandatoryResolutionTargetsOurWorstLand() {
        // red before the fix: the stock mandatory loop picked our last land, Cinder Glade (getMostExpensivePermanentAI's
        // >=), and a random land of the opponent. The board is unconnected, so this is also the closed-gate mandatory
        // case: the real trigger takes the rule's targets whatever the gate says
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
        // the hint gate: the connected board with the enters trigger's AILogic removed takes the stock loop, which lists
        // only our own lands and stops after one target of two (CantPlayAi), as before the fix
        Board b = board();
        connect(b);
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

    @Test
    public void refusesWhenWeDidNotAttack() {
        Board b = board();
        assertRefused(b);
    }

    @Test
    public void refusesWhenOurAttackerWasBlocked() {
        // our Grizzly Bears and theirs deal combat damage to each other: no player was dealt combat damage
        Board b = board();
        Card ours = addCard("Grizzly Bears", b.ai);
        Card blocker = addCard("Grizzly Bears", b.opponent);
        CardDamageTable dmg = new CardDamageTable();
        dmg.put(ours, blocker, 2);
        dmg.put(blocker, ours, 2);
        b.game.getAction().dealDamage(true, dmg, new CardDamageTable(), new GameEntityCounterTable(), null);
        AssertJUnit.assertEquals("setup: the opponent was dealt no combat damage", 0, b.opponent.getAssignedCombatDamage());
        assertRefused(b);
    }

    @Test
    public void refusesWhenWeOnlyHitAPlaneswalker() {
        Board b = board();
        Card jace = addCard("Jace Beleren", b.opponent);
        jace.setCounters(CounterEnumType.LOYALTY, 3);
        Card bears = addCard("Grizzly Bears", b.ai);
        CardDamageTable dmg = new CardDamageTable();
        dmg.put(bears, jace, 2);
        b.game.getAction().dealDamage(true, dmg, new CardDamageTable(), new GameEntityCounterTable(), null);
        AssertJUnit.assertEquals("setup: the opponent was dealt no combat damage", 0, b.opponent.getAssignedCombatDamage());
        assertRefused(b);
    }

    @Test
    public void refusesAfterNoncombatDamageOnly() {
        Board b = board();
        Card bears = addCard("Grizzly Bears", b.ai);
        CardDamageTable dmg = new CardDamageTable();
        dmg.put(bears, b.opponent, 2);
        b.game.getAction().dealDamage(false, dmg, new CardDamageTable(), new GameEntityCounterTable(), null);
        AssertJUnit.assertEquals("setup: the opponent was dealt noncombat damage", 2, b.opponent.getAssignedDamage());
        AssertJUnit.assertEquals("setup: the opponent was dealt no combat damage", 0, b.opponent.getAssignedCombatDamage());
        assertRefused(b);
    }

    @Test
    public void refusesAHitFromAnEarlierTurn() {
        Board b = board();
        connect(b);
        b.game.onCleanupPhase();
        moveToMain2(b.game, b.ai);
        AssertJUnit.assertEquals("setup: the cleanup cleared the hit", 0, b.opponent.getAssignedCombatDamage());
        assertRefused(b);
    }

    @Test
    public void refusesOutsideOurTurn() {
        Board b = board();
        connect(b);
        b.game.getPhaseHandler().devModeSet(PhaseType.MAIN2, b.opponent);
        AssertJUnit.assertEquals("setup: the hit is still recorded", 2, b.opponent.getAssignedCombatDamage());
        SpellAbility cast = spell(b.ai, CARD);
        AssertJUnit.assertFalse("the enters dry run approved in the opponent's turn",
                brains(b.ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertFalse("the gate opened in the opponent's turn", CountersPutAi.ourCreatureConnectedThisTurn(b.ai));
    }

    @Test
    public void theMandatoryTriggerTargetsByTheRuleWhenTheGateIsClosed() {
        Board b = board();
        SpellAbility etb = preparedEtb(b.ai, spell(b.ai, CARD).getHostCard());
        AssertJUnit.assertFalse("the not mandatory dry run approved with the gate closed",
                SpellApiToAi.Converter.get(etb).doTriggerNoCostWithSubs(b.ai, etb, false).willingToPlay());
        SpellAbility etb2 = preparedEtb(b.ai, spell(b.ai, CARD).getHostCard());
        AssertJUnit.assertTrue("the mandatory trigger declined",
                SpellApiToAi.Converter.get(etb2).doTriggerNoCostWithSubs(b.ai, etb2, true).willingToPlay());
        AssertJUnit.assertEquals(set(b.tappedMountain, b.commandTower), new HashSet<>(etb2.getTargets().getTargetCards()));
    }

    @Test
    public void aCopiedGameAnswersAsTheRealOne() {
        Board b = board();
        connect(b);
        AiPlayDecision real = brains(b.ai).canPlaySa(spell(b.ai, CARD));
        Game copy = new GameCopier(b.game).makeCopy();
        Player cAi = copy.getPlayer(b.ai.getId());
        AiPlayDecision copied = brains(cAi).canPlaySa(spell(cAi, CARD));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, copied);
        AssertJUnit.assertEquals("the copy answered otherwise than the real game", real, copied);
        AssertJUnit.assertTrue("the copy's gate is closed", CountersPutAi.ourCreatureConnectedThisTurn(cAi));

        Board u = board();
        AiPlayDecision realClosed = brains(u.ai).canPlaySa(spell(u.ai, CARD));
        Game copy2 = new GameCopier(u.game).makeCopy();
        Player cAi2 = copy2.getPlayer(u.ai.getId());
        AiPlayDecision copiedClosed = brains(cAi2).canPlaySa(spell(cAi2, CARD));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, copiedClosed);
        AssertJUnit.assertEquals("the unconnected copy answered otherwise than the real game", realClosed, copiedClosed);
        AssertJUnit.assertFalse("the unconnected copy's gate is open", CountersPutAi.ourCreatureConnectedThisTurn(cAi2));
    }

    @Test
    public void podOffersAfterOurCreatureHitOneOpponent() {
        Pod p = pod();
        Card bears = addCard("Grizzly Bears", p.ai);
        CardDamageTable dmg = new CardDamageTable();
        dmg.put(bears, p.first, 2);
        p.game.getAction().dealDamage(true, dmg, new CardDamageTable(), new GameEntityCounterTable(), null);
        AssertJUnit.assertEquals("setup: player 0 was dealt combat damage", 2, p.first.getAssignedCombatDamage());
        AssertJUnit.assertEquals("setup: player 2 was dealt none", 0, p.third.getAssignedCombatDamage());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(p.ai).canPlaySa(spell(p.ai, CARD)));
        SpellAbility etb = preparedEtb(p.ai, spell(p.ai, CARD).getHostCard());
        AssertJUnit.assertTrue("the not mandatory dry run declined in the pod",
                SpellApiToAi.Converter.get(etb).doTriggerNoCostWithSubs(p.ai, etb, false).willingToPlay());
        AssertJUnit.assertEquals(set(p.tappedMountain, p.commandTower, p.temple),
                new HashSet<>(etb.getTargets().getTargetCards()));
    }

    @Test
    public void podRefusesWhenOnlyWeWereHit() {
        Pod p = pod();
        Card theirBears = addCard("Grizzly Bears", p.third);
        CardDamageTable dmg = new CardDamageTable();
        dmg.put(theirBears, p.ai, 2);
        p.game.getAction().dealDamage(true, dmg, new CardDamageTable(), new GameEntityCounterTable(), null);
        AssertJUnit.assertEquals("setup: we were dealt combat damage", 2, p.ai.getAssignedCombatDamage());
        AssertJUnit.assertEquals("setup: player 0 was dealt none", 0, p.first.getAssignedCombatDamage());
        AssertJUnit.assertEquals("setup: player 2 was dealt none", 0, p.third.getAssignedCombatDamage());
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(p.ai).canPlaySa(spell(p.ai, CARD)));
        AssertJUnit.assertFalse("the gate opened on a hit we took", CountersPutAi.ourCreatureConnectedThisTurn(p.ai));
    }

    @Test
    public void refusesAnUnpayableWindowDrawingNothingMore() throws ReflectiveOperationException {
        // four of the five untapped Mountains tapped: one Mountain and Cinder Glade make two against {4}{R}
        Board b = board();
        for (int i = 0; i < 4; i++) {
            b.untappedMountains.get(i).setTapped(true);
        }
        connect(b);
        long evaluation = canPlaySaDraws(b.ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(b.ai, CARD));
        AssertJUnit.assertEquals("the refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void theDryRunDeclinesWhenAnOpponentHasNoLand() {
        // the target number: our creature connected (the gate open, our Main 2) and we control lands, but the opponent
        // controls none, so the rule finds our land alone, one target of the two TargetMin$ OneEach asks; the not
        // mandatory dry run declines and leaves no target
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCards("Mountain", 5, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        Card bears = addCard("Grizzly Bears", ai);
        CardDamageTable dmg = new CardDamageTable();
        dmg.put(bears, opponent, 2);
        game.getAction().dealDamage(true, dmg, new CardDamageTable(), new GameEntityCounterTable(), null);
        AssertJUnit.assertTrue("setup: the gate is closed", CountersPutAi.ourCreatureConnectedThisTurn(ai));
        AssertJUnit.assertTrue("setup: the opponent controls a land", opponent.getLandsInPlay().isEmpty());
        SpellAbility etb = preparedEtb(ai, spell(ai, CARD).getHostCard());
        AssertJUnit.assertFalse("the not mandatory dry run approved with a target short; targets "
                + etb.getTargets().getTargetCards(),
                SpellApiToAi.Converter.get(etb).doTriggerNoCostWithSubs(ai, etb, false).willingToPlay());
        AssertJUnit.assertTrue("targets left: " + etb.getTargets().getTargetCards(), etb.getTargets().isEmpty());
    }

    @Test
    public void theFloorStandsAsideWhereTheTriggerIsDisabled() throws ReflectiveOperationException {
        // the board of refusesAnUnpayableWindowDrawingNothingMore with Encroaching Mycosynth (Turf War in our hand is an
        // artifact) and Doorkeeper Thrull (artifacts entering cause no trigger): the enters trigger is disabled, so A's
        // dry run answered true and A went on to canPayCost and its draws; the floor must not answer first
        Board b = board();
        for (int i = 0; i < 4; i++) {
            b.untappedMountains.get(i).setTapped(true);
        }
        addCard("Encroaching Mycosynth", b.ai);
        addCard("Doorkeeper Thrull", b.ai);
        b.game.getAction().checkStaticAbilities();
        connect(b);
        Card host = spell(b.ai, CARD).getHostCard();
        AssertJUnit.assertTrue("setup: Turf War in hand is no artifact", host.isArtifact());
        AssertJUnit.assertTrue("setup: the enters trigger is not disabled", SpecialCardAi.TurfWar.triggerDisabled(host));
        long evaluation = canPlaySaDraws(b.ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(b.ai, CARD));
        long drawn = MyRandom.callCount() - before;
        AssertJUnit.assertTrue("canPayCost drew nothing beyond canPlaySa (" + drawn + " vs " + evaluation + ")",
                drawn > evaluation);
    }

    // the three refusals of a closed gate: the gate, the enters dry run and canPlaySa
    private static void assertRefused(Board b) {
        SpellAbility cast = spell(b.ai, CARD);
        AssertJUnit.assertFalse("the enters dry run approved with the gate closed",
                brains(b.ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(b.ai).canPlaySa(spell(b.ai, CARD)));
        AssertJUnit.assertFalse("the gate opened", CountersPutAi.ourCreatureConnectedThisTurn(b.ai));
    }

    // our Grizzly Bears deals 2 combat damage to the opponent, as Combat.dealAssignedDamage does (a null Combat)
    private void connect(Board b) {
        Card bears = addCard("Grizzly Bears", b.ai);
        CardDamageTable dmg = new CardDamageTable();
        dmg.put(bears, b.opponent, 2);
        b.game.getAction().dealDamage(true, dmg, new CardDamageTable(), new GameEntityCounterTable(), null);
        AssertJUnit.assertEquals("setup: our creature connected", 2, b.opponent.getAssignedCombatDamage());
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
    }

    // ai: player 1 on the Default profile in its own Main 2: a tapped Mountain, five untapped Mountains, then Cinder
    // Glade (untapped) last; the opponent (player 0): three Plains, then Command Tower; Turf War in the AI's hand
    private Board board() {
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
        addCards("Plains", 3, b.opponent);
        b.commandTower = addCard("Command Tower", b.opponent);
        addCardToZone(CARD, b.ai, ZoneType.Hand);
        moveToMain2(game, b.ai);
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

    // three players: ai = player 1 (Default profile) with board()'s lands; player 0 three Plains and Command Tower;
    // player 2 two Islands and Temple of Mystery; Turf War in the AI's hand, the AI's own Main 2
    private Pod pod() {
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
        addCards("Plains", 3, p.first);
        p.commandTower = addCard("Command Tower", p.first);
        addCards("Island", 2, p.third);
        p.temple = addCard("Temple of Mystery", p.third);
        addCardToZone(CARD, p.ai, ZoneType.Hand);
        moveToMain2(game, p.ai);
        return p;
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
