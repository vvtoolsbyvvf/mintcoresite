package pl.mintcore.logincore;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

final class SejfService implements Listener, CommandExecutor {
   private static final int MAX_TARGET_DISTANCE = 6;
   private static final int PASSWORD_MAX_LENGTH = 64;
   private static final int HITS_TO_BREAK = 15;
   private static final int SAFE_ANIMATION_TICKS = 40;
   private static final long DIALOG_TIMEOUT_TICKS = 2400L;
   private final LoginCore plugin;
   private final NamespacedKey safeItemKey;
   private final SecureRandom secureRandom = new SecureRandom();
   private final Map<String, Safe> safes = new HashMap<>();
   private final Map<String, SafeAnimation> animations = new HashMap<>();
   private final Map<UUID, Preview> previews = new HashMap<>();
   private final Map<UUID, PendingPlacement> pendingPlacements = new HashMap<>();
   private final Set<UUID> openDialogs = new HashSet<>();
   private File dataFile;
   private YamlConfiguration data;
   private boolean ready;

   SejfService(LoginCore plugin) {
      this.plugin = plugin;
      this.safeItemKey = new NamespacedKey(plugin, "sejf_item");
   }

   void start() {
      this.dataFile = new File(this.plugin.getDataFolder(), "sejfy.yml");
      this.data = new YamlConfiguration();
      try {
         Files.createDirectories(this.dataFile.toPath().getParent());
         if (this.dataFile.isFile()) {
            this.data.load(this.dataFile);
         }
         this.loadSafes();
         this.ready = true;
         for (World world : Bukkit.getWorlds()) {
            this.reconcileWorld(world);
         }
      } catch (IOException | InvalidConfigurationException exception) {
         this.plugin.getLogger().log(java.util.logging.Level.SEVERE, "Nie udało się wczytać danych sejfów.", exception);
         this.ready = false;
      }
   }

   void shutdown() {
      for (String safeId : new ArrayList<>(this.animations.keySet())) {
         this.finishSafeAnimation(safeId);
      }
      for (Player player : Bukkit.getOnlinePlayers()) {
         this.clearPreview(player);
      }
      this.pendingPlacements.clear();
      this.openDialogs.clear();
      if (this.ready) {
         this.saveSafes();
      }
   }

   @Override
   public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
      if (!(sender instanceof Player player)) {
         sender.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Tej komendy może użyć tylko gracz."));
         return true;
      }
      if (!sender.isOp() && !sender.hasPermission("mintcore.give-sejf")) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie masz uprawnień do tej komendy."));
         return true;
      }
      if (args.length != 0) {
         player.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Użycie: /give-sejf"));
         return true;
      }
      if (!this.ready) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>System sejfów nie jest gotowy."));
         return true;
      }
      if (player.getInventory().firstEmpty() < 0) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Brak miejsca w ekwipunku."));
         return true;
      }

      ItemStack item = new ItemStack(Material.IRON_BLOCK);
      ItemMeta meta = item.getItemMeta();
      if (meta == null) {
         throw new IllegalStateException("Blok żelaza nie udostępnia metadanych sejfu.");
      }
      meta.displayName(this.text("&#6D6D6D&lѕᴇᴊꜰ"));
      meta.lore(List.of(this.text("&8• &#A9A9A9ᴘᴏѕᴛᴀᴡ ᴀʙʏ ᴘᴏѕᴛᴀᴡɪᴄ")));
      meta.getPersistentDataContainer().set(this.safeItemKey, PersistentDataType.BYTE, (byte)1);
      if (!item.setItemMeta(meta)) {
         throw new IllegalStateException("Nie udało się ustawić metadanych przedmiotu sejfu.");
      }
      player.getInventory().addItem(item);
      player.sendMessage(LoginListener.text("&#2DFF00&l✔ <#5FFF3C>Otrzymano sejf. Trzymaj go w ręce, aby wybrać miejsce."));
      return true;
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onPlayerMove(PlayerMoveEvent event) {
      if (event.getTo() != null) {
         this.updatePreview(event.getPlayer());
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onHeldItemChange(PlayerItemHeldEvent event) {
      Bukkit.getScheduler().runTask(this.plugin, () -> {
         if (event.getPlayer().isOnline()) {
            this.updatePreview(event.getPlayer());
         }
      });
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onHandSwap(PlayerSwapHandItemsEvent event) {
      Bukkit.getScheduler().runTask(this.plugin, () -> {
         if (event.getPlayer().isOnline()) {
            this.updatePreview(event.getPlayer());
         }
      });
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onInventoryClick(InventoryClickEvent event) {
      if (event.getWhoClicked() instanceof Player player) {
         Bukkit.getScheduler().runTask(this.plugin, () -> {
            if (player.isOnline()) {
               this.updatePreview(player);
            }
         });
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onInventoryDrag(InventoryDragEvent event) {
      if (event.getWhoClicked() instanceof Player player) {
         Bukkit.getScheduler().runTask(this.plugin, () -> {
            if (player.isOnline()) {
               this.updatePreview(player);
            }
         });
      }
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onItemDrop(PlayerDropItemEvent event) {
      Bukkit.getScheduler().runTask(this.plugin, () -> {
         if (event.getPlayer().isOnline()) {
            this.updatePreview(event.getPlayer());
         }
      });
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onWorldChange(PlayerChangedWorldEvent event) {
      this.clearPreview(event.getPlayer());
      Bukkit.getScheduler().runTask(this.plugin, () -> {
         if (event.getPlayer().isOnline()) {
            this.updatePreview(event.getPlayer());
         }
      });
   }

   @EventHandler
   public void onPlayerQuit(PlayerQuitEvent event) {
      UUID uuid = event.getPlayer().getUniqueId();
      this.clearPreview(event.getPlayer());
      this.pendingPlacements.remove(uuid);
      this.openDialogs.remove(uuid);
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onInteract(PlayerInteractEvent event) {
      if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
         return;
      }
      if (event.getHand() == null) {
         return;
      }

      Player player = event.getPlayer();
      Block clicked = event.getClickedBlock();
      Safe clickedSafe = clicked == null ? null : this.findSafeAt(clicked.getLocation());
      if (clickedSafe != null && !clickedSafe.removed) {
         if (clickedSafe.animating) {
            event.setCancelled(true);
            return;
         }
         if (clickedSafe.open && this.isOpenWallBlock(clickedSafe, clicked.getLocation())) {
            event.setCancelled(true);
            this.closeSafe(player, clickedSafe);
            return;
         }
         if (!clickedSafe.open
            && (this.isCarpetBlock(clickedSafe, clicked.getLocation()) || this.isCenterFloorBlock(clickedSafe, clicked.getLocation()))) {
            event.setCancelled(true);
            this.openSafePasswordDialog(player, clickedSafe);
            return;
         }
      }

      if (!this.isSafeItem(this.itemInHand(player, event.getHand()))) {
         return;
      }
      event.setCancelled(true);
      this.updatePreview(player);
      Preview preview = this.previews.get(player.getUniqueId());
      if (preview == null || !preview.free) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie można postawić sejfu w tym miejscu. Czerwone szkło oznacza przeszkodę."));
         return;
      }
      if (this.hasSafeAt(preview.worldName, preview.x, preview.y, preview.z)) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>W tym miejscu jest już sejf."));
         return;
      }
      this.openPlacementPasswordDialog(player, new PendingPlacement(preview.worldName, preview.x, preview.y, preview.z, event.getHand()));
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onBlockBreak(BlockBreakEvent event) {
      Safe safe = this.findSafeAt(event.getBlock().getLocation());
      if (safe == null) {
         return;
      }
      event.setCancelled(true);
      event.setDropItems(false);
      if (safe.animating) {
         return;
      }
      if (this.isCarpetBlock(safe, event.getBlock().getLocation())) {
         return;
      }
      if (safe.open && !this.isOpenWallBlock(safe, event.getBlock().getLocation())) {
         return;
      }
      if (!safe.open && !this.isClosedIronBlock(safe, event.getBlock().getLocation())) {
         return;
      }

      int previousHits = safe.breakHits;
      safe.breakHits++;
      if (safe.breakHits < HITS_TO_BREAK) {
         if (!this.saveSafes()) {
            safe.breakHits = previousHits;
            event.getPlayer().sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać uszkodzeń sejfu."));
            return;
         }
         this.playSound(event.getBlock().getLocation().add(0.5, 0.5, 0.5), Sound.BLOCK_METAL_HIT, 0.8F, 0.9F);
         event.getPlayer().sendActionBar(this.text("&7Uszkodzenia sejfu: &f" + safe.breakHits + "&7/&f" + HITS_TO_BREAK));
         return;
      }

      safe.removed = true;
      if (!this.saveSafes()) {
         safe.removed = false;
         safe.breakHits = previousHits;
         event.getPlayer().sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się zniszczyć sejfu; zapis danych nie powiódł się."));
         return;
      }
      this.clearSafeStructure(safe);
      World world = event.getBlock().getWorld();
      this.playSound(event.getBlock().getLocation().add(0.5, 0.5, 0.5), Sound.BLOCK_ANVIL_BREAK, 1.0F, 0.8F);
      world.save();
      this.safes.remove(safe.id);
      if (!this.saveSafes()) {
         this.plugin.getLogger().severe("Usunięto sejf " + safe.id + " w świecie, ale nie udało się zapisać usunięcia z sejfy.yml.");
      }
      Location dropLocation = event.getBlock().getLocation().add(0.5, 0.5, 0.5);
      world.dropItemNaturally(dropLocation, new ItemStack(Material.IRON_INGOT, 64));
      world.dropItemNaturally(dropLocation, new ItemStack(Material.IRON_INGOT, 7));
      event.getPlayer().sendMessage(LoginListener.text("&#2DFF00&l✔ <#5FFF3C>Sejf został zniszczony."));
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void onBlockBreakRefresh(BlockBreakEvent event) {
      this.schedulePreviewRefresh(event.getBlock().getWorld());
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onCarpetDamage(BlockDamageEvent event) {
      Safe safe = this.findSafeAt(event.getBlock().getLocation());
      if (safe != null && this.isCarpetBlock(safe, event.getBlock().getLocation())) {
         event.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onBlockPlace(BlockPlaceEvent event) {
      if (this.isSafeRelatedPosition(event.getBlockPlaced().getLocation())) {
         event.setCancelled(true);
      }
      this.schedulePreviewRefresh(event.getBlockPlaced().getWorld());
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onBlockBurn(BlockBurnEvent event) {
      if (this.isSafeRelatedPosition(event.getBlock().getLocation())) {
         event.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onEntityChangeBlock(EntityChangeBlockEvent event) {
      if (this.isSafeRelatedPosition(event.getBlock().getLocation())) {
         event.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onBlockFlow(BlockFromToEvent event) {
      if (this.isSafeRelatedPosition(event.getToBlock().getLocation())) {
         event.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onBlockExplosion(BlockExplodeEvent event) {
      event.blockList().removeIf(block -> this.isSafeRelatedPosition(block.getLocation()));
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onEntityExplosion(EntityExplodeEvent event) {
      event.blockList().removeIf(block -> this.isSafeRelatedPosition(block.getLocation()));
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onPistonExtend(BlockPistonExtendEvent event) {
      if (event.getBlocks().stream().anyMatch(block -> this.isSafeRelatedPosition(block.getLocation())
         || this.isSafeRelatedPosition(block.getRelative(event.getDirection()).getLocation()))) {
         event.setCancelled(true);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onPistonRetract(BlockPistonRetractEvent event) {
      if (event.getBlocks().stream().anyMatch(block -> this.isSafeRelatedPosition(block.getLocation())
         || this.isSafeRelatedPosition(block.getRelative(event.getDirection()).getLocation()))) {
         event.setCancelled(true);
      }
   }

   @EventHandler
   public void onWorldLoad(WorldLoadEvent event) {
      Bukkit.getScheduler().runTask(this.plugin, () -> this.reconcileWorld(event.getWorld()));
   }

   private void updatePreview(Player player) {
      if (!this.ready || (!this.isSafeItem(player.getInventory().getItemInMainHand())
         && !this.isSafeItem(player.getInventory().getItemInOffHand()))) {
         this.clearPreview(player);
         return;
      }
      Block target = player.getTargetBlockExact(MAX_TARGET_DISTANCE);
      if (target == null || !target.getType().isSolid()) {
         this.clearPreview(player);
         return;
      }
      Block center = target.getRelative(BlockFace.UP);
      World world = center.getWorld();
      int x = center.getX();
      int y = center.getY();
      int z = center.getZ();
      boolean free = this.isPlacementAreaFree(world, x, y, z);
      Preview old = this.previews.get(player.getUniqueId());
      if (old != null && old.worldName.equals(world.getName()) && old.x == x && old.y == y && old.z == z && old.free == free) {
         return;
      }
      this.clearPreview(player);

      Material glass = free ? Material.LIME_STAINED_GLASS : Material.RED_STAINED_GLASS;
      BlockData glassData = glass.createBlockData();
      List<BlockPosition> positions = this.floorPositions(world.getName(), x, y, z);
      for (BlockPosition position : positions) {
         player.sendBlockChange(new Location(world, position.x, position.y, position.z), glassData);
      }
      this.previews.put(player.getUniqueId(), new Preview(world.getName(), x, y, z, free, positions));
   }

   private void schedulePreviewRefresh(World world) {
      Bukkit.getScheduler().runTask(this.plugin, () -> {
         for (Player player : world.getPlayers()) {
            this.updatePreview(player);
         }
      });
   }

   private void clearPreview(Player player) {
      Preview preview = this.previews.remove(player.getUniqueId());
      if (preview == null) {
         return;
      }
      World world = Bukkit.getWorld(preview.worldName);
      if (world == null) {
         return;
      }
      for (BlockPosition position : preview.positions) {
         Block block = world.getBlockAt(position.x, position.y, position.z);
         player.sendBlockChange(block.getLocation(), block.getBlockData());
      }
   }

   private boolean isPlacementAreaFree(World world, int x, int y, int z) {
      if (y < world.getMinHeight() || y + 1 >= world.getMaxHeight()) {
         return false;
      }
      for (BlockPosition position : this.floorPositions(world.getName(), x, y, z)) {
         Block block = world.getBlockAt(position.x, position.y, position.z);
         if (!block.getType().isAir() || this.isSafeRelatedPosition(block.getLocation())) {
            return false;
         }
      }
      Block carpet = world.getBlockAt(x, y + 1, z);
      return carpet.getType().isAir() && !this.isSafeRelatedPosition(carpet.getLocation());
   }

   private List<BlockPosition> floorPositions(String worldName, int x, int y, int z) {
      List<BlockPosition> positions = new ArrayList<>(9);
      for (int offsetX = -1; offsetX <= 1; offsetX++) {
         for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
            positions.add(new BlockPosition(worldName, x + offsetX, y, z + offsetZ));
         }
      }
      return positions;
   }

   private void openPlacementPasswordDialog(Player player, PendingPlacement pending) {
      if (!this.openDialogs.add(player.getUniqueId())) {
         return;
      }
      this.pendingPlacements.put(player.getUniqueId(), pending);
      TextDialogInput passwordInput = DialogInput.text("password", this.text("&7Ustaw hasło sejfu"))
         .width(300)
         .labelVisible(true)
         .maxLength(PASSWORD_MAX_LENGTH)
         .build();
      DialogBase base = DialogBase.builder(this.text("&#6D6D6D&lѕᴇᴊꜰ"))
         .externalTitle(this.text("MintCore &8• &fNowy sejf"))
         .body(List.of(DialogBody.plainMessage(this.text("&7Ustaw hasło, które będzie wymagane do otwarcia sejfu."), 300)))
         .inputs(List.of(passwordInput))
         .canCloseWithEscape(true)
         .pause(false)
         .afterAction(DialogBase.DialogAfterAction.CLOSE)
         .build();
      ClickCallback.Options options = ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(2)).build();
      ActionButton confirm = ActionButton.builder(this.text("&#55FF9B&lᴜѕᴛᴀᴡ ʜᴀѕʟᴏ"))
         .width(180)
         .action(DialogAction.customClick((response, audience) -> {
            this.openDialogs.remove(player.getUniqueId());
            if (audience instanceof Player target) {
               Bukkit.getScheduler().runTask(this.plugin, () -> this.finishPlacement(target, response));
            }
         }, options))
         .build();
      ActionButton cancel = ActionButton.builder(this.text("&7Anuluj"))
         .width(120)
         .action(DialogAction.customClick((response, audience) -> {
            this.openDialogs.remove(player.getUniqueId());
            this.pendingPlacements.remove(player.getUniqueId());
         }, options))
         .build();
      this.showDialog(player, Dialog.create(factory -> factory.empty().base(base).type(DialogType.confirmation(confirm, cancel))));
   }

   private void finishPlacement(Player player, DialogResponseView response) {
      UUID uuid = player.getUniqueId();
      PendingPlacement pending = this.pendingPlacements.remove(uuid);
      String password = response.getText("password");
      if (pending == null || password == null || password.isBlank()) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Hasło nie może być puste."));
         return;
      }
      if (password.length() > PASSWORD_MAX_LENGTH) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Hasło może mieć maksymalnie " + PASSWORD_MAX_LENGTH + " znaków."));
         return;
      }
      if (!this.isSafeItem(this.itemInHand(player, pending.hand))) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Musisz nadal trzymać sejf w tej samej ręce."));
         return;
      }
      World world = Bukkit.getWorld(pending.worldName);
      if (world == null || !this.isPlacementAreaFree(world, pending.x, pending.y, pending.z)) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Miejsce jest już zablokowane. Wybierz inne."));
         return;
      }
      if (this.hasSafeAt(pending.worldName, pending.x, pending.y, pending.z)) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>W tym miejscu jest już sejf."));
         return;
      }

      String id = UUID.randomUUID().toString();
      String salt = this.newSalt();
      Safe safe = new Safe(id, pending.worldName, pending.x, pending.y, pending.z, salt, this.passwordHash(salt, password), 0, false, null, false);
      this.safes.put(id, safe);
      if (!this.saveSafes()) {
         this.safes.remove(id);
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać sejfu."));
         return;
      }
      this.applySafeStructure(safe);
      World builtWorld = Bukkit.getWorld(safe.worldName);
      if (builtWorld != null) {
         builtWorld.save();
      }
      this.playSafeSound(safe, Sound.BLOCK_METAL_PLACE, 1.0F, 0.85F);
      this.consumeItem(player, pending.hand);
      this.clearPreview(player);
      player.sendMessage(LoginListener.text("&#2DFF00&l✔ <#5FFF3C>Postawiono sejf. Zapamiętaj ustawione hasło."));
   }

   private void openSafePasswordDialog(Player player, Safe safe) {
      if (!this.openDialogs.add(player.getUniqueId())) {
         return;
      }
      TextDialogInput passwordInput = DialogInput.text("password", this.text("&7Wpisz hasło"))
         .width(300)
         .labelVisible(true)
         .maxLength(PASSWORD_MAX_LENGTH)
         .build();
      DialogBase base = DialogBase.builder(this.text("&#6D6D6D&lѕᴇᴊꜰ"))
         .externalTitle(this.text("MintCore &8• &fOtwieranie sejfu"))
         .body(List.of(DialogBody.plainMessage(this.text("&7Wpisz hasło do sejfu."), 300)))
         .inputs(List.of(passwordInput))
         .canCloseWithEscape(true)
         .pause(false)
         .afterAction(DialogBase.DialogAfterAction.CLOSE)
         .build();
      ClickCallback.Options options = ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(2)).build();
      ActionButton confirm = ActionButton.builder(this.text("&#55FF9B&lᴏᴛᴡᴏʀᴢ"))
         .width(180)
         .action(DialogAction.customClick((response, audience) -> {
            this.openDialogs.remove(player.getUniqueId());
            if (audience instanceof Player target) {
               Bukkit.getScheduler().runTask(this.plugin, () -> this.checkSafePassword(target, safe.id, response));
            }
         }, options))
         .build();
      ActionButton cancel = ActionButton.builder(this.text("&7Anuluj"))
         .width(120)
         .action(DialogAction.customClick((response, audience) -> this.openDialogs.remove(player.getUniqueId()), options))
         .build();
      this.showDialog(player, Dialog.create(factory -> factory.empty().base(base).type(DialogType.confirmation(confirm, cancel))));
   }

   private void checkSafePassword(Player player, String safeId, DialogResponseView response) {
      Safe safe = this.safes.get(safeId);
      if (safe == null || safe.removed || safe.open) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Ten sejf nie jest już zamknięty."));
         return;
      }
      String password = response.getText("password");
      if (password == null || !this.passwordMatches(safe, password)) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nieprawidłowe hasło."));
         return;
      }
      Direction direction = this.findOpenDirection(player, safe);
      if (direction == null) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Brak wolnego miejsca obok sejfu, aby go otworzyć."));
         return;
      }
      safe.open = true;
      safe.openDirection = direction;
      if (!this.saveSafes()) {
         safe.open = false;
         safe.openDirection = null;
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać stanu sejfu."));
         return;
      }
      this.animateSafeStructure(safe, true);
      player.sendMessage(LoginListener.text("&#2DFF00&l✔ <#5FFF3C>Sejf został otwarty. Kliknij jego żelazny blok, aby go zamknąć."));
   }

   private void closeSafe(Player player, Safe safe) {
      if (!this.isFloorAreaFreeAfterOpen(safe)) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie można zamknąć sejfu: jego platforma jest zablokowana."));
         return;
      }
      safe.open = false;
      if (!this.saveSafes()) {
         safe.open = true;
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać stanu sejfu."));
         return;
      }
      this.animateSafeStructure(safe, false);
      player.sendMessage(LoginListener.text("&#2DFF00&l✔ <#5FFF3C>Sejf został zamknięty."));
   }

   private Direction findOpenDirection(Player player, Safe safe) {
      Direction preferred = Direction.fromVector(player.getLocation().getDirection());
      List<Direction> order = new ArrayList<>(List.of(preferred, preferred.opposite(), preferred.rotateLeft(), preferred.rotateRight()));
      for (Direction direction : order) {
         if (this.wallAreaFree(safe, direction)) {
            return direction;
         }
      }
      return null;
   }

   private boolean wallAreaFree(Safe safe, Direction direction) {
      World world = Bukkit.getWorld(safe.worldName);
      if (world == null) {
         return false;
      }
      for (BlockPosition position : this.wallPositions(safe, direction)) {
         if (position.y < world.getMinHeight() || position.y >= world.getMaxHeight()) {
            return false;
         }
         Block block = world.getBlockAt(position.x, position.y, position.z);
         if (!this.isSafeSpaceAvailable(block) || this.isSafeRelatedPosition(block.getLocation())) {
            return false;
         }
      }
      return true;
   }

   private boolean isSafeSpaceAvailable(Block block) {
      return block.getType().isAir() || (block.isPassable() && !block.isLiquid());
   }

   private boolean isFloorAreaFreeAfterOpen(Safe safe) {
      World world = Bukkit.getWorld(safe.worldName);
      if (world == null) {
         return false;
      }
      for (BlockPosition position : this.floorPositions(safe.worldName, safe.x, safe.y, safe.z)) {
         if (!this.isSafeSpaceAvailable(world.getBlockAt(position.x, position.y, position.z))) {
            return false;
         }
      }
      Block carpet = world.getBlockAt(safe.x, safe.y + 1, safe.z);
      return this.isSafeSpaceAvailable(carpet);
   }

   private void applySafeStructure(Safe safe) {
      World world = Bukkit.getWorld(safe.worldName);
      if (world == null || safe.removed) {
         return;
      }
      Block carpet = world.getBlockAt(safe.x, safe.y + 1, safe.z);
      if (safe.open) {
         for (BlockPosition position : this.floorPositions(safe.worldName, safe.x, safe.y, safe.z)) {
            world.getBlockAt(position.x, position.y, position.z).setType(Material.AIR, false);
         }
         carpet.setType(Material.AIR, false);
         for (BlockPosition position : this.wallPositions(safe, safe.openDirection)) {
            world.getBlockAt(position.x, position.y, position.z).setType(Material.IRON_BLOCK, false);
         }
      } else {
         if (safe.openDirection != null) {
            for (BlockPosition position : this.wallPositions(safe, safe.openDirection)) {
               world.getBlockAt(position.x, position.y, position.z).setType(Material.AIR, false);
            }
         }
         for (BlockPosition position : this.floorPositions(safe.worldName, safe.x, safe.y, safe.z)) {
            world.getBlockAt(position.x, position.y, position.z).setType(Material.IRON_BLOCK, false);
         }
         carpet.setType(Material.GRAY_CARPET, false);
      }
   }

   private void animateSafeStructure(Safe safe, boolean opening) {
      World world = Bukkit.getWorld(safe.worldName);
      if (world == null) {
         safe.animating = false;
         this.applySafeStructure(safe);
         return;
      }
      this.playSafeSound(
         safe,
         opening ? Sound.BLOCK_IRON_DOOR_OPEN : Sound.BLOCK_IRON_DOOR_CLOSE,
         0.9F,
         opening ? 0.8F : 0.75F
      );
      this.playSafeSound(
         safe,
         opening ? Sound.BLOCK_PISTON_EXTEND : Sound.BLOCK_PISTON_CONTRACT,
         0.55F,
         opening ? 0.7F : 0.8F
      );

      List<BlockPosition> floorPositions = this.floorPositions(safe.worldName, safe.x, safe.y, safe.z);
      List<BlockPosition> wallPositions = this.wallPositionsForFloor(safe, safe.openDirection);
      List<BlockPosition> from = opening ? floorPositions : wallPositions;
      List<BlockPosition> to = opening ? wallPositions : floorPositions;
      List<BlockData> blockData = from.stream()
         .map(position -> world.getBlockAt(position.x, position.y, position.z).getBlockData())
         .toList();
      List<BlockDisplay> displays = new ArrayList<>(from.size());
      Direction direction = safe.openDirection;
      safe.animating = true;

      try {
         for (BlockPosition position : from) {
            world.getBlockAt(position.x, position.y, position.z).setType(Material.AIR, false);
         }
         for (BlockPosition position : to) {
            Block target = world.getBlockAt(position.x, position.y, position.z);
            if (!target.getType().isAir()) {
               target.setType(Material.AIR, false);
            }
         }
         if (opening) {
            world.getBlockAt(safe.x, safe.y + 1, safe.z).setType(Material.AIR, false);
         }

         for (int index = 0; index < from.size(); index++) {
            BlockPosition source = from.get(index);
            BlockData data = blockData.get(index);
            float initialAngle = opening ? 0.0F : this.doorAngle(direction);
            Location spawnLocation = this.blockCenter(world, source);
            BlockDisplay display = world.spawn(spawnLocation, BlockDisplay.class, entity -> {
               entity.setBlock(data);
               entity.setTransformation(this.rotationTransformation(direction, initialAngle));
               entity.setInterpolationDuration(1);
               entity.setTeleportDuration(1);
               entity.setInvulnerable(true);
               entity.setPersistent(false);
               entity.setSilent(true);
               entity.setGravity(false);
               entity.setDisplayWidth(4.0F);
               entity.setDisplayHeight(4.0F);
            });
            displays.add(display);
         }

         Vector3f hinge = this.hingePoint(safe, direction);
         SafeAnimation animation = new SafeAnimation(displays, floorPositions, safe, direction, opening, hinge);
         this.animations.put(safe.id, animation);
         animation.animationTask = Bukkit.getScheduler().runTaskTimer(
            this.plugin,
            () -> this.advanceSafeAnimation(safe.id),
            1L,
            1L
         );
      } catch (RuntimeException exception) {
         this.animations.remove(safe.id);
         this.removeAnimationDisplays(displays);
         safe.animating = false;
         this.applySafeStructure(safe);
         if (!safe.open) {
            safe.openDirection = null;
         }
         world.save();
         if (!this.saveSafes()) {
            this.plugin.getLogger().severe("Nie udało się zapisać końcowego stanu sejfu " + safe.id + " po błędzie animacji.");
         }
         this.plugin.getLogger().log(java.util.logging.Level.SEVERE, "Animacja sejfu " + safe.id + " nie powiodła się.", exception);
      }
   }

   private Transformation rotationTransformation(Direction direction, float angle) {
      Quaternionf rotation = this.rotation(direction, angle);
      Vector3f modelCenter = new Vector3f(0.5F, 0.5F, 0.5F);
      rotation.transform(modelCenter);
      return new Transformation(
         new Vector3f(-modelCenter.x, -modelCenter.y, -modelCenter.z),
         rotation,
         new Vector3f(1.0F, 1.0F, 1.0F),
         new Quaternionf()
      );
   }

   private Quaternionf rotation(Direction direction, float angle) {
      return direction.dx != 0
         ? new Quaternionf().rotationZ(angle)
         : new Quaternionf().rotationX(angle);
   }

   private Vector3f hingePoint(Safe safe, Direction direction) {
      return new Vector3f(
         safe.x + 0.5F + direction.dx * 2.0F,
         safe.y + 0.5F,
         safe.z + 0.5F + direction.dz * 2.0F
      );
   }

   private Location blockCenter(World world, BlockPosition position) {
      return new Location(world, position.x + 0.5, position.y + 0.5, position.z + 0.5);
   }

   private float doorAngle(Direction direction) {
      int sign = direction.dx != 0 ? -direction.dx : direction.dz;
      return sign * (float)(Math.PI / 2.0);
   }

   private void advanceSafeAnimation(String safeId) {
      SafeAnimation animation = this.animations.get(safeId);
      if (animation == null) {
         return;
      }
      try {
         animation.elapsedTicks++;
         if (animation.elapsedTicks == 10 || animation.elapsedTicks == 30) {
            this.playSafeSound(
               animation.safe,
               animation.opening ? Sound.BLOCK_WOODEN_DOOR_OPEN : Sound.BLOCK_WOODEN_DOOR_CLOSE,
               0.65F,
               animation.elapsedTicks == 10 ? 0.55F : 0.65F
            );
         }
         float progress = Math.min(1.0F, (float)animation.elapsedTicks / SAFE_ANIMATION_TICKS);
         float easedProgress = progress * progress * (3.0F - 2.0F * progress);
         float rotationProgress = animation.opening ? easedProgress : 1.0F - easedProgress;
         float angle = this.doorAngle(animation.direction) * rotationProgress;
         Quaternionf rotation = this.rotation(animation.direction, angle);
         for (int index = 0; index < animation.displays.size(); index++) {
            BlockDisplay display = animation.displays.get(index);
            if (display.isValid()) {
               BlockPosition floor = animation.floorPositions.get(index);
               Vector3f offsetFromHinge = new Vector3f(
                  floor.x + 0.5F - animation.hinge.x,
                  floor.y + 0.5F - animation.hinge.y,
                  floor.z + 0.5F - animation.hinge.z
               );
               rotation.transform(offsetFromHinge);
               Location target = new Location(
                  display.getWorld(),
                  animation.hinge.x + offsetFromHinge.x,
                  animation.hinge.y + offsetFromHinge.y,
                  animation.hinge.z + offsetFromHinge.z
               );
               display.teleport(target);
               display.setTransformation(this.rotationTransformation(animation.direction, angle));
            }
         }
         if (animation.elapsedTicks >= SAFE_ANIMATION_TICKS) {
            this.finishSafeAnimation(safeId);
         }
      } catch (RuntimeException exception) {
         this.plugin.getLogger().log(java.util.logging.Level.SEVERE, "Nie udało się odtworzyć klatki animacji sejfu " + safeId + ".", exception);
         this.finishSafeAnimation(safeId);
      }
   }

   private void finishSafeAnimation(String safeId) {
      SafeAnimation animation = this.animations.remove(safeId);
      if (animation == null) {
         return;
      }
      if (animation.animationTask != null) {
         animation.animationTask.cancel();
      }
      this.removeAnimationDisplays(animation.displays);

      Safe safe = this.safes.get(safeId);
      if (safe == null || safe.removed) {
         return;
      }
      safe.animating = false;
      this.applySafeStructure(safe);
      if (!safe.open) {
         safe.openDirection = null;
      }
      World world = Bukkit.getWorld(safe.worldName);
      if (world != null) {
         world.save();
      }
      this.playSafeSound(safe, Sound.BLOCK_METAL_HIT, 0.65F, safe.open ? 0.75F : 0.65F);
      if (!this.saveSafes()) {
         this.plugin.getLogger().severe("Nie udało się zapisać końcowego stanu animacji sejfu " + safe.id + ".");
      }
   }

   private void removeAnimationDisplays(List<BlockDisplay> displays) {
      for (BlockDisplay display : displays) {
         if (display.isValid()) {
            display.remove();
         }
      }
   }

   private void playSafeSound(Safe safe, Sound sound, float volume, float pitch) {
      World world = Bukkit.getWorld(safe.worldName);
      if (world != null) {
         Location location = new Location(world, safe.x + 0.5, safe.y + 0.5, safe.z + 0.5);
         this.playSound(location, sound, volume, pitch);
      }
   }

   private void playSound(Location location, Sound sound, float volume, float pitch) {
      location.getWorld().playSound(location, sound, volume, pitch);
   }

   private void clearSafeStructure(Safe safe) {
      World world = Bukkit.getWorld(safe.worldName);
      if (world == null) {
         return;
      }
      for (BlockPosition position : this.floorPositions(safe.worldName, safe.x, safe.y, safe.z)) {
         world.getBlockAt(position.x, position.y, position.z).setType(Material.AIR, false);
      }
      world.getBlockAt(safe.x, safe.y + 1, safe.z).setType(Material.AIR, false);
      if (safe.openDirection != null) {
         for (BlockPosition position : this.wallPositions(safe, safe.openDirection)) {
            world.getBlockAt(position.x, position.y, position.z).setType(Material.AIR, false);
         }
      }
   }

   private List<BlockPosition> wallPositions(Safe safe, Direction direction) {
      List<BlockPosition> positions = new ArrayList<>(9);
      if (direction.dx != 0) {
         int wallX = safe.x + direction.dx * 2;
         for (int height = 0; height < 3; height++) {
            for (int width = -1; width <= 1; width++) {
               positions.add(new BlockPosition(safe.worldName, wallX, safe.y + 1 + height, safe.z + width));
            }
         }
      } else {
         int wallZ = safe.z + direction.dz * 2;
         for (int height = 0; height < 3; height++) {
            for (int width = -1; width <= 1; width++) {
               positions.add(new BlockPosition(safe.worldName, safe.x + width, safe.y + 1 + height, wallZ));
            }
         }
      }
      return positions;
   }

   private List<BlockPosition> wallPositionsForFloor(Safe safe, Direction direction) {
      List<BlockPosition> positions = new ArrayList<>(9);
      for (BlockPosition floor : this.floorPositions(safe.worldName, safe.x, safe.y, safe.z)) {
         int offset = direction.dx != 0 ? floor.x - safe.x : floor.z - safe.z;
         int directionSign = direction.dx != 0 ? direction.dx : direction.dz;
         int level = 1 - directionSign * offset;
         int x = direction.dx != 0 ? safe.x + direction.dx * 2 : floor.x;
         int z = direction.dz != 0 ? safe.z + direction.dz * 2 : floor.z;
         positions.add(new BlockPosition(safe.worldName, x, safe.y + 1 + level, z));
      }
      return positions;
   }

   private Safe findSafeAt(Location location) {
      if (location.getWorld() == null) {
         return null;
      }
      for (Safe safe : this.safes.values()) {
         if (!safe.worldName.equals(location.getWorld().getName()) || safe.removed) {
            continue;
         }
         if (!safe.open && (this.isClosedIronBlock(safe, location) || this.isCarpetBlock(safe, location))) {
            return safe;
         }
         if ((safe.open || safe.animating)
            && (this.isOpenWallBlock(safe, location) || this.isFloorPosition(safe, location) || this.isCarpetBlock(safe, location))) {
            return safe;
         }
      }
      return null;
   }

   private boolean isSafeRelatedPosition(Location location) {
      if (location.getWorld() == null) {
         return false;
      }
      for (Safe safe : this.safes.values()) {
         if (safe.removed || !safe.worldName.equals(location.getWorld().getName())) {
            continue;
         }
         if (this.isClosedIronBlock(safe, location) || this.isCarpetBlock(safe, location) || this.isFloorPosition(safe, location)
            || ((safe.open || safe.animating) && this.isOpenWallBlock(safe, location))) {
            return true;
         }
      }
      return false;
   }

   private boolean isClosedIronBlock(Safe safe, Location location) {
      return location.getBlockY() == safe.y
         && Math.abs(location.getBlockX() - safe.x) <= 1
         && Math.abs(location.getBlockZ() - safe.z) <= 1;
   }

   private boolean isCarpetBlock(Safe safe, Location location) {
      return location.getBlockX() == safe.x && location.getBlockY() == safe.y + 1 && location.getBlockZ() == safe.z;
   }

   private boolean isCenterFloorBlock(Safe safe, Location location) {
      return location.getBlockX() == safe.x && location.getBlockY() == safe.y && location.getBlockZ() == safe.z;
   }

   private boolean isFloorPosition(Safe safe, Location location) {
      return location.getBlockY() == safe.y
         && Math.abs(location.getBlockX() - safe.x) <= 1
         && Math.abs(location.getBlockZ() - safe.z) <= 1;
   }

   private boolean isOpenWallBlock(Safe safe, Location location) {
      if (safe.openDirection == null) {
         return false;
      }
      return this.wallPositions(safe, safe.openDirection).stream()
         .anyMatch(position -> position.x == location.getBlockX() && position.y == location.getBlockY() && position.z == location.getBlockZ());
   }

   private boolean hasSafeAt(String worldName, int x, int y, int z) {
      return this.safes.values().stream().anyMatch(safe -> !safe.removed && safe.worldName.equals(worldName)
         && safe.x == x && safe.y == y && safe.z == z);
   }

   private void loadSafes() {
      ConfigurationSection section = this.data.getConfigurationSection("safes");
      if (section == null) {
         return;
      }
      for (String id : section.getKeys(false)) {
         ConfigurationSection safeData = section.getConfigurationSection(id);
         if (safeData == null) {
            this.plugin.getLogger().warning("Pominięto nieprawidłowy wpis sejfu " + id + ".");
            continue;
         }
         String worldName = safeData.getString("world", "");
         String salt = safeData.getString("salt", "");
         String passwordHash = safeData.getString("password-hash", "");
         int x = safeData.getInt("x");
         int y = safeData.getInt("y");
         int z = safeData.getInt("z");
         Direction direction = Direction.parse(safeData.getString("open-direction"));
         if (!id.matches("[0-9a-fA-F-]{36}")
            || !worldName.matches("[A-Za-z0-9_-]+")
            || Math.abs((long)x) > 29_999_984L
            || Math.abs((long)z) > 29_999_984L
            || Math.abs((long)y) > 4096L
            || salt.isBlank()
            || passwordHash.isBlank()) {
            this.plugin.getLogger().warning("Pominięto nieprawidłowe dane sejfu " + id + ".");
            continue;
         }
         boolean open = safeData.getBoolean("open");
         if (open && direction == null) {
            this.plugin.getLogger().warning("Pominięto otwarty sejf " + id + " z nieprawidłowym kierunkiem.");
            continue;
         }
         Safe safe = new Safe(
            id,
            worldName,
            x,
            y,
            z,
            salt,
            passwordHash,
            Math.max(0, safeData.getInt("break-hits")),
            open,
            direction,
            safeData.getBoolean("removed")
         );
         this.safes.put(id, safe);
         if (safe.removed) {
            World world = Bukkit.getWorld(safe.worldName);
            if (world != null) {
               this.clearSafeStructure(safe);
               world.save();
               this.safes.remove(id);
            }
         }
      }
      if (!this.saveSafes()) {
         this.plugin.getLogger().severe("Nie udało się zapisać migracji danych sejfów.");
      }
   }

   private void reconcileWorld(World world) {
      if (!this.ready) {
         return;
      }
      boolean removedAny = false;
      for (Safe safe : new ArrayList<>(this.safes.values())) {
         if (!safe.worldName.equals(world.getName())) {
            continue;
         }
         if (safe.removed) {
            this.clearSafeStructure(safe);
            this.safes.remove(safe.id);
            removedAny = true;
         } else {
            this.applySafeStructure(safe);
         }
      }
      if (removedAny) {
         world.save();
         this.saveSafes();
      }
   }

   private boolean saveSafes() {
      YamlConfiguration output = new YamlConfiguration();
      for (Safe safe : this.safes.values()) {
         String path = "safes." + safe.id;
         output.set(path + ".world", safe.worldName);
         output.set(path + ".x", safe.x);
         output.set(path + ".y", safe.y);
         output.set(path + ".z", safe.z);
         output.set(path + ".salt", safe.salt);
         output.set(path + ".password-hash", safe.passwordHash);
         output.set(path + ".break-hits", safe.breakHits);
         output.set(path + ".open", safe.open);
         output.set(path + ".open-direction", safe.openDirection == null ? null : safe.openDirection.name());
         output.set(path + ".removed", safe.removed);
      }
      Path file = this.dataFile.toPath();
      Path temporaryFile = file.resolveSibling(this.dataFile.getName() + ".tmp");
      try {
         Files.createDirectories(file.getParent());
         output.save(temporaryFile.toFile());
         try {
            Files.move(temporaryFile, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
         } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temporaryFile, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
         }
         this.data = output;
         return true;
      } catch (IOException exception) {
         this.plugin.getLogger().log(java.util.logging.Level.SEVERE, "Nie można zapisać danych sejfów.", exception);
         return false;
      }
   }

   private String newSalt() {
      byte[] salt = new byte[16];
      this.secureRandom.nextBytes(salt);
      return Base64.getEncoder().encodeToString(salt);
   }

   private String passwordHash(String salt, String password) {
      try {
         MessageDigest digest = MessageDigest.getInstance("SHA-256");
         digest.update(salt.getBytes(StandardCharsets.UTF_8));
         digest.update((byte)0);
         return Base64.getEncoder().encodeToString(digest.digest(password.getBytes(StandardCharsets.UTF_8)));
      } catch (NoSuchAlgorithmException exception) {
         throw new IllegalStateException("SHA-256 nie jest dostępny dla haseł sejfów.", exception);
      }
   }

   private boolean passwordMatches(Safe safe, String password) {
      byte[] expected = safe.passwordHash.getBytes(StandardCharsets.US_ASCII);
      byte[] actual = this.passwordHash(safe.salt, password).getBytes(StandardCharsets.US_ASCII);
      return MessageDigest.isEqual(expected, actual);
   }

   private boolean isSafeItem(ItemStack item) {
      return item != null
         && item.getType() == Material.IRON_BLOCK
         && item.hasItemMeta()
         && item.getItemMeta().getPersistentDataContainer().has(this.safeItemKey, PersistentDataType.BYTE);
   }

   private ItemStack itemInHand(Player player, EquipmentSlot hand) {
      return hand == EquipmentSlot.OFF_HAND ? player.getInventory().getItemInOffHand() : player.getInventory().getItemInMainHand();
   }

   private void consumeItem(Player player, EquipmentSlot hand) {
      ItemStack item = this.itemInHand(player, hand);
      if (item.getAmount() > 1) {
         item.setAmount(item.getAmount() - 1);
      } else if (hand == EquipmentSlot.OFF_HAND) {
         player.getInventory().setItemInOffHand(null);
      } else {
         player.getInventory().setItemInMainHand(null);
      }
   }

   private void showDialog(Player player, Dialog dialog) {
      player.showDialog(dialog);
      UUID uuid = player.getUniqueId();
      Bukkit.getScheduler().runTaskLater(this.plugin, () -> this.openDialogs.remove(uuid), DIALOG_TIMEOUT_TICKS);
   }

   private Component text(String text) {
      return LoginListener.text(text).decoration(TextDecoration.ITALIC, false);
   }

   private record BlockPosition(String worldName, int x, int y, int z) {
   }

   private record Preview(String worldName, int x, int y, int z, boolean free, List<BlockPosition> positions) {
   }

   private record PendingPlacement(String worldName, int x, int y, int z, EquipmentSlot hand) {
   }

   private static final class SafeAnimation {
      private final List<BlockDisplay> displays;
      private final List<BlockPosition> floorPositions;
      private final Vector3f hinge;
      private final Direction direction;
      private final boolean opening;
      private final Safe safe;
      private int elapsedTicks;
      private org.bukkit.scheduler.BukkitTask animationTask;

      private SafeAnimation(
         List<BlockDisplay> displays,
         List<BlockPosition> floorPositions,
         Safe safe,
         Direction direction,
         boolean opening,
         Vector3f hinge
      ) {
         this.displays = displays;
         this.floorPositions = floorPositions;
         this.safe = safe;
         this.direction = direction;
         this.opening = opening;
         this.hinge = hinge;
      }
   }

   private record Direction(int dx, int dz) {
      private Direction opposite() {
         return new Direction(-this.dx, -this.dz);
      }

      private Direction rotateLeft() {
         return new Direction(-this.dz, this.dx);
      }

      private Direction rotateRight() {
         return new Direction(this.dz, -this.dx);
      }

      private static Direction fromVector(Vector vector) {
         if (Math.abs(vector.getX()) > Math.abs(vector.getZ())) {
            return new Direction(vector.getX() >= 0.0 ? 1 : -1, 0);
         }
         return new Direction(0, vector.getZ() >= 0.0 ? 1 : -1);
      }

      private String name() {
         if (this.dx > 0) {
            return "EAST";
         }
         if (this.dx < 0) {
            return "WEST";
         }
         return this.dz > 0 ? "SOUTH" : "NORTH";
      }

      private static Direction parse(String name) {
         if (name == null) {
            return null;
         }
         return switch (name.toUpperCase(Locale.ROOT)) {
            case "EAST" -> new Direction(1, 0);
            case "WEST" -> new Direction(-1, 0);
            case "SOUTH" -> new Direction(0, 1);
            case "NORTH" -> new Direction(0, -1);
            default -> null;
         };
      }
   }

   private static final class Safe {
      private final String id;
      private final String worldName;
      private final int x;
      private final int y;
      private final int z;
      private final String salt;
      private final String passwordHash;
      private int breakHits;
      private boolean open;
      private Direction openDirection;
      private boolean removed;
      private boolean animating;

      private Safe(
         String id,
         String worldName,
         int x,
         int y,
         int z,
         String salt,
         String passwordHash,
         int breakHits,
         boolean open,
         Direction openDirection,
         boolean removed
      ) {
         this.id = id;
         this.worldName = worldName;
         this.x = x;
         this.y = y;
         this.z = z;
         this.salt = salt;
         this.passwordHash = passwordHash;
         this.breakHits = breakHits;
         this.open = open;
         this.openDirection = openDirection;
         this.removed = removed;
      }
   }
}
