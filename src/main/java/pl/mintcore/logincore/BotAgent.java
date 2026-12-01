package pl.mintcore.logincore;

import java.lang.reflect.Method;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.Particle.DustOptions;
import org.bukkit.World.Environment;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.EnderPearl;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Monster;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.entity.Villager;
import org.bukkit.entity.WindCharge;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

final class BotAgent implements Listener {
   private static final String[] EQUIPMENT_SLOTS = new String[]{"helmet", "chestplate", "leggings", "boots", "hand", "offhand"};
   private final SecureRandom wanderRandom = new SecureRandom();
   private final LoginCore plugin;
   private final TacticalBotBrain brain;
   private final WorldGuardProtection worldGuardProtection;
   private final Map<UUID, Long> lastPlayerHit = new HashMap<>();
   private final BukkitTask[] deferredTasks = new BukkitTask[1];
   private FancyNpcsBridge fancyNpcs;
   private volatile Object npc;
   private String botKey;
   private String botName = "";
   private Mob core;
   private Villager fallbackVillager;
   private UUID targetId;
   private UUID manhuntTargetId;
   private UUID lastAttackerId;
   private UUID targetDropId;
   private TacticalBotBrain.Decision aiDecision;
   private long dropPickupAt;
   private long equipPauseUntil;
   private volatile long shieldBlockingUntil;
   private long nextWanderTick;
   private long nextHungerTick = 1200L;
   private long nextPotionTick;
   private int simulatedFoodLevel = 20;
   private Location wanderTarget;
   private Block placedWaterBlock;
   private ItemStack waterPreviousHand;
   private boolean waterBucketWasInHand;
   private boolean waterIsEmergency;
   private BukkitTask thinkTask;
   private BukkitTask gearTask;
   private BukkitTask crystalTask;
   private BukkitTask waterTask;
   private BukkitTask pearlTask;
   private volatile double health;
   private long ticks;
   private long nextAttackTick;
   private long lastAttackTick = -1000L;
   private long nextWindChargeTick;
   private long knockbackUntil;
   private long nextBrainDecisionTick;
   private long nextBrainDecisionExpiry;
   private long aiHoldUntilTick;
   private boolean shortJumpActive;
   private volatile long lastDamageTick;
   private long lastProgressTick;
   private Location lastProgressLocation;
   private int stuckTicks;
   private final SecureRandom movementRandom = new SecureRandom();
   private BukkitTask buildTask;
   private BukkitTask miningTask;
   private ItemStack miningPreviousHand;
   private int miningStoredIndex = -1;
   private boolean miningToolWasInHand;
   private BotAgent.MiningGoal miningGoal;
   private int minedBlocksForGoal;
   private boolean miningLimitWarned;
   private boolean stallReplanReady;
   private long nextJumpTick;
   private long nextPathSearchTick;
   private long forcePathfindingUntil;
   private Location cachedPathStep;
   private Location cachedPathTarget;
   private Location temporarilyBlockedPathLocation;
   private long temporarilyBlockedPathExpiry;
   private boolean visualOnFire;
   private boolean visualCrouching;
   private volatile boolean chatReplyPending;
   private volatile long chatPauseUntilTick;
   private boolean eating;
   private Material eatingMaterial;
   private ItemStack eatingPreviousHand;
   private long eatingFinishTick;
   private long nextEatingSoundTick;

   BotAgent(LoginCore plugin, String botName, FancyNpcsBridge fancyNpcs, TacticalBotBrain brain) {
      this.plugin = plugin;
      this.brain = brain;
      this.worldGuardProtection = plugin.getServer().getPluginManager().isPluginEnabled("WorldGuard") ? new WorldGuardProtection(plugin) : null;
      this.botKey = botName;
      this.botName = botName;
      this.fancyNpcs = fancyNpcs;
   }

   static long attackCooldownTicks(Material weapon, long configuredTicks) {
      long weaponCooldown = switch (weapon) {
         case WOODEN_SWORD, STONE_SWORD, IRON_SWORD, GOLDEN_SWORD, DIAMOND_SWORD, NETHERITE_SWORD -> 12L;
         case WOODEN_SPEAR, STONE_SPEAR, COPPER_SPEAR, IRON_SPEAR, GOLDEN_SPEAR, DIAMOND_SPEAR, NETHERITE_SPEAR -> 10L;
         case MACE, WOODEN_AXE, STONE_AXE, COPPER_AXE, IRON_AXE, GOLDEN_AXE, DIAMOND_AXE, NETHERITE_AXE -> 20L;
         default -> 16L;
      };
      return configuredTicks > 20L ? configuredTicks : weaponCooldown;
   }

   static double attackCharge(long ticksSinceLastAttack, long cooldownTicks) {
      return Math.min(1.0, Math.max(0.0, (double)ticksSinceLastAttack / cooldownTicks));
   }

   static double attackDamageMultiplier(double charge) {
      double clampedCharge = Math.min(1.0, Math.max(0.0, charge));
      return 0.2 + 0.8 * clampedCharge * clampedCharge;
   }

   private boolean returnToDeathLocation(Location location) {
      Location deathLocation = this.plugin.getBotDeathLocation(this.botKey);
      if (deathLocation == null || deathLocation.getWorld() != location.getWorld()) {
         return false;
      } else if (deathLocation.distanceSquared(location) <= 6.25) {
         this.plugin.setBotDeathLocation(this.botKey, null);
         this.aiDecision = null;
         this.nextBrainDecisionExpiry = this.ticks;
         this.stopHorizontalMovement();
         return true;
      } else {
         this.targetId = null;
         this.targetDropId = null;
         this.wanderTarget = null;
         this.stepTowards(deathLocation, false);
         return true;
      }
   }

   private String nearbyValuableDropSummary(Location location) {
      return location == null
         ? "none"
         : location.getWorld()
            .getNearbyEntities(location, 6.0, 4.0, 6.0)
            .stream()
            .filter(Item.class::isInstance)
            .map(Item.class::cast)
            .filter(Entity::isValid)
            .limit(5L)
            .map(item -> item.getItemStack().getType().name() + "=" + (this.isWorthPickingUp(item.getItemStack()) ? "useful" : "weak"))
            .collect(Collectors.joining(","));
   }

   private boolean targetIsEscaping(LivingEntity target, Location location) {
      if (target.getWorld() == location.getWorld() && !(target.getLocation().distanceSquared(location) < 25.0)) {
         Vector towardBot = target.getLocation().toVector().subtract(location.toVector()).setY(0.0).normalize();
         return target.getVelocity().clone().setY(0.0).dot(towardBot) > 0.08;
      } else {
         return false;
      }
   }

   private void updateVisualState() {
      if (this.core != null && this.core.isValid()) {
         Location location = this.core.getLocation();
         EntityEquipment equipment = this.core.getEquipment();
         if (location.getWorld().isDayTime()
            && !location.getWorld().hasStorm()
            && location.getBlock().getLightFromSky() >= 15
            && equipment != null
            && equipment.getHelmet().getType().isAir()) {
            this.core.setFireTicks(0);
         }

         boolean burning = this.core.getFireTicks() > 0;
         if (burning != this.visualOnFire) {
            this.visualOnFire = burning;
            this.fancyNpcs.setNpcAttribute(this.npc, "on_fire", Boolean.toString(burning));
         }
      }
   }

   private void setCrouching(boolean crouching) {
      if (this.visualCrouching != crouching) {
         this.visualCrouching = crouching;
         if (this.isNpcAvailable()) {
            this.fancyNpcs.setNpcAttribute(this.npc, "pose", crouching ? "crouching" : "standing");
         }
      }
   }

   public void start() {
      this.health = this.clampHealth(this.plugin.getBotHealth(this.botKey, this.maxHealth()));
      String npcId = this.plugin.getBotNpcId(this.botKey);
      if (npcId != null && !npcId.isBlank()) {
         this.npc = this.fancyNpcs.find(npcId);
         if (this.npc == null) {
            this.plugin
               .getLogger()
               .warning("Nie odnaleziono zapisanego NPC FancyNpcs o ID " + npcId + "; użyj /mintcore bot join " + this.botName + ", aby utworzyć go ponownie.");
         } else {
            this.fancyNpcs.disableAutomaticLookAt(this.npc);
            this.fancyNpcs.setShowInTab(this.npc, this.plugin.getConfig().getBoolean("bot.show-in-tab", true));
            Location npcLocation = this.fancyNpcs.location(this.npc);
            if (npcLocation != null) {
               this.spawnCore(npcLocation);
            }

            this.updateHealthDisplay();
            this.setNpcVisible(this.health > 0.0 && this.plugin.getConfig().getBoolean("bot.enabled", true));
            if (!this.plugin.getBotStoredItems(this.botKey).isEmpty()) {
               this.scheduleGearRefresh();
            }

            if (this.health <= 0.0) {
               this.scheduleRespawn(this.npc);
            }
         }
      }

      Bukkit.getPluginManager().registerEvents(this, this.plugin);
      this.fancyNpcs.registerInteractions(this, this::onNpcInteract);
      this.thinkTask = Bukkit.getScheduler().runTaskTimer(this.plugin, this::think, 1L, 1L);
   }

   private boolean isWorthPickingUp(ItemStack item) {
      if (item != null && !item.getType().isAir()) {
         if (item.isSimilar(this.plugin.getBotItem(this.botKey, "hand"))
            && this.plugin.getBotItem(this.botKey, "hand").getAmount() < this.plugin.getBotItem(this.botKey, "hand").getMaxStackSize()) {
            return true;
         } else if (item.getType().isBlock() && item.getType().isSolid()) {
            return this.mechanic("build", true) && this.plugin.getBotBuildingBlocks(this.botKey).size() < 36;
         } else {
            int armorType = this.armorSlot(item.getType());
            if (armorType >= 0) {
               String slot = List.of("helmet", "chestplate", "leggings", "boots").get(armorType);
               return this.mechanic("equip-armor", true) && this.armorScore(item) > this.armorScore(this.plugin.getBotItem(this.botKey, slot));
            } else if (this.weaponScore(item) > 0) {
               return this.mechanic("equip-weapons", true) && this.weaponScore(item) > this.weaponScore(this.plugin.getBotItem(this.botKey, "hand"));
            } else if (item.getType() == Material.TOTEM_OF_UNDYING) {
               return this.mechanic("use-totem", true)
                  && this.plugin.getBotItem(this.botKey, "offhand").getType() != Material.TOTEM_OF_UNDYING
                  && this.plugin.getBotStoredItems(this.botKey).stream().noneMatch(storedx -> storedx.getType() == Material.TOTEM_OF_UNDYING);
            } else if (item.getType().isEdible()) {
               return this.simulatedFoodLevel <= 14 || this.health < this.maxHealth() - 4.0;
            } else if (item.getType() != Material.WATER_BUCKET) {
               if (item.getType() == Material.SPLASH_POTION) {
                  return true;
               } else if (item.getType() != Material.ENDER_PEARL && item.getType() != Material.END_CRYSTAL && item.getType() != Material.OBSIDIAN) {
                  List<ItemStack> stored = this.plugin.getBotStoredItems(this.botKey);
                  boolean stackRoom = stored.stream().anyMatch(existing -> existing.isSimilar(item) && existing.getAmount() < existing.getMaxStackSize());
                  if (stackRoom) {
                     return true;
                  } else if (stored.size() < 36) {
                     return this.itemQuality(item) >= 30;
                  } else {
                     return this.mechanic("drop-weak-items-when-full", true) && !stored.isEmpty()
                        ? this.itemQuality(item) > stored.stream().mapToInt(this::itemQuality).min().orElse(0)
                        : false;
                  }
               } else {
                  return true;
               }
            } else {
               return this.mechanic("water-clutch", true)
                  && !this.hasStoredItem(Material.WATER_BUCKET)
                  && this.plugin.getBotItem(this.botKey, "hand").getType() != Material.WATER_BUCKET;
            }
         }
      } else {
         return false;
      }
   }

   public void shutdown() {
      this.cancelMining(false);
      this.cancelEating();
      this.plugin.getBotService().releaseChunkTickets(this.botKey);
      if (this.thinkTask != null) {
         this.thinkTask.cancel();
      }

      if (this.gearTask != null) {
         this.gearTask.cancel();
      }

      if (this.crystalTask != null) {
         this.crystalTask.cancel();
      }

      if (this.waterTask != null) {
         this.finishWaterBucket();
      }

      if (this.pearlTask != null) {
         this.pearlTask.cancel();
      }

      if (this.deferredTasks[0] != null) {
         this.deferredTasks[0].cancel();
      }

      this.removeFallbackVillager();
      if (this.npc != null) {
         this.plugin.setBotHealth(this.botKey, this.health);
      }

      this.removeCore();
      HandlerList.unregisterAll(this);
   }

   public boolean join(String name) {
      return this.join(name, null);
   }

   public boolean join(String name, Location spawnLocation) {
      if (!this.validNpcName(name)) {
         return false;
      } else {
         Location spawn = spawnLocation == null ? this.configuredLocation("first-join") : spawnLocation.clone();
         if (spawn != null && spawn.getWorld() != null) {
            if (!this.isNpcAvailable()) {
               this.npc = this.fancyNpcs.findOrCreate(this.plugin.getBotNpcId(this.botKey), this.botKey, spawn, name);
               this.plugin.setBotNpcId(this.botKey, this.fancyNpcs.id(this.npc));
               this.plugin.setBotDisplayName(this.botKey, name);
            }

            if (this.deferredTasks[0] != null) {
               this.deferredTasks[0].cancel();
               this.deferredTasks[0] = null;
            }

            if (this.health <= 0.0) {
               this.health = this.maxHealth();
            }

            if (this.core == null || !this.core.isValid()) {
               this.spawnCore(spawn);
            }

            this.fancyNpcs.disableAutomaticLookAt(this.npc);
            this.applyName(name);
            this.updateHealthDisplay();
            this.moveTo(spawn);
            return true;
         } else {
            return false;
         }
      }
   }

   public boolean setName(String name) {
      if (this.validNpcName(name) && this.isNpcAvailable()) {
         this.applyName(name);
         this.updateHealthDisplay();
         this.plugin.setBotDisplayName(this.botKey, name);
         return true;
      } else {
         return false;
      }
   }

   public boolean setSkin(String skinName) {
      if (this.isNpcAvailable() && this.validNpcName(skinName)) {
         try {
            this.fancyNpcs.setSkin(this.npc, skinName);
            return true;
         } catch (RuntimeException var3) {
            this.plugin.getLogger().warning("Nie udało się ustawić skina " + skinName + " botowi " + this.botName + ": " + var3.getMessage());
            return false;
         }
      } else {
         return false;
      }
   }

   public boolean reloadBot() {
      if (!this.isNpcAvailable()) {
         this.npc = null;
         String npcId = this.plugin.getBotNpcId(this.botKey);
         this.npc = this.fancyNpcs.find(npcId);
      }

      if (!this.isNpcAvailable()) {
         return false;
      } else {
         this.fancyNpcs.disableAutomaticLookAt(this.npc);
         Location location = this.botLocation();
         if (location == null) {
            location = this.configuredLocation("first-join");
         }

         if (location == null) {
            return false;
         } else {
            this.applyEquipment();
            this.moveTo(location);
            return true;
         }
      }
   }

   public boolean teleportTo(Player target) {
      return this.teleportTo(target.getLocation());
   }

   public boolean teleportTo(Location target) {
      if (!this.isNpcAvailable()) {
         return false;
      } else {
         this.cancelMining();
         this.targetId = null;
         this.moveTo(target);
         if (this.core != null) {
            this.core.teleport(target);
            this.core.setVelocity(new Vector());
         }

         return true;
      }
   }

   public boolean kick() {
      this.cancelMining();
      this.plugin.getBotService().releaseChunkTickets(this.botKey);
      this.removeFallbackVillager();
      if (this.npc == null) {
         this.plugin.removeBotData(this.botKey);
         return true;
      } else {
         if (this.deferredTasks[0] != null) {
            this.deferredTasks[0].cancel();
            this.deferredTasks[0] = null;
         }

         if (this.crystalTask != null) {
            this.crystalTask.cancel();
            this.crystalTask = null;
         }

         if (this.waterTask != null) {
            this.finishWaterBucket();
         }

         if (this.pearlTask != null) {
            this.pearlTask.cancel();
            this.pearlTask = null;
         }

         if (this.fancyNpcs.isRegistered(this.npc)) {
            this.fancyNpcs.delete(this.fancyNpcs.id(this.npc));
         }

         this.removeFallbackVillager();
         this.removeCore();
         this.npc = null;
         this.targetId = null;
         this.health = 0.0;
         this.lastPlayerHit.clear();
         this.plugin.removeBotData(this.botKey);
         return true;
      }
   }

   public void setStoredName(String name) {
      this.botName = name;
   }

   public void setBotKey(String key) {
      this.botKey = key;
      this.plugin.setBotDisplayName(this.botKey, this.botName);
   }

   boolean startManhunt(Player target) {
      Location location = this.botLocation();
      if (location != null && location.getWorld() == target.getWorld()) {
         this.cancelMining();
         this.manhuntTargetId = target.getUniqueId();
         this.targetId = this.manhuntTargetId;
         this.targetDropId = null;
         this.wanderTarget = null;
         this.aiDecision = null;
         this.nextBrainDecisionExpiry = this.ticks;
         this.chatReplyPending = false;
         this.chatPauseUntilTick = this.ticks;
         return true;
      } else {
         return false;
      }
   }

   boolean stopManhunt() {
      if (this.manhuntTargetId == null) {
         return false;
      } else {
         this.manhuntTargetId = null;
         this.targetId = null;
         this.cachedPathStep = null;
         this.cachedPathTarget = null;
         return true;
      }
   }

   public String getBotName() {
      return this.botName;
   }

   public Location location() {
      return this.botLocation();
   }

   public List<String> onlinePlayerNames() {
      return Bukkit.getOnlinePlayers().stream().map(player -> player.getName()).sorted().toList();
   }

   boolean beginChatReply() {
      if (this.isNpcAvailable()
         && this.core != null
         && this.core.isValid()
         && !(this.health <= 0.0)
         && !this.chatReplyPending
         && this.ticks >= this.chatPauseUntilTick
         && this.canReplySafely()) {
         this.chatReplyPending = true;
         this.stopHorizontalMovement();
         return true;
      } else {
         return false;
      }
   }

   boolean completeChatReply() {
      if (!this.chatReplyPending) {
         return false;
      } else {
         this.chatReplyPending = false;
         if (!this.canReplySafely()) {
            return false;
         } else {
            this.chatPauseUntilTick = this.ticks + 20L;
            this.stopHorizontalMovement();
            return true;
         }
      }
   }

   void cancelChatReply() {
      this.chatReplyPending = false;
   }

   private boolean canReplySafely() {
      if (this.hasNoItems()) {
         return true;
      } else {
         Location location = this.botLocation();
         if (location != null && !(this.health < 6.0) && this.ticks - this.lastDamageTick >= 100L) {
            return (this.targetId == null ? null : Bukkit.getEntity(this.targetId)) instanceof LivingEntity living
                  && living.isValid()
                  && !living.isDead()
                  && living.getWorld() == location.getWorld()
               ? false
               : location.getWorld()
                  .getNearbyEntities(location, 8.0, 5.0, 8.0)
                  .stream()
                  .filter(LivingEntity.class::isInstance)
                  .map(LivingEntity.class::cast)
                  .filter(entity -> entity != this.core && entity.isValid() && !entity.isDead())
                  .noneMatch(
                     entity -> entity instanceof Monster
                        || entity instanceof Mob mob && mob.getTarget() == this.core
                        || entity instanceof Player player && this.mechanic("attack-players", false) && !this.isProtectedPlayer(player)
                  );
         } else {
            return false;
         }
      }
   }

   private boolean hasNoItems() {
      for (String slot : List.of("helmet", "chestplate", "leggings", "boots", "hand", "offhand")) {
         if (!this.plugin.getBotItem(this.botKey, slot).getType().isAir()) {
            return false;
         }
      }

      return this.plugin.getBotStoredItems(this.botKey).isEmpty() && this.plugin.getBotBuildingBlocks(this.botKey).isEmpty();
   }

   private void onNpcInteract(Listener ignored, Event event) throws EventException {
      if (this.npc != null && event != null) {
         try {
            Method getNpc = event.getClass().getMethod("getNpc");
            Object clickedNpc = FancyNpcsBridge.invoke(getNpc, event);
            if (this.fancyNpcs.isSameNpc(clickedNpc, this.npc)) {
               String interactionType = Objects.toString(FancyNpcsBridge.invoke(event.getClass().getMethod("getInteractionType"), event), "");
               boolean leftClick = interactionType.equals("LEFT_CLICK");
               boolean rightClick = interactionType.equals("RIGHT_CLICK");
               Player player = (Player)FancyNpcsBridge.invoke(event.getClass().getMethod("getPlayer"), event);
               if (leftClick || rightClick) {
                  FancyNpcsBridge.invoke(event.getClass().getMethod("setCancelled", boolean.class), event, true);
                  Bukkit.getScheduler().runTask(this.plugin, () -> {
                     if (leftClick) {
                        this.damageBot(player, this.weaponDamage(player.getInventory().getItemInMainHand()), false);
                     } else {
                        String message = Objects.requireNonNullElse(this.plugin.getConfig().getString("bot.interaction-message"), "&7Hej! Jestem NPC serwera.");
                        player.sendMessage(LoginListener.text(message));
                     }
                  });
               }
            }
         } catch (ReflectiveOperationException var9) {
            throw new EventException(var9);
         }
      }
   }

   private void think() {
      this.ticks++;
      if (this.isNpcAvailable() && !(this.health <= 0.0) && this.plugin.getConfig().getBoolean("bot.enabled", true)) {
         if (this.core == null || !this.core.isValid()) {
            Location npcLocation = this.fancyNpcs.location(this.npc);
            if (npcLocation == null) {
               return;
            }

            this.spawnCore(npcLocation);
         }

         Location location = this.core.getLocation();
         this.plugin.getBotService().updateChunkTickets(this.botKey, location);

         try {
            this.thinkActive(location);
         } finally {
            if (this.isNpcAvailable() && this.core != null && this.core.isValid()) {
               this.syncNpcLocation(this.core.getLocation());
            }
         }
      } else {
         this.plugin.getBotService().releaseChunkTickets(this.botKey);
      }
   }

   private void thinkActive(Location location) {
      this.core.setGravity(true);
      this.updateProgress(location);
      this.updateVisualState();
      if (this.isNearLava(location)) {
         this.equipPauseUntil = 0L;
         this.setCrouching(false);
         if (this.tryEmergencyWaterBucket(location)) {
            return;
         }

         Location escape = this.findLavaEscapeTarget(location);
         if (escape != null) {
            this.targetId = null;
            this.stepTowards(escape, true);
            return;
         }
      }

      if (this.manhuntTargetId == null && this.chatReplyPending) {
         if (this.canReplySafely()) {
            this.stopHorizontalMovement();
            return;
         }

         this.chatReplyPending = false;
      }

      if (this.manhuntTargetId == null && this.ticks < this.chatPauseUntilTick) {
         if (this.canReplySafely()) {
            this.stopHorizontalMovement();
            return;
         }

         this.chatPauseUntilTick = this.ticks;
      }

      if (this.miningTask != null) {
         this.stopHorizontalMovement();
      } else if (this.ticks >= this.knockbackUntil) {
         if (System.currentTimeMillis() < this.equipPauseUntil) {
            Vector velocity = this.core.getVelocity();
            this.core.setVelocity(new Vector(0.0, velocity.getY(), 0.0));
         } else {
            if (this.ticks % 10L == 0L && this.core.getFireTicks() > 0) {
               location.getWorld().spawnParticle(Particle.FLAME, location.clone().add(0.0, 1.0, 0.0), 4, 0.25, 0.45, 0.25, 0.01);
            }

            if (this.ticks % 20L == 0L) {
               double previousHealth = this.health;
               this.health = this.clampHealth(this.core.getHealth());
               if (Math.abs(previousHealth - this.health) > 0.05) {
                  this.plugin.setBotHealth(this.botKey, this.health);
                  this.updateHealthDisplay();
               }
            }

            if (this.ticks >= this.nextHungerTick) {
               this.simulatedFoodLevel = Math.max(0, this.simulatedFoodLevel - 1);
               this.nextHungerTick = this.ticks + 1200L;
            }

            if (this.manhuntTargetId == null && this.ticks % 10L == 0L && this.mechanic("attack-mobs", true)) {
               for (Entity nearby : location.getWorld().getNearbyEntities(location, this.targetRange(), 8.0, this.targetRange())) {
                  if (nearby instanceof Monster monster && monster.isValid() && !monster.isDead()) {
                     monster.setTarget(this.core);
                  }
               }
            }

            if (!(this.core.getFallDistance() > 3.0F) || !this.tryWaterBucket()) {
               if (this.eating) {
                  if (this.ticks < this.eatingFinishTick) {
                     this.moveWhileEating(location);
                     if (this.ticks >= this.nextEatingSoundTick) {
                        this.playEatingSound();
                        this.nextEatingSoundTick = this.ticks + 4L;
                     }

                     return;
                  }

                  this.finishEating();
               }

               if (this.health < 4.0) {
                  if (this.ticks >= this.nextPotionTick && this.tryHealingPotion()) {
                     this.nextPotionTick = this.ticks + 40L;
                     return;
                  }

                  if (this.eatFood()) {
                     return;
                  }
               } else {
                  if (this.health < 7.0 && this.ticks >= this.nextPotionTick && this.tryHealingPotion()) {
                     this.nextPotionTick = this.ticks + 40L;
                     return;
                  }

                  if (this.simulatedFoodLevel <= 12 && this.eatFood()) {
                     return;
                  }
               }

               if (this.manhuntTargetId != null || !this.mechanic("pickup-items", true) || !this.collectNearbyDrops(location)) {
                  if (this.manhuntTargetId != null) {
                     Player manhuntTarget = Bukkit.getPlayer(this.manhuntTargetId);
                     if (manhuntTarget == null || manhuntTarget.isDead() || manhuntTarget.getWorld() != location.getWorld()) {
                        this.targetId = null;
                        this.stopHorizontalMovement();
                        return;
                     }

                     this.targetId = manhuntTarget.getUniqueId();
                  }

                  if (this.targetId == null && this.mechanic("ally-defense", true)) {
                     LivingEntity allyThreat = this.plugin.getBotService().allyTarget(this, location, true);
                     if (allyThreat != null) {
                        this.targetId = allyThreat.getUniqueId();
                     }
                  }

                  if (this.targetId == null && this.mechanic("ally-assist", true)) {
                     LivingEntity allyTarget = this.plugin.getBotService().allyTarget(this, location, false);
                     if (allyTarget != null) {
                        this.targetId = allyTarget.getUniqueId();
                     }
                  }

                  if (this.targetId == null) {
                     this.acquireTarget(location);
                  }

                  if (this.targetId == null) {
                     if (this.health < 3.0
                        && this.mechanic("threat-memory", true)
                        && this.lastAttackerId != null
                        && this.ticks - this.lastDamageTick <= 1200L
                        && Bukkit.getEntity(this.lastAttackerId) instanceof LivingEntity attacker
                        && attacker.isValid()
                        && !attacker.isDead()
                        && attacker.getWorld() == location.getWorld()) {
                        this.fleeFrom(attacker.getLocation());
                     } else {
                        this.requestIdleAiDecision(location);
                        if (!this.brain.isEnabled() || this.ticks >= this.nextBrainDecisionExpiry || !this.handleIdleAiDecision(location)) {
                           Location ally = this.mechanic("keep-formation", true) ? this.plugin.getBotService().nearestAllyLocation(this, location) : null;
                           if (ally != null && ally.distanceSquared(location) > 64.0) {
                              this.stepTowards(ally, false, false, false);
                           } else {
                              if (this.mechanic("smart-idle-wander", true)) {
                                 this.wander(location);
                              } else {
                                 this.core.setVelocity(new Vector(0.0, this.core.getVelocity().getY(), 0.0));
                              }

                              this.setCrouching(false);
                           }
                        }
                     }
                  } else if (!(
                     Bukkit.getEntity(this.targetId) instanceof LivingEntity target
                        && target.isValid()
                        && !target.isDead()
                        && target.getWorld() == location.getWorld()
                        && (this.isManhuntTarget(target) || !(target.getLocation().distanceSquared(location) > this.targetRange() * this.targetRange()))
                  )) {
                     this.targetId = null;
                  } else if (target instanceof Player && TacticalBotBrain.forbidsPlayerCombat(this.plugin.getBotAiInstruction(this.botKey))) {
                     this.targetId = null;
                     this.aiDecision = null;
                     this.core.setVelocity(new Vector(0.0, this.core.getVelocity().getY(), 0.0));
                     this.setCrouching(false);
                  } else if (target instanceof Player player && this.isProtectedPlayer(player)) {
                     this.targetId = null;
                  } else if (this.ticks < this.shieldBlockingUntil) {
                     this.faceTarget(target);
                  } else if (this.isManhuntTarget(target) || !(this.health < 3.0) || !this.mechanic("retreat-at-low-health", true)) {
                     double distanceSquared = target.getLocation().distanceSquared(location);
                     boolean manhunt = this.isManhuntTarget(target);
                     if (!(target instanceof Player player && this.tryMineEnclosedTarget(player, location))) {
                        if (!manhunt) {
                           this.requestAiDecision(target, distanceSquared);
                        }

                        if (manhunt
                           || !this.brain.isEnabled()
                           || this.ticks >= this.nextBrainDecisionExpiry
                           || this.aiDecision != TacticalBotBrain.Decision.RETURN_TO_DEATH_LOCATION
                           || !this.returnToDeathLocation(location)) {
                           if (manhunt
                              || !this.brain.isEnabled()
                              || this.ticks >= this.nextBrainDecisionExpiry
                              || this.aiDecision != TacticalBotBrain.Decision.FOLLOW_HELPER
                              || !this.followFallbackVillager(location)) {
                              if (!manhunt && this.brain.isEnabled() && this.ticks < this.nextBrainDecisionExpiry) {
                                 if (this.aiDecision == TacticalBotBrain.Decision.FOLLOW_PLAYER) {
                                    Player playerx = target instanceof Player targetPlayer ? targetPlayer : this.nearestFollowPlayer(location);
                                    if (playerx != null && playerx.getLocation().distanceSquared(location) > 6.25) {
                                       this.stepTowards(playerx.getLocation(), false);
                                    } else {
                                       this.stopHorizontalMovement();
                                    }

                                    return;
                                 }

                                 if (this.aiDecision == TacticalBotBrain.Decision.HOLD && this.ticks < this.aiHoldUntilTick
                                    || this.aiDecision == TacticalBotBrain.Decision.NOTHING_INTERESTING) {
                                    this.stopHorizontalMovement();
                                    return;
                                 }

                                 if (this.aiDecision == TacticalBotBrain.Decision.WANDER) {
                                    this.targetId = null;
                                    this.wander(location);
                                    return;
                                 }
                              }

                              if (!manhunt
                                 && this.brain.isEnabled()
                                 && this.ticks < this.nextBrainDecisionExpiry
                                 && this.aiDecision == TacticalBotBrain.Decision.RETREAT) {
                                 this.fleeFrom(target.getLocation());
                              } else {
                                 boolean sneaking = this.brain.isEnabled()
                                    && this.ticks < this.nextBrainDecisionExpiry
                                    && this.aiDecision == TacticalBotBrain.Decision.SNEAK;
                                 this.setCrouching(sneaking);
                                 if (!this.tryCrystal(target)) {
                                    if (!this.tryWindCharge(target, distanceSquared)) {
                                       if (!this.tryEnderPearl(target, distanceSquared)) {
                                          if (distanceSquared <= 7.839999999999999) {
                                             this.faceTarget(target);
                                             if (this.ticks >= this.nextAttackTick && this.canAttack(target)) {
                                                this.attackTarget(target);
                                                this.nextAttackTick = this.ticks
                                                   + attackCooldownTicks(
                                                      this.plugin.getBotItem(this.botKey, "hand").getType(),
                                                      this.plugin.getConfig().getLong("bot.attack-cooldown-ticks", 0L)
                                                   );
                                             }
                                          } else if (this.ticks >= this.shieldBlockingUntil) {
                                             boolean modelSprint = this.brain.isEnabled()
                                                && this.ticks < this.nextBrainDecisionExpiry
                                                && (
                                                   this.aiDecision == TacticalBotBrain.Decision.SPRINT
                                                      || this.aiDecision == TacticalBotBrain.Decision.SPRINT_JUMP
                                                );
                                             boolean modelJump = this.brain.isEnabled()
                                                && this.ticks < this.nextBrainDecisionExpiry
                                                && this.aiDecision == TacticalBotBrain.Decision.SPRINT_JUMP;
                                             this.stepTowards(
                                                target.getLocation(),
                                                distanceSquared > 36.0 || modelSprint || this.targetIsEscaping(target, location),
                                                modelJump,
                                                sneaking
                                             );
                                          }
                                       }
                                    }
                                 }
                              }
                           }
                        }
                     }
                  } else if (!this.tryBlockWithShield(target)) {
                     this.fleeFrom(target.getLocation());
                  }
               }
            }
         }
      }
   }

   private void damageBot(Player attacker, double rawDamage, boolean fromCore) {
      if (this.mechanic("receive-damage", true)) {
         Location location = this.botLocation();
         if (location != null
            && !(this.health <= 0.0)
            && !attacker.isDead()
            && attacker.isOnline()
            && attacker.getWorld() == location.getWorld()
            && !this.isProtectedPlayer(attacker)) {
            if (fromCore || !(attacker.getLocation().distanceSquared(location) > 20.25)) {
               long now = System.currentTimeMillis();
               long cooldown = Math.max(0L, this.plugin.getConfig().getLong("bot.player-hit-cooldown-ms", 450L));
               Long previousHit = this.lastPlayerHit.get(attacker.getUniqueId());
               if (previousHit == null || now - previousHit >= cooldown) {
                  this.cancelMining();
                  this.lastPlayerHit.entrySet().removeIf(entry -> now - entry.getValue() >= cooldown);
                  this.lastPlayerHit.put(attacker.getUniqueId(), now);
                  this.targetId = attacker.getUniqueId();
                  double damage = this.reduceByArmor(Math.max(0.0, rawDamage));
                  if (this.isShieldingFrom(attacker)) {
                     damage = 0.0;
                     this.shieldBlockingUntil = this.ticks + 30L;
                  }

                  if (damage > 0.0) {
                     this.damageArmor();
                  }

                  this.applyDamage(damage);
                  if (damage > 0.0) {
                     this.playDamageFeedback(location);
                     if (this.mechanic("knockback", true)) {
                        this.knockBackFrom(attacker, rawDamage);
                     }
                  }

                  this.lastAttackerId = attacker.getUniqueId();
                  this.lastDamageTick = this.ticks;
               }
            }
         }
      }
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public void onCoreDamage(EntityDamageEvent event) {
      if (this.core != null && event.getEntity().getUniqueId().equals(this.core.getUniqueId())) {
         double incomingDamage = event.getFinalDamage();
         event.setCancelled(true);
         if (event instanceof EntityDamageByEntityEvent byEntity) {
            Entity damager = byEntity.getDamager();
            if (damager == this.core) {
               return;
            }

            if (damager instanceof ThrownPotion) {
               if (incomingDamage > 0.0) {
                  this.damageArmor();
                  this.applyDamage(this.reduceByArmor(incomingDamage));
                  this.playDamageFeedback(this.botLocation());
               }

               return;
            }

            ProjectileSource shooter = damager instanceof Projectile projectile ? projectile.getShooter() : null;
            if (shooter instanceof Player player) {
               this.damageBot(player, incomingDamage, true);
            } else if (shooter instanceof LivingEntity living) {
               this.damageBot(living, incomingDamage);
            } else if (damager instanceof Player player) {
               this.damageBot(player, incomingDamage, true);
            } else if (damager instanceof LivingEntity living) {
               this.damageBot(living, incomingDamage);
            } else if (incomingDamage > 0.0) {
               boolean explosion = this.isExplosionDamage(event);
               double damage = explosion ? this.reduceByArmor(incomingDamage) : incomingDamage;
               if (explosion && damage > 0.0) {
                  this.damageArmor();
               }

               this.applyDamage(damage);
               if (damage > 0.0) {
                  this.playDamageFeedback(this.botLocation());
               }
            }
         } else {
            boolean explosionx = this.isExplosionDamage(event);
            double damagex = explosionx ? this.reduceByArmor(incomingDamage) : incomingDamage;
            if (explosionx && damagex > 0.0) {
               this.damageArmor();
            }

            this.applyDamage(damagex);
            if (damagex > 0.0) {
               this.playDamageFeedback(this.botLocation());
            }
         }
      }
   }

   private boolean isExplosionDamage(EntityDamageEvent event) {
      return event.getCause() == DamageCause.BLOCK_EXPLOSION || event.getCause() == DamageCause.ENTITY_EXPLOSION;
   }

   @EventHandler(
      priority = EventPriority.HIGHEST,
      ignoreCancelled = true
   )
   public synchronized void onCoreRegainHealth(EntityRegainHealthEvent event) {
      if (this.core != null && event.getEntity().getUniqueId().equals(this.core.getUniqueId())) {
         event.setCancelled(true);
         this.health = Math.min(this.maxHealth(), this.health + event.getAmount());
         this.syncCoreHealth();
         this.plugin.setBotHealth(this.botKey, this.health);
         this.updateHealthDisplay();
      }
   }

   private void damageBot(LivingEntity attacker, double rawDamage) {
      if (attacker instanceof Player player) {
         this.damageBot(player, rawDamage, true);
      } else if (!attacker.isDead() && attacker.isValid() && !(this.health <= 0.0) && this.mechanic("receive-damage", true)) {
         this.cancelMining();
         this.lastAttackerId = attacker.getUniqueId();
         this.lastDamageTick = this.ticks;
         this.targetId = attacker.getUniqueId();
         double damage = this.reduceByArmor(Math.max(0.0, rawDamage));
         if (this.isShieldingFrom(attacker)) {
            damage = 0.0;
            this.shieldBlockingUntil = this.ticks + 30L;
         }

         if (damage > 0.0) {
            this.damageArmor();
         }

         this.applyDamage(damage);
         if (damage > 0.0) {
            this.playDamageFeedback(this.botLocation());
            if (this.mechanic("knockback", true)) {
               this.knockBackFrom(attacker, rawDamage);
            }
         }
      }
   }

   private synchronized void applyDamage(double damage) {
      if (!(this.health <= 0.0) && !(damage <= 0.0)) {
         if (damage >= this.health && this.mechanic("use-totem", true) && this.consumeTotem()) {
            this.health = Math.min(this.maxHealth(), 1.0);
            if (this.core != null) {
               this.core.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 900, 1));
               this.core.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, 800, 0));
            }

            Location bot = this.botLocation();
            if (bot != null) {
               bot.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, bot.clone().add(0.0, 1.0, 0.0), 30, 0.4, 0.8, 0.4, 0.1);
               bot.getWorld().playSound(bot, Sound.ITEM_TOTEM_USE, 1.0F, 1.0F);
            }

            this.applyEquipment();
            this.plugin.setBotHealth(this.botKey, this.health);
            this.updateHealthDisplay();
            this.syncCoreHealth();
         } else {
            this.health = Math.max(0.0, this.health - damage);
            this.syncCoreHealth();
            this.plugin.setBotHealth(this.botKey, this.health);
            this.updateHealthDisplay();
            if (this.health == 0.0) {
               this.die();
            }
         }
      }
   }

   private void die() {
      this.cancelMining();
      this.cancelEating();
      this.plugin.getBotService().releaseChunkTickets(this.botKey);
      if (this.npc != null) {
         this.targetId = null;
         Location deathLocation = this.botLocation();
         if (deathLocation != null) {
            this.plugin.setBotDeathLocation(this.botKey, deathLocation);

            for (String slot : EQUIPMENT_SLOTS) {
               ItemStack item = this.plugin.getBotItem(this.botKey, slot);
               if (!item.getType().isAir()) {
                  deathLocation.getWorld().dropItemNaturally(deathLocation, item);
                  this.plugin.setBotItem(this.botKey, slot, null);
               }
            }

            for (ItemStack item : this.plugin.getBotBuildingBlocks(this.botKey)) {
               deathLocation.getWorld().dropItemNaturally(deathLocation, item);
            }

            for (ItemStack item : this.plugin.getBotStoredItems(this.botKey)) {
               deathLocation.getWorld().dropItemNaturally(deathLocation, item);
            }

            this.plugin.setBotStoredItems(this.botKey, List.of());
            this.plugin.setBotBuildingBlocks(this.botKey, List.of());
         }

         this.fancyNpcs.hide(this.npc);
         this.removeCore();
         Object deadNpc = this.npc;
         if (this.mechanic("respawn", true)) {
            this.scheduleRespawn(deadNpc);
         }
      }
   }

   private void scheduleRespawn(Object deadNpc) {
      long delay = Math.max(1L, this.plugin.getConfig().getLong("bot.respawn-delay-ticks", 40L));
      if (this.deferredTasks[0] != null) {
         this.deferredTasks[0].cancel();
      }

      this.deferredTasks[0] = Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
         if (this.npc == deadNpc && this.fancyNpcs.isRegistered(deadNpc)) {
            Location spawn = this.plugin.getBotDeathLocation(this.botKey);
            if (spawn == null) {
               spawn = this.botLocation();
            }

            if (spawn == null) {
               spawn = this.configuredLocation("first-join");
            }

            if (spawn == null) {
               this.plugin.getLogger().severe("Nie można odrodzić bota: nie znaleziono jego świata.");
            } else {
               this.health = this.maxHealth();
               this.plugin.setBotHealth(this.botKey, this.health);
               this.moveTo(spawn);
               this.spawnCore(spawn);
               this.updateHealthDisplay();
               this.deferredTasks[0] = null;
            }
         }
      }, delay);
   }

   private void stepTowards(Location target, boolean sprinting) {
      this.stepTowards(target, sprinting, false, false);
   }

   private void stepTowards(Location target, boolean sprinting, boolean modelJump, boolean sneaking) {
      Location current = this.botLocation();
      if (current != null && current.getWorld() == target.getWorld() && this.core != null) {
         if (this.core.isOnGround()) {
            this.shortJumpActive = false;
         }

         Location movementTarget = target;
         boolean followingPathStep = false;
         if (this.ticks < this.forcePathfindingUntil || target.getBlockY() > current.getBlockY() + 1 || !this.isDirectStepClear(current, target)) {
            boolean pathStepReached = this.cachedPathStep != null && this.cachedPathStep.distanceSquared(current) <= 0.16;
            boolean targetMovedEnough = this.cachedPathTarget != null && this.cachedPathTarget.distanceSquared(target) >= 4.0;
            if (this.cachedPathTarget == null || pathStepReached || this.ticks >= this.nextPathSearchTick && (this.cachedPathStep == null || targetMovedEnough)
               )
             {
               this.cachedPathStep = this.findPathStep(current, target);
               this.cachedPathTarget = target.clone();
               this.nextPathSearchTick = this.ticks + 8L;
            }

            Location pathStep = this.cachedPathStep;
            if (pathStep == null) {
               pathStep = this.findLocalStep(current, target);
               if (pathStep == null) {
                  if (this.stallReplanReady && this.tryMineBlockingBlock(current, target)) {
                     return;
                  }

                  this.buildStep(current, target);
                  this.core.setVelocity(this.core.getVelocity().setX(0.0).setZ(0.0));
                  return;
               }
            }

            movementTarget = pathStep;
            followingPathStep = true;
         }

         double dx = movementTarget.getX() - current.getX();
         double dz = movementTarget.getZ() - current.getZ();
         double distance = Math.sqrt(dx * dx + dz * dz);
         if (!(distance < 0.01) && (!(distance < (followingPathStep ? 0.18 : 0.8)) || movementTarget.getBlockY() != current.getBlockY())) {
            Vector direction = new Vector(dx / distance, 0.0, dz / distance);
            Location probe = current.clone().add(direction.clone().multiply(0.65));
            Block feet = probe.getBlock();
            Block head = feet.getRelative(0, 1, 0);
            if (!feet.isPassable() || !head.isPassable() || this.isHazard(feet) || this.isHazard(head)) {
               Block stepFeet = feet.getRelative(0, 1, 0);
               Block stepHead = stepFeet.getRelative(0, 1, 0);
               if (stepFeet.isPassable()
                  && stepHead.isPassable()
                  && feet.getType().isSolid()
                  && !this.isHazard(feet)
                  && this.core.isOnGround()
                  && this.ticks >= this.nextJumpTick) {
                  this.startJump(0.42, 12L);
               } else if (this.core.isOnGround()) {
                  this.buildStep(current, target);
                  this.core.setVelocity(this.core.getVelocity().setX(0.0).setZ(0.0));
                  return;
               }
            }

            int supportDepth = this.supportDepth(feet);
            if (supportDepth == 0 && this.core.isOnGround()) {
               if (this.ticks < this.nextJumpTick || this.findJumpLanding(current, direction) == null) {
                  this.core.setVelocity(this.core.getVelocity().setX(0.0).setZ(0.0));
                  this.buildStep(current, target);
                  return;
               }

               this.startJump(0.42, 14L);
            } else if (supportDepth > (this.mechanic("safe-fall", true) ? 4 : 1)) {
               this.core.setVelocity(this.core.getVelocity().setX(0.0).setZ(0.0));
               this.buildStep(current, target);
               return;
            }

            boolean sprint = sprinting && !sneaking;
            double walkSpeed = Math.max(0.12, this.plugin.getConfig().getDouble("bot.movement-speed", 0.2));
            double speed = sneaking ? Math.min(0.12, walkSpeed * 0.45) : (sprint ? Math.min(0.28, walkSpeed * 1.35) : Math.min(0.22, walkSpeed));
            boolean wantsJump = modelJump || sprint && distance > 5.0;
            if ((movementTarget.getBlockY() > current.getBlockY() || wantsJump && distance > 4.0) && this.core.isOnGround() && this.ticks >= this.nextJumpTick) {
               this.startJump(0.42, sprint ? 12L : 20L);
            }

            Vector velocity = this.core.getVelocity();
            double jumpSpeedMultiplier = this.shortJumpActive ? 0.52 : 1.0;
            speed *= jumpSpeedMultiplier * (this.eating ? 0.35 : 1.0);
            this.core.setVelocity(new Vector(direction.getX() * speed, velocity.getY(), direction.getZ() * speed));
            this.faceDirection(direction);
         }
      }
   }

   private void startJump(double verticalVelocity, long cooldownTicks) {
      if (this.core != null && this.core.isValid() && this.core.isOnGround()) {
         this.shortJumpActive = shouldMissJump(this.movementRandom.nextDouble());
         this.core.setVelocity(this.core.getVelocity().setY(verticalVelocity));
         this.nextJumpTick = this.ticks + cooldownTicks;
      }
   }

   static boolean shouldMissJump(double chance) {
      return chance >= 0.0 && chance < 0.11;
   }

   static long aiHoldDurationTicks(long randomValue) {
      return 100L + Math.floorMod(randomValue, 161L);
   }

   private Location findJumpLanding(Location current, Vector direction) {
      for (int step = 6; step <= 11; step++) {
         double distance = step * 0.25;
         Location candidate = current.clone().add(direction.clone().multiply(distance));
         Block feet = candidate.getBlock();
         if (feet.isPassable()
            && feet.getRelative(0, 1, 0).isPassable()
            && !this.isHazard(feet)
            && !this.isHazard(feet.getRelative(0, 1, 0))
            && this.supportDepth(feet) > 0) {
            return candidate;
         }
      }

      return null;
   }

   private boolean isDirectStepClear(Location current, Location target) {
      double dx = target.getX() - current.getX();
      double dz = target.getZ() - current.getZ();
      double distance = Math.sqrt(dx * dx + dz * dz);
      if (distance < 0.01) {
         return true;
      } else {
         Location next = current.clone().add(dx / distance * 0.35, 0.0, dz / distance * 0.35);
         Block feet = next.getBlock();
         return feet.isPassable()
            && feet.getRelative(0, 1, 0).isPassable()
            && !this.isHazard(feet)
            && !this.isHazard(feet.getRelative(0, 1, 0))
            && this.supportDepth(feet) > 0
            && this.supportDepth(feet) <= (this.mechanic("safe-fall", true) ? 4 : 1);
      }
   }

   private int supportDepth(Block feet) {
      int maximumDepth = this.mechanic("safe-fall", true) ? 4 : 1;

      for (int depth = 1; depth <= maximumDepth; depth++) {
         Block support = feet.getRelative(0, -depth, 0);
         if (support.getType().isSolid() && !this.isHazard(support)) {
            return depth;
         }
      }

      return 0;
   }

   private Location findPathStep(Location current, Location target) {
      BotAgent.PathNode start = new BotAgent.PathNode(current.getBlockX(), current.getBlockY(), current.getBlockZ());
      int targetX = target.getBlockX();
      int targetY = target.getBlockY();
      int targetZ = target.getBlockZ();
      ArrayDeque<BotAgent.PathNode> open = new ArrayDeque<>();
      Map<BotAgent.PathNode, BotAgent.PathNode> previous = new HashMap<>();
      Set<BotAgent.PathNode> visited = new HashSet<>();
      open.add(start);
      visited.add(start);
      BotAgent.PathNode destination = null;
      BotAgent.PathNode bestProgress = start;
      double bestTargetDistance = Math.abs(start.x() - targetX) + Math.abs(start.z() - targetZ) + Math.abs(start.y() - targetY) * 1.5;
      int[][] horizontal = new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
      int[] vertical = this.mechanic("safe-fall", true) ? new int[]{0, 1, -1, -2, -3} : new int[]{0, 1, -1};
      int examined = 0;

      while (!open.isEmpty() && examined++ < 180) {
         BotAgent.PathNode node = open.removeFirst();
         double targetDistance = Math.abs(node.x() - targetX) + Math.abs(node.z() - targetZ) + Math.abs(node.y() - targetY) * 1.5;
         if (targetDistance < bestTargetDistance) {
            bestProgress = node;
            bestTargetDistance = targetDistance;
         }

         if (Math.abs(node.x() - targetX) + Math.abs(node.z() - targetZ) <= 1 && Math.abs(node.y() - targetY) <= 1) {
            destination = node;
            break;
         }

         for (int[] offset : horizontal) {
            for (int rise : vertical) {
               BotAgent.PathNode next = new BotAgent.PathNode(node.x() + offset[0], node.y() + rise, node.z() + offset[1]);
               if (!this.isWalkable(current.getWorld(), next)) {
                  if (rise == 0) {
                     BotAgent.PathNode landing = new BotAgent.PathNode(node.x() + offset[0] * 2, node.y(), node.z() + offset[1] * 2);
                     Block gap = current.getWorld().getBlockAt(next.x(), next.y(), next.z());
                     if (gap.isPassable() && gap.getRelative(0, 1, 0).isPassable() && !this.isHazard(gap) && !this.isHazard(gap.getRelative(0, 1, 0))) {
                        this.addPathNode(current.getWorld(), start, node, landing, visited, previous, open);
                     }
                  }
               } else {
                  this.addPathNode(current.getWorld(), start, node, next, visited, previous, open);
               }
            }
         }
      }

      if (destination == null) {
         destination = bestProgress;
      }

      if (destination.equals(start)) {
         return null;
      } else {
         BotAgent.PathNode step = destination;

         while (previous.containsKey(step) && !previous.get(step).equals(start)) {
            step = previous.get(step);
         }

         return new Location(current.getWorld(), step.x() + 0.5, step.y(), step.z() + 0.5, current.getYaw(), current.getPitch());
      }
   }

   private void addPathNode(
      World world,
      BotAgent.PathNode start,
      BotAgent.PathNode node,
      BotAgent.PathNode next,
      Set<BotAgent.PathNode> visited,
      Map<BotAgent.PathNode, BotAgent.PathNode> previous,
      ArrayDeque<BotAgent.PathNode> open
   ) {
      if (!visited.contains(next) && Math.abs(next.x() - start.x()) <= 16 && Math.abs(next.z() - start.z()) <= 16 && this.isWalkable(world, next)) {
         visited.add(next);
         previous.put(next, node);
         open.addLast(next);
      }
   }

   private Location findLocalStep(Location current, Location target) {
      int currentX = current.getBlockX();
      int currentY = current.getBlockY();
      int currentZ = current.getBlockZ();
      double currentDistance = Math.hypot(target.getX() - current.getX(), target.getZ() - current.getZ()) + Math.abs(target.getY() - current.getY()) * 1.5;
      Location bestStep = null;
      double bestDistance = currentDistance;

      for (int xOffset = -1; xOffset <= 1; xOffset++) {
         for (int zOffset = -1; zOffset <= 1; zOffset++) {
            if (xOffset != 0 || zOffset != 0) {
               for (int yOffset : new int[]{0, 1, -1}) {
                  BotAgent.PathNode candidate = new BotAgent.PathNode(currentX + xOffset, currentY + yOffset, currentZ + zOffset);
                  if (this.isWalkable(current.getWorld(), candidate)) {
                     double distance = Math.hypot(target.getX() - candidate.x() - 0.5, target.getZ() - candidate.z() - 0.5)
                        + Math.abs(target.getY() - candidate.y()) * 1.5;
                     if (distance < bestDistance) {
                        bestStep = new Location(
                           current.getWorld(), candidate.x() + 0.5, candidate.y(), candidate.z() + 0.5, current.getYaw(), current.getPitch()
                        );
                        bestDistance = distance;
                     }
                  }
               }
            }
         }
      }

      return bestStep;
   }

   private boolean isWalkable(World world, BotAgent.PathNode node) {
      if (this.temporarilyBlockedPathLocation != null
         && this.ticks < this.temporarilyBlockedPathExpiry
         && this.temporarilyBlockedPathLocation.getWorld() == world
         && this.temporarilyBlockedPathLocation.getBlockX() == node.x()
         && this.temporarilyBlockedPathLocation.getBlockY() == node.y()
         && this.temporarilyBlockedPathLocation.getBlockZ() == node.z()) {
         return false;
      } else {
         Block feet = world.getBlockAt(node.x(), node.y(), node.z());
         if (feet.isPassable() && feet.getRelative(0, 1, 0).isPassable() && !this.isHazard(feet) && !this.isHazard(feet.getRelative(0, 1, 0))) {
            for (int depth = 1; depth <= (this.mechanic("safe-fall", true) ? 4 : 1); depth++) {
               Block support = feet.getRelative(0, -depth, 0);
               if (support.getType().isSolid() && !this.isHazard(support)) {
                  return true;
               }
            }

            return false;
         } else {
            return false;
         }
      }
   }

   private boolean isHazard(Block block) {
      if (!this.mechanic("avoid-hazards", true)) {
         return false;
      } else {
         return switch (block.getType()) {
            case LAVA, FIRE, SOUL_FIRE, MAGMA_BLOCK, CACTUS, CAMPFIRE, SOUL_CAMPFIRE, POWDER_SNOW, SWEET_BERRY_BUSH -> true;
            default -> false;
         };
      }
   }

   private void buildStep(Location current, Location target) {
      if (this.mechanic("build", false) && this.plugin.getConfig().getBoolean("bot.build-while-chasing", true)) {
         Entity targetEntity = this.targetId == null ? null : Bukkit.getEntity(this.targetId);
         if (targetEntity != null
            && targetEntity.getWorld() == current.getWorld()
            && !(targetEntity.getLocation().distanceSquared(current) > Math.pow(this.plugin.getConfig().getDouble("bot.build-radius", 5.0), 2.0))
            && this.buildTask == null
            && this.core != null
            && this.core.isValid()
            && this.core.isOnGround()) {
            List<ItemStack> blocks = this.plugin.getBotBuildingBlocks(this.botKey);
            Material material = blocks.stream()
               .filter(item -> item.getType().isBlock() && item.getType().isSolid())
               .<Material>map(ItemStack::getType)
               .findFirst()
               .orElse(null);
            if (material != null && this.selectBuildingBlock(material)) {
               this.setCrouching(false);
               this.faceDirection(target.toVector().subtract(current.toVector()).setY(0.0));
               this.core.setVelocity(this.core.getVelocity().setY(0.42));
               this.buildTask = Bukkit.getScheduler()
                  .runTaskLater(
                     this.plugin,
                     () -> {
                        this.buildTask = null;
                        if (this.core != null && this.core.isValid() && this.isNpcAvailable()) {
                           if (targetEntity.isValid() && targetEntity.getWorld() == current.getWorld()) {
                              Location airborne = this.core.getLocation();
                              Location targetLocation = targetEntity.getLocation();
                              Location placementLocation = airborne.clone();
                              if (targetLocation.getY() <= current.getY() + 1.0) {
                                 Vector direction = targetLocation.toVector().subtract(airborne.toVector()).setY(0.0).normalize();
                                 placementLocation.add(direction.multiply(0.65));
                              }

                              Block placement = placementLocation.getBlock().getRelative(0, -1, 0);
                              if (!(airborne.getY() < placement.getY() + 1.08)
                                 && placement.isPassable()
                                 && placement.getWorld().getWorldBorder().isInside(placement.getLocation())
                                 && (this.worldGuardProtection == null || this.worldGuardProtection.canPlace(placement))
                                 && !this.isHazard(placement)
                                 && !this.entityOverlapsBlock(placement, null)) {
                                 placement.setType(material, false);
                                 this.consumeBuildingBlock(material);
                              }
                           }
                        }
                     },
                     5L
                  );
            }
         }
      }
   }

   private boolean selectBuildingBlock(Material material) {
      ItemStack hand = this.plugin.getBotItem(this.botKey, "hand");
      if (hand.getType() == material) {
         return true;
      } else {
         if (!hand.getType().isAir()) {
            ItemStack held = hand.clone();
            this.storeItem(held);
            if (!held.getType().isAir() && held.getAmount() > 0) {
               return false;
            }
         }

         int available = this.plugin.getBotBuildingBlocks(this.botKey).stream().filter(item -> item.getType() == material).mapToInt(ItemStack::getAmount).sum();
         if (available <= 0) {
            return false;
         } else {
            this.plugin.setBotItem(this.botKey, "hand", new ItemStack(material, Math.min(64, available)));
            this.applyEquipment();
            return true;
         }
      }
   }

   private boolean entityOverlapsBlock(Block block, Entity ignored) {
      BoundingBox box = block.getBoundingBox();
      return block.getWorld()
         .getNearbyEntities(block.getLocation(), 1.0, 2.0, 1.0)
         .stream()
         .filter(entity -> entity != ignored && entity.isValid())
         .anyMatch(entity -> box.overlaps(entity.getBoundingBox()));
   }

   private boolean tryMineBlockingBlock(Location current, Location target) {
      if (this.core != null
         && this.core.isValid()
         && this.core.isOnGround()
         && this.miningTask == null
         && this.plugin.getConfig().getBoolean("bot.mining.enabled", true)) {
         Vector direction = target.toVector().subtract(current.toVector()).setY(0.0).normalize();
         if (direction.lengthSquared() == 0.0) {
            return false;
         } else {
            Location probe = current.clone().add(direction.multiply(0.65));
            Block feet = probe.getBlock();
            Block head = feet.getRelative(0, 1, 0);
            Block obstacle = !feet.isPassable() ? feet : (!head.isPassable() ? head : null);
            if (obstacle != null && this.canMine(obstacle)) {
               BotAgent.MiningGoal nextGoal = BotAgent.MiningGoal.from(this.targetId, this.targetDropId, target);
               if (!nextGoal.equals(this.miningGoal)) {
                  this.miningGoal = nextGoal;
                  this.minedBlocksForGoal = 0;
                  this.miningLimitWarned = false;
               }

               int limit = Math.max(1, this.plugin.getConfig().getInt("bot.mining.max-blocks-per-task", 128));
               if (!BotMiningRules.withinTaskLimit(this.minedBlocksForGoal, limit)) {
                  if (!this.miningLimitWarned) {
                     this.miningLimitWarned = true;
                     this.plugin.getLogger().warning("Bot " + this.botName + " osiągnął limit kopania " + limit + " bloków dla bieżącego celu.");
                  }

                  return false;
               } else {
                  ItemStack tool = this.bestMiningTool(obstacle);
                  if (tool != null && !obstacle.getDrops(tool).isEmpty() && (this.worldGuardProtection == null || this.worldGuardProtection.canBreak(obstacle))
                     )
                   {
                     this.startMining(obstacle, tool);
                     return true;
                  } else {
                     return false;
                  }
               }
            } else {
               return false;
            }
         }
      } else {
         return false;
      }
   }

   private boolean tryMineEnclosedTarget(Player target, Location current) {
      if (target.getGameMode() != GameMode.CREATIVE
         && target.getGameMode() != GameMode.SPECTATOR
         && !this.plugin.getProtection().isProtected(target)
         && this.mechanic("attack-players", false)
         && !TacticalBotBrain.forbidsPlayerCombat(this.plugin.getBotAiInstruction(this.botKey))
         && target.getWorld() == current.getWorld()
         && !(target.getLocation().distanceSquared(current) > 20.25)
         && this.miningTask == null
         && this.plugin.getConfig().getBoolean("bot.mining.enabled", true)) {
         Block feet = target.getLocation().getBlock();
         Block head = feet.getRelative(0, 1, 0);
         int[][] directions = new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

         for (int[] direction : directions) {
            if (feet.getRelative(direction[0], 0, direction[1]).isPassable() && head.getRelative(direction[0], 0, direction[1]).isPassable()) {
               return false;
            }
         }

         Block selected = null;
         double selectedDistance = Double.MAX_VALUE;

         for (int[] directionx : directions) {
            for (Block candidate : List.of(feet.getRelative(directionx[0], 0, directionx[1]), head.getRelative(directionx[0], 0, directionx[1]))) {
               if (this.canMine(candidate) && (this.worldGuardProtection == null || this.worldGuardProtection.canBreak(candidate))) {
                  ItemStack candidateTool = this.bestMiningTool(candidate);
                  if (candidateTool != null && !candidate.getDrops(candidateTool).isEmpty()) {
                     Location center = candidate.getLocation().add(0.5, 0.5, 0.5);
                     double distance = Math.sqrt(center.distanceSquared(current));
                     if (!(distance > 4.5) && !(distance >= selectedDistance)) {
                        Vector toBlock = center.toVector().subtract(current.clone().add(0.0, 1.55, 0.0).toVector());
                        if (current.getWorld()
                              .rayTraceBlocks(
                                 current.clone().add(0.0, 1.55, 0.0),
                                 toBlock.clone().normalize(),
                                 Math.max(0.0, toBlock.length() - 0.3),
                                 FluidCollisionMode.NEVER,
                                 true
                              )
                           == null) {
                           selected = candidate;
                           selectedDistance = distance;
                        }
                     }
                  }
               }
            }
         }

         if (selected == null) {
            return false;
         } else {
            ItemStack tool = this.bestMiningTool(selected);
            if (tool == null) {
               return false;
            } else {
               this.startMining(selected, tool);
               return this.miningTask != null;
            }
         }
      } else {
         return false;
      }
   }

   private boolean canMine(Block block) {
      return block.getType().isSolid()
         && !block.isLiquid()
         && !this.isHazard(block)
         && !(block.getState() instanceof TileState)
         && block.getWorld().getWorldBorder().isInside(block.getLocation())
         && (
            Tag.MINEABLE_PICKAXE.isTagged(block.getType())
               || Tag.MINEABLE_AXE.isTagged(block.getType())
               || Tag.MINEABLE_SHOVEL.isTagged(block.getType())
               || Tag.MINEABLE_HOE.isTagged(block.getType())
         );
   }

   private ItemStack bestMiningTool(Block block) {
      ItemStack best = null;
      int bestScore = -1;
      ItemStack hand = this.plugin.getBotItem(this.botKey, "hand");
      if (this.isUsableMiningTool(block, hand)) {
         best = hand;
         bestScore = this.miningToolScore(hand);
      }

      for (ItemStack item : this.plugin.getBotStoredItems(this.botKey)) {
         if (this.isUsableMiningTool(block, item)) {
            int score = this.miningToolScore(item);
            if (score > bestScore) {
               best = item;
               bestScore = score;
            }
         }
      }

      return best == null ? null : best.clone();
   }

   private boolean isUsableMiningTool(Block block, ItemStack tool) {
      return tool != null
         && !tool.getType().isAir()
         && BotMiningRules.usesCorrectTool(block.getType(), tool.getType())
         && !block.getDrops(tool).isEmpty()
         && !(
            tool.getItemMeta() instanceof Damageable damageable
               && tool.getType().getMaxDurability() > 0
               && damageable.getDamage() >= tool.getType().getMaxDurability()
         );
   }

   private int miningToolScore(ItemStack tool) {
      return BotMiningRules.toolTier(tool.getType()) * 100 + tool.getEnchantmentLevel(Enchantment.EFFICIENCY);
   }

   private void startMining(Block block, ItemStack selectedTool) {
      ItemStack hand = this.plugin.getBotItem(this.botKey, "hand");
      this.miningToolWasInHand = hand.isSimilar(selectedTool);
      this.miningPreviousHand = null;
      this.miningStoredIndex = -1;
      if (!this.miningToolWasInHand) {
         List<ItemStack> stored = new ArrayList<>(this.plugin.getBotStoredItems(this.botKey));

         for (int index = 0; index < stored.size(); index++) {
            if (stored.get(index).isSimilar(selectedTool)) {
               this.miningStoredIndex = index;
               this.miningPreviousHand = hand;
               if (hand.getType().isAir()) {
                  stored.remove(index);
               } else {
                  stored.set(index, hand);
               }

               this.plugin.setBotStoredItems(this.botKey, stored);
               this.plugin.setBotItem(this.botKey, "hand", selectedTool);
               this.applyEquipment();
               break;
            }
         }

         if (this.miningStoredIndex < 0) {
            return;
         }
      }

      this.setCrouching(false);
      this.faceBlock(block.getLocation());
      this.stopHorizontalMovement();
      ItemStack heldTool = this.plugin.getBotItem(this.botKey, "hand");
      boolean correctTool = BotMiningRules.usesCorrectTool(block.getType(), heldTool.getType());
      long duration = this.miningDurationTicks(block, heldTool, correctTool);
      this.miningTask = Bukkit.getScheduler().runTaskLater(this.plugin, () -> this.finishMining(block), duration);
   }

   private long miningDurationTicks(Block block, ItemStack tool, boolean correctTool) {
      double hardness = block.getType().getHardness();
      double speed = correctTool ? this.toolMiningSpeed(tool.getType()) : 1.0;
      if (this.core != null) {
         PotionEffect haste = this.core.getPotionEffect(PotionEffectType.HASTE);
         if (haste != null) {
            speed *= 1.0 + 0.2 * (haste.getAmplifier() + 1);
         }
      }

      double multiplier = 1.0;
      if (this.core != null && this.core.isInWater() && this.plugin.getBotItem(this.botKey, "helmet").getEnchantmentLevel(Enchantment.AQUA_AFFINITY) == 0) {
         multiplier *= 5.0;
      }

      if (this.core != null && !this.core.isOnGround()) {
         multiplier *= 5.0;
      }

      long baseDuration = vanillaMiningDurationTicks(hardness, speed, tool.getEnchantmentLevel(Enchantment.EFFICIENCY), correctTool);
      return (long)Math.ceil(baseDuration * multiplier);
   }

   static long vanillaMiningDurationTicks(double hardness, double toolSpeed, int efficiency, boolean correctTool) {
      if (hardness <= 0.0) {
         return 1L;
      } else {
         double speed = correctTool ? toolSpeed : 1.0;
         if (correctTool && speed > 1.0 && efficiency > 0) {
            speed += (double)efficiency * efficiency + 1.0;
         }

         return Math.max(1L, (long)Math.ceil(hardness * (correctTool ? 30.0 : 100.0) / Math.max(0.01, speed)));
      }
   }

   private double toolMiningSpeed(Material tool) {
      String name = tool.name();
      if (name.startsWith("GOLDEN_")) {
         return 12.0;
      } else if (name.startsWith("NETHERITE_")) {
         return 9.0;
      } else if (name.startsWith("DIAMOND_")) {
         return 8.0;
      } else if (name.startsWith("IRON_")) {
         return 6.0;
      } else if (name.startsWith("COPPER_")) {
         return 5.0;
      } else if (name.startsWith("STONE_")) {
         return 4.0;
      } else {
         return name.startsWith("WOODEN_") ? 2.0 : 1.0;
      }
   }

   private void finishMining(Block block) {
      this.miningTask = null;
      ItemStack tool = this.plugin.getBotItem(this.botKey, "hand");
      boolean broken = this.core != null
         && this.core.isValid()
         && this.canMine(block)
         && (this.worldGuardProtection == null || this.worldGuardProtection.canBreak(block))
         && !block.getDrops(tool).isEmpty()
         && block.breakNaturally(tool);
      if (broken) {
         this.damageMiningTool(tool);
         this.plugin.setBotItem(this.botKey, "hand", this.isBrokenMiningTool(tool) ? null : tool);
         this.minedBlocksForGoal++;
         this.cachedPathStep = null;
         this.cachedPathTarget = null;
         this.forcePathfindingUntil = this.ticks + 100L;
         this.nextPathSearchTick = this.ticks;
      }

      this.restoreMiningInventory();
   }

   private boolean isBrokenMiningTool(ItemStack tool) {
      return tool.getType().getMaxDurability() > 0
         && tool.getItemMeta() instanceof Damageable damageable
         && damageable.getDamage() >= tool.getType().getMaxDurability();
   }

   private void damageMiningTool(ItemStack tool) {
      if (tool.getItemMeta() instanceof Damageable damageable && tool.getType().getMaxDurability() > 0 && !tool.getItemMeta().isUnbreakable()) {
         int unbreaking = tool.getEnchantmentLevel(Enchantment.UNBREAKING);
         if (unbreaking <= 0 || this.movementRandom.nextInt(unbreaking + 1) == 0) {
            damageable.setDamage(damageable.getDamage() + 1);
            if (!tool.setItemMeta(damageable)) {
               this.plugin.getLogger().warning("Nie udało się zapisać zużycia narzędzia bota: " + tool.getType());
            }
         }
      }
   }

   private void cancelMining() {
      this.cancelMining(true);
   }

   private void cancelMining(boolean refreshGear) {
      if (this.miningTask != null) {
         this.miningTask.cancel();
         this.miningTask = null;
      }

      this.restoreMiningInventory(refreshGear);
   }

   private void restoreMiningInventory() {
      this.restoreMiningInventory(true);
   }

   private void restoreMiningInventory(boolean refreshGear) {
      if (!this.miningToolWasInHand) {
         ItemStack tool = this.plugin.getBotItem(this.botKey, "hand");
         List<ItemStack> stored = new ArrayList<>(this.plugin.getBotStoredItems(this.botKey));
         if (this.miningStoredIndex >= 0) {
            if (tool.getType().isAir()) {
               if (this.miningPreviousHand != null && !this.miningPreviousHand.getType().isAir() && this.miningStoredIndex < stored.size()) {
                  stored.remove(this.miningStoredIndex);
               }
            } else if (this.miningPreviousHand != null && !this.miningPreviousHand.getType().isAir() && this.miningStoredIndex < stored.size()) {
               stored.set(this.miningStoredIndex, tool);
            } else {
               stored.add(Math.min(this.miningStoredIndex, stored.size()), tool);
            }

            this.plugin.setBotStoredItems(this.botKey, stored);
         }

         if (this.miningPreviousHand != null) {
            this.plugin.setBotItem(this.botKey, "hand", this.miningPreviousHand);
         }
      }

      boolean wasMining = this.miningToolWasInHand || this.miningPreviousHand != null;
      this.miningToolWasInHand = false;
      this.miningPreviousHand = null;
      this.miningStoredIndex = -1;
      if (wasMining && refreshGear) {
         this.applyEquipment();
         this.scheduleGearRefresh();
      }
   }

   private void consumeBuildingBlock(Material material) {
      List<ItemStack> blocks = new ArrayList<>(this.plugin.getBotBuildingBlocks(this.botKey));
      boolean consumedFromBuildingInventory = false;

      for (int index = 0; index < blocks.size(); index++) {
         ItemStack stack = blocks.get(index);
         if (stack.getType() == material) {
            consumeStack(blocks, index);
            consumedFromBuildingInventory = true;
            break;
         }
      }

      if (!consumedFromBuildingInventory) {
         ItemStack hand = this.plugin.getBotItem(this.botKey, "hand");
         if (hand.getType() == material) {
            List<ItemStack> heldItems = new ArrayList<>(List.of(hand));
            consumeStack(heldItems, 0);
            this.plugin.setBotItem(this.botKey, "hand", heldItems.isEmpty() ? null : heldItems.getFirst());
            this.applyEquipment();
            this.scheduleGearRefresh();
         }
      } else {
         this.plugin.setBotBuildingBlocks(this.botKey, blocks);
         int remaining = blocks.stream().filter(item -> item.getType() == material).mapToInt(ItemStack::getAmount).sum();
         if (remaining == 0) {
            this.plugin.setBotItem(this.botKey, "hand", null);
            this.scheduleGearRefresh();
         } else {
            this.plugin.setBotItem(this.botKey, "hand", new ItemStack(material, Math.min(64, remaining)));
            this.applyEquipment();
         }
      }
   }

   private boolean collectNearbyDrops(Location location) {
      Item dropped = this.targetDropId == null ? null : (location.getWorld().getEntity(this.targetDropId) instanceof Item item ? item : null);
      double pickupRange = Math.max(1.0, this.plugin.getConfig().getDouble("bot.pickup-range", 4.0));
      if (dropped == null
         || !dropped.isValid()
         || !this.isWorthPickingUp(dropped.getItemStack())
         || dropped.getLocation().distanceSquared(location) > pickupRange * pickupRange) {
         dropped = location.getWorld()
            .getNearbyEntities(location, pickupRange, pickupRange, pickupRange)
            .stream()
            .filter(Item.class::isInstance)
            .map(Item.class::cast)
            .filter(itemx -> itemx.isValid())
            .filter(itemx -> this.isWorthPickingUp(itemx.getItemStack()))
            .filter(itemx -> itemx.getLocation().distanceSquared(location) <= pickupRange * pickupRange)
            .min(Comparator.comparingDouble(itemx -> itemx.getLocation().distanceSquared(location)))
            .orElse(null);
         this.targetDropId = dropped == null ? null : dropped.getUniqueId();
         this.dropPickupAt = 0L;
      }

      if (dropped == null) {
         return false;
      } else {
         double distanceSquared = dropped.getLocation().distanceSquared(location);
         if (distanceSquared > 2.5600000000000005) {
            this.dropPickupAt = 0L;
            this.faceBlock(dropped.getLocation());
            this.stepTowards(dropped.getLocation(), false);
            return true;
         } else {
            if (this.dropPickupAt == 0L) {
               this.dropPickupAt = System.currentTimeMillis() + Math.max(0L, this.plugin.getConfig().getLong("bot.pickup-delay-millis", 500L));
            }

            if (System.currentTimeMillis() < this.dropPickupAt) {
               return true;
            } else {
               for (Item nearbyDrop : location.getWorld()
                  .getNearbyEntities(location, 1.6, 1.6, 1.6)
                  .stream()
                  .filter(Item.class::isInstance)
                  .map(Item.class::cast)
                  .filter(itemx -> itemx.isValid())
                  .toList()) {
                  this.collectDrop(nearbyDrop);
               }

               this.targetDropId = null;
               this.dropPickupAt = 0L;
               return true;
            }
         }
      }
   }

   private void collectDrop(Item dropped) {
      ItemStack stack = dropped.getItemStack().clone();
      if (this.pickup(stack)) {
         if (stack.getAmount() > 0 && !stack.getType().isAir()) {
            dropped.setItemStack(stack);
         } else {
            dropped.remove();
         }
      }
   }

   private boolean pickup(ItemStack item) {
      if (item.getType().isAir()) {
         return false;
      } else if (item.getType().isBlock() && item.getType().isSolid()) {
         List<ItemStack> blocks = new ArrayList<>(this.plugin.getBotBuildingBlocks(this.botKey));
         int matchingRoom = blocks.stream().filter(stack -> stack.isSimilar(item)).mapToInt(stack -> stack.getMaxStackSize() - stack.getAmount()).sum();
         int emptySlots = Math.max(0, 36 - blocks.size());
         int capacity = matchingRoom + emptySlots * item.getMaxStackSize();
         if (capacity == 0) {
            return false;
         } else {
            int accepted = Math.min(capacity, item.getAmount());
            int remaining = accepted;

            for (ItemStack stack : blocks) {
               if (stack.isSimilar(item) && stack.getAmount() < stack.getMaxStackSize()) {
                  int moved = Math.min(remaining, stack.getMaxStackSize() - stack.getAmount());
                  stack.setAmount(stack.getAmount() + moved);
                  remaining -= moved;
                  if (remaining == 0) {
                     break;
                  }
               }
            }

            while (remaining > 0) {
               int moved = Math.min(remaining, item.getMaxStackSize());
               ItemStack added = item.clone();
               added.setAmount(moved);
               blocks.add(added);
               remaining -= moved;
            }

            item.setAmount(item.getAmount() - accepted);
            this.plugin.setBotBuildingBlocks(this.botKey, blocks);
            return true;
         }
      } else {
         int before = item.getAmount();
         this.storeItem(item);
         if (item.getAmount() != before) {
            this.scheduleGearRefresh();
            return true;
         } else {
            return false;
         }
      }
   }

   private void storeItem(ItemStack item) {
      List<ItemStack> stored = new ArrayList<>(this.plugin.getBotStoredItems(this.botKey));

      for (ItemStack existing : stored) {
         if (existing.isSimilar(item) && existing.getAmount() < existing.getMaxStackSize()) {
            int moved = Math.min(item.getAmount(), existing.getMaxStackSize() - existing.getAmount());
            existing.setAmount(existing.getAmount() + moved);
            item.setAmount(item.getAmount() - moved);
            if (item.getAmount() <= 0) {
               break;
            }
         }
      }

      while (item.getAmount() > 0) {
         if (stored.size() >= 36) {
            if (!this.mechanic("drop-weak-items-when-full", true)) {
               break;
            }

            int weakest = -1;

            for (int index = 0; index < stored.size(); index++) {
               if (weakest < 0 || this.itemQuality(stored.get(index)) < this.itemQuality(stored.get(weakest))) {
                  weakest = index;
               }
            }

            if (weakest < 0 || this.itemQuality(stored.get(weakest)) >= this.itemQuality(item)) {
               break;
            }

            ItemStack removed = stored.remove(weakest);
            Location location = this.botLocation();
            if (location != null) {
               location.getWorld().dropItemNaturally(location, removed);
            }
         }

         int moved = Math.min(item.getAmount(), item.getMaxStackSize());
         ItemStack added = item.clone();
         added.setAmount(moved);
         stored.add(added);
         item.setAmount(item.getAmount() - moved);
      }

      this.plugin.setBotStoredItems(this.botKey, stored);
   }

   private int itemQuality(ItemStack item) {
      int armor = this.armorScore(item);
      int weapon = this.weaponScore(item);
      if (armor > 0) {
         return 500 + armor;
      } else if (weapon > 0) {
         return 400 + weapon;
      } else if (item.getType() == Material.TOTEM_OF_UNDYING) {
         return 900;
      } else if (item.getType() == Material.SHIELD) {
         return 350;
      } else if (item.getType().isBlock()) {
         return item.getType().name().contains("PLANKS") ? 15 : 10;
      } else {
         return item.getType().isEdible() ? 80 : 30;
      }
   }

   private void scheduleGearRefresh() {
      if (this.gearTask != null) {
         this.gearTask.cancel();
      }

      long delay = Math.max(1L, this.plugin.getConfig().getLong("bot.armor-equip-delay-ticks", 20L));
      this.gearTask = Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
         this.gearTask = null;
         this.equipBestGear();
      }, delay);
   }

   private void equipBestGear() {
      if (this.mechanic("equip-armor", true)) {
         for (String slot : List.of("helmet", "chestplate", "leggings", "boots")) {
            int armorType = List.of("helmet", "chestplate", "leggings", "boots").indexOf(slot);
            this.equipBest(slot, item -> this.armorSlot(item.getType()) == armorType ? this.armorScore(item) : 0);
         }
      }

      if (this.mechanic("equip-weapons", true)) {
         this.equipBest("hand", this::weaponScore);
         if (this.mechanic("use-totem", true)) {
            this.equipBest("offhand", this::offhandScore);
         }
      }

      this.applyEquipment();
   }

   private void equipBest(String slot, ToIntFunction<ItemStack> score) {
      List<ItemStack> stored = new ArrayList<>(this.plugin.getBotStoredItems(this.botKey));
      ItemStack current = this.plugin.getBotItem(this.botKey, slot);
      int bestIndex = -1;

      for (int index = 0; index < stored.size(); index++) {
         if (score.applyAsInt(stored.get(index)) > (bestIndex < 0 ? score.applyAsInt(current) : score.applyAsInt(stored.get(bestIndex)))) {
            bestIndex = index;
         }
      }

      if (bestIndex >= 0) {
         if (List.of("helmet", "chestplate", "leggings", "boots").contains(slot)) {
            this.equipPauseUntil = System.currentTimeMillis() + Math.max(100L, this.plugin.getConfig().getLong("bot.equipment-pause-millis", 650L));
            if (this.core != null) {
               this.core.setVelocity(new Vector());
            }
         }

         ItemStack selected = stored.remove(bestIndex);
         if (!current.getType().isAir()) {
            stored.add(current);
         }

         this.plugin.setBotStoredItems(this.botKey, stored);
         this.plugin.setBotItem(this.botKey, slot, selected);
      }
   }

   private int offhandScore(ItemStack item) {
      if (item.getType() == Material.TOTEM_OF_UNDYING) {
         return 10000;
      } else {
         return item.getType() == Material.SHIELD ? 500 : 0;
      }
   }

   private boolean consumeTotem() {
      ItemStack offhand = this.plugin.getBotItem(this.botKey, "offhand");
      if (offhand.getType() == Material.TOTEM_OF_UNDYING) {
         this.plugin.setBotItem(this.botKey, "offhand", offhand.getAmount() > 1 ? this.decrement(offhand) : null);
         this.scheduleGearRefresh();
         return true;
      } else {
         List<ItemStack> stored = new ArrayList<>(this.plugin.getBotStoredItems(this.botKey));

         for (int index = 0; index < stored.size(); index++) {
            ItemStack item = stored.get(index);
            if (item.getType() == Material.TOTEM_OF_UNDYING) {
               if (item.getAmount() > 1) {
                  item.setAmount(item.getAmount() - 1);
               } else {
                  stored.remove(index);
               }

               this.plugin.setBotStoredItems(this.botKey, stored);
               this.scheduleGearRefresh();
               return true;
            }
         }

         return false;
      }
   }

   private ItemStack decrement(ItemStack item) {
      ItemStack remaining = item.clone();
      remaining.setAmount(remaining.getAmount() - 1);
      return remaining;
   }

   private void damageArmor() {
      Map<String, ItemStack> damagedItems = new HashMap<>();

      for (String slot : List.of("helmet", "chestplate", "leggings", "boots")) {
         ItemStack item = this.plugin.getBotItem(this.botKey, slot);
         if (!item.getType().isAir() && item.getItemMeta() instanceof Damageable damageable) {
            int damage = damageable.getDamage() + 1;
            if (damage >= item.getType().getMaxDurability()) {
               damagedItems.put(slot, null);
            } else {
               damageable.setDamage(damage);
               if (!item.setItemMeta(damageable)) {
                  this.plugin.getLogger().warning("Nie udało się zapisać zużycia przedmiotu bota: " + item.getType());
                  continue;
               }

               damagedItems.put(slot, item);
            }

            this.scheduleGearRefresh();
         }
      }

      if (!damagedItems.isEmpty()) {
         this.plugin.setBotItems(this.botKey, damagedItems);
      }
   }

   private void knockBackFrom(Entity attacker, double incomingDamage) {
      Location location = this.botLocation();
      if (location != null) {
         Vector direction = location.toVector().subtract(attacker.getLocation().toVector()).setY(0.0).normalize();
         if (!(direction.lengthSquared() <= 0.0) && this.core != null) {
            double resistance = this.knockbackResistance();
            double enchantment = attacker instanceof Player player ? player.getInventory().getItemInMainHand().getEnchantmentLevel(Enchantment.KNOCKBACK) : 0.0;
            double strength = Math.max(0.05, 0.4 + 0.08 * enchantment + Math.min(0.2, incomingDamage * 0.01));
            this.core
               .setVelocity(
                  this.core
                     .getVelocity()
                     .multiply(0.5)
                     .add(direction.multiply(strength * (1.0 - resistance)))
                     .setY(Math.max(this.core.getVelocity().getY(), 0.32 * (1.0 - resistance)))
               );
            this.knockbackUntil = this.ticks + 12L;
         }
      }
   }

   private void applyEquipment() {
      if (this.npc != null) {
         this.fancyNpcs.setEquipment(this.npc, EQUIPMENT_SLOTS, this.equipment());
      }
   }

   void refreshEquipment() {
      this.updateHealthDisplay();
   }

   private void applyName(String name) {
      this.botName = name;
   }

   private void updateHealthDisplay() {
      if (this.npc != null) {
         this.fancyNpcs.updateState(this.npc, this.botName, this.health, this.maxHealth(), EQUIPMENT_SLOTS, this.equipment());
      }
   }

   private Map<String, ItemStack> equipment() {
      Map<String, ItemStack> equipment = new HashMap<>();

      for (String slot : EQUIPMENT_SLOTS) {
         equipment.put(slot, this.plugin.getBotItem(this.botKey, slot));
      }

      return equipment;
   }

   private void acquireTarget(Location location) {
      double range = this.targetRange();
      LivingEntity closest = location.getWorld()
         .getNearbyEntities(location, range, Math.min(16.0, range), range)
         .stream()
         .filter(LivingEntity.class::isInstance)
         .map(LivingEntity.class::cast)
         .filter(entity -> this.core == null || !entity.getUniqueId().equals(this.core.getUniqueId()))
         .filter(entity -> entity.isValid() && !entity.isDead())
         .filter(
            entity -> entity instanceof Player player
               ? !TacticalBotBrain.forbidsPlayerCombat(this.plugin.getBotAiInstruction(this.botKey))
                  && (this.mechanic("attack-players", false) || this.mechanic("follow-players", true))
                  && !this.isProtectedPlayer(player)
               : entity instanceof Monster && this.mechanic("attack-mobs", true)
         )
         .min(Comparator.comparingDouble(entity -> entity.getLocation().distanceSquared(location)))
         .orElse(null);
      if (closest != null) {
         this.targetId = closest.getUniqueId();
      }
   }

   private double targetRange() {
      return Math.max(13.0, this.plugin.getConfig().getDouble("bot.target-range", 20.0));
   }

   private boolean isManhuntTarget(Entity entity) {
      return this.manhuntTargetId != null && entity.getUniqueId().equals(this.manhuntTargetId);
   }

   private boolean canAttack(LivingEntity target) {
      if (!this.hasLineOfSight(target)) {
         return false;
      } else {
         return target instanceof Player player
            ? !TacticalBotBrain.forbidsPlayerCombat(this.plugin.getBotAiInstruction(this.botKey))
               && this.mechanic("attack-players", false)
               && !this.isProtectedPlayer(player)
               && !this.plugin.getProtection().isProtected(player)
            : target instanceof Monster && this.mechanic("attack-mobs", true);
      }
   }

   private void wander(Location location) {
      if (this.ticks >= this.nextWanderTick
         || this.wanderTarget == null
         || this.wanderTarget.getWorld() != location.getWorld()
         || this.wanderTarget.distanceSquared(location) < 1.5) {
         this.nextWanderTick = this.ticks + 40L + this.wanderRandom.nextLong(60L);
         if (this.wanderRandom.nextDouble() > 0.8) {
            this.wanderTarget = null;
            return;
         }

         double angle = this.wanderRandom.nextDouble() * Math.PI * 2.0;
         double distance = 3.0 + this.wanderRandom.nextDouble(8.0);
         Location candidate = location.clone().add(Math.cos(angle) * distance, 0.0, Math.sin(angle) * distance);

         for (int y = 2; y >= -3; y--) {
            Location floor = candidate.clone().add(0.0, y, 0.0);
            if (floor.getBlock().isPassable()
               && floor.clone().add(0.0, 1.0, 0.0).getBlock().isPassable()
               && floor.clone().add(0.0, -1.0, 0.0).getBlock().getType().isSolid()) {
               this.wanderTarget = floor;
               break;
            }
         }
      }

      if (this.wanderTarget != null) {
         this.stepTowards(this.wanderTarget, false);
      }
   }

   private void fleeFrom(Location threat) {
      Location current = this.botLocation();
      if (current != null && current.getWorld() == threat.getWorld()) {
         Vector direction = current.toVector().subtract(threat.toVector()).setY(0.0).normalize();
         if (direction.lengthSquared() != 0.0) {
            this.faceBlock(threat);
            Location escape = current.clone().add(direction.multiply(6.0));
            this.stepTowards(escape, true);
            if (this.core != null && this.core.isOnGround()) {
               this.core.setVelocity(this.core.getVelocity().setY(0.42));
            }
         }
      }
   }

   private boolean tryBlockWithShield(LivingEntity threat) {
      Location current = this.botLocation();
      if (current != null && !(threat.getLocation().distanceSquared(current) > 7.839999999999999) && !this.hasEscapeRoute(threat.getLocation())) {
         ItemStack offhand = this.plugin.getBotItem(this.botKey, "offhand");
         if (offhand.getType() != Material.SHIELD) {
            List<ItemStack> stored = new ArrayList<>(this.plugin.getBotStoredItems(this.botKey));
            int shieldIndex = -1;

            for (int index = 0; index < stored.size(); index++) {
               if (stored.get(index).getType() == Material.SHIELD) {
                  shieldIndex = index;
                  break;
               }
            }

            if (shieldIndex < 0) {
               return false;
            }

            ItemStack shield = stored.remove(shieldIndex);
            if (!offhand.getType().isAir()) {
               stored.add(offhand);
            }

            this.plugin.setBotStoredItems(this.botKey, stored);
            this.plugin.setBotItem(this.botKey, "offhand", shield);
            this.applyEquipment();
         }

         this.faceBlock(threat.getEyeLocation());
         this.shieldBlockingUntil = this.ticks + 40L;
         if (this.core != null) {
            this.core.setVelocity(new Vector());
         }

         return true;
      } else {
         return false;
      }
   }

   private boolean hasEscapeRoute(Location threat) {
      Location current = this.botLocation();
      if (current == null) {
         return false;
      } else {
         Vector away = current.toVector().subtract(threat.toVector()).setY(0.0).normalize();
         if (away.lengthSquared() == 0.0) {
            return false;
         } else {
            Location candidate = current.clone().add(away);
            return candidate.getBlock().isPassable() && candidate.clone().add(0.0, 1.0, 0.0).getBlock().isPassable();
         }
      }
   }

   private boolean isShieldingFrom(Entity attacker) {
      if (this.ticks < this.shieldBlockingUntil && this.plugin.getBotItem(this.botKey, "offhand").getType() == Material.SHIELD && !(this.health > 2.0)) {
         Location current = this.botLocation();
         if (current == null) {
            return false;
         } else {
            Vector towardsAttacker = attacker.getLocation().toVector().subtract(current.toVector()).setY(0.0).normalize();
            Vector facing = new Vector(-Math.sin(Math.toRadians(current.getYaw())), 0.0, Math.cos(Math.toRadians(current.getYaw())));
            return facing.dot(towardsAttacker) >= 0.5;
         }
      } else {
         return false;
      }
   }

   private boolean eatFood() {
      if (!this.eating && this.core != null && this.core.isValid()) {
         List<ItemStack> stored = new ArrayList<>(this.plugin.getBotStoredItems(this.botKey));
         int bestIndex = -1;
         int bestScore = 0;

         for (int index = 0; index < stored.size(); index++) {
            ItemStack item = stored.get(index);
            int score = this.foodScore(item.getType());
            if (score > bestScore) {
               bestIndex = index;
               bestScore = score;
            }
         }

         if (bestIndex < 0) {
            return false;
         } else {
            ItemStack food = stored.get(bestIndex);
            Material material = food.getType();
            this.eating = true;
            this.eatingMaterial = material;
            this.eatingPreviousHand = this.plugin.getBotItem(this.botKey, "hand");
            this.eatingFinishTick = this.ticks + foodEatingDurationTicks(material);
            this.nextEatingSoundTick = this.ticks + 4L;
            this.plugin.setBotItem(this.botKey, "hand", new ItemStack(material));
            this.applyEquipment();
            this.playEatingSound();
            return true;
         }
      } else {
         return false;
      }
   }

   private void finishEating() {
      Material material = this.eatingMaterial;
      if (material != null && this.core != null && this.core.isValid()) {
         this.eating = false;
         this.eatingMaterial = null;
         this.consumeFood(material);
         this.simulatedFoodLevel = Math.min(20, this.simulatedFoodLevel + this.foodValue(material));
         this.health = Math.min(this.maxHealth(), this.health + (material != Material.GOLDEN_APPLE && material != Material.ENCHANTED_GOLDEN_APPLE ? 2.0 : 4.0));
         if (material == Material.GOLDEN_APPLE || material == Material.ENCHANTED_GOLDEN_APPLE) {
            int duration = material == Material.ENCHANTED_GOLDEN_APPLE ? 2400 : 100;
            this.core.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, duration, 1));
            if (material == Material.ENCHANTED_GOLDEN_APPLE) {
               this.core.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 6000, 0));
            }
         }

         this.restoreEatingHand();
         this.syncCoreHealth();
         this.plugin.setBotHealth(this.botKey, this.health);
         this.updateHealthDisplay();
         this.scheduleGearRefresh();
      } else {
         this.cancelEating();
      }
   }

   private void consumeFood(Material material) {
      List<ItemStack> stored = new ArrayList<>(this.plugin.getBotStoredItems(this.botKey));

      for (int index = 0; index < stored.size(); index++) {
         if (stored.get(index).getType() == material) {
            consumeStack(stored, index);
            this.plugin.setBotStoredItems(this.botKey, stored);
            return;
         }
      }
   }

   private void cancelEating() {
      this.eating = false;
      this.eatingMaterial = null;
      this.restoreEatingHand();
   }

   private void restoreEatingHand() {
      if (this.eatingPreviousHand != null) {
         this.plugin.setBotItem(this.botKey, "hand", this.eatingPreviousHand);
         this.eatingPreviousHand = null;
         this.applyEquipment();
      }
   }

   private void playEatingSound() {
      Location location = this.botLocation();
      if (location != null) {
         location.getWorld().playSound(location, Sound.ENTITY_GENERIC_EAT, 0.8F, 1.0F);
      }
   }

   private void moveWhileEating(Location location) {
      if (!(
         (this.manhuntTargetId == null ? (this.targetId == null ? null : Bukkit.getEntity(this.targetId)) : Bukkit.getEntity(this.manhuntTargetId)) instanceof LivingEntity living
            && living.isValid()
            && !living.isDead()
            && living.getWorld() == location.getWorld()
            && (this.isManhuntTarget(living) || living.getLocation().distanceSquared(location) <= this.targetRange() * this.targetRange())
      )) {
         this.stopHorizontalMovement();
      } else {
         this.stepTowards(living.getLocation(), false);
      }
   }

   static long foodEatingDurationTicks(Material material) {
      return switch (material) {
         case DRIED_KELP -> 16L;
         case HONEY_BOTTLE -> 40L;
         default -> 32L;
      };
   }

   private boolean tryHealingPotion() {
      if (this.core != null && this.core.isValid() && !(this.health >= 7.0)) {
         List<ItemStack> stored = new ArrayList<>(this.plugin.getBotStoredItems(this.botKey));

         for (int index = 0; index < stored.size(); index++) {
            ItemStack item = stored.get(index);
            if (item.getType() == Material.SPLASH_POTION && item.getItemMeta() instanceof PotionMeta meta && this.isHealingPotion(meta)) {
               ItemStack potion = item.clone();
               consumeStack(stored, index);
               this.plugin.setBotStoredItems(this.botKey, stored);
               ItemStack previousHand = this.plugin.getBotItem(this.botKey, "hand");
               this.plugin.setBotItem(this.botKey, "hand", potion);
               this.applyEquipment();
               ThrownPotion thrown = (ThrownPotion)this.core.launchProjectile(ThrownPotion.class);
               thrown.setItem(potion);
               thrown.setVelocity(new Vector(0.0, -0.2, 0.0));
               this.plugin.setBotItem(this.botKey, "hand", previousHand);
               this.applyEquipment();
               this.scheduleGearRefresh();
               return true;
            }
         }

         return false;
      } else {
         return false;
      }
   }

   private boolean isHealingPotion(PotionMeta meta) {
      if (meta.getCustomEffects().stream().anyMatch(effect -> effect.getType().getKey().getKey().equals("instant_health"))) {
         return true;
      } else {
         PotionType basePotionType = meta.getBasePotionType();
         return basePotionType != null && basePotionType.name().contains("HEALING");
      }
   }

   private boolean tryCrystal(LivingEntity target) {
      if (this.mechanic("crystal-pvp", true)
         && target instanceof Player player
         && this.mechanic("attack-players", false)
         && !this.isProtectedPlayer(player)
         && !this.plugin.getProtection().isProtected(player)
         && this.crystalTask == null
         && this.core != null
         && this.core.isValid()) {
         Location current = this.botLocation();
         if (current != null
            && current.getWorld() == target.getWorld()
            && !(target.getLocation().distanceSquared(current) > 36.0)
            && !(target.getLocation().distanceSquared(current) < 6.25)
            && this.hasLineOfSight(target)) {
            Vector towardsTarget = target.getLocation().toVector().subtract(current.toVector()).setY(0.0).normalize();
            if (towardsTarget.lengthSquared() == 0.0) {
               return false;
            } else {
               Block base = target.getLocation().getBlock().getRelative(-((int)Math.round(towardsTarget.getX())), 0, -((int)Math.round(towardsTarget.getZ())));
               if (!base.isPassable()
                  || !base.getRelative(0, -1, 0).getType().isSolid()
                  || !base.getRelative(0, 1, 0).isPassable()
                  || !this.hasStoredItem(Material.END_CRYSTAL)) {
                  return false;
               } else if (!this.takeBuildingBlock(Material.OBSIDIAN)) {
                  return false;
               } else {
                  ItemStack previousHand = this.plugin.getBotItem(this.botKey, "hand");
                  this.plugin.setBotItem(this.botKey, "hand", new ItemStack(Material.OBSIDIAN));
                  this.applyEquipment();
                  this.faceBlock(base.getLocation());
                  base.setType(Material.OBSIDIAN, false);
                  long delay = Math.max(1L, this.plugin.getConfig().getLong("bot.crystal-place-delay-ticks", 12L));
                  this.crystalTask = Bukkit.getScheduler()
                     .runTaskLater(
                        this.plugin,
                        () -> {
                           this.crystalTask = null;
                           if (this.isNpcAvailable()
                              && this.core != null
                              && this.core.isValid()
                              && target.isValid()
                              && !target.isDead()
                              && !this.isProtectedPlayer(player)
                              && this.takeStoredItem(Material.END_CRYSTAL)) {
                              this.plugin.setBotItem(this.botKey, "hand", new ItemStack(Material.END_CRYSTAL));
                              this.applyEquipment();
                              Location crystalLocation = base.getLocation().add(0.5, 1.0, 0.5);
                              this.faceBlock(base.getLocation());
                              EnderCrystal crystal = (EnderCrystal)base.getWorld().spawnEntity(crystalLocation, EntityType.END_CRYSTAL);
                              crystal.setShowingBottom(false);
                              Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
                                 if (crystal.isValid()) {
                                    Location explosion = crystal.getLocation();
                                    crystal.remove();
                                    base.getWorld().createExplosion(explosion, 6.0F, false, false, this.core);
                                 }

                                 this.plugin.setBotItem(this.botKey, "hand", previousHand);
                                 this.applyEquipment();
                                 this.scheduleGearRefresh();
                              }, 1L);
                           } else {
                              this.plugin.setBotItem(this.botKey, "hand", previousHand);
                              this.applyEquipment();
                           }
                        },
                        delay
                     );
                  return true;
               }
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   private boolean tryEnderPearl(LivingEntity target, double distanceSquared) {
      if (!(
         target instanceof Player player
            && !this.isProtectedPlayer(player)
            && this.mechanic("attack-players", false)
            && this.hasLineOfSight(target)
            && !(distanceSquared < 49.0)
            && !(distanceSquared > this.targetRange() * this.targetRange())
            && this.hasStoredItem(Material.ENDER_PEARL)
            && this.core != null
            && this.core.isValid()
            && this.pearlTask == null
      )) {
         return false;
      } else if (!this.takeStoredItem(Material.ENDER_PEARL)) {
         return false;
      } else {
         ItemStack previousHand = this.plugin.getBotItem(this.botKey, "hand");
         this.plugin.setBotItem(this.botKey, "hand", new ItemStack(Material.ENDER_PEARL));
         this.applyEquipment();
         Location from = this.core.getEyeLocation();
         Vector direction = player.getEyeLocation().toVector().subtract(from.toVector()).normalize().multiply(1.5);
         EnderPearl pearl = (EnderPearl)this.core.launchProjectile(EnderPearl.class);
         pearl.setVelocity(direction);
         this.faceTarget(player);
         this.pearlTask = Bukkit.getScheduler().runTaskLater(this.plugin, () -> {
            this.pearlTask = null;
            if (this.plugin.getBotItem(this.botKey, "hand").getType() == Material.ENDER_PEARL) {
               this.plugin.setBotItem(this.botKey, "hand", previousHand);
               this.applyEquipment();
            }
         }, 2L);
         return true;
      }
   }

   private boolean tryWindCharge(LivingEntity target, double distanceSquared) {
      if (this.mechanic("use-wind-charges", true)
         && (target instanceof Player || target instanceof Monster)
         && !(
            target instanceof Player player
               && (this.isProtectedPlayer(player) || !this.mechanic("attack-players", false) || this.plugin.getProtection().isProtected(player))
         )
         && this.hasLineOfSight(target)
         && !(distanceSquared < 16.0)
         && !(distanceSquared > 144.0)
         && this.ticks >= this.nextWindChargeTick
         && this.core != null
         && this.core.isValid()) {
         ItemStack hand = this.plugin.getBotItem(this.botKey, "hand");
         if (hand.getType() == Material.WIND_CHARGE) {
            List<ItemStack> held = new ArrayList<>(List.of(hand));
            consumeStack(held, 0);
            this.plugin.setBotItem(this.botKey, "hand", held.isEmpty() ? null : held.getFirst());
            this.applyEquipment();
         } else if (!this.takeStoredItem(Material.WIND_CHARGE)) {
            return false;
         }

         WindCharge charge = (WindCharge)this.core.launchProjectile(WindCharge.class);
         Vector aim = target.getEyeLocation().toVector().subtract(this.core.getEyeLocation().toVector()).normalize();
         charge.setVelocity(aim.multiply(1.1));
         this.faceTarget(target);
         this.nextWindChargeTick = this.ticks + 40L;
         return true;
      } else {
         return false;
      }
   }

   private boolean tryWaterBucket() {
      if (this.mechanic("water-clutch", true) && this.core != null && this.core.isValid() && this.waterTask == null && !(this.core.getFallDistance() <= 3.0F)) {
         Location location = this.core.getLocation();
         Block waterBlock = location.getBlock();
         return waterBlock.isPassable() && waterBlock.getRelative(0, -1, 0).getType().isSolid() ? this.placeWaterBucket(waterBlock, true) : false;
      } else {
         return false;
      }
   }

   private boolean tryEmergencyWaterBucket(Location location) {
      if (this.mechanic("water-clutch", true) && this.core != null && this.core.isValid() && this.waterTask == null) {
         Block feet = location.getBlock();
         Block below = feet.getRelative(0, -1, 0);
         Block waterBlock = feet.getType() == Material.LAVA ? feet : (below.getType() == Material.LAVA ? below : (feet.isPassable() ? feet : null));
         return waterBlock != null && waterBlock.getType() != Material.WATER && waterBlock.getWorld().getWorldBorder().isInside(waterBlock.getLocation())
            ? this.placeWaterBucket(waterBlock, false)
            : false;
      } else {
         return false;
      }
   }

   private boolean placeWaterBucket(Block waterBlock, boolean clutch) {
      ItemStack previousHand = this.plugin.getBotItem(this.botKey, "hand");
      boolean bucketInHand = previousHand.getType() == Material.WATER_BUCKET;
      boolean infiniteBucket = this.mechanic("infinite-water-clutch", false);
      boolean bucketInInventory = !bucketInHand && this.hasStoredItem(Material.WATER_BUCKET);
      if (bucketInHand || bucketInInventory && (infiniteBucket || this.takeStoredItem(Material.WATER_BUCKET))) {
         this.plugin.setBotItem(this.botKey, "hand", new ItemStack(Material.WATER_BUCKET));
         this.applyEquipment();
         waterBlock.setType(Material.WATER, false);
         if (clutch) {
            this.core.setFallDistance(0.0F);
            this.core.setVelocity(this.core.getVelocity().setY(-0.08));
         } else {
            this.core.setFireTicks(0);
         }

         this.placedWaterBlock = waterBlock;
         this.waterPreviousHand = previousHand;
         this.waterBucketWasInHand = bucketInHand;
         this.waterIsEmergency = !clutch;
         this.waterTask = Bukkit.getScheduler().runTaskLater(this.plugin, this::finishWaterBucket, 8L);
         return true;
      } else {
         return false;
      }
   }

   private void finishWaterBucket() {
      if (this.waterTask != null) {
         this.waterTask.cancel();
         this.waterTask = null;
      }

      if (!this.waterIsEmergency && this.placedWaterBlock != null && this.placedWaterBlock.getType() == Material.WATER) {
         this.placedWaterBlock.setType(Material.AIR, false);
      }

      if (this.placedWaterBlock != null) {
         if (this.mechanic("infinite-water-clutch", false)) {
            this.plugin.setBotItem(this.botKey, "hand", this.waterPreviousHand);
         } else if (this.waterBucketWasInHand) {
            this.plugin.setBotItem(this.botKey, "hand", new ItemStack(Material.BUCKET));
         } else {
            List<ItemStack> stored = new ArrayList<>(this.plugin.getBotStoredItems(this.botKey));
            stored.add(new ItemStack(Material.BUCKET));
            this.plugin.setBotStoredItems(this.botKey, stored);
            this.plugin.setBotItem(this.botKey, "hand", this.waterPreviousHand);
         }

         this.placedWaterBlock = null;
         this.waterPreviousHand = null;
         this.waterBucketWasInHand = false;
         this.waterIsEmergency = false;
         this.applyEquipment();
      }
   }

   private boolean isNearLava(Location location) {
      Block center = location.getBlock();

      for (int x = -1; x <= 1; x++) {
         for (int y = -1; y <= 1; y++) {
            for (int z = -1; z <= 1; z++) {
               if (center.getRelative(x, y, z).getType() == Material.LAVA) {
                  return true;
               }
            }
         }
      }

      return false;
   }

   private Location findLavaEscapeTarget(Location current) {
      int[][] directions = new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};

      for (int distance = 1; distance <= 4; distance++) {
         for (int[] direction : directions) {
            for (int verticalOffset : new int[]{0, 1, -1}) {
               int x = current.getBlockX() + direction[0] * distance;
               int y = current.getBlockY() + verticalOffset;
               int z = current.getBlockZ() + direction[1] * distance;
               if (this.isWalkable(current.getWorld(), new BotAgent.PathNode(x, y, z))) {
                  return new Location(current.getWorld(), x + 0.5, y, z + 0.5, current.getYaw(), current.getPitch());
               }
            }
         }
      }

      return null;
   }

   private boolean hasStoredItem(Material material) {
      return this.plugin.getBotStoredItems(this.botKey).stream().anyMatch(item -> item.getType() == material)
         || this.plugin.getBotBuildingBlocks(this.botKey).stream().anyMatch(item -> item.getType() == material);
   }

   private boolean takeStoredItem(Material material) {
      List<ItemStack> stored = new ArrayList<>(this.plugin.getBotStoredItems(this.botKey));

      for (int index = 0; index < stored.size(); index++) {
         if (stored.get(index).getType() == material) {
            consumeStack(stored, index);
            this.plugin.setBotStoredItems(this.botKey, stored);
            return true;
         }
      }

      return false;
   }

   private boolean takeBuildingBlock(Material material) {
      List<ItemStack> blocks = new ArrayList<>(this.plugin.getBotBuildingBlocks(this.botKey));

      for (int index = 0; index < blocks.size(); index++) {
         if (blocks.get(index).getType() == material) {
            consumeStack(blocks, index);
            this.plugin.setBotBuildingBlocks(this.botKey, blocks);
            return true;
         }
      }

      return false;
   }

   static void consumeStack(List<ItemStack> items, int index) {
      if (index >= 0 && index < items.size()) {
         ItemStack stack = items.get(index);
         int remaining = remainingStackSize(stack.getAmount());
         if (remaining > 0) {
            stack.setAmount(remaining);
            items.set(index, stack);
         } else {
            items.remove(index);
         }
      }
   }

   static int remainingStackSize(int currentAmount) {
      return Math.max(0, currentAmount - 1);
   }

   private int foodScore(Material material) {
      if (!material.isEdible()) {
         return 0;
      } else {
         return switch (material) {
            case ENCHANTED_GOLDEN_APPLE -> 100;
            case GOLDEN_APPLE -> 90;
            case COOKED_BEEF, COOKED_PORKCHOP, GOLDEN_CARROT -> 70;
            case COOKED_MUTTON, COOKED_CHICKEN, COOKED_SALMON, COOKED_COD, BAKED_POTATO, PUMPKIN_PIE -> 60;
            default -> 20;
         };
      }
   }

   private int foodValue(Material material) {
      return switch (material) {
         case ENCHANTED_GOLDEN_APPLE, GOLDEN_APPLE, COOKED_BEEF, COOKED_PORKCHOP -> 8;
         case GOLDEN_CARROT, COOKED_MUTTON, COOKED_CHICKEN, COOKED_SALMON, COOKED_COD, BAKED_POTATO, PUMPKIN_PIE -> 6;
         default -> 3;
      };
   }

   private boolean isProtectedPlayer(Player player) {
      return player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR;
   }

   private void attackTarget(LivingEntity target) {
      Mob attackerCore = this.core;
      if (attackerCore != null && attackerCore.isValid()) {
         if (target instanceof Player player && (this.isProtectedPlayer(player) || this.plugin.getProtection().isProtected(player))) {
            this.targetId = null;
         } else if (this.hasLineOfSight(target)) {
            ItemStack weapon = this.plugin.getBotItem(this.botKey, "hand");
            double damage = Math.max(0.0, this.weaponDamage(weapon));
            if (weapon.getType().isAir()) {
               damage = Math.max(0.0, this.plugin.getConfig().getDouble("bot.attack-damage", 1.0));
            }

            if (damage != 0.0) {
               long attackCooldown = attackCooldownTicks(weapon.getType(), this.plugin.getConfig().getLong("bot.attack-cooldown-ticks", 0L));
               double charge = attackCharge(this.ticks - this.lastAttackTick, attackCooldown);
               damage *= attackDamageMultiplier(charge);
               boolean maceSmash = weapon.getType() == Material.MACE
                  && this.mechanic("use-mace-smash", true)
                  && charge >= 0.9
                  && !attackerCore.isOnGround()
                  && attackerCore.getVelocity().getY() < 0.0;
               if (maceSmash) {
                  double fallDistance = attackerCore.getFallDistance();
                  damage += maceSmashBonus(fallDistance) + fallDistance * weapon.getEnchantmentLevel(Enchantment.DENSITY) * 0.5;
               }

               boolean critical = !attackerCore.isOnGround()
                  && attackerCore.getFallDistance() > 0.0F
                  && attackerCore.getVelocity().getY() < 0.0
                  && charge >= 0.9
                  && !maceSmash
                  && !attackerCore.isInWater()
                  && !attackerCore.hasPotionEffect(PotionEffectType.BLINDNESS);
               attackerCore.swingMainHand();
               target.damage(critical ? damage * 1.5 : damage);
               if (critical) {
                  Location criticalLocation = target.getLocation().add(0.0, 1.0, 0.0);
                  criticalLocation.getWorld().spawnParticle(Particle.CRIT, criticalLocation, 8, 0.3, 0.4, 0.3, 0.1);
               }

               if (weapon.getEnchantmentLevel(Enchantment.FIRE_ASPECT) > 0) {
                  target.setFireTicks(Math.max(target.getFireTicks(), weapon.getEnchantmentLevel(Enchantment.FIRE_ASPECT) * 80));
               }

               Location location = this.botLocation();
               if (location != null) {
                  Vector direction = target.getLocation().toVector().subtract(location.toVector()).setY(0).normalize();
                  if (direction.lengthSquared() > 0.0) {
                     int knockback = weapon.getEnchantmentLevel(Enchantment.KNOCKBACK);
                     AttributeInstance resistanceAttribute = target.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
                     double resistance = resistanceAttribute == null ? 0.0 : resistanceAttribute.getValue();
                     double strength = knockbackStrength(knockback, resistance) * charge;
                     Vector velocity = target.getVelocity();
                     target.setVelocity(
                        new Vector(
                           velocity.getX() * 0.5 + direction.getX() * strength,
                           Math.max(velocity.getY() * 0.5, 0.1 * (strength / 0.28)),
                           velocity.getZ() * 0.5 + direction.getZ() * strength
                        )
                     );
                  }

                  location.getWorld()
                     .playSound(
                        location,
                        critical ? Sound.ENTITY_PLAYER_ATTACK_CRIT : (charge >= 0.9 ? Sound.ENTITY_PLAYER_ATTACK_STRONG : Sound.ENTITY_PLAYER_ATTACK_WEAK),
                        0.8F,
                        critical ? 1.0F : (charge >= 0.9 ? 0.9F : 1.1F)
                     );
                  this.lastAttackTick = this.ticks;
               }
            }
         }
      }
   }

   private boolean mechanic(String name, boolean defaultValue) {
      return this.plugin.getConfig().getBoolean("bot.mechanics." + name, defaultValue);
   }

   static double knockbackStrength(int enchantmentLevel, double resistance) {
      double reducedResistance = Math.max(0.0, Math.min(1.0, resistance));
      return (0.28 + 0.12 * Math.max(0, enchantmentLevel)) * (1.0 - reducedResistance);
   }

   private void faceTarget(LivingEntity target) {
      Location targetLocation = target.getEyeLocation();
      if (this.core != null && this.core.isValid()) {
         this.faceDirection(targetLocation.toVector().subtract(this.core.getLocation().toVector()));
      }
   }

   private void faceBlock(Location target) {
      if (this.core != null && this.core.isValid()) {
         this.faceDirection(target.toVector().subtract(this.core.getLocation().toVector()));
      }
   }

   private void faceDirection(Vector direction) {
      if (this.core != null && this.core.isValid() && !(direction.lengthSquared() < 1.0E-4)) {
         Location facing = this.core.getLocation().clone();
         facing.setDirection(direction);
         float yawDifference = angleDifference(this.core.getLocation().getYaw(), facing.getYaw());
         float pitchDifference = facing.getPitch() - this.core.getLocation().getPitch();
         float yaw = this.core.getLocation().getYaw() + this.clamp(yawDifference, -10.0F, 10.0F);
         float pitch = this.core.getLocation().getPitch() + this.clamp(pitchDifference, -8.0F, 8.0F);
         this.core.setRotation(yaw, pitch);
      }
   }

   private float clamp(float value, float minimum, float maximum) {
      return Math.max(minimum, Math.min(maximum, value));
   }

   LivingEntity allyTarget(Location location, boolean defending) {
      UUID allyTargetId = defending ? this.lastAttackerId : this.targetId;
      return (allyTargetId == null ? null : Bukkit.getEntity(allyTargetId)) instanceof LivingEntity living
            && living.isValid()
            && !living.isDead()
            && living.getWorld() == location.getWorld()
            && !(living.getLocation().distanceSquared(location) > 576.0)
            && this.canAttack(living)
         ? living
         : null;
   }

   private boolean hasLineOfSight(LivingEntity target) {
      Location location = this.botLocation();
      if (location != null && target.getWorld() == location.getWorld()) {
         Location eyes = location.clone().add(0.0, 1.55, 0.0);
         Vector direction = target.getEyeLocation().toVector().subtract(eyes.toVector());
         double distance = direction.length();
         return distance <= 0.01 ? true : location.getWorld().rayTraceBlocks(eyes, direction.normalize(), distance, FluidCollisionMode.NEVER, true) == null;
      } else {
         return false;
      }
   }

   private void playDamageFeedback(Location location) {
      if (location != null) {
         World world = location.getWorld();
         Location effectLocation = location.clone().add(0.0, 1.0, 0.0);
         world.playSound(location, Sound.ENTITY_PLAYER_HURT, 1.0F, 1.0F);
         world.spawnParticle(Particle.DUST, effectLocation, 14, 0.25, 0.45, 0.25, new DustOptions(Color.RED, 1.2F));
      }
   }

   private void requestAiDecision(LivingEntity target, double distanceSquared) {
      if (this.brain.isEnabled() && this.ticks >= this.nextBrainDecisionTick) {
         long interval = Math.max(40L, this.plugin.getConfig().getLong("bot.ai.decision-interval-ticks", 600L));
         boolean visible = this.hasLineOfSight(target);
         Location current = this.botLocation();
         Vector relative = target.getVelocity().clone().setY(0.0);
         double targetSpeed = relative.length();
         double radialSpeed = 0.0;
         if (current != null) {
            Vector towardsTarget = target.getLocation().toVector().subtract(current.toVector()).setY(0.0).normalize();
            radialSpeed = relative.dot(towardsTarget);
         }

         Location deathLocation = current == null ? null : this.plugin.getBotDeathLocation(this.botKey);
         String observation = "health_band="
            + this.healthBand()
            + "; target="
            + (target instanceof Player ? "player" : "hostile_mob")
            + "; distance="
            + Math.round(Math.sqrt(distanceSquared))
            + "; target_speed="
            + String.format(Locale.ROOT, "%.2f", targetSpeed)
            + "; target_escaping="
            + (radialSpeed > 0.08)
            + "; line_of_sight="
            + visible
            + "; allies="
            + this.nearbyAllyCount()
            + "; recent_damage="
            + (this.ticks - this.lastDamageTick <= 200L)
            + "; death_location_available="
            + (deathLocation != null && current != null && deathLocation.getWorld() == current.getWorld())
            + "; death_location_distance="
            + (
               deathLocation != null && current != null && deathLocation.getWorld() == current.getWorld()
                  ? Math.round(Math.sqrt(deathLocation.distanceSquared(current)))
                  : "unavailable"
            )
            + "; fallback_helper_available="
            + (current != null && this.isFallbackVillagerAvailable(current))
            + "; nearby_valuable_drops="
            + this.nearbyValuableDropSummary(current);
         this.submitAiDecision(observation, interval);
      }
   }

   private void requestIdleAiDecision(Location location) {
      if (this.brain.isEnabled() && this.ticks >= this.nextBrainDecisionTick) {
         long interval = Math.max(40L, this.plugin.getConfig().getLong("bot.ai.decision-interval-ticks", 600L));
         Location deathLocation = this.plugin.getBotDeathLocation(this.botKey);
         String observation = "situation=idle; health_band="
            + this.healthBand()
            + "; death_location_available="
            + (deathLocation != null && deathLocation.getWorld() == location.getWorld())
            + "; death_location_distance="
            + (
               deathLocation != null && deathLocation.getWorld() == location.getWorld()
                  ? Math.round(Math.sqrt(deathLocation.distanceSquared(location)))
                  : "unavailable"
            )
            + "; fallback_helper_available="
            + this.isFallbackVillagerAvailable(location)
            + "; allies="
            + this.nearbyAllyCount()
            + "; nearby_valuable_drops="
            + this.nearbyValuableDropSummary(location);
         this.submitAiDecision(observation, interval);
      }
   }

   private void submitAiDecision(String observation, long interval) {
      this.nextBrainDecisionTick = this.ticks + interval;
      this.brain.requestDecision(observation, this.plugin.getBotAiInstruction(this.botKey), decision -> {
         this.aiDecision = decision;
         this.nextBrainDecisionExpiry = this.ticks + interval;
         this.aiHoldUntilTick = decision == TacticalBotBrain.Decision.HOLD ? this.ticks + aiHoldDurationTicks(this.movementRandom.nextLong(161L)) : this.ticks;
         if (decision == TacticalBotBrain.Decision.NOTHING_INTERESTING) {
            this.spawnFallbackVillager();
         }
      }, this::handleAiFailure);
   }

   private void handleAiFailure(String ignored) {
      this.aiDecision = null;
      this.nextBrainDecisionExpiry = this.ticks;
      this.spawnFallbackVillager();
   }

   private boolean handleIdleAiDecision(Location location) {
      return switch (this.aiDecision) {
         case FOLLOW_HELPER -> this.followFallbackVillager(location);
         case FOLLOW_PLAYER -> {
            Player player = this.nearestFollowPlayer(location);
            if (player != null && player.getLocation().distanceSquared(location) > 6.25) {
               this.stepTowards(player.getLocation(), false);
            } else {
               this.stopHorizontalMovement();
            }

            yield true;
         }
         case RETURN_TO_DEATH_LOCATION -> this.returnToDeathLocation(location);
         case WANDER -> {
            this.wander(location);
            yield true;
         }
         case HOLD -> {
            if (this.ticks < this.aiHoldUntilTick) {
               this.stopHorizontalMovement();
               yield true;
            } else {
               this.aiDecision = null;
               yield false;
            }
         }
         case NOTHING_INTERESTING -> {
            this.spawnFallbackVillager();
            this.stopHorizontalMovement();
            yield true;
         }
         default -> false;
      };
   }

   private boolean followFallbackVillager(Location location) {
      if (!this.isFallbackVillagerAvailable(location)) {
         this.stopHorizontalMovement();
         return true;
      } else {
         Location helperLocation = this.fallbackVillager.getLocation();
         if (helperLocation.distanceSquared(location) > 2.25) {
            this.stepTowards(helperLocation, false);
         } else {
            this.stopHorizontalMovement();
         }

         return true;
      }
   }

   private boolean isFallbackVillagerAvailable(Location location) {
      if (this.fallbackVillager != null && this.fallbackVillager.isValid() && !this.fallbackVillager.isDead()) {
         if (this.fallbackVillager.getWorld() != location.getWorld()) {
            this.removeFallbackVillager();
            return false;
         } else {
            return true;
         }
      } else {
         this.fallbackVillager = null;
         return false;
      }
   }

   private void spawnFallbackVillager() {
      if (this.plugin.getConfig().getBoolean("bot.ai.fallback-villager.enabled", true) && this.isNpcAvailable() && this.core != null && this.core.isValid()) {
         Location origin = this.core.getLocation();
         if (!this.isFallbackVillagerAvailable(origin)) {
            World world = origin.getWorld();

            for (int attempt = 0; attempt < 32; attempt++) {
               double angle = this.movementRandom.nextDouble() * Math.PI * 2.0;
               double radius = 1.0 + this.movementRandom.nextDouble() * 4.0;
               int x = origin.getBlockX() + (int)Math.round(Math.cos(angle) * radius);
               int z = origin.getBlockZ() + (int)Math.round(Math.sin(angle) * radius);
               if (world.isChunkLoaded(x >> 4, z >> 4)) {
                  Block ground = world.getHighestBlockAt(x, z);
                  Location spawn = ground.getLocation().add(0.5, 1.0, 0.5);
                  if (!(spawn.distanceSquared(origin) > 25.0)
                     && ground.getType().isSolid()
                     && !this.isHazard(ground)
                     && spawn.getBlock().isPassable()
                     && spawn.getBlock().getRelative(0, 1, 0).isPassable()
                     && world.getWorldBorder().isInside(spawn)) {
                     this.fallbackVillager = (Villager)world.spawn(spawn, Villager.class, villager -> {
                        villager.setAI(true);
                        villager.setAware(true);
                        villager.setInvisible(true);
                        villager.customName(LoginListener.text("&f "));
                        villager.setCustomNameVisible(false);
                        villager.setSilent(true);
                        villager.setPersistent(false);
                        villager.setRemoveWhenFarAway(false);
                        villager.setCanPickupItems(false);
                        villager.setCollidable(false);
                        villager.setInvulnerable(true);
                        AttributeInstance scale = villager.getAttribute(Attribute.SCALE);
                        if (scale == null) {
                           villager.remove();
                           this.fallbackVillager = null;
                           this.plugin.getLogger().severe("Villager pomocniczy nie udostępnia atrybutu skali w używanej wersji Paper.");
                        } else {
                           scale.setBaseValue(0.001);
                           villager.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, Integer.MAX_VALUE, 1, false, false, false));
                        }
                     });
                     return;
                  }
               }
            }

            this.plugin
               .getLogger()
               .warning("[MintCore AI] Nie znaleziono bezpiecznej powierzchni dla pomocniczego villagera bota " + this.botName + " w promieniu 5 bloków.");
         }
      }
   }

   private Player nearestFollowPlayer(Location location) {
      return location.getWorld()
         .getNearbyEntities(location, this.targetRange(), 8.0, this.targetRange())
         .stream()
         .filter(Player.class::isInstance)
         .map(Player.class::cast)
         .filter(
            player -> player.isOnline()
               && !player.isDead()
               && player.getGameMode() != GameMode.CREATIVE
               && player.getGameMode() != GameMode.SPECTATOR
               && !this.isProtectedPlayer(player)
         )
         .min(Comparator.comparingDouble(player -> player.getLocation().distanceSquared(location)))
         .orElse(null);
   }

   private void stopHorizontalMovement() {
      if (this.core != null && this.core.isValid()) {
         Vector velocity = this.core.getVelocity();
         this.core.setVelocity(new Vector(0.0, velocity.getY(), 0.0));
      }
   }

   private void removeFallbackVillager() {
      if (this.fallbackVillager != null && this.fallbackVillager.isValid()) {
         this.fallbackVillager.remove();
      }

      this.fallbackVillager = null;
   }

   private String healthBand() {
      if (this.health < 3.0) {
         return "critical";
      } else if (this.health < 7.0) {
         return "low";
      } else {
         return this.health < this.maxHealth() * 0.6 ? "medium" : "high";
      }
   }

   private int nearbyAllyCount() {
      Location current = this.botLocation();
      return current == null
         ? 0
         : this.plugin
            .getBotService()
            .botNames()
            .stream()
            .filter(name -> !name.equalsIgnoreCase(this.botName))
            .map(name -> this.plugin.getBotService().location(name))
            .filter(Objects::nonNull)
            .filter(location -> location.getWorld() == current.getWorld())
            .filter(location -> location.distanceSquared(current) <= 256.0)
            .toList()
            .size();
   }

   private void updateProgress(Location location) {
      if (this.lastProgressLocation != null
         && this.lastProgressLocation.getWorld() == location.getWorld()
         && !(this.lastProgressLocation.distanceSquared(location) >= 0.16)) {
         if (shouldReplanAfterStall(this.ticks - this.lastProgressTick)) {
            this.stuckTicks++;
            Entity target = this.targetId == null ? null : Bukkit.getEntity(this.targetId);
            Entity drop = this.targetDropId == null ? null : Bukkit.getEntity(this.targetDropId);
            boolean movingTowardTarget = target != null && target.isValid() && target.getLocation().distanceSquared(location) > 12.25;
            boolean movingTowardDrop = drop != null && drop.isValid() && drop.getLocation().distanceSquared(location) > 2.5600000000000005;
            boolean movingTowardWanderPoint = this.wanderTarget != null && this.wanderTarget.distanceSquared(location) > 2.25;
            if (this.mechanic("anti-stuck", true)
               && this.stuckTicks >= 1
               && this.core.isOnGround()
               && (movingTowardTarget || movingTowardDrop || movingTowardWanderPoint)) {
               Entity destinationEntity = movingTowardTarget ? target : (movingTowardDrop ? drop : null);
               Location destination = destinationEntity != null ? destinationEntity.getLocation() : this.wanderTarget;
               this.temporarilyBlockedPathLocation = this.alternateRouteAvoidanceNode(location, destination);
               this.temporarilyBlockedPathExpiry = this.ticks + 100L;
               this.cachedPathStep = null;
               this.cachedPathTarget = null;
               this.nextPathSearchTick = this.ticks;
               this.forcePathfindingUntil = this.ticks + 100L;
               this.stuckTicks = 0;
            }

            this.stallReplanReady = true;
            this.lastProgressLocation = location.clone();
            this.lastProgressTick = this.ticks;
         }
      } else {
         this.lastProgressLocation = location.clone();
         this.lastProgressTick = this.ticks;
         this.stuckTicks = 0;
         this.stallReplanReady = false;
      }
   }

   static boolean shouldReplanAfterStall(long stalledTicks) {
      return stalledTicks >= 40L;
   }

   private Location alternateRouteAvoidanceNode(Location current, Location destination) {
      if (this.cachedPathStep != null && this.cachedPathStep.getWorld() == current.getWorld() && this.cachedPathStep.distanceSquared(current) > 1.0) {
         return this.cachedPathStep.clone();
      } else if (destination != null && destination.getWorld() == current.getWorld()) {
         Vector direction = destination.toVector().subtract(current.toVector()).setY(0.0).normalize();
         return direction.lengthSquared() == 0.0 ? null : current.clone().add(direction.multiply(1.0));
      } else {
         return null;
      }
   }

   private void moveNpc(Location location) {
      this.syncNpcLocation(location);
   }

   private void syncNpcLocation(Location location) {
      this.fancyNpcs.setLocation(this.npc, location);
   }

   static float angleDifference(float first, float second) {
      float difference = (second - first) % 360.0F;
      if (difference >= 180.0F) {
         difference -= 360.0F;
      } else if (difference < -180.0F) {
         difference += 360.0F;
      }

      return difference;
   }

   private void moveTo(Location location) {
      this.removeFallbackVillager();
      this.plugin.getBotService().updateChunkTickets(this.botKey, location);
      Location previous = this.botLocation();
      if (previous != null && previous.getWorld() != location.getWorld()) {
         this.fancyNpcs.hide(this.npc);
      }

      this.fancyNpcs.setLocation(this.npc, location);
      if (this.core != null && this.core.isValid()) {
         this.core.teleport(location);
         this.core.setVelocity(new Vector());
      }

      if (this.plugin.getConfig().getBoolean("bot.enabled", true)) {
         this.fancyNpcs.show(this.npc, location);
      } else {
         this.fancyNpcs.hide(this.npc);
      }

      this.plugin.setBotHealth(this.botKey, this.health);
   }

   private Location botLocation() {
      if (this.core != null && this.core.isValid()) {
         return this.core.getLocation();
      } else {
         return this.isNpcAvailable() ? this.fancyNpcs.location(this.npc) : null;
      }
   }

   private void spawnCore(Location location) {
      this.removeCore();
      this.plugin.getBotService().updateChunkTickets(this.botKey, location);
      this.core = (Mob)location.getWorld()
         .spawn(
            location,
            Villager.class,
            villager -> {
               villager.setAI(false);
               villager.setAware(false);
               villager.setInvisible(true);
               villager.customName(LoginListener.text("&f "));
               villager.setCustomNameVisible(false);
               villager.setSilent(true);
               villager.setPersistent(false);
               villager.setRemoveWhenFarAway(false);
               villager.setCanPickupItems(false);
               villager.setCollidable(false);
               villager.setGravity(true);
               villager.setInvulnerable(false);
               AttributeInstance scaleAttribute = villager.getAttribute(Attribute.SCALE);
               if (scaleAttribute == null) {
                  this.plugin
                     .getLogger()
                     .severe("Villager będący rdzeniem bota " + this.botName + " nie udostępnia atrybutu skali; hitbox nie zostanie zmniejszony.");
               } else {
                  scaleAttribute.setBaseValue(0.6);
               }

               AttributeInstance maxHealthAttribute = villager.getAttribute(Attribute.MAX_HEALTH);
               if (maxHealthAttribute != null) {
                  maxHealthAttribute.setBaseValue(this.maxHealth());
               }

               villager.setHealth(Math.max(0.1, Math.min(this.maxHealth(), this.health)));
            }
         );
   }

   private void removeCore() {
      this.plugin.getBotService().releaseChunkTickets(this.botKey);
      if (this.core != null && this.core.isValid()) {
         this.core.remove();
      }

      this.core = null;
   }

   private void syncCoreHealth() {
      if (this.core != null && this.core.isValid() && this.health > 0.0) {
         AttributeInstance maxHealthAttribute = this.core.getAttribute(Attribute.MAX_HEALTH);
         if (maxHealthAttribute != null) {
            maxHealthAttribute.setBaseValue(this.maxHealth());
         }

         this.core.setHealth(Math.max(0.1, Math.min(this.maxHealth(), this.health)));
      }
   }

   private boolean isNpcAvailable() {
      return this.npc != null && this.fancyNpcs.isRegistered(this.npc);
   }

   private void setNpcVisible(boolean visible) {
      if (this.npc != null) {
         if (!visible) {
            this.fancyNpcs.hide(this.npc);
         } else {
            Location location = this.botLocation();
            if (location != null) {
               this.fancyNpcs.show(this.npc, location);
            }
         }
      }
   }

   Location configuredLocation(String path) {
      String worldPath = path.startsWith("proxy.") ? "proxy.world" : path + ".world";
      String worldName = this.plugin.getConfig().getString(worldPath);
      World world = worldName == null ? null : Bukkit.getWorld(worldName);
      if (world == null
         && worldName != null
         && worldName.matches("[A-Za-z0-9_-]+")
         && this.plugin.getServer().getPluginManager().isPluginEnabled("Multiverse-Core")) {
         Bukkit.dispatchCommand(this.plugin.getServer().getConsoleSender(), "mv load " + worldName);
         world = Bukkit.getWorld(worldName);
      }

      if (world == null && worldName != null && !worldName.isBlank()) {
         world = this.plugin.getOrLoadWorld(worldName, Environment.NORMAL);
      }

      if (world == null) {
         this.plugin.getLogger().warning("Nie można znaleźć ani załadować świata '" + worldName + "' dla lokacji bota: " + path + ".");
         return null;
      } else {
         return new Location(
            world,
            this.plugin.getConfig().getDouble(path + ".x"),
            this.plugin.getConfig().getDouble(path + ".y"),
            this.plugin.getConfig().getDouble(path + ".z"),
            (float)this.plugin.getConfig().getDouble(path + ".yaw"),
            (float)this.plugin.getConfig().getDouble(path + ".pitch")
         );
      }
   }

   private double weaponDamage(ItemStack item) {
      String name = item.getType().name();
      double damage = this.plugin.getConfig().getDouble("bot.hand-damage", 1.0);
      if (item.getType() == Material.MACE) {
         damage = 6.0;
      } else if (name.endsWith("_SWORD") || name.endsWith("_SPEAR")) {
         String var7 = name.substring(0, name.length() - 6);

         damage += switch (var7) {
            case "NETHERITE" -> 7.0;
            case "DIAMOND" -> 6.0;
            case "IRON" -> 5.0;
            case "COPPER" -> 4.0;
            case "STONE" -> 4.0;
            case "GOLDEN", "WOODEN" -> 3.0;
            default -> 0.0;
         };
      } else if (name.endsWith("_AXE")) {
         String sharpness = name.substring(0, name.length() - 4);

         damage += switch (sharpness) {
            case "NETHERITE" -> 9.0;
            case "DIAMOND", "IRON", "STONE" -> 8.0;
            case "COPPER" -> 7.0;
            case "GOLDEN", "WOODEN" -> 6.0;
            default -> 0.0;
         };
      }

      int sharpness = item.getEnchantmentLevel(Enchantment.SHARPNESS);
      return damage + (sharpness == 0 ? 0.0 : 0.5 * (sharpness + 1.0));
   }

   static double maceSmashBonus(double fallDistance) {
      double remaining = Math.max(0.0, fallDistance - 1.0);
      double bonus = Math.min(3.0, remaining) * 4.0;
      remaining = Math.max(0.0, remaining - 3.0);
      bonus += Math.min(4.0, remaining) * 2.0;
      remaining = Math.max(0.0, remaining - 4.0);
      return bonus + remaining;
   }

   private int weaponScore(ItemStack item) {
      if (item == null || item.getType().isAir()) {
         return 0;
      } else {
         return isCombatWeapon(item.getType())
            ? (int)(this.weaponDamage(item) * 10.0)
               + item.getEnchantmentLevel(Enchantment.FIRE_ASPECT) * 8
               + item.getEnchantmentLevel(Enchantment.KNOCKBACK) * 5
               + item.getEnchantmentLevel(Enchantment.UNBREAKING) * 2
               + item.getEnchantmentLevel(Enchantment.MENDING) * 3
            : 0;
      }
   }

   static boolean isCombatWeapon(Material material) {
      String name = material.name();
      return name.endsWith("_SWORD") || name.endsWith("_AXE") || name.endsWith("_SPEAR") || material == Material.MACE;
   }

   private double armorPoints() {
      double points = 0.0;

      for (String slot : List.of("helmet", "chestplate", "leggings", "boots")) {
         ItemStack item = this.plugin.getBotItem(this.botKey, slot);
         String name = item.getType().name();
         if (!item.getType().isAir()) {
            int armorSlot = List.of("helmet", "chestplate", "leggings", "boots").indexOf(slot);
            int[] netherite = new int[]{3, 8, 6, 3};
            int[] diamond = new int[]{3, 8, 6, 3};
            int[] iron = new int[]{2, 6, 5, 2};
            int[] gold = new int[]{2, 5, 3, 1};
            int[] chainmail = new int[]{2, 5, 4, 1};
            int[] leather = new int[]{1, 3, 2, 1};
            points += name.startsWith("NETHERITE_")
               ? netherite[armorSlot]
               : (
                  name.startsWith("DIAMOND_")
                     ? diamond[armorSlot]
                     : (
                        name.startsWith("IRON_")
                           ? iron[armorSlot]
                           : (
                              name.startsWith("GOLDEN_")
                                 ? gold[armorSlot]
                                 : (name.startsWith("CHAINMAIL_") ? chainmail[armorSlot] : (name.startsWith("LEATHER_") ? leather[armorSlot] : 0.0))
                           )
                     )
               );
         }
      }

      return Math.min(20.0, points);
   }

   private double armorToughness() {
      double toughness = 0.0;

      for (String slot : List.of("helmet", "chestplate", "leggings", "boots")) {
         String name = this.plugin.getBotItem(this.botKey, slot).getType().name();
         if (name.startsWith("NETHERITE_")) {
            toughness += 3.0;
         } else if (name.startsWith("DIAMOND_")) {
            toughness += 2.0;
         }
      }

      return toughness;
   }

   private double knockbackResistance() {
      long netheritePieces = List.of("helmet", "chestplate", "leggings", "boots")
         .stream()
         .map(slot -> this.plugin.getBotItem(this.botKey, slot).getType().name())
         .filter(name -> name.startsWith("NETHERITE_"))
         .count();
      return Math.min(0.4, netheritePieces * 0.1);
   }

   private double reduceByArmor(double damage) {
      if (damage <= 0.0) {
         return 0.0;
      } else {
         double armor = this.armorPoints();
         double toughness = this.armorToughness();
         double reduction = Math.min(20.0, Math.max(armor / 5.0, armor - damage / (2.0 + toughness / 4.0)));
         double protection = 0.0;

         for (String slot : List.of("helmet", "chestplate", "leggings", "boots")) {
            protection += this.plugin.getBotItem(this.botKey, slot).getEnchantmentLevel(Enchantment.PROTECTION) * 0.04;
         }

         return damage * (1.0 - reduction / 25.0) * Math.max(0.0, 1.0 - Math.min(0.8, protection));
      }
   }

   private int armorScore(ItemStack item) {
      if (item != null && !item.getType().isAir()) {
         String name = item.getType().name();
         int materialScore = name.startsWith("NETHERITE_")
            ? 6
            : (
               name.startsWith("DIAMOND_")
                  ? 5
                  : (
                     name.startsWith("IRON_")
                        ? 4
                        : (name.startsWith("GOLDEN_") ? 3 : (name.startsWith("CHAINMAIL_") ? 2 : (name.startsWith("LEATHER_") ? 1 : 0)))
                  )
            );
         int enchantmentScore = item.getEnchantmentLevel(Enchantment.PROTECTION) * 8
            + item.getEnchantmentLevel(Enchantment.BLAST_PROTECTION) * 6
            + item.getEnchantmentLevel(Enchantment.FIRE_PROTECTION) * 6
            + item.getEnchantmentLevel(Enchantment.PROJECTILE_PROTECTION) * 5
            + item.getEnchantmentLevel(Enchantment.UNBREAKING) * 3
            + item.getEnchantmentLevel(Enchantment.MENDING) * 5;
         if (item.getItemMeta() instanceof Damageable damageable && item.getType().getMaxDurability() > 0) {
            enchantmentScore -= damageable.getDamage() * 100 / item.getType().getMaxDurability();
         }

         return materialScore * 100 + enchantmentScore;
      } else {
         return 0;
      }
   }

   private int armorSlot(Material material) {
      return switch (material) {
         case NETHERITE_HELMET, DIAMOND_HELMET, IRON_HELMET, GOLDEN_HELMET, CHAINMAIL_HELMET, LEATHER_HELMET, TURTLE_HELMET -> 0;
         case NETHERITE_CHESTPLATE, DIAMOND_CHESTPLATE, IRON_CHESTPLATE, GOLDEN_CHESTPLATE, CHAINMAIL_CHESTPLATE, LEATHER_CHESTPLATE -> 1;
         case NETHERITE_LEGGINGS, DIAMOND_LEGGINGS, IRON_LEGGINGS, GOLDEN_LEGGINGS, CHAINMAIL_LEGGINGS, LEATHER_LEGGINGS -> 2;
         case NETHERITE_BOOTS, DIAMOND_BOOTS, IRON_BOOTS, GOLDEN_BOOTS, CHAINMAIL_BOOTS, LEATHER_BOOTS -> 3;
         default -> -1;
      };
   }

   private double maxHealth() {
      return Math.max(1.0, this.plugin.getConfig().getDouble("bot.max-health", 20.0));
   }

   private double clampHealth(double value) {
      return Math.max(0.0, Math.min(this.maxHealth(), value));
   }

   private boolean validNpcName(String name) {
      return name != null && name.matches("[A-Za-z0-9_]{1,16}");
   }

   private record MiningGoal(UUID entityId, UUID worldId, int x, int y, int z) {
      private static BotAgent.MiningGoal from(UUID targetId, UUID dropId, Location target) {
         UUID entityId = dropId == null ? targetId : dropId;
         return new BotAgent.MiningGoal(
            entityId,
            target.getWorld().getUID(),
            entityId == null ? target.getBlockX() : 0,
            entityId == null ? target.getBlockY() : 0,
            entityId == null ? target.getBlockZ() : 0
         );
      }
   }

   private record PathNode(int x, int y, int z) {
   }
}
