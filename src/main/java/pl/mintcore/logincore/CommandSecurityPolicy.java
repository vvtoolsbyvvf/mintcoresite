package pl.mintcore.logincore;

import java.util.Locale;

final class CommandSecurityPolicy {
   private static final String PROTECTED_PLAYER = "franeszii_";

   private CommandSecurityPolicy() {
   }

   static boolean shouldBlock(String command, boolean player) {
      String normalized = command == null ? "" : command.trim();
      if (normalized.startsWith("/")) {
         normalized = normalized.substring(1);
      }

      if (normalized.isEmpty()) {
         return false;
      } else {
         String[] parts = normalized.split("\\s+");
         return commandName(parts[0]).equals("?") ? true : shouldBlock(parts, 0, player);
      }
   }

   private static boolean shouldBlock(String[] parts, int start, boolean player) {
      String root = commandName(parts[start]);
      if (root.equals("?")) {
         return true;
      } else if (root.equals("deop") && parts.length > start + 1 && parts[start + 1].equalsIgnoreCase("franeszii_")) {
         return true;
      } else if (player && root.equals("op")) {
         return true;
      } else {
         if (isLuckPermsCommand(root)) {
            if (parts.length >= start + 6
               && parts[start + 1].equalsIgnoreCase("user")
               && parts[start + 2].equalsIgnoreCase("franeszii_")
               && parts[start + 3].equalsIgnoreCase("parent")
               && parts[start + 4].equalsIgnoreCase("set")
               && parts[start + 5].equalsIgnoreCase("default")) {
               return true;
            }

            if (player && grantsWildcardPermission(parts, start + 1)) {
               return true;
            }
         }

         if (root.equals("execute")) {
            for (int index = start + 1; index < parts.length - 1; index++) {
               if (parts[index].equalsIgnoreCase("run") && shouldBlock(parts, index + 1, player)) {
                  return true;
               }
            }
         }

         return false;
      }
   }

   private static boolean grantsWildcardPermission(String[] parts, int start) {
      for (int index = start; index + 2 < parts.length; index++) {
         if (parts[index].equalsIgnoreCase("permission") && isPermissionMutation(parts[index + 1]) && parts[index + 2].contains("*")) {
            return true;
         }
      }

      return false;
   }

   private static boolean isPermissionMutation(String operation) {
      String var1 = operation.toLowerCase(Locale.ROOT);

      return switch (var1) {
         case "set", "settemp", "unset", "unsettemp", "addtemp" -> true;
         default -> false;
      };
   }

   private static boolean isLuckPermsCommand(String root) {
      return switch (root) {
         case "lp", "luckperms", "perm", "perms" -> true;
         default -> false;
      };
   }

   private static String commandName(String label) {
      int namespace = label.lastIndexOf(58);
      return (namespace >= 0 ? label.substring(namespace + 1) : label).toLowerCase(Locale.ROOT);
   }
}
