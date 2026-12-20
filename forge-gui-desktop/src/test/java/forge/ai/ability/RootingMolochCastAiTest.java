package forge.ai.ability;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;

import forge.ai.AiAbilityDecision;
import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpellApiToAi;
import forge.ai.simulation.LegalityGuard;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Rooting Moloch (dead-card batch 6, row 4). Its enters trigger exiles target card with a cycling ability from our
 * graveyard and lets us play it until the end of our next turn. With such a card in our graveyard the cast was refused
 * in AiController.saSideEffects: checkETBEffectsPreparedCard's dry run reached ChangeZoneAi.knownOriginTriggerAI's
 * isPreferredTarget, which keeps only opponents' cards for Destination$ Exile (BadEtbEffects). The fix: AILogic$
 * RootingMoloch on the script's TrigChangeZone, a knownOriginTriggerAI branch to SpecialCardAi.RootingMoloch.chooseTarget
 * (Thor, God of Thunder's budgeted pick over our graveyard's cycling cards, probe and stack-time call alike; no
 * candidate, no approval), and the RNG-free cast ceiling (G1) in AiController.canPlayAndPayForFace, only while a
 * cycling card is in our graveyard, drawing nothing beyond canPlaySa's own draws. The seat plays the Default profile,
 * as the stored games do. Guards, green before the fix and after: an empty graveyard and a graveyard with no cycling
 * card keep the veto, and Practiced Scrollsmith (the same own-graveyard exile shape, no AILogic) keeps its own.
 * SpecialCardAi.RootingMoloch is reached by reflection.
 */
public class RootingMolochCastAiTest extends AITest {

    private static final String CARD = "Rooting Moloch";
    private static final String HELPER = "forge.ai.SpecialCardAi$RootingMoloch";

    @Test
    public void castsWithACyclingCardInOurGraveyard() throws ReflectiveOperationException {
        // red before the fix: the dry run's isPreferredTarget kept only opposing cards, BadEtbEffects
        Player ai = setup("Mountain", 5);
        addCardToZone("Akroma's Vengeance", ai, ZoneType.Graveyard);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertTrue(hasCandidate(ai));
    }

    @Test
    public void theEtbDryRunApprovesAndDrawsNothing() {
        // red before the fix: the dry run refused (knownOriginTriggerAI's CantPlayAi)
        Player ai = setup("Mountain", 5);
        addCardToZone("Akroma's Vengeance", ai, ZoneType.Graveyard);
        SpellAbility cast = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the exile",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void chooserTakesTheBiggestCardThatFits() throws ReflectiveOperationException {
        // five lands: a budget of six. Eternal Dragon (7) does not fit; Akroma's Vengeance (6) is the biggest that does
        Player ai = setup("Mountain", 5);
        addCardToZone("Drifting Meadow", ai, ZoneType.Graveyard);
        Card vengeance = addCardToZone("Akroma's Vengeance", ai, ZoneType.Graveyard);
        addCardToZone("Eternal Dragon", ai, ZoneType.Graveyard);
        SpellAbility etb = molochsEtb(ai);
        AiAbilityDecision decision = chooseTarget(ai, etb, true);
        AssertJUnit.assertNotNull("no decision", decision);
        AssertJUnit.assertTrue(decision.willingToPlay());
        AssertJUnit.assertEquals(1, etb.getTargets().size());
        AssertJUnit.assertSame(vengeance, etb.getTargets().getFirstTargetedCard());
    }

    @Test
    public void chooserTakesATypecyclingCard() throws ReflectiveOperationException {
        // plainscycling is a cycling ability: seven lands, a budget of eight, Eternal Dragon (7) alone is the target
        Player ai = setup("Mountain", 7);
        Card dragon = addCardToZone("Eternal Dragon", ai, ZoneType.Graveyard);
        SpellAbility etb = molochsEtb(ai);
        AiAbilityDecision decision = chooseTarget(ai, etb, true);
        AssertJUnit.assertNotNull("no decision", decision);
        AssertJUnit.assertTrue(decision.willingToPlay());
        AssertJUnit.assertSame(dragon, etb.getTargets().getFirstTargetedCard());
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // four Mountains make four: G1 refuses {4}{R}, and the refusal adds nothing to canPlaySa's draws
        Player ai = setup("Mountain", 4);
        addCardToZone("Akroma's Vengeance", ai, ZoneType.Graveyard);
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
        AssertJUnit.assertFalse(castAffordable(ai, spell(ai, CARD)));
    }

    @Test
    public void rescueWithoutACandidateReachesCanPayCost() throws ReflectiveOperationException {
        // a guard on the floor's candidate gate: an empty graveyard, life 2 against three Grizzly Bears, so the
        // life-in-danger rescue approves the cast as it did before the fix; four Mountains and a Boros Signet pay {4}{R}
        // though G1 under-counts the Signet, and with no cycling card in our graveyard the floor stays out of the way
        Player ai = setup("Mountain", 4);
        addCard("Boros Signet", ai);
        addCards("Grizzly Bears", 3, ai.getGame().getPlayers().get(0));
        ai.setLife(2, null);
        AssertJUnit.assertFalse(hasCandidate(ai));
        AssertJUnit.assertFalse("G1 counts the Signet", castAffordable(ai, spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void aiChoosesTheCastInMainTwo() {
        // red before the fix: BadEtbEffects kept Moloch out of the candidates
        Player ai = setup("Mountain", 5);
        ai.addLandPlayedThisTurn();
        addCardToZone("Akroma's Vengeance", ai, ZoneType.Graveyard);
        AssertJUnit.assertNotNull(molochsChosenCast(ai));
    }

    @Test
    public void theExiledCardIsPlayableFromExile() {
        // red before the fix: Moloch is never cast. Six lands: a budget of seven, Akroma's Vengeance the biggest
        Player ai = setup("Mountain", 6);
        ai.addLandPlayedThisTurn();
        Game game = ai.getGame();
        Card meadow = addCardToZone("Drifting Meadow", ai, ZoneType.Graveyard);
        Card vengeance = addCardToZone("Akroma's Vengeance", ai, ZoneType.Graveyard);
        SpellAbility cast = molochsChosenCast(ai);
        AssertJUnit.assertNotNull("the AI did not choose Moloch's cast", cast);
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, cast, null));
        playUntilStackClear(game);
        while (!game.isGameOver() && game.getStack().addAllTriggeredAbilitiesToStack()) {
            playUntilStackClear(game);
        }
        game.getAction().checkStateEffects(true);
        boolean molochInPlay = false;
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            molochInPlay |= CARD.equals(c.getName());
        }
        AssertJUnit.assertTrue("Moloch is not on the battlefield", molochInPlay);
        // the card as the game holds it now (a zone change may hand the moved card a new object)
        Card exiled = game.getCardState(vengeance);
        AssertJUnit.assertTrue("Akroma's Vengeance was not exiled", exiled.isInZone(ZoneType.Exile));
        AssertJUnit.assertTrue("Drifting Meadow left the graveyard",
                game.getCardState(meadow).isInZone(ZoneType.Graveyard));
        AssertJUnit.assertFalse("Akroma's Vengeance is not playable from exile (command zone: "
                + game.getCardsIn(ZoneType.Command) + ")", exiled.mayPlay(ai).isEmpty());
    }

    @Test
    public void emptyGraveyardKeepsTheVeto() throws ReflectiveOperationException {
        // a guard, green before the fix and after: no cycling card to exile, so the probe still refuses (Moloch
        // itself, a card of ours with cycling, keeps etbWithoutTarget false), and the floor does not bind
        Player ai = setup("Mountain", 5);
        AssertJUnit.assertTrue(ai.getCardsIn(ZoneType.Graveyard).isEmpty());
        SpellAbility cast = spell(ai, CARD);
        AssertJUnit.assertFalse(LegalityGuard.etbWithoutTarget(ai, cast.getHostCard()));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(cast));
        AssertJUnit.assertFalse(hasCandidate(ai));
    }

    @Test
    public void aNonCyclingCardIsNeverTaken() {
        // a guard, green before the fix and after: an instant without cycling is no candidate
        Player ai = setup("Mountain", 5);
        addCardToZone("Lightning Bolt", ai, ZoneType.Graveyard);
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void practicedScrollsmithKeepsItsVeto() {
        // a guard, green before the fix and after: the same own-graveyard exile shape with no AILogic still reaches
        // isPreferredTarget, which keeps only opposing cards, so its dry run refuses with an instant in our graveyard
        String scrollsmith = "Practiced Scrollsmith";
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < 2; i++) {
            addCard("Mountain", ai);
            addCard("Plains", ai);
        }
        addCardToZone(scrollsmith, ai, ZoneType.Hand);
        addCardToZone("Lightning Bolt", ai, ZoneType.Graveyard);
        moveToMain2(game, ai);
        SpellAbility cast = spell(ai, scrollsmith);
        AssertJUnit.assertNull(etb(cast.getHostCard()).getParam("AILogic"));
        AssertJUnit.assertFalse("Scrollsmith's dry run approved",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
    }

    @Test
    public void theScriptsTriggerLineCarriesTheLogic() {
        // the line ChangeZoneAi.knownOriginTriggerAI reads: an upstream rewrite of the script that drops the hint
        // fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertEquals(ApiType.ChangeZone, etb.getApi());
        AssertJUnit.assertEquals("RootingMoloch", etb.getParam("AILogic"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(etb) instanceof ChangeZoneAi);
    }

    // ai: player 1 on the Default profile in its own Main 2, `lands` untapped basics of `land`, and Moloch in hand
    private Player setup(String land, int lands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < lands; i++) {
            addCard(land, ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    // the AI's chosen play for this priority when it is Moloch's cast, else null
    private static SpellAbility molochsChosenCast(Player ai) {
        List<SpellAbility> plays = ai.getController().chooseSpellAbilityToPlay();
        if (plays == null) {
            return null;
        }
        for (SpellAbility sa : plays) {
            if (sa.isSpell() && sa.getHostCard() != null && CARD.equals(sa.getHostCard().getName())) {
                return sa;
            }
        }
        return null;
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

    // the enters ability of a Moloch on our battlefield, its activating player set, as the stack-time call sees it
    private SpellAbility molochsEtb(Player ai) {
        SpellAbility etb = etb(addCard(CARD, ai));
        etb.setActivatingPlayer(ai);
        return etb;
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

    private static AiAbilityDecision chooseTarget(Player ai, SpellAbility sa, boolean mandatory)
            throws ReflectiveOperationException {
        return (AiAbilityDecision) helper("chooseTarget", new Class<?>[] {Player.class, SpellAbility.class,
                boolean.class}, ai, sa, mandatory);
    }

    private static boolean hasCandidate(Player ai) throws ReflectiveOperationException {
        return (Boolean) helper("hasCandidate", new Class<?>[] {Player.class}, ai);
    }

    private static boolean castAffordable(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        return (Boolean) helper("castAffordable", new Class<?>[] {Player.class, SpellAbility.class}, ai, sa);
    }

    // SpecialCardAi.RootingMoloch's public static methods, by reflection (see the class comment)
    private static Object helper(String name, Class<?>[] types, Object... args) throws ReflectiveOperationException {
        Method m = Class.forName(HELPER).getMethod(name, types);
        try {
            return m.invoke(null, args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException) {
                throw (RuntimeException) e.getCause();
            }
            throw e;
        }
    }
}
