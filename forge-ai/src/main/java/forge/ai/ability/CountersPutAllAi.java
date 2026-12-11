package forge.ai.ability;

import com.google.common.collect.Lists;
import forge.ai.AiAbilityDecision;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilAbility;
import forge.ai.ComputerUtilCost;
import forge.ai.SpecialCardAi;
import forge.ai.SpellAbilityAi;
import forge.game.ability.AbilityUtils;
import forge.game.card.Card;
import forge.game.card.CardLists;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.PlayerActionConfirmMode;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.TargetRestrictions;
import forge.game.zone.ZoneType;

import java.util.List;
import java.util.Map;

public class CountersPutAllAi extends SpellAbilityAi {
    @Override
    protected AiAbilityDecision checkApiLogic(Player ai, SpellAbility sa) {
        if (SpecialCardAi.BlackSunsZenith.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))
                && !sa.isCastFromPlayEffect()) {
            // Dead-card batch 2, row 37: "Put X -1/-1 counters on each creature." The curse branch
            // below pays the MAX affordable X (setMaxXValue: test payments that draw MyRandom on
            // every evaluation) and approves whenever three opposing creatures die, never counting
            // ours. The evaluator chooses X or declines with X null. A Play-effect cast (Nathan
            // Drake's theft) keeps the stock path exactly as before, and every other PutCounterAll
            // card pays one string compare.
            return SpecialCardAi.BlackSunsZenith.consider(ai, sa);
        }

        // AI needs to be expanded, since this function can be pretty complex
        // based on what the expected targets could be
        final Card source = sa.getHostCard();
        List<Card> hList;
        List<Card> cList;
        final String type = sa.getParam("CounterType");
        final String amountStr = sa.getParamOrDefault("CounterNum", "1");
        final String valid = sa.getParam("ValidCards");
        final String logic = sa.getParamOrDefault("AILogic", "");
        final boolean curse = sa.isCurse();
        final TargetRestrictions tgt = sa.getTargetRestrictions();

        // TODO support ValidCards2 directly instead
        if ("OwnCreatsAndOtherPWs".equals(logic)) {
            hList = CardLists.getValidCards(ai.getWeakestOpponent().getCardsIn(ZoneType.Battlefield), "Creature.YouCtrl,Planeswalker.YouCtrl+Other", source.getController(), source, sa);
            cList = CardLists.getValidCards(ai.getCardsIn(ZoneType.Battlefield), "Creature.YouCtrl,Planeswalker.YouCtrl+Other", source.getController(), source, sa);
        } else {
            hList = CardLists.getValidCards(ai.getWeakestOpponent().getCardsIn(ZoneType.Battlefield), valid, source.getController(), source, sa);
            cList = CardLists.getValidCards(ai.getCardsIn(ZoneType.Battlefield), valid, source.getController(), source, sa);
        }

        if (logic.equals("AtEOTOrBlock")) {
            if (!ai.getGame().getPhaseHandler().is(PhaseType.END_OF_TURN) && !ai.getGame().getPhaseHandler().is(PhaseType.COMBAT_DECLARE_BLOCKERS)) {
                return new AiAbilityDecision(0, AiPlayDecision.AnotherTime);
            }
        }

        if (tgt != null) {
            Player pl = curse ? ai.getWeakestOpponent() : ai;
            sa.resetTargets();
            if (!sa.canTarget(pl)) {
                return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
            }
            sa.getTargets().add(pl);

            hList = CardLists.filterControlledBy(hList, pl);
            cList = CardLists.filterControlledBy(cList, pl);
        }

        // TODO improve X value to don't overpay when extra mana won't do
        // anything more useful
        final int amount;
        if (amountStr.equals("X") && sa.getSVar(amountStr).equals("Count$xPaid")) {
            amount = ComputerUtilCost.setMaxXValue(sa, ai, sa.isTrigger());
        } else {
            amount = AbilityUtils.calculateAmount(source, amountStr, sa);
        }

        if (curse) {
            if (type.equals("M1M1")) {
                final List<Card> killable = CardLists.filter(hList, c -> c.getNetToughness() <= amount);
                if (killable.size() <= 2) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            } else {
                // make sure compy doesn't harm his stuff more than human's
                // stuff
                if (cList.size() > hList.size()) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            }
        } else {
            // human has more things that will benefit, don't play
            if (hList.size() >= cList.size()) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }

            //Check for cards that could profit from the ability
            PhaseHandler phase = ai.getGame().getPhaseHandler();
            if (type.equals("P1P1") && sa.isAbility() && source.isCreature()
                    && sa.getPayCosts().hasTapCost()
                    && sa instanceof AbilitySub
                    && (!phase.isPlayerNextTurn(ai)
                    || phase.getPhase().isBefore(PhaseType.COMBAT_DECLARE_BLOCKERS))) {
                boolean combatants = false;
                for (Card c : hList) {
                    if (!c.equals(source) && c.isUntapped()) {
                        combatants = true;
                        break;
                    }
                }
                if (!combatants) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            }
        }

        if (playReusable(ai, sa)) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }

        return super.checkApiLogic(ai, sa);
    }

    @Override
    public AiAbilityDecision chkDrawback(Player ai, SpellAbility sa) {
        if ("Filigree Vector".equals(ComputerUtilAbility.getAbilitySourceName(sa)) && sa.getParent() != null
                && "Creature.IsRemembered".equals(sa.getParam("ValidCards"))) {
            // Filigree Vector: ValidCards$ Creature.IsRemembered / ValidCards2$ Artifact.IsImprinted are
            // filled at resolution by the two target-holder Pumps above it (RememberTargets /
            // ImprintCards), so both lists in checkApiLogic are empty at decision time and
            // "hList >= cList" (0 >= 0) refused every consult, vetoing the whole permanent at
            // AiController.checkETBEffects (BadEtbEffects). The Pumps already chose, our own
            // creatures and artifacts only, so nothing is left to decide here. The stock path drew
            // no random number before that refusal, so skipping it keeps the draw count.
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        if (SpecialCardAi.UnbreakableFormation.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))
                && sa.getParent() != null) {
            // Unbreakable Formation's Addendum rider (DBPutCounters): its ConditionPresent$ Card.wasCast
            // on Self can never hold while the card is still in hand (castFrom stays null until the
            // spell is on the stack), so canPlay -> checkConditions (SpellAbilityAi :114-118) refused
            // every consult with ConditionsNotMet and vetoed the stock PumpAllAi root's yes. The root
            // already judged the cast; this rider only puts +1/+1 counters on our own creatures and
            // still resolves or not by its own conditions. The stock path drew no random number
            // before that refusal, and the evaluator draws none either.
            return SpecialCardAi.UnbreakableFormation.considerAddendum(ai, sa);
        }
        if (SpecialCardAi.EcstaticBeauty.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))
                && SpecialCardAi.EcstaticBeauty.isSuspendRider(sa)
                && SpecialCardAi.EcstaticBeauty.worthResolving(ai, sa)) {
            // Ecstatic Beauty's DBPumpAll (ValidCards$ Card.IsRemembered+withSuspend, ValidZone$ Exile)
            // names the cards its root Dig exiles at resolution, but checkApiLogic compares two
            // BATTLEFIELD lists (ValidZone is not read there, nothing is remembered yet), so 0 >= 0
            // (:87) refused every consult and vetoed both the hard cast (AiController.canPlaySa) and
            // Suspend's last-counter free cast (PlayAi.chooseSingleCard -> canPlayFromEffectAI). The
            // owner-only value floor is in worthResolving; a decline falls through to the stock
            // refusal below, which drew no random number.
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        return canPlay(ai, sa);
    }
    /* (non-Javadoc)
     * @see forge.card.ability.SpellAbilityAi#confirmAction(forge.game.player.Player, forge.card.spellability.SpellAbility, forge.game.player.PlayerActionConfirmMode, java.lang.String)
     */
    @Override
    public boolean confirmAction(Player player, SpellAbility sa, PlayerActionConfirmMode mode, String message, Map<String, Object> params) {
        return player.getCreaturesInPlay().size() >= player.getWeakestOpponent().getCreaturesInPlay().size();
    }

    @Override
    protected AiAbilityDecision doTriggerNoCost(final Player aiPlayer, final SpellAbility sa, final boolean mandatory) {
        if (sa.usesTargeting()) {
            List<Player> players = Lists.newArrayList();
            if (!sa.isCurse()) {
                players.add(aiPlayer);
            }
            players.addAll(aiPlayer.getOpponents());
            players.addAll(aiPlayer.getAllies());
            if (sa.isCurse()) {
                players.add(aiPlayer);
            }

            for (final Player p : players) {
                if (sa.canTarget(p)) {
                    boolean preferred = (sa.isCurse() && p.isOpponentOf(aiPlayer)) || (!sa.isCurse() && p == aiPlayer);
                    sa.resetTargets();
                    sa.getTargets().add(p);
                    if (preferred) {
                        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                    }

                    if (mandatory) {
                        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                    }
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            }
        }

        if (mandatory) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }

        return canPlay(aiPlayer, sa);
    }
}
