/*
 * Time replay without including fixture decompression.
 *
 * Referenced by the benchmark task.
 * Uses ReplayTest fixtures.
 */
package mod.planning.layout;

import java.util.Arrays;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("benchmark")
class PlanningBenchmark {
    @ParameterizedTest
    @ValueSource(strings = { "with", "without" })
    void planning(String policy) throws Exception {
        int warmup = 2;
        long[] times = new long[7];
        for (int i = -warmup; i < times.length; i++) {
            var fixture = ReplayTest.open("scrap-" + policy + "-bridges");
            long start = System.nanoTime();
            var plan = fixture.replay(null);
            long elapsed = System.nanoTime() - start;
            org.junit.jupiter.api.Assertions.assertEquals(fixture.total, plan.coverage);
            if (i >= 0)
                times[i] = elapsed;
        }
        Arrays.sort(times);
        System.out.printf("Java %s, %s bridges, %d warmups, %d samples, median %.2f ms%n", Runtime.version(), policy,
                warmup, times.length, times[times.length / 2] / 1e6);
    }
}
