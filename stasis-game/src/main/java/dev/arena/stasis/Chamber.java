package dev.arena.stasis;

import org.bukkit.Location;
import org.bukkit.World;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** One player's stasis chamber placed somewhere in the arena. */
public final class Chamber {
    final UUID owner;
    final String ownerName;
    final Pos base;
    UUID pearlDisplay;
    UUID label;
    boolean used;

    Chamber(UUID owner, String ownerName, Pos base) {
        this.owner = owner;
        this.ownerName = ownerName;
        this.base = base;
    }

    Pos button() {
        return base.offset(ChamberLayout.BUTTON_DX, ChamberLayout.BUTTON_DY, ChamberLayout.BUTTON_DZ);
    }

    Pos trapdoor() {
        return base.offset(0, ChamberLayout.TRAPDOOR_DY, 0);
    }

    /** Feet position in front of the button, facing the chamber (north). */
    Location arrival(World world) {
        return new Location(world, base.x() + ChamberLayout.ARRIVAL_DX + 0.5, base.y() + ChamberLayout.ARRIVAL_DY,
                base.z() + ChamberLayout.ARRIVAL_DZ + 0.5, 180f, 0f);
    }

    /** Every block that belongs to the chamber structure (the cleared air spaces are not protected). */
    Set<Pos> structure() {
        Set<Pos> out = new HashSet<>();
        for (ChamberLayout.Placement p : ChamberLayout.placements())
            if (p.part() != ChamberLayout.Part.CLEAR) out.add(base.offset(p.dx(), p.dy(), p.dz()));
        return out;
    }
}
