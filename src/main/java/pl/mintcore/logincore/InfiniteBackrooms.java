package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.EntityPotionEffectEvent.Cause;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

public final class InfiniteBackrooms implements Listener {
   private static final Pattern VALID_NAME = Pattern.compile("[a-zA-Z0-9_-]{1,32}");
   private static final int PLACEMENTS_PER_TICK = 500;
   private final LoginCore plugin;
   private final NamespacedKey wandKey;
   private final NamespacedKey regionWandKey;
   private final File storeFile;
   private final File stateFile;
   private final Map<UUID, InfiniteBackrooms.Selection> selections = new HashMap<>();
   private final Map<String, InfiniteBackrooms.Template> templates = new LinkedHashMap<>();
   private final Map<String, InfiniteBackrooms.ProtectedRegion> protectedRegions = new LinkedHashMap<>();
   private final Map<String, InfiniteBackrooms.Generator> generators = new LinkedHashMap<>();
   private final Map<String, InfiniteBackrooms.GeneratedRoom> generatedRooms = new LinkedHashMap<>();
   private final Set<String> allDirectionTemplates = new HashSet<>();
   private final Set<String> generatedRoomEdges = new HashSet<>();
   private final Set<UUID> blindRegionPlayers = new HashSet<>();
   private final Map<String, InfiniteBackrooms.RoomCopy> roomCopies = new LinkedHashMap<>();
   private final ArrayDeque<InfiniteBackrooms.Placement> placements = new ArrayDeque<>();
   private YamlConfiguration store;
   private String blindRegion;
   private BukkitTask pasteTask;
   private BukkitTask blindRegionTask;

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP2"},
      justification = "The listener uses its owning Bukkit plugin service."
   )
   public InfiniteBackrooms(LoginCore plugin) {
      this.plugin = plugin;
      this.wandKey = new NamespacedKey(plugin, "ibr_wand");
      this.regionWandKey = new NamespacedKey(plugin, "ibr_region_wand");
      this.storeFile = new File(plugin.getDataFolder(), "backrooms.yml");
      this.stateFile = new File(plugin.getDataFolder(), "backrooms-state.yml");
      this.loadStore();
      this.blindRegionTask = Bukkit.getScheduler().runTaskTimer(plugin, this::maintainBlindRegionEffects, 1L, 20L);
      Bukkit.getScheduler().runTask(plugin, this::restoreLegacyRoomCopies);
   }

   ItemStack createWand() {
      return this.createTaggedWand(this.wandKey, "&#F5C542&lɪɴꜰɪɴɪᴛʏ ʙᴀᴄᴋʀᴏᴏᴍѕ", "&8Zaznacz moduł pokoju do kopiowania.");
   }

   ItemStack createRegionWand() {
      return this.createTaggedWand(this.regionWandKey, "&#57D9FF&lɪʙʀ ᴏᴄʜʀᴏɴᴀ ᴛᴇʀᴇɴᴜ", "&8Zaznacz region ochronny lub efektu Darkness.");
   }

   private ItemStack createTaggedWand(NamespacedKey key, String name, String finalLoreLine) {
      ItemStack item = new ItemStack(Material.GOLDEN_HOE);
      ItemMeta meta = Objects.requireNonNull(item.getItemMeta());
      meta.displayName(LoginListener.text(name));
      meta.lore(
         List.of(
            LoginListener.text("&7Kliknij &elewym &7przyciskiem, aby zaznaczyć pozycję 1."),
            LoginListener.text("&7Kliknij &eprawym &7przyciskiem, aby zaznaczyć pozycję 2."),
            LoginListener.text(finalLoreLine)
         )
      );
      meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte)1);
      if (!item.setItemMeta(meta)) {
         throw new IllegalStateException("Nie można ustawić danych złotej motyki IBR.");
      } else {
         return item;
      }
   }

   boolean isWand(ItemStack item) {
      return item != null
         && item.getType() == Material.GOLDEN_HOE
         && item.hasItemMeta()
         && item.getItemMeta().getPersistentDataContainer().has(this.wandKey, PersistentDataType.BYTE);
   }

   boolean isRegionWand(ItemStack item) {
      return item != null
         && item.getType() == Material.GOLDEN_HOE
         && item.hasItemMeta()
         && item.getItemMeta().getPersistentDataContainer().has(this.regionWandKey, PersistentDataType.BYTE);
   }

   int giveWand(Player player) {
      return player.getInventory().addItem(new ItemStack[]{this.createWand()}).size();
   }

   int giveRegionWand(Player player) {
      return player.getInventory().addItem(new ItemStack[]{this.createRegionWand()}).size();
   }

   String saveProtectedRegion(Player player, String requestedName) {
      return this.storeProtectedRegion(player, requestedName, false);
   }

   String editProtectedRegion(Player player, String requestedName) {
      return this.storeProtectedRegion(player, requestedName, true);
   }

   private String storeProtectedRegion(Player player, String requestedName, boolean edit) {
      String name = this.normalizeName(requestedName);
      if (name == null) {
         return "invalid-name";
      } else if (edit && !this.protectedRegions.containsKey(name)) {
         return "region-not-found";
      } else {
         InfiniteBackrooms.Selection selection = this.selections.get(player.getUniqueId());
         if (selection != null && selection.first() != null && selection.second() != null) {
            Location first = selection.first();
            Location second = selection.second();
            if (first.getWorld() != second.getWorld()) {
               return "different-worlds";
            } else {
               InfiniteBackrooms.ProtectedRegion region = new InfiniteBackrooms.ProtectedRegion(
                  first.getWorld().getName(),
                  Math.min(first.getBlockX(), second.getBlockX()),
                  Math.min(first.getBlockY(), second.getBlockY()),
                  Math.min(first.getBlockZ(), second.getBlockZ()),
                  Math.max(first.getBlockX(), second.getBlockX()),
                  Math.max(first.getBlockY(), second.getBlockY()),
                  Math.max(first.getBlockZ(), second.getBlockZ())
               );
               InfiniteBackrooms.ProtectedRegion previous = this.protectedRegions.put(name, region);
               if (!this.saveStore()) {
                  if (previous == null) {
                     this.protectedRegions.remove(name);
                  } else {
                     this.protectedRegions.put(name, previous);
                  }

                  return "save-failed";
               } else {
                  if (name.equals(this.blindRegion)) {
                     this.maintainBlindRegionEffects();
                  }

                  return "saved";
               }
            }
         } else {
            return "missing-selection";
         }
      }
   }

   String removeProtectedRegion(String requestedName) {
      String name = this.normalizeName(requestedName);
      if (name == null) {
         return "invalid-name";
      } else {
         InfiniteBackrooms.ProtectedRegion previous = this.protectedRegions.remove(name);
         if (previous == null) {
            return "region-not-found";
         } else {
            String previousBlindRegion = this.blindRegion;
            if (name.equals(this.blindRegion)) {
               this.blindRegion = null;
            }

            if (!this.saveStore()) {
               this.protectedRegions.put(name, previous);
               this.blindRegion = previousBlindRegion;
               return "save-failed";
            } else {
               if (previousBlindRegion != null && previousBlindRegion.equals(name)) {
                  this.maintainBlindRegionEffects();
               }

               return "removed";
            }
         }
      }
   }

   String setBlindRegion(String requestedName) {
      if (!requestedName.equalsIgnoreCase("off") && !requestedName.equalsIgnoreCase("none")) {
         String name = this.normalizeName(requestedName);
         if (name == null) {
            return "invalid-name";
         } else if (!this.templates.containsKey(name)
            && !this.protectedRegions.containsKey(name)
            && this.generatedRooms.values().stream().noneMatch(room -> room.template().equals(name))) {
            return "region-not-found";
         } else {
            String previous = this.blindRegion;
            this.blindRegion = name;
            if (!this.saveStore()) {
               this.blindRegion = previous;
               return "save-failed";
            } else {
               this.maintainBlindRegionEffects();
               return "updated";
            }
         }
      } else {
         String previous = this.blindRegion;
         this.blindRegion = null;
         if (!this.saveStore()) {
            this.blindRegion = previous;
            return "save-failed";
         } else {
            this.maintainBlindRegionEffects();
            return "disabled";
         }
      }
   }

   List<String> protectedRegionNames() {
      return this.protectedRegions.keySet().stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
   }

   boolean hasProtectedRegion(String requestedName) {
      String name = this.normalizeName(requestedName);
      return name != null && this.protectedRegions.containsKey(name);
   }

   String editTemplate(Player player, String requestedName) {
      String name = this.normalizeName(requestedName);
      if (name == null) {
         return "invalid-name";
      } else {
         return !this.templates.containsKey(name) ? "template-not-found" : this.saveTemplate(player, name);
      }
   }

   String removeTemplate(String requestedName) {
      String name = this.normalizeName(requestedName);
      if (name == null) {
         return "invalid-name";
      } else if (!this.templates.containsKey(name)) {
         return "template-not-found";
      } else if (this.generators.values().stream().anyMatch(generator -> generator.template.equals(name))) {
         return "generator-active";
      } else {
         InfiniteBackrooms.Template previous = this.templates.remove(name);
         if (!this.saveStore()) {
            this.templates.put(name, previous);
            return "save-failed";
         } else {
            return "removed";
         }
      }
   }

   String saveTemplate(Player player, String requestedName) {
      String name = this.normalizeName(requestedName);
      if (name == null) {
         return "invalid-name";
      } else if (this.generators.values().stream().anyMatch(generator -> generator.template.equals(name))) {
         return "generator-active";
      } else {
         InfiniteBackrooms.Selection selection = this.selections.get(player.getUniqueId());
         if (selection != null && selection.first() != null && selection.second() != null) {
            Location first = selection.first();
            Location second = selection.second();
            if (first.getWorld() != second.getWorld()) {
               return "different-worlds";
            } else {
               int minX = Math.min(first.getBlockX(), second.getBlockX());
               int minY = Math.min(first.getBlockY(), second.getBlockY());
               int minZ = Math.min(first.getBlockZ(), second.getBlockZ());
               int width = Math.abs(first.getBlockX() - second.getBlockX()) + 1;
               int height = Math.abs(first.getBlockY() - second.getBlockY()) + 1;
               int depth = Math.abs(first.getBlockZ() - second.getBlockZ()) + 1;
               long volume = (long)width * height * depth;
               int maxBlocks = Math.max(1, this.plugin.getConfig().getInt("infinite-backrooms.max-blocks", 20000));
               if (volume > maxBlocks) {
                  return "selection-too-large";
               } else {
                  List<InfiniteBackrooms.StoredBlock> blocks = new ArrayList<>((int)volume);
                  World world = first.getWorld();

                  for (int x = 0; x < width; x++) {
                     for (int y = 0; y < height; y++) {
                        for (int z = 0; z < depth; z++) {
                           Block block = world.getBlockAt(minX + x, minY + y, minZ + z);
                           BlockData data = block.getBlockData();
                           blocks.add(new InfiniteBackrooms.StoredBlock(x, y, z, data.getAsString()));
                        }
                     }
                  }

                  InfiniteBackrooms.Template oldTemplate = this.templates.get(name);
                  int variationChance = oldTemplate == null ? 0 : oldTemplate.variationChance();
                  InfiniteBackrooms.Template template = new InfiniteBackrooms.Template(
                     width, height, depth, world.getName(), minX, minY, minZ, variationChance, List.copyOf(blocks)
                  );
                  InfiniteBackrooms.Template previous = this.templates.put(name, template);
                  if (!this.saveStore()) {
                     if (previous == null) {
                        this.templates.remove(name);
                     } else {
                        this.templates.put(name, previous);
                     }

                     return "save-failed";
                  } else {
                     return "saved";
                  }
               }
            }
         } else {
            return "missing-selection";
         }
      }
   }

   String setRoomVariationChance(String requestedName, int chance) {
      String name = this.normalizeName(requestedName);
      if (name == null) {
         return "invalid-name";
      } else if (chance >= 0 && chance <= 100) {
         InfiniteBackrooms.Template previous = this.templates.get(name);
         if (previous == null) {
            return "template-not-found";
         } else {
            this.templates
               .put(
                  name,
                  new InfiniteBackrooms.Template(
                     previous.width(),
                     previous.height(),
                     previous.depth(),
                     previous.sourceWorld(),
                     previous.originX(),
                     previous.originY(),
                     previous.originZ(),
                     chance,
                     previous.blocks()
                  )
               );
            if (!this.saveStore()) {
               this.templates.put(name, previous);
               return "save-failed";
            } else {
               return "updated:" + chance;
            }
         }
      } else {
         return "invalid-chance";
      }
   }

   String startGenerator(Player player, String requestedName, String requestedDirection) {
      String name = this.normalizeName(requestedName);
      if (name == null) {
         return "invalid-name";
      } else {
         InfiniteBackrooms.Template template = this.templates.get(name);
         if (template == null) {
            return "template-not-found";
         } else {
            int triggerY = player.getLocation().getBlockY();
            int y = triggerY - 1;
            int maxHeight = player.getWorld().getMaxHeight();
            if (y >= player.getWorld().getMinHeight() && y + template.height() <= maxHeight) {
               InfiniteBackrooms.RoomDirection direction;
               try {
                  direction = InfiniteBackrooms.RoomDirection.parse(requestedDirection);
               } catch (IllegalArgumentException var12) {
                  return "invalid-direction";
               }

               if (direction == null) {
                  direction = this.facing(player.getLocation());
               }

               InfiniteBackrooms.Generator generator = this.createGenerator(player, name, template, direction, triggerY);
               String id = generator.id;
               this.generators.put(id, generator);
               if (!this.saveGeneratorState()) {
                  this.generators.remove(id);
                  return "save-failed";
               } else {
                  this.generateInitialSection(generator, template);
                  return id;
               }
            } else {
               return "height-out-of-range";
            }
         }
      }
   }

   String startAllDirections(Player player, String requestedName) {
      String name = this.normalizeName(requestedName);
      if (name == null) {
         return "invalid-name";
      } else {
         InfiniteBackrooms.Template template = this.templates.get(name);
         if (template == null) {
            return "template-not-found";
         } else {
            int triggerY = player.getLocation().getBlockY();
            int y = triggerY - 1;
            if (y >= player.getWorld().getMinHeight() && y + template.height() <= player.getWorld().getMaxHeight()) {
               List<String> started = new ArrayList<>(InfiniteBackrooms.RoomDirection.values().length);

               for (InfiniteBackrooms.RoomDirection direction : InfiniteBackrooms.RoomDirection.values()) {
                  InfiniteBackrooms.Generator generator = this.createGenerator(player, name, template, direction, triggerY);
                  this.generators.put(generator.id, generator);
                  started.add(generator.id);
               }

               if (!this.saveGeneratorState()) {
                  started.forEach(this.generators::remove);
                  return "save-failed";
               } else {
                  this.allDirectionTemplates.add(name);
                  if (!this.saveGeneratorState()) {
                     started.forEach(this.generators::remove);
                     this.allDirectionTemplates.remove(name);
                     return "save-failed";
                  } else {
                     for (String id : started) {
                        InfiniteBackrooms.Generator generator = this.generators.get(id);
                        InfiniteBackrooms.Template roomTemplate = this.templates.get(name);
                        this.generateInitialSection(generator, roomTemplate);
                     }

                     if (player.getWorld().getName().equals(template.sourceWorld())) {
                        this.generatedRooms
                           .put(
                              "origin-" + UUID.randomUUID(),
                              new InfiniteBackrooms.GeneratedRoom(
                                 name,
                                 template.sourceWorld(),
                                 template.originX(),
                                 template.originY(),
                                 template.originZ(),
                                 template.originX() + template.width() - 1,
                                 template.originY() + template.height() - 1,
                                 template.originZ() + template.depth() - 1
                              )
                           );
                     }

                     return "all:" + String.join(",", started);
                  }
               }
            } else {
               return "height-out-of-range";
            }
         }
      }
   }

   private void generateInitialSection(InfiniteBackrooms.Generator generator, InfiniteBackrooms.Template template) {
      int sectionStart = generator.boundary;
      if (!this.intersectsProtectedRegion(generator, template, sectionStart)) {
         this.enqueueSection(generator, template, sectionStart);
      }

      this.advanceGeneratorToNextRoom(generator);
      if (this.placements.isEmpty() && !this.saveGeneratorState()) {
         this.plugin.getLogger().severe("Nie można zapisać stanu początkowego generatora IBR.");
      }
   }

   private InfiniteBackrooms.Generator createGenerator(
      Player player, String name, InfiniteBackrooms.Template template, InfiniteBackrooms.RoomDirection direction, int triggerY
   ) {
      boolean sameWorld = player.getWorld().getName().equals(template.sourceWorld());
      int triggerOffsetX = sameWorld ? player.getLocation().getBlockX() - template.originX() : template.width() / 2;
      int triggerOffsetY = sameWorld ? player.getLocation().getBlockY() - template.originY() : 1;
      int triggerOffsetZ = sameWorld ? player.getLocation().getBlockZ() - template.originZ() : template.depth() / 2;
      if (triggerOffsetX < 0 || triggerOffsetX >= template.width() || triggerOffsetZ < 0 || triggerOffsetZ >= template.depth()) {
         triggerOffsetX = template.width() / 2;
         triggerOffsetZ = template.depth() / 2;
      }

      triggerOffsetY = Math.max(1, Math.min(template.height() - 2, triggerOffsetY));
      int anchorX = player.getLocation().getBlockX();
      int anchorZ = player.getLocation().getBlockZ();
      if (direction.x == 0) {
         anchorX += template.width() / 2 - triggerOffsetX;
      } else if (direction.z == 0) {
         anchorZ += template.depth() / 2 - triggerOffsetZ;
      }

      int initialProgress = this.progressCoordinate(player.getLocation(), direction);
      String id = this.uniqueGeneratorId(name, direction);
      return new InfiniteBackrooms.Generator(
         id,
         name,
         player.getWorld().getName(),
         direction,
         triggerY - 1,
         triggerY,
         anchorX,
         anchorZ,
         player.getLocation().getBlockX(),
         player.getLocation().getBlockZ(),
         triggerOffsetX,
         triggerOffsetY,
         triggerOffsetZ,
         initialProgress,
         this.sectionLength(template, direction),
         initialProgress
      );
   }

   private int sectionLength(InfiniteBackrooms.Template template, InfiniteBackrooms.RoomDirection direction) {
      if (direction.x == 0) {
         return template.depth();
      } else {
         return direction.z == 0 ? template.width() : Math.max(template.width(), template.depth());
      }
   }

   private String uniqueGeneratorId(String name, InfiniteBackrooms.RoomDirection direction) {
      String directionName = direction.name().toLowerCase(Locale.ROOT);
      int nameLength = Math.min(name.length(), 30 - directionName.length());
      String prefix = name.substring(0, nameLength) + "-" + directionName;
      String id = prefix;
      int index = 2;

      while (this.generators.containsKey(id)) {
         String suffix = "-" + index++;
         id = prefix.substring(0, Math.min(prefix.length(), 32 - suffix.length())) + suffix;
      }

      return id;
   }

   boolean stopGenerator(String requestedName) {
      String name = this.normalizeName(requestedName);
      if (name == null) {
         return false;
      } else {
         InfiniteBackrooms.Generator generator = this.generators.remove(name);
         if (generator == null) {
            return false;
         } else if (!this.saveGeneratorState()) {
            this.generators.put(name, generator);
            return false;
         } else {
            if (this.generators.values().stream().noneMatch(active -> active.template.equals(generator.template))) {
               this.allDirectionTemplates.remove(generator.template);
               if (!this.saveGeneratorState()) {
                  this.allDirectionTemplates.add(generator.template);
                  this.generators.put(name, generator);
                  return false;
               }
            }

            return true;
         }
      }
   }

   List<String> templateNames() {
      return this.templates.keySet().stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
   }

   List<String> generatorNames() {
      return this.generators.keySet().stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
   }

   void shutdown() {
      if (this.pasteTask != null) {
         this.pasteTask.cancel();
      }

      if (this.blindRegionTask != null) {
         this.blindRegionTask.cancel();
      }

      this.pasteTask = null;
      this.blindRegionTask = null;
      if (!this.saveGeneratorState()) {
         this.plugin.getLogger().severe("Nie można zapisać końcowego stanu generatorów i kopii IBR.");
      }

      this.placements.clear();
      this.selections.clear();
   }

   String status(String requestedName) {
      String name = this.normalizeName(requestedName);
      if (name == null) {
         return null;
      } else {
         InfiniteBackrooms.Generator generator = this.generators.get(name);
         return generator == null ? null : generator.world + " / " + generator.direction.name().toLowerCase(Locale.ROOT) + " / poziom Y=" + generator.triggerY;
      }
   }

   @EventHandler(
      priority = EventPriority.HIGH,
      ignoreCancelled = true
   )
   public void onWandInteract(PlayerInteractEvent event) {
      boolean roomWand = this.isWand(event.getItem());
      boolean regionWand = this.isRegionWand(event.getItem());
      if ((roomWand || regionWand) && event.getHand() == EquipmentSlot.HAND && event.getAction() != Action.PHYSICAL) {
         Action action = event.getAction();
         if (action == Action.LEFT_CLICK_BLOCK || action == Action.RIGHT_CLICK_BLOCK) {
            event.setCancelled(true);
            Location clicked = Objects.requireNonNull(event.getClickedBlock()).getLocation();
            UUID playerId = event.getPlayer().getUniqueId();
            InfiniteBackrooms.Selection old = this.selections.getOrDefault(playerId, new InfiniteBackrooms.Selection(null, null));
            String selectionType = regionWand ? "regionu ochronnego" : "pokoju";
            if (action == Action.LEFT_CLICK_BLOCK) {
               this.selections.put(playerId, new InfiniteBackrooms.Selection(clicked, old.second()));
               event.getPlayer().sendMessage(LoginListener.text("&#F5C542&lɪʙʀ &8» &7Pozycja 1 " + selectionType + ": &f" + this.coordinates(clicked)));
            } else {
               this.selections.put(playerId, new InfiniteBackrooms.Selection(old.first(), clicked));
               event.getPlayer().sendMessage(LoginListener.text("&#F5C542&lɪʙʀ &8» &7Pozycja 2 " + selectionType + ": &f" + this.coordinates(clicked)));
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.MONITOR,
      ignoreCancelled = true
   )
   public void onPlayerMove(PlayerMoveEvent event) {
      Location from = event.getFrom();
      Location to = event.getTo();
      if (to != null) {
         this.maintainBlindRegionEffect(event.getPlayer(), to);
         if (from.getWorld() == to.getWorld()
            && (from.getBlockX() != to.getBlockX() || from.getBlockY() != to.getBlockY() || from.getBlockZ() != to.getBlockZ())) {
            Iterator<InfiniteBackrooms.Generator> iterator = this.generators.values().iterator();

            while (iterator.hasNext()) {
               InfiniteBackrooms.Generator generator = iterator.next();
               if (generator.world.equals(to.getWorld().getName())) {
                  InfiniteBackrooms.Template template = this.templates.get(generator.template);
                  if (template == null) {
                     this.plugin.getLogger().severe("Brak szablonu " + generator.template + " dla aktywnego generatora IBR; generator został zatrzymany.");
                     iterator.remove();
                     this.saveGeneratorState();
                  } else if (to.getBlockY() >= generator.y && to.getBlockY() < generator.y + template.height() && this.withinLane(generator, to, template)) {
                     int previousProgress = this.progressCoordinate(from, generator.direction);
                     int newProgress = this.progressCoordinate(to, generator.direction);
                     if (newProgress > previousProgress && newProgress >= generator.boundary - 4) {
                        boolean queuedSection = false;

                        while (newProgress >= generator.boundary - 4) {
                           int sectionStart = generator.boundary;
                           int[] nextTrigger = this.roomExitCoordinates(generator, template, sectionStart);
                           if (!this.intersectsProtectedRegion(generator, template, sectionStart)) {
                              this.enqueueSection(generator, template, sectionStart);
                              queuedSection = true;
                           }

                           generator.triggerX = nextTrigger[0];
                           generator.triggerZ = nextTrigger[1];
                           this.advanceGeneratorToNextRoom(generator);
                        }

                        if (!queuedSection && !this.saveGeneratorState()) {
                           this.plugin.getLogger().severe("Nie można zapisać postępu generatorów IBR.");
                        }
                     }
                  }
               }
            }
         }
      }
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent event) {
      this.selections.remove(event.getPlayer().getUniqueId());
      if (this.blindRegionPlayers.remove(event.getPlayer().getUniqueId())) {
         event.getPlayer().removePotionEffect(PotionEffectType.DARKNESS);
      }
   }

   @EventHandler
   public void onChunkLoad(ChunkLoadEvent event) {
      Bukkit.getScheduler().runTask(this.plugin, () -> this.restoreLegacyRoomCopies(event.getWorld(), event.getChunk().getX(), event.getChunk().getZ()));
   }

   private void enqueueSection(InfiniteBackrooms.Generator generator, InfiniteBackrooms.Template template, int boundary) {
      Map<InfiniteBackrooms.BlockPosition, String> generatedData = this.randomizedRoomData(template, generator);
      this.carveRoomPassages(generatedData, template, generator);
      int minX = Integer.MAX_VALUE;
      int minZ = Integer.MAX_VALUE;
      int maxX = Integer.MIN_VALUE;
      int maxZ = Integer.MIN_VALUE;

      for (InfiniteBackrooms.StoredBlock block : template.blocks()) {
         int[] horizontal = this.placementCoordinates(generator, template, boundary, block.x(), block.z());
         int x = horizontal[0];
         int z = horizontal[1];
         minX = Math.min(minX, x);
         minZ = Math.min(minZ, z);
         maxX = Math.max(maxX, x);
         maxZ = Math.max(maxZ, z);
         String data = generatedData.getOrDefault(new InfiniteBackrooms.BlockPosition(block.x(), block.y(), block.z()), block.data());
         this.placements.add(new InfiniteBackrooms.Placement(generator.world, x, generator.y + block.y(), z, data));
      }

      if (!template.blocks().isEmpty()) {
         this.generatedRooms
            .put(
               UUID.randomUUID().toString(),
               new InfiniteBackrooms.GeneratedRoom(
                  generator.template, generator.world, minX, generator.y, minZ, maxX, generator.y + template.height() - 1, maxZ
               )
            );
      }

      if (this.pasteTask == null) {
         this.pasteTask = Bukkit.getScheduler().runTaskTimer(this.plugin, this::pasteBatch, 1L, 1L);
      }
   }

   private Map<InfiniteBackrooms.BlockPosition, String> randomizedRoomData(InfiniteBackrooms.Template template, InfiniteBackrooms.Generator generator) {
      Map<InfiniteBackrooms.BlockPosition, String> result = new HashMap<>();
      if (template.variationChance() != 0 && template.height() >= 6) {
         Map<InfiniteBackrooms.BlockPosition, InfiniteBackrooms.StoredBlock> blockByPosition = new HashMap<>();

         for (InfiniteBackrooms.StoredBlock block : template.blocks()) {
            blockByPosition.put(new InfiniteBackrooms.BlockPosition(block.x(), block.y(), block.z()), block);
         }

         ThreadLocalRandom random = ThreadLocalRandom.current();

         for (int startY = 1; startY + 3 < template.height() - 1; startY += 4) {
            for (int wall = 0; wall < 4; wall++) {
               List<InfiniteBackrooms.WallColumn> columns = new ArrayList<>();
               int length = wall < 2 ? template.depth() : template.width();

               for (int offset = 1; offset < length - 1; offset++) {
                  int x = switch (wall) {
                     case 0 -> 0;
                     case 1 -> template.width() - 1;
                     case 2 -> offset;
                     default -> offset;
                  };

                  int z = switch (wall) {
                     case 0, 1 -> offset;
                     case 2 -> 0;
                     default -> template.depth() - 1;
                  };
                  List<String> pattern = new ArrayList<>(4);
                  boolean solidColumn = true;

                  for (int y = startY; y < startY + 4; y++) {
                     InfiniteBackrooms.StoredBlock block = blockByPosition.get(new InfiniteBackrooms.BlockPosition(x, y, z));
                     if (block == null || !Bukkit.createBlockData(block.data()).getMaterial().isSolid()) {
                        solidColumn = false;
                        break;
                     }

                     pattern.add(block.data());
                  }

                  if (solidColumn) {
                     columns.add(new InfiniteBackrooms.WallColumn(x, startY, z, List.copyOf(pattern)));
                  }
               }

               if (columns.size() >= 2) {
                  Collections.shuffle(columns, (Random)random);

                  for (int index = 0; index + 1 < columns.size(); index += 2) {
                     InfiniteBackrooms.WallColumn first = columns.get(index);
                     InfiniteBackrooms.WallColumn second = columns.get(index + 1);
                     if (!first.pattern().equals(second.pattern()) && random.nextInt(100) < template.variationChance()) {
                        for (int offsetY = 0; offsetY < 4; offsetY++) {
                           result.put(new InfiniteBackrooms.BlockPosition(first.x(), startY + offsetY, first.z()), second.pattern().get(offsetY));
                           result.put(new InfiniteBackrooms.BlockPosition(second.x(), startY + offsetY, second.z()), first.pattern().get(offsetY));
                        }
                     }
                  }
               }
            }
         }

         return result;
      } else {
         return result;
      }
   }

   private void carveRoomPassages(
      Map<InfiniteBackrooms.BlockPosition, String> generatedData, InfiniteBackrooms.Template template, InfiniteBackrooms.Generator generator
   ) {
      if (template.height() >= 3) {
         int startY = Math.max(1, Math.min(template.height() - 2, generator.triggerOffsetY));
         if (generator.direction.x == 0) {
            int centerX = Math.max(1, Math.min(template.width() - 2, generator.triggerOffsetX));

            for (int z : new int[]{0, template.depth() - 1}) {
               for (int x = Math.max(0, centerX - 1); x <= Math.min(template.width() - 1, centerX + 1); x++) {
                  for (int y = startY; y <= startY + 1; y++) {
                     generatedData.put(new InfiniteBackrooms.BlockPosition(x, y, z), Material.AIR.createBlockData().getAsString());
                  }
               }
            }
         } else if (generator.direction.z == 0) {
            int centerZ = Math.max(1, Math.min(template.depth() - 2, generator.triggerOffsetZ));

            for (int x : new int[]{0, template.width() - 1}) {
               for (int z = Math.max(0, centerZ - 1); z <= Math.min(template.depth() - 1, centerZ + 1); z++) {
                  for (int y = startY; y <= startY + 1; y++) {
                     generatedData.put(new InfiniteBackrooms.BlockPosition(x, y, z), Material.AIR.createBlockData().getAsString());
                  }
               }
            }
         } else {
            int edgeX = generator.direction.x > 0 ? template.width() - 1 : 0;
            int edgeZ = generator.direction.z > 0 ? template.depth() - 1 : 0;
            int backX = generator.direction.x > 0 ? 0 : template.width() - 1;
            int backZ = generator.direction.z > 0 ? 0 : template.depth() - 1;
            this.carveCornerPassage(generatedData, edgeX, edgeZ, startY);
            this.carveCornerPassage(generatedData, backX, backZ, startY);
         }
      }
   }

   private void carveCornerPassage(Map<InfiniteBackrooms.BlockPosition, String> generatedData, int edgeX, int edgeZ, int startY) {
      for (int y = startY; y <= startY + 1; y++) {
         generatedData.put(new InfiniteBackrooms.BlockPosition(edgeX, y, edgeZ), Material.AIR.createBlockData().getAsString());
      }
   }

   private int[] roomExitCoordinates(InfiniteBackrooms.Generator generator, InfiniteBackrooms.Template template, int boundary) {
      int x;
      int z;
      if (generator.direction.x == 0) {
         x = generator.triggerOffsetX;
         z = generator.direction.z > 0 ? template.depth() - 1 : 0;
      } else if (generator.direction.z == 0) {
         x = generator.direction.x > 0 ? template.width() - 1 : 0;
         z = generator.triggerOffsetZ;
      } else {
         x = generator.direction.x > 0 ? template.width() - 1 : 0;
         z = generator.direction.z > 0 ? template.depth() - 1 : 0;
      }

      return this.placementCoordinates(generator, template, boundary, x, z);
   }

   private void advanceGeneratorToNextRoom(InfiniteBackrooms.Generator generator) {
      generator.anchorX = generator.anchorX + generator.direction.x * generator.sectionLength;
      generator.anchorZ = generator.anchorZ + generator.direction.z * generator.sectionLength;
      generator.originProgress = generator.originProgress + generator.sectionLength;
      generator.boundary = generator.boundary + generator.sectionLength;
   }

   private boolean intersectsProtectedRegion(InfiniteBackrooms.Generator generator, InfiniteBackrooms.Template template, int boundary) {
      int minX = Integer.MAX_VALUE;
      int maxX = Integer.MIN_VALUE;
      int minZ = Integer.MAX_VALUE;
      int maxZ = Integer.MIN_VALUE;

      for (int localX : new int[]{0, template.width() - 1}) {
         for (int localZ : new int[]{0, template.depth() - 1}) {
            int[] coordinate = this.placementCoordinates(generator, template, boundary, localX, localZ);
            minX = Math.min(minX, coordinate[0]);
            maxX = Math.max(maxX, coordinate[0]);
            minZ = Math.min(minZ, coordinate[1]);
            maxZ = Math.max(maxZ, coordinate[1]);
         }
      }

      for (InfiniteBackrooms.ProtectedRegion region : this.protectedRegions.values()) {
         if (generator.world.equals(region.world())
            && generator.y <= region.maxY()
            && generator.y + template.height() - 1 >= region.minY()
            && minX <= region.maxX()
            && maxX >= region.minX()
            && minZ <= region.maxZ()
            && maxZ >= region.minZ()) {
            return true;
         }
      }

      return false;
   }

   private int[] placementCoordinates(InfiniteBackrooms.Generator generator, InfiniteBackrooms.Template template, int boundary, int localX, int localZ) {
      int progress = boundary - generator.originProgress;
      int x;
      int z;
      if (generator.direction.x == 0) {
         x = generator.anchorX - template.width() / 2 + localX;
         z = generator.direction.z > 0 ? generator.anchorZ + progress + 1 + localZ : generator.anchorZ - progress - template.depth() + localZ;
      } else if (generator.direction.z == 0) {
         x = generator.direction.x > 0 ? generator.anchorX + progress + 1 + localX : generator.anchorX - progress - template.width() + localX;
         z = generator.anchorZ - template.depth() / 2 + localZ;
      } else {
         x = generator.direction.x > 0 ? generator.anchorX + progress + 1 + localX : generator.anchorX - progress - template.width() + localX;
         z = generator.direction.z > 0 ? generator.anchorZ + progress + 1 + localZ : generator.anchorZ - progress - template.depth() + localZ;
      }

      return new int[]{x, z};
   }

   private boolean withinLane(InfiniteBackrooms.Generator generator, Location location, InfiniteBackrooms.Template template) {
      if (location.getBlockY() >= generator.y && location.getBlockY() < generator.y + template.height()) {
         int currentRoomBoundary = generator.boundary - generator.sectionLength;
         int minX = Integer.MAX_VALUE;
         int maxX = Integer.MIN_VALUE;
         int minZ = Integer.MAX_VALUE;
         int maxZ = Integer.MIN_VALUE;

         for (int localX : new int[]{0, template.width() - 1}) {
            for (int localZ : new int[]{0, template.depth() - 1}) {
               int[] coordinate = this.placementCoordinates(generator, template, currentRoomBoundary, localX, localZ);
               minX = Math.min(minX, coordinate[0]);
               maxX = Math.max(maxX, coordinate[0]);
               minZ = Math.min(minZ, coordinate[1]);
               maxZ = Math.max(maxZ, coordinate[1]);
            }
         }

         return location.getBlockX() >= minX && location.getBlockX() <= maxX && location.getBlockZ() >= minZ && location.getBlockZ() <= maxZ;
      } else {
         return false;
      }
   }

   private void pasteBatch() {
      for (int count = 0; count < 500 && !this.placements.isEmpty(); count++) {
         InfiniteBackrooms.Placement placement = this.placements.removeFirst();
         World world = Bukkit.getWorld(placement.world());
         if (world != null && placement.y() >= world.getMinHeight() && placement.y() < world.getMaxHeight()) {
            Block block = world.getBlockAt(placement.x(), placement.y(), placement.z());
            BlockData blockData = Bukkit.createBlockData(placement.data());
            if (blockData.getMaterial().isSolid()
               && Bukkit.getOnlinePlayers()
                  .stream()
                  .filter(player -> player.getWorld().equals(world))
                  .anyMatch(player -> player.getBoundingBox().overlaps(block.getBoundingBox()))) {
               this.placements.addLast(placement);
            } else {
               block.setBlockData(blockData, false);
            }
         }
      }

      if (this.placements.isEmpty() && this.pasteTask != null) {
         this.pasteTask.cancel();
         this.pasteTask = null;
         if (!this.saveGeneratorState()) {
            this.plugin.getLogger().severe("Nie można zapisać postępu generatorów IBR. Po restarcie ostatnia sekcja może zostać wygenerowana ponownie.");
         }
      }
   }

   private void maintainBlindRegionEffects() {
      for (Player player : Bukkit.getOnlinePlayers()) {
         this.maintainBlindRegionEffect(player, player.getLocation());
      }
   }

   private void maintainBlindRegionEffect(Player player, Location location) {
      if (this.isInsideBlindRegion(location)) {
         this.blindRegionPlayers.add(player.getUniqueId());
         PotionEffect darkness = player.getPotionEffect(PotionEffectType.DARKNESS);
         if (darkness == null || darkness.getAmplifier() != 0 || darkness.getDuration() <= 40) {
            player.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 60, 0, true, false, false), true);
         }
      } else if (this.blindRegionPlayers.remove(player.getUniqueId())) {
         player.removePotionEffect(PotionEffectType.DARKNESS);
      }
   }

   private boolean isInsideBlindRegion(Location location) {
      if (this.blindRegion != null && location.getWorld() != null) {
         InfiniteBackrooms.ProtectedRegion region = this.protectedRegions.get(this.blindRegion);
         boolean insideProtectedRegion = region != null
            && region.world().equals(location.getWorld().getName())
            && location.getBlockX() >= region.minX()
            && location.getBlockX() <= region.maxX()
            && location.getBlockY() >= region.minY()
            && location.getBlockY() <= region.maxY()
            && location.getBlockZ() >= region.minZ()
            && location.getBlockZ() <= region.maxZ();
         return insideProtectedRegion
            || this.generatedRooms
               .values()
               .stream()
               .anyMatch(
                  room -> this.isBlindTemplate(room.template())
                     && room.world().equals(location.getWorld().getName())
                     && location.getBlockX() >= room.minX()
                     && location.getBlockX() <= room.maxX()
                     && location.getBlockY() >= room.minY()
                     && location.getBlockY() <= room.maxY()
                     && location.getBlockZ() >= room.minZ()
                     && location.getBlockZ() <= room.maxZ()
               );
      } else {
         return false;
      }
   }

   private boolean isBlindTemplate(String templateName) {
      if (templateName.equals(this.blindRegion)) {
         return true;
      } else {
         InfiniteBackrooms.ProtectedRegion region = this.protectedRegions.get(this.blindRegion);
         InfiniteBackrooms.Template template = this.templates.get(templateName);
         return region != null
            && template != null
            && region.world().equals(template.sourceWorld())
            && template.originX() <= region.maxX()
            && template.originX() + template.width() - 1 >= region.minX()
            && template.originY() <= region.maxY()
            && template.originY() + template.height() - 1 >= region.minY()
            && template.originZ() <= region.maxZ()
            && template.originZ() + template.depth() - 1 >= region.minZ();
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onPotionEffectChange(EntityPotionEffectEvent event) {
      if (event.getEntity() instanceof Player player
         && event.getCause() == Cause.MILK
         && event.getAction() != org.bukkit.event.entity.EntityPotionEffectEvent.Action.ADDED
         && event.getModifiedType() != null
         && event.getModifiedType().equals(PotionEffectType.DARKNESS)
         && this.isInsideBlindRegion(player.getLocation())) {
         event.setCancelled(true);
      }
   }

   private void restoreLegacyRoomCopies() {
      for (World world : Bukkit.getWorlds()) {
         this.restoreLegacyRoomCopies(world, null, null);
      }
   }

   private void restoreLegacyRoomCopies(World world, Integer chunkX, Integer chunkZ) {
      boolean changed = false;
      Iterator<InfiniteBackrooms.RoomCopy> rooms = this.roomCopies.values().iterator();

      while (rooms.hasNext()) {
         InfiniteBackrooms.RoomCopy room = rooms.next();
         if (room.world.equals(world.getName())) {
            Iterator<InfiniteBackrooms.RoomBlock> blocks = room.blocks.iterator();

            while (blocks.hasNext()) {
               InfiniteBackrooms.RoomBlock roomBlock = blocks.next();
               int blockChunkX = Math.floorDiv(roomBlock.x(), 16);
               int blockChunkZ = Math.floorDiv(roomBlock.z(), 16);
               if ((chunkX == null || chunkX == blockChunkX && chunkZ == blockChunkZ)
                  && world.isChunkLoaded(blockChunkX, blockChunkZ)
                  && roomBlock.y() >= world.getMinHeight()
                  && roomBlock.y() < world.getMaxHeight()) {
                  Block block = world.getBlockAt(roomBlock.x(), roomBlock.y(), roomBlock.z());
                  if (!block.getBlockData().getAsString().equals(roomBlock.generatedData())) {
                     block.setBlockData(Bukkit.createBlockData(roomBlock.generatedData()), false);
                  }

                  blocks.remove();
                  changed = true;
               }
            }

            if (room.blocks.isEmpty()) {
               rooms.remove();
            }
         }
      }

      if (changed && !this.saveGeneratorState()) {
         this.plugin.getLogger().severe("Nie można zapisać migracji trwałych kopii IBR.");
      }
   }

   private InfiniteBackrooms.RoomDirection facing(Location location) {
      int sector = Math.floorMod((int)Math.floor((location.getYaw() + 22.5F) / 45.0F), 8);

      return switch (sector) {
         case 0 -> InfiniteBackrooms.RoomDirection.SOUTH;
         case 1 -> InfiniteBackrooms.RoomDirection.SOUTHWEST;
         case 2 -> InfiniteBackrooms.RoomDirection.WEST;
         case 3 -> InfiniteBackrooms.RoomDirection.NORTHWEST;
         case 4 -> InfiniteBackrooms.RoomDirection.NORTH;
         case 5 -> InfiniteBackrooms.RoomDirection.NORTHEAST;
         case 6 -> InfiniteBackrooms.RoomDirection.EAST;
         default -> InfiniteBackrooms.RoomDirection.SOUTHEAST;
      };
   }

   private int progressCoordinate(Location location, InfiniteBackrooms.RoomDirection direction) {
      int projection = direction.x * location.getBlockX() + direction.z * location.getBlockZ();
      return direction.x != 0 && direction.z != 0 ? Math.floorDiv(projection, 2) : projection;
   }

   private String normalizeName(String name) {
      return name != null && VALID_NAME.matcher(name).matches() ? name.toLowerCase(Locale.ROOT) : null;
   }

   private String coordinates(Location location) {
      return location.getBlockX() + ", " + location.getBlockY() + ", " + location.getBlockZ();
   }

   private void loadStore() {
      this.store = YamlConfiguration.loadConfiguration(this.storeFile);
      ConfigurationSection savedTemplates = this.store.getConfigurationSection("templates");
      if (savedTemplates != null) {
         for (String name : savedTemplates.getKeys(false)) {
            try {
               ConfigurationSection section = savedTemplates.getConfigurationSection(name);
               if (section != null) {
                  int width = section.getInt("width");
                  int height = section.getInt("height");
                  int depth = section.getInt("depth");
                  int maxBlocks = Math.max(1, this.plugin.getConfig().getInt("infinite-backrooms.max-blocks", 20000));
                  if (width >= 1 && height >= 1 && depth >= 1 && width <= maxBlocks && height <= maxBlocks && depth <= maxBlocks) {
                     long volume = (long)width * height;
                     if (volume <= maxBlocks && depth <= maxBlocks / volume) {
                        volume *= depth;
                        List<InfiniteBackrooms.StoredBlock> blocks = new ArrayList<>();
                        boolean[] occupied = new boolean[(int)volume];

                        for (Map<?, ?> value : section.getMapList("blocks")) {
                           Object x = value.get("x");
                           Object y = value.get("y");
                           Object z = value.get("z");
                           Object data = value.get("data");
                           if (!(x instanceof Number blockX)
                              || !(y instanceof Number blockY)
                              || !(z instanceof Number blockZ)
                              || !(data instanceof String blockData)
                              || blockX.intValue() < 0
                              || blockX.intValue() >= width
                              || blockY.intValue() < 0
                              || blockY.intValue() >= height
                              || blockZ.intValue() < 0
                              || blockZ.intValue() >= depth) {
                              throw new IllegalArgumentException("nieprawidłowy zapis bloku");
                           }

                           Bukkit.createBlockData(blockData);
                           int index = (blockX.intValue() * height + blockY.intValue()) * depth + blockZ.intValue();
                           if (occupied[index]) {
                              throw new IllegalArgumentException("powtórzony blok");
                           }

                           occupied[index] = true;
                           blocks.add(new InfiniteBackrooms.StoredBlock(blockX.intValue(), blockY.intValue(), blockZ.intValue(), blockData));
                        }

                        if (blocks.size() != volume) {
                           throw new IllegalArgumentException("niepełny zapis bloków");
                        }

                        this.templates
                           .put(
                              name.toLowerCase(Locale.ROOT),
                              new InfiniteBackrooms.Template(
                                 width,
                                 height,
                                 depth,
                                 section.getString("source-world"),
                                 section.getInt("origin-x"),
                                 section.getInt("origin-y"),
                                 section.getInt("origin-z"),
                                 section.getInt("variation-chance"),
                                 List.copyOf(blocks)
                              )
                           );
                     } else {
                        this.plugin.getLogger().warning("Pominięto szablon backrooms '" + name + "': nieprawidłowy rozmiar.");
                     }
                  } else {
                     this.plugin.getLogger().warning("Pominięto szablon backrooms '" + name + "': nieprawidłowy rozmiar.");
                  }
               }
            } catch (IllegalArgumentException | ClassCastException var28) {
               this.plugin.getLogger().warning("Nie można wczytać szablonu backrooms '" + name + "': " + var28.getMessage());
            }
         }
      }

      ConfigurationSection savedRegions = this.store.getConfigurationSection("protected-regions");
      if (savedRegions != null) {
         for (String name : savedRegions.getKeys(false)) {
            String path = "protected-regions." + name;
            String world = this.store.getString(path + ".world");
            if (world == null) {
               this.plugin.getLogger().warning("Pominięto region ochronny '" + name + "': brak świata.");
            } else {
               this.protectedRegions
                  .put(
                     name.toLowerCase(Locale.ROOT),
                     new InfiniteBackrooms.ProtectedRegion(
                        world,
                        this.store.getInt(path + ".min-x"),
                        this.store.getInt(path + ".min-y"),
                        this.store.getInt(path + ".min-z"),
                        this.store.getInt(path + ".max-x"),
                        this.store.getInt(path + ".max-y"),
                        this.store.getInt(path + ".max-z")
                     )
                  );
            }
         }
      }

      String savedBlindRegion = this.store.getString("blind-region");
      if (savedBlindRegion != null) {
         String normalizedBlindRegion = this.normalizeName(savedBlindRegion);
         if (normalizedBlindRegion != null) {
            this.blindRegion = normalizedBlindRegion;
         } else {
            this.plugin.getLogger().warning("Pominięto nieprawidłowy blind-region w backrooms.yml.");
         }
      }

      YamlConfiguration savedState = YamlConfiguration.loadConfiguration(this.stateFile);
      ConfigurationSection savedRoomCopies = savedState.getConfigurationSection("room-copies");
      if (savedRoomCopies != null) {
         for (String id : savedRoomCopies.getKeys(false)) {
            String path = "room-copies." + id;
            String world = savedState.getString(path + ".world");
            if (world != null && Bukkit.getWorld(world) != null) {
               InfiniteBackrooms.RoomCopy room = new InfiniteBackrooms.RoomCopy(id, world);
               if (!savedState.getBoolean(path + ".rendered", true)) {
                  try {
                     for (Map<?, ?> value : savedState.getMapList(path + ".blocks")) {
                        Object xx = value.get("x");
                        Object yx = value.get("y");
                        Object zx = value.get("z");
                        Object generated = value.get("generated");
                        if (!(xx instanceof Number blockX)
                           || !(yx instanceof Number blockY)
                           || !(zx instanceof Number blockZ)
                           || !(generated instanceof String generatedData)) {
                           throw new IllegalArgumentException("nieprawidłowy zapis bloku kopii");
                        }

                        Bukkit.createBlockData(generatedData);
                        room.blocks.add(new InfiniteBackrooms.RoomBlock(blockX.intValue(), blockY.intValue(), blockZ.intValue(), generatedData));
                     }

                     if (!room.blocks.isEmpty()) {
                        this.roomCopies.put(id, room);
                     }
                  } catch (IllegalArgumentException var27) {
                     this.plugin.getLogger().warning("Nie można wczytać kopii IBR '" + id + "': " + var27.getMessage());
                  }
               }
            }
         }
      }

      ConfigurationSection savedGeneratedRooms = savedState.getConfigurationSection("generated-rooms");
      if (savedGeneratedRooms != null) {
         for (String idx : savedGeneratedRooms.getKeys(false)) {
            String path = "generated-rooms." + idx;
            String template = savedState.getString(path + ".template");
            String world = savedState.getString(path + ".world");
            if (template != null && world != null && Bukkit.getWorld(world) != null) {
               this.generatedRooms
                  .put(
                     idx,
                     new InfiniteBackrooms.GeneratedRoom(
                        template,
                        world,
                        savedState.getInt(path + ".min-x"),
                        savedState.getInt(path + ".min-y"),
                        savedState.getInt(path + ".min-z"),
                        savedState.getInt(path + ".max-x"),
                        savedState.getInt(path + ".max-y"),
                        savedState.getInt(path + ".max-z")
                     )
                  );
            }
         }
      }

      int savedStateVersion = savedState.getInt("version", 1);
      ConfigurationSection savedGenerators = savedState.getConfigurationSection("generators");
      if (savedGenerators != null) {
         for (String idxx : savedGenerators.getKeys(false)) {
            String path = "generators." + idxx;

            try {
               String template = savedState.getString(path + ".template", idxx);
               InfiniteBackrooms.RoomDirection direction = InfiniteBackrooms.RoomDirection.valueOf(
                  savedState.getString(path + ".direction", "").toUpperCase(Locale.ROOT)
               );
               String world = savedState.getString(path + ".world");
               InfiniteBackrooms.Template roomTemplate = this.templates.get(template);
               if (world != null && roomTemplate != null && Bukkit.getWorld(world) != null && savedState.getInt(path + ".length") >= 1) {
                  int yx = savedState.contains(path + ".trigger-y") ? savedState.getInt(path + ".y") : savedState.getInt(path + ".y") - 1;
                  int triggerY = savedState.getInt(path + ".trigger-y", yx + 1);
                  int boundary = savedState.getInt(path + ".boundary");
                  int crossCenter = savedState.getInt(path + ".cross-center");
                  int legacyAnchorX = direction.x == 0 ? crossCenter : (direction.x > 0 ? boundary : -boundary);
                  int legacyAnchorZ = direction.z == 0 ? crossCenter : (direction.z > 0 ? boundary : -boundary);
                  int anchorX = savedState.getInt(path + ".anchor-x", legacyAnchorX);
                  int anchorZ = savedState.getInt(path + ".anchor-z", legacyAnchorZ);
                  int originProgress = savedState.getInt(path + ".origin-progress", boundary);
                  if (savedStateVersion < 2) {
                     boundary += this.sectionLength(roomTemplate, direction);
                     originProgress += this.sectionLength(roomTemplate, direction);
                  }

                  if (boundary > originProgress) {
                     int generatedDistance = boundary - originProgress;
                     anchorX += direction.x * generatedDistance;
                     anchorZ += direction.z * generatedDistance;
                  }

                  this.generators
                     .put(
                        idxx,
                        new InfiniteBackrooms.Generator(
                           idxx,
                           template,
                           world,
                           direction,
                           yx,
                           triggerY,
                           anchorX,
                           anchorZ,
                           savedState.getInt(path + ".trigger-x", anchorX),
                           savedState.getInt(path + ".trigger-z", anchorZ),
                           savedState.getInt(path + ".trigger-offset-x"),
                           savedState.getInt(path + ".trigger-offset-y", 1),
                           savedState.getInt(path + ".trigger-offset-z"),
                           boundary,
                           this.sectionLength(roomTemplate, direction),
                           boundary
                        )
                     );
               }
            } catch (IllegalArgumentException var26) {
               this.plugin.getLogger().warning("Nie można wczytać generatora backrooms '" + idxx + "': " + var26.getMessage());
            }
         }
      }
   }

   private boolean saveStore() {
      this.store = new YamlConfiguration();

      for (Entry<String, InfiniteBackrooms.Template> entry : this.templates.entrySet()) {
         String path = "templates." + entry.getKey();
         InfiniteBackrooms.Template template = entry.getValue();
         this.store.set(path + ".width", template.width());
         this.store.set(path + ".height", template.height());
         this.store.set(path + ".depth", template.depth());
         this.store.set(path + ".source-world", template.sourceWorld());
         this.store.set(path + ".origin-x", template.originX());
         this.store.set(path + ".origin-y", template.originY());
         this.store.set(path + ".origin-z", template.originZ());
         this.store.set(path + ".variation-chance", template.variationChance());
         List<Map<String, Object>> blocks = new ArrayList<>(template.blocks().size());

         for (InfiniteBackrooms.StoredBlock block : template.blocks()) {
            Map<String, Object> values = new HashMap<>();
            values.put("x", block.x());
            values.put("y", block.y());
            values.put("z", block.z());
            values.put("data", block.data());
            blocks.add(values);
         }

         this.store.set(path + ".blocks", blocks);
      }

      for (Entry<String, InfiniteBackrooms.ProtectedRegion> entry : this.protectedRegions.entrySet()) {
         String path = "protected-regions." + entry.getKey();
         InfiniteBackrooms.ProtectedRegion region = entry.getValue();
         this.store.set(path + ".world", region.world());
         this.store.set(path + ".min-x", region.minX());
         this.store.set(path + ".min-y", region.minY());
         this.store.set(path + ".min-z", region.minZ());
         this.store.set(path + ".max-x", region.maxX());
         this.store.set(path + ".max-y", region.maxY());
         this.store.set(path + ".max-z", region.maxZ());
      }

      this.store.set("blind-region", this.blindRegion);

      try {
         File parent = this.storeFile.getParentFile();
         if (parent != null && !parent.exists() && !parent.mkdirs()) {
            this.plugin.getLogger().severe("Nie można utworzyć katalogu danych dla backrooms.");
            return false;
         } else {
            this.store.save(this.storeFile);
            return true;
         }
      } catch (IOException var9) {
         this.plugin.getLogger().severe("Nie można zapisać backrooms.yml: " + var9.getMessage());
         return false;
      }
   }

   private boolean saveGeneratorState() {
      YamlConfiguration savedState = new YamlConfiguration();
      savedState.set("version", 2);

      for (InfiniteBackrooms.Generator generator : this.generators.values()) {
         String path = "generators." + generator.id;
         savedState.set(path + ".template", generator.template);
         savedState.set(path + ".world", generator.world);
         savedState.set(path + ".direction", generator.direction.name());
         savedState.set(path + ".y", generator.y);
         savedState.set(path + ".trigger-y", generator.triggerY);
         savedState.set(path + ".anchor-x", generator.anchorX);
         savedState.set(path + ".anchor-z", generator.anchorZ);
         savedState.set(path + ".trigger-x", generator.triggerX);
         savedState.set(path + ".trigger-z", generator.triggerZ);
         savedState.set(path + ".trigger-offset-x", generator.triggerOffsetX);
         savedState.set(path + ".trigger-offset-z", generator.triggerOffsetZ);
         savedState.set(path + ".origin-progress", generator.originProgress);
         savedState.set(path + ".length", generator.sectionLength);
         savedState.set(path + ".boundary", generator.boundary);
      }

      for (InfiniteBackrooms.RoomCopy room : this.roomCopies.values()) {
         String path = "room-copies." + room.id;
         savedState.set(path + ".world", room.world);
         savedState.set(path + ".rendered", false);
         List<Map<String, Object>> blocks = new ArrayList<>(room.blocks.size());

         for (InfiniteBackrooms.RoomBlock roomBlock : room.blocks) {
            Map<String, Object> values = new HashMap<>();
            values.put("x", roomBlock.x());
            values.put("y", roomBlock.y());
            values.put("z", roomBlock.z());
            values.put("generated", roomBlock.generatedData());
            blocks.add(values);
         }

         savedState.set(path + ".blocks", blocks);
      }

      for (Entry<String, InfiniteBackrooms.GeneratedRoom> entry : this.generatedRooms.entrySet()) {
         String path = "generated-rooms." + entry.getKey();
         InfiniteBackrooms.GeneratedRoom room = entry.getValue();
         savedState.set(path + ".template", room.template());
         savedState.set(path + ".world", room.world());
         savedState.set(path + ".min-x", room.minX());
         savedState.set(path + ".min-y", room.minY());
         savedState.set(path + ".min-z", room.minZ());
         savedState.set(path + ".max-x", room.maxX());
         savedState.set(path + ".max-y", room.maxY());
         savedState.set(path + ".max-z", room.maxZ());
      }

      try {
         savedState.save(this.stateFile);
         return true;
      } catch (IOException var9) {
         this.plugin.getLogger().severe("Nie można zapisać backrooms-state.yml: " + var9.getMessage());
         return false;
      }
   }

   private record BlockPosition(int x, int y, int z) {
   }

   private record GeneratedRoom(String template, String world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
   }

   private static final class Generator {
      private final String id;
      private final String template;
      private final String world;
      private final InfiniteBackrooms.RoomDirection direction;
      private final int y;
      private final int triggerY;
      private int anchorX;
      private int anchorZ;
      private int triggerX;
      private int triggerZ;
      private final int triggerOffsetX;
      private final int triggerOffsetY;
      private final int triggerOffsetZ;
      private int originProgress;
      private final int sectionLength;
      private int boundary;

      Generator(
         String id,
         String template,
         String world,
         InfiniteBackrooms.RoomDirection direction,
         int y,
         int triggerY,
         int anchorX,
         int anchorZ,
         int triggerX,
         int triggerZ,
         int triggerOffsetX,
         int triggerOffsetY,
         int triggerOffsetZ,
         int originProgress,
         int sectionLength,
         int boundary
      ) {
         this.id = id;
         this.template = template;
         this.world = world;
         this.direction = direction;
         this.y = y;
         this.triggerY = triggerY;
         this.anchorX = anchorX;
         this.anchorZ = anchorZ;
         this.triggerX = triggerX;
         this.triggerZ = triggerZ;
         this.triggerOffsetX = triggerOffsetX;
         this.triggerOffsetY = triggerOffsetY;
         this.triggerOffsetZ = triggerOffsetZ;
         this.originProgress = originProgress;
         this.sectionLength = sectionLength;
         this.boundary = boundary;
      }
   }

   private record Placement(String world, int x, int y, int z, String data) {
   }

   private record ProtectedRegion(String world, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
   }

   private record RoomBlock(int x, int y, int z, String generatedData) {
   }

   private static final class RoomCopy {
      private final String id;
      private final String world;
      private final List<InfiniteBackrooms.RoomBlock> blocks = new ArrayList<>();

      RoomCopy(String id, String world) {
         this.id = id;
         this.world = world;
      }
   }

   private static enum RoomDirection {
      NORTH(0, -1),
      NORTHEAST(1, -1),
      EAST(1, 0),
      SOUTHEAST(1, 1),
      SOUTH(0, 1),
      SOUTHWEST(-1, 1),
      WEST(-1, 0),
      NORTHWEST(-1, -1);

      private final int x;
      private final int z;

      private RoomDirection(int x, int z) {
         this.x = x;
         this.z = z;
      }

      private static InfiniteBackrooms.RoomDirection parse(String value) {
         if (value != null && !value.isBlank() && !value.equalsIgnoreCase("look")) {
            String normalized = value.replace("-", "").replace("_", "").toUpperCase(Locale.ROOT);
            return valueOf(normalized);
         } else {
            return null;
         }
      }
   }

   private record Selection(Location first, Location second) {
   }

   private record StoredBlock(int x, int y, int z, String data) {
   }

   private record Template(
      int width,
      int height,
      int depth,
      String sourceWorld,
      int originX,
      int originY,
      int originZ,
      int variationChance,
      List<InfiniteBackrooms.StoredBlock> blocks
   ) {
   }

   private record WallColumn(int x, int y, int z, List<String> pattern) {
   }
}
