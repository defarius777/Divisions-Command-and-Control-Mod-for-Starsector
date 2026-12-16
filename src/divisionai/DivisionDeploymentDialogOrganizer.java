package divisionai;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.BaseCustomUIPanelPlugin;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.CombatUIAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.graphics.SpriteAPI;
import com.fs.starfarer.api.ui.Alignment;
import com.fs.starfarer.api.ui.ButtonAPI;
import com.fs.starfarer.api.ui.CustomPanelAPI;
import com.fs.starfarer.api.ui.CutStyle;
import com.fs.starfarer.api.ui.Fonts;
import com.fs.starfarer.api.ui.LabelAPI;
import com.fs.starfarer.api.ui.PositionAPI;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.ui.UIComponentAPI;
import com.fs.starfarer.api.ui.UIPanelAPI;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.DivisionState;
import divisionai.PermanentDivisionManager.PermanentDivisionSpec;
import org.apache.log4j.Logger;
import org.lwjgl.opengl.GL11;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.awt.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Enlarges Starsector's pre-battle Deployment Window (com.fs.starfarer.ui.impl.oO0O) from 10x3
 * to 14 columns x 7 visible reserve rows (12 ship slots per division row + 2 header columns),
 * and organizes reserve ships into clean rows by the player's non-empty Permanent Divisions.
 *
 * Uses java.lang.invoke.MethodHandles exclusively (zero java.lang.reflect.* references).
 */
public class DivisionDeploymentDialogOrganizer {

    private static final Logger LOG = Global.getLogger(DivisionDeploymentDialogOrganizer.class);

    public static final int ENLARGED_TOTAL_COLS = 16;
    public static final int LABEL_COLS = 2;
    public static final int SHIPS_PER_ROW = ENLARGED_TOTAL_COLS - LABEL_COLS; // 14 ships per row
    public static final int TARGET_RESERVE_VISIBLE_ROWS = 7;
    public static final float ENLARGED_FLEET_COMMAND_HEIGHT = 204f;
    public static final float ALPHA_CORE_PORTRAIT_STRETCH_ASPECT = 1.72f;
    public static final float MASTER_JITTER_PERIOD_SECONDS = 0.50f;
    static final String ALPHA_CORE_PORTRAIT_SPRITE = "graphics/portraits/portrait_ai2b.png";

    static final Color DIV_HEADER_TEXT_COLOR = new Color(130, 255, 165, 255);
    static final Color DIV_ACCENT_COLOR = new Color(75, 225, 125, 255);
    private static final Color DIV_BTN_BASE_COLOR = new Color(75, 215, 120, 255);
    private static final Color DIV_BTN_DARK_COLOR = new Color(18, 52, 32, 235);
    static final Color UNASSIGNED_TEXT_COLOR = new Color(195, 205, 215, 235);
    static final Color UNASSIGNED_ACCENT_COLOR = new Color(135, 150, 165, 255);
    private static final Color UNASSIGNED_BTN_BASE = new Color(135, 150, 165, 255);
    private static final Color UNASSIGNED_BTN_DARK = new Color(32, 38, 46, 235);
    private static final Color GOLDEN_SQUARE_COLOR = new Color(255, 215, 45, 255);
    private static final Color GOLDEN_SQUARE_SPOTLIGHT = new Color(255, 228, 95, 255);
    private static final Color DEFAULT_RESERVE_GRID_COLOR = new Color(148, 255, 178, 255);

    private static MethodHandle fontPathGetterHandle = null;
    private static boolean fontPathHandleFailed = false;

    public static String getLabelFontPath(LabelAPI lbl) {
        if (lbl == null || fontPathHandleFailed) return null;
        if (fontPathGetterHandle == null) {
            try {
                fontPathGetterHandle = MethodHandles.lookup().findVirtual(
                        lbl.getClass(), "getFont", MethodType.methodType(String.class));
            } catch (Throwable t) {
                fontPathHandleFailed = true;
                return null;
            }
        }
        try {
            Object val = fontPathGetterHandle.invoke(lbl);
            return val != null ? val.toString() : null;
        } catch (Throwable t) {
            return null;
        }
    }

    static void assertCoolTacticalFonts(LabelAPI lbl) {
        String path = getLabelFontPath(lbl);
        if (path == null) return;
        if (path.contains("insignia") || path.contains("default")) {
            throw new IllegalStateException("Deployment Screen uses comic-style font: " + path);
        }
    }

    private boolean handlesResolved = false;
    private boolean handlesFailed = false;

    private Class<?> fddClass;
    private Class<?> shipGridClass;

    private MethodHandle isShowingDeploymentDialogHandle;
    private MethodHandle getWidgetPanelHandle;
    private MethodHandle panelGetChildrenCopyHandle;
    private MethodHandle fddGetInnerPanelHandle;
    private MethodHandle fddSizeToInnerHandle;
    private MethodHandle fddGetOwnerIdHandle;
    private MethodHandle fddIsMultiDeployHandle;
    private MethodHandle fddGetSelectedHandle;
    private MethodHandle fddFleetMemberClickedHandle;

    private MethodHandle gridGetMembersHandle;
    private MethodHandle gridGetButtonForMemberHandle;
    private MethodHandle gridGetIconForMemberHandle;
    private MethodHandle gridGetListHandle;

    private MethodHandle listGetColumnsHandle;
    private MethodHandle listGetItemWidthHandle;
    private MethodHandle listGetItemHeightHandle;
    private MethodHandle listGetItemsHandle;
    private MethodHandle listClearHandle;
    private MethodHandle listAddItemHandle;
    private MethodHandle listGetScrollerHandle;

    private MethodHandle scrollerSetContentSizeHandle;
    private MethodHandle scrollerSetShowGridHandle;
    private MethodHandle scrollerPackHandle;
    private MethodHandle scrollerClampOffsetHandle;
    private MethodHandle scrollerGetContentContainerHandle;
    private MethodHandle panelRemoveHandle;
    private MethodHandle posSetSuspendRecomputeHandle;
    private MethodHandle posRecomputeHandle;
    private MethodHandle posGetBaseHandle;
    private MethodHandle posChildrenListGetterHandle;
    private MethodHandle compSetOpacityHandle;
    private MethodHandle panelSetSizeHandle;
    private MethodHandle listSetColsFieldHandle;
    private MethodHandle gridSetColsFieldHandle;

    private MethodHandle iconGetO0OOHandle;
    private MethodHandle o0ooSetColorsHandle;
    private MethodHandle iconGetDeployStateHandle;
    private MethodHandle iconSetDeployStateHandle;
    private MethodHandle iconSetDeployTextHandle;
    private MethodHandle iconGetHullSpriteHandle;
    private MethodHandle spriteSetTextureHandle;
    private MethodHandle iconSetRenderWeaponsHandle;
    private MethodHandle iconSetRenderModulesHandle;
    private MethodHandle iconSetRenderHologramHandle;
    private MethodHandle buttonGetGlowAmountHandle;
    private MethodHandle memberCanDeployLeftRightHandle;

    public static final class IndexedMemberList extends ArrayList<FleetMemberAPI> {
        private final Map<Integer, FleetMemberAPI> slotToMember = new LinkedHashMap<>();
        private final Map<String, Integer> memberIdToSlot = new LinkedHashMap<>();

        public IndexedMemberList() {
            super();
        }

        public IndexedMemberList(java.util.Collection<? extends FleetMemberAPI> c) {
            super(c);
        }


        public void recordSlotMapping(int slotIndex, FleetMemberAPI member) {
            if (member != null) {
                slotToMember.put(slotIndex, member);
                if (member.getId() != null) {
                    memberIdToSlot.put(member.getId(), slotIndex);
                }
            }
        }

        public FleetMemberAPI getMemberAtSlot(int slotIndex) {
            return slotToMember.get(slotIndex);
        }

        public int getSlotForMember(FleetMemberAPI member) {
            if (member == null || member.getId() == null) return -1;
            Integer slot = memberIdToSlot.get(member.getId());
            return slot != null ? slot : -1;
        }

    }

    private Object lastFddInstance = null;
    private int lastTargetColsForActiveFdd = 14;
    private Object cachedDeployedGridForActiveFdd = null;
    private Object cachedReservesGridForActiveFdd = null;
    private String lastReservesSignature = "";
    private final Map<String, MemberIconEntry> cachedEntriesForActiveFdd = new LinkedHashMap<>();
    private CustomPanelAPI activeFleetCommandPanel = null;
    private CustomPanelAPI activeOtcSelectorPanel = null;
    private CustomPanelAPI activeFightingStylePanel = null;
    private UIPanelAPI activeWingsParent = null;
    private CustomPanelAPI activeLeftWingPanel = null;
    private CustomPanelAPI activeRightWingPanel = null;
    private String lastLeftWingSig = "";
    private String lastRightWingSig = "";
    // Battle-scoped frozen Enemy Intel assessment: captured once at initial deployment and held fixed
    // across mid-battle deployment dialog reopens, wing toggles, casualties, retreats, and OTC changes.
    private DeploymentBriefingWings.EnemyWingModel latchedEnemyWingModel = null;
    private boolean latchedEnemyWingFinalized = false;
    private CombatEngineAPI latchedEnemyWingEngine = null;
    private BattleGroupState latchedEnemyWingGroup = null;
    private int compactOpenWingSide = 0; // 720p single-wing toggle: -1 = left, +1 = right, 0 = closed
    private boolean wideLeftWingOpen = true; // Wide-screen independent left-wing toggle (default open)
    private boolean wideRightWingOpen = true; // Wide-screen independent right-wing toggle (default open)
    private boolean compactWingModeActive = false;
    private UIPanelAPI standaloneEmergencyModalParent = null;
    private boolean otcSelectorWindowOpen = false;
    private boolean fightingStyleWindowOpen = false;
    private Runnable activeOtcSelectorPollHook = null;
    private Runnable activeFightingStylePollHook = null;
    private IndexedMemberList lastIndexedReserveMembers = new IndexedMemberList();

    private static final float DEPLOYMENT_TILE_SCALE_DOWN_MAGNITUDE = 0.25f;
    private final FleetMemberPreviewRenderer deploymentPreviewRenderer =
            new FleetMemberPreviewRenderer(DEPLOYMENT_TILE_SCALE_DOWN_MAGNITUDE);
    private final Set<Object> suppressedVanillaIcons =
            Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
    private final Set<String> visiblePreviewKeysScratch = new HashSet<>();
    private PositionAPI activeReservesScrollerPos = null;
    private long lastPreviewAdvanceNanos = 0L;
    private int frameVisibleDeploymentTilesRendered = 0;
    private int frameCulledDeploymentTilesSkipped = 0;

    public void toggleBriefingWing(int side) {
        if (side == 0) {
            compactOpenWingSide = 0;
            wideLeftWingOpen = false;
            wideRightWingOpen = false;
        } else if (compactWingModeActive) {
            int normalized = side < 0 ? -1 : 1;
            compactOpenWingSide = (compactOpenWingSide == normalized) ? 0 : normalized;
        } else if (side < 0) {
            wideLeftWingOpen = !wideLeftWingOpen;
        } else {
            wideRightWingOpen = !wideRightWingOpen;
        }
        lastLeftWingSig = "";
        lastRightWingSig = "";
    }

    public void closeBriefingWing(int side) {
        if (side == 0) {
            compactOpenWingSide = 0;
            wideLeftWingOpen = false;
            wideRightWingOpen = false;
        } else if (compactWingModeActive) {
            if ((side < 0 && compactOpenWingSide < 0) || (side > 0 && compactOpenWingSide > 0)) {
                compactOpenWingSide = 0;
            }
        } else if (side < 0) {
            wideLeftWingOpen = false;
        } else {
            wideRightWingOpen = false;
        }
        lastLeftWingSig = "";
        lastRightWingSig = "";
    }

    public void toggleCompactWing(int side) {
        toggleBriefingWing(side);
    }

    public boolean isLeftWingOpen() {
        return compactWingModeActive ? (compactOpenWingSide < 0) : wideLeftWingOpen;
    }

    public boolean isRightWingOpen() {
        return compactWingModeActive ? (compactOpenWingSide > 0) : wideRightWingOpen;
    }

    public int getCompactOpenWingSide() {
        return compactOpenWingSide;
    }

    public boolean isCompactWingModeActive() {
        return compactWingModeActive;
    }

    private void clearBriefingWings() {
        if (activeWingsParent != null) {
            if (activeLeftWingPanel != null) {
                try {
                    activeWingsParent.removeComponent(activeLeftWingPanel);
                } catch (Throwable ignored) {
                }
            }
            if (activeRightWingPanel != null) {
                try {
                    activeWingsParent.removeComponent(activeRightWingPanel);
                } catch (Throwable ignored) {
                }
            }
        }
        activeLeftWingPanel = null;
        activeRightWingPanel = null;
        activeWingsParent = null;
        lastLeftWingSig = "";
        lastRightWingSig = "";
    }

    public IndexedMemberList getLastIndexedReserveMembers() {
        return lastIndexedReserveMembers;
    }

    public CustomPanelAPI getActiveOtcSelectorPanel() {
        return activeOtcSelectorPanel;
    }

    public boolean isOtcSelectorWindowOpen() {
        return otcSelectorWindowOpen;
    }

    public CustomPanelAPI getActiveFightingStylePanel() {
        return activeFightingStylePanel;
    }

    public boolean isFightingStyleWindowOpen() {
        return fightingStyleWindowOpen;
    }

    public boolean isAnyEmbeddedModalOpen() {
        return otcSelectorWindowOpen || fightingStyleWindowOpen;
    }

    private BattleGroupState playerGroup;
    private BattleGroupState enemyGroup;
    private DynamicBattleMusicController musicController;

    public void setBattleContext(
            BattleGroupState playerGroup,
            BattleGroupState enemyGroup,
            DynamicBattleMusicController musicController) {
        this.playerGroup = playerGroup;
        if (this.playerGroup != null) {
            this.playerGroup.ensureCampaignDoctrineInherited();
        }
        this.enemyGroup = enemyGroup;
        this.musicController = musicController;
    }

    public static boolean verifyObfuscatedHandles(ClassLoader cl) {
        try {
            Class<?> combatStateClass = Class.forName("com.fs.starfarer.combat.CombatState", false, cl);
            DivisionDeploymentDialogOrganizer org = new DivisionDeploymentDialogOrganizer();
            org.ensureHandlesForClass(cl, combatStateClass);
            return org.handlesResolved && !org.handlesFailed
                    && org.iconGetO0OOHandle != null
                    && org.o0ooSetColorsHandle != null
                    && org.iconGetDeployStateHandle != null
                    && org.iconSetDeployStateHandle != null
                    && org.iconSetDeployTextHandle != null
                    && org.iconGetHullSpriteHandle != null
                    && org.spriteSetTextureHandle != null
                    && org.iconSetRenderWeaponsHandle != null
                    && org.iconSetRenderModulesHandle != null
                    && org.iconSetRenderHologramHandle != null
                    && org.buttonGetGlowAmountHandle != null
                    && org.fddFleetMemberClickedHandle != null
                    && org.fddGetSelectedHandle != null;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Test hook verifying that both Deployment Dialog obfuscated UI handles (including
     * {@code FleetMemberIcon} hull/weapons/modules/hologram suppression + button hover glow handles)
     * and the shared native {@link FleetMemberPreviewRenderer} bridge bind cleanly on the active
     * Starsector JAR without requiring an OpenGL context.
     */
    public static boolean verifyOptimizedShipPreviewHandles(ClassLoader cl) {
        return verifyObfuscatedHandles(cl)
                && FleetMemberPreviewRenderer.verifyNativeShipPreviewBridgeForTests(cl);
    }

    /**
     * Fast screen-space AABB viewport visibility test for deployment ship tiles against the
     * scrolling list viewport bounds, preventing off-screen tiles from creating or rendering
     * native previews.
     */
    public static boolean isDeploymentTileVisible(PositionAPI tilePos, PositionAPI scrollerPos) {
        return FleetMemberPreviewRenderer.isRectIntersectingBounds(tilePos, scrollerPos, 4f);
    }

    public int getDeploymentPreviewCacheSizeForTests() {
        return deploymentPreviewRenderer.getCacheSize();
    }

    public int getDeploymentPreviewsCreatedForTests() {
        return deploymentPreviewRenderer.getTotalPreviewsCreated();
    }

    public int getDeploymentPreviewsAdvancedForTests() {
        return deploymentPreviewRenderer.getTotalPreviewsAdvanced();
    }

    public int getFrameVisibleDeploymentTilesRenderedForTests() {
        return frameVisibleDeploymentTilesRendered;
    }

    public int getFrameCulledDeploymentTilesSkippedForTests() {
        return frameCulledDeploymentTilesSkipped;
    }

    /**
     * Releases all cached native ship previews ({@code Ship[]} entities + OpenGL display lists)
     * and resets tile-suppression state whenever the Deployment Dialog closes, switches FDD
     * instances, or combat resumes.
     */
    public void clearDeploymentShipPreviewCache() {
        deploymentPreviewRenderer.cleanupAll();
        suppressedVanillaIcons.clear();
        visiblePreviewKeysScratch.clear();
        activeReservesScrollerPos = null;
        lastPreviewAdvanceNanos = 0L;
        frameVisibleDeploymentTilesRendered = 0;
        frameCulledDeploymentTilesSkipped = 0;
    }

    private void ensureHandles(Object combatUi) {
        if (handlesResolved || handlesFailed || combatUi == null) return;
        ensureHandlesForClass(combatUi.getClass().getClassLoader(), combatUi.getClass());
    }

    private void ensureHandlesForClass(ClassLoader cl, Class<?> combatUiClass) {
        if (handlesResolved || handlesFailed || cl == null || combatUiClass == null) return;
        try {
            MethodHandles.Lookup lookup = MethodHandles.lookup();

            Class<?> panelClass = ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                    cl, "com.fs.starfarer.ui.interfacenew", combatUiClass.getName(), "getWidgetPanel");
            Class<?> uiCompBaseClass = ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                    cl, "com.fs.starfarer.ui.c", "com.fs.starfarer.ui.impl.StandardTooltipV2", "getContents");
            Class<?> posClass = ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                    cl, "com.fs.starfarer.ui.OO0O", uiCompBaseClass.getName(), "getPosition");
            Class<?> fleetMemberImplClass = Class.forName("com.fs.starfarer.campaign.fleet.FleetMember", false, cl);

            this.fddClass = ObfuscatedBytecodeBridge.resolveClassOrFieldType(
                    cl, "com.fs.starfarer.ui.impl.oO0O", combatUiClass.getName(), "fdd");
            this.shipGridClass = ObfuscatedBytecodeBridge.resolveClassOrFieldByPackage(
                    cl, "com.fs.starfarer.campaign.ui.S", fddClass.getName(), "com.fs.starfarer.campaign.ui.");
            Class<?> buttonImplClass = ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                    cl, "com.fs.starfarer.ui.n", shipGridClass.getName(), "getButtonForMember");
            Class<?> iconClass = ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                    cl, "com.fs.starfarer.ui.B.new", shipGridClass.getName(), "getIconForMember");
            Class<?> inputEventImplClass = ObfuscatedBytecodeBridge.resolveClassOrMethodParam(
                    cl, "com.fs.starfarer.util.A.C", fddClass.getName(), "fleetMemberClicked", 2);
            Class<?> scrollingListClass = ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                    cl, "com.fs.starfarer.coreui.v", shipGridClass.getName(), "getList");
            Class<?> scrollerClass = ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                    cl, "com.fs.starfarer.ui.g", scrollingListClass.getName(), "getScroller");

            this.isShowingDeploymentDialogHandle = lookup.findVirtual(
                    combatUiClass,
                    "isShowingDeploymentDialog",
                    MethodType.methodType(boolean.class));
            this.getWidgetPanelHandle = lookup.findVirtual(
                    combatUiClass,
                    "getWidgetPanel",
                    MethodType.methodType(panelClass));
            this.panelGetChildrenCopyHandle = lookup.findVirtual(
                    panelClass,
                    "getChildrenCopy",
                    MethodType.methodType(List.class));

            this.fddGetInnerPanelHandle = lookup.findVirtual(
                    fddClass,
                    "getInnerPanel",
                    MethodType.methodType(panelClass));
            this.fddSizeToInnerHandle = lookup.findVirtual(
                    fddClass,
                    "sizeToInner",
                    MethodType.methodType(posClass, float.class, float.class));
            this.fddGetOwnerIdHandle = lookup.findVirtual(
                    fddClass,
                    "getOwnerId",
                    MethodType.methodType(int.class));
            this.fddIsMultiDeployHandle = lookup.findVirtual(
                    fddClass,
                    "isMultiDeploy",
                    MethodType.methodType(boolean.class));
            this.fddGetSelectedHandle = lookup.findVirtual(
                    fddClass,
                    "getSelected",
                    MethodType.methodType(List.class));
            this.fddFleetMemberClickedHandle = lookup.findVirtual(
                    fddClass,
                    "fleetMemberClicked",
                    MethodType.methodType(void.class, fleetMemberImplClass, iconClass, inputEventImplClass));

            this.gridGetMembersHandle = lookup.findVirtual(
                    shipGridClass,
                    "getMembers",
                    MethodType.methodType(List.class));
            this.gridGetButtonForMemberHandle = lookup.findVirtual(
                    shipGridClass,
                    "getButtonForMember",
                    MethodType.methodType(buttonImplClass, fleetMemberImplClass));
            this.gridGetIconForMemberHandle = lookup.findVirtual(
                    shipGridClass,
                    "getIconForMember",
                    MethodType.methodType(iconClass, fleetMemberImplClass));
            this.gridGetListHandle = lookup.findVirtual(
                    shipGridClass,
                    "getList",
                    MethodType.methodType(scrollingListClass));

            this.listGetColumnsHandle = lookup.findVirtual(
                    scrollingListClass,
                    "getColumns",
                    MethodType.methodType(int.class));
            this.listGetItemWidthHandle = lookup.findVirtual(
                    scrollingListClass,
                    "getItemWidth",
                    MethodType.methodType(float.class));
            this.listGetItemHeightHandle = lookup.findVirtual(
                    scrollingListClass,
                    "getItemHeight",
                    MethodType.methodType(float.class));
            this.listGetItemsHandle = lookup.findVirtual(
                    scrollingListClass,
                    "getItems",
                    MethodType.methodType(List.class));
            this.listClearHandle = lookup.findVirtual(
                    scrollingListClass,
                    "clear",
                    MethodType.methodType(void.class, boolean.class));
            this.listAddItemHandle = lookup.findVirtual(
                    scrollingListClass,
                    "addItem",
                    MethodType.methodType(int.class, uiCompBaseClass, Object.class));
            this.listGetScrollerHandle = lookup.findVirtual(
                    scrollingListClass,
                    "getScroller",
                    MethodType.methodType(scrollerClass));

            this.scrollerSetContentSizeHandle = lookup.findVirtual(
                    scrollerClass,
                    "setContentSize",
                    MethodType.methodType(void.class, float.class, float.class));
            try {
                this.scrollerSetShowGridHandle = lookup.findVirtual(
                        scrollerClass,
                        "setShowGrid",
                        MethodType.methodType(void.class, float.class, float.class, boolean.class));
            } catch (Throwable ignored) {
            }
            try {
                this.compSetOpacityHandle = lookup.findVirtual(
                        uiCompBaseClass,
                        "setOpacity",
                        MethodType.methodType(void.class, float.class));
            } catch (Throwable ignored) {
            }
            try {
                this.panelSetSizeHandle = lookup.findVirtual(
                        panelClass,
                        "setSize",
                        MethodType.methodType(posClass, float.class, float.class));
            } catch (Throwable ignored) {
            }
            try {
                MethodHandles.Lookup vLookup = MethodHandles.privateLookupIn(scrollingListClass, lookup);
                String listColsField = ObfuscatedBytecodeBridge.resolveFieldNameByDescriptor(
                        cl, scrollingListClass, "I", "do.do$return");
                this.listSetColsFieldHandle = vLookup.findSetter(scrollingListClass, listColsField, int.class);
            } catch (Throwable ignored) {
            }
            try {
                MethodHandles.Lookup sLookup = MethodHandles.privateLookupIn(shipGridClass, lookup);
                String gridColsField = ObfuscatedBytecodeBridge.resolveFieldNameByDescriptor(
                        cl, shipGridClass, "I", "O\u00f60o00");
                this.gridSetColsFieldHandle = sLookup.findSetter(shipGridClass, gridColsField, int.class);
            } catch (Throwable ignored) {
            }
            this.scrollerPackHandle = lookup.findVirtual(
                    scrollerClass,
                    "pack",
                    MethodType.methodType(void.class));
            this.scrollerClampOffsetHandle = lookup.findVirtual(
                    scrollerClass,
                    "clampOffset",
                    MethodType.methodType(void.class));
            this.posRecomputeHandle = lookup.findVirtual(
                    posClass,
                    "recompute",
                    MethodType.methodType(void.class));
            try {
                Class<?> contentContainerClass = ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                        cl, "com.fs.starfarer.ui.g$Oo", scrollerClass.getName(), "getContentContainer");
                this.scrollerGetContentContainerHandle = lookup.findVirtual(
                        scrollerClass,
                        "getContentContainer",
                        MethodType.methodType(contentContainerClass));
                this.panelRemoveHandle = lookup.findVirtual(
                        panelClass,
                        "remove",
                        MethodType.methodType(void.class, uiCompBaseClass));
                this.posSetSuspendRecomputeHandle = lookup.findVirtual(
                        posClass,
                        "setSuspendRecompute",
                        MethodType.methodType(void.class, boolean.class));
                this.posGetBaseHandle = lookup.findVirtual(
                        posClass,
                        "getBase",
                        MethodType.methodType(posClass));
                MethodHandles.Lookup posLookup = MethodHandles.privateLookupIn(posClass, lookup);
                String posChildrenField = ObfuscatedBytecodeBridge.resolveFieldNameByDescriptor(
                        cl, posClass, "Ljava/util/List;", "\u00d400000");
                this.posChildrenListGetterHandle = posLookup.findGetter(
                        posClass,
                        posChildrenField,
                        List.class);
            } catch (Throwable ignored) {
            }

            try {
                Class<?> o0ooClass = ObfuscatedBytecodeBridge.resolveClassOrFieldByPackage(
                        cl, "com.fs.starfarer.renderers.O0OO", iconClass.getName(), "com.fs.starfarer.renderers.");
                String getO0ooMethod = ObfuscatedBytecodeBridge.resolveMethodNameByDescriptor(
                        cl, iconClass, "\u00d2O0000", "()" + ObfuscatedBytecodeBridge.toDescriptor(o0ooClass));
                this.iconGetO0OOHandle = lookup.findVirtual(
                        iconClass,
                        getO0ooMethod,
                        MethodType.methodType(o0ooClass));
                String setColorsMethod = ObfuscatedBytecodeBridge.resolveMethodNameByDescriptor(
                        cl, o0ooClass, "o00000", "(Ljava/awt/Color;Ljava/awt/Color;)V");
                this.o0ooSetColorsHandle = lookup.findVirtual(
                        o0ooClass,
                        setColorsMethod,
                        MethodType.methodType(void.class, Color.class, Color.class));
                String getDeployStateMethod = ObfuscatedBytecodeBridge.resolveMethodNameByDescriptor(
                        cl, iconClass, "\u00d5O0000", "()I");
                this.iconGetDeployStateHandle = lookup.findVirtual(
                        iconClass,
                        getDeployStateMethod,
                        MethodType.methodType(int.class));
                String setDeployStateMethod = ObfuscatedBytecodeBridge.resolveMethodNameByDescriptor(
                        cl, iconClass, "Object", "(I)V");
                this.iconSetDeployStateHandle = lookup.findVirtual(
                        iconClass,
                        setDeployStateMethod,
                        MethodType.methodType(void.class, int.class));
                String setDeployTextMethod = ObfuscatedBytecodeBridge.resolveMethodNameByDescriptor(
                        cl, iconClass, "Object", "(Ljava/lang/String;)V");
                this.iconSetDeployTextHandle = lookup.findVirtual(
                        iconClass,
                        setDeployTextMethod,
                        MethodType.methodType(void.class, String.class));
                try {
                    Class<?> spriteClass = Class.forName("com.fs.graphics.Sprite", false, cl);
                    Class<?> textureClass = ObfuscatedBytecodeBridge.resolveMethodReturnClass(
                            cl, "com.fs.graphics.Sprite", "getTexture", "()");
                    if (textureClass != null) {
                        this.spriteSetTextureHandle = lookup.findVirtual(
                                        spriteClass,
                                        "setTexture",
                                        MethodType.methodType(void.class, textureClass))
                                .asType(MethodType.methodType(void.class, Object.class, Object.class));
                    }
                    String getHullSpriteMethod = ObfuscatedBytecodeBridge.resolveMethodNameByDescriptor(
                            cl, iconClass, null, "()Lcom/fs/graphics/Sprite;");
                    if (getHullSpriteMethod != null) {
                        this.iconGetHullSpriteHandle = lookup.findVirtual(
                                        iconClass,
                                        getHullSpriteMethod,
                                        MethodType.methodType(spriteClass))
                                .asType(MethodType.methodType(Object.class, Object.class));
                    }
                    String[] guardFields = ObfuscatedBytecodeBridge.resolveFleetMemberIconRenderGuardFields(cl, iconClass);
                    if (guardFields != null && guardFields.length == 3) {
                        MethodHandles.Lookup iconLookup = MethodHandles.privateLookupIn(iconClass, lookup);
                        this.iconSetRenderWeaponsHandle = iconLookup.findSetter(iconClass, guardFields[0], boolean.class)
                                .asType(MethodType.methodType(void.class, Object.class, boolean.class));
                        this.iconSetRenderModulesHandle = iconLookup.findSetter(iconClass, guardFields[1], boolean.class)
                                .asType(MethodType.methodType(void.class, Object.class, boolean.class));
                        this.iconSetRenderHologramHandle = iconLookup.findSetter(iconClass, guardFields[2], boolean.class)
                                .asType(MethodType.methodType(void.class, Object.class, boolean.class));
                    }
                    this.buttonGetGlowAmountHandle = lookup.findVirtual(
                                    buttonImplClass,
                                    "getGlowAmount",
                                    MethodType.methodType(float.class))
                            .asType(MethodType.methodType(float.class, Object.class));
                } catch (Throwable ignored) {
                }
                try {
                    this.memberCanDeployLeftRightHandle = lookup.findVirtual(
                            fleetMemberImplClass,
                            "canDeployLeftRight",
                            MethodType.methodType(boolean.class));
                } catch (Throwable ignored) {
                }
            } catch (Throwable ignored) {
            }

            this.handlesResolved = true;
        } catch (Throwable t) {
            this.handlesFailed = true;
            LOG.warn("[DivisionAI] Could not resolve Deployment Dialog MethodHandles", t);
        }
    }

    public void advance(CombatEngineAPI engine) {
        if (engine == null || BattlefieldFirepowerEvaluator.isSimulationEngine(engine)) return;
        // Latch the initial Enemy Intel assessment at battle start (before combat casualties/retreats or
        // mid-battle OTC state mutations), even if the right wing starts closed (e.g. 720p compact mode)
        // or the encounter opens directly into combat.
        if (enemyGroup != null
                && (!latchedEnemyWingFinalized
                        || latchedEnemyWingModel == null
                        || engine != latchedEnemyWingEngine
                        || enemyGroup != latchedEnemyWingGroup)) {
            resolveOrLatchEnemyWingModel(engine, null, null);
        }
        CombatUIAPI ui = engine.getCombatUI();
        if (ui == null) return;
        // Fast path during combat / Warroom when the deployment dialog is closed and no emergency OTC modal is active
        if (!ui.isShowingDeploymentDialog()
                && standaloneEmergencyModalParent == null
                && !DivisionOtcCommandManager.isEmergencyModalAutoOpenRequested()
                && lastFddInstance == null
                && activeLeftWingPanel == null
                && activeRightWingPanel == null
                && deploymentPreviewRenderer.getCacheSize() == 0) {
            return;
        }
        if (!"com.fs.starfarer.combat.CombatState".equals(ui.getClass().getName())) {
            return;
        }

        ensureHandles(ui);
        if (!handlesResolved) return;
        if (PermanentDivisionManager.resolveActiveMissionScenario() != null) {
            PermanentDivisionManager.ensureMissionDeploymentPointCap(engine);
        }

        try {
            boolean showingDeploy = (boolean) isShowingDeploymentDialogHandle.invoke(ui);
            UIPanelAPI widgetPanel = (UIPanelAPI) getWidgetPanelHandle.invoke(ui);
            if (!showingDeploy) {
                clearBriefingWings();
                clearDeploymentShipPreviewCache();
                compactOpenWingSide = 0;
                lastFddInstance = null;
                cachedDeployedGridForActiveFdd = null;
                cachedReservesGridForActiveFdd = null;
                lastReservesSignature = "";
                cachedEntriesForActiveFdd.clear();
                activeFleetCommandPanel = null;

                // Feature C: If the player side's OTC ship was destroyed in battle, pause and show the OTC selection screen
                if (standaloneEmergencyModalParent != null && otcSelectorWindowOpen && activeOtcSelectorPanel != null) {
                    engine.setPaused(true);
                    if (activeOtcSelectorPollHook != null) {
                        activeOtcSelectorPollHook.run();
                    }
                    return;
                }
                if (widgetPanel != null && DivisionOtcCommandManager.consumeEmergencyModalAutoOpenRequest()) {
                    openStandaloneEmergencyOtcSelectorWindow(engine, widgetPanel);
                    return;
                }

                activeOtcSelectorPanel = null;
                standaloneEmergencyModalParent = null;
                otcSelectorWindowOpen = false;
                activeOtcSelectorPollHook = null;
                return;
            }

            if (standaloneEmergencyModalParent != null) {
                closeOtcSelectorWindow(standaloneEmergencyModalParent, null);
                standaloneEmergencyModalParent = null;
            }
            if (widgetPanel == null) return;

            Object activeFdd = null;
            @SuppressWarnings("unchecked")
            List<UIComponentAPI> widgetChildren = (List<UIComponentAPI>) panelGetChildrenCopyHandle.invoke(widgetPanel);
            for (UIComponentAPI child : widgetChildren) {
                if (child != null && fddClass.isInstance(child)) {
                    activeFdd = child;
                }
            }
            if (activeFdd == null) {
                clearBriefingWings();
                clearDeploymentShipPreviewCache();
                return;
            }

            int ownerId = (int) fddGetOwnerIdHandle.invoke(activeFdd);
            boolean multiDeploy = (boolean) fddIsMultiDeployHandle.invoke(activeFdd);
            if (ownerId != 0 || multiDeploy) {
                clearBriefingWings();
                clearDeploymentShipPreviewCache();
                return;
            }

            if (activeFdd != lastFddInstance) {
                clearBriefingWings();
                clearDeploymentShipPreviewCache();
                compactOpenWingSide = 0;
                cachedEntriesForActiveFdd.clear();
                cachedDeployedGridForActiveFdd = null;
                cachedReservesGridForActiveFdd = null;
                activeFleetCommandPanel = null;
                activeOtcSelectorPanel = null;
                activeFightingStylePanel = null;
                otcSelectorWindowOpen = false;
                fightingStyleWindowOpen = false;
                activeOtcSelectorPollHook = null;
                activeFightingStylePollHook = null;
                lastReservesSignature = "";
            }

            float previewDt = computeDeploymentPreviewAdvanceDt();
            frameVisibleDeploymentTilesRendered = 0;
            frameCulledDeploymentTilesSkipped = 0;

            if (otcSelectorWindowOpen || fightingStyleWindowOpen) {
                advanceActiveDeploymentShipPreviews(previewDt);
                syncBriefingWingsOnModalTick(engine, widgetPanel, activeFdd);
                return;
            }

            UIPanelAPI innerPanel = (UIPanelAPI) fddGetInnerPanelHandle.invoke(activeFdd);
            if (innerPanel == null) return;

            Object deployedGrid = cachedDeployedGridForActiveFdd;
            Object reservesGrid = cachedReservesGridForActiveFdd;
            if (reservesGrid == null) {
                Object[] grids = findDeployedAndReservesGrids(innerPanel);
                deployedGrid = grids[0];
                reservesGrid = grids[1];
                cachedDeployedGridForActiveFdd = deployedGrid;
                cachedReservesGridForActiveFdd = reservesGrid;
            }
            if (reservesGrid == null) return;

            @SuppressWarnings("unchecked")
            List<FleetMemberAPI> rawDeployedMembers = (deployedGrid != null)
                    ? (List<FleetMemberAPI>) gridGetMembersHandle.invoke(deployedGrid)
                    : null;
            List<FleetMemberAPI> deployedMembers = filterNonAllyMembers(rawDeployedMembers);

            @SuppressWarnings("unchecked")
            List<FleetMemberAPI> reserveMembers = (List<FleetMemberAPI>) gridGetMembersHandle.invoke(reservesGrid);
            if (reserveMembers == null) reserveMembers = new ArrayList<>();

            if (deployedMembers.isEmpty() && filterNonAllyMembers(reserveMembers).isEmpty()) {
                return;
            }

            List<PermanentDivisionSpec> nonEmptyDivisions = PermanentDivisionManager.getNonEmptyPermanentDivisions();
            int targetCols = (activeFdd == lastFddInstance)
                    ? lastTargetColsForActiveFdd
                    : enlargeDeploymentDialogIfNeeded(activeFdd, innerPanel, deployedGrid, reservesGrid);
            String sig = buildMembersSignature(deployedMembers, reserveMembers, nonEmptyDivisions, targetCols);
            if (activeFdd == lastFddInstance && sig.equals(lastReservesSignature)) {
                advanceActiveDeploymentShipPreviews(previewDt);
                syncBriefingWings(engine, widgetPanel, activeFdd, deployedMembers, reserveMembers, nonEmptyDivisions);
                return;
            }

            // 1. Enlarge the Deployment Window (wider 14-column layout + taller 7-row reserve viewport)
            targetCols = enlargeDeploymentDialogIfNeeded(activeFdd, innerPanel, deployedGrid, reservesGrid);
            lastTargetColsForActiveFdd = targetCols;

            // Requirement A: Hide any "No ships deployed" / "Deployed ships" labels in the top section
            hideVanillaDeployedSectionLabels(innerPanel);

            organizeReservesByDivisionRows(
                    activeFdd,
                    deployedGrid,
                    reservesGrid,
                    deployedMembers,
                    reserveMembers,
                    nonEmptyDivisions,
                    targetCols);

            advanceActiveDeploymentShipPreviews(previewDt);

            // Compute compact wing mode BEFORE mounting FleetCommandPanel so 720p toggles render immediately
            updateCompactWingModeFlag(activeFdd);

            // Requirements C, D, E: Replace the former 'deployed ships' section with the Fleet Command section
            mountFleetCommandSection(
                    engine,
                    activeFdd,
                    innerPanel,
                    deployedGrid,
                    reservesGrid,
                    deployedMembers,
                    reserveMembers);

            // Mount / refresh side tactical briefing wings flanking the Deployment Dialog
            syncBriefingWings(engine, widgetPanel, activeFdd, deployedMembers, reserveMembers, nonEmptyDivisions);

            lastFddInstance = activeFdd;
            lastReservesSignature = buildMembersSignature(deployedMembers, reserveMembers, nonEmptyDivisions, targetCols);
        } catch (Throwable t) {
            LOG.warn("[DivisionAI] Error organizing Deployment Window division rows", t);
        }
    }

    /**
     * Enlarges the pre-battle Deployment Window from 10 cols x 3 reserve rows to up to 14 cols x 7 reserve rows,
     * dynamically clamped to fit the user's screen resolution with comfortable margins.
     */
    @SuppressWarnings("unchecked")
    private int enlargeDeploymentDialogIfNeeded(
            Object fdd,
            UIPanelAPI innerPanel,
            Object deployedGrid,
            Object reservesGrid) throws Throwable {

        Object scrollingList = gridGetListHandle.invoke(reservesGrid);
        if (scrollingList == null) return 10;

        float itemW = (float) listGetItemWidthHandle.invoke(scrollingList);
        float itemH = (float) listGetItemHeightHandle.invoke(scrollingList);
        if (itemW <= 0f) itemW = 58f;
        if (itemH <= 0f) itemH = 58f;

        float screenW = Global.getSettings().getScreenWidth();
        float screenH = Global.getSettings().getScreenHeight();

        int maxColsForScreen = Math.max(10, Math.min(ENLARGED_TOTAL_COLS, (int) ((screenW - 140f) / itemW)));
        float targetInnerW = maxColsForScreen * itemW + 34f;
        float targetGridW = targetInnerW - 22f;

        PositionAPI innerPos = innerPanel.getPosition();
        PositionAPI resPos = ((UIComponentAPI) reservesGrid).getPosition();
        PositionAPI depPos = (deployedGrid instanceof UIComponentAPI)
                ? ((UIComponentAPI) deployedGrid).getPosition()
                : null;
        if (innerPos == null || resPos == null) return maxColsForScreen;

        float oldInnerW = innerPos.getWidth();
        float oldInnerH = innerPos.getHeight();
        float oldResH = resPos.getHeight();
        float oldDepH = (depPos != null && depPos.getHeight() > 60f) ? depPos.getHeight() : 174f;
        float targetDepH = Math.max(oldDepH, ENLARGED_FLEET_COMMAND_HEIGHT);

        float overheadH = Math.max(260f, (oldInnerH - oldResH) + (targetDepH - oldDepH));
        int maxRowsForScreen = Math.max(4, Math.min(TARGET_RESERVE_VISIBLE_ROWS, (int) ((screenH - overheadH - 80f) / itemH)));
        float targetResH = maxRowsForScreen * itemH;

        if (Math.abs(oldInnerW - targetInnerW) > 4f
                || Math.abs(oldResH - targetResH) > 4f
                || Math.abs(oldDepH - targetDepH) > 4f) {
            float targetInnerH = oldInnerH + (targetResH - oldResH) + (targetDepH - oldDepH);

            fddSizeToInnerHandle.invoke(fdd, targetInnerW, targetInnerH);
            if (fdd instanceof UIComponentAPI && ((UIComponentAPI) fdd).getPosition() != null) {
                ((UIComponentAPI) fdd).getPosition().inMid();
            }

            if (deployedGrid instanceof UIComponentAPI) {
                if (depPos != null) {
                    depPos.setSize(targetGridW, targetDepH);
                    if (panelSetSizeHandle != null) {
                        try {
                            panelSetSizeHandle.invoke(deployedGrid, targetGridW, targetDepH);
                        } catch (Throwable ignored) {
                        }
                    }
                }
                if (gridSetColsFieldHandle != null) {
                    try {
                        gridSetColsFieldHandle.invoke(deployedGrid, maxColsForScreen);
                    } catch (Throwable ignored) {
                    }
                }
                reflowGridItemsToColumns(deployedGrid, maxColsForScreen);
            }

            resPos.setSize(targetGridW, targetResH);
            if (panelSetSizeHandle != null) {
                try {
                    panelSetSizeHandle.invoke(reservesGrid, targetGridW, targetResH);
                } catch (Throwable ignored) {
                }
            }
            if (gridSetColsFieldHandle != null) {
                try {
                    gridSetColsFieldHandle.invoke(reservesGrid, maxColsForScreen);
                } catch (Throwable ignored) {
                }
            }
            if (listSetColsFieldHandle != null) {
                try {
                    listSetColsFieldHandle.invoke(scrollingList, maxColsForScreen);
                } catch (Throwable ignored) {
                }
            }

            List<UIComponentAPI> children = (List<UIComponentAPI>) panelGetChildrenCopyHandle.invoke(innerPanel);
            for (UIComponentAPI child : children) {
                if (child == null || child == deployedGrid || child == reservesGrid) continue;
                PositionAPI cp = child.getPosition();
                if (cp == null) continue;
                if (Math.abs(cp.getWidth() - oldInnerW) <= 6f) {
                    cp.setSize(targetInnerW, cp.getHeight());
                } else if (Math.abs(cp.getWidth() - (10f * itemW + 4f)) <= 16f) {
                    cp.setSize(targetGridW, cp.getHeight());
                }
            }

            if (posRecomputeHandle != null) {
                posRecomputeHandle.invoke(innerPos);
            }
        }

        return maxColsForScreen;
    }

    @SuppressWarnings("unchecked")
    private void reflowGridItemsToColumns(Object shipGrid, int cols) throws Throwable {
        if (shipGrid == null || cols <= 0) return;
        Object scrollingList = gridGetListHandle.invoke(shipGrid);
        if (scrollingList == null) return;
        float itemW = (float) listGetItemWidthHandle.invoke(scrollingList);
        float itemH = (float) listGetItemHeightHandle.invoke(scrollingList);
        List<UIComponentAPI> items = (List<UIComponentAPI>) listGetItemsHandle.invoke(scrollingList);
        if (items == null || items.isEmpty()) return;

        for (int i = 0; i < items.size(); i++) {
            UIComponentAPI comp = items.get(i);
            if (comp != null && comp.getPosition() != null) {
                int r = i / cols;
                int c = i % cols;
                comp.getPosition().setSize(itemW, itemH).inTL(c * itemW, r * itemH);
            }
        }
        int totalRows = (items.size() + cols - 1) / cols;
        Object scroller = listGetScrollerHandle.invoke(scrollingList);
        if (scroller != null) {
            scrollerSetContentSizeHandle.invoke(scroller, cols * itemW, totalRows * itemH);
            scrollerPackHandle.invoke(scroller);
            scrollerClampOffsetHandle.invoke(scroller);
        }
    }

    private Object[] findDeployedAndReservesGrids(UIPanelAPI innerPanel) throws Throwable {
        Object highestGrid = null;
        Object lowestGrid = null;
        float highestY = -Float.MAX_VALUE;
        float lowestY = Float.MAX_VALUE;
        @SuppressWarnings("unchecked")
        List<UIComponentAPI> children = (List<UIComponentAPI>) panelGetChildrenCopyHandle.invoke(innerPanel);
        for (UIComponentAPI child : children) {
            if (child != null && shipGridClass.isInstance(child) && child.getPosition() != null) {
                float y = child.getPosition().getY();
                if (y > highestY) {
                    highestY = y;
                    highestGrid = child;
                }
                if (y < lowestY) {
                    lowestY = y;
                    lowestGrid = child;
                }
            }
        }
        if (highestGrid == lowestGrid) {
            highestGrid = null;
        }
        return new Object[]{highestGrid, lowestGrid};
    }

    @SuppressWarnings("unchecked")
    private void hideVanillaDeployedSectionLabels(UIPanelAPI innerPanel) throws Throwable {
        if (innerPanel == null) return;
        List<UIComponentAPI> children = (List<UIComponentAPI>) panelGetChildrenCopyHandle.invoke(innerPanel);
        if (children == null) return;
        for (UIComponentAPI child : children) {
            if (child instanceof LabelAPI) {
                LabelAPI lbl = (LabelAPI) child;
                String txt = lbl.getText();
                if (txt != null) {
                    String lower = txt.trim().toLowerCase(Locale.ROOT);
                    if (lower.contains("no ships deployed")
                            || lower.contains("no allied ships deployed")
                            || lower.equals("deployed ships")) {
                        lbl.setText("");
                        lbl.setOpacity(0f);
                    }
                }
            }
        }
    }

    private String buildMembersSignature(
            List<FleetMemberAPI> deployedMembers,
            List<FleetMemberAPI> reserveMembers,
            List<PermanentDivisionSpec> nonEmptyDivs,
            int totalCols) {
        StringBuilder sb = new StringBuilder((deployedMembers.size() + reserveMembers.size()) * 14 + 24);
        sb.append("D:");
        for (FleetMemberAPI m : deployedMembers) {
            if (m != null) {
                sb.append(m.getId()).append(',');
            }
        }
        sb.append("|R:");
        for (FleetMemberAPI m : reserveMembers) {
            if (m != null) {
                sb.append(m.getId()).append(',');
            }
        }
        sb.append('|').append(nonEmptyDivs.size()).append('|').append(totalCols)
                .append('|').append(isPursuitFlankDeploymentAvailable() ? '1' : '0');
        return sb.toString();
    }

    private boolean isPursuitFlankDeploymentAvailable() {
        try {
            CombatEngineAPI engine = Global.getCombatEngine();
            if (engine != null) {
                if (engine.getCustomData() != null
                        && Boolean.TRUE.equals(engine.getCustomData().get("can_deploy_left_right"))) {
                    return true;
                }
                if (hasCommanderCanDeployLeftRightStat(engine)) {
                    return true;
                }
                com.fs.starfarer.api.combat.BattleCreationContext ctx = engine.getContext();
                if (ctx != null && ctx.getOtherGoal() == com.fs.starfarer.api.fleet.FleetGoal.ESCAPE) {
                    return true;
                }
                com.fs.starfarer.api.combat.CombatFleetManagerAPI enemyFm = engine.getFleetManager(1);
                if (enemyFm != null && enemyFm.getGoal() == com.fs.starfarer.api.fleet.FleetGoal.ESCAPE) {
                    return true;
                }
                if (enemyGroup != null
                        && enemyGroup.missionContext == DivisionModel.MissionContextType.REARGUARD_ACTION) {
                    return true;
                }
                if (playerGroup != null
                        && playerGroup.missionContext == DivisionModel.MissionContextType.INTERCEPTION) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private boolean hasCommanderCanDeployLeftRightStat(CombatEngineAPI engine) {
        try {
            if (engine == null) return false;
            com.fs.starfarer.api.combat.CombatFleetManagerAPI playerFm = engine.getFleetManager(0);
            if (playerFm == null) return false;
            PersonAPI cmdr = playerFm.getFleetCommanderPreferPlayer();
            if (cmdr != null && cmdr.getStats() != null && cmdr.getStats().getDynamic() != null) {
                return cmdr.getStats().getDynamic().getMod("can_deploy_left_right").computeEffective(0f) > 0f;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private boolean canMemberDeployLeftRight(FleetMemberAPI m) {
        if (m == null || m.isFighterWing() || m.isStation()) return false;
        CombatEngineAPI engine = Global.getCombatEngine();
        if (engine != null) {
            if (hasCommanderCanDeployLeftRightStat(engine)
                    || (engine.getCustomData() != null
                        && Boolean.TRUE.equals(engine.getCustomData().get("can_deploy_left_right")))) {
                return true;
            }
        }
        try {
            if (m.getStats() != null && m.getStats().getDynamic() != null
                    && m.getStats().getDynamic().getMod("can_deploy_left_right").computeEffective(0f) > 0f) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        if (memberCanDeployLeftRightHandle != null) {
            try {
                return (boolean) memberCanDeployLeftRightHandle.invoke(m);
            } catch (Throwable ignored) {
            }
        }
        return m.isFrigate();
    }

    private static class MemberIconEntry {
        final FleetMemberAPI member;
        final Object button;
        final Object icon;
        boolean isAlreadyDeployed;

        MemberIconEntry(FleetMemberAPI member, Object button, Object icon, boolean isAlreadyDeployed) {
            this.member = member;
            this.button = button;
            this.icon = icon;
            this.isAlreadyDeployed = isAlreadyDeployed;
        }
    }

    private void organizeReservesByDivisionRows(
            Object fdd,
            Object deployedGrid,
            Object reservesGrid,
            List<FleetMemberAPI> deployedMembersList,
            List<FleetMemberAPI> reserveMembersList,
            List<PermanentDivisionSpec> nonEmptyDivisions,
            int totalCols) throws Throwable {

        // 1. Capture existing ship buttons and icons from BOTH deployedGrid and reservesGrid
        //    before clearing their ScrollingLists (using cachedEntriesForActiveFdd across re-layouts)
        Map<String, MemberIconEntry> byMemberId = new LinkedHashMap<>();

        if (deployedGrid != null && deployedMembersList != null) {
            for (FleetMemberAPI m : new ArrayList<>(deployedMembersList)) {
                if (m == null || m.isAlly() || m.getId() == null) continue;
                Object btn = gridGetButtonForMemberHandle.invoke(deployedGrid, m);
                Object icon = gridGetIconForMemberHandle.invoke(deployedGrid, m);
                MemberIconEntry entry;
                if (btn != null && icon != null) {
                    entry = new MemberIconEntry(m, btn, icon, true);
                    cachedEntriesForActiveFdd.put(m.getId(), entry);
                } else {
                    entry = cachedEntriesForActiveFdd.get(m.getId());
                    if (entry != null) {
                        entry.isAlreadyDeployed = true;
                    }
                }
                if (entry != null) {
                    // Clear any stale "DEPLOY" text on already-deployed ship icons
                    if (iconSetDeployStateHandle != null) {
                        try {
                            iconSetDeployStateHandle.invoke(entry.icon, -1);
                        } catch (Throwable ignored) {
                        }
                    }
                    applyIconSquareTint(entry.icon, true);
                    byMemberId.put(m.getId(), entry);
                }
            }
            // Requirement A: Clear the visual ScrollingList of deployedGrid so no ships render in the top section
            try {
                compSetOpacityHandle.invoke(deployedGrid, 0f);
            } catch (Throwable ignored) {
            }
            Object deployedScrollingList = gridGetListHandle.invoke(deployedGrid);
            if (deployedScrollingList != null) {
                safeClearScrollingList(deployedScrollingList);
                Object depScroller = listGetScrollerHandle.invoke(deployedScrollingList);
                if (depScroller != null) {
                    try {
                        scrollerSetShowGridHandle.invoke(depScroller, 0f, 0f, false);
                    } catch (Throwable ignored) {
                    }
                    scrollerSetContentSizeHandle.invoke(depScroller, 0f, 0f);
                    scrollerPackHandle.invoke(depScroller);
                }
            }
        }

        if (reserveMembersList != null) {
            for (FleetMemberAPI m : new ArrayList<>(reserveMembersList)) {
                if (m == null || m.isAlly() || m.getId() == null) continue;
                Object btn = gridGetButtonForMemberHandle.invoke(reservesGrid, m);
                Object icon = gridGetIconForMemberHandle.invoke(reservesGrid, m);
                MemberIconEntry entry;
                if (btn != null && icon != null) {
                    entry = new MemberIconEntry(m, btn, icon, false);
                    cachedEntriesForActiveFdd.put(m.getId(), entry);
                } else {
                    entry = cachedEntriesForActiveFdd.get(m.getId());
                    if (entry != null) {
                        entry.isAlreadyDeployed = false;
                    }
                }
                if (entry != null && !byMemberId.containsKey(m.getId())) {
                    byMemberId.put(m.getId(), entry);
                }
            }
        }

        if (byMemberId.isEmpty()) return;

        Object scrollingList = gridGetListHandle.invoke(reservesGrid);
        if (scrollingList == null) return;

        if (totalCols < 6) totalCols = ENLARGED_TOTAL_COLS;
        float itemW = (float) listGetItemWidthHandle.invoke(scrollingList);
        float itemH = (float) listGetItemHeightHandle.invoke(scrollingList);

        // 2. Partition all fleet ships (both already-deployed and reserve) into rows following the player's
        //    list of non-empty Permanent Divisions
        Set<String> placedMemberIds = new HashSet<>();
        List<FleetMemberAPI> orderedReserveMembers = new ArrayList<>(reserveMembersList.size());
        IndexedMemberList indexedReserveMembers = new IndexedMemberList();

        // Clear the ScrollingList UI items (while keeping scroll position)
        safeClearScrollingList(scrollingList);

        int currentSlotIndex = 0;
        int labelCols = LABEL_COLS; // Columns 0..1 (116px wide) hold the Division Row Header card
        int shipsPerRow = Math.max(1, totalCols - labelCols);
        DivisionNomenclature.NomenclatureCategory playerNomCat = DivisionNomenclature.getPlayerNomenclatureCategory();
        int divSeq = 1;

        for (PermanentDivisionSpec divSpec : nonEmptyDivisions) {
            List<MemberIconEntry> divEntries = new ArrayList<>();

            // Put the division's designated Flagship first in the row if present
            if (divSpec.flagshipMemberId != null) {
                MemberIconEntry flagEntry = byMemberId.get(divSpec.flagshipMemberId);
                if (flagEntry != null && divSpec.memberIds.contains(divSpec.flagshipMemberId)
                        && !placedMemberIds.contains(divSpec.flagshipMemberId)) {
                    divEntries.add(flagEntry);
                    placedMemberIds.add(divSpec.flagshipMemberId);
                }
            }

            // Followed by the remaining members in division order
            for (String memberId : divSpec.memberIds) {
                if (placedMemberIds.contains(memberId)) continue;
                MemberIconEntry entry = byMemberId.get(memberId);
                if (entry != null) {
                    divEntries.add(entry);
                    placedMemberIds.add(memberId);
                }
            }

            if (divEntries.isEmpty()) {
                continue;
            }

            boolean isFlagshipDiv = false;
            for (MemberIconEntry e : divEntries) {
                if (!e.isAlreadyDeployed) {
                    orderedReserveMembers.add(e.member);
                }
                if (e.member != null && e.member.isFlagship()) {
                    isFlagshipDiv = true;
                }
            }

            PermanentDivisionManager.FleetDoctrineConfig docCfg = PermanentDivisionManager.getFleetDoctrine();
            PermanentDivisionManager.DivisionFormation divFm = resolveBattleRowFormation(divSpec, docCfg);
            String rowTitle = DivisionNomenclature.resolveDynamicDivisionDisplayName(
                    playerNomCat,
                    divSpec.archetype,
                    divSeq++,
                    divSpec.name);

            currentSlotIndex = appendRowGroupToScrollingList(
                    fdd,
                    scrollingList,
                    rowTitle,
                    true,
                    divSpec,
                    divFm,
                    isFlagshipDiv,
                    divEntries,
                    indexedReserveMembers,
                    currentSlotIndex,
                    totalCols,
                    labelCols,
                    shipsPerRow,
                    itemW,
                    itemH);
        }

        // 3. Place any unassigned ships in their own row(s) below the player's divisions
        List<MemberIconEntry> unassignedEntries = new ArrayList<>();
        for (Map.Entry<String, MemberIconEntry> e : byMemberId.entrySet()) {
            if (!placedMemberIds.contains(e.getKey())) {
                MemberIconEntry entry = e.getValue();
                unassignedEntries.add(entry);
                if (!entry.isAlreadyDeployed) {
                    orderedReserveMembers.add(entry.member);
                }
            }
        }

        if (!unassignedEntries.isEmpty()) {
            currentSlotIndex = appendRowGroupToScrollingList(
                    fdd,
                    scrollingList,
                    "Unassigned",
                    false,
                    null,
                    null,
                    false,
                    unassignedEntries,
                    indexedReserveMembers,
                    currentSlotIndex,
                    totalCols,
                    labelCols,
                    shipsPerRow,
                    itemW,
                    itemH);
        }

        // 4. Update scroller content size for the enlarged column count
        int totalRows = (currentSlotIndex + totalCols - 1) / totalCols;
        Object scroller = listGetScrollerHandle.invoke(scrollingList);
        activeReservesScrollerPos = (scroller instanceof UIComponentAPI)
                ? ((UIComponentAPI) scroller).getPosition()
                : ((reservesGrid instanceof UIComponentAPI) ? ((UIComponentAPI) reservesGrid).getPosition() : null);
        if (scroller != null) {
            if (scroller instanceof UIComponentAPI) {
                sanitizePositionTree(((UIComponentAPI) scroller).getPosition());
            }
            try {
                scrollerSetShowGridHandle.invoke(scroller, itemW, itemH, false);
            } catch (Throwable ignored) {
            }
            scrollerSetContentSizeHandle.invoke(scroller, totalCols * itemW, totalRows * itemH);
            scrollerPackHandle.invoke(scroller);
            scrollerClampOffsetHandle.invoke(scroller);
        }

        // 5. Sync reserveMembersList order to match the division row order (only undeployed reserve ships!),
        //    while defensively preserving any non-null member (e.g. transient buttonless/ally entry) at the tail
        //    so reserveMembersList can never lose an item.
        if (reserveMembersList != null) {
            for (FleetMemberAPI existing : reserveMembersList) {
                if (existing != null && !orderedReserveMembers.contains(existing)) {
                    orderedReserveMembers.add(existing);
                }
            }
        }
        indexedReserveMembers.addAll(orderedReserveMembers);
        this.lastIndexedReserveMembers = indexedReserveMembers;
        reserveMembersList.clear();
        reserveMembersList.addAll(orderedReserveMembers);
    }

    @SuppressWarnings("unchecked")
    private void safeClearScrollingList(Object scrollingList) throws Throwable {
        if (scrollingList == null) return;
        Object scroller = listGetScrollerHandle != null ? listGetScrollerHandle.invoke(scrollingList) : null;
        Object contentContainer = (scroller != null && scrollerGetContentContainerHandle != null)
                ? scrollerGetContentContainerHandle.invoke(scroller)
                : null;
        PositionAPI scrollerPos = scroller instanceof UIComponentAPI
                ? ((UIComponentAPI) scroller).getPosition()
                : null;
        PositionAPI contentPos = contentContainer instanceof UIComponentAPI
                ? ((UIComponentAPI) contentContainer).getPosition()
                : null;
        try {
            if (posSetSuspendRecomputeHandle != null) {
                if (scrollerPos != null) posSetSuspendRecomputeHandle.invoke(scrollerPos, true);
                if (contentPos != null) posSetSuspendRecomputeHandle.invoke(contentPos, true);
            }
            if (contentContainer != null && panelGetChildrenCopyHandle != null) {
                Set<Object> vItemSet = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
                if (listGetItemsHandle != null) {
                    List<?> vItems = (List<?>) listGetItemsHandle.invoke(scrollingList);
                    if (vItems != null) {
                        for (Object it : vItems) {
                            if (it != null) vItemSet.add(it);
                        }
                    }
                }
                List<?> rawChildren = (List<?>) panelGetChildrenCopyHandle.invoke(contentContainer);
                if (rawChildren != null) {
                    for (Object child : new ArrayList<Object>(rawChildren)) {
                        if (child == null) continue;
                        if (child instanceof UIComponentAPI) {
                            PositionAPI cPos = ((UIComponentAPI) child).getPosition();
                            if (cPos != null && posGetBaseHandle != null && posGetBaseHandle.invoke(cPos) != null) {
                                cPos.inTL(0f, 0f);
                            }
                        }
                        if (!vItemSet.contains(child) && panelRemoveHandle != null) {
                            panelRemoveHandle.invoke(contentContainer, child);
                        }
                    }
                }
            }
            listClearHandle.invoke(scrollingList, false);
        } finally {
            if (contentPos != null) sanitizePositionTree(contentPos);
            if (scrollerPos != null) sanitizePositionTree(scrollerPos);
            if (posSetSuspendRecomputeHandle != null) {
                if (contentPos != null) {
                    try {
                        posSetSuspendRecomputeHandle.invoke(contentPos, false);
                    } catch (Throwable ignored) {
                    }
                }
                if (scrollerPos != null) {
                    try {
                        posSetSuspendRecomputeHandle.invoke(scrollerPos, false);
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (posRecomputeHandle != null) {
                if (contentPos != null) {
                    try {
                        posRecomputeHandle.invoke(contentPos);
                    } catch (Throwable ignored) {
                    }
                }
                if (scrollerPos != null) {
                    try {
                        posRecomputeHandle.invoke(scrollerPos);
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void sanitizePositionTree(PositionAPI rootPos) {
        if (rootPos == null || posChildrenListGetterHandle == null || posGetBaseHandle == null) {
            return;
        }
        try {
            Set<Object> visited = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
            sanitizePositionNodeRecursive(rootPos, visited);
        } catch (Throwable ignored) {
        }
    }

    private void sanitizePositionNodeRecursive(Object posNode, Set<Object> visited) throws Throwable {
        if (posNode == null || !visited.add(posNode)) {
            return;
        }
        List<?> children = (List<?>) posChildrenListGetterHandle.invoke(posNode);
        if (children == null || children.isEmpty()) {
            return;
        }
        Set<Object> childSet = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());
        for (Object ch : children) {
            if (ch != null) {
                childSet.add(ch);
            }
        }
        for (Object ch : new ArrayList<Object>(children)) {
            if (ch == null) continue;
            Object basePos = posGetBaseHandle.invoke(ch);
            if (basePos != null && !childSet.contains(basePos) && ch instanceof PositionAPI) {
                PositionAPI p = (PositionAPI) ch;
                p.inTL(0f, 0f);
            }
            sanitizePositionNodeRecursive(ch, visited);
        }
    }

    private int appendRowGroupToScrollingList(
            Object fdd,
            Object scrollingList,
            String groupTitle,
            boolean isDivisionRow,
            PermanentDivisionSpec divSpec,
            PermanentDivisionManager.DivisionFormation divFm,
            boolean isFlagshipDiv,
            List<MemberIconEntry> entries,
            IndexedMemberList indexedReserveMembers,
            int currentSlotIndex,
            int totalCols,
            int labelCols,
            int shipsPerRow,
            float itemW,
            float itemH) throws Throwable {

        float totalDp = 0f;
        for (MemberIconEntry e : entries) {
            totalDp += e.member.getDeploymentPointsCost();
        }

        int rowsForGroup = Math.max(1, (entries.size() + shipsPerRow - 1) / shipsPerRow);
        float groupCardHeight = itemH * rowsForGroup;

        int idx = 0;
        boolean firstRowOfGroup = true;
        while (idx < entries.size()) {
            while ((currentSlotIndex % totalCols) != 0) {
                addEmptySpacerCell(scrollingList, currentSlotIndex, totalCols, itemW, itemH);
                currentSlotIndex++;
            }

            int rowIdx = currentSlotIndex / totalCols;

            if (firstRowOfGroup) {
                CustomPanelAPI headerCard = createRowHeaderCard(
                        fdd,
                        groupTitle,
                        totalDp,
                        isDivisionRow,
                        divSpec,
                        divFm,
                        isFlagshipDiv,
                        entries,
                        itemW * labelCols,
                        groupCardHeight,
                        totalCols * itemW);
                listAddItemHandle.invoke(scrollingList, headerCard, null);
                headerCard.getPosition()
                        .setSize(itemW * labelCols - 3f, groupCardHeight - 2f)
                        .inTL(0f, rowIdx * itemH);
                currentSlotIndex++;

                for (int c = 1; c < labelCols; c++) {
                    addEmptySpacerCell(scrollingList, currentSlotIndex, totalCols, itemW, itemH);
                    currentSlotIndex++;
                }
                firstRowOfGroup = false;
            } else {
                for (int c = 0; c < labelCols; c++) {
                    addEmptySpacerCell(scrollingList, currentSlotIndex, totalCols, itemW, itemH);
                    currentSlotIndex++;
                }
            }

            int countInRow = 0;
            while (idx < entries.size() && countInRow < shipsPerRow) {
                MemberIconEntry entry = entries.get(idx++);
                int slotCol = currentSlotIndex % totalCols;
                int slotRow = currentSlotIndex / totalCols;
                listAddItemHandle.invoke(scrollingList, entry.button, entry.icon);
                if (indexedReserveMembers != null && !entry.isAlreadyDeployed) {
                    indexedReserveMembers.recordSlotMapping(currentSlotIndex, entry.member);
                }
                if (entry.button instanceof UIComponentAPI) {
                    PositionAPI bp = ((UIComponentAPI) entry.button).getPosition();
                    if (bp != null) {
                        bp.setSize(itemW, itemH).inTL(slotCol * itemW, slotRow * itemH);
                    }
                }
                currentSlotIndex++;
                countInRow++;
            }

            while ((currentSlotIndex % totalCols) != 0) {
                addEmptySpacerCell(scrollingList, currentSlotIndex, totalCols, itemW, itemH);
                currentSlotIndex++;
            }
        }

        return currentSlotIndex;
    }

    private void addEmptySpacerCell(
            Object scrollingList,
            int slotIndex,
            int totalCols,
            float itemW,
            float itemH) throws Throwable {
        int col = slotIndex % totalCols;
        int row = slotIndex / totalCols;
        CustomPanelAPI spacer = Global.getSettings().createCustom(0f, 0f, null);
        listAddItemHandle.invoke(scrollingList, spacer, null);
        spacer.getPosition().setSize(0f, 0f).inTL(col * itemW, row * itemH);
    }

    private CustomPanelAPI createRowHeaderCard(
            final Object fdd,
            final String title,
            final float totalDp,
            final boolean isDivisionRow,
            final PermanentDivisionSpec divSpec,
            final PermanentDivisionManager.DivisionFormation divFm,
            final boolean isFlagshipDiv,
            final List<MemberIconEntry> groupEntries,
            final float width,
            final float height,
            final float rowSpanWidth) {

        final ButtonAPI[] toggleBtnHolder = new ButtonAPI[3];
        final CustomPanelAPI[] cardRef = new CustomPanelAPI[1];
        final Color accentColor = isDivisionRow ? DIV_ACCENT_COLOR : UNASSIGNED_ACCENT_COLOR;
        final float cardW = width - 3f;
        final float cardH = height - 2f;

        Color titleColor = isDivisionRow ? DIV_HEADER_TEXT_COLOR : UNASSIGNED_TEXT_COLOR;
        Color btnBase = isDivisionRow ? DIV_BTN_BASE_COLOR : UNASSIGNED_BTN_BASE;
        Color btnDark = isDivisionRow ? DIV_BTN_DARK_COLOR : UNASSIGNED_BTN_DARK;

        LabelAPI line1Label = Global.getSettings().createLabel("", Fonts.ORBITRON_12);
        line1Label.setColor(titleColor);
        line1Label.setAlignment(Alignment.LMID);

        LabelAPI line2Label = Global.getSettings().createLabel("", Fonts.ORBITRON_12);
        line2Label.setColor(titleColor);
        line2Label.setAlignment(Alignment.LMID);

        boolean hasFormationBadge = isDivisionRow && divFm != null;
        float line1LeftX = hasFormationBadge ? 20f : 6f;
        float line2LeftX = 6f;
        float maxLine1W = Math.max(42f, cardW - line1LeftX - 4f);
        float maxLine2W = Math.max(54f, cardW - line2LeftX - 4f);

        String[] lines = splitDeploymentCardTitleLines(title, line1Label, maxLine1W, maxLine2W);
        final boolean isTwoLineTitle = (lines.length >= 2 && lines[1] != null && !lines[1].isEmpty());
        // Vertical center offset from top of card for the 12x12 formation icon badge so it aligns with Line 1
        final float iconCenterTopY = isTwoLineTitle ? 9.5f : 15.5f;

        BaseCustomUIPanelPlugin cardPlugin = new BaseCustomUIPanelPlugin() {
            @Override
            public void renderBelow(float alphaMult) {
                CustomPanelAPI self = cardRef[0];
                if (self == null || self.getPosition() == null) return;
                PositionAPI pos = self.getPosition();
                float x = pos.getX() + 1f;
                float y = pos.getY() + 2f;
                float w = width - 4f;
                float h = height - 4f;

                float r = accentColor.getRed() / 255f;
                float g = accentColor.getGreen() / 255f;
                float b = accentColor.getBlue() / 255f;

                GL11.glDisable(GL11.GL_TEXTURE_2D);
                GL11.glEnable(GL11.GL_BLEND);
                GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);

                // Dark card backdrop
                GL11.glColor4f(0.03f, 0.06f, 0.10f, 0.92f * alphaMult);
                GL11.glBegin(GL11.GL_QUADS);
                GL11.glVertex2f(x, y);
                GL11.glVertex2f(x + w, y);
                GL11.glVertex2f(x + w, y + h);
                GL11.glVertex2f(x, y + h);
                GL11.glEnd();

                // Left vertical accent stripe
                GL11.glColor4f(r, g, b, 0.92f * alphaMult);
                GL11.glBegin(GL11.GL_QUADS);
                GL11.glVertex2f(x, y);
                GL11.glVertex2f(x + 3f, y);
                GL11.glVertex2f(x + 3f, y + h);
                GL11.glVertex2f(x, y + h);
                GL11.glEnd();

                // Subtle row frame enclosing the division's ships
                if (rowSpanWidth > w + 4f) {
                    GL11.glLineWidth(1.0f);
                    GL11.glColor4f(r, g, b, 0.25f * alphaMult);
                    GL11.glBegin(GL11.GL_LINE_LOOP);
                    GL11.glVertex2f(x, y);
                    GL11.glVertex2f(pos.getX() + rowSpanWidth - 2f, y);
                    GL11.glVertex2f(pos.getX() + rowSpanWidth - 2f, y + h);
                    GL11.glVertex2f(x, y + h);
                    GL11.glEnd();
                }

                GL11.glLineWidth(1.0f);
                GL11.glColor4f(1f, 1f, 1f, 1f);
                GL11.glEnable(GL11.GL_TEXTURE_2D);

                // Render 12x12 Formation Icon Box aligned with the division name
                PermanentDivisionManager.DivisionFormation activeDivFm = (divSpec != null)
                        ? resolveBattleRowFormation(divSpec, PermanentDivisionManager.getFleetDoctrine())
                        : divFm;
                if (isDivisionRow && activeDivFm != null) {
                    float iconSize = 12f;
                    float iconCx = pos.getX() + 11.5f;
                    float iconCy = pos.getY() + pos.getHeight() - iconCenterTopY;
                    FleetDoctrineDialog.renderFormationIcon(
                            activeDivFm,
                            iconCx,
                            iconCy,
                            iconSize,
                            Color.WHITE,
                            0.95f * alphaMult,
                            isFlagshipDiv);
                }
            }

            @Override
            public void render(float alphaMult) {
                PositionAPI clipPos = activeReservesScrollerPos;
                renderGoldenSquaresForGroupEntries(fdd, groupEntries, clipPos, alphaMult);
                renderDeploymentRowShipPreviews(groupEntries, clipPos, alphaMult);
            }

            @Override
            public void buttonPressed(Object buttonId) {
                if ("TOGGLE_ROW".equals(buttonId)) {
                    ButtonAPI btn = toggleBtnHolder[0];
                    if (btn != null) btn.setChecked(false);
                    toggleGroupSelectionForZone(fdd, groupEntries, 1);
                } else if ("DEPLOY_LEFT_ROW".equals(buttonId)) {
                    ButtonAPI btn = toggleBtnHolder[1];
                    if (btn != null) btn.setChecked(false);
                    toggleGroupSelectionForZone(fdd, groupEntries, 2);
                } else if ("DEPLOY_RIGHT_ROW".equals(buttonId)) {
                    ButtonAPI btn = toggleBtnHolder[2];
                    if (btn != null) btn.setChecked(false);
                    toggleGroupSelectionForZone(fdd, groupEntries, 3);
                }
            }

            @Override
            public void advance(float amount) {
                ButtonAPI btnCenter = toggleBtnHolder[0];
                if (btnCenter != null && btnCenter.isChecked()) {
                    btnCenter.setChecked(false);
                    toggleGroupSelectionForZone(fdd, groupEntries, 1);
                }
                ButtonAPI btnLeft = toggleBtnHolder[1];
                if (btnLeft != null && btnLeft.isChecked()) {
                    btnLeft.setChecked(false);
                    toggleGroupSelectionForZone(fdd, groupEntries, 2);
                }
                ButtonAPI btnRight = toggleBtnHolder[2];
                if (btnRight != null && btnRight.isChecked()) {
                    btnRight.setChecked(false);
                    toggleGroupSelectionForZone(fdd, groupEntries, 3);
                }
            }
        };

        CustomPanelAPI card = Global.getSettings().createCustom(cardW, cardH, cardPlugin);
        cardRef[0] = card;

        // Pre-initialize non-zero label widths before setText() so Starsector's label never word-wraps spaces into newlines
        PositionAPI p1 = card.addComponent((UIComponentAPI) line1Label);
        PositionAPI p2 = card.addComponent((UIComponentAPI) line2Label);
        float boxW1 = Math.max(20f, cardW - line1LeftX - 1f);
        float boxW2 = Math.max(20f, cardW - line2LeftX - 1f);
        p1.setSize(boxW1, 13f).inTL(line1LeftX, 3f);
        p2.setSize(boxW2, 13f).inTL(line2LeftX, 16f);

        if (!isTwoLineTitle) {
            String l1 = lines.length > 0 ? lines[0] : "";
            l1 = CampaignFleetTooltipOrganizer.fitSingleLineToWidth(l1, line1Label, boxW1 - 3f);
            p1.setSize(boxW1, 14f).inTL(line1LeftX, 9f);
            line1Label.setText(l1);

            p2.setSize(boxW2, 0f).inTL(line2LeftX, 0f);
            line2Label.setText("");
        } else {
            String l1 = CampaignFleetTooltipOrganizer.fitSingleLineToWidth(lines[0], line1Label, boxW1 - 3f);
            String l2 = CampaignFleetTooltipOrganizer.fitSingleLineToWidth(lines[1], line2Label, boxW2 - 3f);
            p1.setSize(boxW1, 13f).inTL(line1LeftX, 3f);
            line1Label.setText(l1);

            p2.setSize(boxW2, 13f).inTL(line2LeftX, 16f);
            line2Label.setText(l2);
        }

        // Bottom Select button(s) sit at y_top = 35f..51f (well below Line 2 at y_top = 16f..29f, so they never eat the division name)
        TooltipMakerAPI tt = card.createUIElement(cardW, cardH, false);
        String rowTipTitle = isDivisionRow && divSpec != null
                ? (title + " (" + divSpec.archetype.shortPrefix + " | " + String.format(Locale.ROOT, "%.0f DP", totalDp) + ")")
                : (title + String.format(Locale.ROOT, " (%.0f DP)", totalDp));
        String rowTipBody = isDivisionRow && divFm != null
                ? ("Formation: " + divFm.displayName + " (" + divFm.summary + ") Click to select or deselect all deployable ships in this division row.")
                : "Click to select or deselect all deployable unassigned ships in this row.";

        boolean anyFlankEligible = false;
        if (isPursuitFlankDeploymentAvailable() && groupEntries != null) {
            for (MemberIconEntry e : groupEntries) {
                if (e != null && !e.isAlreadyDeployed && canMemberDeployLeftRight(e.member)) {
                    anyFlankEligible = true;
                    break;
                }
            }
        }

        if (anyFlankEligible) {
            float sideBtnW = 24f;
            float gap = 2f;
            float centerBtnW = Math.max(44f, cardW - 8f - sideBtnW * 2f - gap * 2f);
            String centerLabel = totalDp < 100f
                    ? String.format(Locale.ROOT, "C (%.0f)", totalDp)
                    : "Center";

            ButtonAPI btnLeft = tt.addButton(
                    "L",
                    "DEPLOY_LEFT_ROW",
                    btnBase,
                    btnDark,
                    Alignment.MID,
                    CutStyle.ALL,
                    sideBtnW,
                    16f,
                    0f);
            btnLeft.getPosition().inTL(4f, 35f);
            DivisionUiWidgets.addTooltip(
                    tt,
                    btnLeft,
                    rowTipTitle + " — Deploy Left Flank",
                    "Pursuit Flank Deployment: Selects all flank-eligible ships (frigates, or all ships with Force Concentration) in this division row to deploy on the Left Flank (DEPLOY LEFT). Click again to deselect.");

            ButtonAPI btnCenter = tt.addButton(
                    centerLabel,
                    "TOGGLE_ROW",
                    btnBase,
                    btnDark,
                    Alignment.MID,
                    CutStyle.ALL,
                    centerBtnW,
                    16f,
                    0f);
            btnCenter.getPosition().inTL(4f + sideBtnW + gap, 35f);
            DivisionUiWidgets.addTooltip(
                    tt,
                    btnCenter,
                    rowTipTitle + " — Deploy Center",
                    rowTipBody + " In pursuit battles, sets all deployable ships in this division row to Center deployment (DEPLOY), or deselects them if already set to Center.");

            ButtonAPI btnRight = tt.addButton(
                    "R",
                    "DEPLOY_RIGHT_ROW",
                    btnBase,
                    btnDark,
                    Alignment.MID,
                    CutStyle.ALL,
                    sideBtnW,
                    16f,
                    0f);
            btnRight.getPosition().inTL(4f + sideBtnW + gap + centerBtnW + gap, 35f);
            DivisionUiWidgets.addTooltip(
                    tt,
                    btnRight,
                    rowTipTitle + " — Deploy Right Flank",
                    "Pursuit Flank Deployment: Selects all flank-eligible ships (frigates, or all ships with Force Concentration) in this division row to deploy on the Right Flank (DEPLOY RIGHT). Click again to deselect.");

            toggleBtnHolder[0] = btnCenter;
            toggleBtnHolder[1] = btnLeft;
            toggleBtnHolder[2] = btnRight;
        } else {
            String btnLabel = String.format(Locale.ROOT, "Select (%.0f DP)", totalDp);
            ButtonAPI btn = tt.addButton(
                    btnLabel,
                    "TOGGLE_ROW",
                    btnBase,
                    btnDark,
                    Alignment.MID,
                    CutStyle.ALL,
                    cardW - 10f,
                    16f,
                    0f);
            btn.getPosition().inTL(5f, 35f);
            DivisionUiWidgets.addTooltip(tt, btn, rowTipTitle, rowTipBody);
            toggleBtnHolder[0] = btn;
        }
        DivisionUiWidgets.addTooltip(tt, (UIComponentAPI) line1Label, rowTipTitle, rowTipBody);

        tt.setHeightSoFar(cardH);
        card.addUIElement(tt).inTL(0f, 0f);
        return card;
    }

    /**
     * Splits a deployment screen division title into at most 2 non-overflowing lines (Line 1 beside the
     * 12x12 formation icon badge within {@code maxLine1W}, and Line 2 across {@code maxLine2W}), so the
     * title always stays in the top zone ({@code y_top = 3..29px}) and never collides with the Select button
     * at {@code y_top = 35px}.
     */
    public static String[] splitDeploymentCardTitleLines(
            String rawTitle,
            LabelAPI measurer,
            float maxLine1W,
            float maxLine2W) {
        if (rawTitle == null) return new String[]{""};
        String norm = rawTitle.trim().replaceAll("\\s+", " ");
        if (norm.isEmpty()) return new String[]{""};

        if (CampaignFleetTooltipOrganizer.measureLineWidth(norm, measurer) <= maxLine1W + 1f) {
            return new String[]{norm};
        }

        String[] rawWords = norm.split(" ");
        List<String> wordList = new ArrayList<>(rawWords.length + 2);
        for (String tok : rawWords) {
            if (CampaignFleetTooltipOrganizer.measureLineWidth(tok, measurer) > maxLine1W) {
                int splitPos = Math.max(tok.indexOf('-'), tok.indexOf('/'));
                if (splitPos > 0 && splitPos < tok.length() - 1) {
                    wordList.add(tok.substring(0, splitPos + 1));
                    wordList.add(tok.substring(splitPos + 1));
                    continue;
                }
            }
            wordList.add(tok);
        }
        String[] words = wordList.toArray(new String[0]);
        if (words.length <= 1) {
            return new String[]{CampaignFleetTooltipOrganizer.fitSingleLineToWidth(norm, measurer, maxLine1W)};
        }

        String bestL1 = words[0];
        String bestL2 = "";
        float bestScore = Float.MAX_VALUE;
        for (int split = 1; split < words.length; split++) {
            StringBuilder sb1 = new StringBuilder();
            for (int i = 0; i < split; i++) {
                if (i > 0) sb1.append(' ');
                sb1.append(words[i]);
            }
            StringBuilder sb2 = new StringBuilder();
            for (int i = split; i < words.length; i++) {
                if (i > split) sb2.append(' ');
                sb2.append(words[i]);
            }
            String cand1 = sb1.toString();
            String cand2 = sb2.toString();
            float w1 = CampaignFleetTooltipOrganizer.measureLineWidth(cand1, measurer);
            float w2 = CampaignFleetTooltipOrganizer.measureLineWidth(cand2, measurer);
            float over1 = Math.max(0f, w1 - maxLine1W);
            float over2 = Math.max(0f, w2 - maxLine2W);
            float score = (over1 + over2) * 100f + Math.max(w1 / Math.max(1f, maxLine1W), w2 / Math.max(1f, maxLine2W)) * 20f
                    + Math.abs(w1 - w2) * 0.1f;
            if (score < bestScore) {
                bestScore = score;
                bestL1 = cand1;
                bestL2 = cand2;
            }
        }
        return new String[]{
                CampaignFleetTooltipOrganizer.fitSingleLineToWidth(bestL1, measurer, maxLine1W),
                CampaignFleetTooltipOrganizer.fitSingleLineToWidth(bestL2, measurer, maxLine2W)
        };
    }

    private void toggleGroupSelection(Object fdd, List<MemberIconEntry> entries) {
        toggleGroupSelectionForZone(fdd, entries, 1);
    }

    /**
     * Toggles or sets the deployment zone for all eligible ships in a division row:
     *  - {@code targetDeployState == 1}: Center ({@code "DEPLOY"}) — applies to all deployable ships in the row.
     *  - {@code targetDeployState == 2}: Left Flank ({@code "DEPLOY LEFT"}) — applies to flank-eligible ships (frigates/destroyers).
     *  - {@code targetDeployState == 3}: Right Flank ({@code "DEPLOY RIGHT"}) — applies to flank-eligible ships (frigates/destroyers).
     * If all eligible ships in the row are already in {@code targetDeployState}, deselects them ({@code -1}).
     */
    private void toggleGroupSelectionForZone(Object fdd, List<MemberIconEntry> entries, int targetDeployState) {
        if (fdd == null || entries == null || entries.isEmpty()) return;
        try {
            boolean requireFlankCapable = (targetDeployState == 2 || targetDeployState == 3);
            List<MemberIconEntry> eligible = new ArrayList<>(entries.size());
            for (MemberIconEntry e : entries) {
                if (e == null || e.isAlreadyDeployed || e.member == null || !e.member.canBeDeployedForCombat()) {
                    continue;
                }
                if (requireFlankCapable && !canMemberDeployLeftRight(e.member)) {
                    continue;
                }
                eligible.add(e);
            }
            if (eligible.isEmpty()) return;

            if (targetDeployState == 1) {
                boolean anyUnselected = false;
                boolean anyFlankSelected = false;
                boolean allInCenter = true;
                for (MemberIconEntry e : eligible) {
                    int st = getIconDeployState(fdd, e);
                    if (st == -1) {
                        anyUnselected = true;
                        allInCenter = false;
                    } else if (st == 2 || st == 3) {
                        anyFlankSelected = true;
                        allInCenter = false;
                    } else if (st != 1) {
                        allInCenter = false;
                    }
                }
                if (anyFlankSelected && anyUnselected) {
                    for (MemberIconEntry e : eligible) {
                        if (getIconDeployState(fdd, e) == -1) {
                            setEntryDeployState(fdd, e, 1);
                        }
                    }
                    return;
                }
                int desiredState = allInCenter ? -1 : 1;
                for (MemberIconEntry e : eligible) {
                    setEntryDeployState(fdd, e, desiredState);
                }
                return;
            }

            boolean allInTargetState = true;
            for (MemberIconEntry e : eligible) {
                if (getIconDeployState(fdd, e) != targetDeployState) {
                    allInTargetState = false;
                    break;
                }
            }

            int desiredState = allInTargetState ? -1 : targetDeployState;
            for (MemberIconEntry e : eligible) {
                setEntryDeployState(fdd, e, desiredState);
            }
        } catch (Throwable t) {
            LOG.warn("[DivisionAI] Failed to toggle division row in Deployment Window", t);
        }
    }

    @SuppressWarnings("unchecked")
    private int getIconDeployState(Object fdd, MemberIconEntry e) {
        if (e == null || e.icon == null) return -1;
        if (iconGetDeployStateHandle != null) {
            try {
                int st = (int) iconGetDeployStateHandle.invoke(e.icon);
                if (st >= 1) return st;
                return -1;
            } catch (Throwable ignored) {
            }
        }
        try {
            List<FleetMemberAPI> sel = (List<FleetMemberAPI>) fddGetSelectedHandle.invoke(fdd);
            if (sel != null && e.member != null) {
                for (FleetMemberAPI m : sel) {
                    if (m != null && m.getId().equals(e.member.getId())) {
                        return 1;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return -1;
    }

    @SuppressWarnings("unchecked")
    private void setEntryDeployState(Object fdd, MemberIconEntry e, int targetDeployState) throws Throwable {
        if (e == null || e.isAlreadyDeployed || e.member == null || !e.member.canBeDeployedForCombat()) return;
        int curState = getIconDeployState(fdd, e);
        if (curState == targetDeployState) {
            return;
        }
        if (iconSetDeployStateHandle != null && iconGetDeployStateHandle != null && e.icon != null) {
            if (targetDeployState == -1) {
                if (curState != -1) {
                    int preDeselectState = canMemberDeployLeftRight(e.member) ? 3 : 1;
                    iconSetDeployStateHandle.invoke(e.icon, preDeselectState);
                    fddFleetMemberClickedHandle.invoke(fdd, e.member, e.icon, null);
                    if (getIconDeployState(fdd, e) != -1) {
                        int altState = (preDeselectState == 3) ? 1 : 3;
                        iconSetDeployStateHandle.invoke(e.icon, altState);
                        fddFleetMemberClickedHandle.invoke(fdd, e.member, e.icon, null);
                    }
                    if (getIconDeployState(fdd, e) != -1) {
                        iconSetDeployStateHandle.invoke(e.icon, -1);
                        try {
                            List<FleetMemberAPI> sel = (List<FleetMemberAPI>) fddGetSelectedHandle.invoke(fdd);
                            if (sel != null) {
                                sel.remove(e.member);
                            }
                        } catch (Throwable ignored) {
                        }
                    }
                }
                return;
            }
            if (curState == -1) {
                fddFleetMemberClickedHandle.invoke(fdd, e.member, e.icon, null);
                curState = getIconDeployState(fdd, e);
                if (curState == -1) {
                    return; // Insufficient deployment points
                }
            }
            if (curState != targetDeployState) {
                iconSetDeployStateHandle.invoke(e.icon, targetDeployState);
            }
            return;
        }
        for (int attempt = 0; attempt < 4; attempt++) {
            curState = getIconDeployState(fdd, e);
            if (curState == targetDeployState) {
                break;
            }
            fddFleetMemberClickedHandle.invoke(fdd, e.member, e.icon, null);
            int nextState = getIconDeployState(fdd, e);
            if (nextState == curState) {
                break;
            }
        }
    }

    private void applyIconSquareTint(Object icon, boolean gold) {
        if (icon == null || iconGetO0OOHandle == null || o0ooSetColorsHandle == null) return;
        try {
            Object o0oo = iconGetO0OOHandle.invoke(icon);
            if (o0oo != null) {
                if (gold) {
                    o0ooSetColorsHandle.invoke(o0oo, GOLDEN_SQUARE_COLOR, GOLDEN_SQUARE_SPOTLIGHT);
                } else {
                    o0ooSetColorsHandle.invoke(o0oo, DEFAULT_RESERVE_GRID_COLOR, DEFAULT_RESERVE_GRID_COLOR);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private float computeDeploymentPreviewAdvanceDt() {
        long now = System.nanoTime();
        float dt = 0.016f;
        if (lastPreviewAdvanceNanos > 0L) {
            long elapsed = now - lastPreviewAdvanceNanos;
            if (elapsed > 0L) {
                dt = Math.min(0.1f, elapsed / 1_000_000_000f);
            } else {
                dt = 0f;
            }
        }
        lastPreviewAdvanceNanos = now;
        return dt;
    }

    /**
     * Advances ONLY currently visible cached deployment ship previews each frame so Starsector's
     * {@code CombatEngine.cleanUpShipsInHolo()} keeps their compiled OpenGL display lists and
     * {@code Ship[]} entities alive while allowing off-screen tiles to stay lightweight.
     */
    private void advanceActiveDeploymentShipPreviews(float amount) {
        if (deploymentPreviewRenderer.getCacheSize() <= 0) return;
        float dt = Float.isFinite(amount) ? Math.max(0f, Math.min(0.1f, amount)) : 0f;
        if (cachedEntriesForActiveFdd.isEmpty()) {
            deploymentPreviewRenderer.advanceAll(dt);
            return;
        }
        visiblePreviewKeysScratch.clear();
        PositionAPI clipPos = activeReservesScrollerPos;
        for (MemberIconEntry e : cachedEntriesForActiveFdd.values()) {
            if (e == null || e.member == null) continue;
            if (e.button instanceof UIComponentAPI) {
                PositionAPI bp = ((UIComponentAPI) e.button).getPosition();
                if (bp != null && !isDeploymentTileVisible(bp, clipPos)) {
                    continue;
                }
            }
            visiblePreviewKeysScratch.add(FleetMemberPreviewRenderer.resolveMemberKey(e.member));
        }
        deploymentPreviewRenderer.advanceVisible(dt, visiblePreviewKeysScratch);
    }

    private boolean canUseNativeDeploymentPreview(FleetMemberAPI member) {
        return member != null
                && iconGetHullSpriteHandle != null
                && spriteSetTextureHandle != null
                && iconSetRenderWeaponsHandle != null
                && iconSetRenderModulesHandle != null
                && iconSetRenderHologramHandle != null
                && FleetMemberPreviewRenderer.isNativeFleetMember(member);
    }

    /**
     * Suppresses ONLY the redundant static hull sprite, immediate-mode weapon pass, static module pass,
     * and hologram overlay on a vanilla {@code FleetMemberIcon} once the native {@link FleetMemberPreviewRenderer}
     * is active for that tile — preserving 100% of vanilla overlays (officer portrait, D/S-mod pips,
     * CR/hull bars, flagship star, disabled warning icon, DEPLOY text, tooltips, and click handling).
     */
    private boolean ensureVanillaIconHullSuppressed(Object icon, FleetMemberAPI member) {
        if (icon == null || !canUseNativeDeploymentPreview(member)) return false;
        if (suppressedVanillaIcons.contains(icon)) return true;
        try {
            Object hullSprite = iconGetHullSpriteHandle.invokeExact(icon);
            if (hullSprite == null) return false;
            iconSetRenderWeaponsHandle.invokeExact(icon, false);
            iconSetRenderModulesHandle.invokeExact(icon, false);
            iconSetRenderHologramHandle.invokeExact(icon, false);
            spriteSetTextureHandle.invokeExact(hullSprite, (Object) null);
            suppressedVanillaIcons.add(icon);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private float readButtonHoverGlow(Object button) {
        if (button == null || buttonGetGlowAmountHandle == null) return 0f;
        try {
            float g = (float) buttonGetGlowAmountHandle.invokeExact(button);
            return Float.isFinite(g) ? Math.max(0f, Math.min(1f, g)) : 0f;
        } catch (Throwable ignored) {
            return 0f;
        }
    }

    /**
     * Renders viewport-culled native ship previews (fitted weapons, D-mod damage decals, modules,
     * fighter wings, and hull/mothball/disabled states) for all visible ship tiles in a division row,
     * running immediately before the row's vanilla {@code Button} / {@code FleetMemberIcon} overlays.
     */
    private void renderDeploymentRowShipPreviews(
            List<MemberIconEntry> groupEntries,
            PositionAPI clipPos,
            float alphaMult) {
        if (groupEntries == null || groupEntries.isEmpty() || alphaMult <= 0.001f) return;
        float clampedAlpha = Math.max(0f, Math.min(1f, alphaMult));
        boolean anyRendered = false;

        for (MemberIconEntry e : groupEntries) {
            if (e == null || e.member == null || !(e.button instanceof UIComponentAPI)) continue;
            PositionAPI bp = ((UIComponentAPI) e.button).getPosition();
            if (bp == null) continue;
            if (!isDeploymentTileVisible(bp, clipPos)) {
                frameCulledDeploymentTilesSkipped++;
                continue;
            }
            frameVisibleDeploymentTilesRendered++;

            if (!ensureVanillaIconHullSuppressed(e.icon, e.member)) {
                continue;
            }

            boolean hullDestroyed = e.member.getStatus() != null && e.member.getStatus().getHullFraction() <= 0f;
            boolean disabledLook = hullDestroyed
                    || e.member.isMothballed()
                    || (!e.isAlreadyDeployed && !FleetMemberPreviewRenderer.safeCanBeDeployed(e.member));
            String memberKey = FleetMemberPreviewRenderer.resolveMemberKey(e.member);
            int sig = FleetMemberPreviewRenderer.computeMemberVisualSignature(e.member, disabledLook);

            float pad = 3f;
            float maxW = Math.max(8f, bp.getWidth() - pad * 2f);
            float maxH = Math.max(8f, bp.getHeight() - pad * 2f);
            float cx = bp.getX() + bp.getWidth() * 0.5f;
            float cy = bp.getY() + bp.getHeight() * 0.5f;

            deploymentPreviewRenderer.renderMemberPreview(
                    e.member, memberKey, disabledLook, sig, cx, cy, maxW, maxH, clampedAlpha);
            anyRendered = true;

            // Smooth hover highlight feedback without invalidating oO0O's cached GL display list on mouseover
            float glow = readButtonHoverGlow(e.button);
            if (glow > 0.01f) {
                float hx = bp.getX() + 2f;
                float hy = bp.getY() + 2f;
                float hw = bp.getWidth() - 4f;
                float hh = bp.getHeight() - 4f;
                if (hw > 4f && hh > 4f) {
                    GL11.glDisable(GL11.GL_TEXTURE_2D);
                    GL11.glEnable(GL11.GL_BLEND);
                    GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                    GL11.glColor4f(0.55f, 0.92f, 1.0f, 0.16f * glow * clampedAlpha);
                    GL11.glBegin(GL11.GL_QUADS);
                    GL11.glVertex2f(hx, hy);
                    GL11.glVertex2f(hx + hw, hy);
                    GL11.glVertex2f(hx + hw, hy + hh);
                    GL11.glVertex2f(hx, hy + hh);
                    GL11.glEnd();
                    GL11.glLineWidth(1.5f);
                    GL11.glColor4f(0.65f, 0.96f, 1.0f, 0.65f * glow * clampedAlpha);
                    GL11.glBegin(GL11.GL_LINE_LOOP);
                    GL11.glVertex2f(hx, hy);
                    GL11.glVertex2f(hx + hw, hy);
                    GL11.glVertex2f(hx + hw, hy + hh);
                    GL11.glVertex2f(hx, hy + hh);
                    GL11.glEnd();
                }
            }
        }

        if (anyRendered) {
            GL11.glLineWidth(1.0f);
            GL11.glColor4f(1f, 1f, 1f, 1f);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
        }
    }

    /**
     * Requirement B: Marks out both already-deployed ships and ships selected to deploy with golden squares
     * on their icons inside their division rows.
     */
    @SuppressWarnings("unchecked")
    private void renderGoldenSquaresForGroupEntries(
            Object fdd,
            List<MemberIconEntry> groupEntries,
            PositionAPI clipPos,
            float alphaMult) {
        if (groupEntries == null || groupEntries.isEmpty()) return;
        Set<String> selectedIds = new HashSet<>();
        try {
            if (fdd != null && fddGetSelectedHandle != null) {
                List<FleetMemberAPI> sel = (List<FleetMemberAPI>) fddGetSelectedHandle.invoke(fdd);
                if (sel != null) {
                    for (FleetMemberAPI m : sel) {
                        if (m != null && m.getId() != null) selectedIds.add(m.getId());
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);

        for (MemberIconEntry e : groupEntries) {
            if (e == null || e.member == null) continue;
            boolean isSelected = !e.isAlreadyDeployed && selectedIds.contains(e.member.getId());
            boolean showGold = e.isAlreadyDeployed || isSelected;
            applyIconSquareTint(e.icon, showGold);
            if (!showGold || !(e.button instanceof UIComponentAPI)) continue;

            PositionAPI bp = ((UIComponentAPI) e.button).getPosition();
            if (bp == null || !isDeploymentTileVisible(bp, clipPos)) continue;
            float bx = bp.getX() + 3f;
            float by = bp.getY() + 3f;
            float bw = bp.getWidth() - 6f;
            float bh = bp.getHeight() - 6f;
            if (bw <= 4f || bh <= 4f) continue;

            // Subtle inner golden wash
            GL11.glColor4f(1.0f, 0.84f, 0.16f, 0.11f * alphaMult);
            GL11.glBegin(GL11.GL_QUADS);
            GL11.glVertex2f(bx, by);
            GL11.glVertex2f(bx + bw, by);
            GL11.glVertex2f(bx + bw, by + bh);
            GL11.glVertex2f(bx, by + bh);
            GL11.glEnd();

            // Primary golden square border
            GL11.glLineWidth(2.0f);
            GL11.glColor4f(1.0f, 0.85f, 0.18f, 0.96f * alphaMult);
            GL11.glBegin(GL11.GL_LINE_LOOP);
            GL11.glVertex2f(bx, by);
            GL11.glVertex2f(bx + bw, by);
            GL11.glVertex2f(bx + bw, by + bh);
            GL11.glVertex2f(bx, by + bh);
            GL11.glEnd();

            // Crisp inner golden accent line
            GL11.glLineWidth(1.0f);
            GL11.glColor4f(1.0f, 0.94f, 0.55f, 0.55f * alphaMult);
            GL11.glBegin(GL11.GL_LINE_LOOP);
            GL11.glVertex2f(bx + 2f, by + 2f);
            GL11.glVertex2f(bx + bw - 2f, by + 2f);
            GL11.glVertex2f(bx + bw - 2f, by + bh - 2f);
            GL11.glVertex2f(bx + 2f, by + bh - 2f);
            GL11.glEnd();
        }

        GL11.glLineWidth(1.0f);
        GL11.glColor4f(1f, 1f, 1f, 1f);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
    }

    /**
     * Formats the primary OTC commander title in the Fleet Command section (Requirements D & E):
     *  - Standard OTC: commander name only (the surrounding panel already establishes command).
     *  - Alpha Core-equipped Flagship: "ORDO COGITATOR/MASTER: <SHIP NAME IN ALL CAPS>"
     */
    public static String formatFleetCommandOtcTitle(
            String commanderName,
            String flagshipShipName,
            boolean isAlphaCoreFlagship) {
        return formatFleetCommandOtcTitle(
                commanderName,
                flagshipShipName,
                isAlphaCoreFlagship,
                DivisionNomenclature.ConvergenceOrigin.REMNANT_COGITATOR);
    }

    public static String formatFleetCommandOtcTitle(
            String commanderName,
            String flagshipShipName,
            boolean isAlphaCoreFlagship,
            DivisionNomenclature.ConvergenceOrigin origin) {
        if (isAlphaCoreFlagship) {
            String shipUpper = (flagshipShipName != null && !flagshipShipName.trim().isEmpty())
                    ? flagshipShipName.trim().toUpperCase(Locale.ROOT)
                    : "OMEGA-NEXUS";
            DivisionNomenclature.ConvergenceOrigin eff = (origin != null)
                    ? origin
                    : DivisionNomenclature.ConvergenceOrigin.REMNANT_COGITATOR;
            return eff.fullHeaderPrefix() + ": " + shipUpper;
        }
        String name = (commanderName != null && !commanderName.trim().isEmpty())
                ? commanderName.trim()
                : "Fleet Commander";
        return name;
    }

    /**
     * Requirement E: Computes the 0.5-second jitter offset [dx, dy] for the word "MASTER" in
     * "ORDO COGITATOR/MASTER: <SHIP NAME>". Every 0.50 seconds, "MASTER" snaps to a new jitter offset
     * with a high-frequency glitch burst on each 0.5s beat.
     */
    public static float[] computeMasterJitterOffset(double elapsedRealSeconds) {
        if (elapsedRealSeconds < 0.0) elapsedRealSeconds = 0.0;
        long halfSecBucket = (long) Math.floor(elapsedRealSeconds / MASTER_JITTER_PERIOD_SECONDS);
        double phaseInBucket = (elapsedRealSeconds - halfSecBucket * MASTER_JITTER_PERIOD_SECONDS)
                / MASTER_JITTER_PERIOD_SECONDS;

        // Deterministic hash per 0.5s bucket so every 0.5s boundary produces a distinct jump
        long h = (halfSecBucket * 0x9E3779B97F4A7C15L) ^ 0xBF58476D1CE4E5B9L;
        h ^= (h >>> 27);
        int hx = (int) (h & 0xFF);
        int hy = (int) ((h >>> 8) & 0xFF);

        // Non-zero step offset that changes every 0.5 seconds
        float stepDx = ((hx % 2 == 0) ? 1f : -1f) * (0.55f + (hx / 255f) * 1.05f);
        float stepDy = ((hy % 2 == 0) ? 1f : -1f) * (0.30f + (hy / 255f) * 0.75f);

        // Sharp high-frequency burst during the first 30% (150ms) of each 0.5s period
        if (phaseInBucket < 0.30) {
            long subTick = (long) Math.floor(elapsedRealSeconds * 60.0);
            float oscX = ((subTick % 2L == 0L) ? 1f : -1f) * 1.20f;
            float oscY = (((subTick / 2L) % 2L == 0L) ? 1f : -1f) * 0.80f;
            return new float[]{stepDx + oscX, stepDy + oscY};
        }
        return new float[]{stepDx, stepDy};
    }

    /**
     * Requirement E: Returns true if the player's flagship (or OTC flagship) is an Alpha Core-equipped ship.
     */
    public static boolean isFlagshipAlphaCoreEquipped(
            CombatEngineAPI engine,
            FleetMemberAPI flagshipMember,
            BattleGroupState playerGroup) {
        if (flagshipMember != null) {
            if (DivisionOtcCommandManager.isAlphaCoreControlledMember(flagshipMember)) {
                return true;
            }
            PersonAPI cap = flagshipMember.getCaptain();
            if (cap != null && cap.getPortraitSprite() != null
                    && cap.getPortraitSprite().toLowerCase(Locale.ROOT).contains("portrait_ai2")) {
                return true;
            }
            try {
                if (flagshipMember.getVariant() != null && flagshipMember.getVariant().getHullMods() != null) {
                    for (String hm : flagshipMember.getVariant().getHullMods()) {
                        if (DivisionOtcCommandManager.isConvergenceGradeHullMod(hm)) {
                            return true;
                        }
                    }
                    if (flagshipMember.getVariant().hasHullMod("automated")
                            && (flagshipMember.getCaptain() == null
                            || (!DivisionOtcCommandManager.isSubAlphaCoreId(flagshipMember.getCaptain().getAICoreId())
                            && (flagshipMember.getCaptain().isDefault() || DivisionOtcCommandManager.isAlphaCoreOfficer(flagshipMember.getCaptain()))))
                            && DivisionOtcCommandManager.hasAlphaCoreInPlayerFleet(engine)) {
                        return true;
                    }
                }
            } catch (Throwable ignored) {
            }
            return DivisionOtcCommandManager.isAlphaCoreOtcLockedInBattle(playerGroup);
        }
        if (engine != null && engine.getPlayerShip() != null
                && DivisionOtcCommandManager.isAlphaCoreControlledShip(engine.getPlayerShip())) {
            return true;
        }
        if (playerGroup != null && playerGroup.activeFleetFlagship != null
                && DivisionOtcCommandManager.isAlphaCoreControlledShip(playerGroup.activeFleetFlagship)) {
            return true;
        }
        if (playerGroup != null && playerGroup.otc != null) {
            if (DivisionOtcCommandManager.isAlphaCoreOfficer(playerGroup.otc.person)) {
                return true;
            }
            String pName = playerGroup.otc.commanderName != null
                    ? playerGroup.otc.commanderName.toLowerCase(Locale.ROOT)
                    : "";
            if (pName.contains("alpha") || pName.contains("cogitator") || pName.contains("omega")) {
                return true;
            }
        }
        return false;
    }

    static List<FleetMemberAPI> filterNonAllyMembers(List<FleetMemberAPI> members) {
        List<FleetMemberAPI> out = new ArrayList<>();
        if (members != null) {
            for (FleetMemberAPI m : members) {
                if (m != null && !m.isAlly()) {
                    out.add(m);
                }
            }
        }
        return out;
    }

    public static boolean isPreBattleDeployment(CombatEngineAPI engine, List<FleetMemberAPI> deployedMembers) {
        if (deployedMembers != null) {
            for (FleetMemberAPI m : deployedMembers) {
                if (m != null && !m.isAlly()) {
                    return false;
                }
            }
        }
        if (engine != null && engine.getShips() != null) {
            for (ShipAPI s : engine.getShips()) {
                if (s != null && s.getOwner() == 0 && !s.isAlly() && !s.isFighter() && !s.isStationModule() && s.isAlive() && !s.isHulk()) {
                    return false;
                }
            }
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    public boolean isOtcMemberSelectedOrDeployed(
            CombatEngineAPI engine,
            Object fdd,
            FleetMemberAPI otcMember,
            List<FleetMemberAPI> deployedMembers) {
        if (otcMember == null || otcMember.isAlly()) return false;
        String targetId = otcMember.getId();
        if (deployedMembers != null) {
            for (FleetMemberAPI dm : deployedMembers) {
                if (dm == null || dm.isAlly()) continue;
                if (dm == otcMember || (targetId != null && targetId.equals(dm.getId()))) {
                    return true;
                }
            }
        }
        if (engine != null && targetId != null) {
            ShipAPI live = DivisionOtcCommandManager.findLiveShipForMember(engine, targetId);
            if (live != null
                    && live.isAlive()
                    && !live.isHulk()
                    && !DivisionOtcCommandManager.isShipRetreatedFromBattle(engine, playerGroup, live)) {
                return true;
            }
        }
        if (fdd != null && fddGetSelectedHandle != null) {
            try {
                List<FleetMemberAPI> selected = (List<FleetMemberAPI>) fddGetSelectedHandle.invoke(fdd);
                if (selected != null) {
                    for (FleetMemberAPI sm : selected) {
                        if (sm == null || sm.isAlly()) continue;
                        if (sm == otcMember || (targetId != null && targetId.equals(sm.getId()))) {
                            return true;
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    FleetMemberAPI resolvePlayerFlagshipMember(
            Object fdd,
            boolean preBattle,
            List<FleetMemberAPI> deployedMembers,
            List<FleetMemberAPI> reserveMembers) {
        List<FleetMemberAPI> all = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();
        if (deployedMembers != null) {
            for (FleetMemberAPI m : deployedMembers) {
                if (m != null && !m.isAlly()) {
                    all.add(m);
                    if (m.getId() != null) seenIds.add(m.getId());
                }
            }
        }
        if (reserveMembers != null) {
            for (FleetMemberAPI m : reserveMembers) {
                if (m != null && !m.isAlly() && (m.getId() == null || seenIds.add(m.getId()))) {
                    all.add(m);
                }
            }
        }
        // Spec 01 C2-INV-06: On the frame "Deploy" is clicked, Starsector mutates reservesGrid.getMembers() in place
        // while FleetCommandPanel's captured deployedMembers snapshot may still be empty. Always merge live deployedGrid
        // members so an explicitly chosen OTC ship (e.g. Conquest) is never dropped from `all` on deploy transition!
        if (cachedDeployedGridForActiveFdd != null && gridGetMembersHandle != null) {
            try {
                List<FleetMemberAPI> liveDep =
                        (List<FleetMemberAPI>) gridGetMembersHandle.invoke(cachedDeployedGridForActiveFdd);
                if (liveDep != null) {
                    for (FleetMemberAPI m : liveDep) {
                        if (m != null && !m.isAlly() && (m.getId() == null || seenIds.add(m.getId()))) {
                            all.add(m);
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        if (!preBattle && playerGroup != null) {
            all.removeIf(m -> DivisionOtcCommandManager.isLostPlayerOtcMember(playerGroup, m));
            if (playerGroup.playerOtcReleasedByRetreat) {
                return playerGroup.activeFleetFlagship == null ? null : playerGroup.activeFleetFlagship.getFleetMember();
            }
        }
        if (preBattle) {
            List<FleetMemberAPI> selectedForDeploy = null;
            Object activeFdd = (fdd != null) ? fdd : lastFddInstance;
            if (activeFdd != null && fddGetSelectedHandle != null) {
                try {
                    List<FleetMemberAPI> rawSelected = (List<FleetMemberAPI>) fddGetSelectedHandle.invoke(activeFdd);
                    selectedForDeploy = filterNonAllyMembers(rawSelected);
                } catch (Throwable ignored) {
                }
            }
            if ((selectedForDeploy == null || selectedForDeploy.isEmpty())
                    && cachedDeployedGridForActiveFdd != null
                    && gridGetMembersHandle != null) {
                try {
                    List<FleetMemberAPI> liveDeployed =
                            (List<FleetMemberAPI>) gridGetMembersHandle.invoke(cachedDeployedGridForActiveFdd);
                    List<FleetMemberAPI> nonAllyDeployed = filterNonAllyMembers(liveDeployed);
                    if (!nonAllyDeployed.isEmpty()) {
                        selectedForDeploy = nonAllyDeployed;
                    }
                } catch (Throwable ignored) {
                }
            }
            FleetMemberAPI preOtc = DivisionOtcCommandManager.resolvePreBattlePlayerOtcMember(
                    playerGroup, all, selectedForDeploy);
            if (preOtc != null) {
                return preOtc;
            }
        }

        String preferredId = DivisionOtcCommandManager.getPreferredPlayerOtcMemberId(playerGroup);
        if (preferredId != null && !preferredId.isEmpty()) {
            for (FleetMemberAPI m : all) {
                if (m != null && preferredId.equals(m.getId())) return m;
            }
        }
        for (FleetMemberAPI m : all) {
            if (m != null && m.isFlagship()) return m;
        }
        List<PermanentDivisionSpec> divs = PermanentDivisionManager.getNonEmptyPermanentDivisions();
        if (!divs.isEmpty() && divs.get(0).flagshipMemberId != null) {
            String fid = divs.get(0).flagshipMemberId;
            for (FleetMemberAPI m : all) {
                if (m != null && fid.equals(m.getId())) return m;
            }
        }
        FleetMemberAPI best = null;
        float bestSurv = -1f;
        for (FleetMemberAPI m : all) {
            if (m != null) {
                float surv = ShipCapabilityProfile.computeFleetMemberSurvivabilityScore(m);
                if (surv > bestSurv) {
                    bestSurv = surv;
                    best = m;
                }
            }
        }
        return best;
    }

    private void mountFleetCommandSection(
            CombatEngineAPI engine,
            Object fdd,
            UIPanelAPI innerPanel,
            Object deployedGrid,
            Object reservesGrid,
            List<FleetMemberAPI> deployedMembers,
            List<FleetMemberAPI> reserveMembers) throws Throwable {
        if (innerPanel == null) return;

        if (activeFleetCommandPanel != null) {
            try {
                innerPanel.removeComponent(activeFleetCommandPanel);
            } catch (Throwable ignored) {
            }
            activeFleetCommandPanel = null;
        }
        if (activeOtcSelectorPanel != null) {
            try {
                innerPanel.removeComponent(activeOtcSelectorPanel);
            } catch (Throwable ignored) {
            }
            activeOtcSelectorPanel = null;
            otcSelectorWindowOpen = false;
            activeOtcSelectorPollHook = null;
        }
        if (activeFightingStylePanel != null) {
            try {
                innerPanel.removeComponent(activeFightingStylePanel);
            } catch (Throwable ignored) {
            }
            activeFightingStylePanel = null;
            fightingStyleWindowOpen = false;
            activeFightingStylePollHook = null;
        }

        PositionAPI resPos = ((UIComponentAPI) reservesGrid).getPosition();
        PositionAPI depPos = (deployedGrid instanceof UIComponentAPI)
                ? ((UIComponentAPI) deployedGrid).getPosition()
                : null;

        PositionAPI innerPos = innerPanel.getPosition();
        float panelW = (resPos != null && resPos.getWidth() > 100f)
                ? resPos.getWidth()
                : (innerPos != null ? innerPos.getWidth() - 22f : 824f);
        float panelH = (depPos != null && depPos.getHeight() > 60f)
                ? depPos.getHeight()
                : 174f;
        float leftOff = (resPos != null && innerPos != null)
                ? Math.max(0f, resPos.getX() - innerPos.getX())
                : 10f;
        float topOff = (depPos != null && innerPos != null)
                ? Math.max(0f, (innerPos.getY() + innerPos.getHeight()) - (depPos.getY() + depPos.getHeight()))
                : 10f;

        CustomPanelAPI fcPanel = createFleetCommandPanel(
                engine,
                fdd,
                innerPanel,
                reservesGrid,
                panelW,
                panelH,
                deployedMembers,
                reserveMembers);
        activeFleetCommandPanel = fcPanel;
        savedFleetCmdLeftOff = leftOff;
        savedFleetCmdTopOff = topOff;
        fleetCommandHiddenByModal = false;
        PositionAPI fcPos = innerPanel.addComponent(fcPanel);
        if (fcPos != null) {
            fcPos.setSize(panelW, panelH).inTL(leftOff, topOff);
        }
    }

    private void updateCompactWingModeFlag(Object activeFdd) {
        if (activeFdd == null) return;
        try {
            float screenW = Global.getSettings().getScreenWidth();
            float fddW = 960f;
            if (activeFdd instanceof UIComponentAPI && ((UIComponentAPI) activeFdd).getPosition() != null) {
                float w = ((UIComponentAPI) activeFdd).getPosition().getWidth();
                if (w > 200f) fddW = w;
            }
            compactWingModeActive = DeploymentBriefingWings.isCompactSingleWingMode(screenW, fddW);
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private void syncBriefingWingsOnModalTick(
            CombatEngineAPI engine,
            UIPanelAPI widgetPanel,
            Object activeFdd) {
        try {
            List<FleetMemberAPI> deployedMembers = new ArrayList<>();
            if (cachedDeployedGridForActiveFdd != null && gridGetMembersHandle != null) {
                List<FleetMemberAPI> raw = (List<FleetMemberAPI>) gridGetMembersHandle.invoke(cachedDeployedGridForActiveFdd);
                deployedMembers = filterNonAllyMembers(raw);
            }
            List<FleetMemberAPI> reserveMembers = new ArrayList<>();
            if (cachedReservesGridForActiveFdd != null && gridGetMembersHandle != null) {
                List<FleetMemberAPI> rawR = (List<FleetMemberAPI>) gridGetMembersHandle.invoke(cachedReservesGridForActiveFdd);
                if (rawR != null) reserveMembers = rawR;
            }
            List<PermanentDivisionSpec> nonEmptyDivs = PermanentDivisionManager.getNonEmptyPermanentDivisions();
            syncBriefingWings(engine, widgetPanel, activeFdd, deployedMembers, reserveMembers, nonEmptyDivs);
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("unchecked")
    private void syncBriefingWings(
            CombatEngineAPI engine,
            UIPanelAPI widgetPanel,
            Object activeFdd,
            List<FleetMemberAPI> deployedMembers,
            List<FleetMemberAPI> reserveMembers,
            List<PermanentDivisionSpec> nonEmptyDivisions) {
        if (widgetPanel == null || !(activeFdd instanceof UIComponentAPI)) return;
        PositionAPI fddPos = ((UIComponentAPI) activeFdd).getPosition();
        if (fddPos == null || fddPos.getWidth() < 200f || fddPos.getHeight() < 120f) return;

        float screenW = Global.getSettings().getScreenWidth();
        float screenH = Global.getSettings().getScreenHeight();
        boolean modalBlocking = (otcSelectorWindowOpen || fightingStyleWindowOpen);
        int effCompactSide = modalBlocking ? 0 : compactOpenWingSide;
        boolean effWideLeft = !modalBlocking && wideLeftWingOpen;
        boolean effWideRight = !modalBlocking && wideRightWingOpen;
        DeploymentBriefingWings.WingLayout layout = DeploymentBriefingWings.computeWingLayout(
                screenW, screenH,
                fddPos.getX(), fddPos.getY(), fddPos.getWidth(), fddPos.getHeight(),
                effWideLeft, effWideRight, effCompactSide);
        compactWingModeActive = !layout.dualMode;

        if (activeWingsParent != null && activeWingsParent != widgetPanel) {
            clearBriefingWings();
        }
        activeWingsParent = widgetPanel;

        // Collect currently ticked/selected reserve ships from activeFdd
        List<FleetMemberAPI> selectedMembers = new ArrayList<>();
        try {
            if (fddGetSelectedHandle != null) {
                List<FleetMemberAPI> sel = (List<FleetMemberAPI>) fddGetSelectedHandle.invoke(activeFdd);
                if (sel != null) {
                    for (FleetMemberAPI m : sel) {
                        if (m != null && !m.isAlly()) selectedMembers.add(m);
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        // Build lightweight signatures so wings ONLY rebuild when selection, doctrine, or layout actually changes
        String leftSig = buildLeftWingSignature(layout, deployedMembers, selectedMembers, nonEmptyDivisions);
        if (!layout.showLeft) {
            if (activeLeftWingPanel != null) {
                try {
                    widgetPanel.removeComponent(activeLeftWingPanel);
                } catch (Throwable ignored) {
                }
                activeLeftWingPanel = null;
            }
            lastLeftWingSig = "";
        } else if (activeLeftWingPanel == null || !leftSig.equals(lastLeftWingSig)) {
            if (activeLeftWingPanel != null) {
                try {
                    widgetPanel.removeComponent(activeLeftWingPanel);
                } catch (Throwable ignored) {
                }
                activeLeftWingPanel = null;
            }
            DeploymentBriefingWings.PlayerWingModel pModel = DeploymentBriefingWings.buildPlayerWingModel(
                    engine, playerGroup, deployedMembers, selectedMembers, nonEmptyDivisions);
            CustomPanelAPI leftPanel = DeploymentBriefingWings.createPlayerWingPanel(
                    pModel,
                    layout.wingWidth,
                    layout.maxWingHeight,
                    true,
                    new Runnable() {
                        @Override
                        public void run() {
                            closeBriefingWing(-1);
                        }
                    });
            activeLeftWingPanel = leftPanel;
            PositionAPI lp = widgetPanel.addComponent(leftPanel);
            if (lp != null) {
                lp.inTL(layout.leftX, layout.topOffset);
            }
            lastLeftWingSig = leftSig;
        }

        // Always ensure the battle's opening Enemy Intel assessment is latched before visibility checks
        // so toggling the wing open later mid-battle displays the fixed deployment-time assessment.
        DeploymentBriefingWings.EnemyWingModel latchedEnemyModel = resolveOrLatchEnemyWingModel(
                engine, deployedMembers, reserveMembers);
        String rightSig = buildRightWingSignature(layout, latchedEnemyModel);
        if (!layout.showRight) {
            if (activeRightWingPanel != null) {
                try {
                    widgetPanel.removeComponent(activeRightWingPanel);
                } catch (Throwable ignored) {
                }
                activeRightWingPanel = null;
            }
            lastRightWingSig = "";
        } else if (activeRightWingPanel == null || !rightSig.equals(lastRightWingSig)) {
            if (activeRightWingPanel != null) {
                try {
                    widgetPanel.removeComponent(activeRightWingPanel);
                } catch (Throwable ignored) {
                }
                activeRightWingPanel = null;
            }
            CustomPanelAPI rightPanel = DeploymentBriefingWings.createEnemyWingPanel(
                    latchedEnemyModel,
                    layout.wingWidth,
                    layout.maxWingHeight,
                    true,
                    new Runnable() {
                        @Override
                        public void run() {
                            closeBriefingWing(1);
                        }
                    });
            activeRightWingPanel = rightPanel;
            PositionAPI rp = widgetPanel.addComponent(rightPanel);
            if (rp != null) {
                rp.inTL(layout.rightX, layout.topOffset);
            }
            lastRightWingSig = rightSig;
        }
    }

    /**
     * Captures the Enemy Intel assessment once at initial deployment and returns the exact frozen model
     * for the remainder of the battle (resetting only when a new {@link CombatEngineAPI} or enemy
     * {@link BattleGroupState} begins).
     */
    public DeploymentBriefingWings.EnemyWingModel resolveOrLatchEnemyWingModel(
            CombatEngineAPI engine,
            List<FleetMemberAPI> deployedMembers,
            List<FleetMemberAPI> reserveMembers) {
        if (engine != latchedEnemyWingEngine || enemyGroup != latchedEnemyWingGroup) {
            latchedEnemyWingModel = null;
            latchedEnemyWingFinalized = false;
            latchedEnemyWingEngine = engine;
            latchedEnemyWingGroup = enemyGroup;
        }
        if (latchedEnemyWingFinalized && latchedEnemyWingModel != null) {
            return latchedEnemyWingModel;
        }
        float elapsed = 0f;
        try {
            if (engine != null) elapsed = engine.getTotalElapsedTime(false);
        } catch (Throwable ignored) {
        }
        boolean combatStarted = elapsed > 0.05f;
        if (latchedEnemyWingModel != null && combatStarted) {
            latchedEnemyWingFinalized = true;
            return latchedEnemyWingModel;
        }
        List<FleetMemberAPI> playerRefRoster = new ArrayList<>();
        if (deployedMembers != null) playerRefRoster.addAll(deployedMembers);
        if (reserveMembers != null) playerRefRoster.addAll(filterNonAllyMembers(reserveMembers));
        if (playerRefRoster.isEmpty() && engine != null) {
            try {
                playerRefRoster.addAll(DeploymentBriefingWings.collectFullSideRoster(engine.getFleetManager(0), true));
            } catch (Throwable ignored) {
            }
        }
        DeploymentBriefingWings.EnemyWingModel candidate = DeploymentBriefingWings.buildEnemyWingModel(
                engine, enemyGroup, null, playerRefRoster);
        if (latchedEnemyWingModel == null
                || candidate.totalEnemyShips > 0
                || DeploymentBriefingWings.isDwellerModel(candidate)) {
            latchedEnemyWingModel = candidate;
        }
        if (latchedEnemyWingModel != null
                && (latchedEnemyWingModel.totalEnemyShips > 0
                        || DeploymentBriefingWings.isDwellerModel(latchedEnemyWingModel)
                        || combatStarted)) {
            latchedEnemyWingFinalized = true;
        }
        return latchedEnemyWingModel;
    }

    private String buildLeftWingSignature(
            DeploymentBriefingWings.WingLayout layout,
            List<FleetMemberAPI> deployedMembers,
            List<FleetMemberAPI> selectedMembers,
            List<PermanentDivisionSpec> nonEmptyDivisions) {
        StringBuilder sb = new StringBuilder(256);
        if (playerGroup != null) sb.append("orders:").append(playerGroup.deploymentOrders.revision).append('|');
        sb.append(layout.dualMode ? 'D' : 'C')
                .append('|').append(Math.round(layout.wingWidth))
                .append('x').append(Math.round(layout.maxWingHeight))
                .append('@').append(Math.round(layout.leftX))
                .append(',').append(Math.round(layout.topOffset));
        PermanentDivisionManager.FleetDoctrineConfig doc = PermanentDivisionManager.getFleetDoctrine();
        if (playerGroup != null) {
            sb.append('|').append(playerGroup.authority)
                    .append('|').append(playerGroup.operationalAnchor)
                    .append('|').append(playerGroup.objectiveCapturePolicy)
                .append('|').append(playerGroup.decisiveArm)
                    .append('|').append(playerGroup.engagementDiscipline)
                    .append('|').append(playerGroup.fleetWideFormation)
                    .append('|').append(playerGroup.useConvergence ? '1' : '0');
        } else if (doc != null) {
            sb.append('|').append(doc.getOtcAuthority())
                    .append('|').append(doc.getOperationalAnchor())
                    .append('|').append(doc.getObjectiveCapturePolicy())
                .append('|').append(doc.getDecisiveArm())
                    .append('|').append(doc.getEngagementDiscipline())
                    .append('|').append(doc.getFleetWideFormation());
        }
        sb.append("|D:");
        if (deployedMembers != null) {
            for (FleetMemberAPI m : deployedMembers) {
                if (m != null && m.getId() != null) sb.append(m.getId()).append(',');
            }
        }
        sb.append("|S:");
        if (selectedMembers != null) {
            for (FleetMemberAPI m : selectedMembers) {
                if (m != null && m.getId() != null) sb.append(m.getId()).append(',');
            }
        }
        sb.append("|V:");
        if (nonEmptyDivisions != null) {
            for (PermanentDivisionSpec spec : nonEmptyDivisions) {
                if (spec == null) continue;
                sb.append(spec.id).append(':').append(spec.name).append(':')
                        .append(spec.customMainMission).append(':')
                        .append(spec.customStrikeCraftMainMission).append(':')
                        .append(spec.customVoidstrikeTargetingBias).append(';');
            }
        }
        return sb.toString();
    }

    private String buildRightWingSignature(
            DeploymentBriefingWings.WingLayout layout,
            DeploymentBriefingWings.EnemyWingModel latchedModel) {
        StringBuilder sb = new StringBuilder(64);
        sb.append(layout.dualMode ? 'D' : 'C')
                .append('|').append(Math.round(layout.wingWidth))
                .append('x').append(Math.round(layout.maxWingHeight))
                .append('@').append(Math.round(layout.rightX))
                .append(',').append(Math.round(layout.topOffset))
                .append("|M:").append(System.identityHashCode(latchedModel));
        return sb.toString();
    }


    private CustomPanelAPI createFleetCommandPanel(
            final CombatEngineAPI engine,
            final Object fdd,
            final UIPanelAPI innerPanel,
            final Object reservesGrid,
            final float width,
            final float height,
            final List<FleetMemberAPI> deployedMembers,
            final List<FleetMemberAPI> reserveMembers) {
        return FleetCommandPanel.createPanel(
                this,
                engine,
                fdd,
                innerPanel,
                reservesGrid,
                width,
                height,
                deployedMembers,
                reserveMembers);
    }

    BattleGroupState getEnemyGroup() {
        return enemyGroup;
    }

    DynamicBattleMusicController getMusicController() {
        return musicController;
    }

    void runActiveOtcSelectorPollHook() {
        if (activeOtcSelectorPollHook != null) {
            activeOtcSelectorPollHook.run();
        }
        if (activeFightingStylePollHook != null) {
            activeFightingStylePollHook.run();
        }
    }

    private float savedReservesLeftOff = 10f;
    private float savedReservesTopOff = 204f;
    private float savedReservesHeight = 406f;
    private float savedFleetCmdLeftOff = 10f;
    private float savedFleetCmdTopOff = 10f;
    private boolean fleetCommandHiddenByModal = false;

    private PermanentDivisionManager.DivisionFormation resolveBattleRowFormation(
            PermanentDivisionManager.PermanentDivisionSpec divSpec,
            PermanentDivisionManager.FleetDoctrineConfig docCfg) {
        if (divSpec == null) return null;
        if (playerGroup != null && playerGroup.deploymentOrders.formation(divSpec.id) != null)
            return playerGroup.deploymentOrders.formation(divSpec.id);
        if (playerGroup != null && playerGroup.battleDivisionFormationsHarmonized) {
            PermanentDivisionManager.DivisionFormation overrideFm =
                    playerGroup.battleDivisionFormationOverrides.get(divSpec.id);
            if (overrideFm != null) {
                return overrideFm;
            }
            if (docCfg != null) {
                PermanentDivisionManager.DoctrineDivisionType dt =
                        PermanentDivisionManager.DoctrineDivisionType.forArchetype(divSpec.archetype);
                return docCfg.getFormation(dt);
            }
        }
        return PermanentDivisionManager.resolveEffectiveFormation(divSpec, docCfg);
    }

    private void restoreReservesGridVisibility(Object reservesGrid) {
        if (reservesGrid instanceof UIComponentAPI) {
            PositionAPI resPos = ((UIComponentAPI) reservesGrid).getPosition();
            if (resPos != null) {
                resPos.inTL(savedReservesLeftOff, savedReservesTopOff);
            }
            if (compSetOpacityHandle != null) {
                try {
                    compSetOpacityHandle.invoke(reservesGrid, 1f);
                } catch (Throwable ignored) {
                }
            }
        }
        if (fleetCommandHiddenByModal && activeFleetCommandPanel != null && activeFleetCommandPanel.getPosition() != null) {
            activeFleetCommandPanel.getPosition().inTL(savedFleetCmdLeftOff, savedFleetCmdTopOff);
        }
        fleetCommandHiddenByModal = false;
    }

    public void closeOtcSelectorWindow(UIPanelAPI innerPanel, Object reservesGrid) {
        if (activeOtcSelectorPanel != null && innerPanel != null) {
            try {
                innerPanel.removeComponent(activeOtcSelectorPanel);
            } catch (Throwable ignored) {
            }
        }
        activeOtcSelectorPanel = null;
        standaloneEmergencyModalParent = null;
        otcSelectorWindowOpen = false;
        activeOtcSelectorPollHook = null;
        if (!fightingStyleWindowOpen) {
            restoreReservesGridVisibility(reservesGrid);
        }
    }

    public void closeFightingStyleWindow(UIPanelAPI innerPanel, Object reservesGrid) {
        if (activeFightingStylePanel != null && innerPanel != null) {
            try {
                innerPanel.removeComponent(activeFightingStylePanel);
            } catch (Throwable ignored) {
            }
        }
        activeFightingStylePanel = null;
        fightingStyleWindowOpen = false;
        activeFightingStylePollHook = null;
        if (!otcSelectorWindowOpen) {
            restoreReservesGridVisibility(reservesGrid);
        }
    }

    void openFightingStyleWindow(
            final UIPanelAPI innerPanel,
            final Object reservesGrid,
            final float fallbackWidth,
            final boolean preBattle,
            final Runnable onStyleChangedCallback) {
        if (preBattle) openDeploymentEditor(innerPanel, reservesGrid, fallbackWidth, onStyleChangedCallback, null);
    }

    void openDeploymentEditor(UIPanelAPI innerPanel, Object reservesGrid, float fallbackWidth,
            Runnable onStyleChangedCallback, DeploymentOrdersDialog ordersDialog) {
        if (innerPanel == null) return;
        boolean wasModalAlreadyHidingReserves = otcSelectorWindowOpen || fightingStyleWindowOpen;
        if (activeOtcSelectorPanel != null) {
            try {
                innerPanel.removeComponent(activeOtcSelectorPanel);
            } catch (Throwable ignored) {
            }
            activeOtcSelectorPanel = null;
            otcSelectorWindowOpen = false;
            activeOtcSelectorPollHook = null;
        }
        if (activeFightingStylePanel != null) {
            try {
                innerPanel.removeComponent(activeFightingStylePanel);
            } catch (Throwable ignored) {
            }
            activeFightingStylePanel = null;
            fightingStyleWindowOpen = false;
            activeFightingStylePollHook = null;
        }

        PositionAPI innerPos = innerPanel.getPosition();
        PositionAPI resPos = (reservesGrid instanceof UIComponentAPI)
                ? ((UIComponentAPI) reservesGrid).getPosition()
                : null;
        float winW = (resPos != null && resPos.getWidth() > 100f) ? resPos.getWidth() : fallbackWidth;
        if (!wasModalAlreadyHidingReserves) {
            float leftOff = (resPos != null && innerPos != null && resPos.getX() > -1000f && resPos.getX() < 5000f)
                    ? Math.max(0f, resPos.getX() - innerPos.getX())
                    : 10f;
            float topOff = (resPos != null && innerPos != null && resPos.getY() > -1000f && resPos.getY() < 5000f)
                    ? Math.max(0f, (innerPos.getY() + innerPos.getHeight()) - (resPos.getY() + resPos.getHeight()))
                    : 204f;
            savedReservesLeftOff = leftOff;
            savedReservesTopOff = topOff;
            savedReservesHeight = (resPos != null && resPos.getHeight() > 100f) ? resPos.getHeight() : 406f;
        }
        float winH = savedReservesHeight;
        float modalTopOff = savedReservesTopOff;
        // At 720p / 768p (4-5 reserve rows -> 232-290px height), expand the modal upward over FleetCommandPanel so
        // 256px Conduct of Battle pennants and axis controls have ~436-494px of vertical breathing room!
        if (winH < 360f && activeFleetCommandPanel != null && activeFleetCommandPanel.getPosition() != null) {
            float combinedBottom = savedReservesTopOff + winH;
            modalTopOff = savedFleetCmdTopOff;
            winH = Math.max(winH, combinedBottom - modalTopOff);
            activeFleetCommandPanel.getPosition().inTL(10000f, 10000f);
            fleetCommandHiddenByModal = true;
        }
        if (resPos != null) {
            resPos.inTL(10000f, 10000f);
        }
        if (reservesGrid != null && compSetOpacityHandle != null) {
            try {
                compSetOpacityHandle.invoke(reservesGrid, 0f);
            } catch (Throwable ignored) {
            }
        }
        CustomPanelAPI winPanel = ordersDialog != null
                ? ordersDialog.create(this, innerPanel, reservesGrid, winW, winH)
                : FightingStyleModalDialog.createWindowPanel(this, innerPanel, reservesGrid, winW, winH, onStyleChangedCallback);
        activeFightingStylePanel = winPanel;
        fightingStyleWindowOpen = true;
        PositionAPI wp = innerPanel.addComponent(winPanel);
        if (wp != null) {
            wp.setSize(winW, winH).inTL(savedReservesLeftOff, modalTopOff);
        }
    }

    /**
     * Feature C: Opens the OTC Selection Screen directly onto the given combat UI panel (e.g. widgetPanel)
     * and pauses the game when the player side's OTC ship is destroyed during battle.
     */
    public boolean openStandaloneEmergencyOtcSelectorWindow(
            final CombatEngineAPI engine,
            final UIPanelAPI parentPanel) {
        if (parentPanel == null) return false;
        if (engine != null) {
            try {
                engine.setPaused(true);
            } catch (Throwable ignored) {
            }
        }
        List<FleetMemberAPI> deployedMembers = new ArrayList<>();
        List<FleetMemberAPI> reserveMembers = new ArrayList<>();
        try {
            if (engine != null && engine.getFleetManager(0) != null) {
                if (engine.getFleetManager(0).getDeployedCopy() != null) {
                    for (FleetMemberAPI m : engine.getFleetManager(0).getDeployedCopy()) {
                        if (m != null && !m.isAlly()) deployedMembers.add(m);
                    }
                }
                if (engine.getFleetManager(0).getReservesCopy() != null) {
                    for (FleetMemberAPI m : engine.getFleetManager(0).getReservesCopy()) {
                        if (m != null && !m.isAlly()) reserveMembers.add(m);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        List<DivisionOtcCommandManager.OtcCandidate> candidates =
                DivisionOtcCommandManager.collectPlayerOtcCandidates(engine, playerGroup, deployedMembers, reserveMembers);
        if (candidates.isEmpty()) {
            return false;
        }
        closeOtcSelectorWindow(parentPanel, null);
        float screenW = Global.getSettings().getScreenWidth();
        float screenH = Global.getSettings().getScreenHeight();
        float winW = Math.max(640f, Math.min(920f, screenW - 140f));
        float winH = Math.max(360f, Math.min(500f, screenH - 140f));
        float leftOff = Math.max(20f, (screenW - winW) * 0.5f);
        float topOff = Math.max(20f, (screenH - winH) * 0.5f);

        final FleetMemberAPI[] currentFlagshipRef = new FleetMemberAPI[]{
                resolvePlayerFlagshipMember(null, false, deployedMembers, reserveMembers)
        };
        CustomPanelAPI winPanel = createOtcSelectorWindowPanel(
                engine,
                parentPanel,
                null,
                winW,
                winH,
                deployedMembers,
                reserveMembers,
                currentFlagshipRef,
                false,
                null);
        activeOtcSelectorPanel = winPanel;
        standaloneEmergencyModalParent = parentPanel;
        otcSelectorWindowOpen = true;
        PositionAPI wp = parentPanel.addComponent(winPanel);
        if (wp != null) {
            wp.setSize(winW, winH).inTL(leftOff, topOff);
        }
        return true;
    }

    void openOtcSelectorWindow(
            final CombatEngineAPI engine,
            final UIPanelAPI innerPanel,
            final Object reservesGrid,
            final float fallbackWidth,
            final List<FleetMemberAPI> deployedMembers,
            final List<FleetMemberAPI> reserveMembers,
            final FleetMemberAPI[] currentFlagshipRef,
            final boolean preBattle,
            final Runnable onOtcChangedCallback) {
        if (innerPanel == null) return;
        boolean wasModalAlreadyHidingReserves = otcSelectorWindowOpen || fightingStyleWindowOpen;
        if (activeFightingStylePanel != null) {
            try {
                innerPanel.removeComponent(activeFightingStylePanel);
            } catch (Throwable ignored) {
            }
            activeFightingStylePanel = null;
            fightingStyleWindowOpen = false;
            activeFightingStylePollHook = null;
        }
        if (activeOtcSelectorPanel != null) {
            try {
                innerPanel.removeComponent(activeOtcSelectorPanel);
            } catch (Throwable ignored) {
            }
            activeOtcSelectorPanel = null;
            otcSelectorWindowOpen = false;
            activeOtcSelectorPollHook = null;
        }

        PositionAPI innerPos = innerPanel.getPosition();
        PositionAPI resPos = (reservesGrid instanceof UIComponentAPI)
                ? ((UIComponentAPI) reservesGrid).getPosition()
                : null;
        float winW = (resPos != null && resPos.getWidth() > 100f) ? resPos.getWidth() : fallbackWidth;
        if (!wasModalAlreadyHidingReserves) {
            float leftOff = (resPos != null && innerPos != null && resPos.getX() > -1000f && resPos.getX() < 5000f)
                    ? Math.max(0f, resPos.getX() - innerPos.getX())
                    : 10f;
            float topOff = (resPos != null && innerPos != null && resPos.getY() > -1000f && resPos.getY() < 5000f)
                    ? Math.max(0f, (innerPos.getY() + innerPos.getHeight()) - (resPos.getY() + resPos.getHeight()))
                    : 204f;
            savedReservesLeftOff = leftOff;
            savedReservesTopOff = topOff;
            savedReservesHeight = (resPos != null && resPos.getHeight() > 100f) ? resPos.getHeight() : 406f;
        }
        float leftOff = savedReservesLeftOff;
        float topOff = savedReservesTopOff;
        float winH = savedReservesHeight;
        if (winH < 360f && activeFleetCommandPanel != null && activeFleetCommandPanel.getPosition() != null) {
            float combinedBottom = savedReservesTopOff + winH;
            topOff = savedFleetCmdTopOff;
            winH = Math.max(winH, combinedBottom - topOff);
            activeFleetCommandPanel.getPosition().inTL(10000f, 10000f);
            fleetCommandHiddenByModal = true;
        }

        if (resPos != null) {
            resPos.inTL(10000f, 10000f);
        }
        if (reservesGrid != null && compSetOpacityHandle != null) {
            try {
                compSetOpacityHandle.invoke(reservesGrid, 0f);
            } catch (Throwable ignored) {
            }
        }

        CustomPanelAPI winPanel = createOtcSelectorWindowPanel(
                engine,
                innerPanel,
                reservesGrid,
                winW,
                winH,
                deployedMembers,
                reserveMembers,
                currentFlagshipRef,
                preBattle,
                onOtcChangedCallback);
        activeOtcSelectorPanel = winPanel;
        otcSelectorWindowOpen = true;
        PositionAPI wp = innerPanel.addComponent(winPanel);
        if (wp != null) {
            wp.setSize(winW, winH).inTL(leftOff, topOff);
        }
    }


    BattleGroupState getPlayerGroup() {
        return playerGroup;
    }

    void setActiveOtcSelectorPollHook(Runnable hook) {
        this.activeOtcSelectorPollHook = hook;
    }

    void setActiveFightingStylePollHook(Runnable hook) {
        this.activeFightingStylePollHook = hook;
    }

    private CustomPanelAPI createOtcSelectorWindowPanel(
            final CombatEngineAPI engine,
            final UIPanelAPI innerPanel,
            final Object reservesGrid,
            final float width,
            final float height,
            final List<FleetMemberAPI> deployedMembers,
            final List<FleetMemberAPI> reserveMembers,
            final FleetMemberAPI[] currentFlagshipRef,
            final boolean preBattle,
            final Runnable onOtcChangedCallback) {
        return OtcSelectionModalDialog.createWindowPanel(
                this,
                engine,
                innerPanel,
                reservesGrid,
                width,
                height,
                deployedMembers,
                reserveMembers,
                currentFlagshipRef,
                preBattle,
                onOtcChangedCallback);
    }

    /**
     * Cycles Fleet-Wide Formation strictly on the battle-local {@code playerGroup} (never overwriting
     * Campaign {@link PermanentDivisionManager#getFleetDoctrine()} or permanent division specs).
     */
    public static void selectFleetFormation(BattleGroupState playerGroup, int direction) {
        PermanentDivisionManager.FleetWideFormation[] values = PermanentDivisionManager.FleetWideFormation.values();
        if (playerGroup != null) {
            playerGroup.ensureCampaignDoctrineInherited();
        }
        PermanentDivisionManager.FleetDoctrineConfig doc = PermanentDivisionManager.getFleetDoctrine();
        PermanentDivisionManager.FleetWideFormation currentFm = (playerGroup != null && playerGroup.fleetWideFormation != null)
                ? playerGroup.fleetWideFormation
                : (doc != null && doc.getFleetWideFormation() != null
                ? doc.getFleetWideFormation()
                : PermanentDivisionManager.FleetWideFormation.DOCTRINAL_AUTO);
        int current = currentFm.ordinal();
        int step = direction < 0 ? -1 : 1;
        PermanentDivisionManager.FleetWideFormation next = values[(current + step + values.length) % values.length];
        if (playerGroup != null) {
            playerGroup.fleetWideFormation = next;
            playerGroup.activeFleetWideFormation = next;
            playerGroup.deployInFleetFormation = (next != PermanentDivisionManager.FleetWideFormation.NONE);
            harmonizeBattleDivisionsToFleetFormation(playerGroup, next);
        }
        playDeploymentButtonSound();
    }

    /**
     * Cycles OTC Command Style strictly on the battle-local {@code playerGroup} (never overwriting Campaign values).
     */
    public static void selectOtcAuthority(BattleGroupState playerGroup, int direction) {
        PermanentDivisionManager.OtcAuthority[] values = PermanentDivisionManager.OtcAuthority.values();
        if (playerGroup != null) {
            playerGroup.ensureCampaignDoctrineInherited();
        }
        PermanentDivisionManager.FleetDoctrineConfig doc = PermanentDivisionManager.getFleetDoctrine();
        PermanentDivisionManager.OtcAuthority currentAuth = (playerGroup != null && playerGroup.authority != null)
                ? playerGroup.authority
                : (doc != null && doc.getOtcAuthority() != null
                ? doc.getOtcAuthority()
                : PermanentDivisionManager.OtcAuthority.COMMAND_BY_DIRECTION);
        int current = currentAuth.ordinal();
        int step = direction < 0 ? -1 : 1;
        PermanentDivisionManager.OtcAuthority next = values[(current + step + values.length) % values.length];
        setOtcAuthority(playerGroup, next);
    }

    public static void setOtcAuthority(BattleGroupState playerGroup, PermanentDivisionManager.OtcAuthority next) {
        if (next == null) return;
        if (playerGroup != null) {
            playerGroup.ensureCampaignDoctrineInherited();
            playerGroup.authority = next;
        }
        playDeploymentButtonSound();
    }

    /**
     * Cycles Operational Fighting Style strictly on {@code playerGroup} (preserving a 4th "Custom" slot in the
     * cycle whenever the player inherited or configured a custom 4-axis combination).
     */
    public static void selectFightingStyle(BattleGroupState playerGroup, int direction) {
        if (playerGroup == null) return;
        playerGroup.ensureCampaignDoctrineInherited();
        PermanentDivisionManager.OperationalTemplate[] tpls = PermanentDivisionManager.OperationalTemplate.values();
        PermanentDivisionManager.OperationalTemplate curTpl = playerGroup.resolveMatchingOperationalTemplate();
        if (curTpl == null) {
            playerGroup.recordCustomFightingStyleIfNonPreset();
        }
        int totalSlots = playerGroup.hasCustomFightingStyleSnapshot ? (tpls.length + 1) : tpls.length;
        int curSlot = (curTpl != null) ? curTpl.ordinal() : tpls.length;
        int step = direction < 0 ? -1 : 1;
        int nextSlot = (curSlot + step + totalSlots) % totalSlots;
        if (nextSlot < tpls.length) {
            playerGroup.applyOperationalTemplateForBattle(tpls[nextSlot]);
        } else {
            playerGroup.restoreCustomFightingStyleSnapshot();
        }
        playDeploymentButtonSound();
    }

    public static void applyFightingStyleTemplate(
            BattleGroupState playerGroup,
            PermanentDivisionManager.OperationalTemplate tpl) {
        if (playerGroup == null || tpl == null) return;
        playerGroup.ensureCampaignDoctrineInherited();
        playerGroup.applyOperationalTemplateForBattle(tpl);
        playDeploymentButtonSound();
    }

    public static void cycleBattleMultiDivisionSetpiece(BattleGroupState playerGroup, int direction) {
        if (playerGroup == null) return;
        playerGroup.ensureCampaignDoctrineInherited();
        PermanentDivisionManager.MultiDivisionSetpiece[] vals = PermanentDivisionManager.MultiDivisionSetpiece.values();
        PermanentDivisionManager.MultiDivisionSetpiece cur = (playerGroup.multiDivisionSetpieceDoctrine != null)
                ? playerGroup.multiDivisionSetpieceDoctrine
                : PermanentDivisionManager.MultiDivisionSetpiece.AUTO_DOCTRINAL;
        int step = direction < 0 ? -1 : 1;
        playerGroup.multiDivisionSetpieceDoctrine = vals[(cur.ordinal() + step + vals.length) % vals.length];
        playDeploymentButtonSound();
    }

    public static void resetBattleDoctrineToCampaign(BattleGroupState playerGroup) {
        if (playerGroup == null) return;
        PermanentDivisionManager.FleetDoctrineConfig doc = PermanentDivisionManager.getFleetDoctrine();
        playerGroup.inheritFromFleetDoctrine(doc);
        if (doc != null) {
            Map<String, PermanentDivisionManager.PermanentDivisionSpec> specById = new LinkedHashMap<>();
            for (PermanentDivisionManager.PermanentDivisionSpec s : PermanentDivisionManager.getNonEmptyPermanentDivisions()) {
                if (s != null && s.id != null) specById.put(s.id, s);
            }
            for (DivisionState d : playerGroup.divisions) {
                if (d == null) continue;
                PermanentDivisionManager.PermanentDivisionSpec spec = (d.id != null) ? specById.get(d.id) : null;
                PermanentDivisionManager.DivisionFormation fm = (spec != null)
                        ? PermanentDivisionManager.resolveEffectiveFormation(spec, doc)
                        : doc.getFormation(PermanentDivisionManager.DoctrineDivisionType.forArchetype(d.archetype));
                d.doctrinalFormation = fm;
                d.activeFormation = fm;
            }
        }
        playDeploymentButtonSound();
    }

    static void playDeploymentButtonSound() {
        try {
            Global.getSoundPlayer().playUISound("ui_button_pressed", 1f, 1f);
        } catch (Throwable ignored) {
        }
    }

    /**
     * Wraps a long OTC ship name or "Flagship: <ShipName> (<HullClass>)" line into up to 2 lines within
     * {@code maxLine1W} and {@code maxLine2W}, preferring to split before the hull class {@code " ("} or at
     * the cleanest word boundary before falling back to single-line truncation.
     */
    public static String[] wrapOtcTextIntoTwoLines(
            String rawText,
            LabelAPI measurer,
            float maxLine1W,
            float maxLine2W) {
        if (rawText == null) return new String[]{""};
        String norm = rawText.trim().replaceAll("\\s+", " ");
        if (norm.isEmpty()) return new String[]{""};
        if (CampaignFleetTooltipOrganizer.measureLineWidth(norm, measurer) <= maxLine1W) {
            return new String[]{norm};
        }
        int pipeIdx = norm.indexOf(" | ");
        if (pipeIdx > 0) {
            String beforePipe = norm.substring(0, pipeIdx).trim();
            String afterPipe = norm.substring(pipeIdx + 3).trim();
            if (CampaignFleetTooltipOrganizer.measureLineWidth(beforePipe, measurer) <= maxLine1W) {
                return new String[]{
                        beforePipe,
                        CampaignFleetTooltipOrganizer.fitSingleLineToWidth(afterPipe, measurer, maxLine2W)
                };
            }
        }
        int parenIdx = norm.lastIndexOf(" (");
        if (parenIdx > 0) {
            String beforeParen = norm.substring(0, parenIdx).trim();
            String parenPart = norm.substring(parenIdx + 1).trim();
            if (CampaignFleetTooltipOrganizer.measureLineWidth(beforeParen, measurer) <= maxLine1W) {
                return new String[]{
                        beforeParen,
                        CampaignFleetTooltipOrganizer.fitSingleLineToWidth(parenPart, measurer, maxLine2W)
                };
            }
        }
        return splitDeploymentCardTitleLines(norm, measurer, maxLine1W, maxLine2W);
    }

    public static String getFleetFormationSpritePath(PermanentDivisionManager.FleetWideFormation formation) {
        return getFleetFormationSpritePath(formation, false);
    }

    public static String getFleetFormationWheelSpritePath(PermanentDivisionManager.FleetWideFormation formation) {
        return getFleetFormationSpritePath(formation, true);
    }

    public static String getFleetFormationSpritePath(
            PermanentDivisionManager.FleetWideFormation formation,
            boolean wheelOnly) {
        if (formation == null) return null;
        String icon;
        switch (formation) {
            case GRAND_LINE_ABREAST:
                icon = "grand_line";
                break;
            case GRAND_COLUMN_IN_DEPTH:
                icon = "grand_column";
                break;
            case GRAND_WEDGE_SPEARHEAD:
                icon = "grand_wedge";
                break;
            case REVERSE_WEDGE:
                icon = "reverse_wedge";
                break;
            case REFUSED_FLANK_OBLIQUE:
                icon = "refused_right";
                break;
            case REFUSED_FLANK_LEFT:
                icon = "refused_left";
                break;
            case CRESCENT_HORNS:
                icon = "crescent";
                break;
            case REVERSE_CRESCENT:
                icon = "reverse_crescent";
                break;
            case CHECKERBOARD_QUINCUNX:
                icon = "quincunx";
                break;
            case FLEET_PROTECTIVE_BASTION:
                icon = "bastion";
                break;
            case NONE:
                icon = "none";
                break;
            case DOCTRINAL_AUTO:
            default:
                icon = "auto";
                break;
        }
        String suffix = wheelOnly ? "_wheel.png" : ".png";
        return "graphics/icons/fleet_formations/fleet_formation_" + icon + suffix;
    }

    public static void renderFleetFormationIcon(
            PermanentDivisionManager.FleetWideFormation formation,
            float centerX,
            float centerY,
            float size,
            float alphaMult) {
        renderFleetFormationIcon(formation, centerX, centerY, size, alphaMult, false);
    }

    public static void renderFleetFormationIcon(
            PermanentDivisionManager.FleetWideFormation formation,
            float centerX,
            float centerY,
            float size,
            float alphaMult,
            boolean wheelOnly) {
        String path = getFleetFormationSpritePath(formation, wheelOnly);
        if (path == null) return;
        SpriteAPI sprite = FleetDoctrineDialog.loadFormationSpriteSafe(null, path);
        if (sprite == null && wheelOnly) {
            sprite = FleetDoctrineDialog.loadFormationSpriteSafe(null, getFleetFormationSpritePath(formation, false));
        }
        if (sprite == null) return;
        float prevW = sprite.getWidth();
        float prevH = sprite.getHeight();
        float prevCx = sprite.getCenterX();
        float prevCy = sprite.getCenterY();
        float prevAlpha = sprite.getAlphaMult();
        Color prevColor = sprite.getColor();
        sprite.setSize(size, size);
        sprite.setCenter(size * 0.5f, size * 0.5f);
        sprite.setColor(Color.WHITE);
        sprite.setAlphaMult(alphaMult);
        sprite.renderAtCenter(Math.round(centerX), Math.round(centerY));
        sprite.setSize(prevW, prevH);
        sprite.setCenter(prevCx, prevCy);
        sprite.setAlphaMult(prevAlpha);
        if (prevColor != null) sprite.setColor(prevColor);
    }

    /**
     * Harmonizes division formations strictly on the battle-local {@code playerGroup} (populating
     * {@link BattleGroupState#battleDivisionFormationOverrides} and updating any active combat divisions)
     * without mutating Campaign {@link PermanentDivisionManager.PermanentDivisionSpec#customFormation}.
     */
    public static void harmonizeBattleDivisionsToFleetFormation(
            BattleGroupState playerGroup,
            PermanentDivisionManager.FleetWideFormation fleetFm) {
        if (playerGroup == null || fleetFm == null) return;
        playerGroup.battleDivisionFormationOverrides.clear();
        playerGroup.battleDivisionFormationsHarmonized = true;
        PermanentDivisionManager.FleetDoctrineConfig doc = PermanentDivisionManager.getFleetDoctrine();
        List<PermanentDivisionManager.PermanentDivisionSpec> specs =
                PermanentDivisionManager.getNonEmptyPermanentDivisions();
        int n = specs.size();
        for (int i = 0; i < n; i++) {
            PermanentDivisionManager.PermanentDivisionSpec spec = specs.get(i);
            if (spec == null || spec.id == null) continue;
            PermanentDivisionManager.DivisionFormation harmonized =
                    computeHarmonizedDivisionFormationForSlot(fleetFm, i);
            if (harmonized != null) {
                playerGroup.battleDivisionFormationOverrides.put(spec.id, harmonized);
            }
        }
        for (int i = 0; i < playerGroup.divisions.size(); i++) {
            DivisionState d = playerGroup.divisions.get(i);
            if (d == null) continue;
            String baseId = d.id != null && (d.id.endsWith("#L") || d.id.endsWith("#R"))
                    ? d.id.substring(0, d.id.length()-2) : d.id;
            PermanentDivisionManager.DivisionFormation overrideFm = playerGroup.deploymentOrders.formation(baseId);
            if (overrideFm == null) overrideFm = playerGroup.battleDivisionFormationOverrides.get(baseId);
            if (overrideFm == null) {
                overrideFm = computeHarmonizedDivisionFormationForSlot(fleetFm, i);
            }
            if (overrideFm != null) {
                d.doctrinalFormation = overrideFm;
                d.activeFormation = overrideFm;
            } else if (doc != null) {
                PermanentDivisionManager.DoctrineDivisionType dt =
                        PermanentDivisionManager.DoctrineDivisionType.forArchetype(d.archetype);
                d.doctrinalFormation = doc.getFormation(dt);
                d.activeFormation = d.doctrinalFormation;
            }
        }
    }

    private static PermanentDivisionManager.DivisionFormation computeHarmonizedDivisionFormationForSlot(
            PermanentDivisionManager.FleetWideFormation fleetFm,
            int divisionSlotIdx) {
        int wingSide = (divisionSlotIdx == 0) ? 0 : ((divisionSlotIdx % 2 == 1) ? -1 : 1);
        int rankIdx = (divisionSlotIdx == 0) ? 0 : ((divisionSlotIdx + 1) / 2);
        switch (fleetFm) {
            case GRAND_WEDGE_SPEARHEAD:
            case REFUSED_FLANK_OBLIQUE:
                return (divisionSlotIdx == 0)
                        ? PermanentDivisionManager.DivisionFormation.FORWARD_WEDGE
                        : (wingSide < 0
                        ? PermanentDivisionManager.DivisionFormation.ECHELON_LEFT
                        : PermanentDivisionManager.DivisionFormation.ECHELON_RIGHT);
            case REFUSED_FLANK_LEFT:
                return (divisionSlotIdx == 0)
                        ? PermanentDivisionManager.DivisionFormation.FORWARD_WEDGE
                        : (wingSide > 0
                        ? PermanentDivisionManager.DivisionFormation.ECHELON_RIGHT
                        : PermanentDivisionManager.DivisionFormation.ECHELON_LEFT);
            case REVERSE_WEDGE:
                return (divisionSlotIdx == 0)
                        ? PermanentDivisionManager.DivisionFormation.REVERSE_WEDGE
                        : (wingSide < 0
                        ? PermanentDivisionManager.DivisionFormation.ECHELON_RIGHT
                        : PermanentDivisionManager.DivisionFormation.ECHELON_LEFT);
            case CRESCENT_HORNS:
                return (divisionSlotIdx == 0)
                        ? PermanentDivisionManager.DivisionFormation.REVERSE_SEMICIRCLE
                        : (wingSide < 0
                        ? PermanentDivisionManager.DivisionFormation.ECHELON_RIGHT
                        : PermanentDivisionManager.DivisionFormation.ECHELON_LEFT);
            case REVERSE_CRESCENT:
                return (divisionSlotIdx == 0)
                        ? PermanentDivisionManager.DivisionFormation.FORWARD_SEMICIRCLE
                        : (wingSide < 0
                        ? PermanentDivisionManager.DivisionFormation.ECHELON_LEFT
                        : PermanentDivisionManager.DivisionFormation.ECHELON_RIGHT);
            case CHECKERBOARD_QUINCUNX:
                return (rankIdx % 2 == 0)
                        ? PermanentDivisionManager.DivisionFormation.FORWARD_WEDGE
                        : PermanentDivisionManager.DivisionFormation.LINE_ABREAST;
            case FLEET_PROTECTIVE_BASTION:
                return (divisionSlotIdx == 0)
                        ? PermanentDivisionManager.DivisionFormation.FORWARD_SEMICIRCLE
                        : (wingSide < 0
                        ? PermanentDivisionManager.DivisionFormation.ECHELON_LEFT
                        : PermanentDivisionManager.DivisionFormation.ECHELON_RIGHT);
            case GRAND_COLUMN_IN_DEPTH:
                return (divisionSlotIdx == 0)
                        ? PermanentDivisionManager.DivisionFormation.FORWARD_WEDGE
                        : PermanentDivisionManager.DivisionFormation.LINE_AHEAD;
            case NONE:
                return PermanentDivisionManager.DivisionFormation.NONE;
            case GRAND_LINE_ABREAST:
            case DOCTRINAL_AUTO:
            default:
                return null;
        }
    }

    public static void autoHarmonizePermanentDivisionsToFleetFormation(
            PermanentDivisionManager.FleetWideFormation fleetFm) {
        if (fleetFm == null) return;
        List<PermanentDivisionManager.PermanentDivisionSpec> specs =
                PermanentDivisionManager.getNonEmptyPermanentDivisions();
        int n = specs.size();
        for (int i = 0; i < n; i++) {
            PermanentDivisionManager.PermanentDivisionSpec spec = specs.get(i);
            if (spec == null) continue;
            spec.customFormation = computeHarmonizedDivisionFormationForSlot(fleetFm, i);
        }
    }
}
