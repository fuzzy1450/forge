package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import forge.ai.AIOption;
import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.GameObject;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Kitesail Larcenist (dead-card batch 5, row 6). AiController.checkETBEffectsPreparedCard dry-runs its enters trigger,
 * a targeted DB$ Animate (Types$ Artifact,Treasure, TargetMin$ 0) that AnimateAi.animateTgtAI had no branch for
 * (CantPlayAi), so canPlaySa vetoed every cast (BadEtbEffects at saSideEffects); and the trigger on the stack fell to
 * AnimateAi's mandatory fallback, which turns one of our own permanents into a Treasure. The script's AILogic$
 * KitesailLarcenist sends both asks to SpecialCardAi.KitesailLarcenist.chooseEtbTargets: always willing, one opposing
 * permanent per opponent at most, never one of ours, never a warded or counter-when-targeted one, none we own, none our
 * Aura holds. G1's ceiling (castAffordable) refuses an unpayable window in canPlayAndPayForFace before canPayCost,
 * drawing nothing beyond canPlaySa's own. The seat plays the Default profile, as the stored games do. Guards, green
 * before the fix and after: Abigale, Eloquent First-Year's chooser, and Glamer Gifter (a targeted creature Animate
 * enters trigger with no AILogic) answering canPlaySa what the unfixed build answers.
 */
public class KitesailLarcenistCastAiTest extends AITest {

    private static final String CARD = "Kitesail Larcenist";

    @Test
    public void castsWithAnOpposingCreature() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects here
        Player ai = setup(3);
        addCard("Serra Angel", opponent(ai));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai));
    }

    @Test
    public void castsOnAnEmptyBoard() throws ReflectiveOperationException {
        // red before the fix (animateTgtAI's no-candidate CantPlayAi): with nothing to take the 2/3 flyer is the value
        Player ai = setup(3);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai));
    }

    @Test
    public void theEtbDryRunApprovesAndDrawsNothing() {
        Player ai = setup(3);
        addCard("Serra Angel", opponent(ai));
        SpellAbility cast = spell(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the animation",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void chooserTakesTheirBestCreatureNeverOurs() {
        Player ai = setup(3);
        Player opp = opponent(ai);
        addCard("Grizzly Bears", ai);
        Card angel = addCard("Serra Angel", opp);
        addCard("Llanowar Elves", opp);
        AssertJUnit.assertEquals(Arrays.asList(angel), chosen(ai));
    }

    @Test
    public void chooserSkipsAWardedCreature() {
        Player ai = setup(3);
        Player opp = opponent(ai);
        addCard(CARD, opp); // ward {1}: its trigger would counter the whole enters trigger
        Card bears = addCard("Grizzly Bears", opp);
        AssertJUnit.assertEquals(Arrays.asList(bears), chosen(ai));
    }

    @Test
    public void chooserTakesAnArtifactWhenNoCreature() {
        Player ai = setup(3);
        Card mindStone = addCard("Mind Stone", opponent(ai));
        AssertJUnit.assertEquals(Arrays.asList(mindStone), chosen(ai));

        Player other = setup(3);
        addCard("Sol Ring", opponent(other)); // mana value 1: not worth the trigger
        AssertJUnit.assertEquals(new ArrayList<GameObject>(), chosen(other));
    }

    @Test
    public void chooserSkipsACreatureOurAuraHolds() {
        // our Pacifism would fall off when the Angel stops being a creature, and the Angel would come back free
        Player ai = setup(3);
        Player opp = opponent(ai);
        Card angel = addCard("Serra Angel", opp);
        addCard("Pacifism", ai).attachToEntity(angel, null, true);
        Card bears = addCard("Grizzly Bears", opp);
        AssertJUnit.assertEquals(Arrays.asList(bears), chosen(ai));
    }

    @Test
    public void chooserSkipsACreatureWeOwn() {
        Player ai = setup(3);
        Player opp = opponent(ai);
        Card angel = addCard("Serra Angel", ai);
        angel.setController(opp, ai.getGame().getNextTimestamp());
        AssertJUnit.assertSame(opp, angel.getController());
        Card bears = addCard("Grizzly Bears", opp);
        AssertJUnit.assertEquals(Arrays.asList(bears), chosen(ai));
    }

    @Test
    public void chooserSkipsATargetThatCountersWhenTargeted() {
        Player ai = setup(3);
        Player opp = opponent(ai);
        addCard("Frost Titan", opp);
        Card bears = addCard("Grizzly Bears", opp);
        AssertJUnit.assertEquals(Arrays.asList(bears), chosen(ai));
    }

    @Test
    public void stackTimeTriggerTargetsTheirBestAndResolves() {
        // red before the fix: the mandatory ask fell to AnimateAi's fallback, which took our own Grizzly Bears
        Player ai = setup(3);
        Player opp = opponent(ai);
        Card angel = addCard("Serra Angel", opp);
        Card bears = addCard("Grizzly Bears", ai);
        SpellAbility etb = etb(addCard(CARD, ai));
        etb.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(brains(ai).doTrigger(etb, true));
        AssertJUnit.assertEquals(Arrays.asList(angel), new ArrayList<GameObject>(etb.getTargets()));
        AbilityUtils.resolve(etb);
        AssertJUnit.assertTrue(angel.isArtifact());
        AssertJUnit.assertTrue(angel.getType().hasSubtype("Treasure"));
        AssertJUnit.assertFalse(angel.isCreature());
        AssertJUnit.assertTrue(bears.isCreature());
        AssertJUnit.assertFalse(bears.isArtifact());
    }

    @Test
    public void aiChoosesTheCastInItsOwnMainTwo() {
        // red before the fix: the Larcenist was never a candidate
        Player ai = setup(3);
        addCard("Serra Angel", opponent(ai));
        Card host = spell(ai).getHostCard();
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertTrue("the AI chose " + plays,
                plays != null && plays.stream().anyMatch(p -> p.getHostCard() == host));
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // two Islands: G1 refuses {2}{U}, and the refusal adds nothing to canPlaySa's draws
        Player ai = setup(2);
        addCard("Serra Angel", opponent(ai));
        AssertJUnit.assertFalse(SpecialCardAi.KitesailLarcenist.castAffordable(ai, spell(ai)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void aFullSimulationSeatSkipsTheBlock() throws ReflectiveOperationException {
        // saSideEffects answered WillPlay before the dry run on a full_sim seat, in A too, and A went on to canPayCost:
        // on two Islands the seat answers what stock answers (canPayCost's CantAfford), not the block's
        Player ai = setup(2);
        addCard("Serra Angel", opponent(ai));
        brains(ai).setUseSimulation(AIOption.USE_FULL_SIMULATION);
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai));
    }

    @Test
    public void theScriptsTriggerLineCarriesTheLogic() {
        // red before the fix. The line AnimateAi.doTriggerNoCost reads (AILogic KitesailLarcenist): an upstream rewrite
        // of the script that drops the hint fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertEquals(ApiType.Animate, etb.getApi());
        AssertJUnit.assertEquals("KitesailLarcenist", etb.getParam("AILogic"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(etb) instanceof AnimateAi);
    }

    @Test
    public void abigaleKeepsHerOwnChooser() {
        // a guard, green before the fix and after: an opposing commander of power 3 or less with a real ability is
        // her target, an opposing non-commander never
        Player ai = setup(3);
        Player opp = opponent(ai);
        Card elves = addCard("Llanowar Elves", opp);
        elves.setCommander(true);
        addCard("Serra Angel", opp);
        SpellAbility etb = etb(addCard("Abigale, Eloquent First-Year", ai));
        etb.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(brains(ai).doTrigger(etb, true));
        AssertJUnit.assertEquals(Arrays.asList(elves), new ArrayList<GameObject>(etb.getTargets()));

        Player other = setup(3);
        addCard("Serra Angel", opponent(other));
        addCard("Grizzly Bears", other);
        SpellAbility etb2 = etb(addCard("Abigale, Eloquent First-Year", other));
        etb2.setActivatingPlayer(other);
        AssertJUnit.assertTrue(brains(other).doTrigger(etb2, true));
        AssertJUnit.assertTrue(etb2.getTargets().isEmpty());
    }

    @Test
    public void glamerGifterAnswersAsTheUnfixedBuild() {
        // a guard, green before the fix and after: a targeted creature Animate enters trigger with no AILogic, on the
        // same board, answers canPlaySa the value recorded on the unfixed build
        Player ai = setup("Glamer Gifter", 3);
        addCard("Serra Angel", opponent(ai));
        SpellAbility etb = etb(createCard("Glamer Gifter", ai));
        AssertJUnit.assertEquals(ApiType.Animate, etb.getApi());
        AssertJUnit.assertNull(etb.getParam("AILogic"));
        AssertJUnit.assertEquals(GLAMER_GIFTER_UNFIXED, brains(ai).canPlaySa(spell(ai, "Glamer Gifter")));
    }

    // the unfixed build's canPlaySa answer for Glamer Gifter on glamerGifterAnswersAsTheUnfixedBuild's board (log
    // c1-r6-red-2: animateTgtAI's CantPlayAi, the ETB veto the Larcenist had)
    private static final AiPlayDecision GLAMER_GIFTER_UNFIXED = AiPlayDecision.BadEtbEffects;

    // ai: player 1 on the Default profile in its own Main 2, `islands` untapped Islands, the Larcenist in hand
    private Player setup(int islands) {
        return setup(CARD, islands);
    }

    private Player setup(String card, int islands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < islands; i++) {
            addCard("Island", ai);
        }
        addCardToZone(card, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    // the chooser's targets on the etb ability of a Larcenist of ours on the battlefield, activated by ai
    private List<GameObject> chosen(Player ai) {
        SpellAbility etb = etb(addCard(CARD, ai));
        etb.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(SpecialCardAi.KitesailLarcenist.chooseEtbTargets(ai, etb).willingToPlay());
        return new ArrayList<>(etb.getTargets());
    }

    private static SpellAbility spell(Player ai) {
        return spell(ai, CARD);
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
