package io.github.fernsehheft.pyroclast.mc1201.debug;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

/**
 * Finds out which mods the render thread works for, by looking many times a second at what it is doing. The time belongs
 * to the innermost mod on the stack, so the game's code counts for the mod that called it. Only for one thread.
 */
final class ModTimes {
	static final String WAITING = "(waiting)";
	private static final String GAME = "Minecraft";
	private static final String OURS = "Pyroclast";
	private static final int KEPT = 1000;
	/** Code that mixins put into other classes, for example {@code handler$abc000$create$draw}. */
	private static final Pattern INJECTED = Pattern.compile("([A-Za-z]+)\\$[a-z]{3}\\d{3}\\$([a-z][a-z0-9_-]+)\\$.*");

	private record Sample(String mod, String place) {}

	/** @param share of all samples, from 0 to 1 */
	record Share(String name, double share) {}

	private final ArrayDeque<Sample> samples = new ArrayDeque<>();
	/** The mod per package, or an empty text. */
	private final Map<String, String> packages = new HashMap<>();
	private final Map<String, String> names = new HashMap<>();

	void look(Thread thread) {
		StackTraceElement[] stack = thread.getStackTrace();
		if (stack.length == 0) return;
		samples.add(find(stack));
		if (samples.size() > KEPT) samples.remove();
	}

	void clear() {
		samples.clear();
	}

	private Sample find(StackTraceElement[] stack) {
		boolean ours = false;
		boolean game = false;
		String place = null;
		for (StackTraceElement frame : stack) {
			String type = frame.getClassName();
			String method = frame.getMethodName();
			if (type.endsWith("pyroclast.core.Commands") && method.equals("await") || type.endsWith("pyroclast.core.Swapchain") || method.equals("limitDisplayFPS")
				|| type.equals("org.lwjgl.glfw.GLFW") && method.startsWith("glfwWait")) return new Sample(WAITING, type + "." + method);
			if (type.startsWith("java.") || type.startsWith("jdk.") || type.startsWith("sun.") || type.startsWith("org.lwjgl.")) continue;
			if (place == null) place = type + "." + method;
			if (type.startsWith("io.github.fernsehheft.pyroclast.")) {
				ours = true;
				continue;
			}
			Matcher injected = INJECTED.matcher(method);
			if (injected.matches()) {
				String mod = injected.group(2);
				// Code around a call of the game is not to blame for what the game does in there.
				boolean around = game && (injected.group(1).startsWith("wrap") || injected.group(1).equals("redirect"));
				if (!around && !isLibrary(mod)) return new Sample(name(mod), type + "." + method);
				if (!mod.equals("pyroclast")) game = true;
				continue;
			}
			if (type.startsWith("net.minecraft.") || type.startsWith("com.mojang.")) {
				game = true;
				continue;
			}
			String mod = ofPackage(type);
			if (!mod.isEmpty()) return new Sample(mod, type + "." + method);
		}
		return new Sample(ours && !game ? OURS : GAME, place == null ? "?" : place);
	}

	private String ofPackage(String type) {
		int end = type.lastIndexOf('.');
		if (end < 0) return "";
		return packages.computeIfAbsent(type.substring(0, end), p -> {
			int inner = type.indexOf("$$Lambda");
			String file = (inner < 0 ? type : type.substring(0, inner)).replace('.', '/') + ".class";
			for (ModContainer mod : FabricLoader.getInstance().getAllMods()) {
				String id = mod.getMetadata().getId();
				if (!isLibrary(id) && mod.findPath(file).isPresent()) return name(id);
			}
			return "";
		});
	}

	/** Whether to look further for the mod that uses it. */
	private static boolean isLibrary(String mod) {
		return mod.startsWith("fabric") || mod.equals("mixinextras") || mod.equals("java") || mod.equals("minecraft") || mod.equals("pyroclast");
	}

	private String name(String id) {
		return names.computeIfAbsent(id, i -> FabricLoader.getInstance().getModContainer(i).map(mod -> mod.getMetadata().getName()).orElse(i));
	}

	int size() {
		return samples.size();
	}

	List<Share> mods() {
		return shares(Sample::mod);
	}

	/** Where in the code most of the time goes, for whoever reads the file. */
	List<Share> places() {
		return shares(sample -> sample.mod + ": " + sample.place);
	}

	private List<Share> shares(java.util.function.Function<Sample, String> key) {
		Map<String, Integer> counts = new HashMap<>();
		for (Sample sample : samples) counts.merge(key.apply(sample), 1, Integer::sum);
		List<Share> result = new ArrayList<>();
		counts.forEach((name, count) -> result.add(new Share(name, (double) count / samples.size())));
		result.sort(Comparator.comparingDouble(Share::share).reversed());
		return result;
	}
}
