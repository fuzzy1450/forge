package forge.ai.ability;

import java.lang.reflect.Method;

import forge.ai.AITest;
import forge.ai.AiAbilityDecision;
import forge.ai.AiController;
import forge.ai.AiPlayDecision;
import forge.ai.LobbyPlayerAi;
import forge.ai.PlayerControllerAi;
import forge.ai.SpecialCardAi;
import forge.ai.SpellApiToAi;
import forge.game.Game;
import forge.game.ability.AbilityFactory;
import forge.game.ability.ApiType;
import forge.game.card.Card;
import forge.game.card.CardCollectionView;
import forge.game.phase.PhaseType;
import forge.game.player.Player;
import forge.game.spellability.SpellAbility;
import forge.game.zone.ZoneType;
import forge.util.MyRandom;
import org.testng.AssertJUnit;
import org.testng.annotations.Test;

/**
 * Genesis Effect (dead-card batch 5, row 15). "Genesis Effect deals 6 damage to target creature. Destroy target land
 * you control. Create a tapped Planet land token named New Planet." Its sub-ability, a DB$ Destroy with ValidTgts$
 * Land.YouCtrl, was judged by DestroyAi.chkDrawback through checkApiLogicStock, whose targeted list reads opponents'
 * cards only: no opponent's card is a land we control, so the sub answered TargetingFailed and canPlaySa answered
 * CantPlayAi on every board. DestroyAi.chkDrawback now hands this card's targeted Destroy to
 * SpecialCardAi.GenesisEffect.considerOwnLand (a basic first, then ComputerUtilCard.getWorstLand; no random draw).
 * AiController.canPlayAndPayForFace then declines, drawing nothing after canPlaySa, under the AI's own item on top of
 * the stack with no mustRespond mark (AnotherTime) and in a window real mana cannot pay (G1, CantAfford). The seat
 * plays the Default profile, as the stored games do: its RESERVE_MANA_FOR_MAIN2_CHANCE of 100 is what makes
 * canPayCost's test payment draw (ComputerUtilMana.isManaSourceReserved). Abrade's Destroy mode, another card's
 * targeted Destroy sub, keeps the stock answer: a guard, green before the fix and after.
 */
public class GenesisEffectAiTest extends AITest {

    private static final String CARD = "Genesis Effect";

    @Test
    public void theSubTargetsOurWorstLand() {
        // red before the fix: the stock list is opponents' cards only (TargetingFailed)
        Player ai = setup(4);
        addCard("Mountain", ai).setTapped(true);
        addCard("Valakut, the Molten Pinnacle", ai);
        SpellAbility sub = destroySub(ai);
        AiAbilityDecision decision = SpellApiToAi.Converter.get(sub).chkDrawback(ai, sub);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, decision.decision());
        CardCollectionView targets = sub.getTargets().getTargetCards();
        AssertJUnit.assertEquals(1, targets.size());
        AssertJUnit.assertEquals("Mountain", targets.get(0).getName());
        AssertJUnit.assertTrue("the target is not the tapped Mountain", targets.get(0).isTapped());
        AssertJUnit.assertEquals(ai, targets.get(0).getController());
    }

    @Test
    public void theBasicIsPreferredOverATappedNonbasic() {
        // getWorstLand over every land would give up the tapped Valakut (tapped +2 beats basic +1)
        Player ai = setup(4);
        addCard("Valakut, the Molten Pinnacle", ai).setTapped(true);
        SpellAbility sub = destroySub(ai);
        AiAbilityDecision decision = SpellApiToAi.Converter.get(sub).chkDrawback(ai, sub);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, decision.decision());
        CardCollectionView targets = sub.getTargets().getTargetCards();
        AssertJUnit.assertEquals(1, targets.size());
        AssertJUnit.assertEquals("Mountain", targets.get(0).getName());
        AssertJUnit.assertEquals(ai, targets.get(0).getController());
    }

    @Test
    public void theSpellIsApprovedAgainstACreature() {
        // red before the fix: CantPlayAi (the sub's veto). Deterministic: valueBurn (6/6)^2 = 1.0 before COMBAT_END
        Player ai = setup(5);
        Player opponent = ai.getGame().getPlayers().get(0);
        Card dreadmaw = addCard("Colossal Dreadmaw", opponent);
        opponentsMainOne(ai);
        SpellAbility cast = spell(ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(cast));
        CardCollectionView rootTargets = cast.getTargets().getTargetCards();
        AssertJUnit.assertEquals(1, rootTargets.size());
        AssertJUnit.assertSame(dreadmaw, rootTargets.get(0));
        CardCollectionView subTargets = cast.getSubAbility().getTargets().getTargetCards();
        AssertJUnit.assertEquals(1, subTargets.size());
        AssertJUnit.assertEquals("Mountain", subTargets.get(0).getName());
        AssertJUnit.assertEquals(ai, subTargets.get(0).getController());
    }

    @Test
    public void refusesAnUnpayableWindowWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // four Mountains do not pay {4}{R}: G1 refuses, and the refusal adds nothing to canPlaySa's draws
        Player ai = setup(4);
        addCard("Colossal Dreadmaw", ai.getGame().getPlayers().get(0));
        opponentsMainOne(ai);
        AssertJUnit.assertFalse(SpecialCardAi.CommanderCastCeiling.affordable(ai, spell(ai)));
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.CantAfford, canPlayAndPayFor(ai));
        AssertJUnit.assertEquals("the G1 refusal drew beyond canPlaySa", evaluation, MyRandom.callCount() - before);
    }

    @Test
    public void waitsUnderOurOwnSpellWithCanPlaySasDrawsOnly() throws ReflectiveOperationException {
        // our own Shock on top of the stack, no mustRespond mark: getSpellAbilityToPlay keeps only the first copy SA
        // there, so an approval would only draw canPayCost's rolls; the block declines first
        Player ai = setup(5);
        Player opponent = ai.getGame().getPlayers().get(0);
        addCard("Colossal Dreadmaw", opponent);
        opponentsMainOne(ai);
        castOntoStack(ai, "Shock", opponent);
        long evaluation = canPlaySaDraws(ai);
        long before = MyRandom.callCount();
        AssertJUnit.assertEquals(AiPlayDecision.AnotherTime, canPlayAndPayFor(ai));
        AssertJUnit.assertEquals("the own-stack-top decline drew beyond canPlaySa", evaluation,
                MyRandom.callCount() - before);
    }

    @Test
    public void castsInAPayableWindowOverAnOpponentsSpell() throws ReflectiveOperationException {
        // the stack window binds only under our own item: an opponent's spell on top goes on to G1 and canPayCost
        Player ai = setup(5);
        Player opponent = ai.getGame().getPlayers().get(0);
        addCard("Colossal Dreadmaw", opponent);
        opponentsMainOne(ai);
        castOntoStack(opponent, "Shock", ai);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, canPlayAndPayFor(ai));
    }

    @Test
    public void abradesDestroyModeKeepsTheStockAnswer() {
        // a guard, green before the fix and after: another card's targeted Destroy sub still reads opponents' cards
        // only, so it targets their Sol Ring, never ours
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        Player opponent = game.getPlayers().get(0);
        addCard("Sol Ring", ai);
        Card theirs = addCard("Sol Ring", opponent);
        Card abrade = addCardToZone("Abrade", ai, ZoneType.Hand);
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, ai);
        game.getAction().checkStateEffects(true);
        SpellAbility destroy = AbilityFactory.getAbility(abrade, "DBDestroy");
        AssertJUnit.assertEquals(ApiType.Destroy, destroy.getApi());
        destroy.setActivatingPlayer(ai);
        AiAbilityDecision decision = SpellApiToAi.Converter.get(destroy).chkDrawback(ai, destroy);
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, decision.decision());
        CardCollectionView targets = destroy.getTargets().getTargetCards();
        AssertJUnit.assertEquals(1, targets.size());
        AssertJUnit.assertSame(theirs, targets.get(0));
    }

    @Test
    public void theDrawCountIsUnchanged() throws ReflectiveOperationException {
        // considerOwnLand draws nothing (reflection, so this class compiles on the code before the fix)
        Player ai = setup(4);
        addCard("Mountain", ai).setTapped(true);
        SpellAbility sub = destroySub(ai);
        Class<?> genesis = Class.forName("forge.ai.SpecialCardAi$GenesisEffect");
        Method consider = genesis.getMethod("considerOwnLand", Player.class, SpellAbility.class);
        long before = MyRandom.callCount();
        AiAbilityDecision decision = (AiAbilityDecision) consider.invoke(null, ai, sub);
        AssertJUnit.assertEquals("considerOwnLand drew", before, MyRandom.callCount());
        AssertJUnit.assertEquals(AiPlayDecision.WillPlay, decision.decision());
        AssertJUnit.assertEquals(CARD, genesis.getField("NAME").get(null));
    }

    // ai: player 1 on the Default profile in its own Main 2, `mountains` untapped Mountains, the card in hand
    private Player setup(int mountains) {
        Game game = initAndCreateGame();
        Player ai = game.getPlayers().get(1);
        ((LobbyPlayerAi) ai.getLobbyPlayer()).setAiProfile("Default");
        for (int i = 0; i < mountains; i++) {
            addCard("Mountain", ai);
        }
        addCardToZone(CARD, ai, ZoneType.Hand);
        moveToMain2(game, ai);
        return ai;
    }

    // the opponent's (player 0's) Main 1, with ai to act
    private static void opponentsMainOne(Player ai) {
        Game game = ai.getGame();
        game.getPhaseHandler().devModeSet(PhaseType.MAIN1, game.getPlayers().get(0));
        game.getAction().checkStateEffects(true);
    }

    // `name`'s spell on the stack, cast by `caster` at `target` (unpaid: only the top of the stack matters here)
    private void castOntoStack(Player caster, String name, Player target) {
        Game game = caster.getGame();
        Card card = createCard(name, caster);
        card.setGameTimestamp(game.getNextTimestamp());
        game.getStackZone().add(card);
        SpellAbility spell = card.getFirstSpellAbility();
        spell.setActivatingPlayer(caster);
        spell.getTargets().add(target);
        game.getStack().add(spell);
        AssertJUnit.assertEquals(caster, game.getStack().peekAbility().getActivatingPlayer());
    }

    private static SpellAbility spell(Player ai) {
        for (Card c : ai.getCardsIn(ZoneType.Hand)) {
            if (CARD.equals(c.getName())) {
                SpellAbility sa = c.getFirstSpellAbility();
                sa.setActivatingPlayer(ai);
                return sa;
            }
        }
        AssertJUnit.fail("no " + CARD + " in hand");
        return null;
    }

    // the root's Destroy sub-ability ("Destroy target land you control"), with the activator set
    private static SpellAbility destroySub(Player ai) {
        SpellAbility root = spell(ai);
        AssertJUnit.assertEquals(ApiType.DealDamage, root.getApi());
        SpellAbility sub = root.getSubAbility();
        AssertJUnit.assertNotNull(sub);
        AssertJUnit.assertEquals(ApiType.Destroy, sub.getApi());
        sub.setActivatingPlayer(ai);
        return sub;
    }

    // canPlaySa's draws for the card's cast, with the host's castSA set first as canPlayAndPayFor sets it before its
    // canPlaySa, so the baseline is the same evaluation
    private static long canPlaySaDraws(Player ai) {
        SpellAbility sa = spell(ai);
        Card host = sa.getHostCard();
        host.setCastSA(sa);
        try {
            long before = MyRandom.callCount();
            AssertJUnit.assertEquals(AiPlayDecision.WillPlay, brains(ai).canPlaySa(sa));
            return MyRandom.callCount() - before;
        } finally {
            host.setCastSA(null);
        }
    }

    private static AiController brains(Player ai) {
        return ((PlayerControllerAi) ai.getController()).getAi();
    }

    private static AiPlayDecision canPlayAndPayFor(Player ai) throws ReflectiveOperationException {
        SpellAbility sa = spell(ai);
        // the regular-cast entry the playable list uses (private): canPlayFromHost, then canPlayAndPayForFace
        Method m = AiController.class.getDeclaredMethod("canPlayAndPayFor", SpellAbility.class);
        m.setAccessible(true);
        return (AiPlayDecision) m.invoke(brains(ai), sa);
    }
}
