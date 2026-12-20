package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Roar of Challenge (dead-card batch 6, row 18; Fynn Is Fun 03c09389). "All creatures able to block target creature
 * this turn do so. Ferocious: that creature gains indestructible until end of turn if you control a creature with
 * power 4 or greater." ({2}{G} Sorcery, AI:RemoveDeck:All.) Under Flat MC a hinted card with no
 * RemoveDeckFilter.readmit row is a rollouts-only play (AiController.isFlatMcOnlyPlay), and discovery never offers a
 * Pump sorcery, so the owner almost never cast it. The fix is SpecialCardAi.RoarOfChallenge: a readmit row for the
 * owner's hand cast in our own Main 1 with an empty stack, one opponent, and a creature of ours that survives every
 * block the lure forces and kills a blocker or frees another attacker (rank 2), or has deathtouch and kills two
 * blockers or more (rank 1); and a PumpAi.checkApiLogic name gate that targets that creature. Red before the fix: the
 * readmit, isFlatMcOnlyPlay, walk and pick assertions of luresWithFerociousTarget, luresWithDeathtouchKillingTwo and
 * readmittedAndWalkApprovesInMainOne. The rest are guards, green before and after; the stock canPlayAndPayFor answer
 * of the red cases is printed in their readmit assertion's message.
 */
public class RoarOfChallengeAiTest extends AITest {

    private static final String CARD = "Roar of Challenge";
    private static final String BEARS = "Grizzly Bears";
    private static final String FEROX = "Axebane Ferox";

    @Test
    public void luresWithFerociousTarget() throws ReflectiveOperationException {
        // red before the fix: no readmit row, no pick. Axebane Ferox (4/4 deathtouch) makes us ferocious, so it is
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
    public void luresWithDeathtouchKillingTwo() throws ReflectiveOperationException {
        // red before the fix: Gifted Aetherborn (2/3 deathtouch) alone against three Grizzly Bears: it dies to their 6
        // damage but kills min(2, 3) = 2 of them (rank 1)
        Player ai = setup();
        Player opp = ai.getGame().getPlayers().get(0);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        Card aetherborn = creature("Gifted Aetherborn", ai);
        for (int i = 0; i < 3; i++) {
            creature(BEARS, opp);
        }
        atMainOne(ai);
        SpellAbility roar = spell(ai, CARD);
        AiPlayDecision decision = canPlayAndPayFor(ai, roar);
        String answer = decision + " target " + roar.getTargets().getTargetCards();
        AssertJUnit.assertTrue("not readmitted; canPlayAndPayFor " + answer,
                SpecialCardAi.RemoveDeckFilter.readmit(ai, roar));
        AssertJUnit.assertEquals(aetherborn, SpecialCardAi.RoarOfChallenge.pick(ai));
    }

    @Test
    public void luresWithAFourPowerVanillaUnderFerocious() {
        // the Ferocious boundary: Rumbling Baloth (vanilla 4/4, no deathtouch) has power exactly 4, so we are ferocious
        // and it is indestructible against two Grizzly Bears (4 damage, not below its toughness) and kills both
        // (rank 2, two kills); our Bears kill one (rank 2). Without Ferocious nothing survives and pick is null
        Player ai = setup();
        Player opp = ai.getGame().getPlayers().get(0);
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
        Player opp = ai.getGame().getPlayers().get(0);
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
        Player opp = ai.getGame().getPlayers().get(0);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        Card mastodon = creature("Siege Mastodon", ai);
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
        Player opp = ai.getGame().getPlayers().get(0);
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
        Player opp = ai.getGame().getPlayers().get(0);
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

    // ai: player 1 on the Default profile, Flat MC on
    private Player setup() {
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        AssertJUnit.assertTrue("Flat MC is off for the seat", brains(ai).flatMonteCarloActive());
        return ai;
    }

    // three Forests, the card in hand, our Axebane Ferox and Grizzly Bears, two Grizzly Bears for the opponent
    // (player 0), in our Main 1; answers the Ferox
    private Card ferociousBoard(Player ai) {
        Player opp = ai.getGame().getPlayers().get(0);
        addCards("Forest", 3, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        Card ferox = creature(FEROX, ai);
        creature(BEARS, ai);
        creature(BEARS, opp);
        creature(BEARS, opp);
        atMainOne(ai);
        return ferox;
    }

    private Card creature(String name, Player p) {
        Card c = addCard(name, p);
        c.setSickness(false);
        return c;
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
