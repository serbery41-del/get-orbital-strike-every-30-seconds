package com.prestige.core;

import java.util.ArrayDeque;
import java.util.Deque;

/** Small toast queue rendered by the Notification Manager module. */
public final class Notifications {
	private Notifications() {
	}

	public record Note(String message, long createdMs, int color) {
	}

	private static final Deque<Note> QUEUE = new ArrayDeque<>();
	private static String lastMessage = "";
	private static long lastPushMs;

	/** Queue a toast unless notifications are disabled or the same message was just shown. */
	public static void push(String message) {
		push(message, Theme.accent());
	}

	public static void push(String message, int color) {
		ModuleManager manager = PrestigeCore.manager();
		if (manager != null) {
			Module m = manager.get("Notification Manager");
			if (m != null && !m.enabled) {
				return;
			}
		}
		long now = System.currentTimeMillis();
		if (message.equals(lastMessage) && now - lastPushMs < 800) {
			return;
		}
		lastMessage = message;
		lastPushMs = now;
		while (QUEUE.size() >= 6) {
			QUEUE.pollFirst();
		}
		QUEUE.addLast(new Note(message, now, color));
	}

	public static Deque<Note> notes() {
		return QUEUE;
	}

	public static void prune(long maxAgeMs) {
		long now = System.currentTimeMillis();
		while (!QUEUE.isEmpty() && now - QUEUE.peekFirst().createdMs() > maxAgeMs) {
			QUEUE.pollFirst();
		}
	}

	public static void clear() {
		QUEUE.clear();
	}
}
