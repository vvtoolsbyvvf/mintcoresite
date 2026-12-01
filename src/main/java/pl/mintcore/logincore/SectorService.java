package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.WorldCreator;
import org.bukkit.World.Environment;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.minecart.ExplosiveMinecart;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.weather.ThunderChangeEvent;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

public final class SectorService implements Listener {
   private static final int MAX_WORLD_BORDER_SIZE = 59999968;
   private static final double BLOCK_PROTECTION_DISTANCE = 10.0;
   private static final double TNT_PROTECTION_DISTANCE = 10.0;
   private static final double TNT_PLACEMENT_PROTECTION_DISTANCE = 30.0;
   private static final double CROSSING_OFFSET = 5.0;
   private static final String SPAWN_WORLD = "SEKTORspawn";
   private final LoginCore plugin;
   private final File storeFile;
   private final YamlConfiguration store;
   private final Map<String, SectorService.Sector> sectors = new HashMap<>();
   private final Map<String, List<SectorService.PendingCrossing>> pendingCrossings = new HashMap<>();
   private final Set<UUID> teleporting = new HashSet<>();
   private final Set<String> preparingSectorEdges = new HashSet<>();
   private final Set<String> preGeneratedBorderAreas = new HashSet<>();
   private String baseWorld;
   private long baseSeed;
   private int size = 0;
   private int requestedWorldBorderSize;
   private int globalId = 1;
   private BukkitTask monitorTask;
   private BukkitTask unloadTask;

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP2"},
      justification = "The sector service is owned and coordinated by the plugin."
   )
   public SectorService(LoginCore plugin) {
      this.plugin = plugin;
      this.storeFile = new File(plugin.getDataFolder(), "sectors.yml");
      this.store = YamlConfiguration.loadConfiguration(this.storeFile);
      this.load();
      plugin.getServer().getPluginManager().registerEvents(this, plugin);
      this.monitorTask = Bukkit.getScheduler().runTaskTimer(plugin, this::monitorPlayers, 20L, 10L);
      this.unloadTask = Bukkit.getScheduler().runTaskTimer(plugin, this::unloadIdleWorlds, 1200L, 1200L);
      Bukkit.getScheduler().runTask(plugin, this::configureLoadedWorlds);
   }

   private long effectiveWorldBorderSize(int sectorSize) {
      return effectiveWorldBorderSize(sectorSize, this.requestedWorldBorderSize);
   }

   private static long effectiveWorldBorderSize(int sectorSize, int requestedBorderSize) {
      if (sectorSize < 1) {
         return 0L;
      } else if (requestedBorderSize < 1) {
         return sectorSize;
      } else {
         long sectors = ((long)requestedBorderSize + sectorSize - 1L) / sectorSize;
         return sectors * sectorSize;
      }
   }

   public boolean generate(Player player, long seed, int sectorSize, int worldBorderSize) {
      if (!isValidSectorSize(sectorSize)) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Rozmiar sektora musi wynosić od 30 do 59999968 bloków."));
         return false;
      }
      if (worldBorderSize < 1 || worldBorderSize > MAX_WORLD_BORDER_SIZE
         || effectiveWorldBorderSize(sectorSize, worldBorderSize) > MAX_WORLD_BORDER_SIZE) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nieprawidłowy worldborder lub po zaokrągleniu przekracza limit Minecrafta."));
         return false;
      }
      if (this.baseWorld != null && !this.baseWorld.equalsIgnoreCase("S1")) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Najpierw zresetuj obecną sieć sektorów."));
         return false;
      }

      World world = this.loadOrCreateSectorWorld("S1", seed, true);
      if (world == null) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się utworzyć ani załadować świata S1. Szczegóły zapisano w konsoli."));
         return false;
      }

      SectorService.Sector baseSector = this.sectors.values().stream()
         .filter(sector -> sector.id() == 1)
         .findFirst()
         .orElse(null);
      double centerX = baseSector == null ? world.getSpawnLocation().getX() : baseSector.centerX();
      double centerZ = baseSector == null ? world.getSpawnLocation().getZ() : baseSector.centerZ();
      this.baseWorld = world.getName();
      this.baseSeed = world.getSeed();
      this.size = sectorSize;
      this.requestedWorldBorderSize = worldBorderSize;
      this.globalId = Math.max(this.globalId, this.sectors.values().stream().mapToInt(SectorService.Sector::id).max().orElse(1));
      this.setSectorData(this.baseWorld, 1, centerX, centerZ);
      this.registerExistingSectorWorlds();

      for (SectorService.Sector sector : this.sectors.values()) {
         World sectorWorld = Bukkit.getWorld(sector.worldName());
         if (sectorWorld != null) {
            this.configureBorder(sectorWorld, sector.centerX(), sector.centerZ());
         }
      }

      Location spawn = this.safeTeleportLocation(world, centerX, centerZ);
      world.setSpawnLocation(spawn.getBlockX(), spawn.getBlockY(), spawn.getBlockZ());
      if (!player.teleport(spawn)) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Sieć sektorów została skonfigurowana, ale nie udało się przenieść na S1."));
         return false;
      }

      player.sendMessage(
         LoginListener.text(
            "&#2DFF00&l✔ <#5FFF3C>Skonfigurowano sektory: seed "
               + this.baseSeed
               + ", rozmiar "
               + this.size
               + ", worldborder "
               + this.getEffectiveWorldBorderSize()
               + "; wykryto "
               + this.sectors.size()
               + " sektorów. Istniejące światy zachowano."
         )
      );
      if (this.baseSeed != seed) {
         player.sendMessage(
            LoginListener.text(
               "&#FFF800&l⚠ <#FFFA3C>Świat S1 już istniał i zachował seed "
                  + this.baseSeed
                  + ", więc Minecraft zignorował wpisany seed "
                  + seed
                  + ". Użyj /sektory reset, a potem ponownie /sektory generate."
            )
         );
      }
      return true;
   }

   private static boolean isValidSectorSize(int sectorSize) {
      return sectorSize >= 30 && sectorSize <= 59999968;
   }

   public void shutdown() {
      if (this.monitorTask != null) {
         this.monitorTask.cancel();
      }

      if (this.unloadTask != null) {
         this.unloadTask.cancel();
      }

      this.teleporting.clear();
      this.pendingCrossings.clear();
      this.preparingSectorEdges.clear();
      this.preGeneratedBorderAreas.clear();
      this.save();
   }

   public void reload() {
      this.store.options().copyDefaults(true);
   }

   public boolean setBase(Player player) {
      if (this.baseWorld != null && !this.baseWorld.equalsIgnoreCase("S1") && this.sectors.values().stream().anyMatch(sector -> sector.id() > 1)) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Najpierw zresetuj istniejącą sieć sektorów."));
         return false;
      } else {
         World sourceWorld = player.getWorld();
         World world = this.loadOrCreateSectorWorld("S1", sourceWorld.getSeed(), true);
         if (world == null) {
            player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się utworzyć ani załadować świata S1. Szczegóły zapisano w konsoli."));
            return false;
         } else {
            SectorService.Sector existingBase = this.sectors.get("S1");
            boolean preservingNetwork = this.baseWorld != null && this.baseWorld.equalsIgnoreCase("S1") && existingBase != null;
            double centerX = preservingNetwork ? existingBase.centerX() : player.getLocation().getX();
            double centerZ = preservingNetwork ? existingBase.centerZ() : player.getLocation().getZ();
            this.baseWorld = world.getName();
            this.baseSeed = world.getSeed();
            if (!isValidSectorSize(this.size)) {
               this.size = this.defaultSectorSize();
            }

            if (!preservingNetwork) {
               this.sectors.clear();
               this.globalId = 1;
            }

            this.store.set("base-world", this.baseWorld);
            this.store.set("base-seed", this.baseSeed);
            this.store.set("size", this.size);
            this.store.set("global-id", this.globalId);
            this.save();
            this.setSectorData(this.baseWorld, 1, centerX, centerZ);
            this.configureBorder(world, centerX, centerZ);
            Location spawn = this.safeTeleportLocation(world, centerX, centerZ);
            world.setSpawnLocation(spawn.getBlockX(), spawn.getBlockY(), spawn.getBlockZ());
            UUID uuid = player.getUniqueId();
            this.teleporting.add(uuid);
            boolean teleported = player.teleport(spawn);
            this.teleporting.remove(uuid);
            if (!teleported) {
               player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Świat S1 utworzono, ale nie udało się przenieść na jego spawn."));
               return false;
            } else {
               return true;
            }
         }
      }
   }

   public boolean setSize(Player player, int borderSize) {
      if (borderSize >= 30 && borderSize <= 59999968) {
         if (this.effectiveWorldBorderSize(borderSize) > 59999968L) {
            player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Ustawiony worldborder byłby większy niż limit Minecrafta."));
            return false;
         } else {
            World world = this.baseWorld == null ? null : Bukkit.getWorld(this.baseWorld);
            if (world == null) {
               player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Najpierw skonfiguruj świat bazowy komendą /sektory spawn."));
               return false;
            } else {
               this.size = borderSize;
               this.globalId = Math.max(1, this.globalId);
               this.store.set("size", this.size);
               this.store.set("global-id", this.globalId);
               this.save();
               SectorService.Sector baseSector = this.sectors.get(this.baseWorld);
               double centerX = baseSector == null ? player.getLocation().getX() : baseSector.centerX();
               double centerZ = baseSector == null ? player.getLocation().getZ() : baseSector.centerZ();
               this.setSectorData(this.baseWorld, 1, centerX, centerZ);

               for (SectorService.Sector sector : this.sectors.values()) {
                  World sectorWorld = Bukkit.getWorld(sector.worldName());
                  if (sectorWorld != null) {
                     this.configureBorder(sectorWorld, sector.centerX(), sector.centerZ());
                  }
               }

               player.sendMessage(
                  LoginListener.text(
                     "&#2DFF00&l✔ <#5FFF3C>Ustawiono sektor S1, rozmiar "
                        + this.size
                        + " bloków, worldborder "
                        + this.getEffectiveWorldBorderSize()
                        + " i seed "
                        + this.baseSeed
                        + "."
                  )
               );
               return true;
            }
         }
      } else {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Rozmiar sektora musi wynosić od 30 do 59999968 bloków."));
         return false;
      }
   }

   public boolean setWorldBorder(CommandSender sender, int borderSize) {
      if (this.baseWorld != null && this.size >= 30) {
         if (borderSize >= 1 && borderSize <= 59999968) {
            if (effectiveWorldBorderSize(this.size, borderSize) > 59999968L) {
               sender.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Zaokrąglony worldborder przekroczyłby limit Minecrafta."));
               return false;
            } else {
               this.requestedWorldBorderSize = borderSize;
               this.save();

               for (SectorService.Sector sector : this.sectors.values()) {
                  World world = Bukkit.getWorld(sector.worldName());
                  if (world != null) {
                     this.configureBorder(world, sector.centerX(), sector.centerZ());
                  }
               }

               sender.sendMessage(
                  LoginListener.text(
                     "&#2DFF00&l✔ <#5FFF3C>Ustawiono worldborder na "
                        + this.getEffectiveWorldBorderSize()
                        + " bloków (żądano "
                        + borderSize
                        + ", rozmiar sektora "
                        + this.size
                        + ")."
                  )
               );
               return true;
            }
         } else {
            sender.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Worldborder musi wynosić od 1 do 59999968 bloków."));
            return false;
         }
      } else {
         sender.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Najpierw skonfiguruj sektory komendą /sektory spawn."));
         return false;
      }
   }

   public int getEffectiveWorldBorderSize() {
      return (int)Math.min(59999968L, this.effectiveWorldBorderSize(this.size));
   }

   public void randomTeleport(Player player) {
      if (this.size >= 30 && !this.sectors.isEmpty()) {
         if (this.teleporting.contains(player.getUniqueId())) {
            player.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Poczekaj na zakończenie obecnej teleportacji."));
         } else {
            List<SectorService.Sector> availableSectors = new ArrayList<>(this.sectors.values());
            SectorService.Sector randomSector = availableSectors.get(ThreadLocalRandom.current().nextInt(availableSectors.size()));
            double margin = Math.min(5.0, this.size / 4.0);
            double span = this.size - 2.0 * margin;
            double x = randomSector.centerX() - this.size / 2.0 + margin + ThreadLocalRandom.current().nextDouble(span);
            double z = randomSector.centerZ() - this.size / 2.0 + margin + ThreadLocalRandom.current().nextDouble(span);
            SectorService.Sector target = this.sectorAtCoordinates(x, z);
            if (target == null) {
               this.plugin.getLogger().warning("[MintCore] Wylosowane koordynaty nie należą do żadnego zapisanego sektora.");
               player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się znaleźć sektora dla wylosowanych koordynatów."));
            } else {
               World world = this.loadSectorWorld(target);
               if (world == null) {
                  player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie można załadować wylosowanego sektora."));
               } else {
                  UUID uuid = player.getUniqueId();
                  this.teleporting.add(uuid);
                  this.loadTeleportLocationAsync(world, x, z, location -> {
                     if (player.isOnline() && player.teleport(location)) {
                        player.setGameMode(GameMode.SURVIVAL);
                        player.playSound(location, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0F, 1.0F);
                        player.sendTitle("§a§l✔", "§aLosowa teleportacja do S" + target.id(), 5, 25, 5);
                        Bukkit.getScheduler().runTaskLater(this.plugin, () -> this.teleporting.remove(uuid), 20L);
                     } else {
                        this.teleporting.remove(uuid);
                        if (player.isOnline()) {
                           player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się wykonać losowej teleportacji."));
                        }
                     }
                  }, failure -> {
                     this.plugin.getLogger().warning("[MintCore] Nie udało się załadować chunków RTP w " + target.worldName() + ": " + failure.getMessage());
                     this.teleporting.remove(uuid);
                     if (player.isOnline()) {
                        player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się przygotować miejsca teleportacji."));
                     }
                  });
               }
            }
         }
      } else {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Brak dostępnych sektorów do losowej teleportacji."));
      }
   }

   public void sendStatus(CommandSender sender) {
      if (this.baseWorld == null) {
         sender.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Sektory nie są skonfigurowane. Użyj /mintcore sektory spawn."));
      } else {
         sender.sendMessage(
            LoginListener.text(
               "&#FFF800&l⚠ <#FFFA3C>S1: &f"
                  + this.baseWorld
                  + " &7| rozmiar: &f"
                  + this.size
                  + " &7| worldborder: &f"
                  + this.getEffectiveWorldBorderSize()
                  + " &7| sektory: &f"
                  + this.sectors.size()
                  + " &7| seed: &f"
                  + this.baseSeed
            )
         );
      }
   }

   public boolean teleport(Player player, String sectorName) {
      String idName = sectorName.trim().toUpperCase(Locale.ROOT);
      if (!idName.matches("S[0-9]+")) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Podaj nazwę sektora w formacie S1, S2, S3..."));
         return false;
      } else {
         int id;
         try {
            id = Integer.parseInt(idName.substring(1));
         } catch (NumberFormatException var9) {
            player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Numer sektora jest poza dozwolonym zakresem."));
            return false;
         }

         UUID uuid = player.getUniqueId();
         if (this.teleporting.contains(uuid)) {
            player.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Poczekaj na zakończenie obecnej teleportacji."));
            return true;
         } else {
            SectorService.Sector sector = this.sectors.values().stream().filter(entry -> entry.id() == id).findFirst().orElse(null);
            if (sector == null) {
               sector = this.createMissingSector(id);
               if (sector == null) {
                  player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się wygenerować sektora " + idName + "."));
                  return false;
               }
            }

            World world = this.loadSectorWorld(sector);
            if (world == null) {
               player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie można załadować świata sektora " + idName + "."));
               return false;
            } else {
               this.teleporting.add(uuid);
               player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 40, 0, false, false));
               Location location = this.safeTeleportLocation(world, sector.centerX(), sector.centerZ());
               Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
                  if (player.isOnline()) {
                     location.setYaw(player.getYaw());
                     location.setPitch(player.getPitch());
                     if (player.teleport(location)) {
                        player.setGameMode(GameMode.SURVIVAL);
                        player.playSound(location, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0F, 1.0F);
                        player.sendTitle("§a§l✔", "§aPrzeteleportowano do " + idName, 5, 25, 5);
                     } else {
                        player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się wykonać teleportacji do " + idName + "."));
                     }
                  }

                  Bukkit.getScheduler().runTaskLater(this.plugin, () -> this.teleporting.remove(uuid), 20L);
               }, 10L);
               return true;
            }
         }
      }
   }

   private SectorService.Sector createMissingSector(int id) {
      if (this.baseWorld != null && this.size >= 30 && id >= 2) {
         for (SectorService.Sector parent : this.sectors.values().stream().sorted(Comparator.comparingInt(SectorService.Sector::id).reversed()).toList()) {
            for (String direction : List.of("E", "S", "W", "N")) {
               if (!parent.links().containsKey(direction)) {
                  double[] center = this.neighborCenter(parent, direction);
                  boolean occupied = this.sectors
                     .values()
                     .stream()
                     .anyMatch(sector -> Math.abs(sector.centerX() - center[0]) < 0.01 && Math.abs(sector.centerZ() - center[1]) < 0.01);
                  if (!occupied) {
                     return this.createSectorInDirection(parent, direction, id);
                  }
               }
            }
         }

         return null;
      } else {
         return null;
      }
   }

   public void generateAll(Player player) {
      if (this.baseWorld != null && this.size >= 30) {
         player.sendMessage(
            LoginListener.text(
               "&#FFF800&l⚠ <#FFFA3C>Sektory są generowane dopiero przy przekraczaniu granicy; wstępne generowanie wszystkich zostało wyłączone."
            )
         );
      } else {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Najpierw użyj /mintcore sektory spawn i setrozmiar <liczba>."));
      }
   }

   public void reset(Player player) {
      Set<String> worldsToRemove = new HashSet<>();
      this.sectors.keySet().stream().filter(this::isSectorWorldName).forEach(worldsToRemove::add);
      if (this.baseWorld != null && this.isSectorWorldName(this.baseWorld)) {
         worldsToRemove.add(this.baseWorld);
      }
      Bukkit.getWorlds().stream().map(World::getName).filter(this::isSectorWorldName).forEach(worldsToRemove::add);

      Path worldContainer = this.plugin.getServer().getWorldContainer().toPath().toAbsolutePath().normalize();
      try (Stream<Path> entries = Files.list(worldContainer)) {
         entries.filter(Files::isDirectory)
            .map(path -> path.getFileName().toString())
            .filter(this::isSectorWorldName)
            .forEach(worldsToRemove::add);
      } catch (IOException exception) {
         this.plugin.getLogger().log(java.util.logging.Level.SEVERE, "Nie można odczytać katalogu światów podczas resetu sektorów.", exception);
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie można sprawdzić światów sektorów. Reset przerwano."));
         return;
      }

      if (worldsToRemove.isEmpty() && this.baseWorld == null && this.sectors.isEmpty()) {
         player.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Nie ma skonfigurowanych ani wygenerowanych sektorów."));
         return;
      }

      World safeWorld = Bukkit.getWorld(SPAWN_WORLD);
      if (safeWorld == null || worldsToRemove.contains(safeWorld.getName())) {
         safeWorld = Bukkit.getWorlds().stream().filter(world -> !worldsToRemove.contains(world.getName())).findFirst().orElse(null);
      }
      Location safeLocation = null;
      for (Player online : Bukkit.getOnlinePlayers()) {
         if (worldsToRemove.contains(online.getWorld().getName())) {
            if (safeWorld == null) {
               player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Brak bezpiecznego świata do przeniesienia graczy. Reset przerwano."));
               return;
            }
            if (safeLocation == null) {
               Location spawn = safeWorld.getSpawnLocation();
               safeLocation = this.safeTeleportLocation(safeWorld, spawn.getX(), spawn.getZ());
            }
            this.teleporting.add(online.getUniqueId());
            boolean teleported = online.teleport(safeLocation);
            this.teleporting.remove(online.getUniqueId());
            if (!teleported) {
               player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się przenieść graczy poza sektory. Reset przerwano."));
               return;
            }
         }
      }

      List<String> orderedWorlds = worldsToRemove.stream().sorted(Comparator.reverseOrder()).toList();
      for (String worldName : orderedWorlds) {
         World world = Bukkit.getWorld(worldName);
         if (world != null && !Bukkit.unloadWorld(world, true)) {
            this.plugin.getLogger().severe("[MintCore] Nie można wyładować świata sektora " + worldName + "; reset przerwany.");
            player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie można wyładować świata " + worldName + ". Reset przerwano."));
            return;
         }
      }
      for (String worldName : orderedWorlds) {
         if (!this.deleteSectorDirectory(worldName)) {
            player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się usunąć świata " + worldName + ". Reset przerwano."));
            return;
         }
      }

      this.preparingSectorEdges.clear();
      this.preGeneratedBorderAreas.clear();
      this.pendingCrossings.clear();
      this.teleporting.clear();
      this.sectors.clear();
      this.baseWorld = null;
      this.baseSeed = 0L;
      this.size = this.defaultSectorSize();
      this.requestedWorldBorderSize = 0;
      this.globalId = 1;
      this.save();
      player.sendMessage(LoginListener.text("&#2DFF00&l✔ <#5FFF3C>Zresetowano sieć sektorów i usunięto światy S1, S2 itd. Możesz teraz wygenerować ją z nowym seedem."));
   }

   public List<String> sectorNames() {
      List<String> names = this.sectors
         .values()
         .stream()
         .sorted(Comparator.comparingInt(SectorService.Sector::id))
         .map(sector -> "S" + sector.id())
         .distinct()
         .toList();
      if (!names.contains("S1") && this.baseWorld != null) {
         names = new ArrayList<>(names);
         names.add(0, "S1");
      }

      return names;
   }

   public boolean isConfigured() {
      return this.baseWorld != null && this.size >= 30;
   }

   private int defaultSectorSize() {
      int configuredSize = this.plugin.getConfig().getInt("sectors.default-size", 1000);
      if (!isValidSectorSize(configuredSize)) {
         this.plugin.getLogger().warning("sectors.default-size musi wynosić od 30 do 59999968; używam 1000.");
         return 1000;
      } else {
         return configuredSize;
      }
   }

   private void load() {
      this.baseWorld = this.store.getString("base-world");
      this.baseSeed = this.store.getLong("base-seed");
      this.size = this.store.contains("size") ? this.store.getInt("size") : this.defaultSectorSize();
      if (!isValidSectorSize(this.size)) {
         this.size = this.defaultSectorSize();
      }

      this.requestedWorldBorderSize = this.store.getInt("world-border-size", 0);
      this.globalId = this.store.getInt("global-id", 1);
      ConfigurationSection section = this.store.getConfigurationSection("sectors");
      if (section != null) {
         for (String worldName : section.getKeys(false)) {
            ConfigurationSection item = section.getConfigurationSection(worldName);
            if (item != null) {
               Map<String, String> links = new HashMap<>();
               ConfigurationSection linkSection = item.getConfigurationSection("links");
               if (linkSection != null) {
                  for (String direction : linkSection.getKeys(false)) {
                     String link = linkSection.getString(direction);
                     if (link != null) {
                        links.put(direction, link);
                     }
                  }
               }

               this.sectors
                  .put(worldName, new SectorService.Sector(worldName, item.getInt("id"), item.getDouble("center-x"), item.getDouble("center-z"), links));
            }
         }

         this.globalId = Math.max(this.globalId, this.sectors.values().stream().mapToInt(SectorService.Sector::id).max().orElse(1));
      }
   }

   private void save() {
      this.store.set("data-version", 1);
      this.store.set("base-world", this.baseWorld);
      this.store.set("base-seed", this.baseSeed);
      this.store.set("size", this.size);
      this.store.set("world-border-size", this.requestedWorldBorderSize);
      this.store.set("global-id", this.globalId);
      this.store.set("sectors", null);

      for (SectorService.Sector sector : this.sectors.values()) {
         String path = "sectors." + sector.worldName();
         this.store.set(path + ".id", sector.id());
         this.store.set(path + ".center-x", sector.centerX());
         this.store.set(path + ".center-z", sector.centerZ());

         for (Entry<String, String> link : sector.links().entrySet()) {
            this.store.set(path + ".links." + link.getKey(), link.getValue());
         }
      }

      try {
         Path file = this.storeFile.toPath();
         Files.createDirectories(file.getParent());
         Path temporaryFile = file.resolveSibling(this.storeFile.getName() + ".tmp");
         this.store.save(temporaryFile.toFile());

         try {
            Files.move(temporaryFile, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
         } catch (AtomicMoveNotSupportedException var6) {
            Files.move(temporaryFile, file, StandardCopyOption.REPLACE_EXISTING);
         }
      } catch (IOException var7) {
         this.plugin.getLogger().severe("Nie można zapisać sectors.yml: " + var7.getMessage());
      }
   }

   private void setSectorData(String worldName, int id, double centerX, double centerZ) {
      SectorService.Sector previous = this.sectors.get(worldName);
      Map<String, String> links = previous == null ? new HashMap<>() : new HashMap<>(previous.links());
      this.sectors.put(worldName, new SectorService.Sector(worldName, id, centerX, centerZ, links));
      this.save();
   }

   private SectorService.Sector sectorAt(World world) {
      return this.sectors.get(world.getName());
   }

   public String sectorName(World world) {
      if (world == null) {
         return "";
      }
      if (world.getName().equalsIgnoreCase(SPAWN_WORLD)) {
         return "SPAWN";
      }

      SectorService.Sector sector = this.sectorAt(world);
      return sector == null ? "" : "S" + sector.id();
   }

   private SectorService.Sector sectorAtCoordinates(double x, double z) {
      double halfSize = this.size / 2.0;
      return this.sectors
         .values()
         .stream()
         .filter(
            sector -> x >= sector.centerX() - halfSize
               && x < sector.centerX() + halfSize
               && z >= sector.centerZ() - halfSize
               && z < sector.centerZ() + halfSize
         )
         .min(Comparator.comparingInt(SectorService.Sector::id))
         .orElse(null);
   }

   private void configureBorder(World world, double centerX, double centerZ) {
      WorldBorder border = world.getWorldBorder();
      SectorService.Sector baseSector = this.baseWorld == null ? null : this.sectors.get(this.baseWorld);
      border.setCenter(baseSector == null ? centerX : baseSector.centerX(), baseSector == null ? centerZ : baseSector.centerZ());
      border.setSize(this.getEffectiveWorldBorderSize());
      border.setWarningDistance(16);
      border.setDamageAmount(0.1);
      border.setDamageBuffer(1.0);
      world.setKeepSpawnInMemory(false);
      if (this.plugin.getServer().getPluginManager().isPluginEnabled("Multiverse-Core")
         && !this.dispatchMultiverseCommand("gamerule set locatorBar false " + world.getName())) {
         this.plugin.getLogger().warning("[MintCore] Nie udało się wykonać mv gamerule dla " + world.getName() + ".");
      }
   }

   private double[] neighborCenter(SectorService.Sector source, String direction) {
      return switch (direction) {
         case "E" -> new double[]{source.centerX() + this.size, source.centerZ()};
         case "W" -> new double[]{source.centerX() - this.size, source.centerZ()};
         case "N" -> new double[]{source.centerX(), source.centerZ() - this.size};
         case "S" -> new double[]{source.centerX(), source.centerZ() + this.size};
         default -> new double[]{source.centerX(), source.centerZ()};
      };
   }

   private String sectorWorldName(int id) {
      return "S" + id;
   }

   private String opposite(String direction) {
      return switch (direction) {
         case "E" -> "W";
         case "W" -> "E";
         case "N" -> "S";
         case "S" -> "N";
         default -> "";
      };
   }

   private void monitorPlayers() {
      for (Player player : Bukkit.getOnlinePlayers()) {
         SectorService.Sector sector = this.sectorAt(player.getWorld());
         if (sector != null && this.size >= 30 && !this.teleporting.contains(player.getUniqueId())) {
            Location location = player.getLocation();
            double mapBorderDistance = this.mapBorderDistance(location);
            if (mapBorderDistance <= 50.0) {
               player.sendActionBar(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Zbliżasz się do granicy mapy."));
            }

            if (this.directionOutsideSector(location, sector) != null) {
               this.crossBorder(player, sector, location);
            } else {
               double distance = this.borderDistance(location, sector);
               if (!(distance > 50.0)) {
                  String direction = this.directionAtBorder(location, sector);
                  this.prepareAdjacentSector(sector, direction, location);
                  String preview = this.previewSector(sector, direction);
                  if (distance > 2.0) {
                     player.sendActionBar(
                        LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Zbliżasz się do granicy sektora " + preview + " (za " + Math.round(distance) + " bloków)")
                     );
                  } else {
                     this.crossBorder(player, sector, location);
                  }
               }
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onPlayerMove(PlayerMoveEvent event) {
      UUID uuid = event.getPlayer().getUniqueId();
      if (!this.teleporting.contains(uuid) && event.getTo() != null && this.sectorAt(event.getTo().getWorld()) != null) {
         Location destination = event.getTo();
         double destinationDistance = this.mapBorderDistance(destination);
         double currentDistance = this.mapBorderDistance(event.getFrom());
         if (destinationDistance < 0.0 && destinationDistance <= currentDistance) {
            event.setTo(event.getFrom());
            event.getPlayer().sendActionBar(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Zbliżasz się do granicy mapy."));
         } else {
            if (destinationDistance <= 50.0) {
               event.getPlayer().sendActionBar(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Zbliżasz się do granicy mapy."));
            }
         }
      }
   }

   private void crossBorder(Player player, SectorService.Sector source, Location location) {
      String direction = this.directionAtBorder(location, source);
      String edge = this.sectorEdgeKey(source, direction);
      SectorService.Sector target = this.sectors.get(source.links().get(direction));
      if (target != null && this.preGeneratedBorderAreas.contains(this.borderAreaKey(source, target, direction, location))) {
         this.teleportAcross(player, source, target, direction, location);
      } else {
         List<SectorService.PendingCrossing> waiting = this.pendingCrossings.computeIfAbsent(edge, key -> new ArrayList<>());
         waiting.add(new SectorService.PendingCrossing(player, location.clone()));
         this.teleporting.add(player.getUniqueId());
         this.prepareAdjacentSector(source, direction, location);
      }
   }

   private void prepareAdjacentSector(SectorService.Sector source, String direction, Location approach) {
      String edge = this.sectorEdgeKey(source, direction);
      SectorService.Sector sourceNow = this.sectors.get(source.worldName());
      SectorService.Sector targetNow = sourceNow == null ? null : this.sectors.get(sourceNow.links().get(direction));
      if (targetNow == null || !this.preGeneratedBorderAreas.contains(this.borderAreaKey(sourceNow, targetNow, direction, approach))) {
         if (this.preparingSectorEdges.add(edge)) {
            Bukkit.getScheduler()
               .runTaskLater(
                  this.plugin,
                  () -> {
                     SectorService.Sector currentSource = this.sectors.get(source.worldName());
                     if (currentSource == null) {
                        this.finishSectorPreparation(edge, null, null, direction, null, false);
                     } else {
                        String targetWorldName = currentSource.links().get(direction);
                        SectorService.Sector target = targetWorldName == null ? null : this.sectors.get(targetWorldName);
                        if (target == null) {
                           this.createAdjacentSector(currentSource, direction, approach, edge);
                        } else {
                           World world = this.loadSectorWorld(target);
                           if (world == null) {
                              this.finishSectorPreparation(
                                 edge, currentSource, target, direction, this.borderAreaKey(currentSource, target, direction, approach), false
                              );
                              return;
                           }

                           String area = this.borderAreaKey(currentSource, target, direction, approach);
                           this.preGenerateBorderChunks(
                              world,
                              currentSource,
                              target,
                              direction,
                              approach,
                              success -> this.finishSectorPreparation(edge, currentSource, target, direction, area, success)
                           );
                        }
                     }
                  },
                  1L
               );
         }
      }
   }

   private void createAdjacentSector(SectorService.Sector source, String direction, Location approach, String edge) {
      SectorService.Sector target = this.createAdjacentSectorNow(source, direction);
      if (target == null) {
         this.finishSectorPreparation(edge, source, null, direction, null, false);
      } else {
         World world = Bukkit.getWorld(target.worldName());
         String area = this.borderAreaKey(source, target, direction, approach);
         this.preGenerateBorderChunks(
            world, source, target, direction, approach, success -> this.finishSectorPreparation(edge, source, target, direction, area, success)
         );
      }
   }

   private SectorService.Sector createAdjacentSectorNow(SectorService.Sector source, String direction) {
      return this.createSectorInDirection(source, direction, this.nextSectorId());
   }

   private SectorService.Sector createSectorInDirection(SectorService.Sector source, String direction, int targetId) {
      if (this.sectors.values().stream().anyMatch(sector -> sector.id() == targetId)) {
         return null;
      } else {
         this.globalId = Math.max(this.globalId, targetId);
         String targetWorldName = this.sectorWorldName(targetId);
         this.store.set("global-id", this.globalId);
         this.save();
         World world = this.loadOrCreateSectorWorld(targetWorldName, this.baseSeed, true);
         if (world == null) {
            return null;
         } else {
            double[] center = this.neighborCenter(source, direction);
            this.configureBorder(world, center[0], center[1]);
            Map<String, String> targetLinks = new HashMap<>();
            targetLinks.put(this.opposite(direction), source.worldName());
            SectorService.Sector target = new SectorService.Sector(targetWorldName, targetId, center[0], center[1], targetLinks);
            this.sectors.put(targetWorldName, target);
            SectorService.Sector currentSource = this.sectors.get(source.worldName());
            Map<String, String> sourceLinks = currentSource == null ? new HashMap<>() : new HashMap<>(currentSource.links());
            sourceLinks.put(direction, targetWorldName);
            this.sectors.put(source.worldName(), new SectorService.Sector(source.worldName(), source.id(), source.centerX(), source.centerZ(), sourceLinks));
            this.save();
            return target;
         }
      }
   }

   private void finishSectorPreparation(String edge, SectorService.Sector source, SectorService.Sector target, String direction, String area, boolean success) {
      this.preparingSectorEdges.remove(edge);
      if (success && area != null) {
         this.preGeneratedBorderAreas.add(area);
      } else if (target != null) {
         this.plugin
            .getLogger()
            .warning("[MintCore] Nie udało się wstępnie wygenerować chunków sektora " + edge + "; teleportacja spróbuje załadować wymagany chunk osobno.");
      }

      List<SectorService.PendingCrossing> waiting = this.pendingCrossings.remove(edge);
      if (waiting != null) {
         if (source != null && target != null) {
            Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
               SectorService.Sector currentSource = this.sectors.get(source.worldName());
               SectorService.Sector currentTarget = this.sectors.get(target.worldName());
               if (currentSource != null && currentTarget != null) {
                  for (SectorService.PendingCrossing crossingx : waiting) {
                     if (crossingx.player().isOnline()) {
                        this.teleportAcross(crossingx.player(), currentSource, currentTarget, direction, crossingx.location());
                     } else {
                        this.teleporting.remove(crossingx.player().getUniqueId());
                     }
                  }
               } else {
                  for (SectorService.PendingCrossing crossingx : waiting) {
                     this.teleporting.remove(crossingx.player().getUniqueId());
                  }
               }
            }, 1L);
         } else {
            for (SectorService.PendingCrossing crossing : waiting) {
               this.teleporting.remove(crossing.player().getUniqueId());
               if (crossing.player().isOnline()) {
                  crossing.player().sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się przygotować sektora docelowego."));
               }
            }
         }
      }
   }

   private String sectorEdgeKey(SectorService.Sector sector, String direction) {
      return sector.worldName() + "|" + direction;
   }

   private String borderAreaKey(SectorService.Sector source, SectorService.Sector target, String direction, Location approach) {
      double[] coordinates = this.targetCoordinates(source, target, direction, approach);
      int chunkX = (int)Math.floor(coordinates[0]) >> 4;
      int chunkZ = (int)Math.floor(coordinates[1]) >> 4;
      return this.sectorEdgeKey(source, direction) + "|" + chunkX + "|" + chunkZ;
   }

   private void preGenerateBorderChunks(
      World world, SectorService.Sector source, SectorService.Sector target, String direction, Location approach, Consumer<Boolean> completion
   ) {
      double[] coordinates = this.targetCoordinates(source, target, direction, approach);
      int centerChunkX = (int)Math.floor(coordinates[0]) >> 4;
      int centerChunkZ = (int)Math.floor(coordinates[1]) >> 4;
      int minChunkX = (int)Math.floor((target.centerX() - this.size / 2.0 + 1.0) / 16.0);
      int maxChunkX = (int)Math.floor((target.centerX() + this.size / 2.0 - 1.0) / 16.0);
      int minChunkZ = (int)Math.floor((target.centerZ() - this.size / 2.0 + 1.0) / 16.0);
      int maxChunkZ = (int)Math.floor((target.centerZ() + this.size / 2.0 - 1.0) / 16.0);
      List<CompletableFuture<Chunk>> chunks = new ArrayList<>();
      Set<Long> scheduledChunks = new HashSet<>();

      for (int offsetX = -2; offsetX <= 2; offsetX++) {
         for (int offsetZ = -2; offsetZ <= 2; offsetZ++) {
            int chunkX = Math.max(minChunkX, Math.min(maxChunkX, centerChunkX + offsetX));
            int chunkZ = Math.max(minChunkZ, Math.min(maxChunkZ, centerChunkZ + offsetZ));
            long chunkKey = (long)chunkX << 32 ^ chunkZ & 4294967295L;
            if (scheduledChunks.add(chunkKey)) {
               chunks.add(world.getChunkAtAsync(chunkX, chunkZ, true, true));
            }
         }
      }

      CompletableFuture.allOf(chunks.toArray(CompletableFuture[]::new)).whenComplete((ignored, failure) -> {
         if (this.plugin.isEnabled()) {
            Bukkit.getScheduler().runTask(this.plugin, () -> completion.accept(failure == null));
         }
      });
   }

   private void teleportAcross(Player player, SectorService.Sector source, SectorService.Sector target, String direction, Location oldLocation) {
      UUID uuid = player.getUniqueId();
      this.teleporting.add(uuid);
      World targetWorld = this.loadSectorWorld(target);
      if (targetWorld == null) {
         this.teleporting.remove(uuid);
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie można załadować sektora docelowego."));
      } else {
         double[] coordinates = this.targetCoordinates(source, target, direction, oldLocation);
         player.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 40, 0, false, false));
         this.loadTeleportLocationAsync(targetWorld, coordinates[0], coordinates[1], targetLocation -> {
            if (player.isOnline()) {
               targetLocation.setYaw(player.getYaw());
               targetLocation.setPitch(player.getPitch());
               if (player.teleport(targetLocation)) {
                  player.playSound(targetLocation, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0F, 1.0F);
                  player.sendTitle("§a§l✔", "§aPrzeszedłeś do S" + target.id(), 5, 25, 5);
               } else {
                  player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się przenieść do sektora docelowego."));
               }
            }

            Bukkit.getScheduler().runTaskLater(this.plugin, () -> this.teleporting.remove(uuid), 20L);
         }, failure -> {
            this.plugin.getLogger().warning("[MintCore] Nie udało się załadować chunków sektora " + target.worldName() + ": " + failure.getMessage());
            this.teleporting.remove(uuid);
            if (player.isOnline()) {
               player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się przygotować chunków sektora docelowego."));
            }
         });
      }
   }

   private double[] targetCoordinates(SectorService.Sector source, SectorService.Sector target, String direction, Location oldLocation) {
      double halfSize = this.size / 2.0;
      double maxOffset = halfSize - 5.0;
      double relativeX = Math.max(-maxOffset, Math.min(maxOffset, oldLocation.getX() - source.centerX()));
      double relativeZ = Math.max(-maxOffset, Math.min(maxOffset, oldLocation.getZ() - source.centerZ()));

      return switch (direction) {
         case "E" -> new double[]{target.centerX() - halfSize + 5.0, target.centerZ() + relativeZ};
         case "W" -> new double[]{target.centerX() + halfSize - 5.0, target.centerZ() + relativeZ};
         case "N" -> new double[]{target.centerX() + relativeX, target.centerZ() + halfSize - 5.0};
         default -> new double[]{target.centerX() + relativeX, target.centerZ() - halfSize + 5.0};
      };
   }

   private void loadTeleportLocationAsync(World world, double x, double z, Consumer<Location> onLoaded, Consumer<Throwable> onFailure) {
      int chunkX = (int)Math.floor(x) >> 4;
      int chunkZ = (int)Math.floor(z) >> 4;
      world.getChunkAtAsync(chunkX, chunkZ, true, true).whenComplete((chunk, failure) -> {
         if (this.plugin.isEnabled()) {
            Bukkit.getScheduler().runTask(this.plugin, () -> {
               if (failure != null) {
                  onFailure.accept(failure);
               } else {
                  onLoaded.accept(this.safeTeleportLocation(world, x, z));
               }
            });
         }
      });
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onTeleport(PlayerTeleportEvent event) {
      UUID uuid = event.getPlayer().getUniqueId();
      if (!this.teleporting.contains(uuid) && this.size >= 30) {
         Location destination = event.getTo();
         if (destination != null && destination.getWorld() != null) {
            SectorService.Sector sector = this.sectorAt(destination.getWorld());
            if (sector != null) {
               if (!this.isInsideMapBorder(destination)) {
                  event.setCancelled(true);
                  event.getPlayer().sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Nie możesz przekroczyć granicy mapy."));
               } else {
                  Location corrected = destination.clone();
                  SectorService.Sector coordinateTarget = this.sectorAtCoordinates(destination.getX(), destination.getZ());
                  if (coordinateTarget != null) {
                     if (coordinateTarget.worldName().equals(sector.worldName())) {
                        event.setTo(corrected);
                     } else {
                        World targetWorld = this.loadSectorWorld(coordinateTarget);
                        if (targetWorld == null) {
                           this.plugin
                              .getLogger()
                              .warning("[MintCore] Nie można załadować sektora " + coordinateTarget.worldName() + " dla współrzędnych teleportu.");
                           event.setCancelled(true);
                           event.getPlayer().sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie można załadować sektora docelowego."));
                        } else {
                           corrected.setWorld(targetWorld);
                           event.setTo(corrected);
                        }
                     }
                  } else {
                     event.setCancelled(true);
                     Player player = event.getPlayer();
                     if (this.teleporting.add(player.getUniqueId())) {
                        SectorService.Sector baseSector = this.baseWorld == null ? null : this.sectors.get(this.baseWorld);
                        if (baseSector == null) {
                           this.failCoordinateTeleport(player, "Nie można ustalić bazowego sektora mapy.");
                        } else {
                           double targetCenterX = this.sectorCenterForCoordinate(destination.getX(), baseSector.centerX());
                           double targetCenterZ = this.sectorCenterForCoordinate(destination.getZ(), baseSector.centerZ());
                           Bukkit.getScheduler()
                              .runTask(this.plugin, () -> this.advanceCoordinateTeleport(player, sector.worldName(), corrected, targetCenterX, targetCenterZ));
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private double sectorCenterForCoordinate(double coordinate, double baseCenter) {
      double cell = Math.floor((coordinate - baseCenter + this.size / 2.0) / this.size);
      return baseCenter + cell * this.size;
   }

   private void advanceCoordinateTeleport(Player player, String currentWorldName, Location destination, double targetCenterX, double targetCenterZ) {
      if (!player.isOnline()) {
         this.teleporting.remove(player.getUniqueId());
      } else {
         SectorService.Sector current = this.sectors.get(currentWorldName);
         if (current == null) {
            this.failCoordinateTeleport(player, "Sektor trasy nie jest zapisany.");
         } else {
            boolean reachedX = Math.abs(current.centerX() - targetCenterX) < 0.01;
            boolean reachedZ = Math.abs(current.centerZ() - targetCenterZ) < 0.01;
            if (reachedX && reachedZ) {
               World world = this.loadSectorWorld(current);
               if (world == null) {
                  this.failCoordinateTeleport(player, "Nie można załadować sektora " + current.worldName() + ".");
               } else {
                  this.loadTeleportLocationAsync(world, destination.getX(), destination.getZ(), location -> {
                     location.setYaw(destination.getYaw());
                     location.setPitch(destination.getPitch());
                     if (player.isOnline() && player.teleport(location)) {
                        player.playSound(location, Sound.ENTITY_ENDERMAN_TELEPORT, 1.0F, 1.0F);
                        Bukkit.getScheduler().runTaskLater(this.plugin, () -> this.teleporting.remove(player.getUniqueId()), 20L);
                     } else {
                        this.failCoordinateTeleport(player, "Nie udało się wykonać teleportacji.");
                     }
                  }, failure -> {
                     this.plugin.getLogger().warning("[MintCore] Nie udało się załadować miejsca teleportacji: " + failure.getMessage());
                     this.failCoordinateTeleport(player, "Nie udało się przygotować miejsca teleportacji.");
                  });
               }
            } else {
               String direction;
               if (!reachedX) {
                  direction = current.centerX() < targetCenterX ? "E" : "W";
               } else {
                  direction = current.centerZ() < targetCenterZ ? "S" : "N";
               }

               String edge = this.sectorEdgeKey(current, direction);
               SectorService.Sector next = this.sectors.get(current.links().get(direction));
               if (next == null) {
                  if (this.preparingSectorEdges.contains(edge)) {
                     Bukkit.getScheduler()
                        .runTaskLater(
                           this.plugin, () -> this.advanceCoordinateTeleport(player, currentWorldName, destination, targetCenterX, targetCenterZ), 2L
                        );
                     return;
                  }

                  this.preparingSectorEdges.add(edge);

                  try {
                     next = this.createAdjacentSectorNow(current, direction);
                  } finally {
                     this.preparingSectorEdges.remove(edge);
                  }

                  if (next == null) {
                     this.failCoordinateTeleport(player, "Nie udało się przygotować sektora docelowego.");
                     return;
                  }
               }

               String nextWorldName = next.worldName();
               Bukkit.getScheduler()
                  .runTaskLater(this.plugin, () -> this.advanceCoordinateTeleport(player, nextWorldName, destination, targetCenterX, targetCenterZ), 1L);
            }
         }
      }
   }

   private void failCoordinateTeleport(Player player, String reason) {
      this.teleporting.remove(player.getUniqueId());
      if (player.isOnline()) {
         this.plugin.getLogger().warning("[MintCore] " + reason);
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>" + reason));
      }
   }

   private String directionOutsideSector(Location location, SectorService.Sector sector) {
      double halfSize = this.size / 2.0;
      double west = sector.centerX() - halfSize - location.getX();
      double east = location.getX() - (sector.centerX() + halfSize);
      double north = sector.centerZ() - halfSize - location.getZ();
      double south = location.getZ() - (sector.centerZ() + halfSize);
      double furthest = Math.max(Math.max(west, east), Math.max(north, south));
      if (furthest <= 0.0) {
         return null;
      } else if (west >= east && west >= north && west >= south) {
         return "W";
      } else if (east >= north && east >= south) {
         return "E";
      } else {
         return north >= south ? "N" : "S";
      }
   }

   private World loadSectorWorld(SectorService.Sector sector) {
      World world = this.loadOrCreateSectorWorld(sector.worldName(), this.baseSeed, true);
      if (world != null) {
         this.configureBorder(world, sector.centerX(), sector.centerZ());
      }

      return world;
   }

   boolean knowsSectorWorld(String worldName) {
      return this.sectors.containsKey(worldName);
   }

   World loadSavedSectorWorld(String worldName) {
      SectorService.Sector sector = this.sectors.get(worldName);
      return sector == null ? null : this.loadSectorWorld(sector);
   }

   private Location safeTeleportLocation(World world, double x, double z) {
      world.getChunkAt((int)Math.floor(x) >> 4, (int)Math.floor(z) >> 4).load();
      Block block = world.getHighestBlockAt((int)Math.floor(x), (int)Math.floor(z), HeightMap.MOTION_BLOCKING_NO_LEAVES);
      double y = block.getY() + 1.0;
      if (block.isLiquid()) {
         y = Math.max(64.0, block.getY() + 1.0);
      }

      return new Location(world, x, y, z);
   }

   private double borderDistance(Location location, SectorService.Sector sector) {
      double minX = sector.centerX() - this.size / 2.0;
      double maxX = sector.centerX() + this.size / 2.0;
      double minZ = sector.centerZ() - this.size / 2.0;
      double maxZ = sector.centerZ() + this.size / 2.0;
      double distanceX = Math.min(Math.abs(location.getX() - minX), Math.abs(maxX - location.getX()));
      double distanceZ = Math.min(Math.abs(location.getZ() - minZ), Math.abs(maxZ - location.getZ()));
      return Math.min(distanceX, distanceZ);
   }

   private double mapBorderDistance(Location location) {
      SectorService.Sector baseSector = this.baseWorld == null ? null : this.sectors.get(this.baseWorld);
      if (baseSector == null) {
         return Double.POSITIVE_INFINITY;
      } else {
         double halfSize = this.getEffectiveWorldBorderSize() / 2.0;
         double x = Math.min(location.getX() - (baseSector.centerX() - halfSize), baseSector.centerX() + halfSize - location.getX());
         double z = Math.min(location.getZ() - (baseSector.centerZ() - halfSize), baseSector.centerZ() + halfSize - location.getZ());
         return Math.min(x, z);
      }
   }

   private boolean isInsideMapBorder(Location location) {
      return this.mapBorderDistance(location) >= 0.0;
   }

   private String directionAtBorder(Location location, SectorService.Sector sector) {
      String outsideDirection = this.directionOutsideSector(location, sector);
      if (outsideDirection != null) {
         return outsideDirection;
      } else {
         double distanceWest = Math.abs(location.getX() - (sector.centerX() - this.size / 2.0));
         double distanceEast = Math.abs(sector.centerX() + this.size / 2.0 - location.getX());
         double distanceNorth = Math.abs(location.getZ() - (sector.centerZ() - this.size / 2.0));
         double distanceSouth = Math.abs(sector.centerZ() + this.size / 2.0 - location.getZ());
         double minimum = Math.min(Math.min(distanceWest, distanceEast), Math.min(distanceNorth, distanceSouth));
         if (minimum == distanceWest) {
            return "W";
         } else if (minimum == distanceEast) {
            return "E";
         } else {
            return minimum == distanceNorth ? "N" : "S";
         }
      }
   }

   private String previewSector(SectorService.Sector sector, String direction) {
      String worldName = sector.links().get(direction);
      if (worldName != null) {
         SectorService.Sector target = this.sectors.get(worldName);
         return target == null ? "S?" : "S" + target.id();
      } else {
         return "S" + this.nextSectorId();
      }
   }

   private int nextSectorId() {
      for (Map.Entry<Integer, String> existing : this.existingSectorWorlds().entrySet()) {
         boolean registered = this.sectors.values().stream().anyMatch(sector -> sector.id() == existing.getKey());
         if (!registered) {
            return existing.getKey();
         }
      }

      int candidate = Math.max(this.globalId, this.sectors.values().stream().mapToInt(SectorService.Sector::id).max().orElse(1)) + 1;
      Map<Integer, String> existingWorlds = this.existingSectorWorlds();
      while (existingWorlds.containsKey(candidate) || this.isSectorIdRegistered(candidate)) {
         candidate++;
      }
      return candidate;
   }

   private boolean isSectorIdRegistered(int id) {
      return this.sectors.values().stream().anyMatch(sector -> sector.id() == id);
   }

   private void registerExistingSectorWorlds() {
      if (this.baseWorld == null || this.size < 30 || !this.sectors.containsKey(this.baseWorld)) {
         return;
      }

      boolean changed = false;
      for (Map.Entry<Integer, String> existing : this.existingSectorWorlds().entrySet()) {
         int id = existing.getKey();
         String worldName = existing.getValue();
         if (id <= 1 || this.isSectorIdRegistered(id)) {
            continue;
         }

         SectorService.Sector parent = null;
         String directionForTarget = null;
         double[] center = null;
         for (SectorService.Sector candidate : this.sectors.values().stream()
            .sorted(Comparator.comparingInt(SectorService.Sector::id).reversed()).toList()) {
            for (String direction : List.of("E", "S", "W", "N")) {
               if (candidate.links().containsKey(direction)) {
                  continue;
               }

               double[] possibleCenter = this.neighborCenter(candidate, direction);
               boolean occupied = this.sectors.values().stream().anyMatch(sector ->
                  Math.abs(sector.centerX() - possibleCenter[0]) < 0.01
                     && Math.abs(sector.centerZ() - possibleCenter[1]) < 0.01
               );
               if (!occupied) {
                  parent = candidate;
                  directionForTarget = direction;
                  center = possibleCenter;
                  break;
               }
            }
            if (parent != null) {
               break;
            }
         }

         if (parent == null || center == null || directionForTarget == null) {
            this.plugin.getLogger().warning("[MintCore] Nie można przypisać istniejącego świata sektora " + worldName + " do sieci.");
            continue;
         }

         Map<String, String> newLinks = new HashMap<>();
         newLinks.put(this.opposite(directionForTarget), parent.worldName());
         this.sectors.put(worldName, new SectorService.Sector(worldName, id, center[0], center[1], newLinks));
         Map<String, String> parentLinks = new HashMap<>(parent.links());
         parentLinks.put(directionForTarget, worldName);
         this.sectors.put(parent.worldName(), new SectorService.Sector(
            parent.worldName(), parent.id(), parent.centerX(), parent.centerZ(), parentLinks
         ));
         World world = Bukkit.getWorld(worldName);
         if (world != null) {
            this.configureBorder(world, center[0], center[1]);
         }
         this.globalId = Math.max(this.globalId, id);
         changed = true;
      }

      if (changed) {
         this.save();
      }
   }

   private Map<Integer, String> existingSectorWorlds() {
      Map<Integer, String> worlds = new java.util.TreeMap<>();
      for (World world : Bukkit.getWorlds()) {
         this.addExistingSectorWorld(worlds, world.getName());
      }

      Path worldContainer = this.plugin.getServer().getWorldContainer().toPath().toAbsolutePath().normalize();
      try (Stream<Path> entries = Files.list(worldContainer)) {
         entries.filter(Files::isDirectory)
            .map(path -> path.getFileName().toString())
            .forEach(worldName -> this.addExistingSectorWorld(worlds, worldName));
      } catch (IOException exception) {
         this.plugin.getLogger().warning("[MintCore] Nie można sprawdzić istniejących światów sektorów: " + exception.getMessage());
      }
      return worlds;
   }

   private void addExistingSectorWorld(Map<Integer, String> worlds, String worldName) {
      if (!worldName.matches("(?i)S[0-9]+")) {
         return;
      }

      try {
         int id = Integer.parseInt(worldName.substring(1));
         if (id >= 2) {
            worlds.putIfAbsent(id, worldName);
         }
      } catch (NumberFormatException exception) {
         this.plugin.getLogger().warning("[MintCore] Pominięto nieprawidłową nazwę świata sektora: " + worldName);
      }
   }

   private World loadOrCreateSectorWorld(String worldName, long seed, boolean createIfMissing) {
      if (!worldName.matches("[A-Za-z0-9_-]+")) {
         this.plugin.getLogger().warning("[MintCore] Nieprawidłowa nazwa świata sektora: " + worldName);
         return null;
      }

      World world = Bukkit.getWorld(worldName);
      if (world != null) {
         return world;
      }

      Path worldContainer = this.plugin.getServer().getWorldContainer().toPath().toAbsolutePath().normalize();
      Path worldFolder = worldContainer.resolve(worldName).normalize();
      if (!worldContainer.equals(worldFolder.getParent())) {
         this.plugin.getLogger().warning("[MintCore] Ścieżka świata sektora jest poza katalogiem światów.");
         return null;
      }
      if (!Files.isDirectory(worldFolder) && !createIfMissing) {
         return null;
      }

      try {
         world = Bukkit.createWorld(new WorldCreator(worldName).seed(seed).environment(Environment.NORMAL));
      } catch (IllegalArgumentException | IllegalStateException exception) {
         this.plugin.getLogger().log(java.util.logging.Level.SEVERE, "[MintCore] Nie można utworzyć ani załadować świata sektora " + worldName + ".", exception);
         return null;
      }
      if (world == null) {
         this.plugin.getLogger().warning("[MintCore] Bukkit nie utworzył ani nie załadował świata sektora " + worldName + ".");
      }
      return world;
   }

   private boolean dispatchMultiverseCommand(String arguments) {
      return !this.plugin.getServer().getPluginManager().isPluginEnabled("Multiverse-Core")
         ? false
         : Bukkit.dispatchCommand(this.plugin.getServer().getConsoleSender(), "mv " + arguments);
   }

   private void configureLoadedWorlds() {
      World spawnWorld = Bukkit.getWorld("SEKTORspawn");
      if (spawnWorld != null) {
         this.configureSpawnWorld(spawnWorld);
      }

      this.registerExistingSectorWorlds();

      if (this.size >= 30) {
         for (SectorService.Sector sector : this.sectors.values()) {
            World world = Bukkit.getWorld(sector.worldName());
            if (world != null) {
               this.configureBorder(world, sector.centerX(), sector.centerZ());
            }
         }
      }
   }

   private void configureSpawnWorld(World world) {
      world.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
      world.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
      world.setTime(1000L);
      world.setStorm(false);
      world.setThundering(false);
   }

   @EventHandler
   public void onWorldLoad(WorldLoadEvent event) {
      if (isSpawnWorld(event.getWorld().getName())) {
         this.configureSpawnWorld(event.getWorld());
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onSpawnWeatherChange(WeatherChangeEvent event) {
      if (isSpawnWorld(event.getWorld().getName()) && event.toWeatherState()) {
         event.setCancelled(true);
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onSpawnThunderChange(ThunderChangeEvent event) {
      if (isSpawnWorld(event.getWorld().getName()) && event.toThunderState()) {
         event.setCancelled(true);
      }
   }

   private void unloadIdleWorlds() {
      for (SectorService.Sector sector : this.sectors.values()) {
         if (sector.id() != 1 && !sector.worldName().equals(this.baseWorld)) {
            World world = Bukkit.getWorld(sector.worldName());
            if (world != null && world.getPlayers().isEmpty()) {
               if (Bukkit.getWorld(sector.worldName()) != null) {
                  Bukkit.unloadWorld(world, true);
               }
            }
         }
      }
   }

   private boolean isNearSectorBorder(Location location) {
      return this.isWithinBorderDistance(location, 10.0);
   }

   private boolean isWithinBorderDistance(Location location, double distance) {
      SectorService.Sector sector = this.sectorAt(location.getWorld());
      return sector != null && this.borderDistance(location, sector) <= distance;
   }

   private boolean isSectorWorld(String worldName) {
      return this.sectors.containsKey(worldName);
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent event) {
      Player player = event.getPlayer();
      this.teleporting.remove(player.getUniqueId());
      if (isSpawnWorld(player.getWorld().getName())) {
         this.enterSectorSpawn(player);
      }
   }

   @EventHandler
   public void onWorldChange(PlayerChangedWorldEvent event) {
      Player player = event.getPlayer();
      boolean wasSpawn = isSpawnWorld(event.getFrom().getName());
      boolean isSpawn = isSpawnWorld(player.getWorld().getName());
      if (!wasSpawn && isSpawn) {
         this.enterSectorSpawn(player);
      } else if (wasSpawn && !isSpawn) {
         this.leaveSectorSpawn(player);
      }
   }

   private void enterSectorSpawn(Player player) {
      String modePath = this.spawnReturnGameModePath(player);
      if (!this.store.contains(modePath)) {
         this.store.set(modePath, player.getGameMode().name());
         this.save();
      }

      GameMode spawnMode = this.configuredSpawnGameMode();
      Bukkit.getScheduler().runTask(this.plugin, () -> {
         if (player.isOnline() && isSpawnWorld(player.getWorld().getName())) {
            player.setGameMode(spawnMode);
         }
      });
   }

   private void leaveSectorSpawn(Player player) {
      String modePath = this.spawnReturnGameModePath(player);
      this.store.set(modePath, null);
      this.save();
      Bukkit.getScheduler().runTask(this.plugin, () -> {
         if (player.isOnline() && !isSpawnWorld(player.getWorld().getName())) {
            player.setGameMode(GameMode.SURVIVAL);
         }
      });
   }

   private GameMode configuredSpawnGameMode() {
      String configured = this.plugin.getConfig().getString("sectors.spawn-game-mode", "ADVENTURE");

      try {
         return GameMode.valueOf(configured.toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException var3) {
         this.plugin.getLogger().warning("Nieprawidłowy sectors.spawn-game-mode: " + configured + "; używam ADVENTURE.");
         return GameMode.ADVENTURE;
      }
   }

   private String spawnReturnGameModePath(Player player) {
      return "spawn-return-game-modes." + player.getUniqueId();
   }

   static boolean isSpawnWorld(String worldName) {
      return worldName != null && "SEKTORspawn".equalsIgnoreCase(worldName);
   }

   @EventHandler
   public void onBlockPlace(BlockPlaceEvent event) {
      Location location = event.getBlockPlaced().getLocation();
      if (event.getBlockPlaced().getType() == Material.TNT && this.isWithinBorderDistance(location, 30.0)) {
         event.setCancelled(true);
         event.getPlayer().sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie możesz stawiać TNT bliżej niż 30 kratek od granicy sektora."));
      } else {
         if (this.isNearSectorBorder(event.getBlock().getLocation())) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Jesteś za blisko granicy sektora (limit 10 kratek)."));
         }
      }
   }

   @EventHandler
   public void onBlockBreak(BlockBreakEvent event) {
      if (this.isNearSectorBorder(event.getBlock().getLocation())) {
         event.setCancelled(true);
         event.getPlayer().sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Jesteś za blisko granicy sektora (limit 10 kratek)."));
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onTntMinecartPlace(PlayerInteractEvent event) {
      if (event.getAction() == Action.RIGHT_CLICK_BLOCK
         && event.getClickedBlock() != null
         && event.getItem() != null
         && event.getItem().getType() == Material.TNT_MINECART) {
         if (this.isWithinBorderDistance(event.getClickedBlock().getLocation(), 30.0)) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie możesz stawiać TNT minecart bliżej niż 30 kratek od granicy sektora."));
         }
      }
   }

   @EventHandler
   public void onBucketEmpty(PlayerBucketEmptyEvent event) {
      if (this.isNearSectorBorder(event.getBlock().getLocation())) {
         event.setCancelled(true);
      }
   }

   @EventHandler
   public void onBucketFill(PlayerBucketFillEvent event) {
      if (this.isNearSectorBorder(event.getBlock().getLocation())) {
         event.setCancelled(true);
      }
   }

   @EventHandler
   public void onFlow(BlockFromToEvent event) {
      if (this.isNearSectorBorder(event.getToBlock().getLocation())) {
         event.setCancelled(true);
      }
   }

   @EventHandler
   public void onEntityChangeBlock(EntityChangeBlockEvent event) {
      if (this.isNearSectorBorder(event.getBlock().getLocation())) {
         event.setCancelled(true);
      }
   }

   @EventHandler
   public void onEntityExplosion(EntityExplodeEvent event) {
      SectorService.Sector sector = this.sectorAt(event.getLocation().getWorld());
      if (sector != null) {
         if ((event.getEntity() instanceof TNTPrimed || event.getEntity() instanceof ExplosiveMinecart)
            && this.borderDistance(event.getLocation(), sector) <= 10.0) {
            event.setCancelled(true);
         } else {
            event.blockList().removeIf(block -> this.borderDistance(block.getLocation(), sector) <= 10.0);
         }
      }
   }

   @EventHandler
   public void onBlockExplosion(BlockExplodeEvent event) {
      SectorService.Sector sector = this.sectorAt(event.getBlock().getLocation().getWorld());
      if (sector != null) {
         if (event.getBlock().getType() == Material.TNT && this.borderDistance(event.getBlock().getLocation(), sector) <= 10.0) {
            event.setCancelled(true);
         } else {
            event.blockList().removeIf(block -> this.borderDistance(block.getLocation(), sector) <= 10.0);
         }
      }
   }

   @EventHandler
   public void onTntPrime(TNTPrimeEvent event) {
      if (this.isWithinBorderDistance(event.getBlock().getLocation(), 10.0)) {
         event.setCancelled(true);
      }
   }

   private boolean deleteSectorDirectory(String worldName) {
      if (!this.isSectorWorldName(worldName)) {
         this.plugin.getLogger().warning("[MintCore] Odmowa usunięcia katalogu o nieprawidłowej nazwie świata sektora: " + worldName);
         return false;
      }

      Path worldContainer = this.plugin.getServer().getWorldContainer().toPath().toAbsolutePath().normalize();
      Path target = worldContainer.resolve(worldName).normalize();
      if (!target.getParent().equals(worldContainer) || !this.isSectorWorldName(target.getFileName().toString())) {
         this.plugin.getLogger().warning("[MintCore] Odmowa usunięcia ścieżki poza katalogiem światów: " + target);
         return false;
      }
      if (!Files.exists(target)) {
         return true;
      }

      try {
         Files.walkFileTree(target, new SimpleFileVisitor<Path>() {
            public FileVisitResult visitFile(Path file, BasicFileAttributes attributes) throws IOException {
               Files.deleteIfExists(file);
               return FileVisitResult.CONTINUE;
            }

            public FileVisitResult postVisitDirectory(Path directory, IOException exception) throws IOException {
               if (exception != null) {
                  throw exception;
               }
               Files.deleteIfExists(directory);
               return FileVisitResult.CONTINUE;
            }
         });
         return true;
      } catch (IOException exception) {
         this.plugin.getLogger().log(java.util.logging.Level.SEVERE, "Nie można usunąć świata sektora " + worldName + ".", exception);
         return false;
      }
   }

   private boolean isSectorWorldName(String worldName) {
      return worldName.matches("S[0-9]+") || worldName.matches("sector_[0-9]+");
   }

   private record PendingCrossing(Player player, Location location) {
   }

   private record Sector(String worldName, int id, double centerX, double centerZ, Map<String, String> links) {
   }
}
