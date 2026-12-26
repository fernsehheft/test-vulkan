package io.github.fernsehheft.pyroclast.backend;

import static org.lwjgl.system.MemoryStack.stackPush;
import static org.lwjgl.vulkan.VK10.*;

import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import io.github.fernsehheft.pyroclast.core.VulkanException;
import java.nio.LongBuffer;
import java.util.OptionalDouble;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkSamplerCreateInfo;

final class VulkanSampler extends GpuSampler {
    private static final float NO_LOD_LIMIT = 1000f; // VK_LOD_CLAMP_NONE

    final long handle;
    private final VulkanDevice device;
    private final AddressMode u;
    private final AddressMode v;
    private final FilterMode min;
    private final FilterMode mag;
    private final int anisotropy;
    private final OptionalDouble maxLod;
    private boolean closed;

    VulkanSampler(VulkanDevice device, AddressMode u, AddressMode v, FilterMode min, FilterMode mag, int anisotropy, OptionalDouble maxLod) {
        this.device = device;
        this.u = u;
        this.v = v;
        this.min = min;
        this.mag = mag;
        this.anisotropy = anisotropy;
        this.maxLod = maxLod;
        try (MemoryStack stack = stackPush()) {
            VkSamplerCreateInfo info = VkSamplerCreateInfo.calloc(stack).sType$Default()
                    .magFilter(VulkanConst.filter(mag))
                    .minFilter(VulkanConst.filter(min))
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR)
                    .addressModeU(VulkanConst.addressMode(u))
                    .addressModeV(VulkanConst.addressMode(v))
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .anisotropyEnable(anisotropy > 1)
                    .maxAnisotropy(anisotropy)
                    .maxLod(maxLod.isPresent() ? (float) maxLod.getAsDouble() : NO_LOD_LIMIT);
            LongBuffer sampler = stack.mallocLong(1);
            VulkanException.check(vkCreateSampler(device.context.device, info, null, sampler), "vkCreateSampler");
            this.handle = sampler.get(0);
        }
    }

    @Override public AddressMode getAddressModeU() { return u; }
    @Override public AddressMode getAddressModeV() { return v; }
    @Override public FilterMode getMinFilter() { return min; }
    @Override public FilterMode getMagFilter() { return mag; }
    @Override public int getMaxAnisotropy() { return anisotropy; }
    @Override public OptionalDouble getMaxLod() { return maxLod; }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        device.commands.defer(() -> vkDestroySampler(device.context.device, handle, null));
    }
}
