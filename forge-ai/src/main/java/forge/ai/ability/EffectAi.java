package forge.ai.ability;

import com.google.common.collect.Iterables;
import forge.ai.*;
import forge.game.CardTraitPredicates;
import forge.game.Game;
import forge.game.GameEntity;
import forge.game.ability.AbilityKey;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.*;
import forge.game.combat.Combat;
import forge.game.combat.CombatUtil;
import forge.game.cost.Cost;
import forge.game.cost.CostSacrifice;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.PlayerCollection;
import forge.game.replacement.ReplacementEffect;
import forge.game.replacement.ReplacementLayer;
import forge.game.replacement.ReplacementType;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.spellability.TargetRestrictions;
import forge.game.staticability.StaticAbilityMode;
import forge.game.zone.MagicStack;
import forge.game.zone.ZoneType;
import forge.util.FileSection;
import forge.util.MyRandom;
import forge.util.collect.FCollectionView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class EffectAi extends SpellAbilityAi {
    @Override
    protected AiAbilityDecision checkApiLogic(final Player ai, final SpellAbility sa) {
        if ("Hunter's Insight".equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Combat-damage card draw on an unblocked attacker. Routed before the
            // randomReturn roll: the card used to carry AI:RemoveDeck:All, so the
            // stock engine never evaluated it and never drew for it, and a
            // declining evaluation here draws no RNG either. Every other Effect
            // card takes exactly the path it took before this branch.
            return SpecialCardAi.HuntersInsight.consider(ai, sa);
        }
        if ("RideTheAvalanche".equals(sa.getParam("AILogic"))) {
            // A "next spell you cast this turn" pre-cast, and only worth its card in
            // front of a spell the AI is casting anyway: AiController.getSpellAbilityToPlay
            // offers it once it has chosen one, and the evaluator declines everywhere else.
            // Routed before the randomReturn roll: the card used to carry AI:RemoveDeck:All,
            // so the stock engine never evaluated it and never drew for it, and the
            // declining answer on an ordinary pass draws no RNG either. Only
            // ride_the_avalanche.txt carries this logic.
            return SpecialCardAi.RideTheAvalanche.consider(ai, sa);
        }
        if ("Hellish Rebuke".equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Punishes opposing attackers that connect with us. Routed before the
            // randomReturn roll: the card used to carry AI:RemoveDeck:All, so the
            // stock engine never evaluated it and never drew for it. Every other
            // Effect card takes exactly the path it took before this branch.
            return SpecialCardAi.HellishRebuke.consider(ai, sa);
        }
        if ("MasterWarcraft".equals(sa.getParam("AILogic"))) {
            // We choose every attack and every block this turn. Routed before the
            // randomReturn roll: the card used to carry AI:RemoveDeck:All, so the
            // stock engine never evaluated it and never drew for it, and a declining
            // evaluation here draws no RNG either. Every other Effect card takes
            // exactly the path it took before this branch.
            return SpecialCardAi.MasterWarcraft.consider(ai, sa);
        }
        if ("Chainer, Nightmare Adept".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !sa.isCopiedTrait()
                && SpecialCardAi.ChainerNightmareAdept.hostIsChainer(sa)) {
            // "Discard a card: You may cast a creature spell from your graveyard this turn."
            // Routed before the randomReturn roll: the card used to carry AI:RemoveDeck:All, so
            // AiController.getSpellAbilityToPlay stripped this ability for every controller (its
            // owner and a thief alike) and the stock engine never drew for it; every refusal in
            // the evaluator draws no RNG either. Only the abilities that filter stripped come here:
            // a copy borrowed through GainsAbilitiesOf (isCopiedTrait) or a Clone's copy (its host's
            // paper rules are the Clone's) was filtered on its own host's hint, never Chainer's, so
            // A drew the roll for it whenever it got this far, and it keeps that stock path. Every
            // other Effect card takes exactly the path it took before this branch.
            return SpecialCardAi.ChainerNightmareAdept.consider(ai, sa);
        }
        if (SpecialCardAi.ManifoldKey.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Manifold Key's "{3}, {T}: Target creature can't be blocked this turn." (AILogic$
            // MakeUnblockable). Routed before the randomReturn roll: the card used to carry
            // AI:RemoveDeck:All, so the stock engine never evaluated it and never drew for it, and
            // the evaluator's window and mana declines draw no RNG either. Every other Effect card
            // (the 54 other MakeUnblockable scripts included) takes exactly the path it took before
            // this branch.
            return SpecialCardAi.ManifoldKey.considerUnblockable(ai, sa);
        }
        if (SpecialCardAi.RiteOfHarmony.isPending(sa)) {
            // Rite of Harmony, offered by AiController.getSpellAbilityToPlay in front of the spell
            // the AI already chose (RiteOfHarmony.findPreCast). Only that consult, on the game
            // thread, sees PENDING: it is a consult the stock engine never made, so it draws
            // nothing. Every ordinary consult (the "Game AI Eval" thread, PENDING null), every
            // direct canPlaySa caller and every Play-effect cast takes the stock path below
            // unchanged: the randomReturn roll, then the no-AILogic CantPlayAi, the one draw the
            // stock engine made for this unhinted card.
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        if (SpecialCardAi.HighTide.isPending(sa)) {
            // High Tide (dead-card batch 4, row 8, part 8A), offered by AiController.getSpellAbilityToPlay
            // (HighTide.findPreCast) on the game thread in place of the play the AI chose. Only that consult
            // sees PENDING: it is one the stock engine never made (AI:RemoveDeck:All keeps the card off the
            // playable list, and no G3 case readmits it), so it draws nothing. Every other consult - ManaAi's
            // ritual probe and the other direct canPlaySa callers (Nykthos' devotion scan skips the hinted card
            // since W4's 74N), Play-effect casts (Jeleva's) and copies - takes the stock path below unchanged:
            // the randomReturn roll, then the no-AILogic CantPlayAi.
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        final Game game = ai.getGame();
        final PhaseHandler phase = game.getPhaseHandler();
        boolean randomReturn = MyRandom.getRandom().nextFloat() <= .6667;
        String logic = "";

        if (SpecialCardAi.RightOfVengeance.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Dead-card batch 5, row 50: destroys each creature that deals combat damage to us this turn and gives
            // us a 2/1 haste Warrior for it. The no-AILogic fallthrough below refused it at every consult. Routed
            // after the randomReturn roll: the card has no RemoveDeck hint, so the stock engine evaluated it and drew
            // here before refusing, and every exit of the evaluator before its combat predictions draws nothing more.
            // A name gate, not an AILogic$, so doTriggerNoCost's AILogic pre-call never runs for it. Every other
            // Effect card takes exactly the path it took before this branch.
            return SpecialCardAi.RightOfVengeance.consider(ai, sa);
        }

        if (SpecialCardAi.BorneUponAWind.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // "You may cast spells this turn as though they had flash. Draw a card." The no-AILogic
            // fallthrough below refused it at every consult (dead-card batch 4, row 18). Routed after
            // the randomReturn roll: the card has no RemoveDeck hint, so the stock engine evaluated it
            // and drew here before refusing, and every decline in the evaluator draws nothing more.
            // Only our own hand cast is judged; a Play-effect cast (Jeleva's theft) or a copy gets
            // the stock CantPlayAi there. Every other Effect card takes exactly the path it took
            // before this branch.
            return SpecialCardAi.BorneUponAWind.consider(ai, sa);
        }

        if ("Heroic Sacrifice".equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Own-creature damage magnet. Routed after the randomReturn roll: the
            // card has no RemoveDeck hint, so the stock engine evaluated it and drew
            // here before refusing at the no-AILogic fallthrough below. Every other
            // Effect card takes exactly the path it took before this branch.
            return SpecialCardAi.HeroicSacrifice.consider(ai, sa);
        }

        if ("Open into Wonder".equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // X is the TARGET COUNT here (TargetMin$ X | TargetMax$ X, SVar:X:Count$xPaid).
            // The AILogic$ Pump branch below adds exactly one target and never announces X,
            // so the AI paid {U}{U} at X = 0 and MagicStack.add dropped the spell for an
            // illegal target count, stranding the card in the Stack zone for the rest of
            // the game. Routed after the randomReturn roll: the card has no RemoveDeck
            // hint, so the stock engine evaluated it and drew here before reaching that
            // branch. Every other Effect card takes exactly the path it took before this
            // branch.
            return SpecialCardAi.OpenIntoWonder.consider(ai, sa);
        }

        if ("Theoretical Duplication".equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Copies every nontoken creature that enters under an opponent's control this
            // turn. The no-AILogic fallthrough below refused it every time. Routed after the
            // randomReturn roll: the card has no RemoveDeck hint, so the stock engine evaluated
            // it and drew here before refusing, and the evaluator draws no RNG. A name gate, not
            // an AILogic$, so doTriggerNoCost's AILogic pre-call never runs for it and a
            // Play-effect theft (Jeleva) still draws exactly one roll. Every other Effect card
            // takes exactly the path it took before this branch.
            return SpecialCardAi.TheoreticalDuplication.consider(ai, sa);
        }

        if ("Don't Blink".equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Shuffles away the creatures that enter from exile or after being cast from exile
            // this turn. The no-AILogic fallthrough below refused it every time. Routed after the
            // randomReturn roll: the card has no RemoveDeck hint, so the stock engine evaluated
            // it and drew here before refusing, and the evaluator draws no RNG. A name gate, not
            // an AILogic$, so doTriggerNoCost's AILogic pre-call never runs for it. Every other
            // Effect card takes exactly the path it took before this branch.
            return SpecialCardAi.DontBlink.consider(ai, sa);
        }

        if (SpecialCardAi.Indulge.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Indulge // Excess: "Whenever a creature you control attacks this turn, create a 1/1
            // ... token that's tapped and attacking." The no-AILogic fallthrough below refused it
            // every time. getAbilitySourceName is the split card's combined (Original-state) name,
            // and only the Indulge half is an Effect SA (Excess is ApiType Token, TokenAi), so this
            // reaches Indulge alone. Routed after the randomReturn roll: the card has no RemoveDeck
            // hint, so the stock engine evaluated it and drew here before refusing, and the
            // evaluator draws nothing from the game's stream (its attack simulation runs on a side
            // stream). A name gate, not an AILogic$, so doTriggerNoCost's AILogic pre-call never
            // runs for it. Every other Effect card takes exactly the path it took before this
            // branch.
            return SpecialCardAi.Indulge.consider(ai, sa);
        }

        if (SpecialCardAi.HustleBustle.isOwnHandCast(ai, sa, ApiType.Effect)) {
            // Hustle // Bustle, the Hustle half: "Target creature attacks or blocks this turn if able."
            // (dead-card batch 3, row 98). The generic RememberObjects/StaticAbilities branch below knows no
            // MustAttack or MustBlock mode and refused it at every consult. Routed after the randomReturn
            // roll: the card has no RemoveDeck hint, so the stock engine evaluated it and drew here before
            // refusing, and every refusal in the evaluator draws nothing more. The key is the owner's own
            // hand cast behind canPlayAndPayFor's split-state host switch (rule B3-2), so direct canPlaySa
            // callers, thefts, copies and Play-effect casts (doTriggerNoCost's own branch) keep the stock
            // path. Every other Effect card takes exactly the path it took before this branch.
            return SpecialCardAi.HustleBustle.considerHustle(ai, sa);
        }

        if (SpecialCardAi.TeferisReproach.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // "Choose target opponent. Until that player's next turn, they gain protection from
            // everything and their life total can't change. All nonland permanents they control
            // phase out." The no-AILogic fallthrough below refused it every time. Routed after the
            // randomReturn roll: the card has no RemoveDeck hint, so the stock engine evaluated it
            // and drew here before refusing, and every refusal in the evaluator draws no RNG. A name
            // gate, not AILogic$ Fog: FogAi's lifeInDanger rolls at every opponent declare-blockers
            // consult, and the Fog branch and the tail below target the first opponent, not the
            // attacker. Every other Effect card takes exactly the path it took before this branch.
            return SpecialCardAi.TeferisReproach.consider(ai, sa);
        }

        if (SpecialCardAi.FlareOfFortitude.handles(sa)) {
            // "Until end of turn, your life total can't change, and permanents you control gain
            // hexproof and indestructible" ({2}{W}{W}, or sacrifice a nontoken white creature rather
            // than pay its mana cost). The no-AILogic fallthrough below refused both variants at every
            // priority. Routed after the randomReturn roll: the card has no RemoveDeck hint, so the
            // stock engine evaluated it and drew here (once per variant) before refusing, and every
            // refusal in the evaluator draws nothing. A name gate, not an AILogic$, so doTriggerNoCost's
            // AILogic pre-call never runs for it and a Play-effect theft (Jeleva) still draws exactly
            // one roll. Every other Effect card takes exactly the path it took before this branch.
            return SpecialCardAi.FlareOfFortitude.consider(ai, sa);
        }

        if (SpecialCardAi.IsengardUnleashed.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // "Damage can't be prevented this turn. If a source you control would deal damage this turn to
            // an opponent or a permanent an opponent controls, it deals triple that damage instead."
            // (flashback {4}{R}{R}{R}). The no-AILogic fallthrough below refused it at every priority, for
            // the hand cast, the flashback cast and Play-effect casts (Lorehold's miracle) alike. Routed
            // after the randomReturn roll: the card has no RemoveDeck hint, so the stock engine evaluated it
            // and drew here before refusing, and every refusal in the evaluator draws nothing more from the
            // game's stream (its combat simulation runs on a side stream). A name gate, not an AILogic$, so
            // doTriggerNoCost's AILogic pre-call never runs for it and a Play-effect cast still draws exactly
            // one roll. Every other Effect card takes exactly the path it took before this branch.
            return SpecialCardAi.IsengardUnleashed.consider(ai, sa);
        }

        if (SpecialCardAi.ChronomanticEscape.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Dead-card batch 5, row 21: "until your next turn, creatures can't attack you", then the card suspends
            // itself. The no-AILogic fallthrough below refused every cast. Routed after the randomReturn roll: the
            // card has no RemoveDeck hint, so the stock engine evaluated it and drew here before refusing, and every
            // refusal in the evaluator draws nothing more. A name gate, not an AILogic$, so doTriggerNoCost's AILogic
            // pre-call never runs for it and the free recast from suspend still draws exactly one roll. Every other
            // Effect card takes exactly the path it took before this branch.
            return SpecialCardAi.ChronomanticEscape.consider(ai, sa);
        }

        if (SpecialCardAi.JacesMachinations.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Dead-card batch 6, row 23: an instant-speed 8-loyalty Jace token, cast in the opponent's end step before
            // our turn. The no-AILogic fallthrough below refused it at every consult. Routed after the randomReturn roll:
            // the card has no RemoveDeck hint, so the stock engine evaluated it and drew here before refusing, and every
            // refusal in the evaluator draws nothing more. A name gate, not an AILogic$, so doTriggerNoCost's AILogic
            // pre-call never runs for it. Every other Effect card takes exactly the path it took before this branch.
            return SpecialCardAi.JacesMachinations.consider(ai, sa);
        }

        if (sa.hasParam("AILogic")) {
            logic = sa.getParam("AILogic");
            if (logic.equals("BeginningOfOppTurn")) {
                if (!phase.getPlayerTurn().isOpponentOf(ai) || phase.getPhase().isAfter(PhaseType.DRAW)) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                randomReturn = true;
            } else if (logic.equals("KeepOppCreatsLandsTapped")) {
                for (Player opp : ai.getOpponents()) {
                    boolean worthHolding = false;
                    CardCollectionView oppCreatsLands = CardLists.filter(opp.getCardsIn(ZoneType.Battlefield),
                            CardPredicates.LANDS.or(CardPredicates.CREATURES));
                    CardCollectionView oppCreatsLandsTapped = CardLists.filter(oppCreatsLands, CardPredicates.TAPPED);

                    if (oppCreatsLandsTapped.size() >= 3 || oppCreatsLands.size() == oppCreatsLandsTapped.size()) {
                        worthHolding = true;
                    }
                    if (!worthHolding) {
                        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                    }
                    randomReturn = true;
                }
            } else if (logic.equals("RestrictBlocking")) {
                if (!phase.isPlayerTurn(ai) || phase.getPhase().isBefore(PhaseType.COMBAT_BEGIN)
                        || phase.getPhase().isAfter(PhaseType.COMBAT_DECLARE_ATTACKERS)) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }

                if (sa.getPayCosts().getTotalMana().countX() > 0 && sa.getHostCard().getSVar("X").equals("Count$xPaid")) {
                    // Set PayX here to half the remaining mana to allow for Main 2 and other combat shenanigans.
                    final int xPay = ComputerUtilMana.determineLeftoverMana(sa, ai, sa.isTrigger()) / 2;
                    if (xPay == 0) {
                        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                    }
                    sa.setXManaCostPaid(xPay);
                }

                Player opp = ai.getStrongestOpponent();
                List<Card> possibleAttackers = ai.getCreaturesInPlay();
                List<Card> possibleBlockers = opp.getCreaturesInPlay();
                possibleBlockers = CardLists.filter(possibleBlockers, CardPredicates.UNTAPPED);
                final Combat combat = game.getCombat();
                int oppLife = opp.getLife();
                int potentialDmg = 0;
                List<Card> currentAttackers = new ArrayList<>();

                if (possibleBlockers.isEmpty()) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }

                for (final Card creat : possibleAttackers) {
                    if (CombatUtil.canAttack(creat, opp) && possibleBlockers.size() > 1) {
                        potentialDmg += creat.getCurrentPower();
                        if (potentialDmg >= oppLife) {
                            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                        }
                    }
                    if (combat != null && combat.isAttacking(creat)) {
                        currentAttackers.add(creat);
                    }
                }

                if (currentAttackers.size() > possibleBlockers.size()) {
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                }
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            } else if (logic.equals("Fog")) {
                FogAi fogAi = new FogAi();
                if (!fogAi.canPlay(ai, sa).willingToPlay()) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                // Take the Bait hands the attacker a second combat: attack triggers,
                // annihilator and unpreventable damage all run again, so a fog that
                // leaves us at 1-3 life can turn survival into death. Only take it when
                // this combat would kill us. Draws no RNG; false without a combat.
                if ("Take the Bait".equals(ComputerUtilAbility.getAbilitySourceName(sa))
                        && !ComputerUtilCombat.lifeInSeriousDanger(ai, game.getCombat())) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }

                final TargetRestrictions tgt = sa.getTargetRestrictions();
                if (tgt != null) {
                    sa.resetTargets();
                    if (tgt.canOnlyTgtOpponent()) {
                        boolean canTgt = false;

                        for (Player opp2 : ai.getOpponents()) {
                            if (sa.canTarget(opp2)) {
                                sa.getTargets().add(opp2);
                                canTgt = true;
                                break;
                            }
                        }

                        if (!canTgt) {
                            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                        }
                    } else {
                        Combat combat = game.getCombat();
                        List<Card> list = combat.getAttackers();
                        list = CardLists.getTargetableCards(list, sa);
                        list = CardLists.filter(list, c -> ai.equals(combat.getDefenderPlayerByAttacker(c)));
                        Card target = ComputerUtilCard.getBestCreatureAI(list);
                        if (target == null) {
                            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                        }
                        sa.getTargets().add(target);
                    }
                }
                randomReturn = true;
            } else if (logic.equals("ChainVeil")) {
                if (!phase.isPlayerTurn(ai) || !phase.getPhase().equals(PhaseType.MAIN2) || ai.getPlaneswalkersInPlay().isEmpty()) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                randomReturn = true;
            } else if (logic.equals("SecretTunnel")) {
                randomReturn = false;
                if (phase.is(PhaseType.COMBAT_BEGIN, ai)) {
                    for (String s : CardFactoryUtil.getMostProminentCreatureType(ai.getCreaturesInPlay())) {
                        CardCollection typedCards = CardLists.filter(ai.getCreaturesInPlay(), CardPredicates.isType(s));
                        if (typedCards.size() >= 2) {
                            Card tgt1 = typedCards.get(0);
                            Card tgt2 = typedCards.get(1);
                            if (ComputerUtilCard.doesCreatureAttackAI(ai, tgt1) || ComputerUtilCard.doesCreatureAttackAI(ai, tgt2)) {
                                sa.getTargets().add(tgt1);
                                sa.getTargets().add(tgt2);
                                randomReturn = true;
                                break;
                            }
                        }
                    }
                }
            } else if (logic.equals("WillCastCreature") && ai.isAI()) {
                AiController aic = ((PlayerControllerAi) ai.getController()).getAi();
                SpellAbility saCreature = aic.predictSpellToCastInMain2(ApiType.PermanentNoncreature);
                randomReturn = saCreature != null;
            } else if (logic.equals("Always")) {
                randomReturn = true;
            } else if (logic.equals("CombatDamageToughness")) {
                // The Kingpin of Crime: pay life when the attackers that deal damage equal to their toughness add real damage (#10922)
                final forge.game.combat.Combat combat = game.getCombat();
                if (combat == null || ai.getLife() <= 8) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                int extra = 0;
                for (final Card atk : combat.getAttackers()) {
                    if (atk.getController().equals(ai) && atk.getNetPower() < atk.getNetToughness()) {
                        extra += atk.getNetToughness() - atk.getNetPower();
                    }
                }
                randomReturn = extra >= 3;
            } else if (logic.equals("Main1")) {
                if (phase.getPhase().isBefore(PhaseType.MAIN1)) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                randomReturn = true;
            } else if (logic.equals("Main2")) {
                if (phase.getPhase().isBefore(PhaseType.MAIN2)) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                randomReturn = true;
            } else if (logic.equals("Evasion")) {
                if (!phase.isPlayerTurn(ai)) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }

                boolean shouldPlay = false;

                List<Card> comp = ai.getCreaturesInPlay();

                for (final Player opp : ai.getOpponents()) {
                    List<Card> human = opp.getCreaturesInPlay();

                    // only count creatures that can attack or block
                    comp = CardLists.filter(comp, c -> CombatUtil.canAttack(c, opp));
                    if (comp.size() < 2) {
                        continue;
                    }
                    final List<Card> attackers = comp;
                    human = CardLists.filter(human, c -> CombatUtil.canBlockAtLeastOne(c, attackers));
                    if (human.isEmpty()) {
                        continue;
                    }

                    shouldPlay = true;
                    break;
                }

                return shouldPlay ? new AiAbilityDecision(100, AiPlayDecision.WillPlay) : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            } else if (logic.equals("RedirectSpellDamageFromPlayer")) {
                if (game.getStack().isEmpty()) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                boolean threatened = false;
                for (final SpellAbilityStackInstance stackInst : game.getStack()) {
                    if (!stackInst.isSpell()) {
                        continue;
                    }
                    SpellAbility stackSpellAbility = stackInst.getSpellAbility();
                    if (stackSpellAbility.getApi() == ApiType.DealDamage) {
                        final SpellAbility saTargeting = stackSpellAbility.getSATargetingPlayer();
                        if (saTargeting != null && Iterables.contains(saTargeting.getTargets().getTargetPlayers(), ai)) {
                            threatened = true;
                        }
                    }
                }
                randomReturn = threatened;
            } else if (logic.equals("Prevent")) { // prevent burn spell from opponent
                if (game.getStack().isEmpty()) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                final SpellAbility saTop = game.getStack().peekAbility();
                final Card host = saTop.getHostCard();
                if (saTop.getActivatingPlayer() != ai // from opponent
                        && host.canDamagePrevented(null, false) // no prevent damage
                        && (host.isInstant() || host.isSorcery())
                        && !host.hasKeyword("Prevent all damage that would be dealt by CARDNAME.")) { // valid target
                    final ApiType type = saTop.getApi();
                    if (type == ApiType.DealDamage || type == ApiType.DamageAll) { // burn spell
                        sa.getTargets().add(saTop);
                        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                    }
                }
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            } else if (logic.equals("NoGain")) {
                // basic logic to cancel GainLife on stack
                if (!game.getStack().isEmpty()) {
                    SpellAbility topStack = game.getStack().peekAbility();
                    final Player activator = topStack.getActivatingPlayer();
                    if (activator.isOpponentOf(ai) && activator.canGainLife()) {
                        while (topStack != null) {
                            if (topStack.getApi() == ApiType.GainLife) {
                                if ("You".equals(topStack.getParam("Defined")) || topStack.isTargeting(activator) || (!topStack.usesTargeting() && !topStack.hasParam("Defined"))) {
                                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                                }
                            } else if (topStack.getApi() == ApiType.DealDamage && topStack.getHostCard().hasKeyword(Keyword.LIFELINK)) {
                                Card host = topStack.getHostCard();
                                for (GameEntity target : topStack.getTargets().getTargetEntities()) {
                                    if (ComputerUtilCombat.predictDamageTo(target,
                                            AbilityUtils.calculateAmount(host, topStack.getParam("NumDmg"), topStack), host, false) > 0) {
                                        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                                    }
                                }
                            }
                            topStack = topStack.getSubAbility();
                        }
                    }
                }
                // also check for combat lifelink
                if (game.getPhaseHandler().is(PhaseType.COMBAT_DECLARE_BLOCKERS)) {
                    final Combat combat = ai.getGame().getCombat();
                    final Player attackingPlayer = combat.getAttackingPlayer();
                    if (attackingPlayer.isOpponentOf(ai) && attackingPlayer.canGainLife()) {
                        if (ComputerUtilCombat.checkAttackerLifelinkDamage(combat) > 0) {
                            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                        }
                    }
                }
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            } else if (logic.equals("NonCastCreature")) {
                // TODO: add support for more cases with more convoluted API setups
                if (opponentPutsCreatureOntoBattlefield(ai)) {
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                }
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            } else if (logic.equals("Fight")) {
                return FightAi.canFight(ai, sa, 0, 0);
            } else if (logic.equals("Pump")) {
                sa.resetTargets();
                List<Card> options = CardUtil.getValidCardsToTarget(sa);
                options = CardLists.filterControlledBy(options, ai);
                if (sa.getPayCosts().hasTapCost()) {
                    options.remove(sa.getHostCard());
                }
                if (!options.isEmpty() && phase.isPlayerTurn(ai) && phase.getPhase().isBefore(PhaseType.COMBAT_DECLARE_BLOCKERS)) {
                    sa.getTargets().add(ComputerUtilCard.getBestCreatureAI(options));
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                }
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            } else if (logic.equals("MakeUnblockable")) {
                sa.resetTargets();
                return makeUnblockable(ai, sa, new CardCollection(CardUtil.getValidCardsToTarget(sa)), true);
            } else if (logic.equals("Burn")) {
                SpellAbility burn = sa.getSubAbility();
                return SpellApiToAi.Converter.get(burn).canPlayWithSubs(ai, burn).willingToPlay() ? new AiAbilityDecision(100, AiPlayDecision.WillPlay) : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            } else if (logic.equals("CracklingSpellslinger")) {
                // Crackling Spellslinger's ETB storm grant. Routed after the randomReturn
                // roll: the card has no RemoveDeck hint, so the stock engine evaluated this
                // sub and drew here before refusing at the no-AILogic fallthrough.
                // doTriggerNoCost skips its AILogic pre-call for this logic, so a consult
                // still draws exactly once.
                return SpecialCardAi.CracklingSpellslinger.consider(ai, sa) ? new AiAbilityDecision(100, AiPlayDecision.WillPlay) : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            } else if (logic.equals("CraftyCutpurse")) {
                // Crafty Cutpurse's ETB. Routed after the randomReturn roll: the card has
                // no RemoveDeck hint, so the stock engine evaluated this sub and drew here
                // before refusing at the no-AILogic fallthrough. doTriggerNoCost skips its
                // AILogic pre-call for this logic, so a consult still draws exactly once.
                return SpecialCardAi.CraftyCutpurse.consider(ai, sa);
            } else if (logic.equals("ElectricSeaweed")) {
                // Electric Seaweed's ETB. Routed after the randomReturn roll: the card has
                // no RemoveDeck hint, so the stock engine evaluated this sub and drew here
                // before refusing at the no-AILogic fallthrough. doTriggerNoCost runs this
                // logic's consult once, so a consult still draws exactly once.
                return SpecialCardAi.ElectricSeaweed.consider(ai, sa);
            } else if (logic.equals("CosmicIntervention")) {
                // Cosmic Intervention, hand and foretold casts alike (the foretold SA is a
                // copy that keeps AILogic). Routed after the randomReturn roll: the card has
                // no RemoveDeck hint, so the stock engine evaluated it and drew here before
                // refusing at the no-AILogic fallthrough. doTriggerNoCost skips its AILogic
                // pre-call for this logic, so a free-cast consult still draws exactly once.
                return SpecialCardAi.CosmicIntervention.consider(ai, sa);
            } else if (logic.equals("YawgmothsWill")) {
                return SpecialCardAi.YawgmothsWill.consider(ai, sa) ? new AiAbilityDecision(100, AiPlayDecision.WillPlay) : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            } else if (logic.startsWith("NeedCreatures")) {
                // TODO convert to AiCheckSVar
                if (ai.getCreaturesInPlay().isEmpty()) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                if (logic.contains(":")) {
                    String[] k = logic.split(":");
                    int i = Integer.parseInt(k[1]);
                    return ai.getCreaturesInPlay().size() >= i ? new AiAbilityDecision(100, AiPlayDecision.WillPlay) : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            } else if (logic.equals("PeaceTalks")) {
                Player nextPlayer = game.getNextPlayerAfter(ai);

                // If opponent doesn't have creatures, preventing attacks don't mean as much
                if (nextPlayer.getCreaturesInPlay().isEmpty()) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }

                // Only cast Peace Talks after you attack just in case you have creatures
                if (!phase.is(PhaseType.MAIN2)) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }

                // Create a pseudo combat and see if my life is in danger
                return randomReturn ? new AiAbilityDecision(100, AiPlayDecision.WillPlay) : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            } else if (logic.equals("Bribe")) {
                Card host = sa.getHostCard();
                Combat combat = game.getCombat();
                if (combat != null && combat.isAttacking(host, ai) && !combat.isBlocked(host)
                        && phase.is(PhaseType.COMBAT_DECLARE_BLOCKERS)
                        && !host.getAbilityActivatedThisTurn().getActivators(sa).contains(ai)) {
                    // ideally needs once per combat or something
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                }
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            } else if (logic.equals("CantRegenerate")) {
                if (sa.usesTargeting()) {
                    CardCollection list = CardLists.getTargetableCards(ai.getOpponents().getCardsIn(ZoneType.Battlefield), sa);
                    list = CardLists.filter(list, Card::canBeDestroyed, input -> {
                        Map<AbilityKey, Object> runParams = AbilityKey.mapFromAffected(input);
                        runParams.put(AbilityKey.Regeneration, true);
                        List<ReplacementEffect> repDestroyList = game.getReplacementHandler().getReplacementList(ReplacementType.Destroy, runParams, ReplacementLayer.Other);
                        // no Destroy Replacement, or one non-Regeneration one like Totem-Armor
                        if (repDestroyList.isEmpty() || repDestroyList.stream().anyMatch(CardTraitPredicates.hasParam("Regeneration").negate())) {
                            return false;
                        }

                        if (cantRegenerateCheckCombat(input) || cantRegenerateCheckStack(input)) {
                            return true;
                        }

                        return false;
                    });

                    if (list.isEmpty()) {
                        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                    }
                    // TODO check Stack for Effects that would destroy the selected card?
                    sa.getTargets().add(ComputerUtilCard.getBestAI(list));
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                } else if (sa.getParent() != null) {
                    // sub ability should be okay
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                } else if ("Self".equals(sa.getParam("RememberObjects"))) {
                    // the ones affecting itself are Nimbus cards, were opponent can activate this effect
                    Card host = sa.getHostCard();
                    if (!host.canBeDestroyed()) {
                        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                    }

                    Map<AbilityKey, Object> runParams = AbilityKey.mapFromAffected(sa.getHostCard());
                    runParams.put(AbilityKey.Regeneration, true);
                    List<ReplacementEffect> repDestroyList = game.getReplacementHandler().getReplacementList(ReplacementType.Destroy, runParams, ReplacementLayer.Other);
                    // no Destroy Replacement, or one non-Regeneration one like Totem-Armor
                    if (repDestroyList.isEmpty() || repDestroyList.stream().anyMatch(CardTraitPredicates.hasParam("Regeneration").negate())) {
                        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                    }

                    if (cantRegenerateCheckCombat(host) || cantRegenerateCheckStack(host)) {
                        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                    }

                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            }
        } else if (sa.hasParam("RememberObjects") && sa.hasParam("StaticAbilities")) { //generic
            boolean cantAttack = false;
            boolean cantBlock = false;
            boolean cantActivate = false;
            boolean hasMayPlayFromGrave = false;
            String duration = sa.getParam("Duration");
            String matchStr = "Card.IsRemembered";

            for (String st : sa.getParam("StaticAbilities").split(",")) {
                Map<String, String> params = FileSection.parseToMap(sa.getSVar(st), FileSection.DOLLAR_SIGN_KV_SEPARATOR);
                Set<StaticAbilityMode> modes = StaticAbilityMode.setValueOf(params.get("Mode"));

                if (modes.contains(StaticAbilityMode.CantAttack) && matchStr.equals(params.get("ValidCard"))) {
                    cantAttack = true;
                }
                if (modes.contains(StaticAbilityMode.CantBlock) && matchStr.equals(params.get("ValidCard"))) {
                    cantBlock = true;
                }
                if (modes.contains(StaticAbilityMode.CantBlockBy) && matchStr.equals(params.get("ValidBlocker"))) {
                    cantBlock = true;
                }
                if (modes.contains(StaticAbilityMode.CantBeActivated) && matchStr.equals(params.get("ValidCard"))) {
                    cantActivate = true;
                }
                if ("True".equalsIgnoreCase(params.getOrDefault("MayPlay", "False"))
                        && "Graveyard".equalsIgnoreCase(params.getOrDefault("AffectedZone", ""))) {
                    hasMayPlayFromGrave = true;
                    break;
                }
            }

            if (hasMayPlayFromGrave && sa.usesTargeting()) {
                List<Card> targetables = CardUtil.getValidCardsToTarget(sa);

                if (!phase.isPlayerTurn(ai) && phase.is(PhaseType.COMBAT_DECLARE_ATTACKERS)) {
                    Combat combat = game.getCombat();
                    CardCollection attackersVsAi = combat.getAttackersOf(ai);
                    if (!attackersVsAi.isEmpty()) {
                        CardCollection flashCreatures = CardLists.filter(targetables, c -> c.isCreature() && c.hasKeyword(Keyword.FLASH));

                        Card bestBlocker = null;
                        for (Card attacker : attackersVsAi) {
                            for (Card blocker : flashCreatures) {
                                SpellAbility castSa = blocker.getFirstSpellAbility();
                                if (castSa == null || !ComputerUtilMana.canPayManaCost(castSa, ai, sa.getPayCosts().getTotalMana().getCMC(), false)) {
                                    continue;
                                }

                                boolean blockerDies = ComputerUtilCombat.canDestroyBlocker(ai, blocker, attacker, combat, false);
                                boolean attackerDies = ComputerUtilCombat.canDestroyAttacker(ai, attacker, blocker, combat, false);

                                if (attackerDies || !blockerDies) {
                                    bestBlocker = blocker;
                                    break;
                                }
                            }
                            if (bestBlocker != null) break;
                        }

                        if (bestBlocker != null) {
                            sa.resetTargets();
                            sa.getTargets().add(bestBlocker);
                            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                        }
                        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                    }
                }

                if (!ComputerUtil.targetPlayableSpellCard(ai, targetables, sa, false, false)) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }

            if (isSelfUnblockableEffect(sa) && !cantAttack && !cantBlock && !cantActivate) {
                return makeUnblockable(ai, sa, new CardCollection(sa.getHostCard()), false);
            }

            // TODO add more cases later
            if (!cantAttack && !cantBlock && !cantActivate) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }

            if (cantBlock && duration == null && phase.isPlayerTurn(ai) && !phase.getPhase().isBefore(PhaseType.COMBAT_DECLARE_BLOCKERS)) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }

            if (sa.usesTargeting()) {
                final Player opp = AiAttackController.choosePreferredDefenderPlayer(ai);

                CardCollection list = new CardCollection(CardUtil.getValidCardsToTarget(sa));

                list = ComputerUtil.filterAITgts(sa, ai, list, true);

                if (list.isEmpty()) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }

                List<Card> oppCreatures = CardLists.filterAsList(list, c -> c.isCreature() && c.getController().isOpponentOf(ai));

                List<Card> oppWithAbilities = CardLists.filterAsList(list, c -> !c.isCreature() && c.getController().isOpponentOf(ai) && c.getSpellAbilities().anyMatch(SpellAbility::isActivatedAbility));

                if (cantAttack || cantBlock) {
                    if (oppCreatures.isEmpty()) {
                        if (!cantActivate || oppWithAbilities.isEmpty()) {
                            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                        }
                    }
                }

                while (sa.canAddMoreTarget()) {
                    Card choice = null;
                    if (cantAttack && cantBlock && !oppCreatures.isEmpty()) {
                        Card primeTarget = ComputerUtil.getKilledByTargeting(sa, oppCreatures);
                        if (primeTarget != null) {
                            choice = primeTarget;
                        } else if (phase.isPlayerTurn(ai) && phase.getPhase().isBefore(PhaseType.COMBAT_DECLARE_BLOCKERS)) {
                            // Tap creatures possible blockers before combat during AI's turn.
                            List<Card> attackers;
                            if (phase.getPhase().isAfter(PhaseType.COMBAT_DECLARE_ATTACKERS)) {
                                //Combat has already started
                                attackers = game.getCombat().getAttackers();
                            } else {
                                attackers = CardLists.filter(ai.getCreaturesInPlay(), c -> CombatUtil.canAttack(c, opp));
                            }
                            List<Card> creatureList = CardLists.filter(list, CardPredicates.possibleBlockerForAtLeastOne(attackers));

                            // TODO check if own creature would be forced to attack and we want to keep it alive

                            if (!attackers.isEmpty() && !creatureList.isEmpty()) {
                                choice = ComputerUtilCard.getBestCreatureAI(creatureList);
                            } else if (sa.isTrigger() || ComputerUtil.castSpellInMain1(ai, sa)) {
                                choice = ComputerUtilCard.getMostExpensivePermanentAI(list);
                            }
                        }
                    } // TODO add logic to tap non creatures with activated abilities if cantActivate is true

                    if (choice == null) { // can't find anything left
                        if (!sa.isMinTargetChosen() || sa.isZeroTargets()) {
                            sa.resetTargets();
                            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                        }
                        if (!ComputerUtil.shouldCastLessThanMax(ai, sa.getHostCard())) {
                            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                        }
                        break;
                    }

                    list.remove(choice);
                    oppCreatures.remove(choice);
                    sa.getTargets().add(choice);
                }
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }

            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        } else { //no AILogic
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        if ("False".equals(sa.getParam("Stackable"))) {
            String name = sa.getParam("Name");
            if (name == null) {
                name = sa.getHostCard().getName() + "'s Effect";
            }
            if (sa.getActivatingPlayer().isCardInCommand(name)) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        }

        final TargetRestrictions tgt = sa.getTargetRestrictions();
        if (tgt != null && tgt.canTgtPlayer()) {
            sa.resetTargets();
            if (tgt.canOnlyTgtOpponent() || logic.equals("BeginningOfOppTurn")) {
                boolean canTgt = false;
                for (Player opp : ai.getOpponents()) {
                    if (sa.canTarget(opp)) {
                        sa.getTargets().add(opp);
                        canTgt = true;
                        break;
                    }
                }
                return canTgt ? new AiAbilityDecision(100, AiPlayDecision.WillPlay) : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            } else {
                sa.getTargets().add(ai);
            }
        }

        return randomReturn ? new AiAbilityDecision(100, AiPlayDecision.WillPlay) : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
    }

    @Override
    protected AiAbilityDecision doTriggerNoCost(final Player aiPlayer, final SpellAbility sa, final boolean mandatory) {
        if ("Grell Philosopher".equals(ComputerUtilAbility.getAbilitySourceName(sa))
                && sa.usesTargeting() && !sa.getTargetRestrictions().canTgtPlayer()) {
            // Both of the card's triggers run this same sub, at the cast-time ETB check
            // (mandatory false) and at resolution (mandatory true). It replaces the "Nova
            // Pentacle" branch below, which targets the opponent's most expensive artifact
            // without asking whether a Horror could use its abilities. Same RNG as that
            // branch: none. The card carried AI:RemoveDeck:All until this commit, so the
            // stock engine never reached here for it at all.
            return SpecialCardAi.GrellPhilosopher.chooseArtifact(aiPlayer, sa, mandatory);
        }
        if ("ElectricSeaweed".equals(sa.getParam("AILogic"))) {
            // One consult, one checkApiLogic pass, one randomReturn roll, as the stock
            // no-AILogic consult drew (the generic pre-call below would draw a second
            // on every refusal). The ETB sub is an AbilitySub, so canPlay has no
            // restrictions to check; the real trigger is mandatory and untargeted, so
            // at resolution a refusal still resolves it, as super.doTriggerNoCost would.
            final AiAbilityDecision decision = canPlay(aiPlayer, sa);
            return decision.willingToPlay() || !mandatory ? decision : new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        // CraftyCutpurse skips the pre-call: its checkApiLogic runs once, in
        // super.doTriggerNoCost below, drawing the one randomReturn roll the stock
        // no-AILogic consult drew (a declining pre-call would draw a second).
        if (sa.hasParam("AILogic") && !"CraftyCutpurse".equals(sa.getParam("AILogic"))
                && !"CracklingSpellslinger".equals(sa.getParam("AILogic")) // same one-roll parity
                && !"CosmicIntervention".equals(sa.getParam("AILogic"))) { // same, for free casts
            if (canPlay(aiPlayer, sa).willingToPlay()) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
        }

        // E.g. Nova Pentacle
        if (sa.usesTargeting() && !sa.getTargetRestrictions().canTgtPlayer()) {
            // try to target the opponent's best targetable permanent, if able
            CardCollection oppPerms = CardLists.getValidCards(aiPlayer.getOpponents().getCardsIn(sa.getTargetRestrictions().getZone()), sa.getTargetRestrictions().getValidTgts(), aiPlayer, sa.getHostCard(), sa);
            oppPerms = CardLists.filter(oppPerms, sa::canTarget);
            if (!oppPerms.isEmpty()) {
                sa.resetTargets();
                sa.getTargets().add(ComputerUtilCard.getBestAI(oppPerms));
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }

            if (mandatory) {
                // try to target the AI's worst targetable permanent, if able
                CardCollection aiPerms = CardLists.getValidCards(aiPlayer.getCardsIn(sa.getTargetRestrictions().getZone()), sa.getTargetRestrictions().getValidTgts(), aiPlayer, sa.getHostCard(), sa);
                aiPerms = CardLists.filter(aiPerms, sa::canTarget);
                if (!aiPerms.isEmpty()) {
                    sa.resetTargets();
                    sa.getTargets().add(ComputerUtilCard.getWorstAI(aiPerms));
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                }
            }

            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        return super.doTriggerNoCost(aiPlayer, sa, mandatory);
    }

    @Override
    public AiAbilityDecision chkDrawback(final Player ai, final SpellAbility sa) {
        if (SpecialCardAi.Ravener.isEtbEffect(sa)) {
            // Dead-card batch 6, row 16: the Effect sub of Ravener's enters trigger names an opponent (one other than the
            // chosen creature's controller when there is one). The inherited default below refuses every targeted sub.
            // Every other Effect sub takes exactly the inherited path. Draws nothing. See SpecialCardAi.Ravener.
            return SpecialCardAi.Ravener.chooseOpponent(ai, sa);
        }
        return super.chkDrawback(ai, sa);
    }

    protected boolean cantRegenerateCheckCombat(Card host) {
        final Game game = host.getGame();
        if (!game.getPhaseHandler().inCombat()) {
            return false;
        }
        if (!game.getPhaseHandler().getPhase().isBefore(PhaseType.COMBAT_DAMAGE)) {
            return false;
        }

        Combat combat = game.getCombat();

        if (game.getPhaseHandler().isPlayerTurn(host.getController())) {
            // attacking player
            if (!combat.isAttacking(host)) {
                return false;
            }
            // TODO predict lethal combat damage
            return combat.isBlocked(host);
        } else {
            // TODO predict lethal combat damage
            return combat.isBlocking(host);
        }
    }

    protected boolean cantRegenerateCheckStack(Card host) {
        final Game game = host.getGame();

        // do this only in reaction to a threatening spell on directly on the stack
        MagicStack stack = game.getStack();
        if (stack.isEmpty()) {
            return false;
        }
        // TODO check Stack for Effects that would destroy host, either direct or indirect
        SpellAbility stackSa = stack.peekAbility();
        if (stackSa == null) {
            return false;
        }

        // regenerate is a replace destroy, meaning either destroyed by effect
        // or destroyed by state based action, when dying by lethal damage
        SpellAbility subAbility = stackSa;
        while (subAbility != null) {
            ApiType apiType = subAbility.getApi();
            if (apiType == null) {
                continue;
            }

            if (ApiType.DestroyAll == apiType) {
                // or skip to sub abilities?
                if (subAbility.hasParam("NoRegen")) {
                    return false;
                }
                if (subAbility.usesTargeting() && !Iterables.contains(subAbility.getTargets().getTargetPlayers(), host.getController())) {
                    return false;
                }
                String valid = subAbility.getParamOrDefault("ValidCards", "");

                CardCollectionView list = game.getCardsIn(ZoneType.Battlefield);

                if (subAbility.usesTargeting()) {
                    list = CardLists.filterControlledBy(list, new PlayerCollection(subAbility.getTargets().getTargetPlayers()));
                }

                list = AbilityUtils.filterListByType(list, valid, subAbility);
                if (list.contains(host)) {
                    return true;
                }
                // check for defined
            } else if (ApiType.Destroy == apiType) {
                if (subAbility.hasParam("NoRegen")) {
                    return false;
                }
                if (subAbility.hasParam("Sacrifice")) {
                    return false;
                }
                // simulate getTargetCards
                if (subAbility.usesTargeting()) {
                    // isTargeting checks parents, i think that might be wrong
                    if (subAbility.getTargets().contains(host)) {
                        return true;
                    }
                } else if (AbilityUtils.getDefinedObjects(subAbility.getHostCard(), subAbility.getParam("Defined"), subAbility).contains(host)) {
                    return true;
                }

                if (CardUtil.getRadiance(subAbility).contains(host)) {
                    return true;
                }

                // check for target or indirect target
            } else if (ApiType.DamageAll == apiType) {
                if (!subAbility.hasParam("ValidCards")) {
                    continue;
                }
                String valid = subAbility.getParamOrDefault("ValidCards", "");
                if (valid.isEmpty()) {
                    continue;
                }

                Card source = game.getChangeZoneLKIInfo(subAbility.getHostCard());
                if (source.isWitherDamage()) {
                    return false;
                }

                // host card is valid
                if (host.isValid(valid.split(","), subAbility.getActivatingPlayer(), subAbility.getHostCard(), subAbility)) {
                    // TODO check if damage would be lethal
                    return true;
                }
                // failed to check via valid, need to pass through the filterList method
                CardCollectionView list = game.getCardsIn(ZoneType.Battlefield);
                if (subAbility.usesTargeting()) {
                    list = CardLists.filterControlledBy(list, new PlayerCollection(subAbility.getTargets().getTargetPlayers()));
                }

                list = AbilityUtils.filterListByType(list, valid, subAbility);
                if (list.contains(host)) {
                    // TODO check if damage would be lethal
                    return true;
                }
            } else if (ApiType.DealDamage == apiType) {
                // skip choices
                if (subAbility.hasParam("CardChoices") || subAbility.hasParam("PlayerChoices")) {
                    continue;
                }

                final List<Card> definedSources = AbilityUtils.getDefinedCards(subAbility.getHostCard(), subAbility.getParam("DamageSource"), subAbility);
                if (definedSources == null || definedSources.isEmpty()) {
                    continue;
                }

                boolean targeting = false;
                // simulate getTargetCards
                if (subAbility.usesTargeting()) {
                    // isTargeting checks parents, i think that might be wrong
                    if (subAbility.getTargets().contains(host)) {
                        targeting = true;
                    }
                } else if (AbilityUtils.getDefinedObjects(subAbility.getHostCard(), subAbility.getParam("Defined"), subAbility).contains(host)) {
                    targeting = true;
                }

                for (Card source : definedSources) {
                    final Card sourceLKI = game.getChangeZoneLKIInfo(source);

                    if (sourceLKI.isWitherDamage()) {
                        return false;
                    }

                    if (subAbility.hasParam("RelativeTarget")) {
                        targeting = false;
                        if (AbilityUtils.getDefinedEntities(subAbility.getHostCard(), subAbility.getParam("Defined"), subAbility).contains(host)) {
                            targeting = true;
                        }
                    }
                    // TODO predict damage
                    if (targeting) {
                        return true;
                    }
                }

                if (CardUtil.getRadiance(subAbility).contains(host)) {
                    return true;
                }
            }

            subAbility = subAbility.getSubAbility();
        }

        return false;
    }

    @Override
    protected boolean willPayCosts(final Player payer, final SpellAbility sa, final Cost cost, final Card source) {
        if (SpecialCardAi.FlareOfFortitude.handles(sa) && cost.hasSpecificCostType(CostSacrifice.class)) {
            // Flare of Fortitude's sacrifice variant pays with the creature FlareOfFortitude.consider
            // priced. The stock SacCost preference cannot see a destroy threat with this Effect spell as
            // the saviour (predictThreatenedObjects skips its Destroy branch for an Effect saviour), so a
            // wrath response while tapped out would be refused.
            return SpecialCardAi.FlareOfFortitude.chooseSacrifice(payer, sa) != null;
        }
        return super.willPayCosts(payer, sa, cost, source);
    }

    @Override
    public boolean willPayUnlessCost(Player payer, SpellAbility sa, Cost cost, boolean alreadyPaid, FCollectionView<Player> payers) {
        final String aiLogic = sa.getParam("UnlessAI");
        if ("AttackTaxDraw".equals(aiLogic) && !AttackRestrictionDeal.worthTaking(payer, sa.getHostCard().getController())) {
            return false; // Willie Lumpkin: the card is not worth an attack it wants to make
        }
        if ("WillAttack".equals(aiLogic)) {
            // TODO use AiController::getPredictedCombat
            AiAttackController aiAtk = new AiAttackController(payer);
            Combat combat = new Combat(payer);
            aiAtk.declareAttackers(combat);
            if (combat.getAttackers().isEmpty()) {
                return false;
            }
        }
        return super.willPayUnlessCost(payer, sa, cost, alreadyPaid, payers);
    }

    /**
     * Whether the opponent's ability on top of the stack puts a creature onto the battlefield without casting it, which
     * "exile it instead" effects (Hallowed Moonlight, Mistcaller, Containment Priest) answer. The ChangeZone is looked for
     * in the whole chain: Eladamri, Korvecdal's ability is a ChooseCard whose sub-ability puts the chosen creature in.
     */
    public static boolean opponentPutsCreatureOntoBattlefield(final Player ai) {
        final Game game = ai.getGame();
        if (game.getStack().isEmpty()) {
            return false;
        }
        final SpellAbility top = game.getStack().peekAbility();
        final Player activator = top.getActivatingPlayer();
        if (activator == null || !activator.isOpponentOf(ai)) {
            return false;
        }
        SpellAbility chooser = null;
        for (SpellAbility node = top; node != null; node = node.getSubAbility()) {
            if (node.getApi() == ApiType.ChooseCard) {
                chooser = node; // Eladamri, Korvecdal: the ChangeZone below moves the card this one chooses
            }
            final boolean changeZone = node.getApi() == ApiType.ChangeZone || node.getApi() == ApiType.ChangeZoneAll;
            final boolean toBattlefield = "Battlefield".equals(node.getParam("Destination"));
            final boolean reanimator = "true".equalsIgnoreCase(node.getSVar("IsReanimatorCard"));
            if (changeZone && (toBattlefield || reanimator) && movesCreature(node)
                    && creatureAvailable(node, chooser, activator)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether there is a creature card the ability can move: a ChangeZoneAll resolves with nothing to move, and the AI must
     * not answer it (Mistcaller is sacrificed for nothing). The cards looked at are the ones the ability itself would take:
     * its targets, the cards its ChooseCard can choose from, the cards it defines, or the ChangeType cards of the origin
     * zones of the players it takes them from.
     */
    private static boolean creatureAvailable(final SpellAbility node, final SpellAbility chooser, final Player activator) {
        final Card host = node.getHostCard();
        final Game game = activator.getGame();
        if (node.getApi() == ApiType.ChangeZoneAll) {
            return creatureInChangeZoneAll(node, activator);
        }
        if (node.usesTargeting() && !node.getTargets().getTargetCards().isEmpty()) {
            return anyCreature(node.getTargets().getTargetCards());
        }
        final String defined = node.getParam("Defined");
        if ("ChosenCard".equals(defined)) {
            if (chooser == null) {
                return false; // nothing is chosen from, so nothing is moved
            }
            final List<ZoneType> zones = ZoneType.listValueOf(chooser.getParamOrDefault("ChoiceZone", "Battlefield"));
            return anyCreature(CardLists.getValidCards(game.getCardsIn(zones),
                    chooser.getParamOrDefault("Choices", "Card"), activator, chooser.getHostCard(), chooser));
        }
        if (defined != null) {
            return anyCreature(AbilityUtils.getDefinedCards(host, defined, node));
        }
        if (!node.hasParam("ChangeType")) {
            return false;
        }
        final String origin = node.getParamOrDefault("Origin", "All");
        final List<ZoneType> zones = origin.equals("All")
                ? List.of(ZoneType.Hand, ZoneType.Library, ZoneType.Graveyard, ZoneType.Exile)
                : ZoneType.listValueOf(origin);
        final Iterable<Player> players;
        if (node.hasParam("DefinedPlayer")) {
            players = AbilityUtils.getDefinedPlayers(host, node.getParam("DefinedPlayer"), node);
        } else {
            players = List.of(activator);
        }
        final CardCollection cards = new CardCollection();
        for (final Player p : players) {
            cards.addAll(p.getCardsIn(zones));
        }
        return anyCreature(CardLists.getValidCards(cards, node.getParam("ChangeType"), activator, host, node));
    }

    /**
     * The cards a ChangeZoneAll takes, the way ChangeZoneAllEffect picks them: the origin zones of every player, unless
     * the ability targets players or defines them ("Defined$ You", "ValidTgts$ Player"): then only theirs. The creatures
     * of a player it does not touch do not count.
     */
    private static boolean creatureInChangeZoneAll(final SpellAbility node, final Player activator) {
        if (!node.hasParam("ChangeType")) {
            return false;
        }
        final Card host = node.getHostCard();
        final Game game = activator.getGame();
        final String origin = node.getParamOrDefault("Origin", "All");
        final List<ZoneType> zones = origin.equals("All")
                ? List.of(ZoneType.Hand, ZoneType.Library, ZoneType.Graveyard, ZoneType.Exile)
                : ZoneType.listValueOf(origin);
        final CardCollection cards = new CardCollection();
        if ((!node.usesTargeting() && !node.hasParam("Defined")) || node.hasParam("UseAllOriginZones")) {
            cards.addAll(game.getCardsIn(zones));
        } else {
            final Iterable<Player> players = node.hasParam("Defined")
                    ? AbilityUtils.getDefinedPlayers(host, node.getParam("Defined"), node)
                    : node.getTargets().getTargetPlayers();
            for (final Player p : players) {
                cards.addAll(p.getCardsIn(zones));
            }
        }
        return anyCreature(CardLists.getValidCards(cards, node.getParam("ChangeType"), activator, host, node));
    }

    private static boolean anyCreature(final Iterable<Card> cards) {
        for (final Card c : cards) {
            if (c.isCreature()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the card a ChangeZone moves is a creature: what it picks (ChangeType), what it defines, or what it targets
     * (Reanimate, Karmic Guide: ValidTgts$ Creature). A ConditionPresent counts only when its ConditionDefined is the
     * card that is moved: Eladamri, Korvecdal moves the chosen card if it is a creature, but Takklemaggot returns itself
     * (an Aura) depending on the creature it chose, and nothing creature-like enters.
     */
    private static boolean movesCreature(final SpellAbility node) {
        if (isCreatureRestriction(node.getParamOrDefault("ChangeType", ""))
                || isCreatureRestriction(node.getParamOrDefault("Defined", ""))) {
            return true;
        }
        if (node.usesTargeting() && !node.hasParam("ChangeType") && !node.hasParam("Defined")
                && isCreatureRestriction(node.getParamOrDefault("ValidTgts", ""))) {
            return true;
        }
        final String defined = node.getParam("Defined");
        return defined != null && defined.equals(node.getParam("ConditionDefined"))
                && isCreatureRestriction(node.getParamOrDefault("ConditionPresent", ""));
    }

    /**
     * "Creature", "Creature.YouCtrl", "Card.Creature+Other", "ValidGraveyard Creature.ThisTurnEnteredFrom_Battlefield" (Thrilling
     * Encore, Pyrrhic Revival: the restriction follows a word that names the zone): a Creature term, not "nonCreature" or a
     * mere substring.
     */
    private static boolean isCreatureRestriction(final String restriction) {
        for (final String alternative : restriction.split(",")) {
            for (final String term : alternative.split("[.+\\s]")) {
                if (term.equals("Creature")) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * "CARDNAME can't be blocked this turn" (Aetherling, Gearseeker Serpent): an untargeted Effect that remembers its
     * host and gives it a CantBlockBy static against every blocker (no ValidBlocker restriction).
     */
    public static boolean isSelfUnblockableEffect(final SpellAbility sa) {
        if (sa == null || sa.getApi() != ApiType.Effect || sa.usesTargeting()
                || !"Self".equals(sa.getParam("RememberObjects")) || !sa.hasParam("StaticAbilities")) {
            return false;
        }
        for (String st : sa.getParam("StaticAbilities").split(",")) {
            Map<String, String> params = FileSection.parseToMap(sa.getSVar(st), FileSection.DOLLAR_SIGN_KV_SEPARATOR);
            if (StaticAbilityMode.setValueOf(params.get("Mode")).contains(StaticAbilityMode.CantBlockBy)
                    && "Card.IsRemembered".equals(params.get("ValidAttacker")) && !params.containsKey("ValidBlocker")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a creature attacking {@code defender} could be blocked: only by creatures of the defender's team
     * (CR 802.4a, and 805.10d for shared team turns), not by every opponent's creatures together.
     */
    private static CardCollection getPotentialBlockers(final Player defender) {
        final CardCollection blockers = new CardCollection();
        // Use the same blocker discovery as the attack planner, which includes permanents that can
        // become creatures by paying for an animation or transform ability.
        for (final Player teammate : defender.getSharedTeam()) {
            blockers.addAll(AiAttackController.getOpponentCreatures(teammate));
        }
        return blockers;
    }

    private static boolean isBlockableBy(final Card attacker, final Player defender) {
        final CardCollection blockers = getPotentialBlockers(defender);
        return !blockers.isEmpty() && CombatUtil.canBeBlocked(attacker, blockers, attacker.getGame().getCombat());
    }

    /**
     * Whether any opponent's team has a potential blocker. The activation guard must not make a second random
     * preferred-defender selection: the attack planner may choose a different opponent in multiplayer.
     */
    public static boolean canBeBlockedByAnyOpponent(final Card attacker) {
        final Player ai = attacker.getController();
        for (final Player defender : ai.getOpponents()) {
            if (isBlockableBy(attacker, defender)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Make one of {@code candidates} unblockable in the first main phase when that finishes the opponent off, or lets a
     * creature attack that would otherwise stay home. {@code addTarget} is false for "CARDNAME can't be blocked this
     * turn" (Aetherling, Gearseeker Serpent): the effect is not targeted, the candidate is the host itself.
     */
    private static AiAbilityDecision makeUnblockable(final Player ai, final SpellAbility sa, CardCollection options, final boolean addTarget) {
        final PhaseHandler phase = ai.getGame().getPhaseHandler();
        if (ai.getOpponents().isEmpty()) {
            return new AiAbilityDecision(0, AiPlayDecision.AnotherTime);
        }
        options = CardLists.filterControlledBy(options, ai);
        options = CardLists.filter(options, CombatUtil::canAttack);
        if (sa.getPayCosts().hasTapCost()) {
            options.remove(sa.getHostCard());
        }
        if (options.isEmpty()) {
            return new AiAbilityDecision(0, AiPlayDecision.AnotherTime);
        }
        if (phase.is(PhaseType.MAIN1, ai)) {
            int predictedLife = ai.getLife();
            if (ai.canLoseLife() && !ai.cantLoseForZeroOrLessLife()) {
                predictedLife = ComputerUtil.predictNextCombatsRemainingLife(ai, false, false, 0, options);
            }
            ComputerUtilCard.sortByEvaluateCreature(options);
            for (Card card : options) {
                // play the attack out with the creature already unblockable, and judge everything against the
                // defender that attack goes for: the lethal check and the blockers both use that same player
                final Card copy = CardCopyService.getLKICopy(card);
                copy.addStaticAbility("Mode$ CantBlockBy | ValidAttacker$ Creature.Self");
                copy.setSickness(false); // for some reason is copied as if having summoning sickness
                final Combat simulated = new Combat(ai);
                new AiAttackController(ai, copy).declareAttackers(simulated);
                if (!simulated.isAttacking(copy)) {
                    continue; // it would not attack even unblockable
                }
                final GameEntity attackDefender = simulated.getDefenderByAttacker(copy);
                final Player defender = simulated.getDefenderPlayerByAttacker(copy);
                if (defender == null || !isBlockableBy(card, defender)) {
                    continue; // nothing on the defending side can block it anyway: just attack
                }
                // The helper maps planeswalkers and battles to their controller; only player attacks can be lethal.
                if (attackDefender instanceof Player && card.getNetPower() >= defender.getLife() && defender.canLoseLife() && !defender.cantLoseForZeroOrLessLife()) {
                    // finish off the opponent the attack goes for with an unblockable creature
                    if (addTarget) {
                        sa.getTargets().add(card);
                    }
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                }
                // TODO: also check the case where the AI would attack with the creature but it will be traded, to avoid trading unfavorably?
                if (predictedLife > 0 && !ComputerUtilCard.doesCreatureAttackAI(ai, card)) {
                    // it stays home as it is, and attacks once it can't be blocked
                    if (addTarget) {
                        sa.getTargets().add(card);
                    }
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                }
            }
        }
        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
    }
}
