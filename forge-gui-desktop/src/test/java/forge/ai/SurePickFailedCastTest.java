package forge.ai;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.simulation.VaultLoop;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

/**
 * The refused-play loop fix (MTG_DeckMaker's speedup round of 2026-11-29, D1) on the sure paths and in the combo
 * assembly's fallback (review finding MD-1 of the release candidate): a sure path's pick that could not be put on
 * the stack earlier this turn is refused there (AiController.refusedSurePick), its targets are cleared, and the next
 * path is asked, where before the same path picked it again at every priority, up to PhaseHandler's 999 plays. The
 * sure path here is Time Vault's: Manifold Key untaps the tapped vault (FlatMonteCarloVintageScenarioTest's board).
 * The first assertions of each test are the board's preconditions: the pick is made before it fails.
 * <p>
 * Since the merge of upstream 2e249914d01 (2026-12-20) a failed cast also leaves the candidates before the sure paths
 * are asked (AiController's saList.removeIf(this::isFailedCast)), so a path that draws its pick from that list, the
 * vault's among them, no longer meets it; the fork's refusal is still what a path makes whose pick is not drawn from
 * the list (Oath of Druids' Orchard), and the vault test asks it directly for the aim it clears.
 */
public class SurePickFailedCastTest extends AITest {

    private static AiController brains(final Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    private static List<SpellAbility> abilitiesOf(final Card... cards) {
        final List<SpellAbility> list = new ArrayList<>();
        for (final Card c : cards) {
            list.addAll(c.getSpellAbilities());
        }
        return list;
    }

    /** The AI seat on the Default profile with Flat MC on (the sure paths are Flat MC's), at its first main phase. */
    private Player vaultBoard(final Game game) {
        final Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        brains(ai).setFlatMonteCarloOverride(true);
        for (final Player p : game.getPlayers()) {
            for (int i = 0; i < 20; i++) {
                addCardToZone("Island", p, ZoneType.Library);
            }
        }
        addCards("Mountain", 3, ai);
        game.getPlayers().get(0).setLife(10, null);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        return ai;
    }

    /** Whether {@code plays} holds an ability of {@code host} of this kind. */
    private static boolean picks(final List<SpellAbility> plays, final Card host, final ApiType api) {
        if (plays == null) {
            return false;
        }
        for (final SpellAbility p : plays) {
            if (p != null && p.getHostCard() == host && p.getApi() == api) {
                return true;
            }
        }
        return false;
    }

    private static boolean refusedSurePick(final Player ai, final SpellAbility sa)
            throws ReflectiveOperationException {
        final Method m = AiController.class.getDeclaredMethod("refusedSurePick", SpellAbility.class, String.class);
        m.setAccessible(true);
        return (Boolean) m.invoke(brains(ai), sa, "vault");
    }

    @Test
    public void aVaultUntapThatFailedThisTurnIsNotPickedAgain() throws ReflectiveOperationException {
        final Game game = initAndCreateGame();
        final Player ai = vaultBoard(game);
        final Card vault = addCard("Time Vault", ai);
        vault.setTapped(true);
        final Card key = addCard("Manifold Key", ai);
        key.setTapped(false);
        key.setSickness(false);
        final SpellAbility sure = VaultLoop.sureCast(ai, abilitiesOf(vault, key));
        AssertJUnit.assertNotNull("precondition: the vault path untaps the vault\n" + gameStateToString(game), sure);
        AssertJUnit.assertEquals(ApiType.Untap, sure.getApi());
        sure.resetTargets();
        final List<SpellAbility> before = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertTrue("precondition: the AI's choice is the vault path's untap, " + before + "\n"
                + gameStateToString(game), picks(before, key, ApiType.Untap));
        final SpellAbility untap = before.get(0);
        AssertJUnit.assertTrue("precondition: the untap is aimed at the vault", untap.getTargets().contains(vault));

        brains(ai).noteFailedCast(AiController.castKey(untap)); // what PlayerControllerAi.playWithRollback notes
        AssertJUnit.assertTrue(brains(ai).hasFailedToCast(untap));
        final List<SpellAbility> after = brains(ai).chooseSpellAbilityToPlay();
        AssertJUnit.assertFalse("an untap the stack refused this turn is the AI's choice again: " + after,
                picks(after, key, ApiType.Untap));
        // In the game flow upstream's filter took the failed untap out of the candidates before the vault path was
        // asked, so the path's refusal was not reached for it and the untap keeps the aim of its failed cast for the
        // rest of the turn: no list holds it while it is remembered as failed, and VaultLoop.sureCast resets the
        // targets before it aims again.
        AssertJUnit.assertTrue("the untap is remembered as failed", brains(ai).isFailedCast(untap));
        // The refusal itself, called directly here: it refuses a failed pick and clears its aim.
        AssertJUnit.assertTrue("the refusal refuses the failed untap", refusedSurePick(ai, untap));
        AssertJUnit.assertTrue("the refusal left the untap aimed: " + untap.getTargets(), untap.getTargets().isEmpty());
    }

    private static boolean assemblyApproved(final Player ai, final SpellAbility sa)
            throws ReflectiveOperationException {
        final Method m = AiController.class.getDeclaredMethod("assemblyApproved", SpellAbility.class);
        m.setAccessible(true);
        return (Boolean) m.invoke(brains(ai), sa);
    }

    @Test
    public void theAssemblyRefusesASpellThatFailedThisTurn() throws ReflectiveOperationException {
        final Game game = initAndCreateGame();
        final Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (final Player p : game.getPlayers()) {
            for (int i = 0; i < 20; i++) {
                addCardToZone("Island", p, ZoneType.Library);
            }
        }
        addCards("Island", 3, ai);
        final Card divination = addCardToZone("Divination", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN2, ai);
        game.getAction().checkStateEffects(true);
        final SpellAbility sa = divination.getFirstSpellAbility();
        sa.setActivatingPlayer(ai);
        AssertJUnit.assertFalse("precondition: a spell without targets", sa.usesTargeting());
        AssertJUnit.assertTrue("precondition: the assembly approves Divination on this board\n" + gameStateToString(game),
                assemblyApproved(ai, sa));

        brains(ai).noteFailedCast(AiController.castKey(sa)); // what PlayerControllerAi.playWithRollback notes
        AssertJUnit.assertTrue(brains(ai).hasFailedToCast(sa));
        AssertJUnit.assertFalse("a spell the stack refused this turn is approved by the assembly's fallback again",
                assemblyApproved(ai, sa));
    }
}
