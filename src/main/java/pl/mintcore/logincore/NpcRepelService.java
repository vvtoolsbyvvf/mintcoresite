package pl.mintcore.logincore;

import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

final class NpcRepelService implements Listener {
   private static final double MAX_TARGET_DISTANCE = 8.0;
   private static final double REPEL_RADIUS = 2.0;
   private static final double MAX_REPEL_SPEED = 0.28;
   private static final Component BLOCKED_SUBTITLE = LoginListener.text("&#FF0000ɴɪᴇ ᴍᴏżᴇѕ ѕᴛᴀć ᴡ ɴᴘᴄ");
   private final LoginCore plugin;
   private final Set<UUID> feedbackShown = new HashSet<>();
   private FancyNpcsBridge fancyNpcs;
   private boolean fancyNpcsUnavailableLogged;

   NpcRepelService(LoginCore plugin) {
      this.plugin = plugin;
   }

   enum Result {
      ENABLED,
      ALREADY_ENABLED,
      DISABLED,
      NOT_ENABLED,
      NO_TARGET,
      FANCY_NPCS_UNAVAILABLE,
      SAVE_FAILED
   }

   Result configure(Player player, boolean enabled) {
      FancyNpcsBridge bridge = this.fancyNpcs();
      if (bridge == null) {
         return Result.FANCY_NPCS_UNAVAILABLE;
      }

      Object npc = this.findLookedAtNpc(player, bridge);
      if (npc == null) {
         return Result.NO_TARGET;
      }

      String id = bridge.id(npc);
      if (enabled) {
         if (this.plugin.hasNpcRepelId(id)) {
            return Result.ALREADY_ENABLED;
         }
         return this.plugin.addNpcRepelId(id) ? Result.ENABLED : Result.SAVE_FAILED;
      }

      if (!this.plugin.hasNpcRepelId(id)) {
         return Result.NOT_ENABLED;
      }
      return this.plugin.removeNpcRepelId(id) ? Result.DISABLED : Result.SAVE_FAILED;
   }

   @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
   public void onPlayerMove(PlayerMoveEvent event) {
      Location from = event.getFrom();
      Location to = event.getTo();
      if (to == null || samePosition(from, to)) {
         return;
      }

      var protectedNpcIds = this.plugin.getNpcRepelIds();
      if (protectedNpcIds.isEmpty()) {
         this.feedbackShown.remove(event.getPlayer().getUniqueId());
         return;
      }

      FancyNpcsBridge bridge = this.fancyNpcs();
      if (bridge == null) {
         return;
      }

      boolean verticalMovement = Math.abs(to.getY() - from.getY()) > 1.0E-4;
      Location nearestNpc = null;
      double nearestDistanceSquared = REPEL_RADIUS * REPEL_RADIUS;
      for (String id : protectedNpcIds) {
         Object npc = bridge.find(id);
         if (npc == null) {
            continue;
         }

         Location npcLocation = bridge.location(npc);
         if (npcLocation == null || npcLocation.getWorld() != to.getWorld()) {
            continue;
         }

         double distanceSquared = horizontalDistanceSquared(to, npcLocation);
         if (this.overlapsNpc(event.getPlayer(), from, to, npcLocation)
            && !verticalMovement
            && distanceSquared <= horizontalDistanceSquared(from, npcLocation) + 1.0E-4) {
            event.setTo(from);
            this.repel(event.getPlayer(), from, npcLocation, true);
            return;
         }

         if (distanceSquared < nearestDistanceSquared) {
            nearestDistanceSquared = distanceSquared;
            nearestNpc = npcLocation;
         }
      }

      if (nearestNpc != null) {
         this.repel(event.getPlayer(), to, nearestNpc, false);
      } else {
         this.feedbackShown.remove(event.getPlayer().getUniqueId());
      }
   }

   @EventHandler
   public void onPlayerQuit(PlayerQuitEvent event) {
      this.feedbackShown.remove(event.getPlayer().getUniqueId());
   }

   void shutdown() {
      this.feedbackShown.clear();
   }

   private Object findLookedAtNpc(Player player, FancyNpcsBridge bridge) {
      Location eye = player.getEyeLocation();
      Vector direction = eye.getDirection().normalize();
      double maxDistance = MAX_TARGET_DISTANCE;
      RayTraceResult blockHit = player.rayTraceBlocks(MAX_TARGET_DISTANCE);
      if (blockHit != null) {
         maxDistance = eye.toVector().distance(blockHit.getHitPosition());
      }
      if (maxDistance <= 0.0) {
         return null;
      }

      Object closestNpc = null;
      double closestDistance = maxDistance;
      for (Object npc : bridge.allNpcs()) {
         Location location = bridge.location(npc);
         if (location == null || location.getWorld() != player.getWorld()) {
            continue;
         }

         BoundingBox hitbox = BoundingBox.of(
            new Vector(location.getX() - 0.35, location.getY(), location.getZ() - 0.35),
            new Vector(location.getX() + 0.35, location.getY() + 1.9, location.getZ() + 0.35)
         );
         RayTraceResult hit = hitbox.rayTrace(eye.toVector(), direction, closestDistance);
         if (hit != null) {
            closestDistance = eye.toVector().distance(hit.getHitPosition());
            closestNpc = npc;
         }
      }
      return closestNpc;
   }

   private void repel(Player player, Location playerLocation, Location npcLocation, boolean blocked) {
      Vector direction = new Vector(
         playerLocation.getX() - npcLocation.getX(),
         0.0,
         playerLocation.getZ() - npcLocation.getZ()
      );
      if (direction.lengthSquared() < 1.0E-6) {
         direction = playerLocation.getDirection().setY(0.0).multiply(-1.0);
      }
      if (direction.lengthSquared() < 1.0E-6) {
         direction = new Vector(1.0, 0.0, 0.0);
      }
      double distance = Math.min(REPEL_RADIUS, Math.sqrt(horizontalDistanceSquared(playerLocation, npcLocation)));
      double falloff = 1.0 - distance / REPEL_RADIUS;
      Vector impulse = direction.normalize().multiply(blocked ? 0.06 : 0.01 + 0.045 * falloff);
      Vector velocity = player.getVelocity();
      Vector horizontalVelocity = new Vector(velocity.getX() + impulse.getX(), 0.0, velocity.getZ() + impulse.getZ());
      if (horizontalVelocity.lengthSquared() > MAX_REPEL_SPEED * MAX_REPEL_SPEED) {
         horizontalVelocity.normalize().multiply(MAX_REPEL_SPEED);
      }
      player.setVelocity(new Vector(horizontalVelocity.getX(), velocity.getY(), horizontalVelocity.getZ()));

      if (blocked && this.feedbackShown.add(player.getUniqueId())) {
         player.showTitle(Title.title(Component.empty(), BLOCKED_SUBTITLE, Title.Times.times(
            Duration.ZERO,
            Duration.ofMillis(1200),
            Duration.ofMillis(200)
         )));
         player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0F, 1.0F);
      }
   }

   private boolean overlapsNpc(Player player, Location from, Location to, Location npcLocation) {
      BoundingBox current = player.getBoundingBox();
      double offsetX = to.getX() - from.getX();
      double offsetY = to.getY() - from.getY();
      double offsetZ = to.getZ() - from.getZ();
      BoundingBox destination = new BoundingBox(
         current.getMinX() + offsetX,
         current.getMinY() + offsetY,
         current.getMinZ() + offsetZ,
         current.getMaxX() + offsetX,
         current.getMaxY() + offsetY,
         current.getMaxZ() + offsetZ
      );
      BoundingBox npc = BoundingBox.of(
         new Vector(npcLocation.getX() - 0.35, npcLocation.getY(), npcLocation.getZ() - 0.35),
         new Vector(npcLocation.getX() + 0.35, npcLocation.getY() + 1.9, npcLocation.getZ() + 0.35)
      );
      return destination.overlaps(npc);
   }

   private FancyNpcsBridge fancyNpcs() {
      if (this.fancyNpcs != null) {
         return this.fancyNpcs;
      }
      if (this.fancyNpcsUnavailableLogged) {
         return null;
      }

      try {
         this.fancyNpcs = new FancyNpcsBridge(this.plugin);
         return this.fancyNpcs;
      } catch (IllegalStateException exception) {
         if (!this.fancyNpcsUnavailableLogged) {
            this.plugin.getLogger().log(Level.SEVERE, "Ochrona odpychania NPC wymaga działającego FancyNpcs API.", exception);
            this.fancyNpcsUnavailableLogged = true;
         }
         return null;
      }
   }

   private static double horizontalDistanceSquared(Location first, Location second) {
      double dx = first.getX() - second.getX();
      double dz = first.getZ() - second.getZ();
      return dx * dx + dz * dz;
   }

   private static boolean samePosition(Location first, Location second) {
      return first.getWorld() == second.getWorld()
         && first.getX() == second.getX()
         && first.getY() == second.getY()
         && first.getZ() == second.getZ();
   }
}
