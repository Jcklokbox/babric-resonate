package resonate.mixin;

import net.minecraft.*;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import paulscode.sound.SoundSystem;
import resonate.Bridge;

/** b1.7.3 Babric intermediary. Never intercept method_2009 (UI) or backgroundMusic. */
@Mixin(value=class_617.class,remap=false)
abstract class SoundMixin {
    @Shadow private static SoundSystem field_2667;
    @Shadow private class_266 field_2668;
    @Shadow private class_266 field_2669;
    @Shadow private class_322 field_2672;

    @Inject(method={"method_2012","method_2008"},at=@At("RETURN"))
    private void resonate$ready(CallbackInfo ci){if(field_2667!=null)Bridge.initialize();}
    @Inject(method="method_2014",at=@At("HEAD"))
    private void resonate$end(CallbackInfo ci){Bridge.shutdown();}
    @Inject(method="method_2013",at=@At("HEAD"))
    private void resonate$head(class_127 player,float time,CallbackInfo ci){
        if(field_2672!=null)Bridge.update(player,time,field_2672.field_1457);
    }
    @Inject(method="method_2015",at=@At("HEAD"),cancellable=true)
    private void resonate$event(String name,float x,float y,float z,float vol,float pitch,CallbackInfo ci){
        if(field_2672!=null&&field_2672.field_1457>0&&Bridge.play(field_2668,name,x,y,z,vol,pitch,false,field_2667))ci.cancel();
    }
    @Inject(method="method_2010",at=@At("HEAD"),cancellable=true)
    private void resonate$disc(String name,float x,float y,float z,float vol,float pitch,CallbackInfo ci){
        if(field_2672!=null&&Bridge.play(field_2669,name,x,y,z,field_2672.field_1457>0?vol:0,pitch,true,field_2667))ci.cancel();
    }
    @Inject(method="method_2017",at=@At("HEAD"),cancellable=true)
    private void resonate$music(CallbackInfo ci){if(Bridge.recordPlaying())ci.cancel();}
}
