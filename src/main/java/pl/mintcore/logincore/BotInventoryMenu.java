package pl.mintcore.logincore;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

public final class BotInventoryMenu implements Listener {
   private static final String[] EQUIPMENT_SLOTS = new String[]{"hand", "offhand", "helmet", "chestplate", "leggings", "boots"};
   private static final int[] EQUIPMENT_MENU_SLOTS = new int[]{0, 1, 2, 3, 4, 5};
   private static final int CONTENTS_MENU_START = 9;
   private static final int CONTENTS_SLOTS = 36;
   private static final String TITLE = "Ekwipunek bota: ";
   private final LoginCore plugin;

   public BotInventoryMenu(LoginCore plugin) {
      this.plugin = plugin;
   }

   public boolean open(Player player, String botName) {
      if (!this.plugin.getBotService().containsBot(botName)) {
         return false;
      } else {
         BotInventoryMenu.BotInventoryHolder holder = new BotInventoryMenu.BotInventoryHolder(botName);
         Inventory inventory = Bukkit.createInventory(holder, 54, "Ekwipunek bota: " + botName);
         holder.inventory = inventory;

         for (int index = 0; index < EQUIPMENT_SLOTS.length; index++) {
            inventory.setItem(EQUIPMENT_MENU_SLOTS[index], this.plugin.getBotItem(botName, EQUIPMENT_SLOTS[index]));
         }

         List<ItemStack> contents = this.plugin.getBotStoredItems(botName);

         for (int index = 0; index < Math.min(contents.size(), 36); index++) {
            inventory.setItem(9 + index, contents.get(index));
         }

         ItemStack barrier = new ItemStack(Material.BARRIER);
         ItemMeta meta = barrier.getItemMeta();
         meta.displayName(LoginListener.text("&c"));
         barrier.setItemMeta(meta);

         for (int slot = 6; slot < 9; slot++) {
            inventory.setItem(slot, barrier);
         }

         for (int slot = 45; slot < 54; slot++) {
            inventory.setItem(slot, barrier);
         }

         player.openInventory(inventory);
         return true;
      }
   }

   @EventHandler
   public void onInventoryClick(InventoryClickEvent event) {
      if (event.getView().getTopInventory().getHolder() instanceof BotInventoryMenu.BotInventoryHolder
         && event.getClickedInventory() == event.getView().getTopInventory()) {
         int slot = event.getRawSlot();
         if (slot >= 6 && slot <= 8 || slot >= 45) {
            event.setCancelled(true);
         }
      }
   }

   @EventHandler
   public void onInventoryDrag(InventoryDragEvent event) {
      if (event.getView().getTopInventory().getHolder() instanceof BotInventoryMenu.BotInventoryHolder) {
         if (event.getRawSlots().stream().anyMatch(slot -> slot >= 6 && slot <= 8 || slot >= 45 && slot < 54)) {
            event.setCancelled(true);
         }
      }
   }

   @EventHandler
   public void onInventoryClose(InventoryCloseEvent event) {
      if (event.getView().getTopInventory().getHolder() instanceof BotInventoryMenu.BotInventoryHolder holder) {
         if (this.plugin.getBotService().containsBot(holder.botName)) {
            Inventory inventory = event.getView().getTopInventory();
            Map<String, ItemStack> equipment = new LinkedHashMap<>();

            for (int index = 0; index < EQUIPMENT_SLOTS.length; index++) {
               equipment.put(EQUIPMENT_SLOTS[index], inventory.getItem(EQUIPMENT_MENU_SLOTS[index]));
            }

            this.plugin.setBotItems(holder.botName, equipment);
            List<ItemStack> contents = new ArrayList<>();

            for (int slot = 9; slot < 45; slot++) {
               ItemStack item = inventory.getItem(slot);
               if (item != null && !item.getType().isAir()) {
                  contents.add(item.clone());
               }
            }

            this.plugin.setBotStoredItems(holder.botName, contents);
            this.plugin.getBotService().refreshEquipment(holder.botName);
         }
      }
   }

   private static final class BotInventoryHolder implements InventoryHolder {
      private final String botName;
      private Inventory inventory;

      private BotInventoryHolder(String botName) {
         this.botName = botName;
      }

      public Inventory getInventory() {
         return this.inventory;
      }
   }
}
