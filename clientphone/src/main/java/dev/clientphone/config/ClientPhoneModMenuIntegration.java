package dev.clientphone.config;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/**
 * Optional Mod Menu integration registered under {@code "modmenu"} in {@code fabric.mod.json}.
 */
public final class ClientPhoneModMenuIntegration implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return PhoneModConfigScreen::new;
    }
}
