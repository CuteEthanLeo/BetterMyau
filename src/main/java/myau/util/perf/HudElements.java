package myau.util.perf;

import myau.Myau;
import myau.mixin.IAccessorGuiIngame;
import myau.mixin.IAccessorGuiNewChat;
import myau.module.modules.NickHider;
import myau.via.ViaOffhandHud;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ChatLine;
import net.minecraft.client.gui.GuiIngame;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.entity.ai.attributes.IAttributeInstance;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.Potion;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.util.MathHelper;
import net.minecraftforge.client.GuiIngameForge;
import net.minecraftforge.common.ForgeHooks;

import java.util.List;

/**
 * What the HUD cache needs to know about each vanilla element: when it may be cached, the key
 * whose change redraws it on the very next frame, and the rectangle it can draw into. Called
 * from MixinGuiIngameForge, MixinGuiIngame, MixinGuiIngameOffhandVia and the glass Dock.
 * <p>
 * The keys hold what the player acts on (slot, stacks, health, hunger, experience...), so those
 * changes show on the next frame. Everything that moves with the game tick alone (blinking,
 * regeneration wave, low-health jitter, chat fade, animated item textures) is refreshed by the
 * cache's per-tick soft refresh. What moves every frame (enchantment glint, pick-up bounce)
 * is never cached: those items are drawn live on top of the cached layer.
 */
public final class HudElements {
    private HudElements() { }

    private static final Minecraft mc = Minecraft.getMinecraft();

    /**
     * Set once an element's closing hook has run. Every element is opened and closed by two
     * separate injections; recording only starts once the closing one is known to be in place,
     * so a recording can never be left open by an injection that failed to apply.
     */
    private static final boolean[] closingSeen = new boolean[HudCache.Element.values().length];

    private static void sawEnd(HudCache.Element element) {
        closingSeen[element.ordinal()] = true;
    }

    private static int begin(HudCache.Element element, long key, int x, int y, int w, int h) {
        if (!closingSeen[element.ordinal()] || w <= 0 || h <= 0) return HudCache.LIVE;
        return HudCache.begin(element, key, x, y, w, h);
    }

    // ── Shared ───────────────────────────────────────────────────────────────────────────

    /** Drawn live on top of a cached layer: the glint scrolls with the clock, the bounce with partial ticks. */
    public static boolean live(ItemStack stack) {
        return stack != null && (stack.animationsToGo > 0 || stack.hasEffect());
    }

    /** Mixes in what a slot shows: the stack itself, its item, count, damage and metadata. */
    public static long stack(long key, ItemStack stack) {
        if (stack == null) return HudCache.mix(key, 0L);
        key = HudCache.mix(key, stack);
        key = HudCache.mix(key, stack.getItem());
        key = HudCache.mix(key, stack.stackSize);
        key = HudCache.mix(key, stack.getItemDamage());
        return HudCache.mix(key, stack.getMetadata());
    }

    private static long bits(long key, float value) {
        return HudCache.mix(key, Float.floatToIntBits(value));
    }

    // ── Status bars (health, armour, hunger, mount, air, experience, jump) ───────────────

    /**
     * Called right after Forge's {@code pre(TYPE)} let the element through.
     *
     * @return a {@link HudCache} mode; on {@link HudCache#REPLAY} the caller fires {@code post(TYPE)} and returns
     */
    public static int status(HudCache.Element element, int width, int height) {
        if (!HudCache.active() || mc.thePlayer == null || mc.playerController == null) return HudCache.LIVE;
        Entity view = mc.getRenderViewEntity();
        switch (element) {
            case HEALTH: return health(view, width, height);
            case ARMOR: return armor(view, width, height);
            case FOOD: return food(view, width, height);
            case MOUNT: return mount(view, width, height);
            case AIR: return air(view, width, height);
            case EXPERIENCE: return experience(width, height);
            case JUMPBAR: return jumpBar(width, height);
            default: return HudCache.LIVE;
        }
    }

    /** Called right before Forge's {@code post(TYPE)}. */
    public static void statusEnd(HudCache.Element element) {
        sawEnd(element);
        HudCache.end(element);
    }

    private static int health(Entity view, int width, int height) {
        if (!(view instanceof EntityPlayer)) return HudCache.LIVE;
        EntityPlayer player = (EntityPlayer) view;
        IAttributeInstance attribute = player.getEntityAttribute(SharedMonsterAttributes.maxHealth);
        if (attribute == null) return HudCache.LIVE;
        int health = MathHelper.ceiling_float_int(player.getHealth());
        float absorb = player.getAbsorptionAmount();
        float max = (float) attribute.getAttributeValue();
        // Same rows as GuiIngameForge.renderHealth: they stack upwards and squeeze together.
        int rows = Math.max(1, MathHelper.ceiling_float_int((max + absorb) / 2.0F / 10.0F));
        int rowHeight = Math.max(10 - (rows - 2), 3);
        int left = width / 2 - 91, top = height - GuiIngameForge.left_height;
        long key = HudCache.mix(HudCache.KEY_SEED, player);
        key = HudCache.mix(key, health);
        key = bits(key, absorb);
        key = bits(key, max);
        key = HudCache.mix(key, GuiIngameForge.left_height);
        key = HudCache.mix(key, (player.isPotionActive(Potion.poison) ? 1 : 0) | (player.isPotionActive(Potion.wither) ? 2 : 0)
                | (mc.theWorld != null && mc.theWorld.getWorldInfo().isHardcoreModeEnabled() ? 4 : 0));
        // Regeneration lifts a heart by 2, low health shakes one down by 1.
        int y0 = top - (rows - 1) * rowHeight - 3;
        return begin(HudCache.Element.HEALTH, key, left - 1, y0, 84, top + 11 - y0);
    }

    private static int armor(Entity view, int width, int height) {
        if (!(view instanceof EntityPlayer)) return HudCache.LIVE;
        int level = ForgeHooks.getTotalArmorValue(mc.thePlayer);
        if (level <= 0) return HudCache.LIVE; // nothing drawn, nothing to save
        int left = width / 2 - 91, top = height - GuiIngameForge.left_height;
        long key = HudCache.mix(HudCache.KEY_SEED, mc.thePlayer);
        key = HudCache.mix(key, level);
        key = HudCache.mix(key, GuiIngameForge.left_height);
        return begin(HudCache.Element.ARMOR, key, left - 1, top - 1, 84, 11);
    }

    private static int food(Entity view, int width, int height) {
        if (!(view instanceof EntityPlayer)) return HudCache.LIVE;
        EntityPlayer player = (EntityPlayer) view;
        int level = mc.thePlayer.getFoodStats().getFoodLevel();
        boolean starving = player.getFoodStats().getSaturationLevel() <= 0.0F;
        boolean hunger = mc.thePlayer.isPotionActive(Potion.hunger);
        int left = width / 2 + 91, top = height - GuiIngameForge.right_height;
        long key = HudCache.mix(HudCache.KEY_SEED, player);
        key = HudCache.mix(key, level);
        key = HudCache.mix(key, (starving ? 1 : 0) | (hunger ? 2 : 0));
        key = HudCache.mix(key, GuiIngameForge.right_height);
        // Icons run leftwards from the right edge; an empty saturation shakes them by one.
        return begin(HudCache.Element.FOOD, key, left - 82, top - 2, 84, 13);
    }

    private static int mount(Entity view, int width, int height) {
        if (!(view instanceof EntityPlayer)) return HudCache.LIVE;
        Entity ridden = ((EntityPlayer) view).ridingEntity;
        if (!(ridden instanceof EntityLivingBase)) return HudCache.LIVE;
        EntityLivingBase mount = (EntityLivingBase) ridden;
        int health = (int) Math.ceil(mount.getHealth());
        float max = mount.getMaxHealth();
        int hearts = Math.min(30, (int) (max + 0.5F) / 2);
        if (hearts <= 0) return HudCache.LIVE;
        int rows = (hearts + 9) / 10;
        int left = width / 2 + 91, top = height - GuiIngameForge.right_height;
        long key = HudCache.mix(HudCache.KEY_SEED, view);
        key = HudCache.mix(key, mount);
        key = HudCache.mix(key, health);
        key = bits(key, max);
        key = HudCache.mix(key, GuiIngameForge.right_height);
        int y0 = top - (rows - 1) * 10 - 1;
        return begin(HudCache.Element.MOUNT, key, left - 82, y0, 84, top + 10 - y0);
    }

    private static int air(Entity view, int width, int height) {
        if (!(view instanceof EntityPlayer)) return HudCache.LIVE;
        EntityPlayer player = (EntityPlayer) view;
        if (!player.isInsideOfMaterial(Material.water)) return HudCache.LIVE; // nothing drawn
        int left = width / 2 + 91, top = height - GuiIngameForge.right_height;
        long key = HudCache.mix(HudCache.KEY_SEED, player);
        key = HudCache.mix(key, player.getAir());
        key = HudCache.mix(key, GuiIngameForge.right_height);
        return begin(HudCache.Element.AIR, key, left - 82, top - 1, 84, 11);
    }

    private static int experience(int width, int height) {
        if (!mc.playerController.gameIsSurvivalOrAdventure()) return HudCache.LIVE; // nothing drawn
        boolean hide = hideLevel();
        float experience = hide ? 0.0F : mc.thePlayer.experience;
        int level = hide ? 0 : mc.thePlayer.experienceLevel;
        int cap = mc.thePlayer.xpBarCap();
        long key = HudCache.mix(HudCache.KEY_SEED, mc.thePlayer);
        key = HudCache.mix(key, cap > 0 ? (int) (experience * 183.0F) : -1);
        key = HudCache.mix(key, level);
        // Bar at height - 29, level text at height - 35 with a one-pixel outline.
        return begin(HudCache.Element.EXPERIENCE, key, width / 2 - 92, height - 37, 185, 15);
    }

    private static int jumpBar(int width, int height) {
        long key = HudCache.mix(HudCache.KEY_SEED, mc.thePlayer);
        key = HudCache.mix(key, (int) (mc.thePlayer.getHorseJumpPower() * 183.0F));
        return begin(HudCache.Element.JUMPBAR, key, width / 2 - 92, height - 30, 185, 7);
    }

    /** NickHider can hide the experience level; the bar then shows what MixinGuiIngameForge feeds it. */
    private static boolean hideLevel() {
        if (Myau.moduleManager == null) return false;
        NickHider hider = (NickHider) Myau.moduleManager.modules.get(NickHider.class);
        return hider != null && hider.isEnabled() && hider.level.getValue();
    }

    // ── Hotbar ───────────────────────────────────────────────────────────────────────────

    private static int liveMask;
    private static boolean offhandLive, drawingLive;
    private static EntityPlayer hotbarPlayer;
    private static ScaledResolution hotbarRes;
    private static float hotbarPartialTicks;

    /** Before vanilla's {@code GuiIngame.renderTooltip} (not for the spectator menu). */
    public static int hotbarBegin(ScaledResolution res, float partialTicks) {
        liveMask = 0;
        offhandLive = false;
        if (!HudCache.active() || mc.playerController == null) return HudCache.LIVE;
        Entity view = mc.getRenderViewEntity();
        if (!(view instanceof EntityPlayer)) return HudCache.LIVE; // vanilla draws nothing then
        EntityPlayer player = (EntityPlayer) view;
        int sw = res.getScaledWidth(), sh = res.getScaledHeight();
        long key = HudCache.mix(HudCache.KEY_SEED, player);
        key = HudCache.mix(key, player.inventory.currentItem);
        int mask = 0;
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.inventory.mainInventory[i];
            key = stack(key, stack);
            if (live(stack)) mask |= 1 << i;
        }
        // The extra hand of the cross-version layer, drawn at the end of renderTooltip.
        ItemStack offhand = ViaOffhandHud.visibleStack();
        key = stack(HudCache.mix(key, offhand != null ? 1 : 0), offhand);
        boolean offLive = live(offhand);
        key = HudCache.mix(key, mask);
        key = HudCache.mix(key, offLive ? 1 : 0);
        key = HudCache.mix(key, sw);
        key = HudCache.mix(key, sh);
        // Hotbar 182 wide plus the selection frame, and the extra hand's 29-wide slot on the left.
        int mode = begin(HudCache.Element.HOTBAR, key, sw / 2 - 122, sh - 25, 216, 26);
        if (mode != HudCache.LIVE) {
            liveMask = mask;
            offhandLive = offLive;
            hotbarPlayer = player;
            hotbarRes = res;
            hotbarPartialTicks = partialTicks;
        }
        return mode;
    }

    /** Right before {@code post(HOTBAR)}: closes the recording and draws the live items over it. */
    public static void hotbarEnd(GuiIngame gui) {
        sawEnd(HudCache.Element.HOTBAR);
        if (!HudCache.recording(HudCache.Element.HOTBAR)) return;
        HudCache.end(HudCache.Element.HOTBAR);
        drawLiveHotbar(gui);
    }

    /** From {@code renderHotbarItem}'s head: leave live items out of the cached image. */
    public static boolean skipHotbarItem(int index) {
        return !drawingLive && (liveMask & (1 << index)) != 0 && HudCache.recording(HudCache.Element.HOTBAR);
    }

    /** From the extra-hand slot: draw only its frame into the cached image, the item comes live. */
    public static boolean offhandLiveWhileRecording() {
        return offhandLive && HudCache.recording(HudCache.Element.HOTBAR);
    }

    /** Glinting and bouncing items over the cached hotbar, in vanilla's own item state. */
    public static void drawLiveHotbar(GuiIngame gui) {
        if ((liveMask == 0 && !offhandLive) || hotbarRes == null || hotbarPlayer == null) return;
        int sw = hotbarRes.getScaledWidth(), sh = hotbarRes.getScaledHeight();
        int drawn = 0;
        drawingLive = true;
        try {
            if (liveMask != 0) {
                GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
                GlStateManager.enableRescaleNormal();
                GlStateManager.enableBlend();
                GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
                RenderHelper.enableGUIStandardItemLighting();
                IAccessorGuiIngame accessor = (IAccessorGuiIngame) gui;
                for (int j = 0; j < 9; j++) {
                    if ((liveMask & (1 << j)) == 0) continue;
                    accessor.callRenderHotbarItem(j, sw / 2 - 90 + j * 20 + 2, sh - 16 - 3, hotbarPartialTicks, hotbarPlayer);
                    drawn++;
                }
                RenderHelper.disableStandardItemLighting();
                GlStateManager.disableRescaleNormal();
                GlStateManager.disableBlend();
            }
            if (offhandLive) {
                ViaOffhandHud.renderItem(hotbarRes);
                drawn++;
            }
        } finally {
            drawingLive = false;
        }
        HudCache.countLive(drawn);
    }

    // ── Held item name ───────────────────────────────────────────────────────────────────

    /** At the head of {@code renderToolHightlight}, after the glass dock had its say. */
    public static int heldNameBegin(GuiIngame gui, ScaledResolution res) {
        if (!HudCache.active() || mc.playerController == null) return HudCache.LIVE;
        if (!mc.gameSettings.heldItemTooltips || mc.playerController.isSpectator()) return HudCache.LIVE;
        IAccessorGuiIngame accessor = (IAccessorGuiIngame) gui;
        int ticks = accessor.getRemainingHighlightTicks();
        ItemStack stack = accessor.getHighlightingItemStack();
        if (ticks <= 0 || stack == null) return HudCache.LIVE; // nothing drawn
        int sw = res.getScaledWidth(), sh = res.getScaledHeight();
        int y = sh - 59;
        if (!mc.playerController.shouldDrawHUD()) y += 14;
        // The fade follows remainingHighlightTicks, so the name is redrawn once per tick.
        long key = HudCache.mix(HudCache.KEY_SEED, gui.getUpdateCounter());
        key = HudCache.mix(key, stack);
        key = HudCache.mix(key, ticks);
        key = HudCache.mix(key, y);
        key = HudCache.mix(key, sw);
        return begin(HudCache.Element.HELD_NAME, key, 0, y - 2, sw, 13);
    }

    /** At the return of {@code renderToolHightlight}. */
    public static void heldNameEnd() {
        sawEnd(HudCache.Element.HELD_NAME);
        HudCache.end(HudCache.Element.HELD_NAME);
    }

    // ── Scoreboard ───────────────────────────────────────────────────────────────────────

    /** At the head of {@code GuiIngame.renderScoreboard}. */
    public static int scoreboardBegin(ScoreObjective objective, ScaledResolution res) {
        if (!HudCache.active() || objective == null) return HudCache.LIVE;
        int sw = res.getScaledWidth(), sh = res.getScaledHeight();
        // At most 15 lines of 9 centred a third below the middle, plus the title row:
        // from height/2 - 6n - 10 down to height/2 + 3n.
        int y0 = Math.max(0, sh / 2 - 102), y1 = Math.min(sh, sh / 2 + 47);
        long key = HudCache.mix(HudCache.KEY_SEED, objective);
        key = HudCache.mix(key, sw);
        key = HudCache.mix(key, sh);
        return begin(HudCache.Element.SCOREBOARD, key, 0, y0, sw, y1 - y0);
    }

    /** At the return of {@code renderScoreboard}. */
    public static void scoreboardEnd() {
        sawEnd(HudCache.Element.SCOREBOARD);
        HudCache.end(HudCache.Element.SCOREBOARD);
    }

    /**
     * Vanilla draws the sidebar text with alpha 0x20 while blending is off: opaque on screen,
     * but 0x20 would be written into the cached image. Opaque white looks the same on screen.
     */
    public static int scoreboardTextColor(int color) {
        return HudCache.recording(HudCache.Element.SCOREBOARD) ? 0xFFFFFFFF : color;
    }

    // ── Chat ─────────────────────────────────────────────────────────────────────────────

    private static float chatX, chatY;

    /** Where Forge's Chat event put the chat this frame (the translate in {@code renderChat}). */
    public static void chatOrigin(float x, float y) {
        chatX = x;
        chatY = y;
    }

    /** Instead of {@code drawChat}: the closed chat while it shows lines. */
    public static int chatBegin(GuiNewChat chat, int updateCounter) {
        sawEnd(HudCache.Element.CHAT); // opened and closed in the same redirect
        if (!HudCache.active() || chat.getChatOpen()) return HudCache.LIVE;
        GameSettings settings = mc.gameSettings;
        if (settings.chatVisibility == EntityPlayer.EnumChatVisibility.HIDDEN) return HudCache.LIVE;
        IAccessorGuiNewChat accessor = (IAccessorGuiNewChat) chat;
        List<ChatLine> lines = accessor.getDrawnChatLines();
        int scroll = accessor.getScrollPos();
        if (lines.isEmpty() || scroll < 0 || scroll >= lines.size()) return HudCache.LIVE;
        ChatLine newest = lines.get(scroll);
        // Closed chat shows a line for 200 ticks; when the newest is gone nothing is drawn.
        if (newest == null || updateCounter - newest.getUpdatedCounter() >= 200) return HudCache.LIVE;

        float scale = chat.getChatScale();
        int width = MathHelper.ceiling_float_int((float) chat.getChatWidth() / scale);
        int count = chat.getLineCount();
        // drawChat: translate(2, 20), scale, rows of 9 upwards from 0, background width + 4.
        int x0 = MathHelper.floor_float(chatX + 2.0F) - 2;
        int x1 = MathHelper.ceiling_float_int(chatX + 2.0F + (width + 6) * scale) + 2;
        int y0 = MathHelper.floor_float(chatY + 20.0F - count * 9 * scale) - 2;
        int y1 = MathHelper.ceiling_float_int(chatY + 20.0F + scale) + 2;

        long key = HudCache.mix(HudCache.KEY_SEED, newest);
        key = HudCache.mix(key, lines.size());
        key = HudCache.mix(key, scroll);
        key = bits(key, settings.chatOpacity);
        key = bits(key, settings.chatScale);
        key = bits(key, settings.chatWidth);
        key = bits(key, settings.chatHeightUnfocused);
        key = HudCache.mix(key, settings.chatVisibility.ordinal());
        key = bits(key, chatX);
        key = bits(key, chatY);
        key = HudCache.mix(key, mc.fontRendererObj != null && mc.fontRendererObj.getUnicodeFlag() ? 1 : 0);
        return begin(HudCache.Element.CHAT, key, x0, y0, x1 - x0, y1 - y0);
    }
}
