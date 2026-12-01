package pl.mintcore.logincore;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.DoubleFunction;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;

public final class DailyParkourService implements Listener {
   private static final long REWARD_AMOUNT = 1000L;
   private static final long COOLDOWN_MILLIS = 86400000L;
   private final LoginCore plugin;
   private final BiPredicate<Player, Double> depositReward;
   private final DoubleFunction<String> formatAmount;
   private final File dataFile;
   private final YamlConfiguration data;
   private final Set<DailyParkourService.RewardBlock> rewardBlocks = new HashSet<>();
   private final Map<UUID, Long> lastClaims = new HashMap<>();

   public DailyParkourService(LoginCore plugin, EconomyModule economy) {
      this(plugin, economy::depositCheque, economy::formatMoneyShort);
   }

   DailyParkourService(LoginCore plugin, BiPredicate<Player, Double> depositReward, DoubleFunction<String> formatAmount) {
      this.plugin = plugin;
      this.depositReward = depositReward;
      this.formatAmount = formatAmount;
      this.dataFile = new File(plugin.getDataFolder(), "dailyparkour.yml");
      this.data = YamlConfiguration.loadConfiguration(this.dataFile);
      this.load();
   }

   public boolean setBlock(Player player) {
      Block target = player.getTargetBlockExact(100);
      if (target == null) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Spójrz na blok, który ma dawać nagrodę."));
         return false;
      } else {
         DailyParkourService.RewardBlock rewardBlock = this.blockKey(target);
         if (!this.rewardBlocks.add(rewardBlock)) {
            player.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Ten blok jest już ustawiony jako daily parkour."));
            return true;
         } else if (!this.save()) {
            this.rewardBlocks.remove(rewardBlock);
            player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać bloku daily parkour."));
            return false;
         } else {
            player.sendMessage(LoginListener.text("&#2DFF00&l✔ <#5FFF3C>Ustawiono blok daily parkour."));
            return true;
         }
      }
   }

   public boolean removeBlock(Player player) {
      Block target = player.getTargetBlockExact(100);
      if (target == null) {
         player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Spójrz na blok daily parkour, który chcesz usunąć."));
         return false;
      } else {
         DailyParkourService.RewardBlock rewardBlock = this.blockKey(target);
         if (!this.rewardBlocks.remove(rewardBlock)) {
            player.sendMessage(LoginListener.text("&#FFF800&l⚠ <#FFFA3C>Ten blok nie jest ustawiony jako daily parkour."));
            return false;
         } else if (!this.save()) {
            this.rewardBlocks.add(rewardBlock);
            player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać usunięcia bloku daily parkour."));
            return false;
         } else {
            player.sendMessage(LoginListener.text("&#2DFF00&l✔ <#5FFF3C>Usunięto blok daily parkour."));
            return true;
         }
      }
   }

   @EventHandler(
      ignoreCancelled = true
   )
   public void onPlayerMove(PlayerMoveEvent event) {
      if (event.getTo() != null) {
         if (!this.sameBlock(event.getFrom(), event.getTo())) {
            Player player = event.getPlayer();
            if (player.isOnGround()) {
               Block standingBlock = event.getTo().getBlock().getRelative(BlockFace.DOWN);
               if (this.rewardBlocks.contains(this.blockKey(standingBlock))) {
                  player.playSound(player.getLocation(), "minecraft:block.amethyst_block.hit", 1.0F, 1.0F);
                  Location spawn = this.plugin.getFirstJoinLocation();
                  if (spawn == null || !player.teleport(spawn)) {
                     player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się przenieść na spawn."));
                  }

                  UUID playerId = player.getUniqueId();
                  long now = System.currentTimeMillis();
                  Long lastClaim = this.lastClaims.get(playerId);
                  if (lastClaim != null && isCooldownActive(lastClaim, now)) {
                     long remainingMillis = 86400000L - (now - lastClaim);
                     player.sendActionBar(LoginListener.text("&7Nagrodę odbierzesz za &e" + formatRemainingTime(remainingMillis)));
                  } else {
                     Long previousClaim = this.lastClaims.put(playerId, now);
                     if (!this.save()) {
                        this.restoreCooldown(playerId, previousClaim);
                        player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się zapisać odbioru nagrody daily parkour."));
                     } else if (!this.depositReward.test(player, 1000.0)) {
                        this.restoreCooldown(playerId, previousClaim);
                        if (!this.save()) {
                           this.plugin.getLogger().severe("Nie udało się cofnąć cooldownu daily parkour gracza " + player.getName() + ".");
                        }

                        player.sendMessage(LoginListener.text("&#FF0000&l✘ <#FF3E3E>Nie udało się wypłacić nagrody daily parkour."));
                     } else {
                        player.sendActionBar(LoginListener.text("<#00FF26>+ $" + this.formatAmount.apply(1000.0) + " &7(daily parkour)"));
                     }
                  }
               }
            }
         }
      }
   }

   private void restoreCooldown(UUID playerId, Long previousClaim) {
      if (previousClaim == null) {
         this.lastClaims.remove(playerId);
      } else {
         this.lastClaims.put(playerId, previousClaim);
      }
   }

   static boolean isCooldownActive(long lastClaim, long now) {
      return lastClaim > now || now - lastClaim < 86400000L;
   }

   static String formatRemainingTime(long remainingMillis) {
      long minutes = remainingMillis / 60000L;
      if (remainingMillis % 60000L != 0L) {
         minutes++;
      }

      minutes = Math.max(1L, minutes);
      long hours = minutes / 60L;
      long remainingMinutes = minutes % 60L;
      if (hours == 0L) {
         return minutes + "m";
      } else {
         return remainingMinutes == 0L ? hours + "h" : hours + "h " + remainingMinutes + "m";
      }
   }

   private boolean sameBlock(Location from, Location to) {
      return from.getWorld().equals(to.getWorld())
         && from.getBlockX() == to.getBlockX()
         && from.getBlockY() == to.getBlockY()
         && from.getBlockZ() == to.getBlockZ();
   }

   private DailyParkourService.RewardBlock blockKey(Block block) {
      return new DailyParkourService.RewardBlock(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
   }

   private void load() {
      for (Map<?, ?> entry : this.data.getMapList("blocks")) {
         Object world = entry.get("world");
         Object x = entry.get("x");
         Object y = entry.get("y");
         Object z = entry.get("z");
         if (world instanceof String worldName && x instanceof Number blockX && y instanceof Number blockY && z instanceof Number blockZ) {
            this.rewardBlocks.add(new DailyParkourService.RewardBlock(worldName, blockX.intValue(), blockY.intValue(), blockZ.intValue()));
         } else {
            this.plugin.getLogger().warning("Pominięto nieprawidłowy wpis bloku w dailyparkour.yml.");
         }
      }

      ConfigurationSection cooldownSection = this.data.getConfigurationSection("cooldowns");
      if (cooldownSection != null) {
         for (String id : cooldownSection.getKeys(false)) {
            try {
               UUID playerId = UUID.fromString(id);
               this.lastClaims.put(playerId, cooldownSection.getLong(id));
            } catch (IllegalArgumentException var11) {
               this.plugin.getLogger().warning("Pominięto nieprawidłowy cooldown daily parkour: " + id);
            }
         }
      }
   }

   private boolean save() {
      List<Map<String, Object>> savedBlocks = new ArrayList<>();

      for (DailyParkourService.RewardBlock block : this.rewardBlocks) {
         Map<String, Object> entry = new HashMap<>();
         entry.put("world", block.world());
         entry.put("x", block.x());
         entry.put("y", block.y());
         entry.put("z", block.z());
         savedBlocks.add(entry);
      }

      this.data.set("blocks", savedBlocks);
      Map<String, Long> savedCooldowns = new HashMap<>();
      this.lastClaims.forEach((playerId, timestamp) -> savedCooldowns.put(playerId.toString(), timestamp));
      this.data.set("cooldowns", savedCooldowns);

      try {
         Path file = this.dataFile.toPath();
         Files.createDirectories(file.getParent());
         Path temporaryFile = file.resolveSibling(this.dataFile.getName() + ".tmp");
         this.data.save(temporaryFile.toFile());

         try {
            Files.move(temporaryFile, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
         } catch (AtomicMoveNotSupportedException var6) {
            Files.move(temporaryFile, file, StandardCopyOption.REPLACE_EXISTING);
         }

         return true;
      } catch (IOException var7) {
         this.plugin.getLogger().severe("Nie można zapisać dailyparkour.yml: " + var7.getMessage());
         return false;
      }
   }

   private record RewardBlock(String world, int x, int y, int z) {
   }
}
