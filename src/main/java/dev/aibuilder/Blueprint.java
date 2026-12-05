package dev.aibuilder;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The AI's design, expanded into single blocks in building order. */
public record Blueprint(List<Entry> blocks, int width, int depth) {
    public static final int SIZE = 32;

    public record Entry(int x, int y, int z, String state) {}

    private record Pos(int x, int y, int z) {}

    public static Blueprint parse(String reply) {
        int start = reply.indexOf('{'), end = reply.lastIndexOf('}');
        if (start < 0 || end <= start) throw new IllegalArgumentException("the AI sent no JSON");
        JsonObject root = JsonParser.parseString(reply.substring(start, end + 1)).getAsJsonObject();
        Map<Pos, String> grid = new LinkedHashMap<>();
        for (JsonElement element : root.getAsJsonArray("ops")) {
            JsonObject op = element.getAsJsonObject();
            String block = op.get("block").getAsString().trim();
            int[] a = point(op.getAsJsonArray("from"));
            int[] b = point(op.has("to") ? op.getAsJsonArray("to") : op.getAsJsonArray("from"));
            boolean hollow = op.has("hollow") && op.get("hollow").getAsBoolean();
            int[] lo = new int[3], hi = new int[3];
            for (int i = 0; i < 3; i++) {
                lo[i] = Math.min(a[i], b[i]);
                hi[i] = Math.max(a[i], b[i]);
            }
            for (int x = lo[0]; x <= hi[0]; x++)
                for (int y = lo[1]; y <= hi[1]; y++)
                    for (int z = lo[2]; z <= hi[2]; z++) {
                        if (hollow && x > lo[0] && x < hi[0] && y > lo[1] && y < hi[1]
                            && z > lo[2] && z < hi[2]) continue;
                        Pos p = new Pos(x, y, z);
                        if (block.equals("minecraft:air") || block.equals("air")) grid.remove(p);
                        else grid.put(p, block);
                    }
        }
        if (grid.isEmpty()) throw new IllegalArgumentException("the design is empty");
        List<Entry> list = new ArrayList<>();
        grid.forEach((p, s) -> list.add(new Entry(p.x, p.y, p.z, s)));
        // Structure first, bottom up; things that hang on other blocks last.
        list.sort(Comparator.<Entry>comparingInt(e -> fragile(e.state) ? 1 : 0)
            .thenComparingInt(Entry::y)
            .thenComparingInt(Entry::z)
            .thenComparingInt(e -> e.z % 2 == 0 ? e.x : -e.x));
        int width = list.stream().mapToInt(Entry::x).max().orElse(0) + 1;
        int depth = list.stream().mapToInt(Entry::z).max().orElse(0) + 1;
        return new Blueprint(list, width, depth);
    }

    private static int[] point(JsonArray a) {
        int[] p = new int[3];
        for (int i = 0; i < 3; i++) p[i] = Math.max(0, Math.min(SIZE - 1, a.get(i).getAsInt()));
        return p;
    }

    static boolean fragile(String state) {
        String name = state.split("\\[")[0];
        return name.matches(".*(torch|_door|_bed|ladder|lantern|carpet|_sign|button|lever|flower_pot"
            + "|pressure_plate|vine|rail|banner|candle|sapling|poppy|dandelion|tulip|_pane|_fence)$");
    }
}
