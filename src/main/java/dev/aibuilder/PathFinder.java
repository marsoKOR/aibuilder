package dev.aibuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/** Small A* over standable cells: walk, step up one, drop down up to three. */
public final class PathFinder {
    public record Cell(int x, int y, int z) {
        double distance(Cell o) {
            return Math.sqrt(sq(x - o.x) + sq(y - o.y) + sq(z - o.z));
        }
        private static double sq(int v) { return (double) v * v; }
    }

    public interface Grid { boolean standable(Cell c); }

    private record Node(Cell cell, double cost, double score) {}

    private static final int[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** Returns the cells to walk through, ending at the goal, or null if unreachable. */
    public static List<Cell> find(Grid grid, Cell start, Cell goal, int limit) {
        PriorityQueue<Node> open = new PriorityQueue<>((a, b) -> Double.compare(a.score, b.score));
        Map<Cell, Cell> from = new HashMap<>();
        Map<Cell, Double> best = new HashMap<>();
        open.add(new Node(start, 0, start.distance(goal)));
        best.put(start, 0.0);
        for (int visited = 0; !open.isEmpty() && visited < limit; visited++) {
            Node node = open.poll();
            if (node.cell.equals(goal)) {
                List<Cell> path = new ArrayList<>();
                for (Cell c = goal; !c.equals(start); c = from.get(c)) path.add(c);
                Collections.reverse(path);
                return path;
            }
            for (int[] side : SIDES) {
                for (int dy = 1; dy >= -3; dy--) {
                    Cell next = new Cell(node.cell.x + side[0], node.cell.y + dy, node.cell.z + side[1]);
                    if (!grid.standable(next)) continue;
                    double cost = node.cost + 1 + Math.abs(dy) * 0.5;
                    if (cost < best.getOrDefault(next, Double.MAX_VALUE)) {
                        best.put(next, cost);
                        from.put(next, node.cell);
                        open.add(new Node(next, cost, cost + next.distance(goal)));
                    }
                    break;
                }
            }
        }
        return null;
    }
}
