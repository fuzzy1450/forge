package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Hustle // Bustle (dead-card batch 3, row 98), Bustle's half, after the merge of upstream ebd5c068f1f. Bustle's
 * SetState sub is refused by SetStateAi.chkDrawback unless SpecialCardAi.HustleBustle.considerBustle, reached from
 * PumpAllAi.checkApiLogic for our own cast from hand, has marked it. Upstream's 3c0713efe09 answers WillPlay for a
 * pump whose next attack is lethal (PumpAllAi.lethalWithPump) ahead of that branch, so on exactly those turns the mark
 * was never set and Bustle was refused. Our own cast now goes to the fork's branch whatever the lethal check says.
 * Each board: player 1 on the Default profile in its own Main 1, six Mountains, three Grizzly Bears that can attack,
 * Hustle // Bustle in hand, and an opponent with no creature, asked as the AI asks its playable list
 * (AiController.canPlayAndPayFor, whose host switch the fork's key reads).
 */
public class HustleBustleAiTest extends AITest {

    private static final String CARD = "Hustle // Bustle";

    @Test
    public void bustleIsCastWhenThePumpIsLethal() {
        // red before the fix: upstream's lethal WillPlay came first, the sub was not marked, and SetStateAi refused it
        Player ai = setup(12);
        SpellAbility bustle = bustle(ai);
        AssertJUnit.assertTrue("three 4/4 tramplers against 12 life and no blocker: lethal with the pump",
                PumpAllAi.lethalWithPump(ai, ai.getCreaturesInPlay(), bustle, 2, 2, List.of("Trample")));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, bustle));
    }

    @Test
    public void bustleIsCastForThreeAttackers() {
        // green before and after: not lethal (12 damage against 20 life), so the fork's branch always answered here
        Player ai = setup(20);
        SpellAbility bustle = bustle(ai);
        AssertJUnit.assertFalse(PumpAllAi.lethalWithPump(ai, ai.getCreaturesInPlay(), bustle, 2, 2, List.of("Trample")));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, bustle));
    }

    private Player setup(int opponentLife) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCards("Mountain", 6, ai);
        for (Card bear : addCards("Grizzly Bears", 3, ai)) {
            bear.setSickness(false);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        opp.setLife(opponentLife, null);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        return ai;
    }

    // the Bustle half's spell of the card in hand
    private static SpellAbility bustle(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (!CARD.equals(c.getName())) {
                continue;
            }
            for (SpellAbility sa : c.getSpellAbilities()) {
                if (sa.isSpell() && sa.getApi() == ApiType.PumpAll) {
                    sa.setActivatingPlayer(ai);
                    return sa;
                }
            }
        }
        AssertJUnit.fail("no Bustle spell in hand");
        return null;
    }

    // the regular-cast entry the playable list uses (private): the split half's host switch, then canPlayAndPayForFace
    private static AiPlayDecision canPlayAndPayFor(Player ai, SpellAbility sa) {
        try {
            Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
            m.setAccessible(true);
            return (AiPlayDecision) m.invoke(((PlayerControllerAi) ai.getController()).getAi(), sa);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }
}
