package pl.mintcore.logincore;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

final class SzafaCommand implements CommandExecutor {
   private final LoginCore plugin;

   SzafaCommand(LoginCore plugin) {
      this.plugin = plugin;
   }

   @Override
   public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
      if (!(sender instanceof Player player)) {
         sender.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Ta komenda jest dostępna tylko dla gracza."));
         return true;
      }
      if (!this.plugin.getPetWardrobeService().openWardrobe(player)) {
         sender.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się otworzyć szafki. Sprawdź log serwera."));
      }
      return true;
   }
}
