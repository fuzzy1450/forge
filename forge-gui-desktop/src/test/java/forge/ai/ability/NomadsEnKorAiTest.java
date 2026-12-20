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
 * Nomads en-Kor (dead-card batch 6, row 27). {W} Creature - Kor Nomad Soldier 1/1: "{0}: The next 1 damage that would
 * be dealt to Nomads en-Kor this turn is dealt to target creature you control instead." (AI:RemoveDeck:All.) Under
 * Flat MC a hinted card with no RemoveDeckFilter.readmit row is a rollouts-only play (AiController.isFlatMcOnlyPlay),
 * and a creature spell is never discovered with broad discovery off, so the owner never cast it (0 of 323 holds on
 * 2.0.15+819d8d70e2b). The fix is SpecialCardAi.NomadsEnKor: a readmit row for the owner's own hand cast of the
 * creature, judged by the stock creature AI. The {0} redirect stays rollouts-only and undiscovered. Everything here
 * goes through the stock entries (the readmit switch, isFlatMcOnlyPlay, canPlayAndPayFor, the walk), so the class
 * compiles and runs on the code before the fix. castsInMainTwo is red before the fix; the redirect guard, the
 * opponent's cast, the script pin and the Warrior en-Kor neighbour are green before and after.
 */
public class NomadsEnKorAiTest extends AITest {

    private static final String CARD = "Nomads en-Kor";

    @Test
    public void castsInMainTwo() throws ReflectiveOperationException {
        // red before the fix: no readmit row, so the cast is a rollouts-only play and the walk never approves it
        Player ai = setup();
        addCards("Plains", 1, ai);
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
    public void theRedirectAbilityStaysOff() throws ReflectiveOperationException {
        // a guard: Nomads en-Kor and a Grizzly Bears in play and unsick, our Main 2. The {0} Effect ability stays
        // rollouts-only and discovery never offers it
        Player ai = setup();
        Card nomads = addCard(CARD, ai);
        nomads.setSickness(false);
        Card bears = addCard("Grizzly Bears", ai);
        bears.setSickness(false);
        moveToMain2(ai.getGame(), ai);
        SpellAbility redirect = redirect(ai, nomads);
        AssertJUnit.assertFalse("the ability is readmitted", SpecialCardAi.RemoveDeckFilter.readmit(ai, redirect));
        AssertJUnit.assertTrue("the ability is not a rollouts-only play", brains(ai).isFlatMcOnlyPlay(redirect));
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(redirect), extras);
        AssertJUnit.assertFalse("the walk approved the redirect: " + approved, approved.contains(redirect));
        AssertJUnit.assertFalse("discovery listed the redirect: " + extras, extras.contains(redirect));
    }

    @Test
    public void aCastByAnotherPlayerIsNotReadmitted() {
        // a guard: the card in the opponent's hand, cast by the opponent
        Player ai = setup();
        Player opp = ai.getGame().getPlayers().get(0);
        addCards("Plains", 1, opp);
        addCardToZone(CARD, opp, ZoneType.Hand);
        moveToMain2(ai.getGame(), opp);
        SpellAbility cast = spell(opp, CARD);
        AssertJUnit.assertFalse("another player's cast is readmitted", SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
    }

    @Test
    public void theScriptKeepsItsHint() {
        // a pin of the script: AI:RemoveDeck:All kept
        Player ai = setup();
        Card nomads = addCard(CARD, ai);
        AssertJUnit.assertTrue("AI:RemoveDeck:All is gone", ComputerUtilCard.isCardRemAIDeck(nomads));
    }

    @Test
    public void warriorEnKorKeepsTheFilter() {
        // a neighbour: the same redirect and hint on a card with no row stays rollouts-only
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

    // the {0} en-Kor Redirection ability, stamped with its controller
    private static SpellAbility redirect(Player ai, Card nomads) {
        for (SpellAbility sa : nomads.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.Effect) {
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no Effect ability on " + nomads);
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
