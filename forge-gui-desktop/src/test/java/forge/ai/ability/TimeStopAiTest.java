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
import forge.game.GameObject;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.combat.Combat;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Time Stop (dead-card batch 5, row 53; precon:Odds and Ends (SLD)). EndTurnAi.canPlay refused every EndTurn spell
 * (CantPlayAi), so canPlaySa answered CantPlayAi on every board, and under Flat MC the script's AI:RemoveDeck:All kept
 * the cast out of the walk's approvals (isFlatMcOnlyPlay, TimeStopFlatMcTest). The fix routes the owner's own hand cast
 * to SpecialCardAi.TimeStop.consider: an opponent's turn, nothing of ours on the stack, real mana for {4}{U}{U}, and
 * either an opponent's spell on top worth stopping (a bomb of mana value 5 or more, a threat lethal to us, or a threat
 * to a valuable permanent of ours or to two or more of our nonland permanents that costs us more than it costs them),
 * or the opponent's declare-blockers step with attackers on us and our life in danger. Every other EndTurn card keeps
 * the stock refusal (Discontinuity), and Mandate of Peace's EndCombatPhase drawback answers as before.
 */
public class TimeStopAiTest extends AITest {

    private static final String CARD = "Time Stop";

    @Test
    public void stopsAWrathOnOurBoard() throws ReflectiveOperationException {
        // red before the fix: EndTurnAi.canPlay answered CantPlayAi
        Player ai = setup(6);
        Player opp = opponent(ai);
        addCard("Serra Angel", ai);
        addCard("Grizzly Bears", ai);
        castOntoStack(opp, "Wrath of God");
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, consider(ai));
        AssertJUnit.assertTrue(SpecialCardAi.RemoveDeckFilter.readmit(ai, spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void stopsALethalCombat() throws ReflectiveOperationException {
        // red before the fix: the opponent's Craw Wurm attacks us at 6 life, nothing of ours to block it
        Player ai = setup(6);
        Player opp = opponent(ai);
        ai.setLife(6, null);
        Card wurm = addCard("Craw Wurm", opp);
        Game game = ai.getGame();
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_BLOCKERS, opp);
        Combat combat = new Combat(opp);
        combat.addAttacker(wurm, ai);
        game.getPhaseHandler().setCombat(combat);
        AssertJUnit.assertTrue(SpecialCardAi.RemoveDeckFilter.readmit(ai, spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void holdsWithOurSpellOnTheStack() throws ReflectiveOperationException {
        // a guard: Time Stop would exile our own Counterspell (at their Grizzly Bears spell) under the Wrath
        Player ai = setup(6);
        Player opp = opponent(ai);
        addCard("Serra Angel", ai);
        addCard("Grizzly Bears", ai);
        SpellAbility bears = castOntoStack(opp, "Grizzly Bears");
        castOntoStack(ai, "Counterspell", bears);
        castOntoStack(opp, "Wrath of God");
        AssertJUnit.assertEquals(3, ai.getGame().getStack().size());
        AssertJUnit.assertEquals(AiPlayDecision.AnotherTime, consider(ai));
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, spell(ai, CARD)));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void holdsOnOurOwnTurn() throws ReflectiveOperationException {
        // a guard: ending our own turn costs us the rest of it
        Player ai = setup(6);
        Player opp = opponent(ai);
        addCard("Serra Angel", ai);
        addCard("Grizzly Bears", ai);
        ai.getGame().getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        castOntoStack(opp, "Wrath of God");
        AssertJUnit.assertEquals(AiPlayDecision.AnotherTime, consider(ai));
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the refusal drew", before, MyRandom.callCount());
    }

    @Test
    public void holdsForABearSpell() throws ReflectiveOperationException {
        // a guard: a two-mana creature spell is not worth a card and six mana
        Player ai = setup(6);
        Player opp = opponent(ai);
        addCard("Serra Angel", ai);
        castOntoStack(opp, "Grizzly Bears");
        AssertJUnit.assertEquals(AiPlayDecision.AnotherTime, consider(ai));
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the refusal drew", before, MyRandom.callCount());
    }

    @Test
    public void holdsForABigSorceryThatThreatensNothing() throws ReflectiveOperationException {
        // a guard: the bomb test reads permanent spells only; their Tidings (a five-mana sorcery that draws) threatens
        // nothing of ours and is not worth stopping
        Player ai = setup(6);
        Player opp = opponent(ai);
        addCard("Serra Angel", ai);
        castOntoStack(opp, "Tidings");
        AssertJUnit.assertEquals(5, ai.getGame().getStack().peekAbility().getHostCard().getCMC());
        AssertJUnit.assertEquals(AiPlayDecision.AnotherTime, consider(ai));
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the refusal drew", before, MyRandom.callCount());
    }

    @Test
    public void holdsWhenTheirBoardLosesMore() throws ReflectiveOperationException {
        // a guard (verifier A2): their own Wrath costs them four creatures and us two; stopping it would save their
        // bigger board
        Player ai = setup(6);
        Player opp = opponent(ai);
        addCard("Serra Angel", ai);
        addCard("Grizzly Bears", ai);
        addCard("Serra Angel", opp);
        addCard("Craw Wurm", opp);
        addCard("Grizzly Bears", opp);
        addCard("Air Elemental", opp);
        castOntoStack(opp, "Wrath of God");
        AssertJUnit.assertEquals(AiPlayDecision.AnotherTime, consider(ai));
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the refusal drew", before, MyRandom.callCount());
    }

    @Test
    public void holdsForAnAbilityOnTop() throws ReflectiveOperationException {
        // a guard (W1's isSpell): Visara the Dreadful's destroy ability at our Serra Angel is not a spell
        Player ai = setup(6);
        Player opp = opponent(ai);
        Card angel = addCard("Serra Angel", ai);
        Card visara = addCard("Visara the Dreadful", opp);
        SpellAbility destroy = null;
        for (SpellAbility sa : visara.getSpellAbilities()) {
            if (sa.isActivatedAbility() && sa.getApi() == ApiType.Destroy) {
                destroy = sa;
            }
        }
        AssertJUnit.assertNotNull(destroy);
        destroy.setActivatingPlayer(opp);
        destroy.getTargets().add(angel);
        ai.getGame().getStack().add(destroy);
        AssertJUnit.assertEquals(opp, ai.getGame().getStack().peekAbility().getActivatingPlayer());
        AssertJUnit.assertEquals(AiPlayDecision.AnotherTime, consider(ai));
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, CARD));
    }

    @Test
    public void holdsWhenUnaffordable() throws ReflectiveOperationException {
        // a guard (G2): stopsAWrathOnOurBoard's board with five Islands
        Player ai = setup(5);
        Player opp = opponent(ai);
        addCard("Serra Angel", ai);
        addCard("Grizzly Bears", ai);
        castOntoStack(opp, "Wrath of God");
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, consider(ai));
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, CARD));
        AssertJUnit.assertEquals("the refusal drew", before, MyRandom.callCount());
    }

    @Test
    public void discontinuityKeepsTheStockRefusal() throws ReflectiveOperationException {
        // a guard: another EndTurn spell on the Wrath board answers CantPlayAi from EndTurnAi.canPlay, as before
        Player ai = setup(6);
        Player opp = opponent(ai);
        addCardToZone("Discontinuity", ai, ZoneType.Hand);
        addCard("Serra Angel", ai);
        addCard("Grizzly Bears", ai);
        castOntoStack(opp, "Wrath of God");
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi, canPlayAndPayFor(ai, "Discontinuity"));
    }

    @Test
    public void mandateOfPeacesEndCombatDrawbackIsUnchanged() {
        // a guard: Mandate of Peace's DB$ EndCombatPhase sub still answers WillPlay in the opponent's combat with
        // attackers on us, and CantPlayAi outside it (EndTurnAi.chkDrawback, untouched)
        Player ai = setup(2);
        Player opp = opponent(ai);
        Card mandate = addCardToZone("Mandate of Peace", ai, ZoneType.Hand);
        SpellAbility root = mandate.getFirstSpellAbility();
        root.setActivatingPlayer(ai);
        SpellAbility sub = root.getSubAbility();
        AssertJUnit.assertEquals(ApiType.EndCombatPhase, sub.getApi());
        AssertJUnit.assertEquals(AiPlayDecision.CantPlayAi,
                SpellApiToAi.Converter.get(sub).chkDrawback(ai, sub).decision());

        Card wurm = addCard("Craw Wurm", opp);
        Game game = ai.getGame();
        game.getPhaseHandler().devModeSet(PhaseType.COMBAT_DECLARE_BLOCKERS, opp);
        Combat combat = new Combat(opp);
        combat.addAttacker(wurm, ai);
        game.getPhaseHandler().setCombat(combat);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay,
                SpellApiToAi.Converter.get(sub).chkDrawback(ai, sub).decision());
    }

    // ai: player 1 on the Default profile, `islands` untapped Islands, Time Stop in hand, in the opponent's Main 1
    private Player setup(int islands) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < islands; i++) {
            addCard("Island", ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, opponent(ai));
        return ai;
    }

    private static Player opponent(Player ai) {
        return ai.getGame().getPlayers().get(0);
    }

    // `name`'s spell on the stack, cast by `caster` at `targets` (unpaid: only the stack matters here)
    private SpellAbility castOntoStack(Player caster, String name, GameObject... targets) {
        Game game = caster.getGame();
        Card card = createCard(name, caster);
        card.setGameTimestamp(game.getNextTimestamp());
        game.getStackZone().add(card);
        SpellAbility spell = card.getFirstSpellAbility();
        spell.setActivatingPlayer(caster);
        for (GameObject t : targets) {
            spell.getTargets().add(t);
        }
        game.getStack().add(spell);
        AssertJUnit.assertEquals(caster, game.getStack().peekAbility().getActivatingPlayer());
        return spell;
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

    // SpecialCardAi.TimeStop.consider's own answer for the Time Stop in hand (canPlaySa folds every refusal into
    // CantPlayAi); on these boards it never reaches lifeInDanger, so it must draw nothing
    private static AiPlayDecision consider(Player ai) {
        long before = MyRandom.callCount();
        AiPlayDecision d = SpecialCardAi.TimeStop.consider(ai, spell(ai, CARD)).decision();
        AssertJUnit.assertEquals("consider drew", before, MyRandom.callCount());
        return d;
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
