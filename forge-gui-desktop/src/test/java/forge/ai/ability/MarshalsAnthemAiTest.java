package forge.ai.ability;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.keyword.Keyword;
import forge.game.keyword.KeywordInterface;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Marshal's Anthem (dead-card batch 3, row 2) at the cast, after the merge of upstream ebd5c068f1f. Its own paid cast is
 * judged by SpecialCardAi.MarshalsAnthem.considerCast, which stores the number of kicks it chose on the spell, 0
 * included, and the cast pays what is stored (PlayerControllerAi.chooseNumberForKeywordCost). Upstream's cb2eef72c74
 * makes that method read a stored 0 on a multikicker as left over from an earlier feasibility check and pay every
 * affordable kick, up to 10 (Everflowing Chalice must not be cast for {0}). The Anthem's 0 is a judgment, no creature
 * card in our graveyard worth a kick, so its judged cast keeps it; every other multikicker card keeps upstream's check.
 */
public class MarshalsAnthemAiTest extends AITest {

    private static final String CARD = "Marshal's Anthem";

    @Test
    public void aJudgedCastWithNothingToReturnResolvesUnkicked() {
        // red before the fix: the stored 0 is checked again at the cast, and both kicks the eight Plains afford are paid
        Player ai = setup(null);
        Card anthem = inHand(ai);
        SpellAbility cast = castOf(anthem, ai);
        AssertJUnit.assertEquals("two creatures for the anthem: worth casting", AiPlayDecision.WillPlay,
                brains(ai).canPlaySa(cast));
        KeywordInterface kicker = anthem.getKeywords(Keyword.MULTIKICKER).iterator().next();
        AssertJUnit.assertTrue("the judged cast stores its kicks", cast.hasOptionalKeywordAmount(kicker));
        AssertJUnit.assertEquals("no creature card of mana value 2 or more to return: no kick", 0,
                cast.getOptionalKeywordAmount(kicker));
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, cast, null));
        resolve(ai);
        AssertJUnit.assertEquals("the Anthem was cast with no kick", 0, onBattlefield(ai).getKickerMagnitude());
        AssertJUnit.assertEquals("only its own {2}{W}{W} was paid", 4, tappedPlains(ai));
    }

    @Test
    public void aJudgedKickIsPaidAsJudged() {
        // green before and after: a stored amount above 0 was always paid as stored
        Player ai = setup("Hill Giant");
        Card anthem = inHand(ai);
        SpellAbility cast = castOf(anthem, ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(cast));
        KeywordInterface kicker = anthem.getKeywords(Keyword.MULTIKICKER).iterator().next();
        AssertJUnit.assertEquals("one creature card worth a kick: one kick", 1, cast.getOptionalKeywordAmount(kicker));
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, cast, null));
        resolve(ai);
        AssertJUnit.assertEquals("the Anthem was cast with its one kick", 1, onBattlefield(ai).getKickerMagnitude());
        AssertJUnit.assertEquals("{2}{W}{W} and one {1}{W} were paid", 6, tappedPlains(ai));
    }

    // ai: player 1 on the Default profile in its own Main 2, eight untapped Plains, two Grizzly Bears, a Llanowar Elves
    // card in the graveyard (mana value 1: no kick buys it) beside the given creature card, and Marshal's Anthem in hand
    private Player setup(String inGraveyard) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCards("Plains", 8, ai);
        addCards("Grizzly Bears", 2, ai);
        addCardToZone("Llanowar Elves", ai, ZoneType.Graveyard);
        if (inGraveyard != null) {
            addCardToZone(inGraveyard, ai, ZoneType.Graveyard);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    private static SpellAbility castOf(Card card, Player ai) {
        SpellAbility sa = card.getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        return sa;
    }

    // the spell resolves: the Anthem enters (its enters trigger waits, unresolved)
    private static void resolve(Player ai) {
        ai.getGame().getStack().resolveStack();
        ai.getGame().getAction().checkStateEffects(true);
    }

    private static Card inHand(Player ai) {
        return find(ai, ZoneType.Hand);
    }

    private static Card onBattlefield(Player ai) {
        return find(ai, ZoneType.Battlefield);
    }

    private static Card find(Player ai, ZoneType zone) {
        for (Card c : ai.getCardsIn(zone)) {
            if (CARD.equals(c.getName())) {
                return c;
            }
        }
        AssertJUnit.fail("no " + CARD + " in " + zone);
        return null;
    }

    private static int tappedPlains(Player ai) {
        int n = 0;
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if ("Plains".equals(c.getName()) && c.isTapped()) {
                n++;
            }
        }
        return n;
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }
}
