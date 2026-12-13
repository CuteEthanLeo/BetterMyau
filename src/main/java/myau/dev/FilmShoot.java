package myau.dev;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import myau.Myau;
import myau.event.EventManager;
import myau.events.AttackEvent;
import myau.module.Module;
import myau.module.modules.Cape;
import myau.module.modules.ChunkAnimator;
import myau.module.modules.Emotes;
import myau.module.modules.GuiModule;
import myau.module.modules.HUD;
import myau.module.modules.KillEffects;
import myau.module.modules.PerformanceOptimizer;
import myau.module.modules.WaveyCape;
import myau.util.perf.HudBench;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.GuiDisconnected;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.multiplayer.GuiConnecting;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import org.lwjgl.input.Mouse;

import java.io.File;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/**
 * Developer tool for filming the Devlog video, inert unless the game is started with
 * {@code -Dmyau.film=<directory>}. It walks the client through a fixed list of scenes (main menu,
 * the language switch, the cross-version feel on a local test server, the profiler, the 1.18
 * visual modules, the disconnect screen) with smooth scripted camera moves, and writes when each
 * scene started and ended to {@code <directory>/marks.json} (Unix ms) so the edit can find them in
 * the screen recording that {@code shoot.py} makes at the same time. Then it quits.
 * <p>
 * Handshake with shoot.py through files in the directory: {@code alive} (first frame),
 * {@code player.txt} (account name), {@code recording} (written by shoot.py once the screen
 * recorder runs), {@code opped} (by shoot.py after op), {@code ready_disconnect} (asks shoot.py to
 * stop the server), {@code done} (all marks written).
 */
public final class FilmShoot {
    public static final boolean ON = System.getProperty("myau.film") != null;
    private static final File DIR = ON ? new File(System.getProperty("myau.film")) : null;
    private static final Minecraft mc = Minecraft.getMinecraft();
    private static final String SERVER = "localhost:25599";
    private static final int DUMMY_ID = -73311;
    private static final float COMMAND_GAP = 0.32f;

    private interface Frame {
        void at(float t);
    }

    private static final class Cue {
        final String label;
        final float length;
        final Runnable start;
        final Frame frame;
        final BooleanSupplier until;

        Cue(String label, float length, Runnable start, Frame frame, BooleanSupplier until) {
            this.label = label;
            this.length = length;
            this.start = start;
            this.frame = frame;
            this.until = until;
        }
    }

    private static final List<Cue> cues = new ArrayList<>();
    private static int index;
    private static boolean entered, booted, finished;
    private static long cueAt;

    private static final JsonArray scenes = new JsonArray();
    private static final JsonObject perf = new JsonObject();
    private static JsonObject scene;
    private static String player = "";

    // Scene state shared between cues.
    private static int savedLanguage = -1;
    private static EntityLivingBase hitTarget;
    private static EntityOtherPlayerMP dummy;
    private static double dummyZ;

    private FilmShoot() {
    }

    /** Start of every frame on the main thread (GlassTheme.beginFrame). */
    public static void frame() {
        if (!ON || finished) return;
        try {
            if (!booted) boot();
            if (mc.thePlayer != null && mc.currentScreen instanceof net.minecraft.client.gui.GuiGameOver) {
                mc.thePlayer.respawnPlayer();
                mc.displayGuiScreen(null);
            }
            run();
        } catch (Throwable e) {
            Myau.LOGGER.error("[FilmShoot] cue " + index + " failed, skipping it", e);
            index++;
            entered = false;
        }
    }

    // ================================================================ runner

    private static void run() {
        for (int guard = 0; guard < 32 && index < cues.size(); guard++) {
            Cue cue = cues.get(index);
            long now = System.nanoTime();
            if (!entered) {
                entered = true;
                cueAt = now;
                Myau.LOGGER.info("[FilmShoot] {} {}", index, cue.label);
                safe(cue.start, cue.label);
            }
            float t = (now - cueAt) / 1e9f;
            if (cue.frame != null) {
                try {
                    cue.frame.at(t);
                } catch (Throwable e) {
                    Myau.LOGGER.warn("[FilmShoot] frame of " + cue.label + " failed", e);
                }
            }
            boolean met = cue.until != null && safeTest(cue.until);
            if (cue.until != null ? !met && t < cue.length : t < cue.length) return;
            if (cue.until != null && !met) Myau.LOGGER.warn("[FilmShoot] {} timed out after {} s", cue.label, cue.length);
            index++;
            entered = false;
        }
        if (index >= cues.size()) finish();
    }

    private static void safe(Runnable runnable, String label) {
        if (runnable == null) return;
        try {
            runnable.run();
        } catch (Throwable e) {
            Myau.LOGGER.warn("[FilmShoot] start of " + label + " failed", e);
        }
    }

    private static boolean safeTest(BooleanSupplier test) {
        try {
            return test.getAsBoolean();
        } catch (Throwable e) {
            return false;
        }
    }

    private static void add(String label, float length, Runnable start, Frame frame) {
        cues.add(new Cue(label, length, start, frame, null));
    }

    private static void waitFor(String label, float timeout, BooleanSupplier until) {
        cues.add(new Cue(label, timeout, null, null, until));
    }

    private static void instant(String label, Runnable start) {
        add(label, 0, start, null);
    }

    private static void pause(float seconds) {
        add("pause " + seconds, seconds, null, null);
    }

    /** Chat commands, one every {@link #COMMAND_GAP} seconds (each under the 100 character limit). */
    private static void commands(String label, String... list) {
        final int[] sent = {0};
        add(label, list.length * COMMAND_GAP + 0.3f, () -> sent[0] = 0, t -> {
            int due = Math.min(list.length, (int) (t / COMMAND_GAP) + 1);
            while (sent[0] < due && mc.thePlayer != null) {
                mc.thePlayer.sendChatMessage(list[sent[0]++]);
            }
            if (sent[0] >= list.length && mc.ingameGUI != null) mc.ingameGUI.getChatGUI().clearChatMessages();
        });
    }

    private static void begin(String name) {
        instant("begin " + name, () -> {
            scene = new JsonObject();
            scene.addProperty("name", name);
            scene.addProperty("start_ms", System.currentTimeMillis());
        });
    }

    private static void end() {
        instant("end", () -> {
            if (scene == null) return;
            scene.addProperty("end_ms", System.currentTimeMillis());
            scenes.add(scene);
            scene = null;
            writeMarks();
        });
    }

    private static void best() {
        if (scene != null && !scene.has("best_ms")) scene.addProperty("best_ms", System.currentTimeMillis());
    }

    private static void note(String text) {
        if (scene != null) scene.addProperty("note", text);
    }

    // ================================================================ script

    private static void boot() {
        booted = true;
        DIR.mkdirs();
        player = mc.getSession() != null ? mc.getSession().getUsername() : "";
        touch("alive", "");
        touch("player.txt", player);
        mc.gameSettings.pauseOnLostFocus = false;
        mc.gameSettings.showDebugInfo = false;
        build();
    }

    private static void build() {
        // ---- main menu: side layout, deep-sea nebula, the cursor gliding over the sidebar
        waitFor("main menu", 600, () -> mc.currentScreen instanceof GuiMainMenu && Myau.moduleManager != null);
        instant("menu settings", () -> {
            HUD hud = module(HUD.class);
            hud.menuLayout.setValue(1);
            hud.menuBackground.setValue(5);
        });
        waitFor("recording", 90, () -> new File(DIR, "recording").exists());
        // Shown again now that the recorder runs, so its entrance is filmed.
        instant("reopen menu", () -> mc.displayGuiScreen(new GuiMainMenu()));
        begin("menu");
        add("menu", 10.5f, FilmShoot::parkCursor, FilmShoot::menuCursor);
        end();

        // ---- join the local test server
        instant("connect", () -> {
            mc.gameSettings.chatOpacity = 0.0F;
            mc.displayGuiScreen(new GuiConnecting(new GuiMainMenu(), mc, new ServerData("BetterMyau Film", SERVER, false)));
        });
        waitFor("in world", 120, () -> mc.thePlayer != null && mc.theWorld != null && mc.currentScreen == null
                && mc.thePlayer.ticksExisted > 40);
        waitFor("opped", 30, () -> new File(DIR, "opped").exists());
        pause(1.0f);
        commands("setup",
                "/gamerule sendCommandFeedback false",
                "/gamemode creative",
                "/time set 6000",
                "/weather clear",
                "/gamerule doDaylightCycle false",
                "/gamerule doMobSpawning false",
                "/kill @e[type=!player]",
                "/tp @s 160 64 160 0 0");
        pause(2.5f);
        commands("stage",
                "/fill ~-8 ~ ~-8 ~8 ~6 ~14 air",
                "/clear",
                "/item replace entity @s weapon.mainhand with diamond_sword",
                "/item replace entity @s weapon.offhand with shield",
                "/item replace entity @s armor.chest with elytra",
                "/fill ~-5 ~ ~6 ~-5 ~1 ~6 cherry_log",
                "/fill ~-4 ~ ~6 ~-4 ~1 ~6 cherry_leaves[persistent=true]",
                "/fill ~-3 ~ ~6 ~-3 ~1 ~6 copper_block",
                "/fill ~-2 ~ ~6 ~-2 ~1 ~6 exposed_copper",
                "/fill ~-1 ~ ~6 ~-1 ~1 ~6 oxidized_cut_copper",
                "/fill ~0 ~ ~6 ~0 ~1 ~6 amethyst_block",
                "/setblock ~0 ~2 ~6 amethyst_cluster",
                "/fill ~1 ~ ~6 ~1 ~1 ~6 sculk_catalyst",
                "/fill ~2 ~ ~6 ~2 ~1 ~6 mud_bricks",
                "/fill ~3 ~ ~6 ~3 ~1 ~6 bamboo_block",
                "/fill ~4 ~ ~6 ~4 ~1 ~6 tuff_bricks",
                "/fill ~5 ~ ~6 ~5 ~1 ~6 copper_grate",
                "/fill ~-5 ~-1 ~6 ~5 ~-1 ~6 sculk");
        instant("modules", FilmShoot::setupModules);
        add("look", 0.5f, null, t -> look(0, 8));
        // Lets the toggle notifications fade before anything is filmed.
        add("settle", 3.5f, () -> mc.ingameGUI.getChatGUI().clearChatMessages(), t -> look(0, 8));

        // ---- 1.15 languages: the click GUI and module list, ten languages in a row
        instant("open gui", () -> {
            GuiModule gui = module(GuiModule.class);
            savedLanguage = gui.language.getValue();
            gui.language.setValue(1);
            mc.displayGuiScreen(gui.screen());
        });
        begin("lang");
        add("lang", 8.0f, null, FilmShoot::cycleLanguages);
        end();
        instant("close gui", () -> {
            if (savedLanguage >= 0) module(GuiModule.class).language.setValue(savedLanguage);
            mc.displayGuiScreen(null);
        });
        add("settle", 1.0f, null, t -> look(0, 8));

        // ---- 1.14 cross-version feel: shield in the off hand, the elytra, new blocks
        begin("offhand");
        add("offhand", 8.5f, () -> {
            mc.gameSettings.thirdPersonView = 0;
            mc.thePlayer.inventory.currentItem = 0;
        }, t -> {
            look(lerp(18, -14, ease(t / 8.5f)), 6);
            boolean raise = t >= 1.0f && t < 2.5f || t >= 3.6f && t < 5.2f || t >= 6.3f && t < 7.8f;
            use(raise);
        });
        end();
        instant("release", () -> use(false));

        begin("offhand_f5");
        add("offhand_f5", 8.0f, () -> mc.gameSettings.thirdPersonView = 2, t -> {
            mc.gameSettings.thirdPersonView = t < 4.2f ? 2 : 1;
            float yaw = t < 4.2f ? lerp(-25, 35, ease(t / 4.2f)) : lerp(150, 215, ease((t - 4.2f) / 3.8f));
            look(yaw, t < 4.2f ? 4 : 14);
            use(t >= 1.2f && t < 3.0f);
        });
        end();
        instant("first person", () -> {
            use(false);
            mc.gameSettings.thirdPersonView = 0;
        });
        add("turn back", 0.4f, null, t -> look(30, 12));

        begin("blocks");
        add("blocks", 8.0f, null, t -> {
            look(lerp(30, -30, ease(t / 8.0f)), 12);
            if (t > 4.0f) best();
        });
        end();

        // ---- 1.16 / 1.17 performance: the profiler with the HUD cache A/B test
        begin("perf");
        add("perf", 13.5f, () -> {
            PerformanceOptimizer po = module(PerformanceOptimizer.class);
            if (!po.isEnabled()) po.setEnabled(true);
            po.profiler.setValue(true);
            po.hudAbTest.setValue(true);
        }, t -> look(lerp(-6, 6, ease(t / 13.5f)), 10));
        instant("perf results", FilmShoot::readBench);
        end();
        instant("profiler off", () -> {
            PerformanceOptimizer po = module(PerformanceOptimizer.class);
            po.hudAbTest.setValue(false);
            po.profiler.setValue(false);
            mc.ingameGUI.getChatGUI().clearChatMessages();
        });
        pause(0.6f);

        // ---- 1.18 Emotes on a mob: a combo of light hits
        commands("husk", "/summon husk ~ ~ ~3 {NoAI:1b,Rotation:[180f,0f]}");
        add("hand", 1.2f, () -> mc.thePlayer.inventory.currentItem = 4, t -> look(0, 12));
        begin("emotes");
        add("emotes", 6.8f, () -> {
            java.util.Arrays.fill(hitDone, false);
            java.util.Arrays.fill(hitAtMs, 0L);
            hitTarget = nearestMob();
        }, t -> {
            if (hitTarget == null || hitTarget.isDead) hitTarget = nearestMob();
            if (hitTarget != null) aimAt(hitTarget, 0.18f);
            hitAt(t, 1.2f, 0);
            hitAt(t, 1.85f, 1);
            hitAt(t, 2.5f, 2);
            hitAt(t, 3.15f, 3);
            hitAt(t, 3.8f, 4);
            if (t >= 2.8f) best();
        });
        end();
        commands("clear husk", "/kill @e[type=husk]");
        add("sword", 0.8f, () -> mc.thePlayer.inventory.currentItem = 0, t -> look(0, 10));

        // ---- 1.18 KillEffects on a local dummy player (client side only, never sent to the server)
        begin("kill");
        add("kill", 7.0f, FilmShoot::spawnDummy, t -> {
            look(0, 10);
            dummyHit(t, 1.2f, 0);
            dummyHit(t, 1.75f, 1);
            dummyHit(t, 2.3f, 2);
            dummyHit(t, 2.85f, 3);
            dummyHit(t, 3.4f, 4);
        });
        end();
        instant("remove dummy", FilmShoot::removeDummy);

        // ---- 1.18 WaveyCape: running away from the camera, then a turn seen from the front
        commands("no elytra", "/item replace entity @s armor.chest with air");
        add("face away", 0.6f, () -> {
            Cape cape = module(Cape.class);
            if (!cape.isEnabled()) cape.setEnabled(true);
            WaveyCape wavey = module(WaveyCape.class);
            if (!wavey.isEnabled()) wavey.setEnabled(true);
            mc.gameSettings.thirdPersonView = 1;
        }, t -> look(180, 14));
        pause(2.0f);
        begin("cape");
        add("cape", 9.5f, null, t -> {
            boolean run = t >= 0.3f && t < 5.6f;
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindForward.getKeyCode(), run);
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), run);
            if (run) mc.thePlayer.setSprinting(true);
            if (t < 5.7f) {
                mc.gameSettings.thirdPersonView = 1;
                look(lerp(180, 215, ease(t / 5.7f)), 14);
            } else {
                mc.gameSettings.thirdPersonView = 2;
                look(lerp(215, 335, ease((t - 5.7f) / 3.8f)), 6);
            }
            if (t > 3.0f) best();
        });
        end();
        instant("stop running", () -> {
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindForward.getKeyCode(), false);
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), false);
            mc.gameSettings.thirdPersonView = 0;
        });

        // ---- 1.18 ChunkAnimator: fly up, jump far away, watch the new terrain rise
        instant("fly", () -> {
            ChunkAnimator chunks = module(ChunkAnimator.class);
            chunks.mode.setValue(0);
            chunks.duration.setValue(1.6F);
            chunks.distance.setValue(32);
            chunks.easing.setValue(0);
            chunks.skipNear.setValue(false);
            if (!chunks.isEnabled()) chunks.setEnabled(true);
            mc.thePlayer.capabilities.isFlying = true;
            mc.thePlayer.sendPlayerAbilities();
        });
        pause(1.5f);
        commands("teleport", "/tp @s ~600 ~22 ~ -20 38");
        begin("chunks");
        add("chunks", 10.0f, null, t -> {
            if (mc.thePlayer == null || mc.theWorld == null) return;
            mc.thePlayer.capabilities.isFlying = true;
            mc.thePlayer.motionY = 0;
            look(lerp(-20, 12, ease(t / 10.0f)), 38);
            if (t >= 5.5f && scene != null && !scene.has("best_ms")) {
                replayChunks();
                best();
            }
        });
        end();

        // ---- the disconnect screen (fixed in 1.18.1): shoot.py stops the server
        instant("ask disconnect", () -> touch("ready_disconnect", ""));
        waitFor("disconnected", 40, () -> mc.theWorld == null && mc.currentScreen != null
                && (mc.currentScreen instanceof GuiDisconnected || !(mc.currentScreen instanceof GuiConnecting)));
        begin("disconnect");
        add("disconnect", 4.5f, FilmShoot::parkCursor, null);
        end();
    }

    // ================================================================ scene helpers

    private static void setupModules() {
        mc.gameSettings.thirdPersonView = 0;
        mc.gameSettings.showDebugInfo = false;
        mc.gameSettings.chatOpacity = 0.0F;
        Emotes emotes = module(Emotes.class);
        emotes.mobs.setValue(true);
        emotes.trigger.setValue(0);
        emotes.comboHits.setValue(3);
        enable(emotes);
        KillEffects kill = module(KillEffects.class);
        kill.style.setValue(0);
        kill.sound.setValue(0);
        enable(kill);
        enable(module(WaveyCape.class));
        enable(module(Cape.class));
        ChunkAnimator chunks = module(ChunkAnimator.class);
        chunks.mode.setValue(0);
        enable(chunks);
        enable(module(PerformanceOptimizer.class));
    }

    private static void enable(Module module) {
        if (module != null && !module.isEnabled()) module.setEnabled(true);
    }

    private static void parkCursor() {
        cursor(0.56f, 0.6f);
    }

    /** Parked, then down the sidebar's buttons, back up to one, and off towards the title. */
    private static void menuCursor(float t) {
        float x, y;
        if (t < 1.6f) {
            x = 0.56f;
            y = 0.6f;
        } else if (t < 2.6f) {
            float k = ease((t - 1.6f) / 1.0f);
            x = lerp(0.56f, 0.085f, k);
            y = lerp(0.6f, 0.36f, k);
        } else if (t < 7.0f) {
            x = 0.085f;
            y = lerp(0.36f, 0.66f, ease((t - 2.6f) / 4.4f));
            if (t > 3.2f) best();
        } else if (t < 8.4f) {
            x = 0.085f;
            y = lerp(0.66f, 0.47f, ease((t - 7.0f) / 1.4f));
        } else {
            float k = ease((t - 8.4f) / 2.1f);
            x = lerp(0.085f, 0.62f, k);
            y = lerp(0.47f, 0.42f, k);
        }
        cursor(x, y);
    }

    private static void cursor(float fx, float fy) {
        if (Mouse.isGrabbed()) return;
        int w = mc.displayWidth, h = mc.displayHeight;
        Mouse.setCursorPosition(Math.round(fx * w), Math.round((1 - fy) * h));
    }

    private static final int[] LANGUAGE_ORDER = {1, 2, 3, 4, 5, 6, 7, 8, 9, 0};

    private static void cycleLanguages(float t) {
        GuiModule gui = module(GuiModule.class);
        if (t < 1.1f) return;
        int step = (int) ((t - 1.1f) / 0.62f);
        int language = step < LANGUAGE_ORDER.length ? LANGUAGE_ORDER[step] : (savedLanguage >= 0 ? savedLanguage : 1);
        if (gui.language.getValue() != language) gui.language.setValue(language);
        if (t > 3.0f) best();
    }

    /** Holds (or releases) the use key, like holding the right mouse button. */
    private static boolean using;

    private static void use(boolean down) {
        int code = mc.gameSettings.keyBindUseItem.getKeyCode();
        if (down && !using) {
            KeyBinding.setKeyBindState(code, true);
            KeyBinding.onTick(code);
        } else if (!down && using) {
            KeyBinding.setKeyBindState(code, false);
        }
        using = down;
    }

    private static final boolean[] hitDone = new boolean[8];
    private static final long[] hitAtMs = new long[8];

    private static void hitAt(float t, float when, int n) {
        if (t >= when && !hitDone[n]) {
            hitDone[n] = true;
            hitAtMs[n] = System.currentTimeMillis();
            if (hitTarget != null && !hitTarget.isDead) {
                mc.thePlayer.swingItem();
                mc.playerController.attackEntity(mc.thePlayer, hitTarget);
            }
        }
        // If the translated server never sends the hurt status, show the hit the way it would.
        if (hitDone[n] && hitAtMs[n] > 0 && System.currentTimeMillis() - hitAtMs[n] > 260) {
            hitAtMs[n] = 0;
            if (hitTarget != null && !hitTarget.isDead && hitTarget.hurtTime == 0) {
                hitTarget.performHurtAnimation();
                note("hurt animation shown client side for at least one hit");
            }
        }
    }

    private static EntityLivingBase nearestMob() {
        EntityLivingBase best = null;
        double bestDistance = 36;
        for (Entity entity : mc.theWorld.loadedEntityList) {
            if (!(entity instanceof EntityLivingBase) || entity instanceof EntityPlayer || entity.isDead) continue;
            double d = entity.getDistanceSqToEntity(mc.thePlayer);
            if (d < bestDistance) {
                bestDistance = d;
                best = (EntityLivingBase) entity;
            }
        }
        return best;
    }

    private static void aimAt(Entity target, float smooth) {
        EntityPlayerSP p = mc.thePlayer;
        double dx = target.posX - p.posX, dz = target.posZ - p.posZ;
        double dy = target.posY + target.getEyeHeight() * 0.85 - (p.posY + p.getEyeHeight());
        float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0F;
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
        float dyaw = wrap(yaw - p.rotationYaw);
        look(p.rotationYaw + dyaw * smooth, p.rotationPitch + (pitch - p.rotationPitch) * smooth);
    }

    private static void spawnDummy() {
        EntityPlayerSP p = mc.thePlayer;
        java.util.Arrays.fill(dummyDone, false);
        dummy = new EntityOtherPlayerMP(mc.theWorld, new GameProfile(UUID.nameUUIDFromBytes("FilmDummy".getBytes(StandardCharsets.UTF_8)), "Rival"));
        dummyZ = p.posZ + 3.0;
        dummy.setPositionAndRotation(p.posX, p.posY, dummyZ, 180.0F, 0.0F);
        dummy.rotationYawHead = 180.0F;
        dummy.renderYawOffset = 180.0F;
        dummy.setCurrentItemOrArmor(0, new ItemStack(Items.iron_sword));
        dummy.setCurrentItemOrArmor(3, new ItemStack(Items.iron_chestplate));
        mc.theWorld.addEntityToWorld(DUMMY_ID, dummy);
        hitTarget = dummy;
        note("Rival is a client-side dummy player (local only)");
    }

    private static final boolean[] dummyDone = new boolean[8];

    private static void dummyHit(float t, float when, int n) {
        if (dummy == null || t < when || dummyDone[n]) return;
        dummyDone[n] = true;
        EventManager.call(new AttackEvent(dummy));
        mc.thePlayer.swingItem();
        dummy.performHurtAnimation();
        dummyZ += 0.35;
        dummy.setPositionAndRotation2(dummy.posX, dummy.posY, dummyZ, 180.0F, 0.0F, 3, false);
        mc.theWorld.playSound(dummy.posX, dummy.posY, dummy.posZ, "game.player.hurt", 1.0F, 1.0F, false);
        if (n == 4) {
            dummy.setHealth(0.0F);
            best();
        }
    }

    private static void removeDummy() {
        if (mc.theWorld != null && mc.theWorld.getEntityByID(DUMMY_ID) != null) mc.theWorld.removeEntityFromWorld(DUMMY_ID);
        dummy = null;
        hitTarget = null;
    }

    /** Forgets which columns were shown, so everything on screen rises again. */
    private static void replayChunks() {
        try {
            ChunkAnimator chunks = module(ChunkAnimator.class);
            Field field = ChunkAnimator.class.getDeclaredField("started");
            field.setAccessible(true);
            Object map = field.get(chunks);
            Method clear = map.getClass().getDeclaredMethod("clear");
            clear.setAccessible(true);
            clear.invoke(map);
        } catch (Throwable e) {
            Myau.LOGGER.warn("[FilmShoot] could not replay the chunk animation", e);
        }
    }

    /** The HUD cache A/B numbers, read from HudBench while it still runs. */
    private static void readBench() {
        try {
            Field field = HudBench.class.getDeclaredField("modes");
            field.setAccessible(true);
            Object[] modes = (Object[]) field.get(null);
            perf.add("cache_off", benchMode(modes[0]));
            perf.add("cache_on", benchMode(modes[1]));
        } catch (Throwable e) {
            Myau.LOGGER.warn("[FilmShoot] could not read the HUD A/B results", e);
            perf.add("cache_off", JsonNull.INSTANCE);
            perf.add("cache_on", JsonNull.INSTANCE);
        }
        perf.addProperty("source", "hud-ab-test");
        writeMarks();
    }

    private static JsonObject benchMode(Object mode) throws Exception {
        JsonObject out = new JsonObject();
        Class<?> type = mode.getClass();
        Field framesField = type.getDeclaredField("frames");
        framesField.setAccessible(true);
        long frames = framesField.getLong(mode);
        Field windowsField = type.getDeclaredField("windows");
        windowsField.setAccessible(true);
        out.addProperty("frames", frames);
        out.addProperty("windows", windowsField.getInt(mode));
        if (frames == 0) {
            out.add("frame_ms", JsonNull.INSTANCE);
            out.add("fps", JsonNull.INSTANCE);
            out.add("low1_fps", JsonNull.INSTANCE);
            out.add("hud_ms", JsonNull.INSTANCE);
            out.add("hud_gpu_ms", JsonNull.INSTANCE);
            return out;
        }
        double avg = call(mode, "avgMs"), low = call(mode, "lowFps"), cpu = call(mode, "hudCpuMs"), gpu = call(mode, "hudGpuMs");
        out.addProperty("frame_ms", avg);
        out.addProperty("fps", avg > 0 ? 1000.0 / avg : 0);
        out.addProperty("low1_fps", low);
        out.addProperty("hud_ms", cpu);
        if (gpu >= 0) out.addProperty("hud_gpu_ms", gpu);
        else out.add("hud_gpu_ms", JsonNull.INSTANCE);
        return out;
    }

    private static double call(Object target, String name) throws Exception {
        Method method = target.getClass().getDeclaredMethod(name);
        method.setAccessible(true);
        return ((Number) method.invoke(target)).doubleValue();
    }

    // ================================================================ camera

    /** Sets the view without interpolation lag: per render frame, so moves stay smooth. */
    private static void look(float yaw, float pitch) {
        EntityPlayerSP p = mc.thePlayer;
        if (p == null) return;
        p.rotationYaw = p.prevRotationYaw = yaw;
        p.rotationPitch = p.prevRotationPitch = pitch;
        p.rotationYawHead = p.prevRotationYawHead = yaw;
        p.renderYawOffset = p.prevRenderYawOffset = yaw;
    }

    private static float ease(float t) {
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }

    private static float lerp(float a, float b, float k) {
        return a + (b - a) * k;
    }

    private static float wrap(float degrees) {
        degrees %= 360.0F;
        if (degrees >= 180.0F) degrees -= 360.0F;
        if (degrees < -180.0F) degrees += 360.0F;
        return degrees;
    }

    // ================================================================ output

    private static <T> T module(Class<T> type) {
        return type.cast(Myau.moduleManager.modules.get(type));
    }

    private static void finish() {
        if (finished) return;
        finished = true;
        if (scene != null) {
            scene.addProperty("end_ms", System.currentTimeMillis());
            scenes.add(scene);
            scene = null;
        }
        writeMarks();
        touch("done", "");
        Myau.LOGGER.info("[FilmShoot] done, quitting");
        mc.addScheduledTask(mc::shutdown);
    }

    private static synchronized void writeMarks() {
        try {
            JsonObject root = new JsonObject();
            root.addProperty("player", player);
            root.add("scenes", scenes);
            root.add("perf", perf);
            File tmp = new File(DIR, "marks.json.tmp");
            try (Writer writer = new OutputStreamWriter(Files.newOutputStream(tmp.toPath()), StandardCharsets.UTF_8)) {
                writer.write(new GsonBuilder().setPrettyPrinting().create().toJson(root));
            }
            Files.move(tmp.toPath(), new File(DIR, "marks.json").toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Throwable e) {
            Myau.LOGGER.warn("[FilmShoot] could not write marks.json", e);
        }
    }

    private static void touch(String name, String text) {
        try {
            DIR.mkdirs();
            Files.write(new File(DIR, name).toPath(), text.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable e) {
            Myau.LOGGER.warn("[FilmShoot] could not write " + name, e);
        }
    }
}
