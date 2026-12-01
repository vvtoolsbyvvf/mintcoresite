package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.title.Title;
import net.luckperms.api.LuckPerms;
import net.luckperms.api.model.user.User;
import net.luckperms.api.node.Node;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.RegisteredServiceProvider;

public final class DiscordReward implements Listener {
   private static final Pattern VALID_USERNAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
   private static final Pattern VALID_DISCORD_ID = Pattern.compile("[0-9]{1,24}");
   private static final int MAX_MESSAGES = 20;
   private static final int MAX_RESPONSE_LENGTH = 1000000;
   private final LoginCore plugin;
   private final Set<UUID> claiming = new HashSet<>();
   private final File processedFile;
   private final YamlConfiguration processedData;
   private final HttpClient httpClient;
   private volatile String botToken = "";
   private volatile String channelId = "";
   private ScheduledExecutorService pollExecutor;

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP2"},
      justification = "The service uses its owning plugin lifecycle and configuration."
   )
   public DiscordReward(LoginCore plugin) {
      this.plugin = plugin;
      this.processedFile = new File(plugin.getDataFolder(), "discord-processed.yml");
      this.processedData = YamlConfiguration.loadConfiguration(this.processedFile);
      this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10L)).build();
   }

   public void startPolling() {
      this.stopPolling();
      String token = this.plugin.getConfig().getString("discord-reward.bot-token", "");
      String channelId = this.plugin.getConfig().getString("discord-reward.channel-id", "");
      if (token != null && !token.isBlank() && channelId != null && VALID_DISCORD_ID.matcher(channelId).matches()) {
         this.botToken = token;
         this.channelId = channelId;
         long interval = Math.max(1L, this.plugin.getConfig().getLong("discord-reward.poll-interval-seconds", 5L));
         this.pollExecutor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "MintCore-Discord-REST-Poller");
            thread.setDaemon(true);
            return thread;
         });
         this.pollExecutor.scheduleWithFixedDelay(this::pollMessages, 0L, interval, TimeUnit.SECONDS);
         this.plugin.getLogger().info("Uruchomiono odpytywanie Discord REST API co " + interval + " s.");
      } else {
         this.plugin.getLogger().warning("Discord reward polling nie wystartował: ustaw discord-reward.bot-token i prawidłowy discord-reward.channel-id.");
      }
   }

   public void reloadPolling() {
      this.startPolling();
   }

   public void shutdown() {
      this.stopPolling();
      this.claiming.clear();
   }

   private void stopPolling() {
      if (this.pollExecutor != null) {
         this.pollExecutor.shutdownNow();
         this.pollExecutor = null;
      }
   }

   private void pollMessages() {
      if (this.plugin.isEnabled()) {
         String token = this.botToken;
         String currentChannelId = this.channelId;
         if (!token.isBlank() && !currentChannelId.isBlank()) {
            URI uri = URI.create("https://discord.com/api/v10/channels/" + currentChannelId + "/messages?limit=20");
            HttpRequest request = HttpRequest.newBuilder(uri)
               .timeout(Duration.ofSeconds(15L))
               .header("Authorization", "Bot " + token)
               .header("Accept", "application/json")
               .GET()
               .build();

            try {
               HttpResponse<String> response = this.httpClient.send(request, BodyHandlers.ofString(StandardCharsets.UTF_8));
               if (response.statusCode() != 200) {
                  this.plugin
                     .getLogger()
                     .warning(
                        "Discord API zwróciło HTTP " + response.statusCode() + " przy odczycie wiadomości (sprawdź token, channel-id i uprawnienia bota)."
                     );
                  return;
               }

               if (response.body().length() > 1000000) {
                  this.plugin.getLogger().warning("Odpowiedź Discord API przekracza dozwolony rozmiar.");
                  return;
               }

               for (DiscordReward.PendingMessage message : this.parseMessages(response.body())) {
                  this.processMessage(message);
               }
            } catch (IOException var8) {
               if (!Thread.currentThread().isInterrupted()) {
                  this.plugin.getLogger().warning("Nie udało się połączyć z Discord API: " + var8.getMessage());
               }
            } catch (InterruptedException var9) {
               Thread.currentThread().interrupt();
            } catch (RuntimeException var10) {
               this.plugin.getLogger().warning("Nie udało się przetworzyć odpowiedzi Discord API: " + var10.getMessage());
            }
         }
      }
   }

   private List<DiscordReward.PendingMessage> parseMessages(String json) {
      if (new DiscordReward.JsonParser(json).parse() instanceof List<?> messages) {
         ArrayList result = new ArrayList();

         for (Object value : messages) {
            if (value instanceof Map<?, ?> message) {
               Object id = message.get("id");
               Object content = message.get("content");
               if (id instanceof String messageId
                  && content instanceof String messageContent
                  && VALID_DISCORD_ID.matcher(messageId).matches()
                  && messageContent.startsWith("REWARD|")) {
                  result.add(new DiscordReward.PendingMessage(messageId, messageContent));
               }
            }
         }

         return result;
      } else {
         throw new IllegalArgumentException("Discord API response is not an array.");
      }
   }

   private void processMessage(DiscordReward.PendingMessage message) {
      DiscordReward.MessageDecision decision;
      try {
         decision = (DiscordReward.MessageDecision)Bukkit.getScheduler()
            .callSyncMethod(this.plugin, () -> this.prepareMessage(message))
            .get(10L, TimeUnit.SECONDS);
      } catch (InterruptedException var4) {
         Thread.currentThread().interrupt();
         return;
      } catch (TimeoutException | ExecutionException var5) {
         this.plugin.getLogger().warning("Nie udało się przygotować nagrody Discord dla wiadomości " + message.id() + ": " + var5.getMessage());
         return;
      }

      if (!decision.skip()) {
         try {
            HttpResponse<String> response = this.httpClient
               .send(this.editMessageRequest(message.id(), decision.replacementContent()), BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
               this.plugin.getLogger().warning("Discord API zwróciło HTTP " + response.statusCode() + " podczas aktualizacji wiadomości " + message.id() + ".");
               return;
            }

            Bukkit.getScheduler().callSyncMethod(this.plugin, () -> {
               this.markProcessed(message.id());
               return null;
            }).get(10L, TimeUnit.SECONDS);
         } catch (IOException var6) {
            this.plugin.getLogger().warning("Nie udało się zaktualizować wiadomości Discord " + message.id() + ": " + var6.getMessage());
         } catch (InterruptedException var7) {
            Thread.currentThread().interrupt();
         } catch (TimeoutException | ExecutionException var8) {
            this.plugin.getLogger().warning("Nie udało się zapisać przetworzonej wiadomości Discord " + message.id() + ": " + var8.getMessage());
         }
      }
   }

   private DiscordReward.MessageDecision prepareMessage(DiscordReward.PendingMessage message) {
      String path = "messages." + message.id();
      if (this.processedData.getBoolean(path + ".processed", false)) {
         return DiscordReward.MessageDecision.skipMessage();
      } else {
         String replacement = this.processedData.getString(path + ".replacement");
         if (replacement != null) {
            return !this.ensurePendingReward(replacement) ? DiscordReward.MessageDecision.skipMessage() : new DiscordReward.MessageDecision(false, replacement);
         } else {
            String[] fields = message.content().split("\\|", -1);
            if (fields.length == 3 && VALID_DISCORD_ID.matcher(fields[1]).matches() && VALID_USERNAME.matcher(fields[2]).matches()) {
               String discordId = fields[1];
               String nickname = fields[2];
               Player player = Bukkit.getPlayerExact(nickname);
               String result;
               if (player == null) {
                  result = "FAILED|offline|" + discordId;
               } else if (this.plugin.hasUsedDiscordId(discordId)) {
                  result = "FAILED|duplicate|" + discordId;
               } else {
                  result = "DONE|" + discordId + "|" + nickname;
               }

               DiscordReward.MessageDecision decision = this.setReplacement(message.id(), result);
               if (decision.skip()) {
                  return decision;
               } else {
                  if (result.startsWith("DONE|")) {
                     if (!this.plugin.addDiscordRewardForDiscordId(nickname, discordId)) {
                        this.plugin
                           .getLogger()
                           .severe("Nie udało się zapisać nagrody Discord dla " + nickname + "; wiadomość " + message.id() + " pozostaje do ponowienia.");
                        return DiscordReward.MessageDecision.skipMessage();
                     }

                     this.claim(player);
                  }

                  return decision;
               }
            } else {
               this.plugin.getLogger().warning("Pominięto nieprawidłową wiadomość nagrody Discord " + message.id() + ".");
               return this.setReplacement(message.id(), "FAILED|invalid|unknown");
            }
         }
      }
   }

   private boolean ensurePendingReward(String replacement) {
      String[] fields = replacement.split("\\|", -1);
      if (fields.length == 3 && fields[0].equals("DONE") && VALID_DISCORD_ID.matcher(fields[1]).matches() && VALID_USERNAME.matcher(fields[2]).matches()) {
         Player player = Bukkit.getPlayerExact(fields[2]);
         if (this.plugin.hasUsedDiscordId(fields[1])) {
            if (player != null && this.plugin.hasDiscordReward(fields[2])) {
               this.claim(player);
            }

            return true;
         } else if (!this.plugin.addDiscordRewardForDiscordId(fields[2], fields[1])) {
            this.plugin.getLogger().severe("Nie udało się odzyskać niedokończonego zapisu nagrody Discord dla " + fields[2] + ".");
            return false;
         } else {
            if (player != null) {
               this.claim(player);
            }

            return true;
         }
      } else {
         return true;
      }
   }

   private DiscordReward.MessageDecision setReplacement(String messageId, String replacement) {
      String path = "messages." + messageId;
      this.processedData.set(path + ".replacement", replacement);
      if (!this.saveProcessedData()) {
         this.processedData.set(path + ".replacement", null);
         return DiscordReward.MessageDecision.skipMessage();
      } else {
         return new DiscordReward.MessageDecision(false, replacement);
      }
   }

   private HttpRequest editMessageRequest(String messageId, String content) {
      String escapedContent = content.replace("\\", "\\\\").replace("\"", "\\\"");
      String body = "{\"content\":\"" + escapedContent + "\"}";
      URI uri = URI.create("https://discord.com/api/v10/channels/" + this.channelId + "/messages/" + messageId);
      return HttpRequest.newBuilder(uri)
         .timeout(Duration.ofSeconds(15L))
         .header("Authorization", "Bot " + this.botToken)
         .header("Content-Type", "application/json")
         .header("Accept", "application/json")
         .method("PATCH", BodyPublishers.ofString(body, StandardCharsets.UTF_8))
         .build();
   }

   private void markProcessed(String messageId) {
      String path = "messages." + messageId;
      this.processedData.set(path + ".processed", true);
      if (!this.saveProcessedData()) {
         this.processedData.set(path + ".processed", false);
      }
   }

   private boolean saveProcessedData() {
      try {
         this.processedData.save(this.processedFile);
         return true;
      } catch (IOException var2) {
         this.plugin.getLogger().severe("Nie można zapisać discord-processed.yml: " + var2.getMessage());
         return false;
      }
   }

   public void openRewardMenu(Player player) {
      DiscordReward.RewardMenuHolder holder = new DiscordReward.RewardMenuHolder();
      Inventory inventory = Bukkit.createInventory(holder, 45, LoginListener.text("&f七在").decoration(TextDecoration.ITALIC, false));
      holder.inventory = inventory;
      ItemStack rewardPanel = this.createItem("discord-reward.gui.reward", Material.LIGHT_BLUE_STAINED_GLASS_PANE, "&bNagroda Discord", false);

      for (int slot : RewardMenuLayout.slots()) {
         inventory.setItem(slot, rewardPanel);
      }

      player.openInventory(inventory);
   }

   @EventHandler
   public void onRewardMenuClick(InventoryClickEvent event) {
      if (event.getView().getTopInventory().getHolder() instanceof DiscordReward.RewardMenuHolder) {
         event.setCancelled(true);
         if (event.getWhoClicked() instanceof Player player
            && event.getClickedInventory() == event.getView().getTopInventory()
            && RewardMenuLayout.contains(event.getRawSlot())) {
            this.claim(player);
         }
      }
   }

   @EventHandler
   public void onRewardMenuDrag(InventoryDragEvent event) {
      if (event.getView().getTopInventory().getHolder() instanceof DiscordReward.RewardMenuHolder) {
         event.setCancelled(true);
      }
   }

   public void notifyPendingReward(Player player) {
      if (this.plugin.hasDiscordReward(player.getName()) && this.plugin.isPlayerAuthenticated(player)) {
         String title = this.plugin.getConfig().getString("discord-reward.notify.title", "&bNagroda discord");
         String subtitle = this.plugin.getConfig().getString("discord-reward.notify.subtitle", "&7Wpisz /nagroda aby odebrać");
         player.showTitle(Title.title(LoginListener.text(title), LoginListener.text(subtitle)));
         String soundName = Objects.requireNonNullElse(this.plugin.getConfig().getString("discord-reward.notify.sound"), "BLOCK_NOTE_BLOCK_PLING");

         try {
            Sound sound = Sound.valueOf(soundName.toUpperCase(Locale.ROOT));
            player.playSound(
               player.getLocation(),
               sound,
               (float)this.plugin.getConfig().getDouble("discord-reward.notify.volume", 1.0),
               (float)this.plugin.getConfig().getDouble("discord-reward.notify.pitch", 1.0)
            );
         } catch (IllegalArgumentException var6) {
            this.plugin.getLogger().warning("Nieprawidłowy dźwięk discord-reward.notify.sound: " + soundName);
         }
      }
   }

   public boolean givePendingReward(String playerName) {
      if (playerName != null && VALID_USERNAME.matcher(playerName).matches()) {
         this.plugin.addDiscordReward(playerName);
         Player player = Bukkit.getPlayerExact(playerName);
         if (player != null) {
            this.notifyPendingReward(player);
         }

         return true;
      } else {
         return false;
      }
   }

   private void claim(Player player) {
      String playerName = player.getName();
      if (!this.plugin.hasDiscordReward(playerName)) {
         this.send(player, "discord-reward.messages.no-pending", "&cNie masz oczekującej nagrody Discord.");
      } else {
         UUID uuid = player.getUniqueId();
         if (this.claiming.add(uuid)) {
            RegisteredServiceProvider<LuckPerms> registration = Bukkit.getServicesManager().getRegistration(LuckPerms.class);
            if (registration != null && this.plugin.getServer().getPluginManager().isPluginEnabled("LuckPerms")) {
               LuckPerms luckPerms = (LuckPerms)registration.getProvider();
               String group = this.plugin.getConfig().getString("discord-reward.reward.group", "vip");
               if (group != null && group.matches("[A-Za-z0-9_.-]+")) {
                  long days = Math.max(1L, Math.min(36500L, this.plugin.getConfig().getLong("discord-reward.reward.duration-days", 3L)));
                  User user = luckPerms.getUserManager().getUser(uuid);
                  CompletableFuture<User> loadedUser = user == null ? luckPerms.getUserManager().loadUser(uuid) : CompletableFuture.completedFuture(user);
                  loadedUser.<Void>thenCompose(loaded -> {
                        loaded.data().add(Node.builder("group." + group).expiry(Duration.ofDays(days)).build());
                        return luckPerms.getUserManager().saveUser(loaded);
                     })
                     .whenComplete(
                        (ignored, failure) -> {
                           if (this.plugin.isEnabled()) {
                              Bukkit.getScheduler()
                                 .runTask(
                                    this.plugin,
                                    () -> {
                                       this.claiming.remove(uuid);
                                       if (failure != null) {
                                          this.plugin
                                             .getLogger()
                                             .severe("Nie udało się przyznać grupy LuckPerms graczowi " + playerName + ": " + failure.getMessage());
                                          if (player.isOnline()) {
                                             this.send(
                                                player,
                                                "discord-reward.messages.claim-error",
                                                "&cNie udało się przyznać nagrody. Skontaktuj się z administracją."
                                             );
                                          }
                                       } else {
                                          if (this.plugin.hasDiscordReward(playerName)) {
                                             this.plugin.removeDiscordReward(playerName);
                                          }

                                          if (player.isOnline()) {
                                             this.send(
                                                player,
                                                "discord-reward.messages.claimed",
                                                "&aOdebrano rangę VIP na {days} dni!",
                                                Map.of("{days}", Long.toString(days))
                                             );
                                             String title = this.plugin.getConfig().getString("discord-reward.claimed-title", "&#2DFF00&lɴᴀɢʀᴏᴅᴀ ᴅɪѕᴄᴏʀᴅ");
                                             String subtitle = this.plugin
                                                .getConfig()
                                                .getString("discord-reward.claimed-subtitle", "<#5FFF3C>ᴢᴏѕᴛᴀłᴀ ᴏᴅᴇʙʀᴀɴᴀ");
                                             player.showTitle(Title.title(LoginListener.text(title), LoginListener.text(subtitle)));
                                             if (player.getOpenInventory().getTopInventory().getHolder() instanceof DiscordReward.RewardMenuHolder) {
                                                player.closeInventory();
                                             }
                                          }
                                       }
                                    }
                                 );
                           }
                        }
                     );
               } else {
                  this.claiming.remove(uuid);
                  this.send(player, "discord-reward.messages.claim-error", "&cNie udało się przyznać nagrody. Skontaktuj się z administracją.");
                  this.plugin.getLogger().severe("Nieprawidłowa nazwa grupy LuckPerms w discord-reward.reward.group.");
               }
            } else {
               this.claiming.remove(uuid);
               this.send(player, "discord-reward.messages.luckperms-missing", "&cNagroda jest chwilowo niedostępna. Skontaktuj się z administracją.");
               this.plugin.getLogger().warning("Nie przyznano nagrody Discord graczowi " + playerName + ": LuckPerms nie jest dostępny.");
            }
         }
      }
   }

   private ItemStack createItem(String path, Material fallback, String fallbackName, boolean useConfiguredMaterial) {
      String materialName = this.plugin.getConfig().getString(path + ".material", fallback.name());
      Material material = useConfiguredMaterial && materialName != null ? Material.matchMaterial(materialName) : fallback;
      if (material == null || !material.isItem()) {
         this.plugin.getLogger().warning("Nieprawidłowy materiał " + materialName + " w " + path + ".material; używam " + fallback.name() + ".");
         material = fallback;
      }

      ItemStack item = new ItemStack(material);
      ItemMeta meta = item.getItemMeta();
      if (meta != null) {
         meta.displayName(LoginListener.text(this.plugin.getConfig().getString(path + ".name", fallbackName)).decoration(TextDecoration.ITALIC, false));
         List<String> lore = this.plugin.getConfig().getStringList(path + ".lore");
         if (!lore.isEmpty()) {
            meta.lore(lore.stream().map(LoginListener::text).map(line -> line.decoration(TextDecoration.ITALIC, false)).toList());
         }

         if (!item.setItemMeta(meta)) {
            throw new IllegalStateException("Nie można ustawić metadanych przedmiotu nagrody " + path);
         }
      }

      return item;
   }

   private void send(CommandSender sender, String path, String fallback) {
      this.send(sender, path, fallback, Map.of());
   }

   public void send(CommandSender sender, String path, String fallback, Map<String, String> replacements) {
      String message = this.plugin.getConfig().getString(path, fallback);
      if (message == null) {
         message = fallback;
      }

      for (Entry<String, String> replacement : replacements.entrySet()) {
         message = message.replace(replacement.getKey(), replacement.getValue());
      }

      sender.sendMessage(LoginListener.text(message));
   }

   private static final class JsonParser {
      private final String json;
      private int position;

      private JsonParser(String json) {
         this.json = json;
      }

      private Object parse() {
         Object value = this.readValue();
         this.skipWhitespace();
         if (this.position != this.json.length()) {
            throw new IllegalArgumentException("Extra data after JSON value.");
         } else {
            return value;
         }
      }

      private Object readValue() {
         this.skipWhitespace();
         if (this.position >= this.json.length()) {
            throw new IllegalArgumentException("Unexpected end of JSON.");
         } else {
            return switch (this.json.charAt(this.position)) {
               case '"' -> this.readString();
               case '[' -> this.readArray();
               case 'f' -> this.readLiteral("false", Boolean.FALSE);
               case 'n' -> this.readLiteral("null", null);
               case 't' -> this.readLiteral("true", Boolean.TRUE);
               case '{' -> this.readObject();
               default -> this.readNumber();
            };
         }
      }

      private List<Object> readArray() {
         this.position++;
         List<Object> values = new ArrayList<>();
         this.skipWhitespace();
         if (this.take(']')) {
            return values;
         } else {
            do {
               values.add(this.readValue());
               this.skipWhitespace();
               if (this.take(']')) {
                  return values;
               }
            } while (this.take(','));

            throw new IllegalArgumentException("Invalid JSON array.");
         }
      }

      private Map<String, Object> readObject() {
         this.position++;
         LinkedHashMap<String, Object> values = new LinkedHashMap<>();
         this.skipWhitespace();
         if (this.take('}')) {
            return values;
         } else {
            do {
               this.skipWhitespace();
               if (this.position >= this.json.length() || this.json.charAt(this.position) != '"') {
                  throw new IllegalArgumentException("Expected JSON object key.");
               }

               String key = this.readString();
               this.skipWhitespace();
               if (!this.take(':')) {
                  throw new IllegalArgumentException("Expected ':' in JSON object.");
               }

               values.put(key, this.readValue());
               this.skipWhitespace();
               if (this.take('}')) {
                  return values;
               }
            } while (this.take(','));

            throw new IllegalArgumentException("Invalid JSON object.");
         }
      }

      private String readString() {
         if (!this.take('"')) {
            throw new IllegalArgumentException("Expected JSON string.");
         } else {
            StringBuilder value = new StringBuilder();

            while (this.position < this.json.length()) {
               char character = this.json.charAt(this.position++);
               if (character == '"') {
                  return value.toString();
               }

               if (character < ' ') {
                  throw new IllegalArgumentException("Control character in JSON string.");
               }

               if (character != '\\') {
                  value.append(character);
               } else {
                  if (this.position >= this.json.length()) {
                     throw new IllegalArgumentException("Invalid JSON escape.");
                  }

                  char escaped = this.json.charAt(this.position++);
                  switch (escaped) {
                     case '"':
                     case '/':
                     case '\\':
                        value.append(escaped);
                        break;
                     case 'b':
                        value.append('\b');
                        break;
                     case 'f':
                        value.append('\f');
                        break;
                     case 'n':
                        value.append('\n');
                        break;
                     case 'r':
                        value.append('\r');
                        break;
                     case 't':
                        value.append('\t');
                        break;
                     case 'u':
                        value.append(this.readUnicodeEscape());
                        break;
                     default:
                        throw new IllegalArgumentException("Invalid JSON escape.");
                  }
               }
            }

            throw new IllegalArgumentException("Unterminated JSON string.");
         }
      }

      private char readUnicodeEscape() {
         if (this.position + 4 > this.json.length()) {
            throw new IllegalArgumentException("Invalid Unicode escape.");
         } else {
            int code = 0;

            for (int index = 0; index < 4; index++) {
               int digit = Character.digit(this.json.charAt(this.position++), 16);
               if (digit < 0) {
                  throw new IllegalArgumentException("Invalid Unicode escape.");
               }

               code = code * 16 + digit;
            }

            return (char)code;
         }
      }

      private Object readNumber() {
         int start = this.position;

         while (this.position < this.json.length() && "-+0123456789.eE".indexOf(this.json.charAt(this.position)) >= 0) {
            this.position++;
         }

         if (start == this.position) {
            throw new IllegalArgumentException("Invalid JSON value.");
         } else {
            return this.json.substring(start, this.position);
         }
      }

      private Object readLiteral(String literal, Object value) {
         if (!this.json.startsWith(literal, this.position)) {
            throw new IllegalArgumentException("Invalid JSON literal.");
         } else {
            this.position = this.position + literal.length();
            return value;
         }
      }

      private void skipWhitespace() {
         while (this.position < this.json.length() && Character.isWhitespace(this.json.charAt(this.position))) {
            this.position++;
         }
      }

      private boolean take(char expected) {
         if (this.position < this.json.length() && this.json.charAt(this.position) == expected) {
            this.position++;
            return true;
         } else {
            return false;
         }
      }
   }

   private record MessageDecision(boolean skip, String replacementContent) {
      private static DiscordReward.MessageDecision skipMessage() {
         return new DiscordReward.MessageDecision(true, "");
      }
   }

   private record PendingMessage(String id, String content) {
   }

   private static final class RewardMenuHolder implements InventoryHolder {
      private Inventory inventory;

      @SuppressFBWarnings(
         value = {"EI_EXPOSE_REP"},
         justification = "Bukkit requires the holder to return the inventory it identifies."
      )
      public Inventory getInventory() {
         return this.inventory;
      }
   }
}
