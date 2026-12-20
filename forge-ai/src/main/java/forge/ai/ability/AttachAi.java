package forge.ai.ability;

import com.google.common.collect.Lists;
import com.google.common.collect.Sets;
import forge.ai.*;
import forge.game.Game;
import forge.game.GameObject;
import forge.game.ability.AbilityUtils;
import forge.game.ability.ApiType;
import forge.game.card.*;
import forge.game.combat.Combat;
import forge.game.combat.CombatUtil;
import forge.game.cost.Cost;
import forge.game.cost.CostPart;
import forge.game.cost.CostSacrifice;
import forge.game.keyword.Keyword;
import forge.game.keyword.KeywordInterface;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.PlayerActionConfirmMode;
import forge.game.replacement.ReplacementLayer;
import forge.game.replacement.ReplacementType;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.TargetRestrictions;
import forge.game.staticability.StaticAbility;
import forge.game.staticability.StaticAbilityCantAttackBlock;
import forge.game.staticability.StaticAbilityMode;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.ZoneType;
import forge.util.Aggregates;
import forge.util.MyRandom;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

public class AttachAi extends SpellAbilityAi {
    public static final String[] OPTIONAL_PARAMS = {
        "AITgts", "AITgtsStrict",
    };
    public static final String[] INTERNAL_PARAMS = {"AIValid"};

    /* (non-Javadoc)
     * @see forge.card.abilityfactory.SpellAiLogic#canPlayAI(forge.game.player.Player, java.util.Map, forge.card.spellability.SpellAbility)
     */
    @Override
    protected AiAbilityDecision checkApiLogic(Player ai, SpellAbility sa) {
        final Cost abCost = sa.getPayCosts();
        final Card source = sa.getHostCard();

        // TODO: improve this so that the AI can use a flash aura buff as a means of killing opposing creatures and gaining card advantage
        if (source.hasKeyword("MayFlashSac") && !ai.canCastSorcery()) {
            return new AiAbilityDecision(0, AiPlayDecision.TimingRestrictions);
        }

        if (source.isAura() && sa.isSpell() && !source.ignoreLegendRule() && ai.isCardInPlay(source.getName())) {
            // Don't play the second copy of a legendary enchantment already in play

            // TODO: Add some extra checks for where the AI may want to cast a replacement aura
            // on another creature and keep it when the original enchanted creature is useless
            return new AiAbilityDecision(0, AiPlayDecision.WouldDestroyLegend);
        }

        if (isAuraSpell(sa) && "Warbriar Blessing".equals(source.getName())) {
            // Cast it as removal or not at all: the stock pump preference would spend it as a
            // bare +0/+2 on the best unenchanted attacker (see SpecialCardAi.WarbriarBlessing).
            return SpecialCardAi.WarbriarBlessing.consider(ai, sa);
        }

        if (sa.isSpell() && "Infinite Reflection".equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Mass-copy aura, judged whole in SpecialCardAi.InfiniteReflection: the stock
            // HighestEvaluation logic enchants the opponent's best creature with no look at
            // our own board, and a legendary there would put every copy we make into the
            // legend rule. Every other Attach card takes exactly the path it took before.
            return SpecialCardAi.InfiniteReflection.consider(ai, sa);
        }

        if (isAuraSpell(sa) && SpecialCardAi.GiftOfDoom.NAME.equals(source.getName())
                && SpecialCardAi.GiftOfDoom.isOwnHandCast(ai, sa)) {
            // Judged whole in SpecialCardAi.GiftOfDoom: the stock Pump preference has no floor
            // (Indestructible is "useful" on a 1/1 token, isUsefulAttachKeyword) and writes
            // ATTACHED_THIS_TURN on a decline. Only the shape the G3 readmit lets through (our
            // hand, face up, not a Play effect or a copy) comes here; every other probe of the
            // card, Nathan Drake's theft through doTriggerNoCost included, is the stock path.
            return SpecialCardAi.GiftOfDoom.consider(ai, sa);
        }

        if (isAuraSpell(sa) && SpecialCardAi.ShieldedByFaith.NAME.equals(source.getName())) {
            // Judged whole in SpecialCardAi.ShieldedByFaith: the stock Pump preference has no
            // floor (Indestructible is "useful" on a 1/1 token, isUsefulAttachKeyword) and writes
            // ATTACHED_THIS_TURN on a decline. A Play-effect cast (a thief's DB$ Play) comes
            // through doTriggerNoCost, never here, and keeps the stock path.
            return SpecialCardAi.ShieldedByFaith.consider(ai, sa);
        }

        if (isAuraSpell(sa) && SpecialCardAi.TraceOfAbundance.NAME.equals(source.getName())) {
            // Ramp Aura judged whole in SpecialCardAi.TraceOfAbundance: the stock Pump preference
            // reads the granted Shroud as the card's whole value (isUsefulAttachKeyword) and
            // takes getBestLandAI's random nonbasic (Aggregates.random), which can be a land that
            // returns or sacrifices itself (Maze's End, The World Tree). This path draws no random
            // numbers. A Play-effect cast (a thief's DB$ Play) comes through doTriggerNoCost,
            // never here, and keeps the stock path.
            return SpecialCardAi.TraceOfAbundance.consider(ai, sa);
        }

        if (isAuraSpell(sa) && SpecialCardAi.CurseOfChaos.NAME.equals(source.getName())
                && SpecialCardAi.CurseOfChaos.isOwnHandCast(ai, sa)) {
            // Judged whole in SpecialCardAi.CurseOfChaos: the stock Curse preference
            // (attachToPlayerAIPreferences) takes the weakest opponent with no look at whether a
            // creature of ours can attack them or whether a rummage is live. Only the G3 readmit's
            // shape comes here (our hand, not a Play effect or a copy), and so does a direct
            // canPlaySa probe of that hand copy (hasReasonToPlayCardThisTurn); a Play-effect cast
            // or a thief's comes through doTriggerNoCost, never here, and keeps the stock path.
            return SpecialCardAi.CurseOfChaos.consider(ai, sa);
        }

        if (isAuraSpell(sa) && SpecialCardAi.DawnsReflection.NAME.equals(source.getName())) {
            // Ramp Aura judged whole in SpecialCardAi.DawnsReflection (Trace of Abundance's shape): the
            // stock Pump preference has no floor for an Aura that grants nothing (no static, so no keyword
            // filter) and takes getBestLandAI's random nonbasic (Aggregates.random), which can be a land
            // that stops being one (a slumbering Arixmethes) or sacrifices itself (Krosan Verge). This
            // path draws no random numbers. A Play-effect cast (a thief's DB$ Play) comes through
            // doTriggerNoCost, never here, and keeps the stock path.
            return SpecialCardAi.DawnsReflection.consider(ai, sa);
        }

        if (isAuraSpell(sa) && SpecialCardAi.Flickerform.NAME.equals(source.getName())
                && SpecialCardAi.Flickerform.isOwnHandCast(ai, sa)) {
            // Dead-card batch 3, row 23. Judged whole in SpecialCardAi.Flickerform: the Aura grants
            // nothing, so the stock Pump preference has no floor and enchants the best attacker (the
            // commander, whose flicker strands the Aura in exile) and writes ATTACHED_THIS_TURN on a
            // decline. Only the G3 readmit's shape comes here (our hand, not a Play effect or a copy),
            // and so does a direct canPlaySa probe of that hand copy (hasReasonToPlayCardThisTurn); a
            // Play-effect cast or a thief's comes through doTriggerNoCost, never here, and keeps the
            // stock path.
            return SpecialCardAi.Flickerform.consider(ai, sa);
        }

        if (isAuraSpell(sa) && SpecialCardAi.BreathOfFury.NAME.equals(source.getName())
                && SpecialCardAi.BreathOfFury.window(ai, sa)) {
            // Breath of Fury's chain, judged whole in SpecialCardAi.BreathOfFury: the stock Pump preference
            // (attachAIPumpPreference -> getBestAI :1425) enchants our BEST attacker, the commander included, and
            // the card's own trigger sacrifices it on its first hit. Only the readmit's own window (our hand cast in
            // our Main 1 with an empty stack, two creatures, the mana): every other probe of the card -- ManaAi's
            // ritual look-ahead, targetPlayableSpellCard's copies, TapAi's hasReasonToPlayCardThisTurn during a
            // resolution (stack not empty), a Play-effect cast through doTriggerNoCost -- keeps the stock path.
            // A decline writes no ATTACHED_THIS_TURN.
            return SpecialCardAi.BreathOfFury.consider(ai, sa);
        }

        if (isAuraSpell(sa) && SpecialCardAi.DogUmbra.NAME.equals(source.getName())
                && SpecialCardAi.DogUmbra.isOwnCast(ai, sa)) {
            // Dead-card batch 3, row 91. Judged whole in SpecialCardAi.DogUmbra: the script names no
            // AttachAILogic, so attachGeneralAI's no-logic fallthrough (chooseUnpreferred, not mandatory)
            // refused every consult, and a script logic would reach doAdvancedFlashAuraLogic (Flash), which
            // reads the Aura's own Umbra armor as a buff and draws MyRandom on every consult it reaches. Only
            // the owner's own cast (hand, or the top of the library under Errant and Giada) comes here; a
            // thief's cast, a Play-effect cast (doTriggerNoCost) and the indirect attach (chooseSingleCard)
            // keep the stock path. A decline writes no ATTACHED_THIS_TURN.
            return SpecialCardAi.DogUmbra.consider(ai, sa);
        }

        if (isAuraSpell(sa) && SpecialCardAi.FreedFromTheReal.isOwnHandCast(ai, sa)
                && SpecialCardAi.FreedFromTheReal.readmit(ai, sa)) {
            // Dead-card batch 4, row 53. Judged in SpecialCardAi.FreedFromTheReal: the Aura grants nothing, so the
            // stock Pump preference (attachAIPumpPreference -> getBestAI) enchants our best attacker, which need not
            // have a {T} ability at all; its value is untapping a creature whose {T} draws. Only the G3 readmit's own
            // window comes here (our hand cast in our Main 2, a holder, the mana): every other probe of the hand card
            // (a direct canPlaySa scan outside the window, a Play-effect or a thief's cast through doTriggerNoCost)
            // keeps the stock path and its answer. Draws nothing; a decline writes no ATTACHED_THIS_TURN.
            return SpecialCardAi.FreedFromTheReal.consider(ai, sa);
        }

        if (isAuraSpell(sa) && SpecialCardAi.StealEnchantment.NAME.equals(source.getName())
                && SpecialCardAi.StealEnchantment.handles(ai, sa)) {
            // Dead-card batch 4, wave 5, row 25. Judged whole in SpecialCardAi.StealEnchantment: the stock
            // GainControl preference steals the opponent's most expensive enchantment of any kind (an Aura on
            // their own creature, an O-Ring, a Saga) with no floor. Only the readmit's own key and window
            // come here (our hand, our Main 2, empty stack). A thief's or Play-effect cast and a copy keep
            // the stock path. Draws nothing; a decline writes no ATTACHED_THIS_TURN.
            return SpecialCardAi.StealEnchantment.consider(ai, sa);
        }

        if (opponentMayRedirect(ai, sa)) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        // Attach spells always have a target
        final TargetRestrictions tgt = sa.getTargetRestrictions();
        if (tgt != null) {
            sa.resetTargets();
            AiAbilityDecision attachDecision = attachPreference(sa, tgt, false);
            if (!attachDecision.willingToPlay()) {
                return attachDecision;
            }
            if (sa.isSpell() && "Redemption Arc".equals(source.getName())) {
                // Goad forces our own creature to attack every combat: never spend our
                // last needed blocker on it. Mirrors EffectAi's main-1 idiom (:331).
                final Card tgtCard = sa.getTargetCard();
                if (tgtCard != null && tgtCard.getController().equals(ai)
                        && !tgtCard.hasKeyword(Keyword.VIGILANCE)
                        && ComputerUtilCombat.canAttackNextTurn(tgtCard)
                        && CombatUtil.canBlock(tgtCard, true)
                        && ai.canLoseLife() && !ai.cantLoseForZeroOrLessLife()
                        && ComputerUtil.predictNextCombatsRemainingLife(ai, false, false, 0, new CardCollection(tgtCard)) == Integer.MIN_VALUE) {
                    sa.resetTargets();
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            }
        }

        boolean advancedFlash = AiProfileUtil.getBoolProperty(ai, AiProps.FLASH_ENABLE_ADVANCED_LOGIC);

        if ((source.hasKeyword(Keyword.FLASH) || (!ai.canCastSorcery() && sa.canCastTiming(ai)))
                && source.isAura() && advancedFlash && !doAdvancedFlashAuraLogic(ai, sa, sa.getTargetCard())) {
            return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
        }

        if (abCost.getTotalMana().countX() > 0 && sa.getSVar("X").equals("Count$xPaid")) {
            final int xPay = ComputerUtilCost.setMaxXValue(sa, ai, sa.isTrigger());
            if (xPay == 0) {
                return new AiAbilityDecision(0, AiPlayDecision.CantAffordX);
            }
        }

        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    private boolean doAdvancedFlashAuraLogic(Player ai, SpellAbility sa, Card attachTarget) {
        Card source = sa.getHostCard();
        Game game = ai.getGame();
        Combat combat = game.getCombat();

        if (!AiProfileUtil.getBoolProperty(ai, AiProps.FLASH_USE_BUFF_AURAS_AS_COMBAT_TRICKS)) {
            // Currently this only works with buff auras, so if the relevant toggle is disabled, just return true
            // for instant speed use. To be improved later.
            return true;
        }

        int power = 0, toughness = 0;
        List<String> keywords = Lists.newArrayList();
        for (StaticAbility stAb : source.getStaticAbilities()) {
            if (stAb.checkMode(StaticAbilityMode.Continuous)) {
                if (stAb.hasParam("AddPower")) {
                    power += AbilityUtils.calculateAmount(source, stAb.getParam("AddPower"), stAb);
                }
                if (stAb.hasParam("AddToughness")) {
                    toughness += AbilityUtils.calculateAmount(source, stAb.getParam("AddToughness"), stAb);
                }
                if (stAb.hasParam("AddKeyword")) {
                    keywords.addAll(Lists.newArrayList(stAb.getParam("AddKeyword").split(" & ")));
                }
            }
        }

        boolean isBuffAura = !sa.isCurse() && (power > 0 || toughness > 0 || !keywords.isEmpty());
        if (!isBuffAura) {
            // Currently only works with buff auras, otherwise returns true for instant speed use. To be improved later.
            return true;
        }

        boolean canRespondToStack = false;
        if (!game.getStack().isEmpty()) {
            SpellAbility peekSa = game.getStack().peekAbility();
            Player activator = peekSa.getActivatingPlayer();
            if (activator != null && activator.isOpponentOf(ai)
                    && (!peekSa.usesTargeting() || peekSa.getTargets().getTargetCards().contains(attachTarget))) {
                if (peekSa.getApi() == ApiType.DealDamage || peekSa.getApi() == ApiType.DamageAll) {
                    int dmg = AbilityUtils.calculateAmount(peekSa.getHostCard(), peekSa.getParam("NumDmg"), peekSa);
                    if (dmg < toughness + attachTarget.getNetToughness()) {
                        canRespondToStack = true;
                    }
                } else if (peekSa.getApi() == ApiType.Destroy || peekSa.getApi() == ApiType.DestroyAll) {
                    if (!attachTarget.hasKeyword(Keyword.INDESTRUCTIBLE) && !ComputerUtil.canRegenerate(ai, attachTarget)
                            && keywords.contains("Indestructible")) {
                        canRespondToStack = true;
                    }
                } else if (peekSa.getApi() == ApiType.Pump || peekSa.getApi() == ApiType.PumpAll) {
                    int p = AbilityUtils.calculateAmount(peekSa.getHostCard(), peekSa.getParam("NumAtt"), peekSa);
                    int t = AbilityUtils.calculateAmount(peekSa.getHostCard(), peekSa.getParam("NumDef"), peekSa);
                    if (t < 0 && toughness > 0 && attachTarget.getNetToughness() + t + toughness > 0) {
                        canRespondToStack = true;
                    } else if (p < 0 && power > 0 && attachTarget.getNetPower() + p + power > 0
                            && attachTarget.getNetToughness() + t + toughness > 0) {
                        // Yep, still need to ensure that the net toughness will be positive here even if buffing for power
                        canRespondToStack = true;
                    }
                }
            }
        }

        boolean canSurviveCombat = true;
        if (combat != null && combat.isBlocked(attachTarget)) {
            if (!attachTarget.hasKeyword(Keyword.INDESTRUCTIBLE) && !ComputerUtil.canRegenerate(ai, attachTarget)) {
                boolean dangerous = false;
                int totalAtkPower = 0;
                for (Card attacker : combat.getBlockers(attachTarget)) {
                    if (attacker.hasKeyword(Keyword.DEATHTOUCH) || attacker.isWitherDamage()) {
                        dangerous = true;
                    }
                    totalAtkPower += attacker.getNetPower();
                }
                if (totalAtkPower > attachTarget.getNetToughness() + toughness || dangerous) {
                    canSurviveCombat = false;
                }
            }
        }

        if (!canSurviveCombat || (attachTarget.isCreature() && ComputerUtilCard.isUselessCreature(ai, attachTarget))) {
            // don't buff anything that will die or get seriously crippled in combat, it's pointless anyway
            return false;
        }

        int chanceToCastAtEOT = AiProfileUtil.getIntProperty(ai, AiProps.FLASH_BUFF_AURA_CHANCE_CAST_AT_EOT);
        int chanceToCastEarly = AiProfileUtil.getIntProperty(ai, AiProps.FLASH_BUFF_AURA_CHANCE_TO_CAST_EARLY);
        int chanceToRespondToStack = AiProfileUtil.getIntProperty(ai, AiProps.FLASH_BUFF_AURA_CHANCE_TO_RESPOND_TO_STACK);

        boolean hasFloatMana = ai.getManaPool().totalMana() > 0;
        boolean willDiscardNow = game.getPhaseHandler().is(PhaseType.END_OF_TURN, ai)
                && !ai.isUnlimitedHandSize() && ai.getCardsIn(ZoneType.Hand).size() > ai.getMaxHandSize();
        boolean willDieNow = combat != null && ComputerUtilCombat.lifeInSeriousDanger(ai, combat);
        boolean willRespondToStack = canRespondToStack && MyRandom.percentTrue(chanceToRespondToStack);
        boolean willCastEarly = MyRandom.percentTrue(chanceToCastEarly);
        boolean willCastAtEOT = game.getPhaseHandler().is(PhaseType.END_OF_TURN)
                && game.getPhaseHandler().isPlayerNextTurn(ai) && MyRandom.percentTrue(chanceToCastAtEOT);

        boolean alternativeConsiderations = hasFloatMana || willDiscardNow || willDieNow || willRespondToStack || willCastAtEOT || willCastEarly;

        if (!alternativeConsiderations) {
            if (combat == null ||
                    game.getPhaseHandler().getPhase().isBefore(PhaseType.COMBAT_DECLARE_BLOCKERS)) {
                return false;
            }

            return combat.isAttacking(attachTarget) || combat.isBlocking(attachTarget);
        }

        return true;
    }

    /**
     * Acceptable choice.
     *
     * @param c
     *            the c
     * @param mandatory
     *            the mandatory
     * @return the card
     */
    private static Card acceptableChoice(final Card c, final boolean mandatory) {
        if (mandatory) {
            return c;
        }

        // TODO If Not Mandatory, make sure the card is "good enough"
        if (c.isCreature()) {
            final int eval = ComputerUtilCard.evaluateCreature(c);
            if (eval < 130) {
                return null;
            }
        }

        return c;
    }

    /**
     * Choose unpreferred.
     *
     * @param mandatory
     *            the mandatory
     * @param list
     *            the list
     * @return the card
     */
    private static Card chooseUnpreferred(final boolean mandatory, final List<Card> list) {
        if (!mandatory) {
            return null;
        }

        return ComputerUtilCard.getWorstPermanentAI(list, true, true, true, false);
    }

    /**
     * Choose less preferred.
     *
     * @param mandatory
     *            the mandatory
     * @param list
     *            the list
     * @return the card
     */
    private static Card chooseLessPreferred(final boolean mandatory, final List<Card> list) {
        if (!mandatory) {
            return null;
        }

        return ComputerUtilCard.getBestAI(list);
    }

    /**
     * Attach ai change type preference.
     *
     * @param sa
     *            the sa
     * @param list
     *            the list
     * @param mandatory
     *            the mandatory
     * @param attachSource
     *            the attach source
     * @return the card
     */
    private static Card attachAIChangeTypePreference(final SpellAbility sa, List<Card> list, final boolean mandatory,
            final Card attachSource) {
        // AI For Cards like Evil Presence or Spreading Seas

        String type = "";

        for (final StaticAbility stAb : attachSource.getStaticAbilities()) {
            if (stAb.checkMode(StaticAbilityMode.Continuous) && stAb.hasParam("AddType")) {
                type = stAb.getParam("AddType");
            }
        }

        if ("ChosenType".equals(type)) {
            // TODO ChosenTypeEffect should have exact same logic that's here
            // For now, Island is as good as any for a default value
            type = "Island";
        }

        list = CardLists.getNotType(list, type); // Filter out Basic Lands that have the same type as the changing type

        // Don't target fetchlands
        list = CardLists.filter(list, c -> {
            //Check for cards that can be sacrificed in response
            for (final SpellAbility ability : c.getAllSpellAbilities()) {
                if (ability.isActivatedAbility()) {
                    final Cost cost = ability.getPayCosts();
                    for (final CostPart part : cost.getCostParts()) {
                        if (!(part instanceof CostSacrifice)) {
                            continue;
                        }
                        CostSacrifice sacCost = (CostSacrifice) part;
                        if (sacCost.payCostFromSource() && ComputerUtilCost.canPayCost(ability, c.getController(), false)) {
                            return false;
                        }
                    }
                }
            }
            return true;
        });

        final Card c = ComputerUtilCard.getBestAI(list);

        // TODO Port over some of the existing code, but rewrite most of it.
        // Ultimately, these spells need to be used to reduce mana base of a
        // color. So it might be better to choose a Basic over a Nonbasic
        // Although a nonbasic card with a nasty ability, might be worth it to
        // cast on

        if (c == null) {
            return chooseLessPreferred(mandatory, list);
        }

        return acceptableChoice(c, mandatory);
    }

    /**
     * Attach ai keep tapped preference.
     *
     * @param sa
     *            the sa
     * @param list
     *            the list
     * @param mandatory
     *            the mandatory
     * @param attachSource
     *            the attach source
     * @return the card
     */
    private static Card attachAIKeepTappedPreference(final SpellAbility sa, final List<Card> list, final boolean mandatory, final Card attachSource) {
        // AI For Cards like Paralyzing Grasp and Glimmerdust Nap

        // check for ETB Trigger
        boolean tapETB = isAuraSpell(sa) && attachSource.getTriggers().anyMatch(t -> {
            if (t.getMode() != TriggerType.ChangesZone) {
                return false;
            }

            if (!ZoneType.Battlefield.toString().equals(t.getParam("Destination"))) {
                return false;
            }

            if (t.hasParam("ValidCard") && !t.getParam("ValidCard").contains("Self")) {
                return false;
            }

            SpellAbility tSa = t.ensureAbility();
            if (tSa == null) {
                return false;
            }

            if (!ApiType.Tap.equals(tSa.getApi())) {
                return false;
            }
            if (!"Enchanted".equals(tSa.getParam("Defined"))) {
                return false;
            }

            return true;
        });

        final List<Card> prefList = CardLists.filter(list, c -> {
            // Don't do Untapped Vigilance cards
            if (!tapETB && c.isCreature() && c.hasKeyword(Keyword.VIGILANCE) && c.isUntapped()) {
                return false;
            }

            if (!mandatory) {
                if (!c.isCreature() && !c.getType().hasSubtype("Vehicle") && !c.isTapped()) {
                    // try to identify if this thing can actually tap
                    for (SpellAbility ab : c.getAllSpellAbilities()) {
                        if (ab.getPayCosts().hasTapCost()) {
                            return true;
                        }
                    }
                    return false;
                }
            }
            // already affected
            if (!c.canUntap(c.getController(), true)) {
                return false;
            }

            return true;
        });

        final Card c = ComputerUtilCard.getBestAI(prefList);

        if (c == null) {
            return chooseLessPreferred(mandatory, list);
        }

        return acceptableChoice(c, mandatory);
    }

    /**
     * Attach to player ai preferences.
     * @param sa
     *            the sa
     * @param mandatory
     *            the mandatory
     * @param newParam TODO
     *
     * @return the player
     */
    public static Player attachToPlayerAIPreferences(final Player aiPlayer, final SpellAbility sa, final boolean mandatory, List<Player> targetable) {
        if ("Curse".equals(sa.getParam("AILogic"))) {
            if (!mandatory) {
                targetable.removeAll(aiPlayer.getAllies());
                targetable.remove(aiPlayer);
            }
            if (!targetable.isEmpty()) {
                // first try get weakest opponent to reduce opponents faster
                if (targetable.contains(aiPlayer.getWeakestOpponent())) {
                    return aiPlayer.getWeakestOpponent();
                } else {
                    // then try any other opponent
                    for (final Player curseChoice : targetable) {
                        if (curseChoice.isOpponentOf(aiPlayer)) {
                            return curseChoice;
                        }
                    }
                    // only reaches here if no preferred targets are targetable and sa is mandatory
                    return targetable.get(0);
                }
            }
        } else {
            if (!mandatory) {
                targetable.removeAll(aiPlayer.getOpponents());
            }
            if (!targetable.isEmpty()) {
                // first try self
                if (targetable.contains(aiPlayer)) {
                    return aiPlayer;
                } else {
                    // then try allies
                    for (final Player boonChoice : targetable) {
                        if (!boonChoice.isOpponentOf(aiPlayer)) {
                            return boonChoice;
                        }
                    }
                    // only reaches here if no preferred choices are targetable and sa is mandatory
                    return targetable.get(0);
                }
            }
        }

        return null;
    }

    /**
     * Attach ai control preference.
     *
     * @param sa
     *            the sa
     * @param list
     *            the list
     * @param mandatory
     *            the mandatory
     * @param attachSource
     *            the attach source
     * @return the card
     */
    private static Card attachAIAnimatePreference(final SpellAbility sa, final List<Card> list, final boolean mandatory,
            final Card attachSource) {
        if (list.isEmpty()) {
            return null;
        }
        Card card = null;
        // AI For choosing a Card to Animate.
        List<Card> betterList = CardLists.getNotType(list, "Creature");
        if (ComputerUtilAbility.getAbilitySourceName(sa).equals("Animate Artifact")) {
            betterList = CardLists.filter(betterList, c -> c.getCMC() > 0);
            card = ComputerUtilCard.getMostExpensivePermanentAI(betterList);
        } else {
            List<Card> evenBetterList = CardLists.filter(betterList, c -> c.hasKeyword(Keyword.INDESTRUCTIBLE) || c.hasKeyword(Keyword.HEXPROOF));
            if (!evenBetterList.isEmpty()) {
                betterList = evenBetterList;
            }
            evenBetterList = CardLists.filter(betterList, CardPredicates.UNTAPPED);
            if (!evenBetterList.isEmpty()) {
                betterList = evenBetterList;
            }
            evenBetterList = CardLists.filter(betterList, c -> c.getTurnInZone() != c.getGame().getPhaseHandler().getTurn());
            if (!evenBetterList.isEmpty()) {
                betterList = evenBetterList;
            }
            evenBetterList = CardLists.filter(betterList, c -> {
                for (final SpellAbility sa1 : c.getSpellAbilities()) {
                    if (sa1.isAbility() && sa1.getPayCosts().hasTapCost()) {
                        return false;
                    }
                }
                return true;
            });
            if (!evenBetterList.isEmpty()) {
                betterList = evenBetterList;
            }
            card = ComputerUtilCard.getWorstAI(betterList);
        }


        // If Mandatory (brought directly into play without casting) gotta
        // choose something
        if (card == null && mandatory) {
            return chooseLessPreferred(mandatory, list);
        }

        return card;
    }

    /**
     * Attach ai reanimate preference.
     *
     * @param sa
     *            the sa
     * @param list
     *            the list
     * @param mandatory
     *            the mandatory
     * @param attachSource
     *            the attach source
     * @return the card
     */
    private static Card attachAIReanimatePreference(final SpellAbility sa, final List<Card> list, final boolean mandatory,
            final Card attachSource) {
        // AI For choosing a Card to Animate.
        final Player ai = sa.getActivatingPlayer();
        Card attachSourceLki = null;
        for (Trigger t : attachSource.getTriggers()) {
            if (!t.getMode().equals(TriggerType.ChangesZone)) {
                continue;
            }
            if (!"Battlefield".equals(t.getParam("Destination"))) {
                continue;
            }
            if (!"Card.Self".equals(t.getParam("ValidCard"))) {
                continue;
            }
            SpellAbility trigSa = t.ensureAbility();
            SpellAbility animateSa = trigSa.findSubAbilityByType(ApiType.Animate);
            if (animateSa == null) {
                continue;
            }
            animateSa.setActivatingPlayer(sa.getActivatingPlayer());
            attachSourceLki = AnimateAi.becomeAnimated(attachSource, animateSa);
        }
        if (attachSourceLki == null) {
            return null;
        }
        attachSourceLki.setLastKnownZone(ai.getZone(ZoneType.Battlefield));
        final Card finalAttachSourceLki = attachSourceLki;

        List<Card> betterList = CardLists.filter(list, c -> {
            final Card lki = CardCopyService.getLKICopy(c);
            // need to fake it as if lki would be on the battlefield
            lki.setLastKnownZone(ai.getZone(ZoneType.Battlefield));

            // Reanimate Auras use "Enchant creature put onto the battlefield with CARDNAME" with Remembered
            finalAttachSourceLki.clearRemembered();
            finalAttachSourceLki.addRemembered(lki);

            // need to check what the cards would be on the battlefield
            // do not attach yet, that would cause Events
            CardCollection preList = new CardCollection(lki);
            preList.add(finalAttachSourceLki);
            c.getGame().getAction().checkStaticAbilities(false, Sets.newHashSet(preList), preList);
            boolean result = lki.canBeAttached(finalAttachSourceLki, null);

            //reset static abilities
            c.getGame().getAction().checkStaticAbilities(false);

            return result;
        });

        final Card c = ComputerUtilCard.getBestCreatureAI(betterList);

        // If Mandatory (brought directly into play without casting) gotta
        // choose something
        if (c == null && mandatory) {
            return chooseLessPreferred(mandatory, list);
        }

        return c;
    }

    // Cards that trigger on dealing damage
    private static Card attachAICuriosityPreference(final SpellAbility sa, final List<Card> list, final boolean mandatory, final Card attachSource) {
        Card chosen = null;
        int priority = 0;
        for (Card card : list) {
            int cardPriority = 0;
            // Prefer Evasion
            if (card.hasKeyword(Keyword.TRAMPLE)) {
                cardPriority += 10;
            }
            if (card.hasKeyword(Keyword.MENACE)) {
                cardPriority += 10;
            }
            // Avoid this for Sleepers Robe?
            if (card.hasKeyword(Keyword.FEAR)) {
                cardPriority += 15;
            }
            if (card.hasKeyword(Keyword.FLYING)) {
                cardPriority += 20;
            }
            if (card.hasKeyword(Keyword.SHADOW)) {
                cardPriority += 30;
            }
            if (card.hasKeyword(Keyword.HORSEMANSHIP)) {
                cardPriority += 40;
            }
            //check if card is generally unblockable
            if (StaticAbilityCantAttackBlock.cantBlockBy(card, null)) {
                cardPriority += 50;
            }
            // Prefer "tap to deal damage"
            // TODO : Skip this one if triggers on combat damage only?
            for (SpellAbility sa2 : card.getSpellAbilities()) {
                if (ApiType.DealDamage.equals(sa2.getApi()) && sa2.usesTargeting() && sa2.getTargetRestrictions().canTgtPlayer()) {
                    cardPriority += 300;
                }
            }
            // Prefer stronger creatures, avoid if can't attack
            cardPriority += card.getCurrentToughness() * 2;
            cardPriority += card.getCurrentPower();
            if (card.getCurrentPower() <= 0) {
                cardPriority = -100;
            }
            if (card.hasKeyword(Keyword.DEFENDER)) {
                cardPriority = -100;
            }
            if (card.hasKeyword(Keyword.INDESTRUCTIBLE)) {
                cardPriority += 15;
            }
            if (cardPriority > priority) {
                priority = cardPriority;
                chosen = card;
            }
        }

        return chosen;
    }
    /**
     * Attach ai specific card preference.
     *
     * @param sa
     *            the sa
     * @param list
     *            the list
     * @param mandatory
     *            the mandatory
     * @param attachSource
     *            the attach source
     * @return the card
     */
    private static Card attachAISpecificCardPreference(final SpellAbility sa, final List<Card> list, final boolean mandatory,
            final Card attachSource) {
        final Player ai = sa.getActivatingPlayer();
        final String sourceName = ComputerUtilAbility.getAbilitySourceName(sa);
        Card chosen = null;

        if ("Guilty Conscience".equals(sourceName)) {
            chosen = SpecialCardAi.GuiltyConscience.getBestAttachTarget(ai, sa, list);
        } else if (sa.hasParam("AIValid")) {
            // TODO: Make the AI recognize which cards to pump based on the card's abilities alone
            chosen = doPumpOrCurseAILogic(ai, sa, list, sa.getParam("AIValid"));
        }

        // If Mandatory (brought directly into play without casting) gotta
        // choose something
        if (chosen == null && mandatory) {
            return chooseLessPreferred(mandatory, list);
        }

        return chosen;
    }

    private static Card attachAIInstantReequipPreference(final SpellAbility sa, final Card attachSource) {
        // e.g. Cranial Plating
        PhaseHandler ph = attachSource.getGame().getPhaseHandler();
        Combat combat = attachSource.getGame().getCombat();
        Card equipped = sa.getHostCard().getEquipping();
        if (equipped == null) {
            return null;
        }

        int powerBuff = 0;
        for (StaticAbility stAb : sa.getHostCard().getStaticAbilities()) {
            if ("Equipped".equals(stAb.getParam("AffectedDefined")) && !stAb.hasParam("Affected") && stAb.hasParam("AddPower")) {
                powerBuff = AbilityUtils.calculateAmount(sa.getHostCard(), stAb.getParam("AddPower"), stAb);
            }
        }
        if (combat != null && combat.isAttacking(equipped) && ph.is(PhaseType.COMBAT_DECLARE_BLOCKERS, sa.getActivatingPlayer())) {
            int damage = 0;
            for (Card c : combat.getUnblockedAttackers()) {
                damage += ComputerUtilCombat.predictDamageTo(combat.getDefenderPlayerByAttacker(equipped), c.getNetCombatDamage(), c, true);
            }
            if (combat.isBlocked(equipped)) {
                for (Card atk : combat.getAttackers()) {
                    if (!combat.isBlocked(atk) && !ComputerUtil.predictThreatenedObjects(sa.getActivatingPlayer(), null).contains(atk)) {
                        if (ComputerUtilCombat.predictDamageTo(combat.getDefenderPlayerByAttacker(atk),
                                atk.getNetCombatDamage(), atk, true) > 0) {
                            if (damage + powerBuff >= combat.getDefenderPlayerByAttacker(atk).getLife()) {
                                sa.resetTargets(); // this is needed to avoid bugs with adding two targets to a single SA
                                return atk; // lethal damage, we can win right now, so why not?
                            }
                        }
                    }
                }
            }
        }

        return null;
    }

    // Should generalize this code a bit since they all have similar structures
    /**
     * Attach ai control preference.
     *
     * @param sa
     *            the sa
     * @param list
     *            the list
     * @param mandatory
     *            the mandatory
     * @param attachSource
     *            the attach source
     * @return the card
     */
    private static Card attachAIControlPreference(final SpellAbility sa, final List<Card> list, final boolean mandatory,
            final Card attachSource) {
        // AI For choosing a Card to Gain Control of.

        if (sa.getTargetRestrictions().canTgtPermanent()) {
            // If can target all Permanents, and Life isn't in eminent danger,
            // grab Planeswalker first, then Creature
            // if Life < 5 grab Creature first, then Planeswalker. Lands,
            // Enchantments and Artifacts are probably "not good enough"
        }

        // a permanent that names one of the AI's own cards (Pithing Needle) would turn against the AI once it controls it (#4300)
        final Player controller = sa.getActivatingPlayer();
        final List<Card> usable = new ArrayList<>(list);
        if (controller != null) {
            usable.removeIf(k -> namesOneOfCardsOf(k, controller));
        }
        final Card c = ComputerUtilCard.getBestAI(usable);

        // If Mandatory (brought directly into play without casting) gotta
        // choose something
        if (c == null) {
            return chooseLessPreferred(mandatory, usable);
        }

        return acceptableChoice(c, mandatory);
    }

    private static boolean namesOneOfCardsOf(final Card namer, final Player p) {
        if (namer.getNamedCards().isEmpty()) {
            return false;
        }
        for (final ZoneType z : new ZoneType[] { ZoneType.Battlefield, ZoneType.Hand }) {
            for (final Card k : p.getCardsIn(z)) {
                if (namer.getNamedCards().contains(k.getName())) {
                    return true;
                }
            }
        }
        return false;
    }

    /** An opposing Spellskite-like permanent answers the aura with a new target: the buff would end up on it (#12766). */
    private static boolean opponentMayRedirect(final Player ai, final SpellAbility sa) {
        final String logic = sa.getHostCard().getSVar("AttachAILogic");
        if (!isAuraSpell(sa) || "Curse".equals(logic) || "GainControl".equals(logic)) {
            return false;
        }
        for (final Card c : ai.getOpponents().getCardsIn(ZoneType.Battlefield)) {
            for (final SpellAbility ab : c.getSpellAbilities()) {
                if (ab.getApi() == ApiType.ChangeTargets && ab.isActivatedAbility() && sa.canTarget(c)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The player whose permanents an attachment with this AI logic goes on: the AI itself for a buff (Pump, Animate,
     * Curiosity, Move*) and the preferred opponent for everything else (Curse, GainControl, ...). Null when the logic
     * has no preference (Reanimate, SpecificCard). {@link #attachGeneralAI} filters its candidates with it, and what
     * the AI plans around an Aura (TapAi, LandPlanner) asks it too, so they cannot disagree with the real choice.
     *
     * @param logic the AttachAILogic of the card, which is the AILogic of its Aura spell
     */
    public static Player preferredAttachController(final Player ai, final String logic) {
        if ("Reanimate".equals(logic) || "SpecificCard".equals(logic)) {
            return null;
        }
        if ("Pump".equals(logic) || "Animate".equals(logic) || "Curiosity".equals(logic) || "MoveTgtAura".equals(logic)
                || "MoveAllAuras".equals(logic)) {
            return ai;
        }
        return AiAttackController.choosePreferredDefenderPlayer(ai);
    }

    /**
     * Whether the Aura spell has a permanent that it may legally target and enchant <em>and</em> that the AI would
     * enchant. The candidates are filtered the way {@link #attachToCardAIPreferences} filters them before it chooses:
     * {@link CardUtil#getValidCardsToTarget} (ValidTgts plus {@link SpellAbility#canTarget}, so hexproof, shroud and
     * protection count), {@link CardPredicates#canBeAttached} (enchant restrictions, "can't be enchanted") and
     * {@link ComputerUtil#filterAITgts} (AITgts, strict), and then by the player {@link #preferredAttachController}
     * names. Rancor can enchant any creature, but the AI puts it only on its own; Pacifism only on an opponent's, and
     * not on one with hexproof.
     */
    public static boolean hasPreferredTarget(final Player ai, final SpellAbility auraSpell) {
        if (!auraSpell.usesTargeting()) {
            return true; // nothing to choose: the spell's script names what it attaches to
        }
        final Card attachSource = auraSpell.getHostCard();
        // the spell in hand may not have been activated yet, and canTarget (hexproof...) asks who is casting it
        final Player oldActivator = auraSpell.getActivatingPlayer();
        auraSpell.setActivatingPlayer(ai);
        try {
            CardCollection candidates = CardLists.filter(CardUtil.getValidCardsToTarget(auraSpell),
                    CardPredicates.canBeAttached(attachSource, auraSpell));
            candidates = ComputerUtil.filterAITgts(auraSpell, ai, candidates, true);
            final Player preferred = preferredAttachController(ai, auraSpell.getParam("AILogic"));
            return preferred == null ? !candidates.isEmpty()
                    : candidates.anyMatch(CardPredicates.isController(preferred));
        } finally {
            auraSpell.setActivatingPlayer(oldActivator);
        }
    }

    /**
     * Attach ai highest evaluated preference.
     *
     * @param list          the initial valid list
     * @return the card
     */
    private static Card attachAIHighestEvaluationPreference(final List<Card> list) {
        return ComputerUtilCard.getBestAI(list);
    }

    /**
     * Attach ai curse preference.
     *
     * @param sa
     *            the sa
     * @param list
     *            the list
     * @param mandatory
     *            the mandatory
     * @param attachSource
     *            the attach source
     * @return the card
     */
    private static Card attachAICursePreference(final SpellAbility sa, final List<Card> list, final boolean mandatory,
            final Card attachSource, final Player ai) {
        // AI For choosing a Card to Curse of.

        // TODO Figure out some way to combine The "gathering of data" from
        // statics used in both Pump and Curse
        String stCheck = null;
        if (attachSource.isAura()) {
            stCheck = "EnchantedBy";
        } else if (attachSource.isEquipment()) {
            stCheck = "EquippedBy";
        }

        int totToughness = 0;
        int totPower = 0;
        final List<String> keywords = new ArrayList<>();

        boolean cantAttack = false;
        boolean cantBlock = false;

        for (final StaticAbility stAbility : attachSource.getStaticAbilities()) {
            if (stAbility.checkMode(StaticAbilityMode.CantAttack)) {
                String valid = stAbility.getParam("ValidCard");
                if (valid.contains(stCheck) || valid.contains("AttachedBy")) {
                    cantAttack = true;
                }
            } else if (stAbility.checkMode(StaticAbilityMode.CantBlock)) {
                String valid = stAbility.getParam("ValidCard");
                if (valid.contains(stCheck) || valid.contains("AttachedBy")) {
                    cantBlock = true;
                }
            } else if (stAbility.checkMode(StaticAbilityMode.CantBlockBy)) {
                String valid = stAbility.getParam("ValidBlocker");
                if (valid.contains(stCheck) || valid.contains("AttachedBy")) {
                    cantBlock = true;
                }
            }

            if (!stAbility.checkMode(StaticAbilityMode.Continuous)) {
                continue;
            }

            if (affectsAttached(stAbility, stCheck)) {
                totToughness += AbilityUtils.calculateAmount(attachSource, stAbility.getParam("AddToughness"), sa);
                totPower += AbilityUtils.calculateAmount(attachSource, stAbility.getParam("AddPower"), sa);

                String kws = stAbility.getParam("AddKeyword");
                if (kws != null) {
                    keywords.addAll(Arrays.asList(kws.split(" & ")));
                }
                kws = stAbility.getParam("AddHiddenKeyword");
                if (kws != null) {
                    keywords.addAll(Arrays.asList(kws.split(" & ")));
                }
            }
        }

        List<Card> prefList = null;
        if (totToughness < 0) {
            // Kill a creature if we can
            final int tgh = totToughness;
            prefList = CardLists.filter(list, c -> {
                if (!c.hasKeyword(Keyword.INDESTRUCTIBLE) && (c.getLethalDamage() <= Math.abs(tgh))) {
                    return true;
                }

                return c.getNetToughness() <= Math.abs(tgh);
            });
        }

        Card card = null;
        if (prefList == null || prefList.isEmpty()) {
            prefList = new ArrayList<>(list);
        } else {
            card = ComputerUtilCard.getBestAI(prefList);
            if (card != null) {
                return card;
            }
        }

        if (!keywords.isEmpty()) {
            prefList = CardLists.filter(prefList, c -> containsUsefulCurseKeyword(keywords, c, sa));
        } else if (totPower < 0) {
            prefList = CardLists.filter(prefList, c -> c.getNetPower() > 0 && ComputerUtilCombat.canAttackNextTurn(c));
        }

        if (cantAttack) {
            prefList = CardLists.filter(prefList, c -> c.isCreature() && ComputerUtilCombat.canAttackNextTurn(c));
        } else if (cantBlock) { // TODO better can block filter?
            prefList = CardLists.filter(prefList, c -> c.isCreature() && !ComputerUtilCard.isUselessCreature(ai, c));
        }

        //some auras aren't useful in multiples
        if (attachSource.hasSVar("NonStackingAttachEffect")) {
            prefList = CardLists.filter(prefList,
                CardPredicates.isEnchantedBy(attachSource.getName()).negate()
            );
        }

        // If this is already attached and there's a sac cost, make sure we attach to something that's
        // seriously better than whatever the attachment is currently attached to (e.g. Bound by Moonsilver)
        if (sa.getHostCard().getAttachedTo() != null && sa.getHostCard().getAttachedTo().isCreature()
                && sa.getPayCosts() != null && sa.getPayCosts().hasSpecificCostType(CostSacrifice.class)) {
            final int oldEvalRating = ComputerUtilCard.evaluateCreature(sa.getHostCard().getAttachedTo());
            final int threshold = AiProfileUtil.getIntProperty(ai, AiProps.SAC_TO_REATTACH_TARGET_EVAL_THRESHOLD);
            prefList = CardLists.filter(prefList, c -> {
                if (!c.isCreature()) {
                    return false;
                }

                return ComputerUtilCard.evaluateCreature(c) >= oldEvalRating + threshold;
            });
        }

        card = ComputerUtilCard.getBestAI(prefList);

        if (card == null) {
            return chooseLessPreferred(mandatory, list);
        }

        return acceptableChoice(card, mandatory);
    }

    /**
     * Attach do trigger ai.
     * @param sa
     *            the sa
     * @param mandatory
     *            the mandatory
     *
     * @return true, if successful
     */
    @Override
    protected AiAbilityDecision doTriggerNoCost(final Player ai, final SpellAbility sa, final boolean mandatory) {
        final Card card = sa.getHostCard();
        List<GameObject> targets;
        final TargetRestrictions tgt = sa.getTargetRestrictions();
        if (tgt == null) {
            targets = AbilityUtils.getDefinedObjects(card, sa.getParam("Defined"), sa);
        } else {
            attachPreference(sa, tgt, mandatory);
            targets = sa.getTargets();
        }

        if (!mandatory && tgt == null && !sa.isSpell() && !targets.isEmpty()
                && SpecialCardAi.ShieldedByFaith.NAME.equals(card.getName())
                && targets.get(0) instanceof Card entering) {
            // "Whenever a creature enters, you may attach Shielded by Faith to that creature": the
            // answer below is yes for every creature (the Equipment branch is the only veto), an
            // opponent's included. Only the resolution-time ask (confirmTrigger, mandatory false)
            // comes here; the stack-time call (orderAndPlaySimultaneousSa, mandatory true) stays
            // stock, so the trigger still goes on the stack.
            return SpecialCardAi.ShieldedByFaith.considerMove(ai, card, entering);
        }

        if (!mandatory && card.isEquipment() && !targets.isEmpty()) {
            Card newTarget = (Card) targets.get(0);
            if (newTarget.getController().isOpponentOf(ai)) {
                return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
            }
            if (card.isEquipping()) {
                Card oldTarget = card.getEquipping();
                if (ComputerUtilCard.evaluateCreature(oldTarget) > ComputerUtilCard.evaluateCreature(newTarget)) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
                boolean stacking = !card.hasSVar("NonStackingAttachEffect") || !newTarget.isEquippedBy(card.getName());
                if (!stacking) {
                    return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
                }
            }
        }
        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    @Override
    public AiAbilityDecision chkDrawback(final Player ai, final SpellAbility sa) {
        if (SpecialCardAi.BrassSquire.takeJudged(sa)) {
            // Dead-card batch 3, row 25. Brass Squire's creature target was chosen and floored a
            // moment ago, in this same consult, by SpecialCardAi.BrassSquire.consider (routed from
            // PumpAi.checkApiLogic's AILogic$ BrassSquire branch). The fallthrough below would refuse
            // it (CantPlayAi: a targeted Attach sub that is not a trigger). The mark is identity-keyed:
            // every other Attach sub, and this one on any other route, finds none and takes the stock
            // path unchanged.
            return sa.isTargetNumberValid() && !sa.getTargets().isEmpty()
                    ? new AiAbilityDecision(100, AiPlayDecision.WillPlay)
                    : new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
        }
        if (!sa.usesTargeting() && sa.hasParam("Optional") && sa.hasParam("Choices") && sa.getParent() != null
                && sa.getParent().getApi() == ApiType.GainControl
                && SpecialCardAi.YuffieMateriaHunter.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Dead-card batch 5, row 31: Yuffie's "then you may attach an Equipment you control to Yuffie" fell through
            // to the refusal below and vetoed the whole creature at AiController.checkETBEffects (BadEtbEffects). The
            // attach is chosen at resolution by chooseSingleCard -> NahiriTheLithomancer.chooseEquipment (which this
            // branch requires: the stock chooser is called mandatory and would strip a worn Equipment), null
            // declines it. Draws no random numbers, like the refusal it replaces.
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        if (sa.isTrigger() && sa.usesTargeting()) {
            CardCollection targetables = CardLists.getTargetableCards(ai.getCardsIn(ZoneType.Battlefield), sa);
            CardCollection source = AbilityUtils.getDefinedCards(sa.getHostCard(), sa.getParam("Object"), sa);
            Card tgt = attachGeneralAI(ai, sa, targetables, !sa.getRootAbility().isOptionalTrigger(), source.getFirst(), null);
            if (tgt != null) {
                sa.resetTargets();
                sa.getTargets().add(tgt);
            }
            if (sa.isTargetNumberValid()) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
            return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
        } else if ("Remembered".equals(sa.getParam("Defined")) && sa.getParent() != null
            && sa.getParent().getApi() == ApiType.Token && sa.getParent().hasParam("RememberTokens")) {
            // Living Weapon or similar
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        } else if ("Remembered".equals(sa.getParam("Defined")) && sa.getParent() != null
            && sa.getParent().getApi() == ApiType.Cloak && sa.getParent().hasParam("RememberCloaked")) {
            // Cryptic Coat (the only RememberCloaked card): Living
            // Weapon-shaped - the Cloak parent itself creates the attach
            // target, so refusing for lack of one vetoes the whole permanent
            // at AiController.checkETBEffects. Stay off a nearly-empty
            // library, where the cloak would fizzle and leave a bare
            // Equipment (mirrors ManifestBaseAi's own floor).
            if (ai.getCardsIn(ZoneType.Library).size() >= 5) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
        } else if ("Remembered".equals(sa.getParam("Defined")) && sa.getParent() != null
            && sa.getParent().getApi() == ApiType.Animate && !sa.getParent().usesTargeting()
            && sa.getParent().getParamOrDefault("Types", "").contains("Aura")
            && sa.getParent().getParent() != null
            && sa.getParent().getParent().getApi() == ApiType.Manifest
            && sa.getParent().getParent().hasParam("RememberManifested")) {
            // Lightform, Cloudform, Rageform (the only scripts of this chain):
            // "becomes an Aura, manifest the top card, attach to it". Living
            // Weapon-shaped one link removed - the Manifest grandparent creates
            // the attach target, so refusing for lack of one vetoes the whole
            // permanent at AiController.checkETBEffects (BadEtbEffects).
            // Floor = the manifest AI's own TopOfLibrary floor
            // (ManifestBaseAi.checkApiLogic, minus its phase checks and 80% roll):
            // a library of at least 5 (ManifestAi's anti-self-mill line), and a
            // top card ManifestAi.shouldApply accepts - no CantHappen-layer
            // replacement stopping it entering (Grafdigger's Cage), and, only when
            // the AI may see that card, a permanent without X, with positive
            // toughness and no ETB trigger/replacement. Draws no random numbers,
            // like the CantPlayAi return it replaces.
            final SpellAbility manifest = sa.getParent().getParent();
            final CardCollectionView library = ai.getCardsIn(ZoneType.Library);
            if (library.size() >= 5
                    && ((ManifestBaseAi) SpellApiToAi.Converter.get(manifest))
                            .shouldApply(library.getFirst(), ai, manifest)) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
        } else if ("Remembered".equals(sa.getParam("Defined")) && sa.getParent() != null
            && sa.getParent().getApi() == ApiType.ManifestDread && !sa.getParent().usesTargeting()
            && sa.getParent().hasParam("RememberManifested")) {
            // Cursed Windbreaker, Killer's Mask, Conductive Machete, Dissection Tools (the only
            // scripts of this chain; dead-card batch 3, rows 97 and 106): "When CARDNAME enters,
            // manifest dread, then attach CARDNAME to that creature". Living Weapon-shaped: the
            // ManifestDread parent creates the attach target, so refusing for lack of one vetoed
            // the whole permanent at AiController.checkETBEffects (BadEtbEffects). Floor =
            // Lightform's above (the manifest AI's own TopOfLibrary floor, ManifestBaseAi
            // .checkApiLogic minus its phase checks and 80% roll): a library of at least 5
            // (ManifestAi's anti-self-mill line), and one of the two cards manifest dread looks at
            // (ManifestDreadEffect.manifestLoop) that ManifestAi.shouldApply accepts, the
            // predicate ManifestBaseAi.chooseSingleCard picks with. For a card the AI may not see,
            // that is only "no CantHappen-layer replacement stops the face-down 2/2 entering"
            // (Grafdigger's Cage). The paid cast's affordability is screened before this, in
            // PermanentNoncreatureAi.checkApiLogic (SpecialCardAi.ManifestDreadEquipment). Draws
            // no random numbers, like the CantPlayAi return it replaces.
            final SpellAbility dread = sa.getParent();
            if (ai.getCardsIn(ZoneType.Library).size() >= 5) {
                final ManifestBaseAi dreadAi = (ManifestBaseAi) SpellApiToAi.Converter.get(dread);
                for (final Card top : ai.getTopXCardsFromLibrary(2)) {
                    if (dreadAi.shouldApply(top, ai, dread)) {
                        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                    }
                }
            }
        } else if ("Remembered".equals(sa.getParam("Defined")) && sa.getParent() != null
            && sa.getParent().getApi() == ApiType.ChangeZone && sa.getParent().hasParam("RememberChanged")
            && sa.getParent().usesTargeting()
            && "Battlefield".equals(sa.getParent().getParam("Destination"))) {
            // Pre-War Formalwear (the only script whose Attach hangs directly off
            // a targeted ChangeZone->Battlefield with RememberChanged): "return
            // target creature card from your graveyard, attach to it". The parent
            // returns the attach target itself, so refusing for lack of a current
            // one vetoes the whole permanent at AiController.checkETBEffects
            // (BadEtbEffects). The parent's own AI (ChangeZoneAi.knownOriginTriggerAI
            // -> isPreferredTarget) has already picked the card, and refuses an
            // empty graveyard before this sub is asked. Accept only a useful,
            // non-duplicate-legend creature card of ours still in the graveyard.
            // Draws no random numbers, like the CantPlayAi return it replaces.
            final Card returned = sa.getParent().getTargetCard();
            if (returned != null && returned.isCreature() && ai.equals(returned.getOwner())
                    && returned.isInZone(ZoneType.Graveyard)
                    && !ComputerUtilCard.isUselessCreature(ai, returned)
                    && !(returned.getType().isLegendary() && ai.isCardInPlay(returned.getName()))) {
                return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
            }
        } else if ("Remembered".equals(sa.getParam("Defined")) && sa.getParent() != null
            && sa.getParent().getApi() == ApiType.PutCounter && !sa.getParent().usesTargeting()
            && "Remembered".equals(sa.getParent().getParam("Defined"))
            && "P1P1".equals(sa.getParent().getParam("CounterType"))
            && sa.getParent().getParent() != null
            && sa.getParent().getParent().getApi() == ApiType.Token
            && sa.getParent().getParent().hasParam("RememberTokens")
            && sa.getParent().getParent().hasParam("TokenScript")) {
            // Fractal Harness (the only script of this chain): "create a 0/0
            // token, put X +1/+1 counters on it, attach to it". Living
            // Weapon-shaped with the counters placed between the Token
            // grandparent and this Attach - the Token creates the attach target,
            // so refusing for lack of one vetoes the whole permanent at
            // AiController.checkETBEffects (BadEtbEffects). Floor: the token must
            // come out a real body, toughness at least 2 once its counters land,
            // so a minimum-X cast never buys a 1/1 or a 0/0 that dies at once.
            // X reads the announced value (Count$xPaid through the LKI castSA).
            // Counters count only when the token can receive them (an opposing
            // Blightbeetle or Solemnity leaves a 0/0), as AmassAi checks on its
            // proto token. Draws no random numbers, like the CantPlayAi return
            // it replaces.
            final SpellAbility putCounter = sa.getParent();
            final Card proto = TokenAi.spawnToken(ai, putCounter.getParent());
            if (proto != null) {
                final int counters = proto.canReceiveCounters(CounterEnumType.P1P1)
                        ? AbilityUtils.calculateAmount(putCounter.getHostCard(),
                                putCounter.getParamOrDefault("CounterNum", "1"), putCounter)
                        : 0;
                if (proto.getNetToughness() + counters >= 2) {
                    return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
                }
            }
        } else if (!sa.isTrigger() && "Armed and Armored".equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Armed and Armored's spell sub ("choose a Dwarf you control, attach any
            // number of Equipment you control to it") is neither a trigger nor
            // Remembered, so it fell through to the refusal below and vetoed the
            // whole spell at SpellAbilityAi.canPlayWithSubs. The spell is judged
            // whole in SpecialCardAi.ArmedAndArmored.consider, reached first from
            // AnimateAllAi.canPlay: this half is a no-op without a Dwarf or an
            // Equipment, and that floor refuses the board where resolution would
            // move worn or creature Equipment onto the worst Dwarf. Draws no random
            // numbers, like the CantPlayAi return it replaces.
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        } else if ("Remembered".equals(sa.getParam("Defined")) && sa.getParent() != null
            && sa.getParent().getApi() == ApiType.ChangeZone && sa.getParent().hasParam("RememberChanged")
            && !sa.usesTargeting()) {
            // Upstream (ff18189b7c1). It sits after the fork's Pre-War Formalwear branch above, whose
            // predicate (a targeted ChangeZone->Battlefield parent) it would otherwise also match:
            // that branch decides first and its refusal stands (R5).
            // Nim Deathmantle and the like: returns the card, then attaches itself to what came back
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        } else if ("TriggeredCardLKICopy".equals(sa.getParam("Defined")) && sa.getParent() != null
            && sa.getParent().getApi() == ApiType.ChangeZone && "Self".equals(sa.getParent().getParam("Defined"))
            && !sa.usesTargeting()) {
            // Sword of the Meek: comes back from the graveyard, then attaches itself to the 1/1 that entered
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        } else if ("Remembered".equals(sa.getParam("Object")) && "Self".equals(sa.getParam("Defined"))
            && !sa.usesTargeting() && sa.getParent() != null
            && sa.getParent().getApi() == ApiType.Token && sa.getParent().hasParam("RememberTokens")) {
            // Gwyndala, the Progeny and U.S.Agent, John Walker (the only scripts of this shape; dead-card batch 6,
            // row 33): "create an Equipment token, then attach it to this creature". Living Weapon the other way round:
            // the Token parent creates the attached object itself, so refusing for lack of one vetoed the whole
            // permanent at AiController.checkETBEffects (BadEtbEffects). The attach has no choice and only adds the
            // token's bonus to the creature entering. Draws no random numbers, like the CantPlayAi return it replaces.
            return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
        }
        return new AiAbilityDecision(0, AiPlayDecision.CantPlayAi);
    }

    private static boolean isAuraSpell(final SpellAbility sa) {
        return sa.isSpell() && sa.getHostCard().isAura();
    }

    /**
     * Attach preference.
     *
     * @param sa
     *            the sa
     * @param sa
     *            the sa
     * @param tgt
     *            the tgt
     * @param mandatory
     *            the mandatory
     * @return true, if successful
     */
    private static AiAbilityDecision attachPreference(final SpellAbility sa, final TargetRestrictions tgt, final boolean mandatory) {
        GameObject o;
        boolean spellCanTargetPlayer = false;
        if (isAuraSpell(sa)) {
            Card source = sa.getHostCard();
            if (!source.hasKeyword(Keyword.ENCHANT)) {
                return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
            }
            for (KeywordInterface ki : source.getKeywords(Keyword.ENCHANT)) {
                String ko = ki.getOriginal();
                String m[] = ko.split(":");
                String v = m[1];
                if (v.contains("Player") || v.contains("Opponent")) {
                    spellCanTargetPlayer = true;
                    break;
                }
            }
        }
        if (tgt.canTgtPlayer() && (!isAuraSpell(sa) || spellCanTargetPlayer)) {
            List<Player> targetable = new ArrayList<>();
            for (final Player player : sa.getHostCard().getGame().getPlayers()) {
                if (sa.canTarget(player)) {
                    targetable.add(player);
                }
            }
            o = attachToPlayerAIPreferences(sa.getActivatingPlayer(), sa, mandatory, targetable);
        } else {
            o = attachToCardAIPreferences(sa.getActivatingPlayer(), sa, mandatory);
        }

        if (o == null) {
            return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
        }

        sa.getTargets().add(o);
        return new AiAbilityDecision(100, AiPlayDecision.WillPlay);
    }

    /**
     * Attach ai pump preference.
     *
     * @param sa
     *            the sa
     * @param list
     *            the list
     * @param mandatory
     *            the mandatory
     * @param attachSource
     *            the attach source
     * @return the card
     */
    // stCheck is EnchantedBy or EquippedBy; a static on the attached card
    // says so through AffectedDefined$ or through the Affected$ text
    private static boolean affectsAttached(final StaticAbility stAb, final String stCheck) {
        final String defined = stAb.getParam("AffectedDefined");
        if (defined != null) {
            return defined.equals("EnchantedBy".equals(stCheck) ? "Enchanted" : "Equipped") || defined.startsWith("AttachedBy");
        }
        final String affected = stAb.getParam("Affected");
        return affected != null && (affected.contains(stCheck) || affected.contains("AttachedBy"));
    }

    /**
     * Splinter Twin and the other auras that let a creature copy itself: only a creature that gains from a hasty
     * copy is worth it. One with an enters-the-battlefield trigger is the deck's reason for the aura (Pestermite,
     * Deceiver Exarch, Zealous Conscripts); without one, a creature that can attack for at least two, doubled. A blocker
     * or a utility creature (Spellskite) gains nothing, and the aura is not cast on it.
     */
    private static Card attachAICopyEnabler(final Player ai, final List<Card> list) {
        Card best = null;
        int bestScore = 0;
        for (final Card c : list) {
            if (!c.isCreature() || !c.getController().equals(ai) || c.isEnchanted()) {
                continue;
            }
            int score = 0;
            for (final Trigger t : c.getTriggers()) {
                if (t.getMode() == TriggerType.ChangesZone && "Battlefield".equals(t.getParam("Destination"))
                        && t.getParam("ValidCard") != null && t.getParam("ValidCard").startsWith("Card.Self")) {
                    score += 100;
                }
            }
            if (score == 0 && c.getNetPower() >= 2 && !c.hasKeyword(Keyword.DEFENDER)) {
                score = 10 * c.getNetPower();
            }
            if (score > 0) {
                score += ComputerUtilCard.evaluateCreature(c) / 100;
            }
            if (score > bestScore) {
                bestScore = score;
                best = c;
            }
        }
        return best;
    }

    private static Card attachAIPumpPreference(final Player ai, final SpellAbility sa, final List<Card> list, final boolean mandatory, final Card attachSource) {
        if ("SplinterTwin".equals(attachSource.getSVar("AttachAIPick"))) {
            return attachAICopyEnabler(ai, list);
        }
        // AI For choosing a Card to Pump
        Card card = null;
        List<Card> magnetList = null;
        String stCheck = null;
        if (attachSource.isAura()) {
            stCheck = "EnchantedBy";
            magnetList = CardLists.filter(list, c -> {
                if (!c.isCreature()) {
                    return false;
                }
                String sVar = c.getSVar("EnchantMe");
                return sVar.equals("Multiple") || (sVar.equals("Once") && !c.isEnchanted());
            });
        } else if (attachSource.isEquipment()) {
            stCheck = "EquippedBy";
            magnetList = CardLists.filter(list, c -> {
                if (!c.isCreature()) {
                    return false;
                }
                String sVar = c.getSVar("EquipMe");
                return sVar.equals("Multiple") || (sVar.equals("Once") && !c.isEquipped());
            });
        } else if (attachSource.isFortification()) {
            stCheck = "FortifiedBy";
            magnetList = CardLists.filter(list, c -> c.isCreature() && !c.isFortified());
        }

        // Look for triggers that will damage the creature and remove AI-owned creatures that will die
        CardCollection toRemove = new CardCollection();
        for (Trigger t : attachSource.getTriggers()) {
            if (t.getMode() == TriggerType.ChangesZone) {
                if ("Card.Self".equals(t.getParam("ValidCard"))
                        && "Battlefield".equals(t.getParam("Destination"))) {
                    SpellAbility trigSa = t.ensureAbility();
                    if (trigSa != null && trigSa.getApi() == ApiType.DealDamage && "Enchanted".equals(trigSa.getParam("Defined"))) {
                        for (Card target : list) {
                            if (!target.getController().isOpponentOf(ai)) {
                                int numDmg = AbilityUtils.calculateAmount(target, trigSa.getParam("NumDmg"), trigSa);
                                if (target.getNetToughness() - target.getDamage() <= numDmg && !target.hasKeyword(Keyword.INDESTRUCTIBLE)) {
                                    toRemove.add(target);
                                }
                            }
                        }
                    }
                }
            }
        }
        list.removeAll(toRemove);

        if (magnetList != null) {
            // Look for Heroic triggers
            if (magnetList.isEmpty() && sa.isSpell()) {
                for (Card target : list) {
                    for (Trigger t : target.getTriggers()) {
                        if (t.getMode() == TriggerType.SpellCast) {
                            if ("Card.Self".equals(t.getParam("TargetsValid")) && "You".equals(t.getParam("ValidActivatingPlayer"))) {
                                magnetList.add(target);
                                break;
                            }
                        }
                    }
                }
            }

            if (!magnetList.isEmpty()) {
                // Always choose something from the Magnet List.
                // Probably want to "weight" the list by amount of Enchantments and
                // choose the "lightest"

                List<Card> betterList = CardLists.filter(magnetList, c -> CombatUtil.canAttack(c, ai.getWeakestOpponent()));
                if (!betterList.isEmpty()) {
                    return ComputerUtilCard.getBestAI(betterList);
                }

                // Magnet List should not be attached when they are useless
                betterList = CardLists.filter(magnetList, c -> !ComputerUtilCard.isUselessCreature(ai, c));

                if (!betterList.isEmpty()) {
                    return ComputerUtilCard.getBestAI(betterList);
                }

                //return ComputerUtilCard.getBestAI(magnetList);
            }
        }

        int totToughness = 0;
        int totPower = 0;
        final List<String> keywords = new ArrayList<>();
        boolean grantingAbilities = false;
        boolean grantingExtraBlock = false;

        for (final StaticAbility stAbility : attachSource.getStaticAbilities()) {
            if (!stAbility.checkMode(StaticAbilityMode.Continuous)) {
                continue;
            }

            if (affectsAttached(stAbility, stCheck)) {
                totToughness += AbilityUtils.calculateAmount(attachSource, stAbility.getParam("AddToughness"), stAbility);
                totPower += AbilityUtils.calculateAmount(attachSource, stAbility.getParam("AddPower"), stAbility);

                grantingAbilities |= stAbility.hasParam("AddAbility");
                grantingExtraBlock |= stAbility.hasParam("CanBlockAmount") || stAbility.hasParam("CanBlockAny");

                String kws = stAbility.getParam("AddKeyword");
                if (kws != null) {
                    keywords.addAll(Arrays.asList(kws.split(" & ")));
                }
                kws = stAbility.getParam("AddHiddenKeyword");
                if (kws != null) {
                    keywords.addAll(Arrays.asList(kws.split(" & ")));
                }
            }
        }

        CardCollection prefList = new CardCollection(list);

        // Filter AI-specific targets if provided
        prefList = ComputerUtil.filterAITgts(sa, ai, prefList, false);

        if (totToughness < 0) {
            // Don't kill my own stuff with Negative toughness Auras
            final int tgh = totToughness;
            prefList = CardLists.filter(prefList, c -> c.getLethalDamage() > Math.abs(tgh));
        }

        //only add useful keywords unless P/T bonus is significant
        if (totToughness + totPower < 4 && (!keywords.isEmpty() || grantingExtraBlock)) {
            final int pow = totPower;
            final boolean extraBlock = grantingExtraBlock;
            prefList = CardLists.filter(prefList, c -> {
                if (!keywords.isEmpty()) {
                    for (final String keyword : keywords) {
                        if (isUsefulAttachKeyword(keyword, c, sa, pow)) {
                            return true;
                        }
                    }
                }

                if (c.hasKeyword(Keyword.INFECT) && pow >= 2) {
                    // consider +2 power a significant bonus on Infect creatures
                    return true;
                }
                if (extraBlock && CombatUtil.canBlock(c, true) && !c.canBlockAny()) {
                    return true;
                }
                return false;
            });
        }

        //some auras/equipment aren't useful in multiples
        if (attachSource.hasSVar("NonStackingAttachEffect")) {
            prefList = CardLists.filter(prefList, Predicate.not(
                    CardPredicates.isEquippedBy(attachSource.getName())
                            .or(CardPredicates.isEnchantedBy(attachSource.getName()))
            ));
        }

        // Don't pump cards that will die.
        prefList = ComputerUtil.getSafeTargets(ai, sa, prefList);

        if (attachSource.isAura()) {
            if (!attachSource.getName().equals("Daybreak Coronet")) {
                // TODO For Auras like Rancor, that aren't as likely to lead to
                // card disadvantage, this check should be skipped
                prefList = CardLists.filter(prefList, c -> !c.isEnchanted() || c.hasKeyword(Keyword.HEXPROOF));
            }

            // should not attach Auras to creatures that does leave the play
            prefList = CardLists.filter(prefList, c -> !c.hasSVar("EndOfTurnLeavePlay"));
        }

        // Should not attach things to crewed vehicles that will stop being creatures soon
        // Equipping in Main 1 on creatures that actually attack is probably fine though
        // TODO Somehow test for definitive advantage (e.g. opponent low on health, AI is attacking)
        // to be able to deal the final blow with an enchanted vehicle like that
        boolean canOnlyTargetCreatures = true;
        if (attachSource.isAura()) {
            for (KeywordInterface ki : attachSource.getKeywords(Keyword.ENCHANT)) {
                String o = ki.getOriginal();
                String m[] = o.split(":");
                String v = m[1];
                if (!v.startsWith("Creature")) {
                    canOnlyTargetCreatures = false;
                    break;
                }
            }
        }
        if (canOnlyTargetCreatures && (attachSource.isAura() || attachSource.isEquipment())) {
            prefList = CardLists.filter(prefList, c -> c.getTimesCrewedThisTurn() == 0 || (attachSource.isEquipment() && attachSource.getGame().getPhaseHandler().is(PhaseType.MAIN1, ai)));
        }

        if (!grantingAbilities) {
            // Probably prefer to Enchant Creatures that Can Attack
            // Filter out creatures that can't Attack or have Defender
            if (keywords.isEmpty()) {
                final int powerBonus = totPower;
                prefList = CardLists.filter(prefList, c -> {
                    if (!c.isCreature()) {
                        return true;
                    }
                    return powerBonus + c.getNetPower() > 0 && ComputerUtilCombat.canAttackNextTurn(c);
                });
            }
            card = ComputerUtilCard.getBestAI(prefList);
        } else {
            for (Card pref : prefList) {
                if (pref.isLand() && pref.isUntapped()) {
                    return pref;
                }
            }
            // If we grant abilities, we may want to put it on something Weak?
            // Possibly more defensive?
            card = ComputerUtilCard.getWorstPermanentAI(prefList, false, false, false, false);
        }

        if (card == null) {
            return chooseLessPreferred(mandatory, list);
        }

        return card;
    }

    /**
     * Attach to card ai preferences.
     *
     * @param sa
     *            the sa
     * @param sa
     *            the sa
     * @param mandatory
     *            the mandatory
     * @return the card
     */
    private static Card attachToCardAIPreferences(final Player aiPlayer, final SpellAbility sa, final boolean mandatory) {
        // TODO AttachSource is currently set for the Source of the Spell, but
        // at some point can support attaching a different card
        Card attachSource = sa.getHostCard();
        if (sa.hasParam("Object")) {
            CardCollection objs = AbilityUtils.getDefinedCards(attachSource, sa.getParam("Object"), sa);
            if (objs.isEmpty()) {
                if (!mandatory) {
                    return null;
                }
            } else {
                attachSource = objs.get(0);
            }
        }

        // Don't equip if DontEquip SVar is set
        if (attachSource.hasSVar("DontEquip")) {
            return null;
        }

        // is no attachment so no using attach
        if (!mandatory && !attachSource.isAttachment()) {
            return null;
        }

        // Is a SA that moves target attachment
        if ("MoveTgtAura".equals(sa.getParam("AILogic"))) {
            CardCollection list = CardLists.filter(CardUtil.getValidCardsToTarget(sa), CardPredicates.isControlledByAnyOf(aiPlayer.getOpponents())
                    .or(card -> ComputerUtilCard.isUselessCreature(aiPlayer, card.getAttachedTo())));

            return !list.isEmpty() ? ComputerUtilCard.getBestAI(list) : null;
        } else if ("Unenchanted".equals(sa.getParam("AILogic"))) {
            List<Card> list = CardUtil.getValidCardsToTarget(sa);
            CardCollection preferred = CardLists.filter(list, card -> !card.hasCardAttachments());
            return preferred.isEmpty() ? Aggregates.random(list) : Aggregates.random(preferred);
        }

        // Don't fortify if already fortifying
        if (attachSource.isFortification() && attachSource.getAttachedTo() != null
                && attachSource.getAttachedTo().getController() == aiPlayer) {
            return null;
        }

        List<Card> list = null;
        if (sa.usesTargeting()) {
            list = CardUtil.getValidCardsToTarget(sa);
        } else {
            list = AbilityUtils.getDefinedCards(attachSource, sa.getParam("Defined"), sa);
        }

        if (list.isEmpty()) {
            return null;
        }
        CardCollection prefList = CardLists.filter(list, CardPredicates.canBeAttached(attachSource, sa));

        // Filter AI-specific targets if provided
        prefList = ComputerUtil.filterAITgts(sa, aiPlayer, prefList, true);

        // Illusionist's Bracers (dead-card batch 4, row 4; carrier Arcanis - i LOVE drawing cards
        // 87715b77): its only value is copying the equipped creature's non-mana activations. The
        // Pump preference below never reads that (no statics: the !grantingAbilities branch takes
        // the best-evaluated attacker - Consecrated Sphinx, a pumped Drake token, Spectral Sailor
        // in 4 of 9 logged equips) and from_useless_only then pins it there for the game. Its own
        // Equip, never a mandatory attach, is judged whole in SpecialCardAi.IllusionistsBracers:
        // RNG-free like the stock chooser here, no memory set, no mana reservation.
        if (SpecialCardAi.IllusionistsBracers.handles(aiPlayer, sa, attachSource, mandatory)) {
            return SpecialCardAi.IllusionistsBracers.chooseEquipTarget(aiPlayer, sa, attachSource, prefList);
        }

        Card c = attachGeneralAI(aiPlayer, sa, prefList, mandatory, attachSource, sa.getParam("AILogic"));

        // Swiftfoot Boots (dead-card batch 4, row 71, part 71A) and Lightning Greaves (part 71B, with
        // the class's shroud floor); a W1 follow-up, deck review F4, Arcanis - i LOVE drawing cards
        // 87715b77. The Pump preference above gives the first equip
        // to the best creature the keywords help, and from_useless_only below then pins the
        // equipment there while that creature is useful, so a commander cast later never gets its
        // haste or protection (one move onto a commander, off a useless holder, in 137 logged
        // seat-games). Once A's chooser found a useful target (c != null),
        // SpecialCardAi.GreavesAndBoots answers our own commander instead, or null for every stock
        // line below. RNG-free; it runs after A's chooser, so A's draws are the same.
        if (c != null && SpecialCardAi.GreavesAndBoots.handles(aiPlayer, sa, attachSource, mandatory)) {
            final Card cmdr = SpecialCardAi.GreavesAndBoots.commanderTarget(aiPlayer, sa, attachSource, prefList, c);
            if (cmdr != null) {
                AiCardMemory.rememberCard(aiPlayer, attachSource, AiCardMemory.MemorySet.ATTACHED_THIS_TURN);
                return cmdr;
            }
        }

        AiController aic = ((PlayerControllerAi)aiPlayer.getController()).getAi();
        if (c != null && attachSource.isEquipment()
                && attachSource.isEquipping()
                && attachSource.getEquipping().getController() == aiPlayer) {
            if (c.equals(attachSource.getEquipping()) && !mandatory) {
                // Do not equip if equipping the same card already
                return null;
            }

            if ("InstantReequipPowerBuff".equals(sa.getParam("AILogic"))) {
                return c;
            }

            boolean uselessCreature = ComputerUtilCard.isUselessCreature(aiPlayer, attachSource.getEquipping());

            if (aic.getProperty(AiProps.MOVE_EQUIPMENT_TO_BETTER_CREATURES).equals("never") && !mandatory) {
                // Do not equip other creatures if the AI profile does not allow moving equipment around
                return null;
            } else if (aic.getProperty(AiProps.MOVE_EQUIPMENT_TO_BETTER_CREATURES).equals("from_useless_only")) {
                // Do not equip other creatures if the AI profile only allows moving equipment from useless creatures
                // and the equipped creature is still useful (not non-untapping+tapped and not set to can't attack/block)
                if (!uselessCreature && !mandatory) {
                    return null;
                }
            }

            // make sure to prioritize casting spells in main 2 (creatures, other equipment, etc.) rather than moving equipment around
            boolean decideMoveFromUseless = uselessCreature && aic.getBoolProperty(AiProps.PRIORITIZE_MOVE_EQUIPMENT_IF_USELESS);

            if (!decideMoveFromUseless && AiCardMemory.isMemorySetEmpty(aiPlayer, AiCardMemory.MemorySet.HELD_MANA_SOURCES_FOR_MAIN2)) {
                SpellAbility futureSpell = aic.predictSpellToCastInMain2(ApiType.Attach);
                if (futureSpell != null && futureSpell.getHostCard() != null) {
                    aic.reserveManaSources(futureSpell);
                }
            }

            // avoid randomly moving the equipment back and forth between several creatures in one turn
            if (AiCardMemory.isRememberedCard(aiPlayer, attachSource, AiCardMemory.MemorySet.ATTACHED_THIS_TURN) && !mandatory) {
                return null;
            }

            // do not equip if the new creature is not significantly better than the previous one (evaluates at least better by evalT)
            int evalT = aic.getIntProperty(AiProps.MOVE_EQUIPMENT_CREATURE_EVAL_THRESHOLD);
            if (!decideMoveFromUseless && ComputerUtilCard.evaluateCreature(c) - ComputerUtilCard.evaluateCreature(attachSource.getEquipping()) < evalT && !mandatory) {
                return null;
            }
        }

        AiCardMemory.rememberCard(aiPlayer, attachSource, AiCardMemory.MemorySet.ATTACHED_THIS_TURN);

        if (c == null && mandatory) {
            CardLists.shuffle(list);
            c = list.get(0);
        }

        return c;
    }

    /**
     * Attach general ai.
     *
     * @param sa
     *            the sa
     * @param list
     *            the list
     * @param mandatory
     *            the mandatory
     * @param attachSource
     *            the attach source
     * @param logic
     *            the logic
     * @return the card
     */
    public static Card attachGeneralAI(final Player ai, final SpellAbility sa, final List<Card> list, final boolean mandatory,
            final Card attachSource, final String logic) {
        // AI logic types that do not require a prefList and that evaluate the
        // usefulness of attach action autonomously
        if ("InstantReequipPowerBuff".equals(logic)) {
            return attachAIInstantReequipPreference(sa, attachSource);
        }

        // Some ChangeType cards are beneficial, and PrefPlayer should be changed to represent that
        List<Card> prefList = list;
        final Player prefPlayer = preferredAttachController(ai, logic);
        if (prefPlayer != null) {
            prefList = CardLists.filterControlledBy(list, prefPlayer);
        }

        // Endless Evil: enchant creature YOU control, but HighestEvaluation's
        // preferred player is an opponent, so prefList was always empty and the
        // aura was never cast. Pick our own copy source with a floor instead; a
        // mandatory attach with no safe pick keeps the stock fallback. Placed
        // after the prefList block so choosePreferredDefenderPlayer's pod
        // tiebreak (Aggregates.random) still draws exactly as it did.
        if (attachSource != null && "Endless Evil".equals(attachSource.getName())) {
            final Card pick = SpecialCardAi.EndlessEvil.chooseCopySource(ai, sa, list);
            if (pick != null || !mandatory) {
                return pick;
            }
        }

        // Embercleave (dead-card batch 3, row 28): its enters trigger ("attach it to target
        // creature you control", no AILogic) fell through to chooseUnpreferred, our WORST
        // creature. On its owner's own mandatory trigger - the attachment is the trigger's host,
        // so another card's trigger that moves an Embercleave keeps the stock path (skeptic A3) -
        // attach it to the attacker the cast priced, else to the best owned body double strike
        // helps (SpecialCardAi.Embercleave.chooseAttachTarget, deterministic). The non-mandatory
        // checkETBEffects probe and a thief's trigger keep the stock path. After the prefList
        // block, so choosePreferredDefenderPlayer's pod tiebreak still draws exactly as it did.
        if (mandatory && attachSource != null && sa.isTrigger() && attachSource.equals(sa.getHostCard())
                && SpecialCardAi.Embercleave.NAME.equals(attachSource.getName())
                && ai.equals(attachSource.getOwner())) {
            final Card pick = SpecialCardAi.Embercleave.chooseAttachTarget(ai, sa, list);
            if (pick != null) {
                return pick;
            }
        }

        final boolean keepsAttachedCardTapped = isAuraSpell(sa) && attachSource.getReplacementEffects()
                .anyMatch(re -> re.getMode().equals(ReplacementType.Untap)
                        && re.getLayer().equals(ReplacementLayer.CantHappen));

        // If there are no preferred cards or no applicable logic, bail out unless mandatory
        if ((logic == null && !keepsAttachedCardTapped) || prefList.isEmpty()) {
            return chooseUnpreferred(mandatory, list);
        }

        // Preferred list has at least one card in it to make to the actual Logic
        Card c = null;
        if (keepsAttachedCardTapped) {
            c = attachAIKeepTappedPreference(sa, prefList, mandatory, attachSource);
        } else if ("GainControl".equals(logic)) {
            c = attachAIControlPreference(sa, prefList, mandatory, attachSource);
        } else if ("Curse".equals(logic)) {
            c = attachAICursePreference(sa, prefList, mandatory, attachSource, ai);
        } else if ("Pump".equals(logic) || logic.startsWith("Move")) {
            c = attachAIPumpPreference(ai, sa, prefList, mandatory, attachSource);
        } else if ("Curiosity".equals(logic)) {
            c = attachAICuriosityPreference(sa, prefList, mandatory, attachSource);
        } else if ("ChangeType".equals(logic)) {
            c = attachAIChangeTypePreference(sa, prefList, mandatory, attachSource);
        } else if ("Animate".equals(logic)) {
            c = attachAIAnimatePreference(sa, prefList, mandatory, attachSource);
        } else if ("Reanimate".equals(logic)) {
            c = attachAIReanimatePreference(sa, prefList, mandatory, attachSource);
        } else if ("SpecificCard".equals(logic)) {
            c = attachAISpecificCardPreference(sa, prefList, mandatory, attachSource);
        } else if ("HighestEvaluation".equals(logic)) {
            c = attachAIHighestEvaluationPreference(prefList);
        }

        // Consider exceptional cases which break the normal evaluation rules
        if (!isUsefulAttachAction(ai, c, sa)) {
            return null;
        }

        return c;
    }

    /**
     * Contains useful curse keyword.
     *
     * @param keywords
     *            the keywords
     * @param card
     *            the card
     * @param sa SpellAbility
     * @return true, if successful
     */
    private static boolean containsUsefulCurseKeyword(final List<String> keywords, final Card card, final SpellAbility sa) {
        for (final String keyword : keywords) {
            if (isUsefulCurseKeyword(keyword, card, sa)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks if is useful keyword.
     *
     * @param keyword
     *            the keyword
     * @param card
     *            the card
     * @param sa SpellAbility
     * @return true, if is useful keyword
     */
    private static boolean isUsefulAttachKeyword(final String keyword, final Card card, final SpellAbility sa, final int powerBonus) {
        final Player ai = sa.getActivatingPlayer();
        final PhaseHandler ph = ai.getGame().getPhaseHandler();

        if (!CardUtil.isStackingKeyword(keyword) && card.hasKeyword(keyword)) {
            return false;
        }

        // Don't play if would choose a color the target is already protected from
        if (sa.getHostCard().hasSVar("ChosenProtection")) {
            CardCollectionView oppAllCards = ai.getOpponents().getCardsIn(ZoneType.Battlefield);
            String cc = ComputerUtilCard.getMostProminentColor(oppAllCards);
            if (card.hasKeyword("Protection from " + cc.toLowerCase())) {
                return false;
            }
            // Also don't play if it would destroy own Aura
            for (Card c : card.getEnchantedBy()) {
                if ((c.getController().equals(ai)) && (c.isOfColor(cc))) {
                    return false;
                }
            }
        }

        final boolean evasive = keyword.equals("Fear")
                || keyword.equals("Intimidate") || keyword.equals("Shadow")
                || keyword.equals("Flying") || keyword.equals("Horsemanship")
                || keyword.startsWith("Landwalk") || keyword.equals("All creatures able to block CARDNAME do so.");
        // give evasive keywords to creatures that can attack and deal damage

        boolean canBeBlocked = false;
        for (Player opp : ai.getOpponents()) {
            if (CombatUtil.canBeBlocked(card, null, opp)) {
                canBeBlocked = true;
                break;
            }
        }

        if (evasive) {
            return card.getNetCombatDamage() + powerBonus > 0
                    && canBeBlocked
                    && ComputerUtilCombat.canAttackNextTurn(card);
        } else if (keyword.equals("Haste")) {
            return card.hasSickness() && ph.isPlayerTurn(ai) && !card.isTapped()
                    && card.getNetCombatDamage() + powerBonus > 0
                    && !ph.getPhase().isAfter(PhaseType.COMBAT_DECLARE_ATTACKERS)
                    && ComputerUtilCombat.canAttackNextTurn(card);
        } else if (keyword.endsWith("Indestructible")) {
            return true;
        } else if (keyword.endsWith("Deathtouch") || keyword.endsWith("Wither")) {
            return card.getNetCombatDamage() + powerBonus > 0
                    && ((canBeBlocked && ComputerUtilCombat.canAttackNextTurn(card))
                    || CombatUtil.canBlock(card, true));
        } else if (keyword.equals("Double Strike") || keyword.equals("Lifelink")) {
            return card.getNetCombatDamage() + powerBonus > 0
                    && (ComputerUtilCombat.canAttackNextTurn(card) || CombatUtil.canBlock(card, true));
        } else if (keyword.equals("First Strike")) {
            return card.getNetCombatDamage() + powerBonus > 0 && !card.hasDoubleStrike()
                    && (ComputerUtilCombat.canAttackNextTurn(card) || CombatUtil.canBlock(card, true));
        } else if (keyword.startsWith("Flanking")) {
            return card.getNetCombatDamage() + powerBonus > 0
                    && canBeBlocked
                    && ComputerUtilCombat.canAttackNextTurn(card);
        } else if (keyword.startsWith("Bushido")) {
            return (canBeBlocked && ComputerUtilCombat.canAttackNextTurn(card))
                    || CombatUtil.canBlock(card, true);
        } else if (keyword.equals("Trample")) {
            return card.getNetCombatDamage() + powerBonus > 1
                    && canBeBlocked
                    && ComputerUtilCombat.canAttackNextTurn(card);
        } else if (keyword.equals("Infect")) {
            return card.getNetCombatDamage() + powerBonus > 0
                    && ComputerUtilCombat.canAttackNextTurn(card);
        } else if (keyword.equals("Vigilance")) {
            return card.getNetCombatDamage() + powerBonus > 0
                    && ComputerUtilCombat.canAttackNextTurn(card)
                    && CombatUtil.canBlock(card, true);
        } else if (keyword.equals("Reach")) {
            return !card.hasKeyword(Keyword.FLYING) && CombatUtil.canBlock(card, true);
        } else if (keyword.equals("Shroud") || keyword.equals("Hexproof")) {
            return !card.hasKeyword(Keyword.SHROUD) && !card.hasKeyword(Keyword.HEXPROOF);
        } else return !keyword.equals("Defender");
    }

    /**
     * Checks if is useful curse keyword.
     *
     * @param keyword
     *            the keyword
     * @param card
     *            the card
     * @param sa SpellAbility
     * @return true, if is useful keyword
     */
    private static boolean isUsefulCurseKeyword(final String keyword, final Card card, final SpellAbility sa) {
        if (!CardUtil.isStackingKeyword(keyword) && card.hasKeyword(keyword)) {
            return false;
        }

        if (keyword.endsWith("CARDNAME can't attack.") || keyword.equals("Defender")
                || keyword.endsWith("CARDNAME can't attack or block.")) {
            return card.getNetCombatDamage() >= 1 && ComputerUtilCombat.canAttackNextTurn(card);
        } else if (keyword.endsWith("CARDNAME can't block.")) {
            return CombatUtil.canBlock(card, true);
        } else if (keyword.endsWith("Prevent all combat damage that would be dealt by CARDNAME.")) {
            return card.getNetCombatDamage() >= 1 && ComputerUtilCombat.canAttackNextTurn(card);
        } else if (keyword.endsWith("Prevent all combat damage that would be dealt to and dealt by CARDNAME.")
                || keyword.endsWith("Prevent all damage that would be dealt to and dealt by CARDNAME.")) {
            return card.getNetCombatDamage() >= 2 && ComputerUtilCombat.canAttackNextTurn(card);
        }
        return true;
    }

    /**
     * Checks if it is useful to execute the attach action given the current context.
     *
     * @param c
     *            the card
     * @param sa SpellAbility
     * @return true, if the action is useful (beneficial) in the current minimal context (Card vs. Attach SpellAbility)
     */
    private static boolean isUsefulAttachAction(Player ai, Card c, SpellAbility sa) {
        if (c == null) {
            return false;
        }

        // useless to equip a creature that can't attack or block.
        return !sa.getHostCard().isEquipment() || !ComputerUtilCard.isUselessCreature(ai, c);
    }

    private static Card doPumpOrCurseAILogic(final Player ai, final SpellAbility sa, final List<Card> list, final String type) {
        Card chosen = null;

        List<Card> aiType = CardLists.filter(list, c -> {
            // Don't buff opponent's creatures of given type
            if (!c.getController().equals(ai)) {
                return false;
            }
            return c.isValid(type, ai, sa.getHostCard(), sa);
        });
        List<Card> oppNonType = CardLists.filter(list, c -> {
            // Don't debuff AI's own creatures not of given type
            if (c.getController().equals(ai)) {
                return false;
            }
            return !c.isValid(type, ai, sa.getHostCard(), sa) && !ComputerUtilCard.isUselessCreature(ai, c);
        });

        if (!aiType.isEmpty() && !oppNonType.isEmpty()) {
            Card bestAi = ComputerUtilCard.getBestCreatureAI(aiType);
            Card bestOpp = ComputerUtilCard.getBestCreatureAI(oppNonType);
            chosen = ComputerUtilCard.evaluateCreature(bestAi) > ComputerUtilCard.evaluateCreature(bestOpp) ? bestAi : bestOpp;
        } else if (!aiType.isEmpty()) {
            chosen = ComputerUtilCard.getBestCreatureAI(aiType);
        } else if (!oppNonType.isEmpty()) {
            chosen = ComputerUtilCard.getBestCreatureAI(oppNonType);
        }

        return chosen;
    }

    @Override
    public boolean confirmAction(Player player, SpellAbility sa, PlayerActionConfirmMode mode, String message, Map<String, Object> params) {
        if (sa.hasParam("Optional") && "TriggeredCardLKICopy".equals(sa.getParam("Object"))) {
            // An optional "attach the Aura that entered" (Ajani's Chosen: "If that enchantment is
            // an Aura, you may attach it to the token"). Shielded by Faith alone is judged, by its
            // own move rule, so a 2/2 Cat never takes it off a real holder; every other answer is
            // the stock yes.
            for (final Card obj : AbilityUtils.getDefinedCards(sa.getHostCard(), "TriggeredCardLKICopy", sa)) {
                if (!SpecialCardAi.ShieldedByFaith.NAME.equals(obj.getName())) {
                    continue;
                }
                final Card aura = player.getGame().getCardState(obj, null);
                final List<Card> dest = AbilityUtils.getDefinedCards(sa.getHostCard(), sa.getParam("Defined"), sa);
                return aura != null && dest.size() == 1
                        && SpecialCardAi.ShieldedByFaith.considerMove(player, aura, dest.get(0)).willingToPlay();
            }
        }
        return true;
    }

    @Override
    protected Card chooseSingleCard(Player ai, SpellAbility sa, Iterable<Card> options, boolean isOptional, Player targetedPlayer, Map<String, Object> params) {
        final String srcName = ComputerUtilAbility.getAbilitySourceName(sa);
        if ((SpecialCardAi.NahiriTheLithomancer.NAME.equals(srcName) || SpecialCardAi.YuffieMateriaHunter.NAME.equals(srcName))
                && sa.hasParam("Choices") && (params == null || !params.containsKey("Attachments"))) {
            // Nahiri, the Lithomancer's +2: "You may attach an Equipment you control to it" (the
            // new Kor Soldier). Only AttachEffect's Equipment pick (params "Target"), never the
            // attach-target pick that follows (params "Attachments"). RNG-free; reached only when
            // her +2 resolves, i.e. only in games where she was cast. Dead-card batch 5, row 31:
            // Yuffie, Materia Hunter's enters attach ("you may attach an Equipment you control to
            // Yuffie") takes the same chooser, reached only when her enters trigger resolves.
            return SpecialCardAi.NahiriTheLithomancer.chooseEquipment(ai, sa, options, params);
        }
        final Card bofAura = sa.getHostCard();
        if (bofAura != null && SpecialCardAi.BreathOfFury.NAME.equals(bofAura.getName())
                && sa.getApi() == ApiType.Attach && sa.hasParam("Object") && sa.hasParam("Choices")
                && ai.equals(bofAura.getOwner()) && ai.equals(bofAura.getController())) {
            // Breath of Fury's mandatory re-attach (StillFurious) after its host was sacrificed: the next host of a
            // chain that kills, else the next expendable host while the link pays, else the park
            // (SpecialCardAi.BreathOfFury.chooseNewHost). Stock took getWorstPermanentAI(biasEnch, biasArt): Iroas
            // first, the commander included. Owner only: a thief's re-attach stays stock. Reached only after a cast.
            final Card pick = SpecialCardAi.BreathOfFury.chooseNewHost(ai, sa, options);
            if (pick != null || isOptional) {
                return pick;
            }
        }
        return attachGeneralAI(ai, sa, (List<Card>)options, !isOptional, sa.getHostCard(), sa.getParam("AILogic"));
    }

    @Override
    protected Player chooseSinglePlayer(Player ai, SpellAbility sa, Iterable<Player> options, Map<String, Object> params) {
        return attachToPlayerAIPreferences(ai, sa, true, (List<Player>)options);
    }
}
