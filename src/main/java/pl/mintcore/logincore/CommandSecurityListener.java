package pl.mintcore.logincore;

import org.bukkit.command.CommandSender;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;

final class CommandSecurityListener implements Listener {
   private final LoginCore plugin;

   CommandSecurityListener(LoginCore plugin) {
      this.plugin = plugin;
   }

   @EventHandler(
      priority = EventPriority.HIGHEST
   )
   public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
      if (CommandSecurityPolicy.shouldBlock(event.getMessage(), true)) {
         event.setCancelled(true);
         this.deny(event.getPlayer());
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST
   )
   public void onServerCommand(ServerCommandEvent event) {
      if (CommandSecurityPolicy.shouldBlock(event.getCommand(), false)) {
         event.setCancelled(true);
         this.deny(event.getSender());
      }
   }

   private void deny(CommandSender sender) {
      sender.sendMessage(
         LoginListener.text(this.plugin.getConfig().getString("security.command-denied-message", "&cTa komenda jest zablokowana przez zabezpieczenia serwera."))
      );
   }
}
