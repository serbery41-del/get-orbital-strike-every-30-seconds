package dev.silenttweaks;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * SilentTweaks — server-side lag optimization for 1.21.11.
 * Entity clearing, activation ranges, soft caps and an adaptive MSPT governor.
 * Sends zero chat messages; driven entirely by config/silenttweaks.json.
 */
public final class SilentTweaks implements ModInitializer {
    public static final String MOD_ID = "silenttweaks";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static Config CONFIG;

    /** Set by the MSPT governor in {@link Sweeper} while the server is above the MSPT threshold. */
    public static volatile boolean governorActive = false;
    public static volatile double msptEma = 0.0;

    @Override
    public void onInitialize() {
        CONFIG = Config.load();
        Sweeper.register();
        LOGGER.info("SilentTweaks loaded (silent mode: no chat output)");
    }
}
