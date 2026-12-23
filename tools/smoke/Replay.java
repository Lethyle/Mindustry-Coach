import arc.files.Fi;
import mindustry.Vars;
import mod.HeatmapGenerator;
import java.nio.file.*;
import java.util.Arrays;

public class Replay {
    public static void main(String[] args) throws Exception {
        Path dir = Paths.get(args[0]);
        Vars.modDirectory = new Fi(dir.toFile());
        try (var files = Files.list(dir)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".case")).sorted().toArray(Path[]::new)) {
                Files.copy(file, dir.resolve("TileData.npy"), StandardCopyOption.REPLACE_EXISTING);
                HeatmapGenerator.generateAndLabel();
                System.out.println("RESULT " + file.getFileName() + " "
                        + Arrays.deepToString(HeatmapGenerator.placements.toArray()));
            }
        }
    }
}
