package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.replacement.ReplaceMoved;
import forge.game.replacement.ReplacementEffect;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Kai Winn, Faithless Leader (dead-card batch 5, row 49). Its "as it enters" name is an ETBReplacement:Other NameCard
 * sub with no AILogic, so AiController.checkETBEffectsPreparedCard's dry run reached ChooseCardNameAi.doTriggerNoCost's
 * stock tail (CantPlayAi) and canPlaySa vetoed every cast with BadEtbEffects. The fix: a name-gated answer in
 * doTriggerNoCost (SpecialCardAi.KaiWinnFaithlessLeader.considerEtb, WillPlay), G1 in canPlayAndPayForFace before
 * canPayCost's test payment, and the class's own chooser taken by PlayerControllerAi.chooseCardName: an opposing
 * commander (command zone or battlefield), else the opposing permanent with the best non-mana activated ability, else
 * the stock pick. Guards: Meddling Mage, the same shape with no row, keeps the veto and the stock dry-run answer; with
 * nothing worth naming the stock pick stands. The seat plays the Default profile in its own Main 2, as the model class
 * CyberdriveAwakenerCastAiTest does.
 */
public class KaiWinnFaithlessLeaderAiTest extends AITest {

    private static final String CARD = "Kai Winn, Faithless Leader";
    private static final String WORF = "Worf, Defiant Commander";

    @Test
    public void castsInOurMainTwo() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects (the enters name's dry run, CantPlayAi)
        Player ai = setup(CARD, "Swamp", 2);
        SpellAbility cast = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the name", brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void namesTheOpponentsActivatedPermanent() {
        // red before the fix: the stock no-AILogic pick is the best opposing nonland card in the game, the Serra Angel
        // in the opponent's library
        Player ai = setup(CARD, "Swamp", 2);
        Player opp = opponent(ai);
        addCard("Icy Manipulator", opp);
        addCardToZone("Serra Angel", opp, ZoneType.Library);
        AssertJUnit.assertEquals("Icy Manipulator", SpecialCardAi.KaiWinnFaithlessLeader.chooseName(ai));
        AssertJUnit.assertEquals("Icy Manipulator", chooseCardName(ai));
    }

    @Test
    public void nothingWorthNamingKeepsTheStockPick() {
        // a guard, green before the fix and after: no commander, no activated ability, so the stock pick stands
        Player ai = setup(CARD, "Swamp", 2);
        addCard("Grizzly Bears", opponent(ai));
        AssertJUnit.assertNull(SpecialCardAi.KaiWinnFaithlessLeader.chooseName(ai));
        AssertJUnit.assertEquals("Grizzly Bears", chooseCardName(ai));
    }

    @Test
    public void meddlingMageKeepsTheEtbVeto() {
        // a guard, green before the fix and after: the same NameCard enters shape, no AILogic, no row
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCard("Plains", ai);
        addCard("Island", ai);
        addCardToZone("Meddling Mage", ai, ZoneType.Hand);
        moveToMain2(game, ai);
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai, "Meddling Mage")));
    }

    @Test
    public void theDryRunAnswersOnlyForKaiWinn() {
        // a guard, green before the fix and after: the stock tail of doTriggerNoCost is untouched for another host
        Player ai = setup(CARD, "Swamp", 2);
        Card mage = addCardToZone("Meddling Mage", ai, ZoneType.Hand);
        SpellAbility mageName = nameAbility(mage, ai);
        AssertJUnit.assertNull(mageName.getParam("AILogic"));
        ChooseCardNameAi handler = (ChooseCardNameAi) SpellApiToAi.Converter.get(mageName);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, handler.doTriggerNoCost(ai, mageName, false).decision());
    }

    @Test
    public void unpayableWindowDrawsNothingBeyondCanPlaySa() throws ReflectiveOperationException {
        // red without G1: canPayCost's test payment ran (and drew) in a window one Swamp cannot pay
        Player ai = setup(CARD, "Swamp", 1);
        AssertJUnit.assertFalse(SpecialCardAi.CommanderCastCeiling.affordable(ai, spell(ai, CARD)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void decidesToCastInOurMainTwo() {
        // red before the fix: BadEtbEffects kept it out of the candidates. The simulator's own search size
        // (GameRunner sets AI_FLAT_MONTE_CARLO_MAX false): the desktop maximum turns broad discovery on, which finds a
        // vetoed creature spell anyway (AiController's discovery test reads isFlatMonteCarloMax())
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        game.AI_FLAT_MONTE_CARLO_MAX = false;
        game.AI_TIMEOUT = 20;
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ai.setTeam(0);
        opp.setTeam(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        AiController brain = brains(ai);
        brain.setFlatMonteCarloOverride(true);
        AssertJUnit.assertTrue(brain.flatMonteCarloActive());
        addCard("Swamp", ai);
        addCard("Swamp", ai);
        Card kai = addCardToZone(CARD, ai, ZoneType.Hand);
        for (int i = 0; i < 10; i++) {
            addCardToZone("Swamp", ai, ZoneType.Library);
            addCardToZone("Plains", opp, ZoneType.Library);
        }
        moveToMain2(game, ai);
        game.getAction().checkStateEffects(true);
        List<SpellAbility> chosen = ai.getController().chooseSpellAbilityToPlay();
        AssertJUnit.assertNotNull("the AI chose nothing", chosen);
        AssertJUnit.assertTrue("the AI did not choose Kai Winn: " + chosen,
                chosen.stream().anyMatch(sa -> sa.isSpell() && sa.getHostCard() == kai));
    }

    @Test
    public void commanderInCommandZoneIsNamed() {
        Player ai = setup(CARD, "Swamp", 2);
        Player opp = opponent(ai);
        Card worf = addCardToZone(WORF, opp, ZoneType.Command);
        opp.addCommander(worf);
        AssertJUnit.assertTrue(worf.isCommander());
        addCard("Icy Manipulator", opp);
        // the Shivan Dragon in its library keeps the stock pick off Worf, so this is red before hook C
        addCardToZone("Shivan Dragon", opp, ZoneType.Library);
        AssertJUnit.assertEquals(WORF, chooseCardName(ai));
    }

    @Test
    public void namesTheBattlefieldCommander() {
        // the Flute's chooser skips a commander with no activated ability and names the Bauble; the Shivan Dragon in the
        // opponent's library makes the stock no-AILogic pick (the best opposing nonland card in the game) another card
        // than Worf, so the last line is red before hook C
        Player ai = setup(CARD, "Swamp", 2);
        battlefieldWorfAndBauble(ai);
        addCardToZone("Shivan Dragon", opponent(ai), ZoneType.Library);
        AssertJUnit.assertEquals("Wayfarer's Bauble", SpecialCardAi.DisruptorFlute.chooseName(ai));
        AssertJUnit.assertEquals(WORF, SpecialCardAi.KaiWinnFaithlessLeader.chooseName(ai));
        AssertJUnit.assertEquals(WORF, chooseCardName(ai));
    }

    @Test
    public void namesACardWeAlsoOwn() {
        Player ai = setup(CARD, "Swamp", 2);
        addCard("Icy Manipulator", opponent(ai));
        addCardToZone("Icy Manipulator", ai, ZoneType.Library);
        AssertJUnit.assertNull(SpecialCardAi.DisruptorFlute.chooseName(ai));
        AssertJUnit.assertEquals("Icy Manipulator", SpecialCardAi.KaiWinnFaithlessLeader.chooseName(ai));
    }

    @Test
    public void chooserDrawsNothing() {
        Player ai = setup(CARD, "Swamp", 2);
        battlefieldWorfAndBauble(ai);
        SpellAbility name = nameAbility(spell(ai, CARD).getHostCard(), ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(WORF, SpecialCardAi.KaiWinnFaithlessLeader.chooseName(ai));
        AssertJUnit.assertEquals("the chooser drew", before, MyRandom.callCount());
        AssertJUnit.assertTrue("the dry run refused", SpellApiToAi.Converter.get(name).doTrigger(ai, name, false));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    // ai: player 1 on the Default profile in its own Main 2, `lands` untapped basics of `land`, and `card` in hand
    private Player setup(String card, String land, int lands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < lands; i++) {
            addCard(land, ai);
        }
        addCardToZone(card, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    // Worf as the opponent's commander on its battlefield (two triggers, no activated ability), and a Wayfarer's Bauble
    private void battlefieldWorfAndBauble(Player ai) {
        Player opp = opponent(ai);
        Card worf = addCard(WORF, opp);
        opp.addCommander(worf);
        AssertJUnit.assertTrue(worf.isCommander());
        addCard("Wayfarer's Bauble", opp);
    }

    // section 7's call: the AI's chooser for Kai Winn's enters name
    private static String chooseCardName(Player ai) {
        SpellAbility name = nameAbility(spell(ai, CARD).getHostCard(), ai);
        return ((PlayerControllerAi) ai.getController()).chooseCardName(name, face -> true, "Card.nonLand", "");
    }

    // the overriding ability of the card's ReplaceMoved (enters) replacement, activated by `ai`
    private static SpellAbility nameAbility(Card card, Player ai) {
        SpellAbility found = null;
        for (ReplacementEffect re : card.getReplacementEffects()) {
            if (re instanceof ReplaceMoved && re.getOverridingAbility() != null) {
                AssertJUnit.assertNull("more than one enters replacement on " + card, found);
                found = re.getOverridingAbility();
            }
        }
        AssertJUnit.assertNotNull("no enters replacement on " + card, found);
        found.setActivatingPlayer(ai);
        return found;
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

    // canPlaySa's draws for the card's cast, with the host's castSA set first as canPlayAndPayFor sets it before its
    // canPlaySa (a bare canPlaySa leaves checkETBEffects to set and clear it), so the baseline is the same evaluation
    private static long canPlaySaDraws(Player ai) {
        SpellAbility sa = spell(ai, CARD);
        Card host = sa.getHostCard();
        host.setCastSA(sa);
        try {
            long before = MyRandom.callCount();
            AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(sa));
            return MyRandom.callCount() - before;
        } finally {
            host.setCastSA(null);
        }
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    private static AiPlayDecision canPlayAndPayFor(Player ai, String name) throws ReflectiveOperationException {
        SpellAbility sa = spell(ai, name);
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
