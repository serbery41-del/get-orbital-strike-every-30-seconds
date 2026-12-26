package com.apexpvp.match;

import java.util.List;
import java.util.UUID;
import org.bukkit.inventory.ItemStack;

/** Final inventory of a participant, shown by /inv and the match-end "View Inventories" button. */
public record InventorySnapshot(UUID owner, String ownerName, long matchId, String kitName, ItemStack[] contents, double health, int food,
                                List<String> effects, Participant stats, long createdAt) {}
