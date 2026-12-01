package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.net.InetSocketAddress;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

final class AntiBotVerification implements Listener {
   private static final long CONNECTION_WINDOW_MILLIS = 30000L;
   private static final long VERIFICATION_TIMEOUT_TICKS = 1200L;
   private static final int CONNECTION_BURST_THRESHOLD = 8;
   private static final int MAX_TRACKED_ADDRESSES = 1024;
   private static final SecureRandom RANDOM = new SecureRandom();
   private static final int[] CHALLENGE_SLOTS = new int[]{11, 12, 13, 14, 15, 20, 21, 22, 23, 24, 29, 30, 31, 32, 33};
   private final LoginCore plugin;
   private final Set<UUID> verificationRequired = new HashSet<>();
   private final Map<UUID, AntiBotVerification.PendingVerification> pending = new HashMap<>();
   private final Map<UUID, BukkitTask> verificationTimeouts = new HashMap<>();
   private final Map<String, Deque<Long>> recentConnections = new LinkedHashMap<>(16, 0.75F, true);

   AntiBotVerification(LoginCore plugin) {
      this.plugin = plugin;
   }

   void recordJoin(Player player) {
      int joinCount = this.plugin.recordPlayerJoin(player.getUniqueId());
      String address = clientAddress(player);
      boolean suspiciousBurst = address != null && this.isSuspiciousBurst(address);
      if (requiresVerification(joinCount, suspiciousBurst)) {
         this.verificationRequired.add(player.getUniqueId());
      }
   }

   static boolean requiresVerification(int joinCount, boolean suspiciousBurst) {
      return joinCount <= 2 || suspiciousBurst;
   }

   boolean verifyIfNeeded(Player player, Runnable completion) {
      UUID playerId = player.getUniqueId();
      if (!this.verificationRequired.contains(playerId)) {
         return false;
      } else {
         AntiBotVerification.PendingVerification active = this.pending.get(playerId);
         if (active == null) {
            AntiBotVerification.VerificationHolder holder = new AntiBotVerification.VerificationHolder(playerId, randomChallengeSlot());
            Inventory inventory = Bukkit.createInventory(holder, 36, noItalic(LoginListener.text("&f七它")));
            holder.inventory = inventory;
            inventory.setItem(4, createGuide());
            inventory.setItem(holder.targetSlot, createTarget());
            active = new AntiBotVerification.PendingVerification(holder, completion);
            this.pending.put(playerId, active);
            this.verificationTimeouts.put(playerId, Bukkit.getScheduler().runTaskLater(this.plugin, () -> this.expireVerification(player), 1200L));
         } else if (active.completion() != completion) {
            active = new AntiBotVerification.PendingVerification(active.holder(), completion);
            this.pending.put(playerId, active);
         }

         clearInventory(player);
         player.openInventory(active.holder().inventory);
         return true;
      }
   }

   static int randomChallengeSlot() {
      return CHALLENGE_SLOTS[RANDOM.nextInt(CHALLENGE_SLOTS.length)];
   }

   @EventHandler
   public void onInventoryClick(InventoryClickEvent event) {
      if (event.getView().getTopInventory().getHolder() instanceof AntiBotVerification.VerificationHolder holder) {
         event.setCancelled(true);
         if (event.getWhoClicked() instanceof Player player && player.getUniqueId().equals(holder.playerId) && event.getRawSlot() == holder.targetSlot) {
            AntiBotVerification.PendingVerification verification = this.pending.get(holder.playerId);
            if (verification != null && verification.holder() == holder) {
               this.pending.remove(holder.playerId);
               this.verificationRequired.remove(holder.playerId);
               this.cancelTimeout(holder.playerId);
               player.closeInventory();
               verification.completion().run();
            }
         }
      }
   }

   @EventHandler
   public void onInventoryDrag(InventoryDragEvent event) {
      if (event.getView().getTopInventory().getHolder() instanceof AntiBotVerification.VerificationHolder) {
         event.setCancelled(true);
      }
   }

   @EventHandler
   public void onProxyInventoryClick(InventoryClickEvent event) {
      if (event.getWhoClicked() instanceof Player player
         && this.isProxyWorld(player)
         && !(event.getView().getTopInventory().getHolder() instanceof AntiBotVerification.VerificationHolder)) {
         event.setCancelled(true);
         clearInventory(player);
      }
   }

   @EventHandler
   public void onProxyInventoryDrag(InventoryDragEvent event) {
      if (event.getWhoClicked() instanceof Player player && this.isProxyWorld(player)) {
         event.setCancelled(true);
         clearInventory(player);
      }
   }

   @EventHandler
   public void onProxyDrop(PlayerDropItemEvent event) {
      if (this.isProxyWorld(event.getPlayer())) {
         event.setCancelled(true);
         clearInventory(event.getPlayer());
      }
   }

   @EventHandler
   public void onProxyPickup(EntityPickupItemEvent event) {
      if (event.getEntity() instanceof Player player && this.isProxyWorld(player)) {
         event.setCancelled(true);
         clearInventory(player);
      }
   }

   @EventHandler
   public void onProxyHandSwap(PlayerSwapHandItemsEvent event) {
      if (this.isProxyWorld(event.getPlayer())) {
         event.setCancelled(true);
         clearInventory(event.getPlayer());
      }
   }

   @EventHandler
   public void onInventoryClose(InventoryCloseEvent event) {
      if (event.getView().getTopInventory().getHolder() instanceof AntiBotVerification.VerificationHolder holder) {
         AntiBotVerification.PendingVerification verification = this.pending.get(holder.playerId);
         if (verification != null && verification.holder() == holder && event.getPlayer() instanceof Player player) {
            Bukkit.getScheduler().runTask(this.plugin, () -> {
               if (player.isOnline() && this.pending.get(holder.playerId) == verification) {
                  player.openInventory(holder.inventory);
               }
            });
         }
      }
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent event) {
      UUID playerId = event.getPlayer().getUniqueId();
      this.pending.remove(playerId);
      this.verificationRequired.remove(playerId);
      this.cancelTimeout(playerId);
   }

   private void expireVerification(Player player) {
      UUID playerId = player.getUniqueId();
      if (this.pending.remove(playerId) != null) {
         this.verificationRequired.remove(playerId);
         this.verificationTimeouts.remove(playerId);
         if (player.isOnline()) {
            player.kick(LoginListener.text("&cNie przeszedł weryfikacji antibot!"));
         }
      }
   }

   private void cancelTimeout(UUID playerId) {
      BukkitTask timeout = this.verificationTimeouts.remove(playerId);
      if (timeout != null) {
         timeout.cancel();
      }
   }

   private boolean isProxyWorld(Player player) {
      String proxyWorld = this.plugin.getConfig().getString("proxy.world", "proxy");
      return player.getWorld().getName().equalsIgnoreCase(proxyWorld);
   }

   private static void clearInventory(Player player) {
      player.getInventory().clear();
      player.getInventory().setArmorContents(new ItemStack[player.getInventory().getArmorContents().length]);
      player.getInventory().setExtraContents(new ItemStack[player.getInventory().getExtraContents().length]);
      player.setItemOnCursor(null);
   }

   private boolean isSuspiciousBurst(String address) {
      long now = System.currentTimeMillis();
      Deque<Long> timestamps = this.recentConnections.computeIfAbsent(address, ignored -> new ArrayDeque<>());

      while (!timestamps.isEmpty() && now - timestamps.peekFirst() > 30000L) {
         timestamps.removeFirst();
      }

      timestamps.addLast(now);
      this.trimTrackedAddresses();
      return timestamps.size() >= 8;
   }

   private void trimTrackedAddresses() {
      Iterator<Entry<String, Deque<Long>>> iterator = this.recentConnections.entrySet().iterator();

      while (this.recentConnections.size() > 1024 && iterator.hasNext()) {
         iterator.next();
         iterator.remove();
      }
   }

   private static String clientAddress(Player player) {
      InetSocketAddress socketAddress = player.getAddress();
      return socketAddress != null && socketAddress.getAddress() != null ? socketAddress.getAddress().getHostAddress() : null;
   }

   private static ItemStack createGuide() {
      ItemStack paper = new ItemStack(Material.PAPER);
      ItemMeta meta = paper.getItemMeta();
      meta.displayName(noItalic(LoginListener.text("<reset>&#FFFFFF&lᴛᴇѕᴛ ᴀɴᴛɪʙᴏᴛ")));
      meta.lore(List.of(noItalic(LoginListener.text("&8• &7ᴋʟɪᴋɴɪᴊ ᴡ &aᴢɪᴇʟᴏɴʏ ʙᴀʀᴡɴɪᴋ")), noItalic(LoginListener.text("&8• &7ᴀʙʏ ᴡᴇᴊsc ɴᴀ ꜱᴇʀᴡᴇʀ."))));
      if (!paper.setItemMeta(meta)) {
         throw new IllegalStateException("Could not set anti-bot guide item metadata.");
      } else {
         return paper;
      }
   }

   private static ItemStack createTarget() {
      ItemStack dye = new ItemStack(Material.LIME_DYE);
      ItemMeta meta = dye.getItemMeta();
      meta.displayName(noItalic(LoginListener.text("&#0EFF00&lᴋʟɪᴋɴɪᴊ!")));
      if (!dye.setItemMeta(meta)) {
         throw new IllegalStateException("Could not set anti-bot target item metadata.");
      } else {
         return dye;
      }
   }

   private static Component noItalic(Component component) {
      return component.decoration(TextDecoration.ITALIC, false);
   }

   private record PendingVerification(AntiBotVerification.VerificationHolder holder, Runnable completion) {
   }

   private static final class VerificationHolder implements InventoryHolder {
      private final UUID playerId;
      private final int targetSlot;
      private Inventory inventory;

      private VerificationHolder(UUID playerId, int targetSlot) {
         this.playerId = playerId;
         this.targetSlot = targetSlot;
      }

      @SuppressFBWarnings(
         value = {"EI_EXPOSE_REP"},
         justification = "InventoryHolder must return the inventory it owns."
      )
      public Inventory getInventory() {
         return this.inventory;
      }
   }
}
