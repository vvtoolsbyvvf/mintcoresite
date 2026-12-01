package pl.mintcore.logincore;

import java.util.List;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

final class MintSzafkaCommand implements CommandExecutor, TabCompleter {
   private final LoginCore plugin;

   MintSzafkaCommand(LoginCore plugin) {
      this.plugin = plugin;
   }

   @Override
   public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
      if (args.length > 1 || (args.length == 1 && !args[0].equalsIgnoreCase("give"))) {
         sender.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Użycie: /mintszafka [give]"));
         return true;
      }
      if (!(sender instanceof Player player)) {
         sender.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Ta komenda jest dostępna tylko dla gracza."));
         return true;
      }
      if (!this.plugin.getPetWardrobeService().openGiveMenu(player)) {
         sender.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się otworzyć szafki. Sprawdź log serwera."));
      }
      return true;
   }

   @Override
   public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
      return args.length == 1 && sender.hasPermission("mintcore.szafka.admin")
         ? List.of("give").stream().filter(option -> option.startsWith(args[0].toLowerCase())).toList()
         : List.of();
   }
}
