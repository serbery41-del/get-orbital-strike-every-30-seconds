package com.prestige.core;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/**
 * A single configurable module setting. Concrete types cover booleans, bounded
 * integers/doubles, enumerated choices and free text. Every Prestige module
 * registers at least two of these so behaviour is always tunable in the GUI
 * and persisted by the configuration manager.
 */
public abstract class Setting<T> {
	public final String name;
	protected T value;
	protected final T defaultValue;

	protected Setting(String name, T defaultValue) {
		this.name = name;
		this.value = defaultValue;
		this.defaultValue = defaultValue;
	}

	public T get() {
		return value;
	}

	public void set(T newValue) {
		value = sanitize(newValue);
	}

	public T getDefault() {
		return defaultValue;
	}

	public void reset() {
		value = defaultValue;
	}

	/** Clamp/validate an incoming value for this setting type. */
	protected abstract T sanitize(T candidate);

	/** Adjust the value by a GUI step (+1 / -1). Text settings ignore this. */
	public void adjust(int direction) {
	}

	public abstract JsonElement serialize();

	public abstract void deserialize(JsonElement element);

	static boolean asBool(JsonElement e, boolean fallback) {
		try {
			return e != null && e.isJsonPrimitive() ? e.getAsBoolean() : fallback;
		} catch (Exception ex) {
			return fallback;
		}
	}

	static int asInt(JsonElement e, int fallback) {
		try {
			return e != null && e.isJsonPrimitive() ? e.getAsInt() : fallback;
		} catch (Exception ex) {
			return fallback;
		}
	}

	static double asDouble(JsonElement e, double fallback) {
		try {
			return e != null && e.isJsonPrimitive() ? e.getAsDouble() : fallback;
		} catch (Exception ex) {
			return fallback;
		}
	}

	static String asString(JsonElement e, String fallback) {
		try {
			return e != null && e.isJsonPrimitive() ? e.getAsString() : fallback;
		} catch (Exception ex) {
			return fallback;
		}
	}

	public static final class BoolSetting extends Setting<Boolean> {
		public BoolSetting(String name, boolean defaultValue) {
			super(name, defaultValue);
		}

		@Override
		protected Boolean sanitize(Boolean candidate) {
			return candidate != null && candidate;
		}

		@Override
		public void adjust(int direction) {
			value = !value;
		}

		public void toggle() {
			value = !value;
		}

		@Override
		public JsonElement serialize() {
			return new JsonPrimitive(value);
		}

		@Override
		public void deserialize(JsonElement element) {
			value = asBool(element, defaultValue);
		}
	}

	public static final class IntSetting extends Setting<Integer> {
		public final int min;
		public final int max;
		public final int step;

		public IntSetting(String name, int defaultValue, int min, int max) {
			this(name, defaultValue, min, max, 1);
		}

		public IntSetting(String name, int defaultValue, int min, int max, int step) {
			super(name, defaultValue);
			this.min = min;
			this.max = max;
			this.step = Math.max(1, step);
			value = sanitize(defaultValue);
		}

		@Override
		protected Integer sanitize(Integer candidate) {
			int v = candidate == null ? defaultValue : candidate;
			return Math.max(min, Math.min(max, v));
		}

		@Override
		public void adjust(int direction) {
			set(value + direction * step);
		}

		@Override
		public JsonElement serialize() {
			return new JsonPrimitive(value);
		}

		@Override
		public void deserialize(JsonElement element) {
			value = sanitize(asInt(element, defaultValue));
		}
	}

	public static final class DoubleSetting extends Setting<Double> {
		public final double min;
		public final double max;
		public final double step;

		public DoubleSetting(String name, double defaultValue, double min, double max) {
			this(name, defaultValue, min, max, 0.1);
		}

		public DoubleSetting(String name, double defaultValue, double min, double max, double step) {
			super(name, defaultValue);
			this.min = min;
			this.max = max;
			this.step = step;
			value = sanitize(defaultValue);
		}

		@Override
		protected Double sanitize(Double candidate) {
			double v = candidate == null ? defaultValue : candidate;
			return Math.max(min, Math.min(max, v));
		}

		@Override
		public void adjust(int direction) {
			set(Math.round((value + direction * step) * 100.0) / 100.0);
		}

		@Override
		public JsonElement serialize() {
			return new JsonPrimitive(value);
		}

		@Override
		public void deserialize(JsonElement element) {
			value = sanitize(asDouble(element, defaultValue));
		}
	}

	public static final class ChoiceSetting extends Setting<String> {
		private final List<String> options;

		public ChoiceSetting(String name, String defaultValue, String... options) {
			super(name, defaultValue);
			this.options = new ArrayList<>(List.of(options));
			if (this.options.isEmpty()) {
				this.options.add(defaultValue);
			}
			value = sanitize(defaultValue);
		}

		public List<String> options() {
			return options;
		}

		public int index() {
			return Math.max(0, options.indexOf(value));
		}

		@Override
		protected String sanitize(String candidate) {
			if (candidate == null) {
				return defaultValue;
			}
			return options.contains(candidate) ? candidate : defaultValue;
		}

		@Override
		public void adjust(int direction) {
			int next = Math.floorMod(index() + direction, options.size());
			value = options.get(next);
		}

		@Override
		public JsonElement serialize() {
			return new JsonPrimitive(value);
		}

		@Override
		public void deserialize(JsonElement element) {
			value = sanitize(asString(element, defaultValue));
		}
	}

	public static final class TextSetting extends Setting<String> {
		public TextSetting(String name, String defaultValue) {
			super(name, defaultValue);
		}

		@Override
		protected String sanitize(String candidate) {
			return candidate == null ? "" : candidate;
		}

		@Override
		public JsonElement serialize() {
			return new JsonPrimitive(value);
		}

		@Override
		public void deserialize(JsonElement element) {
			value = sanitize(asString(element, defaultValue));
		}
	}

	// --- Compact factories used by module constructors ---------------------

	public static BoolSetting bool(String name, boolean defaultValue) {
		return new BoolSetting(name, defaultValue);
	}

	public static IntSetting int_(String name, int defaultValue, int min, int max) {
		return new IntSetting(name, defaultValue, min, max);
	}

	public static DoubleSetting dbl(String name, double defaultValue, double min, double max) {
		return new DoubleSetting(name, defaultValue, min, max);
	}

	public static ChoiceSetting choice(String name, String defaultValue, String... options) {
		return new ChoiceSetting(name, defaultValue, options);
	}

	public static TextSetting text(String name, String defaultValue) {
		return new TextSetting(name, defaultValue);
	}
}
