package forge.ai.ability;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtil;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Jace's Machinations (dead-card batch 6, row 23). Its cast, "until end of turn, you may activate loyalty abilities of
 * Jace planeswalkers you control on any player's turn any time you could cast an instant; empower Jace 8", is a root
 * SP$ Effect with no AILogic and no RememberObjects, so EffectAi.checkApiLogic drew its randomReturn roll and refused it
 * at the no-AILogic fallthrough (CantPlayAi) at every consult; behind that, its DB$ Empower rider met CannotPlayAi's
 * unconditional refusal in EmpowerAi.chkDrawback. The fix routes the cast, after that roll, to
 * SpecialCardAi.JacesMachinations.consider (our own hand cast, the end step of the opponent whose next turn is ours, an
 * empty stack, {2}{U} from real sources) and approves the rider under this card's own Effect cast. Red before the fix:
 * the end-step cast and the rider. Guards, green before and after: our own turn, the opponent's Main 1, two Islands,
 * the real resolution (an 8-loyalty Jace token), the one stock roll, Tam's Resistance's rider and Piracy, and the
 * script's shape. The seat plays the Default profile, as the stored games do.
 */
public class JacesMachinationsAiTest extends AITest {

    private static final String CARD = "Jace's Machinations";

    @Test
    public void castsAtOpponentsEndStep() {
        // red before the fix: EffectAi's no-AILogic fallthrough answered CantPlayAi (and, with only the EffectAi branch,
        // CannotPlayAi's refusal of the Empower rider)
        Player ai = setup(PhaseType.END_OF_TURN, false, 3);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(hardCast(ai)));
    }

    @Test
    public void holdsOnOwnTurn() {
        Player ai = setup(PhaseType.MAIN2, true, 3);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(hardCast(ai)));
    }

    @Test
    public void holdsBeforeOpponentsEndStep() {
        Player ai = setup(PhaseType.MAIN1, false, 3);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(hardCast(ai)));
    }

    @Test
    public void holdsWithoutMana() {
        // two Islands for {2}{U} at the opponent's end step
        Player ai = setup(PhaseType.END_OF_TURN, false, 2);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(hardCast(ai)));
    }

    @Test
    public void riderApproved() {
        // red before the fix: EmpowerAi fell through to CannotPlayAi.chkDrawback's CantPlayAi
        Player ai = setup(PhaseType.END_OF_TURN, false, 3);
        AbilitySub sub = hardCast(ai).getSubAbility();
        AssertJUnit.assertNotNull("the cast has no sub ability", sub);
        AssertJUnit.assertEquals(ApiType.Empower, sub.getApi());
        sub.setActivatingPlayer(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay,
                SpellApiToAi.Converter.get(sub).chkDrawbackWithSubs(ai, sub).decision());
    }

    @Test
    public void resolvesToAnEightLoyaltyToken() {
        // a guard of what the rollouts resolve, green before and after: the real cast at the opponent's end step makes
        // one Jace planeswalker token with eight loyalty
        Player ai = setup(PhaseType.END_OF_TURN, false, 3);
        Game game = ai.getGame();
        AssertJUnit.assertTrue("the cast was not played", ComputerUtil.handlePlayingSpellAbility(ai, hardCast(ai), null));
        playUntilStackClear(game);
        int tokens = 0;
        Card jace = null;
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (c.isToken() && c.isPlaneswalker() && c.getType().hasSubtype("Jace")) {
                tokens++;
                jace = c;
            }
        }
        AssertJUnit.assertEquals("Jace planeswalker tokens of ours", 1, tokens);
        AssertJUnit.assertEquals(8, jace.getCounters(CounterEnumType.LOYALTY));
    }

    @Test
    public void oneDrawOnARefusingConsult() {
        // the stock engine drew the randomReturn roll at every consult and nothing more; so does the fix
        Player ai = setup(PhaseType.MAIN2, true, 3);
        SpellAbility cast = hardCast(ai);
        long before = MyRandom.callCount();
        brains(ai).canPlaySa(cast);
        AssertJUnit.assertEquals("the consult on our own Main 2 drew", 1, MyRandom.callCount() - before);
    }

    @Test
    public void neighbours() {
        // green before and after: another card's Empower rider (Tam's Resistance: PutCounter, Pump, Empower) keeps
        // CannotPlayAi's refusal, and Piracy (another root SP$ Effect with StaticAbilities, no AILogic, no
        // RememberObjects; a sorcery, so consulted on our own Main 2) keeps the stock refusal and the one stock roll
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCards("Island", 3, ai);
        addCards("Forest", 1, ai);
        addCardToZone("Tam's Resistance", ai, ZoneType.Hand);
        addCardToZone("Piracy", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        game.getAction().checkStateEffects(true);

        SpellAbility tams = handSpell(ai, "Tam's Resistance");
        AssertJUnit.assertEquals(ApiType.PutCounter, tams.getApi());
        AbilitySub empower = tams.getSubAbility().getSubAbility();
        AssertJUnit.assertNotNull("Tam's Resistance has no Empower sub", empower);
        AssertJUnit.assertEquals(ApiType.Empower, empower.getApi());
        empower.setActivatingPlayer(ai);
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi,
                SpellApiToAi.Converter.get(empower).chkDrawbackWithSubs(ai, empower).decision());

        SpellAbility piracy = handSpell(ai, "Piracy");
        AssertJUnit.assertEquals(ApiType.Effect, piracy.getApi());
        AssertJUnit.assertNull(piracy.getParam("AILogic"));
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, brains(ai).canPlaySa(piracy));
        AssertJUnit.assertEquals("Piracy's consult drew", 1, MyRandom.callCount() - before);
    }

    @Test
    public void scriptShape() {
        // the shape the fix keys on: a root Effect with no AILogic and no RememberObjects, StaticAbilities InstantJace,
        // its sub an Empower of 8 with no Defined
        Player ai = setup(PhaseType.END_OF_TURN, false, 3);
        SpellAbility cast = hardCast(ai);
        AssertJUnit.assertEquals(ApiType.Effect, cast.getApi());
        AssertJUnit.assertFalse(cast.hasParam("AILogic"));
        AssertJUnit.assertFalse(cast.hasParam("RememberObjects"));
        AssertJUnit.assertEquals("InstantJace", cast.getParam("StaticAbilities"));
        AbilitySub sub = cast.getSubAbility();
        AssertJUnit.assertNotNull(sub);
        AssertJUnit.assertEquals(ApiType.Empower, sub.getApi());
        AssertJUnit.assertEquals("8", sub.getParam("Num"));
        AssertJUnit.assertFalse(sub.hasParam("Defined"));
    }

    // ai: player 1 on the Default profile with `islands` untapped Islands and the card in hand, in `phase` of its own
    // turn (aiTurn) or of the opponent's
    private Player setup(PhaseType phase, boolean aiTurn, int islands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opp = game.getPlayers().get(0);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        addCards("Island", islands, ai);
        addCardToZone(CARD, ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(phase, aiTurn ? ai : opp);
        game.getAction().checkStateEffects(true);
        return ai;
    }

    // the cast: the card's Effect spell
    private static SpellAbility hardCast(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                for (SpellAbility sa : c.getAllPossibleAbilities(ai, true)) {
                    if (sa.isSpell() && sa.getApi() == ApiType.Effect) {
                        sa.setActivatingPlayer(ai);
                        return sa;
                    }
                }
            }
        }
        AssertJUnit.fail("no cast of " + CARD + " in hand");
        return null;
    }

    private static SpellAbility handSpell(Player ai, String name) {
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
}
