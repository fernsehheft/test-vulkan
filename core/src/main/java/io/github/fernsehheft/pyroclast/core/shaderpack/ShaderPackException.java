package io.github.fernsehheft.pyroclast.core.shaderpack;

/** Something in a pack that cannot be used. The message is shown to the player. */
public final class ShaderPackException extends RuntimeException {
    public ShaderPackException(String message) {
        super(message);
    }
}
