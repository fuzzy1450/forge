package forge.ai.ability;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import forge.StaticData;
import forge.ai.AITest;
import forge.ai.AiAbilityDecision;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.ComputerUtilCard;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.simulation.FlatMcSeat;
import forge.card.ICardFace;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Garth One-Eye (dead-card batch 5, row 56). Its script's AI:RemoveDeck:All made the creature spell a Flat-MC-only
 * play (AiController.isFlatMcOnlyPlay, no RemoveDeckFilter readmit row), never approved and, a creature spell, never
 * discovered by the default seats: held 107 times, cast 0. The hint is dropped and the stock creature path judges the
 * cast, stock canPayCost refusing what real mana cannot pay. Its tap (NameCard, no AILogic) was CantPlayAi in
 * ChooseCardNameAi.canPlay, and its chooser picked by Alhammarret's logic. Two name gates in ChooseCardNameAi now hand
 * Garth's own tap to SpecialCardAi.GarthOneEye: the tap is approved only at the opponent's end step before our turn, on
 * an empty stack, Garth untapped and able to tap, and only when plan() names a copy worth casting now (Terror,
 * Disenchant, Shivan Dragon, Regrowth, Braingeyser, Black Lotus, in that order, a Black Lotus source not counted for
 * the three two-mana copies); the chooser names plan()'s answer at resolution. The copy is then judged by its own
 * handler (PlayAi.chooseSingleCard). Every board is the seat's Default profile; the walk boards are a full Flat MC
 * seat, as the sim runner seats the default word, with the AI deadline off. The class's methods are called by
 * reflection, so this test compiles on the code before the fix and shows it red there.
 */
public class GarthOneEyeAiTest extends AITest {

    private static final String CARD = "Garth One-Eye";
    private static final String ANGEL = "Serra Angel";

    // ----------------------------------------------------------------------------------------------- 56A, the cast

    @Test
    public void castIsApprovedFromFiveBasicLands() {
        // red before the fix: the hint made the cast a Flat-MC-only play, absent from the walk's approved list
        Game game = initAndCreateGame();
        Player ai = fullSeat(game);
        for (String land : new String[] {"Plains", "Island", "Swamp", "Mountain", "Forest"}) {
            addCard(land, ai);
        }
        Card garth = addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        AssertJUnit.assertTrue("a full seat plays Flat MC", brains(ai).flatMonteCarloActive());
        SpellAbility cast = spell(ai, CARD);
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(cast), extras);
        AssertJUnit.assertTrue("the walk does not approve the cast; approved " + approved + ", discovered " + extras,
                approved.contains(cast));
        AssertJUnit.assertFalse("an approved line is not a discovered one as well: " + extras, extras.contains(cast));
        AssertJUnit.assertFalse("the cast is a play for the rollouts only", brains(ai).isFlatMcOnlyPlay(cast));
        AssertJUnit.assertFalse("the script carries AI:RemoveDeck:All", ComputerUtilCard.isCardRemAIDeck(garth));
    }

    @Test
    public void theScriptCarriesNoRemoveDeckHint() {
        // red before the fix; the B5-3 pin of the dropped line: an upstream rewrite that puts AI:RemoveDeck:All back
        // fails here, by name
        Game game = initAndCreateGame();
        AssertJUnit.assertFalse(ComputerUtilCard.isCardRemAIDeck(createCard(CARD, game.getPlayers().get(1))));
    }

    @Test
    public void refusesWhenRAndGShareOneSource() throws ReflectiveOperationException {
        // a guard, green before the fix and after: five sources, every colour among them, but red and green only on the
        // Stomping Ground; stock canPayCost's test payment refuses
        Game game = initAndCreateGame();
        Player ai = seat(game);
        for (String land : new String[] {"Plains", "Plains", "Island", "Swamp", "Stomping Ground"}) {
            addCard(land, ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, spell(ai, CARD)));
    }

    // ----------------------------------------------------------------------------------------------- 56B, the tap

    @Test
    public void tapIsApprovedAtTheOpponentsEndStepForTerror() {
        // red before the fix: the tap was CantPlayAi (ChooseCardNameAi.canPlay's no-AILogic tail), and a Flat-MC-only
        // play while the hint stood
        Game game = initAndCreateGame();
        Player ai = fullSeat(game);
        Player opp = opponent(ai);
        Card garth = tapBoard(ai, 2);
        Card angel = addCard(ANGEL, opp);
        opponentsEndStep(game, opp);
        SpellAbility tap = tapOf(garth, ai);
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(tap), extras);
        AssertJUnit.assertTrue("the walk does not approve the tap; approved " + approved + ", discovered " + extras,
                approved.contains(tap));
        AssertJUnit.assertFalse("an approved line is not a discovered one as well: " + extras, extras.contains(tap));
        AssertJUnit.assertEquals("Terror", plan(ai, tap));

        activateAndResolve(ai, tap);
        AssertJUnit.assertTrue("Garth pays {T}", garth.isTapped());
        AssertJUnit.assertTrue("the Terror copy was not cast at the Angel:\n" + gameStateToString(game),
                angel.isInZone(ZoneType.Graveyard));
        AssertJUnit.assertTrue("Terror is not among Garth's chosen names: " + garth.getNamedCards(),
                garth.getNamedCards().contains("Terror"));
    }

    @Test
    public void skipsNamesAlreadyChosen() {
        // red before the fix (no plan); T3's board with a Plains and an opposing Icy Manipulator: Terror first, and
        // with Terror already chosen, the next name that holds, Disenchant
        Game game = initAndCreateGame();
        Player ai = fullSeat(game);
        Player opp = opponent(ai);
        Card garth = tapBoard(ai, 2);
        addCard("Plains", ai);
        addCard(ANGEL, opp);
        Card icy = addCard("Icy Manipulator", opp);
        opponentsEndStep(game, opp);
        SpellAbility tap = tapOf(garth, ai);
        AssertJUnit.assertEquals("Terror", plan(ai, tap));
        garth.addNamedCard("Terror");
        AssertJUnit.assertEquals("Disenchant", plan(ai, tap));

        activateAndResolve(ai, tap);
        AssertJUnit.assertTrue("Disenchant is not among Garth's chosen names: " + garth.getNamedCards(),
                garth.getNamedCards().contains("Disenchant"));
        AssertJUnit.assertTrue("the Disenchant copy was not cast at the Icy Manipulator:\n" + gameStateToString(game),
                icy.isInZone(ZoneType.Graveyard));
    }

    @Test
    public void blackLotusWhenNothingElseHolds() {
        // red before the fix: no tap, and the stock chooser's Alhammarret pick. No untapped land: no copy but the Lotus
        // is payable, and the Lotus copy is cast at the opponent's end step
        Game game = initAndCreateGame();
        Player ai = fullSeat(game);
        Player opp = opponent(ai);
        Card garth = tapBoard(ai, 0);
        addCard(ANGEL, opp);
        opponentsEndStep(game, opp);
        SpellAbility tap = tapOf(garth, ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(tap));
        AssertJUnit.assertEquals("Black Lotus", plan(ai, tap));

        activateAndResolve(ai, tap);
        AssertJUnit.assertTrue("Black Lotus is not among Garth's chosen names: " + garth.getNamedCards(),
                garth.getNamedCards().contains("Black Lotus"));
        AssertJUnit.assertEquals("the Black Lotus copy is not on our battlefield:\n" + gameStateToString(game), 1,
                ai.getCardsIn(ZoneType.Battlefield).stream().filter(c -> "Black Lotus".equals(c.getName())).count());
    }

    @Test
    public void idleOnOurOwnTurn() {
        // a guard, green before the fix and after: T3's board in our own Main 2, no tap (CantPlayAi at canPlaySa, the
        // stock tail before the fix, GarthOneEye.consider's window after it)
        Game game = initAndCreateGame();
        Player ai = fullSeat(game);
        Player opp = opponent(ai);
        Card garth = tapBoard(ai, 2);
        addCard(ANGEL, opp);
        moveToMain2(game, ai);
        SpellAbility tap = tapOf(garth, ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(tap));
    }

    @Test
    public void lotusTokenDoesNotPayForTerror() {
        // T3's board with no untapped land and a Black Lotus our only source, Black Lotus already chosen: HonestMana
        // counts the Lotus's three, which AI payment refuses to spend on a two-mana copy (BlackLotus.shouldSpend), so
        // Terror is not planned, three pay neither the Dragon nor a Braingeyser for 2, and nothing is named
        Game game = initAndCreateGame();
        Player ai = fullSeat(game);
        Player opp = opponent(ai);
        Card garth = tapBoard(ai, 0);
        addCard("Black Lotus", ai);
        garth.addNamedCard("Black Lotus");
        addCard(ANGEL, opp);
        opponentsEndStep(game, opp);
        SpellAbility tap = tapOf(garth, ai);
        AssertJUnit.assertTrue("HonestMana counts the Lotus",
                SpecialCardAi.HonestMana.of(ai, tap, true).total() >= 3);
        AssertJUnit.assertNull(plan(ai, tap));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, consider(ai, tap).decision());
        AssertJUnit.assertEquals(List.of("Black Lotus"), garth.getNamedCards());
    }

    @Test
    public void skipsIndestructibleAndProtectedTerrorTargets() {
        // the only opposing creatures are indestructible (Avacyn) or protected from black (Akroma): no Terror, though
        // both are worth it and two Swamps pay
        Game game = initAndCreateGame();
        Player ai = fullSeat(game);
        Player opp = opponent(ai);
        Card garth = tapBoard(ai, 2);
        Card avacyn = addCard("Avacyn, Angel of Hope", opp);
        Card akroma = addCard("Akroma, Angel of Wrath", opp);
        opponentsEndStep(game, opp);
        AssertJUnit.assertTrue(ComputerUtilCard.evaluateCreature(avacyn) >= 200);
        AssertJUnit.assertTrue(ComputerUtilCard.evaluateCreature(akroma) >= 200);
        AssertJUnit.assertEquals("Black Lotus", plan(ai, tapOf(garth, ai)));
    }

    @Test
    public void skipsTerrorWhenOnlyBlackOrArtifactCreatures() {
        Game game = initAndCreateGame();
        Player ai = fullSeat(game);
        Player opp = opponent(ai);
        Card garth = tapBoard(ai, 2);
        Card vampire = addCard("Sengir Vampire", opp);
        Card juggernaut = addCard("Juggernaut", opp);
        opponentsEndStep(game, opp);
        AssertJUnit.assertTrue(ComputerUtilCard.evaluateCreature(vampire) >= 200);
        AssertJUnit.assertTrue(ComputerUtilCard.evaluateCreature(juggernaut) >= 200);
        AssertJUnit.assertEquals("Black Lotus", plan(ai, tapOf(garth, ai)));
    }

    @Test
    public void noTapWhenSickOrTapped() {
        // the window's own tests come before any mana count: no draw, no HonestMana
        Game game = initAndCreateGame();
        Player ai = fullSeat(game);
        Player opp = opponent(ai);
        Card garth = tapBoard(ai, 2);
        addCard(ANGEL, opp);
        opponentsEndStep(game, opp);
        SpellAbility tap = tapOf(garth, ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, consider(ai, tap).decision());

        garth.setSickness(true);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, consider(ai, tap).decision());
        AssertJUnit.assertEquals("consider drew while Garth is summoning-sick", before, MyRandom.callCount());

        garth.setSickness(false);
        garth.tap(null, null);
        before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, consider(ai, tap).decision());
        AssertJUnit.assertEquals("consider drew while Garth is tapped", before, MyRandom.callCount());
    }

    @Test
    public void aGarthWeDoNotControlKeepsTheStockPath() {
        // a guard, green before the fix and after: the opponent controls Garth, so the AI's ask is not its own tap
        // (GarthOneEye.isOwnTap reads the controller) and ChooseCardNameAi.canPlay answers its stock no-AILogic
        // CantPlayAi, at the very window where our own Garth would tap
        Game game = initAndCreateGame();
        Player ai = fullSeat(game);
        Player opp = opponent(ai);
        Card garth = addCard(CARD, opp);
        garth.setSickness(false);
        addCard("Swamp", ai);
        addCard("Swamp", ai);
        addCard(ANGEL, opp);
        opponentsEndStep(game, opp);
        SpellAbility tap = tapOf(garth, ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, new ChooseCardNameAi().canPlay(ai, tap).decision());
    }

    @Test
    public void predictAndCursedScrollKeepTheirPaths() {
        // a guard, green before the fix and after: two other NameCard scripts answer as their own logic does, and the
        // stock chooser keeps its Alhammarret pick (the better creature) for a non-Garth host
        Game game = initAndCreateGame();
        Player ai = seat(game);
        for (int i = 0; i < 10; i++) {
            addCardToZone("Island", ai, ZoneType.Library);
        }
        addCard("Island", ai);
        addCard("Island", ai);
        addCard("Island", ai);
        Card scroll = addCard("Cursed Scroll", ai);
        addCardToZone("Grizzly Bears", ai, ZoneType.Hand);
        Card predict = addCardToZone("Predict", ai, ZoneType.Hand);
        moveToMain2(game, ai);
        SpellAbility predictSa = predict.getFirstSpellAbility();
        predictSa.setActivatingPlayer(ai);
        SpellAbility scrollSa = tapOf(scroll, ai);
        ChooseCardNameAi handler = new ChooseCardNameAi();
        AssertJUnit.assertEquals(SpecialCardAi.Predict.consider(ai, predictSa).decision(),
                handler.canPlay(ai, predictSa).decision());
        AssertJUnit.assertEquals(SpecialCardAi.CursedScroll.consider(ai, scrollSa)
                ? AiPlayDecision.WillPlay : AiPlayDecision.CantPlayAi, handler.canPlay(ai, scrollSa).decision());
        List<ICardFace> faces = new ArrayList<>();
        faces.add(StaticData.instance().getCommonCards().getFaceByName("Grizzly Bears"));
        faces.add(StaticData.instance().getCommonCards().getFaceByName("Shivan Dragon"));
        AssertJUnit.assertEquals("Shivan Dragon", handler.chooseCardName(ai, scrollSa, faces));
    }

    // ----------------------------------------------------------------------------------------------- helpers

    // ai: player 1 on the Default profile, as the stored games play it
    private static Player seat(Game game) {
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        brains(ai).setUseSimulation(null);
        return ai;
    }

    // the seat as the sim runner seats a default word: Flat MC switched on for it, its full seat, no AI deadline, and
    // ten cards in each library
    private Player fullSeat(Game game) {
        Player ai = seat(game);
        AiController brain = brains(ai);
        brain.setFlatMonteCarloOverride(true);
        brain.setFlatMcSeat(FlatMcSeat.parse("default"));
        game.AI_TIMEOUT = Integer.MAX_VALUE;
        game.AI_CAN_USE_TIMEOUT = false;
        Player opp = opponent(ai);
        for (int i = 0; i < 10; i++) {
            addCardToZone("Island", ai, ZoneType.Library);
            addCardToZone("Island", opp, ZoneType.Library);
        }
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    // Garth on our battlefield, untapped and not summoning-sick, beside `swamps` untapped Swamps
    private Card tapBoard(Player ai, int swamps) {
        Card garth = addCard(CARD, ai);
        garth.setSickness(false);
        for (int i = 0; i < swamps; i++) {
            addCard("Swamp", ai);
        }
        return garth;
    }

    private static void opponentsEndStep(Game game, Player opp) {
        game.getPhaseHandler().devModeSet(PhaseType.END_OF_TURN, opp);
        game.getAction().checkStateEffects(true);
    }

    private static SpellAbility tapOf(Card host, Player activator) {
        for (SpellAbility sa : host.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.NameCard) {
                sa.setActivatingPlayer(activator);
                return sa;
            }
        }
        AssertJUnit.fail(host + " has no NameCard ability");
        return null;
    }

    // plays the tap as the AI does (its cost paid) and resolves the stack, the copy cast during resolution included
    private static void activateAndResolve(Player ai, SpellAbility tap) {
        Game game = ai.getGame();
        AssertJUnit.assertTrue("the tap was not played", ComputerUtil.handlePlayingSpellAbility(ai, tap, null));
        for (int i = 0; i < 10 && !game.isGameOver() && !game.getStack().isEmpty(); i++) {
            game.getStack().resolveStack();
            game.getAction().checkStateEffects(true);
        }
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
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }

    // the walk of AiController (chooseSpellAbilitiesToPlayFromList, private) over `plays`, as the main-phase search and
    // the reactive END_STEP search call it with discovery on: the plays the heuristics approve, discovered ones added
    // to `extras`
    @SuppressWarnings("unchecked")
    private static List<SpellAbility> walk(Player ai, List<SpellAbility> plays, List<SpellAbility> extras) {
        try {
            Method m = AiController.class.getDeclaredMethod("chooseSpellAbilitiesToPlayFromList", List.class,
                    boolean.class, int.class, List.class);
            m.setAccessible(true);
            return (List<SpellAbility>) m.invoke(brains(ai), new ArrayList<>(plays), true, 4, extras);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static String plan(Player ai, SpellAbility tap) {
        return (String) garth("plan", ai, tap);
    }

    private static AiAbilityDecision consider(Player ai, SpellAbility tap) {
        return (AiAbilityDecision) garth("consider", ai, tap);
    }

    // SpecialCardAi.GarthOneEye's public static method of that name and arity, called by reflection
    private static Object garth(String method, Object... args) {
        final Class<?> k;
        try {
            k = Class.forName("forge.ai.SpecialCardAi$GarthOneEye");
        } catch (ClassNotFoundException e) {
            throw new AssertionError("SpecialCardAi.GarthOneEye is missing");
        }
        for (Method m : k.getMethods()) {
            if (m.getName().equals(method) && m.getParameterCount() == args.length) {
                try {
                    return m.invoke(null, args);
                } catch (InvocationTargetException e) {
                    if (e.getCause() instanceof RuntimeException re) {
                        throw re;
                    }
                    if (e.getCause() instanceof Error err) {
                        throw err;
                    }
                    throw new AssertionError(e.getCause());
                } catch (IllegalAccessException e) {
                    throw new AssertionError(e);
                }
            }
        }
        throw new AssertionError("SpecialCardAi.GarthOneEye has no " + method);
    }
}
