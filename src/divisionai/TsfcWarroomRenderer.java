package divisionai;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.CombatFleetManagerAPI;
import com.fs.starfarer.api.combat.DamageType;
import com.fs.starfarer.api.combat.FluxTrackerAPI;
import com.fs.starfarer.api.combat.FogOfWarAPI;
import com.fs.starfarer.api.combat.ShieldAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import com.fs.starfarer.api.combat.ViewportAPI;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.combat.WeaponAPI.AIHints;
import com.fs.starfarer.api.combat.WeaponAPI.DerivedWeaponStatsAPI;
import com.fs.starfarer.api.combat.WeaponAPI.WeaponSize;
import com.fs.starfarer.api.combat.WeaponAPI.WeaponType;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import com.fs.starfarer.api.graphics.SpriteAPI;
import com.fs.starfarer.api.input.InputEventAPI;
import com.fs.starfarer.api.loading.WeaponSlotAPI;
import com.fs.starfarer.api.ui.Fonts;
import com.fs.starfarer.api.ui.LabelAPI;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.CommanderProfile;
import divisionai.DivisionModel.DivisionArchetype;
import divisionai.DivisionModel.DivisionState;
import divisionai.DivisionNomenclature.NomenclatureCategory;
import org.lwjgl.opengl.GL11;
import org.lwjgl.util.vector.Vector2f;
import java.awt.Color;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import divisionai.BattlefieldFirepowerEvaluator.ShipFirepowerRose;

/**
 * OpenGL Warroom & Command View Renderer for the T-S-F-C (Time, Space, Firepower, Convergence)
 * tactical overlay, right-side Warroom square-bordered icon buttons, legend, and Urgent Alpha Core
 * Comms modal.
 *
 * Extracted from {@link BattlefieldFirepowerEvaluator} to keep mathematical evaluation/telemetry
 * cleanly separated from OpenGL screen-space rendering.
 */
public class TsfcWarroomRenderer {

    static final int HIGH_CONTOUR_STEPS = 72; // High fidelity: 5-degree smooth contour interpolation
    static final int LOW_CONTOUR_STEPS = 48;  // Low fidelity: 7.5-degree 2x sector supersampling

    // Precomputed unit-circle trig lookup tables & zero-allocation scratch arrays for 60+ FPS T-S-F-C rendering
    static final float[] UNIT_COS_72 = new float[72];
    static final float[] UNIT_SIN_72 = new float[72];
    static final float[] UNIT_COS_48 = new float[48];
    static final float[] UNIT_SIN_48 = new float[48];
    static final float[] UNIT_COS_36 = new float[36];
    static final float[] UNIT_SIN_36 = new float[36];
    static final float[] UNIT_COS_24 = new float[24];
    static final float[] UNIT_SIN_24 = new float[24];

    static final float[] SCRATCH_SUST_X = new float[HIGH_CONTOUR_STEPS];
    static final float[] SCRATCH_SUST_Y = new float[HIGH_CONTOUR_STEPS];
    static final float[] SCRATCH_SHORT_X = new float[HIGH_CONTOUR_STEPS];
    static final float[] SCRATCH_SHORT_Y = new float[HIGH_CONTOUR_STEPS];
    static final float[] SCRATCH_ALPHA_X = new float[HIGH_CONTOUR_STEPS];
    static final float[] SCRATCH_ALPHA_Y = new float[HIGH_CONTOUR_STEPS];
    static final float[] SCRATCH_PD_X = new float[HIGH_CONTOUR_STEPS];
    static final float[] SCRATCH_PD_Y = new float[HIGH_CONTOUR_STEPS];
    static final boolean[] SCRATCH_PD_ACTIVE = new boolean[HIGH_CONTOUR_STEPS];
    static final float[] SCRATCH_TIME_OUTER_X = new float[72];
    static final float[] SCRATCH_TIME_OUTER_Y = new float[72];
    static final float[] SCRATCH_TIME_MID_X = new float[72];
    static final float[] SCRATCH_TIME_MID_Y = new float[72];
    static final Vector2f SCRATCH_SQUADRON_CENTROID = new Vector2f(0f, 0f);

    static {
        for (int i = 0; i < 72; i++) {
            double a = (i * 2.0 * Math.PI) / 72.0;
            UNIT_COS_72[i] = (float) Math.cos(a);
            UNIT_SIN_72[i] = (float) Math.sin(a);
        }
        for (int i = 0; i < 48; i++) {
            double a = (i * 2.0 * Math.PI) / 48.0;
            UNIT_COS_48[i] = (float) Math.cos(a);
            UNIT_SIN_48[i] = (float) Math.sin(a);
        }
        for (int i = 0; i < 36; i++) {
            double a = (i * 2.0 * Math.PI) / 36.0;
            UNIT_COS_36[i] = (float) Math.cos(a);
            UNIT_SIN_36[i] = (float) Math.sin(a);
        }
        for (int i = 0; i < 24; i++) {
            double a = (i * 2.0 * Math.PI) / 24.0;
            UNIT_COS_24[i] = (float) Math.cos(a);
            UNIT_SIN_24[i] = (float) Math.sin(a);
        }
    }

    // Right-side Warroom square-bordered icon buttons
    public static final float BTN_WIDTH = 46f;
    public static final float BTN_HEIGHT = 34f;
    public static final float BTN_SQUARE_W = 36f;
    public static final float BTN_SQUARE_H = 34f;
    public static final float BTN_ICON_SIZE = 28f;
    public static final float BTN_VERTICAL_STRIDE = 43f;
    public static final float BTN_RIGHT_MARGIN = 20f;
    public static final float BTN_Y_FRACTION = 0.52f;
    public static final String C2_ICON_PATH = "graphics/icons/warroom/icon_overlay_c2.png";
    public static final String DIVISION_OVERLAY_ICON_PATH = "graphics/icons/warroom/icon_overlay_division.png";
    public static final String FIREPOWER_ICON_PATH = "graphics/icons/warroom/icon_overlay_firepower.png";
    public static final String SPACE_ICON_PATH = "graphics/icons/warroom/icon_overlay_space.png";
    public static final String TIME_ICON_PATH = "graphics/icons/warroom/icon_overlay_time.png";
    public static final String CONVERGENCE_ICON_PATH = "graphics/icons/warroom/icon_overlay_convergence.png";
    public static final float WARROOM_ICON_RIPPLE_DURATION = 1.35f;
    static final Color WARROOM_ICON_IDLE_TINT = new Color(170, 222, 255, 255);

    // Urgent Comms Pop-Up Modal geometry (centered on Command View Window)
    public static final float COMMS_MODAL_W = 460f;
    public static final float COMMS_MODAL_H = 268f;
    public static final float COMMS_BTN_W = 116f;
    public static final float COMMS_BTN_H = 32f;
    public static final float COMMS_BTN_Y_OFFSET = 22f;

    // C2 Battle Zones sub-toggle pill geometry (anchored below top C2 header strip in Warroom)
    public static final float C2_ZONES_PILL_W = 198f;
    public static final float C2_ZONES_PILL_H = 22f;
    public static final float C2_ZONES_PILL_TOP_MARGIN = 72f;

    static final Color ZONE_COL_TEAL = new Color(118, 248, 210, 255);
    static final Color ZONE_COL_CYAN = new Color(165, 232, 255, 255);
    static final Color ZONE_COL_SANCTUARY = new Color(152, 198, 255, 255);
    static final Color ZONE_COL_WEAK_SEAM = new Color(255, 214, 102, 255);
    static final Color ZONE_COL_DEFICIT = new Color(255, 138, 112, 255);
    static final Color CARD_COL_SUBTEXT = new Color(220, 236, 248, 255);
    static final Color CARD_COL_ALERT_SUBTEXT = new Color(255, 214, 198, 255);
    static final Color ZONE_PILL_ON_COL = new Color(162, 246, 218, 255);
    static final Color ZONE_PILL_OFF_COL = new Color(158, 182, 202, 255);

    // Zero-allocation C2 Division Tag Accent Palette (distinguishes OTC-earmarked divisions from Autonomous ones)
    public static final Color C2_TAG_COL_AUTONOMOUS = new Color(150, 174, 194, 210);
    public static final Color C2_TAG_COL_STRIKE = new Color(255, 216, 94, 255);
    public static final Color C2_TAG_COL_MAIN_EFFORT = new Color(118, 250, 214, 255);
    public static final Color C2_TAG_COL_MANEUVER = new Color(152, 234, 255, 255);
    public static final Color C2_TAG_COL_REINFORCE = new Color(122, 250, 168, 255);
    public static final Color C2_TAG_COL_RESERVE = new Color(255, 212, 120, 245);
    public static final Color C2_TAG_COL_VETO = new Color(255, 138, 112, 255);
    public static final Color C2_TAG_COL_PLAYER = new Color(142, 198, 255, 255);

    /**
     * 4-state Warroom C2 switch (eliminates separate Battle Zones sub-button):
     *   Off -> Battlezones and Echelons -> Battlezones Only -> Echelons Only -> Off
     */
    public enum C2OverlayMode {
        OFF("Off", false, false),
        BATTLEZONES_AND_ECHELONS("Battlezones and Echelons", true, true),
        BATTLEZONES_ONLY("Battlezones Only", true, false),
        ECHELONS_ONLY("Echelons Only", false, true);

        public final String displayName;
        public final boolean showBattlezones;
        public final boolean showEchelons;

        C2OverlayMode(String displayName, boolean showBattlezones, boolean showEchelons) {
            this.displayName = displayName;
            this.showBattlezones = showBattlezones;
            this.showEchelons = showEchelons;
        }

        public C2OverlayMode next() {
            switch (this) {
                case OFF:
                    return BATTLEZONES_AND_ECHELONS;
                case BATTLEZONES_AND_ECHELONS:
                    return BATTLEZONES_ONLY;
                case BATTLEZONES_ONLY:
                    return ECHELONS_ONLY;
                case ECHELONS_ONLY:
                default:
                    return OFF;
            }
        }
    }

    /**
     * 4-state Warroom Division Overlay switch (sits between C2 and Time):
     *   On -> Bubbles Only -> Text Only -> Off -> On
     * Icon geometry (solid filled triangle + negative-space cutout 'A' + unfilled outer circle):
     *   On:           Unfilled Circle + Filled Triangle with 'A' cut into it
     *   Bubbles Only: Unfilled Circle + Solid Filled Triangle ('A' cutout filled in)
     *   Text Only:    Filled Triangle with 'A' cut into it (circle hidden)
     *   Off:          Solid Filled Triangle only (circle hidden, 'A' cutout filled in, dimmed)
     */
    public enum DivisionOverlayMode {
        ON("On", true, true),
        BUBBLES_ONLY("Bubbles Only", true, false),
        TEXT_ONLY("Text Only", false, true),
        OFF("Off", false, false);

        public final String displayName;
        public final boolean showBubbles;
        public final boolean showText;

        DivisionOverlayMode(String displayName, boolean showBubbles, boolean showText) {
            this.displayName = displayName;
            this.showBubbles = showBubbles;
            this.showText = showText;
        }

        public DivisionOverlayMode next() {
            switch (this) {
                case ON:
                    return BUBBLES_ONLY;
                case BUBBLES_ONLY:
                    return TEXT_ONLY;
                case TEXT_ONLY:
                    return OFF;
                case OFF:
                default:
                    return ON;
            }
        }
    }

    static C2OverlayMode c2OverlayMode = C2OverlayMode.OFF;
    static boolean c2OverlayVisible = false;
    static boolean battleZonesOverlayVisible = false;
    static boolean echelonsOverlayVisible = false;
    static DivisionOverlayMode divisionOverlayMode = DivisionOverlayMode.ON;
    static boolean divisionOverlayVisible = true;
    static boolean divisionBubblesVisible = true;
    static boolean divisionTextVisible = true;
    static boolean overlayVisible = false;
    static boolean spaceOverlayVisible = false;
    static boolean timeOverlayVisible = false;
    static boolean convergenceOverlayVisible = false;

    static float lastMouseX = -1f;
    static float lastMouseY = -1f;
    static float lastToggleRealTime = -10f;
    static final Map<String, LabelAPI> uiLabelCache = new HashMap<>();

    private static void applyC2OverlayMode(C2OverlayMode mode) {
        c2OverlayMode = (mode != null) ? mode : C2OverlayMode.OFF;
        c2OverlayVisible = (c2OverlayMode != C2OverlayMode.OFF);
        battleZonesOverlayVisible = c2OverlayMode.showBattlezones;
        echelonsOverlayVisible = c2OverlayMode.showEchelons;
    }

    private static void applyDivisionOverlayMode(DivisionOverlayMode mode) {
        divisionOverlayMode = (mode != null) ? mode : DivisionOverlayMode.ON;
        divisionOverlayVisible = (divisionOverlayMode != DivisionOverlayMode.OFF);
        divisionBubblesVisible = divisionOverlayMode.showBubbles;
        divisionTextVisible = divisionOverlayMode.showText;
    }

    public static void resetForNewBattle() {
        applyC2OverlayMode(C2OverlayMode.OFF);
        applyDivisionOverlayMode(DivisionOverlayMode.ON);
        overlayVisible = false;
        spaceOverlayVisible = false;
        timeOverlayVisible = false;
        convergenceOverlayVisible = false;
        lastMouseX = -1f;
        lastMouseY = -1f;
        lastToggleRealTime = -10f;
        uiLabelCache.clear();
        uiLabelLastTextCache.clear();
        uiLabelWidthCache.clear();
        uiLabelHeightCache.clear();
        uiSmoothedEnemyCentroidByDivId.clear();
        lastSpaceScratchDiv = null;
        lastConvergenceMinDirectionalRadPx = -1f;
    }

    public static DivisionOverlayMode getDivisionOverlayMode() {
        return divisionOverlayMode;
    }

    public static void setDivisionOverlayMode(DivisionOverlayMode mode) {
        applyDivisionOverlayMode(mode);
    }

    public static void cycleDivisionOverlayMode() {
        applyDivisionOverlayMode(divisionOverlayMode.next());
    }

    public static void toggleDivisionOverlayVisible() {
        cycleDivisionOverlayMode();
    }

    public static boolean isDivisionOverlayVisible() {
        return divisionOverlayVisible;
    }

    public static boolean isDivisionBubblesVisible() {
        return divisionBubblesVisible;
    }

    public static boolean isDivisionTextVisible() {
        return divisionTextVisible;
    }

    public static boolean isDivisionOverlayIconCircleVisible(DivisionOverlayMode mode) {
        return mode != null && mode.showBubbles;
    }

    public static boolean isDivisionOverlayIconLetterAVisible(DivisionOverlayMode mode) {
        return mode != null && mode.showText;
    }

    public static boolean isDivisionOverlayIconTriangleVisible(DivisionOverlayMode mode) {
        return mode != null;
    }

    public static boolean isDivisionOverlayIconTriangleFilled(DivisionOverlayMode mode) {
        return mode != null;
    }

    public static boolean isDivisionOverlayIconLetterACutout(DivisionOverlayMode mode) {
        return mode != null && mode.showText;
    }

    public static float[] getDivisionOverlayCutoutTriangleVerticesForTest() {
        return DIV_OVERLAY_CUTOUT_A_TRIS.clone();
    }

    public static C2OverlayMode getC2OverlayMode() {
        return c2OverlayMode;
    }

    public static void setC2OverlayMode(C2OverlayMode mode) {
        applyC2OverlayMode(mode);
    }

    public static void cycleC2OverlayMode() {
        applyC2OverlayMode(c2OverlayMode.next());
    }

    public static boolean isC2OverlayVisible() {
        return c2OverlayVisible;
    }

    public static void toggleC2OverlayVisible() {
        cycleC2OverlayMode();
    }

    public static boolean isBattleZonesOverlayVisible() {
        return battleZonesOverlayVisible;
    }

    public static boolean isEchelonsOverlayVisible() {
        return echelonsOverlayVisible;
    }

    public static void toggleBattleZonesOverlayVisible() {
        if (!c2OverlayVisible) {
            applyC2OverlayMode(C2OverlayMode.BATTLEZONES_ONLY);
        } else if (battleZonesOverlayVisible && echelonsOverlayVisible) {
            applyC2OverlayMode(C2OverlayMode.ECHELONS_ONLY);
        } else if (battleZonesOverlayVisible) {
            applyC2OverlayMode(C2OverlayMode.OFF);
        } else {
            applyC2OverlayMode(C2OverlayMode.BATTLEZONES_AND_ECHELONS);
        }
    }

    public static boolean isPointInBattleZonesTogglePill(float mx, float my, float screenW, float screenH) {
        return false;
    }

    public static boolean isOverlayVisible() {
        return overlayVisible;
    }

    public static void toggleOverlayVisible() {
        overlayVisible = !overlayVisible;
    }

    public static boolean isSpaceOverlayVisible() {
        return spaceOverlayVisible;
    }

    public static void toggleSpaceOverlayVisible() {
        spaceOverlayVisible = !spaceOverlayVisible;
    }

    public static boolean isTimeOverlayVisible() {
        return timeOverlayVisible;
    }

    public static void toggleTimeOverlayVisible() {
        timeOverlayVisible = !timeOverlayVisible;
    }

    public static boolean isConvergenceOverlayVisible() {
        return convergenceOverlayVisible;
    }

    public static void toggleConvergenceOverlayVisible() {
        convergenceOverlayVisible = !convergenceOverlayVisible;
    }

    /**
     * Spec 03 PERF-INV-02: True only when the Command View / Warroom is open AND at least one TSFC visual overlay
     * layer (Time, Space, Firepower, or Convergence) is toggled on. Intermediate 10 Hz keyframe ticks sleep otherwise.
     */
    public static boolean isAnyTsfcOverlayActive(CombatEngineAPI engine) {
        if (!overlayVisible && !spaceOverlayVisible && !timeOverlayVisible && !convergenceOverlayVisible) {
            return false;
        }
        return BattlefieldFirepowerEvaluator.isCommandViewWindowActive(engine);
    }

    public static float getOverlayButtonY(float screenH, int buttonIndex) {
        float centerMidY = screenH * BTN_Y_FRACTION;
        return Math.round(centerMidY + (2.5f - buttonIndex) * BTN_VERTICAL_STRIDE);
    }

    public static float getOverlayButtonX(float screenW) {
        return Math.round(screenW - BTN_WIDTH - BTN_RIGHT_MARGIN);
    }

    public static void processInputEvents(List<InputEventAPI> events) {
        CombatEngineAPI engine = null;
        try {
            engine = Global.getCombatEngine();
        } catch (Throwable ignored) {
        }
        processInputEvents(engine, events);
    }

    public static void processInputEvents(CombatEngineAPI engine, List<InputEventAPI> events) {
        if (events == null || Global.getSettings() == null) return;
        if (!BattlefieldFirepowerEvaluator.isCommandViewWindowActive(engine)) {
            lastMouseX = -1f;
            lastMouseY = -1f;
            return;
        }
        float screenW = Global.getSettings().getScreenWidth();
        float screenH = Global.getSettings().getScreenHeight();
        float btnX = getOverlayButtonX(screenW);
        int maxButtons = DivisionOtcCommandManager.hasAlphaCoreInPlayerFleet(engine) ? 6 : 5;

        for (InputEventAPI event : events) {
            if (event == null || event.isConsumed()) continue;
            if (event.isMouseEvent()) {
                lastMouseX = event.getX();
                lastMouseY = event.getY();
            }
            if (event.isLMBDownEvent()) {
                float mx = event.getX();
                float my = event.getY();

                if (DivisionOtcCommandManager.pendingCommsAlphaCoreShip != null) {
                    float modalX = Math.round((screenW - COMMS_MODAL_W) * 0.5f);
                    float modalY = Math.round((screenH - COMMS_MODAL_H) * 0.5f);
                    float yesX = modalX + 86f;
                    float noX = modalX + COMMS_MODAL_W - 86f - COMMS_BTN_W;
                    float choiceBtnY = modalY + COMMS_BTN_Y_OFFSET;

                    if (mx >= yesX - 2f && mx <= yesX + COMMS_BTN_W + 2f
                            && my >= choiceBtnY - 2f && my <= choiceBtnY + COMMS_BTN_H + 2f) {
                        event.consume();
                        DivisionOtcCommandManager.acceptPendingAlphaCoreCommand(engine);
                        try {
                            Global.getSoundPlayer().playUISound("ui_button_pressed", 1f, 1f);
                        } catch (Throwable ignored) {
                        }
                        return;
                    }
                    if (mx >= noX - 2f && mx <= noX + COMMS_BTN_W + 2f
                            && my >= choiceBtnY - 2f && my <= choiceBtnY + COMMS_BTN_H + 2f) {
                        event.consume();
                        DivisionOtcCommandManager.refusePendingAlphaCoreCommand(engine);
                        try {
                            Global.getSoundPlayer().playUISound("ui_button_pressed", 1f, 1f);
                        } catch (Throwable ignored) {
                        }
                        return;
                    }
                    if (mx >= modalX && mx <= modalX + COMMS_MODAL_W
                            && my >= modalY && my <= modalY + COMMS_MODAL_H) {
                        event.consume();
                        return;
                    }
                }

                if (mx >= btnX - 2f && mx <= btnX + BTN_WIDTH + 2f) {
                    for (int idx = 0; idx < maxButtons; idx++) {
                        float btnY = getOverlayButtonY(screenH, idx);
                        if (my >= btnY - 2f && my <= btnY + BTN_HEIGHT + 2f) {
                            event.consume();
                            float nowReal = (float) ((System.currentTimeMillis() % 86400000L) * 0.001);
                            if (Math.abs(nowReal - lastToggleRealTime) > 0.05f) {
                                lastToggleRealTime = nowReal;
                                if (idx == 0) {
                                    toggleC2OverlayVisible();
                                } else if (idx == 1) {
                                    toggleDivisionOverlayVisible();
                                } else if (idx == 2) {
                                    toggleTimeOverlayVisible();
                                } else if (idx == 3) {
                                    toggleSpaceOverlayVisible();
                                } else if (idx == 4) {
                                    toggleOverlayVisible();
                                } else if (idx == 5) {
                                    DivisionOtcCommandManager.handleConvergenceButtonClick(engine);
                                }
                                try {
                                    Global.getSoundPlayer().playUISound("ui_button_pressed", 1f, 1f);
                                } catch (Throwable ignored) {
                                }
                            }
                            return;
                        }
                    }
                }
            }
        }
    }

    public static boolean isAnyTsfcOverlayVisible() {
        return timeOverlayVisible || spaceOverlayVisible || overlayVisible || convergenceOverlayVisible;
    }

    /**
     * Renders stabilized Polar Firepower Roses / Planes for all visible combat ships in screen space
     * (worldToScreen: sx = offsetX + wx * scale, sy = offsetY + wy * scale).
     * Evaluates on a 0.10s cadence and smoothly keyframe-interpolates between snapshots (anything > 2.0s old is thrown in the bin).
     */
    public static void renderFirepowerRosesScreenSpace(
            CombatEngineAPI engine,
            float scale,
            float offsetX,
            float offsetY,
            float fade,
            BattleGroupState playerGroup,
            BattleGroupState alliedAiGroup,
            BattleGroupState enemyGroup) {

        if (!overlayVisible || engine == null || scale <= 1e-5f || fade <= 0.04f) return;
        float effectiveFade = (fade <= 0.26f) ? Math.min(0.84f, fade * 3.20f) : fade;

        // Strictly read-only 60 Hz Warroom rendering (Spec 03 PERF-INV-02): Firepower Roses are
        // precomputed by the 2 Hz C2 / 10 Hz TSFC keyframe ticks; never mutate or recompute them here.
        float now = engine.getTotalElapsedTime(false);

        float screenW = Global.getSettings() != null ? Global.getSettings().getScreenWidth() : 1920f;
        float screenH = Global.getSettings() != null ? Global.getSettings().getScreenHeight() : 1080f;
        boolean highGfx = DivisionAISettings.isTsfcHighGraphics();
        FogOfWarAPI playerFog = engine.getFogOfWar(0);

        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glPushMatrix();
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        if (highGfx) {
            GL11.glEnable(GL11.GL_LINE_SMOOTH);
        }

        // 1. Render per-ship Polar Firepower Roses (Sustained DoT outer plane, Short DoT mid plane, Alpha core, PD ring)
        for (ShipFirepowerRose rose : BattlefieldFirepowerEvaluator.rosesByShipId.values()) {
            ShipAPI s = rose.ship;
            if (s == null) continue;
            if ((!s.isAlive() || s.isHulk() || s.isExpired()) && s.isFighter() && s.getWing() != null) {
                ShipAPI nextLeader = BattlefieldFirepowerEvaluator.resolveAliveWingLeader(s.getWing());
                if (nextLeader != null) {
                    s = nextLeader;
                }
            }
            if (!s.isAlive() || s.isHulk() || s.isExpired()) continue;
            // Anything past 2.0 seconds is thrown into the bin
            float kfBlend = rose.computeKeyframeBlendFactor(now);
            if (kfBlend < 0f) continue;

            float maxWorldR = Math.max(rose.maxGeneralRange, rose.maxPdRange);
            if (maxWorldR <= 80f) continue;

            boolean isSquadron = s.isFighter() && s.getWing() != null;
            Vector2f unitLoc = isSquadron
                    ? BattlefieldFirepowerEvaluator.resolveSquadronLiveCentroid(s.getWing(), s, SCRATCH_SQUADRON_CENTROID)
                    : s.getLocation();
            if (unitLoc == null) continue;
            float sqSpread = isSquadron
                    ? BattlefieldFirepowerEvaluator.computeSquadronSpreadRadius(s.getWing(), unitLoc)
                    : 0f;
            float sx = offsetX + unitLoc.x * scale;
            float sy = offsetY + unitLoc.y * scale;
            float maxRadPx = (maxWorldR + sqSpread) * scale + 16f;
            if (!isCircleVisibleOnScreen(sx, sy, maxRadPx, screenW, screenH)) {
                continue;
            }

            boolean isEnemy = (s.getOwner() == 1);
            boolean isAlly = !isEnemy && s.isAlly();
            float roseFade = effectiveFade;
            if (isEnemy && playerFog != null) {
                if (!BattlefieldFirepowerEvaluator.isEnemyShipVisibleStickyReadOnly(engine, s, playerFog)) {
                    continue;
                }
                roseFade *= BattlefieldFirepowerEvaluator.getEnemyShipStickyVisibilityAlphaReadOnly(engine, s, playerFog);
            }

            renderSingleShipFirepowerRose(
                    engine, rose, s, isEnemy, isAlly, scale, offsetX, offsetY, roseFade, kfBlend, unitLoc, sqSpread);
        }

        // 2. Render L-Cordon / U-Cordon crossfire pocket indicators for divisions experiencing crossfire
        renderDivisionCordonIndicators(engine, playerGroup, false, scale, offsetX, offsetY, effectiveFade);
        renderDivisionCordonIndicators(engine, alliedAiGroup, false, scale, offsetX, offsetY, effectiveFade);
        renderDivisionCordonIndicators(engine, enemyGroup, true, scale, offsetX, offsetY, effectiveFade);

        GL11.glPopMatrix();
        GL11.glPopAttrib();

        // 3. Render compact L-CORDON / U-CORDON warning labels on divisions in crossfire (Warroom only)
        if (fade > 0.35f) {
            renderDivisionCordonLabels(engine, playerGroup, false, scale, offsetX, offsetY, fade);
        }
    }

    static boolean isCircleVisibleOnScreen(float cx, float cy, float radPx, float screenW, float screenH) {
        return (cx + radPx >= -16f)
                && (cx - radPx <= screenW + 16f)
                && (cy + radPx >= -16f)
                && (cy - radPx <= screenH + 16f);
    }

    /**
     * Renders the Time, Space, and Convergence tactical layers in screen space on the Command View Window:
     *   - Time Overlay: Increasingly transparent circle representing how much space a division can cross using its
     *     weighted speed, directly contracted by its Engagement Level (outer faint dashed ring shows unencumbered
     *     freeTimeRadius when pinned).
     *   - Space Overlay: Increasingly transparent 3-tier Zone of Control circle (Inner Directly Dominated Up Close,
     *     Mid Dominated Nearby, Outer Potentially Dominated given time to maneuver) plus Strongpoint / Weak Point markers.
     *   - Convergence Overlay: Tri-Tachyon / AI geometric symbology (triangle inside a square inside a circle) and
     *     phase-locked convergence vectors synthesizing Time, Space, and Firepower.
     */
    public static void renderTimeSpaceAndConvergenceScreenSpace(
            CombatEngineAPI engine,
            float scale,
            float offsetX,
            float offsetY,
            float fade,
            BattleGroupState playerGroup,
            BattleGroupState alliedAiGroup,
            BattleGroupState enemyGroup) {

        if (engine == null || scale <= 1e-5f || fade <= 0.01f) return;
        if (!timeOverlayVisible && !spaceOverlayVisible && !convergenceOverlayVisible) return;
        // Strictly read-only 60 Hz Warroom rendering (Spec 03 PERF-INV-02): Time/Space/Convergence keyframes
        // are precomputed by the 2 Hz C2 / 10 Hz TSFC keyframe ticks; never trigger BFE mutators on render.
        float effectiveFade = Math.min(1.50f, fade);

        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glPushMatrix();
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        if (DivisionAISettings.isTsfcHighGraphics()) {
            GL11.glEnable(GL11.GL_LINE_SMOOTH);
        }

        if (spaceOverlayVisible) {
            renderGroupSpaceCircles(engine, playerGroup, false, false, scale, offsetX, offsetY, effectiveFade);
            renderGroupSpaceCircles(engine, alliedAiGroup, false, true, scale, offsetX, offsetY, effectiveFade);
            renderGroupSpaceCircles(engine, enemyGroup, true, false, scale, offsetX, offsetY, effectiveFade);
        }

        if (timeOverlayVisible) {
            renderGroupTimeCircles(engine, playerGroup, false, false, scale, offsetX, offsetY, effectiveFade);
            renderGroupTimeCircles(engine, alliedAiGroup, false, true, scale, offsetX, offsetY, effectiveFade);
            renderGroupTimeCircles(engine, enemyGroup, true, false, scale, offsetX, offsetY, effectiveFade);
        }

        if (convergenceOverlayVisible) {
            renderGroupConvergenceLayer(engine, playerGroup, false, false, scale, offsetX, offsetY, effectiveFade);
            renderGroupConvergenceLayer(engine, alliedAiGroup, false, true, scale, offsetX, offsetY, effectiveFade);
            renderGroupConvergenceLayer(engine, enemyGroup, true, false, scale, offsetX, offsetY, effectiveFade);
        }

        GL11.glPopMatrix();
        GL11.glPopAttrib();
    }

    public static boolean hasAnyUninitializedDivisionTimeSpace(CombatEngineAPI engine, BattleGroupState group) {
        if (group == null) return false;
        List<DivisionState> allDivs = BattlefieldFirepowerEvaluator.getCachedUnitsForTsfcRendering(group);
        for (DivisionState d : allDivs) {
            if (d != null && d.isCombatEffective()
                    && ((!BattlefieldFirepowerEvaluator.isStationBastionDivision(d) && d.freeTimeRadius <= 1f)
                    || d.spaceDominatedRadius <= 1f
                    || !d.directionalTimeInitialized
                    || !d.directionalSpaceInitialized
                    || !d.directionalConvergenceInitialized)) {
                return true;
            }
        }
        return false;
    }

    static void renderGroupTimeCircles(
            CombatEngineAPI engine,
            BattleGroupState group,
            boolean isEnemy,
            boolean isAlly,
            float scale,
            float offsetX,
            float offsetY,
            float fade) {

        if (group == null) return;
        List<DivisionState> renderDivs = BattlefieldFirepowerEvaluator.getCachedUnitsForTsfcRendering(group);
        if (renderDivs.isEmpty()) return;
        float screenW = Global.getSettings() != null ? Global.getSettings().getScreenWidth() : 1920f;
        float screenH = Global.getSettings() != null ? Global.getSettings().getScreenHeight() : 1080f;
        FogOfWarAPI playerFog = engine.getFogOfWar(0);
        float now = engine.getTotalElapsedTime(false);

        for (DivisionState div : renderDivs) {
            if (!div.isCombatEffective()) continue;
            if (isEnemy && !BattlefieldFirepowerEvaluator.isEnemyDivisionVisibleStickyReadOnly(engine, div, playerFog)) continue;
            float kfBlend = BattlefieldFirepowerEvaluator.computeDivisionKeyframeBlendFactor(div, now);
            if (kfBlend < 0f) {
                if (div.tsfcKeyframesInitialized) continue; // > 2.0s old keyframe thrown into the bin
                kfBlend = 1.0f;
            }

            Vector2f cWorld = resolveLiveRenderDivisionCentroid(engine, div, isEnemy, playerFog);

            float interpEffTimeR = div.tsfcKeyframesInitialized
                    ? (div.prevEffectiveTimeRadius + (div.effectiveTimeRadius - div.prevEffectiveTimeRadius) * kfBlend)
                    : div.effectiveTimeRadius;
            float interpFreeTimeR = div.tsfcKeyframesInitialized
                    ? (div.prevFreeTimeRadius + (div.freeTimeRadius - div.prevFreeTimeRadius) * kfBlend)
                    : div.freeTimeRadius;
            float interpEng = div.tsfcKeyframesInitialized
                    ? (div.prevEngagementLevel + (div.engagementLevel - div.prevEngagementLevel) * kfBlend)
                    : div.engagementLevel;

            float cx = offsetX + cWorld.x * scale;
            float cy = offsetY + cWorld.y * scale;
            float effRadPx = Math.max(18f, interpEffTimeR * scale);
            float freeRadPx = Math.max(effRadPx, interpFreeTimeR * scale);
            float timeSlide = BattlefieldFirepowerEvaluator.computeDivisionTimeSlidingOpacityScale(div, interpFreeTimeR);
            float visAlpha = (isEnemy && playerFog != null)
                    ? BattlefieldFirepowerEvaluator.getEnemyDivisionStickyVisibilityAlphaReadOnly(engine, div, playerFog)
                    : 1.0f;
            float timeFade = fade * timeSlide * visAlpha;

            float r, g, b;
            if (isEnemy) {
                r = 1.00f; g = 0.42f; b = 0.24f;
            } else if (isAlly) {
                r = 0.72f; g = 0.96f; b = 0.38f;
            } else {
                r = 0.30f; g = 0.88f; b = 1.00f;
            }

            boolean hasHullTimeProjection = !BattlefieldFirepowerEvaluator.isStationBastionDivision(div)
                    && interpFreeTimeR > 1f;
            if (hasHullTimeProjection && isCircleVisibleOnScreen(cx, cy, freeRadPx + 16f, screenW, screenH)) {
                // Increasingly transparent directional Time contour: pinched toward the enemy / Enemy Space,
                // open laterally (sideways) and backward away from the fighting!
                drawDirectionalTimeGradient(cx, cy, div, scale, kfBlend, r, g, b, 0.19f * timeFade, 48);

                // Crisp inner horizon contour at 50% directional Time horizon and outer directional Time contour
                drawDirectionalTimeOutline(cx, cy, div, scale, 0.50f, r, g, b, 0.20f * timeFade, 1.20f, 48, true);
                drawDirectionalTimeOutline(cx, cy, div, scale, 1.00f, r, g, b, 0.48f * timeFade, 1.55f, 48, false);

                // When Engagement Level pinches any sector of the Time circle, render the unencumbered freeTimeRadius as a faint dashed ring
                if (interpEng > 0.06f && freeRadPx > 20f) {
                    drawCircleOutline(cx, cy, freeRadPx, r, g * 0.75f, b * 0.75f, 0.26f * timeFade, 1.15f, 36, true);
                }
            }

            // Render airborne Strike Craft squadron Time horizon rings when deployed away from the carrier centroid
            float sqSpacingScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalStationSpacingMult());
            for (ShipAPI s : div.getAliveMembers()) {
                List<com.fs.starfarer.api.combat.FighterWingAPI> wings = s.getAllWings();
                if (wings == null) continue;
                for (com.fs.starfarer.api.combat.FighterWingAPI wing : wings) {
                    ShipAPI wLead = BattlefieldFirepowerEvaluator.resolveAliveWingLeader(wing);
                    if (wLead == null) continue;
                    Vector2f sqLoc = BattlefieldFirepowerEvaluator.resolveSquadronLiveCentroid(wing, wLead, SCRATCH_SQUADRON_CENTROID);
                    if (BattlefieldFirepowerEvaluator.distance(sqLoc, cWorld) <= 320f * sqSpacingScale) continue;
                    if (isEnemy && playerFog != null && !BattlefieldFirepowerEvaluator.isEnemyShipVisibleStickyReadOnly(engine, wLead, playerFog)) continue;
                    float sqSpread = BattlefieldFirepowerEvaluator.computeSquadronSpreadRadius(wing, sqLoc);
                    float wx = offsetX + sqLoc.x * scale;
                    float wy = offsetY + sqLoc.y * scale;
                    float wSpd = Math.max(180f, wLead.getMaxSpeed());
                    float wTimeRadPx = Math.max(12f, (wSpd * 3.8f + sqSpread * 0.65f) * scale);
                    if (!isCircleVisibleOnScreen(wx, wy, wTimeRadPx + 8f, screenW, screenH)) continue;
                    drawIncreasinglyTransparentCircle(wx, wy, wTimeRadPx, r, g, b, 0.14f * timeFade, 24);
                    drawCircleOutline(wx, wy, wTimeRadPx, r, g, b, 0.34f * timeFade, 1.20f, 24, true);
                }
            }
        }
    }

    static void populateDirectionalTimeScratchCoords(float cx, float cy, DivisionState div, float scale) {
        populateDirectionalTimeScratchCoords(cx, cy, div, scale, 1.0f);
    }

    static void populateDirectionalTimeScratchCoords(float cx, float cy, DivisionState div, float scale, float kfBlend) {
        lastSpaceScratchDiv = null;
        boolean init = div.directionalTimeInitialized;
        boolean hasKf = div.tsfcKeyframesInitialized && kfBlend < 0.999f;
        float effR = hasKf
                ? (div.prevEffectiveTimeRadius + (div.effectiveTimeRadius - div.prevEffectiveTimeRadius) * kfBlend)
                : div.effectiveTimeRadius;
        float freeR = hasKf
                ? (div.prevFreeTimeRadius + (div.freeTimeRadius - div.prevFreeTimeRadius) * kfBlend)
                : div.freeTimeRadius;
        float fallbackWorldR = Math.max(100f, effR > 1f ? effR : freeR);
        for (int i = 0; i < 48; i++) {
            float worldR;
            if (!init) {
                worldR = fallbackWorldR;
            } else {
                int s0 = i >> 1;
                float r0 = hasKf
                        ? (div.prevDirectionalTimeRadii[s0] + (div.directionalTimeRadii[s0] - div.prevDirectionalTimeRadii[s0]) * kfBlend)
                        : div.directionalTimeRadii[s0];
                if ((i & 1) == 0) {
                    worldR = r0;
                } else {
                    int s1 = (s0 + 1) % DivisionState.TIME_DIRECTIONS;
                    float r1 = hasKf
                            ? (div.prevDirectionalTimeRadii[s1] + (div.directionalTimeRadii[s1] - div.prevDirectionalTimeRadii[s1]) * kfBlend)
                            : div.directionalTimeRadii[s1];
                    worldR = 0.5f * (r0 + r1);
                }
            }
            float outerRadPx = Math.max(14f, worldR * scale);
            float midRadPx = outerRadPx * 0.55f;
            float cos = UNIT_COS_48[i];
            float sin = UNIT_SIN_48[i];
            SCRATCH_TIME_OUTER_X[i] = cx + cos * outerRadPx;
            SCRATCH_TIME_OUTER_Y[i] = cy + sin * outerRadPx;
            SCRATCH_TIME_MID_X[i] = cx + cos * midRadPx;
            SCRATCH_TIME_MID_Y[i] = cy + sin * midRadPx;
        }
    }

    static void drawDirectionalTimeGradient(
            float cx,
            float cy,
            DivisionState div,
            float scale,
            float r,
            float g,
            float b,
            float centerAlpha,
            int segs) {
        drawDirectionalTimeGradient(cx, cy, div, scale, 1.0f, r, g, b, centerAlpha, segs);
    }

    static void drawDirectionalTimeGradient(
            float cx,
            float cy,
            DivisionState div,
            float scale,
            float kfBlend,
            float r,
            float g,
            float b,
            float centerAlpha,
            int segs) {
        if (div == null || scale <= 1e-5f || centerAlpha <= 0.002f) return;
        populateDirectionalTimeScratchCoords(cx, cy, div, scale, kfBlend);
        renderScratchDirectionalGradient(cx, cy, r, g, b, centerAlpha);
    }

    static void drawDirectionalTimeOutline(
            float cx,
            float cy,
            DivisionState div,
            float scale,
            float radScale,
            float r,
            float g,
            float b,
            float alpha,
            float lineWidth,
            int segs,
            boolean dashed) {
        if (div == null || scale <= 1e-5f || alpha <= 0.002f) return;
        GL11.glLineWidth(lineWidth);
        GL11.glColor4f(r, g, b, alpha);
        if (dashed) {
            GL11.glBegin(GL11.GL_LINES);
            for (int i = 0; i < 48; i += 2) {
                int i1 = (i + 1) % 48;
                float x0 = cx + (SCRATCH_TIME_OUTER_X[i] - cx) * radScale;
                float y0 = cy + (SCRATCH_TIME_OUTER_Y[i] - cy) * radScale;
                float x1 = cx + (SCRATCH_TIME_OUTER_X[i1] - cx) * radScale;
                float y1 = cy + (SCRATCH_TIME_OUTER_Y[i1] - cy) * radScale;
                GL11.glVertex2f(x0, y0);
                GL11.glVertex2f(x1, y1);
            }
            GL11.glEnd();
        } else {
            GL11.glBegin(GL11.GL_LINE_LOOP);
            for (int i = 0; i < 48; i++) {
                float x0 = cx + (SCRATCH_TIME_OUTER_X[i] - cx) * radScale;
                float y0 = cy + (SCRATCH_TIME_OUTER_Y[i] - cy) * radScale;
                GL11.glVertex2f(x0, y0);
            }
            GL11.glEnd();
        }
    }

    static void renderGroupSpaceCircles(
            CombatEngineAPI engine,
            BattleGroupState group,
            boolean isEnemy,
            boolean isAlly,
            float scale,
            float offsetX,
            float offsetY,
            float fade) {

        if (group == null) return;
        List<DivisionState> renderDivs = BattlefieldFirepowerEvaluator.getCachedUnitsForTsfcRendering(group);
        if (renderDivs.isEmpty()) return;
        float screenW = Global.getSettings() != null ? Global.getSettings().getScreenWidth() : 1920f;
        float screenH = Global.getSettings() != null ? Global.getSettings().getScreenHeight() : 1080f;
        FogOfWarAPI playerFog = engine.getFogOfWar(0);
        float now = engine.getTotalElapsedTime(false);

        for (DivisionState div : renderDivs) {
            if (!div.isCombatEffective()) continue;
            if (isEnemy && !BattlefieldFirepowerEvaluator.isEnemyDivisionVisibleStickyReadOnly(engine, div, playerFog)) continue;
            float kfBlend = BattlefieldFirepowerEvaluator.computeDivisionKeyframeBlendFactor(div, now);
            if (kfBlend < 0f) {
                if (div.tsfcKeyframesInitialized) continue; // > 2.0s old keyframe thrown into the bin
                kfBlend = 1.0f;
            }

            Vector2f cWorld = resolveLiveRenderDivisionCentroid(engine, div, isEnemy, playerFog);

            float interpInR = div.tsfcKeyframesInitialized
                    ? (div.prevSpaceInnerRadius + (div.spaceInnerRadius - div.prevSpaceInnerRadius) * kfBlend)
                    : div.spaceInnerRadius;
            float interpDomR = div.tsfcKeyframesInitialized
                    ? (div.prevSpaceDominatedRadius + (div.spaceDominatedRadius - div.prevSpaceDominatedRadius) * kfBlend)
                    : div.spaceDominatedRadius;
            float interpPotR = div.tsfcKeyframesInitialized
                    ? (div.prevSpacePotentialRadius + (div.spacePotentialRadius - div.prevSpacePotentialRadius) * kfBlend)
                    : div.spacePotentialRadius;
            float interpDomWeight = div.tsfcKeyframesInitialized
                    ? (div.prevSpaceDominanceWeight + (div.spaceDominanceWeight - div.prevSpaceDominanceWeight) * kfBlend)
                    : div.spaceDominanceWeight;

            float cx = offsetX + cWorld.x * scale;
            float cy = offsetY + cWorld.y * scale;
            float inRadPx = Math.max(14f, interpInR * scale);
            float domRadPx = Math.max(inRadPx + 8f, interpDomR * scale);
            float potRadPx = Math.max(domRadPx + 8f, interpPotR * scale);
            float spaceSlide = BattlefieldFirepowerEvaluator.computeDivisionSpaceSlidingOpacityScale(div, interpDomWeight);
            float visAlpha = (isEnemy && playerFog != null)
                    ? BattlefieldFirepowerEvaluator.getEnemyDivisionStickyVisibilityAlphaReadOnly(engine, div, playerFog)
                    : 1.0f;
            float spaceFade = fade * spaceSlide * visAlpha;

            float r, g, b;
            if (isEnemy) {
                r = 0.98f; g = 0.26f; b = 0.30f;
            } else if (isAlly) {
                r = 0.62f; g = 0.92f; b = 0.34f;
            } else {
                r = 0.20f; g = 0.78f; b = 0.96f;
            }

            if (isCircleVisibleOnScreen(cx, cy, potRadPx + 16f, screenW, screenH)) {
                // Tier 3 (Outer): Potentially Dominated Space given Time to maneuver (or air-wing sortie overhang on hangar stations)
                if (!BattlefieldFirepowerEvaluator.isStationBastionDivision(div) || interpPotR > interpDomR + 25f) {
                    drawDirectionalSpaceTierGradient(cx, cy, div, 2, scale, kfBlend, r, g, b, 0.095f * spaceFade);
                    drawDirectionalSpaceTierOutline(cx, cy, div, 2, scale, kfBlend, 1.0f, r, g, b, 0.24f * spaceFade, 1.15f, true);
                }

                // Tier 2 (Middle): Dominated Nearby Space (directional, non-circular, map-edge pinched)
                drawDirectionalSpaceTierGradient(cx, cy, div, 1, scale, kfBlend, r, g, b, 0.135f * spaceFade);
                drawDirectionalSpaceTierOutline(cx, cy, div, 1, scale, kfBlend, 1.0f, r, g, b, 0.38f * spaceFade, 1.40f, false);

                // Tier 1 (Inner Core): Directly Dominated Up Close Space (directional, non-circular, map-edge pinched)
                drawDirectionalSpaceTierGradient(cx, cy, div, 0, scale, kfBlend, r, g, b, 0.170f * spaceFade);
                drawDirectionalSpaceTierOutline(cx, cy, div, 0, scale, kfBlend, 1.0f, r, g, b, 0.52f * spaceFade, 1.60f, false);

                // Highlight Strongpoint (bastion) or Weak Point (seam) on the inner Space perimeter
                if (div.isStrongpoint) {
                    drawDirectionalSpaceTierOutline(cx, cy, div, 0, scale, kfBlend, 0.75f, 0.45f, 0.98f, 0.88f, 0.58f * spaceFade, 1.75f, false);
                } else if (div.isWeakPoint) {
                    drawDirectionalSpaceTierOutline(cx, cy, div, 0, scale, kfBlend, 0.82f, 1.00f, 0.75f, 0.22f, 0.60f * spaceFade, 1.75f, true);
                }
            }

            // Render airborne Strike Craft squadron permeable Space Zones of Control when deployed away from the carrier centroid.
            // Per Task F: Because warships can physically move through strike craft, strike craft do NOT render a solid
            // Tier-1 Inner Hull-Exclusion ring; they render only a dashed permeable outer Space contour.
            float sqSpacingScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalStationSpacingMult());
            for (ShipAPI s : div.getAliveMembers()) {
                List<com.fs.starfarer.api.combat.FighterWingAPI> wings = s.getAllWings();
                if (wings == null) continue;
                for (com.fs.starfarer.api.combat.FighterWingAPI wing : wings) {
                    ShipAPI wLead = BattlefieldFirepowerEvaluator.resolveAliveWingLeader(wing);
                    if (wLead == null) continue;
                    Vector2f sqLoc = BattlefieldFirepowerEvaluator.resolveSquadronLiveCentroid(wing, wLead, SCRATCH_SQUADRON_CENTROID);
                    if (BattlefieldFirepowerEvaluator.distance(sqLoc, cWorld) <= 320f * sqSpacingScale) continue;
                    if (isEnemy && playerFog != null && !BattlefieldFirepowerEvaluator.isEnemyShipVisibleStickyReadOnly(engine, wLead, playerFog)) continue;
                    float sqSpread = BattlefieldFirepowerEvaluator.computeSquadronSpreadRadius(wing, sqLoc);
                    float wx = offsetX + sqLoc.x * scale;
                    float wy = offsetY + sqLoc.y * scale;
                    float wDomPx = Math.max(12f, (480f * sqSpacingScale + sqSpread * 0.65f) * scale);
                    if (!isCircleVisibleOnScreen(wx, wy, wDomPx + 8f, screenW, screenH)) continue;
                    drawIncreasinglyTransparentCircle(wx, wy, wDomPx, r, g, b, 0.09f * spaceFade, 24);
                    drawCircleOutline(wx, wy, wDomPx, r, g, b, 0.32f * spaceFade, 1.15f, 24, true);
                }
            }
        }
    }

    static void renderGroupConvergenceLayer(
            CombatEngineAPI engine,
            BattleGroupState group,
            boolean isEnemy,
            boolean isAlly,
            float scale,
            float offsetX,
            float offsetY,
            float fade) {

        if (group == null) return;
        List<DivisionState> renderDivs = BattlefieldFirepowerEvaluator.getCachedUnitsForTsfcRendering(group);
        if (renderDivs.isEmpty()) return;
        float screenW = Global.getSettings() != null ? Global.getSettings().getScreenWidth() : 1920f;
        float screenH = Global.getSettings() != null ? Global.getSettings().getScreenHeight() : 1080f;
        FogOfWarAPI playerFog = engine.getFogOfWar(0);
        float now = engine.getTotalElapsedTime(false);

        for (DivisionState div : renderDivs) {
            if (!div.isCombatEffective()) continue;
            if (isEnemy && !BattlefieldFirepowerEvaluator.isEnemyDivisionVisibleStickyReadOnly(engine, div, playerFog)) continue;
            float kfBlend = BattlefieldFirepowerEvaluator.computeDivisionKeyframeBlendFactor(div, now);
            if (kfBlend < 0f) {
                if (div.tsfcKeyframesInitialized) continue; // > 2.0s old keyframe thrown into the bin
                kfBlend = 1.0f;
            }

            Vector2f cWorld = resolveLiveRenderDivisionCentroid(engine, div, isEnemy, playerFog);

            float interpFreeTimeR = div.tsfcKeyframesInitialized
                    ? (div.prevFreeTimeRadius + (div.freeTimeRadius - div.prevFreeTimeRadius) * kfBlend)
                    : div.freeTimeRadius;
            float interpDomR = div.tsfcKeyframesInitialized
                    ? (div.prevSpaceDominatedRadius + (div.spaceDominatedRadius - div.prevSpaceDominatedRadius) * kfBlend)
                    : div.spaceDominatedRadius;
            float interpConvScore = div.tsfcKeyframesInitialized
                    ? (div.prevConvergenceScore + (div.convergenceScore - div.prevConvergenceScore) * kfBlend)
                    : div.convergenceScore;

            float cx = offsetX + cWorld.x * scale;
            float cy = offsetY + cWorld.y * scale;
            // Read precomputed Convergence envelope radius (Time x Space x Firepower) from BFE periodic/10 Hz keyframes
            boolean isStationBastion = BattlefieldFirepowerEvaluator.isStationBastionDivision(div);
            float interpConvWorldRad = div.tsfcKeyframesInitialized
                    ? (div.prevConvergenceEnvelopeRadius + (div.convergenceEnvelopeRadius - div.prevConvergenceEnvelopeRadius) * kfBlend)
                    : div.convergenceEnvelopeRadius;
            float convWorldRad = (interpConvWorldRad > 1f)
                    ? interpConvWorldRad
                    : Math.max(240f, interpDomR);
            float radPx = Math.max(24f, convWorldRad * scale);
            float interpDomWeight = div.tsfcKeyframesInitialized
                    ? (div.prevSpaceDominanceWeight + (div.spaceDominanceWeight - div.prevSpaceDominanceWeight) * kfBlend)
                    : div.spaceDominanceWeight;
            float convSlide = isStationBastion
                    ? BattlefieldFirepowerEvaluator.computeDivisionSpaceSlidingOpacityScale(div, interpDomWeight)
                    : BattlefieldFirepowerEvaluator.computeDivisionTimeSlidingOpacityScale(div, interpFreeTimeR);
            float visAlpha = (isEnemy && playerFog != null)
                    ? BattlefieldFirepowerEvaluator.getEnemyDivisionStickyVisibilityAlphaReadOnly(engine, div, playerFog)
                    : 1.0f;
            float convFade = fade * convSlide * visAlpha;

            float r, g, b;
            if (isEnemy) {
                r = 1.00f; g = 0.34f; b = 0.58f;
            } else if (isAlly) {
                r = 0.68f; g = 0.96f; b = 0.52f;
            } else {
                // Tri-Tachyon / Alpha Core electric cyan-azure
                r = 0.38f; g = 0.92f; b = 1.00f;
            }

            boolean hasActiveConvergenceC2 = group.useConvergence || div.useConvergence;
            float activeBoost = hasActiveConvergenceC2 ? 1.22f : 0.88f;
            if (isCircleVisibleOnScreen(cx, cy, radPx + 16f, screenW, screenH)) {
                // Directional & map-edge-pinched 3-domain (Time + Space + Firepower) Convergence envelope
                drawDirectionalConvergenceEnvelope(
                        engine, cx, cy, cWorld, div, scale, kfBlend, r, g, b,
                        0.155f * convFade * activeBoost,
                        0.50f * convFade * activeBoost);

                // Render the iconic Convergence battle glyph: an inscribed triangle inside an inscribed square inside
                // the precomputed directional envelope using its interpolated minimum cardinal radius.
                // Full solid sacred geometry is highlighted when active Convergence C2 (Alpha Core / Abyssal) is online;
                // standard human units render a subtler harmonic lattice so active Convergence C2 stands out clearly.
                float glyphRadPx = (lastConvergenceMinDirectionalRadPx > 0f)
                        ? Math.max(18f, Math.min(radPx, lastConvergenceMinDirectionalRadPx))
                        : Math.max(18f, radPx);
                float sqHalf = glyphRadPx * 0.70710678f; // inscribed square half-side = R / sqrt(2)
                float glyphAlphaScale = hasActiveConvergenceC2 ? 1.0f : 0.55f;
                GL11.glLineWidth(hasActiveConvergenceC2 ? 1.45f : 1.15f);
                GL11.glColor4f(r, g, b, 0.44f * convFade * activeBoost * glyphAlphaScale);
                GL11.glBegin(GL11.GL_LINE_LOOP);
                GL11.glVertex2f(cx - sqHalf, cy - sqHalf);
                GL11.glVertex2f(cx + sqHalf, cy - sqHalf);
                GL11.glVertex2f(cx + sqHalf, cy + sqHalf);
                GL11.glVertex2f(cx - sqHalf, cy + sqHalf);
                GL11.glEnd();

                // Inscribed equilateral triangle inside the square
                GL11.glLineWidth(hasActiveConvergenceC2 ? 1.55f : 1.20f);
                GL11.glColor4f(r, g, b, 0.56f * convFade * activeBoost * glyphAlphaScale);
                GL11.glBegin(GL11.GL_LINE_LOOP);
                GL11.glVertex2f(cx, cy + sqHalf * 0.94f);
                GL11.glVertex2f(cx - sqHalf * 0.88f, cy - sqHalf * 0.78f);
                GL11.glVertex2f(cx + sqHalf * 0.88f, cy - sqHalf * 0.78f);
                GL11.glEnd();
            }

            // Phase-locked Convergence vector to focal point when targeting an enemy unit (both friendly units and
            // spotted enemy units with active Convergence C2 project their focal vector)
            if ((!isEnemy || hasActiveConvergenceC2) && interpConvScore > 1f
                    && (div.convergenceFocalPoint.x != 0f || div.convergenceFocalPoint.y != 0f)) {
                float focalWx = div.tsfcKeyframesInitialized
                        ? (div.prevConvergenceFocalPoint.x + (div.convergenceFocalPoint.x - div.prevConvergenceFocalPoint.x) * kfBlend)
                        : div.convergenceFocalPoint.x;
                float focalWy = div.tsfcKeyframesInitialized
                        ? (div.prevConvergenceFocalPoint.y + (div.convergenceFocalPoint.y - div.prevConvergenceFocalPoint.y) * kfBlend)
                        : div.convergenceFocalPoint.y;
                float fx = offsetX + focalWx * scale;
                float fy = offsetY + focalWy * scale;
                GL11.glLineWidth(1.50f);
                GL11.glColor4f(r, g, b, 0.50f * convFade * activeBoost);
                GL11.glBegin(GL11.GL_LINES);
                GL11.glVertex2f(cx, cy);
                GL11.glVertex2f(fx, fy);
                GL11.glEnd();
            }

            // Render compact Strike Craft Convergence glyphs on airborne fighter squadrons
            float sqSpacingScale = Math.max(1.0f, CombatPhysicsProfile.getGlobalStationSpacingMult());
            for (ShipAPI s : div.getAliveMembers()) {
                List<com.fs.starfarer.api.combat.FighterWingAPI> wings = s.getAllWings();
                if (wings == null) continue;
                for (com.fs.starfarer.api.combat.FighterWingAPI wing : wings) {
                    ShipAPI wLead = BattlefieldFirepowerEvaluator.resolveAliveWingLeader(wing);
                    if (wLead == null) continue;
                    Vector2f sqLoc = BattlefieldFirepowerEvaluator.resolveSquadronLiveCentroid(wing, wLead, SCRATCH_SQUADRON_CENTROID);
                    if (BattlefieldFirepowerEvaluator.distance(sqLoc, cWorld) <= 320f * sqSpacingScale) continue;
                    if (isEnemy && playerFog != null && !BattlefieldFirepowerEvaluator.isEnemyShipVisibleStickyReadOnly(engine, wLead, playerFog)) continue;
                    float sqSpread = BattlefieldFirepowerEvaluator.computeSquadronSpreadRadius(wing, sqLoc);
                    float wx = offsetX + sqLoc.x * scale;
                    float wy = offsetY + sqLoc.y * scale;
                    float wRadPx = Math.max(12f, (380f * sqSpacingScale + sqSpread * 0.65f) * scale);
                    if (!isCircleVisibleOnScreen(wx, wy, wRadPx + 8f, screenW, screenH)) continue;
                    float wSq = wRadPx * 0.70710678f;
                    drawCircleOutline(wx, wy, wRadPx, r, g, b, 0.42f * convFade * activeBoost, 1.20f, 28, false);
                    GL11.glLineWidth(1.10f);
                    GL11.glColor4f(r, g, b, 0.38f * convFade * activeBoost);
                    GL11.glBegin(GL11.GL_LINE_LOOP);
                    GL11.glVertex2f(wx - wSq, wy - wSq);
                    GL11.glVertex2f(wx + wSq, wy - wSq);
                    GL11.glVertex2f(wx + wSq, wy + wSq);
                    GL11.glVertex2f(wx - wSq, wy + wSq);
                    GL11.glEnd();
                    GL11.glBegin(GL11.GL_LINE_LOOP);
                    GL11.glVertex2f(wx, wy + wSq * 0.94f);
                    GL11.glVertex2f(wx - wSq * 0.88f, wy - wSq * 0.78f);
                    GL11.glVertex2f(wx + wSq * 0.88f, wy - wSq * 0.78f);
                    GL11.glEnd();
                }
            }
        }
    }

    private static DivisionState lastSpaceScratchDiv = null;
    private static int lastSpaceScratchTier = -1;
    private static float lastSpaceScratchCx = Float.NaN;
    private static float lastSpaceScratchCy = Float.NaN;
    private static float lastSpaceScratchScale = Float.NaN;
    private static float lastSpaceScratchKfBlend = Float.NaN;
    private static float lastConvergenceMinDirectionalRadPx = -1f;

    static void populateDirectionalSpaceScratchCoords(float cx, float cy, DivisionState div, int tier, float scale) {
        populateDirectionalSpaceScratchCoords(cx, cy, div, tier, scale, 1.0f);
    }

    static void populateDirectionalSpaceScratchCoords(float cx, float cy, DivisionState div, int tier, float scale, float kfBlend) {
        if (div == lastSpaceScratchDiv
                && tier == lastSpaceScratchTier
                && Math.abs(cx - lastSpaceScratchCx) < 1e-3f
                && Math.abs(cy - lastSpaceScratchCy) < 1e-3f
                && Math.abs(scale - lastSpaceScratchScale) < 1e-6f
                && Math.abs(kfBlend - lastSpaceScratchKfBlend) < 1e-4f) {
            return;
        }
        lastSpaceScratchDiv = div;
        lastSpaceScratchTier = tier;
        lastSpaceScratchCx = cx;
        lastSpaceScratchCy = cy;
        lastSpaceScratchScale = scale;
        lastSpaceScratchKfBlend = kfBlend;
        boolean init = div.directionalSpaceInitialized;
        boolean hasKf = div.tsfcKeyframesInitialized && kfBlend < 0.999f;
        float fallbackWorldR;
        if (tier == 0) {
            float inR = hasKf ? (div.prevSpaceInnerRadius + (div.spaceInnerRadius - div.prevSpaceInnerRadius) * kfBlend) : div.spaceInnerRadius;
            fallbackWorldR = Math.max(100f, inR);
        } else if (tier == 1) {
            float domR = hasKf ? (div.prevSpaceDominatedRadius + (div.spaceDominatedRadius - div.prevSpaceDominatedRadius) * kfBlend) : div.spaceDominatedRadius;
            fallbackWorldR = Math.max(200f, domR);
        } else {
            float potR = hasKf ? (div.prevSpacePotentialRadius + (div.spacePotentialRadius - div.prevSpacePotentialRadius) * kfBlend) : div.spacePotentialRadius;
            fallbackWorldR = Math.max(300f, potR);
        }
        float[] src = (tier == 0)
                ? div.directionalSpaceInnerRadii
                : ((tier == 1) ? div.directionalSpaceDominatedRadii : div.directionalSpacePotentialRadii);
        float[] prevSrc = (tier == 0)
                ? div.prevDirectionalSpaceInnerRadii
                : ((tier == 1) ? div.prevDirectionalSpaceDominatedRadii : div.prevDirectionalSpacePotentialRadii);
        for (int i = 0; i < 48; i++) {
            float worldR;
            if (!init || src == null) {
                worldR = fallbackWorldR;
            } else {
                int s0 = i >> 1;
                float r0 = (hasKf && prevSrc != null)
                        ? (prevSrc[s0] + (src[s0] - prevSrc[s0]) * kfBlend)
                        : src[s0];
                if ((i & 1) == 0) {
                    worldR = r0;
                } else {
                    int s1 = (s0 + 1) % DivisionState.TIME_DIRECTIONS;
                    float r1 = (hasKf && prevSrc != null)
                            ? (prevSrc[s1] + (src[s1] - prevSrc[s1]) * kfBlend)
                            : src[s1];
                    worldR = 0.5f * (r0 + r1);
                }
            }
            float outerRadPx = Math.max(12f, worldR * scale);
            float midRadPx = outerRadPx * 0.55f;
            float cos = UNIT_COS_48[i];
            float sin = UNIT_SIN_48[i];
            SCRATCH_TIME_OUTER_X[i] = cx + cos * outerRadPx;
            SCRATCH_TIME_OUTER_Y[i] = cy + sin * outerRadPx;
            SCRATCH_TIME_MID_X[i] = cx + cos * midRadPx;
            SCRATCH_TIME_MID_Y[i] = cy + sin * midRadPx;
        }
    }

    static void drawDirectionalSpaceTierGradient(
            float cx,
            float cy,
            DivisionState div,
            int tier,
            float scale,
            float r,
            float g,
            float b,
            float centerAlpha) {
        drawDirectionalSpaceTierGradient(cx, cy, div, tier, scale, 1.0f, r, g, b, centerAlpha);
    }

    static void drawDirectionalSpaceTierGradient(
            float cx,
            float cy,
            DivisionState div,
            int tier,
            float scale,
            float kfBlend,
            float r,
            float g,
            float b,
            float centerAlpha) {
        if (div == null || scale <= 1e-5f || centerAlpha <= 0.002f) return;
        populateDirectionalSpaceScratchCoords(cx, cy, div, tier, scale, kfBlend);
        renderScratchDirectionalGradient(cx, cy, r, g, b, centerAlpha);
    }

    static void drawDirectionalSpaceTierOutline(
            float cx,
            float cy,
            DivisionState div,
            int tier,
            float scale,
            float radScale,
            float r,
            float g,
            float b,
            float alpha,
            float lineWidth,
            boolean dashed) {
        drawDirectionalSpaceTierOutline(cx, cy, div, tier, scale, 1.0f, radScale, r, g, b, alpha, lineWidth, dashed);
    }

    static void drawDirectionalSpaceTierOutline(
            float cx,
            float cy,
            DivisionState div,
            int tier,
            float scale,
            float kfBlend,
            float radScale,
            float r,
            float g,
            float b,
            float alpha,
            float lineWidth,
            boolean dashed) {
        if (div == null || scale <= 1e-5f || alpha <= 0.002f) return;
        populateDirectionalSpaceScratchCoords(cx, cy, div, tier, scale, kfBlend);
        drawDirectionalTimeOutline(cx, cy, div, scale, radScale, r, g, b, alpha, lineWidth, 48, dashed);
    }

    static void drawDirectionalConvergenceEnvelope(
            CombatEngineAPI engine,
            float cx,
            float cy,
            Vector2f cWorld,
            DivisionState div,
            float scale,
            float r,
            float g,
            float b,
            float centerAlpha,
            float outlineAlpha) {
        drawDirectionalConvergenceEnvelope(engine, cx, cy, cWorld, div, scale, 1.0f, r, g, b, centerAlpha, outlineAlpha);
    }

    static void drawDirectionalConvergenceEnvelope(
            CombatEngineAPI engine,
            float cx,
            float cy,
            Vector2f cWorld,
            DivisionState div,
            float scale,
            float kfBlend,
            float r,
            float g,
            float b,
            float centerAlpha,
            float outlineAlpha) {
        if (div == null || scale <= 1e-5f) return;
        lastSpaceScratchDiv = null;
        boolean init = div.directionalConvergenceInitialized;
        boolean hasKf = div.tsfcKeyframesInitialized && kfBlend < 0.999f;
        float fallbackConvR = hasKf
                ? (div.prevConvergenceEnvelopeRadius + (div.convergenceEnvelopeRadius - div.prevConvergenceEnvelopeRadius) * kfBlend)
                : div.convergenceEnvelopeRadius;
        if (fallbackConvR <= 1f) {
            float fallbackDomR = hasKf
                    ? (div.prevSpaceDominatedRadius + (div.spaceDominatedRadius - div.prevSpaceDominatedRadius) * kfBlend)
                    : div.spaceDominatedRadius;
            fallbackConvR = Math.max(240f, fallbackDomR);
        }
        float[] src = div.directionalConvergenceRadii;
        float[] prevSrc = div.prevDirectionalConvergenceRadii;
        float minCardinalRadPx = Float.MAX_VALUE;
        for (int i = 0; i < 48; i++) {
            float worldR;
            if (!init || src == null) {
                worldR = fallbackConvR;
            } else {
                int s0 = i >> 1;
                float r0 = (hasKf && prevSrc != null)
                        ? (prevSrc[s0] + (src[s0] - prevSrc[s0]) * kfBlend)
                        : src[s0];
                if ((i & 1) == 0) {
                    worldR = r0;
                } else {
                    int s1 = (s0 + 1) % DivisionState.TIME_DIRECTIONS;
                    float r1 = (hasKf && prevSrc != null)
                            ? (prevSrc[s1] + (src[s1] - prevSrc[s1]) * kfBlend)
                            : src[s1];
                    worldR = 0.5f * (r0 + r1);
                }
            }
            float cos = UNIT_COS_48[i];
            float sin = UNIT_SIN_48[i];
            float outerRadPx = Math.max(16f, worldR * scale);
            if ((i % 12) == 0 && outerRadPx < minCardinalRadPx) {
                minCardinalRadPx = outerRadPx;
            }
            float midRadPx = outerRadPx * 0.55f;
            SCRATCH_TIME_OUTER_X[i] = cx + cos * outerRadPx;
            SCRATCH_TIME_OUTER_Y[i] = cy + sin * outerRadPx;
            SCRATCH_TIME_MID_X[i] = cx + cos * midRadPx;
            SCRATCH_TIME_MID_Y[i] = cy + sin * midRadPx;
        }
        float precompMinCardinal = hasKf
                ? (div.prevConvergenceMinCardinalRadius + (div.convergenceMinCardinalRadius - div.prevConvergenceMinCardinalRadius) * kfBlend)
                : div.convergenceMinCardinalRadius;
        if (minCardinalRadPx < Float.MAX_VALUE) {
            lastConvergenceMinDirectionalRadPx = minCardinalRadPx;
        } else if (precompMinCardinal > 1f) {
            lastConvergenceMinDirectionalRadPx = Math.max(16f, precompMinCardinal * scale);
        } else {
            lastConvergenceMinDirectionalRadPx = -1f;
        }
        renderScratchDirectionalGradient(cx, cy, r, g, b, centerAlpha);

        drawDirectionalTimeOutline(cx, cy, div, scale, 1.0f, r, g, b, outlineAlpha, 1.5f, 48, false);
    }

    static void drawIncreasinglyTransparentCircle(
            float cx, float cy, float radiusPx, float r, float g, float b, float centerAlpha, int segs) {
        if (radiusPx <= 1f || centerAlpha <= 0.002f) return;
        float midRad = radiusPx * 0.55f;
        float midAlpha = centerAlpha * 0.48f;
        boolean highGfx = DivisionAISettings.isTsfcHighGraphics();
        float[] cosTab;
        float[] sinTab;
        if (segs <= 28) {
            cosTab = highGfx ? UNIT_COS_36 : UNIT_COS_24;
            sinTab = highGfx ? UNIT_SIN_36 : UNIT_SIN_24;
        } else {
            cosTab = highGfx ? UNIT_COS_48 : UNIT_COS_36;
            sinTab = highGfx ? UNIT_SIN_48 : UNIT_SIN_36;
        }
        int n = cosTab.length;

        // Inner core to mid band
        GL11.glBegin(GL11.GL_TRIANGLE_FAN);
        GL11.glColor4f(r, g, b, centerAlpha);
        GL11.glVertex2f(cx, cy);
        GL11.glColor4f(r, g, b, midAlpha);
        for (int i = 0; i <= n; i++) {
            int idx = (i == n) ? 0 : i;
            GL11.glVertex2f(cx + cosTab[idx] * midRad, cy + sinTab[idx] * midRad);
        }
        GL11.glEnd();

        // Mid band fading smoothly to 0.0 alpha at outer perimeter
        GL11.glBegin(GL11.GL_QUAD_STRIP);
        for (int i = 0; i <= n; i++) {
            int idx = (i == n) ? 0 : i;
            float cos = cosTab[idx];
            float sin = sinTab[idx];
            GL11.glColor4f(r, g, b, midAlpha);
            GL11.glVertex2f(cx + cos * midRad, cy + sin * midRad);
            GL11.glColor4f(r, g, b, 0.0f);
            GL11.glVertex2f(cx + cos * radiusPx, cy + sin * radiusPx);
        }
        GL11.glEnd();
    }

    static void drawCircleOutline(
            float cx, float cy, float radiusPx, float r, float g, float b, float alpha,
            float lineWidth, int segs, boolean dashed) {
        if (radiusPx <= 1f || alpha <= 0.002f) return;
        boolean highGfx = DivisionAISettings.isTsfcHighGraphics();
        float[] cosTab;
        float[] sinTab;
        if (segs <= 28) {
            cosTab = highGfx ? UNIT_COS_36 : UNIT_COS_24;
            sinTab = highGfx ? UNIT_SIN_36 : UNIT_SIN_24;
        } else {
            cosTab = highGfx ? UNIT_COS_48 : UNIT_COS_36;
            sinTab = highGfx ? UNIT_SIN_48 : UNIT_SIN_36;
        }
        int n = cosTab.length;

        GL11.glLineWidth(lineWidth);
        GL11.glColor4f(r, g, b, alpha);
        if (dashed) {
            GL11.glBegin(GL11.GL_LINES);
            for (int i = 0; i < n; i += 2) {
                int i1 = (i + 1) % n;
                GL11.glVertex2f(cx + cosTab[i] * radiusPx, cy + sinTab[i] * radiusPx);
                GL11.glVertex2f(cx + cosTab[i1] * radiusPx, cy + sinTab[i1] * radiusPx);
            }
            GL11.glEnd();
        } else {
            GL11.glBegin(GL11.GL_LINE_LOOP);
            for (int i = 0; i < n; i++) {
                GL11.glVertex2f(cx + cosTab[i] * radiusPx, cy + sinTab[i] * radiusPx);
            }
            GL11.glEnd();
        }
    }

    private static final Vector2f SCRATCH_LIVE_DIV_CENTROID = new Vector2f();
    private static final Map<String, Vector2f> uiSmoothedEnemyCentroidByDivId = new HashMap<>();

    /**
     * Strictly read-only FoW-filtered visible centroid lookup for 60 Hz Warroom rendering:
     * never writes {@code enemyShipLastSeenTimeById} or any tactical model state.
     */
    private static Vector2f resolveVisibleCentroidReadOnly(
            CombatEngineAPI engine,
            int observerSide,
            DivisionState div) {
        if (div == null) return new Vector2f(0f, 0f);
        if (observerSide == div.side || engine == null) return div.centroid;
        FogOfWarAPI fog = engine.getFogOfWar(observerSide);
        if (fog == null) return div.centroid;
        float sumX = 0f;
        float sumY = 0f;
        int count = 0;
        List<ShipAPI> members = div.members;
        for (int i = 0, n = members.size(); i < n; i++) {
            ShipAPI s = members.get(i);
            if (s != null && s.isAlive() && !s.isHulk() && !s.isExpired()
                    && BattlefieldFirepowerEvaluator.isShipVisibleStickyForSideReadOnly(engine, observerSide, s)
                    && s.getLocation() != null) {
                sumX += s.getLocation().x;
                sumY += s.getLocation().y;
                count++;
            }
        }
        return (count > 0) ? new Vector2f(sumX / count, sumY / count) : div.centroid;
    }

    /**
     * Resolves a frame-accurate 60+ FPS world-space centroid for {@code div} directly from its live member ship
     * locations so Time, Space, Convergence, and Cordon overlays glide smoothly with moving ships every frame
     * rather than stepping only on telemetry ticks. Strictly read-only with respect to tactical/BFE state.
     */
    static Vector2f resolveLiveRenderDivisionCentroid(
            CombatEngineAPI engine,
            DivisionState div,
            boolean isEnemy,
            FogOfWarAPI playerFog) {
        if (div == null) return SCRATCH_LIVE_DIV_CENTROID;
        if (isEnemy) {
            float sx = 0f;
            float sy = 0f;
            int count = 0;
            List<ShipAPI> members = div.members;
            for (int i = 0, n = members.size(); i < n; i++) {
                ShipAPI s = members.get(i);
                if (s != null && BattlefieldFirepowerEvaluator.isEnemyShipVisibleStickyReadOnly(engine, s, playerFog)
                        && s.getLocation() != null) {
                    sx += s.getLocation().x;
                    sy += s.getLocation().y;
                    count++;
                }
            }
            Vector2f raw;
            if (count > 0) {
                SCRATCH_LIVE_DIV_CENTROID.set(sx / count, sy / count);
                raw = SCRATCH_LIVE_DIV_CENTROID;
            } else {
                raw = resolveVisibleCentroidReadOnly(engine, 0, div);
            }
            if (div.id == null) return raw;
            Vector2f prev = uiSmoothedEnemyCentroidByDivId.get(div.id);
            if (prev == null || BattlefieldFirepowerEvaluator.distance(prev, raw) > 1200f) {
                Vector2f copy = new Vector2f(raw.x, raw.y);
                uiSmoothedEnemyCentroidByDivId.put(div.id, copy);
                return copy;
            }
            prev.set(prev.x * 0.80f + raw.x * 0.20f, prev.y * 0.80f + raw.y * 0.20f);
            return prev;
        }
        List<ShipAPI> alive = div.getAliveMembers();
        if (alive == null || alive.isEmpty()) {
            return div.centroid;
        }
        float cx = 0f;
        float cy = 0f;
        float wSum = 0f;
        for (int i = 0, n = alive.size(); i < n; i++) {
            ShipAPI s = alive.get(i);
            if (s == null || s.getLocation() == null) continue;
            if (div.detachedStragglerIds.contains(s.getId()) && div.coreMemberCount >= 1) continue;
            ShipFirepowerRose mRose = BattlefieldFirepowerEvaluator.getRoseForShip(s);
            float baseW = (mRose != null && mRose.cachedIntrinsicTsfMass > 0f)
                    ? mRose.cachedIntrinsicTsfMass
                    : Math.max(1f, ShipCapabilityProfile.defaultStrengthForHull(s.getHullSize()));
            float w = (DivisionState.isShipUnable(s) && div.ableMemberCount > 0) ? (baseW * 0.12f) : baseW;
            cx += s.getLocation().x * w;
            cy += s.getLocation().y * w;
            wSum += w;
        }
        if (wSum > 0f) {
            SCRATCH_LIVE_DIV_CENTROID.set(cx / wSum, cy / wSum);
            return SCRATCH_LIVE_DIV_CENTROID;
        }
        return div.centroid;
    }

    static void renderSingleShipFirepowerRose(
            ShipFirepowerRose rose,
            ShipAPI ship,
            boolean isEnemy,
            boolean isAlly,
            float scale,
            float offsetX,
            float offsetY,
            float fade) {
        renderSingleShipFirepowerRose(null, rose, ship, isEnemy, isAlly, scale, offsetX, offsetY, fade, 1.0f);
    }

    static void renderSingleShipFirepowerRose(
            ShipFirepowerRose rose,
            ShipAPI ship,
            boolean isEnemy,
            boolean isAlly,
            float scale,
            float offsetX,
            float offsetY,
            float fade,
            float kfBlend) {
        renderSingleShipFirepowerRose(null, rose, ship, isEnemy, isAlly, scale, offsetX, offsetY, fade, kfBlend);
    }

    static void renderSingleShipFirepowerRose(
            CombatEngineAPI engine,
            ShipFirepowerRose rose,
            ShipAPI ship,
            boolean isEnemy,
            boolean isAlly,
            float scale,
            float offsetX,
            float offsetY,
            float fade,
            float kfBlend) {
        renderSingleShipFirepowerRose(engine, rose, ship, isEnemy, isAlly, scale, offsetX, offsetY, fade, kfBlend, null, -1f);
    }

    static void renderSingleShipFirepowerRose(
            CombatEngineAPI engine,
            ShipFirepowerRose rose,
            ShipAPI ship,
            boolean isEnemy,
            boolean isAlly,
            float scale,
            float offsetX,
            float offsetY,
            float fade,
            float kfBlend,
            Vector2f precomputedUnitWorldLoc,
            float precomputedSquadronSpreadWorld) {

        boolean isSquadron = ship != null && ship.isFighter() && ship.getWing() != null;
        Vector2f unitWorldLoc = (precomputedUnitWorldLoc != null)
                ? precomputedUnitWorldLoc
                : (isSquadron
                        ? BattlefieldFirepowerEvaluator.resolveSquadronLiveCentroid(ship.getWing(), ship, SCRATCH_SQUADRON_CENTROID)
                        : ship.getLocation());
        float squadronSpreadWorld = (precomputedSquadronSpreadWorld >= 0f)
                ? precomputedSquadronSpreadWorld
                : (isSquadron
                        ? BattlefieldFirepowerEvaluator.computeSquadronSpreadRadius(ship.getWing(), unitWorldLoc)
                        : 0f);
        float cx = offsetX + unitWorldLoc.x * scale;
        float cy = offsetY + unitWorldLoc.y * scale;
        float physHullRad = CombatPhysicsProfile.resolvePhysicalHullRadius(ship);
        float baseShipRadWorld = Math.max(80f, physHullRad * 0.55f + squadronSpreadWorld * 0.85f);
        float baseShipRadPx = Math.max(4f, baseShipRadWorld * scale);

        // Color palette by side & horizon:
        // Friendly: Cool Tactical Cyan/Teal (Sustained), Bright Sky-Cyan (Short DoT), Electric Gold-White (Alpha)
        // Enemy: Warm Crimson-Red (Sustained), Amber-Orange (Short DoT), Hot Magenta-Gold (Alpha)
        float sustR, sustG, sustB;
        float shortR, shortG, shortB;
        float alphaR, alphaG, alphaB;

        if (isEnemy) {
            sustR = 1.00f; sustG = 0.24f; sustB = 0.18f;
            shortR = 1.00f; shortG = 0.52f; shortB = 0.14f;
            alphaR = 1.00f; alphaG = 0.82f; alphaB = 0.25f;
        } else if (isAlly) {
            sustR = 0.65f; sustG = 0.88f; sustB = 0.28f;
            shortR = 0.85f; shortG = 0.96f; shortB = 0.42f;
            alphaR = 1.00f; alphaG = 0.92f; alphaB = 0.55f;
        } else {
            sustR = 0.12f; sustG = 0.72f; sustB = 0.96f;
            shortR = 0.28f; shortG = 0.92f; shortB = 1.00f;
            alphaR = 0.75f; alphaG = 0.98f; alphaB = 1.00f;
        }

        boolean hasKf = kfBlend < 0.999f;
        float interpReadiness = hasKf
                ? (rose.prevReadinessMult + (rose.liveReadinessMult - rose.prevReadinessMult) * kfBlend)
                : rose.liveReadinessMult;
        float interpPeakSust = hasKf
                ? (rose.prevPeakSustained + (rose.peakSectorSustained - rose.prevPeakSustained) * kfBlend)
                : rose.peakSectorSustained;
        float interpPeakShort = hasKf
                ? (rose.prevPeakShortDot + (rose.peakSectorShortDot - rose.prevPeakShortDot) * kfBlend)
                : rose.peakSectorShortDot;
        float interpPeakAlpha = hasKf
                ? (rose.prevPeakAlpha + (rose.peakSectorAlpha - rose.prevPeakAlpha) * kfBlend)
                : rose.peakSectorAlpha;

        float dmgWeight = BattlefieldFirepowerEvaluator.clampVal(rose.potentialDamageWeight, 0.38f, 1.32f);
        // Sliding opacity based on the highest seen firepower values in the battle + active fleet density attenuation
        float slidingOpacityScale = BattlefieldFirepowerEvaluator.computeShipSlidingOpacityScale(
                rose, interpPeakSust, interpPeakShort, interpPeakAlpha);
        float readinessMod = 0.65f + 0.35f * Math.max(0.25f, interpReadiness);
        float readinessFade = readinessMod
                * fade
                * slidingOpacityScale;
        float contourFade = (0.72f + 0.28f * Math.max(0.30f, interpReadiness))
                * fade
                * (0.68f + 0.32f * slidingOpacityScale);

        // Normalize sector intensity against the ship's own directional peak + a modest class baseline
        // (never against battleMax*, which would shrink smaller ships' weapon range envelopes inside their hull sprites
        // when heavy reinforcements or bomber wings arrive!)
        float normSust = Math.max(95f, interpPeakSust * 0.72f + 220f * 0.28f);
        float normShort = Math.max(120f, interpPeakShort * 0.72f + 300f * 0.28f);
        float normAlpha = Math.max(185f, interpPeakAlpha * 0.72f + 500f * 0.28f);

        float[] sustX = SCRATCH_SUST_X;
        float[] sustY = SCRATCH_SUST_Y;
        float[] shortX = SCRATCH_SHORT_X;
        float[] shortY = SCRATCH_SHORT_Y;
        float[] alphaX = SCRATCH_ALPHA_X;
        float[] alphaY = SCRATCH_ALPHA_Y;
        float[] pdX = SCRATCH_PD_X;
        float[] pdY = SCRATCH_PD_Y;
        boolean[] pdActive = SCRATCH_PD_ACTIVE;
        boolean hasPd = false;

        boolean highGfx = DivisionAISettings.isTsfcHighGraphics();
        int contourSteps = highGfx ? HIGH_CONTOUR_STEPS : LOW_CONTOUR_STEPS;
        float[] relCosTab = highGfx ? UNIT_COS_72 : UNIT_COS_48;
        float[] relSinTab = highGfx ? UNIT_SIN_72 : UNIT_SIN_48;

        float interpFacingDeg;
        if (isSquadron) {
            interpFacingDeg = BattlefieldFirepowerEvaluator.resolveSquadronMeanFacingDeg(ship.getWing(), ship);
        } else if (ship != null && ship.getLocation() != null) {
            interpFacingDeg = ship.getFacing();
        } else {
            interpFacingDeg = rose.getInterpolatedFacingDeg(kfBlend);
        }
        float cosF = CombatPhysicsProfile.fastCosDeg(interpFacingDeg);
        float sinF = CombatPhysicsProfile.fastSinDeg(interpFacingDeg);

        CombatEngineAPI activeEng = (engine != null)
                ? engine
                : BattlefieldFirepowerEvaluator.lastRoseUpdateEngine;

        for (int i = 0; i < contourSteps; i++) {
            float relCos = relCosTab[i];
            float relSin = relSinTab[i];
            float cos = cosF * relCos - sinF * relSin;
            float sin = sinF * relCos + cosF * relSin;

            float genReachWorld, sustReachWorld, shortReachWorld, alphaReachWorld;
            float sustVal, shortVal, alphaVal, pdReachWorld, pdVal;
            if (highGfx) {
                float relDeg = i * (360f / HIGH_CONTOUR_STEPS);
                if (hasKf) {
                    genReachWorld = ShipFirepowerRose.sampleInterpolatedRangeArrayAtRelAngle(rose.prevGeneralRange, rose.generalRange, kfBlend, relDeg);
                    sustReachWorld = ShipFirepowerRose.sampleInterpolatedRangeArrayAtRelAngle(rose.prevSustainedRange, rose.sustainedRange, kfBlend, relDeg);
                    shortReachWorld = ShipFirepowerRose.sampleInterpolatedRangeArrayAtRelAngle(rose.prevShortRange, rose.shortRange, kfBlend, relDeg);
                    alphaReachWorld = ShipFirepowerRose.sampleInterpolatedRangeArrayAtRelAngle(rose.prevAlphaRange, rose.alphaRange, kfBlend, relDeg);
                    sustVal = ShipFirepowerRose.sampleInterpolatedArrayAtRelAngle(rose.prevSustainedDot, rose.sustainedDot, kfBlend, relDeg);
                    shortVal = ShipFirepowerRose.sampleInterpolatedArrayAtRelAngle(rose.prevShortDot, rose.shortDot, kfBlend, relDeg);
                    alphaVal = ShipFirepowerRose.sampleInterpolatedArrayAtRelAngle(rose.prevAlpha, rose.alpha, kfBlend, relDeg);
                    pdReachWorld = ShipFirepowerRose.sampleInterpolatedRangeArrayAtRelAngle(rose.prevPdRange, rose.pdRange, kfBlend, relDeg);
                    pdVal = ShipFirepowerRose.sampleInterpolatedArrayAtRelAngle(rose.prevPdScore, rose.pdScore, kfBlend, relDeg);
                } else {
                    genReachWorld = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.generalRange, relDeg);
                    sustReachWorld = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.sustainedRange, relDeg);
                    shortReachWorld = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.shortRange, relDeg);
                    alphaReachWorld = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.alphaRange, relDeg);
                    sustVal = ShipFirepowerRose.sampleArrayAtRelAngle(rose.sustainedDot, relDeg);
                    shortVal = ShipFirepowerRose.sampleArrayAtRelAngle(rose.shortDot, relDeg);
                    alphaVal = ShipFirepowerRose.sampleArrayAtRelAngle(rose.alpha, relDeg);
                    pdReachWorld = ShipFirepowerRose.sampleRangeArrayAtRelAngle(rose.pdRange, relDeg);
                    pdVal = ShipFirepowerRose.sampleArrayAtRelAngle(rose.pdScore, relDeg);
                }
            } else {
                int s0 = i >> 1;
                float g0 = hasKf ? (rose.prevGeneralRange[s0] + (rose.generalRange[s0] - rose.prevGeneralRange[s0]) * kfBlend) : rose.generalRange[s0];
                float suR0 = hasKf ? (rose.prevSustainedRange[s0] + (rose.sustainedRange[s0] - rose.prevSustainedRange[s0]) * kfBlend) : rose.sustainedRange[s0];
                float shR0 = hasKf ? (rose.prevShortRange[s0] + (rose.shortRange[s0] - rose.prevShortRange[s0]) * kfBlend) : rose.shortRange[s0];
                float alR0 = hasKf ? (rose.prevAlphaRange[s0] + (rose.alphaRange[s0] - rose.prevAlphaRange[s0]) * kfBlend) : rose.alphaRange[s0];
                float suV0 = hasKf ? (rose.prevSustainedDot[s0] + (rose.sustainedDot[s0] - rose.prevSustainedDot[s0]) * kfBlend) : rose.sustainedDot[s0];
                float shV0 = hasKf ? (rose.prevShortDot[s0] + (rose.shortDot[s0] - rose.prevShortDot[s0]) * kfBlend) : rose.shortDot[s0];
                float alV0 = hasKf ? (rose.prevAlpha[s0] + (rose.alpha[s0] - rose.prevAlpha[s0]) * kfBlend) : rose.alpha[s0];
                float pdR0 = hasKf ? (rose.prevPdRange[s0] + (rose.pdRange[s0] - rose.prevPdRange[s0]) * kfBlend) : rose.pdRange[s0];
                float pdV0 = hasKf ? (rose.prevPdScore[s0] + (rose.pdScore[s0] - rose.prevPdScore[s0]) * kfBlend) : rose.pdScore[s0];
                if ((i & 1) == 0) {
                    genReachWorld = g0;
                    sustReachWorld = suR0;
                    shortReachWorld = shR0;
                    alphaReachWorld = alR0;
                    sustVal = suV0;
                    shortVal = shV0;
                    alphaVal = alV0;
                    pdReachWorld = pdR0;
                    pdVal = pdV0;
                } else {
                    int s1 = (s0 + 1) % BattlefieldFirepowerEvaluator.NUM_SECTORS;
                    float g1 = hasKf ? (rose.prevGeneralRange[s1] + (rose.generalRange[s1] - rose.prevGeneralRange[s1]) * kfBlend) : rose.generalRange[s1];
                    float suR1 = hasKf ? (rose.prevSustainedRange[s1] + (rose.sustainedRange[s1] - rose.prevSustainedRange[s1]) * kfBlend) : rose.sustainedRange[s1];
                    float shR1 = hasKf ? (rose.prevShortRange[s1] + (rose.shortRange[s1] - rose.prevShortRange[s1]) * kfBlend) : rose.shortRange[s1];
                    float alR1 = hasKf ? (rose.prevAlphaRange[s1] + (rose.alphaRange[s1] - rose.prevAlphaRange[s1]) * kfBlend) : rose.alphaRange[s1];
                    float suV1 = hasKf ? (rose.prevSustainedDot[s1] + (rose.sustainedDot[s1] - rose.prevSustainedDot[s1]) * kfBlend) : rose.sustainedDot[s1];
                    float shV1 = hasKf ? (rose.prevShortDot[s1] + (rose.shortDot[s1] - rose.prevShortDot[s1]) * kfBlend) : rose.shortDot[s1];
                    float alV1 = hasKf ? (rose.prevAlpha[s1] + (rose.alpha[s1] - rose.prevAlpha[s1]) * kfBlend) : rose.alpha[s1];
                    float pdR1 = hasKf ? (rose.prevPdRange[s1] + (rose.pdRange[s1] - rose.prevPdRange[s1]) * kfBlend) : rose.pdRange[s1];
                    float pdV1 = hasKf ? (rose.prevPdScore[s1] + (rose.pdScore[s1] - rose.prevPdScore[s1]) * kfBlend) : rose.pdScore[s1];
                    genReachWorld = (g0 > 10f && g1 <= 10f) ? g0 : ((g1 > 10f && g0 <= 10f) ? g1 : 0.5f * (g0 + g1));
                    sustReachWorld = (suR0 > 10f && suR1 <= 10f) ? suR0 : ((suR1 > 10f && suR0 <= 10f) ? suR1 : 0.5f * (suR0 + suR1));
                    shortReachWorld = (shR0 > 10f && shR1 <= 10f) ? shR0 : ((shR1 > 10f && shR0 <= 10f) ? shR1 : 0.5f * (shR0 + shR1));
                    alphaReachWorld = (alR0 > 10f && alR1 <= 10f) ? alR0 : ((alR1 > 10f && alR0 <= 10f) ? alR1 : 0.5f * (alR0 + alR1));
                    sustVal = 0.5f * (suV0 + suV1);
                    shortVal = 0.5f * (shV0 + shV1);
                    alphaVal = 0.5f * (alV0 + alV1);
                    pdReachWorld = (pdR0 > 10f && pdR1 <= 10f) ? pdR0 : ((pdR1 > 10f && pdR0 <= 10f) ? pdR1 : 0.5f * (pdR0 + pdR1));
                    pdVal = 0.5f * (pdV0 + pdV1);
                }
            }
            if (sustReachWorld <= 10f) sustReachWorld = genReachWorld;
            if (shortReachWorld <= 10f) shortReachWorld = genReachWorld;
            if (alphaReachWorld <= 10f) alphaReachWorld = shortReachWorld;

            float sustIntensity = Math.min(1.18f, sustVal / normSust);
            float shortIntensity = Math.min(1.18f, shortVal / normShort);
            float alphaIntensity = Math.min(1.18f, alphaVal / normAlpha);

            // Smooth continuous ramps from 0 so low-intensity sectors never jump off a cliff at 0.03 / 0.04 / 0.05,
            // and active weapon sectors always extend outside the ship hull sprite (which renders on top of TSFC).
            float activeHullClearWorld = Math.max(baseShipRadWorld, physHullRad * 0.78f);
            float effSustReachWorld = sustReachWorld * 0.75f + genReachWorld * 0.25f;
            float sustRamp = BattlefieldFirepowerEvaluator.clampVal(sustIntensity / 0.04f, 0f, 1f);
            float sustFactor = sustRamp * (0.48f + 0.52f * (float) Math.sqrt(Math.min(1f, sustIntensity)));
            float rSustWorld = (effSustReachWorld > 20f && sustIntensity > 1e-4f)
                    ? Math.max(activeHullClearWorld * 0.90f, baseShipRadWorld * 0.45f + Math.max(0f, effSustReachWorld - baseShipRadWorld * 0.45f) * sustFactor)
                    : baseShipRadWorld * 0.45f;

            float shortRamp = BattlefieldFirepowerEvaluator.clampVal(shortIntensity / 0.045f, 0f, 1f);
            float shortFactor = shortRamp * (0.46f + 0.50f * (float) Math.sqrt(Math.min(1f, shortIntensity)));
            float rShortWorld = (shortReachWorld > 20f && shortIntensity > 1e-4f)
                    ? Math.min(rSustWorld * 1.06f, Math.max(activeHullClearWorld * 0.80f, baseShipRadWorld * 0.35f + Math.max(0f, shortReachWorld - baseShipRadWorld * 0.35f) * shortFactor))
                    : baseShipRadWorld * 0.35f;

            float alphaRamp = BattlefieldFirepowerEvaluator.clampVal(alphaIntensity / 0.05f, 0f, 1f);
            float alphaFactor = alphaRamp * (0.42f + 0.52f * (float) Math.sqrt(Math.min(1f, alphaIntensity)));
            float rAlphaWorld = (alphaReachWorld > 20f && alphaIntensity > 1e-4f)
                    ? Math.min(Math.max(rSustWorld, alphaReachWorld) * 1.04f, Math.max(activeHullClearWorld * 0.70f, baseShipRadWorld * 0.25f + Math.max(0f, alphaReachWorld - baseShipRadWorld * 0.25f) * alphaFactor))
                    : baseShipRadWorld * 0.25f;

            // Map-Edge Pinching for Firepower Roses in WORLD UNITS before converting to screen pixels
            float edgeClearWorld = BattlefieldFirepowerEvaluator.computeDirectionalBoundaryClearance(
                    activeEng, ship.getLocation(), cos, sin, 90f);
            if (rSustWorld > edgeClearWorld * 0.72f) {
                rSustWorld = Math.max(baseShipRadWorld * 0.45f, BattlefieldFirepowerEvaluator.pinchRadiusByBoundary(rSustWorld, edgeClearWorld));
            }
            if (rShortWorld > edgeClearWorld * 0.72f) {
                rShortWorld = Math.max(baseShipRadWorld * 0.35f, Math.min(rSustWorld, BattlefieldFirepowerEvaluator.pinchRadiusByBoundary(rShortWorld, edgeClearWorld)));
            }
            if (rAlphaWorld > edgeClearWorld * 0.72f) {
                rAlphaWorld = Math.max(baseShipRadWorld * 0.25f, Math.min(Math.max(rSustWorld, edgeClearWorld), BattlefieldFirepowerEvaluator.pinchRadiusByBoundary(rAlphaWorld, edgeClearWorld)));
            }
            if (pdReachWorld > edgeClearWorld * 0.72f) {
                pdReachWorld = BattlefieldFirepowerEvaluator.pinchRadiusByBoundary(pdReachWorld, edgeClearWorld);
            }

            float rSust = Math.max(baseShipRadPx * 0.45f, rSustWorld * scale);
            float rShort = Math.max(baseShipRadPx * 0.35f, rShortWorld * scale);
            float rAlpha = Math.max(baseShipRadPx * 0.25f, rAlphaWorld * scale);
            float pdReachPx = pdReachWorld * scale;

            sustX[i] = cx + cos * rSust;
            sustY[i] = cy + sin * rSust;
            shortX[i] = cx + cos * rShort;
            shortY[i] = cy + sin * rShort;
            alphaX[i] = cx + cos * rAlpha;
            alphaY[i] = cy + sin * rAlpha;

            if (pdReachPx > 3f && pdVal > 2.5f) {
                hasPd = true;
                pdActive[i] = true;
                pdX[i] = cx + cos * Math.max(baseShipRadPx * 1.05f, pdReachPx);
                pdY[i] = cy + sin * Math.max(baseShipRadPx * 1.05f, pdReachPx);
            } else {
                pdActive[i] = false;
                pdX[i] = cx + cos * baseShipRadPx * 0.5f;
                pdY[i] = cy + sin * baseShipRadPx * 0.5f;
            }
        }

        // Plane 1: Sustained DoT Outer Polar Plane (sliding battle-high scaling)
        GL11.glBegin(GL11.GL_TRIANGLE_FAN);
        GL11.glColor4f(sustR, sustG, sustB, 0.22f * readinessFade);
        GL11.glVertex2f(cx, cy);
        GL11.glColor4f(sustR, sustG, sustB, 0.115f * readinessFade);
        for (int i = 0; i <= contourSteps; i++) {
            int idx = i % contourSteps;
            GL11.glVertex2f(sustX[idx], sustY[idx]);
        }
        GL11.glEnd();

        // Outer Sustained DoT contour line (line weight scaled by potentialDamageWeight)
        GL11.glLineWidth(1.15f + 0.45f * dmgWeight);
        GL11.glColor4f(sustR, sustG, sustB, 0.58f * contourFade);
        GL11.glBegin(GL11.GL_LINE_LOOP);
        for (int i = 0; i < contourSteps; i++) {
            GL11.glVertex2f(sustX[i], sustY[i]);
        }
        GL11.glEnd();

        // Plane 2: Short DoT (4-6s Burst) Mid Polar Plane + Detailed Mid-Horizon Iso-Damage Contour
        GL11.glBegin(GL11.GL_TRIANGLE_FAN);
        GL11.glColor4f(shortR, shortG, shortB, 0.24f * readinessFade);
        GL11.glVertex2f(cx, cy);
        GL11.glColor4f(shortR, shortG, shortB, 0.13f * readinessFade);
        for (int i = 0; i <= contourSteps; i++) {
            int idx = i % contourSteps;
            GL11.glVertex2f(shortX[idx], shortY[idx]);
        }
        GL11.glEnd();

        GL11.glLineWidth(1.10f + 0.38f * dmgWeight);
        GL11.glColor4f(shortR, shortG, shortB, 0.54f * contourFade);
        GL11.glBegin(GL11.GL_LINE_LOOP);
        for (int i = 0; i < contourSteps; i++) {
            GL11.glVertex2f(shortX[i], shortY[i]);
        }
        GL11.glEnd();

        // Plane 3: Alpha Strike (0-2s Salvo) Hot Inner Core + High-Lethality Salvo Contour
        GL11.glBegin(GL11.GL_TRIANGLE_FAN);
        GL11.glColor4f(alphaR, alphaG, alphaB, 0.30f * readinessFade);
        GL11.glVertex2f(cx, cy);
        GL11.glColor4f(alphaR, alphaG, alphaB, 0.16f * readinessFade);
        for (int i = 0; i <= contourSteps; i++) {
            int idx = i % contourSteps;
            GL11.glVertex2f(alphaX[idx], alphaY[idx]);
        }
        GL11.glEnd();

        if (interpPeakAlpha >= 20f) {
            float alphaContourRamp = BattlefieldFirepowerEvaluator.clampVal(interpPeakAlpha / 140f, 0.35f, 1.0f);
            GL11.glLineWidth(1.20f + 0.42f * dmgWeight);
            GL11.glColor4f(alphaR, alphaG, alphaB, 0.66f * contourFade * alphaContourRamp);
            GL11.glBegin(GL11.GL_LINE_LOOP);
            for (int i = 0; i < contourSteps; i++) {
                GL11.glVertex2f(alphaX[i], alphaY[i]);
            }
            GL11.glEnd();
        }

        // Plane 4: Point Defense (PD) Dashed Inner Ring (Violet-Gold)
        if (hasPd) {
            GL11.glLineWidth(1.30f);
            GL11.glColor4f(0.92f, 0.78f, 1.00f, 0.56f * contourFade);
            GL11.glBegin(GL11.GL_LINES);
            for (int i = 0; i < contourSteps; i += 2) {
                int next = (i + 1) % contourSteps;
                if (pdActive[i] && pdActive[next]) {
                    GL11.glVertex2f(pdX[i], pdY[i]);
                    GL11.glVertex2f(pdX[next], pdY[next]);
                }
            }
            GL11.glEnd();
        }
    }

    private static final Color WARROOM_HULL_FRIENDLY_TINT = new Color(155, 255, 50);
    private static final Color WARROOM_HULL_ALLY_TINT = new Color(255, 215, 45);
    private static final Color WARROOM_HULL_ENEMY_TINT = new Color(255, 65, 45);
    private static final Color WARROOM_HULL_WRECK_TINT = new Color(150, 158, 168);

    /**
     * Renders destroyed wrecks/hulks as truescale sprites on the Warroom whenever any TSFC overlay is active
     * (used when live ship sprites are rendered via regular command icons).
     */
    public static void renderWarroomHulkSpritesAboveTsfc(
            CombatEngineAPI engine,
            float scale,
            float offsetX,
            float offsetY,
            float fade) {
        renderWarroomSpritesAboveTsfcInternal(engine, scale, offsetX, offsetY, fade, true, false);
    }

    /**
     * Renders visible ship hull sprites and destroyed wrecks/hulks in screen space on top of the TSFC overlays
     * in the Warroom so that TSFC (Time, Space, Firepower, Convergence) appears cleanly UNDER the ship sprites
     * without invoking the heavy per-weapon turret loops of vanilla {@code com.fs.starfarer.ui.B.new}.
     */
    public static void renderWarroomShipSpritesAboveTsfc(
            CombatEngineAPI engine,
            float scale,
            float offsetX,
            float offsetY,
            float fade) {
        renderWarroomSpritesAboveTsfcInternal(engine, scale, offsetX, offsetY, fade, true, true);
    }

    private static void renderWarroomSpritesAboveTsfcInternal(
            CombatEngineAPI engine,
            float scale,
            float offsetX,
            float offsetY,
            float fade,
            boolean includeHulks,
            boolean includeLiveShips) {
        if (!isAnyTsfcOverlayVisible() || engine == null || scale <= 1e-5f || fade <= 0.04f) {
            return;
        }
        List<ShipAPI> ships = engine.getShips();
        if (ships == null || ships.isEmpty()) return;

        float screenW = Global.getSettings() != null ? Global.getSettings().getScreenWidth() : 1920f;
        float screenH = Global.getSettings() != null ? Global.getSettings().getScreenHeight() : 1080f;
        FogOfWarAPI playerFog = engine.getFogOfWar(0);

        // Pass 1: Destroyed wrecks/hulks rendered first (underneath live ships) in truescale.
        // Only the "main" or largest part of a broken-up ship renders its ship sprite.
        if (includeHulks) {
            for (int i = 0, n = ships.size(); i < n; i++) {
                ShipAPI s = ships.get(i);
                if (s == null || s.isExpired()) continue;
                if (!s.isHulk() && s.isAlive()) continue;
                if (s.isFighter() || s.isDrone() || s.isShuttlePod()) continue;
                if (playerFog != null && !playerFog.isVisible(s)) continue;
                if (!isMainOrLargestDestroyedHulk(s, ships)) continue;
                renderSingleWarroomHullSprite(s, true, scale, offsetX, offsetY, fade, screenW, screenH, playerFog, engine);
            }
        }

        // Pass 2: Live ships & fighters rendered on top of wrecks/hulks in truescale
        if (includeLiveShips) {
            for (int i = 0, n = ships.size(); i < n; i++) {
                ShipAPI s = ships.get(i);
                if (s == null || !s.isAlive() || s.isHulk() || s.isExpired()) continue;
                renderSingleWarroomHullSprite(s, false, scale, offsetX, offsetY, fade, screenW, screenH, playerFog, engine);
            }
        }
    }

    /**
     * Returns true iff {@code s} is a destroyed ship hulk and is the "main" or largest piece of a broken-up ship.
     * In Starsector's {@code Ship.splitShip()}, when a ship breaks into pieces, every piece clones the full ship
     * {@code Sprite}; the main/largest piece keeps {@code getParentPieceId() == null} while broken-off smaller
     * fragments have {@code setParentPieceId(mainPiece.getId())}. If multiple hulk pieces share a parent piece ID
     * or fleet member ID, only the single largest piece (preferring {@code parentPieceId == null}, then largest
     * collision radius and mass) is selected so a broken-up hulk displays only one ship sprite.
     */
    public static boolean isMainOrLargestDestroyedHulk(ShipAPI s, List<ShipAPI> allShips) {
        if (s == null || s.isExpired()) return false;
        boolean isHulk = s.isHulk() || !s.isAlive();
        if (!isHulk) return false;
        if (s.isFighter() || s.isDrone() || s.isShuttlePod()) return false;
        if (s.isStationModule() || s.getParentStation() != null) return false;

        String myId = s.getId();
        String myParentId = s.getParentPieceId();
        String myFleetMemberId = s.getFleetMemberId();

        // Fast path: intact (non-split) hulk with no parent piece and not a piece
        if (!s.isPiece() && myParentId == null && myFleetMemberId == null) {
            return true;
        }
        if (allShips == null || allShips.size() <= 1) {
            return myParentId == null;
        }

        float myScore = computeHulkPieceDominanceScore(s);
        for (int i = 0, n = allShips.size(); i < n; i++) {
            ShipAPI other = allShips.get(i);
            if (other == null || other == s || other.isExpired()) continue;
            if (other.isFighter() || other.isDrone() || other.isShuttlePod()) continue;
            if (other.isStationModule() || other.getParentStation() != null) continue;
            boolean otherHulk = other.isHulk() || !other.isAlive();
            if (!otherHulk) continue;

            if (!areHulkPiecesFromSameShip(s, myId, myParentId, myFleetMemberId, other)) {
                continue;
            }
            float otherScore = computeHulkPieceDominanceScore(other);
            if (otherScore > myScore + 1e-3f) {
                return false;
            }
            if (Math.abs(otherScore - myScore) <= 1e-3f) {
                String otherId = other.getId();
                if (myId != null && otherId != null && otherId.compareTo(myId) < 0) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean areHulkPiecesFromSameShip(
            ShipAPI a,
            String aId,
            String aParentId,
            String aFleetMemberId,
            ShipAPI b) {
        String bId = b.getId();
        String bParentId = b.getParentPieceId();
        String bFleetMemberId = b.getFleetMemberId();
        if (aParentId != null) {
            if (aParentId.equals(bId) || aParentId.equals(bParentId)) return true;
        }
        if (bParentId != null && aId != null && bParentId.equals(aId)) {
            return true;
        }
        if (aFleetMemberId != null && bFleetMemberId != null && aFleetMemberId.equals(bFleetMemberId)) {
            return true;
        }
        return false;
    }

    private static float computeHulkPieceDominanceScore(ShipAPI s) {
        float rootBonus = (s.getParentPieceId() == null) ? 1.0e6f : 0f;
        float colRad = Math.max(0f, CombatPhysicsProfile.resolvePhysicalHullRadius(s));
        float mass = Math.max(0f, s.getMass());
        return rootBonus + colRad * 100f + mass * 0.1f;
    }

    private static void renderSingleWarroomHullSprite(
            ShipAPI s,
            boolean isHulk,
            float scale,
            float offsetX,
            float offsetY,
            float fade,
            float screenW,
            float screenH,
            FogOfWarAPI playerFog,
            CombatEngineAPI engine) {
        SpriteAPI sprite = s.getSpriteAPI();
        if (sprite == null) return;
        Vector2f loc = s.getLocation();
        if (loc == null) return;

        float sx = offsetX + loc.x * scale;
        float sy = offsetY + loc.y * scale;
        float colRadPx = Math.max(8f, CombatPhysicsProfile.resolvePhysicalHullRadius(s) * scale);
        if (!isCircleVisibleOnScreen(sx, sy, colRadPx + 12f, screenW, screenH)) {
            return;
        }

        boolean isEnemy = (s.getOwner() == 1);
        float hullAlpha = fade;
        if (!isHulk && isEnemy && playerFog != null) {
            if (!BattlefieldFirepowerEvaluator.isEnemyShipVisibleStickyReadOnly(engine, s, playerFog)) {
                return;
            }
            hullAlpha *= BattlefieldFirepowerEvaluator.getEnemyShipStickyVisibilityAlphaReadOnly(engine, s, playerFog);
        }
        if (hullAlpha <= 0.04f) return;

        float origW = sprite.getWidth();
        float origH = sprite.getHeight();
        float origCX = sprite.getCenterX();
        float origCY = sprite.getCenterY();
        float origAngle = sprite.getAngle();
        Color origColor = sprite.getColor();
        float origAlpha = sprite.getAlphaMult();

        Color tint = isHulk
                ? WARROOM_HULL_WRECK_TINT
                : (isEnemy
                ? WARROOM_HULL_ENEMY_TINT
                : (s.isAlly() ? WARROOM_HULL_ALLY_TINT : WARROOM_HULL_FRIENDLY_TINT));

        float minFloorPx = s.isFighter() ? 4.5f : 6.5f;
        float drawW = Math.max(minFloorPx, origW * scale);
        float drawH = Math.max(minFloorPx, origH * scale);
        float ratioW = (origW > 1e-4f) ? (drawW / origW) : scale;
        float ratioH = (origH > 1e-4f) ? (drawH / origH) : scale;

        try {
            sprite.setSize(drawW, drawH);
            sprite.setCenter(origCX * ratioW, origCY * ratioH);
            sprite.setAngle(s.getFacing() - 90f);
            sprite.setColor(tint);
            sprite.setNormalBlend();
            sprite.setAlphaMult(hullAlpha * (isHulk ? 0.80f : 0.94f));
            sprite.renderAtCenter(sx, sy);
        } finally {
            sprite.setSize(origW, origH);
            sprite.setCenter(origCX, origCY);
            sprite.setAngle(origAngle);
            if (origColor != null) {
                sprite.setColor(origColor);
            }
            sprite.setAlphaMult(origAlpha);
            sprite.setNormalBlend();
        }
    }

    static void renderDivisionCordonIndicators(
            CombatEngineAPI engine,
            BattleGroupState group,
            boolean isEnemy,
            float scale,
            float offsetX,
            float offsetY,
            float fade) {

        if (group == null) return;
        List<DivisionState> units = BattlefieldFirepowerEvaluator.getCachedUnitsForTsfcRendering(group);
        if (units.isEmpty()) return;
        FogOfWarAPI playerFog = engine.getFogOfWar(0);
        float now = engine.getTotalElapsedTime(false);

        for (DivisionState div : units) {
            if (!div.isCombatEffective()) continue;
            float kfBlend = BattlefieldFirepowerEvaluator.computeDivisionKeyframeBlendFactor(div, now);
            if (kfBlend < 0f) {
                if (div.tsfcKeyframesInitialized) continue;
                kfBlend = 1.0f;
            }
            float interpCordon = div.tsfcKeyframesInitialized
                    ? (div.prevCrossfireCordonIndex + (div.crossfireCordonIndex - div.prevCrossfireCordonIndex) * kfBlend)
                    : div.crossfireCordonIndex;
            if (interpCordon < 0.35f) continue;
            if (isEnemy && !BattlefieldFirepowerEvaluator.isEnemyDivisionVisibleStickyReadOnly(engine, div, playerFog)) continue;

            Vector2f cWorld = resolveLiveRenderDivisionCentroid(engine, div, isEnemy, playerFog);

            float cx = offsetX + cWorld.x * scale;
            float cy = offsetY + cWorld.y * scale;
            float ringRadPx = Math.max(22f, Math.min(72f, div.spreadRadius * scale * 0.45f));

            boolean isUCordon = interpCordon >= 0.60f;
            float r = 1.0f;
            float g = isUCordon ? 0.22f : 0.62f;
            float b = 0.15f;
            float visAlpha = (isEnemy && playerFog != null)
                    ? BattlefieldFirepowerEvaluator.getEnemyDivisionStickyVisibilityAlphaReadOnly(engine, div, playerFog)
                    : 1.0f;
            float a = Math.min(0.85f, (0.38f + interpCordon * 0.45f) * fade * visAlpha);

            // Dashed warning ring around division centroid caught in L/U crossfire
            GL11.glLineWidth(2.2f);
            GL11.glColor4f(r, g, b, a);
            GL11.glBegin(GL11.GL_LINES);
            int segs = UNIT_COS_24.length;
            for (int i = 0; i < segs; i += 2) {
                int i1 = (i + 1) % segs;
                GL11.glVertex2f(cx + UNIT_COS_24[i] * ringRadPx, cy + UNIT_SIN_24[i] * ringRadPx);
                GL11.glVertex2f(cx + UNIT_COS_24[i1] * ringRadPx, cy + UNIT_SIN_24[i1] * ringRadPx);
            }
            GL11.glEnd();
        }
    }

    static void renderDivisionCordonLabels(
            CombatEngineAPI engine,
            BattleGroupState group,
            boolean isEnemy,
            float scale,
            float offsetX,
            float offsetY,
            float fade) {

        if (group == null || group.divisions.isEmpty() || Global.getSettings() == null) return;
        FogOfWarAPI playerFog = engine.getFogOfWar(0);
        for (DivisionState div : group.divisions) {
            if (!div.isCombatEffective() || div.crossfireCordonIndex < 0.35f) continue;
            if (isEnemy && !BattlefieldFirepowerEvaluator.isEnemyDivisionVisibleStickyReadOnly(engine, div, playerFog)) continue;

            Vector2f cWorld = resolveLiveRenderDivisionCentroid(engine, div, isEnemy, playerFog);
            float cx = offsetX + cWorld.x * scale;
            float cy = offsetY + cWorld.y * scale;

            String tag = (div.crossfireCordonIndex >= 0.60f)
                    ? String.format(Locale.ROOT, "U-CORDON CROSSFIRE (%.0f%%)", div.crossfireCordonIndex * 100f)
                    : String.format(Locale.ROOT, "L-CORDON CROSSFIRE (%.0f%%)", div.crossfireCordonIndex * 100f);
            Color col = (div.crossfireCordonIndex >= 0.60f)
                    ? new Color(255, 90, 75, 235)
                    : new Color(255, 185, 70, 230);

            LabelAPI lbl = getCachedLabel("cordon_" + div.id, tag, Fonts.DEFAULT_SMALL, col);
            if (lbl != null) {
                float tw = getCachedUiLabelWidth("cordon_" + div.id, lbl, tag);
                drawLabelCached("cordon_" + div.id, lbl, tag, cx - tw * 0.5f, cy - 28f, fade * 0.92f);
            }
        }
    }

    /**
     * Renders the textless Warroom square-bordered icon buttons on the right side of the Command View Window:
     *   0 (Top):     C2 Overlay          (icon_overlay_c2.png — static Twin Upall C2 icon)
     *   1 (Second):  Division Overlay    (vector triangle + 'A' + edge-only circle; On / Bubbles Only / Text Only / Off)
     *   2 (Third):   Time Overlay        (icon_overlay_time.png)
     *   3 (Fourth):  Space Overlay       (icon_overlay_space.png)
     *   4 (Fifth):   Firepower Overlay   (icon_overlay_firepower.png)
     *   5 (Sixth):   Convergence Overlay (icon_overlay_convergence.png — ONLY shown if the player has an Alpha Core
     *                in their fleet, even if the Alpha Core ship is not deployed in play).
     * Also renders the "[URGENT COMMS FROM <AI-controlled ship>]" modal pop-up when active.
     */
    public static void renderToggleButtonAndLegendUI(float fade) {
        CombatEngineAPI engine = null;
        try {
            engine = Global.getCombatEngine();
        } catch (Throwable ignored) {
        }
        renderToggleButtonAndLegendUI(engine, fade);
    }

    public static void renderToggleButtonAndLegendUI(CombatEngineAPI engine, float fade) {
        if (Global.getSettings() == null || fade <= 0.05f) return;

        float screenW = Global.getSettings().getScreenWidth();
        float screenH = Global.getSettings().getScreenHeight();
        float btnX = getOverlayButtonX(screenW);
        boolean showConvergenceBtn = DivisionOtcCommandManager.hasAlphaCoreInPlayerFleet(engine);
        int buttonCount = showConvergenceBtn ? 6 : 5;

        try {
            if (org.lwjgl.input.Mouse.isCreated()) {
                float scaleMult = Math.max(0.1f, Global.getSettings().getScreenScaleMult());
                lastMouseX = org.lwjgl.input.Mouse.getX() / scaleMult;
                lastMouseY = org.lwjgl.input.Mouse.getY() / scaleMult;
            }
        } catch (Throwable ignored) {
        }

        String[] iconPaths = new String[]{
                C2_ICON_PATH,
                DIVISION_OVERLAY_ICON_PATH,
                TIME_ICON_PATH,
                SPACE_ICON_PATH,
                FIREPOWER_ICON_PATH,
                CONVERGENCE_ICON_PATH
        };
        boolean[] activeStates = new boolean[]{
                c2OverlayVisible,
                divisionOverlayVisible,
                timeOverlayVisible,
                spaceOverlayVisible,
                overlayVisible,
                convergenceOverlayVisible
        };

        int hoveredIdx = getHoveredWarroomOverlayButtonIndex(
                lastMouseX, lastMouseY, screenW, screenH, showConvergenceBtn);

        for (int idx = 0; idx < buttonCount; idx++) {
            float btnY = getOverlayButtonY(screenH, idx);
            boolean active = activeStates[idx];
            boolean hovered = (idx == hoveredIdx);
            renderSingleWarroomSquareIconButton(btnX, btnY, iconPaths[idx], active, hovered, fade);
            if (idx == 0 && c2OverlayVisible) {
                // Full-breadth 50%/50% 2-pip mode bar across the bottom of the C2 icon cavity
                // ([■ ■] = Battlezones & Echelons, [■ □] = Battlezones Only, [□ ■] = Echelons Only)
                float cavityLeft = btnX + 2f;
                float cavityW = BTN_SQUARE_W - 4f; // 32px inner icon cavity (btnX+2 .. btnX+34)
                float halfW = cavityW * 0.5f;      // 16px (50% breadth per pip)
                float pipY = btnY + 1.5f;
                float pipH = 2.6f;
                float leftPipX0 = cavityLeft;
                float leftPipX1 = cavityLeft + halfW;
                float rightPipX0 = cavityLeft + halfW;
                float rightPipX1 = cavityLeft + cavityW;
                GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
                GL11.glDisable(GL11.GL_TEXTURE_2D);
                GL11.glEnable(GL11.GL_BLEND);
                GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                GL11.glBegin(GL11.GL_QUADS);
                if (battleZonesOverlayVisible) {
                    GL11.glColor4f(0.42f, 0.98f, 0.84f, 0.94f * fade);
                } else {
                    GL11.glColor4f(0.32f, 0.46f, 0.56f, 0.42f * fade);
                }
                GL11.glVertex2f(leftPipX0, pipY);
                GL11.glVertex2f(leftPipX1, pipY);
                GL11.glVertex2f(leftPipX1, pipY + pipH);
                GL11.glVertex2f(leftPipX0, pipY + pipH);
                if (echelonsOverlayVisible) {
                    GL11.glColor4f(0.56f, 0.90f, 1.00f, 0.94f * fade);
                } else {
                    GL11.glColor4f(0.32f, 0.46f, 0.56f, 0.42f * fade);
                }
                GL11.glVertex2f(rightPipX0, pipY);
                GL11.glVertex2f(rightPipX1, pipY);
                GL11.glVertex2f(rightPipX1, pipY + pipH);
                GL11.glVertex2f(rightPipX0, pipY + pipH);
                // Crisp 1px midpoint divider so both 50% halves read cleanly side by side
                GL11.glColor4f(0.06f, 0.18f, 0.25f, 0.92f * fade);
                GL11.glVertex2f(leftPipX1 - 0.5f, pipY);
                GL11.glVertex2f(leftPipX1 + 0.5f, pipY);
                GL11.glVertex2f(leftPipX1 + 0.5f, pipY + pipH);
                GL11.glVertex2f(leftPipX1 - 0.5f, pipY + pipH);
                GL11.glEnd();
                GL11.glPopAttrib();
            }
        }

        if (DivisionOtcCommandManager.pendingCommsAlphaCoreShip != null) {
            renderUrgentAlphaCoreCommsModal(engine, screenW, screenH, fade);
        } else if (hoveredIdx >= 0 && hoveredIdx < buttonCount) {
            renderWarroomOverlayButtonTooltip(
                    hoveredIdx,
                    btnX,
                    getOverlayButtonY(screenH, hoveredIdx),
                    activeStates[hoveredIdx],
                    screenW,
                    screenH,
                    fade);
        }
    }

    /**
     * Renders the "[URGENT COMMS FROM <AI-controlled ship>]" pop-up modal window when the player clicks
     * the Convergence button while an Alpha Core-controlled ship is deployed as a subordinate:
     *   - Header:  [URGENT COMMS FROM <AI-controlled ship>]
     *   - Content: "Shall I take command?" where "command" subtly shifts position every 0.5 seconds
     *   - Buttons: "Yes" and "No"
     */
    static void renderUrgentAlphaCoreCommsModal(
            CombatEngineAPI engine,
            float screenW,
            float screenH,
            float fade) {

        ShipAPI aiShip = DivisionOtcCommandManager.pendingCommsAlphaCoreShip;
        if (aiShip == null) return;

        float modalX = Math.round((screenW - COMMS_MODAL_W) * 0.5f);
        float modalY = Math.round((screenH - COMMS_MODAL_H) * 0.5f);
        float yesX = modalX + 86f;
        float noX = modalX + COMMS_MODAL_W - 86f - COMMS_BTN_W;
        float btnY = modalY + COMMS_BTN_Y_OFFSET;
        float spriteCenterX = modalX + COMMS_MODAL_W * 0.5f;
        float spriteCenterY = modalY + COMMS_MODAL_H - 86f;
        float spriteBoxHalf = 36f;

        boolean yesHover = (lastMouseX >= yesX - 2f && lastMouseX <= yesX + COMMS_BTN_W + 2f
                && lastMouseY >= btnY - 2f && lastMouseY <= btnY + COMMS_BTN_H + 2f);
        boolean noHover = (lastMouseX >= noX - 2f && lastMouseX <= noX + COMMS_BTN_W + 2f
                && lastMouseY >= btnY - 2f && lastMouseY <= btnY + COMMS_BTN_H + 2f);

        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glPushMatrix();
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);

        // Subtle full-screen dark scrim so map elements and division text underneath are dimmed behind the top-layer modal
        GL11.glColor4f(0.01f, 0.02f, 0.04f, 0.45f * fade);
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(0f, 0f);
        GL11.glVertex2f(screenW, 0f);
        GL11.glVertex2f(screenW, screenH);
        GL11.glVertex2f(0f, screenH);
        GL11.glEnd();

        // Outer backdrop shadow
        GL11.glColor4f(0.01f, 0.02f, 0.04f, 0.88f * fade);
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(modalX - 8f, modalY - 8f);
        GL11.glVertex2f(modalX + COMMS_MODAL_W + 8f, modalY - 8f);
        GL11.glVertex2f(modalX + COMMS_MODAL_W + 8f, modalY + COMMS_MODAL_H + 8f);
        GL11.glVertex2f(modalX - 8f, modalY + COMMS_MODAL_H + 8f);
        GL11.glEnd();

        // Main opaque dark Warroom modal panel
        GL11.glColor4f(8f / 255f, 14f / 255f, 20f / 255f, 0.99f * fade);
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(modalX, modalY);
        GL11.glVertex2f(modalX + COMMS_MODAL_W, modalY);
        GL11.glVertex2f(modalX + COMMS_MODAL_W, modalY + COMMS_MODAL_H);
        GL11.glVertex2f(modalX, modalY + COMMS_MODAL_H);
        GL11.glEnd();

        // Header bar background
        GL11.glColor4f(0.08f, 0.24f, 0.34f, 0.92f * fade);
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(modalX + 2f, modalY + COMMS_MODAL_H - 38f);
        GL11.glVertex2f(modalX + COMMS_MODAL_W - 2f, modalY + COMMS_MODAL_H - 38f);
        GL11.glVertex2f(modalX + COMMS_MODAL_W - 2f, modalY + COMMS_MODAL_H - 2f);
        GL11.glVertex2f(modalX + 2f, modalY + COMMS_MODAL_H - 2f);
        GL11.glEnd();

        // Center Ship Icon Backing Box (72x72px centered at spriteCenterX, spriteCenterY)
        GL11.glColor4f(0.04f, 0.08f, 0.13f, 0.94f * fade);
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(spriteCenterX - spriteBoxHalf, spriteCenterY - spriteBoxHalf);
        GL11.glVertex2f(spriteCenterX + spriteBoxHalf, spriteCenterY - spriteBoxHalf);
        GL11.glVertex2f(spriteCenterX + spriteBoxHalf, spriteCenterY + spriteBoxHalf);
        GL11.glVertex2f(spriteCenterX - spriteBoxHalf, spriteCenterY + spriteBoxHalf);
        GL11.glEnd();

        GL11.glLineWidth(1.3f);
        GL11.glColor4f(0.32f, 0.78f, 0.96f, 0.85f * fade);
        GL11.glBegin(GL11.GL_LINE_LOOP);
        GL11.glVertex2f(spriteCenterX - spriteBoxHalf, spriteCenterY - spriteBoxHalf);
        GL11.glVertex2f(spriteCenterX + spriteBoxHalf, spriteCenterY - spriteBoxHalf);
        GL11.glVertex2f(spriteCenterX + spriteBoxHalf, spriteCenterY + spriteBoxHalf);
        GL11.glVertex2f(spriteCenterX - spriteBoxHalf, spriteCenterY + spriteBoxHalf);
        GL11.glEnd();

        // Outer cyan Warroom border frame
        GL11.glLineWidth(1.8f);
        GL11.glColor4f(110f / 255f, 210f / 255f, 250f / 255f, 0.96f * fade);
        GL11.glBegin(GL11.GL_LINE_LOOP);
        GL11.glVertex2f(modalX, modalY);
        GL11.glVertex2f(modalX + COMMS_MODAL_W, modalY);
        GL11.glVertex2f(modalX + COMMS_MODAL_W, modalY + COMMS_MODAL_H);
        GL11.glVertex2f(modalX, modalY + COMMS_MODAL_H);
        GL11.glEnd();

        // Render "Yes" and "No" button boxes
        renderModalChoiceButtonBox(yesX, btnY, COMMS_BTN_W, COMMS_BTN_H, yesHover, fade);
        renderModalChoiceButtonBox(noX, btnY, COMMS_BTN_W, COMMS_BTN_H, noHover, fade);

        GL11.glPopMatrix();
        GL11.glPopAttrib();

        // 1. Header Text: [URGENT COMMS FROM <AI-controlled ship>]
        String headerText = "[URGENT COMMS FROM " + DivisionOtcCommandManager.formatAiShipName(aiShip) + "]";
        Color headerColor = new Color(170, 222, 255, 255);
        LabelAPI headerLbl = getCachedLabel("urgent_comms_hdr", headerText, Fonts.ORBITRON_12, headerColor);
        if (headerLbl != null) {
            float tw = getCachedUiLabelWidth("urgent_comms_hdr", headerLbl, headerText);
            float th = getCachedUiLabelHeight("urgent_comms_hdr", headerLbl, headerText);
            drawLabelCached(
                    "urgent_comms_hdr",
                    headerLbl,
                    headerText,
                    modalX + (COMMS_MODAL_W - tw) * 0.5f,
                    modalY + COMMS_MODAL_H - 20f - th * 0.5f,
                    fade);
        }

        // 2. Centered Ship Hull Sprite + Ship Name ("ISS Something") directly below it (Item A)
        renderCommsShipSprite(aiShip, spriteCenterX, spriteCenterY, 64f, 64f, fade);

        String shipCallsign = formatAiShipCallsignOnly(aiShip);
        Color shipNameColor = new Color(255, 222, 115, 255);
        LabelAPI shipNameLbl = getCachedLabel("urgent_comms_shipname", shipCallsign, Fonts.ORBITRON_12, shipNameColor);
        if (shipNameLbl != null) {
            float tw = getCachedUiLabelWidth("urgent_comms_shipname", shipNameLbl, shipCallsign);
            drawLabelCached(
                    "urgent_comms_shipname",
                    shipNameLbl,
                    shipCallsign,
                    modalX + (COMMS_MODAL_W - tw) * 0.5f,
                    modalY + 114f,
                    fade);
        }

        // 3. Animated Body Text: supports all 4 Urgent Comms phrases ("Shall I take command?" first, then
        //    "Please allow me.", "I am at your service.", "I can ANNIHILATE them faster.", cycling on >4 Alpha Core ships)
        //    with the designated keyword jittering every 0.5 seconds!
        float realTimeSec = (engine != null && !engine.isPaused() && engine.getTotalElapsedTime(true) > 0f)
                ? engine.getTotalElapsedTime(true)
                : (System.currentTimeMillis() % 1000000L) / 1000.0f;
        Vector2f shift = DivisionOtcCommandManager.getCommandWordShiftOffset(realTimeSec);

        String[] parts = DivisionOtcCommandManager.getUrgentCommsPhraseParts(DivisionOtcCommandManager.activeCommsPhraseIndex);
        String prefixText = parts[0];
        String commandText = parts[1];
        String suffixText = parts[2];
        Color bodyColor = new Color(215, 246, 255, 255);
        Color commandColor = new Color(170, 222, 255, 255);

        String prefixKey = "urgent_comms_prefix_" + DivisionOtcCommandManager.activeCommsPhraseIndex;
        String cmdKey = "urgent_comms_cmd_" + DivisionOtcCommandManager.activeCommsPhraseIndex;
        String suffixKey = "urgent_comms_suffix_" + DivisionOtcCommandManager.activeCommsPhraseIndex;
        LabelAPI prefixLbl = prefixText.isEmpty()
                ? null
                : getCachedLabel(prefixKey, prefixText, Fonts.ORBITRON_16, bodyColor);
        LabelAPI cmdLbl = getCachedLabel(cmdKey, commandText, Fonts.ORBITRON_16, commandColor);
        LabelAPI suffixLbl = suffixText.isEmpty()
                ? null
                : getCachedLabel(suffixKey, suffixText, Fonts.ORBITRON_16, bodyColor);

        if (cmdLbl != null) {
            float wPrefix = (prefixLbl != null) ? getCachedUiLabelWidth(prefixKey, prefixLbl, prefixText) : 0f;
            float wCmd = getCachedUiLabelWidth(cmdKey, cmdLbl, commandText);
            float wSuffix = (suffixLbl != null) ? getCachedUiLabelWidth(suffixKey, suffixLbl, suffixText) : 0f;
            float totalW = wPrefix + wCmd + wSuffix;
            float baseX = modalX + (COMMS_MODAL_W - totalW) * 0.5f;
            float baseY = modalY + 76f;

            if (prefixLbl != null) {
                drawLabelCached(prefixKey, prefixLbl, prefixText, baseX, baseY, fade);
            }
            drawLabelCached(cmdKey, cmdLbl, commandText, baseX + wPrefix + shift.x, baseY + shift.y, fade);
            if (suffixLbl != null) {
                drawLabelCached(suffixKey, suffixLbl, suffixText, baseX + wPrefix + wCmd, baseY, fade);
            }
        }

        // 4. "Yes" and "No" button labels
        Color btnTextColor = new Color(170, 222, 255, 255);
        Color btnHoverColor = new Color(225, 252, 255, 255);
        LabelAPI yesLbl = getCachedLabel("urgent_comms_yes", "Yes", Fonts.ORBITRON_12, yesHover ? btnHoverColor : btnTextColor);
        if (yesLbl != null) {
            float tw = getCachedUiLabelWidth("urgent_comms_yes", yesLbl, "Yes");
            float th = getCachedUiLabelHeight("urgent_comms_yes", yesLbl, "Yes");
            drawLabelCached("urgent_comms_yes", yesLbl, "Yes", yesX + (COMMS_BTN_W - tw) * 0.5f, btnY + (COMMS_BTN_H - th) * 0.5f, fade);
        }
        LabelAPI noLbl = getCachedLabel("urgent_comms_no", "No", Fonts.ORBITRON_12, noHover ? btnHoverColor : btnTextColor);
        if (noLbl != null) {
            float tw = getCachedUiLabelWidth("urgent_comms_no", noLbl, "No");
            float th = getCachedUiLabelHeight("urgent_comms_no", noLbl, "No");
            drawLabelCached("urgent_comms_no", noLbl, "No", noX + (COMMS_BTN_W - tw) * 0.5f, btnY + (COMMS_BTN_H - th) * 0.5f, fade);
        }
    }

    static void renderCommsShipSprite(
            ShipAPI ship,
            float centerX,
            float centerY,
            float maxW,
            float maxH,
            float alphaMult) {
        if (ship == null) return;
        boolean rendered = false;
        try {
            String spriteName = (ship.getHullSpec() != null) ? ship.getHullSpec().getSpriteName() : null;
            if ((spriteName == null || spriteName.isEmpty()) && ship.getFleetMember() != null && ship.getFleetMember().getHullSpec() != null) {
                spriteName = ship.getFleetMember().getHullSpec().getSpriteName();
            }
            if (spriteName != null && !spriteName.isEmpty() && Global.getSettings() != null) {
                SpriteAPI sprite = Global.getSettings().getSprite(spriteName);
                if (sprite != null) {
                    float origW = sprite.getWidth();
                    float origH = sprite.getHeight();
                    if (origW > 1f && origH > 1f) {
                        float scale = Math.min(maxW / origW, maxH / origH);
                        float drawW = origW * scale;
                        float drawH = origH * scale;
                        float prevCx = sprite.getCenterX();
                        float prevCy = sprite.getCenterY();
                        float prevAngle = sprite.getAngle();
                        float prevAlpha = sprite.getAlphaMult();
                        Color prevColor = sprite.getColor();

                        sprite.setSize(drawW, drawH);
                        sprite.setCenter(drawW * 0.5f, drawH * 0.5f);
                        sprite.setAngle(0f);
                        sprite.setColor(Color.WHITE);
                        sprite.setAlphaMult(alphaMult);
                        sprite.renderAtCenter(centerX, centerY);

                        sprite.setSize(origW, origH);
                        sprite.setCenter(prevCx, prevCy);
                        sprite.setAngle(prevAngle);
                        if (prevColor != null) sprite.setColor(prevColor);
                        sprite.setAlphaMult(prevAlpha);
                        rendered = true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (!rendered) {
            // Clean vector ship chevron fallback when running headless or if sprite path is unavailable
            GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glColor4f(0.55f, 0.90f, 1.00f, 0.92f * alphaMult);
            GL11.glBegin(GL11.GL_TRIANGLES);
            GL11.glVertex2f(centerX, centerY + 22f);
            GL11.glVertex2f(centerX - 16f, centerY - 18f);
            GL11.glVertex2f(centerX + 16f, centerY - 18f);
            GL11.glEnd();
            GL11.glPopAttrib();
        }
    }

    public static String formatAiShipCallsignOnly(ShipAPI ship) {
        if (ship == null) return "UNKNOWN VESSEL";
        String name = ship.getName();
        if (name != null && !name.trim().isEmpty()) {
            return name.trim();
        }
        if (ship.getHullSpec() != null && ship.getHullSpec().getHullName() != null) {
            return ship.getHullSpec().getHullName().trim();
        }
        return "AI Vessel";
    }

    static void renderModalChoiceButtonBox(
            float x, float y, float w, float h, boolean hovered, float fade) {
        if (hovered) {
            GL11.glColor4f(0.10f, 0.28f, 0.38f, 0.96f * fade);
        } else {
            GL11.glColor4f(14f / 255f, 22f / 255f, 30f / 255f, 0.96f * fade);
        }
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2f(x, y);
        GL11.glVertex2f(x + w, y);
        GL11.glVertex2f(x + w, y + h);
        GL11.glVertex2f(x, y + h);
        GL11.glEnd();

        GL11.glLineWidth(1.4f);
        if (hovered) {
            GL11.glColor4f(0.45f, 0.92f, 1.00f, 0.98f * fade);
        } else {
            GL11.glColor4f(54f / 255f, 115f / 255f, 142f / 255f, 0.95f * fade);
        }
        GL11.glBegin(GL11.GL_LINE_LOOP);
        GL11.glVertex2f(x, y);
        GL11.glVertex2f(x + w, y);
        GL11.glVertex2f(x + w, y + h);
        GL11.glVertex2f(x, y + h);
        GL11.glEnd();
    }

    private static final Map<String, SpriteAPI> warroomBtnSpriteCache = new HashMap<>();

    static void renderSingleWarroomSquareIconButton(
            float x,
            float y,
            String iconPath,
            boolean active,
            boolean hovered,
            float fade) {

        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);

        float br, bg, bb, ba;
        if (active) {
            br = 0.42f; bg = 0.90f; bb = 1.00f; ba = 0.98f * fade;
        } else if (hovered) {
            br = 0.35f; bg = 0.72f; bb = 0.88f; ba = 0.96f * fade;
        } else {
            br = 54f / 255f; bg = 115f / 255f; bb = 142f / 255f; ba = 0.95f * fade;
        }

        // Batch all 5 button quad layers into a single GL_QUADS pass
        GL11.glBegin(GL11.GL_QUADS);

        // 1. Subtle right-edge horizontal shadow/glow bar behind the bracket
        if (active || hovered) {
            GL11.glColor4f(0.18f, 0.52f, 0.68f, (active ? 0.36f : 0.22f) * fade);
        } else {
            GL11.glColor4f(0.08f, 0.14f, 0.19f, 0.45f * fade);
        }
        GL11.glVertex2f(x - 2f, y - 2f);
        GL11.glVertex2f(x + BTN_WIDTH + 20f, y - 2f);
        GL11.glVertex2f(x + BTN_WIDTH + 20f, y + BTN_SQUARE_H + 2f);
        GL11.glVertex2f(x - 2f, y + BTN_SQUARE_H + 2f);

        // 2. Outer Square Icon Frame (36x34px at x..x+36, y..y+34)
        GL11.glColor4f(br, bg, bb, ba);
        GL11.glVertex2f(x, y);
        GL11.glVertex2f(x + BTN_SQUARE_W - 1f, y);
        GL11.glVertex2f(x + BTN_SQUARE_W - 1f, y + BTN_SQUARE_H);
        GL11.glVertex2f(x, y + BTN_SQUARE_H);
        GL11.glVertex2f(x + BTN_SQUARE_W - 1f, y + 1f);
        GL11.glVertex2f(x + BTN_SQUARE_W, y + 1f);
        GL11.glVertex2f(x + BTN_SQUARE_W, y + BTN_SQUARE_H - 1f);
        GL11.glVertex2f(x + BTN_SQUARE_W - 1f, y + BTN_SQUARE_H - 1f);

        // 3. Inner 32x32 Dark Icon Cavity (x+2..x+34, y+1..y+33)
        if (active) {
            GL11.glColor4f(0.06f, 0.18f, 0.25f, 0.96f * fade);
        } else if (hovered) {
            GL11.glColor4f(0.05f, 0.11f, 0.15f, 0.96f * fade);
        } else {
            GL11.glColor4f(10f / 255f, 14f / 255f, 17f / 255f, 0.96f * fade);
        }
        GL11.glVertex2f(x + 2f, y + 1f);
        GL11.glVertex2f(x + 34f, y + 1f);
        GL11.glVertex2f(x + 34f, y + 33f);
        GL11.glVertex2f(x + 2f, y + 33f);

        // 4. Right-Side Warroom Structural C-Bracket
        GL11.glColor4f(br, bg, bb, ba);
        GL11.glVertex2f(x + 11f, y + BTN_SQUARE_H + 1f);
        GL11.glVertex2f(x + 44f, y + BTN_SQUARE_H + 1f);
        GL11.glVertex2f(x + 44f, y + BTN_SQUARE_H + 2f);
        GL11.glVertex2f(x + 11f, y + BTN_SQUARE_H + 2f);

        GL11.glVertex2f(x + 11f, y - 2f);
        GL11.glVertex2f(x + 44f, y - 2f);
        GL11.glVertex2f(x + 44f, y - 1f);
        GL11.glVertex2f(x + 11f, y - 1f);

        GL11.glVertex2f(x + 38f, y + BTN_SQUARE_H);
        GL11.glVertex2f(x + 45f, y + BTN_SQUARE_H);
        GL11.glVertex2f(x + 45f, y + BTN_SQUARE_H + 1f);
        GL11.glVertex2f(x + 38f, y + BTN_SQUARE_H + 1f);

        GL11.glVertex2f(x + 38f, y - 1f);
        GL11.glVertex2f(x + 45f, y - 1f);
        GL11.glVertex2f(x + 45f, y);
        GL11.glVertex2f(x + 38f, y);

        GL11.glVertex2f(x + 40f, y);
        GL11.glVertex2f(x + 45f, y);
        GL11.glVertex2f(x + 45f, y + BTN_SQUARE_H);
        GL11.glVertex2f(x + 40f, y + BTN_SQUARE_H);

        // Outer 1px bevel column on the right edge of the bracket
        GL11.glColor4f(br * 0.82f, bg * 0.82f, bb * 0.82f, ba);
        GL11.glVertex2f(x + 45f, y);
        GL11.glVertex2f(x + 46f, y);
        GL11.glVertex2f(x + 46f, y + BTN_SQUARE_H);
        GL11.glVertex2f(x + 45f, y + BTN_SQUARE_H);
        GL11.glEnd();

        // Subtle inner active rim highlight inside the 32x32 cavity when ON
        if (active) {
            GL11.glLineWidth(1.0f);
            GL11.glColor4f(0.45f, 0.95f, 1.00f, 0.55f * fade);
            GL11.glBegin(GL11.GL_LINE_LOOP);
            GL11.glVertex2f(x + 2.5f, y + 1.5f);
            GL11.glVertex2f(x + 33.5f, y + 1.5f);
            GL11.glVertex2f(x + 33.5f, y + 32.5f);
            GL11.glVertex2f(x + 2.5f, y + 32.5f);
            GL11.glEnd();
        }

        // 5. Render the Warroom TSFC icon inside the 32x32 square cavity (NO text):
        //    Animates the 1.35s continuous ripple ONLY when activated (active == true); renders static resting tiers when OFF.
        float animElapsedSec = shouldAnimateWarroomTsfcIcon(active)
                ? (((System.nanoTime() / 1_000_000L) % 1350000L) * 0.001f)
                : 0.0f;
        if (!renderAnimatedTsfcWarroomIcon(x + 18f, y + 17f, BTN_ICON_SIZE, iconPath, active, hovered, fade, animElapsedSec)) {
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glColor4f(1f, 1f, 1f, 1f);
            try {
                SpriteAPI iconSprite = warroomBtnSpriteCache.get(iconPath);
                if (iconSprite == null || iconSprite.getTextureId() <= 0) {
                    if (C2_ICON_PATH.equals(iconPath)) {
                        iconSprite = Global.getSettings().getSprite("division_ai", "icon_overlay_c2");
                    }
                    if (iconSprite == null || iconSprite.getTextureId() <= 0) {
                        iconSprite = Global.getSettings().getSprite(iconPath);
                    }
                    if (iconSprite != null && iconSprite.getTextureId() > 0) {
                        warroomBtnSpriteCache.put(iconPath, iconSprite);
                    }
                }
                if (iconSprite != null) {
                    float prevCx = iconSprite.getCenterX();
                    float prevCy = iconSprite.getCenterY();
                    iconSprite.setSize(BTN_ICON_SIZE, BTN_ICON_SIZE);
                    iconSprite.setCenter(BTN_ICON_SIZE * 0.5f, BTN_ICON_SIZE * 0.5f);
                    float stateAlpha;
                    if (active) {
                        iconSprite.setColor(new Color(225, 252, 255, 255));
                        stateAlpha = 1.00f;
                    } else if (hovered) {
                        iconSprite.setColor(new Color(200, 238, 255, 255));
                        stateAlpha = 0.92f;
                    } else {
                        iconSprite.setColor(WARROOM_ICON_IDLE_TINT);
                        stateAlpha = 0.84f;
                    }
                    iconSprite.setAlphaMult(fade * stateAlpha);
                    iconSprite.renderAtCenter(x + 18f, y + 17f);
                    iconSprite.setCenter(prevCx, prevCy);
                }
            } catch (Throwable ignored) {
            }
        } else {
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glColor4f(1f, 1f, 1f, 1f);
        }
    }

    private static final Map<String, String> uiLabelLastTextCache = new HashMap<>();
    private static final Map<String, Float> uiLabelWidthCache = new HashMap<>();
    private static final Map<String, Float> uiLabelHeightCache = new HashMap<>();

    static float getCachedUiLabelWidth(String key, LabelAPI lbl, String text) {
        if (lbl == null) return 0f;
        Float w = uiLabelWidthCache.get(key);
        if (w == null) {
            w = Float.valueOf(lbl.computeTextWidth(text));
            uiLabelWidthCache.put(key, w);
        }
        return w.floatValue();
    }

    static float getCachedUiLabelHeight(String key, LabelAPI lbl, String text) {
        if (lbl == null) return 0f;
        Float h = uiLabelHeightCache.get(key);
        if (h == null) {
            h = Float.valueOf(lbl.computeTextHeight(text));
            uiLabelHeightCache.put(key, h);
        }
        return h.floatValue();
    }

    static void drawLabelCached(String key, LabelAPI lbl, String text, float x, float y, float alpha) {
        if (lbl == null) return;
        float tw = getCachedUiLabelWidth(key, lbl, text);
        float th = getCachedUiLabelHeight(key, lbl, text);
        lbl.getPosition().setSize(tw + 10f, th + 4f);
        lbl.getPosition().setLocation(x, y);
        lbl.render(alpha);
    }

    static void drawLabel(LabelAPI lbl, String text, float x, float y, float alpha) {
        if (lbl == null) return;
        float tw = lbl.computeTextWidth(text);
        float th = lbl.computeTextHeight(text);
        lbl.getPosition().setSize(tw + 10f, th + 4f);
        lbl.getPosition().setLocation(x, y);
        lbl.render(alpha);
    }

    static LabelAPI getCachedLabel(String key, String text, String font, Color color) {
        try {
            LabelAPI lbl = uiLabelCache.get(key);
            if (lbl == null) {
                lbl = Global.getSettings().createLabel(text, font);
                uiLabelCache.put(key, lbl);
                uiLabelLastTextCache.put(key, text);
                uiLabelWidthCache.remove(key);
                uiLabelHeightCache.remove(key);
            } else if (!text.equals(uiLabelLastTextCache.get(key))) {
                lbl.setText(text);
                uiLabelLastTextCache.put(key, text);
                uiLabelWidthCache.remove(key);
                uiLabelHeightCache.remove(key);
            }
            lbl.setColor(color);
            return lbl;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static final String[][] WARROOM_OVERLAY_TOOLTIP_SPECS = new String[][]{
            new String[]{
                    "C2 OVERLAY",
                    "Shows OTC orders, battlezones, echelons, and action groups.",
                    "Cycles: Battlezones & Echelons, Battlezones, Echelons, Off."
            },
            new String[]{
                    "DIVISION OVERLAY",
                    "Controls division bubbles and callsign labels on the map.",
                    "Cycles: On, Bubbles Only, Text Only, Off."
            },
            new String[]{
                    "TIME OVERLAY",
                    "Shows division mobility reach and reaction windows.",
                    "Indicates how fast formations close, flank, or disengage."
            },
            new String[]{
                    "SPACE OVERLAY",
                    "Shows controlled and contested battle space.",
                    "Highlights hull footprints, standoff zones, and lanes."
            },
            new String[]{
                    "FIREPOWER OVERLAY",
                    "Shows directional weapon arcs across range bands.",
                    "Highlights sustained, burst, alpha, and crossfire zones."
            },
            new String[]{
                    "CONVERGENCE OVERLAY",
                    "Synthesizes Time, Space, and Firepower into strike windows.",
                    "Highlights synchronized kill zones for Convergence OTC."
            }
    };

    public static String[] getWarroomOverlayTooltipLines(int buttonIndex) {
        if (buttonIndex < 0 || buttonIndex >= WARROOM_OVERLAY_TOOLTIP_SPECS.length) {
            return null;
        }
        return WARROOM_OVERLAY_TOOLTIP_SPECS[buttonIndex];
    }

    public static boolean isWarroomIconCutoutLayered(int iconType) {
        // Time (0) and Space (1) use Transparent Overlap; Firepower (2) and Convergence (3) use Top-Down Cutout Occlusion.
        return iconType == 2 || iconType == 3;
    }

    public static int getHoveredWarroomOverlayButtonIndex(
            float mouseX,
            float mouseY,
            float screenW,
            float screenH,
            boolean showConvergenceBtn) {
        if (mouseX < 0f || mouseY < 0f) return -1;
        if (DivisionOtcCommandManager.pendingCommsAlphaCoreShip != null) return -1;
        float btnX = getOverlayButtonX(screenW);
        if (mouseX < btnX - 2f || mouseX > btnX + BTN_WIDTH + 2f) return -1;
        int maxButtons = showConvergenceBtn ? 6 : 5;
        for (int idx = 0; idx < maxButtons; idx++) {
            float btnY = getOverlayButtonY(screenH, idx);
            if (mouseY >= btnY - 2f && mouseY <= btnY + BTN_HEIGHT + 2f) {
                return idx;
            }
        }
        return -1;
    }

    private static float evalRaisedCosineKernel(float dist) {
        if (dist >= 1.0f) return 0.0f;
        return 0.5f * (1.0f + CombatPhysicsProfile.fastCosDeg(180f * dist));
    }

    public static float computeWarroomIconStepWeight(int step, int totalTiers, float elapsedSec) {
        if (totalTiers <= 0 || step < 0 || step >= totalTiers) return 0f;
        float mod = elapsedSec % WARROOM_ICON_RIPPLE_DURATION;
        if (mod < 0f) mod += WARROOM_ICON_RIPPLE_DURATION;
        float u = mod / WARROOM_ICON_RIPPLE_DURATION;
        float span = totalTiers + 0.35f;
        float wavePos = u * span;
        float w1 = evalRaisedCosineKernel(Math.abs(step - wavePos));
        float w2 = evalRaisedCosineKernel(Math.abs((step + span) - wavePos));
        float w3 = evalRaisedCosineKernel(Math.abs((step - span) - wavePos));
        return Math.max(w1, Math.max(w2, w3));
    }

    public static boolean shouldAnimateWarroomTsfcIcon(boolean active) {
        return active;
    }

    public static float computeWarroomIconEffectiveStepWeight(
            int iconType,
            int step,
            int numSteps,
            boolean active,
            float elapsedSec) {
        if (shouldAnimateWarroomTsfcIcon(active)) {
            return computeWarroomIconStepWeight(step, numSteps, elapsedSec);
        }
        // Static resting SVG opacity hierarchy (Origin brightest -> Outer dimmest, time-invariant when OFF)
        switch (iconType) {
            case 0: // Time (4 circles: BR -> TL)
                if (step == 0) return 1.00f;
                if (step == 1) return 0.43f;
                if (step == 2) return 0.25f;
                return 0.14f;
            case 1: // Space (3 tiers: Flanks -> Mid -> Center)
            case 2: // Firepower (3 cones: Core -> Mid -> Outer)
                if (step == 0) return 1.00f;
                if (step == 1) return 0.32f;
                return 0.16f;
            case 3: // Convergence (3 shapes: Triangle -> Square -> Circle)
                if (step == 0) return 1.00f;
                if (step == 1) return 0.30f;
                return 0.12f;
            default:
                return 0.50f;
        }
    }

    static boolean renderAnimatedTsfcWarroomIcon(
            float cx,
            float cy,
            float iconSize,
            String iconPath,
            boolean active,
            boolean hovered,
            float fade,
            float elapsedSec) {
        if (iconPath == null || fade <= 0.01f) return false;

        if (DIVISION_OVERLAY_ICON_PATH.equals(iconPath)) {
            renderDivisionOverlayVectorIcon(cx, cy, iconSize, divisionOverlayMode, active, hovered, fade);
            return true;
        }

        int iconType;
        if (TIME_ICON_PATH.equals(iconPath)) {
            iconType = 0;
        } else if (SPACE_ICON_PATH.equals(iconPath)) {
            iconType = 1;
        } else if (FIREPOWER_ICON_PATH.equals(iconPath)) {
            iconType = 2;
        } else if (CONVERGENCE_ICON_PATH.equals(iconPath)) {
            iconType = 3;
        } else {
            return false;
        }

        float bgR, bgG, bgB;
        float fgR, fgG, fgB;
        float stateScale;
        if (active) {
            bgR = 0.06f; bgG = 0.18f; bgB = 0.25f;
            fgR = 225f / 255f; fgG = 252f / 255f; fgB = 1.00f;
            stateScale = 1.00f;
        } else if (hovered) {
            bgR = 0.05f; bgG = 0.11f; bgB = 0.15f;
            fgR = 200f / 255f; fgG = 238f / 255f; fgB = 1.00f;
            stateScale = 0.92f;
        } else {
            bgR = 10f / 255f; bgG = 14f / 255f; bgB = 17f / 255f;
            fgR = 170f / 255f; fgG = 222f / 255f; fgB = 1.00f;
            stateScale = 0.80f;
        }

        float iconLeft = cx - iconSize * 0.5f;
        float iconBottom = cy - iconSize * 0.5f;
        float svgScale = iconSize / 64.0f;
        float uiScale = 1.0f;
        try {
            if (Global.getSettings() != null) {
                uiScale = Math.max(1.0f, Global.getSettings().getScreenScaleMult());
            }
        } catch (Throwable ignored) {
        }

        boolean animate = shouldAnimateWarroomTsfcIcon(active);
        boolean cutout = animate && isWarroomIconCutoutLayered(iconType);

        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glEnable(GL11.GL_LINE_SMOOTH);
        GL11.glHint(GL11.GL_LINE_SMOOTH_HINT, GL11.GL_NICEST);

        switch (iconType) {
            case 0: {
                // Time: 4 diagonal circles (Small BR step 0 -> Large TL step 3), Transparent Overlap
                drawWarroomTierCircle(iconLeft, iconBottom, svgScale, uiScale, 21.0f, 21.0f, 17.0f, 2.6f,
                        computeWarroomIconEffectiveStepWeight(0, 3, 4, active, elapsedSec), stateScale, fade, false, bgR, bgG, bgB, fgR, fgG, fgB);
                drawWarroomTierCircle(iconLeft, iconBottom, svgScale, uiScale, 32.0f, 32.0f, 13.0f, 2.6f,
                        computeWarroomIconEffectiveStepWeight(0, 2, 4, active, elapsedSec), stateScale, fade, false, bgR, bgG, bgB, fgR, fgG, fgB);
                drawWarroomTierCircle(iconLeft, iconBottom, svgScale, uiScale, 41.5f, 41.5f, 9.2f, 2.7f,
                        computeWarroomIconEffectiveStepWeight(0, 1, 4, active, elapsedSec), stateScale, fade, false, bgR, bgG, bgB, fgR, fgG, fgB);
                drawWarroomTierCircle(iconLeft, iconBottom, svgScale, uiScale, 50.0f, 50.0f, 5.8f, 2.8f,
                        computeWarroomIconEffectiveStepWeight(0, 0, 4, active, elapsedSec), stateScale, fade, false, bgR, bgG, bgB, fgR, fgG, fgB);
                break;
            }
            case 1: {
                // Space: Flanks (step 0) -> Mid (step 1) -> Center (step 2), Transparent Overlap
                float w2 = computeWarroomIconEffectiveStepWeight(1, 2, 3, active, elapsedSec);
                float w1 = computeWarroomIconEffectiveStepWeight(1, 1, 3, active, elapsedSec);
                float w0 = computeWarroomIconEffectiveStepWeight(1, 0, 3, active, elapsedSec);
                drawWarroomTierRoundedRect(iconLeft, iconBottom, svgScale, uiScale, 15.0f, 15.0f, 34.0f, 34.0f, 2.2f, 2.6f,
                        w2, stateScale, fade, false, bgR, bgG, bgB, fgR, fgG, fgB);
                drawWarroomTierRoundedRect(iconLeft, iconBottom, svgScale, uiScale, 7.0f, 21.0f, 19.0f, 22.0f, 1.8f, 2.6f,
                        w1, stateScale, fade, false, bgR, bgG, bgB, fgR, fgG, fgB);
                drawWarroomTierRoundedRect(iconLeft, iconBottom, svgScale, uiScale, 38.0f, 21.0f, 19.0f, 22.0f, 1.8f, 2.6f,
                        w1, stateScale, fade, false, bgR, bgG, bgB, fgR, fgG, fgB);
                drawWarroomTierRoundedRect(iconLeft, iconBottom, svgScale, uiScale, 2.0f, 26.0f, 11.0f, 12.0f, 1.5f, 2.7f,
                        w0, stateScale, fade, false, bgR, bgG, bgB, fgR, fgG, fgB);
                drawWarroomTierRoundedRect(iconLeft, iconBottom, svgScale, uiScale, 51.0f, 26.0f, 11.0f, 12.0f, 1.5f, 2.7f,
                        w0, stateScale, fade, false, bgR, bgG, bgB, fgR, fgG, fgB);
                break;
            }
            case 2: {
                // Firepower: Core (step 0) -> Mid (step 1) -> Outer (step 2), Top-Down Cutout Occlusion when active
                drawWarroomTierTriangle(iconLeft, iconBottom, svgScale, uiScale,
                        32.0f, 58.0f, 3.0f, 7.0f, 61.0f, 7.0f, 2.6f,
                        computeWarroomIconEffectiveStepWeight(2, 2, 3, active, elapsedSec), stateScale, fade, cutout, bgR, bgG, bgB, fgR, fgG, fgB);
                drawWarroomTierTriangle(iconLeft, iconBottom, svgScale, uiScale,
                        32.0f, 58.0f, 15.0f, 19.0f, 49.0f, 19.0f, 2.7f,
                        computeWarroomIconEffectiveStepWeight(2, 1, 3, active, elapsedSec), stateScale, fade, cutout, bgR, bgG, bgB, fgR, fgG, fgB);
                drawWarroomTierTriangle(iconLeft, iconBottom, svgScale, uiScale,
                        32.0f, 58.0f, 25.0f, 31.0f, 39.0f, 31.0f, 2.8f,
                        computeWarroomIconEffectiveStepWeight(2, 0, 3, active, elapsedSec), stateScale, fade, cutout, bgR, bgG, bgB, fgR, fgG, fgB);
                break;
            }
            case 3: {
                // Convergence: Triangle (step 0) -> Square (step 1) -> Circle (step 2), Top-Down Cutout Occlusion when active
                drawWarroomTierCircle(iconLeft, iconBottom, svgScale, uiScale, 32.0f, 32.0f, 27.5f, 2.5f,
                        computeWarroomIconEffectiveStepWeight(3, 2, 3, active, elapsedSec), stateScale, fade, cutout, bgR, bgG, bgB, fgR, fgG, fgB);
                drawWarroomTierRoundedRect(iconLeft, iconBottom, svgScale, uiScale, 16.0f, 16.0f, 32.0f, 32.0f, 1.4f, 2.3f,
                        computeWarroomIconEffectiveStepWeight(3, 1, 3, active, elapsedSec), stateScale, fade, cutout, bgR, bgG, bgB, fgR, fgG, fgB);
                drawWarroomTierTriangle(iconLeft, iconBottom, svgScale, uiScale,
                        32.0f, 21.5f, 21.8f, 41.5f, 42.2f, 41.5f, 2.2f,
                        computeWarroomIconEffectiveStepWeight(3, 0, 3, active, elapsedSec), stateScale, fade, cutout, bgR, bgG, bgB, fgR, fgG, fgB);
                break;
            }
            default:
                return false;
        }

        GL11.glDisable(GL11.GL_LINE_SMOOTH);
        GL11.glLineWidth(1.0f);
        return true;
    }

    // Precomputed 20 T-junction-free CCW OpenGL triangles (x, glSvgY = 64 - svgY in 64x64 space)
    // decomposing (Solid Filled Equilateral Triangle) minus (Negative-Space Letter 'A') with an open
    // upper counter triangle and pixel-grid-snapped horizontal crossbar & enclosed baseline at 28x28.
    private static final float DIV_TRI_TOP_X = 32.0000f;
    private static final float DIV_TRI_TOP_GLY = 57.0000f;
    private static final float DIV_TRI_BOT_L_X = 10.3081f;
    private static final float DIV_TRI_BOT_R_X = 53.6919f;
    private static final float DIV_TRI_BOT_GLY = 19.4286f;
    private static final float DIV_CNT_TOP_X = 32.0000f;
    private static final float DIV_CNT_TOP_GLY = 37.8462f;
    private static final float DIV_CNT_BOT_L_X = 29.7833f;
    private static final float DIV_CNT_BOT_R_X = 34.2167f;
    private static final float DIV_CNT_BOT_GLY = 32.0000f;
    private static final float[] DIV_OVERLAY_CUTOUT_A_TRIS = new float[]{
            32.0000f, 57.0000f, 22.8449f, 41.1429f, 30.6000f, 41.1429f,
            32.0000f, 57.0000f, 30.6000f, 41.1429f, 33.4000f, 41.1429f,
            32.0000f, 57.0000f, 33.4000f, 41.1429f, 41.1551f, 41.1429f,
            22.8449f, 41.1429f, 14.9269f, 27.4286f, 25.4000f, 27.4286f,
            22.8449f, 41.1429f, 25.4000f, 27.4286f, 30.6000f, 41.1429f,
            33.4000f, 41.1429f, 38.6000f, 27.4286f, 49.0731f, 27.4286f,
            33.4000f, 41.1429f, 49.0731f, 27.4286f, 41.1551f, 41.1429f,
            32.0000f, 37.8462f, 29.7833f, 32.0000f, 34.2167f, 32.0000f,
            28.9167f, 29.7143f, 28.0500f, 27.4286f, 35.9500f, 27.4286f,
            28.9167f, 29.7143f, 35.9500f, 27.4286f, 35.0833f, 29.7143f,
            14.9269f, 27.4286f, 10.3081f, 19.4286f, 25.4000f, 19.4286f,
            14.9269f, 27.4286f, 25.4000f, 19.4286f, 25.4000f, 27.4286f,
            25.4000f, 27.4286f, 25.4000f, 19.4286f, 28.0500f, 19.4286f,
            25.4000f, 27.4286f, 28.0500f, 19.4286f, 28.0500f, 27.4286f,
            28.0500f, 27.4286f, 28.0500f, 19.4286f, 35.9500f, 19.4286f,
            28.0500f, 27.4286f, 35.9500f, 19.4286f, 35.9500f, 27.4286f,
            35.9500f, 27.4286f, 35.9500f, 19.4286f, 38.6000f, 19.4286f,
            35.9500f, 27.4286f, 38.6000f, 19.4286f, 38.6000f, 27.4286f,
            38.6000f, 27.4286f, 38.6000f, 19.4286f, 53.6919f, 19.4286f,
            38.6000f, 27.4286f, 53.6919f, 19.4286f, 49.0731f, 27.4286f
    };

    /**
     * Renders the 4-state Division Overlay Warroom icon in 64x64 SVG vector space:
     *   - Unfilled smooth annulus outer circle (visible in ON and BUBBLES_ONLY)
     *   - Solid filled upward-facing equilateral triangle (always visible in all 4 states)
     *   - Negative-space capital letter 'A' cut cleanly through the filled triangle down to
     *     the button cavity (visible in ON and TEXT_ONLY; solid uncarved triangle otherwise)
     */
    private static void renderDivisionOverlayVectorIcon(
            float cx,
            float cy,
            float iconSize,
            DivisionOverlayMode mode,
            boolean active,
            boolean hovered,
            float fade) {
        DivisionOverlayMode effMode = (mode != null) ? mode : DivisionOverlayMode.ON;
        float fgR, fgG, fgB, fillAlpha, ringAlpha;
        if (active) {
            fgR = 225f / 255f; fgG = 252f / 255f; fgB = 1.00f;
            fillAlpha = 0.96f;
            ringAlpha = 0.94f;
        } else if (hovered) {
            fgR = 200f / 255f; fgG = 238f / 255f; fgB = 1.00f;
            fillAlpha = 0.90f;
            ringAlpha = 0.86f;
        } else {
            fgR = 170f / 255f; fgG = 222f / 255f; fgB = 1.00f;
            fillAlpha = 0.80f;
            ringAlpha = 0.76f;
        }

        float iconLeft = cx - iconSize * 0.5f;
        float iconBottom = cy - iconSize * 0.5f;
        float svgScale = iconSize / 64.0f;
        float uiScale = 1.0f;
        try {
            if (Global.getSettings() != null) {
                uiScale = Math.max(1.0f, Global.getSettings().getScreenScaleMult());
            }
        } catch (Throwable ignored) {
        }

        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glEnable(GL11.GL_LINE_SMOOTH);
        GL11.glHint(GL11.GL_LINE_SMOOTH_HINT, GL11.GL_NICEST);

        // 1. Unfilled outer bubble ring: uniform GL_QUAD_STRIP annulus + anti-aliased inner/outer rims
        if (isDivisionOverlayIconCircleVisible(effMode)) {
            float ccx = iconLeft + 32.0f * svgScale;
            float ccy = iconBottom + 32.0f * svgScale;
            float rIn = 27.20f * svgScale;
            float rOut = 29.60f * svgScale;
            GL11.glColor4f(fgR, fgG, fgB, ringAlpha * fade);
            GL11.glBegin(GL11.GL_QUAD_STRIP);
            for (int i = 0; i <= 36; i++) {
                int k = (i == 36) ? 0 : i;
                float ux = UNIT_COS_36[k];
                float uy = UNIT_SIN_36[k];
                GL11.glVertex2f(ccx + ux * rIn, ccy + uy * rIn);
                GL11.glVertex2f(ccx + ux * rOut, ccy + uy * rOut);
            }
            GL11.glEnd();

            GL11.glLineWidth(Math.max(1.0f, 1.0f * uiScale));
            GL11.glColor4f(fgR, fgG, fgB, ringAlpha * 0.65f * fade);
            GL11.glBegin(GL11.GL_LINE_LOOP);
            for (int i = 0; i < 36; i++) {
                GL11.glVertex2f(ccx + UNIT_COS_36[i] * rIn, ccy + UNIT_SIN_36[i] * rIn);
            }
            GL11.glEnd();
            GL11.glBegin(GL11.GL_LINE_LOOP);
            for (int i = 0; i < 36; i++) {
                GL11.glVertex2f(ccx + UNIT_COS_36[i] * rOut, ccy + UNIT_SIN_36[i] * rOut);
            }
            GL11.glEnd();
        }

        // 2. Filled upward-facing triangle (with negative-space 'A' cut into it when Text is enabled)
        if (isDivisionOverlayIconTriangleVisible(effMode)) {
            float tx1 = iconLeft + DIV_TRI_TOP_X * svgScale;
            float ty1 = iconBottom + DIV_TRI_TOP_GLY * svgScale;
            float tx2 = iconLeft + DIV_TRI_BOT_L_X * svgScale;
            float ty2 = iconBottom + DIV_TRI_BOT_GLY * svgScale;
            float tx3 = iconLeft + DIV_TRI_BOT_R_X * svgScale;
            float ty3 = ty2;

            GL11.glColor4f(fgR, fgG, fgB, fillAlpha * fade);
            if (isDivisionOverlayIconLetterACutout(effMode)) {
                GL11.glBegin(GL11.GL_TRIANGLES);
                for (int i = 0; i < DIV_OVERLAY_CUTOUT_A_TRIS.length; i += 6) {
                    GL11.glVertex2f(
                            iconLeft + DIV_OVERLAY_CUTOUT_A_TRIS[i] * svgScale,
                            iconBottom + DIV_OVERLAY_CUTOUT_A_TRIS[i + 1] * svgScale);
                    GL11.glVertex2f(
                            iconLeft + DIV_OVERLAY_CUTOUT_A_TRIS[i + 2] * svgScale,
                            iconBottom + DIV_OVERLAY_CUTOUT_A_TRIS[i + 3] * svgScale);
                    GL11.glVertex2f(
                            iconLeft + DIV_OVERLAY_CUTOUT_A_TRIS[i + 4] * svgScale,
                            iconBottom + DIV_OVERLAY_CUTOUT_A_TRIS[i + 5] * svgScale);
                }
                GL11.glEnd();

                // Crisp subpixel AA tip along the positive-space inner counter triangle above the crossbar
                GL11.glLineWidth(Math.max(1.0f, 0.90f * uiScale));
                GL11.glColor4f(fgR, fgG, fgB, fillAlpha * 0.55f * fade);
                float cxTop = iconLeft + DIV_CNT_TOP_X * svgScale;
                float cyTop = iconBottom + DIV_CNT_TOP_GLY * svgScale;
                float cyBot = iconBottom + DIV_CNT_BOT_GLY * svgScale;
                GL11.glBegin(GL11.GL_LINES);
                GL11.glVertex2f(cxTop, cyTop);
                GL11.glVertex2f(iconLeft + DIV_CNT_BOT_L_X * svgScale, cyBot);
                GL11.glVertex2f(cxTop, cyTop);
                GL11.glVertex2f(iconLeft + DIV_CNT_BOT_R_X * svgScale, cyBot);
                GL11.glEnd();
            } else {
                GL11.glBegin(GL11.GL_TRIANGLES);
                GL11.glVertex2f(tx1, ty1);
                GL11.glVertex2f(tx2, ty2);
                GL11.glVertex2f(tx3, ty3);
                GL11.glEnd();
            }

            // Anti-aliased outer triangle perimeter rim so diagonal 60-deg edges stay silky smooth
            GL11.glLineWidth(Math.max(1.0f, 1.05f * uiScale));
            GL11.glColor4f(fgR, fgG, fgB, fillAlpha * 0.85f * fade);
            GL11.glBegin(GL11.GL_LINE_LOOP);
            GL11.glVertex2f(tx1, ty1);
            GL11.glVertex2f(tx2, ty2);
            GL11.glVertex2f(tx3, ty3);
            GL11.glEnd();
        }

        GL11.glDisable(GL11.GL_LINE_SMOOTH);
        GL11.glLineWidth(1.0f);
    }

    private static void applyWarroomTierColor(
            float weight,
            float stateScale,
            float fade,
            boolean cutoutOpaque,
            boolean isStroke,
            float bgR, float bgG, float bgB,
            float fgR, float fgG, float fgB) {
        float minA = isStroke ? 0.28f : 0.06f;
        float maxA = isStroke ? 1.00f : 0.94f;
        float alpha = (minA + (maxA - minA) * weight) * stateScale;
        if (cutoutOpaque) {
            float r = bgR + (fgR - bgR) * alpha;
            float g = bgG + (fgG - bgG) * alpha;
            float b = bgB + (fgB - bgB) * alpha;
            GL11.glColor4f(r, g, b, fade);
        } else {
            GL11.glColor4f(fgR, fgG, fgB, alpha * fade);
        }
    }

    private static void drawWarroomTierCircle(
            float iconLeft, float iconBottom, float svgScale, float uiScale,
            float svgCx, float svgCy, float svgR, float svgStrokeW,
            float weight, float stateScale, float fade, boolean cutoutOpaque,
            float bgR, float bgG, float bgB, float fgR, float fgG, float fgB) {
        float cx = iconLeft + svgCx * svgScale;
        float cy = iconBottom + (64.0f - svgCy) * svgScale;
        float r = svgR * svgScale;

        applyWarroomTierColor(weight, stateScale, fade, cutoutOpaque, false, bgR, bgG, bgB, fgR, fgG, fgB);
        GL11.glBegin(GL11.GL_TRIANGLE_FAN);
        GL11.glVertex2f(cx, cy);
        for (int i = 0; i <= 36; i++) {
            int k = (i == 36) ? 0 : i;
            GL11.glVertex2f(cx + UNIT_COS_36[k] * r, cy + UNIT_SIN_36[k] * r);
        }
        GL11.glEnd();

        GL11.glLineWidth(Math.max(1.0f, svgStrokeW * svgScale * uiScale));
        applyWarroomTierColor(weight, stateScale, fade, cutoutOpaque, true, bgR, bgG, bgB, fgR, fgG, fgB);
        GL11.glBegin(GL11.GL_LINE_LOOP);
        for (int i = 0; i < 36; i++) {
            GL11.glVertex2f(cx + UNIT_COS_36[i] * r, cy + UNIT_SIN_36[i] * r);
        }
        GL11.glEnd();
    }

    private static void drawWarroomTierRoundedRect(
            float iconLeft, float iconBottom, float svgScale, float uiScale,
            float svgX, float svgY, float svgW, float svgH, float svgRx, float svgStrokeW,
            float weight, float stateScale, float fade, boolean cutoutOpaque,
            float bgR, float bgG, float bgB, float fgR, float fgG, float fgB) {
        float x0 = iconLeft + svgX * svgScale;
        float x1 = iconLeft + (svgX + svgW) * svgScale;
        float y1 = iconBottom + (64.0f - svgY) * svgScale;
        float y0 = iconBottom + (64.0f - (svgY + svgH)) * svgScale;
        float rad = Math.min(svgRx * svgScale, Math.min(x1 - x0, y1 - y0) * 0.45f);
        float midX = (x0 + x1) * 0.5f;
        float midY = (y0 + y1) * 0.5f;

        applyWarroomTierColor(weight, stateScale, fade, cutoutOpaque, false, bgR, bgG, bgB, fgR, fgG, fgB);
        GL11.glBegin(GL11.GL_TRIANGLE_FAN);
        GL11.glVertex2f(midX, midY);
        emitWarroomRoundedRectPerimeter(x0, y0, x1, y1, rad, true);
        GL11.glEnd();

        GL11.glLineWidth(Math.max(1.0f, svgStrokeW * svgScale * uiScale));
        applyWarroomTierColor(weight, stateScale, fade, cutoutOpaque, true, bgR, bgG, bgB, fgR, fgG, fgB);
        GL11.glBegin(GL11.GL_LINE_LOOP);
        emitWarroomRoundedRectPerimeter(x0, y0, x1, y1, rad, false);
        GL11.glEnd();
    }

    private static void emitWarroomRoundedRectPerimeter(
            float x0, float y0, float x1, float y1, float rad, boolean closeLoop) {
        float trX = x1 - rad, trY = y1 - rad;
        float tlX = x0 + rad, tlY = y1 - rad;
        float blX = x0 + rad, blY = y0 + rad;
        float brX = x1 - rad, brY = y0 + rad;
        for (int i = 0; i <= 9; i += 3) {
            GL11.glVertex2f(trX + UNIT_COS_36[i] * rad, trY + UNIT_SIN_36[i] * rad);
        }
        for (int i = 9; i <= 18; i += 3) {
            GL11.glVertex2f(tlX + UNIT_COS_36[i] * rad, tlY + UNIT_SIN_36[i] * rad);
        }
        for (int i = 18; i <= 27; i += 3) {
            GL11.glVertex2f(blX + UNIT_COS_36[i] * rad, blY + UNIT_SIN_36[i] * rad);
        }
        for (int i = 27; i <= 33; i += 3) {
            GL11.glVertex2f(brX + UNIT_COS_36[i] * rad, brY + UNIT_SIN_36[i] * rad);
        }
        GL11.glVertex2f(brX + UNIT_COS_36[0] * rad, brY + UNIT_SIN_36[0] * rad);
        if (closeLoop) {
            GL11.glVertex2f(trX + UNIT_COS_36[0] * rad, trY + UNIT_SIN_36[0] * rad);
        }
    }

    private static void drawWarroomTierTriangle(
            float iconLeft, float iconBottom, float svgScale, float uiScale,
            float sx1, float sy1, float sx2, float sy2, float sx3, float sy3, float svgStrokeW,
            float weight, float stateScale, float fade, boolean cutoutOpaque,
            float bgR, float bgG, float bgB, float fgR, float fgG, float fgB) {
        float x1 = iconLeft + sx1 * svgScale;
        float y1 = iconBottom + (64.0f - sy1) * svgScale;
        float x2 = iconLeft + sx2 * svgScale;
        float y2 = iconBottom + (64.0f - sy2) * svgScale;
        float x3 = iconLeft + sx3 * svgScale;
        float y3 = iconBottom + (64.0f - sy3) * svgScale;

        applyWarroomTierColor(weight, stateScale, fade, cutoutOpaque, false, bgR, bgG, bgB, fgR, fgG, fgB);
        GL11.glBegin(GL11.GL_TRIANGLES);
        GL11.glVertex2f(x1, y1);
        GL11.glVertex2f(x2, y2);
        GL11.glVertex2f(x3, y3);
        GL11.glEnd();

        float lw = Math.max(1.0f, svgStrokeW * svgScale * uiScale);
        GL11.glLineWidth(lw);
        applyWarroomTierColor(weight, stateScale, fade, cutoutOpaque, true, bgR, bgG, bgB, fgR, fgG, fgB);
        GL11.glBegin(GL11.GL_LINE_LOOP);
        GL11.glVertex2f(x1, y1);
        GL11.glVertex2f(x2, y2);
        GL11.glVertex2f(x3, y3);
        GL11.glEnd();
    }

    static void renderWarroomOverlayButtonTooltip(
            int buttonIdx,
            float btnX,
            float btnY,
            boolean active,
            float screenW,
            float screenH,
            float fade) {
        String[] spec = getWarroomOverlayTooltipLines(buttonIdx);
        if (spec == null || spec.length < 3 || fade <= 0.05f) return;

        String titleText = spec[0];
        String line1Text = spec[1];
        String line2Text = spec[2];
        String statusText;
        if (buttonIdx == 0) {
            statusText = "[" + c2OverlayMode.displayName.toUpperCase(Locale.ROOT) + "]";
        } else if (buttonIdx == 1) {
            statusText = "[" + divisionOverlayMode.displayName.toUpperCase(Locale.ROOT) + "]";
        } else {
            statusText = active ? "[ON]" : "[OFF]";
        }

        Color titleColor = active ? new Color(225, 252, 255, 255) : new Color(185, 232, 255, 255);
        Color statusColor = active ? new Color(110, 245, 165, 255) : new Color(145, 182, 202, 255);
        Color bodyColor = new Color(212, 236, 248, 255);

        String kTitle = "wr_tip_hdr_" + buttonIdx;
        String kStatus;
        if (buttonIdx == 0) {
            kStatus = "wr_tip_st_0_" + c2OverlayMode.ordinal();
        } else if (buttonIdx == 1) {
            kStatus = "wr_tip_st_1_" + divisionOverlayMode.ordinal();
        } else {
            kStatus = "wr_tip_st_" + buttonIdx + (active ? "_on" : "_off");
        }
        String kLine1 = "wr_tip_l1_" + buttonIdx;
        String kLine2 = "wr_tip_l2_" + buttonIdx;

        LabelAPI titleLbl = getCachedLabel(kTitle, titleText, Fonts.ORBITRON_12, titleColor);
        LabelAPI statusLbl = getCachedLabel(kStatus, statusText, Fonts.ORBITRON_12, statusColor);
        LabelAPI line1Lbl = getCachedLabel(kLine1, line1Text, Fonts.DEFAULT_SMALL, bodyColor);
        LabelAPI line2Lbl = getCachedLabel(kLine2, line2Text, Fonts.DEFAULT_SMALL, bodyColor);
        if (titleLbl == null || line1Lbl == null || line2Lbl == null) return;

        float titleW = getCachedUiLabelWidth(kTitle, titleLbl, titleText);
        float titleH = getCachedUiLabelHeight(kTitle, titleLbl, titleText);
        float statusW = statusLbl != null ? getCachedUiLabelWidth(kStatus, statusLbl, statusText) : 0f;
        float statusH = statusLbl != null ? getCachedUiLabelHeight(kStatus, statusLbl, statusText) : titleH;
        float line1W = getCachedUiLabelWidth(kLine1, line1Lbl, line1Text);
        float line2W = getCachedUiLabelWidth(kLine2, line2Lbl, line2Text);

        float padX = 12f;
        float headerBandH = 24f;
        float bodyBandH = 46f;
        float boxH = headerBandH + bodyBandH;
        float contentW = Math.max(titleW + 20f + statusW, Math.max(line1W, line2W));
        float boxW = Math.round(contentW + padX * 2f);

        float boxX = Math.max(12f, Math.round(btnX - 10f - boxW));
        float boxY = Math.round(btnY + (BTN_SQUARE_H - boxH) * 0.5f);
        if (boxY < 12f) boxY = 12f;
        if (boxY + boxH > screenH - 12f) boxY = screenH - boxH - 12f;

        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);

        GL11.glBegin(GL11.GL_QUADS);
        // Drop shadow
        GL11.glColor4f(0.01f, 0.02f, 0.04f, 0.76f * fade);
        GL11.glVertex2f(boxX - 4f, boxY - 4f);
        GL11.glVertex2f(boxX + boxW + 4f, boxY - 4f);
        GL11.glVertex2f(boxX + boxW + 4f, boxY + boxH + 4f);
        GL11.glVertex2f(boxX - 4f, boxY + boxH + 4f);

        // Main dark Warroom tooltip body
        GL11.glColor4f(8f / 255f, 14f / 255f, 20f / 255f, 0.96f * fade);
        GL11.glVertex2f(boxX, boxY);
        GL11.glVertex2f(boxX + boxW, boxY);
        GL11.glVertex2f(boxX + boxW, boxY + boxH);
        GL11.glVertex2f(boxX, boxY + boxH);

        // Header strip
        GL11.glColor4f(0.08f, 0.23f, 0.33f, (active ? 0.88f : 0.72f) * fade);
        GL11.glVertex2f(boxX + 1f, boxY + bodyBandH);
        GL11.glVertex2f(boxX + boxW - 1f, boxY + bodyBandH);
        GL11.glVertex2f(boxX + boxW - 1f, boxY + boxH - 1f);
        GL11.glVertex2f(boxX + 1f, boxY + boxH - 1f);
        GL11.glEnd();

        // Outer border & header separator
        GL11.glLineWidth(1.2f);
        if (active) {
            GL11.glColor4f(0.42f, 0.90f, 1.00f, 0.95f * fade);
        } else {
            GL11.glColor4f(0.35f, 0.72f, 0.88f, 0.92f * fade);
        }
        GL11.glBegin(GL11.GL_LINE_LOOP);
        GL11.glVertex2f(boxX, boxY);
        GL11.glVertex2f(boxX + boxW, boxY);
        GL11.glVertex2f(boxX + boxW, boxY + boxH);
        GL11.glVertex2f(boxX, boxY + boxH);
        GL11.glEnd();

        GL11.glLineWidth(1.0f);
        GL11.glColor4f(0.24f, 0.56f, 0.72f, 0.65f * fade);
        GL11.glBegin(GL11.GL_LINES);
        GL11.glVertex2f(boxX + 1f, boxY + bodyBandH);
        GL11.glVertex2f(boxX + boxW - 1f, boxY + bodyBandH);
        GL11.glEnd();

        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glColor4f(1f, 1f, 1f, 1f);

        float headerMidY = boxY + bodyBandH + headerBandH * 0.5f;
        drawLabelCached(kTitle, titleLbl, titleText, boxX + padX, Math.round(headerMidY - titleH * 0.5f), fade);
        if (statusLbl != null) {
            drawLabelCached(
                    kStatus,
                    statusLbl,
                    statusText,
                    Math.round(boxX + boxW - padX - statusW),
                    Math.round(headerMidY - statusH * 0.5f),
                    fade);
        }
        drawLabelCached(kLine1, line1Lbl, line1Text, boxX + padX, boxY + 25f, fade);
        drawLabelCached(kLine2, line2Lbl, line2Text, boxX + padX, boxY + 7f, fade);
    }

    private static void renderScratchDirectionalGradient(
            float cx, float cy, float r, float g, float b, float centerAlpha) {
        float midAlpha = centerAlpha * 0.48f;
        GL11.glBegin(GL11.GL_TRIANGLE_FAN);
        GL11.glColor4f(r, g, b, centerAlpha);
        GL11.glVertex2f(cx, cy);
        GL11.glColor4f(r, g, b, midAlpha);
        for (int i = 0; i <= 48; i++) {
            int idx = (i == 48) ? 0 : i;
            GL11.glVertex2f(SCRATCH_TIME_MID_X[idx], SCRATCH_TIME_MID_Y[idx]);
        }
        GL11.glEnd();

        GL11.glBegin(GL11.GL_QUAD_STRIP);
        for (int i = 0; i <= 48; i++) {
            int idx = (i == 48) ? 0 : i;
            GL11.glColor4f(r, g, b, midAlpha);
            GL11.glVertex2f(SCRATCH_TIME_MID_X[idx], SCRATCH_TIME_MID_Y[idx]);
            GL11.glColor4f(r, g, b, 0.0f);
            GL11.glVertex2f(SCRATCH_TIME_OUTER_X[idx], SCRATCH_TIME_OUTER_Y[idx]);
        }
        GL11.glEnd();
    }

    /**
     * Renders high-contrast weapon firing arcs in world coordinates when any TSFC overlay is active in the
     * Captaincy or Camera Feed (F) view, matching vanilla Starsector's {@code com.fs.starfarer.renderers.super}
     * ({@code CombatState.arcRenderer}) and {@code com.fs.starfarer.renderers.E} geometry 1:1 across EVERY weapon
     * in the active weapon group:
     *  - When the active weapon group is {@code ALTERNATING}, renders {@code selectedGroup.getActiveWeapon()}.
     *  - When the active weapon group is {@code LINKED}, renders EVERY weapon in {@code selectedGroup.getWeaponsCopy()}
     *    that has ammo ({@code w.getAmmo() != 0 || w.getSpec().getAmmoPerSecond() > 0f}), without skipping paired or
     *    wing-mounted weapons (such as dual Rift Lances on a Ziggurat).
     *  - Uses {@code slot.computePosition(focusShip)}, {@code slot.getArc()} (with vanilla's {@code 0.0f -> 3.0f}
     *    hardpoint arc expansion scaled by {@code animProgress}), {@code focusShip.getFacing() + slot.getAngle()},
     *    and {@code w.getDisplayArcRadius()}.
     *  - Draws the exact vanilla elements with a high-contrast dark obsidian under-casing and bright warm ivory-gold
     *    over-stroke:
     *      1. Inner 125-su range subdivision arcs ({@code stepRadius * i}) spanning {@code [arcFacing - arc/2 - 2 .. arcFacing + arc/2 + 2]}.
     *      2. Outer maximum range arc ({@code radius}) spanning {@code [arcFacing - arc/2 .. arcFacing + arc/2]} with
     *         vanilla's exact {@code ceil((spanRad * r) / 50.0f)} multiple-of-4 segment count at {@code r - 1.0f}.
     *      3. Left and right radial boundary lines from {@code 0.0f} to {@code stepRadius} (8-unit dashed) and from
     *         {@code stepRadius} to {@code radius} (solid).
     *      4. Live barrel aim & recoil spread ladder bars along {@code w.getCurrAngle()} at every {@code stepRadius * i}
     *         and {@code radius} with minimum width {@code 15.0f} world units.
     */
    public static void renderHighContrastCaptaincyFiringArcsWorldSpace(
            CombatEngineAPI engine,
            ViewportAPI viewport,
            ShipAPI focusShip,
            float alphaMult) {
        renderHighContrastCaptaincyFiringArcsWorldSpace(engine, viewport, focusShip, alphaMult, 1.0f);
    }

    public static void renderHighContrastCaptaincyFiringArcsWorldSpace(
            CombatEngineAPI engine,
            ViewportAPI viewport,
            ShipAPI focusShip,
            float alphaMult,
            float animProgress) {
        renderHighContrastCaptaincyFiringArcsWorldSpace(
                engine,
                viewport,
                focusShip,
                focusShip != null ? focusShip.getSelectedGroupAPI() : null,
                alphaMult,
                animProgress);
    }

    public static void renderHighContrastCaptaincyFiringArcsWorldSpace(
            CombatEngineAPI engine,
            ViewportAPI viewport,
            ShipAPI focusShip,
            com.fs.starfarer.api.combat.WeaponGroupAPI selectedGroup,
            float alphaMult,
            float animProgress) {
        if (engine == null || viewport == null || focusShip == null) return;
        if (focusShip.isHulk() || !focusShip.isAlive() || focusShip.getLocation() == null) return;
        if (alphaMult <= 0.02f || animProgress <= 0.005f) return;

        if (selectedGroup == null) return;

        float alpha = Math.min(1.0f, Math.max(0.55f, alphaMult)) * Math.min(1.0f, animProgress);

        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glEnable(GL11.GL_BLEND);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glEnable(GL11.GL_LINE_SMOOTH);
        GL11.glHint(GL11.GL_LINE_SMOOTH_HINT, GL11.GL_NICEST);

        if (selectedGroup.getType() == com.fs.starfarer.api.loading.WeaponGroupType.ALTERNATING) {
            WeaponAPI activeWeapon = selectedGroup.getActiveWeapon();
            if (activeWeapon != null) {
                renderSingleWeaponVanillaMatchedHighContrastArcWorld(focusShip, activeWeapon, alpha, animProgress);
            }
        } else {
            List<WeaponAPI> weapons = selectedGroup.getWeaponsCopy();
            if (weapons != null) {
                for (int i = 0, n = weapons.size(); i < n; i++) {
                    WeaponAPI w = weapons.get(i);
                    if (w != null) {
                        renderSingleWeaponVanillaMatchedHighContrastArcWorld(focusShip, w, alpha, animProgress);
                    }
                }
            }
        }

        GL11.glPopAttrib();
    }

    private static void renderSingleWeaponVanillaMatchedHighContrastArcWorld(
            ShipAPI ship,
            WeaponAPI w,
            float alpha,
            float animProgress) {
        if (w.getAmmo() == 0) {
            if (w.getSpec() == null || w.getSpec().getAmmoPerSecond() <= 0f) {
                return;
            }
        }
        WeaponSlotAPI slot = w.getSlot();
        Vector2f pos = (slot != null) ? slot.computePosition(ship) : w.getLocation();
        if (pos == null) return;
        float wx = pos.x;
        float wy = pos.y;

        float arc = (slot != null) ? slot.getArc() : w.getArc();
        if (arc == 0.0f) {
            arc = 3.0f;
        }
        arc *= animProgress;

        float slotAngle = (slot != null) ? slot.getAngle() : w.getArcFacing();
        float arcFacing = ship.getFacing() + slotAngle;
        float radius = w.getDisplayArcRadius() > 1f ? w.getDisplayArcRadius() : w.getRange();
        if (radius <= 10f) return;

        float numTicks = (float) Math.floor(radius / 125.0f);
        if (numTicks < 1.0f) numTicks = 1.0f;
        float maxArcRings = Math.min(10.0f, numTicks);
        float stepRadius = radius / numTicks;

        float currAngle = w.getCurrAngle();
        float spread = Math.max(0f, w.getCurrSpread());

        boolean disabled = w.isDisabled() || w.isForceDisabled() || w.isPermanentlyDisabled();
        float fgR = 1.00f;
        float fgG = disabled ? 0.34f : 0.97f;
        float fgB = disabled ? 0.20f : 0.80f;

        float halfArc = arc * 0.5f;
        float leftDeg = arcFacing - halfArc;
        float rightDeg = arcFacing + halfArc;

        // 1. Inner concentric range subdivision arcs (stepRadius * i for i = 1 .. maxArcRings - 1)
        for (int i = 1; i < (int) maxArcRings; i++) {
            float ringR = stepRadius * i;
            drawVanillaMatchedArcCurveWorld(
                    wx, wy, leftDeg - 2.0f, rightDeg + 2.0f, ringR,
                    0.0f, 0.0f, 0.0f, 0.20f * alpha, 0.56f * alpha, 2.4f,
                    fgR, fgG, fgB, 0.22f * alpha, 0.64f * alpha, 1.2f);
        }

        // 2. Outer maximum range arc at radius
        drawVanillaMatchedArcCurveWorld(
                wx, wy, leftDeg, rightDeg, radius,
                0.0f, 0.0f, 0.0f, 0.46f * alpha, 0.84f * alpha, 2.8f,
                fgR, fgG, fgB, 0.52f * alpha, 0.92f * alpha, 1.5f);

        // 3. Left and right radial boundary lines:
        //    - Inner dashed segment from 0.0f to stepRadius (8.0f dash interval)
        //    - Outer solid segment from stepRadius to radius
        if (arc < 359.5f) {
            drawVanillaMatchedRadialLineWorld(
                    wx, wy, leftDeg, true, 8.0f, 0.0f, stepRadius,
                    0.0f, 0.0f, 0.0f, 0.32f * alpha, 0.60f * alpha, 2.5f,
                    fgR, fgG, fgB, 0.36f * alpha, 0.66f * alpha, 1.3f);
            drawVanillaMatchedRadialLineWorld(
                    wx, wy, rightDeg, true, 8.0f, 0.0f, stepRadius,
                    0.0f, 0.0f, 0.0f, 0.32f * alpha, 0.60f * alpha, 2.5f,
                    fgR, fgG, fgB, 0.36f * alpha, 0.66f * alpha, 1.3f);

            if (radius > stepRadius + 1f) {
                drawVanillaMatchedRadialLineWorld(
                        wx, wy, leftDeg, false, 0.0f, stepRadius, radius - stepRadius,
                        0.0f, 0.0f, 0.0f, 0.60f * alpha, 0.84f * alpha, 2.7f,
                        fgR, fgG, fgB, 0.66f * alpha, 0.92f * alpha, 1.5f);
                drawVanillaMatchedRadialLineWorld(
                        wx, wy, rightDeg, false, 0.0f, stepRadius, radius - stepRadius,
                        0.0f, 0.0f, 0.0f, 0.60f * alpha, 0.84f * alpha, 2.7f,
                        fgR, fgG, fgB, 0.66f * alpha, 0.92f * alpha, 1.5f);
            }
        }

        // 4. Live barrel aim & recoil spread ladder bars along currAngle at stepRadius * i and radius
        for (int i = 1; i <= (int) numTicks; i++) {
            float tickR = (i < (int) numTicks) ? (stepRadius * i) : radius;
            drawVanillaMatchedAimBarWorld(
                    wx, wy, currAngle, spread, tickR,
                    0.0f, 0.0f, 0.0f, 0.88f * alpha, 3.4f,
                    fgR, fgG, fgB, 0.94f * alpha, 1.8f);
        }
    }

    private static final float[] SCRATCH_C2_SLOT_X = new float[64];
            private static final float[] SCRATCH_C2_SLOT_Y = new float[64];

            /**
            * Renders the Command & Control (C2) Overlay in screen space (and 1:1 world space on BELOW_SHIPS_LAYER when
            * {@code drawScreenLabels == false}):
            *  1. 2D Oriented Fleet Echelon Frame (VAN / CENTER / REAR spatial bands orthogonal to the OTC Threat Axis,
            *     Main Body Centroid diamond, Threat Axis spine vector, and Reserve pocket).
            *  2. Intra-Division Doctrinal Ship Slot Chevrons & Per-Ship Slot Tethers (mint-cyan = normal slot,
            *     amber = Double-Line Relief rear rank, coral = detached straggler).
            *  3. Active Setpiece / Multi-Division StrikePlan staging markers & Warroom C2 header/band labels.
            */
            public static void renderC2OverlayScreenSpace(
                CombatEngineAPI engine,
                float scale,
                float offsetX,
                float offsetY,
                float fade,
                BattleGroupState playerGroup,
                BattleGroupState alliedAiGroup,
                boolean drawScreenLabels) {
            if (!c2OverlayVisible || engine == null || scale <= 1e-5f || fade <= 0.02f) return;

            float now = engine.getTotalElapsedTime(false);
            GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
            GL11.glPushMatrix();
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glEnable(GL11.GL_LINE_SMOOTH);

            renderBattleGroupC2Geometry(engine, playerGroup, false, scale, offsetX, offsetY, fade, now);
            if (alliedAiGroup != null && !alliedAiGroup.divisions.isEmpty()) {
                renderBattleGroupC2Geometry(engine, alliedAiGroup, true, scale, offsetX, offsetY, fade * 0.85f, now);
            }

            GL11.glPopMatrix();
            GL11.glPopAttrib();

            if (drawScreenLabels) {
                renderBattleGroupC2Labels(engine, playerGroup, false, scale, offsetX, offsetY, fade, now);
                if (alliedAiGroup != null && !alliedAiGroup.divisions.isEmpty()) {
                    renderBattleGroupC2Labels(engine, alliedAiGroup, true, scale, offsetX, offsetY, fade * 0.85f, now);
                }
                renderWarroomC2HeaderStrip(engine, playerGroup, fade);
            }
            }

            private static void renderBattleGroupC2Geometry(
                CombatEngineAPI engine,
                BattleGroupState group,
                boolean isAllied,
                float scale,
                float offsetX,
                float offsetY,
                float fade,
                float now) {
            if (group == null || group.divisions.isEmpty()) return;
            boolean hasFleetFormation = group.activeFleetWideFormation != PermanentDivisionManager.FleetWideFormation.NONE;
            // Strictly read-only 60 Hz rendering: echelon frame is maintained by OtcAI on periodic C2 ticks.

            float ax = group.echelonFrameInitialized ? group.echelonAxisX : 0f;
            float ay = group.echelonFrameInitialized ? group.echelonAxisY : (group.side == 0 ? 1f : -1f);
            float px = ay;
            float py = -ax;
            float ox = group.echelonAnchor.x;
            float oy = group.echelonAnchor.y;
            float hw = Math.max(600f, group.echelonHalfWidth);

            boolean linearStickActive = group.activeSpatialPrimitive != DivisionModel.OtcSpatialPrimitive.FIRE_CONTROL_SECTORS
                    && !(group.activeSpatialPrimitive == DivisionModel.OtcSpatialPrimitive.VETO_ENVELOPES && group.mainBodyContactDeveloped)
                    && group.activeOperationalGeometry != DivisionModel.OtcOperationalGeometry.CONVERGENT_WOLFPACKS
                    && group.activeOperationalGeometry != DivisionModel.OtcOperationalGeometry.CARRIER_GUIDED_BREAKWATER;

            if (echelonsOverlayVisible && hasFleetFormation && group.echelonFrameInitialized && linearStickActive) {
            float sRearBack = group.echelonRearBackS;
            float sCenterRear = group.echelonCenterRearS;
            float sCenterFront = group.echelonCenterFrontS;
            float sVanFront = group.echelonVanFrontS;

            if (!battleZonesOverlayVisible) {
                // 1. Translucent 2D Echelon Band Quads (REAR -> CENTER -> VAN) — shown in Echelons Only mode so
                //    rectangular echelon tints never wash out organic 3-way TSFC Battle Zone smudges when both are ON.
                GL11.glBegin(GL11.GL_QUADS);
                GL11.glColor4f(0.32f, 0.56f, 0.95f, 0.055f * fade);
                emitOrientedBandQuadScreen(ox, oy, ax, ay, px, py, sRearBack, sCenterRear, hw, scale, offsetX, offsetY);
                GL11.glColor4f(0.42f, 0.84f, 1.00f, 0.080f * fade);
                emitOrientedBandQuadScreen(ox, oy, ax, ay, px, py, sCenterRear, sCenterFront, hw, scale, offsetX, offsetY);
                GL11.glColor4f(0.30f, 0.94f, 0.76f, 0.060f * fade);
                emitOrientedBandQuadScreen(ox, oy, ax, ay, px, py, sCenterFront, sVanFront, hw, scale, offsetX, offsetY);
                GL11.glEnd();
            }

            // 2. Band Boundary Dividers & Lateral Wing Flanks (visible in both "Battlezones and Echelons" and "Echelons Only")
            float bandAlphaMult = battleZonesOverlayVisible ? 0.68f : 1.0f;
            GL11.glLineWidth(1.4f);
            GL11.glColor4f(0.45f, 0.72f, 0.96f, 0.34f * bandAlphaMult * fade);
            drawOrientedDashedLineScreen(ox, oy, ax, ay, px, py, sRearBack, -hw, sRearBack, hw, scale, offsetX, offsetY, 12f);
            GL11.glColor4f(0.38f, 0.95f, 0.80f, 0.38f * bandAlphaMult * fade);
            drawOrientedDashedLineScreen(ox, oy, ax, ay, px, py, sVanFront, -hw, sVanFront, hw, scale, offsetX, offsetY, 12f);

            GL11.glLineWidth(1.85f);
            GL11.glColor4f(0.46f, 0.96f, 0.84f, 0.62f * bandAlphaMult * fade);
            drawOrientedDashedLineScreen(ox, oy, ax, ay, px, py, sCenterFront, -hw, sCenterFront, hw, scale, offsetX, offsetY, 16f);
            GL11.glColor4f(0.48f, 0.78f, 1.00f, 0.58f * bandAlphaMult * fade);
            drawOrientedDashedLineScreen(ox, oy, ax, ay, px, py, sCenterRear, -hw, sCenterRear, hw, scale, offsetX, offsetY, 16f);

            float wingThird = hw * 0.34f;
            GL11.glLineWidth(1.1f);
            GL11.glColor4f(0.52f, 0.82f, 0.96f, 0.22f * bandAlphaMult * fade);
            drawOrientedDashedLineScreen(ox, oy, ax, ay, px, py, sRearBack, -wingThird, sVanFront, -wingThird, scale, offsetX, offsetY, 18f);
            drawOrientedDashedLineScreen(ox, oy, ax, ay, px, py, sRearBack, wingThird, sVanFront, wingThird, scale, offsetX, offsetY, 18f);
            GL11.glColor4f(0.52f, 0.82f, 0.96f, 0.30f * bandAlphaMult * fade);
            drawOrientedDashedLineScreen(ox, oy, ax, ay, px, py, sRearBack, -hw, sVanFront, -hw, scale, offsetX, offsetY, 20f);
            drawOrientedDashedLineScreen(ox, oy, ax, ay, px, py, sRearBack, hw, sVanFront, hw, scale, offsetX, offsetY, 20f);

            // Main Body Centroid diamond + OTC Threat Axis Spine Arrow
            float ancSx = ox * scale + offsetX;
            float ancSy = oy * scale + offsetY;
            float tipWx = ox + ax * (sVanFront + 180f);
            float tipWy = oy + ay * (sVanFront + 180f);
            float tipSx = tipWx * scale + offsetX;
            float tipSy = tipWy * scale + offsetY;
            GL11.glLineWidth(2.1f);
            GL11.glColor4f(0.75f, 0.94f, 1.00f, 0.78f * fade);
            drawScreenDashedLineRaw(ancSx, ancSy, tipSx, tipSy, 10f);
            // Arrowhead at threat axis tip
            float adx = tipSx - ancSx;
            float ady = tipSy - ancSy;
            float alen = (float) Math.sqrt(adx * adx + ady * ady);
            if (alen > 8f) {
                float aux = adx / alen;
                float auy = ady / alen;
                float apx = -auy;
                float apy = aux;
                GL11.glBegin(GL11.GL_LINES);
                GL11.glVertex2f(tipSx, tipSy);
                GL11.glVertex2f(tipSx - aux * 9f + apx * 5.5f, tipSy - auy * 9f + apy * 5.5f);
                GL11.glVertex2f(tipSx, tipSy);
                GL11.glVertex2f(tipSx - aux * 9f - apx * 5.5f, tipSy - auy * 9f - apy * 5.5f);
                GL11.glEnd();
            }
            // Anchor diamond at MainBodyCentroid
            float dR = 6.5f;
            GL11.glBegin(GL11.GL_LINE_LOOP);
            GL11.glVertex2f(ancSx, ancSy + dR);
            GL11.glVertex2f(ancSx + dR, ancSy);
            GL11.glVertex2f(ancSx, ancSy - dR);
            GL11.glVertex2f(ancSx - dR, ancSy);
            GL11.glEnd();
            }

            // Reserve Station box when an uncommitted reserve division exists
            if (group.reserveDivision != null && !group.reserveCommitted && group.reserveDivision.isCombatEffective()) {
                float rx = group.reserveStation.x * scale + offsetX;
                float ry = group.reserveStation.y * scale + offsetY;
                float boxR = 14f;
                GL11.glLineWidth(1.6f);
                GL11.glColor4f(1.00f, 0.84f, 0.42f, 0.72f * fade);
                GL11.glBegin(GL11.GL_LINE_LOOP);
                GL11.glVertex2f(rx - boxR, ry - boxR * 0.7f);
                GL11.glVertex2f(rx + boxR, ry - boxR * 0.7f);
                GL11.glVertex2f(rx + boxR, ry + boxR * 0.7f);
                GL11.glVertex2f(rx - boxR, ry + boxR * 0.7f);
                GL11.glEnd();
            }

            // 2B. Spec 01 C2-INV-18: Dynamic TSFC OTC Battle Zones (Operational Sectors & Engagement Areas)
            //     + Intra-Division Engagement & Survivability Relief Bands (frontage x gun-range & relief depth)
            if (battleZonesOverlayVisible) {
                renderBattleGroupOtcZonesGeometry(engine, group, scale, offsetX, offsetY, fade, now);
                renderDivisionEngagementZoneBandsGeometry(engine, group, isAllied, scale, offsetX, offsetY, fade);
            }

            // 2C. Spec 01 C2-INV-20: Authority-Distinct Spatial Primitives & Non-Linear Operational Geometries
            renderBattleGroupOperationalPrimitives(engine, group, scale, offsetX, offsetY, fade);

            // 2D. OTC Earmarked Division Order Vectors (Killzone Marshal Staging Brackets & Strike Arrows, Reinforce Spokes, Fixing Bars)
            renderBattleGroupOtcOrderVectors(engine, group, scale, offsetX, offsetY, fade, now);

            // 3. Per-Division Doctrinal Slot Chevrons & Ship-to-Slot Tethers (shown when Echelons layer is ON)
            if (!echelonsOverlayVisible) {
                return;
            }
            ShipAPI manualPlayer = engine.getPlayerShip();
            boolean playerAutopilot = !OtcAI.isPlayerManuallyPiloting(engine, manualPlayer);
            for (int dIdx = 0, dNum = group.divisions.size(); dIdx < dNum; dIdx++) {
                DivisionState div = group.divisions.get(dIdx);
                if (div == null || !div.isCombatEffective()) continue;
                List<ShipAPI> alive = div.getAliveMembers();
                if (alive.isEmpty()) continue;

                int slotCount = DivisionFormationNavigator.computeC2OverlayDivisionSlots(
                        div, alive, SCRATCH_C2_SLOT_X, SCRATCH_C2_SLOT_Y, SCRATCH_C2_SLOT_X.length);
                if (slotCount <= 0) continue;

                float hdgX = div.formationHeadingInitialized ? div.formationHeadingX : ax;
                float hdgY = div.formationHeadingInitialized ? div.formationHeadingY : ay;
                float hLen = (float) Math.sqrt(hdgX * hdgX + hdgY * hdgY);
                if (hLen > 1e-4f) {
                    hdgX /= hLen;
                    hdgY /= hLen;
                } else {
                    hdgX = 0f;
                    hdgY = 1f;
                }
                float hLatX = hdgY;
                float hLatY = -hdgX;

                for (int i = 0; i < slotCount; i++) {
                    ShipAPI s = alive.get(i);
                    if (s == null || s.getLocation() == null) continue;
                    if (s == manualPlayer && !playerAutopilot) continue;

                    float slotSx = SCRATCH_C2_SLOT_X[i] * scale + offsetX;
                    float slotSy = SCRATCH_C2_SLOT_Y[i] * scale + offsetY;
                    float shipSx = s.getLocation().x * scale + offsetX;
                    float shipSy = s.getLocation().y * scale + offsetY;

                    boolean detached = div.detachedStragglerIds != null && div.detachedStragglerIds.contains(s.getId());
                    DivisionModel.ShipRankState rankSt = div.shipRankStateByShipId != null
                            ? div.shipRankStateByShipId.get(s.getId())
                            : null;
                    boolean inRelief = rankSt == DivisionModel.ShipRankState.RELIEF_SAFE;
                    boolean returningFront = rankSt == DivisionModel.ShipRankState.RETURNING_FRONT;

                    float cr, cg, cb;
                    if (detached) {
                        cr = 1.00f; cg = 0.52f; cb = 0.36f;
                    } else if (inRelief) {
                        cr = 1.00f; cg = 0.84f; cb = 0.38f;
                    } else if (returningFront) {
                        cr = 0.38f; cg = 0.92f; cb = 1.00f;
                    } else if (isAllied) {
                        cr = 1.00f; cg = 0.92f; cb = 0.52f;
                    } else {
                        cr = 0.45f; cg = 0.96f; cb = 0.78f;
                    }

                    float dx = slotSx - shipSx;
                    float dy = slotSy - shipSy;
                    float distPx = (float) Math.sqrt(dx * dx + dy * dy);
                    float slotVisMult = battleZonesOverlayVisible ? 0.66f : 1.0f;
                    if (distPx > (detached ? 6.0f : 14.0f)) {
                        GL11.glLineWidth(detached ? 1.35f : 1.1f);
                        GL11.glColor4f(cr, cg, cb, (detached ? 0.54f : 0.32f) * slotVisMult * fade);
                        if (detached) {
                            drawScreenDashedLineRaw(shipSx, shipSy, slotSx, slotSy, 7f);
                        } else {
                            GL11.glBegin(GL11.GL_LINES);
                            GL11.glVertex2f(shipSx, shipSy);
                            GL11.glVertex2f(slotSx, slotSy);
                            GL11.glEnd();
                        }
                    }

                    // Crisp directional slot chevron oriented along division formation heading
                    float chevLen = (s == div.flagship) ? 6.0f : 4.4f;
                    float chevWing = (s == div.flagship) ? 4.8f : 3.6f;
                    GL11.glLineWidth((s == div.flagship) ? 1.85f : 1.35f);
                    GL11.glColor4f(cr, cg, cb, 0.78f * slotVisMult * fade);
                    GL11.glBegin(GL11.GL_LINE_STRIP);
                    GL11.glVertex2f(slotSx - hdgX * chevLen * 0.6f - hLatX * chevWing, slotSy - hdgY * chevLen * 0.6f - hLatY * chevWing);
                    GL11.glVertex2f(slotSx + hdgX * chevLen, slotSy + hdgY * chevLen);
                    GL11.glVertex2f(slotSx - hdgX * chevLen * 0.6f + hLatX * chevWing, slotSy - hdgY * chevLen * 0.6f + hLatY * chevWing);
                    GL11.glEnd();
                }
            }
            }

            private static void emitOrientedBandQuadScreen(
                float ox, float oy, float ax, float ay, float px, float py,
                float s0, float s1, float hw,
                float scale, float offsetX, float offsetY) {
            float x00 = (ox + ax * s0 - px * hw) * scale + offsetX;
            float y00 = (oy + ay * s0 - py * hw) * scale + offsetY;
            float x01 = (ox + ax * s0 + px * hw) * scale + offsetX;
            float y01 = (oy + ay * s0 + py * hw) * scale + offsetY;
            float x11 = (ox + ax * s1 + px * hw) * scale + offsetX;
            float y11 = (oy + ay * s1 + py * hw) * scale + offsetY;
            float x10 = (ox + ax * s1 - px * hw) * scale + offsetX;
            float y10 = (oy + ay * s1 - py * hw) * scale + offsetY;
            GL11.glVertex2f(x00, y00);
            GL11.glVertex2f(x01, y01);
            GL11.glVertex2f(x11, y11);
            GL11.glVertex2f(x10, y10);
            }

            private static void drawOrientedDashedLineScreen(
                float ox, float oy, float ax, float ay, float px, float py,
                float sA, float uA, float sB, float uB,
                float scale, float offsetX, float offsetY, float periodPx) {
            float x1 = (ox + ax * sA + px * uA) * scale + offsetX;
            float y1 = (oy + ay * sA + py * uA) * scale + offsetY;
            float x2 = (ox + ax * sB + px * uB) * scale + offsetX;
            float y2 = (oy + ay * sB + py * uB) * scale + offsetY;
            drawScreenDashedLineRaw(x1, y1, x2, y2, periodPx);
            }

            private static void drawScreenDashedLineRaw(float x1, float y1, float x2, float y2, float periodPx) {
            float dx = x2 - x1;
            float dy = y2 - y1;
            float len = (float) Math.sqrt(dx * dx + dy * dy);
            if (len < 2f) return;
            float ux = dx / len;
            float uy = dy / len;
            float step = Math.max(6f, periodPx);
            float dash = step * 0.56f;
            GL11.glBegin(GL11.GL_LINES);
            for (float t = 0f; t < len; t += step) {
                float tEnd = Math.min(len, t + dash);
                GL11.glVertex2f(x1 + ux * t, y1 + uy * t);
                GL11.glVertex2f(x1 + ux * tEnd, y1 + uy * tEnd);
            }
            GL11.glEnd();
            }

            private static void renderBattleGroupC2Labels(
                CombatEngineAPI engine,
                BattleGroupState group,
                boolean isAllied,
                float scale,
                float offsetX,
                float offsetY,
                float fade,
                float now) {
            if (group == null || group.divisions.isEmpty()) return;
            resetC2CardDeconfliction(group, scale, offsetX, offsetY);

            boolean hasFleetFormation = group.activeFleetWideFormation != PermanentDivisionManager.FleetWideFormation.NONE
                    && group.echelonFrameInitialized;
            boolean linearStickActive = group.activeSpatialPrimitive != DivisionModel.OtcSpatialPrimitive.FIRE_CONTROL_SECTORS
                    && !(group.activeSpatialPrimitive == DivisionModel.OtcSpatialPrimitive.VETO_ENVELOPES && group.mainBodyContactDeveloped)
                    && group.activeOperationalGeometry != DivisionModel.OtcOperationalGeometry.CONVERGENT_WOLFPACKS
                    && group.activeOperationalGeometry != DivisionModel.OtcOperationalGeometry.CARRIER_GUIDED_BREAKWATER;
            if (echelonsOverlayVisible && hasFleetFormation && linearStickActive) {
                float ax = group.echelonAxisX;
                float ay = group.echelonAxisY;
                float px = ay;
                float py = -ax;
                float ox = group.echelonAnchor.x;
                float oy = group.echelonAnchor.y;
                float labelU = -Math.max(600f, group.echelonHalfWidth) + 115f;

                float sVanMid = 0.5f * (group.echelonCenterFrontS + group.echelonVanFrontS);
                float sCenMid = 0.5f * (group.echelonCenterRearS + group.echelonCenterFrontS);
                float sRearMid = 0.5f * (group.echelonRearBackS + group.echelonCenterRearS);

                String pfx = isAllied ? "ally_c2_" : "plr_c2_";
                String sideTag = isAllied ? "ALLY " : "";
                drawScreenPillBadgeLabel(pfx + "van", sideTag + "VANGUARD ECHELON",
                        (ox + ax * sVanMid + px * labelU) * scale + offsetX,
                        (oy + ay * sVanMid + py * labelU) * scale + offsetY,
                        ZONE_COL_TEAL, fade * 0.92f);
                drawScreenPillBadgeLabel(pfx + "cen", sideTag + "MAIN BATTLE LINE",
                        (ox + ax * sCenMid + px * labelU) * scale + offsetX,
                        (oy + ay * sCenMid + py * labelU) * scale + offsetY,
                        ZONE_COL_CYAN, fade * 0.94f);
                drawScreenPillBadgeLabel(pfx + "rear", sideTag + "REAR ECHELON",
                        (ox + ax * sRearMid + px * labelU) * scale + offsetX,
                        (oy + ay * sRearMid + py * labelU) * scale + offsetY,
                        ZONE_COL_SANCTUARY, fade * 0.92f);
            }

            if (battleZonesOverlayVisible) {
                renderBattleGroupOtcZonesLabels(group, isAllied, scale, offsetX, offsetY, fade, now);
                renderDivisionEngagementZoneBandBadges(engine, group, isAllied, scale, offsetX, offsetY, fade);
            } else if (group.strikePlan != null && group.strikePlan.target != null && group.strikePlan.target.isCombatEffective()) {
                // Even in Echelons Only mode, render the active synchronized KILLZONE Situation Card so strike countdowns stay clear
                Vector2f kzAnchor = group.strikePlan.anchorInitialized
                        ? group.strikePlan.anchorPos
                        : group.strikePlan.target.centroid;
                if (kzAnchor != null) {
                    String pfx = isAllied ? "ally_c2_" : "plr_c2_";
                    String sideTag = isAllied ? "ALLY " : "";
                    int nPart = group.strikePlan.participants.size();
                    String kzStatus = group.strikePlan.committed
                            ? "STRIKE ACTIVE"
                            : String.format(Locale.ROOT, "T-%.0fs", Math.max(1f, group.strikePlan.strikeTime - now));
                    String kzSub = group.strikePlan.committed
                            ? String.format(Locale.ROOT, "Our %d %s executing synchronized strike on %s",
                                    nPart, nPart == 1 ? "division" : "divisions", group.strikePlan.target.displayName)
                            : String.format(Locale.ROOT, "Fleet Command marshaling %d %s (strike in %.0fs)",
                                    nPart, nPart == 1 ? "division" : "divisions", Math.max(1f, group.strikePlan.strikeTime - now));
                    float kx = kzAnchor.x * scale + offsetX;
                    float ky = kzAnchor.y * scale + offsetY;
                    drawC2SituationCard(pfx + "kz_ech", sideTag + "KILLZONE - " + kzStatus, kzSub,
                            kx, ky + 34f, kx, ky, C2_TAG_COL_STRIKE, CARD_COL_SUBTEXT, fade * 0.96f);
                }
            }
            renderBattleGroupOperationalPrimitiveLabels(group, isAllied, scale, offsetX, offsetY, fade, now);

            if (group.reserveDivision != null && !group.reserveCommitted && group.reserveDivision.isCombatEffective()) {
                boolean rearCardCoversReserve = battleZonesOverlayVisible
                        && group.battleZones != null
                        && group.battleZones[DivisionModel.OtcBattleZoneType.REAR_SANCTUARY.ordinal()].active
                        && group.battleZones[DivisionModel.OtcBattleZoneType.REAR_SANCTUARY.ordinal()].hostileTsfDemand < 8f;
                if (!rearCardCoversReserve) {
                    String pfx = isAllied ? "ally_c2_" : "plr_c2_";
                    float rx = group.reserveStation.x * scale + offsetX;
                    float ry = group.reserveStation.y * scale + offsetY;
                    drawC2SituationCard(
                            pfx + "res",
                            (isAllied ? "ALLY " : "") + "OTC RESERVE - READY",
                            "Holding astern to reinforce or exploit",
                            rx, ry - 26f, rx, ry,
                            ZONE_COL_WEAK_SEAM, CARD_COL_SUBTEXT, fade * 0.95f);
                }
            }
            }

            private static void renderBattleGroupOtcOrderVectors(
                    CombatEngineAPI engine,
                    BattleGroupState group,
                    float scale,
                    float offsetX,
                    float offsetY,
                    float fade,
                    float now) {
                if (group == null || group.divisions.isEmpty()) return;

                // 1. Synchronized Strike / Killzone Staging Brackets & Converging Strike Arrows
                DivisionModel.StrikePlan plan = group.strikePlan;
                boolean hasActiveStrikePlan = plan != null
                        && plan.target != null
                        && plan.target.isCombatEffective()
                        && !plan.participants.isEmpty();
                if (hasActiveStrikePlan) {
                    Vector2f kzWorld = plan.anchorInitialized
                            ? plan.anchorPos
                            : resolveVisibleCentroidReadOnly(engine, group.side, plan.target);
                    if (kzWorld != null) {
                        float kx = kzWorld.x * scale + offsetX;
                        float ky = kzWorld.y * scale + offsetY;
                        float rScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
                        float kzWorldRad = Math.max(620f * rScale, plan.target.spreadRadius + 380f * rScale);
                        float kRadPx = Math.max(16f, kzWorldRad * scale);

                        // In Echelons Only mode (battleZonesOverlayVisible == false), draw the dashed Killzone perimeter ring here
                        if (!battleZonesOverlayVisible) {
                            GL11.glLineWidth(2.1f);
                            GL11.glColor4f(1.00f, 0.82f, 0.32f, 0.82f * fade);
                            drawScreenDashedRingRaw(kx, ky, kRadPx, 24);
                        }

                        for (int i = 0, n = plan.participants.size(); i < n; i++) {
                            DivisionState p = plan.participants.get(i);
                            if (p == null || !p.isCombatEffective() || p.centroid == null) continue;
                            float px0 = p.centroid.x * scale + offsetX;
                            float py0 = p.centroid.y * scale + offsetY;

                            if (!plan.committed) {
                                // MARSHALING: Division -> Staging Bracket [ ] -> Dotted Sighting Spoke to Killzone Ring
                                if (p.otcOrder != null && p.otcOrder.hasStation) {
                                    float stX = p.otcOrder.station.x * scale + offsetX;
                                    float stY = p.otcOrder.station.y * scale + offsetY;

                                    // Staging Bracket [ ] at marshal point
                                    float bh = 7.5f;
                                    float bw = 5.5f;
                                    float arm = 3.6f;
                                    GL11.glLineWidth(1.75f);
                                    GL11.glColor4f(1.00f, 0.84f, 0.36f, 0.88f * fade);
                                    GL11.glBegin(GL11.GL_LINE_STRIP);
                                    GL11.glVertex2f(stX - bw + arm, stY - bh);
                                    GL11.glVertex2f(stX - bw, stY - bh);
                                    GL11.glVertex2f(stX - bw, stY + bh);
                                    GL11.glVertex2f(stX - bw + arm, stY + bh);
                                    GL11.glEnd();
                                    GL11.glBegin(GL11.GL_LINE_STRIP);
                                    GL11.glVertex2f(stX + bw - arm, stY - bh);
                                    GL11.glVertex2f(stX + bw, stY - bh);
                                    GL11.glVertex2f(stX + bw, stY + bh);
                                    GL11.glVertex2f(stX + bw - arm, stY + bh);
                                    GL11.glEnd();

                                    float mdx = stX - px0;
                                    float mdy = stY - py0;
                                    float mlen = (float) Math.sqrt(mdx * mdx + mdy * mdy);
                                    if (mlen > 18f) {
                                        float mux = mdx / mlen;
                                        float muy = mdy / mlen;
                                        GL11.glLineWidth(1.65f);
                                        GL11.glColor4f(1.00f, 0.84f, 0.36f, 0.78f * fade);
                                        drawScreenDashedLineRaw(px0 + mux * 12f, py0 + muy * 12f, stX - mux * 8f, stY - muy * 8f, 9f);
                                        drawScreenArrowHeadRaw(px0, py0, stX - mux * 8f, stY - muy * 8f, 7.5f, 4.5f);
                                    }

                                    // Faint sighting spoke from staging bracket to Killzone ring edge
                                    float sdx = kx - stX;
                                    float sdy = ky - stY;
                                    float slen = (float) Math.sqrt(sdx * sdx + sdy * sdy);
                                    if (slen > kRadPx + 14f) {
                                        float sux = sdx / slen;
                                        float suy = sdy / slen;
                                        GL11.glLineWidth(1.2f);
                                        GL11.glColor4f(1.00f, 0.82f, 0.34f, 0.44f * fade);
                                        drawScreenDashedLineRaw(stX + sux * 8f, stY + suy * 8f, kx - sux * kRadPx, ky - suy * kRadPx, 7f);
                                    }
                                } else {
                                    // Carrier / standoff striker without staging offset: sighting spoke straight to Killzone ring
                                    float sdx = kx - px0;
                                    float sdy = ky - py0;
                                    float slen = (float) Math.sqrt(sdx * sdx + sdy * sdy);
                                    if (slen > kRadPx + 20f) {
                                        float sux = sdx / slen;
                                        float suy = sdy / slen;
                                        GL11.glLineWidth(1.35f);
                                        GL11.glColor4f(1.00f, 0.84f, 0.36f, 0.56f * fade);
                                        drawScreenDashedLineRaw(px0 + sux * 14f, py0 + suy * 14f, kx - sux * kRadPx, ky - suy * kRadPx, 9f);
                                    }
                                }
                            } else {
                                // EXECUTING STRIKE: Bold solid gold converging attack arrow onto Killzone ring
                                float sdx = kx - px0;
                                float sdy = ky - py0;
                                float slen = (float) Math.sqrt(sdx * sdx + sdy * sdy);
                                if (slen > kRadPx + 16f) {
                                    float sux = sdx / slen;
                                    float suy = sdy / slen;
                                    float endX = kx - sux * kRadPx;
                                    float endY = ky - suy * kRadPx;
                                    GL11.glLineWidth(2.15f);
                                    GL11.glColor4f(1.00f, 0.86f, 0.34f, 0.88f * fade);
                                    GL11.glBegin(GL11.GL_LINES);
                                    GL11.glVertex2f(px0 + sux * 14f, py0 + suy * 14f);
                                    GL11.glVertex2f(endX, endY);
                                    GL11.glEnd();
                                    drawScreenArrowHeadRaw(px0, py0, endX, endY, 8.8f, 5.2f);
                                }
                            }
                        }
                    }
                }

                // 2. Selective OTC Support, Fixing & Flank Vectors (zero clutter on Autonomous divisions)
                for (int i = 0, n = group.divisions.size(); i < n; i++) {
                    DivisionState d = group.divisions.get(i);
                    if (d == null || !d.isCombatEffective() || d.centroid == null) continue;
                    if (d.isUnderAnyPlayerCommandOrder()) continue;
                    if (hasActiveStrikePlan && plan.participants.contains(d)) continue;
                    if (d.otcOrder == null || !d.otcOrder.isActive(now)) continue;

                    float dx0 = d.centroid.x * scale + offsetX;
                    float dy0 = d.centroid.y * scale + offsetY;

                    switch (d.otcOrder.type) {
                        case REINFORCE: {
                            DivisionState tf = d.otcOrder.targetFriendly;
                            if (tf != null && tf.isCombatEffective() && tf.centroid != null) {
                                float tx = tf.centroid.x * scale + offsetX;
                                float ty = tf.centroid.y * scale + offsetY;
                                float rdx = tx - dx0;
                                float rdy = ty - dy0;
                                float rlen = (float) Math.sqrt(rdx * rdx + rdy * rdy);
                                if (rlen > 30f) {
                                    float rux = rdx / rlen;
                                    float ruy = rdy / rlen;
                                    float endX = tx - rux * 16f;
                                    float endY = ty - ruy * 16f;
                                    GL11.glLineWidth(1.85f);
                                    GL11.glColor4f(0.46f, 0.98f, 0.66f, 0.84f * fade);
                                    drawScreenDashedLineRaw(dx0 + rux * 14f, dy0 + ruy * 14f, endX, endY, 9f);
                                    drawScreenArrowHeadRaw(dx0, dy0, endX, endY, 8.2f, 4.8f);
                                }
                            }
                            break;
                        }
                        case FORM_LINE: {
                            if (d.stationPoint != null) {
                                float fx = d.stationPoint.x * scale + offsetX;
                                float fy = d.stationPoint.y * scale + offsetY;
                                float bdx = 0f;
                                float bdy = (group.side == 0) ? 1f : -1f;
                                if (d.otcOrder.targetEnemy != null && d.otcOrder.targetEnemy.centroid != null) {
                                    bdx = d.otcOrder.targetEnemy.centroid.x - d.stationPoint.x;
                                    bdy = d.otcOrder.targetEnemy.centroid.y - d.stationPoint.y;
                                } else if (group.echelonFrameInitialized) {
                                    bdx = group.echelonAxisX;
                                    bdy = group.echelonAxisY;
                                }
                                float blen = (float) Math.sqrt(bdx * bdx + bdy * bdy);
                                if (blen > 1e-3f) {
                                    bdx /= blen;
                                    bdy /= blen;
                                }
                                float ppx = -bdy;
                                float ppy = bdx;
                                float barHalf = 14f;
                                GL11.glLineWidth(2.15f);
                                GL11.glColor4f(0.46f, 0.98f, 0.84f, 0.84f * fade);
                                GL11.glBegin(GL11.GL_LINES);
                                GL11.glVertex2f(fx - ppx * barHalf, fy - ppy * barHalf);
                                GL11.glVertex2f(fx + ppx * barHalf, fy + ppy * barHalf);
                                // Short forward teeth showing fixing direction
                                GL11.glVertex2f(fx - ppx * barHalf, fy - ppy * barHalf);
                                GL11.glVertex2f(fx - ppx * barHalf + bdx * 4.5f, fy - ppy * barHalf + bdy * 4.5f);
                                GL11.glVertex2f(fx + ppx * barHalf, fy + ppy * barHalf);
                                GL11.glVertex2f(fx + ppx * barHalf + bdx * 4.5f, fy + ppy * barHalf + bdy * 4.5f);
                                GL11.glEnd();

                                float sdx = fx - dx0;
                                float sdy = fy - dy0;
                                float slen = (float) Math.sqrt(sdx * sdx + sdy * sdy);
                                if (slen > 18f) {
                                    GL11.glLineWidth(1.45f);
                                    GL11.glColor4f(0.46f, 0.98f, 0.84f, 0.62f * fade);
                                    drawScreenDashedLineRaw(dx0 + (sdx / slen) * 12f, dy0 + (sdy / slen) * 12f, fx, fy, 8f);
                                }
                            }
                            break;
                        }
                        case FLANK: {
                            if (d.stationPoint != null) {
                                float fx = d.stationPoint.x * scale + offsetX;
                                float fy = d.stationPoint.y * scale + offsetY;
                                float sdx = fx - dx0;
                                float sdy = fy - dy0;
                                float slen = (float) Math.sqrt(sdx * sdx + sdy * sdy);
                                if (slen > 24f) {
                                    float sux = sdx / slen;
                                    float suy = sdy / slen;
                                    GL11.glLineWidth(1.5f);
                                    GL11.glColor4f(0.58f, 0.90f, 1.00f, 0.66f * fade);
                                    drawScreenDashedLineRaw(dx0 + sux * 13f, dy0 + suy * 13f, fx, fy, 9f);
                                    drawScreenArrowHeadRaw(dx0, dy0, fx, fy, 7.2f, 4.3f);
                                }
                            }
                            break;
                        }
                        default:
                            break;
                    }
                }
            }

            private static void renderBattleGroupOperationalPrimitives(
                    CombatEngineAPI engine,
                    BattleGroupState group,
                    float scale,
                    float offsetX,
                    float offsetY,
                    float fade) {
                if (group == null || group.divisions.isEmpty()) return;

                // 1. CARRIER-GUIDED BREAKWATER (110-deg curved cordon arc + Carrier Lee Orbit vector) — Echelons layer
                if (echelonsOverlayVisible
                        && group.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CARRIER_GUIDED_BREAKWATER
                        && group.carrierBreakwaterRadius > 100f) {
                    float cx = group.carrierBreakwaterCenter.x;
                    float cy = group.carrierBreakwaterCenter.y;
                    float r = group.carrierBreakwaterRadius;
                    float hdg = group.carrierBreakwaterHeadingDeg;
                    GL11.glLineWidth(2.15f);
                    GL11.glColor4f(0.38f, 0.92f, 1.00f, 0.72f * fade);
                    int segs = 18;
                    for (int s = 0; s < segs; s += 2) {
                        float a0 = hdg - 54f + (108f * s) / segs;
                        float a1 = hdg - 54f + (108f * (s + 1)) / segs;
                        float x0 = (cx + CombatPhysicsProfile.fastCosDeg(a0) * r) * scale + offsetX;
                        float y0 = (cy + CombatPhysicsProfile.fastSinDeg(a0) * r) * scale + offsetY;
                        float x1 = (cx + CombatPhysicsProfile.fastCosDeg(a1) * r) * scale + offsetX;
                        float y1 = (cy + CombatPhysicsProfile.fastSinDeg(a1) * r) * scale + offsetY;
                        GL11.glBegin(GL11.GL_LINES);
                        GL11.glVertex2f(x0, y0);
                        GL11.glVertex2f(x1, y1);
                        GL11.glEnd();
                    }
                    if (group.carrierGuideOrbitActive) {
                        float sx0 = cx * scale + offsetX;
                        float sy0 = cy * scale + offsetY;
                        float sx1 = group.carrierGuideOrbitTarget.x * scale + offsetX;
                        float sy1 = group.carrierGuideOrbitTarget.y * scale + offsetY;
                        GL11.glLineWidth(1.9f);
                        GL11.glColor4f(1.00f, 0.84f, 0.38f, 0.78f * fade);
                        drawScreenDashedLineRaw(sx0, sy0, sx1, sy1, 9f);
                        drawScreenArrowHeadRaw(sx0, sy0, sx1, sy1, 8.5f, 5.0f);
                    }
                }

                // 2. CONVERGENT WOLFPACKS: Action Groups are formation groupings, so (Spec 01 C2-INV-21) they belong to
                //    the Echelons layer: a dashed bracket enclosing each group's member divisions + its attack vector.
                if (echelonsOverlayVisible
                        && group.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CONVERGENT_WOLFPACKS
                        && group.wolfpackCellCount >= 2) {
                    for (int c = 0; c < group.wolfpackCellCount; c++) {
                        boolean isLure = group.wolfpackCellLure[c];
                        float cx = group.wolfpackCellCentroids[c].x * scale + offsetX;
                        float cy = group.wolfpackCellCentroids[c].y * scale + offsetY;
                        float tx = group.wolfpackCellTargetPoints[c].x * scale + offsetX;
                        float ty = group.wolfpackCellTargetPoints[c].y * scale + offsetY;
                        if (isLure) {
                            GL11.glColor4f(1.00f, 0.80f, 0.34f, 0.66f * fade);
                        } else {
                            GL11.glColor4f(0.42f, 0.84f, 1.00f, 0.70f * fade);
                        }
                        GL11.glLineWidth(1.6f);
                        drawScreenDashedRingRaw(cx, cy, Math.max(16f, computeActionGroupBracketRadius(group, c) * scale), 28);
                        drawScreenDashedLineRaw(cx, cy, tx, ty, 10f);
                        drawScreenArrowHeadRaw(cx, cy, tx, ty, 8.5f, 5.0f);
                    }
                }

                // 3. CRUSHED-WING OBLIQUE (Heavy wing crush arrow + Refused flank bar) — Echelons layer
                if (echelonsOverlayVisible
                        && group.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CRUSHED_WING_OBLIQUE
                        && group.crushedWingSide != 0 && group.echelonFrameInitialized) {
                    float ax = group.echelonAxisX;
                    float ay = group.echelonAxisY;
                    float px = ay;
                    float py = -ax;
                    float ox = group.echelonAnchor.x;
                    float oy = group.echelonAnchor.y;
                    float wingU = Math.max(620f, group.echelonHalfWidth * 0.72f);

                    float cU = group.crushedWingSide * wingU;
                    float cx0 = (ox + px * cU - ax * 180f) * scale + offsetX;
                    float cy0 = (oy + py * cU - ay * 180f) * scale + offsetY;
                    float cx1 = (ox + px * (cU * 0.86f) + ax * 680f) * scale + offsetX;
                    float cy1 = (oy + py * (cU * 0.86f) + ay * 680f) * scale + offsetY;
                    GL11.glLineWidth(2.3f);
                    GL11.glColor4f(1.00f, 0.82f, 0.30f, 0.82f * fade);
                    drawScreenDashedLineRaw(cx0, cy0, cx1, cy1, 10f);
                    drawScreenArrowHeadRaw(cx0, cy0, cx1, cy1, 9.5f, 5.8f);

                    float rU = -group.crushedWingSide * wingU;
                    float rxA = (ox + px * (rU - 240f) - ax * 340f) * scale + offsetX;
                    float ryA = (oy + py * (rU - 240f) - ay * 340f) * scale + offsetY;
                    float rxB = (ox + px * (rU + 240f) - ax * 340f) * scale + offsetX;
                    float ryB = (oy + py * (rU + 240f) - ay * 340f) * scale + offsetY;
                    GL11.glLineWidth(1.8f);
                    GL11.glColor4f(0.56f, 0.76f, 0.98f, 0.68f * fade);
                    drawScreenDashedLineRaw(rxA, ryA, rxB, ryB, 8f);
                }

                // 4. Per-Division Veto Vectors (Command by Negation) & Clear-Arc Deconfliction (Fire Distribution Only)
                for (int i = 0, n = group.divisions.size(); i < n; i++) {
                    DivisionState div = group.divisions.get(i);
                    if (div == null || !div.isCombatEffective() || div.centroid == null) continue;
                    if (div.activeNegationVetoTag != null) {
                        float sx0 = div.centroid.x * scale + offsetX;
                        float sy0 = div.centroid.y * scale + offsetY;
                        float sx1 = div.negationVetoTarget.x * scale + offsetX;
                        float sy1 = div.negationVetoTarget.y * scale + offsetY;
                        GL11.glLineWidth(2.3f);
                        GL11.glColor4f(1.00f, 0.44f, 0.32f, 0.88f * fade);
                        drawScreenDashedRingRaw(sx0, sy0, 18f, 12);
                        drawScreenDashedLineRaw(sx0, sy0, sx1, sy1, 8f);
                        drawScreenArrowHeadRaw(sx0, sy0, sx1, sy1, 9.0f, 5.5f);
                    } else if (Math.abs(div.fireSectorDeconflictDeg) > 1f && div.targetEnemyDivision != null) {
                        Vector2f ePos = resolveVisibleCentroidReadOnly(engine, group.side, div.targetEnemyDivision);
                        if (ePos != null) {
                            float sx0 = div.centroid.x * scale + offsetX;
                            float sy0 = div.centroid.y * scale + offsetY;
                            float sx1 = div.stationPoint.x * scale + offsetX;
                            float sy1 = div.stationPoint.y * scale + offsetY;
                            float ex = ePos.x * scale + offsetX;
                            float ey = ePos.y * scale + offsetY;
                            GL11.glLineWidth(1.65f);
                            GL11.glColor4f(0.42f, 0.96f, 1.00f, 0.72f * fade);
                            drawScreenDashedLineRaw(sx0, sy0, sx1, sy1, 7f);
                            drawScreenArrowHeadRaw(sx0, sy0, sx1, sy1, 7.5f, 4.5f);
                            GL11.glLineWidth(1.15f);
                            GL11.glColor4f(1.00f, 0.86f, 0.38f, 0.46f * fade);
                            drawScreenDashedLineRaw(sx1, sy1, ex, ey, 11f);
                        }
                    }
                }
            }

            private static void renderBattleGroupOperationalPrimitiveLabels(
                    BattleGroupState group,
                    boolean isAllied,
                    float scale,
                    float offsetX,
                    float offsetY,
                    float fade,
                    float now) {
                if (group == null || group.divisions.isEmpty()) return;
                String pfx = isAllied ? "ally_prim_" : "plr_prim_";
                String sideTag = isAllied ? "ALLY " : "";

                if (echelonsOverlayVisible
                        && group.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CARRIER_GUIDED_BREAKWATER
                        && group.carrierBreakwaterRadius > 100f) {
                    float hdg = group.carrierBreakwaterHeadingDeg;
                    float bx = (group.carrierBreakwaterCenter.x + CombatPhysicsProfile.fastCosDeg(hdg) * group.carrierBreakwaterRadius) * scale + offsetX;
                    float by = (group.carrierBreakwaterCenter.y + CombatPhysicsProfile.fastSinDeg(hdg) * group.carrierBreakwaterRadius) * scale + offsetY;
                    DivisionModel.OtcBattleZone zAnvil = group.battleZones != null
                            ? group.battleZones[DivisionModel.OtcBattleZoneType.CENTER_ANVIL.ordinal()]
                            : null;
                    String arcBalance = (zAnvil != null && zAnvil.active && zAnvil.hostileTsfDemand >= 8f)
                            ? classifyForceBalanceLabel(zAnvil.friendlyTsfSupply + zAnvil.alliedTsfSupply, zAnvil.hostileTsfDemand)
                            : "HOLDING";
                    Color arcCol = resolveForceBalanceColor(arcBalance, false);
                    String arcAction = (group.authority == PermanentDivisionManager.OtcAuthority.COMMAND_BY_NEGATION)
                            ? "Escorts covering carriers on initiative"
                            : "OTC screening ahead of carrier group";
                    drawC2SituationCard(pfx + "bw", sideTag + "SCREEN ARC - " + arcBalance, arcAction,
                            bx, by + 24f, bx, by, arcCol, CARD_COL_SUBTEXT, fade * 0.95f);

                    if (group.carrierGuideOrbitActive) {
                        float lx = group.carrierGuideOrbitTarget.x * scale + offsetX;
                        float ly = group.carrierGuideOrbitTarget.y * scale + offsetY;
                        drawC2SituationCard(pfx + "lee", sideTag + "CARRIER GUIDE - EVADING",
                                "Carriers stepping back into safe lee",
                                lx, ly - 24f, lx, ly, ZONE_COL_WEAK_SEAM, CARD_COL_SUBTEXT, fade * 0.95f);
                    }
                } else if (group.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CONVERGENT_WOLFPACKS
                        && group.wolfpackCellCount >= 2) {
                    // Spec 01 C2-INV-21: Action Groups are labelled like the echelons (pill badges, Echelons layer only),
                    // placed astern of each group's bracket; force balance is read from the Battle Zones layer.
                    if (echelonsOverlayVisible) {
                        String[] numerals = {"I", "II", "III"};
                        float bx = group.echelonFrameInitialized ? group.echelonAxisX : 0f;
                        float by = group.echelonFrameInitialized ? group.echelonAxisY : (group.side == 0 ? 1f : -1f);
                        for (int c = 0; c < group.wolfpackCellCount; c++) {
                            boolean lure = group.wolfpackCellLure[c];
                            float rad = computeActionGroupBracketRadius(group, c) + 70f;
                            float wx = group.wolfpackCellCentroids[c].x - bx * rad;
                            float wy = group.wolfpackCellCentroids[c].y - by * rad;
                            drawScreenPillBadgeLabel(
                                    pfx + "wp" + c,
                                    sideTag + "ACTION GROUP " + numerals[Math.min(2, c)] + (lure ? " - LURE" : " - STRIKE"),
                                    wx * scale + offsetX,
                                    wy * scale + offsetY,
                                    lure ? ZONE_COL_WEAK_SEAM : ZONE_COL_CYAN,
                                    fade * 0.92f);
                        }
                    }
                    } else if (group.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CRUSHED_WING_OBLIQUE
                        && group.crushedWingSide != 0
                        && group.echelonFrameInitialized) {
                    if (echelonsOverlayVisible) {
                        // Spec 01 C2-INV-22: Our own fleet's wing posture belongs permanently to the Echelons layer (as clean
                        // 1-line pill badges like Action Groups) so it never blinks out or gets confused with enemy flanks!
                        float ax = group.echelonAxisX;
                        float ay = group.echelonAxisY;
                        float px = ay;
                        float py = -ax;
                        float ox = group.echelonAnchor.x;
                        float oy = group.echelonAnchor.y;
                        float wingU = Math.max(620f, group.echelonHalfWidth * 0.72f);
                        float cU = group.crushedWingSide * wingU;
                        float rU = -group.crushedWingSide * wingU;
                        String attackWingWord = (group.crushedWingSide < 0) ? "OUR PORT WING" : "OUR STBD WING";
                        String heldWingWord = (group.crushedWingSide < 0) ? "OUR STBD WING" : "OUR PORT WING";
                        float cx = (ox + px * (cU * 0.86f) + ax * 700f) * scale + offsetX;
                        float cy = (oy + py * (cU * 0.86f) + ay * 700f) * scale + offsetY;
                        float rx = (ox + px * rU - ax * 380f) * scale + offsetX;
                        float ry = (oy + py * rU - ay * 380f) * scale + offsetY;
                        drawScreenPillBadgeLabel(pfx + "crush", sideTag + attackWingWord + " - MAIN ATTACK",
                                cx, cy, ZONE_COL_WEAK_SEAM, fade * 0.94f);
                        drawScreenPillBadgeLabel(pfx + "refuse", sideTag + heldWingWord + " - HELD BACK",
                                rx, ry, ZONE_COL_SANCTUARY, fade * 0.92f);
                    }
                }

                for (int i = 0, n = group.divisions.size(); i < n; i++) {
                    DivisionState div = group.divisions.get(i);
                    if (div == null || !div.isCombatEffective() || div.centroid == null) continue;
                    if (div.activeNegationVetoTag != null) {
                        float vx = div.negationVetoTarget.x * scale + offsetX;
                        float vy = div.negationVetoTarget.y * scale + offsetY;
                        String vetoExplain = "POCKET VETO".equals(div.activeNegationVetoTag)
                                ? "Fleet Command pulling our division out of enemy crossfire"
                                : ("ISOLATION VETO".equals(div.activeNegationVetoTag)
                                        ? "Fleet Command recalling our isolated division to the line"
                                        : "Fleet Command recalling our escorts to screen carriers");
                        drawC2SituationCard(pfx + "veto" + i, "OTC VETO - " + div.activeNegationVetoTag,
                                vetoExplain, vx, vy - 22f, vx, vy,
                                ZONE_COL_DEFICIT, CARD_COL_ALERT_SUBTEXT, fade * 0.97f);
                    } else if (Math.abs(div.fireSectorDeconflictDeg) > 1f) {
                        float fx = div.stationPoint.x * scale + offsetX;
                        float fy = div.stationPoint.y * scale + offsetY;
                        drawC2SituationCard(pfx + "farc" + i, "FIRING LANE - BLOCKED",
                                "Fleet Command shifting our division for a clear line of fire",
                                fx, fy - 22f, fx, fy,
                                ZONE_COL_CYAN, CARD_COL_SUBTEXT, fade * 0.92f);
                    }
                }
            }

            private static void drawScreenArrowHeadRaw(float x0, float y0, float x1, float y1, float lenPx, float wingPx) {
                float dx = x1 - x0;
                float dy = y1 - y0;
                float len = (float) Math.sqrt(dx * dx + dy * dy);
                if (len < 6f) return;
                float ux = dx / len;
                float uy = dy / len;
                float px = -uy;
                float py = ux;
                GL11.glBegin(GL11.GL_LINES);
                GL11.glVertex2f(x1, y1);
                GL11.glVertex2f(x1 - ux * lenPx + px * wingPx, y1 - uy * lenPx + py * wingPx);
                GL11.glVertex2f(x1, y1);
                GL11.glVertex2f(x1 - ux * lenPx - px * wingPx, y1 - uy * lenPx - py * wingPx);
                GL11.glEnd();
            }

            private static final int RING_LUT_SIZE = 256;
            private static final int RING_LUT_MASK = RING_LUT_SIZE - 1;
            private static final float[] RING_LUT_COS = new float[RING_LUT_SIZE];
            private static final float[] RING_LUT_SIN = new float[RING_LUT_SIZE];
            static {
                for (int i = 0; i < RING_LUT_SIZE; i++) {
                    double a = (Math.PI * 2.0 * i) / RING_LUT_SIZE;
                    RING_LUT_COS[i] = (float) Math.cos(a);
                    RING_LUT_SIN[i] = (float) Math.sin(a);
                }
            }

            /**
             * Draws a smooth circular dashed ring using curved multi-segment sub-arcs sampled from a precomputed
             * 256-entry unit-circle LUT (zero per-frame trig or allocations). Dash count scales with screen-space
             * pixel circumference so large Action Group rings render smoothly at every Warroom zoom level.
             */
            private static void drawScreenDashedRingRaw(float cx, float cy, float radPx, int minDashCount) {
                int dashCount = Math.max(Math.max(8, minDashCount / 2),
                        Math.min(64, Math.round((float) (2.0 * Math.PI * radPx) / 22f)));
                final int subSegs = 4;
                final float dashDuty = 0.58f;
                final float lutPerDash = (float) RING_LUT_SIZE / dashCount;
                final float lutStep = (lutPerDash * dashDuty) / subSegs;
                for (int d = 0; d < dashCount; d++) {
                    float baseLut = d * lutPerDash;
                    GL11.glBegin(GL11.GL_LINE_STRIP);
                    for (int k = 0; k <= subSegs; k++) {
                        float pos = baseLut + k * lutStep;
                        int idx0 = ((int) pos) & RING_LUT_MASK;
                        int idx1 = (idx0 + 1) & RING_LUT_MASK;
                        float frac = pos - (int) pos;
                        float c = RING_LUT_COS[idx0] + (RING_LUT_COS[idx1] - RING_LUT_COS[idx0]) * frac;
                        float s = RING_LUT_SIN[idx0] + (RING_LUT_SIN[idx1] - RING_LUT_SIN[idx0]) * frac;
                        GL11.glVertex2f(cx + c * radPx, cy + s * radPx);
                    }
                    GL11.glEnd();
                }
            }

            private static final float[] SCRATCH_BZ_COLOR = new float[4];

            private static void sampleBattleZoneFieldVertexColor(
                    DivisionModel.OtcTsfcBattleZoneField field,
                    DivisionModel.OtcBattleZone[] zones,
                    boolean suppressScreenChannel,
                    int idx,
                    float fade,
                    float[] outRgba) {
                float vClash = zones[DivisionModel.OtcBattleZoneType.CENTER_ANVIL.ordinal()].active ? field.clashField[idx] : 0f;
                float vPort = zones[DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR.ordinal()].active ? field.seamPortField[idx] : 0f;
                float vStbd = zones[DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR.ordinal()].active ? field.seamStbdField[idx] : 0f;
                float vScr = (!suppressScreenChannel && zones[DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN.ordinal()].active)
                        ? field.screenField[idx] : 0f;
                float vSanc = zones[DivisionModel.OtcBattleZoneType.REAR_SANCTUARY.ordinal()].active ? field.sanctuaryField[idx] : 0f;

                float vSeam = Math.max(vPort, vStbd);
                float maxV = Math.max(vClash, Math.max(vSeam, Math.max(vScr, vSanc)));
                if (maxV < 0.14f) {
                    outRgba[0] = 0f;
                    outRgba[1] = 0f;
                    outRgba[2] = 0f;
                    outRgba[3] = 0f;
                    return;
                }
                float bal = field.balanceField[idx];

                // Clash Ridge color (Coral-Crimson under enemy overmatch -> Warm Gold Clash -> Command Cyan dominance)
                float cR, cG, cB;
                if (bal < -0.10f) {
                    float t = Math.min(1f, (-bal - 0.10f) / 0.55f);
                    cR = 1.00f;
                    cG = 0.72f * (1f - t) + 0.36f * t;
                    cB = 0.34f;
                } else if (bal > 0.15f) {
                    float t = Math.min(1f, (bal - 0.15f) / 0.55f);
                    cR = 0.92f * (1f - t) + 0.36f * t;
                    cG = 0.84f * (1f - t) + 0.88f * t;
                    cB = 0.42f * (1f - t) + 1.00f * t;
                } else {
                    cR = 0.98f;
                    cG = 0.78f;
                    cB = 0.36f;
                }

                // Wing Seam color (matches 15s physical horizon used by marching-squares contours & Situation Cards)
                DivisionModel.OtcBattleZone wz = (vPort >= vStbd)
                        ? zones[DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR.ordinal()]
                        : zones[DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR.ordinal()];
                float deficit = wz.hostileTsfDemand - wz.getEffectiveHorizonFriendlySupply();
                float sR, sG, sB;
                if (wz.seamOpportunityScore > 18f) {
                    sR = 1.00f; sG = 0.82f; sB = 0.28f;
                } else if (deficit > 8f) {
                    sR = 1.00f; sG = 0.46f; sB = 0.34f;
                } else {
                    sR = 0.38f; sG = 0.90f; sB = 0.92f;
                }

                // Continuous quadratic-weighted RGB + alpha blending across channels (zero hard argMax color seams!)
                float wClash = vClash * vClash;
                float wSeam = vSeam * vSeam;
                float wScr = vScr * vScr * 0.85f;
                float wSanc = vSanc * vSanc * 0.85f;
                float wSum = Math.max(1e-5f, wClash + wSeam + wScr + wSanc);

                float r = (wClash * cR + wSeam * sR + wScr * 0.28f + wSanc * 0.34f) / wSum;
                float g = (wClash * cG + wSeam * sG + wScr * 0.94f + wSanc * 0.62f) / wSum;
                float b = (wClash * cB + wSeam * sB + wScr * 0.76f + wSanc * 0.98f) / wSum;
                float peakA = (wClash * 0.132f + wSeam * 0.122f + wScr * 0.092f + wSanc * 0.098f) / wSum;

                float ramp = Math.min(1f, (maxV - 0.14f) / 0.62f);
                float smooth = ramp * ramp * (3f - 2f * ramp);
                outRgba[0] = r;
                outRgba[1] = g;
                outRgba[2] = b;
                outRgba[3] = peakA * smooth * fade;
            }

            /**
             * Draws a crisp dashed screen-space polyline segment between two screen points (zero allocations).
             */
            private static void drawScreenDashedSegmentRaw(float x0, float y0, float x1, float y1, float dashPx, float gapPx) {
                float dx = x1 - x0;
                float dy = y1 - y0;
                float dist = (float) Math.sqrt(dx * dx + dy * dy);
                if (dist < 2f) return;
                float ux = dx / dist;
                float uy = dy / dist;
                float step = Math.max(4f, dashPx + gapPx);
                GL11.glBegin(GL11.GL_LINES);
                for (float t = 0f; t < dist; t += step) {
                    float tEnd = Math.min(dist, t + dashPx);
                    GL11.glVertex2f(x0 + ux * t, y0 + uy * t);
                    GL11.glVertex2f(x0 + ux * tEnd, y0 + uy * tEnd);
                }
                GL11.glEnd();
            }

            /**
             * Renders the unified port-to-starboard Recon Screen Blanket frontier line, forward sensor chevrons at each
             * participating scouting division, and outer wing end-brackets (strictly read-only, zero allocations).
             */
            private static void drawReconBlanketFrontierScreen(
                    DivisionModel.OtcBattleZone zVan,
                    float ax,
                    float ay,
                    float scale,
                    float offsetX,
                    float offsetY,
                    float r,
                    float g,
                    float b,
                    float alpha) {
                int n = zVan.reconNodeCount;
                if (n <= 0) return;
                float px = ay;
                float py = -ax;
                // Offset the frontier arc slightly ahead of the scout hulls so it frames their forward sensor sweep
                float fwdOffsetW = 360f;
                float chevLen = 7.0f;
                float chevWing = 5.0f;

                if (n >= 2) {
                    GL11.glLineWidth(1.55f);
                    GL11.glColor4f(r, g, b, alpha * 0.84f);
                    for (int i = 0; i < n - 1; i++) {
                        float ax0 = (zVan.reconNodeX[i] + ax * fwdOffsetW) * scale + offsetX;
                        float ay0 = (zVan.reconNodeY[i] + ay * fwdOffsetW) * scale + offsetY;
                        float ax1 = (zVan.reconNodeX[i + 1] + ax * fwdOffsetW) * scale + offsetX;
                        float ay1 = (zVan.reconNodeY[i + 1] + ay * fwdOffsetW) * scale + offsetY;
                        drawScreenDashedSegmentRaw(ax0, ay0, ax1, ay1, 10f, 6f);
                    }
                    // Outer port & starboard wing end-brackets showing the full lateral span of the screen blanket
                    float brkLen = 10f;
                    float lx = (zVan.reconNodeX[0] + ax * fwdOffsetW) * scale + offsetX;
                    float ly = (zVan.reconNodeY[0] + ay * fwdOffsetW) * scale + offsetY;
                    float rx = (zVan.reconNodeX[n - 1] + ax * fwdOffsetW) * scale + offsetX;
                    float ry = (zVan.reconNodeY[n - 1] + ay * fwdOffsetW) * scale + offsetY;
                    GL11.glLineWidth(1.8f);
                    GL11.glColor4f(r, g, b, Math.min(1f, alpha * 1.05f));
                    GL11.glBegin(GL11.GL_LINES);
                    GL11.glVertex2f(lx, ly);
                    GL11.glVertex2f(lx - ax * brkLen - px * 4f, ly - ay * brkLen - py * 4f);
                    GL11.glVertex2f(rx, ry);
                    GL11.glVertex2f(rx - ax * brkLen + px * 4f, ry - ay * brkLen + py * 4f);
                    GL11.glEnd();
                }

                // Subtle forward-pointing sensor chevron + short tether for every participating scout division node
                GL11.glLineWidth(1.35f);
                GL11.glColor4f(r, g, b, Math.min(1f, alpha * 0.92f));
                GL11.glBegin(GL11.GL_LINES);
                for (int i = 0; i < n; i++) {
                    float nx = (zVan.reconNodeX[i] + ax * fwdOffsetW) * scale + offsetX;
                    float ny = (zVan.reconNodeY[i] + ay * fwdOffsetW) * scale + offsetY;
                    float tipX = nx + ax * chevLen;
                    float tipY = ny + ay * chevLen;
                    GL11.glVertex2f(tipX, tipY);
                    GL11.glVertex2f(nx - px * chevWing, ny - py * chevWing);
                    GL11.glVertex2f(tipX, tipY);
                    GL11.glVertex2f(nx + px * chevWing, ny + py * chevWing);
                }
                GL11.glEnd();
            }

            private static void renderBattleGroupOtcZonesGeometry(
                    CombatEngineAPI engine,
                    BattleGroupState group,
                    float scale,
                    float offsetX,
                    float offsetY,
                    float fade,
                    float now) {
                if (group == null || group.battleZones == null) return;
                // Strictly read-only 60 Hz rendering: battleZoneField is maintained by OtcAI on periodic C2 ticks.
                DivisionModel.OtcTsfcBattleZoneField field = group.battleZoneField;
                if (field == null || !field.valid || field.stepX <= 1f || field.stepY <= 1f) return;

                final int N = DivisionModel.OtcTsfcBattleZoneField.GRID_N;
                boolean hasLiveEngagementZones = group.activeEngagementZoneCount > 0;
                DivisionModel.OtcBattleZone zVanCheck = group.battleZones[DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN.ordinal()];
                boolean suppressScreenChannel = hasLiveEngagementZones
                        || (group.mainBodyContactDeveloped && zVanCheck != null && zVanCheck.hostileTsfDemand < 8f);
                // 1. Hardware-Bilinear Smooth Thermal Smudges across the 32x32 3-Way TSFC Scalar Grid
                GL11.glShadeModel(GL11.GL_SMOOTH);
                GL11.glBegin(GL11.GL_QUADS);
                for (int gy = 0; gy < N - 1; gy++) {
                    int r0 = gy * N;
                    int r1 = (gy + 1) * N;
                    float wy0 = field.minY + gy * field.stepY;
                    float wy1 = wy0 + field.stepY;
                    float sy0 = wy0 * scale + offsetY;
                    float sy1 = wy1 * scale + offsetY;
                    for (int gx = 0; gx < N - 1; gx++) {
                        int i00 = r0 + gx;
                        int i10 = i00 + 1;
                        int i11 = r1 + gx + 1;
                        int i01 = r1 + gx;
                        // Fast empty-space cell reject
                        float quickMax = Math.max(
                                Math.max(field.clashField[i00], Math.max(field.seamPortField[i00], field.sanctuaryField[i00])),
                                Math.max(field.clashField[i11], Math.max(field.seamStbdField[i11], field.screenField[i11])));
                        if (quickMax < 0.08f
                                && field.clashField[i10] < 0.13f && field.clashField[i01] < 0.13f
                                && field.seamPortField[i10] < 0.13f && field.seamPortField[i01] < 0.13f
                                && field.seamStbdField[i10] < 0.13f && field.seamStbdField[i01] < 0.13f
                                && field.screenField[i00] < 0.13f && field.screenField[i10] < 0.13f && field.screenField[i01] < 0.13f
                                && field.sanctuaryField[i10] < 0.13f && field.sanctuaryField[i11] < 0.13f && field.sanctuaryField[i01] < 0.13f) {
                            continue;
                        }
                        float wx0 = field.minX + gx * field.stepX;
                        float sx0 = wx0 * scale + offsetX;
                        float sx1 = (wx0 + field.stepX) * scale + offsetX;

                        sampleBattleZoneFieldVertexColor(field, group.battleZones, suppressScreenChannel, i00, fade, SCRATCH_BZ_COLOR);
                        float r00 = SCRATCH_BZ_COLOR[0], g00 = SCRATCH_BZ_COLOR[1], b00 = SCRATCH_BZ_COLOR[2], a00 = SCRATCH_BZ_COLOR[3];
                        sampleBattleZoneFieldVertexColor(field, group.battleZones, suppressScreenChannel, i10, fade, SCRATCH_BZ_COLOR);
                        float r10 = SCRATCH_BZ_COLOR[0], g10 = SCRATCH_BZ_COLOR[1], b10 = SCRATCH_BZ_COLOR[2], a10 = SCRATCH_BZ_COLOR[3];
                        sampleBattleZoneFieldVertexColor(field, group.battleZones, suppressScreenChannel, i11, fade, SCRATCH_BZ_COLOR);
                        float r11 = SCRATCH_BZ_COLOR[0], g11 = SCRATCH_BZ_COLOR[1], b11 = SCRATCH_BZ_COLOR[2], a11 = SCRATCH_BZ_COLOR[3];
                        sampleBattleZoneFieldVertexColor(field, group.battleZones, suppressScreenChannel, i01, fade, SCRATCH_BZ_COLOR);
                        float r01 = SCRATCH_BZ_COLOR[0], g01 = SCRATCH_BZ_COLOR[1], b01 = SCRATCH_BZ_COLOR[2], a01 = SCRATCH_BZ_COLOR[3];

                        if (a00 + a10 + a11 + a01 <= 0.004f) continue;
                        // Propagate nearest non-zero RGB into zero-alpha corners so bilinear fade never darkens through black!
                        float fbR = a00 > 0f ? r00 : (a10 > 0f ? r10 : (a11 > 0f ? r11 : r01));
                        float fbG = a00 > 0f ? g00 : (a10 > 0f ? g10 : (a11 > 0f ? g11 : g01));
                        float fbB = a00 > 0f ? b00 : (a10 > 0f ? b10 : (a11 > 0f ? b11 : b01));
                        if (a00 <= 0f) { r00 = fbR; g00 = fbG; b00 = fbB; }
                        if (a10 <= 0f) { r10 = fbR; g10 = fbG; b10 = fbB; }
                        if (a11 <= 0f) { r11 = fbR; g11 = fbG; b11 = fbB; }
                        if (a01 <= 0f) { r01 = fbR; g01 = fbG; b01 = fbB; }

                        GL11.glColor4f(r00, g00, b00, a00);
                        GL11.glVertex2f(sx0, sy0);
                        GL11.glColor4f(r10, g10, b10, a10);
                        GL11.glVertex2f(sx1, sy0);
                        GL11.glColor4f(r11, g11, b11, a11);
                        GL11.glVertex2f(sx1, sy1);
                        GL11.glColor4f(r01, g01, b01, a01);
                        GL11.glVertex2f(sx0, sy1);
                    }
                }
                GL11.glEnd();

                // 2. Active 1..K Contested Engagement Zone Rings + Recon Screen Blanket + Rear Lee / Killzone Contours
                if (hasLiveEngagementZones) {
                    for (int ei = 0; ei < group.activeEngagementZoneCount; ei++) {
                        DivisionModel.OtcEngagementZone ez = group.engagementZones[ei];
                        if (ez == null || !ez.active) continue;
                        String fStatus = describeEngagementZoneForceStatus(ez);
                        float r, g, b, ringA;
                        if ("FIRE INFERIORITY".equals(fStatus)) {
                            r = 1.00f; g = 0.44f; b = 0.34f; ringA = 0.78f;
                        } else if (ez.exposedFlankScore >= 18f) {
                            r = 1.00f; g = 0.82f; b = 0.28f; ringA = 0.74f;
                        } else if ("FIRE SUPERIORITY".equals(fStatus)) {
                            r = 0.34f; g = 0.94f; b = 0.80f; ringA = 0.70f;
                        } else {
                            r = 0.42f; g = 0.88f; b = 1.00f; ringA = 0.66f;
                        }
                        float cx = ez.center.x * scale + offsetX;
                        float cy = ez.center.y * scale + offsetY;
                        float radPx = Math.max(18f, ez.radius * scale);
                        GL11.glLineWidth(("FIRE INFERIORITY".equals(fStatus) || ez.exposedFlankScore >= 18f) ? 1.85f : 1.45f);
                        GL11.glColor4f(r, g, b, ringA * 0.86f * fade);
                        drawScreenDashedRingRaw(cx, cy, radPx, 28);

                        // Crisp clash-center reticle
                        float cr = 4.8f;
                        GL11.glLineWidth(1.4f);
                        GL11.glColor4f(r, g, b, Math.min(1f, ringA * 1.1f) * fade);
                        GL11.glBegin(GL11.GL_LINES);
                        GL11.glVertex2f(cx - cr, cy);
                        GL11.glVertex2f(cx + cr, cy);
                        GL11.glVertex2f(cx, cy - cr);
                        GL11.glVertex2f(cx, cy + cr);
                        GL11.glEnd();
                    }
                }

                float bzAx = group.battleZoneAxisInitialized ? group.battleZoneAxisX
                        : (group.echelonFrameInitialized ? group.echelonAxisX : 0f);
                float bzAy = group.battleZoneAxisInitialized ? group.battleZoneAxisY
                        : (group.echelonFrameInitialized ? group.echelonAxisY : (group.side == 0 ? 1f : -1f));

                for (int zi = 0; zi < group.battleZones.length; zi++) {
                    DivisionModel.OtcBattleZone z = group.battleZones[zi];
                    if (z == null || !z.active) continue;

                    if (z.type == DivisionModel.OtcBattleZoneType.STRIKE_KILL_BOX && z.focalRadius > 80f) {
                        float kSx = z.center.x * scale + offsetX;
                        float kSy = z.center.y * scale + offsetY;
                        float kRad = Math.max(14f, z.focalRadius * scale);
                        GL11.glLineWidth(2.1f);
                        GL11.glColor4f(1.00f, 0.80f, 0.28f, 0.80f * fade);
                        drawScreenDashedRingRaw(kSx, kSy, kRad, 24);
                        continue;
                    }
                    // When 1..K live Contested Engagement Zones are active, only draw isobar contours for non-frontline
                    // utility envelopes (REAR_SANCTUARY lee & pre-contact VAN_RECON_SCREEN) so fixed 3-slot wing lobes
                    // never blink in and out over real multi-cluster firefights!
                    if (hasLiveEngagementZones
                            && (z.type == DivisionModel.OtcBattleZoneType.CENTER_ANVIL
                                    || z.type == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR
                                    || z.type == DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR)) {
                        continue;
                    }
                    // In pure Fog of War before contact, wing sectors belong to the Echelon layer (no ghost wing blobs)
                    if (!hasLiveEngagementZones && !group.mainBodyContactDeveloped
                            && (z.type == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR
                                    || z.type == DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR)) {
                        continue;
                    }
                    // Do not draw a ghost CENTER LINE contour in a pure-scout wolfpack before contact when no main body exists
                    if (!hasLiveEngagementZones && !group.mainBodyContactDeveloped
                            && z.type == DivisionModel.OtcBattleZoneType.CENTER_ANVIL
                            && !z.isMainBodyPresent) {
                        continue;
                    }
                    if (z.type == DivisionModel.OtcBattleZoneType.REAR_SANCTUARY && !z.hasRearLeeAssets) {
                        continue;
                    }
                    if (z.type == DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN
                            && ((group.mainBodyContactDeveloped && z.hostileTsfDemand < 8f) || hasLiveEngagementZones)) {
                        continue;
                    }

                    float[] chan = getZoneFieldArray(field, z.type);
                    if (chan == null) continue;
                    boolean hasWeakSeam = z.seamOpportunityScore > 18f;
                    float deficit = z.hostileTsfDemand - z.getEffectiveHorizonFriendlySupply();
                    float r, g, b, lineA;
                    if (hasWeakSeam) {
                        r = 1.00f; g = 0.82f; b = 0.28f; lineA = 0.72f;
                    } else if (deficit > 8f) {
                        r = 1.00f; g = 0.44f; b = 0.34f; lineA = 0.75f;
                    } else if (z.type == DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN) {
                        r = 0.28f; g = 0.95f; b = 0.76f; lineA = 0.56f;
                    } else if (z.type == DivisionModel.OtcBattleZoneType.REAR_SANCTUARY) {
                        r = 0.36f; g = 0.64f; b = 0.98f; lineA = 0.48f;
                    } else {
                        r = 0.40f; g = 0.88f; b = 1.00f; lineA = 0.62f;
                    }

                    boolean isWingSector = z.type == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR
                            || z.type == DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR;
                    boolean isMultiScoutBlanket = z.type == DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN
                            && z.reconNodeCount >= 2;
                    float isoCut = isMultiScoutBlanket
                            ? Math.max(0.16f, z.peakIntensity * 0.28f)
                            : (isWingSector
                                    ? Math.max(0.18f, z.peakIntensity * 0.30f)
                                    : Math.max(0.20f, z.peakIntensity * 0.42f));
                    GL11.glLineWidth((hasWeakSeam || deficit > 8f) ? 1.75f : 1.25f);
                    GL11.glColor4f(r, g, b, lineA * 0.85f * fade);
                    drawMarchingSquaresIsobarScreen(field, chan, isoCut, scale, offsetX, offsetY);

                    if (z.type == DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN && z.reconNodeCount > 0) {
                        drawReconBlanketFrontierScreen(z, bzAx, bzAy, scale, offsetX, offsetY, r, g, b, lineA * fade);
                    }

                    // Anchor focal reticle at smooth zone center for unified envelopes (Recon Blanket, Rear Lee, pre-contact Center),
                    // or peakPoint for localized mid-combat intensity peaks — never snapping onto one lone edge frigate!
                    boolean useSmoothCenter = z.type == DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN
                            || z.type == DivisionModel.OtcBattleZoneType.REAR_SANCTUARY
                            || (!group.mainBodyContactDeveloped && z.type == DivisionModel.OtcBattleZoneType.CENTER_ANVIL);
                    float fxW = useSmoothCenter ? z.center.x : z.peakPoint.x;
                    float fyW = useSmoothCenter ? z.center.y : z.peakPoint.y;
                    float pxScreen = fxW * scale + offsetX;
                    float pyScreen = fyW * scale + offsetY;
                    float cr = 4.8f;
                    GL11.glLineWidth(1.4f);
                    GL11.glColor4f(r, g, b, Math.min(1f, lineA * 1.1f) * fade);
                    GL11.glBegin(GL11.GL_LINES);
                    GL11.glVertex2f(pxScreen - cr, pyScreen);
                    GL11.glVertex2f(pxScreen + cr, pyScreen);
                    GL11.glVertex2f(pxScreen, pyScreen - cr);
                    GL11.glVertex2f(pxScreen, pyScreen + cr);
                    GL11.glEnd();
                }
            }

            /**
             * Zero-allocation intra-division Engagement Zone & Survivability Relief Band envelope in world space.
             * Models how a division controls lateral frontage ({@code 2 * frontHalfWidth}) and longitudinal depth
             * ({@code frontRearS..frontFwdS} Gun-Range Engagement Band + {@code rearBackS..rearFwdS} Safe Relief or
             * 2nd-Rank Overwatch Band) to bring constituent ships into gun range while preserving damaged/fluxed hulls.
             */
            public static final class DivisionEngagementBandGeometry {
                public boolean valid;
                public float originX;
                public float originY;
                public float fwdX;
                public float fwdY;
                public float latX;
                public float latY;
                public boolean hasStrikeBand;
                public boolean strikeActive;
                public float strikeHalfWidth;
                public float strikeFwdS;
                public float strikeRearS;
                public float strikeRangeWorld;
                public int strikeShipCount;
                public float frontHalfWidth;
                public float frontFwdS;
                public float frontRearS;
                public boolean hasSecondBand;
                /** -1 = defensive rank-relief sanctuary pocket, +1 = offensive 2-rank spearhead overwatch, 0 = rear safe-depth band. */
                public int depthMode;
                public float rearHalfWidth;
                public float rearFwdS;
                public float rearBackS;
                public int frontShipCount;
                public int reliefShipCount;
                public DivisionModel.TacticalZoneType zoneType;
                public DivisionModel.DivisionZoneRegime zoneRegime;
                /** TSFC band deformation curvature [-1..+1]: + = concave target-wrapping crescent, 0 = planar line, - = convex dome/wedge. */
                public float curvature;
                /** Directional TSFC port/starboard skew [-0.35..+0.35] from directional space dominance envelope. */
                public float flankSkew;
                public boolean inGunRange;
            }

            private static final DivisionEngagementBandGeometry SCRATCH_DIV_BAND = new DivisionEngagementBandGeometry();

            public static boolean computeDivisionEngagementBandEnvelope(
                    CombatEngineAPI engine,
                    DivisionState div,
                    DivisionEngagementBandGeometry out) {
                if (out == null) return false;
                out.valid = false;
                if (div == null || !div.isCombatEffective() || div.centroid == null) return false;
                if (div.archetype != null
                        && (div.archetype.isCarrierArchetype()
                        || div.archetype == DivisionModel.DivisionArchetype.SERVICE_GROUP)) {
                    return false;
                }
                List<ShipAPI> alive = div.getAliveMembers();
                int n = alive.size();
                if (n <= 0) return false;

                float fx = div.formationHeadingInitialized ? div.formationHeadingX : 0f;
                float fy = div.formationHeadingInitialized ? div.formationHeadingY : (div.side == 0 ? 1f : -1f);
                if (!div.formationHeadingInitialized && div.targetEnemyDivision != null) {
                    Vector2f visE = resolveVisibleCentroidReadOnly(engine, div.side, div.targetEnemyDivision);
                    if (visE != null) {
                        fx = visE.x - div.centroid.x;
                        fy = visE.y - div.centroid.y;
                    }
                }
                float fLen = (float) Math.sqrt(fx * fx + fy * fy);
                if (fLen > 1e-4f) {
                    fx /= fLen;
                    fy /= fLen;
                } else {
                    fx = 0f;
                    fy = (div.side == 0) ? 1f : -1f;
                }
                float lx = fy;
                float ly = -fx;

                float spacing = Math.max(175f, div.stationSpacing);
                boolean defensiveRelief = div.inDoubleLineRelief
                        && div.depthFormationMode == -1
                        && div.engagementZoneShipCount >= 1
                        && div.safeZoneShipCount >= 1;
                boolean offensiveSpearhead = div.inDoubleLineRelief
                        && div.depthFormationMode == 1
                        && n >= 4;

                int frontCount = defensiveRelief
                        ? div.engagementZoneShipCount
                        : (offensiveSpearhead ? Math.max(2, (n + 1) / 2) : n);
                int secondCount = defensiveRelief
                        ? div.safeZoneShipCount
                        : (offensiveSpearhead ? Math.max(0, n - frontCount) : 0);

                PermanentDivisionManager.DivisionFormation fm = (div.activeFormation != null)
                        ? div.activeFormation
                        : (div.doctrinalFormation != null
                                ? div.doctrinalFormation
                                : PermanentDivisionManager.DivisionFormation.LINE_ABREAST);

                // Measure planned slot frontage & depth for the active front rank (compresses when ships drop to 2nd rank!)
                float maxSlotLat = 0f;
                float minSlotS = 0f;
                float maxSlotS = 0f;
                float slotSpacing = offensiveSpearhead ? (spacing * 0.90f) : spacing;
                PermanentDivisionManager.DivisionFormation frontFm = offensiveSpearhead
                        ? (fm == PermanentDivisionManager.DivisionFormation.FORWARD_WEDGE
                                ? PermanentDivisionManager.DivisionFormation.FORWARD_WEDGE
                                : PermanentDivisionManager.DivisionFormation.LINE_ABREAST)
                        : fm;
                for (int k = 0; k < frontCount; k++) {
                    float[] loc = DivisionFormationNavigator.computeLocalFormationOffset(div, frontFm, k, frontCount, slotSpacing);
                    float aLat = Math.abs(loc[0]);
                    if (aLat > maxSlotLat) maxSlotLat = aLat;
                    if (k == 0) {
                        minSlotS = loc[1];
                        maxSlotS = loc[1];
                    } else {
                        if (loc[1] < minSlotS) minSlotS = loc[1];
                        if (loc[1] > maxSlotS) maxSlotS = loc[1];
                    }
                }

                // Blend with live non-straggler front-rank ship projections so the band hugs the real fighting hulls
                float liveMaxLat = 0f;
                float liveMinS = 0f;
                float liveMaxS = 0f;
                boolean anyFrontMeasured = false;
                float maxHullPad = 85f;
                for (int i = 0; i < n; i++) {
                    ShipAPI s = alive.get(i);
                    if (s == null || s.getLocation() == null) continue;
                    if (div.detachedStragglerIds != null && div.detachedStragglerIds.contains(s.getId())) continue;
                    float hRad = DivisionFormationNavigator.resolveEffectiveHullCollisionRadius(s);
                    if (hRad > maxHullPad) maxHullPad = hRad;
                    DivisionModel.ShipRankState rs = (s.getId() != null) ? div.shipRankStateByShipId.get(s.getId()) : null;
                    if (defensiveRelief && rs == DivisionModel.ShipRankState.RELIEF_SAFE) continue;
                    float rx = s.getLocation().x - div.centroid.x;
                    float ry = s.getLocation().y - div.centroid.y;
                    float projS = rx * fx + ry * fy;
                    float projU = Math.abs(rx * lx + ry * ly);
                    if (!anyFrontMeasured) {
                        liveMinS = projS;
                        liveMaxS = projS;
                        liveMaxLat = projU;
                        anyFrontMeasured = true;
                    } else {
                        if (projS < liveMinS) liveMinS = projS;
                        if (projS > liveMaxS) liveMaxS = projS;
                        if (projU > liveMaxLat) liveMaxLat = projU;
                    }
                }

                float hullMargin = Math.max(125f, Math.min(260f, maxHullPad * 1.15f));
                float plannedHalfW = maxSlotLat + hullMargin;
                float liveHalfW = anyFrontMeasured ? Math.min(plannedHalfW + spacing * 0.45f, liveMaxLat + hullMargin) : plannedHalfW;
                float frontHalfW = Math.max(165f, 0.62f * plannedHalfW + 0.38f * liveHalfW);

                float depthPadFwd = Math.max(115f, Math.min(220f, maxHullPad * 1.05f));
                float depthPadRear = Math.max(110f, Math.min(210f, maxHullPad * 0.95f));
                float shiftBias = defensiveRelief ? 55f : (offensiveSpearhead ? 65f : 0f);
                float frontFwdS = Math.max(maxSlotS + shiftBias, anyFrontMeasured ? Math.min(360f, liveMaxS) : 0f) + depthPadFwd;
                float frontRearS = Math.min(minSlotS + shiftBias, anyFrontMeasured ? Math.max(-420f, liveMinS * 0.65f) : 0f) - depthPadRear;
                if (offensiveSpearhead) {
                    // Front band wraps Rank 1; Rank 2 sits in the overwatch band right behind frontRearS
                    frontRearS = Math.max(frontRearS, -Math.max(115f, slotSpacing * 0.36f));
                }
                if (frontFwdS - frontRearS < 210f) {
                    float mid = 0.5f * (frontFwdS + frontRearS);
                    frontFwdS = mid + 105f;
                    frontRearS = mid - 105f;
                }

                DivisionModel.TacticalZoneType zType = (div.currentDivisionZone != null)
                        ? div.currentDivisionZone
                        : DivisionModel.TacticalZoneType.SAFE_ZONE;
                boolean inGunRange = div.inRangeFirepowerScore > 0f || div.firepowerInRangeUptime >= 0.12f;
                if (!inGunRange && div.targetEnemyDivision != null && div.avgEngageRange > 200f) {
                    Vector2f eVis = resolveVisibleCentroidReadOnly(engine, div.side, div.targetEnemyDivision);
                    if (eVis != null) {
                        float dE = DivisionUiWidgets.distance(div.centroid, eVis);
                        inGunRange = dE <= div.avgEngageRange * 1.06f + Math.max(80f, div.targetEnemyDivision.spreadRadius * 0.35f);
                    }
                }

                out.valid = true;
                out.originX = div.centroid.x;
                out.originY = div.centroid.y;
                out.fwdX = fx;
                out.fwdY = fy;
                out.latX = lx;
                out.latY = ly;
                out.frontHalfWidth = frontHalfW;
                out.frontFwdS = frontFwdS;
                out.frontRearS = frontRearS;
                out.frontShipCount = frontCount;
                out.reliefShipCount = defensiveRelief ? secondCount : 0;
                out.zoneType = zType;
                out.inGunRange = inGunRange;

                DivisionModel.DivisionZoneRegime regime = (div.activeZoneRegime != null)
                        ? div.activeZoneRegime
                        : DivisionModel.DivisionZoneRegime.ENGAGE_LINE;
                out.zoneRegime = regime;

                // Resolve TSFC curvature: concave (+0.55..+0.94) when wrapping a target in REVERSE_SEMICIRCLE / STRIKE_ENVELOP,
                // planar (~0) in LINE_ABREAST gun-trading, convex (-0.25..-0.85) in FORWARD_WEDGE / FORWARD_SEMICIRCLE / CIRCLE.
                float curv = div.zoneCurvature;
                if (fm == PermanentDivisionManager.DivisionFormation.REVERSE_SEMICIRCLE && curv < 0.45f) {
                    curv = (regime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP) ? 0.76f : 0.48f;
                } else if (fm == PermanentDivisionManager.DivisionFormation.FORWARD_SEMICIRCLE && curv > -0.45f) {
                    curv = -0.58f;
                } else if (fm == PermanentDivisionManager.DivisionFormation.FORWARD_WEDGE && curv > -0.20f) {
                    curv = -0.28f;
                } else if (fm == PermanentDivisionManager.DivisionFormation.LINE_ABREAST
                        && regime == DivisionModel.DivisionZoneRegime.ENGAGE_LINE) {
                    curv = Math.max(-0.10f, Math.min(0.10f, curv));
                }
                out.curvature = Math.max(-0.95f, Math.min(0.95f, curv));

                // Sample directional TSFC Space envelope on port (-lat) vs starboard (+lat) so asymmetric flank threat bends the band!
                float skew = 0f;
                if (div.directionalSpaceInitialized && div.directionalSpaceDominatedRadii != null) {
                    float fwdDeg = CombatPhysicsProfile.fastAtan2Deg(fy, fx);
                    if (fwdDeg < 0f) fwdDeg += 360f;
                    int portSec = ((int) Math.round((fwdDeg + 90f) / 15f)) % 24;
                    int stbdSec = ((int) Math.round((fwdDeg + 270f) / 15f)) % 24;
                    if (portSec < 0) portSec += 24;
                    if (stbdSec < 0) stbdSec += 24;
                    float portR = div.directionalSpaceDominatedRadii[portSec];
                    float stbdR = div.directionalSpaceDominatedRadii[stbdSec];
                    float sumR = portR + stbdR;
                    if (sumR > 100f) {
                        // Note lx = +fy, ly = -fx (starboard = +u, port = -u)
                        skew = Math.max(-0.32f, Math.min(0.32f, (stbdR - portR) / sumR));
                    }
                }
                out.flankSkew = skew;

                // 1. Forward STRIKE Band (ahead of ENGAGE band: frontFwdS .. strikeFwdS)
                float effStrikeR = BattlefieldFirepowerEvaluator.resolveEffectiveDivisionStrikeRange(
                        engine, div, div.targetEnemyDivision);
                boolean strikeActive = regime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP
                        || regime == DivisionModel.DivisionZoneRegime.STRIKE_SPEARHEAD
                        || div.currentIntent == DivisionModel.DivisionIntentType.TOT_ALPHA_STRIKE
                        || (div.currentIntent == DivisionModel.DivisionIntentType.PRESS_HOME && div.strikeTimeAdvantageScore >= 0.0f)
                        || div.strikeZoneShipCount > 0;
                out.hasStrikeBand = true;
                out.strikeActive = strikeActive;
                out.strikeRangeWorld = effStrikeR;
                out.strikeShipCount = div.strikeZoneShipCount;
                out.strikeRearS = frontFwdS;
                float activeStrikeDepth = Math.max(240f, Math.min(620f, effStrikeR * 0.78f));
                float dormantStrikeDepth = Math.max(135f, Math.min(260f, effStrikeR * 0.34f));
                if (div.targetEnemyDivision != null) {
                    Vector2f visTgt = (div.engagementEnvelopeValid)
                            ? div.zoneTargetAnchor
                            : resolveVisibleCentroidReadOnly(engine, div.side, div.targetEnemyDivision);
                    if (visTgt != null) {
                        float tProjS = (visTgt.x - div.centroid.x) * fx + (visTgt.y - div.centroid.y) * fy;
                        float penDepth = Math.max(220f, Math.min(540f,
                                div.zoneTargetHullDepth + Math.min(260f, div.targetEnemyDivision.spreadRadius * 0.38f)));
                        float maxCommitHorizon = Math.max(1650f, Math.max(div.standoffRange, div.avgEngageRange) * 1.45f);
                        if (strikeActive && tProjS > frontFwdS + 80f && tProjS <= frontFwdS + maxCommitHorizon) {
                            // Extend the Strike Engagement Zone all the way INTO and THROUGH the target formation
                            // so committed strike/envelopment divisions slash across the enemy hulls instead of stopping short!
                            activeStrikeDepth = Math.max(activeStrikeDepth,
                                    Math.min(maxCommitHorizon + 260f, (tProjS - frontFwdS) + penDepth));
                        } else if (!strikeActive && tProjS > frontFwdS + 100f && tProjS <= frontFwdS + effStrikeR * 1.60f) {
                            dormantStrikeDepth = Math.max(dormantStrikeDepth,
                                    Math.min(effStrikeR * 0.85f, (tProjS - frontFwdS) + 120f));
                        }
                    }
                }
                out.strikeFwdS = frontFwdS + (strikeActive ? activeStrikeDepth : dormantStrikeDepth);
                out.strikeHalfWidth = (regime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP)
                        ? Math.max(frontHalfW * 1.04f, effStrikeR * 0.92f)
                        : (strikeActive ? (frontHalfW * 0.94f) : (frontHalfW * 0.88f));

                // 3. Aft REAR Band (behind ENGAGE band: rearBackS .. frontRearS)
                float reliefDepth = Math.max(440f, div.reliefRankDepth);
                if (defensiveRelief) {
                    out.hasSecondBand = true;
                    out.depthMode = -1;
                    float reliefSpan = (secondCount <= 1)
                            ? Math.max(210f, spacing * 0.62f + hullMargin * 0.85f)
                            : ((secondCount - 1) * 0.5f * spacing * 0.86f + spacing * 0.24f + hullMargin);
                    out.rearHalfWidth = Math.max(175f, Math.min(frontHalfW * 1.05f, Math.max(reliefSpan, frontHalfW * 0.76f)));
                    out.rearFwdS = frontRearS;
                    out.rearBackS = Math.min(frontRearS - 240f, -reliefDepth - hullMargin * 0.72f);
                } else if (offensiveSpearhead) {
                    out.hasSecondBand = true;
                    out.depthMode = 1;
                    float secondDepth = Math.max(240f, Math.min(390f, spacing * 0.78f));
                    out.rearHalfWidth = Math.max(165f, frontHalfW * 0.94f);
                    out.rearFwdS = frontRearS;
                    out.rearBackS = Math.min(frontRearS - 190f, -secondDepth - depthPadRear);
                } else {
                    out.hasSecondBand = true;
                    out.depthMode = 0;
                    out.rearHalfWidth = Math.max(165f, frontHalfW * 0.86f);
                    out.rearFwdS = frontRearS;
                    out.rearBackS = Math.min(frontRearS - 205f, -Math.max(360f, reliefDepth * 0.82f));
                }
                return true;
            }

            private static final int DIV_BAND_ARC_SEGS = 10;

            /**
             * Evaluates longitudinal TSFC deformation offset `dS(u)` across normalized frontage `u in [-1..+1]`:
             *  - `curvature > 0` (`STRIKE_ENVELOP` / `REVERSE_SEMICIRCLE`): concave forward-cupping crescent (`u = +-1` horns wrap forward around target)
             *  - `curvature == 0` (`ENGAGE_LINE` / `LINE_ABREAST`): flat planar gun-trading sill
             *  - `curvature < 0` (`DEFENSIVE_SCREEN` / `STRIKE_SPEARHEAD`): convex forward crown (`u = 0` leads, wings sweep aft)
             *  - `skew` bends port vs starboard from directional TSFC Space dominance envelope.
             */
            private static float evalDeformedBandLongitudinalOffset(float u, float halfW, float curvature, float skew) {
                float bendAmp = Math.min(285f, Math.max(42f, halfW * 0.44f));
                float quad = curvature * bendAmp * (u * u - 0.30f);
                float linearSkew = skew * Math.min(115f, halfW * 0.18f) * u;
                return quad + linearSkew;
            }

            private static void drawDeformedBandRibbonScreen(
                    float ox, float oy, float fx, float fy, float lx, float ly,
                    float rearS, float rearHw,
                    float fwdS, float fwdHw,
                    float curvature, float skew,
                    float scale, float offsetX, float offsetY,
                    float r0, float g0, float b0, float a0,
                    float r1, float g1, float b1, float a1) {
                GL11.glShadeModel(GL11.GL_SMOOTH);
                GL11.glBegin(GL11.GL_QUAD_STRIP);
                for (int s = 0; s <= DIV_BAND_ARC_SEGS; s++) {
                    float u = -1.0f + (2.0f * s) / DIV_BAND_ARC_SEGS;
                    float edgeFade = 1.0f - 0.18f * (u * u);
                    float dSr = evalDeformedBandLongitudinalOffset(u, rearHw, curvature, skew);
                    float dSf = evalDeformedBandLongitudinalOffset(u, fwdHw, curvature, skew);
                    float rx = (ox + fx * (rearS + dSr) + lx * (u * rearHw)) * scale + offsetX;
                    float ry = (oy + fy * (rearS + dSr) + ly * (u * rearHw)) * scale + offsetY;
                    float fwx = (ox + fx * (fwdS + dSf) + lx * (u * fwdHw)) * scale + offsetX;
                    float fwy = (oy + fy * (fwdS + dSf) + ly * (u * fwdHw)) * scale + offsetY;
                    GL11.glColor4f(r0, g0, b0, a0 * edgeFade);
                    GL11.glVertex2f(rx, ry);
                    GL11.glColor4f(r1, g1, b1, a1 * edgeFade);
                    GL11.glVertex2f(fwx, fwy);
                }
                GL11.glEnd();
            }

            private static void drawDeformedBandArcLineScreen(
                    float ox, float oy, float fx, float fy, float lx, float ly,
                    float baseS, float halfW, float curvature, float skew,
                    float scale, float offsetX, float offsetY,
                    boolean dashed, float dashPx, float lineWidth,
                    float cr, float cg, float cb, float ca) {
                GL11.glLineWidth(lineWidth);
                GL11.glColor4f(cr, cg, cb, ca);
                if (!dashed) {
                    GL11.glBegin(GL11.GL_LINE_STRIP);
                    for (int s = 0; s <= DIV_BAND_ARC_SEGS; s++) {
                        float u = -1.0f + (2.0f * s) / DIV_BAND_ARC_SEGS;
                        float dS = evalDeformedBandLongitudinalOffset(u, halfW, curvature, skew);
                        float px = (ox + fx * (baseS + dS) + lx * (u * halfW)) * scale + offsetX;
                        float py = (oy + fy * (baseS + dS) + ly * (u * halfW)) * scale + offsetY;
                        GL11.glVertex2f(px, py);
                    }
                    GL11.glEnd();
                } else {
                    float prevX = 0f, prevY = 0f;
                    for (int s = 0; s <= DIV_BAND_ARC_SEGS; s++) {
                        float u = -1.0f + (2.0f * s) / DIV_BAND_ARC_SEGS;
                        float dS = evalDeformedBandLongitudinalOffset(u, halfW, curvature, skew);
                        float px = (ox + fx * (baseS + dS) + lx * (u * halfW)) * scale + offsetX;
                        float py = (oy + fy * (baseS + dS) + ly * (u * halfW)) * scale + offsetY;
                        if (s > 0) {
                            drawScreenDashedLineRaw(prevX, prevY, px, py, dashPx);
                        }
                        prevX = px;
                        prevY = py;
                    }
                }
            }

            private static void drawDeformedBandFlankEdgesScreen(
                    float ox, float oy, float fx, float fy, float lx, float ly,
                    float rearS, float rearHw, float fwdS, float fwdHw,
                    float curvature, float skew,
                    float scale, float offsetX, float offsetY,
                    boolean dashed, float dashPx, float lineWidth,
                    float cr, float cg, float cb, float ca) {
                float dLr = evalDeformedBandLongitudinalOffset(-1f, rearHw, curvature, skew);
                float dLf = evalDeformedBandLongitudinalOffset(-1f, fwdHw, curvature, skew);
                float dRr = evalDeformedBandLongitudinalOffset(1f, rearHw, curvature, skew);
                float dRf = evalDeformedBandLongitudinalOffset(1f, fwdHw, curvature, skew);
                float rlX = (ox + fx * (rearS + dLr) - lx * rearHw) * scale + offsetX;
                float rlY = (oy + fy * (rearS + dLr) - ly * rearHw) * scale + offsetY;
                float flX = (ox + fx * (fwdS + dLf) - lx * fwdHw) * scale + offsetX;
                float flY = (oy + fy * (fwdS + dLf) - ly * fwdHw) * scale + offsetY;
                float rrX = (ox + fx * (rearS + dRr) + lx * rearHw) * scale + offsetX;
                float rrY = (oy + fy * (rearS + dRr) + ly * rearHw) * scale + offsetY;
                float frX = (ox + fx * (fwdS + dRf) + lx * fwdHw) * scale + offsetX;
                float frY = (oy + fy * (fwdS + dRf) + ly * fwdHw) * scale + offsetY;
                GL11.glLineWidth(lineWidth);
                GL11.glColor4f(cr, cg, cb, ca);
                if (!dashed) {
                    GL11.glBegin(GL11.GL_LINES);
                    GL11.glVertex2f(rlX, rlY);
                    GL11.glVertex2f(flX, flY);
                    GL11.glVertex2f(rrX, rrY);
                    GL11.glVertex2f(frX, frY);
                    GL11.glEnd();
                } else {
                    drawScreenDashedLineRaw(rlX, rlY, flX, flY, dashPx);
                    drawScreenDashedLineRaw(rrX, rrY, frX, frY, dashPx);
                }
            }

            private static void renderDivisionEngagementZoneBandsGeometry(
                    CombatEngineAPI engine,
                    BattleGroupState group,
                    boolean isAllied,
                    float scale,
                    float offsetX,
                    float offsetY,
                    float fade) {
                if (group == null || group.divisions.isEmpty()) return;
                for (int i = 0, n = group.divisions.size(); i < n; i++) {
                    DivisionState div = group.divisions.get(i);
                    if (!computeDivisionEngagementBandEnvelope(engine, div, SCRATCH_DIV_BAND) || !SCRATCH_DIV_BAND.valid) {
                        continue;
                    }
                    float ox = SCRATCH_DIV_BAND.originX;
                    float oy = SCRATCH_DIV_BAND.originY;
                    float fx = SCRATCH_DIV_BAND.fwdX;
                    float fy = SCRATCH_DIV_BAND.fwdY;
                    float lx = SCRATCH_DIV_BAND.latX;
                    float ly = SCRATCH_DIV_BAND.latY;
                    float fHw = SCRATCH_DIV_BAND.frontHalfWidth;
                    float sFwd = SCRATCH_DIV_BAND.frontFwdS;
                    float sRear = SCRATCH_DIV_BAND.frontRearS;
                    float curv = SCRATCH_DIV_BAND.curvature;
                    float skew = SCRATCH_DIV_BAND.flankSkew;

                    float fr, fg, fb, fillPeakA, lineA;
                    switch (SCRATCH_DIV_BAND.zoneType) {
                        case KILL_ZONE:
                            fr = 1.00f; fg = 0.42f; fb = 0.32f;
                            fillPeakA = 0.115f; lineA = 0.82f;
                            break;
                        case OVERMATCH_BAND:
                            fr = 0.30f; fg = 0.96f; fb = 0.78f;
                            fillPeakA = 0.095f; lineA = 0.76f;
                            break;
                        case ENGAGEMENT_ZONE:
                            fr = isAllied ? 0.96f : 0.40f;
                            fg = isAllied ? 0.88f : 0.88f;
                            fb = isAllied ? 0.48f : 1.00f;
                            fillPeakA = 0.088f; lineA = 0.72f;
                            break;
                        case SAFE_ZONE:
                        default:
                            fr = isAllied ? 0.86f : 0.44f;
                            fg = isAllied ? 0.80f : 0.74f;
                            fb = isAllied ? 0.50f : 0.96f;
                            fillPeakA = 0.036f; lineA = 0.36f;
                            break;
                    }

                    // -------------------------------------------------------------------------
                    // BAND 1: STRIKE Engagement Band (forward torpedo / alpha kill band, TSFC-curved)
                    // -------------------------------------------------------------------------
                    if (SCRATCH_DIV_BAND.hasStrikeBand) {
                        float stRear = SCRATCH_DIV_BAND.strikeRearS;
                        float stFwd = SCRATCH_DIV_BAND.strikeFwdS;
                        float stHw = SCRATCH_DIV_BAND.strikeHalfWidth;
                        float stCurv = (SCRATCH_DIV_BAND.zoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP)
                                ? Math.min(0.98f, curv * 1.12f)
                                : curv;
                        if (SCRATCH_DIV_BAND.strikeActive) {
                            float sr = 1.00f, sg = 0.58f, sb = 0.24f;
                            drawDeformedBandRibbonScreen(
                                    ox, oy, fx, fy, lx, ly,
                                    stRear, fHw, stFwd, stHw, stCurv, skew,
                                    scale, offsetX, offsetY,
                                    sr, sg, sb, 0.058f * fade,
                                    sr, sg, sb, 0.118f * fade);
                            drawDeformedBandArcLineScreen(
                                    ox, oy, fx, fy, lx, ly,
                                    stFwd, stHw, stCurv, skew,
                                    scale, offsetX, offsetY,
                                    false, 9f, 1.85f,
                                    1.00f, 0.66f, 0.28f, 0.84f * fade);
                            drawDeformedBandFlankEdgesScreen(
                                    ox, oy, fx, fy, lx, ly,
                                    stRear, fHw, stFwd, stHw, stCurv, skew,
                                    scale, offsetX, offsetY,
                                    false, 9f, 1.45f,
                                    1.00f, 0.62f, 0.26f, 0.72f * fade);
                        } else {
                            // Dormant Strike Horizon (shows where close-in Strike range lies ahead of Engage band)
                            float sr = 1.00f, sg = 0.68f, sb = 0.34f;
                            drawDeformedBandRibbonScreen(
                                    ox, oy, fx, fy, lx, ly,
                                    stRear, fHw, stFwd, stHw, stCurv, skew,
                                    scale, offsetX, offsetY,
                                    sr, sg, sb, 0.016f * fade,
                                    sr, sg, sb, 0.032f * fade);
                            drawDeformedBandArcLineScreen(
                                    ox, oy, fx, fy, lx, ly,
                                    stFwd, stHw, stCurv, skew,
                                    scale, offsetX, offsetY,
                                    true, 10f, 1.10f,
                                    sr, sg, sb, 0.32f * fade);
                            drawDeformedBandFlankEdgesScreen(
                                    ox, oy, fx, fy, lx, ly,
                                    stRear, fHw, stFwd, stHw, stCurv, skew,
                                    scale, offsetX, offsetY,
                                    true, 10f, 1.00f,
                                    sr, sg, sb, 0.24f * fade);
                        }
                    }

                    // -------------------------------------------------------------------------
                    // BAND 2: ENGAGE Band (sustained main-battery gun-trading band, TSFC-curved)
                    // -------------------------------------------------------------------------
                    drawDeformedBandRibbonScreen(
                            ox, oy, fx, fy, lx, ly,
                            sRear, fHw, sFwd, fHw, curv, skew,
                            scale, offsetX, offsetY,
                            fr, fg, fb, fillPeakA * 0.54f * fade,
                            fr, fg, fb, fillPeakA * fade);
                    drawDeformedBandArcLineScreen(
                            ox, oy, fx, fy, lx, ly,
                            sFwd, fHw, curv, skew,
                            scale, offsetX, offsetY,
                            !SCRATCH_DIV_BAND.inGunRange, 10f,
                            SCRATCH_DIV_BAND.inGunRange ? 1.85f : 1.35f,
                            fr, fg, fb, (SCRATCH_DIV_BAND.inGunRange ? lineA : lineA * 0.84f) * fade);
                    drawDeformedBandFlankEdgesScreen(
                            ox, oy, fx, fy, lx, ly,
                            sRear, fHw, sFwd, fHw, curv, skew,
                            scale, offsetX, offsetY,
                            false, 9f, 1.45f,
                            fr, fg, fb, lineA * 0.78f * fade);
                    drawDeformedBandArcLineScreen(
                            ox, oy, fx, fy, lx, ly,
                            sRear, fHw, curv, skew,
                            scale, offsetX, offsetY,
                            true, 9f, 1.15f,
                            fr, fg, fb, lineA * 0.54f * fade);

                    // -------------------------------------------------------------------------
                    // BAND 3: REAR Band (survivability relief / 2nd-rank overwatch / reserve sanctuary)
                    // -------------------------------------------------------------------------
                    if (SCRATCH_DIV_BAND.hasSecondBand) {
                        float rHw = SCRATCH_DIV_BAND.rearHalfWidth;
                        float rFwd = SCRATCH_DIV_BAND.rearFwdS;
                        float rBack = SCRATCH_DIV_BAND.rearBackS;
                        float rearCurv = curv * 0.78f;

                        if (SCRATCH_DIV_BAND.depthMode == -1) {
                            // Active Survivability Relief Band: warm amber seam fading into sanctuary blue pocket
                            drawDeformedBandRibbonScreen(
                                    ox, oy, fx, fy, lx, ly,
                                    rBack, rHw, rFwd, fHw, rearCurv, skew,
                                    scale, offsetX, offsetY,
                                    0.38f, 0.68f, 1.00f, 0.095f * fade,
                                    1.00f, 0.80f, 0.34f, 0.068f * fade);
                            drawDeformedBandFlankEdgesScreen(
                                    ox, oy, fx, fy, lx, ly,
                                    rBack, rHw, rFwd, fHw, rearCurv, skew,
                                    scale, offsetX, offsetY,
                                    true, 9f, 1.40f,
                                    1.00f, 0.82f, 0.38f, 0.72f * fade);
                            drawDeformedBandArcLineScreen(
                                    ox, oy, fx, fy, lx, ly,
                                    rBack, rHw, rearCurv, skew,
                                    scale, offsetX, offsetY,
                                    true, 11f, 1.40f,
                                    0.46f, 0.76f, 1.00f, 0.78f * fade);
                        } else if (SCRATCH_DIV_BAND.depthMode == 1) {
                            // Active Offensive 2-Rank Spearhead Overwatch Band
                            drawDeformedBandRibbonScreen(
                                    ox, oy, fx, fy, lx, ly,
                                    rBack, rHw, rFwd, fHw, rearCurv, skew,
                                    scale, offsetX, offsetY,
                                    0.32f, 0.82f, 0.98f, 0.050f * fade,
                                    0.30f, 0.96f, 0.80f, 0.084f * fade);
                            drawDeformedBandFlankEdgesScreen(
                                    ox, oy, fx, fy, lx, ly,
                                    rBack, rHw, rFwd, fHw, rearCurv, skew,
                                    scale, offsetX, offsetY,
                                    true, 9f, 1.35f,
                                    0.34f, 0.96f, 0.82f, 0.68f * fade);
                            drawDeformedBandArcLineScreen(
                                    ox, oy, fx, fy, lx, ly,
                                    rBack, rHw, rearCurv, skew,
                                    scale, offsetX, offsetY,
                                    true, 10f, 1.35f,
                                    0.34f, 0.96f, 0.82f, 0.68f * fade);
                        } else {
                            // Standby Rear Relief Sanctuary Band behind single-rank line
                            drawDeformedBandRibbonScreen(
                                    ox, oy, fx, fy, lx, ly,
                                    rBack, rHw, rFwd, fHw, rearCurv, skew,
                                    scale, offsetX, offsetY,
                                    0.38f, 0.68f, 1.00f, 0.036f * fade,
                                    0.40f, 0.74f, 1.00f, 0.018f * fade);
                            drawDeformedBandFlankEdgesScreen(
                                    ox, oy, fx, fy, lx, ly,
                                    rBack, rHw, rFwd, fHw, rearCurv, skew,
                                    scale, offsetX, offsetY,
                                    true, 11f, 1.05f,
                                    0.44f, 0.74f, 1.00f, 0.28f * fade);
                            drawDeformedBandArcLineScreen(
                                    ox, oy, fx, fy, lx, ly,
                                    rBack, rHw, rearCurv, skew,
                                    scale, offsetX, offsetY,
                                    true, 11f, 1.10f,
                                    0.44f, 0.74f, 1.00f, 0.34f * fade);
                        }
                    }
                }
            }

            private static void renderDivisionEngagementZoneBandBadges(
                    CombatEngineAPI engine,
                    BattleGroupState group,
                    boolean isAllied,
                    float scale,
                    float offsetX,
                    float offsetY,
                    float fade) {
                if (group == null || group.divisions.isEmpty()) return;
                String pfx = isAllied ? "ally_dbz_" : "plr_dbz_";
                for (int i = 0, n = group.divisions.size(); i < n; i++) {
                    DivisionState div = group.divisions.get(i);
                    if (!computeDivisionEngagementBandEnvelope(engine, div, SCRATCH_DIV_BAND) || !SCRATCH_DIV_BAND.valid) {
                        continue;
                    }
                    String tagText = null;
                    Color tagCol = ZONE_COL_CYAN;
                    if (SCRATCH_DIV_BAND.zoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_ENVELOP) {
                        int sCnt = Math.max(1, SCRATCH_DIV_BAND.strikeShipCount > 0 ? SCRATCH_DIV_BAND.strikeShipCount : SCRATCH_DIV_BAND.frontShipCount);
                        tagText = "STRIKE ENVELOP " + sCnt + "S";
                        tagCol = ZONE_COL_WEAK_SEAM;
                    } else if (SCRATCH_DIV_BAND.zoneRegime == DivisionModel.DivisionZoneRegime.STRIKE_SPEARHEAD) {
                        int sCnt = Math.max(1, SCRATCH_DIV_BAND.strikeShipCount > 0 ? SCRATCH_DIV_BAND.strikeShipCount : SCRATCH_DIV_BAND.frontShipCount);
                        tagText = "STRIKE SPEAR " + sCnt + "S";
                        tagCol = ZONE_COL_WEAK_SEAM;
                    } else if (SCRATCH_DIV_BAND.depthMode == -1) {
                        tagText = "RELIEF " + SCRATCH_DIV_BAND.frontShipCount + "E/" + SCRATCH_DIV_BAND.reliefShipCount + "R";
                        tagCol = ZONE_COL_WEAK_SEAM;
                    } else if (SCRATCH_DIV_BAND.depthMode == 1) {
                        int rearCnt = Math.max(1, div.getAliveMembers().size() - SCRATCH_DIV_BAND.frontShipCount);
                        tagText = "SPEARHEAD " + SCRATCH_DIV_BAND.frontShipCount + "+" + rearCnt;
                        tagCol = ZONE_COL_TEAL;
                    } else if (SCRATCH_DIV_BAND.zoneType == DivisionModel.TacticalZoneType.KILL_ZONE) {
                        tagText = "KILL ZONE";
                        tagCol = ZONE_COL_DEFICIT;
                    } else if (SCRATCH_DIV_BAND.inGunRange) {
                        tagText = (SCRATCH_DIV_BAND.zoneType == DivisionModel.TacticalZoneType.OVERMATCH_BAND)
                                ? ("ENGAGE OVERMATCH " + SCRATCH_DIV_BAND.frontShipCount + "E")
                                : ("ENGAGE LINE " + SCRATCH_DIV_BAND.frontShipCount + "E");
                        tagCol = (SCRATCH_DIV_BAND.zoneType == DivisionModel.TacticalZoneType.OVERMATCH_BAND)
                                ? ZONE_COL_TEAL
                                : ZONE_COL_CYAN;
                    }
                    if (tagText == null) continue;

                    float anchorS = SCRATCH_DIV_BAND.hasSecondBand
                            ? (SCRATCH_DIV_BAND.rearBackS - 75f)
                            : (SCRATCH_DIV_BAND.frontRearS - 85f);
                    float wx = SCRATCH_DIV_BAND.originX + SCRATCH_DIV_BAND.fwdX * anchorS;
                    float wy = SCRATCH_DIV_BAND.originY + SCRATCH_DIV_BAND.fwdY * anchorS;
                    float sx = wx * scale + offsetX;
                    float sy = wy * scale + offsetY;

                    String key = pfx + div.divisionNumber;
                    LabelAPI lbl = getCachedLabel(key, tagText, Fonts.ORBITRON_12, tagCol);
                    if (lbl == null) continue;
                    float tw = getCachedUiLabelWidth(key, lbl, tagText);
                    float th = getCachedUiLabelHeight(key, lbl, tagText);
                    float boxHalfW = tw * 0.5f + 8f;
                    float boxHalfH = th * 0.5f + 4f;

                    // Deconflict against division callsigns & C2 Situation Cards; skip cleanly if crowded
                    boolean overlaps = false;
                    for (int pass = 0; pass < 2; pass++) {
                        overlaps = false;
                        for (int c = 0; c < scratchC2CardCount; c++) {
                            if (sx + boxHalfW > SCRATCH_C2_CARD_X0[c] - 3f
                                    && sx - boxHalfW < SCRATCH_C2_CARD_X1[c] + 3f
                                    && sy + boxHalfH > SCRATCH_C2_CARD_Y0[c] - 3f
                                    && sy - boxHalfH < SCRATCH_C2_CARD_Y1[c] + 3f) {
                                overlaps = true;
                                if (pass == 0) {
                                    float pushSign = (SCRATCH_DIV_BAND.fwdY >= 0f) ? -1f : 1f;
                                    sy += pushSign * (boxHalfH * 2f + 8f);
                                }
                                break;
                            }
                        }
                        if (!overlaps) break;
                    }
                    if (overlaps) continue;
                    if (scratchC2CardCount < MAX_C2_CARDS) {
                        SCRATCH_C2_CARD_X0[scratchC2CardCount] = sx - boxHalfW;
                        SCRATCH_C2_CARD_Y0[scratchC2CardCount] = sy - boxHalfH;
                        SCRATCH_C2_CARD_X1[scratchC2CardCount] = sx + boxHalfW;
                        SCRATCH_C2_CARD_Y1[scratchC2CardCount] = sy + boxHalfH;
                        scratchC2CardCount++;
                    }
                    drawScreenPillBadgeLabel(key, tagText, sx, sy, tagCol, fade * 0.90f);
                }
            }

            private static float[] getZoneFieldArray(DivisionModel.OtcTsfcBattleZoneField field, DivisionModel.OtcBattleZoneType type) {
                switch (type) {
                    case CENTER_ANVIL:
                        return field.clashField;
                    case PORT_WING_SECTOR:
                        return field.seamPortField;
                    case STARBOARD_WING_SECTOR:
                        return field.seamStbdField;
                    case VAN_RECON_SCREEN:
                        return field.screenField;
                    case REAR_SANCTUARY:
                        return field.sanctuaryField;
                    default:
                        return null;
                }
            }

            private static void drawMarchingSquaresIsobarScreen(
                    DivisionModel.OtcTsfcBattleZoneField field,
                    float[] arr,
                    float iso,
                    float scale,
                    float offsetX,
                    float offsetY) {
                final int N = DivisionModel.OtcTsfcBattleZoneField.GRID_N;
                GL11.glBegin(GL11.GL_LINES);
                for (int gy = 0; gy < N - 1; gy++) {
                    int r0 = gy * N;
                    int r1 = (gy + 1) * N;
                    float wy0 = field.minY + gy * field.stepY;
                    float wy1 = wy0 + field.stepY;
                    for (int gx = 0; gx < N - 1; gx++) {
                        float v0 = arr[r0 + gx];         // bottom-left
                        float v1 = arr[r0 + gx + 1];     // bottom-right
                        float v2 = arr[r1 + gx + 1];     // top-right
                        float v3 = arr[r1 + gx];         // top-left
                        int mask = 0;
                        if (v0 >= iso) mask |= 1;
                        if (v1 >= iso) mask |= 2;
                        if (v2 >= iso) mask |= 4;
                        if (v3 >= iso) mask |= 8;
                        if (mask == 0 || mask == 15) continue;

                        float wx0 = field.minX + gx * field.stepX;
                        float wx1 = wx0 + field.stepX;

                        // Linear edge intersections: e0=bottom(0-1), e1=right(1-2), e2=top(3-2), e3=left(0-3)
                        float e0x = wx0 + field.stepX * isoFrac(v0, v1, iso), e0y = wy0;
                        float e1x = wx1, e1y = wy0 + field.stepY * isoFrac(v1, v2, iso);
                        float e2x = wx0 + field.stepX * isoFrac(v3, v2, iso), e2y = wy1;
                        float e3x = wx0, e3y = wy0 + field.stepY * isoFrac(v0, v3, iso);

                        switch (mask) {
                            case 1:
                            case 14:
                                emitIsobarSegmentScreen(e3x, e3y, e0x, e0y, scale, offsetX, offsetY);
                                break;
                            case 2:
                            case 13:
                                emitIsobarSegmentScreen(e0x, e0y, e1x, e1y, scale, offsetX, offsetY);
                                break;
                            case 3:
                            case 12:
                                emitIsobarSegmentScreen(e3x, e3y, e1x, e1y, scale, offsetX, offsetY);
                                break;
                            case 4:
                            case 11:
                                emitIsobarSegmentScreen(e1x, e1y, e2x, e2y, scale, offsetX, offsetY);
                                break;
                            case 5:
                                emitIsobarSegmentScreen(e3x, e3y, e2x, e2y, scale, offsetX, offsetY);
                                emitIsobarSegmentScreen(e0x, e0y, e1x, e1y, scale, offsetX, offsetY);
                                break;
                            case 6:
                            case 9:
                                emitIsobarSegmentScreen(e0x, e0y, e2x, e2y, scale, offsetX, offsetY);
                                break;
                            case 7:
                            case 8:
                                emitIsobarSegmentScreen(e3x, e3y, e2x, e2y, scale, offsetX, offsetY);
                                break;
                            case 10:
                                emitIsobarSegmentScreen(e3x, e3y, e0x, e0y, scale, offsetX, offsetY);
                                emitIsobarSegmentScreen(e1x, e1y, e2x, e2y, scale, offsetX, offsetY);
                                break;
                            default:
                                break;
                        }
                    }
                }
                GL11.glEnd();
            }

            private static float isoFrac(float va, float vb, float iso) {
                float d = vb - va;
                if (Math.abs(d) < 1e-5f) return 0.5f;
                float t = (iso - va) / d;
                return Math.max(0f, Math.min(1f, t));
            }

            private static void emitIsobarSegmentScreen(
                    float wxA, float wyA, float wxB, float wyB,
                    float scale, float offsetX, float offsetY) {
                GL11.glVertex2f(wxA * scale + offsetX, wyA * scale + offsetY);
                GL11.glVertex2f(wxB * scale + offsetX, wyB * scale + offsetY);
            }

            private static final int MAX_C2_CARDS = 40;
            private static final float[] SCRATCH_C2_CARD_X0 = new float[MAX_C2_CARDS];
            private static final float[] SCRATCH_C2_CARD_Y0 = new float[MAX_C2_CARDS];
            private static final float[] SCRATCH_C2_CARD_X1 = new float[MAX_C2_CARDS];
            private static final float[] SCRATCH_C2_CARD_Y1 = new float[MAX_C2_CARDS];
            private static int scratchC2CardCount = 0;

            private static void resetC2CardDeconfliction(
                    BattleGroupState group, float scale, float offsetX, float offsetY) {
                scratchC2CardCount = 0;
                if (group == null) return;
                // Reserve screen-space keep-out boxes around each friendly division's callsign + subtitle stack
                // so C2 Situation Cards never cover division names!
                for (int i = 0, n = group.divisions.size(); i < n && scratchC2CardCount < MAX_C2_CARDS; i++) {
                    DivisionState d = group.divisions.get(i);
                    if (d == null || !d.isCombatEffective() || d.centroid == null) continue;
                    float sx = d.centroid.x * scale + offsetX;
                    float sy = d.centroid.y * scale + offsetY;
                    SCRATCH_C2_CARD_X0[scratchC2CardCount] = sx - 86f;
                    SCRATCH_C2_CARD_Y0[scratchC2CardCount] = sy - 26f;
                    SCRATCH_C2_CARD_X1[scratchC2CardCount] = sx + 86f;
                    SCRATCH_C2_CARD_Y1[scratchC2CardCount] = sy + 24f;
                    scratchC2CardCount++;
                }
            }

            public static String classifyForceBalanceLabel(float friendlySupply, float hostileDemand) {
                if (hostileDemand < 6f) {
                    return "UNCONTESTED";
                }
                float ratio = friendlySupply / Math.max(1f, hostileDemand);
                if (ratio >= 1.25f) {
                    return "FIRE SUPERIORITY";
                }
                if (ratio < 0.80f) {
                    return "FIRE INFERIORITY";
                }
                return "FIRE PARITY";
            }

            private static Color resolveForceBalanceColor(String forceStatus, boolean hasExposedFlank) {
                if ("FIRE INFERIORITY".equals(forceStatus) || "THREATENED".equals(forceStatus)) {
                    return ZONE_COL_DEFICIT;
                }
                if (hasExposedFlank) {
                    return ZONE_COL_WEAK_SEAM;
                }
                if ("FIRE SUPERIORITY".equals(forceStatus) || "PROTECTED".equals(forceStatus) || "SCOUTING".equals(forceStatus)) {
                    return ZONE_COL_TEAL;
                }
                if ("RESERVE READY".equals(forceStatus) || "FOCUS STRIKE".equals(forceStatus)) {
                    return ZONE_COL_WEAK_SEAM;
                }
                return ZONE_COL_CYAN;
            }

            /**
             * Spec 01 C2-INV-21: world-space radius of an Action Group bracket, enclosing every member division of the
             * group (centroid distance + footprint), never smaller than the old 420u task ring.
             */
            public static float computeActionGroupBracketRadius(BattleGroupState group, int cellIdx) {
                if (group == null || cellIdx < 0 || cellIdx >= group.wolfpackCellCentroids.length) return 420f;
                Vector2f c = group.wolfpackCellCentroids[cellIdx];
                float rad = 420f;
                for (int i = 0, n = group.divisions.size(); i < n; i++) {
                    DivisionState d = group.divisions.get(i);
                    if (d == null || !d.isCombatEffective() || d.centroid == null || d.wolfpackCellIndex != cellIdx) continue;
                    float r = DivisionUiWidgets.distance(d.centroid, c) + Math.max(150f, d.spreadRadius) + 120f;
                    if (r > rad) rad = r;
                }
                return Math.min(2600f, rad);
            }

            public static String describeWolfpackCellForceStatus(BattleGroupState group, int cellIdx) {
                if (group == null || cellIdx < 0 || cellIdx >= 3) return "UNCONTESTED";
                float sup = group.wolfpackCellTsfSupply[cellIdx];
                float dem = group.wolfpackCellEnemyDemand[cellIdx];
                if (dem < 6f) {
                    return group.mainBodyContactDeveloped ? "MANEUVERING" : "APPROACHING";
                }
                return classifyForceBalanceLabel(sup, dem);
            }

            public static String describeWolfpackCellOtcAction(BattleGroupState group, int cellIdx, float now) {
                if (group == null || cellIdx < 0 || cellIdx >= 3) return "Divisions maneuvering";
                boolean isLure = group.wolfpackCellLure[cellIdx];
                boolean anyOtherLure = false;
                for (int c = 0; c < group.wolfpackCellCount; c++) {
                    if (c != cellIdx && group.wolfpackCellLure[c]) {
                        anyOtherLure = true;
                        break;
                    }
                }
                boolean reinforcingThisCell = false;
                boolean ventingInCell = false;
                for (int i = 0, n = group.divisions.size(); i < n; i++) {
                    DivisionState d = group.divisions.get(i);
                    if (d == null || !d.isCombatEffective()) continue;
                    if (d.otcOrder != null && d.otcOrder.isActive(now)
                            && d.otcOrder.type == DivisionModel.OtcOrderType.REINFORCE
                            && d.otcOrder.targetFriendly != null
                            && d.otcOrder.targetFriendly.wolfpackCellIndex == cellIdx) {
                        reinforcingThisCell = true;
                    }
                    if (d.wolfpackCellIndex == cellIdx
                            && d.currentIntent == DivisionModel.DivisionIntentType.HAUL_OUT_TO_VENT) {
                        ventingInCell = true;
                    }
                }
                if (reinforcingThisCell) {
                    return "OTC reinforcing pressured group";
                }
                String forceStatus = describeWolfpackCellForceStatus(group, cellIdx);
                if ("FIRE INFERIORITY".equals(forceStatus) && hasAvailableReinforcementReserve(group, null, now)) {
                    return isLure ? "Kiting enemy - OTC ready to reinforce" : "OTC intends to reinforce";
                }
                boolean autonomousStyle = group.authority == PermanentDivisionManager.OtcAuthority.COMMAND_BY_NEGATION
                        || group.authority == PermanentDivisionManager.OtcAuthority.FIRE_DISTRIBUTION_ONLY;
                if (isLure) {
                    return autonomousStyle
                            ? "Giving ground to draw enemy line in"
                            : "OTC kiting enemy to draw fire";
                }
                if (anyOtherLure) {
                    return autonomousStyle
                            ? "Striking enemy's exposed flank"
                            : "OTC striking enemy's exposed flank";
                }
                if (ventingInCell) {
                    return "Rotating high-flux ships to vent";
                }
                if (group.wolfpackCellEnemyDemand[cellIdx] < 6f) {
                    return autonomousStyle
                            ? "Closing on crossfire bearing"
                            : "OTC converging on crossfire bearing";
                }
                return autonomousStyle
                        ? "Skirmishing on crossfire bearing"
                        : "OTC coordinating crossfire attack";
            }

            private static boolean hasAvailableReinforcementReserve(
                    BattleGroupState group, DivisionModel.OtcBattleZoneType targetZone, float now) {
                if (group == null || !group.authority.allowsRetasking()
                        || !group.isPlayEnabled(PermanentDivisionManager.OtcPlay.RESERVE_AND_GENERAL_CHASE)) {
                    return false;
                }
                if (group.reserveDivision != null && !group.reserveCommitted && group.reserveDivision.isCombatEffective()) {
                    return true;
                }
                for (int i = 0, n = group.divisions.size(); i < n; i++) {
                    DivisionState d = group.divisions.get(i);
                    if (d == null || !d.isAbleCombatEffective() || d.isUnderAnyPlayerCommandOrder()) continue;
                    if (d.archetype != null && (d.archetype.isCarrierArchetype() || d.archetype == DivisionArchetype.SERVICE_GROUP)) {
                        continue;
                    }
                    if (targetZone != null && (d.observedBattleZone == targetZone || d.assignedBattleZone == targetZone)) {
                        continue;
                    }
                    if (d.effectiveEngagementLevel < 0.16f && d.avgFluxLevel < 0.45f) {
                        return true;
                    }
                }
                return false;
            }

            public static String describeBattleZoneForceStatus(
                    DivisionModel.OtcBattleZone z, BattleGroupState group) {
                if (z == null || group == null) return "UNCONTESTED";
                float sup = z.getEffectiveHorizonFriendlySupply();
                float dem = z.hostileTsfDemand;
                float spottedDem = group.mainBodyContactDeveloped
                        ? Math.max(z.spottedHostileTsfDemand, dem)
                        : z.spottedHostileTsfDemand;
                switch (z.type) {
                    case STRIKE_KILL_BOX:
                        return "FOCUS STRIKE";
                    case REAR_SANCTUARY:
                        if (spottedDem >= 8f) {
                            return classifyForceBalanceLabel(sup, spottedDem);
                        }
                        if (group.reserveDivision != null && !group.reserveCommitted && group.reserveDivision.isCombatEffective()) {
                            return "RESERVE READY";
                        }
                        return "PROTECTED";
                    case VAN_RECON_SCREEN:
                        if (!group.mainBodyContactDeveloped) {
                            if (z.scoutDirectVisionContact && spottedDem >= 3f) {
                                return "CONTACT SPOTTED";
                            }
                            if (spottedDem >= 5f) {
                                return "REMOTE CONTACT";
                            }
                            return "SCOUTING";
                        }
                        return spottedDem >= 6f ? classifyForceBalanceLabel(sup, spottedDem) : "SCREENING";
                    default:
                        if (!group.mainBodyContactDeveloped && spottedDem < 10f) {
                            return "APPROACHING";
                        }
                        return classifyForceBalanceLabel(sup, spottedDem >= 4f ? spottedDem : dem);
                }
            }

            /**
             * Evaluates two-horizon force balance for an active 1..K Contested Engagement Zone:
             *  - Immediate Fire Balance (TTA <= 3.5s) weighted with 15-second closing reinforcements so friendly cruisers
             *    40 seconds away NEVER create false "FIRE SUPERIORITY" over an outgunned vanguard!
             */
            public static String describeEngagementZoneForceStatus(DivisionModel.OtcEngagementZone ez) {
                if (ez == null || !ez.active) return "UNCONTESTED";
                if (ez.engagedFriendlyTsfNow < 1.5f
                        && (ez.inboundFriendlyTsf15s >= 2.5f || ez.mainBodyArrivalEtaSec > 0f)) {
                    return "CLOSING";
                }
                if (ez.engagedFriendlyTsfNow < 2.0f && ez.inboundFriendlyTsf15s >= 4.0f) {
                    return "CLOSING";
                }
                // Weight immediate guns bearing now (65%) + 15s inbound horizon (35%), and never mask severe immediate
                // vanguard overmatch (< 0.65x right now) as parity/superiority!
                float immSup = ez.engagedFriendlyTsfNow;
                float immDem = Math.max(4f, ez.engagedHostileTsfNow);
                if (immSup / immDem < 0.65f && ez.inboundFriendlyTsf15s < immDem * 0.55f) {
                    return "FIRE INFERIORITY";
                }
                float effSup = ez.engagedFriendlyTsfNow + ez.inboundFriendlyTsf15s * 0.75f;
                float effDem = Math.max(4f, ez.engagedHostileTsfNow + ez.inboundHostileTsf15s * 0.75f);
                return classifyForceBalanceLabel(effSup, effDem);
            }

            /**
             * Plain Subject-Verb-Object military situation report for a 1..K Contested Engagement Zone.
             */
            public static String describeEngagementZoneOtcAction(
                    DivisionModel.OtcEngagementZone ez, int ezIdx, BattleGroupState group, float now) {
                if (ez == null || group == null) return "";
                String status = describeEngagementZoneForceStatus(ez);
                boolean autonomousStyle = group.authority == PermanentDivisionManager.OtcAuthority.COMMAND_BY_NEGATION
                        || group.authority == PermanentDivisionManager.OtcAuthority.FIRE_DISTRIBUTION_ONLY;

                DivisionState reinforcingDiv = null;
                boolean tradingSpaceHere = false;
                boolean flankingHere = false;
                boolean vetoHere = false;
                boolean ourRefusedScreenHere = false;
                boolean ourObliqueMainAttackHere = false;
                for (int i = 0, n = group.divisions.size(); i < n; i++) {
                    DivisionState d = group.divisions.get(i);
                    if (d == null || !d.isCombatEffective()) continue;
                    boolean inEz = (d.activeEngagementZoneIndex == ezIdx);
                    if (d.otcOrder != null && d.otcOrder.isActive(now)) {
                        if (d.otcOrder.type == DivisionModel.OtcOrderType.REINFORCE && d.otcOrder.targetFriendly != null) {
                            if (d.otcOrder.targetFriendly.activeEngagementZoneIndex == ezIdx) {
                                reinforcingDiv = d;
                            }
                        }
                        if (inEz && d.otcOrder.type == DivisionModel.OtcOrderType.TACTICAL_RETREAT) {
                            tradingSpaceHere = true;
                        }
                        if (inEz && d.otcOrder.type == DivisionModel.OtcOrderType.FLANK) {
                            flankingHere = true;
                        }
                    }
                    if (inEz) {
                        if (d.currentIntent == DivisionModel.DivisionIntentType.TRADE_SPACE_FOR_TIME
                                || d.currentIntent == DivisionModel.DivisionIntentType.FEIGNED_RETREAT) {
                            tradingSpaceHere = true;
                        }
                        if (d.activeNegationVetoTag != null) vetoHere = true;
                        if (d.isRefusedWingScreen) ourRefusedScreenHere = true;
                        if (d.isCrushedWingStrike) ourObliqueMainAttackHere = true;
                    }
                }

                if (vetoHere) {
                    return "Fleet Command pulling our exposed division back from crossfire";
                }
                if (reinforcingDiv != null) {
                    return "Fleet Command sending " + reinforcingDiv.displayName + " to reinforce";
                }
                if (ez.vanguardOutgunnedTrap) {
                    if (ez.inboundMainBodyDivision != null && ez.mainBodyArrivalEtaSec > 3f) {
                        return String.format(Locale.ROOT,
                                "Our vanguard outgunned; falling back toward %s (~%.0fs away)",
                                ez.inboundMainBodyDivision.displayName, ez.mainBodyArrivalEtaSec);
                    }
                    return "Our vanguard outgunned; giving ground to buy time";
                }
                if ("FIRE INFERIORITY".equals(status)) {
                    if (ez.inboundFriendlyTsf15s >= ez.engagedHostileTsfNow * 0.35f
                            && ez.inboundMainBodyDivision != null && ez.mainBodyArrivalEtaSec > 3f) {
                        return String.format(Locale.ROOT,
                                "Our forces outgunned now; %s arriving in ~%.0fs",
                                ez.inboundMainBodyDivision.displayName, ez.mainBodyArrivalEtaSec);
                    }
                    if (hasAvailableReinforcementReserve(group, null, now)) {
                        return "Our forces outgunned; Fleet Command preparing reinforcements";
                    }
                    if (ourRefusedScreenHere) {
                        return "Our refused wing screening superior enemy at max gun range";
                    }
                    if (tradingSpaceHere) {
                        return autonomousStyle
                                ? "Our outnumbered divisions kiting enemy to buy time"
                                : "Fleet Command ordering our divisions to give ground";
                    }
                    return (group.authority == PermanentDivisionManager.OtcAuthority.FIRE_DISTRIBUTION_ONLY)
                            ? "Our divisions outnumbered; focusing fire on lead enemy"
                            : "Our divisions outgunned; holding enemy at standoff range";
                }
                if ("CLOSING".equals(status)) {
                    if (ez.inboundFriendlyTsf15s < 2.5f
                            && ez.inboundMainBodyDivision != null
                            && ez.mainBodyArrivalEtaSec > 3f) {
                        return String.format(Locale.ROOT,
                                "%s closing onto enemy contact (~%.0fs)",
                                ez.inboundMainBodyDivision.displayName, ez.mainBodyArrivalEtaSec);
                    }
                    return autonomousStyle
                            ? "Our divisions closing into weapon range of enemy contact"
                            : "Fleet Command closing our divisions onto enemy contact";
                }
                if (ourRefusedScreenHere) {
                    return "Fleet Command holding our wing back at gun range to screen";
                }
                if (ourObliqueMainAttackHere) {
                    return "Fleet Command massing our main attack against enemy wing";
                }
                if (ez.exposedEnemyFlankSide != 0 && ez.exposedFlankScore >= 18f) {
                    String eSide = (ez.exposedEnemyFlankSide < 0) ? "port" : "starboard";
                    if (flankingHere) {
                        return autonomousStyle
                                ? ("Our divisions enveloping enemy's exposed " + eSide + " flank")
                                : ("Fleet Command enveloping enemy's exposed " + eSide + " flank");
                    }
                    return "Enemy's " + eSide + " flank exposed to envelopment";
                }
                if (flankingHere) {
                    return autonomousStyle
                            ? "Our divisions working around enemy flank"
                            : "Fleet Command enveloping enemy flank";
                }
                if (group.currentPhase == DivisionModel.BattlePhase.GENERAL_CHASE) {
                    return "Fleet Command pressing general chase against broken enemy";
                }
                if (tradingSpaceHere) {
                    return "Our divisions giving ground while keeping guns bearing";
                }
                if (group.authority == PermanentDivisionManager.OtcAuthority.FIRE_DISTRIBUTION_ONLY) {
                    return "Fleet Command coordinating focus fire across our divisions";
                }
                if (group.authority == PermanentDivisionManager.OtcAuthority.COMMAND_BY_NEGATION) {
                    return "FORTUNE".equals(status) || "FIRE SUPERIORITY".equals(status)
                            ? "Our divisions pressing fire superiority on own initiative"
                            : "Our divisions trading fire on own initiative";
                }
                return "FIRE SUPERIORITY".equals(status)
                        ? "Fleet Command pressing our fire superiority to break enemy"
                        : "Fleet Command fixing enemy line in mutual gun duel";
            }

            public static String describeBattleZoneOtcAction(
                    DivisionModel.OtcBattleZone z, BattleGroupState group, float now) {
                if (z == null || group == null) return "";
                float sup = z.getEffectiveHorizonFriendlySupply();
                float dem = z.hostileTsfDemand;
                float spottedDem = group.mainBodyContactDeveloped
                        ? Math.max(z.spottedHostileTsfDemand, dem)
                        : z.spottedHostileTsfDemand;
                String balance = classifyForceBalanceLabel(sup, spottedDem >= 4f ? spottedDem : dem);

                if (z.type == DivisionModel.OtcBattleZoneType.STRIKE_KILL_BOX) {
                    if (group.strikePlan != null && group.strikePlan.target != null) {
                        int nPart = group.strikePlan.participants.size();
                        String divWord = (nPart == 1) ? "division" : "divisions";
                        if (!group.strikePlan.committed && group.strikePlan.strikeTime > now + 0.5f) {
                            return String.format(Locale.ROOT, "Fleet Command marshaling %d %s (strike in %.0fs)",
                                    nPart, divWord, Math.max(1f, group.strikePlan.strikeTime - now));
                        }
                        return String.format(Locale.ROOT, "Our %d %s executing synchronized strike on %s",
                                nPart, divWord, group.strikePlan.target.displayName);
                    }
                    return "Fleet Command springing multi-division ambush";
                }

                if (z.type == DivisionModel.OtcBattleZoneType.REAR_SANCTUARY) {
                    if (spottedDem >= 8f) {
                        return "Enemy threatening our rear; Fleet Command intercepting";
                    }
                    int venting = 0;
                    int carriers = 0;
                    for (int i = 0, n = group.divisions.size(); i < n; i++) {
                        DivisionState d = group.divisions.get(i);
                        if (d == null || !d.isCombatEffective()) continue;
                        if (d.currentIntent == DivisionModel.DivisionIntentType.HAUL_OUT_TO_VENT
                                || d.currentIntent == DivisionModel.DivisionIntentType.BREAK_OFF_AND_RETIRE) {
                            venting++;
                        } else if (d.archetype != null && d.archetype.isCarrierArchetype()) {
                            carriers++;
                        }
                    }
                    if (venting > 0) {
                        return "Our high-flux divisions venting behind the battle line";
                    }
                    if (group.reserveDivision != null && !group.reserveCommitted && group.reserveDivision.isCombatEffective()) {
                        return "Fleet Command holding " + group.reserveDivision.displayName + " in reserve";
                    }
                    if (carriers > 0) {
                        return "Our carriers operating safely behind the battle line";
                    }
                    return "Rear area clear for our divisions to fall back and vent";
                }

                if (z.type == DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN) {
                    if (!group.mainBodyContactDeveloped) {
                        int scoutCount = z.reconNodeCount;
                        boolean hasCarrierArmedRecon = z.hasCarrierReconSupport;
                        if (scoutCount <= 0 && !hasCarrierArmedRecon) {
                            for (int i = 0, n = group.divisions.size(); i < n; i++) {
                                DivisionState d = group.divisions.get(i);
                                if (d == null || !d.isCombatEffective()) continue;
                                PermanentDivisionManager.DivisionMissionType m = DivisionCommanderAI.resolveActiveMission(d, now);
                                if (d.archetype != null && d.archetype.isCarrierArchetype()) {
                                    if (m == PermanentDivisionManager.DivisionMissionType.ARMED_RECONNAISSANCE
                                            || DivisionCommanderAI.resolveActiveStrikeCraftMission(d, now)
                                                    == PermanentDivisionManager.StrikeCraftMissionType.ARMED_RECONNAISSANCE) {
                                        hasCarrierArmedRecon = true;
                                    }
                                    continue;
                                }
                                if (m == PermanentDivisionManager.DivisionMissionType.SCOUTING) {
                                    scoutCount++;
                                }
                            }
                        }
                        if (z.scoutDirectVisionContact && spottedDem >= 3f) {
                            if (scoutCount >= 2) {
                                return scoutCount + " scouting divisions holding enemy contact";
                            }
                            return scoutCount == 1 ? "Forward scout holding contact" : "Our vanguard holding enemy contact";
                        }
                        if (spottedDem >= 5f) {
                            return "Contact spotted downrange (outside scout vision)";
                        }
                        if (scoutCount >= 2) {
                            return hasCarrierArmedRecon
                                    ? (scoutCount + " scouting divisions + strike craft sweeping ahead")
                                    : (scoutCount + " scouting divisions sweeping ahead");
                        }
                        if (scoutCount == 1) {
                            return hasCarrierArmedRecon
                                    ? "Forward scout + strike craft reconnoitering ahead"
                                    : "Forward scouts reconnoitering ahead";
                        }
                        if (hasCarrierArmedRecon) {
                            return "Strike craft reconnoitering ahead";
                        }
                        return "Our vanguard screening ahead of main body";
                    }
                    return z.reconNodeCount >= 2
                            ? (z.reconNodeCount + " screen divisions intercepting fast enemy threats")
                            : "Our screen intercepting fast enemy threats";
                }

                // Frontline sectors: CENTER_ANVIL, PORT_WING_SECTOR, STARBOARD_WING_SECTOR
                boolean inboundReinforce = false;
                boolean tradingSpace = false;
                boolean flankingOrderHere = false;
                boolean vetoHere = false;
                for (int i = 0, n = group.divisions.size(); i < n; i++) {
                    DivisionState d = group.divisions.get(i);
                    if (d == null || !d.isCombatEffective()) continue;
                    boolean inThisZone = (d.observedBattleZone == z.type || d.assignedBattleZone == z.type);
                    if (d.otcOrder != null && d.otcOrder.isActive(now)) {
                        if (d.otcOrder.type == DivisionModel.OtcOrderType.REINFORCE && d.otcOrder.targetFriendly != null) {
                            DivisionState td = d.otcOrder.targetFriendly;
                            if (td.observedBattleZone == z.type || td.assignedBattleZone == z.type) {
                                inboundReinforce = true;
                            }
                        }
                        if (inThisZone && d.otcOrder.type == DivisionModel.OtcOrderType.TACTICAL_RETREAT) {
                            tradingSpace = true;
                        }
                        if (d.otcOrder.type == DivisionModel.OtcOrderType.FLANK) {
                            if ((z.type == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR && d.otcOrder.flankSide > 0f)
                                    || (z.type == DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR && d.otcOrder.flankSide < 0f)
                                    || inThisZone) {
                                flankingOrderHere = true;
                            }
                        }
                    }
                    if (inThisZone) {
                        if (d.currentIntent == DivisionModel.DivisionIntentType.TRADE_SPACE_FOR_TIME
                                || d.currentIntent == DivisionModel.DivisionIntentType.FEIGNED_RETREAT) {
                            tradingSpace = true;
                        }
                        if (d.activeNegationVetoTag != null) {
                            vetoHere = true;
                        }
                    }
                }

                if (inboundReinforce) {
                    return "OTC reinforcing sector";
                }
                if (vetoHere) {
                    return "Fleet Command pulling our exposed division back";
                }
                if (group.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CRUSHED_WING_OBLIQUE
                        && group.crushedWingSide != 0) {
                    boolean isCrushedSide = (z.type == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR && group.crushedWingSide < 0)
                            || (z.type == DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR && group.crushedWingSide > 0);
                    boolean isRefusedSide = (z.type == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR && group.crushedWingSide > 0)
                            || (z.type == DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR && group.crushedWingSide < 0);
                    String wingWord = (z.type == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR) ? "port" : "starboard";
                    if (isCrushedSide && !"FIRE INFERIORITY".equals(balance)) {
                        return "Fleet Command massing our " + wingWord + " wing attack";
                    }
                    if (isRefusedSide) {
                        return "FIRE INFERIORITY".equals(balance)
                                ? ("Our refused " + wingWord + " wing holding superior enemy at gun range")
                                : ("Fleet Command holding our " + wingWord + " wing back at gun range");
                    }
                }
                if ("FIRE INFERIORITY".equals(balance) && spottedDem >= 10f) {
                    if (z.timeHorizonEvaluated && z.earliestReinforceEtaSec > 3.5f && z.earliestReinforceEtaSec <= 35f) {
                        return String.format(Locale.ROOT,
                                "Our forces outgunned now; main body arriving in ~%.0fs",
                                z.earliestReinforceEtaSec);
                    }
                    if (hasAvailableReinforcementReserve(group, z.type, now)) {
                        return "OTC intends to reinforce";
                    }
                    if (tradingSpace) {
                        return "Our divisions giving ground to buy time";
                    }
                    return (group.authority == PermanentDivisionManager.OtcAuthority.FIRE_DISTRIBUTION_ONLY)
                            ? "Our divisions outnumbered; focusing fire on lead threat"
                            : "Our divisions outgunned; holding enemy at standoff range";
                }
                if (!group.mainBodyContactDeveloped && spottedDem < 10f) {
                    return (z.type == DivisionModel.OtcBattleZoneType.CENTER_ANVIL)
                            ? "Fleet Command advancing our main battle line"
                            : "Fleet Command advancing our wing echelon";
                }
                if (z.type == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR
                        || z.type == DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR) {
                    String sideWord = (z.type == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR) ? "port" : "starboard";
                    if (z.seamOpportunityScore > 18f) {
                        return flankingOrderHere
                                ? ("Fleet Command enveloping enemy's exposed " + sideWord + " flank")
                                : ("Enemy's " + sideWord + " flank exposed to attack");
                    }
                    if (flankingOrderHere) {
                        return "Fleet Command enveloping enemy " + sideWord + " flank";
                    }
                    return (group.authority == PermanentDivisionManager.OtcAuthority.COMMAND_BY_NEGATION)
                            ? "Our divisions contesting flank on own initiative"
                            : "Fleet Command contesting flank sector";
                }
                if (group.currentPhase == DivisionModel.BattlePhase.GENERAL_CHASE) {
                    return "Fleet Command pressing general chase against broken enemy";
                }
                if (tradingSpace) {
                    return "Our divisions giving ground while keeping guns bearing";
                }
                if (group.authority == PermanentDivisionManager.OtcAuthority.FIRE_DISTRIBUTION_ONLY) {
                    return "Fleet Command coordinating focus fire across our divisions";
                }
                if (group.authority == PermanentDivisionManager.OtcAuthority.COMMAND_BY_NEGATION) {
                    return "Our divisions fighting on own initiative";
                }
                return "FIRE SUPERIORITY".equals(balance)
                        ? "Fleet Command pressing our fire superiority to break enemy"
                        : "Fleet Command fixing enemy battle line";
            }

            private static void renderBattleGroupOtcZonesLabels(
                    BattleGroupState group,
                    boolean isAllied,
                    float scale,
                    float offsetX,
                    float offsetY,
                    float fade,
                    float now) {
                if (group == null || group.battleZones == null) return;
                float ax = group.battleZoneAxisInitialized ? group.battleZoneAxisX
                        : (group.echelonFrameInitialized ? group.echelonAxisX : 0f);
                float ay = group.battleZoneAxisInitialized ? group.battleZoneAxisY
                        : (group.echelonFrameInitialized ? group.echelonAxisY : (group.side == 0 ? 1f : -1f));
                float px = ay;
                float py = -ax;
                String pfx = isAllied ? "ally_bz_" : "plr_bz_";
                String sideTag = isAllied ? "ALLY " : "";

                // Spec 01 C2-INV-21: Action Groups render 1-line pill badges on the Echelons layer only, so the
                // Battle Zones layer always renders CENTER LINE / PORT FLANK / STBD FLANK force-balance Situation Cards.
                // Only suppress CENTER LINE when Carrier-Guided Breakwater is actively rendering its SCREEN ARC card at
                // the same spot (both layers ON).
                boolean breakwaterCardActive = echelonsOverlayVisible
                        && group.activeOperationalGeometry == DivisionModel.OtcOperationalGeometry.CARRIER_GUIDED_BREAKWATER
                        && group.carrierBreakwaterRadius > 100f;
                boolean hasLiveEngagementZones = group.activeEngagementZoneCount > 0;

                // 1. Spec 01 C2-INV-22: Render 1..K Data-Driven Contested Engagement Zone Situation Cards
                if (hasLiveEngagementZones) {
                    for (int ei = 0; ei < group.activeEngagementZoneCount; ei++) {
                        DivisionModel.OtcEngagementZone ez = group.engagementZones[ei];
                        if (ez == null || !ez.active) continue;
                        if (breakwaterCardActive && group.activeEngagementZoneCount == 1 && "CENTER LINE".equals(ez.zoneTitle)) {
                            continue;
                        }
                        String forceStatus = describeEngagementZoneForceStatus(ez);
                        String actionLine = describeEngagementZoneOtcAction(ez, ei, group, now);
                        boolean hasExposedFlank = ez.exposedFlankScore >= 18f && !"FIRE INFERIORITY".equals(forceStatus);
                        Color hdrCol = resolveForceBalanceColor(forceStatus, hasExposedFlank);
                        Color subCol = "FIRE INFERIORITY".equals(forceStatus) ? CARD_COL_ALERT_SUBTEXT : CARD_COL_SUBTEXT;

                        float offR = Math.min(400f, Math.max(190f, ez.radius * 0.42f));
                        float dirSign = "REAR SECTOR".equals(ez.zoneTitle) ? -1f : 1f;
                        float latPush = (ez.frameU < -320f) ? -140f : (ez.frameU > 320f ? 140f : 0f);
                        float wx = ez.center.x + ax * offR * dirSign + px * latPush;
                        float wy = ez.center.y + ay * offR * dirSign + py * latPush;

                        drawC2SituationCard(
                                pfx + "ez_" + ez.persistentId,
                                sideTag + ez.zoneTitle + " - " + forceStatus,
                                actionLine,
                                wx * scale + offsetX, wy * scale + offsetY,
                                ez.center.x * scale + offsetX, ez.center.y * scale + offsetY,
                                hdrCol, subCol, fade * 0.96f);
                    }
                }

                // 2. Render utility Battle Zone cards (KILLZONE, REAR LEE, pre-contact RECON SCREEN, and pre-contact march sectors
                //    only when no contested Engagement Zones have formed yet)
                for (int zi = 0; zi < group.battleZones.length; zi++) {
                    DivisionModel.OtcBattleZone z = group.battleZones[zi];
                    if (z == null || !z.active) continue;

                    if (hasLiveEngagementZones
                            && (z.type == DivisionModel.OtcBattleZoneType.CENTER_ANVIL
                                    || z.type == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR
                                    || z.type == DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR)) {
                        continue;
                    }
                    if (!hasLiveEngagementZones && !group.mainBodyContactDeveloped
                            && (z.type == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR
                                    || z.type == DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR)) {
                        // In pure Fog of War before any enemy is spotted, wing posture belongs to the Echelon frame —
                        // do not draw uncontested wing "Battle Zone" cards in empty space!
                        continue;
                    }
                    if (!hasLiveEngagementZones && !group.mainBodyContactDeveloped
                            && z.type == DivisionModel.OtcBattleZoneType.CENTER_ANVIL
                            && !z.isMainBodyPresent) {
                        // In pure-scout wolfpacks with no heavy main body behind the screen, do not synthesize a ghost CENTER LINE card!
                        continue;
                    }
                    if (z.type == DivisionModel.OtcBattleZoneType.REAR_SANCTUARY && !z.hasRearLeeAssets) {
                        continue;
                    }
                    if (breakwaterCardActive && z.type == DivisionModel.OtcBattleZoneType.CENTER_ANVIL) {
                        continue;
                    }
                    // Once main-body battle is joined or an Engagement Zone already covers the contact, hide redundant FORWARD SCREEN
                    if (z.type == DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN
                            && ((group.mainBodyContactDeveloped && z.hostileTsfDemand < 8f) || hasLiveEngagementZones)) {
                        continue;
                    }

                    boolean useSmoothCenter = z.type == DivisionModel.OtcBattleZoneType.STRIKE_KILL_BOX
                            || z.type == DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN
                            || z.type == DivisionModel.OtcBattleZoneType.REAR_SANCTUARY
                            || (!group.mainBodyContactDeveloped && z.type == DivisionModel.OtcBattleZoneType.CENTER_ANVIL);
                    float anchorWx = useSmoothCenter ? z.center.x : z.peakPoint.x;
                    float anchorWy = useSmoothCenter ? z.center.y : z.peakPoint.y;

                    float wx, wy;
                    if (z.type == DivisionModel.OtcBattleZoneType.STRIKE_KILL_BOX && z.focalRadius > 80f) {
                        wx = z.center.x + ax * (z.focalRadius * 0.92f);
                        wy = z.center.y + ay * (z.focalRadius * 0.92f);
                    } else if (z.type == DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN) {
                        // Float cleanly ahead of the unified Recon Blanket frontier center
                        float offR = Math.min(540f, Math.max(260f, z.effectiveRadius * 0.28f));
                        wx = anchorWx + ax * offR;
                        wy = anchorWy + ay * offR;
                    } else {
                        float offR = Math.min(380f, Math.max(190f, z.effectiveRadius * 0.40f));
                        float dirSign = (z.type == DivisionModel.OtcBattleZoneType.REAR_SANCTUARY) ? -1f : 1f;
                        float latPush = (z.type == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR) ? -140f
                                : (z.type == DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR ? 140f : 0f);
                        wx = anchorWx + ax * offR * dirSign + px * latPush;
                        wy = anchorWy + ay * offR * dirSign + py * latPush;
                    }

                    String zoneName = z.type.warroomLabel;
                    if (z.type == DivisionModel.OtcBattleZoneType.VAN_RECON_SCREEN && !group.mainBodyContactDeveloped) {
                        zoneName = "RECON SCREEN";
                    }
                    String forceStatus = describeBattleZoneForceStatus(z, group);
                    String actionLine = describeBattleZoneOtcAction(z, group, now);
                    boolean hasExposedFlank = (z.type == DivisionModel.OtcBattleZoneType.PORT_WING_SECTOR
                            || z.type == DivisionModel.OtcBattleZoneType.STARBOARD_WING_SECTOR)
                            && z.seamOpportunityScore > 18f
                            && !"FIRE INFERIORITY".equals(forceStatus);
                    Color hdrCol = resolveForceBalanceColor(forceStatus, hasExposedFlank);
                    Color subCol = "FIRE INFERIORITY".equals(forceStatus) ? CARD_COL_ALERT_SUBTEXT : CARD_COL_SUBTEXT;

                    float sx = wx * scale + offsetX;
                    float sy = wy * scale + offsetY;
                    float anchorSx = anchorWx * scale + offsetX;
                    float anchorSy = anchorWy * scale + offsetY;
                    drawC2SituationCard(
                            pfx + zi,
                            sideTag + zoneName + " - " + forceStatus,
                            actionLine,
                            sx, sy, anchorSx, anchorSy,
                            hdrCol, subCol, fade * 0.96f);
                }
            }

            /**
             * Renders a high-contrast, 93%-opaque 2-line Tactical C2 Situation Card with a 3.5px colored status accent
             * bar on the left, drop shadow, screen-space AABB de-overlap against other C2 cards and division callsigns,
             * and a crisp leader stem back to its world focal reticle.
             */
            private static void drawC2SituationCard(
                    String key,
                    String headerText,
                    String subText,
                    float desiredSx,
                    float desiredSy,
                    float anchorSx,
                    float anchorSy,
                    Color accentColor,
                    Color subTextColor,
                    float alpha) {
                LabelAPI hdrLbl = getCachedLabel(key + "_h", headerText, Fonts.ORBITRON_12, accentColor);
                if (hdrLbl == null) return;
                float hw = getCachedUiLabelWidth(key + "_h", hdrLbl, headerText);
                float hh = getCachedUiLabelHeight(key + "_h", hdrLbl, headerText);

                boolean hasSub = subText != null && !subText.isEmpty();
                LabelAPI subLbl = hasSub ? getCachedLabel(key + "_s", subText, Fonts.GROUP_NUM_FONT, subTextColor) : null;
                float sw = (subLbl != null) ? getCachedUiLabelWidth(key + "_s", subLbl, subText) : 0f;
                float sh = (subLbl != null) ? getCachedUiLabelHeight(key + "_s", subLbl, subText) : 0f;

                float padLeft = 11f;
                float padRight = 9f;
                float padV = 5f;
                float lineGap = (subLbl != null) ? 2f : 0f;
                float contentW = Math.max(hw, sw);
                float cardW = Math.round(contentW + padLeft + padRight);
                float cardH = Math.round(hh + (subLbl != null ? (sh + lineGap) : 0f) + padV * 2f);

                float cx = desiredSx;
                float cy = desiredSy;
                for (int pass = 0; pass < 4; pass++) {
                    for (int i = 0; i < scratchC2CardCount; i++) {
                        float ox0 = SCRATCH_C2_CARD_X0[i] - 5f;
                        float oy0 = SCRATCH_C2_CARD_Y0[i] - 4f;
                        float ox1 = SCRATCH_C2_CARD_X1[i] + 5f;
                        float oy1 = SCRATCH_C2_CARD_Y1[i] + 4f;
                        float x0 = cx - cardW * 0.5f;
                        float y0 = cy - cardH * 0.5f;
                        float x1 = cx + cardW * 0.5f;
                        float y1 = cy + cardH * 0.5f;
                        if (x1 > ox0 && x0 < ox1 && y1 > oy0 && y0 < oy1) {
                            float oMidY = 0.5f * (oy0 + oy1);
                            float pushY = (cy >= oMidY) ? (oy1 - y0 + 2f) : -(y1 - oy0 + 2f);
                            cy += pushY;
                        }
                    }
                }
                if (Global.getSettings() != null) {
                    float scrW = Global.getSettings().getScreenWidth();
                    float scrH = Global.getSettings().getScreenHeight();
                    if (scrW > 300f && scrH > 300f) {
                        cx = Math.max(cardW * 0.5f + 12f, Math.min(scrW - cardW * 0.5f - 58f, cx));
                        cy = Math.max(cardH * 0.5f + 14f, Math.min(scrH - cardH * 0.5f - 82f, cy));
                    }
                }
                float x0 = Math.round(cx - cardW * 0.5f);
                float y0 = Math.round(cy - cardH * 0.5f);
                float x1 = x0 + cardW;
                float y1 = y0 + cardH;

                if (scratchC2CardCount < MAX_C2_CARDS) {
                    SCRATCH_C2_CARD_X0[scratchC2CardCount] = x0;
                    SCRATCH_C2_CARD_Y0[scratchC2CardCount] = y0;
                    SCRATCH_C2_CARD_X1[scratchC2CardCount] = x1;
                    SCRATCH_C2_CARD_Y1[scratchC2CardCount] = y1;
                    scratchC2CardCount++;
                }

                float ar = accentColor.getRed() / 255f;
                float ag = accentColor.getGreen() / 255f;
                float ab = accentColor.getBlue() / 255f;

                GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
                GL11.glDisable(GL11.GL_TEXTURE_2D);
                GL11.glEnable(GL11.GL_BLEND);
                GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);

                // Anchor leader stem + focal diamond when card sits outside its anchor point
                float nearX = Math.max(x0, Math.min(x1, anchorSx));
                float nearY = Math.max(y0, Math.min(y1, anchorSy));
                float ldx = anchorSx - nearX;
                float ldy = anchorSy - nearY;
                float lDist = (float) Math.sqrt(ldx * ldx + ldy * ldy);
                if (lDist > 8f && lDist < 280f) {
                    GL11.glLineWidth(1.25f);
                    GL11.glColor4f(ar, ag, ab, 0.52f * alpha);
                    GL11.glBegin(GL11.GL_LINES);
                    GL11.glVertex2f(nearX, nearY);
                    GL11.glVertex2f(anchorSx, anchorSy);
                    GL11.glEnd();
                    float pr = 3.2f;
                    GL11.glColor4f(ar, ag, ab, 0.82f * alpha);
                    GL11.glBegin(GL11.GL_QUADS);
                    GL11.glVertex2f(anchorSx, anchorSy + pr);
                    GL11.glVertex2f(anchorSx + pr, anchorSy);
                    GL11.glVertex2f(anchorSx, anchorSy - pr);
                    GL11.glVertex2f(anchorSx - pr, anchorSy);
                    GL11.glEnd();
                }

                // Drop shadow for crisp separation over bright map elements
                GL11.glColor4f(0.00f, 0.01f, 0.02f, 0.56f * alpha);
                GL11.glBegin(GL11.GL_QUADS);
                GL11.glVertex2f(x0 + 2f, y0 - 2f);
                GL11.glVertex2f(x1 + 2f, y0 - 2f);
                GL11.glVertex2f(x1 + 2f, y1 - 2f);
                GL11.glVertex2f(x0 + 2f, y1 - 2f);
                GL11.glEnd();

                // 93%-opaque deep slate-navy card fill
                GL11.glColor4f(0.028f, 0.052f, 0.084f, 0.93f * alpha);
                GL11.glBegin(GL11.GL_QUADS);
                GL11.glVertex2f(x0, y0);
                GL11.glVertex2f(x1, y0);
                GL11.glVertex2f(x1, y1);
                GL11.glVertex2f(x0, y1);
                GL11.glEnd();

                // Solid 3.5px left status accent bar
                GL11.glColor4f(ar, ag, ab, 0.95f * alpha);
                GL11.glBegin(GL11.GL_QUADS);
                GL11.glVertex2f(x0, y0);
                GL11.glVertex2f(x0 + 3.5f, y0);
                GL11.glVertex2f(x0 + 3.5f, y1);
                GL11.glVertex2f(x0, y1);
                GL11.glEnd();

                // Crisp status-tinted outer frame
                GL11.glLineWidth(1.25f);
                GL11.glColor4f(ar, ag, ab, 0.74f * alpha);
                GL11.glBegin(GL11.GL_LINE_LOOP);
                GL11.glVertex2f(x0, y0);
                GL11.glVertex2f(x1, y0);
                GL11.glVertex2f(x1, y1);
                GL11.glVertex2f(x0, y1);
                GL11.glEnd();
                GL11.glPopAttrib();

                float textX = x0 + padLeft;
                if (subLbl != null) {
                    drawLabelCached(key + "_h", hdrLbl, headerText, textX, Math.round(y1 - padV - hh), alpha);
                    drawLabelCached(key + "_s", subLbl, subText, textX, Math.round(y0 + padV), alpha * 0.98f);
                } else {
                    drawLabelCached(key + "_h", hdrLbl, headerText, textX, Math.round(cy - hh * 0.5f), alpha);
                }
            }

            private static void drawScreenPillBadgeLabel(
                    String key, String text, float sx, float sy, Color color, float alpha) {
                LabelAPI lbl = getCachedLabel(key, text, Fonts.ORBITRON_12, color);
                if (lbl == null) return;
                float tw = getCachedUiLabelWidth(key, lbl, text);
                float th = getCachedUiLabelHeight(key, lbl, text);
                float padX = 7f;
                float padY = 3f;
                float x0 = Math.round(sx - tw * 0.5f - padX);
                float y0 = Math.round(sy - th * 0.5f - padY);
                float x1 = Math.round(sx + tw * 0.5f + padX);
                float y1 = Math.round(sy + th * 0.5f + padY);

                GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
                GL11.glDisable(GL11.GL_TEXTURE_2D);
                GL11.glEnable(GL11.GL_BLEND);
                GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                GL11.glColor4f(0.03f, 0.06f, 0.09f, 0.78f * alpha);
                GL11.glBegin(GL11.GL_QUADS);
                GL11.glVertex2f(x0, y0);
                GL11.glVertex2f(x1, y0);
                GL11.glVertex2f(x1, y1);
                GL11.glVertex2f(x0, y1);
                GL11.glEnd();
                GL11.glLineWidth(1.1f);
                GL11.glColor4f(color.getRed() / 255f, color.getGreen() / 255f, color.getBlue() / 255f, 0.52f * alpha);
                GL11.glBegin(GL11.GL_LINE_LOOP);
                GL11.glVertex2f(x0, y0);
                GL11.glVertex2f(x1, y0);
                GL11.glVertex2f(x1, y1);
                GL11.glVertex2f(x0, y1);
                GL11.glEnd();
                GL11.glPopAttrib();

                drawLabelCached(key, lbl, text, Math.round(sx - tw * 0.5f), Math.round(sy - th * 0.5f), alpha);
            }

            private static void drawWorldBandLabel(
                String key, String text, float wx, float wy, Color color,
                float scale, float offsetX, float offsetY, float alpha) {
            LabelAPI lbl = getCachedLabel(key, text, Fonts.ORBITRON_12, color);
            if (lbl == null) return;
            float tw = getCachedUiLabelWidth(key, lbl, text);
            float th = getCachedUiLabelHeight(key, lbl, text);
            float sx = wx * scale + offsetX;
            float sy = wy * scale + offsetY;
            drawLabelCached(key, lbl, text, sx - tw * 0.5f, sy - th * 0.5f, alpha);
            }

            private static void renderWarroomC2HeaderStrip(
                CombatEngineAPI engine,
                BattleGroupState playerGroup,
                float fade) {
            if (playerGroup == null || playerGroup.divisions.isEmpty() || Global.getSettings() == null) return;
            float screenW = Global.getSettings().getScreenWidth();
            float screenH = Global.getSettings().getScreenHeight();

            String authName = playerGroup.authority != null ? playerGroup.authority.dropdownLabel : "Direction";
            String phaseName = playerGroup.currentPhase != null ? playerGroup.currentPhase.displayName : "Approach";
            String postureTitle = PermanentDivisionManager.resolveOtcConductCouplingTitle(
                    playerGroup.authority,
                    playerGroup.operationalAnchor,
                    playerGroup.decisiveArm,
                    playerGroup.engagementDiscipline);
            int engPct = Math.round(Math.max(0f, Math.min(1f, playerGroup.smoothedEngagementLevel)) * 100f);
            float safeRatio = (Float.isNaN(playerGroup.forceRatio) || Float.isInfinite(playerGroup.forceRatio))
                    ? 1.0f
                    : playerGroup.forceRatio;
            String contactTag = playerGroup.mainBodyContactDeveloped
                    ? ("Engaged " + engPct + "%")
                    : (playerGroup.unspottedEnemyReserveDemandTsf > 4f
                        ? "Unspotted Enemy Reserves"
                        : "Closing");
            String fleetBalance = !playerGroup.mainBodyContactDeveloped && engPct < 8
                    ? String.format(Locale.ROOT, "Odds %.2fx", safeRatio)
                    : ((safeRatio >= 1.25f ? "Fire Superiority"
                            : (safeRatio < 0.80f ? "Fire Inferiority" : "Fire Parity"))
                        + String.format(Locale.ROOT, " (%.2fx)", safeRatio));
            String summary = String.format(Locale.ROOT,
                    "C2 [%s]  |  %s  |  Phase: %s  |  %s  |  %s",
                    c2OverlayMode.displayName, postureTitle, phaseName, contactTag, fleetBalance);

            Color textCol = new Color(195, 240, 255, 255);
            LabelAPI lbl = getCachedLabel("c2_top_hdr", summary, Fonts.ORBITRON_12, textCol);
            if (lbl == null) return;
            float tw = getCachedUiLabelWidth("c2_top_hdr", lbl, summary);
            float th = getCachedUiLabelHeight("c2_top_hdr", lbl, summary);
            float boxW = tw + 28f;
            float boxH = 26f;
            float boxX = Math.round((screenW - boxW) * 0.5f);
            float boxY = Math.round(screenH - 42f);

            GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glColor4f(0.03f, 0.07f, 0.11f, 0.92f * fade);
            GL11.glBegin(GL11.GL_QUADS);
            GL11.glVertex2f(boxX, boxY);
            GL11.glVertex2f(boxX + boxW, boxY);
            GL11.glVertex2f(boxX + boxW, boxY + boxH);
            GL11.glVertex2f(boxX, boxY + boxH);
            GL11.glEnd();
            GL11.glLineWidth(1.3f);
            GL11.glColor4f(0.38f, 0.84f, 0.98f, 0.85f * fade);
            GL11.glBegin(GL11.GL_LINE_LOOP);
            GL11.glVertex2f(boxX, boxY);
            GL11.glVertex2f(boxX + boxW, boxY);
            GL11.glVertex2f(boxX + boxW, boxY + boxH);
            GL11.glVertex2f(boxX, boxY + boxH);
            GL11.glEnd();
            GL11.glPopAttrib();

            drawLabelCached("c2_top_hdr", lbl, summary, boxX + 14f, Math.round(boxY + (boxH - th) * 0.5f), fade * 0.96f);
            }

            /**
             * True when the division is actively earmarked by an OTC order, designated Main Effort / Reserve,
             * subject to an OTC Negation Veto, or under a direct Player Command override (as opposed to Autonomous).
             */
            public static boolean isDivisionOtcEarmarked(DivisionState div, BattleGroupState group, float now) {
                if (div == null) return false;
                if (div.isUnderAnyPlayerCommandOrder()) return true;
                if (div.activeNegationVetoTag != null) return true;
                if (group != null && div == group.mainEffortDivision) return true;
                if (group != null && div == group.reserveDivision && !group.reserveCommitted) return true;
                return div.otcOrder != null
                        && div.otcOrder.isActive(now)
                        && div.otcOrder.type != DivisionModel.OtcOrderType.NONE;
            }

            /**
             * Returns a pre-allocated zero-GC accent Color indicating the division's C2 command status family.
             */
            public static Color resolveDivisionC2TagAccentColor(DivisionState div, BattleGroupState group, float now) {
                if (div == null) return C2_TAG_COL_AUTONOMOUS;
                if (div.isUnderAnyPlayerCommandOrder()) return C2_TAG_COL_PLAYER;
                if (div.activeNegationVetoTag != null) return C2_TAG_COL_VETO;
                if (div.otcOrder != null && div.otcOrder.isActive(now)) {
                    switch (div.otcOrder.type) {
                        case MARSHAL:
                        case EXECUTE_STRIKE:
                        case FEIGN_RETREAT_TRAP:
                            return C2_TAG_COL_STRIKE;
                        case REINFORCE:
                            return C2_TAG_COL_REINFORCE;
                        case FORM_LINE:
                            return C2_TAG_COL_MAIN_EFFORT;
                        case HOLD_RESERVE:
                        case TACTICAL_RETREAT:
                            return C2_TAG_COL_RESERVE;
                        case FLANK:
                        case ENGAGE_ASSIGNED:
                        case GENERAL_CHASE:
                        case MARCH_IN_ZONE:
                            return (group != null && div == group.mainEffortDivision)
                                    ? C2_TAG_COL_MAIN_EFFORT
                                    : C2_TAG_COL_MANEUVER;
                        default:
                            break;
                    }
                }
                if (group != null && div == group.mainEffortDivision) return C2_TAG_COL_MAIN_EFFORT;
                if (group != null && div == group.reserveDivision && !group.reserveCommitted) return C2_TAG_COL_RESERVE;
                return C2_TAG_COL_AUTONOMOUS;
            }

            /**
            * Builds the compact per-division C2 telemetry tag ("[VAN | OTC: FLANK STBD]", "[CENTER | MAIN EFFORT]", etc.)
            * displayed underneath division callsigns when the Warroom C2 Overlay is toggled ON.
            */
            public static String buildDivisionC2StatusTag(DivisionState div, BattleGroupState group, float now) {
            if (div == null) return "";
            PermanentDivisionManager.LineStation docBand = (div.lineStation != null)
                    ? div.lineStation
                    : PermanentDivisionManager.LineStation.CENTER;
            PermanentDivisionManager.LineStation obsBand = (div.observedEchelonBand != null)
                    ? div.observedEchelonBand
                    : docBand;
            String bandStr = (docBand == obsBand)
                    ? docBand.name()
                    : (docBand.name() + "->" + obsBand.name());

            String roleStr;
            if (div.isUnderAnyPlayerCommandOrder()) {
                roleStr = "PLAYER ORDER";
            } else if (div.activeNegationVetoTag != null) {
                roleStr = "OTC: " + div.activeNegationVetoTag;
            } else if (div.otcOrder != null && div.otcOrder.isActive(now)
                    && (div.otcOrder.type == DivisionModel.OtcOrderType.MARSHAL
                            || div.otcOrder.type == DivisionModel.OtcOrderType.EXECUTE_STRIKE
                            || div.otcOrder.type == DivisionModel.OtcOrderType.FEIGN_RETREAT_TRAP
                            || div.otcOrder.type == DivisionModel.OtcOrderType.REINFORCE)) {
                // Surface high-priority OTC Strike / Marshal / Trap / Reinforce orders even on Main Effort / Reserve divisions!
                switch (div.otcOrder.type) {
                    case MARSHAL:
                        roleStr = (group != null && group.strikePlan != null && group.strikePlan.strikeTime > now)
                                ? String.format(Locale.ROOT, "OTC: MARSHAL T-%.0fs", Math.max(0f, group.strikePlan.strikeTime - now))
                                : "OTC: MARSHAL";
                        break;
                    case EXECUTE_STRIKE:
                        roleStr = "OTC: KILLZONE STRIKE";
                        break;
                    case FEIGN_RETREAT_TRAP:
                        roleStr = "OTC: FEIGN TRAP";
                        break;
                    case REINFORCE:
                    default:
                        roleStr = "OTC: REINFORCE";
                        break;
                }
            } else if (group != null && div == group.mainEffortDivision) {
                roleStr = "MAIN EFFORT";
            } else if (group != null && div == group.reserveDivision && !group.reserveCommitted) {
                roleStr = "RESERVE";
            } else if (div.otcOrder != null && div.otcOrder.isActive(now)) {
                switch (div.otcOrder.type) {
                    case FLANK:
                        roleStr = div.otcOrder.flankSide > 0f ? "OTC: FLANK PORT" : (div.otcOrder.flankSide < 0f ? "OTC: FLANK STBD" : "OTC: FLANK");
                        break;
                    case MARSHAL:
                        if (group != null && group.strikePlan != null && group.strikePlan.strikeTime > now) {
                            roleStr = String.format(Locale.ROOT, "OTC: MARSHAL T-%.0fs", Math.max(0f, group.strikePlan.strikeTime - now));
                        } else {
                            roleStr = "OTC: MARSHAL";
                        }
                        break;
                    case EXECUTE_STRIKE:
                        roleStr = "OTC: STRIKE";
                        break;
                    case REINFORCE:
                        roleStr = "OTC: REINFORCE";
                        break;
                    case TACTICAL_RETREAT:
                        roleStr = "OTC: TRADE SPACE";
                        break;
                    case FEIGN_RETREAT_TRAP:
                        roleStr = "OTC: FEIGN TRAP";
                        break;
                    case GENERAL_CHASE:
                        roleStr = "OTC: CHASE";
                        break;
                    case HOLD_RESERVE:
                        roleStr = "OTC: RESERVE";
                        break;
                    case FORM_LINE:
                        roleStr = "OTC: FIX LINE";
                        break;
                    case ENGAGE_ASSIGNED:
                        roleStr = "OTC: ENGAGE";
                        break;
                    case MARCH_IN_ZONE:
                        roleStr = (div.assignedBattleZone != null)
                                ? ("OTC: ADVANCE " + div.assignedBattleZone.compactTag)
                                : "OTC: ADVANCE";
                        break;
                    default:
                        roleStr = "AUTONOMOUS";
                        break;
                }
            } else {
                roleStr = "AUTONOMOUS";
            }
            return "[" + bandStr + " | " + roleStr + "]";
    }

    public static void renderC2OverlayLabelsOnWarroom(
            CombatEngineAPI engine,
            float scale,
            float offsetX,
            float offsetY,
            float fade,
            BattleGroupState playerGroup,
            BattleGroupState alliedAiGroup) {
        if (!c2OverlayVisible || engine == null || scale <= 1e-5f || fade <= 0.02f) return;
        float now = engine.getTotalElapsedTime(false);
        renderBattleGroupC2Labels(engine, playerGroup, false, scale, offsetX, offsetY, fade, now);
        if (alliedAiGroup != null && !alliedAiGroup.divisions.isEmpty()) {
            renderBattleGroupC2Labels(engine, alliedAiGroup, true, scale, offsetX, offsetY, fade * 0.85f, now);
        }
        renderWarroomC2HeaderStrip(engine, playerGroup, fade);
    }

    /**
     * Matches {@code com.fs.starfarer.renderers.E.o00000(null, wx, wy, startDeg, endDeg, 50f, radius, 2f, ...)}
     * vertex-for-vertex: computes {@code steps = ceil((spanRad * radius) / 50f)} rounded up to a multiple of 4,
     * draws at {@code rEff = radius - 1.0f} (matching vanilla's {@code radius - lineWidth / 2}), and uses
     * vanilla's edge-brightened alpha interpolation from center to endpoints.
     */
    private static void drawVanillaMatchedArcCurveWorld(
            float wx,
            float wy,
            float startDeg,
            float endDeg,
            float radius,
            float bgR,
            float bgG,
            float bgB,
            float bgMinAlpha,
            float bgMaxAlpha,
            float bgWidth,
            float fgR,
            float fgG,
            float fgB,
            float fgMinAlpha,
            float fgMaxAlpha,
            float fgWidth) {
        float spanDeg = endDeg - startDeg;
        if (spanDeg <= 0.05f || radius <= 2f) return;
        float spanRad = (float) Math.toRadians(spanDeg);
        if (spanRad < 0f) spanRad += (float) (Math.PI * 2.0);
        float arcLen = spanRad * radius;
        int steps = (int) Math.ceil(arcLen / 50.0f);
        if (steps % 4 != 0) {
            steps = (steps / 4) * 4 + 4;
        }
        if (steps < 4) steps = 4;

        float stepDeg = spanDeg / steps;
        float rEff = Math.max(1f, radius - 1.0f);
        int glMode = (Math.abs(spanDeg) >= 360.0f) ? GL11.GL_LINE_LOOP : GL11.GL_LINE_STRIP;

        // Pass 1: Dark high-contrast casing
        GL11.glLineWidth(bgWidth);
        GL11.glBegin(glMode);
        for (int i = 0; i <= steps; i++) {
            float frac = (float) i / (float) steps;
            float edgeFactor = 1.0f - 2.0f * Math.min(frac, 1.0f - frac);
            float a = bgMinAlpha + (bgMaxAlpha - bgMinAlpha) * edgeFactor;
            float angDeg = startDeg + stepDeg * i;
            GL11.glColor4f(bgR, bgG, bgB, a);
            GL11.glVertex2f(wx + CombatPhysicsProfile.fastCosDeg(angDeg) * rEff, wy + CombatPhysicsProfile.fastSinDeg(angDeg) * rEff);
        }
        GL11.glEnd();

        // Pass 2: Bright high-contrast foreground core
        GL11.glLineWidth(fgWidth);
        GL11.glBegin(glMode);
        for (int i = 0; i <= steps; i++) {
            float frac = (float) i / (float) steps;
            float edgeFactor = 1.0f - 2.0f * Math.min(frac, 1.0f - frac);
            float a = fgMinAlpha + (fgMaxAlpha - fgMinAlpha) * edgeFactor;
            float angDeg = startDeg + stepDeg * i;
            GL11.glColor4f(fgR, fgG, fgB, a);
            GL11.glVertex2f(wx + CombatPhysicsProfile.fastCosDeg(angDeg) * rEff, wy + CombatPhysicsProfile.fastSinDeg(angDeg) * rEff);
        }
        GL11.glEnd();
    }

    /**
     * Matches {@code com.fs.starfarer.renderers.E.o00000(lineTex, wx, wy, angleDeg, dashed, dashLen, startOffset, length, ...)}
     * for the inner dashed radial segment ({@code 0 .. stepRadius}) and outer solid radial segment ({@code stepRadius .. radius}).
     */
    private static void drawVanillaMatchedRadialLineWorld(
            float wx,
            float wy,
            float angleDeg,
            boolean dashed,
            float dashLen,
            float startDist,
            float length,
            float bgR,
            float bgG,
            float bgB,
            float bgStartAlpha,
            float bgEndAlpha,
            float bgWidth,
            float fgR,
            float fgG,
            float fgB,
            float fgStartAlpha,
            float fgEndAlpha,
            float fgWidth) {
        if (length <= 1f) return;
        float cos = CombatPhysicsProfile.fastCosDeg(angleDeg);
        float sin = CombatPhysicsProfile.fastSinDeg(angleDeg);

        if (!dashed) {
            float x0 = wx + cos * startDist;
            float y0 = wy + sin * startDist;
            float x1 = wx + cos * (startDist + length);
            float y1 = wy + sin * (startDist + length);

            GL11.glLineWidth(bgWidth);
            GL11.glBegin(GL11.GL_LINES);
            GL11.glColor4f(bgR, bgG, bgB, bgStartAlpha);
            GL11.glVertex2f(x0, y0);
            GL11.glColor4f(bgR, bgG, bgB, bgEndAlpha);
            GL11.glVertex2f(x1, y1);
            GL11.glEnd();

            GL11.glLineWidth(fgWidth);
            GL11.glBegin(GL11.GL_LINES);
            GL11.glColor4f(fgR, fgG, fgB, fgStartAlpha);
            GL11.glVertex2f(x0, y0);
            GL11.glColor4f(fgR, fgG, fgB, fgEndAlpha);
            GL11.glVertex2f(x1, y1);
            GL11.glEnd();
            return;
        }

        float step = Math.max(4f, dashLen);
        int numSteps = Math.max(2, (int) Math.ceil(length / step));
        // Pass 1: Dark backing
        GL11.glLineWidth(bgWidth);
        GL11.glBegin(GL11.GL_LINES);
        for (int i = 0; i < numSteps; i += 2) {
            float d0 = startDist + Math.min(length, i * step);
            float d1 = startDist + Math.min(length, (i + 1) * step);
            float f0 = (d0 - startDist) / length;
            float f1 = (d1 - startDist) / length;
            GL11.glColor4f(bgR, bgG, bgB, bgStartAlpha + (bgEndAlpha - bgStartAlpha) * f0);
            GL11.glVertex2f(wx + cos * d0, wy + sin * d0);
            GL11.glColor4f(bgR, bgG, bgB, bgStartAlpha + (bgEndAlpha - bgStartAlpha) * f1);
            GL11.glVertex2f(wx + cos * d1, wy + sin * d1);
        }
        GL11.glEnd();

        // Pass 2: Bright foreground
        GL11.glLineWidth(fgWidth);
        GL11.glBegin(GL11.GL_LINES);
        for (int i = 0; i < numSteps; i += 2) {
            float d0 = startDist + Math.min(length, i * step);
            float d1 = startDist + Math.min(length, (i + 1) * step);
            float f0 = (d0 - startDist) / length;
            float f1 = (d1 - startDist) / length;
            GL11.glColor4f(fgR, fgG, fgB, fgStartAlpha + (fgEndAlpha - fgStartAlpha) * f0);
            GL11.glVertex2f(wx + cos * d0, wy + sin * d0);
            GL11.glColor4f(fgR, fgG, fgB, fgStartAlpha + (fgEndAlpha - fgStartAlpha) * f1);
            GL11.glVertex2f(wx + cos * d1, wy + sin * d1);
        }
        GL11.glEnd();
    }

    /**
     * Matches {@code com.fs.starfarer.renderers.E.o00000(lineTex, wx, wy, currAngleDeg, spreadDeg, radius, ...)}
     * for the perpendicular aim/spread bracket ticks at {@code stepRadius * i} and {@code radius}.
     *
     * <p>In vanilla Starsector ({@code com.fs.starfarer.renderers.E.o00000} bytecodes 107-276), each range step draws
     * two 3.0-world-unit edge ticks: one at {@code centerRad - spreadRad / 2} extending inward by {@code 3.0f / radius},
     * and one at {@code centerRad + spreadRad / 2} extending inward by {@code -3.0f / radius} (enforcing a minimum
     * {@code 15.0f} world-unit separation between outer edges). Drawing a continuous arc across the full {@code spreadDeg}
     * is NOT what vanilla does and projects false concentric firing arcs when the AI blooms recoil spread on autopilot.
     */
    private static void drawVanillaMatchedAimBarWorld(
            float wx,
            float wy,
            float currAngleDeg,
            float spreadDeg,
            float radius,
            float bgR,
            float bgG,
            float bgB,
            float bgAlpha,
            float bgWidth,
            float fgR,
            float fgG,
            float fgB,
            float fgAlpha,
            float fgWidth) {
        if (radius <= 2f) return;
        float effSpreadDeg = spreadDeg;
        float spreadRad = (float) Math.toRadians(effSpreadDeg);
        float arcLen = spreadRad * radius;
        if (arcLen < 15.0f) {
            effSpreadDeg = (float) Math.toDegrees(15.0f / radius);
        }
        float tickWorldLen = 3.0f;
        float tickDeg = (float) Math.toDegrees(tickWorldLen / radius);
        float leftEdgeDeg = currAngleDeg - effSpreadDeg * 0.5f;
        float rightEdgeDeg = currAngleDeg + effSpreadDeg * 0.5f;
        float rEff = Math.max(1f, radius);

        float cosL0 = CombatPhysicsProfile.fastCosDeg(leftEdgeDeg);
        float sinL0 = CombatPhysicsProfile.fastSinDeg(leftEdgeDeg);
        float cosL1 = CombatPhysicsProfile.fastCosDeg(leftEdgeDeg + tickDeg);
        float sinL1 = CombatPhysicsProfile.fastSinDeg(leftEdgeDeg + tickDeg);

        float cosR0 = CombatPhysicsProfile.fastCosDeg(rightEdgeDeg - tickDeg);
        float sinR0 = CombatPhysicsProfile.fastSinDeg(rightEdgeDeg - tickDeg);
        float cosR1 = CombatPhysicsProfile.fastCosDeg(rightEdgeDeg);
        float sinR1 = CombatPhysicsProfile.fastSinDeg(rightEdgeDeg);

        // Pass 1: Dark high-contrast casing for left and right aim bracket ticks
        GL11.glLineWidth(bgWidth);
        GL11.glColor4f(bgR, bgG, bgB, bgAlpha);
        GL11.glBegin(GL11.GL_LINES);
        GL11.glVertex2f(wx + cosL0 * rEff, wy + sinL0 * rEff);
        GL11.glVertex2f(wx + cosL1 * rEff, wy + sinL1 * rEff);
        GL11.glVertex2f(wx + cosR0 * rEff, wy + sinR0 * rEff);
        GL11.glVertex2f(wx + cosR1 * rEff, wy + sinR1 * rEff);
        GL11.glEnd();

        // Pass 2: Bright high-contrast foreground for left and right aim bracket ticks
        GL11.glLineWidth(fgWidth);
        GL11.glColor4f(fgR, fgG, fgB, fgAlpha);
        GL11.glBegin(GL11.GL_LINES);
        GL11.glVertex2f(wx + cosL0 * rEff, wy + sinL0 * rEff);
        GL11.glVertex2f(wx + cosL1 * rEff, wy + sinL1 * rEff);
        GL11.glVertex2f(wx + cosR0 * rEff, wy + sinR0 * rEff);
        GL11.glVertex2f(wx + cosR1 * rEff, wy + sinR1 * rEff);
        GL11.glEnd();
    }
}
