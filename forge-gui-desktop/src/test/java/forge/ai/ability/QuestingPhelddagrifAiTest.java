package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Questing Phelddagrif (dead-card batch 6, row 6). {1}{G}{W}{U} 4/4 with three activated abilities that each give the
 * target opponent something (a 1/1 Hippo, 2 life, a card it may draw); AI:RemoveDeck:All. Under Flat MC a hinted card
 * with no RemoveDeckFilter.readmit row is a rollouts-only play (AiController.isFlatMcOnlyPlay), and a creature is never
 * discovered without broad discovery, so its owner cast it only through a Play effect. The fix is
 * SpecialCardAi.QuestingPhelddagrif: a readmit row for the owner's paid cast from hand in our own main phase on an
 * empty stack, under the stock Main-1 rule, with no held mana, when real mana pays G, W and U on separate sources (G1,
 * then Anikthea's Hall check). The three abilities keep the hint and stay rollouts-only. Everything here goes through
 * the stock entries (isFlatMcOnlyPlay, the readmit switch, canPlayAndPayFor, the walk), so the class compiles and runs
 * on the code before the fix: castsInMainTwo is red before it, the other three are guards, green before and after.
 */
public class QuestingPhelddagrifAiTest extends AITest {

    private static final String CARD = "Questing Phelddagrif";

    @Test
    public void castsInMainTwo() throws ReflectiveOperationException {
        // red before the fix: no readmit row, so the cast is a rollouts-only play and the walk never approves it
        Player ai = setup();
        bantLands(ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(ai.getGame(), ai);
        SpellAbility cast = spell(ai, CARD);
        AssertJUnit.assertFalse("the cast is still a rollouts-only play", brains(ai).isFlatMcOnlyPlay(cast));
        AssertJUnit.assertTrue(SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, cast));
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(cast), extras);
        AssertJUnit.assertTrue("the walk did not approve the cast; approved " + approved + ", discovered " + extras,
                approved.contains(cast));
    }

    @Test
    public void refusesWhenOneSourceStandsForTwoColours() {
        // a guard: three Forests and an Azorius Guildgate, the only W and the only U source. G1 alone passes (it counts
        // the Guildgate toward each colour it makes); Hall's condition fails, so the cast stays rollouts-only
        Player ai = setup();
        addCards("Forest", 3, ai);
        Card gate = addCard("Azorius Guildgate", ai);
        gate.setTapped(false);
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(ai.getGame(), ai);
        SpellAbility cast = spell(ai, CARD);
        AssertJUnit.assertFalse("the Guildgate is tapped", gate.isTapped());
        AssertJUnit.assertTrue("G1 alone refuses the board", SpecialCardAi.CommanderCastCeiling.affordable(ai, cast));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        AssertJUnit.assertTrue(brains(ai).isFlatMcOnlyPlay(cast));
    }

    @Test
    public void waitsInMainOne() {
        // a guard: the board of castsInMainTwo in our Main 1, no creature of ours: the stock Main-2 wait
        Player ai = setup();
        bantLands(ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        Game game = ai.getGame();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertTrue(ai.getCreaturesInPlay().isEmpty());
        SpellAbility cast = spell(ai, CARD);
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        AssertJUnit.assertTrue(brains(ai).isFlatMcOnlyPlay(cast));
    }

    @Test
    public void abilitiesStayRolloutsOnly() {
        // a guard: the card on the battlefield, untapped and not sick, with the lands of castsInMainTwo; each of its
        // three activated abilities keeps the hint
        Player ai = setup();
        bantLands(ai);
        Card phelddagrif = addCard(CARD, ai);
        phelddagrif.setSickness(false);
        phelddagrif.setTapped(false);
        moveToMain2(ai.getGame(), ai);
        int abilities = 0;
        for (SpellAbility sa : phelddagrif.getSpellAbilities()) {
            if (!sa.isActivatedAbility()) {
                continue;
            }
            sa.setActivatingPlayer(ai);
            abilities++;
            AssertJUnit.assertFalse("readmitted: " + sa, SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
            AssertJUnit.assertTrue("not rollouts-only: " + sa, brains(ai).isFlatMcOnlyPlay(sa));
        }
        AssertJUnit.assertEquals(3, abilities);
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

    // Forest, Forest, Plains, Island: {1}{G}{W}{U} with each colour on its own source
    private void bantLands(Player ai) {
        addCards("Forest", 2, ai);
        addCard("Plains", ai);
        addCard("Island", ai);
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
