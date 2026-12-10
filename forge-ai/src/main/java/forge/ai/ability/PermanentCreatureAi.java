package forge.ai.ability;

import com.google.common.collect.Lists;
import forge.ai.*;
import forge.ai.combo.ComboHold;
import forge.game.Game;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCopyService;
import forge.game.card.CardLists;
import forge.game.combat.Combat;
import forge.game.keyword.Keyword;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.OptionalCost;
import forge.game.spellability.OptionalCostValue;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.staticability.StaticAbilityMode;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.apache.commons.lang3.StringUtils;

import java.util.List;

/**
 * AbilityFactory for Creature Spells.
 *
 */
public class PermanentCreatureAi extends PermanentAi {

    /**
     * Checks if the AI will play a SpellAbility based on its phase restrictions
     */
    @Override
    protected boolean checkPhaseRestrictions(final Player ai, final SpellAbility sa, final PhaseHandler ph) {
        final Card card = sa.getHostCard();
        final Game game = ai.getGame();

        if (sa.isDash()) {
            //only checks that the dashed creature will attack
            if (ph.isPlayerTurn(ai) && ph.getPhase().isBefore(PhaseType.COMBAT_DECLARE_ATTACKERS)) {
                if (game.getReplacementHandler().wouldPhaseBeSkipped(ai, PhaseType.COMBAT_BEGIN))
                    return false;
                if (ComputerUtilCost.canPayCost(sa.getHostCard().getSpellPermanent(), ai, false)) {
                    //do not dash if creature can be played normally
                    return false;
                }
                Card dashed = CardCopyService.getLKICopy(sa.getHostCard());
                dashed.setSickness(false);
                return ComputerUtilCard.doesSpecifiedCreatureAttackAI(ai, dashed);
            } else {
                return false;
            }
        }

        // Blitz Keyword: avoid casting in Main2
        if (sa.isBlitz() && ph.getPhase().isAfter(PhaseType.MAIN1)) {
            return false;
        }

        // Prevent the computer from summoning Ball Lightning type creatures
        // after attacking
        if (card.hasSVar("EndOfTurnLeavePlay")
                && (!ph.isPlayerTurn(ai) || ph.getPhase().isAfter(PhaseType.COMBAT_DECLARE_ATTACKERS)
                || game.getReplacementHandler().wouldPhaseBeSkipped(ai, PhaseType.COMBAT_BEGIN))) {
            // AiPlayDecision.AnotherTime
            return false;
        }
        // ... and not when its whole point, the one attack, would be prevented (protection from creatures/everything)
        if (card.hasSVar("EndOfTurnLeavePlay")) {
            for (final Player opp : ai.getOpponents()) {
                if (AiAttackController.isDamageProtected(opp, card)) {
                    return false;
                }
            }
        }

        if (SpecialCardAi.OverchargedAmalgam.NAME.equals(card.getName()) && !sa.isCastFromPlayEffect()) {
            // a counterspell on a body: a worthy counter window while we hold exploit fodder, else
            // an end-step flyer (doAdvancedFlashLogic's ETB branch cast it in our own main phase,
            // wasting the counter). Draws no random numbers.
            return SpecialCardAi.OverchargedAmalgam.considerCastTiming(ai, sa);
        }

        if (SpecialCardAi.DualcasterMage.NAME.equals(card.getName()) && !sa.isCastFromPlayEffect()) {
            // a spell copy on a flash body: cast only in response to an opponent's instant or
            // sorcery whose copy we would cast ourselves; never a vanilla 2/2 (doAdvancedFlashLogic's
            // ETB branch would cast it in our own main phase with nothing to copy, drawing RNG).
            // RNG-free until the copy judgment.
            return SpecialCardAi.DualcasterMage.considerCastTiming(ai, sa);
        }

        if (SpecialCardAi.GreenSlime.NAME.equals(card.getName()) && !sa.isCastFromPlayEffect()) {
            // a Disenchant and a counter on a body: cast only in response to an opposing artifact or
            // enchantment ability (doAdvancedFlashLogic's random ETB branch would cast it into an empty
            // stack, wasting the counter). Draws no random numbers.
            return SpecialCardAi.GreenSlime.considerCastTiming(ai, sa);
        }

        if (SpecialCardAi.NaruMeha.NAME.equals(card.getName()) && !sa.isCastFromPlayEffect()) {
            // a spell copy on a flash body: only with our own copy-worthy instant or sorcery on top (doAdvancedFlashLogic's
            // ETB branch would cast it with nothing to copy, drawing RNG). RNG-free until the copy judgment.
            return SpecialCardAi.NaruMeha.considerCastTiming(ai, sa);
        }

        // a flash creature that exiles creatures entering without being cast (Containment Priest) answers an effect that
        // puts a creature onto the battlefield, whatever the usual flash timing says
        final boolean answersEnteringCreature = "NonCastCreature".equals(card.getSVar("AIFlashResponse"))
                && EffectAi.opponentPutsCreatureOntoBattlefield(ai);

        // Flash logic
        boolean advancedFlash = AiProfileUtil.getBoolProperty(ai, AiProps.FLASH_ENABLE_ADVANCED_LOGIC);
        if (!answersEnteringCreature && (card.hasKeyword(Keyword.FLASH)
                || (!ai.canCastSorcery() && sa.canCastTiming(ai) && !sa.isCastFromPlayEffect()))) {
            if (advancedFlash) {
                // Dead-card batch 4, row 62: a Flash creature Neera, Wild Mage reveals is cast now or never (a
                // declined reveal goes to the bottom of the library), so the hold for an opponent's end step
                // below does not apply to it. The stock answer is asked first, with its draws; only its no is
                // overridden, by an RNG-free test, and the creature then meets the phase rule a non-Flash
                // reveal meets. See SpecialCardAi.NeeraWildMageReveal.
                return doAdvancedFlashLogic(card, ai, sa)
                        || (SpecialCardAi.NeeraWildMageReveal.castNow(ai, sa) && super.checkPhaseRestrictions(ai, sa, ph));
            }
            // save cards with flash for surprise blocking
            if ((ai.isUnlimitedHandSize() || ai.getCardsIn(ZoneType.Hand).size() <= ai.getMaxHandSize()
                    || ph.getPhase().isBefore(PhaseType.END_OF_TURN))
                    && ai.getManaPool().totalMana() <= 0
                    && (ph.isPlayerTurn(ai) || ph.getPhase().isBefore(PhaseType.COMBAT_DECLARE_ATTACKERS))
                    && !card.hasETBTrigger(true) && !card.hasSVar("AmbushAI")
                    && game.getStack().isEmpty()
                    && !ComputerUtil.castPermanentInMain1(ai, sa)) {
                // AiPlayDecision.AnotherTime;
                return false;
            }
        }

        // Dead-card batch 4, row 68, part 68C (Neera, Wild Mage): our own commander's cast from the command zone is not
        // held for Main 2 (PermanentAi's wait) in our Main 1 when real mana pays her taxed cost (G1); she then competes
        // by the stock cost sort only. A name compare first: inert for every other card. See SpecialCardAi.NeeraOwnTurn.
        if (SpecialCardAi.NeeraOwnTurn.commanderInMainOne(ai, sa)) {
            return true;
        }

        // Combo-aware AI (follow-up 2, G1; spec 2026-10-22-combo-aware-ai-core-design.md section 6.4): our own hand
        // cast of Thassa's Oracle is not held for Main 2 (PermanentAi's wait) in our Main 1 once its go-off is ready,
        // so the go-off sequencer (AiController.getSpellAbilityToPlay, ComboExecute.goOffFirst) casts it there, ahead
        // of a Main-1 play that would spend the go-off's mana (Rampant Growth, Carpet of Flowers). Piece 2 (spec
        // 2026-10-29-combo-aware-ai-loops-design.md section 6.7, amended 2026-11-04 (the commander cast in Main 1)):
        // nor is our own commander's cast, from the command zone or our hand, while it is a piece of a loop line the
        // deck holds and real mana pays it (G1), so Kinnan, Bonder Prodigy comes down on its first {G}{U} turn. One
        // call for both, a name or commander test first: inert for every other card, and for a deck holding neither
        // line. Draws nothing. See ComboHold.liftsMainTwoWait.
        if (ComboHold.liftsMainTwoWait(ai, sa)) {
            return true;
        }

        return super.checkPhaseRestrictions(ai, sa, ph);
    }

    private boolean doAdvancedFlashLogic(Card card, final Player ai, SpellAbility sa) {
        Game game = ai.getGame();
        PhaseHandler ph = game.getPhaseHandler();
        Combat combat = game.getCombat();

        boolean isOppTurn = ph.getPlayerTurn().isOpponentOf(ai);
        boolean isOwnEOT = ph.is(PhaseType.END_OF_TURN, ai);
        boolean isEOTBeforeMyTurn = ph.is(PhaseType.END_OF_TURN) && ph.isPlayerNextTurn(ai);
        boolean isMyDeclareBlockers = ph.is(PhaseType.COMBAT_DECLARE_BLOCKERS, ai) && ph.inCombat();
        boolean isOppDeclareAttackers = ph.is(PhaseType.COMBAT_DECLARE_ATTACKERS) && isOppTurn && ph.inCombat();
        boolean isMyMain1OrLater = ph.is(PhaseType.MAIN1, ai) || (ph.getPhase().isAfter(PhaseType.MAIN1) && ph.isPlayerTurn(ai));
        boolean canRespondToStack = false;
        if (!game.getStack().isEmpty()) {
            SpellAbility peekSa = game.getStack().peekAbility();
            Player activator = peekSa.getActivatingPlayer();
            if (activator != null && activator.isOpponentOf(ai) && peekSa.getApi() != ApiType.DestroyAll
                    && peekSa.getApi() != ApiType.DamageAll) {
                canRespondToStack = true;
            }
        }

        boolean hasETBTrigger = card.hasETBTrigger(true);
        boolean hasAmbushAI = card.hasSVar("AmbushAI");
        boolean defOnlyAmbushAI = hasAmbushAI && "BlockOnly".equals(card.getSVar("AmbushAI"));
        boolean loseFloatMana = ai.getManaPool().totalMana() > 0 && !ManaAi.canRampPool(ai, card);
        boolean willDiscardNow = isOwnEOT && !ai.isUnlimitedHandSize() && ai.getCardsIn(ZoneType.Hand).size() > ai.getMaxHandSize();
        boolean willDieNow = combat != null && ComputerUtilCombat.lifeInSeriousDanger(ai, combat);
        boolean wantToCastInMain1 = ph.is(PhaseType.MAIN1, ai) && ComputerUtil.castPermanentInMain1(ai, sa);
        boolean isCommander = card.isCommander();

        // figure out if the card might be a valuable blocker
        boolean valuableBlocker = false;
        if (combat != null && combat.getDefendingPlayers().contains(ai)) {
            // Currently we use a rather simplistic assumption that if we're behind on creature count on board,
            // a flashed in creature might prove to be good as an additional defender
            int numUntappedPotentialBlockers = CardLists.filter(ai.getCreaturesInPlay(),
                    card1 -> card1.isUntapped() && !ComputerUtilCard.isUselessCreature(ai, card1)
            ).size();

            if (combat.getAttackersOf(ai).size() > numUntappedPotentialBlockers) {
                valuableBlocker = true;
            }
        }

        int chanceToObeyAmbushAI = AiProfileUtil.getIntProperty(ai, AiProps.FLASH_CHANCE_TO_OBEY_AMBUSHAI);
        int chanceToAddBlocker = AiProfileUtil.getIntProperty(ai, AiProps.FLASH_CHANCE_TO_CAST_AS_VALUABLE_BLOCKER);
        int chanceToCastForETB = AiProfileUtil.getIntProperty(ai, AiProps.FLASH_CHANCE_TO_CAST_DUE_TO_ETB_EFFECTS);
        int chanceToRespondToStack = AiProfileUtil.getIntProperty(ai, AiProps.FLASH_CHANCE_TO_RESPOND_TO_STACK_WITH_ETB);
        int chanceToProcETBBeforeMain1 = AiProfileUtil.getIntProperty(ai, AiProps.FLASH_CHANCE_TO_CAST_FOR_ETB_BEFORE_MAIN1);
        boolean canCastAtOppTurn = true;
        for (Card c : ai.getGame().getCardsIn(ZoneType.Battlefield)) {
            for (StaticAbility s : c.getStaticAbilities()) {
                if (s.checkMode(StaticAbilityMode.CantBeCast) && StringUtils.contains(s.getParam("Activator"), "NonActive")
                        && (!s.getParam("Activator").startsWith("You") || c.getController().equals(ai))) {
                    canCastAtOppTurn = false;
                    break;
                }
            }
        }

        if (loseFloatMana || willDiscardNow || willDieNow) {
            // Will lose mana in pool or about to discard a card in cleanup or about to die in combat, so use this opportunity
            return true;
        } else if (isCommander && isMyMain1OrLater) {
            // Don't hold out specifically if this card is a commander, since otherwise it leads to stupid AI choices
            return true;
        } else if (wantToCastInMain1) {
            // Would rather cast it in Main 1 or as soon as possible anyway, so go for it
            return isMyMain1OrLater;
        } else if (hasAmbushAI && MyRandom.percentTrue(chanceToObeyAmbushAI)) {
            // Is an ambusher, so try to hold for declare blockers in combat where the AI defends, if possible
            return defOnlyAmbushAI && canCastAtOppTurn ? isOppDeclareAttackers : (isOppDeclareAttackers || isMyDeclareBlockers);
        } else if (valuableBlocker && isOppDeclareAttackers && MyRandom.percentTrue(chanceToAddBlocker)) {
            // Might serve as a valuable blocker in a combat where we are behind on untapped blockers
            return true;
        } else if (hasETBTrigger && MyRandom.percentTrue(chanceToCastForETB)) {
            // Instant speed is good when a card has an ETB trigger, but prolly don't cast in own turn before Main 1 not
            // to mana lock the AI or lose the chance to consider other options. Try to utilize it as a response to stack
            // if possible.
            return isMyMain1OrLater || isOppTurn || MyRandom.percentTrue(chanceToProcETBBeforeMain1);
        } else if (hasETBTrigger && canRespondToStack && MyRandom.percentTrue(chanceToRespondToStack)) {
            // Try to do something meaningful in response to an opposing effect on stack. Note that this is currently
            // too random to likely be meaningful, serious improvement might be needed.
            return canCastAtOppTurn || ph.isPlayerTurn(ai);
        } else {
            // Doesn't have a ETB trigger and doesn't seem to be good as an ambusher, try to surprise the opp before my turn
            // TODO: maybe implement a way to reserve mana for this
            return canCastAtOppTurn ? isEOTBeforeMyTurn : isOwnEOT;
        }
    }

    @Override
    protected AiAbilityDecision checkApiLogic(Player ai, SpellAbility sa) {
        if (SpecialCardAi.TaigamSidisisHand.NAME.equals(sa.getHostCard().getName()) && !sa.isCastFromPlayEffect()) {
            // Dead-card batch 2, row 26. Library floor for its three-cards-an-upkeep dig and the
            // RNG-free mana ceiling (G2), answered before super's upkeep-cost scan and before
            // canPlayAndPayForFace's canPayCost rolls ComputerUtilMana.isManaSourceReserved. It only
            // declines; a Play-effect cast (a thief) keeps the stock path. See the class comment.
            final AiAbilityDecision floor = SpecialCardAi.TaigamSidisisHand.considerCast(ai, sa);
            if (!floor.willingToPlay()) {
                return floor;
            }
        }
        if (SpecialCardAi.ArchonOfValorsReach.NAME.equals(sa.getHostCard().getName()) && !sa.isCastFromPlayEffect()) {
            // Dead-card batch 3, row 44. RNG-free cast floor (a lock type that strands nothing we can
            // cast; real mana, {G} and {W} on separate sources), answered before super and before
            // canPlayAndPayForFace's canPayCost rolls ComputerUtilMana.isManaSourceReserved. It only
            // declines. Every paid cast meets it, a MayPlay thief's too (judged for the thief's own
            // side); a Play-effect cast (Nathan Drake, Silent-Blade Oni) keeps the stock path. See the
            // class comment.
            final AiAbilityDecision floor = SpecialCardAi.ArchonOfValorsReach.considerCast(ai, sa);
            if (!floor.willingToPlay()) {
                return floor;
            }
        }
        AiAbilityDecision decision = super.checkApiLogic(ai, sa);
        if (!decision.willingToPlay()) {
            return decision;
        }

        final Card card = sa.getHostCard();
        if (SpecialCardAi.TheMimeoplasm.NAME.equals(card.getName())
                && !SpecialCardAi.TheMimeoplasm.worthCasting(ai)) {
            // Value floor for its graveyard copy plan (the ETB chain's own answers only
            // ask whether a surviving copy exists). Draws no random numbers.
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
        if (SpecialCardAi.MarathWillOfTheWild.NAME.equals(card.getName())) {
            // Cast floor and the RNG-free commander cast ceiling (G1), answered before
            // canPayCost's MyRandom probe; see the class comment.
            final AiAbilityDecision marath = SpecialCardAi.MarathWillOfTheWild.considerCast(ai, sa);
            if (!marath.willingToPlay()) {
                return marath;
            }
        }
        if (SpecialCardAi.AniktheaHandOfErebos.NAME.equals(card.getName())
                && !SpecialCardAi.AniktheaHandOfErebos.castAffordable(ai, sa)) {
            // RNG-free commander cast ceiling (G1): an unpayable window must not reach
            // canPayCost's MyRandom mana probe; see the class comment.
            return new AiAbilityDecision(0, AiPlayDecision.CantAfford);
        }
        if (SpecialCardAi.TalionTheKindlyLord.NAME.equals(card.getName())
                && !SpecialCardAi.TalionTheKindlyLord.castAffordable(ai, sa)) {
            // RNG-free commander cast ceiling (G1 + Anikthea's Hall check): an unpayable window must
            // not reach canPayCost's MyRandom mana probe; see the class comment.
            return new AiAbilityDecision(0, AiPlayDecision.CantAfford);
        }
        if (SpecialCardAi.FaramirPrinceOfIthilien.NAME.equals(card.getName())
                && !SpecialCardAi.FaramirPrinceOfIthilien.castAffordable(ai, sa)) {
            // Dead-card batch 3, row 85. RNG-free commander cast ceiling (G1 + Anikthea's Hall
            // check): an unpayable window must not reach canPayCost's MyRandom mana probe; see the
            // class comment.
            return new AiAbilityDecision(0, AiPlayDecision.CantAfford);
        }
        if (SpecialCardAi.GoblinArchaeologist.NAME.equals(card.getName()) && !sa.isCastFromPlayEffect()
                && !SpecialCardAi.GoblinArchaeologist.worthCasting(ai, card, sa)) {
            // Value floor: the body is a 1/2; its worth is the artifact-killing flip. Cast it only
            // while an opponent controls an artifact that flip would kill, and only when the spell is
            // affordable (canPayCost's test payment draws MyRandom). A Play-effect cast (a thief)
            // keeps the stock path it took before. No random draw; see the class comment.
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
        if (SpecialCardAi.BrassSquire.NAME.equals(card.getName()) && !sa.isCastFromPlayEffect()
                && SpecialCardAi.BrassSquire.isOwnSpell(ai, sa)
                && !SpecialCardAi.BrassSquire.worthCasting(ai, sa)) {
            // Dead-card batch 3, row 25. Value floor: the body is a 1/3 for {3}; its worth is the free
            // re-equip. Cast it only while we control an Equipment it could move, and only when real
            // mana (HonestMana, G2) covers the spell as the engine prices it (canPayCost's test payment
            // draws MyRandom). Keyed as the G3 readmit is (rule B3-2: the owner's own creature spell);
            // a Play-effect cast (Nathan Drake, Silent-Blade Oni) or a thief's keeps the stock path it
            // took before. No random draw; see the class comment.
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
        if (SpecialCardAi.PatronOfTheNezumi.NAME.equals(card.getName()) && !sa.isCastFromPlayEffect()
                && !SpecialCardAi.PatronOfTheNezumi.canPayNow(ai, sa)) {
            // RNG-free affordability floor: refuse before canPlayAndPayForFace's canPayCost rolls
            // ComputerUtilMana.isManaSourceReserved. A Play-effect cast (a thief) keeps the stock
            // path it took before. See the class comment.
            return new AiAbilityDecision(0, AiPlayDecision.CantAfford);
        }
        if (SpecialCardAi.NantukoCultivator.NAME.equals(card.getName()) && !sa.isCastFromPlayEffect()
                && !SpecialCardAi.NantukoCultivator.worthCasting(ai, sa)) {
            // Value floor: a cast paid from hand needs a spare land for its enters trigger, else it
            // is a 2/2 for four, and real mana with green (canPayCost's test payment draws MyRandom).
            // A Play-effect cast (a thief) keeps the stock path. No random draw; see the class comment.
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
        if (SpecialCardAi.DruidOfPurification.NAME.equals(card.getName()) && !sa.isCastFromPlayEffect()
                && !SpecialCardAi.DruidOfPurification.worthCasting(ai, card, sa)) {
            // Dead-card batch 3, row 51. Value floor: the body is a 2/3 for four; its worth is the
            // enters-trigger Disenchant. Cast it only while an opponent controls an artifact or
            // enchantment the trigger would destroy for good, and only when real mana with green pays
            // for it (canPayCost's test payment draws MyRandom). A Play-effect cast (a thief) keeps
            // the stock path. No random draw; see the class comment.
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }
        if (SpecialCardAi.VizierOfTumblingSands.NAME.equals(card.getName()) && !sa.isCastFromPlayEffect()
                && !SpecialCardAi.VizierOfTumblingSands.affordable(ai, sa)) {
            // Dead-card batch 3, row 42. RNG-free affordability (G2) before canPlayAndPayForFace's
            // canPayCost rolls ComputerUtilMana.isManaSourceReserved: an unpayable Main 2 draws
            // nothing. Everything else is the stock creature judgement above. A Play-effect cast
            // (Nathan Drake) keeps the stock path. See the class comment.
            return new AiAbilityDecision(0, AiPlayDecision.CantAfford);
        }
        if (SpecialCardAi.DanithaBenaliasHope.NAME.equals(card.getName()) && !sa.isCastFromPlayEffect()
                && !SpecialCardAi.CommanderCastCeiling.affordable(ai, sa)) {
            // Dead-card batch 3, row 87. RNG-free affordability (G1 on G2, under G4's widened
            // contract) before canPlayAndPayForFace's canPayCost rolls
            // ComputerUtilMana.isManaSourceReserved: with the enters-trigger probe approved
            // (AILogic$ Always), an unpayable Main 2 must draw nothing, as A's BadEtbEffects veto drew
            // nothing. Everything else is the stock creature judgement above. A Play-effect cast
            // (Clive's Hideaway) keeps the stock path. See the class comment.
            return new AiAbilityDecision(0, AiPlayDecision.CantAfford);
        }
        if (SpecialCardAi.NadaarSelflessPaladin.NAME.equals(card.getName()) && !sa.isCastFromPlayEffect()
                && !SpecialCardAi.NadaarSelflessPaladin.castAffordable(ai, sa)) {
            // Dead-card batch 3, row 103. RNG-free affordability (G1 under G4) before
            // canPlayAndPayForFace's canPayCost rolls ComputerUtilMana.isManaSourceReserved: the
            // script's AILogic$ Always lifted the checkETBEffects veto (BadEtbEffects) that answered
            // every Main 2 before canPayCost, so an unpayable Main 2 must still draw nothing.
            // Everything else is the stock creature judgement above. A Play-effect cast keeps the
            // stock path. See the class comment.
            return new AiAbilityDecision(0, AiPlayDecision.CantAfford);
        }
        if (SpecialCardAi.Palinchron.NAME.equals(card.getName()) && !sa.isCastFromPlayEffect()
                && !SpecialCardAi.Palinchron.castAffordable(ai, sa)) {
            // Dead-card batch 4, row 44. RNG-free affordability (G1 under G4) before
            // canPlayAndPayForFace's canPayCost rolls ComputerUtilMana.isManaSourceReserved: the
            // script's AILogic$ Always lifted the checkETBEffects veto (BadEtbEffects) that answered
            // every Main 2 before canPayCost, so an unpayable Main 2 must still draw nothing.
            // Everything else is the stock creature judgement above. A Play-effect cast keeps the
            // stock path. See the class comment.
            return new AiAbilityDecision(0, AiPlayDecision.CantAfford);
        }

        /*
         * Checks if the creature will have non-positive toughness after
         * applying static effects. Exceptions: 1. has "etbCounter" keyword (eg.
         * Endless One) 2. paid non-zero for X cost 3. has ETB trigger 4. has
         * ETB replacement 5. has NoZeroToughnessAI svar (eg. Veteran Warleader)
         * 
         * 1. and 2. should probably be merged and applied on the card after
         * checking for effects like Doubling Season for getNetToughness to see
         * the true value. 3. currently allows the AI to suicide creatures as
         * long as it has an ETB. Maybe it should check if said ETB is actually
         * worth it. Not sure what 4. is for. 5. needs to be updated to ensure
         * that the net toughness is still positive after static effects.
         */
        if (card.hasStartOfKeyword("etbCounter") || card.getManaCost().countX() != 0
                || card.hasETBTrigger(false) || card.hasETBReplacement() || card.hasSVar("NoZeroToughnessAI")) {
                return decision;
        }

        if (ComputerUtilCard.wouldDieToStaticPT(card)) {
            return new AiAbilityDecision(0, AiPlayDecision.WouldBecomeZeroToughnessCreature);
        }

        return decision;
    }

    @Override
    public List<OptionalCostValue> chooseOptionalCosts(Player payer, SpellAbility chosen, List<OptionalCostValue> optionalCostValues) {
        if (SpecialCardAi.PatronOfTheNezumi.isHost(chosen)) {
            // never sacrifice a Rat for a cost the AI pays in full anyway; dropping the Offering
            // before the stock canPayCost probe also draws nothing (see SpecialCardAi.PatronOfTheNezumi)
            final List<OptionalCostValue> rest = Lists.newArrayList(optionalCostValues);
            rest.removeIf(o -> o.getType() == OptionalCost.Offering);
            optionalCostValues = rest;
        }
        return super.chooseOptionalCosts(payer, chosen, optionalCostValues);
    }
}
