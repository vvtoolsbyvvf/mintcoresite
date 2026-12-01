package pl.mintcore.logincore;

final class RewardMenuLayout {
   static final int SIZE = 45;
   private static final int[] REWARD_SLOTS = new int[]{11, 12, 13, 14, 15, 20, 21, 22, 23, 24, 29, 30, 31, 32, 33, 38, 39, 40, 41, 42};

   private RewardMenuLayout() {
   }

   static int[] slots() {
      return (int[])REWARD_SLOTS.clone();
   }

   static boolean contains(int slot) {
      for (int rewardSlot : REWARD_SLOTS) {
         if (rewardSlot == slot) {
            return true;
         }
      }

      return false;
   }
}
