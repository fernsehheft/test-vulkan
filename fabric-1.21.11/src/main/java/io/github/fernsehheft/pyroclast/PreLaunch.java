package io.github.fernsehheft.pyroclast;

import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.entrypoint.PreLaunchEntrypoint;
import org.lwjgl.system.Configuration;

public final class PreLaunch implements PreLaunchEntrypoint {
    /**
     * LWJGL lists all Vulkan extensions of a GPU on its per-thread stack. Current
     * drivers have so many that the default of 64 KiB overflows. The size is fixed
     * once LWJGL is first used, so it has to be set before the game starts.
     */
    @Override
    public void onPreLaunch() {
        Configuration.STACK_SIZE.set(1024);
        EngineOptions.load(FabricLoader.getInstance().getConfigDir());
    }
}
