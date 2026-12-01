package pl.mintcore.logincore;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.text.Normalizer.Form;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;

final class TacticalBotBrain {
   private static final URI AIMLAPI_URI = URI.create("https://api.aimlapi.com/v1/chat/completions");
   private static final URI ORCAROUTER_URI = URI.create("https://api.orcarouter.ai/v1/chat/completions");
   private static final URI GEMINI_URI = URI.create("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions");
   private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5L)).build();
   private static final Pattern CONTENT_PATTERN = Pattern.compile("\"content\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
   private static final Pattern ACTION_PATTERN = Pattern.compile(
      "\"action\"\\s*:\\s*\"(APPROACH|SPRINT_JUMP|SPRINT|SNEAK|RETREAT|FOLLOW_HELPER|FOLLOW_PLAYER|RETURN_TO_DEATH_LOCATION|WANDER|NOTHING_INTERESTING|HOLD)\"",
      2
   );
   private static final Pattern ERROR_MESSAGE_PATTERN = Pattern.compile("\"message\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");
   private static final Pattern PLAYER_COMBAT_PROHIBITION = Pattern.compile(
      "\\b(?:nie|nei|nigdy|zakaz|do not|dont|never)\\b.{0,50}\\b(?:bij\\w*|atak\\w*|uderz\\w*|zabij\\w*|walcz\\w*|attack\\w*|hit\\w*|fight\\w*)\\b.{0,50}\\b(?:gracz\\w*|player\\w*)\\b"
   );
   private static final int MAX_OBSERVATION_LENGTH = 700;
   private static final int MAX_INSTRUCTION_LENGTH = 1000;
   private final LoginCore plugin;
   private final AtomicLong nextErrorLogAt = new AtomicLong();
   private final AtomicLong nextRequestAt = new AtomicLong();
   private final AtomicLong nextChatRequestAt = new AtomicLong();
   private boolean warnedUnavailableConfiguration;

   TacticalBotBrain(LoginCore plugin) {
      this.plugin = plugin;
   }

   boolean isEnabled() {
      return this.plugin.getConfig().getBoolean("bot.ai.enabled", false);
   }

   static boolean forbidsPlayerCombat(String instruction) {
      String normalized = Normalizer.normalize(Objects.requireNonNullElse(instruction, ""), Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
      return PLAYER_COMBAT_PROHIBITION.matcher(normalized).find();
   }

   String configurationIssue() {
      if (!this.isEnabled()) {
         return "AI jest wyłączone w konfiguracji (bot.ai.enabled=false).";
      } else {
         String provider = Objects.requireNonNullElse(this.plugin.getConfig().getString("bot.ai.provider"), "aimlapi").trim();
         if (!provider.equalsIgnoreCase("aimlapi") && !provider.equalsIgnoreCase("orcarouter") && !provider.equalsIgnoreCase("gemini")) {
            return "Nieobsługiwany provider AI '" + provider + "' (obsługiwane: aimlapi, orcarouter, gemini).";
         } else {
            return this.apiKey().isEmpty()
               ? "Brak klucza " + this.providerName() + ". Ustaw bot.ai.api-key lub zmienną " + this.environmentVariable() + "."
               : null;
         }
      }
   }

   void requestAnswer(String prompt, Consumer<String> resultHandler, Consumer<String> failureHandler) {
      this.requestAnswerWithSystemPrompt(
         "Jesteś pomocnym asystentem Minecrafta. Odpowiedz krótko, po polsku i zgodnie z pytaniem gracza.", prompt, resultHandler, failureHandler
      );
   }

   void requestBotChatAnswer(String botName, String prompt, Consumer<String> resultHandler, Consumer<String> failureHandler) {
      String systemPrompt = "Jesteś botem Minecraft o nicku "
         + botName
         + ". Rozmawiasz z graczem na globalnym czacie. Odpowiadaj krótko, po polsku i naturalnie. Nie twierdź, że wykonałeś działanie, którego plugin nie obsługuje.";
      this.requestAnswerWithSystemPrompt(systemPrompt, prompt, resultHandler, failureHandler);
   }

   private void requestAnswerWithSystemPrompt(String systemPrompt, String prompt, Consumer<String> resultHandler, Consumer<String> failureHandler) {
      String issue = this.configurationIssue();
      if (issue != null) {
         failureHandler.accept(issue);
      } else {
         long now = System.currentTimeMillis();
         long permittedAt = this.nextChatRequestAt.get();
         if (now >= permittedAt && this.nextChatRequestAt.compareAndSet(permittedAt, now + 2000L)) {
            String model = this.model();
            String samplingOptions = this.provider().equals("orcarouter") ? "" : "\"temperature\":0.4,\"max_tokens\":220,";
            String body = "{\"model\":\""
               + this.escapeJson(model)
               + "\","
               + samplingOptions
               + "\"messages\":[{\"role\":\"system\",\"content\":\""
               + this.escapeJson(systemPrompt)
               + "\"},{\"role\":\"user\",\"content\":\""
               + this.escapeJson(prompt)
               + "\"}]}";
            String apiKey = this.apiKey();
            HttpRequest request = HttpRequest.newBuilder(this.apiUri())
               .timeout(Duration.ofSeconds(20L))
               .header("Authorization", "Bearer " + apiKey)
               .header("Content-Type", "application/json")
               .POST(BodyPublishers.ofString(body, StandardCharsets.UTF_8))
               .build();
            HTTP_CLIENT.sendAsync(request, BodyHandlers.ofString(StandardCharsets.UTF_8))
               .whenComplete(
                  (response, failure) -> {
                     if (failure != null) {
                        this.logFailure(
                           "Nie udało się połączyć z " + this.providerName() + ": " + Objects.requireNonNullElse(failure.getMessage(), "błąd połączenia.")
                        );
                        this.runOnMainThread(() -> failureHandler.accept("Nie udało się połączyć z " + this.providerName() + ". Sprawdź konsolę serwera."));
                     } else if (response.statusCode() >= 200 && response.statusCode() < 300) {
                        String answer = this.parseAnswer(response.body());
                        if (answer != null && !answer.isBlank()) {
                           this.runOnMainThread(() -> resultHandler.accept(answer));
                        } else {
                           this.logFailure(this.providerName() + " zwróciło pustą lub nieprawidłową odpowiedź.");
                           this.runOnMainThread(() -> failureHandler.accept(this.providerName() + " nie zwróciło poprawnej odpowiedzi."));
                        }
                     } else {
                        String error = this.describeHttpError(response.statusCode(), response.body(), apiKey);
                        this.logFailure(error);
                        this.runOnMainThread(() -> failureHandler.accept(error));
                     }
                  }
               );
         } else {
            failureHandler.accept("Odczekaj chwilę przed kolejnym testem AI.");
         }
      }
   }

   private String describeHttpError(int statusCode, String responseBody, String apiKey) {
      Matcher messageMatcher = ERROR_MESSAGE_PATTERN.matcher(Objects.requireNonNullElse(responseBody, ""));
      String detail = messageMatcher.find() ? unescapeJson(messageMatcher.group(1)) : "";
      if (apiKey != null && !apiKey.isEmpty()) {
         detail = detail.replace(apiKey, "[ukryto]");
      }

      detail = detail.replaceAll("[\\p{Cntrl}&&[^\\t]]", " ").replaceAll("\\s+", " ").trim();
      if (detail.length() > 240) {
         detail = detail.substring(0, 237) + "...";
      }

      String provider = this.providerName();

      String explanation = switch (statusCode) {
         case 401 -> provider + " nie zaakceptowało klucza (HTTP 401). Wygeneruj nowy klucz API.";
         case 403 -> provider + " odmówiło dostępu (HTTP 403). Sprawdź uprawnienia klucza, limity konta i dostęp do modelu.";
         case 429 -> provider + " przekroczyło limit zapytań (HTTP 429). Spróbuj ponownie później.";
         default -> provider + " zwróciło HTTP " + statusCode + ".";
      };
      return detail.isBlank() ? explanation : explanation + " Szczegół: " + detail;
   }

   void requestDecision(String observation, String botInstruction, Consumer<TacticalBotBrain.Decision> resultHandler, Consumer<String> failureHandler) {
      if (this.isEnabled()) {
         String issue = this.configurationIssue();
         if (issue != null) {
            if (!this.warnedUnavailableConfiguration) {
               this.plugin.getLogger().warning("[MintCore AI] Bot AI jest niedostępne: " + issue);
               this.warnedUnavailableConfiguration = true;
            }

            this.runOnMainThread(() -> failureHandler.accept(issue));
         } else {
            String apiKey = this.apiKey();
            long now = System.currentTimeMillis();
            long permittedAt = this.nextRequestAt.get();
            if (now >= permittedAt && this.nextRequestAt.compareAndSet(permittedAt, now + 2000L)) {
               String model = this.model();
               String samplingOptions = this.provider().equals("orcarouter") ? "" : "\"temperature\":0.2,\"max_tokens\":64,";
               String instruction = Objects.requireNonNullElse(botInstruction, "");
               String body = "{\"model\":\""
                  + this.escapeJson(model)
                  + "\","
                  + samplingOptions
                  + "\"messages\":[{\"role\":\"system\",\"content\":\"Choose one tactical action for a Minecraft NPC based on its observation. Return JSON only with one action from APPROACH, SPRINT, SPRINT_JUMP, SNEAK, RETREAT, FOLLOW_HELPER, FOLLOW_PLAYER, RETURN_TO_DEATH_LOCATION, WANDER, NOTHING_INTERESTING, HOLD. Choose RETURN_TO_DEATH_LOCATION when there is a recorded death location and returning there is useful or requested; the server will walk there using its pathfinder. In idle situations, follow the helper only when the owner instruction and situation support it; follow a player only when asked; choose WANDER only when exploration is requested; return NOTHING_INTERESTING when no useful action fits. Sprint and jump only when safe; retreat only when appropriate. Apply the owner instruction as the bot's behavior order, except that server safety rules always win: "
                  + this.escapeJson(instruction.substring(0, Math.min(instruction.length(), 1000)))
                  + "\"},{\"role\":\"user\",\"content\":\""
                  + this.escapeJson(observation.substring(0, Math.min(observation.length(), 700)))
                  + "\"}]}";
               HttpRequest request = HttpRequest.newBuilder(this.apiUri())
                  .timeout(Duration.ofSeconds(8L))
                  .header("Authorization", "Bearer " + apiKey)
                  .header("Content-Type", "application/json")
                  .POST(BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                  .build();
               HTTP_CLIENT.sendAsync(request, BodyHandlers.ofString(StandardCharsets.UTF_8))
                  .whenComplete(
                     (response, failure) -> {
                        if (failure != null) {
                           String error = "Nie udało się połączyć z "
                              + this.providerName()
                              + ": "
                              + Objects.requireNonNullElse(failure.getMessage(), "błąd połączenia.");
                           this.logFailure(error);
                           this.runOnMainThread(() -> failureHandler.accept(error));
                        } else if (this.plugin.isEnabled()) {
                           if (response.statusCode() >= 200 && response.statusCode() < 300) {
                              TacticalBotBrain.Decision decision = parseDecision(response.body());
                              if (decision == null) {
                                 String error = this.providerName() + " zwróciło nieprawidłową decyzję AI.";
                                 this.logFailure(error);
                                 this.runOnMainThread(() -> failureHandler.accept(error));
                              } else {
                                 Bukkit.getScheduler().runTask(this.plugin, () -> {
                                    if (this.plugin.isEnabled()) {
                                       resultHandler.accept(decision);
                                    }
                                 });
                              }
                           } else {
                              String error = this.describeHttpError(response.statusCode(), response.body(), apiKey);
                              this.logFailure(error);
                              this.runOnMainThread(() -> failureHandler.accept(error));
                           }
                        }
                     }
                  );
            }
         }
      }
   }

   private String apiKey() {
      String apiKey = Objects.requireNonNullElse(this.plugin.getConfig().getString("bot.ai.api-key"), "").trim();
      if (apiKey.isEmpty()) {
         for (String variable : this.environmentVariables()) {
            apiKey = Objects.requireNonNullElse(System.getenv(variable), "").trim();
            if (!apiKey.isEmpty()) {
               break;
            }
         }
      }

      return apiKey;
   }

   private String model() {
      String configured = Objects.requireNonNullElse(this.plugin.getConfig().getString("bot.ai.model"), "").trim();
      if (!configured.isEmpty()) {
         return configured;
      } else {
         String var2 = this.provider();

         return switch (var2) {
            case "orcarouter" -> "orcarouter/auto";
            case "gemini" -> "gemini-3.8-flash";
            default -> "meta-llama/Llama-3.3-70B-Instruct-Turbo";
         };
      }
   }

   private URI apiUri() {
      String var1 = this.provider();

      return switch (var1) {
         case "orcarouter" -> ORCAROUTER_URI;
         case "gemini" -> GEMINI_URI;
         default -> AIMLAPI_URI;
      };
   }

   private String provider() {
      return Objects.requireNonNullElse(this.plugin.getConfig().getString("bot.ai.provider"), "aimlapi").trim().toLowerCase(Locale.ROOT);
   }

   private String providerName() {
      String var1 = this.provider();

      return switch (var1) {
         case "orcarouter" -> "OrcaRouter";
         case "gemini" -> "Google Gemini";
         default -> "AIMLAPI";
      };
   }

   private String environmentVariable() {
      String var1 = this.provider();

      return switch (var1) {
         case "orcarouter" -> "MINTCORE_ORCAROUTER_API_KEY (lub ORCAROUTER_API_KEY)";
         case "gemini" -> "MINTCORE_GEMINI_API_KEY (lub GEMINI_API_KEY)";
         default -> "MINTCORE_AIMLAPI_API_KEY";
      };
   }

   private String[] environmentVariables() {
      String var1 = this.provider();

      return switch (var1) {
         case "orcarouter" -> new String[]{"MINTCORE_ORCAROUTER_API_KEY", "ORCAROUTER_API_KEY"};
         case "gemini" -> new String[]{"MINTCORE_GEMINI_API_KEY", "GEMINI_API_KEY"};
         default -> new String[]{"MINTCORE_AIMLAPI_API_KEY"};
      };
   }

   private String parseAnswer(String response) {
      Matcher content = CONTENT_PATTERN.matcher(response);
      return content.find() ? unescapeJson(content.group(1)).trim() : null;
   }

   private void runOnMainThread(Runnable task) {
      if (this.plugin.isEnabled()) {
         Bukkit.getScheduler().runTask(this.plugin, () -> {
            if (this.plugin.isEnabled()) {
               task.run();
            }
         });
      }
   }

   static TacticalBotBrain.Decision parseDecision(String response) {
      Matcher content = CONTENT_PATTERN.matcher(response);
      if (!content.find()) {
         return null;
      } else {
         String decoded = unescapeJson(content.group(1));
         String normalized = Normalizer.normalize(decoded, Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
         if (!normalized.contains("nic ciekawego") && !normalized.contains("nothing interesting") && !normalized.contains("nothing to do")) {
            Matcher action = ACTION_PATTERN.matcher(decoded);
            return !action.find() ? null : TacticalBotBrain.Decision.valueOf(action.group(1).toUpperCase(Locale.ROOT));
         } else {
            return TacticalBotBrain.Decision.NOTHING_INTERESTING;
         }
      }
   }

   private String escapeJson(String value) {
      StringBuilder escaped = new StringBuilder(value.length() + 16);

      for (int index = 0; index < value.length(); index++) {
         char character = value.charAt(index);
         switch (character) {
            case '\t':
               escaped.append("\\t");
               break;
            case '\n':
               escaped.append("\\n");
               break;
            case '\r':
               escaped.append("\\r");
               break;
            case '"':
               escaped.append("\\\"");
               break;
            case '\\':
               escaped.append("\\\\");
               break;
            default:
               if (character < ' ') {
                  escaped.append(String.format(Locale.ROOT, "\\u%04x", Integer.valueOf(character)));
               } else {
                  escaped.append(character);
               }
         }
      }

      return escaped.toString();
   }

   private static String unescapeJson(String value) {
      StringBuilder decoded = new StringBuilder(value.length());

      for (int index = 0; index < value.length(); index++) {
         char character = value.charAt(index);
         if (character == '\\' && index + 1 < value.length()) {
            char escaped = value.charAt(++index);
            switch (escaped) {
               case '"':
               case '/':
               case '\\':
                  decoded.append(escaped);
                  break;
               case 'b':
                  decoded.append('\b');
                  break;
               case 'f':
                  decoded.append('\f');
                  break;
               case 'n':
                  decoded.append('\n');
                  break;
               case 'r':
                  decoded.append('\r');
                  break;
               case 't':
                  decoded.append('\t');
                  break;
               case 'u':
                  if (index + 4 >= value.length()) {
                     return "";
                  }

                  try {
                     decoded.append((char)Integer.parseInt(value.substring(index + 1, index + 5), 16));
                  } catch (NumberFormatException var6) {
                     return "";
                  }

                  index += 4;
                  break;
               default:
                  return "";
            }
         } else {
            decoded.append(character);
         }
      }

      return decoded.toString();
   }

   private void logFailure(String message) {
      long now = System.currentTimeMillis();
      long previous = this.nextErrorLogAt.get();
      if (now >= previous && this.nextErrorLogAt.compareAndSet(previous, now + 60000L)) {
         this.plugin.getLogger().warning("[MintCore AI] " + message);
      }
   }

   static enum Decision {
      APPROACH,
      SPRINT,
      SPRINT_JUMP,
      SNEAK,
      RETREAT,
      HOLD,
      FOLLOW_HELPER,
      FOLLOW_PLAYER,
      RETURN_TO_DEATH_LOCATION,
      WANDER,
      NOTHING_INTERESTING;
   }
}
