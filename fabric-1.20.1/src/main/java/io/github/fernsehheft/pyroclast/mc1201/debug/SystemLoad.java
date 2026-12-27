package io.github.fernsehheft.pyroclast.mc1201.debug;

import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.management.OperatingSystemMXBean;
import net.minecraft.Util;

/** How busy all programs together keep the processor. Only for one thread. */
final class SystemLoad {
	private static boolean broken = Util.getPlatform() != Util.OS.WINDOWS;
	private static long idle;
	private static long all;

	private SystemLoad() {}

	/** Since the last call. */
	static double percent(OperatingSystemMXBean system) {
		if (!broken) {
			try {
				return Windows.percent();
			} catch (RuntimeException | LinkageError e) {
				broken = true;
			}
		}
		return Math.max(0, system.getCpuLoad()) * 100;
	}

	/** Windows counts the time of all cores itself, which is easier to check than what Java makes out of it. */
	private static final class Windows {
		static double percent() {
			WinBase.FILETIME idleTime = new WinBase.FILETIME();
			WinBase.FILETIME kernelTime = new WinBase.FILETIME();
			WinBase.FILETIME userTime = new WinBase.FILETIME();
			if (!Kernel32.INSTANCE.GetSystemTimes(idleTime, kernelTime, userTime)) throw new IllegalStateException("GetSystemTimes failed");
			long idleNow = idleTime.toDWordLong().longValue();
			// The time of the kernel includes the idle time.
			long allNow = kernelTime.toDWordLong().longValue() + userTime.toDWordLong().longValue();
			double part = allNow == all ? 0 : 1 - (double) (idleNow - idle) / (allNow - all);
			idle = idleNow;
			all = allNow;
			return part * 100;
		}
	}
}
