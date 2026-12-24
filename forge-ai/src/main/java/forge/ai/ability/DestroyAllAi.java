package forge.ai.ability;

import forge.ai.*;
import forge.card.MagicColor;
import forge.game.card.*;
import forge.game.combat.Combat;
import forge.game.cost.Cost;
import forge.game.cost.CostDamage;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.collect.FCollectionView;

import java.util.function.Predicate;

public class DestroyAllAi extends SpellAbilityAi {

    private static final Predicate<Card> predicate = c -> !(c.hasKeyword(Keyword.INDESTRUCTIBLE) || c.getCounters(CounterEnumType.SHIELD) > 0 || isNoLoss(c));

    /**
     * Whether a permanent marked as sacrifice fodder (SacMe) counts for nothing in a board wipe. A Treasure, Food or Clue
     * token still counts: its mark only says that it is given up before other permanents.
     */
    public static boolean isNoLoss(final Card c) {
        return c.hasSVar("SacMe") && (c.isCreature() || !c.isToken());
    }

    /* (non-Javadoc)
     * @see forge.card.abilityfactory.SpellAiLogic#doTriggerAINoCost(forge.game.player.Player, java.util.Map, forge.card.spellability.SpellAbility, boolean)
     */
    @Override
    protected AiAbilityDecision doTriggerNoCost(Player ai, SpellAbility sa, boolean mandatory) {
        if (mandatory) {
            return super.doTriggerNoCost(ai, sa, mandatory);
        }

        return doMassRemovalLogic(ai, sa);
    }

    @Override
    public AiAbilityDecision chkDrawback(Player aiPlayer, SpellAbility sa) {
        if (SpecialCardAi.MaelstromPulse.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))
                && SpecialCardAi.MaelstromPulse.isWorthyTarget(aiPlayer, sa.getRootAbility().getTargetCard())) {
            // Dead-card batch 2, row 42. The group was judged whole by SpecialCardAi.MaelstromPulse,
            // our own same-name permanents included. doMassRemovalLogic below reads only the first
            // opponent, and it defers a creature group worth under 200 to a Main 2 block simulation
            // that this shell never reaches. A target the evaluator would not pick (the stock pick of
            // a Play-effect cast: cascade, Jeleva, Nathan Drake) takes the stock path unchanged.
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        final SpellAbility root = sa.getRootAbility();
        if (SpecialCardAi.HarshMercy.isHarshMercy(root)) {
            // Dead-card batch 3, row 53. ValidCards$ Creature.!IsRemembered is read before the
            // RepeatEach has remembered anyone's survivors, so doMassRemovalLogic below would judge a
            // wrath of every creature (and run its Main-2 block simulation, which draws MyRandom).
            // A copy over a Harsh Mercy already on the stack declines first, whoever cast it (A's
            // CopySpellAbilityAi refused the hinted card). Play-effect casts (Nathan Drake,
            // Silent-Blade Oni, Etali) keep the stock judge, as in A; every other consult is judged
            // by SpecialCardAi.HarshMercy, which predicts each player's type pick as the resolution
            // makes it and prices the real one-sided kill.
            if (SpecialCardAi.HarshMercy.otherOnStack(aiPlayer, root)) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
            if (!root.isCastFromPlayEffect()) {
                return SpecialCardAi.HarshMercy.consider(aiPlayer, root);
            }
        }
        if (SpecialCardAi.WrathOfTheSkies.isWrath(sa) && SpecialCardAi.WrathOfTheSkies.approvedCast(sa)) {
            // Dead-card batch 3, row 29: the root's consider judged the whole spell at the
            // threshold it will pay; doMassRemovalLogic below would read the chosen number as 0
            // (a token-only sweep) before resolution. Effect casts and copies (no consider) take
            // the stock path.
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        return doMassRemovalLogic(aiPlayer, sa);
    }

    @Override
    protected AiAbilityDecision checkApiLogic(final Player ai, SpellAbility sa) {
        // AI needs to be expanded, since this function can be pretty complex
        // based on what the expected targets could be
        final String aiLogic = sa.getParamOrDefault("AILogic", "");

        // Eye of Doom (dead-card batch 4, row 55, part 55P2) keeps AI:RemoveDeck:All; G3 readmits its {2}, {T},
        // sacrifice for the Eye's controller (owner, thief or free caster), and it is judged here, ahead of Fell the
        // Mighty, Gaze of Granite and Deadly Tempest: by the values its doom counters would destroy, RNG-free, before
        // doMassRemovalLogic (which reads only the first opponent, and whose creature branch runs a Main-2 block
        // simulation that draws) and before canPlaySa's canPayCost. Every other DestroyAll keeps its path.
        if (SpecialCardAi.EyeOfDoom.isActivation(ai, sa)) {
            return SpecialCardAi.EyeOfDoom.considerActivation(ai, sa);
        }
        // Engineered Explosives (dead-card batch 5, row 29) keeps AI:RemoveDeck:All; G3 readmits its {2}, sacrifice for
        // its controller, judged here by the values its real charge counters would destroy, RNG-free, before
        // doMassRemovalLogic and canPlaySa's canPayCost. Every other DestroyAll keeps its path.
        if (SpecialCardAi.EngineeredExplosives.isActivation(ai, sa)) {
            return SpecialCardAi.EngineeredExplosives.considerActivation(ai, sa);
        }
        // Vicious Rivalry (dead-card batch 6, row 21): its X is life, not mana. doMassRemovalLogic below sizes it to the
        // whole life total (setMaxXValue -> CostPayLife.getMaxAmountX), judges a sweep of every artifact and creature,
        // and willPayCosts' checkLifeCost then refuses every approval. SpecialCardAi.ViciousRivalry chooses X instead,
        // RNG-free. A non-mandatory Play-effect cast (doTriggerNoCost) never comes here and keeps the stock judge; a
        // mandatory one is declined here on its non-empty stack, X left null. Inert for every other DestroyAll: a name test.
        if (SpecialCardAi.ViciousRivalry.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            return SpecialCardAi.ViciousRivalry.consider(ai, sa);
        }

        if ("FellTheMighty".equals(aiLogic)) {
            return SpecialCardAi.FellTheMighty.consider(ai, sa);
        }
        if ("Gaze of Granite".equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // X is a free mana-value ceiling; the generic path below only ever
            // evaluates (and pays) the MAX affordable X, sweeping our own board
            // with theirs. Every other DestroyAll card takes exactly the path it
            // took before this branch.
            return SpecialCardAi.GazeOfGranite.consider(ai, sa);
        }
        if (SpecialCardAi.DeadlyTempest.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))
                || SpecialCardAi.DeadlyTempest.NAME.equals(sa.getHostCard().getName())) { // face-down exile: source name is ""
            // Each player also loses life for each of its creatures destroyed: the generic path
            // below never prices that loss (it can cast into its own death), and its main-2
            // survival branch runs the block simulation, which draws MyRandom on every held main 2
            // even while the spell is unaffordable. Only the normal cast path and canPlaySa probes
            // come here; doTriggerNoCost (Play-effect casts: Sunbird's Invocation, thefts) keeps
            // the stock judge, and every other DestroyAll card takes exactly the path it took
            // before this branch.
            return SpecialCardAi.DeadlyTempest.consider(ai, sa);
        }

        return doMassRemovalLogic(ai, sa);
    }

    public static AiAbilityDecision doMassRemovalLogic(Player ai, SpellAbility sa) {
        final Card source = sa.getHostCard();
        final String logic = sa.getParamOrDefault("AILogic", "");

        // if we hit the whole board, the other opponents who are not the reason to cast this probably still suffer a bit too
        final int CREATURE_EVAL_THRESHOLD = 200 / (!sa.usesTargeting() ? ai.getOpponents().size() : 1);

        if (logic.equals("Always")) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }

        String valid = sa.getParamOrDefault("ValidCards", "");

        if (valid.contains("X") && sa.getSVar("X").equals("Count$xPaid")) {
            ComputerUtilCost.setMaxXValue(sa, ai, sa.isTrigger());
        }

        // TODO should probably sort results when targeted to use on biggest threat instead of first match
        for (Player opponent: ai.getOpponents()) {
            CardCollection opplist = CardLists.getValidCards(opponent.getCardsIn(ZoneType.Battlefield), valid, source.getController(), source, sa);
            CardCollection ailist = CardLists.getValidCards(ai.getCardsIn(ZoneType.Battlefield), valid, source.getController(), source, sa);

            opplist = CardLists.filter(opplist, predicate);
            ailist = CardLists.filter(ailist, predicate);
            if (opplist.isEmpty()) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
            // a wipe is for what threatens us: a lone Spellskite, or a creature that cannot attack (Moat), is not worth the card
            if (CardLists.getNotType(opplist, "Creature").isEmpty() && !"Always".equals(logic)) {
                final CardCollection threats = ComputerUtilCard.withoutHarmlessCreatures(ai, opplist);
                if (threats.isEmpty()) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                opplist = threats;
            }

            if (sa.usesTargeting()) {
                sa.resetTargets();
                if (sa.canTarget(opponent)) {
                    sa.getTargets().add(opponent);
                    ailist.clear();
                } else {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            }

            // Special handling for Raiding Party
            if (logic.equals("RaidingParty")) {
                int numAiCanSave = Math.min(CardLists.count(ai.getCreaturesInPlay(), CardPredicates.isColor(MagicColor.WHITE).and(CardPredicates.UNTAPPED)) * 2, ailist.size());
                int numOppsCanSave = Math.min(CardLists.count(ai.getOpponents().getCreaturesInPlay(), CardPredicates.isColor(MagicColor.WHITE).and(CardPredicates.UNTAPPED)) * 2, opplist.size());

                if (numOppsCanSave < opplist.size() && (ailist.size() - numAiCanSave < opplist.size() - numOppsCanSave)) {
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                } else if (numAiCanSave < ailist.size() && (opplist.size() - numOppsCanSave < ailist.size() - numAiCanSave)) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            }

            // If effect is destroying creatures and AI is about to lose, activate effect anyway no matter what!
            if ((!CardLists.getType(opplist, "Creature").isEmpty()) && (ai.getGame().getPhaseHandler().is(PhaseType.COMBAT_DECLARE_BLOCKERS))
                    && (ai.getGame().getCombat() != null && ComputerUtilCombat.lifeInSeriousDanger(ai, ai.getGame().getCombat()))) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }

            // If effect is destroying creatures and AI is about to get low on life, activate effect anyway if difference in lost permanents not very much
            if ((!CardLists.getType(opplist, "Creature").isEmpty()) && (ai.getGame().getPhaseHandler().is(PhaseType.COMBAT_DECLARE_BLOCKERS))
                    && (ai.getGame().getCombat() != null && ComputerUtilCombat.lifeInDanger(ai, ai.getGame().getCombat()))
                    && ((ComputerUtilCard.evaluatePermanentList(ailist) - 6) >= ComputerUtilCard.evaluatePermanentList(opplist))) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }

            // if only creatures are affected evaluate both lists and pass only if human creatures are more valuable
            if (CardLists.getNotType(opplist, "Creature").isEmpty() && CardLists.getNotType(ailist, "Creature").isEmpty()) {
                if (ComputerUtilCard.evaluateCreatureList(ailist) + CREATURE_EVAL_THRESHOLD < ComputerUtilCard.evaluateCreatureList(opplist)) {
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);

                }

                if (ai.getGame().getPhaseHandler().getPhase().isBefore(PhaseType.MAIN2)) {
                    return new AiAbilityDecision(0, AiPlayDecision.WaitForMain2);
                }

                // test whether the human can kill the ai next turn
                Combat combat = new Combat(opponent);
                boolean containsAttacker = false;
                for (Card att : opponent.getCreaturesInPlay()) {
                    if (ComputerUtilCombat.canAttackNextTurn(att, ai)) {
                        combat.addAttacker(att, ai);
                        containsAttacker = containsAttacker || opplist.contains(att);
                    }
                }
                if (!containsAttacker) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                AiBlockController block = new AiBlockController(ai, false);
                block.assignBlockersForCombat(combat);

                if (ComputerUtilCombat.lifeInSeriousDanger(ai, combat)) {
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                }
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            } // only lands involved
            else if (CardLists.getNotType(opplist, "Land").isEmpty() && CardLists.getNotType(ailist, "Land").isEmpty()) {
                if (ai.isCardInPlay("Crucible of Worlds") && !opponent.isCardInPlay("Crucible of Worlds")) {
                    // TODO Should care about any land recursion, not just Crucible of Worlds
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);

                }
                // evaluate the situation with creatures on the battlefield separately, as that's where the AI typically makes mistakes
                CardCollection aiCreatures = ai.getCreaturesInPlay();
                CardCollection oppCreatures = opponent.getCreaturesInPlay();
                if (!oppCreatures.isEmpty()) {
                    if (ComputerUtilCard.evaluateCreatureList(aiCreatures) < ComputerUtilCard.evaluateCreatureList(oppCreatures) + CREATURE_EVAL_THRESHOLD) {
                        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                    }
                }
                // check if the AI would lose more lands than the opponent would
                if (ComputerUtilCard.evaluatePermanentList(ailist) > ComputerUtilCard.evaluatePermanentList(opplist) + 1) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            } // otherwise evaluate both lists by CMC and pass only if human permanents are more valuable
            else if ((ComputerUtilCard.evaluatePermanentList(ailist) + 3) >= ComputerUtilCard.evaluatePermanentList(opplist)) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);

        }
        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
    }
    

    @Override
    public boolean willPayUnlessCost(Player payer, SpellAbility sa, Cost cost, boolean alreadyPaid, FCollectionView<Player> payers) {
        if (SpecialCardAi.WrathOfTheSkies.isWrath(sa)) {
            // Dead-card batch 3, row 29: UnlessSwitched -- paying is what destroys. The stock body
            // below refuses when none of ours dies (the one-sided sweep) and pays when some do.
            return SpecialCardAi.WrathOfTheSkies.paySweep(payer, sa);
        }
        final Card source = sa.getHostCard();
        if (payers.size() > 1) {
            if (alreadyPaid) {
                return false;
            }
        }
        String valid = sa.getParamOrDefault("ValidCards", "");

        CardCollection ailist = CardLists.getValidCards(payer.getCardsIn(ZoneType.Battlefield), valid, source.getController(), source, sa);
        ailist = CardLists.filter(ailist, predicate);

        if (ailist.isEmpty()) {
            return false;
        }

        if (cost.hasSpecificCostType(CostDamage.class)) {
            if (!payer.canLoseLife()) {
                return false;
            }
            final CostDamage pay = cost.getCostPartByType(CostDamage.class);
            int realDamage = ComputerUtilCombat.predictDamageTo(payer, pay.getAbilityAmount(sa), source, false);
            if (realDamage > payer.getLife()) {
                return false;
            }
            if (realDamage > ailist.size() * 3) { // three life points per one creature
                return false;
            }
        }

        return super.willPayUnlessCost(payer, sa, cost, alreadyPaid, payers);
    }
}