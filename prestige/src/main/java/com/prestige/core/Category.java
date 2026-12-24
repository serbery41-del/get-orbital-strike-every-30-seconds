package com.prestige.core;

/** The seven module categories, in the exact order required by the Prestige specification. */
public enum Category {
	COMBAT("Combat"),
	MOVEMENT("Movement"),
	VISUALS("Visuals"),
	INVENTORY("Inventory"),
	UTILITY("Utility"),
	WORLD("World"),
	ADVANCED("Advanced"),
	COMBAT_TESTING("Combat Testing"),
	MOVEMENT_TESTING("Movement Testing"),
	PACKET_DIAGNOSTICS("Packet Diagnostics"),
	INVENTORY_TESTING("Inventory Testing"),
	GRIM_ANALYSIS("Grim Analysis");

	public final String label;

	Category(String label) {
		this.label = label;
	}
}
