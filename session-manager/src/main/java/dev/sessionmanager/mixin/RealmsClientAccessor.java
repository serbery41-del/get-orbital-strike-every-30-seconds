package dev.sessionmanager.mixin;

import com.mojang.realmsclient.client.RealmsClient;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(RealmsClient.class)
public interface RealmsClientAccessor {
    @Invoker("<init>")
    static RealmsClient sessionmanager$create(String sessionId, String username, Minecraft minecraft) {
        throw new AssertionError("Mixin not applied");
    }
    @Accessor("realmsClientInstance")
    static void sessionmanager$setInstance(RealmsClient client) {
        throw new AssertionError("Mixin not applied");
    }
}
