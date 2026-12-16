package net.cheatwatch.mixin;

import net.cheatwatch.CheatWatch;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.network.packet.s2c.play.EntityDamageS2CPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPlayNetworkHandler.class)
public abstract class ClientPlayNetworkHandlerMixin {

    // Fires when the server tells us someone/something damaged an entity (we filter for ourselves).
    @Inject(method = "onEntityDamage", at = @At("TAIL"))
    private void cheatwatch$damage(EntityDamageS2CPacket packet, CallbackInfo ci) {
        CheatWatch.onDamage(packet);
    }

    // Backup route for catching "/cheats ..." so it is never sent to the server.
    @Inject(method = "sendChatCommand", at = @At("HEAD"), cancellable = true, require = 0)
    private void cheatwatch$command(String command, CallbackInfo ci) {
        if (CheatWatch.handle(command)) ci.cancel();
    }
}
