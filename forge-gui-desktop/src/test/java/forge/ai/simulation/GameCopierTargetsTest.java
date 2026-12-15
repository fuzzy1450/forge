package forge.ai.simulation;

import static org.testng.Assert.assertSame;
import static org.testng.Assert.assertTrue;

import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import forge.game.Game;
import forge.game.ability.effects.CopyPermanentEffect;
import forge.game.card.Card;
import forge.game.card.CardCopyService;
import forge.game.card.CardFactory;
import forge.game.phase.PhaseType;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * The abilities of a token, and those a Clone has copied, are copied into a copy of the game from the original card's,
 * together with their targets. In the copy they start with none, as the abilities of a card made anew from its paper
 * card do: a target of the original game is a player or a card of that game.
 */
public class GameCopierTargetsTest extends FlatMcTestBase {
    /** {T}: Exchange target opponent's life total with Tree of Perdition's toughness. */
    private static final String TREE = "Tree of Perdition";

    @BeforeMethod
    public void secondMainPhase() {
        setUpGame();
        at(PhaseType.MAIN2, ai);
    }

    @Test
    public void aTokenCopysAbilityHasNoTargetInACopyOfTheGame() {
        assertNoTargetInACopy(tokenCopyOf(TREE));
    }

    @Test
    public void aClonesAbilityHasNoTargetInACopyOfTheGame() {
        final Card clone = put("Clone", ai, ZoneType.Battlefield);
        clone.addCloneState(CardFactory.getCloneStates(createCard(TREE, opp), clone, clone.getFirstSpellAbility()),
                game.getNextTimestamp());
        assertNoTargetInACopy(clone);
    }

    /** A sub-ability starts with none too: here the damage of a token copy of Extremis Elite, aimed at the opponent. */
    @Test
    public void aSubAbilitysTargetIsLeftOutOfTheCopy() {
        final Card elite = tokenCopyOf("Extremis Elite");
        activatedAbility(elite).getSubAbility().getTargets().add(opp);

        final Game copy = new GameCopier(game).makeCopy();

        final SpellAbility damage = activatedAbility(copy.findById(elite.getId())).getSubAbility();
        assertTrue(damage.getTargets().isEmpty(), "the targets in the copy: " + damage.getTargets());
    }

    /** The AI looks at the card's ability in the game and aims it at its opponent; in a copy of the game the same
     *  ability has no target. */
    private void assertNoTargetInACopy(final Card tree) {
        tree.setSickness(false);
        game.getAction().checkStateEffects(true);
        final SpellAbility exchange = activatedAbility(tree);
        exchange.setActivatingPlayer(ai);
        brain().canPlaySa(exchange);
        assertSame(exchange.getTargets().getFirstTargetedPlayer(), opp, "the AI's target in the game");

        final Game copy = new GameCopier(game).makeCopy();

        final SpellAbility copied = activatedAbility(copy.findById(tree.getId()));
        assertTrue(copied.getTargets().isEmpty(), "the targets in the copy: " + copied.getTargets());
    }

    /** A token copy of the card, made as Cackling Counterpart makes one. */
    private Card tokenCopyOf(final String name) {
        final SpellAbility counterpart = createCard("Cackling Counterpart", ai).getFirstSpellAbility();
        final Card prototype = CopyPermanentEffect.getProtoType(counterpart, createCard(name, ai), ai);
        return game.getAction().moveToPlay(new CardCopyService(prototype).copyCard(true), null, null);
    }

    private static SpellAbility activatedAbility(final Card c) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isActivatedAbility()) {
                return sa;
            }
        }
        throw new AssertionError(c + " has no activated ability");
    }
}
