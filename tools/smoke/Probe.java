import arc.*;
import arc.scene.*;
import arc.scene.ui.*;
import arc.util.*;
import mindustry.*;
import mindustry.game.*;
import mindustry.mod.Mod;
public class Probe extends Mod {
 public Probe(){
 Events.on(EventType.ClientLoadEvent.class,e->{
 Timer.schedule(()->{
 var map=Vars.maps.defaultMaps().find(m->m.file.nameWithoutExtension().equals("fork"));
 Log.info("PROBE map @",map);
 Vars.control.playMap(map,map.applyRules(Gamemode.sandbox));
 },2f);
 Timer.schedule(()->{
 Element b=Core.scene.find(el->el instanceof TextButton && ((TextButton)el).getText().toString().equals("Scan"));
 Log.info("PROBE scan @ @x@",b,Vars.world.width(),Vars.world.height());
 if(b!=null)b.fireClick();
 try{
 var cl=Vars.mods.getMod("mindustry-coach").main.getClass().getClassLoader();
 var list=(java.util.List<?>)cl.loadClass("mod.HeatmapGenerator").getField("placements").get(null);
 Log.info("PROBE placements @",list.size());
 }catch(Exception x){Log.err(x);}
 },9f);
 Timer.schedule(()->Core.app.exit(),12f);
 });}
}
