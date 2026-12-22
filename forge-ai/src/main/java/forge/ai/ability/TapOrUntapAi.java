package forge.ai.ability;

import forge.ai.AiAbilityDecision;
import forge.ai.AiPlayDecision;
import forge.ai.SpecialCardAi;
import forge.ai.simulation.FlickerLoopPlan;
import forge.game.ability.AbilityUtils;
import forge.game.card.Card;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;

public class TapOrUntapAi extends TapAiBase {

    /* (non-Javadoc)
     * @see forge.card.abilityfactory.SpellAiLogic#canPlayAI(forge.game.player.Player, java.util.Map, forge.card.spellability.SpellAbility)
     */
    @Override
    protected AiAbilityDecision checkApiLogic(Player ai, SpellAbility sa) {
        if (SpecialCardAi.HiddenStrings.isOwnHandCast(ai, sa)) {
            // Dead-card batch 6, row 7: Hidden Strings' own hand cast taps the one or two blockers between our attack and
            // a kill, or untaps our two best tapped mana sources when their mana buys two more activations of a card
            // sink (SpecialCardAi.HiddenStrings); the code below aims it at opponents only. Every other TapOrUntap
            // ability, and this card's copies and cipher casts, take the path below as before.
            return SpecialCardAi.HiddenStrings.consider(ai, sa);
        }
        final Card source = sa.getHostCard();

        if (!sa.usesTargeting()) {
            // assume we are looking to tap human's stuff
            // TODO - check for things with untap abilities, and don't tap those.

            boolean bFlag = false;
            for (final Card c : AbilityUtils.getDefinedCards(source, sa.getParam("Defined"), sa)) {
                bFlag |= c.isUntapped();
            }

            if (!bFlag) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        } else {
            sa.resetTargets();
            // Pestermite with Splinter Twin or Kiki-Jiki: untap the tapped engine, which copies the Pestermite again
            final Card engine = untapEngine(ai, sa);
            if (engine != null) {
                sa.getTargets().add(engine);
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            if (!tapPrefTargeting(ai, source, sa, false)) {
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        }

        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }


    /**
     * The trigger of a Pestermite or Deceiver Exarch that has just entered (a copy of Splinter Twin or Kiki-Jiki made it):
     * untap the engine so that it makes the next copy, which is the combo; the opponent's permanents are tapped only when
     * there is no engine to untap, and a permanent that is tapped already is no target for a tap.
     */
    @Override
    protected AiAbilityDecision doTriggerNoCost(final Player ai, final SpellAbility sa, final boolean mandatory) {
        if (sa.usesTargeting()) {
            sa.resetTargets();
            final Card engine = untapEngine(ai, sa);
            if (engine != null) {
                sa.getTargets().add(engine);
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
        }
        final AiAbilityDecision decision = super.doTriggerNoCost(ai, sa, mandatory);
        if (decision.willingToPlay() && !mandatory && sa.usesTargeting() && sa.getTargets() != null
                && !sa.getTargets().getTargetCards().isEmpty()) {
            boolean useful = false;
            for (final Card c : sa.getTargets().getTargetCards()) {
                useful |= c.getController().equals(ai) ? c.isTapped() : c.isUntapped();
            }
            if (!useful) {
                sa.resetTargets();
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }
        }
        return decision;
    }

    /** Dead-card batch 6, row 7: Hidden Strings' second target, chosen a moment ago in this canPlayWithSubs chain by
     *  SpecialCardAi.HiddenStrings.consider (an identity mark); TapAiBase.chkDrawback would reset it and pick an
     *  opponent's permanent. Every other sub finds no mark and takes the base path unchanged. */
    @Override
    public AiAbilityDecision chkDrawback(final Player ai, final SpellAbility sa) {
        if (SpecialCardAi.HiddenStrings.takeJudged(sa)) {
            return sa.isTargetNumberValid() ? new AiAbilityDecision(100, AiPlayDecision.WillPlay)
                    : new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
        }
        return super.chkDrawback(ai, sa);
    }

    /** A "{T}: create a hasty copy" ability: Splinter Twin on a creature (it grants one), Kiki-Jiki, Zealous Conscripts' like. */
    public static boolean isCopyEngine(final Card c) {
        return "True".equals(c.getSVar("UntapMe")) || FlickerLoopPlan.hastyCopier(c);
    }

    /**
     * The tapped permanent of the AI that the tap-or-untap effect should untap: the one that makes a hasty copy for a
     * tap. Each copy of a Pestermite or Deceiver Exarch then untaps it again, and that is the whole combo. Null when
     * there is none (the effect then taps what an opponent needs).
     */
    public static Card untapEngine(final Player ai, final SpellAbility sa) {
        final Card bigMana = FlickerLoopPlan.untapTarget(ai, sa);
        if (bigMana != null && sa.canTarget(bigMana)) {
            return bigMana; // the flicker loop: the Pestermite that came back untaps the big mana source
        }
        for (final Card c : ai.getCardsIn(ZoneType.Battlefield)) {
            if (c.isTapped() && isCopyEngine(c) && sa.canTarget(c)) {
                return c;
            }
        }
        return null;
    }
}
