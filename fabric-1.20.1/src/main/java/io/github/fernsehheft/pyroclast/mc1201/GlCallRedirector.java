package io.github.fernsehheft.pyroclast.mc1201;

import io.github.fernsehheft.pyroclast.core.settings.EngineOptions;
import io.github.fernsehheft.pyroclast.mc1201.hud.HudWeaver;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

/**
 * Points every OpenGL call in the classes listed by {@code GlCallersMixin} at the
 * method of the same name and signature in {@code VkGl}. The same goes for the
 * GLFW functions that deal with an OpenGL context.
 */
public final class GlCallRedirector implements IMixinConfigPlugin {
	private static final String FACADE = "io/github/fernsehheft/pyroclast/core/gl/VkGl";
	private static final String GLFW = "org/lwjgl/glfw/GLFW";

	private Set<String> facadeMethods;

	@Override
	public void onLoad(String mixinPackage) {
		// LWJGL lists all device extensions on its thread-local stack, and current drivers
		// have more of them than fit into the default 64 KiB. It reads this only once.
		if (Integer.getInteger("org.lwjgl.system.stackSize", 0) < 512) System.setProperty("org.lwjgl.system.stackSize", "512");
		EngineOptions.load(FabricLoader.getInstance().getConfigDir());
		HudWeaver.register();

		// Read the class file instead of loading the class, which is too early here.
		facadeMethods = new HashSet<>();
		try (InputStream in = GlCallRedirector.class.getClassLoader().getResourceAsStream(FACADE + ".class")) {
			new ClassReader(in).accept(new ClassVisitor(Opcodes.ASM9) {
				@Override
				public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
					if ((access & Opcodes.ACC_PUBLIC) != 0) facadeMethods.add(name + descriptor);
					return null;
				}
			}, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
		} catch (IOException e) {
			throw new IllegalStateException("Could not read " + FACADE, e);
		}
	}

	@Override
	public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
		if (!mixinClassName.endsWith(".GlCallersMixin")) return;
		for (MethodNode method : targetClass.methods) {
			for (AbstractInsnNode instruction : method.instructions) {
				if (!(instruction instanceof MethodInsnNode call) || call.getOpcode() != Opcodes.INVOKESTATIC) continue;
				boolean known = facadeMethods.contains(call.name + call.desc);
				if (call.owner.startsWith("org/lwjgl/opengl/")) {
					// Calls that other mods add to these classes may be to anything; GlFunctionTable takes care of the rest.
					if (known) call.owner = FACADE;
				} else if (call.owner.equals(GLFW) && known) {
					call.owner = FACADE;
				}
			}
		}
	}

	@Override
	public String getRefMapperConfig() {
		return null;
	}

	@Override
	public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
		return true;
	}

	@Override
	public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

	@Override
	public List<String> getMixins() {
		return null;
	}

	@Override
	public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
