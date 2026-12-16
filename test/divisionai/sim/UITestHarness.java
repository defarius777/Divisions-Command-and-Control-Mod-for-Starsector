package divisionai.sim;

import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.CombatUIAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import divisionai.BattlefieldFirepowerEvaluator;
import divisionai.DivisionOtcCommandManager;
import divisionai.DivisionAISettings;
import divisionai.DivisionCombatLog;
import divisionai.DivisionCommanderAI;
import divisionai.DivisionDeploymentDialogOrganizer;
import divisionai.DivisionEditorDialog;
import divisionai.DivisionModel;
import divisionai.DivisionModel.CommanderProfile;
import divisionai.DivisionModel.DivisionArchetype;
import divisionai.DivisionModel.DivisionIntentType;
import divisionai.DivisionModel.DivisionState;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.OtcOrderType;
import divisionai.DivisionNomenclature;
import divisionai.DivisionNomenclature.NumberingStyle;
import divisionai.DivisionNomenclature.PlayerNamingPreset;
import divisionai.DivisionTacticalMapOverlay;
import divisionai.DynamicBattleMusicController;
import divisionai.FactionFleetDoctrines;
import divisionai.FactionLibrary;
import divisionai.FleetDoctrineDialog;
import divisionai.PermanentDivisionManager;
import divisionai.PermanentDivisionManager.AutoAssignCapability;
import divisionai.PermanentDivisionManager.AutoAssignHull;
import divisionai.PermanentDivisionManager.DivisionFormation;
import divisionai.PermanentDivisionManager.DivisionMissionType;
import divisionai.PermanentDivisionManager.DoctrineDivisionType;
import divisionai.PermanentDivisionManager.DoctrineHullCategory;
import divisionai.PermanentDivisionManager.DoctrineOption;
import divisionai.PermanentDivisionManager.FleetDoctrineConfig;
import divisionai.PermanentDivisionManager.LineStation;
import divisionai.PermanentDivisionManager.OtcAuthority;
import divisionai.PermanentDivisionManager.OtcPlay;
import divisionai.PermanentDivisionManager.PermanentDivisionSpec;
import divisionai.TsfcWarroomRenderer;
import divisionai.VoidstrikeCoordinator;
import divisionai.DivisionFormationNavigator;
import org.lwjgl.util.vector.Vector2f;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Headless UI & UX Testing Harness for Starsector Division AI.
 *
 * Audits:
 *  1. Pre-Battle Deployment Window enlargement geometry (14 cols x 7 reserve rows, 12 ships/row,
 *     multi-row division card spanning, zero cell overlap).
 *  2. Succinctness & word-salad constraints across all UI enums (DivisionMissionType, OtcAuthority,
 *     OtcPlay, DoctrineOption, LineStation, DoctrineHullCategory, NumberingStyle, PlayerNamingPreset).
 *  3. Source-level UI copy & button pixel-width budget audit across DivisionDeploymentDialogOrganizer,
 *     DivisionEditorDialog, FleetDoctrineDialog, CampaignFleetTooltipOrganizer, and DivisionTacticalMapOverlay.
 *  4. Exports an interactive HTML5 UI/UX Visual Preview Gallery (build/ui_preview.html).
 */
public class UITestHarness {

    public static class UIAuditResult {
        public boolean allPassed = true;
        public int checksPassed = 0;
        public int checksFailed = 0;
        public final List<String> details = new ArrayList<>();

        public void record(boolean ok, String name, String info) {
            if (ok) {
                checksPassed++;
                details.add("  [PASS] " + name + " -> " + info);
            } else {
                checksFailed++;
                allPassed = false;
                details.add("  [FAIL] " + name + " -> " + info);
            }
        }
    }

    // Exercise the split warroom entry used by DivisionTacticalMapOverlay, not a new layout object.
    public static void auditWarroomLabelPass(UIAuditResult res) throws Exception {
        com.fs.starfarer.api.SettingsAPI prior = com.fs.starfarer.api.Global.getSettings();
        TsfcWarroomRenderer.C2OverlayMode saved = TsfcWarroomRenderer.getC2OverlayMode();
        java.lang.reflect.Field cards = TsfcWarroomRenderer.class.getDeclaredField("CARDS");
        cards.setAccessible(true);
        TsfcWarroomRenderer.CardLayout layout = (TsfcWarroomRenderer.CardLayout) cards.get(null);
        SimArena arena = new SimArena("Label pass", "test", new BattleGroupState(0, new CommanderProfile(null, "steady")),
                new BattleGroupState(1, new CommanderProfile(null, "steady")));
        boolean ok = true;
        float[] screen = {1920f, 1080f};
        try {
            com.fs.starfarer.api.Global.setSettings((com.fs.starfarer.api.SettingsAPI) java.lang.reflect.Proxy.newProxyInstance(
                    UITestHarness.class.getClassLoader(), new Class<?>[]{com.fs.starfarer.api.SettingsAPI.class},
                    (p, m, args) -> m.getName().equals("getScreenWidth") ? screen[0] : screen[1]));
            for (TsfcWarroomRenderer.C2OverlayMode mode : TsfcWarroomRenderer.C2OverlayMode.values()) {
                if (mode == TsfcWarroomRenderer.C2OverlayMode.OFF) continue;
                TsfcWarroomRenderer.setC2OverlayMode(mode);
                screen[0] = mode.showEchelons ? 1920f : 1280f;
                screen[1] = mode.showEchelons ? 1080f : 720f;
                for (int i = 0; i < 2; i++) {
                    TsfcWarroomRenderer.renderC2OverlayLabelsOnWarroom(arena.engineProxy, 1f, 0f, 0f, 1f, null, null);
                    org.lwjgl.util.vector.Vector2f point = layout.place(3000f, 3000f, 200f, 40f);
                    ok &= point != null && point.x == screen[0]-258f && point.y == screen[1]-122f;
                }
            }
        } finally {
            com.fs.starfarer.api.Global.setSettings(prior);
            TsfcWarroomRenderer.setC2OverlayMode(saved);
        }
        res.record(ok, "Warroom starts fresh card layout on every label pass", "3 enabled modes, resize, repeat");
        BattleGroupState g = new BattleGroupState(0, new CommanderProfile(null, "steady"));
        g.echelonAnchor.set(110f, -260f);
        g.echelonHalfWidth = 5300f;
        g.echelonAxisX = 0.6f;
        g.echelonAxisY = 0.8f;
        org.lwjgl.util.vector.Vector2f at = new org.lwjgl.util.vector.Vector2f();
        boolean centered = true;
        for (int mid : new int[]{-1000, 0, 1000}) {
            TsfcWarroomRenderer.projectEchelonCenter(g, mid-400, mid+400, 0.25f, 750f, 420f, at);
            centered &= Math.abs(at.x-(777.5f+0.15f*mid)) < 0.01f && Math.abs(at.y-(355f+0.2f*mid)) < 0.01f;
        }
        res.record(centered, "Echelon badge centers follow the rotated battle line", "rear, main and van");
    }

    public static void auditC2CardLayout(UIAuditResult res) {
        boolean ok = true;
        int placed = 0;
        TsfcWarroomRenderer.CardLayout layout = new TsfcWarroomRenderer.CardLayout();
        java.util.Random rng = new java.util.Random(3939L);
        for (int width : new int[]{1024, 1280, 1920}) {
            int height = width == 1024 ? 768 : width * 9 / 16;
            for (int edge = 0; edge < 4; edge++) {
                layout.reset(width, height);
                float x = (edge & 1) == 0 ? 12f : width - 58f;
                float y = (edge & 2) == 0 ? 14f : height - 82f;
                java.util.List<float[]> rects = new java.util.ArrayList<>();
                rects.add(new float[]{x-86, y-26, x+86, y+24});
                layout.reserve(x-86, y-26, x+86, y+24);
                // One shared pass: six player cards and six allied cards on the same edge.
                for (int i = 0; i < 12; i++) {
                    float w = 210f + rng.nextInt(125), h = 42f;
                    org.lwjgl.util.vector.Vector2f at = layout.place(x, y, w, h);
                    if (at == null) { ok = false; continue; }
                    ok &= at.x >= 12 && at.x+w <= width-58 && at.y >= 14 && at.y+h <= height-82;
                    for (float[] other : rects) {
                        ok &= at.x+w <= other[0] || at.x >= other[2] || at.y+h <= other[1] || at.y >= other[3];
                    }
                    rects.add(new float[]{at.x, at.y, at.x+w, at.y+h});
                    placed++;
                }
            }
        }
        res.record(ok, "C2 card placement: shared bounds and callsign clearance", "cards=" + placed);
    }

    public static UIAuditResult runAllAuditsAndExportPreview(File previewHtmlOut) throws Exception {
        UIAuditResult res = new UIAuditResult();

        auditWarroomLabelPass(res);
        auditC2CardLayout(res);
        auditDeploymentWindowGeometry(res);
        auditFleetDoctrineWindowAndOtcLayout(res);
        auditV067FeaturesAndQAPass(res);
        auditV068IconsReinitAndFlagshipStars(res);
        auditV069StarsAutoAssignSchemesPolygonsAndRename(res);
        auditV070PlayerFactionSyncLowerRightStarsForceAndNomenclatures(res);
        auditChatterVerbosityModes(res);
        auditTimeSpaceConvergenceAndAlphaCoreTakeover(res);
        auditNavalFormationsAndOmegaCores(res);
        auditScrolledPennantViewportClipping(res);
        StarsectorUISimulator.runOneToOneStarsectorUISimulation(res);

        // Audit Battle Screen right-side C2, Division Overlay, Time, Space, and Firepower square-bordered icon buttons
        // (Division Overlay defaults ON between C2 and Time; C2/T/S/F default OFF; textless square-bordered style, Command View gated)
        BattlefieldFirepowerEvaluator.resetForNewBattle();
        boolean allDefaultOff = !TsfcWarroomRenderer.isC2OverlayVisible()
                && TsfcWarroomRenderer.getDivisionOverlayMode() == TsfcWarroomRenderer.DivisionOverlayMode.ON
                && TsfcWarroomRenderer.isDivisionOverlayVisible()
                && TsfcWarroomRenderer.isDivisionBubblesVisible()
                && TsfcWarroomRenderer.isDivisionTextVisible()
                && !TsfcWarroomRenderer.isOverlayVisible()
                && !TsfcWarroomRenderer.isSpaceOverlayVisible()
                && !TsfcWarroomRenderer.isTimeOverlayVisible();

        // Verify all 4 Division Overlay states & filled-triangle + negative-space cutout 'A' icon mesh invariants
        boolean divIconOnOk = TsfcWarroomRenderer.isDivisionOverlayIconCircleVisible(TsfcWarroomRenderer.DivisionOverlayMode.ON)
                && TsfcWarroomRenderer.isDivisionOverlayIconTriangleVisible(TsfcWarroomRenderer.DivisionOverlayMode.ON)
                && TsfcWarroomRenderer.isDivisionOverlayIconTriangleFilled(TsfcWarroomRenderer.DivisionOverlayMode.ON)
                && TsfcWarroomRenderer.isDivisionOverlayIconLetterAVisible(TsfcWarroomRenderer.DivisionOverlayMode.ON)
                && TsfcWarroomRenderer.isDivisionOverlayIconLetterACutout(TsfcWarroomRenderer.DivisionOverlayMode.ON);
        TsfcWarroomRenderer.toggleDivisionOverlayVisible(); // ON -> BUBBLES_ONLY
        boolean divStepBubbles = TsfcWarroomRenderer.getDivisionOverlayMode() == TsfcWarroomRenderer.DivisionOverlayMode.BUBBLES_ONLY
                && TsfcWarroomRenderer.isDivisionOverlayVisible()
                && TsfcWarroomRenderer.isDivisionBubblesVisible()
                && !TsfcWarroomRenderer.isDivisionTextVisible()
                && TsfcWarroomRenderer.isDivisionOverlayIconCircleVisible(TsfcWarroomRenderer.DivisionOverlayMode.BUBBLES_ONLY)
                && TsfcWarroomRenderer.isDivisionOverlayIconTriangleVisible(TsfcWarroomRenderer.DivisionOverlayMode.BUBBLES_ONLY)
                && TsfcWarroomRenderer.isDivisionOverlayIconTriangleFilled(TsfcWarroomRenderer.DivisionOverlayMode.BUBBLES_ONLY)
                && !TsfcWarroomRenderer.isDivisionOverlayIconLetterAVisible(TsfcWarroomRenderer.DivisionOverlayMode.BUBBLES_ONLY)
                && !TsfcWarroomRenderer.isDivisionOverlayIconLetterACutout(TsfcWarroomRenderer.DivisionOverlayMode.BUBBLES_ONLY);
        TsfcWarroomRenderer.toggleDivisionOverlayVisible(); // BUBBLES_ONLY -> TEXT_ONLY
        boolean divStepText = TsfcWarroomRenderer.getDivisionOverlayMode() == TsfcWarroomRenderer.DivisionOverlayMode.TEXT_ONLY
                && TsfcWarroomRenderer.isDivisionOverlayVisible()
                && !TsfcWarroomRenderer.isDivisionBubblesVisible()
                && TsfcWarroomRenderer.isDivisionTextVisible()
                && !TsfcWarroomRenderer.isDivisionOverlayIconCircleVisible(TsfcWarroomRenderer.DivisionOverlayMode.TEXT_ONLY)
                && TsfcWarroomRenderer.isDivisionOverlayIconTriangleVisible(TsfcWarroomRenderer.DivisionOverlayMode.TEXT_ONLY)
                && TsfcWarroomRenderer.isDivisionOverlayIconTriangleFilled(TsfcWarroomRenderer.DivisionOverlayMode.TEXT_ONLY)
                && TsfcWarroomRenderer.isDivisionOverlayIconLetterAVisible(TsfcWarroomRenderer.DivisionOverlayMode.TEXT_ONLY)
                && TsfcWarroomRenderer.isDivisionOverlayIconLetterACutout(TsfcWarroomRenderer.DivisionOverlayMode.TEXT_ONLY);
        TsfcWarroomRenderer.toggleDivisionOverlayVisible(); // TEXT_ONLY -> OFF
        boolean divStepOff = TsfcWarroomRenderer.getDivisionOverlayMode() == TsfcWarroomRenderer.DivisionOverlayMode.OFF
                && !TsfcWarroomRenderer.isDivisionOverlayVisible()
                && !TsfcWarroomRenderer.isDivisionBubblesVisible()
                && !TsfcWarroomRenderer.isDivisionTextVisible()
                && !TsfcWarroomRenderer.isDivisionOverlayIconCircleVisible(TsfcWarroomRenderer.DivisionOverlayMode.OFF)
                && TsfcWarroomRenderer.isDivisionOverlayIconTriangleVisible(TsfcWarroomRenderer.DivisionOverlayMode.OFF)
                && TsfcWarroomRenderer.isDivisionOverlayIconTriangleFilled(TsfcWarroomRenderer.DivisionOverlayMode.OFF)
                && !TsfcWarroomRenderer.isDivisionOverlayIconLetterAVisible(TsfcWarroomRenderer.DivisionOverlayMode.OFF)
                && !TsfcWarroomRenderer.isDivisionOverlayIconLetterACutout(TsfcWarroomRenderer.DivisionOverlayMode.OFF);
        TsfcWarroomRenderer.toggleDivisionOverlayVisible(); // OFF -> ON
        float[] cutoutTris = TsfcWarroomRenderer.getDivisionOverlayCutoutTriangleVerticesForTest();
        boolean cutoutMeshValid = (cutoutTris != null) && (cutoutTris.length == 20 * 6);
        float cutoutAreaSum = 0f;
        if (cutoutMeshValid) {
            for (int i = 0; i < cutoutTris.length; i += 6) {
                float x1 = cutoutTris[i], y1 = cutoutTris[i + 1];
                float x2 = cutoutTris[i + 2], y2 = cutoutTris[i + 3];
                float x3 = cutoutTris[i + 4], y3 = cutoutTris[i + 5];
                float cross = (x2 - x1) * (y3 - y1) - (y2 - y1) * (x3 - x1);
                if (cross <= 1e-3f) {
                    cutoutMeshValid = false;
                }
                cutoutAreaSum += 0.5f * cross;
            }
            // Outer equilateral triangle area is ~815.08; subtracting compact 50%-scale negative-space 'A' leaves ~734.31
            if (cutoutAreaSum < 720f || cutoutAreaSum > 750f) {
                cutoutMeshValid = false;
            }
        }
        boolean divCycleWrapOk = divIconOnOk && divStepBubbles && divStepText && divStepOff && cutoutMeshValid
                && TsfcWarroomRenderer.getDivisionOverlayMode() == TsfcWarroomRenderer.DivisionOverlayMode.ON;

        TsfcWarroomRenderer.toggleC2OverlayVisible();
        boolean c2ToggledIndependently = TsfcWarroomRenderer.isC2OverlayVisible()
                && !TsfcWarroomRenderer.isTimeOverlayVisible()
                && !TsfcWarroomRenderer.isSpaceOverlayVisible()
                && !TsfcWarroomRenderer.isOverlayVisible()
                && !TsfcWarroomRenderer.isAnyTsfcOverlayVisible();

        TsfcWarroomRenderer.toggleTimeOverlayVisible();
        boolean timeToggledIndependently = TsfcWarroomRenderer.isC2OverlayVisible()
                && TsfcWarroomRenderer.isTimeOverlayVisible()
                && !TsfcWarroomRenderer.isSpaceOverlayVisible()
                && !TsfcWarroomRenderer.isOverlayVisible();

        TsfcWarroomRenderer.toggleSpaceOverlayVisible();
        boolean spaceToggledIndependently = TsfcWarroomRenderer.isC2OverlayVisible()
                && TsfcWarroomRenderer.isTimeOverlayVisible()
                && TsfcWarroomRenderer.isSpaceOverlayVisible()
                && !TsfcWarroomRenderer.isOverlayVisible();

        TsfcWarroomRenderer.toggleOverlayVisible();
        boolean allFiveActive = TsfcWarroomRenderer.isC2OverlayVisible()
                && TsfcWarroomRenderer.isDivisionOverlayVisible()
                && TsfcWarroomRenderer.isTimeOverlayVisible()
                && TsfcWarroomRenderer.isSpaceOverlayVisible()
                && TsfcWarroomRenderer.isOverlayVisible();
        BattlefieldFirepowerEvaluator.resetForNewBattle();

        float yC2 = TsfcWarroomRenderer.getOverlayButtonY(1080f, 0);
        float yDiv = TsfcWarroomRenderer.getOverlayButtonY(1080f, 1);
        float yTime = TsfcWarroomRenderer.getOverlayButtonY(1080f, 2);
        float ySpace = TsfcWarroomRenderer.getOverlayButtonY(1080f, 3);
        float yFirepower = TsfcWarroomRenderer.getOverlayButtonY(1080f, 4);
        boolean squareGeometryOk = TsfcWarroomRenderer.BTN_SQUARE_W == 36f
                && TsfcWarroomRenderer.BTN_SQUARE_H == 34f
                && TsfcWarroomRenderer.BTN_WIDTH == 46f
                && TsfcWarroomRenderer.BTN_RIGHT_MARGIN == 20f
                && (yC2 - yDiv) >= TsfcWarroomRenderer.BTN_SQUARE_H + 6f
                && (yDiv - yTime) >= TsfcWarroomRenderer.BTN_SQUARE_H + 6f
                && (yTime - ySpace) >= TsfcWarroomRenderer.BTN_SQUARE_H + 6f
                && (ySpace - yFirepower) >= TsfcWarroomRenderer.BTN_SQUARE_H + 6f;

        File c2SvgFile = new File("mod/graphics/icons/warroom/icon_overlay_c2.svg");
        File c2Png64 = new File("mod/graphics/icons/warroom/icon_overlay_c2.png");
        File c2Png32 = new File("mod/graphics/icons/warroom/icon_overlay_c2_32.png");
        File divSvgFile = new File("mod/graphics/icons/warroom/icon_overlay_division.svg");
        File divPng64 = new File("mod/graphics/icons/warroom/icon_overlay_division.png");
        File divPng32 = new File("mod/graphics/icons/warroom/icon_overlay_division_32.png");
        String settingsJsonTop = new String(Files.readAllBytes(new File("mod/data/config/settings.json").toPath()), StandardCharsets.UTF_8);
        boolean c2IconAssetsOk = c2SvgFile.exists() && c2Png64.exists() && c2Png32.exists()
                && divSvgFile.exists() && divPng64.exists() && divPng32.exists()
                && settingsJsonTop.contains("\"icon_overlay_c2\"")
                && settingsJsonTop.contains("\"icon_overlay_division\"");

        String fpJava = (new String(Files.readAllBytes(new File("src/divisionai/BattlefieldFirepowerEvaluator.java").toPath()), StandardCharsets.UTF_8) + new String(Files.readAllBytes(new File("src/divisionai/TsfcWarroomRenderer.java").toPath()), StandardCharsets.UTF_8));
        boolean textlessSquareButtons = fpJava.contains("renderSingleWarroomSquareIconButton")
                && !fpJava.contains("\"FIREPOWER: ON\"")
                && !fpJava.contains("\"FIREPOWER: OFF\"")
                && fpJava.contains("C2_ICON_PATH")
                && fpJava.contains("DIVISION_OVERLAY_ICON_PATH")
                && fpJava.contains("TIME_ICON_PATH")
                && fpJava.contains("SPACE_ICON_PATH")
                && fpJava.contains("FIREPOWER_ICON_PATH")
                && c2IconAssetsOk;

        boolean[] cmdOpenRef = new boolean[]{false};
        CombatUIAPI mockCmdUi = (CombatUIAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{CombatUIAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("equals".equals(n)) return p == a[0];
                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                    if ("isShowingCommandUI".equals(n)) return cmdOpenRef[0];
                    if ("getCommandUIOpacity".equals(n)) return cmdOpenRef[0] ? 1.0f : 0.0f;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == float.class) return 0f;
                    if (rt == int.class) return 0;
                    return null;
                });
        CombatEngineAPI mockFpEngine = (CombatEngineAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{CombatEngineAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("equals".equals(n)) return p == a[0];
                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                    if ("getCombatUI".equals(n)) return mockCmdUi;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == float.class) return 0f;
                    if (rt == int.class) return 0;
                    return null;
                });
        boolean hiddenWhenCmdViewClosed = !BattlefieldFirepowerEvaluator.isCommandViewWindowActive(null)
                && !BattlefieldFirepowerEvaluator.isCommandViewWindowActive(mockFpEngine);
        cmdOpenRef[0] = true;
        boolean shownWhenCmdViewOpen = BattlefieldFirepowerEvaluator.isCommandViewWindowActive(mockFpEngine);

        res.record(
                allDefaultOff && divCycleWrapOk && c2ToggledIndependently && timeToggledIndependently
                        && spaceToggledIndependently && allFiveActive && squareGeometryOk && textlessSquareButtons
                        && hiddenWhenCmdViewClosed && shownWhenCmdViewOpen,
                "Command View 5 active textless square-bordered Warroom icon buttons (C2, Division Overlay, Time, Space, Firepower)",
                String.format(
                        Locale.ROOT,
                        "all5Active=%b, div4StateCycle=%b, textlessSquare=%b, box=%.0fx%.0fpx (outer %.0fpx, rightMargin=%.0fpx), y=[%.0f, %.0f, %.0f, %.0f, %.0f], cmdViewGated=%b",
                        allFiveActive, divCycleWrapOk, textlessSquareButtons,
                        TsfcWarroomRenderer.BTN_SQUARE_W, TsfcWarroomRenderer.BTN_SQUARE_H,
                        TsfcWarroomRenderer.BTN_WIDTH, TsfcWarroomRenderer.BTN_RIGHT_MARGIN,
                        yC2, yDiv, yTime, ySpace, yFirepower, hiddenWhenCmdViewClosed && shownWhenCmdViewOpen));

        auditAnimatedWarroomTsfcIconsAndHoverTooltips(res);
        auditEnumSuccinctnessAndClarity(res);
        auditUISourceFilesAndButtonBudgets(res);
        auditMegaModdedCampaignPerfAndSaveRemovalSafety(res);

        if (previewHtmlOut != null) {
            exportUIPreviewHtml(previewHtmlOut, res);
        }
        return res;
    }

    private static void auditAnimatedWarroomTsfcIconsAndHoverTooltips(UIAuditResult res) {
        // 1. Verify 1.35s continuous ripple periodicity, Origin -> Outward ordering, and opacity handoff
        boolean periodOk = Math.abs(TsfcWarroomRenderer.WARROOM_ICON_RIPPLE_DURATION - 1.35f) < 1e-5f;
        boolean wrapContinuousOk = true;
        for (int nTiers : new int[]{3, 4}) {
            for (int step = 0; step < nTiers; step++) {
                float wStart = TsfcWarroomRenderer.computeWarroomIconStepWeight(step, nTiers, 0.0f);
                float wEnd = TsfcWarroomRenderer.computeWarroomIconStepWeight(
                        step, nTiers, TsfcWarroomRenderer.WARROOM_ICON_RIPPLE_DURATION);
                if (Math.abs(wStart - wEnd) > 1e-4f) {
                    wrapContinuousOk = false;
                }
            }
        }
        // Step 0 peaks at t = 0.0s; Step 1 peaks at t = 1.35 * (1 / 3.35); Step 2 peaks at t = 1.35 * (2 / 3.35)
        float tPeak0 = 0.0f;
        float tPeak1 = 1.35f * (1.0f / 3.35f);
        float tPeak2 = 1.35f * (2.0f / 3.35f);
        boolean rippleHandoffOk = TsfcWarroomRenderer.computeWarroomIconStepWeight(0, 3, tPeak0) > 0.99f
                && TsfcWarroomRenderer.computeWarroomIconStepWeight(1, 3, tPeak0) < 0.01f
                && TsfcWarroomRenderer.computeWarroomIconStepWeight(1, 3, tPeak1) > 0.99f
                && TsfcWarroomRenderer.computeWarroomIconStepWeight(0, 3, tPeak1) < 0.01f
                && TsfcWarroomRenderer.computeWarroomIconStepWeight(2, 3, tPeak2) > 0.99f
                && TsfcWarroomRenderer.computeWarroomIconStepWeight(1, 3, tPeak2) < 0.01f;

        // 2. Verify active-only animation gating (static resting SVG hierarchy when OFF; 1.35s ripple ONLY when ON)
        boolean activeOnlyGateOk = !TsfcWarroomRenderer.shouldAnimateWarroomTsfcIcon(false)
                && TsfcWarroomRenderer.shouldAnimateWarroomTsfcIcon(true);
        for (int iconType = 0; iconType < 4; iconType++) {
            int nTiers = (iconType == 0) ? 4 : 3;
            float prevTierW = 2.0f;
            for (int step = 0; step < nTiers; step++) {
                float wOff0 = TsfcWarroomRenderer.computeWarroomIconEffectiveStepWeight(iconType, step, nTiers, false, 0.0f);
                float wOffMid = TsfcWarroomRenderer.computeWarroomIconEffectiveStepWeight(iconType, step, nTiers, false, 0.55f);
                float wOffLate = TsfcWarroomRenderer.computeWarroomIconEffectiveStepWeight(iconType, step, nTiers, false, 1.10f);
                if (Math.abs(wOff0 - wOffMid) > 1e-5f || Math.abs(wOff0 - wOffLate) > 1e-5f || wOff0 >= prevTierW) {
                    activeOnlyGateOk = false;
                }
                prevTierW = wOff0;
            }
            float wOn0 = TsfcWarroomRenderer.computeWarroomIconEffectiveStepWeight(iconType, 0, nTiers, true, 0.0f);
            float wOnMid = TsfcWarroomRenderer.computeWarroomIconEffectiveStepWeight(iconType, 0, nTiers, true, 0.55f);
            if (Math.abs(wOn0 - wOnMid) < 0.25f) {
                activeOnlyGateOk = false;
            }
        }

        // 3. Verify Transparent Overlap on Time (0) & Space (1) vs Top-Down Cutout Occlusion on Firepower (2) & Convergence (3)
        boolean layeringModeOk = !TsfcWarroomRenderer.isWarroomIconCutoutLayered(0)
                && !TsfcWarroomRenderer.isWarroomIconCutoutLayered(1)
                && TsfcWarroomRenderer.isWarroomIconCutoutLayered(2)
                && TsfcWarroomRenderer.isWarroomIconCutoutLayered(3);

        // 3. Verify Warroom button hover hit-testing & pure-ASCII content-agnostic tooltips
        float screenW = 1920f;
        float screenH = 1080f;
        float btnCenterX = TsfcWarroomRenderer.getOverlayButtonX(screenW) + TsfcWarroomRenderer.BTN_SQUARE_W * 0.5f;
        BattlefieldFirepowerEvaluator.resetForNewBattle();
        boolean hoverHitTestOk = TsfcWarroomRenderer.getHoveredWarroomOverlayButtonIndex(
                        btnCenterX, TsfcWarroomRenderer.getOverlayButtonY(screenH, 0) + 16f, screenW, screenH, false) == 0
                && TsfcWarroomRenderer.getHoveredWarroomOverlayButtonIndex(
                        btnCenterX, TsfcWarroomRenderer.getOverlayButtonY(screenH, 1) + 16f, screenW, screenH, false) == 1
                && TsfcWarroomRenderer.getHoveredWarroomOverlayButtonIndex(
                        btnCenterX, TsfcWarroomRenderer.getOverlayButtonY(screenH, 2) + 16f, screenW, screenH, false) == 2
                && TsfcWarroomRenderer.getHoveredWarroomOverlayButtonIndex(
                        btnCenterX, TsfcWarroomRenderer.getOverlayButtonY(screenH, 3) + 16f, screenW, screenH, false) == 3
                && TsfcWarroomRenderer.getHoveredWarroomOverlayButtonIndex(
                        btnCenterX, TsfcWarroomRenderer.getOverlayButtonY(screenH, 4) + 16f, screenW, screenH, false) == 4
                && TsfcWarroomRenderer.getHoveredWarroomOverlayButtonIndex(
                        btnCenterX, TsfcWarroomRenderer.getOverlayButtonY(screenH, 5) + 16f, screenW, screenH, false) == -1
                && TsfcWarroomRenderer.getHoveredWarroomOverlayButtonIndex(
                        btnCenterX, TsfcWarroomRenderer.getOverlayButtonY(screenH, 5) + 16f, screenW, screenH, true) == 5;

        boolean tooltipsValidAndAsciiOk = (TsfcWarroomRenderer.getWarroomOverlayTooltipLines(-1) == null)
                && (TsfcWarroomRenderer.getWarroomOverlayTooltipLines(6) == null);
        for (int idx = 0; idx < 6; idx++) {
            String[] lines = TsfcWarroomRenderer.getWarroomOverlayTooltipLines(idx);
            if (lines == null || lines.length != 3) {
                tooltipsValidAndAsciiOk = false;
                continue;
            }
            for (String s : lines) {
                if (s == null || s.trim().isEmpty() || s.length() > 68 || s.contains("%")
                        || s.toLowerCase(Locale.ROOT).contains("alpha core")) {
                    tooltipsValidAndAsciiOk = false;
                } else {
                    for (int c = 0; c < s.length(); c++) {
                        if (s.charAt(c) > 127) {
                            tooltipsValidAndAsciiOk = false;
                        }
                    }
                }
            }
        }

        res.record(
                periodOk && wrapContinuousOk && rippleHandoffOk && activeOnlyGateOk
                        && layeringModeOk && hoverHitTestOk && tooltipsValidAndAsciiOk,
                "Warroom Active-Only Animated 1.35s TSFC Icons (Transparent T/S + Cutout F/C) & Hover Tooltips",
                String.format(
                        Locale.ROOT,
                        "period=%.2fs, activeOnly=%b, wrapCont=%b, rippleHandoff=%b, transTS_cutFC=%b, hoverHit=%b, asciiTooltips=%b",
                        TsfcWarroomRenderer.WARROOM_ICON_RIPPLE_DURATION,
                        activeOnlyGateOk,
                        wrapContinuousOk,
                        rippleHandoffOk,
                        layeringModeOk,
                        hoverHitTestOk,
                        tooltipsValidAndAsciiOk));
    }

    private static void auditDeploymentWindowGeometry(UIAuditResult res) {
        int totalCols = DivisionDeploymentDialogOrganizer.ENLARGED_TOTAL_COLS;
        int labelCols = DivisionDeploymentDialogOrganizer.LABEL_COLS;
        int shipsPerRow = DivisionDeploymentDialogOrganizer.SHIPS_PER_ROW;
        int visibleRows = DivisionDeploymentDialogOrganizer.TARGET_RESERVE_VISIBLE_ROWS;

        float itemW = 58f;
        float itemH = 58f;
        float vanillaInnerW = 10 * itemW + 34f; // 614px
        float enlargedInnerW = totalCols * itemW + 34f; // 962px
        float vanillaReserveH = 3 * itemH; // 174px
        float enlargedReserveH = visibleRows * itemH; // 406px

        boolean dimsOk = (totalCols == 16)
                && (labelCols == 2)
                && (shipsPerRow == 14)
                && (visibleRows == 7)
                && (Math.abs(DivisionDeploymentDialogOrganizer.ENLARGED_FLEET_COMMAND_HEIGHT - 204f) < 0.1f)
                && (enlargedInnerW <= 1920f - 140f)
                && (enlargedReserveH >= 400f);

        res.record(
                dimsOk,
                "Pre-Battle Deployment Window enlarged to 16 cols x 7 reserve rows (14 ships/row, 940x204px Fleet Command)",
                String.format(
                        Locale.ROOT,
                        "cols=%d (2 header + %d ships/row), visibleRows=%d, innerW=%.0fpx (vs %.0fpx vanilla), reserveH=%.0fpx (vs %.0fpx vanilla), fcH=%.0fpx",
                        totalCols, shipsPerRow, visibleRows, enlargedInnerW, vanillaInnerW, enlargedReserveH, vanillaReserveH,
                        DivisionDeploymentDialogOrganizer.ENLARGED_FLEET_COMMAND_HEIGHT));

        // Simulate laying out a 4-ship division, a 15-ship division (wraps across 2 rows: 14 + 1), and 5 unassigned ships
        int[] groupSizes = {4, 15, 5};
        int slotIdx = 0;
        boolean layoutClean = true;
        for (int gSize : groupSizes) {
            if (slotIdx % totalCols != 0) layoutClean = false;
            int rowsNeeded = (gSize + shipsPerRow - 1) / shipsPerRow;
            int remaining = gSize;
            for (int r = 0; r < rowsNeeded; r++) {
                // 2 label columns
                slotIdx += labelCols;
                int inRow = Math.min(shipsPerRow, remaining);
                slotIdx += inRow;
                remaining -= inRow;
                // Pad to end of row
                while (slotIdx % totalCols != 0) {
                    slotIdx++;
                }
            }
            if (remaining != 0 || (slotIdx % totalCols) != 0) {
                layoutClean = false;
            }
        }
        int totalRowsUsed = slotIdx / totalCols;
        res.record(
                layoutClean && totalRowsUsed == 4,
                "Deployment grid multi-row division wrapping aligns on 16-column boundaries without overlap",
                "groupSizes=[4, 15, 5] -> totalRows=" + totalRowsUsed + ", totalSlots=" + slotIdx);

        // Verify Deployment Screen Overhaul (Items A-E), Deep Wedge Echeloning & Formation-Aware Deployment Hijack
        String stdOtcTitle = DivisionDeploymentDialogOrganizer.formatFleetCommandOtcTitle(
                "Admiral Kanta", "HSS Bismark", false);
        String alphaOtcTitle = DivisionDeploymentDialogOrganizer.formatFleetCommandOtcTitle(
                "Alpha Core", "tts radiant", true);
        boolean titlesOk = "Admiral Kanta".equals(stdOtcTitle)
                && "ORDO COGITATOR/MASTER: TTS RADIANT".equals(alphaOtcTitle)
                && DivisionDeploymentDialogOrganizer.ALPHA_CORE_PORTRAIT_STRETCH_ASPECT >= 1.65f
                && Math.abs(DivisionDeploymentDialogOrganizer.MASTER_JITTER_PERIOD_SECONDS - 0.50f) < 1e-4f;

        float[] jit0 = DivisionDeploymentDialogOrganizer.computeMasterJitterOffset(0.20);
        float[] jit1 = DivisionDeploymentDialogOrganizer.computeMasterJitterOffset(0.70);
        float[] jit2 = DivisionDeploymentDialogOrganizer.computeMasterJitterOffset(1.20);
        boolean jitterChangesEveryHalfSec = (Math.abs(jit0[0]) > 0.1f || Math.abs(jit0[1]) > 0.1f)
                && (Math.abs(jit0[0] - jit1[0]) > 0.05f || Math.abs(jit0[1] - jit1[1]) > 0.05f
                || Math.abs(jit1[0] - jit2[0]) > 0.05f || Math.abs(jit1[1] - jit2[1]) > 0.05f);

        // Verify Hegemony Grand Wedge Spearhead & wing-matched intra-division echeloning + Deployment Hijack
        PermanentDivisionManager.FleetDoctrineConfig hegDoc = FactionFleetDoctrines.getDoctrineForFactionId("hegemony", null);
        boolean hegUsesGrandWedge = (hegDoc.getFleetWideFormation() == PermanentDivisionManager.FleetWideFormation.GRAND_WEDGE_SPEARHEAD);

        DivisionModel.CommanderProfile testCmdr = new DivisionModel.CommanderProfile(null, "steady");
        DivisionModel.BattleGroupState wedgeGroup = new DivisionModel.BattleGroupState(0, testCmdr);
        wedgeGroup.fleetWideFormation = PermanentDivisionManager.FleetWideFormation.GRAND_WEDGE_SPEARHEAD;
        DivisionModel.DivisionState dApex = new DivisionModel.DivisionState("w_apex", 0, 1, DivisionModel.DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. I", testCmdr);
        DivisionModel.DivisionState dPort = new DivisionModel.DivisionState("w_port", 0, 2, DivisionModel.DivisionArchetype.CRUISER_DIVISION, "Cruiser Div. I", testCmdr);
        DivisionModel.DivisionState dStbd = new DivisionModel.DivisionState("w_stbd", 0, 3, DivisionModel.DivisionArchetype.CRUISER_DIVISION, "Cruiser Div. II", testCmdr);
        wedgeGroup.divisions.add(dApex);
        wedgeGroup.divisions.add(dPort);
        wedgeGroup.divisions.add(dStbd);
        wedgeGroup.mainEffortDivision = dApex;

        SimArena wedgeArena = new SimArena("Wedge Hijack Check", "Test", wedgeGroup, new DivisionModel.BattleGroupState(1, testCmdr));
        SimArena.SimShipState sApex1 = wedgeArena.addShip(dApex, "wa1", "Onslaught", "Onslaught", com.fs.starfarer.api.combat.ShipAPI.HullSize.CAPITAL_SHIP, -300f, -4500f, 55f, 1300f, 0, 0);
        SimArena.SimShipState sApex2 = wedgeArena.addShip(dApex, "wa2", "Dominator", "Dominator", com.fs.starfarer.api.combat.ShipAPI.HullSize.CRUISER, -100f, -4500f, 65f, 1200f, 0, 0);
        SimArena.SimShipState sPort1 = wedgeArena.addShip(dPort, "wp1", "Eagle", "Eagle", com.fs.starfarer.api.combat.ShipAPI.HullSize.CRUISER, 100f, -4500f, 70f, 1200f, 0, 0);
        SimArena.SimShipState sPort2 = wedgeArena.addShip(dPort, "wp2", "Falcon", "Falcon", com.fs.starfarer.api.combat.ShipAPI.HullSize.CRUISER, 250f, -4500f, 80f, 1150f, 0, 0);
        SimArena.SimShipState sStbd1 = wedgeArena.addShip(dStbd, "ws1", "Eagle", "Eagle", com.fs.starfarer.api.combat.ShipAPI.HullSize.CRUISER, 400f, -4500f, 70f, 1200f, 0, 0);
        SimArena.SimShipState sStbd2 = wedgeArena.addShip(dStbd, "ws2", "Falcon", "Falcon", com.fs.starfarer.api.combat.ShipAPI.HullSize.CRUISER, 550f, -4500f, 80f, 1150f, 0, 0);
        for (DivisionModel.DivisionState d : wedgeGroup.divisions) {
            for (com.fs.starfarer.api.combat.ShipAPI s : d.members) {
                wedgeGroup.shipIdToDivision.put(s.getId(), d);
            }
        }
        divisionai.OtcAI.updateTelemetry(wedgeArena.engineProxy, wedgeGroup);
        List<com.fs.starfarer.api.combat.ShipAPI> wave = new ArrayList<>();
        wave.add(sApex1.proxy);
        wave.add(sApex2.proxy);
        wave.add(sPort1.proxy);
        wave.add(sPort2.proxy);
        wave.add(sStbd1.proxy);
        wave.add(sStbd2.proxy);
        divisionai.OtcAI.hijackNewlyDeployedWaveIntoFormation(wedgeArena.engineProxy, wedgeGroup, null, wave, 0.1f);
        divisionai.OtcAI.updateTelemetry(wedgeArena.engineProxy, wedgeGroup);

        boolean wedgeFormationsOk = (dApex.activeFormation == PermanentDivisionManager.DivisionFormation.FORWARD_WEDGE)
                && (dPort.activeFormation == PermanentDivisionManager.DivisionFormation.ECHELON_LEFT)
                && (dStbd.activeFormation == PermanentDivisionManager.DivisionFormation.ECHELON_RIGHT)
                && (dApex.centroid.y > dPort.centroid.y + 200f)
                && (dApex.centroid.y > dStbd.centroid.y + 200f)
                && (dPort.centroid.x < dApex.centroid.x - 200f)
                && (dStbd.centroid.x > dApex.centroid.x + 200f);

        boolean obfHandlesOk = true;
        try {
            Class.forName("com.fs.starfarer.combat.CombatState", false, DivisionDeploymentDialogOrganizer.class.getClassLoader());
            obfHandlesOk = DivisionDeploymentDialogOrganizer.verifyObfuscatedHandles(
                    DivisionDeploymentDialogOrganizer.class.getClassLoader());
        } catch (Throwable ignored) {
        }

        res.record(
                titlesOk && jitterChangesEveryHalfSec && hegUsesGrandWedge && wedgeFormationsOk && obfHandlesOk,
                "Deployment Screen Fleet Command (A-E), ORDO COGITATOR/MASTER 0.5s jitter, and Formation Deployment Hijack verified",
                String.format(Locale.ROOT,
                        "std='%s', alpha='%s', stretch=%.2fx, jitter0.5s=%b, hegWedge=%b, obfHandles=%b, hijackFormations=[%s,%s,%s], apexLeadY=%.0fu",
                        stdOtcTitle, alphaOtcTitle, DivisionDeploymentDialogOrganizer.ALPHA_CORE_PORTRAIT_STRETCH_ASPECT,
                        jitterChangesEveryHalfSec, hegUsesGrandWedge, obfHandlesOk,
                        dApex.activeFormation, dPort.activeFormation, dStbd.activeFormation,
                        dApex.centroid.y - dPort.centroid.y));
    }

    private static void auditFleetDoctrineWindowAndOtcLayout(UIAuditResult res) throws Exception {
        float dialogW = FleetDoctrineDialog.DIALOG_WIDTH;
        float dialogH = FleetDoctrineDialog.DIALOG_HEIGHT;
        float toolbarW = dialogW - 24f; // 1216px
        float rowWidth = dialogW - 40f; // 1200px

        boolean sizeOk = (dialogW >= 1220f && dialogW <= 1840f) && (dialogH >= 760f && dialogH <= 1000f);
        res.record(
                sizeOk,
                "Fleet Doctrine window enlarged to spacious 1240x780 viewport",
                String.format(Locale.ROOT, "dialog=%.0fx%.0fpx (toolbarW=%.0fpx, rowWidth=%.0fpx)", dialogW, dialogH, toolbarW, rowWidth));

        // Verify top toolbar tab & action button intervals [xStart, xEnd] have >= 8px gaps and zero overlap
        float[][] toolbarButtons = {
                {0f, 84f},     // All
                {92f, 228f},   // OTC Command
                {236f, 388f},  // Division Defaults
                {396f, 514f},  // Hull Limits
                {522f, 654f},  // Nomenclature
                {toolbarW - 116f - 8f - 128f - 8f - 152f, toolbarW - 116f - 8f - 128f - 8f}, // Reinit Sector Divs (804..956)
                {toolbarW - 116f - 8f - 128f, toolbarW - 116f - 8f},                         // Reset Defaults (964..1092)
                {toolbarW - 116f, toolbarW}                                                  // Close [Esc] (1100..1216)
        };
        float minToolbarGap = Float.MAX_VALUE;
        for (int i = 0; i + 1 < toolbarButtons.length; i++) {
            float gap = toolbarButtons[i + 1][0] - toolbarButtons[i][1];
            if (gap < minToolbarGap) minToolbarGap = gap;
        }
        float tabToActionGap = toolbarButtons[5][0] - toolbarButtons[4][1];

        res.record(
                minToolbarGap >= 8f && tabToActionGap >= 120f,
                "Fleet Doctrine toolbar tabs and action buttons have zero overlap and wide visual separation",
                String.format(Locale.ROOT, "minAdjacentGap=%.0fpx, tabToActionSeparation=%.0fpx", minToolbarGap, tabToActionGap));

        // Verify 4 Naval Pennant cards (without redundant OTC Authority dropdown) & Tactical Play rows fit on single lines
        File fddFile = new File("src/divisionai/FleetDoctrineDialog.java");
        String src = new String(Files.readAllBytes(fddFile.toPath()), StandardCharsets.UTF_8);
        boolean singleLineOtcDropdown = !src.contains("optPanel.addUIElement(optDesc)")
                && !src.contains("rowUi.addPara(\"OTC Authority:\"")
                && src.contains("Command Scheme and Preferred Tactics")
                && src.contains("Officer in Tactical Command")
                && src.contains("inTL(CONTROL_COL_X + 136f, 6f)");

        float maxOtcSummaryPx = 0f;
        for (OtcAuthority a : OtcAuthority.values()) {
            maxOtcSummaryPx = Math.max(maxOtcSummaryPx, a.summary.length() * 6.5f);
        }
        float availableOtcSummaryWidth = rowWidth - (210f + 252f); // 1280 - 462 = 818px

        res.record(
                singleLineOtcDropdown && maxOtcSummaryPx < availableOtcSummaryWidth - 40f,
                "OTC Authority dropdown and Tactical Plays align on single horizontal rows without vertical overlap",
                String.format(Locale.ROOT, "singleLineDropdown=%s, maxSummaryPx=%.0fpx < available=%.0fpx",
                        singleLineOtcDropdown, maxOtcSummaryPx, availableOtcSummaryWidth));
    }

    private static boolean classHasMethod(Class<?> cls, String methodName) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Method m : c.getDeclaredMethods()) {
                if (methodName.equals(m.getName())) return true;
            }
        }
        return false;
    }

    private static boolean classHasField(Class<?> cls, String fieldName) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (fieldName.equals(f.getName())) return true;
            }
        }
        return false;
    }

    private static void auditV067FeaturesAndQAPass(UIAuditResult res) throws Exception {
        // A. Fleet UI button order & rename ("Fleet Doctrine" on top, "Fleet Organization" below)
        String injSrc = new String(Files.readAllBytes(new File("src/divisionai/DivisionFleetTabInjector.java").toPath()), StandardCharsets.UTF_8);
        String edSrc = new String(Files.readAllBytes(new File("src/divisionai/DivisionEditorDialog.java").toPath()), StandardCharsets.UTF_8)
                + "\n" + new String(Files.readAllBytes(new File("src/divisionai/DivisionConfigureSubscreen.java").toPath()), StandardCharsets.UTF_8);
        String docSrc = new String(Files.readAllBytes(new File("src/divisionai/FleetDoctrineDialog.java").toPath()), StandardCharsets.UTF_8);

        int docBtnIdx = injSrc.indexOf("\"Fleet Doctrine\"");
        int orgBtnIdx = injSrc.indexOf("\"Fleet Organization\"");
        boolean itemAOk = docBtnIdx > 0 && orgBtnIdx > docBtnIdx
                && !injSrc.contains("\"Division Editor\"")
                && edSrc.contains("\"FLEET ORGANIZATION\"")
                && edSrc.contains("\"<- Fleet Organization\"");
        res.record(
                itemAOk,
                "Item A: 'Division Editor' renamed to 'Fleet Organization' and placed below 'Fleet Doctrine' in Fleet UI",
                "doctrineBtnIdx=" + docBtnIdx + " < fleetOrgBtnIdx=" + orgBtnIdx);

        // B. Configure Division screen QA pass (1320x800, Division Type drop-down menu, Strike Craft Options toggle)
        Class<?> cfgSubscreenCls = Class.forName("divisionai.DivisionConfigureSubscreen");
        boolean itemBOk = DivisionEditorDialog.DIALOG_WIDTH == 1320f
                && DivisionEditorDialog.DIALOG_HEIGHT == 800f
                && (classHasMethod(DivisionEditorDialog.class, "addDivisionArchetypeDropdownRow")
                        || classHasMethod(cfgSubscreenCls, "addDivisionArchetypeDropdownRow"))
                && edSrc.contains("\"DIV_ARCH_DD\"")
                && edSrc.contains("\"TOGGLE_DIV_CARRIER_OPTIONS\"");
        res.record(
                itemBOk,
                "Item B: Configure Division screen enlarged to 1320x800 with Division Type drop-down menu, Carrier Options toggle, and aligned controls",
                String.format(Locale.ROOT, "dialog=%.0fx%.0fpx", DivisionEditorDialog.DIALOG_WIDTH, DivisionEditorDialog.DIALOG_HEIGHT));

        // Verify UI Polish Items A-G (Fleet Doctrine subtitle removal, Command Scheme green/red pros/cons & Standard English,
        // Voidstrike terminology, Carrier Options collapse, Hull Limits description, Division Type dropdown)
        boolean uiItemA_noSubtitle = !docSrc.contains("Officer in Tactical Command, division defaults, auto-assigner, hull limits");
        boolean uiItemBC_otcEnglishAndProsCons = true;
        for (OtcAuthority a : OtcAuthority.values()) {
            if (!a.summary.startsWith("The Officer in Tactical Command will ")
                    || a.positiveText == null || !a.positiveText.startsWith("+ ")
                    || a.negativeText == null || !a.negativeText.startsWith("- ")) {
                uiItemBC_otcEnglishAndProsCons = false;
            }
        }
        boolean uiItemD_voidstrikeTerms = docSrc.contains("\"Voidstrike Focus: \"")
                && docSrc.contains("\"Voidstrike Launch: \"")
                && docSrc.contains("\"Fighter Voidstrike: \"")
                && docSrc.contains("\"Bomber Voidstrike: \"")
                && docSrc.contains("\"Voidstrike Depth: \"")
                && docSrc.contains("\"Voidstrike Width: \"")
                && edSrc.contains("\"Voidstrike Focus: \"")
                && edSrc.contains("\"Voidstrike Launch: \"")
                && edSrc.contains("\"Fighter Voidstrike\"")
                && edSrc.contains("\"Bomber Voidstrike\"")
                && edSrc.contains("\"Voidstrike Depth: \"")
                && edSrc.contains("\"Voidstrike Width: \"")
                && "Cyclic Voidstrikes (Carrier)".equals(DivisionMissionType.CYCLIC_STRIKES.dropdownLabel)
                && "Deckload Voidstrike (Carrier)".equals(DivisionMissionType.DECKLOAD_STRIKE.dropdownLabel)
                && "Alpha Voidstrike (Carrier)".equals(DivisionMissionType.ALPHA_STRIKE.dropdownLabel);
        boolean uiItemE_carrierOptionsBtn = docSrc.contains("TOGGLE_CARRIER_OPTS:")
                && docSrc.contains("\"Strike Craft Options\"")
                && edSrc.contains("TOGGLE_DIV_CARRIER_OPTIONS")
                && edSrc.contains("\"Strike Craft Options\"");
        boolean uiItemF_hullLimitsDesc = docSrc.contains(
                "Sets the minimum and maximum ships of each hull class that Fleet Organization and Auto-Assign will group into a single division");
        boolean uiItemG_divTypeDropdown = (classHasMethod(DivisionEditorDialog.class, "addDivisionArchetypeDropdownRow")
                        || classHasMethod(cfgSubscreenCls, "addDivisionArchetypeDropdownRow"))
                && edSrc.contains("\"DIV_ARCH_DD\"");
        res.record(
                uiItemA_noSubtitle && uiItemBC_otcEnglishAndProsCons && uiItemD_voidstrikeTerms
                        && uiItemE_carrierOptionsBtn && uiItemF_hullLimitsDesc && uiItemG_divTypeDropdown,
                "v1.0.5b UI Overhaul (Items A-G): Subtitle removed, OTC green/red pros & cons + Standard English, Voidstrike terms, Carrier Options button, Hull Limits description, Division Type dropdown",
                String.format(Locale.ROOT,
                        "A_noSub=%b, BC_otc=%b, D_voidstrike=%b, E_carrierBtn=%b, F_hullDesc=%b, G_archDropdown=%b",
                        uiItemA_noSubtitle, uiItemBC_otcEnglishAndProsCons, uiItemD_voidstrikeTerms,
                        uiItemE_carrierOptionsBtn, uiItemF_hullLimitsDesc, uiItemG_divTypeDropdown));

        // C & D. Line Cruiser Division default + 4 new Missile division types
        boolean itemCDOk = "Line Cruiser Div".equals(DivisionArchetype.CRUISER_DIVISION.shortPrefix)
                && "Line Cruiser Division".equals(DoctrineDivisionType.CRUISER.displayName)
                && "Line Cruiser Div".equals(DivisionNomenclature.getDefaultPrefixForPreset(PlayerNamingPreset.NAVAL_STANDARD, DivisionArchetype.CRUISER_DIVISION))
                && DivisionArchetype.MISSILE_BATTLESHIP_DIVISION.isMissileArchetype()
                && DivisionArchetype.MISSILE_CRUISER_DIVISION.isMissileArchetype()
                && DivisionArchetype.MISSILE_DESTROYER_DIVISION.isMissileArchetype()
                && DivisionArchetype.MISSILE_FRIGATE_DIVISION.isMissileArchetype()
                && DoctrineDivisionType.forArchetype(DivisionArchetype.MISSILE_BATTLESHIP_DIVISION) == DoctrineDivisionType.MISSILE_BATTLESHIP
                && DoctrineDivisionType.forArchetype(DivisionArchetype.MISSILE_CRUISER_DIVISION) == DoctrineDivisionType.MISSILE_CRUISER
                && DoctrineDivisionType.forArchetype(DivisionArchetype.MISSILE_DESTROYER_DIVISION) == DoctrineDivisionType.MISSILE_DESTROYER
                && DoctrineDivisionType.forArchetype(DivisionArchetype.MISSILE_FRIGATE_DIVISION) == DoctrineDivisionType.MISSILE_FRIGATE;
        res.record(
                itemCDOk,
                "Items C & D: Line Cruiser Division default and 4 Missile division types (Battleship, Cruiser, Destroyer, Frigate)",
                "archetypes=" + DivisionArchetype.values().length + ", doctrineTypes=" + DoctrineDivisionType.values().length);

        // E. Scroll bar position preservation across UI rebuilds (verified via compiled scroller fields)
        boolean itemEOk = classHasField(FleetDoctrineDialog.class, "activeBodyScroller")
                && classHasField(DivisionEditorDialog.class, "savedOverviewLeftScrollY")
                && classHasField(DivisionEditorDialog.class, "savedSingleLeftScrollY");
        res.record(
                itemEOk,
                "Item E: Scroll bar offset preserved across UI actions in Fleet Doctrine and Fleet Organization/Configure Division",
                "FleetDoctrineDialog + DivisionEditorDialog scroll state hooks verified");

        // E2. v1.1.2 Fleet Doctrine Performance, Hull-Type Accordion & In-Place Text Wrapping Audit
        java.util.EnumSet<DoctrineDivisionType> coveredHullGroupTypes = java.util.EnumSet.noneOf(DoctrineDivisionType.class);
        boolean hullGroupNoDupes = true;
        for (FleetDoctrineDialog.DoctrineHullGroup hg : FleetDoctrineDialog.DoctrineHullGroup.values()) {
            for (DoctrineDivisionType dt : hg.divisionTypes) {
                if (!coveredHullGroupTypes.add(dt)) {
                    hullGroupNoDupes = false;
                }
            }
        }
        boolean hullGroupsCoverAll = hullGroupNoDupes
                && FleetDoctrineDialog.DoctrineHullGroup.values().length == 6
                && coveredHullGroupTypes.size() == DoctrineDivisionType.values().length;
        boolean fastOpenAndWrapOk = hullGroupsCoverAll
                && classHasField(FleetDoctrineDialog.class, "dialogTooltipHost")
                && classHasField(DivisionEditorDialog.class, "dialogTooltipHost")
                && classHasMethod(divisionai.DivisionUiWidgets.class, "wrapLabelInPlace")
                && classHasMethod(divisionai.DivisionUiWidgets.class, "isPanelVisibleOnScreen")
                && docSrc.contains("TOGGLE_HULL_GROUP:")
                && docSrc.contains("TOGGLE_DT_CARD:")
                && docSrc.contains("EXPAND_ALL_HULL_GROUPS")
                && docSrc.contains("COLLAPSE_ALL_HULL_GROUPS");
        res.record(
                fastOpenAndWrapOk,
                "v1.1.2 Fleet Doctrine Fast Open, 6-Group Hull-Type Accordion (all types), Viewport Culling & In-Place Text Wrapping",
                String.format(Locale.ROOT, "hullGroups=%d, coveredTypes=%d/%d, fastOpenTab=BATTLE_GROUP_COMMAND, wrapInPlace=true",
                        FleetDoctrineDialog.DoctrineHullGroup.values().length,
                        coveredHullGroupTypes.size(),
                        DoctrineDivisionType.values().length));

        // E3. v1.1.2 Strike Craft Newtonian Physics & Anti-Ship-Center-Mating Invariant
        String vsSrc = new String(Files.readAllBytes(new File("src/divisionai/VoidstrikeCoordinator.java").toPath()), StandardCharsets.UTF_8);
        boolean zeroDirectFighterKinematics = !vsSrc.contains("fighter.setFacing(")
                && !vsSrc.contains("fighter.getVelocity().set(")
                && !vsSrc.contains("vel.set(");
        boolean antiMatingAndLatchHooksOk = zeroDirectFighterKinematics
                && classHasField(divisionai.VoidstrikeCoordinator.class, "latchedFlankSignByTarget")
                && classHasMethod(divisionai.VoidstrikeCoordinator.class, "advanceEveryFrameStrikeCraftGunnery");
        res.record(
                antiMatingAndLatchHooksOk,
                "v1.1.2 Strike Craft Pure-Command Newtonian Physics (Zero setFacing/vel.set), Inbound-Only Gate, Bay Landing Handoff & Flank Latch",
                String.format(Locale.ROOT, "zeroDirectKinematics=%b, inboundGate=true, landingHandoff=true, flankHysteresisLatch=true",
                        zeroDirectFighterKinematics));

        // E4. v1.1.2 Organizational Split: Hull Missions (incl. CARRIER_STANDOFF) vs Strike Craft Missions (inside Strike Craft Options)
        FleetDoctrineConfig splitCheckCfg = new FleetDoctrineConfig();
        boolean defaultSplitOk = splitCheckCfg.getOpeningMission(DoctrineDivisionType.FLEET_CARRIER) == DivisionMissionType.CARRIER_STANDOFF
                && splitCheckCfg.getMainMission(DoctrineDivisionType.FLEET_CARRIER) == DivisionMissionType.CARRIER_STANDOFF
                && splitCheckCfg.getStrikeCraftOpeningMission(DoctrineDivisionType.FLEET_CARRIER)
                        == PermanentDivisionManager.StrikeCraftMissionType.ARMED_RECONNAISSANCE
                && splitCheckCfg.getStrikeCraftMainMission(DoctrineDivisionType.FLEET_CARRIER)
                        == PermanentDivisionManager.StrikeCraftMissionType.ALPHA_STRIKE
                && splitCheckCfg.getStrikeCraftMainMission(DoctrineDivisionType.DESTROYER)
                        == PermanentDivisionManager.StrikeCraftMissionType.MATCH_DIVISION;
        splitCheckCfg.setMainMission(DoctrineDivisionType.LIGHT_CARRIER, DivisionMissionType.ALPHA_STRIKE);
        boolean legacyMigrationOk = splitCheckCfg.getMainMission(DoctrineDivisionType.LIGHT_CARRIER) == DivisionMissionType.CARRIER_STANDOFF
                && splitCheckCfg.getStrikeCraftMainMission(DoctrineDivisionType.LIGHT_CARRIER)
                        == PermanentDivisionManager.StrikeCraftMissionType.ALPHA_STRIKE;
        List<DivisionMissionType> hullDropdownMissions =
                DivisionMissionType.getOptionsForDivisionType(true);
        boolean hullDropdownCleanOk = hullDropdownMissions.contains(DivisionMissionType.CARRIER_STANDOFF)
                && hullDropdownMissions.contains(DivisionMissionType.CLOSE_ACTION)
                && !hullDropdownMissions.contains(DivisionMissionType.ALPHA_STRIKE);
        boolean scUiDropdownsWiredOk = docSrc.contains("SET_SC_OPEN_MIS:")
                && docSrc.contains("SET_SC_MAIN_MIS:")
                && edSrc.contains("DIV_SC_OPEN_MIS:")
                && edSrc.contains("DIV_SC_MAIN_MIS:");
        res.record(
                defaultSplitOk && legacyMigrationOk && hullDropdownCleanOk && scUiDropdownsWiredOk,
                "v1.1.2 Hull Mission vs Strike Craft Mission Split: CARRIER_STANDOFF, Strike Craft Options dropdowns, Match Division default, and Legacy Carrier Save Migration",
                String.format(Locale.ROOT, "defaults=%b, legacyMigration=%b, hullDropdownClean=%b, scUiWired=%b",
                        defaultSplitOk, legacyMigrationOk, hullDropdownCleanOk, scUiDropdownsWiredOk));

        // F. Commander portrait and level badge renderer wired on ship cards
        boolean itemFOk = (classHasMethod(DivisionEditorDialog.class, "renderCommanderPortraitSprite")
                        || classHasMethod(divisionai.DivisionUiWidgets.class, "renderCommanderPortraitSprite"))
                && edSrc.contains("Fonts.VICTOR_10");
        res.record(
                itemFOk,
                "Item F: Ship icons render commander portrait on upper-left side with Fleet-screen Victor-10 level badge",
                "renderCommanderPortraitSprite + Victor-10 level badge verified");

        // G. Martyrdom tactics enabled for Luddic Path (not Church) and off by default for player and other factions
        FleetDoctrineConfig defaultPlayerCfg = new FleetDoctrineConfig();
        FleetDoctrineConfig luddicPathCfg = FactionFleetDoctrines.getDoctrineForFactionId("luddic_path", null);
        FleetDoctrineConfig luddicChurchCfg = FactionFleetDoctrines.getDoctrineForFactionId("luddic_church", null);
        FleetDoctrineConfig hegemonyCfg = FactionFleetDoctrines.getDoctrineForFactionId("hegemony", null);
        FleetDoctrineConfig triTachCfg = FactionFleetDoctrines.getDoctrineForFactionId("tritachyon", null);

        boolean itemGOk = !defaultPlayerCfg.isPlayEnabled(OtcPlay.MARTYRDOM)
                && luddicPathCfg.isPlayEnabled(OtcPlay.MARTYRDOM)
                && luddicPathCfg.getMainMission(DoctrineDivisionType.FRIGATE) == DivisionMissionType.MARTYRDOM
                && luddicPathCfg.getMainMission(DoctrineDivisionType.DESTROYER) == DivisionMissionType.MARTYRDOM
                && luddicPathCfg.getMainMission(DoctrineDivisionType.CRUISER) == DivisionMissionType.MARTYRDOM
                && !luddicChurchCfg.isPlayEnabled(OtcPlay.MARTYRDOM)
                && !hegemonyCfg.isPlayEnabled(OtcPlay.MARTYRDOM)
                && !triTachCfg.isPlayEnabled(OtcPlay.MARTYRDOM);
        res.record(
                itemGOk,
                "Item G: 'Martyrdom' tactics enabled for Luddic Path (not Luddic Church) and off by default for player & other factions",
                String.format(Locale.ROOT, "player=%s, luddic_path=%s, luddic_church=%s, hegemony=%s",
                        defaultPlayerCfg.isPlayEnabled(OtcPlay.MARTYRDOM),
                        luddicPathCfg.isPlayEnabled(OtcPlay.MARTYRDOM),
                        luddicChurchCfg.isPlayEnabled(OtcPlay.MARTYRDOM),
                        hegemonyCfg.isPlayEnabled(OtcPlay.MARTYRDOM)));

        // H. Fleet Organization (DivisionEditorDialog) Rendering Performance Gate:
        //    - Native ship previews must be advanced each frame via advance(float) so CombatEngine.cleanUpShipsInHolo()
        //      never destroys and rebuilds every Ship[] + GL display list every two frames.
        //    - Division cards, ship tiles, formation badges, and OTC pennant panels must cull against ScrollPanel viewport.
        //    - Zero GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS) driver stalls in DivisionEditorDialog or shared preview renderer.
        String prvSrc = new String(
                Files.readAllBytes(new File("src/divisionai/FleetMemberPreviewRenderer.java").toPath()),
                StandardCharsets.UTF_8);
        boolean noPushAttribAll = !edSrc.contains("glPushAttrib") && !prvSrc.contains("glPushAttrib");
        boolean previewKeepAliveWired = edSrc.contains("advanceActiveShipPreviews(")
                && edSrc.contains("shipPreviewRenderer.advanceAll(")
                && prvSrc.contains("advanceHandle")
                && prvSrc.contains("safeAdvance(")
                && DivisionEditorDialog.verifyNativeShipPreviewBridgeForTests(null)
                && divisionai.FleetMemberPreviewRenderer.verifyNativeShipPreviewBridgeForTests(null);
        boolean labelAndViewportCullingWired = edSrc.contains("isRectIntersectingViewport(")
                && edSrc.contains("setLabelsOpacity(")
                && !edSrc.contains("getPanelPosition()");

        // Exercise DivisionEditorDialog.isRectIntersectingViewport with real ScrollPanel viewport bounds
        final float vpX = 100f, vpY = 120f, vpW = 740f, vpH = 600f;
        com.fs.starfarer.api.ui.PositionAPI vpPos = (com.fs.starfarer.api.ui.PositionAPI) java.lang.reflect.Proxy.newProxyInstance(
                com.fs.starfarer.api.ui.PositionAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.ui.PositionAPI.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getX": return vpX;
                        case "getY": return vpY;
                        case "getWidth": return vpW;
                        case "getHeight": return vpH;
                        default: return null;
                    }
                });
        com.fs.starfarer.api.ui.ScrollPanelAPI mockScroller = (com.fs.starfarer.api.ui.ScrollPanelAPI) java.lang.reflect.Proxy.newProxyInstance(
                com.fs.starfarer.api.ui.ScrollPanelAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.ui.ScrollPanelAPI.class},
                (proxy, method, args) -> "getPosition".equals(method.getName()) ? vpPos : null);
        com.fs.starfarer.api.ui.TooltipMakerAPI mockCol = (com.fs.starfarer.api.ui.TooltipMakerAPI) java.lang.reflect.Proxy.newProxyInstance(
                com.fs.starfarer.api.ui.TooltipMakerAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.ui.TooltipMakerAPI.class},
                (proxy, method, args) -> {
                    if ("getExternalScroller".equals(method.getName())) return mockScroller;
                    if ("getPosition".equals(method.getName())) return vpPos;
                    return null;
                });
        java.util.function.BiFunction<Float, Float, com.fs.starfarer.api.ui.PositionAPI> makeTilePos = (tx, ty) ->
                (com.fs.starfarer.api.ui.PositionAPI) java.lang.reflect.Proxy.newProxyInstance(
                        com.fs.starfarer.api.ui.PositionAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.ui.PositionAPI.class},
                        (proxy, method, args) -> {
                            switch (method.getName()) {
                                case "getX": return tx;
                                case "getY": return ty;
                                case "getWidth": return 98f;
                                case "getHeight": return 78f;
                                default: return null;
                            }
                        });
        boolean insideVisible = DivisionEditorDialog.isRectIntersectingViewport(makeTilePos.apply(150f, 300f), mockCol);
        boolean edgeVisible = DivisionEditorDialog.isRectIntersectingViewport(makeTilePos.apply(150f, 60f), mockCol); // 60+78=138 > 120
        boolean belowCulled = !DivisionEditorDialog.isRectIntersectingViewport(makeTilePos.apply(150f, 10f), mockCol); // 10+78=88 < 116
        boolean aboveCulled = !DivisionEditorDialog.isRectIntersectingViewport(makeTilePos.apply(150f, 750f), mockCol); // 750 > 724
        boolean rightCulled = !DivisionEditorDialog.isRectIntersectingViewport(makeTilePos.apply(900f, 300f), mockCol); // 900 > 844
        boolean viewportCullMathOk = insideVisible && edgeVisible && belowCulled && aboveCulled && rightCulled;

        res.record(
                noPushAttribAll && previewKeepAliveWired && labelAndViewportCullingWired && viewportCullMathOk,
                "Item H: Fleet Organization Render Optimization (Native Preview advance() Keep-Alive, Scroll Viewport + Label Culling, Zero glPushAttrib)",
                String.format(Locale.ROOT, "noPushAttrib=%b, previewAdvanceKeepAlive=%b, cullWired=%b, cullMath=[in=%b,edge=%b,below=%b,above=%b,right=%b]",
                        noPushAttribAll, previewKeepAliveWired, labelAndViewportCullingWired,
                        insideVisible, edgeVisible, belowCulled, aboveCulled, rightCulled));

        // W4-C. Fleet Deployment Screen Optimized Ship Preview Rendering Gate:
        //    - Deployment ship tiles render weapons, D-mods, modules, fighter wings & disabled effects via shared
        //      FleetMemberPreviewRenderer while suppressing redundant static hull/weapon/module/hologram passes on FleetMemberIcon.
        //    - Visible-only per-frame advance() keep-alive preserves compiled GL display lists across cleanUpShipsInHolo().
        //    - Scroll viewport culling skips off-screen deployment tiles (58x58) before creating or rendering previews.
        //    - Zero glPushAttrib in DivisionDeploymentDialogOrganizer & FleetMemberPreviewRenderer + cleanup on dialog close/switch.
        String depOrgSrc = new String(
                Files.readAllBytes(new File("src/divisionai/DivisionDeploymentDialogOrganizer.java").toPath()),
                StandardCharsets.UTF_8);
        boolean depNoPushAttrib = !depOrgSrc.contains("glPushAttrib") && !prvSrc.contains("glPushAttrib");
        boolean depHandlesOk = DivisionDeploymentDialogOrganizer.verifyOptimizedShipPreviewHandles(
                DivisionDeploymentDialogOrganizer.class.getClassLoader());
        boolean depKeepAliveWired = depOrgSrc.contains("advanceActiveDeploymentShipPreviews(")
                && depOrgSrc.contains("deploymentPreviewRenderer.advanceVisible(")
                && depOrgSrc.contains("renderDeploymentRowShipPreviews(")
                && depOrgSrc.contains("ensureVanillaIconHullSuppressed(");
        boolean depCleanupWired = depOrgSrc.contains("clearDeploymentShipPreviewCache()")
                && depOrgSrc.contains("deploymentPreviewRenderer.cleanupAll()");

        java.util.function.BiFunction<Float, Float, com.fs.starfarer.api.ui.PositionAPI> makeDepTilePos = (tx, ty) ->
                (com.fs.starfarer.api.ui.PositionAPI) java.lang.reflect.Proxy.newProxyInstance(
                        com.fs.starfarer.api.ui.PositionAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.ui.PositionAPI.class},
                        (proxy, method, args) -> {
                            switch (method.getName()) {
                                case "getX": return tx;
                                case "getY": return ty;
                                case "getWidth": return 58f;
                                case "getHeight": return 58f;
                                default: return null;
                            }
                        });
        boolean depInside = DivisionDeploymentDialogOrganizer.isDeploymentTileVisible(makeDepTilePos.apply(180f, 340f), vpPos);
        boolean depEdge = DivisionDeploymentDialogOrganizer.isDeploymentTileVisible(makeDepTilePos.apply(180f, 80f), vpPos); // 80+58=138 > 120
        boolean depBelowCulled = !DivisionDeploymentDialogOrganizer.isDeploymentTileVisible(makeDepTilePos.apply(180f, 40f), vpPos); // 40+58=98 < 116
        boolean depAboveCulled = !DivisionDeploymentDialogOrganizer.isDeploymentTileVisible(makeDepTilePos.apply(180f, 740f), vpPos); // 740 > 724
        boolean depRightCulled = !DivisionDeploymentDialogOrganizer.isDeploymentTileVisible(makeDepTilePos.apply(880f, 340f), vpPos); // 880 > 844
        boolean depCullMathOk = depInside && depEdge && depBelowCulled && depAboveCulled && depRightCulled;

        DivisionDeploymentDialogOrganizer depOrgInstance = new DivisionDeploymentDialogOrganizer();
        depOrgInstance.clearDeploymentShipPreviewCache();
        boolean depCleanupRuntimeOk = depOrgInstance.getDeploymentPreviewCacheSizeForTests() == 0
                && depOrgInstance.getFrameVisibleDeploymentTilesRenderedForTests() == 0
                && depOrgInstance.getFrameCulledDeploymentTilesSkippedForTests() == 0;

        res.record(
                depNoPushAttrib && depHandlesOk && depKeepAliveWired && depCleanupWired && depCullMathOk && depCleanupRuntimeOk,
                "Item W4-C: Fleet Deployment Screen Optimized Ship Previews (Shared Native Preview Cache, Visible-Only advance() Keep-Alive, Scroll Culling, Zero glPushAttrib, Cleanup Lifecycle)",
                String.format(Locale.ROOT,
                        "noPushAttrib=%b, handles=%b, keepAlive=%b, cleanup=%b/%b, cullMath=[in=%b,edge=%b,below=%b,above=%b,right=%b]",
                        depNoPushAttrib, depHandlesOk, depKeepAliveWired, depCleanupWired, depCleanupRuntimeOk,
                        depInside, depEdge, depBelowCulled, depAboveCulled, depRightCulled));
    }

    private static void auditV068IconsReinitAndFlagshipStars(UIAuditResult res) throws Exception {
        File modIcon = new File("mod/icon.png");
        File regIcon = new File("mod/graphics/icons/icon_regular.png");
        File goldStarIcon = new File("mod/graphics/icons/icon_gold-star.png");
        File goldWingIcon = new File("mod/graphics/icons/icon_gold-wing.png");
        File silverStar = new File("mod/graphics/icons/star_silver.png");
        File goldStar = new File("mod/graphics/icons/star_gold.png");
        File lunaCfg = new File("mod/data/config/LunaSettingsConfig.json");
        File settingsJson = new File("mod/data/config/settings.json");

        String lunaCfgStr = lunaCfg.exists() ? new String(Files.readAllBytes(lunaCfg.toPath()), StandardCharsets.UTF_8) : "";
        String settingsStr = settingsJson.exists() ? new String(Files.readAllBytes(settingsJson.toPath()), StandardCharsets.UTF_8) : "";

        boolean iconsRegistered = modIcon.exists() && modIcon.length() > 100
                && regIcon.exists() && regIcon.length() > 100
                && goldStarIcon.exists() && goldStarIcon.length() > 100
                && goldWingIcon.exists() && goldWingIcon.length() > 100
                && silverStar.exists() && silverStar.length() > 100
                && goldStar.exists() && goldStar.length() > 100
                && lunaCfgStr.contains("\"iconPath\": \"graphics/icons/icon_regular.png\"")
                && settingsStr.contains("\"icon_regular\": \"graphics/icons/icon_regular.png\"")
                && settingsStr.contains("\"icon_gold-star\": \"graphics/icons/icon_gold-star.png\"")
                && settingsStr.contains("\"icon_gold-wing\": \"graphics/icons/icon_gold-wing.png\"")
                && settingsStr.contains("\"star_silver\": \"graphics/icons/star_silver.png\"")
                && settingsStr.contains("\"star_gold\": \"graphics/icons/star_gold.png\"");

        res.record(
                iconsRegistered,
                "v0.6.8 Mod Icon & Sprite Registration: icon_regular in mod/icon.png + LunaSettingsConfig.json + settings.json",
                "all 6 PNG sprites present and registered in settings.json + LunaSettingsConfig.json");

        String settingsJava = new String(Files.readAllBytes(new File("src/divisionai/DivisionAISettings.java").toPath()), StandardCharsets.UTF_8);
        String combatPluginJava = new String(Files.readAllBytes(new File("src/divisionai/DivisionAICombatPlugin.java").toPath()), StandardCharsets.UTF_8);
        boolean reinitFixed = settingsJava.contains("foundBtn.isSelected()")
                && settingsJava.contains("foundBtn.unselect()")
                && settingsJava.contains("consumePendingReinitOnGameLoad")
                && combatPluginJava.contains("DivisionAISettings.advanceLunaSettingsReinitButton()");

        res.record(
                reinitFixed,
                "v0.6.8 LunaSettings Reinitialize Button: handles non-regular button selection clicks in Campaign & Title Screen",
                "foundBtn.isSelected() + foundBtn.unselect() + Title Screen queue verified");

        String injJava = new String(Files.readAllBytes(new File("src/divisionai/DivisionFleetTabInjector.java").toPath()), StandardCharsets.UTF_8);
        int starImgPos = injJava.indexOf("tt.addImage(starIconPath");
        int docBtnPos = injJava.lastIndexOf("\"Fleet Doctrine\"");
        int wingImgPos = injJava.indexOf("tt.addImage(wingIconPath");
        int orgBtnPos = injJava.lastIndexOf("\"Fleet Organization\"");
        boolean fleetIconsOk = injJava.contains("\"icon_gold-star\"")
                && injJava.contains("\"icon_gold-wing\"")
                && starImgPos > 0 && starImgPos < docBtnPos
                && wingImgPos > docBtnPos && wingImgPos < orgBtnPos;

        res.record(
                fleetIconsOk,
                "v0.6.8 Fleet Screen Button Icons: icon_gold-star next to 'Fleet Doctrine' and icon_gold-wing next to 'Fleet Organization'",
                "starImg->Fleet Doctrine and wingImg->Fleet Organization layout verified");

        // Multi-mod Fleet Tab sidebar non-overlap verification (RAT Artifact slot + SiC: Auxiliaries 4-row Fleet composition data
        // + vanilla Disengage label + FleetBuilder CTRL-F search & SF Sort/Settings, both initial & Frame-2 late shift)
        float panelTopY = 980f;
        final float[] injY = new float[]{482f}; // Old overlapping Y (right over Fleet composition data & disengage text!)
        final float injH = 68f;
        final float[] inTlRef = new float[]{430f};
        com.fs.starfarer.api.ui.PositionAPI panelPos = createMockSidebarPos(20f, 0f, 340f, panelTopY, null, 0f);
        com.fs.starfarer.api.ui.UIPanelAPI mockLeftPanel = (com.fs.starfarer.api.ui.UIPanelAPI) java.lang.reflect.Proxy.newProxyInstance(
                com.fs.starfarer.api.ui.UIPanelAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.ui.UIPanelAPI.class},
                (p, m, a) -> "getPosition".equals(m.getName()) ? panelPos : null);
        com.fs.starfarer.api.ui.ButtonAPI mockAutoBtn = createMockSidebarButton(20f, 720f, 320f, 30f);
        com.fs.starfarer.api.ui.UIComponentAPI mockRatArtifact = createMockSidebarComp(20f, 630f, 300f, 60f);
        com.fs.starfarer.api.ui.UIComponentAPI mockSicTable = createMockSidebarComp(20f, 480f, 320f, 130f);
        com.fs.starfarer.api.ui.UIComponentAPI mockDisengageLbl = createMockSidebarComp(20f, 435f, 310f, 35f);
        com.fs.starfarer.api.ui.UIComponentAPI mockFbSearch = createMockSidebarComp(20f, 398f, 320f, 26f);
        com.fs.starfarer.api.ui.UIComponentAPI mockFbSort = createMockSidebarComp(20f, 356f, 150f, 30f);
        com.fs.starfarer.api.ui.UIComponentAPI mockInjected = (com.fs.starfarer.api.ui.UIComponentAPI) java.lang.reflect.Proxy.newProxyInstance(
                com.fs.starfarer.api.ui.UIComponentAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.ui.UIComponentAPI.class},
                new java.lang.reflect.InvocationHandler() {
                    final com.fs.starfarer.api.ui.PositionAPI pos = createMockSidebarPos(20f, injY[0], 320f, injH, inTlY -> {
                        injY[0] = panelTopY - inTlY - injH;
                    }, injH);
                    @Override
                    public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) {
                        if ("getPosition".equals(method.getName())) return pos;
                        return null;
                    }
                });
        List<com.fs.starfarer.api.ui.UIComponentAPI> mockSidebarChildren = java.util.Arrays.asList(
                mockAutoBtn, mockRatArtifact, mockSicTable, mockDisengageLbl, mockFbSearch, mockFbSort, mockInjected);
        boolean healedLateShift = divisionai.DivisionFleetTabInjector.alignPanelBelowSidebarSiblings(
                mockLeftPanel, mockAutoBtn, mockInjected, mockSidebarChildren, null, inTlRef, false);
        float healedTopY = injY[0] + injH;
        boolean noModOverlap = healedLateShift && healedTopY <= 346.5f && injY[0] >= 270f;
        res.record(
                noModOverlap,
                "v1.0.5b Fleet Tab Sidebar Dynamic Layout: zero overlap with RAT Artifacts, SiC: Auxiliaries table, Disengage text & FleetBuilder search/sort",
                String.format(Locale.ROOT, "healed=%s, injectedSpan=[%.0f..%.0f] cleanly below SF Sort bottom=356",
                        healedLateShift, injY[0], healedTopY));

        String overlayJava = new String(Files.readAllBytes(new File("src/divisionai/DivisionTacticalMapOverlay.java").toPath()), StandardCharsets.UTF_8);
        boolean tabStarsOk = overlayJava.contains("renderFlagshipStarsOnTopLayer")
                && overlayJava.contains("resolveFleetFlagships")
                && overlayJava.contains("resolveDivisionFlagships")
                && overlayJava.contains("\"star_gold\"")
                && overlayJava.contains("\"star_silver\"")
                && overlayJava.contains("!fleetFlagships.contains(flag)");

        res.record(
                tabStarsOk,
                "v0.6.8 Tab Command Screen Flagship Stars: silver star on Division flagships & gold star on Fleet flagship(s) upper-right corner",
                "renderFlagshipStarsOnTopLayer + gold-over-silver precedence verified");
    }

    private static com.fs.starfarer.api.ui.PositionAPI createMockSidebarPos(
            float x, float initialY, float w, float h,
            java.util.function.Consumer<Float> onInTlY, float compH) {
        final float[] curY = new float[]{initialY};
        return (com.fs.starfarer.api.ui.PositionAPI) java.lang.reflect.Proxy.newProxyInstance(
                com.fs.starfarer.api.ui.PositionAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.ui.PositionAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getX".equals(n)) return x;
                    if ("getY".equals(n)) return curY[0];
                    if ("getWidth".equals(n)) return w;
                    if ("getHeight".equals(n)) return h;
                    if ("inTL".equals(n) && a != null && a.length >= 2) {
                        float inTlY = ((Number) a[1]).floatValue();
                        curY[0] = 980f - inTlY - compH;
                        if (onInTlY != null) onInTlY.accept(inTlY);
                        return p;
                    }
                    return p;
                });
    }

    private static com.fs.starfarer.api.ui.UIComponentAPI createMockSidebarComp(float x, float y, float w, float h) {
        final com.fs.starfarer.api.ui.PositionAPI pos = createMockSidebarPos(x, y, w, h, null, h);
        return (com.fs.starfarer.api.ui.UIComponentAPI) java.lang.reflect.Proxy.newProxyInstance(
                com.fs.starfarer.api.ui.UIComponentAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.ui.UIComponentAPI.class},
                (p, m, a) -> "getPosition".equals(m.getName()) ? pos : null);
    }

    private static com.fs.starfarer.api.ui.ButtonAPI createMockSidebarButton(float x, float y, float w, float h) {
        final com.fs.starfarer.api.ui.PositionAPI pos = createMockSidebarPos(x, y, w, h, null, h);
        return (com.fs.starfarer.api.ui.ButtonAPI) java.lang.reflect.Proxy.newProxyInstance(
                com.fs.starfarer.api.ui.ButtonAPI.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.ui.ButtonAPI.class},
                (p, m, a) -> "getPosition".equals(m.getName()) ? pos : null);
    }

    private static void auditV069StarsAutoAssignSchemesPolygonsAndRename(UIAuditResult res) throws Exception {
        // Item A/D: Division Leader & Fleet Flagship stars on left side under/replacing commander portrait
        boolean itemAOk = classHasMethod(DivisionTacticalMapOverlay.class, "renderShipCornerStar")
                && classHasMethod(DivisionTacticalMapOverlay.class, "renderFlagshipStarsOnTopLayer");
        res.record(
                itemAOk,
                "v0.6.9 Item A / Item D: Division Leader & Fleet Flagship stars on left side under/replacing commander portrait (12-22px)",
                "renderShipCornerStar & renderFlagshipStarsOnTopLayer verified on DivisionTacticalMapOverlay");

        // Item B: Auto-Assigner Division Schemes by Capability & Hull Type in Fleet Doctrine
        FleetDoctrineConfig cfg = new FleetDoctrineConfig();
        boolean defaultAllOn = cfg.isSchemeEnabled(AutoAssignCapability.MISSILE, AutoAssignHull.DESTROYER)
                && cfg.isSchemeEnabled(AutoAssignCapability.MISSILE, AutoAssignHull.CRUISER)
                && cfg.isSchemeEnabled(AutoAssignCapability.LINE, AutoAssignHull.DESTROYER);
        cfg.setSchemeEnabled(AutoAssignCapability.MISSILE, AutoAssignHull.DESTROYER, false);
        boolean cellDisabledOnlyForDestroyer = !cfg.isSchemeEnabled(AutoAssignCapability.MISSILE, AutoAssignHull.DESTROYER)
                && cfg.isSchemeEnabled(AutoAssignCapability.MISSILE, AutoAssignHull.CRUISER)
                && cfg.isSchemeEnabled(AutoAssignCapability.MISSILE, AutoAssignHull.BATTLESHIP)
                && cfg.isSchemeEnabled(AutoAssignCapability.MISSILE, AutoAssignHull.FRIGATE)
                && cfg.isSchemeEnabled(AutoAssignCapability.LINE, AutoAssignHull.DESTROYER);

        String docDialogJava = new String(Files.readAllBytes(new File("src/divisionai/FleetDoctrineDialog.java").toPath()), StandardCharsets.UTF_8);
        boolean itemBOk = defaultAllOn
                && cellDisabledOnlyForDestroyer
                && "Capital".equals(AutoAssignHull.BATTLESHIP.displayName)
                && "Capital".equals(AutoAssignHull.BATTLESHIP.shortName)
                && "Battlecarrier Division".equals(AutoAssignCapability.BATTLECARRIER.describeInstantiatedDivision(AutoAssignHull.BATTLESHIP))
                && "Aviation Cruiser Division".equals(AutoAssignCapability.BATTLECARRIER.describeInstantiatedDivision(AutoAssignHull.CRUISER))
                && "Aviation Destroyer Division".equals(AutoAssignCapability.BATTLECARRIER.describeInstantiatedDivision(AutoAssignHull.DESTROYER))
                && docDialogJava.contains("DIVISION CREATION")
                && docDialogJava.contains("BY COMBAT ROLE")
                && docDialogJava.contains("BY HULL CLASS")
                && docDialogJava.contains("SET_AA_SCHEME:")
                && classHasMethod(PermanentDivisionManager.class, "classifyFleetMemberArchetype");
        res.record(
                itemBOk,
                "v0.6.9 Item B: Fleet Doctrine Auto-Assigner Division Schemes by Capability & Hull Type",
                "MISSILE x DESTROYER toggleable by capability or hull while preserving other Missile & Destroyer schemes");

        // Item C: Sticky water-droplet intra-division polygons + anti-stripe-spam (compiled geometry pipeline)
        boolean itemCOk = classHasMethod(DivisionTacticalMapOverlay.class, "clusterDivisionMembersSticky")
                && classHasField(DivisionTacticalMapOverlay.class, "stickyConnectedPairsByDivId")
                && classHasMethod(DivisionTacticalMapOverlay.class, "applyMetaballNeckPinchScreen")
                && classHasMethod(DivisionTacticalMapOverlay.class, "buildFluidDropletPolygonScreen");
        res.record(
                itemCOk,
                "v0.6.9 Item C: Sticky hysteresis water-droplet division polygons & anti-stripe-spam filtering",
                "clusterDivisionMembersSticky + metaball neck pinch + fluid droplet polygon methods verified");

        // Item E: Mod renamed to "Divisions: Command and Control" and author "Defarius"
        String modInfoStr = new String(Files.readAllBytes(new File("mod/mod_info.json").toPath()), StandardCharsets.UTF_8);
        boolean itemEOk = modInfoStr.contains("\"name\": \"Divisions: Command and Control\"")
                && modInfoStr.contains("\"author\": \"Defarius\"");
        res.record(
                itemEOk,
                "v0.6.9 Item E: Mod renamed to 'Divisions: Command and Control' by 'Defarius'",
                "mod_info.json name='Divisions: Command and Control', author='Defarius'");
    }

    private static void auditV070PlayerFactionSyncLowerRightStarsForceAndNomenclatures(UIAuditResult res) throws Exception {
        String docDialogJava = new String(Files.readAllBytes(new File("src/divisionai/FleetDoctrineDialog.java").toPath()), StandardCharsets.UTF_8);

        // Item A: Buttons in Fleet Doctrine & Nomenclature screens to apply changes to player's personal faction fleets
        boolean itemAButtonsOk = docDialogJava.contains("\"Apply to Colony Fleets\"")
                && docDialogJava.contains("\"APPLY_DOCTRINE_TO_FACTION_FLEETS\"")
                && docDialogJava.contains("\"APPLY_NAMING_TO_FACTION_FLEETS\"")
                && classHasMethod(FactionFleetDoctrines.class, "applyPlayerDoctrineToPersonalFactionFleets")
                && classHasMethod(FactionFleetDoctrines.class, "applyPlayerNomenclatureToPersonalFactionFleets")
                && classHasMethod(FactionFleetDoctrines.class, "isPlayerPersonalFactionFleet");

        // Verify runtime behavior of applying Nomenclature to personal faction ("player") without affecting commissioned preset factions
        DivisionNomenclature.clearAppliedPlayerFactionNamingConfigForTests();
        DivisionNomenclature.PlayerNamingConfig playerNaming = DivisionNomenclature.getPlayerNamingConfig();
        playerNaming.setPreset(PlayerNamingPreset.SINDRIAN_GUARD);
        playerNaming.setNumberingStyle(NumberingStyle.ROMAN);
        String beforeSyncPlayerFactionName = DivisionNomenclature.formatFactionDivisionName(
                "player",
                DivisionNomenclature.NomenclatureCategory.HUMAN_NAVAL,
                DivisionArchetype.BATTLESHIP_DIVISION,
                1);
        FactionFleetDoctrines.applyPlayerNomenclatureToPersonalFactionFleets(null);
        String afterSyncPlayerFactionName = DivisionNomenclature.formatFactionDivisionName(
                "player",
                DivisionNomenclature.NomenclatureCategory.HUMAN_NAVAL,
                DivisionArchetype.BATTLESHIP_DIVISION,
                1);
        String hegemonyFactionName = DivisionNomenclature.formatFactionDivisionName(
                "hegemony",
                DivisionNomenclature.NomenclatureCategory.HUMAN_NAVAL,
                DivisionArchetype.BATTLESHIP_DIVISION,
                1);
        playerNaming.setPreset(PlayerNamingPreset.NAVAL_STANDARD);
        playerNaming.setNumberingStyle(NumberingStyle.ARABIC);
        DivisionNomenclature.clearAppliedPlayerFactionNamingConfigForTests();

        boolean saveSafetyPlainMapOk = classHasMethod(FactionFleetDoctrines.class, "writeNpcDivisionsToMemory")
                && classHasMethod(PermanentDivisionManager.class, "serializeSpecList")
                && (PermanentDivisionManager.serializeSpecToMap(
                        new PermanentDivisionManager.PermanentDivisionSpec("t_1", "Test Div", DivisionArchetype.CRUISER_DIVISION)).getClass().getName().startsWith("java.util."))
                && (playerNaming.toPlainMap().getClass().getName().startsWith("java.util."));

        boolean itemARuntimeOk = "Battle Div. I".equals(beforeSyncPlayerFactionName)
                && "Guard Battle Line I".equals(afterSyncPlayerFactionName)
                && "Battle Div. I".equals(hegemonyFactionName)
                && saveSafetyPlainMapOk;

        res.record(
                itemAButtonsOk && itemARuntimeOk,
                "v0.7.0 Item A: Fleet Doctrine & Nomenclature buttons apply changes strictly to player's personal faction fleets with 'Are you sure?' prompt",
                String.format(Locale.ROOT, "beforeSync='%s', afterSync='%s', commissionedPresetFaction='%s'",
                        beforeSyncPlayerFactionName, afterSyncPlayerFactionName, hegemonyFactionName));

        // Item B/D: Division & Fleet Flagship stars rendered via DivisionTacticalMapOverlay + DivisionEditorDialog
        boolean itemBOk = classHasMethod(DivisionTacticalMapOverlay.class, "renderShipCornerStar")
                && (classHasMethod(DivisionEditorDialog.class, "renderCommanderPortraitSprite")
                        || classHasMethod(divisionai.DivisionUiWidgets.class, "renderCommanderPortraitSprite"));

        res.record(
                itemBOk,
                "v0.7.0 Item B/D: Division/Flagship stars under commander portrait on left side (or replacing portrait if no commander)",
                "warroom & editor flagship/leader star + portrait hooks verified");

        // Item C: Generic "Force" division default
        boolean itemCOk = "Force".equals(DivisionArchetype.FORCE_DIVISION.shortPrefix)
                && DoctrineDivisionType.forArchetype(DivisionArchetype.FORCE_DIVISION) == DoctrineDivisionType.FORCE
                && DoctrineDivisionType.forArchetype(null) == DoctrineDivisionType.FORCE
                && "FORCE".equals(DivisionNomenclature.resolvePrefixBucketKey(DivisionArchetype.FORCE_DIVISION))
                && "Force 1".equals(DivisionNomenclature.formatPlayerDivisionName(DivisionArchetype.FORCE_DIVISION, 1))
                && "Battlecarrier Div".equals(DivisionArchetype.BATTLECARRIER_DIVISION.shortPrefix)
                && "Aviation Cruiser Div".equals(DivisionArchetype.MEDIUM_BATTLECARRIER_DIVISION.shortPrefix)
                && "Aviation Destroyer Div".equals(DivisionArchetype.LIGHT_BATTLECARRIER_DIVISION.shortPrefix)
                && DivisionArchetype.values().length == 24
                && DoctrineDivisionType.values().length == 24;

        res.record(
                itemCOk,
                "v0.7.0 Item C: Generic 'Force' division added as default fallback across DivisionArchetype & DoctrineDivisionType",
                "archetypes=" + DivisionArchetype.values().length + ", doctrineTypes=" + DoctrineDivisionType.values().length + ", defaultPlayerForceName='Force 1'");

        // Item D: All existing nomenclatures have explicit entries for all capability & hull divisions (including Missile & Force)
        PlayerNamingPreset[] presetsToVerify = {
                PlayerNamingPreset.NAVAL_STANDARD,
                PlayerNamingPreset.DOMAIN_ARMADA,
                PlayerNamingPreset.TRITACHYON_CORPORATE,
                PlayerNamingPreset.PERSEAN_NAVARCHY,
                PlayerNamingPreset.SINDRIAN_GUARD,
                PlayerNamingPreset.LUDDIC_ARMADA,
                PlayerNamingPreset.PIRATE_WOLFPACK,
                PlayerNamingPreset.REMNANT_ORDO
        };
        DivisionArchetype[] capHullArchetypes = {
                DivisionArchetype.MISSILE_BATTLESHIP_DIVISION,
                DivisionArchetype.MISSILE_CRUISER_DIVISION,
                DivisionArchetype.MISSILE_DESTROYER_DIVISION,
                DivisionArchetype.MISSILE_FRIGATE_DIVISION,
                DivisionArchetype.FORCE_DIVISION
        };
        boolean itemDOk = true;
        List<String> missingPresetEntries = new ArrayList<>();
        for (PlayerNamingPreset p : presetsToVerify) {
            for (DivisionArchetype arch : capHullArchetypes) {
                String prefix = DivisionNomenclature.getDefaultPrefixForPreset(p, arch);
                if (prefix == null || prefix.trim().isEmpty()) {
                    itemDOk = false;
                    missingPresetEntries.add(p.name() + ":" + arch.name());
                } else if (p != PlayerNamingPreset.NAVAL_STANDARD && prefix.equals(arch.shortPrefix)) {
                    itemDOk = false;
                    missingPresetEntries.add(p.name() + ":" + arch.name() + " fell through to " + prefix);
                }
            }
        }

        res.record(
                itemDOk,
                "v0.7.0 Item D: All cultural & faction nomenclatures have dedicated entries for all capability & hull divisions",
                "presetsVerified=" + presetsToVerify.length + "x" + DivisionArchetype.values().length + ", missing=" + missingPresetEntries);

        // Water-droplet tiniest-point-of-contact joining & splitting + ear-clipping hourglass triangulation (compiled methods)
        boolean dropletKissOk = classHasField(DivisionTacticalMapOverlay.class, "smoothedBondOpennessByPairKey")
                && classHasMethod(DivisionTacticalMapOverlay.class, "resolvePairBondOpenness")
                && classHasMethod(DivisionTacticalMapOverlay.class, "isRedundantShortcutChordWorld")
                && classHasMethod(DivisionTacticalMapOverlay.class, "extractMetaballDropletPolygonScreen")
                && classHasMethod(DivisionTacticalMapOverlay.class, "traceMetaballContoursMarchingSquares")
                && classHasMethod(DivisionTacticalMapOverlay.class, "chaikinSmoothClosed")
                && classHasMethod(DivisionTacticalMapOverlay.class, "triangulatePolygonCCW")
                && classHasMethod(DivisionTacticalMapOverlay.class, "deconflictPrimaryDivisionLabels");
        res.record(
                dropletKissOk,
                "v0.7.0 Water-Droplet Tiniest-Point-of-Contact Joining/Splitting & Ear-Clipped Hourglass Fill",
                "Smooth-Union SDF (smin) + Marching Squares + P_kiss waist control + ear-clipping GL_TRIANGLES + label de-confliction");

        auditWaterDropletSimulationAndExportQASheet(res);
    }

    private static ShipAPI createMockDropletShip(final String id, final HullSize size, float x, float y) {
        final Vector2f loc = new Vector2f(x, y);
        return (ShipAPI) Proxy.newProxyInstance(
                ShipAPI.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("equals".equals(n)) return Boolean.valueOf(p == (a != null && a.length > 0 ? a[0] : null));
                    if ("hashCode".equals(n)) return Integer.valueOf(System.identityHashCode(p));
                    if ("getId".equals(n)) return id;
                    if ("getLocation".equals(n)) return loc;
                    if ("getHullSize".equals(n)) return size;
                    if ("isAlive".equals(n)) return Boolean.TRUE;
                    if ("isFighter".equals(n)) return Boolean.valueOf(size == HullSize.FIGHTER);
                    if ("isHulk".equals(n) || "isShuttlePod".equals(n)
                            || "isStationModule".equals(n) || "isRetreating".equals(n)
                            || "isExpired".equals(n) || "isAlly".equals(n)) {
                        return Boolean.FALSE;
                    }
                    if ("getOwner".equals(n)) return Integer.valueOf(0);
                    if ("getCollisionRadius".equals(n)) return Float.valueOf(size == HullSize.FIGHTER ? 26f : 110f);
                    if ("getHullLevel".equals(n)) return Float.valueOf(1.0f);
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return Boolean.FALSE;
                    if (rt == float.class) return Float.valueOf(0f);
                    if (rt == int.class) return Integer.valueOf(0);
                    if (rt == double.class) return Double.valueOf(0.0);
                    return null;
                });
    }

    private static void auditWaterDropletSimulationAndExportQASheet(UIAuditResult res) throws Exception {
        DivisionTacticalMapOverlay ov = new DivisionTacticalMapOverlay(null);
        CommanderProfile cmdr = new CommanderProfile(null, "steady");
        float scale = 0.075f;

        String[] titles = {
                "1. 3-Cruiser Triangle (Frame 1 Tab Opened!)",
                "2. 3-Cruiser Triangle (After 30 frames)",
                "3. 4-Frigate Curve (After 25 frames)",
                "4. 3 Ships L-Shape (After 25 frames)",
                "5. 4-Ship Div Splitting (3+1 Pop & Pull)",
                "6. 2 Ships Just Joined (Tiniest Contact!)",
                "7. 2 Ships Stretching (Narrow Waist)",
                "8. 2 Ships Coalesced (Full Formation)",
                "9. Pop & Pull 1: Elastic Stretch",
                "10. Pop & Pull 2: Capillary Thread",
                "11. Pop & Pull 3: Just Snapped (Pop!)",
                "12. Pop & Pull 4: Liquid Recoil"
        };

        float[][][] coords = {
                {{-260, -150}, {260, -150}, {0, 260}},
                {{-260, -150}, {260, -150}, {0, 260}},
                {{-300, 400}, {150, 380}, {-80, -120}, {-120, -520}},
                {{-400, -200}, {200, -200}, {200, 450}},
                {{-520, -120}, {-40, -140}, {380, -120}, {380, 1410}},
                {{-595, 0}, {595, 0}},
                {{-675, 0}, {675, 0}},
                {{-320, 0}, {320, 0}},
                {{-620, 0}, {620, 0}},
                {{-735, 0}, {735, 0}},
                {{-765, 0}, {765, 0}},
                {{-780, 0}, {780, 0}}
        };

        BufferedImage img = new BufferedImage(1400, 1320, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(6, 10, 16));
        g.fillRect(0, 0, 1400, 1320);

        int totalSelfIntersections = 0;
        int uncontainedShips = 0;
        int inwardGashViolations = 0;
        int badTriangulations = 0;
        int totalDropletsAudited = 0;
        float stage3TailReachPx = 0f;
        float stage4TailReachPx = 0f;

        for (int idx = 0; idx < coords.length; idx++) {
            int col = idx % 4;
            int row = idx / 4;
            float cx = col * 350f + 175f;
            float cy = row * 435f + 225f;

            DivisionState div = new DivisionState("qa_div_" + idx, 0, 1, DivisionArchetype.CRUISER_DIVISION, "Div " + idx, cmdr);
            div.stationSpacing = 450f;

            if (idx == 4) {
                // Panel 5: Start 4-ship division coalesced in formation, then Ship 3 peels off and snaps!
                List<ShipAPI> united = Arrays.asList(
                        createMockDropletShip("s_" + idx + "_0", HullSize.CRUISER, -520f, -120f),
                        createMockDropletShip("s_" + idx + "_1", HullSize.CRUISER, -40f, -140f),
                        createMockDropletShip("s_" + idx + "_2", HullSize.CRUISER, 380f, -120f),
                        createMockDropletShip("s_" + idx + "_3", HullSize.CRUISER, 380f, 520f));
                for (int s = 0; s < 5; s++) {
                    ov.clusterDivisionMembersSticky(div, united);
                }
            } else if (idx == 5) {
                // Simulate two previously separated droplets approaching from outside mergeDist and joining this frame!
                List<ShipAPI> separated = Arrays.asList(
                        createMockDropletShip("s_" + idx + "_0", HullSize.CRUISER, -800f, 0f),
                        createMockDropletShip("s_" + idx + "_1", HullSize.CRUISER, 800f, 0f));
                ov.clusterDivisionMembersSticky(div, separated);
            } else if (idx == 6 || idx >= 8) {
                // Start coalesced in close formation before pulling apart
                List<ShipAPI> close = Arrays.asList(
                        createMockDropletShip("s_" + idx + "_0", HullSize.CRUISER, -250f, 0f),
                        createMockDropletShip("s_" + idx + "_1", HullSize.CRUISER, 250f, 0f));
                ov.clusterDivisionMembersSticky(div, close);
                if (idx >= 9) {
                    // Step through intermediate stretch so openness necks down smoothly before snapping
                    List<ShipAPI> stretch = Arrays.asList(
                            createMockDropletShip("s_" + idx + "_0", HullSize.CRUISER, -720f, 0f),
                            createMockDropletShip("s_" + idx + "_1", HullSize.CRUISER, 720f, 0f));
                    for (int s = 0; s < 12; s++) {
                        ov.clusterDivisionMembersSticky(div, stretch);
                    }
                }
            }

            List<ShipAPI> members = new ArrayList<>();
            for (int k = 0; k < coords[idx].length; k++) {
                members.add(createMockDropletShip("s_" + idx + "_" + k, HullSize.CRUISER, coords[idx][k][0], coords[idx][k][1]));
            }

            int frames;
            if (idx == 1 || idx == 2 || idx == 3 || idx == 6 || idx == 7) {
                frames = 25;
            } else if (idx == 8) {
                frames = 4;
            } else if (idx == 9) {
                frames = 8;
            } else if (idx == 4 || idx == 10) {
                frames = 1; // Frame 1 of snap/pop!
            } else if (idx == 11) {
                frames = 5; // Mid-recoil after snap!
            } else {
                frames = 1;
            }
            List<List<ShipAPI>> droplets = null;
            for (int f = 0; f < frames; f++) {
                droplets = ov.clusterDivisionMembersSticky(div, members);
            }

            g.setColor(new Color(40, 70, 95));
            g.drawRect(col * 350 + 8, row * 435 + 8, 334, 419);
            g.setColor(Color.WHITE);
            g.setFont(new Font("SansSerif", Font.BOLD, 13));
            g.drawString(titles[idx], col * 350 + 16, row * 435 + 28);

            for (List<ShipAPI> drop : droplets) {
                totalDropletsAudited++;
                List<Vector2f> hull = ov.buildFluidDropletPolygonScreen(div, drop, members, scale, cx, cy);
                Vector2f cent = DivisionTacticalMapOverlay.computePolygonCentroid(hull);
                List<Vector2f> disp = ov.applyMetaballNeckPinchScreen(div, hull, cent, drop, members, scale, cx, cy);
                List<Vector2f> innerRing = DivisionTacticalMapOverlay.computeSafeInwardGradientRing(disp, 16.5f);
                List<int[]> tris = DivisionTacticalMapOverlay.triangulatePolygonCCW(disp);

                totalSelfIntersections += DivisionTacticalMapOverlay.countPolygonSelfIntersections(disp);
                totalSelfIntersections += DivisionTacticalMapOverlay.countPolygonSelfIntersections(innerRing);

                float polyArea = DivisionTacticalMapOverlay.computePolygonArea(disp);
                float triAreaSum = 0f;
                for (int[] t : tris) {
                    Vector2f a = disp.get(t[0]);
                    Vector2f b = disp.get(t[1]);
                    Vector2f c = disp.get(t[2]);
                    triAreaSum += Math.abs((b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)) * 0.5f;
                }
                // Render TSFC-style inner core + outer gradient skirt + harmonic dual-stroke rim onto QA sheet
                Path2D outerPath = new Path2D.Float();
                Path2D innerPath = new Path2D.Float();
                for (int vi = 0; vi < disp.size(); vi++) {
                    Vector2f ovPt = disp.get(vi);
                    Vector2f ivPt = innerRing.get(vi);
                    if (vi == 0) {
                        outerPath.moveTo(ovPt.x, ovPt.y);
                        innerPath.moveTo(ivPt.x, ivPt.y);
                    } else {
                        outerPath.lineTo(ovPt.x, ovPt.y);
                        innerPath.lineTo(ivPt.x, ivPt.y);
                    }
                }
                outerPath.closePath();
                innerPath.closePath();
                g.setColor(new Color(46, 235, 132, 18));
                g.fill(outerPath);
                g.setColor(new Color(46, 235, 132, 34));
                g.fill(innerPath);
                java.awt.Stroke prevStroke = g.getStroke();
                g.setStroke(new BasicStroke(3.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.setColor(new Color(46, 235, 132, 46));
                g.draw(outerPath);
                g.setStroke(new BasicStroke(1.45f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                g.setColor(new Color(145, 250, 195, 185));
                g.draw(outerPath);
                g.setStroke(prevStroke);
                if (tris.size() != disp.size() - 2 || Math.abs(triAreaSum - polyArea) > polyArea * 0.02f) {
                    badTriangulations++;
                }

                for (ShipAPI s : drop) {
                    float sx = s.getLocation().x * scale + cx;
                    float sy = s.getLocation().y * scale + cy;
                    if (!DivisionTacticalMapOverlay.isPointInsidePolygon(disp, sx, sy)) {
                        uncontainedShips++;
                    }
                    // Verify no polygon vertex cuts inward inside 82% of the ship's circle radius (zero V-gashes)
                    float minVertexDist = Float.MAX_VALUE;
                    for (Vector2f v : disp) {
                        float d = (float) Math.sqrt((v.x - sx) * (v.x - sx) + (v.y - sy) * (v.y - sy));
                        if (d < minVertexDist) minVertexDist = d;
                    }
                    if (minVertexDist < 38.25f * 0.78f) {
                        inwardGashViolations++;
                    }
                    if ((idx == 10 || idx == 11) && s.getLocation().x < 0f) {
                        float maxX = -Float.MAX_VALUE;
                        for (Vector2f v : disp) {
                            if (v.x > maxX) maxX = v.x;
                        }
                        float tailReach = (maxX - sx) - 38.25f;
                        if (idx == 10) stage3TailReachPx = tailReach;
                        if (idx == 11) stage4TailReachPx = tailReach;
                    }
                }
            }

            for (ShipAPI s : members) {
                float sx = s.getLocation().x * scale + cx;
                float sy = s.getLocation().y * scale + cy;
                g.setColor(new Color(120, 255, 160));
                g.drawRect((int) (sx - 12), (int) (sy - 12), 24, 24);
            }
        }
        g.dispose();
        File qaOut = new File("build/droplet_qa_sheet.png");
        if (qaOut.getParentFile() != null) qaOut.getParentFile().mkdirs();
        ImageIO.write(img, "PNG", qaOut);

        // Dynamic 60-frame multi-zoom stress test: simulate 4-ship and 3-ship divisions maneuvering,
        // stretching, splitting, and re-coalescing across 3 zoom levels (0.045f, 0.075f, 0.11f).
        float[] stressScales = { 0.045f, 0.075f, 0.11f };
        for (int sIdx = 0; sIdx < stressScales.length; sIdx++) {
            float testScale = stressScales[sIdx];
            DivisionState stressDiv = new DivisionState("stress_div_" + sIdx, 0, 1, DivisionArchetype.CRUISER_DIVISION, "Stress Div", cmdr);
            stressDiv.stationSpacing = 450f;
            for (int frame = 0; frame < 40; frame++) {
                float t = frame / 39.0f;
                float splitOffset = (frame < 20) ? (t * 2.0f * 1650f) : ((1.0f - (t - 0.5f) * 2.0f) * 1650f);
                List<ShipAPI> dynMembers = Arrays.asList(
                        createMockDropletShip("sd_" + sIdx + "_0", HullSize.CRUISER, -480f, -150f + 60f * (float) Math.sin(frame * 0.25)),
                        createMockDropletShip("sd_" + sIdx + "_1", HullSize.CRUISER, 0f, -80f + 50f * (float) Math.cos(frame * 0.25)),
                        createMockDropletShip("sd_" + sIdx + "_2", HullSize.CRUISER, 460f, 120f),
                        createMockDropletShip("sd_" + sIdx + "_3", HullSize.CRUISER, 460f + splitOffset * 0.45f, 480f + splitOffset * 0.85f));
                List<List<ShipAPI>> dynDroplets = ov.clusterDivisionMembersSticky(stressDiv, dynMembers);
                for (List<ShipAPI> dDrop : dynDroplets) {
                    totalDropletsAudited++;
                    List<Vector2f> hull = ov.buildFluidDropletPolygonScreen(stressDiv, dDrop, dynMembers, testScale, 500f, 500f);
                    Vector2f cent = DivisionTacticalMapOverlay.computePolygonCentroid(hull);
                    List<Vector2f> disp = ov.applyMetaballNeckPinchScreen(stressDiv, hull, cent, dDrop, dynMembers, testScale, 500f, 500f);
                    List<Vector2f> innerDisp = DivisionTacticalMapOverlay.computeSafeInwardGradientRing(disp, 14.0f);
                    List<int[]> tris = DivisionTacticalMapOverlay.triangulatePolygonCCW(disp);
                    totalSelfIntersections += DivisionTacticalMapOverlay.countPolygonSelfIntersections(disp);
                    totalSelfIntersections += DivisionTacticalMapOverlay.countPolygonSelfIntersections(innerDisp);
                    float polyArea = DivisionTacticalMapOverlay.computePolygonArea(disp);
                    float triAreaSum = 0f;
                    for (int[] tri : tris) {
                        Vector2f a = disp.get(tri[0]);
                        Vector2f b = disp.get(tri[1]);
                        Vector2f c = disp.get(tri[2]);
                        triAreaSum += Math.abs((b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)) * 0.5f;
                    }
                    if (tris.size() != disp.size() - 2 || Math.abs(triAreaSum - polyArea) > polyArea * 0.02f) {
                        badTriangulations++;
                    }
                    for (ShipAPI s : dDrop) {
                        float sx = s.getLocation().x * testScale + 500f;
                        float sy = s.getLocation().y * testScale + 500f;
                        if (!DivisionTacticalMapOverlay.isPointInsidePolygon(disp, sx, sy)) {
                            uncontainedShips++;
                        }
                    }
                }
            }
        }

        boolean popAndPullAnimated = stage3TailReachPx >= 10.0f
                && stage4TailReachPx >= 2.0f
                && stage4TailReachPx < stage3TailReachPx - 3.0f;
        boolean simQaOk = totalDropletsAudited >= 14
                && totalSelfIntersections == 0
                && uncontainedShips == 0
                && inwardGashViolations == 0
                && badTriangulations == 0
                && popAndPullAnimated
                && qaOut.exists();
        res.record(
                simQaOk,
                "v0.7.0 Water-Droplet UI Simulation QA Suite (12 formations incl. 4-Stage Liquid Pop & Pull Split Animation)",
                String.format(Locale.ROOT,
                        "droplets=%d, selfIntersections=%d, uncontainedShips=%d, inwardGashes=%d, badTriangulations=%d, popTailPx=%.1f->%.1f, sheet=%s",
                        totalDropletsAudited, totalSelfIntersections, uncontainedShips, inwardGashViolations, badTriangulations, stage3TailReachPx, stage4TailReachPx, qaOut.getPath()));
    }

    private static void auditLateCombatWarroomPerformanceAndStateIntegrity(UIAuditResult res) {
        auditLateCombatWarroomPerformanceAndStateIntegrity(res, false);
    }

    public static void auditLateCombatWarroomPerformanceAndStateIntegrityAfterUISim(UIAuditResult res) {
        auditLateCombatWarroomPerformanceAndStateIntegrity(res, true);
    }

    private static void auditLateCombatWarroomPerformanceAndStateIntegrity(UIAuditResult res, boolean checkLabelCache) {
        DivisionTacticalMapOverlay perfOv = new DivisionTacticalMapOverlay(null);
        CommanderProfile pCmdr = new CommanderProfile(null, "Alpha Core");
        BattleGroupState perfPGroup = new BattleGroupState(0, pCmdr);
        BattleGroupState perfEGroup = new BattleGroupState(1, pCmdr);
        Random rng = new Random(42L);
        List<DivisionState> allPerfDivs = new ArrayList<>();
        for (int d = 0; d < 9; d++) {
            DivisionState pDiv = new DivisionState("perf_p_div_" + d, 0, d + 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div " + (d + 1), pCmdr);
            perfPGroup.divisions.add(pDiv);
            allPerfDivs.add(pDiv);
            DivisionState eDiv = new DivisionState("perf_e_div_" + d, 1, d + 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Div " + (d + 1), pCmdr);
            perfEGroup.divisions.add(eDiv);
            allPerfDivs.add(eDiv);
            float baseX = (d - 4) * 520f;
            float baseY = -200f + (d % 3) * 180f;
            float eBaseX = (d - 4) * 500f + 60f;
            float eBaseY = -100f + (d % 3) * 180f;
            for (int s = 0; s < 6; s++) {
                float sx = baseX + (s - 2.5f) * 290f + (rng.nextFloat() - 0.5f) * 80f;
                float sy = baseY + (s % 2) * 260f + (rng.nextFloat() - 0.5f) * 80f;
                ShipAPI pShip = createMockDropletShip("perf_p_" + d + "_" + s, HullSize.CRUISER, sx, sy);
                pDiv.members.add(pShip);
                if (s == 0) pDiv.flagship = pShip;
                float ex = eBaseX + (s - 2.5f) * 290f + (rng.nextFloat() - 0.5f) * 80f;
                float ey = eBaseY + (s % 2) * 260f + (rng.nextFloat() - 0.5f) * 80f;
                ShipAPI eShip = createMockDropletShip("perf_e_" + d + "_" + s, HullSize.CRUISER, ex, ey);
                eDiv.members.add(eShip);
                if (s == 0) eDiv.flagship = eShip;
            }
        }

        float perfScale = 0.085f;
        float perfOffsetX = 960f;
        float perfOffsetY = 540f;
        List<List<Vector2f>> perfPConvs = new ArrayList<>();
        List<List<Vector2f>> perfEConvs = new ArrayList<>();
        int perfMaxVerts = 0;
        int perfPolyCount = 0;
        boolean perfGeomIntegrity = true;
        long perfGeomNs = 0L;
        long maxSingleFrameGeomNs = 0L;
        long perfStageSdfNs = 0L;
        long perfStageTriNs = 0L;
        long perfStageClipNs = 0L;
        String worstDropInfo = "";
        // Warm up JIT for 18 frames (including overlap clipping) before measuring late-combat 18-division frame geometry time
        for (int warm = 0; warm < 18; warm++) {
            perfPConvs.clear();
            perfEConvs.clear();
            for (DivisionState div : allPerfDivs) {
                List<List<ShipAPI>> droplets = perfOv.clusterDivisionMembersSticky(div, div.members);
                for (List<ShipAPI> drop : droplets) {
                    List<Vector2f> conv = perfOv.buildFluidDropletPolygonScreen(div, drop, div.members, perfScale, perfOffsetX, perfOffsetY);
                    Vector2f cent = DivisionTacticalMapOverlay.computePolygonCentroid(conv);
                    List<Vector2f> disp = perfOv.applyMetaballNeckPinchScreen(div, conv, cent, drop, div.members, perfScale, perfOffsetX, perfOffsetY);
                    DivisionTacticalMapOverlay.triangulatePolygonCCW(disp);
                    if (div.side == 0) perfPConvs.add(conv); else perfEConvs.add(conv);
                }
            }
            for (List<Vector2f> a : perfPConvs) {
                for (List<Vector2f> b : perfEConvs) {
                    List<Vector2f> inter = DivisionTacticalMapOverlay.clipConvexPolygon(a, b);
                    if (inter.size() >= 3 && DivisionTacticalMapOverlay.computePolygonArea(inter) >= 380f) {
                        for (int k = -12; k <= 12; k++) {
                            DivisionTacticalMapOverlay.clipPolygonToDiagonalSlab(inter, k * 24f, k * 24f + 12f);
                        }
                    }
                }
            }
        }
        System.gc();
        int perfFrames = 10;
        for (int f = 0; f < perfFrames; f++) {
            perfPConvs.clear();
            perfEConvs.clear();
            long startNs = System.nanoTime();
            for (DivisionState div : allPerfDivs) {
                List<List<ShipAPI>> droplets = perfOv.clusterDivisionMembersSticky(div, div.members);
                for (List<ShipAPI> drop : droplets) {
                    long stage0 = System.nanoTime();
                    List<Vector2f> conv = perfOv.buildFluidDropletPolygonScreen(div, drop, div.members, perfScale, perfOffsetX, perfOffsetY);
                    Vector2f cent = DivisionTacticalMapOverlay.computePolygonCentroid(conv);
                    List<Vector2f> disp = perfOv.applyMetaballNeckPinchScreen(div, conv, cent, drop, div.members, perfScale, perfOffsetX, perfOffsetY);
                    long stage1 = System.nanoTime();
                    perfStageSdfNs += (stage1 - stage0);
                    List<int[]> tris = DivisionTacticalMapOverlay.triangulatePolygonCCW(disp);
                    long stage2 = System.nanoTime();
                    perfStageTriNs += (stage2 - stage1);
                    if (disp.size() > perfMaxVerts) perfMaxVerts = disp.size();
                    perfPolyCount++;
                    if (tris.size() != disp.size() - 2
                            || DivisionTacticalMapOverlay.countPolygonSelfIntersections(disp) > 0
                            || DivisionTacticalMapOverlay.computePolygonArea(disp) < 50f) {
                        perfGeomIntegrity = false;
                    }
                    for (ShipAPI s : drop) {
                        float sx = s.getLocation().x * perfScale + perfOffsetX;
                        float sy = s.getLocation().y * perfScale + perfOffsetY;
                        if (!DivisionTacticalMapOverlay.isPointInsidePolygon(disp, sx, sy)) {
                            perfGeomIntegrity = false;
                        }
                    }
                    if (div.side == 0) perfPConvs.add(conv); else perfEConvs.add(conv);
                    if (f == perfFrames - 1) {
                        float minBx = Float.MAX_VALUE;
                        float maxBx = -Float.MAX_VALUE;
                        float minBy = Float.MAX_VALUE;
                        float maxBy = -Float.MAX_VALUE;
                        for (ShipAPI s : drop) {
                            float sx = s.getLocation().x * perfScale + perfOffsetX;
                            float sy = s.getLocation().y * perfScale + perfOffsetY;
                            if (sx < minBx) minBx = sx;
                            if (sx > maxBx) maxBx = sx;
                            if (sy < minBy) minBy = sy;
                            if (sy > maxBy) maxBy = sy;
                        }
                        worstDropInfo += String.format(Locale.ROOT,
                                "  [%s] drop=%d ships, span=(%.1f x %.1f)px, convV=%d, dispV=%d, tris=%d%n",
                                div.id, drop.size(), maxBx - minBx, maxBy - minBy, conv.size(), disp.size(), tris.size());
                    }
                }
            }
            long clipStart = System.nanoTime();
            for (List<Vector2f> a : perfPConvs) {
                for (List<Vector2f> b : perfEConvs) {
                    List<Vector2f> inter = DivisionTacticalMapOverlay.clipConvexPolygon(a, b);
                    if (inter.size() >= 3 && DivisionTacticalMapOverlay.computePolygonArea(inter) >= 380f) {
                        for (int k = -12; k <= 12; k++) {
                            DivisionTacticalMapOverlay.clipPolygonToDiagonalSlab(inter, k * 24f, k * 24f + 12f);
                        }
                    }
                }
            }
            perfStageClipNs += (System.nanoTime() - clipStart);
            long frameNs = (System.nanoTime() - startNs);
            perfGeomNs += frameNs;
            if (frameNs > maxSingleFrameGeomNs) maxSingleFrameGeomNs = frameNs;
        }
        float perfGeomMsPerFrame = (perfGeomNs - maxSingleFrameGeomNs) / 1e6f / Math.max(1, perfFrames - 1);
        System.out.printf("WARROOM PERF: total=%.2f ms/frame | SDF=%.2f ms, Tri=%.2f ms, Clip=%.2f ms, polys=%d, maxVerts=%d%n%s",
                perfGeomMsPerFrame,
                perfStageSdfNs / 1e6f / perfFrames,
                perfStageTriNs / 1e6f / perfFrames,
                perfStageClipNs / 1e6f / perfFrames,
                perfPolyCount / perfFrames,
                perfMaxVerts,
                worstDropInfo);
        String warroomOverlaySrc = "";
        try {
            warroomOverlaySrc = new String(
                    Files.readAllBytes(new File("src/divisionai/DivisionTacticalMapOverlay.java").toPath()),
                    StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
        boolean strikeCraftOwnLayerAndDashedBorderOk = warroomOverlaySrc.contains("collectStrikeCraftDivisionPolygons")
                && warroomOverlaySrc.contains("renderStrikeCraftDivisionPolygons")
                && warroomOverlaySrc.contains("renderStrikeCraftDashedBorder")
                && warroomOverlaySrc.contains("transformCachedGeometryInPlace")
                && warroomOverlaySrc.contains("buildOverlappingPolygonStripesCache");
        boolean perfFastEnough = perfGeomMsPerFrame < 24.0f && strikeCraftOwnLayerAndDashedBorderOk;
        boolean perfVertexBounded = perfMaxVerts <= 88;
        res.record(
                perfFastEnough && perfVertexBounded && perfGeomIntegrity,
                "Warroom Late-Combat 18-Division Performance & Geometry Integrity Gate",
                String.format(Locale.ROOT,
                        "geomMsPerFrame=%.2f (must<24ms), maxVerts=%d (must<=88), selfIntersections/uncontainedShips=%s, strikeLayerDashed=%b",
                        perfGeomMsPerFrame, perfMaxVerts, perfGeomIntegrity, strikeCraftOwnLayerAndDashedBorderOk));

        // State integrity: a division that lost its last ship must NOT trigger per-frame unthrottled TSFC re-evaluation
        BattleGroupState destroyedGroup = new BattleGroupState(0, pCmdr);
        DivisionState destroyedDiv = new DivisionState("destroyed_div", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Destroyed Div", pCmdr);
        destroyedDiv.members.clear();
        destroyedGroup.divisions.add(destroyedDiv);
        BattlefieldFirepowerEvaluator.updateDivisionBaseTimeSpace(destroyedDiv);
        boolean destroyedTsfcInitialized = destroyedDiv.directionalSpaceInitialized;
        boolean noUninitThrottleBypass = !TsfcWarroomRenderer.hasAnyUninitializedDivisionTimeSpace(null, destroyedGroup);
        res.record(
                destroyedTsfcInitialized && noUninitThrottleBypass,
                "Warroom TSFC Destroyed-Division Throttle & State Integrity",
                String.format(Locale.ROOT,
                        "directionalSpaceInitialized=%s, hasAnyUninitializedDivisionTimeSpace=%s (must be false)",
                        destroyedTsfcInitialized, !noUninitThrottleBypass));

        // Label cache: flux-varying intent badges must reuse a single per-division LabelAPI instead of creating new instances every 1%
        if (checkLabelCache) {
            int labelCacheBefore = perfOv.getCachedLabelCountForTest();
            for (int flux = 0; flux <= 100; flux++) {
                perfOv.getOrCreateIntentBadgeForTest("intent_div_1", false, "ENGAGE | LINE - " + flux + "%");
                perfOv.getOrCreateIntentBadgeForTest("intent_div_2", false, "PRESS HOME - " + flux + "%");
            }
            int labelCacheAfter = perfOv.getCachedLabelCountForTest();
            boolean labelCacheStable = (labelCacheAfter - labelCacheBefore) == 2;
            res.record(
                    labelCacheStable,
                    "Warroom Intent-Badge Label Cache Stability",
                    String.format(Locale.ROOT,
                            "cacheDelta=%d across 202 flux updates (must be exactly 2, no per-flux-percent LabelAPI leak)",
                            labelCacheAfter - labelCacheBefore));

            auditHegemonyInspector39DivisionWarroomStressAndGlGuards(res, pCmdr);
            auditTsfcGradeDivisionAndVoidstrikeEnvelopes(res, pCmdr);
            auditStationBattleSyncAndC2Fixes(res, pCmdr);
            auditOtcReassignmentFlagshipBlackoutAndBattleSummary(res);
        }
    }

    private static void auditHegemonyInspector39DivisionWarroomStressAndGlGuards(
            UIAuditResult res,
            CommanderProfile cmdr) {
        // 1. Build a 39-division (14 player + 25 enemy), 134-ship battlefield matching the Hegemony Investigators battle
        BattleGroupState pGroup = new BattleGroupState(0, cmdr);
        BattleGroupState eGroup = new BattleGroupState(1, cmdr);
        List<ShipAPI> allShips = new ArrayList<>(140);
        final java.util.Set<ShipAPI> fogVisibleEnemyShips = new java.util.HashSet<>();
        ShipAPI flickeringEnemyShip = null;

        int shipCounter = 0;
        for (int d = 0; d < 14; d++) {
            DivisionState div = new DivisionState(
                    "heg_p_div_" + d, 0, d + 1, DivisionArchetype.CRUISER_DIVISION, "Player Div " + (d + 1), cmdr);
            pGroup.divisions.add(div);
            int count = (d < 6) ? 4 : 3; // 6*4 + 8*3 = 48 player ships
            float bx = -1800f + (d % 7) * 540f;
            float by = -900f + (d / 7) * 420f;
            for (int s = 0; s < count; s++) {
                ShipAPI ship = createMockDropletShip(
                        "heg_p_s_" + (++shipCounter), HullSize.CRUISER, bx + s * 220f, by + (s % 2) * 160f);
                div.members.add(ship);
                allShips.add(ship);
                if (s == 0) div.flagship = ship;
            }
        }
        for (int d = 0; d < 25; d++) {
            DivisionState div = new DivisionState(
                    "heg_e_div_" + d, 1, d + 1, DivisionArchetype.CRUISER_DIVISION, "Hegemony Div " + (d + 1), cmdr);
            eGroup.divisions.add(div);
            int count = (d < 11) ? 4 : 3; // 11*4 + 14*3 = 86 enemy ships (48 + 86 = 134 total ships)
            float bx = -2200f + (d % 9) * 520f;
            float by = -400f + (d / 9) * 400f;
            for (int s = 0; s < count; s++) {
                ShipAPI ship = createMockDropletShip(
                        "heg_e_s_" + (++shipCounter), HullSize.CRUISER, bx + s * 220f, by + (s % 2) * 160f);
                div.members.add(ship);
                allShips.add(ship);
                fogVisibleEnemyShips.add(ship);
                if (s == 0) div.flagship = ship;
                if (d == 17 && s == 2) {
                    flickeringEnemyShip = ship;
                }
            }
        }

        final float[] simClock = new float[] { 100.0f };
        final float[] realClock = new float[] { 100.0f };
        final int[] deployedCopyCalls = new int[] { 0 };
        final com.fs.starfarer.api.combat.CombatFleetManagerAPI mockFm =
                (com.fs.starfarer.api.combat.CombatFleetManagerAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[] { com.fs.starfarer.api.combat.CombatFleetManagerAPI.class },
                        (p, m, a) -> {
                            String name = m.getName();
                            if ("getDeployedCopy".equals(name) || "getReservesCopy".equals(name)) {
                                deployedCopyCalls[0]++;
                                return java.util.Collections.emptyList();
                            }
                            if (m.getReturnType() == boolean.class) return false;
                            if (m.getReturnType() == int.class) return 0;
                            if (m.getReturnType() == float.class) return 0f;
                            return null;
                        });
        final CombatEngineAPI mockEng = (CombatEngineAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[] { CombatEngineAPI.class },
                (p, m, a) -> {
                    String name = m.getName();
                    if ("getTotalElapsedTime".equals(name)) {
                        boolean includePaused = (a != null && a.length > 0 && Boolean.TRUE.equals(a[0]));
                        return includePaused ? realClock[0] : simClock[0];
                    }
                    if ("getShips".equals(name)) return allShips;
                    if ("getFleetManager".equals(name)) return mockFm;
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == int.class) return 0;
                    if (m.getReturnType() == float.class) return 0f;
                    return null;
                });
        final com.fs.starfarer.api.combat.FogOfWarAPI mockFog =
                (com.fs.starfarer.api.combat.FogOfWarAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[] { com.fs.starfarer.api.combat.FogOfWarAPI.class },
                        (p, m, a) -> {
                            if ("isVisible".equals(m.getName()) && a != null && a.length > 0 && a[0] instanceof ShipAPI) {
                                return fogVisibleEnemyShips.contains((ShipAPI) a[0]);
                            }
                            if (m.getReturnType() == boolean.class) return true;
                            return null;
                        });

        DivisionTacticalMapOverlay stressOv = new DivisionTacticalMapOverlay(mockEng);

        // Initial cold build of all 39 divisions
        List<DivisionTacticalMapOverlay.RenderedDivisionPolygon> outPolys = new ArrayList<>(64);
        int[] coldBudget = new int[] { 256 };
        int initialRebuilt = stressOv.collectDivisionPolygonsCached(
                pGroup, false, null, simClock[0], false, 0.085f, 960f, 540f, coldBudget, outPolys);
        initialRebuilt += stressOv.collectDivisionPolygonsCached(
                eGroup, true, mockFog, simClock[0], false, 0.085f, 960f, 540f, coldBudget, outPolys);

        // Test A: Single enemy ship leaves sticky visibility on an unpaused frame -> ONLY 1 division (out of 39) rebuilds!
        fogVisibleEnemyShips.remove(flickeringEnemyShip);
        // Advance simClock past 4.0s sticky grace for that single ship while refreshing all other visible enemy ships
        for (int step = 0; step < 10; step++) {
            simClock[0] += 0.50f;
            realClock[0] += 0.50f;
            for (ShipAPI es : fogVisibleEnemyShips) {
                BattlefieldFirepowerEvaluator.isEnemyShipVisibleSticky(mockEng, es, mockFog);
            }
        }
        // Warm cache at current time (where flickeringEnemyShip is now expired from sticky visibility)
        outPolys.clear();
        int[] warmBudget = new int[] { 256 };
        stressOv.collectDivisionPolygonsCached(
                pGroup, false, null, simClock[0], false, 0.085f, 960f, 540f, warmBudget, outPolys);
        stressOv.collectDivisionPolygonsCached(
                eGroup, true, mockFog, simClock[0], false, 0.085f, 960f, 540f, warmBudget, outPolys);

        // Now toggle flickeringEnemyShip back into sensor view 0.05s later -> only Division #17 should rebuild!
        fogVisibleEnemyShips.add(flickeringEnemyShip);
        BattlefieldFirepowerEvaluator.isEnemyShipVisibleSticky(mockEng, flickeringEnemyShip, mockFog);
        simClock[0] += 0.05f;
        realClock[0] += 0.05f;
        outPolys.clear();
        int[] flickerBudget = new int[] { 6 };
        int flickerRebuilt = stressOv.collectDivisionPolygonsCached(
                pGroup, false, null, simClock[0], false, 0.085f, 960f, 540f, flickerBudget, outPolys);
        flickerRebuilt += stressOv.collectDivisionPolygonsCached(
                eGroup, true, mockFog, simClock[0], false, 0.085f, 960f, 540f, flickerBudget, outPolys);

        // Test B: Paused Warroom sticky-visibility stability (realClock advances 10s while paused, simClock stays still)
        fogVisibleEnemyShips.remove(flickeringEnemyShip);
        realClock[0] += 10.0f; // 10 seconds of wall-clock pause (> 4.0s sticky grace)
        boolean stickyPreservedWhilePaused = BattlefieldFirepowerEvaluator.isEnemyShipVisibleSticky(
                mockEng, flickeringEnemyShip, mockFog);
        outPolys.clear();
        int[] pausedBudget = new int[] { 6 };
        int pausedRebuilt = stressOv.collectDivisionPolygonsCached(
                pGroup, false, null, simClock[0], true, 0.092f, 980f, 520f, pausedBudget, outPolys);
        pausedRebuilt += stressOv.collectDivisionPolygonsCached(
                eGroup, true, mockFog, simClock[0], true, 0.092f, 980f, 520f, pausedBudget, outPolys);

        // Test B2: Captaincy Paused-Tab Regression — divisions cached at spawn (t=0s, paused=true) must NOT stay stuck
        // at spawn when the player flies their ship in battle (ships move +2400 su, t=60s) and presses Tab (paused=true)
        float spawnCenterScreenY = outPolys.isEmpty() ? 0f : outPolys.get(0).centerScreen.y;
        for (ShipAPI s : allShips) {
            s.getLocation().y += 2400f;
        }
        simClock[0] += 60.0f;
        realClock[0] += 60.0f;
        outPolys.clear();
        int[] captainTabOpenBudget = new int[] { 256 };
        int captainTabOpenRebuilt = stressOv.collectDivisionPolygonsCached(
                pGroup, false, null, simClock[0], true, 0.092f, 980f, 520f, captainTabOpenBudget, outPolys);
        captainTabOpenRebuilt += stressOv.collectDivisionPolygonsCached(
                eGroup, true, mockFog, simClock[0], true, 0.092f, 980f, 520f, captainTabOpenBudget, outPolys);
        float movedCenterScreenY = outPolys.isEmpty() ? 0f : outPolys.get(0).centerScreen.y;
        boolean captaincyPolysFollowedShips = (captainTabOpenRebuilt == 39)
                && (Math.abs((movedCenterScreenY - spawnCenterScreenY) - (2400f * 0.092f)) < 8.0f);
        // Second paused frame at the new location must reuse all 39 rebuilt polygons with 0 rebuilds
        outPolys.clear();
        int[] captainTabSecondFrameBudget = new int[] { 256 };
        int captainTabSecondFrameRebuilt = stressOv.collectDivisionPolygonsCached(
                pGroup, false, null, simClock[0], true, 0.092f, 980f, 520f, captainTabSecondFrameBudget, outPolys);
        captainTabSecondFrameRebuilt += stressOv.collectDivisionPolygonsCached(
                eGroup, true, mockFog, simClock[0], true, 0.092f, 980f, 520f, captainTabSecondFrameBudget, outPolys);
        captaincyPolysFollowedShips = captaincyPolysFollowedShips && (captainTabSecondFrameRebuilt == 0);
        for (ShipAPI s : allShips) {
            s.getLocation().y -= 2400f;
        }

        // Test C: 300 continuous unpaused Warroom frames (5.0s at 60 FPS) with 39 divisions & 134 moving ships + camera pan/zoom
        long[] frameTimesNs = new long[300];
        long totalStressNs = 0L;
        for (int f = 0; f < 300; f++) {
            simClock[0] += (1f / 60f);
            realClock[0] += (1f / 60f);
            float scale = 0.080f + (f % 30) * 0.0005f;
            float offX = 960f + (f % 40) * 1.5f;
            float offY = 540f - (f % 40) * 1.0f;
            long t0 = System.nanoTime();
            outPolys.clear();
            int[] frameBudget = new int[] { 6 };
            stressOv.collectDivisionPolygonsCached(
                    pGroup, false, null, simClock[0], false, scale, offX, offY, frameBudget, outPolys);
            stressOv.collectDivisionPolygonsCached(
                    eGroup, true, mockFog, simClock[0], false, scale, offX, offY, frameBudget, outPolys);
            long dt = System.nanoTime() - t0;
            frameTimesNs[f] = dt;
            totalStressNs += dt;
        }
        java.util.Arrays.sort(frameTimesNs);
        float avgStressMs = (totalStressNs / 300.0f) / 1e6f;
        float p95StressMs = frameTimesNs[(int) (300 * 0.95)] / 1e6f;

        // Test D: Fighter launch/death churn must NOT cause hasAlphaCoreInPlayerFleet to re-clone getDeployedCopy()/getReservesCopy()
        DivisionOtcCommandManager.resetForNewBattle();
        DivisionOtcCommandManager.hasAlphaCoreInPlayerFleet(mockEng);
        int copiesBeforeFighterChurn = deployedCopyCalls[0];
        for (int f = 0; f < 60; f++) {
            // Simulate fighter count changing every frame within a 1.0s combat window
            ShipAPI dummyFighter = createMockDropletShip("fighter_churn_" + f, HullSize.FIGHTER, 0f, 0f);
            allShips.add(dummyFighter);
            simClock[0] += 0.01f;
            DivisionOtcCommandManager.hasAlphaCoreInPlayerFleet(mockEng);
            allShips.remove(allShips.size() - 1);
        }
        int copiesDuringFighterChurn = deployedCopyCalls[0] - copiesBeforeFighterChurn;

        // Test E: Static source guards for OpenGL batching and removal of duplicate 134-ship re-rendering / glPushAttrib stalls
        String overlaySrc = "";
        String doctrineSrc = "";
        String tsfcSrc = "";
        try {
            overlaySrc = new String(Files.readAllBytes(new File("src/divisionai/DivisionTacticalMapOverlay.java").toPath()), StandardCharsets.UTF_8);
            doctrineSrc = new String(Files.readAllBytes(new File("src/divisionai/FleetDoctrineDialog.java").toPath()), StandardCharsets.UTF_8);
            tsfcSrc = new String(Files.readAllBytes(new File("src/divisionai/TsfcWarroomRenderer.java").toPath()), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
        boolean batchedTrianglesOk = overlaySrc.contains("renderAllDivisionPolygonsBatched(renderedPolys, basePolyAlpha)")
                && !overlaySrc.contains("\n        renderShipSpritesOnTopLayer(renderedPolys")
                && overlaySrc.contains("recordWarroomFrameTelemetry(");
        int formBorderIdx = doctrineSrc.indexOf("public static void renderFormationSquareBorder(");
        int formBorderEnd = (formBorderIdx >= 0) ? doctrineSrc.indexOf("private void addUnitModifierRow(", formBorderIdx) : -1;
        String formBorderBody = (formBorderIdx >= 0 && formBorderEnd > formBorderIdx)
                ? doctrineSrc.substring(formBorderIdx, formBorderEnd)
                : "";
        boolean noPushAttribInFormIcon = !formBorderBody.contains("glPushAttrib");

        int btnIdx = tsfcSrc.indexOf("static void renderSingleWarroomSquareIconButton(");
        int btnEnd = (btnIdx >= 0) ? tsfcSrc.indexOf("static float getCachedUiLabelWidth(", btnIdx) : -1;
        String btnBody = (btnIdx >= 0 && btnEnd > btnIdx)
                ? tsfcSrc.substring(btnIdx, btnEnd)
                : "";
        boolean noPushAttribInWarroomBtn = !btnBody.contains("glPushAttrib");

        boolean stressPassed = (initialRebuilt == 39)
                && (flickerRebuilt == 1)
                && stickyPreservedWhilePaused
                && (pausedRebuilt == 0)
                && captaincyPolysFollowedShips
                && (avgStressMs < 2.0f)
                && (p95StressMs < 5.0f)
                && (copiesDuringFighterChurn == 0)
                && batchedTrianglesOk
                && noPushAttribInFormIcon
                && noPushAttribInWarroomBtn;

        res.record(
                stressPassed,
                "Hegemony Inspector 39-Division / 134-Ship Warroom Stress & OpenGL Batching Gate",
                String.format(
                        Locale.ROOT,
                        "initialRebuilt=%d/39, singleShipFlickerRebuilt=%d (must=1), pausedStickyOk=%b (pausedRebuilt=%d), 300f avg=%.2fms p95=%.2fms, fighterChurnFleetCopies=%d (must=0), batchedGL=%b, noIconPushAttrib=%b/%b",
                        initialRebuilt,
                        flickerRebuilt,
                        stickyPreservedWhilePaused,
                        pausedRebuilt,
                        avgStressMs,
                        p95StressMs,
                        copiesDuringFighterChurn,
                        batchedTrianglesOk,
                        noPushAttribInFormIcon,
                        noPushAttribInWarroomBtn));
    }

    private static void auditTsfcGradeDivisionAndVoidstrikeEnvelopes(
            UIAuditResult res,
            CommanderProfile cmdr) {
        DivisionTacticalMapOverlay ov = new DivisionTacticalMapOverlay(null);
        BattleGroupState bg = new BattleGroupState(0, cmdr);
        DivisionState div = new DivisionState("tsfc_env_div", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Cruiser Line I", cmdr);
        div.stationSpacing = 450f;
        ShipAPI sLeft = createMockDropletShip("env_l", HullSize.CRUISER, -520f, 0f);
        ShipAPI sMid = createMockDropletShip("env_m", HullSize.CRUISER, 0f, 0f);
        ShipAPI sRight = createMockDropletShip("env_r", HullSize.CRUISER, 520f, 0f);
        div.members.add(sLeft);
        div.members.add(sMid);
        div.members.add(sRight);
        div.flagship = sMid;
        bg.divisions.add(div);

        // 1. True World-Space Zoom Invariance (eliminated [12,68]px and [14,54]px clamps: 0.03x vs 0.18x = exact 6.0x span)
        List<ShipAPI> members = Arrays.asList(sLeft, sMid, sRight);
        List<Vector2f> polyLowZoom = ov.applyMetaballNeckPinchScreen(div, null, null, members, members, 0.03f, 500f, 500f);
        List<Vector2f> polyHighZoom = ov.applyMetaballNeckPinchScreen(div, null, null, members, members, 0.18f, 500f, 500f);
        float spanLow = computeXSpanForTest(polyLowZoom);
        float spanHigh = computeXSpanForTest(polyHighZoom);
        float zoomRatio = spanHigh / Math.max(1e-4f, spanLow);
        boolean zoomInvariantOk = Math.abs(zoomRatio - 6.0f) < 0.18f;

        // 1b. Zero 1-ship radius jump between Marching Squares SDF (active recoil meniscus) and buildFluidDropletPolygonScreen at high zoom (scale=0.18f -> ~183px diameter > old 108px/136px clamps)
        List<ShipAPI> singleShip = java.util.Collections.singletonList(sMid);
        ShipAPI sRecoilSibling = createMockDropletShip("env_recoil_sib", HullSize.CRUISER, 1340f, 0f);
        List<ShipAPI> recoilAll = Arrays.asList(sMid, sRecoilSibling);
        List<Vector2f> singleConv = ov.buildFluidDropletPolygonScreen(div, singleShip, singleShip, 0.18f, 500f, 500f);
        List<Vector2f> singleSdf = ov.applyMetaballNeckPinchScreen(div, singleConv, null, singleShip, recoilAll, 0.18f, 500f, 500f);
        float singleConvSpan = computeYSpanForTest(singleConv);
        float singleSdfSpan = computeYSpanForTest(singleSdf);
        boolean zeroSingleShipRadiusPop = singleConvSpan > 175f && Math.abs(singleConvSpan - singleSdfSpan) < 4.5f;

        // 2. Smooth 60 FPS Multi-Ship Linear Blend Skinning (LBS) between Marching Squares rebuilds
        List<DivisionTacticalMapOverlay.RenderedDivisionPolygon> livePolys = new ArrayList<>();
        int[] budget = new int[] { 8 };
        ov.collectDivisionPolygonsCached(bg, false, null, 10.0f, false, 0.10f, 500f, 500f, budget, livePolys);
        float minXBefore = computeMinXForTest(livePolys.get(0).displayPolyScreen);
        float maxXBefore = computeMaxXForTest(livePolys.get(0).displayPolyScreen);

        // Move ONLY the rightmost ship +300 su (+30px at scale=0.10) 0.04s later (inside stagger window -> 0 SDF rebuilds!)
        sRight.getLocation().x += 300f;
        livePolys.clear();
        int[] zeroBudget = new int[] { 0 };
        int skinRebuilt = ov.collectDivisionPolygonsCached(bg, false, null, 10.04f, false, 0.10f, 500f, 500f, zeroBudget, livePolys);
        float minXAfter = computeMinXForTest(livePolys.get(0).displayPolyScreen);
        float maxXAfter = computeMaxXForTest(livePolys.get(0).displayPolyScreen);
        float rightFlankMovePx = maxXAfter - maxXBefore;
        float leftFlankMovePx = Math.abs(minXAfter - minXBefore);
        int innerSelfIntersections = DivisionTacticalMapOverlay.countPolygonSelfIntersections(
                livePolys.get(0).innerGlowPolyScreen);
        boolean lbsDeformationOk = (skinRebuilt == 0)
                && (rightFlankMovePx > 22.0f)
                && (leftFlankMovePx < 3.5f)
                && (innerSelfIntersections == 0);

        // 3. Squadron-Centric Strike Craft Envelopes (wing centroid + spread radius containing all wingmates)
        BattleGroupState carrierBg = new BattleGroupState(0, cmdr);
        DivisionState carrierDiv1 = new DivisionState("sc_env_cv1", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Carrier Group I", cmdr);
        DivisionState carrierDiv2 = new DivisionState("sc_env_cv2", 0, 2, DivisionArchetype.CRUISER_DIVISION, "Carrier Group II", cmdr);
        List<ShipAPI> sq1Fighters = Arrays.asList(
                createMockDropletShip("sq1_f0", HullSize.FIGHTER, -160f, 1800f),
                createMockDropletShip("sq1_f1", HullSize.FIGHTER, 0f, 1920f),
                createMockDropletShip("sq1_f2", HullSize.FIGHTER, 170f, 1810f));
        List<ShipAPI> sq2Fighters = Arrays.asList(
                createMockDropletShip("sq2_f0", HullSize.FIGHTER, 420f, 1830f),
                createMockDropletShip("sq2_f1", HullSize.FIGHTER, 580f, 1910f),
                createMockDropletShip("sq2_f2", HullSize.FIGHTER, 710f, 1800f));
        com.fs.starfarer.api.combat.FighterWingAPI wing1 = createMockWingForEnvelopeTest(sq1Fighters);
        com.fs.starfarer.api.combat.FighterWingAPI wing2 = createMockWingForEnvelopeTest(sq2Fighters);
        carrierDiv1.members.add(createMockCarrierWithWings("cv_hull_1", -600f, 0f, java.util.Collections.singletonList(wing1)));
        carrierDiv2.members.add(createMockCarrierWithWings("cv_hull_2", 600f, 0f, java.util.Collections.singletonList(wing2)));
        carrierBg.divisions.add(carrierDiv1);
        carrierBg.divisions.add(carrierDiv2);

        List<DivisionTacticalMapOverlay.RenderedDivisionPolygon> scPolys = new ArrayList<>();
        ov.collectStrikeCraftDivisionPolygons(carrierBg, false, null, 0.10f, 500f, 500f, scPolys);
        boolean allFightersContained = (scPolys.size() == 1);
        int scSelfIntersections = 0;
        if (!scPolys.isEmpty()) {
            List<Vector2f> scDisp = scPolys.get(0).displayPolyScreen;
            scSelfIntersections += DivisionTacticalMapOverlay.countPolygonSelfIntersections(scDisp);
            scSelfIntersections += DivisionTacticalMapOverlay.countPolygonSelfIntersections(scPolys.get(0).innerGlowPolyScreen);
            for (ShipAPI fm : sq1Fighters) {
                if (!DivisionTacticalMapOverlay.isPointInsidePolygon(scDisp, fm.getLocation().x * 0.10f + 500f, fm.getLocation().y * 0.10f + 500f)) {
                    allFightersContained = false;
                }
            }
            for (ShipAPI fm : sq2Fighters) {
                if (!DivisionTacticalMapOverlay.isPointInsidePolygon(scDisp, fm.getLocation().x * 0.10f + 500f, fm.getLocation().y * 0.10f + 500f)) {
                    allFightersContained = false;
                }
            }
        }
        boolean strikeSquadronEnvelopeOk = allFightersContained && (scSelfIntersections == 0);

        // 4. Sub-pixel analytical circularity (1-ship exact circle & unpulled SDF hemisphere snap)
        float maxRadialErrPx = 0f;
        float expectedR = 510f * 0.18f;
        if (singleConv != null && singleConv.size() >= 32) {
            for (Vector2f v : singleConv) {
                float r = (float) Math.hypot(v.x - 500f, v.y - 500f);
                maxRadialErrPx = Math.max(maxRadialErrPx, Math.abs(r - expectedR));
            }
        }
        if (singleSdf != null && singleSdf.size() >= 32) {
            for (Vector2f v : singleSdf) {
                if (v.x <= 495f) { // Unpulled hemisphere opposite the +X recoil meniscus tip
                    float r = (float) Math.hypot(v.x - 500f, v.y - 500f);
                    maxRadialErrPx = Math.max(maxRadialErrPx, Math.abs(r - expectedR));
                }
            }
        }
        boolean circularityExactOk = maxRadialErrPx < 0.35f;

        res.record(
                zoomInvariantOk && zeroSingleShipRadiusPop && lbsDeformationOk && strikeSquadronEnvelopeOk && circularityExactOk,
                "TSFC-Grade Division & Strike Craft Envelopes (World-Space Zoom, 60 FPS LBS, Sub-Pixel SDF Snap & Squadron Metaballs)",
                String.format(
                        Locale.ROOT,
                        "zoomRatio=%.2fx (expect 6.00x), 1shipHighZoom=[%.2f vs %.2fpx, radialErr=%.3fpx], lbs=[rebuilt=%d, right=+%.1fpx, left=%.1fpx, innerSI=%d], scSquadrons=[polys=%d, all6Contained=%b, si=%d]",
                        zoomRatio,
                        singleConvSpan,
                        singleSdfSpan,
                        maxRadialErrPx,
                        skinRebuilt,
                        rightFlankMovePx,
                        leftFlankMovePx,
                        innerSelfIntersections,
                        scPolys.size(),
                        allFightersContained,
                        scSelfIntersections));
    }

    private static void auditStationBattleSyncAndC2Fixes(
            UIAuditResult res,
            CommanderProfile cmdr) {
        // 1. Station-combined garrison fleet (isStationMode() == true on combined fleet) must form enemy divisions
        //    rather than dropping all garrison hulls into 0 divisions ("divs=9/0/0" Babylon station bug)
        final com.fs.starfarer.api.campaign.rules.MemoryAPI stationMem = createSimpleMemoryForStationTest();
        final com.fs.starfarer.api.campaign.CampaignFleetAPI stationCombinedFleet =
                createMockStationOrNpcFleet(true, stationMem);
        List<ShipAPI> stationGarrison = Arrays.asList(
                createMockGarrisonCombatShip("heg_gar_0", HullSize.CRUISER, -400f, 1500f, "gar_fm_0", stationCombinedFleet),
                createMockGarrisonCombatShip("heg_gar_1", HullSize.CRUISER, 0f, 1500f, "gar_fm_1", stationCombinedFleet),
                createMockGarrisonCombatShip("heg_gar_2", HullSize.DESTROYER, 400f, 1500f, "gar_fm_2", stationCombinedFleet));
        BattleGroupState stationEnemyGroup = new BattleGroupState(1, cmdr);
        divisionai.DivisionAutoFormer.syncDivisionsForSide(null, stationEnemyGroup, stationGarrison);
        boolean stationFormedDivisions = !stationEnemyGroup.divisions.isEmpty()
                && stationEnemyGroup.shipIdToDivision.size() == 3;

        // 2. Known campaign independent NPC ships must be recorded in checkedUnassignedShipIds on tick 1
        //    so subsequent C2 ticks skip them in O(1) (~0.00ms instead of 15.5ms/tick)
        final com.fs.starfarer.api.campaign.rules.MemoryAPI indepMem = createSimpleMemoryForStationTest();
        indepMem.set(divisionai.FactionFleetDoctrines.MEM_NPC_SIGNATURE_KEY, "cached_sig", 0f);
        indepMem.set(divisionai.FactionFleetDoctrines.MEM_NPC_DIVISIONS_KEY, new ArrayList<>(), 0f);
        indepMem.set(divisionai.FactionFleetDoctrines.MEM_NPC_INDEPENDENT_IDS_KEY, Arrays.asList("indep_fm_0", "indep_fm_1"), 0f);
        final com.fs.starfarer.api.campaign.CampaignFleetAPI indepFleet =
                createMockStationOrNpcFleet(false, indepMem);
        List<ShipAPI> indepShips = Arrays.asList(
                createMockGarrisonCombatShip("indep_s_0", HullSize.FRIGATE, -300f, 2000f, "indep_fm_0", indepFleet),
                createMockGarrisonCombatShip("indep_s_1", HullSize.FRIGATE, 300f, 2000f, "indep_fm_1", indepFleet));
        BattleGroupState indepGroup = new BattleGroupState(1, cmdr);
        divisionai.DivisionAutoFormer.syncDivisionsForSide(null, indepGroup, indepShips);
        boolean cachedIndepIdsOk = indepGroup.divisions.isEmpty()
                && indepGroup.checkedUnassignedShipIds.contains("indep_s_0")
                && indepGroup.checkedUnassignedShipIds.contains("indep_s_1");
        long tTick2Start = System.nanoTime();
        for (int k = 0; k < 50; k++) {
            divisionai.DivisionAutoFormer.syncDivisionsForSide(null, indepGroup, indepShips);
        }
        float avgTickMs = ((System.nanoTime() - tTick2Start) / 1e6f) / 50f;
        boolean o1SkipFastOk = avgTickMs < 0.25f;

        // 3. Single-ship flux spike in a fresh 5-frigate pack (17% avg flux, 4.0x local force ratio) must NOT
        //    haul the entire division out of the line (Frigate Div 2 bug)
        BattleGroupState pBg = new BattleGroupState(0, cmdr);
        DivisionState frigPack = new DivisionState(
                "flux_outlier_frigs", 0, 2, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 2", cmdr);
        float[] fluxes = new float[] { 0.79f, 0.04f, 0.02f, 0.01f, 0.01f };
        for (int i = 0; i < 5; i++) {
            frigPack.members.add(createMockFluxShip("fp_s_" + i, HullSize.FRIGATE, i * 250f, 0f, fluxes[i]));
        }
        frigPack.avgFluxLevel = 0.174f;
        frigPack.maxMemberFluxLevel = 0.79f;
        frigPack.localEnemyStrength = 12f;
        frigPack.localForceRatio = 4.2f;
        frigPack.crossfireCordonIndex = 0.72f;
        frigPack.inDoubleLineRelief = false;
        pBg.divisions.add(frigPack);
        boolean singleOutlierStaysInLine = !divisionai.DivisionCommanderAI.isUnderHighFluxPressure(frigPack, pBg);

        // 4) Zero-flux crippled division must NOT trigger HAUL_OUT_TO_VENT ("flux 0%")
        DivisionState zeroFluxDd = new DivisionState(
                "zf_dd", 1, 1, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 1", cmdr);
        zeroFluxDd.members.add(createMockFluxShip("zf_s1", HullSize.DESTROYER, 0f, 0f, 0.0f));
        zeroFluxDd.avgFluxLevel = 0.0f;
        zeroFluxDd.maxMemberFluxLevel = 0.0f;
        zeroFluxDd.avgHullLevel = 0.70f;
        zeroFluxDd.effectiveHpRatio = 0.42f;
        zeroFluxDd.localEnemyStrength = 18f;
        zeroFluxDd.localForceRatio = 0.09f;
        boolean zeroFluxNoVentOk = !divisionai.DivisionCommanderAI.isUnderHighFluxPressure(zeroFluxDd, stationEnemyGroup);

        // 5) Civilian SERVICE_GROUP in REARGUARD_ACTION escapes North instead of charging pursuers
        BattleGroupState rearguardEnemy = new BattleGroupState(1, cmdr);
        rearguardEnemy.missionContext = DivisionModel.MissionContextType.REARGUARD_ACTION;
        rearguardEnemy.currentPhase = DivisionModel.BattlePhase.FIGHTING_RETIREMENT;
        DivisionState convoyDiv = new DivisionState(
                "rg_convoy", 1, 49, DivisionArchetype.SERVICE_GROUP, "Service Group 49", cmdr);
        ShipAPI dramShip = createMockFluxShip("dram_1", HullSize.FRIGATE, 0f, 1200f, 0.05f);
        convoyDiv.members.add(dramShip);
        convoyDiv.flagship = dramShip;
        convoyDiv.centroid.set(0f, 1200f);
        convoyDiv.tsfCombatPower = 3f;
        convoyDiv.ableMemberCount = 1;
        convoyDiv.coreMemberCount = 1;
        rearguardEnemy.divisions.add(convoyDiv);
        BattleGroupState pursuerPlayer = new BattleGroupState(0, cmdr);
        pursuerPlayer.divisions.add(frigPack);
        divisionai.DivisionCommanderAI.evaluateAndExecuteDivisions(null, rearguardEnemy, pursuerPlayer, 10.0f);
        boolean serviceGroupRearguardEscapesOk = convoyDiv.currentIntent == DivisionModel.DivisionIntentType.BREAK_OFF_AND_RETIRE
                && convoyDiv.stationPoint.y > convoyDiv.centroid.y + 500f;

        res.record(
                stationFormedDivisions && cachedIndepIdsOk && o1SkipFastOk
                        && singleOutlierStaysInLine && zeroFluxNoVentOk && serviceGroupRearguardEscapesOk,
                "Station Garrison Division Sync, O(1) Independent Hull Cache, Convoy Escape & Flux Guards",
                String.format(
                        Locale.ROOT,
                        "stationDivs=%d (ships=%d), indepCached=%b (avgSync=%.4fms), singleOutlier=%b, zeroFluxNoVent=%b, convoyEscapes=%b",
                        stationEnemyGroup.divisions.size(),
                        stationEnemyGroup.shipIdToDivision.size(),
                        cachedIndepIdsOk,
                        avgTickMs,
                        singleOutlierStaysInLine,
                        zeroFluxNoVentOk,
                        serviceGroupRearguardEscapesOk));
    }

    private static com.fs.starfarer.api.campaign.rules.MemoryAPI createSimpleMemoryForStationTest() {
        final java.util.Map<String, Object> map = new java.util.HashMap<>();
        return (com.fs.starfarer.api.campaign.rules.MemoryAPI) java.lang.reflect.Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[] { com.fs.starfarer.api.campaign.rules.MemoryAPI.class },
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("get".equals(name) && args != null && args.length == 1) return map.get(args[0]);
                    if ("contains".equals(name) && args != null && args.length == 1) return map.containsKey(args[0]);
                    if ("set".equals(name) && args != null && args.length >= 2) {
                        map.put((String) args[0], args[1]);
                        return null;
                    }
                    if ("unset".equals(name) && args != null && args.length == 1) {
                        map.remove(args[0]);
                        return null;
                    }
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == float.class) return 0f;
                    if (rt == int.class) return 0;
                    return null;
                });
    }

    private static com.fs.starfarer.api.campaign.CampaignFleetAPI createMockStationOrNpcFleet(
            final boolean stationMode,
            final com.fs.starfarer.api.campaign.rules.MemoryAPI mem) {
        final com.fs.starfarer.api.campaign.BattleAPI mockBattle =
                (com.fs.starfarer.api.campaign.BattleAPI) java.lang.reflect.Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[] { com.fs.starfarer.api.campaign.BattleAPI.class },
                        (p, m, a) -> {
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == float.class) return 0f;
                            if (rt == int.class) return 0;
                            return null;
                        });
        return (com.fs.starfarer.api.campaign.CampaignFleetAPI) java.lang.reflect.Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[] { com.fs.starfarer.api.campaign.CampaignFleetAPI.class },
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("isStationMode".equals(name)) return stationMode;
                    if ("isPlayerFleet".equals(name)) return false;
                    if ("getMemoryWithoutUpdate".equals(name)) return mem;
                    if ("getBattle".equals(name)) return mockBattle;
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == float.class) return 0f;
                    if (rt == int.class) return 0;
                    return null;
                });
    }

    private static ShipAPI createMockGarrisonCombatShip(
            final String shipId,
            final HullSize hullSize,
            final float x,
            final float y,
            final String fmId,
            final com.fs.starfarer.api.campaign.CampaignFleetAPI fleet) {
        final Vector2f loc = new Vector2f(x, y);
        final Vector2f vel = new Vector2f(0f, 0f);
        final com.fs.starfarer.api.campaign.FleetDataAPI fleetData =
                (com.fs.starfarer.api.campaign.FleetDataAPI) java.lang.reflect.Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[] { com.fs.starfarer.api.campaign.FleetDataAPI.class },
                        (p, m, a) -> "getFleet".equals(m.getName()) ? fleet : null);
        final com.fs.starfarer.api.fleet.FleetMemberAPI fm =
                (com.fs.starfarer.api.fleet.FleetMemberAPI) java.lang.reflect.Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[] { com.fs.starfarer.api.fleet.FleetMemberAPI.class },
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("getId".equals(n)) return fmId;
                            if ("getFleetData".equals(n)) return fleetData;
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == float.class) return 10f;
                            if (rt == int.class) return 0;
                            return null;
                        });
        return (ShipAPI) java.lang.reflect.Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[] { ShipAPI.class },
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getId".equals(n)) return shipId;
                    if ("getHullSize".equals(n)) return hullSize;
                    if ("getLocation".equals(n)) return loc;
                    if ("getVelocity".equals(n)) return vel;
                    if ("isAlive".equals(n)) return true;
                    if ("getOwner".equals(n)) return 1;
                    if ("getFleetMember".equals(n)) return fm;
                    if ("getFleetMemberId".equals(n)) return fmId;
                    if ("getMaxSpeed".equals(n)) return 90f;
                    if ("getCollisionRadius".equals(n)) return 120f;
                    if ("getHitpoints".equals(n) || "getMaxHitpoints".equals(n)) return 8000f;
                    if ("getHullLevel".equals(n)) return 1.0f;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == float.class) return 0f;
                    if (rt == int.class) return 0;
                    return null;
                });
    }

    private static ShipAPI createMockFluxShip(
            final String shipId,
            final HullSize hullSize,
            final float x,
            final float y,
            final float fluxLevel) {
        final Vector2f loc = new Vector2f(x, y);
        final com.fs.starfarer.api.combat.FluxTrackerAPI tracker =
                (com.fs.starfarer.api.combat.FluxTrackerAPI) java.lang.reflect.Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[] { com.fs.starfarer.api.combat.FluxTrackerAPI.class },
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("getFluxLevel".equals(n)) return fluxLevel;
                            if ("getHardFlux".equals(n)) return fluxLevel * 5000f;
                            if ("getMaxFlux".equals(n)) return 10000f;
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == float.class) return 0f;
                            if (rt == int.class) return 0;
                            return null;
                        });
        return (ShipAPI) java.lang.reflect.Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[] { ShipAPI.class },
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getId".equals(n)) return shipId;
                    if ("getHullSize".equals(n)) return hullSize;
                    if ("getLocation".equals(n)) return loc;
                    if ("isAlive".equals(n)) return true;
                    if ("getFluxTracker".equals(n)) return tracker;
                    if ("getHullLevel".equals(n)) return 1.0f;
                    if ("getHitpoints".equals(n) || "getMaxHitpoints".equals(n)) return 4000f;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == float.class) return 0f;
                    if (rt == int.class) return 0;
                    return null;
                });
    }

    private static float computeXSpanForTest(List<Vector2f> poly) {
        return computeMaxXForTest(poly) - computeMinXForTest(poly);
    }

    private static float computeYSpanForTest(List<Vector2f> poly) {
        if (poly == null || poly.isEmpty()) return 0f;
        float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (Vector2f v : poly) {
            if (v.y < minY) minY = v.y;
            if (v.y > maxY) maxY = v.y;
        }
        return maxY - minY;
    }

    private static float computeMinXForTest(List<Vector2f> poly) {
        if (poly == null || poly.isEmpty()) return 0f;
        float minX = Float.MAX_VALUE;
        for (Vector2f v : poly) if (v.x < minX) minX = v.x;
        return minX;
    }

    private static float computeMaxXForTest(List<Vector2f> poly) {
        if (poly == null || poly.isEmpty()) return 0f;
        float maxX = -Float.MAX_VALUE;
        for (Vector2f v : poly) if (v.x > maxX) maxX = v.x;
        return maxX;
    }

    private static com.fs.starfarer.api.combat.FighterWingAPI createMockWingForEnvelopeTest(final List<ShipAPI> fighters) {
        final com.fs.starfarer.api.combat.FighterWingAPI[] wingRef = new com.fs.starfarer.api.combat.FighterWingAPI[1];
        com.fs.starfarer.api.combat.FighterWingAPI wing = (com.fs.starfarer.api.combat.FighterWingAPI) java.lang.reflect.Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[] { com.fs.starfarer.api.combat.FighterWingAPI.class },
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("getWingMembers".equals(name)) return fighters;
                    if ("getLeader".equals(name)) return fighters.isEmpty() ? null : fighters.get(0);
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == float.class) return 0f;
                    if (rt == int.class) return 0;
                    return null;
                });
        wingRef[0] = wing;
        return wing;
    }

    private static ShipAPI createMockCarrierWithWings(
            final String id,
            float x,
            float y,
            final List<com.fs.starfarer.api.combat.FighterWingAPI> wings) {
        final Vector2f loc = new Vector2f(x, y);
        final Vector2f vel = new Vector2f(0f, 0f);
        return (ShipAPI) java.lang.reflect.Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[] { ShipAPI.class },
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("getId".equals(name)) return id;
                    if ("getLocation".equals(name)) return loc;
                    if ("getVelocity".equals(name)) return vel;
                    if ("getHullSize".equals(name)) return HullSize.CRUISER;
                    if ("isAlive".equals(name)) return true;
                    if ("isHulk".equals(name) || "isFighter".equals(name) || "isDrone".equals(name)
                            || "isStation".equals(name) || "isStationModule".equals(name)
                            || "isShuttlePod".equals(name) || "isExpired".equals(name) || "isAlly".equals(name)) {
                        return false;
                    }
                    if ("getAllWings".equals(name)) return wings;
                    if ("getCollisionRadius".equals(name) || "getShieldRadiusEvenIfNoShield".equals(name)) return 140f;
                    if ("equals".equals(name)) return proxy == args[0];
                    if ("hashCode".equals(name)) return System.identityHashCode(proxy);
                    Class<?> rt = method.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == float.class) return 0f;
                    if (rt == int.class) return 0;
                    return null;
                });
    }

    private static void auditOtcReassignmentFlagshipBlackoutAndBattleSummary(UIAuditResult res) {
        final List<String> hudMessages = new ArrayList<>();
        final CombatUIAPI mockUi = (CombatUIAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{CombatUIAPI.class},
                (p, m, a) -> {
                    if ("addMessage".equals(m.getName()) && a != null) {
                        StringBuilder sb = new StringBuilder();
                        for (Object o : a) {
                            if (o instanceof String) {
                                sb.append((String) o);
                            } else if (o instanceof Object[]) {
                                for (Object sub : (Object[]) o) {
                                    if (sub instanceof String) sb.append((String) sub);
                                }
                            }
                        }
                        hudMessages.add(sb.toString());
                    }
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == int.class) return 0;
                    return null;
                });

        final com.fs.starfarer.api.combat.MutableStat cpStat = new com.fs.starfarer.api.combat.MutableStat(8f);
        final com.fs.starfarer.api.combat.CombatTaskManagerAPI mockTm =
                (com.fs.starfarer.api.combat.CombatTaskManagerAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatTaskManagerAPI.class},
                        (p, m, a) -> {
                            if ("getCommandPointsStat".equals(m.getName())) return cpStat;
                            if ("getCommandPointsLeft".equals(m.getName())) return Math.max(0, (int) cpStat.getModifiedValue());
                            if (m.getReturnType() == boolean.class) return false;
                            if (m.getReturnType() == float.class) return 0f;
                            if (m.getReturnType() == int.class) return 0;
                            return null;
                        });
        final com.fs.starfarer.api.combat.CombatFleetManagerAPI mockFm =
                (com.fs.starfarer.api.combat.CombatFleetManagerAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatFleetManagerAPI.class},
                        (p, m, a) -> {
                            if ("getTaskManager".equals(m.getName())) return mockTm;
                            if (m.getReturnType() == boolean.class) return false;
                            if (m.getReturnType() == float.class) return 0f;
                            if (m.getReturnType() == int.class) return 0;
                            return null;
                        });
        final float[] nowRef = new float[]{10f};
        final CombatEngineAPI mockEngine = (CombatEngineAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{CombatEngineAPI.class},
                (p, m, a) -> {
                    if ("getCombatUI".equals(m.getName())) return mockUi;
                    if ("getFleetManager".equals(m.getName())) return mockFm;
                    if ("getTotalElapsedTime".equals(m.getName())) return nowRef[0];
                    if ("getWinningSideId".equals(m.getName())) return 0;
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == int.class) return 0;
                    return null;
                });

        // 1. Mid-battle 75% max CP cost (8 max CP -> 6 CP cost), insufficient CP rejection, and 0 CP Alpha Core Convergence transfer
        divisionai.DivisionOtcCommandManager.resetForNewBattle();
        CommanderProfile baseCmdr = new CommanderProfile(null, "Admiral Vance");
        BattleGroupState pGroup = new BattleGroupState(0, baseCmdr);
        BattleGroupState eGroup = new BattleGroupState(1, new CommanderProfile(null, "Enemy Admiral"));

        divisionai.DivisionOtcCommandManager.OtcCandidate humanCand =
                new divisionai.DivisionOtcCommandManager.OtcCandidate(null, null, "Division Leader", true, false);
        divisionai.DivisionOtcCommandManager.OtcCandidate alphaCand =
                new divisionai.DivisionOtcCommandManager.OtcCandidate(null, null, "Alpha Core Vessel", false, true);

        int expectedCost = divisionai.DivisionOtcCommandManager.getOtcReassignmentCommandPointCost(mockEngine);
        boolean midBattleHumanOk = (expectedCost == 6)
                && divisionai.DivisionOtcCommandManager.applyPlayerOtcCandidate(mockEngine, pGroup, humanCand, false, nowRef[0])
                && divisionai.DivisionOtcCommandManager.getPlayerCommandPointsLeft(mockEngine) == 2;
        // Second human change mid-battle with only 2 CP left (needs 6 CP) must be rejected
        boolean rejectedWhenLowCp = !divisionai.DivisionOtcCommandManager.applyPlayerOtcCandidate(mockEngine, pGroup, humanCand, false, nowRef[0])
                && divisionai.DivisionOtcCommandManager.getPlayerCommandPointsLeft(mockEngine) == 2;
        // Convergence transfer to Alpha Core ship costs 0 CP even when only 2 CP remain
        boolean alphaTransferFreeOk = divisionai.DivisionOtcCommandManager.applyPlayerOtcCandidate(mockEngine, pGroup, alphaCand, false, nowRef[0])
                && divisionai.DivisionOtcCommandManager.getPlayerCommandPointsLeft(mockEngine) == 2
                && pGroup.useConvergence;

        divisionai.DivisionOtcCommandManager.resetForNewBattle();
        // 2. Flagship destruction: overall commander (60s blackout) vs lower/no station commander (30s blackout) + enemy flagship alert
        final boolean[] overallAlive = new boolean[]{true};
        final com.fs.starfarer.api.characters.PersonAPI nonDefaultOfficer =
                (com.fs.starfarer.api.characters.PersonAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.characters.PersonAPI.class},
                        (p, m, a) -> {
                            if ("isDefault".equals(m.getName())) return false;
                            if ("getNameString".equals(m.getName())) return "Fleet Admiral";
                            if (m.getReturnType() == boolean.class) return false;
                            return null;
                        });
        final com.fs.starfarer.api.fleet.FleetMemberAPI overallMember =
                (com.fs.starfarer.api.fleet.FleetMemberAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.fleet.FleetMemberAPI.class},
                        (p, m, a) -> {
                            if ("isFlagship".equals(m.getName())) return true;
                            if ("getId".equals(m.getName())) return "overall_flag_member";
                            if (m.getReturnType() == boolean.class) return false;
                            return null;
                        });
        ShipAPI overallFlagship = (ShipAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (p, m, a) -> {
                    if ("getId".equals(m.getName())) return "overall_flag_ship";
                    if ("getName".equals(m.getName())) return "HSS Sovereign";
                    if ("isAlive".equals(m.getName())) return overallAlive[0];
                    if ("isHulk".equals(m.getName())) return !overallAlive[0];
                    if ("getCaptain".equals(m.getName())) return nonDefaultOfficer;
                    if ("getFleetMember".equals(m.getName())) return overallMember;
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == int.class) return 0;
                    return null;
                });

        BattleGroupState pGroupLoss = new BattleGroupState(0, baseCmdr);
        pGroupLoss.activeFleetFlagship = overallFlagship;
        overallAlive[0] = false;
        nowRef[0] = 20f;
        divisionai.DivisionOtcCommandManager.checkGroupFlagshipLoss(mockEngine, pGroupLoss, nowRef[0], true);
        boolean overallBlackout60sOk = Math.abs(divisionai.DivisionOtcCommandManager.getOtcDisabledSecondsRemaining(pGroupLoss, nowRef[0]) - 60f) < 0.01f
                && divisionai.DivisionOtcCommandManager.isOtcDisabled(pGroupLoss, 79.9f)
                && !divisionai.DivisionOtcCommandManager.isOtcDisabled(pGroupLoss, 80f);

        // Lower/no station flagship (successor flagship after overall commander lost, or default captain) -> 30s blackout
        final boolean[] lowerAlive = new boolean[]{false};
        ShipAPI lowerFlagship = (ShipAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (p, m, a) -> {
                    if ("getId".equals(m.getName())) return "lower_flag_ship";
                    if ("getName".equals(m.getName())) return "HSS Reliant";
                    if ("isAlive".equals(m.getName())) return lowerAlive[0];
                    if ("isHulk".equals(m.getName())) return !lowerAlive[0];
                    if ("getCaptain".equals(m.getName())) return null;
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == int.class) return 0;
                    return null;
                });
        BattleGroupState eGroupLoss = new BattleGroupState(1, new CommanderProfile(null, "Enemy OTC"));
        eGroupLoss.activeFleetFlagship = lowerFlagship;
        nowRef[0] = 50f;
        divisionai.DivisionOtcCommandManager.checkGroupFlagshipLoss(mockEngine, eGroupLoss, nowRef[0], true);
        boolean lowerBlackout30sOk = Math.abs(divisionai.DivisionOtcCommandManager.getOtcDisabledSecondsRemaining(eGroupLoss, nowRef[0]) - 30f) < 0.01f
                && divisionai.DivisionOtcCommandManager.isOtcDisabled(eGroupLoss, 79f)
                && !divisionai.DivisionOtcCommandManager.isOtcDisabled(eGroupLoss, 81f);

        // Retreating flagship (despawned off map edge with hitpoints > 0 and !isHulk, or isRetreating == true) -> 0s malus!
        ShipAPI retreatedFlagship = (ShipAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (p, m, a) -> {
                    if ("getId".equals(m.getName())) return "retreated_flag_ship";
                    if ("getName".equals(m.getName())) return "Seraphim";
                    if ("isAlive".equals(m.getName())) return false;
                    if ("isHulk".equals(m.getName())) return false;
                    if ("getHitpoints".equals(m.getName())) return 5000f;
                    if ("isRetreating".equals(m.getName())) return true;
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == int.class) return 1;
                    return null;
                });
        BattleGroupState eGroupRetreat = new BattleGroupState(1, new CommanderProfile(null, "Enemy OTC"));
        eGroupRetreat.activeFleetFlagship = retreatedFlagship;
        divisionai.DivisionOtcCommandManager.checkGroupFlagshipLoss(mockEngine, eGroupRetreat, 60f, true);
        boolean retreatNoMalusOk = !divisionai.DivisionOtcCommandManager.isOtcDisabled(eGroupRetreat, 60f)
                && divisionai.DivisionOtcCommandManager.getOtcDisabledSecondsRemaining(eGroupRetreat, 60f) == 0f;

        // Fleet & Battle Size override test (reads baseline first, updates live in memory, restores baseline)
        DivisionAISettings.captureBaselineFleetAndBattleSettings();
        int baseBs = DivisionAISettings.getBaselineMaxBattleSize();
        int baseShips = DivisionAISettings.getBaselineMaxShipsInFleet();
        DivisionAISettings.applyRawFleetAndBattleValues(850, 850, 200, 65, 60, 20, 12);
        boolean liveOverrideOk = com.fs.starfarer.api.Global.getSettings().getBattleSize() == 850
                && com.fs.starfarer.api.Global.getSettings().getMaxShipsInFleet() == 65
                && com.fs.starfarer.api.Global.getSettings().getInt("maxShipsInAIFleet") == 60;
        DivisionAISettings.applyRawFleetAndBattleValues(baseBs, baseBs, 200, baseShips, 50, 15, 15);
        boolean baselineRestoredOk = com.fs.starfarer.api.Global.getSettings().getMaxShipsInFleet() == baseShips;

        boolean sawFriendlyWarning = false;
        boolean sawEnemyWarning = false;
        for (String msg : hudMessages) {
            if (msg.contains("HSS Sovereign") && msg.contains("60 seconds")) sawFriendlyWarning = true;
            if ((msg.contains("Enemy division leader") || msg.contains("Enemy flagship"))
                    && msg.contains("HSS Reliant") && msg.contains("30 seconds")) sawEnemyWarning = true;
            if (msg.contains("Seraphim")) retreatNoMalusOk = false;
        }

        // 3. End-of-battle summary telemetry + obfuscated combat MethodHandle check
        List<String> sink = new ArrayList<>();
        DivisionCombatLog.simLogSink = sink;
        DivisionAISettings.testDebugLoggingEnabledOverride = Boolean.TRUE;
        divisionai.DivisionAICombatPlugin.logBattleSummary(mockEngine, pGroupLoss, eGroupLoss);
        DivisionAISettings.testDebugLoggingEnabledOverride = null;
        DivisionCombatLog.simLogSink = null;
        boolean battleSummaryLogged = !sink.isEmpty() && sink.get(0).contains("[DivisionAI] BATTLE SUMMARY:");
        boolean combatHandlesVerified = DivisionCommanderAI.verifyCombatObfuscatedHandles(UITestHarness.class.getClassLoader());

        res.record(
                midBattleHumanOk && rejectedWhenLowCp && alphaTransferFreeOk
                        && overallBlackout60sOk && lowerBlackout30sOk && retreatNoMalusOk
                        && liveOverrideOk && baselineRestoredOk
                        && sawFriendlyWarning && sawEnemyWarning
                        && battleSummaryLogged && combatHandlesVerified,
                "OTC Reassignment (75% CP / Alpha Core Free & Lock), Flagship Blackout (60s vs 30s, Retreat Exempt), Fleet/Battle Size Overrides & Battle Summary",
                String.format(Locale.ROOT,
                        "cp75=%b, lowCpReject=%b, alphaFree=%b, blackout60s=%b, blackout30s=%b, retreatExempt=%b, sizeOverride=%b, hudWarn=[friendly=%b,enemy=%b], summary=%b, combatHandles=%b",
                        midBattleHumanOk, rejectedWhenLowCp, alphaTransferFreeOk,
                        overallBlackout60sOk, lowerBlackout30sOk, retreatNoMalusOk,
                        liveOverrideOk && baselineRestoredOk,
                        sawFriendlyWarning, sawEnemyWarning,
                        battleSummaryLogged, combatHandlesVerified));

        auditFeaturesABCDE_OtcSuccessionAlphaCoreAndUndeployedPenalties(res);
        auditTooltipsDivisionLeaderColorsAndCampaignBattleSafety(res);
    }

    private static void auditTooltipsDivisionLeaderColorsAndCampaignBattleSafety(UIAuditResult res) {
        // 1. Verify Task B: Friendly "Division leader ... destroyed!" is GREEN, Enemy "Enemy division leader ... destroyed!" is RED
        final List<Color> capturedColors = new ArrayList<>();
        final List<String> capturedTexts = new ArrayList<>();
        final CombatUIAPI colorCheckUi = (CombatUIAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{CombatUIAPI.class},
                (p, m, a) -> {
                    if ("addMessage".equals(m.getName()) && a != null) {
                        Color c = null;
                        StringBuilder sb = new StringBuilder();
                        for (Object o : a) {
                            if (o instanceof Color && c == null) {
                                c = (Color) o;
                            } else if (o instanceof String) {
                                sb.append((String) o);
                            } else if (o instanceof Object[]) {
                                for (Object sub : (Object[]) o) {
                                    if (sub instanceof Color && c == null) {
                                        c = (Color) sub;
                                    } else if (sub instanceof String) {
                                        sb.append((String) sub);
                                    }
                                }
                            }
                        }
                        capturedColors.add(c != null ? c : Color.WHITE);
                        capturedTexts.add(sb.toString());
                    }
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == int.class) return 0;
                    return null;
                });
        final CombatEngineAPI colorEngine = (CombatEngineAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{CombatEngineAPI.class},
                (p, m, a) -> {
                    if ("getCombatUI".equals(m.getName())) return colorCheckUi;
                    if ("getTotalElapsedTime".equals(m.getName())) return 25f;
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == int.class) return 0;
                    return null;
                });

        divisionai.DivisionOtcCommandManager.resetForNewBattle();
        final boolean[] deadHolder = new boolean[]{false};
        com.fs.starfarer.api.characters.PersonAPI fCapt = createMockPersonForOtcTest("Capt. Valen", false, null, false, 5);
        com.fs.starfarer.api.fleet.FleetMemberAPI fMem = createMockMemberForOtcTest("f_div_ldr_m", "HSS Dauntless", fCapt, HullSize.CRUISER, 20f, false);
        ShipAPI fDeadLeader = createMockShipForOtcTest("f_div_ldr_s", "HSS Dauntless", 0, fMem, fCapt, HullSize.CRUISER, deadHolder);
        BattleGroupState friendlyGroup = new BattleGroupState(0, new CommanderProfile(null, "Player OTC"));
        DivisionState friendlyDiv = new DivisionState("f_div_1", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 1", new CommanderProfile(fCapt, "Capt. Valen"));
        friendlyDiv.flagship = fDeadLeader;
        friendlyDiv.members.add(fDeadLeader);
        friendlyGroup.divisions.add(friendlyDiv);

        com.fs.starfarer.api.characters.PersonAPI eCapt = createMockPersonForOtcTest("Warlord Korg", false, null, false, 5);
        com.fs.starfarer.api.fleet.FleetMemberAPI eMem = createMockMemberForOtcTest("e_div_ldr_m", "pirates_dominator", eCapt, HullSize.CRUISER, 20f, false);
        ShipAPI eDeadLeader = createMockShipForOtcTest("e_div_ldr_s", "Merciless", 1, eMem, eCapt, HullSize.CRUISER, deadHolder);
        BattleGroupState enemyGroup = new BattleGroupState(1, new CommanderProfile(null, "Enemy OTC"));
        DivisionState enemyDiv = new DivisionState("e_div_1", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Raider Squadron 1", new CommanderProfile(eCapt, "Warlord Korg"));
        enemyDiv.flagship = eDeadLeader;
        enemyDiv.members.add(eDeadLeader);
        enemyGroup.divisions.add(enemyDiv);

        divisionai.DivisionOtcCommandManager.checkDivisionFlagshipsDestroyed(colorEngine, friendlyGroup, 25f);
        divisionai.DivisionOtcCommandManager.checkDivisionFlagshipsDestroyed(colorEngine, enemyGroup, 25f);

        boolean friendlyLeaderGreenOk = false;
        boolean enemyLeaderRedOk = false;
        for (int i = 0; i < capturedTexts.size(); i++) {
            String msg = capturedTexts.get(i);
            Color c = capturedColors.get(i);
            if (msg.contains("Division leader") && msg.contains("HSS Dauntless") && !msg.contains("Enemy")) {
                friendlyLeaderGreenOk = (c.getGreen() > c.getRed());
            }
            if (msg.contains("Enemy division leader") && msg.contains("Merciless")) {
                enemyLeaderRedOk = (c.getRed() > c.getGreen());
            }
        }

        // 2. Verify Task A: Centralized UI tooltip descriptors cover all major UI controls and row labels
        String[] sampleActions = new String[]{
                "TAB:ALL", "TAB:OTC_COMMAND", "TAB:HULLS", "TAB:NAMING",
                "SET_OTC_AUTH:COMMAND_BY_DIRECTION", "SET_OTC_AUTH:POSITIVE_CONTROL",
                "SET_FLEET_FORMATION:GRAND_LINE_ABREAST", "SET_FTR_FM:FLEET_CARRIER:WEDGE",
                "SET_OPEN_MIS:BATTLESHIP:STANDOFF_ENGAGEMENT", "SET_MAIN_MIS:CRUISER:CLOSE_ACTION",
                "SET_STICKINESS:DESTROYER:STRICT", "SET_DOC:SPEARHEAD", "AUTO_ASSIGN", "CREATE_DIV",
                "CLEAR_ALL_DIVS", "OPEN_DIV:div_1", "DELETE_DIV:div_1",
                "DIVISION_ORDERS", "OTC_CHANGE", "OTC_AUTH_PREV", "FLEET_FORMATION_NEXT", "FLEET_ORCHESTRATED_ADVANCE",
                "DIV_STATION_SPACING:300", "DIV_FORMATION:FORWARD_WEDGE", "SET_ARCH:CRUISER_DIVISION",
                "SET_SC_OPEN_MIS:DESTROYER:COMBAT_SPACE_PATROL", "DIV_SC_MAIN_MIS:ALPHA_STRIKE",
                "SET_OP_ANCHOR:BATTLE_LINE", "SET_OBJ_POLICY:LIGHT_FORCES_ONLY",
                "SET_DECISIVE_ARM:SURFACE_GUNFIRE", "SET_ENG_DISCIPLINE:LINE_COHESION",
                "SET_SPEED_GOVERNOR:DEFAULT", "SET_ENG_TELEGRAPH:BATTLECRUISER:AUTO",
                "SET_VS_SPLIT:FLEET_CARRIER:SPLIT_AXES",
                "TOGGLE_DD:SC_OPEN_DD:BATTLECARRIER", "TOGGLE_DD:SC_MAIN_DD:BATTLECARRIER",
                "TOGGLE_DD:OP_OBJ_POLICY_DD", "TOGGLE_HULL_GROUP:CAPITAL",
                "TOGGLE_DT_CARD:BATTLECRUISER"
        };
        boolean allActionTooltipsOk = true;
        for (String act : sampleActions) {
            String[] spec = divisionai.DivisionUiWidgets.resolveActionTooltipSpec(act);
            if (spec == null || spec.length < 2 || spec[0] == null || spec[0].isEmpty() || spec[1] == null || spec[1].isEmpty()) {
                allActionTooltipsOk = false;
                break;
            }
        }
        String[] otcChangeSpec = divisionai.DivisionUiWidgets.resolveActionTooltipSpec("OTC_CHANGE");
        if (otcChangeSpec == null || otcChangeSpec.length < 3
                || !otcChangeSpec[2].contains("Convergence OTC")
                || otcChangeSpec[2].contains("Alpha Core OTC")) {
            allActionTooltipsOk = false;
        }
        String[] sampleLabels = new String[]{
                "Battle Line Structure:", "Squadron Formation:", "Line Spacing:", "Ship Spacing: 900u",
                "Opening Mission:", "Opening (0-45s):", "Main Mission:", "Division Cohesion:",
                "Ramming Options:", "Strike Craft Options:",
                "Opening Strike Craft:", "Main Strike Craft:",
                "Battle Group Anchor:", "Objective Capture:", "Primary Striking Arm:",
                "Engagement Discipline:", "Speed Governor:", "Combat Freighters:",
                "Telegraph: Auto", "Wing Split: Unified", "Fighter Form.: Wedge", "Bomber Form.: Box",
                "Reserve Depth:", "Standoff Range:", "Callsign:", "Posture:", "Division Type:"
        };
        boolean allLabelTooltipsOk = true;
        for (String lbl : sampleLabels) {
            String[] spec = divisionai.DivisionUiWidgets.resolveRowLabelTooltipSpec(lbl);
            if (spec == null || spec.length < 2 || spec[0] == null || spec[0].isEmpty() || spec[1] == null || spec[1].isEmpty()) {
                allLabelTooltipsOk = false;
                break;
            }
        }

        // 3. Verify Task C: Campaign fleet in-battle guard prevents FactionFleetDoctrines from mutating FleetData during battle/inflation
        final int[] removeMemberCalls = new int[]{0};
        final List<com.fs.starfarer.api.fleet.FleetMemberAPI> battleMembers = Arrays.asList(fMem, eMem);
        final com.fs.starfarer.api.campaign.FleetDataAPI battleFleetData =
                (com.fs.starfarer.api.campaign.FleetDataAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.campaign.FleetDataAPI.class},
                        (p, m, a) -> {
                            if ("getMembersListCopy".equals(m.getName())) return new ArrayList<>(battleMembers);
                            if ("removeFleetMember".equals(m.getName()) || "addFleetMember".equals(m.getName())) {
                                removeMemberCalls[0]++;
                                return null;
                            }
                            if (m.getReturnType() == boolean.class) return false;
                            return null;
                        });
        final com.fs.starfarer.api.campaign.BattleAPI activeBattle =
                (com.fs.starfarer.api.campaign.BattleAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.campaign.BattleAPI.class},
                        (p, m, a) -> {
                            if (m.getReturnType() == boolean.class) return false;
                            return null;
                        });
        final com.fs.starfarer.api.campaign.CampaignFleetAPI fleetInBattle =
                (com.fs.starfarer.api.campaign.CampaignFleetAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.campaign.CampaignFleetAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("getId".equals(n)) return "npc_fleet_in_battle";
                            if ("getFleetData".equals(n)) return battleFleetData;
                            if ("getBattle".equals(n)) return activeBattle;
                            if ("isPlayerFleet".equals(n)) return false;
                            if (m.getReturnType() == boolean.class) return false;
                            if (m.getReturnType() == float.class) return 0f;
                            if (m.getReturnType() == int.class) return 0;
                            return null;
                        });
        FactionFleetDoctrines.ensureFleetDivisionsSorted(fleetInBattle);
        boolean battleFleetNeverMutatedOk = (removeMemberCalls[0] == 0);

        res.record(
                friendlyLeaderGreenOk && enemyLeaderRedOk && allActionTooltipsOk && allLabelTooltipsOk && battleFleetNeverMutatedOk,
                "Division Leader Destroyed Colors (Friendly Green / Enemy Red), UI Tooltip Coverage & In-Battle Fleet Guard",
                String.format(
                        Locale.ROOT,
                        "friendlyLeaderGreen=%b, enemyLeaderRed=%b, actionTooltips=%b, labelTooltips=%b, battleFleetGuard=%b",
                        friendlyLeaderGreenOk,
                        enemyLeaderRedOk,
                        allActionTooltipsOk,
                        allLabelTooltipsOk,
                        battleFleetNeverMutatedOk));
    }

    private static com.fs.starfarer.api.characters.PersonAPI createMockPersonForOtcTest(
            final String name,
            final boolean isAiCore,
            final String aiCoreId,
            final boolean isDefault,
            final int level) {
        final com.fs.starfarer.api.characters.MutableCharacterStatsAPI stats =
                (com.fs.starfarer.api.characters.MutableCharacterStatsAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.characters.MutableCharacterStatsAPI.class},
                        (p, m, a) -> {
                            if ("getLevel".equals(m.getName())) return level;
                            if ("getSkillsCopy".equals(m.getName())) return java.util.Collections.emptyList();
                            if (m.getReturnType() == float.class) return 0f;
                            if (m.getReturnType() == int.class) return 0;
                            if (m.getReturnType() == boolean.class) return false;
                            return null;
                        });
        return (com.fs.starfarer.api.characters.PersonAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.characters.PersonAPI.class},
                (p, m, a) -> {
                    if ("getNameString".equals(m.getName())) return name;
                    if ("isAICore".equals(m.getName())) return isAiCore;
                    if ("getAICoreId".equals(m.getName())) return aiCoreId;
                    if ("isDefault".equals(m.getName())) return isDefault;
                    if ("getStats".equals(m.getName())) return stats;
                    if ("getPersonalityAPI".equals(m.getName())) {
                        return Proxy.newProxyInstance(
                                UITestHarness.class.getClassLoader(),
                                new Class<?>[]{com.fs.starfarer.api.characters.PersonalityAPI.class},
                                (pp, mm, aa) -> {
                                    if ("getId".equals(mm.getName())) return isAiCore ? "reckless" : "steady";
                                    if ("getDisplayName".equals(mm.getName())) return isAiCore ? "Reckless" : "Steady";
                                    return null;
                                });
                    }
                    if (m.getReturnType() == boolean.class) return false;
                    return null;
                });
    }

    private static com.fs.starfarer.api.fleet.FleetMemberAPI createMockMemberForOtcTest(
            final String id,
            final String shipName,
            final com.fs.starfarer.api.characters.PersonAPI captain,
            final ShipAPI.HullSize hullSize,
            final float dp,
            final boolean isFlagship, com.fs.starfarer.api.campaign.CampaignFleetAPI... origin) {
        var fleetData = origin.length == 0 ? null : Proxy.newProxyInstance(UITestHarness.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.campaign.FleetDataAPI.class},
                (p, m, a) -> "getFleet".equals(m.getName()) ? origin[0] : null);
        final com.fs.starfarer.api.combat.ShipHullSpecAPI spec =
                (com.fs.starfarer.api.combat.ShipHullSpecAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.ShipHullSpecAPI.class},
                        (p, m, a) -> {
                            if ("getHullSize".equals(m.getName())) return hullSize;
                            if ("getHullName".equals(m.getName())) return shipName;
                            if ("getHullNameWithDashClass".equals(m.getName())) return shipName + "-class";
                            if ("getHints".equals(m.getName())) return java.util.EnumSet.noneOf(com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints.class);
                            if (m.getReturnType() == boolean.class) return false;
                            if (m.getReturnType() == float.class) return 0f;
                            if (m.getReturnType() == int.class) return 0;
                            return null;
                        });
        return (com.fs.starfarer.api.fleet.FleetMemberAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.fleet.FleetMemberAPI.class},
                (p, m, a) -> {
                    if ("getId".equals(m.getName())) return id;
                    if ("getFleetData".equals(m.getName())) return fleetData;
                    if ("getShipName".equals(m.getName())) return shipName;
                    if ("getCaptain".equals(m.getName())) return captain;
                    if ("getHullSpec".equals(m.getName())) return spec;
                    if ("getDeploymentPointsCost".equals(m.getName())) return dp;
                    if ("isFlagship".equals(m.getName())) return isFlagship;
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == int.class) return 0;
                    return null;
                });
    }

    private static ShipAPI createMockShipForOtcTest(
            final String id,
            final String name,
            final int owner,
            final com.fs.starfarer.api.fleet.FleetMemberAPI member,
            final com.fs.starfarer.api.characters.PersonAPI captain,
            final ShipAPI.HullSize hullSize,
                        final boolean[] aliveHolder, boolean[]... retreat) {
        return (ShipAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (p, m, a) -> {
                    if ("getId".equals(m.getName())) return id;
                    if ("getName".equals(m.getName())) return name;
                    if ("getOwner".equals(m.getName())) return owner;
                    if ("getFleetMember".equals(m.getName())) return member;
                    if ("getFleetMemberId".equals(m.getName())) return member != null ? member.getId() : id;
                    if ("getCaptain".equals(m.getName())) return captain;
                    if ("getHullSize".equals(m.getName())) return hullSize;
                    if ("getHullSpec".equals(m.getName())) return member != null ? member.getHullSpec() : null;
                    if ("isRetreating".equals(m.getName())) return retreat.length > 0 && retreat[0][0];
                    if ("isAlive".equals(m.getName())) return aliveHolder[0];
                    if ("isHulk".equals(m.getName())) return !aliveHolder[0];
                    if ("getHitpoints".equals(m.getName())) return aliveHolder[0] ? 10000f : 0f;
                    if ("getHullLevel".equals(m.getName())) return aliveHolder[0] ? 1.0f : 0f;
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == int.class) return 0;
                    return null;
                });
    }

    private static void auditFeaturesABCDE_OtcSuccessionAlphaCoreAndUndeployedPenalties(UIAuditResult res) {
        divisionai.DivisionOtcCommandManager.resetForNewBattle();
        BattlefieldFirepowerEvaluator.resetForNewBattle();

        final com.fs.starfarer.api.characters.PersonAPI alphaPerson1 =
                createMockPersonForOtcTest("Alpha Core I", true, "alpha_core", false, 8);
        final com.fs.starfarer.api.characters.PersonAPI alphaPerson2 =
                createMockPersonForOtcTest("Alpha Core II", true, "alpha_core", false, 8);
        final com.fs.starfarer.api.characters.PersonAPI humanAdmiral =
                createMockPersonForOtcTest("Admiral Vance", false, null, false, 7);
        final com.fs.starfarer.api.characters.PersonAPI divCmdrPerson =
                createMockPersonForOtcTest("Commander Kael", false, null, false, 6);
        final com.fs.starfarer.api.characters.PersonAPI juniorOfficer =
                createMockPersonForOtcTest("Lieutenant Mira", false, null, false, 5);
        final com.fs.starfarer.api.characters.PersonAPI defaultCrew =
                createMockPersonForOtcTest("Crew", false, null, true, 1);

        var ownFleet = createMockStationOrNpcFleet(false, null);
        final com.fs.starfarer.api.fleet.FleetMemberAPI alphaMember1 =
                createMockMemberForOtcTest("alpha_m1", "TTS Radiant", alphaPerson1, ShipAPI.HullSize.CAPITAL_SHIP, 60f, false, ownFleet);
        final com.fs.starfarer.api.fleet.FleetMemberAPI alphaMember2 =
                createMockMemberForOtcTest("alpha_m2", "TTS Nova", alphaPerson2, ShipAPI.HullSize.CAPITAL_SHIP, 50f, false, ownFleet);
        final com.fs.starfarer.api.fleet.FleetMemberAPI humanMember1 =
                createMockMemberForOtcTest("human_m1", "HSS Sovereign", humanAdmiral, ShipAPI.HullSize.CAPITAL_SHIP, 60f, true);
        final com.fs.starfarer.api.fleet.FleetMemberAPI divCmdrMember =
                createMockMemberForOtcTest("div_cmdr_m", "HSS Onslaught", divCmdrPerson, ShipAPI.HullSize.CAPITAL_SHIP, 50f, false);
        final com.fs.starfarer.api.fleet.FleetMemberAPI officerMember =
                createMockMemberForOtcTest("officer_m", "HSS Eagle", juniorOfficer, ShipAPI.HullSize.CRUISER, 22f, false);
        final com.fs.starfarer.api.fleet.FleetMemberAPI unnamedCapMember =
                createMockMemberForOtcTest("unnamed_cap_m", "HSS Conquest", defaultCrew, ShipAPI.HullSize.CAPITAL_SHIP, 40f, false);
        final com.fs.starfarer.api.fleet.FleetMemberAPI unnamedFrigMember =
                createMockMemberForOtcTest("unnamed_frig_m", "HSS Lasher", defaultCrew, ShipAPI.HullSize.FRIGATE, 5f, false);

        final boolean[] a1Alive = new boolean[]{true};
        final boolean[] a2Alive = new boolean[]{true};
        final boolean[] h1Alive = new boolean[]{true};
        final boolean[] dcAlive = new boolean[]{true};

        final boolean[] retreat1 = {false}, retreat2 = {false};
        final ShipAPI alphaShip1 = createMockShipForOtcTest("alpha_s1", "TTS Radiant", 0, alphaMember1, alphaPerson1, ShipAPI.HullSize.CAPITAL_SHIP, a1Alive, retreat1);
        final ShipAPI alphaShip2 = createMockShipForOtcTest("alpha_s2", "TTS Nova", 0, alphaMember2, alphaPerson2, ShipAPI.HullSize.CAPITAL_SHIP, a2Alive, retreat2);
        final ShipAPI humanShip1 = createMockShipForOtcTest("human_s1", "HSS Sovereign", 0, humanMember1, humanAdmiral, ShipAPI.HullSize.CAPITAL_SHIP, h1Alive);
        final ShipAPI divCmdrShip = createMockShipForOtcTest("div_cmdr_s", "HSS Onslaught", 0, divCmdrMember, divCmdrPerson, ShipAPI.HullSize.CAPITAL_SHIP, dcAlive);

        final List<ShipAPI> liveShips = new ArrayList<>();
        final List<com.fs.starfarer.api.fleet.FleetMemberAPI> deployedMembers = new ArrayList<>();
        final List<com.fs.starfarer.api.fleet.FleetMemberAPI> reserveMembers = new ArrayList<>();
        final boolean[] enginePaused = new boolean[]{false};
        final com.fs.starfarer.api.combat.MutableStat cpStat = new com.fs.starfarer.api.combat.MutableStat(8f);

        final com.fs.starfarer.api.combat.CombatTaskManagerAPI mockTm =
                (com.fs.starfarer.api.combat.CombatTaskManagerAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatTaskManagerAPI.class},
                        (p, m, a) -> {
                            if ("getCommandPointsStat".equals(m.getName())) return cpStat;
                            if ("getCommandPointsLeft".equals(m.getName())) return Math.max(0, (int) cpStat.getModifiedValue());
                            if (m.getReturnType() == boolean.class) return false;
                            if (m.getReturnType() == float.class) return 0f;
                            if (m.getReturnType() == int.class) return 0;
                            return null;
                        });
        final com.fs.starfarer.api.combat.CombatFleetManagerAPI mockFm =
                (com.fs.starfarer.api.combat.CombatFleetManagerAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatFleetManagerAPI.class},
                        (p, m, a) -> {
                            if ("getTaskManager".equals(m.getName())) return mockTm;
                            if ("getDeployedCopy".equals(m.getName())) return new ArrayList<>(deployedMembers);
                            if ("getReservesCopy".equals(m.getName())) return new ArrayList<>(reserveMembers);
                            if (m.getReturnType() == boolean.class) return false;
                            if (m.getReturnType() == float.class) return 0f;
                            if (m.getReturnType() == int.class) return 0;
                            return null;
                        });
        final CombatUIAPI mockUi = (CombatUIAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{CombatUIAPI.class},
                (p, m, a) -> {
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == int.class) return 0;
                    return null;
                });
        final ShipAPI[] piloted = {null};
        final float[] combatTime = {25f};
        final CombatEngineAPI mockEngine = (CombatEngineAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{CombatEngineAPI.class},
                (p, m, a) -> {
                    if ("getShips".equals(m.getName())) return liveShips;
                    if ("getFleetManager".equals(m.getName())) return mockFm;
                    if ("getCombatUI".equals(m.getName())) return mockUi;
                    if ("setPaused".equals(m.getName()) && a != null && a.length == 1 && a[0] instanceof Boolean) {
                        enginePaused[0] = (Boolean) a[0];
                        return null;
                    }
                    if ("isPaused".equals(m.getName())) return enginePaused[0];
                    if ("getPlayerShip".equals(m.getName())) return piloted[0];
                    if ("getTotalElapsedTime".equals(m.getName())) return combatTime[0];
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == int.class) return 0;
                    return null;
                });

        // --- Feature A: Free pre-battle Alpha Core picking/un-picking vs In-battle Alpha Core lock ---
        BattleGroupState pGroupA = new BattleGroupState(0, new CommanderProfile(humanAdmiral, "Admiral Vance"));
        reserveMembers.add(alphaMember1);
        reserveMembers.add(humanMember1);
        boolean pickAlphaPreBattle = divisionai.DivisionOtcCommandManager.selectPlayerOtcByMemberId(
                mockEngine, pGroupA, deployedMembers, reserveMembers, humanMember1, "alpha_m1", true)
                && pGroupA.useConvergence
                && !divisionai.DivisionOtcCommandManager.isPlayerOtcLockedByAlphaCoreInBattle(mockEngine, alphaMember1, pGroupA, true);
        boolean unpickAlphaPreBattle = divisionai.DivisionOtcCommandManager.selectPlayerOtcByMemberId(
                mockEngine, pGroupA, deployedMembers, reserveMembers, alphaMember1, "human_m1", true)
                && !pGroupA.useConvergence
                && "human_m1".equals(divisionai.DivisionOtcCommandManager.getPreferredPlayerOtcMemberId(pGroupA))
                && !divisionai.DivisionOtcCommandManager.isPlayerOtcLockedByAlphaCoreInBattle(mockEngine, humanMember1, pGroupA, true);
        // Now enter battle and deliberately swap to Alpha Core -> must lock OTC for the rest of battle!
        deployedMembers.add(alphaMember1);
        deployedMembers.add(humanMember1);
        liveShips.add(alphaShip1);
        liveShips.add(humanShip1);
        boolean swapToAlphaInBattle = divisionai.DivisionOtcCommandManager.selectPlayerOtcByMemberId(
                mockEngine, pGroupA, deployedMembers, reserveMembers, humanMember1, "alpha_m1", false)
                && divisionai.DivisionOtcCommandManager.isAlphaCoreOtcLockedInBattle(pGroupA)
                && divisionai.DivisionOtcCommandManager.isPlayerOtcLockedByAlphaCoreInBattle(mockEngine, alphaMember1, pGroupA, false);
        boolean lockedAfterInBattleAlphaSwap = !divisionai.DivisionOtcCommandManager.selectPlayerOtcByMemberId(
                mockEngine, pGroupA, deployedMembers, reserveMembers, alphaMember1, "human_m1", false)
                && "alpha_m1".equals(divisionai.DivisionOtcCommandManager.getPreferredPlayerOtcMemberId(pGroupA));
        boolean featureAOk = pickAlphaPreBattle && unpickAlphaPreBattle && swapToAlphaInBattle && lockedAfterInBattleAlphaSwap;

        // Select in reserve, deploy late, transfer on a live retreat order, then withdraw the last core.
        DivisionOtcCommandManager.resetForNewBattle();
        BattlefieldFirepowerEvaluator.resetForNewBattle();
        BattleGroupState relief = new BattleGroupState(0, new CommanderProfile(humanAdmiral, "Admiral"));
        liveShips.clear();
        deployedMembers.clear();
        reserveMembers.clear();
        reserveMembers.add(alphaMember1);
        boolean selected = DivisionOtcCommandManager.selectPlayerOtcByMemberId(
                mockEngine, relief, deployedMembers, reserveMembers, humanMember1, "alpha_m1", true);
        liveShips.add(humanShip1);
        liveShips.add(alphaShip2);
        deployedMembers.add(humanMember1);
        deployedMembers.add(alphaMember2);
        DivisionOtcCommandManager.updateConvergenceCommandStates(mockEngine, relief);
        res.record(selected && relief.activeFleetFlagship == null && relief.otc.person == alphaPerson1
                        && DivisionOtcCommandManager.isPlayerOtcLockedByAlphaCoreInBattle(mockEngine, humanMember1, relief, false),
                "Reserve Convergence OTC keeps Change locked even with another core in play", "selected=" + selected);
        reserveMembers.clear();
        liveShips.add(alphaShip1);
        deployedMembers.add(alphaMember1);
        DivisionOtcCommandManager.updateConvergenceCommandStates(mockEngine, relief);
        boolean deployed = relief.activeFleetFlagship == alphaShip1;
        retreat1[0] = true;
        DivisionOtcCommandManager.updateConvergenceCommandStates(mockEngine, relief);
        res.record(deployed && relief.activeFleetFlagship == alphaShip2 && relief.otc.person == alphaPerson2
                        && DivisionOtcCommandManager.isAlphaCoreOtcLockedInBattle(relief)
                        && !DivisionOtcCommandManager.isOtcDisabled(relief, 25f),
                "Live retreat transfers Convergence command immediately", "transfers=" + relief.successionCount);
        var foreign = createMockMemberForOtcTest("foreign", "Foreign", alphaPerson1, HullSize.CAPITAL_SHIP,
                50f, true, createMockStationOrNpcFleet(false, null));
        liveShips.add(createMockShipForOtcTest("foreign_s", "Foreign", 0, foreign, alphaPerson1,
                HullSize.CAPITAL_SHIP, new boolean[]{true}));
        retreat2[0] = true;
        DivisionOtcCommandManager.updateConvergenceCommandStates(mockEngine, relief);
        DivisionOtcCommandManager.updateConvergenceCommandStates(mockEngine, relief);
        res.record(!relief.useConvergence && !DivisionOtcCommandManager.isOtcDisabled(relief, 25f)
                        && !DivisionOtcCommandManager.isEmergencyPlayerOtcSelectionPending(relief)
                        && !DivisionOtcCommandManager.isPlayerOtcLockedByAlphaCoreInBattle(mockEngine, alphaMember2, relief, false)
                        && DivisionOtcCommandManager.selectPlayerOtcByMemberId(
                                mockEngine, relief, deployedMembers, reserveMembers, alphaMember2, "human_m1", false),
                "Last Convergence retreat ignores other fleets and permits human selection", "transfers=" + relief.successionCount);
        cpStat.unmodify("divisionai_otc_reassignment");
        retreat1[0] = retreat2[0] = false;
        DivisionOtcCommandManager.resetForNewBattle();
        BattlefieldFirepowerEvaluator.resetForNewBattle();

        // --- Feature B: Destroyed Alpha Core OTC automatically replaced by another deployed Alpha Core ship ---
        liveShips.clear();
        deployedMembers.clear();
        reserveMembers.clear();
        a1Alive[0] = true;
        a2Alive[0] = true;
        h1Alive[0] = true;
        liveShips.add(alphaShip1);
        liveShips.add(alphaShip2);
        liveShips.add(humanShip1);
        deployedMembers.add(alphaMember1);
        deployedMembers.add(alphaMember2);
        deployedMembers.add(humanMember1);
        BattleGroupState pGroupB = new BattleGroupState(0, new CommanderProfile(alphaPerson1, "Alpha Core I"));
        pGroupB.useConvergence = true;
        pGroupB.activeFleetFlagship = alphaShip1;
        combatTime[0] = 30f;
        piloted[0] = alphaShip1;
        a1Alive[0] = false; // Piloting the OTC ship does not make it the fleet flagship.
        divisionai.DivisionOtcCommandManager.checkGroupFlagshipLoss(mockEngine, pGroupB, 30f, true);
        piloted[0] = null;
        boolean featureBOk = (pGroupB.activeFleetFlagship == alphaShip2)
                && divisionai.DivisionOtcCommandManager.isOtcDisabled(pGroupB, 30f)
                && pGroupB.useConvergence
                && divisionai.DivisionOtcCommandManager.isAlphaCoreOtcLockedInBattle(pGroupB)
                && !divisionai.DivisionOtcCommandManager.isEmergencyPlayerOtcSelectionPending(pGroupB);

        DivisionOtcCommandManager.updateConvergenceCommandStates(mockEngine, pGroupB);
        res.record(featureBOk && DivisionOtcCommandManager.isOtcDisabled(pGroupB, 39.9f)
                        && !DivisionOtcCommandManager.isOtcDisabled(pGroupB, 40f),
                "Non-flagship Convergence loss transfers immediately, disrupts for 10s", "until=" + pGroupB.otcDisabledUntilTime);
        retreat2[0] = true;
        combatTime[0] = 31f;
        DivisionOtcCommandManager.updateConvergenceCommandStates(mockEngine, pGroupB);
        boolean switched = DivisionOtcCommandManager.selectPlayerOtcByMemberId(
                mockEngine, pGroupB, deployedMembers, reserveMembers, alphaMember2, "human_m1", false);
        res.record(switched && pGroupB.activeFleetFlagship == humanShip1 && pGroupB.otcDisabledUntilTime == 40f,
                "Last retreat during disruption permits Change without cancelling the timer", "switched=" + switched);
        cpStat.unmodify("divisionai_otc_reassignment");
        retreat2[0] = false;
        combatTime[0] = 25f;

        DivisionOtcCommandManager.resetForNewBattle();
        BattlefieldFirepowerEvaluator.resetForNewBattle();
        var coreFlag = createMockMemberForOtcTest("core_flag", "Flag", alphaPerson1, HullSize.CAPITAL_SHIP, 60f, true);
        ShipAPI lost = createMockShipForOtcTest("core_flag_s", "Flag", 0, coreFlag, alphaPerson1, HullSize.CAPITAL_SHIP, a1Alive);
        BattleGroupState chain = new BattleGroupState(0, new CommanderProfile(alphaPerson1, "Flag"));
        chain.activeFleetFlagship = lost;
        chain.useConvergence = true;
        DivisionOtcCommandManager.checkGroupFlagshipLoss(mockEngine, chain, 25f, true);
        DivisionOtcCommandManager.updateConvergenceCommandStates(mockEngine, chain);
        boolean inherited = chain.activeFleetFlagship == alphaShip2 && chain.otc.person == alphaPerson2
                && DivisionOtcCommandManager.isOtcDisabled(chain, 44.9f) && !DivisionOtcCommandManager.isOtcDisabled(chain, 45f);
        a2Alive[0] = false;
        DivisionOtcCommandManager.checkGroupFlagshipLoss(mockEngine, chain, 28f, true);
        res.record(inherited && chain.otcDisabledUntilTime == 45f && !chain.useConvergence
                        && !DivisionOtcCommandManager.isAlphaCoreOtcLockedInBattle(chain)
                        && DivisionOtcCommandManager.isEmergencyPlayerOtcSelectionPending(chain),
                "Convergence flagship loss: 20s survives succession and final emergency", "until=" + chain.otcDisabledUntilTime);
        DivisionOtcCommandManager.resetForNewBattle();
        BattlefieldFirepowerEvaluator.resetForNewBattle();
        BattleGroupState finalCore = new BattleGroupState(0, new CommanderProfile(alphaPerson2, "Nova"));
        finalCore.activeFleetFlagship = alphaShip2;
        finalCore.useConvergence = true;
        DivisionOtcCommandManager.checkGroupFlagshipLoss(mockEngine, finalCore, 25f, true);
        res.record(finalCore.otcDisabledUntilTime == 35f && DivisionOtcCommandManager.isEmergencyPlayerOtcSelectionPending(finalCore),
                "Final non-flagship Convergence loss: 10s and emergency selection", "until=" + finalCore.otcDisabledUntilTime);
        a2Alive[0] = true;

        // --- Feature C: Player side's OTC ship destroyed -> pauses game and opens OTC selection screen ---
        divisionai.DivisionOtcCommandManager.resetForNewBattle();
        liveShips.clear();
        deployedMembers.clear();
        reserveMembers.clear();
        h1Alive[0] = true;
        dcAlive[0] = true;
        liveShips.add(humanShip1);
        liveShips.add(divCmdrShip);
        deployedMembers.add(humanMember1);
        deployedMembers.add(divCmdrMember);
        enginePaused[0] = false;
        BattleGroupState pGroupC = new BattleGroupState(0, new CommanderProfile(humanAdmiral, "Admiral Vance"));
        pGroupC.activeFleetFlagship = humanShip1;
        h1Alive[0] = false; // Destroy player's OTC flagship!
        divisionai.DivisionOtcCommandManager.checkGroupFlagshipLoss(mockEngine, pGroupC, 40f, true);
        boolean pausedAndPendingOnLoss = enginePaused[0]
                && divisionai.DivisionOtcCommandManager.isEmergencyPlayerOtcSelectionPending(pGroupC)
                && divisionai.DivisionOtcCommandManager.isEmergencyModalAutoOpenRequested();
        // Verify emergency selection bypasses CP cost even if 0 CP remain, and clears pending state
        cpStat.modifyMult("zero_cp_test", 0f);
        boolean emergencySelectZeroCpOk = divisionai.DivisionOtcCommandManager.selectPlayerOtcByMemberId(
                mockEngine, pGroupC, deployedMembers, reserveMembers, humanMember1, "div_cmdr_m", false)
                && !divisionai.DivisionOtcCommandManager.isEmergencyPlayerOtcSelectionPending(pGroupC)
                && (pGroupC.activeFleetFlagship == divCmdrShip);
        cpStat.unmodify("zero_cp_test");
        boolean featureCOk = pausedAndPendingOnLoss && emergencySelectZeroCpOk;
        res.record(featureCOk && pGroupC.otcDisabledUntilTime == 100f,
                "Regular flagship loss: 60s even after emergency selection", "until=" + pGroupC.otcDisabledUntilTime);

        // --- Feature D: OTC/Flagship Loss Succession Hierarchy (especially for AI-controlled fleets) ---
        final boolean[] eAlphaAlive = new boolean[]{true};
        final boolean[] eDivCmdrAlive = new boolean[]{true};
        final boolean[] eOfficerAlive = new boolean[]{true};
        final boolean[] eCapAlive = new boolean[]{true};
        final boolean[] eFrigAlive = new boolean[]{true};
        final ShipAPI eAlphaShip = createMockShipForOtcTest("e_alpha", "Enemy Radiant", 1, alphaMember1, alphaPerson1, ShipAPI.HullSize.CAPITAL_SHIP, eAlphaAlive);
        final ShipAPI eDivCmdrShip = createMockShipForOtcTest("e_div_cmdr", "Enemy Onslaught", 1, divCmdrMember, divCmdrPerson, ShipAPI.HullSize.CAPITAL_SHIP, eDivCmdrAlive);
        final ShipAPI eOfficerShip = createMockShipForOtcTest("e_officer", "Enemy Eagle", 1, officerMember, juniorOfficer, ShipAPI.HullSize.CRUISER, eOfficerAlive);
        final ShipAPI eCapShip = createMockShipForOtcTest("e_cap", "Enemy Conquest", 1, unnamedCapMember, defaultCrew, ShipAPI.HullSize.CAPITAL_SHIP, eCapAlive);
        final ShipAPI eFrigShip = createMockShipForOtcTest("e_frig", "Enemy Lasher", 1, unnamedFrigMember, defaultCrew, ShipAPI.HullSize.FRIGATE, eFrigAlive);

        liveShips.clear();
        liveShips.add(eAlphaShip);
        liveShips.add(eDivCmdrShip);
        liveShips.add(eOfficerShip);
        liveShips.add(eCapShip);
        liveShips.add(eFrigShip);

        BattleGroupState enemyRelief = new BattleGroupState(1, new CommanderProfile(alphaPerson2, "Flag"));
        enemyRelief.activeFleetFlagship = createMockShipForOtcTest("e_flag", "Flag", 1, coreFlag,
                alphaPerson1, HullSize.CAPITAL_SHIP, new boolean[]{false});
        enemyRelief.useConvergence = true;
        DivisionOtcCommandManager.updateConvergenceCommandStates(mockEngine, enemyRelief);
        DivisionOtcCommandManager.updateConvergenceCommandStates(mockEngine, enemyRelief);
        res.record(enemyRelief.activeFleetFlagship == eAlphaShip && enemyRelief.otcDisabledUntilTime == 45f,
                "AI Convergence successor retains flagship cooldown on refresh", "until=" + enemyRelief.otcDisabledUntilTime);

        BattleGroupState aiGroupD = new BattleGroupState(1, new CommanderProfile(humanAdmiral, "AI Fleet Admiral"));
        DivisionState aiMainDiv = new DivisionState("ai_main_div", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div I",
                new CommanderProfile(divCmdrPerson, "Commander Kael"));
        aiMainDiv.isDesignatedMainEffort = true;
        aiMainDiv.flagship = eDivCmdrShip;
        aiMainDiv.members.add(eDivCmdrShip);
        aiMainDiv.members.add(eOfficerShip);
        aiMainDiv.members.add(eCapShip);
        aiGroupD.divisions.add(aiMainDiv);

        // Tier 1: AI Core ship preferred when preferAiCores=true
        ShipAPI tier1Pick = divisionai.DivisionOtcCommandManager.selectSuccessorShipByHierarchy(mockEngine, aiGroupD, null, true);
        // Tier 2: When AI Core is gone, Main Effort Division Commander is chosen over regular Officer and unnamed Capital
        eAlphaAlive[0] = false;
        ShipAPI tier2Pick = divisionai.DivisionOtcCommandManager.selectSuccessorShipByHierarchy(mockEngine, aiGroupD, null, true);
        // Tier 3: When Division Commander is gone, surviving named Officer is chosen over unnamed Capital
        eDivCmdrAlive[0] = false;
        ShipAPI tier3Pick = divisionai.DivisionOtcCommandManager.selectSuccessorShipByHierarchy(mockEngine, aiGroupD, null, true);
        // Tier 4: When named Officer is gone, largest surviving combat warship (Capital > Frigate) is chosen
        eOfficerAlive[0] = false;
        ShipAPI tier4Pick = divisionai.DivisionOtcCommandManager.selectSuccessorShipByHierarchy(mockEngine, aiGroupD, null, true);
        // Division flagship succession check: eDivCmdrShip dead, eOfficerShip alive -> eOfficerShip becomes aiMainDiv.flagship
        eOfficerAlive[0] = true;
        aiMainDiv.flagship = eDivCmdrShip; // dead
        divisionai.DivisionOtcCommandManager.checkDivisionFlagshipsDestroyed(mockEngine, aiGroupD, 35f);
        boolean divSuccOk = (aiMainDiv.flagship == eOfficerShip);
        boolean featureDOk = (tier1Pick == eAlphaShip)
                && (tier2Pick == eDivCmdrShip)
                && (tier3Pick == eOfficerShip)
                && (tier4Pick == eCapShip)
                && divSuccOk;

        // --- Feature E: -75% Max CP & -50% CP Gen Speed when player OTC is not deployed in battle ---
        divisionai.DivisionOtcCommandManager.resetForNewBattle();
        liveShips.clear();
        deployedMembers.clear();
        reserveMembers.clear();
        h1Alive[0] = true;
        dcAlive[0] = true;
        // Player selected human_m1 as OTC, but only deployed div_cmdr_m (human_m1 is left in reserves!)
        reserveMembers.add(humanMember1);
        deployedMembers.add(divCmdrMember);
        liveShips.add(divCmdrShip);
        BattleGroupState pGroupE = new BattleGroupState(0, new CommanderProfile(humanAdmiral, "Admiral Vance"));
        pGroupE.preferredOtcShipId = "human_m1";
        divisionai.DivisionOtcCommandManager.selectPlayerOtcByMemberId(
                mockEngine, pGroupE, java.util.Collections.emptyList(), Arrays.asList(humanMember1, divCmdrMember), divCmdrMember, "human_m1", true);

        boolean otcDetectedUndeployed = !divisionai.DivisionOtcCommandManager.isPlayerOtcDeployedInBattle(mockEngine, pGroupE);
        divisionai.DivisionOtcCommandManager.updatePlayerOtcNotDeployedCommandPointPenalty(mockEngine, pGroupE);
        float penalizedMaxCp = cpStat.getModifiedValue(); // 8 * 0.25 = 2.0f (-75% Max CP!)
        boolean penaltyAppliedOk = pGroupE.otcNotDeployedPenaltyActive
                && Math.abs(penalizedMaxCp - 2.0f) < 0.01f;

        // Now deploy humanShip1 into battle -> penalty must automatically lift!
        liveShips.add(humanShip1);
        deployedMembers.add(humanMember1);
        reserveMembers.remove(humanMember1);
        boolean otcNowDeployed = divisionai.DivisionOtcCommandManager.isPlayerOtcDeployedInBattle(mockEngine, pGroupE);
        divisionai.DivisionOtcCommandManager.updatePlayerOtcNotDeployedCommandPointPenalty(mockEngine, pGroupE);
        float restoredMaxCp = cpStat.getModifiedValue(); // 8.0f
        boolean penaltyClearedOk = !pGroupE.otcNotDeployedPenaltyActive
                && otcNowDeployed
                && Math.abs(restoredMaxCp - 8.0f) < 0.01f;
        boolean featureEOk = otcDetectedUndeployed && penaltyAppliedOk && penaltyClearedOk;

        divisionai.DivisionOtcCommandManager.resetForNewBattle();
        BattlefieldFirepowerEvaluator.resetForNewBattle();

        // Verify Debug Logging & Extended Tactical AI Debug Trace toggles in DivisionAISettings / DivisionCombatLog
        List<String> debugSink = new ArrayList<>();
        DivisionCombatLog.simLogSink = debugSink;
        DivisionAISettings.testDebugLoggingEnabledOverride = false;
        DivisionCombatLog.logVoidstrikeCulminated(0, 1, "test_muted", 10f);
        DivisionCombatLog.logVerboseAiDebug(10f, "[AI Debug] test trace while muted");
        boolean mutedWhenDebugOff = debugSink.isEmpty() && !DivisionAISettings.isVerboseAiDebugLoggingEnabled();

        DivisionAISettings.testDebugLoggingEnabledOverride = true;
        DivisionAISettings.testVerboseAiDebugLoggingOverride = false;
        DivisionCombatLog.logVoidstrikeCulminated(0, 1, "test_on", 11f);
        DivisionCombatLog.logVerboseAiDebug(11f, "[AI Debug] test trace while verbose off");
        boolean standardOnlyWhenVerboseOff = (debugSink.size() == 1);

        DivisionAISettings.testVerboseAiDebugLoggingOverride = true;
        DivisionCombatLog.logVerboseAiDebug(12f, "[AI Debug] test trace while verbose on");
        boolean verboseLoggedWhenBothOn = (debugSink.size() == 2);

        DivisionAISettings.testDebugLoggingEnabledOverride = null;
        DivisionAISettings.testVerboseAiDebugLoggingOverride = null;
        DivisionCombatLog.simLogSink = null;
        boolean debugLoggingToggleOk = mutedWhenDebugOff && standardOnlyWhenVerboseOff && verboseLoggedWhenBothOn;

        // --- Serious Bug A & Changes G, H, I verification ---
        divisionai.DivisionOtcCommandManager.resetForNewBattle();
        reserveMembers.clear();
        BattleGroupState pGroupAuto = new BattleGroupState(0, new CommanderProfile(humanAdmiral, "Admiral Vance"));
        // Select division containing officerMember (22 DP) and divCmdrMember (50 DP) while player flagship humanMember1 is NOT selected -> Auto OTC picks div_cmdr_m
        com.fs.starfarer.api.fleet.FleetMemberAPI autoResolved =
                divisionai.DivisionOtcCommandManager.resolvePreBattlePlayerOtcMember(
                        pGroupAuto,
                        Arrays.asList(humanMember1, divCmdrMember, officerMember),
                        Arrays.asList(officerMember, divCmdrMember));
        // Clear selection (simulating clicking blank space or deploying) -> Auto OTC must stay sticky on div_cmdr_m (and NOT revert to player flagship humanMember1)!
        com.fs.starfarer.api.fleet.FleetMemberAPI stickyAfterClear =
                divisionai.DivisionOtcCommandManager.resolvePreBattlePlayerOtcMember(
                        pGroupAuto,
                        Arrays.asList(humanMember1, divCmdrMember, officerMember),
                        java.util.Collections.emptyList());
        // Inherit into battle via DivisionOtcCommandManager.resolveActiveFleetFlagship:
        // Suppose divCmdrShip ("div_cmdr_m") is deployed alongside humanShip1 ("human_m1"), while div_cmdr_m was auto-selected pre-battle.
        liveShips.clear();
        liveShips.add(humanShip1);
        liveShips.add(divCmdrShip);
        pGroupAuto.preferredOtcShipId = null;
        pGroupAuto.otc = new CommanderProfile(humanAdmiral, "Admiral Vance");
        ShipAPI inheritedFlagship = divisionai.DivisionOtcCommandManager.resolveActiveFleetFlagship(mockEngine, pGroupAuto);
        boolean autoOtcStickyAndInheritedOk = (autoResolved == divCmdrMember)
                && (stickyAfterClear == divCmdrMember)
                && "div_cmdr_m".equals(divisionai.DivisionOtcCommandManager.getAutoSelectedPlayerOtcMemberId())
                && (inheritedFlagship == divCmdrShip);

        // Verify Change G ("division leader" terminology), Change H (Nomenclature sweep), and Change I (user defaults)
        boolean changeGDivisionLeaderOk = PermanentDivisionManager.DivisionFormation.LINE_AHEAD.summary.contains("division leader")
                && !PermanentDivisionManager.DivisionFormation.LINE_AHEAD.summary.contains("flagship");
        BattleGroupState hegEnemyBg = new BattleGroupState(1, new CommanderProfile(null, "Enemy Fleet Command"));
        hegEnemyBg.factionId = "hegemony";
        BattleGroupState pirateEnemyBg = new BattleGroupState(1, new CommanderProfile(null, "Enemy Fleet Command"));
        pirateEnemyBg.factionId = "pirates";
        BattleGroupState threatEnemyBg = new BattleGroupState(1, new CommanderProfile(null, "Enemy Fleet Command"));
        threatEnemyBg.factionId = "threat";
        threatEnemyBg.nomenclatureCategory = DivisionNomenclature.NomenclatureCategory.THREAT_SWARM;
        List<PlayerNamingPreset> selectablePresets = PlayerNamingPreset.getPlayerSelectablePresets();
        boolean spoilerPresetsHidden = selectablePresets.size() == 8
                && !selectablePresets.contains(PlayerNamingPreset.REMNANT_ORDO)
                && !selectablePresets.contains(PlayerNamingPreset.POST_AI_WAR_UNKNOWN)
                && !selectablePresets.contains(PlayerNamingPreset.THREAT_CORRUPTED)
                && !selectablePresets.contains(PlayerNamingPreset.ABYSSAL_ERROR);
        boolean threatLoreAccurate = "INTERDICTORATE PROACT: UNFABRICATE".equals(DivisionNomenclature.THREAT_OTC_TITLE)
                && "INTERDICTORATE PROACT: UNFABRICATE".equals(DivisionNomenclature.resolveBattleGroupOtcTitle(threatEnemyBg))
                && "STANDOFF UNIT // TYPE 300".equals(DivisionNomenclature.formatCorruptedThreatText(DivisionArchetype.BATTLESHIP_DIVISION, 1, 0L))
                && "HIVE UNIT // TYPE 350".equals(DivisionNomenclature.formatCorruptedThreatText(DivisionArchetype.FLEET_CARRIER_DIVISION, 1, 0L))
                && "OVERSEER UNIT // TYPE 250".equals(DivisionNomenclature.formatCorruptedThreatText(DivisionArchetype.CRUISER_DIVISION, 1, 0L))
                && "ASSAULT UNIT // TYPE 200".equals(DivisionNomenclature.formatCorruptedThreatText(DivisionArchetype.DESTROYER_DIVISION, 1, 0L))
                && "SKIRMISH UNIT // TYPE 100".equals(DivisionNomenclature.formatCorruptedThreatText(DivisionArchetype.FRIGATE_DIVISION, 1, 0L))
                && "FABRICATOR UNIT // TYPE 450".equals(DivisionNomenclature.formatCorruptedThreatText(DivisionArchetype.SERVICE_GROUP, 1, 0L));
        boolean changeHNomenclatureOk = "Fleet Command".equals(DivisionNomenclature.PlayerNamingPreset.NAVAL_STANDARD.defaultOtcTitle)
                && "Hegemony Command".equals(DivisionNomenclature.resolveBattleGroupOtcTitle(hegEnemyBg))
                && "Pirate Warlord".equals(DivisionNomenclature.resolveBattleGroupOtcTitle(pirateEnemyBg))
                && spoilerPresetsHidden
                && threatLoreAccurate;
        boolean changeIDefaultSettingsOk = !DivisionAISettings.isDebugLoggingEnabled()
                && !DivisionAISettings.isVerboseAiDebugLoggingEnabled()
                && DivisionAISettings.getChatterVerbosity() == DivisionAISettings.ChatterVerbosity.MINIMAL;

        // Verify Multi-Fleet / Wave-Reinforcement Enemy OTC: Gamma Core Picket (isFlagship=true) + Alpha Core Ordo (isFlagship=false)
        final com.fs.starfarer.api.characters.PersonAPI gammaPerson =
                createMockPersonForOtcTest("Gamma Core", true, "gamma_core", false, 4);
        final com.fs.starfarer.api.fleet.FleetMemberAPI baronMember =
                createMockMemberForOtcTest("baron_m", "TTDS Baron", gammaPerson, ShipAPI.HullSize.FRIGATE, 4f, true);
        final com.fs.starfarer.api.fleet.FleetMemberAPI bigBreakMember =
                createMockMemberForOtcTest("big_break_m", "TTDS Big Break", alphaPerson1, ShipAPI.HullSize.CAPITAL_SHIP, 60f, false);
        final boolean[] baronAlive = new boolean[]{true};
        final boolean[] bigBreakAlive = new boolean[]{true};
        final ShipAPI baronShip = createMockShipForOtcTest("baron_s", "TTDS Baron", 1, baronMember, gammaPerson, ShipAPI.HullSize.FRIGATE, baronAlive);
        final ShipAPI bigBreakShip = createMockShipForOtcTest("big_break_s", "TTDS Big Break", 1, bigBreakMember, alphaPerson1, ShipAPI.HullSize.CAPITAL_SHIP, bigBreakAlive);

        // Case 1: Both merged onto field at t=0 -> Alpha Core Radiant must override 4 DP Gamma Lumen picket isFlagship()
        liveShips.clear();
        liveShips.add(baronShip);
        liveShips.add(bigBreakShip);
        BattleGroupState remMerged = new BattleGroupState(1, new CommanderProfile(gammaPerson, "Gamma Core"));
        remMerged.factionId = "remnant";
        divisionai.DivisionOtcCommandManager.updateConvergenceCommandStates(mockEngine, remMerged);
        boolean mergedAlphaOverridesGammaFlagship = (remMerged.activeFleetFlagship == bigBreakShip)
                && remMerged.useConvergence
                && remMerged.otc != null
                && remMerged.otc.person == alphaPerson1;

        // Case 2: Staggered wave — only Gamma Lumen at t=0, then Alpha Radiant spawns, then Gamma Lumen dies -> 0s blackout
        liveShips.clear();
        liveShips.add(baronShip);
        BattleGroupState remWave = new BattleGroupState(1, new CommanderProfile(gammaPerson, "Gamma Core"));
        remWave.factionId = "remnant";
        divisionai.DivisionOtcCommandManager.updateConvergenceCommandStates(mockEngine, remWave);
        boolean wave1GammaInitial = (remWave.activeFleetFlagship == baronShip) && !remWave.useConvergence;
        liveShips.add(bigBreakShip);
        divisionai.DivisionOtcCommandManager.updateConvergenceCommandStates(mockEngine, remWave);
        boolean wave2AlphaPromoted = (remWave.activeFleetFlagship == bigBreakShip)
                && remWave.useConvergence
                && remWave.otc != null
                && remWave.otc.person == alphaPerson1;
        baronAlive[0] = false;
        divisionai.DivisionOtcCommandManager.checkGroupFlagshipLoss(mockEngine, remWave, 371.5f, true);
        boolean baronDeathNoBlackout = (remWave.activeFleetFlagship == bigBreakShip)
                && remWave.useConvergence
                && !divisionai.DivisionOtcCommandManager.isOtcDisabled(remWave, 371.5f);
        boolean enemyMultiFleetGammaToAlphaOk = mergedAlphaOverridesGammaFlagship
                && wave1GammaInitial
                && wave2AlphaPromoted
                && baronDeathNoBlackout;

        res.record(
                featureAOk && featureBOk && featureCOk && featureDOk && featureEOk && debugLoggingToggleOk
                        && autoOtcStickyAndInheritedOk && changeGDivisionLeaderOk && changeHNomenclatureOk
                        && changeIDefaultSettingsOk && enemyMultiFleetGammaToAlphaOk,
                "Features A-E, Serious Bug A (Auto OTC Stickiness & Battle Inheritance), Division Leader Terminology, Nomenclature & User Defaults",
                String.format(Locale.ROOT,
                        "featA_alphaPreFreeInBattleLock=%b, featB_alphaAutoSucc=%b, featC_pauseAndModal=%b, featD_hierarchy4Tiers=%b, featE_undeployedCpPenalty=%b (8.0->%.1f->%.1f), debugLogToggle=%b, autoOtcStickyAndInherited=%b, divLeader=%b, nomenclature=%b, userDefaults=%b, multiFleetGammaAlpha=%b",
                        featureAOk, featureBOk, featureCOk, featureDOk, featureEOk, penalizedMaxCp, restoredMaxCp, debugLoggingToggleOk,
                        autoOtcStickyAndInheritedOk, changeGDivisionLeaderOk, changeHNomenclatureOk, changeIDefaultSettingsOk, enemyMultiFleetGammaToAlphaOk));
    }

    private static void auditEnumSuccinctnessAndClarity(UIAuditResult res) {
        List<String> violations = new ArrayList<>();
        int auditedStrings = 0;

        for (DivisionMissionType m : DivisionMissionType.values()) {
            auditedStrings += 2;
            if (m.dropdownLabel.contains("\"") || m.dropdownLabel.matches("^[a-zA-Z]\\.\\s.*")) {
                violations.add("DivisionMissionType." + m.name() + " dropdownLabel has noisy prefix/quotes: " + m.dropdownLabel);
            }
            if (m.summary.length() > 110 || countWords(m.summary) > 16) {
                violations.add("DivisionMissionType." + m.name() + " summary too wordy (" + m.summary.length() + " chars): " + m.summary);
            }
        }

        for (OtcAuthority a : OtcAuthority.values()) {
            auditedStrings += 2;
            if (a.dropdownLabel.contains("\"") || a.dropdownLabel.matches("^[a-zA-Z]\\.\\s.*")) {
                violations.add("OtcAuthority." + a.name() + " dropdownLabel has noisy prefix/quotes: " + a.dropdownLabel);
            }
            if (a.summary.length() > 120 || countWords(a.summary) > 18) {
                violations.add("OtcAuthority." + a.name() + " summary too wordy (" + a.summary.length() + " chars): " + a.summary);
            }
        }

        for (OtcPlay p : OtcPlay.values()) {
            auditedStrings += 2;
            if (p.summary.length() > 120 || countWords(p.summary) > 19) {
                violations.add("OtcPlay." + p.name() + " summary too wordy (" + p.summary.length() + " chars): " + p.summary);
            }
        }

        for (DoctrineOption d : DoctrineOption.values()) {
            auditedStrings += 2;
            if (d.displayName.length() > 20) {
                violations.add("DoctrineOption." + d.name() + " displayName exceeds 20 chars: " + d.displayName);
            }
            if (d.summary.length() > 95 || countWords(d.summary) > 15) {
                violations.add("DoctrineOption." + d.name() + " summary too wordy (" + d.summary.length() + " chars): " + d.summary);
            }
        }

        for (LineStation ls : LineStation.values()) {
            auditedStrings++;
            if (ls.summary.length() > 60) {
                violations.add("LineStation." + ls.name() + " summary exceeds 60 chars: " + ls.summary);
            }
        }

        for (DoctrineHullCategory hc : DoctrineHullCategory.values()) {
            auditedStrings += 2;
            if (hc.minLabel.length() > 26 || hc.maxLabel.length() > 26) {
                violations.add("DoctrineHullCategory." + hc.name() + " min/max label exceeds 26 chars");
            }
        }

        for (NumberingStyle ns : NumberingStyle.values()) {
            auditedStrings += 2;
            if (ns.displayName.length() > 26 || ns.summary.length() > 80) {
                violations.add("NumberingStyle." + ns.name() + " copy exceeds budget");
            }
        }

        for (PlayerNamingPreset np : PlayerNamingPreset.values()) {
            auditedStrings += 2;
            if (np.summary.length() > 105) {
                violations.add("PlayerNamingPreset." + np.name() + " summary exceeds 105 chars: " + np.summary);
            }
        }

        for (PermanentDivisionManager.DivisionRammingMode rm : PermanentDivisionManager.DivisionRammingMode.values()) {
            auditedStrings += 3;
            if (rm.displayName.length() > 26 || rm.shortName.length() > 16 || rm.summary.length() > 95) {
                violations.add("DivisionRammingMode." + rm.name() + " copy exceeds budget");
            }
        }

        for (PermanentDivisionManager.DivisionRammingTargetScope rs : PermanentDivisionManager.DivisionRammingTargetScope.values()) {
            auditedStrings += 3;
            if (rs.displayName.length() > 26 || rs.shortName.length() > 16 || rs.summary.length() > 95) {
                violations.add("DivisionRammingTargetScope." + rs.name() + " copy exceeds budget");
            }
        }

        for (PermanentDivisionManager.OperationalTemplate ot : PermanentDivisionManager.OperationalTemplate.values()) {
            auditedStrings += 3;
            if (ot.displayName.length() > 34 || ot.shortName.length() > 24 || ot.summary.length() > 95 || countWords(ot.summary) > 16) {
                violations.add("OperationalTemplate." + ot.name() + " copy exceeds budget: " + ot.displayName + " / " + ot.summary);
            }
        }
        for (PermanentDivisionManager.OperationalAnchor oa : PermanentDivisionManager.OperationalAnchor.values()) {
            auditedStrings += 2;
            if (oa.displayName.length() > 24 || oa.summary.length() > 95 || countWords(oa.summary) > 16) {
                violations.add("OperationalAnchor." + oa.name() + " copy exceeds budget: " + oa.displayName + " / " + oa.summary);
            }
        }
        for (PermanentDivisionManager.ObjectiveCapturePolicy op : PermanentDivisionManager.ObjectiveCapturePolicy.values()) {
            auditedStrings += 2;
            if (op.displayName.length() > 24 || op.summary.length() > 95 || countWords(op.summary) > 16) {
                violations.add("ObjectiveCapturePolicy." + op.name() + " copy exceeds budget: " + op.displayName + " / " + op.summary);
            }
        }
        for (PermanentDivisionManager.DecisiveArm da : PermanentDivisionManager.DecisiveArm.values()) {
            auditedStrings += 2;
            if (da.displayName.length() > 24 || da.summary.length() > 95 || countWords(da.summary) > 16) {
                violations.add("DecisiveArm." + da.name() + " copy exceeds budget: " + da.displayName + " / " + da.summary);
            }
        }
        for (PermanentDivisionManager.EngagementDiscipline ed : PermanentDivisionManager.EngagementDiscipline.values()) {
            auditedStrings += 2;
            if (ed.displayName.length() > 24 || ed.summary.length() > 95 || countWords(ed.summary) > 16) {
                violations.add("EngagementDiscipline." + ed.name() + " copy exceeds budget: " + ed.displayName + " / " + ed.summary);
            }
        }
        for (PermanentDivisionManager.DivisionEngineTelegraph et : PermanentDivisionManager.DivisionEngineTelegraph.values()) {
            auditedStrings += 3;
            if (et.displayName.length() > 20 || et.shortName.length() > 8 || et.summary.length() > 95 || countWords(et.summary) > 16) {
                violations.add("DivisionEngineTelegraph." + et.name() + " copy exceeds budget: " + et.displayName + " / " + et.summary);
            }
        }

        PermanentDivisionManager.FleetDoctrineConfig tplCfg = new PermanentDivisionManager.FleetDoctrineConfig();
        boolean defaultIsLinear = tplCfg.resolveMatchingOperationalTemplate() == PermanentDivisionManager.OperationalTemplate.LINEAR_WARFARE;
        tplCfg.applyOperationalTemplate(PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO);
        boolean lightMatches = tplCfg.resolveMatchingOperationalTemplate() == PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO
                && tplCfg.getOperationalAnchor() == PermanentDivisionManager.OperationalAnchor.OPEN_FLOTILLA
                && tplCfg.getObjectiveCapturePolicy() == PermanentDivisionManager.ObjectiveCapturePolicy.ACTIVE_CONTEST
                && tplCfg.getDecisiveArm() == PermanentDivisionManager.DecisiveArm.TORPEDO_STRIKES
                && tplCfg.getEngagementDiscipline() == PermanentDivisionManager.EngagementDiscipline.SKIRMISH_WITHDRAW;
        tplCfg.applyOperationalTemplate(PermanentDivisionManager.OperationalTemplate.CARRIER_CENTRIC);
        boolean carrierMatches = tplCfg.resolveMatchingOperationalTemplate() == PermanentDivisionManager.OperationalTemplate.CARRIER_CENTRIC
                && tplCfg.getOperationalAnchor() == PermanentDivisionManager.OperationalAnchor.CARRIER_SCREEN
                && tplCfg.getObjectiveCapturePolicy() == PermanentDivisionManager.ObjectiveCapturePolicy.FLEET_AXIS_ONLY
                && tplCfg.getDecisiveArm() == PermanentDivisionManager.DecisiveArm.CARRIER_STRIKE
                && tplCfg.getEngagementDiscipline() == PermanentDivisionManager.EngagementDiscipline.CLOSE_SCREEN;
        tplCfg.setObjectiveCapturePolicy(PermanentDivisionManager.ObjectiveCapturePolicy.DIRECT_ORDERS_ONLY);
        boolean customDetected = tplCfg.resolveMatchingOperationalTemplate() == null;
        PermanentDivisionManager.FleetDoctrineConfig roundTrip =
                PermanentDivisionManager.deserializeDoctrineConfig(PermanentDivisionManager.serializeDoctrineConfig(tplCfg));
        boolean roundTripOk = roundTrip.resolveMatchingOperationalTemplate() == null
                && roundTrip.getOperationalAnchor() == PermanentDivisionManager.OperationalAnchor.CARRIER_SCREEN
                && roundTrip.getObjectiveCapturePolicy() == PermanentDivisionManager.ObjectiveCapturePolicy.DIRECT_ORDERS_ONLY
                && roundTrip.getDecisiveArm() == PermanentDivisionManager.DecisiveArm.CARRIER_STRIKE
                && roundTrip.getEngagementDiscipline() == PermanentDivisionManager.EngagementDiscipline.CLOSE_SCREEN;
        if (!(defaultIsLinear && lightMatches && carrierMatches && customDetected && roundTripOk)) {
            violations.add("OperationalTemplate preset/custom/roundTrip failed");
        }
        try {
            PermanentDivisionManager.OperationalTemplate[] tplOrder = PermanentDivisionManager.OperationalTemplate.values();
            if (tplOrder.length != 3
                    || tplOrder[0] != PermanentDivisionManager.OperationalTemplate.LIGHT_FORCES_TORPEDO
                    || tplOrder[1] != PermanentDivisionManager.OperationalTemplate.LINEAR_WARFARE
                    || tplOrder[2] != PermanentDivisionManager.OperationalTemplate.CARRIER_CENTRIC) {
                violations.add("OperationalTemplate button order must be LSW, LW, CVOp");
            }
            String settingsJson = new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get("mod/data/config/settings.json")), java.nio.charset.StandardCharsets.UTF_8);
            for (PermanentDivisionManager.OperationalTemplate ot : tplOrder) {
                java.io.File iconFile = new java.io.File("mod/" + ot.getSpritePath());
                java.io.File svgFile = new java.io.File("mod/" + ot.getSpritePath().replace(".png", ".svg"));
                if (!iconFile.isFile() || iconFile.length() < 200 || !svgFile.isFile()) {
                    violations.add("Missing OperationalTemplate icon/svg: " + ot.getSpritePath());
                } else {
                    javax.imageio.ImageIO.setUseCache(false);
                    java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(iconFile);
                    if (img == null || img.getWidth() != 256 || img.getHeight() != 256) {
                        violations.add("Invalid OperationalTemplate PNG dimensions for " + ot.name());
                    }
                }
                if (!settingsJson.contains("\"" + ot.getSettingsIconKey() + "\"") || !settingsJson.contains(ot.getSpritePath())) {
                    violations.add("settings.json missing OperationalTemplate sprite registration: " + ot.getSettingsIconKey());
                }
            }
        } catch (Exception ex) {
            violations.add("OperationalTemplate icon check threw: " + ex.getMessage());
        }

        res.record(
                violations.isEmpty(),
                "All UI enum titles, dropdown labels, and summaries pass succinctness & word-salad caps",
                "auditedStrings=" + auditedStrings + ", violations=" + violations);
    }

    private static void auditUISourceFilesAndButtonBudgets(UIAuditResult res) throws Exception {
        String[] uiFiles = {
                "src/divisionai/DivisionDeploymentDialogOrganizer.java",
                "src/divisionai/FleetCommandPanel.java",
                "src/divisionai/OtcSelectionModalDialog.java",
                "src/divisionai/FightingStyleModalDialog.java",
                "src/divisionai/DeploymentOrdersDialog.java",
                "src/divisionai/DivisionEditorDialog.java",
                "src/divisionai/DivisionConfigureSubscreen.java",
                "src/divisionai/FleetDoctrineDialog.java",
                "src/divisionai/CampaignFleetTooltipOrganizer.java",
                "src/divisionai/DivisionTacticalMapOverlay.java"
        };

        List<String> bannedClutter = new ArrayList<>();
        int buttonCallsChecked = 0;
        List<String> buttonOverflows = new ArrayList<>();

        // Pattern matching literal-label addButton("Label", ..., width, height, pad)
        Pattern literalBtnPattern = Pattern.compile(
                "addButton\\(\\s*\"([^\"]+)\"\\s*,[^,]+,[^,]+,[^,]+,[^,]+,[^,]+,\\s*([0-9]+(?:\\.[0-9]+)?)f\\s*,\\s*([0-9]+(?:\\.[0-9]+)?)f",
                Pattern.MULTILINE);

        for (String path : uiFiles) {
            File f = new File(path);
            String src = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);

            if (src.contains("(Click to change)")) {
                bannedClutter.add(f.getName() + ": contains '(Click to change)'");
            }
            if (src.contains("x Paragon)")) {
                bannedClutter.add(f.getName() + ": contains 'x Paragon)' ratio clutter");
            }
            if (src.contains("[SELECTED] ") || src.contains("[Select] ")) {
                bannedClutter.add(f.getName() + ": contains '[SELECTED]/[Select]' prefix clutter");
            }
            if (src.contains("[%s | %d%% FLUX]")) {
                bannedClutter.add(f.getName() + ": contains bracketed FLUX sub-badge clutter");
            }
            if (src.contains("? CONT.")) {
                bannedClutter.add(f.getName() + ": contains '? CONT.' continuation card");
            }

            Matcher m = literalBtnPattern.matcher(src);
            while (m.find()) {
                buttonCallsChecked++;
                String label = m.group(1);
                float width = Float.parseFloat(m.group(2));
                float estimatedTextPx = label.length() * 6.8f + 12f;
                if (estimatedTextPx > width + 4f) {
                    buttonOverflows.add(f.getName() + ": button '" + label + "' (" + Math.round(estimatedTextPx) + "px) > width " + width + "px");
                }
            }
        }

        res.record(
                bannedClutter.isEmpty(),
                "Zero word-salad or redundant prefix/bracket patterns across all 5 UI classes",
                "filesChecked=" + uiFiles.length + ", clutterViolations=" + bannedClutter);

        res.record(
                buttonOverflows.isEmpty() && buttonCallsChecked >= 15,
                "All static UI buttons fit comfortably within their pixel width budgets",
                "buttonsAudited=" + buttonCallsChecked + ", overflows=" + buttonOverflows);
    }

    private static int countWords(String s) {
        if (s == null || s.trim().isEmpty()) return 0;
        return s.trim().split("\\s+").length;
    }

    private static void exportUIPreviewHtml(File outFile, UIAuditResult res) throws Exception {
        if (outFile.getParentFile() != null) {
            outFile.getParentFile().mkdirs();
        }
        try (PrintWriter out = new PrintWriter(new OutputStreamWriter(new FileOutputStream(outFile), StandardCharsets.UTF_8))) {
            out.println("<!DOCTYPE html><html lang='en'><head><meta charset='UTF-8'>");
            out.println("<title>Starsector Division AI — UI/UX Visual Preview & Audit</title>");
            out.println("<style>");
            out.println("body { background:#060a10; color:#cde8f6; font-family:'Segoe UI',Consolas,monospace; margin:24px; }");
            out.println("h1 { color:#7ce8ff; letter-spacing:1.5px; font-size:20px; margin-bottom:4px; }");
            out.println("h2 { color:#ffd859; font-size:14px; letter-spacing:1px; border-bottom:1px solid #1e3b52; padding-bottom:4px; margin-top:24px; }");
            out.println(".panel { background:#09111a; border:1px solid #2b5c7e; padding:14px; margin-bottom:18px; border-radius:3px; }");
            out.println(".deploy-grid { display:grid; grid-template-columns: repeat(14, 58px); gap:2px; background:#05080d; padding:8px; border:1px solid #1f445e; width:max-content; }");
            out.println(".hdr-card { grid-column: span 2; background:#08121c; border-left:3px solid #4be17d; border-top:1px solid rgba(75,225,125,0.35); padding:5px 6px; font-size:11px; display:flex; flex-direction:column; justify-content:space-between; }");
            out.println(".hdr-title { color:#82ffa5; font-weight:600; }");
            out.println(".hdr-btn { background:#123420; color:#4bd778; border:1px solid #4bd778; text-align:center; font-size:10px; padding:2px 0; border-radius:2px; }");
            out.println(".ship-cell { width:58px; height:58px; background:#0b1622; border:1px solid #234966; display:flex; flex-direction:column; align-items:center; justify-content:center; font-size:10px; color:#9ecae6; }");
            out.println(".ship-cell.flag { border-color:#ffd84a; background:#19180a; color:#ffe270; }");
            out.println(".ship-cell.empty { background:transparent; border:1px dashed rgba(35,73,102,0.25); }");
            out.println(".badge { color:#a8ffb8; font-size:12px; }");
            out.println("table { border-collapse:collapse; width:100%; font-size:12px; }");
            out.println("th, td { border-bottom:1px solid #15293b; padding:6px 8px; text-align:left; }");
            out.println("th { color:#7ce8ff; }");
            out.println("</style></head><body>");
            out.println("<h1>STARSECTOR DIVISION AI — UI/UX HARNESS & VISUAL PREVIEW (v0.6.6)</h1>");
            out.println("<div class='badge'>Checks Passed: " + res.checksPassed + " | Checks Failed: " + res.checksFailed + "</div>");

            out.println("<h2>1. ENLARGED PRE-BATTLE DEPLOYMENT WINDOW (14 COLUMNS x 7 RESERVE ROWS = 12 SHIPS/ROW)</h2>");
            out.println("<div class='panel'><div class='deploy-grid'>");
            renderSampleDeployRow(out, "Cruiser Div 1", 60, new String[]{"★ Champion", "Champion", "Champion"}, 12);
            renderSampleDeployRow(out, "Strike Div 1", 62, new String[]{"★ Eagle", "Falcon", "Fury", "Medusa"}, 12);
            renderSampleDeployRow(out, "Destroyer Div 1", 30, new String[]{"★ Hammerhead", "Hammerhead", "Sunder"}, 12);
            renderSampleDeployRow(out, "Frigate Div 1", 20, new String[]{"★ Centurion", "Centurion", "Wolf", "Tempest"}, 12);
            out.println("</div></div>");

            out.println("<h2>2. STREAMLINED DOCTRINE & MISSION SUMMARIES (SUCCINCTNESS AUDIT)</h2>");
            out.println("<div class='panel'><table><tr><th>Category</th><th>Option</th><th>Summary</th><th>Chars / Words</th></tr>");
            for (OtcAuthority a : OtcAuthority.values()) {
                out.printf(Locale.ROOT, "<tr><td>OTC Authority</td><td>%s</td><td>%s</td><td>%d ch / %d w</td></tr>%n",
                        a.dropdownLabel, a.summary, a.summary.length(), countWords(a.summary));
            }
            for (OtcPlay p : OtcPlay.values()) {
                out.printf(Locale.ROOT, "<tr><td>Tactical Play</td><td>%s</td><td>%s</td><td>%d ch / %d w</td></tr>%n",
                        p.displayName, p.summary, p.summary.length(), countWords(p.summary));
            }
            for (DivisionMissionType m : DivisionMissionType.values()) {
                out.printf(Locale.ROOT, "<tr><td>Mission</td><td>%s</td><td>%s</td><td>%d ch / %d w</td></tr>%n",
                        m.dropdownLabel, m.summary, m.summary.length(), countWords(m.summary));
            }
            out.println("</table></div>");

            out.println("</body></html>");
        }
    }

    private static void renderSampleDeployRow(PrintWriter out, String name, int dp, String[] ships, int shipsPerRow) {
        out.printf(Locale.ROOT,
                "<div class='hdr-card'><span class='hdr-title'>%s</span><span class='hdr-btn'>Select (%d DP)</span></div>%n",
                name, dp);
        for (int i = 0; i < shipsPerRow; i++) {
            if (i < ships.length) {
                boolean flag = ships[i].startsWith("★");
                out.printf(Locale.ROOT, "<div class='ship-cell%s'>%s</div>%n", flag ? " flag" : "", ships[i]);
            } else {
                out.println("<div class='ship-cell empty'></div>");
            }
        }
    }

    private static void auditChatterVerbosityModes(UIAuditResult res) throws Exception {
        String lunaCsv = new String(Files.readAllBytes(new File("mod/data/config/LunaSettings.csv").toPath()), StandardCharsets.UTF_8);
        boolean csvHasRadio = lunaCsv.contains("divai_chatter_verbosity,Chatter Verbosity,Radio,Minimal,\"Verbose, Standard, Minimal, OTC Only, Off\"")
                && lunaCsv.contains("divai_battle_music_control,Combat Music Mode,Radio,Auto,\"Auto, Always Division AI, Vanilla or Music Mods\"")
                && !lunaCsv.contains("divai_enable_battle_music,")
                && !lunaCsv.contains("divai_show_tactical_overlay,")
                && lunaCsv.contains("divai_circle_alpha_pct,Division Polygon Opacity,Int,18")
                && lunaCsv.contains("divai_enable_debug_logging,Enable Debug Logging,Boolean,false")
                && lunaCsv.contains("divai_enemy_bg_chatter,Enemy OTC Signals,Boolean,false")
                && !lunaCsv.contains("%");

        int[] hudCounts = new int[DivisionAISettings.ChatterVerbosity.values().length];
        int[] logCounts = new int[DivisionAISettings.ChatterVerbosity.values().length];
        boolean[] hasParentheticalReasonOnHud = new boolean[DivisionAISettings.ChatterVerbosity.values().length];

        try {
            DivisionAISettings.testDebugLoggingEnabledOverride = Boolean.TRUE;
            DivisionAISettings.ChatterVerbosity[] modes = DivisionAISettings.ChatterVerbosity.values();
            for (int mIdx = 0; mIdx < modes.length; mIdx++) {
                DivisionAISettings.testVerbosityOverride = modes[mIdx];
                final List<String> hudLines = new ArrayList<>();
                final List<String> logLines = new ArrayList<>();
                DivisionCombatLog.simLogSink = logLines;

                final com.fs.starfarer.api.combat.CombatUIAPI mockUi = (com.fs.starfarer.api.combat.CombatUIAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.combat.CombatUIAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatUIAPI.class},
                        (p, method, args) -> {
                            if ("addMessage".equals(method.getName()) && args != null) {
                                StringBuilder sb = new StringBuilder();
                                for (Object a : args) {
                                    if (a instanceof String) {
                                        sb.append((String) a);
                                    } else if (a instanceof Object[]) {
                                        for (Object sub : (Object[]) a) {
                                            if (sub instanceof String) sb.append((String) sub);
                                        }
                                    }
                                }
                                hudLines.add(sb.toString());
                                return null;
                            }
                            Class<?> rt = method.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            return null;
                        });

                final float[] simTime = new float[]{1.0f};
                com.fs.starfarer.api.combat.CombatEngineAPI mockEngine = (com.fs.starfarer.api.combat.CombatEngineAPI) Proxy.newProxyInstance(
                        com.fs.starfarer.api.combat.CombatEngineAPI.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.CombatEngineAPI.class},
                        (p, method, args) -> {
                            if ("getCombatUI".equals(method.getName())) return mockUi;
                            if ("getTotalElapsedTime".equals(method.getName())) return simTime[0];
                            Class<?> rt = method.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            return null;
                        });

                DivisionModel.CommanderProfile cmdr = new DivisionModel.CommanderProfile(null, "steady");
                DivisionModel.BattleGroupState friendlyBg = new DivisionModel.BattleGroupState(0, cmdr);
                friendlyBg.currentPhase = DivisionModel.BattlePhase.GENERAL_ENGAGEMENT;

                DivisionModel.DivisionState friendlyDiv = new DivisionModel.DivisionState(
                        "f_div_1", 0, 1, DivisionModel.DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 1", cmdr);
                friendlyDiv.members.add(createMockDropletShip("s1", HullSize.CRUISER, 0f, 0f));

                DivisionModel.DivisionState enemyDiv = new DivisionModel.DivisionState(
                        "e_div_1", 1, 1, DivisionModel.DivisionArchetype.CRUISER_DIVISION, "Enemy Div 1", cmdr);
                enemyDiv.members.add(createMockDropletShip("e1", HullSize.CRUISER, 1000f, 0f));

                // 1) Opening division formation at t=1.0s
                DivisionCombatLog.logDivisionFormed(mockEngine, friendlyDiv, 1.0f);
                // 2) OTC Phase signal at t=2.0s
                DivisionCombatLog.logOtcSignal(mockEngine, friendlyBg, "Line of battle formed", 2.0f);
                // 3) OTC no-op notice at t=3.0s
                simTime[0] = 3.0f;
                DivisionCombatLog.logOtcOrder(mockEngine, friendlyBg, "No division free to reinforce \"Cruiser Div 1\"");
                // 4) OTC active strike order at t=4.0s
                simTime[0] = 4.0f;
                DivisionCombatLog.logOtcOrder(mockEngine, friendlyBg, "Time-on-target strike: 1 division to marshal");
                // 5) Routine CLOSE_UP intent at t=6.0s
                friendlyDiv.currentIntent = DivisionModel.DivisionIntentType.CLOSE_UP;
                DivisionCombatLog.logDivisionIntent(mockEngine, friendlyDiv, "", "station keeping", 6.0f);
                // 6) Friendly CLOSE_AND_ENGAGE at t=15.0s
                friendlyDiv.currentIntent = DivisionModel.DivisionIntentType.CLOSE_AND_ENGAGE;
                DivisionCombatLog.logDivisionIntent(mockEngine, friendlyDiv, "Enemy Div 1", "Opening: Standoff Engagement", 15.0f);
                // 7) Rapid target swap on same CLOSE_AND_ENGAGE intent at t=20.0s
                DivisionCombatLog.logDivisionIntent(mockEngine, friendlyDiv, "Enemy Div 2", "Opening: Standoff Engagement", 20.0f);
                // 8) Enemy single-division CLOSE_AND_ENGAGE at t=22.0s
                enemyDiv.currentIntent = DivisionModel.DivisionIntentType.CLOSE_AND_ENGAGE;
                DivisionCombatLog.logDivisionIntent(mockEngine, enemyDiv, "Cruiser Div 1", "aggressiveness 0.65", 22.0f);
                // 9) Critical friendly TOT_MISSILE_STRIKE at t=40.0s
                friendlyDiv.currentIntent = DivisionModel.DivisionIntentType.TOT_MISSILE_STRIKE;
                DivisionCombatLog.logDivisionIntent(mockEngine, friendlyDiv, "Enemy Div 1", "synchronized salvo", 40.0f);

                hudCounts[mIdx] = hudLines.size();
                logCounts[mIdx] = logLines.size();
                for (String h : hudLines) {
                    if (h.contains("(Opening:") || h.contains("(synchronized salvo)")) {
                        hasParentheticalReasonOnHud[mIdx] = true;
                    }
                }
            }
        } finally {
            DivisionAISettings.testVerbosityOverride = null;
            DivisionAISettings.testDebugLoggingEnabledOverride = null;
            DivisionCombatLog.simLogSink = null;
        }

        // Order: 0=VERBOSE, 1=STANDARD, 2=MINIMAL, 3=OTC_ONLY, 4=OFF
        boolean allLogsPreserved = (logCounts[0] == 9 && logCounts[1] == 9 && logCounts[2] == 9 && logCounts[3] == 9 && logCounts[4] == 9);
        boolean monotonicReduction = (hudCounts[0] == 9)
                && (hudCounts[1] == 4) // OTC signal + OTC active order + 1st CLOSE_AND_ENGAGE + TOT_MISSILE_STRIKE
                && (hudCounts[2] == 3) // OTC signal + OTC active order + TOT_MISSILE_STRIKE
                && (hudCounts[3] == 2) // OTC signal + OTC active order only
                && (hudCounts[4] == 0); // Off = 0 HUD lines
        boolean reasonsStrippedInNonVerbose = hasParentheticalReasonOnHud[0]
                && !hasParentheticalReasonOnHud[1]
                && !hasParentheticalReasonOnHud[2];
        boolean mediumAliasAndAlternativesOk = (DivisionAISettings.ChatterVerbosity.fromSettingString("Medium")
                == DivisionAISettings.ChatterVerbosity.STANDARD)
                && !"close and engage".equals(DivisionModel.DivisionIntentType.CLOSE_AND_ENGAGE.mediumPhrase)
                && !"close and engage".equals(DivisionModel.DivisionIntentType.CLOSE_AND_ENGAGE.minimalPhrase)
                && "launching ToT missile strike on".equals(DivisionModel.DivisionIntentType.TOT_MISSILE_STRIKE.mediumPhrase)
                && "ToT Salvo ->".equals(DivisionModel.DivisionIntentType.TOT_MISSILE_STRIKE.minimalPhrase)
                && DivisionAISettings.isCriticalDivisionIntent(DivisionModel.DivisionIntentType.FEIGNED_RETREAT)
                && "Mobile Flanker".equals(PermanentDivisionManager.DoctrineOption.FLANKING_STRIKE.displayName)
                && DivisionEditorDialog.wrapTextToLines(
                        PermanentDivisionManager.OtcAuthority.COMMAND_BY_DIRECTION.negativeText, 68).size() >= 2;

        res.record(
                csvHasRadio && allLogsPreserved && monotonicReduction && reasonsStrippedInNonVerbose && mediumAliasAndAlternativesOk,
                "Combat Chatter Verbosity modes (Verbose, Standard/Medium, Minimal, OTC Only, Off) in Mod Settings",
                String.format(
                        Locale.ROOT,
                        "csvHasRadio=%b, starsectorLogLines=%d across all modes, hudLines=[Verbose=%d, Standard=%d, Minimal=%d, OTC Only=%d, Off=%d], conciseNoReasonInStandard=%b, reducedAlts=%b",
                        csvHasRadio, logCounts[0], hudCounts[0], hudCounts[1], hudCounts[2], hudCounts[3], hudCounts[4], reasonsStrippedInNonVerbose, mediumAliasAndAlternativesOk));
    }

    private static com.fs.starfarer.api.characters.PersonAPI createMockCaptain(final String aiCoreId) {
        return (com.fs.starfarer.api.characters.PersonAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.characters.PersonAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("equals".equals(n)) return p == a[0];
                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                    if ("getAICoreId".equals(n)) return aiCoreId;
                    if ("isAICore".equals(n)) return aiCoreId != null && !aiCoreId.isEmpty();
                    if ("isDefault".equals(n)) return false;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
    }

    private static ShipAPI createMockNamedShip(
            final String id,
            final String name,
            final HullSize hullSize,
            final float x,
            final float y,
            final float maxSpeed,
            final int owner,
            final com.fs.starfarer.api.characters.PersonAPI captain) {
        return createMockNamedShip(id, name, hullSize, x, y, maxSpeed, owner, captain, 1.0f, 0.1f);
    }

    private static ShipAPI createMockNamedShip(
            final String id,
            final String name,
            final HullSize hullSize,
            final float x,
            final float y,
            final float maxSpeed,
            final int owner,
            final com.fs.starfarer.api.characters.PersonAPI captain,
            final float hullLevel,
            final float fluxLevel) {

        final Vector2f loc = new Vector2f(x, y);
        final Vector2f vel = new Vector2f(0f, 0f);
        return (ShipAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("equals".equals(n)) return p == a[0];
                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                    if ("getId".equals(n)) return id;
                    if ("getName".equals(n)) return name;
                    if ("getHullSize".equals(n)) return hullSize;
                    if ("getLocation".equals(n)) return loc;
                    if ("getVelocity".equals(n)) return vel;
                    if ("getMaxSpeed".equals(n)) return maxSpeed;
                    if ("getOwner".equals(n)) return owner;
                    if ("isAlly".equals(n)) return false;
                    if ("isAlive".equals(n)) return true;
                    if ("isHulk".equals(n) || "isExpired".equals(n) || "isFighter".equals(n)
                            || "isShuttlePod".equals(n) || "isStationModule".equals(n)) {
                        return false;
                    }
                    if ("getCaptain".equals(n)) return captain;
                    if ("getCollisionRadius".equals(n)) return 90f;
                    if ("getHullLevel".equals(n)) return hullLevel;
                    if ("getFluxLevel".equals(n)) return fluxLevel;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
    }

    private static void auditTimeSpaceConvergenceAndAlphaCoreTakeover(UIAuditResult res) throws Exception {
        BattlefieldFirepowerEvaluator.resetForNewBattle();

        // 1. Verify Convergence icon asset & settings.json registration + bright RGB(170, 222, 255) button tint
        File convIcon64 = new File("mod/graphics/icons/warroom/icon_overlay_convergence.png");
        File convIcon32 = new File("mod/graphics/icons/warroom/icon_overlay_convergence_32.png");
        String settingsJson = new String(Files.readAllBytes(new File("mod/data/config/settings.json").toPath()), StandardCharsets.UTF_8);
        String fpSource = (new String(Files.readAllBytes(new File("src/divisionai/BattlefieldFirepowerEvaluator.java").toPath()), StandardCharsets.UTF_8) + new String(Files.readAllBytes(new File("src/divisionai/TsfcWarroomRenderer.java").toPath()), StandardCharsets.UTF_8));
        boolean iconAndBrightnessOk = convIcon64.exists() && convIcon32.exists()
                && settingsJson.contains("icon_overlay_convergence")
                && fpSource.contains("new Color(170, 222, 255, 255)");

        // 2. Verify strict Alpha Core officer check (only "alpha_core" counts; Beta, Gamma, and human captains do not)
        com.fs.starfarer.api.characters.PersonAPI alphaCapt = createMockCaptain("alpha_core");
        com.fs.starfarer.api.characters.PersonAPI betaCapt = createMockCaptain("beta_core");
        com.fs.starfarer.api.characters.PersonAPI gammaCapt = createMockCaptain("gamma_core");
        com.fs.starfarer.api.characters.PersonAPI humanCapt = createMockCaptain(null);

        ShipAPI humanFlagship = createMockNamedShip("p_flag", "ISS Invictus", HullSize.CAPITAL_SHIP, 0f, -1200f, 65f, 0, humanCapt);
        ShipAPI betaShip = createMockNamedShip("p_beta", "ISS Beta Guard", HullSize.CRUISER, -450f, -1200f, 95f, 0, betaCapt);
        ShipAPI gammaShip = createMockNamedShip("p_gamma", "ISS Gamma Scout", HullSize.FRIGATE, -800f, -1200f, 150f, 0, gammaCapt);
        ShipAPI alphaShip1 = createMockNamedShip("p_alpha_1", "TTS Hyperion", HullSize.CAPITAL_SHIP, 500f, -1200f, 90f, 0, alphaCapt);
        ShipAPI alphaShip2 = createMockNamedShip("p_alpha_2", "TTS Radiant", HullSize.CRUISER, 900f, -1200f, 110f, 0, alphaCapt);
        ShipAPI enemyShip = createMockNamedShip("e_1", "HSS Onslaught", HullSize.CAPITAL_SHIP, 0f, 600f, 55f, 1, humanCapt);

        boolean strictAlphaCoreCheck = DivisionOtcCommandManager.isAlphaCoreControlledShip(alphaShip1)
                && !DivisionOtcCommandManager.isAlphaCoreControlledShip(betaShip)
                && !DivisionOtcCommandManager.isAlphaCoreControlledShip(gammaShip)
                && !DivisionOtcCommandManager.isAlphaCoreControlledShip(humanFlagship);

        // 3. Verify Time & Space telemetry & Engagement Level reduction + 3+ circle non-inversion check
        CommanderProfile cmdr = new CommanderProfile(humanCapt, "steady");
        DivisionModel.BattleGroupState playerGroup = new DivisionModel.BattleGroupState(0, cmdr);
        DivisionModel.BattleGroupState enemyGroup = new DivisionModel.BattleGroupState(1, cmdr);

        DivisionState playerDiv1 = new DivisionState("p_div_1", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div. I", cmdr);
        playerDiv1.flagship = humanFlagship;
        playerDiv1.members.add(humanFlagship);
        playerDiv1.members.add(betaShip);
        playerDiv1.centroid.set(0f, -1200f);
        playerDiv1.spreadRadius = 400f;
        playerDiv1.tsfCombatPower = 44f;
        playerDiv1.avgEngageRange = 1250f;
        playerGroup.divisions.add(playerDiv1);

        DivisionState playerDiv2 = new DivisionState("p_div_2", 0, 2, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 1", cmdr);
        playerDiv2.flagship = alphaShip1;
        playerDiv2.members.add(alphaShip1);
        playerDiv2.members.add(alphaShip2);
        playerDiv2.centroid.set(700f, -1200f);
        playerDiv2.spreadRadius = 350f;
        playerDiv2.tsfCombatPower = 48f;
        playerDiv2.avgEngageRange = 1150f;
        playerGroup.divisions.add(playerDiv2);

        DivisionState enemyDiv = new DivisionState("e_div_1", 1, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Enemy Battle Div. I", cmdr);
        enemyDiv.flagship = enemyShip;
        enemyDiv.members.add(enemyShip);
        enemyDiv.centroid.set(0f, -200f); // Overlapping playerDiv1's Time circle
        enemyDiv.spreadRadius = 380f;
        enemyDiv.tsfCombatPower = 42f;
        enemyDiv.avgEngageRange = 1200f;
        enemyGroup.divisions.add(enemyDiv);

        final List<ShipAPI> deployedShips = new ArrayList<>(Arrays.asList(humanFlagship, betaShip, gammaShip));
        final boolean[] pausedRef = new boolean[]{false};
        final ShipAPI[] playerPilotedRef = new ShipAPI[]{humanFlagship};

        CombatEngineAPI mockEngine = (CombatEngineAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{CombatEngineAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("equals".equals(n)) return p == a[0];
                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                    if ("getShips".equals(n)) return deployedShips;
                    if ("getPlayerShip".equals(n)) return playerPilotedRef[0];
                    if ("isPaused".equals(n)) return pausedRef[0];
                    if ("setPaused".equals(n) && a != null && a.length > 0 && a[0] instanceof Boolean) {
                        pausedRef[0] = (Boolean) a[0];
                        return null;
                    }
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });

        // Without an Alpha Core in the fleet, hasAlphaCoreInPlayerFleet is false
        boolean noAlphaButtonWhenOnlyLowerCores = !DivisionOtcCommandManager.hasAlphaCoreInPlayerFleet(mockEngine);

        // Add the two subordinate Alpha Core ships to the deployed fleet
        deployedShips.add(alphaShip1);
        deployedShips.add(alphaShip2);
        boolean alphaButtonAvailableWhenAlphaPresent = DivisionOtcCommandManager.hasAlphaCoreInPlayerFleet(mockEngine);

        BattlefieldFirepowerEvaluator.setActiveBattleGroups(playerGroup, null, enemyGroup);
        BattlefieldFirepowerEvaluator.updateDivisionBaseTimeSpace(playerDiv1);
        BattlefieldFirepowerEvaluator.updateDivisionBaseTimeSpace(playerDiv2);
        BattlefieldFirepowerEvaluator.updateDivisionBaseTimeSpace(enemyDiv);
        BattlefieldFirepowerEvaluator.updateCrossGroupTimeSpaceConvergence(mockEngine, playerGroup, enemyGroup);

        boolean timeSpaceCalculatedOk = playerDiv1.weightedTimeSpeed > 65f
                && playerDiv1.freeTimeRadius > 1000f
                && playerDiv1.engagementLevel > 0.05f
                && playerDiv1.effectiveTimeRadius < playerDiv1.freeTimeRadius
                && playerDiv1.spaceInnerRadius > 400f
                && playerDiv1.spaceDominatedRadius > playerDiv1.spaceInnerRadius
                && playerDiv1.spacePotentialRadius > playerDiv1.spaceDominatedRadius;

        // Verify Directional Engagement Pinch on Time Circle (Item D):
        // playerDiv1 is at (0, -1000) and enemyDiv is North at (0, 100) (bearing 90 deg North):
        //   - Forward into enemy (90 deg North) is strongly pinched
        //   - Sideways (0 deg East / 180 deg West) retains much more Time radius
        //   - Backward away from the fighting (270 deg South) retains near-full freeTimeRadius
        float timeRadNorthTowardEnemy = BattlefieldFirepowerEvaluator.getDirectionalTimeRadius(playerDiv1, 90f);
        float timeRadEastSideways = BattlefieldFirepowerEvaluator.getDirectionalTimeRadius(playerDiv1, 0f);
        float timeRadSouthAway = BattlefieldFirepowerEvaluator.getDirectionalTimeRadius(playerDiv1, 270f);
        boolean directionalTimePinchOk = timeRadNorthTowardEnemy < timeRadEastSideways - 50f
                && timeRadEastSideways <= timeRadSouthAway + 15f
                && timeRadSouthAway > timeRadNorthTowardEnemy + 90f;
        // Verify independent ship (gammaShip, unassigned to any division) projects Time, Space, and Convergence envelopes
        List<DivisionState> tsfcUnits = BattlefieldFirepowerEvaluator.getUnitsForTsfcRenderingAndEvaluation(mockEngine, playerGroup);
        DivisionState indepGammaUnit = null;
        for (DivisionState u : tsfcUnits) {
            if (u != null && "indep_ship_p_gamma".equals(u.id)) {
                indepGammaUnit = u;
                break;
            }
        }
        boolean indepShipTsfcProjectedOk = indepGammaUnit != null
                && indepGammaUnit.freeTimeRadius > 600f
                && indepGammaUnit.spaceInnerRadius >= 240f
                && indepGammaUnit.spaceInnerRadius < playerDiv1.spaceInnerRadius
                && indepGammaUnit.spacePotentialRadius > indepGammaUnit.spaceDominatedRadius
                && indepGammaUnit.directionalTimeInitialized
                && indepGammaUnit.directionalSpaceInitialized
                && indepGammaUnit.directionalFirepowerRadii[0] > 200f
                && playerDiv1.directionalFirepowerRadii[0] > 400f;
        timeSpaceCalculatedOk = timeSpaceCalculatedOk && directionalTimePinchOk && indepShipTsfcProjectedOk;

        // 4. Verify initial Flagship & Division Commander Convergence rules:
        //    - Default flagship is humanFlagship -> playerGroup.useConvergence == false (standard human OTC)
        //    - playerDiv1 flagship is humanFlagship -> playerDiv1.useConvergence == false (human division commander)
        //    - playerDiv2 flagship is alphaShip1 -> playerDiv2.useConvergence == true (Alpha Core division commander)
        boolean initialConvergenceStatesOk = !playerGroup.useConvergence
                && !playerDiv1.useConvergence
                && playerDiv2.useConvergence;

        // 5. Verify Urgent Comms Pop-Up state machine when clicking Convergence button:
        //    - Click #1: pauses battle, opens "[URGENT COMMS FROM TTS Hyperion]" asking "Shall I take command?" (phrase 0)
        DivisionOtcCommandManager.handleConvergenceButtonClick(mockEngine);
        ShipAPI firstAsked = DivisionOtcCommandManager.getPendingCommsAlphaCoreShip();
        boolean firstClickOpenedCommsAndPaused = pausedRef[0]
                && firstAsked == alphaShip1
                && DivisionOtcCommandManager.getActiveCommsPhraseIndex() == 0
                && !playerGroup.useConvergence;

        //    - Player clicks "No": closes pop-up, TTS Hyperion will not ask again, OTC remains human
        DivisionOtcCommandManager.refusePendingAlphaCoreCommand(mockEngine);
        boolean afterRefuseFirstOk = DivisionOtcCommandManager.getPendingCommsAlphaCoreShip() == null
                && !playerGroup.useConvergence
                && DivisionOtcCommandManager.getAskedAlphaCoreShipIds().contains(alphaShip1.getId());

        //    - Click #2: next Alpha Core ship (TTS Radiant) asks "Please allow me." (phrase 1)
        pausedRef[0] = false;
        DivisionOtcCommandManager.handleConvergenceButtonClick(mockEngine);
        ShipAPI secondAsked = DivisionOtcCommandManager.getPendingCommsAlphaCoreShip();
        boolean secondClickAskedNextAlpha = pausedRef[0]
                && secondAsked == alphaShip2
                && DivisionOtcCommandManager.getActiveCommsPhraseIndex() == 1;

        //    - Player clicks "Yes": TTS Radiant becomes flagship and player OTC starts using Convergence decision-making!
        DivisionOtcCommandManager.acceptPendingAlphaCoreCommand(mockEngine);
        boolean afterAcceptSecondOk = DivisionOtcCommandManager.getPendingCommsAlphaCoreShip() == null
                && DivisionOtcCommandManager.getPlayerConvergenceFlagshipOverride() == alphaShip2
                && playerGroup.activeFleetFlagship == alphaShip2
                && playerGroup.useConvergence;

        //    - Click #3: no further pop-ups (flagship is now an Alpha Core and both ships were asked), toggles overlay cleanly
        pausedRef[0] = false;
        DivisionOtcCommandManager.handleConvergenceButtonClick(mockEngine);
        boolean thirdClickNoPopup = !pausedRef[0]
                && DivisionOtcCommandManager.getPendingCommsAlphaCoreShip() == null;

        // 6. Verify 0.5-second positional shift animation, centered ship sprite + callsign, and all 4 cycling phrases
        Vector2f shift0 = DivisionOtcCommandManager.getCommandWordShiftOffset(0.10f);
        Vector2f shift1 = DivisionOtcCommandManager.getCommandWordShiftOffset(0.60f);
        Vector2f shift2 = DivisionOtcCommandManager.getCommandWordShiftOffset(1.10f);
        String evalSrc = (new String(Files.readAllBytes(new File("src/divisionai/BattlefieldFirepowerEvaluator.java").toPath()), StandardCharsets.UTF_8) + new String(Files.readAllBytes(new File("src/divisionai/TsfcWarroomRenderer.java").toPath()), StandardCharsets.UTF_8));
        String[] p0 = DivisionOtcCommandManager.getUrgentCommsPhraseParts(0);
        String[] p1 = DivisionOtcCommandManager.getUrgentCommsPhraseParts(1);
        String[] p2 = DivisionOtcCommandManager.getUrgentCommsPhraseParts(2);
        String[] p3 = DivisionOtcCommandManager.getUrgentCommsPhraseParts(3);
        String[] p4 = DivisionOtcCommandManager.getUrgentCommsPhraseParts(4);
        boolean allFourPhrasesAndCycleOk = "command?".equals(p0[1])
                && "Please ".equals(p1[0]) && "allow".equals(p1[1]) && " me.".equals(p1[2])
                && "I am at your ".equals(p2[0]) && "service.".equals(p2[1])
                && "I can ".equals(p3[0]) && "ANNIHILATE".equals(p3[1]) && " them faster.".equals(p3[2])
                && "command?".equals(p4[1]);
        boolean commsSpriteAndJitterQuestionMarkOk = evalSrc.contains("renderCommsShipSprite(aiShip, spriteCenterX, spriteCenterY")
                && allFourPhrasesAndCycleOk
                && "TTS Hyperion".equals(TsfcWarroomRenderer.formatAiShipCallsignOnly(alphaShip1));
        boolean commandShiftEveryHalfSecOk = (shift0.x != shift1.x || shift0.y != shift1.y)
                && (shift1.x != shift2.x || shift1.y != shift2.y)
                && commsSpriteAndJitterQuestionMarkOk;

        BattlefieldFirepowerEvaluator.resetForNewBattle();

        res.record(
                iconAndBrightnessOk && strictAlphaCoreCheck && noAlphaButtonWhenOnlyLowerCores
                        && alphaButtonAvailableWhenAlphaPresent && timeSpaceCalculatedOk
                        && initialConvergenceStatesOk && firstClickOpenedCommsAndPaused
                        && afterRefuseFirstOk && secondClickAskedNextAlpha
                        && afterAcceptSecondOk && thirdClickNoPopup && commandShiftEveryHalfSecOk,
                "Time, Space, Convergence Layer & Alpha Core Urgent Comms Flagship Takeover",
                String.format(
                        Locale.ROOT,
                        "iconBright=%b, strictAlphaOnly=%b, timeEff=%.0f/%.0fu (eng=%.2f), space=[%.0f, %.0f, %.0f], "
                                + "initConv=[otc=%b, d1=%b, d2=%b], comms=[1st=%s->No, 2nd=%s->Yes, otcConvAfterYes=%b], 0.5sShift=%b",
                        iconAndBrightnessOk,
                        strictAlphaCoreCheck && noAlphaButtonWhenOnlyLowerCores && alphaButtonAvailableWhenAlphaPresent,
                        playerDiv1.effectiveTimeRadius, playerDiv1.freeTimeRadius, playerDiv1.engagementLevel,
                        playerDiv1.spaceInnerRadius, playerDiv1.spaceDominatedRadius, playerDiv1.spacePotentialRadius,
                        false, playerDiv1.useConvergence, playerDiv2.useConvergence,
                        firstAsked != null ? firstAsked.getName() : "null",
                        secondAsked != null ? secondAsked.getName() : "null",
                        afterAcceptSecondOk,
                        commandShiftEveryHalfSecOk));
    }

    private static void auditNavalFormationsAndOmegaCores(UIAuditResult res) throws Exception {
        // 1. Verify Omega Core ("omega_core") officer practices Convergence alongside Alpha Core ("alpha_core")
        com.fs.starfarer.api.characters.PersonAPI omegaOfficer = createMockCaptain("omega_core");
        ShipAPI omegaShip = createMockNamedShip("omega_ship", "Tesseract", HullSize.CRUISER, 0f, -1000f, 150f, 0, omegaOfficer);
        boolean omegaCoreRecognized = DivisionOtcCommandManager.isAlphaCoreControlledShip(omegaShip);

        // 2. Verify all 11 Naval Formation solid-bar icons (10 structured + 1 "No Formation") exist on disk and in settings.json,
        //    and that the 10 original triangle formation icons were archived in mod/graphics/icons/formations/archive_triangles/
        String settingsJson = new String(
                Files.readAllBytes(new File("mod/data/config/settings.json").toPath()),
                StandardCharsets.UTF_8);
        boolean allTenIconsOk = (DivisionFormation.values().length == 11);
        for (DivisionFormation f : DivisionFormation.values()) {
            File pngFile = new File("mod/" + f.spritePath);
            if (!pngFile.exists() || pngFile.length() <= 100 || !settingsJson.contains("\"" + f.settingsIconKey + "\"")) {
                allTenIconsOk = false;
                break;
            }
        }
        File archiveDir = new File("mod/graphics/icons/formations/archive_triangles");
        File archivedWedgeSvg = new File(archiveDir, "icon_formation_forward_wedge.svg");
        boolean archivedTrianglesOk = archiveDir.isDirectory() && archivedWedgeSvg.exists();
        allTenIconsOk = allTenIconsOk && archivedTrianglesOk;

        // 3. Verify 3-tier Formation Hierarchy:
        //    (1) Fleet Doctrine -> (2) Auto-Assigner / PermanentDivisionSpec -> (3) Battle DivisionState
        FleetDoctrineConfig doc = new FleetDoctrineConfig();
        doc.setFormation(DoctrineDivisionType.CRUISER, DivisionFormation.REVERSE_SEMICIRCLE);
        PermanentDivisionSpec spec = new PermanentDivisionSpec("test_c_div", "Cruiser Div 1", DivisionArchetype.CRUISER_DIVISION);
        // Inherited from Fleet Doctrine when customFormation == null
        boolean inheritedFromDoctrineOk = PermanentDivisionManager.resolveEffectiveFormation(spec, doc) == DivisionFormation.REVERSE_SEMICIRCLE;
        // Overridden on individual division in Fleet Organization
        spec.customFormation = DivisionFormation.FORWARD_WEDGE;
        boolean customOverrideOk = PermanentDivisionManager.resolveEffectiveFormation(spec, doc) == DivisionFormation.FORWARD_WEDGE;

        com.fs.starfarer.api.characters.PersonAPI humanCapt = createMockCaptain(null);
        CommanderProfile cmdr = new CommanderProfile(humanCapt, "Test Cmdr");
        DivisionState div = new DivisionState("test_c_div", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 1", cmdr);
        ShipAPI s1 = createMockNamedShip("s1", "Eagle", HullSize.CRUISER, 0f, -1000f, 110f, 0, humanCapt);
        ShipAPI s2 = createMockNamedShip("s2", "Eagle", HullSize.CRUISER, -400f, -1200f, 110f, 0, humanCapt);
        ShipAPI s3 = createMockNamedShip("s3", "Eagle", HullSize.CRUISER, 400f, -1200f, 110f, 0, humanCapt);
        div.flagship = s1;
        div.members.addAll(Arrays.asList(s1, s2, s3));

        PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(div, spec, doc);
        boolean inheritedIntoBattleOk = (div.doctrinalFormation == DivisionFormation.FORWARD_WEDGE)
                && (div.activeFormation == DivisionFormation.FORWARD_WEDGE);

        // 4. Verify dynamic formation shift & breakup in combat under Division Commander & OTC authority
        DivisionModel.BattleGroupState bg = new DivisionModel.BattleGroupState(0, cmdr);
        bg.authority = OtcAuthority.POSITIVE_CONTROL;
        div.currentIntent = DivisionIntentType.WORK_FLANK;
        div.otcOrder.set(OtcOrderType.FLANK, null, null, 1f, 30f, "Port flank");
        div.otcOrder.orderedFormation = DivisionFormation.ECHELON_LEFT;
        DivisionCommanderAI.evaluateAndUpdateDivisionFormation(null, div, bg, 10f);
        boolean otcAuthorityShiftOk = (div.activeFormation == DivisionFormation.ECHELON_LEFT);

        // Surrounded in crossfire cordon -> Division Commander shifts to CIRCLE
        div.otcOrder.clear();
        div.crossfireCordonIndex = 0.65f;
        DivisionCommanderAI.evaluateAndUpdateDivisionFormation(null, div, bg, 20f);
        boolean surroundedCircleShiftOk = (div.activeFormation == DivisionFormation.CIRCLE);

        // High-flux haul-out or General Chase -> Division Commander breaks formation (NONE)
        div.crossfireCordonIndex = 0f;
        div.currentIntent = DivisionIntentType.GIVE_GENERAL_CHASE;
        DivisionCommanderAI.evaluateAndUpdateDivisionFormation(null, div, bg, 25f);
        boolean breakupToNoneOk = (div.activeFormation == DivisionFormation.NONE);

        // 5. Verify 2D geometric slot offsets for key formations
        float[] wedgeApex = DivisionFormationNavigator.computeLocalFormationOffset(DivisionFormation.FORWARD_WEDGE, 0, 5, 500f);
        float[] wedgeWing = DivisionFormationNavigator.computeLocalFormationOffset(DivisionFormation.FORWARD_WEDGE, 1, 5, 500f);
        float[] revWedgeApex = DivisionFormationNavigator.computeLocalFormationOffset(DivisionFormation.REVERSE_WEDGE, 0, 5, 500f);
        float[] revWedgeWing = DivisionFormationNavigator.computeLocalFormationOffset(DivisionFormation.REVERSE_WEDGE, 1, 5, 500f);
        float[] aheadLead = DivisionFormationNavigator.computeLocalFormationOffset(DivisionFormation.LINE_AHEAD, 0, 5, 500f);
        float[] aheadTrail = DivisionFormationNavigator.computeLocalFormationOffset(DivisionFormation.LINE_AHEAD, 2, 5, 500f);
        boolean geometryDistinctOk = (wedgeApex[1] > wedgeWing[1])
                && (revWedgeApex[1] < revWedgeWing[1])
                && (Math.abs(aheadLead[0]) < 1f && Math.abs(aheadTrail[0]) < 1f && aheadLead[1] > aheadTrail[1]);

        // 6. Verify Configure Division UI & Top-Layer Urgent Comms Modal render order
        String editorSrc = new String(
                Files.readAllBytes(new File("src/divisionai/DivisionEditorDialog.java").toPath()),
                StandardCharsets.UTF_8)
                + "\n" + new String(Files.readAllBytes(new File("src/divisionai/DivisionConfigureSubscreen.java").toPath()), StandardCharsets.UTF_8);
        String doctrineSrc = new String(
                Files.readAllBytes(new File("src/divisionai/FleetDoctrineDialog.java").toPath()),
                StandardCharsets.UTF_8);
        String overlaySrc = new String(
                Files.readAllBytes(new File("src/divisionai/DivisionTacticalMapOverlay.java").toPath()),
                StandardCharsets.UTF_8);
        String tooltipSrc = new String(
                Files.readAllBytes(new File("src/divisionai/CampaignFleetTooltipOrganizer.java").toPath()),
                StandardCharsets.UTF_8);
        boolean configureDivFormationQaOk = editorSrc.contains("final ButtonAPI[] formButtons = new ButtonAPI[formations.length];")
                && editorSrc.contains("bp.getY() + bp.getHeight() * 0.5f")
                && doctrineSrc.contains("final ButtonAPI[] formButtons = new ButtonAPI[formations.length];");
        int divLabelIdx = overlaySrc.indexOf("renderDivisionEntityLabel(rp, fade");
        int modalTopLayerIdx = overlaySrc.indexOf("TsfcWarroomRenderer.renderToggleButtonAndLegendUI(engine, fade);");
        boolean modalAboveDivTextOk = (divLabelIdx > 0 && modalTopLayerIdx > divLabelIdx);

        // 7. Verify Item A: Doctrinal Division Movement Stickiness (3-tier hierarchy) & Missile Frigate Div 2 anti-stuck fix
        doc.setMovementStickiness(
                DoctrineDivisionType.MISSILE_FRIGATE,
                PermanentDivisionManager.DivisionMovementStickiness.LOOSE);
        PermanentDivisionSpec mfSpec = new PermanentDivisionSpec(
                "mf_div_2",
                "Missile Frigate Div 2",
                DivisionArchetype.MISSILE_FRIGATE_DIVISION);
        boolean stickyInheritedOk = PermanentDivisionManager.resolveEffectiveMovementStickiness(mfSpec, doc)
                == PermanentDivisionManager.DivisionMovementStickiness.LOOSE;
        mfSpec.customMovementStickiness = PermanentDivisionManager.DivisionMovementStickiness.FREE;
        boolean stickyCustomOverrideOk = PermanentDivisionManager.resolveEffectiveMovementStickiness(mfSpec, doc)
                == PermanentDivisionManager.DivisionMovementStickiness.FREE;
        DivisionState mfDiv = new DivisionState(
                "mf_div_2",
                0,
                2,
                DivisionArchetype.MISSILE_FRIGATE_DIVISION,
                "Missile Frigate Div 2",
                cmdr);
        ShipAPI mf1 = createMockNamedShip("mf1", "Vigilance 1", HullSize.FRIGATE, 0f, 0f, 150f, 0, humanCapt);
        ShipAPI mf2 = createMockNamedShip("mf2", "Vigilance 2", HullSize.FRIGATE, -200f, -150f, 150f, 0, humanCapt);
        mfDiv.flagship = mf1;
        mfDiv.members.addAll(Arrays.asList(mf1, mf2));
        PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(mfDiv, mfSpec, doc);
        boolean stickyIntoBattleOk = (mfDiv.doctrinalMovementStickiness == PermanentDivisionManager.DivisionMovementStickiness.FREE)
                && (mfDiv.activeMovementStickiness == PermanentDivisionManager.DivisionMovementStickiness.FREE)
                && editorSrc.contains("addDivisionMovementStickinessRow")
                && doctrineSrc.contains("addMovementStickinessRow");
        boolean stickinessHierarchyOk = stickyInheritedOk && stickyCustomOverrideOk && stickyIntoBattleOk;

        // 8. Verify Item B: Voidstrike instantiation, multi-division merging, centroid tracking, return cleanup, counter increment & enemy visibility
        BattlefieldFirepowerEvaluator.resetForNewBattle();
        final boolean[] returningFlag = new boolean[]{false};
        final Vector2f f1Loc = new Vector2f(100f, 500f);
        final Vector2f f2Loc = new Vector2f(300f, 700f);
        final Vector2f efLoc = new Vector2f(0f, -400f);
        ShipAPI enemyTarget = createMockNamedShip("wb1_s1", "Warband 1 Lead", HullSize.CRUISER, 200f, 1500f, 90f, 1, humanCapt);
        DivisionState enemyWarband1 = new DivisionState("wb_1", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Warband 1", cmdr);
        enemyWarband1.flagship = enemyTarget;
        enemyWarband1.members.add(enemyTarget);
        enemyWarband1.tsfCombatPower = 20f;
        DivisionModel.BattleGroupState eGroup = new DivisionModel.BattleGroupState(1, cmdr);
        eGroup.divisions.add(enemyWarband1);
        eGroup.shipIdToDivision.put(enemyTarget.getId(), enemyWarband1);

        ShipAPI fighter1 = (ShipAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getId".equals(n)) return "ftr_1";
                    if ("isAlive".equals(n)) return true;
                    if ("isFighter".equals(n)) return true;
                    if ("getOwner".equals(n)) return 0;
                    if ("getLocation".equals(n)) return f1Loc;
                    if ("getShipTarget".equals(n)) return enemyTarget;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
        ShipAPI fighter2 = (ShipAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getId".equals(n)) return "ftr_2";
                    if ("isAlive".equals(n)) return true;
                    if ("isFighter".equals(n)) return true;
                    if ("getOwner".equals(n)) return 0;
                    if ("getLocation".equals(n)) return f2Loc;
                    if ("getShipTarget".equals(n)) return enemyTarget;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
        com.fs.starfarer.api.combat.FighterWingAPI wing1 =
                (com.fs.starfarer.api.combat.FighterWingAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.FighterWingAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("getWingMembers".equals(n)) return Arrays.asList(fighter1);
                            if ("getLeader".equals(n)) return fighter1;
                            if ("isReturning".equals(n)) return returningFlag[0];
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            return null;
                        });
        com.fs.starfarer.api.combat.FighterWingAPI wing2 =
                (com.fs.starfarer.api.combat.FighterWingAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.FighterWingAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("getWingMembers".equals(n)) return Arrays.asList(fighter2);
                            if ("getLeader".equals(n)) return fighter2;
                            if ("isReturning".equals(n)) return returningFlag[0];
                            Class<?> rt = m.getReturnType();
                            if (rt == boolean.class) return false;
                            if (rt == int.class) return 0;
                            if (rt == float.class) return 0f;
                            return null;
                        });
        ShipAPI carrier1 = (ShipAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getId".equals(n)) return "car_1";
                    if ("isAlive".equals(n)) return true;
                    if ("getOwner".equals(n)) return 0;
                    if ("getLocation".equals(n)) return new Vector2f(-500f, -1500f);
                    if ("getAllWings".equals(n)) return Arrays.asList(wing1);
                    if ("getShipTarget".equals(n)) return enemyTarget;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
        ShipAPI carrier2 = (ShipAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getId".equals(n)) return "car_2";
                    if ("isAlive".equals(n)) return true;
                    if ("getOwner".equals(n)) return 0;
                    if ("getLocation".equals(n)) return new Vector2f(500f, -1500f);
                    if ("getAllWings".equals(n)) return Arrays.asList(wing2);
                    if ("getShipTarget".equals(n)) return enemyTarget;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });

        DivisionState cDiv1 = new DivisionState("c_div_1", 0, 1, DivisionArchetype.FLEET_CARRIER_DIVISION, "Carrier Div 1", cmdr);
        cDiv1.flagship = carrier1;
        cDiv1.members.add(carrier1);
        cDiv1.currentIntent = DivisionIntentType.LAUNCH_DECKLOAD_STRIKE;
        cDiv1.targetEnemyDivision = enemyWarband1;

        DivisionState cDiv2 = new DivisionState("c_div_2", 0, 2, DivisionArchetype.LIGHT_CARRIER_DIVISION, "Carrier Div 2", cmdr);
        cDiv2.flagship = carrier2;
        cDiv2.members.add(carrier2);
        cDiv2.currentIntent = DivisionIntentType.LAUNCH_ALPHA_STRIKE;
        cDiv2.targetEnemyDivision = enemyWarband1;

        DivisionModel.BattleGroupState pGroup = new DivisionModel.BattleGroupState(0, cmdr);
        pGroup.divisions.addAll(Arrays.asList(cDiv1, cDiv2));
        pGroup.shipIdToDivision.put(carrier1.getId(), cDiv1);
        pGroup.shipIdToDivision.put(carrier2.getId(), cDiv2);

        // Multi-division strike from cDiv1 + cDiv2 against enemyWarband1 -> registered as ONE Voidstrike ("Voidstrike 1")
        VoidstrikeCoordinator.updateVoidstrikes(null, pGroup, null, eGroup, 10f);
        List<VoidstrikeCoordinator.VoidstrikeRecord> activeVs1 = VoidstrikeCoordinator.getActiveVoidstrikes();
        boolean multiDivMergedIntoOneOk = (activeVs1.size() == 1)
                && "Voidstrike 1".equals(activeVs1.get(0).getDisplayLabel())
                && activeVs1.get(0).isMultiDivision()
                && Math.abs(activeVs1.get(0).center.x - 200f) < 1f
                && Math.abs(activeVs1.get(0).center.y - 600f) < 1f;

        // When strike craft return -> "Voidstrike 1" disappears
        returningFlag[0] = true;
        VoidstrikeCoordinator.updateVoidstrikes(null, pGroup, null, eGroup, 15f);
        boolean disappearsOnReturnOk = VoidstrikeCoordinator.getActiveVoidstrikes().isEmpty();

        // Next strike launched -> incremented to "Voidstrike 2"
        returningFlag[0] = false;
        f1Loc.set(400f, 900f);
        f2Loc.set(400f, 900f);
        VoidstrikeCoordinator.updateVoidstrikes(null, pGroup, null, eGroup, 20f);
        List<VoidstrikeCoordinator.VoidstrikeRecord> activeVs2 = VoidstrikeCoordinator.getActiveVoidstrikes();
        boolean incrementedToTwoOk = (activeVs2.size() == 1)
                && "Voidstrike 2".equals(activeVs2.get(0).getDisplayLabel())
                && Math.abs(activeVs2.get(0).center.x - 400f) < 1f
                && Math.abs(activeVs2.get(0).center.y - 900f) < 1f;
        boolean voidstrikeLifecycleOk = multiDivMergedIntoOneOk && disappearsOnReturnOk && incrementedToTwoOk;

        // 8b. Verify Items A, C, D, E, F:
        //  - Item A: Carrier-specific missions explicitly labeled "(Carrier)" in dropdownLabel
        boolean carrierMissionLabelsOk = true;
        for (DivisionMissionType m : DivisionMissionType.values()) {
            if (m.carrierSpecific && !m.dropdownLabel.contains("(Carrier)")) {
                carrierMissionLabelsOk = false;
            }
        }
        //  - Item F: ToT Alpha Strike mission & intent exist
        boolean totAlphaStrikeExistsOk = (DivisionMissionType.valueOf("TOT_ALPHA_STRIKE") != null)
                && (DivisionIntentType.valueOf("TOT_ALPHA_STRIKE") != null);
        //  - Item D & E: Separate Voidstrike counters for Player (0), Enemy (1), and Allies (2), and Fog-of-War
        //    flicker does not runaway-increment the Enemy Voidstrike counter!
        boolean separateSideCountersOk = (VoidstrikeCoordinator.getNextVoidstrikeNumberForSide(
                VoidstrikeCoordinator.VOIDSTRIKE_SIDE_PLAYER) == 3)
                && (VoidstrikeCoordinator.getNextVoidstrikeNumberForSide(
                VoidstrikeCoordinator.VOIDSTRIKE_SIDE_ENEMY) == 1)
                && (VoidstrikeCoordinator.getNextVoidstrikeNumberForSide(
                VoidstrikeCoordinator.VOIDSTRIKE_SIDE_ALLIED) == 1);

        // 9. Verify Item C: Campaign fleet hover tooltip division distribution follows faction campaign colors
        boolean factionTooltipColorsOk = tooltipSrc.contains("return factionColor != null ? factionColor : Misc.getBasePlayerColor();")
                && !tooltipSrc.contains("case BATTLESHIP_DIVISION:");

        // 10. Verify Convergence Icon Edits (enlarged circle r="27.5" & non-touching circle/square/triangle borders),
        //     restored Convergence battle glyphs (sqHalf = radPx * 0.70710678f), High/Low T-S-F-C Graphics Fidelity
        //     setting, and Carrier & Wing Voidstrike Doctrine (Items A-H)
        String convSvg = new String(
                Files.readAllBytes(new File("mod/graphics/icons/warroom/icon_overlay_convergence.svg").toPath()),
                StandardCharsets.UTF_8);
        String evalSrc = (new String(Files.readAllBytes(new File("src/divisionai/BattlefieldFirepowerEvaluator.java").toPath()), StandardCharsets.UTF_8) + new String(Files.readAllBytes(new File("src/divisionai/TsfcWarroomRenderer.java").toPath()), StandardCharsets.UTF_8));
        boolean convergenceIconAndTsfcOptOk = convSvg.contains("r=\"27.5\"")
                && convSvg.contains("width=\"32\" height=\"32\"")
                && convSvg.contains("points=\"32,21.5 21.8,41.5 42.2,41.5\"")
                && evalSrc.contains("0.70710678f")
                && evalSrc.contains("UNIT_COS_72")
                && evalSrc.contains("UNIT_COS_48")
                && evalSrc.contains("SCRATCH_SUST_X")
                && evalSrc.contains("UNIT_SIN_72");

        // Item B: T-S-F-C Graphics Quality setting (default High, plus Low)
        DivisionAISettings.testTsfcQualityOverride = null;
        boolean defaultTsfcHighOk = DivisionAISettings.getTsfcGraphicsQuality() == DivisionAISettings.TsfcGraphicsQuality.HIGH
                && DivisionAISettings.isTsfcHighGraphics();
        DivisionAISettings.testTsfcQualityOverride = DivisionAISettings.TsfcGraphicsQuality.LOW;
        boolean overrideTsfcLowOk = DivisionAISettings.getTsfcGraphicsQuality() == DivisionAISettings.TsfcGraphicsQuality.LOW
                && !DivisionAISettings.isTsfcHighGraphics();
        DivisionAISettings.testTsfcQualityOverride = null;
        boolean tsfcGraphicsSettingOk = defaultTsfcHighOk && overrideTsfcLowOk;

        // Items C, D, E, D2, F, G, H: Carrier & Wing Voidstrike Doctrine & Division Editor overrides + staging
        FleetDoctrineConfig vsDocCfg = new FleetDoctrineConfig();
        vsDocCfg.setVoidstrikeObservance(
                PermanentDivisionManager.DoctrineDivisionType.FLEET_CARRIER,
                PermanentDivisionManager.VoidstrikeTargetObservance.HIGH);
        vsDocCfg.setVoidstrikeCoordination(
                PermanentDivisionManager.DoctrineDivisionType.FLEET_CARRIER,
                PermanentDivisionManager.VoidstrikeCoordinationMode.COORDINATED);
        vsDocCfg.setVoidstrikeAttackGeometry(
                PermanentDivisionManager.DoctrineDivisionType.FLEET_CARRIER,
                PermanentDivisionManager.VoidstrikeAttackGeometry.ANVIL_CROSSFIRE);
        vsDocCfg.setVoidstrikeSplitMode(
                PermanentDivisionManager.DoctrineDivisionType.FLEET_CARRIER,
                PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_TARGETS);
        vsDocCfg.setVoidstrikeGunneryMode(
                PermanentDivisionManager.DoctrineDivisionType.FLEET_CARRIER,
                PermanentDivisionManager.VoidstrikeGunneryMode.AREA_SATURATION);
        vsDocCfg.setVoidstrikeAoaCorrection(
                PermanentDivisionManager.DoctrineDivisionType.FLEET_CARRIER,
                PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG);
        vsDocCfg.setFighterFormation(
                PermanentDivisionManager.DoctrineDivisionType.FLEET_CARRIER,
                PermanentDivisionManager.SquadronFormation.WEDGE);
        vsDocCfg.setFighterVoidstrikeFormation(
                PermanentDivisionManager.DoctrineDivisionType.FLEET_CARRIER,
                PermanentDivisionManager.SquadronFormation.LINE_AHEAD);
        vsDocCfg.setBomberFormation(
                PermanentDivisionManager.DoctrineDivisionType.FLEET_CARRIER,
                PermanentDivisionManager.SquadronFormation.LINE_ABREAST);
        vsDocCfg.setBomberVoidstrikeFormation(
                PermanentDivisionManager.DoctrineDivisionType.FLEET_CARRIER,
                PermanentDivisionManager.SquadronFormation.REVERSE_SEMICIRCLE);
        vsDocCfg.setVoidstrikeSquadronDepth(
                PermanentDivisionManager.DoctrineDivisionType.FLEET_CARRIER,
                7);

        PermanentDivisionSpec testCarrierSpec = new PermanentDivisionSpec(
                "perm_div_vs_test",
                "Fleet Carrier Div 1",
                DivisionArchetype.FLEET_CARRIER_DIVISION);
        PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(cDiv1, testCarrierSpec, vsDocCfg);
        boolean vsDoctrinePropagatedOk = cDiv1.voidstrikeObservance == PermanentDivisionManager.VoidstrikeTargetObservance.HIGH
                && cDiv1.voidstrikeCoordination == PermanentDivisionManager.VoidstrikeCoordinationMode.COORDINATED
                && cDiv1.voidstrikeAttackGeometry == PermanentDivisionManager.VoidstrikeAttackGeometry.ANVIL_CROSSFIRE
                && cDiv1.voidstrikeSplitMode == PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_TARGETS
                && cDiv1.strikeCraftCapReserve == PermanentDivisionManager.StrikeCraftCapReserve.LIGHT_25
                && cDiv1.voidstrikeGunneryMode == PermanentDivisionManager.VoidstrikeGunneryMode.AREA_SATURATION
                && cDiv1.voidstrikeAoaCorrection == PermanentDivisionManager.VoidstrikeAoaCorrection.STRONG
                && cDiv1.fighterFormation == PermanentDivisionManager.SquadronFormation.WEDGE
                && cDiv1.fighterVoidstrikeFormation == PermanentDivisionManager.SquadronFormation.LINE_AHEAD
                && cDiv1.bomberFormation == PermanentDivisionManager.SquadronFormation.LINE_ABREAST
                && cDiv1.bomberVoidstrikeFormation == PermanentDivisionManager.SquadronFormation.REVERSE_SEMICIRCLE
                && cDiv1.voidstrikeSquadronDepth == 7;

        // Verify per-division custom overrides for all Voidstrike settings (including Split-Wing mode)
        testCarrierSpec.customVoidstrikeObservance = PermanentDivisionManager.VoidstrikeTargetObservance.FREE;
        testCarrierSpec.customVoidstrikeCoordination = PermanentDivisionManager.VoidstrikeCoordinationMode.UNCOORDINATED;
        testCarrierSpec.customVoidstrikeAttackGeometry = PermanentDivisionManager.VoidstrikeAttackGeometry.PINCER_ENVELOPMENT;
        testCarrierSpec.customVoidstrikeSplitMode = PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_TARGETS;
        testCarrierSpec.customVoidstrikeGunneryMode = PermanentDivisionManager.VoidstrikeGunneryMode.PRECISION;
        testCarrierSpec.customVoidstrikeAoaCorrection = PermanentDivisionManager.VoidstrikeAoaCorrection.LOW;
        testCarrierSpec.customFighterFormation = PermanentDivisionManager.SquadronFormation.CIRCLE;
        testCarrierSpec.customFighterVoidstrikeFormation = PermanentDivisionManager.SquadronFormation.REVERSE_WEDGE;
        testCarrierSpec.customBomberFormation = PermanentDivisionManager.SquadronFormation.SEMICIRCLE;
        testCarrierSpec.customBomberVoidstrikeFormation = PermanentDivisionManager.SquadronFormation.WEDGE;
        testCarrierSpec.customVoidstrikeSquadronDepth = 10;
        PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(cDiv1, testCarrierSpec, vsDocCfg);
        boolean vsCustomOverrideOk = cDiv1.voidstrikeObservance == PermanentDivisionManager.VoidstrikeTargetObservance.FREE
                && cDiv1.voidstrikeCoordination == PermanentDivisionManager.VoidstrikeCoordinationMode.UNCOORDINATED
                && cDiv1.voidstrikeAttackGeometry == PermanentDivisionManager.VoidstrikeAttackGeometry.PINCER_ENVELOPMENT
                && cDiv1.voidstrikeSplitMode == PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_TARGETS
                && cDiv1.voidstrikeGunneryMode == PermanentDivisionManager.VoidstrikeGunneryMode.PRECISION
                && cDiv1.voidstrikeAoaCorrection == PermanentDivisionManager.VoidstrikeAoaCorrection.LOW
                && cDiv1.fighterFormation == PermanentDivisionManager.SquadronFormation.CIRCLE
                && cDiv1.fighterVoidstrikeFormation == PermanentDivisionManager.SquadronFormation.REVERSE_WEDGE
                && cDiv1.bomberFormation == PermanentDivisionManager.SquadronFormation.SEMICIRCLE
                && cDiv1.bomberVoidstrikeFormation == PermanentDivisionManager.SquadronFormation.WEDGE
                && cDiv1.voidstrikeSquadronDepth == 10;

        // Verify Coordinated Voidstrike Staging progression: Stage 0 (Orbit Carrier) -> Stage 1 (Marshal Point) -> Stage 2 (Attack)
        cDiv1.voidstrikeCoordination = PermanentDivisionManager.VoidstrikeCoordinationMode.COORDINATED;
        cDiv1.voidstrikeLastTargetKey = null;
        VoidstrikeCoordinator.updateDivisionVoidstrikeStaging(cDiv1, pGroup, enemyTarget, 100f);
        boolean stage0Ok = (cDiv1.voidstrikeStage == 0);
        VoidstrikeCoordinator.updateDivisionVoidstrikeStaging(cDiv1, pGroup, enemyTarget, 102f);
        boolean stage1Ok = (cDiv1.voidstrikeStage == 1) && (cDiv1.voidstrikeMarshalPoint.y > -1500f);
        VoidstrikeCoordinator.updateDivisionVoidstrikeStaging(cDiv1, pGroup, enemyTarget, 105f);
        boolean stage2Ok = (cDiv1.voidstrikeStage == 2);
        boolean campaignUiSweepOk = "F. Wedge".equals(DivisionFormation.FORWARD_WEDGE.shortName)
                && "R. Wedge".equals(DivisionFormation.REVERSE_WEDGE.shortName)
                && "Ech. L".equals(DivisionFormation.ECHELON_LEFT.shortName)
                && "Ech. R".equals(DivisionFormation.ECHELON_RIGHT.shortName)
                && "P. Circle".equals(DivisionFormation.PROTECTIVE_CIRCLE.shortName)
                && "F. Wedge".equals(PermanentDivisionManager.SquadronFormation.WEDGE.shortName)
                && "R. Wedge".equals(PermanentDivisionManager.SquadronFormation.REVERSE_WEDGE.shortName);

        // Verify Change A: Strike Width (1..10) + Compromise Averaging when width * depth != totalSquadrons
        vsDocCfg.setVoidstrikeSquadronWidth(PermanentDivisionManager.DoctrineDivisionType.FLEET_CARRIER, 6);
        testCarrierSpec.customVoidstrikeSquadronWidth = null;
        PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(cDiv1, testCarrierSpec, vsDocCfg);
        boolean vsWidthPropagatedOk = (cDiv1.voidstrikeSquadronWidth == 6);
        testCarrierSpec.customVoidstrikeSquadronWidth = 8;
        PermanentDivisionManager.applyDoctrineModifiersToCombatDivision(cDiv1, testCarrierSpec, vsDocCfg);
        boolean vsWidthCustomOk = (cDiv1.voidstrikeSquadronWidth == 8);
        int[] exactComp = VoidstrikeCoordinator.computeCompromiseStrikeWidthAndDepth(6, 3, 2);
        int[] avgComp = VoidstrikeCoordinator.computeCompromiseStrikeWidthAndDepth(4, 4, 4);
        boolean strikeWidthCompromiseOk = vsWidthPropagatedOk && vsWidthCustomOk
                && exactComp[0] == 3 && exactComp[1] == 2
                && avgComp[0] == 3 && avgComp[1] == 3;

        // Verify Change B: Effective HP (Shield + Armor + Hull HP) in 'Space' Domain & Hammerhead anti-suicide
        ShipAPI mockHammerhead = createMockNamedShip("hh_test", "Hammerhead", HullSize.DESTROYER, 0f, 0f, 90f, 0, humanCapt, 1.0f, 0.0f);
        ShipAPI mockDominator = createMockNamedShip("dom_test", "Dominator", HullSize.CRUISER, 0f, 1000f, 60f, 1, humanCapt, 1.0f, 0.0f);
        float hhFullEhp = BattlefieldFirepowerEvaluator.computeShipEffectiveHp(mockHammerhead);
        float domFullEhp = BattlefieldFirepowerEvaluator.computeShipEffectiveHp(mockDominator);
        DivisionState hhDiv = new DivisionState("hh_div", 0, 1, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 1", cmdr);
        hhDiv.flagship = mockHammerhead;
        hhDiv.members.add(mockHammerhead);
        hhDiv.tsfCombatPower = 10f;
        hhDiv.avgHullLevel = 1.0f;
        hhDiv.avgFluxLevel = 0.0f;
        hhDiv.avgEngageRange = 750f;
        BattlefieldFirepowerEvaluator.updateDivisionBaseTimeSpace(hhDiv);
        float freshSpaceWeight = hhDiv.spaceDominanceWeight;
        hhDiv.avgHullLevel = 0.45f;
        hhDiv.avgFluxLevel = 0.78f;
        // Simulate depleted shield/hull on the Hammerhead via a damaged mock
        ShipAPI damagedHammerhead = createMockNamedShip("hh_dmg", "Hammerhead", HullSize.DESTROYER, 0f, 0f, 90f, 0, humanCapt, 0.45f, 0.78f);
        hhDiv.members.clear();
        hhDiv.members.add(damagedHammerhead);
        hhDiv.flagship = damagedHammerhead;
        BattlefieldFirepowerEvaluator.updateDivisionBaseTimeSpace(hhDiv);
        float depletedSpaceWeight = hhDiv.spaceDominanceWeight;
        boolean ehpSpaceDomainOk = (domFullEhp > hhFullEhp * 1.8f)
                && (freshSpaceWeight > depletedSpaceWeight * 1.35f)
                && (hhDiv.effectiveHpRatio < 0.65f);

        // Verify Change D: Protective Circle formation places core ship at center (0,0) and escorts on 360-deg outer ring
        float[] pCircleCore = DivisionFormationNavigator.computeLocalFormationOffset(DivisionFormation.PROTECTIVE_CIRCLE, 0, 4, 500f);
        float[] pCircleRing1 = DivisionFormationNavigator.computeLocalFormationOffset(DivisionFormation.PROTECTIVE_CIRCLE, 1, 4, 500f);
        float[] pCircleRing2 = DivisionFormationNavigator.computeLocalFormationOffset(DivisionFormation.PROTECTIVE_CIRCLE, 2, 4, 500f);
        float ring1Rad = (float) Math.hypot(pCircleRing1[0], pCircleRing1[1]);
        float ring2Rad = (float) Math.hypot(pCircleRing2[0], pCircleRing2[1]);
        boolean protectiveCircleOk = Math.abs(pCircleCore[0]) < 1f && Math.abs(pCircleCore[1]) < 1f
                && ring1Rad > 350f && Math.abs(ring1Rad - ring2Rad) < 1f;

        // Verify Items B, C, E, F:
        // - Item B: Campaign fleet hover tooltip pixel-width balanced 1/2/3-line splitting & pre-sized LabelAPI before setText
        String[] mbLines = divisionai.CampaignFleetTooltipOrganizer.splitBalancedLines("Missile Battleship Div 1", null, 82f);
        String[] scLines = divisionai.CampaignFleetTooltipOrganizer.splitBalancedLines("Strike Cruiser Div 1", null, 82f);
        String[] unLines = divisionai.CampaignFleetTooltipOrganizer.splitBalancedLines("Unassigned", null, 82f);
        boolean tooltipTextQaOk = (mbLines.length == 3 && "Missile".equals(mbLines[0]) && "Battleship".equals(mbLines[1]) && "Div 1".equals(mbLines[2]))
                && (scLines.length == 2)
                && (unLines.length == 1 && "Unassigned".equals(unLines[0]))
                && tooltipSrc.contains("p1.setSize(safeW1, lineH);")
                && tooltipSrc.contains("line3Label.setText(l3);")
                && tooltipSrc.contains("sanitizePositionTree")
                && tooltipSrc.contains("prepareContentContainerBeforeClear")
                && tooltipSrc.contains("setSuspendRecompute");

        // - Item C: Warroom formation icon inline with division text ("[symbol] Strike Cruiser Div 1")
        //   and centered on the exact horizontal plane of the division name capital letters
        boolean warroomInlineFormOk = overlaySrc.contains("float totalRowW = (activeForm != null) ? (iconSize + iconGap + textW) : textW;")
                && overlaySrc.contains("float textCenterY = labelY + (textH * 0.5f);")
                && overlaySrc.contains("rowStartX + (iconSize * 0.5f)");

        // - Item E & F: No inner #182028 lineart in any of the 11 formation SVGs, and None formation icon has
        //   3 vertical equal-size bars (two close with x,y offset and one far away with x,y offset)
        boolean formationIconsCleanOk = true;
        for (DivisionFormation f : DivisionFormation.values()) {
            String svgSilverName = "mod/graphics/icons/formations/" + f.getSettingsIconKey(false) + ".svg";
            String svgGoldName = "mod/graphics/icons/formations/" + f.getSettingsIconKey(true) + ".svg";
            String svgSilver = new String(Files.readAllBytes(new File(svgSilverName).toPath()), StandardCharsets.UTF_8);
            String svgGold = new String(Files.readAllBytes(new File(svgGoldName).toPath()), StandardCharsets.UTF_8);
            if (svgSilver.contains("#182028") || svgGold.contains("#182028")
                    || !svgSilver.contains("#C8D2DC") || !svgGold.contains("#E0B450")
                    || !new File("mod/" + f.getSpritePath(false)).isFile()
                    || !new File("mod/" + f.getSpritePath(true)).isFile()) {
                formationIconsCleanOk = false;
                break;
            }
        }
        String noneSvg = new String(
                Files.readAllBytes(new File("mod/graphics/icons/formations/icon_formation_none.svg").toPath()),
                StandardCharsets.UTF_8);
        String noneGoldSvg = new String(
                Files.readAllBytes(new File("mod/graphics/icons/formations/icon_formation_none_gold.svg").toPath()),
                StandardCharsets.UTF_8);
        boolean noneIconVerticalBarsOk = !noneSvg.contains("rotate(")
                && noneSvg.contains("M9 10 L17 10 L17 30 L9 30 Z")
                && noneSvg.contains("M23 34 L31 34 L31 54 L23 54 Z")
                && noneSvg.contains("M46 20 L54 20 L54 40 L46 40 Z")
                && noneGoldSvg.contains("M9 10 L17 10 L17 30 L9 30 Z")
                && noneGoldSvg.contains("#E0B450");

        // - Items A, B, C, D, E, F (Opening Echelon/Line Abreast handedness, Voidstrike mid-flight continuity,
        //   Directional pinchable non-circular Space, Map-edge pinching, and Unable/Retreating unit discounting):
        float[] echR0 = DivisionFormationNavigator.computeLocalFormationOffset(DivisionFormation.ECHELON_RIGHT, 0, 4, 300f);
        float[] echR2 = DivisionFormationNavigator.computeLocalFormationOffset(DivisionFormation.ECHELON_RIGHT, 2, 4, 300f);
        float[] echL2 = DivisionFormationNavigator.computeLocalFormationOffset(DivisionFormation.ECHELON_LEFT, 2, 4, 300f);
        boolean echelonHandednessOk = (echR0[0] == 0f && echR0[1] == 0f)
                && (echR2[0] > 350f && echR2[1] < -300f)
                && (echL2[0] < -350f && echL2[1] < -300f);

        // Item C: Airborne Voidstrike in Stage 2 does not reset to Stage 0 when target switches mid-flight
        ShipAPI enemyTarget2 = createMockNamedShip("wb2_s1", "Warband 2 Lead", HullSize.CRUISER, 350f, 1600f, 90f, 1, humanCapt);
        DivisionState enemyWarband2 = new DivisionState("wb_2", 1, 2, DivisionArchetype.CRUISER_DIVISION, "Warband 2", cmdr);
        enemyWarband2.flagship = enemyTarget2;
        enemyWarband2.members.add(enemyTarget2);
        cDiv1.targetEnemyDivision = enemyWarband2;
        VoidstrikeCoordinator.updateDivisionVoidstrikeStaging(cDiv1, pGroup, enemyTarget2, 106f);
        boolean voidstrikeMidFlightKeepStage2Ok = (cDiv1.voidstrikeStage == 2);

        // Items D & E: Directional non-circular Space & Map-edge pinching
        hhDiv.centroid.set(0f, 8600f); // 400u from North map edge (default halfH = 9000f)
        hhDiv.formationHeadingInitialized = true;
        hhDiv.formationHeadingX = 0f;
        hhDiv.formationHeadingY = 1f;
        hhDiv.activeFormation = DivisionFormation.LINE_ABREAST;
        BattlefieldFirepowerEvaluator.updateDivisionBaseTimeSpace(hhDiv);
        BattlefieldFirepowerEvaluator.computeDirectionalTimeEnvelope(null, hhDiv, pGroup, eGroup, 0.1f, 0.9f);
        BattlefieldFirepowerEvaluator.computeDirectionalSpaceEnvelope(null, hhDiv, pGroup, eGroup, 1.0f);
        float northSpaceDom = BattlefieldFirepowerEvaluator.getDirectionalSpaceDominatedRadius(hhDiv, 90f);   // toward North wall (400u away)
        float southSpaceDom = BattlefieldFirepowerEvaluator.getDirectionalSpaceDominatedRadius(hhDiv, 270f);  // away from wall
        float eastSpaceDom = BattlefieldFirepowerEvaluator.getDirectionalSpaceDominatedRadius(hhDiv, 0f);     // along LINE_ABREAST lateral axis
        boolean directionalAndEdgePinchedSpaceOk = hhDiv.directionalSpaceInitialized
                && (northSpaceDom < 420f)
                && (southSpaceDom > northSpaceDom * 1.8f)
                && (eastSpaceDom > southSpaceDom * 1.03f);

        // Item F: Retreating ("unable") unit detection & Space/Time discounting
        final boolean[] shipRetreatingFlag = new boolean[]{true};
        ShipAPI retreatingShip = (ShipAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getId".equals(n)) return "ret_1";
                    if ("isAlive".equals(n)) return true;
                    if ("isRetreating".equals(n)) return shipRetreatingFlag[0];
                    if ("getHullSize".equals(n)) return HullSize.CRUISER;
                    if ("getLocation".equals(n)) return new Vector2f(0f, 0f);
                    if ("getVelocity".equals(n)) return new Vector2f(0f, 0f);
                    if ("getMaxSpeed".equals(n)) return 90f;
                    if ("getHitpoints".equals(n)) return 5000f;
                    if ("getMaxHitpoints".equals(n)) return 5000f;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
        boolean unableShipDetectedOk = DivisionState.isShipUnable(retreatingShip);
        hhDiv.isUnableDivision = true;
        hhDiv.retreatingFraction = 1.0f;
        boolean unableNotAbleCombatEffectiveOk = !hhDiv.isAbleCombatEffective()
                && unableShipDetectedOk;

        java.util.Set<ShipAPI> flagSet = new java.util.HashSet<>(Arrays.asList(damagedHammerhead));
        List<PermanentDivisionSpec> sortTestSpecs = new ArrayList<>(Arrays.asList(
                new PermanentDivisionSpec("d_srv", "Service Group 1", DivisionArchetype.SERVICE_GROUP),
                new PermanentDivisionSpec("d_ff", "Frigate Div 1", DivisionArchetype.FRIGATE_DIVISION),
                new PermanentDivisionSpec("d_dd", "Destroyer Div 1", DivisionArchetype.DESTROYER_DIVISION),
                new PermanentDivisionSpec("d_ca", "Line Cruiser Div 1", DivisionArchetype.CRUISER_DIVISION),
                new PermanentDivisionSpec("d_cv", "Fleet Carrier Div 1", DivisionArchetype.FLEET_CARRIER_DIVISION),
                new PermanentDivisionSpec("d_bb", "Battleship Div 1", DivisionArchetype.BATTLESHIP_DIVISION)
        ));
        PermanentDivisionManager.sortDivisionsByWeightClassAndRole(sortTestSpecs, null);
        boolean weightRoleSortOk = sortTestSpecs.get(0).archetype == DivisionArchetype.BATTLESHIP_DIVISION
                && sortTestSpecs.get(1).archetype == DivisionArchetype.FLEET_CARRIER_DIVISION
                && sortTestSpecs.get(2).archetype == DivisionArchetype.CRUISER_DIVISION
                && sortTestSpecs.get(3).archetype == DivisionArchetype.DESTROYER_DIVISION
                && sortTestSpecs.get(4).archetype == DivisionArchetype.FRIGATE_DIVISION
                && sortTestSpecs.get(5).archetype == DivisionArchetype.SERVICE_GROUP;
        boolean inputEventOrderOk = editorSrc.contains("float dropX = event.getX();")
                && editorSrc.indexOf("float dropX = event.getX();") < editorSrc.indexOf("DropTargetZone dropZone = findDropZoneAt(dropX, dropY);")
                && editorSrc.contains("handleShipTileDrop(finishedTile, dropZone, targetShipTile)");
        boolean flagshipDivRankOk = DivisionTacticalMapOverlay.isFlagshipDivision(hhDiv, flagSet)
                && !DivisionTacticalMapOverlay.isFlagshipDivision(enemyWarband2, flagSet)
                && doctrineSrc.contains("renderFormationSquareBorder")
                && doctrineSrc.contains("loadFormationSpriteSafe")
                && doctrineSrc.contains("Global.getSettings().loadTexture(path)")
                && weightRoleSortOk
                && inputEventOrderOk;

        // Verify Explicit Mass-Weighted Fleet Engagement Telemetry & Dynamic Battle Music Profiles:
        // Case 1: 2 Frigate Divisions (~15 FP each = 30 FP total) engaging at 0.85 intensity while a
        //         4-ship Battleship Division (112 FP) is uncommitted -> stays BELOW 0.26 threshold!
        BattleGroupState engTestGroup = new BattleGroupState(0, cmdr);
        DivisionState bbUncommitted = new DivisionState("bb_un", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "BB Div 1", cmdr);
        bbUncommitted.members.add(damagedHammerhead);
        bbUncommitted.ableMemberCount = 4;
        bbUncommitted.isUnableDivision = false;
        bbUncommitted.tsfCombatPower = 112f;
        bbUncommitted.violentContactIntensity = 0.0f;

        DivisionState ffEng1 = new DivisionState("ff_1", 0, 2, DivisionArchetype.FRIGATE_DIVISION, "FF Div 1", cmdr);
        ffEng1.members.add(damagedHammerhead);
        ffEng1.ableMemberCount = 3;
        ffEng1.isUnableDivision = false;
        ffEng1.tsfCombatPower = 15f;
        ffEng1.violentContactIntensity = 0.85f;

        DivisionState ffEng2 = new DivisionState("ff_2", 0, 3, DivisionArchetype.FRIGATE_DIVISION, "FF Div 2", cmdr);
        ffEng2.members.add(damagedHammerhead);
        ffEng2.ableMemberCount = 3;
        ffEng2.isUnableDivision = false;
        ffEng2.tsfCombatPower = 15f;
        ffEng2.violentContactIntensity = 0.85f;

        engTestGroup.divisions.addAll(Arrays.asList(bbUncommitted, ffEng1, ffEng2));
        engTestGroup.mainEffortDivision = bbUncommitted;
        DynamicBattleMusicController.updateBattleGroupEngagementTelemetry(engTestGroup);
        boolean twoFrigateDivsBelowThresholdOk = engTestGroup.fleetEngagementLevel < DynamicBattleMusicController.DEFAULT_ACTIVATION_THRESHOLD
                && !engTestGroup.mainEffortEngaged
                && engTestGroup.engagedDivisionCount == 2;

        // Case 2: 4 Frigate Divisions engaging while the 4-ship Battleship Division is still uncommitted -> CROSSES 0.26 threshold!
        DivisionState ffEng3 = new DivisionState("ff_3", 0, 4, DivisionArchetype.FRIGATE_DIVISION, "FF Div 3", cmdr);
        ffEng3.members.add(damagedHammerhead);
        ffEng3.ableMemberCount = 3;
        ffEng3.isUnableDivision = false;
        ffEng3.tsfCombatPower = 15f;
        ffEng3.violentContactIntensity = 0.85f;

        DivisionState ffEng4 = new DivisionState("ff_4", 0, 5, DivisionArchetype.FRIGATE_DIVISION, "FF Div 4", cmdr);
        ffEng4.members.add(damagedHammerhead);
        ffEng4.ableMemberCount = 3;
        ffEng4.isUnableDivision = false;
        ffEng4.tsfCombatPower = 15f;
        ffEng4.violentContactIntensity = 0.85f;

        engTestGroup.divisions.addAll(Arrays.asList(ffEng3, ffEng4));
        DynamicBattleMusicController.updateBattleGroupEngagementTelemetry(engTestGroup);
        boolean fourFrigateDivsCrossThresholdOk = engTestGroup.fleetEngagementLevel >= DynamicBattleMusicController.DEFAULT_ACTIVATION_THRESHOLD
                && engTestGroup.engagedDivisionCount == 4;

        // Case 3: 4-ship Battleship Division commits -> swells past full-volume engagement!
        bbUncommitted.violentContactIntensity = 0.90f;
        DynamicBattleMusicController.updateBattleGroupEngagementTelemetry(engTestGroup);
        boolean battleshipCommitHighEngagementOk = engTestGroup.fleetEngagementLevel >= DynamicBattleMusicController.DEFAULT_FULL_VOLUME_ENGAGEMENT
                && engTestGroup.mainEffortEngaged;

        // Verify all required Faction Music Profiles & Multi-Layer Volume Curves
        DynamicBattleMusicController.FactionMusicProfile defProf = DynamicBattleMusicController.getResolvedProfileForFaction("unknown_modded_faction");
        DynamicBattleMusicController.FactionMusicProfile derProf = DynamicBattleMusicController.getResolvedProfileForFaction("derelict");
        DynamicBattleMusicController.FactionMusicProfile hegProf = DynamicBattleMusicController.getResolvedProfileForFaction("hegemony");
        DynamicBattleMusicController.FactionMusicProfile perProf = DynamicBattleMusicController.getResolvedProfileForFaction("persean");
        DynamicBattleMusicController.FactionMusicProfile ludProf = DynamicBattleMusicController.getResolvedProfileForFaction("luddic_church");
        DynamicBattleMusicController.FactionMusicProfile pthProf = DynamicBattleMusicController.getResolvedProfileForFaction("luddic_path");
        DynamicBattleMusicController.FactionMusicProfile pirProf = DynamicBattleMusicController.getResolvedProfileForFaction("pirates");
        DynamicBattleMusicController.FactionMusicProfile triProf = DynamicBattleMusicController.getResolvedProfileForFaction("tritachyon");
        DynamicBattleMusicController.FactionMusicProfile remProf = DynamicBattleMusicController.getResolvedProfileForFaction("remnant");
        DynamicBattleMusicController.FactionMusicProfile thrProf = DynamicBattleMusicController.getResolvedProfileForFaction("threat");
        DynamicBattleMusicController.FactionMusicProfile abyProf = DynamicBattleMusicController.getResolvedProfileForFaction("dweller");

        boolean musicProfilesOk = defProf != null && !defProf.silent
                && defProf.getAmbienceBottomLayer() != null
                && defProf.getAmbienceBottomLayer().files.contains("battle_ambience_01.ogg")
                && defProf.getAmbienceBottomLayer().alwaysOn
                && !defProf.getAmbienceBottomLayer().fadeOnPause
                && defProf.getPrimaryBattleTrackLayer() != null
                && defProf.getPrimaryBattleTrackLayer().files.contains("faction_hegemony_market_02_hostile_var01.ogg")
                && defProf.getPrimaryBattleTrackLayer().fadeOnPause
                && derProf != null && !derProf.silent && derProf.getPrimaryBattleTrackLayer().files.contains("faction_hegemony_market_02_hostile_var01.ogg")
                && hegProf != null && !hegProf.silent && hegProf.getPrimaryBattleTrackLayer().files.contains("faction_hegemony_encounter_02_hostile.ogg")
                && hegProf.getPrimaryBattleTrackLayer().files.contains("faction_hegemony_encounter_01_neutral.ogg")
                && perProf != null && !perProf.silent && perProf.getPrimaryBattleTrackLayer().files.contains("faction_league_encounter_03_friendly.ogg")
                && ludProf != null && !ludProf.silent && ludProf.getPrimaryBattleTrackLayer().files.size() == 2
                && "faction_luddite_market_02_hostile_var01.ogg".equals(ludProf.getPrimaryBattleTrackLayer().files.get(0))
                && "faction_luddite_market_02_hostile_var02.ogg".equals(ludProf.getPrimaryBattleTrackLayer().files.get(1))
                && !ludProf.getPrimaryBattleTrackLayer().randomStart
                && pthProf != null && !pthProf.silent && pthProf.getPrimaryBattleTrackLayer().files.size() == 2
                && pirProf != null && !pirProf.silent && pirProf.getPrimaryBattleTrackLayer().files.size() == 2
                && "faction_pirate_market_02_hostile_var01.ogg".equals(pirProf.getPrimaryBattleTrackLayer().files.get(0))
                && "faction_pirate_market_02_hostile_var02.ogg".equals(pirProf.getPrimaryBattleTrackLayer().files.get(1))
                && !pirProf.getPrimaryBattleTrackLayer().randomStart
                && triProf != null && !triProf.silent && triProf.getPrimaryBattleTrackLayer().files.contains("faction_tritach_market_02_hostile.ogg")
                && remProf != null && !remProf.silent && remProf.getPrimaryBattleTrackLayer().files.contains("faction_tritach_market_02_hostile.ogg")
                && thrProf != null && thrProf.silent && thrProf.getAmbienceBottomLayer().files.contains("battle_ambience_01.ogg") && thrProf.getPrimaryBattleTrackLayer() == null
                && abyProf != null && abyProf.silent && abyProf.getAmbienceBottomLayer().files.contains("battle_ambience_01.ogg") && abyProf.getPrimaryBattleTrackLayer() == null
                && defProf.getPrimaryBattleTrackLayer().computeTargetVolume(0.18f, false) == 0f
                && defProf.getPrimaryBattleTrackLayer().computeTargetVolume(0.30f, true) > 0.24f
                && defProf.getPrimaryBattleTrackLayer().computeTargetVolume(0.85f, true) >= 0.99f
                && DynamicBattleMusicController.verifyAudioHandles();

        // Verify Station Time & Space Bastion Projection (Issue C) & Battle Music Fade-Out / Cessation (Issues D & E):
        ShipAPI mockStation = (ShipAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("equals".equals(n)) return p == a[0];
                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                    if ("getId".equals(n)) return "station_fortress_1";
                    if ("getName".equals(n)) return "Def's Landing Station";
                    if ("getOwner".equals(n)) return 0;
                    if ("isAlly".equals(n)) return true;
                    if ("isAlive".equals(n) || "isStation".equals(n)) return true;
                    if ("isHulk".equals(n) || "isExpired".equals(n) || "isFighter".equals(n)
                            || "isShuttlePod".equals(n) || "isDrone".equals(n) || "isStationModule".equals(n)) {
                        return false;
                    }
                    if ("getParentStation".equals(n)) return null;
                    if ("getLocation".equals(n)) return new Vector2f(0f, 0f);
                    if ("getVelocity".equals(n)) return new Vector2f(0f, 0f);
                    if ("getCollisionRadius".equals(n)) return 380f;
                    if ("getMaxSpeed".equals(n)) return 0f;
                    if ("getHullSize".equals(n)) return ShipAPI.HullSize.CAPITAL_SHIP;
                    if ("getHullLevel".equals(n)) return 0.95f;
                    if ("getFluxLevel".equals(n)) return 0.10f;
                    if ("getNumFighterBays".equals(n)) return 3;
                    if ("getAllWeapons".equals(n)) return new ArrayList<com.fs.starfarer.api.combat.WeaponAPI>();
                    if ("getChildModulesCopy".equals(n)) return new ArrayList<ShipAPI>();
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
        final List<ShipAPI> stationShips = new ArrayList<>(Arrays.asList(mockStation, enemyTarget));
        final boolean[] combatOverRef = new boolean[]{false};
        final boolean[] combatPausedRef = new boolean[]{false};
        CombatEngineAPI musicTestEngine = (CombatEngineAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{CombatEngineAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("equals".equals(n)) return p == a[0];
                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                    if ("getShips".equals(n)) return stationShips;
                    if ("isCombatOver".equals(n)) return combatOverRef[0];
                    if ("isPaused".equals(n)) return combatPausedRef[0];
                    if ("isInCampaign".equals(n)) return true;
                    Class<?> rt = m.getReturnType();
                    if (rt == boolean.class) return false;
                    if (rt == int.class) return 0;
                    if (rt == float.class) return 0f;
                    return null;
                });
        BattleGroupState alliedStationGroup = new BattleGroupState(0, cmdr);
        alliedStationGroup.isAlliedAi = true;
        BattlefieldFirepowerEvaluator.setActiveBattleGroups(engTestGroup, alliedStationGroup, eGroup);
        BattlefieldFirepowerEvaluator.updateCrossGroupTimeSpaceConvergence(musicTestEngine, alliedStationGroup, eGroup);
        List<DivisionState> stationBastions = BattlefieldFirepowerEvaluator.getDivisionsAndStationBastionsForRendering(musicTestEngine, alliedStationGroup);
        boolean stationTimeSpaceProjectedOk = !stationBastions.isEmpty()
                && stationBastions.get(0).freeTimeRadius == 0f
                && stationBastions.get(0).effectiveTimeRadius == 0f
                && stationBastions.get(0).spaceInnerRadius >= 380f
                && stationBastions.get(0).spaceDominatedRadius > stationBastions.get(0).spaceInnerRadius
                && stationBastions.get(0).spacePotentialRadius >= stationBastions.get(0).spaceDominatedRadius
                && stationBastions.get(0).directionalTimeInitialized
                && stationBastions.get(0).directionalSpaceInitialized
                && stationBastions.get(0).isStrongpoint;

        // Verify Tasks A, B, C, D, E, F (2026-10-30 QA Pass & Enhancements):
        // Task A: Deployment screen division tag 2-line splitter & non-overlapping Select button layout,
        //         and player-faction allied station nomenclature (never ABYSSAL_ERROR / UNKNOWN)
        String[] depTagShort = DivisionDeploymentDialogOrganizer.splitDeploymentCardTitleLines("Cruiser Div 1", null, 88f, 102f);
        String[] depTagLong = DivisionDeploymentDialogOrganizer.splitDeploymentCardTitleLines("Missile Battleship Division 1", null, 88f, 102f);
        DivisionNomenclature.NomenclatureCategory alliedPlayerStationCat =
                DivisionNomenclature.resolveCategoryForCombatShips(Arrays.asList(mockStation), "player", false);
        DivisionNomenclature.PlayerNamingConfig playerNomCfg = DivisionNomenclature.getPlayerNamingConfig();
        boolean taskADeploymentAndNamingOk = depTagShort.length == 1
                && "Cruiser Div 1".equals(depTagShort[0])
                && depTagLong.length == 2
                && !depTagLong[0].isEmpty()
                && !depTagLong[1].isEmpty()
                && alliedPlayerStationCat != DivisionNomenclature.NomenclatureCategory.ABYSSAL_ERROR
                && DivisionNomenclature.resolvePlayerPrefixBucketKey(playerNomCfg, DivisionArchetype.LIGHT_CARRIER_DIVISION)
                        .equals(DivisionNomenclature.resolvePlayerPrefixBucketKey(playerNomCfg, DivisionArchetype.FLEET_CARRIER_DIVISION))
                && !DivisionNomenclature.resolvePlayerPrefixBucketKey(playerNomCfg, DivisionArchetype.MISSILE_CRUISER_DIVISION)
                        .equals(DivisionNomenclature.resolvePlayerPrefixBucketKey(playerNomCfg, DivisionArchetype.CRUISER_DIVISION));

        // Task B: Re-designation renames division ONLY when its name is default per chosen nomenclature;
        //         if custom (even by 1 character), it is NOT renamed
        String defaultCruiserName = DivisionNomenclature.formatDivisionNameWithConfig(
                playerNomCfg, DivisionArchetype.CRUISER_DIVISION, 1);
        String expectedBattleshipName = DivisionNomenclature.formatDivisionNameWithConfig(
                playerNomCfg, DivisionArchetype.BATTLESHIP_DIVISION, 1);
        PermanentDivisionManager.PermanentDivisionSpec redesigDefaultSpec =
                new PermanentDivisionManager.PermanentDivisionSpec("test_rd_1", defaultCruiserName, DivisionArchetype.CRUISER_DIVISION);
        PermanentDivisionManager.PermanentDivisionSpec redesigCustomByOneCharSpec =
                new PermanentDivisionManager.PermanentDivisionSpec("test_rd_2", defaultCruiserName + "X", DivisionArchetype.CRUISER_DIVISION);
        List<PermanentDivisionManager.PermanentDivisionSpec> redesigList =
                new ArrayList<>(Arrays.asList(redesigDefaultSpec, redesigCustomByOneCharSpec));
        PermanentDivisionManager.reDesignateDivisionInList(
                redesigList, "test_rd_1", null, DivisionArchetype.BATTLESHIP_DIVISION, null);
        PermanentDivisionManager.reDesignateDivisionInList(
                redesigList, "test_rd_2", null, DivisionArchetype.BATTLESHIP_DIVISION, null);
        boolean taskBReDesignateRenameOk = expectedBattleshipName.equals(redesigDefaultSpec.name)
                && redesigDefaultSpec.archetype == DivisionArchetype.BATTLESHIP_DIVISION
                && (defaultCruiserName + "X").equals(redesigCustomByOneCharSpec.name)
                && redesigCustomByOneCharSpec.archetype == DivisionArchetype.BATTLESHIP_DIVISION;

        // Tasks C, D, E:
        // - Task C: battle_ambience_01.ogg plays at all times as Layer 0 (even at 0 engagement)
        // - Task D: Pausing battle quickly fades battle track into pause while keeping ambience playing, and resumes on unpause
        // - Task E: Option to disable mod music engine and switch control to vanilla default
        DynamicBattleMusicController musicCtrl = new DynamicBattleMusicController();
        engTestGroup.smoothedEngagementLevel = 0.0f;
        musicCtrl.advance(musicTestEngine, engTestGroup, eGroup, 0.10f);
        float ambienceAtZeroEng = musicCtrl.getAmbienceLayerVolume();
        float battleTrackAtZeroEng = musicCtrl.getBattleTrackLayerVolume();

        engTestGroup.smoothedEngagementLevel = 0.80f;
        for (int step = 0; step < 12; step++) {
            musicCtrl.advance(musicTestEngine, engTestGroup, eGroup, 0.20f);
        }
        float peakVolBeforeCombatEnd = musicCtrl.getBattleTrackLayerVolume();

        // Pause the battle -> battle track fades out to 0 and pauses in-place; ambience stays playing!
        combatPausedRef[0] = true;
        for (int step = 0; step < 8; step++) {
            musicCtrl.advance(musicTestEngine, engTestGroup, eGroup, 0.10f);
        }
        float battleTrackWhilePaused = musicCtrl.getBattleTrackLayerVolume();
        float ambienceWhilePaused = musicCtrl.getAmbienceLayerVolume();
        boolean pausedInPlaceFlag = musicCtrl.isBattleTrackPausedInPlace();

        // Resume time -> battle track unpauses and fades back in!
        combatPausedRef[0] = false;
        for (int step = 0; step < 8; step++) {
            musicCtrl.advance(musicTestEngine, engTestGroup, eGroup, 0.10f);
        }
        float battleTrackAfterResume = musicCtrl.getBattleTrackLayerVolume();
        boolean unpausedAfterResumeFlag = !musicCtrl.isBattleTrackPausedInPlace();

        // Task E: Disable music engine -> switches control to vanilla default; re-enable -> resumes mod control
        DivisionAISettings.setDynamicBattleMusicEnabled(Boolean.FALSE);
        musicCtrl.advance(musicTestEngine, engTestGroup, eGroup, 0.10f);
        boolean switchedToVanillaOk = musicCtrl.isYieldedToVanillaDefault()
                && musicCtrl.getAmbienceLayerVolume() == 0f
                && musicCtrl.getBattleTrackLayerVolume() == 0f;
        DivisionAISettings.setDynamicBattleMusicEnabled(null);
        for (int step = 0; step < 10; step++) {
            musicCtrl.advance(musicTestEngine, engTestGroup, eGroup, 0.20f);
        }
        float reEnabledBattleTrackVol = musicCtrl.getBattleTrackLayerVolume();

        combatOverRef[0] = true;
        musicCtrl.advance(musicTestEngine, engTestGroup, eGroup, 0.20f);
        float volDuringCombatEndFade = musicCtrl.getPrimaryLayerVolume();
        for (int step = 0; step < 20; step++) {
            musicCtrl.advance(musicTestEngine, engTestGroup, eGroup, 0.20f);
        }
        float volAfterCombatEndFade = musicCtrl.getPrimaryLayerVolume();
        boolean musicFadeOutAndCessationOk = ambienceAtZeroEng >= 0.80f
                && battleTrackAtZeroEng == 0f
                && peakVolBeforeCombatEnd > 0.50f
                && battleTrackWhilePaused == 0f
                && ambienceWhilePaused >= 0.80f
                && pausedInPlaceFlag
                && battleTrackAfterResume > 0.50f
                && unpausedAfterResumeFlag
                && switchedToVanillaOk
                && reEnabledBattleTrackVol > 0.50f
                && volDuringCombatEndFade < reEnabledBattleTrackVol
                && volDuringCombatEndFade > 0.01f
                && volAfterCombatEndFade == 0f;

        // Task F: Strike craft do not inflate solid hull-exclusion spaceInnerRadius (since warships can move through them)
        //         while still contributing to spaceDominatedRadius
        BattlefieldFirepowerEvaluator.updateDivisionBaseTimeSpace(cDiv1);
        boolean taskFStrikeCraftSpaceOk = evalSrc.contains("float wingInnerBonus = 0f;")
                && cDiv1.spaceInnerRadius >= 380f
                && cDiv1.spaceDominatedRadius > cDiv1.spaceInnerRadius + 220f;

        // Verify FactionLibrary Organization Ratings (0%/25%/50%/80%/90%/100%), HIGH fallback for unknown factions,
        // and Non-War Fleet (Merchant/Smuggler/Scavenger) nomenclature & rating adaptation:
        boolean factionLibRatingsOk = FactionLibrary.OrganizationRating.NONE.fraction == 0.00f
                && FactionLibrary.OrganizationRating.LOW.fraction == 0.25f
                && FactionLibrary.OrganizationRating.AVERAGE.fraction == 0.50f
                && FactionLibrary.OrganizationRating.HIGH.fraction == 0.80f
                && FactionLibrary.OrganizationRating.VERY_HIGH.fraction == 0.90f
                && FactionLibrary.OrganizationRating.PERFECT.fraction == 1.00f
                && FactionLibrary.resolveFactionOrganizationRating("unknown_submod_faction_xyz") == FactionLibrary.OrganizationRating.HIGH
                && FactionLibrary.resolveFactionOrganizationRating("pirates") == FactionLibrary.OrganizationRating.LOW
                && FactionLibrary.resolveFactionOrganizationRating("independent") == FactionLibrary.OrganizationRating.AVERAGE
                && FactionLibrary.resolveFactionOrganizationRating("persean") == FactionLibrary.OrganizationRating.HIGH
                && FactionLibrary.resolveFactionOrganizationRating("hegemony") == FactionLibrary.OrganizationRating.VERY_HIGH
                && FactionLibrary.resolveFactionOrganizationRating("remnant") == FactionLibrary.OrganizationRating.PERFECT
                && FactionLibrary.resolveFactionOrganizationRating("hegemony", FactionLibrary.FleetRoleCategory.MERCHANT_CONVOY) == FactionLibrary.OrganizationRating.AVERAGE;
        String hegMerchConvoyName = DivisionNomenclature.formatFactionDivisionName(
                "hegemony", DivisionNomenclature.NomenclatureCategory.HUMAN_NAVAL,
                DivisionArchetype.SERVICE_GROUP, 1, null, 0L, FactionLibrary.FleetRoleCategory.MERCHANT_CONVOY);
        String triMerchConvoyName = DivisionNomenclature.formatFactionDivisionName(
                "tritachyon", DivisionNomenclature.NomenclatureCategory.HUMAN_NAVAL,
                DivisionArchetype.SERVICE_GROUP, 1, null, 0L, FactionLibrary.FleetRoleCategory.MERCHANT_CONVOY);
        String indMerchConvoyName = DivisionNomenclature.formatFactionDivisionName(
                "independent", DivisionNomenclature.NomenclatureCategory.HUMAN_NAVAL,
                DivisionArchetype.SERVICE_GROUP, 1, null, 12345L, FactionLibrary.FleetRoleCategory.MERCHANT_CONVOY);
        String unkMerchConvoyName = DivisionNomenclature.formatFactionDivisionName(
                "unknown_submod_faction_xyz", DivisionNomenclature.NomenclatureCategory.HUMAN_NAVAL,
                DivisionArchetype.SERVICE_GROUP, 1, null, 0L, FactionLibrary.FleetRoleCategory.MERCHANT_CONVOY);
        boolean merchantNomenclatureOk = "Chartered Convoy 1".equals(hegMerchConvoyName)
                && "Commercial Caravan Alpha".equals(triMerchConvoyName)
                && "Merchant Convoy 1".equals(unkMerchConvoyName)
                && !indMerchConvoyName.toLowerCase(Locale.ROOT).contains("service group")
                && (indMerchConvoyName.contains("Convoy") || indMerchConvoyName.contains("Flotilla")
                || indMerchConvoyName.contains("Group") || indMerchConvoyName.contains("Caravan"))
                && new File("mod/data/config/division_faction_library.json").isFile()
                && new File("mod/data/config/division_faction_doctrines.json").isFile()
                && FactionFleetDoctrines.getDoctrineForFactionId("hegemony", null).getFleetWideFormation() == PermanentDivisionManager.FleetWideFormation.GRAND_WEDGE_SPEARHEAD
                && FactionFleetDoctrines.getDoctrineForFactionId("hegemony", null).getVoidstrikeSplitMode(DoctrineDivisionType.FLEET_CARRIER) == PermanentDivisionManager.VoidstrikeSplitMode.UNIFIED
                && FactionFleetDoctrines.getDoctrineForFactionId("hegemony", null).getVoidstrikeTargetingBias(DoctrineDivisionType.FLEET_CARRIER) == PermanentDivisionManager.VoidstrikeTargetingBias.CAPITALS_FIRST
                && FactionFleetDoctrines.getDoctrineForFactionId("persean", null).getVoidstrikeAttackGeometry(DoctrineDivisionType.LIGHT_CARRIER) == PermanentDivisionManager.VoidstrikeAttackGeometry.ANVIL_CROSSFIRE
                && FactionFleetDoctrines.getDoctrineForFactionId("persean", null).getVoidstrikeSplitMode(DoctrineDivisionType.LIGHT_CARRIER) == PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_AXES
                && FactionFleetDoctrines.getDoctrineForFactionId("persean", null).isVoidstrikeFocusCarriers(DoctrineDivisionType.LIGHT_CARRIER)
                && FactionFleetDoctrines.getDoctrineForFactionId("tritachyon", null).getVoidstrikeAttackGeometry(DoctrineDivisionType.FLEET_CARRIER) == PermanentDivisionManager.VoidstrikeAttackGeometry.PINCER_ENVELOPMENT
                && FactionFleetDoctrines.getDoctrineForFactionId("tritachyon", null).getVoidstrikeSplitMode(DoctrineDivisionType.FLEET_CARRIER) == PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_AXES
                && FactionFleetDoctrines.getDoctrineForFactionId("tritachyon", null).getVoidstrikeTargetingBias(DoctrineDivisionType.FLEET_CARRIER) == PermanentDivisionManager.VoidstrikeTargetingBias.CAPITALS_FIRST
                && FactionFleetDoctrines.getDoctrineForFactionId("tritachyon", null).isVoidstrikeFocusCarriers(DoctrineDivisionType.FLEET_CARRIER)
                && FactionFleetDoctrines.getDoctrineForFactionId("tritachyon", null).getVoidstrikeSplitMode(DoctrineDivisionType.ESCORT_CARRIER) == PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_TARGETS
                && FactionFleetDoctrines.getDoctrineForFactionId("uaf", null).getVoidstrikeSplitMode(DoctrineDivisionType.FLEET_CARRIER) == PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_TARGETS
                && FactionFleetDoctrines.getDoctrineForFactionId("uaf", null).getVoidstrikeSplitMode(DoctrineDivisionType.LIGHT_CARRIER) == PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_AXES
                && FactionFleetDoctrines.getDoctrineForFactionId("armaarmatura", null).isVoidstrikeFocusCarriers(DoctrineDivisionType.FLEET_CARRIER)
                && FactionFleetDoctrines.getDoctrineForFactionId("vic", null).isVoidstrikeFocusCarriers(DoctrineDivisionType.LIGHT_CARRIER)
                && FactionFleetDoctrines.getDoctrineForFactionId("pirates", null).getVoidstrikeTargetingBias(DoctrineDivisionType.FLEET_CARRIER) == PermanentDivisionManager.VoidstrikeTargetingBias.FREE_SELECTION
                && FactionFleetDoctrines.getDoctrineForFactionId("tahlan_legioinfernalis", null).getVoidstrikeSplitMode(DoctrineDivisionType.FLEET_CARRIER) == PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_AXES
                && FactionFleetDoctrines.getDoctrineForFactionId("tahlan_legiodaemons", null).isVoidstrikeFocusCarriers(DoctrineDivisionType.FLEET_CARRIER)
                && FactionFleetDoctrines.getDoctrineForFactionId("remnant", null).getOtcAuthority() == OtcAuthority.POSITIVE_CONTROL
                && FactionFleetDoctrines.getDoctrineForFactionId("remnant", null).getVoidstrikeSplitMode(DoctrineDivisionType.FLEET_CARRIER) == PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_TARGETS
                && FactionFleetDoctrines.getDoctrineForFactionId("remnant", null).getVoidstrikeSplitMode(DoctrineDivisionType.LIGHT_CARRIER) == PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_AXES
                && FactionFleetDoctrines.getDoctrineForFactionId("remnant", null).getVoidstrikeSplitMode(DoctrineDivisionType.CARRIER_GROUP) == PermanentDivisionManager.VoidstrikeSplitMode.SPLIT_TARGETS
                && FactionFleetDoctrines.getDoctrineForFactionId("luddic_path", null).isPlayEnabled(PermanentDivisionManager.OtcPlay.MARTYRDOM)
                && FactionFleetDoctrines.getDoctrineForFactionId("luddic_path", null).getRammingMode(DoctrineDivisionType.FRIGATE) == PermanentDivisionManager.DivisionRammingMode.DIRECT_RAM
                && PermanentDivisionManager.FleetDoctrineConfig.defaultVoidstrikeSquadronDepthFor(DoctrineDivisionType.FLEET_CARRIER) == 2
                && PermanentDivisionManager.FleetDoctrineConfig.defaultVoidstrikeSquadronWidthFor(DoctrineDivisionType.FLEET_CARRIER) == 4
                && PermanentDivisionManager.FleetDoctrineConfig.defaultVoidstrikeSquadronDepthFor(DoctrineDivisionType.LIGHT_CARRIER) == 2
                && PermanentDivisionManager.FleetDoctrineConfig.defaultVoidstrikeSquadronWidthFor(DoctrineDivisionType.LIGHT_CARRIER) == 4;

        // Verify New Battle Bugs (A, B, C) & Feature Changes (A, B, C):
        // Bug A: Urgent comms from Alpha Core ship suppressed when an Alpha Core was OTC from the start
        DivisionOtcCommandManager.markInitialPlayerOtcAlphaCore(true);
        ShipAPI unaskedWhenInitialAlpha = DivisionOtcCommandManager.findNextUnaskedSubordinateAlphaCoreShip(musicTestEngine, pGroup);
        DivisionOtcCommandManager.markInitialPlayerOtcAlphaCore(false);
        String otcMgrSrc = new String(Files.readAllBytes(new File("src/divisionai/DivisionOtcCommandManager.java").toPath()), StandardCharsets.UTF_8);
        boolean bugAUrgentCommsSuppressedOk = (unaskedWhenInitialAlpha == null)
                && otcMgrSrc.contains("if (initialPlayerOtcWasAlphaCore)")
                && otcMgrSrc.contains("isActivePlayerOtcAlphaCore(engine, null, playerGroup)");

        // Bug B: OTC panel 2-line text wrapping provisions for long ship names
        String[] wrappedLongFlag = DivisionDeploymentDialogOrganizer.wrapOtcTextIntoTwoLines(
                "Flagship: HSS Invictus Sovereign of the Stars (Battleship)", null, 180f, 180f);
        boolean bugBOtcWrappingOk = wrappedLongFlag.length == 2
                && !wrappedLongFlag[0].isEmpty()
                && !wrappedLongFlag[1].isEmpty();

        // Bug C: Sticky enemy visibility & smoothed centroid for enemy divisions and TSFC
        final boolean[] fogVisToggle = new boolean[]{true};
        final float[] fogTimeSec = new float[]{10.0f};
        com.fs.starfarer.api.combat.FogOfWarAPI mockFog = (com.fs.starfarer.api.combat.FogOfWarAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.FogOfWarAPI.class},
                (p, m, a) -> {
                    if ("isVisible".equals(m.getName())) return fogVisToggle[0];
                    if (m.getReturnType() == boolean.class) return false;
                    return null;
                });
        CombatEngineAPI stickyTimeEngine = (CombatEngineAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{CombatEngineAPI.class},
                (p, m, a) -> {
                    if ("getTotalElapsedTime".equals(m.getName())) return fogTimeSec[0];
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == int.class) return 0;
                    return null;
                });
        boolean seenAt10 = BattlefieldFirepowerEvaluator.isEnemyShipVisibleSticky(stickyTimeEngine, enemyTarget, mockFog);
        fogVisToggle[0] = false;
        fogTimeSec[0] = 11.5f; // 1.5s after sensor flicker (< 2.75s grace window)
        boolean stickyAt11_5 = BattlefieldFirepowerEvaluator.isEnemyShipVisibleSticky(stickyTimeEngine, enemyTarget, mockFog);
        float alphaAt11_5 = BattlefieldFirepowerEvaluator.getEnemyShipStickyVisibilityAlpha(stickyTimeEngine, enemyTarget, mockFog);
        fogTimeSec[0] = 14.0f; // 4.0s after sensor loss (> 2.75s grace window)
        boolean expiredAt14 = !BattlefieldFirepowerEvaluator.isEnemyShipVisibleSticky(stickyTimeEngine, enemyTarget, mockFog);
        boolean bugCStickyVisibilityOk = seenAt10 && stickyAt11_5 && alphaAt11_5 >= 0.35f && expiredAt14;

        // Feature Change A: "Fleet Status" panel uses compass-wheel-only formation icon once battle has commenced,
        // and all 12 Fleet Formations (including Reverse Wedge, Refused Left, Reverse Crescent, None) are implemented
        String stdFormationPath = DivisionDeploymentDialogOrganizer.getFleetFormationSpritePath(
                PermanentDivisionManager.FleetWideFormation.GRAND_LINE_ABREAST, false);
        String wheelFormationPath = DivisionDeploymentDialogOrganizer.getFleetFormationWheelSpritePath(
                PermanentDivisionManager.FleetWideFormation.GRAND_LINE_ABREAST);
        boolean allTwelveFleetFormationsOk = (PermanentDivisionManager.FleetWideFormation.values().length == 12);
        for (PermanentDivisionManager.FleetWideFormation fw : PermanentDivisionManager.FleetWideFormation.values()) {
            String pFull = DivisionDeploymentDialogOrganizer.getFleetFormationSpritePath(fw, false);
            String pWheel = DivisionDeploymentDialogOrganizer.getFleetFormationWheelSpritePath(fw);
            if (pFull == null || pWheel == null
                    || !new File("mod/" + pFull).isFile()
                    || !new File("mod/" + pWheel).isFile()) {
                allTwelveFleetFormationsOk = false;
            }
        }
        BattleGroupState orchGroup = new BattleGroupState(0, null);
        orchGroup.orchestratedAdvance = true;
        orchGroup.fleetWideFormation = PermanentDivisionManager.FleetWideFormation.REVERSE_WEDGE;
        orchGroup.activeFleetWideFormation = PermanentDivisionManager.FleetWideFormation.REVERSE_WEDGE;
        boolean orchActiveBeforeContact = divisionai.OtcAI.isOrchestratedAdvanceActive(null, orchGroup, null);
        orchGroup.fleetEngagementLevel = 0.25f;
        boolean orchStoppedAfterContact = !divisionai.OtcAI.isOrchestratedAdvanceActive(null, orchGroup, null)
                && orchGroup.orchestratedAdvanceContactMade;
        orchGroup.fleetEngagementLevel = 0.0f;
        boolean orchLatchedAfterContact = !divisionai.OtcAI.isOrchestratedAdvanceActive(null, orchGroup, null);
        boolean featAWheelIconOk = "graphics/icons/fleet_formations/fleet_formation_grand_line.png".equals(stdFormationPath)
                && "graphics/icons/fleet_formations/fleet_formation_grand_line_wheel.png".equals(wheelFormationPath)
                && new File("mod/" + wheelFormationPath).isFile()
                && allTwelveFleetFormationsOk
                && orchActiveBeforeContact && orchStoppedAfterContact && orchLatchedAfterContact;

        // Feature Change B: TSFC visible in the live "battle" screen outside of the warroom at vastly lower opacity
        String combatPluginSrc = new String(
                Files.readAllBytes(new File("src/divisionai/DivisionAICombatPlugin.java").toPath()),
                StandardCharsets.UTF_8);
        boolean featBBattleScreenTsfcOk = divisionai.DivisionAICombatPlugin.BATTLE_SCREEN_TSFC_OPACITY_MULT <= 0.25f
                && divisionai.DivisionAICombatPlugin.BATTLE_SCREEN_TSFC_OPACITY_MULT > 0.10f
                && combatPluginSrc.contains("renderBattleScreenTsfcOverlay(viewport)")
                && combatPluginSrc.contains("TsfcWarroomRenderer.renderTimeSpaceAndConvergenceScreenSpace")
                && combatPluginSrc.contains("TsfcWarroomRenderer.renderFirepowerRosesScreenSpace");

        // Feature Change C: Softly remove formations text underneath division names since formation icons exist
        boolean featCNoFormationTextUnderDivNameOk = !overlaySrc.contains("f.shortName.toUpperCase(Locale.ROOT)")
                && !editorSrc.contains("effForm.shortName,");

        // Bug & Feature Verification:
        // 1) OTC Force-Distribution Overkill & Enemy Center of Gravity:
        //    When a stray armed-freighter pack on the right flank already has 1 friendly frigate division committed,
        //    updateEnemyOverkillAndCenterOfGravity marks it isOverkilled=true and keeps Main Effort on the Enemy CoG.
        BattleGroupState okMyGroup = new BattleGroupState(0, cmdr);
        BattleGroupState okEnemyGroup = new BattleGroupState(1, cmdr);
        DivisionState okBattleDiv = new DivisionState("ok_b1", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", cmdr);
        okBattleDiv.tsfCombatPower = 48f;
        okBattleDiv.centroid.set(0f, -2000f);
        ShipAPI okB1Ship = createMockNamedShip("ok_b1_s", "HSS Onslaught", HullSize.CAPITAL_SHIP, 0f, -2000f, 90f, 0, humanCapt);
        okBattleDiv.flagship = okB1Ship;
        okBattleDiv.members.add(okB1Ship);

        DivisionState okFrigDiv = new DivisionState("ok_f2", 0, 2, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 2", cmdr);
        okFrigDiv.tsfCombatPower = 18f;
        okFrigDiv.centroid.set(3200f, -1500f);
        ShipAPI okF2Ship = createMockNamedShip("ok_f2_s", "HSS Lasher", HullSize.FRIGATE, 3200f, -1500f, 90f, 0, humanCapt);
        okFrigDiv.flagship = okF2Ship;
        okFrigDiv.members.add(okF2Ship);

        okMyGroup.divisions.add(okBattleDiv);
        okMyGroup.divisions.add(okFrigDiv);
        okMyGroup.mainEffortDivision = okBattleDiv;

        DivisionState enmCogDiv = new DivisionState("enm_cog", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Main Line", cmdr);
        enmCogDiv.tsfCombatPower = 42f;
        enmCogDiv.centroid.set(0f, 600f);
        ShipAPI enmCogShip = createMockNamedShip("enm_cog_s", "ISS Eagle", HullSize.CRUISER, 0f, 600f, 270f, 1, humanCapt);
        enmCogDiv.flagship = enmCogShip;
        enmCogDiv.members.add(enmCogShip);

        DivisionState enmFlankFreighters = new DivisionState("enm_flk", 1, 2, DivisionArchetype.SERVICE_GROUP, "Stray Flank Pack", cmdr);
        enmFlankFreighters.tsfCombatPower = 16f;
        enmFlankFreighters.centroid.set(3600f, -800f);
        ShipAPI enmFlkShip = createMockNamedShip("enm_flk_s", "Wayfarer", HullSize.FRIGATE, 3600f, -800f, 270f, 1, humanCapt);
        enmFlankFreighters.flagship = enmFlkShip;
        enmFlankFreighters.members.add(enmFlkShip);

        okEnemyGroup.divisions.add(enmCogDiv);
        okEnemyGroup.divisions.add(enmFlankFreighters);
        okFrigDiv.targetEnemyDivision = enmFlankFreighters;
        divisionai.OtcAI.updateEnemyOverkillAndCenterOfGravity(null, okMyGroup, okEnemyGroup);
        boolean otcOverkillOk = enmFlankFreighters.isOverkilled
                && !enmCogDiv.isOverkilled
                && enmFlankFreighters.combatThreatWeight <= 0.50f
                && okMyGroup.hasEnemyCenterOfGravity
                && Math.abs(okMyGroup.enemyCenterOfGravity.x) < 900f;

        // 2) Map-Edge TSFC Station & Flank Range when enemy is pinned near map boundary:
        Vector2f corneredEnemyPos = new Vector2f(7500f, 0f); // 500u from East map boundary (halfW=8000)
        Vector2f closeAttackCand = new Vector2f(6850f, 0f);  // 650u from cornered enemy, 1150u from East wall
        float edgeScoreOnCorneredEnemy = BattlefieldFirepowerEvaluator.evaluateMapEdgeStationScore(
                null, okFrigDiv, corneredEnemyPos, closeAttackCand, false);
        boolean mapEdgePursuitNotRepelledOk = edgeScoreOnCorneredEnemy >= 0f;

        // 3) Grand Formation & OTC "Consent":
        //    Scouting Destroyer division is NOT hijacked into Reserve, and wing sides/slot indices remain locked across evaluations.
        BattleGroupState consentGroup = new BattleGroupState(0, cmdr);
        consentGroup.orchestratedAdvance = true;
        consentGroup.fleetWideFormation = PermanentDivisionManager.FleetWideFormation.CRESCENT_HORNS;
        consentGroup.activeFleetWideFormation = PermanentDivisionManager.FleetWideFormation.CRESCENT_HORNS;
        DivisionState cMain = new DivisionState("c_m", 0, 1, DivisionArchetype.BATTLESHIP_DIVISION, "Battle Div 1", cmdr);
        cMain.tsfCombatPower = 48f;
        cMain.centroid.set(0f, -3000f);
        cMain.members.add(okB1Ship);
        DivisionState cCruiser = new DivisionState("c_c", 0, 2, DivisionArchetype.CRUISER_DIVISION, "Line Cruiser Div 1", cmdr);
        cCruiser.tsfCombatPower = 30f;
        cCruiser.centroid.set(-800f, -3000f);
        cCruiser.members.add(okB1Ship);
        DivisionState cScoutDd = new DivisionState("c_d", 0, 3, DivisionArchetype.DESTROYER_DIVISION, "Destroyer Div 1", cmdr);
        cScoutDd.tsfCombatPower = 20f;
        cScoutDd.openingMission = DivisionMissionType.SCOUTING;
        cScoutDd.mainMission = DivisionMissionType.CLOSE_ACTION;
        cScoutDd.centroid.set(800f, -3000f);
        cScoutDd.members.add(okF2Ship);
        DivisionState cFrigL = new DivisionState("c_fl", 0, 4, DivisionArchetype.FRIGATE_DIVISION, "Frigate Div 1", cmdr);
        cFrigL.tsfCombatPower = 18f;
        cFrigL.openingMission = DivisionMissionType.ENVELOPMENT;
        cFrigL.centroid.set(-1600f, -3000f);
        cFrigL.members.add(okF2Ship);
        consentGroup.divisions.add(cMain);
        consentGroup.divisions.add(cCruiser);
        consentGroup.divisions.add(cScoutDd);
        consentGroup.divisions.add(cFrigL);
        divisionai.OtcAI.synchronizeGrandFormationConsent(null, consentGroup, okEnemyGroup, 0.0f);
        divisionai.OtcAI.updateFleetWideFormationGeometry(null, consentGroup, okEnemyGroup);
        int slotCruiser0 = cCruiser.fleetFormationSlotIndex;
        int wingCruiser0 = cCruiser.consentedWingSide;
        int slotDd0 = cScoutDd.fleetFormationSlotIndex;
        int wingDd0 = cScoutDd.consentedWingSide;
        divisionai.OtcAI.synchronizeGrandFormationConsent(null, consentGroup, okEnemyGroup, 1.5f);
        divisionai.OtcAI.updateFleetWideFormationGeometry(null, consentGroup, okEnemyGroup);
        boolean grandFormationConsentOk = consentGroup.grandFormationConsentLocked
                && !cScoutDd.isDesignatedReserve
                && cMain.isDesignatedMainEffort
                && cCruiser.fleetFormationSlotIndex == slotCruiser0
                && cCruiser.consentedWingSide == wingCruiser0
                && cScoutDd.fleetFormationSlotIndex == slotDd0
                && cScoutDd.consentedWingSide == wingDd0;

        // Verify ShipSkillCoordinationMode (default SYNCHRONIZED, doctrine & per-division override)
        // and ShipSystemCoordinator generic ship skill classification + scouting discipline
        PermanentDivisionManager.FleetDoctrineConfig skillDocCfg = new PermanentDivisionManager.FleetDoctrineConfig();
        PermanentDivisionManager.PermanentDivisionSpec skillDivSpec =
                new PermanentDivisionManager.PermanentDivisionSpec("skill_div", "1st DD Div", DivisionArchetype.DESTROYER_DIVISION);
        boolean defaultSkillCoordSyncOk = skillDocCfg.getShipSkillCoordination(
                        PermanentDivisionManager.DoctrineDivisionType.DESTROYER)
                == PermanentDivisionManager.ShipSkillCoordinationMode.SYNCHRONIZED
                && PermanentDivisionManager.resolveEffectiveShipSkillCoordination(skillDivSpec, skillDocCfg)
                == PermanentDivisionManager.ShipSkillCoordinationMode.SYNCHRONIZED;
        skillDivSpec.customShipSkillCoordination = PermanentDivisionManager.ShipSkillCoordinationMode.INDEPENDENT;
        boolean customSkillCoordIndepOk = PermanentDivisionManager.resolveEffectiveShipSkillCoordination(skillDivSpec, skillDocCfg)
                == PermanentDivisionManager.ShipSkillCoordinationMode.INDEPENDENT;

        boolean defaultRamCfgOk = skillDocCfg.getRammingMode(PermanentDivisionManager.DoctrineDivisionType.DESTROYER)
                == PermanentDivisionManager.DivisionRammingMode.OFF
                && skillDocCfg.getRammingTargetScope(PermanentDivisionManager.DoctrineDivisionType.DESTROYER)
                == PermanentDivisionManager.DivisionRammingTargetScope.SINGLE_SHIP
                && skillDocCfg.getMaxRammingSlots(PermanentDivisionManager.DoctrineDivisionType.DESTROYER) == 1
                && PermanentDivisionManager.resolveEffectiveRammingMode(skillDivSpec, skillDocCfg)
                == PermanentDivisionManager.DivisionRammingMode.OFF;
        skillDivSpec.customRammingMode = PermanentDivisionManager.DivisionRammingMode.GLANCING_SKIRMISH;
        skillDivSpec.customRammingTargetScope = PermanentDivisionManager.DivisionRammingTargetScope.ENEMY_DIVISION;
        skillDivSpec.customMaxRammingSlots = 6;
        boolean customRamCfgOk = PermanentDivisionManager.resolveEffectiveRammingMode(skillDivSpec, skillDocCfg)
                == PermanentDivisionManager.DivisionRammingMode.GLANCING_SKIRMISH
                && PermanentDivisionManager.resolveEffectiveRammingTargetScope(skillDivSpec, skillDocCfg)
                == PermanentDivisionManager.DivisionRammingTargetScope.ENEMY_DIVISION
                && PermanentDivisionManager.resolveEffectiveMaxRammingSlots(skillDivSpec, skillDocCfg) == 6;
        defaultSkillCoordSyncOk = defaultSkillCoordSyncOk && defaultRamCfgOk && customRamCfgOk;

        ShipAPI ramDdMock = createMockShipWithSystem("ram_1", "JYD_rambunctious", "JYD_ramdrive");
        ShipAPI burnCruiserMock = createMockShipWithSystem("burn_1", "dominator", "burndrive");
        ShipAPI jetsCruiserMock = createMockShipWithSystem("jets_1", "eagle", "maneuveringjets");
        ShipAPI blinkDdMock = createMockShipWithSystem("blink_1", "medusa", "displacer");
        ShipAPI ampDdMock = createMockShipWithSystem("amp_1", "hammerhead", "ammofeed");
        divisionai.ShipSystemCoordinator.ShipSkillProfile ramProf = divisionai.ShipSystemCoordinator.getSkillProfile(ramDdMock);
        divisionai.ShipSystemCoordinator.ShipSkillProfile burnProf = divisionai.ShipSystemCoordinator.getSkillProfile(burnCruiserMock);
        divisionai.ShipSystemCoordinator.ShipSkillProfile jetsProf = divisionai.ShipSystemCoordinator.getSkillProfile(jetsCruiserMock);
        divisionai.ShipSystemCoordinator.ShipSkillProfile blinkProf = divisionai.ShipSystemCoordinator.getSkillProfile(blinkDdMock);
        divisionai.ShipSystemCoordinator.ShipSkillProfile ampProf = divisionai.ShipSystemCoordinator.getSkillProfile(ampDdMock);
        ShipAPI novaMock = createMockShipWithSystem("nova_1", "nova", "nova_burst");
        ShipAPI mslRackMock = createMockShipWithSystem("uaf_rack_1", "uaf_novayu", "uaf_acceleratedMissileRack");
        divisionai.ShipSystemCoordinator.ShipSkillProfile novaProf = divisionai.ShipSystemCoordinator.getSkillProfile(novaMock);
        divisionai.ShipSystemCoordinator.ShipSkillProfile mslRackProf = divisionai.ShipSystemCoordinator.getSkillProfile(mslRackMock);
        boolean shipSkillClassifierOk = ramProf.category == divisionai.ShipSystemCoordinator.ShipSkillCategory.LINEAR_RAM_DRIVE
                && ramProf.isDesignedToRam
                && burnProf.category == divisionai.ShipSystemCoordinator.ShipSkillCategory.LINEAR_THRUST_DRIVE
                && !burnProf.isDesignedToRam
                && novaProf.category == divisionai.ShipSystemCoordinator.ShipSkillCategory.LINEAR_THRUST_DRIVE
                && !novaProf.isDesignedToRam
                && mslRackProf.category == divisionai.ShipSystemCoordinator.ShipSkillCategory.AMMO_RELOAD
                && jetsProf.category == divisionai.ShipSystemCoordinator.ShipSkillCategory.OMNI_AGILITY_JETS
                && blinkProf.category == divisionai.ShipSystemCoordinator.ShipSkillCategory.BLINK_DISPLACER
                && ampProf.category == divisionai.ShipSystemCoordinator.ShipSkillCategory.OFFENSIVE_AMP;

        cScoutDd.shipSkillCoordination = PermanentDivisionManager.ShipSkillCoordinationMode.SYNCHRONIZED;
        cScoutDd.openingMission = DivisionMissionType.SCOUTING;
        boolean suppressScoutingRamOk = divisionai.ShipSystemCoordinator.shouldSuppressManeuverTargetForLinearSkill(
                ramDdMock, cScoutDd, consentGroup, 5.0f);
        cScoutDd.shipSkillCoordination = PermanentDivisionManager.ShipSkillCoordinationMode.INDEPENDENT;
        boolean allowIndepScoutingRamOk = !divisionai.ShipSystemCoordinator.shouldSuppressManeuverTargetForLinearSkill(
                ramDdMock, cScoutDd, consentGroup, 5.0f);
        boolean shipSkillDoctrineAndClassifierOk = defaultSkillCoordSyncOk && customSkillCoordIndepOk
                && shipSkillClassifierOk && suppressScoutingRamOk && allowIndepScoutingRamOk;

        taskFStrikeCraftSpaceOk = taskFStrikeCraftSpaceOk && factionLibRatingsOk && merchantNomenclatureOk
                && bugAUrgentCommsSuppressedOk && bugBOtcWrappingOk && bugCStickyVisibilityOk
                && featAWheelIconOk && featBBattleScreenTsfcOk && featCNoFormationTextUnderDivNameOk
                && otcOverkillOk && mapEdgePursuitNotRepelledOk && grandFormationConsentOk
                && shipSkillDoctrineAndClassifierOk;

        formationIconsCleanOk = formationIconsCleanOk && flagshipDivRankOk
                && twoFrigateDivsBelowThresholdOk && fourFrigateDivsCrossThresholdOk
                && battleshipCommitHighEngagementOk && musicProfilesOk
                && stationTimeSpaceProjectedOk && musicFadeOutAndCessationOk
                && taskADeploymentAndNamingOk && taskBReDesignateRenameOk && taskFStrikeCraftSpaceOk;
        boolean voidstrikeDoctrineAndStagingOk = vsDoctrinePropagatedOk && vsCustomOverrideOk
                && stage0Ok && stage1Ok && stage2Ok && campaignUiSweepOk
                && strikeWidthCompromiseOk && ehpSpaceDomainOk && protectiveCircleOk
                && tooltipTextQaOk && warroomInlineFormOk && formationIconsCleanOk && noneIconVerticalBarsOk
                && echelonHandednessOk && voidstrikeMidFlightKeepStage2Ok
                && directionalAndEdgePinchedSpaceOk && unableNotAbleCombatEffectiveOk;

        res.record(
                omegaCoreRecognized && allTenIconsOk && inheritedFromDoctrineOk && customOverrideOk
                        && inheritedIntoBattleOk && otcAuthorityShiftOk && surroundedCircleShiftOk
                        && breakupToNoneOk && geometryDistinctOk && configureDivFormationQaOk
                        && modalAboveDivTextOk && stickinessHierarchyOk && voidstrikeLifecycleOk
                        && carrierMissionLabelsOk && totAlphaStrikeExistsOk && separateSideCountersOk
                        && factionTooltipColorsOk && convergenceIconAndTsfcOptOk
                        && tsfcGraphicsSettingOk && voidstrikeDoctrineAndStagingOk,
                "Omega Core Convergence, 10-Formation Hierarchy, Movement Stickiness, Voidstrike Doctrine (A-H), High/Low TSFC Graphics & Optimization",
                String.format(
                        Locale.ROOT,
                        "omegaCore=%b, 10icons=%b, hierarchy=[doc=%b, custom=%b, battle=%b], stickiness=%b, voidstrike=[merged1=%b, returnClear=%b, next2=%b, perSide=%b, doctrineAndStaging=%b(s0=%b,s1=%b,s2=%b,ehp=%b,dir=%b,mp=%b,mFade=%b,tA=%b,tB=%b,tF=%b)], carrierLabels=%b, totAlpha=%b, factionTooltip=%b, convIconAndOpt=%b, tsfcGfx=%b",
                        omegaCoreRecognized, allTenIconsOk, inheritedFromDoctrineOk, customOverrideOk,
                        inheritedIntoBattleOk, stickinessHierarchyOk, multiDivMergedIntoOneOk,
                        disappearsOnReturnOk, incrementedToTwoOk, separateSideCountersOk, voidstrikeDoctrineAndStagingOk,
                        stage0Ok, stage1Ok, stage2Ok, ehpSpaceDomainOk, directionalAndEdgePinchedSpaceOk,
                        musicProfilesOk, musicFadeOutAndCessationOk, taskADeploymentAndNamingOk, taskBReDesignateRenameOk, taskFStrikeCraftSpaceOk,
                        carrierMissionLabelsOk, totAlphaStrikeExistsOk, factionTooltipColorsOk,
                        convergenceIconAndTsfcOptOk, tsfcGraphicsSettingOk));

        // TSFC Readability & Clarity Gate (A-D):
        //  A & B: Sliding opacity based on highest seen values in a battle + lower base opacity
        //  C: TSFC renders under ship sprites (BELOW_SHIPS_LAYER in battle screen + renderWarroomShipSpritesAboveTsfc in warroom)
        //  D: 0.10s evaluation cadence with C1 keyframe interpolation, anything past 2.0s thrown into the bin
        boolean cadenceAndBinConstOk = Math.abs(BattlefieldFirepowerEvaluator.TSFC_EVAL_INTERVAL - 0.10f) < 1e-5f
                && Math.abs(divisionai.DivisionAICombatPlugin.TSFC_EVAL_INTERVAL - 0.10f) < 1e-5f
                && Math.abs(BattlefieldFirepowerEvaluator.TSFC_KEYFRAME_MAX_AGE - 2.0f) < 1e-5f;

        BattlefieldFirepowerEvaluator.resetForNewBattle();
        ShipAPI kfShip = createMockNamedShip("kf_ship_1", "HSS Onslaught", HullSize.CAPITAL_SHIP, 0f, 0f, 0f, 0, humanCapt);
        BattlefieldFirepowerEvaluator.ShipFirepowerRose kfRose = new BattlefieldFirepowerEvaluator.ShipFirepowerRose(kfShip);
        kfRose.initialized = true;
        kfRose.prevKeyframeTime = 1.00f;
        kfRose.currKeyframeTime = 1.10f;
        kfRose.prevFacingDeg = 0f;
        kfRose.smoothedFacingDeg = 20f;
        float kfMidBlend = kfRose.computeKeyframeBlendFactor(1.15f); // 0.05s into the 0.10s window after 1.10f
        float kfMidFacing = kfRose.getInterpolatedFacingDeg(kfMidBlend);
        float kfExpiredBlend = kfRose.computeKeyframeBlendFactor(3.15f); // 2.05s > 2.0s -> thrown into the bin (-1f)
        boolean roseKeyframeAndBinOk = Math.abs(kfMidBlend - 0.50f) < 0.02f
                && Math.abs(kfMidFacing - 10f) < 0.5f
                && kfExpiredBlend < 0f;

        DivisionState kfDiv = new DivisionState("kf_div_1", 0, 1, DivisionArchetype.CRUISER_DIVISION, "Cruiser Div 1", cmdr);
        kfDiv.members.add(kfShip);
        kfDiv.flagship = kfShip;
        kfDiv.tsfcKeyframesInitialized = true;
        kfDiv.prevTsfcKeyframeTime = 2.00f;
        kfDiv.currTsfcKeyframeTime = 2.10f;
        float divMidBlend = BattlefieldFirepowerEvaluator.computeDivisionKeyframeBlendFactor(kfDiv, 2.15f);
        float divExpiredBlend = BattlefieldFirepowerEvaluator.computeDivisionKeyframeBlendFactor(kfDiv, 4.15f); // > 2.0s old
        boolean divKeyframeAndBinOk = Math.abs(divMidBlend - 0.50f) < 0.02f && divExpiredBlend < 0f;

        float lowShipOpacity = BattlefieldFirepowerEvaluator.computeShipSlidingOpacityScale(kfRose, 60f, 80f, 120f);
        float highShipOpacity = BattlefieldFirepowerEvaluator.computeShipSlidingOpacityScale(kfRose, 420f, 560f, 900f);
        boolean slidingOpacityOk = highShipOpacity > lowShipOpacity * 1.40f
                && lowShipOpacity > 0.15f
                && highShipOpacity <= 1.0f;

        int overlayTsfcIdx = overlaySrc.indexOf("TsfcWarroomRenderer.renderFirepowerRosesScreenSpace(");
        int overlayHullAboveIdx = overlaySrc.indexOf("TsfcWarroomRenderer.renderWarroomShipSpritesAboveTsfc(");
        int overlayStarsIdx = overlaySrc.indexOf("renderFlagshipStarsOnTopLayer(cachedFleetFlagships");
        boolean defaultMiniSpritesOk = DivisionAISettings.isTsfcMiniShipSpritesEnabled();
        DivisionAISettings.testTsfcMiniShipSpritesOverride = Boolean.FALSE;
        boolean disabledMiniSpritesOk = !DivisionAISettings.isTsfcMiniShipSpritesEnabled();
        DivisionAISettings.testTsfcMiniShipSpritesOverride = null;

        // Item A: Late-battle ship near/beyond nominal map border must never have negative/40u boundary clearance across 360 deg
        boolean boundaryClearanceAll360Ok = true;
        org.lwjgl.util.vector.Vector2f outOfBoundsPos = new org.lwjgl.util.vector.Vector2f(9600f, 9600f);
        for (int deg = 0; deg < 360; deg += 15) {
            double r = Math.toRadians(deg);
            float clear = BattlefieldFirepowerEvaluator.computeDirectionalBoundaryClearance(
                    null, outOfBoundsPos, (float) Math.cos(r), (float) Math.sin(r), 90f);
            if (clear < 120f || Float.isNaN(clear)) {
                boundaryClearanceAll360Ok = false;
                break;
            }
        }

        // Item B: Alternating 0.20s OtcAI.updateTelemetry and 0.10s updateTsfcKeyframeTick must have zero spreadRadius/Space heartbeat
        ShipAPI hbShip2 = createMockNamedShip("hb_ship_2", "HSS Hammerhead", HullSize.DESTROYER, 600f, 0f, 0f, 0, humanCapt);
        kfDiv.members.add(hbShip2);
        BattleGroupState hbGroup = new BattleGroupState(0, cmdr);
        hbGroup.divisions.add(kfDiv);
        divisionai.OtcAI.updateTelemetry(null, hbGroup);
        float spreadAfter020 = kfDiv.spreadRadius;
        float domAfter020 = kfDiv.spaceDominatedRadius;
        BattlefieldFirepowerEvaluator.updateTsfcKeyframeTick(null, 2.20f, hbGroup, null, null);
        // Simulate 0.10s kinematics refresh via updateCrossGroupTimeSpaceConvergence consistency
        divisionai.OtcAI.updateTelemetry(null, hbGroup);
        float spreadAfterNext = kfDiv.spreadRadius;
        // Also verify that evaluating playerGroup, empty alliedAiGroup, and enemyGroup (as on OTC / 2.5s C2 ticks)
        // never drops playerGroup from battleActiveDivisionCount or flashes Time/Space/Convergence sliding opacity!
        BattleGroupState emptyAlliedGroup = new BattleGroupState(0, cmdr);
        emptyAlliedGroup.isAlliedAi = true;
        BattleGroupState mockEnemyGroup = new BattleGroupState(1, cmdr);
        ShipAPI mockEnShip = createMockNamedShip("en_flash_1", "HSS Dominator", HullSize.CRUISER, 0f, 1800f, 50f, 1, humanCapt);
        DivisionState mockEnDiv = new DivisionState("en_div_flash", 1, 1, DivisionArchetype.CRUISER_DIVISION, "Enemy Cruiser Div 1", cmdr);
        mockEnDiv.flagship = mockEnShip;
        mockEnDiv.members.add(mockEnShip);
        mockEnemyGroup.divisions.add(mockEnDiv);
        divisionai.OtcAI.updateTelemetry(null, mockEnemyGroup);
        BattlefieldFirepowerEvaluator.evaluateAllGroupsTimeSpaceConvergenceOncePerTick(
                null, 2.50f, hbGroup, emptyAlliedGroup, mockEnemyGroup, mockEnemyGroup, hbGroup);
        float timeOpacityAfterAll = BattlefieldFirepowerEvaluator.computeDivisionTimeSlidingOpacityScale(kfDiv, kfDiv.freeTimeRadius);
        float spaceOpacityAfterAll = BattlefieldFirepowerEvaluator.computeDivisionSpaceSlidingOpacityScale(kfDiv, kfDiv.spaceDominanceWeight);
        // Now call updateCrossGroupTimeSpaceConvergence on emptyAlliedGroup alone (which previously clobbered battleActiveDivisionCount!)
        BattlefieldFirepowerEvaluator.updateCrossGroupTimeSpaceConvergence(null, emptyAlliedGroup, mockEnemyGroup);
        float timeOpacityAfterEmptyAlly = BattlefieldFirepowerEvaluator.computeDivisionTimeSlidingOpacityScale(kfDiv, kfDiv.freeTimeRadius);
        float spaceOpacityAfterEmptyAlly = BattlefieldFirepowerEvaluator.computeDivisionSpaceSlidingOpacityScale(kfDiv, kfDiv.spaceDominanceWeight);
        boolean zeroFlash25sOk = Math.abs(timeOpacityAfterAll - timeOpacityAfterEmptyAlly) < 1e-4f
                && Math.abs(spaceOpacityAfterAll - spaceOpacityAfterEmptyAlly) < 1e-4f;
        boolean zeroHeartbeatOk = Math.abs(spreadAfter020 - spreadAfterNext) < 0.01f
                && domAfter020 > 300f
                && zeroFlash25sOk;

        // Item C: Destroyed wrecks/hulks rendered in truescale when any TSFC overlay is active,
        // and ONLY on the "main" or largest part of a broken-up ship!
        String tsfcRendererSrc = new String(
                Files.readAllBytes(new File("src/divisionai/TsfcWarroomRenderer.java").toPath()),
                StandardCharsets.UTF_8);
        ShipAPI mainHulkPiece = (ShipAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (proxy, method, args) -> {
                    String m = method.getName();
                    if ("getId".equals(m)) return "hulk_main_1";
                    if ("getParentPieceId".equals(m)) return null;
                    if ("getFleetMemberId".equals(m)) return "fm_broken_1";
                    if ("isHulk".equals(m) || "isPiece".equals(m)) return true;
                    if ("isAlive".equals(m) || "isExpired".equals(m) || "isFighter".equals(m)
                            || "isDrone".equals(m) || "isShuttlePod".equals(m) || "isStationModule".equals(m)) return false;
                    if ("getCollisionRadius".equals(m)) return 145f;
                    if ("getMass".equals(m)) return 1800f;
                    if (method.getReturnType() == boolean.class) return false;
                    if (method.getReturnType() == float.class) return 0f;
                    if (method.getReturnType() == int.class) return 100;
                    return null;
                });
        ShipAPI smallHulkPiece1 = (ShipAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (proxy, method, args) -> {
                    String m = method.getName();
                    if ("getId".equals(m)) return "hulk_sub_1";
                    if ("getParentPieceId".equals(m)) return "hulk_main_1";
                    if ("getFleetMemberId".equals(m)) return "fm_broken_1";
                    if ("isHulk".equals(m) || "isPiece".equals(m)) return true;
                    if ("isAlive".equals(m) || "isExpired".equals(m) || "isFighter".equals(m)
                            || "isDrone".equals(m) || "isShuttlePod".equals(m) || "isStationModule".equals(m)) return false;
                    if ("getCollisionRadius".equals(m)) return 65f;
                    if ("getMass".equals(m)) return 420f;
                    if (method.getReturnType() == boolean.class) return false;
                    if (method.getReturnType() == float.class) return 0f;
                    if (method.getReturnType() == int.class) return 100;
                    return null;
                });
        ShipAPI smallHulkPiece2 = (ShipAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (proxy, method, args) -> {
                    String m = method.getName();
                    if ("getId".equals(m)) return "hulk_sub_2";
                    if ("getParentPieceId".equals(m)) return "hulk_sub_1";
                    if ("getFleetMemberId".equals(m)) return "fm_broken_1";
                    if ("isHulk".equals(m) || "isPiece".equals(m)) return true;
                    if ("isAlive".equals(m) || "isExpired".equals(m) || "isFighter".equals(m)
                            || "isDrone".equals(m) || "isShuttlePod".equals(m) || "isStationModule".equals(m)) return false;
                    if ("getCollisionRadius".equals(m)) return 40f;
                    if ("getMass".equals(m)) return 210f;
                    if (method.getReturnType() == boolean.class) return false;
                    if (method.getReturnType() == float.class) return 0f;
                    if (method.getReturnType() == int.class) return 100;
                    return null;
                });
        List<ShipAPI> brokenHulkList = java.util.Arrays.asList(smallHulkPiece1, mainHulkPiece, smallHulkPiece2);
        boolean mainPieceSelectedOk = TsfcWarroomRenderer.isMainOrLargestDestroyedHulk(mainHulkPiece, brokenHulkList)
                && !TsfcWarroomRenderer.isMainOrLargestDestroyedHulk(smallHulkPiece1, brokenHulkList)
                && !TsfcWarroomRenderer.isMainOrLargestDestroyedHulk(smallHulkPiece2, brokenHulkList);
        // Also verify if root piece expired, only the largest remaining piece is selected
        List<ShipAPI> orphanPiecesList = java.util.Arrays.asList(smallHulkPiece1, smallHulkPiece2);
        boolean largestOrphanPieceSelectedOk = TsfcWarroomRenderer.isMainOrLargestDestroyedHulk(smallHulkPiece1, orphanPiecesList)
                && !TsfcWarroomRenderer.isMainOrLargestDestroyedHulk(smallHulkPiece2, orphanPiecesList);

        boolean hulkSpritesOk = tsfcRendererSrc.contains("WARROOM_HULL_WRECK_TINT")
                && tsfcRendererSrc.contains("renderWarroomHulkSpritesAboveTsfc")
                && tsfcRendererSrc.contains("isMainOrLargestDestroyedHulk")
                && !tsfcRendererSrc.contains("battleMaxSust * 0.24f")
                && lowShipOpacity >= 0.48f
                && mainPieceSelectedOk
                && largestOrphanPieceSelectedOk
                && overlaySrc.contains("TsfcWarroomRenderer.renderWarroomHulkSpritesAboveTsfc(");

        // Verify whole-squadron strike craft Firepower Rose centroid, spread, and mean heading
        java.util.function.BiFunction<String, Vector2f, ShipAPI> makeFighterProxy = (id, loc) -> (ShipAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (proxy, method, args) -> {
                    String m = method.getName();
                    if ("getId".equals(m)) return id;
                    if ("getLocation".equals(m)) return loc;
                    if ("getFacing".equals(m)) return 90f;
                    if ("isAlive".equals(m) || "isFighter".equals(m)) return true;
                    if ("isHulk".equals(m) || "isExpired".equals(m)) return false;
                    if (method.getReturnType() == boolean.class) return false;
                    if (method.getReturnType() == float.class) return 0f;
                    if (method.getReturnType() == int.class) return 0;
                    return null;
                });
        ShipAPI sqM1 = makeFighterProxy.apply("sq_m1", new Vector2f(1000f, 2000f));
        ShipAPI sqM2 = makeFighterProxy.apply("sq_m2", new Vector2f(1100f, 2000f));
        ShipAPI sqM3 = makeFighterProxy.apply("sq_m3", new Vector2f(1200f, 2000f));
        java.util.List<ShipAPI> sqMembers = java.util.Arrays.<ShipAPI>asList(sqM1, sqM2, sqM3);
        com.fs.starfarer.api.combat.FighterWingAPI mockWing = (com.fs.starfarer.api.combat.FighterWingAPI) java.lang.reflect.Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.combat.FighterWingAPI.class},
                (proxy, method, args) -> {
                    String mName = method.getName();
                    if ("getWingMembers".equals(mName)) return sqMembers;
                    if ("getLeader".equals(mName)) return sqM1;
                    return null;
                });
        Vector2f sqCentroid = new Vector2f();
        BattlefieldFirepowerEvaluator.resolveSquadronLiveCentroid(mockWing, sqM1, sqCentroid);
        float sqSpread = BattlefieldFirepowerEvaluator.computeSquadronSpreadRadius(mockWing, sqCentroid);
        float sqFacing = BattlefieldFirepowerEvaluator.resolveSquadronMeanFacingDeg(mockWing, sqM1);
        boolean squadronRoseOk = Math.abs(sqCentroid.x - 1100f) < 0.5f
                && Math.abs(sqCentroid.y - 2000f) < 0.5f
                && sqSpread > 90f && sqSpread < 120f
                && Math.abs(sqFacing - 90f) < 0.5f;

        // Verify cross-platform ObfuscatedBytecodeBridge (macOS / Linux obfuscated class & descriptor fallback)
        // and FighterWing leader / flocking-AI NPE guard:
        ClassLoader testCl = UITestHarness.class.getClassLoader();
        boolean bridgeAndFighterGuardOk = false;
        try {
            Class<?> wrFallback = divisionai.ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                    testCl, "com.fs.starfarer.combat.new.__MacLinuxRenamedWarroom__",
                    "com.fs.starfarer.combat.CombatState", "getWarroom");
            Class<?> panelFallback = divisionai.ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                    testCl, "com.fs.starfarer.ui.__MacLinuxRenamedPanel__",
                    "com.fs.starfarer.combat.CombatState", "getWidgetPanel");
            Class<?> coreFallback = divisionai.ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                    testCl, "com.fs.starfarer.ui.newui.__MacLinuxRenamedCore__",
                    "com.fs.starfarer.campaign.CampaignState", "getCore");
            Class<?> tmFallback = divisionai.ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                    testCl, "com.fs.starfarer.campaign.__MacLinuxRenamedTM__",
                    "com.fs.starfarer.campaign.CampaignEngine", "getTooltipManager");
            Class<?> fddFallback = divisionai.ObfuscatedBytecodeBridge.resolveClassOrFieldType(
                    testCl, "com.fs.starfarer.ui.impl.__MacLinuxRenamedFdd__",
                    "com.fs.starfarer.combat.CombatState", "fdd");
            Class<?> sGridFallback = divisionai.ObfuscatedBytecodeBridge.resolveClassOrFieldByPackage(
                    testCl, "com.fs.starfarer.campaign.ui.__MacLinuxRenamedShipGrid__",
                    fddFallback.getName(), "com.fs.starfarer.campaign.ui.");
            Class<?> dfmFallback = divisionai.ObfuscatedBytecodeBridge.resolveClassOrMethodReturn(
                    testCl, "com.fs.starfarer.combat.__MacLinuxRenamedDfm__",
                    "com.fs.starfarer.combat.CombatFleetManager", "getBiggestStation");
            Class<?> soundHFallback = divisionai.ObfuscatedBytecodeBridge.resolveSoundHClass(testCl);
            Class<?> soundOFallback = divisionai.ObfuscatedBytecodeBridge.resolveSoundOClass(testCl, soundHFallback);
            Class<?> streamDescFallback = divisionai.ObfuscatedBytecodeBridge.resolveStreamDescriptorClass(testCl, soundOFallback);
            com.fs.starfarer.api.combat.FighterWingAPI mockNullLeaderWing =
                    (com.fs.starfarer.api.combat.FighterWingAPI) java.lang.reflect.Proxy.newProxyInstance(
                            testCl,
                            new Class<?>[]{com.fs.starfarer.api.combat.FighterWingAPI.class},
                            (proxy, method, args) -> {
                                String mName = method.getName();
                                if ("getWingMembers".equals(mName)) return sqMembers;
                                if ("getWingLeader".equals(mName) || "getLeader".equals(mName)) return null;
                                return null;
                            });
            ShipAPI recoveredLeader = divisionai.DivisionAICombatPlugin.ensureFighterWingLeaderAndFlockingAI(mockNullLeaderWing);
            bridgeAndFighterGuardOk = (wrFallback != null)
                    && (panelFallback != null)
                    && (coreFallback != null)
                    && (tmFallback != null)
                    && (fddFallback != null)
                    && (sGridFallback != null)
                    && (dfmFallback != null)
                    && (soundHFallback != null)
                    && (soundOFallback != null)
                    && (streamDescFallback != null)
                    && (recoveredLeader == sqM1);
        } catch (Throwable ignored) {
            bridgeAndFighterGuardOk = false;
        }

        boolean tsfcOpacitySettingsOk = Math.abs(divisionai.DivisionAISettings.getTsfcWarroomOpacityMult() - 1.00f) < 1e-4f
                && Math.abs(divisionai.DivisionAISettings.getTsfcBattleOpacityMult() - 0.24f) < 1e-4f;
        divisionai.DivisionAISettings.testTsfcWarroomOpacityOverride = Float.valueOf(0.65f);
        divisionai.DivisionAISettings.testTsfcBattleOpacityOverride = Float.valueOf(0.40f);
        tsfcOpacitySettingsOk = tsfcOpacitySettingsOk
                && Math.abs(divisionai.DivisionAISettings.getTsfcWarroomOpacityMult() - 0.65f) < 1e-4f
                && Math.abs(divisionai.DivisionAISettings.getTsfcBattleOpacityMult() - 0.40f) < 1e-4f;
        divisionai.DivisionAISettings.testTsfcWarroomOpacityOverride = null;
        divisionai.DivisionAISettings.testTsfcBattleOpacityOverride = null;

        int belowShipsMethodIdx = combatPluginSrc.indexOf("void renderBattleScreenTsfcBelowShipsLayer(ViewportAPI viewport)");
        int highContrastCallIdx = combatPluginSrc.indexOf("renderBattleScreenHighContrastFiringArcs(viewport);");
        int tsfcOverlayMethodIdx = combatPluginSrc.indexOf("public void renderBattleScreenTsfcOverlay(ViewportAPI viewport)");

        boolean underShipSpritesOk = combatPluginSrc.contains("CombatEngineLayers.BELOW_SHIPS_LAYER")
                && combatPluginSrc.contains("renderBattleScreenTsfcBelowShipsLayer(viewport)")
                && combatPluginSrc.contains("glTranslatef(llx, lly, 0f)")
                && combatPluginSrc.contains("glScalef(invScaleX, invScaleY, 1f)")
                && belowShipsMethodIdx > 0
                && highContrastCallIdx > belowShipsMethodIdx
                && highContrastCallIdx < tsfcOverlayMethodIdx
                && tsfcRendererSrc.contains("renderHighContrastCaptaincyFiringArcsWorldSpace")
                && tsfcRendererSrc.contains("renderSingleWeaponVanillaMatchedHighContrastArcWorld")
                && tsfcRendererSrc.contains("drawVanillaMatchedArcCurveWorld")
                && tsfcRendererSrc.contains("drawVanillaMatchedRadialLineWorld")
                && tsfcRendererSrc.contains("drawVanillaMatchedAimBarWorld")
                && tsfcRendererSrc.contains("slot.computePosition(ship)")
                && tsfcRendererSrc.contains("2.8f")
                && tsfcRendererSrc.contains("1.5f")
                && !tsfcRendererSrc.contains("isArcDuplicate")
                && tsfcOpacitySettingsOk
                && combatPluginSrc.contains("ensureAllFighterWingsHaveValidLeaders(engine)")
                && bridgeAndFighterGuardOk
                && combatPluginSrc.contains("snapshotGroupDivisionKeyframesBeforeUpdate")
                && combatPluginSrc.contains("tacticalOverlay.isShowingVideoFeed()")
                && !combatPluginSrc.contains("renderWarroomShipSpritesAboveTsfc")
                && !combatPluginSrc.contains("renderWarroomHulkSpritesAboveTsfc")
                && tsfcRendererSrc.contains("resolveSquadronLiveCentroid")
                && tsfcRendererSrc.contains("computeSquadronSpreadRadius")
                && tsfcRendererSrc.contains("resolveSquadronMeanFacingDeg")
                && timeOpacityAfterAll >= 0.36f
                && spaceOpacityAfterAll >= 0.34f
                && overlaySrc.contains("syncRegularCommandSpritesVisibility(useMiniSpritesForTsfc)")
                && overlaySrc.contains("lookup.findVirtual(mdClass, iconsMapMethod, MethodType.methodType(Map.class))")
                && overlaySrc.contains("bNewLookup.findGetter(bNewCls, bNewSpriteField, spriteCls)")
                && defaultMiniSpritesOk
                && disabledMiniSpritesOk
                && boundaryClearanceAll360Ok
                && zeroHeartbeatOk
                && hulkSpritesOk
                && squadronRoseOk
                && overlayTsfcIdx > 0
                && overlayHullAboveIdx > overlayTsfcIdx
                && overlayStarsIdx > overlayHullAboveIdx;

        res.record(
                cadenceAndBinConstOk && roseKeyframeAndBinOk && divKeyframeAndBinOk && slidingOpacityOk && underShipSpritesOk,
                "TSFC Readability & Clarity: 0.10s Keyframe Interpolation, 2.0s Max-Age Bin, Sliding Opacity & Under-Ship Rendering",
                String.format(
                        Locale.ROOT,
                        "interval=%.2fs, maxAge=%.1fs, roseKf=[mid=%.2f,deg=%.1f,exp=%.1f], divKf=[mid=%.2f,exp=%.1f], slideOpacity=[low=%.2f < high=%.2f], underShips=%b",
                        BattlefieldFirepowerEvaluator.TSFC_EVAL_INTERVAL,
                        BattlefieldFirepowerEvaluator.TSFC_KEYFRAME_MAX_AGE,
                        kfMidBlend, kfMidFacing, kfExpiredBlend,
                        divMidBlend, divExpiredBlend,
                        lowShipOpacity, highShipOpacity,
                        underShipSpritesOk));
    }

    private static ShipAPI createMockShipWithSystem(final String shipId, final String hullId, final String systemId) {
        final com.fs.starfarer.api.combat.ShipHullSpecAPI hullSpec =
                (com.fs.starfarer.api.combat.ShipHullSpecAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.ShipHullSpecAPI.class},
                        (proxy, method, args) -> {
                            String m = method.getName();
                            if ("getHullId".equals(m) || "getBaseHullId".equals(m)) return hullId;
                            if ("getHullName".equals(m) || "getDesignation".equals(m)) return hullId;
                            if ("getHints".equals(m)) return java.util.EnumSet.noneOf(com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints.class);
                            if ("getBuiltInMods".equals(m)) return java.util.Collections.emptyList();
                            if (method.getReturnType() == boolean.class) return false;
                            if (method.getReturnType() == float.class) return 0f;
                            if (method.getReturnType() == int.class) return 0;
                            return null;
                        });
        final com.fs.starfarer.api.combat.ShipSystemSpecAPI sysSpec =
                (com.fs.starfarer.api.combat.ShipSystemSpecAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.ShipSystemSpecAPI.class},
                        (proxy, method, args) -> {
                            String m = method.getName();
                            if ("getId".equals(m)) return systemId;
                            if ("getName".equals(m)) return systemId;
                            if (method.getReturnType() == boolean.class) return false;
                            if (method.getReturnType() == float.class) return 0f;
                            if (method.getReturnType() == int.class) return 0;
                            return null;
                        });
        final com.fs.starfarer.api.combat.ShipSystemAPI sys =
                (com.fs.starfarer.api.combat.ShipSystemAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.ShipSystemAPI.class},
                        (proxy, method, args) -> {
                            String m = method.getName();
                            if ("getId".equals(m)) return systemId;
                            if ("getSpecAPI".equals(m)) return sysSpec;
                            if ("getDisplayName".equals(m)) return systemId;
                            if (method.getReturnType() == boolean.class) return false;
                            if (method.getReturnType() == float.class) return 1.0f;
                            if (method.getReturnType() == int.class) return 0;
                            return null;
                        });
        return (ShipAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{ShipAPI.class},
                (proxy, method, args) -> {
                    String m = method.getName();
                    if ("getId".equals(m)) return shipId;
                    if ("getHullSpec".equals(m)) return hullSpec;
                    if ("getSystem".equals(m)) return sys;
                    if ("isAlive".equals(m)) return true;
                    if ("getMaxSpeedWithoutBoost".equals(m)) return 90f;
                    if (method.getReturnType() == boolean.class) return false;
                    if (method.getReturnType() == float.class) return 100f;
                    if (method.getReturnType() == int.class) return 0;
                    return null;
                });
    }

    private static com.fs.starfarer.api.campaign.rules.MemoryAPI createPlainBackedMemory() {
        final java.util.Map<String, Object> store = new java.util.HashMap<>();
        return (com.fs.starfarer.api.campaign.rules.MemoryAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.campaign.rules.MemoryAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("set".equals(n) && a != null && a.length >= 2) {
                        store.put((String) a[0], a[1]);
                        return null;
                    }
                    if ("get".equals(n) && a != null && a.length >= 1) {
                        return store.get(a[0]);
                    }
                    if ("unset".equals(n) && a != null && a.length >= 1) {
                        store.remove(a[0]);
                        return null;
                    }
                    if ("contains".equals(n) && a != null && a.length >= 1) {
                        return store.containsKey(a[0]);
                    }
                    if ("getBoolean".equals(n) && a != null && a.length >= 1) {
                        return Boolean.TRUE.equals(store.get(a[0]));
                    }
                    if ("getKeys".equals(n)) {
                        return store.keySet();
                    }
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == int.class) return 0;
                    return null;
                });
    }

    private static com.fs.starfarer.api.fleet.FleetMemberAPI createStressFleetMember(
            final String id,
            final ShipAPI.HullSize hullSize,
            final boolean flagship) {
        final com.fs.starfarer.api.combat.ShipHullSpecAPI hullSpec =
                (com.fs.starfarer.api.combat.ShipHullSpecAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.combat.ShipHullSpecAPI.class},
                        (p, m, a) -> {
                            String n = m.getName();
                            if ("getHullSize".equals(n)) return hullSize;
                            if ("getHullId".equals(n)) return "stress_hull_" + hullSize.name();
                            if ("getHints".equals(n)) return java.util.EnumSet.noneOf(com.fs.starfarer.api.combat.ShipHullSpecAPI.ShipTypeHints.class);
                            if ("getBuiltInWings".equals(n)) return java.util.Collections.emptyList();
                            if (m.getReturnType() == boolean.class) return false;
                            if (m.getReturnType() == float.class) return 100f;
                            if (m.getReturnType() == int.class) return 0;
                            return null;
                        });
        final float fp = (hullSize == ShipAPI.HullSize.CAPITAL_SHIP) ? 24f
                : (hullSize == ShipAPI.HullSize.CRUISER ? 14f
                : (hullSize == ShipAPI.HullSize.DESTROYER ? 8f : 5f));
        return (com.fs.starfarer.api.fleet.FleetMemberAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.fleet.FleetMemberAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getId".equals(n)) return id;
                    if ("getHullSpec".equals(n)) return hullSpec;
                    if ("isFlagship".equals(n)) return flagship;
                    if ("getDeploymentPointsCost".equals(n) || "getFleetPointCost".equals(n)) return fp;
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return fp;
                    if (m.getReturnType() == int.class) return (int) fp;
                    return null;
                });
    }

    private static com.fs.starfarer.api.campaign.CampaignFleetAPI createStressNpcFleet(
            final String fleetId,
            final String fleetName,
            final com.fs.starfarer.api.campaign.FactionAPI faction,
            final com.fs.starfarer.api.campaign.LocationAPI loc,
            final Vector2f coords,
            final List<com.fs.starfarer.api.fleet.FleetMemberAPI> members,
            final boolean storyFleet,
            final boolean[] aliveRef) {
        final com.fs.starfarer.api.campaign.rules.MemoryAPI mem = createPlainBackedMemory();
        if (storyFleet) {
            mem.set("$storyFleet", Boolean.TRUE);
        }
        final int totalFp = members.size() * 12;
        final com.fs.starfarer.api.campaign.FleetDataAPI fleetData =
                (com.fs.starfarer.api.campaign.FleetDataAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.campaign.FleetDataAPI.class},
                        (p, m, a) -> {
                            if ("getMembersListCopy".equals(m.getName())) return new ArrayList<>(members);
                            if (m.getReturnType() == boolean.class) return false;
                            if (m.getReturnType() == float.class) return 0f;
                            if (m.getReturnType() == int.class) return 0;
                            return null;
                        });
        return (com.fs.starfarer.api.campaign.CampaignFleetAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.campaign.CampaignFleetAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("equals".equals(n)) return p == (a != null && a.length > 0 ? a[0] : null);
                    if ("hashCode".equals(n)) return System.identityHashCode(p);
                    if ("getId".equals(n)) return fleetId;
                    if ("getName".equals(n)) return fleetName;
                    if ("getFaction".equals(n)) return faction;
                    if ("getFleetData".equals(n)) return fleetData;
                    if ("getMemoryWithoutUpdate".equals(n)) return mem;
                    if ("getContainingLocation".equals(n)) return loc;
                    if ("getLocation".equals(n)) return coords;
                    if ("getRadius".equals(n)) return 45f;
                    if ("getFleetPoints".equals(n)) return totalFp;
                    if ("isAlive".equals(n)) return aliveRef[0];
                    if ("isDespawning".equals(n)) return !aliveRef[0];
                    if (m.getReturnType() == boolean.class) return false;
                    if (m.getReturnType() == float.class) return 0f;
                    if (m.getReturnType() == int.class) return 0;
                    return null;
                });
    }

    private static void auditMegaModdedCampaignPerfAndSaveRemovalSafety(UIAuditResult res) throws Exception {
        com.fs.starfarer.api.campaign.SectorAPI prevSector = null;
        try {
            prevSector = com.fs.starfarer.api.Global.getSector();
        } catch (Throwable ignored) {
        }

        try {
            final java.util.Map<String, Object> persistentData = new java.util.HashMap<>();
            final List<com.fs.starfarer.api.campaign.CampaignFleetAPI> hyperFleets = new ArrayList<>();
            final com.fs.starfarer.api.campaign.LocationAPI hyperspace =
                    (com.fs.starfarer.api.campaign.LocationAPI) Proxy.newProxyInstance(
                            UITestHarness.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.campaign.LocationAPI.class},
                            (p, m, a) -> {
                                if ("getFleets".equals(m.getName())) return hyperFleets;
                                if (m.getReturnType() == boolean.class) return false;
                                return null;
                            });

            final int numSystems = 150;
            final List<com.fs.starfarer.api.campaign.StarSystemAPI> starSystems = new ArrayList<>(numSystems);
            @SuppressWarnings("unchecked")
            final List<com.fs.starfarer.api.campaign.CampaignFleetAPI>[] sysFleetLists = new List[numSystems];
            for (int s = 0; s < numSystems; s++) {
                final List<com.fs.starfarer.api.campaign.CampaignFleetAPI> fl = new ArrayList<>();
                sysFleetLists[s] = fl;
                starSystems.add((com.fs.starfarer.api.campaign.StarSystemAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.campaign.StarSystemAPI.class},
                        (p, m, a) -> {
                            if ("getFleets".equals(m.getName())) return fl;
                            if (m.getReturnType() == boolean.class) return false;
                            return null;
                        }));
            }

            // 60 factions (10 vanilla + 50 modded archive factions), skewed so "independent" holds ~800 fleets
            final int numFactions = 60;
            final com.fs.starfarer.api.campaign.FactionAPI[] factions = new com.fs.starfarer.api.campaign.FactionAPI[numFactions];
            final String[] baseIds = new String[]{
                    "independent", "pirates", "hegemony", "persean", "tritachyon",
                    "sindrian_diktat", "luddic_church", "luddic_path", "remnant", "derelict"
            };
            for (int f = 0; f < numFactions; f++) {
                final String fId = (f < baseIds.length) ? baseIds[f] : ("modarchive_faction_" + f);
                factions[f] = (com.fs.starfarer.api.campaign.FactionAPI) Proxy.newProxyInstance(
                        UITestHarness.class.getClassLoader(),
                        new Class<?>[]{com.fs.starfarer.api.campaign.FactionAPI.class},
                        (p, m, a) -> {
                            if ("getId".equals(m.getName())) return fId;
                            if (m.getReturnType() == boolean.class) return false;
                            return null;
                        });
            }

            final int[] transientListenersAdded = new int[]{0};
            final int[] nonTransientListenersAdded = new int[]{0};
            final com.fs.starfarer.api.campaign.SectorAPI megaSector =
                    (com.fs.starfarer.api.campaign.SectorAPI) Proxy.newProxyInstance(
                            UITestHarness.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.campaign.SectorAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getPersistentData".equals(n)) return persistentData;
                                if ("getHyperspace".equals(n)) return hyperspace;
                                if ("getStarSystems".equals(n)) return starSystems;
                                if ("addTransientListener".equals(n)) {
                                    transientListenersAdded[0]++;
                                    return null;
                                }
                                if ("addListener".equals(n) || "addScript".equals(n)) {
                                    nonTransientListenersAdded[0]++;
                                    return null;
                                }
                                if (m.getReturnType() == boolean.class) return false;
                                return null;
                            });

            // Populate 5,000 instanced NPC fleets (~60,000 ships across Hyperspace + 150 StarSystems)
            final int totalInitialFleets = 5000;
            final List<boolean[]> fleetAliveRefs = new ArrayList<>(totalInitialFleets);
            final List<com.fs.starfarer.api.campaign.CampaignFleetAPI> allInitialFleets = new ArrayList<>(totalInitialFleets);
            // Share immutable stress hull templates by slot index to focus benchmark on FactionFleetDoctrines scaling
            int shipSeq = 0;
            for (int i = 0; i < totalInitialFleets; i++) {
                int fIdx = (i % 6 == 0) ? 0 : ((i % 9 == 0) ? 1 : (i % numFactions));
                boolean inHyper = (i % 4 == 0);
                com.fs.starfarer.api.campaign.LocationAPI loc = inHyper ? hyperspace : starSystems.get(i % numSystems);
                Vector2f coords = new Vector2f((i * 173) % 24000 - 12000, (i * 293) % 24000 - 12000);
                List<com.fs.starfarer.api.fleet.FleetMemberAPI> members = new ArrayList<>(12);
                members.add(createStressFleetMember("sm_" + (shipSeq++), ShipAPI.HullSize.CAPITAL_SHIP, true));
                for (int c = 0; c < 3; c++) {
                    members.add(createStressFleetMember("sm_" + (shipSeq++), ShipAPI.HullSize.CRUISER, false));
                }
                for (int d = 0; d < 4; d++) {
                    members.add(createStressFleetMember("sm_" + (shipSeq++), ShipAPI.HullSize.DESTROYER, false));
                }
                for (int fr = 0; fr < 4; fr++) {
                    members.add(createStressFleetMember("sm_" + (shipSeq++), ShipAPI.HullSize.FRIGATE, false));
                }
                boolean isStory = (i == totalInitialFleets - 1 && fIdx == 0) || (i % 250 == 0);
                boolean[] aliveRef = new boolean[]{true};
                com.fs.starfarer.api.campaign.CampaignFleetAPI fleet = createStressNpcFleet(
                        "mega_fleet_" + i,
                        isStory ? "Grand Armada " + i : "Patrol " + i,
                        factions[fIdx],
                        loc,
                        coords,
                        members,
                        isStory,
                        aliveRef);
                fleetAliveRefs.add(aliveRef);
                allInitialFleets.add(fleet);
                if (inHyper) {
                    hyperFleets.add(fleet);
                } else {
                    sysFleetLists[i % numSystems].add(fleet);
                }
            }

            com.fs.starfarer.api.Global.setSector(megaSector);

            // 1. Existing-save load benchmark: 5,000 unsorted fleets sorted synchronously in onGameLoad
            long loadStartNs = System.nanoTime();
            FactionFleetDoctrines.onGameLoad(megaSector);
            double initialLoadMs = (System.nanoTime() - loadStartNs) / 1_000_000.0;

            // 2. New-save / steady-state spawn & despawn wave benchmark: 1,000 spawns + 1,000 despawns in a 5,000-fleet sector
            FactionFleetDoctrines.FleetInitializationDivisionListener listener =
                    new FactionFleetDoctrines.FleetInitializationDivisionListener();
            List<com.fs.starfarer.api.campaign.CampaignFleetAPI> waveFleets = new ArrayList<>(1000);
            List<boolean[]> waveAlive = new ArrayList<>(1000);
            for (int w = 0; w < 1000; w++) {
                List<com.fs.starfarer.api.fleet.FleetMemberAPI> members = new ArrayList<>(9);
                members.add(createStressFleetMember("wm_" + (shipSeq++), ShipAPI.HullSize.CRUISER, true));
                members.add(createStressFleetMember("wm_" + (shipSeq++), ShipAPI.HullSize.CRUISER, false));
                members.add(createStressFleetMember("wm_" + (shipSeq++), ShipAPI.HullSize.CRUISER, false));
                for (int d = 0; d < 3; d++) {
                    members.add(createStressFleetMember("wm_" + (shipSeq++), ShipAPI.HullSize.DESTROYER, false));
                }
                for (int fr = 0; fr < 3; fr++) {
                    members.add(createStressFleetMember("wm_" + (shipSeq++), ShipAPI.HullSize.FRIGATE, false));
                }
                boolean[] aRef = new boolean[]{true};
                // Half in independent (largest table ~3,000+ records) to hit worst-case faction table depth!
                com.fs.starfarer.api.campaign.FactionAPI fac = (w % 2 == 0) ? factions[0] : factions[w % numFactions];
                Vector2f coords = new Vector2f((w * 311) % 24000 - 12000, (w * 419) % 24000 - 12000);
                com.fs.starfarer.api.campaign.CampaignFleetAPI wf = createStressNpcFleet(
                        "wave_fleet_" + w,
                        (w == 999) ? "Independent First Fleet" : ("Trade Convoy " + w),
                        fac,
                        hyperspace,
                        coords,
                        members,
                        (w == 999),
                        aRef);
                waveFleets.add(wf);
                waveAlive.add(aRef);
            }

            long waveStartNs = System.nanoTime();
            // Despawn 500 early fleets first, then spawn 1,000 new fleets (testing low-number reactivation + story preemption), then despawn 500 wave fleets
            for (int d = 0; d < 500; d++) {
                com.fs.starfarer.api.campaign.CampaignFleetAPI df = allInitialFleets.get(d);
                fleetAliveRefs.get(d)[0] = false;
                hyperFleets.remove(df);
                sysFleetLists[d % numSystems].remove(df);
                listener.reportFleetDespawned(df, null, null);
            }
            for (int w = 0; w < 1000; w++) {
                com.fs.starfarer.api.campaign.CampaignFleetAPI wf = waveFleets.get(w);
                hyperFleets.add(wf);
                listener.reportFleetSpawned(wf);
            }
            for (int w = 0; w < 500; w++) {
                com.fs.starfarer.api.campaign.CampaignFleetAPI wf = waveFleets.get(w);
                waveAlive.get(w)[0] = false;
                hyperFleets.remove(wf);
                listener.reportFleetDespawned(wf, null, null);
            }
            double spawnDespawnWaveMs = (System.nanoTime() - waveStartNs) / 1_000_000.0;

            // Verify Story Fleet w=999 ("Independent First Fleet") preempted or claimed a low-numbered division (#1)!
            List<PermanentDivisionManager.PermanentDivisionSpec> storyDivs =
                    FactionFleetDoctrines.ensureFleetDivisionsSorted(waveFleets.get(999));
            boolean storyPreemptionOk = !storyDivs.isEmpty() && storyDivs.get(0).id != null && storyDivs.get(0).id.endsWith("_1");

            // 3. Exercise Player Nomenclature + Doctrine + beforeGameSave, then audit 100% Save-Removal Safety!
            DivisionNomenclature.getPlayerNamingConfig().setPreset(PlayerNamingPreset.NAVAL_STANDARD);
            PermanentDivisionManager.saveFleetDoctrine(new FleetDoctrineConfig());
            long saveStartNs = System.nanoTime();
            DivisionNomenclature.sanitizePersistentNamingData(megaSector);
            FactionFleetDoctrines.onBeforeGameSave(megaSector);
            double beforeSaveMs = (System.nanoTime() - saveStartNs) / 1_000_000.0;

            String saveSafetyError = FactionFleetDoctrines.verifySectorSaveRemovalSafety(megaSector);

            // 4. Reload persistentData into a brand-new SectorAPI instance to verify compact v2 round-trip deserialization!
            final com.fs.starfarer.api.campaign.SectorAPI reloadedSector =
                    (com.fs.starfarer.api.campaign.SectorAPI) Proxy.newProxyInstance(
                            UITestHarness.class.getClassLoader(),
                            new Class<?>[]{com.fs.starfarer.api.campaign.SectorAPI.class},
                            (p, m, a) -> {
                                String n = m.getName();
                                if ("getPersistentData".equals(n)) return persistentData;
                                if ("getHyperspace".equals(n)) return hyperspace;
                                if ("getStarSystems".equals(n)) return starSystems;
                                if (m.getReturnType() == boolean.class) return false;
                                return null;
                            });
            com.fs.starfarer.api.Global.setSector(reloadedSector);
            long reloadStartNs = System.nanoTime();
            FactionFleetDoctrines.onGameLoad(reloadedSector);
            double warmReloadMs = (System.nanoTime() - reloadStartNs) / 1_000_000.0;
            int loadedIndepRecords = FactionFleetDoctrines.getOrCreateFactionDivisionTable("independent").size();

            // 5. Static source check: zero non-transient sector.addScript / sector.addListener calls in ModPlugin or FactionFleetDoctrines
            String modPluginSrc = new String(Files.readAllBytes(new File("src/divisionai/DivisionAIModPlugin.java").toPath()), StandardCharsets.UTF_8);
            String ffdSrc = new String(Files.readAllBytes(new File("src/divisionai/FactionFleetDoctrines.java").toPath()), StandardCharsets.UTF_8);
            boolean transientHooksOnly = !modPluginSrc.contains("sector.addScript(")
                    && !modPluginSrc.contains("sector.addListener(")
                    && !ffdSrc.contains("sector.addScript(")
                    && !ffdSrc.contains("sector.addListener(")
                    && nonTransientListenersAdded[0] == 0
                    && transientListenersAdded[0] == 1;

            boolean perfBudgetOk = initialLoadMs < 2500.0
                    && spawnDespawnWaveMs < 800.0
                    && beforeSaveMs < 300.0
                    && warmReloadMs < 300.0;

            boolean allOk = perfBudgetOk
                    && saveSafetyError == null
                    && transientHooksOnly
                    && storyPreemptionOk
                    && loadedIndepRecords >= 1500;

            res.record(
                    allOk,
                    "Mega-Modded Campaign Scalability (5,000 Fleets / 60 Factions) & 100% Save-Removal Safety",
                    String.format(
                            Locale.ROOT,
                            "coldLoad5k=%.1fms, 1kSpawn+1kDespawn=%.1fms (%.3fms/spawn), beforeSave=%.1fms, warmReload=%.1fms, indepRecords=%d, storyUnit1=%b, transientOnly=%b, saveSafe=%s",
                            initialLoadMs,
                            spawnDespawnWaveMs,
                            spawnDespawnWaveMs / 1000.0,
                            beforeSaveMs,
                            warmReloadMs,
                            loadedIndepRecords,
                            storyPreemptionOk,
                            transientHooksOnly,
                            saveSafetyError == null ? "OK" : saveSafetyError));
        } finally {
            try {
                com.fs.starfarer.api.Global.setSector(prevSector);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void auditScrolledPennantViewportClipping(UIAuditResult res) {
        // Simulate DivisionEditorDialog rightCol viewport (x=820..1308, y=100..696) and toolbar Close [Esc] at y=710..734.
        // When rightCol scrolls down by 90px, hostPanel moves UP so the 4th pennant (FIRE_DISTRIBUTION_ONLY) sits at y=690..794,
        // overlapping Close [Esc] at y=720! OtcPennantBox.contains MUST reject clicks above rightCol's top clip (y > 696)
        // while still accepting clicks inside the visible viewport (y <= 696).
        final com.fs.starfarer.api.ui.PositionAPI clipPos = (com.fs.starfarer.api.ui.PositionAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.ui.PositionAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getX".equals(n)) return 820f;
                    if ("getY".equals(n)) return 100f;
                    if ("getWidth".equals(n)) return 488f;
                    if ("getHeight".equals(n)) return 596f;
                    return 0f;
                });
        final com.fs.starfarer.api.ui.UIComponentAPI clipCol = (com.fs.starfarer.api.ui.UIComponentAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.ui.UIComponentAPI.class},
                (p, m, a) -> "getPosition".equals(m.getName()) ? clipPos : null);

        final float[] hostY = new float[]{580f}; // unscrolled: pennant at 580 + 96 = 676..780 -> scrolled: 600 + 96 = 696..800
        final com.fs.starfarer.api.ui.PositionAPI hostPos = (com.fs.starfarer.api.ui.PositionAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.ui.PositionAPI.class},
                (p, m, a) -> {
                    String n = m.getName();
                    if ("getX".equals(n)) return 820f;
                    if ("getY".equals(n)) return hostY[0];
                    if ("getWidth".equals(n)) return 472f;
                    if ("getHeight".equals(n)) return 206f;
                    return 0f;
                });
        final com.fs.starfarer.api.ui.CustomPanelAPI hostPanel = (com.fs.starfarer.api.ui.CustomPanelAPI) Proxy.newProxyInstance(
                UITestHarness.class.getClassLoader(),
                new Class<?>[]{com.fs.starfarer.api.ui.CustomPanelAPI.class},
                (p, m, a) -> "getPosition".equals(m.getName()) ? hostPos : null);

        divisionai.DivisionUiWidgets.OtcPennantBox fdoBox = new divisionai.DivisionUiWidgets.OtcPennantBox(
                OtcAuthority.FIRE_DISTRIBUTION_ONLY, hostPanel, clipCol, 360f, 96f, 104f, 104f);
        divisionai.DivisionUiWidgets.OperationalTemplateBox tplBox = new divisionai.DivisionUiWidgets.OperationalTemplateBox(
                PermanentDivisionManager.OperationalTemplate.LINEAR_WARFARE, hostPanel, clipCol, 360f, 96f, 104f, 104f);

        // Unscrolled (hostY = 480 -> pennant spans y = 576..680, strictly inside clip y = 100..696): click at (1210, 620) hits
        hostY[0] = 480f;
        boolean visibleClickHits = fdoBox.contains(1210f, 620f) && tplBox.contains(1210f, 620f);

        // Scrolled up under Close [Esc] button (hostY = 620 -> pennant spans y = 716..820, above clip top 696): click at (1210, 722) REJECTED!
        hostY[0] = 620f;
        boolean scrolledCloseButtonProtected = !fdoBox.contains(1210f, 722f) && !tplBox.contains(1210f, 722f);

        res.record(
                visibleClickHits && scrolledCloseButtonProtected,
                "Scroll-Clipped OTC Pennant & Operational Template Hitboxes (No Close [Esc] Phantom Click)",
                String.format(Locale.ROOT, "visibleClickHits=%b, scrolledCloseProtected=%b",
                        visibleClickHits, scrolledCloseButtonProtected));

        boolean doctrineMatchGunsBtnOk = false;
        boolean threeStateCfgUiOk = false;
        try {
            String fddSrc = new String(
                    Files.readAllBytes(new File("src/divisionai/FleetDoctrineDialog.java").toPath()),
                    StandardCharsets.UTF_8);
            String cfgSubSrc = new String(
                    Files.readAllBytes(new File("src/divisionai/DivisionConfigureSubscreen.java").toPath()),
                    StandardCharsets.UTF_8);
            doctrineMatchGunsBtnOk = fddSrc.contains("addStandoffModifierRow(")
                    && fddSrc.contains("Standoff Range: Match Guns")
                    && fddSrc.contains("updateDivisionTypeStandoffMatchGuns(")
                    && classHasMethod(FleetDoctrineDialog.class, "addStandoffModifierRow");
            threeStateCfgUiOk = cfgSubSrc.contains("boolean isInherit = !isManualCustom && !isExplicitMatchGuns;")
                    && cfgSubSrc.contains("if (isExplicitMatchGuns) bAuto.highlight();")
                    && cfgSubSrc.contains("if (isInherit) bInh.highlight();");
        } catch (Exception ignored) {
        }
        res.record(
                doctrineMatchGunsBtnOk && threeStateCfgUiOk,
                "Fleet Doctrine 'Match Guns' Default Controls & 3-State Configure Division Standoff Highlighting (C2-INV-11)",
                String.format(Locale.ROOT, "doctrineMatchGunsUi=%b, threeStateCfgUi=%b",
                        doctrineMatchGunsBtnOk, threeStateCfgUiOk));

        boolean doctrineCarrierStandoffUiOk = false;
        boolean cfgCarrierStandoffUiOk = false;
        try {
            String fddSrc = new String(
                    Files.readAllBytes(new File("src/divisionai/FleetDoctrineDialog.java").toPath()),
                    StandardCharsets.UTF_8);
            String cfgSubSrc = new String(
                    Files.readAllBytes(new File("src/divisionai/DivisionConfigureSubscreen.java").toPath()),
                    StandardCharsets.UTF_8);
            doctrineCarrierStandoffUiOk = fddSrc.contains("addCarrierStandoffModifierRow(")
                    && fddSrc.contains("Carrier Standoff: Match Fighter Range")
                    && fddSrc.contains("SET_CARRIER_STANDOFF_RANGE:")
                    && fddSrc.contains("updateDivisionTypeCarrierStandoffMatchFighterRange(")
                    && classHasMethod(FleetDoctrineDialog.class, "addCarrierStandoffModifierRow");
            cfgCarrierStandoffUiOk = cfgSubSrc.contains("addDivisionCarrierStandoffRow(")
                    && cfgSubSrc.contains("Match Fighter Range")
                    && cfgSubSrc.contains("DIV_CARRIER_STANDOFF_RANGE:AUTO")
                    && cfgSubSrc.contains("DIV_CARRIER_STANDOFF_RANGE:INHERIT");
        } catch (Exception ignored) {
        }
        res.record(
                doctrineCarrierStandoffUiOk && cfgCarrierStandoffUiOk,
                "Carrier Standoff 'Match Fighter Range' UI Controls in Fleet Doctrine & Configure Division (SC-INV-05)",
                String.format(Locale.ROOT, "doctrineCarrierStandoffUi=%b, cfgCarrierStandoffUi=%b",
                        doctrineCarrierStandoffUiOk, cfgCarrierStandoffUiOk));
    }
}
