package dev.arena.stasis;

import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.logging.Logger;

/** Everything about a player that a game changes, so /stasis end can put it back exactly. */
public final class PlayerSnapshot {
    final String name;
    final String world;
    final double x, y, z;
    final float yaw, pitch;
    final String inventory;   // base64 of ItemStack.serializeItemsAsBytes (storage, armor, offhand)
    final int level;
    final float exp;
    final int totalExperience;
    final double health;
    final double absorption;
    final int food;
    final float saturation, exhaustion;
    final int fireTicks, remainingAir;
    final float fallDistance;
    final GameMode gameMode;
    final boolean allowFlight, flying;
    final List<String> effects;

    private PlayerSnapshot(String name, String world, double x, double y, double z, float yaw, float pitch, String inventory,
                           int level, float exp, int totalExperience, double health, double absorption, int food,
                           float saturation, float exhaustion, int fireTicks, int remainingAir, float fallDistance,
                           GameMode gameMode, boolean allowFlight, boolean flying, List<String> effects) {
        this.name = name; this.world = world; this.x = x; this.y = y; this.z = z; this.yaw = yaw; this.pitch = pitch;
        this.inventory = inventory; this.level = level; this.exp = exp; this.totalExperience = totalExperience;
        this.health = health; this.absorption = absorption; this.food = food; this.saturation = saturation;
        this.exhaustion = exhaustion; this.fireTicks = fireTicks; this.remainingAir = remainingAir;
        this.fallDistance = fallDistance; this.gameMode = gameMode; this.allowFlight = allowFlight; this.flying = flying;
        this.effects = effects;
    }

    public static PlayerSnapshot capture(Player p) {
        Location l = p.getLocation();
        ItemStack[] contents = p.getInventory().getContents();
        String inv = Base64.getEncoder().encodeToString(ItemStack.serializeItemsAsBytes(contents));
        List<String> effects = new ArrayList<>();
        for (PotionEffect e : p.getActivePotionEffects()) effects.add(EffectCodec.encode(e));
        return new PlayerSnapshot(p.getName(), l.getWorld().getName(), l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch(), inv,
                p.getLevel(), p.getExp(), p.getTotalExperience(), p.getHealth(), p.getAbsorptionAmount(), p.getFoodLevel(),
                p.getSaturation(), p.getExhaustion(), p.getFireTicks(), p.getRemainingAir(), p.getFallDistance(),
                p.getGameMode(), p.getAllowFlight(), p.isFlying(), effects);
    }

    /** Where the player stood before the game; falls back to the main world spawn if that world is gone. */
    public Location location() {
        World w = Bukkit.getWorld(world);
        if (w == null) return Bukkit.getWorlds().get(0).getSpawnLocation();
        return new Location(w, x, y, z, yaw, pitch);
    }

    /** Restores inventory, stats, effects and game mode. Teleporting is done by the caller. */
    public void applyState(Player p, Logger log) {
        p.getInventory().clear();
        try {
            ItemStack[] items = ItemStack.deserializeItemsFromBytes(Base64.getDecoder().decode(inventory));
            ItemStack[] target = new ItemStack[p.getInventory().getSize()];
            System.arraycopy(items, 0, target, 0, Math.min(items.length, target.length));
            p.getInventory().setContents(target);
        } catch (RuntimeException ex) {
            log.severe("Could not restore inventory of " + name + ": " + ex);
        }
        for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
        for (String s : effects) {
            PotionEffect e = EffectCodec.decode(s);
            if (e != null) p.addPotionEffect(e);
        }
        p.setGameMode(gameMode);
        p.setAllowFlight(allowFlight || gameMode == GameMode.CREATIVE || gameMode == GameMode.SPECTATOR);
        if (p.getAllowFlight()) p.setFlying(flying || gameMode == GameMode.SPECTATOR);
        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
        double maxHealth = max == null ? 20.0 : max.getValue();
        p.setHealth(Math.max(0.5, Math.min(health, maxHealth)));
        p.setAbsorptionAmount(absorption);
        p.setFoodLevel(food);
        p.setSaturation(saturation);
        p.setExhaustion(exhaustion);
        p.setTotalExperience(totalExperience);
        p.setLevel(level);
        p.setExp(Math.max(0f, Math.min(exp, 0.9999f)));
        p.setFireTicks(fireTicks);
        p.setRemainingAir(remainingAir);
        p.setFallDistance(fallDistance);
    }

    public void save(ConfigurationSection s) {
        s.set("name", name); s.set("world", world);
        s.set("x", x); s.set("y", y); s.set("z", z); s.set("yaw", (double) yaw); s.set("pitch", (double) pitch);
        s.set("inventory", inventory); s.set("level", level); s.set("exp", (double) exp); s.set("total-experience", totalExperience);
        s.set("health", health); s.set("absorption", absorption); s.set("food", food);
        s.set("saturation", (double) saturation); s.set("exhaustion", (double) exhaustion);
        s.set("fire-ticks", fireTicks); s.set("air", remainingAir); s.set("fall-distance", (double) fallDistance);
        s.set("game-mode", gameMode.name()); s.set("allow-flight", allowFlight); s.set("flying", flying);
        s.set("effects", effects);
    }

    public static PlayerSnapshot load(ConfigurationSection s) {
        GameMode mode;
        try { mode = GameMode.valueOf(s.getString("game-mode", "SURVIVAL")); } catch (IllegalArgumentException e) { mode = GameMode.SURVIVAL; }
        return new PlayerSnapshot(s.getString("name", "?"), s.getString("world", ""),
                s.getDouble("x"), s.getDouble("y"), s.getDouble("z"), (float) s.getDouble("yaw"), (float) s.getDouble("pitch"),
                s.getString("inventory", ""), s.getInt("level"), (float) s.getDouble("exp"), s.getInt("total-experience"),
                s.getDouble("health", 20), s.getDouble("absorption"), s.getInt("food", 20), (float) s.getDouble("saturation", 5),
                (float) s.getDouble("exhaustion"), s.getInt("fire-ticks"), s.getInt("air", 300), (float) s.getDouble("fall-distance"),
                mode, s.getBoolean("allow-flight"), s.getBoolean("flying"), s.getStringList("effects"));
    }

    /** Potion effects as text: {@code namespace:key;duration;amplifier;ambient;particles;icon}. */
    static final class EffectCodec {
        private EffectCodec() {}

        static String encode(PotionEffect e) {
            return e.getType().getKey() + ";" + e.getDuration() + ";" + e.getAmplifier() + ";" + e.isAmbient() + ";" + e.hasParticles() + ";" + e.hasIcon();
        }

        static PotionEffect decode(String s) {
            String[] p = s.split(";");
            if (p.length != 6) return null;
            NamespacedKey key = NamespacedKey.fromString(p[0]);
            if (key == null) return null;
            PotionEffectType type = RegistryAccess.registryAccess().getRegistry(RegistryKey.MOB_EFFECT).get(key);
            if (type == null) return null;
            try {
                return new PotionEffect(type, Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                        Boolean.parseBoolean(p[3]), Boolean.parseBoolean(p[4]), Boolean.parseBoolean(p[5]));
            } catch (NumberFormatException ex) {
                return null;
            }
        }
    }
}
