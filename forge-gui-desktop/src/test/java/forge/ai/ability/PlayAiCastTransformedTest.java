package forge.ai.ability;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.AITest;
import forge.game.Game;
import forge.game.ability.AbilityFactory;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * "When this battle is defeated, exile it, then cast it transformed", for a permanent that only copied a battle
 * (Clever Impersonator as Invasion of Fiora): in exile it is the card it is, with no back face. PlayEffect leaves such
 * a card where it is, but the AI's chooser asked for the spells of the back face first and threw a
 * NullPointerException (SpellPermanent's constructor, reached from AbilityUtils.getSpellsFromPlayEffect).
 */
public class PlayAiCastTransformedTest extends AITest {

    /** The second half of a Siege's defeated trigger, as CardFactoryUtil.setupSiegeAbilities writes it. */
    private static final String CAST_DEFEATED =
            "DB$ Play | Defined$ Remembered | WithoutManaCost$ True | Optional$ True | CastTransformed$ True";

    /** The exiled card's "cast it transformed", ready to resolve for the AI: the card is what the exile remembered. */
    private static SpellAbility castDefeated(final Card exiled, final Player ai) {
        final SpellAbility cast = AbilityFactory.getAbility(CAST_DEFEATED, exiled);
        cast.setActivatingPlayer(ai);
        exiled.addRemembered(exiled);
        return cast;
    }

    private Player aiInItsSecondMain(final Game game) {
        final Player ai = game.getPlayers().get(1);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        game.getAction().checkStateEffects(true);
        return ai;
    }

    @Test
    public void aDefeatedCopyOfABattleStaysInExile() {
        final Game game = initAndCreateGame();
        final Player ai = aiInItsSecondMain(game);
        final Card impersonator = addCardToZone("Clever Impersonator", ai, ZoneType.Exile);

        castDefeated(impersonator, ai).resolve();

        AssertJUnit.assertTrue("nothing is cast", game.getStack().isEmpty());
        AssertJUnit.assertEquals("the card with no back face stays in exile", 1,
                countCardsWithName(game, "Clever Impersonator", ZoneType.Exile));
    }

    /** The guard: a real battle has a back face, and the AI still casts it. */
    @Test
    public void aDefeatedBattleIsStillCastTransformed() {
        final Game game = initAndCreateGame();
        final Player ai = aiInItsSecondMain(game);
        final Card fiora = addCardToZone("Invasion of Fiora", ai, ZoneType.Exile);

        castDefeated(fiora, ai).resolve();

        AssertJUnit.assertFalse("the back face is cast\n" + gameStateToString(game), game.getStack().isEmpty());
        AssertJUnit.assertTrue("the battle left exile", ai.getCardsIn(ZoneType.Exile).isEmpty());
    }
}
