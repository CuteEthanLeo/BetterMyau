package myau.module.modules;

import myau.Myau;
import myau.event.EventTarget;
import myau.event.types.EventType;
import myau.events.AttackEvent;
import myau.events.LoadWorldEvent;
import myau.events.Render3DEvent;
import myau.events.TickEvent;
import myau.module.Module;
import myau.property.properties.BooleanProperty;
import myau.property.properties.FloatProperty;
import myau.property.properties.IntProperty;
import myau.property.properties.ModeProperty;
import myau.property.properties.TextProperty;
import myau.ui.glass.Anim;
import myau.ui.glass.EmoteArt;
import myau.util.FxRenderUtil;
import myau.util.TeamUtil;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.entity.monster.IMob;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.Vec3;
import org.lwjgl.opengl.GL11;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Puts a little face over an enemy's face, like a mask, when a fight goes a certain way: you land
 * a combo on them, they land one on you, they are nearly dead, or they die. The faces pop in on a
 * spring, wobble on each new hit, float gently and fade out.
 * <p>
 * A hit counts once the server confirms it: the attacked player's hurt animation starts
 * ({@code hurtTime} goes up, which the client only does on the server's hurt status) shortly after
 * you swung at them. Watching hurtTime instead of the packet also works through Via, whose newer
 * servers send a different hurt packet that is translated on the way.
 * <p>
 * ALWAYS skips only bots and, with the Teams module on, team mates. It does not use the
 * name-prefix team guess: servers that give every normal player the same rank prefix
 * ("[玩家]") would make everyone a team mate.
 */
public class Emotes extends Module {
    private static final int COMBO = 0, TARGET = 1, ALWAYS = 2;
    private static final int AUTO = 0, CUSTOM = 7;
    /** Hits further apart than this do not chain into one combo. */
    private static final long COMBO_WINDOW_MS = 2500;
    /** How long after an attack the target's hurt animation still counts as its confirmation. */
    private static final long CONFIRM_MS = 700;
    private static final float DEATH_SECONDS = 1.2f;
    private static final double MAX_DISTANCE = 48;

    public final ModeProperty trigger = new ModeProperty("trigger", COMBO, new String[]{"COMBO", "TARGET", "ALWAYS"});
    public final IntProperty comboHits = new IntProperty("combo-hits", 3, 1, 6, () -> this.trigger.getValue() == COMBO);
    public final FloatProperty duration = new FloatProperty("duration", 2.0F, 0.5F, 5.0F, () -> this.trigger.getValue() != ALWAYS);
    public final ModeProperty style = new ModeProperty("style", AUTO,
            new String[]{"AUTO", "SMUG", "ANGRY", "CRY", "SKULL", "SWEAT", "LOVE", "CUSTOM"});
    public final TextProperty customFile = new TextProperty("custom-file", "emote.png", () -> this.style.getValue() == CUSTOM);
    public final FloatProperty size = new FloatProperty("size", 1.0F, 0.6F, 1.6F);
    public final BooleanProperty deathFace = new BooleanProperty("death-face", true);
    /** Mobs get faces too (ALWAYS: hostile mobs only, so farms do not fill up with faces). */
    public final BooleanProperty mobs = new BooleanProperty("mobs", true);

    /** Faces by entity id. Client thread only. */
    private final Map<Integer, Face> faces = new HashMap<>();
    /** Each player's hurtTime last tick, to see a new hurt animation start. Client thread only. */
    private final Map<Integer, Integer> lastHurtTime = new HashMap<>();
    private final Anim.Clock clock = new Anim.Clock();

    /** Players you swung at, with the time (ms) of the swing. Client thread only. */
    private final Map<Integer, Long> attacked = new HashMap<>();

    public Emotes() {
        super("Emotes", false);
    }

    private static final class Face {
        final int id;
        /** Shown until this time (ms). */
        long until;
        /** Your combo on them and theirs on you, each with the time of its last hit. */
        int combo, theirCombo;
        long comboAt, theirComboAt, hitByMeAt;
        boolean friend;
        /** Where the face last was (world, eye level), for the death float when the entity is gone. */
        double x, y, z;
        boolean dying;
        float deathAge;
        boolean wobble;
        int shownKind = -1;
        final Anim.Spring pop = Anim.spring(0, 0.34f, 0.52f);
        final Anim.Spring tilt = Anim.spring(0, 0.3f, 0.32f);
        final float phase = ThreadLocalRandom.current().nextFloat() * 6.2832f;

        Face(int id) {
            this.id = id;
        }
    }

    private Face face(int id) {
        Face face = this.faces.get(id);
        if (face == null) {
            face = new Face(id);
            this.faces.put(id, face);
        }
        return face;
    }

    private void clearAll() {
        this.faces.clear();
        this.lastHurtTime.clear();
        this.attacked.clear();
    }

    @Override
    public void onDisabled() {
        this.clearAll();
    }

    @EventTarget
    public void onLoadWorld(LoadWorldEvent event) {
        this.clearAll();
    }

    @EventTarget
    public void onAttack(AttackEvent event) {
        if (!this.isEnabled() || !eligible(event.getTarget())) return;
        this.attacked.put(event.getTarget().getEntityId(), System.currentTimeMillis());
    }

    /** Whether a hurt animation that just started on this player is (most likely) your hit. */
    private boolean yourHit(int id, long now) {
        Long at = this.attacked.get(id);
        return at != null && now - at <= CONFIRM_MS;
    }

    /** Whether this entity can wear a face: another player, or a mob while {@code mobs} is on. */
    private boolean eligible(Entity entity) {
        if (!(entity instanceof EntityLivingBase) || entity == mc.thePlayer || entity instanceof EntityArmorStand) return false;
        return entity instanceof EntityPlayer || this.mobs.getValue();
    }

    /** Living things (you included) whose hurt animation started since last tick. */
    private java.util.List<EntityLivingBase> newlyHurt() {
        java.util.List<EntityLivingBase> list = new java.util.ArrayList<>();
        java.util.Set<Integer> present = new java.util.HashSet<>();
        for (Entity entity : mc.theWorld.loadedEntityList) {
            if (entity != mc.thePlayer && (!eligible(entity) || entity.getDistanceToEntity(mc.thePlayer) > MAX_DISTANCE)) continue;
            EntityLivingBase living = (EntityLivingBase) entity;
            int id = living.getEntityId();
            present.add(id);
            Integer before = this.lastHurtTime.put(id, living.hurtTime);
            // The client sets hurtTime to its maximum only on the server's hurt status, then counts down.
            if (before != null && living.hurtTime > before && living.hurtTime >= living.maxHurtTime - 1) list.add(living);
        }
        this.lastHurtTime.keySet().retainAll(present);
        return list;
    }

    @EventTarget
    public void onTick(TickEvent event) {
        if (!this.isEnabled() || event.getType() != EventType.POST) return;
        if (mc.thePlayer == null || mc.theWorld == null) {
            this.clearAll();
            return;
        }
        long now = System.currentTimeMillis();
        int needed = this.comboHits.getValue();
        long show = (long) (this.duration.getValue() * 1000);
        int mode = this.trigger.getValue();
        this.attacked.values().removeIf(at -> now - at > 5000);

        for (EntityLivingBase hurtPlayer : newlyHurt()) {
            int id = hurtPlayer.getEntityId();
            if (hurtPlayer == mc.thePlayer) {
                // Whoever hit you builds their combo. Yours is not wiped: in a real trade both
                // sides land hits, and a combo only ends when its window runs out.
                EntityLivingBase attacker = likelyAttacker();
                if (attacker != null && !friend(attacker)) {
                    Face face = face(attacker.getEntityId());
                    face.theirCombo = now - face.theirComboAt <= COMBO_WINDOW_MS ? face.theirCombo + 1 : 1;
                    face.theirComboAt = now;
                    if (mode == COMBO && face.theirCombo >= needed) revealHit(face, now, now + show);
                    else if (now < face.until) face.wobble = true;
                }
            } else {
                if (!yourHit(id, now) || friend(hurtPlayer)) continue;
                Face face = face(id);
                face.combo = now - face.comboAt <= COMBO_WINDOW_MS ? face.combo + 1 : 1;
                face.comboAt = now;
                face.hitByMeAt = now;
                if (mode == TARGET || (mode == COMBO && face.combo >= needed)) revealHit(face, now, now + show);
                else if (now < face.until) face.wobble = true;
            }
        }

        if (mode == TARGET) {
            KillAura aura = (KillAura) Myau.moduleManager.modules.get(KillAura.class);
            EntityLivingBase target = aura != null && aura.isEnabled() ? aura.getTarget() : null;
            if (eligible(target)) reveal(face(target.getEntityId()), now + 300);
        } else if (mode == ALWAYS) {
            for (Entity entity : mc.theWorld.loadedEntityList) {
                if (!eligible(entity) || entity.getDistanceToEntity(mc.thePlayer) > MAX_DISTANCE) continue;
                if (!(entity instanceof EntityPlayer) && !(entity instanceof IMob)) continue;
                boolean friend = friend(entity);
                if (entity instanceof EntityPlayer && !friend && (TeamUtil.isBot((EntityPlayer) entity) || teamMate((EntityPlayer) entity))) continue;
                Face face = face(entity.getEntityId());
                face.friend = friend;
                reveal(face, now + 300);
            }
        }

        for (Iterator<Face> iterator = this.faces.values().iterator(); iterator.hasNext(); ) {
            Face face = iterator.next();
            if (face.dying) continue;
            Entity entity = mc.theWorld.getEntityByID(face.id);
            boolean dead = !(entity instanceof EntityLivingBase) || !entity.isEntityAlive() || ((EntityLivingBase) entity).getHealth() <= 0;
            if (!dead) {
                face.x = entity.posX;
                face.y = eyeY(entity, entity.posY);
                face.z = entity.posZ;
                // Forget players nothing has happened with for a while.
                long last = Math.max(face.until, Math.max(face.comboAt, face.theirComboAt));
                if (now - last > 30_000) iterator.remove();
                continue;
            }
            boolean mattered = now < face.until + 500 || now - face.hitByMeAt < 10_000;
            boolean seen = face.x != 0 || face.y != 0 || face.z != 0;
            if (this.deathFace.getValue() && mattered && seen && entity != null) {
                face.dying = true;
                face.deathAge = 0;
                face.wobble = true;
            } else if (entity == null || now > face.until + 5000) {
                iterator.remove();
            }
        }
    }

    private static boolean friend(Entity entity) {
        return entity instanceof EntityPlayer && TeamUtil.isFriend((EntityPlayer) entity);
    }

    /** A team mate by the Teams module's rules, and only while that module is on. */
    private static boolean teamMate(EntityPlayer player) {
        Teams teams = (Teams) Myau.moduleManager.modules.get(Teams.class);
        return teams != null && teams.isInYourTeam(player);
    }

    private static void reveal(Face face, long until) {
        face.until = Math.max(face.until, until);
    }

    /** A landed hit: show the face, and give it a little shake when it is already up. */
    private static void revealHit(Face face, long now, long until) {
        if (now < face.until) face.wobble = true;
        reveal(face, until);
    }

    /** The player most likely to have just hit you: close by and looking straight at you. */
    private EntityLivingBase likelyAttacker() {
        EntityLivingBase best = null;
        double bestAngle = Math.toRadians(50);
        Vec3 me = mc.thePlayer.getPositionEyes(1);
        for (Entity entity : mc.theWorld.loadedEntityList) {
            if (!eligible(entity) || entity.getDistanceToEntity(mc.thePlayer) > 6) continue;
            EntityLivingBase player = (EntityLivingBase) entity;
            Vec3 look = player.getLook(1);
            Vec3 toMe = me.subtract(player.getPositionEyes(1)).normalize();
            double angle = Math.acos(Math.max(-1, Math.min(1, look.dotProduct(toMe))));
            if (angle < bestAngle) {
                bestAngle = angle;
                best = player;
            }
        }
        return best;
    }

    /** Where the face sits: a little under the eyes, lower again while sneaking (the model drops). */
    private static double eyeY(Entity entity, double baseY) {
        return baseY + entity.getEyeHeight() - 0.18 - (entity.isSneaking() ? 0.12 : 0);
    }

    /** Which picture to show; -1 for the user's own. */
    private int kindFor(Face face, Entity entity, long now) {
        int chosen = this.style.getValue();
        if (chosen == CUSTOM) return -1;
        if (chosen != AUTO) return chosen - 1;
        if (face.dying) return EmoteArt.SKULL;
        if (face.friend) return EmoteArt.LOVE;
        if (face.theirCombo >= this.comboHits.getValue() && now - face.theirComboAt <= COMBO_WINDOW_MS + 1000
                && face.theirComboAt > face.comboAt) return EmoteArt.ANGRY;
        if (entity instanceof EntityLivingBase) {
            EntityLivingBase living = (EntityLivingBase) entity;
            float health = living.getHealth() / Math.max(1, living.getMaxHealth());
            if (health < 0.2f) return EmoteArt.CRY;
            if (health < 0.4f) return EmoteArt.SWEAT;
        }
        return EmoteArt.SMUG;
    }

    @EventTarget
    public void onRender3D(Render3DEvent event) {
        if (!this.isEnabled() || mc.thePlayer == null || mc.theWorld == null) return;
        float dt = this.clock.tick();
        if (this.faces.isEmpty()) return;
        long now = System.currentTimeMillis();
        float partial = event.getPartialTicks();
        Entity viewer = mc.getRenderViewEntity() == null ? mc.thePlayer : mc.getRenderViewEntity();
        double renderX = FxRenderUtil.renderX(), renderY = FxRenderUtil.renderY(), renderZ = FxRenderUtil.renderZ();
        double viewerEye = viewer.getEyeHeight();
        FxRenderUtil.beginFrustum();
        float time = (now % 100_000L) / 1000f;
        boolean begun = false;

        for (Iterator<Face> iterator = this.faces.values().iterator(); iterator.hasNext(); ) {
            Face face = iterator.next();
            Entity entity = face.dying ? null : mc.theWorld.getEntityByID(face.id);
            float alpha, rise = 0;
            if (face.dying) {
                face.deathAge += dt;
                if (face.deathAge >= DEATH_SECONDS) {
                    iterator.remove();
                    continue;
                }
                rise = Anim.outCubic(face.deathAge / DEATH_SECONDS) * 0.7f;
                alpha = face.deathAge < 0.85f ? 1 : 1 - (face.deathAge - 0.85f) / (DEATH_SECONDS - 0.85f);
            } else {
                if (entity == null || now >= face.until) {
                    // Hidden: start from nothing next time, so it pops again.
                    face.pop.snap(0);
                    face.tilt.snap(0);
                    face.shownKind = -1;
                    continue;
                }
                alpha = Math.min(1, (face.until - now) / 250f);
            }

            double x, y, z;
            if (entity != null) {
                if (entity == viewer || entity.isInvisibleToPlayer(mc.thePlayer)) continue;
                x = entity.lastTickPosX + (entity.posX - entity.lastTickPosX) * partial;
                y = eyeY(entity, entity.lastTickPosY + (entity.posY - entity.lastTickPosY) * partial);
                z = entity.lastTickPosZ + (entity.posZ - entity.lastTickPosZ) * partial;
            } else {
                x = face.x;
                y = face.y;
                z = face.z;
            }
            double dx = x - renderX, dy = y - renderY, dz = z - renderZ;
            double horizontal = Math.sqrt(dx * dx + dz * dz);
            // Right on top of you the mask would fill the screen.
            if (horizontal < 1 || horizontal > MAX_DISTANCE || !FxRenderUtil.inFrustum(x, y, z, 0.8)) continue;

            int kind = kindFor(face, entity, now);
            ResourceLocation texture;
            float aspect = 1;
            if (kind < 0) {
                texture = EmoteArt.custom(this.customFile.getValue());
                aspect = EmoteArt.customAspect();
                if (texture == null) kind = EmoteArt.SMUG;
            } else {
                texture = null;
            }
            if (kind >= 0) texture = EmoteArt.face(kind);
            if (texture == null) continue;

            if (face.shownKind >= 0 && face.shownKind != kind) face.wobble = true;
            face.shownKind = kind;
            if (face.wobble) {
                face.wobble = false;
                face.tilt.kick(ThreadLocalRandom.current().nextBoolean() ? 150 : -150);
            }
            float scale = face.pop.update(face.dying ? 1.08f : 1, dt);
            float tilt = face.tilt.update(0, dt);

            // Push the picture out of the head towards the camera so it sits over the face.
            double towardX = -dx, towardY = viewerEye - dy, towardZ = -dz;
            double length = Math.sqrt(towardX * towardX + towardY * towardY + towardZ * towardZ);
            // Out to just in front of the body: a big slime is far wider than a player's head.
            double halfWidth = entity != null ? entity.width * 0.5 : 0.3;
            double push = Math.min(Math.max(0.55, halfWidth + 0.25), length * 0.5);
            dx += towardX / length * push;
            dy += towardY / length * push;
            dz += towardZ / length * push;
            float bob = Anim.reduced() ? 0 : (float) Math.sin(time * 2.1f + face.phase) * 0.022f;

            if (!begun) {
                begin();
                begun = true;
            }
            mc.getTextureManager().bindTexture(texture);
            GlStateManager.pushMatrix();
            GlStateManager.translate(dx, dy + bob + rise, dz);
            FxRenderUtil.billboard();
            GlStateManager.rotate(tilt, 0, 0, 1);
            // Grows a little with the wearer, so a face on a big mob is not a dot.
            float grow = entity != null ? (float) Math.sqrt(Math.max(1.0, entity.width / 0.6)) : 1;
            float s = 0.62f * grow * this.size.getValue() * Math.max(0, scale);
            GlStateManager.scale(-s, -s, s);
            float w = aspect >= 1 ? 1 : aspect, h = aspect >= 1 ? 1 / aspect : 1;
            FxRenderUtil.texturedQuad(-w / 2, -h / 2, w, h, 0xFFFFFF, Math.max(0, Math.min(1, alpha)));
            GlStateManager.popMatrix();
        }
        if (begun) end();
    }

    private static void begin() {
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, 1, 0);
        // Keep the soft edges: the world's alpha test would cut them off.
        GlStateManager.enableAlpha();
        GlStateManager.alphaFunc(GL11.GL_GREATER, 0.003F);
        GlStateManager.disableLighting();
        GlStateManager.enableDepth();
        GlStateManager.depthMask(false);
        GlStateManager.disableCull();
        GlStateManager.enableTexture2D();
    }

    private static void end() {
        GlStateManager.enableCull();
        GlStateManager.depthMask(true);
        GlStateManager.alphaFunc(GL11.GL_GREATER, 0.1F);
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        GlStateManager.disableBlend();
        GlStateManager.resetColor();
    }

    @Override
    public String[] getSuffix() {
        return new String[]{this.style.getModeString().charAt(0) + this.style.getModeString().substring(1).toLowerCase()};
    }
}
