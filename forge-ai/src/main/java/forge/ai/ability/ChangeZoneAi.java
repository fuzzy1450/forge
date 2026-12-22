package forge.ai.ability;

import com.google.common.collect.Iterables;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import com.google.common.collect.Multiset;
import com.google.common.collect.Sets;

import forge.ai.*;
import forge.ai.combo.ComboExecute;
import forge.ai.combo.ComboFetch;
import forge.ai.combo.LoopDriver;
import forge.ai.simulation.AlurenPlan;
import forge.ai.simulation.GoblinPlan;
import forge.card.CardType;
import forge.card.MagicColor;
import forge.card.mana.ManaCostShard;
import forge.game.Game;
import forge.game.GameActionUtil;
import forge.game.GameEntity;
import forge.game.GameObject;
import forge.game.ability.AbilityKey;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.*;
import forge.game.combat.Combat;
import forge.game.combat.CombatUtil;
import forge.game.cost.*;
import forge.game.keyword.Keyword;
import forge.game.keyword.KeywordInterface;
import forge.game.mana.ManaCostBeingPaid;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.PlayerActionConfirmMode;
import forge.game.player.PlayerPredicates;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.TargetRestrictions;
import forge.game.staticability.StaticAbility;
import forge.game.staticability.StaticAbilityCantBeCast;
import forge.game.staticability.StaticAbilityDisableTriggers;
import forge.game.staticability.StaticAbilityMode;
import forge.game.staticability.StaticAbilityMustTarget;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.Aggregates;
import forge.util.MyRandom;
import forge.util.collect.FCollectionView;

import org.apache.commons.lang3.StringUtils;

import java.util.*;
import java.util.Map.Entry;
import java.util.stream.Collectors;

public class ChangeZoneAi extends SpellAbilityAi {
    /*
     * This class looks horribly convoluted with hidden/known + CanPlay/Drawback/Trigger
     * and static functions like chooseCardToHiddenOriginChangeZone(). It might be a good
     * idea to re-factor ChangeZoneAi into more specific effects since it is really doing
     * too much: blink/bounce/exile/tutor/Raise Dead/Surgical Extraction/......
     */

    protected boolean willPayCosts(Player payer, SpellAbility sa, Cost cost, Card source) {
        if (SpecialCardAi.ChampionOfStraySouls.isOwnReanimate(payer, sa)) {
            // row 36: the stock checkSacrificeCost asks getCardPreference, whose AIPreference picks are not the plan's
            return SpecialCardAi.ChampionOfStraySouls.planPays(payer, sa);
        }
        if (sa.isHidden()) {
            if (!ComputerUtilCost.checkSacrificeCost(payer, cost, source, sa)
                    && !"Battlefield".equals(sa.getParam("Destination")) && !source.isLand()) {
                return false;
            }

            if (!ComputerUtilCost.checkLifeCost(payer, cost, source, 4, sa)) {
                return false;
            }

            if (!ComputerUtilCost.checkDiscardCost(payer, cost, source, sa)) {
                for (final CostPart part : cost.getCostParts()) {
                    if (part instanceof CostDiscard) {
                        CostDiscard cd = (CostDiscard) part;
                        // this is mainly for typecycling
                        if (!cd.payCostFromSource() || !ComputerUtil.isWorseThanDraw(payer, source)) {
                            return false;
                        }
                    }
                }
            }
            return true;
        }

        if (sa.isCraft() && !ComputerUtilCost.checkExileFromGraveCost(cost, payer, sa)) {
            return false;
        }

        return super.willPayCosts(payer, sa, cost, source);
    }

    @Override
    protected boolean checkAiLogic(final Player ai, final SpellAbility sa, final String aiLogic) {
        if (sa.getHostCard() != null && sa.getHostCard().hasSVar("AIPreferenceOverride")) {
            // currently used by SacAndUpgrade logic, might need simplification
            sa.getHostCard().removeSVar("AIPreferenceOverride");
        }

        if (aiLogic.equals("SurpriseBlock")) {
            if (ai.getGame().getPhaseHandler().getPhase().isBefore(PhaseType.COMBAT_DECLARE_ATTACKERS)) {
                return false;
            }
        } else if (aiLogic.equals("PriorityOptionalCost")) {
            boolean highPriority = false;
            // if we have more than one of these in hand, might not be worth waiting for optional cost payment on the additional copy
            highPriority |= CardLists.count(ai.getCardsIn(ZoneType.Hand), CardPredicates.nameEquals(sa.getHostCard().getName())) > 1;
            // if we are in danger in combat, no need to wait to pay the optional cost
            highPriority |= ai.getGame().getPhaseHandler().is(PhaseType.COMBAT_DECLARE_BLOCKERS)
                    && ai.getGame().getCombat() != null && ComputerUtilCombat.lifeInDanger(ai, ai.getGame().getCombat());

            if (!highPriority) {
                if (Iterables.isEmpty(sa.getOptionalCosts())) {
                    return false;
                }
            }
        } else if (aiLogic.equals("NoSameCreatureType")) {
            final List<ZoneType> origin = Lists.newArrayList();
            if (sa.hasParam("Origin")) {
                origin.addAll(ZoneType.listValueOf(sa.getParam("Origin")));
            } else if (sa.hasParam("TgtZone")) {
                origin.addAll(ZoneType.listValueOf(sa.getParam("TgtZone")));
            }
            CardCollection list = CardLists.getValidCards(ai.getGame().getCardsIn(origin),
                    sa.getTargetRestrictions().getValidTgts(), ai, sa.getHostCard(), sa);

            final List<String> creatureTypes = Lists.newArrayList();
            for (Card c : list) {
                creatureTypes.addAll(c.getType().getCreatureTypes());
            }

            for (String type : creatureTypes) {
                int freq = Collections.frequency(creatureTypes, type);
                if (freq > 1) {
                    return false;
                }
            }

            return true;
        } else if (aiLogic.equals("Pongify")) {
            return SpecialAiLogic.doPongifyLogic(ai, sa);
        }

        return super.checkAiLogic(ai, sa, aiLogic);
    }

    @Override
    protected boolean checkConditions(final Player ai, final SpellAbility sa) {
        if (SpecialCardAi.TitansPresence.handles(sa)) {
            // Its condition (target power <= the revealed card's power) reads Y = Revealed$CardPower
            // from the reveal cost's paid list, empty until payment, so the base check compares the
            // target's power to 0 and refuses every creature with power 1 or more. Judge the target
            // against the card AiCostDecision will reveal (SpecialCardAi.TitansPresence.chooseReveal).
            // Every other ChangeZone card takes the base check, as before.
            return SpecialCardAi.TitansPresence.conditionHolds(ai, sa);
        }
        if (SpecialCardAi.PrismaticEnding.handles(sa)) {
            // Its condition (target mana value <= Y = Count$Converge) reads the colours spent to
            // cast it, none until payment (the castSA is the unpaid hand spell), so the base check
            // compares the target's mana value to 0 and refuses every target of mana value 1 or
            // more. Judge the target against the converge SpecialCardAi.PrismaticEnding.consider
            // guaranteed instead: X + 1 colours. Every other ChangeZone card takes the base check,
            // as before.
            return SpecialCardAi.PrismaticEnding.conditionHolds(sa);
        }
        return super.checkConditions(ai, sa);
    }

    @Override
    protected AiAbilityDecision checkApiLogic(Player aiPlayer, SpellAbility sa) {
        if (SpecialCardAi.LongTermPlans.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // Tutors to third from the top, so it pays off only after two more draws: one window,
            // the end step of the opponent whose turn precedes ours. The stock hidden-origin path
            // below approves it from Main 2 on with no floor (our own Main 2 included, tapping the
            // mana kept up for counterspells). AI:RemoveDeck:All stripped the card before any
            // handler ran, so the stock path drew no random numbers for it; the evaluator is
            // RNG-free. First, ahead of the PLANNED_FETCHES clear: in A the card never reached
            // that clear either. Play-effect casts (doTriggerNoCost -> hiddenTriggerAI) never come
            // here. Every other ChangeZone card takes exactly the path it took before this branch.
            return SpecialCardAi.LongTermPlans.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.NetherbornAltar.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // Put our commander into our hand from the command zone, then lose 3 life per soul
            // counter (the one this activation's cost adds included). The stock hidden-origin path
            // below fetches whenever a commander sits in the command zone from Main 2 on: untaxed
            // on turn 1, never checked for a cast from hand, and on any life total, because
            // LifeLoseAi.chkDrawback reads X before the cost's counter, so the first activation is
            // never life-checked. AI:RemoveDeck:All stripped the card before any handler ran, so
            // the stock path drew no random numbers for it. Ahead of the PLANNED_FETCHES clear,
            // as Long-Term Plans: in A the card never reached that clear either, so a decline here
            // leaves no state. Every other ChangeZone card takes exactly the path it took before
            // this branch.
            return SpecialCardAi.NetherbornAltar.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.PraetorsGrasp.isGrasp(sa) && !(sa instanceof AbilitySub)) {
            // Search target opponent's library, exile a card face down, and we may play it with our
            // own mana. The stock hidden-origin path below approves any Main 2 with no mana floor,
            // and its target pick (choosePreferredDefenderPlayer) ends in Aggregates.random with two
            // or more opponents. AI:RemoveDeck:All stripped the card before any handler ran, so the
            // stock path drew no random numbers for it; the evaluator is RNG-free. A non-owner (a
            // static "you may cast it" theft: Gonti, Thief of Sanity) declines here, RNG-free, as A's
            // filter refused it; Play-effect casts (Etali's attack trigger) and copies go through
            // doTriggerNoCost and never reach checkApiLogic. Ahead of the PLANNED_FETCHES clear,
            // as Long-Term Plans: in A the card never reached that clear either, so a decline leaves
            // no state. Every other ChangeZone card takes exactly the path it took before this branch.
            final Card host = sa.getHostCard();
            if (host == null || !aiPlayer.equals(host.getOwner())) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
            return SpecialCardAi.PraetorsGrasp.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.VampiricTutor.isOwnHandCast(aiPlayer, sa)) {
            // Tutors to the top for {B}, a card and 2 life, so it is worth casting only where the pick
            // replaces this turn's draw: our own upkeep after turn 1, on an empty stack, at a safe
            // life, from real mana, when the search is ours, no other tutor's pick still waits in the
            // library and the library holds a nonland card. The stock hidden-origin path below
            // approves it from Main 2 on with no floor (down to 3 life), and an approval with no black
            // source reaches canPayCost's MyRandom draws. Its AI:RemoveDeck:All hint is kept: G3's
            // readmit (SpecialCardAi.VampiricTutor.readmit) puts our own hand cast back on the list
            // only in that window, and this gate carries the readmit's own key, our own hand cast
            // (rule B3-2), so the canPlaySa callers that skip the filter meet the same evaluator,
            // which is RNG-free. Everyone else's look at the card (an opponent's ReplaySpell probe of
            // our graveyard, a copy on the stack) and every Play-effect cast (doTriggerNoCost ->
            // hiddenTriggerAI, which never comes here) keeps the stock path. Ahead of
            // the PLANNED_FETCHES clear, as Long-Term Plans: in A the card never reached that
            // clear either, so a decline leaves no state. Every other ChangeZone card takes exactly
            // the path it took before this branch.
            return SpecialCardAi.VampiricTutor.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.PrismaticEnding.handles(sa)) {
            // Converge: the exile lands only when the colours spent reach the target's mana value,
            // and X is the budget for them. The generic known-origin path below never announces X
            // (isPreferredTarget sizes it only for TargetMin$ X), so the stock cast is {W} at
            // Converge 1 against a target picked blind to the cap, behind useRemovalNow's MyRandom,
            // and checkConditions then reads Converge 0 off the unpaid spell. AI:RemoveDeck:All
            // stripped the card before any handler ran, so the stock path drew no random numbers
            // for it; the evaluator picks the target and X together and is RNG-free. handles() is
            // the root spell, by source, host or card-state name (Titan's Presence's idiom, so a
            // face-down exiled cast is judged here too, from its caster's own mana). Play-effect
            // casts and copies go through doTriggerNoCost and never reach checkApiLogic. Ahead of
            // the PLANNED_FETCHES clear, as Long-Term Plans: in A the card never reached that
            // clear either, so a decline leaves no state. Every other ChangeZone card takes exactly
            // the path it took before this branch.
            return SpecialCardAi.PrismaticEnding.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.MindbreakTrap.isOwnHandCast(aiPlayer, sa)) {
            // Exile any number of target spells, for {2}{U}{U} or, once an opponent has cast three spells
            // this turn, {0}. Its AI:RemoveDeck:All hint is kept: G3's readmit
            // (SpecialCardAi.MindbreakTrap.readmit) puts our own hand cast back on the list only in a
            // response window where the floor already holds, so a refusal there is A's filter verbatim.
            // This gate carries the readmit's own key, our own hand cast (rule B3-2), so the canPlaySa
            // callers that skip the filter (ManaAi's ritual look-ahead, TapAi's
            // hasReasonToPlayCardThisTurn) meet the same RNG-free evaluator. It replaces
            // doExileSpellLogic's top-only damage, destroy or sacrifice rule and the generic branch's
            // floorless exile for that cast only; Play-effect casts (doTriggerNoCost ->
            // knownOriginTriggerAI), copies and thefts keep the stock path below. Ahead of
            // the PLANNED_FETCHES clear, as Long-Term Plans: in A the card never reached that clear either,
            // so a decline leaves no state. Every other ChangeZone card takes exactly the path it took
            // before this branch.
            return SpecialCardAi.MindbreakTrap.consider(aiPlayer, sa);
        }

        AiCardMemory.clearMemorySet(aiPlayer, AiCardMemory.MemorySet.PLANNED_FETCHES);

        if ("Spelltwine".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // Picks and targets both graveyard cards itself (the copies are
            // force-cast, so the picks need a safety scan the generic
            // targeting here doesn't do); every other ChangeZone card takes
            // exactly the path it took before this branch.
            return SpecialCardAi.Spelltwine.consider(aiPlayer, sa);
        }

        if ("Guff Rewrites History".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // One target per player (TargetMin$ OneEach, TargetsForEachPlayer),
            // our own permanent included; the generic targeting below keeps
            // only opponents' cards (isPreferredTarget's AITgtOwnCards filter)
            // and can never complete that set. Every other ChangeZone card
            // takes exactly the path it took before this branch.
            return SpecialCardAi.GuffRewritesHistory.consider(aiPlayer, sa);
        }

        if ("Mizzix's Mastery".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // Both root spells route here. The normal mode picks and targets
            // our own graveyard card itself (the generic graveyard-exile
            // targeting keeps only opponents' cards), approved by the chooser
            // its resolution uses; the untargeted Overload mode is refused
            // instead of reaching knownOriginCanPlayAI's WillPlay with any
            // instant or sorcery in the graveyard. AI:RemoveDeck:All stripped
            // the card before any handler ran, so the stock path drew no
            // random numbers for it. Every other ChangeZone card takes exactly
            // the path it took before this branch.
            return SpecialCardAi.MizzixsMastery.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.MnemonicDeluge.handles(sa) && !(sa instanceof AbilitySub)) {
            // Dead-card batch 4, row 63, part 63A: Mnemonic Deluge ("exile target instant or sorcery card from a
            // graveyard; copy it three times; you may cast the copies"). The generic known-origin path below keeps
            // only opponents' cards for Destination$ Exile (isPreferredTarget, no AITgtOwnCards) and takes the most
            // expensive, blind to whether its copies are cast. That path is RNG-free and the card carries no AI hint
            // or AILogic, so it was A's whole consult: run it first, exactly as A did (every branch between the
            // clear above and it is name-gated on another card), and its answer and target stand wherever the
            // chooser (SpecialCardAi.MnemonicDeluge.consider) is outside the stock window, the mana is short or no
            // pick exists, so canPayCost's draws follow A's approval. Play-effect casts and copy retargets go through
            // doTriggerNoCost. Every other ChangeZone card takes exactly the path it took before this branch.
            final AiAbilityDecision stock = knownOriginCanPlayAI(aiPlayer, sa);
            return SpecialCardAi.MnemonicDeluge.consider(aiPlayer, sa, stock);
        }

        if ("Unfinished Business".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // Picks the creature and up to two Aura/Equipment cards together:
            // the sub's AttachedTo$ ParentTarget is read as a card type by
            // isPreferredTarget, so the generic sub targeting vetoes the spell
            // on every board. The stock root targeting still runs first, and
            // its decision is discarded: it keeps the random draws it made
            // (useRemovalNow) so evaluations that end in a decline stay in step
            // with the stock engine. Every other ChangeZone card takes exactly
            // the path it took before this branch.
            knownOriginCanPlayAI(aiPlayer, sa);
            return SpecialCardAi.UnfinishedBusiness.consider(aiPlayer, sa);
        }

        if ("Surge to Victory".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // Picks and targets our own graveyard instant/sorcery itself: its
            // mana value pumps our attackers and every attacker that connects
            // FORCE-casts a copy of it in our combat damage step, so the pick
            // needs a safety scan the generic graveyard-exile targeting (which
            // keeps only opponents' cards here) never does. The stock path
            // drew no random numbers before refusing. Every other ChangeZone
            // card takes exactly the path it took before this branch.
            return SpecialCardAi.SurgeToVictory.consider(aiPlayer, sa);
        }

        if ("Wake the Dead".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // X is the TARGET COUNT and the returned creatures are sacrificed at
            // the next end step: the generic known-origin path below announces
            // X=0 on bare BB (a zero-target cast) and fires at beginning of
            // combat, before any attacker exists. AI:RemoveDeck:All stripped the
            // card before any handler ran, so the stock path drew no random
            // numbers for it. Every other ChangeZone card takes exactly the path
            // it took before this branch.
            return SpecialCardAi.WakeTheDead.consider(aiPlayer, sa);
        }

        if ("Peel from Reality".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // Picks our creature and theirs together: the root's Creature.YouCtrl list is
            // emptied by the generic known-origin targeting below, which keeps only
            // opponents' cards outside its canBouncePermanent window, and that window has
            // no value floor (it reloads a creature just for a -1/-1 counter); the sub's
            // generic pick would happily bounce a creature the same stack is already
            // killing. AI:RemoveDeck:All stripped the card before any handler ran, so the
            // stock path drew no random numbers for it. Every other ChangeZone card takes
            // exactly the path it took before this branch.
            return SpecialCardAi.OwnAndOpponentBounce.considerRootAndSub(aiPlayer, sa);
        }

        if ("Run Away Together".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // Both creatures are targets of this one SA (TargetsWithDifferentControllers):
            // the generic known-origin targeting below keeps only opponents' creatures, so
            // in a two-seat game every second pick shares the first one's controller and the
            // target set can never be completed. AI:RemoveDeck:All stripped the card before
            // any handler ran, so the stock path drew no random numbers for it. Every other
            // ChangeZone card takes exactly the path it took before this branch.
            return SpecialCardAi.OwnAndOpponentBounce.considerSingleSa(aiPlayer, sa);
        }

        if ("Ghostly Flicker".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // Picks and targets two of our own permanents itself: the stock
            // blink targeting in isPreferredTarget runs only for single-target
            // blinks (minTargets <= 1) and otherwise keeps opponents'
            // permanents, which this card cannot target. AI:RemoveDeck:All
            // stripped the card before any handler ran, so the stock path drew
            // no random numbers for it. Every other ChangeZone card takes
            // exactly the path it took before this branch.
            return SpecialCardAi.GhostlyFlicker.consider(aiPlayer, sa);
        }

        if ("Sevinne's Reclamation".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)
                && aiPlayer.getGame().getStack().isEmpty()) {
            // Judged whole by SpecialCardAi.SevinnesReclamation.consider (hand and flashback
            // SAs alike). The generic path below times this reanimation with useRemovalNow (a
            // removal-tempo roll), and whatever it decides, the DBCopy rider then vetoes the
            // spell in CopySpellAbilityAi.chkDrawback (any copy sub on an empty stack). The card
            // carries only AI:RemoveDeck:Random, so the stock engine evaluated it here and drew
            // MyRandom in useRemovalNow (and in its interrupt-1 AiAttackController runs): make
            // that same call first and discard its decision, so every decline stays on the
            // stored random stream. On an empty stack the stock path drew nothing after this
            // call (the rider refuses before its percentTrue); on a non-empty stack (an Elsha
            // flash cast from the library top) the rider draws, so the spell keeps the stock
            // path there. Play-effect casts and copy retargets never reach checkApiLogic. Every
            // other ChangeZone card takes exactly the path it took before this branch.
            knownOriginCanPlayAI(aiPlayer, sa);
            return SpecialCardAi.SevinnesReclamation.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.CurseOfTheSwine.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // X is the TARGET COUNT and every exiled creature leaves its controller a 2/2
            // Boar: the generic known-origin path below sizes X with setMaxXValue (its test
            // payments draw MyRandom in isManaSourceReserved), fills it with the opponents'
            // best removal targets, tokens first, with no floor against the Boar, and at X = 1
            // asks useRemovalNow (MyRandom). AI:RemoveDeck:All stripped the card before any
            // handler ran, so the stock path drew no random numbers for it on a normal cast.
            // Play-effect casts (Discover, Nathan Drake's attack trigger) and copy retargets go
            // through doTriggerNoCost and never reach checkApiLogic. Every other ChangeZone
            // card takes exactly the path it took before this branch.
            return SpecialCardAi.CurseOfTheSwine.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.SurrealMemoir.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)
                && sa.getHostCard() != null && sa.getHostCard().isInZone(ZoneType.Hand)) {
            // The cast from hand only (Rebound, and so the card's two-instant value line, exists
            // only for that cast). The stock hidden-origin path below approves in our main 2 on
            // any instant in the graveyard: no hand-size check (checkPhaseRestrictions returns
            // before its Graveyard->Hand veto for hidden spells), no look at what the random pick
            // can be, and an approval in an unpayable window goes on to canPayCost's MyRandom
            // draw. AI:RemoveDeck:All stripped the card before any handler ran, so the stock path
            // drew no random numbers for it. Rebound's free upkeep cast and every Play-effect
            // cast (doTriggerNoCost -> hiddenTriggerAI), and a Memoir in any other zone
            // (targetPlayableSpellCard's probes), keep the stock path; every other ChangeZone
            // card takes exactly the path it took before this branch.
            return SpecialCardAi.SurrealMemoir.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.FootbottomFeast.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // "Put any number of target creature cards from your graveyard on top of your
            // library. Draw a card." The generic known-origin targeting below targets EVERY
            // creature card it can (isPreferredTarget's canAddMoreTarget loop), stacking the
            // library in an order nobody chose (orderMoveToZoneList has no Library branch)
            // and replacing that many fresh draws. One target makes the draw return that card.
            // AI:RemoveDeck:All stripped the card before any handler ran, so the stock path
            // drew no random numbers for it. Play-effect casts (Nathan Drake's attack trigger,
            // Planar Portal) and copy retargets go through doTriggerNoCost and never reach
            // checkApiLogic. Every other ChangeZone card takes exactly the path it took before
            // this branch.
            return SpecialCardAi.FootbottomFeast.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.HourOfEternity.isHour(sa) && !(sa instanceof AbilitySub)) {
            // X is the TARGET COUNT and every target is a creature card in OUR graveyard
            // (ValidTgts$ Creature.YouOwn): the generic known-origin path below sizes X with
            // setMaxXValue (whose test payments draw MyRandom) and then keeps only opponents'
            // cards (isPreferredTarget's Exile branch, no AITgtOwnCards), so it can never
            // complete a target set. AI:RemoveDeck:All stripped the card before any handler
            // ran, so the stock path drew no random numbers for it. Play-effect casts (Nathan
            // Drake's attack trigger) and copies go through doTriggerNoCost and never reach
            // checkApiLogic. Every other ChangeZone card takes exactly the path it took before
            // this branch.
            return SpecialCardAi.HourOfEternity.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.DiabolicIntent.isIntent(sa) && !(sa instanceof AbilitySub)) {
            // A tutor whose additional cost is a creature. The stock hidden-origin path below has no
            // floor on what is sacrificed, and its willPayCosts veto (checkSacrificeCost's SacCost
            // preference, off under Default.ai) refuses every ordinary board. AI:RemoveDeck:All
            // stripped the card before any handler ran, so the stock path drew no random numbers
            // for it. A non-owner (a static "you may cast it" theft: Gonti, Thief of Sanity, an
            // impulse exile) declines here, RNG-free, as A's filter refused it; Play-effect casts
            // (Nathan Drake's attack trigger, a cascade) go through doTriggerNoCost and never reach
            // checkApiLogic. Every other ChangeZone card takes exactly the path it took before
            // this branch.
            final Card host = sa.getHostCard();
            if (host == null || !aiPlayer.equals(host.getOwner())) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
            return SpecialCardAi.DiabolicIntent.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.ChampionOfStraySouls.isOwnReanimate(aiPlayer, sa)) {
            // Dead-card batch 5, row 36: X and the X targets come from one plan (fodder that is worth less than
            // what it brings back); the stock path sizes X by setMaxXValue's test payments and returns the most
            // expensive cards with no comparison. RNG-free but for checkETBEffects on an enters-trigger return, after
            // the window and the plan; every other ChangeZone ability is unchanged.
            return SpecialCardAi.ChampionOfStraySouls.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.DanceOfTheManse.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // X is both the mana value cap (ValidTgts$ ...cmcLEX) and the target cap (TargetMin$ 0 |
            // TargetMax$ X), and nothing on the generic path announces it: isPreferredTarget sizes X
            // only when TargetMin is X, so X reads 0, no card qualifies and the spell fails targeting
            // on every board (with a mana value 0 artifact in the graveyard it would pass as a
            // zero-target {W}{U} blank). The evaluator picks the returns and X together behind a
            // card-advantage floor. AI:RemoveDeck:All stripped the card before any handler ran, so
            // the stock path drew no random numbers for it. Play-effect casts (Nathan Drake's attack
            // trigger) and copies go through doTriggerNoCost and never reach checkApiLogic. Every
            // other ChangeZone card takes exactly the path it took before this branch.
            return SpecialCardAi.DanceOfTheManse.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.TitansPresence.handles(sa) && !(sa instanceof AbilitySub)) {
            // Its condition (target power <= the revealed card's power) reads the reveal cost's paid
            // list, empty until payment: the generic pick below is blind to the reveal and the base
            // checkConditions sees a reveal of power 0. AI:RemoveDeck:All stripped the card before
            // any handler ran, so the stock path drew no random numbers for it (useRemovalNow would).
            // A thief's cast through a granted permission is judged on the thief's own hand and mana;
            // Play-effect casts (Zhulodok's cascade) go through doTriggerNoCost. Every other
            // ChangeZone card takes exactly the path it took before this branch.
            return SpecialCardAi.TitansPresence.consider(aiPlayer, sa, false);
        }

        if (!(sa instanceof AbilitySub) && SpecialCardAi.ReconstructHistory.handles(aiPlayer, sa)) {
            // "Return up to one target artifact, enchantment, instant, sorcery and planeswalker card
            // from your graveyard to your hand. Exile Reconstruct History." The generic root
            // targeting below needs an artifact card, and each "up to one" sub then vetoes the spell
            // in chkDrawback when its type has no candidate (isPreferredTarget's empty-list refusal
            // ignores TargetMin$ 0): it was cast only with all five types in the graveyard. The card
            // has no AI hint, so the stock engine evaluated it here: run that root evaluation and,
            // when it approved, the sub chain A ran next up to its first decline
            // (knownOriginPlayDrawbackAI directly: chkDrawback's keepsPlan gate would intercept),
            // discarding both, so every decline keeps A's draws (chooseCreature's aiLifeInDanger,
            // isPreferredTarget's no-choice shuffle). willPayCosts and checkConditions, which A ran
            // between the two, are RNG-free and pass for this mana-only cost. Only our normal cast on
            // an empty stack comes here (ReconstructHistory.handles, the predicate keepsPlan shares);
            // copy probes, casts on a non-empty stack and Play-effect casts (doTriggerNoCost) keep
            // the stock path. Every other ChangeZone card takes exactly the path it took before this
            // branch.
            if (knownOriginCanPlayAI(aiPlayer, sa).willingToPlay()) {
                for (AbilitySub sub = sa.getSubAbility(); sub != null; sub = sub.getSubAbility()) {
                    if (sub.getApi() != ApiType.ChangeZone || sub.isHidden()
                            || !knownOriginPlayDrawbackAI(aiPlayer, sub).willingToPlay()) {
                        break;
                    }
                }
            }
            return SpecialCardAi.ReconstructHistory.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.Reshape.isReshape(sa) && !(sa instanceof AbilitySub)) {
            // X U U, sacrifice an artifact: tutor an artifact of mana value X or less onto the
            // battlefield. The stock hidden-origin path below announces the largest affordable X
            // (setMaxXValue, whose test payments draw MyRandom), fetches whatever is most expensive
            // at that X - an artifact land at X = 0 - and willPayCosts ignores the sacrifice check's
            // answer for a Battlefield destination. AI:RemoveDeck:All stripped the card before any
            // handler ran, so the stock path drew no random numbers for it. A non-owner (a static
            // "you may cast it" theft, a face-down exile included) declines in Reshape.consider,
            // RNG-free, as A's filter refused it; Play-effect casts (Nathan Drake's attack trigger)
            // go through doTriggerNoCost and never reach checkApiLogic. Every other ChangeZone card
            // takes exactly the path it took before this branch.
            return SpecialCardAi.Reshape.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.TrashForTreasure.isTrash(sa) && !(sa instanceof AbilitySub)) {
            // "As an additional cost to cast this spell, sacrifice an artifact. Return target
            // artifact card from your graveyard to the battlefield." The generic known-origin path
            // below has no value floor (getMostExpensivePermanentAI on any graveyard artifact), times
            // our own reanimation with useRemovalNow (an AiAttackController in Main 1 and a closing
            // MyRandom roll), and its sacrifice falls to the shuffled SacMe pick (Myr Retriever,
            // whose dies trigger takes the target to hand) or an artifact land. AI:RemoveDeck:All
            // stripped the card before any handler ran, so the stock path drew no random numbers for
            // it. A non-owner (a static "you may cast it" theft, a face-down exile included) declines
            // in TrashForTreasure.consider, RNG-free, as A's filter refused it; Play-effect casts
            // (Nathan Drake's attack trigger, every recorded cast) go through doTriggerNoCost and
            // never reach checkApiLogic. Every other ChangeZone card takes exactly the path it took
            // before this branch.
            return SpecialCardAi.TrashForTreasure.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.GiftsUngiven.handles(sa)) {
            // Dead-card batch 4, row 32: Gifts Ungiven. After the PLANNED_FETCHES clear above, which A
            // reached at every consult (the player's planned fetches an Intuition resolution reads, and both
            // carriers run Intuition), so a decline here leaves that plan exactly as A left it. The
            // card has no AILogic, so the stock hidden-origin judgement below was its whole path: run it
            // first, unchanged, so a decline makes A's draws (none with one opponent;
            // choosePreferredDefenderPlayer's Aggregates.random in a pod), then the RNG-free floor
            // (SpecialCardAi.GiftsUngiven.worthSearching) on an approval only. Play-effect casts and
            // copies (doTriggerNoCost -> hiddenTriggerAI) never come here. Every other ChangeZone card
            // takes exactly the path it took before this branch.
            final AiAbilityDecision stock = hiddenOriginCanPlayAI(aiPlayer, sa);
            if (stock.willingToPlay() && !SpecialCardAi.GiftsUngiven.worthSearching(aiPlayer, sa)) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
            return stock;
        }

        String aiLogic = sa.getParam("AILogic");
        if (aiLogic != null) {
            if (aiLogic.equals("Always")) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            } else if (aiLogic.startsWith("SacAndUpgrade")) { // Birthing Pod, Natural Order, etc.
                return doSacAndUpgradeLogic(aiPlayer, sa);
            } else if (aiLogic.startsWith("SacAndRetFromGrave")) { // Recurring Nightmare, etc.
                return doSacAndReturnFromGraveLogic(aiPlayer, sa);
            } else if (aiLogic.equals("Necropotence")) {
                return SpecialCardAi.Necropotence.consider(aiPlayer, sa);
            } else if (aiLogic.equals("ReanimateAll")) {
                return SpecialCardAi.LivingDeath.consider(aiPlayer, sa);
            } else if (aiLogic.equals("TheScarabGod")) {
                return SpecialCardAi.TheScarabGod.consider(aiPlayer, sa);
            } else if (aiLogic.equals("SorinVengefulBloodlord")) {
                return SpecialCardAi.SorinVengefulBloodlord.consider(aiPlayer, sa);
            } else if (aiLogic.equals("Intuition")) {
                // This logic only plans the cards to fetch, the decision to play is made
                // separately in hiddenOriginCanPlayAI later.
                for (final Card c : SpecialCardAi.Intuition.considerMultiple(aiPlayer, sa)) {
                    AiCardMemory.rememberCard(aiPlayer, c, AiCardMemory.MemorySet.PLANNED_FETCHES);
                }
                // Dead-card batch 4, row 9, part 9B1: Intuition. After the stock fill above, which A made at every
                // consult (its test payments draw MyRandom), so a decline here has made exactly A's draws and leaves
                // A's plan. A declined every consult anyway, before Main 2 at hiddenOriginCanPlayAI's timing gate
                // and from Main 2 on at the sub's TargetingFailed, which 9A lifted. The floor
                // (SpecialCardAi.IntuitionPile.worthSearching) is RNG-free: a library of seven or more, a search
                // nobody else controls, limits or profits from. It sits inside canPlaySa, so its direct callers see
                // it too. Burning-Rune Demon (the other AILogic$ Intuition card) fails handles() and keeps the stock
                // path; Play-effect casts and copies (doTriggerNoCost -> hiddenTriggerAI) never come here.
                if (SpecialCardAi.IntuitionPile.handles(sa) && !(sa instanceof AbilitySub)
                        && !SpecialCardAi.IntuitionPile.worthSearching(aiPlayer)) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            } else if (aiLogic.equals("MazesEnd")) {
                return SpecialCardAi.MazesEnd.consider(aiPlayer, sa);
            } else if (aiLogic.equals("HuaTuo")) {
                return SpecialCardAi.HuaTuo.consider(aiPlayer, sa);
            } else if (aiLogic.equals("Pongify")) {
                if (sa.isTargetNumberValid()) {
                    // Pre-targeted in checkAiLogic
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                } else {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            } else if (aiLogic.equals("ReturnCastable")) {
                return !sa.getHostCard().getExiledCards().isEmpty()
                        && !ComputerUtilAbility.shouldWaitForUginLabyrinthReturn(aiPlayer, sa)
                        ? new AiAbilityDecision(100, AiPlayDecision.WillPlay)
                        : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        }
        if (sa.isHidden()) {
            return hiddenOriginCanPlayAI(aiPlayer, sa);
        }
        return knownOriginCanPlayAI(aiPlayer, sa);
    }

    /**
     * <p>
     * changeZonePlayDrawbackAI.
     * </p>
     *
     * @param sa a {@link SpellAbility} object.
     * @return a boolean.
     */
    @Override
    public AiAbilityDecision chkDrawback(Player aiPlayer, SpellAbility sa) {
        if ("Spelltwine".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && sa.usesTargeting()) {
            // The opponent-graveyard target was already chosen by
            // SpecialCardAi.Spelltwine.consider with its force-cast safety
            // scan; keep it instead of re-targeting generically.
            if (sa.isTargetNumberValid()) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
        }
        if ("Unfinished Business".equals(ComputerUtilAbility.getAbilitySourceName(sa))
                && sa instanceof AbilitySub && sa.hasParam("AttachedTo")) {
            // Up to two Aura/Equipment targets (zero is legal, TargetMin$ 0)
            // were chosen against the parent's creature by
            // SpecialCardAi.UnfinishedBusiness.consider; keep them instead of
            // the generic targeting, which cannot read AttachedTo$ ParentTarget.
            if (sa.isTargetNumberValid()) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
        }
        if ("Path of the Schemer".equals(ComputerUtilAbility.getAbilitySourceName(sa))
                && sa instanceof AbilitySub && sa.isHidden()) {
            // The hidden reanimate half approves unconditionally in
            // hiddenOriginPlayDrawbackAI; Schemer costs five mana, so require
            // the creature its resolution will take to be worth it. Every
            // other ChangeZone card is unchanged.
            return SpecialCardAi.PathOfTheSchemer.consider(aiPlayer, sa);
        }
        if ("Peel from Reality".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && sa.usesTargeting()) {
            // The opponent-creature target was already chosen by
            // SpecialCardAi.OwnAndOpponentBounce against the creature the root is saving;
            // keep it instead of re-targeting generically (the generic pick has no
            // already-dying filter). Same shape as the Spelltwine gate above.
            if (sa.isTargetNumberValid()) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
        }
        if (("Suffer the Past".equals(ComputerUtilAbility.getAbilitySourceName(sa))
                || sa.getHostCard() != null && sa.getHostCard().getRules() != null
                        && "Suffer the Past".equals(sa.getHostCard().getRules().getName()))
                && sa.usesTargeting() && sa.getRootAbility().getXManaCostPaid() != null) {
            // The X graveyard cards were chosen, and X announced as their count, by
            // SpecialCardAi.SufferThePast.consider against the opponent the root targets.
            // isPreferredTarget below would re-size X to every spare mana (setMaxXValue, which draws
            // MyRandom) and re-pick. Without an announced X (an effect-driven cast:
            // PumpAi.doTriggerNoCost clears the root's X first) the stock path runs as before. The
            // paper name covers a face-down exiled host (Gonti), whose name reads "": PumpAi routes
            // it to the evaluator by its AILogic. Same shape as the Spelltwine gate above.
            if (sa.isTargetNumberValid()) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
        }
        if (SpecialCardAi.ReconstructHistory.keepsPlan(aiPlayer, sa)) {
            // Each "up to one" slot was picked, or left empty (TargetMin$ 0 allows it), by
            // SpecialCardAi.ReconstructHistory.consider for the whole chain; keep it. keepsPlan reads
            // the router's own predicate (our normal cast on an empty stack), so a copy probe, a cast
            // on a non-empty stack and a Play-effect cast (doTriggerNoCostWithSubs) take the stock
            // path below, as before. Same shape as the Unfinished Business gate above.
            if (sa.isTargetNumberValid()) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
        }
        if (sa.isHidden()) {
            return hiddenOriginPlayDrawbackAI(aiPlayer, sa);
        }
        return knownOriginPlayDrawbackAI(aiPlayer, sa);
    }

    /**
     * <p>
     * changeZoneTriggerAINoCost.
     * </p>
     * @param sa
     *            a {@link forge.game.spellability.SpellAbility} object.
     * @param mandatory
     *            a boolean.
     *
     * @return a boolean.
     */
    @Override
    protected AiAbilityDecision doTriggerNoCost(Player aiPlayer, SpellAbility sa, boolean mandatory) {
        String aiLogic = sa.getParamOrDefault("AILogic", "");

        if (sa.isReplacementAbility() && "Command".equals(sa.getParam("Destination")) && "ReplacedCard".equals(sa.getParam("Defined"))) {
            // Process the commander replacement effect ("return to Command zone instead")
            return doReturnCommanderLogic(sa, aiPlayer);
        }

        if ("Always".equals(aiLogic)) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        } else if ("IfNotBuffed".equals(aiLogic)) {
            if (ComputerUtilCard.isUselessCreature(aiPlayer, sa.getHostCard())) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            int delta = 0;
            for (Card enc : sa.getHostCard().getEnchantedBy()) {
                if (enc.getController().isOpponentOf(aiPlayer)) {
                    delta--;
                } else {
                    delta++;
                }
            }
            if (delta <= 0) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        } else if ("SaviorOfOllenbock".equals(aiLogic)) {
            if (SpecialCardAi.SaviorOfOllenbock.consider(aiPlayer, sa)) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        } else if ("TheMasterFormedAnew".equals(aiLogic)) {
            // Body Thief: only when a body worth re-entering exists (the stock
            // hiddenTriggerAI approves on any creature, tokens and the commander included);
            // the body the cast was approved for is not judged again
            if (mandatory || SpecialCardAi.TheMasterFormedAnew.bodyThiefPick(aiPlayer, aiPlayer.getCreaturesInPlay()) != null) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        } else if (SpecialCardAi.TrenchGorger.LOGIC.equals(aiLogic)) {
            // Trench Gorger's optional ETB search (the stock hiddenTriggerAI approved it on a single
            // land, and under Aven Mindcensor or a can't-search effect): only when exiling every land
            // beats the printed 6/6, leaves a library, and the body is still ours and stays; the
            // mandatory call is the trigger going on the stack, approved as hiddenTriggerAI did
            if (mandatory || SpecialCardAi.TrenchGorger.shouldSearch(aiPlayer, sa)) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        } else if ("ActOfAuthorityETB".equals(aiLogic)) {
            // Act of Authority's optional ETB exile: the RNG-free chooser its cast was approved on
            // (the stock getBestRemovalTargetAI's board term can draw), at stack time (mandatory,
            // for targeting) and in confirmTrigger; no worthy opposing target -> declined, so the
            // trigger is never stacked aimed at our own card
            return SpecialCardAi.ActOfAuthority.chooseEtbTarget(aiPlayer, sa);
        } else if ("ActOfAuthorityUpkeep".equals(aiLogic)) {
            // its upkeep exile hands the card to the exiled card's controller (ControlGainAi
            // .chkDrawback approves that sub blindly): never taken, so never stacked either
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        } else if (SpecialCardAi.MarshalsAnthem.LOGIC.equals(aiLogic)) {
            // Marshal's Anthem's enters return (dead-card batch 3, row 2): the cast-time probe
            // (checkETBEffects, not mandatory) gets the stock answer, RNG-free; the trigger going on
            // the stack (mandatory) takes the best live picks, up to the kicks paid
            return SpecialCardAi.MarshalsAnthem.chooseReturns(aiPlayer, sa, mandatory);
        } else if (SpecialCardAi.NeeraWildMage.LOGIC.equals(aiLogic)) {
            // Neera, Wild Mage's "you may put it on the bottom of its owner's library" (dead-card batch
            // 4, row 1): the mandatory call is the trigger going on the stack (prepareSingleSa),
            // approved as knownOriginTriggerAI did (its untargeted WillPlay); the choice is
            // confirmTrigger's, at resolution, with the cast spell still under it. RNG-free; it only
            // ever declines.
            if (mandatory || SpecialCardAi.NeeraWildMage.shouldBottom(aiPlayer, sa)) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        // Exosuit Savior (dead-card batch 5, row 43): approve the up-to-one own bounce at the dry run; on the stack, return
        // only a threatened permanent or an enters-trigger permanent we can cast again now
        if (SpecialCardAi.ExosuitSavior.handles(sa)) {
            return SpecialCardAi.ExosuitSavior.chooseReturn(aiPlayer, sa, mandatory);
        }

        if (!mandatory && SpecialCardAi.MnemonicDeluge.handles(sa)) {
            // Dead-card batch 4, row 63, part 63B: Mnemonic Deluge's optional free consults: a Play-effect cast
            // (Neera's reveal, a Mizzix's Mastery or Arcane Bombardment copy, a thief's free cast) and a copy's new
            // targets (Swarm Intelligence, Melek: PlayerControllerAi.chooseNewTargetsForCopy asks doTrigger(copy,
            // false) of our own spell). The stock knownOriginTriggerAI below keeps only opponents' graveyard cards and
            // takes the most expensive, so a copy re-picked its original's card and the original fizzled. Run it
            // first, unchanged and RNG-free (the card has no AILogic, so it was A's whole consult), then the chooser
            // (SpecialCardAi.MnemonicDeluge.considerFree): its pick, or the stock answer and target. Mandatory calls (a
            // forced cast, an opponent's copy of our spell, stack-time targeting) keep the stock path below.
            final AiAbilityDecision stock = knownOriginTriggerAI(aiPlayer, sa, false);
            return SpecialCardAi.MnemonicDeluge.considerFree(aiPlayer, sa, stock);
        }

        if (!mandatory && SpecialCardAi.TitansPresence.handles(sa)) {
            // An optional Play-effect cast (Zhulodok's cascade, Optional through its reveal cost) is
            // judged here: the stock known-origin pick ignores the reveal and casts into a whiff when
            // the best target outpowers every revealable card. Free casts (WithoutManaCost) drop the
            // value floor; paid ones keep it. No random draw either way. Mandatory calls (a copy's
            // targets) keep the stock path.
            return SpecialCardAi.TitansPresence.consider(aiPlayer, sa, true);
        }

        // Phantom Steed (dead-card batch 5, row 45): its own-creature exile is judged by the rule, at the cast-time dry
        // run and on the stack, where the stock path would exile our best creature (isUnpreferredTarget's removal pick)
        if (SpecialCardAi.PhantomSteed.handles(sa)) {
            return SpecialCardAi.PhantomSteed.chooseExile(aiPlayer, sa, mandatory);
        }

        if (sa.isHidden() && "Library".equals(sa.getParam("Destination")) && sa.hasParam("ChangeType")
                && GoblinPlan.fetch(aiPlayer, sa, aiPlayer.getCardsIn(ZoneType.Library)) != null) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay); // Boggart Harbinger for Conspicuous Snoop
        }
        if (sa.isHidden()) {
            return hiddenTriggerAI(aiPlayer, sa, mandatory);
        }
        return knownOriginTriggerAI(aiPlayer, sa, mandatory);
    }

    // *************************************************************************************
    // ************ Hidden Origin (Library/Hand/Sideboard/Non-targetd other)
    // ***************
    // ******* Hidden origin cards are chosen on the resolution of the spell
    // ***************
    // ******* It is possible for these to have Destination of Battlefield
    // *****************
    // ****** Example: Cavern Harpy where you don't choose the card until
    // resolution *******
    // *************************************************************************************

    /**
     * <p>
     * changeHiddenOriginCanPlayAI.
     * </p>
     *
     * @param sa
     *            a {@link forge.game.spellability.SpellAbility} object.
     * @return a boolean.
     */
    private static AiAbilityDecision hiddenOriginCanPlayAI(final Player ai, final SpellAbility sa) {
        // Fetching should occur fairly often as it helps cast more spells, and have access to more mana
        final Card source = sa.getHostCard();
        final String sourceName = ComputerUtilAbility.getAbilitySourceName(sa);
        final String aiLogic = sa.getParamOrDefault("AILogic", "");
        List<ZoneType> origin = null;
        boolean activateForCost = ComputerUtil.activateForCost(sa, ai);

        if (sa.hasParam("Origin")) {
            origin = ZoneType.listValueOf(sa.getParam("Origin"));
        }
        final String destination = sa.getParam("Destination");

        if (sa.isNinjutsu()) {
            if (!source.ignoreLegendRule() && ai.isCardInPlay(source.getName())) {
                return new AiAbilityDecision(0, AiPlayDecision.WouldDestroyLegend);
            }
            if (ai.getGame().getPhaseHandler().getPhase().isAfter(PhaseType.COMBAT_DAMAGE)) {
                return new AiAbilityDecision(0, AiPlayDecision.WaitForCombat);
            }

            if (ai.getGame().getCombat() == null) {
                return new AiAbilityDecision(0, AiPlayDecision.WaitForCombat);
            }
            List<Card> attackers = ai.getGame().getCombat().getUnblockedAttackers();
            boolean lowerCMC = false;
            for (Card attacker : attackers) {
                if (attacker.getCMC() < source.getCMC()) {
                    lowerCMC = true;
                    break;
                }
            }
            if (!lowerCMC) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        }

        Iterable<Player> pDefined;
        final TargetRestrictions tgt = sa.getTargetRestrictions();
        if (tgt != null && tgt.canTgtPlayer()) {
            sa.resetTargets();
            final Player opponent = AiAttackController.choosePreferredDefenderPlayer(ai);
            boolean isCurse = sa.isCurse();
            if (isCurse && sa.canTarget(opponent)) {
                sa.getTargets().add(opponent);
            } else if (!isCurse && sa.canTarget(ai)) {
                sa.getTargets().add(ai);
            }
            if (!sa.isTargetNumberValid()) {
                return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
            }
            pDefined = sa.getTargets().getTargetPlayers();
        } else if (sa.hasParam("DefinedPlayer")) {
            pDefined = AbilityUtils.getDefinedPlayers(source, sa.getParam("DefinedPlayer"), sa);
        } else {
            pDefined = AbilityUtils.getDefinedPlayers(source, sa.getParam("Defined"), sa);
        }

        String type = sa.getParam("ChangeType");
        if (type != null && type.contains("X")) {
            ComputerUtilCost.setMaxXValue(sa, ai, sa.isTrigger());
        }
        // A Charm mode is evaluated on its own (CharmAi), unlinked from the root's sub-ability chain, and
        // "TargetedPlayer" reads SpellAbility.getAllTargetChoices(), which walks root -> subs: it cannot see
        // the player this mode has just targeted, so "TargetedPlayerOwn" rejected every card (written for
        // Obscura Confluence's Return mode, which reads ThisTargetedPlayer since upstream's fe83b2cc5c3). When
        // this mode targets exactly the AI and that lookup comes back empty, read it as the AI's own cards;
        // linked sub-abilities still resolve through the chain as before.
        String validType = type;
        if (type != null && type.contains("TargetedPlayerOwn") && sa instanceof AbilitySub
                && ai.equals(source.getController())) {
            final java.util.List<Player> ownTgts = com.google.common.collect.Lists.newArrayList(sa.getTargets().getTargetPlayers());
            if (ownTgts.size() == 1 && ownTgts.get(0).equals(ai)
                    && AbilityUtils.getDefinedPlayers(source, "TargetedPlayer", sa).isEmpty()) {
                validType = type.replace("TargetedPlayerOwn", "YouOwn");
            }
        }

        for (final Player p : pDefined) {
            CardCollectionView list = p.getCardsIn(origin);

            // remove cards that won't be seen if library can't be searched
            if (origin.contains(ZoneType.Library)) {
                CardCollectionView searchable = ai.getSearchableLibrary(sa, p);
                list = CardLists.filter(list, c -> !c.isInZone(ZoneType.Library) || (searchable != null && searchable.contains(c)));
            }

            if (type != null && p == ai) {
                // AI only "knows" about his information
                list = CardLists.getValidCards(list, validType, source.getController(), source, sa);
                list = CardLists.filter(list, c -> {
                    if (c.getType().isLegendary()) {
                        return !ai.isCardInPlay(c.getName());
                    }
                    return true;
                });
            }
            // TODO: prevent ai searching its own library when Ob Nixilis, Unshackled is in play
            else if (origin != null && origin.size() == 1 && origin.get(0).isKnown()) {
                // FIXME: make this properly interact with several origin zones
                list = CardLists.getValidCards(list, validType, source.getController(), source, sa);
            }

            if (!activateForCost &&
                    (p == ai || !canIgnoreEmptyDefinedPlayers(ai, sa, origin, destination, pDefined)) &&
                    (list.isEmpty() || ("Battlefield".equals(destination) && Iterables.any(list, card -> ComputerUtil.isETBprevented(card))))) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }

            if ("Atarka's Command".equals(sourceName)
                    && (list.size() < 2 || ai.getLandsPlayedThisTurn() < 1)) {
                // be strict on playing lands off charms
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }

            String num = sa.getParamOrDefault("ChangeNum", "1");
            if (num.contains("X")) {
                if (sa.getSVar("X").equals("Count$xPaid")) {
                    int xPay = ComputerUtilCost.setMaxXValue(sa, ai, sa.isTrigger());
                    if (xPay == 0) {
                        return new AiAbilityDecision(0, AiPlayDecision.CantAffordX);
                    }
                    xPay = Math.min(xPay, list.size());
                    sa.setXManaCostPaid(xPay);
                } else {
                    int xValue = AbilityUtils.calculateAmount(source, "X", sa);
                    if (xValue == 0) {
                        // nothing will change zone
                        return new AiAbilityDecision(0, AiPlayDecision.CantAffordX);
                    }
                }
            }

            if (sourceName.equals("Temur Sabertooth")) {
                // activated bounce + pump
                boolean pumpDecision = ComputerUtilCard.shouldPumpCard(ai, sa.getSubAbility(), source, 0, 0, Arrays.asList("Indestructible"));
                AiAbilityDecision saveDecision = ComputerUtilCard.canPumpAgainstRemoval(ai, sa.getSubAbility());
                if (pumpDecision || saveDecision.willingToPlay()) {
                    for (Card c : list) {
                        if (ComputerUtilCard.evaluateCreature(c) < ComputerUtilCard.evaluateCreature(source)) {
                            return new AiAbilityDecision(100, AiPlayDecision.ResponseToStackResolve);
                        }
                    }
                }
                if (canBouncePermanent(ai, sa, list) != null) {
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                }
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        }

        if (ComputerUtil.playImmediately(ai, sa)) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }

        // don't use fetching to top of library/graveyard before main2
        // (a tutor that only reveals the cards and hands them on with a follow-up, Gifts Ungiven, is a tutor to hand)
        final boolean revealsForPile = sa.hasParam("RememberChanged") && sa.getSubAbility() != null;
        if (ai.getGame().getPhaseHandler().getPhase().isBefore(PhaseType.MAIN2)
                && !sa.hasParam("ActivationPhases") && !revealsForPile) {
            if (!destination.equals("Battlefield") && !destination.equals("Hand")) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
            // Only tutor something in main1 if hand is almost empty
            if (ai.getCardsIn(ZoneType.Hand).size() > 1 && destination.equals("Hand")
                    && !aiLogic.equals("AnyMainPhase")) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        }

        if (ComputerUtil.waitForBlocking(sa)) {
            return new AiAbilityDecision(0, AiPlayDecision.WaitForCombat);
        }

        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    private static boolean canIgnoreEmptyDefinedPlayers(final Player ai, final SpellAbility sa,
            final List<ZoneType> origin, final String destination, final Iterable<Player> pDefined) {
        return !sa.usesTargeting() && !sa.isCurse() && Iterables.contains(pDefined, ai)
                && ("Hand".equals(destination) || "Battlefield".equals(destination))
                && origin != null && origin.size() == 1
                && (origin.get(0) == ZoneType.Library || origin.get(0) == ZoneType.Graveyard);
    }

    /**
     * <p>
     * changeHiddenOriginPlayDrawbackAI.
     * </p>
     *
     * @param sa
     *            a {@link forge.game.spellability.SpellAbility} object.
     * @return a boolean.
     */
    private static AiAbilityDecision hiddenOriginPlayDrawbackAI(final Player aiPlayer, final SpellAbility sa) {
        // if putting cards from hand to library and parent is drawing cards
        // make sure this will actually do something:
        final TargetRestrictions tgt = sa.getTargetRestrictions();
        if (tgt != null && tgt.canTgtPlayer() && !sa.getTargets().isTargetingAnyPlayer()) { // a player already chosen (the naming spells) stays
            final Player opp = AiAttackController.choosePreferredDefenderPlayer(aiPlayer);
            boolean isCurse = sa.isCurse();
            if (isCurse && sa.canTarget(opp)) {
                sa.getTargets().add(opp);
            } else if (!isCurse && sa.canTarget(aiPlayer)) {
                sa.getTargets().add(aiPlayer);
            } else if ("Targeted".equals(sa.getParam("Chooser")) && sa.canTarget(opp)) {
                sa.getTargets().add(opp); // the targeted opponent only chooses (Gifts Ungiven's piles): the cards are still the AI's
            } else {
                return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
            }
        }

        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    /**
     * <p>
     * changeHiddenTriggerAI.
     * </p>
     *
     * @param sa
     *            a {@link forge.game.spellability.SpellAbility} object.
     * @param mandatory
     *            a boolean.
     * @return a boolean.
     */
    private static AiAbilityDecision hiddenTriggerAI(final Player ai, final SpellAbility sa, final boolean mandatory) {
        List<ZoneType> origin = new ArrayList<>();
        if (sa.hasParam("Origin")) {
            origin = ZoneType.listValueOf(sa.getParam("Origin"));
        }

        // this works for hidden because the mana is paid first.
        final String type = sa.getParam("ChangeType");
        final boolean uginLabyrinthImprint = "UginLabyrinthImprint".equals(sa.getParam("AILogic"));
        if (!mandatory && type != null && type.contains("X")) {
            ComputerUtilCost.setMaxXValue(sa, ai, sa.isTrigger());
        }

        Iterable<Player> pDefined;
        final TargetRestrictions tgt = sa.getTargetRestrictions();
        if (tgt != null && tgt.canTgtPlayer()) {
            final Player opp = AiAttackController.choosePreferredDefenderPlayer(ai);
            if (sa.isCurse()) {
                if (sa.canTarget(opp)) {
                    sa.getTargets().add(opp);
                } else if (mandatory && sa.canTarget(ai)) {
                    sa.getTargets().add(ai);
                }
            } else {
                if (sa.canTarget(ai)) {
                    sa.getTargets().add(ai);
                } else if (mandatory && sa.canTarget(opp)) {
                    sa.getTargets().add(opp);
                }
            }

            pDefined = sa.getTargets().getTargetPlayers();

            if (Iterables.isEmpty(pDefined)) {
                return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
            }

            if (mandatory) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
        } else {
            if (mandatory) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            pDefined = AbilityUtils.getDefinedPlayers(sa.getHostCard(), sa.getParam("Defined"), sa);
        }

        for (final Player p : pDefined) {
            CardCollectionView list = p.getCardsIn(origin);

            // Computer should "know" his deck
            if (p == ai) {
                list = AbilityUtils.filterListByType(list, sa.getParam("ChangeType"), sa);
                if (uginLabyrinthImprint) {
                    list = CardLists.filter(list, card -> !ComputerUtilAbility.canCastCardNow(ai, card));
                }
            }

            if (list.isEmpty()) {
                return new AiAbilityDecision(0, AiPlayDecision.MissingNeededCards);
            }
        }
        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    // *********** Utility functions for Hidden ********************
    /**
     * <p>
     * basicManaFixing.
     * </p>
     * @param ai
     *
     * @param list
     *            a List<Card> object.
     * @return a {@link forge.game.card.Card} object.
     */
    private static Card basicManaFixing(final Player ai, List<Card> list) { // Search for a Basic Land
        // with a Domain card around, the lands that add basic land types and make the colours the hand needs come first (#13125)
        list = DomainLands.bestFetch(ai, list);
        final CardCollectionView combined = CardCollection.combine(ai.getCardsIn(ZoneType.Battlefield), ai.getCardsIn(ZoneType.Hand));
        final List<String> basics = new ArrayList<>();

        // what types can I go get?
        for (final String name : MagicColor.Constant.BASIC_LANDS) {
            if (!CardLists.getType(list, name).isEmpty()) {
                basics.add(name);
            }
        }

        // check if any SA we wanted to pay for had missing shards
        Set<ManaCostBeingPaid> unpaid = AiCardMemory.getMemorySet(ai, AiCardMemory.MemorySetMana.UNPAID_COSTS);
        Map<String, Integer> basicTypes = Maps.newHashMap();
        if (unpaid != null) {
            for (ManaCostBeingPaid cost : unpaid) {
                for (ManaCostShard shard : cost.getUnpaidShards()) {
                    for (MagicColor.Color col : shard.getColor()) {
                        if (col == MagicColor.Color.COLORLESS) {
                            continue;
                        }
                        basicTypes.merge(col.getBasicLandType(), 1, Integer::sum);
                    }
                }
            }
        }

        // Which basic land is least available from hand and play, that I still
        // have in my deck
        int minSize = Integer.MAX_VALUE;
        String minType = null;

        for (String b : basics) {
            // average between well rounded mana base and shards that were missing
            int num = CardLists.getType(combined, b).size();
            if (!basicTypes.isEmpty()) {
                num /= basicTypes.getOrDefault(b, 0) + 1;
            }
            if (num < minSize) {
                minType = b;
                minSize = num;
            }
        }

        if (minType != null) {
            list = CardLists.getType(list, minType);
        }

        // pick dual lands if available
        if (list.stream().anyMatch(CardPredicates.NONBASIC_LANDS)) {
            list = CardLists.filter(list, CardPredicates.NONBASIC_LANDS);
        }

        return list.get(0);
    }

    /**
     * <p>
     * areAllBasics.
     * </p>
     *
     * @param types
     *            a {@link java.lang.String} object.
     * @return a boolean.
     */
    private static boolean areAllBasics(final String types) {
        for (String ct : types.split(",")) {
            if (!MagicColor.Constant.BASIC_LANDS.contains(ct)) {
                return false;
            }
        }
        return true;
    }

    /** The best card of the list that the AI can cast with the mana of its next turn, a land when it has none in hand. */
    private static Card nearTermPileCard(final Player ai, final CardCollection list) {
        int mana = ComputerUtilMana.getAvailableManaEstimate(ai, false);
        final boolean landInHand = ai.getCardsIn(ZoneType.Hand).anyMatch(CardPredicates.LANDS);
        if (landInHand) {
            mana++;
        }
        final int nearTermMana = mana + 1;
        final CardCollection cheap = CardLists.filter(list, c -> c.getCMC() <= nearTermMana && (!c.isLand() || !landInHand));
        return cheap.isEmpty() ? null : ComputerUtilCard.getBestAI(cheap);
    }

    /**
     * Some logic for picking a creature card from a list.
     * @param list
     * @return Card
     */
    private static Card chooseCreature(final Player ai, CardCollection list) {
        if (ComputerUtil.aiLifeInDanger(ai, false, 0)) {
            // need something AI can cast now
            ComputerUtilCard.sortByEvaluateCreature(list);
            for (Card c : list) {
                if (ComputerUtilMana.hasEnoughManaSourcesToCast(c.getFirstSpellAbility(), ai))
                   return c;
            }
            return null;
        }

        {
            // a creature the AI can cast with its next land is worth more than a bigger one it cannot (Eladamri's Call
            // with four lands in play fetches the 4-drop, not Avacyn); with mana for everything the best one still wins
            int manaSources = ComputerUtilMana.getAvailableManaEstimate(ai, false);
            if (CardLists.count(ai.getCardsIn(ZoneType.Hand), CardPredicates.LANDS_PRODUCING_MANA) > 0) {
                manaSources++;
            }
            final int nearTermMana = manaSources + 1;
            CardCollection nearTerm = CardLists.filter(list, c -> c.getCMC() <= nearTermMana);
            if (!nearTerm.isEmpty()) {
                return ComputerUtilCard.getBestCreatureAI(nearTerm);
            }
        }

        // not urgent, get the largest creature possible
        // TODO checkETBEffects
        return ComputerUtilCard.getBestCreatureAI(list);
    }

    // *************************************************************************************
    // **************** Known Origin (Battlefield/Graveyard/Exile) *************************
    // ******* Known origin cards are chosen during casting of the spell (target) **********
    // *************************************************************************************

    /**
     * <p>
     * changeKnownOriginCanPlayAI.
     * </p>
     *
     * @param sa
     *            a {@link forge.game.spellability.SpellAbility} object.
     * @return a boolean.
     */
    /** The target comes back with -1/-1 counters that take all its toughness (Persist on a 1/1). */
    private static boolean diesToItsOwnMinusCounters(final SpellAbility sa) {
        if (!"M1M1".equals(sa.getParam("WithCountersType"))) {
            return false;
        }
        final int amount = AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParamOrDefault("WithCountersAmount", "1"), sa);
        for (final Card c : sa.getTargets().getTargetCards()) {
            if (c.getNetToughness() - amount <= 0 && !c.hasKeyword(Keyword.PERSIST) && !c.hasKeyword(Keyword.UNDYING)) {
                return true;
            }
        }
        return false;
    }

    /**
     * A spell that returns a creature card with -1/-1 counters (Persist) when every creature card it could return dies to
     * them: there is nothing worth the spell, however the rollouts like the enter-the-battlefield trigger (#4122).
     */
    public static boolean onlyReturnsCreaturesThatDie(final Player ai, final SpellAbility sa) {
        if (sa == null || sa.getApi() != ApiType.ChangeZone || !"M1M1".equals(sa.getParam("WithCountersType"))
                || !"Battlefield".equals(sa.getParam("Destination")) || !sa.usesTargeting()) {
            return false;
        }
        final int amount = AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParamOrDefault("WithCountersAmount", "1"), sa);
        boolean any = false;
        for (final Card c : ai.getGame().getCardsIn(ZoneType.Graveyard)) {
            if (!sa.canTarget(c)) {
                continue;
            }
            any = true;
            if (c.getNetToughness() - amount > 0 || c.hasKeyword(Keyword.PERSIST) || c.hasKeyword(Keyword.UNDYING)) {
                return false;
            }
        }
        return any;
    }

    /** A creature that could block one of the attackers being declared at its defender, exiled until the end step. */
    private static boolean takesABlockerOutOfTheWay(final Player ai, final Card c, final PredictedAttack prediction) {
        if (prediction != null) {
            // as below, only the creatures of the player that is attacked block (and a teammate under shared team turns)
            return c.isCreature() && c.getController().sharesTeamWith(prediction.defendingPlayer())
                    && prediction.attackers().stream().anyMatch(attacker -> CombatUtil.canBlock(attacker, c));
        }
        final PhaseHandler ph = ai.getGame().getPhaseHandler();
        final Combat combat = ph.getCombat();
        if (!c.isCreature() || combat == null || !ph.is(PhaseType.COMBAT_DECLARE_ATTACKERS, ai)) {
            return false;
        }
        for (final Card attacker : combat.getAttackers()) {
            // in multiplayer only the creatures of the player that is attacked block (planeswalker and battle defenders
            // are found through their controller), and under shared team turns (Two-Headed Giant, CR 805.10d) the teammates
            final GameEntity defender = combat.getDefenderByAttacker(attacker);
            final Player defendingPlayer = combat.getDefenderPlayerByAttacker(attacker);
            if (defender != null && c.getController().sharesTeamWith(defendingPlayer) && CombatUtil.canBlock(attacker, c)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether every spell this returns to hand is the card of an opponent who can cast it again right away: the card goes back
     * to its owner's hand, whoever cast it, and from there is paid with the mana (colors and cost changes included) that is
     * still untapped now. Reprieve on a Noble Hierarch with plenty of Forests open only costs the player a little mana; against
     * Counterspell with two Forests it counters.
     */
    private static boolean targetsSpellItsOwnerCanRecast(final SpellAbility sa) {
        final Player ai = sa.getActivatingPlayer();
        final List<SpellAbility> spells = new ArrayList<>();
        for (final SpellAbility spell : sa.getTargets().getTargetSpells()) {
            spells.add(spell);
        }
        for (final Card card : sa.getTargets().getTargetCards()) {
            final SpellAbility spell = ai.getGame().getStack().getSpellMatchingHost(card);
            if (spell != null) {
                spells.add(spell);
            }
        }
        if (spells.isEmpty()) {
            return false;
        }
        for (final SpellAbility spell : spells) {
            final Card card = spell.getHostCard();
            if (card == null || spell.isCopied()) {
                return false; // a copy is gone for good when it is returned
            }
            final Player owner = card.getOwner(); // not necessarily the one who cast it (cast from exile with Gonti)
            if (!owner.isOpponentOf(ai) || !canCastAgain(card, owner)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether the owner could cast the card once it is back in hand. Judged on a copy placed there, as GameActionUtil does for
     * an alternate host: the owner controls it, and what applies to cards in that hand applies to it (Omniscience). The spell on
     * the stack is left as it is.
     */
    private static boolean canCastAgain(final Card card, final Player owner) {
        final Game game = owner.getGame();
        game.getTracker().freeze(); // this check should not update the view
        try {
            final Card returned = CardCopyService.getLKICopy(card);
            returned.setController(owner, 0);
            returned.setLastKnownZone(owner.getZone(ZoneType.Hand));
            // "can't cast spells from anywhere other than their hands" must not see where it was cast from this time
            returned.setCastFrom(owner.getZone(ZoneType.Hand));
            returned.setCastSA(null);
            returned.clearStaticChangedCardKeywords(false);
            game.getAction().checkStaticAbilities(false, Sets.newHashSet(returned), new CardCollection(returned));
            return hasCastableSpell(returned, owner);
        } finally {
            game.getAction().checkStaticAbilities(false);
            game.getTracker().clearDelayed();
            game.getTracker().unfreeze();
        }
    }

    /**
     * Whether any way of casting the card in hand is available: its spells, their alternative costs (Force of Will by exiling a
     * blue card) and permissions to cast them. Card#getAllPossibleAbilities does not fit here, as the timing to check is the one
     * after the card has come back.
     */
    private static boolean hasCastableSpell(final Card card, final Player caster) {
        for (final SpellAbility spell : card.getSpellAbilities()) {
            final ZoneType zone = spell.getRestrictions().getZone();
            if (!spell.isSpell() || (zone != null && zone != ZoneType.Hand)) {
                continue;
            }
            spell.setActivatingPlayer(caster);
            spell.resetTargets(); // those of the spell on the stack say nothing about what casting it again costs
            final List<SpellAbility> options = Lists.newArrayList(spell);
            // this also checks the conditions of the alternative cost (the Swamp of Snuff Out)
            options.addAll(GameActionUtil.getAlternativeCosts(spell, caster, false));
            for (final SpellAbility option : options) {
                for (final SpellAbility recast : withAdditionalCostChoices(option)) {
                    recast.setActivatingPlayer(caster);
                    if (recast.isSpell() && canCastWith(recast, card, caster)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * One ability per choice of an "as an additional cost, X or Y" spell, otherwise the ability itself.
     * GameActionUtil#getAdditionalCostSpell drops every choice here, because the card is not in a zone it can be cast from.
     */
    private static List<SpellAbility> withAdditionalCostChoices(final SpellAbility sa) {
        final List<SpellAbility> choices = new ArrayList<>();
        for (final KeywordInterface inst : sa.getHostCard().getKeywords()) {
            final String keyword = inst.getOriginal();
            if (keyword.startsWith("AlternateAdditionalCost")) {
                for (final String cost : keyword.split(":", 2)[1].split(":")) {
                    final SpellAbility copy = sa.copy();
                    copy.getPayCosts().add(new Cost(cost, false));
                    choices.add(copy);
                }
            }
        }
        return choices.isEmpty() ? List.of(sa) : choices;
    }

    /**
     * The whole of casting the returned card with this ability: its timing (once the stack is empty again, which is when it
     * comes back), who may activate it, its own restrictions, effects that prohibit casting it (Abeyance, Rule of Law), and the
     * full cost (the sacrifice of Culling the Weak, not just its mana).
     */
    private static boolean canCastWith(final SpellAbility recast, final Card card, final Player caster) {
        final PhaseHandler ph = caster.getGame().getPhaseHandler();
        final boolean sorceryTiming = ph.isPlayerTurn(caster) && ph.getPhase().isMain();
        if (!sorceryTiming && !recast.withFlash(card, caster)) {
            return false;
        }
        // a spell without a mana cost cannot be cast for it (Ancestral Vision)
        final Cost cost = recast.getPayCosts();
        if (cost.hasManaCost() && cost.getCostMana().getMana().isNoCost()) {
            return false;
        }
        return recast.getRestrictions().checkActivatorRestrictions(card, recast)
                && recast.getRestrictions().checkTimingRestrictions(card, recast)
                && recast.getRestrictions().checkOtherRestrictions(card, recast, caster)
                && isAllowedOnceReturned(recast, card, caster, sorceryTiming)
                && ComputerUtilCost.canPayCost(recast, caster, false);
    }

    /**
     * SpellAbility#checkRestrictions, except for "only any time they could cast a sorcery" (Teferi): that is judged with the
     * stack as it is now, never empty here, so at sorcery timing it does not stand in the way of casting the card again.
     */
    private static boolean isAllowedOnceReturned(final SpellAbility recast, final Card card, final Player caster,
            final boolean sorceryTiming) {
        if (recast.checkRestrictions(card, caster)) {
            return true;
        }
        if (!sorceryTiming) {
            return false;
        }
        final CardCollection sources = new CardCollection(caster.getGame().getCardsIn(ZoneType.STATIC_ABILITIES_SOURCE_ZONES));
        sources.add(card);
        for (final Card source : sources) {
            for (final StaticAbility st : source.getStaticAbilities()) {
                if (!st.hasParam("OnlySorcerySpeed") && st.checkConditions(StaticAbilityMode.CantBeCast)
                        && StaticAbilityCantBeCast.applyCantBeCastAbility(st, recast, card, caster)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static AiAbilityDecision knownOriginCanPlayAI(final Player ai, final SpellAbility sa) {
        // Retrieve either this card, or target Cards in Graveyard

        final List<ZoneType> origin = Lists.newArrayList();
        if (sa.hasParam("Origin")) {
            origin.addAll(ZoneType.listValueOf(sa.getParam("Origin")));
        } else if (sa.hasParam("TgtZone")) {
            origin.addAll(ZoneType.listValueOf(sa.getParam("TgtZone")));
        }

        final ZoneType destination = ZoneType.smartValueOf(sa.getParam("Destination"));

        if (sa.usesTargeting()) {
            if (!isPreferredTarget(ai, sa, false, false)) {
                return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
            }
            if (origin.contains(ZoneType.Stack) && destination == ZoneType.Hand && targetsSpellItsOwnerCanRecast(sa)) {
                // Reprieve on a Noble Hierarch with plenty of lands open only costs the player a little mana (#13103)
                sa.resetTargets();
                return new AiAbilityDecision(0, AiPlayDecision.WouldBeRecast);
            }
            if (ComputerUtilAbility.hasUnpromisedGiftReturn(sa)) {
                for (final Card target : sa.getTargets().getTargetCards()) {
                    if (target.getOwner() != null && target.getOwner().isOpponentOf(ai)) {
                        // Do not spend mana on the mode that gives the opponent's creature back larger.
                        sa.resetTargets();
                        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                    }
                }
            }
            if (destination == ZoneType.Battlefield && diesToItsOwnMinusCounters(sa)) {
                // Persist on a 1/1: it comes back with a -1/-1 counter and is gone again (#4122)
                sa.resetTargets();
                return new AiAbilityDecision(0, AiPlayDecision.WouldBecomeZeroToughnessCreature);
            }
        } else {
            // non-targeted retrieval
            final List<Card> retrieval = sa.knownDetermineDefined(sa.getParam("Defined"));

            if (retrieval == null || retrieval.isEmpty()) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }

            // return this card from graveyard: cards like Hammer of Bogardan
            // in general this is cool, but we should add some type of restrictions

            // return this card from battlefield: cards like Blinking Spirit
            // in general this should only be used to protect from Imminent Harm
            // (dying or losing control of)
            if (origin.contains(ZoneType.Battlefield)) {
                if (ai.getGame().getStack().isEmpty()) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }

                final AbilitySub abSub = sa.getSubAbility();
                ApiType subApi = null;
                if (abSub != null) {
                    subApi = abSub.getApi();
                }

                // only use blink or bounce effects
                if (!(destination.equals(ZoneType.Exile)
                        && (subApi == ApiType.DelayedTrigger || subApi == ApiType.ChangeZone || "DelayedBlink".equals(sa.getParam("AILogic"))))
                        && !destination.equals(ZoneType.Hand)) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }

                final List<GameObject> objects = ComputerUtil.predictThreatenedObjects(ai, sa);
                boolean contains = false;
                for (final Card c : retrieval) {
                    if (objects.contains(c)) {
                        contains = true;
                        break;
                    }
                }
                if (!contains) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                // Combo-aware AI, piece 2 (spec 2026-10-29-combo-aware-ai-loops-design.md section 9, fixed by the final
                // review's round 1, scoped by its compliance review's round 1): for a deck holding the flicker loop
                // line, a save is refused while no opponent's item targets the card as the object it is now, if it
                // returns the card to the battlefield at once or an item still targets the card as it was
                // (LoopDriver.refusesBlink). The reading above compares card ids, which a blink keeps, so Palinchron,
                // whose untap pays for the next flicker, was flickered without end. Inert, so stock, for every other
                // deck. Draws nothing
                if (LoopDriver.refusesBlink(ai, sa, retrieval)) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            }

            if (destination == ZoneType.Battlefield) {
                if (ComputerUtil.isETBprevented(retrieval.get(0))) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }

                for (final Card c : retrieval) {
                    if (ComputerUtilCard.wouldDieToStaticPT(c)) {
                        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                    }
                }
                // predict Legendary cards already present
                boolean nothingWillReturn = true;
                for (final Card c : retrieval) {
                    final boolean isCraftSa = sa.isCraft() && sa.getHostCard().equals(c);
                    if (isCraftSa || (!(!c.ignoreLegendRule() && ai.isCardInPlay(c.getName())))) {
                        nothingWillReturn = false;
                        break;
                    }
                }
                if (nothingWillReturn) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            }
        }

        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    /*
     * (non-Javadoc)
     *
     * @see
     * forge.ai.SpellAbilityAi#checkPhaseRestrictions(forge.game.player.Player,
     * forge.game.spellability.SpellAbility, forge.game.phase.PhaseHandler)
     */
    @Override
    protected boolean checkPhaseRestrictions(Player ai, SpellAbility sa, PhaseHandler ph) {
        String aiLogic = sa.getParamOrDefault("AILogic", "");

        if (aiLogic.equals("SurvivalOfTheFittest")) {
            return ph.isPlayerNextTurn(ai) && ph.is(PhaseType.END_OF_TURN);
        } else if (aiLogic.equals("Main1") && ph.is(PhaseType.MAIN1, ai)) {
            return true;
        } else if (aiLogic.equals("BeforeCombat")) {
            return !ai.getGame().getPhaseHandler().getPhase().isAfter(PhaseType.COMBAT_BEGIN);
        } else if (aiLogic.equals("HuaTuo")) {
            // Hua Tuo's window (own turn, upkeep..begin combat) lies wholly
            // before MAIN2, where the Graveyard->Library veto below always
            // refuses; our own upkeep is the one moment the pick replaces
            // this turn's draw (SpecialCardAi.HuaTuo).
            return ph.is(PhaseType.UPKEEP, ai);
        }

        if (sa.isHidden()) {
            return true;
        }

        final List<ZoneType> origin = Lists.newArrayList();
        if (sa.hasParam("Origin")) {
            origin.addAll(ZoneType.listValueOf(sa.getParam("Origin")));
        } else if (sa.hasParam("TgtZone")) {
            origin.addAll(ZoneType.listValueOf(sa.getParam("TgtZone")));
        }

        final ZoneType destination = ZoneType.smartValueOf(sa.getParam("Destination"));

        // don't return something to your hand if your hand is full of good stuff
        if (destination.equals(ZoneType.Hand) && origin.contains(ZoneType.Graveyard)) {
            final int handSize = ai.getCardsIn(ZoneType.Hand).size();
            if (ph.getPhase().isBefore(PhaseType.MAIN1)) {
                return false;
            }
            if (ph.getPhase().isBefore(PhaseType.MAIN2) && handSize > 1) {
                return false;
            }
            if (ph.isPlayerTurn(ai) && handSize >= ai.getMaxHandSize()) {
                return false;
            }
        }

        //don't unearth after attacking is possible
        if (sa.isKeyword(Keyword.UNEARTH) && ph.getPhase().isAfter(PhaseType.COMBAT_DECLARE_ATTACKERS)) {
            return false;
        }

        if (destination.equals(ZoneType.Library) && origin.contains(ZoneType.Graveyard)) {
            if (ph.getPhase().isBefore(PhaseType.MAIN2)) {
                return false;
            }
            if (ComputerUtil.waitForBlocking(sa)) {
                return false;
            }
        }

        return super.checkPhaseRestrictions(ai, sa, ph);
    }

    /**
     * <p>
     * changeKnownOriginPlayDrawbackAI.
     * </p>
     *
     * @param sa
     *            a {@link forge.game.spellability.SpellAbility} object.
     * @return a boolean.
     */
    private static AiAbilityDecision knownOriginPlayDrawbackAI(final Player aiPlayer, final SpellAbility sa) {
        if ("MimicVat".equals(sa.getParam("AILogic"))) {
            if (SpecialCardAi.MimicVat.considerExile(aiPlayer, sa)) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        if (!sa.usesTargeting()) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }

        if (!isPreferredTarget(aiPlayer, sa, false, true)) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
        // if we are here, we have a target
        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    public static boolean hasEnabledEtbTrigger(final Player ai, final Card card) {
        if (!card.hasETBTrigger(false)) {
            return false;
        }
        final Map<AbilityKey, Object> runParams = AbilityKey.mapFromCard(card);
        runParams.put(AbilityKey.Destination, ZoneType.Battlefield.name());
        for (final Trigger trigger : card.getTriggers()) {
            if (trigger.getMode() != TriggerType.ChangesZone
                    || !ZoneType.Battlefield.toString().equals(trigger.getParam("Destination"))) {
                continue;
            }
            if (!StaticAbilityDisableTriggers.disabled(ai.getGame(), trigger, runParams)) {
                return true;
            }
        }
        return false;
    }

    /**
     * <p>
     * changeKnownPreferredTarget.
     * </p>
     *
     * @param sa
     *            a {@link forge.game.spellability.SpellAbility} object.
     * @param mandatory
     *            a boolean.
     * @return a boolean.
     */
    private static boolean isPreferredTarget(final Player ai, final SpellAbility sa, final boolean mandatory, boolean immediately) {
        return isPreferredTarget(ai, sa, mandatory, immediately, null);
    }

    /** An attack that is only being considered: these creatures attacking this player, or its planeswalkers and battles. */
    private record PredictedAttack(CardCollectionView attackers, Player defendingPlayer) {
    }

    /**
     * What the AI would target with an attack trigger if these creatures attacked, chosen by the same code that chooses when the
     * trigger is put on the stack, including its preference for its own permanents or a non-creature. Works on a copy of the
     * ability. Empty when the choice cannot be known beforehand.
     */
    public static CardCollection predictAttackTriggerTargets(final Player ai, final SpellAbility sa,
            final CardCollectionView attackers, final Player defendingPlayer) {
        // these are targeted by other code, or by someone else
        if (sa.isHidden() || sa.hasParam("AILogic") || sa.hasParam("TargetingPlayer") || sa.hasParam("TargetsAtRandom")
                || "X".equals(sa.getTargetRestrictions().getMinTargets())) {
            return new CardCollection();
        }
        final SpellAbility copy = sa.copy(ai);
        copy.setTrigger(sa.getRootAbility().getTrigger());
        if (!isPreferredTarget(ai, copy, false, true, new PredictedAttack(attackers, defendingPlayer))) {
            return new CardCollection();
        }
        return new CardCollection(copy.getTargets().getTargetCards());
    }

    /** @param prediction null for a real choice; otherwise only a prediction, which must leave no trace in the AI's memory */
    private static boolean isPreferredTarget(final Player ai, final SpellAbility sa, final boolean mandatory, boolean immediately,
            final PredictedAttack prediction) {
        final Card source = sa.getHostCard();
        final List<ZoneType> origin = Lists.newArrayList();
        if (sa.hasParam("Origin")) {
            origin.addAll(ZoneType.listValueOf(sa.getParam("Origin")));
        } else if (sa.hasParam("TgtZone")) {
            origin.addAll(ZoneType.listValueOf(sa.getParam("TgtZone")));
        }

        if (origin.contains(ZoneType.Stack) && doExileSpellLogic(ai, sa, mandatory)) {
            return true;
        }

        final ZoneType destination = ZoneType.smartValueOf(sa.getParam("Destination"));
        final Game game = ai.getGame();

        final AbilitySub abSub = sa.getSubAbility();
        ApiType subApi = null;
        String subAffected = "";
        if (abSub != null) {
            subApi = abSub.getApi();
            if (abSub.hasParam("Defined")) {
                subAffected = abSub.getParam("Defined");
            }
        }

        sa.resetTargets();
        // X controls the minimum targets
        if ("X".equals(sa.getTargetRestrictions().getMinTargets()) && sa.getSVar("X").equals("Count$xPaid")) {
            ComputerUtilCost.setMaxXValue(sa, ai, sa.isTrigger());
        }
        CardCollection list = CardLists.getTargetableCards(game.getCardsIn(origin), sa);

        list = ComputerUtil.filterAITgts(sa, ai, list, true);

        if (source.isInZone(ZoneType.Hand)) {
            list = CardLists.filter(list, CardPredicates.nameNotEquals(source.getName())); // Don't get the same card back.
        }
        if (sa.isSpell()) {
            list.remove(source); // spells can't target their own source, because it's actually in the stack zone
        }

        if (sa.hasParam("AttachedTo")) {
            list = CardLists.filter(list, c -> {
                for (Card card : game.getCardsIn(ZoneType.Battlefield)) {
                    if (card.isValid(sa.getParam("AttachedTo"), ai, c, sa)) {
                        return true;
                    }
                }
                return false;
            });
        }
        if (sa.hasParam("AttachAfter")) {
            list = CardLists.filter(list, c -> {
                for (Card card : game.getCardsIn(ZoneType.Battlefield)) {
                    if (card.isValid(sa.getParam("AttachAfter"), ai, c, sa)) {
                        return true;
                    }
                }
                return false;
            });
        }

        if (list.size() < sa.getMinTargets()) {
            return false;
        }

        immediately = immediately || ComputerUtil.playImmediately(ai, sa);

        if (list.isEmpty() && immediately && sa.getMaxTargets() == 0) {
            return true;
        }

        // Narrow down the list:
        if (origin.contains(ZoneType.Battlefield)) {
            if ("Polymorph".equals(sa.getParam("AILogic"))) {
                list = CardLists.getTargetableCards(ai.getCardsIn(ZoneType.Battlefield), sa);
                if (list.isEmpty()) {
                    return false;
                }
                Card worst = ComputerUtilCard.getWorstAI(list);
                if (worst.isCreature() && ComputerUtilCard.evaluateCreature(worst) >= 200) {
                    return false;
                }
                if (!worst.isCreature() && worst.getCMC() > 1) {
                    return false;
                }
                sa.getTargets().add(worst);
                return true;
            }

            // "exile any number of creatures, return them later" (Morningtide's Light): an opposing token never comes
            // back, so for the tokens this is mass removal, good at any time
            if (destination == ZoneType.Exile && subApi == ApiType.DelayedTrigger && sa.getMaxTargets() > 1
                    && !sa.hasParam("AITgtOwnCards") && (mandatory || game.getStack().isEmpty())
                    && targetOpposingTokens(ai, sa, list, mandatory)) {
                return true;
            }

            // Combat bouncing
            if (sa.getMinTargets() <= 1) {
                if (game.getPhaseHandler().is(PhaseType.COMBAT_DECLARE_BLOCKERS)) {
                    Combat currCombat = game.getCombat();
                    CardCollection attackers = currCombat.getAttackers();
                    ComputerUtilCard.sortByEvaluateCreature(attackers);
                    for (Card attacker : attackers) {
                        CardCollection blockers = currCombat.getBlockers(attacker);
                        // Save my attacker by bouncing a blocker
                        if (attacker.getController().equals(ai) && attacker.getShieldCount() == 0
                                && ComputerUtilCombat.attackerWouldBeDestroyed(ai, attacker, currCombat)
                                && !currCombat.getBlockers(attacker).isEmpty()) {
                            ComputerUtilCard.sortByEvaluateCreature(blockers);
                            Combat combat = new Combat(ai);
                            combat.addAttacker(attacker, ai.getWeakestOpponent());
                            for (Card blocker : blockers) {
                                combat.addBlocker(attacker, blocker);
                            }
                            for (Card blocker : blockers) {
                                combat.removeFromCombat(blocker);
                                if (!ComputerUtilCombat.attackerWouldBeDestroyed(ai, attacker, combat) && sa.canTarget(blocker)) {
                                    sa.getTargets().add(blocker);
                                    return true;
                                } else {
                                    combat.addBlocker(attacker, blocker);
                                }
                            }
                        }
                        // Save my blocker by bouncing the attacker (cannot handle blocking multiple attackers)
                        if (attacker.getController().isOpponentOf(ai) && !blockers.isEmpty()) {
                            for (Card blocker : blockers) {
                                if (ComputerUtilCombat.blockerWouldBeDestroyed(ai, blocker, currCombat) && sa.canTarget(attacker)) {
                                    sa.getTargets().add(attacker);
                                    return true;
                                }
                            }
                        }
                    }
                }
            }

            // if it's blink or bounce, try to save my about to die stuff
            final boolean blink = (destination.equals(ZoneType.Exile) && (subApi == ApiType.DelayedTrigger
                    || "DelayedBlink".equals(sa.getParam("AILogic")) || (subApi == ApiType.ChangeZone && subAffected.equals("Remembered"))));
            if ((destination.equals(ZoneType.Hand) || blink) && sa.getMinTargets() <= 1) {
                // save my about to die stuff
                Card tobounce = canBouncePermanent(ai, sa, list);
                if (tobounce != null) {
                    if ("BounceOnce".equals(sa.getParam("AILogic")) && isBouncedThisTurn(ai, tobounce)) {
                        return false;
                    }

                    sa.getTargets().add(tobounce);

                    boolean saheeliFelidarCombo = ComputerUtilAbility.getAbilitySourceName(sa).equals("Felidar Guardian")
                            && tobounce.getName().equals("Saheeli Rai")
                            && CardLists.filter(ai.getCardsIn(ZoneType.Battlefield), CardPredicates.nameEquals("Felidar Guardian")).size() <
                            CardLists.filter(ai.getOpponents().getCardsIn(ZoneType.Battlefield), CardPredicates.CREATURES).size() + ai.getOpponentsGreatestLifeTotal() + 10;

                    // remember that the card was bounced already unless it's a special combo case
                    if (!saheeliFelidarCombo && prediction == null) {
                        rememberBouncedThisTurn(ai, tobounce);
                    }

                    return true;
                }
                // Displacer Kitten (dead-card batch 4, row 64): our own Neera, Wild Mage whose
                // once-each-turn trigger is spent returns as a new object with it fresh; taken after
                // the save above and ahead of the ETB pick below. Draws nothing; null keeps the stock.
                if (blink && SpecialCardAi.DisplacerKitten.LOGIC.equals(sa.getParam("AILogic"))) {
                    final Card reset = SpecialCardAi.DisplacerKitten.resetTarget(ai, sa, list);
                    if (reset != null) {
                        sa.getTargets().add(reset);
                        return true;
                    }
                }
                // blink logic: get my own permanents back or blink permanents with ETB effects
                if (blink) {
                    CardCollection blinkTargets = CardLists.filter(list, c -> !c.isToken() && c.getOwner().equals(ai) && (c.getController().isOpponentOf(ai) || hasEnabledEtbTrigger(ai, c)));
                    if (!blinkTargets.isEmpty()) {
                        CardCollection opponentBlinkTargets = CardLists.filterControlledBy(blinkTargets, ai.getOpponents());
                        // prefer post-combat unless targeting opponent's stuff or part of another ability
                        if (immediately || sa.getParent() != null || sa.isTrigger() || !opponentBlinkTargets.isEmpty() || !game.getPhaseHandler().getPhase().isBefore(PhaseType.MAIN2)) {
                            while (!blinkTargets.isEmpty() && sa.canAddMoreTarget()) {
                                Card choice;
                                // first prefer targeting opponents stuff
                                if (opponentBlinkTargets.isEmpty()) {
                                    choice = ComputerUtilCard.getBestAI(blinkTargets);
                                } else {
                                    choice = ComputerUtilCard.getBestAI(opponentBlinkTargets);
                                    opponentBlinkTargets.remove(choice);
                                }
                                sa.getTargets().add(choice);
                                blinkTargets.remove(choice);
                            }
                            return true;
                        }
                    }
                }
                // bounce opponent's stuff
                list = CardLists.filterControlledBy(list, ai.getOpponents());
                if (!CardLists.getNotType(list, "Land").isEmpty()) {
                    // When bouncing opponents stuff other than lands, don't bounce cards with CMC 0
                    list = CardLists.filter(list, c -> {
                        for (Card aura : c.getEnchantedBy()) {
                            return aura.getController().isOpponentOf(ai);
                        }
                        if (blink) {
                            // a token never comes back; any other creature that could block comes back at the end step, which is
                            // all of the attack it has to be out of the way for (Phelia, #13090)
                            return c.isToken() || takesABlockerOutOfTheWay(ai, c, prediction);
                        }
                        return c.isToken() || c.getCMC() > 0;
                    });
                }
            }

        } else if (origin.contains(ZoneType.Graveyard)) {
            if (destination.equals(ZoneType.Battlefield)) {
                // don't return creatures that would die right away to static effects
                // (e.g. Karmic Guide returning itself under Elesh Norn, Grand Cenobite would loop)
                // TODO If AI thinks it's about to lose it could try to force a Draw this way
                list = CardLists.filter(list, c -> !ComputerUtilCard.wouldDieToStaticPT(c));
                if (SpecialCardAi.Reanimate.handles(sa)) {
                    // Reanimate's controller loses the target's mana value in life, which
                    // LifeLoseAi.chkDrawback reads as 0 until the resolution remembers the card:
                    // keep only the targets the AI can afford (SpecialCardAi.Reanimate). Every other
                    // card keeps this list as it is.
                    list = SpecialCardAi.Reanimate.affordableTargets(ai, list);
                }
            }
            if (destination.equals(ZoneType.Exile) || destination.equals(ZoneType.Library)) {
                // Don't use these abilities before main 2 if possible
                if (!immediately && game.getPhaseHandler().getPhase().isBefore(PhaseType.MAIN2)
                        && !sa.hasParam("ActivationPhases") && !ComputerUtil.castSpellInMain1(ai, sa)) {
                    return false;
                }
                if (!immediately && (!game.getPhaseHandler().isPlayerNextTurn(ai)
                            || game.getPhaseHandler().getPhase().isBefore(PhaseType.END_OF_TURN))
                        && !sa.hasParam("PlayerTurn") && !isSorcerySpeed(sa, ai)
                        && !ComputerUtil.activateForCost(sa, ai)) {
                    return false;
                }
            } else if (destination.equals(ZoneType.Hand)) {
                // only retrieve cards from computer graveyard
                list = CardLists.filterControlledBy(list, ai);
            } else if (sa.hasParam("AttachedTo")) {
                list = CardLists.filter(list, c -> {
                    // only use good auras
                    return !c.isAura() || "Pump".equals(c.getSVar("AttachAILogic"));
                });
            }
        }

        // blink human targets only during combat
        if (origin.contains(ZoneType.Battlefield)
                && destination.equals(ZoneType.Exile)
                && (subApi == ApiType.DelayedTrigger || (subApi == ApiType.ChangeZone  && subAffected.equals("Remembered")))
                && !(game.getPhaseHandler().is(PhaseType.COMBAT_DECLARE_ATTACKERS) || sa.isAbility())) {
            return false;
        }

        // Exile and bounce opponents stuff
        if (destination.equals(ZoneType.Exile) || origin.contains(ZoneType.Battlefield)) {
            // don't rush bouncing stuff when not going to attack
            if (!immediately && game.getPhaseHandler().getPhase().isBefore(PhaseType.MAIN2)
                    && game.getPhaseHandler().isPlayerTurn(ai)
                    && ai.getCreaturesInPlay().isEmpty()) {
                return false;
            }

            if (!sa.hasParam("AITgtOwnCards")) {
                list = CardLists.filterControlledBy(list, ai.getOpponents());
                list = CardLists.filter(list, c -> {
                    for (Card aura : c.getEnchantedBy()) {
                        if (c.getOwner().isOpponentOf(ai) && aura.getController().equals(ai)) {
                            return false;
                        }
                    }
                    return true;
                });
                if (origin.contains(ZoneType.Battlefield)) {
                    list = ComputerUtil.filterCreaturesThatWillDieThisTurn(ai, list);
                }
                if (origin.contains(ZoneType.Battlefield) && destination.equals(ZoneType.Hand)) {
                    // a bounce is tempo: not for the creature that gives them a second trigger, or comes back with flash
                    // (a bounce that is forced takes the best of what is left, whatever it is)
                    final CardCollection worth = CardLists.filter(list, c -> BounceValue.worthBouncing(ai, c));
                    if (!mandatory || !worth.isEmpty()) {
                        list = worth;
                    }
                }
            }

            // See if maybe there's a special priority applicable for this, in case the opponent
            // has dangerous unblockables in play
            if (!sa.isTrigger() && origin.contains(ZoneType.Battlefield)) {
                list = ComputerUtilCard.withoutHarmlessCreatures(ai, list); // exile or bounce of a creature that cannot do anything is a waste
            }
            if (CardLists.getNotType(list, "Creature").isEmpty()) {
                list = ComputerUtilCard.prioritizeCreaturesWorthRemovingNow(ai, list, false);
            }
        }

        // Only care about combatants during combat
        if (game.getPhaseHandler().inCombat() && origin.contains(ZoneType.Battlefield)) {
            CardCollection newList = CardLists.getValidCards(list, "Card.attacking,Card.blocking", null, null, null);
            if (!newList.isEmpty() || !sa.isTrigger()) {
                list = newList;
            }
        }

        boolean doWithoutTarget = sa.isPwAbility() && sa.usesTargeting()
                && sa.getMinTargets() == 0
                && sa.getPayCosts().hasSpecificCostType(CostPutCounter.class);

        if (list.isEmpty() && !doWithoutTarget) {
            return false;
        }

        // Check if the opponent can save a creature from bounce/blink/whatever by paying
        // the Unless cost (for example, Erratic Portal)
        list.removeAll(getSafeTargetsIfUnlessCostPaid(ai, sa, list));

        // X was sized against every legal target, but the list has since been narrowed to the ones
        // the AI actually wants - usually just the opponents' permanents. Bring X down to match
        // before the check below, otherwise controlling a single targetable permanent of its own is
        // enough to make the AI refuse a spell it would happily cast for less.
        if (!mandatory && "X".equals(sa.getTargetRestrictions().getMinTargets())
                && "Count$xPaid".equals(sa.getSVar("X"))
                && sa.getXManaCostPaid() != null && sa.getXManaCostPaid() > list.size()) {
            sa.setXManaCostPaid(list.size());
        }

        if (!mandatory && list.size() < sa.getMinTargets()) {
            return false;
        }

        while (sa.canAddMoreTarget()) {
            Card choice = null;

            if (!list.isEmpty()) {
                if (destination.equals(ZoneType.Battlefield) || origin.contains(ZoneType.Battlefield)) {
                    CardCollection originalList = new CardCollection(list);
                    boolean mustTargetFiltered = StaticAbilityMustTarget.filterMustTargetCards(ai, list, sa);

                    choice = origin.contains(ZoneType.Battlefield)
                            ? ComputerUtilCard.getBestRemovalTargetAI(ai, list)
                            : ComputerUtilCard.getMostExpensivePermanentAI(list);
                    if (choice.isCreature() && origin.contains(ZoneType.Graveyard)) {
                        // Karmic Guide can chain another creature
                        for (Card c : list) {
                            if ("Karmic Guide".equals(c.getName())) {
                                choice = c;
                                break;
                            }
                        }
                    }

                    //option to hold removal instead only applies for single targeted removal
                    if (!immediately && sa.getMaxTargets() == 1
                            && !ComputerUtilCard.useRemovalNow(sa, choice, 0, destination)) {
                        return false;
                    }

                    // Restore original list for next loop if filtered by MustTarget requirement
                    if (mustTargetFiltered) {
                        list = originalList;
                    }
                } else if (destination.equals(ZoneType.Hand) || destination.equals(ZoneType.Library)) {
                    List<Card> nonLands = CardLists.getNotType(list, "Land");
                    // Prefer to pull a creature, generally more useful for AI.
                    choice = chooseCreature(ai, CardLists.filter(nonLands, CardPredicates.CREATURES));
                    if (choice == null) { // Could not find a creature.
                        if (ai.getLife() <= 5) { // Desperate?
                            // Get something AI can cast soon.
                            CardLists.sortByCmcDesc(nonLands);
                            for (Card potentialCard : nonLands) {
                               if (ComputerUtilMana.hasEnoughManaSourcesToCast(potentialCard.getFirstSpellAbility(), ai)) {
                                   choice = potentialCard;
                                   break;
                               }
                            }
                        } else {
                            // Get the best card in there.
                            choice = ComputerUtilCard.getBestAI(nonLands);
                        }
                    }
                    if (choice == null) {
                        // No creatures or spells?
                        CardLists.shuffle(list);
                        choice = list.get(0);
                    }
                } else {
                    choice = ComputerUtilCard.getBestAI(list);
                }
            }
            if (choice == null) { // can't find anything left
                if (sa.getTargets().isEmpty() || !sa.isTargetNumberValid()) {
                    if (!mandatory) {
                        sa.resetTargets();
                    }
                    if (!doWithoutTarget) {
                        return false;
                    }
                } else if (!sa.isTrigger() && !ComputerUtil.shouldCastLessThanMax(ai, source)) {
                    boolean aiTgtsOK = false;
                    if (sa.hasParam("AIMinTgts")) {
                        int minTgts = Integer.parseInt(sa.getParam("AIMinTgts"));
                        if (sa.getTargets().size() >= minTgts) {
                            aiTgtsOK = true;
                        }
                    }
                    if (!aiTgtsOK) {
                        return false;
                    }
                }
                break;
            }

            list.remove(choice);
            if (sa.canTarget(choice)) {
                sa.getTargets().add(choice);
            }
        }

        return true;
    }

    /**
     * Targets the opposing tokens, best first, for an exile that only gives back cards. Unless the choice is forced, the
     * tokens have to be worth a card: one big one, or several with some power between them.
     */
    private static boolean targetOpposingTokens(final Player ai, final SpellAbility sa, final CardCollectionView list,
            final boolean mandatory) {
        final CardCollection tokens = CardLists.filter(list, c -> c.isToken() && c.getController().isOpponentOf(ai));
        if (tokens.isEmpty()) {
            return false;
        }
        final int power = tokens.stream().mapToInt(c -> Math.max(0, c.getNetPower())).sum();
        if (!mandatory && (power < 4 || tokens.size() < sa.getMinTargets())) {
            return false;
        }
        ComputerUtilCard.sortByEvaluateCreature(tokens);
        for (final Card token : tokens) {
            if (!sa.canAddMoreTarget()) {
                break;
            }
            if (sa.canTarget(token)) {
                sa.getTargets().add(token);
            }
        }
        if (sa.getTargets().isEmpty() || !sa.isTargetNumberValid()) {
            sa.resetTargets();
            return false;
        }
        return true;
    }

    /**
     * Mardu Siegebreaker: exiles one of the AI's own creatures, and each attack makes a tapped and attacking copy of it
     * that is sacrificed at the end step. Best is a creature with an enter-the-battlefield trigger (every copy has it),
     * then one with a beneficial dies trigger (every copy pays it off when sacrificed). Otherwise a creature that does
     * nothing but fight, possibly with static abilities that only concern itself (the copies keep those): one with other
     * abilities is worth more where it is.
     * No target is fine, the trigger says "up to one".
     */
    private static AiAbilityDecision doExileToCopyLogic(final Player ai, final SpellAbility sa) {
        sa.resetTargets();
        // a token would be gone for good, a stolen creature would return to its owner, and counters and auras are lost
        final CardCollection own = CardLists.filter(CardUtil.getValidCardsToTarget(sa), c -> !c.isToken()
                && ai.equals(c.getOwner()) && !c.isCommander() && !hasValuableCounters(c)
                && c.getEnchantedBy().isEmpty());
        // an enter trigger is run by every copy: first the ones that give something, then the ones that do no harm
        // (Leveler exiles the whole library of its controller with each of them)
        CardCollection choices = CardLists.filter(own, c -> hasBeneficialEtb(ai, c));
        if (choices.isEmpty()) {
            choices = CardLists.filter(own, c -> hasEnabledEtbTrigger(ai, c) && !hasHarmfulEtb(ai, c));
        }
        // a creature with an enter trigger that does harm is not a candidate for the later choices either, as
        // onlyCopyableTriggers() lets only dies triggers through
        if (choices.isEmpty()) {
            choices = CardLists.filter(own, c -> c.getNetPower() > 0 && hasBeneficialDiesTrigger(c)
                    && onlyCopyableTriggers(c) && onlySelfStaticAbilities(c) && !hasActivatedAbility(c));
        }
        if (choices.isEmpty()) {
            choices = CardLists.filter(own, c -> c.getNetPower() > 0 && onlyCopyableTriggers(c)
                    && onlySelfStaticAbilities(c) && !hasActivatedAbility(c));
        }
        if (!choices.isEmpty()) {
            sa.getTargets().add(ComputerUtilCard.getBestCreatureAI(choices));
        }
        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    /** The enter-the-battlefield triggers of the card that are not turned off (see {@link #hasEnabledEtbTrigger}). */
    private static List<Trigger> enabledEtbTriggers(final Player ai, final Card card) {
        final List<Trigger> out = new ArrayList<>();
        final Map<AbilityKey, Object> runParams = AbilityKey.mapFromCard(card);
        runParams.put(AbilityKey.Destination, ZoneType.Battlefield.name());
        for (final Trigger trigger : card.getTriggers()) {
            if (trigger.getMode() == TriggerType.ChangesZone
                    && ZoneType.Battlefield.toString().equals(trigger.getParam("Destination"))
                    && !StaticAbilityDisableTriggers.disabled(ai.getGame(), trigger, runParams)) {
                out.add(trigger);
            }
        }
        return out;
    }

    /** The card has enter triggers, and every one of the enabled ones only gives its controller something ({@link #isSafeBeneficialEffect}). */
    private static boolean hasBeneficialEtb(final Player ai, final Card card) {
        final List<Trigger> triggers = enabledEtbTriggers(ai, card);
        if (triggers.isEmpty()) {
            return false;
        }
        for (final Trigger t : triggers) {
            if (!isSafeBeneficialEffect(t.ensureAbility())) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasHarmfulEtb(final Player ai, final Card card) {
        for (final Trigger t : enabledEtbTriggers(ai, card)) {
            if (isHarmfulToController(t.ensureAbility())) {
                return true;
            }
        }
        return false;
    }

    /**
     * An effect, with all of its sub abilities, that is known to hurt the controller of the creature: it empties its
     * library (Leveler), makes it lose life, take damage, discard, or sacrifice, destroys or exiles its own permanents.
     * Effects that are not understood here are not called harmful, as an enter trigger is what the choice looks for.
     */
    private static boolean isHarmfulToController(final SpellAbility effect) {
        for (SpellAbility e = effect; e != null; e = e.getSubAbility()) {
            final ApiType api = e.getApi();
            if (api == null) {
                continue;
            }
            final String defined = e.getParamOrDefault("Defined", "You");
            // no targets chosen and the player is the controller, or every player
            final boolean hitsYou = !e.usesTargeting() && (defined.startsWith("You") || defined.equals("Player")
                    || defined.startsWith("Player.You"));
            switch (api) {
                case LoseLife: case DealDamage: case Discard: case Mill: case Sacrifice: case SacrificeAll:
                case Destroy: case DestroyAll:
                case SkipTurn: case SkipPhase: // Eater of Days: every copy skips two more turns
                case LosesGame: // Phage the Untouchable: a copy that was not cast from the hand makes its controller lose
                    if (hitsYou || "Self".equals(defined) || "Self".equals(e.getParam("SacValid"))
                            || "Card.Self".equals(e.getParam("SacValid"))) {
                        return true;
                    }
                    break;
                case ChangeZoneAll: {
                    final String origin = e.getParamOrDefault("Origin", "");
                    final String destination = e.getParamOrDefault("Destination", "");
                    final String type = e.getParamOrDefault("ChangeType", "");
                    final boolean lost = "Exile".equals(destination) || "Graveyard".equals(destination);
                    final boolean ownCards = type.contains("YouOwn") || type.contains("YouCtrl") || !type.contains("Opp");
                    if (lost && ownCards && (origin.contains("Library") || origin.contains("Battlefield")
                            || origin.contains("Hand"))) {
                        return true;
                    }
                    break;
                }
                default:
                    break;
            }
        }
        return false;
    }

    /**
     * Counters that are lost when the card is exiled and are worth something: +1/+1 and keyword counters (unless the
     * card has the keyword anyway) and anything else the counter categories rate as positive. Negative counters and
     * counters that do nothing are not missed, and the exile even gets rid of the former.
     */
    private static boolean hasValuableCounters(final Card c) {
        for (final Multiset.Entry<CounterType> e : c.getCounters().entrySet()) {
            if (e.getCount() > 0 && (e.getElement().is(CounterEnumType.P1P1)
                    || ComputerUtil.getCounterCategory(e.getElement(), c) == CounterAiCategory.Positive)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasActivatedAbility(final Card c) {
        return c.getSpellAbilities().stream().anyMatch(SpellAbility::isActivatedAbility);
    }

    /** "When this creature dies" (or is put into a graveyard from the battlefield). */
    private static boolean isDiesTrigger(final Trigger t) {
        return t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Origin"))
                && "Graveyard".equals(t.getParam("Destination")) && t.getParamOrDefault("ValidCard", "").contains("Self");
    }

    /** A dies trigger whose whole effect gives its controller something and costs nothing, which every sacrificed copy triggers. */
    private static boolean hasBeneficialDiesTrigger(final Card c) {
        for (final Trigger t : c.getTriggers()) {
            if (isDiesTrigger(t) && isSafeBeneficialEffect(t.ensureAbility())) {
                return true;
            }
        }
        return false;
    }

    /**
     * An effect, with all of its sub abilities, that only does good for the controller of the creature: it is judged by
     * who gets it and not by the kind of effect (Caustic Hound makes each player lose life, Blistergrub only the
     * opponents). At least one part has to give something, and no part may be anything that is not understood here.
     */
    private static boolean isSafeBeneficialEffect(final SpellAbility effect) {
        boolean gives = false;
        for (SpellAbility e = effect; e != null; e = e.getSubAbility()) {
            if (e.getApi() == ApiType.Cleanup) {
                continue;
            }
            if (!isBeneficialToController(e)) {
                return false;
            }
            gives = true;
        }
        return gives;
    }

    private static boolean isBeneficialToController(final SpellAbility e) {
        final ApiType api = e.getApi();
        final String defined = e.getParamOrDefault("Defined", "You");
        if (api == ApiType.Draw || api == ApiType.GainLife || api == ApiType.Scry || api == ApiType.Surveil) {
            return !e.usesTargeting() && "You".equals(defined);
        }
        if (api == ApiType.Token) {
            return "You".equals(e.getParamOrDefault("TokenOwner", "You"));
        }
        if (api == ApiType.LoseLife || api == ApiType.DealDamage) {
            if (e.usesTargeting()) {
                // the AI aims damage well, but life loss is only trusted when the targets are restricted to opponents
                return api == ApiType.DealDamage || e.getParamOrDefault("ValidTgts", "").contains("Opponent");
            }
            return defined.startsWith("Player.Opponent") || defined.startsWith("Opponent");
        }
        return false; // counters, sacrifices, discards, anything else: not known to be good for the controller
    }

    /**
     * Triggers that do something for a copy that enters attacking and is sacrificed at the end step: only dies
     * triggers whose effect is good for the controller (a harmful one, like Caustic Hound's, would be set off by every
     * copy). Enter triggers are handled before. Upkeep, attack or "whenever you cast" triggers only work for the
     * original that stays.
     */
    private static boolean onlyCopyableTriggers(final Card c) {
        for (final Trigger t : c.getTriggers()) {
            if (!isDiesTrigger(t) || !isSafeBeneficialEffect(t.ensureAbility())) {
                return false;
            }
        }
        return true;
    }

    /**
     * Static abilities that only concern the creature itself (they are copied), and not a lord effect lost while exiled.
     * Characteristic-defining ones (Devoid) and the statics behind keywords (Defender, "ValidCard$ Card.Self") have no
     * "Affected" and count as self.
     */
    private static boolean onlySelfStaticAbilities(final Card c) {
        for (final StaticAbility st : c.getStaticAbilities()) {
            if (st.hasParam("CharacteristicDefining")) {
                continue;
            }
            final String affected = st.getParamOrDefault("Affected", st.getParamOrDefault("ValidCard", ""));
            if (!affected.isEmpty() && !affected.startsWith("Card.Self") && !affected.startsWith("Creature.Self")) {
                return false;
            }
        }
        return true;
    }

    /**
     * Checks if a permanent threatened by a stack ability or in combat can
     * be saved by bouncing.
     * @param ai controlling player
     * @param sa ChangeZone ability
     * @param list possible targets
     * @return target to bounce, null if no good targets
     */
    private static Card canBouncePermanent(final Player ai, SpellAbility sa, CardCollectionView list) {
        Game game = ai.getGame();
        // filter out untargetables
        CardCollectionView aiPermanents = CardLists.filterControlledBy(list, ai);
        CardCollection aiPlaneswalkers = CardLists.filter(aiPermanents, CardPredicates.PLANESWALKERS);

        // Felidar Guardian + Saheeli Rai combo support
        if (sa.getHostCard().getName().equals("Felidar Guardian")) {
            CardCollectionView saheeli = ai.getCardsIn(ZoneType.Battlefield, "Saheeli Rai");
            if (!saheeli.isEmpty()) {
                return saheeli.get(0);
            }
        }

        // Don't blink cards that will die.
        aiPermanents = ComputerUtil.getSafeTargets(ai, sa, aiPermanents);
        if (!game.getStack().isEmpty()) {
            final List<GameObject> objects = ComputerUtil.predictThreatenedObjects(ai, sa);
            final List<Card> threatenedTargets = Lists.newArrayList(aiPermanents);
            threatenedTargets.retainAll(objects);

            if (!threatenedTargets.isEmpty()) {
                // Choose "best" of the remaining to save
                return ComputerUtilCard.getBestAI(threatenedTargets);
            }
        }
        // Save combatants
        else if (game.getPhaseHandler().is(PhaseType.COMBAT_DECLARE_BLOCKERS)) {
            Combat combat = game.getCombat();
            final CardCollection combatants = CardLists.filter(aiPermanents,
                    CardPredicates.CREATURES);
            ComputerUtilCard.sortByEvaluateCreature(combatants);

            for (final Card c : combatants) {
                if (c.getShieldCount() == 0
                        && ComputerUtilCombat.combatantWouldBeDestroyed(ai, c,
                                combat) && c.getOwner() == ai && !c.isToken()) {
                    return c;
                }
            }
        }
        // Reload planeswalkers
        else if (!aiPlaneswalkers.isEmpty() && (sa.getHostCard().isSorcery() || !game.getPhaseHandler().isPlayerTurn(ai))) {
            int maxLoyaltyToConsider = AiProfileUtil.getIntProperty(ai, AiProps.BLINK_RELOAD_PLANESWALKER_MAX_LOYALTY);
            int loyaltyDiff = AiProfileUtil.getIntProperty(ai, AiProps.BLINK_RELOAD_PLANESWALKER_LOYALTY_DIFF);
            int chance = AiProfileUtil.getIntProperty(ai, AiProps.BLINK_RELOAD_PLANESWALKER_CHANCE);
            if (MyRandom.percentTrue(chance)) {
                aiPlaneswalkers.sort(CardPredicates.compareByCounterType(CounterEnumType.LOYALTY));
                for (Card pw : aiPlaneswalkers) {
                    int curLoyalty = pw.getCounters(CounterEnumType.LOYALTY);
                    int freshLoyalty = Integer.parseInt(pw.getCurrentState().getBaseLoyalty());
                    if (freshLoyalty - curLoyalty >= loyaltyDiff && curLoyalty <= maxLoyaltyToConsider) {
                        return pw;
                    }
                }
            }
        }
        // Reload Undying and Persist, get rid of -1/-1 counters, get rid of enemy auras if able
        Card bestChoice = null;
        int bestEval = 0;
        for (Card c : aiPermanents) {
            if (c.isCreature()) {
                boolean hasValuableAttachments = false;
                boolean hasOppAttachments = false;
                int numNegativeCounters = 0;
                int numTotalCounters = 0;
                for (Card attached : c.getAttachedCards()) {
                    if (attached.isAura()) {
                        if (attached.getController() == c.getController()) {
                            hasValuableAttachments = true;
                        } else if (attached.getController().isOpponentOf(c.getController())) {
                            hasOppAttachments = true;
                        }
                    }
                }
                for (Multiset.Entry<CounterType> e : c.getCounters().entrySet()) {
                    if (ComputerUtil.isNegativeCounter(e.getElement(), c)) {
                        numNegativeCounters += e.getCount();
                    }
                    numTotalCounters += e.getCount();
                }
                if (hasValuableAttachments || (ComputerUtilCard.isUselessCreature(ai, c) && !hasOppAttachments)) {
                    continue;
                }

                Card considered = null;
                if ((c.hasKeyword(Keyword.PERSIST) || c.hasKeyword(Keyword.UNDYING))
                        && !ComputerUtilCard.hasActiveUndyingOrPersist(c)) {
                    considered = c;
                } else if (hasOppAttachments || (numTotalCounters > 0 && numNegativeCounters > numTotalCounters / 2)) {
                    considered = c;
                }

                if (considered != null) {
                    int eval = ComputerUtilCard.evaluateCreature(c);
                    if (eval > bestEval) {
                        bestEval = eval;
                        bestChoice = considered;
                    }
                }
            }
        }

        return bestChoice;
    }

    private static boolean isUnpreferredTarget(final Player ai, final SpellAbility sa, final boolean mandatory) {
        if (!mandatory) {
            if (!"Always".equals(sa.getParam("AILogic"))) {
                return false;
            }
        }

        final Card source = sa.getHostCard();
        final ZoneType destination = ZoneType.smartValueOf(sa.getParam("Destination"));
        final TargetRestrictions tgt = sa.getTargetRestrictions();

        CardCollection list = CardUtil.getValidCardsToTarget(sa);

        if (list.isEmpty()) {
            return false;
        }

        while (!sa.isMinTargetChosen()) {
            Card choice = null;

            // Filter out cards TargetsForEachPlayer
            list = CardLists.canSubsequentlyTarget(list, sa);

            if (!list.isEmpty()) {
                if (tgt.getZone().contains(ZoneType.Battlefield)) {
                    choice = ComputerUtilCard.getBestRemovalTargetAI(ai, list);
                } else if (destination.equals(ZoneType.Battlefield)) {
                    choice = ComputerUtilCard.getMostExpensivePermanentAI(list);
                    if (choice.isCreature()) {
                        // if a creature is most expensive take the best
                        choice = ComputerUtilCard.getBestCreatureAI(list);
                    }
                } else if (destination.equals(ZoneType.Hand) || destination.equals(ZoneType.Library)) {
                    List<Card> nonLands = CardLists.getNotType(list, "Land");
                    // Prefer to pull a creature, generally more useful for AI.
                    choice = chooseCreature(ai, CardLists.filter(nonLands, CardPredicates.CREATURES));
                    if (choice == null) { // Could not find a creature.
                        if (ai.getLife() <= 5) { // Desperate?
                            // Get something AI can cast soon.
                            CardLists.sortByCmcDesc(nonLands);
                            for (Card potentialCard : nonLands) {
                               if (ComputerUtilMana.hasEnoughManaSourcesToCast(potentialCard.getFirstSpellAbility(), ai)) {
                                   choice = potentialCard;
                                   break;
                               }
                            }
                        } else {
                            // Get the best card in there.
                            choice = ComputerUtilCard.getBestAI(nonLands);
                        }
                    }
                    if (choice == null) {
                        // No creatures or spells?
                        CardLists.shuffle(list);
                        choice = list.get(0);
                    }
                } else {
                    choice = ComputerUtilCard.getBestAI(list);
                }
            }
            if (choice == null) { // can't find anything left
                if (sa.getTargets().isEmpty() || sa.getTargets().size() < sa.getMinTargets()) {
                    sa.resetTargets();
                    return false;
                } 
                if (!ComputerUtil.shouldCastLessThanMax(ai, source)) {
                    return false;
                }
                break;
            }

            list.remove(choice);
            sa.getTargets().add(choice);
        }

        return true;
    }

    /**
     * <p>
     * changeKnownOriginTriggerAI.
     * </p>
     *
     * @param sa
     *            a {@link forge.game.spellability.SpellAbility} object.
     * @param mandatory
     *            a boolean.
     * @return a boolean.
     */
    private static AiAbilityDecision knownOriginTriggerAI(final Player ai, final SpellAbility sa, final boolean mandatory) {
        final String logic = sa.getParamOrDefault("AILogic", "");

        if ("DeathgorgeScavenger".equals(logic)) {
            if (SpecialCardAi.DeathgorgeScavenger.consider(ai, sa)) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        } else if ("ExtraplanarLens".equals(logic)) {
            if (SpecialCardAi.ExtraplanarLens.consider(ai, sa)) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        } else if ("StewardOfTheHarvest".equals(logic)) {
            if (SpecialCardAi.StewardOfTheHarvest.chooseTargets(ai, sa, mandatory)) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        } else if ("GalepowderMage".equals(logic)) {
            // Mandatory one-target attack blink: the stock blink branch of isPreferredTarget and
            // isUnpreferredTarget below aim it at our own creatures when the opponent has no token.
            if (SpecialCardAi.GalepowderMage.chooseTarget(ai, sa, mandatory)) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
        } else if (SpecialCardAi.OathOfTeferi.LOGIC.equals(logic)) {
            // Oath of Teferi's own blink (dead-card batch 5, row 12): the cast-time probe (not
            // mandatory) and the trigger going on the stack (mandatory) take the same pick; a
            // mandatory call with nothing picked falls through to the stock chooser below
            final AiAbilityDecision oath = SpecialCardAi.OathOfTeferi.chooseTarget(ai, sa, mandatory);
            if (oath != null) {
                return oath;
            }
        } else if ("AniktheaHandOfErebos".equals(logic)) {
            // Own-graveyard enchantment for a 3/3 Zombie copy. isPreferredTarget below keeps
            // only opponents' cards for Destination$ Exile, so the pre-cast probe vetoed every cast.
            return SpecialCardAi.AniktheaHandOfErebos.chooseTarget(ai, sa, mandatory);
        } else if (SpecialCardAi.ThorGodOfThunder.LOGIC.equals(logic)) {
            // Thor's "exile target Equipment, instant, or sorcery card from your graveyard; you may play it until the
            // end of your next turn": isPreferredTarget below keeps only opponents' cards for Destination$ Exile and
            // times it for their end step, so the pre-cast probe vetoed every cast
            return SpecialCardAi.ThorGodOfThunder.chooseTarget(ai, sa, mandatory);
        } else if (SpecialCardAi.RootingMoloch.LOGIC.equals(logic)) {
            // Rooting Moloch (dead-card batch 6, row 4): Thor's text for a card with a cycling ability. isPreferredTarget
            // below keeps only opponents' cards for Destination$ Exile, so the pre-cast probe vetoed every cast
            return SpecialCardAi.RootingMoloch.chooseTarget(ai, sa, mandatory);
        } else if ("ExileCombatThreat".equals(logic)) {
            return doExileCombatThreatLogic(ai, sa);
        } else if ("ExileToCopy".equals(logic)) {
            return doExileToCopyLogic(ai, sa);
        }

        if (!sa.usesTargeting()) {
            // Just in case of Defined cases
            if (!mandatory && sa.hasParam("AttachedTo")) {
                final List<Card> list = AbilityUtils.getDefinedCards(sa.getHostCard(), sa.getParam("AttachedTo"), sa);
                if (!list.isEmpty()) {
                    final Card attachedTo = list.get(0);
                    // This code is for the Dragon auras
                    if (attachedTo.getController().isOpponentOf(ai)) {
                        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                    }
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                }
            }
        } else if (isPreferredTarget(ai, sa, mandatory, true)) {
            // do nothing
        } else {
            if (isUnpreferredTarget(ai, sa, mandatory)) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            // If the AI is not the controller of the attachedTo card, then it is not a valid target.
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    /**
     * Whether one of the dead-card picks of {@link #chooseCardToHiddenOriginChangeZone} decides this search, by the
     * keys of those branches: Praetor's Grasp's exile, Isochron Scepter's imprint, and the owner's own Scapeshift
     * search ({@code player} the searched library's owner). Upstream's deck plan pick, which AiController asks before
     * it calls that method, answers searches of those kinds too, in a tutor storm deck (an exile from a library or
     * from the hand) and a Dark Depths deck (a land onto the battlefield): for these three AiController leaves the
     * search to the fork's pick, as before the merge of upstream 626aa9f0735 (its rule R5: the fork's hook decides
     * first at a meeting point). Draws nothing.
     */
    public static boolean deadCardPickDecides(final ZoneType destination, final SpellAbility sa, final Player player,
                                              final Player decider) {
        if (ZoneType.Exile.equals(destination)) {
            return SpecialCardAi.PraetorsGrasp.isGrasp(sa) || SpecialCardAi.IsochronScepter.isImprint(sa);
        }
        return ZoneType.Battlefield.equals(destination) && player != null && player.equals(decider)
                && SpecialCardAi.Scapeshift.isOwnResolution(decider, sa);
    }

    /** Whether the search is one {@link #chooseCardToHiddenOriginChangeZone} filters by Reshape's harm before it asks
     *  anything: AiController leaves such a search to that method, whose picks all come after the filter. */
    public static boolean filtersReshapeHarm(final SpellAbility sa, final Player decider) {
        return SpecialCardAi.Reshape.isReshape(sa) && sa.getHostCard() != null
                && decider.equals(sa.getHostCard().getOwner());
    }

    /**
     * The card to take out of the hand of another player (Thought-Knot Seer): the first key card of THEIR deck list that is
     * in the revealed cards, following the order of the list and skipping those already in play. The {@code player} that the
     * chooser methods get is always the AI that decides, so its own list says nothing about the hand it looks at.
     *
     * @return null when the cards are the AI's own, the deck has no key card or none of them is among the cards
     */
    private static Card firstKeyCardOfHandOwner(final CardCollection fetchList, final Player decider) {
        if (fetchList.isEmpty()) {
            return null;
        }
        final Player owner = fetchList.getFirst().getOwner();
        if (owner == null || owner.equals(decider) || owner.getRegisteredPlayer() == null
                || owner.getRegisteredPlayer().getDeck() == null) {
            return null;
        }
        final CardCollectionView inPlay = owner.getCardsIn(ZoneType.Battlefield);
        for (final String keyName : owner.getRegisteredPlayer().getDeck().getKeyCards()) {
            if (inPlay.anyMatch(CardPredicates.nameEquals(keyName))) {
                continue; // already in play: the next one on the list
            }
            final CardCollection inHand = CardLists.filter(fetchList, CardPredicates.nameEquals(keyName));
            if (!inHand.isEmpty()) {
                return inHand.getFirst();
            }
        }
        return null;
    }

    public static Card chooseCardToHiddenOriginChangeZone(ZoneType destination, List<ZoneType> origin, SpellAbility sa, CardCollection fetchList, Player player, final Player decider) {
        if (filtersReshapeHarm(sa, decider)) {
            // Reshape's owner (its cast, or a Krark, the Thumbless copy of it, whose second search
            // Reshape.consider never priced) never fetches an artifact whose activated ability
            // reaches DestroyAll (Boompile: FlipCoinAi taps it at once, and a won flip destroys
            // every nonland permanent, ours included). Reshape.chooseX drops the same cards, so the
            // X it announced is still met. Real resolutions only: no held-game draw. A thief's
            // resolution, and every other card's search, takes the stock pick below unchanged.
            fetchList = CardLists.filter(fetchList, c -> !SpecialCardAi.Reshape.isHarmful(c));
        }
        if (fetchList.isEmpty()) {
            return null;
        }
        // Combo-aware AI piece 1 (spec 2026-10-22-combo-aware-ai-core-design.md section 6.3): our own search takes the
        // missing piece of a combo line one piece short, ahead of KeyCards; null leaves every stock pick below.
        final Card comboPick = ComboFetch.searchPick(sa, destination, fetchList, player, decider);
        if (comboPick != null) {
            return comboPick;
        }
        // Combo-aware AI piece 1 (spec 2026-10-22-combo-aware-ai-core-design.md section 6.3): Gifts Ungiven's own four
        // picks take the completers first while three or more are in our library; null leaves every stock pick below.
        if (SpecialCardAi.GiftsUngiven.handles(sa)) {
            final Card giftsPick = ComboFetch.giftsPick(decider, fetchList);
            if (giftsPick != null) {
                return giftsPick;
            }
        }
        if (destination == null) {
            return fetchList.isEmpty() ? null : ComputerUtilCard.getBestAI(fetchList);
        }
        final Card goblin = GoblinPlan.fetch(decider, sa, fetchList);
        if (goblin != null) {
            return goblin; // Boggart Harbinger for Conspicuous Snoop: Kiki-Jiki, then Sling-Gang Lieutenant
        }
        // an opponent choosing between cards revealed from outside the game (Extrapolate the Impossible, Wish-like
        // effects with a chooser) hands over the worse one
        if (player.isOpponentOf(decider) && ZoneType.Hand.equals(destination) && origin.contains(ZoneType.Sideboard)) {
            return ComputerUtilCard.getWorstAI(fetchList);
        }
        List<String> keyCards = player.getRegisteredPlayer().getDeck().getKeyCards();
        String position = sa.getParamOrDefault("LibraryPosition", null);
        // Focus on the keycards I don't already have access to
        if (destination.equals(ZoneType.Battlefield) || destination.equals(ZoneType.Hand) ||
                (destination.equals(ZoneType.Library) && "0".equals(position))) {
            for (Card c : player.getCardsIn(ZoneType.Hand, ZoneType.Battlefield)) {
                keyCards.remove(c.getName());
            }
        }

        // Can we extract this up to SPellAbilityAi for everything to have access to?
        Card keycardFound = null;
        for (String keyName : keyCards) {
            CardCollection withKeyCard = CardLists.filter(fetchList, CardPredicates.nameEquals(keyName));
            if (withKeyCard.isEmpty()) {
                continue;
            }
            keycardFound = withKeyCard.getFirst();
            break;
        }

        if (keycardFound == null && player == decider && player.getController() instanceof PlayerControllerAi
                && (ZoneType.Hand.equals(destination) || ZoneType.Library.equals(destination) && "0".equals(position))) {
            // no key card named by the deck file: the deck plan (combo, commander, ramp) knows what is missing,
            // for the card taken into the hand and for the one put on top of the library (Vampiric Tutor)
            keycardFound = ((PlayerControllerAi) player.getController()).getAi().deckPlan(player)
                    .tutorPick(player, fetchList);
        }

        if (sa.hasParam("AILogic")) {
            String logic = sa.getParamOrDefault("AILogic", "");
            if ("NeverBounceItself".equals(logic)) {
                Card source = sa.getHostCard();
                // Cavern Harpy in the Aluren deck: the creature the running loop casts again, or the Harpy itself
                final Card loopChoice = "Cavern Harpy".equals(source.getName()) && decider == player
                        ? AlurenPlan.harpyBounce(decider, fetchList) : null;
                if (loopChoice != null) {
                    return loopChoice;
                }
                if (fetchList.contains(source) && (fetchList.size() > 1 || !sa.getRootAbility().isMandatory())) {
                    // For cards that should never be bounced back to hand with their own [e.g. triggered] abilities, such as guild lands.
                    fetchList.remove(source);
                }
            } else if ("WorstCard".equals(logic)) {
                return ComputerUtilCard.getWorstAI(fetchList);
            } else if ("BestCard".equals(logic)) {
                if (keycardFound != null) return keycardFound;

                return ComputerUtilCard.getBestAI(fetchList); // generally also means the most expensive one or close to it
            } else if ("Mairsil".equals(logic)) {
                return SpecialCardAi.MairsilThePretender.considerCardFromList(fetchList, sa);
            } else if ("SurvivalOfTheFittest".equals(logic)) {
                return SpecialCardAi.SurvivalOfTheFittest.considerCardToGet(decider, sa);
            } else if ("MazesEnd".equals(logic)) {
                return SpecialCardAi.MazesEnd.considerCardToGet(decider, sa);
            } else if ("GoblinRecruiter".equals(logic)) {
                // A null pick ENDS this "any number" search (confirmAction answers true),
                // so the AI stacks a few Goblins instead of every one in its library.
                return SpecialCardAi.GoblinRecruiter.considerCardToStack(decider, sa, fetchList);
            } else if ("TheMasterFormedAnew".equals(logic)) {
                // Body Thief's pick: the body the cast was approved for, else a fresh
                // judgement; null = exile nothing (not Mandatory, so confirmAction
                // answers true and the search ends)
                final Card pick = SpecialCardAi.TheMasterFormedAnew.bodyThiefPick(decider, fetchList);
                if (pick != null) {
                    AiCardMemory.forgetCard(decider, pick, AiCardMemory.MemorySet.THE_MASTER_BODY);
                }
                return pick;
            } else if ("WinterCynicalOpportunist".equals(logic)) {
                // Winter's delirium exile: a null pick ENDS this "any number" exile (not
                // Mandatory, so confirmAction answers true), so the AI exiles its plan
                // instead of its whole graveyard; the Mandatory return takes the plan's
                // permanent. Neither draws a random number.
                if (ZoneType.Exile.equals(destination)) {
                    return SpecialCardAi.WinterCynicalOpportunist.considerCardToExile(decider, sa, fetchList);
                }
                final Card back = SpecialCardAi.WinterCynicalOpportunist.chooseReturn(decider, fetchList);
                if (back != null) {
                    return back;
                }
                // nothing our filter would return: the stock Battlefield pick below
            } else if ("Intuition".equals(logic)) {
                if (SpecialCardAi.IntuitionPile.handles(sa) && !(sa instanceof AbilitySub)) {
                    // Dead-card batch 4, row 9, part 9C: Intuition's own three picks, by the searching player (the
                    // targeted opponent's pick is DBChangeZone1, an AbilitySub with no AILogic, which never comes
                    // here). The stock branch below returns the plan's first card with no check that it is in
                    // fetchList, and ChangeZoneEffect moves it unchecked: a plan that any ChangeZone consult between
                    // the cast and its resolution cleared (a fetch land, a tutor in hand) lost the pick, and before
                    // the plan was kept per player (upstream #13119, merged 2026-11-29) one an opposing Intuition's
                    // consult refilled (the carriers' mirror) named a card of the other player's library, binned to
                    // its owner's graveyard. Read afresh instead
                    // (SpecialCardAi.IntuitionPile.choosePick: the stock evaluator's first card still in fetchList),
                    // else the stock pick below. It draws only at a resolution A never reached. A face-down cast is
                    // named by its card state (handles); a copy's host is named Intuition and picks from the
                    // copier's library. Burning-Rune Demon fails handles() and keeps the stock branch.
                    final Card pick = SpecialCardAi.IntuitionPile.choosePick(decider, sa, fetchList);
                    if (pick != null) {
                        return pick;
                    }
                    // nothing the evaluator wants is still searchable: the stock pick below
                } else {
                    final Set<Card> planned = AiCardMemory.getMemorySet(decider, AiCardMemory.MemorySet.PLANNED_FETCHES);
                    if (planned != null && !planned.isEmpty()) {
                        final Card choice = planned.iterator().next();
                        AiCardMemory.forgetCard(decider, choice, AiCardMemory.MemorySet.PLANNED_FETCHES);
                        return choice;
                    }
                }
            } else if ("UginLabyrinthImprint".equals(logic)) {
                // Keep cards the AI can already cast; imprint the least useful remaining option.
                final CardCollection uncastable = CardLists.filter(fetchList, card -> !ComputerUtilAbility.canCastCardNow(decider, card));
                return uncastable.isEmpty() ? null : ComputerUtilCard.getWorstAI(uncastable);
            } else if ("ThoughtKnotSeer".equals(logic)) {
                // The key cards of the deck whose hand it is, in the order of its list (#13037); without one of them in the
                // hand, the highest-mana-value nonland card. The key cards of the AI's own deck say nothing about their hand.
                final Card theirKeyCard = firstKeyCardOfHandOwner(fetchList, decider);
                if (theirKeyCard != null) {
                    return theirKeyCard;
                }
                return ComputerUtilCard.getMostExpensivePermanentAI(fetchList);
            } else if (logic.startsWith("ExilePreference")) {
                return doExilePreferenceLogic(decider, sa, fetchList);
            } else if (logic.equals("BounceOwnTrigger")) {
                return doBounceOwnTriggerLogic(decider, sa, fetchList);
            } else if (logic.equals("ConsiderRamp")) {
                Card c = considerRamp(decider, sa, fetchList, keycardFound);

                if (c != null) {
                    return c;
                }
            }
        }
        if (fetchList.isEmpty()) {
            return null;
        }
        String type = sa.getParamOrDefault("ChangeType", "");

        Card c = null;
        final Player activator = sa.getActivatingPlayer();

        CardLists.shuffle(fetchList);
        // Save a card as a default, in case we can't find anything suitable
        Card first = fetchList.get(0);

        if (ZoneType.Exile.equals(destination) && SpecialCardAi.PraetorsGrasp.isGrasp(sa)) {
            // Praetor's Grasp exiles a card of the target opponent's library that its caster may
            // then play with its own mana. The Exile branch below takes the WORST card (player is
            // the decider here, never the library's owner, so its opponent test fails): in a
            // Commander library, their worst land. Take the best card the decider can play, else
            // deny the opponent their best nonland card (SpecialCardAi.PraetorsGrasp.choosePick).
            // After the stock shuffle, so the draws are the stock path's; RNG-free and never null,
            // so the search never asks confirmAction. Every caster's resolution, a thief's
            // included; every other card's search takes the stock pick below unchanged.
            final Card pick = SpecialCardAi.PraetorsGrasp.choosePick(decider, sa, fetchList);
            return pick != null ? pick : first;
        }
        if (ZoneType.Exile.equals(destination) && SpecialCardAi.IsochronScepter.isImprint(sa)) {
            // Isochron Scepter's imprint (dead-card batch 4, wave 6, row 30): the Exile branch below takes the
            // cheapest instant (getWorstAI -> getCheapestPermanentAI): Pact of Negation in 2024775, a copy no
            // empty-stack activation can cast and one that loses the game if it ever is. Take the Scepter's
            // ranked pick instead (SpecialCardAi.IsochronScepter.imprintPick); null exiles nothing (the
            // search is not Mandatory, so ChangeZoneAi.confirmAction answers true and it ends). After the
            // stock shuffle, so the draws are the stock path's; RNG-free. Any controller's resolution, a
            // thief's included (B4-12); every other card's search takes the stock pick below unchanged.
            return SpecialCardAi.IsochronScepter.imprintPick(decider, sa.getHostCard(), fetchList);
        }

        if (ZoneType.Battlefield.equals(destination)) {
            fetchList = CardLists.filter(fetchList, c1 -> !c1.getType().isLegendary() || !decider.isCardInPlay(c1.getName()));
            if (!sa.hasParam("FaceDown")) {
                // an Aura with nothing to enchant would stay where it is
                final Game game = decider.getGame();
                fetchList = CardLists.filter(fetchList, c1 -> !c1.isAura()
                        || game.getPlayers().stream().anyMatch(PlayerPredicates.canBeAttached(c1, null))
                        || game.getCardsIn(ZoneType.Battlefield).anyMatch(CardPredicates.canBeAttached(c1, null))
                        || game.getCardsIn(ZoneType.Graveyard).anyMatch(CardPredicates.canBeAttached(c1, null)));
            }
            if (player.isOpponentOf(decider) && sa.hasParam("GainControl") && activator.equals(decider)) {
                fetchList = CardLists.filter(fetchList, c1 -> !ComputerUtilCard.isCardRemAIDeck(c1) && !ComputerUtilCard.isCardRemRandomDeck(c1));
            }
        }
        if (ZoneType.Battlefield.equals(destination) && player.equals(decider)
                && SpecialCardAi.Scapeshift.isOwnResolution(decider, sa)) {
            // Scapeshift (dead-card batch 4, wave 5, row 31): the owner's own search takes Field of the Dead
            // first, then a land with a name we do not control, never a hazard; null ends the "up to"
            // search (confirmAction answers true). After the stock shuffle and the legendary filter;
            // RNG-free. A thief's search and a copy's keep the stock pick.
            return SpecialCardAi.Scapeshift.choosePick(decider, fetchList);
        }
        if (ZoneType.Exile.equals(destination) || origin.contains(ZoneType.Battlefield)
                || (ZoneType.Library.equals(destination) && origin.contains(ZoneType.Hand))) {
            // Exiling or bouncing
            if (player.isOpponentOf(decider)) {
                c = ComputerUtilCard.getBestAI(fetchList);
            } else {
                if (!sa.hasParam("Mandatory") && origin.contains(ZoneType.Battlefield) && sa.hasParam("ChangeNum")) {
                    // exclude tokens, they won't come back, and enchanted stuff, since auras will go away
                    fetchList = prefilterOwnListForBounceAnyNum(fetchList, decider);
                    if (fetchList.isEmpty()) {
                        return null;
                    }
                }

                c = ComputerUtilCard.getWorstAI(fetchList);
                if (ComputerUtilAbility.getAbilitySourceName(sa).equals("Temur Sabertooth")) {
                    Card tobounce = canBouncePermanent(player, sa, fetchList);
                    if (tobounce != null) {
                        c = tobounce;
                        rememberBouncedThisTurn(player, c);
                    }
                }
            }
        } else if (origin.contains(ZoneType.Library) && (type.contains("Basic") || areAllBasics(type))) {
            if (keycardFound != null) return keycardFound;

            c = basicManaFixing(decider, fetchList);
        } else if (ZoneType.Hand.equals(destination) && CardLists.getNotType(fetchList, "Creature").isEmpty()) {
            if (keycardFound != null) return keycardFound;

            c = chooseCreature(decider, fetchList);
        } else if (ZoneType.Battlefield.equals(destination) || ZoneType.Graveyard.equals(destination)) {
            if (!activator.equals(decider) && sa.hasParam("GainControl")) {
                c = ComputerUtilCard.getWorstAI(fetchList);
            } else {
                if (keycardFound != null) return keycardFound;

                c = ComputerUtilCard.getBestAI(fetchList);
            }
        } else {
            // Don't fetch another tutor with the same name
            CardCollection sameNamed = CardLists.filter(fetchList, CardPredicates.nameNotEquals(ComputerUtilAbility.getAbilitySourceName(sa)));
            if (origin.contains(ZoneType.Library) && !sameNamed.isEmpty()) {
                fetchList = sameNamed;
            }

            // Tutor for the first key card in the list, since the list should be in priority order
            if (keycardFound != null) return keycardFound;

            // Does AI need a land?
            // The logic here seems wrong if the decider isn't the same as the player
            CardCollectionView hand = decider.getCardsIn(ZoneType.Hand);
            if (c == null && origin.contains(ZoneType.Library) && sa.hasParam("RememberChanged") && sa.getSubAbility() != null) {
                // a pile for the opponent to split (Gifts Ungiven): the opponent leaves the worst two, so the first card
                // taken is one the AI can use at once, whatever the others are
                c = nearTermPileCard(decider, fetchList);
            }
            if (c == null && !hand.anyMatch(CardPredicates.LANDS) && CardLists.count(decider.getCardsIn(ZoneType.Battlefield), CardPredicates.LANDS) < 4 &&
                    !hand.anyMatch(crd -> ComputerUtilMana.hasEnoughManaSourcesToCast(crd.getFirstSpellAbility(), decider))) {
                c = basicManaFixing(decider, fetchList);
            }
            if (c == null) {
                if (fetchList.allMatch(CardPredicates.LANDS)) {
                    // we're only choosing from lands, so get the best land (of those that add basic land types, for Domain)
                    c = ComputerUtilCard.getBestLandAI(DomainLands.bestFetch(decider, fetchList));
                } else {
                    fetchList = CardLists.getNotType(fetchList, "Land");
                    // Prefer to pull a creature, generally more useful for AI.
                    c = chooseCreature(decider, CardLists.filter(fetchList, CardPredicates.CREATURES));
                }
            }
            if (c == null) { // Could not find a creature.
                if (decider.getLife() <= 5) { // Desperate?
                    // Get something AI can cast soon.
                    CardLists.sortByCmcDesc(fetchList);
                    for (Card potentialCard : fetchList) {
                       if (ComputerUtilMana.hasEnoughManaSourcesToCast(potentialCard.getFirstSpellAbility(), decider)) {
                           c = potentialCard;
                           break;
                       }
                    }
                } else {
                    // Get the best card in there.
                    c = ComputerUtilCard.getBestAI(fetchList);
                }
            }
        }
        if (c == null) {
            c = first;
        }
        return c;
    }

    private static CardCollection prefilterOwnListForBounceAnyNum(CardCollection fetchList, Player decider) {
        fetchList = CardLists.filter(fetchList, card -> {
            if (card.isToken()) {
                return false;
            }
            if (card.isCreature() && ComputerUtilCard.isUselessCreature(decider, card)) {
                return true;
            }
            if (card.isEquipped()) {
                return false;
            }
            if (card.isEnchanted()) {
                for (Card enc : card.getEnchantedBy()) {
                    if (enc.getOwner().isOpponentOf(decider)) {
                        return true;
                    }
                }
                return false;
            }
            if (card.hasCounters()) {
                if (card.isPlaneswalker()) {
                    int maxLoyaltyToConsider = AiProfileUtil.getIntProperty(decider, AiProps.BLINK_RELOAD_PLANESWALKER_MAX_LOYALTY);
                    int loyaltyDiff = AiProfileUtil.getIntProperty(decider, AiProps.BLINK_RELOAD_PLANESWALKER_LOYALTY_DIFF);
                    int chance = AiProfileUtil.getIntProperty(decider, AiProps.BLINK_RELOAD_PLANESWALKER_CHANCE);
                    if (MyRandom.percentTrue(chance)) {
                        int curLoyalty = card.getCounters(CounterEnumType.LOYALTY);
                        int freshLoyalty = Integer.parseInt(card.getCurrentState().getBaseLoyalty());
                        if (freshLoyalty - curLoyalty >= loyaltyDiff && curLoyalty <= maxLoyaltyToConsider) {
                            return true;
                        }
                    }
                } else if (card.isCreature() && card.getCounters(CounterEnumType.M1M1) > 0) {
                    return true;
                }
                return false; // TODO: improve for other counters
            } else if (card.isAura()) {
                return false;
            }
            return true;
        });

        return fetchList;
    }

    /* (non-Javadoc)
     * @see forge.card.ability.SpellAbilityAi#confirmAction(forge.game.player.Player, forge.card.spellability.SpellAbility, forge.game.player.PlayerActionConfirmMode, java.lang.String)
     */
    @Override
    public boolean confirmAction(Player player, SpellAbility sa, PlayerActionConfirmMode mode, String message, Map<String, Object> params) {
        // Combo-aware AI (spec 2026-10-22-combo-aware-ai-core-design.md section 6.4): Tainted Pact emptying our
        // library inside a window of its line declines every card it exiles.
        if (ComboExecute.pactDeclines(player, sa)) {
            return false;
        }
        // AI was never asked
        return true;
    }

    @Override
    public Card chooseSingleCard(Player ai, SpellAbility sa, Iterable<Card> options, boolean isOptional, Player targetedPlayer, Map<String, Object> params) {
        // Called when looking for creature to attach aura or equipment

        if (params.containsKey("Attach")) {
            return AttachAi.attachGeneralAI(ai, sa, (List<Card>)options, !isOptional, (Card) params.get("Attach"), sa.getParam("AILogic"));
        }

        return super.chooseSingleCard(ai, sa, options, isOptional, targetedPlayer, params);
    }

    /* (non-Javadoc)
     * @see forge.card.ability.SpellAbilityAi#chooseSinglePlayer(forge.game.player.Player, forge.card.spellability.SpellAbility, java.util.List)
     */
    @Override
    public Player chooseSinglePlayer(Player ai, SpellAbility sa, Iterable<Player> options, Map<String, Object> params) {
        // Called when attaching Aura to player or adding creature to combat
        if (params != null && params.containsKey("Attacker")) {
            return (Player) ComputerUtilCombat.addAttackerToCombat(sa, (Card) params.get("Attacker"), options);
        }
        return AttachAi.attachToPlayerAIPreferences(ai, sa, true, (List<Player>)options);
    }

    @Override
    protected GameEntity chooseSingleAttackableEntity(Player ai, SpellAbility sa, Iterable<GameEntity> options, Map<String, Object> params) {
        if (params != null && params.containsKey("Attacker")) {
            return ComputerUtilCombat.addAttackerToCombat(sa, (Card) params.get("Attacker"), options);
        }
        // should not be reached
        return super.chooseSingleAttackableEntity(ai, sa, options, params);
    }

    private AiAbilityDecision doSacAndReturnFromGraveLogic(final Player ai, final SpellAbility sa) {
        Card source = sa.getHostCard();
        String definedSac = StringUtils.split(source.getSVar("AIPreference"), "$")[1];

        CardCollection listToSac = CardLists.getValidCards(ai.getCardsIn(ZoneType.Battlefield), definedSac, ai, source, sa);
        listToSac.sort(CardLists.CmcComparator);

        CardCollection listToRet = CardLists.filter(ai.getCardsIn(ZoneType.Graveyard), CardPredicates.CREATURES);
        listToRet.sort(CardLists.CmcComparatorInv);

        if (!listToSac.isEmpty() && !listToRet.isEmpty()) {
            Card worstSac = listToSac.getFirst();
            Card bestRet = listToRet.getFirst();

            if (bestRet.getCMC() > worstSac.getCMC()
                    && ComputerUtilCard.evaluateCreature(bestRet) > ComputerUtilCard.evaluateCreature(worstSac)) {
                sa.resetTargets();
                sa.getTargets().add(bestRet);
                source.setSVar("AIPreferenceOverride", "Creature.cmcEQ" + worstSac.getCMC());
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
        }

        return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
    }

    private AiAbilityDecision doSacAndUpgradeLogic(final Player ai, final SpellAbility sa) {
        if (!ai.getGame().getPhaseHandler().is(PhaseType.MAIN2)) {
            // Should be given a chance to cast other spells as well as to use a previously upgraded creature
            return new AiAbilityDecision(0, AiPlayDecision.WaitForMain2);
        }

        return planSacAndUpgrade(ai, sa) ? new AiAbilityDecision(100, AiPlayDecision.WillPlay)
                : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
    }

    /**
     * Looks for something to sacrifice that has an upgrade in the library, and if there is one, makes the payment of the
     * sacrifice cost choose among permanents of that mana value.
     *
     * @return false if nothing the AI can sacrifice leads to a card in its library
     */
    public static boolean planSacAndUpgrade(final Player ai, final SpellAbility sa) {
        Card source = sa.getHostCard();
        String logic = sa.getParam("AILogic");
        boolean sacWorst = logic.contains("SacWorst");

        String definedSac = StringUtils.split(source.getSVar("AIPreference"), "$")[1];
        String definedGoal = sa.getParamOrDefault("ChangeType", sa.getParam("Type")); // Spawning Pod seeks a Type$
        if (definedGoal == null) {
            return false;
        }
        boolean anyCMC = !definedGoal.contains(".cmc");

        CardCollection listToSac = CardLists.getValidCards(ai.getCardsIn(ZoneType.Battlefield), definedSac, ai, source, sa);
        // only what the cost really accepts: "another artifact" is never Repurposing Bay itself
        if (sa.getPayCosts() != null) {
            for (final CostPart part : sa.getPayCosts().getCostParts()) {
                if (part instanceof CostSacrifice && !part.payCostFromSource()) {
                    listToSac = CardLists.getValidCards(listToSac, part.getType().split(";"), ai, source, sa);
                }
            }
        }
        listToSac.sort(!sacWorst ? CardLists.CmcComparatorInv : CardLists.CmcComparator);

        for (Card sacCandidate : listToSac) {
            int sacCMC = sacCandidate.getCMC();

            int goalCMC = source.hasSVar("X") ? AbilityUtils.calculateAmount(source, source.getSVar("X").replace("Sacrificed$CardManaCost", "Number$" + sacCMC), sa) : sacCMC + 1;
            String curGoal = definedGoal;

            if (!anyCMC) {
                // TODO: improve the detection of X in the "cmc**X" part to avoid clashing with other letters in the definition
                curGoal = definedGoal.replace("X", String.format("%d", goalCMC));
            }

            CardCollection listGoal = CardLists.getValidCards(ai.getCardsIn(ZoneType.Library), curGoal, ai, source, sa);

            if (!anyCMC) {
                listGoal = CardLists.getValidCards(listGoal, curGoal, source.getController(), source, sa);
            } else {
                listGoal = CardLists.getValidCards(listGoal, curGoal + (curGoal.contains(".") ? "+" : ".") + "cmcGE" + goalCMC, source.getController(), source, sa);
            }

            listGoal = CardLists.filter(listGoal, c -> {
                if (c.getType().isLegendary()) {
                    return !ai.isCardInPlay(c.getName());
                }
                return true;
            });

            if (!listGoal.isEmpty()) {
                // make sure we're upgrading sacCMC->goalCMC
                source.setSVar("AIPreferenceOverride", definedSac + (definedSac.contains(".") ? "+" : ".") + "cmcEQ" + sacCMC);
                return true;
            }
        }

        return false;
    }

    public AiAbilityDecision doReturnCommanderLogic(SpellAbility sa, Player ai) {
        @SuppressWarnings("unchecked")
        Map<AbilityKey, Object> originalParams = (Map<AbilityKey, Object>)sa.getReplacingObject(AbilityKey.OriginalParams);
        SpellAbility causeSa = (SpellAbility)originalParams.get(AbilityKey.Cause);
        SpellAbility causeSub = null;
        ZoneType destination = (ZoneType)originalParams.get(AbilityKey.Destination);

        if (destination == ZoneType.Hand) {
            // don't replace since its easier to cast it again
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        if (originalParams.get(AbilityKey.Affected) instanceof Card c &&
                c.getName().equals("Squee, the Immortal") && (destination == ZoneType.Graveyard || destination == ZoneType.Exile)) {
            // easier to recast it
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        if (causeSa != null && (causeSub = causeSa.getSubAbility()) != null) {
            ApiType subApi = causeSub.getApi();

            if (subApi == ApiType.ChangeZone
                    && "Exile".equals(causeSub.getParam("Origin")) && "Battlefield".equals(causeSub.getParam("Destination"))) {
                // A blink effect implemented using ChangeZone API
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            } else if (subApi == ApiType.DelayedTrigger) {
                SpellAbility exec = causeSub.getAdditionalAbility("Execute");
                if (exec != null && exec.getApi() == ApiType.ChangeZone
                        && "Exile".equals(exec.getParam("Origin")) && "Battlefield".equals(exec.getParam("Destination"))) {
                    // A blink effect implemented using a delayed trigger
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            } else if (sa.getReplacingObject(AbilityKey.Card).equals(causeSa.getHostCard()) && causeSa.getActivatingPlayer().equals(ai)) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        }

        // Normally we want the commander back in Command zone to recast it later
        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    public static AiAbilityDecision doExileCombatThreatLogic(final Player aiPlayer, final SpellAbility sa) {
        final Combat combat = aiPlayer.getGame().getCombat();

        if (combat == null) {
            return new AiAbilityDecision(0, AiPlayDecision.AnotherTime);
        }

        Card choice = null;
        int highestEval = -1;
        if (combat.getAttackingPlayer().isOpponentOf(aiPlayer)) {
            for (Card attacker : combat.getAttackers()) {
                if (sa.canTarget(attacker)) {
                    int eval = ComputerUtilCard.evaluateCreature(attacker);
                    if (combat.isUnblocked(attacker)) {
                        eval += 100; // TODO: make this smarter
                    }
                    if (eval > highestEval) {
                        highestEval = eval;
                        choice = attacker;
                    }
                }
            }
        } else {
            // either the current AI player or one of its teammates is attacking, the opponent(s) are blocking
            for (Card blocker : combat.getAllBlockers()) {
                if (sa.canTarget(blocker)) {
                    if (blocker.getController().isOpponentOf(aiPlayer)) { // TODO: unnecessary sanity check?
                        int eval = ComputerUtilCard.evaluateCreature(blocker);
                        if (eval > highestEval) {
                            highestEval = eval;
                            choice = blocker;
                        }
                    }
                }
            }
        }

        if (choice != null) {
            sa.getTargets().add(choice);
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
    }

    public static Card doExilePreferenceLogic(final Player aiPlayer, final SpellAbility sa, CardCollection fetchList) {
        // Filter by preference. If nothing is preferred, choose the best/worst/random target for the opponent
        // or for the AI depending on the settings. This logic must choose at least something if at all possible,
        // since it's called from chooseSingleCard.
        if (fetchList.isEmpty()) {
            return null; // there was nothing to choose at all
        }

        final Card host = sa.getHostCard();
        final String logic = sa.getParamOrDefault("AILogic", "");
        final String valid = logic.split(":")[1];
        final boolean isCurse = logic.contains("Curse");
        final boolean isOwnOnly = logic.contains("OwnOnly");
        final boolean isWorstChoice = logic.contains("Worst");
        final boolean isRandomChoice = logic.contains("Random");

        if (logic.endsWith("HighestCMC")) {
            return ComputerUtilCard.getMostExpensivePermanentAI(fetchList);
        } else if (logic.contains("MostProminent")) {
            CardCollection scanList = new CardCollection();
            if (logic.endsWith("OwnType")) {
                scanList.addAll(aiPlayer.getCardsIn(ZoneType.Library));
                scanList.addAll(aiPlayer.getCardsIn(ZoneType.Hand));
            } else if (logic.endsWith("OppType")) {
                // this assumes that the deck list is known to the AI before the match starts,
                // so it's possible to figure out what remains in library/hand if you know what's
                // in graveyard, exile, etc.
                scanList.addAll(aiPlayer.getOpponents().getCardsIn(ZoneType.Library));
                scanList.addAll(aiPlayer.getOpponents().getCardsIn(ZoneType.Hand));
            }

            if (logic.contains("NonLand")) {
                scanList = CardLists.filter(scanList, CardPredicates.NON_LANDS);
            }

            if (logic.contains("NonExiled")) {
                CardCollection exiledBy = new CardCollection();
                for (Card exiled : aiPlayer.getGame().getCardsIn(ZoneType.Exile)) {
                    if (exiled.getExiledWith() != null && exiled.getExiledWith().getName().equals(host.getName())) {
                        exiledBy.add(exiled);
                    }
                }
                scanList = CardLists.filter(scanList, card -> {
                    if (exiledBy.isEmpty()) {
                        return true;
                    }
                    for (Card c : exiledBy) {
                        return !c.getType().sharesCardTypeWith(card.getType());
                    }
                    return true;
                });
            }

            Set<CardType.CoreType> presentTypes = aiPlayer.getGame().getCardsIn(ZoneType.Graveyard).stream().flatMap(inGrave -> inGrave.getType().getCoreTypes().stream()).collect(Collectors.toSet());
            // EnumMap supplier: max() keeps the first entry on a count tie, and a plain groupingBy
            // HashMap iterates enum keys in identity-hash order, which varies per JVM run - so the
            // tie-broken max type (and which card gets fetched) flipped from run to run.
            final CardType.CoreType determinedMaxType = scanList.stream().flatMap(c -> c.getType().getCoreTypes().stream()).filter(presentTypes::contains)
                    .collect(Collectors.groupingBy(ct -> ct, () -> new EnumMap<>(CardType.CoreType.class), Collectors.counting()))
                    .entrySet().stream().max(Entry.comparingByValue()).orElse(Map.entry(CardType.CoreType.Land, 0l)).getKey();
            CardCollection preferredList = CardLists.filter(fetchList, card -> card.getType().hasType(determinedMaxType));
            CardCollection preferredOppList = CardLists.filter(preferredList, CardPredicates.isControlledByAnyOf(aiPlayer.getOpponents()));

            if (!preferredOppList.isEmpty()) {
                return Aggregates.random(preferredOppList);
            }
            if (!preferredList.isEmpty()) {
                return Aggregates.random(preferredList);
            }

            return Aggregates.random(fetchList);
        }

        CardCollection preferredList = CardLists.filter(fetchList, card -> {
            boolean playerPref = true;
            if (isCurse) {
                playerPref = card.getController().isOpponentOf(aiPlayer);
            } else if (isOwnOnly) {
                playerPref = card.getController().equals(aiPlayer) || !card.getController().isOpponentOf(aiPlayer);
            }

            if (!playerPref) {
                return false;
            }

            return card.isValid(valid, aiPlayer, host, sa); // for things like ExilePreference:Land.Basic
        });

        if (!preferredList.isEmpty()) {
            if (isRandomChoice) {
                return Aggregates.random(preferredList);
            }
            return isWorstChoice ? ComputerUtilCard.getWorstAI(preferredList) : ComputerUtilCard.getBestAI(preferredList);
        } else {
            if (isRandomChoice) {
                return Aggregates.random(preferredList);
            }
            return isWorstChoice ? ComputerUtilCard.getWorstAI(fetchList) : ComputerUtilCard.getBestAI(fetchList);
        }
    }

    private static boolean doExileSpellLogic(final Player ai, final SpellAbility sa, final boolean mandatory) {
        List<ApiType> dangerousApi = null;
        CardCollection spells = new CardCollection(ai.getGame().getStackZone().getCards());
        Collections.reverse(spells);
        if (!mandatory && !spells.isEmpty()) {
            spells = spells.subList(0, 1);
            spells = ComputerUtil.filterAITgts(sa, ai, spells, true);
            dangerousApi = Arrays.asList(ApiType.DealDamage, ApiType.DamageAll, ApiType.Destroy, ApiType.DestroyAll, ApiType.Sacrifice, ApiType.SacrificeAll);
        }

        for (Card c : spells) {
            SpellAbility topSA = ai.getGame().getStack().getSpellMatchingHost(c);
            if (topSA != null && (dangerousApi == null ||
                    (dangerousApi.contains(topSA.getApi()) && topSA.getActivatingPlayer().isOpponentOf(ai)))
                    && sa.canTarget(topSA)) {
                sa.resetTargets();
                sa.getTargets().add(topSA);
                return sa.isTargetNumberValid();
            }
        }
        return false;
    }

    private static CardCollection getSafeTargetsIfUnlessCostPaid(Player ai, SpellAbility sa, Iterable<Card> potentialTgts) {
        // Determines if the controller of each potential target can negate the ChangeZone effect
        // by paying the Unless cost. Returns the list of targets that can be saved that way.
        final Card source = sa.getHostCard();
        final CardCollection canBeSaved = new CardCollection();

        for (Card potentialTgt : potentialTgts) {
            String unlessCost = sa.hasParam("UnlessCost") ? sa.getParam("UnlessCost").trim() : null;

            if (unlessCost != null && !unlessCost.endsWith(">")) {
                Player opp = potentialTgt.getController();
                int usableManaSources = ComputerUtilMana.getAvailableManaEstimate(opp);

                int toPay;
                if (unlessCost.equals("X") && sa.getSVar(unlessCost).equals("Count$xPaid")) {
                    toPay = ComputerUtilCost.setMaxXValue(sa, ai, true);
                } else {
                    toPay = AbilityUtils.calculateAmount(source, unlessCost, sa);
                }

                if (toPay == 0 || toPay <= usableManaSources) {
                    canBeSaved.add(potentialTgt);
                }
            }
        }

        return canBeSaved;
    }

    private static void rememberBouncedThisTurn(Player ai, Card c) {
        AiCardMemory.rememberCard(ai, c, AiCardMemory.MemorySet.BOUNCED_THIS_TURN);
    }

    private static boolean isBouncedThisTurn(Player ai, Card c) {
        return AiCardMemory.isRememberedCard(ai, c, AiCardMemory.MemorySet.BOUNCED_THIS_TURN);
    }

    private static Card doBounceOwnTriggerLogic(Player ai, SpellAbility sa, CardCollection choices) {
        CardCollection unprefChoices = CardLists.filter(choices, c -> !c.isToken() && c.getOwner().equals(ai));
        // TODO check for threatened cards
        CardCollection prefChoices = CardLists.filter(unprefChoices, c -> c.hasETBTrigger(false));
        if (!prefChoices.isEmpty()) {
            return ComputerUtilCard.getBestAI(prefChoices);
        }
        if (!unprefChoices.isEmpty() && sa.getSubAbility() != null) {
            // some extra benefit like First Responder
            return ComputerUtilCard.getWorstAI(unprefChoices);
        }
        return null;
    }

    private static Card considerRamp(Player ai, SpellAbility sa, CardCollection choices, Card keycardFound) {
        // For cards that might fetch a land or other things, but really might need the land right now.
        // Do a rough check of available mana sources (lands on battlefield, other mana producers on battlefield,
        // and lands in hand) to decide whether to prioritize fetching a land.

        // Count non-land permanents on the battlefield that produce mana (e.g. mana rocks, dorks)
        int manaProducers = 0;
        for (Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (!c.getManaAbilities().isEmpty()) {
                manaProducers++;
            }
        }

        // Count lands in hand (they represent future mana sources we expect to play)
        int landsInHand = CardLists.filter(ai.getCardsIn(ZoneType.Hand), CardPredicates.LANDS).size();

        int totalManaSources = manaProducers + landsInHand;

        // Base threshold: below this many total mana sources we should prioritize getting a land
        int threshold = 4;

        // If we have a keycard target, also make sure we'll eventually have enough mana to cast it.
        // If the keycard's CMC is further than one land drop away from our current sources, keep ramping.
        if (keycardFound != null && keycardFound.getCMC() > totalManaSources + 1) {
            threshold = Math.max(threshold, keycardFound.getCMC() - 1);
        }

        // If we are below the threshold, look for a land in the available choices and prefer it
        if (totalManaSources < threshold) {
            Card manaFixing = basicManaFixing(ai, choices);
            if (manaFixing != null) {
                return manaFixing;
            }
        }

        // We have enough mana sources — let the caller use keycardFound (may be null, triggering fallthrough)
        return keycardFound;
    }

    @Override
    public boolean willPayUnlessCost(Player payer, SpellAbility sa, Cost cost, boolean alreadyPaid, FCollectionView<Player> payers) {
        if ("MoonlightBargain".equals(sa.getParam("UnlessAI"))) {
            // Moonlight Bargain: look at five, 2 life per card kept. The creature-upkeep rule below
            // would bin every land and noncreature card, and pays down to 4 life.
            return !alreadyPaid && SpecialCardAi.MoonlightBargain.willPay(payer, sa, cost);
        }
        final Card host = sa.getHostCard();

        int lifeLoss = 0;
        if (cost.hasSpecificCostType(CostDamage.class)) {
            if (!payer.canLoseLife()) {
                return true;
            }
            CostDamage damageCost = cost.getCostPartByType(CostDamage.class);
            lifeLoss = ComputerUtilCombat.predictDamageTo(payer, damageCost.getAbilityAmount(sa), host, false);
            if (lifeLoss == 0) {
                return true;
            }
        } else if (cost.hasSpecificCostType(CostPayLife.class)) {
            CostPayLife lifeCost = cost.getCostPartByType(CostPayLife.class);
            lifeLoss = lifeCost.getAbilityAmount(sa);
        }

        // Jolted Awake (dead-card batch 3, row 14): its {E} return is paid for an artifact card as
        // for a creature card. The creature rule below is for the life and damage "unless" costs
        // (lifeLoss is 0 for energy), and it refused every noncreature pick. Every other unless
        // payment takes exactly the path it took before.
        final boolean energyReturn = SpecialCardAi.JoltedAwake.isEnergyReturn(sa, cost);
        for (Card c : AbilityUtils.getDefinedCards(host, sa.getParam("Defined"), sa)) {
            if (c.isToken()) {
                return false;
            }
            if (energyReturn) {
                continue;
            }
            if (!c.isCreature() || c.getBasePower() < lifeLoss || payer.getLife() < lifeLoss * 2) { // costs use either pay 3 life or deal 3 damage
                return false;
            }
        }

        return super.willPayUnlessCost(payer, sa, cost, alreadyPaid, payers);
    }
}
