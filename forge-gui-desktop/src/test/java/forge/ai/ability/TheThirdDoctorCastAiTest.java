package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

import forge.ai.AIOption;
import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.AbilityFactory;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * The Third Doctor (dead-card batch 5, row 32). AiController.checkETBEffectsPreparedCard dry-runs its enters trigger,
 * a root DB$ GenericChoice (Clue, Food or Treasure) with no AILogic: ChooseGenericAi.checkApiLogic found no branch and
 * answered CantPlayAi, so canPlaySa vetoed every cast (BadEtbEffects at saSideEffects). The script's AILogic$ Clue
 * names one of the choices (ChooseGenericAi's named-choice contract, Battle of Hoover Dam's Legion): the dry run
 * approves and the resolution takes the Clue. The RNG-free ceiling in AiController.canPlayAndPayForFace
 * (SpecialCardAi.TheThirdDoctor.castAffordable: G1 plus Hall's condition over {G}{U}) refuses a window real mana
 * cannot pay, drawing nothing beyond canPlaySa's own draws, as A drew nothing after its veto. The block binds only
 * where A vetoed: a full_sim seat and an ETB-disabling static (Torpor Orb), where A said yes and went on to
 * canPayCost, skip it. The seat plays the Default profile, as the stored games do. Guards, green before the fix and
 * after: the Main-1 wait, both simulation and Torpor Orb skips, Battle of Hoover Dam's Legion and K'un-Lun Warrior's
 * veto (a root GenericChoice enters trigger with no AILogic).
 */
public class TheThirdDoctorCastAiTest extends AITest {

    private static final String CARD = "The Third Doctor";

    @Test
    public void castsWithFourLands() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects here
        Player ai = setup(CARD, "Forest", 2, "Island", 2);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theEtbDryRunApprovesAndDrawsNothing() {
        // red before the fix: ChooseGenericAi.checkApiLogic's CantPlayAi
        Player ai = setup(CARD, "Forest", 2, "Island", 2);
        SpellAbility cast = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the token choice",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void theChoiceIsTheClue() {
        // red before the fix: no AILogic on the line, and with logic null chooseSingleSpellAbility answers
        // spells.get(0), the Treasure on the reordered list
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        SpellAbility etb = etb(addCard(CARD, ai));
        etb.setActivatingPlayer(ai);
        List<SpellAbility> reordered = reorder(etb.getAdditionalAbilityList("Choices"), "Treasure", "Food", "Clue");
        SpellAbility chosen = new ChooseGenericAi().chooseSingleSpellAbility(ai, etb, reordered,
                new HashMap<>());
        AssertJUnit.assertEquals("Clue", chosen.getDescription());
        AssertJUnit.assertEquals("Clue", etb.getParam("AILogic"));
    }

    @Test
    public void theTurnsChoiceIsTheDoctorInMainTwo() {
        // red before the fix: BadEtbEffects kept the Doctor out of the candidates
        Player ai = setup(CARD, "Forest", 2, "Island", 2);
        ai.addLandPlayedThisTurn();
        AssertJUnit.assertNotNull("the AI did not choose the Doctor's cast", chosenCast(ai));
    }

    @Test
    public void refusesWithoutBlue() throws ReflectiveOperationException {
        // four Forests pay the total, none of it blue: G1's {U} shard refuses, drawing nothing beyond canPlaySa
        Player ai = setup(CARD, "Forest", 4, "Island", 0);
        AssertJUnit.assertFalse(SpecialCardAi.AniktheaHandOfErebos.castAffordable(ai, spell(ai, CARD)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the {U} refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // Forest, Island, Forest make three: G1 refuses {2}{G}{U}, and the refusal adds nothing to canPlaySa's draws
        Player ai = setup(CARD, "Forest", 2, "Island", 1);
        AssertJUnit.assertFalse(SpecialCardAi.CommanderCastCeiling.affordable(ai, spell(ai, CARD)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void refusesHallsShortfallOnOneDual() throws ReflectiveOperationException {
        // one Yavimaya Coast and three Wastes make four, and the Coast alone makes both G and U: G1 passes, Hall's
        // condition (G and U on separate mana) refuses, drawing nothing beyond canPlaySa
        Player ai = setup(CARD, "Yavimaya Coast", 1, "Wastes", 3);
        AssertJUnit.assertTrue("G1 refused the dual board", SpecialCardAi.CommanderCastCeiling.affordable(ai,
                spell(ai, CARD)));
        AssertJUnit.assertFalse(SpecialCardAi.AniktheaHandOfErebos.castAffordable(ai, spell(ai, CARD)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the Hall refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void aFullSimulationSeatSkipsTheFloorAsItSkippedTheVeto() throws ReflectiveOperationException {
        // a guard, green before the fix and after: saSideEffects answered WillPlay before the dry run on a full_sim
        // seat, in A too, and A went on to canPayCost
        Player ai = setup(CARD, "Forest", 2, "Island", 2);
        brains(ai).setUseSimulation(AIOption.USE_FULL_SIMULATION);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void anEtbDisablingStaticSkipsTheFloorAsItSkippedTheVeto() throws ReflectiveOperationException {
        // a guard, green before the fix and after: Torpor Orb turns the trigger off, checkETBEffectsPreparedCard
        // answered true in A, which went on to canPayCost
        Player ai = setup(CARD, "Forest", 2, "Island", 2);
        addCard("Torpor Orb", ai);
        AssertJUnit.assertTrue(SpecialCardAi.CyberdriveAwakener.triggerDisabled(spell(ai, CARD).getHostCard()));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void mainOneKeepsTheStockWait() throws ReflectiveOperationException {
        // a guard, green before the fix and after: PermanentAi's Main-2 hold answers inside canPlaySa, before the
        // dry run and before the block
        Player ai = setup(CARD, "Forest", 2, "Island", 2);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theScriptsChoiceLineCarriesTheLogic() {
        // the line ChooseGenericAi.checkAiLogic and chooseSingleSpellAbility read (AILogic Clue): an upstream rewrite
        // of the script that drops the hint fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertEquals(ApiType.GenericChoice, etb.getApi());
        AssertJUnit.assertEquals("Clue", etb.getParam("AILogic"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(etb) instanceof ChooseGenericAi);
    }

    @Test
    public void battleOfHooverDamStillChoosesLegion() {
        // a guard, green before the fix and after: the named-choice contract is unchanged (logic null would answer
        // NCR, the first choice)
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Card dam = addCard("Battle of Hoover Dam", ai);
        SpellAbility choice = AbilityFactory.getAbility(dam, "SiegeChoice");
        choice.setActivatingPlayer(ai);
        AssertJUnit.assertEquals("Legion", choice.getParam("AILogic"));
        List<SpellAbility> choices = new ArrayList<>(choice.getAdditionalAbilityList("Choices"));
        AssertJUnit.assertEquals("NCR", choices.get(0).getDescription());
        SpellAbility chosen = new ChooseGenericAi().chooseSingleSpellAbility(ai, choice, choices, new HashMap<>());
        AssertJUnit.assertEquals("Legion", chosen.getDescription());
    }

    @Test
    public void kunLunWarriorKeepsTheEtbVeto() {
        // a guard, green before the fix and after: a root GenericChoice enters trigger with no AILogic, no target and
        // no OptionalDecider, as the Doctor's was: unchanged
        String warrior = "K'un-Lun Warrior";
        Player ai = setup(warrior, "Mountain", 2, "Forest", 0);
        SpellAbility etb = etb(spell(ai, warrior).getHostCard());
        AssertJUnit.assertEquals(ApiType.GenericChoice, etb.getApi());
        AssertJUnit.assertNull(etb.getParam("AILogic"));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai, warrior)));
    }

    // ai: player 1 on the Default profile in its own Main 2, `n1` untapped `land1` and `n2` untapped `land2`, and
    // `card` in hand
    private Player setup(String card, String land1, int n1, String land2, int n2) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < n1; i++) {
            addCard(land1, ai);
        }
        for (int i = 0; i < n2; i++) {
            addCard(land2, ai);
        }
        addCardToZone(card, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    // the choices in the order of their descriptions
    private static List<SpellAbility> reorder(List<AbilitySub> choices, String... order) {
        List<SpellAbility> out = new ArrayList<>();
        for (String d : order) {
            for (AbilitySub sub : choices) {
                if (d.equals(sub.getDescription())) {
                    out.add(sub);
                }
            }
        }
        AssertJUnit.assertEquals(order.length, out.size());
        return out;
    }

    // the AI's chosen play for this priority when it is the Doctor's cast, else null
    private static SpellAbility chosenCast(Player ai) {
        List<SpellAbility> plays = ai.getController().chooseSpellAbilityToPlay();
        if (plays == null) {
            return null;
        }
        for (SpellAbility sa : plays) {
            if (sa.isSpell() && sa.getHostCard() != null && CARD.equals(sa.getHostCard().getName())) {
                return sa;
            }
        }
        return null;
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
