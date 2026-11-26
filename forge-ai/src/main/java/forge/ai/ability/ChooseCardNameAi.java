package forge.ai.ability;

import com.google.common.collect.Iterables;
import com.google.common.collect.Lists;
import forge.StaticData;
import forge.ai.*;
import forge.card.*;
import forge.game.card.*;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.TargetRestrictions;
import forge.game.zone.ZoneType;
import forge.item.PaperCard;
import forge.util.MyRandom;

import java.util.List;
import java.util.Map;

public class ChooseCardNameAi extends SpellAbilityAi {

    @Override
    protected AiAbilityDecision canPlay(Player ai, SpellAbility sa) {
        if (SpecialCardAi.GarthOneEye.isOwnTap(ai, sa)) {
            // Dead-card batch 5, row 56: Garth One-Eye's tap, only at the opponent's end step before our turn and only
            // when a copy is worth casting now; the no-AILogic tail below answered CantPlayAi to every ask
            return SpecialCardAi.GarthOneEye.consider(ai, sa);
        }
        if ("Demonic Consultation".equals(sa.getHostCard().getName())) {
            return SpecialCardAi.DemonicConsultation.consider(ai, sa);
        }
        // Before the AILogic branch: that branch plays any AILogic at once, with
        // no timing; Predict's AILogic only picks the name at resolution.
        if ("Predict".equals(sa.getHostCard().getName())) {
            return SpecialCardAi.Predict.consider(ai, sa);
        }
        if (sa.hasParam("AILogic")) {
            // Don't tap creatures that may be able to block
            if (ComputerUtil.waitForBlocking(sa)) {
                return new AiAbilityDecision(0, AiPlayDecision.WaitForCombat);
            }

            String logic = sa.getParam("AILogic");
            if (NamedDiscard.isNamingLogic(logic)) {
                return NamedDiscard.consider(ai, sa);
            }
            if (logic.equals("CursedScroll")) {
                if (SpecialCardAi.CursedScroll.consider(ai, sa)) {
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                }
                return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
            }

            final TargetRestrictions tgt = sa.getTargetRestrictions();
            if (tgt != null) {
                sa.resetTargets();
                if (tgt.canOnlyTgtOpponent()) {
                    sa.getTargets().add(AiAttackController.choosePreferredDefenderPlayer(ai));
                } else {
                    sa.getTargets().add(ai);
                }
            }
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
    }

    @Override
    protected AiAbilityDecision doTriggerNoCost(Player ai, SpellAbility sa, boolean mandatory) {
        if (!mandatory && sa.getHostCard() != null && "Day of the Moon".equals(sa.getHostCard().getName())) {
            // AiController.checkETBEffects' Saga branch asks chapter I here before the
            // cast; the fall-through below answered CantPlayAi and vetoed it with
            // BadEtbEffects. The real chapter triggers are mandatory and keep WillPlay.
            return SpecialCardAi.DayOfTheMoon.consider(ai, sa);
        }
        if (!mandatory && sa.getHostCard() != null
                && SpecialCardAi.DisruptorFlute.NAME.equals(sa.getHostCard().getName())) {
            // Disruptor Flute (dead-card batch 4, row 26) names a card as it enters, so
            // AiController.checkETBEffectsPreparedCard asks here whether a name is worth choosing.
            // The stock fall-through below answered CantPlayAi to every non-mandatory ask, and
            // canPlaySa vetoed the cast with BadEtbEffects at every priority. The answer is given at
            // A's own decline point, after A's whole evaluation (the replacement's exSA.copy
            // included), and draws nothing. Mandatory asks (the replacement itself) keep the stock
            // WillPlay below.
            return SpecialCardAi.DisruptorFlute.consider(ai, sa);
        }
        if (!mandatory && sa.getHostCard() != null
                && SpecialCardAi.KaiWinnFaithlessLeader.NAME.equals(sa.getHostCard().getName())) {
            // Dead-card batch 5, row 49: the dry run of its "as it enters" name (checkETBEffectsPreparedCard); the stock
            // tail below answered CantPlayAi to every non-mandatory ask. The replacement itself is mandatory and keeps
            // the stock WillPlay.
            return SpecialCardAi.KaiWinnFaithlessLeader.considerEtb(ai, sa);
        }
        String aiLogic = sa.getParamOrDefault("AILogic", "");
        if ("PhyrexianRevoker".equals(aiLogic) && !mandatory) {
            // Phyrexian Revoker names a card as it enters, so
            // AiController.checkETBEffects asks here whether that name is worth
            // choosing. The stock fall-through below answered CantPlayAi to every
            // non-mandatory ask and vetoed the cast with BadEtbEffects.
            return SpecialCardAi.PhyrexianRevoker.consider(ai, sa);
        }
        if ("PithingNeedle".equals(aiLogic)) {
            // Make sure there's something in play worth Needlings.
            // Planeswalker or equipment or something

            CardCollection oppPerms = CardLists.getValidCards(ai.getOpponents().getCardsIn(ZoneType.Battlefield), "Card.OppCtrl+hasNonManaActivatedAbility", ai, sa.getHostCard(), sa);
            if (oppPerms.isEmpty()) {
                return new AiAbilityDecision(0, AiPlayDecision.MissingNeededCards);
            }

            Card card = ComputerUtilCard.getBestPlaneswalkerAI(oppPerms);
            if (card != null) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }

            // 5 percent chance to cast per opposing card with a non mana ability
            if (MyRandom.getRandom().nextFloat() <= .05 * oppPerms.size()) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        // like canPlay, a naming AILogic means the AI knows what to name (e.g. as a permanent with a naming ETB replacement enters)
        if (mandatory || !aiLogic.isEmpty()) {
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
    }
    /* (non-Javadoc)
     * @see forge.card.ability.SpellAbilityAi#chooseSingleCard(forge.card.spellability.SpellAbility, java.util.List, boolean)
     */
    @Override
    public Card chooseSingleCard(final Player ai, SpellAbility sa, Iterable<Card> options, boolean isOptional, Player targetedPlayer, Map<String, Object> params) {
        return ComputerUtilCard.getBestAI(options);
    }

    @Override
    public String chooseCardName(Player ai, SpellAbility sa, List<ICardFace> faces) {
        if (SpecialCardAi.GarthOneEye.isOwnTap(ai, sa)) {
            // Dead-card batch 5, row 56: the name the tap was approved for, planned again at resolution; null = the
            // stock pick below
            final String name = SpecialCardAi.GarthOneEye.chooseName(ai, sa, faces);
            if (name != null) {
                return name;
            }
        }
        // this function is only for "Alhammarret, High Arbiter"

        if (faces.isEmpty()) {
            return "";
        } else if (faces.size() == 1) {
            return Iterables.getFirst(faces, null).getName();
        }

        List<Card> cards = Lists.newArrayList();
        final CardDb cardDb = StaticData.instance().getCommonCards();

        for (ICardFace face : faces) {
            final CardRules rules = cardDb.getRulesOrElseUnsupported(face.getName());
            boolean isOther = rules.getOtherPart() == face;
            final PaperCard paper = cardDb.getCard(rules.getName());
            final Card card = Card.fromPaperCard(paper, ai);

            if (rules.getSplitType() == CardSplitType.Split) {
                Card copy = CardCopyService.getLKICopy(card);
                // for calcing i need only one split side
                if (isOther) {
                    copy.getCurrentState().copyFrom(card.getState(CardStateName.RightSplit), true);
                } else {
                    copy.getCurrentState().copyFrom(card.getState(CardStateName.LeftSplit), true);
                }
                copy.updateStateForView();

                cards.add(copy);
            } else if (!isOther) {
                // other can't be cast that way, not need to prevent that
                CardUtil.turnToRightFace(face.getName(), card);
                cards.add(card);
            }
        }

        return ComputerUtilCard.getBestAI(cards).getName();
    }
}
