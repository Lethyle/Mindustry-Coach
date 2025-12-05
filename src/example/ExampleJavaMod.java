package example;

import arc.*;
import arc.util.*;
import java.io.*;
import mindustry.*;
import mindustry.content.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.mod.*;
import mindustry.ui.dialogs.*;

public class ExampleJavaMod extends Mod{

    public ExampleJavaMod(){
        Log.info("Loaded ExampleJavaMod constructor.");

        //listen for game load event
        Events.on(ClientLoadEvent.class, e -> {
            //show dialog upon startup
            Time.runTask(10f, () -> {
                // print a console message and attempt to run the Python file
                Log.info("Attempting to execute Python file at C:\\Users\\denis\\OneDrive\\Desktop\\RunPython\\Runpy.py");
                try{
                    ProcessBuilder pb = new ProcessBuilder("python", "C:\\Users\\denis\\OneDrive\\Desktop\\RunPython\\Runpy.py");
                    pb.redirectErrorStream(true);
                    Process p = pb.start();
                    // read and log the process output asynchronously
                    new Thread(() -> {
                        try(BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                            String line;
                            while((line = reader.readLine()) != null){
                                Log.info("[python] " + line);
                            }
                        }catch(Exception ex){
                            Log.err(ex);
                        }
                    }).start();
                }catch(Exception ex){
                    Log.err("Failed to start python process: ", ex);
                }
                BaseDialog dialog = new BaseDialog("frog");
                dialog.cont.add("behold").row();
                //mod sprites are prefixed with the mod name (this mod is called 'example-java-mod' in its config)
                dialog.cont.image(Core.atlas.find("mindustry-coach-frog")).pad(20f).row();
                dialog.cont.button("I see", dialog::hide).size(100f, 50f);
                dialog.show();
            });
        });
    }

    @Override
    public void loadContent(){
        Log.info("Loading some example content.");
    }

}
