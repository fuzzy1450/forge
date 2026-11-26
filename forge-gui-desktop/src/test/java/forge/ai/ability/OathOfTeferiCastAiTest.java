package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import forge.ai.AIOption;
import forge.ai.AITest;
import forge.ai.AiAbilityDecision;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.simulation.LegalityGuard;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Oath of Teferi (dead-card batch 5, row 12). Its enters trigger exiles another permanent we control until the next
 * end step, a blink, but LegalityGuard.etbWithoutTarget calls every Battlefield-origin exile hostile and, with only our
 * own permanents to aim at, vetoed every cast (BadEtbEffects at saSideEffects; "etb-no-target" for the rollouts). The
 * script's AILogic$ OathOfTeferi routes the guard and ChangeZoneAi.knownOriginTriggerAI to
 * SpecialCardAi.OathOfTeferi.pick: a plain land we own, a tapped one first, never a non-land, a token, the commander or
 * a land with an enters trigger or replacement; with none, the veto stands. AiController.canPlayAndPayForFace refuses
 * a window real mana cannot pay (G1, CantAfford) before canPayCost's MyRandom draws, on a seat on neither simulation,
 * where A vetoed. The seat plays the Default profile, whose RESERVE_MANA_FOR_MAIN2_CHANCE makes canPayCost's test
 * payment draw (ComputerUtilMana.isManaSourceReserved). The static (two loyalty activations a turn) is the engine's;
 * the AI is offered the second activation by the stock planeswalker code. Oblivion Ring keeps its veto.
 */
public class OathOfTeferiCastAiTest extends AITest {

    private static final String CARD = "Oath of Teferi";

    @Test
    public void castsInOurMainTwoWithAPlaneswalker() throws ReflectiveOperationException {
        // red before the fix: etbWithoutTarget vetoed the blink (BadEtbEffects)
        Player ai = setup(true, 3, 3);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void noPlaneswalkerNoCast() {
        // red before the fix (BadEtbEffects); after it, the script's NeedsToPlay (a planeswalker we control) answers
        Player ai = setup(false, 3, 3);
        AssertJUnit.assertEquals(AiPlayDecision.MissingNeededCards, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // four lands for {3}{W}{U}: G1 refuses, and the refusal adds nothing to canPlaySa's draws
        Player ai = setup(true, 2, 2);
        AssertJUnit.assertFalse(SpecialCardAi.CommanderCastCeiling.affordable(ai, spell(ai, CARD)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void refusesWithoutBlueThoughTheTotalPays() throws ReflectiveOperationException {
        // six Plains make six, none of it blue: G1's {U} shard refuses
        Player ai = setup(true, 6, 0);
        AssertJUnit.assertFalse(SpecialCardAi.CommanderCastCeiling.affordable(ai, spell(ai, CARD)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the {U} refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void aFullSimulationSeatSkipsTheFloor() throws ReflectiveOperationException {
        // a full_sim seat answered WillPlay at saSideEffects before the veto, in A too, and went on to canPayCost: the
        // block skips it, so canPayCost's test payment runs (and draws) and answers CantAfford itself
        Player ai = setup(true, 2, 2);
        brains(ai).setUseSimulation(AIOption.USE_FULL_SIMULATION);
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertTrue("canPayCost did not run on the full_sim seat", MyRandom.callCount() - before > evaluation);
    }

    @Test
    public void theStackTimeTargetIsATappedLand() {
        Player ai = setup(true, 3, 3);
        List<Card> plains = named(ai, "Plains");
        plains.get(0).setTapped(true);
        plains.get(1).setTapped(true);
        addCard("Grizzly Bears", ai);
        addToken("w_1_1_soldier", ai);
        Card oath = addCard(CARD, ai);
        SpellAbility trigger = etb(oath);
        trigger.setActivatingPlayer(ai);
        AiAbilityDecision decision = SpecialCardAi.OathOfTeferi.chooseTarget(ai, trigger, true);
        AssertJUnit.assertNotNull(decision);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, decision.decision());
        AssertJUnit.assertEquals(1, trigger.getTargets().size());
        Card target = trigger.getTargets().getFirstTargetedCard();
        AssertJUnit.assertEquals("Plains", target.getName());
        AssertJUnit.assertTrue("the target is untapped", target.isTapped());
    }

    @Test
    public void theStackTimeTargetIsATappedCreatureLand() {
        // the tapped-first rule where getWorstLand alone would differ: it scores a tapped Dryad Arbor (a land
        // creature, no enters trigger, no counters) 2 - 4 = -2 and an untapped Forest 1, so only the tapped-first
        // filter picks the Arbor
        Player ai = setup(true, 0, 0);
        addCard("Forest", ai);
        Card arbor = addCard("Dryad Arbor", ai);
        arbor.setTapped(true);
        Card oath = addCard(CARD, ai);
        SpellAbility trigger = etb(oath);
        trigger.setActivatingPlayer(ai);
        AiAbilityDecision decision = SpecialCardAi.OathOfTeferi.chooseTarget(ai, trigger, true);
        AssertJUnit.assertNotNull(decision);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, decision.decision());
        AssertJUnit.assertEquals(1, trigger.getTargets().size());
        Card target = trigger.getTargets().getFirstTargetedCard();
        AssertJUnit.assertSame(arbor, target);
        AssertJUnit.assertTrue("the target is untapped", target.isTapped());
    }

    @Test
    public void aTappedKarooIsNeverPicked() {
        Player ai = setup(true, 0, 0);
        addCard("Azorius Chancery", ai).setTapped(true);
        Card plains = addCard("Plains", ai);
        plains.setTapped(true);
        AssertJUnit.assertSame(plains, pick(ai));

        Player alone = setup(true, 0, 0);
        addCard("Azorius Chancery", alone).setTapped(true);
        AssertJUnit.assertNull(pick(alone));
        AssertJUnit.assertTrue(LegalityGuard.etbWithoutTarget(alone, inHand(alone)));
    }

    @Test
    public void noNonLandIsPicked() {
        Player ai = setup(true, 0, 1);
        addCard("Mulldrifter", ai);
        addCard("Ravenous Chupacabra", ai);
        AssertJUnit.assertEquals("Island", pick(ai).getName());

        Player none = setup(true, 0, 0);
        addCard("Mulldrifter", none);
        addCard("Ravenous Chupacabra", none);
        AssertJUnit.assertNull(pick(none));
    }

    @Test
    public void neverAPlaneswalkerATokenOrTheCommander() {
        Player ai = setup(true, 0, 1);
        addToken("w_1_1_soldier", ai);
        Card bears = addCard("Grizzly Bears", ai);
        bears.setCommander(true);
        AssertJUnit.assertTrue(bears.isCommander());
        AssertJUnit.assertEquals("Island", pick(ai).getName());
    }

    @Test
    public void declinesWithNothingToBlink() {
        // a guard, green before the fix and after: a planeswalker and a token, no land
        Player ai = setup(true, 0, 0);
        addToken("w_1_1_soldier", ai);
        AssertJUnit.assertNull(pick(ai));
        AssertJUnit.assertTrue(LegalityGuard.etbWithoutTarget(ai, inHand(ai)));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void theRolloutGuardAdmitsIt() {
        // red before the fix: the rollouts' guard said "etb-no-target" on every board
        Player ai = setup(true, 3, 3);
        AssertJUnit.assertNull(LegalityGuard.problem(ai, spell(ai, CARD)));

        Player bare = setup(true, 0, 0);
        addToken("w_1_1_soldier", bare);
        AssertJUnit.assertEquals("etb-no-target", LegalityGuard.problem(bare, spell(bare, CARD)));
    }

    @Test
    public void aSecondLoyaltyActivationIsOfferedWithTheOath() throws ReflectiveOperationException {
        // the static is the engine's (SpellAbilityRestriction, NumLoyaltyAct): with the Oath in play, Jace already
        // activated once this turn is offered a second activation, and the stock planeswalker AI takes one
        Player ai = setup(true, 3, 3);
        fillLibrary(ai, 20);
        fillLibrary(ai.getGame().getPlayers().get(0), 20);
        addCard(CARD, ai);
        ai.getGame().getAction().checkStateEffects(true);
        Card jace = named(ai, "Jace Beleren").get(0);
        jace.addPlaneswalkerAbilityActivated();
        boolean offered = false;
        for (SpellAbility sa : loyaltyAbilities(jace, ai)) {
            offered |= canPlayAndPayFor(ai, sa) == AiPlayDecision.WillPlay;
        }
        AssertJUnit.assertTrue("no second loyalty activation was approved with the Oath in play", offered);

        Player without = setup(true, 3, 3);
        fillLibrary(without, 20);
        fillLibrary(without.getGame().getPlayers().get(0), 20);
        Card jace2 = named(without, "Jace Beleren").get(0);
        jace2.addPlaneswalkerAbilityActivated();
        for (SpellAbility sa : loyaltyAbilities(jace2, without)) {
            AssertJUnit.assertEquals(sa.toString(), AiPlayDecision.CantPlaySa, canPlayAndPayFor(without, sa));
        }
    }

    @Test
    public void oblivionRingKeepsTheVeto() {
        // a guard, green before the fix and after: the guard's real job, a hostile exile with only our own nonland
        // permanent to aim at
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < 3; i++) {
            addCard("Plains", ai);
        }
        addCard("Grizzly Bears", ai);
        Card ring = addCardToZone("Oblivion Ring", ai, ZoneType.Hand);
        moveToMain2(game, ai);
        AssertJUnit.assertNull(etb(ring).getParam("AILogic"));
        AssertJUnit.assertTrue(LegalityGuard.etbWithoutTarget(ai, ring));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai, "Oblivion Ring")));
    }

    @Test
    public void theScriptsTriggerLineCarriesTheLogic() {
        // the line LegalityGuard.etbWithoutTarget and ChangeZoneAi.knownOriginTriggerAI read: an upstream rewrite of
        // the script that drops the hint fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertEquals(ApiType.ChangeZone, etb.getApi());
        AssertJUnit.assertEquals("OathOfTeferi", etb.getParam("AILogic"));
        AssertJUnit.assertEquals(SpecialCardAi.OathOfTeferi.LOGIC, etb.getParam("AILogic"));
    }

    @Test
    public void thePickAndTheGuardDrawNothing() {
        Player ai = setup(true, 3, 3);
        named(ai, "Plains").get(0).setTapped(true);
        Card oath = inHand(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertNotNull(pick(ai));
        AssertJUnit.assertFalse(LegalityGuard.etbWithoutTarget(ai, oath));
        AssertJUnit.assertEquals("the pick or the guard drew", before, MyRandom.callCount());
    }

    // ai: player 1 on the Default profile in its own Main 2, Jace Beleren (3 loyalty) when `jace`, `plains` untapped
    // Plains and `islands` untapped Islands, and Oath of Teferi in hand
    private Player setup(boolean jace, int plains, int islands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        if (jace) {
            addCard("Jace Beleren", ai).setCounters(CounterEnumType.LOYALTY, 3);
        }
        for (int i = 0; i < plains; i++) {
            addCard("Plains", ai);
        }
        for (int i = 0; i < islands; i++) {
            addCard("Island", ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    // the pick for the trigger of the Oath in hand, as LegalityGuard.etbWithoutTarget asks it
    private static Card pick(Player ai) {
        Card oath = inHand(ai);
        SpellAbility trigger = etb(oath);
        trigger.setActivatingPlayer(ai);
        return SpecialCardAi.OathOfTeferi.pick(ai, trigger, oath);
    }

    private static Card inHand(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                return c;
            }
        }
        AssertJUnit.fail("no " + CARD + " in hand");
        return null;
    }

    private static List<Card> named(Player ai, String name) {
        List<Card> found = new ArrayList<>();
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (name.equals(c.getName())) {
                found.add(c);
            }
        }
        return found;
    }

    private static List<SpellAbility> loyaltyAbilities(Card walker, Player ai) {
        List<SpellAbility> found = new ArrayList<>();
        for (SpellAbility sa : walker.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.isPwAbility()) {
                sa.setActivatingPlayer(ai);
                found.add(sa);
            }
        }
        AssertJUnit.assertFalse("no loyalty ability on " + walker, found.isEmpty());
        return found;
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
        return canPlayAndPayFor(ai, spell(ai, name));
    }

    // the regular entry the playable list uses (private): canPlayFromHost or canPlay, then canPlayAndPayForFace
    private static AiPlayDecision canPlayAndPayFor(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
