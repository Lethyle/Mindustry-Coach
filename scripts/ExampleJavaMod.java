package mod;

import arc.*;
import arc.util.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
//import mindustry.*;
//import mindustry.content.*;
import mindustry.game.EventType.*;
//import mindustry.gen.*;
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

                // Attempt to load and execute /main.js from the mod JAR
                try{
                    Log.info("Attempting to execute JS script at /main.js from the JAR");
                    InputStream is = ExampleJavaMod.class.getResourceAsStream("/main.js");
                    if(is == null){
                        Log.warn("main.js not found in JAR (resource '/main.js' is null)");
                    } else {
                        Log.info("Found JS resource: /main.js");
                        StringBuilder sb = new StringBuilder();
                        try(BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))){
                            String line;
                            while((line = br.readLine()) != null) sb.append(line).append('\n');
                        }

                        try{
                            // Use reflection to avoid hard dependency on javax.script at class load time
                            Class<?> managerClass = Class.forName("javax.script.ScriptEngineManager");
                            Object manager = managerClass.getConstructor().newInstance();
                            java.lang.reflect.Method getEngineByName = managerClass.getMethod("getEngineByName", String.class);
                            Object engine = getEngineByName.invoke(manager, "nashorn");
                            if(engine == null) engine = getEngineByName.invoke(manager, "graal.js");
                            if(engine == null) engine = getEngineByName.invoke(manager, "JavaScript");

                            if(engine == null){
                                Log.err("No JavaScript ScriptEngine available (nashorn/graal.js/JavaScript)");
                            } else {
                                try{
                                    java.lang.reflect.Method eval = engine.getClass().getMethod("eval", String.class);
                                    eval.invoke(engine, sb.toString());
                                    Log.info("Executed scripts/main.js via ScriptEngine");
                                }catch(java.lang.reflect.InvocationTargetException ite){
                                    Log.err("scripts/main.js execution failed:", ite.getCause() != null ? ite.getCause() : ite);
                                }
                            }
                        }catch(ClassNotFoundException cnfe){
                            Log.warn("javax.script not available in runtime; skipping JS execution");
                        }
                    }
                }catch(Exception ex){
                    Log.err("Failed to load/execute scripts/main.js: ", ex);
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
