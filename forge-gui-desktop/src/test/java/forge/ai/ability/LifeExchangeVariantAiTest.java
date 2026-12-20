package forge.ai.ability;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertTrue;

import org.testng.annotations.Test;

import forge.ai.LobbyPlayerAi;
import forge.ai.simulation.FlatMcTestBase;
import forge.game.ability.effects.CopyPermanentEffect;
import forge.game.card.Card;
import forge.game.card.CardCopyService;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * Tree of Perdition's ability is aimed anew each time the AI looks at it: its old target is cleared before the opponent
 * is added. Added beside the old one, the opponent would be a second target, or none at all where the old one is the
 * same player in another game, which a list of targets takes for it (GameEntity.equals compares ids).
 */
public class LifeExchangeVariantAiTest extends FlatMcTestBase {
    /** {T}: Exchange target opponent's life total with Tree of Perdition's toughness (13). */
    private static final String TREE = "Tree of Perdition";

    /** The AI's second main phase with Monte Carlo on, as in a desktop game, and a creature it can cast, so that there
     *  are two plays to compare. */
    private void secondMainPhase() {
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_FLAT_MONTE_CARLO_MAX = true;
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        at(PhaseType.MAIN2, ai);
        put("Forest", 2, ai, ZoneType.Battlefield);
        put("Grizzly Bears", ai, ZoneType.Hand);
        for (final Player p : game.getPlayers()) {
            put("Forest", 10, p, ZoneType.Library);
        }
    }

    /**
     * In a rollout's copy of the game, a token copy's ability can hold the target the AI gave it in the real game. The
     * copy's opponent replaces it, so the real opponent's life is left alone while the AI only chooses a play.
     */
    @Test(timeOut = 120000)
    public void choosingAPlayWithATokenCopyLeavesTheRealOpponentsLifeAlone() {
        setUpGame();
        secondMainPhase();
        final SpellAbility counterpart = createCard("Cackling Counterpart", ai).getFirstSpellAbility();
        final Card prototype = CopyPermanentEffect.getProtoType(counterpart, createCard(TREE, ai), ai);
        final Card tree = game.getAction().moveToPlay(new CardCopyService(prototype).copyCard(true), null, null);
        tree.setSickness(false);
        game.getAction().checkStateEffects(true);

        brain().chooseSpellAbilityToPlay(); // only chooses: the test plays nothing

        assertEquals(opp.getLife(), 20, "the real opponent's life after the AI has only chosen a play");
        assertTrue(brain().getLastFlatMonteCarloResult().rollouts > 0, "the rollouts ran");
    }

    /**
     * With two opponents the rollouts aim the ability at each, and the AI looks at it again afterwards: its own target
     * replaces the other, so the ability has one target and the AI activates it. The first opponent in turn order, the
     * one the AI aims at, has the most life, so that the AI's own target is the best one.
     */
    @Test(timeOut = 120000)
    public void withTwoOpponentsTheAiActivatesTheCard() {
        game = initAndCreateThreePlayerGame();
        ai = game.getPlayers().get(1);
        opp = game.getPlayers().get(2);
        final Player other = game.getPlayers().get(0);
        secondMainPhase();
        opp.setLife(40, null);
        final Card tree = put(TREE, ai, ZoneType.Battlefield);
        tree.setSickness(false);
        game.getAction().checkStateEffects(true);

        playUntilPhase(game, PhaseType.END_OF_TURN);

        assertEquals(opp.getLife(), 13, "the life exchanged with the tree's toughness, the tree "
                + (tree.isTapped() ? "tapped" : "untapped"));
        assertEquals(other.getLife(), 20);
    }
}
