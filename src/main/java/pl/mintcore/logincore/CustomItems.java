package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.Map.Entry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

public final class CustomItems implements Listener {
   private final LoginCore plugin;
   private final NamespacedKey itemKey;
   private final SecureRandom random = new SecureRandom();
   private final Map<UUID, EnumMap<CustomItems.ItemType, Long>> cooldowns = new HashMap<>();
   private final Map<UUID, CustomItems.Pursuit> pursuits = new HashMap<>();
   private final Map<UUID, Long> lastDamageTicks = new HashMap<>();
   private long currentTick;
   private BukkitTask pursuitTask;
   private BukkitTask actionBarTask;

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP2"},
      justification = "The listener uses its owning Bukkit plugin service."
   )
   public CustomItems(LoginCore plugin) {
      this.plugin = plugin;
      this.itemKey = new NamespacedKey(plugin, "custom_item");
   }

   public void start() {
      this.actionBarTask = Bukkit.getScheduler().runTaskTimer(this.plugin, this::updateActionBars, 0L, 20L);
      this.pursuitTask = Bukkit.getScheduler().runTaskTimer(this.plugin, this::tickPursuits, 1L, 1L);
   }

   public void shutdown() {
      if (this.actionBarTask != null) {
         this.actionBarTask.cancel();
      }

      if (this.pursuitTask != null) {
         this.pursuitTask.cancel();
      }

      this.pursuits.values().forEach(pursuit -> pursuit.chicken().remove());
      this.pursuits.clear();
      this.cooldowns.clear();
      this.lastDamageTicks.clear();
   }

   public void openGui(Player player) {
      int size = this.plugin.getConfig().getInt("custom-items.gui.size", 54);
      if (size < 9 || size > 54 || size % 9 != 0) {
         this.plugin.getLogger().warning("custom-items.gui.size musi wynosić od 9 do 54 i być wielokrotnością 9; używam 54.");
         size = 54;
      }

      String title = this.plugin.getConfig().getString("custom-items.gui.title");
      if (title == null || title.isBlank()) {
         title = "&#9863E7&lᴄ&#A16DDA&lᴜ&#AA77CE&lѕ&#B381C1&lᴛ&#BC8BB4&lᴏ&#C595A8&lᴍ &#D8A88F&lɪ&#E1B282&lᴛ&#EABC75&lᴇ&#F3C669&lᴍ&#FCD05C&lʏ";
      }

      Inventory inventory = Bukkit.createInventory(null, size, LoginListener.text(title));

      for (CustomItems.ItemType type : CustomItems.ItemType.values()) {
         String path = "custom-items.items." + type.configPath;
         int slot = this.plugin.getConfig().getInt(path + ".slot", type.defaultSlot);
         if (slot >= 0 && slot < size) {
            inventory.setItem(slot, this.createItem(type));
         } else {
            this.plugin.getLogger().warning(path + ".slot jest poza rozmiarem GUI; pomijam item.");
         }
      }

      player.openInventory(inventory);
   }

   public boolean giveItem(Player player, String requestedName) {
      CustomItems.ItemType type = this.findItemType(requestedName);
      if (type == null) {
         return false;
      } else {
         int slot = player.getInventory().firstEmpty();
         if (slot < 0) {
            return false;
         } else {
            player.getInventory().setItem(slot, this.createItem(type));
            return true;
         }
      }
   }

   public List<String> getItemNames() {
      return Arrays.stream(CustomItems.ItemType.values()).map(type -> type.commandName).toList();
   }

   @EventHandler(
      priority = EventPriority.HIGH,
      ignoreCancelled = true
   )
   public void onPlayerHit(EntityDamageByEntityEvent event) {
      if (event.getDamager() instanceof Player attacker && event.getEntity() instanceof Player target) {
         CustomItems.ItemType type = this.itemType(attacker.getInventory().getItemInMainHand());
         if (type != null && !this.isCoolingDown(attacker, type)) {
            if (!this.plugin.getProtection().isProtected(target)) {
               if (type == CustomItems.ItemType.TELEPORT_SWORD) {
                  Location destination = this.randomSafeLocation(target.getLocation(), 5, 5);
                  if (destination != null && target.teleport(destination)) {
                     this.startCooldown(attacker, type);
                  }
               } else {
                  this.spawnPursuitChickens(target);
                  this.startCooldown(attacker, type);
               }
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGH,
      ignoreCancelled = true
   )
   public void onPlayerInteract(PlayerInteractEntityEvent event) {
      if (event.getHand() == EquipmentSlot.HAND && event.getRightClicked() instanceof Player target) {
         Player var5 = event.getPlayer();
         CustomItems.ItemType type = this.itemType(var5.getInventory().getItemInMainHand());
         if (type == CustomItems.ItemType.CHICKEN_FEATHER && !this.isCoolingDown(var5, type)) {
            if (!this.plugin.getProtection().isProtected(target)) {
               this.spawnPursuitChickens(target);
               this.startCooldown(var5, type);
            }
         }
      }
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent event) {
      UUID uuid = event.getPlayer().getUniqueId();
      this.cooldowns.remove(uuid);
      this.lastDamageTicks.remove(uuid);
      Iterator<Entry<UUID, CustomItems.Pursuit>> iterator = this.pursuits.entrySet().iterator();

      while (iterator.hasNext()) {
         CustomItems.Pursuit pursuit = iterator.next().getValue();
         if (pursuit.target().equals(uuid)) {
            pursuit.chicken().remove();
            iterator.remove();
         }
      }
   }

   private ItemStack createItem(CustomItems.ItemType type) {
      String path = "custom-items.items." + type.configPath;
      String materialName = this.plugin.getConfig().getString(path + ".material", type.defaultMaterial.name());
      Material material = materialName == null ? null : Material.matchMaterial(materialName);
      if (material == null || !material.isItem()) {
         this.plugin.getLogger().warning("Nieprawidłowy materiał " + materialName + " w " + path + ".material; używam " + type.defaultMaterial + ".");
         material = type.defaultMaterial;
      }

      ItemStack item = new ItemStack(material);
      ItemMeta meta = item.getItemMeta();
      if (meta != null) {
         String name = Objects.requireNonNullElse(this.plugin.getConfig().getString(path + ".name"), type.defaultName);
         meta.displayName(LoginListener.text(name).decoration(TextDecoration.ITALIC, false));
         List<String> lore = this.plugin.getConfig().getStringList(path + ".lore");
         if (lore.isEmpty()) {
            lore = type.defaultLore;
         }

         meta.lore(lore.stream().map(LoginListener::text).map(line -> line.decoration(TextDecoration.ITALIC, false)).toList());
         meta.getPersistentDataContainer().set(this.itemKey, PersistentDataType.STRING, type.configPath);
         if (!item.setItemMeta(meta)) {
            throw new IllegalStateException("Nie można ustawić metadanych custom itemu " + path);
         }
      }

      return item;
   }

   private CustomItems.ItemType itemType(ItemStack item) {
      if (item != null && item.hasItemMeta()) {
         String id = (String)item.getItemMeta().getPersistentDataContainer().get(this.itemKey, PersistentDataType.STRING);

         for (CustomItems.ItemType type : CustomItems.ItemType.values()) {
            if (type.configPath.equals(id)) {
               return type;
            }
         }

         return null;
      } else {
         return null;
      }
   }

   private CustomItems.ItemType findItemType(String requestedName) {
      for (CustomItems.ItemType type : CustomItems.ItemType.values()) {
         if (type.commandName.equalsIgnoreCase(requestedName)) {
            return type;
         }
      }

      return null;
   }

   private boolean isCoolingDown(Player player, CustomItems.ItemType type) {
      return this.cooldowns.getOrDefault(player.getUniqueId(), new EnumMap<>(CustomItems.ItemType.class)).getOrDefault(type, 0L) > System.currentTimeMillis();
   }

   private void startCooldown(Player player, CustomItems.ItemType type) {
      String path = "custom-items.items." + type.configPath;
      long defaultSeconds = type == CustomItems.ItemType.TELEPORT_SWORD ? 60L : 120L;
      long seconds = Math.max(1L, Math.min(3153600000L, this.plugin.getConfig().getLong(path + ".cooldown-seconds", defaultSeconds)));
      this.cooldowns
         .computeIfAbsent(player.getUniqueId(), ignored -> new EnumMap<>(CustomItems.ItemType.class))
         .put(type, System.currentTimeMillis() + seconds * 1000L);
   }

   private void updateActionBars() {
      long now = System.currentTimeMillis();
      Iterator<Entry<UUID, EnumMap<CustomItems.ItemType, Long>>> players = this.cooldowns.entrySet().iterator();

      while (players.hasNext()) {
         Entry<UUID, EnumMap<CustomItems.ItemType, Long>> entry = players.next();
         Player player = Bukkit.getPlayer(entry.getKey());
         if (player != null && player.isOnline()) {
            entry.getValue().entrySet().removeIf(cooldown -> cooldown.getValue() <= now);
            if (entry.getValue().isEmpty()) {
               player.sendActionBar(Component.empty());
               players.remove();
            } else {
               List<String> activeCooldowns = new ArrayList<>();

               for (CustomItems.ItemType type : CustomItems.ItemType.values()) {
                  Long expiry = entry.getValue().get(type);
                  if (expiry != null) {
                     String path = "custom-items.items." + type.configPath;
                     String name = Objects.requireNonNullElse(this.plugin.getConfig().getString(path + ".name"), "&fCustom item");
                     long remaining = Math.max(1L, (expiry - now + 999L) / 1000L);
                     activeCooldowns.add(name + " &f" + remaining + "s");
                  }
               }

               player.sendActionBar(LoginListener.text(String.join(" &8|  ", activeCooldowns)));
            }
         } else {
            players.remove();
         }
      }
   }

   private Location randomSafeLocation(Location origin, int horizontalRange, int verticalRange) {
      if (origin.getWorld() == null) {
         return null;
      } else {
         for (int attempt = 0; attempt < 60; attempt++) {
            int x = this.random.nextInt(-horizontalRange, horizontalRange + 1);
            int y = this.random.nextInt(-verticalRange, verticalRange + 1);
            int z = this.random.nextInt(-horizontalRange, horizontalRange + 1);
            Location candidate = new Location(
               origin.getWorld(), origin.getBlockX() + x + 0.5, origin.getBlockY() + y, origin.getBlockZ() + z + 0.5, origin.getYaw(), origin.getPitch()
            );
            if (this.isSafeFeetLocation(candidate)) {
               return candidate;
            }
         }

         return null;
      }
   }

   private boolean isSafeFeetLocation(Location location) {
      if (location.getWorld() != null && location.getWorld().getWorldBorder().isInside(location)) {
         Block feet = location.getBlock();
         Block head = feet.getRelative(0, 1, 0);
         Block floor = feet.getRelative(0, -1, 0);
         return feet.isPassable() && head.isPassable() && floor.getType().isSolid();
      } else {
         return false;
      }
   }

   private void spawnPursuitChickens(Player target) {
      for (int index = 0; index < 3; index++) {
         Location spawn = this.randomSafeLocation(target.getLocation(), 6, 2);
         if (spawn == null) {
            spawn = target.getLocation();
         }

         Chicken chicken = (Chicken)target.getWorld().spawn(spawn, Chicken.class);
         chicken.setAdult();
         chicken.setAware(true);
         String name = this.plugin.getConfig().getString("custom-items.items.chicken-feather.chicken-name", "&#EBFAEE&lɢᴏʟąʙ");
         chicken.customName(LoginListener.text(name));
         chicken.setCustomNameVisible(true);
         AttributeInstance scale = chicken.getAttribute(Attribute.SCALE);
         if (scale == null) {
            chicken.remove();
            this.plugin.getLogger().severe("Kurczak nie udostępnia atrybutu skali; sprawdź używaną wersję Paper.");
         } else {
            scale.setBaseValue(1.5);
            chicken.setTarget(target);
            long durationSeconds = Math.max(
               1L, Math.min(3153600000L, this.plugin.getConfig().getLong("custom-items.items.chicken-feather.duration-seconds", 60L))
            );
            long durationTicks = durationSeconds * 20L;
            this.pursuits.put(chicken.getUniqueId(), new CustomItems.Pursuit(chicken, target.getUniqueId(), this.currentTick + durationTicks));
         }
      }
   }

   private void tickPursuits() {
      this.currentTick++;
      Iterator<Entry<UUID, CustomItems.Pursuit>> iterator = this.pursuits.entrySet().iterator();

      while (iterator.hasNext()) {
         CustomItems.Pursuit pursuit = iterator.next().getValue();
         Chicken chicken = pursuit.chicken();
         Player target = Bukkit.getPlayer(pursuit.target());
         if (!chicken.isValid() || target == null || !target.isOnline() || target.isDead() || pursuit.expiresAtTick() <= this.currentTick) {
            chicken.remove();
            iterator.remove();
         } else if (chicken.getWorld() != target.getWorld() && !chicken.teleport(target.getLocation())) {
            chicken.remove();
            iterator.remove();
         } else {
            Vector direction = target.getLocation().toVector().subtract(chicken.getLocation().toVector());
            if (direction.lengthSquared() > 0.25) {
               Vector velocity = direction.normalize().multiply(0.28);
               velocity.setY(Math.max(-0.08, Math.min(0.18, velocity.getY())));
               chicken.setVelocity(velocity);
            }

            if (chicken.getBoundingBox().overlaps(target.getBoundingBox())
               && !this.plugin.getProtection().isProtected(target)
               && this.currentTick - this.lastDamageTicks.getOrDefault(target.getUniqueId(), -20L) >= 20L) {
               double damage = this.hasFullNetheriteArmor(target) ? 4.0 : 6.0;
               target.damage(damage, chicken);
               this.lastDamageTicks.put(target.getUniqueId(), this.currentTick);
            }
         }
      }
   }

   private boolean hasFullNetheriteArmor(Player player) {
      ItemStack[] armor = player.getInventory().getArmorContents();
      return armor != null && armor.length >= 4
         ? armor[0] != null
            && armor[0].getType() == Material.NETHERITE_BOOTS
            && armor[1] != null
            && armor[1].getType() == Material.NETHERITE_LEGGINGS
            && armor[2] != null
            && armor[2].getType() == Material.NETHERITE_CHESTPLATE
            && armor[3] != null
            && armor[3].getType() == Material.NETHERITE_HELMET
         : false;
   }

   private static enum ItemType {
      TELEPORT_SWORD(
         "teleport-sword",
         "miecztp",
         20,
         Material.NETHERITE_SWORD,
         "&#A96FFF&lᴍɪᴇᴄᴢ ᴛᴇʟᴇᴘᴏʀᴛᴀᴄᴊɪ",
         List.of("&7", "&8• &7Po uderzeniu gracza tepa go", "&8• &7W losowe miejsce w obrębie 5 kratek", "&8• &7Cooldown: &f60s")
      ),
      CHICKEN_FEATHER(
         "chicken-feather",
         "ptasiepioro",
         24,
         Material.FEATHER,
         "&#EBFAEE&lᴘ&#E5F3E8&lᴛ&#DFECE2&lᴀ&#DAE4DC&lѕ&#D4DDD6&lɪ&#CED6D0&lᴇ &#C2C8C3&lᴘ&#BCC1BD&lɪ&#B7B9B7&ló&#B1B2B1&lʀ&#ABABAB&lᴏ",
         List.of(
            "&7",
            "&8• &7Po kliknięciu &#EBFAEE&lʟ&#CBD3CD&lᴘ&#ABABAB&lᴍ &7przylatują wielkie kurczaki",
            "&8• &7atakujące gracza.",
            "&8• &7Cooldown: &f120s",
            "&7"
         )
      );

      private final String configPath;
      private final String commandName;
      private final int defaultSlot;
      private final Material defaultMaterial;
      private final String defaultName;
      private final List<String> defaultLore;

      private ItemType(String configPath, String commandName, int defaultSlot, Material defaultMaterial, String defaultName, List<String> defaultLore) {
         this.configPath = configPath;
         this.commandName = commandName;
         this.defaultSlot = defaultSlot;
         this.defaultMaterial = defaultMaterial;
         this.defaultName = defaultName;
         this.defaultLore = defaultLore;
      }
   }

   private record Pursuit(Chicken chicken, UUID target, long expiresAtTick) {
   }
}
