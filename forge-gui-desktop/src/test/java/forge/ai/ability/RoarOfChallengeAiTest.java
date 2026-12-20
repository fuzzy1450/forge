package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiBlockController;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.simulation.GameCopier;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.combat.Combat;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Roar of Challenge (dead-card batch 6, row 18, second writing; Fynn Is Fun 03c09389). "All creatures able to block
 * target creature this turn do so. Ferocious: that creature gains indestructible until end of turn if you control a
 * creature with power 4 or greater." ({2}{G} Sorcery, AI:RemoveDeck:All.) Under Flat MC a hinted card with no
 * RemoveDeckFilter.readmit row is a rollouts-only play (AiController.isFlatMcOnlyPlay), and discovery never offers a
 * Pump sorcery, so the owner almost never cast it; and nothing in the stock attack declaration reads the lure, so a
 * lured creature was often kept home. The fix is SpecialCardAi.RoarOfChallenge: a readmit row and a PumpAi name gate
 * for the owner's hand cast in our own Main 1 with an empty stack and one opponent, targeting a creature whose forced
 * blocks favour it (a combat model that counts first strike, double strike, protection and the worth of a deathtouch
 * trade), and steerAttack, a statement in AiController.declareAttackers that sends the lured creature and the
 * attackers the lure frees once our Roar reached our graveyard this turn. Red before the fix (against a shell whose
 * readmit and isOwnHandCast answer false, pick null, steerAttack nothing): luresWithFerociousTarget,
 * readmittedAndWalkApprovesInMainOne, luresWithDeathtouchKillingThree, luresWithAFourPowerVanillaUnderFerocious,
 * luresAWallToFreeAnotherAttacker, steerSendsTheLuredCreature, opponentBlocksTheLuredAttackerWithAll,
 * copyKeepsTheLureAndTheSteer, steerSendsTheFreedAttacker, steerKeepsAnAttackerAnUnforcedBlockerCanMeet and
 * resolvedRoarOpensTheSteer. The rest are guards, green before and after; the stock answers are printed in the
 * messages of the red cases.
 */
public class RoarOfChallengeAiTest extends AITest {

    private static final String CARD = "Roar of Challenge";
    private static final String BEARS = "Grizzly Bears";
    private static final String FEROX = "Axebane Ferox";
    private static final String DUO = "Daggerfang Duo";
    private static final String MASTODON = "Siege Mastodon";

    @Test
    public void luresWithFerociousTarget() throws ReflectiveOperationException {
        // a guard on the old picker, red against the shell: Axebane Ferox (4/4 deathtouch) makes us ferocious, so it is
        // indestructible against two Grizzly Bears and kills both (rank 2, two kills); our Bears kill one (rank 2)
        Player ai = setup();
        Card ferox = ferociousBoard(ai);
        SpellAbility roar = spell(ai, CARD);
        AiPlayDecision decision = canPlayAndPayFor(ai, roar);
        String answer = decision + " target " + roar.getTargets().getTargetCards();
        AssertJUnit.assertTrue("not readmitted; canPlayAndPayFor " + answer,
                SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
        AssertJUnit.assertEquals(ferox, SpecialCardAi.RoarOfChallenge.pick(ai));
        AssertJUnit.assertEquals(answer, AiPlayDecision.WillPlay, decision);
        AssertJUnit.assertEquals(List.of(ferox), new ArrayList<>(roar.getTargets().getTargetCards()));
    }

    @Test
    public void refusesAnEvenDeathtouchTrade() {
        // the worth rule: Gifted Aetherborn (2/3 deathtouch) alone against three Grizzly Bears dies to their 6 damage
        // and kills two worth 161 each; minus the cheapest that leaves 161, below the Aetherborn's 216
        Player ai = setup();
        Player opp = opponent(ai);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        creature("Gifted Aetherborn", ai);
        for (int i = 0; i < 3; i++) {
            creature(BEARS, opp);
        }
        atMainOne(ai);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.RoarOfChallenge.pick(ai));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
    }

    @Test
    public void luresWithAFourPowerVanillaUnderFerocious() {
        // the Ferocious boundary: Rumbling Baloth (vanilla 4/4, no deathtouch) has power exactly 4, so we are ferocious
        // and it is indestructible against two Grizzly Bears (4 damage, not below its toughness) and kills both
        // (rank 2, two kills); our Bears kill one (rank 2). Without Ferocious nothing survives and pick is null
        Player ai = setup();
        Player opp = opponent(ai);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        Card baloth = creature("Rumbling Baloth", ai);
        creature(BEARS, ai);
        creature(BEARS, opp);
        creature(BEARS, opp);
        atMainOne(ai);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertEquals(baloth, SpecialCardAi.RoarOfChallenge.pick(ai));
        AssertJUnit.assertTrue(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
    }

    @Test
    public void refusesWhenTheBlockersExactlyKillTheTarget() {
        // the survival boundary: our Hill Giant (3/3) alone, no creature of power 4 (no Ferocious), against Grizzly Bears
        // and Llanowar Elves: their 3 damage equals its toughness, so it dies (though it would kill both)
        Player ai = setup();
        Player opp = opponent(ai);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        creature("Hill Giant", ai);
        creature(BEARS, opp);
        creature("Llanowar Elves", opp);
        atMainOne(ai);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.RoarOfChallenge.pick(ai));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
    }

    @Test
    public void luresAWallToFreeAnotherAttacker() {
        // the rank-2 clause "or frees another attacker": our Siege Mastodon (3/5) and Grizzly Bears against Wall of Stone
        // (0/8 defender) alone. Neither kills the Wall, each survives it and leaves the other free to attack (rank 2,
        // zero kills); the Mastodon is the better creature
        Player ai = setup();
        Player opp = opponent(ai);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        Card mastodon = creature(MASTODON, ai);
        creature(BEARS, ai);
        creature("Wall of Stone", opp);
        atMainOne(ai);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertEquals(mastodon, SpecialCardAi.RoarOfChallenge.pick(ai));
        AssertJUnit.assertTrue(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
    }

    @Test
    public void refusesWhenTheTargetDiesToDeathtouch() throws ReflectiveOperationException {
        // a guard: our Grizzly Bears against Fang of Shigeki (1/1 deathtouch): it kills the Fang and dies to it
        Player ai = setup();
        Player opp = opponent(ai);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        creature(BEARS, ai);
        creature("Fang of Shigeki", opp);
        atMainOne(ai);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.RoarOfChallenge.pick(ai));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
        AiPlayDecision decision = canPlayAndPayFor(ai, roar);
        AssertJUnit.assertTrue("a lure onto a deathtouch blocker: " + decision, decision != AiPlayDecision.WillPlay);
    }

    @Test
    public void refusesWithNoBlocker() {
        // a guard: the opponent has no creature, so nothing can be lured
        Player ai = setup();
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        creature(FEROX, ai);
        creature(BEARS, ai);
        atMainOne(ai);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.RoarOfChallenge.pick(ai));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
    }

    @Test
    public void refusesInMainTwo() throws ReflectiveOperationException {
        // a guard: the board of luresWithFerociousTarget after combat
        Player ai = setup();
        ferociousBoard(ai);
        moveToMain2(ai.getGame(), ai);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
        AiPlayDecision decision = canPlayAndPayFor(ai, roar);
        AssertJUnit.assertTrue("a lure in our Main 2: " + decision, decision != AiPlayDecision.WillPlay);
    }

    @Test
    public void refusesUnpayable() throws ReflectiveOperationException {
        // a guard: the board of luresWithFerociousTarget with two Forests for {2}{G}
        Player ai = setup();
        Player opp = opponent(ai);
        addCards("Forest", 2, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        creature(FEROX, ai);
        creature(BEARS, ai);
        creature(BEARS, opp);
        creature(BEARS, opp);
        atMainOne(ai);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
        AiPlayDecision decision = canPlayAndPayFor(ai, roar);
        AssertJUnit.assertTrue("an unpayable lure: " + decision, decision != AiPlayDecision.WillPlay);
    }

    @Test
    public void readmittedAndWalkApprovesInMainOne() throws ReflectiveOperationException {
        // red before the fix: the board of luresWithFerociousTarget under Flat MC; the cast is a rollouts-only play and
        // the walk never approves it
        Player ai = setup();
        ferociousBoard(ai);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertFalse("the cast is still a rollouts-only play", brains(ai).isFlatMcOnlyPlay(roar));
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(roar), extras);
        AssertJUnit.assertTrue("the walk did not approve the cast; approved " + approved + ", discovered " + extras,
                approved.contains(roar));
        AssertJUnit.assertFalse("the cast is in the extras: " + extras, extras.contains(roar));
    }

    @Test
    public void refusesInAPod() {
        // a guard: the board of luresWithFerociousTarget with a third player; picking a defender among several
        // opponents draws a random number, so the rule answers null
        Game game = initAndCreateThreePlayerGame();
        game.AI_FLAT_MONTE_CARLO = true;
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        AssertJUnit.assertTrue("not a pod", ai.getOpponents().size() > 1);
        Card ferox = ferociousBoard(ai);
        AssertJUnit.assertNotNull(ferox);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.RoarOfChallenge.pick(ai));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
    }

    @Test
    public void tauntingChallengeKeepsTheStockPath() {
        // a guard: Taunting Challenge (the same lure, no Ferocious) is not this card's hand cast
        Player ai = setup();
        addCards("Forest", 3, ai);
        addCardToZone("Taunting Challenge", ai, ZoneType.Hand);
        atMainOne(ai);
        SpellAbility taunting = spell(ai, "Taunting Challenge");
        AssertJUnit.assertFalse(SpecialCardAi.RoarOfChallenge.isOwnHandCast(ai, taunting));
    }

    @Test
    public void luresWithDeathtouchKillingThree() throws ReflectiveOperationException {
        // a guard on the old picker, red against the shell: Daggerfang Duo (3/2 deathtouch) alone against three
        // Grizzly Bears dies but kills all three: 483 - 161 = 322 > 206 (rank 1)
        Player ai = setup();
        Card duo = duoBoard(ai);
        atMainOne(ai);
        SpellAbility roar = spell(ai, CARD);
        AiPlayDecision decision = canPlayAndPayFor(ai, roar);
        String answer = decision + " target " + roar.getTargets().getTargetCards();
        AssertJUnit.assertTrue("not readmitted; canPlayAndPayFor " + answer,
                SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
        AssertJUnit.assertEquals(duo, SpecialCardAi.RoarOfChallenge.pick(ai));
        AssertJUnit.assertEquals(answer, AiPlayDecision.WillPlay, decision);
        AssertJUnit.assertEquals(List.of(duo), new ArrayList<>(roar.getTargets().getTargetCards()));
    }

    @Test
    public void refusesALureIntoTwoTokens() {
        // the worth rule: Daggerfang Duo alone against two 1/1 Soldier tokens dies to their 2 damage; two kills give
        // 212 - 106 = 106 < 206
        Player ai = setup();
        Player opp = opponent(ai);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        creature(DUO, ai);
        for (int i = 0; i < 2; i++) {
            addToken("w_1_1_soldier", opp).setSickness(false);
        }
        atMainOne(ai);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.RoarOfChallenge.pick(ai));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
    }

    @Test
    public void refusesWhenAFirstStrikerKillsTheTargetFirst() {
        // first strike: Daggerfang Duo alone against Benalish Knight (2/2 first strike) and two Grizzly Bears; the
        // Knight's 2 first-strike damage reaches the Duo's 2 and the Duo deals none
        Player ai = setup();
        Player opp = opponent(ai);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        creature(DUO, ai);
        creature("Benalish Knight", opp);
        creature(BEARS, opp);
        creature(BEARS, opp);
        atMainOne(ai);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.RoarOfChallenge.pick(ai));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
    }

    @Test
    public void refusesWhenADoubleStrikerKillsTheTarget() {
        // double strike: Siege Mastodon (3/5) alone against Hearthfire Hobgoblin (2/2 double strike) and Llanowar Elves:
        // 2 + 2 + 1 = 5 reaches its toughness
        Player ai = setup();
        Player opp = opponent(ai);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        creature(MASTODON, ai);
        creature("Hearthfire Hobgoblin", opp);
        creature("Llanowar Elves", opp);
        atMainOne(ai);
        AssertJUnit.assertNull(SpecialCardAi.RoarOfChallenge.pick(ai));
    }

    @Test
    public void refusesWhenTheOnlyKillIsProtected() {
        // protection: Siege Mastodon (white) alone against Black Knight (protection from white) survives, but deals the
        // Knight no damage: no kill, and nothing is freed
        Player ai = setup();
        Player opp = opponent(ai);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        creature(MASTODON, ai);
        creature("Black Knight", opp);
        atMainOne(ai);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.RoarOfChallenge.pick(ai));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
    }

    @Test
    public void refusesWhenTheCrackBackIsLethal() {
        // the crack-back: the board of luresWithDeathtouchKillingThree at 6 life; the Bears' 6 power is not below it
        Player ai = setup();
        Card duo = duoBoard(ai);
        ai.setLife(6, null);
        atMainOne(ai);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.RoarOfChallenge.pick(ai));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
        lure(duo);
        roarResolved(ai);
        Combat combat = atDeclareAttackers(ai);
        SpecialCardAi.RoarOfChallenge.steerAttack(ai, combat);
        AssertJUnit.assertTrue("attackers " + combat.getAttackers(), combat.getAttackers().isEmpty());
    }

    @Test
    public void steerSendsTheLuredCreature() {
        // red before the fix: Daggerfang Duo lured and Roar resolved, against three Grizzly Bears (rank 1); the steer
        // sends it, and so does our whole declaration
        Player ai = setup();
        Player opp = opponent(ai);
        Card duo = duoBoard(ai);
        lure(duo);
        Combat combat = atDeclareAttackers(ai);
        roarResolved(ai);
        Combat combat2 = new Combat(ai);
        ai.getController().declareAttackers(ai, combat2);
        String declared = "declareAttackers " + combat2.getAttackers();
        SpecialCardAi.RoarOfChallenge.steerAttack(ai, combat);
        AssertJUnit.assertTrue("the steer did not send the Duo; " + declared, combat.isAttacking(duo, opp));
        AssertJUnit.assertTrue("the declaration did not send the Duo; " + declared, combat2.isAttacking(duo, opp));
    }

    @Test
    public void opponentBlocksTheLuredAttackerWithAll() {
        // red before the fix (the steer sends nothing against the shell): the combat of steerSendsTheLuredCreature
        // after the steer; every Bear must block the Duo
        Player ai = setup();
        Player opp = opponent(ai);
        Card duo = duoBoard(ai);
        lure(duo);
        Combat combat = atDeclareAttackers(ai);
        roarResolved(ai);
        SpecialCardAi.RoarOfChallenge.steerAttack(ai, combat);
        AssertJUnit.assertTrue("the steer did not send the Duo", combat.isAttacking(duo, opp));
        ai.getGame().getPhaseHandler().setCombat(combat);
        new AiBlockController(opp, false).assignBlockersForCombat(combat);
        for (Card b : opp.getCreaturesInPlay()) {
            AssertJUnit.assertTrue(b + " does not block the Duo; blockers " + combat.getBlockers(duo),
                    combat.isBlocking(b, duo));
        }
    }

    @Test
    public void steerNeedsRoarThisTurn() {
        // a guard: the board of steerSendsTheLuredCreature with no Roar in our graveyard
        Player ai = setup();
        Card duo = duoBoard(ai);
        lure(duo);
        Combat combat = atDeclareAttackers(ai);
        SpecialCardAi.RoarOfChallenge.steerAttack(ai, combat);
        AssertJUnit.assertTrue("attackers " + combat.getAttackers(), combat.getAttackers().isEmpty());
    }

    @Test
    public void steerIgnoresAnEarlierTurnsRoar() {
        // a guard: the Roar in our graveyard went there the turn before
        Player ai = setup();
        Card duo = duoBoard(ai);
        lure(duo);
        Combat combat = atDeclareAttackers(ai);
        Card roar = addCardToZone(CARD, ai, ZoneType.Graveyard);
        roar.setTurnInZone(ai.getGame().getPhaseHandler().getTurn() - 1);
        SpecialCardAi.RoarOfChallenge.steerAttack(ai, combat);
        AssertJUnit.assertTrue("attackers " + combat.getAttackers(), combat.getAttackers().isEmpty());
    }

    @Test
    public void steerLeavesATargetTheBoardTurnedAgainst() {
        // a guard: Grizzly Bears lured and Roar resolved, against Fang of Shigeki (rank 0)
        Player ai = setup();
        Player opp = opponent(ai);
        Card bears = creature(BEARS, ai);
        creature("Fang of Shigeki", opp);
        lure(bears);
        Combat combat = atDeclareAttackers(ai);
        roarResolved(ai);
        SpecialCardAi.RoarOfChallenge.steerAttack(ai, combat);
        AssertJUnit.assertTrue("attackers " + combat.getAttackers(), combat.getAttackers().isEmpty());
    }

    @Test
    public void copyKeepsTheLureAndTheSteer() {
        // red before the fix (the steer sends nothing against the shell): the board of steerSendsTheLuredCreature,
        // copied as the rollouts copy it; the copied Duo keeps the lure and the copy's steer sends it
        Player ai = setup();
        Card duo = duoBoard(ai);
        lure(duo);
        atDeclareAttackers(ai);
        roarResolved(ai);
        Game copy = new GameCopier(ai.getGame()).makeCopy();
        Player copyAi = copy.getPlayers().get(1);
        Player copyOpp = copy.getPlayers().get(0);
        Card copyDuo = findCardWithName(copy, DUO);
        AssertJUnit.assertTrue("the copied Duo lost the lure",
                copyDuo.hasStartOfKeyword(SpecialCardAi.RoarOfChallenge.LURE));
        Combat combat = new Combat(copyAi);
        SpecialCardAi.RoarOfChallenge.steerAttack(copyAi, combat);
        AssertJUnit.assertTrue("the copy's steer did not send the Duo; attackers " + combat.getAttackers(),
                combat.isAttacking(copyDuo, copyOpp));
    }

    @Test
    public void steerSendsTheFreedAttacker() {
        // red before the fix: Siege Mastodon (lured) and Grizzly Bears of ours against Hill Giant (3/3); the Mastodon
        // survives 3 < 5 and kills the Giant, which, forced onto it, can block no second creature: both attack
        Player ai = setup();
        Player opp = opponent(ai);
        Card mastodon = creature(MASTODON, ai);
        Card bears = creature(BEARS, ai);
        creature("Hill Giant", opp);
        atDeclareAttackers(ai);
        Combat stock = new Combat(ai);
        ai.getController().declareAttackers(ai, stock);
        String declared = "stock declareAttackers " + stock.getAttackers();
        lure(mastodon);
        roarResolved(ai);
        Combat combat = new Combat(ai);
        SpecialCardAi.RoarOfChallenge.steerAttack(ai, combat);
        AssertJUnit.assertTrue("the steer did not send the Mastodon; " + declared, combat.isAttacking(mastodon, opp));
        AssertJUnit.assertTrue("the steer did not send the freed Bears; " + declared, combat.isAttacking(bears, opp));
    }

    @Test
    public void steerKeepsAnAttackerAnUnforcedBlockerCanMeet() {
        // red before the fix (no pick against the shell): Serra Angel (lured) and Grizzly Bears of ours against Giant
        // Spider and Grizzly Bears. Before the lure the Angel is the pick (Ferocious, kills the Spider); the steer sends
        // it, and not our Bears: the opposing Bears can block ours and cannot block a flyer, so nothing forces them
        Player ai = setup();
        Player opp = opponent(ai);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        Card angel = creature("Serra Angel", ai);
        Card bears = creature(BEARS, ai);
        creature("Giant Spider", opp);
        creature(BEARS, opp);
        atMainOne(ai);
        AssertJUnit.assertEquals(angel, SpecialCardAi.RoarOfChallenge.pick(ai));
        lure(angel);
        Combat combat = atDeclareAttackers(ai);
        roarResolved(ai);
        SpecialCardAi.RoarOfChallenge.steerAttack(ai, combat);
        AssertJUnit.assertTrue("the steer did not send the Angel; attackers " + combat.getAttackers(),
                combat.isAttacking(angel, opp));
        AssertJUnit.assertFalse("the steer sent our Bears", combat.isAttacking(bears));
    }

    @Test
    public void steerLeavesABreathOfFuryHost() {
        // a guard: the board of steerSendsTheLuredCreature with Breath of Fury on the Duo
        Player ai = setup();
        Card duo = duoBoard(ai);
        addCard("Breath of Fury", ai).attachToEntity(duo, null);
        atMainOne(ai);
        AssertJUnit.assertNull(SpecialCardAi.RoarOfChallenge.pick(ai));
        lure(duo);
        Combat combat = atDeclareAttackers(ai);
        roarResolved(ai);
        SpecialCardAi.RoarOfChallenge.steerAttack(ai, combat);
        AssertJUnit.assertTrue("attackers " + combat.getAttackers(), combat.getAttackers().isEmpty());
    }

    @Test
    public void resolvedRoarOpensTheSteer() throws ReflectiveOperationException {
        // red before the fix, on the readmit line: the whole chain once, the engine granting the lure and stamping the
        // graveyard card: the cast, the resolution, the keyword, the gate, the attack, the forced blocks
        Player ai = setup();
        Player opp = opponent(ai);
        Game game = ai.getGame();
        Card duo = duoBoard(ai);
        atMainOne(ai);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertTrue("not readmitted", SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, roar));
        AssertJUnit.assertEquals(List.of(duo), new ArrayList<>(roar.getTargets().getTargetCards()));
        AssertJUnit.assertTrue("the cast was not played", ComputerUtil.handlePlayingSpellAbility(ai, roar, null));
        game.getStack().resolveStack();
        game.getAction().checkStateEffects(true);
        Card inGraveyard = null;
        for (Card c : ai.getCardsIn(ZoneType.Graveyard)) {
            if (CARD.equals(c.getName())) {
                inGraveyard = c;
            }
        }
        AssertJUnit.assertNotNull("Roar of Challenge is not in our graveyard", inGraveyard);
        AssertJUnit.assertEquals(game.getPhaseHandler().getTurn(), inGraveyard.getTurnInZone());
        AssertJUnit.assertTrue("the Duo has no lure", duo.hasStartOfKeyword(SpecialCardAi.RoarOfChallenge.LURE));
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_ATTACKERS, ai);
        Combat combat = new Combat(ai);
        SpecialCardAi.RoarOfChallenge.steerAttack(ai, combat);
        AssertJUnit.assertTrue("the steer did not send the Duo", combat.isAttacking(duo, opp));
        game.getPhaseHandler().setCombat(combat);
        new AiBlockController(opp, false).assignBlockersForCombat(combat);
        for (Card b : opp.getCreaturesInPlay()) {
            AssertJUnit.assertTrue(b + " does not block the Duo; blockers " + combat.getBlockers(duo),
                    combat.isBlocking(b, duo));
        }
    }

    @Test
    public void refusesUnderAGlobalAttackCap() {
        // the attack cap: the board of luresWithAFourPowerVanillaUnderFerocious with Silent Arbiter (no more than one
        // creature can attack each combat) on the opponent's side; the Baloth still survives and kills two, but the
        // cap could refuse the attackers the lure is for
        Player ai = setup();
        Player opp = opponent(ai);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        creature("Rumbling Baloth", ai);
        creature(BEARS, ai);
        creature(BEARS, opp);
        creature(BEARS, opp);
        creature("Silent Arbiter", opp);
        atMainOne(ai);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.RoarOfChallenge.pick(ai));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
    }

    @Test
    public void refusesAMenaceTargetWithOneBlocker() {
        // menace: our Boggart Brute (3/2 menace) alone against Llanowar Elves; it would survive the Elves and kill
        // them, but one creature cannot block a menace attacker, so the lure forces no block
        Player ai = setup();
        Player opp = opponent(ai);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        creature("Boggart Brute", ai);
        creature("Llanowar Elves", opp);
        atMainOne(ai);
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.RoarOfChallenge.pick(ai));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
    }

    @Test
    public void steerKeepsAnAttackerABlockerCanStillMeet() {
        // the board of steerSendsTheFreedAttacker with Brave the Sands on the opponent's side: the Hill Giant can block
        // an additional creature, so forced onto the Mastodon it can still block our Bears; the steer sends the
        // Mastodon and not the Bears
        Player ai = setup();
        Player opp = opponent(ai);
        Card mastodon = creature(MASTODON, ai);
        Card bears = creature(BEARS, ai);
        Card giant = creature("Hill Giant", opp);
        addCard("Brave the Sands", opp);
        ai.getGame().getAction().checkStateEffects(true);
        AssertJUnit.assertTrue("setup: the Giant can block no additional creature", giant.canBlockAdditional() > 0);
        atDeclareAttackers(ai);
        lure(mastodon);
        roarResolved(ai);
        Combat combat = new Combat(ai);
        SpecialCardAi.RoarOfChallenge.steerAttack(ai, combat);
        AssertJUnit.assertTrue("the steer did not send the Mastodon; attackers " + combat.getAttackers(),
                combat.isAttacking(mastodon, opp));
        AssertJUnit.assertFalse("the steer sent our Bears", combat.isAttacking(bears));
    }

    @Test
    public void refusesWithTheStackNotEmpty() {
        // the window: the board of luresWithFerociousTarget in our Main 1 with an opponent's Lightning Bolt on the stack
        Player ai = setup();
        Player opp = opponent(ai);
        Game game = ai.getGame();
        ferociousBoard(ai);
        Card bolt = createCard("Lightning Bolt", opp);
        bolt.setGameTimestamp(game.getNextTimestamp());
        game.getStackZone().add(bolt);
        SpellAbility spell = bolt.getFirstSpellAbility();
        spell.setActivatingPlayer(opp);
        spell.getTargets().add(ai);
        game.getStack().add(spell);
        AssertJUnit.assertFalse("setup: the stack is empty", game.getStack().isEmpty());
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
        AssertJUnit.assertEquals(AiPlayDecision.AnotherTime, SpecialCardAi.RoarOfChallenge.consider(ai, roar).decision());
        AssertJUnit.assertTrue("targets " + roar.getTargets().getTargetCards(), roar.getTargets().isEmpty());
    }

    @Test
    public void refusesWhenTheOnlyKillRegenerates() {
        // regeneration: our Hill Giant (3/3) alone against Drudge Skeletons (1/1) with a regeneration shield; the Giant
        // survives but kills nothing and frees no one
        Player ai = setup();
        Player opp = opponent(ai);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        creature("Hill Giant", ai);
        Card skeletons = creature("Drudge Skeletons", opp);
        skeletons.incShieldCount();
        atMainOne(ai);
        AssertJUnit.assertEquals(1, skeletons.getShieldCount());
        SpellAbility roar = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.RoarOfChallenge.pick(ai));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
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

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    // three Forests, the card in hand, our Axebane Ferox and Grizzly Bears, two Grizzly Bears for the opponent
    // (player 0), in our Main 1; answers the Ferox
    private Card ferociousBoard(Player ai) {
        Player opp = opponent(ai);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        Card ferox = creature(FEROX, ai);
        creature(BEARS, ai);
        creature(BEARS, opp);
        creature(BEARS, opp);
        atMainOne(ai);
        return ferox;
    }

    // three Forests, the card in hand, our Daggerfang Duo alone, three Grizzly Bears for the opponent; answers the Duo
    private Card duoBoard(Player ai) {
        Player opp = opponent(ai);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        Card duo = creature(DUO, ai);
        for (int i = 0; i < 3; i++) {
            creature(BEARS, opp);
        }
        return duo;
    }

    private Card creature(String name, Player p) {
        Card c = addCard(name, p);
        c.setSickness(false);
        return c;
    }

    // the lure Roar grants, put on by hand
    private static void lure(Card target) {
        target.addHiddenExtrinsicKeywords(target.getGame().getNextTimestamp(), 0,
                List.of(SpecialCardAi.RoarOfChallenge.LURE));
    }

    // a Roar of ours in our graveyard, stamped with this turn, as a resolved cast leaves it
    private void roarResolved(Player ai) {
        Card roar = addCardToZone(CARD, ai, ZoneType.Graveyard);
        roar.setTurnInZone(ai.getGame().getPhaseHandler().getTurn());
    }

    // our declare attackers step, and a fresh Combat for our declaration
    private static Combat atDeclareAttackers(Player ai) {
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_ATTACKERS, ai);
        return new Combat(ai);
    }

    private static void atMainOne(Player ai) {
        Game game = ai.getGame();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertTrue(game.getStack().isEmpty());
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

    private static AiPlayDecision canPlayAndPayFor(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        // the entry the playable list uses (private): canPlayFromHost for a spell, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }

    // the walk of AiController (chooseSpellAbilitiesToPlayFromList) over plays, as FlatMcReadmitTest's walk
    @SuppressWarnings("unchecked")
    private static List<SpellAbility> walk(Player ai, List<SpellAbility> plays, List<SpellAbility> extras)
            throws ReflectiveOperationException {
        Method m = AiController.class.getDeclaredMethod("chooseSpellAbilitiesToPlayFromList", List.class,
                boolean.class, int.class, List.class);
        m.setAccessible(true);
        return (List<SpellAbility>) m.invoke(brains(ai), new ArrayList<>(plays), true, 4, extras);
    }
}
