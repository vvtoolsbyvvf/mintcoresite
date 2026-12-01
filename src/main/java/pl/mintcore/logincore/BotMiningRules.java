package pl.mintcore.logincore;

import org.bukkit.Material;
import org.bukkit.Tag;

final class BotMiningRules {
   private BotMiningRules() {
   }

   static boolean usesCorrectTool(Material block, Material tool) {
      if (tool == null) {
         return false;
      } else {
         String toolName = tool.name();
         return Tag.MINEABLE_PICKAXE.isTagged(block) && toolName.endsWith("_PICKAXE")
            || Tag.MINEABLE_AXE.isTagged(block) && toolName.endsWith("_AXE")
            || Tag.MINEABLE_SHOVEL.isTagged(block) && toolName.endsWith("_SHOVEL")
            || Tag.MINEABLE_HOE.isTagged(block) && toolName.endsWith("_HOE");
      }
   }

   static int toolTier(Material tool) {
      String name = tool.name();
      if (name.startsWith("NETHERITE_")) {
         return 5;
      } else if (name.startsWith("DIAMOND_")) {
         return 4;
      } else if (name.startsWith("IRON_") || name.startsWith("COPPER_")) {
         return 3;
      } else if (name.startsWith("STONE_") || name.startsWith("GOLDEN_")) {
         return 2;
      } else {
         return name.startsWith("WOODEN_") ? 1 : 0;
      }
   }

   static boolean withinTaskLimit(int minedBlocks, int limit) {
      return minedBlocks < limit;
   }
}
