package forge.ai.ability;

import forge.ai.AiAbilityDecision;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilAbility;
import forge.ai.SpecialCardAi;
import forge.ai.SpellAbilityAi;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;

/** 
 * TODO: Write javadoc for this type.
 *
 */
public class AddPhaseAi extends SpellAbilityAi {

    @Override
    protected AiAbilityDecision canPlay(Player aiPlayer, SpellAbility sa) {
        if (SpecialCardAi.WorldAtWar.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Dead-card batch 5, row 48: the paid hand cast only (the rebound cast from exile goes through
            // doTriggerNoCost and the default checkApiLogic, unchanged). Every other AddPhase card keeps the
            // unconditional refusal below.
            return SpecialCardAi.WorldAtWar.consider(aiPlayer, sa);
        }
        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
    }

}
