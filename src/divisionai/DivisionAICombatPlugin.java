package divisionai;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.combat.BaseCombatLayeredRenderingPlugin;
import com.fs.starfarer.api.combat.BaseEveryFrameCombatPlugin;
import com.fs.starfarer.api.combat.CombatEngineLayers;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.CombatFleetManagerAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ViewportAPI;
import com.fs.starfarer.api.input.InputEventAPI;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.CommanderProfile;
import divisionai.DivisionModel.DivisionArchetype;
import divisionai.DivisionModel.DivisionState;
import org.apache.log4j.Logger;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;

/**
 * Runtime combat loop for Division AI:
 *  1. Never forcibly assigns player-controlled ships to divisions on the battle layer (only inherits
 *     the player's campaign Permanent Divisions).
 *  2. If the player fleet has 0 active divisions in battle, neither the Player OTC
 *     nor any Player Division Commander initializes — player ships default 100% to vanilla combat AI.
 *  3. If an Allied AI fleet (ship.isAlly()) joins a player fleet that has no divisions, the Allied AI
 *     fleet's own OTC and Division Commanders still initialize and function as normal.
 *  4. Reorganizes the Deployment Window into rows following the player's list of non-empty divisions.
 */
public class DivisionAICombatPlugin extends BaseEveryFrameCombatPlugin {

    private static final Logger LOG = Global.getLogger(DivisionAICombatPlugin.class);
    private static final String ENGINE_CUSTOM_DATA_KEY = "divisionai_active_plugin";
    private static final Object HUD_STATUS_KEY_DIV = new Object();
    private static final Object HUD_STATUS_KEY_OTC = new Object();

    private static final float DIVISION_EVAL_INTERVAL = 0.50f;
    private static final float OTC_EVAL_INTERVAL = 1.50f;
    public static final float TSFC_EVAL_INTERVAL = BattlefieldFirepowerEvaluator.TSFC_EVAL_INTERVAL; // 0.10s keyframe cadence

    private CombatEngineAPI engine;
    private BattleGroupState playerGroup;
    private BattleGroupState alliedAiGroup;
    private BattleGroupState enemyGroup;

    public BattleGroupState getPlayerGroup() {
        return playerGroup;
    }
    private DivisionTacticalMapOverlay tacticalOverlay;
    private DivisionDeploymentDialogOrganizer deploymentOrganizer;
    private DynamicBattleMusicController musicController;
    private final List<DivisionState> passiveContactGroups = new ArrayList<>();
    private final List<DivisionState> passiveEnemyContactGroups = new ArrayList<>();
    private BattleGroupState side0OpposingView;
    private BattleGroupState side1OpposingView;

    private float divisionTimer = 0f;
    private float otcTimer = 0f;
    private float tsfcTimer = 0f;
    private boolean initializedBattle = false;
    private int lastConvStateSyncShipsCount = -1;
    private boolean loggedPlayerOtcInit = false;
    private boolean loggedAlliedAiOtcInit = false;
    private boolean loggedEnemyOtcInit = false;
    private boolean preRenderHookAttached = false;
    private CombatEngineAPI preRenderHookEngine = null;
    private boolean renderedBelowShipsLayerThisFrame = false;
    private boolean loggedBattleSummary = false;
    private boolean confirmedRealCombat = false;
    private int c2PerfTickCount = 0;
    private long c2PerfTotalSumNs = 0L;
    private long c2PerfMaxMs = 0L;
    private long c2PerfMaxStageFrameMs = 0L;
    private long c2PerfSyncSumNs = 0L;
    private long c2PerfTelSumNs = 0L;
    private long c2PerfViewSumNs = 0L;
    private long c2PerfOtcSumNs = 0L;
    private long c2PerfDivSumNs = 0L;
    private long c2PerfVoidSumNs = 0L;
    // 4-frame staggered C2 pipeline state (active in live combat to split ~10ms C2 ticks into <=3.5ms sub-frames)
    private int c2StaggerStage = 0;
    private float c2StaggerCycleNow = -1f;
    private boolean c2StaggerRunOtc = false;
    private List<ShipAPI> c2StaggerPlayerHulls = Collections.emptyList();
    private List<ShipAPI> c2StaggerEnemyHulls = Collections.emptyList();
    private long c2StageSyncNs = 0L;
    private long c2StageTelNs = 0L;
    private long c2StageViewNs = 0L;
    private long c2StageOtcNs = 0L;
    private long c2StageDivNs = 0L;
    private long c2StageMaxFrameNs = 0L;
    private long frame60HzCount = 0L;
    private long frame60HzSumNs = 0L;
    private long frame60HzMaxNs = 0L;
    private float wingLeaderGuardTimer = 0f;
    private int lastWingLeaderGuardShipCount = -1;
    private int lastCaptainSyncHullCount = -1;
    private int lastInterceptWaveHullFingerprint = 0;
    private float captainSyncReverifyTimer = 0f;
    private final java.util.Set<String> loggedObfuscatedHookFailures = new java.util.HashSet<>();
    // Live DP snapshot [pSurv, pLost, pRet, eSurv, eLost, eRet] preserved across Starsector's post-combat teardown
    private final float[] cachedSummaryDp = new float[6];
    private final java.util.Map<String, Float> seenShipDpById = new java.util.HashMap<>();
    private final java.util.Map<String, Integer> seenShipSideById = new java.util.HashMap<>();
    // 0 = surviving, 1 = destroyed/disabled, 2 = retreated
    private final java.util.Map<String, Integer> seenShipStateById = new java.util.HashMap<>();
    private final BattleFlightRecorder flightRecorder = new BattleFlightRecorder();
    private static DivisionAICombatPlugin pendingSummaryInstance = null;

    /**
     * Flushes any unlogged BATTLE SUMMARY from a real combat encounter that exited early via Starsector's
     * campaign "Claim Victory" / "Pursue" / "Clean Disengage" transition before {@code engine.isCombatOver()}
     * ticked inside {@code advance()}.
     */
    public static void flushPendingBattleSummaryIfNeeded() {
        DivisionAICombatPlugin inst = pendingSummaryInstance;
        if (inst == null) return;
        pendingSummaryInstance = null;
        if (!inst.initializedBattle || inst.loggedBattleSummary || inst.engine == null) return;
        if (BattlefieldFirepowerEvaluator.isSimulationEngine(inst.engine)) return;
        try {
            com.fs.starfarer.api.combat.CombatUIAPI ui = inst.engine.getCombatUI();
            if (ui != null && ui.getClass().getName().contains("TitleScreenState")) return;
            if (!inst.confirmedRealCombat && Global.getSettings() != null) return;
            float elapsed = inst.engine.getTotalElapsedTime(false);
            boolean hasAnyDivs = (inst.playerGroup != null && !inst.playerGroup.divisions.isEmpty())
                    || (inst.enemyGroup != null && !inst.enemyGroup.divisions.isEmpty());
            if (elapsed >= 1.0f && hasAnyDivs) {
                inst.loggedBattleSummary = true;
                String outcome = logBattleSummaryWithCache(
                        inst.engine, inst.playerGroup, inst.enemyGroup, inst.cachedSummaryDp, inst.buildSpecAndPerfSummarySuffix());
                inst.flightRecorder.flushOnBattleEnd(
                        inst.engine, inst.playerGroup, inst.enemyGroup, inst.cachedSummaryDp,
                        outcome != null ? outcome : "DISENGAGE_OR_DRAW", elapsed, true);
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void init(CombatEngineAPI engine) {
        if (pendingSummaryInstance != null && pendingSummaryInstance.engine != engine) {
            flushPendingBattleSummaryIfNeeded();
        }
        this.engine = engine;
        this.flightRecorder.reset();
        BattleFlightRecorder.setActiveRecorder(this.flightRecorder);
        java.util.Arrays.fill(this.cachedSummaryDp, 0f);
        this.seenShipDpById.clear();
        this.seenShipSideById.clear();
        this.seenShipStateById.clear();
        this.initializedBattle = false;
        this.confirmedRealCombat = false;
        this.c2PerfTickCount = 0;
        this.c2PerfTotalSumNs = 0L;
        this.c2PerfMaxMs = 0L;
        this.c2PerfMaxStageFrameMs = 0L;
        this.c2PerfSyncSumNs = 0L;
        this.c2PerfTelSumNs = 0L;
        this.c2PerfViewSumNs = 0L;
        this.c2PerfOtcSumNs = 0L;
        this.c2PerfDivSumNs = 0L;
        this.c2PerfVoidSumNs = 0L;
        this.c2StaggerStage = 0;
        this.c2StaggerCycleNow = -1f;
        this.c2StaggerRunOtc = false;
        this.c2StaggerPlayerHulls = Collections.emptyList();
        this.c2StaggerEnemyHulls = Collections.emptyList();
        this.c2StageMaxFrameNs = 0L;
        this.frame60HzCount = 0L;
        this.frame60HzSumNs = 0L;
        this.frame60HzMaxNs = 0L;
        this.wingLeaderGuardTimer = 0f;
        this.lastWingLeaderGuardShipCount = -1;
        this.lastCaptainSyncHullCount = -1;
        this.lastInterceptWaveHullFingerprint = 0;
        this.captainSyncReverifyTimer = 0f;
        KNOWN_VALID_WING_LEADERS.clear();
        this.lastConvStateSyncShipsCount = -1;
        this.loggedPlayerOtcInit = false;
        this.loggedAlliedAiOtcInit = false;
        this.loggedEnemyOtcInit = false;
        this.divisionTimer = 0f;
        this.otcTimer = 0f;
        this.tsfcTimer = 0f;
        this.loggedBattleSummary = false;
        this.loggedObfuscatedHookFailures.clear();
        this.passiveContactGroups.clear();
        this.passiveEnemyContactGroups.clear();
        this.side0OpposingView = null;
        this.side1OpposingView = null;
        this.tacticalOverlay = new DivisionTacticalMapOverlay(engine);
        this.deploymentOrganizer = new DivisionDeploymentDialogOrganizer();
        this.musicController = new DynamicBattleMusicController();
        BattlefieldFirepowerEvaluator.resetForNewBattle();
        DivisionOtcCommandManager.resetForNewBattle();
        VoidstrikeCoordinator.resetForNewBattle();
        DivisionDeploymentPlanner.resetForNewBattle();
        ShipCaptainAI.resetForNewBattle();
        ShipSystemCoordinator.resetForNewBattle();
        DivisionAutoFormer.setActiveCombatEngine(engine);
        if (engine != null && engine.getCustomData() != null) {
            engine.getCustomData().put(ENGINE_CUSTOM_DATA_KEY, this);
        }
        this.preRenderHookAttached = false;
        this.renderedBelowShipsLayerThisFrame = false;
        // Defer ensurePreRenderDeploymentHook() to advance()/renderInWorldCoords() because Refit Simulator
        // sets AppDriver session "run combat simulator" immediately AFTER new CombatEngine(...) invokes init().
    }

    /**
     * Vanilla's deployment dialog spawns ships inside CombatState's widget-panel advance, which runs AFTER every
     * EveryFrameCombatPlugin.advance on that frame and BEFORE the frame renders. A lowest-layer
     * CombatLayeredRenderingPlugin renders before any ship sprite, so placing new waves here puts them in their
     * doctrinal formation on the exact frame they first appear (no vanilla spawn grid is ever drawn).
     */
    private void ensurePreRenderDeploymentHook() {
        if (engine == null || !BattlefieldFirepowerEvaluator.isRealCombatEngine(engine)) return;
        if (preRenderHookAttached && preRenderHookEngine == engine) return;
        final DivisionAICombatPlugin owner = this;
        final CombatEngineAPI hookEngine = engine;
        try {
            engine.addLayeredRenderingPlugin(new BaseCombatLayeredRenderingPlugin(CombatEngineLayers.BELOW_PLANETS) {
                @Override
                public EnumSet<CombatEngineLayers> getActiveLayers() {
                    return EnumSet.of(
                            CombatEngineLayers.BELOW_PLANETS,
                            CombatEngineLayers.BELOW_SHIPS_LAYER);
                }

                @Override
                public float getRenderRadius() {
                    return 1.0e7f;
                }

                @Override
                public boolean isExpired() {
                    return owner.engine != hookEngine;
                }

                @Override
                public void render(CombatEngineLayers layer, com.fs.starfarer.api.combat.ViewportAPI viewport) {
                    if (layer == CombatEngineLayers.BELOW_PLANETS) {
                        owner.interceptBeforeRender();
                    } else if (layer == CombatEngineLayers.BELOW_SHIPS_LAYER) {
                        owner.renderedBelowShipsLayerThisFrame = true;
                        owner.renderBattleScreenTsfcBelowShipsLayer(viewport);
                    }
                }
            });
            preRenderHookAttached = true;
            preRenderHookEngine = engine;
        } catch (Throwable ignored) {
        }
    }

    /** Runs the deployment-wave interception from render hooks (before ships are drawn). */
    void interceptBeforeRender() {
        try {
            if (engine == null || !initializedBattle || engine.isCombatOver()) return;
            if (!BattlefieldFirepowerEvaluator.isRealCombatEngine(engine)) return;
            interceptNewlyDeployedWaves(engine.getTotalElapsedTime(false));
        } catch (Throwable t) {
            LOG.warn("[DivisionAI] Pre-render deployment interception failed: " + t);
        }
    }

    @Override
    public void renderInWorldCoords(ViewportAPI viewport) {
        if (!BattlefieldFirepowerEvaluator.isRealCombatEngine(engine)) return;
        ensurePreRenderDeploymentHook();
        // Fallback in case BELOW_SHIPS_LAYER has not yet been flushed by executeAdds() on the very first frame
        if (!renderedBelowShipsLayerThisFrame) {
            interceptBeforeRender();
            renderBattleScreenTsfcBelowShipsLayer(viewport);
        }
        renderedBelowShipsLayerThisFrame = false;
    }

    @Override
    public void processInputPreCoreControls(float amount, List<InputEventAPI> events) {
        if (!BattlefieldFirepowerEvaluator.isCommandViewWindowActive(engine)) return;
        TsfcWarroomRenderer.processInputEvents(engine, events);
    }

    public static final float BATTLE_SCREEN_TSFC_OPACITY_MULT = 0.24f;

    @Override
    public void renderInUICoords(ViewportAPI viewport) {
        // Battle screen TSFC now renders underneath ship sprites on CombatEngineLayers.BELOW_SHIPS_LAYER.
        // Only fall back to UI-layer rendering if the layered rendering hook could not be attached.
        if (!preRenderHookAttached) {
            renderBattleScreenTsfcOverlay(viewport);
        }
    }

    /**
     * Renders the Battle Screen TSFC overlays and high-contrast weapon firing arcs on
     * {@link CombatEngineLayers#BELOW_SHIPS_LAYER} so that Time, Space, Firepower, Convergence, and
     * high-contrast firing arc geometries render underneath ship sprites, shields, strike craft, and
     * missiles/munitions when the player is captaining a ship or using the camera feed ("F" key) on a
     * friendly ship, without rendering Warroom truescale ship/hulk icons on the battle graphics layer.
     */
    void renderBattleScreenTsfcBelowShipsLayer(ViewportAPI viewport) {
        if (engine == null || !initializedBattle || engine.isCombatOver() || viewport == null) {
            return;
        }
        if (!TsfcWarroomRenderer.isC2OverlayVisible()
                && !TsfcWarroomRenderer.isTimeOverlayVisible()
                && !TsfcWarroomRenderer.isSpaceOverlayVisible()
                && !TsfcWarroomRenderer.isOverlayVisible()
                && !TsfcWarroomRenderer.isConvergenceOverlayVisible()) {
            return;
        }
        float screenW = Global.getSettings() != null ? Global.getSettings().getScreenWidth() : 1920f;
        float screenH = Global.getSettings() != null ? Global.getSettings().getScreenHeight() : 1080f;
        float visW = viewport.getVisibleWidth();
        float visH = viewport.getVisibleHeight();
        float llx = viewport.getLLX();
        float lly = viewport.getLLY();
        float invScaleX;
        float invScaleY;
        if (visW > 1f && visH > 1f && screenW > 1f && screenH > 1f) {
            invScaleX = visW / screenW;
            invScaleY = visH / screenH;
        } else {
            float offsetX = viewport.convertWorldXtoScreenX(0f);
            float scale = (viewport.convertWorldXtoScreenX(1000f) - offsetX) / 1000f;
            if (scale <= 1e-5f) {
                return;
            }
            invScaleX = 1f / scale;
            invScaleY = 1f / scale;
            llx = -offsetX * invScaleX;
            lly = -viewport.convertWorldYtoScreenY(0f) * invScaleY;
        }
        // CombatState.render sets GL_PROJECTION to glOrtho(llx, llx + visW, lly, lly + visH, -4000, 4000)
        // and GL_MODELVIEW to Identity before calling CombatEngine.render(false).
        // TsfcWarroomRenderer emits screen-space vertices sx = (wx - llx) * (screenW / visW) and
        // sy = (wy - lly) * (screenH / visH), so translating by (llx, lly) and scaling by (visW / screenW, visH / screenH)
        // on GL_MODELVIEW reconstructs exact world coordinates (wx, wy) 1:1 with ship sprites at every zoom and camera position.
        org.lwjgl.opengl.GL11.glMatrixMode(org.lwjgl.opengl.GL11.GL_MODELVIEW);
        org.lwjgl.opengl.GL11.glPushMatrix();
        org.lwjgl.opengl.GL11.glLoadIdentity();
        org.lwjgl.opengl.GL11.glTranslatef(llx, lly, 0f);
        org.lwjgl.opengl.GL11.glScalef(invScaleX, invScaleY, 1f);
        try {
            renderBattleScreenTsfcOverlay(viewport);
        } finally {
            org.lwjgl.opengl.GL11.glMatrixMode(org.lwjgl.opengl.GL11.GL_MODELVIEW);
            org.lwjgl.opengl.GL11.glPopMatrix();
        }
        // Render high-contrast firing arcs in world coordinates on BELOW_SHIPS_LAYER immediately above TSFC petals
        // and underneath ships, strike craft, and missiles/munitions.
        renderBattleScreenHighContrastFiringArcs(viewport);
    }

    public void renderBattleScreenTsfcOverlay(ViewportAPI viewport) {
        if (engine == null || !initializedBattle || engine.isCombatOver() || viewport == null) {
            return;
        }
        if (!BattlefieldFirepowerEvaluator.isRealCombatEngine(engine)) {
            return;
        }
        if (!TsfcWarroomRenderer.isC2OverlayVisible()
                && !TsfcWarroomRenderer.isTimeOverlayVisible()
                && !TsfcWarroomRenderer.isSpaceOverlayVisible()
                && !TsfcWarroomRenderer.isOverlayVisible()
                && !TsfcWarroomRenderer.isConvergenceOverlayVisible()) {
            return;
        }
        com.fs.starfarer.api.combat.CombatUIAPI ui = engine.getCombatUI();
        if (ui != null && ui.isShowingDeploymentDialog()) {
            return;
        }
        // When the player is using the camera feed ("F" key) on a friendly ship inside the Command UI
        // (warroom.isShowingVideoFeed() == true), ui.isShowingCommandUI() remains true and getCommandUIOpacity() is 1.0f,
        // even though the tactical map is hidden and the live battle graphics layer is displayed.
        boolean showingCameraFeed = (tacticalOverlay != null && tacticalOverlay.isShowingVideoFeed());
        float cmdMapOpacity = (ui != null && ui.isShowingCommandUI() && !showingCameraFeed)
                ? ui.getCommandUIOpacity()
                : 0f;
        if (cmdMapOpacity >= 0.95f) {
            return;
        }
        float configuredBattleMult = DivisionAISettings.getTsfcBattleOpacityMult();
        float battleFade = configuredBattleMult * Math.max(0f, 1f - cmdMapOpacity);
        if (battleFade <= 0.01f) {
            return;
        }
        float screenW = Global.getSettings() != null ? Global.getSettings().getScreenWidth() : 1920f;
        float screenH = Global.getSettings() != null ? Global.getSettings().getScreenHeight() : 1080f;
        float visW = viewport.getVisibleWidth();
        float visH = viewport.getVisibleHeight();
        float scale;
        float offsetX;
        float offsetY;
        if (visW > 1f && visH > 1f && screenW > 1f && screenH > 1f) {
            scale = screenW / visW;
            offsetX = -viewport.getLLX() * scale;
            offsetY = -viewport.getLLY() * (screenH / visH);
        } else {
            offsetX = viewport.convertWorldXtoScreenX(0f);
            offsetY = viewport.convertWorldYtoScreenY(0f);
            scale = (viewport.convertWorldXtoScreenX(1000f) - offsetX) / 1000f;
        }
        if (scale <= 1e-5f) {
            return;
        }
        float tscBattleFade = Math.min(1.15f, battleFade * 3.20f);
        // Render C2 and TSFC overlays (C2, Time, Space, Convergence, Firepower) on the battle graphics layer;
        // never render Warroom truescale ship or hulk icons on the battle graphics layer.
        TsfcWarroomRenderer.renderC2OverlayScreenSpace(
                engine, scale, offsetX, offsetY, tscBattleFade, playerGroup, alliedAiGroup, false);
        TsfcWarroomRenderer.renderTimeSpaceAndConvergenceScreenSpace(
                engine, scale, offsetX, offsetY, tscBattleFade, playerGroup, alliedAiGroup, enemyGroup);
        TsfcWarroomRenderer.renderFirepowerRosesScreenSpace(
                engine, scale, offsetX, offsetY, battleFade, playerGroup, alliedAiGroup, enemyGroup);
    }

    void renderBattleScreenHighContrastFiringArcs(ViewportAPI viewport) {
        if (engine == null || !initializedBattle || engine.isCombatOver() || viewport == null) {
            return;
        }
        if (!BattlefieldFirepowerEvaluator.isRealCombatEngine(engine)) {
            return;
        }
        if (!TsfcWarroomRenderer.isAnyTsfcOverlayVisible()) {
            return;
        }
        com.fs.starfarer.api.combat.CombatUIAPI ui = engine.getCombatUI();
        if (ui != null && ui.isShowingDeploymentDialog()) {
            return;
        }
        boolean showingCameraFeed = (tacticalOverlay != null && tacticalOverlay.isShowingVideoFeed());
        float cmdMapOpacity = (ui != null && ui.isShowingCommandUI() && !showingCameraFeed)
                ? ui.getCommandUIOpacity()
                : 0f;
        if (cmdMapOpacity >= 0.95f) {
            return;
        }
        float configuredBattleMult = DivisionAISettings.getTsfcBattleOpacityMult();
        if (configuredBattleMult <= 0.01f) {
            return;
        }
        ShipAPI focusShip = (showingCameraFeed && tacticalOverlay != null)
                ? tacticalOverlay.resolveVideoFeedShip()
                : engine.getPlayerShip();
        if (focusShip == null) {
            return;
        }
        if (!showingCameraFeed && tacticalOverlay != null && !tacticalOverlay.areWeaponArcsOn()) {
            return;
        }
        float animProgress = (!showingCameraFeed && tacticalOverlay != null)
                ? tacticalOverlay.getArcRendererAnimProgress()
                : 1.0f;
        if (animProgress <= 0.005f) {
            return;
        }
        float arcAlpha = Math.min(1.0f, Math.max(0.65f, configuredBattleMult * 3.5f)) * Math.max(0f, 1f - cmdMapOpacity);
        com.fs.starfarer.api.combat.WeaponGroupAPI activeGroup = (!showingCameraFeed && tacticalOverlay != null)
                ? tacticalOverlay.getArcRendererActiveWeaponGroup(focusShip)
                : focusShip.getSelectedGroupAPI();
        TsfcWarroomRenderer.renderHighContrastCaptaincyFiringArcsWorldSpace(
                engine, viewport, focusShip, activeGroup, arcAlpha, animProgress);
    }

    @Override
    public void advance(float amount, List<InputEventAPI> events) {
        DivisionAISettings.advanceLunaSettingsReinitButton();
        if (engine == null) {
            engine = Global.getCombatEngine();
            if (engine == null) return;
        }
        // Placeholder bypass: Refit Simulator battles keep 100% default vanilla UI (Opponents/Allies tabs & Warroom)
        // and never instantiate divisions.
        if (BattlefieldFirepowerEvaluator.isSimulationEngine(engine)) {
            return;
        }
        // Never run combat C2 or UI overlays on the Main Menu background battle (TitleScreenState)
        if (!BattlefieldFirepowerEvaluator.isRealCombatEngine(engine)) {
            DynamicBattleMusicController.ensureCleanedUpOutsideCombat();
            return;
        }
        confirmedRealCombat = true;
        if (BattlefieldFirepowerEvaluator.isCommandViewWindowActive(engine)) {
            TsfcWarroomRenderer.processInputEvents(engine, events);
        }
        if (tacticalOverlay == null) {
            tacticalOverlay = new DivisionTacticalMapOverlay(engine);
        } else {
            tacticalOverlay.setEngine(engine);
        }
        tacticalOverlay.ensureAttachedToWarroomUI();
        ensurePreRenderDeploymentHook();

        if (!initializedBattle) {
            initializeBattleGroups();
        playerGroup.deploymentOrders = EncounterOrders.start(engine);
        }

        if (deploymentOrganizer == null) {
            deploymentOrganizer = new DivisionDeploymentDialogOrganizer();
        }
        if (PermanentDivisionManager.resolveActiveMissionScenario() != null) {
            PermanentDivisionManager.ensureMissionDeploymentPointCap(engine);
        }
        // Organize the Deployment Window even while the combat engine is paused during deployment
        deploymentOrganizer.setBattleContext(playerGroup, enemyGroup, musicController);
        deploymentOrganizer.advance(engine);
        DivisionDeploymentPlanner.ensureAttached(engine);

        int combatHullFingerprint = computeLiveCombatHullFingerprint(engine);
        if (initializedBattle) {
            tacticalOverlay.setBattleGroups(playerGroup, alliedAiGroup, enemyGroup);
            if (combatHullFingerprint != lastConvStateSyncShipsCount) {
                lastConvStateSyncShipsCount = combatHullFingerprint;
                DivisionOtcCommandManager.updateConvergenceCommandStates(engine, playerGroup);
                DivisionOtcCommandManager.updateConvergenceCommandStates(engine, alliedAiGroup);
                DivisionOtcCommandManager.updateConvergenceCommandStates(engine, enemyGroup);
            }
        }

        if (engine.isCombatOver()) {
            handleCombatOverState(amount);
            return;
        }

        float now = engine.getTotalElapsedTime(false);
        DivisionAutoFormer.setActiveCombatEngine(engine);

        // Flagship-loss command disruption (120s for fleet commander, 30s for lower-rank / no-rank)
        if (!engine.isPaused() || DivisionOtcCommandManager.isEmergencyModalAutoOpenRequested()) {
            DivisionOtcCommandManager.updateFlagshipLossCommandDisruption(
                    engine, playerGroup, alliedAiGroup, enemyGroup, now);
            if (DivisionOtcCommandManager.isEmergencyModalAutoOpenRequested() && deploymentOrganizer != null) {
                deploymentOrganizer.advance(engine);
            }
        }

        // Immediately intercept newly deployed ship waves on their first frame (even while paused right after closing
        // the deployment dialog) so they form divisions and zoom into battle in formation immediately
        interceptNewlyDeployedWaves(now);
        if (initializedBattle) {
            combatHullFingerprint = computeLiveCombatHullFingerprint(engine);
            captainSyncReverifyTimer += amount;
            if (combatHullFingerprint != lastCaptainSyncHullCount || captainSyncReverifyTimer >= 0.35f) {
                lastCaptainSyncHullCount = combatHullFingerprint;
                captainSyncReverifyTimer = 0f;
                ShipCaptainAI.syncBattleContextAndInstall(engine, playerGroup, alliedAiGroup, enemyGroup);
            }
        }

        if (tacticalOverlay != null) {
            tacticalOverlay.pruneLeakedWarroomOrderArrows();
            tacticalOverlay.sanitizeWarroomStaleFighterWingMenus();
        }
        if (initializedBattle) {
            DivisionCommanderAI.scrubPooledAutoAssignmentsEveryFrame(
                    engine, playerGroup, side1OpposingView != null ? side1OpposingView : enemyGroup);
            DivisionCommanderAI.scrubPooledAutoAssignmentsEveryFrame(engine, alliedAiGroup, null);
            VoidstrikeCoordinator.advancePlayerFighterControlCycle(engine, playerGroup);
        }

        if (engine.isPaused()) {
            if (initializedBattle) {
                advanceMusicController(amount);
            }
            return;
        }

        long frameStartNs = System.nanoTime();
        divisionTimer += amount;
        otcTimer += amount;
        tsfcTimer += amount;
        wingLeaderGuardTimer += amount;

        boolean ranC2SubStageThisFrame = false;
        if (c2StaggerStage == 1) {
            runStaggeredC2Stage1(now);
            ranC2SubStageThisFrame = true;
        } else if (c2StaggerStage == 2) {
            runStaggeredC2Stage2(now);
            ranC2SubStageThisFrame = true;
        } else if (c2StaggerStage == 3) {
            runStaggeredC2Stage3PlayerOtc(now);
            ranC2SubStageThisFrame = true;
        } else if (c2StaggerStage == 4) {
            runStaggeredC2Stage4EnemyOtc(now);
            ranC2SubStageThisFrame = true;
        } else if (c2StaggerStage == 5) {
            runStaggeredC2Stage5PlayerDivisions(now);
            ranC2SubStageThisFrame = true;
        } else if (c2StaggerStage == 6) {
            runStaggeredC2Stage6EnemyDivisionsAndVoidstrikes(now);
            ranC2SubStageThisFrame = true;
        } else if (divisionTimer >= DIVISION_EVAL_INTERVAL) {
            divisionTimer = 0f;
            tsfcTimer = 0f;
            boolean allowStagger = BattlefieldFirepowerEvaluator.isRealCombatEngine(engine);
            runPeriodicC2EvaluationTick(now, allowStagger);
            ranC2SubStageThisFrame = true;
        }
        if (!ranC2SubStageThisFrame && tsfcTimer >= TSFC_EVAL_INTERVAL) {
            tsfcTimer = 0f;
            if (TsfcWarroomRenderer.isAnyTsfcOverlayActive(engine)) {
                BattlefieldFirepowerEvaluator.updateTsfcKeyframeTick(
                        engine, now, playerGroup, alliedAiGroup, enemyGroup, side1OpposingView, side0OpposingView);
            }
        }

        // Enforce 60 Hz frame-accurate ship system coordination, standoff braking cutoffs, scouting discipline,
        // and terminal Voidstrike strike craft gunnery / AoA fire-gating
        ShipSystemCoordinator.advanceEveryFrame(engine, playerGroup, alliedAiGroup, enemyGroup, now);
        VoidstrikeCoordinator.advanceEveryFrameStrikeCraftGunnery(engine, playerGroup, alliedAiGroup, enemyGroup, now);

        // Ensure every active FighterWing has a non-null leader and non-null leaderFlockingAI so vanilla
        // FighterAI.advance never throws a NullPointerException when a wing leader is killed while returning.
        // Only trigger an immediate out-of-timer sweep when entity count drops (a ship/fighter died), not on fighter launches!
        int curShipsSize = engine.getShips() != null ? engine.getShips().size() : 0;
        if (lastWingLeaderGuardShipCount < 0
                || curShipsSize < lastWingLeaderGuardShipCount
                || wingLeaderGuardTimer >= 0.10f) {
            lastWingLeaderGuardShipCount = curShipsSize;
            wingLeaderGuardTimer = 0f;
            ensureAllFighterWingsHaveValidLeaders(engine);
        } else {
            lastWingLeaderGuardShipCount = curShipsSize;
        }
        advanceMusicController(amount);
        maintainPlayerHudStatus();
        long frameElapsedNs = System.nanoTime() - frameStartNs;
        frame60HzCount++;
        frame60HzSumNs += frameElapsedNs;
        if (frameElapsedNs > frame60HzMaxNs) {
            frame60HzMaxNs = frameElapsedNs;
        }
        if (initializedBattle) {
            long avg60Ns = frame60HzCount > 0L ? (frame60HzSumNs / frame60HzCount) : 0L;
            flightRecorder.sampleIfDue(
                    engine, playerGroup, alliedAiGroup, enemyGroup, now,
                    c2StageMaxFrameNs, avg60Ns, BattleFlightRecorder.captureInMemoryForTests);
        }
    }

    private void initializeBattleGroups() {
        CommanderProfile playerCmdr = DivisionAutoFormer.resolveOtc(engine, 0);
        CommanderProfile alliedAiCmdr = DivisionAutoFormer.resolveAlliedAiOtc(engine, null);
        CommanderProfile enemyCmdr = DivisionAutoFormer.resolveOtc(engine, 1);

        playerGroup = new BattleGroupState(0, playerCmdr);
        String preSelectedOtcId = DivisionOtcCommandManager.getPreferredPlayerOtcMemberId(null);
        if (preSelectedOtcId != null && !preSelectedOtcId.isEmpty()) {
            playerGroup.preferredOtcShipId = preSelectedOtcId;
            playerGroup.otcManuallyAssigned = DivisionOtcCommandManager.isExplicitPlayerOtcChoiceMade(null);
        }
        alliedAiGroup = new BattleGroupState(0, alliedAiCmdr);
        alliedAiGroup.isAlliedAi = true;
        playerGroup.coBelligerentAlliedGroup = alliedAiGroup;
        alliedAiGroup.coBelligerentAlliedGroup = playerGroup;
        enemyGroup = new BattleGroupState(1, enemyCmdr);

        playerGroup.ensureCampaignDoctrineInherited();

        playerGroup.missionContext = DivisionAutoFormer.detectMissionContext(engine, 0);
        alliedAiGroup.missionContext = playerGroup.missionContext;
        enemyGroup.missionContext = DivisionAutoFormer.detectMissionContext(engine, 1);

        tacticalOverlay.setBattleGroups(playerGroup, alliedAiGroup, enemyGroup);
        initializedBattle = true;
        pendingSummaryInstance = this;
    }

    private void handleCombatOverState(float amount) {
        if (!loggedBattleSummary) {
            updateCachedBattleSummaryDp(engine);
            loggedBattleSummary = true;
            if (pendingSummaryInstance == this) {
                pendingSummaryInstance = null;
            }
            String outcome = logBattleSummaryWithCache(
                    engine, playerGroup, enemyGroup, cachedSummaryDp, buildSpecAndPerfSummarySuffix());
            float elapsed = engine != null ? engine.getTotalElapsedTime(false) : 0f;
            flightRecorder.flushOnBattleEnd(
                    engine, playerGroup, enemyGroup, cachedSummaryDp,
                    outcome != null ? outcome : "DISENGAGE_OR_DRAW", elapsed,
                    !BattleFlightRecorder.captureInMemoryForTests);
        }
        if (!engine.isPaused()) {
            float overNow = engine.getTotalElapsedTime(false);
            tsfcTimer += amount;
            if (tsfcTimer >= TSFC_EVAL_INTERVAL) {
                tsfcTimer = 0f;
                if (TsfcWarroomRenderer.isAnyTsfcOverlayActive(engine)) {
                    BattlefieldFirepowerEvaluator.updateTsfcKeyframeTick(
                            engine, overNow, playerGroup, alliedAiGroup, enemyGroup, side1OpposingView, side0OpposingView);
                }
            }
        }
        advanceMusicController(amount);
    }

    private void advanceMusicController(float amount) {
        if (musicController == null) return;
        // Spec 04 MUS-INV-01: Feed live playerGroup + alliedAiGroup engagement (never passive side0OpposingView).
        musicController.advance(engine, playerGroup, alliedAiGroup, enemyGroup, amount);
    }

    private void runPeriodicC2EvaluationTick(float now) {
        runPeriodicC2EvaluationTick(now, false);
    }

    private void runPeriodicC2EvaluationTick(float now, boolean allowMultiFrameStagger) {
        long tickStartNs = System.nanoTime();

        List<ShipAPI> playerHulls = new ArrayList<>();
        List<ShipAPI> alliedAiHulls = new ArrayList<>();
        List<ShipAPI> enemyHulls = new ArrayList<>();
        for (ShipAPI s : engine.getShips()) {
            if (!DivisionAutoFormer.isEligibleCombatHull(s)) continue;
            if (s.getOwner() == 0) {
                if (s.isAlly()) alliedAiHulls.add(s);
                else playerHulls.add(s);
            } else if (s.getOwner() == 1) {
                enemyHulls.add(s);
            }
        }

        List<DivisionState> newPlayerDivs = DivisionAutoFormer.syncPlayerPermanentDivisionsOnly(
                engine, playerGroup, playerHulls);
        if (!alliedAiHulls.isEmpty() && !loggedAlliedAiOtcInit) {
            alliedAiGroup.otc = DivisionAutoFormer.resolveAlliedAiOtc(engine, alliedAiHulls);
        }
        List<DivisionState> newAlliedAiDivs = DivisionAutoFormer.syncDivisionsForSide(
                engine, alliedAiGroup, alliedAiHulls);
        List<DivisionState> newEnemyDivs = DivisionAutoFormer.syncDivisionsForSide(
                engine, enemyGroup, enemyHulls);
        if (!newPlayerDivs.isEmpty() || !newAlliedAiDivs.isEmpty() || !newEnemyDivs.isEmpty()) {
            ShipCaptainAI.syncBattleContextAndInstall(engine, playerGroup, alliedAiGroup, enemyGroup);
        }

        long markSyncNs = System.nanoTime();
        boolean playerHasDivisions = !playerGroup.divisions.isEmpty();
        boolean alliedAiHasDivisions = !alliedAiGroup.divisions.isEmpty();
        boolean enemyHasDivisions = !enemyGroup.divisions.isEmpty();

        DivisionOtcCommandManager.updateConvergenceCommandStates(engine, playerGroup);
        DivisionOtcCommandManager.updateConvergenceCommandStates(engine, alliedAiGroup);
        DivisionOtcCommandManager.updateConvergenceCommandStates(engine, enemyGroup);

        if (playerHasDivisions && !loggedPlayerOtcInit) {
            loggedPlayerOtcInit = true;
            if (DivisionAISettings.isDebugLoggingEnabled()) {
                PermanentDivisionManager.OperationalTemplate initTpl = playerGroup.resolveMatchingOperationalTemplate();
                String conductStr = (initTpl != null)
                        ? initTpl.shortName
                        : ("Custom[" + playerGroup.operationalAnchor.name()
                        + "/" + playerGroup.objectiveCapturePolicy.name()
                        + "/" + playerGroup.decisiveArm.name()
                        + "/" + playerGroup.engagementDiscipline.name() + "]");
                LOG.info(String.format("[DivisionAI] Player OTC doctrine: authority=%s, conduct=%s, plays=%s",
                        playerGroup.authority.shortName, conductStr, playerGroup.plays));
            }
            logOtcInitialized("Player", playerGroup);
        }
        if (alliedAiHasDivisions && !loggedAlliedAiOtcInit) {
            loggedAlliedAiOtcInit = true;
            logOtcInitialized("Allied AI", alliedAiGroup);
        }
        if (enemyHasDivisions && !loggedEnemyOtcInit) {
            loggedEnemyOtcInit = true;
            logOtcInitialized("Enemy", enemyGroup);
        }

        logDivisionsFormed(newPlayerDivs, now);
        logDivisionsFormed(newAlliedAiDivs, now);
        logDivisionsFormed(newEnemyDivs, now);

        BattlefieldFirepowerEvaluator.snapshotGroupDivisionKeyframesBeforeUpdate(
                engine, now, playerGroup, alliedAiGroup, enemyGroup);
        if (playerHasDivisions) {
            updateGroupTelemetryAndInitialDeployment(playerGroup, enemyGroup, now);
        }
        if (alliedAiHasDivisions) {
            updateGroupTelemetryAndInitialDeployment(alliedAiGroup, enemyGroup, now);
        }

        boolean anyNewDivs = !newPlayerDivs.isEmpty() || !newAlliedAiDivs.isEmpty() || !newEnemyDivs.isEmpty();
        boolean runOtc = (otcTimer >= OTC_EVAL_INTERVAL || anyNewDivs);
        if (runOtc) {
            otcTimer = 0f;
        }

        if (allowMultiFrameStagger) {
            long markStage0EndNs = System.nanoTime();
            this.c2StaggerCycleNow = now;
            this.c2StaggerRunOtc = runOtc;
            this.c2StaggerPlayerHulls = playerHulls;
            this.c2StaggerEnemyHulls = enemyHulls;
            this.c2StageSyncNs = markSyncNs - tickStartNs;
            this.c2StageTelNs = markStage0EndNs - markSyncNs;
            this.c2StageViewNs = 0L;
            this.c2StageOtcNs = 0L;
            this.c2StageDivNs = 0L;
            this.c2StageMaxFrameNs = markStage0EndNs - tickStartNs;
            this.c2StaggerStage = 1;
            return;
        }

        if (enemyHasDivisions) {
            updateGroupTelemetryAndInitialDeployment(enemyGroup, playerGroup, now);
        }
        if (!playerHasDivisions && !alliedAiHasDivisions && !enemyHasDivisions) {
            BattlefieldFirepowerEvaluator.updateBattlefieldRoses(engine, now);
        }
        long markTelemetryNs = System.nanoTime();

        this.side0OpposingView = buildSide0OpposingViewForEnemy(playerHulls);
        this.side1OpposingView = buildSide1OpposingViewForPlayer(enemyHulls);
        BattlefieldFirepowerEvaluator.setActiveOpposingViews(side1OpposingView, side0OpposingView);
        long markViewNs = System.nanoTime();

        BattlefieldFirepowerEvaluator.evaluateAllGroupsTimeSpaceConvergenceOncePerTick(
                engine, now, playerGroup, alliedAiGroup, enemyGroup, side1OpposingView, side0OpposingView);

        long markBeforeOtcNs = System.nanoTime();
        if (runOtc) {
            if (playerHasDivisions) {
                OtcAI.evaluateOtcStrategy(engine, playerGroup, side1OpposingView, now);
            }
            if (alliedAiHasDivisions) {
                OtcAI.evaluateOtcStrategy(engine, alliedAiGroup, side1OpposingView, now);
            }
            if (enemyHasDivisions && !enemyGroup.isPassiveOpposingView) {
                OtcAI.evaluateOtcStrategy(engine, enemyGroup, side0OpposingView, now);
            }
        }
        long markOtcNs = System.nanoTime();

        if (playerHasDivisions) {
            DivisionCommanderAI.evaluateAndExecuteDivisions(engine, playerGroup, side1OpposingView, now);
        }
        if (alliedAiHasDivisions) {
            DivisionCommanderAI.evaluateAndExecuteDivisions(engine, alliedAiGroup, side1OpposingView, now);
        }
        if (enemyHasDivisions && !side0OpposingView.divisions.isEmpty()) {
            DivisionCommanderAI.evaluateAndExecuteDivisions(engine, enemyGroup, side0OpposingView, now);
        }
        BattlefieldFirepowerEvaluator.refreshConvergenceTargetsAndWatermarksAfterC2(
                engine, now, playerGroup, alliedAiGroup, enemyGroup);
        long markDivNs = System.nanoTime();

        VoidstrikeCoordinator.updateVoidstrikes(engine, playerGroup, alliedAiGroup, enemyGroup, now);
        long markVoidNs = System.nanoTime();

        long fullFrameNs = markVoidNs - tickStartNs;
        recordC2TickPerformanceDurations(
                now,
                markSyncNs - tickStartNs,
                markTelemetryNs - markSyncNs,
                markBeforeOtcNs - markTelemetryNs,
                markOtcNs - markBeforeOtcNs,
                markDivNs - markOtcNs,
                markVoidNs - markDivNs,
                fullFrameNs);
        updateCachedBattleSummaryDp(engine);
    }

    private void runStaggeredC2Stage1(float now) {
        long t0 = System.nanoTime();
        boolean playerHasDivisions = !playerGroup.divisions.isEmpty();
        boolean alliedAiHasDivisions = !alliedAiGroup.divisions.isEmpty();
        boolean enemyHasDivisions = !enemyGroup.divisions.isEmpty();
        if (enemyHasDivisions) {
            updateGroupTelemetryAndInitialDeployment(enemyGroup, playerGroup, now);
        }
        if (!playerHasDivisions && !alliedAiHasDivisions && !enemyHasDivisions) {
            BattlefieldFirepowerEvaluator.updateBattlefieldRoses(engine, now);
        }
        long tTel = System.nanoTime();
        this.side0OpposingView = buildSide0OpposingViewForEnemy(c2StaggerPlayerHulls);
        this.side1OpposingView = buildSide1OpposingViewForPlayer(c2StaggerEnemyHulls);
        BattlefieldFirepowerEvaluator.setActiveOpposingViews(side1OpposingView, side0OpposingView);
        long tEnd = System.nanoTime();
        this.c2StageTelNs += (tTel - t0);
        this.c2StageViewNs += (tEnd - tTel);
        long frameNs = tEnd - t0;
        if (frameNs > this.c2StageMaxFrameNs) {
            this.c2StageMaxFrameNs = frameNs;
        }
        this.c2StaggerStage = 2;
    }

    private void runStaggeredC2Stage2(float now) {
        long t0 = System.nanoTime();
        // Reuse the Stage-0 cycle timestamp so captureOrBinDivisionKeyframeBeforeUpdate does not
        // re-snapshot 0.033s after Stage 0 and collapse the Warroom TSFC interpolation window to 2 frames.
        float cycleNow = (c2StaggerCycleNow >= 0f) ? c2StaggerCycleNow : now;
        BattlefieldFirepowerEvaluator.evaluateAllGroupsTimeSpaceConvergenceOncePerTick(
                engine, cycleNow, playerGroup, alliedAiGroup, enemyGroup, side1OpposingView, side0OpposingView);
        long tEnd = System.nanoTime();
        this.c2StageViewNs += (tEnd - t0);
        this.c2StageOtcNs = 0L;
        this.c2StageDivNs = 0L;
        long frameNs = tEnd - t0;
        if (frameNs > this.c2StageMaxFrameNs) {
            this.c2StageMaxFrameNs = frameNs;
        }
        // When the 1.5s OTC planner fires, give Player+Allied OTC, Enemy OTC, and Player Divisions their own frames
        // instead of stacking ~30ms of TSFC + 2x OTC Battlezone grids + Player Divisions onto a single render frame!
        this.c2StaggerStage = c2StaggerRunOtc ? 3 : 5;
    }

    private void runStaggeredC2Stage3PlayerOtc(float now) {
        long t0 = System.nanoTime();
        float cycleNow = (c2StaggerCycleNow >= 0f) ? c2StaggerCycleNow : now;
        boolean playerHasDivisions = !playerGroup.divisions.isEmpty();
        boolean alliedAiHasDivisions = !alliedAiGroup.divisions.isEmpty();
        if (playerHasDivisions && side1OpposingView != null) {
            OtcAI.evaluateOtcStrategy(engine, playerGroup, side1OpposingView, cycleNow);
        }
        if (alliedAiHasDivisions && side1OpposingView != null) {
            OtcAI.evaluateOtcStrategy(engine, alliedAiGroup, side1OpposingView, cycleNow);
        }
        long tEnd = System.nanoTime();
        long frameNs = tEnd - t0;
        this.c2StageOtcNs += frameNs;
        if (frameNs > this.c2StageMaxFrameNs) {
            this.c2StageMaxFrameNs = frameNs;
        }
        boolean runEnemyOtc = !enemyGroup.divisions.isEmpty()
                && !enemyGroup.isPassiveOpposingView
                && side0OpposingView != null;
        this.c2StaggerStage = runEnemyOtc ? 4 : 5;
    }

    private void runStaggeredC2Stage4EnemyOtc(float now) {
        long t0 = System.nanoTime();
        float cycleNow = (c2StaggerCycleNow >= 0f) ? c2StaggerCycleNow : now;
        if (!enemyGroup.divisions.isEmpty() && !enemyGroup.isPassiveOpposingView && side0OpposingView != null) {
            OtcAI.evaluateOtcStrategy(engine, enemyGroup, side0OpposingView, cycleNow);
        }
        long tEnd = System.nanoTime();
        long frameNs = tEnd - t0;
        this.c2StageOtcNs += frameNs;
        if (frameNs > this.c2StageMaxFrameNs) {
            this.c2StageMaxFrameNs = frameNs;
        }
        this.c2StaggerStage = 5;
    }

    private void runStaggeredC2Stage5PlayerDivisions(float now) {
        long t0 = System.nanoTime();
        if (!playerGroup.divisions.isEmpty() && side1OpposingView != null) {
            DivisionCommanderAI.evaluateAndExecuteDivisions(engine, playerGroup, side1OpposingView, now);
        }
        if (!alliedAiGroup.divisions.isEmpty() && side1OpposingView != null) {
            DivisionCommanderAI.evaluateAndExecuteDivisions(engine, alliedAiGroup, side1OpposingView, now);
        }
        long tEnd = System.nanoTime();
        long frameNs = tEnd - t0;
        this.c2StageDivNs += frameNs;
        if (frameNs > this.c2StageMaxFrameNs) {
            this.c2StageMaxFrameNs = frameNs;
        }
        this.c2StaggerStage = 6;
    }

    private void runStaggeredC2Stage6EnemyDivisionsAndVoidstrikes(float now) {
        long t0 = System.nanoTime();
        float cycleNow = (c2StaggerCycleNow >= 0f) ? c2StaggerCycleNow : now;
        boolean enemyHasDivisions = !enemyGroup.divisions.isEmpty();
        if (enemyHasDivisions && side0OpposingView != null && !side0OpposingView.divisions.isEmpty()) {
            DivisionCommanderAI.evaluateAndExecuteDivisions(engine, enemyGroup, side0OpposingView, now);
        }
        BattlefieldFirepowerEvaluator.refreshConvergenceTargetsAndWatermarksAfterC2(
                engine, cycleNow, playerGroup, alliedAiGroup, enemyGroup);
        long tDiv = System.nanoTime();
        VoidstrikeCoordinator.updateVoidstrikes(engine, playerGroup, alliedAiGroup, enemyGroup, now);
        long tEnd = System.nanoTime();

        long stageDivNs = tDiv - t0;
        long stageVoidNs = tEnd - tDiv;
        long frameNs = tEnd - t0;
        if (frameNs > this.c2StageMaxFrameNs) {
            this.c2StageMaxFrameNs = frameNs;
        }
        this.c2StaggerStage = 0;
        this.c2StaggerCycleNow = -1f;
        this.c2StaggerPlayerHulls = Collections.emptyList();
        this.c2StaggerEnemyHulls = Collections.emptyList();
        recordC2TickPerformanceDurations(
                cycleNow,
                c2StageSyncNs,
                c2StageTelNs,
                c2StageViewNs,
                c2StageOtcNs,
                c2StageDivNs + stageDivNs,
                stageVoidNs,
                c2StageMaxFrameNs);
        updateCachedBattleSummaryDp(engine);
    }

    private void updateGroupTelemetryAndInitialDeployment(
            BattleGroupState group,
            BattleGroupState opposingGroup,
            float now) {
        OtcAI.updateTelemetry(engine, group);
        if (OtcAI.applyInitialFleetFormationDeployment(engine, group, opposingGroup, now)) {
            OtcAI.updateTelemetry(engine, group);
            if (tacticalOverlay != null) tacticalOverlay.invalidateGeometryCache();
        }
    }

    private static void logOtcInitialized(String roleLabel, BattleGroupState group) {
        if (!DivisionAISettings.isDebugLoggingEnabled()) return;
        LOG.info(String.format(
                "[DivisionAI] %s Battle Group Commander (OTC) initialized (Mission=%s, Cmdr=%s [%s], Convergence=%b, ActiveDivs=%d)",
                roleLabel,
                group.missionContext.displayName,
                group.otc.commanderName,
                group.otc.personalityId,
                group.useConvergence,
                group.divisions.size()));
    }

    private void logDivisionsFormed(List<DivisionState> divs, float now) {
        for (int i = 0, n = divs.size(); i < n; i++) {
            DivisionCombatLog.logDivisionFormed(engine, divs.get(i), now);
        }
    }

    private void recordC2TickPerformanceDurations(
            float now,
            long syncNs,
            long telNs,
            long viewNs,
            long otcNs,
            long divNs,
            long voidNs,
            long maxSingleFrameNs) {
        long totalNs = syncNs + telNs + viewNs + otcNs + divNs + voidNs;
        long totalMs = totalNs / 1000000L;
        long maxStageFrameMs = maxSingleFrameNs / 1000000L;
        c2PerfTickCount++;
        c2PerfTotalSumNs += totalNs;
        if (totalMs > c2PerfMaxMs) c2PerfMaxMs = totalMs;
        if (maxStageFrameMs > c2PerfMaxStageFrameMs) c2PerfMaxStageFrameMs = maxStageFrameMs;
        c2PerfSyncSumNs += syncNs;
        c2PerfTelSumNs += telNs;
        c2PerfViewSumNs += viewNs;
        c2PerfOtcSumNs += otcNs;
        c2PerfDivSumNs += divNs;
        c2PerfVoidSumNs += voidNs;
        int shipCount = engine.getShips() != null ? engine.getShips().size() : 0;
        if (maxStageFrameMs >= 16L) {
            LOG.info(String.format(
                    java.util.Locale.ROOT,
                    "[DivisionAI] C2 tick %d ms (maxFrame=%dms, now=%.2fs): sync=%.1fms telemetry=%.1fms views=%.1fms otc=%.1fms divisions=%.1fms voidstrikes=%.1fms | divs=%d/%d/%d ships=%d roses=%d",
                    totalMs, maxStageFrameMs, now,
                    syncNs / 1e6f,
                    telNs / 1e6f,
                    viewNs / 1e6f,
                    otcNs / 1e6f,
                    divNs / 1e6f,
                    voidNs / 1e6f,
                    playerGroup.divisions.size(), alliedAiGroup.divisions.size(), enemyGroup.divisions.size(),
                    shipCount, BattlefieldFirepowerEvaluator.getRoseCount()));
        }
        if (c2PerfTickCount >= 60) {
            float inv = 1.0f / (c2PerfTickCount * 1e6f);
            float avg60HzMs = (frame60HzCount > 0L) ? (frame60HzSumNs / (frame60HzCount * 1e6f)) : 0f;
            float max60HzMs = frame60HzMaxNs / 1e6f;
            LOG.info(String.format(
                    java.util.Locale.ROOT,
                    "[DivisionAI] C2 perf (%d ticks, now=%.1fs): avg=%.2fms max=%dms maxFrame=%dms | 60Hz(avg=%.2fms max=%.1fms) | sync=%.2fms telemetry=%.2fms views=%.2fms otc=%.2fms divisions=%.2fms voidstrikes=%.2fms | divs=%d/%d/%d ships=%d roses=%d",
                    c2PerfTickCount, now,
                    c2PerfTotalSumNs * inv, c2PerfMaxMs, c2PerfMaxStageFrameMs,
                    avg60HzMs, max60HzMs,
                    c2PerfSyncSumNs * inv, c2PerfTelSumNs * inv, c2PerfViewSumNs * inv,
                    c2PerfOtcSumNs * inv, c2PerfDivSumNs * inv, c2PerfVoidSumNs * inv,
                    playerGroup.divisions.size(), alliedAiGroup.divisions.size(), enemyGroup.divisions.size(),
                    shipCount, BattlefieldFirepowerEvaluator.getRoseCount()));
            c2PerfTickCount = 0;
            c2PerfTotalSumNs = 0L;
            c2PerfMaxMs = 0L;
            c2PerfMaxStageFrameMs = 0L;
            c2PerfSyncSumNs = 0L;
            c2PerfTelSumNs = 0L;
            c2PerfViewSumNs = 0L;
            c2PerfOtcSumNs = 0L;
            c2PerfDivSumNs = 0L;
            c2PerfVoidSumNs = 0L;
        }
    }

    private static final java.util.WeakHashMap<com.fs.starfarer.api.combat.FighterWingAPI, ShipAPI> KNOWN_VALID_WING_LEADERS =
            new java.util.WeakHashMap<>();

    private static MethodHandle mhWingSetLeader;
    private static MethodHandle mhWingGetLeaderFlockingAI;
    private static MethodHandle mhWingSetLeaderFlockingAI;
    private static MethodHandle mhFighterAIGetFlockingAI;
    private static boolean mhFighterWingHandlesResolved = false;

    /**
     * Guards against a vanilla Starsector 0.98a crash in {@code com.fs.starfarer.combat.ai.FighterAI.advance}:
     * When a fighter wing has order {@code RETURN_TO_CARRIER} (e.g. {@code carrier.isPullBackFighters() == true})
     * and its previous wing leader dies, vanilla {@code M.selectNewLeader()} skips all returning wingmates and
     * returns {@code null}. If a replacement fighter spawns into that wing, {@code M.getLeaderFlockingAI()} is
     * {@code null} and {@code M.isLeader(ship)} is {@code false} for every member, causing {@code FighterAI.advance}
     * to throw {@code NullPointerException: Cannot invoke "...A.o00000(float)" because the return value of
     * "com.fs.starfarer.combat.ai.M.getLeaderFlockingAI()" is null}.
     */
    public static void ensureAllFighterWingsHaveValidLeaders(CombatEngineAPI engine) {
        if (engine == null) return;
        List<ShipAPI> ships = engine.getShips();
        if (ships == null || ships.isEmpty()) return;
        for (int i = 0, n = ships.size(); i < n; i++) {
            ShipAPI s = ships.get(i);
            if (s == null || !s.isAlive()) continue;
            if (s.isFighter()) {
                com.fs.starfarer.api.combat.FighterWingAPI wing = s.getWing();
                if (wing != null) {
                    ShipAPI src = wing.getSourceShip();
                    if (src != null && src.isAlive() && src.hasLaunchBays()) {
                        // Handled once per wing via the live source carrier's getAllWings() below
                        continue;
                    }
                    ShipAPI leader = wing.getLeader();
                    if (leader == null || !leader.isAlive() || leader.isHulk() || isFirstAliveWingMember(wing, s)) {
                        ensureFighterWingLeaderAndFlockingAI(wing);
                    }
                }
            } else if (s.hasLaunchBays()) {
                List<com.fs.starfarer.api.combat.FighterWingAPI> wings = s.getAllWings();
                if (wings != null) {
                    for (int w = 0, wn = wings.size(); w < wn; w++) {
                        com.fs.starfarer.api.combat.FighterWingAPI wing = wings.get(w);
                        if (wing != null) {
                            ensureFighterWingLeaderAndFlockingAI(wing);
                        }
                    }
                }
            }
        }
    }

    private static boolean isFirstAliveWingMember(com.fs.starfarer.api.combat.FighterWingAPI wing, ShipAPI candidate) {
        List<ShipAPI> members = wing.getWingMembers();
        if (members == null) return true;
        for (int i = 0, n = members.size(); i < n; i++) {
            ShipAPI m = members.get(i);
            if (m != null && m.isAlive()) {
                return m == candidate;
            }
        }
        return true;
    }

    public static ShipAPI ensureFighterWingLeaderAndFlockingAI(com.fs.starfarer.api.combat.FighterWingAPI wing) {
        if (wing == null) return null;
        ShipAPI leader = wing.getLeader();
        boolean isRealCombatWing = wing.getClass().getName().startsWith("com.fs.starfarer.combat.");
        if (isRealCombatWing && leader != null && leader.isAlive() && !leader.isHulk()
                && KNOWN_VALID_WING_LEADERS.get(wing) == leader) {
            return leader;
        }
        List<ShipAPI> members = wing.getWingMembers();
        if (members == null || members.isEmpty()) return null;

        if (leader == null || !leader.isAlive() || leader.isHulk()) {
            ShipAPI fallback = null;
            for (int i = 0, n = members.size(); i < n; i++) {
                ShipAPI m = members.get(i);
                if (m != null && m.isAlive() && !m.isHulk()) {
                    fallback = m;
                    break;
                }
            }
            if (fallback == null) {
                return null;
            }
            leader = fallback;
            resolveFighterWingHandlesIfNeeded(wing, leader);
            if (mhWingSetLeader != null) {
                try {
                    mhWingSetLeader.invoke(wing, leader);
                } catch (Throwable ignored) {
                }
            }
        }

        resolveFighterWingHandlesIfNeeded(wing, leader);
        if (mhWingGetLeaderFlockingAI != null && mhWingSetLeaderFlockingAI != null && mhFighterAIGetFlockingAI != null) {
            try {
                Object leaderFlocking = mhWingGetLeaderFlockingAI.invoke(wing);
                if (leaderFlocking == null) {
                    for (int i = -1, n = members.size(); i < n; i++) {
                        ShipAPI candidate = (i < 0) ? leader : members.get(i);
                        if (candidate == null || !candidate.isAlive()) continue;
                        Object shipAi = candidate.getShipAI();
                        if (shipAi != null && "com.fs.starfarer.combat.ai.FighterAI".equals(shipAi.getClass().getName())) {
                            Object flockAi = mhFighterAIGetFlockingAI.invoke(shipAi);
                            if (flockAi != null) {
                                mhWingSetLeaderFlockingAI.invoke(wing, flockAi);
                                leaderFlocking = flockAi;
                                break;
                            }
                        }
                    }
                }
                if (isRealCombatWing && leaderFlocking != null && leader != null && leader.isAlive() && !leader.isHulk()) {
                    KNOWN_VALID_WING_LEADERS.put(wing, leader);
                }
            } catch (Throwable ignored) {
            }
        } else if (isRealCombatWing && leader != null && leader.isAlive() && !leader.isHulk()) {
            KNOWN_VALID_WING_LEADERS.put(wing, leader);
        }
        return leader;
    }

    private static void resolveFighterWingHandlesIfNeeded(
            com.fs.starfarer.api.combat.FighterWingAPI wing,
            ShipAPI sampleFighter) {
        if (mhFighterWingHandlesResolved || wing == null || sampleFighter == null) return;
        String wingClassName = wing.getClass().getName();
        if (!wingClassName.startsWith("com.fs.starfarer.combat.")) return;
        mhFighterWingHandlesResolved = true;
        try {
            ClassLoader cl = wing.getClass().getClassLoader();
            Class<?> wingClass = wing.getClass();
            Class<?> shipImplClass = ObfuscatedBytecodeBridge.resolveMethodReturnClass(
                    cl, wingClassName, "getLeader", "()");
            if (shipImplClass == null) {
                shipImplClass = Class.forName("com.fs.starfarer.combat.entities.Ship", false, cl);
            }
            Class<?> flockingAiClass = ObfuscatedBytecodeBridge.resolveMethodReturnClass(
                    cl, wingClassName, "getLeaderFlockingAI", "()");
            Class<?> fighterAiClass = Class.forName("com.fs.starfarer.combat.ai.FighterAI", false, cl);
            if (flockingAiClass == null) {
                flockingAiClass = ObfuscatedBytecodeBridge.resolveMethodReturnClass(
                        cl, fighterAiClass.getName(), "getFlockingAI", "()");
            }
            MethodHandles.Lookup lookup = MethodHandles.lookup();
            if (shipImplClass != null) {
                mhWingSetLeader = lookup.findVirtual(
                        wingClass, "setLeader", MethodType.methodType(void.class, shipImplClass));
            }
            if (flockingAiClass != null) {
                mhWingGetLeaderFlockingAI = lookup.findVirtual(
                        wingClass, "getLeaderFlockingAI", MethodType.methodType(flockingAiClass));
                mhWingSetLeaderFlockingAI = lookup.findVirtual(
                        wingClass, "setLeaderFlockingAI", MethodType.methodType(void.class, flockingAiClass));
                mhFighterAIGetFlockingAI = lookup.findVirtual(
                        fighterAiClass, "getFlockingAI", MethodType.methodType(flockingAiClass));
            }
        } catch (Throwable ignored) {
        }
    }

    private static MethodHandle mhExecuteAdds;
    private static boolean mhExecuteAddsResolved = false;
    private static CombatEngineAPI lastFlushAddsEngine = null;
    private static float lastFlushAddsSimTime = -100f;

    private static void flushPendingEngineAdds(CombatEngineAPI engine) {
        if (engine == null) return;
        float now = engine.getTotalElapsedTime(false);
        boolean paused = engine.isPaused();
        if (engine == lastFlushAddsEngine && !paused && now > 5.0f && Math.abs(now - lastFlushAddsSimTime) < 0.25f) {
            return;
        }
        lastFlushAddsEngine = engine;
        lastFlushAddsSimTime = now;
        try {
            boolean hasUnaddedDeployed = false;
            for (int side = 0; side <= 1; side++) {
                CombatFleetManagerAPI fm = engine.getFleetManager(side);
                if (fm == null) continue;
                List<com.fs.starfarer.api.combat.DeployedFleetMemberAPI> deployedList = fm.getDeployedCopyDFM();
                if (deployedList == null || deployedList.isEmpty()) continue;
                for (int i = 0, n = deployedList.size(); i < n; i++) {
                    com.fs.starfarer.api.combat.DeployedFleetMemberAPI dfm = deployedList.get(i);
                    if (dfm == null || dfm.isFighterWing()) continue;
                    ShipAPI s = dfm.getShip();
                    if (s != null && !s.isAlive() && !s.isHulk() && !s.isExpired() && s.getFullTimeDeployed() <= 5.0f) {
                        hasUnaddedDeployed = true;
                        break;
                    }
                }
            }
            if (!hasUnaddedDeployed) return;
            if (!mhExecuteAddsResolved) {
                mhExecuteAddsResolved = true;
                try {
                    mhExecuteAdds = MethodHandles.lookup().findVirtual(
                            engine.getClass(), "executeAdds", MethodType.methodType(void.class));
                } catch (Throwable t) {
                    if (engine.getClass().getName().startsWith("com.fs.starfarer.combat.")) {
                        LOG.warn("[DivisionAI] Obfuscated CombatEngine.executeAdds MethodHandle resolution failed: " + t);
                    }
                }
            }
            if (mhExecuteAdds != null) {
                mhExecuteAdds.invoke(engine);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Zero-allocation fingerprint of live non-fighter combat hulls so launching/dying fighters never thrash
     * combat-hull Captain AI, Convergence C2, or wave-interception dirty guards at 60 Hz.
     */
    private static int computeLiveCombatHullFingerprint(CombatEngineAPI engine) {
        if (engine == null) return 0;
        List<ShipAPI> ships = engine.getShips();
        if (ships == null || ships.isEmpty()) return 0;
        int fp = 1;
        int count = 0;
        for (int i = 0, n = ships.size(); i < n; i++) {
            ShipAPI s = ships.get(i);
            if (s == null || s.isFighter() || !s.isAlive() || s.isHulk() || s.isExpired()) continue;
            fp = 31 * fp + System.identityHashCode(s);
            count++;
        }
        return (fp * 31) ^ count;
    }

    /**
     * Detects any newly deployed combat ships on their first frame (including while paused right after clicking Deploy)
     * and invokes {@link OtcAI#hijackNewlyDeployedWaveIntoFormation} so fleets and divisions enter the battlefield
     * under travel drive already formed up in their Fleet-Wide and Intra-Division formations.
     */
    private void interceptNewlyDeployedWaves(float now) {
        if (engine == null || engine.getShips() == null) return;
        flushPendingEngineAdds(engine);
        int hullFp = computeLiveCombatHullFingerprint(engine);
        if (hullFp == lastInterceptWaveHullFingerprint) {
            return;
        }
        if (playerGroup != null) playerGroup.deploymentOrders.observe(engine);
        List<ShipAPI> newPlayerWave = null;
        List<ShipAPI> newAlliedWave = null;
        List<ShipAPI> newEnemyWave = null;

        List<ShipAPI> ships = engine.getShips();
        for (int i = 0, n = ships.size(); i < n; i++) {
            ShipAPI s = ships.get(i);
            if (s == null || s.isFighter() || !DivisionAutoFormer.isEligibleCombatHull(s)) continue;
            String id = s.getId();
            if (id == null) continue;
            // Vanilla CombatFleetManager.new pre-advances newly instantiated ships 10 x 0.2s = 2.0s at creation!
            if (s.getFullTimeDeployed() > 5.0f) continue;
            if (s.getOwner() == 0) {
                if (s.isAlly()) {
                    if (alliedAiGroup != null && !alliedAiGroup.formationSpawnHijackedShipIds.contains(id)) {
                        if (newAlliedWave == null) newAlliedWave = new ArrayList<>();
                        newAlliedWave.add(s);
                    }
                } else {
                    if (playerGroup != null && !playerGroup.formationSpawnHijackedShipIds.contains(id)) {
                        if (newPlayerWave == null) newPlayerWave = new ArrayList<>();
                        newPlayerWave.add(s);
                    }
                }
            } else if (s.getOwner() == 1) {
                if (enemyGroup != null && !enemyGroup.formationSpawnHijackedShipIds.contains(id)) {
                    if (newEnemyWave == null) newEnemyWave = new ArrayList<>();
                    newEnemyWave.add(s);
                }
            }
        }

        if (newPlayerWave == null && newAlliedWave == null && newEnemyWave == null) {
            lastInterceptWaveHullFingerprint = hullFp;
            return;
        }
        if (tacticalOverlay != null) {
            tacticalOverlay.invalidateGeometryCache();
        }

        List<ShipAPI> playerHulls = new ArrayList<>();
        List<ShipAPI> alliedAiHulls = new ArrayList<>();
        List<ShipAPI> enemyHulls = new ArrayList<>();
        for (ShipAPI s : engine.getShips()) {
            if (!DivisionAutoFormer.isEligibleCombatHull(s)) continue;
            if (s.getOwner() == 0) {
                if (s.isAlly()) alliedAiHulls.add(s);
                else playerHulls.add(s);
            } else if (s.getOwner() == 1) {
                enemyHulls.add(s);
            }
        }

        BattlefieldFirepowerEvaluator.snapshotGroupDivisionKeyframesBeforeUpdate(
                engine, now, playerGroup, alliedAiGroup, enemyGroup);

        if (newPlayerWave != null && playerGroup != null) {
            // Inherit Campaign doctrine at most once per battle so battle-scoped pre-battle Deployment overrides
            // (Conduct of Battle, Command Style, Fleet Formation, Orchestrated Advance, Multi-Division Setpiece)
            // and mid-battle adjustments are preserved across Wave 1 and subsequent reinforcement waves.
            playerGroup.ensureCampaignDoctrineInherited();
            List<DivisionState> formed = DivisionAutoFormer.syncPlayerPermanentDivisionsOnly(engine, playerGroup, playerHulls);
            if (!playerGroup.divisions.isEmpty()) {
                OtcAI.updateTelemetry(engine, playerGroup);
                OtcAI.synchronizeGrandFormationConsent(engine, playerGroup, enemyGroup, now);
                OtcAI.hijackNewlyDeployedWaveIntoFormation(engine, playerGroup, enemyGroup, newPlayerWave, now);
                OtcAI.updateTelemetry(engine, playerGroup);
                otcTimer = OTC_EVAL_INTERVAL;
            } else {
                // Divisions were just synced; ships with no division stay on vanilla AI
                for (ShipAPI s : newPlayerWave) {
                    if (s != null && s.getId() != null) playerGroup.formationSpawnHijackedShipIds.add(s.getId());
                }
            }
            for (DivisionState d : formed) {
                DivisionCombatLog.logDivisionFormed(engine, d, now);
            }
        }

        if (newAlliedWave != null && alliedAiGroup != null) {
            if (!alliedAiHulls.isEmpty() && !loggedAlliedAiOtcInit) {
                alliedAiGroup.otc = DivisionAutoFormer.resolveAlliedAiOtc(engine, alliedAiHulls);
            }
            List<DivisionState> formed = DivisionAutoFormer.syncDivisionsForSide(engine, alliedAiGroup, alliedAiHulls);
            if (!alliedAiGroup.divisions.isEmpty()) {
                OtcAI.updateTelemetry(engine, alliedAiGroup);
                OtcAI.synchronizeGrandFormationConsent(engine, alliedAiGroup, enemyGroup, now);
                OtcAI.hijackNewlyDeployedWaveIntoFormation(engine, alliedAiGroup, enemyGroup, newAlliedWave, now);
                OtcAI.updateTelemetry(engine, alliedAiGroup);
                otcTimer = OTC_EVAL_INTERVAL;
            } else {
                // Divisions were just synced; ships with no division stay on vanilla AI
                for (ShipAPI s : newAlliedWave) {
                    if (s != null && s.getId() != null) alliedAiGroup.formationSpawnHijackedShipIds.add(s.getId());
                }
            }
            for (DivisionState d : formed) {
                DivisionCombatLog.logDivisionFormed(engine, d, now);
            }
        }

        if (newEnemyWave != null && enemyGroup != null) {
            List<DivisionState> formed = DivisionAutoFormer.syncDivisionsForSide(engine, enemyGroup, enemyHulls);
            if (!enemyGroup.divisions.isEmpty()) {
                OtcAI.updateTelemetry(engine, enemyGroup);
                OtcAI.synchronizeGrandFormationConsent(engine, enemyGroup, playerGroup, now);
                OtcAI.hijackNewlyDeployedWaveIntoFormation(engine, enemyGroup, playerGroup, newEnemyWave, now);
                OtcAI.updateTelemetry(engine, enemyGroup);
                otcTimer = OTC_EVAL_INTERVAL;
            } else {
                // Divisions were just synced; ships with no division stay on vanilla AI
                for (ShipAPI s : newEnemyWave) {
                    if (s != null && s.getId() != null) enemyGroup.formationSpawnHijackedShipIds.add(s.getId());
                }
            }
            for (DivisionState d : formed) {
                DivisionCombatLog.logDivisionFormed(engine, d, now);
            }
        }
        // Always ensure newly deployed reinforcement ships get their Firepower Rose initialized immediately
        // even if no side currently has a multi-ship division, and keep cross-group TSFC pinched & watermarked.
        BattlefieldFirepowerEvaluator.updateBattlefieldRoses(engine, now);
        BattleGroupState s0View = buildSide0OpposingViewForEnemy(playerHulls);
        BattleGroupState s1View = buildSide1OpposingViewForPlayer(enemyHulls);
        BattlefieldFirepowerEvaluator.setActiveOpposingViews(s1View, s0View);
        BattlefieldFirepowerEvaluator.evaluateAllGroupsTimeSpaceConvergenceOncePerTick(
                engine, now, playerGroup, alliedAiGroup, enemyGroup, s1View, s0View);
        if (this.c2StaggerStage > 0 && now > this.c2StaggerCycleNow) {
            this.c2StaggerCycleNow = now;
        }
        lastInterceptWaveHullFingerprint = computeLiveCombatHullFingerprint(engine);
    }

    /**
     * Constructs a passive read-only opposing BattleGroupState for enemyGroup evaluation containing:
     *  - All active divisions in playerGroup
     *  - All active divisions in alliedAiGroup
     *  - A passive contact-tracking group for any unassigned player ships (never issued orders, never rendered)
     */
    private BattleGroupState buildSide0OpposingViewForEnemy(List<ShipAPI> playerHulls) {
        if (side0OpposingView == null) {
            side0OpposingView = new BattleGroupState(0, playerGroup.otc);
            side0OpposingView.isPassiveOpposingView = true;
        }
        BattleGroupState view = side0OpposingView;
        view.isPassiveOpposingView = true;
        view.otc = playerGroup.otc;
        view.missionContext = playerGroup.missionContext;
        view.divisions.clear();
        view.divisions.addAll(playerGroup.divisions);
        view.divisions.addAll(alliedAiGroup.divisions);

        List<ShipAPI> unassignedPlayerHulls = new ArrayList<>();
        for (ShipAPI s : playerHulls) {
            if (s != null && s.isAlive() && !s.isHulk()
                    && !playerGroup.shipIdToDivision.containsKey(s.getId())
                    && OtcAI.isShipVisibleToSide(engine, 1, s)) {
                unassignedPlayerHulls.add(s);
            }
        }

        if (!unassignedPlayerHulls.isEmpty()) {
            populateSpatialContactClusters(
                    unassignedPlayerHulls,
                    passiveContactGroups,
                    view,
                    0,
                    "unassigned_player_contacts_",
                    "Player Unassigned ");
        }

        if (!view.divisions.isEmpty()) {
            OtcAI.updateTelemetry(engine, view);
        }
        return view;
    }

    /**
     * Constructs a passive read-only opposing BattleGroupState for playerGroup & alliedAiGroup evaluation containing:
     *  - All active divisions in enemyGroup
     *  - A passive contact-tracking group for any independent/unassigned enemy ships (never issued orders, never rendered)
     */
    private BattleGroupState buildSide1OpposingViewForPlayer(List<ShipAPI> enemyHulls) {
        if (side1OpposingView == null) {
            side1OpposingView = new BattleGroupState(1, enemyGroup.otc);
            side1OpposingView.isPassiveOpposingView = true;
        }
        BattleGroupState view = side1OpposingView;
        view.isPassiveOpposingView = true;
        view.otc = enemyGroup.otc;
        view.missionContext = enemyGroup.missionContext;
        view.divisions.clear();
        view.shipIdToDivision.clear();
        view.divisions.addAll(enemyGroup.divisions);
        view.shipIdToDivision.putAll(enemyGroup.shipIdToDivision);

        List<ShipAPI> unassignedEnemyHulls = new ArrayList<>();
        for (ShipAPI s : enemyHulls) {
            if (s != null && s.isAlive() && !s.isHulk()
                    && !enemyGroup.shipIdToDivision.containsKey(s.getId())
                    && OtcAI.isShipVisibleToSide(engine, 0, s)) {
                unassignedEnemyHulls.add(s);
            }
        }

        if (!unassignedEnemyHulls.isEmpty()) {
            populateSpatialContactClusters(
                    unassignedEnemyHulls,
                    passiveEnemyContactGroups,
                    view,
                    1,
                    "unassigned_enemy_contacts_",
                    "Independent Contact ");
        }

        if (!view.divisions.isEmpty()) {
            OtcAI.updateTelemetry(engine, view);
        }
        return view;
    }

    /**
     * Groups unassigned/independent opposing ships into spatial contact clusters (up to 5 ships within 1200u)
     * so OTC and Division Commanders perceive realistic local threat centroids and EHP rather than a single
     * map-wide 20-ship mega-division.
     */
    public static void populateSpatialContactClusters(
            List<ShipAPI> unassignedHulls,
            List<DivisionState> pool,
            BattleGroupState view,
            int side,
            String idPrefix,
            String namePrefix) {
        if (pool != null && view != null && view.divisions != null) {
            view.divisions.removeAll(pool);
        }
        if (unassignedHulls == null || unassignedHulls.isEmpty()) return;
        List<ShipAPI> remaining = new ArrayList<>(unassignedHulls);
        List<List<ShipAPI>> builtClusters = new ArrayList<>();
        List<DivisionArchetype> builtArchs = new ArrayList<>();

        while (!remaining.isEmpty()) {
            // Seed cluster with an existing pool flagship first so "Independent Contact 1" stays anchored to the
            // same ship/cluster across Fog-of-War flickers instead of teleporting whenever a heavier ship appears!
            int bestSeedIdx = -1;
            if (pool != null && !pool.isEmpty()) {
                for (int pIdx = 0, pLen = pool.size(); pIdx < pLen && bestSeedIdx < 0; pIdx++) {
                    DivisionState existing = pool.get(pIdx);
                    if (existing == null || existing.flagship == null) continue;
                    String prevLeadId = existing.flagship.getId();
                    if (prevLeadId == null) continue;
                    for (int i = 0; i < remaining.size(); i++) {
                        ShipAPI s = remaining.get(i);
                        if (s != null && prevLeadId.equals(s.getId())) {
                            bestSeedIdx = i;
                            break;
                        }
                    }
                }
            }
            if (bestSeedIdx < 0) {
                bestSeedIdx = 0;
                float bestFp = -1f;
                for (int i = 0; i < remaining.size(); i++) {
                    ShipAPI s = remaining.get(i);
                    float fp = BattlefieldFirepowerEvaluator.computeEffectiveShipCombatPower(s);
                    if (fp > bestFp) {
                        bestFp = fp;
                        bestSeedIdx = i;
                    }
                }
            }
            ShipAPI lead = remaining.remove(bestSeedIdx);
            List<ShipAPI> cluster = new ArrayList<>();
            cluster.add(lead);

            // Greedily add up to 4 nearest unassigned ships within 1200u * wScale of the seed ship
            float clusterMergeRadius = 1200f * CombatPhysicsProfile.getWeaponRangeScale(null);
            while (cluster.size() < 5 && !remaining.isEmpty()) {
                int nearestIdx = -1;
                float nearestDist = clusterMergeRadius;
                for (int i = 0; i < remaining.size(); i++) {
                    ShipAPI cand = remaining.get(i);
                    float dx = cand.getLocation().x - lead.getLocation().x;
                    float dy = cand.getLocation().y - lead.getLocation().y;
                    float d = (float) Math.sqrt(dx * dx + dy * dy);
                    if (d <= nearestDist) {
                        nearestDist = d;
                        nearestIdx = i;
                    }
                }
                if (nearestIdx < 0) break;
                cluster.add(remaining.remove(nearestIdx));
            }

            DivisionArchetype contactArch = DivisionArchetype.FRIGATE_DIVISION;
            if (lead.getHullSize() != null) {
                switch (lead.getHullSize()) {
                    case CAPITAL_SHIP:
                        contactArch = DivisionArchetype.BATTLESHIP_DIVISION;
                        break;
                    case CRUISER:
                        contactArch = DivisionArchetype.CRUISER_DIVISION;
                        break;
                    case DESTROYER:
                        contactArch = DivisionArchetype.DESTROYER_DIVISION;
                        break;
                    default:
                        contactArch = DivisionArchetype.FRIGATE_DIVISION;
                        break;
                }
            }
            builtClusters.add(cluster);
            builtArchs.add(contactArch);
        }

        int numClusters = builtClusters.size();
        DivisionState[] assignedDivs = new DivisionState[numClusters];
        java.util.Set<DivisionState> claimedPoolSlots = new java.util.HashSet<>();

        // Pass 1: Exact lead ship ID match against existing pool entries
        for (int cIdx = 0; cIdx < numClusters; cIdx++) {
            ShipAPI lead = builtClusters.get(cIdx).get(0);
            if (lead.getId() == null) continue;
            for (DivisionState existing : pool) {
                if (existing != null
                        && !claimedPoolSlots.contains(existing)
                        && !view.divisions.contains(existing)
                        && existing.flagship != null
                        && lead.getId().equals(existing.flagship.getId())) {
                    assignedDivs[cIdx] = existing;
                    claimedPoolSlots.add(existing);
                    break;
                }
            }
        }

        // Pass 2: Member overlap match (e.g., when a heavier ship joins a cluster and becomes the new seed,
        // or when the previous flagship died/left LoS while its wingmen remain in the cluster)
        for (int cIdx = 0; cIdx < numClusters; cIdx++) {
            if (assignedDivs[cIdx] != null) continue;
            List<ShipAPI> cluster = builtClusters.get(cIdx);
            DivisionState bestMatch = null;
            int bestScore = 0;
            for (DivisionState existing : pool) {
                if (existing == null || claimedPoolSlots.contains(existing) || view.divisions.contains(existing)) {
                    continue;
                }
                int score = 0;
                if (existing.flagship != null && cluster.contains(existing.flagship)) {
                    score += 100;
                }
                for (ShipAPI s : cluster) {
                    if (existing.members.contains(s)) {
                        score += 10;
                    }
                }
                if (score > bestScore) {
                    bestScore = score;
                    bestMatch = existing;
                }
            }
            if (bestMatch != null) {
                assignedDivs[cIdx] = bestMatch;
                claimedPoolSlots.add(bestMatch);
            }
        }

        // Pass 3: Reuse any remaining unclaimed pool slot (prevents pool slot leaks when clusters merge or die),
        // allocating a new slot ONLY when simultaneous active clusters exceed pool.size()
        for (int cIdx = 0; cIdx < numClusters; cIdx++) {
            if (assignedDivs[cIdx] == null) {
                for (DivisionState existing : pool) {
                    if (existing != null && !claimedPoolSlots.contains(existing) && !view.divisions.contains(existing)) {
                        assignedDivs[cIdx] = existing;
                        claimedPoolSlots.add(existing);
                        break;
                    }
                }
            }
            if (assignedDivs[cIdx] == null) {
                ShipAPI lead = builtClusters.get(cIdx).get(0);
                DivisionArchetype contactArch = builtArchs.get(cIdx);
                int num = pool.size() + 1;
                CommanderProfile dummyCmdr = new CommanderProfile(lead.getCaptain(), namePrefix + num);
                DivisionState created = new DivisionState(
                        idPrefix + num,
                        side,
                        90 + num,
                        contactArch,
                        namePrefix + num,
                        dummyCmdr);
                created.isAlliedDivision = (side == 0 && lead != null && lead.isAlly());
                pool.add(created);
                assignedDivs[cIdx] = created;
                claimedPoolSlots.add(created);
            }
        }

        for (int cIdx = 0; cIdx < numClusters; cIdx++) {
            List<ShipAPI> cluster = builtClusters.get(cIdx);
            ShipAPI lead = cluster.get(0);
            DivisionArchetype contactArch = builtArchs.get(cIdx);
            DivisionState contactDiv = assignedDivs[cIdx];
            contactDiv.archetype = contactArch;
            contactDiv.flagship = lead;
            contactDiv.members.clear();
            contactDiv.members.addAll(cluster);
            DivisionAutoFormer.recomputeDivisionCapabilities(contactDiv);
            for (ShipAPI s : cluster) {
                view.shipIdToDivision.put(s.getId(), contactDiv);
            }
            view.divisions.add(contactDiv);
        }
    }



    private void maintainPlayerHudStatus() {
        if (playerGroup == null || playerGroup.divisions.isEmpty()) {
            return;
        }
        ShipAPI playerShip = engine.getPlayerShip();
        if (playerShip == null || !playerShip.isAlive()) return;

        DivisionState playerDiv = playerGroup.shipIdToDivision.get(playerShip.getId());
        if (playerDiv != null) {
            String targetStr = "";
            if (playerDiv.targetEnemyDivision != null) {
                targetStr = " -> " + playerDiv.targetEnemyDivision.displayName;
            } else if (playerDiv.targetFriendlyDivision != null) {
                targetStr = " -> " + playerDiv.targetFriendlyDivision.displayName;
            }
            engine.maintainStatusForPlayerShip(
                    HUD_STATUS_KEY_DIV,
                    "graphics/icons/hullsys/targeting_feed.png",
                    playerDiv.displayName,
                    playerDiv.currentIntent.verbPhrase + targetStr,
                    false);
        }

        float now = engine.getTotalElapsedTime(false);
        if (DivisionOtcCommandManager.isOtcDisabled(playerGroup, now)) {
            float rem = DivisionOtcCommandManager.getOtcDisabledSecondsRemaining(playerGroup, now);
            engine.maintainStatusForPlayerShip(
                    HUD_STATUS_KEY_OTC,
                    "graphics/icons/hullsys/reserve_deployment.png",
                    "OTC DISRUPTED (FLAGSHIP LOST)",
                    String.format("Command channel restoring in %.0fs", rem),
                    true);
        } else {
            float safeRatio = (Float.isNaN(playerGroup.forceRatio) || Float.isInfinite(playerGroup.forceRatio))
                    ? 1.0f
                    : playerGroup.forceRatio;
            float safeEngPct = (Float.isNaN(playerGroup.smoothedEngagementLevel) || Float.isInfinite(playerGroup.smoothedEngagementLevel))
                    ? 0.0f
                    : (playerGroup.smoothedEngagementLevel * 100f);
            engine.maintainStatusForPlayerShip(
                    HUD_STATUS_KEY_OTC,
                    "graphics/icons/hullsys/reserve_deployment.png",
                    "OTC Phase: " + playerGroup.currentPhase.displayName,
                    String.format("Force Ratio %.2fx | Engaged %.0f%% | %d Divs",
                            safeRatio,
                            safeEngPct,
                            playerGroup.divisions.size()),
                    false);
        }
    }

    /**
     * Logs a structured one-line end-of-battle summary to starsector.log when combat concludes.
     */
    public void updateCachedBattleSummaryDp(CombatEngineAPI engine) {
        if (engine == null) return;
        try {
            List<ShipAPI> ships = engine.getShips();
            java.util.Set<String> presentShipIds = new java.util.HashSet<>();
            if (ships != null) {
                for (int i = 0, n = ships.size(); i < n; i++) {
                    ShipAPI s = ships.get(i);
                    if (s == null || s.isFighter() || s.isDrone() || s.isStationModule()) continue;
                    int owner = s.getOwner();
                    if (owner != 0 && owner != 1) continue;
                    String sid = s.getId();
                    if (sid == null) continue;
                    presentShipIds.add(sid);
                    float dp = resolveShipDeploymentPoints(s);
                    if (dp > 0f) {
                        seenShipDpById.put(sid, dp);
                    }
                    seenShipSideById.put(sid, owner);
                    if (s.isRetreating() || s.isDirectRetreat()) {
                        seenShipStateById.put(sid, 2);
                    } else if (!s.isAlive() || s.isHulk()) {
                        seenShipStateById.put(sid, 1);
                    } else {
                        Integer prev = seenShipStateById.get(sid);
                        if (prev == null || prev == 0) {
                            seenShipStateById.put(sid, 0);
                        }
                    }
                }
                if (!ships.isEmpty()) {
                    for (String sid : seenShipDpById.keySet()) {
                        if (!presentShipIds.contains(sid)) {
                            Integer prev = seenShipStateById.get(sid);
                            if (prev == null || prev == 0) {
                                seenShipStateById.put(sid, 1);
                            }
                        }
                    }
                }
            }
            float pDep = sumFleetMemberDp(engine, 0, "deployed");
            float pDes = sumFleetMemberDp(engine, 0, "destroyed");
            float pRet = sumFleetMemberDp(engine, 0, "retreated");
            float eDep = sumFleetMemberDp(engine, 1, "deployed");
            float eDes = sumFleetMemberDp(engine, 1, "destroyed");
            float eRet = sumFleetMemberDp(engine, 1, "retreated");

            float[] shipTallies = new float[6];
            for (java.util.Map.Entry<String, Float> entry : seenShipDpById.entrySet()) {
                String sid = entry.getKey();
                float dp = entry.getValue() != null ? entry.getValue() : 0f;
                Integer sideObj = seenShipSideById.get(sid);
                Integer stObj = seenShipStateById.get(sid);
                if (sideObj == null || stObj == null || dp <= 0f) continue;
                int base = (sideObj == 0) ? 0 : 3;
                shipTallies[base + stObj] += dp;
            }

            if ((pDep + pDes + pRet) > 0f) {
                cachedSummaryDp[0] = pDep;
                cachedSummaryDp[1] = pDes;
                cachedSummaryDp[2] = pRet;
            } else if ((shipTallies[0] + shipTallies[1] + shipTallies[2]) > 0f) {
                cachedSummaryDp[0] = shipTallies[0];
                cachedSummaryDp[1] = shipTallies[1];
                cachedSummaryDp[2] = shipTallies[2];
            }
            if ((eDep + eDes + eRet) > 0f) {
                cachedSummaryDp[3] = eDep;
                cachedSummaryDp[4] = eDes;
                cachedSummaryDp[5] = eRet;
            } else if ((shipTallies[3] + shipTallies[4] + shipTallies[5]) > 0f) {
                cachedSummaryDp[3] = shipTallies[3];
                cachedSummaryDp[4] = shipTallies[4];
                cachedSummaryDp[5] = shipTallies[5];
            }
        } catch (Throwable ignored) {
        }
    }

    public float[] getCachedSummaryDp() {
        return cachedSummaryDp;
    }

    private static float resolveShipDeploymentPoints(ShipAPI s) {
        if (s == null) return 0f;
        try {
            if (s.getFleetMember() != null) {
                float dp = resolveFleetMemberDp(s.getFleetMember());
                if (dp > 0f) return dp;
            }
            if (s.getHullSpec() != null && s.getHullSpec().getSuppliesToRecover() > 0f) {
                return s.getHullSpec().getSuppliesToRecover();
            }
        } catch (Throwable ignored) {
        }
        ShipAPI.HullSize hs = s.getHullSize();
        if (hs == ShipAPI.HullSize.CAPITAL_SHIP || s.isCapital()) return 40f;
        if (hs == ShipAPI.HullSize.CRUISER || s.isCruiser()) return 20f;
        if (hs == ShipAPI.HullSize.DESTROYER || s.isDestroyer()) return 10f;
        return 5f;
    }

    private static float resolveFleetMemberDp(com.fs.starfarer.api.fleet.FleetMemberAPI m) {
        if (m == null || m.isFighterWing()) return 0f;
        float dp = m.getDeploymentPointsCost();
        if (dp > 0f) return dp;
        if (m.getHullSpec() != null && m.getHullSpec().getSuppliesToRecover() > 0f) {
            return m.getHullSpec().getSuppliesToRecover();
        }
        return ShipCapabilityProfile.computeFleetMemberPhysicalStrength(m);
    }

    public static void logBattleSummary(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            BattleGroupState enemyGroup) {
        logBattleSummaryWithCache(engine, playerGroup, enemyGroup, null);
    }

    private String buildSpecAndPerfSummarySuffix() {
        int vetoes = 0;
        int rapidFlips = 0;
        BattleGroupState[] groups = new BattleGroupState[]{playerGroup, alliedAiGroup, enemyGroup};
        for (int g = 0; g < groups.length; g++) {
            BattleGroupState bg = groups[g];
            if (bg == null) continue;
            vetoes += bg.specOtcOrderVetoes;
            for (int i = 0, n = bg.divisions.size(); i < n; i++) {
                DivisionState d = bg.divisions.get(i);
                if (d != null) rapidFlips += d.rapidFlipAuditCount;
            }
        }
        // Spec 01 C2-INV-35: player-side frontage (L:D around the enemy, line extensions, saturations) vs enemy L:D
        int frontExt = 0;
        int frontSat = 0;
        // Spec 01 C2-INV-36/37: player/ally & symmetric enemy marginal-exchange telemetry
        int exPicks = 0;
        int exBad = 0;
        int exRuns = 0;
        int exRunsX = 0;
        int exHolds = 0;
        for (int g = 0; g < 2; g++) {
            BattleGroupState bg = (g == 0) ? playerGroup : alliedAiGroup;
            if (bg == null) continue;
            frontExt += bg.frontageExtensions;
            frontSat += bg.frontageSaturations;
            exPicks += bg.exchangePickSamples;
            exBad += bg.exchangeBadPickSamples;
            exRuns += bg.strikeRunsLaunched;
            exRunsX += bg.strikeRunsByExchange;
            exHolds += bg.bearingHolds;
        }
        int eExPicks = (enemyGroup != null) ? enemyGroup.exchangePickSamples : 0;
        int eExBad = (enemyGroup != null) ? enemyGroup.exchangeBadPickSamples : 0;
        int eExHolds = (enemyGroup != null) ? enemyGroup.bearingHolds : 0;
        float playerLd = (playerGroup != null && playerGroup.frontageLdSamples > 0)
                ? playerGroup.frontageLdSum / playerGroup.frontageLdSamples : 0f;
        float enemyLd = (enemyGroup != null && enemyGroup.frontageLdSamples > 0)
                ? enemyGroup.frontageLdSum / enemyGroup.frontageLdSamples : 0f;
        float avg60HzMs = (frame60HzCount > 0L) ? (frame60HzSumNs / (frame60HzCount * 1e6f)) : 0f;
        float maxFrameMs = frame60HzMaxNs / 1e6f;
        float peakEng = (musicController != null) ? musicController.getPeakBattleEngagementLevel() : 0f;
        boolean musicTrig = (musicController != null) && musicController.hasAnyCombatTrackTriggered();
        return String.format(
                java.util.Locale.ROOT,
                " | spec=[vetoes=%d, rapidFlips=%d] | frontage=[L:D=%.1f, ext=%d, sat=%d, enemyL:D=%.1f]"
                        + " | exchange=[badPicks=%.0f%%, strikeRuns=%d, byExchange=%d, bearingHolds=%d, enemyBadPicks=%.0f%%, enemyBearingHolds=%d]"
                        + " | perf=[avg60Hz=%.2fms, maxFrame=%.1fms] | music=[peakEng=%.2f, trig=%b]",
                vetoes, rapidFlips, playerLd, frontExt, frontSat, enemyLd,
                (exPicks > 0) ? (100f * exBad / exPicks) : 0f, exRuns, exRunsX, exHolds,
                (eExPicks > 0) ? (100f * eExBad / eExPicks) : 0f, eExHolds,
                avg60HzMs, maxFrameMs, peakEng, musicTrig);
    }

    public static void logBattleSummaryWithCache(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            BattleGroupState enemyGroup,
            float[] cachedDp) {
        logBattleSummaryWithCache(engine, playerGroup, enemyGroup, cachedDp, "");
    }

    /** Package-private helper allowing headless test harnesses to flush the active flight recorder directly. */
    public void flushFlightRecorderForSimTest(String outcome) {
        if (engine != null) {
            updateCachedBattleSummaryDp(engine);
        }
        float elapsed = engine != null ? engine.getTotalElapsedTime(false) : 0f;
        flightRecorder.flushOnBattleEnd(
                engine, playerGroup, enemyGroup, cachedSummaryDp,
                outcome != null ? outcome : "SIM_COMPLETE", elapsed, false);
    }

    public static String logBattleSummaryWithCache(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            BattleGroupState enemyGroup,
            float[] cachedDp,
            String extraSuffix) {
        if (engine == null) return "UNKNOWN";
        String resolvedOutcome = "DISENGAGE_OR_DRAW";
        try {
            float duration = engine.getTotalElapsedTime(false);
            int winSide = -1;
            try {
                winSide = engine.getWinningSideId();
            } catch (Throwable ignored) {
            }
            float pDeployedDp = sumFleetMemberDp(engine, 0, "deployed");
            float pDestroyedDp = sumFleetMemberDp(engine, 0, "destroyed");
            float pRetreatedDp = sumFleetMemberDp(engine, 0, "retreated");
            float eDeployedDp = sumFleetMemberDp(engine, 1, "deployed");
            float eDestroyedDp = sumFleetMemberDp(engine, 1, "destroyed");
            float eRetreatedDp = sumFleetMemberDp(engine, 1, "retreated");

            if (cachedDp != null && cachedDp.length >= 6) {
                if ((pDeployedDp + pDestroyedDp + pRetreatedDp) <= 0f) {
                    pDeployedDp = cachedDp[0];
                    pDestroyedDp = cachedDp[1];
                    pRetreatedDp = cachedDp[2];
                }
                if ((eDeployedDp + eDestroyedDp + eRetreatedDp) <= 0f) {
                    eDeployedDp = cachedDp[3];
                    eDestroyedDp = cachedDp[4];
                    eRetreatedDp = cachedDp[5];
                }
            }

            String outcome = (winSide == 0)
                    ? "PLAYER_VICTORY"
                    : (winSide == 1 ? "ENEMY_VICTORY" : (eDestroyedDp > pDestroyedDp ? "PLAYER_ADVANTAGE" : "DISENGAGE_OR_DRAW"));
            resolvedOutcome = outcome;
            String pAuth = (playerGroup != null && playerGroup.authority != null) ? playerGroup.authority.shortName : "Vanilla";
            boolean pConv = (playerGroup != null && playerGroup.useConvergence);
            String pForm = (playerGroup != null && playerGroup.activeFleetWideFormation != null)
                    ? playerGroup.activeFleetWideFormation.displayName
                    : "None";
            PermanentDivisionManager.OperationalTemplate sumTpl = (playerGroup != null)
                    ? playerGroup.resolveMatchingOperationalTemplate()
                    : null;
            String pConduct = (sumTpl != null)
                    ? sumTpl.shortName
                    : (playerGroup != null
                    ? ("Custom[" + playerGroup.operationalAnchor.name() + "/" + playerGroup.decisiveArm.name() + "]")
                    : "None");
            int pDivs = (playerGroup != null) ? playerGroup.divisions.size() : 0;
            int eDivs = (enemyGroup != null) ? enemyGroup.divisions.size() : 0;
            String eFaction = (enemyGroup != null && enemyGroup.factionId != null) ? enemyGroup.factionId : "unknown";

            String line = String.format(
                    java.util.Locale.ROOT,
                    "[DivisionAI] BATTLE SUMMARY: outcome=%s duration=%.1fs | Player(divs=%d, auth=%s, conduct=%s, conv=%b, form=%s, survDP=%.0f, lostDP=%.0f, retDP=%.0f) vs Enemy(faction=%s, divs=%d, survDP=%.0f, lostDP=%.0f, retDP=%.0f) tuning=%s%s",
                    outcome,
                    duration,
                    pDivs, pAuth, pConduct, pConv, pForm, pDeployedDp, pDestroyedDp, pRetreatedDp,
                    eFaction, eDivs, eDeployedDp, eDestroyedDp, eRetreatedDp,
                    DivisionTuning.TUNING_ID,
                    extraSuffix != null ? extraSuffix : "");
            if (DivisionAISettings.isDebugLoggingEnabled()) {
                LOG.info(line);
                if (DivisionCombatLog.simLogSink != null) {
                    DivisionCombatLog.simLogSink.add(line);
                }
            }
        } catch (Throwable t) {
            LOG.warn("[DivisionAI] Failed to emit battle summary: " + t);
        }
        return resolvedOutcome;
    }

    private static float sumFleetMemberDp(CombatEngineAPI engine, int side, String bucket) {
        if (engine == null) return 0f;
        try {
            CombatFleetManagerAPI fm = engine.getFleetManager(side);
            if (fm == null) return 0f;
            List<com.fs.starfarer.api.fleet.FleetMemberAPI> list = new java.util.ArrayList<>();
            if ("deployed".equals(bucket)) {
                if (fm.getDeployedCopy() != null) list.addAll(fm.getDeployedCopy());
            } else if ("destroyed".equals(bucket)) {
                if (fm.getDestroyedCopy() != null) list.addAll(fm.getDestroyedCopy());
                if (fm.getDisabledCopy() != null) {
                    for (com.fs.starfarer.api.fleet.FleetMemberAPI dm : fm.getDisabledCopy()) {
                        if (dm != null && !list.contains(dm)) {
                            list.add(dm);
                        }
                    }
                }
            } else if ("retreated".equals(bucket)) {
                if (fm.getRetreatedCopy() != null) list.addAll(fm.getRetreatedCopy());
            }
            float sum = 0f;
            for (com.fs.starfarer.api.fleet.FleetMemberAPI m : list) {
                if (m != null && !m.isFighterWing()) {
                    sum += resolveFleetMemberDp(m);
                }
            }
            return sum;
        } catch (Throwable ignored) {
            return 0f;
        }
    }
}
