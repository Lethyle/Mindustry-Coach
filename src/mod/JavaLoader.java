package mod;

import mindustry.mod.Mod;
import mindustry.Vars;
//import mindustry.game.EventType;

import arc.util.Log;
import arc.files.Fi;

import org.mozilla.javascript.Context;
import org.mozilla.javascript.Scriptable;
import org.mozilla.javascript.ScriptableObject;
import org.mozilla.javascript.Function;


import java.io.InputStreamReader;
import java.io.InputStream;

public class JavaLoader extends Mod {

    private Scriptable scope;
    private Context cx;

    public JavaLoader(){   // changed constructor name to match class
        Log.info("Rhino JS Loader: initialising...");
        loadJS();
    }

    private void loadJS() {
        try {
            // Create Rhino environment
            cx = Context.enter();
            cx.setOptimizationLevel(-1);   // IMPORTANT: needed for Android
            scope = cx.initStandardObjects();

            // Expose Mindustry Vars to JS
            ScriptableObject.putProperty(scope, "Vars",
                    Context.javaToJS(Vars.class, scope));

            // Expose events system
            ScriptableObject.putProperty(scope, "Events",
                    Context.javaToJS(mindustry.game.EventType.class, scope));

            // Expose Blocks and other content
            ScriptableObject.putProperty(scope, "Blocks",
                    Context.javaToJS(mindustry.content.Blocks.class, scope));
            ScriptableObject.putProperty(scope, "Items",
                    Context.javaToJS(mindustry.content.Items.class, scope));

            // JS wants to call print()
            Function printFunc = new org.mozilla.javascript.BaseFunction() {
                @Override
                public Object call(Context cx, Scriptable scope, Scriptable thisObj, Object[] args) {
                    for (Object arg : args) {
                        Log.info("[JS] " + Context.toString(arg));
                    }
                    return Context.getUndefinedValue();
                }
            };
            ScriptableObject.putProperty(scope, "print", printFunc);

            // Load main.js from inside the jar
            Fi f = Vars.mods.getMod(this.getClass()).root.child("main.js");
            if (!f.exists()) {
                Log.err("JS Loader: main.js not found!");
                return;
            }

            InputStream stream = f.read();
            InputStreamReader reader = new InputStreamReader(stream);

            cx.evaluateReader(scope, reader, "main.js", 1, null);

            Log.info("JS Loader: main.js executed successfully.");

        } catch (Throwable e){
            Log.err("JS Loader ERROR: @", e);
        } finally {
            Context.exit();
        }
    }
}
