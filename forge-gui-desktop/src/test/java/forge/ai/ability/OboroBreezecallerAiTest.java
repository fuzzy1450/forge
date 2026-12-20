package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilCard;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Oboro Breezecaller (dead-card batch 6, row 30). {1}{U} Creature - Moonfolk Wizard 1/1, Flying: "{2}, Return a land
 * you control to its owner's hand: Untap target land." (AI:RemoveDeck:All.) Under Flat MC a hinted card with no
 * RemoveDeckFilter.readmit row is a rollouts-only play (AiController.isFlatMcOnlyPlay), and a creature spell is never
 * discovered with broad discovery off, so the owner never cast it (0 of 306 holds on 2.0.15+819d8d70e2b). The fix is
 * SpecialCardAi.OboroBreezecaller: a readmit row for the owner's own hand cast of the creature, judged by the stock
 * creature AI, and the script hint AILogic$ Never on the Untap ability, so that discovery refuses the land-bouncing
 * untap (GuardedAbilities.isNeverLogic) as it refuses Wirewood Symbiote's. Everything here goes through the stock
 * entries (the readmit switch, isFlatMcOnlyPlay, canPlayAndPayFor, the walk), so the class compiles and runs on the
 * code before the fix. castsInMainTwo is red before the fix; the script pin is red before the script line; the untap
 * guard is, by reading, red before the script line too; the opponent's cast and the Warrior en-Kor neighbour are green
 * before and after.
 */
public class OboroBreezecallerAiTest extends AITest {

    private static final String CARD = "Oboro Breezecaller";

    @Test
    public void castsInMainTwo() throws ReflectiveOperationException {
        // red before the fix: no readmit row, so the cast is a rollouts-only play and the walk never approves it
        Player ai = setup();
        addCards("Island", 2, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(ai.getGame(), ai);
        SpellAbility cast = spell(ai, CARD);
        AssertJUnit.assertTrue("the cast is not readmitted", SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        AssertJUnit.assertFalse("the cast is still a rollouts-only play", brains(ai).isFlatMcOnlyPlay(cast));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, cast));
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(cast), extras);
        AssertJUnit.assertTrue("the walk did not approve the cast; approved " + approved + ", discovered " + extras,
                approved.contains(cast));
        AssertJUnit.assertFalse("the cast is listed as a discovery: " + extras, extras.contains(cast));
    }

    @Test
    public void theUntapAbilityIsNeverDiscovered() throws ReflectiveOperationException {
        // a guard (by reading red before the script line): Oboro in play and unsick, four Islands with one tapped, our
        // Main 2 with the land drop unused. The ability stays rollouts-only and discovery refuses it (AILogic$ Never)
        Player ai = setup();
        List<Card> islands = addCards("Island", 4, ai);
        islands.get(0).setTapped(true);
        Card oboro = addCard(CARD, ai);
        oboro.setSickness(false);
        moveToMain2(ai.getGame(), ai);
        AssertJUnit.assertEquals(0, ai.getLandsPlayedThisTurn());
        SpellAbility untap = untap(ai, oboro);
        AssertJUnit.assertFalse("the ability is readmitted", SpecialCardAi.RemoveDeckFilter.readmit(ai, untap));
        AssertJUnit.assertTrue("the ability is not a rollouts-only play", brains(ai).isFlatMcOnlyPlay(untap));
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(untap), extras);
        AssertJUnit.assertFalse("the walk approved the untap: " + approved, approved.contains(untap));
        AssertJUnit.assertFalse("discovery listed the untap: " + extras, extras.contains(untap));
    }

    @Test
    public void aCastByAnotherPlayerIsNotReadmitted() {
        // a guard: the card in the opponent's hand, cast by the opponent
        Player ai = setup();
        Player opp = ai.getGame().getPlayers().get(0);
        addCards("Island", 2, opp);
        addCardToZone(CARD, opp, ZoneType.Hand);
        moveToMain2(ai.getGame(), opp);
        SpellAbility cast = spell(opp, CARD);
        AssertJUnit.assertFalse("another player's cast is readmitted", SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
    }

    @Test
    public void theScriptKeepsItsHints() {
        // a pin of the script: AI:RemoveDeck:All kept, and AILogic$ Never on the Untap ability (the fix's line)
        Player ai = setup();
        Card oboro = addCard(CARD, ai);
        AssertJUnit.assertTrue("AI:RemoveDeck:All is gone", ComputerUtilCard.isCardRemAIDeck(oboro));
        SpellAbility untap = untap(ai, oboro);
        AssertJUnit.assertEquals("the Untap ability's AILogic", "Never", untap.getParam("AILogic"));
    }

    @Test
    public void warriorEnKorKeepsTheFilter() {
        // a neighbour: another AI:RemoveDeck:All creature with no row and no combo role stays rollouts-only
        Player ai = setup();
        addCards("Plains", 2, ai);
        addCardToZone("Warrior en-Kor", ai, ZoneType.Hand);
        moveToMain2(ai.getGame(), ai);
        SpellAbility cast = spell(ai, "Warrior en-Kor");
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        AssertJUnit.assertTrue(brains(ai).isFlatMcOnlyPlay(cast));
    }

    // ai: player 1 on the Default profile, Flat MC on
    private Player setup() {
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        AssertJUnit.assertTrue("Flat MC is off for the seat", brains(ai).flatMonteCarloActive());
        return ai;
    }

    private static SpellAbility spell(Player p, String name) {
        for (Card c : p.getCardsIn(ZoneType.Hand)) {
            if (name.equals(c.getName())) {
                SpellAbility sa = c.getFirstSpellAbility();
                sa.setActivatingPlayer(p);
                return sa;
            }
        }
        AssertJUnit.fail("no " + name + " in hand");
        return null;
    }

    // Oboro's Untap ability, stamped with its controller
    private static SpellAbility untap(Player ai, Card oboro) {
        for (SpellAbility sa : oboro.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.Untap) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no Untap ability on " + oboro);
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
