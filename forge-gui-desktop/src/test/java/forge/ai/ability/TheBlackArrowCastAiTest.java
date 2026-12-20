package forge.ai.ability;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * The Black Arrow (dead-card batch 6, row 32). AiController.checkETBEffectsPreparedCard dry-runs its enters trigger,
 * a DealDamage whose sub-ability DBDestroy destroys the Remembered (damaged) Dragon. In the dry run nothing is
 * remembered, so DestroyAi.checkApiLogicStock found its Defined list empty and refused (CantPlayAi); the trigger was
 * not mandatory, so doTriggerNoCostWithSubs answered CantPlayAi and canPlaySa vetoed every cast with BadEtbEffects.
 * The script's AILogic$ Always on DBDestroy (volcanic_offering's idiom) answers WillPlay before the empty-list
 * refusal, so the dry run answers what the damage's own target choice answered. The seat plays the Default profile
 * in its own Main 2. The legend rule keeps refusing a second copy (a guard, green before the fix and after).
 */
public class TheBlackArrowCastAiTest extends AITest {

    private static final String CARD = "The Black Arrow";

    @Test
    public void castsInOurMainTwoAtAnOpposingElf() {
        // red before the fix: canPlaySa answered BadEtbEffects here
        Player ai = setup();
        addCard("Llanowar Elves", opponent(ai));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));
    }

    @Test
    public void theEtbDryRunApproves() {
        // red before the fix: the Destroy rider's empty Defined list refused the dry run
        Player ai = setup();
        addCard("Llanowar Elves", opponent(ai));
        SpellAbility cast = spell(ai);
        AssertJUnit.assertTrue("the dry run refused the enters trigger",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
    }

    @Test
    public void castsAtAnEmptyOpposingBoard() {
        // red before the fix: with no opposing permanent the dry run pings the opponent's face
        Player ai = setup();
        AssertJUnit.assertTrue(opponent(ai).getCardsIn(ZoneType.Battlefield).isEmpty());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai)));
    }

    @Test
    public void aSecondCopyIsRefusedByTheLegendRule() {
        // a guard, green before the fix and after: PermanentAi's legend check refuses a second copy
        Player ai = setup();
        addCard(CARD, ai);
        AiPlayDecision decision = brains(ai).canPlaySa(spell(ai));
        AssertJUnit.assertFalse("a second Black Arrow was approved", decision == AiPlayDecision.WillPlay);
    }

    @Test
    public void theDestroyRiderCarriesAiLogicAlways() {
        // the line DestroyAi.checkApiLogicStock reads (AILogic Always): an upstream rewrite of the script that drops
        // the hint fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility destroy = etb(createCard(CARD, p)).getSubAbility();
        AssertJUnit.assertNotNull("no sub-ability under the enters trigger", destroy);
        AssertJUnit.assertEquals(ApiType.Destroy, destroy.getApi());
        AssertJUnit.assertEquals("Always", destroy.getParam("AILogic"));
        AssertJUnit.assertEquals("Remembered", destroy.getParam("Defined"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(destroy) instanceof DestroyAi);
    }

    // ai: player 1 on the Default profile in its own Main 2, three untapped Islands and The Black Arrow in hand
    private Player setup() {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < 3; i++) {
            addCard("Island", ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    private static SpellAbility spell(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                SpellAbility sa = c.getFirstSpellAbility();
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no " + CARD + " in hand");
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

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }
}
