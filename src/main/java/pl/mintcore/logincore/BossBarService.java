package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.bossbar.BossBar.Color;
import net.kyori.adventure.bossbar.BossBar.Overlay;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public final class BossBarService implements Listener {
   private static final String CONFIG_PATH = "bossbars";
   private static final int MINIMUM_CLIENT_PROTOCOL = 774;
   private static final String LEGACY_CLIENT_BOSSBAR_TEXT = "&#FF0000&lɢ&#FF0300&lʀ&#FF0500&lᴀ&#FF0800&lѕ&#FF0A00&lᴢ &#FF0F00&lɴ&#FF1200&lᴀ &#FF1700&lᴡ&#FF1900&lᴇ&#FF1C00&lʀ&#FF1E00&lѕ&#FF2100&lᴊ&#FF2300&lɪ &#FF2800&lɴ&#FF2B00&lɪ&#FF2E00&lᴢ&#FF3000&lѕ&#FF3300&lᴢ&#FF3500&lᴇ&#FF3800&lᴊ &#FF3D00&lɴ&#FF3F00&lɪ&#FF4200&lᴢ &#FF4700&l1&#FF4900&l.&#FF4C00&l2&#FF4E00&l1&#FF5100&l.&#FF5300&l1&#FF5600&l1 &#FF5B00&l- &#FE5900&lᴡ&#FD5700&lʏ&#FC5600&lᴢ&#FB5500&lѕ&#FB5400&lᴢ&#FA5200&lᴇ &#F95000&lᴡ&#F84F00&lᴇ&#F74D00&lʀ&#F64C00&lѕ&#F64B00&lᴊ&#F54A00&lᴇ &#F34700&lᴅ&#F34600&lᴀ&#F24500&lᴊ&#F14300&lą &#F04100&lʟ&#EF4000&lᴇ&#EE3E00&lᴘ&#EE3D00&lѕ&#ED3C00&lᴢ&#EC3B00&lą &#EB3800&lʀ&#EA3700&lᴏ&#E93600&lᴢ&#E93400&lɢ&#E83300&lʀ&#E73200&lʏ&#E63100&lᴡ&#E62F00&lᴋ&#E52E00&lę";
   private final LoginCore plugin;
   private final File bossBarsFile;
   private final YamlConfiguration bossBars;
   private final Map<UUID, Map<String, BossBar>> visibleBossBars = new HashMap<>();
   private final Map<UUID, BossBar> legacyClientBossBars = new HashMap<>();

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP2"},
      justification = "The service uses its owning Bukkit plugin lifecycle and configuration."
   )
   public BossBarService(LoginCore plugin) {
      this.plugin = plugin;
      this.bossBarsFile = new File(plugin.getDataFolder(), "bossbars.yml");
      if (this.bossBarsFile.isFile()) {
         this.bossBars = YamlConfiguration.loadConfiguration(this.bossBarsFile);
      } else {
         this.bossBars = new YamlConfiguration();
         ConfigurationSection legacyBars = plugin.getConfig().getConfigurationSection("bossbars");
         if (legacyBars != null) {
            legacyBars.getValues(true).forEach((path, value) -> this.bossBars.set("bossbars." + path, value));
         }

         this.saveBossBars();
      }
   }

   public List<String> names() {
      ConfigurationSection section = this.bossBars.getConfigurationSection("bossbars");
      return section == null ? List.of() : section.getKeys(false).stream().sorted().toList();
   }

   public String add(String requestedName, Color color, Overlay overlay, String text) {
      String name = requestedName == null ? this.nextName() : requestedName.toLowerCase(Locale.ROOT);
      String path = "bossbars." + name;
      if (this.bossBars.contains(path)) {
         return null;
      } else {
         this.bossBars.set(path + ".color", color.name());
         this.bossBars.set(path + ".type", overlay.name());
         this.bossBars.set(path + ".text", text);
         this.bossBars.set(path + ".disabled-worlds", List.of());

         try {
            this.saveBossBars();
         } catch (IllegalStateException var8) {
            this.bossBars.set(path, null);
            throw var8;
         }

         this.refreshOnlinePlayers();
         return name;
      }
   }

   public boolean remove(String name) {
      String path = "bossbars." + name.toLowerCase(Locale.ROOT);
      if (!this.bossBars.contains(path)) {
         return false;
      } else {
         Object previous = this.bossBars.get(path);
         this.bossBars.set(path, null);

         try {
            this.saveBossBars();
         } catch (IllegalStateException var5) {
            this.bossBars.set(path, previous);
            throw var5;
         }

         this.refreshOnlinePlayers();
         return true;
      }
   }

   public boolean editText(String name, String text) {
      String path = "bossbars." + name.toLowerCase(Locale.ROOT);
      if (!this.bossBars.contains(path)) {
         return false;
      } else {
         String previous = this.bossBars.getString(path + ".text");
         this.bossBars.set(path + ".text", text);

         try {
            this.saveBossBars();
         } catch (IllegalStateException var6) {
            this.bossBars.set(path + ".text", previous);
            throw var6;
         }

         this.refreshOnlinePlayers();
         return true;
      }
   }

   public void reload() {
      this.refreshOnlinePlayers();
   }

   public void shutdown() {
      for (Player player : Bukkit.getOnlinePlayers()) {
         this.hidePlayerBars(player);
      }
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent event) {
      this.updatePlayer(event.getPlayer());
   }

   @EventHandler
   public void onWorldChange(PlayerChangedWorldEvent event) {
      this.updatePlayer(event.getPlayer());
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent event) {
      this.hidePlayerBars(event.getPlayer());
   }

   private String nextName() {
      int number = 1;

      while (this.bossBars.contains("bossbars.bossbar-" + number)) {
         number++;
      }

      return "bossbar-" + number;
   }

   private void refreshOnlinePlayers() {
      for (Player player : Bukkit.getOnlinePlayers()) {
         this.updatePlayer(player);
      }
   }

   private void updatePlayer(Player player) {
      this.hidePlayerBars(player);
      if (!this.isProxyWorld(player)) {
         if (requiresLegacyClientBossBar(player.getProtocolVersion())) {
            BossBar bar = BossBar.bossBar(
               LoginListener.text(
                  "&#FF0000&lɢ&#FF0300&lʀ&#FF0500&lᴀ&#FF0800&lѕ&#FF0A00&lᴢ &#FF0F00&lɴ&#FF1200&lᴀ &#FF1700&lᴡ&#FF1900&lᴇ&#FF1C00&lʀ&#FF1E00&lѕ&#FF2100&lᴊ&#FF2300&lɪ &#FF2800&lɴ&#FF2B00&lɪ&#FF2E00&lᴢ&#FF3000&lѕ&#FF3300&lᴢ&#FF3500&lᴇ&#FF3800&lᴊ &#FF3D00&lɴ&#FF3F00&lɪ&#FF4200&lᴢ &#FF4700&l1&#FF4900&l.&#FF4C00&l2&#FF4E00&l1&#FF5100&l.&#FF5300&l1&#FF5600&l1 &#FF5B00&l- &#FE5900&lᴡ&#FD5700&lʏ&#FC5600&lᴢ&#FB5500&lѕ&#FB5400&lᴢ&#FA5200&lᴇ &#F95000&lᴡ&#F84F00&lᴇ&#F74D00&lʀ&#F64C00&lѕ&#F64B00&lᴊ&#F54A00&lᴇ &#F34700&lᴅ&#F34600&lᴀ&#F24500&lᴊ&#F14300&lą &#F04100&lʟ&#EF4000&lᴇ&#EE3E00&lᴘ&#EE3D00&lѕ&#ED3C00&lᴢ&#EC3B00&lą &#EB3800&lʀ&#EA3700&lᴏ&#E93600&lᴢ&#E93400&lɢ&#E83300&lʀ&#E73200&lʏ&#E63100&lᴡ&#E62F00&lᴋ&#E52E00&lę"
               ),
               1.0F,
               Color.PINK,
               Overlay.PROGRESS
            );
            this.legacyClientBossBars.put(player.getUniqueId(), bar);
            player.showBossBar(bar);
         } else {
            ConfigurationSection section = this.bossBars.getConfigurationSection("bossbars");
            if (section != null) {
               Map<String, BossBar> bars = new HashMap<>();

               for (String name : section.getKeys(false)) {
                  ConfigurationSection config = section.getConfigurationSection(name);
                  if (config != null && !this.isDisabledInWorld(config, player)) {
                     try {
                        Color color = Color.valueOf(Objects.requireNonNullElse(config.getString("color"), "").toUpperCase(Locale.ROOT));
                        Overlay overlay = Overlay.valueOf(Objects.requireNonNullElse(config.getString("type"), "").toUpperCase(Locale.ROOT));
                        BossBar bar = BossBar.bossBar(LoginListener.text(config.getString("text", "")), 1.0F, color, overlay);
                        bars.put(name, bar);
                        player.showBossBar(bar);
                     } catch (IllegalArgumentException var10) {
                        this.plugin.getLogger().warning("Nieprawidłowy kolor lub typ bossbara w bossbars.yml: " + name);
                     }
                  }
               }

               if (!bars.isEmpty()) {
                  this.visibleBossBars.put(player.getUniqueId(), bars);
               }
            }
         }
      }
   }

   static boolean requiresLegacyClientBossBar(int protocolVersion) {
      return protocolVersion < 774;
   }

   private boolean isDisabledInWorld(ConfigurationSection config, Player player) {
      String worldName = player.getWorld().getName();
      return config.getStringList("disabled-worlds").stream().anyMatch(world -> world.equalsIgnoreCase(worldName));
   }

   private boolean isProxyWorld(Player player) {
      String proxyWorld = this.plugin.getConfig().getString("proxy.world", "proxy");
      return proxyWorld != null && player.getWorld().getName().equalsIgnoreCase(proxyWorld);
   }

   private void saveBossBars() {
      try {
         this.bossBars.save(this.bossBarsFile);
      } catch (IOException var2) {
         this.plugin.getLogger().severe("Nie można zapisać bossbars.yml: " + var2.getMessage());
         throw new IllegalStateException("Nie można zapisać bossbars.yml.", var2);
      }
   }

   private void hidePlayerBars(Player player) {
      Map<String, BossBar> bars = this.visibleBossBars.remove(player.getUniqueId());
      if (bars != null) {
         bars.values().forEach(player::hideBossBar);
      }

      BossBar legacyBar = this.legacyClientBossBars.remove(player.getUniqueId());
      if (legacyBar != null) {
         player.hideBossBar(legacyBar);
      }
   }
}
