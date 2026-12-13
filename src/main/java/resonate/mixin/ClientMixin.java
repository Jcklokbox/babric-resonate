package resonate.mixin;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import resonate.Bridge;

@Mixin(value=Minecraft.class,remap=false)
abstract class ClientMixin {
    @Shadow public volatile boolean field_2813;
    @Inject(method="method_2137",at=@At("HEAD"))
    private void resonate$pause(CallbackInfo ci){Bridge.pause(field_2813);Bridge.controls((Minecraft)(Object)this);}
    @Inject(method="method_2115",at=@At("HEAD"))
    private void resonate$world(CallbackInfo ci){Bridge.leave();}
    @Inject(method="method_2129",at=@At("HEAD"))
    private void resonate$stop(CallbackInfo ci){Bridge.shutdown();}
}
