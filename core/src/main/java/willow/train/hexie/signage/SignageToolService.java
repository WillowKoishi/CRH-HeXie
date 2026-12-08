package willow.train.hexie.signage;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import willow.train.hexie.base.archive.ArchiveParticipant;
import willow.train.hexie.base.asset.AssetHash;
import willow.train.hexie.base.space.AttachmentData;
import willow.train.hexie.base.space.BlockId;
import willow.train.hexie.base.space.BlockSpace;
import willow.train.hexie.base.space.BlockStateData;
import willow.train.hexie.base.space.payload.CellPayload;
import willow.train.hexie.base.space.payload.CouplerCellData;
import willow.train.hexie.base.space.payload.HeadCellData;
import willow.train.hexie.base.space.payload.SignageAttachmentPayload;
import willow.train.hexie.base.space.payload.SignageCellData;
import willow.train.hexie.base.spatial.model.Cell;
import willow.train.hexie.base.spatial.model.Face;
import willow.train.hexie.signage.PanelAttachmentPicker.HitResult;
import willow.train.hexie.signage.PanelConversionCatalog.ConversionPlan;
import willow.train.hexie.signage.PanelConversionCatalog.ConversionResult;
import willow.train.hexie.signage.PanelConversionCatalog.ConversionTool;
import willow.train.hexie.signage.PanelConversionCatalog.RevertPlan;
import willow.train.hexie.signage.SignagePanelEnums.PanelAttachmentHitKind;
import willow.train.hexie.signage.SignagePanelEnums.PanelDisplayColumnKind;
import willow.train.hexie.signage.SignagePanelEnums.PanelDisplayMountKind;

/**
 * Z8 pure-Java signage tool rules, unified {@link BlockSpace} mutations, and strong-typed
 * API-4 {@link ArchiveParticipant} ({@code "hexie:signage"}).
 *
 * <p>Enforces exact {@code H:\hexie} tool invariants verbatim:
 * <ul>
 *   <li><b>White Brush ({@code hexie:brush}) is REMOVE ONLY</b> ({@code Brush.java},
 *       {@code PanelAttachmentRemoval.java}): removes only the clicked attachment / reverts
 *       legacy converted panels on static blocks; locked on moving carriages; NEVER copies,
 *       pastes, converts, or opens editors.</li>
 *   <li><b>CRH2A head, SS7D head, and 25G DC600V end-face editors strictly require
 *       {@code hexie:colored_brush}</b> ({@code HeadNumberInteraction}, {@code LocoBlockInteract},
 *       {@code Carriage25GEndFaceBlock}, {@code Carriage25CreateCompat}): ZERO bare-hand editing.</li>
 *   <li><b>Colored Brush durability</b> ({@code ColoredBrush.java}): 256 max uses; transitions to
 *       White Brush when durability {@code < 2}.</li>
 *   <li><b>Moving-carriage {@code contentOnly} semantics</b> ({@code CreatePanelEditor},
 *       {@code CreatePanelEditTarget}, {@code CreateCarriageNumberTarget}): edits text/color only
 *       while preserving layout/orientation/slot/offset/x/y, and permits {@code PanelText} edits
 *       only on existing non-blank labels.</li>
 *   <li><b>Zero SNBT / zero raw byte blobs</b>: operates exclusively through Z0 strong-typed
 *       {@link SignageCellData}, {@link HeadCellData}, {@link CouplerCellData},
 *       {@link SignageAttachmentPayload}, and typed {@link ArchiveParticipant.SectionData}.</li>
 * </ul>
 */
public final class SignageToolService implements ArchiveParticipant {

    public static final String SECTION_ID = "hexie:signage";
    public static final BlockId SIGNAGE_ATTACHMENT_KIND = AttachmentData.KIND_SIGNAGE;

    // Exact pack head & end-face block IDs (verbatim from BlockInit.java & Carriage25Blocks.java)
    public static final BlockId BLOCK_CRH2A_HEAD            = BlockId.hexie("crh2a_head");
    public static final BlockId BLOCK_SS7D_HEAD             = BlockId.hexie("ss7d_head");
    public static final BlockId BLOCK_CARRIAGE25G_ENDFACE   = BlockId.hexie("carriage25g_endface_dc600");

    /** Exact ColoredBrush max durability from {@code ColoredBrush.java:67,85,91,96}. */
    public static final int COLORED_BRUSH_MAX_DURABILITY = 256;

    /** Signage-relevant item tools classified from item IDs. */
    public enum SignageTool {
        EMPTY_HAND,
        WHITE_BRUSH,
        COLORED_BRUSH,
        HARMONY_WRENCH,
        LACQUERED_BOARD_ITEM,
        STICKER_ITEM,
        PANEL_TEXT_ITEM,
        CRH_LOGO_ITEM,
        ELECTRONIC_SIGNAGE_ITEM,
        CARRIAGE_NUMBER_DISPLAY_ITEM,
        OTHER;

        public static SignageTool fromItemId(BlockId itemId) {
            if (itemId == null) return EMPTY_HAND;
            if (PanelConversionCatalog.ITEM_BRUSH.equals(itemId)) return WHITE_BRUSH;
            if (PanelConversionCatalog.ITEM_COLORED_BRUSH.equals(itemId)) return COLORED_BRUSH;
            if (PanelConversionCatalog.ITEM_HARMONY_WRENCH.equals(itemId)
                    || PanelConversionCatalog.ITEM_FLOOR_SWITCHER_LEGACY.equals(itemId)) {
                return HARMONY_WRENCH;
            }
            if (PanelConversionCatalog.ITEM_LACQUERED_BOARD.equals(itemId)) return LACQUERED_BOARD_ITEM;
            if (PanelConversionCatalog.ITEM_STICKER.equals(itemId)) return STICKER_ITEM;
            if (PanelConversionCatalog.ITEM_PANEL_TEXT.equals(itemId)) return PANEL_TEXT_ITEM;
            if (PanelConversionCatalog.ITEM_CRH_LOGO.equals(itemId)) return CRH_LOGO_ITEM;
            if (PanelConversionCatalog.CRH2A_ELECTRONIC_SIGNAGE.equals(itemId)) return ELECTRONIC_SIGNAGE_ITEM;
            if (PanelConversionCatalog.CRH2A_CARRIAGE_NUMBER_DISPLAY.equals(itemId)) return CARRIAGE_NUMBER_DISPLAY_ITEM;
            return OTHER;
        }
    }

    /** All 10 carriage signage editors supported across static worlds and moving carriages. */
    public enum SignageEditorKind {
        CARRIAGE_TYPE_SIGN,
        CARRIAGE_NO_SIGN,
        LACQUERED_BOARD,
        TRAIN_SPEED_SIGN,
        ELECTRONIC_CARRIAGE_NUMBER,
        PANEL_TEXT,
        VEHICLE_MARKINGS,
        CRH2A_HEAD_NUMBER,
        SS7D_NUMBER,
        END_FACE_25G
    }

    /** High-level interaction decision returned by {@link #resolveInteraction}. */
    public enum ActionKind {
        PASS,
        FAIL,
        OPEN_EDITOR,
        REMOVE_ATTACHMENT,
        CONVERT_PANEL,
        INSTALL_DISPLAY,
        SWAP_DISPLAY,
        ATTACH_HARMONY,
        TOGGLE_HARMONY,
        TOGGLE_DESCRIPTION_SIDE,
        MIRROR_LEGACY_SIGN
    }

    /** Result of evaluating a tool interaction against a static or moving signage target. */
    public record InteractionDecision(
            ActionKind action,
            Optional<SignageEditorKind> editor,
            int slot,
            boolean contentOnly
    ) {
        public static final InteractionDecision PASS = new InteractionDecision(ActionKind.PASS, Optional.empty(), 0, false);
        public static final InteractionDecision FAIL = new InteractionDecision(ActionKind.FAIL, Optional.empty(), 0, false);

        public InteractionDecision {
            Objects.requireNonNull(action, "action");
            Objects.requireNonNull(editor, "editor");
        }

        public static InteractionDecision openEditor(SignageEditorKind editor, int slot, boolean contentOnly) {
            return new InteractionDecision(ActionKind.OPEN_EDITOR, Optional.of(Objects.requireNonNull(editor, "editor")),
                    Math.max(0, slot), contentOnly);
        }

        public static InteractionDecision simple(ActionKind action, int slot) {
            return new InteractionDecision(action, Optional.empty(), Math.max(0, slot), false);
        }
    }

    /** Outcome of a ColoredBrush durability step ({@code ColoredBrush.onEffectiveUse}). */
    public record BrushDurabilityResult(int remainingDurability, boolean convertedToWhiteBrush) {}

    /** Outcome of a White Brush single-attachment removal ({@code PanelAttachmentRemoval.remove}). */
    public record RemovalOutcome(boolean changed, boolean refused, Optional<BlockId> recoveredItem) {
        public static final RemovalOutcome PASS = new RemovalOutcome(false, false, Optional.empty());
        public static final RemovalOutcome REFUSED = new RemovalOutcome(false, true, Optional.empty());

        public RemovalOutcome {
            Objects.requireNonNull(recoveredItem, "recoveredItem");
        }

        public static RemovalOutcome removed(Optional<BlockId> recoveredItem) {
            return new RemovalOutcome(true, false, recoveredItem);
        }
    }

    /** Outcome of installing an electronic display ({@code PassengerDisplayInstallation.install}). */
    public record DisplayInstallOutcome(boolean changed, boolean consumedItem) {
        public static final DisplayInstallOutcome FAILED = new DisplayInstallOutcome(false, false);
    }

    public SignageToolService() {}

    // =========================================================================
    // 1. Colored Brush Durability Math (1:1 to ColoredBrush.java:65-108)
    // =========================================================================

    /**
     * Applies one effective brush use (panel conversion or appearance repaint):
     * transitions to White Brush ({@code hexie:brush}) when {@code currentDurability < 2}
     * (verbatim {@code ColoredBrush.onEffectiveUse:101-108}).
     */
    public static BrushDurabilityResult consumeColoredBrushDurability(int currentDurability) {
        if (currentDurability < 2) {
            return new BrushDurabilityResult(0, true);
        }
        return new BrushDurabilityResult(Math.min(COLORED_BRUSH_MAX_DURABILITY, currentDurability) - 1, false);
    }

    public static boolean isColoredBrushBarVisible(int durability) {
        return durability < COLORED_BRUSH_MAX_DURABILITY;
    }

    public static int coloredBrushBarWidth(int durability) {
        return Math.round(((float) durability) / COLORED_BRUSH_MAX_DURABILITY * 13.0f);
    }

    /** Hue in {@code [0, 1/3]} matching {@code Mth.hsvToRgb(Math.max(0, dur/256f) / 3f, 1f, 1f)}. */
    public static float coloredBrushBarHue(int durability) {
        float pct = Math.max(0.0f, ((float) durability) / COLORED_BRUSH_MAX_DURABILITY);
        return pct / 3.0f;
    }

    // =========================================================================
    // 2. Strict Tool Authorization Rules (White Brush = REMOVE ONLY; Head/SS7D/25G = ColoredBrush ONLY)
    // =========================================================================

    /**
     * Authoritative permission check for opening any of the 10 signage editors.
     *
     * <p>Enforces every {@code H:\hexie} rule verbatim:
     * <ul>
     *   <li>{@link SignageTool#WHITE_BRUSH} is NEVER allowed to open any editor (remove-only);</li>
     *   <li>{@link SignageEditorKind#CRH2A_HEAD_NUMBER}, {@link SignageEditorKind#SS7D_NUMBER},
     *       and {@link SignageEditorKind#END_FACE_25G} strictly require {@link SignageTool#COLORED_BRUSH}
     *       (and {@code !sneaking} for 25G end face) — ZERO bare-hand edit;</li>
     *   <li>All 4 legacy signs and {@link SignageEditorKind#VEHICLE_MARKINGS} require {@link SignageTool#COLORED_BRUSH};</li>
     *   <li>{@link SignageEditorKind#ELECTRONIC_CARRIAGE_NUMBER} requires {@link SignageTool#HARMONY_WRENCH};</li>
     *   <li>{@link SignageEditorKind#PANEL_TEXT} accepts {@link SignageTool#PANEL_TEXT_ITEM}, or
     *       {@code sneaking + both hands empty} when clicking an existing non-blank label; on moving
     *       carriages, BOTH tools require an existing non-blank label ({@code hasExistingNonBlankLabel == true}).</li>
     * </ul>
     */
    public static boolean canOpenEditor(
            SignageEditorKind editor,
            SignageTool activeTool,
            SignageTool otherHandTool,
            boolean sneaking,
            boolean movingCarriage,
            boolean mayBuild,
            boolean spectator,
            boolean hasExistingNonBlankLabel) {
        if (editor == null || activeTool == null || !mayBuild || spectator) {
            return false;
        }
        // White Brush is strictly REMOVE ONLY — never opens any editor (including empty main hand + offhand White Brush).
        if (activeTool == SignageTool.WHITE_BRUSH
                || (activeTool == SignageTool.EMPTY_HAND && otherHandTool == SignageTool.WHITE_BRUSH)) {
            return false;
        }
        return switch (editor) {
            case CRH2A_HEAD_NUMBER -> activeTool == SignageTool.COLORED_BRUSH
                    || (!movingCarriage && otherHandTool == SignageTool.COLORED_BRUSH);
            case SS7D_NUMBER -> activeTool == SignageTool.COLORED_BRUSH;
            case END_FACE_25G -> !sneaking && (activeTool == SignageTool.COLORED_BRUSH
                    || (activeTool == SignageTool.EMPTY_HAND && otherHandTool == SignageTool.COLORED_BRUSH));
            case CARRIAGE_TYPE_SIGN, CARRIAGE_NO_SIGN, LACQUERED_BOARD, TRAIN_SPEED_SIGN, VEHICLE_MARKINGS ->
                    activeTool == SignageTool.COLORED_BRUSH;
            case ELECTRONIC_CARRIAGE_NUMBER -> activeTool == SignageTool.HARMONY_WRENCH
                    || (activeTool == SignageTool.EMPTY_HAND && otherHandTool == SignageTool.HARMONY_WRENCH);
            case PANEL_TEXT -> {
                if (activeTool == SignageTool.PANEL_TEXT_ITEM) {
                    yield !movingCarriage || hasExistingNonBlankLabel;
                }
                yield sneaking
                        && activeTool == SignageTool.EMPTY_HAND
                        && (otherHandTool == null || otherHandTool == SignageTool.EMPTY_HAND)
                        && hasExistingNonBlankLabel;
            }
        };
    }

    /**
     * Selects the effective editor tool for a moving carriage click (verbatim {@code CreatePanelEditor.editorHand}):
     * checks the requested hand for {@code COLORED_BRUSH}/{@code PANEL_TEXT_ITEM}, falling back on
     * empty main hand to offhand tool or {@code sneaking + empty both hands} for existing {@code PanelText}.
     */
    public static Optional<SignageTool> resolveMovingEditorTool(
            SignageTool mainHand, SignageTool offHand, boolean requestedOffhand, boolean sneaking) {
        SignageTool requested = requestedOffhand ? offHand : mainHand;
        if (isMovingEditorTool(requested)) {
            return Optional.of(requested);
        }
        if (!requestedOffhand && mainHand == SignageTool.EMPTY_HAND) {
            if (isMovingEditorTool(offHand)) {
                return Optional.of(offHand);
            }
            if (sneaking && offHand == SignageTool.EMPTY_HAND) {
                return Optional.of(SignageTool.EMPTY_HAND);
            }
        }
        return Optional.empty();
    }

    private static boolean isMovingEditorTool(SignageTool tool) {
        return tool == SignageTool.COLORED_BRUSH || tool == SignageTool.PANEL_TEXT_ITEM;
    }

    /**
     * Resolves the authoritative signage interaction for a player clicking a block in either a static
     * world or a moving carriage.
     */
    public static InteractionDecision resolveInteraction(
            BlockId blockId,
            SignageTool activeTool,
            SignageTool otherHandTool,
            boolean sneaking,
            boolean movingCarriage,
            boolean mayBuild,
            boolean spectator,
            boolean hasMountedNumberDisplay,
            boolean inDisplaySwapRegion,
            HitResult attachmentHit,
            int lowerMarkingSlot,
            boolean hasAnyMarkingText,
            boolean supportsVehicleMarkings) {
        if (blockId == null || activeTool == null) {
            return InteractionDecision.PASS;
        }
        PanelAttachmentHitKind hitKind = attachmentHit == null ? PanelAttachmentHitKind.NONE : attachmentHit.kind();
        int hitSlot = attachmentHit == null ? 0 : attachmentHit.slot();

        // 1. White Brush: strictly REMOVE ONLY, static world ONLY (PanelAttachmentRemoval.java:44-50, incl. empty main hand + offhand White Brush)
        if (activeTool == SignageTool.WHITE_BRUSH
                || (activeTool == SignageTool.EMPTY_HAND && otherHandTool == SignageTool.WHITE_BRUSH)) {
            if (movingCarriage) return InteractionDecision.PASS;
            if (!mayBuild || spectator) return InteractionDecision.FAIL;
            return hitKind != PanelAttachmentHitKind.NONE
                    ? InteractionDecision.simple(ActionKind.REMOVE_ATTACHMENT, hitSlot)
                    : InteractionDecision.PASS;
        }

        // 2. CRH2A Head / SS7D Head / 25G EndFace: STRICTLY ColoredBrush ONLY (NO bare-hand edit!)
        if (BLOCK_CRH2A_HEAD.equals(blockId)) {
            if (activeTool != SignageTool.COLORED_BRUSH
                    && (movingCarriage || otherHandTool != SignageTool.COLORED_BRUSH)) {
                return InteractionDecision.PASS;
            }
            if (!mayBuild || spectator) return InteractionDecision.FAIL;
            return InteractionDecision.openEditor(SignageEditorKind.CRH2A_HEAD_NUMBER, 0, movingCarriage);
        }
        if (BLOCK_SS7D_HEAD.equals(blockId)) {
            if (activeTool != SignageTool.COLORED_BRUSH) return InteractionDecision.PASS;
            if (!mayBuild || spectator) return InteractionDecision.FAIL;
            return InteractionDecision.openEditor(SignageEditorKind.SS7D_NUMBER, 0, movingCarriage);
        }
        if (BLOCK_CARRIAGE25G_ENDFACE.equals(blockId)) {
            boolean hasBrush = activeTool == SignageTool.COLORED_BRUSH
                    || (activeTool == SignageTool.EMPTY_HAND && otherHandTool == SignageTool.COLORED_BRUSH);
            if (!hasBrush || sneaking) return InteractionDecision.PASS;
            if (!mayBuild || spectator) return InteractionDecision.FAIL;
            return InteractionDecision.openEditor(SignageEditorKind.END_FACE_25G, 0, movingCarriage);
        }

        // 3. Harmony Wrench on mounted electronic carriage number display (static & moving)
        if ((activeTool == SignageTool.HARMONY_WRENCH
                || (activeTool == SignageTool.EMPTY_HAND && otherHandTool == SignageTool.HARMONY_WRENCH))
                && hasMountedNumberDisplay) {
            if (!mayBuild || spectator) return InteractionDecision.FAIL;
            return InteractionDecision.openEditor(SignageEditorKind.ELECTRONIC_CARRIAGE_NUMBER, 0, movingCarriage);
        }

        // 4. Electronic display item installation (static ONLY)
        if (activeTool == SignageTool.ELECTRONIC_SIGNAGE_ITEM
                || activeTool == SignageTool.CARRIAGE_NUMBER_DISPLAY_ITEM) {
            if (movingCarriage) return InteractionDecision.PASS;
            if (!mayBuild || spectator) return InteractionDecision.FAIL;
            return InteractionDecision.simple(ActionKind.INSTALL_DISPLAY, 0);
        }

        // 5. Legacy converted sign blocks (TrainPanelBlock, TrainNoBlock, LacqueredBoardBlock, TrainSpeedSignBlock)
        Optional<SignageEditorKind> legacyEditor = legacyEditorForBlock(blockId);
        if (legacyEditor.isPresent()) {
            if (activeTool == SignageTool.COLORED_BRUSH) {
                if (!mayBuild || spectator) return InteractionDecision.FAIL;
                return InteractionDecision.openEditor(legacyEditor.get(), 0, movingCarriage);
            }
            if (!movingCarriage && activeTool == SignageTool.EMPTY_HAND
                    && (PanelConversionCatalog.TRAIN_BOTTOM_PANEL_BLOCK.equals(blockId)
                        || PanelConversionCatalog.TRAIN_NO_BLOCK.equals(blockId))) {
                return InteractionDecision.simple(ActionKind.MIRROR_LEGACY_SIGN, 0);
            }
            return InteractionDecision.PASS;
        }

        // 6. Plain 25-series panel conversion (static ONLY)
        if (!movingCarriage) {
            ConversionTool convTool = switch (activeTool) {
                case COLORED_BRUSH -> ConversionTool.COLORED_BRUSH;
                case LACQUERED_BOARD_ITEM -> ConversionTool.LACQUERED_BOARD;
                case STICKER_ITEM -> ConversionTool.STICKER;
                default -> null;
            };
            if (convTool != null) {
                boolean matchesPlain = switch (convTool) {
                    case COLORED_BRUSH -> PanelConversionCatalog.canTransformBottom(blockId)
                            || PanelConversionCatalog.canTransformSlab(blockId);
                    case LACQUERED_BOARD -> PanelConversionCatalog.canTransformBottom(blockId);
                    case STICKER -> PanelConversionCatalog.canTransformUpper(blockId);
                };
                if (matchesPlain) {
                    if (!mayBuild || spectator) return InteractionDecision.FAIL;
                    return InteractionDecision.simple(ActionKind.CONVERT_PANEL, 0);
                }
            }
        }

        // 7. Modern VehicleMarkingSurface interactions
        if (supportsVehicleMarkings) {
            if (activeTool == SignageTool.COLORED_BRUSH) {
                if (!mayBuild || spectator) return InteractionDecision.FAIL;
                return InteractionDecision.openEditor(
                        SignageEditorKind.VEHICLE_MARKINGS, Math.max(0, lowerMarkingSlot), movingCarriage);
            }
            if (activeTool == SignageTool.PANEL_TEXT_ITEM) {
                if (!mayBuild || spectator) return InteractionDecision.FAIL;
                if (movingCarriage) {
                    return hitKind == PanelAttachmentHitKind.PANEL_TEXT
                            ? InteractionDecision.openEditor(SignageEditorKind.PANEL_TEXT, hitSlot, true)
                            : InteractionDecision.PASS;
                }
                int slot = hitKind == PanelAttachmentHitKind.PANEL_TEXT ? hitSlot : Math.max(0, lowerMarkingSlot);
                return InteractionDecision.openEditor(SignageEditorKind.PANEL_TEXT, slot, false);
            }
            if (activeTool == SignageTool.CRH_LOGO_ITEM) {
                if (movingCarriage) return InteractionDecision.PASS;
                if (!mayBuild || spectator) return InteractionDecision.FAIL;
                return InteractionDecision.simple(ActionKind.ATTACH_HARMONY, Math.max(0, lowerMarkingSlot));
            }
            if (activeTool == SignageTool.EMPTY_HAND
                    && (otherHandTool == null || otherHandTool == SignageTool.EMPTY_HAND)) {
                if (!mayBuild || spectator) return InteractionDecision.PASS;
                if (!movingCarriage && inDisplaySwapRegion) {
                    return InteractionDecision.simple(ActionKind.SWAP_DISPLAY, 0);
                }
                if (sneaking && hitKind == PanelAttachmentHitKind.PANEL_TEXT) {
                    return InteractionDecision.openEditor(SignageEditorKind.PANEL_TEXT, hitSlot, movingCarriage);
                }
                if (!movingCarriage) {
                    if (hitKind == PanelAttachmentHitKind.PANEL_TEXT) return InteractionDecision.PASS;
                    if (hitKind == PanelAttachmentHitKind.HARMONY) {
                        return InteractionDecision.simple(ActionKind.TOGGLE_HARMONY, hitSlot);
                    }
                    if (lowerMarkingSlot >= 0 && hasAnyMarkingText) {
                        return InteractionDecision.simple(ActionKind.TOGGLE_DESCRIPTION_SIDE, lowerMarkingSlot);
                    }
                }
            }
        } else if (!movingCarriage
                && activeTool == SignageTool.EMPTY_HAND
                && (otherHandTool == null || otherHandTool == SignageTool.EMPTY_HAND)
                && mayBuild && !spectator && inDisplaySwapRegion) {
            return InteractionDecision.simple(ActionKind.SWAP_DISPLAY, 0);
        }

        return InteractionDecision.PASS;
    }

    public static Optional<SignageEditorKind> legacyEditorForBlock(BlockId blockId) {
        if (PanelConversionCatalog.TRAIN_BOTTOM_PANEL_BLOCK.equals(blockId)) {
            return Optional.of(SignageEditorKind.CARRIAGE_TYPE_SIGN);
        }
        if (PanelConversionCatalog.TRAIN_NO_BLOCK.equals(blockId)) {
            return Optional.of(SignageEditorKind.CARRIAGE_NO_SIGN);
        }
        if (PanelConversionCatalog.LAQUERED_BOARD_BLOCK.equals(blockId)) {
            return Optional.of(SignageEditorKind.LACQUERED_BOARD);
        }
        if (PanelConversionCatalog.TRAIN_SPEED_BLOCK.equals(blockId)) {
            return Optional.of(SignageEditorKind.TRAIN_SPEED_SIGN);
        }
        return Optional.empty();
    }

    // =========================================================================
    // 3. White Brush Remove-Only Operations Over Unified BlockSpace
    // =========================================================================

    /**
     * Erases a specific surface signage attachment by UUID (White Brush remove-only).
     * Refused on moving carriages.
     */
    public boolean removeSignageAttachment(BlockSpace space, UUID attachmentId) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(attachmentId, "attachmentId");
        if (space.isCarriageSpace()) return false;
        Optional<AttachmentData> existing = space.attachment(attachmentId);
        if (existing.isPresent() && !isSignageAttachment(existing.get())) {
            return false;
        }
        return space.removeAttachment(attachmentId);
    }

    /**
     * Executes White Brush removal of the single clicked panel attachment over {@code space},
     * matching {@code PanelAttachmentRemoval.java:62-146} verbatim. Refused on moving carriages.
     */
    public RemovalOutcome removePanelAttachment(
            BlockSpace space, HitResult hit, PanelMarkingProfile fallbackProfile) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(hit, "hit");
        if (space.isCarriageSpace()) {
            return RemovalOutcome.REFUSED;
        }
        if (!hit.isHit()) {
            return RemovalOutcome.PASS;
        }
        Cell root = hit.rootCell();
        BlockStateData state = space.getBlock(root);
        if (state.isAir()) {
            return RemovalOutcome.PASS;
        }

        return switch (hit.kind()) {
            case SIGN, NUMBER -> {
                boolean isNumber = hit.kind() == PanelAttachmentHitKind.NUMBER;
                PanelDisplayMountKind current = PanelDisplayMountKind.fromName(
                        state.propertyOrDefault(PanelConversionCatalog.PROP_DISPLAY_MOUNT, "none"));
                PanelDisplayMountKind nextMount = current.remove(isNumber);
                if (nextMount == current) yield RemovalOutcome.PASS;
                BlockStateData next = state.withProperty(
                        PanelConversionCatalog.PROP_DISPLAY_MOUNT, nextMount.serializedName());
                if (nextMount == PanelDisplayMountKind.NONE) {
                    next = next.withProperty(
                            PanelConversionCatalog.PROP_DISPLAY_COLUMN, PanelDisplayColumnKind.ROOT.serializedName());
                }
                if (isNumber) {
                    next = clearPassengerNumberPayload(next);
                }
                if (!space.setBlock(root, next)) yield RemovalOutcome.REFUSED;
                BlockId recovered = isNumber
                        ? PanelConversionCatalog.CRH2A_CARRIAGE_NUMBER_DISPLAY
                        : PanelConversionCatalog.CRH2A_ELECTRONIC_SIGNAGE;
                yield RemovalOutcome.removed(Optional.of(recovered));
            }
            case LEGACY -> {
                Optional<RevertPlan> planOpt = PanelConversionCatalog.planRevert(state);
                if (planOpt.isEmpty()) yield RemovalOutcome.PASS;
                RevertPlan plan = planOpt.get();
                if (plan.plainState().equals(state)) yield RemovalOutcome.PASS;
                if (!space.setBlock(root, plan.plainState())) yield RemovalOutcome.REFUSED;
                yield RemovalOutcome.removed(plan.recoveredItem());
            }
            case PANEL_TEXT -> {
                Optional<SignageCellData.VehicleMarkingPanel> panelOpt =
                        state.payloadAs(SignageCellData.VehicleMarkingPanel.class);
                if (panelOpt.isEmpty()) yield RemovalOutcome.PASS;
                int slot = hit.slot();
                if (slot < 0 || slot > 1) yield RemovalOutcome.PASS;
                SignDataModels.VehicleMarkingData current = fromCellData(panelOpt.get());
                if (current.panelText(slot).isEmpty()) yield RemovalOutcome.PASS;
                SignDataModels.VehicleMarkingData updated = current.withPanelText(slot, PanelTextData.EMPTY);
                if (!space.setBlock(root, state.withPayload(toCellData(updated)))) yield RemovalOutcome.REFUSED;
                yield RemovalOutcome.removed(Optional.of(PanelConversionCatalog.ITEM_PANEL_TEXT));
            }
            case HARMONY -> {
                Optional<SignageCellData.VehicleMarkingPanel> panelOpt =
                        state.payloadAs(SignageCellData.VehicleMarkingPanel.class);
                if (panelOpt.isEmpty()) yield RemovalOutcome.PASS;
                int slot = hit.slot();
                if (slot < 0 || slot > 1) yield RemovalOutcome.PASS;
                SignDataModels.VehicleMarkingData current = fromCellData(panelOpt.get());
                if (current.harmony(slot) == 0) yield RemovalOutcome.PASS;
                SignDataModels.VehicleMarkingData updated = current.withHarmony(slot, 0);
                if (!space.setBlock(root, state.withPayload(toCellData(updated)))) yield RemovalOutcome.REFUSED;
                yield RemovalOutcome.removed(Optional.of(PanelConversionCatalog.ITEM_CRH_LOGO));
            }
            case MARKING_FIELDS -> {
                Optional<SignageCellData.VehicleMarkingPanel> panelOpt =
                        state.payloadAs(SignageCellData.VehicleMarkingPanel.class);
                if (panelOpt.isEmpty()) yield RemovalOutcome.PASS;
                PanelMarkingProfile profile = fallbackProfile != null
                        ? fallbackProfile
                        : PanelMarkingProfile.inferFromModelName(state.blockId().path());
                SignDataModels.VehicleMarkingData cleared =
                        fromCellData(panelOpt.get()).clearMarkingText(profile);
                if (!space.setBlock(root, state.withPayload(toCellData(cleared)))) yield RemovalOutcome.REFUSED;
                yield RemovalOutcome.removed(Optional.empty());
            }
            case NONE -> RemovalOutcome.PASS;
        };
    }

    // =========================================================================
    // 4. Static Panel Conversion, Display Mount & Direct Gesture Mutations
    // =========================================================================

    /** Applies a static plain-panel -> legacy-sign conversion (refused on moving carriages). */
    public ConversionResult applyPanelConversion(BlockSpace space, Cell cell, ConversionTool tool) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        if (space.isCarriageSpace() || tool == null) {
            return ConversionResult.NOT_APPLICABLE;
        }
        BlockStateData current = space.getBlock(cell);
        ConversionResult result = PanelConversionCatalog.evaluateConversion(current, tool);
        if (!result.isReady()) {
            return result;
        }
        ConversionPlan plan = result.plan().get();
        return space.setBlock(cell, plan.targetState()) ? result : ConversionResult.MUTATION_FAILED;
    }

    /** Installs or repositions an electronic display on a static panel (verbatim {@code PassengerDisplayInstallation.install}). */
    public DisplayInstallOutcome applyDisplayInstall(
            BlockSpace space, Cell rootCell, boolean number, PanelDisplayColumnKind column) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(rootCell, "rootCell");
        if (space.isCarriageSpace() || column == null) {
            return DisplayInstallOutcome.FAILED;
        }
        BlockStateData state = space.getBlock(rootCell);
        if (state.isAir() || !state.properties().containsKey(PanelConversionCatalog.PROP_DISPLAY_MOUNT)) {
            return DisplayInstallOutcome.FAILED;
        }
        PanelDisplayMountKind current = PanelDisplayMountKind.fromName(
                state.propertyOrDefault(PanelConversionCatalog.PROP_DISPLAY_MOUNT, "none"));
        PanelDisplayColumnKind currentCol = PanelDisplayColumnKind.fromName(
                state.propertyOrDefault(PanelConversionCatalog.PROP_DISPLAY_COLUMN, "root"));
        PanelDisplayMountKind next = current.add(number);
        if (current == next && currentCol == column) {
            return DisplayInstallOutcome.FAILED;
        }
        BlockStateData updated = state
                .withProperty(PanelConversionCatalog.PROP_DISPLAY_MOUNT, next.serializedName())
                .withProperty(PanelConversionCatalog.PROP_DISPLAY_COLUMN, column.serializedName());
        if (!space.setBlock(rootCell, updated)) {
            return DisplayInstallOutcome.FAILED;
        }
        return new DisplayInstallOutcome(true, current != next);
    }

    /** Swaps mounted electronic display left/right handedness on a static panel. */
    public boolean applyDisplaySwap(BlockSpace space, Cell rootCell) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(rootCell, "rootCell");
        if (space.isCarriageSpace()) return false;
        BlockStateData state = space.getBlock(rootCell);
        PanelDisplayMountKind current = PanelDisplayMountKind.fromName(
                state.propertyOrDefault(PanelConversionCatalog.PROP_DISPLAY_MOUNT, "none"));
        if (current == PanelDisplayMountKind.NONE) return false;
        PanelDisplayMountKind swapped = current.swap();
        return space.setBlock(rootCell,
                state.withProperty(PanelConversionCatalog.PROP_DISPLAY_MOUNT, swapped.serializedName()));
    }

    /** Attaches a CRH Harmony emblem (direction 1 = left) if the slot is empty (static ONLY, verbatim {@code CRHLogoItem}). */
    public boolean applyHarmonyAttach(BlockSpace space, Cell rootCell, int slot) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(rootCell, "rootCell");
        if (space.isCarriageSpace() || slot < 0 || slot > 1) return false;
        BlockStateData state = space.getBlock(rootCell);
        if (state.isAir()) return false;
        SignDataModels.VehicleMarkingData current = state.payloadAs(SignageCellData.VehicleMarkingPanel.class)
                .map(SignageToolService::fromCellData)
                .orElseGet(() -> SignDataModels.VehicleMarkingData.defaultFor(
                        PanelMarkingProfile.inferFromModelName(state.blockId().path())));
        if (current.harmony(slot) != 0) return false;
        return space.setBlock(rootCell, state.withPayload(toCellData(current.withHarmony(slot, 1))));
    }

    /** Toggles an installed CRH Harmony emblem direction {@code 1 <-> 2} (static ONLY). */
    public boolean applyHarmonyToggle(BlockSpace space, Cell rootCell, int slot) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(rootCell, "rootCell");
        if (space.isCarriageSpace() || slot < 0 || slot > 1) return false;
        BlockStateData state = space.getBlock(rootCell);
        Optional<SignageCellData.VehicleMarkingPanel> panelOpt = state.payloadAs(SignageCellData.VehicleMarkingPanel.class);
        if (panelOpt.isEmpty()) return false;
        SignDataModels.VehicleMarkingData current = fromCellData(panelOpt.get());
        if (current.harmony(slot) == 0) return false;
        return space.setBlock(rootCell, state.withPayload(toCellData(current.toggleHarmony(slot))));
    }

    /** Selects the clicked lower slot and flips {@code descriptionLeft} when marking text exists (static ONLY). */
    public boolean applyDescriptionToggle(BlockSpace space, Cell rootCell, int slot) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(rootCell, "rootCell");
        if (space.isCarriageSpace() || slot < 0 || slot > 1) return false;
        BlockStateData state = space.getBlock(rootCell);
        Optional<SignageCellData.VehicleMarkingPanel> panelOpt = state.payloadAs(SignageCellData.VehicleMarkingPanel.class);
        if (panelOpt.isEmpty()) return false;
        SignDataModels.VehicleMarkingData current = fromCellData(panelOpt.get());
        if (!current.hasAnyMarkingText()) return false;
        SignDataModels.VehicleMarkingData updated = current.withMarkingSlot(slot).toggleDescription();
        return space.setBlock(rootCell, state.withPayload(toCellData(updated)));
    }

    /** Flips legacy sign mirror state (bare hand on static {@code TrainPanelBlock} / {@code TrainNoBlock}). */
    public boolean applyLegacyMirror(BlockSpace space, Cell cell) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        if (space.isCarriageSpace()) return false;
        BlockStateData state = space.getBlock(cell);
        if (PanelConversionCatalog.TRAIN_BOTTOM_PANEL_BLOCK.equals(state.blockId())) {
            boolean cur = state.booleanProperty(PanelConversionCatalog.PROP_OPEN, false);
            return space.setBlock(cell, state.withProperty(PanelConversionCatalog.PROP_OPEN, Boolean.toString(!cur)));
        }
        if (PanelConversionCatalog.TRAIN_NO_BLOCK.equals(state.blockId())) {
            SignageCellData.CarriageNoSign cur = state.payloadAs(SignageCellData.CarriageNoSign.class)
                    .orElse(SignageCellData.CarriageNoSign.DEFAULT);
            return space.setBlock(cell, state.withPayload(cur.mirrored()));
        }
        return false;
    }

    /** Places a typed {@link SignageAttachmentPayload} onto {@code cell} with a fresh UUID. */
    public UUID putSignageAttachment(BlockSpace space, Cell cell, SignageAttachmentPayload payload) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(payload, "payload");
        UUID id = UUID.randomUUID();
        space.putAttachment(cell, AttachmentData.signage(id, payload));
        return id;
    }

    // =========================================================================
    // 5. Unified Protocol Submit Mutators Over BlockSpace (Static + Moving contentOnly)
    // =========================================================================

    public boolean applyCarriageTypeSign(BlockSpace space, Cell cell, SignageProtocol.CarriageTypeSignSubmit submit) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(submit, "submit");
        BlockStateData state = space.getBlock(cell);
        if (state.isAir()) return false;
        SignageCellData.CarriageTypeSign next = new SignageCellData.CarriageTypeSign(
                Arrays.asList(submit.fields()), submit.colorRgb());
        return space.setBlock(cell, state.withPayload(next));
    }

    public boolean applyCarriageNoSign(BlockSpace space, Cell cell, SignageProtocol.CarriageNoSignSubmit submit) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(submit, "submit");
        BlockStateData state = space.getBlock(cell);
        if (state.isAir()) return false;
        SignageCellData.CarriageNoSign current = state.payloadAs(SignageCellData.CarriageNoSign.class)
                .orElse(SignageCellData.CarriageNoSign.DEFAULT);
        boolean nextLeft = space.isCarriageSpace() ? current.leftSide() : submit.left();
        SignageCellData.CarriageNoSign next = new SignageCellData.CarriageNoSign(
                submit.message(), nextLeft, submit.colorRgb());
        return space.setBlock(cell, state.withPayload(next));
    }

    public boolean applyLacqueredBoard(BlockSpace space, Cell cell, SignageProtocol.LacqueredBoardSubmit submit) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(submit, "submit");
        BlockStateData state = space.getBlock(cell);
        if (state.isAir()) return false;
        SignageCellData.LacqueredBoard current = state.payloadAs(SignageCellData.LacqueredBoard.class)
                .orElse(SignageCellData.LacqueredBoard.DEFAULT);
        SignDataModels.LacqueredBoard b = submit.board();
        int nextType = space.isCarriageSpace() ? current.boardType() : b.boardType();
        double nextOffset = space.isCarriageSpace() ? current.xOffset() : b.xOffset();
        SignageCellData.LacqueredBoard next = new SignageCellData.LacqueredBoard(
                nextType, b.messages(), nextOffset,
                b.beltColorRgb(), b.textColorRgb(), b.pinyinColorRgb());
        return space.setBlock(cell, state.withPayload(next));
    }

    public boolean applyTrainSpeedSign(BlockSpace space, Cell cell, SignageProtocol.TrainSpeedSignSubmit submit) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(submit, "submit");
        BlockStateData state = space.getBlock(cell);
        if (state.isAir()) return false;
        SignageCellData.TrainSpeedSign current = state.payloadAs(SignageCellData.TrainSpeedSign.class)
                .orElse(SignageCellData.TrainSpeedSign.DEFAULT);
        boolean moving = space.isCarriageSpace();
        SignageCellData.TrainSpeedSign next = new SignageCellData.TrainSpeedSign(
                submit.speedText(),
                submit.colorRgb(),
                moving ? current.xOffset() : submit.xOffset(),
                moving ? current.yOffset() : submit.yOffset(),
                moving ? current.xRevert() : submit.xRevert(),
                moving ? current.yRevert() : submit.yRevert());
        return space.setBlock(cell, state.withPayload(next));
    }

    public boolean applyCarriageNumber(BlockSpace space, Cell cell, SignageProtocol.CarriageNumberSubmit submit) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(submit, "submit");
        BlockStateData state = space.getBlock(cell);
        if (state.isAir() || !PassengerCarriageNumber.valid(submit.carriageNumber())) return false;
        Optional<SignageCellData.VehicleMarkingPanel> markingOpt =
                state.payloadAs(SignageCellData.VehicleMarkingPanel.class);
        if (markingOpt.isPresent()) {
            SignDataModels.VehicleMarkingData updated =
                    fromCellData(markingOpt.get()).withCarriageNumber(submit.carriageNumber());
            return space.setBlock(cell, state.withPayload(toCellData(updated)));
        }
        return space.setBlock(cell, state.withPayload(new SignageCellData.PassengerPanel(submit.carriageNumber())));
    }

    public boolean applyPanelText(BlockSpace space, Cell cell, SignageProtocol.PanelTextSubmit submit) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(submit, "submit");
        BlockStateData state = space.getBlock(cell);
        if (state.isAir()) return false;
        int slot = submit.slot();
        PanelMarkingProfile profile = PanelMarkingProfile.inferFromModelName(state.blockId().path());
        SignDataModels.VehicleMarkingData current = state.payloadAs(SignageCellData.VehicleMarkingPanel.class)
                .map(SignageToolService::fromCellData)
                .orElseGet(() -> SignDataModels.VehicleMarkingData.defaultFor(profile));
        PanelTextData incoming = submit.text();
        if (space.isCarriageSpace()) {
            // Moving carriage contentOnly rule (CreatePanelEditTarget.java:74-77, 263-273, 296-299):
            // existing label AND incoming text must both be non-blank, and X/Y offsets stay locked.
            PanelTextData existing = current.panelText(slot);
            if (existing.isEmpty() || incoming.isEmpty()) return false;
            incoming = incoming.withOffset(existing.x(), existing.y());
        }
        SignDataModels.VehicleMarkingData updated = current.withPanelText(slot, incoming);
        return space.setBlock(cell, state.withPayload(toCellData(updated)));
    }

    public boolean applyCarriageMarking(BlockSpace space, Cell cell, SignageProtocol.CarriageMarkingSubmit submit) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(submit, "submit");
        BlockStateData state = space.getBlock(cell);
        if (state.isAir()) return false;
        PanelMarkingProfile profile = PanelMarkingProfile.inferFromModelName(state.blockId().path());
        SignDataModels.VehicleMarkingData current = state.payloadAs(SignageCellData.VehicleMarkingPanel.class)
                .map(SignageToolService::fromCellData)
                .orElseGet(() -> SignDataModels.VehicleMarkingData.defaultFor(profile));
        SignDataModels.VehicleMarkingData updated = current.updateFull(
                submit.style(), submit.fields(), submit.colorRgb(), submit.descLeft(), profile);
        return space.setBlock(cell, state.withPayload(toCellData(updated)));
    }

    public boolean applyHeadNumber(BlockSpace space, Cell cell, SignageProtocol.HeadNumberSubmit submit) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(submit, "submit");
        BlockStateData state = space.getBlock(cell);
        if (state.isAir()) return false;
        HeadCellData.Crh2Head current = state.payloadAs(HeadCellData.Crh2Head.class)
                .orElse(HeadCellData.Crh2Head.DEFAULT);
        return space.setBlock(cell, state.withPayload(current.withNumber(submit.headNumber())));
    }

    public boolean applySs7dNumber(BlockSpace space, Cell cell, SignageProtocol.Ss7dNumberSubmit submit) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(submit, "submit");
        BlockStateData state = space.getBlock(cell);
        if (state.isAir()) return false;
        return space.setBlock(cell, state.withPayload(toHeadCellData(submit.plate())));
    }

    public boolean applyEndFace25g(BlockSpace space, Cell cell, SignageProtocol.EndFace25gSubmit submit) {
        Objects.requireNonNull(space, "space");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(submit, "submit");
        BlockStateData state = space.getBlock(cell);
        if (state.isAir()) return false;
        CouplerCellData current = state.payloadAs(CouplerCellData.class).orElse(CouplerCellData.EMPTY);
        return space.setBlock(cell, state.withPayload(current.withEndFace25g(toEndFaceCellData(submit.markings()))));
    }

    // =========================================================================
    // 6. Pure-Typed API-4 ArchiveParticipant Implementation ("hexie:signage")
    // =========================================================================

    @Override
    public String id() {
        return SECTION_ID;
    }

    @Override
    public Set<AssetHash> collectAssets(AssetContext context) {
        Objects.requireNonNull(context, "context");
        Set<AssetHash> out = new LinkedHashSet<>();
        for (BlockStateData state : context.blocks().values()) {
            if (state.payload().isPresent() && state.payload().get() instanceof SignageCellData) {
                out.addAll(state.referencedAssets());
            }
        }
        for (List<AttachmentData> list : context.attachments().values()) {
            for (AttachmentData att : list) {
                if (isSignageAttachment(att)) {
                    out.addAll(att.referencedAssets());
                }
            }
        }
        return out.isEmpty() ? Set.of() : Collections.unmodifiableSet(out);
    }

    @Override
    public SectionData extract(ExtractContext context) {
        Objects.requireNonNull(context, "context");
        Map<Cell, List<AttachmentData>> canonicalAtts = new LinkedHashMap<>();
        Set<UUID> seenIds = new HashSet<>();

        for (Cell rel : context.relativeCells()) {
            Cell worldCell = context.toWorldCell(rel);
            Collection<AttachmentData> atts = context.sourceSpace().attachmentsAt(worldCell);
            if (atts == null || atts.isEmpty()) continue;
            for (AttachmentData att : atts) {
                if (!isSignageAttachment(att) || !seenIds.add(att.attachmentId())) continue;
                canonicalAtts.computeIfAbsent(rel, k -> new ArrayList<>(2))
                        .add(context.toCanonicalAttachment(att, rel));
            }
        }

        for (BlockSpace.TouchingAttachment ta : context.outsideTouchingAttachments()) {
            AttachmentData att = ta.attachment();
            if (!isSignageAttachment(att) || !seenIds.add(att.attachmentId())) continue;
            Cell canonicalLocal = context.toLocalCell(ta.hostCell());
            canonicalAtts.computeIfAbsent(canonicalLocal, k -> new ArrayList<>(2))
                    .add(context.toCanonicalAttachment(att, canonicalLocal));
        }

        return canonicalAtts.isEmpty() ? SectionData.EMPTY : SectionData.ofAttachments(canonicalAtts);
    }

    @Override
    public void expand(ExpandContext context, SectionData section) {
        Objects.requireNonNull(context, "context");
        if (section == null || !section.hasEntries()) {
            return;
        }
        for (Map.Entry<Cell, BlockStateData> entry : section.blocks().entrySet()) {
            Cell dst = context.toWorldCell(entry.getKey());
            BlockStateData targetState = context.toTargetBlock(entry.getValue());
            context.targetSpace().setBlock(dst, targetState, context.writeMode());
        }
        for (Map.Entry<Cell, List<AttachmentData>> entry : section.attachments().entrySet()) {
            Cell dst = context.toWorldCell(entry.getKey());
            for (AttachmentData att : entry.getValue()) {
                if (!isSignageAttachment(att)) continue;
                // Rotates CW by context.cwSteps() and mints a fresh UUID when context.mintNewAttachmentIds() is true.
                AttachmentData targetAtt = context.toTargetAttachment(att, dst);
                context.targetSpace().putAttachment(dst, targetAtt);
            }
        }
    }

    public static boolean isSignageAttachment(AttachmentData att) {
        return att != null && (SIGNAGE_ATTACHMENT_KIND.equals(att.kind())
                || att.payload() instanceof SignageAttachmentPayload);
    }

    // =========================================================================
    // 7. Typed Z8 Model <-> Z0 CellPayload / AttachmentPayload Converters
    // =========================================================================

    public static SignageCellData.CarriageTypeSign toCellData(SignDataModels.CarriageTypeSign model) {
        Objects.requireNonNull(model, "model");
        return new SignageCellData.CarriageTypeSign(Arrays.asList(model.toFields()), model.colorRgb());
    }

    public static SignDataModels.CarriageTypeSign fromCellData(
            SignageCellData.CarriageTypeSign data, boolean mirrored) {
        Objects.requireNonNull(data, "data");
        List<String> f = data.fields();
        return new SignDataModels.CarriageTypeSign(
                f.get(0), f.get(1), f.get(2), f.get(3), f.get(4), data.color(), mirrored);
    }

    public static SignageCellData.CarriageNoSign toCellData(SignDataModels.CarriageNoSign model) {
        Objects.requireNonNull(model, "model");
        return new SignageCellData.CarriageNoSign(model.carriageNumber(), model.leftSide(), model.colorRgb());
    }

    public static SignDataModels.CarriageNoSign fromCellData(SignageCellData.CarriageNoSign data) {
        Objects.requireNonNull(data, "data");
        return new SignDataModels.CarriageNoSign(data.message(), data.color(), data.leftSide());
    }

    public static SignageCellData.LacqueredBoard toCellData(SignDataModels.LacqueredBoard model) {
        Objects.requireNonNull(model, "model");
        return new SignageCellData.LacqueredBoard(
                model.boardType(), model.messages(), model.xOffset(),
                model.beltColorRgb(), model.textColorRgb(), model.pinyinColorRgb());
    }

    public static SignDataModels.LacqueredBoard fromCellData(SignageCellData.LacqueredBoard data) {
        Objects.requireNonNull(data, "data");
        return new SignDataModels.LacqueredBoard(
                data.boardType(), data.messages(),
                data.beltColor(), data.textColor(), data.pinyinColor(), data.xOffset());
    }

    public static SignageCellData.TrainSpeedSign toCellData(SignDataModels.TrainSpeedSign model) {
        Objects.requireNonNull(model, "model");
        return new SignageCellData.TrainSpeedSign(
                model.speedText(), model.colorRgb(),
                model.xOffset(), model.yOffset(), model.xRevert(), model.yRevert());
    }

    public static SignDataModels.TrainSpeedSign fromCellData(SignageCellData.TrainSpeedSign data) {
        Objects.requireNonNull(data, "data");
        return new SignDataModels.TrainSpeedSign(
                data.content(), data.color(),
                data.xOffset(), data.yOffset(), data.xRevert(), data.yRevert());
    }

    public static SignageCellData.PanelTextRecord toPanelTextRecord(PanelTextData data) {
        if (data == null) return SignageCellData.PanelTextRecord.EMPTY;
        return new SignageCellData.PanelTextRecord(
                data.text(), data.size(), data.x(), data.y(), data.fontId(), data.spacing());
    }

    public static PanelTextData fromPanelTextRecord(SignageCellData.PanelTextRecord record) {
        if (record == null) return PanelTextData.EMPTY;
        return new PanelTextData(
                record.text(), record.font(), record.size(),
                PanelTextData.DEFAULT_COLOR, record.x(), record.y(), record.spacing());
    }

    public static SignageCellData.VehicleMarkingPanel toCellData(SignDataModels.VehicleMarkingData model) {
        Objects.requireNonNull(model, "model");
        SignageCellData.MarkingStyle style = model.markingStyle() == PanelMarkingStyle.SERIES_25
                ? SignageCellData.MarkingStyle.SERIES_25
                : SignageCellData.MarkingStyle.EMU_3;
        return new SignageCellData.VehicleMarkingPanel(
                model.carriageNumber(),
                model.emuFields(),
                model.series25Fields(),
                style,
                model.markingColorRgb(),
                model.descriptionLeft(),
                model.markingSlot(),
                model.harmonySlot0(),
                model.harmonySlot1(),
                toPanelTextRecord(model.panelText0()),
                toPanelTextRecord(model.panelText1()));
    }

    public static SignDataModels.VehicleMarkingData fromCellData(SignageCellData.VehicleMarkingPanel data) {
        Objects.requireNonNull(data, "data");
        PanelMarkingStyle style = data.markingStyle() == SignageCellData.MarkingStyle.SERIES_25
                ? PanelMarkingStyle.SERIES_25
                : PanelMarkingStyle.EMU_3;
        return new SignDataModels.VehicleMarkingData(
                data.carriageNumber(),
                style,
                data.fields(),
                data.series25Fields(),
                data.markingColor(),
                data.descriptionLeft(),
                data.markingSlot(),
                data.harmony0(),
                data.harmony1(),
                fromPanelTextRecord(data.label0()),
                fromPanelTextRecord(data.label1()));
    }

    public static HeadCellData.Ss7dHead toHeadCellData(SignDataModels.Ss7dNumberPlate plate) {
        Objects.requireNonNull(plate, "plate");
        return new HeadCellData.Ss7dHead(
                plate.digits(), plate.bureau(), plate.depot(), plate.depotVisible(), plate.secondEnd());
    }

    public static SignDataModels.Ss7dNumberPlate fromHeadCellData(HeadCellData.Ss7dHead head) {
        Objects.requireNonNull(head, "head");
        return new SignDataModels.Ss7dNumberPlate(
                head.digits(), head.bureau(), head.depot(), head.depotVisible(), head.secondEnd());
    }

    public static CouplerCellData.EndFace25gMarkingsData toEndFaceCellData(SignDataModels.EndFace25gMarkings m) {
        Objects.requireNonNull(m, "markings");
        return new CouplerCellData.EndFace25gMarkingsData(
                m.depot(), m.capacity(), m.tareWeight(), m.loadWeight(),
                m.totalLength(), m.conversionLength(), m.endNumber(),
                m.repairDates(), m.repairUnits(), m.emblemColor());
    }

    public static SignDataModels.EndFace25gMarkings fromEndFaceCellData(CouplerCellData.EndFace25gMarkingsData d) {
        Objects.requireNonNull(d, "data");
        return new SignDataModels.EndFace25gMarkings(
                d.depot(), d.capacity(), d.tareWeight(), d.loadWeight(),
                d.totalLength(), d.conversionLength(), d.endNumber(),
                d.repairDates(), d.repairUnits(), d.emblemColor());
    }

    public static SignageAttachmentPayload toAttachmentPayload(
            SignDataModels.ModernMarking marking, Face facing, boolean leftSide) {
        Objects.requireNonNull(marking, "marking");
        return SignageAttachmentPayload.modernMarking(
                marking.kind(), facing, leftSide,
                marking.text(), marking.fontId(), marking.colorRgb(),
                marking.scale(), marking.offsetU(), marking.offsetV());
    }

    public static SignDataModels.ModernMarking fromAttachmentPayload(SignageAttachmentPayload payload) {
        Objects.requireNonNull(payload, "payload");
        return new SignDataModels.ModernMarking(
                payload.kind(), payload.text(), payload.fontId(),
                payload.colorRgb(), payload.scale(), payload.offsetU(), payload.offsetV());
    }

    private static BlockStateData clearPassengerNumberPayload(BlockStateData state) {
        if (state.payload().isEmpty()) return state;
        CellPayload raw = state.payload().get();
        if (raw instanceof SignageCellData.PassengerPanel) {
            return state.withPayload(SignageCellData.PassengerPanel.DEFAULT);
        }
        if (raw instanceof SignageCellData.VehicleMarkingPanel panel) {
            SignDataModels.VehicleMarkingData cleared = fromCellData(panel).withCarriageNumber("");
            return state.withPayload(toCellData(cleared));
        }
        return state;
    }
}
