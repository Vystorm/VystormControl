package at.esoren.vystormcontrol.difficulty;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RulesTest {
    static Profile preset(String id) {
        try { return ProfileFiles.read(id, ProfileFiles.preset(id), new ArrayList<>()); }
        catch (Exception e) { throw new AssertionError(e); }
    }

    static final Map<String, Profile> ALL = Map.of("vanilla", preset("vanilla"), "relaxed", preset("relaxed"), "normal", preset("normal"),
            "hard", preset("hard"), "brutal", preset("brutal"));

    // ---- resolver

    @Test void givenNoRegionAndNoChoice_whenResolved_thenTheWorldBaseApplies() {
        var e = Resolver.effective(ALL.get("hard"), WorldSettings.ALL, null, null, ALL::get, true, true);
        assertEquals("hard", e.profile().id);
        assertEquals(Resolver.Source.WORLD, e.source());
    }

    @Test void givenAChoice_whenResolved_thenItWinsOverTheWorldUnlessNotAllowed() {
        assertEquals("brutal", Resolver.effective(ALL.get("vanilla"), WorldSettings.ALL, null, ALL.get("brutal"), ALL::get, true, true).profile().id);
        assertEquals("vanilla", Resolver.effective(ALL.get("vanilla"), Set.of("hard"), null, ALL.get("brutal"), ALL::get, true, true).profile().id);
        assertEquals("vanilla", Resolver.effective(ALL.get("vanilla"), WorldSettings.ALL, null, ALL.get("brutal"), ALL::get, false, true).profile().id, "player choice off");
    }

    @Test void givenARegionAttribute_whenResolved_thenItWinsOverTheChoice() {
        var forced = Resolver.effective(ALL.get("vanilla"), WorldSettings.ALL, "Hard", ALL.get("relaxed"), ALL::get, true, true);
        assertEquals("hard", forced.profile().id);
        assertEquals(Resolver.Source.REGION, forced.source());
        var peaceful = Resolver.effective(ALL.get("brutal"), WorldSettings.ALL, "peaceful", ALL.get("brutal"), ALL::get, true, true);
        assertTrue(peaceful.peaceful());
        assertTrue(peaceful.profile().neutral());
        assertEquals("relaxed", Resolver.effective(ALL.get("vanilla"), WorldSettings.ALL, "nope", ALL.get("relaxed"), ALL::get, true, true).profile().id, "unknown id ignored");
        assertEquals("relaxed", Resolver.effective(ALL.get("vanilla"), WorldSettings.ALL, "hard", ALL.get("relaxed"), ALL::get, true, false).profile().id, "regions off");
    }

    // ---- damage math

    @Test void givenTheBrutalAndRelaxedProfiles_whenAZombieHitsFor3_thenTheDamageFollowsEachPlayer() {
        assertEquals(5.1, DamageMath.mobHitsPlayer(3, ALL.get("brutal"), Caps.DEFAULT), 1e-9);
        assertEquals(1.8, DamageMath.mobHitsPlayer(3, ALL.get("relaxed"), Caps.DEFAULT), 1e-9);
        assertEquals(3.0, DamageMath.mobHitsPlayer(3, ALL.get("vanilla"), Caps.DEFAULT), 1e-9);
    }

    @Test void givenOneUnscaledZombie_whenABrutalAndARelaxedPlayerHitIt_thenEachSeesOwnHealth() {
        // 20 health; brutal sees 36, relaxed 15
        assertEquals(6 / 1.8, DamageMath.playerHitsMob(6, 1, ALL.get("brutal"), Caps.DEFAULT), 1e-9);
        assertEquals(8, DamageMath.playerHitsMob(6, 1, ALL.get("relaxed"), Caps.DEFAULT), 1e-9);
        assertEquals(36, DamageMath.effectiveHealth(20, 1, ALL.get("brutal"), Caps.DEFAULT), 1e-9);
        assertEquals(15, DamageMath.effectiveHealth(20, 1, ALL.get("relaxed"), Caps.DEFAULT), 1e-9);
    }

    @Test void givenAZombieOfAHardWorld_whenAHardPlayerHitsIt_thenTheDamageIsUnchanged() {
        assertEquals(6, DamageMath.playerHitsMob(6, 1.35, ALL.get("hard"), Caps.DEFAULT), 1e-9);
        assertEquals(6 * 1.35, DamageMath.playerHitsMob(6, 1.35, ALL.get("vanilla"), Caps.DEFAULT), 1e-9);
    }

    @Test void givenCaps_whenFactorsAreExtreme_thenTheyAreBounded() {
        Profile wild = Profile.vanilla().with(Setting.MOB_DAMAGE, 10).with(Setting.MOB_HEALTH, 10).with(Setting.FALL, 5).with(Setting.XP, 10);
        Caps caps = new Caps(2, 2, 1.5, 1.2);
        assertEquals(2, DamageMath.mobHitsPlayer(1, wild, caps), 1e-9);
        assertEquals(0.5, DamageMath.playerHitsMob(1, 1, wild, caps), 1e-9);
        assertEquals(1.5, DamageMath.environment(1, wild, Setting.FALL, caps), 1e-9);
        assertEquals(12, DamageMath.xp(10, 10, caps));
        assertEquals(4, new Caps(0.2, Double.NaN, 3, 2.5).mobDamage(), "broken cap falls back");
        assertEquals(1, new Caps(0.2, 4, 3, 2.5).mobHealth(), "below 1 counts as 1");
    }

    @Test void givenAFloorOf5Hearts_whenStarving_thenHealthStaysAt10() {
        Profile relaxed = ALL.get("relaxed");
        assertEquals(1, DamageMath.starvation(1, 11, relaxed), 1e-9);
        assertEquals(0, DamageMath.starvation(1, 10, relaxed), 1e-9);
        assertEquals(0.5, DamageMath.starvation(1, 10.5, relaxed), 1e-9);
        assertEquals(1, DamageMath.starvation(1, 2, ALL.get("hard")), 1e-9, "no floor: vanilla");
    }

    @Test void givenHungerAndRegen_whenScaled_thenTheyFollowTheProfile() {
        assertEquals(0.15f, DamageMath.exhaustion(0.1f, ALL.get("brutal")), 1e-6);
        assertEquals(0.5, DamageMath.regen(1, ALL.get("brutal")), 1e-9);
        assertEquals(1.5, DamageMath.regen(1, ALL.get("relaxed")), 1e-9);
    }

    // ---- switching

    static final Switching.Rules R = Switching.Rules.DEFAULT;

    @Test void givenANewPlayer_whenChoosingRelaxed_thenTheFirstChoiceIsFree() {
        PlayerState s = new PlayerState();
        assertTrue(Switching.profile(s, ALL.get("vanilla"), ALL.get("relaxed"), 1000, R, false).allowed());
        Switching.applyProfile(s, ALL.get("vanilla"), ALL.get("relaxed"), "relaxed", 1000, R);
        assertEquals("relaxed", Switching.deathChoice(s, 1001), "no death-rule delay on the first choice");
    }

    @Test void givenAChange_whenGoingHarder_thenAtOnceAndEasierOnlyAfterTheCooldown() {
        PlayerState s = new PlayerState();
        Switching.applyProfile(s, ALL.get("vanilla"), ALL.get("hard"), "hard", 0, R);
        assertTrue(Switching.profile(s, ALL.get("hard"), ALL.get("brutal"), 1000, R, false).allowed(), "harder at once");
        Switching.applyProfile(s, ALL.get("hard"), ALL.get("brutal"), "brutal", 1000, R);
        var blocked = Switching.profile(s, ALL.get("brutal"), ALL.get("relaxed"), 2000, R, false);
        assertEquals(Switching.Outcome.COOLDOWN, blocked.outcome());
        assertEquals(R.cooldownMillis() - 1000, blocked.waitMillis());
        assertTrue(Switching.profile(s, ALL.get("brutal"), ALL.get("relaxed"), 1000 + R.cooldownMillis(), R, false).allowed());
        assertTrue(Switching.profile(s, ALL.get("brutal"), ALL.get("relaxed"), 2000, R, true).allowed(), "bypass");
        assertEquals(Switching.Outcome.SAME, Switching.profile(s, ALL.get("brutal"), ALL.get("brutal"), 2000, R, false).outcome());
        assertTrue(Switching.profile(s, ALL.get("brutal"), ALL.get("normal"), 2000, R, false).outcome() == Switching.Outcome.COOLDOWN);
        assertTrue(Switching.profile(s, ALL.get("normal"), ALL.get("vanilla"), 2000, R, false).allowed(), "equal level is not easier");
    }

    @Test void givenRecentCombat_whenGoingEasier_thenBlockedFor15Seconds() {
        PlayerState s = new PlayerState();
        s.lastCombat = 100_000;
        var d = Switching.profile(s, ALL.get("brutal"), ALL.get("relaxed"), 105_000, R, false);
        assertEquals(Switching.Outcome.COMBAT, d.outcome());
        assertEquals(10_000, d.waitMillis());
        assertTrue(Switching.profile(s, ALL.get("brutal"), ALL.get("relaxed"), 115_000, R, false).allowed());
        assertTrue(Switching.profile(s, ALL.get("relaxed"), ALL.get("brutal"), 105_000, R, false).allowed(), "harder during combat is fine");
    }

    @Test void givenAnEasierChange_whenDying_thenTheDeathRulesStayHarderUntilTheDelay() {
        PlayerState s = new PlayerState();
        Switching.applyProfile(s, ALL.get("vanilla"), ALL.get("brutal"), "brutal", 0, R);
        long t = R.cooldownMillis();
        Switching.applyProfile(s, ALL.get("brutal"), ALL.get("relaxed"), "relaxed", t, R);
        assertEquals("brutal", Switching.deathChoice(s, t + 1));
        assertTrue(Switching.deathDelayed(s, t + 1));
        assertEquals("relaxed", Switching.deathChoice(s, t + R.deathDelayMillis()));
        Switching.applyProfile(s, ALL.get("relaxed"), ALL.get("hard"), "hard", t + 5, R);
        assertEquals("hard", Switching.deathChoice(s, t + 6), "harder clears the delay");
    }

    @Test void givenKeepInventory_whenSwitchedOn_thenItFollowsTheEasierRule() {
        PlayerState s = new PlayerState();
        assertTrue(Switching.keepInventory(s, true, 10, R, false).allowed(), "first change is free");
        Switching.applyKeepInventory(s, true, 10, R);
        assertTrue(Switching.keepsOnDeath(s, 11));
        assertTrue(Switching.keepInventory(s, false, 20, R, false).allowed(), "off at once");
        Switching.applyKeepInventory(s, false, 20, R);
        assertEquals(Switching.Outcome.COOLDOWN, Switching.keepInventory(s, true, 30, R, false).outcome());
        Switching.applyKeepInventory(s, true, 20 + R.cooldownMillis(), R);
        assertFalse(Switching.keepsOnDeath(s, 21 + R.cooldownMillis()), "counts for deaths only after the delay");
        assertTrue(Switching.keepsOnDeath(s, 20 + R.cooldownMillis() + R.deathDelayMillis()));
    }

    // ---- death loss

    static List<DeathLoss.Slot> slots(int... indices) {
        List<DeathLoss.Slot> out = new ArrayList<>();
        for (int i : indices) out.add(new DeathLoss.Slot(i, true));
        return out;
    }

    @Test void givenTheRelaxedRules_whenDying_thenHotbarArmourAndHalfTheRestAreKept() {
        List<DeathLoss.Slot> slots = slots(0, 4, 8, 9, 10, 11, 12, 20, 30, 36, 39, 40);
        var plan = DeathLoss.plan(slots, DeathLoss.Rules.of(ALL.get("relaxed")), 42);
        assertTrue(plan.kept().containsAll(List.of(0, 4, 8, 36, 39, 40)));
        assertEquals(9, plan.kept().size(), "6 hotbar/armour + half of 6 others");
        assertEquals(3, plan.lost().size());
        assertEquals(plan, DeathLoss.plan(slots, DeathLoss.Rules.of(ALL.get("relaxed")), 42), "same seed, same plan");
    }

    @Test void givenItemsAnotherPluginClaimed_whenDying_thenTheyAreNeverKeptByUs() {
        List<DeathLoss.Slot> slots = List.of(new DeathLoss.Slot(0, false), new DeathLoss.Slot(1, true));
        var plan = DeathLoss.plan(slots, DeathLoss.Rules.ALL, 1);
        assertEquals(List.of(1), List.copyOf(plan.kept()));
        assertEquals(List.of(0), List.copyOf(plan.lost()));
    }

    @Test void givenTheKeepInventoryModes_whenMerged_thenEachPartIsKeptWhenEitherKeepsIt() {
        var hotbarArmour = DeathLoss.KeepMode.parse("hotbar-armour").rules(0);
        assertEquals(new DeathLoss.Rules(true, true, 0, 0), hotbarArmour);
        assertTrue(DeathLoss.KeepMode.parse("full").rules(0).keepsAll());
        assertEquals(new DeathLoss.Rules(true, true, 30, 30), hotbarArmour.or(DeathLoss.KeepMode.PERCENT.rules(30)));
        assertTrue(DeathLoss.Rules.of(ALL.get("brutal")).keepsNothing());
        var all = DeathLoss.plan(slots(0, 9, 36), DeathLoss.Rules.ALL, 3);
        assertEquals(3, all.kept().size());
    }

    @Test void givenXp_whenKeptByPercent_thenLevelsFollowTheVanillaCurve() {
        assertEquals(352, XpMath.pointsForLevel(16));
        assertEquals(1395, XpMath.pointsForLevel(30));
        assertEquals(30, XpMath.level(1395));
        assertEquals(29, XpMath.level(1394));
        assertEquals(697, XpMath.kept(1395, 50));
        for (int t = 0; t < 3000; t += 37) {
            int l = XpMath.level(t);
            assertTrue(XpMath.pointsForLevel(l) <= t && t < XpMath.pointsForLevel(l + 1), "total " + t);
            assertEquals(XpMath.pointsForLevel(l + 1) - XpMath.pointsForLevel(l), XpMath.pointsToNext(l), "level " + l);
        }
    }

    // ---- rewards

    @Test void givenTwoContributors_whenTheMobDies_thenTheLowestFactorWins() {
        Contributors c = new Contributors();
        UUID mob = UUID.randomUUID(), brutal = UUID.randomUUID(), relaxed = UUID.randomUUID();
        c.hit(mob, brutal, 1.6, 0, 0);
        assertEquals(1.6, Contributors.reward(c.factors(mob, 1000), 2.5));
        c.hit(mob, relaxed, 0.8, 0, 10_000);
        assertEquals(0.8, Contributors.reward(c.factors(mob, 20_000), 2.5));
        c.hit(mob, brutal, 1.6, 0, 34_000);
        assertEquals(0.8, Contributors.reward(c.factors(mob, 35_000), 2.5));
        assertEquals(1.6, Contributors.reward(c.factors(mob, 41_000), 2.5), "relaxed's hit is older than 30 s");
        assertEquals(1.0, Contributors.reward(c.factors(UUID.randomUUID(), 0), 2.5), "nobody: vanilla");
        assertEquals(1.0, Contributors.reward(List.of(1.6), 1.0), "spawner: no bonus");
        c.purge(100_000);
        assertEquals(0, c.size());
    }

    // ---- XP carry: what the factor says, on average and exactly over many kills

    static int kills(XpCarry carry, UUID player, int count, int exp, double factor, Caps caps) {
        int sum = 0;
        for (int i = 0; i < count; i++) sum += carry.pay(player, exp, factor, caps);
        return sum;
    }

    @Test void givenFactor125OnA5XpMob_when100Kills_thenExactly625AreKeptAndEachOrbIs6Or7() {
        XpCarry carry = new XpCarry();
        UUID player = UUID.randomUUID();
        List<Integer> first = new ArrayList<>();
        for (int i = 0; i < 4; i++) first.add(carry.pay(player, 5, 1.25, Caps.DEFAULT));
        assertEquals(List.of(6, 6, 6, 7), first, "6.25 per kill: three times 6, then the carried quarters make a 7");
        assertEquals(625 - 25, kills(carry, player, 96, 5, 1.25, Caps.DEFAULT));
        assertEquals(0, carry.rest(player), 1e-9);
        assertEquals(625, kills(new XpCarry(), player, 100, 5, 1.25, Caps.DEFAULT));
    }

    @Test void givenFactor08OnA5XpMob_when100Kills_thenExactly400() {
        assertEquals(400, kills(new XpCarry(), UUID.randomUUID(), 100, 5, 0.8, Caps.DEFAULT));
    }

    @Test void givenEveryFactorFrom07To089_when100Kills_thenTheSumFollowsTheFactor() {
        for (int hundredths = 70; hundredths <= 89; hundredths++) {
            double f = hundredths / 100.0;
            assertEquals(5 * hundredths, kills(new XpCarry(), UUID.randomUUID(), 100, 5, f, Caps.DEFAULT), "factor " + f);
        }
    }

    @Test void givenTheSameKills_whenRunTwice_thenTheOrbsAreTheSame() {
        UUID player = UUID.randomUUID();
        XpCarry a = new XpCarry(), b = new XpCarry();
        for (int i = 0; i < 50; i++) assertEquals(a.pay(player, 7, 1.6, Caps.DEFAULT), b.pay(player, 7, 1.6, Caps.DEFAULT), "kill " + i);
    }

    @Test void givenAMobWith0Xp_whenPaid_thenItStays0AndTheCarryIsUntouched() {
        XpCarry carry = new XpCarry();
        UUID player = UUID.randomUUID();
        assertEquals(6, carry.pay(player, 5, 1.25, Caps.DEFAULT));
        assertEquals(0, carry.pay(player, 0, 1.25, Caps.DEFAULT));
        assertEquals(0.25, carry.rest(player), 1e-9);
        assertEquals(0, carry.pay(player, 0, 2.5, Caps.DEFAULT));
        assertEquals(0.25, carry.rest(player), 1e-9);
    }

    @Test void givenAFactorAboveTheCap_whenPaid_thenTheCapAppliesBeforeTheCarry() {
        assertEquals(1250, kills(new XpCarry(), UUID.randomUUID(), 100, 5, 4.0, Caps.DEFAULT), "cap 2.5");
        assertEquals(600, kills(new XpCarry(), UUID.randomUUID(), 100, 5, 1.6, new Caps(4, 4, 3, 1.2)), "cap 1.2");
    }

    @Test void givenTwoPlayers_whenBothKill_thenEachCarriesTheirOwnRemainder() {
        XpCarry carry = new XpCarry();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        assertEquals(6, carry.pay(a, 5, 1.25, Caps.DEFAULT));
        assertEquals(4, carry.pay(b, 5, 0.9, Caps.DEFAULT));
        assertEquals(0.25, carry.rest(a), 1e-9);
        assertEquals(0.5, carry.rest(b), 1e-9);
    }

    @Test void givenACarry_whenThePlayerQuits_thenItIsDropped() {
        XpCarry carry = new XpCarry();
        UUID player = UUID.randomUUID();
        for (int i = 0; i < 3; i++) carry.pay(player, 5, 1.25, Caps.DEFAULT);
        carry.forget(player);
        assertEquals(0, carry.size());
        assertEquals(6, carry.pay(player, 5, 1.25, Caps.DEFAULT), "the fourth kill would have paid 7 with the carry");
    }

    // ---- bonus by the players' share of the mob's health

    @Test void givenAMobAt1HpOf20_whenOneHitKillsIt_thenOnly5PercentOfTheBonusCounts() {
        assertEquals(0.05, Contributors.share(1, 20), 1e-12);
        assertEquals(1.03, Contributors.scaled(1.6, Contributors.share(1, 20)), 1e-12);
        assertEquals(1.0125, Contributors.scaled(1.25, 0.05), 1e-12);
    }

    @Test void givenAFullFight_whenThePlayersTookAllHealth_thenTheWholeBonusCounts() {
        assertEquals(1.6, Contributors.scaled(1.6, Contributors.share(20, 20)), 1e-12);
        assertEquals(1.6, Contributors.scaled(1.6, Contributors.share(35, 20)), 1e-12, "more than the max health (healing) counts as the max");
    }

    @Test void givenAPenalty_whenThePlayersTookLittle_thenThePenaltyStays() {
        assertEquals(0.8, Contributors.scaled(0.8, 0.05), 1e-12);
        assertEquals(0.8, Contributors.scaled(0.8, 0), 1e-12);
        assertEquals(1.0, Contributors.scaled(1.0, 0), 1e-12);
    }

    @Test void givenNoPlayerDamageOrABrokenMaxHealth_whenShared_thenTheShareIsSafe() {
        assertEquals(0, Contributors.share(0, 20), 1e-12);
        assertEquals(0, Contributors.share(-3, 20), 1e-12);
        assertEquals(1, Contributors.share(5, 0), 1e-12);
        assertEquals(1, Contributors.share(5, Double.NaN), 1e-12);
    }

    @Test void givenHitsOfTwoPlayers_whenSummed_thenTheDamageAddsUpInsideTheWindow() {
        Contributors c = new Contributors();
        UUID mob = UUID.randomUUID(), brutal = UUID.randomUUID(), relaxed = UUID.randomUUID();
        c.hit(mob, brutal, 1.6, 6, 0);
        c.hit(mob, brutal, 1.6, 6, 1_000);
        c.hit(mob, relaxed, 0.8, 3, 2_000);
        assertEquals(15, c.playerDamage(mob, 3_000), 1e-12);
        assertEquals(relaxed, c.lowest(mob, 3_000));
        assertTrue(c.counts(mob, brutal, 3_000));
        assertEquals(3, c.playerDamage(mob, 31_500), 1e-12, "brutal's last hit is older than 30 s");
        assertEquals(0, c.playerDamage(UUID.randomUUID(), 0), 1e-12);
        assertNull(c.lowest(UUID.randomUUID(), 0));
    }
}
