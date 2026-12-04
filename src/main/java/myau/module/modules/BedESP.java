package myau.module.modules;

import myau.Myau;
import myau.event.EventTarget;
import myau.events.Render3DEvent;
import myau.mixin.IAccessorRenderManager;
import myau.module.Module;
import myau.util.RenderUtil;
import myau.property.properties.*;
import myau.property.properties.BooleanProperty;
import myau.property.properties.ModeProperty;
import net.minecraft.block.BlockBed;
import net.minecraft.block.BlockBed.EnumPartType;
import net.minecraft.block.BlockObsidian;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;

import java.awt.*;
import java.util.Arrays;
import java.util.concurrent.CopyOnWriteArraySet;

public class BedESP extends Module {
    private static final Minecraft mc = Minecraft.getMinecraft();
    public final CopyOnWriteArraySet<BlockPos> beds = new CopyOnWriteArraySet<>();
    public final ModeProperty mode = new ModeProperty("mode", 0, new String[]{"DEFAULT", "FULL"});
    public final ModeProperty color = new ModeProperty("color", 0, new String[]{"CUSTOM", "HUD"});
    public final ColorProperty customColor;
    public final PercentProperty opacity;
    public final BooleanProperty outline;
    public final BooleanProperty obsidian;

    private Color getColor() {
        switch (this.color.getValue()) {
            case 0:
                return new Color(this.customColor.getValue());
            case 1:
                return ((HUD) Myau.moduleManager.modules.get(HUD.class)).getColor(System.currentTimeMillis());
            default:
                return new Color(-1);
        }
    }

    private void drawObsidianBox(AxisAlignedBB axisAlignedBB) {
        if (this.outline.getValue()) {
            RenderUtil.drawBoundingBox(axisAlignedBB, 170, 0, 170, 255, 1.5F);
        }
        RenderUtil.drawFilledBox(axisAlignedBB, 170, 0, 170);
    }

    private void drawObsidian(BlockPos blockPos) {
        if (this.outline.getValue()) {
            RenderUtil.drawBlockBoundingBox(blockPos, 1.0, 170, 0, 170, 255, 1.5F);
        }
        RenderUtil.drawBlockBox(
                blockPos, 1.0, 170, 0, 170
        );
    }

    public BedESP() {
        super("BedESP", false);
        this.customColor = new ColorProperty("custom-color", (int) 8085714755840333141L, () -> this.color.getValue() == 0);
        this.opacity = new PercentProperty("opacity", 25);
        this.outline = new BooleanProperty("outline", false);
        this.obsidian = new BooleanProperty("obsidian", true);
    }

    public double getHeight() {
        return this.mode.getValue() == 1 ? 1.0 : 0.5625;
    }

    // ── Per-tick layout: which boxes to draw, in the order they are drawn ──
    // Each record: kind (0 obsidian, 1 bed), minX, minY, minZ, maxX, maxY, maxZ (maxY of a bed
    // is filled in at draw time from the mode). Blocks change at most once a tick.
    private double[] layout = new double[7 * 32];
    private int layoutCount;
    private Object layoutWorld;
    private long layoutTime = Long.MIN_VALUE;
    private int layoutBeds = -1;
    private boolean layoutObsidian;

    private void addRecord(int kind, double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        int need = (this.layoutCount + 1) * 7;
        if (this.layout.length < need) this.layout = Arrays.copyOf(this.layout, need * 2);
        int o = this.layoutCount * 7;
        this.layout[o] = kind;
        this.layout[o + 1] = minX;
        this.layout[o + 2] = minY;
        this.layout[o + 3] = minZ;
        this.layout[o + 4] = maxX;
        this.layout[o + 5] = maxY;
        this.layout[o + 6] = maxZ;
        this.layoutCount++;
    }

    private static final EnumFacing[] OBSIDIAN_SIDES = {EnumFacing.UP, EnumFacing.NORTH, EnumFacing.EAST, EnumFacing.SOUTH, EnumFacing.WEST};

    private void rebuildLayout() {
        this.layoutCount = 0;
        boolean obsidian = this.obsidian.getValue();
        for (BlockPos blockPos : this.beds) {
            IBlockState state = mc.theWorld.getBlockState(blockPos);
            if (state.getBlock() instanceof BlockBed && state.getValue(BlockBed.PART) == EnumPartType.HEAD) {
                BlockPos opposite = blockPos.offset(state.getValue(BlockBed.FACING).getOpposite());
                IBlockState oppositeState = mc.theWorld.getBlockState(opposite);
                if (oppositeState.getBlock() instanceof BlockBed && oppositeState.getValue(BlockBed.PART) == EnumPartType.FOOT) {
                    if (obsidian) {
                        for (EnumFacing facing : OBSIDIAN_SIDES) {
                            BlockPos offsetX = blockPos.offset(facing);
                            BlockPos offsetZ = opposite.offset(facing);
                            boolean xObsidian = mc.theWorld.getBlockState(offsetX).getBlock() instanceof BlockObsidian;
                            boolean zObsidian = mc.theWorld.getBlockState(offsetZ).getBlock() instanceof BlockObsidian;
                            if (xObsidian && zObsidian) {
                                this.addRecord(0,
                                        Math.min(offsetX.getX(), offsetZ.getX()),
                                        offsetX.getY(),
                                        Math.min(offsetX.getZ(), offsetZ.getZ()),
                                        Math.max((double) offsetX.getX() + 1.0, (double) offsetZ.getX() + 1.0),
                                        (double) offsetX.getY() + 1.0,
                                        Math.max((double) offsetX.getZ() + 1.0, (double) offsetZ.getZ() + 1.0));
                            } else if (xObsidian) {
                                this.addRecord(0, offsetX.getX(), offsetX.getY(), offsetX.getZ(),
                                        offsetX.getX() + 1.0, offsetX.getY() + 1.0, offsetX.getZ() + 1.0);
                            } else if (zObsidian) {
                                this.addRecord(0, offsetZ.getX(), offsetZ.getY(), offsetZ.getZ(),
                                        offsetZ.getX() + 1.0, offsetZ.getY() + 1.0, offsetZ.getZ() + 1.0);
                            }
                        }
                    }
                    this.addRecord(1,
                            Math.min(blockPos.getX(), opposite.getX()),
                            blockPos.getY(),
                            Math.min(blockPos.getZ(), opposite.getZ()),
                            Math.max((double) blockPos.getX() + 1.0, (double) opposite.getX() + 1.0),
                            blockPos.getY(),
                            Math.max((double) blockPos.getZ() + 1.0, (double) opposite.getZ() + 1.0));
                }
            } else {
                this.beds.remove(blockPos);
            }
        }
    }

    @EventTarget
    public void onRender3D(Render3DEvent event) {
        if (this.isEnabled()) {
            long time = mc.theWorld.getTotalWorldTime();
            if (this.layoutWorld != mc.theWorld || this.layoutTime != time || this.layoutBeds != this.beds.size()
                    || this.layoutObsidian != this.obsidian.getValue()) {
                this.rebuildLayout();
                this.layoutWorld = mc.theWorld;
                this.layoutTime = time;
                this.layoutBeds = this.beds.size();
                this.layoutObsidian = this.obsidian.getValue();
            }
            if (this.layoutCount == 0) return;
            double rx = ((IAccessorRenderManager) mc.getRenderManager()).getRenderPosX();
            double ry = ((IAccessorRenderManager) mc.getRenderManager()).getRenderPosY();
            double rz = ((IAccessorRenderManager) mc.getRenderManager()).getRenderPosZ();
            double height = this.getHeight();
            boolean outline = this.outline.getValue();
            RenderUtil.enableRenderState();
            Tessellator tessellator = Tessellator.getInstance();
            WorldRenderer worldRenderer = tessellator.getWorldRenderer();
            // Without outlines every box is a filled box with the same state: one draw call,
            // same vertices in the same order as the separate draws.
            if (!outline) worldRenderer.begin(7, DefaultVertexFormats.POSITION_COLOR);
            for (int i = 0; i < this.layoutCount; i++) {
                int o = i * 7;
                boolean bed = this.layout[o] != 0;
                double minX = this.layout[o + 1] - rx, minY = this.layout[o + 2] - ry, minZ = this.layout[o + 3] - rz;
                double maxX = this.layout[o + 4] - rx, maxY = (bed ? this.layout[o + 5] + height : this.layout[o + 5]) - ry, maxZ = this.layout[o + 6] - rz;
                int r = 170, g = 0, b = 170;
                if (bed) {
                    Color color = this.getColor();
                    r = color.getRed();
                    g = color.getGreen();
                    b = color.getBlue();
                }
                if (outline) {
                    AxisAlignedBB box = new AxisAlignedBB(minX, minY, minZ, maxX, maxY, maxZ);
                    if (bed) RenderUtil.drawBoundingBox(box, r, g, b, 255, 1.5F);
                    else RenderUtil.drawBoundingBox(box, 170, 0, 170, 255, 1.5F);
                    RenderUtil.drawFilledBox(box, r, g, b);
                } else {
                    RenderUtil.addFilledBox(worldRenderer, minX, minY, minZ, maxX, maxY, maxZ, r, g, b, 63);
                }
            }
            if (!outline) tessellator.draw();
            RenderUtil.disableRenderState();
        }
    }

    @Override
    public void onEnabled() {
        if (mc.renderGlobal != null) {
            mc.renderGlobal.loadRenderers();
        }
    }
}
