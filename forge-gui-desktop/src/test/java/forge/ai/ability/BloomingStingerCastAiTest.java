package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.Random;

import forge.ai.AIOption;
import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.simulation.LegalityGuard;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.keyword.Keyword;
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
 * Blooming Stinger (dead-card batch 6, row 10). Two vetoes kept it in hand: LegalityGuard.etbWithoutTarget with no
 * other creature of ours (its enters deathtouch grant has no target), and checkETBEffectsPreparedCard's dry run in
 * Main 2 (PumpAi finds no creature worth deathtouch after combat), both BadEtbEffects at saSideEffects; in Main 1
 * PermanentAi's hold (castPermanentInMain1 finds no reason) answered CantPlayAi. The script's AILogic$ Always lets the
 * dry run through (SpellAbilityAi.doTriggerNoCostWithSubs), a name skip in etbWithoutTarget lifts the first veto,
 * PlayMain1:TRUE lifts the hold while we control a creature, and the G1 floor in AiController.canPlayAndPayForFace
 * keeps the windows A vetoed draw-free. Guards, green before the fix and after: Main 1 with no creature, the stack-time
 * target, Torpor Orb beside a creature and a full_sim seat (both reached canPayCost in A), Toxic Scorpion's veto.
 */
public class BloomingStingerCastAiTest extends AITest {

    private static final String CARD = "Blooming Stinger";
    private static final String SCORPION = "Toxic Scorpion";

    @Test
    public void castsInMainTwoOnAnEmptyBoard() {
        // red before the fix: BadEtbEffects (etbWithoutTarget: no other creature of ours to aim at)
        Player ai = setup(CARD, 2, false, false);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void castsInMainTwoBesideAnotherCreature() throws ReflectiveOperationException {
        // red before the fix: BadEtbEffects (the dry run: PumpAi finds no creature worth deathtouch in Main 2)
        Player ai = setup(CARD, 2, true, false);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theEtbDryRunApproves() {
        // red before the fix: the dry run refused. Draw parity as a baseline: Toxic Scorpion (the same text, no hint) on
        // the same board draws what the Stinger draws, the hint changing only the answer after PumpAi's draws
        Player ai = setup(CARD, 2, true, false);
        SpellAbility cast = spell(ai, CARD);
        MyRandom.setRandom(new Random(0));
        long before = MyRandom.callCount();
        boolean approved = brains(ai).checkETBEffects(cast.getHostCard(), cast, null);
        long stingerDraws = MyRandom.callCount() - before;

        Player other = setup(SCORPION, 2, true, false);
        SpellAbility scorpion = spell(other, SCORPION);
        MyRandom.setRandom(new Random(0));
        before = MyRandom.callCount();
        brains(other).checkETBEffects(scorpion.getHostCard(), scorpion, null);
        long scorpionDraws = MyRandom.callCount() - before;

        AssertJUnit.assertTrue("the dry run refused the deathtouch grant", approved);
        AssertJUnit.assertEquals("the Stinger's dry run drew other than Toxic Scorpion's", scorpionDraws, stingerDraws);
    }

    @Test
    public void etbWithoutTargetSkipsByName() {
        // red before the fix: true (no other creature of ours, and the grant cannot target the host itself)
        Player ai = setup(CARD, 2, false, false);
        AssertJUnit.assertFalse(LegalityGuard.etbWithoutTarget(ai, spell(ai, CARD).getHostCard()));
    }

    @Test
    public void castsInMainOneBesideAnAttacker() {
        // red before the fix: CantPlayAi (PermanentAi's Main-2 hold, castPermanentInMain1 finding no reason)
        Player ai = setup(CARD, 2, true, false);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void mainOneBesideASickCreature() {
        // documents the accepted widening (PlayMain1:TRUE lifts the hold whenever we control any creature). Red before
        // the fix: CantPlayAi
        Player ai = setup(CARD, 2, true, true);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void mainOneWithNoCreatureKeepsTheWait() {
        // a guard, green before the fix and after: with no creature of ours PlayMain1:TRUE gives no reason
        Player ai = setup(CARD, 2, false, false);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void resolutionGivesTheAttackerDeathtouch() {
        // a guard, green before the fix and after: the mandatory trigger aims at our untapped Grizzly Bears
        Player ai = setup(CARD, 2, true, false);
        Game game = ai.getGame();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        Card bears = null;
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if ("Grizzly Bears".equals(c.getName())) {
                bears = c;
            }
        }
        AssertJUnit.assertNotNull(bears);
        AssertJUnit.assertFalse(bears.hasKeyword(Keyword.DEATHTOUCH));
        SpellAbility cast = spell(ai, CARD);
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, cast, null));
        playUntilStackClear(game);
        while (!game.isGameOver() && game.getStack().addAllTriggeredAbilitiesToStack()) {
            playUntilStackClear(game);
        }
        boolean stingerIn = false;
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            stingerIn |= CARD.equals(c.getName());
        }
        AssertJUnit.assertTrue("the Stinger is not on the battlefield", stingerIn);
        AssertJUnit.assertTrue("the Bears did not gain deathtouch", bears.hasKeyword(Keyword.DEATHTOUCH));
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // red before the fix: BadEtbEffects. One Forest cannot pay {1}{G}: G1 refuses, adding nothing to canPlaySa's draws
        Player ai = setup(CARD, 1, true, false);
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
        AssertJUnit.assertFalse(SpecialCardAi.CommanderCastCeiling.affordable(ai, spell(ai, CARD)));
    }

    @Test
    public void anEtbDisablingStaticBesideACreatureReachesCanPayCost() throws ReflectiveOperationException {
        // a guard, green before the fix and after: Torpor Orb turns the trigger off and the Bears give it a target, so
        // A's dry run answered true and A went on to canPayCost and its draws; the floor must not answer there. Also the
        // proof that the seat's canPayCost draws, so the floor tests discriminate
        Player ai = setup(CARD, 1, true, false);
        addCard("Torpor Orb", ai);
        AssertJUnit.assertTrue(SpecialCardAi.CyberdriveAwakener.triggerDisabled(spell(ai, CARD).getHostCard()));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        long drawn = MyRandom.callCount() - before;
        AssertJUnit.assertTrue("canPayCost drew nothing beyond canPlaySa (" + drawn + " vs " + evaluation + ")",
                drawn > evaluation);
    }

    @Test
    public void anEtbDisablingStaticOnAnEmptyBoardIsFloored() throws ReflectiveOperationException {
        // red before the fix: BadEtbEffects (etbWithoutTarget ignores Torpor Orb, so A vetoed here too); the floor
        // binds and draws nothing beyond canPlaySa
        Player ai = setup(CARD, 1, false, false);
        addCard("Torpor Orb", ai);
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void aFullSimulationSeatReachesCanPayCost() throws ReflectiveOperationException {
        // a guard, green before the fix and after: saSideEffects answered WillPlay before both vetoes on a full_sim
        // seat, in A too, and A went on to canPayCost: the floor must not answer there
        Player ai = setup(CARD, 1, true, false);
        brains(ai).setUseSimulation(AIOption.USE_FULL_SIMULATION);
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        long drawn = MyRandom.callCount() - before;
        AssertJUnit.assertTrue("canPayCost drew nothing beyond canPlaySa (" + drawn + " vs " + evaluation + ")",
                drawn > evaluation);
    }

    @Test
    public void theScriptCarriesItsHints() {
        // the lines the fix adds: AILogic$ Always on the trigger's ability (the TrigPump SVar, which
        // SpellAbilityAi.doTriggerNoCostWithSubs reads; a hint on the trigger line is read by nothing and fails here)
        // and PlayMain1:TRUE (ComputerUtil.castPermanentInMain1). An upstream rewrite that drops either fails by name
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        Card card = createCard(CARD, p);
        SpellAbility etb = etb(card);
        AssertJUnit.assertEquals(ApiType.Pump, etb.getApi());
        AssertJUnit.assertEquals("Always", etb.getParam("AILogic"));
        AssertJUnit.assertEquals("TRUE", createCard(CARD, p).getSVar("PlayMain1"));
    }

    @Test
    public void toxicScorpionKeepsTheVeto() {
        // a guard, green before the fix and after: the same text with no hint and no name skip
        Player ai = setup(SCORPION, 2, true, false);
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai, SCORPION)));
    }

    // ai: player 1 on the Default profile in its own Main 2, `forests` untapped Forests, `card` in hand, five Forests in
    // each library, and with `bears` a Grizzly Bears of ours (summoning sick when `sick`, else able to attack)
    private Player setup(String card, int forests, boolean bears, boolean sick) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < forests; i++) {
            addCard("Forest", ai);
        }
        if (bears) {
            addCard("Grizzly Bears", ai).setSickness(sick);
        }
        addCardToZone(card, ai, ZoneType.Hand);
        for (int i = 0; i < 5; i++) {
            addCardToZone("Forest", ai, ZoneType.Library);
            addCardToZone("Forest", opponent, ZoneType.Library);
        }
        moveToMain2(game, ai);
        return ai;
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

    // the ability of the card's one enters trigger
    private static SpellAbility etb(Card card) {
        SpellAbility found = null;
        for (Trigger t : card.getTriggers()) {
            if (t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Destination"))) {
                AssertJUnit.assertNull("more than one enters trigger on " + card, found);
                found = t.ensureAbility();
            }
        }
        AssertJUnit.assertNotNull("no enters trigger on " + card, found);
        return found;
    }

    // canPlaySa's draws for the cast, with the host's castSA set first as canPlayAndPayFor sets it before its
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
