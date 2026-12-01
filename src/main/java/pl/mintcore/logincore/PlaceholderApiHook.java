package pl.mintcore.logincore;

import java.util.ArrayList;
import java.util.List;

public final class PlaceholderApiHook {
   private final LoginCore plugin;
   private final List<MintCorePlaceholderExpansion> expansions = new ArrayList<>();

   public PlaceholderApiHook(LoginCore plugin) {
      this.plugin = plugin;
   }

   public void register() {
      for (String identifier : List.of("mintcore", "online")) {
         MintCorePlaceholderExpansion expansion = new MintCorePlaceholderExpansion(this.plugin, identifier);
         if (expansion.register()) {
            this.expansions.add(expansion);
         } else {
            this.plugin.getLogger().warning("[MintCore] Nie udało się zarejestrować placeholdera %" + identifier + "% w PlaceholderAPI.");
         }
      }
   }

   public void shutdown() {
      this.expansions.forEach(MintCorePlaceholderExpansion::unregister);
      this.expansions.clear();
   }
}
