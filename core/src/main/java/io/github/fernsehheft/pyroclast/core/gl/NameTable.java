package io.github.fernsehheft.pyroclast.core.gl;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

/** Maps OpenGL object names to objects. Name 0 is never handed out. */
final class NameTable<T> {
	private final List<T> objects = new ArrayList<>();
	private final ArrayDeque<Integer> free = new ArrayDeque<>();

	NameTable() {
		objects.add(null);
	}

	int add(IntFunction<T> create) {
		Integer reused = free.poll();
		int name = reused != null ? reused : objects.size();
		if (reused == null) objects.add(null);
		objects.set(name, create.apply(name));
		return name;
	}

	T get(int name) {
		return name > 0 && name < objects.size() ? objects.get(name) : null;
	}

	/** The name of an object that does not know it, or 0. */
	int name(T object) {
		return object == null ? 0 : objects.indexOf(object);
	}

	T remove(int name) {
		T old = get(name);
		if (old != null) {
			objects.set(name, null);
			free.add(name);
		}
		return old;
	}
}
