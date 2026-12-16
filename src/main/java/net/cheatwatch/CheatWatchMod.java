package net.cheatwatch;

import net.fabricmc.api.ClientModInitializer;

public class CheatWatchMod implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        CheatWatchConfig.load();
        CheatWatch.LOG.info("CheatWatch loaded. Use /cheats <player> or /cheats for the menu.");
    }
}
