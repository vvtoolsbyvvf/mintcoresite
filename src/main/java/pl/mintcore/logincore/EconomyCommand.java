package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

@SuppressFBWarnings(
   value = {"EI_EXPOSE_REP2"},
   justification = "The command uses the owning plugin and economy module."
)
public final class EconomyCommand implements CommandExecutor, TabCompleter {
   private final LoginCore plugin;
   private final EconomyModule economy;
   private final ChequeService cheques;

   public EconomyCommand(LoginCore plugin, EconomyModule economy, ChequeService cheques) {
      this.plugin = plugin;
      this.economy = economy;
      this.cheques = cheques;
   }

   public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
      if (command.getName().equalsIgnoreCase("czek")) {
         return this.createCheque(sender, args);
      } else if (command.getName().equalsIgnoreCase("give-sellwand")) {
         return this.giveSellwand(sender, args);
      } else if (!command.getName().equalsIgnoreCase("sell") && !command.getName().equalsIgnoreCase("sprzedaj")) {
         if (!command.getName().equalsIgnoreCase("kosz") && !command.getName().equalsIgnoreCase("wyrzuc")) {
            if (!command.getName().equalsIgnoreCase("setwartosc")) {
               return false;
            } else if (sender instanceof Player player) {
               if (!MintCorePermissions.has(player, "mintcore.setwartosc")) {
                  player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie masz uprawnień do tej komendy."));
                  return true;
               } else if (args.length != 1) {
                  player.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Użycie: /setwartosc <liczba>"));
                  return true;
               } else {
                  Optional<BigDecimal> parsedValue = ChequeService.parseAmount(args[0]);
                  double value = parsedValue.map(BigDecimal::doubleValue).orElse(-1.0);
                  if (value <= 0.0 || !Double.isFinite(value)) {
                     player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Wartość musi być większa niż 0."));
                     return true;
                  } else if (!this.economy.setHeldItemValue(player, value)) {
                     player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Musisz trzymać jakiś przedmiot w łapce!"));
                     return true;
                  } else {
                     player.sendMessage(
                        LoginListener.text(
                           "&#2DFF00&l✔ <#5FFF3C>Ustawiono wartość tego itemu na <#00FF26>$<#00FF26>" + this.economy.formatMoneyShort(value) + "<#5FFF3C>."
                        )
                     );
                     return true;
                  }
               }
            } else {
               sender.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Tej komendy może użyć tylko gracz."));
               return true;
            }
         } else if (sender instanceof Player playerx) {
            this.economy.openTrash(playerx);
            return true;
         } else {
            sender.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Tej komendy może użyć tylko gracz."));
            return true;
         }
      } else if (sender instanceof Player playerx) {
         this.economy.openSell(playerx);
         return true;
      } else {
         sender.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Tej komendy może użyć tylko gracz."));
         return true;
      }
   }

   private boolean createCheque(CommandSender sender, String[] args) {
      if (sender instanceof Player player) {
         Optional<BigDecimal> amount = args.length == 1 ? ChequeService.parseAmount(args[0]) : Optional.empty();
         if (amount.isEmpty()) {
            player.playSound(player.getLocation(), "minecraft:entity.villager.no", 1.0F, 1.0F);
            player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Podaj prawidłową kwotę większą od 0. Użycie: /czek <kwota>"));
            return true;
         } else {
            this.cheques.issue(player, amount.orElseThrow());
            return true;
         }
      } else {
         sender.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Tej komendy może użyć tylko gracz."));
         return true;
      }
   }

   private boolean giveSellwand(CommandSender sender, String[] args) {
      if (!sender.hasPermission("sellwand.give")) {
         sender.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie masz uprawnień do tej komendy."));
         return true;
      } else if (args.length > 1) {
         sender.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Użycie: /give-sellwand [gracz]"));
         return true;
      } else {
         Player target;
         if (args.length == 0) {
            if (!(sender instanceof Player player)) {
               sender.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Z konsoli podaj gracza: /give-sellwand <gracz>"));
               return true;
            }

            target = player;
         } else {
            target = Bukkit.getPlayerExact(args[0]);
            if (target == null) {
               sender.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Ten gracz nie jest online."));
               return true;
            }
         }

         ItemStack sellwand = this.economy.createSellwand();
         if (sellwand == null) {
            sender.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się utworzyć sellwanda."));
            return true;
         } else {
            Map<Integer, ItemStack> leftovers = target.getInventory().addItem(new ItemStack[]{sellwand});
            leftovers.values().forEach(item -> target.getWorld().dropItemNaturally(target.getLocation(), item));
            target.sendMessage(LoginListener.text("&#2DFF00&l✔ <#5FFF3C>Otrzymałeś sellwand."));
            if (!target.equals(sender)) {
               sender.sendMessage(LoginListener.text("&#2DFF00&l✔ <#5FFF3C>Dano sellwand graczowi <#FFFFFF>" + target.getName() + "<#5FFF3C>."));
            }

            return true;
         }
      }
   }

   public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
      if (command.getName().equalsIgnoreCase("give-sellwand") && args.length == 1 && sender.hasPermission("sellwand.give")) {
         String prefix = args[0].toLowerCase(Locale.ROOT);
         return Bukkit.getOnlinePlayers()
            .stream()
            .<String>map(Player::getName)
            .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
            .sorted()
            .toList();
      } else {
         return List.of();
      }
   }
}
