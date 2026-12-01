package pl.mintcore.logincore;

import edu.umd.cs.findbugs.annotations.SuppressFBWarnings;
import io.papermc.paper.scoreboard.numbers.NumberFormat;
import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.title.Title;
import net.kyori.adventure.title.Title.Times;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.World.Environment;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent.Status;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.ScoreboardManager;
import org.bukkit.scoreboard.Team;

public final class LoginListener implements Listener {
   private static final Pattern STATUS_ICON_FORMAT = Pattern.compile("(?i)&#([0-9a-f]{6})&l([✘✔⚠])");
   private static final Pattern LEGACY_FORMAT = Pattern.compile("(?i)&(#([0-9a-f]{6})|[0-9a-fk-or])");
   private final LoginCore plugin;
   private final Set<UUID> loggingIn = new HashSet<>();
   private final Set<UUID> authTriggered = new HashSet<>();
   private final Set<UUID> firstJoinPlayers = new HashSet<>();
   private final Set<UUID> authenticatedPlayers = new HashSet<>();
   private final Map<UUID, BukkitTask> resourcePackTimeouts = new HashMap<>();
   private final Map<UUID, BukkitTask> backroomsResourcePackTimeouts = new HashMap<>();
   private final Map<UUID, UUID> activeBackroomsResourcePackIds = new HashMap<>();
   private final Map<UUID, Set<UUID>> backroomsResourcePackRequestIds = new HashMap<>();
   private final Map<UUID, Set<UUID>> onDemandResourcePackRequestIds = new HashMap<>();
   private final Map<UUID, Runnable> backroomsVisitCompletions = new HashMap<>();
   private final Map<UUID, Scoreboard> backroomsPreviousScoreboards = new HashMap<>();
   private final Map<UUID, Scoreboard> backroomsScoreboards = new HashMap<>();
   private final Map<UUID, BukkitTask> backroomsScoreboardTasks = new HashMap<>();
   private final Set<UUID> backroomsPackPending = new HashSet<>();
   private final Set<UUID> backroomsPackLoaded = new HashSet<>();
   private final Set<UUID> internalBackroomsTransitions = new HashSet<>();
   private final Map<UUID, LoginListener.ReturnState> packReloads = new HashMap<>();
   private final Map<UUID, LoginListener.ProxyInventorySnapshot> proxyInventories = new HashMap<>();
   private final Listener authMeListener = new Listener() {};
   private BukkitTask lastLocationSnapshotTask;

   @SuppressFBWarnings(
      value = {"EI_EXPOSE_REP2"},
      justification = "The listener uses its owning Bukkit plugin service."
   )
   public LoginListener(LoginCore plugin) {
      this.plugin = plugin;
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onChat(AsyncPlayerChatEvent event) {
      if (this.plugin.getBotService().handleBotChatMessage(event.getPlayer(), event.getMessage())) {
         event.setCancelled(true);
      }

      if (this.plugin.getConfig().getBoolean("proxy.block-chat", true) && this.isProxyWorld(event.getPlayer())) {
         event.setCancelled(true);
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onCommand(PlayerCommandPreprocessEvent event) {
      if (this.plugin.getConfig().getBoolean("proxy.block-commands", true) && this.isProxyWorld(event.getPlayer())) {
         String rootCommand = event.getMessage().split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
         int namespace = rootCommand.lastIndexOf(58);
         if (namespace >= 0) {
            rootCommand = rootCommand.substring(namespace + 1);
         }

         if (!List.of("/mintcore", "/login", "/register", "/l", "/reg").contains(rootCommand)) {
            event.setCancelled(true);
         }
      }
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent event) {
      Player player = event.getPlayer();
      if (this.lastLocationSnapshotTask == null) {
         this.lastLocationSnapshotTask = Bukkit.getScheduler().runTaskTimer(this.plugin, this::saveOnlineLocations, 2400L, 2400L);
      }

      this.plugin.getAntiBotVerification().recordJoin(player);
      if (this.isProxyWorld(player)) {
         this.captureAndClearProxyInventory(player);
      }

      this.updateBackroomsScoreboard(player, this.isBackroomsWorld(player.getWorld()));
      if (!player.hasPlayedBefore()) {
         this.firstJoinPlayers.add(player.getUniqueId());
         this.plugin.markProtectionEligible(player.getUniqueId());
      }

      this.clearActionBar(player);
      this.schedule(
         player,
         this.plugin.getConfig().getLong("timings.proxy-teleport-ticks", 1L),
         () -> {
            Location proxy = this.proxyLocation();
            if (proxy == null) {
               this.plugin.getLogger().warning("Świat proxy nie istnieje lub nie został poprawnie skonfigurowany.");
               player.sendMessage(
                  text(this.plugin.getConfig().getString("messages.proxy-world-missing", "&#FFF800&l⚠ <#FFFA3C>Świat proxy nie jest dostępny."))
               );
            } else {
               this.teleportAsync(
                  player,
                  proxy,
                  success -> {
                     if (!success) {
                        player.sendMessage(text(this.configString("messages.teleport-failed", "&#FF0000&l✘ <#FF3E3E>Nie udało się przenieść na świat proxy.")));
                     } else {
                        player.setGameMode(this.gameMode("proxy.game-mode", GameMode.SPECTATOR));
                        this.clearActionBar(player);
                        this.schedule(
                           player,
                           this.plugin.getConfig().getLong("timings.actionbar-clear-ticks", 10L),
                           () -> {
                              this.clearActionBar(player);
                              this.schedule(
                                 player,
                                 this.plugin.getConfig().getLong("timings.initial-chat-delay-ticks", 2L),
                                 () -> {
                                    this.clearChat(player, this.plugin.getConfig().getInt("chat.initial-lines", 100));
                                    this.sendTitle(player, "titles.blank.title", "", "titles.blank.subtitle", "");
                                    this.schedule(
                                       player,
                                       this.plugin.getConfig().getLong("timings.main-chat-delay-ticks", 20L),
                                       () -> {
                                          this.clearChat(player, this.plugin.getConfig().getInt("chat.main-lines", 300));
                                          this.schedule(
                                             player,
                                             this.plugin.getConfig().getLong("timings.repeat-chat-delay-ticks", 10L),
                                             () -> this.clearChat(player, this.plugin.getConfig().getInt("chat.repeat-lines", 300))
                                          );
                                       }
                                    );
                                 }
                              );
                           }
                        );
                     }
                  }
               );
            }
         }
      );
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent event) {
      Player player = event.getPlayer();
      this.restoreProxyInventory(player);
      LoginListener.ReturnState returnState = this.packReloads.remove(player.getUniqueId());
      if (returnState != null && !returnState.continuingLogin()) {
         this.plugin.saveLastLocation(player.getUniqueId().toString(), returnState.location());
      } else if (!this.isProxyWorld(player)) {
         this.plugin.saveLastLocation(player.getUniqueId().toString(), player.getLocation());
      }

      this.loggingIn.remove(player.getUniqueId());
      this.authTriggered.remove(player.getUniqueId());
      this.firstJoinPlayers.remove(player.getUniqueId());
      this.authenticatedPlayers.remove(player.getUniqueId());
      UUID uuid = player.getUniqueId();
      this.stopBackroomsScoreboard(player, false);
      this.backroomsPackPending.remove(uuid);
      this.backroomsPackLoaded.remove(uuid);
      this.activeBackroomsResourcePackIds.remove(uuid);
      this.backroomsResourcePackRequestIds.remove(uuid);
      this.onDemandResourcePackRequestIds.remove(uuid);
      this.backroomsVisitCompletions.remove(uuid);
      this.internalBackroomsTransitions.remove(uuid);
      BukkitTask backroomsTimeout = this.backroomsResourcePackTimeouts.remove(uuid);
      if (backroomsTimeout != null) {
         backroomsTimeout.cancel();
      }

      BukkitTask timeout = this.resourcePackTimeouts.remove(player.getUniqueId());
      if (timeout != null) {
         timeout.cancel();
      }
   }

   @EventHandler
   public void onWorldChange(PlayerChangedWorldEvent event) {
      Player player = event.getPlayer();
      UUID uuid = player.getUniqueId();
      boolean wasProxy = this.isProxyWorld(event.getFrom());
      boolean isProxy = this.isProxyWorld(player.getWorld());
      if (!wasProxy && isProxy) {
         this.captureAndClearProxyInventory(player);
      } else if (wasProxy && !isProxy) {
         this.restoreProxyInventory(player);
      }

      boolean wasBackrooms = this.isBackroomsWorld(event.getFrom());
      boolean isBackrooms = this.isBackroomsWorld(player.getWorld());
      if (wasBackrooms != isBackrooms) {
         this.updateBackroomsScoreboard(player, isBackrooms);
      }

      if (!this.internalBackroomsTransitions.remove(uuid)) {
         if (wasBackrooms && !isBackrooms) {
            this.removeBackroomsResourcePack(player);
            if (this.isProxyWorld(player)) {
               player.setGameMode(this.gameMode("proxy.game-mode", GameMode.SPECTATOR));
            } else {
               Location proxy = this.proxyLocation();
               if (proxy != null) {
                  this.teleportAsync(player, proxy, success -> {
                     if (success) {
                        player.setGameMode(this.gameMode("proxy.game-mode", GameMode.SPECTATOR));
                     } else {
                        player.sendMessage(text(this.configString("messages.teleport-failed", "&#FF0000&l✘ <#FF3E3E>Nie udało się przenieść na świat proxy.")));
                     }
                  });
               } else {
                  this.plugin.getLogger().warning("Nie można opuścić świata Backrooms: świat proxy nie jest dostępny.");
               }
            }
         } else if (isBackrooms && !wasBackrooms) {
            this.beginBackroomsVisit(player, null);
         }
      }
   }

   @EventHandler
   public void onResourcePackStatus(PlayerResourcePackStatusEvent event) {
      UUID uuid = event.getPlayer().getUniqueId();
      Set<UUID> backroomsRequestIds = this.backroomsResourcePackRequestIds.get(uuid);
      if (backroomsRequestIds != null && backroomsRequestIds.contains(event.getID())) {
         if (event.getID().equals(this.activeBackroomsResourcePackIds.get(uuid))) {
            this.handleBackroomsResourcePackStatus(event);
         }
      } else {
         Set<UUID> onDemandRequestIds = this.onDemandResourcePackRequestIds.get(uuid);
         if (onDemandRequestIds != null && onDemandRequestIds.contains(event.getID())) {
            if (event.getStatus() != Status.ACCEPTED && event.getStatus() != Status.DOWNLOADED) {
               onDemandRequestIds.remove(event.getID());
               if (onDemandRequestIds.isEmpty()) {
                  this.onDemandResourcePackRequestIds.remove(uuid);
               }
            }
         } else {
            LoginListener.ReturnState returnState = this.packReloads.get(uuid);
            if (returnState != null) {
               switch (event.getStatus()) {
                  case SUCCESSFULLY_LOADED:
                     this.finishPackReload(event.getPlayer(), true);
                     break;
                  case DECLINED:
                  case FAILED_DOWNLOAD:
                     this.finishPackReload(event.getPlayer(), false);
                     break;
                  default:
                     if (this.isResourcePackFailure(event.getStatus().name())) {
                        this.finishPackReload(event.getPlayer(), false);
                     }
               }
            } else if (this.loggingIn.contains(uuid)) {
               switch (event.getStatus()) {
                  case SUCCESSFULLY_LOADED:
                     this.finishLogin(event.getPlayer());
                     break;
                  case DECLINED:
                  case FAILED_DOWNLOAD:
                     this.handlePackFailure(event.getPlayer());
                     break;
                  case ACCEPTED:
                     this.sendPackStatus(event.getPlayer(), "resource-pack.accepted-subtitle");
                     break;
                  default:
                     if (this.isResourcePackFailure(event.getStatus().name())) {
                        this.handlePackFailure(event.getPlayer());
                     }
               }
            }
         }
      }
   }

   public int reloadOnlineResourcePacks() {
      String url = this.configString("resource-pack.url", "").trim();
      if (this.plugin.getConfig().getBoolean("resource-pack.enabled", false) && !url.isEmpty()) {
         Location proxy = this.proxyLocation();
         if (proxy == null) {
            return -1;
         } else {
            int count = 0;

            for (Player player : Bukkit.getOnlinePlayers()) {
               UUID uuid = player.getUniqueId();
               LoginListener.ReturnState returnState = this.packReloads.get(uuid);
               if (returnState == null) {
                  returnState = new LoginListener.ReturnState(player.getLocation().clone(), player.getGameMode(), this.loggingIn.contains(uuid));
               }

               BukkitTask oldTimeout = this.resourcePackTimeouts.remove(uuid);
               if (oldTimeout != null) {
                  oldTimeout.cancel();
               }

               if (!returnState.continuingLogin()) {
                  this.loggingIn.remove(uuid);
               }

               this.packReloads.put(uuid, returnState);
               this.teleportAsync(
                  player,
                  proxy,
                  success -> {
                     if (!success) {
                        this.finishPackReload(player, false);
                     } else {
                        player.setGameMode(this.gameMode("proxy.game-mode", GameMode.SPECTATOR));

                        try {
                           this.sendResourcePack(player, url);
                           long timeoutTicks = Math.max(1L, this.plugin.getConfig().getLong("resource-pack.timeout-seconds", 180L)) * 20L;
                           this.resourcePackTimeouts
                              .put(uuid, Bukkit.getScheduler().runTaskLater(this.plugin, () -> this.finishPackReload(player, false), timeoutTicks));
                        } catch (IllegalArgumentException var8x) {
                           Logger var10000 = this.plugin.getLogger();
                           String var10001 = player.getName();
                           var10000.warning("Nie można wysłać paczki zasobów do " + var10001 + ": " + var8x.getMessage());
                           this.finishPackReload(player, false);
                        }
                     }
                  }
               );
               count++;
            }

            return count;
         }
      } else {
         return 0;
      }
   }

   public void registerAuthMeEvents() {
      String[] eventNames = new String[]{"fr.xephi.authme.events.LoginEvent", "fr.xephi.authme.events.RegisterEvent"};

      for (String eventName : eventNames) {
         try {
            Class<?> loadedClass = Class.forName(eventName, true, this.getClass().getClassLoader());
            if (Event.class.isAssignableFrom(loadedClass)) {
               Class<? extends Event> eventClass = loadedClass.asSubclass(Event.class);
               EventExecutor executor = (registeredListener, event) -> {
                  try {
                     if (event.getClass().getMethod("getPlayer").invoke(event) instanceof Player player) {
                        if (Bukkit.isPrimaryThread()) {
                           this.onSuccessfulAuth(player);
                        } else {
                           Bukkit.getScheduler().runTask(this.plugin, () -> this.onSuccessfulAuth(player));
                        }
                     }
                  } catch (ReflectiveOperationException var6x) {
                     Logger var10000 = this.plugin.getLogger();
                     String var10001 = event.getClass().getSimpleName();
                     var10000.warning("Nie można odczytać gracza z eventu AuthMe " + var10001 + ": " + var6x.getMessage());
                  }
               };
               this.plugin.getServer().getPluginManager().registerEvent(eventClass, this.authMeListener, EventPriority.MONITOR, executor, this.plugin, true);
            }
         } catch (ClassNotFoundException var91) {
            this.plugin.getLogger().info("Nie znaleziono eventu AuthMe: " + eventName);
         }
      }
   }

   private void onSuccessfulAuth(Player player) {
      if (player.isOnline() && this.authTriggered.add(player.getUniqueId())) {
         this.beginLogin(player);
      }
   }

   private void sendResourcePack(Player player, String url) {
      String normalizedUrl = this.dropboxDirectUrl(url);
      String prompt = this.configString("resource-pack.prompt", "Pobierz paczkę zasobów serwera.");
      byte[] hash = this.resourcePackHash(this.configString("resource-pack.sha1", ""));
      player.setResourcePack(normalizedUrl, hash, text(prompt), this.plugin.getConfig().getBoolean("resource-pack.required", true));
   }

   public void sendOnDemandResourcePack(Player player, String url) {
      UUID requestId = UUID.randomUUID();
      this.onDemandResourcePackRequestIds.computeIfAbsent(player.getUniqueId(), ignored -> new HashSet<>()).add(requestId);
      player.setResourcePack(requestId, this.dropboxDirectUrl(url), null, "Pobierz paczkę zasobów.", false);
   }

   private void finishPackReload(Player player, boolean loaded) {
      LoginListener.ReturnState returnState = this.packReloads.remove(player.getUniqueId());
      if (returnState != null) {
         BukkitTask timeout = this.resourcePackTimeouts.remove(player.getUniqueId());
         if (timeout != null) {
            timeout.cancel();
         }

         if (player.isOnline()) {
            if (returnState.continuingLogin()) {
               if (loaded) {
                  this.finishLogin(player);
               } else {
                  this.handlePackFailure(player);
               }
            } else {
               player.teleportAsync(returnState.location())
                  .whenComplete(
                     (success, failure) -> {
                        if (this.plugin.isEnabled()) {
                           Bukkit.getScheduler()
                              .runTask(
                                 this.plugin,
                                 () -> {
                                    if (player.isOnline()) {
                                       if (failure == null && Boolean.TRUE.equals(success)) {
                                          player.setGameMode(returnState.gameMode());
                                          if (!loaded) {
                                             player.sendMessage(
                                                text(
                                                   this.configString(
                                                      "messages.resource-pack-failed", "&#FF0000&l✘ <#FF3E3E>Nie udało się załadować paczki zasobów."
                                                   )
                                                )
                                             );
                                          }
                                       } else {
                                          this.plugin
                                             .getLogger()
                                             .warning("Nie udało się przywrócić lokacji gracza " + player.getName() + " po przeładowaniu paczki zasobów.");
                                       }
                                    }
                                 }
                              );
                        }
                     }
                  );
            }
         }
      }
   }

   private void beginLogin(Player player) {
      if (this.loggingIn.add(player.getUniqueId())) {
         String url = this.configString("resource-pack.url", "").trim();
         if (this.plugin.getConfig().getBoolean("resource-pack.enabled", false) && !url.isEmpty()) {
            this.sendTitle(
               player,
               "titles.resource-pack.title",
               "<bold><#FFEE00>ᴘᴀᴄᴢᴋᴀ ᴢᴀѕᴏʙᴏ́ᴡ</bold>",
               "titles.resource-pack.subtitle",
               "<bold><#FFF800>⚠</bold> <#FFFA3C>Łączenie z paczką zasobów..."
            );

            try {
               this.sendResourcePack(player, url);
            } catch (IllegalArgumentException var6) {
               Logger var10000 = this.plugin.getLogger();
               String var10001 = player.getName();
               var10000.warning("Nieprawidłowa konfiguracja paczki zasobów dla " + var10001 + ": " + var6.getMessage());
               this.handlePackFailure(player);
               return;
            }

            long timeoutTicks = Math.max(1L, this.plugin.getConfig().getLong("resource-pack.timeout-seconds", 180L)) * 20L;
            BukkitTask timeout = Bukkit.getScheduler().runTaskLater(this.plugin, () -> this.handlePackFailure(player), timeoutTicks);
            this.resourcePackTimeouts.put(player.getUniqueId(), timeout);
         } else {
            this.finishLogin(player);
         }
      }
   }

   private void finishLogin(Player player) {
      if (this.loggingIn.contains(player.getUniqueId())) {
         BukkitTask timeout = this.resourcePackTimeouts.remove(player.getUniqueId());
         if (timeout != null) {
            timeout.cancel();
         }

         if (this.plugin.getAntiBotVerification().verifyIfNeeded(player, () -> this.finishLogin(player))) {
            return;
         }

         this.loggingIn.remove(player.getUniqueId());
         boolean firstJoin = this.firstJoinPlayers.contains(player.getUniqueId()) || this.plugin.isProtectionEligible(player.getUniqueId());
         Location target;
         if (firstJoin) {
            target = this.firstJoinLocation();
         } else {
            target = this.plugin.getLastLocation(player.getUniqueId().toString());
            if (target == null) {
               target = this.firstJoinLocation();
            }
         }

         if (target != null && this.isBackroomsWorld(target.getWorld())) {
            target = this.firstJoinLocation();
         }

         Location returnLocation = target;
         if (returnLocation != null && returnLocation.getWorld() != null) {
            this.teleportForLogin(
               player,
               returnLocation,
               firstTeleport -> {
                  if (!firstTeleport) {
                     this.plugin.getLogger().warning("Nie udało się przenieść gracza " + player.getName() + " po logowaniu do skonfigurowanej lokacji.");
                     player.kick(text(this.configString("messages.location-missing", "&#FF0000&l✘ <#FF3E3E>Nie można znaleźć świata docelowego.")));
                  } else {
                     player.setGameMode(this.gameMode("login.game-mode", GameMode.SURVIVAL));
                     this.schedule(
                        player,
                        this.plugin.getConfig().getLong("timings.final-teleport-delay-ticks", 15L),
                        () -> this.teleportForLogin(player, returnLocation, finalTeleport -> {
                           if (!finalTeleport) {
                              this.plugin.getLogger().warning("Nie udało się ustawić końcowej lokacji gracza " + player.getName() + " po logowaniu.");
                              player.kick(text(this.configString("messages.location-missing", "&#FF0000&l✘ <#FF3E3E>Nie można znaleźć świata docelowego.")));
                           } else if (this.isBackroomsWorld(returnLocation.getWorld())) {
                              this.beginBackroomsVisit(player, () -> this.completeLogin(player));
                           } else {
                              this.completeLogin(player);
                           }
                        })
                     );
                  }
               }
            );
         } else {
            this.plugin.getLogger().warning("Nie można zalogować " + player.getName() + ": brak świata docelowego.");
            player.kick(text(this.plugin.getConfig().getString("messages.location-missing", "&#FF0000&l✘ <#FF3E3E>Nie można znaleźć świata docelowego.")));
         }
      }
   }

   private void completeLogin(Player player) {
      boolean firstJoin = this.firstJoinPlayers.remove(player.getUniqueId()) || this.plugin.isProtectionEligible(player.getUniqueId());
      if (firstJoin && !Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "crate give " + player.getName() + " gracza 2")) {
         this.plugin.getLogger().warning("Nie udało się wykonać komendy crate give dla gracza " + player.getName());
      }

      player.setGameMode(this.gameMode("login.game-mode", GameMode.SURVIVAL));
      player.clearTitle();
      this.clearActionBar(player);
      this.sendLoginSuccess(player);
      this.authenticatedPlayers.add(player.getUniqueId());
      this.plugin.getDiscordReward().notifyPendingReward(player);
      this.plugin.getProtection().authenticated(player, firstJoin);
      this.loggingIn.remove(player.getUniqueId());
   }

   private void beginBackroomsVisit(Player player, Runnable completion) {
      UUID uuid = player.getUniqueId();
      if (this.backroomsPackPending.contains(uuid)) {
         if (completion != null) {
            this.backroomsVisitCompletions.put(uuid, completion);
         }
      } else if (this.backroomsPackLoaded.contains(uuid)) {
         if (completion != null) {
            completion.run();
         }
      } else {
         if (completion != null) {
            this.backroomsVisitCompletions.put(uuid, completion);
         }

         String url = this.configString("backrooms-resource-pack.url", "").trim();
         if (this.plugin.getConfig().getBoolean("backrooms-resource-pack.enabled", false) && !url.isEmpty()) {
            this.backroomsPackPending.add(uuid);
            Runnable requestPack = () -> {
               if (player.isOnline() && this.backroomsPackPending.contains(uuid)) {
                  try {
                     UUID packId = UUID.randomUUID();
                     this.activeBackroomsResourcePackIds.put(uuid, packId);
                     this.backroomsResourcePackRequestIds.computeIfAbsent(uuid, ignored -> new HashSet<>()).add(packId);
                     this.sendBackroomsResourcePack(player, url, packId);
                  } catch (IllegalArgumentException var7) {
                     this.plugin.getLogger().warning("Nieprawidłowa konfiguracja paczki Backrooms dla " + player.getName() + ": " + var7.getMessage());
                     this.failBackroomsVisit(player, this.backroomsVisitCompletions.remove(uuid));
                     return;
                  }

                  long timeoutTicks = Math.max(1L, this.plugin.getConfig().getLong("backrooms-resource-pack.timeout-seconds", 180L)) * 20L;
                  BukkitTask timeout = Bukkit.getScheduler()
                     .runTaskLater(this.plugin, () -> this.failBackroomsVisit(player, this.backroomsVisitCompletions.remove(uuid)), timeoutTicks);
                  this.backroomsResourcePackTimeouts.put(uuid, timeout);
               }
            };
            requestPack.run();
         } else {
            this.failBackroomsVisit(player, this.backroomsVisitCompletions.remove(uuid));
            this.plugin.getLogger().warning("Paczka zasobów Backrooms jest włączona, ale nie ma skonfigurowanego URL.");
         }
      }
   }

   private void handleBackroomsResourcePackStatus(PlayerResourcePackStatusEvent event) {
      Player player = event.getPlayer();
      UUID uuid = player.getUniqueId();
      if (this.backroomsPackPending.contains(uuid)) {
         switch (event.getStatus()) {
            case SUCCESSFULLY_LOADED:
               this.finishBackroomsResourcePack(player);
               break;
            case DECLINED:
            case FAILED_DOWNLOAD:
               this.plugin.getLogger().warning("Gracz " + player.getName() + " nie załadował paczki Backrooms: " + event.getStatus());
               this.failBackroomsVisit(player, this.backroomsVisitCompletions.remove(uuid));
               break;
            case ACCEPTED:
               this.sendPackStatus(player, "backrooms-resource-pack.accepted-subtitle");
               break;
            default:
               if (this.isResourcePackFailure(event.getStatus().name())) {
                  this.plugin.getLogger().warning("Gracz " + player.getName() + " nie załadował paczki Backrooms: " + event.getStatus());
                  this.failBackroomsVisit(player, this.backroomsVisitCompletions.remove(uuid));
               }
         }
      }
   }

   private void finishBackroomsResourcePack(Player player) {
      UUID uuid = player.getUniqueId();
      this.backroomsPackPending.remove(uuid);
      BukkitTask timeout = this.backroomsResourcePackTimeouts.remove(uuid);
      if (timeout != null) {
         timeout.cancel();
      }

      this.backroomsPackLoaded.add(uuid);
      Runnable completion = this.backroomsVisitCompletions.remove(uuid);
      if (completion != null) {
         completion.run();
      }
   }

   private void failBackroomsVisit(Player player, Runnable completion) {
      UUID uuid = player.getUniqueId();
      this.backroomsPackPending.remove(uuid);
      this.backroomsPackLoaded.remove(uuid);
      BukkitTask timeout = this.backroomsResourcePackTimeouts.remove(uuid);
      if (timeout != null) {
         timeout.cancel();
      }

      this.activeBackroomsResourcePackIds.remove(uuid);
      Runnable finishVisit = () -> {
         if (player.isOnline()) {
            player.sendMessage(
               text(
                  this.configString(
                     "backrooms-resource-pack.failure-message", "&#FF0000&l✘ <#FF3E3E>Nie udało się pobrać paczki Backrooms. Możesz wejść bez niej."
                  )
               )
            );
         }

         if (completion != null && player.isOnline()) {
            completion.run();
         }
      };
      finishVisit.run();
   }

   private void sendBackroomsResourcePack(Player player, String url, UUID packId) {
      String normalizedUrl = this.dropboxDirectUrl(url);
      String prompt = this.configString("backrooms-resource-pack.prompt", "Pobierz paczkę zasobów Backrooms.");
      byte[] hash = this.resourcePackHash(this.configString("backrooms-resource-pack.sha1", ""));
      player.addResourcePack(packId, normalizedUrl, hash, prompt, this.plugin.getConfig().getBoolean("backrooms-resource-pack.required", false));
   }

   private void removeBackroomsResourcePack(Player player) {
      UUID uuid = player.getUniqueId();
      UUID packId = this.activeBackroomsResourcePackIds.remove(uuid);
      this.backroomsPackLoaded.remove(uuid);
      this.backroomsPackPending.remove(uuid);
      BukkitTask timeout = this.backroomsResourcePackTimeouts.remove(uuid);
      if (timeout != null) {
         timeout.cancel();
      }

      this.backroomsVisitCompletions.remove(uuid);
      if (packId != null) {
         player.removeResourcePack(packId);
      }
   }

   private void teleportBackroomsInternally(Player player, Location destination, Consumer<Boolean> completion) {
      UUID uuid = player.getUniqueId();
      boolean changesBackroomsWorld = this.isBackroomsWorld(player.getWorld()) != this.isBackroomsWorld(destination.getWorld());
      if (changesBackroomsWorld) {
         this.internalBackroomsTransitions.add(uuid);
      }

      this.teleportAsync(player, destination, success -> {
         this.internalBackroomsTransitions.remove(uuid);
         completion.accept(success);
      });
   }

   private void teleportForLogin(Player player, Location destination, Consumer<Boolean> completion) {
      this.teleportBackroomsInternally(player, destination, completion);
   }

   private boolean isBackroomsWorld(World world) {
      return world != null && world.getName().equalsIgnoreCase(this.configString("backrooms-resource-pack.world", "backrooms"));
   }

   public void reloadBackroomsScoreboards() {
      for (Player player : Bukkit.getOnlinePlayers()) {
         if (this.isBackroomsWorld(player.getWorld())) {
            this.backroomsScoreboards.remove(player.getUniqueId());
            this.updateBackroomsScoreboard(player, true);
         } else {
            this.stopBackroomsScoreboard(player, true);
         }
      }
   }

   public void shutdown() {
      this.saveOnlineLocations();
      if (this.lastLocationSnapshotTask != null) {
         this.lastLocationSnapshotTask.cancel();
         this.lastLocationSnapshotTask = null;
      }

      for (UUID uuid : Set.copyOf(this.proxyInventories.keySet())) {
         Player player = Bukkit.getPlayer(uuid);
         if (player != null) {
            this.restoreProxyInventory(player);
         }
      }

      for (Player player : Bukkit.getOnlinePlayers()) {
         this.stopBackroomsScoreboard(player, true);
      }
   }

   private void saveOnlineLocations() {
      Map<String, Location> locations = new HashMap<>();

      for (Player player : Bukkit.getOnlinePlayers()) {
         if (!this.isProxyWorld(player)) {
            locations.put(player.getUniqueId().toString(), player.getLocation());
         }
      }

      this.plugin.saveLastLocations(locations);
   }

   private void captureAndClearProxyInventory(Player player) {
      UUID uuid = player.getUniqueId();
      player.closeInventory();
      if (!this.proxyInventories.containsKey(uuid)) {
         PlayerInventory inventory = player.getInventory();
         ItemStack cursor = player.getItemOnCursor();
         this.proxyInventories
            .put(
               uuid,
               new LoginListener.ProxyInventorySnapshot(
                  copyItems(inventory.getStorageContents()),
                  copyItems(inventory.getArmorContents()),
                  copyItems(inventory.getExtraContents()),
                  cursor != null && !cursor.getType().isAir() ? cursor.clone() : null
               )
            );
      }

      this.clearProxyInventory(player);
   }

   private void restoreProxyInventory(Player player) {
      LoginListener.ProxyInventorySnapshot snapshot = this.proxyInventories.remove(player.getUniqueId());
      if (snapshot != null) {
         snapshot.restore(player);
      }
   }

   private void clearProxyInventory(Player player) {
      PlayerInventory inventory = player.getInventory();
      inventory.clear();
      inventory.setArmorContents(new ItemStack[inventory.getArmorContents().length]);
      inventory.setExtraContents(new ItemStack[inventory.getExtraContents().length]);
      player.setItemOnCursor(null);
   }

   private static ItemStack[] copyItems(ItemStack[] items) {
      return Arrays.stream(items).map(item -> item == null ? null : item.clone()).toArray(ItemStack[]::new);
   }

   private boolean isProxyWorld(World world) {
      return world != null && world.getName().equalsIgnoreCase(this.configString("proxy.world", "proxy"));
   }

   private void updateBackroomsScoreboard(Player player, boolean inBackrooms) {
      if (inBackrooms && this.plugin.getConfig().getBoolean("backrooms-scoreboard.enabled", true)) {
         this.applyBackroomsScoreboard(player);
      } else {
         this.stopBackroomsScoreboard(player, true);
      }
   }

   private void applyBackroomsScoreboard(Player player) {
      UUID uuid = player.getUniqueId();
      ScoreboardManager manager = Bukkit.getScoreboardManager();
      this.backroomsPreviousScoreboards.putIfAbsent(uuid, player.getScoreboard());
      Scoreboard scoreboard = this.backroomsScoreboards.get(uuid);
      if (scoreboard == null) {
         scoreboard = manager.getNewScoreboard();
         Objective objective = scoreboard.registerNewObjective(
            "ec_backrooms", Criteria.DUMMY, text(this.configString("backrooms-scoreboard.title", "&7Backrooms"))
         );
         objective.setDisplaySlot(DisplaySlot.SIDEBAR);
         objective.numberFormat(NumberFormat.blank());
         List<String> lines = this.plugin.getConfig().getStringList("backrooms-scoreboard.lines");
         if (lines.size() > 15) {
            this.plugin.getLogger().warning("backrooms-scoreboard.lines ma więcej niż 15 linii; nadmiar zostanie pominięty.");
         }

         int lineCount = Math.min(lines.size(), 15);

         for (int index = 0; index < lineCount; index++) {
            String entry = "§" + ChatColor.values()[index].getChar();
            Team team = scoreboard.registerNewTeam("ecbr" + index);
            team.addEntry(entry);
            team.prefix(text(lines.get(index)));
            objective.getScore(entry).setScore(lineCount - index);
         }

         this.backroomsScoreboards.put(uuid, scoreboard);
      }

      if (player.getScoreboard() != scoreboard) {
         player.setScoreboard(scoreboard);
      }

      if (!this.backroomsScoreboardTasks.containsKey(uuid)) {
         long interval = Math.max(1L, this.plugin.getConfig().getLong("backrooms-scoreboard.refresh-ticks", 1L));
         BukkitTask task = Bukkit.getScheduler().runTaskTimer(this.plugin, () -> {
            if (!player.isOnline() || !this.isBackroomsWorld(player.getWorld()) || !this.plugin.getConfig().getBoolean("backrooms-scoreboard.enabled", true)) {
               this.stopBackroomsScoreboard(player, true);
            } else if (player.getScoreboard() != this.backroomsScoreboards.get(uuid)) {
               player.setScoreboard(this.backroomsScoreboards.get(uuid));
            }
         }, interval, interval);
         this.backroomsScoreboardTasks.put(uuid, task);
      }
   }

   private void stopBackroomsScoreboard(Player player, boolean restore) {
      UUID uuid = player.getUniqueId();
      BukkitTask task = this.backroomsScoreboardTasks.remove(uuid);
      if (task != null) {
         task.cancel();
      }

      Scoreboard previous = this.backroomsPreviousScoreboards.remove(uuid);
      this.backroomsScoreboards.remove(uuid);
      if (restore && previous != null && player.isOnline()) {
         player.setScoreboard(previous);
      }
   }

   private void handlePackFailure(Player player) {
      BukkitTask timeout = this.resourcePackTimeouts.remove(player.getUniqueId());
      if (timeout != null) {
         timeout.cancel();
      }

      if (this.loggingIn.contains(player.getUniqueId())) {
         String action = this.configString("resource-pack.failure-action", "KICK");
         if (action.equalsIgnoreCase("CONTINUE")) {
            this.finishLogin(player);
         } else {
            this.loggingIn.remove(player.getUniqueId());
            player.kick(text(this.configString("messages.resource-pack-failed", "&#FF0000&l✘ <#FF3E3E>Pobranie paczki zasobów jest wymagane.")));
         }
      }
   }

   private void sendLoginSuccess(Player player) {
      String message = this.configString("messages.login-success", "&#2DFF00&l✔ <#5FFF3C>Pomyślnie zalogowano.");
      player.sendMessage(text(message));
      String subtitle = this.configString("titles.success.subtitle", "<bold><#2DFF00>✔</bold> <#5FFF3C>Pomyślnie zalogowano.");
      this.showTitle(
         player,
         this.configString("titles.success.title", ""),
         subtitle,
         this.plugin.getConfig().getInt("titles.success.fade-in-ticks", 0),
         this.plugin.getConfig().getInt("titles.success.stay-ticks", 60),
         this.plugin.getConfig().getInt("titles.success.fade-out-ticks", 0)
      );
   }

   private void sendPackStatus(Player player, String subtitlePath) {
      this.showTitle(
         player,
         this.configString("titles.resource-pack.title", "<bold><#FFEE00>ᴘᴀᴄᴢᴋᴀ ᴢᴀѕᴏʙᴏ́ᴡ</bold>"),
         this.configString(subtitlePath, "<bold><#FFF800>⚠</bold> <#FFFA3C>Ładowanie paczki zasobów..."),
         0,
         30,
         0
      );
   }

   private void sendTitle(Player player, String titlePath, String defaultTitle, String subtitlePath, String defaultSubtitle) {
      this.showTitle(
         player,
         this.configString(titlePath, defaultTitle),
         this.configString(subtitlePath, defaultSubtitle),
         this.plugin.getConfig().getInt("titles.resource-pack.fade-in-ticks", 0),
         this.plugin.getConfig().getInt("titles.resource-pack.stay-ticks", 20),
         this.plugin.getConfig().getInt("titles.resource-pack.fade-out-ticks", 0)
      );
   }

   private byte[] resourcePackHash(String value) {
      if (value.isBlank()) {
         return null;
      } else {
         try {
            byte[] hash = HexFormat.of().parseHex(value);
            if (hash.length == 20) {
               return hash;
            }
         } catch (IllegalArgumentException var31) {
            throw new IllegalArgumentException("resource-pack.sha1 musi być 40-znakowym zapisem hex SHA-1.");
         }

         throw new IllegalArgumentException("resource-pack.sha1 musi mieć dokładnie 40 znaków hex SHA-1.");
      }
   }

   private void showTitle(Player player, String title, String subtitle, int fadeIn, int stay, int fadeOut) {
      Times times = Times.times(
         Duration.ofMillis(Math.max(0, fadeIn) * 50L), Duration.ofMillis(Math.max(0, stay) * 50L), Duration.ofMillis(Math.max(0, fadeOut) * 50L)
      );
      player.showTitle(Title.title(MiniMessage.miniMessage().deserialize(title), MiniMessage.miniMessage().deserialize(subtitle), times));
   }

   Location firstJoinLocation() {
      World world = this.plugin.getOrLoadWorld("SEKTORspawn", Environment.NORMAL);
      return world == null ? null : new Location(world, 1.5, -32.0, 0.5, -90.0F, 0.0F);
   }

   private Location proxyLocation() {
      String path = "proxy.spawn";
      World world = Bukkit.getWorld(this.configString("proxy.world", "proxy"));
      return world == null
         ? null
         : new Location(
            world,
            this.plugin.getConfig().getDouble(path + ".x", 0.5),
            this.plugin.getConfig().getDouble(path + ".y", 1.0),
            this.plugin.getConfig().getDouble(path + ".z", 0.5),
            (float)this.plugin.getConfig().getDouble(path + ".yaw", 0.0),
            (float)this.plugin.getConfig().getDouble(path + ".pitch", 0.0)
         );
   }

   private void clearChat(Player player, int lines) {
      for (int index = 0; index < Math.max(0, lines); index++) {
         player.sendMessage(text(this.plugin.getConfig().getString("chat.clear-line", "&c")));
      }
   }

   private void clearActionBar(Player player) {
      player.sendActionBar(Component.empty());
   }

   private void schedule(Player player, long ticks, Runnable action) {
      Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
         if (player.isOnline()) {
            action.run();
         }
      }, Math.max(0L, ticks));
   }

   private boolean isProxyWorld(Player player) {
      return this.isProxyWorld(player.getWorld());
   }

   private GameMode gameMode(String path, GameMode fallback) {
      try {
         return GameMode.valueOf(this.configString(path, fallback.name()).toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException var4) {
         return fallback;
      }
   }

   private String dropboxDirectUrl(String url) {
      try {
         URI uri = URI.create(url);
         if (!"https".equalsIgnoreCase(uri.getScheme()) && !"http".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("Adres paczki musi używać HTTP lub HTTPS.");
         } else {
            String host = uri.getHost();
            if (host == null) {
               throw new IllegalArgumentException("Nieprawidłowy adres URL paczki.");
            } else if (!host.equalsIgnoreCase("dropbox.com") && !host.toLowerCase(Locale.ROOT).endsWith(".dropbox.com")) {
               return uri.toASCIIString();
            } else {
               String query = uri.getRawQuery();
               String directUrl;
               if (query == null) {
                  directUrl = url + "?dl=1";
               } else if (query.matches(".*(?:^|&)dl=[^&]*.*")) {
                  directUrl = url.replaceAll("([?&]dl=)[^&]*", "$11");
               } else {
                  directUrl = url + "&dl=1";
               }

               return URI.create(directUrl).toASCIIString();
            }
         }
      } catch (RuntimeException var6) {
         if (var6 instanceof IllegalArgumentException illegalArgumentException) {
            throw illegalArgumentException;
         } else {
            throw new IllegalArgumentException("Nieprawidłowy adres URL paczki.", var6);
         }
      }
   }

   private void teleportAsync(Player player, Location location, Consumer<Boolean> completion) {
      player.teleportAsync(location).whenComplete((success, failure) -> {
         if (this.plugin.isEnabled()) {
            Bukkit.getScheduler().runTask(this.plugin, () -> {
               if (player.isOnline()) {
                  if (failure != null) {
                     Logger var10000 = this.plugin.getLogger();
                     String var10001 = player.getName();
                     var10000.warning("Błąd teleportacji gracza " + var10001 + ": " + failure.getMessage());
                  }

                  completion.accept(failure == null && Boolean.TRUE.equals(success));
               }
            });
         }
      });
   }

   private boolean isResourcePackFailure(String status) {
      return status.startsWith("FAILED") || status.equals("INVALID_URL");
   }

   private String configString(String path, String fallback) {
      return Objects.requireNonNullElse(this.plugin.getConfig().getString(path), fallback);
   }

   public boolean isAuthenticated(Player player) {
      return this.authenticatedPlayers.contains(player.getUniqueId());
   }

   public static Component text(String value) {
      if (value == null) {
         return Component.empty();
      } else {
         Matcher iconMatcher = STATUS_ICON_FORMAT.matcher(value);
         StringBuffer iconConverted = new StringBuffer();

         while (iconMatcher.find()) {
            String var10000 = iconMatcher.group(1);
            String replacement = "<bold><#" + var10000 + ">" + iconMatcher.group(2) + "</bold>";
            iconMatcher.appendReplacement(iconConverted, Matcher.quoteReplacement(replacement));
         }

         iconMatcher.appendTail(iconConverted);
         Matcher matcher = LEGACY_FORMAT.matcher(iconConverted.toString());
         StringBuffer converted = new StringBuffer();

         while (matcher.find()) {
            String code = matcher.group(1).toLowerCase(Locale.ROOT);
            String tag = code.startsWith("#") ? "<" + code + ">" : legacyTag(code.charAt(0));
            matcher.appendReplacement(converted, Matcher.quoteReplacement(tag));
         }

         matcher.appendTail(converted);
         return MiniMessage.miniMessage().deserialize(converted.toString()).decoration(TextDecoration.ITALIC, false);
      }
   }

   private static String legacyTag(char code) {
      return switch (code) {
         case '0' -> "<black>";
         case '1' -> "<dark_blue>";
         case '2' -> "<dark_green>";
         case '3' -> "<dark_aqua>";
         case '4' -> "<dark_red>";
         case '5' -> "<dark_purple>";
         case '6' -> "<gold>";
         case '7' -> "<gray>";
         case '8' -> "<dark_gray>";
         case '9' -> "<blue>";
         default -> "";
         case 'a' -> "<green>";
         case 'b' -> "<aqua>";
         case 'c' -> "<red>";
         case 'd' -> "<light_purple>";
         case 'e' -> "<yellow>";
         case 'f' -> "<white>";
         case 'k' -> "<obfuscated>";
         case 'l' -> "<bold>";
         case 'm' -> "<strikethrough>";
         case 'n' -> "<underlined>";
         case 'o' -> "<italic>";
         case 'r' -> "<reset>";
      };
   }

   private static final class ProxyInventorySnapshot {
      private final ItemStack[] storage;
      private final ItemStack[] armor;
      private final ItemStack[] extra;
      private final ItemStack cursor;

      private ProxyInventorySnapshot(ItemStack[] storage, ItemStack[] armor, ItemStack[] extra, ItemStack cursor) {
         this.storage = LoginListener.copyItems(storage);
         this.armor = LoginListener.copyItems(armor);
         this.extra = LoginListener.copyItems(extra);
         this.cursor = cursor == null ? null : cursor.clone();
      }

      private void restore(Player player) {
         PlayerInventory inventory = player.getInventory();
         inventory.setStorageContents(LoginListener.copyItems(this.storage));
         inventory.setArmorContents(LoginListener.copyItems(this.armor));
         inventory.setExtraContents(LoginListener.copyItems(this.extra));
         player.setItemOnCursor(this.cursor == null ? null : this.cursor.clone());
      }
   }

   private record ReturnState(Location location, GameMode gameMode, boolean continuingLogin) {
   }
}
