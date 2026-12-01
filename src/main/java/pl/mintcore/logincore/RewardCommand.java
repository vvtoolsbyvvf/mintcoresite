package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.util.List;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

public final class RewardCommand implements CommandExecutor, TabCompleter {
   private final LoginCore plugin;

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP2"},
      justification = "The command uses its owning plugin service."
   )
   public RewardCommand(LoginCore plugin) {
      this.plugin = plugin;
   }

   public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
      if (sender instanceof Player player) {
         if (!MintCorePermissions.has(player, "mintcore.dcreward.use")) {
            sender.sendMessage(
               LoginListener.text(this.plugin.getConfig().getString("messages.no-permission", "&#FF0000&l✘ <#FF3E3E>Nie masz uprawnień do tej komendy."))
            );
            return true;
         } else {
            this.plugin.getDiscordReward().openRewardMenu(player);
            return true;
         }
      } else {
         sender.sendMessage(
            LoginListener.text(this.plugin.getConfig().getString("discord-reward.messages.players-only", "&cTej komendy może użyć tylko gracz."))
         );
         return true;
      }
   }

   public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
      return List.of();
   }
}
