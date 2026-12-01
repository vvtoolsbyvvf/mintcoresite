package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.Map.Entry;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.World.Environment;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

public final class LoginCore extends JavaPlugin {
   private YamlConfiguration data;
   private File dataFile;
   private LoginListener listener;
   private AntiBotVerification antiBotVerification;
   private PvpProtection protection;
   private AntiCheat antiCheat;
   private VersionGateModule versionGateModule;
   private DiscordReward discordReward;
   private CustomItems customItems;
   private BotService botService;
   private BotInventoryMenu botInventoryMenu;
   private ServerFeatures serverFeatures;
   private InfiniteBackrooms infiniteBackrooms;
   private BossBarService bossBarService;
   private SectorService sectorService;
   private DisasterService disasterService;
   private PlaceholderApiHook placeholderApiHook;
   private EconomyModule economyModule;
   private DailyParkourService dailyParkourService;
   private ChequeService chequeService;
   private NpcRepelService npcRepelService;
   private PetWardrobeService petWardrobeService;
   private SejfService sejfService;
   private WebConsole webConsole;
   private boolean worldEditTntProtectionRegistered;

   public void onEnable() {
      this.saveDefaultConfig();
      this.dataFile = new File(this.getDataFolder(), "data.yml");
      this.data = YamlConfiguration.loadConfiguration(this.dataFile);
      this.antiBotVerification = new AntiBotVerification(this);
      this.getServer().getPluginManager().registerEvents(this.antiBotVerification, this);
      this.listener = new LoginListener(this);
      this.getServer().getPluginManager().registerEvents(this.listener, this);
      this.listener.registerAuthMeEvents();
      this.protection = new PvpProtection(this);
      this.getServer().getPluginManager().registerEvents(this.protection, this);
      this.protection.start();
      this.antiCheat = new AntiCheat(this);
      this.getServer().getPluginManager().registerEvents(this.antiCheat, this);
      this.antiCheat.start();
      this.versionGateModule = new VersionGateModule(this);
      this.versionGateModule.start();
      this.discordReward = new DiscordReward(this);
      this.getServer().getPluginManager().registerEvents(this.discordReward, this);
      this.discordReward.startPolling();
      this.customItems = new CustomItems(this);
      this.getServer().getPluginManager().registerEvents(this.customItems, this);
      this.customItems.start();
      this.botService = new BotService(this);
      this.botService.start();
      this.npcRepelService = new NpcRepelService(this);
      this.getServer().getPluginManager().registerEvents(this.npcRepelService, this);
      this.botInventoryMenu = new BotInventoryMenu(this);
      this.getServer().getPluginManager().registerEvents(this.botInventoryMenu, this);
      this.serverFeatures = new ServerFeatures(this);
      this.getServer().getPluginManager().registerEvents(this.serverFeatures, this);
      this.infiniteBackrooms = new InfiniteBackrooms(this);
      this.getServer().getPluginManager().registerEvents(this.infiniteBackrooms, this);
      this.bossBarService = new BossBarService(this);
      this.getServer().getPluginManager().registerEvents(this.bossBarService, this);
      this.bossBarService.reload();
      this.sectorService = new SectorService(this);
      this.economyModule = new EconomyModule(this);
      this.economyModule.start();
      this.getServer().getPluginManager().registerEvents(this.economyModule, this);
      this.petWardrobeService = new PetWardrobeService(this);
      this.petWardrobeService.start();
      this.getServer().getPluginManager().registerEvents(this.petWardrobeService, this);
      this.sejfService = new SejfService(this);
      this.sejfService.start();
      this.getServer().getPluginManager().registerEvents(this.sejfService, this);
      Objects.requireNonNull(this.getCommand("give-sejf")).setExecutor(this.sejfService);
      if (this.getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
         this.placeholderApiHook = new PlaceholderApiHook(this);
         this.placeholderApiHook.register();
      }

      this.dailyParkourService = new DailyParkourService(this, this.economyModule);
      this.getServer().getPluginManager().registerEvents(this.dailyParkourService, this);
      this.chequeService = new ChequeService(this, this.economyModule);
      this.getServer().getPluginManager().registerEvents(this.chequeService, this);
      this.chequeService.start();
      this.disasterService = new DisasterService(this);
      this.disasterService.start();
      this.webConsole = new WebConsole(this);
      this.getServer().getPluginManager().registerEvents(this.webConsole, this);
      try {
         this.webConsole.start();
      } catch (IOException | IllegalArgumentException exception) {
         this.getLogger().log(java.util.logging.Level.SEVERE, "Nie udało się uruchomić webowej konsoli MintCore.", exception);
      }
      EconomyCommand economyCommand = new EconomyCommand(this, this.economyModule, this.chequeService);
      Objects.requireNonNull(this.getCommand("sell")).setExecutor(economyCommand);
      Objects.requireNonNull(this.getCommand("kosz")).setExecutor(economyCommand);
      Objects.requireNonNull(this.getCommand("czek")).setExecutor(economyCommand);
      Objects.requireNonNull(this.getCommand("setwartosc")).setExecutor(economyCommand);
      Objects.requireNonNull(this.getCommand("give-sellwand")).setExecutor(economyCommand);
      Objects.requireNonNull(this.getCommand("give-sellwand")).setTabCompleter(economyCommand);
      CommandSecurityListener commandSecurity = new CommandSecurityListener(this);
      this.getServer().getPluginManager().registerEvents(commandSecurity, this);
      if (this.getServer().getPluginManager().isPluginEnabled("WorldGuard")) {
         SpawnRegionTntProtection tntProtection = new SpawnRegionTntProtection(this);
         this.getServer().getPluginManager().registerEvents(tntProtection, this);
         if (this.getServer().getPluginManager().isPluginEnabled("WorldEdit") || this.getServer().getPluginManager().isPluginEnabled("FastAsyncWorldEdit")) {
            WorldEditTntProtection.register(this, tntProtection);
            this.worldEditTntProtectionRegistered = true;
         }
      } else {
         this.getLogger().warning("WorldGuard nie jest włączony; ochrona TNT regionu nie jest aktywna.");
      }

      Objects.requireNonNull(this.getCommand("server")).setExecutor(this.serverFeatures);
      Objects.requireNonNull(this.getCommand("server")).setTabCompleter(this.serverFeatures);
      LoginCoreCommand commandHandler = new LoginCoreCommand(this);
      Objects.requireNonNull(this.getCommand("mintcore")).setExecutor(commandHandler);
      Objects.requireNonNull(this.getCommand("mintcore")).setTabCompleter(commandHandler);
      Objects.requireNonNull(this.getCommand("sektory")).setExecutor(commandHandler);
      Objects.requireNonNull(this.getCommand("sektory")).setTabCompleter(commandHandler);
      Objects.requireNonNull(this.getCommand("rtp")).setExecutor(commandHandler);
      Objects.requireNonNull(this.getCommand("rtp")).setTabCompleter(commandHandler);
      RewardCommand rewardCommand = new RewardCommand(this);
      Objects.requireNonNull(this.getCommand("nagroda")).setExecutor(rewardCommand);
      Objects.requireNonNull(this.getCommand("nagroda")).setTabCompleter(rewardCommand);
      MintSzafkaCommand mintSzafkaCommand = new MintSzafkaCommand(this);
      Objects.requireNonNull(this.getCommand("mintszafka")).setExecutor(mintSzafkaCommand);
      Objects.requireNonNull(this.getCommand("mintszafka")).setTabCompleter(mintSzafkaCommand);
      Objects.requireNonNull(this.getCommand("szafa")).setExecutor(new SzafaCommand(this));
      this.logStartupStatus();
   }

   public Location getLastLocation(String uuid) {
      String path = "last-locations." + uuid;
      if (!this.data.contains(path + ".x")) {
         return null;
      } else {
         String worldName = Objects.requireNonNullElse(this.data.getString(path + ".world"), "");
         World world = null;
         if (this.sectorService != null && this.sectorService.knowsSectorWorld(worldName)) {
            world = this.sectorService.loadSavedSectorWorld(worldName);
            if (world == null) {
               this.getLogger().warning("Nie można załadować świata zapisanego sektora: " + worldName);
               return null;
            }
         } else {
            world = Bukkit.getWorld(worldName);
         }

         if (world == null && !worldName.isBlank()) {
            Environment environment = Environment.NORMAL;
            String environmentName = this.data.getString(path + ".environment");
            if (environmentName != null) {
               try {
                  environment = Environment.valueOf(environmentName);
               } catch (IllegalArgumentException var8) {
                  this.getLogger().warning("Nieprawidłowy wymiar zapisanej lokacji świata " + worldName + ": " + environmentName);
               }
            }

            world = this.getOrLoadWorld(worldName, environment);
            if (world == null) {
               this.getLogger().warning("Nie można załadować świata zapisanej lokacji: " + worldName);
               return null;
            }
         }

         return world == null
            ? null
            : new Location(
               world,
               this.data.getDouble(path + ".x"),
               this.data.getDouble(path + ".y"),
               this.data.getDouble(path + ".z"),
               (float)this.data.getDouble(path + ".yaw"),
               (float)this.data.getDouble(path + ".pitch")
            );
      }
   }

   public Location getFirstJoinLocation() {
      return this.listener == null ? null : this.listener.firstJoinLocation();
   }

   World getOrLoadWorld(String worldName, Environment environment) {
      World world = Bukkit.getWorld(worldName);
      if (world == null && !worldName.isBlank()) {
         Path worldContainer = Bukkit.getWorldContainer().toPath().toAbsolutePath().normalize();
         Path worldFolder = worldContainer.resolve(worldName).normalize();
         return worldContainer.equals(worldFolder.getParent()) && Files.isDirectory(worldFolder)
            ? Bukkit.createWorld(new WorldCreator(worldName).environment(environment))
            : null;
      } else {
         return world;
      }
   }

   public void saveLastLocation(String uuid, Location location) {
      if (location != null) {
         this.saveLastLocations(Map.of(uuid, location));
      }
   }

   public void saveLastLocations(Map<String, Location> locations) {
      if (this.getConfig().getBoolean("last-location.enabled", true)) {
         boolean changed = false;

         for (Entry<String, Location> entry : locations.entrySet()) {
            Location location = entry.getValue();
            if (location != null && location.getWorld() != null) {
               String path = "last-locations." + entry.getKey();
               this.data.set(path + ".world", location.getWorld().getName());
               this.data.set(path + ".environment", location.getWorld().getEnvironment().name());
               this.data.set(path + ".x", location.getX());
               this.data.set(path + ".y", location.getY());
               this.data.set(path + ".z", location.getZ());
               this.data.set(path + ".yaw", location.getYaw());
               this.data.set(path + ".pitch", location.getPitch());
               changed = true;
            }
         }

         if (changed) {
            this.saveData();
         }
      }
   }

   private boolean saveData() {
      try {
         Path file = this.dataFile.toPath();
         Files.createDirectories(file.getParent());
         Path temporaryFile = file.resolveSibling(this.dataFile.getName() + ".tmp");
         this.data.save(temporaryFile.toFile());

         try {
            Files.move(temporaryFile, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
         } catch (AtomicMoveNotSupportedException var4) {
            Files.move(temporaryFile, file, StandardCopyOption.REPLACE_EXISTING);
         }

         return true;
      } catch (IOException var5) {
         this.getLogger().severe("Nie można zapisać data.yml: " + var5.getMessage());
         return false;
      }
   }

   public void reloadPlugin() {
      this.reloadConfig();
      if (this.listener != null) {
         this.listener.reloadBackroomsScoreboards();
      }

      if (this.bossBarService != null) {
         this.bossBarService.reload();
      }

      if (this.protection != null) {
         this.protection.reload();
      }

      if (this.antiCheat != null) {
         this.antiCheat.reload();
      }

      if (this.versionGateModule != null) {
         this.versionGateModule.reload();
      }

      if (this.petWardrobeService != null) {
         this.petWardrobeService.reload();
      }

      if (this.discordReward != null) {
         this.discordReward.reloadPolling();
      }

      if (this.sectorService != null) {
         this.sectorService.reload();
      }

      if (this.economyModule != null) {
         this.economyModule.reload();
      }
   }

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP"},
      justification = "The plugin owns and coordinates the sector service lifecycle."
   )
   public SectorService getSectorService() {
      return this.sectorService;
   }

   public ServerFeatures getServerFeatures() {
      return this.serverFeatures;
   }

   InfiniteBackrooms getInfiniteBackrooms() {
      return this.infiniteBackrooms;
   }

   private void logStartupStatus() {
      List<String> unavailable = new ArrayList<>();
      PluginManager pluginManager = this.getServer().getPluginManager();
      if (!pluginManager.isPluginEnabled("AuthMe")) {
         unavailable.add("AuthMe: brak pluginu; zdarzenia logowania/rejestracji nie są integrowane.");
      }

      String aiIssue = this.botService.getAiConfigurationIssue();
      if (aiIssue != null) {
         unavailable.add("AI bota: " + aiIssue);
      }

      String botIssue = this.botService.getStartupIssue();
      if (botIssue != null) {
         unavailable.add("NPC-boty: " + botIssue);
      } else {
         this.logStartupInfo("NPC-boty: inicjalizacja FancyNpcs w toku (może potrwać do 60 sekund).");
      }

      boolean discordConfigured = !Objects.requireNonNullElse(this.getConfig().getString("discord-reward.bot-token"), "").isBlank()
         && !Objects.requireNonNullElse(this.getConfig().getString("discord-reward.channel-id"), "").isBlank();
      if (!discordConfigured) {
         unavailable.add("Nagrody Discord: brak bot-token lub channel-id; polling jest nieaktywny.");
      } else if (!pluginManager.isPluginEnabled("LuckPerms")) {
         unavailable.add("Nagrody Discord: LuckPerms nie jest włączony; nadawanie rang jest niedostępne.");
      }

      if (this.getConfig().getBoolean("resource-pack.enabled", false)
         && Objects.requireNonNullElse(this.getConfig().getString("resource-pack.url"), "").isBlank()) {
         unavailable.add("Resource pack: brak adresu URL w konfiguracji.");
      }

      if (this.botService.isMovementAddonLoaded()) {
         this.logStartupInfo(
            "FancyNpcMovementsAddon: włączony (patrole waypointowe); nie przypisuj tras NPC botom MintCore, ponieważ MintCore steruje ich ruchem."
         );
      } else {
         this.logStartupInfo("FancyNpcMovementsAddon: niewłączony (opcjonalny addon patroli; ruch i walka botów MintCore działają niezależnie).");
      }

      if (unavailable.isEmpty()) {
         this.logStartupInfo("Plugin załadowany pomyślnie.");
      } else {
         this.getLogger().warning("[MintCore] Plugin załadowany częściowo; funkcje z problemami:");
         unavailable.forEach(issue -> this.getLogger().warning("[MintCore]  - " + issue));
      }
   }

   private void logStartupInfo(String message) {
      this.getLogger().info("[MintCore] " + message);
   }

   public void onDisable() {
      if (this.webConsole != null) {
         this.webConsole.shutdown();
      }

      if (this.disasterService != null) {
         this.disasterService.shutdown();
      }

      if (this.listener != null) {
         this.listener.shutdown();
      }

      if (this.bossBarService != null) {
         this.bossBarService.shutdown();
      }

      if (this.sectorService != null) {
         this.sectorService.shutdown();
      }

      if (this.placeholderApiHook != null) {
         this.placeholderApiHook.shutdown();
      }

      if (this.worldEditTntProtectionRegistered) {
         WorldEditTntProtection.unregister();
      }

      if (this.infiniteBackrooms != null) {
         this.infiniteBackrooms.shutdown();
      }

      if (this.discordReward != null) {
         this.discordReward.shutdown();
      }

      if (this.customItems != null) {
         this.customItems.shutdown();
      }

      if (this.botService != null) {
         this.botService.shutdown();
      }

      if (this.protection != null) {
         this.protection.shutdown();
      }

      if (this.antiCheat != null) {
         this.antiCheat.shutdown();
      }

      if (this.versionGateModule != null) {
         this.versionGateModule.shutdown();
      }

      if (this.economyModule != null) {
         this.economyModule.shutdown();
      }

      if (this.chequeService != null) {
         this.chequeService.shutdown();
      }

      if (this.npcRepelService != null) {
         this.npcRepelService.shutdown();
      }

      if (this.petWardrobeService != null) {
         this.petWardrobeService.shutdown();
      }

      if (this.sejfService != null) {
         this.sejfService.shutdown();
      }

      this.getServer().savePlayers();
   }

   public boolean hasDiscordReward(String playerName) {
      return this.data.getInt("discord-rewards.pending." + playerName.toLowerCase(Locale.ROOT), 0) > 0;
   }

   public void addDiscordReward(String playerName) {
      String path = "discord-rewards.pending." + playerName.toLowerCase(Locale.ROOT);
      this.data.set(path, this.data.getInt(path, 0) + 1);
      this.saveData();
   }

   public void removeDiscordReward(String playerName) {
      String path = "discord-rewards.pending." + playerName.toLowerCase(Locale.ROOT);
      int remaining = Math.max(0, this.data.getInt(path, 0) - 1);
      this.data.set(path, remaining == 0 ? null : remaining);
      this.saveData();
   }

   int recordPlayerJoin(UUID uuid) {
      String path = "antibot.join-counts." + uuid;
      int joinCount = this.data.getInt(path, 0) + 1;
      this.data.set(path, joinCount);
      this.saveData();
      return joinCount;
   }

   public boolean hasUsedDiscordId(String discordId) {
      return this.data.getBoolean("discord-rewards.used-discord-ids." + this.discordIdHash(discordId), false);
   }

   public boolean addDiscordRewardForDiscordId(String playerName, String discordId) {
      String rewardPath = "discord-rewards.pending." + playerName.toLowerCase(Locale.ROOT);
      String discordIdPath = "discord-rewards.used-discord-ids." + this.discordIdHash(discordId);
      if (this.data.getBoolean(discordIdPath, false)) {
         return false;
      } else {
         int previousCount = this.data.getInt(rewardPath, 0);
         this.data.set(rewardPath, previousCount + 1);
         this.data.set(discordIdPath, true);
         if (this.saveData()) {
            return true;
         } else {
            this.data.set(rewardPath, previousCount == 0 ? null : previousCount);
            this.data.set(discordIdPath, null);
            return false;
         }
      }
   }

   private String discordIdHash(String discordId) {
      try {
         byte[] digest = MessageDigest.getInstance("SHA-256").digest(discordId.getBytes(StandardCharsets.UTF_8));
         return HexFormat.of().formatHex(digest);
      } catch (NoSuchAlgorithmException var3) {
         throw new IllegalStateException("SHA-256 is not available.", var3);
      }
   }

   public long getProtectionRemaining(UUID uuid) {
      return this.data.getLong("pvp-protection." + uuid + ".remaining-millis", -1L);
   }

   public void setProtectionRemaining(UUID uuid, long remainingMillis) {
      this.data.set("pvp-protection." + uuid + ".remaining-millis", Math.max(0L, remainingMillis));
      this.saveData();
   }

   public boolean isProtectionEligible(UUID uuid) {
      return this.data.getBoolean("pvp-protection." + uuid + ".eligible", false);
   }

   public void markProtectionEligible(UUID uuid) {
      this.data.set("pvp-protection." + uuid + ".eligible", true);
      this.saveData();
   }

   public void consumeProtectionEligibility(UUID uuid) {
      this.data.set("pvp-protection." + uuid + ".eligible", false);
      this.saveData();
   }

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP"},
      justification = "The plugin owns and coordinates this Bukkit service instance."
   )
   public PvpProtection getProtection() {
      return this.protection;
   }

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP"},
      justification = "The plugin owns and coordinates this Bukkit service instance."
   )
   public AntiCheat getAntiCheat() {
      return this.antiCheat;
   }

   AntiBotVerification getAntiBotVerification() {
      return this.antiBotVerification;
   }

   public int reloadOnlineResourcePacks() {
      return this.listener.reloadOnlineResourcePacks();
   }

   public void sendOnDemandResourcePack(Player player, String url) {
      this.listener.sendOnDemandResourcePack(player, url);
   }

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP"},
      justification = "The plugin owns and coordinates this service lifecycle."
   )
   public BossBarService getBossBarService() {
      return this.bossBarService;
   }

   public boolean isPlayerAuthenticated(Player player) {
      return this.listener.isAuthenticated(player);
   }

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP"},
      justification = "The plugin owns and coordinates the Discord reward service lifecycle."
   )
   public DiscordReward getDiscordReward() {
      return this.discordReward;
   }

   public CustomItems getCustomItems() {
      return this.customItems;
   }

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP"},
      justification = "The plugin owns and coordinates this economy service lifecycle."
   )
   public EconomyModule getEconomyModule() {
      return this.economyModule;
   }

   public DailyParkourService getDailyParkourService() {
      return this.dailyParkourService;
   }

   PetWardrobeService getPetWardrobeService() {
      return this.petWardrobeService;
   }

   NpcRepelService getNpcRepelService() {
      return this.npcRepelService;
   }

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP"},
      justification = "The plugin owns and coordinates the bot service lifecycle."
   )
   public BotService getBotService() {
      return this.botService;
   }

   public BotInventoryMenu getBotInventoryMenu() {
      return this.botInventoryMenu;
   }

   public String getBotAiInstruction(String name) {
      return this.data.getString(this.botPath(name) + ".ai-instruction", "");
   }

   public boolean setBotAiInstruction(String name, String instruction) {
      String path = this.botPath(name) + ".ai-instruction";
      String previous = this.data.getString(path);
      this.data.set(path, instruction != null && !instruction.isBlank() ? instruction.trim() : null);
      if (this.saveData()) {
         return true;
      } else {
         this.data.set(path, previous);
         return false;
      }
   }

   public String getBotNpcId() {
      return this.data.getString("bot.fancynpcs-id", this.data.getString("bot.znpcs-id", this.data.getString("bot.znpcsplus-id")));
   }

   public void setBotNpcId(String npcId) {
      this.data.set("bot.fancynpcs-id", npcId);
      this.data.set("bot.znpcs-id", null);
      this.data.set("bot.znpcsplus-id", null);
      this.saveData();
   }

   public List<String> getNpcRepelIds() {
      return List.copyOf(this.data.getStringList("npc-repel.ids"));
   }

   public boolean hasNpcRepelId(String npcId) {
      return this.data.getStringList("npc-repel.ids").contains(npcId);
   }

   public boolean addNpcRepelId(String npcId) {
      List<String> previousIds = this.data.getStringList("npc-repel.ids");
      if (previousIds.contains(npcId)) {
         return true;
      }

      List<String> updatedIds = new ArrayList<>(previousIds);
      updatedIds.add(npcId);
      this.data.set("npc-repel.ids", updatedIds);
      if (this.saveData()) {
         return true;
      }
      this.data.set("npc-repel.ids", previousIds);
      return false;
   }

   public boolean removeNpcRepelId(String npcId) {
      List<String> previousIds = this.data.getStringList("npc-repel.ids");
      if (!previousIds.contains(npcId)) {
         return true;
      }

      List<String> updatedIds = new ArrayList<>(previousIds);
      updatedIds.remove(npcId);
      this.data.set("npc-repel.ids", updatedIds);
      if (this.saveData()) {
         return true;
      }
      this.data.set("npc-repel.ids", previousIds);
      return false;
   }

   public ItemStack getBotItem(String slot) {
      ItemStack item = this.data.getItemStack("bot.inventory." + slot);
      return item == null ? new ItemStack(Material.AIR) : item.clone();
   }

   public void setBotItem(String slot, ItemStack item) {
      this.data.set("bot.inventory." + slot, item != null && !item.getType().isAir() ? item.clone() : null);
      this.saveData();
   }

   public List<ItemStack> getBotBuildingBlocks() {
      List<?> stored = Objects.requireNonNullElse(this.data.getList("bot.inventory.building-blocks"), List.of());
      return stored.stream().filter(ItemStack.class::isInstance).map(ItemStack.class::cast).<ItemStack>map(ItemStack::clone).toList();
   }

   public void setBotBuildingBlocks(List<ItemStack> items) {
      this.data.set("bot.inventory.building-blocks", items.stream().filter(item -> !item.getType().isAir()).map(ItemStack::clone).toList());
      this.saveData();
   }

   public double getBotHealth(double defaultHealth) {
      return this.data.getDouble("bot.health", defaultHealth);
   }

   public void setBotHealth(double health) {
      this.data.set("bot.health", health);
      this.saveData();
   }

   public List<String> getBotNames() {
      ConfigurationSection bots = this.data.getConfigurationSection("bots");
      return bots == null
         ? List.of()
         : bots.getKeys(false).stream().filter(name -> this.data.contains("bots." + name + ".id")).sorted(String.CASE_INSENSITIVE_ORDER).toList();
   }

   public String getBotNpcId(String name) {
      return this.data.getString(this.botPath(name) + ".id");
   }

   public void setBotNpcId(String name, String npcId) {
      this.data.set(this.botPath(name) + ".id", npcId);
      this.saveData();
   }

   public String getBotDisplayName(String name) {
      return this.data.getString(this.botPath(name) + ".name", name);
   }

   public void setBotDisplayName(String name, String displayName) {
      this.data.set(this.botPath(name) + ".name", displayName);
      this.saveData();
   }

   public ItemStack getBotItem(String name, String slot) {
      ItemStack item = this.data.getItemStack(this.botPath(name) + ".inventory." + slot);
      return item == null ? new ItemStack(Material.AIR) : item.clone();
   }

   public void setBotItem(String name, String slot, ItemStack item) {
      this.data.set(this.botPath(name) + ".inventory." + slot, item != null && !item.getType().isAir() ? item.clone() : null);
      this.saveData();
   }

   public void setBotItems(String name, Map<String, ItemStack> items) {
      String inventoryPath = this.botPath(name) + ".inventory.";

      for (Entry<String, ItemStack> entry : items.entrySet()) {
         ItemStack item = entry.getValue();
         this.data.set(inventoryPath + entry.getKey(), item != null && !item.getType().isAir() ? item.clone() : null);
      }

      this.saveData();
   }

   public List<ItemStack> getBotBuildingBlocks(String name) {
      List<?> stored = Objects.requireNonNullElse(this.data.getList(this.botPath(name) + ".inventory.building-blocks"), List.of());
      return stored.stream().filter(ItemStack.class::isInstance).map(ItemStack.class::cast).<ItemStack>map(ItemStack::clone).toList();
   }

   public void setBotBuildingBlocks(String name, List<ItemStack> items) {
      this.data.set(this.botPath(name) + ".inventory.building-blocks", items.stream().filter(item -> !item.getType().isAir()).map(ItemStack::clone).toList());
      this.saveData();
   }

   public List<ItemStack> getBotStoredItems(String name) {
      List<?> stored = Objects.requireNonNullElse(this.data.getList(this.botPath(name) + ".inventory.contents"), List.of());
      return stored.stream().filter(ItemStack.class::isInstance).map(ItemStack.class::cast).<ItemStack>map(ItemStack::clone).toList();
   }

   public void setBotStoredItems(String name, List<ItemStack> items) {
      this.data.set(this.botPath(name) + ".inventory.contents", items.stream().filter(item -> !item.getType().isAir()).map(ItemStack::clone).toList());
      this.saveData();
   }

   public double getBotHealth(String name, double defaultHealth) {
      return this.data.getDouble(this.botPath(name) + ".health", defaultHealth);
   }

   public void setBotHealth(String name, double health) {
      this.data.set(this.botPath(name) + ".health", health);
      this.saveData();
   }

   public Location getBotDeathLocation(String name) {
      String path = this.botPath(name) + ".death-location";
      String worldName = Objects.requireNonNullElse(this.data.getString(path + ".world"), "");
      World world = Bukkit.getWorld(worldName);
      return world != null && this.data.contains(path + ".x")
         ? new Location(
            world,
            this.data.getDouble(path + ".x"),
            this.data.getDouble(path + ".y"),
            this.data.getDouble(path + ".z"),
            (float)this.data.getDouble(path + ".yaw"),
            (float)this.data.getDouble(path + ".pitch")
         )
         : null;
   }

   public void setBotDeathLocation(String name, Location location) {
      String path = this.botPath(name) + ".death-location";
      if (location != null && location.getWorld() != null) {
         this.data.set(path + ".world", location.getWorld().getName());
         this.data.set(path + ".x", location.getX());
         this.data.set(path + ".y", location.getY());
         this.data.set(path + ".z", location.getZ());
         this.data.set(path + ".yaw", location.getYaw());
         this.data.set(path + ".pitch", location.getPitch());
      } else {
         this.data.set(path, null);
      }

      this.saveData();
   }

   public boolean hasBotData(String name) {
      return this.data.contains(this.botPath(name));
   }

   public void removeBotData(String name) {
      this.data.set(this.botPath(name), null);
      this.saveData();
   }

   public void renameBotData(String oldName, String newName) {
      String oldPath = this.botPath(oldName);
      String newPath = this.botPath(newName);
      ConfigurationSection section = this.data.getConfigurationSection(oldPath);
      if (section != null) {
         this.data.set(newPath, null);

         for (Entry<String, Object> entry : section.getValues(true).entrySet()) {
            this.data.set(newPath + "." + entry.getKey(), entry.getValue());
         }

         this.data.set(oldPath, null);
         this.saveData();
      }
   }

   public void migrateLegacyBotData(String name) {
      String path = this.botPath(name);
      this.data.set(path + ".id", this.getBotNpcId());
      this.data.set(path + ".name", name);
      this.data.set(path + ".health", this.getBotHealth(20.0));

      for (String slot : List.of("helmet", "chestplate", "leggings", "boots", "hand", "offhand")) {
         this.data.set(path + ".inventory." + slot, this.getBotItem(slot));
      }

      this.data.set(path + ".inventory.building-blocks", this.getBotBuildingBlocks());
      this.data.set("bot.fancynpcs-id", null);
      this.data.set("bot.znpcs-id", null);
      this.data.set("bot.znpcsplus-id", null);
      this.data.set("bot.health", null);
      this.data.set("bot.inventory", null);
      this.saveData();
   }

   private String botPath(String name) {
      return "bots." + name.toLowerCase(Locale.ROOT);
   }
}
