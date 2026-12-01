package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

public final class ChequeService implements Listener {
   static final NamespacedKey CHEQUE_CODE_KEY = new NamespacedKey("mintcore", "cheque_code");
   private static final NamespacedKey HOLOGRAM_KEY = new NamespacedKey("mintcore", "cheque_hologram");
   private static final String ACTIVE = "active";
   private static final String COMPROMISED = "compromised";
   private static final String REDEEMED = "redeemed";
   private static final DateTimeFormatter AUDIT_TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
   private static final String HOLOGRAM_TAG = "mintcore_cheque_hologram";
   private static final Pattern AMOUNT_PATTERN = Pattern.compile(
      "([0-9]+(?:[.,][0-9]{1,2})?)(kwadl|kwad|kwint|sekst|sept|okt|non|dec|biliard|tryliard|trylion|bld|try|trl|mln|mld|bln|k|m|b|t)?", 2
   );
   private static final Pattern CODE_PATTERN = Pattern.compile("[0-9]{10}");
   private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
   private final LoginCore plugin;
   private final EconomyModule economy;
   private final File ledgerFile;
   private final File auditLogFile;
   private final YamlConfiguration ledger;
   private final SecureRandom random = new SecureRandom();
   private final Map<UUID, ChequeService.DropLabel> dropLabels = new HashMap<>();
   private final Map<String, String> lastHolderByCode = new HashMap<>();
   private BukkitTask scanTask;
   private BukkitTask hologramTask;

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP2"},
      justification = "The service uses its owning plugin and economy."
   )
   public ChequeService(LoginCore plugin, EconomyModule economy) {
      this.plugin = plugin;
      this.economy = economy;
      this.ledgerFile = new File(plugin.getDataFolder(), "checks.yml");
      this.auditLogFile = new File(plugin.getDataFolder(), "czeklog.log");
      this.ledger = YamlConfiguration.loadConfiguration(this.ledgerFile);
   }

   public void start() {
      this.scanTask = Bukkit.getScheduler().runTaskTimer(this.plugin, () -> this.scanCheques(), 20L, 20L);
      this.hologramTask = Bukkit.getScheduler().runTaskTimer(this.plugin, this::updateDropLabels, 5L, 5L);
   }

   public void shutdown() {
      if (this.scanTask != null) {
         this.scanTask.cancel();
      }

      if (this.hologramTask != null) {
         this.hologramTask.cancel();
      }

      this.dropLabels.values().forEach(label -> {
         if (label.stand().isValid()) {
            label.stand().remove();
         }
      });
      this.dropLabels.clear();
   }

   static Optional<BigDecimal> parseAmount(String input) {
      if (input == null) {
         return Optional.empty();
      } else {
         Matcher matcher = AMOUNT_PATTERN.matcher(input.trim());
         if (!matcher.matches()) {
            return Optional.empty();
         } else {
            String suffix = matcher.group(2) == null ? "" : matcher.group(2).toLowerCase(Locale.ROOT);

            BigDecimal multiplier = switch (suffix) {
               case "k" -> BigDecimal.valueOf(1000L);
               case "m", "mln" -> BigDecimal.valueOf(1000000L);
               case "b", "mld" -> BigDecimal.valueOf(1000000000L);
               case "bln", "t" -> BigDecimal.valueOf(1000000000000L);
               case "bld", "biliard" -> BigDecimal.ONE.movePointRight(15);
               case "trl", "trylion" -> BigDecimal.ONE.movePointRight(18);
               case "try", "tryliard" -> BigDecimal.ONE.movePointRight(21);
               case "kwad" -> BigDecimal.ONE.movePointRight(24);
               case "kwadl" -> BigDecimal.ONE.movePointRight(27);
               case "kwint" -> BigDecimal.ONE.movePointRight(30);
               case "sekst" -> BigDecimal.ONE.movePointRight(33);
               case "sept" -> BigDecimal.ONE.movePointRight(36);
               case "okt" -> BigDecimal.ONE.movePointRight(39);
               case "non" -> BigDecimal.ONE.movePointRight(42);
               case "dec" -> BigDecimal.ONE.movePointRight(45);
               default -> BigDecimal.ONE;
            };
            BigDecimal amount = new BigDecimal(matcher.group(1).replace(',', '.')).multiply(multiplier).stripTrailingZeros();
            return amount.signum() > 0 && Double.isFinite(amount.doubleValue()) ? Optional.of(amount) : Optional.empty();
         }
      }
   }

   static String formatAmount(BigDecimal amount) {
      return amount.stripTrailingZeros().toPlainString();
   }

   static String formatDisplayAmount(BigDecimal amount) {
      BigDecimal normalized = amount.stripTrailingZeros();
      if (normalized.compareTo(BigDecimal.ONE.movePointRight(45)) >= 0) {
         return compactDisplayAmount(normalized.divide(BigDecimal.ONE.movePointRight(45))) + "DEC";
      } else if (normalized.compareTo(BigDecimal.ONE.movePointRight(42)) >= 0) {
         return compactDisplayAmount(normalized.divide(BigDecimal.ONE.movePointRight(42))) + "NON";
      } else if (normalized.compareTo(BigDecimal.ONE.movePointRight(39)) >= 0) {
         return compactDisplayAmount(normalized.divide(BigDecimal.ONE.movePointRight(39))) + "OKT";
      } else if (normalized.compareTo(BigDecimal.ONE.movePointRight(36)) >= 0) {
         return compactDisplayAmount(normalized.divide(BigDecimal.ONE.movePointRight(36))) + "SEPT";
      } else if (normalized.compareTo(BigDecimal.ONE.movePointRight(33)) >= 0) {
         return compactDisplayAmount(normalized.divide(BigDecimal.ONE.movePointRight(33))) + "SEXT";
      } else if (normalized.compareTo(BigDecimal.ONE.movePointRight(30)) >= 0) {
         return compactDisplayAmount(normalized.divide(BigDecimal.ONE.movePointRight(30))) + "KWINT";
      } else if (normalized.compareTo(BigDecimal.ONE.movePointRight(27)) >= 0) {
         return compactDisplayAmount(normalized.divide(BigDecimal.ONE.movePointRight(27))) + "KWADL";
      } else if (normalized.compareTo(BigDecimal.ONE.movePointRight(24)) >= 0) {
         return compactDisplayAmount(normalized.divide(BigDecimal.ONE.movePointRight(24))) + "KWAD";
      } else if (normalized.compareTo(BigDecimal.ONE.movePointRight(21)) >= 0) {
         return compactDisplayAmount(normalized.divide(BigDecimal.ONE.movePointRight(21))) + "TRYLIARD";
      } else if (normalized.compareTo(BigDecimal.ONE.movePointRight(18)) >= 0) {
         return compactDisplayAmount(normalized.divide(BigDecimal.ONE.movePointRight(18))) + "TRYLION";
      } else if (normalized.compareTo(BigDecimal.ONE.movePointRight(15)) >= 0) {
         return compactDisplayAmount(normalized.divide(BigDecimal.ONE.movePointRight(15))) + "BILIARD";
      } else if (normalized.compareTo(BigDecimal.valueOf(1000000000000L)) >= 0) {
         return compactDisplayAmount(normalized.divide(BigDecimal.valueOf(1000000000000L))) + "BLN";
      } else if (normalized.compareTo(BigDecimal.valueOf(1000000000L)) >= 0) {
         return compactDisplayAmount(normalized.divide(BigDecimal.valueOf(1000000000L))) + "MLD";
      } else if (normalized.compareTo(BigDecimal.valueOf(1000000L)) >= 0) {
         return compactDisplayAmount(normalized.divide(BigDecimal.valueOf(1000000L))) + "MLN";
      } else {
         return normalized.compareTo(BigDecimal.valueOf(1000L)) >= 0
            ? compactDisplayAmount(normalized.divide(BigDecimal.valueOf(1000L))) + "K"
            : compactDisplayAmount(normalized);
      }
   }

   private static String compactDisplayAmount(BigDecimal amount) {
      return amount.setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
   }

   static boolean isChequeItem(ItemStack item) {
      return chequeCode(item) != null;
   }

   private static String chequeCode(ItemStack item) {
      if (item != null && item.getType() == Material.PAPER && item.hasItemMeta()) {
         String code = (String)item.getItemMeta().getPersistentDataContainer().get(CHEQUE_CODE_KEY, PersistentDataType.STRING);
         return code != null && CODE_PATTERN.matcher(code).matches() ? code : null;
      } else {
         return null;
      }
   }

   public boolean issue(Player player, BigDecimal amount) {
      int emptySlot = player.getInventory().firstEmpty();
      if (emptySlot < 0) {
         this.fail(player, "&#FF0000&l✘ <#FF3E3E>Brak miejsca w ekwipunku na czek.");
         return false;
      } else if (amount.signum() > 0 && Double.isFinite(amount.doubleValue())) {
         String code = this.nextCode();
         ItemStack cheque = this.createCheque(code, amount);
         if (!this.economy.withdrawForCheque(player, amount.doubleValue())) {
            this.fail(player, "&#FF0000&l✘ <#FF3E3E>Nie udało się pobrać kwoty z konta. Sprawdź saldo i dostępność ekonomii.");
            return false;
         } else {
            String path = this.entryPath(code);
            long createdAt = System.currentTimeMillis();
            this.ledger.set(path + ".amount", amount.toPlainString());
            this.ledger.set(path + ".state", "active");
            this.ledger.set(path + ".created-at", createdAt);
            this.ledger.set(path + ".created-by", player.getName());
            this.ledger.set(path + ".created-by-uuid", player.getUniqueId().toString());
            if (!this.saveLedger()) {
               if (!this.economy.depositCheque(player, amount.doubleValue())) {
                  this.plugin.getLogger().severe("Nie udało się zwrócić kwoty za niewydany czek graczowi " + player.getName() + ".");
               }

               this.ledger.set(path, null);
               this.saveLedger();
               this.fail(player, "&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać czeku.");
               return false;
            } else {
               player.getInventory().setItem(emptySlot, cheque);
               this.appendAuditRecord(
                  createdAt,
                  "WYSTAWIONO | kod=" + code + " | gracz=" + player.getName() + " | uuid=" + player.getUniqueId() + " | kwota=$" + formatAmount(amount)
               );
               player.playSound(player.getLocation(), "mintsmp:menu_click", 1.0F, 1.0F);
               player.sendMessage(LoginListener.text("&#2DFF00&l✔ <#5FFF3C>Utworzono czek na &#00FF26$" + formatAmount(amount) + "<#5FFF3C>."));
               return true;
            }
         }
      } else {
         this.fail(player, "&#FF0000&l✘ <#FF3E3E>Kwota czeku musi być większa od 0.");
         return false;
      }
   }

   private ItemStack createCheque(String code, BigDecimal amount) {
      ItemStack item = new ItemStack(Material.PAPER);
      ItemMeta meta = item.getItemMeta();
      if (meta == null) {
         throw new IllegalStateException("Papier czeku nie udostępnia metadanych.");
      } else {
         meta.setCustomModelData(67);
         meta.displayName(LoginListener.text("&fCzek &#00FF26" + formatDisplayAmount(amount) + "$").decoration(TextDecoration.ITALIC, false));
         meta.lore(
            List.of(
               LoginListener.text("&#FCFF00Informacje:").decoration(TextDecoration.ITALIC, false),
               LoginListener.text("&#FCFF00| &fPo użyciu zasila konto określoną").decoration(TextDecoration.ITALIC, false),
               LoginListener.text("&#FCFF00| &filością &#00FF26pieniędzy&f.").decoration(TextDecoration.ITALIC, false),
               LoginListener.text("&#000000&o&n&m&k" + code)
            )
         );
         meta.getPersistentDataContainer().set(CHEQUE_CODE_KEY, PersistentDataType.STRING, code);
         if (!item.setItemMeta(meta)) {
            throw new IllegalStateException("Nie udało się zapisać danych czeku.");
         } else {
            return item;
         }
      }
   }

   private String nextCode() {
      for (int attempt = 0; attempt < 100; attempt++) {
         String code = String.format(Locale.ROOT, "%010d", this.random.nextLong(1000000000L, 10000000000L));
         if (!this.ledger.contains(this.entryPath(code))) {
            return code;
         }
      }

      throw new IllegalStateException("Nie udało się wygenerować unikalnego kodu czeku.");
   }

   @EventHandler
   public void onRedeem(PlayerInteractEvent event) {
      if (event.getHand() == EquipmentSlot.HAND && event.getAction().isRightClick() && chequeCode(event.getItem()) != null) {
         event.setCancelled(true);
         Player player = event.getPlayer();
         this.scanCheques(player);
         ItemStack held = player.getInventory().getItemInMainHand();
         String code = chequeCode(held);
         if (code != null) {
            this.redeem(player, held, code, () -> player.getInventory().setItemInMainHand(new ItemStack(Material.AIR)));
         }
      }
   }

   private void redeem(Player player, ItemStack cheque, String code, Runnable removeCheque) {
      String path = this.entryPath(code);
      if (this.isValidCheque(cheque, code) && "active".equals(this.ledger.getString(path + ".state"))) {
         String amountText = this.ledger.getString(path + ".amount");
         if (amountText == null) {
            this.plugin.getLogger().severe("Brak kwoty zapisanej dla czeku " + code + ".");
            removeCheque.run();
            this.fail(player, "&#FF0000&l✘ <#FF3E3E>Nie udało się zrealizować tego czeku.");
         } else {
            BigDecimal amount;
            try {
               amount = new BigDecimal(amountText);
            } catch (NumberFormatException var11) {
               this.plugin.getLogger().severe("Nieprawidłowa kwota zapisana dla czeku " + code + ".");
               removeCheque.run();
               this.fail(player, "&#FF0000&l✘ <#FF3E3E>Nie udało się zrealizować tego czeku.");
               return;
            }

            if (amount.signum() <= 0) {
               this.plugin.getLogger().severe("Nieprawidłowa kwota zapisana dla czeku " + code + ".");
               removeCheque.run();
               this.fail(player, "&#FF0000&l✘ <#FF3E3E>Nie udało się zrealizować tego czeku.");
            } else {
               long redeemedAt = System.currentTimeMillis();
               this.ledger.set(path + ".state", "redeemed");
               this.ledger.set(path + ".redeemed-at", redeemedAt);
               this.ledger.set(path + ".redeemed-by", player.getName());
               this.ledger.set(path + ".redeemed-by-uuid", player.getUniqueId().toString());
               if (!this.saveLedger()) {
                  this.ledger.set(path + ".state", "active");
                  this.clearRedemptionDetails(path);
                  this.fail(player, "&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać realizacji czeku.");
               } else if (!this.economy.depositCheque(player, amount.doubleValue())) {
                  this.ledger.set(path + ".state", "active");
                  this.clearRedemptionDetails(path);
                  if (!this.saveLedger()) {
                     removeCheque.run();
                  }

                  this.fail(player, "&#FF0000&l✘ <#FF3E3E>Nie udało się wpłacić pieniędzy z czeku.");
               } else {
                  removeCheque.run();
                  String issueTimestamp = this.ledger.contains(path + ".created-at")
                     ? formattedTimestamp(this.ledger.getLong(path + ".created-at"))
                     : "brak danych";
                  this.appendAuditRecord(
                     redeemedAt,
                     "ZREALIZOWANO | kod="
                        + code
                        + " | wystawił="
                        + this.ledger.getString(path + ".created-by", "nieznany")
                        + " | wystawca-uuid="
                        + this.ledger.getString(path + ".created-by-uuid", "nieznany")
                        + " | wystawiono="
                        + issueTimestamp
                        + " | zrealizował="
                        + player.getName()
                        + " | odbiorca-uuid="
                        + player.getUniqueId()
                        + " | kwota=$"
                        + formatAmount(amount)
                  );
                  player.playSound(player.getLocation(), "mintsmp:menu_click", 1.0F, 1.0F);
                  player.sendMessage(LoginListener.text("&#2DFF00&l✔ <#5FFF3C>Zrealizowano czek na &#00FF26$" + formatAmount(amount) + "<#5FFF3C>."));
               }
            }
         }
      } else {
         removeCheque.run();
         this.fail(player, "&#FF0000&l✘ <#FF3E3E>Ten czek jest nieprawidłowy lub został już użyty.");
      }
   }

   private boolean isValidCheque(ItemStack item, String code) {
      if (item != null && item.getType() == Material.PAPER && item.hasItemMeta()) {
         ItemMeta meta = item.getItemMeta();
         List<Component> lore = meta.lore();
         return Integer.valueOf(67).equals(meta.getCustomModelData())
            && code.equals(chequeCode(item))
            && lore != null
            && !lore.isEmpty()
            && CODE_PATTERN.matcher(PLAIN.serialize(lore.get(lore.size() - 1))).matches()
            && code.equals(PLAIN.serialize(lore.get(lore.size() - 1)));
      } else {
         return false;
      }
   }

   private void fail(Player player, String message) {
      player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0F, 1.0F);
      player.sendMessage(LoginListener.text(message));
   }

   @EventHandler
   public void onDrop(PlayerDropItemEvent event) {
      Item item = event.getItemDrop();
      String code = chequeCode(item.getItemStack());
      if (code != null) {
         this.lastHolderByCode.put(code, event.getPlayer().getName());
         if ("active".equals(this.ledger.getString(this.entryPath(code) + ".state")) && this.isValidCheque(item.getItemStack(), code)) {
            this.protectChequeDrop(item);
            this.spawnDropLabel(item, code);
         }

         Bukkit.getScheduler().runTask(this.plugin, () -> this.scanCheques(event.getPlayer()));
      }
   }

   @EventHandler
   public void onPickup(EntityPickupItemEvent event) {
      Item item = event.getItem();
      if (chequeCode(item.getItemStack()) != null) {
         if (event.getEntity() instanceof Player player) {
            Bukkit.getScheduler().runTask(this.plugin, () -> {
               this.removeDropLabel(item);
               if (player.isOnline()) {
                  this.scanCheques(player);
               }
            });
         } else {
            Bukkit.getScheduler().runTask(this.plugin, () -> this.removeDropLabel(item));
         }
      }
   }

   @EventHandler
   public void onDespawn(ItemDespawnEvent event) {
      Item item = event.getEntity();
      String code = chequeCode(item.getItemStack());
      if (code != null && "active".equals(this.ledger.getString(this.entryPath(code) + ".state")) && this.isValidCheque(item.getItemStack(), code)) {
         event.setCancelled(true);
         this.protectChequeDrop(item);
      } else {
         this.removeDropLabel(item);
      }
   }

   @EventHandler
   public void onInventoryClick(InventoryClickEvent event) {
      if (event.getWhoClicked() instanceof Player player) {
         Bukkit.getScheduler().runTask(this.plugin, () -> {
            if (player.isOnline()) {
               this.scanCheques(player);
            }
         });
      }
   }

   @EventHandler
   public void onInventoryDrag(InventoryDragEvent event) {
      if (event.getWhoClicked() instanceof Player player) {
         Bukkit.getScheduler().runTask(this.plugin, () -> {
            if (player.isOnline()) {
               this.scanCheques(player);
            }
         });
      }
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent event) {
      Bukkit.getScheduler().runTask(this.plugin, () -> this.scanCheques(event.getPlayer()));
   }

   private void scanCheques() {
      this.scanCheques(null);
   }

   private void scanCheques(Player suspectedPlayer) {
      Map<String, List<ChequeService.Occurrence>> occurrencesByCode = new HashMap<>();
      Set<String> codesToPurge = new HashSet<>();
      Set<Inventory> seenInventories = Collections.newSetFromMap(new IdentityHashMap<>());

      for (Player player : Bukkit.getOnlinePlayers()) {
         this.addInventoryOccurrences(player, player.getInventory(), occurrencesByCode, codesToPurge, seenInventories);
         this.addInventoryOccurrences(player, player.getEnderChest(), occurrencesByCode, codesToPurge, seenInventories);
         this.addInventoryOccurrences(player, player.getOpenInventory().getTopInventory(), occurrencesByCode, codesToPurge, seenInventories);
         ItemStack cursor = player.getItemOnCursor();
         this.addOccurrence(cursor, player.getName(), occurrencesByCode, codesToPurge);
      }

      for (World world : Bukkit.getWorlds()) {
         for (Item item : world.getEntitiesByClass(Item.class)) {
            String code = chequeCode(item.getItemStack());
            if (code != null && "active".equals(this.ledger.getString(this.entryPath(code) + ".state")) && this.isValidCheque(item.getItemStack(), code)) {
               this.protectChequeDrop(item);
               this.spawnDropLabel(item, code);
            }

            this.addOccurrence(item.getItemStack(), null, occurrencesByCode, codesToPurge);
         }
      }

      Set<String> compromisedCodes = new HashSet<>();

      for (Entry<String, List<ChequeService.Occurrence>> entry : occurrencesByCode.entrySet()) {
         String code = entry.getKey();
         String state = this.ledger.getString(this.entryPath(code) + ".state");
         if (!"active".equals(state)) {
            codesToPurge.add(code);
         } else {
            int count = entry.getValue().stream().mapToInt(ChequeService.Occurrence::amount).sum();
            if (count > 1) {
               this.ledger.set(this.entryPath(code) + ".state", "compromised");
               compromisedCodes.add(code);
               codesToPurge.add(code);
            } else {
               for (ChequeService.Occurrence occurrence : entry.getValue()) {
                  if (occurrence.playerName() != null) {
                     this.lastHolderByCode.put(code, occurrence.playerName());
                  }
               }
            }
         }
      }

      if (!compromisedCodes.isEmpty()) {
         this.saveLedger();
      }

      codesToPurge.forEach(this::purgeCheque);
      if (!compromisedCodes.isEmpty()) {
         for (String code : compromisedCodes) {
            this.alertCopiedCheque(this.copiedChequePlayerName(occurrencesByCode.get(code), code, suspectedPlayer));
         }
      }
   }

   private String copiedChequePlayerName(List<ChequeService.Occurrence> occurrences, String code, Player suspectedPlayer) {
      if (suspectedPlayer != null) {
         String name = suspectedPlayer.getName();
         boolean holdsCheque = occurrences.stream().map(ChequeService.Occurrence::playerName).anyMatch(name::equals);
         if (holdsCheque || name.equals(this.lastHolderByCode.get(code))) {
            return name;
         }
      }

      return occurrences.stream()
         .map(ChequeService.Occurrence::playerName)
         .filter(namex -> namex != null)
         .findFirst()
         .orElse(this.lastHolderByCode.getOrDefault(code, "nieznany"));
   }

   private void addInventoryOccurrences(
      Player player,
      Inventory inventory,
      Map<String, List<ChequeService.Occurrence>> occurrencesByCode,
      Set<String> codesToPurge,
      Set<Inventory> seenInventories
   ) {
      if (seenInventories.add(inventory)) {
         for (int slot = 0; slot < inventory.getSize(); slot++) {
            this.addOccurrence(inventory.getItem(slot), player.getName(), occurrencesByCode, codesToPurge);
         }
      }
   }

   private void addOccurrence(ItemStack stack, String playerName, Map<String, List<ChequeService.Occurrence>> occurrencesByCode, Set<String> codesToPurge) {
      String code = chequeCode(stack);
      if (code != null) {
         if (!this.isValidCheque(stack, code)) {
            codesToPurge.add(code);
         } else {
            occurrencesByCode.computeIfAbsent(code, ignored -> new ArrayList<>()).add(new ChequeService.Occurrence(stack.getAmount(), playerName));
         }
      }
   }

   private void purgeCheque(String code) {
      Set<Inventory> seenInventories = Collections.newSetFromMap(new IdentityHashMap<>());

      for (Player player : Bukkit.getOnlinePlayers()) {
         boolean changed = this.purgeInventory(player.getInventory(), code, seenInventories);
         changed |= this.purgeInventory(player.getEnderChest(), code, seenInventories);
         changed |= this.purgeInventory(player.getOpenInventory().getTopInventory(), code, seenInventories);
         if (code.equals(chequeCode(player.getItemOnCursor()))) {
            player.setItemOnCursor(new ItemStack(Material.AIR));
            changed = true;
         }

         if (changed) {
            player.updateInventory();
         }
      }

      for (World world : Bukkit.getWorlds()) {
         for (Item item : world.getEntitiesByClass(Item.class)) {
            if (code.equals(chequeCode(item.getItemStack()))) {
               this.removeDropLabel(item);
               item.remove();
            }
         }
      }
   }

   private boolean purgeInventory(Inventory inventory, String code, Set<Inventory> seenInventories) {
      if (!seenInventories.add(inventory)) {
         return false;
      } else {
         boolean changed = false;

         for (int slot = 0; slot < inventory.getSize(); slot++) {
            if (code.equals(chequeCode(inventory.getItem(slot)))) {
               inventory.clear(slot);
               changed = true;
            }
         }

         return changed;
      }
   }

   private void alertCopiedCheque(String playerName) {
      String message = "&#FF0000&l⚠ <#FF3E3E>Gracz &f" + playerName + " <#FF3E3E>miał skopiowany czek!";

      for (Player recipient : Bukkit.getOnlinePlayers()) {
         if (recipient.hasPermission("czek.alert")) {
            recipient.sendMessage(LoginListener.text(message));
            recipient.playSound(recipient.getLocation(), Sound.ENTITY_WITHER_SPAWN, 10.0F, 0.6F);
         }
      }
   }

   private void spawnDropLabel(Item item, String code) {
      if (!this.dropLabels.containsKey(item.getUniqueId())) {
         String amountText = this.ledger.getString(this.entryPath(code) + ".amount");
         if (amountText != null) {
            BigDecimal amount;
            try {
               amount = new BigDecimal(amountText);
            } catch (NumberFormatException var6) {
               return;
            }

            ArmorStand stand = (ArmorStand)item.getWorld().spawn(item.getLocation().add(0.0, 0.5, 0.0), ArmorStand.class, hologram -> {
               hologram.setInvisible(true);
               hologram.setMarker(true);
               hologram.setGravity(false);
               hologram.setInvulnerable(true);
               hologram.setSilent(true);
               hologram.setPersistent(false);
               hologram.setCollidable(false);
               hologram.setCustomNameVisible(true);
               hologram.addScoreboardTag("mintcore_cheque_hologram");
               hologram.getPersistentDataContainer().set(HOLOGRAM_KEY, PersistentDataType.BYTE, (byte)1);
               hologram.customName(LoginListener.text("&#0EFF00&lᴄᴢᴇᴋ&r &8• &#0EFF00$" + formatDisplayAmount(amount)));
            });
            this.dropLabels.put(item.getUniqueId(), new ChequeService.DropLabel(item, stand));
         }
      }
   }

   private void protectChequeDrop(Item item) {
      item.setUnlimitedLifetime(true);
   }

   private void updateDropLabels() {
      for (Entry<UUID, ChequeService.DropLabel> entry : List.copyOf(this.dropLabels.entrySet())) {
         ChequeService.DropLabel label = entry.getValue();
         String code = chequeCode(label.item().getItemStack());
         if (!label.item().isValid() || !label.stand().isValid() || code == null || !"active".equals(this.ledger.getString(this.entryPath(code) + ".state"))) {
            this.removeDropLabel(label.item());
         } else if (label.stand().getWorld() != label.item().getWorld()) {
            this.removeDropLabel(label.item());
            this.spawnDropLabel(label.item(), code);
         } else {
            label.stand().teleport(label.item().getLocation().add(0.0, 0.5, 0.0));
         }
      }
   }

   private void removeDropLabel(Entity item) {
      ChequeService.DropLabel label = this.dropLabels.remove(item.getUniqueId());
      if (label != null && label.stand().isValid()) {
         label.stand().remove();
      }
   }

   private void clearRedemptionDetails(String path) {
      this.ledger.set(path + ".redeemed-at", null);
      this.ledger.set(path + ".redeemed-by", null);
      this.ledger.set(path + ".redeemed-by-uuid", null);
   }

   void appendAuditRecord(long timestamp, String record) {
      String line = formattedTimestamp(timestamp) + " | " + record;
      Path file = this.auditLogFile.toPath();

      try {
         Files.createDirectories(file.getParent());
         Files.writeString(file, line + System.lineSeparator(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
      } catch (IOException var7) {
         this.plugin.getLogger().severe("Nie można dopisać wpisu do czeklog.log: " + var7.getMessage());
      }

      this.plugin.getLogger().info("[MintCore | Czek] " + line);
   }

   private static String formattedTimestamp(long timestamp) {
      return AUDIT_TIMESTAMP.format(Instant.ofEpochMilli(timestamp));
   }

   private String entryPath(String code) {
      return "issued." + code;
   }

   private boolean saveLedger() {
      Path file = this.ledgerFile.toPath().toAbsolutePath();
      Path parent = file.getParent();
      if (parent == null) {
         this.plugin.getLogger().severe("Nie można ustalić katalogu checks.yml.");
         return false;
      } else {
         Path temporaryFile = file.resolveSibling(this.ledgerFile.getName() + ".tmp");

         try {
            Files.createDirectories(parent);
            this.ledger.save(temporaryFile.toFile());

            try {
               Files.move(temporaryFile, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException var5) {
               Files.move(temporaryFile, file, StandardCopyOption.REPLACE_EXISTING);
            }

            return true;
         } catch (IOException var6) {
            this.plugin.getLogger().severe("Nie można zapisać checks.yml: " + var6.getMessage());
            return false;
         }
      }
   }

   private record DropLabel(Item item, ArmorStand stand) {
   }

   private record Occurrence(int amount, String playerName) {
   }
}
