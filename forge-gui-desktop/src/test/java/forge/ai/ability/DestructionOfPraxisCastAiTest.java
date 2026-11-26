package forge.ai.ability;

import java.lang.reflect.Method;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * The Destruction of Praxis (dead-card batch 5, row 9). Its script's PumpAll -X/-X carried no IsCurse$, so
 * PumpAllAi.checkApiLogic skipped the curse branch and asked whether shrinking one of OUR creatures by -X/-X was a
 * good pump (ComputerUtilCard.shouldPumpCard): never, and with no creature of ours anyMatch was false at once, so
 * canPlaySa answered CantPlayAi on every board. The script now carries " | IsCurse$ True | AICheckSVar$ X |
 * AISVarCompare$ GE1" (Battle of Wolf 359's and Deluge of Doom's form): the stock curse branch weighs the creatures
 * that die on each side (cast when the strongest opponent loses 200 more evaluation than we do), and the X floor,
 * read in AiController.canPlayAndPayForFace before canPlaySa, refuses a cast with no land (X = 0, where the curse
 * branch would compare whole boards and approve a cast that kills nothing). Guards, green before the fix and after:
 * a board where we lose more, Battle of Wolf 359 (already a curse) and Trumpet Blast (a non-curse PumpAll).
 */
public class DestructionOfPraxisCastAiTest extends AITest {

    private static final String CARD = "The Destruction of Praxis";

    private static final String[] FIVE_LANDS = {"Swamp", "Island", "Plains", "Watery Grave", "Godless Shrine"};

    @Test
    public void castsWhenTheirBoardDiesAndOursDoesNot() {
        // red before the fix: the non-curse path found no creature of ours to pump (CantPlayAi)
        Player ai = setup(CARD, FIVE_LANDS);
        theirBoard(ai);
        AssertJUnit.assertEquals(5, x(ai));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void refusesWhenWeLoseMore() {
        // a guard, green before the fix and after: our two 4/4 flyers die for their one Grizzly Bears
        Player ai = setup(CARD, FIVE_LANDS);
        addCard("Serra Angel", ai);
        addCard("Air Elemental", ai);
        addCard("Grizzly Bears", opponent(ai));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void theScriptLineCarriesIsCurse() {
        // the line PumpAllAi's curse branch and AiController's AICheckSVar floor read: an upstream rewrite of the
        // script that drops the hint fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility sa = createCard(CARD, p).getFirstSpellAbility();
        AssertJUnit.assertEquals(ApiType.PumpAll, sa.getApi());
        AssertJUnit.assertTrue("no IsCurse on the PumpAll line", sa.isCurse());
        AssertJUnit.assertEquals("X", sa.getParam("AICheckSVar"));
        AssertJUnit.assertEquals("GE1", sa.getParam("AISVarCompare"));
    }

    @Test
    public void battleOfWolf359KeepsItsAnswer() {
        // a guard, green before the fix and after: three Ornithopters make X = 3, Grizzly Bears and Hill Giant die
        // (Ornithopters are not nonartifact, so nothing of ours is counted)
        Player ai = setup("Battle of Wolf 359", FIVE_LANDS);
        for (int i = 0; i < 3; i++) {
            addCard("Ornithopter", ai);
        }
        theirBoard(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, "Battle of Wolf 359")));
    }

    @Test
    public void aNonCursePumpAllKeepsItsAnswer() {
        // a guard, green before the fix and after: Trumpet Blast with no attacker of ours
        Player ai = setup("Trumpet Blast", FIVE_LANDS);
        addCard("Mountain", ai);
        addCard("Grizzly Bears", ai);
        theirBoard(ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, "Trumpet Blast")));
    }

    @Test
    public void decisionCastsWhenTheirBoardDies() throws ReflectiveOperationException {
        // red before the fix: CantPlayAi from canPlaySa; the regular-cast entry passes the X floor and pays {3}{B}{B}
        Player ai = setup(CARD, FIVE_LANDS);
        theirBoard(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void mainOneCastsToo() throws ReflectiveOperationException {
        // red before the fix; pins that nothing on the path waits for Main 2
        Player ai = setup(CARD, FIVE_LANDS);
        theirBoard(ai);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void noLandNoCast() throws ReflectiveOperationException {
        // red before the fix (CantPlayAi): five mana with {B}{B} from rocks and no land, so X = 0 and the -X/-X kills
        // nothing; with IsCurse alone the curse branch would compare whole boards and answer WillPlay, so this is the
        // test that fails if the X floor is dropped
        Player ai = setup(CARD, "Sol Ring", "Talisman of Dominance", "Talisman of Indulgence", "Talisman of Hierarchy");
        theirBoard(ai);
        AssertJUnit.assertEquals(0, x(ai));
        AssertJUnit.assertEquals(AiPlayDecision.NeedsToPlayCriteriaNotMet, canPlayAndPayFor(ai, CARD));
    }

    // ai: player 1 on the Default profile in its own Main 2, the named permanents untapped, and `card` in hand
    private Player setup(String card, String... permanents) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (String name : permanents) {
            addCard(name, ai);
        }
        addCardToZone(card, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    // the opponent's board of the design's first case: Grizzly Bears, Hill Giant, Serra Angel
    private void theirBoard(Player ai) {
        Player opponent = opponent(ai);
        addCard("Grizzly Bears", opponent);
        addCard("Hill Giant", opponent);
        addCard("Serra Angel", opponent);
        ai.getGame().getAction().checkStateEffects(true);
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    // the card's X, the number of differently named lands we control
    private static int x(Player ai) {
        SpellAbility sa = spell(ai, CARD);
        Card host = sa.getHostCard();
        return AbilityUtils.calculateAmount(host, "X", sa);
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

    private static AiPlayDecision canPlayAndPayFor(Player ai, String name) throws ReflectiveOperationException {
        SpellAbility sa = spell(ai, name);
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
