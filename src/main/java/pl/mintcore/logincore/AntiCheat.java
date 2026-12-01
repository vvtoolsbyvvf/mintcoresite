package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;

public final class AntiCheat implements Listener {
   private static final int HISTORY_LIMIT = 30;
   private final LoginCore plugin;
   private final Map<UUID, AntiCheat.FastPlaceState> fastPlace = new HashMap<>();
   private final Map<UUID, Integer> reachViolations = new HashMap<>();
   private final Map<UUID, Long> lastAlerts = new HashMap<>();
   private final Map<UUID, Deque<AntiCheat.BoxSnapshot>> positionHistory = new HashMap<>();
   private BukkitTask historyTask;

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP2"},
      justification = "The service uses its owning Bukkit plugin lifecycle and configuration."
   )
   public AntiCheat(LoginCore plugin) {
      this.plugin = plugin;
   }

   public void start() {
      this.historyTask = Bukkit.getScheduler().runTaskTimer(this.plugin, this::recordPositions, 1L, 1L);
   }

   public void reload() {
      if (!this.enabled()) {
         this.fastPlace.clear();
         this.reachViolations.clear();
      }
   }

   public void shutdown() {
      if (this.historyTask != null) {
         this.historyTask.cancel();
      }

      this.fastPlace.clear();
      this.reachViolations.clear();
      this.lastAlerts.clear();
      this.positionHistory.clear();
   }

   public boolean enabled() {
      return this.plugin.getConfig().getBoolean("anticheat.enabled", true);
   }

   public void setEnabled(boolean enabled) {
      this.plugin.getConfig().set("anticheat.enabled", enabled);
      this.plugin.saveConfig();
      this.reload();
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onBlockPlace(BlockPlaceEvent event) {
      if (this.enabled() && this.plugin.getConfig().getBoolean("anticheat.fastplace.enabled", true)) {
         Player player = event.getPlayer();
         long now = System.nanoTime();
         AntiCheat.FastPlaceState state = this.fastPlace.computeIfAbsent(player.getUniqueId(), ignored -> new AntiCheat.FastPlaceState());
         long threshold = Math.max(1L, this.plugin.getConfig().getLong("anticheat.fastplace.threshold-ms", 150L)) * 1000000L;
         if (state.lastPlaceNanos != 0L && now - state.lastPlaceNanos < threshold) {
            state.violations++;
            state.consecutiveFastPlaces++;
            int required = Math.max(1, this.plugin.getConfig().getInt("anticheat.fastplace.violations-to-cancel", 3));
            if (state.violations >= required && state.consecutiveFastPlaces >= required) {
               event.setCancelled(true);
               this.alert(player, "FastPlace", state.consecutiveFastPlaces);
            }
         } else {
            state.violations = Math.max(0, state.violations - Math.max(1, this.plugin.getConfig().getInt("anticheat.fastplace.decay", 1)));
            state.consecutiveFastPlaces = 0;
         }

         state.lastPlaceNanos = now;
         if (state.violations == 0 && state.consecutiveFastPlaces == 0) {
            this.fastPlace.remove(player.getUniqueId());
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGH,
      ignoreCancelled = true
   )
   public void onMelee(EntityDamageByEntityEvent event) {
      if (this.enabled()
         && this.plugin.getConfig().getBoolean("anticheat.reach.enabled", true)
         && event.getCause() == DamageCause.ENTITY_ATTACK
         && event.getDamager() instanceof Player attacker
         && event.getEntity() instanceof Player target) {
         AntiCheat.BoxSnapshot targetBox = this.historicalBox(attacker, target);
         double distance = targetBox.distanceFrom(attacker.getEyeLocation());
         double threshold = this.plugin.getConfig().getDouble("anticheat.reach.maximum-distance", 3.15);
         UUID uuid = attacker.getUniqueId();
         if (distance > threshold) {
            int violations = this.reachViolations.merge(uuid, 1, Integer::sum);
            int required = Math.max(1, this.plugin.getConfig().getInt("anticheat.reach.violations-to-cancel", 3));
            if (violations >= required) {
               event.setCancelled(true);
               this.alert(attacker, "Reach", violations);
            }
         } else {
            int decay = Math.max(1, this.plugin.getConfig().getInt("anticheat.reach.decay", 1));
            int remaining = Math.max(0, this.reachViolations.getOrDefault(uuid, 0) - decay);
            if (remaining == 0) {
               this.reachViolations.remove(uuid);
            } else {
               this.reachViolations.put(uuid, remaining);
            }
         }
      }
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent event) {
      UUID uuid = event.getPlayer().getUniqueId();
      this.fastPlace.remove(uuid);
      this.reachViolations.remove(uuid);
      this.lastAlerts.remove(uuid);
      this.positionHistory.remove(uuid);
   }

   private void recordPositions() {
      for (Player player : Bukkit.getOnlinePlayers()) {
         Deque<AntiCheat.BoxSnapshot> history = this.positionHistory.computeIfAbsent(player.getUniqueId(), ignored -> new ArrayDeque<>());
         history.addLast(AntiCheat.BoxSnapshot.capture(player));

         while (history.size() > 30) {
            history.removeFirst();
         }
      }
   }

   private AntiCheat.BoxSnapshot historicalBox(Player attacker, Player target) {
      Deque<AntiCheat.BoxSnapshot> history = this.positionHistory.get(target.getUniqueId());
      if (history != null && !history.isEmpty()) {
         int ping = (Math.max(0, attacker.getPing()) + Math.max(0, target.getPing())) / 2;
         int age = Math.min(29, (ping + 49) / 50);
         Iterator<AntiCheat.BoxSnapshot> snapshots = history.descendingIterator();
         AntiCheat.BoxSnapshot snapshot = null;

         for (int index = 0; snapshots.hasNext() && index <= age; index++) {
            snapshot = snapshots.next();
         }

         return snapshot != null && snapshot.worldId().equals(attacker.getWorld().getUID()) ? snapshot : AntiCheat.BoxSnapshot.capture(target);
      } else {
         return AntiCheat.BoxSnapshot.capture(target);
      }
   }

   private void alert(Player suspected, String check, int count) {
      long now = System.currentTimeMillis();
      long previous = this.lastAlerts.getOrDefault(suspected.getUniqueId(), 0L);
      if (now - previous >= 2000L) {
         this.lastAlerts.put(suspected.getUniqueId(), now);
         String configuredPrefix = this.plugin.getConfig().getString("anticheat.prefix", "");
         String prefix = configuredPrefix == null ? "" : configuredPrefix;
         Component message = LoginListener.text(
               prefix + "&cGracz &f" + suspected.getName() + " &cprawdopodobnie używa &f" + check + " &c(" + count + ") &akliknij, aby się przeteleportować."
            )
            .clickEvent(ClickEvent.runCommand("/mintcore teleport " + suspected.getName()))
            .hoverEvent(HoverEvent.showText(LoginListener.text("&aTeleportuj do " + suspected.getName())));

         for (Player viewer : Bukkit.getOnlinePlayers()) {
            if (MintCorePermissions.has(viewer, "mintcore.ac.alerts")) {
               viewer.sendMessage(message);
            }
         }
      }
   }

   private record BoxSnapshot(UUID worldId, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
      private static AntiCheat.BoxSnapshot capture(Player player) {
         BoundingBox box = player.getBoundingBox();
         return new AntiCheat.BoxSnapshot(player.getWorld().getUID(), box.getMinX(), box.getMinY(), box.getMinZ(), box.getMaxX(), box.getMaxY(), box.getMaxZ());
      }

      private double distanceFrom(Location point) {
         double nearestX = clamp(point.getX(), this.minX, this.maxX);
         double nearestY = clamp(point.getY(), this.minY, this.maxY);
         double nearestZ = clamp(point.getZ(), this.minZ, this.maxZ);
         return Math.sqrt(point.distanceSquared(new Location(point.getWorld(), nearestX, nearestY, nearestZ)));
      }

      private static double clamp(double value, double min, double max) {
         return Math.max(min, Math.min(max, value));
      }
   }

   private static final class FastPlaceState {
      private long lastPlaceNanos;
      private int violations;
      private int consecutiveFastPlaces;
   }
}
