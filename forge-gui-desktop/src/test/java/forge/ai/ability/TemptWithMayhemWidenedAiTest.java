package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Random;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.game.Game;
import forge.game.GameObject;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Tempt with Mayhem (dead-card batch 6, row 20). "Tempting offer -- Choose target instant or sorcery spell. Each
 * opponent may copy that spell and may choose new targets for the copy they control. You copy that spell once plus an
 * additional time for each opponent who copied the spell this way." ({1}{R}{R} instant.) Batch 4 (row 29) cast it over
 * an opponent's untargeted, self-only draw, dig or own-library search of mana value 3 or more
 * (SpecialCardAi.TemptWithMayhem.consider, routed from CopySpellAbilityAi.chkDrawback). Evan's ruling of 2026-12-21 adds
 * land searches and recursion from the caster's own graveyard, an opponent's spell and our own alike. Two gates refused
 * them: with our own spell on top AiController.getSpellAbilityToPlay passed before any chooser ran (no CopySpellAbility
 * SA in hand: the card's root is RepeatEach), and over an opponent's spell consider's mirror loop refused a targeted, Mill
 * or graveyard part while WildRicochet's mana-value floor refused a land search below 3. The fix (a hook after Naru
 * Meha's in getSpellAbilityToPlay, and the widened judgment in TemptWithMayhem) casts it when a copy cannot touch the
 * other side and our copies add more than the opponents' do: lands our library holds for every search of ours, or
 * graveyard cards worth more than the ones their copies return, with no opposing payoff of the cast or the copies, the
 * copy screen passed and the spare mana kept for a hand spell we could still cast. The board: the AI (player 1, Default
 * profile, Flat MC on) with untapped Mountains (and a Forest where said), a library of ten Forests and ten Runeclaw
 * Bears and Tempt with Mayhem in hand; the spell on top put on the stack unpaid. Red before the fix:
 * copiesOurOwnRampantGrowth, copiesOurOwnGrappleAtTheirEndStep, respondsToTheirRampantGrowth,
 * respondsToTheirRaiseDeadWhenOursIsBetter, respondsToTheirHelpingHand and the positive controls of
 * keepsTheManaForOurCommander, declinesWhenOurMillsWouldReachTheLibraryMargin and declinesTheirBloodForBones. Every
 * other case is a guard or a pin, green before the fix and after.
 * Part 20F (the wave check's three refusals): red before it are declinesOurOwnTwoPartRecursion,
 * declinesOurOwnBloodForBones, declinesTheirGiftOfEstates, declinesTheirSquirmingEmergence and
 * declinesTheirBloodForBones.
 */
public class TemptWithMayhemWidenedAiTest extends AITest {

    private static final String CARD = "Tempt with Mayhem";

    private enum Window { OWN_MAIN1, OPPONENTS_MAIN1, OPPONENTS_END }

    // W2: our own instant or sorcery on top

    @Test
    public void copiesOurOwnRampantGrowth() {
        // red before the fix: with our own spell on top and no CopySpellAbility SA in hand, getSpellAbilityToPlay passed
        // (its return where getFirstCopySASpell finds none) before any chooser ran
        Player ai = setup(Window.OWN_MAIN1, 3, 1);
        SpellAbility growth = castOntoStack(ai, "Rampant Growth");
        assertCastsTemptAt(ai, growth);
    }

    @Test
    public void copiesOurOwnGrappleAtTheirEndStep() {
        // red before the fix (the same return): our two copies add a Serra Angel (306) beyond what our original takes,
        // their copy adds Grizzly Bears (161)
        Player ai = setup(Window.OPPONENTS_END, 3, 0);
        graveyard(ai, "Serra Angel", "Serra Angel");
        graveyard(opponent(ai), "Grizzly Bears");
        SpellAbility grapple = castOntoStack(ai, "Grapple with the Past");
        assertCastsTemptAt(ai, grapple);
    }

    @Test
    public void keepsTheManaForTheCreatureInHand() {
        // a guard: copiesOurOwnRampantGrowth's board with Grizzly Bears in hand, castable with our four mana and not
        // with the one Tempt leaves (costsAHandSpell)
        Player ai = setup(Window.OWN_MAIN1, 3, 1, "Grizzly Bears");
        castOntoStack(ai, "Rampant Growth");
        assertNoTemptCast(ai);
    }

    @Test
    public void keepsTheManaForOurCommander() {
        // a guard: copiesOurOwnRampantGrowth's board with our commander, Krenko, Mob Boss ({2}{R}{R}), in the command
        // zone, castable with our four mana and not with the one Tempt leaves (costsAHandSpell's commanders)
        Player ai = setup(Window.OWN_MAIN1, 3, 1);
        commander(ai);
        castOntoStack(ai, "Rampant Growth");
        assertNoTemptCast(ai);

        // the positive control, red before the fix: cast once before, he costs six with the tax, out of reach with or
        // without Tempt
        Player taxed = setup(Window.OWN_MAIN1, 3, 1);
        taxed.incCommanderCast(commander(taxed));
        assertCastsTemptAt(taxed, castOntoStack(taxed, "Rampant Growth"));
    }

    @Test
    public void declinesWhenTheirGraveyardHoldsTheBetterCard() {
        // a guard: two Memnites in ours, our copies add one (126), against their Serra Angel (306) (recursionPays)
        Player ai = setup(Window.OPPONENTS_END, 3, 0);
        graveyard(ai, "Memnite", "Memnite");
        graveyard(opponent(ai), "Serra Angel");
        castOntoStack(ai, "Grapple with the Past");
        assertNoTemptCast(ai);
    }

    @Test
    public void declinesWhenTheOriginalWouldTakeOurBestAnyway() {
        // a guard of the caster-side rule (gained): our original takes the Serra Angel as it would alone, so our copies
        // add the Memnite (126), against their Grizzly Bears (161); counting the Angel (432) would cast
        Player ai = setup(Window.OPPONENTS_END, 3, 0);
        graveyard(ai, "Serra Angel", "Memnite");
        graveyard(opponent(ai), "Grizzly Bears");
        castOntoStack(ai, "Grapple with the Past");
        assertNoTemptCast(ai);
    }

    @Test
    public void declinesWithTooFewLandsToFind() {
        // a guard: two basic lands in our library, where our two copies and our original search for three
        Player ai = board(Window.OWN_MAIN1, 3, 1, 2, 18, CARD);
        castOntoStack(ai, "Rampant Growth");
        assertNoTemptCast(ai);
    }

    @Test
    public void declinesWhenOurMillsWouldReachTheLibraryMargin() {
        // a guard of the library floor's mills: copiesOurOwnGrappleAtTheirEndStep's board with twelve cards in our
        // library. Our two copies and our original mill three each, and 9 is not under 12 - LIBRARY_MARGIN (3)
        Player ai = board(Window.OPPONENTS_END, 3, 0, 6, 6, CARD);
        graveyard(ai, "Serra Angel", "Serra Angel");
        graveyard(opponent(ai), "Grizzly Bears");
        SpellAbility grapple = castOntoStack(ai, "Grapple with the Past");
        assertNoTemptCast(ai);
        AssertJUnit.assertNull("the hook answered with our library at the margin",
                SpecialCardAi.TemptWithMayhem.responseCast(ai, grapple));

        // the positive control, red before the fix: one card more in our library, and 9 is under 13 - 3
        Player above = board(Window.OPPONENTS_END, 3, 0, 6, 7, CARD);
        graveyard(above, "Serra Angel", "Serra Angel");
        graveyard(opponent(above), "Grizzly Bears");
        assertCastsTemptAt(above, castOntoStack(above, "Grapple with the Past"));
    }

    @Test
    public void declinesOurOwnTwoTargetRecursion() {
        // a guard of the one-target rule: our Morbid Plunder (TargetMax$ 2) aimed at two creature cards, four more in our
        // graveyard; a copy of a two-target recursion keeps the original's targets
        Player ai = setup(Window.OWN_MAIN1, 3, 1);
        Card first = addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        Card second = addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        graveyard(ai, "Serra Angel", "Serra Angel", "Serra Angel", "Serra Angel");
        castOntoStack(ai, "Morbid Plunder", first, second);
        assertNoTemptCast(ai);
    }

    @Test
    public void declinesOurOwnHarmonize() {
        // a guard: our own draw spells are not targets (round 2 of the row)
        Player ai = setup(Window.OWN_MAIN1, 3, 1);
        castOntoStack(ai, "Harmonize");
        assertNoTemptCast(ai);
    }

    @Test
    public void declinesARampantGrowthMarkedAINoCopy() {
        // a guard of the copy screen (copyable): copiesOurOwnRampantGrowth's board, the Rampant Growth's card given
        // SVar AINoCopy
        Player ai = setup(Window.OWN_MAIN1, 3, 1);
        SpellAbility growth = castOntoStack(ai, "Rampant Growth");
        growth.getHostCard().setSVar("AINoCopy", "True");
        assertNoTemptCast(ai);
    }

    @Test
    public void declinesWhenMangaraDrawsThem() {
        // a guard of castFeedsThem (census deal d87d928cbe7c8): copiesOurOwnGrappleAtTheirEndStep's board with their
        // Mangara, the Diplomat in play before our Grapple is cast. Grapple is our first spell of the turn, so Mangara does
        // not trigger on it; Tempt would be our second and draw them a card
        Player ai = setup(Window.OPPONENTS_END, 3, 0);
        graveyard(ai, "Serra Angel", "Serra Angel");
        graveyard(opponent(ai), "Grizzly Bears");
        addCard("Mangara, the Diplomat", opponent(ai));
        ai.getGame().getAction().checkStateEffects(true);
        SpellAbility grapple = castOntoStack(ai, "Grapple with the Past");
        assertNoTemptCast(ai);
        AssertJUnit.assertNull("the hook answered with Mangara in play",
                SpecialCardAi.TemptWithMayhem.responseCast(ai, grapple));
    }

    @Test
    public void declinesOurOwnTwoPartRecursion() {
        // red before part 20F (a second recursion part): our Badlands Revival returns a creature card to the battlefield
        // and a permanent card to our hand, its first part aimed at our Grizzly Bears, its second unaimed, four Serra
        // Angels beside the Bears. CopyTargets moves no copy of a chain with two aimed parts, so our copies go for the
        // same cards, where recursionPays counted a different card for each (612 against 0)
        Player ai = setup(Window.OWN_MAIN1, 3, 1);
        Card bears = addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        graveyard(ai, "Serra Angel", "Serra Angel", "Serra Angel", "Serra Angel");
        SpellAbility revival = castOntoStack(ai, "Badlands Revival", bears);
        assertNoTemptCast(ai);
        AssertJUnit.assertNull("the hook answered over two aimed recursion parts",
                SpecialCardAi.TemptWithMayhem.responseCast(ai, revival));
    }

    @Test
    public void declinesOurOwnBloodForBones() {
        // red before part 20F (the same refusal): our Blood for Bones returns a creature card to the battlefield, then
        // another to our hand, both hidden. The original alone returns the only two creature cards of our graveyard, so
        // our copies add nothing, where gained counted the second card for them in each part (161 against 0)
        Player ai = setup(Window.OWN_MAIN1, 3, 1);
        graveyard(ai, "Serra Angel", "Grizzly Bears");
        SpellAbility blood = castOntoStack(ai, "Blood for Bones");
        assertNoTemptCast(ai);
        AssertJUnit.assertNull("the hook answered over two hidden recursion parts",
                SpecialCardAi.TemptWithMayhem.responseCast(ai, blood));
    }

    @Test
    public void declinesARecursionFromAnyGraveyard() {
        // a guard of ownOnly: our Disturbing Plot returns a creature card from any graveyard, aimed at our Grizzly
        // Bears, two Serra Angels beside them (612 against 0); a copy of it could take a card of the other side's
        Player ai = setup(Window.OWN_MAIN1, 3, 1);
        Card bears = addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        graveyard(ai, "Serra Angel", "Serra Angel");
        SpellAbility plot = castOntoStack(ai, "Disturbing Plot", bears);
        assertNoTemptCast(ai);
        AssertJUnit.assertNull("the hook answered over a recursion from any graveyard",
                SpecialCardAi.TemptWithMayhem.responseCast(ai, plot));
    }

    @Test
    public void declinesWhenTheirUndeadAlchemistWatches() {
        // a guard of theirMillPayoff: copiesOurOwnGrappleAtTheirEndStep's board with their Undead Alchemist in play
        // before our Grapple is cast. Each creature card our copies mill would be exiled and make them a 2/2 Zombie
        Player ai = setup(Window.OPPONENTS_END, 3, 0);
        graveyard(ai, "Serra Angel", "Serra Angel");
        graveyard(opponent(ai), "Grizzly Bears");
        addCard("Undead Alchemist", opponent(ai));
        ai.getGame().getAction().checkStateEffects(true);
        SpellAbility grapple = castOntoStack(ai, "Grapple with the Past");
        assertNoTemptCast(ai);
        AssertJUnit.assertNull("the hook answered with Undead Alchemist in play",
                SpecialCardAi.TemptWithMayhem.responseCast(ai, grapple));
    }

    @Test
    public void declinesWhenTheirObNixilisPunishesSearches() {
        // a guard of searchPunished: copiesOurOwnRampantGrowth's board with their Ob Nixilis, Unshackled in play before
        // our Rampant Growth is cast. Each search of our library costs us a creature and 10 life
        Player ai = setup(Window.OWN_MAIN1, 3, 1);
        addCard("Ob Nixilis, Unshackled", opponent(ai));
        ai.getGame().getAction().checkStateEffects(true);
        SpellAbility growth = castOntoStack(ai, "Rampant Growth");
        assertNoTemptCast(ai);
        AssertJUnit.assertNull("the hook answered with Ob Nixilis in play",
                SpecialCardAi.TemptWithMayhem.responseCast(ai, growth));
    }

    // W1: an opponent's instant or sorcery on top

    @Test
    public void respondsToTheirRampantGrowth() throws ReflectiveOperationException {
        // red before the fix: CantPlayAi at WildRicochet's mana-value floor
        Player ai = setup(Window.OPPONENTS_MAIN1, 3, 0);
        SpellAbility growth = castOntoStack(opponent(ai), "Rampant Growth");
        SpellAbility tempt = spell(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, tempt));
        AssertJUnit.assertSame(growth, tempt.getTargets().getFirstTargetedSpell());
    }

    @Test
    public void theirLandfallStillDeclines() throws ReflectiveOperationException {
        // a guard of theirPayoff: respondsToTheirRampantGrowth's board plus their Lotus Cobra
        Player ai = setup(Window.OPPONENTS_MAIN1, 3, 0);
        addCard("Lotus Cobra", opponent(ai));
        ai.getGame().getAction().checkStateEffects(true);
        castOntoStack(opponent(ai), "Rampant Growth");
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, spell(ai)));
    }

    @Test
    public void declinesWhenTheirMagecraftDraws() throws ReflectiveOperationException {
        // a guard of copiesFeedThem: respondsToTheirRampantGrowth's board with their Archmage Emeritus put into play after
        // their Rampant Growth is on the stack, so it has not triggered on the cast; their copy would draw them a card
        Player ai = setup(Window.OPPONENTS_MAIN1, 3, 0);
        castOntoStack(opponent(ai), "Rampant Growth");
        addCard("Archmage Emeritus", opponent(ai));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, spell(ai)));
    }

    @Test
    public void respondsToTheirRaiseDeadWhenOursIsBetter() throws ReflectiveOperationException {
        // red before the fix: the targeted part refused at consider's mirror loop. Their Raise Dead aims at their
        // Grizzly Bears, the only card in their graveyard; our two copies take our two Serra Angels (612 against 0: the
        // original's own target is out of their list)
        Player ai = setup(Window.OPPONENTS_MAIN1, 3, 0);
        graveyard(ai, "Serra Angel", "Serra Angel");
        Card bears = addCardToZone("Grizzly Bears", opponent(ai), ZoneType.Graveyard);
        SpellAbility raise = castOntoStack(opponent(ai), "Raise Dead", bears);
        SpellAbility tempt = spell(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, tempt));
        AssertJUnit.assertSame(raise, tempt.getTargets().getFirstTargetedSpell());
    }

    @Test
    public void respondsToTheirHelpingHand() throws ReflectiveOperationException {
        // red before the fix (a targeted part, refused at consider's mirror loop), and a guard of part 20F's refusal of
        // an X in the filter: a fixed cap on the mana value (Creature.cmcLE3+YouOwn) reads the same for every copy.
        // Their Helping Hand aims at their Grizzly Bears, the only card in their graveyard; our two copies take our two
        // Grizzly Bears (322 against 0)
        Player ai = setup(Window.OPPONENTS_MAIN1, 3, 0);
        graveyard(ai, "Grizzly Bears", "Grizzly Bears");
        Card aim = addCardToZone("Grizzly Bears", opponent(ai), ZoneType.Graveyard);
        SpellAbility hand = castOntoStack(opponent(ai), "Helping Hand", aim);
        SpellAbility tempt = spell(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, tempt));
        AssertJUnit.assertSame(hand, tempt.getTargets().getFirstTargetedSpell());
    }

    @Test
    public void declinesTheirRaiseDeadWhenTheirsIsBetter() throws ReflectiveOperationException {
        // a guard of recursionPays with an opposing caster: their graveyard holds the target and a Serra Angel, ours two
        // Memnites (252 against 306)
        Player ai = setup(Window.OPPONENTS_MAIN1, 3, 0);
        graveyard(ai, "Memnite", "Memnite");
        Card bears = addCardToZone("Grizzly Bears", opponent(ai), ZoneType.Graveyard);
        graveyard(opponent(ai), "Serra Angel");
        castOntoStack(opponent(ai), "Raise Dead", bears);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, spell(ai)));
    }

    @Test
    public void declinesTheirRaiseDeadWithOneCardInOurGraveyard() throws ReflectiveOperationException {
        // a guard: respondsToTheirRaiseDeadWhenOursIsBetter's board with one Serra Angel in ours; each of our two copies
        // must find a card
        Player ai = setup(Window.OPPONENTS_MAIN1, 3, 0);
        graveyard(ai, "Serra Angel");
        Card bears = addCardToZone("Grizzly Bears", opponent(ai), ZoneType.Graveyard);
        castOntoStack(opponent(ai), "Raise Dead", bears);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, spell(ai)));
    }

    @Test
    public void theirHarmonizeTakesBatchFoursPath() throws ReflectiveOperationException {
        // a guard: a draw spell of mana value 3 or more is batch 4's alone, approved there as before
        Player ai = setup(Window.OPPONENTS_MAIN1, 3, 0);
        SpellAbility harmonize = castOntoStack(opponent(ai), "Harmonize");
        SpellAbility tempt = spell(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, tempt));
        AssertJUnit.assertSame(harmonize, tempt.getTargets().getFirstTargetedSpell());
    }

    @Test
    public void declinesTheirGiftOfEstates() throws ReflectiveOperationException {
        // red before part 20F (a conditional search): their Gift of Estates finds up to three Plains cards if an opponent
        // of its controller controls more lands. They control none and we control three, so the condition is true for
        // them and false for our two copies, which would find nothing; our library's eight Plains cards passed
        // landsToFind
        Player ai = setup(Window.OPPONENTS_MAIN1, 3, 0);
        for (int i = 0; i < 8; i++) {
            addCardToZone("Plains", ai, ZoneType.Library);
        }
        castOntoStack(opponent(ai), "Gift of Estates");
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, spell(ai)));
    }

    @Test
    public void declinesTheirSquirmingEmergence() throws ReflectiveOperationException {
        // red before part 20F (an X in the filter): their Squirming Emergence returns a nonland permanent card with mana
        // value at most the number of permanent cards in its controller's graveyard, five in theirs and two in ours.
        // Neither of our Serra Angels (mana value 5) is a legal target for a copy of ours, where graveyardValues counted
        // X for the caster on every side (612 against 0)
        Player ai = setup(Window.OPPONENTS_MAIN1, 3, 0);
        graveyard(ai, "Serra Angel", "Serra Angel");
        Card bears = addCardToZone("Grizzly Bears", opponent(ai), ZoneType.Graveyard);
        graveyard(opponent(ai), "Forest", "Forest", "Forest", "Forest");
        castOntoStack(opponent(ai), "Squirming Emergence", bears);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, spell(ai)));
    }

    @Test
    public void declinesTheirBloodForBones() throws ReflectiveOperationException {
        // red before part 20F (a second recursion part, here in an opponent's spell): their Blood for Bones with four
        // Serra Angels in their graveyard and two Grizzly Bears in ours. recursionPays passes each part alone (322
        // against 306, the Angel after the one their original takes), but our first copy returns both Bears and our
        // second finds nothing, while their copy returns two more Angels
        Player ai = setup(Window.OPPONENTS_MAIN1, 3, 0);
        graveyard(ai, "Grizzly Bears", "Grizzly Bears");
        graveyard(opponent(ai), "Serra Angel", "Serra Angel", "Serra Angel", "Serra Angel");
        castOntoStack(opponent(ai), "Blood for Bones");
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, spell(ai)));

        // the positive control, red before the fix: the same graveyards under their Raise Dead, one recursion part,
        // aimed at one of the Angels (322 against 306)
        Player onePart = setup(Window.OPPONENTS_MAIN1, 3, 0);
        graveyard(onePart, "Grizzly Bears", "Grizzly Bears");
        Card aim = addCardToZone("Serra Angel", opponent(onePart), ZoneType.Graveyard);
        graveyard(opponent(onePart), "Serra Angel", "Serra Angel", "Serra Angel");
        SpellAbility raise = castOntoStack(opponent(onePart), "Raise Dead", aim);
        SpellAbility tempt = spell(onePart);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(onePart, tempt));
        AssertJUnit.assertSame(raise, tempt.getTargets().getFirstTargetedSpell());
    }

    // pins

    @Test
    public void aWalkOverOurSpellKeepsTheStockRefusal() {
        // a guard of the OWN_WINDOW condition: a consult of our own spell outside the hook's (a walk, a rollout) keeps
        // the stock refusal
        Player ai = setup(Window.OWN_MAIN1, 3, 1);
        castOntoStack(ai, "Rampant Growth");
        AssertJUnit.assertNull("the own-spell window is open", SpecialCardAi.TemptWithMayhem.OWN_WINDOW.get());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai)));
    }

    @Test
    public void aClosedOwnWindowDrawsNothing() {
        // a pin: on keepsTheManaForTheCreatureInHand's board the hook answers null and draws nothing
        Player ai = setup(Window.OWN_MAIN1, 3, 1, "Grizzly Bears");
        SpellAbility growth = castOntoStack(ai, "Rampant Growth");
        long before = MyRandom.callCount();
        AssertJUnit.assertNull("the hook answered", SpecialCardAi.TemptWithMayhem.responseCast(ai, growth));
        AssertJUnit.assertEquals("the hook drew", before, MyRandom.callCount());
    }

    @Test
    public void aDeckWithoutTheCardIsUntouched() {
        // a pin: our Divination on top with no Tempt with Mayhem in hand; the hook answers null, draws nothing, and the AI
        // passes as before
        Player ai = board(Window.OWN_MAIN1, 3, 1, 10, 10);
        SpellAbility divination = castOntoStack(ai, "Divination");
        long before = MyRandom.callCount();
        AssertJUnit.assertNull("the hook answered", SpecialCardAi.TemptWithMayhem.responseCast(ai, divination));
        AssertJUnit.assertEquals("the hook drew", before, MyRandom.callCount());
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertTrue("the AI played " + plays, plays == null || plays.isEmpty());
    }

    // ai: player 1 on the Default profile with Flat MC on, `mountains` untapped Mountains and `forests` untapped
    // Forests, a library of ten Forests and ten Runeclaw Bears, Tempt with Mayhem (and `others`) in hand, in `window`
    private Player setup(Window window, int mountains, int forests, String... others) {
        String[] hand = new String[others.length + 1];
        hand[0] = CARD;
        System.arraycopy(others, 0, hand, 1, others.length);
        return board(window, mountains, forests, 10, 10, hand);
    }

    // as setup, with a library of `libraryForests` Forests and `libraryBears` Runeclaw Bears and exactly `hand` in hand
    private Player board(Window window, int mountains, int forests, int libraryForests, int libraryBears,
            String... hand) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = 1000;
        AssertJUnit.assertTrue("Flat MC is off for the seat", brains(ai).flatMonteCarloActive());
        addCards("Mountain", mountains, ai);
        addCards("Forest", forests, ai);
        for (int i = 0; i < libraryForests; i++) {
            addCardToZone("Forest", ai, ZoneType.Library);
        }
        fillLibrary(ai, libraryBears);
        for (String name : hand) {
            addCardToZone(name, ai, ZoneType.Hand);
        }
        switch (window) {
            case OWN_MAIN1:
                game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
                break;
            case OPPONENTS_MAIN1:
                game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opponent(ai));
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

    private void graveyard(Player owner, String... names) {
        for (String name : names) {
            addCardToZone(name, owner, ZoneType.Graveyard);
        }
    }

    // Krenko, Mob Boss (mana value 4) in our command zone, our commander
    private Card commander(Player ai) {
        Card krenko = addCardToZone("Krenko, Mob Boss", ai, ZoneType.Command);
        ai.addCommander(krenko);
        return krenko;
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

    // the turn decision's first play is our hand cast of Tempt with Mayhem, aimed at `top`
    private void assertCastsTemptAt(Player ai, SpellAbility top) {
        Card tempt = card(ai);
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("no play over the spell on top", plays);
        AssertJUnit.assertFalse("no play over the spell on top", plays.isEmpty());
        AssertJUnit.assertSame(tempt, plays.get(0).getHostCard());
        AssertJUnit.assertTrue(plays.get(0).isSpell());
        AssertJUnit.assertSame(top, plays.get(0).getTargets().getFirstTargetedSpell());
    }

    // the turn decision casts no Tempt with Mayhem
    private void assertNoTemptCast(Player ai) {
        Card tempt = card(ai);
        MyRandom.setRandom(new Random(0));
        List<SpellAbility> plays = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertTrue("Tempt with Mayhem was cast: " + plays,
                plays == null || plays.stream().noneMatch(p -> p.getHostCard() == tempt));
    }

    private static Card card(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                return c;
            }
        }
        AssertJUnit.fail("no " + CARD + " in hand");
        return null;
    }

    private static SpellAbility spell(Player ai) {
        SpellAbility sa = card(ai).getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        return sa;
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
