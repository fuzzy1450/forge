package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import com.google.common.collect.Lists;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilAbility;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.deck.Deck;
import forge.deck.DeckSection;
import forge.game.Game;
import forge.game.GameRules;
import forge.game.GameStage;
import forge.game.GameType;
import forge.game.Match;
import forge.game.ability.AbilityKey;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Sokrates, Athenian Teacher (dead-card batch 6, row 35), the commander of Azorius Dialogue Pillow Fort and Second-Card
 * Payoffs. {1}{W}{U} 0/4 Defender, hexproof while untapped, AI:RemoveDeck:All. Under Flat MC a hinted card with no
 * RemoveDeckFilter.readmit row is a rollouts-only play (AiController.isFlatMcOnlyPlay; the deck plan's combos count no
 * commander), and a creature is never discovered without broad discovery, so the command-zone cast never came. The fix
 * is SpecialCardAi.SokratesAthenianTeacher: a readmit row for the owner's paid cast from the command zone or hand in our
 * own main phase on an empty stack, under the stock Main-1 rule, with no held mana, when real mana pays the taxed cost
 * with W and U on separate sources. Everything here goes through the stock entries (isFlatMcOnlyPlay, the readmit
 * switch, canPlayAndPayFor, the walk), so the class compiles and runs on the code before the fix. The cast in Main 2 is
 * red before the fix; the unpaid tax, the Main-1 wait and the Dialogue are guards, green before and after.
 */
public class SokratesAthenianTeacherAiTest extends AITest {

    private static final String CARD = "Sokrates, Athenian Teacher";

    @Test(timeOut = 120000)
    public void castsFromTheCommandZoneInMainTwo() throws ReflectiveOperationException {
        // red before the fix: no readmit row, so the cast is a rollouts-only play and the walk never approves it
        Player ai = setup();
        Card cmd = commanderWithLands(ai);
        moveTo(ai, PhaseType.MAIN2);
        SpellAbility cast = cast(ai, cmd);
        AssertJUnit.assertFalse("the cast is still a rollouts-only play", brains(ai).isFlatMcOnlyPlay(cast));
        AssertJUnit.assertTrue(SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, cast));
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(cast), extras);
        AssertJUnit.assertTrue("the walk did not approve the cast; approved " + approved + ", discovered " + extras,
                approved.contains(cast));
    }

    @Test(timeOut = 120000)
    public void refusesWhenTheTaxIsUnpaid() {
        // a guard: one earlier cast from the command zone makes the cost {3}{W}{U}, three lands pay three
        Player ai = setup();
        Card cmd = commanderWithLands(ai);
        ai.incCommanderCast(cmd);
        moveTo(ai, PhaseType.MAIN2);
        SpellAbility cast = cast(ai, cmd);
        AssertJUnit.assertFalse("the taxed cast was readmitted", SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        AssertJUnit.assertTrue(brains(ai).isFlatMcOnlyPlay(cast));
    }

    @Test(timeOut = 120000)
    public void waitsInMainOne() {
        // a guard: test 1's board in our Main 1, where a defender waits for Main 2 (castPermanentInMain1)
        Player ai = setup();
        Card cmd = commanderWithLands(ai);
        moveTo(ai, PhaseType.MAIN1);
        SpellAbility cast = cast(ai, cmd);
        AssertJUnit.assertFalse("the cast was readmitted in Main 1", SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        AssertJUnit.assertTrue(brains(ai).isFlatMcOnlyPlay(cast));
    }

    @Test(timeOut = 120000)
    public void dialogueStaysRolloutsOnly() {
        // a guard: Sokrates on the battlefield, untapped and not sick; Sokratic Dialogue keeps the hint
        Player ai = setup();
        Game game = ai.getGame();
        Card cmd = ai.getCommanders().get(0);
        Card onTable = game.getAction().moveToPlay(cmd, ai, null, AbilityKey.newMap());
        AssertJUnit.assertNotNull(onTable);
        onTable.setSickness(false);
        addCard("Grizzly Bears", ai).setSickness(false);
        moveTo(ai, PhaseType.MAIN2);
        AssertJUnit.assertFalse(onTable.isTapped());
        SpellAbility dialogue = null;
        for (SpellAbility sa : onTable.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.Animate) {
                dialogue = sa;
            }
        }
        AssertJUnit.assertNotNull("no Sokratic Dialogue on " + onTable, dialogue);
        dialogue.setActivatingPlayer(ai);
        AssertJUnit.assertFalse("the Dialogue was readmitted", SpecialCardAi.RemoveDeckFilter.readmit(ai, dialogue));
        AssertJUnit.assertTrue(brains(ai).isFlatMcOnlyPlay(dialogue));
    }

    // ai: player 1 on the Default profile, Flat MC on, a Commander game with Sokrates in each command zone
    private Player setup() {
        Game game = commanderGame(CARD);
        game.AI_FLAT_MONTE_CARLO = true;
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        AssertJUnit.assertTrue("Flat MC is off for the seat", brains(ai).flatMonteCarloActive());
        return ai;
    }

    // FlatMonteCarloCommanderTest.commanderGame, with one Deck per player (as AITest.initAndCreateGame)
    private Game commanderGame(final String commander) {
        final Deck oppDeck = new Deck();
        oppDeck.getOrCreate(DeckSection.Commander).add(commander, 1);
        final Deck aiDeck = new Deck();
        aiDeck.getOrCreate(DeckSection.Commander).add(commander, 1);
        final List<RegisteredPlayer> players = Lists.newArrayList(
                RegisteredPlayer.forCommander(oppDeck).setPlayer(new LobbyPlayerAi("p2", null)),
                RegisteredPlayer.forCommander(aiDeck).setPlayer(new LobbyPlayerAi("p1", null)));
        final GameRules rules = new GameRules(GameType.Commander);
        final Game game = new Game(players, rules, new Match(rules, players, "Test"));
        for (final Player p : game.getPlayers()) {
            p.initVariantsZones(p.getRegisteredPlayer());
        }
        game.setAge(GameStage.Play);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, game.getPlayers().get(1));
        game.getPhaseHandler().onStackResolved();
        return game;
    }

    // Plains, Island, Plains in play; Sokrates in the command zone
    private Card commanderWithLands(Player ai) {
        addCard("Plains", ai);
        addCard("Island", ai);
        addCard("Plains", ai);
        Card cmd = ai.getCommanders().get(0);
        AssertJUnit.assertTrue("Sokrates is not in the command zone", cmd.isInZone(ZoneType.Command));
        return cmd;
    }

    private static void moveTo(Player ai, PhaseType phase) {
        Game game = ai.getGame();
        game.getPhaseHandler().devModeSet(phase, ai);
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertTrue(game.getStack().isEmpty());
    }

    // the cast as the walk sees it: the spell among the commander's abilities from the command zone
    private static SpellAbility cast(Player ai, Card cmd) {
        for (SpellAbility sa : ComputerUtilAbility.getSpellAbilities(new CardCollection(cmd), ai)) {
            if (sa.isSpell()) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no cast of " + cmd);
        return null;
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    private static AiPlayDecision canPlayAndPayFor(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        // the entry the playable list uses (private): canPlayFromHost for a spell, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }

    // the walk of AiController (chooseSpellAbilitiesToPlayFromList) over plays, as FlatMcReadmitTest's walk
    @SuppressWarnings("unchecked")
    private static List<SpellAbility> walk(Player ai, List<SpellAbility> plays, List<SpellAbility> extras)
            throws ReflectiveOperationException {
        Method m = AiController.class.getDeclaredMethod("chooseSpellAbilitiesToPlayFromList", List.class,
                boolean.class, int.class, List.class);
        m.setAccessible(true);
        return (List<SpellAbility>) m.invoke(brains(ai), new ArrayList<>(plays), true, 4, extras);
    }
}
