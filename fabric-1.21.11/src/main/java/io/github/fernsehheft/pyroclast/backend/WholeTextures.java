package io.github.fernsehheft.pyroclast.backend;

import com.mojang.blaze3d.platform.NativeImage;
import io.github.fernsehheft.pyroclast.core.BlockSides;
import io.github.fernsehheft.pyroclast.mixin.SpriteContentsAccessor;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.jspecify.annotations.Nullable;

/** Which parts of the texture of all blocks belong to sprites without any transparent pixel. */
public final class WholeTextures implements BlockSides.Textures {
    /** Pixels per cell. Smaller sprites count as if they had holes. */
    private static final int CELL = 4;

    private static volatile @Nullable WholeTextures blocks;

    private final int width, height, columns;
    private final boolean[] whole;

    private WholeTextures(Iterable<TextureAtlasSprite> sprites, int width, int height) {
        this.width = width;
        this.height = height;
        columns = width / CELL;
        whole = new boolean[columns * (height / CELL)];
        for (TextureAtlasSprite sprite : sprites) {
            SpriteContents contents = sprite.contents();
            if (!isWhole(((SpriteContentsAccessor) contents).pyroclast$image())) continue;
            // The sprite starts behind its padding, which getX() may or may not contain. The texture position tells.
            int left = Math.round(sprite.getU0() * width), top = Math.round(sprite.getV0() * height);
            int right = left + contents.width(), bottom = top + contents.height();
            for (int y = (top + CELL - 1) / CELL; y < bottom / CELL; y++) {
                for (int x = (left + CELL - 1) / CELL; x < right / CELL; x++) whole[y * columns + x] = true;
            }
        }
    }

    /** Call when the texture has changed. */
    public static void update(Iterable<TextureAtlasSprite> sprites, int width, int height) {
        blocks = new WholeTextures(sprites, width, height);
    }

    static @Nullable WholeTextures blocks() {
        return blocks;
    }

    /** Looks at all pictures of an animation. */
    private static boolean isWhole(NativeImage image) {
        if (!image.format().hasAlpha()) return true;
        if (image.format() != NativeImage.Format.RGBA) return false;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (image.getPixel(x, y) >>> 24 != 255) return false;
            }
        }
        return true;
    }

    @Override
    public boolean isWhole(float u, float v) {
        int x = (int) (u * width) / CELL, y = (int) (v * height) / CELL;
        return u >= 0 && v >= 0 && x < columns && y * columns + x < whole.length && whole[y * columns + x];
    }
}
