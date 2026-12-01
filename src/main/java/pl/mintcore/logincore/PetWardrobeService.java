package pl.mintcore.logincore;

import java.io.File;
import java.io.IOException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityExhaustionEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.profile.PlayerProfile;
import org.bukkit.profile.PlayerTextures;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.Vector;
import org.bukkit.scheduler.BukkitTask;

final class PetWardrobeService implements Listener {
   private static final String PET_ID = "kocimietka";
   private static final long DAY_MILLIS = 86_400_000L;
   private static final long MONTH_MILLIS = 30L * DAY_MILLIS;
   private static final long MAX_PET_DURATION_MILLIS = 3650L * DAY_MILLIS;
   private static final int MAX_RENEWAL_DAYS = 3650;
   private static final int RENEW_BUTTON_SLOT = 29;
   private static final int REMOVE_BUTTON_SLOT = 38;
   private static final String EMPTY_HEAD_TEXTURE =
      "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvNjhkNDA5MzUyNzk3NzFhZGM2MzkzNmVkOWM4NDYzYWJkZjVjNWJhNzhkMmU4NmNiMWVjMTBiNGQxZDIyNWZiIn19fQ==";
   private static final String PREVIOUS_PET_TEXTURE =
      "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvYjQyODA3Mjk2YjQxOWFmMDYxZjJmOWQzNmRkMTlhODhiZjc1NGQyYWJjODVmNzMxZDQ1ZjJlN2JiYzkyOTk5ZCJ9fX0=";
   private static final Pattern TEXTURE_URL = Pattern.compile("\"url\"\\s*:\\s*\"(https?://[^\"]+)\"");
   private final LoginCore plugin;
   private final NamespacedKey petIdKey;
   private final NamespacedKey petDaysKey;
   private final NamespacedKey petDurationKey;
   private final Map<UUID, PetVisual> visuals = new HashMap<>();
   private final Map<UUID, Map<PotionEffectType, PotionEffect>> previousPotionEffects = new HashMap<>();
   private final Set<UUID> effectsApplied = new HashSet<>();
   private final Set<UUID> expiredPlayers = new HashSet<>();
   private final Set<UUID> pendingMenuActions = new HashSet<>();
   private final Set<UUID> pendingPetUses = new HashSet<>();
   private final Map<String, YamlConfiguration> petConfigs = new HashMap<>();
   private final Map<String, ItemStack> petHeads = new HashMap<>();
   private File petConfigFile;
   private File playerDataFile;
   private File playerDataBackupFile;
   private YamlConfiguration petConfig;
   private YamlConfiguration playerData;
   private BukkitTask followTask;
   private boolean ready;
   private long ticks;

   PetWardrobeService(LoginCore plugin) {
      this.plugin = plugin;
      this.petIdKey = new NamespacedKey(plugin, "szafka_pet");
      this.petDaysKey = new NamespacedKey(plugin, "szafka_pet_days");
      this.petDurationKey = new NamespacedKey(plugin, "szafka_pet_duration");
   }

   void start() {
      File wardrobeFolder = new File(this.plugin.getDataFolder(), "szafka");
      File petsFolder = new File(wardrobeFolder, "pets");
      File costumesFolder = new File(wardrobeFolder, "kostiumy");
      this.petConfigFile = new File(petsFolder, PET_ID + ".yml");
      this.playerDataFile = new File(wardrobeFolder, "gracze.yml");
      this.playerDataBackupFile = new File(wardrobeFolder, "gracze.yml.bak");

      try {
         Files.createDirectories(petsFolder.toPath());
         Files.createDirectories(costumesFolder.toPath());
         if (!this.petConfigFile.exists()) {
            this.plugin.saveResource("szafka/pets/" + PET_ID + ".yml", false);
         }
         this.petConfig = YamlConfiguration.loadConfiguration(this.petConfigFile);
         this.petConfigs.put(PET_ID, this.petConfig);
         this.migrateDefaultPetConfig();
         this.playerData = this.loadPlayerData();
         this.ready = true;
         this.savePlayerData();
         for (Player player : Bukkit.getOnlinePlayers()) {
            this.resumePetTimer(player);
         }
         this.tickPets();
         this.followTask = Bukkit.getScheduler().runTaskTimer(this.plugin, this::tickPets, 1L, 1L);
      } catch (IOException | IllegalArgumentException exception) {
         this.plugin.getLogger().log(java.util.logging.Level.SEVERE, "Nie udało się przygotować folderu szafki lub pliku peta.", exception);
         this.ready = false;
      }
   }

   void reload() {
      if (!this.ready) {
         return;
      }
      for (Player player : Bukkit.getOnlinePlayers()) {
         this.removePetEffects(player);
      }
      this.petConfig = YamlConfiguration.loadConfiguration(this.petConfigFile);
      this.petConfigs.clear();
      this.petConfigs.put(PET_ID, this.petConfig);
      this.migrateDefaultPetConfig();
      this.petHeads.clear();
   }

   void shutdown() {
      if (this.followTask != null) {
         this.followTask.cancel();
      }
      for (Player player : Bukkit.getOnlinePlayers()) {
         this.pausePetTimer(player);
         this.removePetEffects(player);
      }
      if (this.ready) {
         this.savePlayerData();
      }
      this.visuals.values().forEach(PetVisual::remove);
      this.visuals.clear();
      this.previousPotionEffects.clear();
      this.effectsApplied.clear();
      this.expiredPlayers.clear();
      this.pendingMenuActions.clear();
      this.pendingPetUses.clear();
   }

   boolean openGiveMenu(Player player) {
      if (!this.ready) {
         return false;
      }
      List<SingleOptionDialogInput.OptionEntry> unitOptions = List.of(
         SingleOptionDialogInput.OptionEntry.create("minutes", this.text("Minuty"), false),
         SingleOptionDialogInput.OptionEntry.create("days", this.text("Dni"), true),
         SingleOptionDialogInput.OptionEntry.create("months", this.text("Miesiące (30 dni)"), false)
      );
      TextDialogInput amountInput = DialogInput.text("amount", this.text("Wpisz liczbę"))
         .width(300)
         .labelVisible(true)
         .initial("7")
         .maxLength(7)
         .build();
      SingleOptionDialogInput unitInput = DialogInput.singleOption(
         "unit",
         this.text("Jednostka czasu"),
         unitOptions
      ).width(300).labelVisible(true).build();
      DialogBase base = DialogBase.builder(this.text("&#00FFAC&lᴡʏᴅᴀᴊ ᴘᴇᴛᴀ"))
         .externalTitle(this.text("&#00FFACSzafka &8• &fKocimiętka"))
         .body(List.of(
            DialogBody.item(this.createPetIcon(this.petDisplayName(PET_ID), List.of()))
               .description(DialogBody.plainMessage(this.text(
                  "&#00FFACKocimiętka\n&7Pet specjalny &8• &c+2❤\n&7Wpisz czas i wybierz jednostkę.\n&8Miesiąc = 30 dni; maksymalnie 10 lat."
               ), 240))
               .showDecorations(true)
               .showTooltip(false)
               .width(240)
               .height(100)
               .build()
         ))
         .inputs(List.of(amountInput, unitInput))
         .canCloseWithEscape(true)
         .pause(false)
         .afterAction(DialogBase.DialogAfterAction.CLOSE)
         .build();

      ClickCallback.Options callbackOptions = ClickCallback.Options.builder()
         .uses(1)
         .lifetime(java.time.Duration.ofMinutes(2))
         .build();
      ActionButton giveButton = ActionButton.builder(this.text("&#55FF9B&lᴡʏᴅᴀᴊ ᴘᴇᴛᴀ"))
         .width(200)
         .action(DialogAction.customClick(this::handleGiveDialogResponse, callbackOptions))
         .build();
      ActionButton cancelButton = ActionButton.builder(this.text("&cAnuluj"))
         .width(120)
         .action(DialogAction.customClick((response, audience) -> {}, callbackOptions))
         .build();
      Dialog dialog = Dialog.create(factory -> factory.empty()
         .base(base)
         .type(DialogType.confirmation(giveButton, cancelButton)));
      player.showDialog(dialog);
      return true;
   }

   boolean openWardrobe(Player player) {
      if (!this.ready) {
         return false;
      }
      this.expirePetIfNeeded(player);
      SzafkaHolder holder = new SzafkaHolder(player.getUniqueId());
      Inventory inventory = Bukkit.createInventory(holder, 45, LoginListener.text("&#00FFAC&lᴛᴡᴏᴊᴀ ꜱᴢᴀꜰᴋᴀ"));
      holder.inventory = inventory;
      inventory.setItem(4, this.menuItem(Material.DISPENSER, "&#00FFAC&lᴘᴇᴛʏ ɪ ᴋᴏꜱᴛɪᴜᴍʏ", List.of()));
      inventory.setItem(11, this.menuItem(Material.PLAYER_HEAD, "&#00FFAC&lᴘᴇᴛʏ", List.of()));
      inventory.setItem(15, this.menuItem(Material.LEATHER_CHESTPLATE, "&#B9A7FF&lᴋᴏꜱᴛɪᴜᴍʏ", List.of()));

      String activePetId = this.activePetId(player.getUniqueId());
      long expiry = this.petExpiry(player.getUniqueId());
      if (activePetId != null && expiry > System.currentTimeMillis() && this.getPetConfig(activePetId) != null) {
         ItemStack activePet = this.createPetItem(activePetId, expiry - System.currentTimeMillis());
         ItemMeta meta = activePet.getItemMeta();
         List<Component> lore = new ArrayList<>();
         if (meta.lore() != null) {
            for (Component line : meta.lore()) {
               if (!this.isPriceLore(PlainTextComponentSerializer.plainText().serialize(line))) {
                  lore.add(line);
               }
            }
         }
         lore.add(this.text("&7● Założony"));
         lore.add(this.text("&7Pozostało: &f" + this.remainingTime(expiry)));
         meta.lore(lore);
         activePet.setItemMeta(meta);
         inventory.setItem(20, activePet);
         inventory.setItem(RENEW_BUTTON_SLOT, this.renewalButton());
         inventory.setItem(
            REMOVE_BUTTON_SLOT,
            this.menuItem(Material.SHEARS, "&#FF7777&lᴢᴅᴇᴊᴍɪᴊ ᴘᴇᴛᴀ", List.of("&7Pozostały czas wróci jako przedmiot."))
         );
      } else {
         inventory.setItem(20, this.placeholderHead("&cBrak założonego peta", List.of("&7Użyj przedmiotu peta z ekwipunku.")));
      }
      inventory.setItem(
         24,
         this.placeholderCostumeTunic("&cBrak założonego kostiumu", List.of("&7Kostiumy nie są jeszcze dostępne."))
      );
      player.openInventory(inventory);
      return true;
   }

   @EventHandler
   public void onInventoryClick(InventoryClickEvent event) {
      if (!(event.getView().getTopInventory().getHolder() instanceof SzafkaHolder holder)) {
         return;
      }
      event.setCancelled(true);
      if (!(event.getWhoClicked() instanceof Player player) || !holder.owner.equals(player.getUniqueId())) {
         return;
      }

      int slot = event.getRawSlot();
      if (slot < 0 || slot >= event.getView().getTopInventory().getSize()) {
         return;
      }
      if (slot != RENEW_BUTTON_SLOT && slot != REMOVE_BUTTON_SLOT) {
         return;
      }
      String activePetId = this.activePetId(player.getUniqueId());
      if (activePetId == null || this.petExpiry(player.getUniqueId()) <= System.currentTimeMillis()
         || this.getPetConfig(activePetId) == null) {
         return;
      }
      UUID playerId = player.getUniqueId();
      if (!this.pendingMenuActions.add(playerId)) {
         return;
      }
      Bukkit.getScheduler().runTask(this.plugin, () -> {
         try {
            if (!player.isOnline() || player.getOpenInventory().getTopInventory().getHolder() != holder) {
               return;
            }
            if (slot == REMOVE_BUTTON_SLOT) {
               this.removeActivePet(player);
            } else {
               this.openRenewalDialog(player);
            }
         } finally {
            this.pendingMenuActions.remove(playerId);
         }
      });
   }

   @EventHandler
   public void onInventoryDrag(InventoryDragEvent event) {
      if (event.getView().getTopInventory().getHolder() instanceof SzafkaHolder) {
         event.setCancelled(true);
      }
   }

   @EventHandler
   public void onPetItemUse(PlayerInteractEvent event) {
      if ((event.getHand() != EquipmentSlot.HAND && event.getHand() != EquipmentSlot.OFF_HAND)
         || (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK)) {
         return;
      }

      ItemStack item = event.getItem();
      if (item == null || !item.hasItemMeta()) {
         return;
      }
      ItemMeta meta = item.getItemMeta();
      String petId = meta.getPersistentDataContainer().get(this.petIdKey, PersistentDataType.STRING);
      Integer days = meta.getPersistentDataContainer().get(this.petDaysKey, PersistentDataType.INTEGER);
      Long durationMillis = meta.getPersistentDataContainer().get(this.petDurationKey, PersistentDataType.LONG);
      if (petId == null || this.getPetConfig(petId) == null || (durationMillis == null && (days == null || days < 1))) {
         return;
      }

      event.setCancelled(true);
      Player player = event.getPlayer();
      UUID uuid = player.getUniqueId();
      if (!this.pendingPetUses.add(uuid)) {
         return;
      }
      Bukkit.getScheduler().runTask(this.plugin, () -> this.pendingPetUses.remove(uuid));

      long duration = durationMillis == null ? days.longValue() * DAY_MILLIS : durationMillis;
      if (duration <= 0L) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Ten przedmiot peta jest nieprawidłowy."));
         return;
      }
      long now = System.currentTimeMillis();
      String oldPetId = this.activePetId(uuid);
      long oldExpiry = this.petExpiry(uuid);
      boolean hasActivePet = oldPetId != null && oldExpiry > now;
      ItemStack returnedPet = null;
      int returnSlot = -1;
      boolean returnToUsedHand = false;
      if (hasActivePet) {
         if (this.getPetConfig(oldPetId) == null) {
            player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie można przełączyć peta: brakuje konfiguracji poprzedniego peta."));
            return;
         }
         returnedPet = this.createPetItem(oldPetId, oldExpiry - now);
         if (item.getAmount() == 1) {
            returnToUsedHand = true;
         } else {
            returnSlot = player.getInventory().firstEmpty();
            if (returnSlot < 0) {
               player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Zwolnij miejsce w ekwipunku, aby zmienić peta."));
               return;
            }
         }
      }

      long newExpiry = now + duration;
      if (!this.saveActivePet(uuid, petId, newExpiry)) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać aktywnego peta. Przedmiot nie został zużyty."));
         return;
      }

      if (!hasActivePet || !petId.equals(oldPetId)) {
         this.removePetEffects(player);
         this.removeVisual(uuid);
      }
      this.expiredPlayers.remove(uuid);
      this.consumeHeldItem(player, event.getHand(), item);
      if (hasActivePet) {
         if (returnToUsedHand) {
            if (event.getHand() == EquipmentSlot.HAND) {
               player.getInventory().setItemInMainHand(returnedPet);
            } else {
               player.getInventory().setItemInOffHand(returnedPet);
            }
         } else {
            player.getInventory().setItem(returnSlot, returnedPet);
         }
      }
      if (!hasActivePet || !petId.equals(oldPetId) || !this.effectsApplied.contains(uuid)) {
         this.applyPetEffects(player, petId);
      }
      String durationText = this.durationText(duration);
      player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, SoundCategory.PLAYERS, 0.8F, 1.15F);
      player.sendMessage(LoginListener.text(
         "&#2DFF00&l✔ <#5FFF3C>Założono peta " + this.petDisplayName(petId) + " &7na &f" + durationText
            + (hasActivePet ? "&7. Poprzedni pet wrócił do ekwipunku." : "&7.")
      ));
   }

   @EventHandler(priority = EventPriority.HIGHEST)
   public void onPetItemDrop(PlayerDropItemEvent event) {
      ItemStack item = event.getItemDrop().getItemStack();
      if (item == null || !item.hasItemMeta()) {
         return;
      }

      ItemMeta meta = item.getItemMeta();
      String petId = meta.getPersistentDataContainer().get(this.petIdKey, PersistentDataType.STRING);
      YamlConfiguration config = this.getPetConfig(petId);
      if (config == null) {
         return;
      }

      Long durationMillis = meta.getPersistentDataContainer().get(this.petDurationKey, PersistentDataType.LONG);
      if (durationMillis == null) {
         Integer days = meta.getPersistentDataContainer().get(this.petDaysKey, PersistentDataType.INTEGER);
         if (days == null || days < 1) {
            return;
         }
         durationMillis = days * DAY_MILLIS;
      }

      String name = config.getString("item.display_name", this.petDisplayName(petId));
      String template = name.replace("{time}", this.durationText(durationMillis));
      if (this.plugin.getEconomyModule().setItemHologram(item, template)) {
         event.getItemDrop().setItemStack(item);
      } else {
         this.plugin.getLogger().warning("Nie udało się ustawić hologramu wyrzuconego peta " + petId + ".");
      }
   }

   @EventHandler
   public void onPlayerJoin(PlayerJoinEvent event) {
      this.expiredPlayers.remove(event.getPlayer().getUniqueId());
      this.resumePetTimer(event.getPlayer());
      for (PetVisual visual : this.visuals.values()) {
         if (visual.head.getWorld() == event.getPlayer().getWorld()) {
            this.showVisualTo(event.getPlayer(), visual);
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onFoodLevelChange(FoodLevelChangeEvent event) {
      if (!(event.getEntity() instanceof Player player) || !this.hasActiveKocimietka(player)) {
         return;
      }
      event.setFoodLevel(20);
      event.setCancelled(true);
      player.setFoodLevel(20);
      player.setSaturation(20.0F);
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onEntityExhaustion(EntityExhaustionEvent event) {
      if (event.getEntity() instanceof Player player && this.hasActiveKocimietka(player)) {
         event.setCancelled(true);
      }
   }

   @EventHandler
   public void onPlayerQuit(PlayerQuitEvent event) {
      UUID uuid = event.getPlayer().getUniqueId();
      this.pausePetTimer(event.getPlayer());
      this.removePetEffects(event.getPlayer());
      this.removeVisual(uuid);
      this.expiredPlayers.remove(uuid);
      this.pendingMenuActions.remove(uuid);
      this.pendingPetUses.remove(uuid);
   }

   @EventHandler
   public void onWorldChange(PlayerChangedWorldEvent event) {
      this.removeVisual(event.getPlayer().getUniqueId());
   }

   @EventHandler
   public void onGameModeChange(PlayerGameModeChangeEvent event) {
      if (event.getNewGameMode() == org.bukkit.GameMode.SPECTATOR) {
         this.removeVisual(event.getPlayer().getUniqueId());
      }
   }

   private void tickPets() {
      this.ticks++;
      for (Player player : Bukkit.getOnlinePlayers()) {
         UUID uuid = player.getUniqueId();
         String petId = this.activePetId(uuid);
         long expiry = this.petExpiry(uuid);
         if (petId == null) {
            this.removePetEffects(player);
            this.removeVisual(uuid);
            continue;
         }
         if (expiry <= System.currentTimeMillis()) {
            if (this.expiredPlayers.add(uuid)) {
               this.clearActivePet(uuid);
               this.removePetEffects(player);
               this.removeVisual(uuid);
               player.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Czas peta " + this.petDisplayName(petId) + " &7dobiegł końca."));
            }
            continue;
         }
         if (this.getPetConfig(petId) == null) {
            this.removePetEffects(player);
            this.removeVisual(uuid);
            continue;
         }

         this.expiredPlayers.remove(uuid);
         if (!this.effectsApplied.contains(uuid)) {
            this.applyPetEffects(player, petId);
         } else if (this.ticks % 20L == 0L) {
            this.refreshPotionEffects(player, this.getPetConfig(petId));
         }
         this.updateVisual(player, petId);
      }
   }

   private void givePetItem(Player player, long durationMillis) {
      int emptySlot = player.getInventory().firstEmpty();
      if (emptySlot < 0) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Brak miejsca w ekwipunku."));
         return;
      }
      player.getInventory().setItem(emptySlot, this.createPetItem(durationMillis));
      player.sendMessage(LoginListener.text("&#2DFF00&l✔ <#5FFF3C>Otrzymano peta Kocimiętkę na &f" + this.durationText(durationMillis) + "&7."));
   }

   private void handleGiveDialogResponse(DialogResponseView response, net.kyori.adventure.audience.Audience audience) {
      if (!(audience instanceof Player player)) {
         return;
      }
      long durationMillis = this.requestedDuration(response.getText("amount"), response.getText("unit"));
      if (durationMillis <= 0L) {
         player.sendMessage(LoginListener.text(
            "&#FF0000&l✘ <#FF3E3E>Wpisz dodatnią liczbę całkowitą i wybierz minuty, dni lub miesiące (maks. 10 lat)."
         ));
         return;
      }
      Bukkit.getScheduler().runTask(this.plugin, () -> {
         if (player.isOnline()) {
            this.givePetItem(player, durationMillis);
         }
      });
   }

   private long requestedDuration(String amountText, String unit) {
      try {
         long amount = Long.parseLong(amountText == null ? "" : amountText.trim());
         if (amount <= 0L) {
            return -1L;
         }
         long unitMillis = switch (unit == null ? "" : unit) {
            case "minutes" -> 60_000L;
            case "days" -> DAY_MILLIS;
            case "months" -> MONTH_MILLIS;
            default -> 0L;
         };
         long duration = Math.multiplyExact(amount, unitMillis);
         return duration <= MAX_PET_DURATION_MILLIS ? duration : -1L;
      } catch (NumberFormatException | ArithmeticException exception) {
         return -1L;
      }
   }

   private void openRenewalDialog(Player player) {
      UUID uuid = player.getUniqueId();
      String petId = this.activePetId(uuid);
      if (petId == null || this.petExpiry(uuid) <= System.currentTimeMillis() || this.getPetConfig(petId) == null) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie masz aktywnego peta do przedłużenia."));
         this.openWardrobe(player);
         return;
      }

      TextDialogInput daysInput = DialogInput.text("days", this.text("Liczba dni"))
         .width(300)
         .labelVisible(true)
         .initial("7")
         .maxLength(4)
         .build();
      DialogBase base = DialogBase.builder(this.text("&#00FFAC&lᴘʀᴢᴇᴅʟᴜᴢ ᴘᴇᴛᴀ"))
         .externalTitle(this.text("&#00FFACSzafka &8• &f" + this.petDisplayName(petId)))
         .body(List.of(
            DialogBody.plainMessage(this.text(
               this.petDisplayName(petId) + "\n&7Wpisz, o ile dni przedłużyć peta.\n&8Maksymalnie 3650 dni. Cenę zobaczysz przed potwierdzeniem."
            ), 240)
         ))
         .inputs(List.of(daysInput))
         .canCloseWithEscape(true)
         .pause(false)
         .afterAction(DialogBase.DialogAfterAction.CLOSE)
         .build();
      ActionButton continueButton = ActionButton.builder(this.text("&#55FF9B&lᴅᴀʟᴇᴊ"))
         .width(180)
         .action(DialogAction.customClick(this::handleRenewalDaysResponse, ClickCallback.Options.builder()
            .uses(1)
            .lifetime(java.time.Duration.ofMinutes(2))
            .build()))
         .build();
      ActionButton cancelButton = ActionButton.builder(this.text("&7Anuluj"))
         .width(120)
         .action(DialogAction.customClick((response, audience) -> {}, ClickCallback.Options.builder()
            .uses(1)
            .lifetime(java.time.Duration.ofMinutes(2))
            .build()))
         .build();
      player.showDialog(Dialog.create(factory -> factory.empty()
         .base(base)
         .type(DialogType.confirmation(continueButton, cancelButton))));
   }

   private void handleRenewalDaysResponse(DialogResponseView response, net.kyori.adventure.audience.Audience audience) {
      if (!(audience instanceof Player player)) {
         return;
      }
      int days;
      try {
         days = Integer.parseInt(response.getText("days") == null ? "" : response.getText("days").trim());
      } catch (NumberFormatException exception) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Wpisz prawidłową liczbę dni."));
         return;
      }
      if (days < 1 || days > MAX_RENEWAL_DAYS) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Liczba dni musi wynosić od 1 do 3650."));
         return;
      }
      Bukkit.getScheduler().runTask(this.plugin, () -> {
         if (player.isOnline()) {
            this.openRenewalQuoteDialog(player, days);
         }
      });
   }

   private void openRenewalQuoteDialog(Player player, int days) {
      String petId = this.activePetId(player.getUniqueId());
      if (petId == null || this.petExpiry(player.getUniqueId()) <= System.currentTimeMillis()) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Pet nie jest już aktywny."));
         this.openWardrobe(player);
         return;
      }
      double cost = this.renewalCost(petId, days);
      if (!Double.isFinite(cost) || cost <= 0.0) {
         this.plugin.getLogger().warning("Nieprawidłowa cena przedłużenia peta " + petId + " dla " + days + " dni.");
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się obliczyć ceny przedłużenia."));
         return;
      }

      DialogBase base = DialogBase.builder(this.text("&#00FFAC&lᴘᴏᴅꜱᴜᴍᴏᴡᴀɴɪᴇ"))
         .externalTitle(this.text("&#00FFACSzafka &8• &fPotwierdzenie"))
         .body(List.of(
            DialogBody.plainMessage(this.text(
               "&#FFFFFFPet: &f" + this.petDisplayName(petId) +
                  "\n&#FFFFFFPrzedłużenie: &a+" + this.durationText(days) +
                  "\n&#FFFFFFDo zapłaty: &#FFCF40&l" + this.formatMoney(cost) +
                  "\n&7Kwota zostanie pobrana dopiero po potwierdzeniu."
            ), 240)
         ))
         .canCloseWithEscape(true)
         .pause(false)
         .afterAction(DialogBase.DialogAfterAction.CLOSE)
         .build();
      ActionButton confirmButton = ActionButton.builder(this.text("&#55FF9B&lᴢᴀᴘʟᴀᴄ ɪ ᴘʀᴢᴇᴅʟᴜᴢ"))
         .width(220)
         .action(DialogAction.customClick((response, audience) -> {
            if (audience instanceof Player target) {
               Bukkit.getScheduler().runTask(this.plugin, () -> {
                  if (target.isOnline()) {
                     this.confirmRenewal(target, petId, days, cost);
                  }
               });
            }
         }, ClickCallback.Options.builder().uses(1).lifetime(java.time.Duration.ofMinutes(2)).build()))
         .build();
      ActionButton backButton = ActionButton.builder(this.text("&7Wróć"))
         .width(120)
         .action(DialogAction.customClick((response, audience) -> {
            if (audience instanceof Player target) {
               Bukkit.getScheduler().runTask(this.plugin, () -> {
                  if (target.isOnline()) {
                     this.openRenewalDialog(target);
                  }
               });
            }
         }, ClickCallback.Options.builder().uses(1).lifetime(java.time.Duration.ofMinutes(2)).build()))
         .build();
      player.showDialog(Dialog.create(factory -> factory.empty()
         .base(base)
         .type(DialogType.confirmation(confirmButton, backButton))));
   }

   private void confirmRenewal(Player player, String petId, int days, double cost) {
      UUID uuid = player.getUniqueId();
      long oldExpiry = this.petExpiry(uuid);
      if (!petId.equals(this.activePetId(uuid)) || oldExpiry <= System.currentTimeMillis()) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Aktywny pet zmienił się przed potwierdzeniem."));
         this.openWardrobe(player);
         return;
      }
      Double balance = this.plugin.getEconomyModule().getBalance(player);
      if (balance == null) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Płatności są chwilowo niedostępne."));
         return;
      }
      if (balance < cost) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Masz za mało pieniędzy. Koszt: &f" + this.formatMoney(cost) + "&7."));
         return;
      }
      if (!this.plugin.getEconomyModule().withdrawForCheque(player, cost)) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się pobrać pieniędzy."));
         return;
      }

      long addedMillis = days * DAY_MILLIS;
      long newExpiry = Math.max(oldExpiry, System.currentTimeMillis()) + addedMillis;
      if (!this.saveActivePet(uuid, petId, newExpiry)) {
         if (!this.plugin.getEconomyModule().depositCheque(player, cost)) {
            this.plugin.getLogger().severe("Nie udało się zwrócić pieniędzy za nieudaną próbę przedłużenia peta gracza " + player.getName() + ".");
         }
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać przedłużenia. Sprawdź log serwera."));
         return;
      }

      player.sendMessage(LoginListener.text("&#2DFF00&l✔ <#5FFF3C>Przedłużono peta o &f" + this.durationText(days) + " &7za &f" + this.formatMoney(cost) + "&7."));
      this.openWardrobe(player);
   }

   private void removeActivePet(Player player) {
      UUID uuid = player.getUniqueId();
      String petId = this.activePetId(uuid);
      if (petId == null) {
         player.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Nie masz aktywnego peta."));
         return;
      }
      long remainingMillis = this.petExpiry(uuid) - System.currentTimeMillis();
      if (remainingMillis <= 0L) {
         this.expirePetIfNeeded(player);
         player.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Czas peta już minął."));
         this.openWardrobe(player);
         return;
      }
      int emptySlot = player.getInventory().firstEmpty();
      if (emptySlot < 0) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Zwolnij miejsce w ekwipunku, aby zdjąć peta."));
         return;
      }
      if (this.getPetConfig(petId) == null) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Brakuje konfiguracji aktywnego peta; nie można go bezpiecznie zdjąć."));
         return;
      }
      ItemStack returnedPet = this.createPetItem(petId, remainingMillis);
      if (!this.clearActivePet(uuid)) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać zmiany."));
         return;
      }
      player.getInventory().setItem(emptySlot, returnedPet);
      this.expiredPlayers.remove(uuid);
      this.removePetEffects(player);
      this.removeVisual(uuid);
      player.playSound(player.getLocation(), Sound.ITEM_ARMOR_EQUIP_LEATHER, SoundCategory.PLAYERS, 0.9F, 0.9F);
      player.sendMessage(LoginListener.text("&#2DFF00&l✔ <#5FFF3C>Zdjęto peta. Pozostały czas wrócił do ekwipunku."));
      this.openWardrobe(player);
   }

   private ItemStack createPetItem(long durationMillis) {
      return this.createPetItem(PET_ID, durationMillis);
   }

   private ItemStack createPetItem(String petId, long durationMillis) {
      YamlConfiguration config = this.getPetConfig(petId);
      if (config == null) {
         throw new IllegalArgumentException("Brak konfiguracji peta: " + petId);
      }
      ItemStack item = this.createPetHead(petId, config);
      ItemMeta meta = item.getItemMeta();
      long remainingDays = Math.max(1L, (durationMillis + DAY_MILLIS - 1L) / DAY_MILLIS);
      String time = this.durationText(durationMillis);
      String displayName = config.getString("item.display_name", this.petDisplayName(petId));
      meta.displayName(this.text(displayName.replace("{time}", time)));

      List<Component> lore = new ArrayList<>();
      String rarity = config.getString("item.rarity", "");
      if (rarity != null && !rarity.isBlank()) {
         lore.add(this.text(rarity.replace("{time}", time)));
      }
      boolean rarityAlreadyAdded = false;
      for (String line : config.getStringList("item.lore")) {
         if (!rarityAlreadyAdded && rarity != null && line.equals(rarity)) {
            rarityAlreadyAdded = true;
            continue;
         }
         lore.add(this.text(line.replace("{time}", time)));
      }
      if (!lore.isEmpty()) {
         meta.lore(lore);
      }
      meta.getPersistentDataContainer().set(this.petIdKey, PersistentDataType.STRING, petId);
      meta.getPersistentDataContainer().set(this.petDaysKey, PersistentDataType.INTEGER, (int)Math.min(Integer.MAX_VALUE, remainingDays));
      meta.getPersistentDataContainer().set(this.petDurationKey, PersistentDataType.LONG, durationMillis);
      item.setItemMeta(meta);
      if (!this.plugin.getEconomyModule().setItemHologram(item, displayName.replace("{time}", time))) {
         throw new IllegalStateException("Nie udało się ustawić hologramu przedmiotu peta " + petId + ".");
      }
      if (!this.plugin.getEconomyModule().applyUnitPriceLore(item)) {
         throw new IllegalStateException("Nie udało się ustawić ceny sprzedaży przedmiotu peta " + petId + ".");
      }
      return item;
   }

   private ItemStack createPetIcon(String name, List<String> loreLines) {
      ItemStack item = this.createPetHead(PET_ID, this.petConfig);
      ItemMeta meta = item.getItemMeta();
      meta.displayName(this.text(name));
      List<Component> lore = loreLines.stream()
         .filter(line -> !this.isPriceLore(line))
         .map(this::text)
         .toList();
      if (!lore.isEmpty()) {
         meta.lore(lore);
      }
      item.setItemMeta(meta);
      return item;
   }

   private ItemStack placeholderHead(String name, List<String> loreLines) {
      ItemStack item = new ItemStack(Material.PLAYER_HEAD);
      this.applyHeadTexture(item, EMPTY_HEAD_TEXTURE, "pusty slot szafki");
      ItemMeta meta = item.getItemMeta();
      meta.displayName(this.text(name));
      List<Component> lore = loreLines.stream()
         .filter(line -> !this.isPriceLore(line))
         .map(this::text)
         .toList();
      if (!lore.isEmpty()) {
         meta.lore(lore);
      }
      item.setItemMeta(meta);
      return item;
   }

   private ItemStack placeholderCostumeTunic(String name, List<String> loreLines) {
      ItemStack item = new ItemStack(Material.LEATHER_CHESTPLATE);
      if (item.getItemMeta() instanceof LeatherArmorMeta meta) {
         meta.setColor(Color.fromRGB(255, 0, 0));
         meta.displayName(this.text(name));
         List<Component> lore = loreLines.stream()
            .filter(line -> !this.isPriceLore(line))
            .map(this::text)
            .toList();
         if (!lore.isEmpty()) {
            meta.lore(lore);
         }
         item.setItemMeta(meta);
      }
      return item;
   }

   private ItemStack createPetHead(String petId, YamlConfiguration config) {
      ItemStack cachedHead = this.petHeads.get(petId);
      if (cachedHead != null) {
         return cachedHead.clone();
      }
      String materialName = config.getString("item.material", "PLAYER_HEAD");
      Material material = Material.matchMaterial(materialName);
      if (material != Material.PLAYER_HEAD) {
         this.plugin.getLogger().warning("szafka/pets/" + petId + ".yml: item.material musi być PLAYER_HEAD.");
         material = Material.PLAYER_HEAD;
      }
      ItemStack item = new ItemStack(material);
      this.applyHeadTexture(item, config.getString("item.texture.value", ""), "peta " + petId);
      this.petHeads.put(petId, item.clone());
      return item;
   }

   private void applyHeadTexture(ItemStack item, String textureValue, String label) {
      if (item.getItemMeta() instanceof SkullMeta skullMeta) {
         if (textureValue != null && !textureValue.isBlank()) {
            try {
               String textureJson = new String(Base64.getDecoder().decode(textureValue), StandardCharsets.UTF_8);
               Matcher matcher = TEXTURE_URL.matcher(textureJson);
               if (!matcher.find()) {
                  throw new IllegalArgumentException("tekstura nie zawiera adresu URL");
               }
               PlayerProfile profile = Bukkit.createPlayerProfile(UUID.randomUUID());
               PlayerTextures textures = profile.getTextures();
               textures.setSkin(new URL(matcher.group(1)));
               profile.setTextures(textures);
               skullMeta.setOwnerProfile(profile);
            } catch (IllegalArgumentException | IOException exception) {
               this.plugin.getLogger().warning("Nie udało się wczytać tekstury " + label + ": " + exception.getMessage());
            }
         }
         item.setItemMeta(skullMeta);
      }
   }

   private ItemStack menuItem(Material material, String displayName, List<String> loreLines) {
      ItemStack item = new ItemStack(material);
      ItemMeta meta = item.getItemMeta();
      meta.displayName(this.text(displayName));
      List<Component> lore = loreLines.stream()
         .filter(line -> !this.isPriceLore(line))
         .map(this::text)
         .toList();
      if (!lore.isEmpty()) {
         meta.lore(lore);
      }
      item.setItemMeta(meta);
      return item;
   }

   private ItemStack renewalButton() {
      ItemStack item = new ItemStack(Material.PAPER);
      ItemMeta meta = item.getItemMeta();
      if (meta == null) {
         throw new IllegalStateException("Papier przycisku przedłużania nie udostępnia metadanych.");
      }
      meta.setCustomModelData(1);
      meta.displayName(this.text("&#FFCF40&lᴘʀᴢᴇᴅʟᴜᴢ ᴘᴇᴛᴀ"));
      if (!item.setItemMeta(meta)) {
         throw new IllegalStateException("Nie udało się ustawić metadanych przycisku przedłużania.");
      }
      return item;
   }

   private boolean isPriceLore(String line) {
      String normalized = line.toLowerCase(Locale.ROOT);
      return normalized.contains("$")
         || normalized.contains("zł")
         || normalized.contains("€")
         || normalized.contains("£")
         || normalized.contains("hajs")
         || normalized.contains("cena")
         || normalized.contains("koszt")
         || normalized.contains("price")
         || normalized.contains("cost");
   }

   private void updateVisual(Player player, String petId) {
      UUID uuid = player.getUniqueId();
      if (player.getGameMode() == org.bukkit.GameMode.SPECTATOR) {
         this.removeVisual(uuid);
         return;
      }
      PetVisual visual = this.visuals.get(uuid);
      if (visual == null || !visual.isValid() || visual.head.getWorld() != player.getWorld() || !visual.petId.equals(petId)) {
         this.removeVisual(uuid);
         visual = this.spawnVisual(player, petId);
         if (visual == null) {
            return;
         }
         this.visuals.put(uuid, visual);
      }

      Location headLocation = this.petLocation(player);
      Location nameLocation = this.hologramLocation(player, petId);
      visual.head.teleport(headLocation);
      visual.head.setRotation(this.petHeadYaw(headLocation), 0.0F);
      visual.name.teleport(nameLocation);
   }

   private PetVisual spawnVisual(Player player, String petId) {
      YamlConfiguration config = this.getPetConfig(petId);
      if (config == null) {
         return null;
      }
      Location base = this.petLocation(player);
      ItemDisplay head = player.getWorld().spawn(base, ItemDisplay.class);
      head.setItemStack(this.createPetHead(petId, config));
      head.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.HEAD);
      head.setRotation(this.petHeadYaw(base), 0.0F);
      head.setBillboard(Display.Billboard.FIXED);
      head.setInterpolationDuration(2);
      head.setTeleportDuration(2);
      head.setViewRange(1.0F);
      head.setPersistent(false);
      head.setInvulnerable(true);
      head.setGravity(false);
      Team glowTeam = this.petGlowTeam();
      String glowEntry = head.getUniqueId().toString();
      glowTeam.addEntry(glowEntry);
      head.setGlowing(true);
      TextDisplay name = player.getWorld().spawn(
         this.hologramLocation(player, petId),
         TextDisplay.class
      );
      name.text(this.text(config.getString("hologram.text", this.petDisplayName(petId)) + " &8• &f" + player.getName()));
      name.setBillboard(Display.Billboard.CENTER);
      name.setInterpolationDuration(2);
      name.setTeleportDuration(2);
      name.setViewRange(1.0F);
      name.setTextOpacity((byte)0xFF);
      name.setDefaultBackground(false);
      name.setShadowed(true);
      name.setSeeThrough(true);
      name.setPersistent(false);
      name.setInvulnerable(true);
      name.setGravity(false);
      PetVisual visual = new PetVisual(petId, head, name, glowTeam, glowEntry);
      for (Player viewer : player.getWorld().getPlayers()) {
         this.showVisualTo(viewer, visual);
      }
      return visual;
   }

   private void showVisualTo(Player viewer, PetVisual visual) {
      viewer.showEntity(this.plugin, visual.head);
      viewer.showEntity(this.plugin, visual.name);
   }

   private Team petGlowTeam() {
      Scoreboard scoreboard = Bukkit.getScoreboardManager().getMainScoreboard();
      Team team = scoreboard.getTeam("mintpetglow");
      if (team == null) {
         team = scoreboard.registerNewTeam("mintpetglow");
      }
      team.setColor(ChatColor.AQUA);
      return team;
   }

   private Location petLocation(Player player) {
      Location location = player.getLocation().add(this.followOffset(player)).add(0.0, 1.25 + Math.sin(this.ticks * 0.12) * 0.08, 0.0);
      Vector towardPlayer = player.getLocation().toVector().subtract(location.toVector()).setY(0.0);
      if (towardPlayer.lengthSquared() > 0.0) {
         location.setDirection(towardPlayer);
      }
      location.setPitch(0.0F);
      return location;
   }

   private float petHeadYaw(Location location) {
      float yaw = location.getYaw() + 180.0F;
      return yaw >= 360.0F ? yaw - 360.0F : yaw;
   }

   private Location hologramLocation(Player player, String petId) {
      Location head = this.petLocation(player);
      YamlConfiguration config = this.getPetConfig(petId);
      double height = config == null ? 2.3 : config.getDouble("hologram.height", 2.3);
      return head.add(0.0, Math.max(0.2, height - 1.25), 0.0);
   }

   private Vector followOffset(Player player) {
      Vector forward = player.getLocation().getDirection().setY(0.0);
      if (forward.lengthSquared() == 0.0) {
         forward = new Vector(0.0, 0.0, 1.0);
      } else {
         forward.normalize();
      }
      Vector behind = forward.clone().multiply(-0.55);
      Vector beside = new Vector(-forward.getZ(), 0.0, forward.getX()).multiply(0.60);
      return behind.add(beside);
   }

   private void removeVisual(UUID uuid) {
      PetVisual visual = this.visuals.remove(uuid);
      if (visual != null) {
         visual.remove();
      }
   }

   private void applyPetEffects(Player player, String petId) {
      YamlConfiguration config = this.getPetConfig(petId);
      if (config == null) {
         return;
      }
      UUID uuid = player.getUniqueId();
      if (!this.effectsApplied.add(uuid)) {
         return;
      }
      if (PET_ID.equals(petId)) {
         player.setFoodLevel(20);
         player.setSaturation(20.0F);
      }
      this.applyAttributeEffects(player, petId, config);
      Map<PotionEffectType, PotionEffect> previous = new HashMap<>();
      ConfigurationSection potionSection = config.getConfigurationSection("effects.potion-effects");
      if (potionSection != null) {
         for (String name : potionSection.getKeys(false)) {
            PotionEffectType type = PotionEffectType.getByName(name.toUpperCase(Locale.ROOT));
            if (type == null) {
               this.plugin.getLogger().warning("Nieznany efekt mikstury " + name + " w konfiguracji peta " + petId + ".");
               continue;
            }
            previous.put(type, player.getPotionEffect(type));
         }
      }
      this.previousPotionEffects.put(uuid, previous);
      this.refreshPotionEffects(player, config);
   }

   private void applyAttributeEffects(Player player, String petId, YamlConfiguration config) {
      ConfigurationSection attributes = config.getConfigurationSection("effects.attributes");
      if (attributes == null) {
         return;
      }
      for (String name : attributes.getKeys(false)) {
         Attribute attribute;
         try {
            attribute = Attribute.valueOf(name.toUpperCase(Locale.ROOT));
         } catch (IllegalArgumentException exception) {
            this.plugin.getLogger().warning("Nieznany atrybut " + name + " w konfiguracji peta " + petId + ".");
            continue;
         }
         double amount = attributes.getDouble(name);
         if (!Double.isFinite(amount) || amount == 0.0) {
            this.plugin.getLogger().warning("Nieprawidłowa wartość atrybutu " + name + " w konfiguracji peta " + petId + ".");
            continue;
         }
         AttributeInstance instance = player.getAttribute(attribute);
         if (instance == null) {
            this.plugin.getLogger().warning("Atrybut " + name + " nie jest dostępny dla gracza.");
            continue;
         }
         NamespacedKey key = this.attributeKey(attribute);
         instance.removeModifier(key);
         instance.addTransientModifier(new AttributeModifier(key, amount, AttributeModifier.Operation.ADD_NUMBER));
      }
   }

   private void refreshPotionEffects(Player player, YamlConfiguration config) {
      ConfigurationSection potionSection = config.getConfigurationSection("effects.potion-effects");
      if (potionSection == null) {
         return;
      }
      for (String name : potionSection.getKeys(false)) {
         PotionEffectType type = PotionEffectType.getByName(name.toUpperCase(Locale.ROOT));
         if (type == null) {
            continue;
         }
         ConfigurationSection effect = potionSection.getConfigurationSection(name);
         int amplifier = effect == null ? 0 : Math.max(0, effect.getInt("amplifier", 0));
         int durationSeconds = effect == null ? 60 : Math.max(1, effect.getInt("duration-seconds", 60));
         player.addPotionEffect(new PotionEffect(type, durationSeconds * 20, amplifier, true, false, true), true);
      }
   }

   private void removePetEffects(Player player) {
      UUID uuid = player.getUniqueId();
      boolean hadEffects = this.effectsApplied.remove(uuid);
      Map<PotionEffectType, PotionEffect> previous = this.previousPotionEffects.remove(uuid);
      if (!hadEffects && previous == null) {
         return;
      }
      for (Attribute attribute : Attribute.values()) {
         AttributeInstance instance = player.getAttribute(attribute);
         if (instance != null) {
            instance.removeModifier(this.attributeKey(attribute));
         }
      }
      if (previous != null) {
         for (Map.Entry<PotionEffectType, PotionEffect> entry : previous.entrySet()) {
            player.removePotionEffect(entry.getKey());
            if (entry.getValue() != null) {
               player.addPotionEffect(entry.getValue(), true);
            }
         }
      }
      AttributeInstance maxHealth = player.getAttribute(Attribute.MAX_HEALTH);
      if (maxHealth != null && player.getHealth() > maxHealth.getValue()) {
         player.setHealth(maxHealth.getValue());
      }
   }

   private NamespacedKey attributeKey(Attribute attribute) {
      return new NamespacedKey(this.plugin, "szafka_pet_" + attribute.name().toLowerCase(Locale.ROOT));
   }

   private boolean hasActiveKocimietka(Player player) {
      UUID uuid = player.getUniqueId();
      return this.ready
         && PET_ID.equals(this.activePetId(uuid))
         && this.petExpiry(uuid) > System.currentTimeMillis();
   }

   private void consumeHeldItem(Player player, EquipmentSlot hand, ItemStack item) {
      if (item.getAmount() > 1) {
         item.setAmount(item.getAmount() - 1);
      } else if (hand == EquipmentSlot.HAND) {
         player.getInventory().setItemInMainHand(null);
      } else {
         player.getInventory().setItemInOffHand(null);
      }
   }

   private boolean saveActivePet(UUID uuid, String petId, long expiry) {
      String path = this.playerPath(uuid);
      String previousId = this.playerData.getString(path + ".pet-id");
      long previousExpiry = this.playerData.getLong(path + ".expires-at");
      long previousOfflineAt = this.playerData.getLong(path + ".offline-at");
      this.playerData.set(path + ".pet-id", petId);
      this.playerData.set(path + ".expires-at", expiry);
      this.playerData.set(path + ".offline-at", null);
      if (this.savePlayerData()) {
         return true;
      }
      this.playerData.set(path + ".pet-id", previousId);
      this.playerData.set(path + ".expires-at", previousExpiry == 0L ? null : previousExpiry);
      this.playerData.set(path + ".offline-at", previousOfflineAt == 0L ? null : previousOfflineAt);
      return false;
   }

   private boolean clearActivePet(UUID uuid) {
      String path = this.playerPath(uuid);
      String previousId = this.playerData.getString(path + ".pet-id");
      long previousExpiry = this.playerData.getLong(path + ".expires-at");
      long previousOfflineAt = this.playerData.getLong(path + ".offline-at");
      this.playerData.set(path + ".pet-id", null);
      this.playerData.set(path + ".expires-at", null);
      this.playerData.set(path + ".offline-at", null);
      if (this.savePlayerData()) {
         return true;
      }
      this.playerData.set(path + ".pet-id", previousId);
      this.playerData.set(path + ".expires-at", previousExpiry);
      this.playerData.set(path + ".offline-at", previousOfflineAt == 0L ? null : previousOfflineAt);
      return false;
   }

   private void pausePetTimer(Player player) {
      UUID uuid = player.getUniqueId();
      String petId = this.activePetId(uuid);
      if (!this.ready || petId == null || this.playerData.contains(this.playerPath(uuid) + ".offline-at")) {
         return;
      }

      long expiry = this.petExpiry(uuid);
      if (expiry <= System.currentTimeMillis()) {
         return;
      }
      this.playerData.set(this.playerPath(uuid) + ".offline-at", System.currentTimeMillis());
      if (!this.savePlayerData()) {
         this.plugin.getLogger().severe("Nie udało się zapisać pauzy czasu peta gracza " + player.getName() + ".");
      }
   }

   private void resumePetTimer(Player player) {
      UUID uuid = player.getUniqueId();
      String path = this.playerPath(uuid);
      if (!this.ready || !this.playerData.contains(path + ".offline-at")) {
         return;
      }

      long offlineAt = this.playerData.getLong(path + ".offline-at");
      long expiry = this.petExpiry(uuid);
      long now = System.currentTimeMillis();
      if (expiry > 0L && offlineAt > 0L) {
         long offlineDuration = Math.max(0L, now - offlineAt);
         long resumedExpiry = Long.MAX_VALUE - expiry < offlineDuration ? Long.MAX_VALUE : expiry + offlineDuration;
         this.playerData.set(path + ".expires-at", resumedExpiry);
      }
      this.playerData.set(path + ".offline-at", null);
      if (!this.savePlayerData()) {
         this.plugin.getLogger().severe("Nie udało się wznowić czasu peta gracza " + player.getName() + ".");
      }
   }

   private boolean savePlayerData() {
      try {
         this.savePlayerDataFile(this.playerDataFile);
      } catch (IOException exception) {
         this.plugin.getLogger().severe("Nie można zapisać danych szafki: " + exception.getMessage());
         return false;
      }
      try {
         this.savePlayerDataFile(this.playerDataBackupFile);
      } catch (IOException exception) {
         this.plugin.getLogger().warning("Nie można zaktualizować kopii zapasowej danych szafki: " + exception.getMessage());
      }
      return true;
   }

   private void savePlayerDataFile(File destination) throws IOException {
      Path file = destination.toPath();
      Files.createDirectories(file.getParent());
      Path temporaryFile = file.resolveSibling(destination.getName() + ".tmp");
      this.playerData.save(temporaryFile.toFile());
      try {
         Files.move(temporaryFile, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
      } catch (AtomicMoveNotSupportedException exception) {
         Files.move(temporaryFile, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
      }
   }

   private YamlConfiguration loadPlayerData() throws IOException {
      YamlConfiguration primary = new YamlConfiguration();
      YamlConfiguration backup = new YamlConfiguration();
      boolean primaryExists = this.playerDataFile.isFile();
      boolean backupExists = this.playerDataBackupFile.isFile();
      boolean primaryLoaded = false;
      boolean backupLoaded = false;
      Exception primaryFailure = null;
      Exception backupFailure = null;
      if (primaryExists) {
         try {
            primary.load(this.playerDataFile);
            primaryLoaded = true;
         } catch (IOException | InvalidConfigurationException exception) {
            primaryFailure = exception;
         }
      }
      if (backupExists) {
         try {
            backup.load(this.playerDataBackupFile);
            backupLoaded = true;
         } catch (IOException | InvalidConfigurationException exception) {
            backupFailure = exception;
         }
      }

      if (primaryLoaded) {
         if (backupLoaded && !backup.getKeys(false).isEmpty()) {
            ConfigurationSection backupPlayers = backup.getConfigurationSection("players");
            if (backupPlayers != null) {
               boolean restoredPlayer = false;
               for (String playerId : backupPlayers.getKeys(false)) {
                  String playerPath = "players." + playerId;
                  if (!primary.contains(playerPath + ".pet-id") && backup.contains(playerPath + ".pet-id")) {
                     primary.set(playerPath + ".pet-id", backup.getString(playerPath + ".pet-id"));
                     primary.set(playerPath + ".expires-at", backup.getLong(playerPath + ".expires-at"));
                     primary.set(playerPath + ".offline-at", backup.contains(playerPath + ".offline-at")
                        ? backup.getLong(playerPath + ".offline-at")
                        : null);
                     restoredPlayer = true;
                  }
               }
               if (restoredPlayer) {
                  this.plugin.getLogger().warning("Odzyskano brakujące dane petów z kopii gracze.yml.bak.");
               }
            }
            if (primary.getKeys(false).isEmpty()) {
               this.plugin.getLogger().warning("Przywrócono dane szafki z kopii zapasowej gracze.yml.bak.");
               return backup;
            }
         } else if (backupFailure != null) {
            this.plugin.getLogger().warning("Nie można odczytać kopii zapasowej danych szafki; używam głównego pliku.");
         }
         return primary;
      }

      if (backupLoaded) {
         this.plugin.getLogger().warning("Przywrócono dane szafki z kopii zapasowej gracze.yml.bak.");
         return backup;
      }

      if (primaryFailure != null || backupFailure != null) {
         IOException exception = new IOException("Nie można odczytać głównego pliku ani kopii zapasowej danych szafki.", primaryFailure);
         if (backupFailure != null) {
            exception.addSuppressed(backupFailure);
         }
         throw exception;
      }
      return primary;
   }

   private void expirePetIfNeeded(Player player) {
      UUID uuid = player.getUniqueId();
      if (this.activePetId(uuid) != null && this.petExpiry(uuid) <= System.currentTimeMillis()) {
         this.clearActivePet(uuid);
         this.removePetEffects(player);
         this.removeVisual(uuid);
      }
   }

   private String activePetId(UUID uuid) {
      return this.playerData.getString(this.playerPath(uuid) + ".pet-id");
   }

   private long petExpiry(UUID uuid) {
      return this.playerData.getLong(this.playerPath(uuid) + ".expires-at", 0L);
   }

   private String playerPath(UUID uuid) {
      return "players." + uuid;
   }

   private double renewalCost(String petId, int days) {
      YamlConfiguration config = this.getPetConfig(petId);
      ConfigurationSection section = config == null ? null : config.getConfigurationSection("renewal-costs");
      if (section == null) {
         return Double.NaN;
      }

      TreeMap<Integer, Double> prices = new TreeMap<>();
      for (String key : section.getKeys(false)) {
         try {
            int configuredDays = Integer.parseInt(key);
            double price = section.getDouble(key, Double.NaN);
            if (configuredDays > 0 && Double.isFinite(price) && price > 0.0) {
               prices.put(configuredDays, price);
            }
         } catch (NumberFormatException ignored) {
            this.plugin.getLogger().warning("Pominięto nieprawidłowy okres ceny peta " + petId + ": " + key);
         }
      }
      if (prices.isEmpty()) {
         return Double.NaN;
      }
      double previousPrice = 0.0;
      for (Map.Entry<Integer, Double> entry : prices.entrySet()) {
         if (entry.getValue() < previousPrice) {
            this.plugin.getLogger().warning("Ceny przedłużenia peta " + petId + " muszą rosnąć wraz z liczbą dni.");
            return Double.NaN;
         }
         previousPrice = entry.getValue();
      }

      Map.Entry<Integer, Double> lower = prices.floorEntry(days);
      Map.Entry<Integer, Double> upper = prices.ceilingEntry(days);
      double price;
      if (lower != null && lower.getKey() == days) {
         price = lower.getValue();
      } else if (lower == null) {
         Map.Entry<Integer, Double> first = prices.firstEntry();
         price = first.getValue() * days / first.getKey();
      } else if (upper != null) {
         price = lower.getValue()
            + (upper.getValue() - lower.getValue()) * (days - lower.getKey()) / (upper.getKey() - lower.getKey());
      } else {
         Map.Entry<Integer, Double> prior = prices.lowerEntry(lower.getKey());
         double perDay = prior == null
            ? lower.getValue() / lower.getKey()
            : (lower.getValue() - prior.getValue()) / (lower.getKey() - prior.getKey());
         price = lower.getValue() + (days - lower.getKey()) * perDay;
      }
      return Double.isFinite(price) && price > 0.0 ? Math.ceil(price * 100.0) / 100.0 : Double.NaN;
   }

   private void migrateDefaultPetConfig() {
      Map<Integer, Set<Double>> previousDefaults = Map.of(
         1, Set.of(5_000_000.0, 100_000_000.0),
         7, Set.of(30_000_000.0, 500_000_000.0),
         30, Set.of(100_000_000.0, 2_000_000_000.0)
      );
      Map<Integer, Double> newDefaults = Map.of(1, 5_000.0, 7, 25_000.0, 30, 100_000.0);
      boolean changed = false;
      for (Map.Entry<Integer, Set<Double>> entry : previousDefaults.entrySet()) {
         String path = "renewal-costs." + entry.getKey();
         double currentPrice = this.petConfig.getDouble(path, Double.NaN);
         if (entry.getValue().contains(currentPrice)) {
            this.petConfig.set(path, newDefaults.get(entry.getKey()));
            changed = true;
         }
      }
      if (PREVIOUS_PET_TEXTURE.equals(this.petConfig.getString("item.texture.value"))) {
         this.petConfig.set(
            "item.texture.value",
            "eyJ0ZXh0dXJlcyI6eyJTS0lOIjp7InVybCI6Imh0dHA6Ly90ZXh0dXJlcy5taW5lY3JhZnQubmV0L3RleHR1cmUvYTBhOGIzOWExNDBjOWViMDA4NWY2NGZkMjFjNDM1OWU2N2U4ZmQ4ZTUxOTM2Y2U1MWRmMTI2ZDc4NThhYzFhNCJ9fX0="
         );
         changed = true;
      }
      List<String> lore = this.petConfig.getStringList("item.lore");
      List<String> normalizedLore = new ArrayList<>();
      String hungerBonus = "&#5FE2C5| &#4C3925ɴɪɢᴅʏ ɴɪᴇ ѕᴛᴀᴊᴇѕᴢ ѕɪᴇ ɢʟᴏᴅɴʏ";
      int hungerBonusIndex = -1;
      for (String line : lore) {
         if (line.equals(hungerBonus)
            || line.equals("&#5FE2C5| &fɴɪᴇ ᴏᴅᴄᴢᴜᴡᴀꜱᴢ głodu")
            || line.equals("&#5FE2C5| &fɴɪɢᴅʏ ɴɪᴇ ᴊᴇꜱᴛᴇś głodny")) {
            if (hungerBonusIndex < 0) {
               hungerBonusIndex = normalizedLore.size();
            }
         } else if (!line.equals("&#5FE2C5| ")) {
            normalizedLore.add(line);
         }
      }
      if (hungerBonusIndex < 0) {
         hungerBonusIndex = normalizedLore.size();
      }
      normalizedLore.add(hungerBonusIndex, hungerBonus);
      if (!normalizedLore.equals(lore)) {
         this.petConfig.set("item.lore", normalizedLore);
         changed = true;
      }
      if (changed) {
         try {
            this.petConfig.save(this.petConfigFile);
         } catch (IOException exception) {
            this.plugin.getLogger().log(
               java.util.logging.Level.SEVERE,
               "Nie udało się zmigrować domyślnej konfiguracji peta w " + this.petConfigFile.getName() + ".",
               exception
            );
         }
      }
   }

   private String petDisplayName(String petId) {
      YamlConfiguration config = this.getPetConfig(petId);
      return config == null
         ? "&#00FFACPet " + petId
         : config.getString("hologram.text", "&#00FFACPet " + petId);
   }

   private YamlConfiguration getPetConfig(String petId) {
      if (petId == null || !petId.matches("[a-z0-9_-]+")) {
         return null;
      }
      YamlConfiguration cached = this.petConfigs.get(petId);
      if (cached != null) {
         return cached;
      }
      File configFile = new File(new File(this.plugin.getDataFolder(), "szafka/pets"), petId + ".yml");
      if (!configFile.isFile()) {
         return null;
      }
      YamlConfiguration config = YamlConfiguration.loadConfiguration(configFile);
      this.petConfigs.put(petId, config);
      return config;
   }

   private String durationText(int days) {
      return days == 1 ? "1 dzień" : days + " dni";
   }

   private String durationText(long durationMillis) {
      long totalMinutes = Math.max(1L, (durationMillis + 59_999L) / 60_000L);
      long days = totalMinutes / 1440L;
      long hours = totalMinutes % 1440L / 60L;
      long minutes = totalMinutes % 60L;
      if (days > 0L) {
         return hours > 0L ? days + "d " + hours + "h" : days + "d";
      }
      if (hours > 0L) {
         return minutes > 0L ? hours + "h " + minutes + "min" : hours + "h";
      }
      return minutes + "min";
   }

   private String remainingTime(long expiry) {
      long seconds = Math.max(0L, (expiry - System.currentTimeMillis() + 999L) / 1000L);
      long days = seconds / 86_400L;
      long hours = seconds % 86_400L / 3_600L;
      long minutes = seconds % 3_600L / 60L;
      if (days > 0L) {
         return days + " d " + hours + " godz.";
      }
      return hours > 0L ? hours + " godz. " + minutes + " min" : Math.max(1L, minutes) + " min";
   }

   private String formatMoney(double amount) {
      return EconomyModule.formatBalance(amount);
   }

   private Component text(String text) {
      return LoginListener.text(text).decoration(TextDecoration.ITALIC, false);
   }

   private static final class PetVisual {
      private final String petId;
      private final ItemDisplay head;
      private final TextDisplay name;
      private final Team glowTeam;
      private final String glowEntry;

      private PetVisual(String petId, ItemDisplay head, TextDisplay name, Team glowTeam, String glowEntry) {
         this.petId = petId;
         this.head = head;
         this.name = name;
         this.glowTeam = glowTeam;
         this.glowEntry = glowEntry;
      }

      private boolean isValid() {
         return this.head.isValid() && this.name.isValid();
      }

      private void remove() {
         this.glowTeam.removeEntry(this.glowEntry);
         this.head.remove();
         this.name.remove();
      }
   }

   private static final class SzafkaHolder implements InventoryHolder {
      private final UUID owner;
      private Inventory inventory;

      private SzafkaHolder(UUID owner) {
         this.owner = owner;
      }

      @Override
      public Inventory getInventory() {
         return this.inventory;
      }
   }
}
