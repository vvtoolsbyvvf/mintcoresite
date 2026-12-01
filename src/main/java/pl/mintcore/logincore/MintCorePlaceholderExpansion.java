package pl.mintcore.logincore;

import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Statistic;
import org.bukkit.World;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;

public final class MintCorePlaceholderExpansion extends PlaceholderExpansion {
   private static final String[] MONEY_SUFFIXES = {
      "", "K", "M", "B", "T", "Qa", "Qi", "Sx", "Sp", "Oc", "No", "Dc", "Ud", "Dd", "Td", "Qad", "Qid", "Sxd", "Spd", "Ocd", "Nod", "Vg"
   };
   private final LoginCore plugin;
   private final String identifier;
   private boolean economyWarningLogged;

   public MintCorePlaceholderExpansion(LoginCore plugin, String identifier) {
      this.plugin = plugin;
      this.identifier = identifier;
   }

   @Override
   public String getIdentifier() {
      return this.identifier;
   }

   @Override
   public String getAuthor() {
      return String.join(", ", this.plugin.getDescription().getAuthors());
   }

   @Override
   public String getVersion() {
      return this.plugin.getDescription().getVersion();
   }

   @Override
   public boolean persist() {
      return true;
   }

   @Override
   public String onRequest(OfflinePlayer player, String params) {
      if (params == null) {
         return "";
      }

      if (this.identifier.equals("online")) {
         return this.onlinePlayers(params);
      }
      if (!this.identifier.equals("mintcore")) {
         return "";
      }

      int separator = params.indexOf('_');
      String placeholder = separator < 0 ? params : params.substring(0, separator);
      String argument = separator < 0 ? "" : params.substring(separator + 1);
      return switch (placeholder) {
         case "online" -> this.onlinePlayers(argument);
         case "sektor" -> player == null || !argument.isEmpty() || player.getPlayer() == null
            ? ""
            : this.plugin.getSectorService().sectorName(player.getPlayer().getWorld());
         case "sektoronline" -> player == null || !argument.isEmpty() || player.getPlayer() == null
            ? ""
            : Integer.toString(player.getPlayer().getWorld().getPlayers().size());
         case "hajs" -> player == null || !argument.isEmpty() ? "" : this.balance(player);
         case "smierci" -> player == null || !argument.isEmpty() || player.getPlayer() == null
            ? ""
            : this.compactCount(player.getPlayer().getStatistic(Statistic.DEATHS));
         case "kille" -> player == null || !argument.isEmpty() || player.getPlayer() == null
            ? ""
            : this.compactCount(player.getPlayer().getStatistic(Statistic.PLAYER_KILLS));
         case "czasgry" -> player == null || !argument.isEmpty() || player.getPlayer() == null
            ? ""
            : this.playTime(player.getPlayer().getStatistic(Statistic.PLAY_ONE_MINUTE));
         default -> "";
      };
   }

   private String compactCount(int count) {
      if (count < 1_000) {
         return Integer.toString(count);
      }

      int tier = (int)(Math.log10(count) / 3.0);
      double scaledCount = count / Math.pow(1_000.0, tier);
      if (scaledCount >= 999.995) {
         tier++;
         scaledCount /= 1_000.0;
      }

      return tier < MONEY_SUFFIXES.length
         ? this.compact(scaledCount) + MONEY_SUFFIXES[tier]
         : Integer.toString(count);
   }

   private String balance(OfflinePlayer player) {
      Double balance = this.plugin.getEconomyModule().getBalance(player);
      if (balance == null) {
         if (!this.economyWarningLogged) {
            this.plugin.getLogger().warning("[MintCore] Placeholder %hajs% wymaga dostępnej ekonomii Vault.");
            this.economyWarningLogged = true;
         }

         return "";
      }

      return EconomyModule.formatBalance(balance);
   }

   private String compact(double value) {
      DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.US);
      DecimalFormat format = new DecimalFormat("#.##", symbols);
      return format.format(value);
   }

   private String playTime(int ticks) {
      long totalSeconds = Math.max(0L, ticks) / 20L;
      long hours = totalSeconds / 3600L;
      long minutes = totalSeconds % 3600L / 60L;
      long seconds = totalSeconds % 60L;
      return hours + "h " + minutes + "m " + seconds + "s";
   }

   private String onlinePlayers(String worldName) {
      if (worldName.isBlank()) {
         return "";
      }

      return Bukkit.getWorlds()
         .stream()
         .filter(world -> world.getName().equalsIgnoreCase(worldName)
            || world.getName().replace(' ', '_').equalsIgnoreCase(worldName))
         .findFirst()
         .map(World::getPlayers)
         .map(players -> Integer.toString(players.size()))
         .orElse("");
   }
}
