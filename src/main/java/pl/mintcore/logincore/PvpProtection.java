package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.bossbar.BossBar.Color;
import net.kyori.adventure.bossbar.BossBar.Overlay;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.Particle.DustOptions;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

public final class PvpProtection implements Listener {
   private final LoginCore plugin;
   private final Map<UUID, BossBar> bossBars = new HashMap<>();
   private final Map<UUID, ArmorStand> nameLabels = new HashMap<>();
   private final Map<UUID, Long> protectionStartedAt = new HashMap<>();
   private final Set<UUID> expired = new HashSet<>();
   private final Set<UUID> authenticated = new HashSet<>();
   private BukkitTask updateTask;

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP2"},
      justification = "The service uses its owning Bukkit plugin lifecycle and configuration."
   )
   public PvpProtection(LoginCore plugin) {
      this.plugin = plugin;
   }

   public void start() {
      this.updateTask = Bukkit.getScheduler().runTaskTimer(this.plugin, this::updatePlayers, 1L, 1L);
   }

   public void reload() {
      this.updatePlayers();
   }

   public void authenticated(Player player, boolean firstJoin) {
      UUID uuid = player.getUniqueId();
      this.authenticated.add(uuid);
      long remaining = this.plugin.getProtectionRemaining(uuid);
      if (firstJoin && remaining < 0L) {
         remaining = this.protectionDurationMillis();
         this.plugin.setProtectionRemaining(uuid, remaining);
      }

      if (firstJoin) {
         this.plugin.consumeProtectionEligibility(uuid);
      }

      if (remaining > 0L) {
         this.protectionStartedAt.put(uuid, System.currentTimeMillis());
      }

      this.updatePlayer(player, System.currentTimeMillis());
   }

   public boolean isProtected(Player player) {
      return !this.plugin.getConfig().getBoolean("pvp-protection.enabled", true)
         ? false
         : this.remainingMillis(player.getUniqueId(), System.currentTimeMillis()) > 0L;
   }

   public void setProtection(Player player, long durationMillis) {
      UUID uuid = player.getUniqueId();
      long duration = Math.max(1L, durationMillis);
      this.protectionStartedAt.put(uuid, System.currentTimeMillis());
      this.plugin.setProtectionRemaining(uuid, duration);
      this.authenticated.add(uuid);
      this.expired.remove(uuid);
      this.updatePlayer(player, System.currentTimeMillis());
   }

   public void removeProtection(Player player) {
      UUID uuid = player.getUniqueId();
      this.protectionStartedAt.remove(uuid);
      this.plugin.setProtectionRemaining(uuid, 0L);
      this.expired.remove(uuid);
      this.removeVisuals(player);
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onDamage(EntityDamageByEntityEvent event) {
      if (event.getEntity() instanceof Player victim) {
         Player attacker = this.attackingPlayer(event.getDamager());
         if (attacker != null && (this.isProtected(attacker) || this.isProtected(victim))) {
            event.setCancelled(true);
         }
      }
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent event) {
      this.updatePlayer(event.getPlayer(), System.currentTimeMillis());
   }

   @EventHandler
   public void onWorldChange(PlayerChangedWorldEvent event) {
      this.updatePlayer(event.getPlayer(), System.currentTimeMillis());
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent event) {
      UUID uuid = event.getPlayer().getUniqueId();
      this.persistRemaining(uuid, System.currentTimeMillis());
      this.authenticated.remove(uuid);
      this.protectionStartedAt.remove(uuid);
      this.removeVisuals(event.getPlayer());
   }

   public void shutdown() {
      if (this.updateTask != null) {
         this.updateTask.cancel();
      }

      long now = System.currentTimeMillis();

      for (Player player : Bukkit.getOnlinePlayers()) {
         this.persistRemaining(player.getUniqueId(), now);
         this.removeVisuals(player);
      }
   }

   private void updatePlayers() {
      long now = System.currentTimeMillis();

      for (Player player : Bukkit.getOnlinePlayers()) {
         this.updatePlayer(player, now);
      }
   }

   private void updatePlayer(Player player, long now) {
      UUID uuid = player.getUniqueId();
      if (this.authenticated.contains(uuid) && this.protectionStartedAt.containsKey(uuid)) {
         long duration = this.protectionDurationMillis();
         long remaining = this.remainingMillis(uuid, now);
         if (this.plugin.getConfig().getBoolean("pvp-protection.enabled", true) && remaining > 0L) {
            this.expired.remove(uuid);
            this.updateBossBar(player, remaining, duration);
            this.updateNameLabel(player);
         } else {
            this.removeVisuals(player);
            if (remaining <= 0L && this.protectionStartedAt.remove(uuid) != null) {
               this.plugin.setProtectionRemaining(uuid, 0L);
               if (this.expired.add(uuid)) {
                  this.showExpiryParticles(player);
               }
            }
         }
      } else {
         this.removeVisuals(player);
      }
   }

   private void updateBossBar(Player player, long remaining, long duration) {
      UUID uuid = player.getUniqueId();
      String proxyWorld = this.plugin.getConfig().getString("proxy.world", "proxy");
      if (isProxyWorld(player, proxyWorld)) {
         BossBar oldBar = this.bossBars.remove(uuid);
         if (oldBar != null) {
            player.hideBossBar(oldBar);
         }
      } else {
         boolean newBar = !this.bossBars.containsKey(uuid);
         BossBar bar = this.bossBars.computeIfAbsent(uuid, ignored -> BossBar.bossBar(LoginListener.text(""), 1.0F, Color.PINK, Overlay.PROGRESS));
         long minutes = Math.max(1L, (remaining + 59999L) / 60000L);
         String title = this.plugin
            .getConfig()
            .getString("pvp-protection.bossbar-title", "&#FF0000&lᴘᴏѕɪᴀᴅᴀѕᴢ &nᴏᴄʜʀᴏɴᴇ &#FF0000&lᴘᴠᴘ ᴊᴇѕᴢᴄᴢᴇ ᴘʀᴢᴇᴢ &#FF0000{minutes}");
         bar.name(LoginListener.text(title == null ? "" : title.replace("{minutes}", Long.toString(minutes))));
         bar.progress((float)Math.max(0.0, Math.min(1.0, (double)remaining / duration)));
         if (newBar) {
            player.showBossBar(bar);
         }
      }
   }

   static boolean isProxyWorld(Player player, String proxyWorld) {
      return proxyWorld != null && player.getWorld().getName().equalsIgnoreCase(proxyWorld);
   }

   private void updateNameLabel(Player player) {
      UUID uuid = player.getUniqueId();
      ArmorStand label = this.nameLabels.get(uuid);
      Location location = player.getLocation().add(0.0, 2.25, 0.0);
      if (label != null && label.isValid()) {
         if (label.getWorld() != player.getWorld() || label.getLocation().distanceSquared(location) > 0.04) {
            label.teleport(location);
         }
      } else {
         World world = player.getWorld();
         label = (ArmorStand)world.spawn(
            location,
            ArmorStand.class,
            stand -> {
               stand.setInvisible(true);
               stand.setMarker(true);
               stand.setGravity(false);
               stand.setInvulnerable(true);
               stand.setSilent(true);
               stand.setPersistent(false);
               stand.setCollidable(false);
               stand.setCustomNameVisible(true);
               stand.customName(
                  LoginListener.text(this.plugin.getConfig().getString("pvp-protection.name-label", "&#FF0000\ud83d\udee1 ᴏᴄʜʀᴏɴᴀ ᴘᴠᴘ \ud83d\udee1"))
               );
            }
         );
         this.nameLabels.put(uuid, label);
      }
   }

   private void removeVisuals(Player player) {
      UUID uuid = player.getUniqueId();
      BossBar bar = this.bossBars.remove(uuid);
      if (bar != null) {
         player.hideBossBar(bar);
      }

      ArmorStand label = this.nameLabels.remove(uuid);
      if (label != null && label.isValid()) {
         label.remove();
      }
   }

   private void showExpiryParticles(final Player player) {
      final BukkitTask[] task = new BukkitTask[1];
      task[0] = Bukkit.getScheduler().runTaskTimer(this.plugin, new Runnable() {
         private int remaining = 40;

         @Override
         public void run() {
            if (!player.isOnline()) {
               task[0].cancel();
            } else {
               Location center = player.getLocation().add(0.0, 1.0, 0.0);
               player.getWorld().spawnParticle(Particle.DUST, center, 18, 0.45, 0.65, 0.45, new DustOptions(org.bukkit.Color.RED, 1.2F));
               this.remaining -= 2;
               if (this.remaining <= 0) {
                  task[0].cancel();
               }
            }
         }
      }, 0L, 2L);
   }

   private long protectionDurationMillis() {
      return Math.max(1L, this.plugin.getConfig().getLong("pvp-protection.duration-minutes", 30L)) * 60000L;
   }

   private long remainingMillis(UUID uuid, long now) {
      Long startedAt = this.protectionStartedAt.get(uuid);
      return startedAt == null ? this.plugin.getProtectionRemaining(uuid) : this.plugin.getProtectionRemaining(uuid) - (now - startedAt);
   }

   private void persistRemaining(UUID uuid, long now) {
      if (this.protectionStartedAt.containsKey(uuid)) {
         this.plugin.setProtectionRemaining(uuid, this.remainingMillis(uuid, now));
      }
   }

   private Player attackingPlayer(Entity damager) {
      if (damager instanceof Player player) {
         return player;
      } else {
         return damager instanceof Projectile projectile && projectile.getShooter() instanceof Player player ? player : null;
      }
   }
}
