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
 * Wirewood Symbiote (dead-card batch 6, row 19). {G} Creature - Insect 1/1: "Return an Elf you control to its owner's
 * hand: Untap target creature. Activate only once each turn." (AI:RemoveDeck:All, the ability AILogic$ Never.) Under
 * Flat MC a hinted card with no RemoveDeckFilter.readmit row is a rollouts-only play (AiController.isFlatMcOnlyPlay),
 * and a creature spell is never discovered with broad discovery off, so the owner never cast the 1/1. The fix is
 * SpecialCardAi.WirewoodSymbiote: a readmit row for the owner's own regular cast of the creature spell from its own
 * hand, nothing else; the Untap ability stays a rollouts-only play that discovery refuses. Everything here goes through
 * the stock entries (the readmit switch, isFlatMcOnlyPlay, canPlayAndPayFor, the walk), so the class compiles and runs
 * on the code before the fix. Red before the fix: castsInMainTwo. Guards and the neighbour, green before and after:
 * the Untap ability, another player's cast, the script's hints and Warrior en-Kor.
 */
public class WirewoodSymbioteAiTest extends AITest {

    private static final String CARD = "Wirewood Symbiote";

    @Test
    public void castsInMainTwo() throws ReflectiveOperationException {
        // red before the fix: no readmit row, so the cast is a rollouts-only play and discovery refuses a creature
        Player ai = setup();
        addCard("Forest", ai);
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
        AssertJUnit.assertFalse("the cast was also discovered: " + extras, extras.contains(cast));
    }

    @Test
    public void theUntapAbilityStaysOff() throws ReflectiveOperationException {
        // guard: the activated ability keeps the filter and AILogic$ Never keeps discovery off it
        Player ai = setup();
        Card symbiote = addCard(CARD, ai);
        symbiote.setSickness(false);
        addCard("Llanowar Elves", ai).setSickness(false);
        Card bears = addCard("Grizzly Bears", ai);
        bears.setSickness(false);
        bears.tap(true, null, null);
        moveToMain2(ai.getGame(), ai);
        SpellAbility untap = untapAbility(ai, symbiote);
        AssertJUnit.assertFalse("the Untap ability is readmitted", SpecialCardAi.RemoveDeckFilter.readmit(ai, untap));
        AssertJUnit.assertTrue("the Untap ability is not a rollouts-only play", brains(ai).isFlatMcOnlyPlay(untap));
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(untap), extras);
        AssertJUnit.assertFalse("the walk approved the Untap ability: " + approved, approved.contains(untap));
        AssertJUnit.assertFalse("the walk discovered the Untap ability: " + extras, extras.contains(untap));
    }

    @Test
    public void aCastByAnotherPlayerIsNotReadmitted() {
        // guard: the opponent's cast of its own Symbiote keeps the filter
        Player ai = setup();
        Player opp = ai.getGame().getPlayers().get(0);
        addCard("Forest", opp);
        addCardToZone(CARD, opp, ZoneType.Hand);
        moveToMain2(ai.getGame(), opp);
        SpellAbility cast = spell(opp, CARD);
        AssertJUnit.assertFalse("another player's cast is readmitted", SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
    }

    @Test
    public void theScriptKeepsItsHints() {
        // pin: AI:RemoveDeck:All and the ability's AILogic$ Never stay in the script
        Player ai = setup();
        Card symbiote = addCard(CARD, ai);
        AssertJUnit.assertTrue("AI:RemoveDeck:All left the script", ComputerUtilCard.isCardRemAIDeck(symbiote));
        AssertJUnit.assertEquals("Never", untapAbility(ai, symbiote).getParam("AILogic"));
    }

    @Test
    public void warriorEnKorKeepsTheFilter() {
        // neighbour: a hinted creature no readmit row names stays rollouts-only
        Player ai = setup();
        addCards("Plains", 2, ai);
        addCardToZone("Warrior en-Kor", ai, ZoneType.Hand);
        moveToMain2(ai.getGame(), ai);
        SpellAbility cast = spell(ai, "Warrior en-Kor");
        AssertJUnit.assertFalse("Warrior en-Kor is readmitted", SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        AssertJUnit.assertTrue("Warrior en-Kor is not a rollouts-only play", brains(ai).isFlatMcOnlyPlay(cast));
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

    // the Symbiote's Untap ability, stamped with its controller
    private static SpellAbility untapAbility(Player ai, Card symbiote) {
        for (SpellAbility sa : symbiote.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.Untap) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no Untap ability on " + symbiote);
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
