package io.github.fernsehheft.pyroclast.core;

/** Thrown when a Vulkan call fails or a required capability is missing. */
public class VulkanException extends RuntimeException {
    public final int result;

    public VulkanException(String message) {
        this(message, 0);
    }

    public VulkanException(String message, int result) {
        super(message);
        this.result = result;
    }

    /** Throws if {@code result} is an error code; success codes such as SUBOPTIMAL pass. */
    public static int check(int result, String what) {
        if (result < 0) {
            throw new VulkanException(what + " failed with VkResult " + result, result);
        }
        return result;
    }
}
