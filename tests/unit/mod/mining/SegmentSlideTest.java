/*
 * Verify click ownership and deterministic geometry across reflected sweeps.
 *
 * Referenced by the JUnit regression suite.
 * Uses SegmentSlide.
 */
package mod.mining;

import org.junit.jupiter.api.Test;
import java.util.*;
import arc.math.geom.Point2;
import static mod.mining.SegmentSlide.*;

public class SegmentSlideTest {
    static int[] dx = { 1, 0, -1, 0 }, dy = { 0, 1, 0, -1 };

    static void require(boolean b) {
        if (!b)
            throw new AssertionError();
    }

    @Test
    void nestedObstaclesRespectGrabPosition() {
        // Four tiles flush with the obstruction move both sides. The
        // immediately adjacent turn tiles each belong to just one side.
        for (int d = 0; d < 4; d++)
            for (int s : new int[] { 1, -1 }) {
                int ux = dx[d], uy = dy[d];
                var nested = new SegmentSlide(50, 50, ux, uy, 21, 7 * s, p -> {
                    int col = (Point2.x(p) - 50) * ux + (Point2.y(p) - 50) * uy;
                    int v = ((Point2.x(p) - 50) * Math.abs(uy) + (Point2.y(p) - 50) * Math.abs(ux)) * s;
                    return (col >= 4 && col <= 5 && v > 1 || col >= 10 && col <= 11 && v > 3
                            || col >= 16 && col <= 17 && v > 5) ? WALL : OPEN;
                });
                for (int grab = 3; grab <= 18; grab++) {
                    var path = nested.route(grab);
                    int[] expected = { grab <= 5 ? 7 : 1, grab < 4 ? 1 : grab <= 11 ? 7 : 3,
                            grab < 4 ? 1 : grab < 10 ? 3 : grab <= 17 ? 7 : 5,
                            grab < 4 ? 1 : grab < 10 ? 3 : grab < 16 ? 5 : 7 };
                    int j = 0;
                    for (int col : new int[] { 2, 7, 13, 19 }) {
                        int offset = expected[j++] * s;
                        require(path.contains(Point2.pack(50 + col * ux + offset * Math.abs(uy),
                                50 + col * uy + offset * Math.abs(ux))));
                    }
                }
            }
    }

    @Test
    void turnTilesMoveOnlyTheirOwnSide() {
        for (int d = 0; d < 4; d++)
            for (int s : new int[] { 1, -1 }) {
                int ux = dx[d], uy = dy[d];
                for (int gap = 0; gap <= 4; gap++) {
                    int clearance = gap;
                    var split = new SegmentSlide(50, 50, ux, uy, 19, 6 * s, p -> {
                        int col = (Point2.x(p) - 50) * ux + (Point2.y(p) - 50) * uy;
                        int distance = ((Point2.x(p) - 50) * Math.abs(uy) + (Point2.y(p) - 50) * Math.abs(ux)) * s;
                        return col >= 8 && col <= 11 && distance > clearance ? WALL : OPEN;
                    });
                    for (int grab = 7; grab <= 12; grab++) {
                        var path = split.route(grab);
                        for (int col : new int[] { 4, 15 }) {
                            boolean moved = col == 4 ? grab <= 11 : grab >= 8;
                            int offset = (moved ? 6 : gap) * s;
                            require(path.contains(Point2.pack(50 + col * ux + offset * Math.abs(uy),
                                    50 + col * uy + offset * Math.abs(ux))));
                        }
                    }
                }
            }
    }

    @Test
    void rotatedAndReflectedSweepsReplayDeterministically() {
        Random r = new Random(405);
        int accepted = 0;
        for (int n = 0; n < 2000; n++) {
            int length = 1 + r.nextInt(35), depth = 1 + r.nextInt(20);
            int[][] cells = new int[length + 1][depth + 1];
            for (int i = 0; i <= length; i++)
                for (int j = 0; j <= depth; j++) {
                    int k = r.nextInt(15);
                    cells[i][j] = j == 0 || k > 4 ? OPEN : k;
                }
            List<Integer> baseline = null;
            for (int d = 0; d < 4; d++)
                for (int s : new int[] { 1, -1 }) {
                    final int ux = dx[d], uy = dy[d];
                    java.util.function.IntUnaryOperator u = p -> (Point2.x(p) - 50) * ux + (Point2.y(p) - 50) * uy;
                    java.util.function.IntUnaryOperator v = p -> ((Point2.x(p) - 50) * Math.abs(uy)
                            + (Point2.y(p) - 50) * Math.abs(ux)) * s;
                    var solver = new SegmentSlide(50, 50, ux, uy, length, s * depth,
                            p -> cells[u.applyAsInt(p)][v.applyAsInt(p)]);
                    var path = solver.route();
                    require(Objects.equals(path, solver.route()));
                    var normal = new ArrayList<Integer>();
                    if (path != null) {
                        accepted++;
                        require(path.size() == new HashSet<>(path).size());
                        int x = 0, y = 0;
                        for (int i = 0; i < path.size(); i++) {
                            int p = path.get(i), a = u.applyAsInt(p), b = v.applyAsInt(p);
                            require(Math.abs(x - a) + Math.abs(y - b) == (i == 0 ? 0 : 1));
                            normal.add(a * 100 + b);
                            int k = cells[a][b];
                            if (k != OPEN) {
                                int q = path.get(i + 1);
                                require(x + u.applyAsInt(q) == 2 * a && y + v.applyAsInt(q) == 2 * b);
                                require(k == (a == x ? ACROSS : ALONG));
                            }
                            x = a;
                            y = b;
                        }
                        require(x == length && y == 0);
                    }
                    if (baseline == null)
                        baseline = normal;
                    require(baseline.equals(normal));
                }
        }
        System.out
                .println("16000 rotated/reflected sweeps, " + accepted + " valid paths; deterministic replays passed");
    }
}
