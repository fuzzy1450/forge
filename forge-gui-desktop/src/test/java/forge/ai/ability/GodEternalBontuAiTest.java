package forge.ai.ability;

import java.lang.reflect.Method;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.card.mana.ManaAtom;
import forge.game.Game;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.mana.Mana;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * God-Eternal Bontu (dead-card batch 5, row 16). "When God-Eternal Bontu enters, sacrifice any number of other
 * permanents, then draw that many cards." The script's AI:RemoveDeck:All made the cast a Flat MC-only play with no
 * readmit row (AiController.isFlatMcOnlyPlay), so the owner held it 415 times and never cast it. Behind the hint the
 * stock resolution was a self-wrath: SacrificeWorth prices a land at 50 once six lands are out, under the 110 a drawn
 * card is worth, so MayDecisions.limitSacrifices kept every land. The fix is a G3 readmit row (our own Main 2, the
 * printed {3}{B}{B} within G2, no mana held), a name-gated chooser at ComputerUtil.choosePermanentsToSacrifice
 * (SpecialCardAi.GodEternalBontu.fodder: no land, no commander, no mana rock, no key card, only what one card is worth,
 * capped by the draws that help) and a dry-run hook in SacrificeAi.doTriggerNoCost after the stock answer (a stock
 * refusal is lifted only where the cast's mana fits). Every resolution case here resolves the enters trigger's own
 * ability with Bontu on the battlefield, as TriggerHandler resolves it (the ability with its trigger set), so the
 * chooser and the confirm are the ones a real resolution asks. Malevolent Witchkite, the same "sacrifice any number,
 * then draw that many" shape on another card, keeps the stock path (it fails isOwnSacrifice on its SacValid); Korvold,
 * Fae-Cursed King, whose enters trigger has Bontu's SacValid and a trigger root, is the case the paper name stops.
 */
public class GodEternalBontuAiTest extends AITest {

    private static final String CARD = "God-Eternal Bontu";
    private static final String KORVOLD = "Korvold, Fae-Cursed King";

    @Test
    public void castsInMainTwo() throws ReflectiveOperationException {
        // red before the fix: no readmit row, so the walk dropped the cast as a Flat MC-only play (the walk's own
        // check is GodEternalBontuFlatMcTest's); canPlayAndPayFor and the dry run approved it on this board already
        Player ai = setup();
        addCards("Swamp", 5, ai);
        Card bontu = addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(ai.getGame(), ai);
        SpellAbility cast = spell(ai);
        AssertJUnit.assertTrue("the readmit row refused our own Main 2", SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, cast));
        AssertJUnit.assertTrue("the dry run refused the enters trigger", brains(ai).checkETBEffects(bontu, cast, null));
    }

    @Test
    public void mainOneWaits() {
        // a guard, green before the fix and after: the row opens in our own Main 2 only
        Player ai = setup();
        addCards("Swamp", 5, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, spell(ai)));
    }

    @Test
    public void mainTwoRefusedWhenUnaffordable() {
        // the readmit's own {3}{B}{B} floor in our Main 2: four Swamps (the total short) and one Swamp with four Islands
        // (one black): no readmit, the cast stays a Flat MC-only play, and the refusal draws nothing
        for (String[] lands : new String[][] {{"Swamp", "Swamp", "Swamp", "Swamp"},
                {"Swamp", "Island", "Island", "Island", "Island"}}) {
            String board = String.join(", ", lands);
            Player ai = setup();
            for (String land : lands) {
                addCard(land, ai);
            }
            addCardToZone(CARD, ai, ZoneType.Hand);
            moveToMain2(ai.getGame(), ai);
            brains(ai).setFlatMonteCarloOverride(true);
            AssertJUnit.assertTrue("Flat MC is off for the seat", brains(ai).flatMonteCarloActive());
            SpellAbility cast = spell(ai);
            long before = MyRandom.callCount();
            AssertJUnit.assertFalse(board + ": the readmit row admits an unpayable cast",
                    SpecialCardAi.RemoveDeckFilter.readmit(ai, cast));
            AssertJUnit.assertTrue(board + ": the cast is no Flat MC-only play", brains(ai).isFlatMcOnlyPlay(cast));
            AssertJUnit.assertEquals(board + ": the refusal drew", before, MyRandom.callCount());
        }
    }

    @Test
    public void dryRunVetoLiftedOnEmptyBoard() {
        // red before the fix: no other permanent, so stock sacrificeTgtAI answers CantPlayAi and checkETBEffects false
        // (BadEtbEffects); the hook lifts it where {3}{B}{B} is there to pay
        Player ai = setup();
        Card bontu = addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(ai.getGame(), ai);
        floating(ai, ManaAtom.COLORLESS, 3);
        floating(ai, ManaAtom.BLACK, 2);
        AssertJUnit.assertTrue("the dry run kept the stock veto", brains(ai).checkETBEffects(bontu, spell(ai), null));
    }

    @Test
    public void dryRunVetoKeptWhenUnaffordable() {
        // a guard, green before the fix and after: {B}{B} does not pay the cast, so the stock refusal stands
        Player ai = setup();
        Card bontu = addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(ai.getGame(), ai);
        floating(ai, ManaAtom.BLACK, 2);
        AssertJUnit.assertFalse("the dry run lifted the veto without the mana",
                brains(ai).checkETBEffects(bontu, spell(ai), null));
    }

    @Test
    public void dryRunVetoKeptWithOneBlackSource() {
        // a guard, green before the fix and after: five sources pay the total, but one black does not pay {B}{B}, so
        // the stock refusal stands (castFits' black count, not its total)
        Player ai = setup();
        Card bontu = addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(ai.getGame(), ai);
        floating(ai, ManaAtom.COLORLESS, 4);
        floating(ai, ManaAtom.BLACK, 1);
        AssertJUnit.assertFalse("the dry run lifted the veto with one black source",
                brains(ai).checkETBEffects(bontu, spell(ai), null));
    }

    @Test
    public void korvoldKeepsTheStockDryRun() {
        // a guard on the paper-name gate, green before the fix and after: Korvold, Fae-Cursed King's "sacrifice another
        // permanent" has Bontu's SacValid (Permanent.Other) and a trigger root, so the name compare alone keeps the
        // hook off it. On an empty board with {3}{B}{B} floating, the stock cast-time dry run refuses (BadEtbEffects)
        Player ai = setup();
        Card korvold = addCardToZone(KORVOLD, ai, ZoneType.Hand);
        moveToMain2(ai.getGame(), ai);
        floating(ai, ManaAtom.COLORLESS, 3);
        floating(ai, ManaAtom.BLACK, 2);
        AssertJUnit.assertFalse("Korvold's trigger read as Bontu's",
                SpecialCardAi.GodEternalBontu.isOwnSacrifice(ai, etbOf(ai, korvold)));
        AssertJUnit.assertFalse("the dry run lifted Korvold's stock veto",
                brains(ai).checkETBEffects(korvold, spell(ai, KORVOLD), null));
    }

    @Test
    public void sacrificesTokensNeverLands() {
        // the stock-misuse pin, red before the fix: every one of these costs <= 110 to SacrificeWorth (a Swamp 50 at
        // seven lands), so limitSacrifices kept them all and the Swamps went
        Player ai = setup();
        addCards("Swamp", 7, ai);
        addToken("c_a_treasure_sac", ai);
        addToken("c_a_treasure_sac", ai);
        addToken("w_1_1_soldier", ai);
        Card bontu = addCard(CARD, ai);
        SpellAbility sac = etbOf(ai, bontu);
        AssertJUnit.assertTrue(SpecialCardAi.GodEternalBontu.isOwnSacrifice(ai, sac));
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(3, SpecialCardAi.GodEternalBontu.chooseSacrifice(ai,
                ai.getCardsIn(ZoneType.Battlefield), 10).size());
        AssertJUnit.assertEquals("the chooser drew", before, MyRandom.callCount());
        resolveEtb(ai, bontu);
        AssertJUnit.assertEquals(7, countCardsWithName(ai.getGame(), "Swamp"));
        AssertJUnit.assertEquals(0, ai.getTokensInPlay().size());
        AssertJUnit.assertEquals(3, ai.getCardsIn(ZoneType.Hand).size());
    }

    @Test
    public void sacrificesNothingWhenNothingIsCheap() {
        // red before the fix: seven lands make a Swamp cost 50, and stock gave up every one of them
        Player ai = setup();
        addCards("Swamp", 7, ai);
        Card bontu = addCard(CARD, ai);
        resolveEtb(ai, bontu);
        AssertJUnit.assertEquals(7, countCardsWithName(ai.getGame(), "Swamp"));
        AssertJUnit.assertEquals(0, ai.getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertTrue(bontu.isInPlay());
    }

    @Test
    public void keepsCreatureWorthMoreThanACard() {
        Player ai = setup();
        addCards("Swamp", 7, ai);
        addToken("c_a_treasure_sac", ai);
        Card baloth = addCard("Rumbling Baloth", ai);
        Card bontu = addCard(CARD, ai);
        resolveEtb(ai, bontu);
        AssertJUnit.assertEquals(7, countCardsWithName(ai.getGame(), "Swamp"));
        AssertJUnit.assertTrue("the vanilla 4/4 went", baloth.isInPlay());
        AssertJUnit.assertEquals(0, ai.getTokensInPlay().size());
        AssertJUnit.assertEquals(1, ai.getCardsIn(ZoneType.Hand).size());
    }

    @Test
    public void solRingAndSignetStay() {
        // red before the fix: Sol Ring costs 70 and Arcane Signet 100 to SacrificeWorth, both under a card's 110
        Player ai = setup();
        addCards("Swamp", 7, ai);
        Card solRing = addCard("Sol Ring", ai);
        Card signet = addCard("Arcane Signet", ai);
        addToken("c_a_treasure_sac", ai);
        addToken("c_a_treasure_sac", ai);
        Card bontu = addCard(CARD, ai);
        resolveEtb(ai, bontu);
        AssertJUnit.assertTrue("Sol Ring went", solRing.isInPlay());
        AssertJUnit.assertTrue("Arcane Signet went", signet.isInPlay());
        AssertJUnit.assertEquals(7, countCardsWithName(ai.getGame(), "Swamp"));
        AssertJUnit.assertEquals(0, ai.getTokensInPlay().size());
        AssertJUnit.assertEquals(2, ai.getCardsIn(ZoneType.Hand).size());
    }

    @Test
    public void noDeckOut() {
        // ten tokens and five cards in the library: at most library - 3 go
        Player ai = setupWithLibrary(5);
        for (int i = 0; i < 10; i++) {
            addToken("w_1_1_soldier", ai);
        }
        Card bontu = addCard(CARD, ai);
        resolveEtb(ai, bontu);
        AssertJUnit.assertEquals(8, ai.getTokensInPlay().size());
        AssertJUnit.assertEquals(2, ai.getCardsIn(ZoneType.Hand).size());
        AssertJUnit.assertEquals(3, ai.getCardsIn(ZoneType.Library).size());
    }

    @Test
    public void handSizeCap() {
        // six cards in hand, maximum hand size 7: one draw is all the hand keeps past cleanup
        Player ai = setup();
        for (int i = 0; i < 6; i++) {
            addCardToZone("Runeclaw Bear", ai, ZoneType.Hand);
        }
        for (int i = 0; i < 5; i++) {
            addToken("c_a_treasure_sac", ai);
        }
        Card bontu = addCard(CARD, ai);
        AssertJUnit.assertEquals(7, ai.getMaxHandSize());
        resolveEtb(ai, bontu);
        AssertJUnit.assertEquals(4, ai.getTokensInPlay().size());
        AssertJUnit.assertEquals(7, ai.getCardsIn(ZoneType.Hand).size());
    }

    @Test
    public void cannotDrawSacrificesNothing() {
        // the opponent's Maralen of the Mornsong: no player can draw, so every sacrifice would be for nothing
        Player ai = setup();
        Player opponent = ai.getGame().getPlayers().get(0);
        addCard("Maralen of the Mornsong", opponent);
        for (int i = 0; i < 5; i++) {
            addToken("c_a_treasure_sac", ai);
        }
        Card bontu = addCard(CARD, ai);
        AssertJUnit.assertFalse(ai.canDraw());
        resolveEtb(ai, bontu);
        AssertJUnit.assertEquals(5, ai.getTokensInPlay().size());
    }

    @Test
    public void tergridKeepsNontokenFodder() {
        // the opponent's Tergrid takes every nontoken permanent we sacrifice: only the token goes. Brindle Shoat is a
        // nontoken 1/1 with SacMe (cost 0), fodder anywhere else, and red before the fix (stock gave it up); a vanilla
        // nontoken 1/1 evaluates above 110 and would stay on either engine, proving nothing
        Player ai = setup();
        Player opponent = ai.getGame().getPlayers().get(0);
        addCard("Tergrid, God of Fright", opponent);
        Card shoat = addCard("Brindle Shoat", ai);
        addToken("c_a_treasure_sac", ai);
        Card bontu = addCard(CARD, ai);
        resolveEtb(ai, bontu);
        AssertJUnit.assertTrue("the nontoken 1/1 went to Tergrid", shoat.isInPlay());
        AssertJUnit.assertEquals(0, ai.getTokensInPlay().size());
        AssertJUnit.assertEquals(1, ai.getCardsIn(ZoneType.Hand).size());
    }

    @Test
    public void inDangerKeepsCreatureFodder() {
        // at the profile's AI_IN_DANGER_THRESHOLD a token traded for a card is a blocker lost: no creature goes
        Player ai = setup();
        ai.setLife(4, null);
        addToken("w_1_1_soldier", ai);
        addToken("w_1_1_soldier", ai);
        addToken("c_a_treasure_sac", ai);
        Card bontu = addCard(CARD, ai);
        resolveEtb(ai, bontu);
        AssertJUnit.assertEquals(2, ai.getTokensInPlay().size());
        AssertJUnit.assertTrue(ai.getTokensInPlay().stream().allMatch(Card::isCreature));
        AssertJUnit.assertEquals(1, ai.getCardsIn(ZoneType.Hand).size());
    }

    @Test
    public void anotherAnyNumberSacrificeUnchanged() {
        // a guard, green before the fix and after: Malevolent Witchkite's "sacrifice any number of artifacts,
        // enchantments and/or tokens, then draw that many" keeps the stock SacrificeWorth path, Sol Ring included
        Player ai = setup();
        addCards("Swamp", 7, ai);
        Card solRing = addCard("Sol Ring", ai);
        addToken("c_a_treasure_sac", ai);
        addToken("c_a_treasure_sac", ai);
        Card witchkite = addCard("Malevolent Witchkite", ai);
        AssertJUnit.assertFalse(SpecialCardAi.GodEternalBontu.isOwnSacrifice(ai, etbOf(ai, witchkite)));
        resolveEtb(ai, witchkite);
        AssertJUnit.assertFalse("stock gives up the Sol Ring for a card", solRing.isInPlay());
        AssertJUnit.assertEquals(0, ai.getTokensInPlay().size());
        AssertJUnit.assertEquals(3, ai.getCardsIn(ZoneType.Hand).size());
    }

    // ai: player 1 on the Default profile in its own Main 2, twenty cards in its library, an empty hand
    private Player setup() {
        return setupWithLibrary(20);
    }

    private Player setupWithLibrary(int library) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        fillLibrary(ai, library);
        moveToMain2(game, ai);
        return ai;
    }

    private void floating(Player ai, int colour, int n) {
        for (int i = 0; i < n; i++) {
            ai.getManaPool().addMana(new Mana((byte) colour, createCard("Swamp", ai), null, ai));
        }
    }

    // the enters trigger's ability resolved as TriggerHandler resolves it: activated by its controller, its trigger set
    private static void resolveEtb(Player ai, Card host) {
        AbilityUtils.resolve(etbOf(ai, host));
    }

    private static SpellAbility etbOf(Player ai, Card host) {
        ai.getGame().getAction().checkStateEffects(true);
        Trigger etb = null;
        for (Trigger t : host.getTriggers()) {
            if (t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Destination"))) {
                etb = t;
            }
        }
        AssertJUnit.assertNotNull("no enters trigger on " + host, etb);
        SpellAbility sa = etb.ensureAbility().copy(ai);
        sa.setTrigger(etb);
        AssertJUnit.assertEquals(ApiType.Sacrifice, sa.getApi());
        return sa;
    }

    private static SpellAbility spell(Player ai) {
        return spell(ai, CARD);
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
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
