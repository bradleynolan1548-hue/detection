package net.cheatwatch.mixin;

import net.cheatwatch.CheatWatch;
import net.minecraft.client.gui.screen.ChatScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChatScreen.class)
public abstract class ChatScreenMixin {
    // Intercepts "/cheats ..." typed in chat so it stays client-side (the server never sees it).
    @Inject(method = "sendMessage", at = @At("HEAD"), cancellable = true)
    private void cheatwatch$send(String chatText, boolean addToHistory, CallbackInfo ci) {
        if (chatText != null && chatText.startsWith("/") && CheatWatch.handle(chatText.substring(1))) {
            ci.cancel();
        }
    }
}
