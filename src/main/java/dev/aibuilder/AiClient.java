package dev.aibuilder;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;

public final class AiClient {
    static final String SYSTEM = """
        You design Minecraft Java 1.21.11 structures. Reply with ONLY a JSON object, no prose:
        {"ops":[{"block":"minecraft:oak_planks","from":[x,y,z],"to":[x,y,z],"hollow":false}]}
        Rules:
        - Coordinates are integers. x and z are 0..31, y is 0..31. y=0 is the floor layer.
        - Each op fills the box from..to inclusive. hollow=true places only the outer shell.
        - Later ops overwrite earlier ones. Use "minecraft:air" to cut windows and doorways.
        - The front of the structure faces south (the high z side).
        - Block states are allowed, e.g. "minecraft:oak_stairs[facing=north,half=bottom]".
        - Doors need both halves (half=lower and half=upper). Beds need both parts.
        - Give it detail: foundation, trim, windows, a proper roof, interior lighting.
        """;

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();

    public static CompletableFuture<String> design(Config c, String prompt) {
        boolean anthropic = c.provider.equalsIgnoreCase("anthropic");
        String key = c.apiKey.isBlank()
            ? System.getenv().getOrDefault("AIBUILDER_API_KEY", "") : c.apiKey;

        JsonObject body = new JsonObject();
        body.addProperty("model", c.model);
        body.addProperty("max_tokens", c.maxTokens);
        JsonArray messages = new JsonArray();
        if (anthropic) body.addProperty("system", SYSTEM);
        else messages.add(message("system", SYSTEM));
        messages.add(message("user", "Build: " + prompt));
        body.add("messages", messages);

        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(c.url))
            .timeout(Duration.ofMinutes(5))
            .header("content-type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if (anthropic) request.header("x-api-key", key).header("anthropic-version", "2023-06-01");
        else if (!key.isBlank()) request.header("authorization", "Bearer " + key);

        return HTTP.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString()).thenApply(r -> {
            if (r.statusCode() != 200) {
                String text = r.body();
                throw new IllegalStateException("AI server returned " + r.statusCode() + ": "
                    + text.substring(0, Math.min(200, text.length())));
            }
            return extractText(r.body(), anthropic);
        });
    }

    static String extractText(String response, boolean anthropic) {
        JsonObject root = JsonParser.parseString(response).getAsJsonObject();
        if (!anthropic) {
            return root.getAsJsonArray("choices").get(0).getAsJsonObject()
                .getAsJsonObject("message").get("content").getAsString();
        }
        StringBuilder text = new StringBuilder();
        for (JsonElement part : root.getAsJsonArray("content")) {
            JsonObject o = part.getAsJsonObject();
            if (o.get("type").getAsString().equals("text")) text.append(o.get("text").getAsString());
        }
        return text.toString();
    }

    private static JsonObject message(String role, String content) {
        JsonObject m = new JsonObject();
        m.addProperty("role", role);
        m.addProperty("content", content);
        return m;
    }
}
