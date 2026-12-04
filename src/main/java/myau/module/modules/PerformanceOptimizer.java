package myau.module.modules;

import myau.event.EventTarget;
import myau.event.types.EventType;
import myau.events.LoadWorldEvent;
import myau.events.Render3DEvent;
import myau.events.TickEvent;
import myau.module.Module;
import myau.property.properties.BooleanProperty;
import myau.property.properties.IntProperty;
import myau.util.perf.FrameProfiler;
import myau.util.perf.HudBench;
import myau.util.perf.HudCache;
import myau.util.perf.OcclusionCuller;

/**
 * Real optimisations only: nothing here lowers what is drawn on screen.
 * <ul>
 *   <li>occlusion-culling: entities (mobs, armor stands, items, item frames, paintings, XP orbs)
 *       that are completely hidden behind opaque blocks are not drawn; their name tags still
 *       show through walls the way vanilla draws them ({@link OcclusionCuller}).</li>
 *   <li>cull-tile-entities: the same for chests, ender chests, signs, skulls, banners and
 *       enchanting tables.</li>
 *   <li>hud-cache: Gnetum-style layer cache for the vanilla HUD ({@link HudCache}). Each of the
 *       hotbar (with the Via off-hand slot), hearts, armour, hunger, mount hearts, air, the
 *       experience / jump bar, the held item's name, the scoreboard, the closed chat and the item
 *       row of the BetterMyau dock is drawn into its own small framebuffer and copied back in its
 *       own place every frame. A layer is redrawn on the next frame when what it shows changes
 *       (slot, health, food, experience, items...), and once per game tick for tick-driven
 *       animation, spread over hud-spread frames by measured cost. Always drawn live: crosshair,
 *       vignette, pumpkin, portal, boss bar, sleep fade, F3, record and title text, tab list,
 *       glass, the island and every other BetterMyau HUD element, enchantment glint and the
 *       pick-up bounce of hotbar items, and the open chat. Falls back to the normal path with
 *       OptiFine Fast Render or shaders, or without framebuffer support.</li>
 *   <li>hud-outline: outlines every cached layer (green reused, yellow tick refresh, red redrawn
 *       because it changed) to check what is cached.</li>
 *   <li>profiler: an overlay with the frame-time breakdown per stage (CPU and GPU), the HUD
 *       cache statistics and the heaviest modules ({@link FrameProfiler}).</li>
 *   <li>hud-ab-test (with the profiler): switches the HUD cache off and on every five seconds
 *       in the same scene and shows the measured frame time, 1% low and HUD time of both
 *       ({@link HudBench}).</li>
 * </ul>
 * The per-module fixes (no GL queries per frame, batched HUD text, cheaper motion blur, Chams
 * without disabling chunk occlusion) are always on and do not depend on this module.
 */
public class PerformanceOptimizer extends Module {
    public final BooleanProperty occlusionCulling = new BooleanProperty("occlusion-culling", true);
    public final BooleanProperty cullTileEntities = new BooleanProperty("cull-tile-entities", true, () -> this.occlusionCulling.getValue());
    public final BooleanProperty hudCache = new BooleanProperty("hud-cache", true);
    public final IntProperty hudSpread = new IntProperty("hud-spread", 3, 1, 8, () -> this.hudCache.getValue());
    public final BooleanProperty hudOutline = new BooleanProperty("hud-outline", false, () -> this.hudCache.getValue());
    public final BooleanProperty profiler = new BooleanProperty("profiler", false);
    public final BooleanProperty hudAbTest = new BooleanProperty("hud-ab-test", false, () -> this.profiler.getValue());

    public PerformanceOptimizer() {
        super("PerformanceOptimizer", true);
    }

    /**
     * Applies the HUD cache settings. Called from {@link #verifyValue} as well, so a change made
     * in the GUI or with a chat command takes effect on the next frame without touching the culler.
     */
    private void syncHud() {
        boolean on = this.isEnabled();
        HudCache.configure(on && this.hudCache.getValue(), this.hudSpread.getValue(), this.hudOutline.getValue());
        HudBench.configure(on && this.profiler.getValue() && this.hudAbTest.getValue());
    }

    /** Applies the current settings to the culler, the profiler and the HUD cache. */
    private void sync() {
        boolean profile = this.isEnabled() && this.profiler.getValue();
        if (FrameProfiler.ON && !profile) {
            FrameProfiler.ON = false;
            FrameProfiler.release();
        } else {
            FrameProfiler.ON = profile;
        }

        boolean cull = this.isEnabled() && this.occlusionCulling.getValue();
        if (cull && !OcclusionCuller.isRunning()) {
            OcclusionCuller.start();
        } else if (!cull && OcclusionCuller.isRunning()) {
            OcclusionCuller.stop();
        }
        this.syncHud();
    }

    @EventTarget
    public void onTick(TickEvent event) {
        if (event.getType() != EventType.PRE) {
            return;
        }
        this.sync();
        if (this.isEnabled() && this.occlusionCulling.getValue()) {
            OcclusionCuller.publishCandidates(this.cullTileEntities.getValue());
        }
    }

    @EventTarget
    public void onRender3D(Render3DEvent event) {
        if (this.isEnabled() && this.occlusionCulling.getValue()) {
            OcclusionCuller.publishCamera();
        }
    }

    @EventTarget
    public void onLoadWorld(LoadWorldEvent event) {
        OcclusionCuller.reset();
        HudCache.invalidateAll();
    }

    @Override
    public void onEnabled() {
        this.sync();
    }

    @Override
    public void onDisabled() {
        this.sync();
    }

    @Override
    public void verifyValue(String name) {
        this.syncHud();
    }
}
