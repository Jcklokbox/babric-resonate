package resonate.mixin;

import net.minecraft.class_18;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import resonate.Bridge;

@Mixin(value = class_18.class, remap = false)
abstract class SceneMixin {
    @Inject(method = {"method_200(IIII)Z", "method_223(IIII)Z"}, at = @At("RETURN"))
    private void resonate$state(int x, int y, int z, int state, CallbackInfoReturnable<Boolean> ci) {
        if (ci.getReturnValueZ()) Bridge.dirty((class_18)(Object)this,x,y,z);
    }

    @Inject(method = "method_154(IIIII)Z", at = @At("RETURN"))
    private void resonate$blockAndMetadata(int x, int y, int z, int state, int metadata, CallbackInfoReturnable<Boolean> ci) {
        if (ci.getReturnValueZ()) Bridge.dirty((class_18)(Object)this,x,y,z);
    }

    @Inject(method = "method_275(IIIIII[B)V", at = @At("RETURN"))
    private void resonate$readPacket(int x, int y, int z, int width, int height, int depth, byte[] payload, CallbackInfo ci) {
        if (width <= 0 || height <= 0 || depth <= 0) return;
        // Standard Beta chunk data covers ≤16 x 128 x 16; clamp atypical updates to
        // bounded work, with the snapshot's rolling scan picking up outlying changes.
        int x0 = x >> 3, y0 = y >> 3, z0 = z >> 3;
        int x1 = Math.min(x0 + 4, (x + width - 1) >> 3), y1 = Math.min(y0 + 16, (y + height - 1) >> 3);
        int z1 = Math.min(z0 + 4, (z + depth - 1) >> 3);
        class_18 w = (class_18)(Object)this;
        for (int bx = x0; bx <= x1; bx++) for (int bz = z0; bz <= z1; bz++) for (int by = y0; by <= y1; by++)
            Bridge.dirty(w, bx << 3, by << 3, bz << 3);
    }
}
