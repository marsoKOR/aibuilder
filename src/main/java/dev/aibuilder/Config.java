package dev.aibuilder;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class Config {
    /** "anthropic" or "openai" (any OpenAI-compatible server, including Ollama). */
    public String provider = "anthropic";
    public String url = "https://api.anthropic.com/v1/messages";
    public String model = "claude-sonnet-5-5";
    public String apiKey = "";
    public int maxTokens = 16000;
    public String builderName = "Alex";
    /** Player name whose skin the builder wears. Empty = default skin. */
    public String skin = "";
    /** How far the builder can place blocks. 0 = unlimited. */
    public double reach = 4.5;
    public int minTicksPerBlock = 4;
    public int maxTicksPerBlock = 9;

    public static Config load(Path file) throws IOException {
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        if (!Files.exists(file)) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, gson.toJson(new Config()));
        }
        Config c = gson.fromJson(Files.readString(file), Config.class);
        return c == null ? new Config() : c;
    }
}
