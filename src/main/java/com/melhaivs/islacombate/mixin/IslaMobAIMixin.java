package com.melhaivs.islacombate.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.melhaivs.islacombate.IslaCombateConfig;

/**
 * Apaga la IA vieja de los mobs normales de Colossal (private static void normal(...) de IslaMobAI: salto, planeo
 * falso con setDeltaMovement y picado). El Capitan NO se toca: su metodo (capitan) sigue funcionando.
 * Isla Combate la sustituye por su propia version (misma onda de choque al aterrizar del picado).
 * require = 0: si Colossal renombra el metodo, el juego arranca igual (solo se pierde el apagado).
 */
@Mixin(targets = "com.melhaivs.charybdisisla.IslaMobAI")
public abstract class IslaMobAIMixin {
    @Inject(method = "normal", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private static void islaCombate$reemplazar(CallbackInfo ci) {
        if (IslaCombateConfig.reemplazarIaVieja) {
            ci.cancel();
        }
    }
}
