package io.github.fernsehheft.pyroclast.mixin;

import java.util.function.Function;
import net.minecraft.client.OptionInstance;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(OptionInstance.class)
public interface OptionInstanceAccessor<T> {
    @Accessor("toString")
    Function<T, Component> pyroclast$toString();

    @Accessor("tooltip")
    OptionInstance.TooltipSupplier<T> pyroclast$tooltip();

    @Accessor("initialValue")
    T pyroclast$initialValue();
}
