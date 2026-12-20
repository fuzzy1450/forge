package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotNull;
import static org.testng.Assert.assertSame;
import static org.testng.Assert.assertTrue;

import java.util.List;

import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Test;

import com.google.common.collect.Lists;

import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.ability.effects.CopyPermanentEffect;
import forge.game.card.Card;
import forge.game.card.CardCopyService;
import forge.game.card.CardFactory;
import forge.game.card.CounterEnumType;
import forge.game.phase.PhaseType;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;

/**
 * The abilities of a token, and those a Clone has copied, are copied into a copy of the game from the original card's,
 * together with their targets and the modes chosen for them. In the copy they start with none, as the abilities of a
 * card made anew from its paper card do: a target of the original game is a player or a card of that game.
 */
public class GameCopierTargetsTest extends FlatMcTestBase {
    /** {T}: Exchange target opponent's life total with Tree of Perdition's toughness. */
    private static final String TREE = "Tree of Perdition";

    @BeforeMethod
    public void secondMainPhase() {
        setUpGame();
        at(PhaseType.MAIN2, ai);
    }

    @Test
    public void aTokenCopysAbilityHasNoTargetInACopyOfTheGame() {
        assertNoTargetInACopy(tokenCopyOf(TREE));
    }

    @Test
    public void aClonesAbilityHasNoTargetInACopyOfTheGame() {
        final Card clone = put("Clone", ai, ZoneType.Battlefield);
        clone.addCloneState(CardFactory.getCloneStates(createCard(TREE, opp), clone, clone.getFirstSpellAbility()),
                game.getNextTimestamp());
        assertNoTargetInACopy(clone);
    }

    /** A sub-ability starts with none too: here the damage of a token copy of Extremis Elite, aimed at the opponent. */
    @Test
    public void aSubAbilitysTargetIsLeftOutOfTheCopy() {
        final Card elite = tokenCopyOf("Extremis Elite");
        activatedAbility(elite).getSubAbility().getTargets().add(opp);

        final Game copy = new GameCopier(game).makeCopy();

        final SpellAbility damage = activatedAbility(copy.findById(elite.getId())).getSubAbility();
        assertTrue(damage.getTargets().isEmpty(), "the targets in the copy: " + damage.getTargets());
    }

    /** So does an additional ability: here what the -2 of a token copy of Grist, the Hunger Tide destroys when its
     *  controller sacrifices a creature, aimed at the opponent's creature as ImmediateTriggerAi aims it. */
    @Test
    public void anAdditionalAbilitysTargetIsLeftOutOfTheCopy() {
        final Card grist = tokenCopyOf("Grist, the Hunger Tide");
        grist.setCounters(CounterEnumType.LOYALTY, 3);
        destroyWhenYouDo(grist).getTargets().add(put("Grizzly Bears", opp, ZoneType.Battlefield));

        final Game copy = new GameCopier(game).makeCopy();

        final SpellAbility destroy = destroyWhenYouDo(copy.findById(grist.getId()));
        assertTrue(destroy.getTargets().isEmpty(), "the targets in the copy: " + destroy.getTargets());
    }

    /** The modes of a modal ability are abilities of their own, which the AI aims when it looks at the ability. */
    @Test
    public void aModalAbilitysModesHaveNoTargetInACopyOfTheGame() {
        final SpellAbility charm = bowTheAiLookedAt();

        final Game copy = new GameCopier(game).makeCopy();

        final List<AbilitySub> modes = activatedAbility(copy.findById(charm.getHostCard().getId()))
                .getAdditionalAbilityList("Choices");
        assertEquals(modes.size(), 4, "the modes in the copy");
        for (final AbilitySub mode : modes) {
            assertTrue(mode.getTargets().isEmpty(), "the targets of " + mode + " in the copy: " + mode.getTargets());
        }
        assertFalse(charm.getChosenList().get(0).getTargets().isEmpty(), "the target in the game");
    }

    /** The AI keeps the modes it chose on the ability; they are modes of the original card. */
    @Test
    public void aModalAbilityHasNoChosenModeInACopyOfTheGame() {
        final SpellAbility charm = bowTheAiLookedAt();

        final Game copy = new GameCopier(game).makeCopy();

        final List<AbilitySub> chosen = activatedAbility(copy.findById(charm.getHostCard().getId())).getChosenList();
        assertTrue(chosen == null || chosen.isEmpty(), "the modes chosen in the copy: " + chosen);
        assertEquals(charm.getChosenList().size(), 1, "the modes chosen in the game");
    }

    /**
     * A trigger holds the ability it runs, and the AI aims that ability in place when it thinks about exerting a
     * creature: here the "tap target creature an opponent controls" of a token copy of Vizier of the True. In a copy of
     * the game the copied trigger's ability has no target.
     */
    @Test
    public void aTriggersAbilityHasNoTargetInACopyOfTheGame() {
        final Card vizier = tokenCopyOf("Vizier of the True");
        final Card bears = put("Grizzly Bears", opp, ZoneType.Battlefield);
        game.getAction().checkStateEffects(true);
        final SpellAbility tap = exertTrigger(vizier).ensureAbility();
        tap.setActivatingPlayer(ai);
        assertTrue(brain().doTrigger(tap, false), "the AI would tap a creature");
        assertSame(tap.getTargets().getFirstTargetedCard(), bears, "the AI's target in the game");

        final Game copy = new GameCopier(game).makeCopy();

        final SpellAbility copied = exertTrigger(copy.findById(vizier.getId())).getOverridingAbility();
        assertNotNull(copied, "the ability the copied trigger holds");
        assertTrue(copied.getTargets().isEmpty(), "the targets in the copy: " + copied.getTargets());
        assertSame(tap.getTargets().getFirstTargetedCard(), bears, "the target in the game");
    }

    /** A mode's own sub-ability starts with none too: here the fight in the second mode of what a token copy of Ayula,
     *  Queen Among Bears does when another Bear enters, aimed at the opponent's creature. */
    @Test
    public void aModesSubAbilitysTargetIsLeftOutOfTheCopy() {
        final Card ayula = tokenCopyOf("Ayula, Queen Among Bears");
        final Card giant = put("Hill Giant", opp, ZoneType.Battlefield);
        fightOf(ayula).getTargets().add(giant);

        final Game copy = new GameCopier(game).makeCopy();

        final SpellAbility fight = fightOf(copy.findById(ayula.getId()));
        assertTrue(fight.getTargets().isEmpty(), "the targets in the copy: " + fight.getTargets());
        assertSame(fightOf(ayula).getTargets().getFirstTargetedCard(), giant, "the target in the game");
    }

    /** So do the modes of a modal ability that an additional ability holds. */
    @Test
    public void anAdditionalAbilitysModesHaveNoTargetInACopyOfTheGame() {
        final Card caesar = caesarWithItsDamageChosen();

        final Game copy = new GameCopier(game).makeCopy();

        final SpellAbility damage = damageOf(copy.findById(caesar.getId()));
        assertTrue(damage.getTargets().isEmpty(), "the targets in the copy: " + damage.getTargets());
        assertSame(damageOf(caesar).getTargets().getFirstTargetedPlayer(), opp, "the target in the game");
    }

    /** And no mode is chosen for that modal ability. */
    @Test
    public void anAdditionalModalAbilityHasNoChosenModeInACopyOfTheGame() {
        final Card caesar = caesarWithItsDamageChosen();

        final Game copy = new GameCopier(game).makeCopy();

        final List<AbilitySub> chosen = whenYouDoOf(copy.findById(caesar.getId())).getChosenList();
        assertTrue(chosen == null || chosen.isEmpty(), "the modes chosen in the copy: " + chosen);
        assertEquals(whenYouDoOf(caesar).getChosenList().size(), 1, "the modes chosen in the game");
    }

    /** The AI looks at the ability of a token copy of Bow of Nylea and chooses its one mode worth playing here: the
     *  damage, aimed at the opponent's Storm Crow. */
    private SpellAbility bowTheAiLookedAt() {
        final Card bow = tokenCopyOf("Bow of Nylea");
        put("Forest", 2, ai, ZoneType.Battlefield);
        final Card crow = put("Storm Crow", opp, ZoneType.Battlefield);
        game.getAction().checkStateEffects(true);
        final SpellAbility charm = activatedAbility(bow);
        charm.setActivatingPlayer(ai);
        brain().canPlaySa(charm);
        final List<AbilitySub> chosen = charm.getChosenList();
        assertEquals(chosen == null ? 0 : chosen.size(), 1, "the modes the AI chose in the game: " + chosen);
        assertSame(chosen.get(0).getTargets().getFirstTargetedCard(), crow, "the AI's target in the game");
        return charm;
    }

    /**
     * A token copy of Caesar, Legion's Emperor, whose attack trigger, once its controller has sacrificed a creature,
     * runs a modal ability: the ImmediateTrigger's Execute. The AI chooses its modes in place when it thinks about the
     * trigger (ImmediateTriggerAi asks CharmAi about the Execute); here the damage is chosen, aimed at the opponent.
     */
    private Card caesarWithItsDamageChosen() {
        final Card caesar = tokenCopyOf("Caesar, Legion's Emperor");
        final AbilitySub damage = damageOf(caesar);
        damage.getTargets().add(opp);
        whenYouDoOf(caesar).setChosenList(Lists.newArrayList(damage));
        return caesar;
    }

    /** The AI looks at the card's ability in the game and aims it at its opponent; in a copy of the game the same
     *  ability has no target. */
    private void assertNoTargetInACopy(final Card tree) {
        tree.setSickness(false);
        game.getAction().checkStateEffects(true);
        final SpellAbility exchange = activatedAbility(tree);
        exchange.setActivatingPlayer(ai);
        brain().canPlaySa(exchange);
        assertSame(exchange.getTargets().getFirstTargetedPlayer(), opp, "the AI's target in the game");

        final Game copy = new GameCopier(game).makeCopy();

        final SpellAbility copied = activatedAbility(copy.findById(tree.getId()));
        assertTrue(copied.getTargets().isEmpty(), "the targets in the copy: " + copied.getTargets());
    }

    /** A token copy of the card, made as Cackling Counterpart makes one. */
    private Card tokenCopyOf(final String name) {
        final SpellAbility counterpart = createCard("Cackling Counterpart", ai).getFirstSpellAbility();
        final Card prototype = CopyPermanentEffect.getProtoType(counterpart, createCard(name, ai), ai);
        return game.getAction().moveToPlay(new CardCopyService(prototype).copyCard(true), null, null);
    }

    private static SpellAbility activatedAbility(final Card c) {
        for (final SpellAbility sa : c.getSpellAbilities()) {
            if (sa.isActivatedAbility()) {
                return sa;
            }
        }
        throw new AssertionError(c + " has no activated ability");
    }

    /** The ability Grist's -2 runs when its controller has sacrificed a creature: its ImmediateTrigger's Execute. */
    private static SpellAbility destroyWhenYouDo(final Card grist) {
        for (final SpellAbility sa : grist.getSpellAbilities()) {
            if (sa.getApi() == ApiType.ImmediateTrigger) {
                return sa.getAdditionalAbility("Execute");
            }
        }
        throw new AssertionError(grist + " has no ImmediateTrigger ability");
    }

    private static Trigger exertTrigger(final Card c) {
        return triggerOf(c, TriggerType.Exerted);
    }

    /** The fight in the second mode of Ayula's trigger: "Target Bear you control fights target creature you don't
     *  control" is a mode that targets, and its sub-ability targets the creature. */
    private static SpellAbility fightOf(final Card ayula) {
        return triggerOf(ayula, TriggerType.ChangesZone).getOverridingAbility().getAdditionalAbilityList("Choices")
                .get(1).getSubAbility();
    }

    /** The modal ability Caesar's attack trigger runs when its controller has sacrificed a creature. */
    private static SpellAbility whenYouDoOf(final Card caesar) {
        return triggerOf(caesar, TriggerType.AttackersDeclared).getOverridingAbility().getAdditionalAbility("Execute");
    }

    /** Its third mode: Caesar deals damage to target opponent. */
    private static AbilitySub damageOf(final Card caesar) {
        return whenYouDoOf(caesar).getAdditionalAbilityList("Choices").get(2);
    }

    private static Trigger triggerOf(final Card c, final TriggerType mode) {
        for (final Trigger t : c.getTriggers()) {
            if (t.getMode() == mode) {
                return t;
            }
        }
        throw new AssertionError(c + " has no " + mode + " trigger");
    }
}
