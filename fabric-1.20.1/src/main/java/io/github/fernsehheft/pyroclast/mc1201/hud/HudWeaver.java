package io.github.fernsehheft.pyroclast.mc1201.hud;

import java.util.HashMap;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.MappingResolver;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.MixinEnvironment;
import org.spongepowered.asm.mixin.transformer.IMixinTransformer;
import org.spongepowered.asm.mixin.transformer.ext.Extensions;
import org.spongepowered.asm.mixin.transformer.ext.IExtension;
import org.spongepowered.asm.mixin.transformer.ext.ITargetClassContext;

/**
 * Turns what the game's HUD calls into the parts of {@link HudParts}. It works on the finished class, after the mixins of
 * all mods, so that code they inject becomes parts too, whatever mod it is from.
 *
 * <p>Some mods put code around everything else once all mixins are in, for example to collect the draws of a method and
 * make them at its end. That has to be inside the part. So this is an extension of Mixin, which has its turn after them.
 */
public final class HudWeaver implements IExtension {
	private static final String PARTS = "io/github/fernsehheft/pyroclast/mc1201/hud/HudParts";
	private static final String LISTENERS = "io/github/fernsehheft/pyroclast/mc1201/hud/HudListeners";
	private static final String CALLBACK_INFO = "org/spongepowered/asm/mixin/injection/callback/CallbackInfo";
	private static final String FABRIC_EVENT = "net/fabricmc/fabric/api/client/rendering/v1/HudRenderCallback";
	private static final String GUI = FabricLoader.getInstance().getMappingResolver().mapClassName("intermediary", "net.minecraft.class_329").replace('.', '/');

	private HudWeaver() {}

	/** Has to be called before the game's classes are loaded. */
	public static void register() {
		try {
			Extensions extensions = (Extensions) ((IMixinTransformer) MixinEnvironment.getCurrentEnvironment().getActiveTransformer()).getExtensions();
			extensions.add(new HudWeaver());
			// Extensions only take part once they are selected, which has already happened for this phase.
			extensions.select(MixinEnvironment.getCurrentEnvironment());
		} catch (RuntimeException | LinkageError e) {
			// These are inner parts of Mixin, which another loader or version may have changed. The game can do without.
			LoggerFactory.getLogger("Pyroclast").warn("Most of the HUD is drawn without reuse", e);
		}
	}

	@Override
	public boolean checkActive(MixinEnvironment environment) {
		return true;
	}

	@Override
	public void preApply(ITargetClassContext context) {}

	@Override
	public void postApply(ITargetClassContext context) {
		String name = context.getClassNode().name;
		if (name.equals(GUI)) weave(context.getClassNode());
		else if (name.equals(FABRIC_EVENT)) weaveListeners(context.getClassNode());
	}

	@Override
	public void export(MixinEnvironment environment, String name, boolean force, ClassNode node) {}

	/** Changes the game's class {@code Gui}. */
	private static void weave(ClassNode gui) {
		MappingResolver names = FabricLoader.getInstance().getMappingResolver();
		String render = names.mapMethodName("intermediary", "net.minecraft.class_329", "method_1753", "(Lnet/minecraft/class_332;F)V");
		String graphics = "L" + names.mapClassName("intermediary", "net.minecraft.class_332").replace('.', '/') + ";";
		Map<String, MethodNode> methods = new HashMap<>();
		for (MethodNode method : gui.methods) methods.put(method.name + method.desc, method);
		MethodNode start = methods.get(render + "(" + graphics + "F)V");
		if (start == null) return;

		Map<MethodNode, Integer> calls = new HashMap<>();
		for (AbstractInsnNode instruction : start.instructions) {
			if (!(instruction instanceof MethodInsnNode call) || !call.owner.equals(gui.name)) continue;
			MethodNode method = methods.get(call.name + call.desc);
			if (method != null && method.desc.contains(graphics) && Type.getReturnType(method.desc) == Type.VOID_TYPE) calls.merge(method, 1, Integer::sum);
		}
		calls.forEach((method, count) -> {
			// Methods that are called for several things are too small to matter. The listeners of Fabric's event are parts themselves.
			if (count == 1 && !method.name.contains("$fabric-rendering-v1$")) wrap(method);
		});
	}

	private static void wrap(MethodNode method) {
		int info = -1;
		int local = (method.access & Opcodes.ACC_STATIC) != 0 ? 0 : 1;
		for (Type argument : Type.getArgumentTypes(method.desc)) {
			if (argument.getInternalName().equals(CALLBACK_INFO)) info = local;
			local += argument.getSize();
		}
		for (AbstractInsnNode instruction : method.instructions.toArray()) {
			if (instruction.getOpcode() != Opcodes.RETURN) continue;
			InsnList end = new InsnList();
			end.add(new LdcInsnNode(method.name));
			if (info >= 0) end.add(new VarInsnNode(Opcodes.ALOAD, info));
			end.add(new MethodInsnNode(Opcodes.INVOKESTATIC, PARTS, "end", info >= 0 ? "(Ljava/lang/String;L" + CALLBACK_INFO + ";)V" : "(Ljava/lang/String;)V", false));
			method.instructions.insertBefore(instruction, end);
		}
		InsnList begin = new InsnList();
		LabelNode run = new LabelNode();
		begin.add(new LdcInsnNode(method.name));
		begin.add(new MethodInsnNode(Opcodes.INVOKESTATIC, PARTS, "begin", "(Ljava/lang/String;)Z", false));
		begin.add(new JumpInsnNode(Opcodes.IFNE, run));
		begin.add(new InsnNode(Opcodes.RETURN));
		begin.add(run);
		method.instructions.insert(begin);
	}

	/** Changes the event of Fabric API that calls the listeners of mods. */
	private static void weaveListeners(ClassNode event) {
		for (MethodNode method : event.methods) {
			for (AbstractInsnNode instruction : method.instructions) {
				if (!(instruction instanceof MethodInsnNode call) || call.getOpcode() != Opcodes.INVOKEINTERFACE || !call.owner.equals(FABRIC_EVENT)) continue;
				call.setOpcode(Opcodes.INVOKESTATIC);
				call.desc = "(L" + FABRIC_EVENT + ";" + call.desc.substring(1);
				call.owner = LISTENERS;
				call.name = "call";
				call.itf = false;
			}
		}
	}
}
