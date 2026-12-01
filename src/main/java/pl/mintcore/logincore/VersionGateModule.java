package pl.mintcore.logincore;

import com.comphenix.protocol.ProtocolLibrary;
import com.comphenix.protocol.PacketType.Protocol;
import com.comphenix.protocol.PacketType.Handshake.Client;
import com.comphenix.protocol.events.ListenerPriority;
import com.comphenix.protocol.events.PacketAdapter;
import com.comphenix.protocol.events.PacketEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

final class VersionGateModule implements Listener {
   private static final int MINIMUM_PROTOCOL = 774;
   private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacySection();
   private static final String KICK_MESSAGE = "&#FF0000⚐ &8• &#FF0000ᴡʏᴍᴀɢᴀɴᴀ ᴡᴇʀѕᴊᴀ ᴏᴅ &#FF0000&n1&n.&n2&n1&n.&n1&n1&r&#FF0000 ᴅᴏ &#FF0000&nɴ&nᴀ&nᴊ&nɴ&nᴏ&nᴡ&nѕ&nᴢ&nᴇ&nᴊ&r&#FF0000.";
   private final LoginCore plugin;
   private PacketAdapter packetAdapter;
   private volatile int minimumProtocol = 774;
   private boolean enabled;
   private boolean protocolLibEnabled;

   VersionGateModule(LoginCore plugin) {
      this.plugin = plugin;
   }

   void start() {
      Bukkit.getPluginManager().registerEvents(this, this.plugin);
      this.reload();
   }

   @EventHandler
   public void onPlayerJoin(PlayerJoinEvent event) {
      if (!this.enabled) {
         return;
      }

      Player player = event.getPlayer();
      Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
         if (this.enabled && player.isOnline() && player.getProtocolVersion() < this.minimumProtocol) {
            try {
               player.kickPlayer(VersionGateModule.LEGACY.serialize(VersionGateModule.rejectionMessage()));
            } catch (RuntimeException exception) {
               this.plugin.getLogger().warning("Version gate could not kick a player using an old protocol: " + exception.getMessage());
            }
         }
      }, 2L);
   }

   void reload() {
      this.stopPackets();
      this.enabled = this.plugin.getConfig().getBoolean("version-gate.enabled", true);
      this.minimumProtocol = Math.max(774, this.plugin.getConfig().getInt("version-gate.minimum-protocol", 774));
      if (this.enabled) {
         if (Bukkit.getPluginManager().isPluginEnabled("ProtocolLib")) {
            this.registerHandshakeListener();
            this.protocolLibEnabled = true;
         } else {
            this.protocolLibEnabled = false;
            this.plugin.getLogger().severe("Version gate needs ProtocolLib to inspect client protocol.");
         }
      }
   }

   void shutdown() {
      this.stopPackets();
   }

   private void registerHandshakeListener() {
      this.packetAdapter = new PacketAdapter(this.plugin, ListenerPriority.HIGHEST, Client.SET_PROTOCOL) {
         public void onPacketReceiving(PacketEvent event) {
            if (VersionGateModule.this.enabled) {
               Protocol intention;
               int protocol;
               try {
                  intention = (Protocol)event.getPacket().getProtocols().readSafely(0);
                  protocol = (Integer)event.getPacket().getIntegers().read(0);
               } catch (RuntimeException var7) {
                  this.plugin.getLogger().warning("Version gate could not read the handshake protocol: " + var7.getMessage());
                  return;
               }

               if (intention == Protocol.LOGIN && protocol < VersionGateModule.this.minimumProtocol) {
                  event.setCancelled(true);
                  Player player = event.getPlayer();
                  if (player == null) {
                     this.plugin.getLogger().warning("Version gate blocked an old-protocol login but could not send its kick message.");
                  } else {
                     try {
                        player.kickPlayer(VersionGateModule.LEGACY.serialize(VersionGateModule.rejectionMessage()));
                     } catch (RuntimeException var6) {
                        this.plugin.getLogger().warning("Version gate blocked an old-protocol login but could not send its kick message: " + var6.getMessage());
                     }
                  }
               }
            }
         }
      };
      ProtocolLibrary.getProtocolManager().addPacketListener(this.packetAdapter);
   }

   static Component rejectionMessage() {
      return LoginListener.text(
         "&#FF0000⚐ &8• &#FF0000ᴡʏᴍᴀɢᴀɴᴀ ᴡᴇʀѕᴊᴀ ᴏᴅ &#FF0000&n1&n.&n2&n1&n.&n1&n1&r&#FF0000 ᴅᴏ &#FF0000&nɴ&nᴀ&nᴊ&nɴ&nᴏ&nᴡ&nѕ&nᴢ&nᴇ&nᴊ&r&#FF0000."
      );
   }

   private void stopPackets() {
      if (this.packetAdapter != null) {
         ProtocolLibrary.getProtocolManager().removePacketListener(this.packetAdapter);
         this.packetAdapter = null;
      }
   }
}
