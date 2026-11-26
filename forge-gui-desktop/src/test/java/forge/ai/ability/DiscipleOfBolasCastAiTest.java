package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.ComputerUtilCard;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.simulation.GameSimulator;
import forge.ai.simulation.Scoped;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import forge.util.SimScope;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Disciple of Bolas (dead-card batch 5, row 13). "When Disciple of Bolas enters, sacrifice another creature. You gain X
 * life and draw X cards, where X is that creature's power." The script's AI:RemoveDeck:All kept it off the heuristics,
 * and under Flat MC the walk (AiController.chooseSpellAbilitiesToPlayFromList) never approved it (isFlatMcOnlyPlay:
 * hinted, no readmit row) nor discovered it (a creature spell, offered to the rollouts only with broad discovery). The
 * enters dry run (checkETBEffects -> SacrificeAi.doTriggerNoCost) approved only with another creature that evaluates
 * <= 135, and the resolution chooser gave up our worst body. The row's G3 readmit case (SpecialCardAi.DiscipleOfBolas
 * .readmit) admits the owner's own hand cast in our own Main 2 with {3}{B} spare when DiscipleOfBolas.pick names a
 * creature; the SacrificeAi branch judges the dry run on that pick; the ComputerUtil branch sacrifices it. The seat plays
 * the Default profile with Flat MC on, as the stored games do. Red before the fix (the class present, none of its three
 * callers): castsInMainTwoWithATokenToGiveUp, theDryRunPassesWithAValuableButPowerfulCreature,
 * givesUpThePowerfulCreatureNotTheToken and skipsTheCreatureTergridWouldTake. The rest are guards of the window, the
 * exclusions and the reach.
 */
public class DiscipleOfBolasCastAiTest extends AITest {

    private static final String CARD = "Disciple of Bolas";
    private static final String CENTAUR = "Centaur Courser"; // a vanilla nontoken 3/3, evaluating above 135
    private static final String ZOMBIE = "w_1_1_zombie";
    private static final String PLANT = "g_0_1_plant";

    @Test
    public void castsInMainTwoWithATokenToGiveUp() throws ReflectiveOperationException {
        // red before the fix: the readmit case is absent, so the walk keeps the heuristics off the cast
        Player ai = setup(10);
        Card zombie = addToken(ZOMBIE, ai);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertTrue("the row's readmit refused", readmits(ai, sa));
        long before = MyRandom.callCount();
        SpecialCardAi.RemoveDeckFilter.readmit(ai, sa);
        AssertJUnit.assertEquals("the readmit drew", before, MyRandom.callCount());
        AssertJUnit.assertSame(zombie, SpecialCardAi.DiscipleOfBolas.pick(ai, sa.getHostCard(), ai.getCreaturesInPlay()));

        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(sa), extras);
        AssertJUnit.assertTrue("the walk did not approve the cast; approved " + approved + ", discovered " + extras,
                approved.contains(sa));
        AssertJUnit.assertFalse("an approved line is not a discovered one as well: " + extras, extras.contains(sa));

        // context, green before the fix too: the 1/1 token evaluates under 135, so stock's dry run passed already
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertTrue(brains(ai).checkETBEffects(sa.getHostCard(), sa, null));
    }

    @Test
    public void theDryRunPassesWithAValuableButPowerfulCreature() {
        // red before the fix: stock's dry run approves only a creature evaluating <= 135 (BadEtbEffects)
        Player ai = setup(10);
        Card centaur = addCard(CENTAUR, ai);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertTrue(forge.ai.ComputerUtilCard.evaluateCreature(centaur) > 135);
        AssertJUnit.assertTrue("the dry run refused the sacrifice of the 3/3",
                brains(ai).checkETBEffects(sa.getHostCard(), sa, null));
        AssertJUnit.assertTrue(readmits(ai, sa));
    }

    @Test
    public void givesUpThePowerfulCreatureNotTheToken() {
        // red before the fix: the stock chooser gives up the Plant, X = 0
        Player ai = setup(10);
        Game game = ai.getGame();
        addToken(PLANT, ai);
        addCard(CENTAUR, ai);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        int life = ai.getLife();
        AssertJUnit.assertTrue("the cast was not played", ComputerUtil.handlePlayingSpellAbility(ai, sa, null));
        GameSimulator.resolveStack(game, game.getPlayers().get(0));
        AssertJUnit.assertEquals("the Centaur was not given up:\n" + gameStateToString(game), 1,
                countCardsWithName(game, CENTAUR, ZoneType.Graveyard));
        AssertJUnit.assertEquals("the Plant left the battlefield:\n" + gameStateToString(game), 1,
                countCardsWithName(game, "Plant Token", ZoneType.Battlefield));
        AssertJUnit.assertEquals("we did not draw three", 3, ai.getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertEquals("we did not gain three", life + 3, ai.getLife());
        AssertJUnit.assertEquals(1, countCardsWithName(game, CARD, ZoneType.Battlefield));
    }

    @Test
    public void refusesWithOnlyTheCommanderOrAZeroPowerCreature() {
        Player ai = setup(10);
        Card commander = addCard(CENTAUR, ai);
        commander.setCommander(true);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.DiscipleOfBolas.pick(ai, sa.getHostCard(), ai.getCreaturesInPlay()));
        AssertJUnit.assertFalse("the commander is never given up", readmits(ai, sa));

        Player ai2 = setup(10);
        addToken(PLANT, ai2);
        settle(ai2);
        SpellAbility sa2 = spell(ai2, CARD);
        AssertJUnit.assertNull(SpecialCardAi.DiscipleOfBolas.pick(ai2, sa2.getHostCard(), ai2.getCreaturesInPlay()));
        AssertJUnit.assertFalse("a 0-power body buys nothing", readmits(ai2, sa2));
    }

    @Test
    public void mainOneWaits() {
        Player ai = setup(10);
        addToken(ZOMBIE, ai);
        settle(ai);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        ai.getGame().getAction().checkStateEffects(true);
        AssertJUnit.assertFalse("our Main 1 is not the window", readmits(ai, spell(ai, CARD)));
    }

    @Test
    public void neverDecksItself() {
        // Kitchen Finks (persist: SacrificeWorth.cost 0) with a library of 4: drawing 3 would leave 1, inside DrawAi's
        // margin; with ten more cards in the library the same Finks is the pick, so the library is the reason
        Player ai = setup(4);
        Card finks = addCard("Kitchen Finks", ai);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.DiscipleOfBolas.pick(ai, sa.getHostCard(), ai.getCreaturesInPlay()));
        AssertJUnit.assertFalse(readmits(ai, sa));
        for (int i = 0; i < 10; i++) {
            addCardToZone("Swamp", ai, ZoneType.Library);
        }
        AssertJUnit.assertSame(finks, SpecialCardAi.DiscipleOfBolas.pick(ai, sa.getHostCard(), ai.getCreaturesInPlay()));
    }

    @Test
    public void skipsTheCreatureTergridWouldTake() {
        // red before the fix at the token's readmit: Tergrid takes a nontoken sacrificed permanent, so the Centaur is
        // never given up; a token is still a legal pick
        Player ai = setup(10);
        Player opp = ai.getGame().getPlayers().get(0);
        addCard("Tergrid, God of Fright", opp);
        addCard(CENTAUR, ai);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertFalse("the Centaur would go to Tergrid", readmits(ai, sa));
        Card zombie = addToken(ZOMBIE, ai);
        settle(ai);
        AssertJUnit.assertTrue("the token is a legal pick under Tergrid", readmits(ai, sa));
        AssertJUnit.assertSame(zombie, SpecialCardAi.DiscipleOfBolas.pick(ai, sa.getHostCard(), ai.getCreaturesInPlay()));
    }

    @Test
    public void skipsTheCreatureWearingOurAura() {
        // our Holy Strength on the only candidate: the Aura would go with it, so there is no pick; the same Aura under
        // the opponent's control leaves the Centaur the pick, so our control of the Aura is the reason
        Player ai = setup(10);
        Card centaur = addCard(CENTAUR, ai);
        addCard("Holy Strength", ai).attachToEntity(centaur, null);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertNull(SpecialCardAi.DiscipleOfBolas.pick(ai, sa.getHostCard(), ai.getCreaturesInPlay()));
        AssertJUnit.assertFalse("the creature wearing our Aura is never given up", readmits(ai, sa));

        Player ai2 = setup(10);
        Card centaur2 = addCard(CENTAUR, ai2);
        addCard("Holy Strength", ai2.getGame().getPlayers().get(0)).attachToEntity(centaur2, null);
        settle(ai2);
        SpellAbility sa2 = spell(ai2, CARD);
        AssertJUnit.assertSame(centaur2, SpecialCardAi.DiscipleOfBolas.pick(ai2, sa2.getHostCard(), ai2.getCreaturesInPlay()));
        AssertJUnit.assertTrue(readmits(ai2, sa2));
    }

    @Test
    public void stockPickWhenNoPickAtResolution() {
        // the board changed between the cast and the resolution: only a 0/1 Plant is left, pick is null, and the
        // mandatory sacrifice keeps the stock pick
        Player ai = setup(10);
        Card plant = addToken(PLANT, ai);
        Card disciple = addCard(CARD, ai);
        settle(ai);
        SpellAbility trig = etb(disciple);
        trig.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(SpecialCardAi.DiscipleOfBolas.isOwnTrigger(ai, trig));
        CardCollection list = new CardCollection(plant);
        AssertJUnit.assertNull(SpecialCardAi.DiscipleOfBolas.chooseSacrifice(ai, trig, list));
        CardCollection chosen = ComputerUtil.choosePermanentsToSacrifice(ai, list, 1, trig, false, false);
        AssertJUnit.assertEquals(1, chosen.size());
        AssertJUnit.assertSame(plant, chosen.get(0));
    }

    @Test
    public void handFullValuesNoDraw() {
        // seven other cards in hand (maximum hand size 7): the three cards drawn are discarded at cleanup, so the 3/3
        // buys 12 life points' worth against its evaluation
        Player ai = setup(10);
        for (int i = 0; i < 7; i++) {
            addCardToZone("Swamp", ai, ZoneType.Hand);
        }
        addCard(CENTAUR, ai);
        settle(ai);
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(7, ai.getMaxHandSize());
        AssertJUnit.assertNull(SpecialCardAi.DiscipleOfBolas.pick(ai, sa.getHostCard(), ai.getCreaturesInPlay()));
        AssertJUnit.assertFalse(readmits(ai, sa));
    }

    @Test
    public void anotherSacrificeEtbUnchanged() {
        // a guard, green before the fix and after: Fleshbag Marauder's and Overcharged Amalgam's dry runs and choosers
        Player ai = setup(10);
        Game game = ai.getGame();
        Player opp = game.getPlayers().get(0);
        Card plant = addToken(PLANT, ai);
        Card centaur = addCard(CENTAUR, ai);
        addCard("Grizzly Bears", opp);
        addCardToZone("Fleshbag Marauder", ai, ZoneType.Hand);
        addCardToZone("Overcharged Amalgam", ai, ZoneType.Hand);
        settle(ai);
        CardCollection ours = new CardCollection(plant);
        ours.add(centaur);

        SpellAbility fleshbag = spell(ai, "Fleshbag Marauder");
        AssertJUnit.assertTrue(brains(ai).checkETBEffects(fleshbag.getHostCard(), fleshbag, null));
        SpellAbility fleshbagTrig = etb(createCard("Fleshbag Marauder", ai));
        fleshbagTrig.setActivatingPlayer(ai);
        AssertJUnit.assertFalse(SpecialCardAi.DiscipleOfBolas.isOwnTrigger(ai, fleshbagTrig));
        CardCollection fleshbagPick = ComputerUtil.choosePermanentsToSacrifice(ai, ours, 1, fleshbagTrig, false, false);
        AssertJUnit.assertEquals(1, fleshbagPick.size());
        AssertJUnit.assertSame("stock gives up the worst body", plant, fleshbagPick.get(0));

        SpellAbility amalgam = spell(ai, "Overcharged Amalgam");
        AssertJUnit.assertTrue(brains(ai).checkETBEffects(amalgam.getHostCard(), amalgam, null));
        SpellAbility exploit = etb(createCard("Overcharged Amalgam", ai));
        exploit.setActivatingPlayer(ai);
        AssertJUnit.assertTrue(exploit.isKeyword(Keyword.EXPLOIT));
        AssertJUnit.assertFalse(SpecialCardAi.DiscipleOfBolas.isOwnTrigger(ai, exploit));
        AssertJUnit.assertTrue("nothing to counter: the exploit takes nothing",
                ComputerUtil.choosePermanentsToSacrifice(ai, ours, 1, exploit, false, true).isEmpty());
    }

    @Test
    public void theScriptKeepsItsSacrificeAndItsHint() {
        // the trigger the three routes key on: an upstream rewrite of the script fails here by name
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        Card disciple = createCard(CARD, p);
        AssertJUnit.assertTrue("the AI:RemoveDeck:All hint the readmit route rides on",
                ComputerUtilCard.isCardRemAIDeck(disciple));
        SpellAbility etb = etb(disciple);
        AssertJUnit.assertEquals(ApiType.Sacrifice, etb.getApi());
        AssertJUnit.assertEquals("Creature.Other", etb.getParam("SacValid"));
        AssertJUnit.assertEquals("1", etb.getParam("Amount"));
        AssertJUnit.assertNull(etb.getParam("AILogic"));
    }

    // ai: player 1 on the Default profile, Flat MC on for the game and the seat, no AI deadline, in its own Main 2 with
    // four untapped Swamps and the card in hand; `library` Swamps in its library, ten in the opponent's
    private Player setup(int library) {
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_TIMEOUT = Integer.MAX_VALUE;
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        brains(ai).setUseSimulation(null);
        for (int i = 0; i < 4; i++) {
            addCard("Swamp", ai);
        }
        for (int i = 0; i < library; i++) {
            addCardToZone("Swamp", ai, ZoneType.Library);
        }
        for (int i = 0; i < 10; i++) {
            addCardToZone("Swamp", opp, ZoneType.Library);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        settle(ai);
        AssertJUnit.assertTrue("the seat does not play Flat MC", brains(ai).flatMonteCarloActive());
        return ai;
    }

    private static void settle(Player ai) {
        Game game = ai.getGame();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        game.getAction().checkStateEffects(true);
    }

    // what the row answers now, asked as FlatMcReadmitTest.rowReadmits asks it: on a thread of its own, under a scope
    private static boolean readmits(Player ai, SpellAbility sa) {
        return Scoped.under(new SimScope(1L), () -> SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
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

    // the ability of the card's one enters trigger that sacrifices
    private static SpellAbility etb(Card card) {
        SpellAbility found = null;
        for (Trigger t : card.getTriggers()) {
            if (t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Destination"))
                    && t.ensureAbility().getApi() == ApiType.Sacrifice) {
                AssertJUnit.assertNull("more than one enters sacrifice on " + card, found);
                found = t.ensureAbility();
            }
        }
        AssertJUnit.assertNotNull("no enters sacrifice on " + card, found);
        return found;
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

    // the walk (AiController.chooseSpellAbilitiesToPlayFromList, private) over `plays`, as the main-phase search calls it
    // with discovery on: the plays the heuristics approve, the discovered ones added to `extras`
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
}
