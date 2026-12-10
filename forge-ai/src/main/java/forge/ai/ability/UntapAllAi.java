package forge.ai.ability;

import forge.ai.AiAbilityDecision;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilAbility;
import forge.ai.SpecialCardAi;
import forge.ai.SpellAbilityAi;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.card.CardLists;
import forge.game.card.CardPredicates;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.AbilitySub;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

public class UntapAllAi extends SpellAbilityAi {
    // Runs inside SpellAbilityAi.canPlay, so restrictions, phase/AILogic, runaway, cost (willPayCosts) and condition checks still apply
    @Override
    protected AiAbilityDecision checkApiLogic(Player aiPlayer, SpellAbility sa) {
        final Card source = sa.getHostCard();

        // The fork's three name gates below answer for their cards ahead of upstream's rule. Since upstream's
        // c57f3aab6bf they run here, inside SpellAbilityAi.canPlay: after its restriction, AILogic, phase and runaway
        // checks, and before its willPayCosts and checkConditions (they used to override canPlay, skipping all of those).
        if ("Reins of Power".equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Army swap / defensive fog; every other UntapAll card takes
            // exactly the path it took before this branch.
            return SpecialCardAi.ReinsOfPower.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.DramaticReversal.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Dead-card batch 4, row 33. The no-SubAbility fallthrough below refused every cast at a
            // draw-free point until upstream's c57f3aab6bf, which casts it whenever a nonland permanent
            // of ours is tapped. The fork keeps its own evaluator (ruling R2 of the merge of upstream
            // ebd5c068f1f): DramaticReversal.consider answers instead and draws nothing on any decline.
            // Free and copied casts (Isochron Scepter, Mnemonic Deluge, cascade) never reach
            // checkApiLogic and stay on doTriggerNoCost. Every other UntapAll card takes the path below.
            return SpecialCardAi.DramaticReversal.consider(aiPlayer, sa);
        }

        if (SpecialCardAi.MercifulMandate.isOwnHandCast(aiPlayer, sa)) {
            // Dead-card batch 5, row 14: a fog that ends the opponent's combat, judged only as that
            // (SpecialCardAi.MercifulMandate); a Play-effect cast or a copy keeps the stock path below.
            return SpecialCardAi.MercifulMandate.consider(aiPlayer, sa);
        }

        final AbilitySub abSub = sa.getSubAbility();
        if (abSub == null && !sa.isSpell()) {
            // activated abilities without a sub-ability (e.g. Beledros Witherbloom, Patron of the Orochi) keep the
            // previous behavior: they need a strategic evaluation, not just "at least one matching permanent is tapped"
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
        if (abSub != null && ApiType.AddPhase == abSub.getApi()
                && source.getGame().getPhaseHandler().getPhase().isBefore(PhaseType.COMBAT_END)) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
        // Also consider spells without a sub-ability (e.g. Dramatic Reversal): previously the AI never cast them
        CardCollectionView list = CardLists.filter(aiPlayer.getGame().getCardsIn(ZoneType.Battlefield), CardPredicates.TAPPED);
        final String valid = sa.getParamOrDefault("ValidCards", "");
        list = CardLists.getValidCards(list, valid, source.getController(), source, sa);
        // don't untap if only opponent benefits
        if (list.anyMatch(CardPredicates.isControlledByAnyOf(aiPlayer.getYourTeam()))) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
    }

    @Override
    protected AiAbilityDecision doTriggerNoCost(Player aiPlayer, SpellAbility sa, boolean mandatory) {
        Card source = sa.getHostCard();

        if (sa.hasParam("ValidCards")) {
            String valid = sa.getParam("ValidCards");
            CardCollectionView list = CardLists.filter(aiPlayer.getGame().getCardsIn(ZoneType.Battlefield), CardPredicates.TAPPED);
            list = CardLists.getValidCards(list, valid, source.getController(), source, sa);
            return (mandatory || !list.isEmpty()) ? new AiAbilityDecision(100, AiPlayDecision.WillPlay) : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        return mandatory ? new AiAbilityDecision(100, AiPlayDecision.WillPlay) : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
    }
}
