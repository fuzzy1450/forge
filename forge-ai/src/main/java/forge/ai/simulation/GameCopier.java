package forge.ai.simulation;

import com.google.common.collect.*;
import forge.LobbyPlayer;
import forge.ai.AIOption;
import forge.ai.LobbyPlayerAi;
import forge.card.CardRarity;
import forge.card.CardRules;
import forge.card.CardType;
import forge.card.CardStateName;
import forge.game.*;
import forge.game.ability.effects.DetachedCardEffect;
import forge.game.card.*;
import forge.game.card.token.TokenInfo;
import forge.game.combat.Combat;
import forge.game.keyword.Keyword;
import forge.game.keyword.KeywordInterface;
import forge.game.keyword.KeywordsChange;
import forge.game.mana.Mana;
import forge.game.phase.PhaseHandler;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.player.RegisteredPlayer;
import forge.game.spellability.AbilityManaPart;
import forge.game.spellability.SpellAbility;
import forge.game.spellability.SpellAbilityStackInstance;
import forge.game.staticability.StaticAbility;
import forge.game.trigger.Trigger;
import forge.game.trigger.TriggerType;
import forge.game.zone.PlayerZoneBattlefield;
import forge.game.zone.ZoneType;
import forge.item.PaperCard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

public class GameCopier {
    private static final ZoneType[] ZONES = new ZoneType[] {
        ZoneType.Battlefield,
        ZoneType.Hand,
        ZoneType.Graveyard,
        ZoneType.Library,
        ZoneType.Exile,
        ZoneType.Stack,
        ZoneType.Command,
    };

    private Game origGame;
    private BiMap<Player, Player> playerMap = HashBiMap.create();
    private BiMap<Card, Card> cardMap = HashBiMap.create();
    private CopiedGameObjectMap gameObjectMap;
    private GameSnapshot snapshot = null;
    /** Copy the spells on the stack too (see {@link GameSimulator#COPY_STACK}); decided per copier. */
    private boolean copyStack = GameSimulator.COPY_STACK;
    private final Map<SpellAbility, SpellAbility> stackMap = new HashMap<>();

    public GameCopier(Game origGame) {
        this.origGame = origGame;
        if (origGame.EXPERIMENTAL_RESTORE_SNAPSHOT) {
            this.snapshot = new GameSnapshot(origGame);
        }
    }

    /** Makes {@link #makeCopy} copy the spells on the stack, so that a decision with a spell on the stack can be simulated. */
    public GameCopier withStack(final boolean copy) {
        this.copyStack = copy;
        return this;
    }

    public Game getOriginalGame() {
        return origGame;
    }

    /**
     * Cuts every link to the game this copy was made from (and the maps between the two). Only the copied game stays
     * alive. For search nodes that are kept for a long time; after this {@link #find} and {@link #reverseFind} find
     * nothing, and {@link #makeCopy} must not be called again.
     */
    public void release() {
        if (gameObjectMap != null) {
            releasedGame = gameObjectMap.getGame();
        }
        origGame = null;
        playerMap = HashBiMap.create();
        cardMap = HashBiMap.create();
        stackMap.clear();
        gameObjectMap = null;
        snapshot = null;
    }

    private Game releasedGame;

    public Game getCopiedGame() {
        return gameObjectMap != null ? gameObjectMap.getGame() : releasedGame;
    }

    public Game makeCopy() {
        return makeCopy(null, null);
    }
    public Game makeCopy(PhaseType advanceToPhase, Player aiPlayer) {
        if (origGame.EXPERIMENTAL_RESTORE_SNAPSHOT) {
            // How do we advance to phase when using restores?
            return snapshot.makeCopy();
        }

        List<RegisteredPlayer> origPlayers = origGame.getMatch().getPlayers();
        List<RegisteredPlayer> newPlayers = new ArrayList<>();
        for (RegisteredPlayer p : origPlayers) {
            newPlayers.add(clonePlayer(p));
        }

        GameRules currentRules = origGame.getRules();
        Match newMatch = new Match(currentRules, newPlayers, origGame.getView().getTitle());
        Game newGame = new Game(newPlayers, currentRules, newMatch);
        newGame.markAsSimulationCopy();
        newGame.setNoGUIUser();
        // the copy's cards get copies of the original's static abilities (see Game#mayHaveStaticAbilityMode)
        newGame.inheritStaticAbilityModes(origGame);
        newGame.dangerouslySetTimestamp(origGame.getTimestamp());

        for (int i = 0; i < origGame.getPlayers().size(); i++) {
            Player origPlayer = origGame.getPlayers().get(i);
            Player newPlayer = newGame.getPlayer(origPlayer.getId());
            newPlayer.setTeam(origPlayer.getTeam());
            newPlayer.setStartingLife(origPlayer.getStartingLife()); // sets the life total too
            newPlayer.setLife(origPlayer.getLife(), null);
            newPlayer.setLifeLostLastTurn(origPlayer.getLifeLostLastTurn());
            newPlayer.setLifeLostThisTurn(origPlayer.getLifeLostThisTurn());
            newPlayer.setLifeGainedThisTurn(origPlayer.getLifeGainedThisTurn());
            newPlayer.setLifeGainedTimesThisTurn(origPlayer.getLifeGainedTimesThisTurn());
            newPlayer.setCommitedCrimeThisTurn(origPlayer.getCommittedCrimeThisTurn());
            newPlayer.setDilemmasFacedThisTurn(origPlayer.getDilemmasFacedThisTurn());
            newPlayer.setLifeStartedThisTurnWith(origPlayer.getLifeStartedThisTurnWith());
            newPlayer.setDamageReceivedThisTurn(origPlayer.getDamageReceivedThisTurn());
            newPlayer.setLandsPlayedThisTurn(origPlayer.getLandsPlayedThisTurn());
            // LinkedHashMultiset: keep the source's deterministic counter order in the copy
            // (CounterType hashes by identity, so HashMultiset would rescramble it per JVM run).
            newPlayer.setCounters(LinkedHashMultiset.create(origPlayer.getCounters()));
            newPlayer.setSpeed(origPlayer.getSpeed());
            // Blessing state travels with the copied command-zone effect card
            // (wired via copyEffectCardsToSnapshot below); calling setBlessing
            // here would create a second effect card the zone copy duplicates.
            newPlayer.setDescended(origPlayer.getDescended());
            newPlayer.setLibrarySearched(origPlayer.getLibrarySearched());
            newPlayer.setSpellsCastLastTurn(origPlayer.getSpellsCastLastTurn());
            for (int j = 0; j < origPlayer.getSpellsCastThisTurn(); j++) {
                newPlayer.addSpellCastThisTurn();
            }
            newPlayer.setMaxHandSize(origPlayer.getMaxHandSize());
            newPlayer.setUnlimitedHandSize(origPlayer.isUnlimitedHandSize());
            newPlayer.setCrankCounter(origPlayer.getCrankCounter());
            // TODO creatureAttackedThisTurn
            // The floating mana, as records of the copy's player: a refund gives a record back to its own player's
            // pool (ManaRefundService groups the paying mana by Mana.getPlayer), so with the original's records a
            // cast rolled back in the copy, or a mana ability undone with it, put the mana in the original's pool.
            // The source and the mana ability stay the original's, as before, except a mana ability with a spend
            // rider: the copy's record gets one without the rider (withoutRider), which would otherwise act on the
            // real game (RolloutWroteRealGame, game 3923879).
            for (Mana m : origPlayer.getManaPool()) {
                newPlayer.getManaPool().addManaNoEvent(new Mana(m.getColor(), m.getSourceCard(),
                        withoutRider(m.getManaAbility()), newPlayer));
            }
            playerMap.put(origPlayer, newPlayer);
        }
        // the new game is made from all the match's players, a player who left the game included
        for (Player origPlayer : origGame.getLostPlayers()) {
            Player newPlayer = newGame.getPlayer(origPlayer.getId());
            newPlayer.getStats().setOutcome(origPlayer.getOutcome());
            newGame.markPlayerAsLeft(newPlayer);
            playerMap.put(origPlayer, newPlayer);
        }

        PhaseHandler origPhaseHandler = origGame.getPhaseHandler();
        Player newPlayerTurn = playerMap.get(origPhaseHandler.getPlayerTurn());
        newGame.getPhaseHandler().devModeSet(origPhaseHandler.getPhase(), newPlayerTurn, origPhaseHandler.getTurn());
        if (ArrivalProbe.watching()) {
            ArrivalProbe.copyMade(newGame, origPhaseHandler.getTurn()); // print-only, before any card is added
        }
        newGame.getTriggerHandler().suppressMode(TriggerType.ChangesZone);
        for (Player p : newGame.getPlayers()) {
            ((PlayerZoneBattlefield) p.getZone(ZoneType.Battlefield)).setTriggers(false);
        }

        copyGameState(newGame, aiPlayer);
        // Zone.add counted a descend for each permanent card copyGameState put in a graveyard, as if each had just been put
        // there: each copy player takes the original's count back.
        for (Player origPlayer : origGame.getPlayers()) {
            final Player copyPlayer = playerMap.get(origPlayer);
            final int oldCopierCount = copyPlayer.getDescended();
            copyPlayer.setDescended(origPlayer.getDescended());
            if (ArrivalProbe.watching()) {
                ArrivalProbe.descendCopied(copyPlayer, origPlayer, oldCopierCount, origPlayer.getDescended());
            }
            // setLife counted a life total above the starting life as a gain, for the player's whole team
            copyPlayer.addLifeGainedByTeamThisTurn(origPlayer.getLifeGainedByTeamThisTurn() - copyPlayer.getLifeGainedByTeamThisTurn());
        }
        final IEntityMap lenient = lenientMap(newGame);

        for (Player origPlayer : origGame.getPlayers()) {
            Player newPlayer = playerMap.get(origPlayer);
            // a commander whose owner left the game ceased to exist, but the damage it dealt is still recorded
            origPlayer.copyCommandersToSnapshot(newPlayer, c -> (Card) lenient.map(c));
            origPlayer.copyKnownTopCardToSnapshot(newPlayer, gameObjectMap::map);
            origPlayer.copyEffectCardsToSnapshot(newPlayer, gameObjectMap::map);
            ((PlayerZoneBattlefield) newPlayer.getZone(ZoneType.Battlefield)).setTriggers(true);
        }
        newGame.getTriggerHandler().clearSuppression(TriggerType.ChangesZone);

        for (Map.Entry<Card, Card> entry : cardMap.entrySet()) {
            Card origCard = entry.getKey();
            Card c = entry.getValue();
            if (origCard.hasRemembered()) {
                for (Object o : origCard.getRemembered()) {
                    if (o instanceof GameObject) {
                        // Sometimes, a spell can "remember" a token card that's not in any zone
                        // (and thus wouldn't have been copied) - for example Swords to Plowshares
                        // remembering its target for LKI. Skip these to not crash in find().
                        if (o instanceof Card && ((Card)o).getZone() == null) {
                           continue;
                        }
                        // The same for an ability (a spell remembering itself or the ability that created it): the copy of
                        // the stack is only made below, so there is nothing to map it to yet.
                        if (o instanceof SpellAbility) {
                            continue;
                        }
                        c.addRemembered(find((GameObject) o));
                    } else {
                        System.err.println(c + " Remembered: " + o + "/" + o.getClass());
                        c.addRemembered(o);
                    }
                }
            }
            for (SpellAbility sa : ofAllStates(c, CardState::getSpellAbilities)) {
                Player activatingPlayer = sa.getActivatingPlayer();
                if (activatingPlayer != null && activatingPlayer.getGame() != newGame) {
                    sa.setActivatingPlayer(gameObjectMap.map(activatingPlayer));
                }
                // The abilities of a token or a Clone are copied from the originals, targets included, and those are
                // objects of the original game: resolving with one of them changes the real game.
                resetChoices(sa);
            }
            for (Trigger trigger : c.getTriggers()) {
                // and so was the ability a trigger holds, which the AI may have aimed
                if (trigger.getOverridingAbility() != null) {
                    resetChoices(trigger.getOverridingAbility());
                }
            }
        }

        // Undo effects first before calculating them below, to avoid them applying twice.
        // The effects hold the card they came from as it was when the state was last checked, and GameAction checks
        // with the copies a zone change made ("TODO filter out old copies from zone change"): such a source is a
        // different object than the card in the zone, with the same id. Find it by id too, and skip an effect whose
        // card is no longer in the game at all, there is nothing to undo for it in the copy.
        for (StaticEffect effect : origGame.getStaticEffects().getEffects()) {
            if (lenient.map(effect.getSource()) != null) {
                effect.removeMapped(lenient);
            }
        }

        if (origPhaseHandler.getCombat() != null) {
            newGame.getPhaseHandler().setCombat(new Combat(origPhaseHandler.getCombat(), gameObjectMap));
        }

        newGame.getAction().checkStateEffects(true); //ensure state based effects and triggers are updated
        // only now does the copy have the abilities that static abilities grant
        for (Map.Entry<Card, Card> entry : cardMap.entrySet()) {
            copyActivations(entry.getKey(), entry.getValue());
        }
        SicknessProbe.afterCopy(origGame, cardMap::get); // print-only, off unless -Dflatmc.sicknessprobe is set
        keepHasteTheCopyLost();
        newGame.getTriggerHandler().resetActiveTriggers();

        // The combat was copied while continuous effects were still undone, so a card that is not a creature right now
        // (a god without devotion) was listed as a possible attacker. Rebuild the constraints now they are applied.
        if (newGame.getPhaseHandler().getCombat() != null) {
            newGame.getPhaseHandler().getCombat().refreshAttackConstraints();
        }

        if (copyStack)
            copyStack(origGame, newGame, gameObjectMap);

        // TODO update thisTurnCast

        if (advanceToPhase != null) {
            newGame.getPhaseHandler().devAdvanceToPhase(advanceToPhase, () -> GameSimulator.resolveStack(newGame, aiPlayer.getWeakestOpponent()));
        }

        return newGame;
    }

    /**
     * Clears what an ability was aimed at and chose in the original game: the targets of the ability, of its
     * sub-abilities and of its other abilities (the modes of a modal ability among them), and the modes chosen for it,
     * which are the original card's. An ability that does not target has none: its list is the original's own, and is
     * left alone.
     */
    private static void resetChoices(final SpellAbility sa) {
        for (SpellAbility part = sa; part != null; part = part.getSubAbility()) {
            if (part.usesTargeting()) {
                part.resetTargets();
            }
            part.setChosenList(null);
            for (final SpellAbility other : part.getAdditionalAbilities().values()) {
                resetChoices(other);
            }
            for (final List<? extends SpellAbility> modes : part.getAdditionalAbilityLists().values()) {
                for (final SpellAbility mode : modes) {
                    resetChoices(mode);
                }
            }
        }
    }

    /**
     * Copies how often each ability of a card was used this turn and this game, and how often it resolved this turn, on
     * the faces that are not up as well. Without the counts, what works only once each turn would work again in every copy.
     */
    private void copyActivations(Card origCard, Card newCard) {
        if (origCard.getAbilityActivatedThisTurn().isEmpty() && origCard.getAbilityActivatedThisGame().isEmpty()
                && origCard.getAbilityResolvedThisTurn().isEmpty()) {
            return;
        }
        List<SpellAbility> newAbilities = Lists.newArrayList(ofAllStates(newCard, CardState::getSpellAbilities));
        for (SpellAbility origSa : ofAllStates(origCard, CardState::getSpellAbilities)) {
            copyActivations(origCard, origSa, newCard, takeCounterpart(origSa, newAbilities));
        }
        List<Trigger> newTriggers = Lists.newArrayList(ofAllStates(newCard, CardState::getTriggers));
        for (Trigger origTrigger : ofAllStates(origCard, CardState::getTriggers)) {
            Trigger newTrigger = takeCounterpart(origTrigger, newTriggers);
            if (newTrigger != null) {
                // a trigger's uses are counted for its overriding ability
                copyActivations(origCard, origTrigger.getOverridingAbility(), newCard, newTrigger.getOverridingAbility());
            }
        }
    }

    private void copyActivations(Card origCard, SpellAbility origSa, Card newCard, SpellAbility newSa) {
        if (origSa == null || newSa == null) {
            return;
        }
        copyActivators(origCard.getAbilityActivatedThisTurn(), origSa, newCard.getAbilityActivatedThisTurn(), newSa);
        copyActivators(origCard.getAbilityActivatedThisGame(), origSa, newCard.getAbilityActivatedThisGame(), newSa);
        copyActivators(origCard.getAbilityResolvedThisTurn(), origSa, newCard.getAbilityResolvedThisTurn(), newSa);
    }

    private void copyActivators(ActivationTable origTable, SpellAbility origSa, ActivationTable newTable, SpellAbility newSa) {
        Multiset<Player> origActivators = origTable.getActivators(origSa);
        if (origActivators.isEmpty()) {
            return;
        }
        Multiset<Player> newActivators = HashMultiset.create();
        for (Multiset.Entry<Player> e : origActivators.entrySet()) {
            // most triggers have no activating player: null stays null
            newActivators.add(playerMap.get(e.getElement()), e.getCount());
        }
        newTable.setActivators(newSa, newActivators);
    }

    /**
     * Takes the first ability or trigger that comes from the same script line off the list. Asked in the original card's
     * order, this keeps apart what reads alike (Necrotic Ooze with two copies of one card in the graveyards).
     */
    private static <T extends CardTraitBase> T takeCounterpart(T orig, List<T> candidates) {
        for (T candidate : candidates) {
            if (candidate.getOriginalMapParams().equals(orig.getOriginalMapParams())) {
                candidates.remove(candidate);
                return candidate;
            }
        }
        return null;
    }

    private void copyStack(Game origGame, Game newGame, IEntityMap map) {
        // The stack is listed from the top; copy it from the bottom up, because a spell that targets another spell
        // (a counterspell) can only be pointed at the copy of that spell once the copy exists.
        final List<SpellAbilityStackInstance> entries = new ArrayList<>();
        for (SpellAbilityStackInstance origEntry : origGame.getStack()) {
            entries.add(origEntry);
        }
        Collections.reverse(entries);
        for (SpellAbilityStackInstance origEntry : entries) {
            SpellAbility origSa = origEntry.getSpellAbility();
            Card origHostCard = origSa.getHostCard();
            Card newCard = map.map(origHostCard);
            SpellAbility newSa = null;
            if (origSa.isSpell()) {
                newSa = findSAInCard(origSa, newCard);
            }
            if (newSa != null) {
                newSa.setActivatingPlayer(map.map(origSa.getActivatingPlayer()));
                try {
                    SpellAbilityChoiceCopier.copyTargets(origSa, newSa, map::map);
                } catch (final RuntimeException e) {
                    // a target that is not in the copy (it left the game meanwhile): leave this entry out rather
                    // than lose the whole copy
                    clearTargets(newSa);
                    continue;
                }
                newGame.getStack().add(newSa);
                stackMap.put(origSa, newSa);
            }
        } 
    }

    /**
     * The abilities or the triggers of every state of a card, each once: first of the state that is up, then of the other
     * faces and of those under or over a copy effect. A card and its copy have them in the same order, for takeCounterpart.
     * Unlike Card.getAllSpellAbilities this avoids Card.getState, which gives a card that is a copy any face it lacks.
     */
    private static <T> Iterable<T> ofAllStates(final Card c, final Function<CardState, Iterable<T>> traits) {
        // Nearly every card has a single state, and copying is a hot path, so that case collects nothing twice.
        if (c.getCloneStates().isEmpty() && c.getStates().size() == 1 && c.getCurrentStateName() == CardStateName.Original) {
            return traits.apply(c.getCurrentState());
        }
        final Set<CardState> states = Sets.newLinkedHashSet();
        states.add(c.getCurrentState());
        for (final CardStateName name : c.getStates()) {
            states.add(c.getOriginalState(name));
        }
        for (final CardCloneStates clone : c.getCloneStates().values()) {
            states.addAll(clone.values());
        }
        final List<T> result = new ArrayList<>();
        // by identity: equality goes by id, which last known information copies share
        final Set<T> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (final CardState state : states) {
            for (final T trait : traits.apply(state)) {
                if (seen.add(trait)) {
                    result.add(trait);
                }
            }
        }
        return result;
    }

    /** Drops the targets of an ability, of its sub-abilities and of its modes. */
    private static void clearTargets(final SpellAbility sa) {
        if (sa == null) {
            return;
        }
        if (sa.usesTargeting()) {
            sa.resetTargets();
        }
        clearTargets(sa.getSubAbility());
        sa.getAdditionalAbilities().values().forEach(GameCopier::clearTargets);
        sa.getAdditionalAbilityLists().values().forEach(list -> list.forEach(GameCopier::clearTargets));
    }

    private RegisteredPlayer clonePlayer(RegisteredPlayer p) {
        RegisteredPlayer clone = new RegisteredPlayer(p.getDeck());
        LobbyPlayer lp = p.getPlayer();
        if (!(lp instanceof LobbyPlayerAi)) {
            // TODO should probably also override them if they're normal AI
            lp = new LobbyPlayerAi(p.getPlayer().getName(), Sets.newHashSet(AIOption.USE_FULL_SIMULATION));
        }
        clone.setPlayer(lp);
        return clone;
    }

    /**
     * The copies of cards of the original game, in their order, for a list a copied card keeps: one the copy does not
     * hold (a token that has left the game) is left out. Asked once every zone has been copied, since a card can be
     * copied before the cards in its lists.
     */
    private CardCollection copiesOf(final Iterable<Card> cards) {
        final CardCollection copies = new CardCollection();
        for (final Card c : cards) {
            final Card copy = cardMap.get(c);
            if (copy != null) {
                copies.add(copy);
            }
        }
        return copies;
    }

    private void copyGameState(Game newGame, Player aiPlayer) {
        // Copied cards keep their original ids (id order is AI-visible via
        // Card.compareTo and id-keyed collections; renumbering makes forked
        // games deterministically diverge from the mainline). Sync the fresh-id
        // counters first so ids created during or after the copy cannot collide.
        newGame.dangerouslySyncCardIdCounters(origGame);
        newGame.EXPERIMENTAL_RESTORE_SNAPSHOT = origGame.EXPERIMENTAL_RESTORE_SNAPSHOT;
        newGame.AI_TIMEOUT = origGame.AI_TIMEOUT;
        newGame.AI_CAN_USE_TIMEOUT = origGame.AI_CAN_USE_TIMEOUT;
        newGame.setAge(origGame.getAge());

        // TODO countersAddedThisTurn

        if (origGame.getStartingPlayer() != null) {
            newGame.setStartingPlayer(playerMap.get(origGame.getStartingPlayer()));
        }
        if (origGame.getMonarch() != null) {
            newGame.setMonarch(playerMap.get(origGame.getMonarch()));
        }
        if (origGame.getMonarchBeginTurn() != null) {
            newGame.setMonarchBeginTurn(playerMap.get(origGame.getMonarchBeginTurn()));
        }
        if (origGame.getHasInitiative() != null) {
            newGame.setHasInitiative(playerMap.get(origGame.getHasInitiative()));
        }
        if (origGame.getDayTime() != null) {
            newGame.setDayTime(origGame.getDayTime());
        }

        final CardCollectionView battlefield = origGame.getCardsIncludePhasingIn(ZoneType.Battlefield);
        for (ZoneType zone : ZONES) {
            final CardCollectionView cards = zone == ZoneType.Battlefield ? battlefield : origGame.getCardsIn(zone);
            for (Card card : cards) {
                addCard(newGame, zone, card, aiPlayer);
            }
            // TODO CardsAddedThisTurn is now messed up
        }
        gameObjectMap = new CopiedGameObjectMap(newGame);

        for (Card card : battlefield) {
            Card otherCard = cardMap.get(card);
            otherCard.setGameTimestamp(card.getGameTimestamp());
            otherCard.setLayerTimestamp(card.getLayerTimestamp());
            // The raw flag the rules read, not hasSickness() (sick and without haste): a haste the copy re-derives (an
            // Equipment's, an Aura's, a lord's, a pump's) leaves with its source in the copy, and the creature is sick
            // there as it would be in the game. One the copy cannot re-derive: keepHasteTheCopyLost.
            otherCard.setSickness(card.isFirstTurnControlled());
            otherCard.setState(card.getCurrentStateName(), false);
            if (card.isAttachedToEntity()) {
                final GameEntity host = card.getEntityAttachedTo();
                // A phased-out attachment can still point to a token that ceased to exist.
                final GameEntity copiedHost = card.isPhasedOut() && host instanceof Card
                        ? cardMap.get(host) : gameObjectMap.map(host);
                if (copiedHost != null) {
                    otherCard.setEntityAttachedTo(copiedHost);
                    copiedHost.addAttachedCard(otherCard);
                }
            }
            if (card.getCrewedByThisTurn() != null) {
                otherCard.setCrewedByThisTurn(copiesOf(card.getCrewedByThisTurn()));
            }
            if (card.getCloneOrigin() != null) {
                otherCard.setCloneOrigin(cardMap.get(card.getCloneOrigin()));
            }
            if (card.getHaunting() != null) {
                otherCard.setHaunting(cardMap.get(card.getHaunting()));
            }
            if (card.getSaddledByThisTurn() != null) {
                // a list of its own: saddled again in the copy, a Mount holding the original's list would add to it
                otherCard.setSaddledByThisTurn(copiesOf(card.getSaddledByThisTurn()));
            }
            if (card.isPaired()) {
                otherCard.setPairedWith(cardMap.get(card.getPairedWith()));
            }
            if (card.getCopiedPermanent() != null) {
                // TODO would it be safe to simply reuse the prototype?
                otherCard.setCopiedPermanent(new CardCopyService(card.getCopiedPermanent()).copyCard(false));
            }
            // TODO: Verify that the above relationships are preserved bi-directionally or not.
        }

        for (Card card : origGame.getCardsIn(ZoneType.Command)) {
            Card otherCard = cardMap.get(card);
            if (card.getEffectSource() != null) {
                // this matters for correct MayPlay matching
                otherCard.setEffectSource(cardMap.get(card.getEffectSource()));
            }
        }

        // Planechase: the planes sit in the command zone, but which of them are face up is a field of the game
        if (origGame.getActivePlanes() != null) {
            final List<Card> planes = new ArrayList<>();
            for (Card plane : origGame.getActivePlanes()) {
                planes.add(plane == null ? null : cardMap.get(plane));
            }
            newGame.setActivePlanes(planes);
        }

        copyLeftThisTurn(newGame, aiPlayer);
    }

    /**
     * A creature the original has unsick through haste must not be sick in the copy because the copy cannot re-derive
     * that haste. The copy takes the raw flag; where it does not carry every haste grant the original has
     * ({@link #hasteNotCarried}), the creature keeps the value the copier gave before it took the raw flag: not sick,
     * so it plays as it did before (hasSickness as in the game, isFirstTurnControlled as the old copier had it). Every
     * creature whose haste grants the copy all re-derives keeps the raw flag, the Lightning Greaves storms' among them.
     */
    private void keepHasteTheCopyLost() {
        for (Card card : origGame.getCardsIn(ZoneType.Battlefield)) {
            final Card copy = cardMap.get(card);
            if (hasteNotCarried(card, copy)) {
                copy.setSickness(false);
            }
        }
    }

    /**
     * Whether the copy fails to carry the haste that keeps a creature of the original from being sick: the original is
     * sick and hasted, its copy is on the copy's battlefield (the game's own list: a copy its state check moved leaves
     * an object behind that still names the zone), and the copy reads sick or holds fewer haste grants in its
     * keyword-change table than the original does. The table, not the copy's keyword cache: StaticEffect.removeMapped
     * drops the original's static entries from the copied table without refreshing the cache, so a haste the copy
     * cannot re-derive (Dash's and Blitz's read the ability the card was cast with, which a copy does not hold) stays in
     * the cache, stale, until anything rebuilds the card's keywords, and a haste it re-derives beside it (an Equipment's)
     * rebuilds the cache without it. Reads only.
     */
    static boolean hasteNotCarried(final Card original, final Card copy) {
        if (copy == null || !original.isFirstTurnControlled() || original.hasSickness()) {
            return false;
        }
        if (!copy.getGame().getCardsIn(ZoneType.Battlefield).contains(copy)) {
            return false;
        }
        return copy.hasSickness() || hasteGrants(copy) < hasteGrants(original);
    }

    /** How many entries of the card's keyword-change table (a pump's, an animation's, a static's) give it haste. */
    static int hasteGrants(final Card c) {
        int n = 0;
        for (final KeywordsChange change : c.getChangedCardKeywords().values()) {
            for (final KeywordInterface kw : change.getKeywords()) {
                if (kw.getKeyword() == Keyword.HASTE) {
                    n++;
                    break;
                }
            }
        }
        return n;
    }

    /**
     * What left the battlefield and the graveyard this turn: revolt (Fatal Push, Narnam Renegade), morbid and the like
     * read it. Without it a play that depends on it is judged in a game where nothing has happened this turn.
     */
    private void copyLeftThisTurn(Game newGame, Player aiPlayer) {
        for (int pass = 0; pass < 2; pass++) {
            final List<Card> origList = pass == 0 ? origGame.getLeftBattlefieldThisTurn() : origGame.getLeftGraveyardThisTurn();
            for (Card lki : new ArrayList<>(origList)) {
                try {
                    final Card now = origGame.findById(lki.getId());
                    Card base = now == null ? null : cardMap.get(now);
                    if (base == null) {
                        // a token (it ceased to exist): rebuild it from the last known information
                        final Player owner = playerMap.get(lki.getOwner());
                        if (owner == null) {
                            continue;
                        }
                        base = createCardCopy(newGame, owner, lki, aiPlayer);
                    }
                    final Card copy = CardCopyService.getLKICopy(base);
                    final Player controller = lki.getController() == null ? null : playerMap.get(lki.getController());
                    if (controller != null && !controller.equals(copy.getController())) {
                        copy.setController(controller, copy.getGameTimestamp());
                    }
                    if (pass == 0) {
                        newGame.addLeftBattlefieldThisTurn(copy);
                    } else {
                        newGame.addLeftGraveyardThisTurn(copy);
                    }
                } catch (final RuntimeException e) {
                    // history is a refinement: a card that cannot be rebuilt is left out
                }
            }
        }
    }

    /**
     * A floating record's mana ability for a copy of the game: the original's own, or, where it carries a spend rider
     * (TriggersWhenSpent, AddsCounters, AddsNoCounter, AddsKeywords), a new one on the same card that makes the same
     * mana with the same restrictions and stays as long, and carries no rider. A rider acts through its ability's card
     * and spell ability, the original game's, so a rollout that spent such mana acted on the real game: Path of
     * Ancestry's scry, its trigger hosted by the real Path and run for the real player, scried the real library
     * (RolloutWroteRealGame in MTG_DeckMaker's game 3923879, "a rollout wrote the real game: timestamp 1371 -> 1372"),
     * and a can't-be-countered rider makes its effect card with the real game's card id and timestamp. In the copy the
     * rider is lost, never moved to the real game. The new ability is no spell ability's, so a refund in the copy has
     * no ability of the original to reset (MagicStack.clearUndoStack ignores null). Mana with no rider keeps the very
     * ability object it had, so a copy that holds no rider mana is made exactly as before.
     */
    private static AbilityManaPart withoutRider(final AbilityManaPart orig) {
        if (orig == null || !(orig.getTriggersWhenSpent() || orig.addsCounters(null) || orig.isCannotCounterPaidWith()
                || orig.getKeywords() != null)) {
            return orig;
        }
        final Map<String, String> terms = new HashMap<>();
        terms.put("Produced", orig.getOrigProduced());
        terms.put("RestrictValid", orig.getManaRestrictions());
        if (orig.isPersistentMana()) {
            terms.put("PersistentMana", "True");
        }
        if (orig.isCombatMana()) {
            terms.put("CombatMana", "True");
        }
        final AbilityManaPart part = new AbilityManaPart(orig.getSourceCard(), terms);
        part.setExtraManaRestriction(orig.getExtraManaRestriction());
        return part;
    }

    private static PaperCard hidden_info_card = new PaperCard(CardRules.fromScript(Lists.newArrayList("Name:hidden", "Types:Artifact", "Oracle:")), "", CardRarity.Common);
    private static final boolean PRUNE_HIDDEN_INFO = false;
    private static final boolean USE_FROM_PAPER_CARD = true;
    private Card createCardCopy(Game newGame, Player newOwner, Card c, Player aiPlayer) {
        if (c.isToken() && !c.isImmutable()) {
            // without its keywords: copyCopiableCharacteristics copies them over with the SVars they name, while a
            // keyword built on the bare token could not find the ability an ETBReplacement names, and a token copy of
            // Thief of Blood, Titan of Littjara or Master Biomancer failed the whole copy ("no API")
            Card result = new TokenInfo(c).makeOneToken(newOwner, c.getId(), false);
            new CardCopyService(c).copyCopiableCharacteristics(result, null, null);
            // a token copy of a transforming (or otherwise multi-faced) permanent has its other faces too, and may be
            // showing one of them: without them it cannot be put back in the state it is in
            for (final CardStateName state : c.getStates()) {
                if (!result.hasState(state)) {
                    result.addAlternateState(state, false);
                    result.getState(state).copyFrom(c.getState(state), false);
                }
            }
            result.setBackSide(c.isBackSide());
            return result;
        }
        if (USE_FROM_PAPER_CARD && !c.isImmutable() && c.getPaperCard() != null) {
            Card newCard;
            if (PRUNE_HIDDEN_INFO && aiPlayer != null && !c.getView().canBeShownTo(aiPlayer.getView())
                    && c != c.getOwner().getKnownTopCard()) {
                // TODO also check REVEALED_CARDS memory
                newCard = new Card(c.getId(), hidden_info_card, newGame);
                newCard.setOwner(newOwner);
            } else {
                newCard = CardFactory.getCard(c.getPaperCard(), newOwner, c.getId(), newGame);
            }
            newCard.setCommander(c.isCommander());
            return newCard;
        }

        // TODO: The above is very expensive and accounts for the vast majority of GameCopier execution time.
        // The issue is that it requires parsing the original card from scratch from the paper card. We should
        // improve the copier to accurately copy the card from its actual state, so that the paper card shouldn't
        // be needed. Once the below code accurately copies the card, remove the USE_FROM_PAPER_CARD code path.
        Card newCard;
        if (c instanceof DetachedCardEffect)
            newCard = new DetachedCardEffect((DetachedCardEffect) c, newGame, false);
        else
            newCard = new Card(c.getId(), c.getPaperCard(), newGame);
        newCard.setGamePieceType(c.getGamePieceType());
        newCard.setOwner(newOwner);
        newCard.setName(c.getName());
        newCard.setCommander(c.isCommander());
        newCard.setType(new CardType(c.getType()));
        for (StaticAbility stAb : c.getStaticAbilities()) {
            newCard.addStaticAbility(stAb.copy(newCard, true));
        }
        for (SpellAbility sa : c.getSpellAbilities()) {
            SpellAbility saCopy = sa.copy(newCard, true);
            if (saCopy != null) {
                newCard.addSpellAbility(saCopy);
            } else {
                System.err.println(sa.toString());
            }
        }

        return newCard;
    }

    private void addCard(Game newGame, ZoneType zone, Card c, Player aiPlayer) {
        final Player owner = playerMap.get(c.getOwner());
        final Card newCard = createCardCopy(newGame, owner, c, aiPlayer);
        cardMap.put(c, newCard);

        // TODO ExiledWith

        Player zoneOwner = owner;
        // everything the CreatureEvaluator checks must be set here
        if (zone == ZoneType.Battlefield) {
            // TODO: Controllers' list with timestamps should be copied.
            zoneOwner = playerMap.get(c.getController());
            newCard.setController(zoneOwner, 0);

            if (c.isPhasedOut()) {
                newCard.setPhasedOut(playerMap.get(c.getPhasedOut()));
                newCard.setDirectlyPhasedOut(c.isDirectlyPhasedOut());
                newCard.setWontPhaseInNormal(c.isWontPhaseInNormal());
            }

            if (c.isBattle()) {
                newCard.setProtectingPlayer(playerMap.get(c.getProtectingPlayer()));
            }

            newCard.setCameUnderControlSinceLastUpkeep(c.cameUnderControlSinceLastUpkeep());

            newCard.setPTTable(c.getSetPTTable());
            newCard.setPTCharacterDefiningTable(c.getSetPTCharacterDefiningTable());

            newCard.setPTBoost(c.getPTBoostTable());
            // TODO copy by map
            newCard.setDamage(c.getDamage());
            newCard.setDamageReceivedThisTurn(c.getDamageReceivedThisTurn());

            newCard.copyFrom(c);
            newCard.updateKeywordsCache();

            if (c.isTapped()) {
                newCard.setTapped(true);
            }
            if (c.isFaceDown()) {
                newCard.turnFaceDown(true);
                if (c.isManifested()) {
                    newCard.setManifested(c.getManifestedSA());
                }
                if (c.isCloaked()) {
                    newCard.setCloaked(c.getCloakedSA());
                }
            }
            if (c.isMonstrous()) {
                newCard.setMonstrous(true);
            }
            if (c.isRenowned()) {
                newCard.setRenowned(true);
            }
            if (c.isSolved()) {
                newCard.setSolved(true);
            }
            if (c.isSaddled()) {
                newCard.setSaddled(true);
            }
            if (c.isDiving()) {
                newCard.setDiving(true);
            }
            if (c.isSuspected()) {
                newCard.setSuspected(true);
            }
            newCard.setPlaneswalkerAbilityActivated(c.getPlaneswalkerAbilityActivated(), c.planeswalkerActivationLimitUsed());

            newCard.setFlipped(c.isFlipped());
            for (Map.Entry<Long, CardCloneStates> e : c.getCloneStates().entrySet()) {
                newCard.addCloneState(e.getValue().copy(newCard, true), e.getKey());
            }

            Multiset<CounterType> counters = c.getCounters();
            if (!counters.isEmpty()) {
                newCard.setCounters(LinkedHashMultiset.create(counters));
            }
            if (c.hasChosenPlayer()) {
                newCard.setChosenPlayer(playerMap.get(c.getChosenPlayer()));
            }
            if (c.hasChosenType()) {
                newCard.setChosenType(c.getChosenType());
            }
            if (c.hasChosenType2()) {
                newCard.setChosenType2(c.getChosenType2());
            }
            if (c.hasChosenColor()) {
                newCard.setChosenColors(Lists.newArrayList(c.getChosenColors()));
            }
            if (c.hasNamedCard()) {
                newCard.setNamedCards(Lists.newArrayList(c.getNamedCards()));
            }

            newCard.setSprocket(c.getSprocket());

            newCard.setSVars(c.getSVars());
            newCard.copyChangedSVarsFrom(c);
        }

        if (zone == ZoneType.Exile && c.isFaceDown()) {
            // Face-down exile state (foretell, "exile face down" effects) must
            // survive the copy: cards rebuilt from their paper card default to
            // face up, leaking hidden information into the copied game.
            newCard.turnFaceDownNoUpdate();
            if (c.isForetold()) {
                newCard.setForetold(true);
                if (c.isForetoldCostByEffect()) {
                    newCard.setForetoldCostByEffect(true);
                }
            }
        }

        if (zone == ZoneType.Stack) {
            newGame.getStackZone().add(newCard);
        } else {
            zoneOwner.getZone(zone).add(newCard);
            if (!newCard.isImmutable()) {
                // Zone.add read the fresh copy as arriving now and stamped it with the copy's turn, so in every rollout
                // each card would have entered this turn: the copy takes the turn the card really entered its zone.
                // As in Zone.add, the stack's cards and immutable ones keep what they have.
                newCard.setTurnInZone(c.getTurnInZone());
            }
        }
    }

    private static SpellAbility findSAInCard(SpellAbility sa, Card c) {
        String saDesc = sa.getDescription();
        for (SpellAbility cardSa : c.getAllSpellAbilities()) {
            if (saDesc.equals(cardSa.getDescription())) {
                return cardSa;
            }
        }
        return null;
    }

    private class CopiedGameObjectMap implements IEntityMap {
        private final Game copiedGame;

        public CopiedGameObjectMap(Game copiedGame) {
            this.copiedGame = copiedGame;
        }

        @Override
        public Game getGame() {
            return copiedGame;
        }

        @Override
        public GameObject map(GameObject o) {
            return find(o);
        }
    }

    /**
     * Maps what a static effect refers to, as far as the copy has it: a card is looked up by identity, then by id (a
     * card that changed zones is a new object with the same id), and what is not there is left out instead of throwing.
     * Only for undoing effects and for handing the players' commanders over (Player.copyCommandersToSnapshot
     * skips a commander that is not there); {@link #find} stays strict for everything that must exist in the copy.
     */
    private IEntityMap lenientMap(final Game newGame) {
        final Map<Integer, Card> byId = new HashMap<>();
        for (final Card c : newGame.getCardsInGame()) {
            byId.put(c.getId(), c);
        }
        return new IEntityMap() {
            @Override
            public Game getGame() {
                return newGame;
            }

            @Override
            public GameObject map(final GameObject o) {
                if (o instanceof Card) {
                    final Card found = cardMap.get(o);
                    return found != null ? found : byId.get(((Card) o).getId());
                }
                if (o instanceof Player) {
                    return playerMap.get(o);
                }
                return null;
            }

            @Override
            public CardCollection mapCollection(final CardCollectionView cards) {
                final CardCollection out = new CardCollection();
                for (final Card c : cards) {
                    final Card m = map(c);
                    if (m != null) {
                        out.add(m);
                    }
                }
                return out;
            }

            @Override
            @SuppressWarnings("unchecked")
            public <T extends GameObject> List<T> mapList(final List<T> objects) {
                final List<T> out = new ArrayList<>();
                for (final T o : objects) {
                    final GameObject m = map(o);
                    if (m != null) {
                        out.add((T) m);
                    }
                }
                return out;
            }
        };
    }

    public <T extends GameObject> T find(T o) {
        if (origGame != null && origGame.EXPERIMENTAL_RESTORE_SNAPSHOT) {
            return (T) snapshot.find(o);
        }

        T result = null;
        if (o instanceof Card) {
            result = (T) cardMap.get(o);
            if (result != null) {
                return result;
            } else {
                System.out.println("Couldn't map " + o + "/" + System.identityHashCode(o));
            }
        } else if (o instanceof Player) {
            result = (T) playerMap.get(o);
            if (result != null)
                return result;
        } else if (o instanceof SpellAbility) {
            // a spell on the stack (the target of a counterspell), only known when the stack was copied
            result = (T) stackMap.get(o);
            if (result != null)
                return result;
        }
        if (o != null)
            throw new RuntimeException("Couldn't map " + o + "/" + System.identityHashCode(o));
        return result;
    }
    public GameObject reverseFind(GameObject o) {
        if (origGame != null && origGame.EXPERIMENTAL_RESTORE_SNAPSHOT) {
            return snapshot.reverseFind(o);
        }

        GameObject result = cardMap.inverse().get(o);
        if (result != null)
            return result;
        // TODO: Have only one GameObject map?
        return playerMap.inverse().get(o);
    }
}
