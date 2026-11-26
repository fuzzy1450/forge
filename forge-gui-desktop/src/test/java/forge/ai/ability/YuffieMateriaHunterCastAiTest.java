package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.game.Game;
import forge.game.GameObject;
import forge.game.ability.ApiType;
import forge.game.card.Card;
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
 * Yuffie, Materia Hunter (dead-card batch 5, row 31). Her enters trigger is a targeted GainControl of a noncreature
 * artifact with an optional "then you may attach an Equipment you control to Yuffie" sub (DB$ Attach, Optional$ True,
 * Choices$ Equipment.YouCtrl, Defined$ Self). AiController.checkETBEffectsPreparedCard dry-runs it; ControlGainAi
 * approves the steal, but AttachAi.chkDrawback had no branch for the untargeted optional attach and fell through to
 * CantPlayAi, so canPlaySa vetoed every cast on a board with a noncreature artifact (BadEtbEffects at saSideEffects).
 * The fix, all name-gated: chkDrawback approves Yuffie's attach sub under its GainControl parent (5A); the attach is
 * chosen at resolution by SpecialCardAi.NahiriTheLithomancer.chooseEquipment, which moves only an idle Equipment (5B:
 * the stock chooser is asked mandatory and would take a worn one); and AiController.canPlayAndPayForFace refuses a
 * window real mana cannot pay (G1, CantAfford) before canPayCost, drawing nothing (5C). The board with no noncreature
 * artifact anywhere keeps its stock refusal (LegalityGuard.etbWithoutTarget, BadEtbEffects), a guard here. The seat
 * plays the Default profile in its own Main 2, as the model class's do.
 */
public class YuffieMateriaHunterCastAiTest extends AITest {

    private static final String CARD = "Yuffie, Materia Hunter";

    @Test
    public void castsWithAnOpposingManaRock() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects (the attach sub's CantPlayAi vetoed the dry run)
        Player ai = setup("Mountain", 3);
        addCard("Mind Stone", opponent(ai));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void refusesWithNoArtifactAnywhere() throws ReflectiveOperationException {
        // a guard, green before the fix and after: with no noncreature artifact on either side the mandatory steal has
        // no target, and LegalityGuard.etbWithoutTarget refuses before the dry run (AiController's saSideEffects)
        Player ai = setup("Mountain", 3);
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void castsWithOnlyOurOwnManaRock() throws ReflectiveOperationException {
        // red before the fix (BadEtbEffects at the dry run): GainControl is not hostile to LegalityGuard, so our own
        // Mind Stone is a target that passes etbWithoutTarget, and the steal retakes it (harmless: it is ours)
        Player ai = setup("Mountain", 3);
        addCard("Mind Stone", ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theEtbDryRunApprovesAndDrawsNothing() {
        // red before the fix. The board: the opponent's Mind Stone, nothing else that is an artifact
        Player ai = setup("Mountain", 3);
        addCard("Mind Stone", opponent(ai));
        SpellAbility cast = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the trigger",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void theStackTimeStealTakesTheirBestArtifact() {
        // a pin, green before the fix and after (stock ControlGainAi.canPlay): the mandatory trigger keeps every
        // targetable opposing artifact and takes the highest mana value, never our own Mind Stone
        Player ai = setup("Mountain", 3);
        Player opp = opponent(ai);
        Card solRing = addCard("Sol Ring", opp);
        Card greaves = addCard("Lightning Greaves", opp);
        Card mindStone = addCard("Mind Stone", ai);
        SpellAbility etb = etb(addCard(CARD, ai));
        etb.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(brains(ai).doTrigger(etb, true));
        List<GameObject> targets = new ArrayList<GameObject>(etb.getTargets());
        AssertJUnit.assertEquals(1, targets.size());
        AssertJUnit.assertFalse("the steal aimed at our own Mind Stone", targets.contains(mindStone));
        AssertJUnit.assertTrue("the steal took " + targets, targets.contains(solRing) || targets.contains(greaves));
        AssertJUnit.assertEquals(Arrays.asList(greaves), targets);
    }

    @Test
    public void theAttachTakesAnIdleEquipment() {
        // red before the fix: stock asks attachGeneralAI mandatory (AttachEffect's 4-arg chooseSingleEntityForEffect
        // passes isOptional false) and takes getWorstPermanentAI over our Equipment, the worn Boots included
        Player ai = setup("Mountain", 3);
        Card yuffie = addCard(CARD, ai);
        Card bears = addCard("Grizzly Bears", ai);
        Card boots = addCard("Swiftfoot Boots", ai);
        boots.attachToEntity(bears, null);
        AbilitySub attach = attachSub(yuffie, ai);
        Map<String, Object> params = new HashMap<>();
        params.put("Target", yuffie);
        AttachAi attachAi = new AttachAi();

        AssertJUnit.assertNull("the worn Boots were taken off our Grizzly Bears",
                attachAi.chooseSingleCard(ai, attach, Arrays.asList(boots), false, null, params));

        Card bonesplitter = addCard("Bonesplitter", ai);
        AssertJUnit.assertSame(bonesplitter,
                attachAi.chooseSingleCard(ai, attach, Arrays.asList(bonesplitter, boots), false, null, params));
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // red before the fix (BadEtbEffects). Two Mountains: G1 refuses {2}{R}, and the refusal adds nothing to
        // canPlaySa's draws
        Player ai = setup("Mountain", 2);
        addCard("Mind Stone", opponent(ai));
        AssertJUnit.assertFalse(SpecialCardAi.YuffieMateriaHunter.castAffordable(ai, spell(ai, CARD)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void refusesWithoutRed() throws ReflectiveOperationException {
        // red before the fix (BadEtbEffects). Three Islands make three, none of it red: G1's {R} shard refuses
        Player ai = setup("Island", 3);
        addCard("Mind Stone", opponent(ai));
        AssertJUnit.assertFalse(SpecialCardAi.YuffieMateriaHunter.castAffordable(ai, spell(ai, CARD)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the {R} refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void theTurnsChoiceOffersYuffie() {
        // red before the fix: BadEtbEffects kept Yuffie out of the candidates. Our Main 2, three untapped Mountains,
        // an opposing Mind Stone: the turn's choice plays her
        Player ai = setup("Mountain", 3);
        ai.addLandPlayedThisTurn();
        addCard("Mind Stone", opponent(ai));
        Card host = spell(ai, CARD).getHostCard();
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertTrue("the AI chose " + plays,
                plays != null && plays.stream().anyMatch(p -> p.getHostCard() == host));
    }

    @Test
    public void aWornEquipmentStaysOnOurCreature() {
        // red before the fix: the stock chooser moved our only Equipment, the Boots, off our Grizzly Bears onto Yuffie
        Player ai = setup("Mountain", 3);
        Game game = ai.getGame();
        Card bears = addCard("Grizzly Bears", ai);
        Card boots = addCard("Swiftfoot Boots", ai);
        boots.attachToEntity(bears, null);
        Card mindStone = addCard("Mind Stone", opponent(ai));
        castAndResolve(ai);
        AssertJUnit.assertNotNull("Yuffie is not on the battlefield", yuffieInPlay(ai));
        AssertJUnit.assertSame("the Boots left our Grizzly Bears", game.getCardState(bears),
                game.getCardState(boots).getAttachedTo());
        AssertJUnit.assertEquals("we do not control the Mind Stone", ai, game.getCardState(mindStone).getController());
    }

    @Test
    public void aStolenWornEquipmentMovesToYuffie() {
        // a guard, green before the fix and after (stock's mandatory pick takes it too): the opponent's Bonesplitter,
        // worn by their Grizzly Bears, is their only noncreature artifact; stolen, it is idle for us (its holder is not
        // our creature) and Nahiri's chooser admits it
        Player ai = setup("Mountain", 3);
        Game game = ai.getGame();
        Player opp = opponent(ai);
        Card theirBears = addCard("Grizzly Bears", opp);
        Card bonesplitter = addCard("Bonesplitter", opp);
        bonesplitter.attachToEntity(theirBears, null);
        castAndResolve(ai);
        Card yuffie = yuffieInPlay(ai);
        AssertJUnit.assertNotNull("Yuffie is not on the battlefield", yuffie);
        Card stolen = game.getCardState(bonesplitter);
        AssertJUnit.assertEquals("we do not control the Bonesplitter", ai, stolen.getController());
        AssertJUnit.assertSame("the Bonesplitter is not on Yuffie", yuffie, stolen.getAttachedTo());
    }

    @Test
    public void winterSoldiersAttachSubKeepsTheRefusal() {
        // a guard, green before the fix and after: the identical sub (Optional, Choices Equipment.YouCtrl, Defined
        // Self) under Winter Soldier's graveyard ChangeZone activation, not a GainControl parent
        Player ai = setup("Mountain", 3);
        Card winter = addCardToZone("Winter Soldier, Icy Assassin", ai, ZoneType.Graveyard);
        AbilitySub attach = null;
        for (SpellAbility sa : winter.getSpellAbilities()) {
            if (sa.getApi() == ApiType.ChangeZone && sa.getSubAbility() != null) {
                attach = sa.getSubAbility();
            }
        }
        AssertJUnit.assertNotNull("no ChangeZone activation with a sub on Winter Soldier", attach);
        AssertJUnit.assertEquals(ApiType.Attach, attach.getApi());
        attach.setActivatingPlayer(ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, new AttachAi().chkDrawback(ai, attach).decision());
    }

    @Test
    public void nahirisChooserAnswersAsBefore() {
        // a guard, green before the fix and after: Nahiri, the Lithomancer's +2 attach on the same options (an idle
        // Bonesplitter and Boots worn by our Grizzly Bears), the target a creature of ours standing in for the token
        Player ai = setup("Mountain", 3);
        Card nahiri = addCard("Nahiri, the Lithomancer", ai);
        Card soldier = addCard("Grizzly Bears", ai);
        Card bears = addCard("Grizzly Bears", ai);
        Card boots = addCard("Swiftfoot Boots", ai);
        boots.attachToEntity(bears, null);
        AbilitySub attach = null;
        for (SpellAbility sa : nahiri.getSpellAbilities()) {
            if (sa.getApi() == ApiType.Token && sa.getSubAbility() != null
                    && sa.getSubAbility().getApi() == ApiType.Attach) {
                attach = sa.getSubAbility();
            }
        }
        AssertJUnit.assertNotNull("no +2 attach sub on Nahiri", attach);
        attach.setActivatingPlayer(ai);
        Map<String, Object> params = new HashMap<>();
        params.put("Target", soldier);
        AttachAi attachAi = new AttachAi();
        AssertJUnit.assertNull(attachAi.chooseSingleCard(ai, attach, Arrays.asList(boots), false, null, params));
        Card bonesplitter = addCard("Bonesplitter", ai);
        AssertJUnit.assertSame(bonesplitter,
                attachAi.chooseSingleCard(ai, attach, Arrays.asList(bonesplitter, boots), false, null, params));
    }

    // ai: player 1 on the Default profile in its own Main 2, `lands` untapped basics of `land`, Yuffie in hand
    private Player setup(String land, int lands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < lands; i++) {
            addCard(land, ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    // casts Yuffie from hand through the AI's own play path, then resolves the spell and her enters trigger
    private void castAndResolve(Player ai) {
        Game game = ai.getGame();
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertTrue("the cast was not played",
                ComputerUtil.handlePlayingSpellAbility(ai, spell(ai, CARD), null));
        playUntilStackClear(game);
        while (!game.isGameOver() && game.getStack().addAllTriggeredAbilitiesToStack()) {
            playUntilStackClear(game);
        }
        game.getAction().checkStateEffects(true);
    }

    private static Card yuffieInPlay(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (CARD.equals(c.getName())) {
                return c;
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

    // the enters trigger's DB$ Attach sub, under its GainControl root
    private static AbilitySub attachSub(Card yuffie, Player ai) {
        SpellAbility root = etb(yuffie);
        AssertJUnit.assertEquals(ApiType.GainControl, root.getApi());
        root.setActivatingPlayer(ai);
        AbilitySub attach = root.getSubAbility();
        AssertJUnit.assertNotNull("no sub under Yuffie's trigger", attach);
        AssertJUnit.assertEquals(ApiType.Attach, attach.getApi());
        attach.setActivatingPlayer(ai);
        return attach;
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
