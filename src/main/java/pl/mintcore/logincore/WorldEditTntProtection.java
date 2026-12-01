package pl.mintcore.logincore;

import com.google.common.eventbus.Subscribe;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.EditSession.Stage;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.event.extent.EditSessionEvent;
import com.sk89q.worldedit.extent.AbstractDelegateExtent;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.world.block.BlockStateHolder;
import com.sk89q.worldedit.world.block.BlockTypes;
import java.util.logging.Level;
import org.bukkit.World;

final class WorldEditTntProtection {
   private static WorldEditTntProtection registered;
   private final SpawnRegionTntProtection protection;

   private WorldEditTntProtection(SpawnRegionTntProtection protection) {
      this.protection = protection;
   }

   static void register(LoginCore plugin, SpawnRegionTntProtection protection) {
      unregister();
      WorldEditTntProtection listener = new WorldEditTntProtection(protection);

      try {
         WorldEdit.getInstance().getEventBus().register(listener);
         registered = listener;
         plugin.getLogger().info("Ochrona TNT regionu WorldGuard jest aktywna dla WorldEdit/FAWE.");
      } catch (LinkageError | RuntimeException var4) {
         plugin.getLogger().log(Level.SEVERE, "Nie udało się podłączyć ochrony TNT do WorldEdit/FAWE.", (Throwable)var4);
      }
   }

   static void unregister() {
      if (registered != null) {
         WorldEdit.getInstance().getEventBus().unregister(registered);
         registered = null;
      }
   }

   @Subscribe
   public void onEditSession(EditSessionEvent event) {
      if (event.getWorld() != null && (event.getStage() == Stage.BEFORE_CHANGE || event.getStage() == Stage.BEFORE_HISTORY)) {
         World world = BukkitAdapter.adapt(event.getWorld());
         final SpawnRegionTntProtection.RegionCheck regionCheck = this.protection.regionCheck(world);
         if (regionCheck != null) {
            event.setExtent(
               new AbstractDelegateExtent(event.getExtent()) {
                  public <T extends BlockStateHolder<T>> boolean setBlock(BlockVector3 location, T block) throws WorldEditException {
                     return block.getBlockType() == BlockTypes.TNT && regionCheck.contains(location.x(), location.y(), location.z())
                        ? false
                        : super.setBlock(location, block);
                  }
               }
            );
         }
      }
   }
}
