package forge.ai.ability;

import forge.ai.AiAbilityDecision;
import forge.ai.AiPlayDecision;
import forge.ai.ComputerUtilAbility;
import forge.ai.SpecialCardAi;
import forge.game.Game;
import forge.game.ability.AbilityFactory;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.card.CardLists;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.staticability.StaticAbility;
import forge.game.zone.ZoneType;

/** 
 * AbilityFactory for Creature Spells.
 *
 */
public class PermanentNoncreatureAi extends PermanentAi {

    // Improbable Alliance is judged here rather than in checkApiLogic. canPlay is reached only
    // from canPlayWithSubs: the owner's cast from hand (or from Wrenn's Resolve exile) and a
    // MayPlay thief, the path AI:RemoveDeck:All used to block. PermanentAi.doTriggerNoCost, which
    // canPlayFromEffectAI uses for Play effects (Nathan Drake's exile-and-cast), goes straight to
    // checkApiLogic; that path never read the hint, so it stays stock. The hook runs only after
    // the stock checks (restrictions, the main-2 wait, checkApiLogic, willPayCosts) approved.
    //
    // Misleading Signpost dropped AI:RemoveDeck:All. It has Flash, so the stock approval below
    // would cast it at almost every priority outside our own Main 1; its window (an end step
    // before our own turn, empty stack, payable by G2) is judged first, before super.canPlay and
    // before canPlaySa's canPayCost, so every decline draws nothing. Reached via
    // AiController.canPlaySa (the cast path and its other public callers); a Play-effect cast
    // (Nathan Drake's attack trigger) never comes here and keeps A's stock approval.
    //
    // Embercleave keeps AI:RemoveDeck:All; G3 readmits only its owner's hand cast in its own
    // declare-blockers step, payable by G2 against the attacker-reduced cost. That cast's value
    // floor (SpecialCardAi.Embercleave.considerCast) is judged here, before super.canPlay and
    // canPlaySa's canPayCost, so every decline draws nothing. The gate is the readmit's own key
    // (isOwnHandCast and inWindow, rule B3-2): outside the window every hint-ignoring canPlaySa
    // probe keeps the stock answer (skeptic A1), and a Play-effect theft (Silent-Blade Oni) goes
    // PermanentAi.doTriggerNoCost -> checkApiLogic, never here.
    @Override
    protected AiAbilityDecision canPlay(final Player ai, final SpellAbility sa) {
        if (sa.isSpell() && SpecialCardAi.MisleadingSignpost.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            final AiAbilityDecision window = SpecialCardAi.MisleadingSignpost.consider(ai, sa);
            if (!window.willingToPlay()) {
                return window;
            }
        }
        if (sa.isSpell() && SpecialCardAi.UssDefiantMirrorMigrant.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            // Dead-card batch 5, row 38: a save window or the end step before our turn, judged before super.canPlay and
            // canPlaySa's canPayCost, so a decline draws nothing
            final AiAbilityDecision window = SpecialCardAi.UssDefiantMirrorMigrant.considerCast(ai, sa);
            if (!window.willingToPlay()) {
                return window;
            }
        }
        if (SpecialCardAi.Embercleave.isOwnHandCast(ai, sa) && SpecialCardAi.Embercleave.inWindow(ai)) {
            final AiAbilityDecision cleave = SpecialCardAi.Embercleave.considerCast(ai, sa);
            if (!cleave.willingToPlay()) {
                return cleave;
            }
        }
        final AiAbilityDecision decision = super.canPlay(ai, sa);
        if (decision.willingToPlay() && sa.isSpell()
                && SpecialCardAi.ImprobableAlliance.NAME.equals(ComputerUtilAbility.getAbilitySourceName(sa))) {
            final AiAbilityDecision alliance = SpecialCardAi.ImprobableAlliance.considerCast(ai, sa);
            if (!alliance.willingToPlay()) {
                return alliance;
            }
        }
        return decision;
    }

    // Dead-card batch 6, row 9 (round 2): Turf War. Its gamble pays the side whose creatures connect first and most, so
    // its owner's paid cast is offered in our own Main 1, before our attack, while SpecialCardAi.TurfWar.gambleOpen holds
    // (our creatures at least twice as strong as each opponent's, one of them able to attack now for free) and real mana
    // pays it (G1, CommanderCastCeiling.affordable, called not edited). Everywhere else the inherited Main 2 wait answers,
    // as it did for every Main 1 evaluation in A; the window's reads draw nothing. A name compare first: inert for every
    // other card.
    @Override
    protected boolean checkPhaseRestrictions(final Player ai, final SpellAbility sa, final PhaseHandler ph) {
        if (SpecialCardAi.TurfWar.isOwnPaidCast(sa) && ph.is(PhaseType.MAIN1, ai)
                && SpecialCardAi.TurfWar.gambleOpen(ai) && SpecialCardAi.CommanderCastCeiling.affordable(ai, sa)) {
            return true;
        }
        return super.checkPhaseRestrictions(ai, sa, ph);
    }

    /**
     * The rest of the logic not covered by the canPlayAI template is defined
     * here
     */
    @Override
    protected AiAbilityDecision checkApiLogic(final Player ai, final SpellAbility sa) {
        AiAbilityDecision decision = super.checkApiLogic(ai, sa);
        if (!decision.willingToPlay()) {
            return decision;
        }

        final Card host = sa.getHostCard();
        final String sourceName = ComputerUtilAbility.getAbilitySourceName(sa);
        final Game game = ai.getGame();

        // Cursed Windbreaker / Killer's Mask (dead-card batch 3, rows 97 and 106; the shape also
        // matches Conductive Machete and Dissection Tools): AttachAi.chkDrawback's ManifestDread arm
        // lifts their enters-trigger veto, and this is the paid cast's RNG-free affordability
        // ceiling in front of it (G1; see SpecialCardAi.ManifestDreadEquipment), so a window that
        // cannot pay declines here, drawing nothing, as A's BadEtbEffects did, before canPlaySa's
        // canPayCost test payment rolls isManaSourceReserved. A Play-effect cast
        // (PermanentAi.doTriggerNoCost ends in this checkApiLogic) keeps the stock answer. Residual:
        // in A that path also met the ETB veto (canPlayFromEffectAI ends in saSideEffects), so a
        // paid Play that cannot pay (Nathan Drake's attack trigger: no WithoutManaCost) now reaches
        // PlayAi.chooseSingleCard's canPayCost and draws there before declining.
        if (sa.isSpell() && !sa.isCastFromPlayEffect() && SpecialCardAi.ManifestDreadEquipment.isShape(host)) {
            final AiAbilityDecision dread = SpecialCardAi.ManifestDreadEquipment.considerCast(ai, sa);
            if (!dread.willingToPlay()) {
                return dread;
            }
        }

        // Manascape Refractor keeps AI:RemoveDeck:All; the G3 dispatcher lets only its owner's hand
        // cast through, and that cast is judged here (reached in Main 2 only, PermanentAi:38).
        if (SpecialCardAi.ManascapeRefractor.isOwnHandCast(sa)) {
            return SpecialCardAi.ManascapeRefractor.consider(ai, sa);
        }

        // Springleaf Drum keeps AI:RemoveDeck:All; G3 lets only its owner's hand cast through, and
        // that cast is judged here (own Main 2 in practice, PermanentAi:54). The gate is the
        // readmit's own key (rule B3-2): a Play-effect cast, a thief's and every other host keep
        // the stock answer.
        if (SpecialCardAi.SpringleafDrum.isOwnHandCast(ai, sa)) {
            return SpecialCardAi.SpringleafDrum.consider(ai, sa);
        }

        // Copy Enchantment keeps AI:RemoveDeck:All; G3 lets only its owner's hand cast through, and
        // that cast is judged here (own Main 2 in practice, PermanentAi:54). The gate is the
        // readmit's own key (rule B3-2): a Play-effect cast (Call Forth the Tempest's cascade,
        // Nathan Drake's attack trigger), a thief's and every other host keep the stock answer
        // they had while the hint filtered only the main list.
        if (SpecialCardAi.CopyEnchantment.isOwnHandCast(ai, sa)) {
            return SpecialCardAi.CopyEnchantment.considerCast(ai, sa);
        }

        // Sunbird Standard keeps AI:RemoveDeck:All (its Craft is what the hint guards); G3 lets only
        // its owner's hand cast through, and that cast is judged here (own Main 2 in practice,
        // PermanentAi:54). The gate is the readmit's own key (rule B3-2): a Play-effect cast, a
        // thief's and every other host keep the stock answer.
        if (SpecialCardAi.SunbirdStandard.isOwnHandCast(ai, sa)) {
            return SpecialCardAi.SunbirdStandard.consider(ai, sa);
        }

        // Static Orb keeps AI:RemoveDeck:All; G3 lets only its own hand cast through, and that cast
        // is judged here (own Main 2, or Main 1 via castPermanentInMain1, PermanentAi:54). The gate
        // is the readmit's own key (rule B3-2): a Play-effect cast (Fevered Suspicion), an exile
        // MayPlay (Gonti, Dream-Thief's Bandana) and every other host keep the stock answer.
        if (SpecialCardAi.StaticOrb.isOwnHandCast(sa)) {
            return SpecialCardAi.StaticOrb.consider(ai, sa);
        }

        // Sylvan Library (dead-card batch 4, row 28, part 28A) keeps AI:RemoveDeck:All; G3 lets only its
        // owner's hand cast through, and that cast is judged here (own Main 2, or Main 1 when
        // castPermanentInMain1 says so: PermanentAi.checkPhaseRestrictions). The gate is the readmit's
        // own key (rule B3-2): a Play-effect cast, a copy, an exile MayPlay thief and every other host
        // keep the stock answer.
        if (SpecialCardAi.SylvanLibrary.isOwnHandCast(ai, sa)) {
            return SpecialCardAi.SylvanLibrary.considerCast(ai, sa);
        }

        // Clock of Omens (dead-card batch 4, row 45, part 45A) keeps AI:RemoveDeck:All; G3 lets its owner's own hand
        // cast through, and that cast is judged here (own Main 2 in practice, PermanentAi.checkPhaseRestrictions):
        // only while its Treasure engine is live, no opposing token punisher or artifact lock is out, and honest mana
        // pays it. The gate is the readmit's own key (rule B3-2): a Play-effect cast (Plargg and Nassari's free cast,
        // Nathan Drake), a thief's and every other host keep the stock answer. Every decline draws nothing.
        if (SpecialCardAi.ClockOfOmens.isOwnHandCast(ai, sa)) {
            return SpecialCardAi.ClockOfOmens.considerCast(ai, sa);
        }

        // Eye of Doom (dead-card batch 4, row 55, part 55P3) keeps AI:RemoveDeck:All; G3 lets its owner's own hand cast
        // through, and that cast is judged here (own Main 2, PermanentAi.checkPhaseRestrictions), RNG-free, before
        // canPlaySa's canPayCost test payment: only when honest mana pays it and the doom counters each player is
        // predicted to place, plus those already out, would destroy at least 200 of the opponents' and 200 more than
        // ours. The gate is the readmit's own key (rule B3-2): a Play-effect cast (Guff Rewrites History's free cast,
        // Nathan Drake, Krang & Shredder; PermanentAi.doTriggerNoCost ends in this checkApiLogic), a MayPlay thief's
        // (still filtered) and every other host keep the stock answer.
        if (SpecialCardAi.EyeOfDoom.isOwnHandCast(ai, sa)) {
            return SpecialCardAi.EyeOfDoom.considerCast(ai, sa);
        }

        // Lavabrink Floodgates dropped AI:RemoveDeck:All. Its own cast is judged here, after the
        // stock approval (own Main 2 in practice, PermanentAi.checkPhaseRestrictions); a Play-effect
        // cast (Etali's free cast, Nathan Drake's attack trigger) keeps the stock answer, as in A.
        if (SpecialCardAi.LavabrinkFloodgates.NAME.equals(host.getName()) && sa.isSpell()
                && !sa.isCastFromPlayEffect()) {
            return SpecialCardAi.LavabrinkFloodgates.consider(ai, sa);
        }

        // Act of Authority dropped AI:RemoveDeck:All. Its ETB exile is optional, so checkETBEffects
        // skips it (AiController:326) and the stock approval above would cast it into an empty
        // board: cast only when the ETB will exile a worthy opposing card, judged RNG-free. A
        // thief's Play-effect cast (PermanentAi.doTriggerNoCost) is judged by the same floor.
        if (SpecialCardAi.ActOfAuthority.NAME.equals(sourceName)) {
            return SpecialCardAi.ActOfAuthority.considerCast(ai, sa);
        }

        // Carpet of Flowers dropped AI:RemoveDeck:All. A paid cast (hand, or Yasmin Khan's / The
        // Flux's may-play from exile) only against Islands its trigger can count; a free cascade
        // cast (isCastFromPlayEffect) keeps the stock WillPlay, as in A (SpecialCardAi.CascadeShell
        // counts on it). Draws no random numbers.
        if (SpecialCardAi.CarpetOfFlowers.NAME.equals(sourceName) && !sa.isCastFromPlayEffect()) {
            return SpecialCardAi.CarpetOfFlowers.considerCast(ai, sa);
        }

        // Acorn Catapult dropped AI:RemoveDeck:All. A paid cast (from hand, or a MayPlay thief's) is
        // screened for affordability here, drawing no random numbers, before canPlaySa's LKI copy and
        // canPayCost, whose test payment rolls isManaSourceReserved. The isCastFromPlayEffect guard is
        // load-bearing: PermanentAi.doTriggerNoCost ends in this checkApiLogic, and in A Nathan
        // Drake's attack-trigger cast (PlayAi.chooseSingleCard -> canPlayFromEffectAI, :210) took the
        // stock WillPlay and then rolled ComputerUtilCost.canPayCost (PlayAi:214) even when it could
        // not pay; screening that path would decline before the roll and desync those games, so it
        // stays stock.
        if (SpecialCardAi.AcornCatapult.NAME.equals(sourceName) && !sa.isCastFromPlayEffect()) {
            final AiAbilityDecision cast = SpecialCardAi.AcornCatapult.considerCast(ai, sa);
            if (!cast.willingToPlay()) {
                return cast;
            }
        }

        // Netherborn Altar dropped AI:RemoveDeck:All. Behind the stock approval it would be cast as a
        // blank in any Main 2: paid casts (from hand, or a MayPlay thief's) only once a commander of
        // ours has been taxed, at a life that can pay one activation, into a window real mana can
        // pay for. Every decline draws no random numbers and returns before canPlaySa's canPayCost
        // test payment. A Play-effect cast (Nathan Drake's attack trigger casts it from our
        // library; PermanentAi.doTriggerNoCost ends in this checkApiLogic) keeps the stock answer
        // it had while the hint was on the card: the hint never applied there.
        if (SpecialCardAi.NetherbornAltar.NAME.equals(sourceName) && !sa.isCastFromPlayEffect()) {
            final AiAbilityDecision cast = SpecialCardAi.NetherbornAltar.considerCast(ai, sa);
            if (!cast.willingToPlay()) {
                return cast;
            }
        }

        // Manifold Key dropped AI:RemoveDeck:All. Behind the stock approval its {1} was paid with
        // whatever Main 2 had left, and the stock payer reaches a sacrifice source last but does
        // reach it (Phyrexian Altar sacrificed a Hullbreaker Horror for it): paid casts (from hand,
        // or a MayPlay thief's) only when untapped sources whose mana spends nothing they cannot
        // use again (no sacrifice, no mana) cover the cost. Every decline draws no random numbers
        // and returns before canPlaySa's canPayCost test payment. A Play-effect cast (Nathan
        // Drake's attack trigger, Call Forth the Tempest's cascade; PermanentAi.doTriggerNoCost
        // ends in this checkApiLogic) keeps the stock answer it had while the hint was on the
        // card: the hint never applied there.
        if (sa.isSpell() && SpecialCardAi.ManifoldKey.NAME.equals(sourceName) && !sa.isCastFromPlayEffect()) {
            final AiAbilityDecision cast = SpecialCardAi.ManifoldKey.considerCast(ai, sa);
            if (!cast.willingToPlay()) {
                return cast;
            }
        }

        // Night Soil dropped AI:RemoveDeck:All. Behind the stock approval it would be cast as a
        // do-nothing {G}{G} in any Main 2: cast only while some graveyard holds a pair its
        // activation would pay with right now (the chooser its activation and AiCostDecision
        // use). A paid cast (from hand, or a MayPlay thief's) is screened by G2 first; a
        // Play-effect cast (Nathan Drake's attack trigger) meets the pair floor alone, judged for
        // the thief. Every decline draws no random numbers.
        if (sa.isSpell() && SpecialCardAi.NightSoil.NAME.equals(sourceName)) {
            final AiAbilityDecision soil = SpecialCardAi.NightSoil.considerCast(ai, sa);
            if (!soil.willingToPlay()) {
                return soil;
            }
        }

        // Gideon, Champion of Justice dropped AI:RemoveDeck:All. Its own cast is judged here, after
        // the stock approval (Main 2 unless castPermanentInMain1): only into a window real mana can
        // pay for, so a decline draws no random numbers and returns before canPlaySa's canPayCost
        // test payment. A Play-effect cast (Nathan Drake's attack trigger, Rashmi and Ragavan's
        // free cast; PermanentAi.doTriggerNoCost ends in this checkApiLogic) keeps the stock answer
        // it had while the hint was on the card: the hint never applied there.
        if (sa.isSpell() && !sa.isCastFromPlayEffect()
                && SpecialCardAi.GideonChampionOfJustice.NAME.equals(host.getName())) {
            return SpecialCardAi.GideonChampionOfJustice.considerCast(ai, sa);
        }

        // Crown of Doom dropped AI:RemoveDeck:All. Behind the stock approval it would be cast in
        // any Main 2 with three mana open, whether or not its {2} pass could follow this turn, and
        // a Crown kept through an opponent's turn pumps their attackers at us and at Teferi. The
        // owner's cast is judged here (our turn, a targetable non-owner opponent, untapped mana
        // for the cast AND the pass, an attacker of ours that can reach that opponent), drawing no
        // random numbers, before canPlaySa's canPayCost test payment. Owner only: a Play-effect
        // theft (Nathan Drake's attack trigger; PermanentAi.doTriggerNoCost ends in this
        // checkApiLogic) keeps the stock WillPlay it always had, since the hint never filtered
        // that path.
        if (SpecialCardAi.CrownOfDoom.NAME.equals(sourceName) && ai.equals(host.getOwner())) {
            return SpecialCardAi.CrownOfDoom.considerCast(ai, sa);
        }

        // Ion Storm dropped AI:RemoveDeck:All. Behind the stock approval it would be cast with no
        // floor into a board that cannot fuel it: cast only when a creature of ours can spare a
        // +1/+1 counter to its activation, no Ion Storm of ours is out, and G2's honest count pays
        // the cost with a red source, drawing no random numbers, before canPlaySa's canPayCost
        // test payment. The owner's cast from hand only: a thief's Play-effect cast (Nathan
        // Drake's attack trigger from exile, a Silent-Blade Oni from its owner's hand;
        // PermanentAi.doTriggerNoCost ends in this checkApiLogic) keeps the stock answer it had
        // while the hint was on the card, since the hint never filtered that path.
        if (SpecialCardAi.IonStorm.NAME.equals(sourceName) && host.isInZone(ZoneType.Hand)
                && ai.equals(host.getOwner())) {
            return SpecialCardAi.IonStorm.considerCast(ai, sa);
        }

        // Phyrexian Processor dropped AI:RemoveDeck:All. Behind the stock approval it would be cast
        // in any Main 2 as a 4-mana blank (its ETB paid 0 life; StoreSVarAi now chooses that X): a
        // paid cast (from hand, or a MayPlay thief's) only when the life its ETB will pay makes at
        // least a 4/4 Minion above the floor, from real mana (G2). Every decline draws no random
        // numbers and returns before canPlaySa's canPayCost test payment. A Play-effect cast (Nathan
        // Drake's attack trigger; PermanentAi.doTriggerNoCost ends in this checkApiLogic) keeps the
        // stock answer it had while the hint was on the card: the hint never applied there.
        if (sa.isSpell() && !sa.isCastFromPlayEffect()
                && SpecialCardAi.PhyrexianProcessor.NAME.equals(sourceName)) {
            return SpecialCardAi.PhyrexianProcessor.considerCast(ai, sa);
        }

        if (hatesActivatedAbilitiesNobodyUses(ai, host)) {
            return new AiAbilityDecision(0, AiPlayDecision.DoesntImpactGame); // Stony Silence against no artifact ability (#6105)
        }

        // Check for valid targets before casting
        if (host.hasSVar("OblivionRing")) {
            // TODO: only the "may" case wouldn't fail checkETBEffects - replace with NeedsToPlay SVar?
            SpellAbility effectExile = AbilityFactory.getAbility(host.getSVar("TrigExile"), host);
            final ZoneType origin = ZoneType.listValueOf(effectExile.getParamOrDefault("Origin", "Battlefield")).get(0);
            effectExile.setActivatingPlayer(ai);
            CardCollection targets = CardLists.getTargetableCards(game.getCardsIn(origin), effectExile);
            if (sourceName.equals("Suspension Field")
                    || sourceName.equals("Detention Sphere")) {
                // existing "exile until leaves" enchantments only target opponent's permanents
                targets = CardLists.filterControlledBy(targets, ai.getOpponents());
            }
            if (targets.isEmpty()) {
                return new AiAbilityDecision(0, AiPlayDecision.TargetingFailed);
            }
        }
        return decision;
    }

    /**
     * A permanent whose only job is to stop or tax activated abilities (Stony Silence, Suppression Field) when no
     * opposing permanent it reaches has one that is not a mana ability.
     */
    private static boolean hatesActivatedAbilitiesNobodyUses(final Player ai, final Card host) {
        boolean hates = false;
        for (final StaticAbility st : host.getStaticAbilities()) {
            final String mode = st.getParamOrDefault("Mode", "");
            final boolean stops = "CantBeActivated".equals(mode) && st.getParamOrDefault("ValidSA", "").startsWith("Activated");
            final boolean taxes = "RaiseCost".equals(mode) && st.getParamOrDefault("ValidSpell", "").startsWith("Activated");
            if (!stops && !taxes) {
                continue;
            }
            final String valid = st.getParamOrDefault("ValidCard", "Card");
            if (valid.contains("NamedCard")) {
                continue; // Pithing Needle and friends: the name is only chosen as it enters (see PithingNeedle logic)
            }
            hates = true;
            for (final Card c : ai.getOpponents().getCardsIn(ZoneType.Battlefield)) {
                if (!c.isValid(valid.split(","), host.getController(), host, st)) { // a list (Artifact,Creature): any part
                    continue;
                }
                for (final SpellAbility ab : c.getSpellAbilities()) {
                    if (ab.isActivatedAbility() && !ab.isManaAbility()) {
                        return false;
                    }
                }
            }
        }
        return hates;
    }
}
