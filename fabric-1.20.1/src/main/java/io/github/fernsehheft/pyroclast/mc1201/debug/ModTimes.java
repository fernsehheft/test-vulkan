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
 * to the innermost mod on the stack, so the game's code counts for the mod that called it. Our own code counts for us,
 * whoever called it. Only for one thread.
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

	/** What the thread was doing at one moment, the innermost first. */
	private record Look(long time, StackTraceElement[] stack) {}

	/** The last seconds in full. */
	private final ArrayDeque<Look> looks = new ArrayDeque<>();
	private final ArrayDeque<Sample> samples = new ArrayDeque<>();
	/** The mod per package, or an empty text. */
	private final Map<String, String> packages = new HashMap<>();
	private final Map<String, String> names = new HashMap<>();

	void look(Thread thread) {
		StackTraceElement[] stack = thread.getStackTrace();
		if (stack.length == 0) return;
		looks.add(new Look(System.nanoTime(), stack));
		if (looks.size() > KEPT) looks.remove();
		samples.add(find(stack));
		if (samples.size() > KEPT) samples.remove();
	}

	void clear() {
		samples.clear();
		looks.clear();
	}

	/** What was seen in a frame, as mod and calls, the most frequent first. */
	List<Share> during(long begin, long end) {
		Map<String, Integer> counts = new HashMap<>();
		int all = 0;
		for (Look look : looks) {
			if (look.time - begin < 0 || look.time - end > 0) continue;
			all++;
			counts.merge(find(look.stack).mod + ": " + calls(look.stack), 1, Integer::sum);
		}
		return shares(counts, all);
	}

	/** The innermost calls, without those of Java itself except for the first. */
	private static String calls(StackTraceElement[] stack) {
		StringBuilder out = new StringBuilder(shortName(stack[0]));
		int shown = 0;
		for (int i = 1; i < stack.length && shown < 5; i++) {
			String type = stack[i].getClassName();
			if (type.startsWith("java.") || type.startsWith("jdk.") || type.startsWith("sun.")) continue;
			out.append(" < ").append(shortName(stack[i]));
			shown++;
		}
		return out.toString();
	}

	private static String shortName(StackTraceElement frame) {
		String type = frame.getClassName();
		return type.substring(type.lastIndexOf('.') + 1) + "." + frame.getMethodName();
	}

	private Sample find(StackTraceElement[] stack) {
		boolean game = false;
		boolean ours = false;
		String place = null;
		for (StackTraceElement frame : stack) {
			String type = frame.getClassName();
			String method = frame.getMethodName();
			if (type.endsWith("pyroclast.core.Commands") && method.equals("await") || type.endsWith("pyroclast.core.Swapchain") || method.equals("limitDisplayFPS")
				|| type.equals("org.lwjgl.glfw.GLFW") && method.startsWith("glfwWait")) return new Sample(WAITING, type + "." + method);
			if (type.startsWith("java.") || type.startsWith("jdk.") || type.startsWith("sun.") || type.startsWith("org.lwjgl.")) continue;
			// Some of our code is in classes of the game.
			boolean isOurs = type.startsWith("io.github.fernsehheft.pyroclast.") || method.contains("pyroclast$");
			if (place == null) {
				place = type + "." + method;
				ours = isOurs;
			}
			if (isOurs) continue;
			Matcher injected = INJECTED.matcher(method);
			if (injected.matches()) {
				String mod = injected.group(2);
				// Code around a call of the game is not to blame for what the game does in there.
				boolean around = game && (injected.group(1).startsWith("wrap") || injected.group(1).equals("redirect"));
				if (!around && !isLibrary(mod)) return sample(ours, name(mod), type + "." + method, place);
				game = true;
				continue;
			}
			if (type.startsWith("net.minecraft.") || type.startsWith("com.mojang.")) {
				game = true;
				continue;
			}
			String mod = ofPackage(type);
			if (!mod.isEmpty()) return sample(ours, mod, type + "." + method, place);
		}
		return new Sample(ours ? OURS : GAME, place == null ? "?" : place);
	}

	private static Sample sample(boolean ours, String mod, String modPlace, String ourPlace) {
		return ours ? new Sample(OURS, ourPlace + " for " + mod) : new Sample(mod, modPlace);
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
		return shares(counts, samples.size());
	}

	private static List<Share> shares(Map<String, Integer> counts, int all) {
		List<Share> result = new ArrayList<>();
		counts.forEach((name, count) -> result.add(new Share(name, (double) count / all)));
		result.sort(Comparator.comparingDouble(Share::share).reversed());
		return result;
	}
}
