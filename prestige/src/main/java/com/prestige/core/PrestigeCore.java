package com.prestige.core;

/** Holds the single live {@link ModuleManager} so any subsystem can reach it. */
public final class PrestigeCore {
	private static ModuleManager manager;

	private PrestigeCore() {
	}

	public static void setManager(ModuleManager m) {
		manager = m;
	}

	public static ModuleManager manager() {
		return manager;
	}
}
