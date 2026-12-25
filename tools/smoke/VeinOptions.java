package mod.mining;

import java.util.zip.ZipFile;
import mod.planning.layout.*;

public class VeinOptions {
    public static void main(String[] args) throws Exception {
        try (ZipFile z = new ZipFile(args[0])) {
            for (int i=0;i<2;i++) {
                var f = LayoutFixture.read(z.getInputStream(z.getEntry("grid.bin")));
                if (i==1) MiningVariants.noBridges(f.grid);
                long start=System.nanoTime();
                var result=f.replay(null);
                System.out.println(result.coverage+"/"+f.total+" links "+result.links.size()+" bridges "+result.bridgeCount+" ms "+(System.nanoTime()-start)/1000000);
                if (result.coverage < (i==0 ? 78 : 75) || i==1 && result.links.stream().anyMatch(a->a[5]==1 || a[5]==3))
                    throw new AssertionError();
            }
        }
    }
}
