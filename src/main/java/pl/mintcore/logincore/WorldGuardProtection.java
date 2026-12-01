package pl.mintcore.logincore;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.flags.StateFlag.State;
import java.util.logging.Level;
import org.bukkit.block.Block;
import org.bukkit.plugin.Plugin;

final class WorldGuardProtection {
   private final LoginCore plugin;
   private boolean warned;

   WorldGuardProtection(LoginCore plugin) {
      this.plugin = plugin;
   }

   boolean canBreak(Block block) {
      return this.isAllowed(block, Flags.BUILD, Flags.BLOCK_BREAK);
   }

   boolean canPlace(Block block) {
      return this.isAllowed(block, Flags.BUILD, Flags.BLOCK_PLACE);
   }

   private boolean isAllowed(Block block, StateFlag... flags) {
      Plugin worldGuard = this.plugin.getServer().getPluginManager().getPlugin("WorldGuard");
      if (worldGuard == null) {
         return true;
      } else if (!worldGuard.isEnabled()) {
         return false;
      } else {
         try {
            State state = WorldGuard.getInstance()
               .getPlatform()
               .getRegionContainer()
               .createQuery()
               .queryState(BukkitAdapter.adapt(block.getLocation()), null, flags);
            return state != State.DENY;
         } catch (LinkageError | RuntimeException var5) {
            if (!this.warned) {
               this.warned = true;
               this.plugin
                  .getLogger()
                  .log(Level.SEVERE, "Nie można sprawdzić ochrony WorldGuard; kopanie i stawianie bloków zostanie zablokowane dla tego bota.", (Throwable)var5);
            }

            return false;
         }
      }
   }
}
