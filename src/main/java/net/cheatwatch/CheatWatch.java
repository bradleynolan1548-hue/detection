package net.cheatwatch;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.AbstractClientPlayerEntity;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.s2c.play.EntityDamageS2CPacket;
import net.minecraft.registry.Registries;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * Client-side only. Everything is worked out from what the server already sends us about
 * players near us. Nothing is sent to the server, nothing is saved to disk, nothing pops up,
 * no sounds. The ONLY output is what you get when you type /cheats <player>.
 *
 * Fight data lives in memory only and is wiped every time you join a server.
 *
 * Built to MISS cheaters rather than accuse legit players: every check needs several samples,
 * reach always uses the most favourable distance for the accused player, and the strongest
 * tag (CHEATING) needs blatant, repeated evidence.
 */
public final class CheatWatch {
    public static final Logger LOG = LoggerFactory.getLogger("cheatwatch");

    // ---- data ----
    enum Level { MAYBE, HIGHLY_LIKELY, CHEATING }

    record Snap(Vec3d eye, float yaw, float pitch) {}
    /** reachValid = both pings were low enough to trust the distance; spear = they held/just held a spear. */
    record Hit(int tick, double reach, boolean reachValid, boolean spear, double aimErr, boolean moving) {}
    record Finding(String key, Level level, String text) {}

    static final class Track {
        final UUID id;
        String name = "?";
        int ping = 0;
        int lastSeenTick = 0;
        final ArrayDeque<Snap> snaps = new ArrayDeque<>();
        boolean holdingSpear = false;
        int lastSpearTick = -1000;
        final ArrayList<Hit> hits = new ArrayList<>();
        final ArrayDeque<Integer> hitTicks = new ArrayDeque<>();      // ticks when this player damaged us
        final ArrayDeque<Integer> pendingSwings = new ArrayDeque<>();
        final ArrayDeque<Boolean> swingResults = new ArrayDeque<>();  // true = swing landed

        // session counters (shown in the report)
        int totalHits = 0;
        int reachFlags = 0;       // trusted non-spear hits at/above the reach threshold
        int validHits = 0;        // trusted non-spear hits
        int farHits = 0;          // trusted non-spear hits at 2.9+ blocks
        int lockHits = 0;         // hits with crosshair <1 degree from centre of you
        int swings = 0, landed = 0;
        int reachSkipped = 0;     // hits not used for reach because of ping

        Track(UUID id) { this.id = id; }
    }

    private static final int MAX_TRACKS = 120;
    private static final int REACH_WINDOW_TICKS = 6000; // 5 minutes

    private static final Map<UUID, Track> tracks = new HashMap<>();
    private static final ArrayDeque<Box> myBoxes = new ArrayDeque<>();
    private static ClientWorld lastWorld = null;
    private static ClientPlayNetworkHandler lastHandler = null;
    private static Vec3d prevCenter = null;
    private static boolean myMoving = false;
    private static int tick = 0;
    private static volatile boolean openMenu = false;

    private CheatWatch() {}

    /** Forget everything (also what happens on every server join). */
    public static void reset() {
        tracks.clear();
        softReset();
        tick = 0;
    }

    private static void softReset() {
        myBoxes.clear();
        prevCenter = null;
        for (Track t : tracks.values()) {
            t.snaps.clear();
            t.pendingSwings.clear();
        }
    }

    // ---- per tick ----
    public static void tick(MinecraftClient mc) {
        if (openMenu) {
            openMenu = false;
            mc.setScreen(new CheatsScreen(null));
        }

        // new connection (or disconnect) = brand new data
        ClientPlayNetworkHandler handler = mc.getNetworkHandler();
        if (handler != lastHandler) {
            reset();
            lastHandler = handler;
            lastWorld = null;
        }

        ClientWorld w = mc.world;
        ClientPlayerEntity me = mc.player;
        if (w == null || me == null || handler == null) {
            lastWorld = null;
            return;
        }
        if (w != lastWorld) { // e.g. dimension change: positions restart, but fight data is kept
            softReset();
            lastWorld = w;
        }
        tick++;

        Box myBox = me.getBoundingBox();
        Vec3d c = myBox.getCenter();
        if (prevCenter != null) {
            double dx = c.x - prevCenter.x, dz = c.z - prevCenter.z;
            myMoving = Math.sqrt(dx * dx + dz * dz) > 0.08;
        }
        prevCenter = c;
        myBoxes.addFirst(myBox);
        while (myBoxes.size() > 6) myBoxes.removeLast();

        Set<UUID> present = new HashSet<>();
        for (AbstractClientPlayerEntity p : w.getPlayers()) {
            if (p == me) continue;
            present.add(p.getUuid());
            Track t = tracks.computeIfAbsent(p.getUuid(), Track::new);
            t.name = p.getName().getString();
            t.lastSeenTick = tick;
            PlayerListEntry e = handler.getPlayerListEntry(p.getUuid());
            t.ping = e == null ? 0 : e.getLatency();

            Snap s = new Snap(new Vec3d(p.getX(), p.getEyeY(), p.getZ()), p.getHeadYaw(), p.getPitch());
            t.snaps.addFirst(s);
            while (t.snaps.size() > 6) t.snaps.removeLast();

            boolean spear = isSpear(p.getMainHandStack());
            t.holdingSpear = spear;
            if (spear) t.lastSpearTick = tick;

            // a fresh swing animation started this tick (aim lock / never-miss data is used for ALL pings)
            if (p.handSwinging && p.handSwingTicks == 0) {
                onSwing(t, me, s);
            }
        }

        for (Track t : tracks.values()) {
            // resolve swings that are old enough to know whether they damaged us
            while (!t.pendingSwings.isEmpty() && tick - t.pendingSwings.peekFirst() >= 4) {
                int st = t.pendingSwings.pollFirst();
                boolean landed = false;
                for (int ht : t.hitTicks) {
                    if (Math.abs(ht - st) <= 3) { landed = true; break; }
                }
                t.swings++;
                if (landed) t.landed++;
                t.swingResults.addLast(landed);
                while (t.swingResults.size() > 60) t.swingResults.pollFirst();
            }
            while (t.hitTicks.size() > 12) t.hitTicks.pollFirst();

            if (!present.contains(t.id)) { // out of range: stale positions are useless, keep the stats
                t.snaps.clear();
                t.holdingSpear = false;
            }
        }

        // keep memory small
        while (tracks.size() > MAX_TRACKS) {
            Track oldest = null;
            for (Track t : tracks.values()) {
                if (present.contains(t.id)) continue;
                if (oldest == null || t.lastSeenTick < oldest.lastSeenTick) oldest = t;
            }
            if (oldest == null) break;
            tracks.remove(oldest.id);
        }
    }

    private static boolean myPingOk(MinecraftClient mc) {
        if (mc.getNetworkHandler() == null || mc.player == null) return false;
        PlayerListEntry e = mc.getNetworkHandler().getPlayerListEntry(mc.player.getUuid());
        if (e == null) return true; // singleplayer etc: no lag to worry about
        return e.getLatency() <= CheatWatchConfig.maxMyPing;
    }

    /** Ping 0 means "unknown" in the tab list, so it is never trusted for distance checks. */
    private static boolean targetPingOk(Track t) {
        return t.ping > 0 && t.ping <= CheatWatchConfig.maxTargetPing;
    }

    private static boolean isSpear(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        return Registries.ITEM.getId(stack.getItem()).getPath().endsWith("_spear");
    }

    private static Vec3d look(float yawDeg, float pitchDeg) {
        double yaw = Math.toRadians(yawDeg), pitch = Math.toRadians(pitchDeg);
        double cp = Math.cos(pitch);
        return new Vec3d(-Math.sin(yaw) * cp, -Math.sin(pitch), Math.cos(yaw) * cp);
    }

    private static double distToBox(Vec3d p, Box b) {
        double dx = Math.max(Math.max(b.minX - p.x, 0), p.x - b.maxX);
        double dy = Math.max(Math.max(b.minY - p.y, 0), p.y - b.maxY);
        double dz = Math.max(Math.max(b.minZ - p.z, 0), p.z - b.maxZ);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static double angleBetween(Vec3d a, Vec3d b) {
        double la = a.length(), lb = b.length();
        if (la < 1e-6 || lb < 1e-6) return 180;
        double d = a.dotProduct(b) / (la * lb);
        d = Math.max(-1, Math.min(1, d));
        return Math.toDegrees(Math.acos(d));
    }

    /** Smallest plausible reach: best case over the last few ticks of both players' positions. */
    private static double conservativeReach(Snap now, Track t, Box myNow) {
        List<Snap> a = new ArrayList<>();
        a.add(now);
        int i = 0;
        for (Snap s : t.snaps) { if (i++ >= 3) break; a.add(s); }
        List<Box> b = new ArrayList<>();
        b.add(myNow);
        i = 0;
        for (Box x : myBoxes) { if (i++ >= 3) break; b.add(x); }
        double best = Double.MAX_VALUE;
        for (Snap s : a) for (Box x : b) best = Math.min(best, distToBox(s.eye(), x));
        return best;
    }

    // ---- swings (for the "never misses" check) ----
    private static void onSwing(Track t, ClientPlayerEntity me, Snap s) {
        if (!CheatWatchConfig.zeroMiss) return;
        if (me.hurtTime > 0 || me.isBlocking()) return; // we couldn't be hit anyway
        Box box = me.getBoundingBox();
        Vec3d end = s.eye().add(look(s.yaw(), s.pitch()).multiply(3.6));
        boolean facing = box.expand(0.3).raycast(s.eye(), end).isPresent();
        if (facing && distToBox(s.eye(), box) <= 3.4) {
            t.pendingSwings.addLast(tick);
        }
    }

    // ---- being hit ----
    public static void onDamage(EntityDamageS2CPacket pkt) {
        MinecraftClient mc = MinecraftClient.getInstance();
        ClientPlayerEntity me = mc.player;
        if (mc.world == null || me == null) return;
        if (pkt.entityId() != me.getId()) return;
        int cause = pkt.sourceCauseId();
        // melee: direct source == the attacker itself (ids are sent +1, 0 = none). arrows, fire etc. are ignored
        if (cause <= 0 || cause != pkt.sourceDirectId()) return;
        Entity e = mc.world.getEntityById(cause - 1);
        if (!(e instanceof PlayerEntity p) || p == me) return;

        Track t = tracks.get(p.getUuid());
        if (t == null) return;
        t.hitTicks.addLast(tick);

        Snap now = new Snap(new Vec3d(p.getX(), p.getEyeY(), p.getZ()), p.getHeadYaw(), p.getPitch());
        Box myNow = me.getBoundingBox();
        double reach = conservativeReach(now, t, myNow);
        if (reach > 6.0) return; // attribution probably wrong, ignore

        // spears reach ~5 blocks in vanilla, so anyone holding (or just holding) one is never judged on distance
        boolean spear = isSpear(p.getMainHandStack()) || tick - t.lastSpearTick <= 10;
        boolean reachValid = myPingOk(mc) && targetPingOk(t);
        if (!reachValid) t.reachSkipped++;

        // aim error: smallest angle between where they look and my body centre / head, over the last few ticks
        double aimErr = 180;
        List<Snap> snaps = new ArrayList<>();
        snaps.add(now);
        int i = 0;
        for (Snap s : t.snaps) { if (i++ >= 2) break; snaps.add(s); }
        List<Box> boxes = new ArrayList<>();
        boxes.add(myNow);
        i = 0;
        for (Box b : myBoxes) { if (i++ >= 2) break; boxes.add(b); }
        for (Snap s : snaps) {
            Vec3d lk = look(s.yaw(), s.pitch());
            for (Box b : boxes) {
                Vec3d centre = b.getCenter();
                Vec3d head = new Vec3d(centre.x, b.maxY - 0.25, centre.z);
                aimErr = Math.min(aimErr, angleBetween(lk, centre.subtract(s.eye())));
                aimErr = Math.min(aimErr, angleBetween(lk, head.subtract(s.eye())));
            }
        }

        t.hits.add(new Hit(tick, reach, reachValid, spear, aimErr, myMoving));
        while (t.hits.size() > 80) t.hits.remove(0);

        t.totalHits++;
        if (aimErr < 1.0) t.lockHits++;
        if (reachValid && !spear) {
            t.validHits++;
            if (reach >= 2.9) t.farHits++;
            if (reach >= CheatWatchConfig.reachThreshold) t.reachFlags++;
        }
    }

    // ---- the checks ----
    private static Level maxLevel(Level a, Level b) {
        if (a == null) return b;
        if (b == null) return a;
        return a.ordinal() >= b.ordinal() ? a : b;
    }

    private static Level levelOf(int idx) {
        return idx == 3 ? Level.CHEATING : idx == 2 ? Level.HIGHLY_LIKELY : Level.MAYBE;
    }

    static List<Finding> evaluate(Track t) {
        List<Finding> out = new ArrayList<>();
        double thr = CheatWatchConfig.reachThreshold;

        // 1) reach: trusted-ping, non-spear hits from thr+ blocks in the last 5 minutes
        if (CheatWatchConfig.reach) {
            int n = 0;
            double max = 0;
            for (Hit h : t.hits) {
                if (tick - h.tick() <= REACH_WINDOW_TICKS && h.reachValid() && !h.spear() && h.reach() >= thr) {
                    n++;
                    max = Math.max(max, h.reach());
                }
            }
            Level lv = null;
            if (n >= 3) lv = Level.MAYBE;
            if (n >= 5) lv = Level.HIGHLY_LIKELY;
            if (n >= 8 || (n >= 3 && max >= 3.6)) lv = Level.CHEATING;
            if (lv != null) {
                out.add(new Finding("reach", lv, String.format(
                        "Reach: hit you %d times from %.1f+ blocks (longest %.2f) in the last 5 min", n, thr, max)));
            }
        }

        // 2) hitting from the very edge of reach almost every time (triggerbot / reach style), no spear
        if (CheatWatchConfig.maxRange) {
            List<Hit> ns = new ArrayList<>();
            for (Hit h : t.hits) if (h.reachValid() && !h.spear()) ns.add(h);
            Level lv = null;
            int bestFar = 0, bestWin = 0;
            int[][] wins = {{8, 6, 1}, {12, 11, 2}, {16, 15, 3}}; // window, needed far hits, level index
            for (int[] w : wins) {
                if (ns.size() < w[0]) continue;
                int far = 0;
                for (Hit h : ns.subList(ns.size() - w[0], ns.size())) if (h.reach() >= 2.9) far++;
                if (far >= w[1]) { lv = maxLevel(lv, levelOf(w[2])); bestFar = far; bestWin = w[0]; }
            }
            if (lv != null) {
                out.add(new Finding("range", lv, String.format(
                        "Max-range hits: %d of their last %d hits were from ~3 blocks (no spear)", bestFar, bestWin)));
            }
        }

        // 3) aim lock: crosshair dead on you while you move (counted for every ping)
        if (CheatWatchConfig.aim) {
            Level lv = null;
            int bestLock = 0, bestWin = 0;
            int[][] wins = {{8, 7, 5, 1}, {12, 11, 7, 2}, {16, 15, 10, 3}}; // window, locked, moving, level
            for (int[] w : wins) {
                if (t.hits.size() < w[0]) continue;
                int locked = 0, moving = 0;
                for (Hit h : t.hits.subList(t.hits.size() - w[0], t.hits.size())) {
                    if (h.aimErr() < 1.0) locked++;
                    if (h.moving()) moving++;
                }
                if (locked >= w[1] && moving >= w[2]) { lv = maxLevel(lv, levelOf(w[3])); bestLock = locked; bestWin = w[0]; }
            }
            if (lv != null) {
                out.add(new Finding("aim", lv, String.format(
                        "Aim lock: crosshair almost dead-centre on you on %d of their last %d hits while you were moving",
                        bestLock, bestWin)));
            }
        }

        // 4) never misses: streak of swings at you that all landed (counted for every ping)
        if (CheatWatchConfig.zeroMiss) {
            int streak = 0;
            Iterator<Boolean> it = t.swingResults.descendingIterator();
            while (it.hasNext() && it.next()) streak++;
            Level lv = null;
            if (streak >= 30) lv = Level.MAYBE;
            if (streak >= 45) lv = Level.HIGHLY_LIKELY;
            if (streak >= 60) lv = Level.CHEATING;
            if (lv != null) {
                out.add(new Finding("nomiss", lv, String.format(
                        "Never misses: last %d swings at you all landed", streak)));
            }
        }
        return out;
    }

    static Level topLevel(List<Finding> f) {
        Level top = null;
        for (Finding x : f) top = maxLevel(top, x.level());
        return top;
    }

    static String levelLabel(Level l) {
        return switch (l) {
            case MAYBE -> "MAYBE CHEATING";
            case HIGHLY_LIKELY -> "HIGHLY LIKELY CHEATING";
            case CHEATING -> "CHEATING";
        };
    }

    static Formatting levelColor(Level l) {
        return switch (l) {
            case MAYBE -> Formatting.YELLOW;
            case HIGHLY_LIKELY -> Formatting.GOLD;
            case CHEATING -> Formatting.RED;
        };
    }

    // ---- chat command ----
    private static void msg(Text t) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null) {
            mc.player.sendMessage(Text.literal("[CheatWatch] ").formatted(Formatting.GOLD).append(t), false);
        }
    }

    /** @return true if this was a /cheats command (so it must not be sent to the server) */
    public static boolean handle(String body) {
        if (body == null) return false;
        String[] parts = body.trim().split("\\s+");
        if (parts.length == 0 || !parts[0].equalsIgnoreCase("cheats")) return false;

        if (parts.length == 1) {
            openMenu = true;
            return true;
        }
        Track t = findTrack(parts[1]);
        if (t == null) {
            msg(Text.literal("No data on '" + parts[1] + "' - they need to have been near you this session.")
                    .formatted(Formatting.YELLOW));
            return true;
        }
        report(t);
        return true;
    }

    private static Track findTrack(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        Track prefix = null;
        int prefixCount = 0;
        for (Track t : tracks.values()) {
            if (t.name.equalsIgnoreCase(name)) return t;
            if (t.name.toLowerCase(Locale.ROOT).startsWith(lower)) { prefix = t; prefixCount++; }
        }
        return prefixCount == 1 ? prefix : null;
    }

    private static void report(Track t) {
        List<Finding> f = evaluate(t);
        String pingText = t.ping > 0 ? t.ping + "ms" : "ping unknown";
        msg(Text.literal(t.name + " (" + pingText + ")").formatted(Formatting.WHITE));

        Level top = topLevel(f);
        if (top != null) {
            msg(Text.literal(levelLabel(top)).formatted(levelColor(top), Formatting.BOLD));
            for (Finding x : f) {
                msg(Text.literal(" - [" + levelLabel(x.level()) + "] " + x.text()).formatted(levelColor(x.level())));
            }
        } else if (t.totalHits < 3 && t.swings < 5) {
            msg(Text.literal("Not enough data yet - fight them a bit more.").formatted(Formatting.YELLOW));
        } else {
            msg(Text.literal("Nothing blatant found. That is not proof they're legit.").formatted(Formatting.GREEN));
        }

        msg(Text.literal(String.format(
                "Counts: reach %.1f+ hits %d | ~3-block hits %d/%d | aim locks %d/%d | swings landed %d/%d",
                CheatWatchConfig.reachThreshold, t.reachFlags, t.farHits, t.validHits,
                t.lockHits, t.totalHits, t.landed, t.swings)).formatted(Formatting.GRAY));
        if (t.reachSkipped > 0) {
            msg(Text.literal(t.reachSkipped + " hit(s) not used for reach checks because of ping (limit "
                    + CheatWatchConfig.maxTargetPing + "ms).").formatted(Formatting.DARK_GRAY));
        }
    }

    /** For the menu screen (only shown when you open the menu yourself). */
    static List<Text> flaggedLines() {
        List<Text> lines = new ArrayList<>();
        for (Track t : tracks.values()) {
            List<Finding> f = evaluate(t);
            Level top = topLevel(f);
            if (top == null) continue;
            StringBuilder sb = new StringBuilder(t.name).append(": ").append(levelLabel(top)).append(" (");
            for (int i = 0; i < f.size(); i++) {
                if (i > 0) sb.append(", ");
                sb.append(f.get(i).key());
            }
            sb.append(")");
            MutableText line = Text.literal(sb.toString()).formatted(levelColor(top));
            lines.add(line);
        }
        return lines;
    }
}
