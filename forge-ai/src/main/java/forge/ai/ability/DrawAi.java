/*

* Forge: Play Magic: the Gathering.
 * Copyright (C) 2011  Forge Team
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package forge.ai.ability;

import java.util.Map;

import forge.ai.*;
import forge.ai.combo.ComboExecute;
import forge.ai.simulation.AiCardLists;
import forge.ai.simulation.AlurenPlan;
import forge.ai.simulation.DoomsdayPile;
import forge.ai.simulation.LifeDrawGuard;
import forge.game.Game;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CounterEnumType;
import forge.game.cost.*;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.*;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import forge.util.collect.FCollectionView;
import org.apache.commons.lang3.StringUtils;

public class DrawAi extends SpellAbilityAi {

    /**
     * Asmodeus the Archfiend: the draws exile the top cards face down instead, and returning them costs as much life.
     * Drawing is refused when the library would run low or the cards already exiled with it, plus these, would cost more
     * than the life the AI can spare. The AI keeps {@link LifeDrawGuard#LIFE_FLOOR} (eight) life in reserve on top of that:
     * the same floor Griselbrand's life payment uses, so that the AI is not left in burn or attack range once the cards come
     * back, and the library keeps three cards beyond the draw so that it is not decked by the draw.
     */
    public static boolean drawsIntoExile(final Player ai, final SpellAbility sa) {
        if (sa.usesTargeting() || !"You".equals(sa.getParamOrDefault("Defined", "You"))) {
            return false;
        }
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            for (final forge.game.replacement.ReplacementEffect re : c.getReplacementEffects()) {
                if (re.getMode() != forge.game.replacement.ReplacementType.Draw || !re.hasParam("ReplaceWith")) {
                    continue;
                }
                final String svar = c.getSVar(re.getParam("ReplaceWith"));
                if (!svar.contains("Destination$ Exile")) {
                    continue;
                }
                final int cards = AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParamOrDefault("NumCards", "1"), sa);
                final int exiled = forge.game.card.CardLists.filter(ai.getCardsIn(ZoneType.Exile),
                        forge.game.card.CardPredicates.isExiledWith(c)).size();
                if (ai.getCardsIn(ZoneType.Library).size() < cards + 3 || ai.getLife() < exiled + cards + LifeDrawGuard.LIFE_FLOOR) {
                    return true;
                }
            }
        }
        return false;
    }

    private static final String PEACE_IN_OUR_TIME = "PeaceInOurTime";
    // peace counters that win the game at the upkeep
    private static final int PEACE_WINNING_COUNTERS = 12;

    // draw unless the attack is lethal, worth more than a card, or the counter would let an opponent win
    private static boolean refusesPeaceInOurTime(final Player ai, final SpellAbility sa) {
        return PEACE_IN_OUR_TIME.equals(sa.getParam("AILogic")) && !peaceInOurTimeDraw(ai, sa);
    }

    private static boolean peaceInOurTimeDraw(final Player ai, final SpellAbility sa) {
        final Card host = sa.getHostCard();
        // judge the attack on the opponent combat would pick
        final Player defender = AiAttackController.choosePreferredDefenderPlayer(ai, true);
        final boolean thisTurn = ai.getGame().getPhaseHandler().isPlayerTurn(ai);
        if (AttackRestrictionDeal.attackIsLethal(ai, defender, thisTurn)) {
            return false;
        }
        final Player controller = host.getController();
        if (host.getCounters(CounterEnumType.PEACE) + 1 >= PEACE_WINNING_COUNTERS) {
            return controller.equals(ai) || !controller.isOpponentOf(ai);
        }
        return AttackRestrictionDeal.worthTakingForGlobalAttackRestriction(ai, defender, thisTurn);
    }

    /* (non-Javadoc)
     * @see forge.ai.SpellAbilityAi#checkApiLogic(forge.game.player.Player, forge.game.spellability.SpellAbility)
     */
    @Override
    protected AiAbilityDecision checkApiLogic(Player ai, SpellAbility sa) {
        if (refusesPeaceInOurTime(ai, sa)) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
        if ("Biomantic Mastery".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // Both targets only MEASURE the draw (Defined$ You draws both halves). targetAI
            // computes X before any target exists (always 0) and never targets an opponent
            // for a non-curse draw, so the spell could never be cast.
            return SpecialCardAi.BiomanticMastery.consider(ai, sa);
        }
        if ("Trade Secrets".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // The targeted opponent really draws (the price of our draw-four) and then chooses the
            // repeats. targetAI only puts a draw on an opponent to mill them, and the veto below
            // refuses even that, so the spell could never be cast.
            return SpecialCardAi.TradeSecrets.consider(ai, sa);
        }
        if ("Secret Rendezvous".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // You and the targeted opponent each draw three. targetAI puts a draw on an opponent only to
            // mill them, chooseSymmetricDrawOpponent keeps the stock refusal for a root spell, and the
            // opponent-target veto below refuses even the mill board, so the spell could never be cast.
            // Effect casts and copies keep the stock path (doTriggerNoCost -> targetAI).
            return SpecialCardAi.SecretRendezvous.consider(ai, sa);
        }
        if (("Borrowing 100,000 Arrows".equals(ComputerUtilAbility.getAbilitySourceName(sa))
                || "Theft of Dreams".equals(ComputerUtilAbility.getAbilitySourceName(sa))) && !(sa instanceof AbilitySub)) {
            // WE draw (Defined$ You); the opponent target only sizes X. targetAI computes X before
            // any target exists (always 0), never targets an opponent for a draw of ours, and the
            // veto below refuses an opponent target anyway, so the spell could never be cast.
            return SpecialCardAi.BorrowingArrows.consider(ai, sa);
        }
        if (SpecialCardAi.LifesLegacy.handles(sa.getHostCard()) && !(sa instanceof AbilitySub)) {
            // NumCards is Sacrificed$CardPower, which reads 0 until the cost is paid (targetAI's
            // "draws nothing" veto); the shared sacrifice chooser prices the draw instead.
            return SpecialCardAi.LifesLegacy.consider(ai, sa);
        }
        if (SpecialCardAi.MomentousFall.handles(sa) && !(sa instanceof AbilitySub)) {
            // NumCards is Sacrificed$CardPower, which reads 0 until the cost is paid (targetAI's
            // "draws nothing" veto); judged whole by the sacrifice chooser instead.
            return SpecialCardAi.MomentousFall.consider(ai, sa);
        }
        if (SpecialCardAi.ImprobableAlliance.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))
                && sa.isActivatedAbility() && !(sa instanceof AbilitySub)
                && !SpecialCardAi.ImprobableAlliance.canPay(ai, sa, SpecialCardAi.ImprobableAlliance.LOOT_MV)) {
            // The {4}{U}{R} loot, which AI:RemoveDeck:All kept A from ever evaluating: refuse an
            // unpayable window without RNG (an approval runs on into canPayCost's reserve roll); a
            // payable one falls through to the stock floors below.
            return new AiAbilityDecision(0, AiPlayDecision.CantAfford);
        }
        if (SpecialCardAi.SlateOfAncestry.handles(sa) && SpecialCardAi.SlateOfAncestry.isPunished(ai, sa)) {
            // Discard the whole hand, then draw X: an opponent's draw thief, a draw cap or a draw/discard
            // punisher turns the activation against us, and a big repeated draw can deck us. Reached only
            // inside the script's AtOppEOT window after its AICheckSVar (creatures - hand >= 2) passed;
            // anything else falls through to the stock floors below.
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
        if (SpecialCardAi.SkeletalScrying.handles(sa.getHostCard()) && !(sa instanceof AbilitySub)) {
            // X is one number for the mana, the exile and the draw/life: judged whole there
            // (window, life, hand, library, graveyard fodder). A Play-effect cast (Nathan
            // Drake) goes through doTriggerNoCost and keeps its stock path.
            return SpecialCardAi.SkeletalScrying.consider(ai, sa);
        }
        if (SpecialCardAi.ReadTheRunes.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa)) && !(sa instanceof AbilitySub)) {
            // Draw X, then per card drawn a discard unless an expendable permanent (a token or a
            // SacMe nonland) is sacrificed instead: judged whole there (window, hand, library,
            // spare cards and fodder, X from real mana). A Play-effect cast (Nathan Drake) goes
            // through doTriggerNoCost and keeps its stock path.
            return SpecialCardAi.ReadTheRunes.consider(ai, sa);
        }
        if (SpecialCardAi.Skyscribing.handles(ai, sa)) {
            // "Each player draws X": the stock xPaid path spends every leftover mana and never sees
            // that each opponent draws X too. Only the owner's own hard cast from hand (G3's readmit
            // key, rule B3-2) is judged whole there: window, veto, X from honest mana, a refill edge
            // or a decking win. A thief's cast, a copy, a Play-effect cast (Nathan Drake, Jeleva:
            // doTriggerNoCost) and the Forecast keep the stock path.
            return SpecialCardAi.Skyscribing.consider(ai, sa);
        }
        if (SpecialCardAi.ArcanisTheOmnipotent.drawsBeforeLeaving(ai, sa) && !(sa instanceof AbilitySub)
                && ai.canDraw() && !SpecialCardAi.ArcanisTheOmnipotent.decksUsNow(ai, sa)) {
            // Arcanis the Omnipotent (dead-card batch 4, row 3, part 3B): it is leaving (a threat on the
            // stack, or a combatant combat damage destroys), so its draw is now or never. targetAI's own-turn
            // hand guard would refuse at a hand of 5 or more, but three cards and a cleanup discard beat
            // losing the draw. Every phase; RNG-free; the library guard (Teferi's Ageless Insight counted)
            // and canDraw still apply. Anything else falls through to the stock path below.
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }

        Card hostCard = sa.getHostCard();
        PhaseHandler ph = ai.getGame().getPhaseHandler();
        boolean aboutToBeMyTurn = ph.isPlayerNextTurn(ai) && ph.is(PhaseType.END_OF_TURN);

        if (!targetAI(ai, sa, false)) {
            return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
        }
        if ("Witch's Mark".equals(ComputerUtilAbility.getAbilitySourceName(sa))
                && !SpecialCardAi.WitchsMark.doesSomething(ai, sa)) {
            // never a blank: a card we will rummage away, or a creature to wear the Role
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        if (sa.usesTargeting()) {
            final Player player = sa.getTargets().getFirstTargetedPlayer();
            if (player != null && player.isOpponentOf(ai) && !killsOpponent(ai, player, sa)) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        }

        if (drawsIntoExile(ai, sa)) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        if (ComputerUtil.playImmediately(ai, sa)) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }

        // Don't tap creatures that may be able to block (combo-aware AI, spec 2026-10-22 section 6.4: unless the tap
        // is Doctor Doom's draw that wins on our emptied library)
        if (ComputerUtil.waitForBlocking(sa) && !ComboExecute.finishesLine(ai, sa)) {
            return new AiAbilityDecision(0, AiPlayDecision.WaitForCombat);
        }

        if (!canLoot(ai, sa)) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        if (ComputerUtilCost.isSacrificeSelfCost(sa.getPayCosts())) {
            // Canopy lands and other cards that sacrifice themselves to draw cards

            if (hostCard.isLand()) {
                if (aboutToBeMyTurn && ai.getLandsInPlay().size() >= 5) {
                    return new AiAbilityDecision(80, AiPlayDecision.WillPlay);
                }
                return new AiAbilityDecision(0, AiPlayDecision.CostNotAcceptable);
            }

            if (hostCard.isToken() && (hostCard.getType().hasSubtype("Clue") || hostCard.getType().hasSubtype("Blood"))) {
                if (ph.isPlayerTurn(ai)) {
                    if (ph.getPhase().isAfter(PhaseType.DRAW) && ai.getCardsIn(ZoneType.Hand).isEmpty()) {
                        return new AiAbilityDecision(90, AiPlayDecision.WillPlay);
                    }
                } else {
                    if (aboutToBeMyTurn) {
                        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                    }
                    // TODO: Other reasons to draw a card is searching for answers
                }

                return new AiAbilityDecision(0, AiPlayDecision.AnotherTime);
            }

            if (ph.isPlayerTurn(ai)) {
                if (ph.getPhase().isAfter(PhaseType.DRAW) && ai.getCardsIn(ZoneType.Hand).isEmpty()) {
                    return new AiAbilityDecision(60, AiPlayDecision.WillPlay);
                }
            } else {
                if (aboutToBeMyTurn) {
                    return new AiAbilityDecision(80, AiPlayDecision.WillPlay);
                }
            }

            return new AiAbilityDecision(0, AiPlayDecision.CostNotAcceptable);
        }

        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    /*
     * (non-Javadoc)
     * 
     * @see forge.ai.SpellAbilityAi#willPayCosts(forge.game.player.Player,
     * forge.game.spellability.SpellAbility, forge.game.cost.Cost,
     * forge.game.card.Card)
     */
    @Override
    protected boolean willPayCosts(Player payer, SpellAbility sa, Cost cost, Card source) {
        if (SpecialCardAi.MomentousFall.handles(sa) && !(sa instanceof AbilitySub)) {
            // the sacrifice is chosen by SpecialCardAi.MomentousFall; the stock SacCost preference
            // can't see a destroy or exile threat when this Draw spell is the saviour
            return SpecialCardAi.MomentousFall.chooseSacrifice(payer, sa) != null;
        }
        if (!ComputerUtilCost.checkCreatureSacrificeCost(payer, cost, source, sa)) {
            return false;
        }

        if (!ComputerUtilCost.checkLifeCost(payer, cost, source, 4, sa)) {
            return false;
        }

        // Griselbrand: life for cards, only while the life, the library and the hand can take them (the draw that
        // finishes a combo line is exempted inside the guard: merge 2026-11-26, MR-35)
        if (payer.isAI() && LifeDrawGuard.reckless(payer, sa, null)) {
            return false;
        }

        if (!ComputerUtilCost.checkDiscardCost(payer, cost, source, sa)) {
            AiCostDecision aiDecisions = new AiCostDecision(payer, sa, false);
            for (final CostPart part : cost.getCostParts()) {
                if (part instanceof CostDiscard) {
                    PaymentDecision decision = part.accept(aiDecisions);
                    if (null == decision)
                        return false;
                    for (Card discard : decision.cards) {
                        if (!ComputerUtil.isWorseThanDraw(payer, discard)
                                && !SpecialCardAi.DontBlinkCycling.cycles(payer, sa, discard)) {
                            // Dead-card batch 4, row 48, part 48A: Don't Blink's own cycling, from mana that
                            // would go unused, in the end step right before our turn. Reached only where the
                            // stock floor refused at a draw-free point; the decline is that same refusal.
                            return false;
                        }
                    }
                }
            }
        }

        if (!ComputerUtilCost.checkRemoveCounterCost(cost, source, sa)) {
            return false;
        }

        if (SpecialCardAi.VizierOfTumblingSands.isCycling(sa)
                && !SpecialCardAi.VizierOfTumblingSands.affordable(payer, sa)) {
            // Dead-card batch 3, row 42. The stock floors above approved the cycle (in practice only
            // when land-starved, ComputerUtil.isWorseThanDraw); refuse an unpayable window without RNG,
            // before canPlayAndPayForFace's canPayCost rolls ComputerUtilMana.isManaSourceReserved.
            // Gavi's {0} alternative answers before the mana scan. See the class comment.
            return false;
        }

        return true;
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
        if (pileDrawOn(ai) && drawsThroughDoomsdayPile(ai, sa)) {
            return true; // the pile is drawn through in the main phase it was made in, with the cards in hand
        }
        // Sacrificing a creature in response to something dangerous is generally good in any phase
        boolean isSacCost = false;
        if (sa.getPayCosts() != null && sa.getPayCosts().hasSpecificCostType(CostSacrifice.class)) {
            isSacCost = true;
        }

        // Arcanis the Omnipotent (dead-card batch 4, row 3, part 3B): before Main 2 the gate below refused
        // the tap-draw even while Arcanis was leaving (removal on the stack in the opponent's upkeep, draw
        // step, Main 1 or combat; a blocker combat damage destroys), so its three cards left with it:
        // checkApiLogic's playImmediately approval was unreachable. Its own {T} draw only; RNG-free; a false
        // keeps the stock refusal below.
        if (ph.getPhase().isBefore(PhaseType.MAIN2) && SpecialCardAi.ArcanisTheOmnipotent.drawsBeforeLeaving(ai, sa)) {
            return super.checkPhaseRestrictions(ai, sa, ph);
        }

        // Combo-aware AI (spec 2026-10-22-combo-aware-ai-core-design.md section 6.4): the draw that wins on our emptied
        // library (Laboratory Maniac, Jace, Doctor Doom's {T}) is not held for Main 2.
        if (ph.getPhase().isBefore(PhaseType.MAIN2) && ComboExecute.finishesLine(ai, sa)) {
            return super.checkPhaseRestrictions(ai, sa, ph);
        }

        // Don't use draw abilities before main 2 if possible (dead-card batch 4, row 68, part 68B: not for a movable
        // Neera feeder cast from our hand in our Main 1 while our Neera is unspent, when it takes no mana a castable
        // non-feeder needs; asked last, only where the hold refused; see SpecialCardAi.NeeraOwnTurn)
        if (ph.getPhase().isBefore(PhaseType.MAIN2) && !sa.hasParam("ActivationPhases")
                && !ComputerUtil.castSpellInMain1(ai, sa) && !isSacCost
                && !SpecialCardAi.NeeraOwnTurn.liftsMainTwoHold(ai, sa)) {
            return false;
        }

        return super.checkPhaseRestrictions(ai, sa, ph);
    }

    /*
     * (non-Javadoc)
     * 
     * @see
     * forge.ai.SpellAbilityAi#checkPhaseRestrictions(forge.game.player.Player,
     * forge.game.spellability.SpellAbility, forge.game.phase.PhaseHandler,
     * java.lang.String)
     */
    @Override
    protected boolean checkPhaseRestrictions(Player ai, SpellAbility sa, PhaseHandler ph, String logic) {
        if (pileDrawOn(ai) && drawsThroughDoomsdayPile(ai, sa)) {
            return true;
        }
        if (logic.equals(PEACE_IN_OUR_TIME)) {
            return true; // timed by the card: the choice comes at the beginning of combat and is decided in checkApiLogic
        }
        if (logic.equals("VeilOfSummer")) {
            return SpecialCardAi.VeilOfSummer.consider(ai, sa); // this is more of a counterspell than a true draw card, so it's timed by the card-specific logic
        } else if (logic.startsWith("LifeLessThan.")) {
            // LifeLessThan logic presupposes activation as soon as possible in an
            // attempt to save the AI from dying
            return true;
        } else if (logic.equals("RespondToOwnActivation")) {
            return !ai.getGame().getStack().isEmpty() && ai.getGame().getStack().peekAbility().getHostCard().equals(sa.getHostCard());
        } else if ((!ph.isPlayerNextTurn(ai) || ph.getPhase().isBefore(PhaseType.END_OF_TURN))
                && !sa.hasParam("PlayerTurn") && !isSorcerySpeed(sa, ai)
                && ai.getCardsIn(ZoneType.Hand).size() > 1 && !ComputerUtil.activateForCost(sa, ai)
                && !"YawgmothsBargain".equals(logic)) {
            return false;
        }
        return super.checkPhaseRestrictions(ai, sa, ph, logic);
    }

    /**
     * Whether this draw, aimed at an opponent, ends the game for them: it takes their whole library (they lose at their
     * next draw, targetAI aims it there) or comes with a life loss of the same size that kills them. Every other draw
     * at an opponent is a gift and is not made.
     */
    private static boolean killsOpponent(final Player ai, final Player opp, final SpellAbility sa) {
        try {
            final SpellAbility root = sa.getRootAbility();
            int n;
            if (sa.costHasManaX() && root.getXManaCostPaid() != null) {
                n = root.getXManaCostPaid();
            } else {
                n = AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParamOrDefault("NumCards", "1"), sa);
            }
            if (n <= 0) {
                return false;
            }
            if (n >= opp.getCardsIn(ZoneType.Library).size() && opp.canDraw() && !opp.cantLoseCheck(GameLossReason.Milled)
                    && !opp.isCardInPlay("Laboratory Maniac")) {
                return true;
            }
            final SpellAbility loseLife = sa.findSubAbilityByType(ApiType.LoseLife);
            return loseLife != null && "Targeted".equals(loseLife.getParam("Defined")) && opp.canLoseLife()
                    && n >= opp.getLife();
        } catch (final RuntimeException e) {
            return false;
        }
    }

    /** The draw of an ability that takes cards out of a library that is already a Doomsday pile (see DoomsdayPile). */
    private static boolean drawsThroughDoomsdayPile(final Player ai, final SpellAbility sa) {
        try {
            if (sa.usesTargeting() && !sa.canTarget(ai)) {
                return false;
            }
            final int numCards = sa.hasParam("NumCards")
                    ? AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParam("NumCards"), sa) : 1;
            return DoomsdayPile.drawsThroughPile(ai, numCards);
        } catch (final RuntimeException e) {
            return false;
        }
    }

    /**
     * Whether upstream's Doomsday draw-through is asked at all: only where Flat MC runs. Doomsday is AI:RemoveDeck:All,
     * which no row of this fork readmits, and its follow-through casts (DoomsdayPile.sureDraw, ConsultationWin) are
     * Flat MC's, so with Flat MC off (in a sim harness game, a seat whose word is not default) the draw-through would
     * only deck a short library while a winner waits in hand (interplay review F2 of the 2026-11-07 top-up; C1's class,
     * as the tutor storm holds).
     */
    private static boolean pileDrawOn(final Player ai) {
        return ai.getController() instanceof PlayerControllerAi pc && pc.getAi().flatMonteCarloActive();
    }

    @Override
    public AiAbilityDecision chkDrawback(Player ai, SpellAbility sa) {
        if ("Biomantic Mastery".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && sa.usesTargeting()) {
            // "Another target player" was already chosen by SpecialCardAi.BiomanticMastery.consider
            // together with the root's target; keep it instead of re-targeting generically
            // (TargetUnique forbids the player the root took, and an opponent is never picked).
            final SpellAbility parent = sa.getParent();
            if (parent != null && !parent.getTargets().isEmpty() && sa.isTargetNumberValid()) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
        }
        if (sa.getParent() != null && sa.usesTargeting()
                && "KnollspineDragon".equals(sa.getRootAbility().getParam("AILogic"))) {
            // "Target opponent" was already chosen by SpecialCardAi.KnollspineDragon.consider on the
            // root Discard; keep it instead of re-targeting the lowest-life opponent in targetAI.
            if (sa.isTargetNumberValid()) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
        }
        if (SpecialCardAi.FinaleOfRevelation.keepsX(ai, sa)) {
            // Dead-card batch 4, row 75 (part 75B). X, and every draw floor, were decided by
            // SpecialCardAi.FinaleOfRevelation.consider on the root. targetAI's ConsiderPrimary branch
            // would re-announce X as the leftover mana clamped to the hand-size room plus one
            // (setMaxXValue's test payments, then root.setXManaCostPaid) and refuse a hand above
            // getMaxHandSize() even under no maximum hand size. A declined consult leaves X null, so the
            // stock path below runs. Draws nothing. Same shape as the Biomantic Mastery gate above.
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        // upstream (d1619928091): a trigger's draw is mandatory for targetAI unless the trigger is optional,
        // where it read "the host is in play" before
        if (targetAI(ai, sa, sa.isTrigger() && !sa.isOptionalTrigger())) {
            // Tataru Taru's tempo floor on the symmetric-draw approval: judged only after targetAI
            // approved and only off resolution, so every stock path and every random draw is unchanged
            // (the off-resolution test is the fork's own, kept as written: not a trigger of a host in play)
            if ((!sa.isTrigger() || !sa.getHostCard().isInPlay()) && isOwnDrawThenOptionalOpponentDraw(sa)
                    && castDisplacesManaSource(ai, sa.getHostCard())) {
                sa.resetTargets();
                return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
            }
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
    }

    /**
     * Tataru Taru's shape: an opponent-targeted Draw sub that is the opponent's option
     * (OptionalDecider$ Opponent) under our own untargeted Draw. Only Tataru Taru's DBDraw
     * matches in cardsfolder (Phelddagrif, Questing Phelddagrif and Soldevi Heretic have
     * the same sub under a non-Draw parent).
     */
    private static boolean isOwnDrawThenOptionalOpponentDraw(final SpellAbility sa) {
        if (!sa.usesTargeting() || !"Opponent".equals(sa.getParam("OptionalDecider"))) {
            return false;
        }
        final SpellAbility parent = sa.getParent();
        return parent != null && parent.getApi() == ApiType.Draw && !parent.usesTargeting()
                && "You".equals(parent.getParamOrDefault("Defined", "You"));
    }

    /**
     * Tempo floor: on our turn, casting the host now would take the mana that a castable
     * nonland mana source in hand needs (a 2-mana creature outranks a 2-mana rock in
     * saComparator, so without this the draw creature displaces the rock on turn 2).
     */
    private static boolean castDisplacesManaSource(final Player ai, final Card host) {
        if (host == null || !ai.getGame().getPhaseHandler().isPlayerTurn(ai)) {
            return false;
        }
        // one per untapped source: getAvailableManaEstimate counts every token of Produced$
        // ("Combo W B" = 3), so a dual land would read as 3 mana and the floor would never fire.
        // Counted as before the upstream merge of 2026-10-11, whose getAvailableManaSources also lists
        // filter-only sources (Signets, filter lands, Cabal Coffers past its cost) that need another
        // source's mana: SpecialCardAi.availableManaSourceCountNoManaCost is exactly the old count.
        final int available = SpecialCardAi.availableManaSourceCountNoManaCost(ai);
        final int hostCmc = host.getCMC();
        for (final Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (c.getId() == host.getId() || c.isLand() || c.getManaAbilities().isEmpty()) {
                continue;
            }
            final int cmc = c.getCMC();
            if (cmc <= available && hostCmc + cmc > available) {
                return true;
            }
        }
        return false;
    }

    /**
     * Check if looter (draw + discard) effects are worthwhile
     */
    private boolean canLoot(Player ai, SpellAbility sa) {
        final SpellAbility sub = sa.findSubAbilityByType(ApiType.Discard);
        if (sub != null) {
            final Card source = sa.getHostCard();
            final String sourceName = ComputerUtilAbility.getAbilitySourceName(sa);

            int numHand = ai.getCardsIn(ZoneType.Hand).size();
            if ("Jace, Vryn's Prodigy".equals(sourceName) && ai.getCardsIn(ZoneType.Graveyard).size() > 3) {
                return !ai.isCardInPlay("Jace, Telepath Unbound");
            }
            if (source.isSpell() && ai.getCardsIn(ZoneType.Hand).contains(source)) {
                numHand--; // remember to count looter card if it is a spell in hand
            }
            int numDraw = 1;

            if (sa.hasParam("NumCards")) {
                String numDrawStr = sa.getParam("NumCards");
                if (numDrawStr.equals("X") && sa.getSVar(numDrawStr).equals("Count$Converge")) {
                    numDraw = ComputerUtilMana.getConvergeCount(sa, ai);
                } else {
                    numDraw = AbilityUtils.calculateAmount(source, numDrawStr, sa);
                }
            }
            int numDiscard = 1;
            if (sub.hasParam("NumCards")) {
                numDiscard = AbilityUtils.calculateAmount(source, sub.getParam("NumCards"), sub);
            }
            if (numHand == 0 && numDraw == numDiscard) {
                return false; // no looting since everything is dumped
            }
            if (numHand + numDraw < numDiscard) {
                return false; // net loss of cards
            }
        }
        return true;
    }

    private boolean targetAI(final Player ai, final SpellAbility sa, final boolean mandatory) {
        final Card source = sa.getHostCard();
        final Game game = ai.getGame();
        final String logic = sa.getParamOrDefault("AILogic", "");
        final boolean considerPrimary = logic.equals("ConsiderPrimary");
        final boolean drawback = sa.getParent() != null && !considerPrimary;
        // the mode of a modal spell has a parent too, but it is not a rider: drawing nothing is all it would do
        final boolean mode = sa.getParent() != null && sa.getParent().getApi() == ApiType.Charm;
        boolean assumeSafeX = false; // if true, the AI will assume that the X value has been set to a value that is safe to draw

        int computerHandSize = ai.getCardsIn(ZoneType.Hand).size();
        final int computerLibrarySize = ai.getCardsIn(ZoneType.Library).size();
        final int computerMaxHandSize = ai.getMaxHandSize();

        final SpellAbility root = sa.getRootAbility();

        final SpellAbility gainLife = sa.findSubAbilityByType(ApiType.GainLife);
        final SpellAbility loseLife = sa.findSubAbilityByType(ApiType.LoseLife);
        final SpellAbility getPoison = sa.findSubAbilityByType(ApiType.Poison);

        //if a spell is used don't count the card
        if (sa.isSpell() && source.isInZone(ZoneType.Hand)) {
            computerHandSize -= 1;
        }

        int numCards = 1;
        if (sa.hasParam("NumCards")) {
            numCards = AbilityUtils.calculateAmount(source, sa.getParam("NumCards"), sa);
        }

        if (sa.costHasManaX() && sa.getRootAbility().getXManaCostPaid() == null && source != null
                && AiCardLists.has(AiCardLists.Role.DREDGE_REFILL, source)) {
            // Breakthrough for the dredge line: X=0 draws four and throws the hand away, which is the point.
            sa.getRootAbility().setXManaCostPaid(0);
        }

        boolean xPaid = false;
        final String num = sa.getParam("NumCards");
        if (num != null && num.equals("X")) {
            if (sa.getSVar(num).equals("Count$xPaid")) {
                // Set PayX here to maximum value.
                if (drawback && root.getXManaCostPaid() != null) {
                    numCards = root.getXManaCostPaid();
                } else {
                    numCards = ComputerUtilCost.setMaxXValue(sa, ai, sa.isTrigger());
                    // try not to overdraw
                    int safeDraw = Math.abs(Math.min(computerMaxHandSize - computerHandSize, computerLibrarySize - 3));
                    if (source.isInstant() || source.isSorcery()) { safeDraw++; } // card will be spent
                    numCards = Math.min(numCards, safeDraw);

                    // assuming CostPayLife is the one with X
                    if (sa.getPayCosts().hasSpecificCostType(CostPayLife.class)) {
                        // [Necrologia, Pay X Life : Draw X Cards]
                        // Don't draw more than what's "safe" and don't risk a near death experience
                        boolean aggroAI = AiProfileUtil.getBoolProperty(ai, AiProps.PLAY_AGGRO);
                        while (ComputerUtil.aiLifeInDanger(ai, aggroAI, numCards) && numCards > 0) {
                            numCards--;
                        }
                    }

                    root.setXManaCostPaid(numCards);
                    assumeSafeX = true;
                }
                xPaid = true;
            } else if (sa.getSVar(num).equals("Count$Converge")) {
                numCards = ComputerUtilMana.getConvergeCount(sa, ai);
            }
        }

        // Logic for cards that require special handling
        if ("YawgmothsBargain".equals(logic)) {
            return SpecialCardAi.YawgmothsBargain.consider(ai, sa);
        }
        if ("CommandersInsight".equals(logic)) {
            // NumCards$ Z (commander casts Plus X): the xPaid branch above is keyed on a
            // literal NumCards$ X, so X was never announced and numCards read 0.
            return SpecialCardAi.CommandersInsight.consider(ai, sa, mandatory);
        }
        if (!drawback && !mandatory && sa.isSpell()
                && "Lifestream's Blessing".equals(source.getName())) {
            // NumCards$ X is Count$LastStateBattlefieldWithFallback, which AbilityUtils reads as 0
            // until the card has been cast, so the generic path below always saw a zero-card draw.
            // Host name, not getAbilitySourceName: a foretold copy's original host is face down in
            // exile, and canPlayAndPayFor has already switched the host to its face-up copy.
            return SpecialCardAi.LifestreamsBlessing.consider(ai, sa);
        }

        // Generic logic for all cards that do not need any special handling

        // TODO: if xPaid and one of the below reasons would fail, instead of
        // bailing reduce toPay amount to acceptable level
        if (sa.usesTargeting()) {
            sa.resetTargets();

            // if it wouldn't draw anything and its not mandatory, skip it
            if (numCards == 0 && !mandatory && (!drawback || mode)) {
                return false;
            }

            PlayerCollection players = game.getPlayers().filter(PlayerPredicates.isTargetableBy(sa));

            if (players.isEmpty()) {
                return false;
            }

            PlayerCollection opps = players.filter(PlayerPredicates.isOpponentOf(ai));

            for (Player oppA : opps) {
                if (sa.isCurse() && ai.canDraw() && oppA.canLoseLife()) { // Risk Factor
                    if (numCards >= computerLibrarySize - 3) {
                        if (ai.isCardInPlay("Laboratory Maniac")) {
                            sa.getTargets().add(oppA);
                            return true;
                        }
                    } else if (computerHandSize + numCards <= computerMaxHandSize) {
                        sa.getTargets().add(oppA);
                        return true;
                    }
                }

                // try to kill opponent
                if (oppA.cantLoseCheck(GameLossReason.Milled) || !oppA.canDraw()) {
                    continue;
                }

                // try to mill opponent
                if (numCards >= oppA.getCardsIn(ZoneType.Library).size()) {
                    // but only it he doesn't have Laboratory Maniac
                    // also disable it for other checks later too
                    if (oppA.isCardInPlay("Laboratory Maniac")) {
                        continue;
                    }

                    sa.getTargets().add(oppA);
                    return true;
                }

                // try to make opponent pay to death
                if (loseLife != null && oppA.canLoseLife()) {
                    // loseLife for Target
                    if (loseLife.hasParam("Defined") && "Targeted".equals(loseLife.getParam("Defined"))) {
                        // currently all Draw / Lose cards use the same value
                        // for drawing and losing life
                        if (numCards >= oppA.getLife()) {
                            if (xPaid) {
                                root.setXManaCostPaid(oppA.getLife());
                            }
                            sa.getTargets().add(oppA);
                            return true;
                        }
                    }
                }

                // that opponent can gain life and also lose life and that life gain is negative
                if (gainLife != null && oppA.canGainLife() && oppA.canLoseLife() && ComputerUtil.lifegainNegative(oppA, source)) {
                    if (gainLife.hasParam("Defined") && "Targeted".equals(gainLife.getParam("Defined"))) {
                        if (numCards >= oppA.getLife()) {
                            if (xPaid) {
                                root.setXManaCostPaid(oppA.getLife());
                            }
                            sa.getTargets().add(oppA);
                            return true;
                        }
                    }
                }

                // try to make opponent lose to poison
                // currently only Caress of Phyrexia
                if (getPoison != null && oppA.canReceiveCounters(CounterEnumType.POISON)) {
                    if (oppA.getPoisonCounters() + numCards > 9) {
                        sa.getTargets().add(oppA);
                        return true;
                    }
                }
                // we're trying to save ourselves from death
                // (e.g. Bargain), so target the opp anyway
                if (logic.startsWith("LifeLessThan.")) {
                    int threshold = Integer.parseInt(logic.substring(logic.indexOf(".") + 1));
                    sa.getTargets().add(oppA);
                    return ai.getLife() < threshold;
                }
            }
            
            boolean aiTarget = sa.canTarget(ai) && (mandatory || ai.canDraw());
            // checks what the ai prevent from casting it on itself
            // if spell is not mandatory
            if (aiTarget && !ai.cantLose()) {
                if (numCards >= computerLibrarySize - 3
                        && !(pileDrawOn(ai) && DoomsdayPile.drawsThroughPile(ai, numCards))) {
                    if (xPaid) {
                        numCards = computerLibrarySize - 1;
                        if (numCards <= 0 && !mandatory) {
                            // not drawing anything, so don't do it
                            return false;
                        }
                    } else if (!ai.isCardInPlay("Laboratory Maniac")) {
                        aiTarget = false;
                    }
                }

                if (loseLife != null && ai.canLoseLife()) {
                    if (numCards >= ai.getLife() + 5) {
                        if (xPaid) {
                            numCards = Math.min(numCards, ai.getLife() - 5);
                            if (numCards <= 0) {
                                aiTarget = false;
                            }
                        } else {
                            aiTarget = false;
                        }
                    }
                }

                if (getPoison != null && ai.canReceiveCounters(CounterEnumType.POISON)) {
                    if (numCards + ai.getPoisonCounters() >= 8) {
                        aiTarget = false;
                    }
                }

                if (xPaid) {
                    root.setXManaCostPaid(numCards);
                }
            }

            if (aiTarget) {
                if (!ai.isCardInPlay("Laboratory Maniac") && computerHandSize + numCards > computerMaxHandSize && game.getPhaseHandler().isPlayerTurn(ai)) {
                    if (xPaid) {
                        numCards = computerMaxHandSize - computerHandSize;
                        if (source.isInZone(ZoneType.Hand)) {
                            numCards++; // the card will be spent
                        }
                        root.setXManaCostPaid(numCards);
                    } else {
                        // Don't draw too many cards and then risk discarding cards at EOT
                        if (!drawback && !mandatory) {
                            return false;
                        }
                    }
                }

                sa.getTargets().add(ai);
                return true;
            }

            // try to benefit ally
            for (Player ally : ai.getAllies()) {
                // try to select ally to help
                if (!sa.canTarget(ally) || !ally.canDraw()) {
                    continue;
                }

                // use xPaid abilities only for itself
                if (xPaid) {
                    continue;
                }

                // ally would draw more than it can
                if (numCards >= ally.getCardsIn(ZoneType.Library).size()) {
                    if (!ally.isCardInPlay("Laboratory Maniac")) {
                        continue;
                    }
                }

                // ally would lose because of life lost
                if (loseLife != null && ally.canLoseLife()) {
                    if (numCards < ai.getLife() - 5) {
                        continue;
                    }
                }

                // ally would lose because of poison
                if (getPoison != null && ally.canReceiveCounters(CounterEnumType.POISON) && ally.getPoisonCounters() + numCards > 9) {
                        continue;
                }

                sa.getTargets().add(ally);
                return true;
            }

            // no nice targets, don't do it
            if (!mandatory) {
                // Symmetric draw: the same resolution draws us at least as many cards as it
                // hands the targeted opponent. The untargeted equivalents (Vision Skeins,
                // Words of Wisdom) already pass the non-targeted branch below; an
                // opponent-only target must not veto the whole spell, chapter or trigger.
                final Player symOpp = chooseSymmetricDrawOpponent(ai, sa, opps, numCards, xPaid,
                        computerLibrarySize, computerMaxHandSize, loseLife, gainLife, getPoison);
                if (symOpp != null) {
                    sa.getTargets().add(symOpp);
                    return true;
                }
                return false;
            }

            // still try to target opponent first
            Player oppMin = opps.min(PlayerPredicates.compareByLife());
            if (oppMin != null) {
                sa.getTargets().add(oppMin);
                return true;
            }

            // final solution for a possible target
            Player result = players.min(PlayerPredicates.compareByLife());
            if (result != null) {
                sa.getTargets().add(result);
                return true;
            }
        } else if (!mandatory) {
            // ability is not targeted

            // TODO: consider if human is the defined player

            if ((numCards == 0 || !ai.canDraw()) && (!drawback || mode)) {
                return false;
            }

            if (numCards >= computerLibrarySize - 3
                    && !(pileDrawOn(ai) && DoomsdayPile.drawsThroughPile(ai, numCards))) {
                // combo-aware AI (spec 2026-10-22 section 6.4): or the draw that finishes a line on our emptied library
                // (finishesLine needs an empty library and drawsThroughPile a non-empty one, so they never meet)
                if ((ai.isCardInPlay("Laboratory Maniac") && !ai.cantWin()) || ComboExecute.finishesLine(ai, sa)) {
                    return true;
                }
                // Don't deck yourself
                return false;
            }

            if (computerHandSize + numCards > computerMaxHandSize
                    && !AlurenPlan.digging(ai)) {
                // Don't draw too many cards and then risk discarding cards at EOT
                 if (game.getPhaseHandler().isPlayerTurn(ai)
                        && !sa.isTrigger()
                        && !assumeSafeX
                        && !drawback) {
                     return false;
                 }

                if (computerHandSize > computerMaxHandSize
                        && !SpecialCardAi.ArcanisTheOmnipotentHandSize.drawsPastMaxHand(ai, sa)) {
                    // Don't make my hand size get too big if already at max
                    // (Arcanis the Omnipotent, dead-card batch 4, row 70, part 70A: not for its own {T} draw under
                    // "no maximum hand size", where cleanup never trims the hand and this refusal locked that draw
                    // for the rest of the game; the floor leaves at least four cards in the library. RNG-free; a
                    // false keeps the stock refusal.)
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean hasConditionParam(final SpellAbility s) {
        for (final String key : s.getMapParams().keySet()) {
            if (key.startsWith("Condition")) {
                return true;
            }
        }
        return false;
    }

    /**
     * The opponent to target with a non-mandatory, opponent-only draw that is symmetric: the
     * same resolution draws the AI at least as many cards ("you and target opponent each draw",
     * or a fixed Draw for us elsewhere in the chain, as in The Wedding of River Song). Returns
     * null to keep the stock refusal. Draws no random numbers, like the return false it replaces.
     */
    private static Player chooseSymmetricDrawOpponent(final Player ai, final SpellAbility sa, final PlayerCollection opps,
            final int numCards, final boolean xPaid, final int librarySize, final int maxHandSize,
            final SpellAbility loseLife, final SpellAbility gainLife, final SpellAbility poison) {
        // SHAPE: a fixed, unconditional, single-target draw that cannot target us, and whose target is a drawer
        if (xPaid || numCards <= 0 || !StringUtils.isNumeric(sa.getParamOrDefault("NumCards", "1"))
                || sa.isCurse() || sa.canTarget(ai)
                || loseLife != null || gainLife != null || poison != null
                || sa.hasParam("UnlessCost") || sa.hasParam("Upto") || hasConditionParam(sa)
                || sa.getMaxTargets() != 1) {
            return null;
        }
        // a root spell keeps the stock refusal here on every route, effect casts included (Secret
        // Rendezvous's own cast is judged by SpecialCardAi.SecretRendezvous from checkApiLogic)
        if (sa.isSpell() && sa.getParent() == null) {
            return null;
        }
        final String defined = sa.getParam("Defined");
        if (defined != null && !"TargetedAndYou".equals(defined)) {
            return null; // Defined$ You and the like: the target is not the drawer
        }
        int selfDraw = "TargetedAndYou".equals(defined) ? numCards : 0;
        for (SpellAbility s = sa.getRootAbility(); s != null; s = s.getSubAbility()) {
            if (s == sa || s.getApi() != ApiType.Draw || s.usesTargeting()) {
                continue;
            }
            if (!"You".equals(s.getParamOrDefault("Defined", "You"))) {
                continue;
            }
            if (s.hasParam("UnlessCost") || s.hasParam("Upto") || s.hasParam("OptionalDecider") || hasConditionParam(s)) {
                continue;
            }
            final String n = s.getParamOrDefault("NumCards", "1");
            if (!StringUtils.isNumeric(n)) {
                continue; // only a fixed, unconditional draw for us counts
            }
            selfDraw = Math.max(selfDraw, Integer.parseInt(n));
        }
        // FLOOR 1, parity: never give an opponent more cards than we draw in the same resolution
        if (selfDraw < numCards) {
            return null;
        }
        // FLOOR 2, our own draw is safe: no deck-out, no discard to hand size on our turn
        if (!ai.canDraw() || selfDraw >= librarySize - 3) {
            return null;
        }
        final Card host = sa.getHostCard();
        final boolean hostInHand = host != null && host.isInZone(ZoneType.Hand);
        final int handExcl = ai.getCardsIn(ZoneType.Hand).size() - (hostInHand ? 1 : 0);
        if (handExcl + selfDraw > maxHandSize && ai.getGame().getPhaseHandler().isPlayerTurn(ai)) {
            return null;
        }
        // FLOOR 3, refuel guard: when the resolution nets us fewer cards than the opponent gets
        // (an instant or sorcery from hand is spent), never refill an opponent holding fewer cards than we do
        final boolean spent = hostInHand && (host.isInstant() || host.isSorcery());
        final boolean behindOnCards = selfDraw - (spent ? 1 : 0) < numCards;
        Player best = null;
        for (final Player opp : opps) {
            // FLOOR 5: never feed an opponent's draw triggers (Psychosis Crawler, Niv-Mizzet, Sheoldred)
            if (opp.getCardsIn(ZoneType.Battlefield).anyMatch(c -> c.getTriggers().anyMatch(t -> t.getMode() == TriggerType.Drawn))) {
                continue;
            }
            if (!opp.canDraw()) {
                return opp; // pure gain
            }
            // FLOOR 4: never draw an opponent into an empty library (the mill-kill branch above handled the good case)
            if (numCards >= opp.getCardsIn(ZoneType.Library).size()) {
                continue;
            }
            final int oppHand = opp.getCardsIn(ZoneType.Hand).size();
            if (behindOnCards && handExcl > oppHand) {
                continue;
            }
            // cards are worth least to the fullest hand
            if (best == null || oppHand > best.getCardsIn(ZoneType.Hand).size()) {
                best = opp;
            }
        }
        return best;
    }

    @Override
    protected AiAbilityDecision doTriggerNoCost(Player ai, SpellAbility sa, boolean mandatory) {
        // triggers skip checkApiLogic, so decide the draw here too
        if (refusesPeaceInOurTime(ai, sa)) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
        if (targetAI(ai, sa, mandatory)) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
    }

    /* (non-Javadoc)
     * @see forge.card.ability.SpellAbilityAi#confirmAction(forge.game.player.Player, forge.card.spellability.SpellAbility, forge.game.player.PlayerActionConfirmMode, java.lang.String)
     */
    @Override
    public boolean confirmAction(Player player, SpellAbility sa, PlayerActionConfirmMode mode, String message, Map<String, Object> params) {
        if ("AttackTaxDraw".equals(sa.getParam("AILogic"))
                && !forge.ai.AttackRestrictionDeal.worthTaking(player, sa.getHostCard().getController())) {
            return false; // The Second Doctor: the card is not worth an attack it wants to make
        }
        int numCards = sa.hasParam("NumCards") ? AbilityUtils.calculateAmount(sa.getHostCard(), sa.getParam("NumCards"), sa) : 1;
        // AI shouldn't mill itself
        if (numCards < player.getZone(ZoneType.Library).size())
            return true;
        // except it has Laboratory Maniac (or, combo-aware AI, spec 2026-10-22 section 6.4: the draw finishes a line)
        return player.isCardInPlay("Laboratory Maniac") || ComboExecute.finishesLine(player, sa);
    }

    @Override
    public boolean willPayUnlessCost(Player payer, SpellAbility sa, Cost cost, boolean alreadyPaid, FCollectionView<Player> payers) {
        if ("Witch's Mark".equals(ComputerUtilAbility.getAbilitySourceName(sa))
                && !SpecialCardAi.WitchsMark.willRummage(payer, sa)) {
            // every Zada, Hedron Grinder copy asks again: stop before decking us or feeding punishers
            return false;
        }
        final Card host = sa.getHostCard();
        final String aiLogic = sa.getParam("UnlessAI");

        if ("LowPriority".equals(aiLogic) && MyRandom.getRandom().nextInt(100) < 67) {
            return false;
        }

        // Risk Factor Effects
        for (Player p : AbilityUtils.getDefinedPlayers(host, sa.getParam("Defined"), sa)) {
            if (p.isOpponentOf(payer)) {
                if (!p.canDraw()) {
                    return false;
                }
                if (cost.hasSpecificCostType(CostDamage.class)) {
                    if (!payer.canLoseLife()) {
                        continue;
                    }
                    final CostDamage pay = cost.getCostPartByType(CostDamage.class);
                    int realDamage = ComputerUtilCombat.predictDamageTo(payer, pay.getAbilityAmount(sa), host, false);
                    if (payer.getLife() < realDamage * 2) {
                        return false;
                    }
                }
            }
        }
        // TODO add logic for Discard + Draw Effects

        final boolean stock = super.willPayUnlessCost(payer, sa, cost, alreadyPaid, payers);
        // Mystic Remora's {4} (dead-card batch 4, row 69): pay only when it costs no cast this turn
        if (stock && host != null && SpecialCardAi.MysticRemoraTax.NAME.equals(host.getName())
                && !SpecialCardAi.MysticRemoraTax.willPay(payer, sa, cost)) {
            // RNG parity: A approved here (stock is A's answer) and went on to PlayerControllerAi.
            // payCostToPreventEffect's canPayCost, whose test payment draws (ComputerUtilMana.isManaSourceReserved).
            // Make the same call, so a {4} that A could not pay either leaves the random stream where A left it.
            ComputerUtilCost.canPayCost(cost, sa, payer, true);
            return false;
        }
        return stock;
    }
}
