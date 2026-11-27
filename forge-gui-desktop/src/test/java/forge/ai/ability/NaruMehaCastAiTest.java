package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Random;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilAbility;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.ai.simulation.StackLoops;
import forge.game.Game;
import forge.game.GameObject;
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
 * Naru Meha, Master Wizard (dead-card batch 5, row 37). A Flash 3/3 whose enters trigger copies target instant or
 * sorcery spell we control. Its only useful window is our own spell on the stack, and there
 * AiController.getSpellAbilityToPlay passed before any chooser ran: with our own spell on top and no CopySpellAbility
 * SA in hand (ComputerUtilAbility.getFirstCopySASpell), it returned null, and Naru's cast is a creature spell. The fix
 * (SpecialCardAi.NaruMeha; a hook before that return, after the Flat MC responses; name gates in
 * PermanentCreatureAi.checkPhaseRestrictions and CopySpellAbilityAi.doTriggerNoCost) casts her over our own
 * copy-worthy instant or sorcery: an api whitelist (no counterspell, no Rearrange), single-target parts, no X, no
 * mana-spent word, a mana value of 2 in our own main phases and 1 elsewhere, never Ghostly Flicker (upstream's Naru
 * loop, StackLoops), real mana with UU after the spell, and the copy judged by its own handler. StackLoops' in-play
 * branch taps our oldest land only for her trigger copying a Ghostly Flicker. The board: the AI (player 1, Default
 * profile) with untapped Islands, twenty cards in its library and Naru Meha in hand; our spell put on the stack
 * unpaid. Guards, green before the fix and after: the dry-run and trigger tests, an empty stack, an opponent's spell,
 * a sweeper, too little mana, Ghostly Flicker, Dualcaster Mage and Radiant Performer.
 */
public class NaruMehaCastAiTest extends AITest {

    private static final String CARD = "Naru Meha, Master Wizard";

    private enum Window { OWN_MAIN1, OWN_MAIN2, OPPONENTS_END }

    @Test
    public void respondsToOurOwnDivination() {
        // red before the fix: our own spell on top with no copy SA in hand, getSpellAbilityToPlay passed (gate A)
        Player ai = setup(6, 20, Window.OPPONENTS_END);
        castOntoStack(ai, "Divination");
        assertCastsNaru(ai);
    }

    @Test
    public void canPlayAndPayForApprovesOverOurSpell() throws ReflectiveOperationException {
        // a guard, green before and after: the cast itself was approved, it was never asked
        Player ai = setup(6, 20, Window.OWN_MAIN2);
        castOntoStack(ai, "Divination");
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, spell(ai, CARD)));
    }

    @Test
    public void theTriggerAimsAtOurSpell() {
        // a guard, green before and after: the stacked trigger takes our Divination as its target
        Player ai = setup(6, 20, Window.OWN_MAIN2);
        SpellAbility divination = castOntoStack(ai, "Divination");
        SpellAbility etb = etb(spell(ai, CARD).getHostCard());
        etb.setActivatingPlayer(ai);
        AssertJUnit.assertTrue("the mandatory trigger was refused", SpellApiToAi.Converter.get(etb).doTrigger(ai, etb, true));
        AssertJUnit.assertSame(divination, etb.getTargets().getFirstTargetedSpell());
    }

    @Test
    public void refusesOurOwnPonder() throws ReflectiveOperationException {
        // red before the fix (WillPlay): Ponder's root RearrangeTopOfLibrary is outside the whitelist. The opponent's
        // end step, where the mana value floor is 1, so the whitelist is what refuses it
        Player ai = setup(6, 20, Window.OPPONENTS_END);
        castOntoStack(ai, "Ponder");
        assertNoCast(canPlayAndPayFor(ai, spell(ai, CARD)));
    }

    @Test
    public void refusesWithAThinLibrary() throws ReflectiveOperationException {
        // three cards in our library: the copy's two draws would leave us near decking (DrawAi), judged through judgeCopy
        Player ai = setup(6, 3, Window.OWN_MAIN2);
        castOntoStack(ai, "Divination");
        assertNoCast(canPlayAndPayFor(ai, spell(ai, CARD)));
    }

    @Test
    public void refusesOurOwnTraumaticVisions() throws ReflectiveOperationException {
        // our counterspell on the opponent's Divination: a Counter root is not copied
        Player ai = setup(6, 20, Window.OWN_MAIN2);
        SpellAbility theirs = castOntoStack(opponent(ai), "Divination");
        castOntoStack(ai, "Traumatic Visions", theirs);
        assertNoCast(canPlayAndPayFor(ai, spell(ai, CARD)));
    }

    @Test
    public void refusesOurOwnAetherGale() throws ReflectiveOperationException {
        // six targets: a copy would choose the original's six again and is never moved
        Player ai = setup(6, 20, Window.OWN_MAIN2);
        List<Card> bears = addCards("Grizzly Bears", 6, opponent(ai));
        ai.getGame().getAction().checkStateEffects(true);
        castOntoStack(ai, "Aether Gale", bears.toArray(new GameObject[0]));
        assertNoCast(canPlayAndPayFor(ai, spell(ai, CARD)));
    }

    @Test
    public void refusesFieryFallOnTheOnlyCreature() throws ReflectiveOperationException {
        // a guard of stock behaviour: the copy finds no creature the original does not already kill
        Player ai = setup(6, 20, Window.OWN_MAIN2);
        Card bears = addCard("Grizzly Bears", opponent(ai));
        ai.getGame().getAction().checkStateEffects(true);
        castOntoStack(ai, "Fiery Fall", bears);
        assertNoCast(canPlayAndPayFor(ai, spell(ai, CARD)));
    }

    @Test
    public void refusesMainOneBrainstorm() throws ReflectiveOperationException {
        // our own Main 1: a one-mana cantrip is not worth the four mana ahead of the turn's plays
        Player ai = setup(6, 20, Window.OWN_MAIN1);
        castOntoStack(ai, "Brainstorm");
        assertNoCast(canPlayAndPayFor(ai, spell(ai, CARD)));
    }

    @Test
    public void copiesEndStepBrainstorm() {
        // red before the fix (gate A): the opponent's end step, where the mana would go unused
        Player ai = setup(6, 20, Window.OPPONENTS_END);
        castOntoStack(ai, "Brainstorm");
        assertCastsNaru(ai);
    }

    @Test
    public void copiesMainOneTreasureCruise() {
        // red before the fix (gate A): the row's best case, four Islands after the delved Cruise
        Player ai = setup(4, 20, Window.OWN_MAIN1);
        castOntoStack(ai, "Treasure Cruise");
        assertCastsNaru(ai);
    }

    @Test
    public void emptyStackNoCast() throws ReflectiveOperationException {
        // a guard: nothing to copy, the vanilla flash body is not cast
        Player ai = setup(6, 20, Window.OWN_MAIN2);
        AssertJUnit.assertTrue(ai.getGame().getStack().isEmpty());
        assertNoCast(canPlayAndPayFor(ai, spell(ai, CARD)));
    }

    @Test
    public void anOpponentsDivinationNoCast() throws ReflectiveOperationException {
        // a guard: her trigger targets only spells we control
        Player ai = setup(6, 20, Window.OPPONENTS_END);
        castOntoStack(opponent(ai), "Divination");
        assertNoCast(canPlayAndPayFor(ai, spell(ai, CARD)));
        assertNoNaruCast(ai);
    }

    @Test
    public void ourBlasphemousActNoCast() throws ReflectiveOperationException {
        // a guard: a sweeper twice is no gain
        Player ai = setup(6, 20, Window.OWN_MAIN2);
        castOntoStack(ai, "Blasphemous Act");
        assertNoCast(canPlayAndPayFor(ai, spell(ai, CARD)));
        assertNoNaruCast(ai);
    }

    @Test
    public void threeIslandsNoCast() throws ReflectiveOperationException {
        // a guard: {2}{U}{U} cannot be paid
        Player ai = setup(3, 20, Window.OPPONENTS_END);
        castOntoStack(ai, "Divination");
        assertNoCast(canPlayAndPayFor(ai, spell(ai, CARD)));
        assertNoNaruCast(ai);
    }

    @Test
    public void threeIslandsTimingRefusesBeforeThePayment() throws ReflectiveOperationException {
        // the timing gate's own affordable floor: with three Islands (the total short) and with one Island beside three
        // Mountains (four mana, one blue for {2}{U}{U}), considerCastTiming refuses before judgeCopy, so canPlayAndPayFor
        // never reaches canPayCost's isManaSourceReserved roll and draws nothing
        for (int mountains : new int[] {0, 3}) {
            Player ai = setup(mountains == 0 ? 3 : 1, 20, Window.OPPONENTS_END);
            if (mountains > 0) {
                addCards("Mountain", mountains, ai);
                ai.getGame().getAction().checkStateEffects(true);
            }
            String board = (mountains == 0 ? "three Islands" : "one Island, three Mountains");
            castOntoStack(ai, "Divination");
            SpellAbility naru = spell(ai, CARD);
            AssertJUnit.assertFalse(board + ": the timing gate approved an unpayable cast",
                    SpecialCardAi.NaruMeha.considerCastTiming(ai, naru));
            long before = MyRandom.callCount();
            assertNoCast(canPlayAndPayFor(ai, naru));
            AssertJUnit.assertEquals(board + ": the refusal drew", before, MyRandom.callCount());
        }
    }

    @Test
    public void leavesGhostlyFlickerToTheLoop() {
        // a guard: our Ghostly Flicker on two of our Islands is upstream's Naru loop (StackLoops), never the hook's; with
        // nothing else in hand the loop has no goal, and nothing casts her
        Player ai = setup(6, 20, Window.OWN_MAIN2);
        Card first = null;
        Card second = null;
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (c.isLand() && first == null) {
                first = c;
            } else if (c.isLand() && second == null) {
                second = c;
            }
        }
        castOntoStack(ai, "Ghostly Flicker", first, second);
        assertNoNaruCast(ai);
    }

    @Test
    public void theHookYieldsWhileGhostlyFlickerIsInOurLibrary() throws ReflectiveOperationException {
        // follow-up 37B, red before: respondsToOurOwnDivination's board plus one Ghostly Flicker of ours in our
        // library, our hand, our graveyard. The Naru loop is worth more than one copy: the hook yields, the timing gate
        // refuses the response window, and the AI passes with our spell on top
        for (ZoneType zone : new ZoneType[] {ZoneType.Library, ZoneType.Hand, ZoneType.Graveyard}) {
            Player ai = setup(6, 20, Window.OPPONENTS_END);
            addCardToZone("Ghostly Flicker", ai, zone);
            SpellAbility top = castOntoStack(ai, "Divination");
            AssertJUnit.assertNull("Flicker in our " + zone + ": the hook answered",
                    SpecialCardAi.NaruMeha.responseCast(ai, top));
            assertNoCast(canPlayAndPayFor(ai, spell(ai, CARD)));
            MyRandom.setRandom(new Random(0));
            List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
            AssertJUnit.assertTrue("Flicker in our " + zone + ": the AI played " + plays, plays == null || plays.isEmpty());
        }
    }

    @Test
    public void anOpponentsFlickerDoesNotSilenceTheHook() {
        // follow-up 37B: a Ghostly Flicker the opponent owns is not our loop; the hook answers as on the bare board
        Player ai = setup(6, 20, Window.OPPONENTS_END);
        addCardToZone("Ghostly Flicker", opponent(ai), ZoneType.Library);
        SpellAbility top = castOntoStack(ai, "Divination");
        AssertJUnit.assertNotNull(SpecialCardAi.NaruMeha.responseCast(ai, top));
        assertCastsNaru(ai);
    }

    @Test
    public void noResponseCastIntoOurOwnBlasphemousAct() {
        // follow-up 37B, red before: deal d49db214526e5 in small. Our own Main 1, our Blasphemous Act on the stack and a
        // copy-worthy sorcery of ours on top of it: the Act would kill her (a 3/3) when it resolves
        Player ai = setup(6, 20, Window.OWN_MAIN1);
        castOntoStack(ai, "Blasphemous Act");
        SpellAbility top = castOntoStack(ai, "Divination");
        AssertJUnit.assertNull("the hook cast her into our own Blasphemous Act", SpecialCardAi.NaruMeha.responseCast(ai, top));
        assertNoNaruCast(ai);
    }

    @Test
    public void aOneSidedWipeOfOursDoesNotSilenceTheHook() {
        // follow-up 37B: our Plague Wind (destroy all creatures you don't control) below the top spares her: the hook
        // answers as it does with nothing below
        Player ai = setup(6, 20, Window.OWN_MAIN1);
        castOntoStack(ai, "Plague Wind");
        SpellAbility top = castOntoStack(ai, "Divination");
        AssertJUnit.assertNotNull(SpecialCardAi.NaruMeha.responseCast(ai, top));
        assertCastsNaru(ai);
    }

    @Test
    public void anOpponentsWipeLowerOnTheStackIsNotThisRule() {
        // follow-up 37B: the rule reads only our own items; an opponent's Blasphemous Act lower on the stack leaves the
        // hook's answer as it was
        Player ai = setup(6, 20, Window.OPPONENTS_END);
        castOntoStack(opponent(ai), "Blasphemous Act");
        SpellAbility top = castOntoStack(ai, "Divination");
        AssertJUnit.assertNotNull(SpecialCardAi.NaruMeha.responseCast(ai, top));
        assertCastsNaru(ai);
    }

    @Test
    public void dualcasterMageKeepsItsAnswer() {
        // a neighbour guard: Dualcaster Mage copies an opponent's spell, never ours; the same board passes
        Player ai = setup(6, 20, Window.OPPONENTS_END, "Dualcaster Mage");
        addCards("Mountain", 3, ai);
        castOntoStack(ai, "Divination");
        Card mage = spell(ai, "Dualcaster Mage").getHostCard();
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertTrue("Dualcaster Mage was cast over our own spell: " + plays,
                plays == null || plays.stream().noneMatch(p -> p.getHostCard() == mage));
    }

    @Test
    public void radiantPerformerKeepsTheEtbVeto() {
        // a neighbour guard: another flash copier with a spell-targeting enters trigger, unchanged
        Player ai = setup(6, 20, Window.OWN_MAIN2, "Radiant Performer");
        addCards("Mountain", 5, ai);
        castOntoStack(ai, "Divination");
        AssertJUnit.assertEquals(ApiType.CopySpellAbility, etb(spell(ai, "Radiant Performer").getHostCard()).getApi());
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai, "Radiant Performer")));
    }

    @Test
    public void herOrdinaryTriggerTapsNoLand() {
        // red before the fix: with her trigger copying our Divination on the stack, StackLoops' Naru branch tapped our
        // oldest Island for mana nothing would spend (the loop's step is a trigger copying a Ghostly Flicker)
        Player ai = setup(6, 20, Window.OWN_MAIN2, "Air Elemental");
        Game game = ai.getGame();
        SpellAbility divination = castOntoStack(ai, "Divination");
        Card naru = spell(ai, CARD).getHostCard();
        game.getAction().moveToPlay(naru, null, null);
        game.getAction().checkStateEffects(true);
        game.getStack().addAllTriggeredAbilitiesToStack();
        SpellAbility top = game.getStack().peekAbility();
        AssertJUnit.assertTrue("her trigger is not on top: " + top, top.isTrigger());
        AssertJUnit.assertEquals(CARD, top.getHostCard().getName());
        AssertJUnit.assertSame(divination, top.getTargets().getFirstTargetedSpell());
        List<SpellAbility> candidates = ComputerUtilAbility.getSpellAbilities(
                ComputerUtilAbility.getAvailableCards(game, ai), ai);
        AssertJUnit.assertNull("a land was tapped for Naru Meha's ordinary trigger",
                StackLoops.response(ai, top, candidates, sa -> true));
    }

    // ai: player 1 on the Default profile, `islands` untapped Islands, `library` cards in its library, Naru Meha (and
    // `others`) in hand, in `window`; Flat MC on, so the stack responses ahead of the hook are asked as in games
    private Player setup(int islands, int library, Window window, String... others) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 1000;
        for (int i = 0; i < islands; i++) {
            addCard("Island", ai);
        }
        fillLibrary(ai, library);
        addCardToZone(CARD, ai, ZoneType.Hand);
        for (String other : others) {
            addCardToZone(other, ai, ZoneType.Hand);
        }
        switch (window) {
            case OWN_MAIN1:
                game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
                break;
            case OWN_MAIN2:
                game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
                break;
            default:
                game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opponent(ai));
                break;
        }
        game.getAction().checkStateEffects(true);
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    // `name` cast by `caster` onto the stack unpaid, aimed at `targets`; answers the stack's top
    private SpellAbility castOntoStack(Player caster, String name, GameObject... targets) {
        Game game = caster.getGame();
        Card card = createCard(name, caster);
        card.setGameTimestamp(game.getNextTimestamp());
        game.getStackZone().add(card);
        SpellAbility spell = card.getFirstSpellAbility();
        spell.setActivatingPlayer(caster);
        for (GameObject t : targets) {
            spell.getTargets().add(t);
        }
        game.getStack().add(spell);
        SpellAbility top = game.getStack().peekAbility();
        AssertJUnit.assertEquals(caster, top.getActivatingPlayer());
        AssertJUnit.assertEquals(name, top.getHostCard().getName());
        return top;
    }

    // the turn decision's first play is Naru Meha's cast from our hand
    private void assertCastsNaru(Player ai) {
        Card naru = spell(ai, CARD).getHostCard();
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("no play over our own spell", plays);
        AssertJUnit.assertFalse("no play over our own spell", plays.isEmpty());
        AssertJUnit.assertSame(naru, plays.get(0).getHostCard());
        AssertJUnit.assertTrue(plays.get(0).isSpell());
    }

    // the turn decision casts no Naru Meha
    private void assertNoNaruCast(Player ai) {
        Card naru = spell(ai, CARD).getHostCard();
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertTrue("Naru Meha was cast: " + plays,
                plays == null || plays.stream().noneMatch(p -> p.getHostCard() == naru));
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

    private static void assertNoCast(AiPlayDecision decision) {
        AssertJUnit.assertTrue("the cast was approved", decision != AiPlayDecision.WillPlay);
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    private static AiPlayDecision canPlayAndPayFor(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
