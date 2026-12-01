package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.io.File;
import java.io.IOException;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.function.ToDoubleFunction;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.format.TextDecoration.State;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.ShulkerBox;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ArmorMeta;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.scheduler.BukkitTask;

@SuppressFBWarnings(
   value = {"EI_EXPOSE_REP2"},
   justification = "The module owns Bukkit plugin services and GUI state."
)
public final class EconomyModule implements Listener {
   private static final String[] BALANCE_SUFFIXES = {
      "", "K", "M", "B", "T", "Qa", "Qi", "Sx", "Sp", "Oc", "No", "Dc", "Ud", "Dd", "Td", "Qad", "Qid", "Sxd", "Spd", "Ocd", "Nod", "Vg"
   };

   private static final int SELLABLE_SLOTS = 45;
   private static final int GUI_SIZE = 54;
   private static final int MAX_SHULKER_NESTING = 8;
   private static final long PET_DAY_MILLIS = 86_400_000L;
   private static final NamespacedKey PRICE_LORE_KEY = new NamespacedKey("mintcore", "unit_price_lore");
   private static final NamespacedKey SELLWAND_KEY = new NamespacedKey("mintcore", "sellwand");
   private static final NamespacedKey ITEM_HOLOGRAM_KEY = new NamespacedKey("mintcore", "item_hologram");
   private static final double DEFAULT_PET_SELL_PRICE = 120_000.0;
   private static final double DEFAULT_PET_SELL_PRICE_PER_30_DAYS = 500.0;
   private static final double DEFAULT_COSTUME_SELL_PRICE = 120_000.0;
   private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();
   private static final TextColor SELL_GREEN = TextColor.color(982784);
   private final LoginCore plugin;
   private final YamlConfiguration economyData;
   private final File economyFile;
   private final NamespacedKey wardrobePetKey;
   private final NamespacedKey wardrobePetDaysKey;
   private final NamespacedKey wardrobePetDurationKey;
   private final NamespacedKey wardrobeCostumeKey;
   private Economy economy;
   private BukkitTask riseTask;
   private final Map<UUID, ArmorStand> itemHolograms = new HashMap<>();

   public EconomyModule(LoginCore plugin) {
      this.plugin = plugin;
      this.economyFile = new File(plugin.getDataFolder(), "economy.yml");
      this.economyData = YamlConfiguration.loadConfiguration(this.economyFile);
      this.wardrobePetKey = new NamespacedKey(plugin, "szafka_pet");
      this.wardrobePetDaysKey = new NamespacedKey(plugin, "szafka_pet_days");
      this.wardrobePetDurationKey = new NamespacedKey(plugin, "szafka_pet_duration");
      this.wardrobeCostumeKey = new NamespacedKey(plugin, "szafka_kostium");
      this.migrateDefaultPrices();
   }

   public void start() {
      this.setupEconomy();
      this.riseTask = Bukkit.getScheduler()
         .runTaskTimer(
            this.plugin,
            this::risePrices,
            this.plugin.getConfig().getLong("economy.rise-every-ticks", 6000L),
            this.plugin.getConfig().getLong("economy.rise-every-ticks", 6000L)
         );
      Bukkit.getScheduler().runTaskTimer(this.plugin, this::updateItemHolograms, 10L, 10L);
   }

   public void shutdown() {
      if (this.riseTask != null) {
         this.riseTask.cancel();
      }

      this.itemHolograms.values().forEach(stand -> {
         if (stand.isValid()) {
            stand.remove();
         }
      });
      this.itemHolograms.clear();
   }

   public ItemStack createSellwand() {
      ItemStack sellwand = new ItemStack(Material.STICK);
      ItemMeta meta = sellwand.getItemMeta();
      if (meta == null) {
         this.plugin.getLogger().warning("Nie udało się utworzyć przedmiotu sellwand.");
         return null;
      } else {
         meta.setCustomModelData(1);
         meta.displayName(LoginListener.text("&#00FF26sellwand"));
         meta.lore(List.of(LoginListener.text("&8• &#8AFF00ᴋʟɪᴋɴɪᴊ ᴡ ʙʟᴏᴋ"), LoginListener.text("&8• &#8AFF00ᴀʙʏ &nѕᴘʀᴢᴇᴅᴀᴄ&r &#8AFF00ᴊᴇɢᴏ ᴢᴀᴡᴀʀᴛᴏѕᴄ")));
         meta.getPersistentDataContainer().set(SELLWAND_KEY, PersistentDataType.BYTE, (byte)1);
         if (!sellwand.setItemMeta(meta)) {
            this.plugin.getLogger().warning("Nie udało się zapisać danych przedmiotu sellwand.");
            return null;
         } else {
            return sellwand;
         }
      }
   }

   private double getWardrobeSellPrice(ItemStack item) {
      ItemMeta meta = item.getItemMeta();
      if (meta == null) {
         return -1.0;
      }

      var data = meta.getPersistentDataContainer();
      String petId = data.get(this.wardrobePetKey, PersistentDataType.STRING);
      if (petId != null) {
         Long durationMillis = data.get(this.wardrobePetDurationKey, PersistentDataType.LONG);
         if (durationMillis == null) {
            Integer days = data.get(this.wardrobePetDaysKey, PersistentDataType.INTEGER);
            if (days == null || days < 1) {
               this.plugin.getLogger().warning("Pominięto sprzedaż peta " + petId + ": brak prawidłowego czasu.");
               return 0.0;
            }
            durationMillis = days * PET_DAY_MILLIS;
         }
         if (durationMillis <= 0L) {
            this.plugin.getLogger().warning("Pominięto sprzedaż peta " + petId + ": czas musi być większy od zera.");
            return 0.0;
         }

         double basePrice = this.configuredWardrobePrice("economy.pet-base-sell-price", DEFAULT_PET_SELL_PRICE);
         double extraPrice = this.configuredWardrobePrice(
            "economy.pet-extra-30-day-sell-price",
            DEFAULT_PET_SELL_PRICE_PER_30_DAYS
         );
         double extraPeriods = Math.max(0.0, (durationMillis - PET_DAY_MILLIS) / (30.0 * PET_DAY_MILLIS));
         return basePrice + extraPeriods * extraPrice;
      }

      if (data.has(this.wardrobeCostumeKey, PersistentDataType.STRING)) {
         return this.configuredWardrobePrice("economy.costume-base-sell-price", DEFAULT_COSTUME_SELL_PRICE);
      }

      return -1.0;
   }

   private double configuredWardrobePrice(String path, double defaultPrice) {
      double price = this.plugin.getConfig().getDouble(path, defaultPrice);
      if (!Double.isFinite(price) || price < 0.0) {
         this.plugin.getLogger().warning("Nieprawidłowa cena w konfiguracji " + path + "; używam " + defaultPrice + ".");
         return defaultPrice;
      }
      return price;
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onSellwandInteract(PlayerInteractEvent event) {
      if (event.getHand() == EquipmentSlot.HAND && event.getAction() == Action.RIGHT_CLICK_BLOCK && this.isSellwand(event.getItem())) {
         Block block = event.getClickedBlock();
         if (block != null && block.getState() instanceof Container container) {
            event.setCancelled(true);
            Player player = event.getPlayer();
            if (!player.hasCooldown(Material.STICK)) {
               player.setCooldown(Material.STICK, 20);
               this.sellContainerContents(player, container.getInventory());
            }
         }
      }
   }

   private boolean isSellwand(ItemStack item) {
      return item != null
         && item.getType() == Material.STICK
         && item.hasItemMeta()
         && item.getItemMeta().getPersistentDataContainer().has(SELLWAND_KEY, PersistentDataType.BYTE);
   }

   private void sellContainerContents(Player player, Inventory inventory) {
      if (inventory != null) {
         if (this.economy == null) {
            this.setupEconomy();
         }

         if (this.economy == null) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0F, 1.0F);
            player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Ekonomia Vault nie jest dostępna."));
         } else {
            double total = 0.0;
            int itemCount = 0;
            Map<String, Integer> soldAmounts = new HashMap<>();
            List<Integer> soldSlots = new ArrayList<>();
            ItemStack[] contents = Objects.requireNonNull(inventory.getContents());

            for (int slot = 0; slot < contents.length; slot++) {
               ItemStack item = contents[slot];
               if (item != null && !item.getType().isAir()) {
                  double unitPrice = this.getUnitPrice(item);
                  if (!(unitPrice <= 0.0)) {
                     int amount = item.getAmount();
                     total += unitPrice * amount;
                     itemCount += amount;
                     soldAmounts.merge(this.getItemKey(item), amount, Integer::sum);
                     soldSlots.add(slot);
                  }
               }
            }

            if (itemCount == 0) {
               player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0F, 1.0F);
               player.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>W tym bloku nie ma itemów do sprzedania."));
            } else {
               EconomyResponse response = this.economy.depositPlayer(player, total);
               if (response != null && response.transactionSuccess()) {
                  soldSlots.forEach(slotx -> inventory.setItem(slotx, null));
                  soldAmounts.forEach(this::registerSale);
                  this.saveEconomy();
                  player.playSound(player.getLocation(), "mintsmp:menu_click", 1.0F, 1.0F);
                  player.sendMessage(
                     LoginListener.text(
                        "&#2DFF00&l✔ <#5FFF3C>Sprzedano <#FFFFFF>"
                           + itemCount
                           + "x <#5FFF3C>itemów za <#00FF26>$<#00FF26>"
                           + this.formatMoneyShort(total)
                           + "<#5FFF3C>!"
                     )
                  );
                  player.sendActionBar(LoginListener.text("<#00FF26>+ $" + this.formatMoneyShort(total) + " &7(sellwand)"));
               } else {
                  player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0F, 1.0F);
                  player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się wypłacić pieniędzy za itemy."));
               }
            }
         }
      }
   }

   public void reload() {
      this.setupEconomy();
   }

   private void setupEconomy() {
      RegisteredServiceProvider<Economy> registration = Bukkit.getServicesManager().getRegistration(Economy.class);
      this.economy = registration == null ? null : (Economy)registration.getProvider();
   }

   public Double getBalance(OfflinePlayer player) {
      if (this.economy == null) {
         this.setupEconomy();
      }

      if (this.economy == null || player == null) {
         return null;
      }

      double balance = this.economy.getBalance(player);
      return Double.isFinite(balance) ? balance : null;
   }

   boolean withdrawForCheque(Player player, double amount) {
      if (this.economy == null) {
         this.setupEconomy();
      }

      if (this.economy != null && Double.isFinite(amount) && !(amount <= 0.0)) {
         double balance = this.economy.getBalance(player);
         if (!hasSufficientBalance(balance, amount)) {
            return false;
         } else {
            EconomyResponse response = this.economy.withdrawPlayer(player, amount);
            if (response != null && response.transactionSuccess()) {
               double remaining = this.economy.getBalance(player);
               if (Double.isFinite(remaining) && remaining < 0.0) {
                  this.economy.depositPlayer(player, -remaining);
               }

               return true;
            } else {
               return false;
            }
         }
      } else {
         return false;
      }
   }

   static boolean hasSufficientBalance(double balance, double amount) {
      return Double.isFinite(balance) && Double.isFinite(amount) && balance >= 0.0 && amount > 0.0 && balance >= amount;
   }

   boolean depositCheque(Player player, double amount) {
      if (this.economy == null) {
         this.setupEconomy();
      }

      if (this.economy != null && Double.isFinite(amount) && !(amount <= 0.0)) {
         EconomyResponse response = this.economy.depositPlayer(player, amount);
         return response != null && response.transactionSuccess();
      } else {
         return false;
      }
   }

   public boolean openSell(Player player) {
      EconomyModule.EconomyHolder holder = new EconomyModule.EconomyHolder(EconomyModule.GuiType.SELL);
      Inventory inventory = Bukkit.createInventory(holder, 54, LoginListener.text(this.plugin.getConfig().getString("economy.sell-gui-title", "&f七你")));
      holder.inventory = inventory;
      this.updateSellButton(inventory);
      player.openInventory(inventory);
      return true;
   }

   public boolean openTrash(Player player) {
      EconomyModule.EconomyHolder holder = new EconomyModule.EconomyHolder(EconomyModule.GuiType.TRASH);
      Inventory inventory = Bukkit.createInventory(holder, 54, LoginListener.text(this.plugin.getConfig().getString("economy.trash-gui-title", "&f七他")));
      holder.inventory = inventory;
      player.openInventory(inventory);
      return true;
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent event) {
      event.setJoinMessage(null);
      Player player = event.getPlayer();
      Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
         if (player.isOnline()) {
            this.updateInventoryLoreForView(player, player.getOpenInventory());
            player.updateInventory();
         }
      }, 1L);
   }

   @EventHandler
   public void onDrop(PlayerDropItemEvent event) {
      Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
         Item droppedEntity = event.getItemDrop();
         if (droppedEntity.isValid()) {
            ItemStack dropped = droppedEntity.getItemStack();
            if (this.applyLore(dropped)) {
               droppedEntity.setItemStack(dropped);
            }

            this.spawnItemHologram(droppedEntity, event.getPlayer());
         }
      }, 1L);
   }

   @EventHandler
   public void onItemPickup(EntityPickupItemEvent event) {
      this.removeItemHologram(event.getItem());
   }

   @EventHandler
   public void onItemDespawn(ItemDespawnEvent event) {
      this.removeItemHologram(event.getEntity());
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent event) {
      event.setQuitMessage(null);
      Player player = event.getPlayer();
      if (!this.isProxyWorld(player)) {
         for (Player recipient : Bukkit.getOnlinePlayers()) {
            if (!recipient.equals(player) && !this.isProxyWorld(recipient)) {
               recipient.sendMessage(LoginListener.text("&c-&7 " + player.getName()));
            }
         }
      }
   }

   @EventHandler
   public void onWorldChange(PlayerChangedWorldEvent event) {
      Player player = event.getPlayer();
      if (this.isProxyWorldName(event.getFrom().getName()) && !this.isProxyWorld(player)) {
         for (Player recipient : Bukkit.getOnlinePlayers()) {
            if (!this.isProxyWorld(recipient)) {
               recipient.sendMessage(LoginListener.text("&a+&7 " + player.getName()));
            }
         }
      }
   }

   @EventHandler
   public void onPickup(EntityPickupItemEvent event) {
      Player player = event.getEntity() instanceof Player pickupPlayer ? pickupPlayer : null;
      if (player != null) {
         this.updateInventoryLoreForView(player, player.getOpenInventory());
      }

      ItemStack groundItem = event.getItem().getItemStack();
      if (this.applyLore(groundItem)) {
         event.getItem().setItemStack(groundItem);
      }

      if (player != null) {
         Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
            if (player.isOnline() && this.updateInventoryLoreForView(player, player.getOpenInventory())) {
               player.updateInventory();
            }
         }, 1L);
      }
   }

   @EventHandler
   public void onCraft(CraftItemEvent event) {
      if (event.getWhoClicked() instanceof Player player) {
         Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
            this.scheduleExternalLoreUpdate(player, player.getOpenInventory());
         }, 1L);
      }
   }

   @EventHandler
   public void onHeld(PlayerItemHeldEvent event) {
      Player player = event.getPlayer();
      Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
         if (player.isOnline()) {
            if (this.updateInventoryLoreForView(player, player.getOpenInventory())) {
               player.updateInventory();
            }
         }
      }, 1L);
   }

   @EventHandler
   public void onInventoryOpen(InventoryOpenEvent event) {
      if (event.getPlayer() instanceof Player player && this.updateInventoryLoreForView(player, event.getView())) {
         Bukkit.getScheduler().runTask(this.plugin, () -> {
            if (player.isOnline()) {
               player.updateInventory();
            }
         });
      }
   }

   @EventHandler
   public void onInventoryClose(InventoryCloseEvent event) {
      if (!(event.getView().getTopInventory().getHolder() instanceof EconomyModule.EconomyHolder holder)) {
         if (event.getPlayer() instanceof Player player) {
            this.scheduleExternalLoreUpdate(player, event.getView());
         }
      } else if (event.getPlayer() instanceof Player player) {
         this.scheduleExternalLoreUpdate(player, event.getView());
         if (!holder.completed) {
            Inventory inventory = event.getView().getTopInventory();
            boolean returned = false;
            boolean dropped = false;

            for (int slot = 0; slot < 45; slot++) {
               ItemStack item = inventory.getItem(slot);
               if (item != null && !item.getType().isAir()) {
                  inventory.setItem(slot, null);
                  returned = true;
                  Map<Integer, ItemStack> remaining = this.playerInventory(player).addItem(new ItemStack[]{item});

                  for (ItemStack stack : remaining.values()) {
                     player.getWorld().dropItemNaturally(player.getLocation(), stack);
                     dropped = true;
                  }
               }
            }

            if (dropped) {
               player.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Brak miejsca w eq, część itemów spadła na ziemię."));
            } else if (returned) {
               player.sendMessage(
                  LoginListener.text(
                     holder.type == EconomyModule.GuiType.SELL
                        ? "&#FF0000&l✘ <#FF3E3E>Zamknąłeś skup, itemy wróciły do eq."
                        : "&#FF0000&l✘ <#FF3E3E>Zamknąłeś kosz, itemy wróciły do eq."
                  )
               );
            }

            if (returned || dropped) {
               Bukkit.getScheduler().runTask(this.plugin, () -> {
                  if (player.isOnline()) {
                     player.updateInventory();
                  }
               });
            }
         }
      }
   }

   @EventHandler
   public void onInventoryClick(InventoryClickEvent event) {
      if (event.getWhoClicked() instanceof Player player) {
         Inventory top = event.getView().getTopInventory();
         EconomyModule.EconomyHolder holder = top.getHolder() instanceof EconomyModule.EconomyHolder menuHolder ? menuHolder : null;
         int slot = event.getRawSlot();
         InventoryView view = event.getView();
         this.scheduleInventoryLoreUpdate(player, view, holder);
         if (holder != null) {
            if (event.getClickedInventory() == top) {
               if (holder.type == EconomyModule.GuiType.SELL) {
                  if (slot >= 45 && slot <= 51) {
                     event.setCancelled(true);
                     return;
                  }

                  if (slot == 52 || slot == 53) {
                     event.setCancelled(true);
                     this.playMenuClick(player);
                     Bukkit.getScheduler().runTask(this.plugin, () -> {
                        if (player.isOnline() && player.getOpenInventory().getTopInventory() == top && !holder.completed) {
                           this.sellItems(player, holder, top);
                           player.updateInventory();
                        }
                     });
                     return;
                  }
               } else {
                  if (slot >= 45 && slot <= 50) {
                     event.setCancelled(true);
                     return;
                  }

                  if (slot >= 51 && slot <= 53) {
                     event.setCancelled(true);
                     this.playMenuClick(player);
                     Bukkit.getScheduler().runTask(this.plugin, () -> {
                        if (player.isOnline() && player.getOpenInventory().getTopInventory() == top && !holder.completed) {
                           this.clearTrash(player, holder, top);
                           player.updateInventory();
                        }
                     });
                  }
               }
            } else {
               if (event.isShiftClick() && (holder.type == EconomyModule.GuiType.SELL || holder.type == EconomyModule.GuiType.TRASH)) {
                  event.setCancelled(true);
                  Inventory sourceInventory = event.getClickedInventory();
                  int sourceSlot = event.getSlot();
                  ItemStack source = event.getCurrentItem();
                  if (sourceInventory == null || sourceSlot < 0 || source == null || source.getType().isAir()) {
                     return;
                  }

                  Bukkit.getScheduler().runTask(this.plugin, () -> {
                     if (player.isOnline() && player.getOpenInventory().getTopInventory() == top && !holder.completed) {
                        ItemStack current = sourceInventory.getItem(sourceSlot);
                        if (current != null && !current.getType().isAir()) {
                           ItemStack remaining = this.moveStackToGui(top, current);
                           sourceInventory.setItem(sourceSlot, remaining);
                           this.updateInventoryLoreForView(player, player.getOpenInventory());
                           if (holder.type == EconomyModule.GuiType.SELL) {
                              this.updateSellButton(top);
                           }

                           player.updateInventory();
                        }
                     }
                  });
               }
            }
         }
      }
   }

   @EventHandler
   public void onInventoryDrag(InventoryDragEvent event) {
      InventoryView view = event.getView();
      Inventory top = view.getTopInventory();
      EconomyModule.EconomyHolder holder = top.getHolder() instanceof EconomyModule.EconomyHolder menuHolder ? menuHolder : null;
      Set<Integer> affectedSlots = Set.copyOf(event.getRawSlots());

      for (int slot : affectedSlots) {
         if (holder != null && slot >= 45) {
            event.setCancelled(true);
            return;
         }
      }

      if (event.getWhoClicked() instanceof Player player) {
         this.scheduleInventoryLoreUpdate(player, view, holder);
      }
   }

   private void scheduleExternalLoreUpdate(Player player, InventoryView view) {
      Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
         if (player.isOnline()) {
            if (this.updateInventoryLoreForView(player, player.getOpenInventory())) {
               player.updateInventory();
            }
         }
      }, 1L);
   }

   private void scheduleInventoryLoreUpdate(Player player, InventoryView view, EconomyModule.EconomyHolder holder) {
      Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
         if (player.isOnline()) {
            if (this.updateInventoryLoreForView(player, view)) {
               player.updateInventory();
            }

            if (holder != null && holder.type == EconomyModule.GuiType.SELL) {
               this.updateSellButton(view.getTopInventory());
            }
         }
      }, 1L);
   }

   private boolean updateInventoryLoreForView(Player player, InventoryView view) {
      Inventory top = view.getTopInventory();
      boolean changed = this.isPriceLoreStorage(top) ? this.applyLoreToInventory(top) : this.stripPriceLoreFromInventory(top);
      Inventory playerInventory = this.playerInventory(player);
      boolean allowPlayerInventoryPrices = this.isPriceLoreStorage(top)
         || top.getType() == InventoryType.CRAFTING
         || top.getType() == InventoryType.CREATIVE;
      changed |= allowPlayerInventoryPrices
         ? this.applyLoreToInventory(playerInventory)
         : this.stripPriceLoreFromInventory(playerInventory);
      return changed;
   }

   private boolean isPriceLoreStorage(Inventory inventory) {
      return inventory.getHolder() instanceof Container
         || inventory.getHolder() instanceof ShulkerBox
         || inventory.getType() == InventoryType.ENDER_CHEST;
   }

   private boolean stripPriceLoreFromInventory(Inventory inventory) {
      boolean changed = false;
      for (int slot = 0; slot < inventory.getSize(); slot++) {
         ItemStack item = inventory.getItem(slot);
         if (this.stripLore(item)) {
            inventory.setItem(slot, item);
            changed = true;
         }
      }
      return changed;
   }

   private boolean applyLoreToInventory(Inventory inventory) {
      boolean changed = false;

      for (int slot = 0; slot < inventory.getSize(); slot++) {
         ItemStack item = inventory.getItem(slot);
         if (this.applyLore(item)) {
            inventory.setItem(slot, item);
            changed = true;
         }
      }

      return changed;
   }

   private void playMenuClick(Player player) {
      player.playSound(player.getLocation(), "mintsmp:menu_click", 1.0F, 1.0F);
   }

   private void clearTrash(Player player, EconomyModule.EconomyHolder holder, Inventory inventory) {
      boolean hasItems = false;

      for (int slot = 0; slot < 45; slot++) {
         ItemStack item = inventory.getItem(slot);
         if (item != null && !item.getType().isAir()) {
            hasItems = true;
            inventory.setItem(slot, null);
         }
      }

      if (!hasItems) {
         player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0F, 1.0F);
         player.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Nic tam nie było!"));
      } else {
         holder.completed = true;
         player.closeInventory();
         player.sendMessage(LoginListener.text("&#2DFF00&l✔ <#5FFF3C>Wyrzucono itemy do kosza."));
      }
   }

   private void sellItems(Player player, EconomyModule.EconomyHolder holder, Inventory inventory) {
      if (this.economy == null) {
         this.setupEconomy();
      }

      if (this.economy == null) {
         player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0F, 1.0F);
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Ekonomia Vault nie jest dostępna."));
      } else {
         double total = 0.0;
         int itemCount = 0;
         Map<String, Integer> soldAmounts = new HashMap<>();

         for (int slot = 0; slot < 45; slot++) {
            ItemStack item = inventory.getItem(slot);
            if (item != null && !item.getType().isAir()) {
               double unitPrice = this.getUnitPrice(item);
               if (!(unitPrice <= 0.0)) {
                  int amount = item.getAmount();
                  String key = this.getItemKey(item);
                  total += unitPrice * amount;
                  itemCount += amount;
                  soldAmounts.merge(key, amount, Integer::sum);
                  inventory.setItem(slot, null);
               }
            }
         }

         if (itemCount == 0) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1.0F, 1.0F);
            player.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Wrzuć najpierw jakieś itemy do sprzedania!"));
         } else {
            this.economy.depositPlayer(player, total);
            soldAmounts.forEach(this::registerSale);
            this.saveEconomy();
            this.returnCheques(player, inventory);
            holder.completed = true;
            player.closeInventory();
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1.0F, 1.3F);
            player.sendMessage(
               LoginListener.text(
                  "&#2DFF00&l✔ <#5FFF3C>Sprzedano <#FFFFFF>"
                     + itemCount
                     + "x <#5FFF3C>itemów za <#00FF26>$<#00FF26>"
                     + this.formatMoneyShort(total)
                     + "<#5FFF3C>!"
               )
            );
            player.sendActionBar(LoginListener.text("<#00FF26>+ $" + this.formatMoneyShort(total) + " &7(/sell)"));
         }
      }
   }

   private ItemStack moveStackToGui(Inventory top, ItemStack source) {
      ItemStack remaining = source.clone();
      this.stripLore(remaining);

      for (int slot = 0; slot < 45 && remaining.getAmount() > 0; slot++) {
         ItemStack existing = top.getItem(slot);
         if (existing == null || existing.getType().isAir()) {
            top.setItem(slot, remaining);
            return null;
         }

         ItemStack comparable = existing.clone();
         this.stripLore(comparable);
         if (comparable.isSimilar(remaining) && existing.getAmount() < existing.getMaxStackSize()) {
            this.stripLore(existing);
            int transfer = Math.min(remaining.getAmount(), existing.getMaxStackSize() - existing.getAmount());
            existing.setAmount(existing.getAmount() + transfer);
            remaining.setAmount(remaining.getAmount() - transfer);
            top.setItem(slot, existing);
         }
      }

      return remaining;
   }

   private void updateSellButton(Inventory inventory) {
      double sum = 0.0;

      for (int slot = 0; slot < 45; slot++) {
         ItemStack item = inventory.getItem(slot);
         if (item != null && !item.getType().isAir()) {
            sum += this.getUnitPrice(item) * item.getAmount();
         }
      }

      ItemStack button = new ItemStack(Material.STRUCTURE_VOID);
      ItemMeta meta = button.getItemMeta();
      meta.displayName(this.sellButtonName(sum));
      this.setItemMeta(button, meta, "przycisku skupu");
      inventory.setItem(52, button.clone());
      inventory.setItem(53, button.clone());
   }

   private void returnCheques(Player player, Inventory inventory) {
      for (int slot = 0; slot < 45; slot++) {
         ItemStack item = inventory.getItem(slot);
         if (ChequeService.isChequeItem(item)) {
            inventory.setItem(slot, null);
            Map<Integer, ItemStack> leftovers = this.playerInventory(player).addItem(new ItemStack[]{item});
            leftovers.values().forEach(leftover -> player.getWorld().dropItemNaturally(player.getLocation(), leftover));
         }
      }
   }

   Component sellButtonName(double amount) {
      Component plus = ((TextComponent)((TextComponent)Component.text("+ ").color(SELL_GREEN)).decoration(TextDecoration.BOLD, false))
         .decoration(TextDecoration.ITALIC, false);
      Component formattedAmount = ((TextComponent)((TextComponent)Component.text("$" + this.formatMoneyShort(amount)).color(SELL_GREEN))
            .decoration(TextDecoration.BOLD, false))
         .decoration(TextDecoration.ITALIC, false);
      return plus.append(formattedAmount).decoration(TextDecoration.ITALIC, false);
   }

   private boolean applyLore(ItemStack item) {
      if (item == null || item.getType().isAir()) {
         return false;
      } else if (ChequeService.isChequeItem(item)) {
         return false;
      } else if (this.isSellwand(item)) {
         return this.updateSellwand(item);
      } else {
         double unitPrice = this.getUnitPrice(item);
         if (unitPrice <= 0.0) {
            return false;
         } else {
            ItemMeta meta = item.getItemMeta();
            if (meta == null) {
               return false;
            } else {
               List<Component> existingLore = meta.lore();
               List<Component> lore = this.updatePriceLore(existingLore, unitPrice);
               boolean hasPriceMarker = meta.getPersistentDataContainer().has(PRICE_LORE_KEY, PersistentDataType.BYTE);
               meta.getPersistentDataContainer().set(PRICE_LORE_KEY, PersistentDataType.BYTE, (byte)1);
               if (hasPriceMarker && lore.equals(existingLore)) {
                  return false;
               } else {
                  meta.lore(lore);
                  this.setItemMeta(item, meta, "lore ceny");
                  return true;
               }
            }
         }
      }
   }

   private boolean updateSellwand(ItemStack item) {
      boolean changed = this.stripLore(item);
      ItemMeta meta = item.getItemMeta();
      if (meta != null && !Objects.equals(meta.getCustomModelData(), 1)) {
         meta.setCustomModelData(1);
         this.setItemMeta(item, meta, "custom model data sellwanda");
         changed = true;
      }

      return changed;
   }

   Component unitPriceLore(double unitPrice) {
      return LoginListener.text(formatBalance(unitPrice)).decoration(TextDecoration.ITALIC, false);
   }

   List<Component> updatePriceLore(List<Component> existingLore, double unitPrice) {
      List<Component> lore = existingLore == null ? new ArrayList<>() : new ArrayList<>(existingLore);
      if (!lore.isEmpty() && this.isPriceLore(lore.get(0))) {
         lore.remove(0);
      }

      lore.add(0, this.unitPriceLore(unitPrice));
      return lore;
   }

   private boolean stripLore(ItemStack item) {
      if (item != null && item.getAmount() > 0) {
         ItemMeta meta = item.getItemMeta();
         if (meta == null) {
            return false;
         } else {
            List<Component> existingLore = meta.lore();
            List<Component> lore = existingLore == null ? new ArrayList<>() : new ArrayList<>(existingLore);
            boolean hasPriceMarker = meta.getPersistentDataContainer().has(PRICE_LORE_KEY, PersistentDataType.BYTE);
            boolean removedPriceLore = !lore.isEmpty() && this.isPriceLore(lore.get(0));
            if (removedPriceLore) {
               lore.remove(0);
            }

            if (!removedPriceLore && !hasPriceMarker) {
               return false;
            } else {
               meta.getPersistentDataContainer().remove(PRICE_LORE_KEY);
               meta.lore(lore);
               this.setItemMeta(item, meta, "usuwania lore ceny");
               return true;
            }
         }
      } else {
         return false;
      }
   }

   private boolean isPriceLore(Component line) {
      return PLAIN.serialize(line).trim().matches("\\$[0-9]+(?:\\.[0-9]+)?(?:[A-Za-z]+)?");
   }

   private void setItemMeta(ItemStack item, ItemMeta meta, String context) {
      if (!item.setItemMeta(meta)) {
         this.plugin.getLogger().warning("Nie udało się ustawić metadanych itemu (" + context + ").");
      }
   }

   double registerSale(String key, int amount) {
      this.ensureItemPrice(key);
      double base = this.economyData.getDouble("base." + key, this.getAutoBasePrice(key));
      double current = this.economyData.getDouble("price." + key, base);
      double dropFactor = Math.max(0.5, 1.0 - amount * this.plugin.getConfig().getDouble("economy.drop-per-item", 0.0015));
      double newPrice = Math.max(base * this.plugin.getConfig().getDouble("economy.min-multiplier", 0.25), current * dropFactor);
      this.economyData.set("sold." + key, this.economyData.getInt("sold." + key, 0) + amount);
      this.economyData.set("recent." + key, this.economyData.getInt("recent." + key, 0) + amount);
      this.economyData.set("price." + key, this.roundTwo(newPrice));
      return this.roundTwo(newPrice);
   }

   private void risePrices() {
      ConfigurationSection baseSection = this.economyData.getConfigurationSection("base");
      if (baseSection != null) {
         boolean changed = false;

         for (String key : baseSection.getKeys(false)) {
            int recent = this.economyData.getInt("recent." + key, 0);
            if (recent >= 16) {
               this.economyData.set("recent." + key, 0);
               changed = true;
            } else {
               double base = this.economyData.getDouble("base." + key, this.getAutoBasePrice(key));
               double current = this.economyData.getDouble("price." + key, base);
               double maxPrice = base * Math.max(1.0, Math.min(1.25, this.plugin.getConfig().getDouble("economy.max-multiplier", 1.25)));
               if (current < maxPrice) {
                  double risePercent = Math.max(0.0, Math.min(0.01, this.plugin.getConfig().getDouble("economy.rise-percent", 0.01)));
                  double newPrice = Math.min(maxPrice, current * (1.0 + risePercent));
                  this.economyData.set("price." + key, this.roundTwo(newPrice));
                  changed = true;
               }

               this.economyData.set("recent." + key, 0);
            }
         }

         if (changed) {
            this.saveEconomy();
         }
      }
   }

   private void ensureItemPrice(String key) {
      if (!this.economyData.contains("base." + key)) {
         double base = this.getAutoBasePrice(key);
         this.economyData.set("base." + key, base);
         this.economyData.set("price." + key, base);
      }
   }

   private void migrateDefaultPrices() {
      ConfigurationSection baseSection = this.economyData.getConfigurationSection("base");
      if (baseSection != null) {
         boolean changed = false;

         for (String key : baseSection.getKeys(false)) {
            double previousBase = this.previousDefaultPrice(key);
            if (!Double.isNaN(previousBase) && !(Math.abs(this.economyData.getDouble("base." + key) - previousBase) > 0.001)) {
               double newBase = this.getAutoBasePrice(key);
               if (newBase != previousBase) {
                  this.economyData.set("base." + key, newBase);
                  this.economyData.set("price." + key, newBase);
                  changed = true;
               }
            }
         }

         if (changed) {
            this.saveEconomy();
         }
      }
   }

   private double previousDefaultPrice(String key) {
      String material = key.split("::", 2)[0];
      if (material.equals("elytra")) {
         return 20000.0;
      } else if (material.equals("mace")) {
         return 30000.0;
      } else if (material.equals("bedrock") || material.equals("barrier")) {
         return this.fallbackBasePrice(key);
      } else if (material.equals("diamond")) {
         return key.equals("diamond") ? 400.0 : 850.0;
      } else if (material.equals("diamond_block")) {
         return 3600.0;
      } else if (material.contains("diamond")) {
         return 850.0;
      } else if (material.contains("cooked")
         || material.contains("steak")
         || material.contains("bread")
         || material.contains("pie")
         || material.contains("cake")
         || material.contains("stew")
         || material.contains("soup")) {
         return 14.0;
      } else if (material.equals("beef")
         || material.equals("porkchop")
         || material.equals("chicken")
         || material.equals("mutton")
         || material.equals("rabbit")
         || material.equals("cod")
         || material.equals("salmon")
         || material.equals("tropical_fish")
         || material.equals("pufferfish")) {
         return this.fallbackBasePrice(key);
      } else {
         return !material.contains("apple")
               && !material.contains("carrot")
               && !material.contains("potato")
               && !material.contains("melon")
               && !material.contains("berry")
               && !material.contains("wheat")
               && !material.contains("beetroot")
               && !material.contains("cocoa")
               && !material.contains("sugar_cane")
               && !material.contains("bamboo")
               && !material.contains("kelp")
            ? Double.NaN
            : 6.0;
      }
   }

   public double getUnitPrice(ItemStack item) {
      return ChequeService.isChequeItem(item) ? 0.0 : this.getUnitPrice(item, 0);
   }

   public boolean applyUnitPriceLore(ItemStack item) {
      return this.applyLore(item);
   }

   private double getUnitPrice(ItemStack item, int nestingDepth) {
      if (item != null && !item.getType().isAir() && !ChequeService.isChequeItem(item)) {
         double wardrobePrice = this.getWardrobeSellPrice(item);
         if (wardrobePrice >= 0.0) {
            return wardrobePrice;
         }

         double price = this.getMarketPrice(item);
         ItemMeta meta = item.getItemMeta();
         if (this.isPricedGear(item.getType()) && meta != null) {
            price += this.calculateEnchantmentBonus(price, this.enchantmentQuality(meta.getEnchants()));
         }

         if (meta instanceof ArmorMeta armorMeta && armorMeta.getTrim() != null) {
            price += 48.0;
         }

         if (nestingDepth < 8 && meta instanceof BlockStateMeta blockMeta && blockMeta.getBlockState() instanceof ShulkerBox shulkerBox) {
            ItemStack[] contents = shulkerBox.getInventory().getContents();
            return contents == null ? price : this.withContentsValue(price, contents, containedItem -> this.getUnitPrice(containedItem, nestingDepth + 1));
         } else {
            return price;
         }
      } else {
         return 0.0;
      }
   }

   double withContentsValue(double basePrice, ItemStack[] contents, ToDoubleFunction<ItemStack> unitPrice) {
      double total = basePrice;

      for (ItemStack item : contents) {
         if (item != null && item.getAmount() > 0) {
            total += unitPrice.applyAsDouble(item) * item.getAmount();
         }
      }

      return total;
   }

   private double getMarketPrice(ItemStack item) {
      String key = this.getItemKey(item);
      this.ensureItemPrice(key);
      double base = this.economyData.getDouble("base." + key, this.getAutoBasePrice(key));
      return this.economyData.getDouble("price." + key, base);
   }

   private double enchantmentQuality(Map<Enchantment, Integer> enchants) {
      if (enchants.isEmpty()) {
         return 0.0;
      } else {
         double quality = 0.0;

         for (Entry<Enchantment, Integer> enchant : enchants.entrySet()) {
            int maxLevel = Math.max(1, enchant.getKey().getMaxLevel());
            quality += (double)Math.min(Math.max(0, enchant.getValue()), maxLevel) / maxLevel;
         }

         return quality;
      }
   }

   double calculateEnchantmentBonus(double basePrice, double quality) {
      return this.roundTwo(basePrice * Math.min(0.4, quality * 0.04));
   }

   private boolean isPricedGear(Material material) {
      String name = material.name();
      return name.endsWith("_HELMET")
         || name.endsWith("_CHESTPLATE")
         || name.endsWith("_LEGGINGS")
         || name.endsWith("_BOOTS")
         || name.endsWith("_SWORD")
         || name.endsWith("_PICKAXE")
         || name.endsWith("_AXE")
         || name.endsWith("_SHOVEL")
         || name.endsWith("_HOE")
         || name.equals("BOW")
         || name.equals("CROSSBOW")
         || name.equals("ELYTRA")
         || name.equals("TRIDENT")
         || name.equals("MACE")
         || name.equals("SHIELD")
         || name.equals("SHEARS")
         || name.equals("FISHING_ROD")
         || name.equals("FLINT_AND_STEEL")
         || name.equals("BRUSH");
   }

   public boolean setHeldItemValue(Player player, double value) {
      ItemStack item = player.getInventory().getItemInMainHand();
      if (item != null && !item.getType().isAir() && !ChequeService.isChequeItem(item)) {
         String key = this.getItemKey(item);
         this.economyData.set("base." + key, value);
         this.economyData.set("price." + key, value);
         this.economyData.set("sold." + key, 0);
         this.economyData.set("recent." + key, 0);
         this.saveEconomy();
         this.applyLore(item);
         player.getInventory().setItemInMainHand(item);
         return true;
      } else {
         return false;
      }
   }

   public boolean setHeldItemHologram(Player player, String template) {
      ItemStack item = player.getInventory().getItemInMainHand();
      if (item != null && !item.getType().isAir() && !ChequeService.isChequeItem(item)) {
         if (this.setItemHologram(item, template)) {
            player.getInventory().setItemInMainHand(item);
            return true;
         }
         return false;
      } else {
         return false;
      }
   }

   public boolean setItemHologram(ItemStack item, String template) {
      if (item != null && !item.getType().isAir() && template != null && !template.isBlank()) {
         ItemMeta meta = item.getItemMeta();
         if (meta == null) {
            return false;
         }

         meta.getPersistentDataContainer().set(ITEM_HOLOGRAM_KEY, PersistentDataType.STRING, template);
         if (!item.setItemMeta(meta)) {
            this.plugin.getLogger().warning("Nie udało się ustawić metadanych itemu (hologramu przedmiotu).");
            return false;
         }
         return true;
      }

      return false;
   }

   public void spawnItemHologram(Item itemDrop, Player dropper) {
      ItemStack item = itemDrop.getItemStack();
      if (item != null && item.hasItemMeta()) {
         String template = (String)item.getItemMeta().getPersistentDataContainer().get(ITEM_HOLOGRAM_KEY, PersistentDataType.STRING);
         if (template != null && !template.isBlank()) {
            itemDrop.getWorld().spawn(itemDrop.getLocation().add(0.0, 0.75, 0.0), ArmorStand.class, stand -> {
               stand.setInvisible(true);
               stand.setMarker(true);
               stand.setGravity(false);
               stand.setInvulnerable(true);
               stand.setSilent(true);
               stand.setPersistent(false);
               stand.setCollidable(false);
               stand.setCustomNameVisible(true);
               stand.customName(LoginListener.text(this.resolveItemHologram(template, item, dropper)));
               stand.addScoreboardTag("mintcore_item_hologram");
               this.itemHolograms.put(itemDrop.getUniqueId(), stand);
            });
         }
      }
   }

   private void updateItemHolograms() {
      this.itemHolograms.entrySet().removeIf(entry -> {
         Item item = Bukkit.getEntity(entry.getKey()) instanceof Item dropped ? dropped : null;
         ArmorStand stand = entry.getValue();
         if (item != null && item.isValid() && stand.isValid()) {
            stand.teleport(item.getLocation().add(0.0, 0.75, 0.0));
            ItemStack stack = item.getItemStack();
            if (stack.hasItemMeta()) {
               String template = (String)stack.getItemMeta().getPersistentDataContainer().get(ITEM_HOLOGRAM_KEY, PersistentDataType.STRING);
               if (template != null) {
                  stand.customName(LoginListener.text(this.resolveItemHologram(template, stack, null)));
               }
            }

            return false;
         } else {
            if (stand.isValid()) {
               stand.remove();
            }

            return true;
         }
      });
   }

   private void removeItemHologram(Item item) {
      ArmorStand stand = this.itemHolograms.remove(item.getUniqueId());
      if (stand != null && stand.isValid()) {
         stand.remove();
      }
   }

   private String resolveItemHologram(String template, ItemStack item, Player dropper) {
      double unitPrice = this.getUnitPrice(item);
      double stackValue = unitPrice * item.getAmount();
      String playerName = dropper == null ? "" : dropper.getName();
      return template.replace("{hajs}", this.formatMoneyShort(stackValue))
         .replace("{hajs-jednostka}", this.formatMoneyShort(unitPrice))
         .replace("{cena}", this.formatMoneyShort(unitPrice))
         .replace("{wartosc}", this.formatMoneyShort(stackValue))
         .replace("{wartosc-jednostka}", this.formatMoneyShort(unitPrice))
         .replace("{ilosc}", Integer.toString(item.getAmount()))
         .replace("{stack}", Integer.toString(item.getAmount()))
         .replace("{item}", item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' '))
         .replace("{item-id}", item.getType().getKey().toString())
         .replace("{gracz}", playerName)
         .replace("{player}", playerName);
   }

   public String getItemKey(ItemStack item) {
      String key = item.getType().getKey().getKey();
      if (item.hasItemMeta() && item.getItemMeta().hasDisplayName()) {
         Component displayName = item.getItemMeta().displayName();
         if (displayName != null) {
            String name = PLAIN.serialize(displayName).toLowerCase(Locale.ROOT).replace(' ', '_');
            if (!name.isBlank()) {
               key = key + "::" + name;
            }
         }
      }

      return key;
   }

   public double getAutoBasePrice(String key) {
      String material = key.split("::", 2)[0];
      if (material.equals("bedrock") || material.equals("barrier")) {
         return 1000000.0;
      } else if (key.contains("nether_star") || key.contains("beacon")) {
         return 15000.0;
      } else if (key.contains("dragon_egg")) {
         return 100000.0;
      } else if (key.contains("heavy_core")) {
         return 25000.0;
      } else if (key.contains("mace")) {
         return 340000.0;
      } else if (key.contains("elytra")) {
         return 200000.0;
      } else if (key.contains("totem_of_undying")) {
         return 4500.0;
      } else if (key.contains("enchanted_golden_apple")) {
         return 12000.0;
      } else if (key.contains("golden_apple")) {
         return 650.0;
      } else if (key.contains("netherite_ingot")) {
         return 3200.0;
      } else if (key.contains("netherite_block")) {
         return 28800.0;
      } else if (key.contains("ancient_debris") || key.contains("netherite_scrap")) {
         return 750.0;
      } else if (key.contains("netherite_upgrade")) {
         return 4000.0;
      } else if (key.contains("netherite")) {
         return 3800.0;
      } else if (material.equals("diamond_block")) {
         return 250.0;
      } else if (material.equals("diamond")) {
         return 25.0;
      } else if (material.endsWith("diamond_ore")) {
         return 40.0;
      } else if (key.contains("diamond")) {
         return 850.0;
      } else if (key.contains("emerald_block")) {
         return 1350.0;
      } else if (key.contains("emerald")) {
         return key.equals("emerald") ? 150.0 : 200.0;
      } else if (key.contains("gold_block")) {
         return 900.0;
      } else if (key.contains("gold_ingot") || key.contains("raw_gold")) {
         return 40.0;
      } else if (key.contains("gold_nugget")) {
         return 11.0;
      } else if (key.contains("gold")) {
         return 220.0;
      } else if (key.contains("iron_block")) {
         return 450.0;
      } else if (key.contains("iron_ingot") || key.contains("raw_iron")) {
         return 20.0;
      } else if (key.contains("iron")) {
         return 120.0;
      } else if (key.contains("copper_block") || key.contains("oxidized_copper") || key.contains("weathered_copper") || key.contains("exposed_copper")) {
         return 140.0;
      } else if (key.contains("copper_ingot") || key.contains("raw_copper") || key.contains("copper_bulb") || key.contains("copper_grate")) {
         return 18.0;
      } else if (key.contains("breeze_rod") || key.contains("wind_charge")) {
         return 180.0;
      } else if (key.contains("trial_key") || key.contains("ominous")) {
         return key.contains("trial_key") ? 950.0 : 1400.0;
      } else if (key.contains("blaze_rod")) {
         return 110.0;
      } else if (key.contains("ender_pearl")) {
         return 65.0;
      } else if (key.contains("eye_of_ender")) {
         return 180.0;
      } else if (key.contains("shulker_shell")) {
         return 600.0;
      } else if (key.contains("shulker_box")) {
         return 1300.0;
      } else if (key.contains("ghast_tear")) {
         return 350.0;
      } else if (key.contains("phantom_membrane")) {
         return 140.0;
      } else if (key.contains("slime")) {
         return 45.0;
      } else if (key.contains("honey")) {
         return 40.0;
      } else if (key.contains("amethyst")) {
         return 55.0;
      } else if (key.contains("sculk")) {
         return 260.0;
      } else if (key.contains("echo_shard") || key.contains("disc_fragment")) {
         return 420.0;
      } else if (key.contains("music_disc")) {
         return 1200.0;
      } else if (key.contains("armor_trim") || key.contains("smithing_template")) {
         return 2500.0;
      } else if (key.contains("sherds") || key.contains("pottery_sherd")) {
         return 480.0;
      } else if (key.contains("sniffer") || key.contains("torchflower") || key.contains("pitcher")) {
         return 650.0;
      } else if (key.contains("creaking_heart") || key.contains("resin")) {
         return 320.0;
      } else if (key.contains("pale_oak")) {
         return 16.0;
      } else if (key.contains("sulfur")) {
         return 85.0;
      } else if (key.contains("spawn_egg")) {
         return 5000.0;
      } else if (key.contains("spawner") || key.contains("vault")) {
         return 12000.0;
      } else if (key.contains("enchanted_book")) {
         return 500.0;
      } else if (key.contains("potion") || key.contains("tipped_arrow")) {
         return 90.0;
      } else if (key.contains("obsidian")) {
         return 75.0;
      } else if (key.contains("quartz_block")) {
         return 60.0;
      } else if (key.contains("quartz")) {
         return 15.0;
      } else if (key.contains("lapis_block")) {
         return 135.0;
      } else if (key.contains("lapis")) {
         return 15.0;
      } else if (key.contains("redstone_block")) {
         return 90.0;
      } else if (key.contains("redstone")
         || key.contains("piston")
         || key.contains("observer")
         || key.contains("comparator")
         || key.contains("repeater")
         || key.contains("hopper")) {
         return 14.0;
      } else if (key.contains("tnt") || key.contains("gunpowder")) {
         return 28.0;
      } else if (key.contains("bone") || key.contains("string") || key.contains("spider_eye") || key.contains("rotten_flesh") || key.contains("arrow")) {
         return 8.0;
      } else if (key.contains("leather") || key.contains("feather") || key.contains("ink_sac")) {
         return 16.0;
      } else if (key.contains("sponge")) {
         return 450.0;
      } else if (key.contains("prismarine") || key.contains("sea_lantern") || key.contains("heart_of_the_sea") || key.contains("nautilus")) {
         return 120.0;
      } else if (key.contains("trident")) {
         return 3500.0;
      } else if (key.contains("head") || key.contains("skull")) {
         return 1800.0;
      } else if (key.contains("coral")) {
         return 22.0;
      } else if (key.contains("terracotta") || key.contains("concrete")) {
         return 9.0;
      } else if (key.contains("glazed") || key.contains("glass")) {
         return key.contains("glazed") ? 9.0 : 7.0;
      } else if (key.contains("wool") || key.contains("carpet") || key.contains("bed") || key.contains("banner")) {
         return 12.0;
      } else if (key.contains("log") || key.contains("wood") || key.contains("stem") || key.contains("hyphae")) {
         return 10.0;
      } else if (key.contains("planks")
         || key.contains("stairs")
         || key.contains("slab")
         || key.contains("fence")
         || key.contains("door")
         || key.contains("trapdoor")) {
         return 4.0;
      } else if (material.equals("beef")
         || material.equals("porkchop")
         || material.equals("chicken")
         || material.equals("mutton")
         || material.equals("rabbit")
         || material.equals("cod")
         || material.equals("salmon")
         || material.equals("tropical_fish")
         || material.equals("pufferfish")) {
         return 2.0;
      } else if (key.contains("bread")) {
         return 3.0;
      } else if (key.contains("cooked") || key.contains("steak") || key.contains("pie") || key.contains("cake") || key.contains("stew") || key.contains("soup")
         )
       {
         return 4.0;
      } else if (key.contains("apple")
         || key.contains("carrot")
         || key.contains("potato")
         || key.contains("melon")
         || key.contains("berry")
         || key.contains("wheat")
         || key.contains("beetroot")
         || key.contains("cocoa")
         || key.contains("sugar_cane")
         || key.contains("bamboo")
         || key.contains("kelp")) {
         return 2.0;
      } else if (key.contains("seeds")
         || key.contains("sapling")
         || key.contains("flower")
         || key.contains("tulip")
         || key.contains("orchid")
         || key.contains("poppy")
         || key.contains("dandelion")
         || key.contains("moss")
         || key.contains("vine")
         || key.contains("fern")
         || key.contains("grass")) {
         return 4.0;
      } else if (key.contains("deepslate")
         || key.contains("blackstone")
         || key.contains("basalt")
         || key.contains("tuff")
         || key.contains("calcite")
         || key.contains("dripstone")
         || key.contains("mud")
         || key.contains("packed_ice")
         || key.contains("blue_ice")) {
         return 5.0;
      } else {
         return !key.contains("stone")
               && !key.contains("cobblestone")
               && !key.contains("granite")
               && !key.contains("diorite")
               && !key.contains("andesite")
               && !key.contains("sand")
               && !key.contains("gravel")
               && !key.contains("dirt")
               && !key.contains("netherrack")
               && !key.contains("end_stone")
               && !key.contains("clay")
            ? this.fallbackBasePrice(key)
            : 2.0;
      }
   }

   private double fallbackBasePrice(String key) {
      int hash = key.length() * 3;

      for (char character : key.toCharArray()) {
         if ("aeiou".indexOf(character) >= 0) {
            hash += 2;
         } else if ("zxqwk".indexOf(character) >= 0) {
            hash += 7;
         } else {
            hash += 4;
         }
      }

      return Math.max(3.0, Math.min(150.0, (double)hash));
   }

   public String formatMoneyShort(double amount) {
      if (amount >= 1.0E45) {
         return this.compact(amount / 1.0E45) + "DEC";
      } else if (amount >= 1.0E42) {
         return this.compact(amount / 1.0E42) + "NON";
      } else if (amount >= 1.0E39) {
         return this.compact(amount / 1.0E39) + "OKT";
      } else if (amount >= 1.0E36) {
         return this.compact(amount / 1.0E36) + "SEPT";
      } else if (amount >= 1.0E33) {
         return this.compact(amount / 1.0E33) + "SEXT";
      } else if (amount >= 1.0E30) {
         return this.compact(amount / 1.0E30) + "KWINT";
      } else if (amount >= 1.0E27) {
         return this.compact(amount / 1.0E27) + "KWADL";
      } else if (amount >= 1.0E24) {
         return this.compact(amount / 1.0E24) + "KWAD";
      } else if (amount >= 1.0E21) {
         return this.compact(amount / 1.0E21) + "TRYLIARD";
      } else if (amount >= 1.0E18) {
         return this.compact(amount / 1.0E18) + "TRYLION";
      } else if (amount >= 1.0E15) {
         return this.compact(amount / 1.0E15) + "BILIARD";
      } else if (amount >= 1.0E12) {
         return this.compact(amount / 1.0E12) + "BLN";
      } else if (amount >= 1.0E9) {
         return this.compact(amount / 1.0E9) + "MLD";
      } else if (amount >= 1000000.0) {
         return this.compact(amount / 1000000.0) + "MLN";
      } else {
         return amount >= 1000.0 ? this.compact(amount / 1000.0) + "K" : this.compact(amount);
      }
   }

   public static String formatBalance(double balance) {
      double absoluteBalance = Math.abs(balance);
      int tier = absoluteBalance < 1_000.0 ? 0 : (int)(Math.log10(absoluteBalance) / 3.0);
      double scaledBalance = balance / Math.pow(1_000.0, tier);
      if (Math.abs(scaledBalance) >= 999.995) {
         tier++;
         scaledBalance /= 1_000.0;
      }

      String amount = tier < BALANCE_SUFFIXES.length
         ? compactBalance(scaledBalance) + BALANCE_SUFFIXES[tier]
         : String.format(Locale.US, "%.2e", balance);
      return "&#03FF00&l$&r&#03FF00" + amount;
   }

   private static String compactBalance(double value) {
      DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.US);
      DecimalFormat format = new DecimalFormat("#.##", symbols);
      return format.format(value);
   }

   private String compact(double amount) {
      DecimalFormatSymbols symbols = new DecimalFormatSymbols(Locale.US);
      symbols.setDecimalSeparator('.');
      DecimalFormat format = new DecimalFormat("#.##", symbols);
      return format.format(this.roundTwo(amount));
   }

   private double roundTwo(double amount) {
      return Math.round(amount * 100.0) / 100.0;
   }

   private boolean isProxyWorld(Player player) {
      return this.isProxyWorldName(player.getWorld().getName());
   }

   private boolean isProxyWorldName(String worldName) {
      return worldName.equalsIgnoreCase(this.plugin.getConfig().getString("economy.proxy-world", "proxy"));
   }

   private Inventory playerInventory(Player player) {
      return player.getInventory();
   }

   private void saveEconomy() {
      try {
         if (!this.plugin.getDataFolder().exists() && !this.plugin.getDataFolder().mkdirs()) {
            this.plugin.getLogger().warning("Nie można utworzyć folderu danych MintCore.");
         }

         this.economyData.save(this.economyFile);
      } catch (IOException var2) {
         this.plugin.getLogger().severe("Nie można zapisać economy.yml: " + var2.getMessage());
      }
   }

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP"},
      justification = "The inventory holder intentionally exposes the GUI inventory."
   )
   private static final class EconomyHolder implements InventoryHolder {
      private final EconomyModule.GuiType type;
      private Inventory inventory;
      private boolean completed;

      private EconomyHolder(EconomyModule.GuiType type) {
         this.type = type;
      }

      public Inventory getInventory() {
         return this.inventory;
      }
   }

   private static enum GuiType {
      SELL,
      TRASH;
   }
}
