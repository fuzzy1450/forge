package forge.game.staticability;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import org.testng.AssertJUnit;
import org.testng.annotations.Test;

import forge.ai.AITest;
import forge.game.Game;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardCollectionView;
import forge.game.keyword.Keyword;
import forge.game.player.Player;

/**
 * Exact round item L1: AffectedSetMemo answers what StaticAbilityContinuous.getAffectedCards answers (the same Card
 * objects in the same order) for the statics it admits, before and after another static of the layer is applied and
 * undone, for each preList object on its own, and after the host's controller changes; it hands out copies; and it
 * admits no restriction on keywords, abilities, P/T or anything else the three layers write.
 */
public class AffectedSetMemoTest extends AITest {

    @Test
    public void admitsTypesAndFixedPropertiesOnly() {
        for (String s : new String[] {"Creature.Sliver", "Sliver", "Sliver.YouCtrl", "Card.Treasure+YouCtrl",
                "Creature.token+YouCtrl", "Spirit.Other+YouCtrl", "Creature.Goblin+Other", "Creature",
                "Creature.YouCtrl,Planeswalker.YouCtrl", "Creature.!token", "!Creature", "Permanent.YouOwn",
                "Card.Self", "Creature.Time Lord"}) {
            AssertJUnit.assertTrue(s, AffectedSetMemo.admits(s));
        }
        for (String s : new String[] {"Creature.withFlying", "Creature.hasAbility Activated", "Creature.powerLE2",
                "Creature.OppCtrl", "Sliver.YouCtrl+wasCast", "Creature.Greensleeves", "Card.IsRemembered",
                "Spell", "Any", "Creature.", "Creature.+", "", "Creature.nonToken", "Creature.Red",
                "Card.EncodedWithSource", "Creature.counters_GE1_P1P1", "Creature.attacking", "Creature.YouCtrl,Spell",
                "Emblem", "Effect.YouCtrl", "Creature.cmcLE3", "Creature.ChosenType", "Creature.Legendary+withFlying"}) {
            AssertJUnit.assertFalse(s, AffectedSetMemo.admits(s));
        }
    }

    @Test
    public void memoMatchesOldCodeAcrossAppliedStatics() {
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        Player o = game.getPlayers().get(0);
        Card winged = addCard("Winged Sliver", p);
        addCard("Crystalline Sliver", p);
        addCard("Muscle Sliver", o);
        Card king = addCard("Goblin King", p);
        Card raging = addCard("Raging Goblin", p);
        game.getAction().checkStaticAbilities();
        // added after the pass, so that its static is applied below only by hand
        Card humility = addCard("Humility", o);

        StaticAbility wingedSt = continuous(winged);
        StaticAbility kingSt = continuous(king);
        StaticAbility humilitySt = continuous(humility);
        AssertJUnit.assertTrue(AffectedSetMemo.admits(wingedSt.getParam("Affected")));
        AssertJUnit.assertTrue(AffectedSetMemo.admits(kingSt.getParam("Affected")));
        AssertJUnit.assertTrue(AffectedSetMemo.admits(humilitySt.getParam("Affected")));

        AffectedSetMemo memo = new AffectedSetMemo();
        CardCollectionView pre = new CardCollection(raging);
        for (StaticAbility st : new StaticAbility[] {wingedSt, kingSt, humilitySt}) {
            assertSameOrder(StaticAbilityContinuous.getAffectedCards(st, CardCollection.EMPTY), memo.affected(st, CardCollection.EMPTY));
            assertSameOrder(StaticAbilityContinuous.getAffectedCards(st, pre), memo.affected(st, pre));
        }
        // the second answer is the memo's; the two preList objects keep their own answers (the preList comes first)
        assertSameOrder(StaticAbilityContinuous.getAffectedCards(humilitySt, pre), memo.affected(humilitySt, pre));
        assertSameOrder(StaticAbilityContinuous.getAffectedCards(humilitySt, CardCollection.EMPTY), memo.affected(humilitySt, CardCollection.EMPTY));
        AssertJUnit.assertSame(raging, memo.affected(humilitySt, pre).iterator().next());

        // copies: a caller changing its answer changes no later one
        CardCollectionView first = memo.affected(wingedSt, CardCollection.EMPTY);
        CardCollectionView second = memo.affected(wingedSt, CardCollection.EMPTY);
        AssertJUnit.assertNotSame(first, second);
        ((CardCollection) first).clear();
        assertSameOrder(StaticAbilityContinuous.getAffectedCards(wingedSt, CardCollection.EMPTY), memo.affected(wingedSt, CardCollection.EMPTY));

        // another static of the layer applied (Humility removes every ability in ABILITIES), as the dependency check
        // does: the remembered sets still equal a fresh filter; then undone
        StaticAbilityContinuous.applyContinuousAbility(humilitySt, StaticAbilityLayer.ABILITIES, CardCollection.EMPTY);
        for (StaticAbility st : new StaticAbility[] {wingedSt, kingSt}) {
            assertSameOrder(StaticAbilityContinuous.getAffectedCards(st, CardCollection.EMPTY), memo.affected(st, CardCollection.EMPTY));
            assertSameOrder(StaticAbilityContinuous.getAffectedCards(st, pre), memo.affected(st, pre));
        }
        game.getStaticEffects().removeStaticEffect(humilitySt, StaticAbilityLayer.ABILITIES, true);
        StaticAbilityContinuous.applyContinuousAbility(humilitySt, StaticAbilityLayer.SETPT, CardCollection.EMPTY);
        assertSameOrder(StaticAbilityContinuous.getAffectedCards(kingSt, CardCollection.EMPTY), memo.affected(kingSt, CardCollection.EMPTY));
        game.getStaticEffects().removeStaticEffect(humilitySt, StaticAbilityLayer.SETPT, true);
        for (StaticAbility st : new StaticAbility[] {wingedSt, kingSt, humilitySt}) {
            assertSameOrder(StaticAbilityContinuous.getAffectedCards(st, CardCollection.EMPTY), memo.affected(st, CardCollection.EMPTY));
        }
    }

    @Test
    public void applyBeforeMatchesTheOldEntryPoint() {
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        Card winged = addCard("Winged Sliver", p);
        Card other = addCard("Crystalline Sliver", p);
        game.getAction().checkStaticAbilities();
        StaticAbility wingedSt = continuous(winged);

        game.getStaticEffects().removeStaticEffect(wingedSt, StaticAbilityLayer.ABILITIES, true);
        AssertJUnit.assertFalse(other.hasKeyword(Keyword.FLYING));
        CardCollectionView old = wingedSt.applyContinuousAbilityBefore(StaticAbilityLayer.ABILITIES, CardCollection.EMPTY);
        AssertJUnit.assertTrue(other.hasKeyword(Keyword.FLYING));
        game.getStaticEffects().removeStaticEffect(wingedSt, StaticAbilityLayer.ABILITIES, true);
        AssertJUnit.assertFalse(other.hasKeyword(Keyword.FLYING));

        AffectedSetMemo memo = new AffectedSetMemo();
        for (int i = 0; i < 2; i++) { // a fill, then a use
            CardCollectionView now = memo.applyBefore(wingedSt, StaticAbilityLayer.ABILITIES, CardCollection.EMPTY);
            assertSameOrder(old, now);
            AssertJUnit.assertTrue(other.hasKeyword(Keyword.FLYING));
            game.getStaticEffects().removeStaticEffect(wingedSt, StaticAbilityLayer.ABILITIES, true);
            AssertJUnit.assertFalse(other.hasKeyword(Keyword.FLYING));
        }
        // the gate stays fresh: a layer the static is not in answers null with no application, as the old code does
        AssertJUnit.assertNull(wingedSt.applyContinuousAbilityBefore(StaticAbilityLayer.SETPT, CardCollection.EMPTY));
        AssertJUnit.assertNull(memo.applyBefore(wingedSt, StaticAbilityLayer.SETPT, CardCollection.EMPTY));
    }

    @Test
    public void hostControllerChangeIsSeen() {
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        Player o = game.getPlayers().get(0);
        Card reinforcements = addCard("Drogskol Reinforcements", p);
        Card mine = addCard("Drogskol Captain", p);
        Card theirs = addCard("Drogskol Captain", o);
        game.getAction().checkStaticAbilities();
        StaticAbility st = continuous(reinforcements);
        AssertJUnit.assertTrue(AffectedSetMemo.admits(st.getParam("Affected")));

        AffectedSetMemo memo = new AffectedSetMemo();
        CardCollectionView before = memo.affected(st, CardCollection.EMPTY);
        AssertJUnit.assertTrue(before.contains(mine));
        AssertJUnit.assertFalse(before.contains(theirs));
        reinforcements.setController(o, game.getNextTimestamp());
        CardCollectionView after = memo.affected(st, CardCollection.EMPTY);
        assertSameOrder(StaticAbilityContinuous.getAffectedCards(st, CardCollection.EMPTY), after);
        AssertJUnit.assertTrue(after.contains(theirs));
        AssertJUnit.assertFalse(after.contains(mine));
    }

    @Test
    public void wholePassGivesTheRulesAnswer() {
        // the memo is on in this JVM (no -Dforge.exact.off): the layer pass must still give every Sliver flying and
        // shroud, the other Goblin mountainwalk, and the King none of its own
        Game game = initAndCreateGame();
        Player p = game.getPlayers().get(1);
        Player o = game.getPlayers().get(0);
        Card winged = addCard("Winged Sliver", p);
        Card crystalline = addCard("Crystalline Sliver", p);
        Card muscle = addCard("Muscle Sliver", o);
        Card king = addCard("Goblin King", p);
        Card raging = addCard("Raging Goblin", p);
        game.getAction().checkStaticAbilities();
        for (Card c : new Card[] {winged, crystalline, muscle}) {
            AssertJUnit.assertTrue(c.getName(), c.hasKeyword(Keyword.FLYING));
            AssertJUnit.assertTrue(c.getName(), c.hasKeyword(Keyword.SHROUD));
        }
        AssertJUnit.assertTrue(raging.hasKeyword(Keyword.LANDWALK));
        AssertJUnit.assertFalse(king.hasKeyword(Keyword.LANDWALK));
        AssertJUnit.assertEquals(2, raging.getNetPower());
        // a second pass over the same board gives the same answer
        game.getAction().checkStaticAbilities();
        AssertJUnit.assertTrue(muscle.hasKeyword(Keyword.FLYING));
        AssertJUnit.assertTrue(raging.hasKeyword(Keyword.LANDWALK));
    }

    private static StaticAbility continuous(Card c) {
        for (StaticAbility st : c.getStaticAbilities()) {
            if (st.checkMode(StaticAbilityMode.Continuous)) {
                return st;
            }
        }
        throw new AssertionError("no continuous static on " + c);
    }

    private static void assertSameOrder(Iterable<Card> expected, Iterable<Card> actual) {
        List<Card> a = new ArrayList<>();
        expected.forEach(a::add);
        List<Card> b = new ArrayList<>();
        actual.forEach(b::add);
        AssertJUnit.assertEquals("size " + a + " vs " + b, a.size(), b.size());
        Iterator<Card> i = b.iterator();
        for (Card c : a) {
            AssertJUnit.assertSame(c, i.next());
        }
    }
}
