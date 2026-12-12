package divisionai.sim;

import com.fs.starfarer.api.combat.BattleObjectiveAPI;
import com.fs.starfarer.api.combat.DamageType;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipAPI.HullSize;
import com.fs.starfarer.api.combat.WeaponAPI.WeaponSize;
import com.fs.starfarer.api.combat.WeaponAPI.WeaponType;
import divisionai.BattleFlightRecorder;
import divisionai.BattlefieldFirepowerEvaluator;
import divisionai.DivisionCommanderAI;
import divisionai.DivisionModel.BattleGroupState;
import divisionai.DivisionModel.CommanderProfile;
import divisionai.DivisionModel.DivisionArchetype;
import divisionai.DivisionModel.DivisionIntentType;
import divisionai.DivisionModel.DivisionState;
import divisionai.DivisionModel.OtcEngagementZone;
import divisionai.DivisionModel.OtcOrderType;
import divisionai.OtcAI;
import org.lwjgl.util.vector.Vector2f;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Three-Tier (Ship -> Division -> Fleet/OTC) Statistical Replay Analyzer, Anomaly Auditor,
 * Counterfactual 2D {@link SimArena} Snapshot Re-Evaluator, and HTML5 Interactive Viewer Exporter
 * for {@link BattleFlightRecorder} telemetry files ({@code saves/common/division_ai_replays/battle_XX_p*.data}).
 */
public final class BattleReplayAnalyzer {

    // =========================================================================
    // 1. PARSED REPLAY DATA MODEL
    // =========================================================================

    public static final class ShipDef {
        public int idx;
        public String id;
        public String hullId;
        public String name;
        public String size;
        public String officerPers = "steady";
        public int side;
        public boolean ally;
        public float dp;
        public float maxHp;
        public float maxFlux;
        public float maxSpeed;
        public float mainRange;
        public float bearingRange;
        public float minRange;
        public float primaryArcDeg = 210f;
        public float colRad = 95f;
        public float tsf;
        public int initDiv;
    }

    public static final class DivDef {
        public int idx;
        public String id;
        public String name;
        public String archetype;
        public String commanderPers = "steady";
        public int side;
        public boolean ally;
        public boolean reserve;
    }

    public static final class ObjDef {
        public int idx;
        public String objType;
        public float x;
        public float y;
    }

    public static final class EventRecord {
        public float time;
        public String message;
    }

    public static final class ShipSample {
        public int shipIdx;
        public float x;
        public float y;
        public float vx;
        public float vy;
        public float facing;
        public int hullPermille;
        public int armorPermille;
        public int fluxPermille;
        public int hardFluxPermille;
        public int targetShipIdx;
        public int divIdx;
        public int flags;
        public int missileAmmoPermille = 1000;
        public float nearestEnemyDistSu = -1f;

        public boolean isAlive() {
            return (flags & BattleFlightRecorder.SHIP_FLAG_ALIVE) != 0 && hullPermille > 0;
        }
    }

    public static final class DivSample {
        public int divIdx;
        public int alive;
        public int intentOrd;
        public int orderOrd;
        public int formOrd;
        public float cx;
        public float cy;
        public float sx;
        public float sy;
        public Float wx;
        public Float wy;
        public float spread;
        public float limit;
        public int fluxPermille;
        public float liveTsf;
        public int targetDivIdx;
        public float standoff;
        public int divFlags;
        /** v3: the division's local force ratio when sampled (NaN on v1/v2 replays). */
        public float localForceRatio = Float.NaN;
    }

    public static final class ZoneSample {
        public int persistentId;
        public int titleIdx;
        public float cx;
        public float cy;
        public float radius;
        public float friendlyNow;
        public float friendlyIn15s;
        public float hostileNow;
        public float hostileIn15s;
        public float mainEtaSec;
        public int flags;

        public float getHorizon15sRatio() {
            float f = friendlyNow + friendlyIn15s;
            float h = hostileNow + hostileIn15s;
            if (h <= 0.5f) return f > 0.5f ? 3.0f : 1.0f;
            return f / h;
        }
    }

    public static final class StrikeSample {
        public int side;
        public int setpieceOrd;
        public int targetDivIdx;
        public boolean committed;
        public int participants;
        public float ax;
        public float ay;
        public float ttcSec;
    }

    public static final class VoidstrikeSample {
        public int side;
        public int vsNum;
        public float cx;
        public float cy;
        public int stage;
        public int liveFighters;
        public int peakFighters;
        public int armedBombers;
        public int initBombers;
        public int targetDivIdx;
        public int targetShipIdx;
        public int flags;
    }

    public static final class FrameRecord {
        public float time;
        public int playerPhaseOrd;
        public int enemyPhaseOrd;
        public int playerSetpieceOrd;
        public int enemySetpieceOrd;
        public int playerFormOrd;
        public int enemyFormOrd = -1;
        public int playerCp = -1;
        public int otcFlags = 0;
        public int playerUndeployedCnt = 0;
        public float playerReserveTsf = 0f;
        public int enemyUndeployedCnt = 0;
        public float enemyReserveTsf = 0f;
        public int c2MaxUs;
        public int frame60HzUs;
        public int[] objOwners = new int[0];
        public final List<DivSample> divs = new ArrayList<DivSample>();
        public final List<ShipSample> ships = new ArrayList<ShipSample>();
        public final List<ZoneSample> zones = new ArrayList<ZoneSample>();
        public final List<ZoneSample> enemyZones = new ArrayList<ZoneSample>();
        public final List<StrikeSample> strikes = new ArrayList<StrikeSample>();
        public final List<VoidstrikeSample> voidstrikes = new ArrayList<VoidstrikeSample>();
    }

    public static final class RecordedBattle {
        public String sourceLabel = "in-memory";
        public int version = 1;
        public long epochMs = 0L;
        public String outcome = "UNKNOWN";
        public float duration = 0f;
        public float sampleDt = 0.5f;
        public float mapW = 18000f;
        public float mapH = 18000f;
        public float wScale = 1.0f;
        public String playerAuth = "Direction";
        public String playerConduct = "Custom";
        public boolean playerConv = false;
        public String playerGeom = "DRESSED_BATTLELINE";
        public int playerSucc = 0;
        public String enemyFaction = "unknown";
        public String enemyAuth = "Direction";
        public String enemyConduct = "Custom";
        public boolean enemyConv = false;
        public String enemyGeom = "DRESSED_BATTLELINE";
        public int enemySucc = 0;
        public float[] dpSummary = new float[6];
        public final List<String> phaseNames = new ArrayList<String>();
        public final List<String> setpieceNames = new ArrayList<String>();
        public final List<String> orderNames = new ArrayList<String>();
        public final List<String> intentNames = new ArrayList<String>();
        public final List<String> zoneTitles = new ArrayList<String>();

        public final List<ObjDef> objectives = new ArrayList<ObjDef>();
        public final List<DivDef> divisions = new ArrayList<DivDef>();
        public final List<ShipDef> ships = new ArrayList<ShipDef>();
        public final List<EventRecord> events = new ArrayList<EventRecord>();
        public final List<FrameRecord> frames = new ArrayList<FrameRecord>();

        public String resolveIntentName(int ord) {
            if (ord >= 0 && ord < intentNames.size()) return intentNames.get(ord);
            DivisionIntentType[] vals = DivisionIntentType.values();
            if (ord >= 0 && ord < vals.length) return vals[ord].name();
            return "NONE";
        }

        public String resolveOrderName(int ord) {
            if (ord >= 0 && ord < orderNames.size()) return orderNames.get(ord);
            OtcOrderType[] vals = OtcOrderType.values();
            if (ord >= 0 && ord < vals.length) return vals[ord].name();
            return "NONE";
        }

        public String resolvePhaseName(int ord) {
            if (ord >= 0 && ord < phaseNames.size()) return phaseNames.get(ord);
            return "PHASE_" + ord;
        }

        public String resolveSetpieceName(int ord) {
            if (ord >= 0 && ord < setpieceNames.size()) return setpieceNames.get(ord);
            return "NONE";
        }

        public String resolveZoneTitle(int idx) {
            if (idx >= 0 && idx < zoneTitles.size()) return zoneTitles.get(idx);
            return "CONTESTED SECTOR";
        }
    }

    // =========================================================================
    // 2. THREE-TIER STATISTICAL REPORT & COHORT MODEL
    // =========================================================================

    public static final class Distribution {
        public final int count;
        public final float mean;
        public final float sd;
        public final float ci95HalfWidth;
        public final float p10;
        public final float p50;
        public final float p90;
        public final float min;
        public final float max;

        public Distribution(List<Float> raw) {
            if (raw == null || raw.isEmpty()) {
                this.count = 0;
                this.mean = 0f;
                this.sd = 0f;
                this.ci95HalfWidth = 0f;
                this.p10 = 0f;
                this.p50 = 0f;
                this.p90 = 0f;
                this.min = 0f;
                this.max = 0f;
                return;
            }
            float[] arr = new float[raw.size()];
            double sum = 0.0;
            for (int i = 0; i < arr.length; i++) {
                float v = raw.get(i).floatValue();
                arr[i] = v;
                sum += v;
            }
            Arrays.sort(arr);
            this.count = arr.length;
            this.mean = (float) (sum / arr.length);
            double varSum = 0.0;
            for (int i = 0; i < arr.length; i++) {
                double d = arr[i] - this.mean;
                varSum += d * d;
            }
            this.sd = arr.length > 1 ? (float) Math.sqrt(varSum / (arr.length - 1)) : 0f;
            this.ci95HalfWidth = arr.length > 1 ? (float) (1.96 * this.sd / Math.sqrt(arr.length)) : 0f;
            this.min = arr[0];
            this.max = arr[arr.length - 1];
            this.p10 = percentileSorted(arr, 0.10f);
            this.p50 = percentileSorted(arr, 0.50f);
            this.p90 = percentileSorted(arr, 0.90f);
        }

        private static float percentileSorted(float[] sorted, float q) {
            if (sorted.length == 0) return 0f;
            if (sorted.length == 1) return sorted[0];
            float pos = q * (sorted.length - 1);
            int lo = Math.max(0, Math.min(sorted.length - 1, (int) Math.floor(pos)));
            int hi = Math.max(0, Math.min(sorted.length - 1, (int) Math.ceil(pos)));
            float frac = pos - lo;
            return sorted[lo] * (1f - frac) + sorted[hi] * frac;
        }
    }

    public static final class ShipStats {
        public ShipDef def;
        public float survivalSec;
        public boolean aliveAtEnd;
        public float hullLostPct;
        public float armorLostPct;
        public float peakFluxPct;
        public float missileSpentPct;
        public int overloadEpisodes;
        public int ventEpisodes;
        public float inRangeTotalSec;
        public float inRangeReadySec;
        public float firingInRangeSec;
        public float gunneryUptimeInRangePct;
        // 5-way gunnery loss decomposition across non-firing in-range frames
        public float lofOccludedSec;
        public float bracketGapSec;
        public float outOfArcSec;
        public float fluxHoldSec;
        public float unexplainedHesitantSec;
        public float lofOccludedInRangePct;
        public float bracketGapInRangePct;
        public float outOfArcInRangePct;
        public float fluxHoldInRangePct;
        public float unexplainedHesitantInRangePct;
        /** Ready in-range time split by friendly line-of-fire occlusion, firing or not, and how much of each was spent firing. */
        public final LofBaseRate lofBaseRate = new LofBaseRate();
        public float playerDirectOrderSec;
        public float playerDirectOrderPct;
        public float stragglerSec;
        public float stragglerPct;
        public float isolatedUnderFireSec;
        public float mobilityVetoSec;
        public float ventVetoSec;
        public float backingOffPct;
        public float distanceTraveledSu;
        public float avgSpeedSu;
        /** Left the battle while retreating (not destroyed). */
        public boolean retreated;
    }

    /**
     * Spec 01 C2-INV-23 loss audit: the 20 s before one ship's destruction. Flux and hull are permille sampled at
     * {@code -20/-10/-5 s} and the last live frame ({@code -1} when the ship was not yet on the field).
     */
    public static final class LossAudit {
        public static final String BURST = "BURST";
        public static final String RETREAT_TOO_LATE = "RETREAT_TOO_LATE";
        public static final String BREAK_OFF_TOO_LATE = "BREAK_OFF_TOO_LATE";
        public static final String HELD_AT_HIGH_FLUX = "HELD_AT_HIGH_FLUX";
        public static final String ATTRITION = "ATTRITION";

        public ShipDef def;
        public float deathTime;
        public int fluxPmAt20 = -1;
        public int fluxPmAt10 = -1;
        public int fluxPmAt5 = -1;
        public int fluxPmLast;
        public int hullPmAt20 = -1;
        public int hullPmAt10 = -1;
        public int hullPmAt5 = -1;
        public int hullPmLast;
        /** Seconds at >= 70% flux with an enemy in range. */
        public float highFluxInRangeSec;
        /** Of those, seconds neither backing off nor retreating. */
        public float highFluxHeldSec;
        public float backingOffSec;
        /** Seconds before death the retreat began ({@code -1} = never retreated). */
        public float retreatBeforeDeathSec = -1f;
        public int fluxPmAtRetreat = -1;
        public boolean inRangeAtRetreat;
        /** Seconds before death the captain's last survival break-off began ({@code -1} = none recorded). */
        public float breakOffBeforeDeathSec = -1f;
        public boolean playerDirectOrder;
        public String intentAtDeath = "NONE";
        public float nearestEnemyDistSu = -1f;
        public String cause = ATTRITION;
    }

    /**
     * Friendly line-of-fire occlusion measured against its own baseline: how often a ship fires with a friendly hull in
     * its line of fire versus with a clear line. The attributed LOF share counts every non-firing occluded moment as
     * an occlusion loss, but ships also hold fire with a clear line, so the real cost is
     * {@code occludedShare x (P(fire | clear) - P(fire | occluded))}.
     */
    public static final class LofBaseRate {
        public float occludedSec;
        public float occludedFiringSec;
        public float clearSec;
        public float clearFiringSec;
        public float sameDivOccludedSec;
        public float otherDivOccludedSec;
        public float hulkOccludedSec;

        public void add(boolean occluded, boolean firing, float dt) {
            add(occluded, firing, dt, 0);
        }

        public void add(boolean occluded, boolean firing, float dt, int blockerKind) {
            if (occluded) {
                occludedSec += dt;
                if (firing) occludedFiringSec += dt;
                if (blockerKind == 1) sameDivOccludedSec += dt;
                else if (blockerKind == 2) otherDivOccludedSec += dt;
                else if (blockerKind == 3) hulkOccludedSec += dt;
            } else {
                clearSec += dt;
                if (firing) clearFiringSec += dt;
            }
        }

        public void addAll(LofBaseRate o) {
            if (o == null) return;
            occludedSec += o.occludedSec;
            occludedFiringSec += o.occludedFiringSec;
            clearSec += o.clearSec;
            clearFiringSec += o.clearFiringSec;
            sameDivOccludedSec += o.sameDivOccludedSec;
            otherDivOccludedSec += o.otherDivOccludedSec;
            hulkOccludedSec += o.hulkOccludedSec;
        }

        public float attributedOccludedSec() {
            return sameDivOccludedSec + otherDivOccludedSec + hulkOccludedSec;
        }

        public float otherDivShareOfOccludedPct() {
            float attr = attributedOccludedSec();
            return attr > 0.2f ? (100f * otherDivOccludedSec / attr) : 0f;
        }

        public float sameDivShareOfOccludedPct() {
            float attr = attributedOccludedSec();
            return attr > 0.2f ? (100f * sameDivOccludedSec / attr) : 0f;
        }

        public float totalSec() {
            return occludedSec + clearSec;
        }

        public float occludedSharePct() {
            float t = totalSec();
            return t > 0.2f ? 100f * occludedSec / t : 0f;
        }

        public float fireRateOccludedPct() {
            return occludedSec > 0.2f ? 100f * occludedFiringSec / occludedSec : 0f;
        }

        public float fireRateClearPct() {
            return clearSec > 0.2f ? 100f * clearFiringSec / clearSec : 0f;
        }

        /** Percentage points of ready in-range time lost to occlusion; 0 until both states have at least 2s of samples. */
        public float realLossPts() {
            if (occludedSec < 2f || clearSec < 2f) return 0f;
            return Math.max(0f, occludedSharePct() * 0.01f * (fireRateClearPct() - fireRateOccludedPct()));
        }
    }

    public static final class DivisionStats {
        public DivDef def;
        public float activeSec;
        public int intentTransitions;
        public float intentTransitionsPerMin;
        public int rapidFlipCount; // dwell < 3.0s
        public float minIntentDwellSec;
        public float medianIntentDwellSec;
        public String dominantIntent = "NONE";
        public float cohesionCompliancePct; // spread <= 1.15 * limit
        public float p50SpreadRatio;
        public float p90SpreadRatio;
        // Standoff error strictly during in-contact engagement (dist <= 1.65x standoff) vs approach march closing speed
        public float inContactSec;
        public float standoffSignedErrorMeanSu;
        public float standoffAbsErrorP90Su;
        public float leadShipGunRangeOffsetMeanSu;
        public float medianShipGunRangeOffsetMeanSu;
        public float approachMarchSec;
        public float approachClosingSpeedMeanSu;
        public float stationClosingSpeedMeanSu;
        public float playerOrderSharePct;
        public float mainEffortSharePct;
        public float overkilledTargetSharePct;
        public int highFluxEpisodes;
        public int highFluxRecoveredCount;
        public float highFluxRecoveryPct;
    }

    public static final class FleetStats {
        public float lanchesterFocusIndexMean;
        public float lanchesterFocusIndexP50;
        public float fireConcentrationHerfindahlMean;
        public int ezEvaluatedFrames;
        public int ezSuperiorityFrames;
        public int ezMiscalibratedSuperiorityFrames;
        public float ezCalibrationAccuracyPct;
        public int enemyEzEvaluatedFrames;
        public int enemyEzSuperiorityFrames;
        public int enemyEzMiscalibratedSuperiorityFrames;
        public float enemyEzCalibrationAccuracyPct;
        // Continuous 15s persistent-EZ TSF arrival calibration, center drift, and single-linkage h15s==0% diagnostic
        public int ezContinuousMatchedPairs;
        public float ezArrivalActualOverPredP50 = 1.0f;
        public float ezCenterDriftP50Su;
        public float ezHostile15sZeroPct;
        public int enemyEzContinuousMatchedPairs;
        public float enemyEzArrivalActualOverPredP50 = 1.0f;
        public float enemyEzHostile15sZeroPct;
        // StrikePlan staged vs bypassed episode funnel
        public int playerStrikeEpisodesTotal;
        public int playerStrikeEpisodesStaged;
        public int playerStrikeEpisodesBypassed;
        public int enemyStrikeEpisodesTotal;
        public int enemyStrikeEpisodesStaged;
        public int enemyStrikeEpisodesBypassed;
        public int playerStrikeStagingFrames;
        public int playerStrikeCommittedFrames;
        public int enemyStrikeStagingFrames;
        public int enemyStrikeCommittedFrames;
        /** EXECUTE_STRIKE order compliance: division-seconds under the order, by intent held (side 0 player, side 1 enemy). */
        public final Map<String, Float> playerStrikeOrderIntentSec = new TreeMap<String, Float>();
        public final Map<String, Float> enemyStrikeOrderIntentSec = new TreeMap<String, Float>();
        public float playerStrikeOrderSec;
        public float enemyStrikeOrderSec;
        public float playerStrikeOrderStruckSec;
        public float enemyStrikeOrderStruckSec;
        /** v3: median local force ratio of divisions holding a non-strike intent under the order (NaN when unknown). */
        public float playerStrikeDeclinedLfrP50 = Float.NaN;
        public float enemyStrikeDeclinedLfrP50 = Float.NaN;
        public int playerVoidstrikePackagesSeen;
        public int playerVoidstrikeTargetReachedCount;
        public float playerVoidstrikeFighterLossPct;
        public int enemyVoidstrikePackagesSeen;
        public int enemyVoidstrikeTargetReachedCount;
        public float playerObjectiveSharePct;
        public float playerWarroomOrderSharePct;
        public float playerOtcDisruptedSec;
        public float enemyOtcDisruptedSec;
        public float c2FrameP50Ms;
        public float c2FrameP95Ms;
        public float c2FrameMaxMs;
        public float captain60HzAvgMs;
    }

    public static final class BattleStatisticalReport {
        public RecordedBattle battle;
        public final List<ShipStats> shipStats = new ArrayList<ShipStats>();
        public final List<DivisionStats> divisionStats = new ArrayList<DivisionStats>();
        public final FleetStats fleetStats = new FleetStats();

        public Distribution playerShipGunneryUptime;
        public Distribution enemyShipGunneryUptime;
        public Distribution playerShipUnexplainedHesitantPct;
        public Distribution playerShipLofOccludedPct;
        public Distribution playerShipBracketGapPct;
        public final LofBaseRate playerLofBaseRate = new LofBaseRate();
        public final LofBaseRate enemyLofBaseRate = new LofBaseRate();
        public Distribution playerShipStragglerPct;
        public Distribution playerShipPeakFluxPct;
        public Distribution playerDivSpreadRatioP50;
        public Distribution playerDivIntentFlipsPerMin;
        /** Spec 01 C2-INV-23: one entry per destroyed ship (retreated ships are not losses). */
        public final List<LossAudit> lossAudits = new ArrayList<LossAudit>();

        public final List<String> anomalies = new ArrayList<String>();

        public String formatTextSummary() {
            StringBuilder sb = new StringBuilder(6144);
            sb.append("================================================================================\n");
            sb.append(String.format(
                    Locale.ROOT,
                    "BATTLE FLIGHT-RECORDER REPORT (v%d): %s | outcome=%s | duration=%.1fs | frames=%d (dt=%.2fs)\n",
                    battle.version, battle.sourceLabel, battle.outcome, battle.duration, battle.frames.size(), battle.sampleDt));
            sb.append(String.format(
                    Locale.ROOT,
                    "Doctrine: P[auth=%s, conduct=%s, conv=%b, geom=%s, succ=%d] vs E[%s: auth=%s, conduct=%s, conv=%b, geom=%s, succ=%d] | wScale=%.2fx\n",
                    battle.playerAuth, battle.playerConduct, battle.playerConv, battle.playerGeom, battle.playerSucc,
                    battle.enemyFaction, battle.enemyAuth, battle.enemyConduct, battle.enemyConv, battle.enemyGeom, battle.enemySucc,
                    battle.wScale));
            sb.append(String.format(
                    Locale.ROOT,
                    "DP Summary: Player(surv=%.0f, lost=%.0f, ret=%.0f) vs Enemy(surv=%.0f, lost=%.0f, ret=%.0f)\n",
                    battle.dpSummary[0], battle.dpSummary[1], battle.dpSummary[2],
                    battle.dpSummary[3], battle.dpSummary[4], battle.dpSummary[5]));
            sb.append("--------------------------------------------------------------------------------\n");
            sb.append(String.format(
                    Locale.ROOT,
                    "[TIER 3 — FLEET & OTC] LanchesterFocus(mean=%.2fx, p50=%.2fx) | FireHerfindahl=%.2f | ObjShare=%.1f%% | WarroomOrderShare=%.1f%%\n",
                    fleetStats.lanchesterFocusIndexMean,
                    fleetStats.lanchesterFocusIndexP50,
                    fleetStats.fireConcentrationHerfindahlMean,
                    fleetStats.playerObjectiveSharePct,
                    fleetStats.playerWarroomOrderSharePct));
            sb.append(String.format(
                    Locale.ROOT,
                    "  Side-0 EngagementZone 15s Calibration: evaluated=%d, supPredicted=%d, miscalibrated=%d, accuracy=%.1f%% | TSF-ArrivalP50=%.2fx, DriftP50=%.0fu, h15sZero=%.1f%% (pairs=%d)\n",
                    fleetStats.ezEvaluatedFrames,
                    fleetStats.ezSuperiorityFrames,
                    fleetStats.ezMiscalibratedSuperiorityFrames,
                    fleetStats.ezCalibrationAccuracyPct,
                    fleetStats.ezArrivalActualOverPredP50,
                    fleetStats.ezCenterDriftP50Su,
                    fleetStats.ezHostile15sZeroPct,
                    fleetStats.ezContinuousMatchedPairs));
            if (fleetStats.enemyEzEvaluatedFrames > 0) {
                sb.append(String.format(
                        Locale.ROOT,
                        "  Side-1 Enemy EZ 15s Calibration:       evaluated=%d, supPredicted=%d, miscalibrated=%d, accuracy=%.1f%% | TSF-ArrivalP50=%.2fx, h15sZero=%.1f%% (pairs=%d)\n",
                        fleetStats.enemyEzEvaluatedFrames,
                        fleetStats.enemyEzSuperiorityFrames,
                        fleetStats.enemyEzMiscalibratedSuperiorityFrames,
                        fleetStats.enemyEzCalibrationAccuracyPct,
                        fleetStats.enemyEzArrivalActualOverPredP50,
                        fleetStats.enemyEzHostile15sZeroPct,
                        fleetStats.enemyEzContinuousMatchedPairs));
            }
            if (fleetStats.playerStrikeStagingFrames + fleetStats.playerStrikeCommittedFrames
                    + fleetStats.playerStrikeEpisodesTotal + fleetStats.enemyStrikeEpisodesTotal
                    + fleetStats.playerVoidstrikePackagesSeen + fleetStats.enemyVoidstrikePackagesSeen > 0) {
                sb.append(String.format(
                        Locale.ROOT,
                        "  Strike & Voidstrike Funnel: P-Strike(ep=%d[staged=%d,bypass=%d], stage=%df, commit=%df) E-Strike(ep=%d[staged=%d,bypass=%d], stage=%df, commit=%df) | P-Voidstrikes=%d(reached=%d, ftrLoss=%.0f%%) E-Voidstrikes=%d(reached=%d)\n",
                        fleetStats.playerStrikeEpisodesTotal, fleetStats.playerStrikeEpisodesStaged, fleetStats.playerStrikeEpisodesBypassed,
                        fleetStats.playerStrikeStagingFrames, fleetStats.playerStrikeCommittedFrames,
                        fleetStats.enemyStrikeEpisodesTotal, fleetStats.enemyStrikeEpisodesStaged, fleetStats.enemyStrikeEpisodesBypassed,
                        fleetStats.enemyStrikeStagingFrames, fleetStats.enemyStrikeCommittedFrames,
                        fleetStats.playerVoidstrikePackagesSeen, fleetStats.playerVoidstrikeTargetReachedCount,
                        fleetStats.playerVoidstrikeFighterLossPct,
                        fleetStats.enemyVoidstrikePackagesSeen, fleetStats.enemyVoidstrikeTargetReachedCount));
            }
            if (fleetStats.playerStrikeOrderSec + fleetStats.enemyStrikeOrderSec >= 0.25f) {
                sb.append("  EXECUTE_STRIKE Compliance: ")
                        .append(formatStrikeCompliance("P", fleetStats.playerStrikeOrderSec, fleetStats.playerStrikeOrderStruckSec,
                                fleetStats.playerStrikeOrderIntentSec, fleetStats.playerStrikeDeclinedLfrP50))
                        .append(' ')
                        .append(formatStrikeCompliance("E", fleetStats.enemyStrikeOrderSec, fleetStats.enemyStrikeOrderStruckSec,
                                fleetStats.enemyStrikeOrderIntentSec, fleetStats.enemyStrikeDeclinedLfrP50));
                if (battle.version < 3) {
                    sb.append(" [pre-v3 replay: orders may have expired, no force ratio]");
                }
                sb.append('\n');
            }
            sb.append(String.format(
                    Locale.ROOT,
                    "  Performance: C2 Stage Frame P50=%.2fms, P95=%.2fms, Max=%.2fms | 60Hz Avg=%.2fms | Disrupted(P=%.1fs, E=%.1fs)\n",
                    fleetStats.c2FrameP50Ms, fleetStats.c2FrameP95Ms, fleetStats.c2FrameMaxMs,
                    fleetStats.captain60HzAvgMs, fleetStats.playerOtcDisruptedSec, fleetStats.enemyOtcDisruptedSec));

            sb.append("--------------------------------------------------------------------------------\n");
            sb.append(String.format(
                    Locale.ROOT,
                    "[TIER 2 — DIVISIONS] Player SpreadRatio P50=%.2f (P90=%.2f) | Flips/min Mean=%.2f\n",
                    playerDivSpreadRatioP50.p50, playerDivSpreadRatioP50.p90, playerDivIntentFlipsPerMin.mean));
            for (int i = 0; i < divisionStats.size(); i++) {
                DivisionStats ds = divisionStats.get(i);
                if (ds.activeSec <= 0.5f) continue;
                String standoffStr = ds.inContactSec >= 1.0f
                        ? String.format(Locale.ROOT, "%+4.0fu(lead=%+4.0fu,med=%+4.0fu)",
                                ds.standoffSignedErrorMeanSu, ds.leadShipGunRangeOffsetMeanSu, ds.medianShipGunRangeOffsetMeanSu)
                        : "         no-contact         ";
                sb.append(String.format(
                        Locale.ROOT,
                        "  [%s] %-25s arch=%-19s coh=%3.0f%% sprd(%.2f/%.2f) flips=%4.1f/m(r=%d) contactErr=%s close=%+4.0f(stn=%+4.0f)su/s dom=%s\n",
                        ds.def.side == 0 ? (ds.def.ally ? "ALLY" : "PLYR") : "ENMY",
                        truncate(ds.def.name, 25),
                        truncate(ds.def.archetype, 19),
                        ds.cohesionCompliancePct,
                        ds.p50SpreadRatio,
                        ds.p90SpreadRatio,
                        ds.intentTransitionsPerMin,
                        ds.rapidFlipCount,
                        standoffStr,
                        ds.approachClosingSpeedMeanSu,
                        ds.stationClosingSpeedMeanSu,
                        ds.dominantIntent));
            }

            sb.append("--------------------------------------------------------------------------------\n");
            sb.append(String.format(
                    Locale.ROOT,
                    "[TIER 1 — SHIPS] Player GunneryUptime(mean=%.1f%%, p50=%.1f%%, p10=%.1f%%) vs Enemy(mean=%.1f%%) | GunneryLoss[LOF=%.1f%%, BrkGap=%.1f%%, UnexplHes=%.1f%%] | Strag=%.1f%%\n",
                    playerShipGunneryUptime.mean, playerShipGunneryUptime.p50, playerShipGunneryUptime.p10,
                    enemyShipGunneryUptime.mean,
                    playerShipLofOccludedPct != null ? playerShipLofOccludedPct.mean : 0f,
                    playerShipBracketGapPct != null ? playerShipBracketGapPct.mean : 0f,
                    playerShipUnexplainedHesitantPct != null ? playerShipUnexplainedHesitantPct.mean : 0f,
                    playerShipStragglerPct.mean));
            sb.append(String.format(
                    Locale.ROOT,
                    "  Friendly LOF vs clear-line baseline: P(occluded=%.1f%% [otherDiv=%.0f%%,sameDiv=%.0f%%], fire %.1f%% occluded vs %.1f%% clear, real loss=%.1f pts) E(occluded=%.1f%% [otherDiv=%.0f%%], fire %.1f%% vs %.1f%%, real loss=%.1f pts)\n",
                    playerLofBaseRate.occludedSharePct(), playerLofBaseRate.otherDivShareOfOccludedPct(), playerLofBaseRate.sameDivShareOfOccludedPct(),
                    playerLofBaseRate.fireRateOccludedPct(), playerLofBaseRate.fireRateClearPct(), playerLofBaseRate.realLossPts(),
                    enemyLofBaseRate.occludedSharePct(), enemyLofBaseRate.otherDivShareOfOccludedPct(),
                    enemyLofBaseRate.fireRateOccludedPct(), enemyLofBaseRate.fireRateClearPct(), enemyLofBaseRate.realLossPts()));
            for (int i = 0; i < shipStats.size(); i++) {
                ShipStats ss = shipStats.get(i);
                if (ss.def.side != 0 || ss.survivalSec <= 0.5f) continue;
                sb.append(String.format(
                        Locale.ROOT,
                        "  [PLYR] %-21s (%-13s %3.0fDP) gunUp=%5.1f%%(%3.0fs) loss[lof=%3.0f%%(real %2.0f),brk=%3.0f%%,arc=%2.0f%%,hes=%3.0f%%] pkFlx=%3.0f%% ovl=%d vnt=%d strag=%4.1f%% hullLost=%3.0f%% %s\n",
                        truncate(ss.def.name, 21),
                        truncate(ss.def.hullId, 13),
                        ss.def.dp,
                        ss.gunneryUptimeInRangePct,
                        ss.inRangeReadySec,
                        ss.lofOccludedInRangePct,
                        ss.lofBaseRate.realLossPts(),
                        ss.bracketGapInRangePct,
                        ss.outOfArcInRangePct,
                        ss.unexplainedHesitantInRangePct,
                        ss.peakFluxPct,
                        ss.overloadEpisodes,
                        ss.ventEpisodes,
                        ss.stragglerPct,
                        ss.hullLostPct,
                        ss.aliveAtEnd ? "SURVIVED" : (ss.retreated ? "RETREATED" : "LOST")));
            }

            appendLossAudit(sb);

            sb.append("--------------------------------------------------------------------------------\n");
            sb.append(String.format(Locale.ROOT, "[ANOMALY AUDIT] %d anomalies flagged:\n", anomalies.size()));
            if (anomalies.isEmpty()) {
                sb.append("  None — all gunnery, cohesion, intent-stability, and Engagement Zone calibration gates clean.\n");
            } else {
                for (int i = 0; i < anomalies.size(); i++) {
                    sb.append("  ! ").append(anomalies.get(i)).append('\n');
                }
            }
            sb.append("================================================================================\n");
            return sb.toString();
        }

        private void appendLossAudit(StringBuilder sb) {
            sb.append("--------------------------------------------------------------------------------\n");
            int pLost = 0;
            int eLost = 0;
            java.util.Map<String, Integer> pCauses = new java.util.LinkedHashMap<String, Integer>();
            java.util.Map<String, Integer> eCauses = new java.util.LinkedHashMap<String, Integer>();
            for (int i = 0; i < lossAudits.size(); i++) {
                LossAudit la = lossAudits.get(i);
                java.util.Map<String, Integer> m = (la.def.side == 0) ? pCauses : eCauses;
                if (la.def.side == 0) pLost++; else eLost++;
                Integer c = m.get(la.cause);
                m.put(la.cause, Integer.valueOf(c == null ? 1 : c.intValue() + 1));
            }
            sb.append(String.format(Locale.ROOT,
                    "[LOSS AUDIT] destroyed P=%d %s | E=%d %s\n", pLost, pCauses, eLost, eCauses));
            for (int pass = 0; pass < 2; pass++) {
                for (int i = 0; i < lossAudits.size(); i++) {
                    LossAudit la = lossAudits.get(i);
                    if ((pass == 0) != (la.def.side == 0)) continue;
                    sb.append(String.format(Locale.ROOT,
                            "  [%s] %-21s (%-13s) t=%6.1fs %-18s flux %s hull %s (-20/-10/-5/last) | hiFlux in range %4.1fs (held %4.1fs) backOff %4.1fs",
                            la.def.side == 0 ? "PLYR" : "ENMY",
                            truncate(la.def.name, 21),
                            truncate(la.def.hullId, 13),
                            la.deathTime,
                            la.cause,
                            formatPermilleTrail(la.fluxPmAt20, la.fluxPmAt10, la.fluxPmAt5, la.fluxPmLast),
                            formatPermilleTrail(la.hullPmAt20, la.hullPmAt10, la.hullPmAt5, la.hullPmLast),
                            la.highFluxInRangeSec,
                            la.highFluxHeldSec,
                            la.backingOffSec));
                    if (la.retreatBeforeDeathSec >= 0f) {
                        sb.append(String.format(Locale.ROOT, " | retreat T-%.1fs at %d%% flux%s",
                                la.retreatBeforeDeathSec, Math.round(la.fluxPmAtRetreat * 0.1f),
                                la.inRangeAtRetreat ? " in range" : ""));
                    }
                    if (la.breakOffBeforeDeathSec >= 0f) {
                        sb.append(String.format(Locale.ROOT, " | break-off T-%.1fs", la.breakOffBeforeDeathSec));
                    }
                    sb.append(" | ").append(la.intentAtDeath);
                    if (la.playerDirectOrder) sb.append(" | direct order");
                    sb.append('\n');
                }
            }
        }

        private static String formatPermilleTrail(int a, int b, int c, int d) {
            return pctOrDash(a) + ">" + pctOrDash(b) + ">" + pctOrDash(c) + ">" + pctOrDash(d);
        }

        private static String pctOrDash(int permille) {
            return permille < 0 ? "--" : String.valueOf(Math.round(permille * 0.1f)) + "%";
        }

        private static String truncate(String s, int maxLen) {
            if (s == null) return "";
            return s.length() <= maxLen ? s : s.substring(0, maxLen - 1) + "~";
        }
    }

    // =========================================================================
    // 2B. STREAMING MULTI-BATTLE COHORT AGGREGATOR (100-BATTLE TOURNAMENTS)
    // =========================================================================

    public static final class HullCohortRow {
        public String hullId;
        public final List<Float> gunUptimes = new ArrayList<Float>();
        public final List<Float> lofPcts = new ArrayList<Float>();
        public final List<Float> bracketPcts = new ArrayList<Float>();
        public final List<Float> hesitantPcts = new ArrayList<Float>();
        public final List<Float> stragPcts = new ArrayList<Float>();
        public final List<Float> hullLostPcts = new ArrayList<Float>();
        public int appearances = 0;
        public int survivedCount = 0;
        public int overloadTotal = 0;
    }

    public static final class ArchetypeCohortRow {
        public String archetype;
        public final List<Float> cohesionPcts = new ArrayList<Float>();
        public final List<Float> spreadP50s = new ArrayList<Float>();
        public final List<Float> flipsPerMin = new ArrayList<Float>();
        public final List<Float> inContactStandoffErrs = new ArrayList<Float>();
        public final List<Float> inContactLeadRangeOffsets = new ArrayList<Float>();
        public final List<Float> inContactMedRangeOffsets = new ArrayList<Float>();
        public final List<Float> stationClosingSpeeds = new ArrayList<Float>();
        public int appearances = 0;
        public int rapidFlipTotal = 0;
    }

    public static final class CohortAccumulator {
        public final String cohortTitle;
        public int battleCount = 0;
        public int side0Wins = 0;
        public int side1Wins = 0;
        public int drawsOrCaps = 0;
        public final List<Float> durationsSec = new ArrayList<Float>();
        public final List<Float> side0DpExchangeRatios = new ArrayList<Float>();
        public final List<Float> lanchesterFocusMeans = new ArrayList<Float>();
        public final List<Float> fireHerfindahlMeans = new ArrayList<Float>();
        public final List<Float> ezCalibrationAccuracies = new ArrayList<Float>();
        public final List<Float> enemyEzCalibrationAccuracies = new ArrayList<Float>();
        public final List<Float> ezArrivalRatioP50s = new ArrayList<Float>();
        public final List<Float> ezCenterDriftP50s = new ArrayList<Float>();
        public final List<Float> ezHostile15sZeroPcts = new ArrayList<Float>();
        public int pStrikeEpisodesTotal = 0;
        public int pStrikeEpisodesStaged = 0;
        public int pStrikeEpisodesBypassed = 0;
        public int eStrikeEpisodesTotal = 0;
        public int eStrikeEpisodesStaged = 0;
        public int eStrikeEpisodesBypassed = 0;
        public final List<Float> c2MaxFrameMs = new ArrayList<Float>();
        public final List<Float> side0ShipGunUptimes = new ArrayList<Float>();
        public final List<Float> side1ShipGunUptimes = new ArrayList<Float>();
        public final List<Float> side0LofOccludedPcts = new ArrayList<Float>();
        public final List<Float> side0BracketGapPcts = new ArrayList<Float>();
        public final List<Float> side0UnexplainedHesitantPcts = new ArrayList<Float>();
        public final LofBaseRate side0LofBaseRate = new LofBaseRate();
        public final List<Float> side0StragglerPcts = new ArrayList<Float>();
        public final List<Float> side0DivSpreadP50s = new ArrayList<Float>();
        public final List<Float> side0DivFlipsPerMin = new ArrayList<Float>();

        public final Map<String, HullCohortRow> hullRows = new TreeMap<String, HullCohortRow>();
        public final Map<String, ArchetypeCohortRow> archetypeRows = new TreeMap<String, ArchetypeCohortRow>();
        public final Map<String, Integer> anomalyCountsByType = new TreeMap<String, Integer>();
        public int totalAnomalies = 0;

        public String worstAnomalyBattleLabel = null;
        public int worstAnomalyCount = 0;

        public CohortAccumulator(String cohortTitle) {
            this.cohortTitle = cohortTitle != null ? cohortTitle : "Multi-Battle Cohort";
        }

        public void addBattleReport(BattleStatisticalReport rep) {
            if (rep == null || rep.battle == null) return;
            RecordedBattle b = rep.battle;
            battleCount++;
            String out = b.outcome != null ? b.outcome.toUpperCase(Locale.ROOT) : "";
            if (out.contains("PLAYER") || out.contains("SIDE0") || out.contains("P0_WIN") || out.equals("WIN")) {
                side0Wins++;
            } else if (out.contains("ENEMY") || out.contains("SIDE1") || out.contains("P1_WIN") || out.contains("DEFEAT") || out.contains("LOSS")) {
                side1Wins++;
            } else {
                drawsOrCaps++;
            }

            durationsSec.add(Float.valueOf(b.duration));
            float pLost = Math.max(1f, b.dpSummary[1]);
            float eLost = Math.max(0f, b.dpSummary[4]);
            side0DpExchangeRatios.add(Float.valueOf(eLost / pLost));

            lanchesterFocusMeans.add(Float.valueOf(rep.fleetStats.lanchesterFocusIndexMean));
            if (rep.fleetStats.fireConcentrationHerfindahlMean > 0f) {
                fireHerfindahlMeans.add(Float.valueOf(rep.fleetStats.fireConcentrationHerfindahlMean));
            }
            if (rep.fleetStats.ezSuperiorityFrames > 0) {
                ezCalibrationAccuracies.add(Float.valueOf(rep.fleetStats.ezCalibrationAccuracyPct));
            }
            if (rep.fleetStats.enemyEzSuperiorityFrames > 0) {
                enemyEzCalibrationAccuracies.add(Float.valueOf(rep.fleetStats.enemyEzCalibrationAccuracyPct));
            }
            if (rep.fleetStats.ezContinuousMatchedPairs > 0) {
                ezArrivalRatioP50s.add(Float.valueOf(rep.fleetStats.ezArrivalActualOverPredP50));
                ezCenterDriftP50s.add(Float.valueOf(rep.fleetStats.ezCenterDriftP50Su));
            }
            if (rep.fleetStats.ezEvaluatedFrames > 0) {
                ezHostile15sZeroPcts.add(Float.valueOf(rep.fleetStats.ezHostile15sZeroPct));
            }
            pStrikeEpisodesTotal += rep.fleetStats.playerStrikeEpisodesTotal;
            pStrikeEpisodesStaged += rep.fleetStats.playerStrikeEpisodesStaged;
            pStrikeEpisodesBypassed += rep.fleetStats.playerStrikeEpisodesBypassed;
            eStrikeEpisodesTotal += rep.fleetStats.enemyStrikeEpisodesTotal;
            eStrikeEpisodesStaged += rep.fleetStats.enemyStrikeEpisodesStaged;
            eStrikeEpisodesBypassed += rep.fleetStats.enemyStrikeEpisodesBypassed;
            if (rep.fleetStats.c2FrameMaxMs > 0f) {
                c2MaxFrameMs.add(Float.valueOf(rep.fleetStats.c2FrameMaxMs));
            }
            side0LofBaseRate.addAll(rep.playerLofBaseRate);

            for (int i = 0; i < rep.shipStats.size(); i++) {
                ShipStats ss = rep.shipStats.get(i);
                if (ss == null || ss.def == null || ss.survivalSec < 2.0f) continue;
                if (ss.def.side == 0) {
                    if (ss.inRangeReadySec >= 4.0f) {
                        side0ShipGunUptimes.add(Float.valueOf(ss.gunneryUptimeInRangePct));
                        side0LofOccludedPcts.add(Float.valueOf(ss.lofOccludedInRangePct));
                        side0BracketGapPcts.add(Float.valueOf(ss.bracketGapInRangePct));
                        side0UnexplainedHesitantPcts.add(Float.valueOf(ss.unexplainedHesitantInRangePct));
                    }
                    side0StragglerPcts.add(Float.valueOf(ss.stragglerPct));

                    String hKey = ss.def.hullId != null ? ss.def.hullId : "unknown";
                    HullCohortRow hr = hullRows.get(hKey);
                    if (hr == null) {
                        hr = new HullCohortRow();
                        hr.hullId = hKey;
                        hullRows.put(hKey, hr);
                    }
                    hr.appearances++;
                    if (ss.aliveAtEnd) hr.survivedCount++;
                    hr.overloadTotal += ss.overloadEpisodes;
                    hr.hullLostPcts.add(Float.valueOf(ss.hullLostPct));
                    hr.stragPcts.add(Float.valueOf(ss.stragglerPct));
                    if (ss.inRangeReadySec >= 4.0f) {
                        hr.gunUptimes.add(Float.valueOf(ss.gunneryUptimeInRangePct));
                        hr.lofPcts.add(Float.valueOf(ss.lofOccludedInRangePct));
                        hr.bracketPcts.add(Float.valueOf(ss.bracketGapInRangePct));
                        hr.hesitantPcts.add(Float.valueOf(ss.unexplainedHesitantInRangePct));
                    }
                } else {
                    if (ss.inRangeReadySec >= 4.0f) {
                        side1ShipGunUptimes.add(Float.valueOf(ss.gunneryUptimeInRangePct));
                    }
                }
            }

            for (int i = 0; i < rep.divisionStats.size(); i++) {
                DivisionStats ds = rep.divisionStats.get(i);
                if (ds == null || ds.def == null || ds.activeSec < 5.0f) continue;
                if (ds.def.side == 0) {
                    side0DivSpreadP50s.add(Float.valueOf(ds.p50SpreadRatio));
                    side0DivFlipsPerMin.add(Float.valueOf(ds.intentTransitionsPerMin));
                    String aKey = ds.def.archetype != null ? ds.def.archetype : "CRUISER_DIVISION";
                    ArchetypeCohortRow ar = archetypeRows.get(aKey);
                    if (ar == null) {
                        ar = new ArchetypeCohortRow();
                        ar.archetype = aKey;
                        archetypeRows.put(aKey, ar);
                    }
                    ar.appearances++;
                    ar.rapidFlipTotal += ds.rapidFlipCount;
                    ar.cohesionPcts.add(Float.valueOf(ds.cohesionCompliancePct));
                    ar.spreadP50s.add(Float.valueOf(ds.p50SpreadRatio));
                    ar.flipsPerMin.add(Float.valueOf(ds.intentTransitionsPerMin));
                    if (ds.inContactSec >= 2.0f) {
                        ar.inContactStandoffErrs.add(Float.valueOf(ds.standoffSignedErrorMeanSu));
                        ar.inContactLeadRangeOffsets.add(Float.valueOf(ds.leadShipGunRangeOffsetMeanSu));
                        ar.inContactMedRangeOffsets.add(Float.valueOf(ds.medianShipGunRangeOffsetMeanSu));
                    }
                    if (Math.abs(ds.stationClosingSpeedMeanSu) > 0.01f) {
                        ar.stationClosingSpeeds.add(Float.valueOf(ds.stationClosingSpeedMeanSu));
                    }
                }
            }

            int anomsInBattle = rep.anomalies.size();
            totalAnomalies += anomsInBattle;
            if (anomsInBattle > worstAnomalyCount) {
                worstAnomalyCount = anomsInBattle;
                worstAnomalyBattleLabel = b.sourceLabel;
            }
            for (int i = 0; i < rep.anomalies.size(); i++) {
                String a = rep.anomalies.get(i);
                int rbIdx = a.indexOf(']');
                String tag = (a.startsWith("[") && rbIdx > 1) ? a.substring(0, rbIdx + 1) : "[OTHER]";
                Integer prev = anomalyCountsByType.get(tag);
                anomalyCountsByType.put(tag, Integer.valueOf((prev != null ? prev.intValue() : 0) + 1));
            }
        }

        public String formatCohortSummary() {
            StringBuilder sb = new StringBuilder(6144);
            Distribution durDist = new Distribution(durationsSec);
            Distribution dpExDist = new Distribution(side0DpExchangeRatios);
            Distribution lanchDist = new Distribution(lanchesterFocusMeans);
            Distribution hhiDist = new Distribution(fireHerfindahlMeans);
            Distribution ezDist = new Distribution(ezCalibrationAccuracies);
            Distribution eEzDist = new Distribution(enemyEzCalibrationAccuracies);
            Distribution ezArrDist = new Distribution(ezArrivalRatioP50s);
            Distribution ezDriftDist = new Distribution(ezCenterDriftP50s);
            Distribution ezZeroDist = new Distribution(ezHostile15sZeroPcts);
            Distribution pGunDist = new Distribution(side0ShipGunUptimes);
            Distribution eGunDist = new Distribution(side1ShipGunUptimes);
            Distribution lofDist = new Distribution(side0LofOccludedPcts);
            Distribution brkDist = new Distribution(side0BracketGapPcts);
            Distribution hesDist = new Distribution(side0UnexplainedHesitantPcts);
            Distribution stragDist = new Distribution(side0StragglerPcts);
            Distribution sprdDist = new Distribution(side0DivSpreadP50s);
            Distribution flipDist = new Distribution(side0DivFlipsPerMin);

            float winRatePct = battleCount > 0 ? (100f * side0Wins / battleCount) : 0f;
            float winRateCi95 = battleCount > 1
                    ? (float) (196.0 * Math.sqrt((winRatePct * 0.01) * (1.0 - winRatePct * 0.01) / battleCount))
                    : 0f;

            sb.append("################################################################################\n");
            sb.append(String.format(
                    Locale.ROOT,
                    "COHORT STATISTICAL REPORT: %s (N=%d battles)\n",
                    cohortTitle, battleCount));
            sb.append(String.format(
                    Locale.ROOT,
                    "Outcome: Side-0 Wins=%d (%.1f%% ±%.1f%% 95%%CI) | Side-1 Wins=%d | Draws/Caps=%d\n",
                    side0Wins, winRatePct, winRateCi95, side1Wins, drawsOrCaps));
            sb.append(String.format(
                    Locale.ROOT,
                    "Duration: Mean=%.1fs (±%.1fs CI, SD=%.1fs, P10=%.1fs, P50=%.1fs, P90=%.1fs) | DP Exchange Ratio: Mean=%.2fx (P50=%.2fx)\n",
                    durDist.mean, durDist.ci95HalfWidth, durDist.sd, durDist.p10, durDist.p50, durDist.p90,
                    dpExDist.mean, dpExDist.p50));
            sb.append("--------------------------------------------------------------------------------\n");
            sb.append(String.format(
                    Locale.ROOT,
                    "[COHORT TIER 3 — FLEET & OTC] LanchesterFocus=%.2fx (±%.2f) | FireHHI=%.2f | EZ-15s Acc: P0=%.1f%% (n=%d), P1=%.1f%% (n=%d)\n",
                    lanchDist.mean, lanchDist.ci95HalfWidth, hhiDist.mean,
                    ezDist.count > 0 ? ezDist.mean : 100f, ezDist.count,
                    eEzDist.count > 0 ? eEzDist.mean : 100f, eEzDist.count));
            sb.append(String.format(
                    Locale.ROOT,
                    "  EZ Continuous 15s & Strikes: TSF-ArrivalP50=%.2fx, DriftP50=%.0fu, h15sZero=%.1f%% | P-StrikeEp=%d[staged=%d,bypass=%d] E-StrikeEp=%d[staged=%d,bypass=%d]\n",
                    ezArrDist.count > 0 ? ezArrDist.mean : 1.0f,
                    ezDriftDist.mean,
                    ezZeroDist.mean,
                    pStrikeEpisodesTotal, pStrikeEpisodesStaged, pStrikeEpisodesBypassed,
                    eStrikeEpisodesTotal, eStrikeEpisodesStaged, eStrikeEpisodesBypassed));
            sb.append(String.format(
                    Locale.ROOT,
                    "[COHORT TIER 2 — DIVISIONS]   SpreadRatio P50: Mean=%.2f (P10=%.2f, P50=%.2f, P90=%.2f) | IntentFlips/min: Mean=%.2f (P90=%.2f)\n",
                    sprdDist.mean, sprdDist.p10, sprdDist.p50, sprdDist.p90, flipDist.mean, flipDist.p90));
            for (ArchetypeCohortRow ar : archetypeRows.values()) {
                Distribution cD = new Distribution(ar.cohesionPcts);
                Distribution sD = new Distribution(ar.spreadP50s);
                Distribution fD = new Distribution(ar.flipsPerMin);
                Distribution eD = new Distribution(ar.inContactStandoffErrs);
                Distribution lrD = new Distribution(ar.inContactLeadRangeOffsets);
                Distribution mrD = new Distribution(ar.inContactMedRangeOffsets);
                Distribution scD = new Distribution(ar.stationClosingSpeeds);
                sb.append(String.format(
                        Locale.ROOT,
                        "  [ARCH] %-24s n=%3d coh=%.0f%% spreadP50=%.2f(P90=%.2f) flips=%.1f/m(rapid=%d) centErr=%+.0fu(leadRng=%+.0fu,medRng=%+.0fu) stnClose=%+.0fsu/s\n",
                        ar.archetype, ar.appearances, cD.mean, sD.mean, sD.p90, fD.mean, ar.rapidFlipTotal,
                        eD.mean, lrD.mean, mrD.mean, scD.mean));
            }
            sb.append(String.format(
                    Locale.ROOT,
                    "[COHORT TIER 1 — SHIPS]       GunneryUptime: P0=%.1f%% (±%.1f%%, P10=%.1f%%, P50=%.1f%%) vs P1=%.1f%% | NonFiring[LOF=%.1f%%, BrkGap=%.1f%%, UnexplHes=%.1f%%] | Strag=%.1f%%\n",
                    pGunDist.mean, pGunDist.ci95HalfWidth, pGunDist.p10, pGunDist.p50,
                    eGunDist.mean, lofDist.mean, brkDist.mean, hesDist.mean, stragDist.mean));
            sb.append(String.format(
                    Locale.ROOT,
                    "  P0 Friendly LOF vs clear-line baseline: occluded=%.1f%% [otherDiv=%.0f%%,sameDiv=%.0f%%] | fire %.1f%% occluded vs %.1f%% clear | real loss=%.1f pts\n",
                    side0LofBaseRate.occludedSharePct(), side0LofBaseRate.otherDivShareOfOccludedPct(), side0LofBaseRate.sameDivShareOfOccludedPct(),
                    side0LofBaseRate.fireRateOccludedPct(), side0LofBaseRate.fireRateClearPct(), side0LofBaseRate.realLossPts()));
            for (HullCohortRow hr : hullRows.values()) {
                Distribution gD = new Distribution(hr.gunUptimes);
                Distribution lD = new Distribution(hr.lofPcts);
                Distribution bD = new Distribution(hr.bracketPcts);
                Distribution hD = new Distribution(hr.hesitantPcts);
                Distribution stD = new Distribution(hr.stragPcts);
                float survPct = hr.appearances > 0 ? (100f * hr.survivedCount / hr.appearances) : 0f;
                sb.append(String.format(
                        Locale.ROOT,
                        "  [HULL] %-18s n=%3d surv=%4.0f%% gunUp=%5.1f%%(P10=%4.1f%%) loss[lof=%3.0f%%,brk=%3.0f%%,hes=%3.0f%%] strag=%4.1f%% ovl=%d\n",
                        hr.hullId, hr.appearances, survPct, gD.mean, gD.p10, lD.mean, bD.mean, hD.mean, stD.mean, hr.overloadTotal));
            }
            sb.append("--------------------------------------------------------------------------------\n");
            sb.append(String.format(
                    Locale.ROOT,
                    "[COHORT ANOMALY SUMMARY] Total=%d across %d battles (%.2f/battle)%s\n",
                    totalAnomalies,
                    battleCount,
                    battleCount > 0 ? ((float) totalAnomalies / battleCount) : 0f,
                    worstAnomalyBattleLabel != null ? (" | Worst: " + worstAnomalyBattleLabel + " (" + worstAnomalyCount + ")") : ""));
            for (Map.Entry<String, Integer> e : anomalyCountsByType.entrySet()) {
                sb.append(String.format(Locale.ROOT, "  %-36s : %d\n", e.getKey(), e.getValue().intValue()));
            }
            sb.append("################################################################################\n");
            return sb.toString();
        }
    }

    public static CohortAccumulator analyzeCohort(String title, List<RecordedBattle> battles) {
        CohortAccumulator acc = new CohortAccumulator(title);
        if (battles != null) {
            for (int i = 0; i < battles.size(); i++) {
                acc.addBattleReport(analyze(battles.get(i)));
            }
        }
        return acc;
    }

    // =========================================================================
    // 3. COUNTERFACTUAL 2D SNAPSHOT RE-EVALUATION MODEL
    // =========================================================================

    public static final class CounterfactualDivisionComparison {
        public String divisionName;
        public String recordedOrder;
        public String recordedIntent;
        public String reEvaluatedOrder;
        public String reEvaluatedIntent;
    }

    public static final class CounterfactualSnapshot {
        public float snapshotTimeSec;
        public SimArena arena;
        public BattleGroupState playerGroup;
        public BattleGroupState enemyGroup;
        public int activeEngagementZones;
        public final List<CounterfactualDivisionComparison> divisionComparisons =
                new ArrayList<CounterfactualDivisionComparison>();
    }

    // =========================================================================
    // 4. MULTI-CHUNK NDJSON LOADER & MINIMAL JSON PARSER
    // =========================================================================

    public static List<RecordedBattle> loadAllBattlesFromPath(File path) throws Exception {
        List<RecordedBattle> out = new ArrayList<RecordedBattle>();
        if (path == null || !path.exists()) return out;

        if (path.isFile()) {
            List<File> chunks = resolveSiblingChunkFiles(path);
            StringBuilder joined = new StringBuilder();
            for (int ci = 0; ci < chunks.size(); ci++) {
                joined.append(readUtf8File(chunks.get(ci)));
                if (joined.length() > 0 && joined.charAt(joined.length() - 1) != '\n') {
                    joined.append('\n');
                }
            }
            RecordedBattle rb = parseNdjson(joined.toString());
            rb.sourceLabel = (chunks.size() > 1)
                    ? (path.getName() + String.format(Locale.ROOT, " (+%d chunks)", chunks.size() - 1))
                    : path.getName();
            if (!rb.frames.isEmpty()) {
                out.add(rb);
            }
            return out;
        }

        // Group battle_XX_pY.data chunks by slot XX
        File[] files = path.listFiles();
        if (files == null) return out;
        Map<Integer, TreeMap<Integer, File>> slotChunks = new TreeMap<Integer, TreeMap<Integer, File>>();
        List<File> standaloneFiles = new ArrayList<File>();
        for (int i = 0; i < files.length; i++) {
            File f = files[i];
            if (!f.isFile()) continue;
            String nm = f.getName();
            if (nm.startsWith("manifest")) continue;
            if (nm.startsWith("battle_") && nm.contains("_p")) {
                int us = nm.indexOf("_p");
                int dot = nm.indexOf('.', us);
                if (dot < 0) dot = nm.length();
                try {
                    int slot = Integer.parseInt(nm.substring("battle_".length(), us));
                    int part = Integer.parseInt(nm.substring(us + 2, dot));
                    TreeMap<Integer, File> parts = slotChunks.get(Integer.valueOf(slot));
                    if (parts == null) {
                        parts = new TreeMap<Integer, File>();
                        slotChunks.put(Integer.valueOf(slot), parts);
                    }
                    parts.put(Integer.valueOf(part), f);
                    continue;
                } catch (NumberFormatException ignored) {
                }
            }
            if (nm.endsWith(".ndjson") || nm.endsWith(".divreplay") || nm.endsWith(".data")) {
                standaloneFiles.add(f);
            }
        }

        for (Map.Entry<Integer, TreeMap<Integer, File>> e : slotChunks.entrySet()) {
            StringBuilder joined = new StringBuilder();
            for (File partFile : e.getValue().values()) {
                joined.append(readUtf8File(partFile));
                if (joined.length() > 0 && joined.charAt(joined.length() - 1) != '\n') {
                    joined.append('\n');
                }
            }
            RecordedBattle rb = parseNdjson(joined.toString());
            rb.sourceLabel = String.format(Locale.ROOT, "%s/battle_%02d", path.getParentFile() != null ? path.getParentFile().getName() : path.getName(), e.getKey().intValue());
            if (!rb.frames.isEmpty()) {
                out.add(rb);
            }
        }

        for (int i = 0; i < standaloneFiles.size(); i++) {
            File sf = standaloneFiles.get(i);
            RecordedBattle rb = parseNdjson(readUtf8File(sf));
            rb.sourceLabel = sf.getName();
            if (!rb.frames.isEmpty()) {
                out.add(rb);
            }
        }

        Collections.sort(out, new Comparator<RecordedBattle>() {
            @Override
            public int compare(RecordedBattle a, RecordedBattle b) {
                return Long.compare(a.epochMs, b.epochMs);
            }
        });
        return out;
    }

    public static RecordedBattle parseNdjson(String ndjson) {
        RecordedBattle rb = new RecordedBattle();
        if (ndjson == null || ndjson.isEmpty()) return rb;

        int len = ndjson.length();
        int lineStart = 0;
        while (lineStart < len) {
            int nl = ndjson.indexOf('\n', lineStart);
            if (nl < 0) nl = len;
            String line = ndjson.substring(lineStart, nl).trim();
            lineStart = nl + 1;
            if (line.isEmpty() || line.charAt(0) != '{') continue;

            Map<String, Object> obj = MiniJson.parseObject(line);
            String type = asString(obj.get("type"), "");
            if ("META".equals(type)) {
                rb.version = asInt(obj.get("v"), 1);
                rb.epochMs = asLong(obj.get("epochMs"), 0L);
                rb.outcome = asString(obj.get("outcome"), "UNKNOWN");
                rb.duration = asFloat(obj.get("duration"), 0f);
                rb.sampleDt = Math.max(0.05f, asFloat(obj.get("sampleDt"), 0.5f));
                rb.mapW = asFloat(obj.get("mapW"), 18000f);
                rb.mapH = asFloat(obj.get("mapH"), 18000f);
                rb.wScale = asFloat(obj.get("wScale"), 1.0f);
                rb.playerAuth = asString(obj.get("pAuth"), "Direction");
                rb.playerConduct = asString(obj.get("pConduct"), "Custom");
                rb.playerConv = asBool(obj.get("pConv"), false);
                rb.playerGeom = asString(obj.get("pGeom"), "DRESSED_BATTLELINE");
                rb.playerSucc = asInt(obj.get("pSucc"), 0);
                rb.enemyFaction = asString(obj.get("eFaction"), "unknown");
                rb.enemyAuth = asString(obj.get("eAuth"), "Direction");
                rb.enemyConduct = asString(obj.get("eConduct"), "Custom");
                rb.enemyConv = asBool(obj.get("eConv"), false);
                rb.enemyGeom = asString(obj.get("eGeom"), "DRESSED_BATTLELINE");
                rb.enemySucc = asInt(obj.get("eSucc"), 0);
                List<Object> dpList = asList(obj.get("dp"));
                for (int i = 0; i < Math.min(6, dpList.size()); i++) {
                    rb.dpSummary[i] = asFloat(dpList.get(i), 0f);
                }
                copyStringList(asList(obj.get("phases")), rb.phaseNames);
                copyStringList(asList(obj.get("setpieces")), rb.setpieceNames);
                copyStringList(asList(obj.get("orders")), rb.orderNames);
                copyStringList(asList(obj.get("intents")), rb.intentNames);
                copyStringList(asList(obj.get("zoneTitles")), rb.zoneTitles);
            } else if ("OBJ".equals(type)) {
                ObjDef od = new ObjDef();
                od.idx = asInt(obj.get("idx"), rb.objectives.size());
                od.objType = asString(obj.get("objType"), "objective");
                od.x = asFloat(obj.get("x"), 0f);
                od.y = asFloat(obj.get("y"), 0f);
                while (rb.objectives.size() <= od.idx) rb.objectives.add(null);
                rb.objectives.set(od.idx, od);
            } else if ("DIV".equals(type)) {
                DivDef dd = new DivDef();
                dd.idx = asInt(obj.get("idx"), rb.divisions.size());
                dd.id = asString(obj.get("id"), "div_" + dd.idx);
                dd.name = asString(obj.get("name"), "Div " + (dd.idx + 1));
                dd.archetype = asString(obj.get("arch"), "CRUISER_DIVISION");
                dd.commanderPers = asString(obj.get("cmdPers"), dd.side == 0 ? "steady" : "aggressive");
                dd.side = asInt(obj.get("side"), 0);
                dd.ally = asBool(obj.get("ally"), false);
                dd.reserve = asBool(obj.get("res"), false);
                while (rb.divisions.size() <= dd.idx) rb.divisions.add(null);
                rb.divisions.set(dd.idx, dd);
            } else if ("SHIP".equals(type)) {
                ShipDef sd = new ShipDef();
                sd.idx = asInt(obj.get("idx"), rb.ships.size());
                sd.id = asString(obj.get("id"), "ship_" + sd.idx);
                sd.hullId = asString(obj.get("hull"), "unknown");
                sd.name = asString(obj.get("name"), sd.id);
                sd.size = asString(obj.get("size"), "CRUISER");
                sd.officerPers = asString(obj.get("pers"), "steady");
                sd.side = asInt(obj.get("side"), 0);
                sd.ally = asBool(obj.get("ally"), false);
                sd.dp = asFloat(obj.get("dp"), 5f);
                sd.maxHp = asFloat(obj.get("maxHp"), 4000f);
                sd.maxFlux = asFloat(obj.get("maxFlux"), 4000f);
                sd.maxSpeed = asFloat(obj.get("maxSpd"), 80f);
                sd.mainRange = asFloat(obj.get("range"), 1000f);
                sd.bearingRange = asFloat(obj.get("bearingRange"), sd.mainRange * 0.85f);
                sd.minRange = asFloat(obj.get("minRange"), sd.bearingRange * 0.72f);
                sd.primaryArcDeg = asFloat(obj.get("arc"), 210f);
                sd.colRad = asFloat(obj.get("colRad"), 95f);
                sd.tsf = asFloat(obj.get("tsf"), 10f);
                sd.initDiv = asInt(obj.get("initDiv"), -1);
                while (rb.ships.size() <= sd.idx) rb.ships.add(null);
                rb.ships.set(sd.idx, sd);
            } else if ("EVT".equals(type)) {
                EventRecord ev = new EventRecord();
                ev.time = asFloat(obj.get("t"), 0f);
                ev.message = asString(obj.get("msg"), "");
                rb.events.add(ev);
            } else if ("FRM".equals(type)) {
                FrameRecord fr = new FrameRecord();
                fr.time = asFloat(obj.get("t"), 0f);
                fr.playerPhaseOrd = asInt(obj.get("pPh"), -1);
                fr.enemyPhaseOrd = asInt(obj.get("ePh"), -1);
                fr.playerSetpieceOrd = asInt(obj.get("pSp"), -1);
                fr.enemySetpieceOrd = asInt(obj.get("eSp"), -1);
                fr.playerFormOrd = asInt(obj.get("pFm"), -1);
                fr.enemyFormOrd = asInt(obj.get("eFm"), -1);
                fr.playerCp = asInt(obj.get("cp"), -1);
                fr.otcFlags = asInt(obj.get("otcFlg"), 0);
                List<Object> pResRaw = asList(obj.get("pRes"));
                if (pResRaw.size() >= 2) {
                    fr.playerUndeployedCnt = asInt(pResRaw.get(0), 0);
                    fr.playerReserveTsf = asFloat(pResRaw.get(1), 0f) * 0.1f;
                }
                List<Object> eResRaw = asList(obj.get("eRes"));
                if (eResRaw.size() >= 2) {
                    fr.enemyUndeployedCnt = asInt(eResRaw.get(0), 0);
                    fr.enemyReserveTsf = asFloat(eResRaw.get(1), 0f) * 0.1f;
                }
                fr.c2MaxUs = asInt(obj.get("c2Us"), 0);
                fr.frame60HzUs = asInt(obj.get("f60Us"), 0);

                List<Object> objOwns = asList(obj.get("objs"));
                if (!objOwns.isEmpty()) {
                    fr.objOwners = new int[objOwns.size()];
                    for (int i = 0; i < objOwns.size(); i++) {
                        fr.objOwners[i] = asInt(objOwns.get(i), -1);
                    }
                }

                List<Object> divsRaw = asList(obj.get("divs"));
                for (int i = 0; i < divsRaw.size(); i++) {
                    List<Object> tup = asList(divsRaw.get(i));
                    if (tup.size() < 16) continue;
                    DivSample ds = new DivSample();
                    ds.divIdx = asInt(tup.get(0), 0);
                    ds.alive = asInt(tup.get(1), 0);
                    ds.intentOrd = asInt(tup.get(2), -1);
                    ds.orderOrd = asInt(tup.get(3), -1);
                    ds.formOrd = asInt(tup.get(4), -1);
                    ds.cx = asFloat(tup.get(5), 0f);
                    ds.cy = asFloat(tup.get(6), 0f);
                    ds.sx = asFloat(tup.get(7), 0f);
                    ds.sy = asFloat(tup.get(8), 0f);
                    ds.wx = tup.get(9) == null ? null : Float.valueOf(asFloat(tup.get(9), 0f));
                    ds.wy = tup.get(10) == null ? null : Float.valueOf(asFloat(tup.get(10), 0f));
                    ds.spread = asFloat(tup.get(11), 0f);
                    ds.limit = Math.max(320f, asFloat(tup.get(12), 600f));
                    ds.fluxPermille = asInt(tup.get(13), 0);
                    ds.liveTsf = asFloat(tup.get(14), 0f) * 0.1f;
                    ds.targetDivIdx = asInt(tup.get(15), -1);
                    ds.standoff = tup.size() >= 17 ? asFloat(tup.get(16), 800f) : 800f;
                    ds.divFlags = tup.size() >= 18 ? asInt(tup.get(17), 0) : 0;
                    ds.localForceRatio = tup.size() >= 19 ? asFloat(tup.get(18), 0f) * 0.01f : Float.NaN;
                    fr.divs.add(ds);
                }

                List<Object> shipsRaw = asList(obj.get("ships"));
                for (int i = 0; i < shipsRaw.size(); i++) {
                    List<Object> tup = asList(shipsRaw.get(i));
                    if (tup.size() < 13) continue;
                    ShipSample ss = new ShipSample();
                    ss.shipIdx = asInt(tup.get(0), 0);
                    ss.x = asFloat(tup.get(1), 0f);
                    ss.y = asFloat(tup.get(2), 0f);
                    ss.vx = asFloat(tup.get(3), 0f);
                    ss.vy = asFloat(tup.get(4), 0f);
                    ss.facing = asFloat(tup.get(5), 0f);
                    ss.hullPermille = asInt(tup.get(6), 0);
                    ss.armorPermille = asInt(tup.get(7), 1000);
                    ss.fluxPermille = asInt(tup.get(8), 0);
                    ss.hardFluxPermille = asInt(tup.get(9), 0);
                    ss.targetShipIdx = asInt(tup.get(10), -1);
                    ss.divIdx = asInt(tup.get(11), -1);
                    ss.flags = asInt(tup.get(12), 0);
                    if (tup.size() >= 14) {
                        ss.missileAmmoPermille = asInt(tup.get(13), 1000);
                    }
                    if (tup.size() >= 15) {
                        ss.nearestEnemyDistSu = asFloat(tup.get(14), -1f);
                    }
                    fr.ships.add(ss);
                }

                parseZoneList(asList(obj.get("zones")), fr.zones);
                parseZoneList(asList(obj.get("eZones")), fr.enemyZones);

                List<Object> strikesRaw = asList(obj.get("strikes"));
                for (int i = 0; i < strikesRaw.size(); i++) {
                    List<Object> tup = asList(strikesRaw.get(i));
                    if (tup.size() < 8) continue;
                    StrikeSample st = new StrikeSample();
                    st.side = asInt(tup.get(0), 0);
                    st.setpieceOrd = asInt(tup.get(1), 0);
                    st.targetDivIdx = asInt(tup.get(2), -1);
                    st.committed = asInt(tup.get(3), 0) != 0;
                    st.participants = asInt(tup.get(4), 1);
                    st.ax = asFloat(tup.get(5), 0f);
                    st.ay = asFloat(tup.get(6), 0f);
                    st.ttcSec = asFloat(tup.get(7), 0f) * 0.1f;
                    fr.strikes.add(st);
                }

                List<Object> vsRaw = asList(obj.get("voidstrikes"));
                for (int i = 0; i < vsRaw.size(); i++) {
                    List<Object> tup = asList(vsRaw.get(i));
                    if (tup.size() < 12) continue;
                    VoidstrikeSample vs = new VoidstrikeSample();
                    vs.side = asInt(tup.get(0), 0);
                    vs.vsNum = asInt(tup.get(1), 1);
                    vs.cx = asFloat(tup.get(2), 0f);
                    vs.cy = asFloat(tup.get(3), 0f);
                    vs.stage = asInt(tup.get(4), 0);
                    vs.liveFighters = asInt(tup.get(5), 0);
                    vs.peakFighters = asInt(tup.get(6), 0);
                    vs.armedBombers = asInt(tup.get(7), 0);
                    vs.initBombers = asInt(tup.get(8), 0);
                    vs.targetDivIdx = asInt(tup.get(9), -1);
                    vs.targetShipIdx = asInt(tup.get(10), -1);
                    vs.flags = asInt(tup.get(11), 0);
                    fr.voidstrikes.add(vs);
                }

                rb.frames.add(fr);
            }
        }
        if (rb.duration <= 0f && !rb.frames.isEmpty()) {
            rb.duration = rb.frames.get(rb.frames.size() - 1).time;
        }
        return rb;
    }

    private static void parseZoneList(List<Object> zonesRaw, List<ZoneSample> dst) {
        for (int i = 0; i < zonesRaw.size(); i++) {
            List<Object> tup = asList(zonesRaw.get(i));
            if (tup.size() < 11) continue;
            ZoneSample zs = new ZoneSample();
            zs.persistentId = asInt(tup.get(0), 0);
            zs.titleIdx = asInt(tup.get(1), 0);
            zs.cx = asFloat(tup.get(2), 0f);
            zs.cy = asFloat(tup.get(3), 0f);
            zs.radius = asFloat(tup.get(4), 1200f);
            zs.friendlyNow = asFloat(tup.get(5), 0f) * 0.1f;
            zs.friendlyIn15s = asFloat(tup.get(6), 0f) * 0.1f;
            zs.hostileNow = asFloat(tup.get(7), 0f) * 0.1f;
            zs.hostileIn15s = asFloat(tup.get(8), 0f) * 0.1f;
            int etaRaw = asInt(tup.get(9), -1);
            zs.mainEtaSec = etaRaw >= 0 ? (etaRaw * 0.1f) : -1f;
            zs.flags = asInt(tup.get(10), 0);
            dst.add(zs);
        }
    }

    // =========================================================================
    // 5. THREE-TIER STATISTICAL ENGINE & ANOMALY AUDITOR
    // =========================================================================

    /**
     * Spec 01 C2-INV-23: audits the 20 s before {@code ship si} was destroyed, or returns {@code null} when it survived
     * or left the field while retreating (then {@code st.retreated} is set).
     */
    static LossAudit auditShipLoss(
            RecordedBattle battle,
            ShipSample[][] shipGrid,
            DivSample[][] divGrid,
            float[] dtAtFrame,
            int si,
            ShipDef def,
            ShipStats st) {
        int nFrames = battle.frames.size();
        int fLast = -1;
        for (int f = nFrames - 1; f >= 0; f--) {
            ShipSample s = shipGrid[f][si];
            if (s != null && s.isAlive()) {
                fLast = f;
                break;
            }
        }
        if (fLast < 0 || fLast >= nFrames - 1) {
            return null;
        }
        ShipSample last = shipGrid[fLast][si];
        boolean hulkSeen = false;
        for (int f = fLast + 1; f < nFrames; f++) {
            if (shipGrid[f][si] != null) {
                hulkSeen = true;
                break;
            }
        }
        boolean retreatingAtEnd = (last.flags & BattleFlightRecorder.SHIP_FLAG_RETREATING) != 0;
        if (!hulkSeen && retreatingAtEnd) {
            if (st != null) st.retreated = true;
            return null;
        }

        LossAudit la = new LossAudit();
        la.def = def;
        la.deathTime = battle.frames.get(fLast + 1).time;
        la.fluxPmLast = last.fluxPermille;
        la.hullPmLast = last.hullPermille;
        la.nearestEnemyDistSu = last.nearestEnemyDistSu;
        if (last.divIdx >= 0 && last.divIdx < divGrid[fLast].length && divGrid[fLast][last.divIdx] != null) {
            la.intentAtDeath = battle.resolveIntentName(divGrid[fLast][last.divIdx].intentOrd);
        }

        int retreatOnsetF = -1;
        int breakOnsetF = -1;
        boolean prevBreak = false;
        for (int f = 0; f <= fLast; f++) {
            ShipSample s = shipGrid[f][si];
            if (s == null || !s.isAlive()) {
                prevBreak = false;
                continue;
            }
            float before = la.deathTime - battle.frames.get(f).time;
            boolean retreating = (s.flags & BattleFlightRecorder.SHIP_FLAG_RETREATING) != 0;
            boolean inRange = (s.flags & BattleFlightRecorder.SHIP_FLAG_ENEMY_IN_RANGE) != 0;
            if (retreatOnsetF < 0 && retreating) {
                retreatOnsetF = f;
                la.fluxPmAtRetreat = s.fluxPermille;
                la.inRangeAtRetreat = inRange;
            }
            boolean brk = (s.flags & BattleFlightRecorder.SHIP_FLAG_CAPTAIN_BREAK_OFF) != 0;
            if (brk && !prevBreak) {
                breakOnsetF = f;
            }
            prevBreak = brk;
            if (before > 20f) {
                continue;
            }
            if (la.fluxPmAt20 < 0) {
                la.fluxPmAt20 = s.fluxPermille;
                la.hullPmAt20 = s.hullPermille;
            }
            if (before <= 10f && la.fluxPmAt10 < 0) {
                la.fluxPmAt10 = s.fluxPermille;
                la.hullPmAt10 = s.hullPermille;
            }
            if (before <= 5f && la.fluxPmAt5 < 0) {
                la.fluxPmAt5 = s.fluxPermille;
                la.hullPmAt5 = s.hullPermille;
            }
            float dt = dtAtFrame[f];
            boolean backingOff = (s.flags & BattleFlightRecorder.SHIP_FLAG_BACKING_OFF) != 0;
            if (backingOff) {
                la.backingOffSec += dt;
            }
            if (s.fluxPermille >= 700 && inRange) {
                la.highFluxInRangeSec += dt;
                if (!backingOff && !retreating) {
                    la.highFluxHeldSec += dt;
                }
            }
            if ((s.flags & BattleFlightRecorder.SHIP_FLAG_PLAYER_DIRECT_ORDER) != 0) {
                la.playerDirectOrder = true;
            }
        }
        if (retreatOnsetF >= 0) {
            la.retreatBeforeDeathSec = la.deathTime - battle.frames.get(retreatOnsetF).time;
        }
        if (breakOnsetF >= 0) {
            la.breakOffBeforeDeathSec = la.deathTime - battle.frames.get(breakOnsetF).time;
        }

        if (la.hullPmAt5 >= 600) {
            la.cause = LossAudit.BURST;
        } else if (retreatingAtEnd && la.fluxPmAtRetreat >= 700 && la.inRangeAtRetreat) {
            la.cause = LossAudit.RETREAT_TOO_LATE;
        } else if (la.breakOffBeforeDeathSec >= 0f && la.breakOffBeforeDeathSec <= 10f) {
            la.cause = LossAudit.BREAK_OFF_TOO_LATE;
        } else if (la.highFluxHeldSec >= 8f) {
            la.cause = LossAudit.HELD_AT_HIGH_FLUX;
        } else {
            la.cause = LossAudit.ATTRITION;
        }
        return la;
    }

    public static BattleStatisticalReport analyze(RecordedBattle battle) {
        BattleStatisticalReport rep = new BattleStatisticalReport();
        rep.battle = battle;
        if (battle == null || battle.frames.isEmpty()) {
            rep.playerShipGunneryUptime = new Distribution(Collections.<Float>emptyList());
            rep.enemyShipGunneryUptime = new Distribution(Collections.<Float>emptyList());
            rep.playerShipUnexplainedHesitantPct = new Distribution(Collections.<Float>emptyList());
            rep.playerShipLofOccludedPct = new Distribution(Collections.<Float>emptyList());
            rep.playerShipBracketGapPct = new Distribution(Collections.<Float>emptyList());
            rep.playerShipStragglerPct = new Distribution(Collections.<Float>emptyList());
            rep.playerShipPeakFluxPct = new Distribution(Collections.<Float>emptyList());
            rep.playerDivSpreadRatioP50 = new Distribution(Collections.<Float>emptyList());
            rep.playerDivIntentFlipsPerMin = new Distribution(Collections.<Float>emptyList());
            return rep;
        }

        int nShips = battle.ships.size();
        int nDivs = battle.divisions.size();
        int nFrames = battle.frames.size();
        float defaultDt = Math.max(0.1f, battle.sampleDt);
        boolean isV2 = battle.version >= 2;
        // v3 records friendly LOF occlusion on every in-range frame (firing or not), active-only orders and localForceRatio
        boolean isV3 = battle.version >= 3;

        // Build per-frame dense lookup tables for fast cross-horizon analysis
        ShipSample[][] shipGrid = new ShipSample[nFrames][nShips];
        DivSample[][] divGrid = new DivSample[nFrames][nDivs];
        float[] dtAtFrame = new float[nFrames];
        for (int f = 0; f < nFrames; f++) {
            FrameRecord fr = battle.frames.get(f);
            dtAtFrame[f] = (f + 1 < nFrames)
                    ? Math.max(0.05f, Math.min(5.0f, battle.frames.get(f + 1).time - fr.time))
                    : defaultDt;
            for (int i = 0; i < fr.ships.size(); i++) {
                ShipSample ss = fr.ships.get(i);
                if (ss.shipIdx >= 0 && ss.shipIdx < nShips) {
                    shipGrid[f][ss.shipIdx] = ss;
                }
            }
            for (int i = 0; i < fr.divs.size(); i++) {
                DivSample ds = fr.divs.get(i);
                if (ds.divIdx >= 0 && ds.divIdx < nDivs) {
                    divGrid[f][ds.divIdx] = ds;
                }
            }
        }

        // ----------------- TIER 1: PER-SHIP ANALYSIS & 5-WAY GUNNERY LOSS DECOMPOSITION -----------------
        List<Float> pGunUptimes = new ArrayList<Float>();
        List<Float> eGunUptimes = new ArrayList<Float>();
        List<Float> pHesitantPcts = new ArrayList<Float>();
        List<Float> pLofPcts = new ArrayList<Float>();
        List<Float> pBracketPcts = new ArrayList<Float>();
        List<Float> pStragPcts = new ArrayList<Float>();
        List<Float> pPeakFluxes = new ArrayList<Float>();

        for (int si = 0; si < nShips; si++) {
            ShipDef def = battle.ships.get(si);
            if (def == null) continue;
            ShipStats st = new ShipStats();
            st.def = def;

            int firstHullPm = -1;
            int lastAliveHullPm = 0;
            int firstArmorPm = -1;
            int lastAliveArmorPm = 1000;
            int firstMissilePm = -1;
            int lastAliveMissilePm = 1000;
            boolean prevOverloaded = false;
            boolean prevVenting = false;
            ShipSample prevAliveSample = null;
            float backingOffSec = 0f;

            for (int f = 0; f < nFrames; f++) {
                ShipSample s = shipGrid[f][si];
                if (s == null || !s.isAlive()) {
                    prevOverloaded = false;
                    prevVenting = false;
                    continue;
                }
                float dt = dtAtFrame[f];
                st.survivalSec += dt;
                if (firstHullPm < 0) {
                    firstHullPm = s.hullPermille;
                    firstArmorPm = s.armorPermille;
                    firstMissilePm = s.missileAmmoPermille;
                }
                lastAliveHullPm = s.hullPermille;
                lastAliveArmorPm = s.armorPermille;
                lastAliveMissilePm = s.missileAmmoPermille;

                float flxPct = s.fluxPermille * 0.1f;
                if (flxPct > st.peakFluxPct) st.peakFluxPct = flxPct;

                boolean ovl = (s.flags & BattleFlightRecorder.SHIP_FLAG_OVERLOADED) != 0;
                boolean vnt = (s.flags & BattleFlightRecorder.SHIP_FLAG_VENTING) != 0;
                if (ovl && !prevOverloaded) st.overloadEpisodes++;
                if (vnt && !prevVenting) st.ventEpisodes++;
                prevOverloaded = ovl;
                prevVenting = vnt;

                if ((s.flags & BattleFlightRecorder.SHIP_FLAG_PLAYER_DIRECT_ORDER) != 0) {
                    st.playerDirectOrderSec += dt;
                }

                boolean inRange = (s.flags & BattleFlightRecorder.SHIP_FLAG_ENEMY_IN_RANGE) != 0;
                boolean firing = (s.flags & BattleFlightRecorder.SHIP_FLAG_FIRING) != 0;
                if (inRange) {
                    st.inRangeTotalSec += dt;
                    if (ovl || vnt || s.fluxPermille >= 850) {
                        if (!firing) st.fluxHoldSec += dt;
                    } else {
                        st.inRangeReadySec += dt;
                        // Occlusion against its own baseline (firing or not): v3 records the flag on every frame;
                        // v1/v2 only flagged non-firing frames, so they recompute the same ray test on all frames.
                        int blockerKind = classifyFriendlyLofBlocker(battle, shipGrid[f], si, s, def);
                        boolean occludedAnyFrame = isV3
                                ? (s.flags & BattleFlightRecorder.SHIP_FLAG_FRIENDLY_LOF_OCCLUDED) != 0
                                : (blockerKind > 0);
                        st.lofBaseRate.add(occludedAnyFrame, firing, dt, occludedAnyFrame ? blockerKind : 0);
                        if (firing) {
                            st.firingInRangeSec += dt;
                        } else {
                            // Decompose non-firing ready in-range time into LOF occlusion, weapon-bracket gap, firing-arc slew, or unexplained hesitation
                            boolean lofBlocked = (s.flags & BattleFlightRecorder.SHIP_FLAG_FRIENDLY_LOF_OCCLUDED) != 0;
                            boolean inBearingBracket = (s.flags & BattleFlightRecorder.SHIP_FLAG_IN_BEARING_RANGE) != 0;
                            boolean outOfArc = (s.flags & BattleFlightRecorder.SHIP_FLAG_OUT_OF_ARC) != 0;

                            if (!isV2) {
                                // v1 geometric fallback from 2D positions & division standoff
                                lofBlocked = isFriendlyLofOccludedV1Fallback(battle, shipGrid[f], si, s, def);
                                outOfArc = isOutOfArcV1Fallback(battle, shipGrid[f], si, s, def);
                                float nearestDist = computeNearestEnemyDistV1Fallback(battle, shipGrid[f], s, def);
                                float estBearing = estimateBearingRangeV1Fallback(battle, divGrid[f], s, def);
                                inBearingBracket = nearestDist <= estBearing + 120f;
                            }

                            if (lofBlocked) {
                                st.lofOccludedSec += dt;
                            } else if (!inBearingBracket) {
                                st.bracketGapSec += dt;
                            } else if (outOfArc) {
                                st.outOfArcSec += dt;
                            } else {
                                st.unexplainedHesitantSec += dt;
                            }
                        }
                    }
                }

                boolean strag = (s.flags & BattleFlightRecorder.SHIP_FLAG_STRAGGLER) != 0;
                if (strag) {
                    st.stragglerSec += dt;
                    if (prevAliveSample != null
                            && (s.hullPermille < prevAliveSample.hullPermille - 5
                                    || s.hardFluxPermille > prevAliveSample.hardFluxPermille + 35)) {
                        st.isolatedUnderFireSec += dt;
                    }
                }
                if ((s.flags & BattleFlightRecorder.SHIP_FLAG_MOBILITY_VETO) != 0) {
                    st.mobilityVetoSec += dt;
                }
                if ((s.flags & BattleFlightRecorder.SHIP_FLAG_VENT_VETO) != 0) {
                    st.ventVetoSec += dt;
                }
                if ((s.flags & BattleFlightRecorder.SHIP_FLAG_BACKING_OFF) != 0) {
                    backingOffSec += dt;
                }
                if (prevAliveSample != null) {
                    float dx = s.x - prevAliveSample.x;
                    float dy = s.y - prevAliveSample.y;
                    st.distanceTraveledSu += (float) Math.sqrt(dx * dx + dy * dy);
                }
                prevAliveSample = s;
            }

            ShipSample finalSample = shipGrid[nFrames - 1][si];
            st.aliveAtEnd = finalSample != null && finalSample.isAlive();
            LossAudit lossAudit = auditShipLoss(battle, shipGrid, divGrid, dtAtFrame, si, def, st);
            if (lossAudit != null) {
                rep.lossAudits.add(lossAudit);
            }
            if (firstHullPm > 0) {
                int endHull = st.aliveAtEnd ? lastAliveHullPm : 0;
                st.hullLostPct = Math.max(0f, (firstHullPm - endHull) * 0.1f);
            }
            if (firstArmorPm > 0) {
                int endArmor = st.aliveAtEnd ? lastAliveArmorPm : 0;
                st.armorLostPct = Math.max(0f, (firstArmorPm - endArmor) * 0.1f);
            }
            if (firstMissilePm > 0) {
                st.missileSpentPct = Math.max(0f, (firstMissilePm - lastAliveMissilePm) * 0.1f);
            }
            st.gunneryUptimeInRangePct = st.inRangeReadySec > 0.2f
                    ? (100f * st.firingInRangeSec / st.inRangeReadySec) : 0f;
            st.lofOccludedInRangePct = st.inRangeReadySec > 0.2f
                    ? (100f * st.lofOccludedSec / st.inRangeReadySec) : 0f;
            st.bracketGapInRangePct = st.inRangeReadySec > 0.2f
                    ? (100f * st.bracketGapSec / st.inRangeReadySec) : 0f;
            st.outOfArcInRangePct = st.inRangeReadySec > 0.2f
                    ? (100f * st.outOfArcSec / st.inRangeReadySec) : 0f;
            st.fluxHoldInRangePct = st.inRangeTotalSec > 0.2f
                    ? (100f * st.fluxHoldSec / st.inRangeTotalSec) : 0f;
            st.unexplainedHesitantInRangePct = st.inRangeReadySec > 0.2f
                    ? (100f * st.unexplainedHesitantSec / st.inRangeReadySec) : 0f;
            st.playerDirectOrderPct = st.survivalSec > 0.2f
                    ? (100f * st.playerDirectOrderSec / st.survivalSec) : 0f;
            st.stragglerPct = st.survivalSec > 0.2f
                    ? (100f * st.stragglerSec / st.survivalSec) : 0f;
            st.backingOffPct = st.survivalSec > 0.2f
                    ? (100f * backingOffSec / st.survivalSec) : 0f;
            st.avgSpeedSu = st.survivalSec > 0.2f
                    ? (st.distanceTraveledSu / st.survivalSec) : 0f;

            rep.shipStats.add(st);
            if (def.side == 0) {
                rep.playerLofBaseRate.addAll(st.lofBaseRate);
            } else {
                rep.enemyLofBaseRate.addAll(st.lofBaseRate);
            }

            if (def.side == 0) {
                if (st.inRangeReadySec >= 4.0f) {
                    pGunUptimes.add(Float.valueOf(st.gunneryUptimeInRangePct));
                    pHesitantPcts.add(Float.valueOf(st.unexplainedHesitantInRangePct));
                    pLofPcts.add(Float.valueOf(st.lofOccludedInRangePct));
                    pBracketPcts.add(Float.valueOf(st.bracketGapInRangePct));
                }
                if (st.survivalSec >= 4.0f) {
                    pStragPcts.add(Float.valueOf(st.stragglerPct));
                    pPeakFluxes.add(Float.valueOf(st.peakFluxPct));
                }
                // Flag [HESITANT_GUNNERY] only when true unexplained hesitation (excluding LOF occlusion & weapon-bracket standoff gaps) is high
                if (st.inRangeReadySec >= 15.0f
                        && st.gunneryUptimeInRangePct < 25.0f
                        && st.unexplainedHesitantInRangePct >= 38.0f) {
                    rep.anomalies.add(String.format(
                            Locale.ROOT,
                            "[HESITANT_GUNNERY] %s (%s): only %.1f%% firing uptime across %.1fs in range (<85%% flux) with %.1f%% unexplained hesitation (LOF=%.0f%%, BracketGap=%.0f%%, Arc=%.0f%%).",
                            def.name, def.hullId, st.gunneryUptimeInRangePct, st.inRangeReadySec,
                            st.unexplainedHesitantInRangePct, st.lofOccludedInRangePct,
                            st.bracketGapInRangePct, st.outOfArcInRangePct));
                }
                if (st.isolatedUnderFireSec >= 8.0f) {
                    rep.anomalies.add(String.format(
                            Locale.ROOT,
                            "[ISOLATED_STRAGGLER] %s (%s): spent %.1fs straggling >1.35x division radius while taking fire (hullLost=%.0f%%).",
                            def.name, def.hullId, st.isolatedUnderFireSec, st.hullLostPct));
                }
            } else {
                if (st.inRangeReadySec >= 4.0f) eGunUptimes.add(Float.valueOf(st.gunneryUptimeInRangePct));
            }
        }

        rep.playerShipGunneryUptime = new Distribution(pGunUptimes);
        rep.enemyShipGunneryUptime = new Distribution(eGunUptimes);
        rep.playerShipUnexplainedHesitantPct = new Distribution(pHesitantPcts);
        rep.playerShipLofOccludedPct = new Distribution(pLofPcts);
        rep.playerShipBracketGapPct = new Distribution(pBracketPcts);
        rep.playerShipStragglerPct = new Distribution(pStragPcts);
        rep.playerShipPeakFluxPct = new Distribution(pPeakFluxes);

        // ----------------- TIER 2: PER-DIVISION ANALYSIS (IN-CONTACT STANDOFF vs APPROACH MARCH) -----------------
        List<Float> pDivSpreads = new ArrayList<Float>();
        List<Float> pDivFlipsPerMin = new ArrayList<Float>();
        float totalPlayerDivActiveSec = 0f;
        float totalPlayerDivWarroomOrderSec = 0f;

        for (int di = 0; di < nDivs; di++) {
            DivDef def = battle.divisions.get(di);
            if (def == null) continue;
            DivisionStats ds = new DivisionStats();
            ds.def = def;

            int curIntent = -999;
            float curDwell = 0f;
            // The opening segment (deployment intent) ends at the first C2 tick 0.5-1.0s in for every division:
            // a handoff, not a decision, so it never counts as a rapid flip or as a dwell sample.
            boolean inOpeningSegment = true;
            List<Float> dwells = new ArrayList<Float>();
            Map<Integer, Float> timeByIntent = new HashMap<Integer, Float>();
            List<Float> spreadRatios = new ArrayList<Float>();
            float compliantSec = 0f;
            float multiMemberSec = 0f;

            List<Float> standoffSignedErrs = new ArrayList<Float>();
            List<Float> standoffAbsErrs = new ArrayList<Float>();
            List<Float> leadGunRangeOffsets = new ArrayList<Float>();
            List<Float> medGunRangeOffsets = new ArrayList<Float>();
            List<Float> closingSpeeds = new ArrayList<Float>();
            List<Float> stationClosingSpeeds = new ArrayList<Float>();
            List<Float> shipRangeScratch = new ArrayList<Float>();
            Float prevDistToTarget = null;
            int prevTargetDivIdx = -1;
            Float prevCx = null;
            Float prevCy = null;

            float playerOrderSec = 0f;
            float mainEffortSec = 0f;
            float overkilledTgtSec = 0f;
            boolean inHighFluxCrisis = false;

            for (int f = 0; f < nFrames; f++) {
                DivSample d = divGrid[f][di];
                if (d == null || d.alive <= 0) {
                    prevDistToTarget = null;
                    prevCx = null;
                    prevCy = null;
                    continue;
                }
                float dt = dtAtFrame[f];
                ds.activeSec += dt;

                // Net closing speed toward assigned stationPoint when >600u away (measures true station-closing velocity)
                float sdx = d.sx - d.cx;
                float sdy = d.sy - d.cy;
                float distToStation = (float) Math.sqrt(sdx * sdx + sdy * sdy);
                if (prevCx != null && distToStation > 600f && dt > 0.05f) {
                    float prevSdx = d.sx - prevCx.floatValue();
                    float prevSdy = d.sy - prevCy.floatValue();
                    float prevDistToCurStation = (float) Math.sqrt(prevSdx * prevSdx + prevSdy * prevSdy);
                    float stnClose = (prevDistToCurStation - distToStation) / dt;
                    if (Math.abs(stnClose) < 900f) {
                        stationClosingSpeeds.add(Float.valueOf(stnClose));
                    }
                }
                prevCx = Float.valueOf(d.cx);
                prevCy = Float.valueOf(d.cy);

                if ((d.divFlags & BattleFlightRecorder.DIV_FLAG_PLAYER_ORDER) != 0) playerOrderSec += dt;
                if ((d.divFlags & BattleFlightRecorder.DIV_FLAG_MAIN_EFFORT) != 0) mainEffortSec += dt;
                if ((d.divFlags & BattleFlightRecorder.DIV_FLAG_OVERKILLED_TGT) != 0) overkilledTgtSec += dt;

                if (curIntent == -999) {
                    curIntent = d.intentOrd;
                    curDwell = dt;
                } else if (d.intentOrd == curIntent) {
                    curDwell += dt;
                } else {
                    if (!inOpeningSegment) {
                        dwells.add(Float.valueOf(curDwell));
                        if (curDwell < 3.0f) ds.rapidFlipCount++;
                    }
                    inOpeningSegment = false;
                    ds.intentTransitions++;
                    curIntent = d.intentOrd;
                    curDwell = dt;
                }
                Float prevT = timeByIntent.get(Integer.valueOf(d.intentOrd));
                timeByIntent.put(Integer.valueOf(d.intentOrd), Float.valueOf((prevT != null ? prevT.floatValue() : 0f) + dt));

                if (d.alive >= 2) {
                    float ratio = d.spread / Math.max(320f, d.limit);
                    spreadRatios.add(Float.valueOf(ratio));
                    multiMemberSec += dt;
                    if (ratio <= 1.15f) compliantSec += dt;
                } else {
                    spreadRatios.add(Float.valueOf(0.5f));
                }

                // Separate opening-march approach from in-contact standoff station-keeping
                String intentName = battle.resolveIntentName(d.intentOrd);
                boolean gunfireEngage = "CLOSE_AND_ENGAGE".equals(intentName)
                        || "FORM_LINE_AND_FIX".equals(intentName)
                        || "WORK_FLANK".equals(intentName)
                        || "TRADE_SPACE_FOR_TIME".equals(intentName);
                if (gunfireEngage && d.standoff > 150f) {
                    boolean hasTgtPos = false;
                    float tx = 0f, ty = 0f;
                    int tgtTrackKey = -1;
                    if (d.targetDivIdx >= 0 && d.targetDivIdx < nDivs) {
                        DivSample tgt = divGrid[f][d.targetDivIdx];
                        if (tgt != null && tgt.alive > 0) {
                            tx = tgt.cx;
                            ty = tgt.cy;
                            hasTgtPos = true;
                            tgtTrackKey = d.targetDivIdx;
                        }
                    }
                    if (!hasTgtPos) {
                        int memberTgtShipIdx = -1;
                        for (int si = 0; si < nShips; si++) {
                            ShipSample ms = shipGrid[f][si];
                            if (ms != null && ms.divIdx == di && ms.isAlive() && ms.targetShipIdx >= 0 && ms.targetShipIdx < nShips) {
                                memberTgtShipIdx = ms.targetShipIdx;
                                break;
                            }
                        }
                        if (memberTgtShipIdx >= 0) {
                            ShipSample fShip = shipGrid[f][memberTgtShipIdx];
                            if (fShip != null && fShip.isAlive()) {
                                tx = fShip.x;
                                ty = fShip.y;
                                hasTgtPos = true;
                                tgtTrackKey = 10000 + memberTgtShipIdx;
                            }
                        }
                        if (!hasTgtPos) {
                            float bestD2 = Float.MAX_VALUE;
                            int bestSi = -1;
                            for (int si = 0; si < nShips; si++) {
                                ShipDef sDef = battle.ships.get(si);
                                ShipSample es = shipGrid[f][si];
                                if (sDef != null && es != null && sDef.side != def.side && es.isAlive()) {
                                    float edx = es.x - d.cx;
                                    float edy = es.y - d.cy;
                                    float d2 = edx * edx + edy * edy;
                                    if (d2 < bestD2) {
                                        bestD2 = d2;
                                        bestSi = si;
                                        tx = es.x;
                                        ty = es.y;
                                    }
                                }
                            }
                            if (bestSi >= 0) {
                                hasTgtPos = true;
                                tgtTrackKey = 20000 + bestSi;
                            }
                        }
                    }
                    if (hasTgtPos) {
                        float dx = tx - d.cx;
                        float dy = ty - d.cy;
                        float dist = (float) Math.sqrt(dx * dx + dy * dy);
                        float contactGate = Math.max(d.standoff * 1.65f, d.standoff + 650f);
                        if (dist <= contactGate) {
                            ds.inContactSec += dt;
                            float err = dist - d.standoff;
                            standoffSignedErrs.add(Float.valueOf(err));
                            standoffAbsErrs.add(Float.valueOf(Math.abs(err)));
                            shipRangeScratch.clear();
                            for (int si = 0; si < nShips; si++) {
                                ShipSample ms = shipGrid[f][si];
                                if (ms == null || ms.divIdx != di || !ms.isAlive()) continue;
                                ShipDef sd = battle.ships.get(si);
                                if (sd == null || sd.mainRange <= 100f) continue;
                                float nd = computeNearestEnemyDistV1Fallback(battle, shipGrid[f], ms, sd);
                                if (nd < 50000f) {
                                    shipRangeScratch.add(Float.valueOf(nd - sd.mainRange));
                                }
                            }
                            if (!shipRangeScratch.isEmpty()) {
                                Collections.sort(shipRangeScratch);
                                leadGunRangeOffsets.add(shipRangeScratch.get(0));
                                medGunRangeOffsets.add(shipRangeScratch.get(shipRangeScratch.size() / 2));
                            }
                        } else {
                            ds.approachMarchSec += dt;
                            if (prevDistToTarget != null && prevTargetDivIdx == tgtTrackKey && dt > 0.05f) {
                                float closeSpd = (prevDistToTarget.floatValue() - dist) / dt;
                                closingSpeeds.add(Float.valueOf(closeSpd));
                            }
                        }
                        prevDistToTarget = Float.valueOf(dist);
                        prevTargetDivIdx = tgtTrackKey;
                    } else {
                        prevDistToTarget = null;
                    }
                } else {
                    prevDistToTarget = null;
                }

                // High-flux crisis & relief recovery tracking
                if (!inHighFluxCrisis && d.fluxPermille >= 720) {
                    inHighFluxCrisis = true;
                    ds.highFluxEpisodes++;
                } else if (inHighFluxCrisis && d.fluxPermille <= 460) {
                    inHighFluxCrisis = false;
                    ds.highFluxRecoveredCount++;
                }
            }
            if (curDwell > 0f) {
                dwells.add(Float.valueOf(curDwell));
            }

            ds.intentTransitionsPerMin = ds.activeSec > 5f ? (ds.intentTransitions * 60f / ds.activeSec) : 0f;
            Distribution dwellDist = new Distribution(dwells);
            ds.minIntentDwellSec = dwellDist.min;
            ds.medianIntentDwellSec = dwellDist.p50;

            float bestIntentT = -1f;
            for (Map.Entry<Integer, Float> e : timeByIntent.entrySet()) {
                if (e.getValue().floatValue() > bestIntentT) {
                    bestIntentT = e.getValue().floatValue();
                    ds.dominantIntent = battle.resolveIntentName(e.getKey().intValue());
                }
            }

            Distribution spreadDist = new Distribution(spreadRatios);
            ds.p50SpreadRatio = spreadDist.p50;
            ds.p90SpreadRatio = spreadDist.p90;
            ds.cohesionCompliancePct = multiMemberSec > 0.5f ? (100f * compliantSec / multiMemberSec) : 100f;

            Distribution signedStandoff = new Distribution(standoffSignedErrs);
            Distribution absStandoff = new Distribution(standoffAbsErrs);
            Distribution leadRngDist = new Distribution(leadGunRangeOffsets);
            Distribution medRngDist = new Distribution(medGunRangeOffsets);
            Distribution closeDist = new Distribution(closingSpeeds);
            Distribution stnCloseDist = new Distribution(stationClosingSpeeds);
            ds.standoffSignedErrorMeanSu = signedStandoff.mean;
            ds.standoffAbsErrorP90Su = absStandoff.p90;
            ds.leadShipGunRangeOffsetMeanSu = leadRngDist.mean;
            ds.medianShipGunRangeOffsetMeanSu = medRngDist.mean;
            ds.approachClosingSpeedMeanSu = closeDist.mean;
            ds.stationClosingSpeedMeanSu = stnCloseDist.mean;
            ds.playerOrderSharePct = ds.activeSec > 0.5f ? (100f * playerOrderSec / ds.activeSec) : 0f;
            ds.mainEffortSharePct = ds.activeSec > 0.5f ? (100f * mainEffortSec / ds.activeSec) : 0f;
            ds.overkilledTargetSharePct = ds.activeSec > 0.5f ? (100f * overkilledTgtSec / ds.activeSec) : 0f;
            ds.highFluxRecoveryPct = ds.highFluxEpisodes > 0
                    ? (100f * ds.highFluxRecoveredCount / ds.highFluxEpisodes) : 100f;

            rep.divisionStats.add(ds);

            if (def.side == 0 && !def.ally) {
                totalPlayerDivActiveSec += ds.activeSec;
                totalPlayerDivWarroomOrderSec += playerOrderSec;
            }

            if (def.side == 0 && ds.activeSec >= 10f) {
                pDivSpreads.add(Float.valueOf(ds.p50SpreadRatio));
                pDivFlipsPerMin.add(Float.valueOf(ds.intentTransitionsPerMin));
                if (ds.rapidFlipCount >= 3 || ds.intentTransitionsPerMin > 8.5f) {
                    rep.anomalies.add(String.format(
                            Locale.ROOT,
                            "[INTENT_THRASH] %s: %d rapid flips (<3s dwell), %.1f transitions/min (minDwell=%.1fs).",
                            def.name, ds.rapidFlipCount, ds.intentTransitionsPerMin, ds.minIntentDwellSec));
                }
                if (multiMemberSec >= 15f && ds.p90SpreadRatio > 1.85f) {
                    rep.anomalies.add(String.format(
                            Locale.ROOT,
                            "[COHESION_BREAKDOWN] %s: P90 spread ratio %.2fx limit (compliance=%.0f%%).",
                            def.name, ds.p90SpreadRatio, ds.cohesionCompliancePct));
                }
            }
        }

        rep.playerDivSpreadRatioP50 = new Distribution(pDivSpreads);
        rep.playerDivIntentFlipsPerMin = new Distribution(pDivFlipsPerMin);
        rep.fleetStats.playerWarroomOrderSharePct = totalPlayerDivActiveSec > 0.5f
                ? (100f * totalPlayerDivWarroomOrderSec / totalPlayerDivActiveSec) : 0f;

        // ----------------- TIER 3: FLEET, SYMMETRIC EZ CALIBRATION, STRIKE & VOIDSTRIKE FUNNELS -----------------
        List<Float> lanchesterRatios = new ArrayList<Float>();
        List<Float> herfindahls = new ArrayList<Float>();
        List<Float> c2FrameMsList = new ArrayList<Float>();
        double sum60HzMs = 0.0;
        int count60Hz = 0;
        double objPlayerTicks = 0.0;
        double objTotalTicks = 0.0;

        Map<Integer, Float> targetFiringMass = new HashMap<Integer, Float>();
        Map<Integer, Integer> pVsPeakFighters = new HashMap<Integer, Integer>();
        Map<Integer, Integer> pVsMinFighters = new HashMap<Integer, Integer>();
        Map<Integer, Boolean> pVsReachedTarget = new HashMap<Integer, Boolean>();
        Map<Integer, Boolean> eVsReachedTarget = new HashMap<Integer, Boolean>();
        List<Float> pDeclinedLfrs = new ArrayList<Float>();
        List<Float> eDeclinedLfrs = new ArrayList<Float>();
        List<Float> pEzArrivalRatios = new ArrayList<Float>();
        List<Float> pEzCenterDrifts = new ArrayList<Float>();
        List<Float> eEzArrivalRatios = new ArrayList<Float>();
        int pEzH15ZeroCount = 0;
        int eEzH15ZeroCount = 0;
        boolean pStrikeActivePrev = false;
        boolean pStrikeEpisodeSawStaging = false;
        int pStrikePrevTargetDiv = -99;
        boolean eStrikeActivePrev = false;
        boolean eStrikeEpisodeSawStaging = false;
        int eStrikePrevTargetDiv = -99;

        for (int f = 0; f < nFrames; f++) {
            FrameRecord fr = battle.frames.get(f);
            float dt = dtAtFrame[f];
            if (fr.c2MaxUs > 0) {
                c2FrameMsList.add(Float.valueOf(fr.c2MaxUs / 1000f));
            }
            if (fr.frame60HzUs > 0) {
                sum60HzMs += (fr.frame60HzUs / 1000.0);
                count60Hz++;
            }
            if ((fr.otcFlags & BattleFlightRecorder.OTC_FLAG_PLAYER_DISRUPTED) != 0) {
                rep.fleetStats.playerOtcDisruptedSec += dt;
            }
            if ((fr.otcFlags & BattleFlightRecorder.OTC_FLAG_ENEMY_DISRUPTED) != 0) {
                rep.fleetStats.enemyOtcDisruptedSec += dt;
            }
            if (fr.objOwners != null) {
                for (int oi = 0; oi < fr.objOwners.length; oi++) {
                    if (fr.objOwners[oi] >= -1) {
                        objTotalTicks += 1.0;
                        if (fr.objOwners[oi] == 0) objPlayerTicks += 1.0;
                    }
                }
            }

            boolean pHasStrikeNow = false;
            boolean pStagingNow = false;
            int pTargetNow = -99;
            boolean eHasStrikeNow = false;
            boolean eStagingNow = false;
            int eTargetNow = -99;
            for (int sti = 0; sti < fr.strikes.size(); sti++) {
                StrikeSample st = fr.strikes.get(sti);
                if (st.side == 0) {
                    pHasStrikeNow = true;
                    pTargetNow = st.targetDivIdx;
                    if (st.committed) rep.fleetStats.playerStrikeCommittedFrames++;
                    else {
                        rep.fleetStats.playerStrikeStagingFrames++;
                        pStagingNow = true;
                    }
                } else {
                    eHasStrikeNow = true;
                    eTargetNow = st.targetDivIdx;
                    if (st.committed) rep.fleetStats.enemyStrikeCommittedFrames++;
                    else {
                        rep.fleetStats.enemyStrikeStagingFrames++;
                        eStagingNow = true;
                    }
                }
            }
            if (pHasStrikeNow) {
                if (!pStrikeActivePrev || (pTargetNow != pStrikePrevTargetDiv && pStrikePrevTargetDiv != -99 && pStagingNow)) {
                    if (pStrikeActivePrev) {
                        if (pStrikeEpisodeSawStaging) rep.fleetStats.playerStrikeEpisodesStaged++;
                        else rep.fleetStats.playerStrikeEpisodesBypassed++;
                    }
                    rep.fleetStats.playerStrikeEpisodesTotal++;
                    pStrikeEpisodeSawStaging = pStagingNow;
                } else if (pStagingNow) {
                    pStrikeEpisodeSawStaging = true;
                }
                pStrikeActivePrev = true;
                pStrikePrevTargetDiv = pTargetNow;
            } else if (pStrikeActivePrev) {
                if (pStrikeEpisodeSawStaging) rep.fleetStats.playerStrikeEpisodesStaged++;
                else rep.fleetStats.playerStrikeEpisodesBypassed++;
                pStrikeActivePrev = false;
                pStrikeEpisodeSawStaging = false;
                pStrikePrevTargetDiv = -99;
            }
            if (eHasStrikeNow) {
                if (!eStrikeActivePrev || (eTargetNow != eStrikePrevTargetDiv && eStrikePrevTargetDiv != -99 && eStagingNow)) {
                    if (eStrikeActivePrev) {
                        if (eStrikeEpisodeSawStaging) rep.fleetStats.enemyStrikeEpisodesStaged++;
                        else rep.fleetStats.enemyStrikeEpisodesBypassed++;
                    }
                    rep.fleetStats.enemyStrikeEpisodesTotal++;
                    eStrikeEpisodeSawStaging = eStagingNow;
                } else if (eStagingNow) {
                    eStrikeEpisodeSawStaging = true;
                }
                eStrikeActivePrev = true;
                eStrikePrevTargetDiv = eTargetNow;
            } else if (eStrikeActivePrev) {
                if (eStrikeEpisodeSawStaging) rep.fleetStats.enemyStrikeEpisodesStaged++;
                else rep.fleetStats.enemyStrikeEpisodesBypassed++;
                eStrikeActivePrev = false;
                eStrikeEpisodeSawStaging = false;
                eStrikePrevTargetDiv = -99;
            }

            // EXECUTE_STRIKE order compliance (allied AI divisions answer to their own OTC and are left out)
            for (int dsi = 0; dsi < fr.divs.size(); dsi++) {
                DivSample dv = fr.divs.get(dsi);
                if (dv.alive <= 0 || dv.divIdx < 0 || dv.divIdx >= nDivs) continue;
                DivDef dd = battle.divisions.get(dv.divIdx);
                if (dd == null || dd.ally) continue;
                if (!"EXECUTE_STRIKE".equals(battle.resolveOrderName(dv.orderOrd))) continue;
                String iName = battle.resolveIntentName(dv.intentOrd);
                boolean struck = isStrikeExecutionIntent(iName);
                boolean playerSide = dd.side == 0;
                Map<String, Float> bucket = playerSide
                        ? rep.fleetStats.playerStrikeOrderIntentSec
                        : rep.fleetStats.enemyStrikeOrderIntentSec;
                Float prevSec = bucket.get(iName);
                bucket.put(iName, Float.valueOf((prevSec != null ? prevSec.floatValue() : 0f) + dt));
                if (playerSide) {
                    rep.fleetStats.playerStrikeOrderSec += dt;
                    if (struck) rep.fleetStats.playerStrikeOrderStruckSec += dt;
                    else if (!Float.isNaN(dv.localForceRatio)) pDeclinedLfrs.add(Float.valueOf(dv.localForceRatio));
                } else {
                    rep.fleetStats.enemyStrikeOrderSec += dt;
                    if (struck) rep.fleetStats.enemyStrikeOrderStruckSec += dt;
                    else if (!Float.isNaN(dv.localForceRatio)) eDeclinedLfrs.add(Float.valueOf(dv.localForceRatio));
                }
            }

            for (int vsi = 0; vsi < fr.voidstrikes.size(); vsi++) {
                VoidstrikeSample vs = fr.voidstrikes.get(vsi);
                Integer key = Integer.valueOf(vs.vsNum);
                boolean reached = (vs.flags & BattleFlightRecorder.VS_FLAG_REACHED_TARGET) != 0 || vs.stage >= 2;
                if (vs.side == 0) {
                    Integer prevPk = pVsPeakFighters.get(key);
                    int pk = Math.max(vs.peakFighters, vs.liveFighters);
                    if (prevPk == null || pk > prevPk.intValue()) pVsPeakFighters.put(key, Integer.valueOf(pk));
                    Integer prevMin = pVsMinFighters.get(key);
                    if (prevMin == null || vs.liveFighters < prevMin.intValue()) pVsMinFighters.put(key, Integer.valueOf(vs.liveFighters));
                    if (reached) pVsReachedTarget.put(key, Boolean.TRUE);
                    else if (!pVsReachedTarget.containsKey(key)) pVsReachedTarget.put(key, Boolean.FALSE);
                } else {
                    if (reached) eVsReachedTarget.put(key, Boolean.TRUE);
                    else if (!eVsReachedTarget.containsKey(key)) eVsReachedTarget.put(key, Boolean.FALSE);
                }
            }

            float pFiringTsf = 0f;
            float eFiringTsf = 0f;
            targetFiringMass.clear();

            for (int i = 0; i < fr.ships.size(); i++) {
                ShipSample s = fr.ships.get(i);
                if (!s.isAlive() || s.shipIdx < 0 || s.shipIdx >= nShips) continue;
                ShipDef def = battle.ships.get(s.shipIdx);
                if (def == null) continue;
                boolean firing = (s.flags & BattleFlightRecorder.SHIP_FLAG_FIRING) != 0;
                if (!firing) continue;
                if (def.side == 0) {
                    pFiringTsf += def.tsf;
                    if (s.targetShipIdx >= 0) {
                        Float prev = targetFiringMass.get(Integer.valueOf(s.targetShipIdx));
                        targetFiringMass.put(Integer.valueOf(s.targetShipIdx), Float.valueOf((prev != null ? prev.floatValue() : 0f) + def.tsf));
                    }
                } else {
                    eFiringTsf += def.tsf;
                }
            }

            if (pFiringTsf + eFiringTsf >= 8.0f) {
                float lRatio = (pFiringTsf + 4f) / (eFiringTsf + 4f);
                lanchesterRatios.add(Float.valueOf(lRatio));
            }
            if (pFiringTsf >= 5.0f && !targetFiringMass.isEmpty()) {
                float totalTargeted = 0f;
                for (Float m : targetFiringMass.values()) totalTargeted += m.floatValue();
                if (totalTargeted > 1f) {
                    float hhi = 0f;
                    for (Float m : targetFiringMass.values()) {
                        float share = m.floatValue() / totalTargeted;
                        hhi += share * share;
                    }
                    herfindahls.add(Float.valueOf(hhi));
                }
            }

            // Symmetric Engagement Zone 15s Forward Calibration Check (Side 0 and Side 1)
            int fFuture = findFrameAtOrAfter(battle.frames, f, fr.time + 15.0f);
            if (fFuture > f) {
                FrameRecord futFr = battle.frames.get(fFuture);
                for (int zi = 0; zi < fr.zones.size(); zi++) {
                    ZoneSample zs = fr.zones.get(zi);
                    if (zs.hostileNow + zs.hostileIn15s < 4.0f) continue;
                    rep.fleetStats.ezEvaluatedFrames++;
                    if (zs.hostileIn15s <= 0.05f) pEzH15ZeroCount++;
                    float predRatio = zs.getHorizon15sRatio();
                    if (predRatio >= 1.25f) {
                        rep.fleetStats.ezSuperiorityFrames++;
                        float[] losses = computeZone15sDpHullLoss(battle, shipGrid, f, fFuture, nShips, zs);
                        if (losses[0] >= 4.0f && losses[0] > (losses[1] + 1.5f) * 1.60f) {
                            rep.fleetStats.ezMiscalibratedSuperiorityFrames++;
                        }
                    }
                    float predFriendly15 = zs.friendlyNow + zs.friendlyIn15s;
                    if (predFriendly15 >= 4.0f && zs.persistentId >= 0) {
                        for (int fzi = 0; fzi < futFr.zones.size(); fzi++) {
                            ZoneSample fz = futFr.zones.get(fzi);
                            if (fz.persistentId == zs.persistentId) {
                                pEzArrivalRatios.add(Float.valueOf(fz.friendlyNow / predFriendly15));
                                float cdx = fz.cx - zs.cx;
                                float cdy = fz.cy - zs.cy;
                                pEzCenterDrifts.add(Float.valueOf((float) Math.sqrt(cdx * cdx + cdy * cdy)));
                                break;
                            }
                        }
                    }
                }
                for (int zi = 0; zi < fr.enemyZones.size(); zi++) {
                    ZoneSample ezs = fr.enemyZones.get(zi);
                    if (ezs.hostileNow + ezs.hostileIn15s < 4.0f) continue;
                    rep.fleetStats.enemyEzEvaluatedFrames++;
                    if (ezs.hostileIn15s <= 0.05f) eEzH15ZeroCount++;
                    float predRatio = ezs.getHorizon15sRatio();
                    if (predRatio >= 1.25f) {
                        rep.fleetStats.enemyEzSuperiorityFrames++;
                        float[] losses = computeZone15sDpHullLoss(battle, shipGrid, f, fFuture, nShips, ezs);
                        // For Side 1, friendly loss is losses[1] (side 1) and hostile loss is losses[0] (side 0)
                        if (losses[1] >= 4.0f && losses[1] > (losses[0] + 1.5f) * 1.60f) {
                            rep.fleetStats.enemyEzMiscalibratedSuperiorityFrames++;
                        }
                    }
                    float predFriendly15 = ezs.friendlyNow + ezs.friendlyIn15s;
                    if (predFriendly15 >= 4.0f && ezs.persistentId >= 0) {
                        for (int fzi = 0; fzi < futFr.enemyZones.size(); fzi++) {
                            ZoneSample fz = futFr.enemyZones.get(fzi);
                            if (fz.persistentId == ezs.persistentId) {
                                eEzArrivalRatios.add(Float.valueOf(fz.friendlyNow / predFriendly15));
                                break;
                            }
                        }
                    }
                }
            }
        }
        if (pStrikeActivePrev) {
            if (pStrikeEpisodeSawStaging) rep.fleetStats.playerStrikeEpisodesStaged++;
            else rep.fleetStats.playerStrikeEpisodesBypassed++;
        }
        if (eStrikeActivePrev) {
            if (eStrikeEpisodeSawStaging) rep.fleetStats.enemyStrikeEpisodesStaged++;
            else rep.fleetStats.enemyStrikeEpisodesBypassed++;
        }
        rep.fleetStats.ezContinuousMatchedPairs = pEzArrivalRatios.size();
        if (!pEzArrivalRatios.isEmpty()) {
            rep.fleetStats.ezArrivalActualOverPredP50 = new Distribution(pEzArrivalRatios).p50;
            rep.fleetStats.ezCenterDriftP50Su = new Distribution(pEzCenterDrifts).p50;
        }
        rep.fleetStats.ezHostile15sZeroPct = rep.fleetStats.ezEvaluatedFrames > 0
                ? (100f * pEzH15ZeroCount / rep.fleetStats.ezEvaluatedFrames) : 0f;
        rep.fleetStats.enemyEzContinuousMatchedPairs = eEzArrivalRatios.size();
        if (!eEzArrivalRatios.isEmpty()) {
            rep.fleetStats.enemyEzArrivalActualOverPredP50 = new Distribution(eEzArrivalRatios).p50;
        }
        rep.fleetStats.enemyEzHostile15sZeroPct = rep.fleetStats.enemyEzEvaluatedFrames > 0
                ? (100f * eEzH15ZeroCount / rep.fleetStats.enemyEzEvaluatedFrames) : 0f;

        if (!pDeclinedLfrs.isEmpty()) {
            rep.fleetStats.playerStrikeDeclinedLfrP50 = new Distribution(pDeclinedLfrs).p50;
        }
        if (!eDeclinedLfrs.isEmpty()) {
            rep.fleetStats.enemyStrikeDeclinedLfrP50 = new Distribution(eDeclinedLfrs).p50;
        }
        rep.fleetStats.playerVoidstrikePackagesSeen = pVsReachedTarget.size();
        for (Boolean r : pVsReachedTarget.values()) {
            if (Boolean.TRUE.equals(r)) rep.fleetStats.playerVoidstrikeTargetReachedCount++;
        }
        int totalVsPeakFtrs = 0;
        int totalVsLostFtrs = 0;
        for (Map.Entry<Integer, Integer> e : pVsPeakFighters.entrySet()) {
            int pk = e.getValue().intValue();
            Integer mnObj = pVsMinFighters.get(e.getKey());
            int mn = mnObj != null ? mnObj.intValue() : pk;
            totalVsPeakFtrs += pk;
            totalVsLostFtrs += Math.max(0, pk - mn);
        }
        rep.fleetStats.playerVoidstrikeFighterLossPct = totalVsPeakFtrs > 0
                ? (100f * totalVsLostFtrs / totalVsPeakFtrs) : 0f;

        rep.fleetStats.enemyVoidstrikePackagesSeen = eVsReachedTarget.size();
        for (Boolean r : eVsReachedTarget.values()) {
            if (Boolean.TRUE.equals(r)) rep.fleetStats.enemyVoidstrikeTargetReachedCount++;
        }

        Distribution lDist = new Distribution(lanchesterRatios);
        Distribution hDist = new Distribution(herfindahls);
        Distribution c2Dist = new Distribution(c2FrameMsList);
        rep.fleetStats.lanchesterFocusIndexMean = lDist.count > 0 ? lDist.mean : 1.0f;
        rep.fleetStats.lanchesterFocusIndexP50 = lDist.count > 0 ? lDist.p50 : 1.0f;
        rep.fleetStats.fireConcentrationHerfindahlMean = hDist.mean;
        rep.fleetStats.playerObjectiveSharePct = objTotalTicks > 0 ? (float) (100.0 * objPlayerTicks / objTotalTicks) : 0f;
        rep.fleetStats.c2FrameP50Ms = c2Dist.p50;
        rep.fleetStats.c2FrameP95Ms = c2Dist.p90;
        rep.fleetStats.c2FrameMaxMs = c2Dist.max;
        rep.fleetStats.captain60HzAvgMs = count60Hz > 0 ? (float) (sum60HzMs / count60Hz) : 0f;

        if (rep.fleetStats.ezSuperiorityFrames > 0) {
            rep.fleetStats.ezCalibrationAccuracyPct = 100f * (rep.fleetStats.ezSuperiorityFrames - rep.fleetStats.ezMiscalibratedSuperiorityFrames)
                    / rep.fleetStats.ezSuperiorityFrames;
            if (rep.fleetStats.ezSuperiorityFrames >= 6 && rep.fleetStats.ezCalibrationAccuracyPct < 70.0f) {
                rep.anomalies.add(String.format(
                        Locale.ROOT,
                        "[MISCALIBRATED_ZONE_SUPERIORITY] Engagement Zones predicted 15s FIRE SUPERIORITY on %d frames, but lost >1.6x DP-hull trade over the next 15s on %d frames (calibration=%.1f%%).",
                        rep.fleetStats.ezSuperiorityFrames,
                        rep.fleetStats.ezMiscalibratedSuperiorityFrames,
                        rep.fleetStats.ezCalibrationAccuracyPct));
            }
        } else {
            rep.fleetStats.ezCalibrationAccuracyPct = 100f;
        }

        if (rep.fleetStats.enemyEzSuperiorityFrames > 0) {
            rep.fleetStats.enemyEzCalibrationAccuracyPct = 100f
                    * (rep.fleetStats.enemyEzSuperiorityFrames - rep.fleetStats.enemyEzMiscalibratedSuperiorityFrames)
                    / rep.fleetStats.enemyEzSuperiorityFrames;
        } else {
            rep.fleetStats.enemyEzCalibrationAccuracyPct = 100f;
        }

        return rep;
    }

    /** Intents a division takes when it actually executes an EXECUTE_STRIKE order (DivisionCommanderAI.applyOtcOrder). */
    static boolean isStrikeExecutionIntent(String intentName) {
        return "TOT_ALPHA_STRIKE".equals(intentName)
                || "TOT_MISSILE_STRIKE".equals(intentName)
                || "LAUNCH_ALPHA_STRIKE".equals(intentName);
    }

    private static String formatStrikeCompliance(String sideLabel, float orderSec, float struckSec,
                                                 Map<String, Float> intentSec, float declinedLfrP50) {
        if (orderSec < 0.25f) return sideLabel + "(no strike orders)";
        StringBuilder b = new StringBuilder(160);
        b.append(sideLabel).append(String.format(Locale.ROOT, "(order=%.1fdiv-s, struck=%.0f%%", orderSec, 100f * struckSec / orderSec));
        List<Map.Entry<String, Float>> rows = new ArrayList<Map.Entry<String, Float>>(intentSec.entrySet());
        Collections.sort(rows, new Comparator<Map.Entry<String, Float>>() {
            @Override
            public int compare(Map.Entry<String, Float> a, Map.Entry<String, Float> c) {
                return Float.compare(c.getValue().floatValue(), a.getValue().floatValue());
            }
        });
        int shown = 0;
        for (Map.Entry<String, Float> e : rows) {
            if (isStrikeExecutionIntent(e.getKey())) continue;
            if (shown == 0) b.append("; held instead:");
            b.append(String.format(Locale.ROOT, " %s %.0f%%", e.getKey(), 100f * e.getValue().floatValue() / orderSec));
            if (++shown >= 3) break;
        }
        if (!Float.isNaN(declinedLfrP50)) {
            b.append(String.format(Locale.ROOT, "; local ratio P50 when not striking=%.2f", declinedLfrP50));
        }
        b.append(')');
        return b.toString();
    }

    private static float[] computeZone15sDpHullLoss(
            RecordedBattle battle,
            ShipSample[][] shipGrid,
            int fNow,
            int fFuture,
            int nShips,
            ZoneSample zs) {
        float captureR = zs.radius + 900f;
        float captureRSq = captureR * captureR;
        float pDpHullLost = 0f;
        float eDpHullLost = 0f;
        for (int si = 0; si < nShips; si++) {
            ShipSample sNow = shipGrid[fNow][si];
            if (sNow == null || !sNow.isAlive()) continue;
            float dx = sNow.x - zs.cx;
            float dy = sNow.y - zs.cy;
            if (dx * dx + dy * dy > captureRSq) continue;
            ShipDef sDef = battle.ships.get(si);
            if (sDef == null) continue;
            ShipSample sFut = shipGrid[fFuture][si];
            int futHull = (sFut != null && sFut.isAlive()) ? sFut.hullPermille : 0;
            float lostFrac = Math.max(0f, (sNow.hullPermille - futHull) / 1000f);
            if (sDef.side == 0) pDpHullLost += lostFrac * sDef.dp;
            else eDpHullLost += lostFrac * sDef.dp;
        }
        return new float[]{pDpHullLost, eDpHullLost};
    }

    private static boolean isFriendlyLofOccludedV1Fallback(
            RecordedBattle battle,
            ShipSample[] frameShips,
            int selfIdx,
            ShipSample self,
            ShipDef selfDef) {
        return classifyFriendlyLofBlocker(battle, frameShips, selfIdx, self, selfDef) > 0;
    }

    /**
     * Classifies the primary hull blocking {@code self -> refEnemy}:
     * {@code 0 = clear}, {@code 1 = SAME_DIV}, {@code 2 = OTHER_DIV}, {@code 3 = HULK}.
     */
    private static int classifyFriendlyLofBlocker(
            RecordedBattle battle,
            ShipSample[] frameShips,
            int selfIdx,
            ShipSample self,
            ShipDef selfDef) {
        ShipSample refEnemy = resolveReferenceEnemyV1Fallback(battle, frameShips, self, selfDef);
        if (refEnemy == null) return 0;
        float dx = refEnemy.x - self.x;
        float dy = refEnemy.y - self.y;
        float distSq = dx * dx + dy * dy;
        if (distSq <= 8100f) return 0;
        float dist = (float) Math.sqrt(distSq);
        float ux = dx / dist;
        float uy = dy / dist;

        // Same ray test as BattleFlightRecorder.isFriendlyBlockingLineOfFire: live friendlies and hulks of either
        // side block, padded by the recorded collision radius (not a hull-size guess). Prefer attributing live
        // OTHER_DIV / SAME_DIV blockers over hulks when multiple hulls overlap the firing ray.
        int found = 0;
        for (int i = 0; i < frameShips.length; i++) {
            if (i == selfIdx) continue;
            ShipSample blocker = frameShips[i];
            if (blocker == null || blocker == refEnemy) continue;
            ShipDef blockerDef = battle.ships.get(i);
            if (blockerDef == null) continue;
            boolean alive = blocker.isAlive();
            if (alive && blockerDef.side != selfDef.side) continue;
            if (!alive && (blocker.flags & BattleFlightRecorder.SHIP_FLAG_RETREATING) != 0) continue;
            float ax = blocker.x - self.x;
            float ay = blocker.y - self.y;
            float proj = ax * ux + ay * uy;
            if (proj <= 45f || proj >= dist - 45f) continue;
            float perp = Math.abs(ax * (-uy) + ay * ux);
            float blockRad = Math.max(45f, blockerDef.colRad * 0.92f + 28f);
            if (perp <= blockRad) {
                if (!alive) {
                    if (found == 0) found = 3;
                } else if (self.divIdx >= 0 && blocker.divIdx == self.divIdx) {
                    if (found == 0 || found == 3) found = 1;
                } else {
                    return 2;
                }
            }
        }
        return found;
    }

    private static boolean isOutOfArcV1Fallback(
            RecordedBattle battle,
            ShipSample[] frameShips,
            int selfIdx,
            ShipSample self,
            ShipDef selfDef) {
        ShipSample refEnemy = resolveReferenceEnemyV1Fallback(battle, frameShips, self, selfDef);
        if (refEnemy == null) return false;
        float bearing = (float) Math.toDegrees(Math.atan2(refEnemy.y - self.y, refEnemy.x - self.x));
        float diff = Math.abs(normalizeAngleDeg(bearing - self.facing));
        return diff > Math.max(45f, selfDef.primaryArcDeg * 0.5f + 22f);
    }

    private static float computeNearestEnemyDistV1Fallback(
            RecordedBattle battle,
            ShipSample[] frameShips,
            ShipSample self,
            ShipDef selfDef) {
        if (self.nearestEnemyDistSu > 0f) return self.nearestEnemyDistSu;
        ShipSample refEnemy = resolveReferenceEnemyV1Fallback(battle, frameShips, self, selfDef);
        if (refEnemy == null) return 99999f;
        float dx = refEnemy.x - self.x;
        float dy = refEnemy.y - self.y;
        return (float) Math.sqrt(dx * dx + dy * dy);
    }

    private static float estimateBearingRangeV1Fallback(
            RecordedBattle battle,
            DivSample[] frameDivs,
            ShipSample self,
            ShipDef selfDef) {
        if (self.divIdx >= 0 && self.divIdx < frameDivs.length && frameDivs[self.divIdx] != null) {
            float divStandoff = frameDivs[self.divIdx].standoff;
            if (divStandoff > 250f && selfDef.mainRange > divStandoff * 1.18f) {
                return divStandoff;
            }
        }
        return selfDef.bearingRange > 100f ? selfDef.bearingRange : (selfDef.mainRange * 0.85f);
    }

    private static ShipSample resolveReferenceEnemyV1Fallback(
            RecordedBattle battle,
            ShipSample[] frameShips,
            ShipSample self,
            ShipDef selfDef) {
        if (self.targetShipIdx >= 0 && self.targetShipIdx < frameShips.length) {
            ShipSample t = frameShips[self.targetShipIdx];
            if (t != null && t.isAlive()) return t;
        }
        ShipSample best = null;
        float bestD2 = Float.MAX_VALUE;
        for (int i = 0; i < frameShips.length; i++) {
            ShipSample cand = frameShips[i];
            if (cand == null || !cand.isAlive()) continue;
            ShipDef cDef = battle.ships.get(i);
            if (cDef == null || cDef.side == selfDef.side) continue;
            float dx = cand.x - self.x;
            float dy = cand.y - self.y;
            float d2 = dx * dx + dy * dy;
            if (d2 < bestD2) {
                bestD2 = d2;
                best = cand;
            }
        }
        return best;
    }

    private static float normalizeAngleDeg(float deg) {
        float a = deg % 360f;
        if (a > 180f) a -= 360f;
        if (a < -180f) a += 360f;
        return a;
    }

    private static int findFrameAtOrAfter(List<FrameRecord> frames, int startIdx, float targetTime) {
        for (int i = startIdx + 1, n = frames.size(); i < n; i++) {
            if (frames.get(i).time >= targetTime) return i;
        }
        return -1;
    }

    // =========================================================================
    // 6. COUNTERFACTUAL 2D SIM-ARENA SNAPSHOT RE-EVALUATOR
    // =========================================================================

    /**
     * Reconstructs the exact 2D tactical board at {@code targetTimeSec} inside a live headless {@link SimArena}
     * and runs current {@link OtcAI} + {@link DivisionCommanderAI} against that real snapshot so C2 fixes can be
     * verified deterministically on moments captured from modded gameplay.
     */
    public static CounterfactualSnapshot reconstructSimArenaAtTime(RecordedBattle battle, float targetTimeSec) {
        if (battle == null || battle.frames.isEmpty()) {
            throw new IllegalArgumentException("RecordedBattle contains no frames");
        }
        FrameRecord chosen = battle.frames.get(0);
        float bestDiff = Math.abs(chosen.time - targetTimeSec);
        for (int i = 1; i < battle.frames.size(); i++) {
            FrameRecord cand = battle.frames.get(i);
            float diff = Math.abs(cand.time - targetTimeSec);
            if (diff < bestDiff) {
                bestDiff = diff;
                chosen = cand;
            }
        }

        BattleGroupState pGroup = new BattleGroupState(0, new CommanderProfile(null, "steady"));
        BattleGroupState eGroup = new BattleGroupState(1, new CommanderProfile(null, "aggressive"));
        pGroup.useConvergence = battle.playerConv;

        SimArena arena = new SimArena(
                "Counterfactual Snapshot @ " + String.format(Locale.ROOT, "%.1fs", chosen.time),
                battle.sourceLabel,
                pGroup,
                eGroup);
        arena.mapWidth = Math.max(10000f, battle.mapW);
        arena.mapHeight = Math.max(10000f, battle.mapH);
        arena.elapsedTime = chosen.time;

        // Reconstruct objectives
        for (int oi = 0; oi < battle.objectives.size(); oi++) {
            final ObjDef od = battle.objectives.get(oi);
            if (od == null) continue;
            final int owner = (chosen.objOwners != null && oi < chosen.objOwners.length) ? chosen.objOwners[oi] : -1;
            final Vector2f loc = new Vector2f(od.x, od.y);
            BattleObjectiveAPI objProxy = (BattleObjectiveAPI) Proxy.newProxyInstance(
                    BattleObjectiveAPI.class.getClassLoader(),
                    new Class<?>[]{BattleObjectiveAPI.class},
                    (p, m, a) -> {
                        String n = m.getName();
                        if ("getType".equals(n) || "getDisplayName".equals(n)) return od.objType;
                        if ("getLocation".equals(n)) return loc;
                        if ("getOwner".equals(n)) return Integer.valueOf(owner);
                        if ("equals".equals(n)) return Boolean.valueOf(p == a[0]);
                        if ("hashCode".equals(n)) return Integer.valueOf(System.identityHashCode(p));
                        Class<?> rt = m.getReturnType();
                        if (rt == boolean.class) return Boolean.FALSE;
                        if (rt == int.class) return Integer.valueOf(0);
                        if (rt == float.class) return Float.valueOf(0f);
                        return null;
                    });
            arena.objectives.add(objProxy);
        }

        // Reconstruct divisions
        DivisionState[] divStates = new DivisionState[battle.divisions.size()];
        Map<Integer, DivSample> recordedDivByIdx = new HashMap<Integer, DivSample>();
        for (int i = 0; i < chosen.divs.size(); i++) {
            DivSample ds = chosen.divs.get(i);
            recordedDivByIdx.put(Integer.valueOf(ds.divIdx), ds);
        }
        for (int di = 0; di < battle.divisions.size(); di++) {
            DivDef dd = battle.divisions.get(di);
            if (dd == null) continue;
            DivisionArchetype arch = DivisionArchetype.CRUISER_DIVISION;
            try {
                arch = DivisionArchetype.valueOf(dd.archetype);
            } catch (Throwable ignored) {
            }
            DivisionState ds = new DivisionState(
                    dd.id,
                    dd.side,
                    di + 1,
                    arch,
                    dd.name,
                    new CommanderProfile(null, dd.side == 0 ? "steady" : "aggressive"));
            ds.isDesignatedReserve = dd.reserve;
            divStates[di] = ds;
        }

        // Fallback divisions for unassigned hulls
        DivisionState unassignedP0 = null;
        DivisionState unassignedP1 = null;

        boolean anyHiddenFromPlayer = false;
        SimArena.SimShipState[] spawnedByIdx = new SimArena.SimShipState[battle.ships.size()];

        for (int i = 0; i < chosen.ships.size(); i++) {
            ShipSample ss = chosen.ships.get(i);
            if (!ss.isAlive() || ss.shipIdx < 0 || ss.shipIdx >= battle.ships.size()) continue;
            ShipDef sd = battle.ships.get(ss.shipIdx);
            if (sd == null) continue;

            if (sd.side == 1 && (ss.flags & BattleFlightRecorder.SHIP_FLAG_VIS_TO_P0) == 0) {
                anyHiddenFromPlayer = true;
            }

            DivisionState targetDiv = null;
            int dIdx = ss.divIdx >= 0 ? ss.divIdx : sd.initDiv;
            if (dIdx >= 0 && dIdx < divStates.length) {
                targetDiv = divStates[dIdx];
            }
            if (targetDiv == null) {
                if (sd.side == 0) {
                    if (unassignedP0 == null) {
                        unassignedP0 = new DivisionState("unassigned_p0", 0, 90, DivisionArchetype.CRUISER_DIVISION,
                                "Ad-Hoc Escort Div", new CommanderProfile(null, "steady"));
                    }
                    targetDiv = unassignedP0;
                } else {
                    if (unassignedP1 == null) {
                        unassignedP1 = new DivisionState("unassigned_p1", 1, 91, DivisionArchetype.CRUISER_DIVISION,
                                "Enemy Contact Group", new CommanderProfile(null, "aggressive"));
                    }
                    targetDiv = unassignedP1;
                }
            }

            HullSize hs = HullSize.CRUISER;
            try {
                hs = HullSize.valueOf(sd.size);
            } catch (Throwable ignored) {
            }

            SimArena.SimShipState simShip = arena.addShip(
                    targetDiv,
                    sd.id,
                    sd.name,
                    sd.hullId,
                    hs,
                    ss.x,
                    ss.y,
                    Math.max(25f, sd.maxSpeed),
                    Math.max(450f, sd.mainRange),
                    0,
                    targetDiv.archetype != null && targetDiv.archetype.isCarrierArchetype() ? 2 : 0);
            simShip.detailedCombatModel = true;
            simShip.velocity.set(ss.vx, ss.vy);
            simShip.facing = ss.facing;
            simShip.maxHullHp = Math.max(500f, sd.maxHp);
            simShip.hullLevel = Math.max(0.01f, ss.hullPermille / 1000f);
            simShip.armorIntegrity = Math.max(0.01f, ss.armorPermille / 1000f);
            simShip.maxFluxCap = Math.max(500f, sd.maxFlux);
            simShip.fluxLevel = Math.max(0f, ss.fluxPermille / 1000f);
            simShip.hardFluxFraction = ss.fluxPermille > 0
                    ? Math.min(1f, (float) ss.hardFluxPermille / ss.fluxPermille) : 0f;
            if ((ss.flags & BattleFlightRecorder.SHIP_FLAG_OVERLOADED) != 0) {
                simShip.overloadTimer = 3.0f;
            }

            // Synthesize calibrated primary weapon mount matching recorded mainRange & TSF power
            float estDps = Math.max(80f, sd.tsf * 24f);
            SimArena.SimWeaponMount mainMount = new SimArena.SimWeaponMount(
                    "rec_main_" + sd.idx,
                    WeaponType.BALLISTIC,
                    hs == HullSize.CAPITAL_SHIP ? WeaponSize.LARGE : (hs == HullSize.CRUISER ? WeaponSize.MEDIUM : WeaponSize.SMALL),
                    DamageType.KINETIC,
                    Math.max(450f, sd.mainRange),
                    240f,
                    0f,
                    estDps,
                    estDps,
                    estDps * 0.85f,
                    1.0f,
                    false,
                    0,
                    false,
                    false,
                    false);
            simShip.weaponMounts.add(mainMount);
            simShip.weapons.add(mainMount.proxy);
            spawnedByIdx[ss.shipIdx] = simShip;
        }

        // Attach only populated divisions to BattleGroupStates
        for (int di = 0; di < divStates.length; di++) {
            DivisionState ds = divStates[di];
            if (ds != null && !ds.members.isEmpty()) {
                if (ds.side == 0) pGroup.divisions.add(ds);
                else eGroup.divisions.add(ds);
            }
        }
        if (unassignedP0 != null && !unassignedP0.members.isEmpty()) pGroup.divisions.add(unassignedP0);
        if (unassignedP1 != null && !unassignedP1.members.isEmpty()) eGroup.divisions.add(unassignedP1);

        // Restore ship targets
        for (int i = 0; i < chosen.ships.size(); i++) {
            ShipSample ss = chosen.ships.get(i);
            if (ss.shipIdx >= 0 && ss.shipIdx < spawnedByIdx.length
                    && ss.targetShipIdx >= 0 && ss.targetShipIdx < spawnedByIdx.length) {
                SimArena.SimShipState a = spawnedByIdx[ss.shipIdx];
                SimArena.SimShipState b = spawnedByIdx[ss.targetShipIdx];
                if (a != null && b != null) {
                    a.shipTarget = b.proxy;
                }
            }
        }

        if (anyHiddenFromPlayer) {
            arena.enableFogOfWar();
        }

        // Run full modern C2 stack once on this exact 2D snapshot
        OtcAI.updateTelemetry(arena.engineProxy, pGroup);
        OtcAI.updateTelemetry(arena.engineProxy, eGroup);
        BattlefieldFirepowerEvaluator.setActiveOpposingViews(eGroup, pGroup);
        BattlefieldFirepowerEvaluator.evaluateAllGroupsTimeSpaceConvergenceOncePerTick(
                arena.engineProxy, chosen.time, pGroup, null, eGroup, eGroup, pGroup);
        OtcAI.evaluateOtcStrategy(arena.engineProxy, pGroup, eGroup, chosen.time);
        OtcAI.evaluateOtcStrategy(arena.engineProxy, eGroup, pGroup, chosen.time);
        DivisionCommanderAI.evaluateAndExecuteDivisions(arena.engineProxy, pGroup, eGroup, chosen.time);
        DivisionCommanderAI.evaluateAndExecuteDivisions(arena.engineProxy, eGroup, pGroup, chosen.time);

        CounterfactualSnapshot snap = new CounterfactualSnapshot();
        snap.snapshotTimeSec = chosen.time;
        snap.arena = arena;
        snap.playerGroup = pGroup;
        snap.enemyGroup = eGroup;
        snap.activeEngagementZones = pGroup.activeEngagementZoneCount;

        for (int di = 0; di < divStates.length; di++) {
            DivisionState ds = divStates[di];
            if (ds == null || ds.side != 0 || ds.members.isEmpty()) continue;
            DivSample recD = recordedDivByIdx.get(Integer.valueOf(di));
            CounterfactualDivisionComparison cmp = new CounterfactualDivisionComparison();
            cmp.divisionName = ds.displayName;
            cmp.recordedOrder = recD != null ? battle.resolveOrderName(recD.orderOrd) : "UNKNOWN";
            cmp.recordedIntent = recD != null ? battle.resolveIntentName(recD.intentOrd) : "UNKNOWN";
            cmp.reEvaluatedOrder = (ds.otcOrder != null && ds.otcOrder.type != null) ? ds.otcOrder.type.name() : "NONE";
            cmp.reEvaluatedIntent = ds.currentIntent != null ? ds.currentIntent.name() : "NONE";
            snap.divisionComparisons.add(cmp);
        }

        return snap;
    }

    // =========================================================================
    // 7. SELF-CONTAINED HTML5 2D FLIGHT-RECORDER & STATISTICAL VIEWER
    // =========================================================================

    public static void exportInteractiveViewerHtml(
            List<String> rawNdjsonPayloads,
            List<String> labels,
            File outFile) throws Exception {
        StringBuilder sb = new StringBuilder(163840);
        sb.append("<!DOCTYPE html><html lang='en'><head><meta charset='UTF-8'>\n");
        sb.append("<title>Division AI — Battle Flight Recorder & 3-Tier Statistical Suite</title>\n");
        sb.append("<style>\n");
        sb.append("*{box-sizing:border-box;}\n");
        sb.append("body{margin:0;background:#060a11;color:#d8e8f5;font-family:Consolas,'JetBrains Mono',monospace;display:flex;flex-direction:column;height:100vh;overflow:hidden;}\n");
        sb.append("#topbar{height:48px;background:#0c1422;border-bottom:1px solid #1d334d;display:flex;align-items:center;gap:8px;padding:0 14px;flex-shrink:0;}\n");
        sb.append("#topbar h1{margin:0;font-size:13.5px;color:#5ce6a0;letter-spacing:0.6px;margin-right:6px;}\n");
        sb.append("select,button,label.btn{background:#122136;color:#d8e8f5;border:1px solid #2b4d73;padding:5px 9px;font-family:inherit;font-size:11.5px;border-radius:3px;cursor:pointer;}\n");
        sb.append("button:hover,label.btn:hover{background:#1b3250;}\n");
        sb.append("button.active{background:#1b4738;border-color:#5ce6a0;color:#8ef7be;}\n");
        sb.append("#workspace{flex:1;display:flex;overflow:hidden;}\n");
        sb.append("#canvasWrap{flex:1;position:relative;display:flex;flex-direction:column;background:#04070c;overflow:hidden;}\n");
        sb.append("#map{flex:1;width:100%;height:100%;cursor:grab;}\n");
        sb.append("#map:active{cursor:grabbing;}\n");
        sb.append("#sparkWrap{height:44px;background:#070d17;border-top:1px solid #16283d;position:relative;cursor:pointer;}\n");
        sb.append("#sparkCanvas{width:100%;height:100%;display:block;}\n");
        sb.append("#timeline{height:40px;background:#0a111d;border-top:1px solid #1a2d44;display:flex;align-items:center;gap:10px;padding:0 14px;}\n");
        sb.append("#scrubber{flex:1;}\n");
        sb.append("#hudBadge{position:absolute;top:10px;left:12px;background:rgba(10,17,29,0.90);border:1px solid #233c59;padding:7px 10px;font-size:11.5px;line-height:1.45;pointer-events:none;border-radius:3px;}\n");
        sb.append("#inspector{position:absolute;bottom:92px;left:12px;background:rgba(10,17,29,0.94);border:1px solid #2b4d73;padding:7px 10px;font-size:11px;line-height:1.4;max-width:430px;pointer-events:none;border-radius:3px;display:none;}\n");
        sb.append("#drawer{width:560px;background:#0b121e;border-left:1px solid #1d334d;display:flex;flex-direction:column;flex-shrink:0;}\n");
        sb.append("#tabs{display:flex;border-bottom:1px solid #1d334d;background:#090f19;}\n");
        sb.append(".tab{flex:1;text-align:center;padding:9px 4px;font-size:11.5px;cursor:pointer;border-bottom:2px solid transparent;color:#8aa6c0;}\n");
        sb.append(".tab.active{color:#5ce6a0;border-bottom-color:#5ce6a0;background:#0e1828;}\n");
        sb.append("#tabContent{flex:1;overflow-y:auto;padding:10px 12px;font-size:11.5px;line-height:1.45;}\n");
        sb.append("table{width:100%;border-collapse:collapse;font-size:10.8px;margin-top:6px;}\n");
        sb.append("th,td{border-bottom:1px solid #16263a;padding:4px 5px;text-align:left;}\n");
        sb.append("th{color:#7ec2ff;position:sticky;top:0;background:#0b121e;}\n");
        sb.append(".kpiGrid{display:grid;grid-template-columns:1fr 1fr;gap:8px;margin-bottom:10px;}\n");
        sb.append(".kpi{background:#0f1a2b;border:1px solid #1d334d;padding:7px 9px;border-radius:3px;}\n");
        sb.append(".kpi .lbl{font-size:10.5px;color:#8aa6c0;}\n");
        sb.append(".kpi .val{font-size:14.5px;color:#5ce6a0;font-weight:bold;margin-top:2px;}\n");
        sb.append(".anom{background:#291318;border-left:3px solid #ff5c6c;padding:6px 8px;margin-bottom:6px;color:#ffd0d5;font-size:11px;}\n");
        sb.append(".evline{border-bottom:1px solid #122031;padding:3px 0;cursor:pointer;}\n");
        sb.append(".evline:hover{background:#111d2e;}\n");
        sb.append(".dropHint{color:#8aa6c0;font-size:11px;margin-left:auto;}\n");
        sb.append("</style></head><body>\n");

        sb.append("<div id='topbar'>\n");
        sb.append("  <h1>DIVISION AI — FLIGHT RECORDER</h1>\n");
        sb.append("  <select id='battleSel' onchange='selectBattle(this.value)'></select>\n");
        sb.append("  <label class='btn'>Load .data / .ndjson<input id='fileIn' type='file' multiple accept='.data,.ndjson,.divreplay,.txt' style='display:none' onchange='handleFiles(this.files)'></label>\n");
        sb.append("  <button id='togZones' class='active' onclick='toggleLayer(\"zones\",this)'>P0 Zones</button>\n");
        sb.append("  <button id='togEZones' class='active' onclick='toggleLayer(\"eZones\",this)'>P1 Zones</button>\n");
        sb.append("  <button id='togDivs' class='active' onclick='toggleLayer(\"divs\",this)'>Divisions</button>\n");
        sb.append("  <button id='togVoid' class='active' onclick='toggleLayer(\"voidstrikes\",this)'>Voidstrikes</button>\n");
        sb.append("  <button id='togVision' onclick='toggleLayer(\"vision\",this)'>Vision 3000u</button>\n");
        sb.append("  <button id='togRanges' onclick='toggleLayer(\"ranges\",this)'>Gun Ranges</button>\n");
        sb.append("  <button onclick='resetCamera()'>Fit Map</button>\n");
        sb.append("  <span class='dropHint'>Drop battle_XX_p*.data anywhere</span>\n");
        sb.append("</div>\n");

        sb.append("<div id='workspace'>\n");
        sb.append("  <div id='canvasWrap'>\n");
        sb.append("    <canvas id='map'></canvas>\n");
        sb.append("    <div id='hudBadge'>No battle loaded — drop battle_XX_p0.data or use Load button.</div>\n");
        sb.append("    <div id='inspector'></div>\n");
        sb.append("    <div id='sparkWrap' title='Click to jump to timestamp (Green=P0 Firing TSF, Red=P1 Firing TSF, Gold ticks=C2 signals)'><canvas id='sparkCanvas'></canvas></div>\n");
        sb.append("    <div id='timeline'>\n");
        sb.append("      <button id='playBtn' onclick='togglePlay()'>Play</button>\n");
        sb.append("      <button onclick='stepFrame(-1)'>&lt;</button>\n");
        sb.append("      <button onclick='stepFrame(1)'>&gt;</button>\n");
        sb.append("      <input id='scrubber' type='range' min='0' max='0' value='0' oninput='scrubTo(this.value)'>\n");
        sb.append("      <span id='timeLbl'>0.0s / 0.0s</span>\n");
        sb.append("      <select id='spdSel' onchange='playSpeed=parseFloat(this.value)'><option value='1'>1x</option><option value='2' selected>2x</option><option value='4'>4x</option><option value='8'>8x</option></select>\n");
        sb.append("    </div>\n");
        sb.append("  </div>\n");
        sb.append("  <div id='drawer'>\n");
        sb.append("    <div id='tabs'>\n");
        sb.append("      <div class='tab active' onclick='setTab(\"fleet\",this)'>Fleet & OTC</div>\n");
        sb.append("      <div class='tab' onclick='setTab(\"divs\",this)'>Divisions</div>\n");
        sb.append("      <div class='tab' onclick='setTab(\"ships\",this)'>Ships & Gunnery</div>\n");
        sb.append("      <div class='tab' onclick='setTab(\"events\",this)'>C2 Radio</div>\n");
        sb.append("    </div>\n");
        sb.append("    <div id='tabContent'></div>\n");
        sb.append("  </div>\n");
        sb.append("</div>\n");

        sb.append("<script>\n");
        sb.append("const EMBEDDED_RAW = [\n");
        if (rawNdjsonPayloads != null) {
            for (int i = 0; i < rawNdjsonPayloads.size(); i++) {
                if (i > 0) sb.append(",\n");
                String lbl = (labels != null && i < labels.size()) ? labels.get(i) : ("Battle " + (i + 1));
                sb.append("{\"label\":\"").append(escapeJs(lbl)).append("\",\"ndjson\":\"")
                        .append(escapeJs(rawNdjsonPayloads.get(i))).append("\"}");
            }
        }
        sb.append("\n];\n");

        sb.append("const BATTLES = [];\n");
        sb.append("let curB = -1, curF = 0, playing = false, playSpeed = 2.0, activeTab = 'fleet';\n");
        sb.append("let layers = {zones:true, eZones:true, divs:true, voidstrikes:true, vision:false, ranges:false};\n");
        sb.append("let cam = {x:0, y:0, zoom:0.055, dragging:false, lx:0, ly:0};\n\n");

        sb.append("function parseNdjsonBattle(label, text){\n");
        sb.append("  const b = {label, meta:{v:1,dp:[0,0,0,0,0,0],phases:[],setpieces:[],orders:[],intents:[],zoneTitles:[],mapW:18000,mapH:18000,sampleDt:0.5}, objs:[], divs:[], ships:[], events:[], frames:[]};\n");
        sb.append("  const lines = text.split(/\\r?\\n/);\n");
        sb.append("  for(const ln of lines){\n");
        sb.append("    if(!ln || ln[0]!=='{') continue;\n");
        sb.append("    let o; try{o=JSON.parse(ln);}catch(e){continue;}\n");
        sb.append("    if(o.type==='META') b.meta = Object.assign(b.meta, o);\n");
        sb.append("    else if(o.type==='OBJ') b.objs[o.idx] = o;\n");
        sb.append("    else if(o.type==='DIV') b.divs[o.idx] = o;\n");
        sb.append("    else if(o.type==='SHIP') b.ships[o.idx] = o;\n");
        sb.append("    else if(o.type==='EVT') b.events.push(o);\n");
        sb.append("    else if(o.type==='FRM') b.frames.push(o);\n");
        sb.append("  }\n");
        sb.append("  b.stats = analyzeBattleJs(b);\n");
        sb.append("  return b;\n");
        sb.append("}\n\n");

        sb.append("function analyzeBattleJs(b){\n");
        sb.append("  const nS=b.ships.length, nD=b.divs.length, nF=b.frames.length;\n");
        sb.append("  const isV2=(b.meta.v||1)>=2;\n");
        sb.append("  const dt0 = Math.max(0.1, b.meta.sampleDt||0.5);\n");
        sb.append("  const sStats = b.ships.map(def=>({def, surv:0, inR:0, fir:0, lof:0, brk:0, arc:0, hes:0, strag:0, iso:0, peakFlx:0, ovl:0, vnt:0, mobV:0, vntV:0, hull0:-1, hullEnd:0, aliveEnd:false}));\n");
        sb.append("  const dStats = b.divs.map(def=>({def, act:0, flips:0, rapid:0, seg:0, curI:-999, dwell:0, spreads:[], cohOk:0, cohTot:0, contactErrs:[], closeSpds:[], prevDist:null, prevTgt:-1}));\n");
        sb.append("  let lSum=0,lCnt=0, ezSup=0, eEzSup=0, c2Max=0, vsSeen=new Set(), eVsSeen=new Set();\n");
        sb.append("  const pFirSeries=new Float32Array(nF), eFirSeries=new Float32Array(nF);\n");
        sb.append("  const prevOvl=new Array(nS).fill(false), prevVnt=new Array(nS).fill(false), prevHull=new Array(nS).fill(1000);\n");
        sb.append("  for(let f=0;f<nF;f++){\n");
        sb.append("    const fr=b.frames[f]; const dt=(f+1<nF)?Math.max(0.05,b.frames[f+1].t-fr.t):dt0;\n");
        sb.append("    if((fr.c2Us||0)/1000 > c2Max) c2Max=(fr.c2Us||0)/1000;\n");
        sb.append("    let pFir=0, eFir=0;\n");
        sb.append("    const divMap=new Map(); for(const d of (fr.divs||[])) divMap.set(d[0],d);\n");
        sb.append("    const shipArr=fr.ships||[];\n");
        sb.append("    for(const t of shipArr){\n");
        sb.append("      const si=t[0], flg=t[12], alive=(flg&1)!==0 && t[6]>0; if(!alive||!sStats[si]) continue;\n");
        sb.append("      const st=sStats[si]; st.surv+=dt;\n");
        sb.append("      if(st.hull0<0) st.hull0=t[6]; st.hullEnd=t[6];\n");
        sb.append("      if(t[8]*0.1>st.peakFlx) st.peakFlx=t[8]*0.1;\n");
        sb.append("      const ov=(flg&4)!==0, vn=(flg&8)!==0;\n");
        sb.append("      if(ov&&!prevOvl[si]) st.ovl++; if(vn&&!prevVnt[si]) st.vnt++;\n");
        sb.append("      prevOvl[si]=ov; prevVnt[si]=vn;\n");
        sb.append("      if((flg&512)!==0 && !ov && !vn && t[8]<850){\n");
        sb.append("        st.inR+=dt;\n");
        sb.append("        if((flg&2)!==0){ st.fir+=dt; } else {\n");
        sb.append("          let lof=(flg&32768)!==0, inBrk=(flg&16384)!==0, outArc=(flg&65536)!==0;\n");
        sb.append("          if(!isV2){\n");
        sb.append("            const dv=divMap.get(t[11]); const std=dv?(dv[16]||800):800;\n");
        sb.append("            if((st.def.range||1000)>std*1.18) inBrk=false; else inBrk=true;\n");
        sb.append("          }\n");
        sb.append("          if(lof) st.lof+=dt; else if(!inBrk) st.brk+=dt; else if(outArc) st.arc+=dt; else st.hes+=dt;\n");
        sb.append("        }\n");
        sb.append("      }\n");
        sb.append("      if((flg&256)!==0){ st.strag+=dt; if(t[6]<prevHull[si]-5) st.iso+=dt; }\n");
        sb.append("      if((flg&1024)!==0) st.mobV+=dt; if((flg&2048)!==0) st.vntV+=dt;\n");
        sb.append("      if((flg&2)!==0){ if(st.def.side===0) pFir+=(st.def.tsf||5); else eFir+=(st.def.tsf||5); }\n");
        sb.append("      prevHull[si]=t[6];\n");
        sb.append("      if(f===nF-1) st.aliveEnd=true;\n");
        sb.append("    }\n");
        sb.append("    pFirSeries[f]=pFir; eFirSeries[f]=eFir;\n");
        sb.append("    if(pFir+eFir>=8){ lSum+=(pFir+4)/(eFir+4); lCnt++; }\n");
        sb.append("    for(const d of (fr.divs||[])){\n");
        sb.append("      const di=d[0]; if(!dStats[di]||d[1]<=0) continue; const ds=dStats[di]; ds.act+=dt;\n");
        sb.append("      if(ds.curI===-999){ds.curI=d[2];ds.dwell=dt;} else if(ds.curI===d[2]){ds.dwell+=dt;} else {if(ds.seg>0&&ds.dwell<3)ds.rapid++; ds.seg++; ds.flips++; ds.curI=d[2]; ds.dwell=dt;}\n");
        sb.append("      if(d[1]>=2){ const r=d[11]/Math.max(320,d[12]); ds.spreads.push(r); ds.cohTot+=dt; if(r<=1.15) ds.cohOk+=dt; }\n");
        sb.append("      const tgt=divMap.get(d[15]); const std=d[16]||800;\n");
        sb.append("      if(tgt && tgt[1]>0 && std>150){\n");
        sb.append("        const dist=Math.hypot(tgt[5]-d[5],tgt[6]-d[6]);\n");
        sb.append("        if(dist<=Math.max(std*1.65,std+650)) ds.contactErrs.push(dist-std);\n");
        sb.append("        else if(ds.prevDist!==null && ds.prevTgt===d[15] && dt>0.05) ds.closeSpds.push((ds.prevDist-dist)/dt);\n");
        sb.append("        ds.prevDist=dist; ds.prevTgt=d[15];\n");
        sb.append("      } else { ds.prevDist=null; }\n");
        sb.append("    }\n");
        sb.append("    for(const z of (fr.zones||[])){ const fn=(z[5]+z[6])*0.1, hn=(z[7]+z[8])*0.1; if(hn>=4 && fn/hn>=1.25) ezSup++; }\n");
        sb.append("    for(const z of (fr.eZones||[])){ const fn=(z[5]+z[6])*0.1, hn=(z[7]+z[8])*0.1; if(hn>=4 && fn/hn>=1.25) eEzSup++; }\n");
        sb.append("    for(const vs of (fr.voidstrikes||[])){ if(vs[0]===0) vsSeen.add(vs[1]); else eVsSeen.add(vs[1]); }\n");
        sb.append("  }\n");
        sb.append("  const anoms=[];\n");
        sb.append("  for(const st of sStats){ if(!st||!st.def) continue;\n");
        sb.append("    st.gunPct = st.inR>0.2 ? (100*st.fir/st.inR) : 0;\n");
        sb.append("    st.lofPct = st.inR>0.2 ? (100*st.lof/st.inR) : 0;\n");
        sb.append("    st.brkPct = st.inR>0.2 ? (100*st.brk/st.inR) : 0;\n");
        sb.append("    st.hesPct = st.inR>0.2 ? (100*st.hes/st.inR) : 0;\n");
        sb.append("    st.stragPct = st.surv>0.2 ? (100*st.strag/st.surv) : 0;\n");
        sb.append("    st.hullLost = st.hull0>0 ? Math.max(0,(st.hull0-(st.aliveEnd?st.hullEnd:0))*0.1) : 0;\n");
        sb.append("    if(st.def.side===0 && st.inR>=15 && st.gunPct<25 && st.hesPct>=38) anoms.push(`[HESITANT_GUNNERY] ${st.def.name} (${st.def.hull}): ${st.gunPct.toFixed(1)}% gunUp over ${st.inR.toFixed(0)}s (unexplHes=${st.hesPct.toFixed(0)}%, LOF=${st.lofPct.toFixed(0)}%, brkGap=${st.brkPct.toFixed(0)}%).`);\n");
        sb.append("    if(st.def.side===0 && st.iso>=8) anoms.push(`[ISOLATED_STRAGGLER] ${st.def.name}: ${st.iso.toFixed(1)}s straggling under fire.`);\n");
        sb.append("  }\n");
        sb.append("  for(const ds of dStats){ if(!ds||!ds.def) continue;\n");
        sb.append("    ds.spreads.sort((a,c)=>a-c);\n");
        sb.append("    ds.p50 = ds.spreads.length ? ds.spreads[Math.floor(ds.spreads.length*0.5)] : 0.5;\n");
        sb.append("    ds.p90 = ds.spreads.length ? ds.spreads[Math.floor(ds.spreads.length*0.9)] : 0.5;\n");
        sb.append("    ds.cohPct = ds.cohTot>0.5 ? (100*ds.cohOk/ds.cohTot) : 100;\n");
        sb.append("    ds.fpm = ds.act>5 ? (ds.flips*60/ds.act) : 0;\n");
        sb.append("    ds.contactErr = ds.contactErrs.length ? ds.contactErrs.reduce((a,c)=>a+c,0)/ds.contactErrs.length : null;\n");
        sb.append("    ds.closeSpd = ds.closeSpds.length ? ds.closeSpds.reduce((a,c)=>a+c,0)/ds.closeSpds.length : 0;\n");
        sb.append("    if(ds.def.side===0 && (ds.rapid>=3 || ds.fpm>8.5)) anoms.push(`[INTENT_THRASH] ${ds.def.name}: ${ds.rapid} rapid flips (<3s), ${ds.fpm.toFixed(1)}/min.`);\n");
        sb.append("  }\n");
        sb.append("  return {sStats, dStats, anoms, lanchester: lCnt?lSum/lCnt:1.0, ezSup, eEzSup, vsCnt:vsSeen.size, eVsCnt:eVsSeen.size, c2Max, pFirSeries, eFirSeries};\n");
        sb.append("}\n\n");

        sb.append("function rebuildSelector(){\n");
        sb.append("  const sel=document.getElementById('battleSel'); sel.innerHTML='';\n");
        sb.append("  BATTLES.forEach((b,i)=>{const o=document.createElement('option');o.value=i;o.textContent=`${b.label} (v${b.meta.v||1} ${b.meta.outcome||'SIM'}, ${(b.meta.duration||0).toFixed(0)}s)`;sel.appendChild(o);});\n");
        sb.append("}\n");
        sb.append("function selectBattle(i){ curB=parseInt(i); curF=0; const b=BATTLES[curB]; if(!b)return; document.getElementById('scrubber').max=Math.max(0,b.frames.length-1); resetCamera(); renderTab(); renderCanvas(); }\n");
        sb.append("function resetCamera(){ const b=BATTLES[curB]; const cv=document.getElementById('map'); if(!b||!cv)return; cam.x=0; cam.y=0; cam.zoom=Math.min(cv.width,cv.height)/Math.max(9000,(b.meta.mapW||18000)*0.75); renderCanvas(); }\n");
        sb.append("function toggleLayer(k,btn){ layers[k]=!layers[k]; btn.classList.toggle('active',layers[k]); renderCanvas(); }\n");
        sb.append("function togglePlay(){ playing=!playing; document.getElementById('playBtn').textContent=playing?'Pause':'Play'; }\n");
        sb.append("function stepFrame(d){ const b=BATTLES[curB]; if(!b)return; curF=Math.max(0,Math.min(b.frames.length-1,curF+d)); renderCanvas(); if(activeTab==='events')renderTab(); }\n");
        sb.append("function scrubTo(v){ curF=parseInt(v); renderCanvas(); if(activeTab==='events')renderTab(); }\n");
        sb.append("function jumpToTime(tSec){ const b=BATTLES[curB]; if(!b||!b.frames.length)return; let best=0,bd=1e9; b.frames.forEach((fr,idx)=>{const d=Math.abs(fr.t-tSec); if(d<bd){bd=d;best=idx;}}); curF=best; renderCanvas(); }\n");
        sb.append("function setTab(t,el){ activeTab=t; document.querySelectorAll('.tab').forEach(x=>x.classList.remove('active')); el.classList.add('active'); renderTab(); }\n\n");

        sb.append("function w2s(wx,wy,cv){ return [cv.width*0.5 + (wx-cam.x)*cam.zoom, cv.height*0.5 - (wy-cam.y)*cam.zoom]; }\n");
        sb.append("function s2w(sx,sy,cv){ return [cam.x + (sx-cv.width*0.5)/cam.zoom, cam.y - (sy-cv.height*0.5)/cam.zoom]; }\n");
        sb.append("function hullCCW(pts){if(pts.length<=3)return pts;const s=[...pts].sort((a,b)=>a[0]-b[0]||a[1]-b[1]);const cr=(o,a,b)=>(a[0]-o[0])*(b[1]-o[1])-(a[1]-o[1])*(b[0]-o[0]);const lo=[],up=[];for(const p of s){while(lo.length>=2&&cr(lo[lo.length-2],lo[lo.length-1],p)<=0)lo.pop();lo.push(p);}for(let i=s.length-1;i>=0;i--){const p=s[i];while(up.length>=2&&cr(up[up.length-2],up[up.length-1],p)<=0)up.pop();up.push(p);}lo.pop();up.pop();return lo.concat(up);}\n");
        sb.append("function chaikin(poly){if(poly.length<3)return poly;const out=[];for(let i=0;i<poly.length;i++){const a=poly[i],b=poly[(i+1)%poly.length];out.push([0.75*a[0]+0.25*b[0],0.75*a[1]+0.25*b[1]],[0.25*a[0]+0.75*b[0],0.25*a[1]+0.75*b[1]]);}return out;}\n\n");

        sb.append("function renderSparkline(b){\n");
        sb.append("  const sc=document.getElementById('sparkCanvas'); if(!sc||!b||!b.frames.length)return;\n");
        sb.append("  if(sc.width!==sc.clientWidth||sc.height!==sc.clientHeight){sc.width=sc.clientWidth;sc.height=sc.clientHeight;}\n");
        sb.append("  const ctx=sc.getContext('2d'), w=sc.width, h=sc.height, nF=b.frames.length;\n");
        sb.append("  ctx.clearRect(0,0,w,h);\n");
        sb.append("  const pS=b.stats.pFirSeries, eS=b.stats.eFirSeries;\n");
        sb.append("  let mx=10; for(let i=0;i<nF;i++){ if(pS[i]>mx)mx=pS[i]; if(eS[i]>mx)mx=eS[i]; }\n");
        sb.append("  const drawLine=(arr,col)=>{ ctx.strokeStyle=col; ctx.lineWidth=1.4; ctx.beginPath(); for(let i=0;i<nF;i++){ const x=(i/Math.max(1,nF-1))*w, y=h-3-(arr[i]/mx)*(h-8); i?ctx.lineTo(x,y):ctx.moveTo(x,y); } ctx.stroke(); };\n");
        sb.append("  drawLine(pS,'#4ce88b'); drawLine(eS,'#ff5e6c');\n");
        sb.append("  const dur=Math.max(1,b.meta.duration||b.frames[nF-1].t);\n");
        sb.append("  ctx.fillStyle='#ffd166'; for(const ev of (b.events||[])){ const ex=(ev.t/dur)*w; ctx.fillRect(ex,0,1.5,5); }\n");
        sb.append("  const cx=(curF/Math.max(1,nF-1))*w;\n");
        sb.append("  ctx.strokeStyle='#ffffff'; ctx.lineWidth=1.5; ctx.beginPath(); ctx.moveTo(cx,0); ctx.lineTo(cx,h); ctx.stroke();\n");
        sb.append("}\n\n");

        sb.append("function renderCanvas(){\n");
        sb.append("  const cv=document.getElementById('map'); if(!cv)return; const ctx=cv.getContext('2d');\n");
        sb.append("  if(cv.width!==cv.clientWidth||cv.height!==cv.clientHeight){cv.width=cv.clientWidth;cv.height=cv.clientHeight;}\n");
        sb.append("  ctx.clearRect(0,0,cv.width,cv.height);\n");
        sb.append("  const b=BATTLES[curB]; if(!b||!b.frames.length)return;\n");
        sb.append("  const fr=b.frames[curF];\n");
        sb.append("  document.getElementById('scrubber').value=curF;\n");
        sb.append("  document.getElementById('timeLbl').textContent=`${fr.t.toFixed(1)}s / ${(b.meta.duration||fr.t).toFixed(1)}s`;\n");
        sb.append("  const pPh=(b.meta.phases||[])[fr.pPh]||'APPROACH', ePh=(b.meta.phases||[])[fr.ePh]||'APPROACH';\n");
        sb.append("  const cpInfo=fr.cp!==undefined&&fr.cp>=0?` | CP: ${fr.cp}`:'';\n");
        sb.append("  const resInfo=(fr.pRes&&fr.eRes)?` | Reserves P:${fr.pRes[0]} E:${fr.eRes[0]}`:'';\n");
        sb.append("  document.getElementById('hudBadge').innerHTML=`<b>${b.label}</b> (v${b.meta.v||1}) | ${b.meta.outcome||''}${cpInfo}${resInfo}<br>Player OTC: <span style='color:#5ce6a0'>${pPh}</span> (${b.meta.pAuth||''} / ${b.meta.pConduct||''})<br>Enemy (${b.meta.eFaction||''}): <span style='color:#ff8585'>${ePh}</span> (${b.meta.eAuth||'Direction'} / ${b.meta.eConduct||'Custom'}) | C2: ${((fr.c2Us||0)/1000).toFixed(2)}ms`;\n");
        sb.append("  renderSparkline(b);\n");
        sb.append("  // Grid\n");
        sb.append("  ctx.strokeStyle='#0e1928'; ctx.lineWidth=1;\n");
        sb.append("  const mw=(b.meta.mapW||18000)*0.5, mh=(b.meta.mapH||18000)*0.5;\n");
        sb.append("  for(let g=-Math.ceil(mw/2000)*2000;g<=mw;g+=2000){const [x1,y1]=w2s(g,-mh,cv),[x2,y2]=w2s(g,mh,cv);ctx.beginPath();ctx.moveTo(x1,y1);ctx.lineTo(x2,y2);ctx.stroke();}\n");
        sb.append("  for(let g=-Math.ceil(mh/2000)*2000;g<=mh;g+=2000){const [x1,y1]=w2s(-mw,g,cv),[x2,y2]=w2s(mw,g,cv);ctx.beginPath();ctx.moveTo(x1,y1);ctx.lineTo(x2,y2);ctx.stroke();}\n");
        sb.append("  const [bx1,by1]=w2s(-mw,mh,cv),[bx2,by2]=w2s(mw,-mh,cv); ctx.strokeStyle='#1f3856'; ctx.strokeRect(bx1,by1,bx2-bx1,by2-by1);\n");
        sb.append("  // Objectives\n");
        sb.append("  (b.objs||[]).forEach((o,oi)=>{if(!o)return; const [ox,oy]=w2s(o.x,o.y,cv); const own=(fr.objs||[])[oi];\n");
        sb.append("    ctx.strokeStyle=own===0?'#5ce6a0':(own===1?'#ff6b6b':'#93a8bd'); ctx.lineWidth=1.5;\n");
        sb.append("    ctx.beginPath(); ctx.arc(ox,oy,Math.max(8,450*cam.zoom),0,Math.PI*2); ctx.stroke();\n");
        sb.append("    ctx.fillStyle='#aac4dc'; ctx.font='10px Consolas'; ctx.fillText(o.objType,ox+10,oy+4);\n");
        sb.append("  });\n");
        sb.append("  // Side-0 Engagement Zones (1..K)\n");
        sb.append("  if(layers.zones){\n");
        sb.append("    for(const z of (fr.zones||[])){\n");
        sb.append("      const [zx,zy]=w2s(z[2],z[3],cv), zr=Math.max(18,z[4]*cam.zoom);\n");
        sb.append("      const fn=(z[5]+z[6])*0.1, hn=(z[7]+z[8])*0.1, rat=hn>0.5?fn/hn:2.0;\n");
        sb.append("      const col=rat>=1.25?'#49e695':(rat<=0.80?'#ff5e6c':'#ffd166');\n");
        sb.append("      ctx.save(); ctx.strokeStyle=col; ctx.lineWidth=1.8; ctx.setLineDash([8,5]);\n");
        sb.append("      ctx.beginPath(); ctx.arc(zx,zy,zr,0,Math.PI*2); ctx.stroke(); ctx.setLineDash([]);\n");
        sb.append("      const title=(b.meta.zoneTitles||[])[z[1]]||'ZONE';\n");
        sb.append("      ctx.fillStyle=col; ctx.font='bold 11px Consolas';\n");
        sb.append("      ctx.fillText(`P0 #${z[0]} ${title} [Now ${(z[5]*0.1).toFixed(0)}:${(z[7]*0.1).toFixed(0)} | +15s ${(z[6]*0.1).toFixed(0)}:${(z[8]*0.1).toFixed(0)}]`, zx-zr*0.65, zy-zr-6);\n");
        sb.append("      ctx.restore();\n");
        sb.append("    }\n");
        sb.append("  }\n");
        sb.append("  // Side-1 Enemy Engagement Zones\n");
        sb.append("  if(layers.eZones){\n");
        sb.append("    for(const z of (fr.eZones||[])){\n");
        sb.append("      const [zx,zy]=w2s(z[2],z[3],cv), zr=Math.max(18,z[4]*cam.zoom);\n");
        sb.append("      ctx.save(); ctx.strokeStyle='rgba(255,105,135,0.68)'; ctx.lineWidth=1.4; ctx.setLineDash([3,5]);\n");
        sb.append("      ctx.beginPath(); ctx.arc(zx,zy,zr,0,Math.PI*2); ctx.stroke(); ctx.setLineDash([]);\n");
        sb.append("      const title=(b.meta.zoneTitles||[])[z[1]]||'ZONE';\n");
        sb.append("      ctx.fillStyle='#ff8fa3'; ctx.font='10px Consolas';\n");
        sb.append("      ctx.fillText(`P1 #${z[0]} ${title} [${(z[5]*0.1).toFixed(0)}:${(z[7]*0.1).toFixed(0)}]`, zx-zr*0.55, zy+zr+12);\n");
        sb.append("      ctx.restore();\n");
        sb.append("    }\n");
        sb.append("  }\n");
        sb.append("  const shipMap=new Map(); for(const s of (fr.ships||[])) shipMap.set(s[0],s);\n");
        sb.append("  const divMap=new Map(); for(const d of (fr.divs||[])) divMap.set(d[0],d);\n");
        sb.append("  // Bilateral StrikePlans & Active Voidstrikes\n");
        sb.append("  if(layers.voidstrikes){\n");
        sb.append("    for(const st of (fr.strikes||[])){\n");
        sb.append("      const [ax,ay]=w2s(st[5],st[6],cv); const col=st[0]===0?'#5ce6a0':'#ff758f';\n");
        sb.append("      ctx.save(); ctx.strokeStyle=col; ctx.lineWidth=1.6; ctx.strokeRect(ax-7,ay-7,14,14);\n");
        sb.append("      ctx.fillStyle=col; ctx.font='10px Consolas'; ctx.fillText(`${st[0]===0?'P0':'P1'} STRIKE (${st[3]?'COMMIT':'STAGE'} ${st[4]}div)`,ax+10,ay+4); ctx.restore();\n");
        sb.append("    }\n");
        sb.append("    for(const vs of (fr.voidstrikes||[])){\n");
        sb.append("      const [vx,vy]=w2s(vs[2],vs[3],cv); const col=vs[0]===0?'#7ee8ff':'#ffb3c1';\n");
        sb.append("      ctx.save(); ctx.strokeStyle=col; ctx.lineWidth=1.8; ctx.setLineDash([5,3]);\n");
        sb.append("      ctx.beginPath(); ctx.arc(vx,vy,Math.max(10,360*cam.zoom),0,Math.PI*2); ctx.stroke();\n");
        sb.append("      if(vs[10]>=0 && shipMap.has(vs[10])){ const ts=shipMap.get(vs[10]); const [tx,ty]=w2s(ts[1],ts[2],cv); ctx.beginPath(); ctx.moveTo(vx,vy); ctx.lineTo(tx,ty); ctx.stroke(); }\n");
        sb.append("      else if(vs[9]>=0 && divMap.has(vs[9])){ const td=divMap.get(vs[9]); const [tx,ty]=w2s(td[5],td[6],cv); ctx.beginPath(); ctx.moveTo(vx,vy); ctx.lineTo(tx,ty); ctx.stroke(); }\n");
        sb.append("      ctx.setLineDash([]); ctx.fillStyle=col; ctx.font='bold 10px Consolas';\n");
        sb.append("      ctx.fillText(`VS#${vs[1]} S${vs[4]} [${vs[5]}f/${vs[7]}b]`,vx+10,vy-6); ctx.restore();\n");
        sb.append("    }\n");
        sb.append("  }\n");
        sb.append("  // Divisions\n");
        sb.append("  if(layers.divs){\n");
        sb.append("    for(const d of (fr.divs||[])){\n");
        sb.append("      const def=b.divs[d[0]]; if(!def||d[1]<=0)continue;\n");
        sb.append("      const members=(fr.ships||[]).filter(s=>s[11]===d[0] && (s[12]&1)!==0 && s[6]>0);\n");
        sb.append("      const pts=[]; members.forEach(m=>{const [mx,my]=w2s(m[1],m[2],cv), r=Math.max(12,320*cam.zoom); for(let k=0;k<10;k++){const a=2*Math.PI*k/10; pts.push([mx+Math.cos(a)*r,my+Math.sin(a)*r]);}});\n");
        sb.append("      if(pts.length>=3){\n");
        sb.append("        const poly=chaikin(chaikin(hullCCW(pts)));\n");
        sb.append("        ctx.save(); ctx.beginPath(); poly.forEach((p,i)=>i?ctx.lineTo(p[0],p[1]):ctx.moveTo(p[0],p[1])); ctx.closePath();\n");
        sb.append("        ctx.fillStyle=def.side===0?'rgba(56,228,130,0.09)':'rgba(245,70,80,0.09)'; ctx.fill();\n");
        sb.append("        ctx.strokeStyle=def.side===0?'rgba(95,250,165,0.42)':'rgba(255,115,120,0.42)'; ctx.lineWidth=1.3; ctx.stroke(); ctx.restore();\n");
        sb.append("      }\n");
        sb.append("      const [cx,cy]=w2s(d[5],d[6],cv), [sx,sy]=w2s(d[7],d[8],cv);\n");
        sb.append("      ctx.save(); ctx.setLineDash([4,4]); ctx.strokeStyle=def.side===0?'#5ce6a0':'#ff7b7b'; ctx.beginPath(); ctx.moveTo(cx,cy);\n");
        sb.append("      if(d[9]!==null&&d[10]!==null){const [wx,wy]=w2s(d[9],d[10],cv); ctx.lineTo(wx,wy);}\n");
        sb.append("      ctx.lineTo(sx,sy); ctx.stroke(); ctx.restore();\n");
        sb.append("      const iname=(b.meta.intents||[])[d[2]]||'';\n");
        sb.append("      const dFlg=d[17]||0; const badge=((dFlg&2)?'★':'')+((dFlg&1)?'[CMD]':'');\n");
        sb.append("      ctx.fillStyle=def.side===0?'#9ef7c6':'#ffaaaa'; ctx.font='10.5px Consolas'; ctx.fillText(`${badge}${def.name} [${iname}]`, cx-32, cy-8);\n");
        sb.append("    }\n");
        sb.append("  }\n");
        sb.append("  // Ships\n");
        sb.append("  for(const s of (fr.ships||[])){\n");
        sb.append("    const flg=s[12]; if((flg&1)===0||s[6]<=0) continue;\n");
        sb.append("    const def=b.ships[s[0]]; if(!def) continue;\n");
        sb.append("    const [x,y]=w2s(s[1],s[2],cv);\n");
        sb.append("    if(layers.vision && def.side===0){ ctx.strokeStyle='rgba(90,190,255,0.16)'; ctx.beginPath(); ctx.arc(x,y,3000*cam.zoom,0,Math.PI*2); ctx.stroke(); }\n");
        sb.append("    if(layers.ranges){\n");
        sb.append("      ctx.strokeStyle=def.side===0?'rgba(92,230,160,0.22)':'rgba(255,95,105,0.22)'; ctx.beginPath(); ctx.arc(x,y,(def.range||900)*cam.zoom,0,Math.PI*2); ctx.stroke();\n");
        sb.append("      if(def.bearingRange && def.bearingRange<def.range*0.95){ ctx.save(); ctx.setLineDash([3,3]); ctx.beginPath(); ctx.arc(x,y,def.bearingRange*cam.zoom,0,Math.PI*2); ctx.stroke(); ctx.restore(); }\n");
        sb.append("    }\n");
        sb.append("    if((flg&2)!==0 && s[10]>=0 && shipMap.has(s[10])){ const t=shipMap.get(s[10]); const [tx,ty]=w2s(t[1],t[2],cv); ctx.strokeStyle=def.side===0?'rgba(120,255,180,0.32)':'rgba(255,110,110,0.32)'; ctx.beginPath(); ctx.moveTo(x,y); ctx.lineTo(tx,ty); ctx.stroke(); }\n");
        sb.append("    const sz=def.size==='CAPITAL_SHIP'?11:(def.size==='CRUISER'?8.5:(def.size==='DESTROYER'?6.8:5.2));\n");
        sb.append("    ctx.save(); ctx.translate(x,y); ctx.rotate(-s[5]*Math.PI/180);\n");
        sb.append("    ctx.fillStyle=def.side===1?((flg&64)?'#f24b55':'#7a2e35'):((flg&256)?'#ffad33':'#2ee675');\n");
        sb.append("    ctx.beginPath(); ctx.moveTo(sz,0); ctx.lineTo(-sz*0.7,-sz*0.6); ctx.lineTo(-sz*0.7,sz*0.6); ctx.closePath(); ctx.fill();\n");
        sb.append("    if((flg&4)!==0){ ctx.strokeStyle='#ffea00'; ctx.lineWidth=2; ctx.stroke(); }\n");
        sb.append("    ctx.restore();\n");
        sb.append("    // Hull & flux mini bars\n");
        sb.append("    ctx.fillStyle='#1b2b3d'; ctx.fillRect(x-8,y+sz+2,16,2.5); ctx.fillStyle='#4ce88b'; ctx.fillRect(x-8,y+sz+2,16*(s[6]/1000),2.5);\n");
        sb.append("    ctx.fillStyle='#1b2b3d'; ctx.fillRect(x-8,y+sz+5,16,2.5); ctx.fillStyle='#5cc8ff'; ctx.fillRect(x-8,y+sz+5,16*(s[8]/1000),2.5);\n");
        sb.append("  }\n");
        sb.append("}\n\n");

        sb.append("function renderTab(){\n");
        sb.append("  const box=document.getElementById('tabContent'); const b=BATTLES[curB]; if(!b){box.innerHTML='No battle loaded.';return;}\n");
        sb.append("  const st=b.stats;\n");
        sb.append("  if(activeTab==='fleet'){\n");
        sb.append("    const dp=b.meta.dp||[0,0,0,0,0,0];\n");
        sb.append("    box.innerHTML=`<div class='kpiGrid'>\n");
        sb.append("      <div class='kpi'><div class='lbl'>Outcome & Duration</div><div class='val'>${b.meta.outcome||'SIM'} (${(b.meta.duration||0).toFixed(0)}s)</div></div>\n");
        sb.append("      <div class='kpi'><div class='lbl'>Lanchester Firing Focus</div><div class='val'>${st.lanchester.toFixed(2)}x</div></div>\n");
        sb.append("      <div class='kpi'><div class='lbl'>Player DP (Surv / Lost)</div><div class='val'>${dp[0].toFixed(0)} / ${dp[1].toFixed(0)} DP</div></div>\n");
        sb.append("      <div class='kpi'><div class='lbl'>Enemy DP (Surv / Lost)</div><div class='val'>${dp[3].toFixed(0)} / ${dp[4].toFixed(0)} DP</div></div>\n");
        sb.append("      <div class='kpi'><div class='lbl'>Voidstrikes (P0 / P1)</div><div class='val'>${st.vsCnt} / ${st.eVsCnt}</div></div>\n");
        sb.append("      <div class='kpi'><div class='lbl'>Anomalies Flagged</div><div class='val' style='color:${st.anoms.length?\"#ff6b7a\":\"#5ce6a0\"}'>${st.anoms.length}</div></div>\n");
        sb.append("    </div>\n");
        sb.append("    <b>Anomaly Audit</b><div style='margin-top:6px'>${st.anoms.length?st.anoms.map(a=>`<div class='anom'>${a}</div>`).join(''):'<div style=\"color:#5ce6a0\">0 anomalies — gunnery, cohesion & intent stability clean.</div>'}</div>`;\n");
        sb.append("  } else if(activeTab==='divs'){\n");
        sb.append("    let rows=st.dStats.filter(d=>d&&d.def&&d.act>0.5).map(d=>`<tr><td>${d.def.side===0?'PLYR':'ENMY'}</td><td>${d.def.name}</td><td>${d.cohPct.toFixed(0)}%</td><td>${d.p50.toFixed(2)}/${d.p90.toFixed(2)}</td><td>${d.contactErr!==null?(d.contactErr>=0?'+':'')+d.contactErr.toFixed(0)+'u':'-'}</td><td>${d.fpm.toFixed(1)}(${d.rapid})</td></tr>`).join('');\n");
        sb.append("    box.innerHTML=`<table><thead><tr><th>Side</th><th>Division</th><th>Coh%</th><th>Sprd50/90</th><th>ContactErr</th><th>Flips/m</th></tr></thead><tbody>${rows}</tbody></table>`;\n");
        sb.append("  } else if(activeTab==='ships'){\n");
        sb.append("    let rows=st.sStats.filter(s=>s&&s.def&&s.surv>0.5).map(s=>`<tr><td>${s.def.side===0?'P':'E'}</td><td>${s.def.name}<br><span style='color:#7d98b3'>${s.def.hull}</span></td><td>${(s.gunPct||0).toFixed(0)}%</td><td>${(s.lofPct||0).toFixed(0)}%/${(s.brkPct||0).toFixed(0)}%/${(s.hesPct||0).toFixed(0)}%</td><td>${s.peakFlx.toFixed(0)}% (${s.ovl}/${s.vnt})</td><td>${(s.stragPct||0).toFixed(0)}%</td><td>${(s.hullLost||0).toFixed(0)}%</td></tr>`).join('');\n");
        sb.append("    box.innerHTML=`<table><thead><tr><th>S</th><th>Ship</th><th>GunUp</th><th>LOF/Brk/Hes</th><th>PkFlx(O/V)</th><th>Strag</th><th>HullLost</th></tr></thead><tbody>${rows}</tbody></table>`;\n");
        sb.append("  } else {\n");
        sb.append("    const tNow=(b.frames[curF]||{t:0}).t;\n");
        sb.append("    const evs=b.events.filter(e=>e.t<=tNow+0.05).slice(-70).reverse();\n");
        sb.append("    box.innerHTML=evs.length?evs.map(e=>`<div class='evline' onclick='jumpToTime(${e.t})'><span style='color:#5ce6a0'>[${e.t.toFixed(1)}s]</span> ${e.msg}</div>`).join(''):'No C2 signals up to current timestamp.';\n");
        sb.append("  }\n");
        sb.append("}\n\n");

        sb.append("async function handleFiles(fileList){\n");
        sb.append("  if(!fileList||!fileList.length)return;\n");
        sb.append("  const arr=[...fileList].sort((a,b)=>a.name.localeCompare(b.name,undefined,{numeric:true}));\n");
        sb.append("  const groups=new Map();\n");
        sb.append("  for(const f of arr){\n");
        sb.append("    if(f.name.startsWith('manifest')) continue;\n");
        sb.append("    const m=f.name.match(/^(battle_\\d+)_p\\d+/);\n");
        sb.append("    const key=m?m[1]:f.name;\n");
        sb.append("    if(!groups.has(key)) groups.set(key,[]);\n");
        sb.append("    groups.get(key).push(await f.text());\n");
        sb.append("  }\n");
        sb.append("  for(const [k,texts] of groups.entries()){\n");
        sb.append("    const b=parseNdjsonBattle(k, texts.join('\\n'));\n");
        sb.append("    if(b.frames.length) BATTLES.push(b);\n");
        sb.append("  }\n");
        sb.append("  rebuildSelector();\n");
        sb.append("  if(BATTLES.length) selectBattle(BATTLES.length-1);\n");
        sb.append("}\n\n");

        sb.append("window.addEventListener('dragover',e=>e.preventDefault());\n");
        sb.append("window.addEventListener('drop',e=>{e.preventDefault(); if(e.dataTransfer&&e.dataTransfer.files) handleFiles(e.dataTransfer.files);});\n");
        sb.append("const spEl=document.getElementById('sparkWrap');\n");
        sb.append("spEl.addEventListener('click',e=>{const b=BATTLES[curB]; if(!b||!b.frames.length)return; const r=spEl.getBoundingClientRect(); const f=Math.round(((e.clientX-r.left)/Math.max(1,r.width))*(b.frames.length-1)); scrubTo(Math.max(0,Math.min(b.frames.length-1,f)));});\n");
        sb.append("const cvEl=document.getElementById('map');\n");
        sb.append("cvEl.addEventListener('mousedown',e=>{cam.dragging=true;cam.lx=e.clientX;cam.ly=e.clientY;});\n");
        sb.append("window.addEventListener('mouseup',()=>cam.dragging=false);\n");
        sb.append("window.addEventListener('mousemove',e=>{\n");
        sb.append("  if(cam.dragging){ cam.x-=(e.clientX-cam.lx)/cam.zoom; cam.y+=(e.clientY-cam.ly)/cam.zoom; cam.lx=e.clientX; cam.ly=e.clientY; renderCanvas(); return; }\n");
        sb.append("  const b=BATTLES[curB]; if(!b||!b.frames.length)return; const fr=b.frames[curF];\n");
        sb.append("  const rect=cvEl.getBoundingClientRect(); const [wx,wy]=s2w(e.clientX-rect.left,e.clientY-rect.top,cvEl);\n");
        sb.append("  let best=null, bestD=260/cam.zoom;\n");
        sb.append("  for(const s of (fr.ships||[])){ if((s[12]&1)===0||s[6]<=0)continue; const d=Math.hypot(s[1]-wx,s[2]-wy); if(d<bestD && d<400){bestD=d;best=s;} }\n");
        sb.append("  const insp=document.getElementById('inspector');\n");
        sb.append("  if(best){ const def=b.ships[best[0]], dv=b.divs[best[11]], flg=best[12]||0; const msl=best[13]!==undefined?` | Msl: ${(best[13]/10).toFixed(0)}%`:''; const gunTag=((flg&32768)?' [LOF-BLOCKED]':'')+((flg&65536)?' [OUT-OF-ARC]':''); insp.style.display='block'; insp.innerHTML=`<b>${def.name}</b> (${def.hull}, ${def.dp} DP, ${def.pers||'steady'})${gunTag}<br>Div: ${dv?dv.name:'Unassigned'} | Hull: ${(best[6]/10).toFixed(0)}% | Armor: ${(best[7]/10).toFixed(0)}%${msl}<br>Flux: ${(best[8]/10).toFixed(0)}% (Hard ${(best[9]/10).toFixed(0)}%) | Range: ${def.bearingRange||def.range||900}/${def.range||900}u | Spd: ${Math.hypot(best[3],best[4]).toFixed(0)} su/s`; } else { insp.style.display='none'; }\n");
        sb.append("});\n");
        sb.append("cvEl.addEventListener('wheel',e=>{e.preventDefault(); cam.zoom*=e.deltaY<0?1.18:0.85; cam.zoom=Math.max(0.01,Math.min(0.6,cam.zoom)); renderCanvas();},{passive:false});\n");
        sb.append("window.addEventListener('resize',()=>renderCanvas());\n");
        sb.append("setInterval(()=>{if(playing&&curB>=0){const b=BATTLES[curB]; if(b&&b.frames.length){curF=(curF+1)%b.frames.length; renderCanvas(); if(activeTab==='events')renderTab();}}}, Math.max(40, 250/playSpeed));\n");
        sb.append("for(const item of EMBEDDED_RAW){ const b=parseNdjsonBattle(item.label,item.ndjson); if(b.frames.length) BATTLES.push(b); }\n");
        sb.append("rebuildSelector(); if(BATTLES.length) selectBattle(BATTLES.length-1);\n");
        sb.append("</script></body></html>\n");

        if (outFile.getParentFile() != null) {
            outFile.getParentFile().mkdirs();
        }
        try (Writer w = new OutputStreamWriter(new FileOutputStream(outFile), StandardCharsets.UTF_8)) {
            w.write(sb.toString());
        }
    }

    // =========================================================================
    // 8. CLI RUNNER (bash analyze_replays.sh)
    // =========================================================================

    /**
     * Replay folders searched when no path is given. Install locations are machine-specific, so they are read from
     * gitignored files under lib/, never written into the source:
     * lib/replay_search_paths.txt (one replay folder per line, '#' comments), then the
     * saves/common/division_ai_replays folder next to each starsector-core in lib/starsector_core_path.txt and
     * lib/starsector_rc8_core_path.txt.
     */
    static List<String> resolveDefaultReplaySearchPaths() {
        List<String> out = new ArrayList<String>();
        for (String line : readLocalConfigLines(new File("lib/replay_search_paths.txt"))) {
            out.add(line);
        }
        String[] coreFiles = new String[]{"lib/starsector_core_path.txt", "lib/starsector_rc8_core_path.txt"};
        for (int i = 0; i < coreFiles.length; i++) {
            for (String core : readLocalConfigLines(new File(coreFiles[i]))) {
                File installRoot = new File(core).getParentFile();
                if (installRoot != null) {
                    out.add(new File(installRoot, "saves/common/division_ai_replays").getPath());
                }
            }
        }
        return out;
    }

    private static List<String> readLocalConfigLines(File f) {
        List<String> lines = new ArrayList<String>();
        if (!f.isFile()) return lines;
        try (Reader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[1024];
            int n;
            while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
            String[] raw = sb.toString().split("\r?\n");
            for (int i = 0; i < raw.length; i++) {
                String t = raw[i].trim();
                if (!t.isEmpty() && !t.startsWith("#")) lines.add(t);
            }
        } catch (Exception ignored) {
            // Unreadable local config: fall back to the paths given on the command line
        }
        return lines;
    }

    public static void main(String[] args) throws Exception {
        List<File> searchPaths = new ArrayList<File>();
        File outDir = new File("build/replays");

        for (int i = 0; i < args.length; i++) {
            if ("--out".equals(args[i]) && i + 1 < args.length) {
                outDir = new File(args[++i]);
            } else {
                searchPaths.add(new File(args[i]));
            }
        }

        if (searchPaths.isEmpty()) {
            List<String> defaults = resolveDefaultReplaySearchPaths();
            for (int i = 0; i < defaults.size(); i++) {
                File d = new File(defaults.get(i));
                if (d.exists() && !searchPaths.contains(d)) {
                    searchPaths.add(d);
                }
            }
        }

        List<RecordedBattle> allBattles = new ArrayList<RecordedBattle>();
        List<String> rawPayloads = new ArrayList<String>();
        List<String> rawLabels = new ArrayList<String>();

        for (int i = 0; i < searchPaths.size(); i++) {
            File p = searchPaths.get(i);
            List<RecordedBattle> loaded = loadAllBattlesFromPath(p);
            allBattles.addAll(loaded);
            // Also collect raw NDJSON for embedding the latest up to 5 battles in the standalone HTML viewer
            collectRawPayloadsFromPath(p, rawPayloads, rawLabels);
        }

        outDir.mkdirs();
        StringBuilder fullReport = new StringBuilder();
        if (allBattles.isEmpty()) {
            String msg = "[BattleReplayAnalyzer] No recorded battle replays found yet in saves/common/division_ai_replays/.\n"
                    + "Enable 'Record Battle Flight-Recorder Replays' in Mod Settings -> Debug Logging, fight a battle, and re-run ./analyze_replays.sh.\n";
            System.out.print(msg);
            fullReport.append(msg);
        } else {
            System.out.println(String.format(Locale.ROOT, "[BattleReplayAnalyzer] Loaded %d recorded battle(s).", allBattles.size()));
            CohortAccumulator cohort = new CohortAccumulator("Recorded Battles Cohort");
            for (int i = 0; i < allBattles.size(); i++) {
                BattleStatisticalReport rep = analyze(allBattles.get(i));
                cohort.addBattleReport(rep);
                String txt = rep.formatTextSummary();
                System.out.print(txt);
                fullReport.append(txt).append('\n');
            }
            if (allBattles.size() > 1) {
                String cohortTxt = cohort.formatCohortSummary();
                System.out.print(cohortTxt);
                fullReport.append(cohortTxt).append('\n');
            }
        }

        File reportFile = new File(outDir, "latest_analysis_report.txt");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(reportFile), StandardCharsets.UTF_8)) {
            w.write(fullReport.toString());
        }

        // Keep at most latest 5 battles embedded so HTML stays fast; any others can be dropped in via browser
        while (rawPayloads.size() > 5) {
            rawPayloads.remove(0);
            rawLabels.remove(0);
        }
        File htmlFile = new File(outDir, "flight_recorder_suite.html");
        exportInteractiveViewerHtml(rawPayloads, rawLabels, htmlFile);
        System.out.println("[BattleReplayAnalyzer] Wrote interactive 2D replay & statistical suite -> " + htmlFile.getAbsolutePath());
        System.out.println("[BattleReplayAnalyzer] Wrote text statistical report -> " + reportFile.getAbsolutePath());
    }

    private static List<File> resolveSiblingChunkFiles(File path) {
        List<File> out = new ArrayList<File>();
        if (path == null) return out;
        File parent = path.getParentFile();
        String nm = path.getName();
        if (parent != null && nm.startsWith("battle_") && nm.contains("_p")) {
            int us = nm.indexOf("_p");
            int dot = nm.indexOf('.', us);
            if (dot < 0) dot = nm.length();
            try {
                int slot = Integer.parseInt(nm.substring("battle_".length(), us));
                String prefix = String.format(Locale.ROOT, "battle_%02d_p", slot);
                String altPrefix = "battle_" + slot + "_p";
                File[] siblings = parent.listFiles();
                if (siblings != null) {
                    TreeMap<Integer, File> parts = new TreeMap<Integer, File>();
                    for (int i = 0; i < siblings.length; i++) {
                        File sf = siblings[i];
                        if (!sf.isFile()) continue;
                        String snm = sf.getName();
                        if (snm.startsWith(prefix) || snm.startsWith(altPrefix)) {
                            int sus = snm.indexOf("_p");
                            int sdot = snm.indexOf('.', sus);
                            if (sdot < 0) sdot = snm.length();
                            try {
                                int part = Integer.parseInt(snm.substring(sus + 2, sdot));
                                parts.put(Integer.valueOf(part), sf);
                            } catch (NumberFormatException ignored) {
                            }
                        }
                    }
                    if (!parts.isEmpty()) {
                        out.addAll(parts.values());
                        return out;
                    }
                }
            } catch (NumberFormatException ignored) {
            }
        }
        out.add(path);
        return out;
    }

    private static void collectRawPayloadsFromPath(File path, List<String> payloads, List<String> labels) throws Exception {
        if (path == null || !path.exists()) return;
        if (path.isFile()) {
            List<File> chunks = resolveSiblingChunkFiles(path);
            StringBuilder joined = new StringBuilder();
            for (int ci = 0; ci < chunks.size(); ci++) {
                joined.append(readUtf8File(chunks.get(ci))).append('\n');
            }
            payloads.add(joined.toString());
            labels.add(chunks.size() > 1
                    ? (path.getName() + String.format(Locale.ROOT, " (+%d chunks)", chunks.size() - 1))
                    : path.getName());
            return;
        }
        File[] files = path.listFiles();
        if (files == null) return;
        Map<Integer, TreeMap<Integer, File>> slotChunks = new TreeMap<Integer, TreeMap<Integer, File>>();
        for (int i = 0; i < files.length; i++) {
            File f = files[i];
            String nm = f.getName();
            if (nm.startsWith("battle_") && nm.contains("_p")) {
                int us = nm.indexOf("_p");
                int dot = nm.indexOf('.', us);
                if (dot < 0) dot = nm.length();
                try {
                    int slot = Integer.parseInt(nm.substring("battle_".length(), us));
                    int part = Integer.parseInt(nm.substring(us + 2, dot));
                    TreeMap<Integer, File> parts = slotChunks.get(Integer.valueOf(slot));
                    if (parts == null) {
                        parts = new TreeMap<Integer, File>();
                        slotChunks.put(Integer.valueOf(slot), parts);
                    }
                    parts.put(Integer.valueOf(part), f);
                } catch (NumberFormatException ignored) {
                }
            }
        }
        String installName = (path.getParentFile() != null && path.getParentFile().getParentFile() != null
                && path.getParentFile().getParentFile().getParentFile() != null)
                ? path.getParentFile().getParentFile().getParentFile().getName()
                : path.getName();
        for (Map.Entry<Integer, TreeMap<Integer, File>> e : slotChunks.entrySet()) {
            StringBuilder joined = new StringBuilder();
            for (File pf : e.getValue().values()) {
                joined.append(readUtf8File(pf)).append('\n');
            }
            payloads.add(joined.toString());
            labels.add(String.format(Locale.ROOT, "%s / battle_%02d", installName, e.getKey().intValue()));
        }
    }

    // =========================================================================
    // 9. ZERO-DEPENDENCY MINI JSON PARSER & STRING HELPERS
    // =========================================================================

    private static String readUtf8File(File f) throws Exception {
        StringBuilder sb = new StringBuilder((int) Math.min(1048576L, Math.max(1024L, f.length())));
        char[] buf = new char[16384];
        try (Reader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
            int n;
            while ((n = r.read(buf)) >= 0) {
                sb.append(buf, 0, n);
            }
        }
        return sb.toString();
    }

    private static String escapeJs(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length() + 32);
        for (int i = 0, n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\':
                    out.append("\\\\");
                    break;
                case '"':
                    out.append("\\\"");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    break;
                case '<':
                    out.append("\\u003c");
                    break;
                default:
                    out.append(c);
                    break;
            }
        }
        return out.toString();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object o) {
        return (o instanceof List) ? (List<Object>) o : Collections.emptyList();
    }

    private static void copyStringList(List<Object> src, List<String> dst) {
        dst.clear();
        for (int i = 0; i < src.size(); i++) {
            dst.add(asString(src.get(i), ""));
        }
    }

    private static String asString(Object o, String def) {
        return o != null ? o.toString() : def;
    }

    private static int asInt(Object o, int def) {
        if (o instanceof Number) return ((Number) o).intValue();
        if (o instanceof String) {
            try {
                return Integer.parseInt((String) o);
            } catch (NumberFormatException ignored) {
            }
        }
        return def;
    }

    private static long asLong(Object o, long def) {
        if (o instanceof Number) return ((Number) o).longValue();
        if (o instanceof String) {
            try {
                return Long.parseLong((String) o);
            } catch (NumberFormatException ignored) {
            }
        }
        return def;
    }

    private static float asFloat(Object o, float def) {
        if (o instanceof Number) return ((Number) o).floatValue();
        if (o instanceof String) {
            try {
                return Float.parseFloat((String) o);
            } catch (NumberFormatException ignored) {
            }
        }
        return def;
    }

    private static boolean asBool(Object o, boolean def) {
        if (o instanceof Boolean) return ((Boolean) o).booleanValue();
        if (o instanceof String) return Boolean.parseBoolean((String) o);
        return def;
    }

    static final class MiniJson {
        private final String s;
        private int p = 0;

        private MiniJson(String s) {
            this.s = s;
        }

        static Map<String, Object> parseObject(String jsonLine) {
            MiniJson mj = new MiniJson(jsonLine);
            Object v = mj.readValue();
            if (v instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> m = (Map<String, Object>) v;
                return m;
            }
            return Collections.emptyMap();
        }

        private void skipWs() {
            while (p < s.length() && s.charAt(p) <= ' ') p++;
        }

        private Object readValue() {
            skipWs();
            if (p >= s.length()) return null;
            char c = s.charAt(p);
            if (c == '{') return readObject();
            if (c == '[') return readArray();
            if (c == '"') return readString();
            if (c == 't' || c == 'f') return readBoolean();
            if (c == 'n') {
                p += 4;
                return null;
            }
            return readNumber();
        }

        private Map<String, Object> readObject() {
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            p++; // '{'
            skipWs();
            if (p < s.length() && s.charAt(p) == '}') {
                p++;
                return map;
            }
            while (p < s.length()) {
                skipWs();
                String key = readString();
                skipWs();
                if (p < s.length() && s.charAt(p) == ':') p++;
                Object val = readValue();
                map.put(key, val);
                skipWs();
                if (p < s.length() && s.charAt(p) == ',') {
                    p++;
                } else if (p < s.length() && s.charAt(p) == '}') {
                    p++;
                    break;
                } else {
                    break;
                }
            }
            return map;
        }

        private List<Object> readArray() {
            List<Object> list = new ArrayList<Object>();
            p++; // '['
            skipWs();
            if (p < s.length() && s.charAt(p) == ']') {
                p++;
                return list;
            }
            while (p < s.length()) {
                list.add(readValue());
                skipWs();
                if (p < s.length() && s.charAt(p) == ',') {
                    p++;
                } else if (p < s.length() && s.charAt(p) == ']') {
                    p++;
                    break;
                } else {
                    break;
                }
            }
            return list;
        }

        private String readString() {
            if (p >= s.length() || s.charAt(p) != '"') return "";
            p++;
            StringBuilder sb = new StringBuilder();
            while (p < s.length()) {
                char c = s.charAt(p++);
                if (c == '"') break;
                if (c == '\\' && p < s.length()) {
                    char esc = s.charAt(p++);
                    switch (esc) {
                        case '"':
                            sb.append('"');
                            break;
                        case '\\':
                            sb.append('\\');
                            break;
                        case '/':
                            sb.append('/');
                            break;
                        case 'n':
                            sb.append('\n');
                            break;
                        case 'r':
                            sb.append('\r');
                            break;
                        case 't':
                            sb.append('\t');
                            break;
                        case 'u':
                            if (p + 4 <= s.length()) {
                                try {
                                    sb.append((char) Integer.parseInt(s.substring(p, p + 4), 16));
                                } catch (NumberFormatException ignored) {
                                }
                                p += 4;
                            }
                            break;
                        default:
                            sb.append(esc);
                            break;
                    }
                } else {
                    sb.append(c);
                }
            }
            return sb.toString();
        }

        private Boolean readBoolean() {
            if (s.startsWith("true", p)) {
                p += 4;
                return Boolean.TRUE;
            }
            if (s.startsWith("false", p)) {
                p += 5;
                return Boolean.FALSE;
            }
            p++;
            return Boolean.FALSE;
        }

        private Number readNumber() {
            int start = p;
            boolean isFloat = false;
            while (p < s.length()) {
                char c = s.charAt(p);
                if ((c >= '0' && c <= '9') || c == '-' || c == '+') {
                    p++;
                } else if (c == '.' || c == 'e' || c == 'E') {
                    isFloat = true;
                    p++;
                } else {
                    break;
                }
            }
            String tok = s.substring(start, p);
            try {
                if (isFloat) return Double.valueOf(tok);
                return Long.valueOf(tok);
            } catch (NumberFormatException e) {
                return Integer.valueOf(0);
            }
        }
    }
}
