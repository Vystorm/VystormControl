package at.esoren.vystormcontrol.difficulty;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/** Stage handlers of {@link DifficultyPart}: damage, regeneration, hunger, spawns and deaths by the players' profiles. Server thread only (entity thread on Folia). */
final class DifficultyEvents {
    private final DifficultyPart dp;

    DifficultyEvents(DifficultyPart dp) { this.dp = dp; }

    /** Stage ADJUST: every damage number of the plugin. */
    public void damage(EntityDamageEvent event) {
        if (!dp.on(Feature.DIFFICULTY)) return;
        Entity victim = event.getEntity();
        if (victim instanceof Player player) {
            if (event instanceof EntityDamageByEntityEvent byEntity) {
                Entity from = DifficultyPart.source(byEntity.getDamager());
                if (from instanceof org.bukkit.entity.Mob) {
                    Resolver.Effective e = dp.effective(player);
                    if (e.peaceful()) { event.setCancelled(true); return; }
                    if (dp.relational(from) && dp.on(Feature.MOB_DAMAGE)) event.setDamage(DamageMath.mobHitsPlayer(event.getDamage(), e.profile(), dp.caps));
                }
                return;
            }
            if (!dp.on(Feature.PLAYER_RULES)) return;
            Profile p = dp.effective(player).profile();
            switch (event.getCause().name()) {
                case "FALL" -> event.setDamage(DamageMath.environment(event.getDamage(), p, Setting.FALL, dp.caps));
                case "FIRE", "FIRE_TICK", "LAVA", "HOT_FLOOR", "CAMPFIRE" -> event.setDamage(DamageMath.environment(event.getDamage(), p, Setting.FIRE, dp.caps));
                case "DROWNING" -> event.setDamage(DamageMath.environment(event.getDamage(), p, Setting.DROWNING, dp.caps));
                case "STARVATION" -> {
                    double d = DamageMath.starvation(event.getDamage(), player.getHealth(), p);
                    if (d <= 0) event.setCancelled(true); else event.setDamage(d);
                }
                default -> { }
            }
            return;
        }
        if (event instanceof EntityDamageByEntityEvent byEntity && dp.on(Feature.MOB_DAMAGE)
                && DifficultyPart.source(byEntity.getDamager()) instanceof Player player && dp.relational(victim)) {
            event.setDamage(DamageMath.playerHitsMob(event.getDamage(), dp.mobs.healthFactor((LivingEntity) victim), dp.effective(player).profile(), dp.caps));
        }
    }

    /** Stage OBSERVE: the combat lock and who hit which mob. */
    public void damaged(EntityDamageEvent event) {
        long now = System.currentTimeMillis();
        if (!(event instanceof EntityDamageByEntityEvent hit) || !(DifficultyPart.source(hit.getDamager()) instanceof LivingEntity)
                || !(event.getEntity() instanceof LivingEntity)) return;
        if (event.getEntity() instanceof Player victim) combat(victim, now);
        if (event instanceof EntityDamageByEntityEvent byEntity && DifficultyPart.source(byEntity.getDamager()) instanceof Player attacker) {
            combat(attacker, now);
            if (!(event.getEntity() instanceof Player) && dp.relational(event.getEntity()))
                dp.contributors.hit(event.getEntity().getUniqueId(), attacker.getUniqueId(), dp.xpFactor(attacker), DifficultyPart.dealt(event), now);
        }
    }

    private void combat(Player p, long now) {
        PlayerState s = dp.store.peek(p.getUniqueId());
        if (s != null) s.lastCombat = now;
        else dp.store.get(p.getUniqueId()).lastCombat = now;
    }

    /** Stage ADJUST: natural regeneration from a full food bar. */
    public void regain(EntityRegainHealthEvent event) {
        if (!dp.on(Feature.PLAYER_RULES) || !(event.getEntity() instanceof Player p)) return;
        if (event.getRegainReason() != EntityRegainHealthEvent.RegainReason.SATIATED) return;
        event.setAmount(DamageMath.regen(event.getAmount(), dp.effective(p).profile()));
    }

    /** Stage ADJUST: hunger drain. */
    public void exhaustion(EntityExhaustionEvent event) {
        if (!dp.on(Feature.PLAYER_RULES) || !(event.getEntity() instanceof Player p)) return;
        event.setExhaustion(DamageMath.exhaustion(event.getExhaustion(), dp.effective(p).profile()));
    }

    /** Stage OBSERVE: a mob that really spawned gets its attributes one tick later. */
    public void spawned(CreatureSpawnEvent event) {
        LivingEntity e = event.getEntity();
        dp.core.tasks().of(dp.host, "difficulty").entityLater(e, 1, () -> { if (e.isValid()) dp.mobs.apply(e, dp.mobProfile(e.getWorld())); });
    }

    /** Stage ADJUST: what the player keeps, by profile and by the keep-inventory option. */
    public void death(PlayerDeathEvent event) {
        if (!dp.on(Feature.DIFFICULTY)) return;
        if (event.getKeepInventory()) {
            Player player = event.getEntity();
            int kept = (int) java.util.Arrays.stream(player.getInventory().getContents()).filter(java.util.Objects::nonNull).count();
            dp.recordDeath(player, kept, event.getDrops().size(), new DeathLoss.Rules(true, true, 100, event.getKeepLevel() ? 100 : 0));
            return;
        }
        Player p = event.getEntity();
        long now = System.currentTimeMillis();
        DeathLoss.Rules r = dp.deathRules(p, now);
        if (r.keepsNothing()) { dp.recordDeath(p, 0, event.getDrops().size(), r); return; }
        dp.applyDeath(event, p, r, now);
    }

    DeathLoss.Rules deathRules(Player p, long now) {
        DeathLoss.Rules r = DeathLoss.Rules.NONE;
        if (dp.on(Feature.DEATH_RULES)) r = DeathLoss.Rules.of(dp.effective(p.getUniqueId(), p.getLocation(), true).profile());
        PlayerState s = dp.store.peek(p.getUniqueId());
        WorldSettings.World ws = dp.world(p.getWorld());
        if (s != null && dp.keepAllowed(p) && Switching.keepsOnDeath(s, now)) r = r.or(ws.keepMode().rules(ws.keepPercent()));
        return r;
    }

    void applyDeath(PlayerDeathEvent event, Player p, DeathLoss.Rules r, long now) {
        PlayerInventory inv = p.getInventory();
        ItemStack[] contents = inv.getContents();
        List<ItemStack> drops = event.getDrops();
        boolean[] used = new boolean[drops.size()];
        int[] dropOf = new int[contents.length];
        List<DeathLoss.Slot> slots = new ArrayList<>();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            dropOf[i] = -1;
            if (item == null || item.getType() == org.bukkit.Material.AIR || item.getAmount() <= 0) continue;
            int match = -1;
            for (int j = 0; j < drops.size() && match < 0; j++) if (!used[j] && drops.get(j) == item) match = j;
            for (int j = 0; j < drops.size() && match < 0; j++) if (!used[j] && item.equals(drops.get(j))) match = j;
            if (match >= 0) { used[match] = true; dropOf[i] = match; }
            slots.add(new DeathLoss.Slot(i, match >= 0));
        }
        int deaths = 0;
        try { deaths = p.getStatistic(org.bukkit.Statistic.DEATHS); } catch (RuntimeException | LinkageError ignored) { }
        DeathLoss.Plan plan = DeathLoss.plan(slots, r, DeathLoss.seed(p.getUniqueId(), deaths));
        if (plan.keepsAny()) {
            event.setKeepInventory(true);
            List<Integer> remove = new ArrayList<>();
            for (int slot : plan.kept()) if (dropOf[slot] >= 0) remove.add(dropOf[slot]);
            remove.sort(java.util.Comparator.reverseOrder());
            for (int index : remove) drops.remove(index);
            for (int slot : plan.lost()) inv.setItem(slot, null);
        }
        if (r.xpPercent() >= 100) { event.setKeepLevel(true); event.setDroppedExp(0); }
        else if (r.xpPercent() > 0) {
            int total;
            try { total = dp.core.compat().platform().calculateTotalExperiencePoints(p); } catch (RuntimeException | LinkageError e) { total = p.getTotalExperience(); }
            int kept = XpMath.kept(total, r.xpPercent());
            int level = XpMath.level(kept);
            event.setKeepLevel(false);
            event.setNewLevel(level);
            event.setNewExp(kept - XpMath.pointsForLevel(level));
            event.setNewTotalExp(kept);
            event.setDroppedExp((int) Math.round(event.getDroppedExp() * (100 - r.xpPercent()) / 100.0));
        }
        dp.recordDeath(p, plan.kept().size(), (int) slots.stream().filter(slot -> slot.candidate() && plan.lost().contains(slot.index())).count(), r);
    }

    void recordDeath(Player player, int kept, int lost, DeathLoss.Rules rules) {
        dp.store.get(player.getUniqueId()).lastDeath = new DifficultyPart.DeathReport(player.getUniqueId(), kept, lost, rules);
    }

    /**
     * Stage ADJUST: XP of a killed mob with the lowest factor of its contributors. With
     * {@code rewards.scale-with-player-damage} a bonus counts only by the share of the mob's max health the players took
     * off. The fraction an orb cannot pay is carried to the killer's next kill (or to the contributor whose factor
     * decided, when no counting player made the last hit).
     */
    public void mobDeath(EntityDeathEvent event) {
        if (event instanceof PlayerDeathEvent || event.getEntity() instanceof Player) return;
        LivingEntity mob = event.getEntity();
        long now = System.currentTimeMillis();
        UUID id = mob.getUniqueId();
        List<Double> factors = dp.contributors.factors(id, now);
        double playerDamage = dp.contributors.playerDamage(id, now);
        Player killer = mob.getKiller();
        UUID payee = killer != null && dp.contributors.counts(id, killer.getUniqueId(), now) ? killer.getUniqueId() : dp.contributors.lowest(id, now);
        dp.contributors.forget(id);
        if (!dp.on(Feature.DIFFICULTY) || !dp.on(Feature.REWARDS) || !dp.relational(mob)) return;
        boolean spawner;
        try { spawner = dp.core.compat().gameplay().fromMobSpawner(mob); } catch (RuntimeException | LinkageError e) { spawner = false; }
        double factor = Contributors.reward(factors, spawner ? 1.0 : dp.caps.xp());
        if (dp.scaleWithPlayerDamage) factor = Contributors.scaled(factor, Contributors.share(playerDamage, dp.maxHealth(mob)));
        int original = event.getDroppedExp();
        int paid = dp.xpCarry.pay(payee, original, factor, dp.caps);
        event.setDroppedExp(paid);
        if (payee != null) dp.recordKill(payee, original, paid, factors, factor);
    }

    void recordKill(UUID player, int base, int paid, List<Double> factors, double effective) {
        dp.store.get(player).lastKill = new DifficultyPart.KillReport(base, paid, List.copyOf(factors), effective);
    }
}
