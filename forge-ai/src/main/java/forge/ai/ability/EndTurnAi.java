package forge.ai.ability;


import forge.ai.AiAbilityDecision;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilAbility;
import forge.ai.SpecialCardAi;
import forge.ai.SpellAbilityAi;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.combat.Combat;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.PlayerActionConfirmMode;
import forge.game.spellability.SpellAbility;

import java.util.Map;

/** 
 * TODO: Write javadoc for this type.
 *
 */
public class EndTurnAi extends SpellAbilityAi  {

    @Override
    protected AiAbilityDecision doTriggerNoCost(Player aiPlayer, SpellAbility sa, boolean mandatory) {
        if (mandatory) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        } else {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
    }

    @Override
    public AiAbilityDecision chkDrawback(Player aiPlayer, SpellAbility sa) {
        // Merciful Mandate (dead-card batch 5, row 14): its root UntapAll is judged by
        // SpecialCardAi.MercifulMandate.consider (UntapAllAi.checkApiLogic); the Optional sub ends the
        // combat only on an opponent's turn with attackers on us and no extra combat queued.
        if (SpecialCardAi.MercifulMandate.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))
                && sa.getApi() == ApiType.EndCombatPhase) {
            return SpecialCardAi.MercifulMandate.endsCombatNow(aiPlayer)
                    ? new AiAbilityDecision(100, AiPlayDecision.WillPlay)
                    : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
        // Mandate of Peace, one of the two EndCombatPhase scripts (Merciful Mandate is the other,
        // judged above): its root SP$ Effect is judged by
        // EffectAi's AILogic$ Fog branch (FogAi.canPlay: the opponent's declare-blockers step,
        // an empty stack, lifeInDanger). Ending combat is only ever wanted as the defender, so
        // this sub re-checks that side on its own instead of trusting the parent's logic.
        if ("Mandate of Peace".equals(ComputerUtilAbility.getAbilitySourceName(sa))
                && sa.getApi() == ApiType.EndCombatPhase) {
            final Game game = aiPlayer.getGame();
            final Combat combat = game.getCombat();
            final PhaseHandler ph = game.getPhaseHandler();
            // An extra combat queued after this one (Hexplate Wallbreaker, Scourge of the Throne,
            // Combat Celebrant): endCombatPhaseByEffect advances into it without onPhaseBegin, so no
            // Combat object exists and COMBAT_DECLARE_ATTACKERS throws (PhaseHandler:306). Hold the
            // card for the last combat instead.
            for (PhaseType step : PhaseType.PHASE_GROUPS.get(2)) {
                if (ph.hasExtraPhaseAfter(PhaseType.COMBAT_END, step)) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            }
            if (combat != null && !ph.isPlayerTurn(aiPlayer)
                    && !combat.getAttackersOf(aiPlayer).isEmpty()) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
        }
        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
    }

    @Override
    public boolean confirmAction(Player player, SpellAbility sa, PlayerActionConfirmMode mode, String message,
            Map<String, Object> params) {
        // Merciful Mandate's Optional EndCombatPhase sub (dead-card batch 5, row 14): end the combat
        // only while it still stops an attack on us (SpecialCardAi.MercifulMandate.endsCombatNow).
        // Every other host answers as before (SpellAbilityAi's default).
        if (SpecialCardAi.MercifulMandate.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))
                && sa.getApi() == ApiType.EndCombatPhase) {
            return SpecialCardAi.MercifulMandate.endsCombatNow(player);
        }
        return super.confirmAction(player, sa, mode, message, params);
    }

    /* (non-Javadoc)
     * @see forge.card.abilityfactory.SpellAiLogic#canPlayAI(forge.game.player.Player, java.util.Map, forge.card.spellability.SpellAbility)
     */
    @Override
    protected AiAbilityDecision canPlay(Player aiPlayer, SpellAbility sa) {
        if (SpecialCardAi.TimeStop.isOwnHandCast(aiPlayer, sa)) {
            // Time Stop (dead-card batch 5, row 53): an opponent's turn, nothing of ours on the stack, a spell worth
            // a card on top or a combat that endangers us. Every other EndTurn card keeps the stock refusal.
            return SpecialCardAi.TimeStop.consider(aiPlayer, sa);
        }
        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
    }
}
