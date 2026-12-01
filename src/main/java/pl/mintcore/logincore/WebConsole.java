package pl.mintcore.logincore;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

public final class WebConsole implements Listener {
   private static final int MAX_EVENTS = 500;
   private static final int MAX_RELAY_BATCH = 100;
   private static final int MAX_REQUEST_BYTES = 4096;
   private static final long MAIN_THREAD_TIMEOUT_SECONDS = 10L;
   private static final GsonComponentSerializer COMPONENT_SERIALIZER = GsonComponentSerializer.gson();
   private static final PlainTextComponentSerializer PLAIN_SERIALIZER = PlainTextComponentSerializer.plainText();

   private final JavaPlugin plugin;
   private final List<WebEvent> events = new ArrayList<>();
   private final List<WebEvent> relayEvents = new ArrayList<>();
   private final Map<String, List<String>> relayCompletions = new ConcurrentHashMap<>();
   private final Logger rootLogger = Logger.getLogger("");
   private HttpServer server;
   private ExecutorService executor;
   private ScheduledExecutorService relayExecutor;
   private HttpClient relayClient;
   private Handler logHandler;
   private String token;
   private String relayUrl;
   private String relaySecret;
   private volatile String watchedPlayerId;
   private volatile long lastRelayWarning;
   private boolean relayMode;

   WebConsole(JavaPlugin plugin) {
      this.plugin = plugin;
   }

   void start() throws IOException {
      if (!this.plugin.getConfig().getBoolean("web-console.enabled", true)) {
         this.plugin.getLogger().info("Webowa konsola MintCore jest wyłączona w konfiguracji.");
         return;
      }

      this.migrateRelayDefaults();
      this.relayMode = this.plugin.getConfig().getBoolean("web-console.relay.enabled", false);
      if (this.relayMode) {
         this.relayUrl = this.plugin.getConfig().getString("web-console.relay.url", "").trim();
         this.relaySecret = this.readSecret("MINTCORE_RELAY_SECRET", "web-console.relay.secret");
         URI relayUri = URI.create(this.relayUrl);
         if (!"https".equalsIgnoreCase(relayUri.getScheme()) || relayUri.getHost() == null) {
            throw new IllegalArgumentException("Web-console relay wymaga adresu HTTPS, np. https://twoja-strona/bridge.php.");
         }
         if (this.relaySecret.length() < 64) {
            throw new IllegalArgumentException("web-console.relay.secret musi mieć co najmniej 64 znaki.");
         }
         this.installLogHandler();
         this.relayClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
         this.relayExecutor = Executors.newSingleThreadScheduledExecutor();
         this.relayExecutor.scheduleWithFixedDelay(this::pollRelay, 0L, 2L, TimeUnit.SECONDS);
         this.plugin.getLogger().info("Webowa konsola MintCore łączy się z zabezpieczonym relay HTTPS.");
         return;
      }

      this.token = this.readSecret("MINTCORE_WEB_CONSOLE_TOKEN", "web-console.token");
      if (this.token.isEmpty()) {
         byte[] secret = new byte[32];
         new SecureRandom().nextBytes(secret);
         this.token = HexFormat.of().formatHex(secret);
         this.plugin.getConfig().set("web-console.token", this.token);
         this.plugin.saveConfig();
         this.plugin.getLogger().info("Wygenerowano token webowej konsoli; znajdziesz go w plugins/MintCore/config.yml.");
      }

      String host = this.plugin.getConfig().getString("web-console.host", "127.0.0.1").trim();
      int port = this.plugin.getConfig().getInt("web-console.port", 8765);
      if (host.isEmpty() || port < 1 || port > 65535) {
         throw new IllegalArgumentException("Nieprawidłowy adres lub port web-console w config.yml.");
      }
      this.server = HttpServer.create(new InetSocketAddress(host, port), 32);
      this.server.createContext("/api/", this::handleApi);
      this.server.createContext("/", this::handleStaticFile);
      this.executor = Executors.newFixedThreadPool(4);
      this.server.setExecutor(this.executor);
      this.server.start();
      this.installLogHandler();
      this.plugin.getLogger().info("Webowa konsola MintCore działa pod http://" + host + ":" + port + "/");
   }

   private void migrateRelayDefaults() {
      if (this.plugin.getConfig().getBoolean("web-console.relay.defaults-migrated", false)) {
         return;
      }

      String relayUrl = this.plugin.getConfig().getString("web-console.relay.url", "").trim();
      if (!this.plugin.getConfig().getBoolean("web-console.relay.enabled", false) && relayUrl.isEmpty()) {
         this.plugin.getConfig().set("web-console.relay.enabled", true);
         this.plugin.getConfig().set("web-console.relay.url", "https://mintcoresite-production.up.railway.app/bridge.php");
         this.plugin.getLogger().info("Ustawiono domyślny relay MintCore w config.yml.");
      }
      this.plugin.getConfig().set("web-console.relay.defaults-migrated", true);
      this.plugin.saveConfig();
   }

   private String readSecret(String environmentVariable, String configPath) {
      String environmentValue = System.getenv(environmentVariable);
      if (environmentValue != null && !environmentValue.isBlank()) {
         return environmentValue.trim();
      }
      return this.plugin.getConfig().getString(configPath, "").trim();
   }

   private void installLogHandler() {
      this.logHandler = new Handler() {
         @Override
         public void publish(LogRecord record) {
            if (record == null || !this.isLoggable(record)) {
               return;
            }
            String message = record.getMessage();
            if (message == null) {
               message = "";
            }
            if (record.getParameters() != null && record.getParameters().length > 0) {
               message = java.text.MessageFormat.format(message, record.getParameters());
            }
            if (record.getThrown() != null) {
               message += " — " + record.getThrown().getClass().getSimpleName() + ": " + record.getThrown().getMessage();
            }
            WebConsole.this.addEvent(new WebEvent(
               record.getMillis(),
               record.getLevel().getName(),
               message,
               null,
               null
            ));
         }

         @Override
         public void flush() {
         }

         @Override
         public void close() {
         }
      };
      this.rootLogger.addHandler(this.logHandler);
   }

   void shutdown() {
      if (this.server != null) {
         this.server.stop(0);
         this.server = null;
      }
      if (this.executor != null) {
         this.executor.shutdownNow();
         this.executor = null;
      }
      if (this.relayExecutor != null) {
         this.relayExecutor.shutdownNow();
         this.relayExecutor = null;
      }
      if (this.logHandler != null) {
         this.rootLogger.removeHandler(this.logHandler);
         this.logHandler = null;
      }
   }

   @EventHandler
   public void onChat(AsyncChatEvent event) {
      this.addEvent(new WebEvent(
         System.currentTimeMillis(),
         "CHAT",
         PLAIN_SERIALIZER.serialize(event.message()),
         event.getPlayer().getName(),
         COMPONENT_SERIALIZER.serialize(event.message())
      ));
   }

   private void handleApi(HttpExchange exchange) throws IOException {
      try (exchange) {
         if (!this.authorized(exchange)) {
            this.sendJson(exchange, 401, "{\"error\":\"Nieprawidłowy token.\"}");
            return;
         }

         String path = exchange.getRequestURI().getPath();
         if ("/api/state".equals(path) && "GET".equals(exchange.getRequestMethod())) {
            this.handleState(exchange);
            return;
         }
         if ("/api/tab-complete".equals(path) && "POST".equals(exchange.getRequestMethod())) {
            this.handleTabComplete(exchange);
            return;
         }
         if ("/api/command".equals(path) && "POST".equals(exchange.getRequestMethod())) {
            this.handleCommand(exchange);
            return;
         }
         this.sendJson(exchange, 404, "{\"error\":\"Nie znaleziono endpointu.\"}");
      } catch (IOException exception) {
         throw exception;
      } catch (RequestException exception) {
         this.sendJson(exchange, 400, "{\"error\":" + quote(exception.getMessage()) + "}");
      } catch (Exception exception) {
         this.plugin.getLogger().log(java.util.logging.Level.SEVERE, "Błąd obsługi żądania webowej konsoli.", exception);
         if (exchange.getResponseCode() == -1) {
            this.sendJson(exchange, 500, "{\"error\":\"Wystąpił błąd serwera.\"}");
         }
      }
   }

   private void handleState(HttpExchange exchange) throws IOException, Exception {
      String selectedPlayer = this.queryParameters(exchange.getRequestURI().getRawQuery()).get("player");
      StateSnapshot snapshot = this.callOnMainThread(() -> this.createStateSnapshot(selectedPlayer));
      StringBuilder json = new StringBuilder("{\"online\":").append(snapshot.onlineCount())
         .append(",\"players\":").append(snapshot.playersJson())
         .append(",\"sectors\":").append(snapshot.sectorsJson())
         .append(",\"gui\":").append(snapshot.guiJson())
         .append(",\"events\":");
      synchronized (this.events) {
         json.append('[');
         for (int index = 0; index < this.events.size(); index++) {
            if (index > 0) {
               json.append(',');
            }
            json.append(this.events.get(index).toJson());
         }
         json.append(']');
      }
      json.append('}');
      this.sendJson(exchange, 200, json.toString());
   }

   private void handleTabComplete(HttpExchange exchange) throws IOException, Exception {
      byte[] body;
      try (InputStream input = exchange.getRequestBody(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
         output.write(input.readNBytes(MAX_REQUEST_BYTES + 1));
         body = output.toByteArray();
      }
      if (body.length > MAX_REQUEST_BYTES) {
         this.sendJson(exchange, 413, "{\"error\":\"Żądanie jest za duże.\"}");
         return;
      }

      Map<String, String> parameters = this.queryParameters(new String(body, StandardCharsets.UTF_8));
      String command = parameters.getOrDefault("command", "");
      String playerId = parameters.getOrDefault("player", "").trim();
      if (command.startsWith("/")) {
         command = command.substring(1);
      }
      if (command.length() > 1024 || command.indexOf('\n') >= 0 || command.indexOf('\r') >= 0 || command.indexOf('\0') >= 0) {
         this.sendJson(exchange, 400, "{\"error\":\"Wpisz fragment jednej komendy o długości do 1024 znaków.\"}");
         return;
      }

      String safeCommand = command;
      List<String> suggestions = this.callOnMainThread(() -> this.tabComplete(safeCommand, playerId));
      StringBuilder json = new StringBuilder("{\"suggestions\":[");
      for (int index = 0; index < suggestions.size(); index++) {
         if (index > 0) {
            json.append(',');
         }
         json.append(quote(suggestions.get(index)));
      }
      this.sendJson(exchange, 200, json.append("]}").toString());
   }

   private void handleCommand(HttpExchange exchange) throws IOException, Exception {
      byte[] body;
      try (InputStream input = exchange.getRequestBody(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
         output.write(input.readNBytes(MAX_REQUEST_BYTES + 1));
         body = output.toByteArray();
      }
      if (body.length > MAX_REQUEST_BYTES) {
         this.sendJson(exchange, 413, "{\"error\":\"Żądanie jest za duże.\"}");
         return;
      }

      Map<String, String> parameters = this.queryParameters(new String(body, StandardCharsets.UTF_8));
      String command = parameters.getOrDefault("command", "").trim();
      String playerId = parameters.getOrDefault("player", "").trim();
      if (command.startsWith("/")) {
         command = command.substring(1);
      }
      if (command.isEmpty() || command.length() > 1024 || command.indexOf('\n') >= 0 || command.indexOf('\r') >= 0 || command.indexOf('\0') >= 0) {
         this.sendJson(exchange, 400, "{\"error\":\"Wpisz jedną komendę o długości do 1024 znaków.\"}");
         return;
      }

      String safeCommand = command;
      boolean dispatched = this.callOnMainThread(() -> this.dispatchCommand(safeCommand, playerId));

      if (!dispatched) {
         this.sendJson(exchange, 200, "{\"ok\":false,\"message\":\"Komenda jest nieznana lub nie można jej wykonać.\"}");
      } else {
         this.sendJson(exchange, 200, "{\"ok\":true,\"message\":\"Komenda została wysłana.\"}");
      }
   }

   private boolean dispatchCommand(String command, String playerId) {
         if (command.isEmpty() || command.length() > 1024 || command.indexOf('\n') >= 0 || command.indexOf('\r') >= 0 || command.indexOf('\0') >= 0) {
            throw new RequestException("Wpisz jedną komendę o długości do 1024 znaków.");
         }

         CommandSender sender = Bukkit.getConsoleSender();
         String senderName = "Konsola";
         if (playerId != null && !playerId.isBlank()) {
            UUID uuid;
            try {
               uuid = UUID.fromString(playerId);
            } catch (IllegalArgumentException exception) {
               throw new RequestException("Nieprawidłowy identyfikator gracza.");
            }
            Player player = Bukkit.getPlayer(uuid);
            if (player == null) {
               throw new RequestException("Wybrany gracz nie jest już online.");
            }
            sender = player;
            senderName = player.getName();
         }

         this.addEvent(new WebEvent(
            System.currentTimeMillis(),
            "COMMAND",
            senderName + " › /" + command,
            null,
            null
         ));
         boolean dispatched = Bukkit.dispatchCommand(sender, command);
         if (!dispatched) {
            this.addEvent(new WebEvent(System.currentTimeMillis(), "WARNING", "Nieznana komenda: /" + command, null, null));
         }
         return dispatched;
   }

   private StateSnapshot createStateSnapshot(String playerId) {
      List<? extends Player> onlinePlayers = Bukkit.getOnlinePlayers().stream()
         .sorted(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER))
         .toList();
      Map<String, List<Player>> occupiedSectors = new TreeMap<>(
         Comparator.comparingInt((String name) -> Integer.parseInt(name.substring(1)))
      );
      SectorService sectorService = this.plugin instanceof LoginCore loginCore ? loginCore.getSectorService() : null;
      StringBuilder players = new StringBuilder("[");
      for (int index = 0; index < onlinePlayers.size(); index++) {
         if (index > 0) {
            players.append(',');
         }
         Player player = onlinePlayers.get(index);
         players.append("{\"id\":").append(quote(player.getUniqueId().toString()))
            .append(",\"name\":").append(quote(player.getName()))
            .append(",\"world\":").append(quote(player.getWorld().getName()))
            .append(",\"mode\":").append(quote(player.getGameMode().name())).append('}');
         String sectorName = sectorService == null ? "" : sectorService.sectorName(player.getWorld());
         if (sectorName.matches("S\\d+")) {
            occupiedSectors.computeIfAbsent(sectorName, ignored -> new ArrayList<>()).add(player);
         }
      }
      players.append(']');

      StringBuilder sectorsJson = new StringBuilder("[");
      int sectorIndex = 0;
      for (Map.Entry<String, List<Player>> entry : occupiedSectors.entrySet()) {
         if (sectorIndex++ > 0) {
            sectorsJson.append(',');
         }
         sectorsJson.append("{\"name\":").append(quote(entry.getKey()))
            .append(",\"count\":").append(entry.getValue().size()).append(",\"players\":[");
         for (int index = 0; index < entry.getValue().size(); index++) {
            if (index > 0) {
               sectorsJson.append(',');
            }
            sectorsJson.append(quote(entry.getValue().get(index).getName()));
         }
         sectorsJson.append("]}");
      }
      sectorsJson.append(']');

      String guiJson = "null";
      if (playerId != null && !playerId.isBlank()) {
         try {
            Player player = Bukkit.getPlayer(UUID.fromString(playerId));
            if (player != null) {
               Inventory view = player.getOpenInventory().getTopInventory();
               if (view.getType() != InventoryType.CRAFTING && view.getSize() > 0) {
                  guiJson = this.inventoryJson(player, view);
               }
            }
         } catch (IllegalArgumentException ignored) {
            guiJson = "null";
         }
      }
      return new StateSnapshot(onlinePlayers.size(), players.toString(), sectorsJson.toString(), guiJson);
   }

   private List<String> tabComplete(String command, String playerId) {
      String commandLine = command.startsWith("/") ? command.substring(1) : command;
      CommandSender sender = Bukkit.getConsoleSender();
      if (playerId != null && !playerId.isBlank()) {
         UUID uuid;
         try {
            uuid = UUID.fromString(playerId);
         } catch (IllegalArgumentException exception) {
            throw new RequestException("Nieprawidłowy identyfikator gracza.");
         }
         Player player = Bukkit.getPlayer(uuid);
         if (player == null) {
            throw new RequestException("Wybrany gracz nie jest już online.");
         }
         sender = player;
      }

      List<String> suggestions = Bukkit.getCommandMap().tabComplete(sender, commandLine);
      return suggestions == null ? List.of() : suggestions.stream().distinct().limit(100).toList();
   }

   private String inventoryJson(Player player, Inventory inventory) {
      int size = Math.min(inventory.getSize(), 54);
      StringBuilder json = new StringBuilder("{\"player\":").append(quote(player.getName()))
         .append(",\"title\":").append(quote(PLAIN_SERIALIZER.serialize(player.getOpenInventory().title())))
         .append(",\"size\":").append(size).append(",\"slots\":[");
      for (int slot = 0; slot < size; slot++) {
         if (slot > 0) {
            json.append(',');
         }
         json.append(this.itemJson(inventory.getItem(slot)));
      }
      return json.append("]}").toString();
   }

   private String itemJson(ItemStack item) {
      if (item == null || item.getType().isAir()) {
         return "null";
      }
      ItemMeta meta = item.getItemMeta();
      Component displayName = meta == null ? null : meta.displayName();
      String name = displayName == null ? item.getType().name().replace('_', ' ').toLowerCase(java.util.Locale.ROOT) : PLAIN_SERIALIZER.serialize(displayName);
      String nameComponent = displayName == null ? "null" : COMPONENT_SERIALIZER.serialize(displayName);
      List<Component> lore = meta == null ? null : meta.lore();
      StringBuilder json = new StringBuilder("{\"material\":").append(quote(item.getType().name()))
         .append(",\"amount\":").append(item.getAmount())
         .append(",\"name\":").append(quote(name))
         .append(",\"nameComponent\":").append(nameComponent)
         .append(",\"lore\":[");
      if (lore != null) {
         for (int index = 0; index < lore.size(); index++) {
            if (index > 0) {
               json.append(',');
            }
            json.append("{\"text\":").append(quote(PLAIN_SERIALIZER.serialize(lore.get(index))))
               .append(",\"component\":").append(COMPONENT_SERIALIZER.serialize(lore.get(index))).append('}');
         }
      }
      return json.append("]}").toString();
   }

   private RelayPayload createRelayPayload() {
      StateSnapshot snapshot = this.createStateSnapshot(this.watchedPlayerId);
      List<WebEvent> outgoingEvents;
      synchronized (this.events) {
         outgoingEvents = List.copyOf(this.relayEvents.subList(0, Math.min(MAX_RELAY_BATCH, this.relayEvents.size())));
      }
      Map<String, List<String>> outgoingCompletions = Map.copyOf(this.relayCompletions);

      StringBuilder json = new StringBuilder("{\"state\":{\"online\":").append(snapshot.onlineCount())
         .append(",\"players\":").append(snapshot.playersJson())
         .append(",\"sectors\":").append(snapshot.sectorsJson())
         .append(",\"gui\":").append(snapshot.guiJson())
         .append(",\"completionResults\":[");
      List<String> completionIds = new ArrayList<>(outgoingCompletions.keySet());
      for (int index = 0; index < completionIds.size(); index++) {
         if (index > 0) {
            json.append(',');
         }
         String id = completionIds.get(index);
         json.append("{\"id\":").append(quote(id)).append(",\"suggestions\":[");
         List<String> suggestions = outgoingCompletions.get(id);
         for (int suggestionIndex = 0; suggestionIndex < suggestions.size(); suggestionIndex++) {
            if (suggestionIndex > 0) {
               json.append(',');
            }
            json.append(quote(suggestions.get(suggestionIndex)));
         }
         json.append("]}");
      }
      json.append("]},\"events\":[");
      List<String> eventIds = new ArrayList<>(outgoingEvents.size());
      for (int index = 0; index < outgoingEvents.size(); index++) {
         if (index > 0) {
            json.append(',');
         }
         WebEvent event = outgoingEvents.get(index);
         json.append(event.toJson());
         eventIds.add(event.id());
      }
      json.append("]}");
      return new RelayPayload(json.toString(), eventIds, completionIds);
   }

   private void pollRelay() {
      try {
         RelayPayload payload = this.callOnMainThread(this::createRelayPayload);
         HttpRequest request = HttpRequest.newBuilder(URI.create(this.relayUrl))
            .timeout(Duration.ofSeconds(10))
            .header("X-MintCore-Relay-Key", this.relaySecret)
            .header("Content-Type", "application/json; charset=utf-8")
            .POST(HttpRequest.BodyPublishers.ofString(payload.body(), StandardCharsets.UTF_8))
            .build();
         HttpResponse<String> response = this.relayClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
         if (response.statusCode() != 200) {
            throw new IOException("Relay zwrócił HTTP " + response.statusCode() + ".");
         }

         synchronized (this.events) {
            Set<String> acknowledged = new HashSet<>(payload.eventIds());
            this.relayEvents.removeIf(event -> acknowledged.contains(event.id()));
         }

         String[] fields = response.body().strip().split("\\t", -1);
         if (fields.length < 4 || fields.length > 6) {
            throw new IOException("Relay zwrócił nieprawidłową odpowiedź.");
         }
         if (fields.length >= 6 && !fields[5].isBlank()) {
            for (String id : fields[5].split(",")) {
               this.relayCompletions.remove(id);
            }
         }
         this.watchedPlayerId = "-".equals(fields[0]) ? null : fields[0];
         if (!"-".equals(fields[1])) {
            String command = new String(Base64.getDecoder().decode(fields[3]), StandardCharsets.UTF_8);
            String playerId = "-".equals(fields[2]) ? "" : fields[2];
            String kind = fields.length >= 5 ? fields[4] : "command";
            if ("complete".equals(kind)) {
               String requestId = fields[1];
               List<String> suggestions = this.callOnMainThread(() -> this.tabComplete(command, playerId));
               this.relayCompletions.put(requestId, suggestions);
            } else {
               this.callOnMainThread(() -> this.dispatchCommand(command, playerId));
            }
         }
         this.lastRelayWarning = 0L;
      } catch (InterruptedException exception) {
         Thread.currentThread().interrupt();
      } catch (java.util.concurrent.ExecutionException exception) {
         this.reportRelayFailure(exception.getCause() == null ? exception : exception.getCause());
      } catch (TimeoutException | IOException | IllegalArgumentException | RequestException exception) {
         this.reportRelayFailure(exception);
      }
   }

   private void reportRelayFailure(Throwable failure) {
      long now = System.currentTimeMillis();
      if (now - this.lastRelayWarning >= 60_000L) {
         this.lastRelayWarning = now;
         this.plugin.getLogger().log(
            java.util.logging.Level.WARNING,
            "Połączenie z relay webowej konsoli nie powiodło się; ponawiam próbę.",
            failure
         );
      }
   }

   private void handleStaticFile(HttpExchange exchange) throws IOException {
      try (exchange) {
         if (!"GET".equals(exchange.getRequestMethod())) {
            this.sendJson(exchange, 405, "{\"error\":\"Dozwolona jest tylko metoda GET.\"}");
            return;
         }
         String path = exchange.getRequestURI().getPath();
         if ("/".equals(path)) {
            path = "/index.html";
         }
         if (path.contains("..") || path.contains("\\") || path.contains("%")) {
            this.sendJson(exchange, 404, "{\"error\":\"Nie znaleziono pliku.\"}");
            return;
         }

         String resource = "/web" + path;
         String contentType;
         if (path.endsWith(".html")) {
            contentType = "text/html; charset=utf-8";
         } else if (path.endsWith(".otf")) {
            contentType = "font/otf";
         } else if (path.endsWith(".css")) {
            contentType = "text/css; charset=utf-8";
         } else if (path.endsWith(".js")) {
            contentType = "text/javascript; charset=utf-8";
         } else {
            this.sendJson(exchange, 404, "{\"error\":\"Nie znaleziono pliku.\"}");
            return;
         }

         byte[] content;
         if ("/relay-config.js".equals(path)) {
            content = "window.MINTCORE_RELAY = false;\n".getBytes(StandardCharsets.UTF_8);
         } else {
            try (InputStream input = this.plugin.getResource(resource.substring(1))) {
               if (input == null) {
                  this.sendJson(exchange, 404, "{\"error\":\"Nie znaleziono pliku.\"}");
                  return;
               }
               content = input.readAllBytes();
            }
         }
         exchange.getResponseHeaders().set("Content-Type", contentType);
         this.setSecurityHeaders(exchange);
         exchange.sendResponseHeaders(200, content.length);
         exchange.getResponseBody().write(content);
      }
   }

   private boolean authorized(HttpExchange exchange) {
      String authorization = exchange.getRequestHeaders().getFirst("Authorization");
      if (authorization == null || !authorization.startsWith("Bearer ")) {
         return false;
      }
      byte[] supplied = authorization.substring(7).getBytes(StandardCharsets.UTF_8);
      byte[] expected = this.token.getBytes(StandardCharsets.UTF_8);
      return MessageDigest.isEqual(supplied, expected);
   }

   private void sendJson(HttpExchange exchange, int status, String body) throws IOException {
      byte[] content = body.getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
      this.setSecurityHeaders(exchange);
      exchange.sendResponseHeaders(status, content.length);
      exchange.getResponseBody().write(content);
   }

   private void setSecurityHeaders(HttpExchange exchange) {
      exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
      exchange.getResponseHeaders().set("X-Frame-Options", "DENY");
      exchange.getResponseHeaders().set("Referrer-Policy", "no-referrer");
      exchange.getResponseHeaders().set("Cache-Control", "no-store");
   }

   private Map<String, String> queryParameters(String rawQuery) {
      if (rawQuery == null || rawQuery.isEmpty()) {
         return Map.of();
      }
      java.util.HashMap<String, String> parameters = new java.util.HashMap<>();
      for (String part : rawQuery.split("&")) {
         int separator = part.indexOf('=');
         if (separator >= 0) {
            parameters.put(
               URLDecoder.decode(part.substring(0, separator), StandardCharsets.UTF_8),
               URLDecoder.decode(part.substring(separator + 1), StandardCharsets.UTF_8)
            );
         }
      }
      return parameters;
   }

   private <T> T callOnMainThread(java.util.concurrent.Callable<T> action)
      throws InterruptedException, TimeoutException, java.util.concurrent.ExecutionException {
      if (Bukkit.isPrimaryThread()) {
         try {
            return action.call();
         } catch (RuntimeException | Error exception) {
            throw exception;
         } catch (Exception exception) {
            throw new IllegalStateException(exception);
         }
      }
      Future<T> result = Bukkit.getScheduler().callSyncMethod(this.plugin, action);
      try {
         return result.get(MAIN_THREAD_TIMEOUT_SECONDS, TimeUnit.SECONDS);
      } catch (InterruptedException exception) {
         Thread.currentThread().interrupt();
         throw exception;
      } catch (TimeoutException exception) {
         result.cancel(false);
         throw exception;
      } catch (java.util.concurrent.ExecutionException exception) {
         Throwable cause = exception.getCause();
         if (cause instanceof RuntimeException runtimeException) {
            throw runtimeException;
         }
         if (cause instanceof Error error) {
            throw error;
         }
         throw exception;
      }
   }

   private void addEvent(WebEvent event) {
      synchronized (this.events) {
         this.events.add(event);
         if (this.relayMode) {
            this.relayEvents.add(event);
            while (this.relayEvents.size() > MAX_EVENTS) {
               this.relayEvents.remove(0);
            }
         }
         while (this.events.size() > MAX_EVENTS) {
            this.events.remove(0);
         }
      }
   }

   private static String quote(String value) {
      StringBuilder escaped = new StringBuilder(value.length() + 2).append('"');
      for (int index = 0; index < value.length(); index++) {
         char character = value.charAt(index);
         switch (character) {
            case '"' -> escaped.append("\\\"");
            case '\\' -> escaped.append("\\\\");
            case '\b' -> escaped.append("\\b");
            case '\f' -> escaped.append("\\f");
            case '\n' -> escaped.append("\\n");
            case '\r' -> escaped.append("\\r");
            case '\t' -> escaped.append("\\t");
            default -> {
               if (character < 0x20) {
                  escaped.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int)character));
               } else {
                  escaped.append(character);
               }
            }
         }
      }
      return escaped.append('"').toString();
   }

   private record StateSnapshot(int onlineCount, String playersJson, String sectorsJson, String guiJson) {
   }

   private record RelayPayload(String body, List<String> eventIds, List<String> completionIds) {
   }

   private record WebEvent(String id, long timestamp, String level, String message, String player, String component) {
      private WebEvent(long timestamp, String level, String message, String player, String component) {
         this(UUID.randomUUID().toString(), timestamp, level, message, player, component);
      }

      private String toJson() {
         StringBuilder json = new StringBuilder("{\"id\":").append(quote(this.id))
            .append(",\"time\":").append(quote(Instant.ofEpochMilli(this.timestamp).toString()))
            .append(",\"level\":").append(quote(this.level))
            .append(",\"message\":").append(quote(this.message));
         if (this.player != null) {
            json.append(",\"player\":").append(quote(this.player));
         }
         if (this.component != null) {
            json.append(",\"component\":").append(this.component);
         }
         return json.append('}').toString();
      }
   }

   private static final class RequestException extends RuntimeException {
      private RequestException(String message) {
         super(message);
      }
   }
}
