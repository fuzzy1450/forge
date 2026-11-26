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
import forge.ai.SpecialCardAi;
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
 * Thor, God of Thunder (dead-card batch 5, row 7). Its enters trigger exiles target Equipment, instant or sorcery
 * card from our graveyard and lets us play it until the end of our next turn. The cast was refused two ways in
 * AiController.saSideEffects: with no such card in our graveyard LegalityGuard.etbWithoutTarget answered true
 * (BadEtbEffects), and with one or more checkETBEffectsPreparedCard's dry run reached ChangeZoneAi.isPreferredTarget,
 * which keeps only opponents' cards for Destination$ Exile (BadEtbEffects). The fix: AILogic$ ThorGodOfThunder on the
 * script's TrigExile, a knownOriginTriggerAI branch to SpecialCardAi.ThorGodOfThunder.chooseTarget (the probe
 * approves; the mandatory call picks our card most likely to be played by the end of our next turn), a name skip in
 * etbWithoutTarget, and the RNG-free cast ceiling in AiController.canPlayAndPayForFace (G1 plus Anikthea's colour
 * check), drawing nothing beyond canPlaySa's own draws. The seat plays the Default profile, as the stored games do.
 * Guards, green before the fix and after: Practiced Scrollsmith (Thor's exact enters shape, no AILogic) keeps
 * etbWithoutTarget's veto on an empty graveyard, and Anikthea's own branch still approves its probe.
 * SpecialCardAi.ThorGodOfThunder is reached by reflection, so the class compiles on the unfixed code and every case
 * runs red there.
 */
public class ThorGodOfThunderCastAiTest extends AITest {

    private static final String CARD = "Thor, God of Thunder";
    private static final String HELPER = "forge.ai.SpecialCardAi$ThorGodOfThunder";

    @Test
    public void castsWithAnInstantInOurGraveyard() throws ReflectiveOperationException {
        // red before the fix: the dry run's isPreferredTarget kept only opposing cards, BadEtbEffects
        Player ai = setup("Mountain", 5);
        addCardToZone("Lightning Bolt", ai, ZoneType.Graveyard);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void castsWithAnEmptyGraveyard() throws ReflectiveOperationException {
        // red before the fix: LegalityGuard.etbWithoutTarget answered true (no candidate), BadEtbEffects at
        // saSideEffects before the dry run
        Player ai = setup("Mountain", 5);
        AssertJUnit.assertTrue(ai.getCardsIn(ZoneType.Graveyard).isEmpty());
        Card thor = spell(ai, CARD).getHostCard();
        AssertJUnit.assertFalse("etbWithoutTarget still vetoes Thor", LegalityGuard.etbWithoutTarget(ai, thor));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theEtbDryRunApprovesAndDrawsNothing() {
        // red before the fix: the dry run refused (knownOriginTriggerAI's CantPlayAi)
        Player ai = setup("Mountain", 5);
        addCardToZone("Lightning Bolt", ai, ZoneType.Graveyard);
        SpellAbility cast = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the exile",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
    }

    @Test
    public void chooserTakesTheBiggestCardThatFits() throws ReflectiveOperationException {
        // five lands: a budget of six. Insurrection (8) does not fit; Chaos Warp (3) is the biggest that does
        Player ai = setup("Mountain", 5);
        addCardToZone("Lightning Bolt", ai, ZoneType.Graveyard);
        Card warp = addCardToZone("Chaos Warp", ai, ZoneType.Graveyard);
        addCardToZone("Insurrection", ai, ZoneType.Graveyard);
        SpellAbility etb = thorsEtb(ai);
        AssertJUnit.assertTrue(chooseTarget(ai, etb, true).willingToPlay());
        AssertJUnit.assertEquals(1, etb.getTargets().size());
        AssertJUnit.assertSame(warp, etb.getTargets().getFirstTargetedCard());
    }

    @Test
    public void chooserTakesAFlashbackCardLast() throws ReflectiveOperationException {
        // a flashback card keeps its graveyard cast only while it stays there: a plain card first
        Player ai = setup("Mountain", 5);
        addCardToZone("Faithless Looting", ai, ZoneType.Graveyard);
        Card shock = addCardToZone("Shock", ai, ZoneType.Graveyard);
        SpellAbility etb = thorsEtb(ai);
        AssertJUnit.assertTrue(chooseTarget(ai, etb, true).willingToPlay());
        AssertJUnit.assertSame(shock, etb.getTargets().getFirstTargetedCard());

        Player alone = setup("Mountain", 5);
        Card looting = addCardToZone("Faithless Looting", alone, ZoneType.Graveyard);
        SpellAbility etb2 = thorsEtb(alone);
        AssertJUnit.assertTrue(chooseTarget(alone, etb2, true).willingToPlay());
        AssertJUnit.assertSame(looting, etb2.getTargets().getFirstTargetedCard());
    }

    @Test
    public void chooserNeverTakesAnOpposingCard() throws ReflectiveOperationException {
        // only the opponent's graveyard holds an instant: nothing of ours to take, no target
        Player ai = setup("Mountain", 5);
        Player opponent = ai.getGame().getPlayers().get(0);
        addCardToZone("Lightning Bolt", opponent, ZoneType.Graveyard);
        SpellAbility etb = thorsEtb(ai);
        AssertJUnit.assertTrue(chooseTarget(ai, etb, true).willingToPlay());
        AssertJUnit.assertTrue(etb.getTargets().isEmpty());
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // four Mountains make four: G1 refuses {3}{R}{R}, and the refusal adds nothing to canPlaySa's draws
        Player ai = setup("Mountain", 4);
        addCardToZone("Lightning Bolt", ai, ZoneType.Graveyard);
        AssertJUnit.assertFalse(castAffordable(ai, spell(ai, CARD)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void refusesWithOneRedSource() throws ReflectiveOperationException {
        // five lands pay the total, but only one makes red: G1's red-shard count (one red against {R}{R}) refuses
        // already. With every coloured pip red, the separate-mana check after G1 refuses nothing G1 passes (a source
        // of "X mana of any one color" pays both {R} from one activation), so G1 is pinned here directly
        Player ai = setup("Island", 4);
        addCard("Mountain", ai);
        addCardToZone("Lightning Bolt", ai, ZoneType.Graveyard);
        AssertJUnit.assertFalse(SpecialCardAi.CommanderCastCeiling.affordable(ai, spell(ai, CARD)));
        AssertJUnit.assertFalse(castAffordable(ai, spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theScriptsTriggerLineCarriesTheLogic() {
        // the line ChangeZoneAi.knownOriginTriggerAI reads: an upstream rewrite of the script that drops the hint
        // fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertEquals(ApiType.ChangeZone, etb.getApi());
        AssertJUnit.assertEquals("ThorGodOfThunder", etb.getParam("AILogic"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(etb) instanceof ChangeZoneAi);
    }

    @Test
    public void aniktheaKeepsItsOwnBranch() {
        // a guard, green before the fix and after: Anikthea's AILogic still reaches its own chooser, which approves
        // the probe on an empty graveyard
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        String anikthea = "Anikthea, Hand of Erebos";
        addCardToZone(anikthea, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        SpellAbility cast = spell(ai, anikthea);
        SpellAbility etb = etb(cast.getHostCard());
        AssertJUnit.assertEquals("AniktheaHandOfErebos", etb.getParam("AILogic"));
        AssertJUnit.assertTrue("Anikthea's probe refused", brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
    }

    @Test
    public void practicedScrollsmithKeepsTheEmptyGraveyardVeto() {
        // a guard for the etbWithoutTarget name skip, green before the fix and after: Thor's exact enters shape
        // (an own-graveyard targeted exile, no TargetMin$ 0, no AILogic) on an empty graveyard is still refused
        String scrollsmith = "Practiced Scrollsmith";
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < 2; i++) {
            addCard("Mountain", ai);
            addCard("Plains", ai);
        }
        addCardToZone(scrollsmith, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        AssertJUnit.assertTrue(ai.getCardsIn(ZoneType.Graveyard).isEmpty());
        SpellAbility cast = spell(ai, scrollsmith);
        AssertJUnit.assertNull(etb(cast.getHostCard()).getParam("AILogic"));
        AssertJUnit.assertTrue(LegalityGuard.etbWithoutTarget(ai, cast.getHostCard()));
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(cast));
    }

    @Test
    public void aiChoosesThorsCastInMainTwo() {
        // red before the fix: BadEtbEffects kept Thor out of the candidates
        Player ai = setup("Mountain", 5);
        ai.addLandPlayedThisTurn();
        addCardToZone("Lightning Bolt", ai, ZoneType.Graveyard);
        AssertJUnit.assertNotNull(thorsChosenCast(ai));
    }

    @Test
    public void theExiledCardIsPlayableFromExile() {
        // red before the fix: Thor is never cast. Six lands: a budget of seven, Chaos Warp the biggest that fits
        Player ai = setup("Mountain", 6);
        ai.addLandPlayedThisTurn();
        Game game = ai.getGame();
        Card bolt = addCardToZone("Lightning Bolt", ai, ZoneType.Graveyard);
        Card warp = addCardToZone("Chaos Warp", ai, ZoneType.Graveyard);
        SpellAbility cast = thorsChosenCast(ai);
        AssertJUnit.assertNotNull("the AI did not choose Thor's cast", cast);
        AssertJUnit.assertTrue(ComputerUtil.handlePlayingSpellAbility(ai, cast, null));
        playUntilStackClear(game);
        while (!game.isGameOver() && game.getStack().addAllTriggeredAbilitiesToStack()) {
            playUntilStackClear(game);
        }
        game.getAction().checkStateEffects(true);
        boolean thorInPlay = false;
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            thorInPlay |= CARD.equals(c.getName());
        }
        AssertJUnit.assertTrue("Thor is not on the battlefield", thorInPlay);
        // the card as the game holds it now (a zone change may hand the moved card a new object)
        Card exiled = game.getCardState(warp);
        AssertJUnit.assertTrue("Chaos Warp was not exiled", exiled.isInZone(ZoneType.Exile));
        AssertJUnit.assertTrue("Lightning Bolt left the graveyard", game.getCardState(bolt).isInZone(ZoneType.Graveyard));
        AssertJUnit.assertFalse("Chaos Warp is not playable from exile (command zone: "
                + game.getCardsIn(ZoneType.Command) + ")", exiled.mayPlay(ai).isEmpty());
    }

    // ai: player 1 on the Default profile in its own Main 2, `lands` untapped basics of `land`, and Thor in hand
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

    // the AI's chosen play for this priority when it is Thor's cast, else null
    private static SpellAbility thorsChosenCast(Player ai) {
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

    // the enters ability of a Thor on our battlefield, its activating player set, as the stack-time call sees it
    private SpellAbility thorsEtb(Player ai) {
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

    private static boolean castAffordable(Player ai, SpellAbility sa) throws ReflectiveOperationException {
        return (Boolean) helper("castAffordable", new Class<?>[] {Player.class, SpellAbility.class}, ai, sa);
    }

    // SpecialCardAi.ThorGodOfThunder's public static methods, by reflection (see the class comment)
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
