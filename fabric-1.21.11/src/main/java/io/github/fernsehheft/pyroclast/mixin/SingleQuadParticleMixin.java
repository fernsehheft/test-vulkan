package io.github.fernsehheft.pyroclast.mixin;

import static org.lwjgl.system.MemoryUtil.memPutFloat;
import static org.lwjgl.system.MemoryUtil.memPutInt;

import io.github.fernsehheft.pyroclast.entity.PlainParticles;
import io.github.fernsehheft.pyroclast.entity.TickedParticle;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.util.ARGB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

@Mixin(SingleQuadParticle.class)
abstract class SingleQuadParticleMixin extends Particle implements TickedParticle {
    @Shadow protected float rCol;
    @Shadow protected float gCol;
    @Shadow protected float bCol;
    @Shadow protected float alpha;
    @Shadow protected float roll;
    @Shadow protected float oRoll;

    private SingleQuadParticleMixin(ClientLevel level, double x, double y, double z) {
        super(level, x, y, z);
    }

    @Shadow public abstract SingleQuadParticle.FacingCameraMode getFacingCameraMode();
    @Shadow public abstract float getQuadSize(float partialTick);
    @Shadow protected abstract SingleQuadParticle.Layer getLayer();
    @Shadow protected abstract float getU0();
    @Shadow protected abstract float getU1();
    @Shadow protected abstract float getV0();
    @Shadow protected abstract float getV1();

    @Override
    public boolean pyroclast$isPlain() {
        return PlainParticles.isPlain(getClass()) && getFacingCameraMode() == SingleQuadParticle.FacingCameraMode.LOOKAT_XYZ;
    }

    @Override
    public SingleQuadParticle.Layer pyroclast$layer() {
        return getLayer();
    }

    @Override
    public void pyroclast$write(long to, double originX, double originY, double originZ) {
        memPutFloat(to, (float) (xo - originX));
        memPutFloat(to + 4, (float) (yo - originY));
        memPutFloat(to + 8, (float) (zo - originZ));
        memPutFloat(to + 12, getQuadSize(0));
        memPutFloat(to + 16, (float) (x - originX));
        memPutFloat(to + 20, (float) (y - originY));
        memPutFloat(to + 24, (float) (z - originZ));
        memPutFloat(to + 28, getQuadSize(1));
        memPutFloat(to + 32, getU0());
        memPutFloat(to + 36, getV0());
        memPutFloat(to + 40, getU1());
        memPutFloat(to + 44, getV1());
        memPutInt(to + 48, ARGB.toABGR(ARGB.colorFromFloat(alpha, rCol, gCol, bCol)));
        memPutInt(to + 52, getLightColor(0.5F));
        memPutFloat(to + 56, oRoll);
        memPutFloat(to + 60, roll);
    }
}
