package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Random;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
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
 * Nylea's Colossus (dead-card batch 6, row 11). AiController.checkETBEffectsPreparedCard dry-runs its constellation
 * pump (DB$ Pump, ValidTgts$ Creature, NumAtt$ Double, NumDef$ Double) as an optional trigger: PumpAi.doTriggerNoCost
 * reads "Double" as an undefined SVar, 0, and ComputerUtilCard.shouldPumpCard refuses a 0/0 pump with no keyword, so
 * every cast with a creature on the battlefield was BadEtbEffects at saSideEffects. The script's
 * AILogic$ Always lets the dry run through (SpellAbilityAi.doTriggerNoCostWithSubs); the floor in
 * AiController.canPlayAndPayForFace (G1, CantAfford) binds only outside SpecialCardAi.NyleasColossus.stockMayApprove,
 * where A's dry run could approve, and draws nothing beyond canPlaySa's own draws. The NyleasColossus members are read
 * by reflection, so the class compiles before the fix. Guard, green before the fix and after: the stack-time target (our
 * own creature). The Main 1 dry run with an attacker, a guard in the design, was red before the fix (see the case).
 */
public class NyleasColossusCastAiTest extends AITest {

    private static final String CARD = "Nylea's Colossus";
    private static final String HELPER = "forge.ai.SpecialCardAi$NyleasColossus";

    @Test
    public void castsInOurMainTwo() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects here
        Player ai = setup(7, true);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai));
    }

    @Test
    public void castsInMainTwoWithNoOtherCreature() {
        // red before the fix: an opposing Grizzly Bears is the only creature, so the rescue (no target at all) is shut
        Player ai = setup(7, false);
        addCard("Grizzly Bears", opponentOf(ai));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));
    }

    @Test
    public void theEtbDryRunApprovesInMainTwo() {
        // red before the fix: PumpAi.doTriggerNoCost answered CantPlayAi for the 0/0 pump
        Player ai = setup(7, true);
        SpellAbility cast = spell(ai);
        AssertJUnit.assertTrue("the dry run refused the pump",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // red before the fix: BadEtbEffects. Six Forests make six: G1 refuses {6}{G} in Main 2, outside the windows
        // where A's dry run could approve, and the refusal adds nothing to canPlaySa's draws
        Player ai = setup(6, true);
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
        AssertJUnit.assertFalse(castAffordable(ai, spell(ai)));
        AssertJUnit.assertFalse(stockMayApprove(ai));
    }

    @Test
    public void aiChoosesTheCastInMainTwo() {
        // red before the fix: the veto kept the cast out of the playable list
        Player ai = setup(7, true);
        ai.setLandsPlayedThisTurn(1);
        Card colossus = spell(ai).getHostCard();
        AssertJUnit.assertEquals(1, ai.getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertFalse("Flat MC is on for the seat", brains(ai).flatMonteCarloActive());
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("the AI chose nothing", plays);
        AssertJUnit.assertTrue("the AI did not choose the cast: " + plays,
                plays.stream().anyMatch(p -> p.getHostCard() == colossus && p.isSpell()));
    }

    @Test
    public void mainOneDryRunStillApproves() {
        // labelled a guard by the design (green before the fix and after), but red before the fix in run c1-r11-red-1:
        // shouldPumpCard's keyword-only check (power 0, toughness 0, an empty keyword list: hasAll) refuses the 0/0 pump
        // before its before-blockers branch is read, so A's dry run declined here too. Green after: our Main 1 with an
        // untapped Grizzly Bears that can attack, the dry run approves under AILogic$ Always
        Player ai = setup(7, true);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        SpellAbility cast = spell(ai);
        AssertJUnit.assertTrue("the Main 1 dry run refused the pump",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
    }

    @Test
    public void theFloorSkipsAMainOneWindowWithAnAttacker() throws ReflectiveOperationException {
        // red before the fix (no class): stockMayApprove names the windows where A's dry run could approve
        Player ai = setup(7, true);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertTrue("our Main 1 with an attacker", stockMayApprove(ai));
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        AssertJUnit.assertFalse("our Main 2 with the Bears", stockMayApprove(ai));

        Player alone = setup(7, false);
        AssertJUnit.assertTrue("no creature on the battlefield", stockMayApprove(alone));
    }

    @Test
    public void theStackTimeTargetIsOurOwn() {
        // a guard, green before the fix and after: the real trigger is mandatory, and PumpAi's mandatory path
        // (pumpMandatoryTarget) prefers our own team, never the opposing Serra Angel
        Player ai = setup(7, true);
        addCard("Serra Angel", opponentOf(ai));
        Card colossus = addCard(CARD, ai);
        colossus.setSickness(false);
        SpellAbility etb = etb(colossus);
        etb.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(etb).doTrigger(ai, etb, true));
        Card target = etb.getTargetCard();
        AssertJUnit.assertNotNull("no target chosen", target);
        AssertJUnit.assertEquals(ai, target.getController());
    }

    @Test
    public void theScriptsTriggerLineCarriesAlways() {
        // the line SpellAbilityAi.doTriggerNoCostWithSubs reads (AILogic Always): an upstream rewrite of the script that
        // drops the hint fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertEquals(ApiType.Pump, etb.getApi());
        AssertJUnit.assertEquals("Always", etb.getParam("AILogic"));
        AssertJUnit.assertEquals("Double", etb.getParam("NumAtt"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(etb) instanceof PumpAi);
    }

    // ai: player 1 on the Default profile in its own Main 2, `forests` untapped Forests, the Colossus in hand, five
    // Forests in each library, and with `bears` an untapped Grizzly Bears of ours that can attack
    private Player setup(int forests, boolean bears) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < forests; i++) {
            addCard("Forest", ai);
        }
        if (bears) {
            addCard("Grizzly Bears", ai).setSickness(false);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        for (int i = 0; i < 5; i++) {
            addCardToZone("Forest", ai, ZoneType.Library);
            addCardToZone("Forest", opponent, ZoneType.Library);
        }
        moveToMain2(game, ai);
        return ai;
    }

    private static Player opponentOf(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    private static SpellAbility spell(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                SpellAbility sa = c.getFirstSpellAbility();
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no " + CARD + " in hand");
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
        SpellAbility sa = spell(ai);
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

    private static boolean stockMayApprove(Player ai) throws ReflectiveOperationException {
        Method m = Class.forName(HELPER).getMethod("stockMayApprove", Player.class);
        return (Boolean) m.invoke(null, ai);
    }

    private static boolean castAffordable(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        Method m = Class.forName(HELPER).getMethod("castAffordable", Player.class, SpellAbility.class);
        return (Boolean) m.invoke(null, ai, sa);
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    private static AiPlayDecision canPlayAndPayFor(Player ai) throws ReflectiveOperationException {
        SpellAbility sa = spell(ai);
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
