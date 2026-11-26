package forge.ai.ability;

import forge.ai.*;
import forge.game.Game;
import forge.game.GameObject;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardLists;
import forge.game.combat.Combat;
import forge.game.cost.Cost;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class PumpAllAi extends PumpAiBase {

    /* (non-Javadoc)
     * @see forge.card.abilityfactory.SpellAiLogic#canPlayAI(forge.game.player.Player, java.util.Map, forge.card.spellability.SpellAbility)
     */
    @Override
    protected AiAbilityDecision checkApiLogic(final Player ai, final SpellAbility sa) {
        final Card source = sa.getHostCard();
        final Game game = ai.getGame();
        final Combat combat = game.getCombat();
        final Cost abCost = sa.getPayCosts();
        final String logic = sa.getParamOrDefault("AILogic", "");

        if (SpecialCardAi.ToxicDeluge.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))
                || (source != null && SpecialCardAi.ToxicDeluge.NAME.equals(source.getName()))) { // face-down exile: source name is ""
            // Dead-card batch 2, row 11: "pay X life, all creatures get -X/-X". Nothing below
            // chooses this non-mana X (NumAtt/NumDef read -0), and without IsCurse the stock path
            // judges a 0/0 pump of our own creatures. The evaluator chooses X or declines with X
            // null, drawing nothing; every other PumpAll card takes the path it took before.
            return SpecialCardAi.ToxicDeluge.consider(ai, sa);
        }

        if (SpecialCardAi.NuclearFallout.isNuclearFallout(sa)) {
            // Dead-card batch 5, row 34: "each creature gets twice -X/-X, each player gets X rad
            // counters". Nothing below chooses this mana X (NumAtt/NumDef read -0), and without
            // IsCurse the stock path judges a 0/0 pump of our own creatures. The evaluator chooses X
            // or declines with X null, drawing nothing; every other PumpAll card takes the path it
            // took before.
            return SpecialCardAi.NuclearFallout.consider(ai, sa);
        }

        if ("TowerDefense".equals(logic)) {
            // Dead-card batch 2, row 64: Tower Defense, +0/+5 and reach for our team. The stock
            // stack-empty path below runs ComputerUtilCard.shouldPumpCard per creature, which
            // draws MyRandom twice per creature on every priority, has no value floor and never
            // values reach. The card carried AI:RemoveDeck:All, so A never evaluated it and drew
            // nothing for it; the evaluator draws nothing either (its one residual, canRegenerate's
            // cost check inside the combat predictors, is named on the class). doTriggerNoCost
            // (thefts and free casts through Play effects) returns before this and is unchanged.
            return SpecialCardAi.TowerDefense.consider(ai, sa);
        }

        if (SpecialCardAi.ShieldsOfVelisVel.isOwnHandCast(ai, sa)) {
            // Dead-card batch 3, row 73: Shields of Velis Vel, +0/+1 and every creature type for
            // the targeted player's creatures. The targeting branch below targets us and answers
            // WillPlay for any board at any priority. The card keeps AI:RemoveDeck:All, and G3
            // readmits only its owner's own hand cast after blocks with a combatant of ours blocked
            // or blocking; that cast is judged by the evaluator instead, which draws nothing before
            // its one copy per dying combatant (residuals named on the class). A thief's cast, a
            // Play-effect cast (doTriggerNoCost included) and a copy fail the key and keep the
            // stock branch.
            return SpecialCardAi.ShieldsOfVelisVel.consider(ai, sa);
        }

        if (logic.equals("UntapCombatTrick")) {
            PhaseHandler ph = ai.getGame().getPhaseHandler();
            if (!(ph.is(PhaseType.COMBAT_DECLARE_BLOCKERS, ai)
                    || (!ph.isPlayerTurn(ai) && ph.is(PhaseType.COMBAT_DECLARE_ATTACKERS)))) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        }

        if (abCost != null && source.hasSVar("AIPreference")) {
            if (!ComputerUtilCost.checkSacrificeCost(ai, abCost, source, sa, true)) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        }
        
        if (SpecialCardAi.DauntlessEscort.NAME.equals(source.getName())
                && ComputerUtilCost.isSacrificeSelfCost(abCost)
                && !SpecialCardAi.DauntlessEscort.worthSacrificing(ai, sa)) {
            // Dead-card batch 2, row 30: the sacrifice and value floors run before the
            // shouldPumpCard loop below, which draws two random numbers per creature and
            // can simulate an attack per creature. Draws none itself.
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        final Player opp = ai.getStrongestOpponent();

        if (sa.usesTargeting()) {
            if (sa.canTarget(opp) && sa.isCurse()) {
                sa.resetTargets();
                sa.getTargets().add(opp);
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }

            if (sa.canTarget(ai) && !sa.isCurse()) {
                sa.resetTargets();
                sa.getTargets().add(ai);
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
        }

        final int power = AbilityUtils.calculateAmount(source, sa.getParam("NumAtt"), sa);
        final int defense = AbilityUtils.calculateAmount(source, sa.getParam("NumDef"), sa);
        final List<String> keywords = sa.hasParam("KW") ? Arrays.asList(sa.getParam("KW").split(" & ")) : new ArrayList<>();
        final PhaseType phase = game.getPhaseHandler().getPhase();

        final String valid = sa.getParamOrDefault("ValidCards", "");

        CardCollection comp = CardLists.getValidCards(ai.getCardsIn(ZoneType.Battlefield), valid, source.getController(), source, sa);
        CardCollection human = CardLists.getValidCards(opp.getCardsIn(ZoneType.Battlefield), valid, source.getController(), source, sa);

        if (sa.isCurse()) {
            if (defense < 0) { // try to destroy creatures
                comp = CardLists.filter(comp, c -> {
                    if (c.getNetToughness() <= -defense) {
                        return true; // can kill indestructible creatures
                    }
                    return ComputerUtilCombat.getDamageToKill(c, false) <= -defense && !c.hasKeyword(Keyword.INDESTRUCTIBLE);
                }); // leaves all creatures that will be destroyed
                human = CardLists.filter(human, c -> {
                    if (c.getNetToughness() <= -defense) {
                        return true; // can kill indestructible creatures
                    }
                    return ComputerUtilCombat.getDamageToKill(c, false) <= -defense && !c.hasKeyword(Keyword.INDESTRUCTIBLE);
                }); // leaves all creatures that will be destroyed
            } // -X/-X end
            else if (power < 0) { // -X/-0
                if (phase.isAfter(PhaseType.COMBAT_DECLARE_BLOCKERS)
                        || phase.isBefore(PhaseType.COMBAT_DECLARE_ATTACKERS)
                        || game.getPhaseHandler().isPlayerTurn(sa.getActivatingPlayer())
                        || game.getReplacementHandler().isPreventCombatDamageThisTurn()) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                int totalPower = 0;
                for (Card c : human) {
                    if (combat == null || !combat.isAttacking(c)) {
                        continue;
                    }
                    totalPower += Math.min(c.getNetPower(), power * -1);
                    if (phase == PhaseType.COMBAT_DECLARE_BLOCKERS && combat.isUnblocked(c)) {
                        if (ComputerUtilCombat.lifeInDanger(sa.getActivatingPlayer(), combat)) {
                            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                        }
                        totalPower += Math.min(c.getNetPower(), power * -1);
                    }
                    if (totalPower >= power * -2) {
                        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                    }
                }
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            } // -X/-0 end
            
            if (comp.isEmpty() && ComputerUtil.activateForCost(sa, ai)) {
            	return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }

            // evaluate both lists and pass only if human creatures are more valuable
            boolean result = (ComputerUtilCard.evaluateCreatureList(comp) + 200) < ComputerUtilCard.evaluateCreatureList(human);
            return result ? new AiAbilityDecision(100, AiPlayDecision.WillPlay) : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        } // end Curse

        if (!game.getStack().isEmpty()) {
            boolean result = pumpAgainstRemoval(ai, sa, comp);
            return result ? new AiAbilityDecision(100, AiPlayDecision.WillPlay) : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        boolean result = ai.getCreaturesInPlay().anyMatch(c -> c.isValid(valid, source.getController(), source, sa)
                && ComputerUtilCard.shouldPumpCard(ai, sa, c, defense, power, keywords));
        if (result && SpecialCardAi.HustleBustle.isOwnHandCast(ai, sa, ApiType.PumpAll)) {
            // Dead-card batch 3, row 98: Hustle // Bustle's Bustle half. SetStateAi.chkDrawback refused
            // every WillPlay here, because the face-up sub's host is the RightSplit copy canPlayAndPayFor
            // installed (isInAlternateState). The stock path above ran and drew exactly as before; the
            // floor reads only the predicted combat that path already built, so a decline draws nothing
            // more and answers what the sub's refusal answered, and an approval marks the sub for
            // SetStateAi. Direct canPlaySa callers (the hand card as host), thefts, copies and Play-effect
            // casts (doTriggerNoCost) fail the key and keep the stock answer.
            return SpecialCardAi.HustleBustle.considerBustle(ai, sa);
        }
        if (!result && sa.isSpell() && sa.getHostCard().hasKeyword(Keyword.CASCADE)
                && (!(ai.getController() instanceof PlayerControllerAi)
                || ((PlayerControllerAi) ai.getController()).getAi().deckPlan(ai).combos.mayCascadeForTheFreeSpell(ai))) {
            // the free spell from cascade is worth the mana even when nothing is there to pump (Violent Outburst, #4210),
            // unless the deck plan keeps its cascade spells for the right moment (Living End)
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        return result ? new AiAbilityDecision(100, AiPlayDecision.WillPlay) : new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
    }

    @Override
    public AiAbilityDecision chkDrawback(Player aiPlayer, SpellAbility sa) {
        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    @Override
    protected AiAbilityDecision doTriggerNoCost(Player ai, SpellAbility sa, boolean mandatory) {
        // it might help so take it
        if (!sa.usesTargeting() && !sa.isCurse() && sa.hasParam("ValidCards") && sa.getParam("ValidCards").contains("YouCtrl")) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }

        // important to call canPlay first so targets are added if needed
        AiAbilityDecision decision = canPlay(ai, sa);
        if (mandatory && !decision.decision().willingToPlay()) {
            return new AiAbilityDecision(50, AiPlayDecision.MandatoryPlay);
        }
        return decision;
    }

    boolean pumpAgainstRemoval(Player ai, SpellAbility sa, List<Card> comp) {
        final List<GameObject> objects = ComputerUtil.predictThreatenedObjects(sa.getActivatingPlayer(), sa, true);
        for (final Card c : comp) {
            if (objects.contains(c)) {
                return true;
            }
        }
        return false;
    }
}
