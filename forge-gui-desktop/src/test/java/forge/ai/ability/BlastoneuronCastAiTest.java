package forge.ai.ability;

import java.lang.reflect.Method;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.AbilityKey;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.keyword.Keyword;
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
 * Blastoneuron (dead-card batch 5, row 10). AiController.checkETBEffectsPreparedCard dry-runs its enters trigger, a
 * targeted DB$ ChangeZone from our graveyard to exile (ValidTgts$ Creature.YouOwn+cmcLE3), and
 * ChangeZoneAi.isPreferredTarget's exile branch kept only opponents' cards unless the ability carries AITgtOwnCards:
 * every legal target is ours, so the list emptied, the dry run failed and canPlaySa vetoed every cast (BadEtbEffects at
 * saSideEffects). The script's AITgtOwnCards$ True lifts that filter, and the pick is getBestAI of our own creature
 * cards (getBestCreatureAI). The name-gated G1 floor in AiController.canPlayAndPayForFace (SpecialCardAi.Blastoneuron)
 * then refuses, after canPlaySa and before canPayCost, a window real mana cannot pay, drawing nothing beyond canPlaySa's
 * own draws, as A's veto drew nothing after canPlaySa. The seat plays the Default profile, as the stored games do.
 * Guards, green before the fix and after: an empty graveyard and an opponent's creature card only (no legal target,
 * LegalityGuard.etbWithoutTarget), and the Main-1 wait (PermanentAi's hold answers inside canPlaySa).
 */
public class BlastoneuronCastAiTest extends AITest {

    private static final String CARD = "Blastoneuron";

    @Test
    public void castsWithABearInOurGraveyard() throws ReflectiveOperationException {
        // red before the fix: canPlaySa answered BadEtbEffects here (the opponents-only exile filter emptied the list)
        Player ai = setup(4);
        addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(spell(ai, CARD)));
        SpellAbility cast = spell(ai, CARD);
        long before = MyRandom.callCount();
        AssertJUnit.assertTrue("the dry run refused the exile",
                brains(ai).checkETBEffects(cast.getHostCard(), cast, null));
        AssertJUnit.assertEquals("the dry run drew", before, MyRandom.callCount());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void theTriggerTakesTheBestOwnCreatureCard() {
        // Serra Angel (mana value 5) is no legal target; of the two legal ones the evaluator prefers the 3/3. The
        // optional ask (the cast-time dry run's) is red before the fix: the opponents-only filter emptied the list. The
        // mandatory ask (the real trigger's) found a target before the fix too, through isUnpreferredTarget
        Player ai = setup(4);
        addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        Card watchwolf = addCardToZone("Watchwolf", ai, ZoneType.Graveyard);
        addCardToZone("Serra Angel", ai, ZoneType.Graveyard);
        SpellAbility etb = etb(spell(ai, CARD).getHostCard());
        etb.setActivatingPlayer(ai);
        AssertJUnit.assertTrue("the optional trigger found no target", brains(ai).doTrigger(etb, false));
        AssertJUnit.assertSame(watchwolf, etb.getTargetCard());
        etb.resetTargets();
        AssertJUnit.assertTrue("the mandatory trigger found no target", brains(ai).doTrigger(etb, true));
        AssertJUnit.assertSame(watchwolf, etb.getTargetCard());
    }

    @Test
    public void declinesWithAnEmptyGraveyard() {
        // a guard, green before the fix and after: no legal target, LegalityGuard.etbWithoutTarget refuses
        Player ai = setup(4);
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void declinesWithOnlyAnOpponentsCreatureCard() {
        // a guard, green before the fix and after: the opponent's Grizzly Bears is no legal target (Creature.YouOwn)
        Player ai = setup(4);
        Player opponent = ai.getGame().getPlayers().get(0);
        addCardToZone("Grizzly Bears", opponent, ZoneType.Graveyard);
        AssertJUnit.assertEquals(AiPlayDecision.BadEtbEffects, brains(ai).canPlaySa(spell(ai, CARD)));
    }

    @Test
    public void theScriptsTriggerLineCarriesAiTgtOwnCards() {
        // the line ChangeZoneAi.isPreferredTarget reads (AITgtOwnCards): an upstream rewrite of the script that drops
        // the hint fails here, by name, instead of turning the fix off without a word
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        SpellAbility etb = etb(createCard(CARD, p));
        AssertJUnit.assertEquals(ApiType.ChangeZone, etb.getApi());
        AssertJUnit.assertEquals("Graveyard", etb.getParam("Origin"));
        AssertJUnit.assertEquals("Exile", etb.getParam("Destination"));
        AssertJUnit.assertTrue("the enters trigger lost AITgtOwnCards", etb.hasParam("AITgtOwnCards"));
        AssertJUnit.assertEquals("True", etb.getParam("AITgtOwnCards"));
        AssertJUnit.assertTrue(SpellApiToAi.Converter.get(etb) instanceof ChangeZoneAi);
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // three Swamps cannot pay {3}{B}: G1 refuses, and the refusal adds nothing to canPlaySa's draws (without the
        // floor canPayCost answers CantAfford too, after its isManaSourceReserved draws)
        Player ai = setup(3);
        addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        AssertJUnit.assertFalse(SpecialCardAi.CommanderCastCeiling.affordable(ai, spell(ai, CARD)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void resolvesExilingTheBearForAHastyCopyAndTheDrain() {
        // a resolution pin: the enters trigger exiles our Grizzly Bears, a hasty token copy of it enters under our
        // control, and the leave-graveyard trigger drains the opponent for one
        Player ai = setup(4);
        Game game = ai.getGame();
        Player opponent = game.getPlayers().get(0);
        addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        int ourLife = ai.getLife();
        int theirLife = opponent.getLife();
        Card card = spell(ai, CARD).getHostCard();
        AssertJUnit.assertNotNull(game.getAction().moveToPlay(card, ai, null, AbilityKey.newMap()));
        game.getTriggerHandler().runWaitingTriggers();
        AssertJUnit.assertTrue("the enters trigger is not on the stack",
                !game.getStack().isEmpty() || game.getStack().hasSimultaneousStackEntries());
        for (int i = 0; i < 10 && (!game.getStack().isEmpty() || game.getStack().hasSimultaneousStackEntries()); i++) {
            playUntilStackClear(game);
        }
        AssertJUnit.assertTrue("the Grizzly Bears was not exiled", hasNamed(ai, ZoneType.Exile, "Grizzly Bears", false));
        AssertJUnit.assertTrue("no hasty Grizzly Bears token of ours on the battlefield",
                hasNamed(ai, ZoneType.Battlefield, "Grizzly Bears", true));
        AssertJUnit.assertEquals("the opponent was not drained", theirLife - 1, opponent.getLife());
        AssertJUnit.assertEquals("we gained no life", ourLife + 1, ai.getLife());
    }

    @Test
    public void mainOneKeepsTheStockWait() throws ReflectiveOperationException {
        // a guard, green before the fix and after: PermanentAi's Main-2 hold answers inside canPlaySa, before the block
        Player ai = setup(4);
        addCardToZone("Grizzly Bears", ai, ZoneType.Graveyard);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, CARD));
    }

    // ai: player 1 on the Default profile in its own Main 2, `swamps` untapped Swamps, and the card in hand
    private Player setup(int swamps) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < swamps; i++) {
            addCard("Swamp", ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    // a card named `name` of ours in `zone`; with `hastyToken`, a token with haste
    private static boolean hasNamed(Player ai, ZoneType zone, String name, boolean hastyToken) {
        for (Card c : ai.getCardsIn(zone)) {
            if (!name.equals(c.getName())) {
                continue;
            }
            if (!hastyToken || (c.isToken() && c.getController().equals(ai) && c.hasKeyword(Keyword.HASTE))) {
                return true;
            }
        }
        return false;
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
}
