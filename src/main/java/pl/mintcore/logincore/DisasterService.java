package pl.mintcore.logincore;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;
import java.util.function.IntConsumer;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.SmallFireball;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.bukkit.util.Transformation;
import org.bukkit.configuration.file.YamlConfiguration;
import org.joml.Quaternionf;
import org.joml.Vector3f;

public final class DisasterService implements CommandExecutor, TabCompleter, Listener {
   private static final String PERMISSION = "mintcore.disaster";
   private static final int MAX_BACKUP_BLOCKS = 12000;
   private static final int MAX_RUNNING_TIMED_DISASTERS = 4;
   private static final long TARGET_COOLDOWN_MILLIS = 15000L;
   private static final int RESTORE_BATCH_SIZE = 200;
   private static final String EXCLUDED_WORLD = "SEKTORspawn";
   private static final int LONG_DISASTER_DURATION_TICKS = 20 * 60 * 10;
   private static final int METEOR_SHOWER_INTERVAL_TICKS = 30;
   private static final int TORNADO_CHASE_START_TICKS = 20 * 8;
   private static final int MAX_ACTIVE_TORNADOES = 1;
   private static final int MAX_ACTIVE_METEOR_SHOWERS = 1;
   private static final int TORNADO_MAX_LIFTED_BLOCKS = 36;

   private final LoginCore plugin;
   private final File backupFile;
   private final NamespacedKey entityTagKey;
   private final NamespacedKey meteorTagKey;
   private final NamespacedKey meteorShowerTagKey;
   private final NamespacedKey tornadoDisplayTagKey;
   private final NamespacedKey tornadoDebrisTagKey;
   private final Map<BlockPosition, BlockBackup> backups = new LinkedHashMap<>();
   private final Map<UUID, Long> targetCooldowns = new HashMap<>();
   private final Map<Disaster, List<ManagedDisaster>> activeTimedDisasters = new HashMap<>();
   private final List<MeteorShowerTask> activeMeteorShowers = new ArrayList<>();
   private final List<TornadoTask> activeTornadoes = new ArrayList<>();
   private final Random random = new Random();
   private BukkitTask saveTask;
   private int runningTimedDisasters;
   private boolean backupLimitWarned;
   private boolean restoring;
   private boolean dirty;

   public DisasterService(LoginCore plugin) {
      this.plugin = plugin;
      this.backupFile = new File(plugin.getDataFolder(), "disaster-backups.yml");
      this.entityTagKey = new NamespacedKey(plugin, "disaster_entity");
      this.meteorTagKey = new NamespacedKey(plugin, "disaster_meteor");
      this.meteorShowerTagKey = new NamespacedKey(plugin, "meteor_shower");
      this.tornadoDisplayTagKey = new NamespacedKey(plugin, "tornado_display");
      this.tornadoDebrisTagKey = new NamespacedKey(plugin, "tornado_debris");
      this.loadBackups();
   }

   public void start() {
      this.removeTaggedTornadoEntities();
      this.removeTaggedMeteorEntities();
      Bukkit.getPluginManager().registerEvents(this, this.plugin);
      Objects.requireNonNull(this.plugin.getCommand("mintcore-disaster")).setExecutor(this);
      Objects.requireNonNull(this.plugin.getCommand("mintcore-disaster")).setTabCompleter(this);
      this.saveTask = Bukkit.getScheduler().runTaskTimer(this.plugin, this::saveBackupsIfDirty, 100L, 100L);
   }

   public void shutdown() {
      if (this.saveTask != null) {
         this.saveTask.cancel();
      }

      for (List<ManagedDisaster> tasks : new ArrayList<>(this.activeTimedDisasters.values())) {
         for (ManagedDisaster task : new ArrayList<>(tasks)) {
            task.stop();
         }
      }
      this.removeTaggedMeteorEntities();
      this.removeTaggedTornadoEntities();
      this.saveBackupsIfDirty();
   }

   @Override
   public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
      if (!sender.hasPermission(PERMISSION)) {
         sender.sendMessage("§cNie masz uprawnień do uruchamiania katastrof.");
         return true;
      }

      if (args.length == 2 && args[0].equalsIgnoreCase("stop")) {
         Disaster disaster = Disaster.fromId(args[1]);
         if (disaster == null || !disaster.timed) {
            sender.sendMessage("§cPodaj identyfikator katastrofy czasowej, np. /mintcore-disaster stop tornado.");
         } else {
            this.stopTimedDisaster(sender, disaster);
         }
         return true;
      }

      if (args.length == 1 && args[0].equalsIgnoreCase("restore")) {
         this.restoreBackups(sender);
         return true;
      }

      if (args.length != 2) {
         sender.sendMessage("§eUżycie: /mintcore-disaster <katastrofa> <nick>, /mintcore-disaster stop <katastrofa> lub /mintcore-disaster restore");
         return true;
      }

      Disaster disaster = Disaster.fromId(args[0]);
      if (disaster == null) {
         sender.sendMessage("§cNieznana katastrofa. Wybierz pozycję z panelu MintCore.");
         return true;
      }

      if (!args[1].matches("^[A-Za-z0-9_]{3,16}$")) {
         sender.sendMessage("§cPodaj prawidłowy nick gracza.");
         return true;
      }

      Player target = Bukkit.getPlayerExact(args[1]);
      if (target == null) {
         sender.sendMessage("§cGracz §f" + args[1] + " §cnie jest online.");
         return true;
      }

      if (this.isExcludedWorld(target.getWorld())) {
         sender.sendMessage("§cKatastrofy są wyłączone w świecie " + EXCLUDED_WORLD + ".");
         return true;
      }

      if (this.restoring) {
         sender.sendMessage("§cPoczekaj, aż odtwarzanie terenu się zakończy.");
         return true;
      }

      if (disaster.changesBlocks && this.backups.size() >= MAX_BACKUP_BLOCKS) {
         sender.sendMessage("§cRejestr odtwarzania terenu jest pełny. Najpierw użyj przycisku „Odtwórz teren”.");
         return true;
      }

      if (disaster.timed && this.runningTimedDisasters >= MAX_RUNNING_TIMED_DISASTERS) {
         sender.sendMessage("§cOsiągnięto limit równocześnie trwających katastrof.");
         return true;
      }

      if (disaster == Disaster.TORNADO && this.activeTornadoes.size() >= MAX_ACTIVE_TORNADOES) {
         sender.sendMessage("§cTornado już działa. Poczekaj, aż obecne zakończy pościg.");
         return true;
      }

      if (disaster == Disaster.METEOR_SHOWER && this.activeMeteorShowers.size() >= MAX_ACTIVE_METEOR_SHOWERS) {
         sender.sendMessage("§cDeszcz meteorytów już trwa. Zatrzymaj go przyciskiem na stronie albo poczekaj 10 minut.");
         return true;
      }

      long now = System.currentTimeMillis();
      Long lastStarted = this.targetCooldowns.get(target.getUniqueId());
      if (lastStarted != null && now - lastStarted < TARGET_COOLDOWN_MILLIS) {
         long secondsLeft = (TARGET_COOLDOWN_MILLIS - (now - lastStarted) + 999L) / 1000L;
         sender.sendMessage("§cOdczekaj jeszcze " + secondsLeft + " s przed kolejną katastrofą dla tego gracza.");
         return true;
      }

      this.backupLimitWarned = false;
      this.targetCooldowns.put(target.getUniqueId(), now);
      this.runDisaster(disaster, target.getLocation().clone(), target.getUniqueId());
      sender.sendMessage("§aUruchomiono: §f" + disaster.displayName + " §adla gracza §f" + target.getName() + "§a.");
      return true;
   }

   @Override
   public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
      if (!sender.hasPermission(PERMISSION)) {
         return List.of();
      }

      if (args.length == 1) {
         List<String> options = new ArrayList<>();
         options.add("restore");
         options.add("stop");
         Arrays.stream(Disaster.values()).map(disaster -> disaster.id).forEach(options::add);
         return options.stream().filter(option -> option.startsWith(args[0].toLowerCase())).toList();
      }

      if (args.length == 2 && args[0].equalsIgnoreCase("stop")) {
         return Arrays.stream(Disaster.values()).filter(disaster -> disaster.timed).map(disaster -> disaster.id)
            .filter(id -> id.startsWith(args[1].toLowerCase())).toList();
      }

      if (args.length == 2 && !args[0].equalsIgnoreCase("restore")) {
         return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(name -> name.regionMatches(true, 0, args[1], 0, args[1].length())).toList();
      }

      return List.of();
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onDisasterExplosion(EntityExplodeEvent event) {
      if (this.hasDisasterTag(event.getEntity())) {
         if (this.hasMeteorTag(event.getEntity())) {
            this.removeMeteorDisplay(event.getEntity());
            List<BlockPosition> affected = new ArrayList<>();
            Iterator<Block> blocks = event.blockList().iterator();
            while (blocks.hasNext()) {
               Block block = blocks.next();
               BlockPosition position = this.backupExplosionBlock(block);
               if (position == null) {
                  blocks.remove();
               } else {
                  affected.add(position);
               }
            }
            if (!affected.isEmpty()) {
               World world = event.getLocation().getWorld();
               Bukkit.getScheduler().runTask(this.plugin, () -> this.refreshExplosionBackups(affected, world));
            }
         } else {
            event.blockList().clear();
            event.setYield(0.0F);
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onMeteorHit(ProjectileHitEvent event) {
      if (event.getEntity() instanceof SmallFireball fireball && this.hasDisasterTag(fireball)) {
         Location impact = event.getHitBlock() == null ? fireball.getLocation() : event.getHitBlock().getLocation().add(0.5, 0.5, 0.5);
         fireball.remove();
         impact.getWorld().createExplosion(impact, 1.5F, false, false);
      } else if (event.getEntity() instanceof Fireball fireball && this.hasMeteorTag(fireball)) {
         this.removeMeteorDisplay(fireball);
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onAnvilLand(EntityChangeBlockEvent event) {
      if (event.getEntity() instanceof FallingBlock fallingBlock && this.hasDisasterTag(fallingBlock)) {
         event.setCancelled(true);
         Location impact = fallingBlock.getLocation();
         this.damageLivingEntities(impact, 3.0, 3.0);
         impact.getWorld().spawnParticle(org.bukkit.Particle.BLOCK, impact, 18, 0.4, 0.3, 0.4, Material.ANVIL.createBlockData());
         fallingBlock.remove();
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void onTornadoDebrisLand(EntityChangeBlockEvent event) {
      if (event.getEntity().getPersistentDataContainer().has(this.tornadoDebrisTagKey, PersistentDataType.BYTE)) {
         event.setCancelled(true);
         event.getEntity().remove();
      }
   }

   private void runDisaster(Disaster disaster, Location center, UUID targetId) {
      World world = center.getWorld();
      if (world == null || this.isExcludedWorld(world)) {
         return;
      }

      switch (disaster) {
         case METEOR_SHOWER -> this.startMeteorShower(center, targetId);
         case ZOMBIE_APOCALYPSE -> this.repeat(center, targetId, disaster, 1200L, index -> this.spawnZombieWave(center, index));
         case FLOOD -> this.fillAir(center, 12, -3, 2, Material.WATER, 6000);
         case SKY_WRATH -> this.repeat(center, targetId, disaster, 240L, index -> this.skyStrike(center));
         case EARTHQUAKE -> this.repeat(center, targetId, disaster, 400L, index -> this.earthquakePulse(center));
         case ACID_RAIN -> this.repeat(center, targetId, disaster, 300L, index -> this.acidRainPulse(center));
         case SPIDER_INVASION -> this.repeat(center, targetId, disaster, 500L, index -> this.spiderWave(center));
         case DROUGHT_FIRE -> this.drought(center);
         case RAGE_PLAGUE -> this.ragePlague(center, targetId);
         case HELL_METEOR -> this.launchMeteor(center, 6.0F);
         case BLIZZARD -> this.blizzard(center);
         case GOLDEN_FLASH -> this.applyToPlayers(center, 20.0, new EffectSpec(PotionEffectType.REGENERATION, 10, 1), new EffectSpec(PotionEffectType.ABSORPTION, 10, 1));
         case WITHER_BOMB -> this.witherBomb(center);
         case EXPLOSIVE_RAIN -> this.repeat(center, targetId, disaster, 200L, index -> this.spawnTnt(center));
         case TORNADO -> this.tornado(center, targetId);
         case TOXIC_FOG -> this.applyToPlayers(center, 20.0, new EffectSpec(PotionEffectType.POISON, 12, 1));
         case ANVIL_RAIN -> this.repeat(center, targetId, disaster, 240L, index -> this.spawnAnvil(center));
         case TOXIC_GAS -> this.applyToPlayers(center, 20.0, new EffectSpec(PotionEffectType.BLINDNESS, 10, 0), new EffectSpec(PotionEffectType.NAUSEA, 10, 0));
         case TELEPORT_CHAOS -> this.teleportChaos(center);
         case MAGNETIC_STORM -> this.magneticStorm(center);
         case TIME_STOP -> this.applyToLiving(center, 20.0, PotionEffectType.SLOWNESS, 5, 9);
         case OCEAN_WAVE -> this.oceanWave(center);
         case STICKY_BOG -> this.changeSurface(center, 10, new Material[]{Material.GRASS_BLOCK, Material.DIRT}, Material.MUD, 1200);
         case NIGHTMARE -> this.nightmare(center);
         case LAVA_GEYSER -> this.lavaGeyser(center);
         case FREEZE -> this.changeBlocks(center, 10, -4, 4, new Material[]{Material.WATER}, Material.PACKED_ICE, 4000);
         case SHOCK -> this.shock(center);
         case DEATH_FLASH -> this.deathFlash(center);
         case SPIDER_MAZE -> this.fillAir(center, 8, 0, 3, Material.COBWEB, 2000);
         case SOUL_SAND_BOG -> this.changeSurface(center, 10, new Material[]{Material.GRASS_BLOCK, Material.DIRT}, Material.SOUL_SAND, 1200);
         case CHORUS_CHAOS -> this.repeat(center, targetId, disaster, 300L, index -> this.pushPlayersUp(center, 1.0));
         case FIERY_BREATH -> this.repeat(center, targetId, disaster, 160L, index -> this.launchSmallFireball(center));
         case GHAST_CRY -> this.ghastCry(center);
         case NETHER_CATACLYSM -> this.netherCataclysm(center);
         case OCEAN_DRAIN -> this.changeBlocks(center, 20, -4, 4, new Material[]{Material.WATER}, Material.AIR, 6000);
         case LIGHTNING_CHAIN -> this.repeat(center, targetId, disaster, 1200L, index -> this.lightningChainStrike(center, index % 5));
         case GRAVITY_TRAP -> this.applyToPlayers(center, 15.0, new EffectSpec(PotionEffectType.LEVITATION, 3, 0));
         case LEVITATION_ANOMALY -> this.applyToPlayers(center, 20.0, new EffectSpec(PotionEffectType.LEVITATION, 5, 1));
         case FALSE_DEATH -> this.falseDeath(center);
      }

      this.saveBackupsIfDirty();
   }

   private void repeat(Location center, UUID targetId, Disaster disaster, long intervalTicks, IntConsumer action) {
      RepeatingDisasterTask task = new RepeatingDisasterTask(center, targetId, disaster, intervalTicks, action);
      this.registerTimedDisaster(disaster, task);
      task.runTaskTimer(this.plugin, 0L, intervalTicks);
   }

   private void registerTimedDisaster(Disaster disaster, ManagedDisaster task) {
      this.activeTimedDisasters.computeIfAbsent(disaster, ignored -> new ArrayList<>()).add(task);
      this.runningTimedDisasters++;
   }

   private void unregisterTimedDisaster(Disaster disaster, ManagedDisaster task) {
      List<ManagedDisaster> tasks = this.activeTimedDisasters.get(disaster);
      if (tasks != null && tasks.remove(task) && tasks.isEmpty()) {
         this.activeTimedDisasters.remove(disaster);
      }
      this.runningTimedDisasters = Math.max(0, this.runningTimedDisasters - 1);
   }

   private void stopTimedDisaster(CommandSender sender, Disaster disaster) {
      List<ManagedDisaster> tasks = this.activeTimedDisasters.get(disaster);
      if (tasks == null || tasks.isEmpty()) {
         sender.sendMessage("§eKatastrofa §f" + disaster.displayName + " §enie jest aktywna.");
         return;
      }

      int count = tasks.size();
      for (ManagedDisaster task : new ArrayList<>(tasks)) {
         task.stop();
      }
      sender.sendMessage("§aZatrzymano tylko katastrofę §f" + disaster.displayName + " §a(" + count + ").");
   }

   private void spawnZombieWave(Location center, int wave) {
      int count = wave < 4 ? 1 : 2;
      for (int i = 0; i < count; i++) {
         this.spawnMobNear(center, EntityType.ZOMBIE, 30);
      }
   }

   private void launchMeteor(Location center, float power) {
      this.launchMeteor(center, power, false);
   }

   private void launchMeteor(Location center, float power, boolean showerMeteor) {
      World world = center.getWorld();
      if (world == null) {
         return;
      }

      int x = center.getBlockX() + this.random.nextInt(33) - 16;
      int z = center.getBlockZ() + this.random.nextInt(33) - 16;
      Location surface = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING).getLocation().add(0.5, 1.0, 0.5);
      Location spawn = surface.clone().add(0.0, 55.0, 0.0);
      Fireball fireball = (Fireball)world.spawnEntity(spawn, EntityType.FIREBALL);
      BlockDisplay display = world.spawn(spawn, BlockDisplay.class, entity -> {
         entity.setBlock(Material.MAGMA_BLOCK.createBlockData());
         entity.setTransformation(new Transformation(
            new Vector3f(-1.5F, -1.5F, -1.5F),
            new Quaternionf(),
            new Vector3f(3.0F, 3.0F, 3.0F),
            new Quaternionf()
         ));
         entity.setDisplayWidth(3.0F);
         entity.setDisplayHeight(3.0F);
         entity.setInvulnerable(true);
         entity.setGravity(false);
         entity.setSilent(true);
      });
      this.tagDisasterEntity(display, true);
      if (!fireball.addPassenger(display)) {
         display.remove();
         this.plugin.getLogger().warning("Nie udało się podpiąć wizualnego bloku magmy do meteorytu.");
      }
      Vector direction = surface.toVector().subtract(spawn.toVector()).normalize();
      fireball.setDirection(direction);
      fireball.setVelocity(direction.multiply(2.2));
      fireball.setIsIncendiary(false);
      fireball.setYield(power);
      this.tagDisasterEntity(fireball, true);
      if (showerMeteor) {
         fireball.getPersistentDataContainer().set(this.meteorShowerTagKey, PersistentDataType.BYTE, (byte)1);
      }
      world.spawnParticle(org.bukkit.Particle.FLAME, spawn, 18, 0.35, 0.35, 0.35, 0.02);
   }

   private void removeMeteorDisplay(Entity meteor) {
      for (Entity passenger : meteor.getPassengers()) {
         if (passenger instanceof BlockDisplay && this.hasMeteorTag(passenger)) {
            passenger.remove();
         }
      }
   }

   private void skyStrike(Location center) {
      Location strike = this.randomSurface(center, 25);
      strike.getWorld().strikeLightningEffect(strike);
      strike.getWorld().createExplosion(strike, 2.0F, false, false);
      this.damageLivingEntities(strike, 2.0, 4.0);
   }

   private void earthquakePulse(Location center) {
      World world = center.getWorld();
      world.playSound(center, org.bukkit.Sound.ENTITY_GENERIC_EXPLODE, 1.6F, 0.5F);
      world.spawnParticle(org.bukkit.Particle.BLOCK, center, 45, 5.0, 1.0, 5.0, Material.STONE.createBlockData());
      this.applyToPlayers(center, 35.0, new EffectSpec(PotionEffectType.BLINDNESS, 2, 0), new EffectSpec(PotionEffectType.SLOWNESS, 2, 2));
      this.pushPlayersUp(center, 0.4);
      this.changeSurface(center, 8, new Material[]{Material.STONE}, Material.GRAVEL, 8);
   }

   private void acidRainPulse(Location center) {
      this.applyToPlayers(center, 40.0, new EffectSpec(PotionEffectType.POISON, 3, 1), new EffectSpec(PotionEffectType.WITHER, 3, 0));
      for (Player player : this.playersNear(center, 40.0)) {
         player.damage(1.0);
      }
      this.changeSurface(center, 15, new Material[]{Material.OAK_LEAVES, Material.SHORT_GRASS, Material.TALL_GRASS}, Material.AIR, 12);
      center.getWorld().spawnParticle(org.bukkit.Particle.DRIPPING_WATER, center, 90, 12.0, 8.0, 12.0, 0.1);
   }

   private void spiderWave(Location center) {
      Location spawn = this.randomSurface(center, 12);
      this.changeBlock(spawn.getBlock(), Material.COBWEB);
      this.spawnMobAt(spawn, EntityType.CAVE_SPIDER);
      this.spawnMobNear(center, EntityType.CAVE_SPIDER, 12);
   }

   private void drought(Location center) {
      this.changeBlocks(center, 12, -4, 4, new Material[]{Material.WATER}, Material.AIR, 1800);
      this.changeSurface(center, 16, new Material[]{Material.GRASS_BLOCK}, Material.COARSE_DIRT, 500);
      this.changeSurface(center, 16, new Material[]{Material.STONE}, Material.MAGMA_BLOCK, 20);
      this.damageLivingEntities(center, 1.0, 20.0);
      center.getWorld().spawnParticle(org.bukkit.Particle.FLAME, center, 120, 10.0, 2.0, 10.0, 0.02);
   }

   private void ragePlague(Location center, UUID targetId) {
      this.applyToPlayers(center, 40.0, new EffectSpec(PotionEffectType.DARKNESS, 20, 0), new EffectSpec(PotionEffectType.WITHER, 15, 1), new EffectSpec(PotionEffectType.SLOWNESS, 15, 1));
      center.getWorld().playSound(center, org.bukkit.Sound.ENTITY_WITHER_SPAWN, 1.0F, 0.8F);
      this.repeat(center, targetId, Disaster.RAGE_PLAGUE, 1200L, index -> {
         this.spawnMobNear(center, EntityType.WITHER_SKELETON, 18);
         this.spawnMobNear(center, EntityType.VEX, 18);
      });
   }

   private void blizzard(Location center) {
      this.applyToPlayers(center, 25.0, new EffectSpec(PotionEffectType.SLOWNESS, 15, 1), new EffectSpec(PotionEffectType.WEAKNESS, 15, 0));
      center.getWorld().spawnParticle(org.bukkit.Particle.SNOWFLAKE, center, 220, 14.0, 8.0, 14.0, 0.05);
      center.getWorld().playSound(center, org.bukkit.Sound.WEATHER_RAIN, 1.5F, 0.6F);
   }

   private void witherBomb(Location center) {
      center.getWorld().createExplosion(center, 8.0F, false, false);
      this.applyToLiving(center, 15.0, PotionEffectType.WITHER, 10, 1);
      center.getWorld().spawnParticle(org.bukkit.Particle.SOUL, center, 100, 4.0, 3.0, 4.0, 0.05);
   }

   private void spawnTnt(Location center) {
      Location location = center.clone().add(this.random.nextInt(21) - 10, 15.0, this.random.nextInt(21) - 10);
      TNTPrimed tnt = (TNTPrimed)center.getWorld().spawnEntity(location, EntityType.TNT);
      tnt.setFuseTicks(40);
      tnt.setYield(2.0F);
      this.tagDisasterEntity(tnt, false);
   }

   private void tornado(Location center, UUID targetId) {
      Location spawn = this.randomSurfaceWithinRadius(center, 100);
      TornadoTask tornado = new TornadoTask(spawn, targetId);
      this.activeTornadoes.add(tornado);
      this.registerTimedDisaster(Disaster.TORNADO, tornado);
      tornado.runTaskTimer(this.plugin, 0L, 1L);
   }

   private void startMeteorShower(Location center, UUID targetId) {
      MeteorShowerTask shower = new MeteorShowerTask(center, targetId);
      this.activeMeteorShowers.add(shower);
      this.registerTimedDisaster(Disaster.METEOR_SHOWER, shower);
      shower.runTaskTimer(this.plugin, 0L, METEOR_SHOWER_INTERVAL_TICKS);
   }

   private void spawnAnvil(Location center) {
      Location location = center.clone().add(this.random.nextInt(21) - 10, 20.0, this.random.nextInt(21) - 10);
      FallingBlock anvil = center.getWorld().spawnFallingBlock(location, Material.ANVIL.createBlockData());
      anvil.setDropItem(false);
      anvil.setHurtEntities(true);
      this.tagDisasterEntity(anvil, false);
   }

   private void teleportChaos(Location center) {
      for (Player player : this.playersNear(center, 20.0)) {
         Location destination = this.randomSafeSurface(player.getLocation(), 20);
         if (destination != null) {
            player.teleport(destination);
         }
      }
      center.getWorld().spawnParticle(org.bukkit.Particle.PORTAL, center, 100, 4.0, 2.0, 4.0, 0.5);
   }

   private void magneticStorm(Location center) {
      for (Entity entity : center.getWorld().getNearbyEntities(center, 25.0, 25.0, 25.0)) {
         Vector pull = center.toVector().subtract(entity.getLocation().toVector()).normalize().multiply(1.5);
         entity.setVelocity(pull);
      }
      center.getWorld().spawnParticle(org.bukkit.Particle.ELECTRIC_SPARK, center, 100, 8.0, 5.0, 8.0, 0.04);
   }

   private void oceanWave(Location center) {
      this.fillAir(center, 8, -1, 4, Material.WATER, 2200);
      for (Player player : this.playersNear(center, 20.0)) {
         player.setVelocity(player.getVelocity().add(new Vector(0.0, 0.7, 0.0)));
      }
      center.getWorld().spawnParticle(org.bukkit.Particle.SPLASH, center, 160, 8.0, 3.0, 8.0, 0.3);
   }

   private void nightmare(Location center) {
      this.applyToPlayers(center, 25.0, new EffectSpec(PotionEffectType.DARKNESS, 15, 0));
      this.spawnMobNear(center, EntityType.PHANTOM, 20);
      this.spawnMobNear(center, EntityType.PHANTOM, 20);
      center.getWorld().playSound(center, org.bukkit.Sound.ENTITY_PHANTOM_SWOOP, 1.5F, 0.7F);
   }

   private void lavaGeyser(Location center) {
      Location surface = this.randomSurface(center, 2);
      Block base = surface.getBlock();
      Block lava = base.getRelative(0, 1, 0);
      if (lava.getType().isAir()) {
         this.changeBlock(lava, Material.LAVA);
      }
      Block upper = lava.getRelative(0, 1, 0);
      if (upper.getType().isAir()) {
         this.changeBlock(upper, Material.LAVA);
      }
      center.getWorld().spawnParticle(org.bukkit.Particle.LAVA, lava.getLocation().add(0.5, 0.5, 0.5), 45, 0.7, 1.2, 0.7, 0.1);
   }

   private void shock(Location center) {
      center.getWorld().strikeLightningEffect(center);
      this.damageLivingEntities(center, 6.0, 10.0);
      center.getWorld().spawnParticle(org.bukkit.Particle.ELECTRIC_SPARK, center, 80, 4.0, 3.0, 4.0, 0.1);
   }

   private void deathFlash(Location center) {
      this.applyToPlayers(center, 15.0, new EffectSpec(PotionEffectType.BLINDNESS, 5, 0));
      center.getWorld().playSound(center, org.bukkit.Sound.ENTITY_GENERIC_EXPLODE, 3.0F, 2.0F);
      center.getWorld().spawnParticle(org.bukkit.Particle.FLASH, center, 1, 0.0, 0.0, 0.0, 0.0);
   }

   private void pushPlayersUp(Location center, double velocity) {
      for (Player player : this.playersNear(center, 25.0)) {
         player.setVelocity(player.getVelocity().add(new Vector(0.0, velocity, 0.0)));
      }
   }

   private void launchSmallFireball(Location center) {
      Location spawn = center.clone().add(0.0, 1.2, 0.0);
      SmallFireball fireball = (SmallFireball)center.getWorld().spawnEntity(spawn, EntityType.SMALL_FIREBALL);
      Vector direction = new Vector(this.random.nextDouble() - 0.5, 0.2, this.random.nextDouble() - 0.5).normalize();
      fireball.setDirection(direction);
      fireball.setVelocity(direction.multiply(1.5));
      fireball.setIsIncendiary(false);
      this.tagDisasterEntity(fireball, false);
   }

   private void tagDisasterEntity(Entity entity, boolean meteor) {
      entity.getPersistentDataContainer().set(this.entityTagKey, PersistentDataType.BYTE, (byte)1);
      if (meteor) {
         entity.getPersistentDataContainer().set(this.meteorTagKey, PersistentDataType.BYTE, (byte)1);
      }
   }

   private boolean hasDisasterTag(Entity entity) {
      return entity.getPersistentDataContainer().has(this.entityTagKey, PersistentDataType.BYTE);
   }

   private boolean hasMeteorTag(Entity entity) {
      return entity.getPersistentDataContainer().has(this.meteorTagKey, PersistentDataType.BYTE);
   }

   private void ghastCry(Location center) {
      center.getWorld().playSound(center, org.bukkit.Sound.ENTITY_GHAST_SCREAM, 2.0F, 1.0F);
      this.spawnMobNear(center, EntityType.GHAST, 25);
   }

   private void netherCataclysm(Location center) {
      center.getWorld().createExplosion(center, 5.0F, false, false);
      this.changeSurface(center, 8, new Material[]{Material.STONE}, Material.NETHERRACK, 1000);
      center.getWorld().spawnParticle(org.bukkit.Particle.SOUL_FIRE_FLAME, center, 100, 6.0, 4.0, 6.0, 0.03);
   }

   private void lightningChainStrike(Location center, int index) {
      Location strike = center.clone().add((index + 1) * 3.0, 0.0, (index + 1) * 3.0);
      strike = this.randomSurfaceAt(strike);
      strike.getWorld().strikeLightningEffect(strike);
      this.damageLivingEntities(strike, 5.0, 4.0);
   }

   private void falseDeath(Location center) {
      center.getWorld().createExplosion(center, 3.0F, false, false);
      this.applyToPlayers(center, 10.0, new EffectSpec(PotionEffectType.WITHER, 5, 0));
      center.getWorld().spawnParticle(org.bukkit.Particle.SOUL, center, 60, 2.0, 2.0, 2.0, 0.05);
   }

   private void applyToPlayers(Location center, double radius, EffectSpec... effects) {
      for (Player player : this.playersNear(center, radius)) {
         for (EffectSpec effect : effects) {
            player.addPotionEffect(new PotionEffect(effect.type, effect.seconds * 20, effect.amplifier));
         }
      }
   }

   private void applyToLiving(Location center, double radius, PotionEffectType type, int seconds, int amplifier) {
      for (Entity entity : center.getWorld().getNearbyEntities(center, radius, radius, radius)) {
         if (entity instanceof LivingEntity living) {
            living.addPotionEffect(new PotionEffect(type, seconds * 20, amplifier));
         }
      }
   }

   private void damageLivingEntities(Location center, double damage, double radius) {
      for (Entity entity : center.getWorld().getNearbyEntities(center, radius, radius, radius)) {
         if (entity instanceof LivingEntity living) {
            living.damage(damage);
         }
      }
   }

   private List<Player> playersNear(Location center, double radius) {
      double radiusSquared = radius * radius;
      return center.getWorld().getPlayers().stream()
         .filter(player -> player.getLocation().distanceSquared(center) <= radiusSquared)
         .toList();
   }

   private void spawnMobNear(Location center, EntityType type, int radius) {
      Location spawn = this.randomSurface(center, radius);
      this.spawnMobAt(spawn, type);
   }

   private void spawnMobAt(Location location, EntityType type) {
      World world = location.getWorld();
      if (world != null && !this.isExcludedWorld(world)) {
         world.spawnEntity(location, type);
      }
   }

   private Location randomSurface(Location center, int radius) {
      int x = center.getBlockX() + this.random.nextInt(radius * 2 + 1) - radius;
      int z = center.getBlockZ() + this.random.nextInt(radius * 2 + 1) - radius;
      return this.randomSurfaceAt(new Location(center.getWorld(), x + 0.5, center.getY(), z + 0.5));
   }

   private Location randomSurfaceWithinRadius(Location center, int radius) {
      World world = center.getWorld();
      if (world == null) {
         return center;
      }

      for (int attempt = 0; attempt < 16; attempt++) {
         double angle = this.random.nextDouble() * Math.PI * 2.0;
         double distance = Math.sqrt(this.random.nextDouble()) * Math.max(0, radius - 1);
         int x = center.getBlockX() + (int)Math.round(Math.cos(angle) * distance);
         int z = center.getBlockZ() + (int)Math.round(Math.sin(angle) * distance);
         double dx = x + 0.5 - center.getX();
         double dz = z + 0.5 - center.getZ();
         if (dx * dx + dz * dz > radius * radius || !world.isChunkLoaded(x >> 4, z >> 4)) {
            continue;
         }
         return this.randomSurfaceAt(new Location(world, x + 0.5, center.getY(), z + 0.5));
      }

      return this.randomSurfaceAt(center);
   }

   private Location randomSurfaceAt(Location location) {
      World world = location.getWorld();
      if (world == null) {
         return location;
      }
      return world.getHighestBlockAt(location.getBlockX(), location.getBlockZ(), HeightMap.MOTION_BLOCKING).getLocation().add(0.5, 1.0, 0.5);
   }

   private Location randomSafeSurface(Location origin, int radius) {
      for (int attempt = 0; attempt < 12; attempt++) {
         Location surface = this.randomSurface(origin, radius);
         Block feet = surface.getBlock();
         Block head = feet.getRelative(0, 1, 0);
         if (feet.getType().isAir() && head.getType().isAir()) {
            return surface;
         }
      }
      return null;
   }

   private void fillAir(Location center, int radius, int yBelow, int yAbove, Material material, int maximumChanges) {
      this.changeBlocks(center, radius, yBelow, yAbove, new Material[]{Material.AIR, Material.CAVE_AIR, Material.VOID_AIR}, material, maximumChanges);
   }

   private void changeSurface(Location center, int radius, Material[] from, Material to, int maximumChanges) {
      World world = center.getWorld();
      int changed = 0;
      int radiusSquared = radius * radius;
      for (int x = center.getBlockX() - radius; x <= center.getBlockX() + radius && changed < maximumChanges; x++) {
         for (int z = center.getBlockZ() - radius; z <= center.getBlockZ() + radius && changed < maximumChanges; z++) {
            int dx = x - center.getBlockX();
            int dz = z - center.getBlockZ();
            if (dx * dx + dz * dz > radiusSquared) {
               continue;
            }
            Block surface = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING);
            if (Arrays.asList(from).contains(surface.getType()) && this.changeBlock(surface, to)) {
               changed++;
            }
         }
      }
   }

   private void changeBlocks(Location center, int radius, int yBelow, int yAbove, Material[] from, Material to, int maximumChanges) {
      World world = center.getWorld();
      int changed = 0;
      int radiusSquared = radius * radius;
      for (int x = center.getBlockX() - radius; x <= center.getBlockX() + radius && changed < maximumChanges; x++) {
         for (int z = center.getBlockZ() - radius; z <= center.getBlockZ() + radius && changed < maximumChanges; z++) {
            int dx = x - center.getBlockX();
            int dz = z - center.getBlockZ();
            if (dx * dx + dz * dz > radiusSquared) {
               continue;
            }
            for (int y = center.getBlockY() + yBelow; y <= center.getBlockY() + yAbove && changed < maximumChanges; y++) {
               if (y < world.getMinHeight() || y >= world.getMaxHeight()) {
                  continue;
               }
               Block block = world.getBlockAt(x, y, z);
               if (Arrays.asList(from).contains(block.getType()) && this.changeBlock(block, to)) {
                  changed++;
               }
            }
         }
      }
   }

   private boolean changeBlock(Block block, Material material) {
      if (block.getType() == material || block.getState() instanceof TileState) {
         return false;
      }

      World world = block.getWorld();
      if (this.isExcludedWorld(world)) {
         return false;
      }

      BlockPosition position = new BlockPosition(world.getName(), block.getX(), block.getY(), block.getZ());
      String appliedData = Bukkit.createBlockData(material).getAsString();
      String currentData = block.getBlockData().getAsString();
      if (currentData.equals(appliedData)) {
         return false;
      }

      BlockBackup previous = this.backups.get(position);
      if (previous == null) {
         if (this.backups.size() >= MAX_BACKUP_BLOCKS) {
            if (!this.backupLimitWarned) {
               this.backupLimitWarned = true;
               this.plugin.getLogger().warning("Rejestr odtwarzania katastrof osiągnął limit; kolejne zmiany bloków zostały pominięte.");
            }
            return false;
         }
         this.backups.put(position, new BlockBackup(currentData, appliedData));
      } else {
         this.backups.put(position, new BlockBackup(previous.originalData, appliedData));
      }

      block.setBlockData(Bukkit.createBlockData(appliedData), false);
      this.dirty = true;
      return true;
   }

   private BlockPosition backupExplosionBlock(Block block) {
      if (block.getState() instanceof TileState || this.isExcludedWorld(block.getWorld())) {
         return null;
      }

      BlockPosition position = new BlockPosition(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
      String currentData = block.getBlockData().getAsString();
      BlockBackup previous = this.backups.get(position);
      if (previous == null) {
         if (this.backups.size() >= MAX_BACKUP_BLOCKS) {
            if (!this.backupLimitWarned) {
               this.backupLimitWarned = true;
               this.plugin.getLogger().warning("Rejestr odtwarzania katastrof osiągnął limit; nadmiarowe bloki meteorytu nie zostaną zniszczone.");
            }
            return null;
         }
         this.backups.put(position, new BlockBackup(currentData, Bukkit.createBlockData(Material.AIR).getAsString()));
      } else {
         this.backups.put(position, new BlockBackup(previous.originalData, Bukkit.createBlockData(Material.AIR).getAsString()));
      }
      this.dirty = true;
      return position;
   }

   private void refreshExplosionBackups(List<BlockPosition> positions, World world) {
      if (world == null) {
         return;
      }
      for (BlockPosition position : positions) {
         BlockBackup backup = this.backups.get(position);
         if (backup != null && position.worldName.equals(world.getName())) {
            String appliedData = world.getBlockAt(position.x, position.y, position.z).getBlockData().getAsString();
            this.backups.put(position, new BlockBackup(backup.originalData, appliedData));
         }
      }
      this.dirty = true;
      this.saveBackupsIfDirty();
   }

   private void restoreBackups(CommandSender sender) {
      if (this.restoring) {
         sender.sendMessage("§cOdtwarzanie terenu już trwa.");
         return;
      }

      if (this.backups.isEmpty()) {
         sender.sendMessage("§eNie ma zmian terenu zapisanych przez katastrofy do odtworzenia.");
         return;
      }

      this.restoring = true;
      List<BlockPosition> positions = new ArrayList<>(this.backups.keySet());
      sender.sendMessage("§eRozpoczęto odtwarzanie " + positions.size() + " zapisanych bloków...");
      new BukkitRunnable() {
         private int index;
         private int restored;
         private int changedSinceDisaster;
         private int unavailable;

         @Override
         public void run() {
            int end = Math.min(this.index + RESTORE_BATCH_SIZE, positions.size());
            while (this.index < end) {
               BlockPosition position = positions.get(this.index++);
               BlockBackup backup = DisasterService.this.backups.get(position);
               if (backup == null) {
                  continue;
               }

               World world = Bukkit.getWorld(position.worldName);
               if (world == null || DisasterService.this.isExcludedWorld(world)) {
                  this.unavailable++;
                  continue;
               }

               Block block = world.getBlockAt(position.x, position.y, position.z);
               String currentData = block.getBlockData().getAsString();
               if (currentData.equals(backup.appliedData)) {
                  try {
                     block.setBlockData(Bukkit.createBlockData(backup.originalData), false);
                     this.restored++;
                  } catch (IllegalArgumentException exception) {
                     DisasterService.this.plugin.getLogger().log(Level.WARNING, "Nie można odtworzyć bloku " + position + ".", exception);
                     this.changedSinceDisaster++;
                  }
               } else {
                  this.changedSinceDisaster++;
               }
               DisasterService.this.backups.remove(position);
               DisasterService.this.dirty = true;
            }

            if (this.index >= positions.size()) {
               this.cancel();
               DisasterService.this.restoring = false;
               DisasterService.this.saveBackupsIfDirty();
               sender.sendMessage("§aOdtworzono §f" + this.restored + " §abloków. Pominięto zmienione ręcznie: §f" + this.changedSinceDisaster + "§a; niezaładowane światy: §f" + this.unavailable + "§a.");
            }
         }
      }.runTaskTimer(this.plugin, 0L, 1L);
   }

   private void loadBackups() {
      if (!this.backupFile.isFile()) {
         return;
      }

      YamlConfiguration configuration = YamlConfiguration.loadConfiguration(this.backupFile);
      for (Map<?, ?> record : configuration.getMapList("blocks")) {
         Object worldValue = record.get("world");
         Object xValue = record.get("x");
         Object yValue = record.get("y");
         Object zValue = record.get("z");
         Object originalValue = record.get("original");
         Object appliedValue = record.get("applied");
         if (worldValue instanceof String worldName && xValue instanceof Number x && yValue instanceof Number y && zValue instanceof Number z
            && originalValue instanceof String original && appliedValue instanceof String applied) {
            this.backups.put(new BlockPosition(worldName, x.intValue(), y.intValue(), z.intValue()), new BlockBackup(original, applied));
         }
      }

      if (!this.backups.isEmpty()) {
         this.plugin.getLogger().info("Wczytano " + this.backups.size() + " zapisanych zmian terenu do odtworzenia.");
      }
   }

   private void saveBackupsIfDirty() {
      if (!this.dirty) {
         return;
      }

      YamlConfiguration configuration = new YamlConfiguration();
      List<Map<String, Object>> records = new ArrayList<>(this.backups.size());
      for (Map.Entry<BlockPosition, BlockBackup> entry : this.backups.entrySet()) {
         BlockPosition position = entry.getKey();
         BlockBackup backup = entry.getValue();
         Map<String, Object> record = new LinkedHashMap<>();
         record.put("world", position.worldName);
         record.put("x", position.x);
         record.put("y", position.y);
         record.put("z", position.z);
         record.put("original", backup.originalData);
         record.put("applied", backup.appliedData);
         records.add(record);
      }
      configuration.set("blocks", records);

      try {
         File parent = this.backupFile.getParentFile();
         if (!parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("Nie można utworzyć folderu " + parent);
         }
         configuration.save(this.backupFile);
         this.dirty = false;
      } catch (IOException exception) {
         this.plugin.getLogger().log(Level.SEVERE, "Nie można zapisać kopii zmian bloków katastrof.", exception);
      }
   }

   private int removeTaggedMeteorEntities() {
      int removed = 0;
      for (World world : Bukkit.getWorlds()) {
         for (Entity entity : world.getEntities()) {
            if (this.hasMeteorTag(entity)) {
               this.removeMeteorDisplay(entity);
               entity.remove();
               removed++;
            }
         }
      }
      return removed;
   }

   private int removeTaggedMeteorShowerEntities() {
      int removed = 0;
      for (World world : Bukkit.getWorlds()) {
         for (Entity entity : world.getEntities()) {
            if (entity.getPersistentDataContainer().has(this.meteorShowerTagKey, PersistentDataType.BYTE)) {
               this.removeMeteorDisplay(entity);
               entity.remove();
               removed++;
            }
         }
      }
      return removed;
   }

   private void removeTaggedTornadoEntities() {
      for (World world : Bukkit.getWorlds()) {
         for (Entity entity : world.getEntities()) {
            if (entity.getPersistentDataContainer().has(this.tornadoDisplayTagKey, PersistentDataType.BYTE)
               || entity.getPersistentDataContainer().has(this.tornadoDebrisTagKey, PersistentDataType.BYTE)) {
               entity.remove();
            }
         }
      }
   }

   private interface ManagedDisaster {
      void stop();
   }

   private final class RepeatingDisasterTask extends BukkitRunnable implements ManagedDisaster {
      private final Location center;
      private final UUID targetId;
      private final Disaster disaster;
      private final long intervalTicks;
      private final IntConsumer action;
      private long elapsedTicks;
      private int iteration;
      private boolean finished;

      private RepeatingDisasterTask(Location center, UUID targetId, Disaster disaster, long intervalTicks, IntConsumer action) {
         this.center = center.clone();
         this.targetId = targetId;
         this.disaster = disaster;
         this.intervalTicks = intervalTicks;
         this.action = action;
      }

      @Override
      public void run() {
         Player target = Bukkit.getPlayer(this.targetId);
         World world = this.center.getWorld();
         if (this.finished || this.elapsedTicks >= LONG_DISASTER_DURATION_TICKS
            || target == null || !target.isOnline() || !target.getWorld().equals(world)
            || DisasterService.this.isExcludedWorld(world)
            || !world.isChunkLoaded(this.center.getBlockX() >> 4, this.center.getBlockZ() >> 4)) {
            this.stop();
            return;
         }

         this.action.accept(this.iteration++);
         this.elapsedTicks += this.intervalTicks;
         DisasterService.this.saveBackupsIfDirty();
      }

      @Override
      public void stop() {
         if (this.finished) {
            return;
         }
         this.finished = true;
         this.cancel();
         DisasterService.this.unregisterTimedDisaster(this.disaster, this);
         DisasterService.this.saveBackupsIfDirty();
      }
   }

   private final class MeteorShowerTask extends BukkitRunnable implements ManagedDisaster {
      private final UUID targetId;
      private final Location center;
      private int elapsedTicks;
      private boolean finished;

      private MeteorShowerTask(Location center, UUID targetId) {
         this.center = center.clone();
         this.targetId = targetId;
      }

      @Override
      public void run() {
         World world = this.center.getWorld();
         Player target = Bukkit.getPlayer(this.targetId);
         if (this.elapsedTicks >= LONG_DISASTER_DURATION_TICKS
            || DisasterService.this.isExcludedWorld(world)
            || !world.isChunkLoaded(this.center.getBlockX() >> 4, this.center.getBlockZ() >> 4)
            || target == null || !target.isOnline()) {
            this.stop();
            return;
         }

         if (!target.getWorld().equals(world) || DisasterService.this.isExcludedWorld(target.getWorld())) {
            this.stop();
            return;
         }
         this.center.setX(target.getLocation().getX());
         this.center.setZ(target.getLocation().getZ());

         DisasterService.this.launchMeteor(this.center, 4.0F, true);
         this.elapsedTicks += METEOR_SHOWER_INTERVAL_TICKS;
      }

      @Override
      public void stop() {
         this.finish();
      }

      private void finish() {
         if (this.finished) {
            return;
         }
         this.finished = true;
         this.cancel();
         DisasterService.this.activeMeteorShowers.remove(this);
         DisasterService.this.unregisterTimedDisaster(Disaster.METEOR_SHOWER, this);
         DisasterService.this.removeTaggedMeteorShowerEntities();
         DisasterService.this.saveBackupsIfDirty();
      }
   }

   private final class TornadoTask extends BukkitRunnable implements ManagedDisaster {
      private static final int DISPLAY_LAYERS = 12;
      private static final int DISPLAY_SEGMENTS = 18;
      private static final int DISPLAY_UPDATE_INTERVAL = 2;
      private static final double ROAM_RADIUS = 36.0;
      private static final double MOVE_SPEED = 0.2;
      private final UUID targetId;
      private final Location origin;
      private final Location center;
      private final World world;
      private final boolean previousStorm;
      private final boolean previousThundering;
      private final int previousWeatherDuration;
      private final int previousThunderDuration;
      private final List<BlockDisplay> displays = new ArrayList<>();
      private final List<FallingBlock> debris = new ArrayList<>();
      private final Map<UUID, Long> nextDamageTicks = new HashMap<>();
      private double directionX;
      private double directionZ;
      private double desiredDirectionX;
      private double desiredDirectionZ;
      private int nextDirectionChange;
      private int age;
      private int liftedBlocks;
      private boolean finished;

      private TornadoTask(Location spawn, UUID targetId) {
         this.targetId = targetId;
         this.origin = spawn.clone();
         this.center = spawn.clone();
         this.world = this.center.getWorld();
         this.previousStorm = this.world.hasStorm();
         this.previousThundering = this.world.isThundering();
         this.previousWeatherDuration = this.world.getWeatherDuration();
         this.previousThunderDuration = this.world.getThunderDuration();
         this.world.setStorm(true);
         this.world.setWeatherDuration(LONG_DISASTER_DURATION_TICKS);
         this.world.setThundering(true);
         this.world.setThunderDuration(LONG_DISASTER_DURATION_TICKS);
         this.chooseDirection();
         this.spawnDisplays();
         this.world.playSound(this.center, org.bukkit.Sound.WEATHER_RAIN, 2.0F, 0.5F);
         this.world.playSound(this.center, org.bukkit.Sound.ENTITY_PHANTOM_SWOOP, 1.8F, 0.55F);
      }

      @Override
      public void run() {
         if (this.age >= LONG_DISASTER_DURATION_TICKS
            || DisasterService.this.isExcludedWorld(this.center.getWorld())
            || !this.center.getWorld().isChunkLoaded(this.center.getBlockX() >> 4, this.center.getBlockZ() >> 4)) {
            this.finish();
            return;
         }

         this.age++;
         this.moveCenter();
         if (this.age % DISPLAY_UPDATE_INTERVAL == 0) {
            this.animateDisplays();
         }
         this.pullEntities();
         if (this.age % 10 == 0) {
            this.tryLiftBlocks();
            this.spawnTornadoClouds();
         }
         if (this.age % 80 == 0) {
            this.center.getWorld().playSound(
               this.center,
               org.bukkit.Sound.ENTITY_PHANTOM_SWOOP,
               1.8F,
               0.55F + DisasterService.this.random.nextFloat() * 0.25F
            );
         }
         if (this.age % 100 == 0) {
            DisasterService.this.saveBackupsIfDirty();
         }
      }

      private void chooseDirection() {
         double angle = DisasterService.this.random.nextDouble() * Math.PI * 2.0;
         this.desiredDirectionX = Math.cos(angle);
         this.desiredDirectionZ = Math.sin(angle);
         this.nextDirectionChange = this.age + 40 + DisasterService.this.random.nextInt(61);
      }

      private void moveCenter() {
         Player target = Bukkit.getPlayer(this.targetId);
         boolean chasingTarget = this.age >= TORNADO_CHASE_START_TICKS
            && target != null
            && target.isOnline()
            && target.getWorld().equals(this.center.getWorld());
         double dxFromOrigin = this.center.getX() - this.origin.getX();
         double dzFromOrigin = this.center.getZ() - this.origin.getZ();
         double distanceFromOrigin = Math.sqrt(dxFromOrigin * dxFromOrigin + dzFromOrigin * dzFromOrigin);

         if (chasingTarget) {
            double dxToTarget = target.getLocation().getX() - this.center.getX();
            double dzToTarget = target.getLocation().getZ() - this.center.getZ();
            double distanceToTarget = Math.sqrt(dxToTarget * dxToTarget + dzToTarget * dzToTarget);
            if (distanceToTarget > 2.5) {
               this.desiredDirectionX = dxToTarget / distanceToTarget;
               this.desiredDirectionZ = dzToTarget / distanceToTarget;
            } else {
               this.desiredDirectionX = -dzToTarget / Math.max(0.001, distanceToTarget);
               this.desiredDirectionZ = dxToTarget / Math.max(0.001, distanceToTarget);
            }
         } else if (distanceFromOrigin > ROAM_RADIUS) {
            double distance = Math.max(0.001, distanceFromOrigin);
            this.desiredDirectionX = -dxFromOrigin / distance;
            this.desiredDirectionZ = -dzFromOrigin / distance;
         } else if (this.age >= this.nextDirectionChange) {
            this.chooseDirection();
         }

         this.directionX += (this.desiredDirectionX - this.directionX) * 0.035;
         this.directionZ += (this.desiredDirectionZ - this.directionZ) * 0.035;
         double directionLength = Math.sqrt(this.directionX * this.directionX + this.directionZ * this.directionZ);
         if (directionLength > 0.001) {
            this.directionX /= directionLength;
            this.directionZ /= directionLength;
         }
         this.center.add(this.directionX * MOVE_SPEED, 0.0, this.directionZ * MOVE_SPEED);

         World world = this.center.getWorld();
         int surfaceY = world.getHighestBlockYAt(this.center.getBlockX(), this.center.getBlockZ(), HeightMap.MOTION_BLOCKING) + 1;
         this.center.setY(surfaceY);
      }

      private void spawnDisplays() {
         World world = this.center.getWorld();
         Material[] palette = {
            Material.GRAY_CONCRETE,
            Material.LIGHT_GRAY_CONCRETE,
            Material.GRAY_WOOL,
            Material.LIGHT_GRAY_WOOL,
            Material.GRAY_CONCRETE_POWDER,
            Material.LIGHT_GRAY_CONCRETE_POWDER
         };

         for (int layer = 0; layer < DISPLAY_LAYERS; layer++) {
            for (int segment = 0; segment < DISPLAY_SEGMENTS; segment++) {
               int shade = Math.floorMod(segment + layer * 2, 12);
               Material material = switch (shade) {
                  case 0, 1, 6 -> Material.LIGHT_GRAY_CONCRETE;
                  case 3, 9 -> Material.GRAY_WOOL;
                  case 5 -> Material.LIGHT_GRAY_CONCRETE_POWDER;
                  case 11 -> Material.LIGHT_GRAY_WOOL;
                  default -> palette[0];
               };
               BlockDisplay display = world.spawn(this.center, BlockDisplay.class, entity -> {
                  entity.setBlock(material.createBlockData());
                  entity.setTransformation(new Transformation(
                     new Vector3f(-1.0F, -1.0F, -1.0F),
                     new Quaternionf(),
                     new Vector3f(2.0F, 2.0F, 2.0F),
                     new Quaternionf()
                  ));
                  entity.setDisplayWidth(2.0F);
                  entity.setDisplayHeight(2.0F);
                  entity.setInterpolationDuration(DISPLAY_UPDATE_INTERVAL);
                  entity.setTeleportDuration(DISPLAY_UPDATE_INTERVAL);
                  entity.setInvulnerable(true);
                  entity.setGravity(false);
                  entity.setSilent(true);
                  entity.getPersistentDataContainer().set(DisasterService.this.tornadoDisplayTagKey, PersistentDataType.BYTE, (byte)1);
               });
               this.displays.add(display);
            }
         }
      }

      private void animateDisplays() {
         int index = 0;
         double rotation = this.age * 0.085;
         for (int layer = 0; layer < DISPLAY_LAYERS; layer++) {
            double fraction = layer / (double)(DISPLAY_LAYERS - 1);
            double radius = 1.7 + fraction * 3.7;
            double y = this.center.getY() + 1.0 + layer * 1.25;
            for (int segment = 0; segment < DISPLAY_SEGMENTS; segment++) {
               BlockDisplay display = this.displays.get(index++);
               double angle = rotation + layer * 0.38 + segment * Math.PI * 2.0 / DISPLAY_SEGMENTS;
               Location position = new Location(
                  this.center.getWorld(),
                  this.center.getX() + Math.cos(angle) * radius,
                  y,
                  this.center.getZ() + Math.sin(angle) * radius
               );
               if (!display.isDead()) {
                  display.teleport(position);
               }
            }
         }
      }

      private void spawnTornadoClouds() {
         World world = this.center.getWorld();
         for (int puff = 0; puff < 8; puff++) {
            double height = DisasterService.this.random.nextDouble() * 14.0;
            double radius = 1.8 + height / 14.0 * 3.5;
            double angle = this.age * 0.08 + puff * Math.PI * 2.0 / 8.0;
            Location cloud = this.center.clone().add(Math.cos(angle) * radius, height, Math.sin(angle) * radius);
            world.spawnParticle(org.bukkit.Particle.CLOUD, cloud, 4, 0.35, 0.55, 0.35, 0.02);
         }
      }

      private void pullEntities() {
         for (Entity entity : this.world.getNearbyEntities(this.center, 12.0, 18.0, 12.0)) {
            if (!(entity instanceof LivingEntity) && !(entity instanceof Item)) {
               continue;
            }
            if (entity instanceof Player player && player.getGameMode() == GameMode.SPECTATOR) {
               continue;
            }

            double dx = entity.getLocation().getX() - this.center.getX();
            double dz = entity.getLocation().getZ() - this.center.getZ();
            double distance = Math.sqrt(dx * dx + dz * dz);
            double divisor = Math.max(0.5, distance);
            if (distance > 7.0) {
               double windStrength = (12.0 - distance) / 5.0;
               entity.setVelocity(new Vector(
                  this.directionX * 0.36 - dx / divisor * 0.14,
                  0.05 * windStrength,
                  this.directionZ * 0.36 - dz / divisor * 0.14
               ));
               continue;
            }

            double pull = 0.12 + Math.min(0.32, distance * 0.035);
            double spin = 0.48 + Math.min(0.28, distance * 0.025);
            double velocityX = -dx / divisor * pull - dz / divisor * spin + this.directionX * 0.18;
            double velocityZ = -dz / divisor * pull + dx / divisor * spin + this.directionZ * 0.18;
            double velocityY = distance < 2.0 ? 0.62 : 0.34;
            if (entity.getLocation().getY() > this.center.getY() + 11.0) {
               velocityY = 0.08;
            }
            entity.setVelocity(new Vector(velocityX, velocityY, velocityZ));

            if (entity instanceof LivingEntity living && this.age >= this.nextDamageTicks.getOrDefault(entity.getUniqueId(), 0L)) {
               living.damage(2.0);
               this.nextDamageTicks.put(entity.getUniqueId(), (long)this.age + 20L);
            }
         }
      }

      private void tryLiftBlocks() {
         if (this.liftedBlocks >= TORNADO_MAX_LIFTED_BLOCKS
            || DisasterService.this.backups.size() >= MAX_BACKUP_BLOCKS) {
            return;
         }

         World world = this.center.getWorld();
         for (int attempt = 0; attempt < 3 && this.liftedBlocks < TORNADO_MAX_LIFTED_BLOCKS; attempt++) {
            if (DisasterService.this.random.nextDouble() >= 0.08) {
               continue;
            }

            int x = this.center.getBlockX() + DisasterService.this.random.nextInt(13) - 6;
            int z = this.center.getBlockZ() + DisasterService.this.random.nextInt(13) - 6;
            if (!world.isChunkLoaded(x >> 4, z >> 4)) {
               continue;
            }
            int topY = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING);
            List<Block> candidates = new ArrayList<>();
            for (int y = topY; y >= Math.max(world.getMinHeight(), topY - 5); y--) {
               Block block = world.getBlockAt(x, y, z);
               if (this.isLiftableBlock(block)) {
                  candidates.add(block);
               }
            }
            if (candidates.isEmpty()) {
               continue;
            }

            Block block = candidates.get(DisasterService.this.random.nextInt(candidates.size()));
            BlockData blockData = block.getBlockData().clone();
            if (!DisasterService.this.changeBlock(block, Material.AIR)) {
               continue;
            }

            FallingBlock flyingBlock = world.spawnFallingBlock(block.getLocation().add(0.5, 0.5, 0.5), blockData);
            flyingBlock.setDropItem(false);
            flyingBlock.setHurtEntities(false);
            flyingBlock.getPersistentDataContainer().set(DisasterService.this.tornadoDebrisTagKey, PersistentDataType.BYTE, (byte)1);
            double dx = this.center.getX() - flyingBlock.getLocation().getX();
            double dz = this.center.getZ() - flyingBlock.getLocation().getZ();
            double distance = Math.max(0.5, Math.sqrt(dx * dx + dz * dz));
            flyingBlock.setVelocity(new Vector(-dz / distance * 0.55, 0.85, dx / distance * 0.55));
            this.debris.add(flyingBlock);
            this.liftedBlocks++;
         }
      }

      private boolean isLiftableBlock(Block block) {
         if (block.getState() instanceof TileState || DisasterService.this.isExcludedWorld(block.getWorld())) {
            return false;
         }
         String name = block.getType().name();
         return block.getType() == Material.GRASS_BLOCK
            || block.getType() == Material.DIRT
            || block.getType() == Material.COARSE_DIRT
            || block.getType() == Material.ROOTED_DIRT
            || name.endsWith("_PLANKS")
            || name.endsWith("_LEAVES")
            || name.endsWith("_LOG")
            || name.endsWith("_WOOD");
      }

      @Override
      public void stop() {
         this.finish();
      }

      private void finish() {
         if (this.finished) {
            return;
         }
         this.finished = true;
         this.cancel();
         this.world.setStorm(this.previousStorm);
         this.world.setWeatherDuration(Math.max(0, this.previousWeatherDuration - this.age));
         this.world.setThundering(this.previousThundering);
         this.world.setThunderDuration(Math.max(0, this.previousThunderDuration - this.age));
         for (BlockDisplay display : this.displays) {
            if (!display.isDead()) {
               display.remove();
            }
         }
         for (FallingBlock block : this.debris) {
            if (!block.isDead()) {
               block.remove();
            }
         }
         this.nextDamageTicks.clear();
         this.debris.clear();
         DisasterService.this.activeTornadoes.remove(this);
         DisasterService.this.unregisterTimedDisaster(Disaster.TORNADO, this);
         DisasterService.this.saveBackupsIfDirty();
      }
   }

   private boolean isExcludedWorld(World world) {
      return world.getName().equalsIgnoreCase(EXCLUDED_WORLD);
   }

   private enum Disaster {
      METEOR_SHOWER("meteor_shower", "Deszcz meteorytów", true, true),
      ZOMBIE_APOCALYPSE("zombie_apocalypse", "Apokalipsa zombie", false, true),
      FLOOD("flood", "Potop", true, false),
      SKY_WRATH("sky_wrath", "Uderzenie niebios", false, true),
      EARTHQUAKE("earthquake", "Trzęsienie ziemi", true, true),
      ACID_RAIN("acid_rain", "Kwaśny deszcz", true, true),
      SPIDER_INVASION("spider_invasion", "Inwazja pająków", true, true),
      DROUGHT_FIRE("drought_fire", "Susza i pożar", true, false),
      RAGE_PLAGUE("rage_plague", "Plaga szału", false, true),
      HELL_METEOR("hell_meteor", "Piekielny meteor", true, false),
      BLIZZARD("blizzard", "Blizzard", false, false),
      GOLDEN_FLASH("golden_flash", "Złoty blask", false, false),
      WITHER_BOMB("wither_bomb", "Witherowa bomba", false, false),
      EXPLOSIVE_RAIN("explosive_rain", "Eksplozywny deszcz", false, true),
      TORNADO("tornado", "Tornado", true, true),
      TOXIC_FOG("toxic_fog", "Trująca mgła", false, false),
      ANVIL_RAIN("anvil_rain", "Deszcz kowadeł", false, true),
      TOXIC_GAS("toxic_gas", "Toksyczny gaz", false, false),
      TELEPORT_CHAOS("teleport_chaos", "Teleportacyjny chaos", false, false),
      MAGNETIC_STORM("magnetic_storm", "Magnetyczny sztorm", false, false),
      TIME_STOP("time_stop", "Zatrzymanie czasu", false, false),
      OCEAN_WAVE("ocean_wave", "Oceaniczna fala", true, false),
      STICKY_BOG("sticky_bog", "Lepkie bagno", true, false),
      NIGHTMARE("nightmare", "Koszmar nocny", false, false),
      LAVA_GEYSER("lava_geyser", "Lawowy gejzer", true, false),
      FREEZE("freeze", "Zamrożenie", true, false),
      SHOCK("shock", "Porażenie", false, false),
      DEATH_FLASH("death_flash", "Błysk śmierci", false, false),
      SPIDER_MAZE("spider_maze", "Pajęczy labirynt", true, false),
      SOUL_SAND_BOG("soul_sand_bog", "Piaskowe bagno", true, false),
      CHORUS_CHAOS("chorus_chaos", "Chorusowy rozpad", false, true),
      FIERY_BREATH("fiery_breath", "Ognisty oddech", false, true),
      GHAST_CRY("ghast_cry", "Płacz ghasta", false, false),
      NETHER_CATACLYSM("nether_cataclysm", "Netherowy kataklizm", true, false),
      OCEAN_DRAIN("ocean_drain", "Wysysacz oceanów", true, false),
      LIGHTNING_CHAIN("lightning_chain", "Łańcuch piorunów", false, true),
      GRAVITY_TRAP("gravity_trap", "Pułapka grawitacyjna", false, false),
      LEVITATION_ANOMALY("levitation_anomaly", "Lewitacyjna anomalia", false, false),
      FALSE_DEATH("false_death", "Fałszywa śmierć", false, false);

      private final String id;
      private final String displayName;
      private final boolean changesBlocks;
      private final boolean timed;

      Disaster(String id, String displayName, boolean changesBlocks, boolean timed) {
         this.id = id;
         this.displayName = displayName;
         this.changesBlocks = changesBlocks;
         this.timed = timed;
      }

      private static Disaster fromId(String id) {
         return Arrays.stream(values()).filter(disaster -> disaster.id.equalsIgnoreCase(id)).findFirst().orElse(null);
      }
   }

   private record EffectSpec(PotionEffectType type, int seconds, int amplifier) {
   }

   private record BlockPosition(String worldName, int x, int y, int z) {
   }

   private record BlockBackup(String originalData, String appliedData) {
   }
}
