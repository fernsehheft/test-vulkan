package io.github.fernsehheft.pyroclast.mixin;

import io.github.fernsehheft.pyroclast.backend.WholeTextures;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlas;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TextureAtlas.class)
abstract class TextureAtlasMixin {
    @Inject(method = "upload", at = @At("TAIL"))
    private void pyroclast$findWholeTextures(SpriteLoader.Preparations sprites, CallbackInfo ci) {
        if (((TextureAtlas) (Object) this).location().equals(TextureAtlas.LOCATION_BLOCKS)) {
            WholeTextures.update(sprites.regions().values(), sprites.width(), sprites.height());
        }
    }
}
