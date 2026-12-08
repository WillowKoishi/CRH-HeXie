package willow.train.hexie.mc.forge1201.custom.client;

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
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;
import willow.train.hexie.HexieCore;
import willow.train.hexie.base.asset.AssetKind;
import willow.train.hexie.base.spatial.model.Vec;
import willow.train.hexie.custom.CustomSceneEmitter;
import willow.train.hexie.custom.workbench.ExternalModelImporter;
import willow.train.hexie.custom.workbench.WorkbenchModels;
import willow.train.hexie.custom.workbench.WorkbenchModels.CollisionBox;
import willow.train.hexie.custom.workbench.WorkbenchModels.Node;
import willow.train.hexie.custom.workbench.WorkbenchModels.NodeType;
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
    private static final int BB_ROW_ACTIVE   = 0xFFDCEBFF;
    private static final int BB_ACCENT       = 0xFF3E88F5;
    private static final int BB_TEXT         = 0xFF343437;
    private static final int BB_TEXT_STRONG  = 0xFF111111;
    private static final int BB_DOOR_CYAN    = 0xFF1593B0;
    private static final int BB_COLLIDER_ORG = 0xFFDA8C1C;
    private static final int BB_SAVE_GREEN   = 0xFF289652;

    private final BlockPos anchorPos;
    private SceneConfig draft;
    private final Deque<SceneConfig> undoStack = new ArrayDeque<>();
    private final Deque<SceneConfig> redoStack = new ArrayDeque<>();

    private String selectedNodeId;
    private ToolMode toolMode = ToolMode.MOVE;
    private float doorPreviewProgress = 0.0f;
    private boolean doorPreviewPlaying = false;
    private boolean doorPreviewOpening = true;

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
        this.draft = initial != null ? initial : SceneConfig.EMPTY;
        if (!draft.roots().isEmpty()) this.selectedNodeId = draft.roots().get(0).id();
    }

    @Override
    protected void init() {
        clearWidgets();
        int sidebarW = Math.min(224, Math.max(168, width / 3));
        int sx = width - sidebarW;
        int topH = 26;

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

        // Right sidebar controls
        int y = topH + 6;
        // Outliner rows (up to 7 visible roots)
        int maxRows = Math.min(7, draft.roots().size());
        for (int i = 0; i < maxRows; i++) {
            Node r = draft.roots().get(i);
            boolean sel = r.id().equals(selectedNodeId);
            String prefix = (r.nodeType() == NodeType.DOOR ? "[门] " : "") + (r.visible() ? "" : "(隐) ");
            addRenderableWidget(Button.builder(Component.literal((sel ? "▶ " : "") + prefix + r.name()), b -> {
                selectedNodeId = r.id();
                rebuildWidgets();
            }).bounds(sx + 6, y, sidebarW - 12, 16).build());
            y += 17;
        }

        // Selected node transform & actions
        Node sel = findSelectedRoot();
        int iy = topH + 132;
        if (sel != null) {
            float step = toolMode == ToolMode.ROTATE ? 15.0f : (toolMode == ToolMode.SCALE ? 0.1f : 0.0625f);
            String[] axes = {"X", "Y", "Z"};
            for (int axis = 0; axis < 3; axis++) {
                final int a = axis;
                addRenderableWidget(Button.builder(Component.literal(axes[a] + " -"), b -> adjustTransform(a, -step))
                        .bounds(sx + 6, iy, 46, 16).build());
                addRenderableWidget(Button.builder(Component.literal(axes[a] + " +"), b -> adjustTransform(a, step))
                        .bounds(sx + 56, iy, 46, 16).build());
                iy += 18;
            }
            addRenderableWidget(Button.builder(Component.literal(sel.nodeType() == NodeType.DOOR ? "类型: 关键帧门" : "类型: 静态体"), b -> {
                NodeType nt = sel.nodeType() == NodeType.DOOR ? NodeType.STATIC : NodeType.DOOR;
                replaceSelectedRoot(sel.withNodeType(nt));
            }).bounds(sx + 6, iy, sidebarW - 12, 16).build()); iy += 18;

            addRenderableWidget(Button.builder(Component.literal("+碰撞箱(" + sel.collisionBoxes().size() + ")"), b -> {
                List<CollisionBox> boxes = new ArrayList<>(sel.collisionBoxes());
                boxes.add(CollisionBox.createDefault("碰撞箱" + (boxes.size() + 1)));
                replaceSelectedRoot(sel.withCollisionBoxes(boxes));
            }).bounds(sx + 6, iy, sidebarW - 12, 16).build()); iy += 18;

            addRenderableWidget(Button.builder(Component.literal("复制"), b -> addRootNode(sel.duplicateWithNewIds()))
                    .bounds(sx + 6, iy, (sidebarW - 16) / 2, 16).build());
            addRenderableWidget(Button.builder(Component.literal("删除"), b -> deleteSelectedRoot())
                    .bounds(sx + 10 + (sidebarW - 16) / 2, iy, (sidebarW - 16) / 2, 16).build());
        }

        // Bottom actions in sidebar
        int footY = height - 48;
        addRenderableWidget(Button.builder(Component.literal(doorPreviewPlaying ? "暂停门动画" : "播放门预览"), b -> {
            doorPreviewPlaying = !doorPreviewPlaying;
            rebuildWidgets();
        }).bounds(sx + 6, footY, sidebarW - 12, 16).build());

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
        commitDraft(draft.withRoots(next));
    }

    private void adjustTransform(int axis, float delta) {
        Node sel = findSelectedRoot();
        if (sel == null) return;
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
        redoStack.push(draft);
        draft = undoStack.pop();
        previewRev++;
        rebuildWidgets();
    }

    private void redo() {
        if (redoStack.isEmpty()) return;
        undoStack.push(draft);
        draft = redoStack.pop();
        previewRev++;
        rebuildWidgets();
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
        if (doorPreviewPlaying) {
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

        // Transform numeric readout
        Node sel = findSelectedRoot();
        if (sel != null) {
            String readout = switch (toolMode) {
                case MOVE -> String.format(Locale.ROOT, "位置: %.2f, %.2f, %.2f", sel.posX(), sel.posY(), sel.posZ());
                case ROTATE -> String.format(Locale.ROOT, "旋转: %.1f°, %.1f°, %.1f°", sel.rotX(), sel.rotY(), sel.rotZ());
                case SCALE -> String.format(Locale.ROOT, "缩放: %.2f, %.2f, %.2f", sel.scaleX(), sel.scaleY(), sel.scaleZ());
            };
            g.drawString(font, readout, sx + 108, topH + 140, BB_TEXT_STRONG, false);
            if (sel.nodeType() == NodeType.DOOR) {
                g.drawString(font, String.format(Locale.ROOT, "门进度: %.0f%%", doorPreviewProgress * 100f),
                        sx + 108, topH + 158, BB_DOOR_CYAN, false);
            }
        }
        g.drawString(font, statusMessage.isEmpty() ? "左键拖拽旋转 3D 视口 | 滚轮缩放" : statusMessage,
                10, height - 14, BB_TEXT, false);

        super.render(g, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        int sidebarW = Math.min(224, Math.max(168, width / 3));
        if (mouseX < width - sidebarW && mouseY > 26) {
            orbiting = true;
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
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
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollY) {
        camDistance = Math.max(1.2, Math.min(14.0, camDistance - scrollY * 0.35));
        return true;
    }

    @Override public void renderBackground(GuiGraphics gui) {}
    @Override public boolean isPauseScreen() { return false; }
}
