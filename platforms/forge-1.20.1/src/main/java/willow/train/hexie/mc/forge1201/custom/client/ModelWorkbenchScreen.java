package willow.train.hexie.mc.forge1201.custom.client;

import com.mojang.blaze3d.systems.RenderSystem;
import java.awt.FileDialog;
import java.awt.Frame;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.PointerBuffer;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.workbench.CouplerTypeDirectory;
import willow.train.hexie.custom.workbench.ExternalModelImporter;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.CouplerSpec;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorDirection;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorMotionType;
import willow.train.hexie.custom.workbench.WorkbenchModels.DoorPreset;
import willow.train.hexie.custom.workbench.WorkbenchModels.Keyframe;
import willow.train.hexie.custom.workbench.WorkbenchModels.LampMode;
import willow.train.hexie.custom.workbench.WorkbenchModels.LampSpec;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.NodeType;
import willow.train.hexie.custom.workbench.WorkbenchModels.RenderLayer;
import willow.train.hexie.custom.workbench.WorkbenchModels.SceneConfig;
import willow.train.hexie.mc.forge1201.custom.CustomNetworkHandlers;
import willow.train.hexie.mc.forge1201.custom.ModelWorkbenchBlockEntity;
import willow.train.hexie.render.ActionGroupFrame;
import willow.train.hexie.render.InstanceParams;
import willow.train.hexie.render.ModelPartRef;
import willow.train.hexie.render.ProceduralMeshSpec;
import willow.train.hexie.render.RenderPose;
import willow.train.hexie.render.Viewport3DRequest;

/**
 * Authentic Blockbench Light-Theme ({@code themes/light.bbtheme}) 3D Model Workbench ("忘了") Screen:
 * <ul>
 *   <li>4-format external model importer ({@code .bbmodel}, {@code .obj}, {@code .json}, {@code .glb/.gltf})
 *       via native TinyFileDialogs/AWT + {@link ExternalModelImporter} + chunked upload over API-1.</li>
 *   <li>Hierarchical Outliner (roots, groups, cubes, imported meshes, collision boxes) with Move/Rotate/Scale tools,
 *       visibility/lock toggles, duplicate/delete, and STATIC vs DOOR keyframe playback preview.</li>
 *   <li>Live interactive 3D viewport rendered strictly through API-6 Channel D ({@link Viewport3DRequest}).</li>
 *   <li>ZERO {@code dev.hexie.renderer.*}, ZERO {@code VertexConsumer}.</li>
 * </ul>
 */
public final class ModelWorkbenchScreen extends Screen {
    private enum ToolMode { MOVE, ROTATE, SCALE }

    // Exact Blockbench official Light Theme (themes/light.bbtheme) palette
    private static final int BB_UI           = 0xF8FFFFFF;
    private static final int BB_BACK         = 0xF5F2F2F2;
    private static final int BB_DARK         = 0xFFE6E6E6;
    private static final int BB_BORDER       = 0xFFC8C8C8;
    private static final int BB_TEXT         = 0xFF343437;
    private static final int BB_TEXT_STRONG  = 0xFF111111;
    private static final int BB_DOOR_CYAN    = 0xFF1593B0;

    // Textured 9-slice widget & 32x32 icon atlas (256x128 RGBA PNG)
    private static final ResourceLocation WIDGETS_TEX =
            new ResourceLocation(HexieCore.MOD_ID, "textures/gui/workbench_widgets.png");
    private static final int WIDGETS_TEX_W = 256;
    private static final int WIDGETS_TEX_H = 128;
    private static final int PATCH_W = 24;
    private static final int PATCH_H = 16;
    private static final int PATCH_BORDER = 3;

    private static final int U_BTN_NORMAL          = 0,   V_BTN_NORMAL          = 0;
    private static final int U_BTN_HOVER           = 28,  V_BTN_HOVER           = 0;
    private static final int U_BTN_ACTIVE_CYAN     = 56,  V_BTN_ACTIVE_CYAN     = 0;
    private static final int U_BTN_ACTIVE_BLUE     = 84,  V_BTN_ACTIVE_BLUE     = 0;
    private static final int U_BTN_KEYFRAME_ACTIVE = 112, V_BTN_KEYFRAME_ACTIVE = 0;
    private static final int U_BTN_OUTLINE_CYAN    = 140, V_BTN_OUTLINE_CYAN    = 0;
    private static final int U_BTN_DANGER_HOVER    = 196, V_BTN_DANGER_HOVER    = 0;
    private static final int U_BTN_AXIS_X          = 0,   V_BTN_AXIS_X          = 20;
    private static final int U_BTN_AXIS_Y          = 28,  V_BTN_AXIS_Y          = 20;
    private static final int U_BTN_AXIS_Z          = 56,  V_BTN_AXIS_Z          = 20;
    private static final int U_PANEL_HEADER        = 84,  V_PANEL_HEADER        = 20;

    private static final int CONFIRM_DIALOG_W = 196;
    private static final int CONFIRM_DIALOG_H = 78;
    private static final int CONFIRM_HEADER_H = 18;

    private static final int ICON_SRC_SIZE      = 32;
    private static final int U_ICON_DOOR_PLUG   = 0;
    private static final int U_ICON_DOOR_SLIDE  = 32;
    private static final int U_ICON_DOOR_FOLD   = 64;
    private static final int U_ICON_FRAME_START = 96;
    private static final int U_ICON_FRAME_END   = 128;
    private static final int V_ICON_ROW         = 64;

    private enum WidgetSkin {
        NORMAL(U_BTN_NORMAL, V_BTN_NORMAL, U_BTN_HOVER, V_BTN_HOVER, BB_TEXT_STRONG),
        ACTIVE_CYAN(U_BTN_ACTIVE_CYAN, V_BTN_ACTIVE_CYAN, U_BTN_ACTIVE_CYAN, V_BTN_ACTIVE_CYAN, 0xFFFFFFFF),
        ACTIVE_BLUE(U_BTN_ACTIVE_BLUE, V_BTN_ACTIVE_BLUE, U_BTN_ACTIVE_BLUE, V_BTN_ACTIVE_BLUE, 0xFFFFFFFF),
        OUTLINE_CYAN(U_BTN_OUTLINE_CYAN, V_BTN_OUTLINE_CYAN, U_BTN_KEYFRAME_ACTIVE, V_BTN_KEYFRAME_ACTIVE, BB_DOOR_CYAN),
        KEYFRAME_ACTIVE(U_BTN_KEYFRAME_ACTIVE, V_BTN_KEYFRAME_ACTIVE, U_BTN_KEYFRAME_ACTIVE, V_BTN_KEYFRAME_ACTIVE, BB_DOOR_CYAN),
        DANGER(U_BTN_NORMAL, V_BTN_NORMAL, U_BTN_DANGER_HOVER, V_BTN_DANGER_HOVER, BB_TEXT_STRONG),
        AXIS_X(U_BTN_AXIS_X, V_BTN_AXIS_X, U_BTN_AXIS_X, V_BTN_AXIS_X, 0xFFFFFFFF),
        AXIS_Y(U_BTN_AXIS_Y, V_BTN_AXIS_Y, U_BTN_AXIS_Y, V_BTN_AXIS_Y, 0xFFFFFFFF),
        AXIS_Z(U_BTN_AXIS_Z, V_BTN_AXIS_Z, U_BTN_AXIS_Z, V_BTN_AXIS_Z, 0xFFFFFFFF);

        final int u, v, hoverU, hoverV, textColor;

        WidgetSkin(int u, int v, int hoverU, int hoverV, int textColor) {
            this.u = u;
            this.v = v;
            this.hoverU = hoverU;
            this.hoverV = hoverV;
            this.textColor = textColor;
        }
    }

    private final BlockPos anchorPos;
    private final SceneConfig initialConfig;
    private SceneConfig draft;
    private final Deque<SceneConfig> undoStack = new ArrayDeque<>();
    private final Deque<SceneConfig> redoStack = new ArrayDeque<>();

    private String selectedNodeId;
    private ToolMode toolMode = ToolMode.MOVE;
    /**
     * -1 = normal node transform, 0 = door start frame (0%), 1 = door end frame (100%),
     * 2 = folding door hinge axis, 3 = coupler pivot axis, 4 = coupler contact plane.
     */
    private int doorEditTarget = -1;
    private float doorPreviewProgress = 0.0f;
    private boolean doorPreviewPlaying = false;
    private boolean doorPreviewOpening = true;
    private boolean closeConfirmOpen = false;

    private int inspectorStartY = 158;
    private int inspectorRowStep = 17;

    private double camYawDeg = 225.0;
    private double camPitchDeg = 24.0;
    private double camDistance = 3.8;
    private boolean orbiting = false;
    private long previewRev = 1L;
    private String statusMessage = "";
    private volatile boolean fileDialogBusy = false;

    public ModelWorkbenchScreen(BlockPos anchorPos, SceneConfig initial) {
        super(Component.literal("模型工作台 · Blockbench Light"));
        this.anchorPos = anchorPos.immutable();
        this.initialConfig = initial != null ? initial : SceneConfig.EMPTY;
        this.draft = this.initialConfig;
        if (!draft.roots().isEmpty()) this.selectedNodeId = draft.roots().get(0).id();
    }

    private boolean hasUnsavedChanges() {
        return !draft.equals(initialConfig);
    }

    private void openCloseConfirm() {
        orbiting = false;
        closeConfirmOpen = true;
        rebuildWidgets();
    }

    private void dismissCloseConfirm() {
        closeConfirmOpen = false;
        rebuildWidgets();
    }

    private void closeWithoutSaving() {
        closeConfirmOpen = false;
        orbiting = false;
        super.onClose();
    }

    @Override
    protected void init() {
        clearWidgets();
        if (closeConfirmOpen) {
            int dx = (width - CONFIRM_DIALOG_W) / 2;
            int dy = (height - CONFIRM_DIALOG_H) / 2;
            int btnW = 54;
            int gap = 6;
            int btnH = 18;
            int rowX = dx + (CONFIRM_DIALOG_W - (btnW * 3 + gap * 2)) / 2;
            int rowY = dy + CONFIRM_DIALOG_H - btnH - 8;

            addRenderableWidget(new TexturedButton(
                    rowX, rowY, btnW, btnH,
                    Component.literal("保存"),
                    WidgetSkin.ACTIVE_BLUE,
                    -1,
                    b -> {
                        closeConfirmOpen = false;
                        saveAndClose();
                    }));
            addRenderableWidget(new TexturedButton(
                    rowX + btnW + gap, rowY, btnW, btnH,
                    Component.literal("不保存"),
                    WidgetSkin.DANGER,
                    -1,
                    b -> closeWithoutSaving()));
            addRenderableWidget(new TexturedButton(
                    rowX + (btnW + gap) * 2, rowY, btnW, btnH,
                    Component.literal("取消"),
                    WidgetSkin.NORMAL,
                    -1,
                    b -> dismissCloseConfirm()));
            return;
        }
        int sidebarW = Math.min(224, Math.max(168, width / 3));
        int sx = width - sidebarW;
        int topH = 26;
        int footY = height - 48;

        // Top toolbar: Import, Add Cube, Add Group, Tool modes, Door preview, Undo/Redo, Save
        int bx = 8;
        addRenderableWidget(Button.builder(Component.literal("导入模型(.bbmodel/.obj/.json/.glb)"), b -> openImportDialog())
                .bounds(bx, 4, 178, 18).build()); bx += 182;
        addRenderableWidget(Button.builder(Component.literal("+方块"), b -> addRootNode(Node.createCube("Cube")))
                .bounds(bx, 4, 42, 18).build()); bx += 45;
        addRenderableWidget(Button.builder(Component.literal("+组"), b -> addRootNode(Node.createGroup("Group")))
                .bounds(bx, 4, 34, 18).build()); bx += 38;

        for (ToolMode m : ToolMode.values()) {
            String lbl = (m == toolMode ? "[" : "") + m.name() + (m == toolMode ? "]" : "");
            addRenderableWidget(Button.builder(Component.literal(lbl), b -> { toolMode = m; rebuildWidgets(); })
                    .bounds(bx, 4, 52, 18).build());
            bx += 54;
        }

        // Resolve selected root and reset edit target if no longer valid
        Node sel = findSelectedRoot();
        if (!isEditTargetValid(sel, doorEditTarget)) {
            doorEditTarget = -1;
        }

        // Dynamic vertical layout so outliner + inspector controls never overlap the bottom footer
        int outlinerStartY = topH + 6;
        int availTotal = Math.max(0, (footY - 4) - outlinerStartY);
        int inspectorRows = computeInspectorRows(sel);
        int btnH = 16;
        int rowStep = 17;
        int inspectorH = inspectorRows > 0 ? (inspectorRows * rowStep - 1) : 0;
        int minOutlinerH = draft.roots().isEmpty() ? 0 : rowStep;
        if (inspectorRows > 0 && minOutlinerH + 4 + inspectorH > availTotal) {
            btnH = 14;
            rowStep = 15;
            inspectorH = inspectorRows * rowStep - 1;
            minOutlinerH = draft.roots().isEmpty() ? 0 : rowStep;
        }
        if (inspectorRows > 0 && minOutlinerH + 4 + inspectorH > availTotal) {
            btnH = 12;
            rowStep = 13;
            inspectorH = inspectorRows * rowStep - 1;
            minOutlinerH = draft.roots().isEmpty() ? 0 : rowStep;
        }
        if (inspectorRows > 0 && minOutlinerH + 4 + inspectorH > availTotal) {
            btnH = 11;
            rowStep = 12;
            inspectorH = inspectorRows * rowStep - 1;
        }

        int outlinerRowStep = btnH + 1;
        int maxOutlinerBudget = Math.max(0, availTotal - (inspectorRows > 0 ? inspectorH + 4 : 0));
        int maxRows = draft.roots().isEmpty()
                ? 0
                : Math.min(7, Math.min(draft.roots().size(), Math.max(1, maxOutlinerBudget / outlinerRowStep)));

        int startRow = 0;
        if (sel != null && maxRows > 0 && draft.roots().size() > maxRows) {
            int selIdx = 0;
            for (int i = 0; i < draft.roots().size(); i++) {
                if (draft.roots().get(i).id().equals(sel.id())) {
                    selIdx = i;
                    break;
                }
            }
            if (selIdx >= maxRows) {
                startRow = Math.min(draft.roots().size() - maxRows, selIdx - maxRows + 1);
            }
        }

        // Right sidebar: Outliner rows
        int y = outlinerStartY;
        for (int i = 0; i < maxRows; i++) {
            Node r = draft.roots().get(startRow + i);
            boolean isSel = sel != null && r.id().equals(sel.id());
            String typePrefix = switch (r.nodeType()) {
                case DOOR -> "[门] ";
                case COUPLER -> "[钩] ";
                default -> "";
            };
            String layerPrefix = r.renderLayer() != RenderLayer.AUTO ? "[" + r.renderLayer().label() + "] " : "";
            String lampPrefix = r.lampSpec().isEnabled() ? "[灯] " : "";
            String prefix = typePrefix + layerPrefix + lampPrefix + (r.visible() ? "" : "(隐) ");
            addRenderableWidget(Button.builder(Component.literal((isSel ? "▶ " : "") + prefix + r.name()), b -> {
                if (!r.id().equals(selectedNodeId)) {
                    selectedNodeId = r.id();
                    doorEditTarget = -1;
                }
                rebuildWidgets();
            }).bounds(sx + 6, y, sidebarW - 12, btnH).build());
            y += outlinerRowStep;
        }

        // Selected node transform & actions
        int iy = Math.max(y + 4, Math.min(topH + 132, footY - 4 - inspectorH));
        this.inspectorStartY = iy;
        this.inspectorRowStep = rowStep;
        if (sel != null) {
            boolean editingAxisPoint = doorEditTarget == 2 || doorEditTarget == 3 || doorEditTarget == 4;
            boolean editingDoorKf = doorEditTarget == 0 || doorEditTarget == 1;
            float step = editingAxisPoint
                    ? 0.0625f
                    : (toolMode == ToolMode.ROTATE ? 15.0f
                            : (!editingDoorKf && toolMode == ToolMode.SCALE ? 0.1f : 0.0625f));
            String[] axes = {"X", "Y", "Z"};
            for (int axis = 0; axis < 3; axis++) {
                final int a = axis;
                if (iy + btnH <= footY - 2) {
                    addRenderableWidget(Button.builder(Component.literal(axes[a] + " -"), b -> adjustTransform(a, -step))
                            .bounds(sx + 6, iy, 40, btnH).build());
                    addRenderableWidget(Button.builder(Component.literal(axes[a] + " +"), b -> adjustTransform(a, step))
                            .bounds(sx + 48, iy, 40, btnH).build());
                }
                iy += rowStep;
            }

            int fullW = sidebarW - 12;
            int halfW = (sidebarW - 16) / 2;
            int rightHalfX = sx + 10 + halfW;
            int rightHalfW = (sx + sidebarW - 6) - rightHalfX;

            RenderLayer curLayer = sel.renderLayer();
            LampSpec curLamp = sel.lampSpec();
            if (curLayer == RenderLayer.GLASS) {
                if (iy + btnH <= footY - 2) {
                    addRenderableWidget(new TexturedButton(
                            sx + 6, iy, halfW, btnH,
                            Component.literal("材质:" + curLayer.label()),
                            renderLayerSkin(curLayer),
                            -1,
                            b -> {
                                RenderLayer nextLayer = curLayer.next();
                                statusMessage = "已设置材质层: " + nextLayer.label();
                                replaceSelectedRoot(sel.withRenderLayer(nextLayer));
                            }));
                    int opacityPct = Math.round(sel.glassOpacity() * 100f);
                    addRenderableWidget(new TexturedButton(
                            rightHalfX, iy, rightHalfW, btnH,
                            Component.literal("透明:" + opacityPct + "%"),
                            WidgetSkin.OUTLINE_CYAN,
                            -1,
                            b -> {
                                float nextOp = nextGlassOpacity(sel.glassOpacity());
                                statusMessage = "玻璃不透明度: " + Math.round(nextOp * 100f) + "%";
                                replaceSelectedRoot(sel.withGlassOpacity(nextOp));
                            }));
                }
                iy += rowStep;

                if (iy + btnH <= footY - 2) {
                    addRenderableWidget(new TexturedButton(
                            sx + 6, iy, fullW, btnH,
                            Component.literal("车灯: " + curLamp.mode().label()),
                            lampModeSkin(curLamp.mode()),
                            -1,
                            b -> {
                                LampMode nextMode = curLamp.mode().next();
                                statusMessage = "车灯模式: " + nextMode.label();
                                replaceSelectedRoot(sel.withLampSpec(curLamp.withMode(nextMode)));
                            }));
                }
                iy += rowStep;
            } else {
                if (iy + btnH <= footY - 2) {
                    addRenderableWidget(new TexturedButton(
                            sx + 6, iy, halfW, btnH,
                            Component.literal("材质:" + curLayer.label()),
                            renderLayerSkin(curLayer),
                            -1,
                            b -> {
                                RenderLayer nextLayer = curLayer.next();
                                statusMessage = "已设置材质层: " + nextLayer.label();
                                replaceSelectedRoot(sel.withRenderLayer(nextLayer));
                            }));
                    addRenderableWidget(new TexturedButton(
                            rightHalfX, iy, rightHalfW, btnH,
                            Component.literal("车灯:" + curLamp.mode().label()),
                            lampModeSkin(curLamp.mode()),
                            -1,
                            b -> {
                                LampMode nextMode = curLamp.mode().next();
                                statusMessage = "车灯模式: " + nextMode.label();
                                replaceSelectedRoot(sel.withLampSpec(curLamp.withMode(nextMode)));
                            }));
                }
                iy += rowStep;
            }

            if (iy + btnH <= footY - 2) {
                NodeType curType = sel.nodeType();
                String typeLabel = switch (curType) {
                    case DOOR -> "类型: 关键帧门";
                    case COUPLER -> "类型: 车钩";
                    default -> "类型: 静态体";
                };
                WidgetSkin typeSkin = switch (curType) {
                    case DOOR -> WidgetSkin.ACTIVE_CYAN;
                    case COUPLER -> WidgetSkin.ACTIVE_BLUE;
                    default -> WidgetSkin.NORMAL;
                };
                addRenderableWidget(new TexturedButton(
                        sx + 6, iy, fullW, btnH,
                        Component.literal(typeLabel),
                        typeSkin,
                        -1,
                        b -> {
                            NodeType nt = curType.next();
                            doorEditTarget = -1;
                            replaceSelectedRoot(sel.withNodeType(nt));
                        }));
            }
            iy += rowStep;

            if (sel.nodeType() == NodeType.DOOR) {
                DoorPreset preset = sel.doorPreset();
                if (iy + btnH <= footY - 2) {
                    addRenderableWidget(new TexturedButton(
                            sx + 6, iy, fullW, btnH,
                            Component.literal("门类型: " + preset.motionType().label()),
                            WidgetSkin.OUTLINE_CYAN,
                            doorMotionIconU(preset.motionType()),
                            b -> {
                                DoorMotionType nextType = preset.motionType().next();
                                DoorPreset nextPreset = preset.withMotionType(nextType);
                                applyDoorPresetChange(sel, nextPreset, "已切换门类型: " + nextType.label());
                            }));
                }
                iy += rowStep;

                if (iy + btnH <= footY - 2) {
                    if (preset.motionType() == DoorMotionType.PLUG) {
                        addRenderableWidget(new TexturedButton(
                                sx + 6, iy, halfW, btnH,
                                Component.literal("外移:" + preset.outwardDirection().label()),
                                axisSkin(preset.outwardDirection()),
                                -1,
                                b -> {
                                    DoorPreset nextPreset = preset.withOutwardDirection(preset.outwardDirection().next());
                                    applyDoorPresetChange(sel, nextPreset, "外移方向: " + nextPreset.outwardDirection().label());
                                }));
                        addRenderableWidget(new TexturedButton(
                                rightHalfX, iy, rightHalfW, btnH,
                                Component.literal("平移:" + preset.moveDirection().label()),
                                axisSkin(preset.moveDirection()),
                                -1,
                                b -> {
                                    DoorPreset nextPreset = preset.withMoveDirection(preset.moveDirection().next());
                                    applyDoorPresetChange(sel, nextPreset, "平移方向: " + nextPreset.moveDirection().label());
                                }));
                    } else if (preset.motionType() == DoorMotionType.FOLDING) {
                        addRenderableWidget(new TexturedButton(
                                sx + 6, iy, halfW, btnH,
                                Component.literal("旋转:" + preset.moveDirection().label()),
                                axisSkin(preset.moveDirection()),
                                -1,
                                b -> {
                                    DoorPreset nextPreset = preset.withMoveDirection(preset.moveDirection().next());
                                    applyDoorPresetChange(sel, nextPreset, "旋转: " + nextPreset.moveDirection().label());
                                }));
                        addRenderableWidget(new TexturedButton(
                                rightHalfX, iy, rightHalfW, btnH,
                                Component.literal(doorEditTarget == 2 ? "[门轴]" : "门轴"),
                                doorEditTarget == 2 ? WidgetSkin.KEYFRAME_ACTIVE : WidgetSkin.OUTLINE_CYAN,
                                U_ICON_DOOR_FOLD,
                                b -> toggleDoorEditTarget(sel, 2)));
                    } else {
                        addRenderableWidget(new TexturedButton(
                                sx + 6, iy, fullW, btnH,
                                Component.literal("方向: " + preset.moveDirection().label()),
                                axisSkin(preset.moveDirection()),
                                -1,
                                b -> {
                                    DoorPreset nextPreset = preset.withMoveDirection(preset.moveDirection().next());
                                    applyDoorPresetChange(sel, nextPreset, "方向: " + nextPreset.moveDirection().label());
                                }));
                    }
                }
                iy += rowStep;

                if (iy + btnH <= footY - 2) {
                    addRenderableWidget(new TexturedButton(
                            sx + 6, iy, halfW, btnH,
                            Component.literal(doorEditTarget == 0 ? "[起始帧]" : "起始帧"),
                            doorEditTarget == 0 ? WidgetSkin.KEYFRAME_ACTIVE : WidgetSkin.NORMAL,
                            U_ICON_FRAME_START,
                            b -> toggleDoorEditTarget(sel, 0)));
                    addRenderableWidget(new TexturedButton(
                            rightHalfX, iy, rightHalfW, btnH,
                            Component.literal(doorEditTarget == 1 ? "[结束帧]" : "结束帧"),
                            doorEditTarget == 1 ? WidgetSkin.KEYFRAME_ACTIVE : WidgetSkin.NORMAL,
                            U_ICON_FRAME_END,
                            b -> toggleDoorEditTarget(sel, 1)));
                }
                iy += rowStep;
            } else if (sel.nodeType() == NodeType.COUPLER) {
                CouplerSpec cs = sel.couplerSpec() != null ? sel.couplerSpec() : CouplerSpec.DEFAULT;
                if (iy + btnH <= footY - 2) {
                    int faceBtnW = 44;
                    int modelBtnW = Math.max(48, fullW - faceBtnW - 4);
                    int faceBtnX = sx + 6 + modelBtnW + 4;
                    int actualFaceW = (sx + sidebarW - 6) - faceBtnX;
                    addRenderableWidget(new TexturedButton(
                            sx + 6, iy, modelBtnW, btnH,
                            Component.literal("车钩:" + CouplerTypeDirectory.displayNameOf(cs.couplerModelId())),
                            WidgetSkin.OUTLINE_CYAN,
                            -1,
                            b -> {
                                String nextId = CouplerTypeDirectory.nextModelId(cs.couplerModelId());
                                statusMessage = "车钩型号: " + CouplerTypeDirectory.displayNameOf(nextId);
                                replaceSelectedRoot(sel.withCouplerSpec(cs.withCouplerModelId(nextId)));
                            }));
                    addRenderableWidget(new TexturedButton(
                            faceBtnX, iy, actualFaceW, btnH,
                            Component.literal("朝:" + faceShort(cs.facing())),
                            WidgetSkin.NORMAL,
                            -1,
                            b -> {
                                CouplerSpec nextSpec = cs.nextFacing();
                                statusMessage = "车钩朝向: " + faceShort(nextSpec.facing());
                                replaceSelectedRoot(sel.withCouplerSpec(nextSpec));
                            }));
                }
                iy += rowStep;

                if (iy + btnH <= footY - 2) {
                    addRenderableWidget(new TexturedButton(
                            sx + 6, iy, halfW, btnH,
                            Component.literal(doorEditTarget == 3 ? "[车钩轴]" : "车钩轴"),
                            doorEditTarget == 3 ? WidgetSkin.KEYFRAME_ACTIVE : WidgetSkin.OUTLINE_CYAN,
                            -1,
                            b -> toggleDoorEditTarget(sel, 3)));
                    addRenderableWidget(new TexturedButton(
                            rightHalfX, iy, rightHalfW, btnH,
                            Component.literal(doorEditTarget == 4 ? "[接触面]" : "接触面"),
                            doorEditTarget == 4 ? WidgetSkin.KEYFRAME_ACTIVE : WidgetSkin.OUTLINE_CYAN,
                            -1,
                            b -> toggleDoorEditTarget(sel, 4)));
                }
                iy += rowStep;
            }

            if (iy + btnH <= footY - 2) {
                addRenderableWidget(Button.builder(Component.literal("+碰撞箱(" + sel.collisionBoxes().size() + ")"), b -> {
                    List<CollisionBox> boxes = new ArrayList<>(sel.collisionBoxes());
                    boxes.add(CollisionBox.createDefault("碰撞箱" + (boxes.size() + 1)));
                    replaceSelectedRoot(sel.withCollisionBoxes(boxes));
                }).bounds(sx + 6, iy, fullW, btnH).build());
            }
            iy += rowStep;

            if (iy + btnH <= footY - 2) {
                addRenderableWidget(Button.builder(Component.literal("复制"), b -> addRootNode(sel.duplicateWithNewIds()))
                        .bounds(sx + 6, iy, halfW, btnH).build());
                addRenderableWidget(Button.builder(Component.literal("删除"), b -> deleteSelectedRoot())
                        .bounds(rightHalfX, iy, rightHalfW, btnH).build());
            }
        }

        // Bottom actions in sidebar
        addRenderableWidget(new TexturedButton(
                sx + 6, footY, sidebarW - 12, 16,
                Component.literal(doorPreviewPlaying ? "暂停门动画" : "播放门预览"),
                doorPreviewPlaying ? WidgetSkin.ACTIVE_CYAN : WidgetSkin.OUTLINE_CYAN,
                -1,
                b -> {
                    doorPreviewPlaying = !doorPreviewPlaying;
                    if (doorPreviewPlaying) {
                        doorEditTarget = -1;
                    }
                    rebuildWidgets();
                }));

        addRenderableWidget(Button.builder(Component.literal("撤销"), b -> undo())
                .bounds(sx + 6, footY + 20, 44, 18).build());
        addRenderableWidget(Button.builder(Component.literal("重做"), b -> redo())
                .bounds(sx + 54, footY + 20, 44, 18).build());
        addRenderableWidget(Button.builder(Component.literal("保存应用"), b -> saveAndClose())
                .bounds(sx + 102, footY + 20, sidebarW - 108, 18).build());
    }

    private Node findSelectedRoot() {
        if (selectedNodeId == null) return draft.roots().isEmpty() ? null : draft.roots().get(0);
        for (Node r : draft.roots()) {
            if (r.id().equals(selectedNodeId)) return r;
        }
        return draft.roots().isEmpty() ? null : draft.roots().get(0);
    }

    private void commitDraft(SceneConfig next) {
        undoStack.push(draft);
        redoStack.clear();
        draft = next;
        previewRev++;
        rebuildWidgets();
    }

    private void addRootNode(Node node) {
        List<Node> next = new ArrayList<>(draft.roots());
        next.add(node);
        selectedNodeId = node.id();
        doorEditTarget = -1;
        commitDraft(draft.withRoots(next));
    }

    private void replaceSelectedRoot(Node updated) {
        List<Node> next = new ArrayList<>(draft.roots().size());
        for (Node r : draft.roots()) next.add(r.id().equals(updated.id()) ? updated : r);
        commitDraft(draft.withRoots(next));
    }

    private void deleteSelectedRoot() {
        Node sel = findSelectedRoot();
        if (sel == null) return;
        List<Node> next = new ArrayList<>(draft.roots());
        next.removeIf(r -> r.id().equals(sel.id()));
        selectedNodeId = next.isEmpty() ? null : next.get(0).id();
        doorEditTarget = -1;
        commitDraft(draft.withRoots(next));
    }

    private void applyDoorPresetChange(Node sel, DoorPreset nextPreset, String msg) {
        Node updated = sel.applyDoorPreset(nextPreset);
        if (doorEditTarget == 2 && updated.doorPreset().motionType() != DoorMotionType.FOLDING) {
            doorEditTarget = -1;
        }
        List<Keyframe> kfs = updated.doorKeyframes();
        if (doorEditTarget == 0 && !kfs.isEmpty()) {
            doorPreviewPlaying = false;
            doorPreviewProgress = kfs.get(0).time();
        } else if (doorEditTarget == 1 && !kfs.isEmpty()) {
            doorPreviewPlaying = false;
            doorPreviewProgress = kfs.get(kfs.size() - 1).time();
        }
        if (msg != null && !msg.isEmpty()) {
            statusMessage = msg;
        }
        replaceSelectedRoot(updated);
    }

    private static boolean isEditTargetValid(Node sel, int target) {
        if (sel == null || target < 0) return false;
        return switch (target) {
            case 0, 1 -> sel.nodeType() == NodeType.DOOR;
            case 2 -> sel.nodeType() == NodeType.DOOR && sel.doorPreset().motionType() == DoorMotionType.FOLDING;
            case 3, 4 -> sel.nodeType() == NodeType.COUPLER;
            default -> false;
        };
    }

    private static int computeInspectorRows(Node sel) {
        if (sel == null) return 0;
        int rows = 6; // 3 axis rows + type + collision box + copy/delete
        rows += (sel.renderLayer() == RenderLayer.GLASS) ? 2 : 1; // material/opacity + lamp
        if (sel.nodeType() == NodeType.DOOR) rows += 3;
        else if (sel.nodeType() == NodeType.COUPLER) rows += 2;
        return rows;
    }

    private void toggleDoorEditTarget(Node sel, int target) {
        if (!isEditTargetValid(sel, target)) {
            doorEditTarget = -1;
            rebuildWidgets();
            return;
        }
        if (doorEditTarget == target) {
            doorEditTarget = -1;
            statusMessage = switch (target) {
                case 2 -> "已退出门轴编辑（回到节点变换）";
                case 3 -> "已退出车钩轴编辑（回到节点变换）";
                case 4 -> "已退出接触面编辑（回到节点变换）";
                default -> "已退出关键帧编辑（回到节点变换）";
            };
        } else if (target == 2) {
            doorEditTarget = 2;
            doorPreviewPlaying = false;
            statusMessage = "正在编辑折页门轴位置 (用 X/Y/Z 移动门轴)";
        } else if (target == 3) {
            doorEditTarget = 3;
            doorPreviewPlaying = false;
            statusMessage = "正在编辑车钩轴位置 (用 X/Y/Z 移动车钩轴)";
        } else if (target == 4) {
            doorEditTarget = 4;
            doorPreviewPlaying = false;
            statusMessage = "正在编辑车钩接触面 (用 X/Y/Z 移动接触面)";
        } else {
            doorEditTarget = target;
            doorPreviewPlaying = false;
            List<Keyframe> kfs = sel.doorKeyframes();
            if (!kfs.isEmpty()) {
                Keyframe kf = (target == 0) ? kfs.get(0) : kfs.get(kfs.size() - 1);
                doorPreviewProgress = kf.time();
            } else {
                doorPreviewProgress = (target == 0) ? 0.0f : 1.0f;
            }
            previewRev++;
            statusMessage = (target == 0) ? "正在编辑车门起始帧 (0%)" : "正在编辑车门结束帧 (100%)";
        }
        rebuildWidgets();
    }

    private void adjustTransform(int axis, float delta) {
        Node sel = findSelectedRoot();
        if (sel == null) return;
        if (sel.nodeType() == NodeType.COUPLER && (doorEditTarget == 3 || doorEditTarget == 4)) {
            CouplerSpec cs = sel.couplerSpec() != null ? sel.couplerSpec() : CouplerSpec.DEFAULT;
            CouplerSpec next = (doorEditTarget == 3)
                    ? cs.withPivot(
                            cs.pivotX() + (axis == 0 ? delta : 0f),
                            cs.pivotY() + (axis == 1 ? delta : 0f),
                            cs.pivotZ() + (axis == 2 ? delta : 0f))
                    : cs.withContact(
                            cs.contactX() + (axis == 0 ? delta : 0f),
                            cs.contactY() + (axis == 1 ? delta : 0f),
                            cs.contactZ() + (axis == 2 ? delta : 0f));
            replaceSelectedRoot(sel.withCouplerSpec(next));
            return;
        }
        if (sel.nodeType() == NodeType.DOOR && doorEditTarget == 2
                && sel.doorPreset().motionType() == DoorMotionType.FOLDING) {
            float[] h = sel.doorHingeLocalPos();
            Node updated = sel.withMovedDoorHinge(
                    h[0] + (axis == 0 ? delta : 0f),
                    h[1] + (axis == 1 ? delta : 0f),
                    h[2] + (axis == 2 ? delta : 0f));
            replaceSelectedRoot(updated);
            return;
        }
        if (sel.nodeType() == NodeType.DOOR && (doorEditTarget == 0 || doorEditTarget == 1)) {
            Node targetNode = sel.doorKeyframes().isEmpty()
                    ? sel.withDoorKeyframes(Keyframe.defaultDoor()) : sel;
            List<Keyframe> kfs = targetNode.doorKeyframes();
            int kfIdx = (doorEditTarget == 0) ? 0 : (kfs.size() - 1);
            Keyframe cur = kfs.get(kfIdx);
            Keyframe nextKf = (toolMode == ToolMode.ROTATE)
                    ? cur.withRot(
                            cur.rotX() + (axis == 0 ? delta : 0f),
                            cur.rotY() + (axis == 1 ? delta : 0f),
                            cur.rotZ() + (axis == 2 ? delta : 0f))
                    : cur.withPos(
                            cur.posX() + (axis == 0 ? delta : 0f),
                            cur.posY() + (axis == 1 ? delta : 0f),
                            cur.posZ() + (axis == 2 ? delta : 0f));
            Node updated = targetNode.withUpdatedDoorKeyframe(kfIdx, nextKf);
            doorPreviewPlaying = false;
            doorPreviewProgress = nextKf.time();
            replaceSelectedRoot(updated);
            return;
        }
        Node updated = switch (toolMode) {
            case MOVE -> sel.withPos(sel.posX() + (axis == 0 ? delta : 0),
                    sel.posY() + (axis == 1 ? delta : 0), sel.posZ() + (axis == 2 ? delta : 0));
            case ROTATE -> sel.withRot(sel.rotX() + (axis == 0 ? delta : 0),
                    sel.rotY() + (axis == 1 ? delta : 0), sel.rotZ() + (axis == 2 ? delta : 0));
            case SCALE -> sel.withScale(sel.scaleX() + (axis == 0 ? delta : 0),
                    sel.scaleY() + (axis == 1 ? delta : 0), sel.scaleZ() + (axis == 2 ? delta : 0));
        };
        replaceSelectedRoot(updated);
    }

    private void undo() {
        if (undoStack.isEmpty()) return;
        String prevId = selectedNodeId;
        redoStack.push(draft);
        draft = undoStack.pop();
        syncDoorEditAfterHistory(prevId);
        previewRev++;
        rebuildWidgets();
    }

    private void redo() {
        if (redoStack.isEmpty()) return;
        String prevId = selectedNodeId;
        undoStack.push(draft);
        draft = redoStack.pop();
        syncDoorEditAfterHistory(prevId);
        previewRev++;
        rebuildWidgets();
    }

    private void syncDoorEditAfterHistory(String prevId) {
        Node cur = findSelectedRoot();
        if (cur == null || !cur.id().equals(prevId) || !isEditTargetValid(cur, doorEditTarget)) {
            doorEditTarget = -1;
        } else if ((doorEditTarget == 0 || doorEditTarget == 1) && !cur.doorKeyframes().isEmpty()) {
            List<Keyframe> kfs = cur.doorKeyframes();
            doorPreviewProgress = (doorEditTarget == 0 ? kfs.get(0) : kfs.get(kfs.size() - 1)).time();
            doorPreviewPlaying = false;
        }
    }

    private void openImportDialog() {
        if (fileDialogBusy) return;
        fileDialogBusy = true;
        Thread t = new Thread(() -> {
            try {
                String picked;
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    PointerBuffer filters = stack.mallocPointer(5);
                    filters.put(stack.UTF8("*.bbmodel"));
                    filters.put(stack.UTF8("*.obj"));
                    filters.put(stack.UTF8("*.json"));
                    filters.put(stack.UTF8("*.glb"));
                    filters.put(stack.UTF8("*.gltf"));
                    filters.flip();
                    picked = TinyFileDialogs.tinyfd_openFileDialog("导入 3D 模型", "", filters,
                            "3D Models (*.bbmodel, *.obj, *.json, *.glb, *.gltf)", false);
                } catch (Throwable ignored) {
                    FileDialog fd = new FileDialog((Frame) null, "导入 3D 模型", FileDialog.LOAD);
                    fd.setVisible(true);
                    picked = (fd.getDirectory() != null && fd.getFile() != null)
                            ? Path.of(fd.getDirectory(), fd.getFile()).toString() : null;
                    fd.dispose();
                }
                if (picked != null && !picked.isBlank()) {
                    ExternalModelImporter.ImportResult res = ExternalModelImporter.importFile(Path.of(picked));
                    Minecraft.getInstance().execute(() -> {
                        for (Map.Entry<String, byte[]> e : res.assetBlobs().entrySet()) {
                            byte[] b = e.getValue();
                            boolean png = b.length >= 4 && (b[0] & 0xFF) == 0x89 && b[1] == 'P';
                            CustomClientAssetCache.putLocalBlob(e.getKey(), b);
                            CustomNetworkHandlers.sendAssetUpload(
                                    png ? AssetKind.WORKBENCH_PNG : AssetKind.WORKBENCH_MESH, e.getKey(), b);
                        }
                        addRootNode(res.rootNode());
                        statusMessage = "已导入 " + res.rootNode().name() + " (" + res.meshCount() + " 网格, " + res.textureCount() + " 贴图)";
                    });
                }
            } catch (Throwable ex) {
                Minecraft.getInstance().execute(() -> statusMessage = "导入失败: " + ex.getMessage());
            } finally {
                fileDialogBusy = false;
            }
        }, "HeXie-Workbench-Import");
        t.setDaemon(true);
        t.start();
    }

    private void saveAndClose() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null && mc.level.getBlockEntity(anchorPos) instanceof ModelWorkbenchBlockEntity be) {
            be.setConfig(draft);
        }
        CustomNetworkHandlers.sendWorkbenchApply(anchorPos, draft);
        super.onClose();
    }

    @Override
    public void tick() {
        super.tick();
        if (doorPreviewPlaying && !closeConfirmOpen) {
            doorPreviewProgress += doorPreviewOpening ? 0.05f : -0.05f;
            if (doorPreviewProgress >= 1.0f) { doorPreviewProgress = 1.0f; doorPreviewOpening = false; }
            if (doorPreviewProgress <= 0.0f) { doorPreviewProgress = 0.0f; doorPreviewOpening = true; }
            previewRev++;
        }
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        int sidebarW = Math.min(224, Math.max(168, width / 3));
        int sx = width - sidebarW;
        int topH = 26;

        // Blockbench Light Theme chrome
        g.fill(0, 0, width, topH, BB_UI);
        g.fill(0, topH - 1, width, topH, BB_BORDER);
        g.fill(0, topH, sx, height, BB_DARK);
        g.fill(sx, topH, width, height, BB_BACK);
        g.fill(sx, topH, sx + 1, height, BB_BORDER);

        // Live 3D Scene Viewport via API-6 Channel D
        int vw = Math.max(64, sx - 16);
        int vh = Math.max(64, height - topH - 28);
        g.fill(8, topH + 8, 8 + vw, topH + 8 + vh, 0xFFD9DEE6);
        g.renderOutline(8, topH + 8, vw, vh, BB_BORDER);

        ProceduralMeshSpec mesh = CustomSceneEmitter.buildWorkbenchMesh(
                "wb_studio_preview", previewRev, draft, doorPreviewProgress,
                CustomClientAssetCache::meshForHash, h -> CustomClientAssetCache.rgbaForHash(h) != null);
        ActionGroupFrame frame = new ActionGroupFrame(
                0x57425354_00000001L, ActionGroupFrame.ROOT_PARENT, ActionGroupFrame.GroupKind.STATIC_WORLD,
                previewRev, RenderPose.translated(-0.5, -0.5, -0.5), Optional.empty(),
                List.of(ModelPartRef.of("wb_studio_preview", "solid")), InstanceParams.DEFAULT);
        Viewport3DRequest vp = new Viewport3DRequest(
                "wb_studio_vp", Viewport3DRequest.Target.GUI_VIEWPORT, vw, vh,
                camDistance, camYawDeg, camPitchDeg, 40.0, new Vec(0, 0.25, 0),
                Viewport3DRequest.LightingPreset.STUDIO, List.of(frame), List.of(), List.of(mesh), List.of());
        HexieCore.renderer().renderGuiViewport(vp, 8, topH + 8, vw, vh);

        // Transform numeric readout (aligned with X/Y/Z buttons)
        Node sel = findSelectedRoot();
        if (sel != null) {
            int readoutX = sx + 92;
            int readoutMaxW = Math.max(16, (sx + sidebarW - 4) - readoutX);
            int ry = inspectorStartY + 2;
            boolean editingCouplerHandle = sel.nodeType() == NodeType.COUPLER
                    && (doorEditTarget == 3 || doorEditTarget == 4);
            boolean editingDoorHinge = sel.nodeType() == NodeType.DOOR
                    && doorEditTarget == 2
                    && sel.doorPreset().motionType() == DoorMotionType.FOLDING;
            boolean editingDoorKf = sel.nodeType() == NodeType.DOOR
                    && (doorEditTarget == 0 || doorEditTarget == 1) && !sel.doorKeyframes().isEmpty();
            if (editingCouplerHandle) {
                CouplerSpec cs = sel.couplerSpec() != null ? sel.couplerSpec() : CouplerSpec.DEFAULT;
                String lbl = doorEditTarget == 3 ? "车钩轴" : "接触面";
                String coord = doorEditTarget == 3
                        ? String.format(Locale.ROOT, "轴:%.2f,%.2f,%.2f", cs.pivotX(), cs.pivotY(), cs.pivotZ())
                        : String.format(Locale.ROOT, "面:%.2f,%.2f,%.2f", cs.contactX(), cs.contactY(), cs.contactZ());
                String info = doorEditTarget == 3
                        ? CouplerTypeDirectory.displayNameOf(cs.couplerModelId())
                        : "朝向: " + faceShort(cs.facing());
                g.drawString(font, font.plainSubstrByWidth(lbl, readoutMaxW), readoutX, ry, BB_DOOR_CYAN, false);
                g.drawString(font, font.plainSubstrByWidth(coord, readoutMaxW), readoutX, ry + inspectorRowStep, BB_TEXT_STRONG, false);
                g.drawString(font, font.plainSubstrByWidth(info, readoutMaxW), readoutX, ry + inspectorRowStep * 2, BB_TEXT, false);
            } else if (editingDoorHinge) {
                float[] h = sel.doorHingeLocalPos();
                String hingeReadout = String.format(Locale.ROOT, "轴:%.2f,%.2f,%.2f", h[0], h[1], h[2]);
                g.drawString(font, font.plainSubstrByWidth("折页门轴", readoutMaxW), readoutX, ry, BB_DOOR_CYAN, false);
                g.drawString(font, font.plainSubstrByWidth(hingeReadout, readoutMaxW), readoutX, ry + inspectorRowStep, BB_TEXT_STRONG, false);
                g.drawString(font, font.plainSubstrByWidth(
                        String.format(Locale.ROOT, "门进度: %.0f%%", doorPreviewProgress * 100f), readoutMaxW),
                        readoutX, ry + inspectorRowStep * 2, BB_DOOR_CYAN, false);
            } else if (editingDoorKf) {
                List<Keyframe> kfs = sel.doorKeyframes();
                Keyframe kf = (doorEditTarget == 0) ? kfs.get(0) : kfs.get(kfs.size() - 1);
                String targetLbl = (doorEditTarget == 0 ? "起始帧 " : "结束帧 ") + Math.round(kf.time() * 100f) + "%";
                String kfReadout = (toolMode == ToolMode.ROTATE)
                        ? String.format(Locale.ROOT, "旋:%.0f,%.0f,%.0f°", kf.rotX(), kf.rotY(), kf.rotZ())
                        : String.format(Locale.ROOT, "位:%.2f,%.2f,%.2f", kf.posX(), kf.posY(), kf.posZ());
                g.drawString(font, font.plainSubstrByWidth(targetLbl, readoutMaxW), readoutX, ry, BB_DOOR_CYAN, false);
                g.drawString(font, font.plainSubstrByWidth(kfReadout, readoutMaxW), readoutX, ry + inspectorRowStep, BB_TEXT_STRONG, false);
                g.drawString(font, font.plainSubstrByWidth(
                        String.format(Locale.ROOT, "进度: %.0f%%", doorPreviewProgress * 100f), readoutMaxW),
                        readoutX, ry + inspectorRowStep * 2, BB_DOOR_CYAN, false);
            } else {
                String readout = switch (toolMode) {
                    case MOVE -> String.format(Locale.ROOT, "位:%.2f,%.2f,%.2f", sel.posX(), sel.posY(), sel.posZ());
                    case ROTATE -> String.format(Locale.ROOT, "旋:%.0f,%.0f,%.0f°", sel.rotX(), sel.rotY(), sel.rotZ());
                    case SCALE -> String.format(Locale.ROOT, "缩:%.2f,%.2f,%.2f", sel.scaleX(), sel.scaleY(), sel.scaleZ());
                };
                g.drawString(font, font.plainSubstrByWidth(readout, readoutMaxW), readoutX, ry, BB_TEXT_STRONG, false);
                if (sel.nodeType() == NodeType.DOOR) {
                    g.drawString(font, font.plainSubstrByWidth(
                            String.format(Locale.ROOT, "门进度: %.0f%%", doorPreviewProgress * 100f), readoutMaxW),
                            readoutX, ry + inspectorRowStep, BB_DOOR_CYAN, false);
                    g.drawString(font, font.plainSubstrByWidth(
                            sel.doorPreset().motionType().label() + " " + sel.doorPreset().moveDirection().label(), readoutMaxW),
                            readoutX, ry + inspectorRowStep * 2, BB_TEXT, false);
                } else if (sel.nodeType() == NodeType.COUPLER) {
                    CouplerSpec cs = sel.couplerSpec() != null ? sel.couplerSpec() : CouplerSpec.DEFAULT;
                    g.drawString(font, font.plainSubstrByWidth(
                            CouplerTypeDirectory.displayNameOf(cs.couplerModelId()), readoutMaxW),
                            readoutX, ry + inspectorRowStep, BB_DOOR_CYAN, false);
                    g.drawString(font, font.plainSubstrByWidth(
                            "朝向: " + faceShort(cs.facing()), readoutMaxW),
                            readoutX, ry + inspectorRowStep * 2, BB_TEXT, false);
                }
            }
        }
        String footerHint;
        if (!statusMessage.isEmpty()) {
            footerHint = statusMessage;
        } else if (sel != null && sel.nodeType() == NodeType.COUPLER && (doorEditTarget == 3 || doorEditTarget == 4)) {
            footerHint = (doorEditTarget == 3 ? "编辑中: 车钩轴" : "编辑中: 接触面") + " | 用 X/Y/Z 调整位置";
        } else if (sel != null && sel.nodeType() == NodeType.DOOR && doorEditTarget == 2
                && sel.doorPreset().motionType() == DoorMotionType.FOLDING) {
            footerHint = "编辑中: 折页门轴 | 用 X/Y/Z 调整门轴位置";
        } else if (sel != null && sel.nodeType() == NodeType.DOOR && (doorEditTarget == 0 || doorEditTarget == 1)) {
            footerHint = (doorEditTarget == 0 ? "编辑中: 起始帧(0%)" : "编辑中: 结束帧(100%)")
                    + " | 用 X/Y/Z 调整" + (toolMode == ToolMode.ROTATE ? "旋转" : "位置");
        } else {
            footerHint = "左键拖拽旋转 3D 视口 | 滚轮缩放";
        }
        g.drawString(font, footerHint, 10, height - 14, BB_TEXT, false);

        if (closeConfirmOpen) {
            renderCloseConfirmBackdropAndCard(g);
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    private void renderCloseConfirmBackdropAndCard(GuiGraphics g) {
        g.fill(0, 0, width, height, 0x80000000);
        int dx = (width - CONFIRM_DIALOG_W) / 2;
        int dy = (height - CONFIRM_DIALOG_H) / 2;

        blitNineSlice(g, dx, dy, CONFIRM_DIALOG_W, CONFIRM_DIALOG_H,
                U_BTN_NORMAL, V_BTN_NORMAL, PATCH_W, PATCH_H, PATCH_BORDER);
        blitNineSlice(g, dx, dy, CONFIRM_DIALOG_W, CONFIRM_HEADER_H,
                U_PANEL_HEADER, V_PANEL_HEADER, PATCH_W, PATCH_H, PATCH_BORDER);

        g.drawString(font, "关闭模型工作台", dx + 8, dy + 5, BB_TEXT_STRONG, false);

        String prompt = "是否保存当前修改？";
        g.drawString(font, prompt, dx + (CONFIRM_DIALOG_W - font.width(prompt)) / 2, dy + 25, BB_TEXT_STRONG, false);

        String hint = hasUnsavedChanges() ? "检测到未保存的更改" : "当前无未保存更改";
        int hintColor = hasUnsavedChanges() ? BB_DOOR_CYAN : BB_TEXT;
        g.drawString(font, hint, dx + (CONFIRM_DIALOG_W - font.width(hint)) / 2, dy + 37, hintColor, false);
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (closeConfirmOpen) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                dismissCloseConfirm();
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                closeConfirmOpen = false;
                saveAndClose();
                return true;
            }
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            openCloseConfirm();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (closeConfirmOpen) return true;
        return super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (closeConfirmOpen) {
            orbiting = false;
            super.mouseClicked(mouseX, mouseY, button);
            return true;
        }
        int sidebarW = Math.min(224, Math.max(168, width / 3));
        if (mouseX < width - sidebarW && mouseY > 26) {
            orbiting = true;
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (closeConfirmOpen) return true;
        if (orbiting) {
            camYawDeg = (camYawDeg + dragX * 0.9) % 360.0;
            camPitchDeg = Math.max(-80.0, Math.min(80.0, camPitchDeg + dragY * 0.7));
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        orbiting = false;
        if (closeConfirmOpen) {
            super.mouseReleased(mouseX, mouseY, button);
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        if (closeConfirmOpen) return true;
        camDistance = Math.max(1.2, Math.min(14.0, camDistance - scrollY * 0.35));
        return true;
    }

    @Override public void renderBackground(GuiGraphics gui) {}
    @Override public boolean isPauseScreen() { return false; }

    private static WidgetSkin renderLayerSkin(RenderLayer layer) {
        if (layer == null) return WidgetSkin.NORMAL;
        return switch (layer) {
            case GLASS -> WidgetSkin.ACTIVE_CYAN;
            case CUTOUT -> WidgetSkin.OUTLINE_CYAN;
            case OPAQUE -> WidgetSkin.ACTIVE_BLUE;
            case AUTO -> WidgetSkin.NORMAL;
        };
    }

    private static WidgetSkin lampModeSkin(LampMode mode) {
        if (mode == null) return WidgetSkin.NORMAL;
        return switch (mode) {
            case ALWAYS -> WidgetSkin.ACTIVE_CYAN;
            case HEADLIGHT -> WidgetSkin.ACTIVE_BLUE;
            case TAILLIGHT -> WidgetSkin.AXIS_X;
            case OFF -> WidgetSkin.NORMAL;
        };
    }

    private static float nextGlassOpacity(float cur) {
        int pct = Math.round(cur * 100f);
        if (pct < 45) return 0.60f;
        if (pct < 70) return 0.80f;
        if (pct < 90) return 1.00f;
        return 0.30f;
    }

    private static String faceShort(Face f) {
        if (f == null) return "北";
        return switch (f) {
            case EAST -> "东";
            case SOUTH -> "南";
            case WEST -> "西";
            default -> "北";
        };
    }

    private static WidgetSkin axisSkin(DoorDirection dir) {
        if (dir == null) return WidgetSkin.NORMAL;
        return switch (dir.axisIndex()) {
            case 0 -> WidgetSkin.AXIS_X;
            case 1 -> WidgetSkin.AXIS_Y;
            default -> WidgetSkin.AXIS_Z;
        };
    }

    private static int doorMotionIconU(DoorMotionType type) {
        if (type == null) return U_ICON_DOOR_SLIDE;
        return switch (type) {
            case PLUG -> U_ICON_DOOR_PLUG;
            case SLIDING -> U_ICON_DOOR_SLIDE;
            case FOLDING -> U_ICON_DOOR_FOLD;
        };
    }

    private static void blitNineSlice(GuiGraphics gui, int x, int y, int w, int h,
                                      int u, int v, int srcW, int srcH, int border) {
        if (w <= 0 || h <= 0) return;
        int bx = Math.min(border, Math.min(w / 2, srcW / 2));
        int by = Math.min(border, Math.min(h / 2, srcH / 2));
        int dstMidW = w - bx * 2;
        int dstMidH = h - by * 2;
        int srcMidW = srcW - bx * 2;
        int srcMidH = srcH - by * 2;

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();

        if (bx > 0 && by > 0) {
            gui.blit(WIDGETS_TEX, x, y, u, v, bx, by, WIDGETS_TEX_W, WIDGETS_TEX_H);
            gui.blit(WIDGETS_TEX, x + w - bx, y, u + srcW - bx, v, bx, by, WIDGETS_TEX_W, WIDGETS_TEX_H);
            gui.blit(WIDGETS_TEX, x, y + h - by, u, v + srcH - by, bx, by, WIDGETS_TEX_W, WIDGETS_TEX_H);
            gui.blit(WIDGETS_TEX, x + w - bx, y + h - by, u + srcW - bx, v + srcH - by, bx, by, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }
        if (dstMidW > 0 && by > 0) {
            gui.blit(WIDGETS_TEX, x + bx, y, dstMidW, by, u + bx, v, srcMidW, by, WIDGETS_TEX_W, WIDGETS_TEX_H);
            gui.blit(WIDGETS_TEX, x + bx, y + h - by, dstMidW, by, u + bx, v + srcH - by, srcMidW, by, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }
        if (bx > 0 && dstMidH > 0) {
            gui.blit(WIDGETS_TEX, x, y + by, bx, dstMidH, u, v + by, bx, srcMidH, WIDGETS_TEX_W, WIDGETS_TEX_H);
            gui.blit(WIDGETS_TEX, x + w - bx, y + by, bx, dstMidH, u + srcW - bx, v + by, bx, srcMidH, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }
        if (dstMidW > 0 && dstMidH > 0) {
            gui.blit(WIDGETS_TEX, x + bx, y + by, dstMidW, dstMidH, u + bx, v + by, srcMidW, srcMidH, WIDGETS_TEX_W, WIDGETS_TEX_H);
        }
    }

    private final class TexturedButton extends Button {
        private final WidgetSkin skin;
        private final int iconU;

        TexturedButton(int x, int y, int w, int h, Component message, WidgetSkin skin, int iconU, OnPress onPress) {
            super(x, y, w, h, message, onPress, DEFAULT_NARRATION);
            this.skin = skin;
            this.iconU = iconU;
        }

        @Override
        protected void renderWidget(GuiGraphics gui, int mouseX, int mouseY, float partialTick) {
            int bx = getX();
            int by = getY();
            int bw = getWidth();
            int bh = getHeight();
            boolean hovered = isHoveredOrFocused();
            int u = hovered ? skin.hoverU : skin.u;
            int v = hovered ? skin.hoverV : skin.v;
            blitNineSlice(gui, bx, by, bw, bh, u, v, PATCH_W, PATCH_H, PATCH_BORDER);

            String label = getMessage().getString();
            int iconSize = iconU >= 0 ? Math.min(10, Math.max(8, bh - 4)) : 0;
            int iconGap = iconSize > 0 ? 3 : 0;
            int maxTextW = Math.max(8, bw - 6 - iconSize - iconGap);
            String trimmed = font.plainSubstrByWidth(label, maxTextW);
            int textW = font.width(trimmed);
            int totalW = iconSize + iconGap + textW;
            int startX = bx + Math.max(3, (bw - totalW) / 2);

            if (iconSize > 0) {
                int iconY = by + (bh - iconSize) / 2;
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                gui.blit(WIDGETS_TEX, startX, iconY, iconSize, iconSize,
                        iconU, V_ICON_ROW, ICON_SRC_SIZE, ICON_SRC_SIZE,
                        WIDGETS_TEX_W, WIDGETS_TEX_H);
            }
            int textX = startX + iconSize + iconGap;
            int textY = by + Math.max(1, (bh - 7) / 2);
            gui.drawString(font, trimmed, textX, textY, skin.textColor, false);
        }
    }
}
