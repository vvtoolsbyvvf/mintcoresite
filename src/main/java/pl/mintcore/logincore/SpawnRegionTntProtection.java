package pl.mintcore.logincore;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntitySpawnEvent;

final class SpawnRegionTntProtection implements Listener {
   private final LoginCore plugin;
   private final AtomicBoolean missingRegionWarningLogged = new AtomicBoolean();
   private final AtomicBoolean lookupFailureLogged = new AtomicBoolean();

   SpawnRegionTntProtection(LoginCore plugin) {
      this.plugin = plugin;
   }

   SpawnRegionTntProtection.RegionCheck regionCheck(World world) {
      if (!this.plugin.getConfig().getBoolean("security.tnt-protection.enabled", true)) {
         return null;
      } else {
         String regionId = this.plugin.getConfig().getString("security.tnt-protection.region", "spawn");
         if (regionId != null && !regionId.isBlank()) {
            try {
               RegionManager manager = WorldGuard.getInstance().getPlatform().getRegionContainer().get(BukkitAdapter.adapt(world));
               ProtectedRegion region = manager == null ? null : manager.getRegion(regionId);
               if (region == null) {
                  this.warnMissingRegion(
                     "Nie znaleziono regionu WorldGuard '" + regionId + "' w świecie " + world.getName() + "; ochrona TNT dla tego świata jest nieaktywna."
                  );
                  return null;
               } else {
                  return (x, y, z) -> this.contains(region, x, y, z);
               }
            } catch (LinkageError | RuntimeException var5) {
               if (this.lookupFailureLogged.compareAndSet(false, true)) {
                  this.plugin.getLogger().log(Level.SEVERE, "Nie można sprawdzić regionu WorldGuard dla ochrony TNT.", (Throwable)var5);
               }

               return (x, y, z) -> true;
            }
         } else {
            this.warnMissingRegion("Nie skonfigurowano identyfikatora regionu WorldGuard dla ochrony TNT.");
            return null;
         }
      }
   }

   boolean isInProtectedRegion(Location location) {
      if (location.getWorld() == null) {
         return false;
      } else {
         SpawnRegionTntProtection.RegionCheck check = this.regionCheck(location.getWorld());
         return check != null && check.contains(location.getBlockX(), location.getBlockY(), location.getBlockZ());
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onTntPlace(BlockPlaceEvent event) {
      if (event.getBlockPlaced().getType() == Material.TNT && this.isInProtectedRegion(event.getBlockPlaced().getLocation())) {
         event.setCancelled(true);
         event.getPlayer()
            .sendMessage(
               LoginListener.text(
                  this.plugin.getConfig().getString("security.tnt-protection.denied-message", "&cNie możesz stawiać TNT w chronionym regionie spawn.")
               )
            );
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onTntDispense(BlockDispenseEvent event) {
      if (event.getItem().getType() == Material.TNT) {
         if (event.getBlock().getBlockData() instanceof Directional directional) {
            Block var4 = event.getBlock().getRelative(directional.getFacing());
            if (this.isInProtectedRegion(var4.getLocation())) {
               event.setCancelled(true);
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onTntSpawn(EntitySpawnEvent event) {
      if (event.getEntity() instanceof TNTPrimed && this.isInProtectedRegion(event.getLocation())) {
         event.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onTntExplosion(EntityExplodeEvent event) {
      if (event.getEntity() instanceof TNTPrimed) {
         Location location = event.getLocation();
         if (location.getWorld() != null) {
            SpawnRegionTntProtection.RegionCheck check = this.regionCheck(location.getWorld());
            if (check != null) {
               if (check.contains(location.getBlockX(), location.getBlockY(), location.getBlockZ())) {
                  event.setCancelled(true);
               } else {
                  event.blockList().removeIf(block -> check.contains(block.getX(), block.getY(), block.getZ()));
               }
            }
         }
      }
   }

   private boolean contains(ProtectedRegion region, int x, int y, int z) {
      try {
         return region.contains(x, y, z);
      } catch (LinkageError | RuntimeException var6) {
         if (this.lookupFailureLogged.compareAndSet(false, true)) {
            this.plugin.getLogger().log(Level.SEVERE, "Błąd podczas sprawdzania granic regionu WorldGuard; TNT zostanie zablokowane.", (Throwable)var6);
         }

         return true;
      }
   }

   private void warnMissingRegion(String message) {
      if (this.missingRegionWarningLogged.compareAndSet(false, true)) {
         this.plugin.getLogger().warning(message);
      }
   }

   @FunctionalInterface
   interface RegionCheck {
      boolean contains(int var1, int var2, int var3);
   }
}
