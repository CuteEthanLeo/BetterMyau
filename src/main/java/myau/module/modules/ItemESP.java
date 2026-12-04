package myau.module.modules;

import myau.enums.ChatColors;
import myau.event.EventTarget;
import myau.events.Render3DEvent;
import myau.mixin.IAccessorRenderManager;
import myau.module.Module;
import myau.util.RenderUtil;
import myau.util.TeamUtil;
import myau.property.properties.BooleanProperty;
import myau.property.properties.PercentProperty;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.AxisAlignedBB;

import java.awt.*;
import java.util.Objects;

public class ItemESP extends Module {
    private static final Minecraft mc = Minecraft.getMinecraft();
    public final PercentProperty opacity = new PercentProperty("opacity", 25);
    public final BooleanProperty outline = new BooleanProperty("outline", false);
    public final BooleanProperty itemCount = new BooleanProperty("item-count", true);
    public final BooleanProperty autoScale = new BooleanProperty("auto-scale", true);
    public final BooleanProperty emeralds = new BooleanProperty("emeralds", true);
    public final BooleanProperty diamonds = new BooleanProperty("diamonds", true);
    public final BooleanProperty goldd = new BooleanProperty("gold", true);
    public final BooleanProperty iron = new BooleanProperty("iron", true);

    private boolean shouldHighlightItem(int itemId) {
        return this.emeralds.getValue() && this.isEmeraldItem(itemId)
                || this.diamonds.getValue() && this.isDiamondItem(itemId)
                || this.goldd.getValue() && this.isGoldItem(itemId)
                || this.iron.getValue() && this.isIronItem(itemId);
    }

    private boolean isEmeraldItem(int itemId) {
        Item item = Item.getItemById(itemId);
        Block block = Block.getBlockFromItem(item);
        return item == Items.emerald || block == Blocks.emerald_block || block == Blocks.emerald_ore;
    }

    private boolean isDiamondItem(int itemId) {
        Item item = Item.getItemById(itemId);
        Block block = Block.getBlockFromItem(item);
        return item == Items.diamond
                || item == Items.diamond_sword
                || item == Items.diamond_pickaxe
                || item == Items.diamond_shovel
                || item == Items.diamond_axe
                || item == Items.diamond_hoe
                || item == Items.diamond_helmet
                || item == Items.diamond_chestplate
                || item == Items.diamond_leggings
                || item == Items.diamond_boots
                || block == Blocks.diamond_block
                || block == Blocks.diamond_ore;
    }

    private boolean isGoldItem(int itemId) {
        Item item = Item.getItemById(itemId);
        Block block = Block.getBlockFromItem(item);
        return item == Items.gold_ingot || item == Items.gold_nugget || item == Items.golden_apple || block == Blocks.gold_block || block == Blocks.gold_ore;
    }

    private boolean isIronItem(int itemId) {
        Item item = Item.getItemById(itemId);
        Block block = Block.getBlockFromItem(item);
        return item == Items.iron_ingot || block == Blocks.iron_block || block == Blocks.iron_ore;
    }

    private Color getItemColor(int itemId) {
        if (this.isEmeraldItem(itemId)) {
            return new Color(ChatColors.GREEN.toAwtColor());
        } else if (this.isDiamondItem(itemId)) {
            return new Color(ChatColors.AQUA.toAwtColor());
        } else if (this.isGoldItem(itemId)) {
            return new Color(ChatColors.YELLOW.toAwtColor());
        } else {
            return this.isIronItem(itemId) ? new Color(ChatColors.WHITE.toAwtColor()) : new Color(ChatColors.GRAY.toAwtColor());
        }
    }

    private int getItemPriority(int itemId) {
        if (this.isEmeraldItem(itemId)) {
            return 4;
        } else if (this.isDiamondItem(itemId)) {
            return 3;
        } else if (this.isGoldItem(itemId)) {
            return 2;
        } else {
            return this.isIronItem(itemId) ? 1 : 0;
        }
    }

    public ItemESP() {
        super("ItemESP", false);
    }

    // ── Per-item-id classification, cached (it only changes with the settings) ──
    // value: 0 = not computed, else 1 + (highlight ? 8 : 0) + priority(0..4)
    private final byte[] classCache = new byte[32768];
    private int classSettings = -1;
    private static final String[] COUNT_TEXT = new String[257];

    private int classify(int itemId) {
        int settings = (this.emeralds.getValue() ? 1 : 0) | (this.diamonds.getValue() ? 2 : 0)
                | (this.goldd.getValue() ? 4 : 0) | (this.iron.getValue() ? 8 : 0);
        if (settings != this.classSettings) {
            java.util.Arrays.fill(this.classCache, (byte) 0);
            this.classSettings = settings;
        }
        if (itemId < 0 || itemId >= this.classCache.length) {
            return (this.shouldHighlightItem(itemId) ? 8 : 0) | this.getItemPriority(itemId);
        }
        int c = this.classCache[itemId];
        if (c == 0) {
            c = 1 + ((this.shouldHighlightItem(itemId) ? 8 : 0) | this.getItemPriority(itemId));
            this.classCache[itemId] = (byte) c;
        }
        return c - 1;
    }

    private static String countText(int count) {
        if (count >= 0 && count < COUNT_TEXT.length) {
            String s = COUNT_TEXT[count];
            if (s == null) COUNT_TEXT[count] = s = Integer.toString(count);
            return s;
        }
        return Integer.toString(count);
    }

    // ── Per-frame grouping without allocation: an open-addressing table over (id, block x/y/z) ──
    private int groupCount;
    private int[] gId = new int[64], gIx = new int[64], gIy = new int[64], gIz = new int[64], gCount = new int[64], gPriority = new int[64];
    private double[] gX = new double[64], gY = new double[64], gZ = new double[64];
    private int[] table = new int[128];
    private int[] order = new int[64];

    private void ensureGroups(int n) {
        if (this.gId.length >= n) return;
        int size = Math.max(n, this.gId.length * 2);
        this.gId = java.util.Arrays.copyOf(this.gId, size);
        this.gIx = java.util.Arrays.copyOf(this.gIx, size);
        this.gIy = java.util.Arrays.copyOf(this.gIy, size);
        this.gIz = java.util.Arrays.copyOf(this.gIz, size);
        this.gCount = java.util.Arrays.copyOf(this.gCount, size);
        this.gPriority = java.util.Arrays.copyOf(this.gPriority, size);
        this.gX = java.util.Arrays.copyOf(this.gX, size);
        this.gY = java.util.Arrays.copyOf(this.gY, size);
        this.gZ = java.util.Arrays.copyOf(this.gZ, size);
        this.order = java.util.Arrays.copyOf(this.order, size);
    }

    /** Adds an item to the group with the same id and block position (the first one seen keeps its position). */
    private void addToGroup(int itemId, int priority, double x, double y, double z, int count) {
        int ix = (int) x, iy = (int) y, iz = (int) z;
        int mask = this.table.length - 1;
        int h = ((itemId * 31 + ix) * 31 + iy) * 31 + iz;
        h ^= h >>> 16;
        int slot = h & mask;
        while (true) {
            int g = this.table[slot] - 1;
            if (g < 0) break;
            if (this.gId[g] == itemId && this.gIx[g] == ix && this.gIy[g] == iy && this.gIz[g] == iz) {
                this.gCount[g] += count;
                return;
            }
            slot = (slot + 1) & mask;
        }
        int g = this.groupCount++;
        this.ensureGroups(this.groupCount);
        this.gId[g] = itemId;
        this.gIx[g] = ix;
        this.gIy[g] = iy;
        this.gIz[g] = iz;
        this.gX[g] = x;
        this.gY[g] = y;
        this.gZ[g] = z;
        this.gCount[g] = count;
        this.gPriority[g] = priority;
        this.table[slot] = g + 1;
        if (this.groupCount * 2 > this.table.length) this.rehash();
    }

    private void rehash() {
        this.table = new int[this.table.length * 2];
        int mask = this.table.length - 1;
        for (int g = 0; g < this.groupCount; g++) {
            int h = ((this.gId[g] * 31 + this.gIx[g]) * 31 + this.gIy[g]) * 31 + this.gIz[g];
            h ^= h >>> 16;
            int slot = h & mask;
            while (this.table[slot] != 0) slot = (slot + 1) & mask;
            this.table[slot] = g + 1;
        }
    }

    @EventTarget
    public void onRender(Render3DEvent event) {
        if (this.isEnabled()) {
            this.groupCount = 0;
            java.util.Arrays.fill(this.table, 0);
            java.util.List<Entity> entities = TeamUtil.getRenderEntitiesSorted();
            for (int e = 0; e < entities.size(); e++) {
                Entity entity = entities.get(e);
                // Type first: the frustum test is the expensive part and most entities are not items.
                if (entity instanceof EntityItem
                        && entity.ticksExisted >= 3
                        && (entity.ignoreFrustumCheck || RenderUtil.isInViewFrustum(entity.getEntityBoundingBox(), 0.125))) {
                    EntityItem entityItem = (EntityItem) entity;
                    ItemStack stack = entityItem.getEntityItem();
                    if (stack.stackSize > 0) {
                        int itemId = Item.getIdFromItem(stack.getItem());
                        int cls = this.classify(itemId);
                        if ((cls & 8) != 0) {
                            double x = RenderUtil.lerpDouble(entityItem.posX, entityItem.lastTickPosX, event.getPartialTicks());
                            double y = RenderUtil.lerpDouble(entityItem.posY, entityItem.lastTickPosY, event.getPartialTicks());
                            double z = RenderUtil.lerpDouble(entityItem.posZ, entityItem.lastTickPosZ, event.getPartialTicks());
                            this.addToGroup(itemId, cls & 7, x, y, z, stack.stackSize);
                        }
                    }
                }
            }
            if (this.groupCount == 0) return;
            // Stable sort by priority (lowest first), keeping first-seen order within a priority.
            int n = 0;
            for (int p = 0; p <= 4; p++) {
                for (int g = 0; g < this.groupCount; g++) {
                    if (this.gPriority[g] == p) this.order[n++] = g;
                }
            }
            double renderX = ((IAccessorRenderManager) mc.getRenderManager()).getRenderPosX();
            double renderY = ((IAccessorRenderManager) mc.getRenderManager()).getRenderPosY();
            double renderZ = ((IAccessorRenderManager) mc.getRenderManager()).getRenderPosZ();
            Entity view = mc.getRenderViewEntity();
            for (int k = 0; k < n; k++) {
                int g = this.order[k];
                Color itemColor = this.colorFor(this.gPriority[g], this.gId[g]);
                double x = this.gX[g] - renderX;
                double y = this.gY[g] - renderY;
                double z = this.gZ[g] - renderZ;
                double distance = view.getDistance(this.gX[g], this.gY[g], this.gZ[g]);
                double scale = 0.5 + 0.375 * ((Math.max(6.0, this.autoScale.getValue() ? distance : 6.0) - 6.0) / 28.0);
                AxisAlignedBB axisAlignedBB = new AxisAlignedBB(x - scale * 0.5, y, z - scale * 0.5, x + scale * 0.5, y + scale, z + scale * 0.5);
                RenderUtil.enableRenderState();
                if (this.opacity.getValue() > 0) {
                    RenderUtil.drawFilledBox(
                            axisAlignedBB, itemColor.getRed(), itemColor.getGreen(), itemColor.getBlue()
                    );
                    GlStateManager.resetColor();
                }
                if (this.outline.getValue()) {
                    RenderUtil.drawBoundingBox(axisAlignedBB, itemColor.getRed(), itemColor.getGreen(), itemColor.getBlue(), 255, 1.5F);
                    GlStateManager.resetColor();
                }
                RenderUtil.disableRenderState();
                if (this.itemCount.getValue()) {
                    GlStateManager.pushMatrix();
                    GlStateManager.translate(x, y + scale * 0.5, z);
                    GlStateManager.rotate(mc.getRenderManager().playerViewY * -1.0F, 0.0F, 1.0F, 0.0F);
                    float flip = mc.gameSettings.thirdPersonView == 2 ? -1.0F : 1.0F;
                    GlStateManager.rotate(mc.getRenderManager().playerViewX, flip, 0.0F, 0.0F);
                    double fontScale = -0.04375 - 0.0328125 * ((Math.max(6.0, this.autoScale.getValue() ? distance : 6.0) - 6.0) / 28.0);
                    GlStateManager.scale(fontScale, fontScale, 1.0);
                    GlStateManager.disableDepth();
                    String countText = countText(this.gCount[g]);
                    RenderUtil.drawOutlinedString(
                            countText,
                            ((float) mc.fontRendererObj.getStringWidth(countText) / 2.0F - 0.5F) * -1.0F,
                            ((float) (mc.fontRendererObj.FONT_HEIGHT / 2) - 0.5F) * -1.0F
                    );
                    GlStateManager.enableDepth();
                    GlStateManager.resetColor();
                    GlStateManager.popMatrix();
                }
            }
        }
    }

    private static final Color EMERALD = new Color(ChatColors.GREEN.toAwtColor()), DIAMOND = new Color(ChatColors.AQUA.toAwtColor()),
            GOLD = new Color(ChatColors.YELLOW.toAwtColor()), IRON = new Color(ChatColors.WHITE.toAwtColor()),
            OTHER = new Color(ChatColors.GRAY.toAwtColor());

    /** Same colour as {@link #getItemColor}: the priority already tells which kind the item is. */
    private Color colorFor(int priority, int itemId) {
        switch (priority) {
            case 4: return EMERALD;
            case 3: return DIAMOND;
            case 2: return GOLD;
            case 1: return IRON;
            default: return OTHER;
        }
    }

    public static class ItemData {
        private final int hashCode;
        public final int itemId;
        public final double x;
        public final double y;
        public final double z;

        public ItemData(int id, double x, double y, double z) {
            this.itemId = id;
            this.x = x;
            this.y = y;
            this.z = z;
            this.hashCode = Objects.hash(id, (int) x, (int) y, (int) z);
        }

        @Override
        public boolean equals(Object object) {
            if (this == object) {
                return true;
            } else if (object != null && this.getClass() == object.getClass()) {
                ItemData itemData = (ItemData) object;
                return this.itemId == itemData.itemId && (int) this.x == (int) itemData.x && (int) this.y == (int) itemData.y && (int) this.z == (int) itemData.z;
            } else {
                return false;
            }
        }

        @Override
        public int hashCode() {
            return this.hashCode;
        }
    }
}
