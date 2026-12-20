package forge.ai.ability;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Overwrite the Multiverse (dead-card batch 6, row 3). "Exile all creatures. Empower Jace X, where X is the number of
 * creatures exiled this way." The root is the stock ChangeZoneAllAi Battlefield rule (not our Main 1, the opposing
 * creatures worth more than ours by BOUNCE_ALL_ELSEWHERE_CREAT_EVAL_DIFF, the run-away chance and the 80 percent coin);
 * its rider DB$ Empower met CannotPlayAi's unconditional chkDrawback refusal, so every wipe the root approved was
 * dropped. The fix answers the rider alone (SpecialCardAi.OverwriteTheMultiverse through EmpowerAi.chkDrawback). The
 * seat plays the Default profile, as the stored games do, with six Swamps. Red before the fix: riderApproved and
 * castsIntoAWideOpposingBoard. Guards, green before and after: the smaller board, Main 1, the resolution, Tam's
 * Resistance's Empower rider and the script's shape.
 */
public class OverwriteTheMultiverseAiTest extends AITest {

    private static final String CARD = "Overwrite the Multiverse";

    private static final class ZeroRandom extends java.util.Random {
        private static final long serialVersionUID = 1L;
        // Random.nextInt() is next(32) and nextFloat() is next(24) / 2^24, so 0 here makes every int and float 0.
        @Override
        protected int next(final int bits) {
            return 0;
        }
    }

    @Test
    public void riderApproved() {
        // red before the fix: CannotPlayAi.chkDrawback answered CantPlayAi for every Empower but Hexhaven Battalion's
        Player ai = setup(PhaseType.MAIN2, false, false, false);
        AbilitySub sub = hardCast(ai).getSubAbility();
        AssertJUnit.assertNotNull(sub);
        AssertJUnit.assertEquals(ApiType.Empower, sub.getApi());
        sub.setActivatingPlayer(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay,
                SpellApiToAi.Converter.get(sub).chkDrawbackWithSubs(ai, sub).decision());
    }

    @Test
    public void castsIntoAWideOpposingBoard() {
        // red before the fix: the root approves (Main 2, the opponent far ahead on board, chance and coin at 0) and the
        // rider's refusal made the whole spell CantPlayAi
        Player ai = setup(PhaseType.MAIN2, true, false, false);
        final Random previous = MyRandom.getRandom();
        try {
            MyRandom.setRandom(new ZeroRandom());
            AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(hardCast(ai)));
        } finally {
            MyRandom.setRandom(previous);
        }
    }

    @Test
    public void refusesAgainstASmallerBoard() {
        // a guard, green before and after: our Hill Giant against their Grizzly Bears, the stock board comparison
        // (ChangeZoneAllAi) refuses
        Player ai = setup(PhaseType.MAIN2, false, true, false);
        addCard("Grizzly Bears", ai.getGame().getPlayers().get(0));
        ai.getGame().getAction().checkStateEffects(true);
        final Random previous = MyRandom.getRandom();
        try {
            MyRandom.setRandom(new ZeroRandom());
            AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(hardCast(ai)));
        } finally {
            MyRandom.setRandom(previous);
        }
    }

    @Test
    public void refusesInMainOne() {
        // a guard, green before and after: the wide board in our Main 1 meets the stock TimingRestrictions, before the
        // coin, so no random source is set
        // (canPlaySa reports the root's refusal as CantPlayAi)
        Player ai = setup(PhaseType.MAIN1, true, false, false);
        SpellAbility cast = hardCast(ai);
        AssertJUnit.assertEquals(AiPlayDecision.TimingRestrictions,
                SpellApiToAi.Converter.get(cast).canPlayWithSubs(ai, cast).decision());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(hardCast(ai)));
    }

    @Test
    public void resolvesToATokenWithXLoyalty() {
        // a guard of what the rollouts resolve, green before and after: three opposing creatures and our Grizzly Bears
        // are exiled, and we control one Jace planeswalker token with four loyalty
        Player ai = setup(PhaseType.MAIN2, true, false, true);
        Game game = ai.getGame();
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, hardCast(ai), null));
        playUntilStackClear(game);
        for (Card c : game.getCardsIn(ZoneType.Battlefield)) {
            AssertJUnit.assertFalse("a creature is still on the battlefield: " + c, c.isCreature());
        }
        List<Card> jaces = new ArrayList<>();
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (c.isToken() && c.isPlaneswalker() && c.getType().hasSubtype("Jace")) {
                jaces.add(c);
            }
        }
        AssertJUnit.assertEquals(1, jaces.size());
        AssertJUnit.assertEquals(4, jaces.get(0).getCounters(CounterEnumType.LOYALTY));
    }

    @Test
    public void tamsResistanceRiderStillRefused() {
        // a neighbour guard, green before and after: another Empower rider under a spell root keeps CannotPlayAi
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCardToZone("Tam's Resistance", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        SpellAbility root = null;
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if ("Tam's Resistance".equals(c.getName())) {
                root = c.getFirstSpellAbility();
            }
        }
        AssertJUnit.assertNotNull(root);
        root.setActivatingPlayer(ai);
        AbilitySub empower = root.getSubAbility().getSubAbility();
        AssertJUnit.assertEquals(ApiType.Empower, empower.getApi());
        empower.setActivatingPlayer(ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi,
                SpellApiToAi.Converter.get(empower).chkDrawbackWithSubs(ai, empower).decision());
    }

    @Test
    public void scriptShape() {
        // a pin of the script the fix reads, green before and after
        Player ai = setup(PhaseType.MAIN2, false, false, false);
        SpellAbility root = hardCast(ai);
        AssertJUnit.assertEquals(ApiType.ChangeZoneAll, root.getApi());
        AssertJUnit.assertEquals("Creature", root.getParam("ChangeType"));
        AssertJUnit.assertEquals("Battlefield", root.getParam("Origin"));
        AssertJUnit.assertEquals("Exile", root.getParam("Destination"));
        AbilitySub empower = root.getSubAbility();
        AssertJUnit.assertEquals(ApiType.Empower, empower.getApi());
        AssertJUnit.assertEquals("X", empower.getParam("Num"));
        AssertJUnit.assertFalse(empower.hasParam("Defined"));
        AbilitySub cleanup = empower.getSubAbility();
        AssertJUnit.assertNotNull(cleanup);
        AssertJUnit.assertEquals(ApiType.Cleanup, cleanup.getApi());
    }

    // ai: player 1 on the Default profile in its own `phase`, six untapped Swamps, the card in hand; the opponent holds
    // Serra Angel, Hill Giant and Grizzly Bears when `wide`; the AI holds Hill Giant when `aiGiant` and Grizzly Bears
    // when `aiBears`
    private Player setup(PhaseType phase, boolean wide, boolean aiGiant, boolean aiBears) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCards("Swamp", 6, ai);
        if (wide) {
            addCard("Serra Angel", opp);
            addCard("Hill Giant", opp);
            addCard("Grizzly Bears", opp);
        }
        if (aiGiant) {
            addCard("Hill Giant", ai);
        }
        if (aiBears) {
            addCard("Grizzly Bears", ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(phase, ai);
        game.getAction().checkStateEffects(true);
        return ai;
    }

    // the hand cast: the card's SP$ ChangeZoneAll
    private static SpellAbility hardCast(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                for (SpellAbility sa : c.getAllPossibleAbilities(ai, true)) {
                    if (sa.isSpell() && sa.getApi() == ApiType.ChangeZoneAll) {
                        sa.setActivatingPlayer(ai);
                        return sa;
                    }
                }
            }
        }
        AssertJUnit.fail("no hand cast of " + CARD + " in hand");
        return null;
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }
}
