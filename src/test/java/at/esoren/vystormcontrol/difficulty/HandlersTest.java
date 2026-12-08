package at.esoren.vystormcontrol.difficulty;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;

/** The event handlers with a stand-in plugin: which number each damage event ends with. */
class HandlersTest {
    static DifficultyPart plugin(Profile playerProfile, boolean peaceful) {
        DifficultyPart p = mock(DifficultyPart.class);
        when(p.on(any())).thenReturn(true);
        when(p.relational(any())).thenAnswer(a -> a.getArgument(0) instanceof Zombie);
        when(p.effective(any(Player.class))).thenReturn(new Resolver.Effective(playerProfile, peaceful ? Resolver.Source.PEACEFUL : Resolver.Source.PLAYER));
        p.caps = Caps.DEFAULT;
        p.mobs = mock(MobScaler.class);
        when(p.mobs.healthFactor(any())).thenReturn(1.0);
        doCallRealMethod().when(p).damage(any());
        return p;
    }

    static EntityDamageByEntityEvent hit(Object damager, Object victim, double damage) {
        EntityDamageByEntityEvent e = mock(EntityDamageByEntityEvent.class);
        when(e.getDamager()).thenReturn((org.bukkit.entity.Entity) damager);
        when(e.getEntity()).thenReturn((org.bukkit.entity.Entity) victim);
        when(e.getDamage()).thenReturn(damage);
        return e;
    }

    @Test void givenABrutalAndARelaxedPlayer_whenTheSameZombieHitsBoth_thenEachTakesTheirOwnDamage() {
        Zombie zombie = mock(Zombie.class);
        Player brutalPlayer = mock(Player.class), relaxedPlayer = mock(Player.class);
        var e1 = hit(zombie, brutalPlayer, 3);
        plugin(RulesTest.ALL.get("brutal"), false).damage(e1);
        verify(e1).setDamage(doubleThat(d -> Math.abs(d - 5.1) < 1e-9));
        var e2 = hit(zombie, relaxedPlayer, 3);
        plugin(RulesTest.ALL.get("relaxed"), false).damage(e2);
        verify(e2).setDamage(doubleThat(d -> Math.abs(d - 1.8) < 1e-9));
    }

    @Test void givenAPlayerHittingAZombie_whenBrutal_thenTheDamageShrinksByTheHealthFactor() {
        Zombie zombie = mock(Zombie.class);
        Player player = mock(Player.class);
        var e = hit(player, zombie, 6);
        plugin(RulesTest.ALL.get("brutal"), false).damage(e);
        verify(e).setDamage(doubleThat(d -> Math.abs(d - 6 / 1.8) < 1e-9));
        Arrow arrow = mock(Arrow.class);
        when(arrow.getShooter()).thenReturn(player);
        var shot = hit(arrow, zombie, 6);
        plugin(RulesTest.ALL.get("relaxed"), false).damage(shot);
        verify(shot).setDamage(doubleThat(d -> Math.abs(d - 8) < 1e-9));
    }

    @Test void givenAPeacefulZone_whenAZombieHits_thenTheHitIsCancelled() {
        Zombie zombie = mock(Zombie.class);
        var e = hit(zombie, mock(Player.class), 3);
        plugin(Profile.vanilla(), true).damage(e);
        verify(e).setCancelled(true);
        verify(e, never()).setDamage(anyDouble());
    }

    @Test void peacefulProtectionIncludesExcludedMobs() {
        var attack = hit(mock(org.bukkit.entity.Wither.class), mock(Player.class), 8);
        plugin(Profile.vanilla(), true).damage(attack);
        verify(attack).setCancelled(true);
    }

    @Test void givenFallDamage_whenBrutal_thenScaled() {
        Player player = mock(Player.class);
        EntityDamageEvent e = mock(EntityDamageEvent.class);
        when(e.getEntity()).thenReturn(player);
        when(e.getDamage()).thenReturn(8.0);
        when(e.getCause()).thenReturn(EntityDamageEvent.DamageCause.FALL);
        plugin(RulesTest.ALL.get("brutal"), false).damage(e);
        verify(e).setDamage(doubleThat(d -> Math.abs(d - 10) < 1e-9));
    }

    @Test void givenTheHandlers_whenRegistered_thenTheyUseCoresStages() {
        EventStageTesting stages = EventStageTesting.detached();
        DifficultyPart p = mock(DifficultyPart.class);
        org.bukkit.plugin.java.JavaPlugin host = mock(org.bukkit.plugin.java.JavaPlugin.class);
        when(host.getName()).thenReturn("VystormControl");
        when(host.isEnabled()).thenReturn(true);
        when(p.host()).thenReturn(host);
        when(p.isEnabled()).thenReturn(true);
        doCallRealMethod().when(p).handleEvents(any());
        p.handleEvents(stages.stages());
        List<EventStage> damage = stages.handlers(EntityDamageEvent.class).stream().map(r -> r.stage()).toList();
        assertEquals(List.of(EventStage.ADJUST, EventStage.OBSERVE), damage);
        assertEquals(List.of(EventStage.ADJUST), stages.handlers(PlayerDeathEvent.class).stream().filter(r -> r.type() == PlayerDeathEvent.class).map(r -> r.stage()).toList());
    }

    @Test void givenRelaxedDeathRules_whenApplied_thenHotbarAndArmourStayAndTheRestIsSplit() {
        DifficultyPart p = mock(DifficultyPart.class);
        doCallRealMethod().when(p).applyDeath(any(), any(), any(), anyLong());
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(new UUID(1, 2));
        PlayerInventory inv = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inv);
        ItemStack[] contents = new ItemStack[41];
        List<ItemStack> drops = new ArrayList<>();
        for (int slot : new int[]{0, 1, 9, 10, 11, 12, 36, 40}) {
            ItemStack item = mock(ItemStack.class);
            when(item.getType()).thenReturn(Material.STONE);
            when(item.getAmount()).thenReturn(1);
            contents[slot] = item;
            if (slot != 1) drops.add(item); // slot 1: another plugin took it out of the drops
        }
        when(inv.getContents()).thenReturn(contents);
        PlayerDeathEvent event = mock(PlayerDeathEvent.class);
        when(event.getDrops()).thenReturn(drops);
        p.applyDeath(event, player, DeathLoss.Rules.of(RulesTest.ALL.get("relaxed")), 0);
        verify(event).setKeepInventory(true);
        // kept: 0, 36, 40 and 2 of 9..12; lost: 1 (not ours) and the other 2 of 9..12
        assertEquals(2, drops.size(), "only the two lost main stacks stay in the drops");
        assertFalse(drops.contains(contents[0]) || drops.contains(contents[36]) || drops.contains(contents[40]));
        verify(inv).setItem(eq(1), isNull());
        verify(inv, never()).setItem(eq(0), any());
        long lostMain = Arrays.stream(new int[]{9, 10, 11, 12}).filter(s -> drops.contains(contents[s])).count();
        assertEquals(2, lostMain);
    }

    // ---- kill rewards: the hit bookkeeping (OBSERVE) and the XP of the death (ADJUST) together

    static DifficultyPart rewards(boolean scaleWithPlayerDamage) {
        DifficultyPart p = mock(DifficultyPart.class);
        when(p.on(any())).thenReturn(true);
        when(p.relational(any())).thenAnswer(a -> a.getArgument(0) instanceof Zombie);
        p.caps = Caps.DEFAULT;
        p.contributors = new Contributors();
        p.xpCarry = new XpCarry();
        p.scaleWithPlayerDamage = scaleWithPlayerDamage;
        p.store = mock(PlayerStore.class);
        when(p.store.peek(any())).thenReturn(new PlayerState());
        doCallRealMethod().when(p).damaged(any());
        doCallRealMethod().when(p).mobDeath(any());
        return p;
    }

    static Player fighter(DifficultyPart p, double xpFactor) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.xpFactor(player)).thenReturn(xpFactor);
        return player;
    }

    /** A zombie whose health follows the hits it takes. */
    static Zombie zombie(double health, double maxHealth) {
        Zombie z = mock(Zombie.class);
        double[] now = {health};
        when(z.getUniqueId()).thenReturn(UUID.randomUUID());
        when(z.getHealth()).thenAnswer(a -> now[0]);
        when(z.getMaxHealth()).thenReturn(maxHealth);
        doAnswer(a -> { now[0] = a.getArgument(0); return null; }).when(z).setHealth(anyDouble());
        return z;
    }

    /** One hit as the server runs it: the OBSERVE handler sees the event, then the health drops. */
    static void strike(DifficultyPart p, Object damager, Zombie z, double finalDamage) {
        EntityDamageByEntityEvent e = hit(damager, z, finalDamage);
        when(e.getFinalDamage()).thenReturn(finalDamage);
        p.damaged(e);
        z.setHealth(Math.max(0, z.getHealth() - finalDamage));
    }

    static int die(DifficultyPart p, Zombie z, Player killer, int exp) {
        when(z.getKiller()).thenReturn(killer);
        EntityDeathEvent event = mock(EntityDeathEvent.class);
        when(event.getEntity()).thenReturn(z);
        when(event.getDroppedExp()).thenReturn(exp);
        int[] paid = {exp};
        doAnswer(a -> { paid[0] = a.getArgument(0); return null; }).when(event).setDroppedExp(anyInt());
        p.mobDeath(event);
        return paid[0];
    }

    @Test void givenAHardPlayer_when100FullFights_thenExactly625Xp() {
        DifficultyPart p = rewards(true);
        Player hard = fighter(p, 1.25);
        int sum = 0;
        for (int i = 0; i < 100; i++) {
            Zombie z = zombie(20, 20);
            for (int h = 0; h < 4; h++) strike(p, hard, z, 6);
            sum += die(p, z, hard, 5);
        }
        assertEquals(625, sum);
    }

    @Test void givenARelaxedPlayer_when100Kills_thenExactly400XpEvenAt1Hp() {
        DifficultyPart p = rewards(true);
        Player relaxed = fighter(p, 0.8);
        int sum = 0;
        for (int i = 0; i < 100; i++) {
            Zombie z = zombie(1, 20);
            strike(p, relaxed, z, 7);
            sum += die(p, z, relaxed, 5);
        }
        assertEquals(400, sum, "a penalty is not softened by the small share");
    }

    @Test void givenAMobAt1HpOf20_whenABrutalPlayerKillsItWithOneHit_thenOnly5PercentOfTheBonus() {
        DifficultyPart p = rewards(true);
        Player brutal = fighter(p, 1.6);
        int sum = 0;
        for (int i = 0; i < 100; i++) {
            Zombie z = zombie(1, 20);
            strike(p, brutal, z, 7);
            sum += die(p, z, brutal, 5);
        }
        assertEquals(515, sum, "factor 1 + 0.6 x 1/20 = 1.03; the overkill of the hit does not count");
    }

    @Test void givenAFullFight_whenABrutalPlayerKillsTheMob_thenTheWholeBonus() {
        DifficultyPart p = rewards(true);
        Player brutal = fighter(p, 1.6);
        int sum = 0;
        for (int i = 0; i < 100; i++) {
            Zombie z = zombie(20, 20);
            for (int h = 0; h < 4; h++) strike(p, brutal, z, 6);
            sum += die(p, z, brutal, 5);
        }
        assertEquals(800, sum);
    }

    @Test void givenArrowsOfThePlayer_whenTheyTakeAllHealth_thenTheyCountAsThePlayersDamage() {
        DifficultyPart p = rewards(true);
        Player brutal = fighter(p, 1.6);
        int sum = 0;
        for (int i = 0; i < 100; i++) {
            Zombie z = zombie(20, 20);
            Arrow arrow = mock(Arrow.class);
            when(arrow.getShooter()).thenReturn(brutal);
            for (int h = 0; h < 3; h++) strike(p, arrow, z, 9);
            sum += die(p, z, brutal, 5);
        }
        assertEquals(800, sum);
    }

    @Test void givenTwoPlayersWithDifferentProfiles_whenBothHit_thenTheLowestFactorStillDecides() {
        DifficultyPart p = rewards(true);
        Player brutal = fighter(p, 1.6), relaxed = fighter(p, 0.8), hard = fighter(p, 1.25);
        int withRelaxed = 0, withHard = 0;
        for (int i = 0; i < 100; i++) {
            Zombie z = zombie(20, 20);
            strike(p, relaxed, z, 1);
            for (int h = 0; h < 4; h++) strike(p, brutal, z, 6);
            withRelaxed += die(p, z, brutal, 5);
            Zombie y = zombie(20, 20);
            strike(p, hard, y, 10);
            strike(p, brutal, y, 10);
            withHard += die(p, y, brutal, 5);
        }
        assertEquals(400, withRelaxed, "relaxed hit once: 0.8 for everyone");
        assertEquals(625, withHard, "brutal and hard took all health together: hard's 1.25");
    }

    @Test void givenTheRuleSwitchedOff_whenABrutalPlayerKillsAMobAt1Hp_thenTheWholeBonusAsBefore() {
        DifficultyPart p = rewards(false);
        Player brutal = fighter(p, 1.6);
        int sum = 0;
        for (int i = 0; i < 100; i++) {
            Zombie z = zombie(1, 20);
            strike(p, brutal, z, 7);
            sum += die(p, z, brutal, 5);
        }
        assertEquals(800, sum);
    }

    @Test void protectionAndRewardCapUsePermissionAndActivationTime() {
        DifficultyPart plugin = rewards(true);
        Player player = mock(Player.class);
        PlayerState state = new PlayerState();
        state.keepInventory = true;
        when(plugin.store.peek(any())).thenReturn(state);
        when(plugin.keepOn(player)).thenCallRealMethod();
        when(plugin.keepAllowed(player)).thenCallRealMethod();
        when(plugin.world(any())).thenReturn(WorldSettings.World.VANILLA);
        assertFalse(plugin.keepOn(player));
        when(player.hasPermission(DifficultyPart.KEEP)).thenReturn(true);
        state.keepFrom = Long.MAX_VALUE;
        assertFalse(plugin.keepOn(player));
        state.keepFrom = 0;
        assertTrue(plugin.keepOn(player));
        assertTrue(state.keepInventory);
    }

    @Test void mobProfileAppliesCapToHealthAndRefreshStamp() {
        var p = mock(DifficultyPart.class);
        when(p.on(Feature.MOB_ATTRIBUTES)).thenReturn(true);
        var world = mock(org.bukkit.World.class);
        var brutal = RulesTest.ALL.get("brutal");
        p.profiles = mock(ProfileRegistry.class);
        when(p.world(world)).thenReturn(WorldSettings.World.VANILLA.withBase("brutal"));
        when(p.profiles.orVanilla("brutal")).thenReturn(brutal);
        when(p.mobProfile(world)).thenCallRealMethod();
        p.caps = new Caps(1.2, 4, 3, 2.5);
        assertEquals(1.2, p.mobProfile(world).get(Setting.MOB_HEALTH));
        assertNotEquals(brutal.stamp(), p.mobProfile(world).stamp());
    }

    @Test void environmentalDamageDoesNotStartCombat() {
        DifficultyPart p = rewards(true);
        EntityDamageEvent fall = mock(EntityDamageEvent.class);
        when(fall.getEntity()).thenReturn(mock(Player.class));
        p.damaged(fall);
        verifyNoInteractions(p.store);
    }

    @Test void givenKeepInventoryOn_whenABrutalPlayerKills_thenTheKeepCapAppliesBeforeTheCarry() {
        DifficultyPart p = rewards(true);
        p.keepXpCap = 1.0;
        Player brutal = mock(Player.class);
        when(brutal.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.effective(brutal)).thenReturn(new Resolver.Effective(RulesTest.ALL.get("brutal"), Resolver.Source.PLAYER));
        when(p.keepOn(brutal)).thenReturn(true);
        when(p.xpFactor(brutal)).thenCallRealMethod();
        int sum = 0;
        for (int i = 0; i < 100; i++) {
            Zombie z = zombie(20, 20);
            for (int h = 0; h < 4; h++) strike(p, brutal, z, 6);
            sum += die(p, z, brutal, 5);
        }
        assertEquals(500, sum);
    }

    @Test void givenAMobWith0XpOrNoPlayerHits_whenItDies_thenTheXpIsUnchanged() {
        DifficultyPart p = rewards(true);
        Player brutal = fighter(p, 1.6);
        Zombie z = zombie(20, 20);
        for (int h = 0; h < 4; h++) strike(p, brutal, z, 6);
        assertEquals(0, die(p, z, brutal, 0));
        assertEquals(5, die(p, zombie(20, 20), null, 5), "killed by a skeleton: vanilla");
        assertEquals(0, p.xpCarry.size());
    }

    @Test void givenACarry_whenThePlayerQuits_thenItIsDropped() {
        DifficultyPart p = rewards(true);
        doCallRealMethod().when(p).quit(any());
        Player hard = fighter(p, 1.25);
        Zombie z = zombie(20, 20);
        for (int h = 0; h < 4; h++) strike(p, hard, z, 6);
        assertEquals(6, die(p, z, hard, 5));
        assertEquals(0.25, p.xpCarry.rest(hard.getUniqueId()), 1e-9);
        PlayerQuitEvent quit = mock(PlayerQuitEvent.class);
        when(quit.getPlayer()).thenReturn(hard);
        p.quit(quit);
        assertEquals(0, p.xpCarry.size());
    }
}
