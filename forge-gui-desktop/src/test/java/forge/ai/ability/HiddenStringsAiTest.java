package forge.ai.ability;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import forge.ai.AITest;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.PlayerController;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Hidden Strings (dead-card batch 6, row 7). "You may tap or untap target permanent, then you may tap or untap another
 * target permanent." {1}{U} sorcery, Cipher, AI:RemoveDeck:All. Under Flat MC the hint made it a play for the rollouts
 * alone (AiController.isFlatMcOnlyPlay, no RemoveDeckFilter.readmit row), discovery never offers it (playKind OTHER),
 * and TapOrUntapAi aims both targets at opponents only (TapAiBase.tapPrefTargeting), so with no opposing permanent the
 * cast was refused (CantPlayAi). The fix is SpecialCardAi.HiddenStrings: a readmit row for the owner's hand cast in our
 * own main phase on an empty stack when two tapped permanents of ours make 3 or more mana for a tap and that mana casts
 * a nonland card in hand we cannot cast now; a TapOrUntapAi.checkApiLogic name gate that targets those two, and a
 * chkDrawback override that keeps the sub's target. Red before the fix: the first three tests. Guards, green before
 * the fix and after: the rest.
 */
public class HiddenStringsAiTest extends AITest {

    private static final String CARD = "Hidden Strings";

    @Test
    public void untapsTheTwoManaRocksInMainTwo() throws ReflectiveOperationException {
        // red before the fix: the stock targeting finds no opposing permanent and answers CantPlayAi
        Player ai = setup(2, List.of("Mana Vault", "Sol Ring"), "Air Elemental");
        Card vault = onBattlefield(ai, "Mana Vault");
        Card ring = onBattlefield(ai, "Sol Ring");
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai, sa));
        AssertJUnit.assertSame("first target", vault, sa.getTargets().getFirstTargetedCard());
        AssertJUnit.assertSame("second target", ring, sa.getSubAbility().getTargets().getFirstTargetedCard());
    }

    @Test
    public void readmittedUnderFlatMc() {
        // red before the fix: no readmit row, so a play for the rollouts alone
        Player ai = setup(2, List.of("Mana Vault", "Sol Ring"), "Air Elemental");
        SpellAbility sa = spell(ai, CARD);
        AssertJUnit.assertTrue("not readmitted", SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
        AssertJUnit.assertFalse("still only a play for the rollouts", brains(ai).isFlatMcOnlyPlay(sa));
    }

    @Test
    public void walkApprovesTheCast() throws ReflectiveOperationException {
        // red before the fix: the walk sent the hinted play to discovery only (isFlatMcOnlyPlay), and discovery
        // refuses a TapOrUntap play, so it was never in the approved list
        Player ai = setup(2, List.of("Mana Vault", "Sol Ring"), "Air Elemental");
        Game game = ai.getGame();
        game.AI_TIMEOUT = Integer.MAX_VALUE;
        game.AI_CAN_USE_TIMEOUT = false;
        SpellAbility cast = spell(ai, CARD);
        List<SpellAbility> extras = new ArrayList<>();
        List<SpellAbility> approved = walk(ai, List.of(cast), extras);
        AssertJUnit.assertTrue("the walk does not approve the cast; approved " + approved + ", discovered " + extras,
                approved.contains(cast));
        AssertJUnit.assertFalse("an approved line is not a discovered one as well: " + extras, extras.contains(cast));
    }

    @Test
    public void refusesUnpayable() throws ReflectiveOperationException {
        // a guard: one Island cannot pay {1}{U}
        Player ai = setup(1, List.of("Mana Vault", "Sol Ring"), "Air Elemental");
        SpellAbility sa = spell(ai, CARD);
        AiPlayDecision decision = canPlayAndPayFor(ai, sa);
        AssertJUnit.assertTrue("cast with one Island: " + decision, decision != AiPlayDecision.WillPlay);
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
    }

    @Test
    public void refusesWithNothingToCast() throws ReflectiveOperationException {
        // a guard: Opt (mana value 1) is castable without the untaps (three Islands leave one after the {1}{U})
        Player ai = setup(3, List.of("Mana Vault", "Sol Ring"), "Opt");
        SpellAbility sa = spell(ai, CARD);
        AiPlayDecision decision = canPlayAndPayFor(ai, sa);
        AssertJUnit.assertTrue("cast with nothing to enable: " + decision, decision != AiPlayDecision.WillPlay);
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, sa));
    }

    @Test
    public void refusesTwoTappedBasics() {
        // a guard: two tapped Islands make 1 + 1, under MIN_MANA
        Player ai = setup(2, List.of("Island", "Island"), "Air Elemental");
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, spell(ai, CARD)));
    }

    @Test
    public void refusesTwoTappedBasicsThatWouldEnableACard() {
        // a guard on MIN_MANA alone: two untapped Islands pay {1}{U} (nothing left), the two tapped Islands make 1 + 1,
        // and Grizzly Bears (mana value 2) fits the window (0 < 2 <= 2), so only the floor of 3 refuses
        Player ai = setup(2, List.of("Island", "Island"), "Grizzly Bears");
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, spell(ai, CARD)));
    }

    @Test
    public void refusesInTheOpponentsTurn() {
        // a guard: the same board in the opponent's Main 1
        Player ai = setup(2, List.of("Mana Vault", "Sol Ring"), "Air Elemental");
        Game game = ai.getGame();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, game.getPlayers().get(0));
        game.getAction().checkStateEffects(true);
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, spell(ai, CARD)));
    }

    @Test
    public void refusesRestrictedMana() {
        // a guard: Pillar of the Paruns' mana is restricted (multicoloured spells only), so only Mana Vault counts;
        // counted, the Pillar's one mana would make Air Elemental castable (one Island left + 3 + 1)
        Player ai = setup(3, List.of("Mana Vault", "Pillar of the Paruns"), "Air Elemental");
        AssertJUnit.assertFalse(SpecialCardAi.RemoveDeckFilter.readmit(ai, spell(ai, CARD)));
    }

    @Test
    public void resolutionUntapsOurOwn() {
        // a guard, green before and after: TapOrUntapEffect's default for our own permanent is untap (false)
        Player ai = setup(2, List.of("Mana Vault", "Sol Ring"), "Air Elemental");
        AssertJUnit.assertFalse(((PlayerControllerAi) ai.getController()).chooseBinary(spell(ai, CARD), "",
                PlayerController.BinaryChoiceType.TapOrUntap, false));
    }

    @Test
    public void otherSubsKeepTheBasePath() {
        // a guard: with no consider() run, the sub carries no mark; and Twiddle's cast does not enter the name gate
        Player ai = setup(2, List.of("Mana Vault", "Sol Ring"), "Twiddle");
        AssertJUnit.assertFalse(SpecialCardAi.HiddenStrings.takeJudged(spell(ai, CARD).getSubAbility()));
        AssertJUnit.assertFalse(SpecialCardAi.HiddenStrings.isOwnHandCast(ai, spell(ai, "Twiddle")));
    }

    // ai: player 1 on the Default profile with Flat MC on, in its own Main 2: `islands` untapped Islands, `tapped`
    // put onto the battlefield in that order and tapped, Hidden Strings and `inHand` in hand, five Islands in the
    // library; the opponent has no permanent
    private Player setup(int islands, List<String> tapped, String inHand) {
        Game game = initAndCreateGame();
        game.AI_FLAT_MONTE_CARLO = true;
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        brains(ai).setUseSimulation(null);
        AssertJUnit.assertTrue("Flat MC is off for the seat", brains(ai).flatMonteCarloActive());
        addCards("Island", islands, ai);
        for (String name : tapped) {
            addCard(name, ai).setTapped(true);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        addCardToZone(inHand, ai, ZoneType.Hand);
        for (int i = 0; i < 5; i++) {
            addCardToZone("Island", ai, ZoneType.Library);
        }
        moveToMain2(game, ai);
        return ai;
    }

    private static Card onBattlefield(Player ai, String name) {
        Card c = ai.getCardsIn(ZoneType.Battlefield, name).getFirst();
        AssertJUnit.assertTrue(name + " is not tapped", c.isTapped());
        return c;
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

    // AiController's walk (chooseSpellAbilitiesToPlayFromList, private) over `plays` as the main-phase search calls it
    // with discovery on: the plays the heuristics approve, the discovered ones added to `extras`
    @SuppressWarnings("unchecked")
    private static List<SpellAbility> walk(Player ai, List<SpellAbility> plays, List<SpellAbility> extras)
            throws ReflectiveOperationException {
        Method m = AiController.class.getDeclaredMethod("chooseSpellAbilitiesToPlayFromList", List.class,
                boolean.class, int.class, List.class);
        m.setAccessible(true);
        return (List<SpellAbility>) m.invoke(brains(ai), new ArrayList<>(plays), true, 4, extras);
    }
}
