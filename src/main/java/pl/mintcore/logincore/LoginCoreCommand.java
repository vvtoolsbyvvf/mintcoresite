package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Map.Entry;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.kyori.adventure.bossbar.BossBar.Color;
import net.kyori.adventure.bossbar.BossBar.Overlay;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

public final class LoginCoreCommand implements CommandExecutor, TabCompleter {
   private static final Pattern PROTECTION_DURATION = Pattern.compile("([1-9][0-9]*)([smhd]?)");
   private final LoginCore plugin;

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP2"},
      justification = "The command uses its owning Bukkit plugin service."
   )
   public LoginCoreCommand(LoginCore plugin) {
      this.plugin = plugin;
   }

   public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
      if (!label.equalsIgnoreCase("rtp") && !label.equalsIgnoreCase("losowyteleport")) {
         String[] commandArgs = args;
         if (label.equalsIgnoreCase("sektory")) {
            commandArgs = new String[args.length + 1];
            commandArgs[0] = "sektory";
            System.arraycopy(args, 0, commandArgs, 1, args.length);
         }

         if (commandArgs.length == 0) {
            this.sendUsage(sender);
            return true;
         } else {
            this.executeRootImplementation(sender, commandArgs);
            return true;
         }
      } else {
         if (sender instanceof Player player) {
            this.plugin.getSectorService().randomTeleport(player);
         } else {
            this.send(sender, "messages.player-only", "&#FF0000&l✘ <#FF3E3E>Ta komenda jest dostępna tylko dla gracza.");
         }

         return true;
      }
   }

   private boolean executeRootImplementation(CommandSender sender, String[] args) {
      if (args.length >= 1 && args[0].equalsIgnoreCase("npcrepel")) {
         this.handleNpcRepel(sender, args);
         return true;
      } else if (args.length >= 1 && args[0].equalsIgnoreCase("dailyparkour")) {
         this.handleDailyParkour(sender, args);
         return true;
      } else if (args.length >= 1 && args[0].equalsIgnoreCase("ekonomia")) {
         this.handleEconomy(sender, args);
         return true;
      } else if (args.length >= 1 && args[0].equalsIgnoreCase("ibr")) {
         if (args.length >= 2 && args[1].equalsIgnoreCase("region")) {
            this.handleRegion(sender, Arrays.copyOfRange(args, 1, args.length));
         } else {
            this.handleInfiniteBackrooms(sender, args);
         }

         return true;
      } else if (args.length >= 1 && args[0].equalsIgnoreCase("setserverspawn")) {
         if (!this.hasReloadPermission(sender)) {
            return true;
         } else if (args.length == 2 && sender instanceof Player player) {
            this.plugin.getServerFeatures().saveSpawn(player, args[1]);
            return true;
         } else {
            this.send(sender, "server-teleport.messages.set-spawn-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore setserverspawn <nazwa-serwera>");
            return true;
         }
      } else if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
         if (!this.hasReloadPermission(sender)) {
            return true;
         } else {
            this.plugin.reloadPlugin();
            this.send(sender, "messages.reload", "&#2DFF00&l✔ <#5FFF3C>Konfiguracja MintCore została przeładowana.");
            return true;
         }
      } else if (args.length >= 1 && args[0].equalsIgnoreCase("sektory")) {
         if (!MintCorePermissions.has(sender, "mintcore.sektory")) {
            this.sendCommandNotFound(sender);
            return true;
         } else if (args.length == 1) {
            this.plugin.getSectorService().sendStatus(sender);
            return true;
         } else {
            String action = args[1].toLowerCase(Locale.ROOT);
            switch (action) {
               case "spawn":
                  if (sender instanceof Player playerxx) {
                     if (this.plugin.getSectorService().setBase(playerxx)) {
                        this.send(
                           sender,
                           "sektory.spawn",
                           "&#2DFF00&l✔ <#5FFF3C>Utworzono świat S1. S1 ma worldborder "
                              + this.plugin.getSectorService().getEffectiveWorldBorderSize()
                              + " bloków; sąsiednie sektory wygenerują się przy granicy."
                        );
                     }
                  } else {
                     this.send(sender, "messages.player-only", "&#FF0000&l✘ <#FF3E3E>Ta komenda jest dostępna tylko dla gracza.");
                  }
                  break;
               case "setrozmiar":
                  if (sender instanceof Player playerx) {
                     if (args.length == 3) {
                        try {
                           int size = Integer.parseInt(args[2]);
                           this.plugin.getSectorService().setSize(playerx, size);
                        } catch (NumberFormatException var9) {
                           this.send(sender, "sektory.invalid-size", "&#FF0000&l✘ <#FF3E3E>Rozmiar musi być liczbą całkowitą.");
                        }
                     } else {
                        this.send(sender, "sektory.size-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore sektory setrozmiar <liczba>");
                     }
                  } else {
                     this.send(sender, "messages.player-only", "&#FF0000&l✘ <#FF3E3E>Ta komenda jest dostępna tylko dla gracza.");
                  }
                  break;
               case "setworldborder":
                  if (args.length == 3) {
                     try {
                        int borderSize = Integer.parseInt(args[2]);
                        this.plugin.getSectorService().setWorldBorder(sender, borderSize);
                     } catch (NumberFormatException var8) {
                        this.send(sender, "sektory.invalid-size", "&#FF0000&l✘ <#FF3E3E>Rozmiar musi być liczbą całkowitą.");
                     }
                  } else {
                     this.send(sender, "sektory.worldborder-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore sektory setworldborder <liczba>");
                  }
                  break;
               case "generate":
                  if (sender instanceof Player playerx) {
                     if (args.length == 5) {
                        try {
                           long seed = Long.parseLong(args[2]);
                           int sectorSize = Integer.parseInt(args[3]);
                           int worldBorder = Integer.parseInt(args[4]);
                           this.plugin.getSectorService().generate(playerx, seed, sectorSize, worldBorder);
                        } catch (NumberFormatException exception) {
                           this.send(
                              sender,
                              "sektory.generate-usage",
                              "&#FFF800&l⚠ <#FFFA3C>Użycie: /sektory generate <seed> <rozmiar-sektora> <worldborder>"
                           );
                        }
                     } else {
                        this.send(
                           sender,
                           "sektory.generate-usage",
                           "&#FFF800&l⚠ <#FFFA3C>Użycie: /sektory generate <seed> <rozmiar-sektora> <worldborder>"
                        );
                     }
                  } else {
                     this.send(sender, "messages.player-only", "&#FF0000&l✘ <#FF3E3E>Ta komenda jest dostępna tylko dla gracza.");
                  }
                  break;
               case "tp":
                  if (sender instanceof Player player) {
                     if (args.length == 3) {
                        this.plugin.getSectorService().teleport(player, args[2]);
                     } else {
                        this.send(sender, "sektory.tp-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore sektory tp S1");
                     }
                  } else {
                     this.send(sender, "messages.player-only", "&#FF0000&l✘ <#FF3E3E>Ta komenda jest dostępna tylko dla gracza.");
                  }
                  break;
               case "reset":
                  if (sender instanceof Player player) {
                     this.plugin.getSectorService().reset(player);
                  } else {
                     this.send(sender, "messages.player-only", "&#FF0000&l✘ <#FF3E3E>Ta komenda jest dostępna tylko dla gracza.");
                  }
                  break;
               case "status":
                  this.plugin.getSectorService().sendStatus(sender);
                  break;
               default:
                  this.send(
                     sender,
                     "sektory.command-usage",
                     "&#FFF800&l⚠ <#FFFA3C>Użycie: /sektory generate <seed> <rozmiar-sektora> <worldborder> | /sektory tp S2 | /sektory status | /sektory reset"
                  );
            }

            return true;
         }
      } else if (args.length >= 2 && args[0].equalsIgnoreCase("logincore")) {
         if (!this.hasReloadPermission(sender)) {
            return true;
         } else {
            if (args[1].equalsIgnoreCase("reload") && args.length == 2) {
               this.plugin.reloadPlugin();
               this.send(sender, "messages.reload", "&#2DFF00&l✔ <#5FFF3C>Konfiguracja MintCore została przeładowana.");
            } else if (args[1].equalsIgnoreCase("loadtxt") && args.length == 2) {
               this.reloadResourcePacks(sender);
            } else if (args[1].equalsIgnoreCase("loadurltxt") && args.length == 4) {
               this.sendResourcePack(sender, args[2], args[3]);
            } else {
               this.sendUsage(sender);
            }

            return true;
         }
      } else if (args.length >= 1 && args[0].equalsIgnoreCase("bossbar")) {
         this.handleBossBar(sender, args);
         return true;
      } else if (args.length != 2 || !this.isAnticheat(args[0])) {
         if (args.length >= 1 && args[0].equalsIgnoreCase("ochronapvp")) {
            if (!this.hasReloadPermission(sender)) {
               return true;
            } else if (args.length == 3 && args[1].equalsIgnoreCase("zdejmij")) {
               Player target = this.plugin.getServer().getPlayerExact(args[2]);
               if (target == null) {
                  this.send(sender, "pvp-protection.messages.player-not-found", "&#FF0000&l✘ <#FF3E3E>Gracz musi być online.");
               } else {
                  this.plugin.getProtection().removeProtection(target);
                  this.send(
                     sender,
                     "pvp-protection.messages.removed",
                     "&#2DFF00&l✔ <#5FFF3C>Zdjęto ochronę PvP graczowi &f{player}.",
                     Map.of("{player}", target.getName())
                  );
               }

               return true;
            } else if (args.length == 4 && args[1].equalsIgnoreCase("zaloz")) {
               Player target = this.plugin.getServer().getPlayerExact(args[2]);
               if (target == null) {
                  this.send(sender, "pvp-protection.messages.player-not-found", "&#FF0000&l✘ <#FF3E3E>Gracz musi być online.");
                  return true;
               } else {
                  long duration = this.parseProtectionDuration(args[3]);
                  if (duration < 0L) {
                     this.send(
                        sender, "pvp-protection.messages.invalid-duration", "&#FF0000&l✘ <#FF3E3E>Nieprawidłowy czas. Użyj np. 30m, 2h, 1d lub liczby minut."
                     );
                     return true;
                  } else {
                     this.plugin.getProtection().setProtection(target, duration);
                     this.send(
                        sender,
                        "pvp-protection.messages.applied",
                        "&#2DFF00&l✔ <#5FFF3C>Założono ochronę PvP graczowi &f{player} <#5FFF3C>na &f{duration}.",
                        Map.of("{player}", target.getName(), "{duration}", args[3])
                     );
                     return true;
                  }
               }
            } else {
               this.sendUsage(sender);
               return true;
            }
         } else if (args.length >= 1 && args[0].equalsIgnoreCase("bot")) {
            if (!MintCorePermissions.has(sender, "mintcore.bot")) {
               this.sendCommandNotFound(sender);
               return true;
            } else if (args.length >= 3 && args[1].equalsIgnoreCase("test")) {
               String prompt = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
               if (prompt.length() > 1000) {
                  this.plugin.getBotService().sendAiMessage(sender, "error", "Pytanie może mieć maksymalnie 1000 znaków.");
                  return true;
               } else {
                  this.plugin.getBotService().sendAiMessage(sender, "testing", "");
                  this.plugin.getBotService().testAi(sender, prompt);
                  return true;
               }
            } else if (!this.plugin.getBotService().isReady()) {
               this.send(sender, "bot.messages.npc-loading", "&#FFF800&l⚠ <#FFFA3C>FancyNpcs jeszcze się uruchamia. Spróbuj ponownie za chwilę.");
               return true;
            } else if (args.length == 3 && args[1].equalsIgnoreCase("invsee")) {
               if (sender instanceof Player playerxxx) {
                  if (this.plugin.getBotInventoryMenu().open(playerxxx, args[2])) {
                     return true;
                  } else {
                     this.send(sender, "bot.messages.not-created", "&#FFF800&l⚠ <#FFFA3C>Bot nie istnieje.");
                     return true;
                  }
               } else {
                  this.send(sender, "messages.player-only", "Ta komenda jest dostępna tylko dla gracza.");
                  return true;
               }
            } else if (args.length == 2 && args[1].equalsIgnoreCase("reload")) {
               this.plugin.reloadPlugin();
               if (this.plugin.getBotService().botNames().stream().anyMatch(name -> this.plugin.getBotService().reloadBot(name))) {
                  this.send(sender, "bot.messages.reloaded", "&#2DFF00&l✔ <#5FFF3C>Bot został przeładowany.");
               } else {
                  this.send(sender, "bot.messages.not-created", "&#FFF800&l⚠ <#FFFA3C>Bot nie istnieje. Użyj /mintcore bot join <nick>.");
               }

               return true;
            } else if (args.length >= 4 && args[1].equalsIgnoreCase("pasteai")) {
               String instruction = String.join(" ", Arrays.copyOfRange(args, 3, args.length));
               if (instruction.length() > 1000) {
                  this.plugin.getBotService().sendAiMessage(sender, "instruction-too-long", "");
               } else if (this.plugin.getBotService().setAiInstruction(args[2], instruction)) {
                  this.plugin.getBotService().sendAiMessage(sender, "instruction-saved", args[2]);
               } else {
                  this.plugin.getBotService().sendAiMessage(sender, "error", "Nie znaleziono aktywnego bota lub nie udało się zapisać instrukcji.");
               }

               return true;
            } else if (args.length == 3 && args[1].equalsIgnoreCase("join")) {
               Location spawnLocation = sender instanceof Player playerxxxx ? playerxxxx.getLocation() : null;
               if (this.plugin.getBotService().join(args[2], spawnLocation)) {
                  this.send(sender, "bot.messages.joined", "&#2DFF00&l✔ <#5FFF3C>Bot &f{nick} <#5FFF3C>został przywołany.", Map.of("{nick}", args[2]));
               } else if (this.plugin.getBotService().isAtCapacity(args[2])) {
                  this.send(sender, "bot.messages.limit-reached", "&#FF0000&l✘ <#FF3E3E>Można mieć maksymalnie 10 botów albo nick jest zajęty.");
               } else {
                  this.send(sender, "bot.messages.invalid-name", "&#FF0000&l✘ <#FF3E3E>Nie udało się utworzyć bota. Sprawdź nick i logi FancyNpcs.");
               }

               return true;
            } else if (args.length == 4 && args[1].equalsIgnoreCase("manhunt") && args[2].equalsIgnoreCase("stop")) {
               if (this.plugin.getBotService().stopManhunt(args[3])) {
                  this.send(sender, "bot.messages.manhunt-stopped", "&#2DFF00&l✔ <#5FFF3C>Bot &f{bot} <#5FFF3C>zakończył manhunt.", Map.of("{bot}", args[3]));
               } else {
                  this.send(sender, "bot.messages.not-created", "&#FFF800&l⚠ <#FFFA3C>Bot nie istnieje albo nie ma aktywnego manhunt.");
               }

               return true;
            } else if (args.length == 4 && args[1].equalsIgnoreCase("manhunt")) {
               Player target = this.plugin.getServer().getPlayerExact(args[3]);
               if (target == null) {
                  this.send(sender, "bot.messages.player-not-found", "&#FF0000&l✘ <#FF3E3E>Gracz musi być online.");
               } else if (this.plugin.getBotService().startManhunt(args[2], args[3])) {
                  this.send(
                     sender,
                     "bot.messages.manhunt-started",
                     "&#2DFF00&l✔ <#5FFF3C>Bot &f{bot} <#5FFF3C>goni gracza &f{player} <#5FFF3C>bez teleportowania.",
                     Map.of("{bot}", args[2], "{player}", target.getName())
                  );
               } else {
                  this.send(
                     sender,
                     "bot.messages.manhunt-failed",
                     "&#FF0000&l✘ <#FF3E3E>Nie można uruchomić manhunt. Sprawdź, czy bot istnieje i jest w tym samym świecie co gracz."
                  );
               }

               return true;
            } else if (args.length == 3 && args[1].equalsIgnoreCase("kick")) {
               if (this.plugin.getBotService().kick(args[2])) {
                  this.send(sender, "bot.messages.kicked", "&#2DFF00&l✔ <#5FFF3C>Usunięto bota &f{nick}.", Map.of("{nick}", args[2]));
               } else {
                  this.send(sender, "bot.messages.not-created", "&#FFF800&l⚠ <#FFFA3C>Bot nie istnieje.");
               }

               return true;
            } else if (args.length == 4 && args[1].equalsIgnoreCase("setnick")) {
               if (this.plugin.getBotService().setName(args[2], args[3])) {
                  this.send(sender, "bot.messages.nick-updated", "&#2DFF00&l✔ <#5FFF3C>Nick bota zmieniono na &f{nick}.", Map.of("{nick}", args[3]));
               } else {
                  this.send(sender, "bot.messages.not-created", "&#FFF800&l⚠ <#FFFA3C>Bot nie istnieje lub podany nick jest nieprawidłowy.");
               }

               return true;
            } else if (args.length == 4 && args[1].equalsIgnoreCase("skin")) {
               if (this.plugin.getBotService().setSkin(args[2], args[3])) {
                  this.send(sender, "bot.messages.skin-updated", "&#2DFF00&l✔ <#5FFF3C>Ustawiono skin &f{nick} <#5FFF3C>dla bota.", Map.of("{nick}", args[3]));
               } else {
                  this.send(sender, "bot.messages.invalid-skin", "&#FF0000&l✘ <#FF3E3E>Nie znaleziono premium profilu dla podanego nicku.");
               }

               return true;
            } else if (args.length != 4 || !args[1].equalsIgnoreCase("tp")) {
               this.send(
                  sender,
                  "bot.messages.usage",
                  "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore bot <reload|join <nick>|invsee <bot>|manhunt <bot> <gracz>|manhunt stop <bot>|test <pytanie>|pasteai <bot> <instrukcja>|setnick <bot> <nick>|skin <bot> <nick-gracza>|tp <źródło|all> <cel>|kick <bot>>"
               );
               return true;
            } else if (args[2].equalsIgnoreCase("all")) {
               int teleported = this.plugin.getBotService().teleportAll(args[3]);
               if (teleported >= 0) {
                  this.send(
                     sender,
                     "bot.messages.teleported",
                     "&#2DFF00&l✔ <#5FFF3C>Przeniesiono &f{source} <#5FFF3C>do &f{target}.",
                     Map.of("{source}", "wszystkie boty (" + teleported + ")", "{target}", args[3])
                  );
               } else {
                  this.send(sender, "bot.messages.entity-not-found", "&#FF0000&l✘ <#FF3E3E>Nie znaleziono online gracza docelowego.");
               }

               return true;
            } else {
               if (this.plugin.getBotService().teleport(args[2], args[3])) {
                  this.send(
                     sender,
                     "bot.messages.teleported",
                     "&#2DFF00&l✔ <#5FFF3C>Przeniesiono &f{source} <#5FFF3C>do &f{target}.",
                     Map.of("{source}", args[2], "{target}", args[3])
                  );
               } else {
                  this.send(sender, "bot.messages.entity-not-found", "&#FF0000&l✘ <#FF3E3E>Nie znaleziono źródła lub celu. Podaj online gracza albo bota.");
               }

               return true;
            }
         } else if (args.length == 2 && args[0].equalsIgnoreCase("customitemy") && args[1].equalsIgnoreCase("gui")) {
            if (!MintCorePermissions.has(sender, "mintcore.customitems.use")) {
               this.sendCommandNotFound(sender);
               return true;
            } else if (sender instanceof Player playerxxxx) {
               this.plugin.getCustomItems().openGui(playerxxxx);
               return true;
            } else {
               this.send(sender, "custom-items.messages.players-only", "&#FFF800&l⚠ <#FFFA3C>To polecenie jest dostępne tylko dla gracza.");
               return true;
            }
         } else if (args.length >= 2 && args[0].equalsIgnoreCase("customitemy")) {
            if (args.length != 3 || !args[1].equalsIgnoreCase("give")) {
               this.sendUsage(sender);
               return true;
            } else if (!MintCorePermissions.has(sender, "mintcore.customitems.give")) {
               this.sendCommandNotFound(sender);
               return true;
            } else if (sender instanceof Player playerxxxx) {
               if (this.plugin.getCustomItems().giveItem(playerxxxx, args[2])) {
                  this.send(
                     sender,
                     "custom-items.messages.give-success",
                     "&#2DFF00&l✔ <#5FFF3C>Dodano przedmiot &f{item} <#5FFF3C>do ekwipunku.",
                     Map.of("{item}", args[2])
                  );
               } else if (this.plugin.getCustomItems().getItemNames().stream().noneMatch(name -> name.equalsIgnoreCase(args[2]))) {
                  this.send(sender, "custom-items.messages.unknown-item", "&#FF0000&l✘ <#FF3E3E>Nieznany item. Użyj: miecztp lub ptasiepioro.");
               } else {
                  this.send(sender, "custom-items.messages.inventory-full", "&#FF0000&l✘ <#FF3E3E>Brak miejsca w ekwipunku.");
               }

               return true;
            } else {
               this.send(sender, "custom-items.messages.players-only", "&#FFF800&l⚠ <#FFFA3C>To polecenie jest dostępne tylko dla gracza.");
               return true;
            }
         } else if (args.length >= 1 && args[0].equalsIgnoreCase("dcreward")) {
            if (args.length == 2 && args[1].equalsIgnoreCase("reload")) {
               if (!MintCorePermissions.has(sender, "mintcore.dcreward.reload")) {
                  this.sendCommandNotFound(sender);
                  return true;
               } else {
                  this.plugin.reloadPlugin();
                  this.send(sender, "discord-reward.messages.reloaded", "&#2DFF00&l✔ <#5FFF3C>Konfiguracja nagrody Discord została przeładowana.");
                  return true;
               }
            } else if (args.length != 3 || !args[1].equalsIgnoreCase("give")) {
               this.sendUsage(sender);
               return true;
            } else if (!MintCorePermissions.has(sender, "mintcore.dcreward.give")) {
               this.sendCommandNotFound(sender);
               return true;
            } else {
               if (!this.plugin.getDiscordReward().givePendingReward(args[2])) {
                  this.send(sender, "discord-reward.messages.invalid-player", "&#FF0000&l✘ <#FF3E3E>Nieprawidłowy nick gracza.");
               } else {
                  this.plugin
                     .getDiscordReward()
                     .send(
                        sender,
                        "discord-reward.messages.reward-added",
                        "&#2DFF00&l✔ <#5FFF3C>Dodano nagrodę Discord dla {player}.",
                        Map.of("{player}", args[2])
                     );
               }

               return true;
            }
         } else if (args.length != 2 || !args[0].equalsIgnoreCase("teleport")) {
            this.sendUsage(sender);
            return true;
         } else if (!MintCorePermissions.has(sender, "mintcore.ac.alerts")) {
            this.sendCommandNotFound(sender);
            return true;
         } else if (sender instanceof Player playerxxxx) {
            Player target = this.plugin.getServer().getPlayerExact(args[1]);
            if (target != null) {
               playerxxxx.teleport(target.getLocation());
            }

            return true;
         } else {
            return true;
         }
      } else if (!this.hasReloadPermission(sender)) {
         return true;
      } else {
         String playerxxxx = args[1].toLowerCase(Locale.ROOT);
         switch (playerxxxx) {
            case "reload":
               this.plugin.reloadPlugin();
               this.send(
                  sender,
                  "anticheat.messages.reload",
                  "&#64DAF8&lᴀ&#75CBF4&lɴ&#87BCF1&lᴛ&#98ADED&lʏ&#AA9FEA&lᴄ&#BB90E6&lʜ&#CC81E2&lᴇ&#DE72DF&lᴀ&#EF63DB&lᴛ &8» &7Konfiguracja przeładowana."
               );
               break;
            case "on":
               this.plugin.getAntiCheat().setEnabled(true);
               this.send(
                  sender,
                  "anticheat.messages.on",
                  "&#64DAF8&lᴀ&#75CBF4&lɴ&#87BCF1&lᴛ&#98ADED&lʏ&#AA9FEA&lᴄ&#BB90E6&lʜ&#CC81E2&lᴇ&#DE72DF&lᴀ&#EF63DB&lᴛ &8» &7Antycheat został włączony."
               );
               break;
            case "off":
               this.plugin.getAntiCheat().setEnabled(false);
               this.send(
                  sender,
                  "anticheat.messages.off",
                  "&#64DAF8&lᴀ&#75CBF4&lɴ&#87BCF1&lᴛ&#98ADED&lʏ&#AA9FEA&lᴄ&#BB90E6&lʜ&#CC81E2&lᴇ&#DE72DF&lᴀ&#EF63DB&lᴛ &8» &7Antycheat został wyłączony."
               );
               break;
            default:
               this.sendUsage(sender);
         }

         return true;
      }
   }

   private void handleDailyParkour(CommandSender sender, String[] args) {
      if (!MintCorePermissions.has(sender, "mintcore.dailyparkour")) {
         this.sendCommandNotFound(sender);
      } else if (sender instanceof Player player) {
         if (args.length == 2) {
            if (args[1].equalsIgnoreCase("setblock")) {
               this.plugin.getDailyParkourService().setBlock(player);
               return;
            }

            if (args[1].equalsIgnoreCase("removeblock")) {
               this.plugin.getDailyParkourService().removeBlock(player);
               return;
            }
         }
         this.send(sender, "dailyparkour.command-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore dailyparkour <setblock|removeblock>");
      } else {
         this.send(sender, "messages.player-only", "&#FF0000&l✘ <#FF3E3E>Ta komenda jest dostępna tylko dla gracza.");
      }
   }

   private void handleNpcRepel(CommandSender sender, String[] args) {
      if (!MintCorePermissions.has(sender, "mintcore.npcrepel")) {
         this.sendCommandNotFound(sender);
         return;
      }
      if (!(sender instanceof Player player)) {
         this.send(sender, "messages.player-only", "&#FF0000&l✘ <#FF3E3E>Ta komenda jest dostępna tylko dla gracza.");
         return;
      }
      if (args.length > 2 || (args.length == 2 && !args[1].equalsIgnoreCase("usun") && !args[1].equalsIgnoreCase("remove"))) {
         this.send(sender, "npc-repel.command-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore npcrepel [usun]");
         return;
      }

      boolean enable = args.length == 1;
      NpcRepelService.Result result = this.plugin.getNpcRepelService().configure(player, enable);
      switch (result) {
         case ENABLED -> this.send(sender, "npc-repel.enabled", "&#2DFF00&l✔ <#5FFF3C>Ustawiono odpychanie dla wskazanego NPC.");
         case ALREADY_ENABLED -> this.send(sender, "npc-repel.already-enabled", "&#FFF800&l⚠ <#FFFA3C>Odpychanie jest już ustawione dla tego NPC.");
         case DISABLED -> this.send(sender, "npc-repel.disabled", "&#2DFF00&l✔ <#5FFF3C>Usunięto odpychanie dla wskazanego NPC.");
         case NOT_ENABLED -> this.send(sender, "npc-repel.not-enabled", "&#FFF800&l⚠ <#FFFA3C>Odpychanie nie było ustawione dla tego NPC.");
         case NO_TARGET -> this.send(sender, "npc-repel.no-target", "&#FF0000&l✘ <#FF3E3E>Nie widzę NPC, na którego patrzysz.");
         case FANCY_NPCS_UNAVAILABLE -> this.send(sender, "npc-repel.fancy-npcs-unavailable", "&#FF0000&l✘ <#FF3E3E>Nie można połączyć się z API FancyNpcs.");
         case SAVE_FAILED -> this.send(sender, "npc-repel.save-failed", "&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać ustawienia. Sprawdź log serwera.");
      }
   }

   private void handleEconomy(CommandSender sender, String[] args) {
      if (!MintCorePermissions.has(sender, "mintcore.setwartosc")) {
         this.sendCommandNotFound(sender);
      } else if (args.length == 1) {
         this.send(sender, "economy.command-info", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore ekonomia <setwartosc <kwota>|setholo <tekst>|info>");
      } else {
         String action = args[1].toLowerCase(Locale.ROOT);
         switch (action) {
            case "setwartosc":
               if (sender instanceof Player playerx) {
                  if (args.length == 3) {
                     Optional<BigDecimal> parsed = ChequeService.parseAmount(args[2]);
                     if (parsed.isEmpty()) {
                        this.send(sender, "economy.invalid-value", "&#FF0000&l✘ <#FF3E3E>Podaj prawidłową wartość większą od 0.");
                     } else if (!this.plugin.getEconomyModule().setHeldItemValue(playerx, parsed.orElseThrow().doubleValue())) {
                        this.send(sender, "economy.must-hold-item", "&#FF0000&l✘ <#FF3E3E>Musisz trzymać przedmiot w łapce!");
                     } else {
                        this.send(sender, "economy.value-set", "&#2DFF00&l✔ <#5FFF3C>Ustawiono wartość przedmiotu.");
                     }
                  } else {
                     this.send(sender, "economy.set-value-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore ekonomia setwartosc <kwota>");
                  }
               } else {
                  this.send(sender, "messages.player-only", "&#FF0000&l✘ <#FF3E3E>Ta komenda jest dostępna tylko dla gracza.");
               }
               break;
            case "setholo":
               if (sender instanceof Player player) {
                  if (args.length >= 3) {
                     String template = String.join(" ", Arrays.copyOfRange(args, 2, args.length));
                     if (this.plugin.getEconomyModule().setHeldItemHologram(player, template)) {
                        this.send(sender, "economy.hologram-set", "&#2DFF00&l✔ <#5FFF3C>Ustawiono hologram na trzymany przedmiot.");
                     } else {
                        this.send(sender, "economy.must-hold-item", "&#FF0000&l✘ <#FF3E3E>Musisz trzymać przedmiot w łapce!");
                     }
                  } else {
                     this.send(sender, "economy.set-hologram-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore ekonomia setholo <tekst>");
                  }
               } else {
                  this.send(sender, "messages.player-only", "&#FF0000&l✘ <#FF3E3E>Ta komenda jest dostępna tylko dla gracza.");
               }
               break;
            case "info":
               this.sendEconomyInfo(sender);
               break;
            default:
               this.send(sender, "economy.command-info", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore ekonomia <setwartosc <kwota>|setholo <tekst>|info>");
         }
      }
   }

   private void sendEconomyInfo(CommandSender sender) {
      sender.sendMessage(LoginListener.text("&#00FF26&lᴇᴋᴏɴᴏᴍɪᴀ <#5FFF3C>• zmienne hologramu"));
      sender.sendMessage(LoginListener.text("&#FCFF00{hajs} <#FFFFFF>— wartość całego stacka, &#FCFF00{hajs-jednostka} <#FFFFFF>— cena jednej sztuki"));
      sender.sendMessage(LoginListener.text("&#FCFF00{wartosc} <#FFFFFF>— wartość stacka, &#FCFF00{wartosc-jednostka} <#FFFFFF>— wartość jednostkowa"));
      sender.sendMessage(LoginListener.text("&#FCFF00{cena} <#FFFFFF>— cena jednej sztuki, &#FCFF00{ilosc} <#FFFFFF>— liczba przedmiotów"));
      sender.sendMessage(
         LoginListener.text("&#FCFF00{item} <#FFFFFF>— nazwa typu, &#FCFF00{item-id} <#FFFFFF>— ID typu, &#FCFF00{gracz} <#FFFFFF>— kto wyrzucił")
      );
   }

   public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
      if (alias.equalsIgnoreCase("rtp") || alias.equalsIgnoreCase("losowyteleport")) {
         return List.of();
      } else if (alias.equalsIgnoreCase("sektory")) {
         String[] sectorArgs = new String[args.length + 1];
         sectorArgs[0] = "sektory";
         System.arraycopy(args, 0, sectorArgs, 1, args.length);
         return this.onTabComplete(sender, command, "mintcore", sectorArgs);
      } else if (args.length == 1) {
         return this.rootCompletions(sender, args[0]);
      } else if (args.length > 0 && args[0].equalsIgnoreCase("dailyparkour")) {
         if (!MintCorePermissions.has(sender, "mintcore.dailyparkour")) {
            return List.of();
         } else {
            return args.length == 2 ? this.filterCompletions(List.of("setblock", "removeblock"), args[1]) : List.of();
         }
      } else if (args.length > 0 && args[0].equalsIgnoreCase("npcrepel")) {
         if (!MintCorePermissions.has(sender, "mintcore.npcrepel")) {
            return List.of();
         }
         return args.length == 2 ? this.filterCompletions(List.of("usun"), args[1]) : List.of();
      } else if (args.length > 0 && args[0].equalsIgnoreCase("ekonomia")) {
         if (!MintCorePermissions.has(sender, "mintcore.setwartosc")) {
            return List.of();
         } else {
            return args.length == 2 ? this.filterCompletions(List.of("setwartosc", "setholo", "info"), args[1]) : List.of();
         }
      } else if (args.length > 0 && args[0].equalsIgnoreCase("sektory")) {
         if (!MintCorePermissions.has(sender, "mintcore.sektory")) {
            return List.of();
         } else if (args.length == 2) {
            return this.filterCompletions(List.of("generate", "spawn", "setrozmiar", "setworldborder", "tp", "status", "reset"), args[1]);
         } else {
            return args.length == 3 && args[1].equalsIgnoreCase("tp")
               ? this.filterCompletions(this.plugin.getSectorService().sectorNames(), args[2])
               : List.of();
         }
      } else if (args.length > 1 && args[0].equalsIgnoreCase("ibr") && args[1].equalsIgnoreCase("region")) {
         if (!MintCorePermissions.has(sender, "mintcore.ibr")) {
            return List.of();
         } else if (args.length == 3) {
            return List.of("wand", "create", "edit", "remove", "list").stream().filter(option -> option.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
         } else {
            return args.length != 4 || !args[2].equalsIgnoreCase("edit") && !args[2].equalsIgnoreCase("remove")
               ? List.of()
               : this.plugin.getInfiniteBackrooms().protectedRegionNames().stream().filter(name -> name.startsWith(args[3].toLowerCase(Locale.ROOT))).toList();
         }
      } else if (args.length > 0 && args[0].equalsIgnoreCase("ibr")) {
         if (!MintCorePermissions.has(sender, "mintcore.ibr")) {
            return List.of();
         } else if (args.length == 2) {
            return List.of(
                  "wand",
                  "region",
                  "saven",
                  "setrho",
                  "setourroomprocentchanceofzmiana",
                  "template-edit",
                  "template-remove",
                  "list",
                  "status",
                  "stop",
                  "protectwand",
                  "region-save",
                  "region-edit",
                  "region-remove",
                  "region-list",
                  "setblindregion"
               )
               .stream()
               .filter(option -> option.startsWith(args[1].toLowerCase(Locale.ROOT)))
               .toList();
         } else if (args.length == 3 && args[1].equalsIgnoreCase("setrho")) {
            return this.plugin.getInfiniteBackrooms().templateNames().stream().filter(name -> name.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
         } else if (args.length == 3 && args[1].equalsIgnoreCase("setourroomprocentchanceofzmiana")) {
            return this.plugin.getInfiniteBackrooms().templateNames().stream().filter(name -> name.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
         } else if (args.length == 4 && args[1].equalsIgnoreCase("setourroomprocentchanceofzmiana")) {
            return List.of("0", "10", "20", "25", "50", "75", "100").stream().filter(chance -> chance.startsWith(args[3])).toList();
         } else if (args.length == 3 && args[1].equalsIgnoreCase("setblindregion")) {
            List<String> regionNames = new ArrayList<>(this.plugin.getInfiniteBackrooms().protectedRegionNames());
            regionNames.addAll(this.plugin.getInfiniteBackrooms().templateNames());
            regionNames.add("off");
            return regionNames.stream().filter(name -> name.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
         } else if (args.length != 3 || !args[1].equalsIgnoreCase("template-edit") && !args[1].equalsIgnoreCase("template-remove")) {
            if (args.length == 4 && args[1].equalsIgnoreCase("setrho")) {
               return List.of("look", "north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest", "all")
                  .stream()
                  .filter(direction -> direction.startsWith(args[3].toLowerCase(Locale.ROOT)))
                  .toList();
            } else if (args.length == 3 && args[1].equalsIgnoreCase("stop")) {
               List<String> names = new ArrayList<>(this.plugin.getInfiniteBackrooms().generatorNames());
               names.add("all");
               return names.stream().filter(name -> name.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
            } else if (args.length == 3 && args[1].equalsIgnoreCase("status")) {
               return this.plugin.getInfiniteBackrooms().generatorNames().stream().filter(name -> name.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
            } else {
               return args.length == 3 && (args[1].equalsIgnoreCase("region-remove") || args[1].equalsIgnoreCase("region-edit"))
                  ? this.plugin
                     .getInfiniteBackrooms()
                     .protectedRegionNames()
                     .stream()
                     .filter(name -> name.startsWith(args[2].toLowerCase(Locale.ROOT)))
                     .toList()
                  : List.of();
            }
         } else {
            return this.plugin.getInfiniteBackrooms().templateNames().stream().filter(name -> name.startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
         }
      } else if (args.length == 2 && args[0].equalsIgnoreCase("setserverspawn") && MintCorePermissions.has(sender, "mintcore.reload")) {
         return this.plugin
            .getServerFeatures()
            .destinationNames()
            .stream()
            .filter(option -> option.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT)))
            .toList();
      } else if (args.length == 2 && args[0].equalsIgnoreCase("teleport") && MintCorePermissions.has(sender, "mintcore.ac.alerts")) {
         return this.plugin
            .getServer()
            .getOnlinePlayers()
            .stream()
            .<String>map(Player::getName)
            .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT)))
            .toList();
      } else if (args.length > 0 && args[0].equalsIgnoreCase("ochronapvp")) {
         if (!MintCorePermissions.has(sender, "mintcore.reload")) {
            return List.of();
         } else if (args.length == 2) {
            return List.of("zdejmij", "zaloz").stream().filter(option -> option.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
         } else if (args.length != 3 || !args[1].equalsIgnoreCase("zdejmij") && !args[1].equalsIgnoreCase("zaloz")) {
            return args.length == 4 && args[1].equalsIgnoreCase("zaloz")
               ? List.of("30m", "1h", "1d").stream().filter(option -> option.startsWith(args[3].toLowerCase(Locale.ROOT))).toList()
               : List.of();
         } else {
            return this.plugin
               .getServer()
               .getOnlinePlayers()
               .stream()
               .map(player -> player.getName())
               .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT)))
               .toList();
         }
      } else if (args.length > 0 && args[0].equalsIgnoreCase("bot")) {
         if (!MintCorePermissions.has(sender, "mintcore.bot")) {
            return List.of();
         } else if (args.length == 2) {
            return List.of("reload", "join", "invsee", "manhunt", "test", "pasteai", "setnick", "skin", "tp", "kick")
               .stream()
               .filter(option -> option.startsWith(args[1].toLowerCase(Locale.ROOT)))
               .toList();
         } else if (args.length == 3 && args[1].equalsIgnoreCase("invsee")) {
            return this.plugin
               .getBotService()
               .botNames()
               .stream()
               .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT)))
               .toList();
         } else if (args.length == 3 && args[1].equalsIgnoreCase("pasteai")) {
            return this.plugin
               .getBotService()
               .botNames()
               .stream()
               .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT)))
               .toList();
         } else if (args.length == 3 && args[1].equalsIgnoreCase("manhunt")) {
            List<String> targets = new ArrayList<>(this.plugin.getBotService().botNames());
            targets.add("stop");
            return targets.stream().filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
         } else if (args.length == 4 && args[1].equalsIgnoreCase("manhunt")) {
            return args[2].equalsIgnoreCase("stop")
               ? this.plugin.getBotService().botNames()
               : this.plugin
                  .getServer()
                  .getOnlinePlayers()
                  .stream()
                  .map(player -> player.getName())
                  .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[3].toLowerCase(Locale.ROOT)))
                  .toList();
         } else if (args.length == 3 && args[1].equalsIgnoreCase("tp")) {
            List<String> sources = new ArrayList<>(this.plugin.getBotService().onlineEntityNames());
            sources.add("all");
            return sources.stream().filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT))).toList();
         } else if (args.length == 4 && args[1].equalsIgnoreCase("skin")) {
            return this.plugin
               .getServer()
               .getOnlinePlayers()
               .stream()
               .<String>map(Player::getName)
               .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[3].toLowerCase(Locale.ROOT)))
               .toList();
         } else if (args.length != 3 || !args[1].equalsIgnoreCase("kick") && !args[1].equalsIgnoreCase("setnick") && !args[1].equalsIgnoreCase("skin")) {
            if (args.length == 4 && args[1].equalsIgnoreCase("tp")) {
               List<String> targets = new ArrayList<>();
               targets.addAll(this.plugin.getServer().getOnlinePlayers().stream().map(Player::getName).toList());
               targets.addAll(this.plugin.getBotService().onlineEntityNames());
               return targets.stream().filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[3].toLowerCase(Locale.ROOT))).toList();
            } else {
               return List.of();
            }
         } else {
            return this.plugin
               .getBotService()
               .botNames()
               .stream()
               .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT)))
               .toList();
         }
      } else if (args.length > 0 && args[0].equalsIgnoreCase("customitemy")) {
         if (args.length == 2) {
            List<String> actions = new ArrayList<>();
            if (MintCorePermissions.has(sender, "mintcore.customitems.use")) {
               actions.add("gui");
            }

            if (MintCorePermissions.has(sender, "mintcore.customitems.give")) {
               actions.add("give");
            }

            return actions.stream().filter(option -> option.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
         } else {
            return args.length == 3 && args[1].equalsIgnoreCase("give") && MintCorePermissions.has(sender, "mintcore.customitems.give")
               ? this.plugin.getCustomItems().getItemNames().stream().filter(name -> name.startsWith(args[2].toLowerCase(Locale.ROOT))).toList()
               : List.of();
         }
      } else if (args.length > 0 && args[0].equalsIgnoreCase("dcreward")) {
         if (!MintCorePermissions.has(sender, "mintcore.dcreward.reload") && !MintCorePermissions.has(sender, "mintcore.dcreward.give")) {
            return List.of();
         } else if (args.length == 2) {
            List<String> actionsx = new ArrayList<>();
            if (MintCorePermissions.has(sender, "mintcore.dcreward.reload")) {
               actionsx.add("reload");
            }

            if (MintCorePermissions.has(sender, "mintcore.dcreward.give")) {
               actionsx.add("give");
            }

            return actionsx.stream().filter(option -> option.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
         } else {
            return args.length == 3 && args[1].equalsIgnoreCase("give") && MintCorePermissions.has(sender, "mintcore.dcreward.give")
               ? this.plugin
                  .getServer()
                  .getOnlinePlayers()
                  .stream()
                  .map(player -> player.getName())
                  .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[2].toLowerCase(Locale.ROOT)))
                  .toList()
               : List.of();
         }
      } else if (args.length == 2 && args[0].equalsIgnoreCase("customitemy") && MintCorePermissions.has(sender, "mintcore.customitems.use")) {
         return List.of("gui").stream().filter(option -> option.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
      } else if (args.length == 2 && args[0].equalsIgnoreCase("logincore") && MintCorePermissions.has(sender, "mintcore.reload")) {
         return List.of("reload", "loadtxt", "loadurltxt").stream().filter(option -> option.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
      } else if (args.length == 4
         && args[0].equalsIgnoreCase("logincore")
         && args[1].equalsIgnoreCase("loadurltxt")
         && MintCorePermissions.has(sender, "mintcore.reload")) {
         List<String> targets = new ArrayList<>();
         targets.add("all");
         this.plugin.getServer().getOnlinePlayers().stream().map(Player::getName).forEach(targets::add);
         return this.filterCompletions(targets, args[3]);
      } else if (args.length > 0 && args[0].equalsIgnoreCase("bossbar")) {
         if (!MintCorePermissions.has(sender, "mintcore.bossbar")) {
            return List.of();
         } else if (args.length == 2) {
            return this.filterCompletions(List.of("add", "edit", "remove"), args[1]);
         } else if (args.length == 3 && args[1].equalsIgnoreCase("add")) {
            return this.filterCompletions(Arrays.stream(Color.values()).map(Enum::name).toList(), args[2]);
         } else if (args.length == 4 && args[1].equalsIgnoreCase("add")) {
            return this.filterCompletions(Arrays.stream(Overlay.values()).map(Enum::name).toList(), args[3]);
         } else {
            return args.length != 3 || !args[1].equalsIgnoreCase("remove") && !args[1].equalsIgnoreCase("edit")
               ? List.of()
               : this.filterCompletions(this.plugin.getBossBarService().names(), args[2]);
         }
      } else {
         return args.length == 2 && this.isAnticheat(args[0]) && MintCorePermissions.has(sender, "mintcore.reload")
            ? List.of("reload", "on", "off").stream().filter(option -> option.startsWith(args[1].toLowerCase(Locale.ROOT))).toList()
            : List.of();
      }
   }

   private List<String> rootCompletions(CommandSender sender, String input) {
      List<String> options = new ArrayList<>();
      if (MintCorePermissions.has(sender, "mintcore.reload")) {
         options.addAll(List.of("reload", "logincore", "antycheat", "anticheat", "ochronapvp", "setserverspawn"));
      }

      if (MintCorePermissions.has(sender, "mintcore.setwartosc")) {
         options.add("ekonomia");
      }

      if (MintCorePermissions.has(sender, "mintcore.dailyparkour")) {
         options.add("dailyparkour");
      }

      if (MintCorePermissions.has(sender, "mintcore.npcrepel")) {
         options.add("npcrepel");
      }

      if (MintCorePermissions.has(sender, "mintcore.ac.alerts")) {
         options.add("teleport");
      }

      if (MintCorePermissions.has(sender, "mintcore.dcreward.reload") || MintCorePermissions.has(sender, "mintcore.dcreward.give")) {
         options.add("dcreward");
      }

      if (MintCorePermissions.has(sender, "mintcore.customitems.use") || MintCorePermissions.has(sender, "mintcore.customitems.give")) {
         options.add("customitemy");
      }

      if (MintCorePermissions.has(sender, "mintcore.bot")) {
         options.add("bot");
      }

      if (MintCorePermissions.has(sender, "mintcore.ibr")) {
         options.add("ibr");
      }

      if (MintCorePermissions.has(sender, "mintcore.bossbar")) {
         options.add("bossbar");
      }

      if (MintCorePermissions.has(sender, "sektory.admin")) {
         options.add("sektory");
      }

      return this.filterCompletions(options, input);
   }

   private List<String> filterCompletions(List<String> options, String input) {
      String prefix = input.toLowerCase(Locale.ROOT);
      return options.stream().filter(option -> option.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
   }

   private void handleBossBar(CommandSender sender, String[] args) {
      if (!MintCorePermissions.has(sender, "mintcore.bossbar")) {
         this.sendCommandNotFound(sender);
      } else if (args.length == 3 && args[1].equalsIgnoreCase("remove")) {
         if (this.plugin.getBossBarService().remove(args[2])) {
            this.send(sender, "messages.bossbar-removed", "&#2DFF00&l✔ <#5FFF3C>Usunięto bossbar &f{bar}.", Map.of("{bar}", args[2]));
         } else {
            this.send(sender, "messages.bossbar-not-found", "&#FF0000&l✘ <#FF3E3E>Nie znaleziono bossbara &f{bar}.", Map.of("{bar}", args[2]));
         }
      } else if (args.length >= 4 && args[1].equalsIgnoreCase("edit")) {
         String name = args[2];
         String quotedText = String.join(" ", Arrays.copyOfRange(args, 3, args.length));
         if (quotedText.startsWith("\"") && quotedText.endsWith("\"")) {
            String text = quotedText.substring(1, quotedText.length() - 1);
            if (this.plugin.getBossBarService().editText(name, text)) {
               this.send(sender, "messages.bossbar-edited", "&#2DFF00&l✔ <#5FFF3C>Zmieniono tekst bossbara &f{bar}.", Map.of("{bar}", name));
            } else {
               this.send(sender, "messages.bossbar-not-found", "&#FF0000&l✘ <#FF3E3E>Nie znaleziono bossbara &f{bar}.", Map.of("{bar}", name));
            }
         } else {
            this.send(sender, "messages.bossbar-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore bossbar edit <nazwa> \"<tekst>\".");
         }
      } else if (args.length >= 6 && args[1].equalsIgnoreCase("add")) {
         Color color;
         Overlay overlay;
         try {
            color = Color.valueOf(args[2].toUpperCase(Locale.ROOT));
            overlay = Overlay.valueOf(args[3].toUpperCase(Locale.ROOT));
         } catch (IllegalArgumentException var9) {
            this.send(sender, "messages.bossbar-invalid-style", "&#FF0000&l✘ <#FF3E3E>Nieprawidłowy kolor lub typ bossbara.");
            return;
         }

         String requestedName = args[args.length - 1];
         if (!requestedName.matches("[A-Za-z0-9_-]{1,32}")) {
            this.send(sender, "messages.bossbar-invalid-name", "&#FF0000&l✘ <#FF3E3E>Nazwa może zawierać tylko litery, cyfry, _ i - (do 32 znaków).");
         } else {
            String quotedText = String.join(" ", Arrays.copyOfRange(args, 4, args.length - 1));
            if (quotedText.startsWith("\"") && quotedText.endsWith("\"")) {
               String text = quotedText.substring(1, quotedText.length() - 1);
               String name = this.plugin.getBossBarService().add(requestedName, color, overlay, text);
               if (name == null) {
                  this.send(sender, "messages.bossbar-name-exists", "&#FF0000&l✘ <#FF3E3E>Bossbar o tej nazwie już istnieje.");
               } else {
                  this.send(sender, "messages.bossbar-added", "&#2DFF00&l✔ <#5FFF3C>Dodano bossbar &f{bar}.", Map.of("{bar}", name));
               }
            } else {
               this.send(sender, "messages.bossbar-usage", "&#FFF800&l⚠ <#FFFA3C>Tekst bossbara podaj w cudzysłowie, a jego nazwę po tekście.");
            }
         }
      } else {
         this.send(
            sender,
            "messages.bossbar-usage",
            "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore bossbar add <kolor> <typ> \"<tekst>\" <nazwa> lub /mintcore bossbar remove <nazwa>."
         );
      }
   }

   private void sendResourcePack(CommandSender sender, String url, String targetName) {
      URI uri;
      try {
         uri = URI.create(url);
      } catch (IllegalArgumentException var8) {
         this.send(sender, "messages.loadurltxt-invalid-url", "&#FF0000&l✘ <#FF3E3E>Nieprawidłowy adres URL paczki zasobów.");
         return;
      }

      if (uri.getHost() != null && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))) {
         if (!targetName.equalsIgnoreCase("all")) {
            Player target = this.plugin.getServer().getPlayerExact(targetName);
            if (target == null) {
               this.send(sender, "messages.loadurltxt-player-not-found", "&#FF0000&l✘ <#FF3E3E>Gracz musi być online.");
            } else {
               this.plugin.sendOnDemandResourcePack(target, uri.toASCIIString());
               this.send(
                  sender, "messages.loadurltxt-sent", "&#2DFF00&l✔ <#5FFF3C>Wysłano paczkę zasobów graczowi &f{player}.", Map.of("{player}", target.getName())
               );
            }
         } else {
            int count = 0;

            for (Player player : this.plugin.getServer().getOnlinePlayers()) {
               this.plugin.sendOnDemandResourcePack(player, uri.toASCIIString());
               count++;
            }

            this.send(
               sender,
               "messages.loadurltxt-sent-all",
               "&#2DFF00&l✔ <#5FFF3C>Wysłano paczkę zasobów do {count} graczy.",
               Map.of("{count}", Integer.toString(count))
            );
         }
      } else {
         this.send(sender, "messages.loadurltxt-invalid-url", "&#FF0000&l✘ <#FF3E3E>Adres paczki musi używać HTTP lub HTTPS.");
      }
   }

   private boolean hasReloadPermission(CommandSender sender) {
      if (MintCorePermissions.has(sender, "mintcore.reload")) {
         return true;
      } else {
         this.sendCommandNotFound(sender);
         return false;
      }
   }

   private boolean dispatchAllowed(CommandSender sender, String[] args) {
      if (args.length == 0) {
         return true;
      } else {
         String root = args[0].toLowerCase(Locale.ROOT);

         String permission = switch (root) {
            case "reload", "logincore", "setserverspawn", "ochronapvp" -> "mintcore.reload";
            case "ekonomia" -> "mintcore.setwartosc";
            case "dailyparkour" -> "mintcore.dailyparkour";
            case "antycheat", "anticheat" -> "mintcore.reload";
            case "teleport" -> "mintcore.ac.alerts";
            case "bot" -> "mintcore.bot";
            case "ibr" -> "mintcore.ibr";
            case "bossbar" -> "mintcore.bossbar";
            case "sektory" -> "sektory.admin";
            case "customitemy" -> this.customItemsPermission(args);
            case "dcreward" -> this.discordRewardPermission(args);
            default -> null;
         };
         if (permission == null) {
            if (!root.isBlank()) {
               this.sendUsage(sender);
            }

            return false;
         } else if (MintCorePermissions.has(sender, permission)) {
            return true;
         } else {
            this.sendCommandNotFound(sender);
            return false;
         }
      }
   }

   private String customItemsPermission(String[] args) {
      return args.length >= 3 && args[1].equalsIgnoreCase("give") ? "mintcore.customitems.give" : "mintcore.customitems.use";
   }

   private String discordRewardPermission(String[] args) {
      return args.length >= 2 && args[1].equalsIgnoreCase("give") ? "mintcore.dcreward.give" : "mintcore.dcreward.reload";
   }

   private void handleRegion(CommandSender sender, String[] args) {
      if (!MintCorePermissions.has(sender, "mintcore.ibr")) {
         this.sendCommandNotFound(sender);
      } else if (args.length < 2) {
         this.send(sender, "messages.command-usage", "Użycie: /mintcore ibr region <wand|create <nazwa>|edit <nazwa>|remove <nazwa>|list>");
      } else {
         InfiniteBackrooms backrooms = this.plugin.getInfiniteBackrooms();
         String var5 = args[1].toLowerCase(Locale.ROOT);
         switch (var5) {
            case "wand":
               if (args.length == 2 && sender instanceof Player player) {
                  if (backrooms.giveRegionWand(player) > 0) {
                     this.send(sender, "messages.inventory-full", "&#FF0000&l✘ <#FF3E3E>Brak miejsca w ekwipunku.");
                  } else {
                     this.send(sender, "messages.ibr-region-wand", "&#2DFF00&l✔ <#5FFF3C>Otrzymano motykę do zaznaczania regionu.");
                  }
               } else {
                  this.send(sender, "messages.player-only", "Ta komenda jest dostępna tylko dla gracza.");
               }
               break;
            case "create":
            case "edit":
               if (args.length != 3 || !(sender instanceof Player playerx)) {
                  this.send(sender, "messages.command-usage", "Użycie: /mintcore ibr region " + args[1].toLowerCase(Locale.ROOT) + " <nazwa>");
                  return;
               }

               boolean edit = args[1].equalsIgnoreCase("edit");
               if (!edit && backrooms.hasProtectedRegion(args[2])) {
                  this.send(sender, "messages.ibr-region-exists", "&#FF0000&l✘ <#FF3E3E>Region o tej nazwie już istnieje. Użyj /mintcore ibr region edit.");
                  return;
               }

               String selectionResult = edit ? backrooms.editProtectedRegion(playerx, args[2]) : backrooms.saveProtectedRegion(playerx, args[2]);
               if (selectionResult.equals("saved")) {
                  this.send(
                     sender,
                     edit ? "messages.ibr-region-edited" : "messages.ibr-region-saved",
                     edit ? "&#2DFF00&l✔ <#5FFF3C>Zmieniono zaznaczenie regionu &f{region}&7." : "&#2DFF00&l✔ <#5FFF3C>Zapisano region &f{region}&7.",
                     Map.of("{region}", args[2])
                  );
               } else if (selectionResult.equals("missing-selection")) {
                  this.send(sender, "messages.ibr-selection", "&#FF0000&l✘ <#FF3E3E>Najpierw zaznacz dwa punkty motyką regionu.");
               } else if (selectionResult.equals("different-worlds")) {
                  this.send(sender, "messages.ibr-world", "&#FF0000&l✘ <#FF3E3E>Oba punkty muszą być w tym samym świecie.");
               } else if (selectionResult.equals("region-not-found")) {
                  this.send(sender, "messages.ibr-region-not-found", "&#FF0000&l✘ <#FF3E3E>Nie znaleziono regionu.");
               } else if (selectionResult.equals("invalid-name")) {
                  this.send(sender, "messages.ibr-invalid-name", "&#FF0000&l✘ <#FF3E3E>Nazwa może zawierać tylko litery, cyfry, _ i - (maks. 32 znaki).");
               } else {
                  this.send(sender, "messages.ibr-save-failed", "&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać regionu. Sprawdź log serwera.");
               }
               break;
            case "remove":
               if (args.length != 3) {
                  this.send(sender, "messages.command-usage", "Użycie: /mintcore ibr region remove <nazwa>");
                  return;
               }

               String removeResult = backrooms.removeProtectedRegion(args[2]);
               if (removeResult.equals("removed")) {
                  this.send(sender, "messages.ibr-region-removed", "&#2DFF00&l✔ <#5FFF3C>Usunięto region &f{region}&7.", Map.of("{region}", args[2]));
               } else if (removeResult.equals("invalid-name")) {
                  this.send(sender, "messages.ibr-invalid-name", "&#FF0000&l✘ <#FF3E3E>Nieprawidłowa nazwa regionu.");
               } else if (removeResult.equals("save-failed")) {
                  this.send(sender, "messages.ibr-save-failed", "&#FF0000&l✘ <#FF3E3E>Nie udało się usunąć regionu. Sprawdź log serwera.");
               } else {
                  this.send(sender, "messages.ibr-region-not-found", "&#FF0000&l✘ <#FF3E3E>Nie znaleziono regionu.");
               }
               break;
            case "list":
               if (args.length != 2) {
                  this.send(sender, "messages.command-usage", "Użycie: /mintcore ibr region list");
                  return;
               }

               this.send(
                  sender,
                  "messages.ibr-region-list",
                  "&#57D9FF&lɪʙʀ &8» &7Regiony: &f{regions}",
                  Map.of("{regions}", String.join(", ", backrooms.protectedRegionNames()))
               );
               break;
            default:
               this.send(sender, "messages.command-usage", "Użycie: /mintcore ibr region <wand|create <nazwa>|edit <nazwa>|remove <nazwa>|list>");
         }
      }
   }

   private void handleInfiniteBackrooms(CommandSender sender, String[] args) {
      if (!MintCorePermissions.has(sender, "mintcore.ibr")) {
         this.sendCommandNotFound(sender);
      } else if (args.length < 2) {
         this.send(
            sender,
            "messages.command-usage",
            "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore ibr <wand|saven <nazwa>|setrho <nazwa> [kierunek]|setblindregion <region>|...>"
         );
      } else {
         InfiniteBackrooms backrooms = this.plugin.getInfiniteBackrooms();
         String var4 = args[1].toLowerCase(Locale.ROOT);
         switch (var4) {
            case "wand":
               if (args.length == 2 && sender instanceof Player playerWand) {
                  if (backrooms.giveWand(playerWand) > 0) {
                     this.send(sender, "messages.inventory-full", "&#FF0000&l✘ <#FF3E3E>Brak miejsca w ekwipunku.");
                  } else {
                     this.send(sender, "messages.ibr-wand", "&#2DFF00&l✔ <#5FFF3C>Otrzymano złotą motykę IBR. Lewy klik: punkt 1, prawy klik: punkt 2.");
                  }
               } else {
                  this.send(sender, "messages.player-only", "Ta komenda jest dostępna tylko dla gracza.");
               }
               break;
            case "protectwand":
               if (args.length == 2 && sender instanceof Player playerProtectWand) {
                  if (backrooms.giveRegionWand(playerProtectWand) > 0) {
                     this.send(sender, "messages.inventory-full", "&#FF0000&l✘ <#FF3E3E>Brak miejsca w ekwipunku.");
                  } else {
                     this.send(sender, "messages.ibr-region-wand", "&#2DFF00&l✔ <#5FFF3C>Otrzymano motykę do zaznaczania regionu ochronnego.");
                  }
               } else {
                  this.send(sender, "messages.player-only", "Ta komenda jest dostępna tylko dla gracza.");
               }
               break;
            case "saven":
               if (args.length == 3 && sender instanceof Player templateSaver) {
                  String var23 = backrooms.saveTemplate(templateSaver, args[2]);
                  switch (var23) {
                     case "saved":
                        this.send(sender, "messages.ibr-saved", "&#2DFF00&l✔ <#5FFF3C>Zapisano szablon backrooms &f{room}&7.", Map.of("{room}", args[2]));
                        return;
                     case "missing-selection":
                        this.send(sender, "messages.ibr-selection", "&#FF0000&l✘ <#FF3E3E>Najpierw zaznacz dwa punkty złotą motyką.");
                        return;
                     case "generator-active":
                        this.send(sender, "messages.ibr-generator-active", "&#FF0000&l✘ <#FF3E3E>Najpierw zatrzymaj generator tej nazwy.");
                        return;
                     case "different-worlds":
                        this.send(sender, "messages.ibr-world", "&#FF0000&l✘ <#FF3E3E>Oba punkty muszą być w tym samym świecie.");
                        return;
                     case "selection-too-large":
                        this.send(sender, "messages.ibr-too-large", "&#FF0000&l✘ <#FF3E3E>Zaznaczenie przekracza limit bloków z konfiguracji.");
                        return;
                     case "invalid-name":
                        this.send(sender, "messages.ibr-invalid-name", "&#FF0000&l✘ <#FF3E3E>Nazwa może zawierać tylko litery, cyfry, _ i - (maks. 32 znaki).");
                        return;
                     default:
                        this.send(sender, "messages.ibr-save-failed", "&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać szablonu. Sprawdź log serwera.");
                        return;
                  }
               }

               this.send(sender, "messages.command-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore ibr saven <nazwa>");
               return;
            case "template-edit":
               if (args.length == 3 && sender instanceof Player templateEditor) {
                  String var25 = backrooms.editTemplate(templateEditor, args[2]);
                  switch (var25) {
                     case "saved":
                        this.send(sender, "messages.ibr-saved", "&#2DFF00&l✔ <#5FFF3C>Zaktualizowano szablon pokoju &f{room}&7.", Map.of("{room}", args[2]));
                        return;
                     case "missing-selection":
                        this.send(sender, "messages.ibr-selection", "&#FF0000&l✘ <#FF3E3E>Najpierw zaznacz dwa punkty złotą motyką.");
                        return;
                     case "generator-active":
                        this.send(sender, "messages.ibr-generator-active", "&#FF0000&l✘ <#FF3E3E>Najpierw zatrzymaj generatory tego szablonu.");
                        return;
                     case "different-worlds":
                        this.send(sender, "messages.ibr-world", "&#FF0000&l✘ <#FF3E3E>Oba punkty muszą być w tym samym świecie.");
                        return;
                     case "selection-too-large":
                        this.send(sender, "messages.ibr-too-large", "&#FF0000&l✘ <#FF3E3E>Zaznaczenie przekracza limit bloków z konfiguracji.");
                        return;
                     case "template-not-found":
                        this.send(sender, "messages.ibr-template-not-found", "&#FF0000&l✘ <#FF3E3E>Nie znaleziono szablonu o tej nazwie.");
                        return;
                     case "invalid-name":
                        this.send(sender, "messages.ibr-invalid-name", "&#FF0000&l✘ <#FF3E3E>Nazwa może zawierać tylko litery, cyfry, _ i - (maks. 32 znaki).");
                        return;
                     default:
                        this.send(sender, "messages.ibr-save-failed", "&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać szablonu. Sprawdź log serwera.");
                        return;
                  }
               }

               this.send(sender, "messages.command-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore ibr template-edit <nazwa>");
               return;
            case "template-remove":
               if (args.length != 3) {
                  this.send(sender, "messages.command-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore ibr template-remove <nazwa>");
                  return;
               }

               String var24 = backrooms.removeTemplate(args[2]);
               switch (var24) {
                  case "removed":
                     this.send(sender, "messages.ibr-template-removed", "&#2DFF00&l✔ <#5FFF3C>Usunięto szablon pokoju &f{room}&7.", Map.of("{room}", args[2]));
                     return;
                  case "generator-active":
                     this.send(sender, "messages.ibr-generator-active", "&#FF0000&l✘ <#FF3E3E>Najpierw zatrzymaj generatory tego szablonu.");
                     return;
                  case "template-not-found":
                     this.send(sender, "messages.ibr-template-not-found", "&#FF0000&l✘ <#FF3E3E>Nie znaleziono szablonu o tej nazwie.");
                     return;
                  case "invalid-name":
                     this.send(sender, "messages.ibr-invalid-name", "&#FF0000&l✘ <#FF3E3E>Nazwa może zawierać tylko litery, cyfry, _ i - (maks. 32 znaki).");
                     return;
                  default:
                     this.send(sender, "messages.ibr-save-failed", "&#FF0000&l✘ <#FF3E3E>Nie udało się usunąć szablonu. Sprawdź log serwera.");
                     return;
               }
            case "setrho":
               if (args.length != 3 && args.length != 4 || !(sender instanceof Player generatorStarter)) {
                  this.send(sender, "messages.command-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore ibr setrho <nazwa-szablonu> [kierunek]");
                  return;
               }

               String direction = args.length == 4 && args[3].equalsIgnoreCase("all")
                  ? backrooms.startAllDirections(generatorStarter, args[2])
                  : backrooms.startGenerator(generatorStarter, args[2], args.length == 4 ? args[3] : "look");
               if (direction.equals("template-not-found")) {
                  this.send(sender, "messages.ibr-template-not-found", "&#FF0000&l✘ <#FF3E3E>Nie znaleziono szablonu o tej nazwie.");
               } else if (direction.equals("save-failed")) {
                  this.send(sender, "messages.ibr-save-failed", "&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać generatora. Sprawdź log serwera.");
               } else if (direction.equals("invalid-name")) {
                  this.send(sender, "messages.ibr-invalid-name", "&#FF0000&l✘ <#FF3E3E>Nazwa może zawierać tylko litery, cyfry, _ i - (maks. 32 znaki).");
               } else if (direction.equals("height-out-of-range")) {
                  this.send(sender, "messages.ibr-height-out-of-range", "&#FF0000&l✘ <#FF3E3E>Moduł nie mieści się na wysokości świata w miejscu startu.");
               } else if (direction.equals("invalid-direction")) {
                  this.send(
                     sender,
                     "messages.ibr-invalid-direction",
                     "&#FF0000&l✘ <#FF3E3E>Nieprawidłowy kierunek. Użyj north, northeast, east, southeast, south, southwest, west, northwest, look albo all."
                  );
               } else {
                  boolean allDirections = direction.startsWith("all:");
                  String generatorId = allDirections ? direction.substring("all:".length()) : direction;
                  this.send(
                     sender,
                     "messages.ibr-started",
                     "&#2DFF00&l✔ <#5FFF3C>Generator(y) &f{generator} <#5FFF3C>aktywny(e): &f{direction}<#5FFF3C>. Pokoje dołączają 4 kratki przed końcem pokoju.",
                     Map.of("{generator}", generatorId, "{direction}", allDirections ? "8 kierunków" : backrooms.status(direction))
                  );
               }
               break;
            case "setourroomprocentchanceofzmiana":
               if (args.length != 3 && args.length != 4) {
                  this.send(sender, "messages.command-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore ibr setourroomprocentchanceofzmiana <pokój> [0-100]");
                  return;
               }

               int variationChance = 20;
               if (args.length == 4) {
                  try {
                     variationChance = Integer.parseInt(args[3]);
                  } catch (NumberFormatException var20) {
                     variationChance = -1;
                  }
               }

               String variationResult = backrooms.setRoomVariationChance(args[2], variationChance);
               if (variationResult.startsWith("updated:")) {
                  this.send(
                     sender,
                     "messages.ibr-variation-updated",
                     "&#2DFF00&l✔ <#5FFF3C>Ustawiono zmianę ścian pokoju &f{room} <#5FFF3C>na &f{chance}%&7. Materiały pochodzą ze ścian szablonu.",
                     Map.of("{room}", args[2], "{chance}", variationResult.substring("updated:".length()))
                  );
               } else if (variationResult.equals("invalid-chance")) {
                  this.send(sender, "messages.ibr-invalid-chance", "&#FF0000&l✘ <#FF3E3E>Procent musi być liczbą od 0 do 100.");
               } else if (variationResult.equals("template-not-found")) {
                  this.send(sender, "messages.ibr-template-not-found", "&#FF0000&l✘ <#FF3E3E>Nie znaleziono szablonu o tej nazwie.");
               } else if (variationResult.equals("invalid-name")) {
                  this.send(sender, "messages.ibr-invalid-name", "&#FF0000&l✘ <#FF3E3E>Nazwa może zawierać tylko litery, cyfry, _ i - (maks. 32 znaki).");
               } else {
                  this.send(sender, "messages.ibr-save-failed", "&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać ustawienia losowości.");
               }
               break;
            case "list":
               this.send(
                  sender,
                  "messages.ibr-list",
                  "&#F5C542&lɪʙʀ &8» &7Szablony: &f{templates} &8| &7Generatory: &f{generators}",
                  Map.of("{templates}", String.join(", ", backrooms.templateNames()), "{generators}", String.join(", ", backrooms.generatorNames()))
               );
               break;
            case "region-save":
               if (args.length == 3 && sender instanceof Player regionSaver) {
                  String var31 = backrooms.saveProtectedRegion(regionSaver, args[2]);
                  switch (var31) {
                     case "saved":
                        this.send(
                           sender, "messages.ibr-region-saved", "&#2DFF00&l✔ <#5FFF3C>Zapisano region ochronny &f{region}&7.", Map.of("{region}", args[2])
                        );
                        return;
                     case "missing-selection":
                        this.send(sender, "messages.ibr-selection", "&#FF0000&l✘ <#FF3E3E>Najpierw zaznacz dwa punkty motyką regionu.");
                        return;
                     case "different-worlds":
                        this.send(sender, "messages.ibr-world", "&#FF0000&l✘ <#FF3E3E>Oba punkty muszą być w tym samym świecie.");
                        return;
                     case "invalid-name":
                        this.send(sender, "messages.ibr-invalid-name", "&#FF0000&l✘ <#FF3E3E>Nazwa może zawierać tylko litery, cyfry, _ i - (maks. 32 znaki).");
                        return;
                     default:
                        this.send(sender, "messages.ibr-save-failed", "&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać regionu. Sprawdź log serwera.");
                        return;
                  }
               }

               this.send(sender, "messages.command-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore ibr region-save <nazwa>");
               return;
            case "region-edit":
               if (args.length == 3 && sender instanceof Player regionEditor) {
                  String var32 = backrooms.editProtectedRegion(regionEditor, args[2]);
                  switch (var32) {
                     case "saved":
                        this.send(
                           sender,
                           "messages.ibr-region-edited",
                           "&#2DFF00&l✔ <#5FFF3C>Zmieniono zaznaczenie regionu &f{region}&7.",
                           Map.of("{region}", args[2])
                        );
                        return;
                     case "missing-selection":
                        this.send(sender, "messages.ibr-selection", "&#FF0000&l✘ <#FF3E3E>Najpierw zaznacz dwa punkty motyką regionu.");
                        return;
                     case "different-worlds":
                        this.send(sender, "messages.ibr-world", "&#FF0000&l✘ <#FF3E3E>Oba punkty muszą być w tym samym świecie.");
                        return;
                     case "region-not-found":
                        this.send(sender, "messages.ibr-region-not-found", "&#FF0000&l✘ <#FF3E3E>Nie znaleziono regionu ochronnego.");
                        return;
                     case "invalid-name":
                        this.send(sender, "messages.ibr-invalid-name", "&#FF0000&l✘ <#FF3E3E>Nazwa może zawierać tylko litery, cyfry, _ i - (maks. 32 znaki).");
                        return;
                     default:
                        this.send(sender, "messages.ibr-save-failed", "&#FF0000&l✘ <#FF3E3E>Nie udało się zmienić regionu. Sprawdź log serwera.");
                        return;
                  }
               }

               this.send(sender, "messages.command-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore ibr region-edit <nazwa>");
               return;
            case "region-remove":
               if (args.length != 3) {
                  this.send(sender, "messages.command-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore ibr region-remove <nazwa>");
                  return;
               }

               String result = backrooms.removeProtectedRegion(args[2]);
               if (result.equals("removed")) {
                  this.send(sender, "messages.ibr-region-removed", "&#2DFF00&l✔ <#5FFF3C>Usunięto region ochronny &f{region}&7.", Map.of("{region}", args[2]));
               } else if (result.equals("save-failed")) {
                  this.send(sender, "messages.ibr-save-failed", "&#FF0000&l✘ <#FF3E3E>Nie udało się usunąć regionu. Sprawdź log serwera.");
               } else if (result.equals("invalid-name")) {
                  this.send(sender, "messages.ibr-invalid-name", "&#FF0000&l✘ <#FF3E3E>Nazwa może zawierać tylko litery, cyfry, _ i - (maks. 32 znaki).");
               } else {
                  this.send(sender, "messages.ibr-region-not-found", "&#FF0000&l✘ <#FF3E3E>Nie znaleziono regionu ochronnego.");
               }
               break;
            case "region-list":
               this.send(
                  sender,
                  "messages.ibr-region-list",
                  "&#57D9FF&lɪʙʀ &8» &7Regiony ochronne: &f{regions}",
                  Map.of("{regions}", String.join(", ", backrooms.protectedRegionNames()))
               );
               break;
            case "setblindregion":
               if (args.length != 3) {
                  this.send(sender, "messages.command-usage", "Użycie: /mintcore ibr setblindregion <nazwa-pokoju|nazwa-regionu|off>");
                  return;
               }

               String blindRegionResult = backrooms.setBlindRegion(args[2]);
               if (blindRegionResult.equals("updated")) {
                  this.send(
                     sender,
                     "messages.ibr-blind-region-set",
                     "&#2DFF00&l✔ <#5FFF3C>Ustawiono pokój/region efektu Darkness: &f{region}&7.",
                     Map.of("{region}", args[2])
                  );
               } else if (blindRegionResult.equals("disabled")) {
                  this.send(sender, "messages.ibr-blind-region-disabled", "&#2DFF00&l✔ <#5FFF3C>Wyłączono region efektu Darkness.");
               } else if (blindRegionResult.equals("region-not-found")) {
                  this.send(sender, "messages.ibr-region-not-found", "&#FF0000&l✘ <#FF3E3E>Nie znaleziono pokoju ani regionu.");
               } else if (blindRegionResult.equals("invalid-name")) {
                  this.send(sender, "messages.ibr-invalid-name", "&#FF0000&l✘ <#FF3E3E>Nieprawidłowa nazwa regionu.");
               } else {
                  this.send(sender, "messages.ibr-save-failed", "&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać ustawienia regionu.");
               }
               break;
            case "status":
               if (args.length == 2) {
                  this.send(
                     sender,
                     "messages.ibr-status",
                     "&#F5C542&lɪʙʀ &8» &7Aktywne generatory: &f{status}",
                     Map.of("{status}", String.join(", ", backrooms.generatorNames()))
                  );
               } else if (args.length == 3) {
                  String status = backrooms.status(args[2]);
                  if (status == null) {
                     this.send(sender, "messages.ibr-no-generator", "&#FF0000&l✘ <#FF3E3E>Brak aktywnego generatora.");
                  } else {
                     this.send(sender, "messages.ibr-status", "&#F5C542&lɪʙʀ &8» &7Generator &f{status}", Map.of("{status}", args[2] + ": " + status));
                  }
               } else {
                  this.send(sender, "messages.command-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore ibr status [nazwa]");
               }
               break;
            case "stop":
               if (args.length != 3) {
                  this.send(sender, "messages.command-usage", "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore ibr stop <nazwa|all>");
               } else if (args[2].equalsIgnoreCase("all")) {
                  List<String> names = backrooms.generatorNames();
                  int stopped = 0;

                  for (String name : names) {
                     if (backrooms.stopGenerator(name)) {
                        stopped++;
                     }
                  }

                  this.send(sender, "messages.ibr-stopped", "&#2DFF00&l✔ <#5FFF3C>Zatrzymano aktywne generatory: &f" + stopped + "&7.");
               } else if (backrooms.stopGenerator(args[2])) {
                  this.send(sender, "messages.ibr-stopped", "&#2DFF00&l✔ <#5FFF3C>Zatrzymano generator &f" + args[2] + "&7.");
               } else {
                  this.send(sender, "messages.ibr-no-generator", "&#FF0000&l✘ <#FF3E3E>Nie ma aktywnego generatora o tej nazwie.");
               }
               break;
            default:
               this.send(
                  sender,
                  "messages.command-usage",
                  "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore ibr <wand|saven <nazwa>|setrho <nazwa> [kierunek]|setblindregion <region>|...>"
               );
         }
      }
   }

   private void sendCommandNotFound(CommandSender sender) {
      this.plugin.getLogger().warning("MintCore command access denied for sender " + sender.getName() + " (operator=" + sender.isOp() + ").");
      this.send(sender, "messages.no-permission", "&#FF0000&l✘ <#FF3E3E>Nie masz uprawnień do tej komendy.");
   }

   private void reloadResourcePacks(CommandSender sender) {
      this.plugin.reloadPlugin();
      int count = this.plugin.reloadOnlineResourcePacks();
      String path = count < 0 ? "messages.loadtxt-proxy-missing" : (count == 0 ? "messages.loadtxt-no-pack" : "messages.loadtxt");
      String fallback = count < 0
         ? "&#FF0000&l✘ <#FF3E3E>Nie można znaleźć świata proxy."
         : (count == 0 ? "&#FFF800&l⚠ <#FFFA3C>Brak włączonej paczki lub graczy online." : "&#2DFF00&l✔ <#5FFF3C>Wysłano paczkę zasobów do {count} graczy.");
      String message = Objects.requireNonNullElse(this.plugin.getConfig().getString(path), fallback);
      sender.sendMessage(LoginListener.text(message.replace("{count}", Integer.toString(Math.max(0, count)))));
   }

   private void sendUsage(CommandSender sender) {
      this.send(
         sender,
         "messages.command-usage",
         "&#FFF800&l⚠ <#FFFA3C>Użycie: /mintcore reload, /mintcore logincore reload, /mintcore dcreward <reload|give <gracz>>, /mintcore dailyparkour <setblock|removeblock>, /mintcore ekonomia <setwartosc <kwota>|setholo <tekst>|info>, /mintcore customitemy <gui|give <miecztp|ptasiepioro>>, /mintcore ochronapvp <zdejmij <nick>|zaloz <nick> <czas>>, /mintcore bot <reload|join <nick>|test <pytanie>|pasteai <bot> <instrukcja>|setnick <bot> <nick>|tp [gracz]|kick>, /mintcore ibr region <wand|create|edit|remove|list> lub /mintcore ibr <wand|saven|setrho|setblindregion|...>, /mintcore setserverspawn <nazwa-serwera> lub /mintcore antycheat <reload|on|off>"
      );
   }

   private long parseProtectionDuration(String value) {
      Matcher matcher = PROTECTION_DURATION.matcher(value.toLowerCase(Locale.ROOT));
      if (!matcher.matches()) {
         return -1L;
      } else {
         try {
            long amount = Long.parseLong(matcher.group(1));
            String multiplier = matcher.group(2);

            return Math.multiplyExact(amount, switch (multiplier) {
               case "s" -> 1000L;
               case "h" -> 3600000L;
               case "d" -> 86400000L;
               default -> 60000L;
            });
         } catch (ArithmeticException | NumberFormatException var91) {
            return -1L;
         }
      }
   }

   private void send(CommandSender sender, String path, String fallback) {
      this.send(sender, path, fallback, Map.of());
   }

   private void send(CommandSender sender, String path, String fallback, Map<String, String> replacements) {
      String message = Objects.requireNonNullElse(this.plugin.getConfig().getString(path), fallback);

      for (Entry<String, String> replacement : replacements.entrySet()) {
         message = message.replace(replacement.getKey(), replacement.getValue());
      }

      sender.sendMessage(LoginListener.text(Objects.requireNonNullElse(message, fallback)));
   }

   private boolean isAnticheat(String value) {
      return value.equalsIgnoreCase("antycheat") || value.equalsIgnoreCase("anticheat");
   }
}
