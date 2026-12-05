package myau.module.modules;

import myau.event.EventTarget;
import myau.event.types.EventType;
import myau.events.LoadWorldEvent;
import myau.events.TickEvent;
import myau.module.Module;
import myau.property.properties.BooleanProperty;
import myau.property.properties.FloatProperty;
import myau.property.properties.IntProperty;
import myau.property.properties.ModeProperty;
import net.minecraft.util.BlockPos;

import java.util.Arrays;

/**
 * Newly loaded terrain glides into place instead of popping in. {@code MixinChunkRenderContainer}
 * asks {@link #offset} right after the game has moved the matrix to a chunk section, and the
 * section is drawn that much lower (or higher) until its animation is over.
 *
 * <p>The animation belongs to the chunk column, not to the section or to the renderer object (the
 * game reuses those for other positions as you move): a column starts animating the first time any
 * of its sections is drawn, and only once while it stays loaded. Rebuilding a section after a block
 * changes, or a section appearing later in a column that is already shown, never replays it. A
 * column that unloads is forgotten, so it rises again when it comes back.
 */
public class ChunkAnimator extends Module {
    private static ChunkAnimator instance;

    public final ModeProperty mode = new ModeProperty("mode", 0, new String[]{"BELOW", "ABOVE"});
    public final FloatProperty duration = new FloatProperty("duration", 1.0F, 0.4F, 2.0F);
    public final IntProperty distance = new IntProperty("distance", 24, 4, 64);
    public final ModeProperty easing = new ModeProperty("easing", 0, new String[]{"OUT_CUBIC", "OUT_BACK"});
    public final BooleanProperty skipNear = new BooleanProperty("skip-near", true);

    /** First-drawn time of each column (nanoseconds), keyed by its packed chunk coordinates. */
    private final LongLongMap started = new LongLongMap();
    private int ticks;

    public ChunkAnimator() {
        super("ChunkAnimator", false);
        instance = this;
    }

    /**
     * How far to move the chunk section at {@code position} along Y this frame, in blocks; 0 when it
     * is done or the module is off. Render thread only.
     */
    public static float offset(BlockPos position) {
        ChunkAnimator self = instance;
        if (self == null || !self.isEnabled() || position == null || mc.thePlayer == null) return 0.0F;
        int chunkX = position.getX() >> 4, chunkZ = position.getZ() >> 4;
        long key = (long) chunkX << 32 | (chunkZ & 0xFFFFFFFFL);
        long now = System.nanoTime();
        long start = self.started.get(key, Long.MIN_VALUE);
        if (start == Long.MIN_VALUE) {
            start = now;
            // The ground under your feet should never move, e.g. when you join or respawn.
            if (self.skipNear.getValue()) {
                int px = (int) Math.floor(mc.thePlayer.posX) >> 4, pz = (int) Math.floor(mc.thePlayer.posZ) >> 4;
                if (Math.abs(chunkX - px) <= 1 && Math.abs(chunkZ - pz) <= 1) start = 0L;
            }
            self.started.put(key, start);
        }
        if (start == 0L) return 0.0F;
        float t = (now - start) / (self.duration.getValue() * 1.0E9F);
        if (t >= 1.0F) return 0.0F;
        float eased = self.easing.getValue() == 1 ? outBack(t) : outCubic(t);
        float travel = (1.0F - eased) * self.distance.getValue();
        return self.mode.getValue() == 1 ? travel : -travel;
    }

    private static float outCubic(float t) {
        float u = 1.0F - t;
        return 1.0F - u * u * u;
    }

    private static float outBack(float t) {
        float c1 = 1.20158F, c3 = c1 + 1.0F, u = t - 1.0F;
        return 1.0F + c3 * u * u * u + c1 * u * u;
    }

    @EventTarget
    public void onTick(TickEvent event) {
        if (!this.isEnabled() || event.getType() != EventType.POST || mc.theWorld == null) return;
        if (++this.ticks % 40 != 0 || this.started.size() == 0) return;
        // Forget unloaded columns so they rise again when they return.
        this.started.retain(key -> {
            int chunkX = (int) (key >> 32), chunkZ = (int) key;
            return !mc.theWorld.getChunkFromChunkCoords(chunkX, chunkZ).isEmpty();
        });
    }

    @EventTarget
    public void onLoadWorld(LoadWorldEvent event) {
        this.started.clear();
    }

    @Override
    public void onEnabled() {
        // Everything already on screen counts as shown; only what loads from now on animates.
        this.started.clear();
        this.markLoadedShown();
    }

    @Override
    public void onDisabled() {
        this.started.clear();
    }

    private void markLoadedShown() {
        if (mc.theWorld == null || mc.thePlayer == null) return;
        int px = (int) Math.floor(mc.thePlayer.posX) >> 4, pz = (int) Math.floor(mc.thePlayer.posZ) >> 4;
        int radius = Math.max(mc.gameSettings.renderDistanceChunks, 2) + 1;
        for (int x = px - radius; x <= px + radius; x++) {
            for (int z = pz - radius; z <= pz + radius; z++) {
                if (!mc.theWorld.getChunkFromChunkCoords(x, z).isEmpty()) {
                    this.started.put((long) x << 32 | (z & 0xFFFFFFFFL), 0L);
                }
            }
        }
    }

    /** Open-addressing long to long map; no boxing on the per-section lookup. Render/client thread only. */
    private static final class LongLongMap {
        private static final long FREE = Long.MIN_VALUE + 1;
        private long[] keys = new long[1024];
        private long[] values = new long[1024];
        private int size;

        LongLongMap() {
            Arrays.fill(this.keys, FREE);
        }

        int size() {
            return this.size;
        }

        private static int mix(long key) {
            long h = key * 0x9E3779B97F4A7C15L;
            return (int) (h ^ h >>> 32);
        }

        long get(long key, long missing) {
            int mask = this.keys.length - 1;
            for (int i = mix(key) & mask; ; i = i + 1 & mask) {
                long k = this.keys[i];
                if (k == key) return this.values[i];
                if (k == FREE) return missing;
            }
        }

        void put(long key, long value) {
            if ((this.size + 1) * 2 > this.keys.length) this.rehash(this.keys.length * 2);
            int mask = this.keys.length - 1;
            for (int i = mix(key) & mask; ; i = i + 1 & mask) {
                long k = this.keys[i];
                if (k == key) {
                    this.values[i] = value;
                    return;
                }
                if (k == FREE) {
                    this.keys[i] = key;
                    this.values[i] = value;
                    this.size++;
                    return;
                }
            }
        }

        void clear() {
            if (this.keys.length > 1024) {
                this.keys = new long[1024];
                this.values = new long[1024];
            }
            Arrays.fill(this.keys, FREE);
            this.size = 0;
        }

        interface KeyFilter {
            boolean keep(long key);
        }

        /** Keeps only the entries the filter accepts (rebuilds the table). */
        void retain(KeyFilter filter) {
            long[] oldKeys = this.keys, oldValues = this.values;
            this.keys = new long[oldKeys.length];
            this.values = new long[oldKeys.length];
            Arrays.fill(this.keys, FREE);
            this.size = 0;
            for (int i = 0; i < oldKeys.length; i++) {
                if (oldKeys[i] != FREE && filter.keep(oldKeys[i])) this.put(oldKeys[i], oldValues[i]);
            }
        }

        private void rehash(int capacity) {
            long[] oldKeys = this.keys, oldValues = this.values;
            this.keys = new long[capacity];
            this.values = new long[capacity];
            Arrays.fill(this.keys, FREE);
            this.size = 0;
            for (int i = 0; i < oldKeys.length; i++) {
                if (oldKeys[i] != FREE) this.put(oldKeys[i], oldValues[i]);
            }
        }
    }
}
