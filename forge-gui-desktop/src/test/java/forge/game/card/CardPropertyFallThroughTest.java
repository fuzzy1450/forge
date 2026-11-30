package forge.game.card;

import static org.testng.AssertJUnit.assertEquals;
import static org.testng.AssertJUnit.assertFalse;
import static org.testng.AssertJUnit.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.testng.annotations.Test;

import forge.ai.AITest;
import forge.game.CardTraitBase;
import forge.game.Game;
import forge.game.ability.AbilityKey;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;

/**
 * L2 of the exact speed-up round (speedup plan 2026-11-29, Task 2.4): CardProperty keeps the property strings known to
 * fall through its else-if chain to the final CardState call, and sends such a string straight there. The memo path
 * (cardHasProperty) and the old path (cardHasPropertyUnmemoized, the whole chain) must give the same answer, or throw
 * the same exception, for every guard's own literal, for type and color words that fall through, and for random
 * strings, on every card of a board, with and without a spell ability, and again after the board changes: a tapped
 * card, a counter, a phased-out card asked with and without the phasedOut prefix, a new card. A guard's own literal
 * is matched by its guard (each is an equals or a startsWith of that literal) and so is never learned; nor is
 * "CanBeSacrificedBy", the one guard that also reads the spell ability.
 */
public class CardPropertyFallThroughTest extends AITest {

    /** Every literal the chain's guards test, in chain order (CardProperty at 3f692ed1a8d, scan of its 265 guards). */
    private static final String[] GUARD_LITERALS = {
            "noName",
            "named",
            "NamedCard",
            "NamedByRememberedPlayer",
            "BorderColor",
            "Permanent",
            "Historic",
            "CardUID_",
            "ChosenCard",
            "nonChosenCard",
            "ChosenMode",
            "ChosenSector",
            "DifferentSector",
            "DoubleFaced",
            "FrontSide",
            "BackSide",
            "CanTransform",
            "Transformed",
            "Flip",
            "Split",
            "AdventureCard",
            "IsRingbearer",
            "IsTriggerRemembered",
            "YouCtrl",
            "YourTeamCtrl",
            "YouDontCtrl",
            "OppCtrl",
            "ChosenCtrl",
            "DefenderCtrl",
            "OppProtect",
            "ProtectedBy",
            "Defending",
            "DefendingPlayer",
            "EnchantedPlayer",
            "EnchantedController",
            "RememberedPlayer",
            "targetedBy",
            "TargetedPlayerCtrl",
            "ActivePlayerCtrl",
            "YouOwn",
            "YouDontOwn",
            "OppOwn",
            "TargetedPlayerOwn",
            "OwnedBy",
            "ControlledBy",
            "OwnerDoesntControl",
            "ControllerControls",
            "StrictlyOther",
            "Other",
            "StrictlySelf",
            "Self",
            "ExiledByYou",
            "ExiledWithSourceLKI",
            "ExiledWithSource",
            "ExiledWithEffectSource",
            "EncodedWithSource",
            "EffectSource",
            "CanBeSacrificedBy",
            "Attached",
            "AttachedTo",
            "NameNotEnchantingEnchantedPlayer",
            "EnchantedBy",
            "Enchanted",
            "CanEnchant",
            "CanBeEnchantedBy",
            "EquippedBy",
            "AttachedBy",
            "FortifiedBy",
            "CanBeAttachedBy",
            "CanBeTargetedBy",
            "HauntedBy",
            "notTributed",
            "madness",
            "Paired",
            "Above",
            "DirectlyAbove",
            "TopGraveyardCreature",
            "TopGraveyard",
            "BottomGraveyard",
            "TopLibrary",
            "BottomLibrary",
            "Cloned",
            "SharesCMCWith",
            "SharesColorWith",
            "MostProminentColor",
            "MostProminentCreatureTypeInLibrary",
            "sharesCreatureTypeWith",
            "sharesCardTypeWith",
            "sharesAllCardTypesWithOther",
            "sharesLandTypeWith",
            "sharesPermanentTypeWith",
            "canProduceSameManaTypeWith",
            "canProduceManaColor",
            "canProduceMana",
            "sameName",
            "sharesNameWith",
            "doesNotShareNameWith",
            "sharesControllerWith",
            "sharesOwnerWith",
            "SecondSpellCastThisTurn",
            "ThisTurnCast",
            "EnteredUnder",
            "EnteredSinceYourLastTurn",
            "ThisTurnEnteredFrom",
            "ThisTurnEntered",
            "DiscardedThisTurn",
            "surveilledThisTurn",
            "milledThisTurn",
            "hasABasicLandType",
            "hasANonBasicLandType",
            "hasKeyword",
            "with",
            "activated",
            "tapped",
            "untapped",
            "faceDown",
            "faceUp",
            "turnedFaceUpThisTurn",
            "phasedOut",
            "phasedIn",
            "manifested",
            "cloaked",
            "DrawnThisTurn",
            "FoughtThisTurn",
            "firstTurnControlled",
            "startedTheTurnUntapped",
            "cameUnderControlSinceLastUpkeep",
            "attackedOrBlockedSinceYourLastUpkeep",
            "blockedOrBeenBlockedSinceYourLastUpkeep",
            "DamagedBy",
            "isDamaged",
            "Damaged",
            "dealtCombatDamageThisCombat",
            "dealtDamageToYouThisTurn",
            "dealtDamageToOppThisTurn",
            "dealtCombatDamageThisTurn",
            "wasDealtDamageThisTurn",
            "wasDealtNonCombatDamageThisTurn",
            "wasDealtExcessDamageThisTurn",
            "wasDealtDamageByThisGame",
            "dealtDamageThisTurn",
            "dealtDamagetoAny",
            "dealtCombatDamagetoAny",
            "attackedThisTurn",
            "attackedBattleThisTurn",
            "attackedYouThisTurn",
            "attackedLastTurn",
            "blockedThisTurn",
            "notExertedThisTurn",
            "gotBlockedThisTurn",
            "greatestPower",
            "yardGreatestPower",
            "leastPower",
            "leastToughness",
            "greatestCMC_",
            "greatestRememberedCMC",
            "lowestRememberedCMC",
            "lowestCMC",
            "enchanted",
            "enchanting",
            "equipped",
            "equipping",
            "modified",
            "stickered",
            "stickeredWith ",
            "token",
            "copiedSpell",
            "hasXCost",
            "suspended",
            "delved",
            "convoked",
            "exploited",
            "equalPT",
            "powerGTtoughness",
            "powerGTbasePower",
            "powerNOTbasePower",
            "powerLTtoughness",
            "cmcEven",
            "cmcOdd",
            "powerEven",
            "powerOdd",
            "cmcChosenEvenOdd",
            "cmcNotChosenEvenOdd",
            "power",
            "toughness",
            "cmc",
            "totalPT",
            "numColors",
            "basePower",
            "baseToughness",
            "numTypes",
            "numCreatureTypes",
            "baseLoyalty",
            "ManaCost",
            "HasCounters",
            "counters",
            "attacking",
            "enlistedThisCombat",
            "attackedThisCombat",
            "blockedThisCombat",
            "attackedBySourceThisCombat",
            "blocking",
            "sharesBlockingAssignmentWith",
            "blocked",
            "blockedBySourceThisTurn",
            "blockedBySourceLKI",
            "blockedBySource",
            "blockedByThisTurn",
            "blockedValidThisTurn ",
            "blockedByValidThisTurn ",
            "isBlockedByRemembered",
            "blockedRemembered",
            "blockedByRemembered",
            "unblocked",
            "attackersBandedWith",
            "hadToAttackThisCombat",
            "couldAttackButNotAttacking",
            "linkedCastSA",
            "kicked",
            "bargained",
            "surged",
            "blitzed",
            "dashed",
            "escaped",
            "evoked",
            "PromisedGift",
            "Teamwork",
            "impended",
            "prowled",
            "spectacle",
            "sneaked",
            "foretold",
            "warped",
            "webSlinged",
            "CrewedThisTurn",
            "CrewedBySourceThisTurn",
            "HasDevoured",
            "harnessed",
            "IsMonstrous",
            "IsUnearthed",
            "IsRenowned",
            "IsSolved",
            "IsSaddled",
            "SaddledThisTurn",
            "VisitedThisTurn",
            "IsSuspected",
            "IsPrepared",
            "IsRemembered",
            "IsImprinted",
            "IsGoaded",
            "FullyUnlocked",
            "canReceiveCounters",
            "canBeTurnedFaceUp",
            "canBeBeamedUp",
            "NoAbilities",
            "castKeyword",
            "CastSaSource",
            "CastSa",
            "wasCastFrom",
            "wasCast",
            "set",
            "inZone",
            "inRealZone",
            "IsCommander",
            "NotedFor",
            "NotedColor",
            "NotedNameNobleBanneret",
            "NotedNameAetherSearcher",
            "NotedNameSmugglerCaptain",
            "NotedGuessPhantasm",
            "NotedTypes",
            "Triggered",
            "NotDefined",
            "CanPayManaCost"

    };

    /** Strings no guard matches (checked against the guards' literals): they reach the final branch. */
    private static final String[] FALL_THROUGHS = {
            "Creature", "Elf", "Bear", "Treasure", "Sliver", "Artifact", "Land", "nonLand", "nonCreature", "White",
            "Green", "nonGreen", "Colorless", "MultiColor", "Card", "hasManaAbility", "Party", "Outlaw", "Instant",
            "Legendary", "Token", "Spirit", "Zzz"
    };

    private Game game;
    private Player p;
    private Player opp;
    private final List<Card> cards = new ArrayList<>();
    private Card source;

    private void board() {
        game = initAndCreateGame();
        p = game.getPlayers().get(1);
        opp = game.getPlayers().get(0);
        cards.clear();
        cards.add(addCard("Grizzly Bears", p));
        cards.add(addCard("Llanowar Elves", opp));
        cards.add(addCard("Sol Ring", p));
        cards.add(addCard("Forest", opp));
        source = addCard("Elvish Archdruid", p);
        cards.add(source);
    }

    private static String outcome(final Card c, final String property, final Player sc, final Card src,
            final CardTraitBase sa, final boolean memo) {
        try {
            final boolean v = memo ? CardProperty.cardHasProperty(c, property, sc, src, sa)
                    : CardProperty.cardHasPropertyUnmemoized(c, property, sc, src, sa);
            return Boolean.toString(v);
        } catch (RuntimeException e) {
            return e.getClass().getName();
        }
    }

    /** The old path once, the memo path twice (the first may learn the string, the second then uses it). */
    private void assertSame(final String property) {
        final SpellAbility sa = cards.get(0).getFirstSpellAbility();
        for (final Card c : cards) {
            for (final CardTraitBase trait : new CardTraitBase[] {null, sa}) {
                final String old = outcome(c, property, p, source, trait, false);
                final String first = outcome(c, property, p, source, trait, true);
                final String second = outcome(c, property, p, source, trait, true);
                final String where = property + " on " + c + (trait == null ? "" : " with a spell ability");
                assertEquals(where + " (first memo-path call)", old, first);
                assertEquals(where + " (second memo-path call)", old, second);
            }
        }
    }

    private List<String> strings() {
        final List<String> all = new ArrayList<>();
        for (final String s : GUARD_LITERALS) {
            all.add(s);
        }
        for (final String s : FALL_THROUGHS) {
            all.add(s);
            all.add("phasedOut" + s);
        }
        final Random r = new Random(20261129L);
        final String alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ_+.";
        for (int i = 0; i < 200; i++) {
            final StringBuilder sb = new StringBuilder();
            final int n = 1 + r.nextInt(10);
            for (int k = 0; k < n; k++) {
                sb.append(alphabet.charAt(r.nextInt(alphabet.length())));
            }
            all.add(sb.toString());
        }
        return all;
    }

    private void assertAllSame() {
        for (final String s : strings()) {
            assertSame(s);
        }
    }

    @Test
    public void theMemoPathAnswersAsTheChainDoes() {
        board();
        assertAllSame();
        for (final String s : FALL_THROUGHS) {
            assertTrue(s + " reached the final branch and is known", CardProperty.isKnownFallThrough(s));
        }
    }

    @Test
    public void aGuardsOwnLiteralIsNeverLearned() {
        board();
        assertAllSame();
        for (final String s : GUARD_LITERALS) {
            assertFalse(s + " is matched by its own guard", CardProperty.isKnownFallThrough(s));
        }
        assertFalse("CanBeSacrificedBy falls through without a spell ability but is never learned",
                CardProperty.isKnownFallThrough("CanBeSacrificedBy"));
    }

    @Test
    public void theAnswersFollowTheBoardAfterItChanges() {
        board();
        assertAllSame();
        final Card bears = cards.get(0);
        final Card ring = cards.get(2);
        final String tappedBefore = outcome(bears, "Creature", p, source, null, true);
        bears.tap(true, null, null);
        // as the engine adds a counter in a game (GameEntityCounterTable.replaceCounterEffect): events fired, with a
        // params map, which addCounterInternal reads when it fires them (here with no cause)
        final Map<AbilityKey, Object> params = AbilityKey.newMap();
        bears.addCounterInternal(CounterEnumType.P1P1, 1, p, true, null, params);
        assertEquals("the bears have a +1/+1 counter", 1, bears.getCounters(CounterEnumType.P1P1));
        ring.phase(false);
        assertTrue("the Sol Ring is phased out", ring.isPhasedOut());
        cards.add(addCard("Runeclaw Bear", opp));
        game.getAction().checkStateEffects(true);
        assertAllSame();
        assertEquals("a phased-out card is no Artifact", "false", outcome(ring, "Artifact", p, source, null, true));
        assertEquals("but is a phasedOutArtifact", "true", outcome(ring, "phasedOutArtifact", p, source, null, true));
        assertEquals("the bears are still a Creature", tappedBefore, outcome(bears, "Creature", p, source, null, true));
        ring.phase(false);
        assertFalse("the Sol Ring is phased in", ring.isPhasedOut());
        assertAllSame();
        assertEquals("a phased-in card is an Artifact again", "true", outcome(ring, "Artifact", p, source, null, true));
    }
}
