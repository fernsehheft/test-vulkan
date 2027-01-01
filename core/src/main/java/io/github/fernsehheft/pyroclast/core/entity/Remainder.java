package io.github.fernsehheft.pyroclast.core.entity;

/** The {@code %} of Java for floats, with the same results to the last bit. Processors have no fast instruction for it. */
public final class Remainder {
	private Remainder() {}

	/** @param b greater than 0 */
	public static float of(float a, float b) {
		if (a < b && a > -b) return a;
		double times = (double) a / b;
		// Beyond that the product below may not be exact, and this is also false for numbers that are not finite.
		if (!(times < 1 << 28 && times > -(1 << 28))) return a % b;
		double rest = a - (double) b * (int) times;
		if (a < 0) {
			if (rest > 0) rest -= b;
			return rest == 0 ? -0F : (float) rest;
		}
		if (rest < 0) rest += b;
		return (float) rest;
	}
}
