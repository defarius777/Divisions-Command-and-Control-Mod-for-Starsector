package divisionai;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.SettingsAPI;
import com.fs.starfarer.api.characters.PersonAPI;
import com.fs.starfarer.api.combat.ArmorGridAPI;
import com.fs.starfarer.api.combat.BattleObjectiveAPI;
import com.fs.starfarer.api.combat.CombatEngineAPI;
import com.fs.starfarer.api.combat.FogOfWarAPI;
import com.fs.starfarer.api.combat.ShieldAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipSystemAPI;
import com.fs.starfarer.api.combat.ShipwideAIFlags;
import com.fs.starfarer.api.combat.ShipwideAIFlags.AIFlags;
import com.fs.starfarer.api.combat.WeaponAPI;
import com.fs.starfarer.api.combat.WeaponAPI.AIHints;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.BattlePhase;
import divisionai.DivisionModel.DivisionIntentType;
import divisionai.DivisionModel.DivisionState;
import divisionai.DivisionModel.OtcEngagementZone;
import divisionai.DivisionModel.OtcOrderType;
import divisionai.DivisionModel.StrikePlan;
import divisionai.PermanentDivisionManager.MultiDivisionSetpiece;
import divisionai.VoidstrikeCoordinator.VoidstrikeRecord;
import org.apache.log4j.Logger;
import org.lwjgl.util.vector.Vector2f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Zero-allocation in-combat 2D tactical flight recorder ({@code divai_enable_battle_flight_recorder}, default OFF).
 *
 * <p>Format v3 (v2 plus friendly line-of-fire occlusion on every in-range frame, active-only division orders and
 * division {@code localForceRatio}) records symmetric Side-0 and Side-1 C2 &amp; combat telemetry every {@code 0.50s} into pre-allocated
 * primitive arrays:
 * <ul>
 *   <li>Ship kinematics, gunnery firing state, {@code 70% OP} {@code mainBatteryBearingRange} ({@code C2-INV-11}),
 *       friendly line-of-fire (LOF) occlusion, firing-arc slew deficit, missile ammo permille, nearest-enemy range,
 *       officer personality, hull/armor/flux/hard-flux permilles, FoW visibility, and 60 Hz Captain vetoes.</li>
 *   <li>Division cohesion, intents, orders, formations, manual player Warroom command flags, and stations/waypoints.</li>
 *   <li>Symmetric Side-0 &amp; Side-1 OTC doctrine, {@code 1..K} two-horizon {@link OtcEngagementZone}s, bilateral
 *       {@link StrikePlan}s, active {@link VoidstrikeRecord} strike-craft packages, OTC disruption/succession flags,
 *       player Command Points, and undeployed reserve queues.</li>
 * </ul>
 * Flushes once on battle completion via {@link SettingsAPI#writeTextFileToCommon} (100% compliant with Starsector's
 * {@code ScriptClassLoader} sandbox, chunked below {@code 880,000} chars across a rolling 20-battle ring), or directly
 * in memory via {@link #buildInMemoryPayload} for 100-battle headless tournament statistical cohorts.
 */
public final class BattleFlightRecorder {

    private static final Logger LOG = Logger.getLogger(BattleFlightRecorder.class);

    public static final int FORMAT_VERSION = 3;
    public static final String COMMON_DIR = "division_ai_replays";
    public static final String MANIFEST_PATH = COMMON_DIR + "/manifest";
    public static final int MAX_ROLLING_SLOTS = 20;
    public static final int MAX_CHUNK_CHARS = 880000;

    public static final float BASE_SAMPLE_INTERVAL_SEC = 0.50f;
    public static final int MAX_RECORDED_SHIPS = 320;
    public static final int MAX_RECORDED_DIVS = 64;
    public static final int MAX_RECORDED_OBJS = 16;
    public static final int MAX_RECORDED_ZONES = OtcEngagementZone.MAX_ZONES;
    public static final int MAX_RECORDED_STRIKES = 2;
    public static final int MAX_RECORDED_VOIDSTRIKES = 12;
    public static final int MAX_FRAMES = 1440; // 12 minutes at 0.5s; auto-compacts 2:1 in place for marathon battles
    public static final int MAX_EVENTS = 2048;

    // Per-ship status bitmask flags (stored in 32-bit int[] shipFlagsSamples)
    public static final int SHIP_FLAG_ALIVE = 1;
    public static final int SHIP_FLAG_FIRING = 1 << 1;
    public static final int SHIP_FLAG_OVERLOADED = 1 << 2;
    public static final int SHIP_FLAG_VENTING = 1 << 3;
    public static final int SHIP_FLAG_SHIELD_ON = 1 << 4;
    public static final int SHIP_FLAG_SYSTEM_ACTIVE = 1 << 5;
    public static final int SHIP_FLAG_VIS_TO_P0 = 1 << 6;
    public static final int SHIP_FLAG_VIS_TO_P1 = 1 << 7;
    public static final int SHIP_FLAG_STRAGGLER = 1 << 8;
    public static final int SHIP_FLAG_ENEMY_IN_RANGE = 1 << 9;
    public static final int SHIP_FLAG_MOBILITY_VETO = 1 << 10;
    public static final int SHIP_FLAG_VENT_VETO = 1 << 11;
    public static final int SHIP_FLAG_BACKING_OFF = 1 << 12;
    public static final int SHIP_FLAG_RETREATING = 1 << 13;
    // v2 forensic gunnery & command attribution flags
    public static final int SHIP_FLAG_IN_BEARING_RANGE = 1 << 14;
    public static final int SHIP_FLAG_FRIENDLY_LOF_OCCLUDED = 1 << 15;
    public static final int SHIP_FLAG_OUT_OF_ARC = 1 << 16;
    public static final int SHIP_FLAG_PLAYER_DIRECT_ORDER = 1 << 17;
    // Spec 01 C2-INV-16: the captain holds a survival break-off (time to death vs time to get clear)
    public static final int SHIP_FLAG_CAPTAIN_BREAK_OFF = 1 << 18;
    // Spec 01 C2-INV-36/37: the captain holds outside a ruinous enemy warship's direct-fire bearing reach
    public static final int SHIP_FLAG_BEARING_HOLD = 1 << 19;

    // Per-division status bitmask flags (v2)
    public static final int DIV_FLAG_PLAYER_ORDER = 1;
    public static final int DIV_FLAG_MAIN_EFFORT = 1 << 1;
    public static final int DIV_FLAG_OVERKILLED_TGT = 1 << 2;
    public static final int DIV_FLAG_CRUSHED_STRIKE = 1 << 3;
    public static final int DIV_FLAG_REFUSED_SCREEN = 1 << 4;
    public static final int DIV_FLAG_NEGATION_VETO = 1 << 5;

    // Zone status bitmask flags
    public static final int ZONE_FLAG_VANGUARD_TRAP = 1;
    public static final int ZONE_FLAG_HAS_OBJECTIVE = 1 << 1;
    public static final int ZONE_FLAG_EXPOSED_PORT = 1 << 2;
    public static final int ZONE_FLAG_EXPOSED_STBD = 1 << 3;

    // Frame OTC status bitmask flags (v2)
    public static final int OTC_FLAG_PLAYER_DISRUPTED = 1;
    public static final int OTC_FLAG_ENEMY_DISRUPTED = 1 << 1;
    public static final int OTC_FLAG_PLAYER_FEIGNED_RETREAT = 1 << 2;
    public static final int OTC_FLAG_ENEMY_FEIGNED_RETREAT = 1 << 3;
    public static final int OTC_FLAG_PLAYER_TRADE_SPACE = 1 << 4;
    public static final int OTC_FLAG_ENEMY_TRADE_SPACE = 1 << 5;

    // Voidstrike package bitmask flags (v2)
    public static final int VS_FLAG_RECRUITMENT_CLOSED = 1;
    public static final int VS_FLAG_COHESION_ACHIEVED = 1 << 1;
    public static final int VS_FLAG_REACHED_TARGET = 1 << 2;
    public static final int VS_FLAG_MULTI_DIVISION = 1 << 3;
    public static final int VS_FLAG_EMERGENCY_RECALL = 1 << 4;
    public static final int VS_FLAG_VISIBLE_TO_PLAYER = 1 << 5;

    private static final int SHIP_STRIDE = 13; // [x/2, y/2, vx, vy, facing, hullPm, armorPm, fluxPm, hardFluxPm, tgtShipIdx, divIdx, missileAmmoPm, nearestEnemyDist/2]
    private static final int DIV_STRIDE = 18;  // [alive, intent, activeOrder, form, cx/2, cy/2, sx/2, sy/2, wx/2, wy/2, spread, limit, fluxPm, tsfX10, tgtDivIdx, standoff, divFlags, localForceRatioX100]
    private static final int ZONE_STRIDE = 11; // [persistentId, titleIdx, cx/2, cy/2, radius, fNowX10, f15sX10, hNowX10, h15sX10, mainEtaDeciSec, flags]
    private static final int STRIKE_STRIDE = 8; // [side, setpieceOrd, tgtDivIdx, committed01, participants, ax/2, ay/2, ttcDeciSec]
    private static final int VS_STRIDE = 12;    // [side, vsNum, cx/2, cy/2, stage, liveFighters, peakFighters, armedBombers, initBombers, tgtDivIdx, tgtShipIdx, flags]

    private static BattleFlightRecorder activeRecorder = null;

    /** Latest flushed NDJSON payload kept in memory when requested by headless unit tests. */
    public static boolean captureInMemoryForTests = false;
    private static String lastFlushedReplayPayload = null;

    public static String getLastFlushedReplayPayload() {
        return lastFlushedReplayPayload;
    }

    public static void clearLastFlushedReplayPayload() {
        lastFlushedReplayPayload = null;
    }

    public static void setActiveRecorder(BattleFlightRecorder recorder) {
        activeRecorder = recorder;
    }

    public static void recordActiveEvent(float now, String message) {
        BattleFlightRecorder rec = activeRecorder;
        if (rec != null && rec.buffersAllocated && !rec.flushed && message != null) {
            rec.recordEventInternal(now, message);
        }
    }

    private boolean buffersAllocated = false;
    private boolean flushed = false;
    private boolean forceEnabledForHarness = false;
    private float sampleIntervalSec = BASE_SAMPLE_INTERVAL_SEC;
    private float nextSampleAtSec = 0f;
    // Map span and weapon range scale are read while combat is live. A battle closed through the campaign transition
    // (Claim Victory / Pursue / clean disengage) is flushed after the engine is torn down, so serialization must never
    // query the engine (C2-INV-23).
    private float liveMapWidth = 18000f;
    private float liveMapHeight = 18000f;
    private float liveWeaponRangeScale = 1f;
    private boolean liveBattleMetaCaptured = false;
    private int frameCount = 0;

    // Ship registry
    private int shipCount = 0;
    private IdentityHashMap<ShipAPI, Integer> shipIndexByRef;
    private Map<String, Integer> shipIndexById;
    private String[] shipId;
    private String[] shipHullId;
    private String[] shipName;
    private String[] shipHullSize;
    private String[] shipOfficerPers;
    private int[] shipSide;
    private boolean[] shipIsAlly;
    private float[] shipDp;
    private float[] shipMaxHp;
    private float[] shipMaxFlux;
    private float[] shipMaxSpeed;
    private float[] shipMainRange;
    private float[] shipBearingRange;
    private float[] shipMinRange;
    private float[] shipPrimaryArcDeg;
    private float[] shipPrimaryArcCenterDeg;
    private float[] shipColRad;
    private float[] shipTsfPower;
    private int[] shipInitialDivIdx;
    private ShipAPI[] registeredShipRefs;

    // Division registry
    private int divCount = 0;
    private IdentityHashMap<DivisionState, Integer> divIndexByRef;
    private String[] divId;
    private String[] divName;
    private String[] divArchetype;
    private String[] divCommanderPers;
    private int[] divSide;
    private boolean[] divIsAlliedAi;
    private boolean[] divIsReserve;
    private DivisionState[] registeredDivRefs;

    // Objective registry
    private int objCount = 0;
    private IdentityHashMap<BattleObjectiveAPI, Integer> objIndexByRef;
    private String[] objType;
    private float[] objX;
    private float[] objY;
    private BattleObjectiveAPI[] registeredObjRefs;

    // Zone title dictionary
    private List<String> zoneTitleDict;
    private Map<String, Integer> zoneTitleIdxMap;

    // Per-frame headers
    private float[] frameTime;
    private short[] framePlayerPhaseOrd;
    private short[] frameEnemyPhaseOrd;
    private short[] framePlayerSetpieceOrd;
    private short[] frameEnemySetpieceOrd;
    private short[] framePlayerFormOrd;
    private short[] frameEnemyFormOrd;
    private short[] framePlayerCp;
    private short[] frameOtcFlags;
    private short[] framePlayerUndeployedCnt;
    private short[] framePlayerReserveTsfX10;
    private short[] frameEnemyUndeployedCnt;
    private short[] frameEnemyReserveTsfX10;
    private int[] frameC2MaxUs;
    private int[] frame60HzAvgUs;
    private byte[] frameZoneCount;
    private byte[] frameEnemyZoneCount;
    private byte[] frameStrikeCount;
    private byte[] frameVoidstrikeCount;
    private byte[] frameObjOwners; // MAX_FRAMES * MAX_RECORDED_OBJS (-1, 0, 1)

    // Flat primitive sample rings
    private short[] shipSamples;      // MAX_FRAMES * MAX_RECORDED_SHIPS * SHIP_STRIDE
    private int[] shipFlagsSamples;   // MAX_FRAMES * MAX_RECORDED_SHIPS
    private short[] divSamples;       // MAX_FRAMES * MAX_RECORDED_DIVS * DIV_STRIDE
    private short[] zoneSamples;      // MAX_FRAMES * MAX_RECORDED_ZONES * ZONE_STRIDE (Side 0)
    private short[] enemyZoneSamples; // MAX_FRAMES * MAX_RECORDED_ZONES * ZONE_STRIDE (Side 1)
    private short[] strikeSamples;    // MAX_FRAMES * MAX_RECORDED_STRIKES * STRIKE_STRIDE
    private short[] voidstrikeSamples;// MAX_FRAMES * MAX_RECORDED_VOIDSTRIKES * VS_STRIDE

    // Scratch lookup populated at start of each 0.5s sample: shipIdx -> current divIdx / playerOrder flag
    private short[] scratchShipDivIdx;
    private boolean[] scratchShipDirectPlayerOrder;
    private float[] scratchDivSpreadLimit;
    private float[] scratchDivCx;
    private float[] scratchDivCy;

    // Discrete C2 event log
    private int eventCount = 0;
    private float[] eventTimes;
    private String[] eventTexts;

    public void setForceEnabledForHarness(boolean forceEnabled) {
        this.forceEnabledForHarness = forceEnabled;
    }

    public int getRecordedFrameCount() {
        return frameCount;
    }

    public int getRecordedShipCount() {
        return shipCount;
    }

    public void reset() {
        this.flushed = false;
        this.sampleIntervalSec = BASE_SAMPLE_INTERVAL_SEC;
        this.nextSampleAtSec = 0f;
        this.liveMapWidth = 18000f;
        this.liveMapHeight = 18000f;
        this.liveWeaponRangeScale = 1f;
        this.liveBattleMetaCaptured = false;
        this.frameCount = 0;
        this.shipCount = 0;
        this.divCount = 0;
        this.objCount = 0;
        this.eventCount = 0;
        if (buffersAllocated) {
            shipIndexByRef.clear();
            shipIndexById.clear();
            divIndexByRef.clear();
            objIndexByRef.clear();
            zoneTitleDict.clear();
            zoneTitleIdxMap.clear();
            Arrays.fill(registeredShipRefs, null);
            Arrays.fill(registeredDivRefs, null);
            Arrays.fill(registeredObjRefs, null);
            Arrays.fill(eventTexts, null);
        }
    }

    /** Reads the engine-derived replay metadata while combat is live (see {@link #liveMapWidth}). */
    private void captureLiveBattleMeta(CombatEngineAPI engine) {
        try {
            float w = engine.getMapWidth();
            float h = engine.getMapHeight();
            if (w > 0f && h > 0f) {
                liveMapWidth = w;
                liveMapHeight = h;
            }
            liveWeaponRangeScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
            liveBattleMetaCaptured = true;
        } catch (Throwable ignored) {
            // Keep the values from the last frame that could read them
        }
    }

    private void ensureAllocated() {
        if (buffersAllocated) return;
        buffersAllocated = true;

        shipIndexByRef = new IdentityHashMap<ShipAPI, Integer>(256);
        shipIndexById = new HashMap<String, Integer>(256);
        shipId = new String[MAX_RECORDED_SHIPS];
        shipHullId = new String[MAX_RECORDED_SHIPS];
        shipName = new String[MAX_RECORDED_SHIPS];
        shipHullSize = new String[MAX_RECORDED_SHIPS];
        shipOfficerPers = new String[MAX_RECORDED_SHIPS];
        shipSide = new int[MAX_RECORDED_SHIPS];
        shipIsAlly = new boolean[MAX_RECORDED_SHIPS];
        shipDp = new float[MAX_RECORDED_SHIPS];
        shipMaxHp = new float[MAX_RECORDED_SHIPS];
        shipMaxFlux = new float[MAX_RECORDED_SHIPS];
        shipMaxSpeed = new float[MAX_RECORDED_SHIPS];
        shipMainRange = new float[MAX_RECORDED_SHIPS];
        shipBearingRange = new float[MAX_RECORDED_SHIPS];
        shipMinRange = new float[MAX_RECORDED_SHIPS];
        shipPrimaryArcDeg = new float[MAX_RECORDED_SHIPS];
        shipPrimaryArcCenterDeg = new float[MAX_RECORDED_SHIPS];
        shipColRad = new float[MAX_RECORDED_SHIPS];
        shipTsfPower = new float[MAX_RECORDED_SHIPS];
        shipInitialDivIdx = new int[MAX_RECORDED_SHIPS];
        registeredShipRefs = new ShipAPI[MAX_RECORDED_SHIPS];

        divIndexByRef = new IdentityHashMap<DivisionState, Integer>(64);
        divId = new String[MAX_RECORDED_DIVS];
        divName = new String[MAX_RECORDED_DIVS];
        divArchetype = new String[MAX_RECORDED_DIVS];
        divCommanderPers = new String[MAX_RECORDED_DIVS];
        divSide = new int[MAX_RECORDED_DIVS];
        divIsAlliedAi = new boolean[MAX_RECORDED_DIVS];
        divIsReserve = new boolean[MAX_RECORDED_DIVS];
        registeredDivRefs = new DivisionState[MAX_RECORDED_DIVS];

        objIndexByRef = new IdentityHashMap<BattleObjectiveAPI, Integer>(16);
        objType = new String[MAX_RECORDED_OBJS];
        objX = new float[MAX_RECORDED_OBJS];
        objY = new float[MAX_RECORDED_OBJS];
        registeredObjRefs = new BattleObjectiveAPI[MAX_RECORDED_OBJS];

        zoneTitleDict = new ArrayList<String>(24);
        zoneTitleIdxMap = new HashMap<String, Integer>(24);

        frameTime = new float[MAX_FRAMES];
        framePlayerPhaseOrd = new short[MAX_FRAMES];
        frameEnemyPhaseOrd = new short[MAX_FRAMES];
        framePlayerSetpieceOrd = new short[MAX_FRAMES];
        frameEnemySetpieceOrd = new short[MAX_FRAMES];
        framePlayerFormOrd = new short[MAX_FRAMES];
        frameEnemyFormOrd = new short[MAX_FRAMES];
        framePlayerCp = new short[MAX_FRAMES];
        frameOtcFlags = new short[MAX_FRAMES];
        framePlayerUndeployedCnt = new short[MAX_FRAMES];
        framePlayerReserveTsfX10 = new short[MAX_FRAMES];
        frameEnemyUndeployedCnt = new short[MAX_FRAMES];
        frameEnemyReserveTsfX10 = new short[MAX_FRAMES];
        frameC2MaxUs = new int[MAX_FRAMES];
        frame60HzAvgUs = new int[MAX_FRAMES];
        frameZoneCount = new byte[MAX_FRAMES];
        frameEnemyZoneCount = new byte[MAX_FRAMES];
        frameStrikeCount = new byte[MAX_FRAMES];
        frameVoidstrikeCount = new byte[MAX_FRAMES];
        frameObjOwners = new byte[MAX_FRAMES * MAX_RECORDED_OBJS];

        shipSamples = new short[MAX_FRAMES * MAX_RECORDED_SHIPS * SHIP_STRIDE];
        shipFlagsSamples = new int[MAX_FRAMES * MAX_RECORDED_SHIPS];
        divSamples = new short[MAX_FRAMES * MAX_RECORDED_DIVS * DIV_STRIDE];
        zoneSamples = new short[MAX_FRAMES * MAX_RECORDED_ZONES * ZONE_STRIDE];
        enemyZoneSamples = new short[MAX_FRAMES * MAX_RECORDED_ZONES * ZONE_STRIDE];
        strikeSamples = new short[MAX_FRAMES * MAX_RECORDED_STRIKES * STRIKE_STRIDE];
        voidstrikeSamples = new short[MAX_FRAMES * MAX_RECORDED_VOIDSTRIKES * VS_STRIDE];

        scratchShipDivIdx = new short[MAX_RECORDED_SHIPS];
        scratchShipDirectPlayerOrder = new boolean[MAX_RECORDED_SHIPS];
        scratchDivSpreadLimit = new float[MAX_RECORDED_DIVS];
        scratchDivCx = new float[MAX_RECORDED_DIVS];
        scratchDivCy = new float[MAX_RECORDED_DIVS];

        eventTimes = new float[MAX_EVENTS];
        eventTexts = new String[MAX_EVENTS];
    }

    private void recordEventInternal(float now, String text) {
        if (eventCount >= MAX_EVENTS) return;
        eventTimes[eventCount] = Math.max(0f, now);
        eventTexts[eventCount] = text;
        eventCount++;
    }

    public void sampleIfDue(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            BattleGroupState alliedAiGroup,
            BattleGroupState enemyGroup,
            float now,
            long c2StageMaxFrameNs,
            long frame60HzAvgNs,
            boolean allowHeadlessEngine) {
        if (flushed || engine == null) {
            return;
        }
        if (!forceEnabledForHarness && !DivisionAISettings.isBattleFlightRecorderEnabled()) {
            return;
        }
        if (!allowHeadlessEngine && !BattlefieldFirepowerEvaluator.isRealCombatEngine(engine)) {
            return;
        }
        if (now + 0.0001f < nextSampleAtSec && frameCount > 0) {
            return;
        }
        ensureAllocated();
        if (frameCount >= MAX_FRAMES) {
            compactFramesTwoToOneInPlace();
        }
        nextSampleAtSec = now + sampleIntervalSec;
        captureLiveBattleMeta(engine);

        int f = frameCount;
        frameTime[f] = now;
        framePlayerPhaseOrd[f] = (short) ((playerGroup != null && playerGroup.currentPhase != null)
                ? playerGroup.currentPhase.ordinal() : -1);
        frameEnemyPhaseOrd[f] = (short) ((enemyGroup != null && enemyGroup.currentPhase != null)
                ? enemyGroup.currentPhase.ordinal() : -1);
        framePlayerSetpieceOrd[f] = (short) ((playerGroup != null && playerGroup.activeMultiDivisionSetpiece != null)
                ? playerGroup.activeMultiDivisionSetpiece.ordinal() : -1);
        frameEnemySetpieceOrd[f] = (short) ((enemyGroup != null && enemyGroup.activeMultiDivisionSetpiece != null)
                ? enemyGroup.activeMultiDivisionSetpiece.ordinal() : -1);
        framePlayerFormOrd[f] = (short) ((playerGroup != null && playerGroup.activeFleetWideFormation != null)
                ? playerGroup.activeFleetWideFormation.ordinal() : -1);
        frameEnemyFormOrd[f] = (short) ((enemyGroup != null && enemyGroup.activeFleetWideFormation != null)
                ? enemyGroup.activeFleetWideFormation.ordinal() : -1);
        framePlayerCp[f] = clampShort(DivisionOtcCommandManager.getPlayerCommandPointsLeft(engine));

        int otcFlags = 0;
        if (playerGroup != null) {
            if (playerGroup.otcDisabledUntilTime > now || playerGroup.otcDisabledWarningActive) {
                otcFlags |= OTC_FLAG_PLAYER_DISRUPTED;
            }
            if (playerGroup.fleetFeignedRetreatActive) otcFlags |= OTC_FLAG_PLAYER_FEIGNED_RETREAT;
            if (playerGroup.fleetTradeSpaceActive) otcFlags |= OTC_FLAG_PLAYER_TRADE_SPACE;
            frameEnemyUndeployedCnt[f] = clampShort(playerGroup.enemyUndeployedReserveCount);
            frameEnemyReserveTsfX10[f] = clampShort(Math.round(playerGroup.enemyUndeployedReserveTsf * 10f));
        } else {
            frameEnemyUndeployedCnt[f] = 0;
            frameEnemyReserveTsfX10[f] = 0;
        }
        if (enemyGroup != null) {
            if (enemyGroup.otcDisabledUntilTime > now || enemyGroup.otcDisabledWarningActive) {
                otcFlags |= OTC_FLAG_ENEMY_DISRUPTED;
            }
            if (enemyGroup.fleetFeignedRetreatActive) otcFlags |= OTC_FLAG_ENEMY_FEIGNED_RETREAT;
            if (enemyGroup.fleetTradeSpaceActive) otcFlags |= OTC_FLAG_ENEMY_TRADE_SPACE;
            framePlayerUndeployedCnt[f] = clampShort(enemyGroup.enemyUndeployedReserveCount);
            framePlayerReserveTsfX10[f] = clampShort(Math.round(enemyGroup.enemyUndeployedReserveTsf * 10f));
        } else {
            framePlayerUndeployedCnt[f] = 0;
            framePlayerReserveTsfX10[f] = 0;
        }
        frameOtcFlags[f] = (short) otcFlags;

        frameC2MaxUs[f] = (int) Math.min(Integer.MAX_VALUE, c2StageMaxFrameNs / 1000L);
        frame60HzAvgUs[f] = (int) Math.min(Integer.MAX_VALUE, frame60HzAvgNs / 1000L);

        // 1. Register objectives and record owners
        int objFrameBase = f * MAX_RECORDED_OBJS;
        Arrays.fill(frameObjOwners, objFrameBase, objFrameBase + MAX_RECORDED_OBJS, (byte) -2);
        List<BattleObjectiveAPI> objs = engine.getObjectives();
        if (objs != null) {
            for (int i = 0, n = objs.size(); i < n; i++) {
                BattleObjectiveAPI obj = objs.get(i);
                if (obj == null) continue;
                int oi = getOrRegisterObjective(obj);
                if (oi >= 0) {
                    int owner = obj.getOwner();
                    frameObjOwners[objFrameBase + oi] = (byte) ((owner == 0 || owner == 1) ? owner : -1);
                }
            }
        }

        // 2. Register divisions across all groups and initialize frame division rows as dead/empty
        int divFrameBase = f * MAX_RECORDED_DIVS * DIV_STRIDE;
        for (int di = 0; di < MAX_RECORDED_DIVS; di++) {
            divSamples[divFrameBase + di * DIV_STRIDE] = 0; // aliveCount = 0
        }
        Arrays.fill(scratchShipDivIdx, (short) -1);
        Arrays.fill(scratchShipDirectPlayerOrder, false);

        registerGroupDivisions(playerGroup, false);
        registerGroupDivisions(alliedAiGroup, true);
        registerGroupDivisions(enemyGroup, false);

        // Second pass over registered divisions so targetDivision indices resolve cleanly
        recordGroupDivisionFrameSamples(playerGroup, f, now);
        recordGroupDivisionFrameSamples(alliedAiGroup, f, now);
        recordGroupDivisionFrameSamples(enemyGroup, f, now);

        // 3. Register all combat hulls currently on field and initialize ship frame slots to not-present
        int shipFrameBase = f * MAX_RECORDED_SHIPS * SHIP_STRIDE;
        int shipFlagBase = f * MAX_RECORDED_SHIPS;
        for (int si = 0; si < MAX_RECORDED_SHIPS; si++) {
            shipSamples[shipFrameBase + si * SHIP_STRIDE + 5] = -1; // hullPermille = -1 -> absent/dead
            shipFlagsSamples[shipFlagBase + si] = 0;
        }

        List<ShipAPI> liveShips = engine.getShips();
        ShipAPI playerManualShip = engine.getPlayerShip();
        boolean playerAutopilot = !OtcAI.isPlayerManuallyPiloting(engine, playerManualShip);
        if (liveShips != null) {
            for (int i = 0, n = liveShips.size(); i < n; i++) {
                ShipAPI s = liveShips.get(i);
                if (s == null || s.isFighter() || s.isStationModule()) continue;
                int owner = s.getOwner();
                if (owner != 0 && owner != 1) continue;
                getOrRegisterShip(s);
            }

            FogOfWarAPI fow0 = engine.getFogOfWar(0);
            FogOfWarAPI fow1 = engine.getFogOfWar(1);

            for (int i = 0, n = liveShips.size(); i < n; i++) {
                ShipAPI s = liveShips.get(i);
                if (s == null || s.isFighter() || s.isStationModule()) continue;
                Integer sIdxObj = shipIndexByRef.get(s);
                if (sIdxObj == null) continue;
                int si = sIdxObj.intValue();
                int base = shipFrameBase + si * SHIP_STRIDE;

                Vector2f loc = s.getLocation();
                Vector2f vel = s.getVelocity();
                float sx = loc != null ? loc.x : 0f;
                float sy = loc != null ? loc.y : 0f;
                float vx = vel != null ? vel.x : 0f;
                float vy = vel != null ? vel.y : 0f;
                float facing = normalizeAngleDeg(s.getFacing());

                boolean alive = s.isAlive() && !s.isHulk();
                shipSamples[base] = clampShort(Math.round(sx * 0.5f));
                shipSamples[base + 1] = clampShort(Math.round(sy * 0.5f));
                shipSamples[base + 2] = clampShort(Math.round(vx));
                shipSamples[base + 3] = clampShort(Math.round(vy));
                shipSamples[base + 4] = clampShort(Math.round(facing));
                shipSamples[base + 5] = alive ? clampPermille(s.getHullLevel()) : (short) 0;
                shipSamples[base + 6] = alive ? sampleArmorPermille(s) : (short) 0;
                shipSamples[base + 7] = clampPermille(s.getFluxLevel());
                float maxFlx = Math.max(1f, s.getMaxFlux());
                float hardFlx = s.getFluxTracker() != null ? (s.getFluxTracker().getHardFlux() / maxFlx) : 0f;
                shipSamples[base + 8] = clampPermille(hardFlx);

                int tgtIdx = -1;
                ShipAPI shipTgt = s.getShipTarget();
                if (shipTgt != null) {
                    Integer tObj = shipIndexByRef.get(shipTgt);
                    if (tObj != null) tgtIdx = tObj.intValue();
                }
                shipSamples[base + 9] = (short) tgtIdx;
                short di = scratchShipDivIdx[si];
                shipSamples[base + 10] = di;
                shipSamples[base + 11] = alive ? sampleMissileAmmoPermille(s) : (short) -1;

                int flags = 0;
                float nearestEnemyCenterDist = 32000f;
                if (alive) {
                    flags |= SHIP_FLAG_ALIVE;
                    boolean isFiring = isShipFiringPrimaryOrOffense(s);
                    if (isFiring) {
                        flags |= SHIP_FLAG_FIRING;
                    }
                    if (s.getFluxTracker() != null) {
                        if (s.getFluxTracker().isOverloaded()) flags |= SHIP_FLAG_OVERLOADED;
                        if (s.getFluxTracker().isVenting()) flags |= SHIP_FLAG_VENTING;
                    }
                    ShieldAPI sh = s.getShield();
                    if ((sh != null && sh.isOn()) || s.isPhased()) {
                        flags |= SHIP_FLAG_SHIELD_ON;
                    }
                    ShipSystemAPI sys = s.getSystem();
                    if (sys != null && (sys.isActive() || sys.isChargeup())) {
                        flags |= SHIP_FLAG_SYSTEM_ACTIVE;
                    }
                    if (s.getOwner() == 0 || fow0 == null || fow0.isVisible(s)) {
                        flags |= SHIP_FLAG_VIS_TO_P0;
                    }
                    if (s.getOwner() == 1 || fow1 == null || fow1.isVisible(s)) {
                        flags |= SHIP_FLAG_VIS_TO_P1;
                    }
                    if (di >= 0 && di < MAX_RECORDED_DIVS) {
                        float lim = Math.max(320f, scratchDivSpreadLimit[di]);
                        float ddx = sx - scratchDivCx[di];
                        float ddy = sy - scratchDivCy[di];
                        if (ddx * ddx + ddy * ddy > (lim * 1.35f) * (lim * 1.35f)) {
                            flags |= SHIP_FLAG_STRAGGLER;
                        }
                    }

                    // Gunnery range, 70% OP bearing range, friendly LOF occlusion, and firing-arc diagnostics
                    FogOfWarAPI myFow = s.getOwner() == 0 ? fow0 : fow1;
                    float mainR = Math.max(450f, shipMainRange[si]);
                    float bearR = Math.max(350f, shipBearingRange[si]);
                    float selfRad = Math.max(20f, shipColRad[si]);
                    ShipAPI refEnemy = findReferenceVisibleEnemy(liveShips, s, shipTgt, sx, sy, myFow);
                    if (refEnemy != null && refEnemy.getLocation() != null) {
                        Vector2f el = refEnemy.getLocation();
                        float edx = el.x - sx;
                        float edy = el.y - sy;
                        float centerDist = (float) Math.sqrt(edx * edx + edy * edy);
                        nearestEnemyCenterDist = centerDist;
                        float pad = selfRad + Math.max(20f, refEnemy.getCollisionRadius()) * 0.5f;
                        if (centerDist <= mainR * 1.05f + pad) {
                            flags |= SHIP_FLAG_ENEMY_IN_RANGE;
                            if (centerDist <= bearR * 1.04f + pad) {
                                flags |= SHIP_FLAG_IN_BEARING_RANGE;
                            }
                            // v3: occlusion on every in-range frame, firing or not, so the analyzer can compare how often
                            // a ship fires with a friendly hull in its line of fire against how often it fires with a clear line
                            if (isFriendlyBlockingLineOfFire(liveShips, s, sx, sy, el.x, el.y, centerDist)) {
                                flags |= SHIP_FLAG_FRIENDLY_LOF_OCCLUDED;
                            }
                            if (!isFiring) {
                                float arcHalf = shipPrimaryArcDeg[si] * 0.5f;
                                if (arcHalf < 175f && centerDist > 1f) {
                                    float brg = (float) Math.toDegrees(Math.atan2(edy, edx));
                                    float mountWorldDeg = normalizeAngleDeg(facing + shipPrimaryArcCenterDeg[si]);
                                    float diff = Math.abs(normalizeAngleDeg(brg - mountWorldDeg));
                                    if (diff > arcHalf + 6f) {
                                        flags |= SHIP_FLAG_OUT_OF_ARC;
                                    }
                                }
                            }
                        }
                    }

                    float vetoWin = sampleIntervalSec + 0.08f;
                    if (ShipCaptainAI.hadRecentMobilityVeto(s, now, vetoWin)) {
                        flags |= SHIP_FLAG_MOBILITY_VETO;
                    }
                    if (ShipCaptainAI.hadRecentVentVeto(s, now, vetoWin)) {
                        flags |= SHIP_FLAG_VENT_VETO;
                    }
                    ShipwideAIFlags aiFlags = s.getAIFlags();
                    if (aiFlags != null && (aiFlags.hasFlag(AIFlags.BACK_OFF) || aiFlags.hasFlag(AIFlags.BACKING_OFF))) {
                        flags |= SHIP_FLAG_BACKING_OFF;
                    }
                    if (s.isRetreating()) {
                        flags |= SHIP_FLAG_RETREATING;
                    }
                    if (ShipCaptainAI.isSurvivalBreakOffActive(s)) {
                        flags |= SHIP_FLAG_CAPTAIN_BREAK_OFF;
                    }
                    if (ShipCaptainAI.isBearingHoldActive(s)) {
                        flags |= SHIP_FLAG_BEARING_HOLD;
                    }
                    if (scratchShipDirectPlayerOrder[si] || (s == playerManualShip && !playerAutopilot)) {
                        flags |= SHIP_FLAG_PLAYER_DIRECT_ORDER;
                    }
                }
                shipSamples[base + 12] = clampShort(Math.round(Math.min(32000f, nearestEnemyCenterDist) * 0.5f));
                shipFlagsSamples[shipFlagBase + si] = flags;
            }
        }

        // 4. Record active 1..K OtcEngagementZones symmetrically for Side 0 (Player) and Side 1 (Enemy)
        frameZoneCount[f] = (byte) recordGroupEngagementZones(playerGroup, zoneSamples, f * MAX_RECORDED_ZONES * ZONE_STRIDE);
        frameEnemyZoneCount[f] = (byte) recordGroupEngagementZones(enemyGroup, enemyZoneSamples, f * MAX_RECORDED_ZONES * ZONE_STRIDE);

        // 5. Record bilateral active StrikePlans (Side 0 and Side 1)
        int strikeCnt = 0;
        int strikeFrameBase = f * MAX_RECORDED_STRIKES * STRIKE_STRIDE;
        strikeCnt = recordGroupStrikePlan(playerGroup, 0, now, strikeFrameBase, strikeCnt);
        strikeCnt = recordGroupStrikePlan(enemyGroup, 1, now, strikeFrameBase, strikeCnt);
        frameStrikeCount[f] = (byte) strikeCnt;

        // 6. Record active Voidstrike packages across all sides
        int vsCnt = 0;
        int vsFrameBase = f * MAX_RECORDED_VOIDSTRIKES * VS_STRIDE;
        List<VoidstrikeRecord> activeVs = VoidstrikeCoordinator.activeVoidstrikes;
        if (activeVs != null) {
            for (int i = 0, n = activeVs.size(); i < n && vsCnt < MAX_RECORDED_VOIDSTRIKES; i++) {
                VoidstrikeRecord vr = activeVs.get(i);
                if (vr == null) continue;
                int liveF = vr.activeFighters != null ? vr.activeFighters.size() : 0;
                if (liveF <= 0 && vr.currentArmedBomberCount <= 0) continue;
                int vb = vsFrameBase + vsCnt * VS_STRIDE;
                voidstrikeSamples[vb] = (short) vr.side;
                voidstrikeSamples[vb + 1] = clampShort(vr.voidstrikeNumber);
                voidstrikeSamples[vb + 2] = clampShort(Math.round(vr.center.x * 0.5f));
                voidstrikeSamples[vb + 3] = clampShort(Math.round(vr.center.y * 0.5f));
                int stage = vr.reachedTarget ? 2 : (vr.recruitmentClosed ? 1 : 0);
                voidstrikeSamples[vb + 4] = (short) stage;
                voidstrikeSamples[vb + 5] = clampShort(liveF);
                voidstrikeSamples[vb + 6] = clampShort(Math.max(liveF, vr.peakFighterCount));
                voidstrikeSamples[vb + 7] = clampShort(vr.currentArmedBomberCount);
                voidstrikeSamples[vb + 8] = clampShort(vr.initialArmedBomberCount);
                int tDivIdx = -1;
                if (vr.targetDivision != null) {
                    Integer tdObj = divIndexByRef.get(vr.targetDivision);
                    if (tdObj != null) tDivIdx = tdObj.intValue();
                }
                int tShipIdx = -1;
                if (vr.targetShip != null) {
                    Integer tsObj = shipIndexByRef.get(vr.targetShip);
                    if (tsObj != null) tShipIdx = tsObj.intValue();
                }
                voidstrikeSamples[vb + 9] = (short) tDivIdx;
                voidstrikeSamples[vb + 10] = (short) tShipIdx;
                int vf = 0;
                if (vr.recruitmentClosed) vf |= VS_FLAG_RECRUITMENT_CLOSED;
                if (vr.achievedCohesion) vf |= VS_FLAG_COHESION_ACHIEVED;
                if (vr.reachedTarget) vf |= VS_FLAG_REACHED_TARGET;
                if (vr.isMultiDivision()) vf |= VS_FLAG_MULTI_DIVISION;
                if (vr.emergencyRecallTriggered) vf |= VS_FLAG_EMERGENCY_RECALL;
                if (vr.visibleToPlayer) vf |= VS_FLAG_VISIBLE_TO_PLAYER;
                voidstrikeSamples[vb + 11] = (short) vf;
                vsCnt++;
            }
        }
        frameVoidstrikeCount[f] = (byte) vsCnt;

        frameCount++;
    }

    private int recordGroupEngagementZones(BattleGroupState group, short[] dst, int zoneFrameBase) {
        int zCount = 0;
        if (group != null && group.engagementZones != null) {
            int activeN = Math.min(MAX_RECORDED_ZONES, group.activeEngagementZoneCount);
            for (int zi = 0; zi < activeN; zi++) {
                OtcEngagementZone ez = group.engagementZones[zi];
                if (ez == null || !ez.active) continue;
                int zb = zoneFrameBase + zCount * ZONE_STRIDE;
                dst[zb] = clampShort(ez.persistentId);
                dst[zb + 1] = (short) getOrRegisterZoneTitle(ez.zoneTitle);
                dst[zb + 2] = clampShort(Math.round(ez.center.x * 0.5f));
                dst[zb + 3] = clampShort(Math.round(ez.center.y * 0.5f));
                dst[zb + 4] = clampShort(Math.round(ez.radius));
                dst[zb + 5] = clampShort(Math.round(ez.engagedFriendlyTsfNow * 10f));
                dst[zb + 6] = clampShort(Math.round(ez.inboundFriendlyTsf15s * 10f));
                dst[zb + 7] = clampShort(Math.round(ez.engagedHostileTsfNow * 10f));
                dst[zb + 8] = clampShort(Math.round(ez.inboundHostileTsf15s * 10f));
                dst[zb + 9] = ez.mainBodyArrivalEtaSec >= 0f
                        ? clampShort(Math.round(ez.mainBodyArrivalEtaSec * 10f))
                        : (short) -1;
                int zf = 0;
                if (ez.vanguardOutgunnedTrap) zf |= ZONE_FLAG_VANGUARD_TRAP;
                if (ez.anchorObjective != null) zf |= ZONE_FLAG_HAS_OBJECTIVE;
                if (ez.exposedEnemyFlankSide != 0 && ez.exposedFlankScore >= 18f) {
                    if (ez.exposedEnemyFlankSide < 0) zf |= ZONE_FLAG_EXPOSED_PORT;
                    else if (ez.exposedEnemyFlankSide > 0) zf |= ZONE_FLAG_EXPOSED_STBD;
                }
                dst[zb + 10] = (short) zf;
                zCount++;
            }
        }
        return zCount;
    }

    private int recordGroupStrikePlan(BattleGroupState group, int side, float now, int strikeFrameBase, int curCount) {
        if (curCount >= MAX_RECORDED_STRIKES || group == null || group.strikePlan == null) return curCount;
        StrikePlan sp = group.strikePlan;
        if (sp.participants == null || sp.participants.isEmpty()) return curCount;
        int sb = strikeFrameBase + curCount * STRIKE_STRIDE;
        strikeSamples[sb] = (short) side;
        strikeSamples[sb + 1] = (short) (sp.setpieceType != null ? sp.setpieceType.ordinal() : -1);
        int tgtIdx = -1;
        if (sp.target != null) {
            Integer tObj = divIndexByRef.get(sp.target);
            if (tObj != null) tgtIdx = tObj.intValue();
        }
        strikeSamples[sb + 2] = (short) tgtIdx;
        strikeSamples[sb + 3] = (short) (sp.committed ? 1 : 0);
        strikeSamples[sb + 4] = clampShort(sp.participants.size());
        float ax = sp.anchorInitialized ? sp.anchorPos.x : (sp.target != null && sp.target.centroid != null ? sp.target.centroid.x : 0f);
        float ay = sp.anchorInitialized ? sp.anchorPos.y : (sp.target != null && sp.target.centroid != null ? sp.target.centroid.y : 0f);
        strikeSamples[sb + 5] = clampShort(Math.round(ax * 0.5f));
        strikeSamples[sb + 6] = clampShort(Math.round(ay * 0.5f));
        float remSec = sp.strikeTime - now;
        strikeSamples[sb + 7] = clampShort(Math.round(remSec * 10f));
        return curCount + 1;
    }

    private void compactFramesTwoToOneInPlace() {
        int newCount = 0;
        int shipRowLen = MAX_RECORDED_SHIPS * SHIP_STRIDE;
        int divRowLen = MAX_RECORDED_DIVS * DIV_STRIDE;
        int zoneRowLen = MAX_RECORDED_ZONES * ZONE_STRIDE;
        int strikeRowLen = MAX_RECORDED_STRIKES * STRIKE_STRIDE;
        int vsRowLen = MAX_RECORDED_VOIDSTRIKES * VS_STRIDE;
        for (int src = 0; src < frameCount; src += 2) {
            if (newCount != src) {
                frameTime[newCount] = frameTime[src];
                framePlayerPhaseOrd[newCount] = framePlayerPhaseOrd[src];
                frameEnemyPhaseOrd[newCount] = frameEnemyPhaseOrd[src];
                framePlayerSetpieceOrd[newCount] = framePlayerSetpieceOrd[src];
                frameEnemySetpieceOrd[newCount] = frameEnemySetpieceOrd[src];
                framePlayerFormOrd[newCount] = framePlayerFormOrd[src];
                frameEnemyFormOrd[newCount] = frameEnemyFormOrd[src];
                framePlayerCp[newCount] = framePlayerCp[src];
                frameOtcFlags[newCount] = frameOtcFlags[src];
                framePlayerUndeployedCnt[newCount] = framePlayerUndeployedCnt[src];
                framePlayerReserveTsfX10[newCount] = framePlayerReserveTsfX10[src];
                frameEnemyUndeployedCnt[newCount] = frameEnemyUndeployedCnt[src];
                frameEnemyReserveTsfX10[newCount] = frameEnemyReserveTsfX10[src];
                frameC2MaxUs[newCount] = frameC2MaxUs[src];
                frame60HzAvgUs[newCount] = frame60HzAvgUs[src];
                frameZoneCount[newCount] = frameZoneCount[src];
                frameEnemyZoneCount[newCount] = frameEnemyZoneCount[src];
                frameStrikeCount[newCount] = frameStrikeCount[src];
                frameVoidstrikeCount[newCount] = frameVoidstrikeCount[src];
                System.arraycopy(frameObjOwners, src * MAX_RECORDED_OBJS, frameObjOwners, newCount * MAX_RECORDED_OBJS, MAX_RECORDED_OBJS);
                System.arraycopy(shipSamples, src * shipRowLen, shipSamples, newCount * shipRowLen, shipRowLen);
                System.arraycopy(shipFlagsSamples, src * MAX_RECORDED_SHIPS, shipFlagsSamples, newCount * MAX_RECORDED_SHIPS, MAX_RECORDED_SHIPS);
                System.arraycopy(divSamples, src * divRowLen, divSamples, newCount * divRowLen, divRowLen);
                System.arraycopy(zoneSamples, src * zoneRowLen, zoneSamples, newCount * zoneRowLen, zoneRowLen);
                System.arraycopy(enemyZoneSamples, src * zoneRowLen, enemyZoneSamples, newCount * zoneRowLen, zoneRowLen);
                System.arraycopy(strikeSamples, src * strikeRowLen, strikeSamples, newCount * strikeRowLen, strikeRowLen);
                System.arraycopy(voidstrikeSamples, src * vsRowLen, voidstrikeSamples, newCount * vsRowLen, vsRowLen);
            }
            newCount++;
        }
        frameCount = newCount;
        sampleIntervalSec *= 2.0f;
    }

    private int getOrRegisterObjective(BattleObjectiveAPI obj) {
        Integer existing = objIndexByRef.get(obj);
        if (existing != null) return existing.intValue();
        if (objCount >= MAX_RECORDED_OBJS) return -1;
        int idx = objCount++;
        objIndexByRef.put(obj, Integer.valueOf(idx));
        registeredObjRefs[idx] = obj;
        objType[idx] = obj.getType() != null ? obj.getType() : "objective";
        Vector2f loc = obj.getLocation();
        objX[idx] = loc != null ? loc.x : 0f;
        objY[idx] = loc != null ? loc.y : 0f;
        return idx;
    }

    private void registerGroupDivisions(BattleGroupState group, boolean alliedAi) {
        if (group == null || group.divisions == null) return;
        for (int i = 0, n = group.divisions.size(); i < n; i++) {
            DivisionState d = group.divisions.get(i);
            if (d == null) continue;
            int di = getOrRegisterDivision(d, alliedAi);
            if (di < 0) continue;
            scratchDivSpreadLimit[di] = Math.max(320f, d.stationKeepingRadius);
            scratchDivCx[di] = d.centroid != null ? d.centroid.x : 0f;
            scratchDivCy[di] = d.centroid != null ? d.centroid.y : 0f;
            boolean divUnderPlayerCmd = d.side == 0
                    && (d.isUnderAnyPlayerCommandOrder() || d.underDirectStrikeCraftOrder || d.lastCommittedIntentFromPlayerOrder);
            if (d.members != null) {
                for (int k = 0, m = d.members.size(); k < m; k++) {
                    ShipAPI s = d.members.get(k);
                    if (s == null || s.isFighter() || s.isStationModule()) continue;
                    int si = getOrRegisterShip(s);
                    if (si >= 0) {
                        scratchShipDivIdx[si] = (short) di;
                        if (shipInitialDivIdx[si] < 0) {
                            shipInitialDivIdx[si] = di;
                        }
                        if (divUnderPlayerCmd
                                || (d.directOrderShipIds != null && s.getId() != null && d.directOrderShipIds.contains(s.getId()))) {
                            scratchShipDirectPlayerOrder[si] = true;
                        }
                    }
                }
            }
        }
    }

    private static int countAliveMembersZeroAlloc(DivisionState d) {
        if (d == null || d.members == null) return 0;
        int count = 0;
        for (int i = 0, n = d.members.size(); i < n; i++) {
            ShipAPI s = d.members.get(i);
            if (s != null && s.isAlive() && !s.isHulk() && !s.isExpired()) {
                count++;
            }
        }
        return count;
    }

    private void recordGroupDivisionFrameSamples(BattleGroupState group, int f, float now) {
        if (group == null || group.divisions == null) return;
        int divFrameBase = f * MAX_RECORDED_DIVS * DIV_STRIDE;
        for (int i = 0, n = group.divisions.size(); i < n; i++) {
            DivisionState d = group.divisions.get(i);
            if (d == null) continue;
            Integer diObj = divIndexByRef.get(d);
            if (diObj == null) continue;
            int di = diObj.intValue();
            int base = divFrameBase + di * DIV_STRIDE;
            int alive = countAliveMembersZeroAlloc(d);
            divSamples[base] = (short) alive;
            divSamples[base + 1] = (short) (d.currentIntent != null ? d.currentIntent.ordinal() : -1);
            // v3: only an order still in force; an expired order the division correctly ignores records -1
            OtcOrderType ordType = (d.otcOrder != null && d.otcOrder.isActive(now)) ? d.otcOrder.type : null;
            divSamples[base + 2] = (short) (ordType != null ? ordType.ordinal() : -1);
            divSamples[base + 3] = (short) (d.activeFormation != null ? d.activeFormation.ordinal() : -1);
            divSamples[base + 4] = clampShort(Math.round((d.centroid != null ? d.centroid.x : 0f) * 0.5f));
            divSamples[base + 5] = clampShort(Math.round((d.centroid != null ? d.centroid.y : 0f) * 0.5f));
            divSamples[base + 6] = clampShort(Math.round((d.stationPoint != null ? d.stationPoint.x : 0f) * 0.5f));
            divSamples[base + 7] = clampShort(Math.round((d.stationPoint != null ? d.stationPoint.y : 0f) * 0.5f));
            Vector2f wpLoc = d.hasRouteWaypoint
                    ? d.routeWaypoint
                    : (d.activeWaypoint != null ? d.activeWaypoint.getLocation() : null);
            boolean hasWp = wpLoc != null;
            divSamples[base + 8] = hasWp ? clampShort(Math.round(wpLoc.x * 0.5f)) : Short.MIN_VALUE;
            divSamples[base + 9] = hasWp ? clampShort(Math.round(wpLoc.y * 0.5f)) : Short.MIN_VALUE;
            divSamples[base + 10] = clampShort(Math.round(d.spreadRadius));
            divSamples[base + 11] = clampShort(Math.round(Math.max(320f, d.stationKeepingRadius)));
            divSamples[base + 12] = clampPermille(d.avgFluxLevel);
            divSamples[base + 13] = clampShort(Math.round(d.getLiveTsfPower() * 10f));
            int tgtDi = -1;
            DivisionState tgtDiv = d.targetEnemyDivision != null ? d.targetEnemyDivision : d.targetFriendlyDivision;
            if (tgtDiv != null) {
                Integer tObj = divIndexByRef.get(tgtDiv);
                if (tObj != null) tgtDi = tObj.intValue();
            }
            divSamples[base + 14] = (short) tgtDi;
            divSamples[base + 15] = clampShort(Math.round(d.standoffRange));
            int df = 0;
            if (d.isUnderAnyPlayerCommandOrder() || d.underDirectStrikeCraftOrder || d.lastCommittedIntentFromPlayerOrder) {
                df |= DIV_FLAG_PLAYER_ORDER;
            }
            if (d.isDesignatedMainEffort) df |= DIV_FLAG_MAIN_EFFORT;
            if (d.targetEnemyDivision != null && d.targetEnemyDivision.isOverkilled) df |= DIV_FLAG_OVERKILLED_TGT;
            if (d.isCrushedWingStrike) df |= DIV_FLAG_CRUSHED_STRIKE;
            if (d.isRefusedWingScreen) df |= DIV_FLAG_REFUSED_SCREEN;
            if (d.activeNegationVetoTag != null) df |= DIV_FLAG_NEGATION_VETO;
            divSamples[base + 16] = (short) df;
            float lfr = d.localForceRatio;
            if (Float.isNaN(lfr) || lfr < 0f) lfr = 0f;
            divSamples[base + 17] = clampShort(Math.round(Math.min(99f, lfr) * 100f));
        }
    }

    private int getOrRegisterDivision(DivisionState d, boolean alliedAi) {
        Integer existing = divIndexByRef.get(d);
        if (existing != null) return existing.intValue();
        if (divCount >= MAX_RECORDED_DIVS) return -1;
        int idx = divCount++;
        divIndexByRef.put(d, Integer.valueOf(idx));
        registeredDivRefs[idx] = d;
        divId[idx] = d.id != null ? d.id : ("div_" + idx);
        divName[idx] = d.displayName != null ? d.displayName : ("Div " + (idx + 1));
        divArchetype[idx] = d.archetype != null ? d.archetype.name() : "UNKNOWN";
        divCommanderPers[idx] = (d.commander != null && d.commander.personalityId != null)
                ? d.commander.personalityId : "steady";
        divSide[idx] = d.side;
        divIsAlliedAi[idx] = alliedAi;
        divIsReserve[idx] = d.isDesignatedReserve;
        return idx;
    }

    private int getOrRegisterShip(ShipAPI s) {
        Integer existing = shipIndexByRef.get(s);
        if (existing != null) return existing.intValue();
        String sid = s.getId();
        if (sid != null) {
            Integer byId = shipIndexById.get(sid);
            if (byId != null) {
                shipIndexByRef.put(s, byId);
                return byId.intValue();
            }
        }
        if (shipCount >= MAX_RECORDED_SHIPS) return -1;
        int idx = shipCount++;
        Integer boxed = Integer.valueOf(idx);
        shipIndexByRef.put(s, boxed);
        if (sid != null) {
            shipIndexById.put(sid, boxed);
        }
        registeredShipRefs[idx] = s;
        shipId[idx] = sid != null ? sid : ("ship_" + idx);
        shipHullId[idx] = (s.getHullSpec() != null && s.getHullSpec().getHullId() != null)
                ? s.getHullSpec().getHullId() : "unknown";
        String nm = s.getName();
        if (nm == null || nm.isEmpty()) {
            nm = (s.getHullSpec() != null && s.getHullSpec().getHullName() != null)
                    ? s.getHullSpec().getHullName() : shipId[idx];
        }
        shipName[idx] = nm;
        shipHullSize[idx] = s.getHullSize() != null ? s.getHullSize().name() : "FRIGATE";
        shipOfficerPers[idx] = resolveOfficerPersonality(s);
        shipSide[idx] = s.getOwner() == 1 ? 1 : 0;
        shipIsAlly[idx] = s.getOwner() == 0 && s.isAlly();
        float dp = 0f;
        try {
            if (s.getFleetMember() != null) {
                dp = s.getFleetMember().getDeploymentPointsCost();
            } else if (s.getHullSpec() != null && s.getHullSpec().getSuppliesToRecover() > 0f) {
                dp = s.getHullSpec().getSuppliesToRecover();
            }
        } catch (Throwable ignored) {
        }
        shipDp[idx] = Math.max(1f, dp);
        shipMaxHp[idx] = Math.max(1f, s.getMaxHitpoints());
        shipMaxFlux[idx] = Math.max(1f, s.getMaxFlux());
        shipMaxSpeed[idx] = Math.max(1f, ShipCaptainAI.resolveUngovernedMaxSpeed(s));
        shipColRad[idx] = Math.max(20f, s.getCollisionRadius());

        float maxGunR = computePrimaryWeaponRange(s);
        float bearingR = maxGunR;
        try {
            ShipCapabilityProfile prof = new ShipCapabilityProfile(s);
            if (prof.mainBatteryGunRange > 150f) maxGunR = Math.max(maxGunR, prof.mainBatteryGunRange);
            if (prof.mainBatteryBearingRange > 150f) bearingR = prof.mainBatteryBearingRange;
        } catch (Throwable ignored) {
        }
        shipMainRange[idx] = maxGunR;
        shipBearingRange[idx] = Math.min(maxGunR, Math.max(300f, bearingR));
        populateWeaponBracketGeometry(s, idx);
        shipTsfPower[idx] = Math.max(0.5f, BattlefieldFirepowerEvaluator.computeIntrinsicShipTsfMass(s));
        shipInitialDivIdx[idx] = -1;
        return idx;
    }

    private static String resolveOfficerPersonality(ShipAPI s) {
        try {
            PersonAPI cap = s.getCaptain();
            if (cap == null || cap.isDefault()) return "unmanned";
            if (cap.isAICore()) return "ai_core";
            if (cap.getPersonalityAPI() != null && cap.getPersonalityAPI().getId() != null) {
                return cap.getPersonalityAPI().getId();
            }
        } catch (Throwable ignored) {
        }
        return "steady";
    }

    private void populateWeaponBracketGeometry(ShipAPI s, int idx) {
        float minNonPd = Float.MAX_VALUE;
        float bestOp = -1f;
        float bestArc = 360f;
        float bestArcCenter = 0f;
        List<WeaponAPI> weapons = s.getAllWeapons();
        if (weapons != null) {
            for (int i = 0, n = weapons.size(); i < n; i++) {
                WeaponAPI w = weapons.get(i);
                if (w == null || w.isDecorative()) continue;
                float r = w.getRange();
                boolean pdOnly = w.hasAIHint(AIHints.PD_ONLY) || (w.hasAIHint(AIHints.PD) && r < 650f);
                if (pdOnly || w.getType() == WeaponAPI.WeaponType.MISSILE) continue;
                if (r > 150f && r < minNonPd) minNonPd = r;
                float op = 4f;
                try {
                    op = Math.max(1f, w.getSpec() != null ? w.getSpec().getOrdnancePointCost(null) : 4f);
                } catch (Throwable ignored) {
                }
                float weight = op * Math.max(300f, r);
                if (weight > bestOp) {
                    bestOp = weight;
                    bestArc = Math.max(10f, w.getArc());
                    bestArcCenter = normalizeAngleDeg(w.getArcFacing());
                }
            }
        }
        shipMinRange[idx] = minNonPd < Float.MAX_VALUE ? minNonPd : shipBearingRange[idx];
        shipPrimaryArcDeg[idx] = bestArc;
        shipPrimaryArcCenterDeg[idx] = bestArcCenter;
    }

    private int getOrRegisterZoneTitle(String title) {
        String key = (title != null && !title.isEmpty()) ? title : "CONTESTED SECTOR";
        Integer existing = zoneTitleIdxMap.get(key);
        if (existing != null) return existing.intValue();
        int idx = zoneTitleDict.size();
        zoneTitleDict.add(key);
        zoneTitleIdxMap.put(key, Integer.valueOf(idx));
        return idx;
    }

    private static float computePrimaryWeaponRange(ShipAPI s) {
        float bestNonPd = 0f;
        float bestAny = 450f;
        List<WeaponAPI> weapons = s.getAllWeapons();
        if (weapons != null) {
            for (int i = 0, n = weapons.size(); i < n; i++) {
                WeaponAPI w = weapons.get(i);
                if (w == null || w.isDecorative()) continue;
                float r = w.getRange();
                if (r > bestAny) bestAny = r;
                boolean pdOnly = w.hasAIHint(AIHints.PD_ONLY) || (w.hasAIHint(AIHints.PD) && r < 650f);
                if (!pdOnly && w.getType() != WeaponAPI.WeaponType.MISSILE && r > bestNonPd) {
                    bestNonPd = r;
                }
            }
            if (bestNonPd <= 1f) {
                for (int i = 0, n = weapons.size(); i < n; i++) {
                    WeaponAPI w = weapons.get(i);
                    if (w == null || w.isDecorative()) continue;
                    boolean pdOnly = w.hasAIHint(AIHints.PD_ONLY)
                            || (w.hasAIHint(AIHints.PD) && !w.hasAIHint(AIHints.PD_ALSO));
                    if (!pdOnly && w.getRange() > bestNonPd) {
                        bestNonPd = w.getRange();
                    }
                }
            }
        }
        return bestNonPd > 100f ? bestNonPd : bestAny;
    }

    private static boolean isShipFiringPrimaryOrOffense(ShipAPI s) {
        List<WeaponAPI> weapons = s.getAllWeapons();
        if (weapons == null) return false;
        for (int i = 0, n = weapons.size(); i < n; i++) {
            WeaponAPI w = weapons.get(i);
            if (w == null || w.isDecorative() || !w.isFiring()) continue;
            // Starsector's pure PD mounts (PD Laser, LR PD, Burst PD, Vulcan, Flak) carry AIHints.PD without PD_ALSO;
            // only dual-purpose PD_ALSO guns (e.g., Heavy MG) and non-PD weapons count as offensive ship gunnery.
            boolean isPurePd = w.hasAIHint(AIHints.PD_ONLY)
                    || (w.hasAIHint(AIHints.PD) && !w.hasAIHint(AIHints.PD_ALSO));
            if (!isPurePd) {
                return true;
            }
        }
        return false;
    }

    private static short sampleMissileAmmoPermille(ShipAPI s) {
        List<WeaponAPI> weapons = s.getAllWeapons();
        if (weapons == null) return -1;
        int cur = 0;
        int max = 0;
        for (int i = 0, n = weapons.size(); i < n; i++) {
            WeaponAPI w = weapons.get(i);
            if (w == null || w.isDecorative() || w.getType() != WeaponAPI.WeaponType.MISSILE) continue;
            if (w.usesAmmo() && w.getMaxAmmo() > 0) {
                cur += Math.max(0, Math.min(w.getMaxAmmo(), w.getAmmo()));
                max += w.getMaxAmmo();
            }
        }
        if (max <= 0) return -1;
        return clampPermille((float) cur / (float) max);
    }

    private static ShipAPI findReferenceVisibleEnemy(
            List<ShipAPI> ships,
            ShipAPI self,
            ShipAPI preferredTarget,
            float sx,
            float sy,
            FogOfWarAPI fow) {
        int mySide = self.getOwner();
        if (preferredTarget != null
                && preferredTarget.isAlive()
                && !preferredTarget.isHulk()
                && !preferredTarget.isFighter()
                && preferredTarget.getOwner() != mySide
                && (preferredTarget.getOwner() == 0 || preferredTarget.getOwner() == 1)
                && (fow == null || fow.isVisible(preferredTarget))) {
            return preferredTarget;
        }
        ShipAPI best = null;
        float bestDistSq = Float.MAX_VALUE;
        for (int i = 0, n = ships.size(); i < n; i++) {
            ShipAPI other = ships.get(i);
            if (other == null || other == self || other.isFighter() || other.isHulk() || !other.isAlive()) continue;
            int oSide = other.getOwner();
            if ((oSide != 0 && oSide != 1) || oSide == mySide) continue;
            if (fow != null && !fow.isVisible(other)) continue;
            Vector2f ol = other.getLocation();
            if (ol == null) continue;
            float dx = ol.x - sx;
            float dy = ol.y - sy;
            float dSq = dx * dx + dy * dy;
            if (dSq < bestDistSq) {
                bestDistSq = dSq;
                best = other;
            }
        }
        return best;
    }

    private static boolean isFriendlyBlockingLineOfFire(
            List<ShipAPI> ships,
            ShipAPI self,
            float sx,
            float sy,
            float tx,
            float ty,
            float dist) {
        if (dist <= 90f) return false;
        float invD = 1.0f / dist;
        float ux = (tx - sx) * invD;
        float uy = (ty - sy) * invD;
        int mySide = self.getOwner();
        for (int i = 0, n = ships.size(); i < n; i++) {
            ShipAPI ally = ships.get(i);
            if (ally == null || ally == self || ally.isFighter() || ally.isStationModule()) continue;
            if (!ally.isAlive() && !ally.isHulk()) continue;
            if (ally.getOwner() != mySide && !(ally.isHulk())) continue;
            Vector2f al = ally.getLocation();
            if (al == null) continue;
            float ax = al.x - sx;
            float ay = al.y - sy;
            float proj = ax * ux + ay * uy;
            if (proj <= 45f || proj >= dist - 45f) continue;
            float perp = Math.abs(ax * (-uy) + ay * ux);
            float blockRad = Math.max(45f, ally.getCollisionRadius() * 0.92f + 28f);
            if (perp <= blockRad) {
                return true;
            }
        }
        return false;
    }

    private static short sampleArmorPermille(ShipAPI s) {
        try {
            ArmorGridAPI grid = s.getArmorGrid();
            if (grid == null || grid.getGrid() == null) return 1000;
            float[][] cells = grid.getGrid();
            int gw = cells.length;
            if (gw <= 0) return 1000;
            int gh = cells[0].length;
            if (gh <= 0) return 1000;
            int cx = gw / 2;
            int cy = gh / 2;
            int qx = Math.max(0, gw / 4);
            int rx = Math.min(gw - 1, (gw * 3) / 4);
            int qy = Math.max(0, gh / 4);
            int ry = Math.min(gh - 1, (gh * 3) / 4);
            float sum = grid.getArmorFraction(cx, cy)
                    + grid.getArmorFraction(cx, ry)
                    + grid.getArmorFraction(cx, qy)
                    + grid.getArmorFraction(qx, cy)
                    + grid.getArmorFraction(rx, cy);
            return clampPermille(sum * 0.20f);
        } catch (Throwable ignored) {
            return 1000;
        }
    }

    private static short clampPermille(float frac) {
        if (Float.isNaN(frac) || frac <= 0f) return 0;
        if (frac >= 1f) return 1000;
        return (short) Math.round(frac * 1000f);
    }

    private static short clampShort(int v) {
        if (v >= Short.MAX_VALUE) return Short.MAX_VALUE;
        if (v <= Short.MIN_VALUE + 1) return (short) (Short.MIN_VALUE + 1);
        return (short) v;
    }

    private static float normalizeAngleDeg(float deg) {
        float a = deg % 360f;
        if (a > 180f) a -= 360f;
        if (a < -180f) a += 360f;
        return a;
    }

    /**
     * Builds and returns the full joined NDJSON payload directly in memory without touching Common storage.
     * Used by headless 100-battle tournament cohorts ({@code OrganizationTournamentRunner}) and unit tests.
     */
    public String buildInMemoryPayload(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            BattleGroupState enemyGroup,
            float[] cachedDp,
            String outcome,
            float durationSec) {
        if (!buffersAllocated || frameCount <= 0 || shipCount <= 0) {
            return "";
        }
        List<String> chunks = serializeChunks(engine, playerGroup, enemyGroup, cachedDp, outcome, durationSec);
        if (chunks.isEmpty()) return "";
        if (chunks.size() == 1) return chunks.get(0);
        int total = 0;
        for (int i = 0; i < chunks.size(); i++) total += chunks.get(i).length();
        StringBuilder joined = new StringBuilder(total);
        for (int i = 0; i < chunks.size(); i++) joined.append(chunks.get(i));
        return joined.toString();
    }

    /**
     * Flushes the recorded battle telemetry once on battle completion.
     */
    public void flushOnBattleEnd(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            BattleGroupState enemyGroup,
            float[] cachedDp,
            String outcome,
            float durationSec,
            boolean writeToCommonStorage) {
        if (flushed || !buffersAllocated || frameCount <= 0 || shipCount <= 0) {
            return;
        }
        if (!forceEnabledForHarness && !DivisionAISettings.isBattleFlightRecorderEnabled()) {
            return;
        }
        flushed = true;

        try {
            List<String> chunks = serializeChunks(engine, playerGroup, enemyGroup, cachedDp, outcome, durationSec);
            if (chunks.isEmpty()) return;

            if (captureInMemoryForTests) {
                if (chunks.size() == 1) {
                    lastFlushedReplayPayload = chunks.get(0);
                } else {
                    StringBuilder joined = new StringBuilder(chunks.get(0).length() * chunks.size());
                    for (int i = 0; i < chunks.size(); i++) {
                        joined.append(chunks.get(i));
                    }
                    lastFlushedReplayPayload = joined.toString();
                }
            }

            SettingsAPI settings = Global.getSettings();
            if (writeToCommonStorage && settings != null) {
                int slot = resolveAndAdvanceRollingSlot(settings, outcome, durationSec, shipCount, frameCount, chunks.size());
                String slotPrefix = String.format(Locale.ROOT, "%s/battle_%02d_p", COMMON_DIR, slot);
                // Clean any leftover higher-numbered chunks in this overwritten slot
                for (int oldPart = chunks.size(); oldPart < 16; oldPart++) {
                    String staleKey = slotPrefix + oldPart;
                    if (settings.fileExistsInCommon(staleKey)) {
                        settings.deleteTextFileFromCommon(staleKey);
                    } else {
                        break;
                    }
                }
                int totalChars = 0;
                for (int c = 0; c < chunks.size(); c++) {
                    String partPayload = chunks.get(c);
                    totalChars += partPayload.length();
                    settings.writeTextFileToCommon(slotPrefix + c, partPayload);
                }
                LOG.info(String.format(
                        Locale.ROOT,
                        "[DivisionAI] FLIGHT RECORDER v%d: Saved battle replay slot=%02d frames=%d interval=%.2fs ships=%d divs=%d chunks=%d chars=%d -> saves/common/%s0.data",
                        FORMAT_VERSION, slot, frameCount, sampleIntervalSec, shipCount, divCount, chunks.size(), totalChars, slotPrefix));
            }
        } catch (Throwable t) {
            LOG.warn("[DivisionAI] FLIGHT RECORDER: Failed to flush battle replay: " + t);
        }
    }

    private static int resolveAndAdvanceRollingSlot(
            SettingsAPI settings,
            String outcome,
            float durationSec,
            int ships,
            int frames,
            int chunks) {
        int slot = 0;
        List<String> historyLines = new ArrayList<String>();
        try {
            if (settings.fileExistsInCommon(MANIFEST_PATH)) {
                String existing = settings.readTextFileFromCommon(MANIFEST_PATH);
                if (existing != null && !existing.isEmpty()) {
                    String[] lines = existing.split("\n");
                    for (int i = 0; i < lines.length; i++) {
                        String ln = lines[i].trim();
                        if (ln.isEmpty()) continue;
                        if (ln.startsWith("NEXT_SLOT=")) {
                            try {
                                slot = Integer.parseInt(ln.substring("NEXT_SLOT=".length()).trim());
                            } catch (NumberFormatException ignored) {
                            }
                        } else if (ln.startsWith("{")) {
                            historyLines.add(ln);
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        if (slot < 0 || slot >= MAX_ROLLING_SLOTS) {
            slot = 0;
        }
        int nextSlot = (slot + 1) % MAX_ROLLING_SLOTS;
        String entry = String.format(
                Locale.ROOT,
                "{\"slot\":%d,\"v\":%d,\"recordedEpochMs\":%d,\"outcome\":\"%s\",\"duration\":%.1f,\"ships\":%d,\"frames\":%d,\"chunks\":%d}",
                slot, FORMAT_VERSION, System.currentTimeMillis(), escapeJson(outcome), durationSec, ships, frames, chunks);
        // Remove previous entry for same slot and keep latest MAX_ROLLING_SLOTS entries
        String slotTag = "\"slot\":" + slot + ",";
        List<String> updated = new ArrayList<String>(MAX_ROLLING_SLOTS);
        for (int i = 0; i < historyLines.size(); i++) {
            String h = historyLines.get(i);
            if (!h.contains(slotTag)) {
                updated.add(h);
            }
        }
        updated.add(entry);
        while (updated.size() > MAX_ROLLING_SLOTS) {
            updated.remove(0);
        }
        StringBuilder mf = new StringBuilder(2048);
        mf.append("NEXT_SLOT=").append(nextSlot).append('\n');
        for (int i = 0; i < updated.size(); i++) {
            mf.append(updated.get(i)).append('\n');
        }
        try {
            settings.writeTextFileToCommon(MANIFEST_PATH, mf.toString());
        } catch (Throwable ignored) {
        }
        return slot;
    }

    private List<String> serializeChunks(
            CombatEngineAPI engine,
            BattleGroupState playerGroup,
            BattleGroupState enemyGroup,
            float[] cachedDp,
            String outcome,
            float durationSec) {
        List<String> chunks = new ArrayList<String>(4);
        StringBuilder sb = new StringBuilder(Math.min(MAX_CHUNK_CHARS, 262144));

        // Values captured while combat was live; the engine may already be torn down here
        float mapW = liveMapWidth;
        float mapH = liveMapHeight;
        float wScale = liveWeaponRangeScale;
        if (!liveBattleMetaCaptured && engine != null) {
            try {
                mapW = engine.getMapWidth();
                mapH = engine.getMapHeight();
                wScale = CombatPhysicsProfile.getWeaponRangeScale(engine);
            } catch (Throwable ignored) {
                mapW = 18000f;
                mapH = 18000f;
                wScale = 1f;
            }
        }
        String pAuth = (playerGroup != null && playerGroup.authority != null) ? playerGroup.authority.shortName : "Vanilla";
        boolean pConv = playerGroup != null && playerGroup.useConvergence;
        PermanentDivisionManager.OperationalTemplate pTpl = playerGroup != null
                ? playerGroup.resolveMatchingOperationalTemplate() : null;
        String pConduct = pTpl != null ? pTpl.shortName : "Custom";
        String pGeom = (playerGroup != null && playerGroup.activeOperationalGeometry != null)
                ? playerGroup.activeOperationalGeometry.name() : "DRESSED_BATTLELINE";
        int pSucc = playerGroup != null ? playerGroup.successionCount : 0;

        String eFaction = (enemyGroup != null && enemyGroup.factionId != null) ? enemyGroup.factionId : "unknown";
        String eAuth = (enemyGroup != null && enemyGroup.authority != null) ? enemyGroup.authority.shortName : "Direction";
        boolean eConv = enemyGroup != null && enemyGroup.useConvergence;
        PermanentDivisionManager.OperationalTemplate eTpl = enemyGroup != null
                ? enemyGroup.resolveMatchingOperationalTemplate() : null;
        String eConduct = eTpl != null ? eTpl.shortName : "Custom";
        String eGeom = (enemyGroup != null && enemyGroup.activeOperationalGeometry != null)
                ? enemyGroup.activeOperationalGeometry.name() : "DRESSED_BATTLELINE";
        int eSucc = enemyGroup != null ? enemyGroup.successionCount : 0;

        float pSurv = cachedDp != null && cachedDp.length >= 6 ? cachedDp[0] : 0f;
        float pLost = cachedDp != null && cachedDp.length >= 6 ? cachedDp[1] : 0f;
        float pRet = cachedDp != null && cachedDp.length >= 6 ? cachedDp[2] : 0f;
        float eSurv = cachedDp != null && cachedDp.length >= 6 ? cachedDp[3] : 0f;
        float eLost = cachedDp != null && cachedDp.length >= 6 ? cachedDp[4] : 0f;
        float eRet = cachedDp != null && cachedDp.length >= 6 ? cachedDp[5] : 0f;

        // 1. META record (including enum lookup tables so offline analyzers never break on enum additions)
        sb.append("{\"type\":\"META\",\"v\":").append(FORMAT_VERSION)
                .append(",\"epochMs\":").append(System.currentTimeMillis())
                .append(",\"outcome\":\"").append(escapeJson(outcome)).append('"')
                .append(String.format(Locale.ROOT, ",\"duration\":%.2f,\"sampleDt\":%.2f", durationSec, sampleIntervalSec))
                .append(String.format(Locale.ROOT, ",\"mapW\":%.0f,\"mapH\":%.0f,\"wScale\":%.2f", mapW, mapH, wScale))
                .append(",\"pAuth\":\"").append(escapeJson(pAuth)).append('"')
                .append(",\"pConduct\":\"").append(escapeJson(pConduct)).append('"')
                .append(",\"pConv\":").append(pConv)
                .append(",\"pGeom\":\"").append(escapeJson(pGeom)).append('"')
                .append(",\"pSucc\":").append(pSucc)
                .append(",\"eFaction\":\"").append(escapeJson(eFaction)).append('"')
                .append(",\"eAuth\":\"").append(escapeJson(eAuth)).append('"')
                .append(",\"eConduct\":\"").append(escapeJson(eConduct)).append('"')
                .append(",\"eConv\":").append(eConv)
                .append(",\"eGeom\":\"").append(escapeJson(eGeom)).append('"')
                .append(",\"eSucc\":").append(eSucc)
                .append(String.format(Locale.ROOT, ",\"dp\":[%.1f,%.1f,%.1f,%.1f,%.1f,%.1f]", pSurv, pLost, pRet, eSurv, eLost, eRet))
                .append(",\"phases\":[");
        BattlePhase[] phases = BattlePhase.values();
        for (int i = 0; i < phases.length; i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(phases[i].name()).append('"');
        }
        sb.append("],\"setpieces\":[");
        MultiDivisionSetpiece[] setpieces = MultiDivisionSetpiece.values();
        for (int i = 0; i < setpieces.length; i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(setpieces[i].name()).append('"');
        }
        sb.append("],\"orders\":[");
        OtcOrderType[] orders = OtcOrderType.values();
        for (int i = 0; i < orders.length; i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(orders[i].name()).append('"');
        }
        sb.append("],\"intents\":[");
        DivisionIntentType[] intents = DivisionIntentType.values();
        for (int i = 0; i < intents.length; i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(intents[i].name()).append('"');
        }
        sb.append("],\"zoneTitles\":[");
        for (int i = 0; i < zoneTitleDict.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(escapeJson(zoneTitleDict.get(i))).append('"');
        }
        sb.append("]}\n");

        // 2. OBJ manifest lines
        for (int i = 0; i < objCount; i++) {
            sb.append("{\"type\":\"OBJ\",\"idx\":").append(i)
                    .append(",\"objType\":\"").append(escapeJson(objType[i])).append('"')
                    .append(String.format(Locale.ROOT, ",\"x\":%.0f,\"y\":%.0f}\n", objX[i], objY[i]));
        }

        // 3. DIV manifest lines
        for (int i = 0; i < divCount; i++) {
            sb.append("{\"type\":\"DIV\",\"idx\":").append(i)
                    .append(",\"id\":\"").append(escapeJson(divId[i])).append('"')
                    .append(",\"name\":\"").append(escapeJson(divName[i])).append('"')
                    .append(",\"arch\":\"").append(escapeJson(divArchetype[i])).append('"')
                    .append(",\"cmdPers\":\"").append(escapeJson(divCommanderPers[i])).append('"')
                    .append(",\"side\":").append(divSide[i])
                    .append(",\"ally\":").append(divIsAlliedAi[i])
                    .append(",\"res\":").append(divIsReserve[i])
                    .append("}\n");
        }

        // 4. SHIP manifest lines
        for (int i = 0; i < shipCount; i++) {
            sb.append("{\"type\":\"SHIP\",\"idx\":").append(i)
                    .append(",\"id\":\"").append(escapeJson(shipId[i])).append('"')
                    .append(",\"hull\":\"").append(escapeJson(shipHullId[i])).append('"')
                    .append(",\"name\":\"").append(escapeJson(shipName[i])).append('"')
                    .append(",\"size\":\"").append(escapeJson(shipHullSize[i])).append('"')
                    .append(",\"pers\":\"").append(escapeJson(shipOfficerPers[i])).append('"')
                    .append(",\"side\":").append(shipSide[i])
                    .append(",\"ally\":").append(shipIsAlly[i])
                    .append(String.format(
                            Locale.ROOT,
                            ",\"dp\":%.1f,\"maxHp\":%.0f,\"maxFlux\":%.0f,\"maxSpd\":%.1f,\"range\":%.0f,\"bearingRange\":%.0f,\"minRange\":%.0f,\"arc\":%.0f,\"colRad\":%.0f,\"tsf\":%.2f,\"initDiv\":%d}\n",
                            shipDp[i], shipMaxHp[i], shipMaxFlux[i], shipMaxSpeed[i],
                            shipMainRange[i], shipBearingRange[i], shipMinRange[i], shipPrimaryArcDeg[i], shipColRad[i],
                            shipTsfPower[i], shipInitialDivIdx[i]));
            flushChunkIfNearLimit(chunks, sb);
        }

        // 5. EVENT lines
        for (int i = 0; i < eventCount; i++) {
            sb.append(String.format(Locale.ROOT, "{\"type\":\"EVT\",\"t\":%.2f,\"msg\":\"", eventTimes[i]))
                    .append(escapeJson(eventTexts[i])).append("\"}\n");
            flushChunkIfNearLimit(chunks, sb);
        }

        // 6. FRAME lines
        StringBuilder lineBuf = new StringBuilder(20480);
        for (int f = 0; f < frameCount; f++) {
            lineBuf.setLength(0);
            lineBuf.append(String.format(
                    Locale.ROOT,
                    "{\"type\":\"FRM\",\"t\":%.2f,\"pPh\":%d,\"ePh\":%d,\"pSp\":%d,\"eSp\":%d,\"pFm\":%d,\"eFm\":%d,\"cp\":%d,\"otcFlg\":%d,\"pRes\":[%d,%d],\"eRes\":[%d,%d],\"c2Us\":%d,\"f60Us\":%d",
                    frameTime[f],
                    (int) framePlayerPhaseOrd[f],
                    (int) frameEnemyPhaseOrd[f],
                    (int) framePlayerSetpieceOrd[f],
                    (int) frameEnemySetpieceOrd[f],
                    (int) framePlayerFormOrd[f],
                    (int) frameEnemyFormOrd[f],
                    (int) framePlayerCp[f],
                    (int) frameOtcFlags[f] & 0xFFFF,
                    (int) framePlayerUndeployedCnt[f],
                    (int) framePlayerReserveTsfX10[f],
                    (int) frameEnemyUndeployedCnt[f],
                    (int) frameEnemyReserveTsfX10[f],
                    frameC2MaxUs[f],
                    frame60HzAvgUs[f]));

            // Objectives owner array
            if (objCount > 0) {
                lineBuf.append(",\"objs\":[");
                int ob = f * MAX_RECORDED_OBJS;
                for (int oi = 0; oi < objCount; oi++) {
                    if (oi > 0) lineBuf.append(',');
                    lineBuf.append((int) frameObjOwners[ob + oi]);
                }
                lineBuf.append(']');
            }

            // Active divisions: [divIdx, alive, intentOrd, activeOrderOrd, formOrd, cx, cy, sx, sy, wxOrNull, wyOrNull, spread, limit, fluxPm, tsfX10, tgtDivIdx, standoff, divFlags, localForceRatioX100]
            lineBuf.append(",\"divs\":[");
            int db = f * MAX_RECORDED_DIVS * DIV_STRIDE;
            boolean firstDiv = true;
            for (int di = 0; di < divCount; di++) {
                int b = db + di * DIV_STRIDE;
                int alive = divSamples[b];
                if (alive <= 0) continue;
                if (!firstDiv) lineBuf.append(',');
                firstDiv = false;
                short wxRaw = divSamples[b + 8];
                short wyRaw = divSamples[b + 9];
                lineBuf.append('[').append(di)
                        .append(',').append(alive)
                        .append(',').append((int) divSamples[b + 1])
                        .append(',').append((int) divSamples[b + 2])
                        .append(',').append((int) divSamples[b + 3])
                        .append(',').append((int) divSamples[b + 4] * 2)
                        .append(',').append((int) divSamples[b + 5] * 2)
                        .append(',').append((int) divSamples[b + 6] * 2)
                        .append(',').append((int) divSamples[b + 7] * 2)
                        .append(',').append(wxRaw == Short.MIN_VALUE ? "null" : Integer.toString((int) wxRaw * 2))
                        .append(',').append(wyRaw == Short.MIN_VALUE ? "null" : Integer.toString((int) wyRaw * 2))
                        .append(',').append((int) divSamples[b + 10])
                        .append(',').append((int) divSamples[b + 11])
                        .append(',').append((int) divSamples[b + 12])
                        .append(',').append((int) divSamples[b + 13])
                        .append(',').append((int) divSamples[b + 14])
                        .append(',').append((int) divSamples[b + 15])
                        .append(',').append((int) divSamples[b + 16] & 0xFFFF)
                        .append(',').append((int) divSamples[b + 17])
                        .append(']');
            }

            // Active/deployed ships: [shipIdx, x, y, vx, vy, facing, hullPm, armorPm, fluxPm, hardFluxPm, tgtShipIdx, divIdx, flags, missileAmmoPm, nearestEnemyDistSu]
            lineBuf.append("],\"ships\":[");
            int shb = f * MAX_RECORDED_SHIPS * SHIP_STRIDE;
            int sfb = f * MAX_RECORDED_SHIPS;
            boolean firstShip = true;
            for (int si = 0; si < shipCount; si++) {
                int b = shb + si * SHIP_STRIDE;
                short hullPm = shipSamples[b + 5];
                if (hullPm < 0) continue;
                if (!firstShip) lineBuf.append(',');
                firstShip = false;
                lineBuf.append('[').append(si)
                        .append(',').append((int) shipSamples[b] * 2)
                        .append(',').append((int) shipSamples[b + 1] * 2)
                        .append(',').append((int) shipSamples[b + 2])
                        .append(',').append((int) shipSamples[b + 3])
                        .append(',').append((int) shipSamples[b + 4])
                        .append(',').append((int) hullPm)
                        .append(',').append((int) shipSamples[b + 6])
                        .append(',').append((int) shipSamples[b + 7])
                        .append(',').append((int) shipSamples[b + 8])
                        .append(',').append((int) shipSamples[b + 9])
                        .append(',').append((int) shipSamples[b + 10])
                        .append(',').append(shipFlagsSamples[sfb + si])
                        .append(',').append((int) shipSamples[b + 11])
                        .append(',').append((int) shipSamples[b + 12] * 2)
                        .append(']');
            }

            // Side-0 Engagement zones: [persistentId, titleIdx, cx, cy, radius, fNowX10, f15sX10, hNowX10, h15sX10, mainEtaDeciSec, flags]
            lineBuf.append("],\"zones\":[");
            appendZoneTuples(lineBuf, zoneSamples, f * MAX_RECORDED_ZONES * ZONE_STRIDE, frameZoneCount[f] & 0xFF);

            // Side-1 Enemy Engagement zones: identical tuple format
            lineBuf.append("],\"eZones\":[");
            appendZoneTuples(lineBuf, enemyZoneSamples, f * MAX_RECORDED_ZONES * ZONE_STRIDE, frameEnemyZoneCount[f] & 0xFF);

            // Bilateral StrikePlans: [side, setpieceOrd, tgtDivIdx, committed01, participants, ax, ay, ttcDeciSec]
            lineBuf.append("],\"strikes\":[");
            int stbBase = f * MAX_RECORDED_STRIKES * STRIKE_STRIDE;
            int stc = frameStrikeCount[f] & 0xFF;
            for (int sti = 0; sti < stc; sti++) {
                if (sti > 0) lineBuf.append(',');
                int b = stbBase + sti * STRIKE_STRIDE;
                lineBuf.append('[').append((int) strikeSamples[b])
                        .append(',').append((int) strikeSamples[b + 1])
                        .append(',').append((int) strikeSamples[b + 2])
                        .append(',').append((int) strikeSamples[b + 3])
                        .append(',').append((int) strikeSamples[b + 4])
                        .append(',').append((int) strikeSamples[b + 5] * 2)
                        .append(',').append((int) strikeSamples[b + 6] * 2)
                        .append(',').append((int) strikeSamples[b + 7])
                        .append(']');
            }

            // Active Voidstrikes: [side, vsNum, cx, cy, stage, liveFighters, peakFighters, armedBombers, initBombers, tgtDivIdx, tgtShipIdx, flags]
            lineBuf.append("],\"voidstrikes\":[");
            int vsbBase = f * MAX_RECORDED_VOIDSTRIKES * VS_STRIDE;
            int vsc = frameVoidstrikeCount[f] & 0xFF;
            for (int vsi = 0; vsi < vsc; vsi++) {
                if (vsi > 0) lineBuf.append(',');
                int b = vsbBase + vsi * VS_STRIDE;
                lineBuf.append('[').append((int) voidstrikeSamples[b])
                        .append(',').append((int) voidstrikeSamples[b + 1])
                        .append(',').append((int) voidstrikeSamples[b + 2] * 2)
                        .append(',').append((int) voidstrikeSamples[b + 3] * 2)
                        .append(',').append((int) voidstrikeSamples[b + 4])
                        .append(',').append((int) voidstrikeSamples[b + 5])
                        .append(',').append((int) voidstrikeSamples[b + 6])
                        .append(',').append((int) voidstrikeSamples[b + 7])
                        .append(',').append((int) voidstrikeSamples[b + 8])
                        .append(',').append((int) voidstrikeSamples[b + 9])
                        .append(',').append((int) voidstrikeSamples[b + 10])
                        .append(',').append((int) voidstrikeSamples[b + 11] & 0xFFFF)
                        .append(']');
            }
            lineBuf.append("]}\n");

            if (sb.length() + lineBuf.length() > MAX_CHUNK_CHARS && sb.length() > 0) {
                chunks.add(sb.toString());
                sb.setLength(0);
            }
            sb.append(lineBuf);
        }

        if (sb.length() > 0) {
            chunks.add(sb.toString());
        }
        return chunks;
    }

    private static void appendZoneTuples(StringBuilder lineBuf, short[] src, int zbBase, int zc) {
        for (int zi = 0; zi < zc; zi++) {
            if (zi > 0) lineBuf.append(',');
            int b = zbBase + zi * ZONE_STRIDE;
            lineBuf.append('[').append((int) src[b])
                    .append(',').append((int) src[b + 1])
                    .append(',').append((int) src[b + 2] * 2)
                    .append(',').append((int) src[b + 3] * 2)
                    .append(',').append((int) src[b + 4])
                    .append(',').append((int) src[b + 5])
                    .append(',').append((int) src[b + 6])
                    .append(',').append((int) src[b + 7])
                    .append(',').append((int) src[b + 8])
                    .append(',').append((int) src[b + 9])
                    .append(',').append((int) src[b + 10] & 0xFFFF)
                    .append(']');
        }
    }

    private static void flushChunkIfNearLimit(List<String> chunks, StringBuilder sb) {
        if (sb.length() >= MAX_CHUNK_CHARS - 32768) {
            chunks.add(sb.toString());
            sb.setLength(0);
        }
    }

    private static String escapeJson(String raw) {
        if (raw == null) return "";
        StringBuilder out = new StringBuilder(raw.length() + 8);
        for (int i = 0, n = raw.length(); i < n; i++) {
            char c = raw.charAt(i);
            switch (c) {
                case '"':
                    out.append("\\\"");
                    break;
                case '\\':
                    out.append("\\\\");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                case '\t':
                    out.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        out.append(' ');
                    } else {
                        out.append(c);
                    }
                    break;
            }
        }
        return out.toString();
    }
}
