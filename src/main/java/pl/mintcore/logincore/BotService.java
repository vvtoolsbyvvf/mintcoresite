package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

public final class BotService {
   private static final int MAX_BOTS = 10;
   private final LoginCore plugin;
   private final Map<String, BotAgent> agents = new LinkedHashMap<>();
   private final Map<String, Set<BotService.ChunkKey>> botChunkTickets = new LinkedHashMap<>();
   private final Map<BotService.ChunkKey, Integer> chunkTicketReferences = new LinkedHashMap<>();
   private final Map<BotService.ChunkKey, World> chunkTicketWorlds = new LinkedHashMap<>();
   private final TacticalBotBrain brain;
   private volatile Map<String, String> chatBotNames = Map.of();
   private FancyNpcsBridge fancyNpcs;
   private BukkitTask startupTask;
   private int startupAttempts;
   private boolean ready;
   private String startupIssue;

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP2"},
      justification = "The service uses its owning plugin lifecycle and configuration."
   )
   public BotService(LoginCore plugin) {
      this.plugin = plugin;
      this.brain = new TacticalBotBrain(plugin);
   }

   public void start() {
      try {
         this.fancyNpcs = new FancyNpcsBridge(this.plugin);
      } catch (RuntimeException var2) {
         this.startupIssue = Objects.requireNonNullElse(var2.getMessage(), var2.getClass().getSimpleName());
         this.plugin.getLogger().log(Level.SEVERE, "Nie udało się uruchomić obsługi NPC: " + this.startupIssue, (Throwable)var2);
         return;
      }

      this.startupTask = Bukkit.getScheduler().runTaskLater(this.plugin, this::initializeBots, 200L);
   }

   private void initializeBots() {
      try {
         this.initializeBotsSafely();
      } catch (RuntimeException var2) {
         this.startupIssue = Objects.requireNonNullElse(var2.getMessage(), var2.getClass().getSimpleName());
         this.startupTask = null;
         this.plugin.getLogger().log(Level.SEVERE, "Inicjalizacja NPC-botów nie powiodła się: " + this.startupIssue, (Throwable)var2);
      }
   }

   private void initializeBotsSafely() {
      if (!this.fancyNpcs.isLoaded()) {
         if (++this.startupAttempts >= 60) {
            this.startupIssue = "FancyNpcs nie załadował listy NPC po 60 sekundach; boty MintCore nie wystartowały.";
            this.plugin.getLogger().severe(this.startupIssue);
            this.startupTask = null;
         } else {
            this.startupTask = Bukkit.getScheduler().runTaskLater(this.plugin, this::initializeBots, 20L);
         }
      } else {
         this.startupTask = null;
         this.migrateLegacyBot();

         for (String key : this.plugin.getBotNames()) {
            String name = this.plugin.getBotDisplayName(key);
            BotAgent agent = new BotAgent(this.plugin, key, this.fancyNpcs, this.brain);
            this.agents.put(normalize(key), agent);
            agent.setStoredName(name);
            agent.start();
         }

         this.refreshChatBotNames();
         this.ready = true;
         this.plugin.getLogger().info("NPC-boty: FancyNpcs gotowy; aktywne boty: " + this.agents.size() + ".");
      }
   }

   public void shutdown() {
      if (this.startupTask != null) {
         this.startupTask.cancel();
      }

      for (BotAgent agent : List.copyOf(this.agents.values())) {
         agent.shutdown();
      }

      for (String botName : List.copyOf(this.botChunkTickets.keySet())) {
         this.releaseChunkTickets(botName);
      }
   }

   void updateChunkTickets(String botName, Location location) {
      String owner = normalize(botName);
      if (location != null && location.getWorld() != null && this.plugin.getConfig().getBoolean("bot.keep-loaded.enabled", true)) {
         int radius = Math.max(0, Math.min(2, this.plugin.getConfig().getInt("bot.keep-loaded.chunk-radius", 1)));
         Set<BotService.ChunkKey> desired = new HashSet<>();
         int centerX = location.getBlockX() >> 4;
         int centerZ = location.getBlockZ() >> 4;
         World world = location.getWorld();

         for (int x = centerX - radius; x <= centerX + radius; x++) {
            for (int z = centerZ - radius; z <= centerZ + radius; z++) {
               desired.add(new BotService.ChunkKey(world.getUID(), x, z));
            }
         }

         Set<BotService.ChunkKey> current = this.botChunkTickets.computeIfAbsent(owner, ignored -> new HashSet<>());

         for (BotService.ChunkKey old : Set.copyOf(current)) {
            if (!desired.contains(old)) {
               this.releaseChunkTicketReference(old);
               current.remove(old);
            }
         }

         Iterator var17 = desired.iterator();

         while (true) {
            int references;
            BotService.ChunkKey next;
            while (true) {
               if (!var17.hasNext()) {
                  return;
               }

               next = (BotService.ChunkKey)var17.next();
               if (current.add(next)) {
                  references = this.chunkTicketReferences.getOrDefault(next, 0);
                  if (references != 0) {
                     break;
                  }

                  try {
                     if (!world.addPluginChunkTicket(next.x(), next.z(), this.plugin)) {
                        this.plugin.getLogger().warning("Nie udało się utrzymać chunku " + next.x() + "," + next.z() + " dla bota " + botName + ".");
                     }

                     this.chunkTicketWorlds.put(next, world);
                     break;
                  } catch (RuntimeException var14) {
                     this.plugin
                        .getLogger()
                        .log(Level.SEVERE, "Nie udało się załadować chunku " + next.x() + "," + next.z() + " dla bota " + botName + ".", (Throwable)var14);
                     current.remove(next);
                  }
               }
            }

            this.chunkTicketReferences.put(next, references + 1);
         }
      } else {
         this.releaseChunkTickets(owner);
      }
   }

   void releaseChunkTickets(String botName) {
      Set<BotService.ChunkKey> tickets = this.botChunkTickets.remove(normalize(botName));
      if (tickets != null) {
         for (BotService.ChunkKey ticket : tickets) {
            this.releaseChunkTicketReference(ticket);
         }
      }
   }

   private void releaseChunkTicketReference(BotService.ChunkKey ticket) {
      int references = this.chunkTicketReferences.getOrDefault(ticket, 0);
      if (references > 1) {
         this.chunkTicketReferences.put(ticket, references - 1);
      } else {
         this.chunkTicketReferences.remove(ticket);
         World world = this.chunkTicketWorlds.remove(ticket);
         if (world != null) {
            world.removePluginChunkTicket(ticket.x(), ticket.z(), this.plugin);
         }
      }
   }

   public boolean isReady() {
      return this.ready;
   }

   public String getStartupIssue() {
      return this.startupIssue;
   }

   public String getAiConfigurationIssue() {
      return this.brain.configurationIssue();
   }

   public boolean isMovementAddonLoaded() {
      return Arrays.stream(Bukkit.getPluginManager().getPlugins())
         .anyMatch(loaded -> loaded.isEnabled() && loaded.getName().equalsIgnoreCase("FancyNpcMovementsAddon"));
   }

   public void testAi(CommandSender sender, String prompt) {
      this.brain
         .requestAnswer(
            prompt, answer -> this.sendAiMessage(sender, "success", this.cleanChatAnswer(answer)), issue -> this.sendAiMessage(sender, "error", issue)
         );
   }

   public void sendAiMessage(CommandSender sender, String key, String detail) {
      String prefix = Objects.requireNonNullElse(this.plugin.getConfig().getString("bot.messages.ai-prefix"), "&#A96FFF&lᴇɴᴅᴄᴏʀᴇ &8» &#C7A0FFᴀɪ &8» &7");
      Component styledPrefix = LoginListener.text(prefix);
      if (key.equals("success")) {
         sender.sendMessage(styledPrefix.append(LoginListener.text("&#5FFF3C✔ &7")).append(Component.text(Objects.requireNonNullElse(detail, ""))));
      } else {
         String path = "bot.messages.ai-" + key;
         String var10000 = this.plugin.getConfig().getString(path);

         String template = Objects.requireNonNullElse(var10000, switch (key) {
            case "testing" -> "Sprawdzam połączenie z API AI...";
            case "error" -> "{detail}";
            case "instruction-saved" -> "Zapisano instrukcję dla bota &f{bot}&7.";
            case "instruction-too-long" -> "Instrukcja może mieć maksymalnie 1000 znaków.";
            default -> "{detail}";
         });
         String message = template.replace("{detail}", Objects.requireNonNullElse(detail, "")).replace("{bot}", Objects.requireNonNullElse(detail, ""));
         if (key.equals("error")) {
            String[] parts = template.split("\\{detail}", -1);
            Component styledMessage = LoginListener.text(parts[0]).append(Component.text(Objects.requireNonNullElse(detail, "")));
            if (parts.length > 1) {
               styledMessage = styledMessage.append(LoginListener.text(parts[1]));
            }

            sender.sendMessage(styledPrefix.append(LoginListener.text("&#FF3E3E✘ &7")).append(styledMessage));
         } else if (key.equals("instruction-saved")) {
            sender.sendMessage(styledPrefix.append(LoginListener.text("&#5FFF3C✔ &7" + message)));
         } else {
            if (!key.equals("error") && !key.equals("instruction-too-long")) {
               sender.sendMessage(styledPrefix.append(LoginListener.text("&#FFF800⚠ &7" + message)));
            } else {
               sender.sendMessage(styledPrefix.append(LoginListener.text("&#FF3E3E✘ &7" + message)));
            }
         }
      }
   }

   public boolean setAiInstruction(String botName, String instruction) {
      if (this.ready && instruction != null && !instruction.isBlank() && instruction.length() <= 1000) {
         String key = normalize(botName);
         return !this.agents.containsKey(key) ? false : this.plugin.setBotAiInstruction(key, instruction);
      } else {
         return false;
      }
   }

   public boolean handleBotChatMessage(Player sender, String message) {
      BotService.ChatMessage chatMessage = parseChatMessage(message, this.chatBotNames);
      if (chatMessage == null) {
         return false;
      } else {
         UUID senderId = sender.getUniqueId();
         Bukkit.getScheduler().runTask(this.plugin, () -> {
            Player player = Bukkit.getPlayer(senderId);
            if (player != null && player.isOnline()) {
               if (chatMessage.instruction().length() > 1000) {
                  this.sendAiMessage(player, "instruction-too-long", "");
               } else {
                  BotAgent agent = this.agents.get(normalize(chatMessage.botName()));
                  if (agent != null && agent.beginChatReply()) {
                     this.brain.requestBotChatAnswer(chatMessage.botName(), chatMessage.instruction(), answer -> {
                        if (agent.completeChatReply()) {
                           this.broadcastBotReply(chatMessage.botName(), this.cleanChatAnswer(answer));
                        }
                     }, issue -> {
                        agent.cancelChatReply();
                        player.sendMessage(LoginListener.text("&#FF0000&l✘ &7Bot nie może teraz odpowiedzieć: ").append(Component.text(issue)));
                     });
                  } else {
                     player.sendMessage(LoginListener.text("&#FFF800&l⚠ &7Bot jest teraz zagrożony i nie może odpowiedzieć."));
                  }
               }
            }
         });
         return true;
      }
   }

   static BotService.ChatMessage parseChatMessage(String message, Map<String, String> knownBots) {
      if (message == null) {
         return null;
      } else {
         int separator = message.indexOf(32);
         if (separator <= 0) {
            return null;
         } else {
            String key = normalize(message.substring(0, separator));
            String botName = knownBots.get(key);
            String instruction = message.substring(separator).trim();
            return botName != null && !instruction.isEmpty() ? new BotService.ChatMessage(botName, instruction) : null;
         }
      }
   }

   private void broadcastBotReply(String botName, String answer) {
      Component message = LoginListener.text("&#5F5F5F&lɢ&#6C6C6C&lʀ&#787879&lᴀ&#858585&lᴄ&#919192&lᴢ &7")
         .append(Component.text(botName))
         .append(LoginListener.text(" &8» &f"))
         .append(Component.text(answer));

      for (Player player : Bukkit.getOnlinePlayers()) {
         player.sendMessage(message);
      }
   }

   private void refreshChatBotNames() {
      Map<String, String> names = new LinkedHashMap<>();

      for (BotAgent agent : this.agents.values()) {
         String name = agent.getBotName();
         if (name != null && !name.isBlank()) {
            names.put(normalize(name), name);
         }
      }

      this.chatBotNames = Map.copyOf(names);
   }

   private String cleanChatAnswer(String answer) {
      String cleaned = answer.replace('§', ' ').replaceAll("[\\p{Cntrl}&&[^\\t]]", " ").replaceAll("\\s+", " ").trim();
      return cleaned.length() > 800 ? cleaned.substring(0, 797) + "..." : cleaned;
   }

   public boolean join(String name) {
      return this.join(name, null);
   }

   public boolean join(String name, Location spawnLocation) {
      if (this.ready && this.validName(name)) {
         BotAgent agent = this.agents.get(normalize(name));
         boolean created = agent == null;
         boolean hadBotData = this.plugin.hasBotData(normalize(name));
         if (agent == null) {
            if (this.agents.size() >= 10 || Bukkit.getPlayerExact(name) != null) {
               return false;
            }

            String key = normalize(name);
            agent = new BotAgent(this.plugin, key, this.fancyNpcs, this.brain);
            this.agents.put(key, agent);
            agent.start();
         }

         if (!agent.join(name, spawnLocation)) {
            if (created) {
               String key = normalize(name);
               this.agents.remove(key);
               agent.shutdown();
               this.releaseChunkTickets(key);
               if (!hadBotData) {
                  this.plugin.removeBotData(key);
               }

               this.refreshChatBotNames();
            }

            return false;
         } else {
            this.plugin.setBotDisplayName(normalize(name), name);
            this.refreshChatBotNames();
            return true;
         }
      } else {
         return false;
      }
   }

   public boolean isAtCapacity(String name) {
      return this.validName(name) && !this.agents.containsKey(normalize(name)) && (this.agents.size() >= 10 || Bukkit.getPlayerExact(name) != null);
   }

   public boolean kick(String name) {
      if (!this.ready) {
         return false;
      } else {
         BotAgent agent = this.agents.remove(normalize(name));
         if (agent == null) {
            return false;
         } else {
            this.refreshChatBotNames();
            boolean removed = agent.kick();
            agent.shutdown();
            return removed;
         }
      }
   }

   public boolean setName(String currentName, String newName) {
      if (this.ready && this.validName(newName)) {
         String oldKey = normalize(currentName);
         String newKey = normalize(newName);
         BotAgent agent = this.agents.get(oldKey);
         if (agent != null && (oldKey.equals(newKey) || !this.agents.containsKey(newKey) && Bukkit.getPlayerExact(newName) == null)) {
            if (!agent.setName(newName)) {
               return false;
            } else {
               if (!oldKey.equals(newKey)) {
                  this.agents.remove(oldKey);
                  this.plugin.renameBotData(oldKey, newKey);
                  agent.setBotKey(newKey);
                  this.agents.put(newKey, agent);
               } else {
                  this.plugin.setBotDisplayName(oldKey, newName);
               }

               this.refreshChatBotNames();
               return true;
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   public boolean setSkin(String botName, String skinName) {
      if (!this.ready) {
         return false;
      } else {
         BotAgent agent = this.agents.get(normalize(botName));
         return agent != null && agent.setSkin(skinName);
      }
   }

   public boolean startManhunt(String botName, String targetName) {
      if (!this.ready) {
         return false;
      } else {
         BotAgent agent = this.agents.get(normalize(botName));
         Player target = Bukkit.getPlayerExact(targetName);
         return agent != null && target != null && agent.startManhunt(target);
      }
   }

   public boolean stopManhunt(String botName) {
      if (!this.ready) {
         return false;
      } else {
         BotAgent agent = this.agents.get(normalize(botName));
         return agent != null && agent.stopManhunt();
      }
   }

   public boolean reloadBot(String name) {
      if (!this.ready) {
         return false;
      } else {
         BotAgent agent = this.agents.get(normalize(name));
         return agent != null && agent.reloadBot();
      }
   }

   boolean refreshEquipment(String name) {
      BotAgent agent = this.agents.get(normalize(name));
      if (agent == null) {
         return false;
      } else {
         agent.refreshEquipment();
         return true;
      }
   }

   public List<String> botNames() {
      return this.agents.values().stream().map(agent -> agent.getBotName()).filter(Objects::nonNull).sorted(String.CASE_INSENSITIVE_ORDER).toList();
   }

   public List<String> onlineEntityNames() {
      List<String> names = new ArrayList<>(this.botNames());
      Bukkit.getOnlinePlayers().stream().map(player -> player.getName()).forEach(names::add);
      return names.stream().distinct().sorted(String.CASE_INSENSITIVE_ORDER).toList();
   }

   public boolean teleport(String source, String target) {
      if (!this.ready) {
         return false;
      } else {
         Location destination = this.resolveLocation(target);
         if (destination == null) {
            return false;
         } else {
            BotAgent sourceBot = this.agents.get(normalize(source));
            if (sourceBot != null) {
               return sourceBot.teleportTo(destination);
            } else {
               Player sourcePlayer = Bukkit.getPlayerExact(source);
               return sourcePlayer != null && sourcePlayer.teleport(destination);
            }
         }
      }
   }

   public int teleportAll(String target) {
      if (!this.ready) {
         return -1;
      } else {
         Player destinationPlayer = Bukkit.getPlayerExact(target);
         if (destinationPlayer == null) {
            return -1;
         } else {
            Location center = destinationPlayer.getLocation();
            int moved = 0;
            int index = 0;

            for (BotAgent agent : this.agents.values()) {
               double angle = (Math.PI * 2) * index++ / Math.max(1, this.agents.size());
               Location destination = center.clone().add(Math.cos(angle) * 1.2, 0.0, Math.sin(angle) * 1.2);
               destination.setYaw(center.getYaw());
               destination.setPitch(center.getPitch());
               if (agent.teleportTo(destination)) {
                  moved++;
               }
            }

            return moved;
         }
      }
   }

   LivingEntity allyTarget(BotAgent requester, Location location, boolean defending) {
      return this.agents
         .values()
         .stream()
         .filter(agent -> agent != requester)
         .map(agent -> agent.allyTarget(location, defending))
         .filter(Objects::nonNull)
         .min(Comparator.comparingDouble(entity -> entity.getLocation().distanceSquared(location)))
         .orElse(null);
   }

   Location nearestAllyLocation(BotAgent requester, Location location) {
      return this.agents
         .values()
         .stream()
         .filter(agent -> agent != requester)
         .map(agent -> agent.location())
         .filter(Objects::nonNull)
         .filter(ally -> ally.getWorld() == location.getWorld())
         .filter(ally -> ally.distanceSquared(location) <= 576.0)
         .min(Comparator.comparingDouble(ally -> ally.distanceSquared(location)))
         .orElse(null);
   }

   public boolean containsBot(String name) {
      return this.agents.containsKey(normalize(name));
   }

   Location location(String name) {
      BotAgent agent = this.agents.get(normalize(name));
      return agent == null ? null : agent.location();
   }

   private Location resolveLocation(String name) {
      BotAgent agent = this.agents.get(normalize(name));
      if (agent != null) {
         return agent.location();
      } else {
         Player player = Bukkit.getPlayerExact(name);
         return player != null ? player.getLocation() : null;
      }
   }

   private void migrateLegacyBot() {
      if (this.plugin.getBotNames().isEmpty()) {
         String oldId = this.plugin.getBotNpcId();
         if (oldId != null && !oldId.isBlank()) {
            String name = "MintCoreBot";

            try {
               Object npc = this.fancyNpcs.find(oldId);
               if (npc != null) {
                  String oldName = this.fancyNpcs.name(npc);
                  if (this.validName(oldName)) {
                     name = oldName;
                  }
               }
            } catch (RuntimeException var5) {
               this.plugin.getLogger().warning("Nie udało się odczytać starego NPC; zachowuję jego ekwipunek i zdrowie: " + var5.getMessage());
            }

            this.plugin.migrateLegacyBotData(name);
         }
      }
   }

   private boolean validName(String name) {
      return name != null && name.matches("[A-Za-z0-9_]{1,16}");
   }

   private static String normalize(String name) {
      return name.toLowerCase(Locale.ROOT);
   }

   record ChatMessage(String botName, String instruction) {
   }

   private record ChunkKey(UUID worldId, int x, int z) {
   }
}
