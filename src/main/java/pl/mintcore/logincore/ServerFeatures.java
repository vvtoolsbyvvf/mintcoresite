package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.papermc.paper.event.entity.EntityMoveEvent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.bukkit.event.server.TabCompleteEvent;
import org.bukkit.scheduler.BukkitTask;

public final class ServerFeatures implements Listener, CommandExecutor, TabCompleter {
   private static final String SERVER_PERMISSION = "mintcore.servertp";
   private static final String ALL_TAB_PERMISSION = "tabcomplete.all";
   private static final String PERMISSION_DENIED = "&#FF0000&l✘ <#FF3E3E>Nie masz uprawnień do tej komendy.";
   private final LoginCore plugin;
   private final Map<ServerFeatures.ChunkKey, BukkitTask> cleanupTasks = new ConcurrentHashMap<>();

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP2"},
      justification = "The listener uses its owning Bukkit plugin service."
   )
   public ServerFeatures(LoginCore plugin) {
      this.plugin = plugin;
   }

   public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
      if (sender instanceof Player player) {
         if (!MintCorePermissions.has(player, "mintcore.servertp")) {
            this.sendCommandNotFound(player);
            return true;
         } else if (args.length != 1) {
            player.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Użycie: /server <nazwa>"));
            return true;
         } else {
            this.teleport(player, args[0]);
            return true;
         }
      } else {
         sender.sendMessage(LoginListener.text("&cTej komendy może użyć tylko gracz."));
         return true;
      }
   }

   public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
      return args.length == 1 && MintCorePermissions.has(sender, "mintcore.servertp")
         ? this.destinationNames().stream().filter(name -> name.toLowerCase(Locale.ROOT).startsWith(args[0].toLowerCase(Locale.ROOT))).toList()
         : List.of();
   }

   @EventHandler(
      priority = EventPriority.LOWEST,
      ignoreCancelled = true
   )
   public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
      Player player = event.getPlayer();
      String[] parts = event.getMessage().substring(1).split("\\s+");
      String label = normalizeCommand(parts[0]);
      if (label.equals("server")) {
         event.setCancelled(true);
         if (!MintCorePermissions.has(player, "mintcore.servertp")) {
            this.sendCommandNotFound(player);
         } else if (parts.length != 2) {
            this.sendCommandNotFound(player);
         } else {
            this.teleport(player, parts[1]);
         }
      } else {
         Command registered = this.plugin.getServer().getCommandMap().getCommand(parts[0]);
         if (registered != null) {
            if (!registered.testPermissionSilent(player)) {
               event.setCancelled(true);
               this.sendCommandNotFound(player);
            }
         } else {
            String destination = this.destinationForAlias(label);
            if (destination != null) {
               event.setCancelled(true);
               if (!MintCorePermissions.has(player, "mintcore.servertp")) {
                  this.sendCommandNotFound(player);
               } else if (parts.length != 1) {
                  this.sendCommandNotFound(player);
               } else {
                  this.teleport(player, destination);
               }
            }
         }
      }
   }

   @EventHandler
   public void onPlayerCommandSend(PlayerCommandSendEvent event) {
      if (!MintCorePermissions.has(event.getPlayer(), "tabcomplete.all")) {
         List<String> allowed = this.allowedTabCommands();
         event.getCommands().removeIf(command -> normalizeCommand(command).equals("server") || !allowed.contains(normalizeCommand(command)));
      }
   }

   @EventHandler
   public void onTabComplete(TabCompleteEvent event) {
      if (event.getSender() instanceof Player player && !MintCorePermissions.has(player, "tabcomplete.all")) {
         String buffer = event.getBuffer();
         String trimmed = buffer.startsWith("/") ? buffer.substring(1) : buffer;
         int separator = trimmed.indexOf(32);
         if (separator < 0) {
            List<String> allowed = this.allowedTabCommands();
            event.getCompletions().removeIf(completion -> normalizeCommand(completion).equals("server") || !allowed.contains(normalizeCommand(completion)));
         } else {
            String command = normalizeCommand(trimmed.substring(0, separator));
            if (command.equals("server") || !this.allowedTabCommands().contains(command)) {
               event.getCompletions().clear();
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onEntitySpawn(EntitySpawnEvent event) {
      if (isCountedEntity(event.getEntity())) {
         Chunk chunk = event.getLocation().getChunk();
         if (this.countEntities(chunk) >= this.mobLimit()) {
            event.setCancelled(true);
         }
      }
   }

   @EventHandler
   public void onEntityTeleport(EntityTeleportEvent event) {
      Location target = event.getTo();
      if (isCountedEntity(event.getEntity()) && target != null) {
         Chunk from = event.getFrom().getChunk();
         Chunk to = target.getChunk();
         if (!this.sameChunk(from, to)) {
            this.scheduleCleanup(to);
         }
      }
   }

   @EventHandler
   public void onEntityMove(EntityMoveEvent event) {
      if (isCountedEntity(event.getEntity()) && event.getTo() != null) {
         Chunk from = event.getFrom().getChunk();
         Chunk to = event.getTo().getChunk();
         if (!this.sameChunk(from, to)) {
            this.scheduleCleanup(to);
         }
      }
   }

   public List<String> destinationNames() {
      ConfigurationSection destinations = this.plugin.getConfig().getConfigurationSection("server-teleport.destinations");
      if (destinations != null) {
         return new ArrayList<>(destinations.getKeys(false));
      } else {
         String configuredDestinations = Objects.requireNonNullElse(this.plugin.getConfig().getString("server-teleport.destinations", ""), "");
         return configuredDestinations.isBlank()
            ? List.of()
            : Arrays.stream(configuredDestinations.split(",")).map(String::trim).filter(name -> !name.isEmpty()).distinct().toList();
      }
   }

   private void teleport(Player player, String destinationName) {
      String destination = this.findDestination(destinationName);
      if (destination == null) {
         this.sendCommandNotFound(player);
      } else {
         String spawnPath = this.spawnPath(destination);
         String worldName = this.plugin.getConfig().getString(spawnPath + ".world");
         if (worldName == null || worldName.isBlank()) {
            worldName = Objects.requireNonNullElse(
               this.plugin.getConfig().getString("server-teleport.destinations." + destination + ".world", destination), destination
            );
         }

         if (worldName.isBlank()) {
            worldName = destination;
         }

         World world = Bukkit.getWorld(worldName);
         if (world == null) {
            this.sendConfiguredMessage(player, "server-teleport.messages.world-not-found", "&#FF0000&l✘ <#FF3E3E>Świat docelowy nie jest dostępny.");
         } else {
            Location spawn = world.getSpawnLocation();
            if (this.plugin.getConfig().contains(spawnPath + ".x")) {
               spawn = new Location(
                  world,
                  this.plugin.getConfig().getDouble(spawnPath + ".x"),
                  this.plugin.getConfig().getDouble(spawnPath + ".y"),
                  this.plugin.getConfig().getDouble(spawnPath + ".z"),
                  (float)this.plugin.getConfig().getDouble(spawnPath + ".yaw"),
                  (float)this.plugin.getConfig().getDouble(spawnPath + ".pitch")
               );
            }

            if (!player.teleport(spawn)) {
               this.sendConfiguredMessage(
                  player, "server-teleport.messages.teleport-failed", "&#FF0000&l✘ <#FF3E3E>Nie udało się przenieść do wybranego świata."
               );
            }
         }
      }
   }

   private String findDestination(String name) {
      for (String destination : this.destinationNames()) {
         if (destination.equalsIgnoreCase(name)) {
            return destination;
         }

         for (String alias : this.plugin.getConfig().getStringList("server-teleport.destinations." + destination + ".commands")) {
            if (normalizeCommand(alias).equals(normalizeCommand(name))) {
               return destination;
            }
         }

         String worldName = this.plugin.getConfig().getString("server-teleport.destinations." + destination + ".world", destination);
         if (worldName != null && worldName.equalsIgnoreCase(name)) {
            return destination;
         }
      }

      return null;
   }

   private String destinationForAlias(String alias) {
      for (String destination : this.destinationNames()) {
         if (destination.equalsIgnoreCase(alias)) {
            return destination;
         }

         for (String configuredAlias : this.plugin.getConfig().getStringList("server-teleport.destinations." + destination + ".commands")) {
            if (normalizeCommand(configuredAlias).equals(alias)) {
               return destination;
            }
         }
      }

      return null;
   }

   public void saveSpawn(Player player, String destinationName) {
      String destination = this.findDestination(destinationName);
      if (destination == null) {
         this.sendConfiguredMessage(player, "server-teleport.messages.destination-not-found", "&#FF0000&l✘ <#FF3E3E>Nie znaleziono serwera docelowego.");
      } else {
         Location location = player.getLocation();
         String path = this.spawnPath(destination);
         this.plugin.getConfig().set(path + ".world", location.getWorld().getName());
         this.plugin.getConfig().set(path + ".x", location.getX());
         this.plugin.getConfig().set(path + ".y", location.getY());
         this.plugin.getConfig().set(path + ".z", location.getZ());
         this.plugin.getConfig().set(path + ".yaw", location.getYaw());
         this.plugin.getConfig().set(path + ".pitch", location.getPitch());
         this.plugin.saveConfig();
         this.sendConfiguredMessage(
            player, "server-teleport.messages.spawn-saved", "&#2DFF00&l✔ <#5FFF3C>Zapisano spawn serwera &f{server}&7.", "{server}", destination
         );
      }
   }

   private String spawnPath(String destination) {
      return this.plugin.getConfig().getConfigurationSection("server-teleport.destinations") == null
         ? "server-teleport.spawns." + destination + ".spawn"
         : "server-teleport.destinations." + destination + ".spawn";
   }

   private List<String> allowedTabCommands() {
      return this.plugin.getConfig().getStringList("tab-complete.allowed-commands").stream().map(ServerFeatures::normalizeCommand).toList();
   }

   private void scheduleCleanup(Chunk chunk) {
      if (this.countEntities(chunk) > this.mobLimit()) {
         ServerFeatures.ChunkKey key = new ServerFeatures.ChunkKey(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ());
         this.cleanupTasks
            .computeIfAbsent(
               key,
               ignored -> Bukkit.getScheduler()
                  .runTaskLater(
                     this.plugin,
                     () -> {
                        this.cleanupTasks.remove(key);
                        if (chunk.isLoaded()) {
                           List<Entity> entities = Arrays.stream(chunk.getEntities())
                              .filter(ServerFeatures::isCountedEntity)
                              .sorted(Comparator.comparingInt(Entity::getTicksLived).reversed())
                              .toList();
                           int excess = entities.size() - this.mobLimit();

                           for (int index = 0; index < excess; index++) {
                              entities.get(index).remove();
                           }
                        }
                     },
                     Math.max(1L, this.plugin.getConfig().getLong("mob-limit.overcrowded-grace-seconds", 5L) * 20L)
                  )
            );
      }
   }

   private int countEntities(Chunk chunk) {
      int count = 0;

      for (Entity entity : chunk.getEntities()) {
         if (isCountedEntity(entity)) {
            count++;
         }
      }

      return count;
   }

   private static boolean isCountedEntity(Entity entity) {
      return (entity instanceof Mob || entity instanceof ArmorStand) && !entity.getScoreboardTags().contains("mintcore_cheque_hologram");
   }

   private int mobLimit() {
      return Math.max(0, this.plugin.getConfig().getInt("mob-limit.per-chunk", 16));
   }

   private boolean sameChunk(Chunk first, Chunk second) {
      return first.getWorld().equals(second.getWorld()) && first.getX() == second.getX() && first.getZ() == second.getZ();
   }

   private static String normalizeCommand(String command) {
      String normalized = command.startsWith("/") ? command.substring(1) : command;
      int namespace = normalized.lastIndexOf(58);
      if (namespace >= 0) {
         normalized = normalized.substring(namespace + 1);
      }

      return normalized.toLowerCase(Locale.ROOT);
   }

   private void sendCommandNotFound(CommandSender sender) {
      this.sendConfiguredMessage(sender, "messages.no-permission", "&#FF0000&l✘ <#FF3E3E>Nie masz uprawnień do tej komendy.");
   }

   private void sendConfiguredMessage(CommandSender sender, String path, String fallback) {
      this.sendConfiguredMessage(sender, path, fallback, "", "");
   }

   private void sendConfiguredMessage(CommandSender sender, String path, String fallback, String replacement, String value) {
      String message = Objects.requireNonNullElse(this.plugin.getConfig().getString(path), fallback);
      if (!replacement.isEmpty()) {
         message = message.replace(replacement, value);
      }

      sender.sendMessage(LoginListener.text(message));
   }

   private record ChunkKey(UUID worldId, int x, int z) {
   }
}
