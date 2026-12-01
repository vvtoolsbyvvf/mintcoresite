package pl.mintcore.logincore;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;

final class FancyNpcsBridge {
   private static final String PLUGIN_NAME = "FancyNpcs";
   private static final String API_CLASS_NAME = "de.oliver.fancynpcs.api.FancyNpcsPlugin";
   private static final String DATA_CLASS_NAME = "de.oliver.fancynpcs.api.NpcData";
   private static final String EVENT_CLASS_NAME = "de.oliver.fancynpcs.api.events.NpcInteractEvent";
   private static final String SLOT_CLASS_NAME = "de.oliver.fancynpcs.api.utils.NpcEquipmentSlot";
   private final LoginCore plugin;
   private final Object fancyNpcs;
   private final Object npcManager;
   private final Object attributeManager;
   private final Class<?> eventClass;
   private final Class<?> slotClass;
   private final Constructor<?> dataConstructor;
   private final Method getNpcById;
   private final Method getAllNpcs;
   private final Method registerNpc;
   private final Method removeNpc;
   private final Method isLoaded;
   private final Method getNpcAdapter;
   private final Method getData;
   private final Method create;
   private final Method spawnForAll;
   private final Method removeForAll;
   private final Method moveForAll;
   private final Method updateForAll;
   private final Method getDataId;
   private final Method getDisplayName;
   private final Method getLocation;
   private final Method setLocation;
   private final Method setDisplayName;
   private final Method setShowInTab;
   private final Method setSkin;
   private final Method getAttributeByName;
   private final Method addAttribute;
   private final Method setCollidable;
   private final Method setTurnToPlayer;
   private final Method setVisibilityDistance;
   private final Method lookAt;
   private final Method getEquipment;
   private final Method setEquipment;
   private final Method createNpcFromData;

   FancyNpcsBridge(LoginCore plugin) {
      this.plugin = plugin;
      Plugin fancyPlugin = Bukkit.getPluginManager().getPlugin("FancyNpcs");
      if (fancyPlugin != null && fancyPlugin.isEnabled()) {
         ClassLoader loader = fancyPlugin.getClass().getClassLoader();

         try {
            Class<?> apiClass = Class.forName("de.oliver.fancynpcs.api.FancyNpcsPlugin", true, loader);
            Class<?> dataClass = Class.forName("de.oliver.fancynpcs.api.NpcData", true, loader);
            Class<?> npcClass = Class.forName("de.oliver.fancynpcs.api.Npc", true, loader);
            Class<?> managerClass = Class.forName("de.oliver.fancynpcs.api.NpcManager", true, loader);
            this.eventClass = Class.forName("de.oliver.fancynpcs.api.events.NpcInteractEvent", true, loader);
            this.slotClass = Class.forName("de.oliver.fancynpcs.api.utils.NpcEquipmentSlot", true, loader);
            this.fancyNpcs = invoke(apiClass.getMethod("get"), null);
            this.npcManager = invoke(apiClass.getMethod("getNpcManager"), this.fancyNpcs);
            this.attributeManager = invoke(apiClass.getMethod("getAttributeManager"), this.fancyNpcs);
            this.dataConstructor = dataClass.getConstructor(String.class, UUID.class, Location.class);
            this.getNpcById = managerClass.getMethod("getNpcById", String.class);
            this.getAllNpcs = managerClass.getMethod("getAllNpcs");
            this.registerNpc = managerClass.getMethod("registerNpc", npcClass);
            this.removeNpc = managerClass.getMethod("removeNpc", npcClass);
            this.isLoaded = managerClass.getMethod("isLoaded");
            this.getNpcAdapter = apiClass.getMethod("getNpcAdapter");
            this.createNpcFromData = Function.class.getMethod("apply", Object.class);
            this.getData = npcClass.getMethod("getData");
            this.create = npcClass.getMethod("create");
            this.spawnForAll = npcClass.getMethod("spawnForAll");
            this.removeForAll = npcClass.getMethod("removeForAll");
            this.moveForAll = npcClass.getMethod("moveForAll", boolean.class);
            this.updateForAll = npcClass.getMethod("updateForAll", boolean.class);
            this.getDataId = dataClass.getMethod("getId");
            this.getDisplayName = dataClass.getMethod("getDisplayName");
            this.getLocation = dataClass.getMethod("getLocation");
            this.setLocation = dataClass.getMethod("setLocation", Location.class);
            this.setDisplayName = dataClass.getMethod("setDisplayName", String.class);
            this.setShowInTab = dataClass.getMethod("setShowInTab", boolean.class);
            this.setSkin = dataClass.getMethod("setSkin", String.class);
            Class<?> attributeClass = Class.forName("de.oliver.fancynpcs.api.NpcAttribute", true, loader);
            Class<?> attributeManagerClass = Class.forName("de.oliver.fancynpcs.api.AttributeManager", true, loader);
            this.getAttributeByName = attributeManagerClass.getMethod("getAttributeByName", EntityType.class, String.class);
            this.addAttribute = dataClass.getMethod("addAttribute", attributeClass, String.class);
            this.setCollidable = dataClass.getMethod("setCollidable", boolean.class);
            this.setTurnToPlayer = dataClass.getMethod("setTurnToPlayer", boolean.class);
            this.setVisibilityDistance = dataClass.getMethod("setVisibilityDistance", int.class);
            this.lookAt = npcClass.getMethod("lookAt", Player.class, Location.class);
            this.getEquipment = dataClass.getMethod("getEquipment");
            this.setEquipment = dataClass.getMethod("setEquipment", Map.class);
         } catch (ReflectiveOperationException var10) {
            throw new IllegalStateException("Nie można odczytać API FancyNpcs. Zainstaluj zgodną wersję FancyNpcs.", var10);
         }
      } else {
         throw new IllegalStateException("Wymagany jest włączony plugin FancyNpcs.");
      }
   }

   boolean isLoaded() {
      return (Boolean)invoke(this.isLoaded, this.npcManager);
   }

   Object find(String id) {
      if (id != null && !id.isBlank()) {
         try {
            UUID.fromString(id);
         } catch (IllegalArgumentException var3) {
            return null;
         }

         return invoke(this.getNpcById, this.npcManager, id);
      } else {
         return null;
      }
   }

   Collection<?> allNpcs() {
      Object npcs = invoke(this.getAllNpcs, this.npcManager);
      if (npcs instanceof Collection<?> collection) {
         return new ArrayList<>(collection);
      }

      throw new IllegalStateException("FancyNpcs zwrócił nieprawidłową listę NPC.");
   }

   Object findOrCreate(String id, String botKey, Location location, String name) {
      Object existing = this.find(id);
      if (existing != null) {
         return existing;
      } else {
         try {
            String internalName = "ec" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
            UUID creator = UUID.nameUUIDFromBytes(("mintcore:" + botKey).getBytes(StandardCharsets.UTF_8));
            Object data = this.dataConstructor.newInstance(internalName, creator, location.clone());
            invoke(this.setDisplayName, data, name);
            invoke(this.setShowInTab, data, this.plugin.getConfig().getBoolean("bot.show-in-tab", true));
            invoke(this.setCollidable, data, false);
            invoke(this.setTurnToPlayer, data, false);
            invoke(this.setVisibilityDistance, data, 500);
            if (invoke(this.getNpcAdapter, this.fancyNpcs) instanceof Function<?, ?> npcFactory) {
               Object npc = invoke(this.createNpcFromData, npcFactory, data);
               invoke(this.registerNpc, this.npcManager, npc);
               invoke(this.create, npc);
               invoke(this.spawnForAll, npc);
               return npc;
            } else {
               throw new IllegalStateException("FancyNpcs zwrócił nieprawidłowy adapter NPC.");
            }
         } catch (ReflectiveOperationException var12) {
            throw new IllegalStateException("Nie udało się utworzyć NPC w FancyNpcs.", var12);
         }
      }
   }

   String id(Object npc) {
      return Objects.toString(invoke(this.getDataId, this.data(npc)), "");
   }

   boolean isRegistered(Object npc) {
      return npc != null && this.find(this.id(npc)) == npc;
   }

   boolean isSameNpc(Object first, Object second) {
      return first != null && second != null && this.id(first).equals(this.id(second));
   }

   Location location(Object npc) {
      Location location = (Location)invoke(this.getLocation, this.data(npc));
      return location == null ? null : location.clone();
   }

   String name(Object npc) {
      return Objects.toString(invoke(this.getDisplayName, this.data(npc)), "");
   }

   void disableAutomaticLookAt(Object npc) {
      invoke(this.setTurnToPlayer, this.data(npc), false);
      invoke(this.updateForAll, npc, false);
   }

   void setName(Object npc, String name) {
      invoke(this.setDisplayName, this.data(npc), name);
      invoke(this.updateForAll, npc, false);
   }

   void setNpcAttribute(Object npc, String name, String value) {
      Object attribute = invoke(this.getAttributeByName, this.attributeManager, EntityType.PLAYER, name);
      if (attribute == null) {
         this.plugin.getLogger().warning("FancyNpcs nie udostępnia atrybutu NPC: " + name + ".");
      } else {
         invoke(this.addAttribute, this.data(npc), attribute, value.toLowerCase(Locale.ROOT));
         invoke(this.updateForAll, npc, false);
      }
   }

   void setShowInTab(Object npc, boolean show) {
      invoke(this.setShowInTab, this.data(npc), show);
      invoke(this.removeForAll, npc);
      invoke(this.create, npc);
      invoke(this.spawnForAll, npc);
   }

   void setSkin(Object npc, String skinName) {
      invoke(this.setSkin, this.data(npc), skinName);
      invoke(this.removeForAll, npc);
      invoke(this.create, npc);
      invoke(this.spawnForAll, npc);
   }

   void lookAt(Object npc, Location target) {
      for (Player viewer : Bukkit.getOnlinePlayers()) {
         if (viewer.getWorld() == target.getWorld()) {
            invoke(this.lookAt, npc, viewer, target.clone());
         }
      }
   }

   void setLocation(Object npc, Location location) {
      Object data = this.data(npc);
      Location previous = (Location)invoke(this.getLocation, data);
      if (previous != null && previous.getWorld() != location.getWorld()) {
         invoke(this.removeForAll, npc);
      }

      invoke(this.setLocation, data, location.clone());
      if (previous == null || previous.getWorld() == location.getWorld()) {
         invoke(this.moveForAll, npc, false);
      }
   }

   void setEquipment(Object npc, String[] slotNames, Map<String, ItemStack> items) {
      Object data = this.data(npc);
      if (!(invoke(this.getEquipment, data) instanceof Map<?, ?> currentEquipment)) {
         throw new IllegalStateException("FancyNpcs zwrócił nieprawidłowy ekwipunek NPC.");
      } else {
         ConcurrentHashMap equipment = new ConcurrentHashMap();
         currentEquipment.forEach((slotx, itemx) -> {
            if (slotx != null && itemx instanceof ItemStack stack) {
               equipment.put(slotx, stack.clone());
            }
         });

         for (String slotName : slotNames) {
            Object slot = this.equipmentSlot(slotName);
            ItemStack item = items.get(slotName);
            if (item != null && !item.getType().isAir()) {
               equipment.put(slot, item.clone());
            } else {
               equipment.remove(slot);
            }
         }

         invoke(this.setEquipment, data, equipment);
         invoke(this.updateForAll, npc, false);
      }
   }

   void updateState(Object npc, String name, double health, double maxHealth, String[] slotNames, Map<String, ItemStack> items) {
      String displayName = name + String.format(Locale.ROOT, " <red>❤ %.1f/%.1f</red>", health, maxHealth);
      invoke(this.setDisplayName, this.data(npc), displayName);
      this.setEquipment(npc, slotNames, items);
   }

   void updateHealthHologram(Object npc, String name, double health, double maxHealth) {
      invoke(this.setDisplayName, this.data(npc), name + String.format(Locale.ROOT, " <red>❤ %.1f/%.1f</red>", health, maxHealth));
      invoke(this.updateForAll, npc, false);
   }

   void hide(Object npc) {
      invoke(this.removeForAll, npc);
   }

   void show(Object npc, Location location) {
      Location current = this.location(npc);
      if (current != null && current.getWorld() != location.getWorld()) {
         this.setLocation(npc, location);
      }

      invoke(this.spawnForAll, npc);
   }

   void delete(String id) {
      Object npc = this.find(id);
      if (npc != null) {
         this.hide(npc);
         invoke(this.removeNpc, this.npcManager, npc);
      }
   }

   void registerInteractions(Listener listener, EventExecutor executor) {
      if (!Event.class.isAssignableFrom(this.eventClass)) {
         throw new IllegalStateException("FancyNpcs click event is not a Bukkit event.");
      } else {
         Class<? extends Event> typedEventClass = (Class<? extends Event>)this.eventClass;
         Bukkit.getPluginManager().registerEvent(typedEventClass, listener, EventPriority.NORMAL, executor, this.plugin, false);
      }
   }

   static Object invoke(Method method, Object target, Object... arguments) {
      try {
         return method.invoke(target, arguments);
      } catch (IllegalAccessException var6) {
         throw new IllegalStateException("Brak dostępu do API FancyNpcs: " + method.getName(), var6);
      } catch (InvocationTargetException var7) {
         Throwable cause = var7.getCause();
         if (cause instanceof RuntimeException runtimeException) {
            throw runtimeException;
         } else if (cause instanceof Error error) {
            throw error;
         } else {
            throw new IllegalStateException("Błąd wywołania API FancyNpcs: " + method.getName(), cause);
         }
      }
   }

   private Object data(Object npc) {
      return invoke(this.getData, npc);
   }

   private Object equipmentSlot(String slotName) {
      String fancySlot = switch (slotName) {
         case "helmet" -> "HEAD";
         case "chestplate" -> "CHEST";
         case "leggings" -> "LEGS";
         case "boots" -> "FEET";
         case "hand" -> "MAINHAND";
         case "offhand" -> "OFFHAND";
         default -> throw new IllegalArgumentException("Nieznany slot ekwipunku bota: " + slotName);
      };

      try {
         return this.slotClass.getMethod("valueOf", String.class).invoke(null, fancySlot);
      } catch (ReflectiveOperationException var5) {
         throw new IllegalStateException("FancyNpcs nie udostępnia slotu ekwipunku " + fancySlot + ".", var5);
      }
   }
}
