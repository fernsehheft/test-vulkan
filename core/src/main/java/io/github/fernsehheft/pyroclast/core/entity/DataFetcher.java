package io.github.fernsehheft.pyroclast.core.entity;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Makes going through many objects faster with other cores of the processor, without giving them any of the work.
 *
 * <p>With thousands of objects, a core mostly waits until their data has come from main memory. Here, other cores are a
 * bit ahead and read the same objects, so that the data is already in the cache that all cores share. They never change
 * anything and call no code of the objects, so the result is the same as without them, whoever wrote those objects.
 *
 * <p>Whether it helps depends on the processor and on the objects. So it is measured, and it stops where it does not.
 */
public final class DataFetcher {
	private static final Logger LOGGER = LoggerFactory.getLogger("Pyroclast");
	/** Below this, waking up the other cores is not worth it. */
	private static final int FEWEST = 400;
	/** How many objects a core takes at once. */
	private static final int STEP = 8;
	/** How far to be ahead at least, and at most, because the cache is small. */
	private static final int LEAD = 24;
	private static final int WINDOW = 256;
	/** How many objects are read for one entry of the list, and how many elements of an array. */
	private static final int BUDGET = 48;
	private static final int ELEMENTS = 16;

	private static final int HELPERS = Math.min(3, Runtime.getRuntime().availableProcessors() / 4);
	private static final Thread[] threads = new Thread[HELPERS];
	private static volatile Job job;
	/** Keeps the compiler from leaving out reads whose result nobody needs. */
	private static volatile int sink;
	private static volatile boolean broken;

	/** Where the main thread is in the list. Written all the time, so it is not volatile. */
	@SuppressWarnings("unused")
	private static int reached;
	private static final VarHandle REACHED;

	static {
		try {
			REACHED = MethodHandles.lookup().findStaticVarHandle(DataFetcher.class, "reached", int.class);
		} catch (ReflectiveOperationException e) {
			throw new ExceptionInInitializerError(e);
		}
	}

	/** Types that many objects share, or that are not worth following. They are read, but not what they refer to. */
	private static volatile Predicate<Class<?>> shared = type -> false;

	private static final class Job {
		final List<?> list;
		final int end;
		final Function<Object, Object> target;
		final AtomicInteger next;
		volatile boolean over;

		Job(List<?> list, int start, int end, Function<Object, Object> target) {
			this.list = list;
			this.end = end;
			this.target = target;
			next = new AtomicInteger(start + LEAD);
		}
	}

	private final String name;
	private final Trial trial = new Trial();
	private long started;
	private int count;
	private boolean helping;
	private volatile int length;

	/** @param name what the work is, for the log */
	public DataFetcher(String name) {
		this.name = name;
	}

	public static void setShared(Predicate<Class<?>> types) {
		shared = types;
	}

	/**
	 * Called right before going through a part of a list. The list may change meanwhile.
	 *
	 * @param target gives the object that will be needed for an entry, or null if there is nothing to do for it. Called
	 *               on other threads, so it must only read.
	 */
	public void start(List<?> list, int start, int end, Function<Object, Object> target) {
		count = 0;
		length = end - start;
		if (end - start < FEWEST || HELPERS == 0 || broken || !Shortcut.HELPER_CORES.isEnabled()) return;
		count = end - start;
		helping = trial.next();
		REACHED.setOpaque(start);
		started = System.nanoTime();
		if (!helping) return;
		job = new Job(list, start, end, target);
		for (int i = 0; i < HELPERS; i++) {
			if (threads[i] == null) {
				Thread thread = threads[i] = new Thread(DataFetcher::help, "Pyroclast Helper " + (i + 1));
				thread.setDaemon(true);
				thread.start();
			} else {
				LockSupport.unpark(threads[i]);
			}
		}
	}

	/** What the other cores do for this work right now, in words. */
	public String status() {
		if (!Shortcut.HELPER_CORES.isEnabled()) return "switched off";
		if (HELPERS == 0) return "not possible, fewer than 4 cores";
		if (broken) return "failed, see the log";
		if (length < FEWEST) return "idle, only " + length + " of at least " + FEWEST + " blocks";
		String measured = trial.measured;
		return measured == null ? "trying out" : measured;
	}

	public static int helpers() {
		return HELPERS;
	}

	/** Tells the other cores where the work is. */
	public static void at(int index) {
		// Every write takes the value away from the cores that look at it.
		if ((index & 7) == 0) REACHED.setOpaque(index);
	}

	/** Called when the part of the list is done. */
	public void stop() {
		if (count == 0) return;
		long time = System.nanoTime() - started;
		if (helping) {
			job.over = true;
			job = null;
		}
		String result = trial.took(helping, (double) time / count);
		if (result != null) LOGGER.info("Helper cores for {}: {}", name, result);
		count = 0;
	}

	private static void help() {
		Object[] queue = new Object[BUDGET];
		while (!broken) {
			Job current = job;
			if (current == null || current.over || current.next.get() >= current.end) {
				LockSupport.park(DataFetcher.class);
				continue;
			}
			try {
				help(current, queue);
			} catch (Throwable e) {
				broken = true;
				LOGGER.warn("Helper cores are off, because reading ahead failed", e);
			}
			// Nothing of an old world may be kept.
			Arrays.fill(queue, null);
		}
	}

	private static void help(Job job, Object[] queue) {
		int read = 0;
		while (!job.over) {
			int i = job.next.getAndAdd(STEP);
			if (i >= job.end) break;
			int main = (int) REACHED.getOpaque();
			if (i < main + STEP) {
				// Too late for these.
				job.next.accumulateAndGet(main + LEAD, Math::max);
				continue;
			}
			for (int spins = 0; i > (int) REACHED.getOpaque() + WINDOW && !job.over; spins++) {
				if (spins < 2000) Thread.onSpinWait();
				else Thread.yield();
			}
			for (int end = Math.min(i + STEP, job.end); i < end && !job.over; i++) {
				Object item;
				try {
					item = job.list.get(i);
				} catch (IndexOutOfBoundsException e) {
					// Entries were removed meanwhile.
					return;
				}
				Object target = item == null ? null : job.target.apply(item);
				if (target != null) read += read(target, queue);
			}
		}
		sink = read;
	}

	/** Reads an object and what it refers to, the nearest first. */
	static int read(Object root, Object[] queue) {
		queue[0] = root;
		int size = 1;
		int sum = 0;
		for (int i = 0; i < size; i++) {
			Object object = queue[i];
			Class<?> type = object.getClass();
			if (object instanceof Object[] array) {
				for (int e = 0; e < Math.min(array.length, ELEMENTS) && size < queue.length; e++) {
					if (array[e] != null) queue[size++] = array[e];
				}
				continue;
			}
			if (type == ArrayList.class) {
				size = elements((ArrayList<?>) object, queue, size);
				continue;
			}
			Layout layout = LAYOUTS.get(type);
			sum += layout.id;
			if (i > 0 && layout.leaf) continue;
			for (int f = 0; f < layout.fields.length && size < queue.length; f++) {
				Object value;
				try {
					value = (Object) layout.fields[f].invokeExact(object);
				} catch (Throwable e) {
					throw new IllegalStateException("Could not read a field of " + type.getName(), e);
				}
				if (value != null) queue[size++] = value;
			}
		}
		return sum;
	}

	private static int elements(ArrayList<?> list, Object[] queue, int size) {
		try {
			for (int e = 0; e < Math.min(list.size(), ELEMENTS) && size < queue.length; e++) {
				Object element = list.get(e);
				if (element != null) queue[size++] = element;
			}
		} catch (IndexOutOfBoundsException e) {
			// It got shorter meanwhile.
		}
		return size;
	}

	private record Layout(MethodHandle[] fields, boolean leaf, int id) {}

	private static final ClassValue<Layout> LAYOUTS = new ClassValue<>() {
		@Override
		protected Layout computeValue(Class<?> type) {
			boolean leaf = type.isArray() || type.isEnum() || type.getName().startsWith("java.") || type.getName().startsWith("jdk.")
				|| shared.test(type);
			List<MethodHandle> fields = new ArrayList<>();
			try {
				for (Class<?> c = type; c != null && !c.getName().startsWith("java."); c = c.getSuperclass()) {
					MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(c, MethodHandles.lookup());
					for (Field field : c.getDeclaredFields()) {
						if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
						fields.add(lookup.unreflectGetter(field).asType(MethodType.methodType(Object.class, Object.class)));
					}
				}
			} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
				// Some fields have types of mods that are not there. What was found until then is enough.
			}
			return new Layout(fields.toArray(MethodHandle[]::new), leaf, type.hashCode());
		}
	};

	/** Compares runs with and without help, and decides which is better for the next minute. */
	static final class Trial {
		private static final int RUNS = 24;
		private static final int PAUSE = 1200;

		private final double[][] times = new double[2][RUNS];
		private final int[] counts = new int[2];
		private int pause;
		private int runs;
		private boolean helps;
		private boolean known;
		/** The latest result in words. */
		private volatile String measured;

		/** Whether to use the other cores in the next run. */
		boolean next() {
			if (pause > 0) {
				pause--;
				return helps;
			}
			runs++;
			boolean with = (runs * 0x9E3779B9 >>> 16 & 1) != 0;
			// Both have to be measured equally often.
			return counts[with ? 1 : 0] < RUNS == with;
		}

		/** Returns what to tell when the decision changed, otherwise null. */
		String took(boolean with, double time) {
			if (pause > 0) return null;
			int w = with ? 1 : 0;
			if (counts[w] < RUNS) times[w][counts[w]++] = time;
			if (counts[0] < RUNS || counts[1] < RUNS) return null;
			double without = median(times[0]);
			double help = median(times[1]);
			boolean before = helps;
			// Other programs need the cores too, so a small gain is not enough.
			helps = help < without * 0.92;
			counts[0] = counts[1] = 0;
			pause = PAUSE;
			measured = String.format(java.util.Locale.ROOT, "%s, %.0f ns per block with and %.0f ns without", helps ? "on" : "off", help, without);
			if (known && helps == before) return null;
			known = true;
			return measured;
		}

		private static double median(double[] values) {
			double[] sorted = values.clone();
			Arrays.sort(sorted);
			return (sorted[sorted.length / 2 - 1] + sorted[sorted.length / 2]) / 2;
		}
	}
}
