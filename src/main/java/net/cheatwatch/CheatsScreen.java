package net.cheatwatch;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

public class CheatsScreen extends Screen {
    private final Screen parent;
    private List<Text> flagged = List.of();
    private int listY = 0;

    private static final int[] TARGET_PINGS = {40, 50, 60, 80, 100};
    private static final int[] MY_PINGS = {100, 150, 200, 300};
    private static final double[] REACH = {3.1, 3.2, 3.3, 3.4, 3.5};

    public CheatsScreen(Screen parent) {
        super(Text.literal("CheatWatch"));
        this.parent = parent;
    }

    private static Text onOff(String label, boolean on) {
        return Text.literal(label + ": ").append(on
                ? Text.literal("ON").formatted(Formatting.GREEN)
                : Text.literal("OFF").formatted(Formatting.RED));
    }

    private void toggle(int x, int y, String label, BooleanSupplier get, Consumer<Boolean> set) {
        addDrawableChild(ButtonWidget.builder(onOff(label, get.getAsBoolean()), b -> {
            set.accept(!get.getAsBoolean());
            b.setMessage(onOff(label, get.getAsBoolean()));
            CheatWatchConfig.save();
        }).dimensions(x, y, 150, 20).build());
    }

    private static int next(int[] opts, int cur) {
        for (int i = 0; i < opts.length; i++) if (opts[i] == cur) return opts[(i + 1) % opts.length];
        return opts[0];
    }

    private static double nextD(double[] opts, double cur) {
        for (int i = 0; i < opts.length; i++) if (Math.abs(opts[i] - cur) < 1e-6) return opts[(i + 1) % opts.length];
        return opts[0];
    }

    @Override
    protected void init() {
        int lx = width / 2 - 155, rx = width / 2 + 5, y = 40, step = 24;

        toggle(lx, y, "Reach", () -> CheatWatchConfig.reach, v -> CheatWatchConfig.reach = v);
        toggle(rx, y, "Max-range hits", () -> CheatWatchConfig.maxRange, v -> CheatWatchConfig.maxRange = v);
        y += step;
        toggle(lx, y, "Aim lock", () -> CheatWatchConfig.aim, v -> CheatWatchConfig.aim = v);
        toggle(rx, y, "Never misses", () -> CheatWatchConfig.zeroMiss, v -> CheatWatchConfig.zeroMiss = v);
        y += step;

        addDrawableChild(ButtonWidget.builder(Text.literal("Reach ping cap: " + CheatWatchConfig.maxTargetPing + "ms"), b -> {
            CheatWatchConfig.maxTargetPing = next(TARGET_PINGS, CheatWatchConfig.maxTargetPing);
            b.setMessage(Text.literal("Reach ping cap: " + CheatWatchConfig.maxTargetPing + "ms"));
            CheatWatchConfig.save();
        }).dimensions(lx, y, 150, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Reach flag at: " + CheatWatchConfig.reachThreshold), b -> {
            CheatWatchConfig.reachThreshold = nextD(REACH, CheatWatchConfig.reachThreshold);
            b.setMessage(Text.literal("Reach flag at: " + CheatWatchConfig.reachThreshold));
            CheatWatchConfig.save();
        }).dimensions(rx, y, 150, 20).build());
        y += step;

        addDrawableChild(ButtonWidget.builder(Text.literal("Your ping cap: " + CheatWatchConfig.maxMyPing + "ms"), b -> {
            CheatWatchConfig.maxMyPing = next(MY_PINGS, CheatWatchConfig.maxMyPing);
            b.setMessage(Text.literal("Your ping cap: " + CheatWatchConfig.maxMyPing + "ms"));
            CheatWatchConfig.save();
        }).dimensions(lx, y, 150, 20).build());
        addDrawableChild(ButtonWidget.builder(Text.literal("Clear recorded data"), b -> {
            CheatWatch.reset();
            flagged = CheatWatch.flaggedLines();
        }).dimensions(rx, y, 150, 20).build());
        y += step + 6;

        addDrawableChild(ButtonWidget.builder(Text.literal("Done"), b -> close())
                .dimensions(width / 2 - 75, y, 150, 20).build());
        listY = y + 20 + 16;

        flagged = CheatWatch.flaggedLines();
    }

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        super.render(ctx, mouseX, mouseY, delta);
        ctx.drawCenteredTextWithShadow(textRenderer, Text.literal("CheatWatch"), width / 2, 15, 0xFFFFFFFF);
        ctx.drawCenteredTextWithShadow(textRenderer,
                Text.literal("Type /cheats <player> in chat. Only you see the result."), width / 2, 27, 0xFFAAAAAA);

        int y = listY;
        ctx.drawCenteredTextWithShadow(textRenderer, Text.literal("Flagged this session:"), width / 2, y, 0xFFFFFFFF);
        y += 12;
        if (flagged.isEmpty()) {
            ctx.drawCenteredTextWithShadow(textRenderer, Text.literal("nobody"), width / 2, y, 0xFF55FF55);
        } else {
            for (Text t : flagged) {
                ctx.drawCenteredTextWithShadow(textRenderer, t, width / 2, y, 0xFFFFFFFF);
                y += 11;
            }
        }
    }

    @Override
    public void close() {
        if (client != null) client.setScreen(parent);
    }
}
